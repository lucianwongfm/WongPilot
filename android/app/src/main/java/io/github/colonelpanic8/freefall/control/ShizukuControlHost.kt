package io.github.colonelpanic8.freefall.control

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.IBinder
import android.os.RemoteException
import android.os.SystemClock
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import io.github.colonelpanic8.freefall.skydive.FrameStamp
import io.github.colonelpanic8.freefall.skydive.ScreenFrame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class ShizukuUnavailableException(
    message: String,
    val inputUncertain: Boolean = false,
) : Exception(message)

internal interface RetryAwareTransport {
    val lastCommandRetried: Boolean
    val usedAuxiliaryInput: Boolean get() = false
}

internal interface ShizukuBridge {
    fun addListeners(
        onPermissionResult: (requestCode: Int, granted: Boolean) -> Unit,
        onBinderDead: () -> Unit,
        onBinderReceived: () -> Unit,
    )

    fun isInstalled(): Boolean

    fun openApp(): Boolean

    fun isPreV11(): Boolean

    fun pingBinder(): Boolean

    fun permissionGranted(): Boolean

    fun requestPermission(requestCode: Int)

    fun bindUserService(connection: ServiceConnection)

    fun unbindUserService(
        connection: ServiceConnection,
        remove: Boolean = false,
    )

    fun isServiceAlive(service: IDeviceControl): Boolean = service.asBinder().isBinderAlive
}

@SuppressLint("NewApi")
private class AndroidShizukuBridge(
    private val applicationContext: Context,
) : ShizukuBridge {
    private val serviceArgs =
        rikka.shizuku.Shizuku
            .UserServiceArgs(ComponentName(applicationContext.packageName, ShizukuControlUserService::class.java.name))
            .daemon(false)
            .processNameSuffix("device_control")
            .tag("freefall-taptest-device-control")
            .version(14)

    private var permissionListener: rikka.shizuku.Shizuku.OnRequestPermissionResultListener? = null
    private var binderDeadListener: rikka.shizuku.Shizuku.OnBinderDeadListener? = null
    private var binderReceivedListener: rikka.shizuku.Shizuku.OnBinderReceivedListener? = null

    override fun addListeners(
        onPermissionResult: (requestCode: Int, granted: Boolean) -> Unit,
        onBinderDead: () -> Unit,
        onBinderReceived: () -> Unit,
    ) {
        permissionListener =
            rikka.shizuku.Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
                onPermissionResult(requestCode, grantResult == PackageManager.PERMISSION_GRANTED)
            }
        binderDeadListener = rikka.shizuku.Shizuku.OnBinderDeadListener { onBinderDead() }
        binderReceivedListener = rikka.shizuku.Shizuku.OnBinderReceivedListener { onBinderReceived() }
        rikka.shizuku.Shizuku.addRequestPermissionResultListener(checkNotNull(permissionListener))
        rikka.shizuku.Shizuku.addBinderDeadListener(checkNotNull(binderDeadListener))
        rikka.shizuku.Shizuku.addBinderReceivedListenerSticky(checkNotNull(binderReceivedListener))
    }

    override fun isInstalled(): Boolean =
        try {
            applicationContext.packageManager.getApplicationInfo(SHIZUKU_PACKAGE, 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }

    override fun openApp(): Boolean {
        val intent =
            applicationContext.packageManager
                .getLaunchIntentForPackage(SHIZUKU_PACKAGE)
                ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ?: return false
        return runCatching {
            applicationContext.startActivity(intent)
            true
        }.getOrDefault(false)
    }

    override fun isPreV11(): Boolean = runCatching { rikka.shizuku.Shizuku.isPreV11() }.getOrDefault(false)

    override fun pingBinder(): Boolean = runCatching { rikka.shizuku.Shizuku.pingBinder() }.getOrDefault(false)

    override fun permissionGranted(): Boolean =
        runCatching { rikka.shizuku.Shizuku.checkSelfPermission() }.getOrNull() == PackageManager.PERMISSION_GRANTED

    override fun requestPermission(requestCode: Int) {
        rikka.shizuku.Shizuku.requestPermission(requestCode)
    }

    override fun bindUserService(connection: ServiceConnection) {
        rikka.shizuku.Shizuku.bindUserService(serviceArgs, connection)
    }

    override fun unbindUserService(
        connection: ServiceConnection,
        remove: Boolean,
    ) {
        rikka.shizuku.Shizuku.unbindUserService(serviceArgs, connection, remove)
    }

    private companion object {
        const val SHIZUKU_PACKAGE = "moe.shizuku.privileged.api"
    }
}

@SuppressLint("NewApi")
class ShizukuControlHost internal constructor(
    private val bridge: ShizukuBridge,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main.immediate,
    ipcDispatcher: CoroutineDispatcher = mainDispatcher,
    private val bindTimeoutMillis: Long = BIND_TIMEOUT_MILLIS,
    private val frameTimeoutMillis: Long = FRAME_TIMEOUT_MILLIS,
    private val autoRestartCooldownMillis: Long = AUTO_RESTART_COOLDOWN_MILLIS,
    private val hungCancelMillis: Long = HUNG_CANCEL_MILLIS,
    private val clockMillis: () -> Long = System::currentTimeMillis,
    private val logger: (String) -> Unit = {},
    private val foregroundSurfaceOverride: (() -> Boolean)? = null,
    private val appsPage: VirtualAppsPage = VirtualAppGrid,
    private val mainIme: MainIme? = null,
    onAccessChanged: () -> Unit = {},
) {
    constructor(
        context: Context,
        onAccessChanged: () -> Unit = {},
    ) : this(
        bridge = AndroidShizukuBridge(context.applicationContext),
        ipcDispatcher = Dispatchers.IO.limitedParallelism(6),
        clockMillis = SystemClock::elapsedRealtime,
        mainIme =
            if (Build.VERSION.SDK_INT >= 33) {
                val app = context.applicationContext
                MainIme(
                    enabled = { WongPilotInputService.connected() || isWongPilotInputEnabled(app) },
                    editor = { WongPilotInputService.current() },
                )
            } else {
                null
            },
        logger = { Log.w(TAG, it) },
        onAccessChanged = onAccessChanged,
    )

    @Volatile
    private var onAccessChanged: () -> Unit = onAccessChanged

    @Volatile
    private var listenersRegistered = false

    private val ipcExecutor = ipcDispatcher.asExecutor()
    private var surface: WeakReference<ComponentActivity>? = null

    @Volatile private var service: IDeviceControl? = null
    private var pendingPermission: CompletableDeferred<Boolean>? = null
    private var pendingBinding: CompletableDeferred<IDeviceControl>? = null
    private var permissionDenied = false
    private val restartMutex = Mutex()
    private var lastAutoRestartMillis = Long.MIN_VALUE
    private val inFlightCommands = MutableStateFlow(0)

    private var connection: ServiceConnection? = null

    private fun newConnection(): ServiceConnection =
        object : ServiceConnection {
            override fun onServiceConnected(
                name: ComponentName,
                binder: IBinder,
            ) {
                if (connection === this) onHelperConnected(IDeviceControl.Stub.asInterface(binder))
            }

            override fun onServiceDisconnected(name: ComponentName) {
                if (connection !== this) return
                connection = null
                service = null
                pendingBinding?.completeExceptionally(ShizukuUnavailableException(SERVER_STOPPED))
                notifyAccessChanged()
            }
        }

    init {
        bridge.addListeners(
            onPermissionResult = { requestCode, granted ->
                if (requestCode != PERMISSION_REQUEST_CODE) return@addListeners
                permissionDenied = !granted
                pendingPermission?.complete(granted)
                notifyAccessChanged()
            },
            onBinderDead = {
                connection = null
                service = null
                pendingPermission?.completeExceptionally(ShizukuUnavailableException(SERVER_STOPPED))
                pendingBinding?.completeExceptionally(ShizukuUnavailableException(SERVER_STOPPED))
                notifyAccessChanged()
            },
            onBinderReceived = {
                notifyAccessChanged()
            },
        )
        listenersRegistered = true
    }

    fun setOnAccessChanged(listener: () -> Unit) {
        onAccessChanged = listener
    }

    private fun notifyAccessChanged() {
        if (listenersRegistered) {
            onAccessChanged()
        }
    }

    internal fun onHelperConnected(connected: IDeviceControl) {
        service = connected
        pendingBinding?.complete(connected)
    }

    fun attach(activity: ComponentActivity) {
        surface = WeakReference(activity)
    }

    fun detach(activity: ComponentActivity) {
        if (surface?.get() === activity) surface = null
    }

    fun onHostResumed() {
        val permission = pendingPermission ?: return
        CoroutineScope(mainDispatcher).launch {
            if (accessStatus() == ALLOWED && pendingPermission === permission) {
                permissionDenied = false
                permission.complete(true)
            }
        }
    }

    fun openShizukuApp(): Boolean = bridge.openApp()

    suspend fun unavailableReason(): String? =
        withContext(mainDispatcher) {
            when (val status = accessStatus()) {
                ALLOWED -> {
                    null
                }

                NOT_ALLOWED -> {
                    when {
                        permissionDenied -> PERMISSION_DENIED
                        !hasForegroundSurface() -> SURFACE_REQUIRED
                        else -> null
                    }
                }

                else -> {
                    status
                }
            }
        }

    suspend fun accessStatus(): String =
        try {
            ipc(bindTimeoutMillis) {
                when {
                    !bridge.pingBinder() -> if (bridge.isInstalled()) SERVER_STOPPED else NOT_INSTALLED
                    bridge.isPreV11() -> UPDATE_SHIZUKU
                    bridge.permissionGranted() -> ALLOWED
                    else -> NOT_ALLOWED
                }
            }
        } catch (error: ShizukuUnavailableException) {
            error.message ?: SERVER_STOPPED
        }

    suspend fun requestAccess(): String =
        withContext(mainDispatcher) {
            try {
                requireService(interactive = true)
                ALLOWED
            } catch (error: ShizukuUnavailableException) {
                error.message ?: accessStatus()
            }
        }

    suspend fun restartHelper() {
        withContext(mainDispatcher) {
            restartMutex.withLock {
                val status = accessStatus()
                if (status != ALLOWED && status != NOT_ALLOWED) {
                    throw ShizukuUnavailableException(status)
                }
                detachHelperLocked(expected = null, remove = true)
                delay(HELPER_EXIT_MILLIS)
            }
            requireService(interactive = true)
        }
    }

    suspend fun command(
        method: String,
        params: JsonObject,
        timeoutMillis: Long = TIMEOUT_MILLIS,
    ): String = executeCommand(method, params, timeoutMillis).raw

    internal suspend fun videoFrame(): ScreenFrame =
        withFrameRecovery { helper ->
            val size = IntArray(2)
            val bitmap = helper.videoFrame(size, frameTimeoutMillis)
            ScreenFrame(bitmap, size[0], size[1])
        }

    internal suspend fun <T : Any> withFrameRecovery(block: (IDeviceControl) -> T): T {
        while (true) {
            val helper = withContext(mainDispatcher) { requireService(interactive = false) }
            try {
                return call(
                    helper = helper,
                    timeout = frameTimeoutMillis,
                    inputUncertainOnFailure = false,
                    allowKillDuringCommand = false,
                    timeoutMessage = HELPER_FRAME_TIMEOUT,
                ) { block(helper) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: HelperBusyException) {
                // A command held the helper longer than the frame timeout; wait for it to drain instead of killing it.
                inFlightCommands.first { it == 0 }
            } catch (error: Exception) {
                val recoverableUnavailable =
                    error is ShizukuUnavailableException &&
                        (error.message == HELPER_STOPPED || error.message == HELPER_TIMEOUT || error.message == HELPER_FRAME_TIMEOUT)
                val canRestart =
                    when (error) {
                        is ShizukuUnavailableException -> recoverableUnavailable
                        else -> true
                    }
                if (!canRestart) throw error
                logger("Shizuku videoFrame failed (${error.javaClass.simpleName}); attempting helper recovery")
                val repaired =
                    tryAutoRestartHelper(helper, allowKillDuringCommand = false)
                        ?: throw error
                return try {
                    call(
                        helper = repaired,
                        timeout = frameTimeoutMillis,
                        inputUncertainOnFailure = false,
                        allowKillDuringCommand = false,
                        timeoutMessage = HELPER_FRAME_TIMEOUT,
                    ) { block(repaired) }.also {
                        logger("Shizuku videoFrame recovered after restarting helper")
                    }
                } catch (_: HelperBusyException) {
                    inFlightCommands.first { it == 0 }
                    continue
                }
            }
        }
    }

    private data class VirtualReply(
        val raw: String?,
    )

    internal inner class VirtualControl(
        private val leaseId: Long,
        private val allowSharedWake: Boolean = false,
    ) : ScreenTransport,
        RetryAwareTransport,
        TapRetryCheck,
        VirtualTapFrames {
        @Volatile override var recheckTap: (suspend () -> Boolean)? = null

        @Volatile override var lastCommandRetried = false
            private set

        private val redrawAfter = AtomicLong(0L)

        override fun requestComposition(afterSequence: Long) {
            if (afterSequence > 0L) redrawAfter.set(afterSequence)
        }

        @Volatile private var helper: IDeviceControl? = null
        private val appsReady = CompletableDeferred<Unit>()
        private val gridFrames = GridFrameBarrier()

        @Volatile var displayId: Int? = null
            private set

        suspend fun open() {
            val bound = withContext(mainDispatcher) { requireService(interactive = false) }
            helper = bound
            displayId =
                call(bound, VIRTUAL_TIMEOUT_MILLIS) {
                    bound.openVirtualDisplay(
                        leaseId,
                        VIRTUAL_WIDTH,
                        VIRTUAL_HEIGHT,
                        VIRTUAL_DENSITY_DPI,
                        allowSharedWake,
                        VIRTUAL_TIMEOUT_MILLIS,
                    )
                }
            check((displayId ?: 0) > 0) { "Android did not create a secondary display." }
            command(ScreenPrimitives.global(ScreenPrimitives.GLOBAL_HOME))
            withTimeoutOrNull(4_000L) { appsReady.await() }
                ?: throw ShizukuUnavailableException("The Apps screen did not open on Freefall’s virtual display.")
        }

        fun onAppsReady(id: Int) {
            if (id > 0 && displayId == id) appsReady.complete(Unit)
        }

        suspend fun close() {
            val bound = helper ?: return
            helper = null
            displayId = null
            ipc(1_000L) { bound.closeVirtualDisplay(leaseId) }
        }

        override suspend fun command(
            command: PortalCommand,
            canRetry: () -> Boolean,
        ): Boolean {
            lastCommandRetried = false
            val bound = checkNotNull(helper) { "The virtual display is closed." }
            if (bound !== service) throw diagnoseUnavailable(HELPER_STOPPED, inputUncertain = false)
            val id = displayId ?: return false
            val encoded = command.params.toString()
            val started = clockMillis()
            val verify = recheckTap

            fun current() =
                helper === bound && service === bound && displayId == id && id > 0 &&
                    clockMillis() - started in 0L until VIRTUAL_TIMEOUT_MILLIS && canRetry()

            if (command.method == OPEN_VIRTUAL_APP || command.method == "keyboard/input") {
                val result =
                    withContext(mainDispatcher) {
                        if (!current() || !bridge.isServiceAlive(bound) || !bridge.pingBinder() ||
                            !bridge.permissionGranted() || !current()
                        ) {
                            return@withContext null
                        }
                        val action =
                            try {
                                appsPage.route(id, command)
                            } catch (_: RuntimeException) {
                                // An unclassified UI failure cannot safely be replayed.
                                throw PortalCommandFailure("input outcome unknown", dispatched = true)
                            }
                        if (action.changed) gridFrames.changed(System.nanoTime())
                        action
                    } ?: return false
                result.failure?.let { throw PortalCommandFailure(it, dispatched = false) }
                if (result != GridAction.OUTSIDE) return true
            }

            // Neither a restart nor a new lease may be used to replay a virtual input.
            suspend fun send(again: Boolean): String? {
                val queued = clockMillis()
                return call(bound, VIRTUAL_TIMEOUT_MILLIS, inputUncertainOnFailure = true) {
                    if (!current()) return@call VirtualReply(null)
                    if (command.method == "tap") {
                        // Freshness can expire while waiting for an IPC worker. Reconfirm
                        // the same lease and the caller's authority on that worker.
                        if (!bridge.isServiceAlive(bound) || !bridge.pingBinder() || !bridge.permissionGranted() ||
                            clockMillis() - queued !in 0L..500L || !current()
                        ) {
                            return@call VirtualReply(null)
                        }
                    }
                    if (again) lastCommandRetried = true
                    val raw = bound.virtualCommand(leaseId, command.method, encoded, VIRTUAL_TIMEOUT_MILLIS)
                    VirtualReply(raw.orEmpty())
                }.raw
            }

            val raw = send(false) ?: return false
            val failure = parseFailure(raw) ?: return true
            if (command.method == "tap" && !failure.dispatched && failure.recoverable &&
                failure.detail == "touch was not accepted"
            ) {
                if (verify == null || !current() || !verify() || !current()) return false
                checkReply(send(true) ?: return false)
                return true
            }
            checkReply(raw)
            return true
        }

        suspend fun frame(): ScreenFrame {
            val bound = checkNotNull(helper) { "The virtual display is closed." }
            if (bound !== service) throw diagnoseUnavailable(HELPER_STOPPED, inputUncertain = false)
            return call(bound, VIRTUAL_TIMEOUT_MILLIS, inputUncertainOnFailure = false) {
                val size = IntArray(2)
                val meta = LongArray(4)
                val bitmap = bound.virtualVideoFrame(leaseId, size, meta, redrawAfter.getAndSet(0L), VIRTUAL_TIMEOUT_MILLIS)
                val stamp = FrameStamp(meta[0], meta[1], meta[2], meta[3])
                ScreenFrame(bitmap, size[0], size[1], gridFrames.observe(stamp, System.nanoTime(), ::requestComposition))
            }
        }

        override suspend fun screenshot(): ByteArray = error("Use frame() for virtual capture.")
    }

    // A synchronous Binder transaction may outlive its client. Detach the waiter on cancellation
    // and release any frame delivered after the deadline.
    private suspend fun <T : Any> ipc(
        timeout: Long,
        block: () -> T,
    ): T =
        withTimeoutOrNull(timeout) {
            suspendCancellableCoroutine { continuation ->
                ipcExecutor.execute {
                    if (!continuation.isActive) return@execute
                    try {
                        continuation.resume(block()) { _, value, _ -> (value as? ScreenFrame)?.close() }
                    } catch (error: Exception) {
                        continuation.resumeWithException(error)
                    }
                }
            }
        } ?: throw ShizukuUnavailableException(HELPER_TIMEOUT)

    private class HelperBusyException : Exception()

    private data class CommandOutcome(
        val raw: String,
        val repaired: Boolean,
        val refusal: String? = null,
    )

    private data class ParsedFailure(
        val detail: String,
        val dispatched: Boolean,
        val recoverable: Boolean,
    )

    private suspend fun executeCommand(
        method: String,
        params: JsonObject,
        timeoutMillis: Long,
        canRetry: (() -> Boolean)? = null,
        recheckTap: (suspend () -> Boolean)? = null,
        onRetry: () -> Unit = {},
    ): CommandOutcome {
        val started = clockMillis()
        val helper = withContext(mainDispatcher) { requireService(interactive = false) }
        val encoded = params.toString()

        fun current() = clockMillis() - started in 0L until timeoutMillis && canRetry?.invoke() == true

        // Only count the actual IPC as in flight. The target check uses the same helper
        // for screenshots and its recovery path must never wait for its own command.
        suspend fun send(
            bound: IDeviceControl,
            queued: Long,
            again: Boolean = false,
        ): CommandOutcome {
            inFlightCommands.update { it + 1 }
            try {
                return call(bound, timeoutMillis, inputUncertainOnFailure = true) {
                    // Session input can become invalid during service binding or in the worker queue.
                    // Raw command() has no session callback and is never eligible for a replay.
                    if (canRetry != null) {
                        if (!bridge.isServiceAlive(bound) || !bridge.pingBinder() || !bridge.permissionGranted() || service !== bound) {
                            return@call CommandOutcome("", again, "Control unavailable")
                        }
                        if (!current()) return@call CommandOutcome("", again, "Screen paused or changed")
                        if (method == "tap" && clockMillis() - queued !in 0L..TAP_QUEUE_MILLIS) {
                            return@call CommandOutcome("", again, "Tap reference expired")
                        }
                    }
                    if (again) onRetry()
                    CommandOutcome(bound.command(method, encoded, timeoutMillis).orEmpty(), repaired = again)
                }
            } finally {
                inFlightCommands.update { it - 1 }
            }
        }

        var initial = send(helper, started)
        // A slow bind has not issued a touch. Reacquire and compare two live frames outside
        // the IPC worker, once. A second queue delay or a changed target stops the command.
        if (initial.refusal == "Tap reference expired" && recheckTap != null) {
            if (!current() || !recheckTap() || !current()) return initial
            initial = send(helper, clockMillis())
        }
        if (initial.refusal != null) return initial
        val failure = parseFailure(initial.raw) ?: return initial
        // Never resend text, keys, swipes, navigation or an uncertain/partial input.
        if (method != "tap" || failure.dispatched || !failure.recoverable || canRetry == null) return initial
        if (failure.detail != "touch was not accepted" || recheckTap == null || !current()) {
            return initial.copy(refusal = "Tap retry unavailable")
        }
        logger("Shizuku tap declined before dispatch, checking whether recovery is possible")
        val repairedHelper = tryAutoRestartHelper(helper, allowKillDuringCommand = true) ?: return initial
        if (!current() || !recheckTap() || !current()) {
            return initial.copy(repaired = true, refusal = "Tap retry unavailable")
        }
        return send(repairedHelper, clockMillis(), again = true)
    }

    private suspend fun tryAutoRestartHelper(
        failedHelper: IDeviceControl,
        allowKillDuringCommand: Boolean,
    ): IDeviceControl? =
        withContext(mainDispatcher) {
            restartMutex.withLock {
                val current = service
                if (allowKillDuringCommand && (current !== failedHelper || !bridge.isServiceAlive(failedHelper))) return@withLock null
                if (current != null && current !== failedHelper && bridge.isServiceAlive(current)) {
                    return@withLock current
                }
                val status = accessStatus()
                if (status != ALLOWED) {
                    throw ShizukuUnavailableException(status, inputUncertain = false)
                }
                if (current === failedHelper && !allowKillDuringCommand && inFlightCommands.value > 0) {
                    return@withLock null
                }
                val now = clockMillis()
                if (lastAutoRestartMillis != Long.MIN_VALUE && now - lastAutoRestartMillis < autoRestartCooldownMillis) {
                    return@withLock null
                }
                lastAutoRestartMillis = now
                if (current === failedHelper) {
                    detachHelperLocked(expected = failedHelper, remove = true)
                    delay(HELPER_EXIT_MILLIS)
                }
                bindService(
                    interactive = false,
                    timeoutMillis = minOf(bindTimeoutMillis, AUTO_RESTART_BIND_TIMEOUT_MILLIS),
                    allowPermissionPrompt = !allowKillDuringCommand,
                )
            }
        }

    private suspend fun retireHelper(
        expected: IDeviceControl,
        remove: Boolean,
        allowKillDuringCommand: Boolean = true,
    ): Boolean =
        withContext(mainDispatcher) {
            restartMutex.withLock {
                if (service !== expected) return@withLock false
                if (remove && !allowKillDuringCommand && inFlightCommands.value > 0) {
                    return@withLock false
                }
                detachHelperLocked(expected = expected, remove = remove)
                if (remove) delay(HELPER_EXIT_MILLIS)
                true
            }
        }

    private suspend fun detachHelperLocked(
        expected: IDeviceControl?,
        remove: Boolean,
    ) {
        if (expected != null && service !== expected) return
        service = null
        if (expected == null) {
            pendingBinding?.cancel()
            pendingBinding = null
        }
        val previous = connection ?: if (remove && expected == null) newConnection() else null
        connection = null
        if (previous != null) {
            try {
                ipc(UNBIND_TIMEOUT_MILLIS) { bridge.unbindUserService(previous, remove = remove) }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Shizuku or the old helper may already be gone.
            }
        }
    }

    private suspend fun diagnoseUnavailable(
        defaultMessage: String,
        inputUncertain: Boolean,
    ): ShizukuUnavailableException {
        val status = accessStatus()
        val message = if (status != ALLOWED) status else defaultMessage
        return ShizukuUnavailableException(message, inputUncertain = inputUncertain)
    }

    private suspend fun <T : Any> call(
        helper: IDeviceControl,
        timeout: Long,
        inputUncertainOnFailure: Boolean = false,
        allowKillDuringCommand: Boolean = true,
        timeoutMessage: String = if (inputUncertainOnFailure) HELPER_TIMEOUT_DURING_INPUT else HELPER_TIMEOUT,
        block: () -> T,
    ): T {
        val started = clockMillis()
        return try {
            ipc(timeout + 500L, block)
        } catch (error: CancellationException) {
            if (clockMillis() - started >= hungCancelMillis) {
                withContext(NonCancellable) {
                    retireHelper(expected = helper, remove = true, allowKillDuringCommand = allowKillDuringCommand)
                }
            }
            throw error
        } catch (error: RemoteException) {
            retireHelper(expected = helper, remove = false)
            throw diagnoseUnavailable(
                defaultMessage = if (inputUncertainOnFailure) HELPER_STOPPED_DURING_INPUT else HELPER_STOPPED,
                inputUncertain = inputUncertainOnFailure,
            ).apply { initCause(error) }
        } catch (error: ShizukuUnavailableException) {
            if (error.message == HELPER_TIMEOUT) {
                val retired = retireHelper(expected = helper, remove = true, allowKillDuringCommand = allowKillDuringCommand)
                if (!retired && !allowKillDuringCommand && inFlightCommands.value > 0) {
                    throw HelperBusyException()
                }
                throw diagnoseUnavailable(
                    defaultMessage = timeoutMessage,
                    inputUncertain = inputUncertainOnFailure,
                ).apply { initCause(error) }
            }
            throw error
        }
    }

    private fun parseFailure(raw: String): ParsedFailure? {
        val reply =
            try {
                Json.parseToJsonElement(raw) as? JsonObject
            } catch (_: IllegalArgumentException) {
                null
            }

        fun flag(name: String): Boolean? = (reply?.get(name) as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull

        val ok = flag("ok")
        if (ok == true) return null
        val dispatched = flag("dispatched")
        val recoverable = flag("recoverable")
        if (ok != false || dispatched == null || recoverable == null) {
            return ParsedFailure("input outcome unknown", dispatched = true, recoverable = false)
        }
        return ParsedFailure(
            detail = (reply?.get("detail") as? JsonPrimitive)?.contentOrNull.orEmpty(),
            dispatched = dispatched,
            recoverable = recoverable,
        )
    }

    private fun checkReply(
        raw: String,
        repaired: Boolean = false,
    ) {
        val failure = parseFailure(raw) ?: return
        throw PortalCommandFailure(
            detail = failure.detail,
            dispatched = failure.dispatched,
            recoverable = failure.recoverable,
            repaired = repaired,
        )
    }

    // App process, authenticated main-screen route only. No text crosses this Binder
    // boundary. Read-only lookups may fail; they can never trigger an input replay.
    private suspend fun inputViaIme(
        ime: MainIme,
        draft: String,
        current: () -> Boolean,
    ) {
        val started = clockMillis()
        if (!current()) throw PortalCommandFailure(IME_INTERRUPTED, dispatched = false)
        val helper = requireService(interactive = false)
        ime.insert(
            draft,
            current = { service === helper && clockMillis() - started in 0L..500L && current() },
            window = {
                ipc(750L) {
                    if (service === helper && bridge.isServiceAlive(helper) && bridge.pingBinder() && bridge.permissionGranted()) {
                        helper.mainInputWindow(700L).orEmpty()
                    } else {
                        ""
                    }
                }.ifEmpty { null }
            },
        )
    }

    fun asTransport(): ScreenTransport =
        object :
            ScreenTransport,
            RetryAwareTransport,
            TapRetryCheck {
            @Volatile override var lastCommandRetried = false
                private set

            @Volatile override var recheckTap: (suspend () -> Boolean)? = null

            @Volatile override var usedAuxiliaryInput = false
                private set

            @Volatile override var beforeDispatchFailure: String? = null
                private set

            override suspend fun command(
                command: PortalCommand,
                canRetry: () -> Boolean,
            ): Boolean {
                lastCommandRetried = false
                beforeDispatchFailure = null
                usedAuxiliaryInput = false
                val ime = mainIme
                if (ime != null && command.method == "keyboard/input") {
                    val draft = command.chineseDraft()
                    if (draft != null &&
                        withContext(mainDispatcher) {
                            if (!ime.enabled()) return@withContext false
                            usedAuxiliaryInput = true
                            inputViaIme(ime, draft, canRetry)
                            true
                        }
                    ) {
                        return true
                    }
                }
                val outcome =
                    executeCommand(command.method, command.params, TIMEOUT_MILLIS, canRetry, recheckTap) {
                        lastCommandRetried = true
                    }
                beforeDispatchFailure = outcome.refusal
                if (outcome.refusal != null) return false
                checkReply(outcome.raw, repaired = outcome.repaired)
                return true
            }

            override suspend fun screenshot(): ByteArray {
                error("Use videoFrame() for Shizuku screen capture.")
            }
        }

    private suspend fun requireService(interactive: Boolean): IDeviceControl {
        if (restartMutex.isLocked) restartMutex.withLock {}
        return bindService(interactive = interactive, timeoutMillis = bindTimeoutMillis)
    }

    private suspend fun bindService(
        interactive: Boolean,
        timeoutMillis: Long,
        allowPermissionPrompt: Boolean = true,
    ): IDeviceControl {
        val status = accessStatus()
        if (status != ALLOWED) {
            if (!allowPermissionPrompt || status != NOT_ALLOWED) throw ShizukuUnavailableException(status)
            if (!hasForegroundSurface()) throw ShizukuUnavailableException(SURFACE_REQUIRED)
            if (!requestPermission(replaceExisting = interactive)) throw ShizukuUnavailableException(PERMISSION_DENIED)
        } else {
            permissionDenied = false
        }
        service?.takeIf { bridge.isServiceAlive(it) }?.let { return it }
        pendingBinding?.let { return awaitBinding(it, timeoutMillis) }
        val binding = CompletableDeferred<IDeviceControl>()
        pendingBinding = binding
        binding.invokeOnCompletion { if (pendingBinding === binding) pendingBinding = null }
        val requested = newConnection()
        connection = requested
        try {
            ipc(timeoutMillis) { bridge.bindUserService(requested) }
            return awaitBinding(binding, timeoutMillis)
        } catch (error: Exception) {
            if (connection === requested && service == null) {
                connection = null
                ipcExecutor.execute {
                    try {
                        bridge.unbindUserService(requested)
                    } catch (_: RuntimeException) {
                        // Shizuku may have died before the detach arrived.
                    }
                }
            }
            val failure = if (error is ShizukuUnavailableException) error else ShizukuUnavailableException(error.message ?: SERVER_STOPPED)
            binding.completeExceptionally(failure)
            if (error is CancellationException) throw error
            throw failure
        }
    }

    private suspend fun awaitBinding(
        binding: CompletableDeferred<IDeviceControl>,
        timeoutMillis: Long = bindTimeoutMillis,
    ): IDeviceControl = withTimeoutOrNull(timeoutMillis) { binding.await() } ?: throw ShizukuUnavailableException(HELPER_TIMEOUT)

    private suspend fun requestPermission(replaceExisting: Boolean): Boolean {
        if (replaceExisting) {
            pendingPermission?.cancel()
            pendingPermission = null
        } else {
            pendingPermission?.let { return it.await() }
        }
        permissionDenied = false
        val permission = CompletableDeferred<Boolean>()
        pendingPermission = permission
        permission.invokeOnCompletion { if (pendingPermission === permission) pendingPermission = null }
        try {
            ipc(bindTimeoutMillis) { bridge.requestPermission(PERMISSION_REQUEST_CODE) }
        } catch (error: Exception) {
            permission.completeExceptionally(ShizukuUnavailableException(error.message ?: SERVER_STOPPED))
        }
        return permission.await()
    }

    private fun hasForegroundSurface(): Boolean {
        foregroundSurfaceOverride?.let { return it() }
        val activity = surface?.get() ?: return false
        return activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
    }

    companion object {
        const val NOT_INSTALLED = "Shizuku is not installed. Install and start Shizuku to let Freefall control the screen."
        const val SERVER_STOPPED = "Shizuku is not running. Start it in Shizuku, then return to Freefall."
        const val UPDATE_SHIZUKU = "Update Shizuku to version 11 or newer to let Freefall control the screen."
        const val PERMISSION_DENIED = "Shizuku access was denied. Allow Freefall in Shizuku before trying again."
        const val SURFACE_REQUIRED = "Open Freefall once to allow Shizuku access."
        const val HELPER_TIMEOUT = "Shizuku did not start Freefall's helper in time. Restart Shizuku and try again."
        const val HELPER_FRAME_TIMEOUT =
            "Freefall's Shizuku helper stopped responding while capturing the screen. Restart Shizuku and try again."
        const val HELPER_STOPPED = "Freefall's Shizuku helper stopped. Try again, or restart Shizuku if this repeats."
        const val HELPER_STOPPED_DURING_INPUT =
            "Freefall's Shizuku helper stopped during input. Check the screen, then try again or restart Shizuku."
        const val HELPER_TIMEOUT_DURING_INPUT =
            "Freefall's Shizuku helper stopped responding during input. Check the screen, then try again or restart Shizuku."
        const val ALLOWED = "Shizuku is running and Freefall is allowed."
        const val NOT_ALLOWED = "Shizuku is running, but Freefall has not been allowed yet."

        private val ACCESS_STATUS_MESSAGES =
            listOf(NOT_INSTALLED, SERVER_STOPPED, UPDATE_SHIZUKU, PERMISSION_DENIED, SURFACE_REQUIRED, NOT_ALLOWED)

        fun isAccessStatusMessage(message: String): Boolean = message in ACCESS_STATUS_MESSAGES

        fun startsWithAccessStatusMessage(message: String): Boolean = ACCESS_STATUS_MESSAGES.any { message.startsWith(it) }

        internal const val PERMISSION_REQUEST_CODE = 62119
        private const val TAG = "FreefallShizuku"
        private const val TAP_QUEUE_MILLIS = 500L
        private const val HELPER_EXIT_MILLIS = 300L
        private const val UNBIND_TIMEOUT_MILLIS = 1_000L
        private const val AUTO_RESTART_COOLDOWN_MILLIS = 30_000L
        private const val AUTO_RESTART_BIND_TIMEOUT_MILLIS = 4_000L
        private const val HUNG_CANCEL_MILLIS = 2_500L
        private const val FRAME_TIMEOUT_MILLIS = 4_000L
        private const val BIND_TIMEOUT_MILLIS = 10_000L
        private const val TIMEOUT_MILLIS = 15_000L
        private const val VIRTUAL_TIMEOUT_MILLIS = 5_000L
        private const val VIRTUAL_WIDTH = 720
        private const val VIRTUAL_HEIGHT = 1600
        private const val VIRTUAL_DENSITY_DPI = 320
    }
}
