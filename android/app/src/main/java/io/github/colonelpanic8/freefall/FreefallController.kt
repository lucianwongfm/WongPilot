package io.github.colonelpanic8.freefall

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import androidx.core.content.ContextCompat
import io.github.colonelpanic8.freefall.assistant.AssistantCuePlayer
import io.github.colonelpanic8.freefall.assistant.AssistantCueTracker
import io.github.colonelpanic8.freefall.assistant.HeadsetRequest
import io.github.colonelpanic8.freefall.assistant.MainScreenHandoff
import io.github.colonelpanic8.freefall.assistant.assistantStatus
import io.github.colonelpanic8.freefall.auth.ChatGptAccount
import io.github.colonelpanic8.freefall.auth.ChatGptAccountStore
import io.github.colonelpanic8.freefall.auth.ChatGptSignIn
import io.github.colonelpanic8.freefall.auth.SignInState
import io.github.colonelpanic8.freefall.auth.SubscriptionAccess
import io.github.colonelpanic8.freefall.control.IndependentControlService
import io.github.colonelpanic8.freefall.control.IndependentTransport
import io.github.colonelpanic8.freefall.control.PortalClient
import io.github.colonelpanic8.freefall.control.PortalCommand
import io.github.colonelpanic8.freefall.control.PortalHealth
import io.github.colonelpanic8.freefall.control.ScreenControlStatus
import io.github.colonelpanic8.freefall.control.ScreenPoint
import io.github.colonelpanic8.freefall.control.ScreenPrimitives
import io.github.colonelpanic8.freefall.control.ScreenRouteStatus
import io.github.colonelpanic8.freefall.control.ShizukuControlHost
import io.github.colonelpanic8.freefall.control.ShizukuRouteTracker
import io.github.colonelpanic8.freefall.control.isIndependentControlEnabled
import io.github.colonelpanic8.freefall.data.FreefallSettings
import io.github.colonelpanic8.freefall.data.TtsMode
import io.github.colonelpanic8.freefall.data.phonePlan
import io.github.colonelpanic8.freefall.notifications.FreefallNotificationListener
import io.github.colonelpanic8.freefall.service.FreefallService
import io.github.colonelpanic8.freefall.service.NotificationSnapshot
import io.github.colonelpanic8.freefall.service.ServiceCoverage
import io.github.colonelpanic8.freefall.skydive.AndroidSkydiveSession
import io.github.colonelpanic8.freefall.skydive.PhoneActionStep
import io.github.colonelpanic8.freefall.skydive.ScreenRoute
import io.github.colonelpanic8.freefall.skydive.ScreenWebRtcFactory
import io.github.colonelpanic8.freefall.skydive.SessionOutcome
import io.github.colonelpanic8.freefall.skydive.SessionPhase
import io.github.colonelpanic8.freefall.skydive.SessionResult
import io.github.colonelpanic8.freefall.skydive.SkydiveAgent
import io.github.colonelpanic8.freefall.skydive.SkydiveFailure
import io.github.colonelpanic8.freefall.skydive.SkydiveSignaling
import io.github.colonelpanic8.freefall.skydive.StartupBudget
import io.github.colonelpanic8.freefall.skydive.VirtualPreviewFrame
import io.github.colonelpanic8.freefall.skydive.overlay.overlayPermissionGranted
import io.github.colonelpanic8.freefall.tv.LgTvControl
import io.github.colonelpanic8.freefall.tv.LgTvDiscovery
import io.github.colonelpanic8.freefall.tv.LgTvSetup
import io.github.colonelpanic8.freefall.tv.LgTvStore
import io.github.colonelpanic8.freefall.tv.PairedTv
import io.github.colonelpanic8.freefall.tv.SsapClient
import io.github.colonelpanic8.freefall.ui.settingsStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.DatagramSocket

enum class SessionMode {
    SCREEN_SHARE,
    VOICE_ASSISTANT,
}

internal data class SessionProfile(
    val mode: SessionMode,
    val virtualDisplay: Boolean,
    val forceLiveMic: Boolean,
    val forceTts: Boolean,
    val headset: HeadsetRequest? = null,
    val tv: PairedTv? = null,
    val independentControl: Boolean = false,
) {
    /** Shares something other than the phone's own screen, so Freefall can stay open or the phone can lock. */
    val detached get() = virtualDisplay || tv != null
}

sealed interface AssistantLaunchResult {
    data class Started(
        val virtualDisplay: Boolean,
        val assistantMode: Boolean = false,
    ) : AssistantLaunchResult

    data object AlreadyActive : AssistantLaunchResult

    data class NeedsSetup(
        val reason: String,
    ) : AssistantLaunchResult
}

enum class SessionLifecycle { IDLE, STARTING, RUNNING, STOPPING }

data class SessionUiState(
    val lifecycle: SessionLifecycle = SessionLifecycle.IDLE,
    val virtualDisplay: Boolean = false,
    val assistantMode: Boolean = false,
    val tvName: String? = null,
    val phase: SessionPhase = SessionPhase.CONNECTING,
    val statusLine: String = "",
    val latestReply: String? = null,
    val steps: List<PhoneActionStep> = emptyList(),
    val effects: Int = 0,
    val micMuted: Boolean = false,
    val speaking: Boolean = false,
    val lastResult: SessionResult? = null,
    val errorBanner: String? = null,
    val micIssue: String? = null,
) {
    val detached get() = virtualDisplay || tvName != null
    val active get() = lifecycle == SessionLifecycle.STARTING || lifecycle == SessionLifecycle.RUNNING
    val canInterrupt get() =
        lifecycle == SessionLifecycle.RUNNING &&
            (speaking || phase == SessionPhase.ACTING || phase == SessionPhase.THINKING)
}

private class SessionAttempt(
    val profile: SessionProfile,
    host: ShizukuControlHost?,
    allowSharedWake: Boolean,
) {
    val id = SystemClock.elapsedRealtimeNanos()
    val display = if (profile.virtualDisplay) host?.VirtualControl(id, allowSharedWake) else null
    var agent: SkydiveAgent? = null
    var session: AndroidSkydiveSession? = null
    var muted = false
    var releaseHeadset: (() -> Unit)? = null
    val followUps = mutableListOf<String>()
    lateinit var job: Job

    fun clearHeadsetRoute() {
        val release = releaseHeadset ?: return
        releaseHeadset = null
        release()
    }
}

class FreefallController(
    private val app: Context,
    val settings: FreefallSettings,
    val accountStore: ChatGptAccountStore,
    val tvStore: LgTvStore,
    val shizukuHost: ShizukuControlHost?,
    private val webRtcFactory: ScreenWebRtcFactory,
    val backgroundSince: StateFlow<Long?>,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val appName get() = app.getString(R.string.app_name)
    private val portalHttp by lazy { OkHttpClient() }
    private val signInHelper = ChatGptSignIn(save = accountStore::save)
    private var signInJob: Job? = null

    val tvSetup =
        LgTvSetup(
            scope = scope,
            store = tvStore,
            search = { LgTvDiscovery(prepare = ::useLocalNetwork).search() },
            pair = { tv, onWaiting ->
                val client = SsapClient(tv.address, clientKey = null, certSha256 = null)
                try {
                    client.pair(tv, onWaiting)
                } finally {
                    withContext(NonCancellable + Dispatchers.IO) { client.close() }
                }
            },
            onPaired = { settings.setTvTarget(it.id) },
        )

    private val mutableSession = MutableStateFlow(SessionUiState())
    val sessionState: StateFlow<SessionUiState> = mutableSession.asStateFlow()

    private val mutableScreenControl = MutableStateFlow(ScreenControlStatus())
    val screenControl: StateFlow<ScreenControlStatus> = mutableScreenControl.asStateFlow()

    private val mutableVirtualPreview = MutableStateFlow<VirtualPreviewFrame?>(null)
    val virtualPreview: StateFlow<VirtualPreviewFrame?> = mutableVirtualPreview.asStateFlow()

    val account: StateFlow<ChatGptAccount?> = accountStore.account
    val signInState: StateFlow<SignInState> = signInHelper.state
    val selectedTv: PairedTv? get() = tvStore.find(settings.current.tvTarget)
    val virtualDisplaySupported: Boolean get() = shizukuHost != null && Build.VERSION.SDK_INT >= 33

    @Volatile private var current: SessionAttempt? = null
    private var lastAttemptId = 0L
    private val activeProfile get() = current?.profile
    private val keyguard = checkNotNull(app.getSystemService(KeyguardManager::class.java))
    private val power = checkNotNull(app.getSystemService(PowerManager::class.java))
    private val routeTracker = ShizukuRouteTracker()
    private val mainScreenHandoff = MainScreenHandoff()
    private var virtualDisplayStatus: String? = null
    private var refreshJob: Job? = null

    init {
        shizukuHost?.setOnAccessChanged(::refreshScreenControl)
        if (Build.VERSION.SDK_INT >= 33) {
            scope.launch {
                IndependentControlService.live.collect {
                    if (settings.current.independentControl) refreshScreenControl()
                }
            }
        }
        val cues = AssistantCueTracker()
        val player = AssistantCuePlayer()
        scope.launch { mutableSession.collect { state -> cues.next(state)?.let(player::play) } }
    }

    fun setIndependentControl(enabled: Boolean) {
        if (current != null || (enabled && Build.VERSION.SDK_INT < 33) || enabled == settings.current.independentControl) return
        clearErrorBanner()
        settings.setIndependentControl(enabled)
        FreefallNotificationListener.refresh()
        refreshScreenControl()
    }

    private fun independentSetup(): String? =
        when {
            Build.VERSION.SDK_INT < 33 -> "无障碍独立模式需要 Android 13 或更高版本。"
            IndependentControlService.live.value != null || isIndependentControlEnabled(app) -> null
            else -> "请在系统无障碍设置中开启「WongPilot 独立控制」。"
        }

    fun refreshScreenControl() {
        refreshJob?.cancel()
        refreshJob =
            scope.launch {
                if (settings.current.independentControl) {
                    val ready = Build.VERSION.SDK_INT >= 33 && IndependentControlService.live.value != null
                    val detail = if (ready) "已连接" else independentSetup() ?: "等待系统连接。解锁后请稍候，仍未连接时请检查无障碍设置。"
                    val health = if (ready) ScreenRouteStatus.Health.READY else ScreenRouteStatus.Health.SETUP_NEEDED
                    mutableScreenControl.value = ScreenControlStatus(listOf(ScreenRouteStatus("independent", "无障碍独立模式", health, detail)))
                    return@launch
                }
                val access = shizukuHost?.accessStatus()
                val recovered = routeTracker.onAccessUpdated(access)
                if (recovered && mutableSession.value.errorBanner?.let(ShizukuControlHost::startsWithAccessStatusMessage) == true) {
                    mutableSession.value = mutableSession.value.copy(errorBanner = null)
                }
                val routes =
                    settings.current.backends.map { id ->
                        if (id == "portal") {
                            probePortalRoute()
                        } else {
                            probeShizukuRoute(access)
                        }
                    }
                mutableScreenControl.value = ScreenControlStatus(routes, access, virtualDisplayStatus)
            }
    }

    fun startSignIn() {
        if (signInJob?.isActive == true) return
        signInJob = scope.launch { signInHelper.run() }
    }

    fun cancelSignIn() {
        signInJob?.cancel()
        signInJob = null
        signInHelper.reset()
    }

    fun forgetTv(id: String) {
        if (activeProfile?.tv?.id == id) endSession()
        if (settings.current.tvTarget == id) settings.setTvTarget(null)
        tvStore.forget(id)
    }

    fun signOut() {
        cancelSignIn()
        endSession()
        accountStore.clear()
    }

    fun requestShizukuAccess() {
        val host = shizukuHost ?: return
        scope.launch {
            val result = host.requestAccess()
            if (result == ShizukuControlHost.ALLOWED) {
                routeTracker.clearShizuku()
                mutableSession.value = mutableSession.value.copy(errorBanner = null)
            } else {
                if (host.accessStatus() == ShizukuControlHost.ALLOWED) {
                    routeTracker.report("shizuku", result)
                }
                mutableSession.value = mutableSession.value.copy(errorBanner = result)
                Toast.makeText(app, settingsStatus(result), Toast.LENGTH_LONG).show()
                if (result == ShizukuControlHost.SERVER_STOPPED) {
                    host.openShizukuApp()
                }
            }
            refreshScreenControl()
        }
    }

    fun openShizukuApp() {
        val host = shizukuHost ?: return
        if (!host.openShizukuApp()) {
            mutableSession.value = mutableSession.value.copy(errorBanner = ShizukuControlHost.NOT_INSTALLED)
            Toast.makeText(app, settingsStatus(ShizukuControlHost.NOT_INSTALLED), Toast.LENGTH_LONG).show()
        }
    }

    fun restartShizukuHelper() {
        val host = shizukuHost ?: return
        scope.launch {
            val outcome = runCatching { host.restartHelper() }
            if (outcome.isSuccess) {
                routeTracker.clearShizuku()
                mutableSession.value = mutableSession.value.copy(errorBanner = null)
                Toast.makeText(app, "Shizuku 辅助服务已重启。", Toast.LENGTH_SHORT).show()
            } else {
                val message = outcome.exceptionOrNull()?.message ?: ShizukuControlHost.SERVER_STOPPED
                if (host.accessStatus() == ShizukuControlHost.ALLOWED) {
                    routeTracker.report("shizuku", message)
                } else {
                    routeTracker.clearShizuku()
                }
                mutableSession.value = mutableSession.value.copy(errorBanner = message)
                Toast.makeText(app, settingsStatus(message), Toast.LENGTH_LONG).show()
                if (message == ShizukuControlHost.SERVER_STOPPED) {
                    host.openShizukuApp()
                }
            }
            refreshScreenControl()
        }
    }

    fun clearErrorBanner() {
        mutableSession.value = mutableSession.value.copy(errorBanner = null)
    }

    fun startOrFollowUp(
        prompt: String?,
        returnToSharedApp: () -> Unit,
    ) {
        val clean = prompt?.trim().orEmpty()
        if (followUp(clean, returnToSharedApp)) return
        val tv = selectedTv
        val plan = settings.current.phonePlan(assistant = false, virtualSupported = virtualDisplaySupported)
        val profile =
            SessionProfile(
                mode = SessionMode.SCREEN_SHARE,
                virtualDisplay = tv == null && plan.virtualDisplay,
                independentControl = tv == null && plan.independentControl,
                forceLiveMic = false,
                forceTts = false,
                tv = tv,
            )
        startSession(clean, profile, returnToSharedApp)
    }

    fun startVoiceAssistant(
        prompt: String? = null,
        returnToSharedApp: () -> Unit = {},
    ) {
        val clean = prompt?.trim().orEmpty()
        if (followUp(clean, returnToSharedApp)) return
        if (settings.current.independentControl) return
        if (!virtualDisplaySupported) {
            mutableSession.value = SessionUiState(errorBanner = "语音助手需要 Android 13 或更高版本，并启用 Shizuku。")
            return
        }
        val profile =
            SessionProfile(
                mode = SessionMode.VOICE_ASSISTANT,
                virtualDisplay = virtualDisplaySupported,
                forceLiveMic = true,
                forceTts = true,
            )
        startSession(clean, profile, returnToSharedApp)
    }

    private fun followUp(
        text: String,
        returnToSharedApp: () -> Unit,
    ): Boolean {
        val attempt = current ?: return false
        if (!mutableSession.value.active) return false
        if (text.isNotBlank()) {
            attempt.agent?.sendFollowUp(text) ?: attempt.followUps.add(text)
        }
        if (!attempt.profile.detached) returnToSharedApp()
        return true
    }

    private fun owns(attempt: SessionAttempt) = current === attempt && mutableSession.value.active

    private fun startSession(
        cleanPrompt: String,
        profile: SessionProfile,
        returnToSharedApp: () -> Unit,
    ) {
        if (!accountStore.signedIn) {
            mutableSession.value = mutableSession.value.copy(errorBanner = "开始前请先登录 ChatGPT。")
            return
        }
        if (profile.independentControl) {
            check(!profile.detached)
            independentSetup()?.let {
                mutableSession.value = SessionUiState(errorBanner = it)
                return
            }
        }
        val assistantMode = profile.mode == SessionMode.VOICE_ASSISTANT
        val micWanted = profile.forceLiveMic || settings.current.liveMic
        if (profile.virtualDisplay && !lockedOperationAllowed()) {
            mutableSession.value = SessionUiState(errorBanner = LOCKED_SETUP)
            return
        }
        val attempt = SessionAttempt(profile, shizukuHost, settings.current.allowLockedAssistant)
        current = attempt
        lastAttemptId = attempt.id
        mutableSession.value =
            SessionUiState(
                lifecycle = SessionLifecycle.STARTING,
                virtualDisplay = profile.virtualDisplay,
                assistantMode = assistantMode,
                tvName = profile.tv?.name,
                statusLine = "正在启动$appName…",
                micMuted = !micWanted || !hasMicPermission(),
            )
        attempt.job =
            scope.launch(start = CoroutineStart.LAZY) {
                val budget =
                    StartupBudget(SystemClock::elapsedRealtime, { stage, elapsed ->
                        Log.i(TAG, "Session ${attempt.id} +${elapsed}ms $stage")
                        scope.launch {
                            if (owns(attempt) && mutableSession.value.lifecycle == SessionLifecycle.STARTING) {
                                mutableSession.value = mutableSession.value.copy(statusLine = "${assistantStatus(stage)}…")
                            }
                        }
                    })

                fun startupWatchdog() =
                    scope.launch {
                        delay(budget.remainingMillis)
                        if (owns(attempt) && mutableSession.value.lifecycle == SessionLifecycle.STARTING) {
                            stopAttempt(attempt, budget.failure().message)
                        }
                    }
                var watchdog = startupWatchdog()
                try {
                    val binding = budget.run("Starting the background service", 5_000L) { FreefallService.ensureStarted(app, attempt.id) }
                    if (binding.coverage == ServiceCoverage.NONE) {
                        throw SkydiveFailure("Android 未允许本应用在后台运行。")
                    }
                    if (!binding.microphone && (cleanPrompt.isBlank() || profile.forceLiveMic)) {
                        throw SkydiveFailure("Android 未允许使用麦克风。请检查本应用的麦克风权限。")
                    }
                    if (!owns(attempt)) return@launch
                    if (!profile.detached) {
                        // Android needs foreground-service promotion immediately. Wait only before
                        // touching shared microphone, headset and screen resources.
                        mainScreenHandoff.acquire(budget)
                        if (!owns(attempt)) return@launch
                    }
                    attempt.releaseHeadset = profile.headset?.select(app)
                    val session = createSession(attempt, budget)
                    val agent = SkydiveAgent(session)
                    attempt.session = session
                    attempt.agent = agent
                    if (attempt.muted) session.toggleMute()
                    attempt.followUps.forEach(agent::sendFollowUp)
                    attempt.followUps.clear()
                    if (!profile.detached) returnToSharedApp()
                    val result =
                        agent.run(cleanPrompt) { progress ->
                            if (owns(attempt)) {
                                val starting = progress.phase == SessionPhase.CONNECTING
                                if (starting && mutableSession.value.lifecycle == SessionLifecycle.RUNNING) {
                                    budget.restart()
                                    watchdog = startupWatchdog()
                                } else if (!starting) {
                                    watchdog.cancel()
                                }
                                mutableSession.value =
                                    mutableSession.value.copy(
                                        lifecycle = if (starting) SessionLifecycle.STARTING else SessionLifecycle.RUNNING,
                                        phase = progress.phase,
                                        statusLine =
                                            if (progress.statusLine == progress.latestReply) {
                                                progress.statusLine
                                            } else {
                                                assistantStatus(progress.statusLine)
                                            },
                                        latestReply = progress.latestReply,
                                        steps = progress.steps,
                                        effects = progress.effects,
                                    )
                            }
                        }
                    Log.i(TAG, "Session ${attempt.id} finished outcome=${result.outcome} effects=${result.effects}")
                    if (current === attempt && mutableSession.value.errorBanner == null) {
                        mutableSession.value =
                            SessionUiState(
                                latestReply = result.latestReply ?: mutableSession.value.latestReply,
                                steps = result.steps,
                                effects = result.effects,
                                lastResult = result,
                                errorBanner =
                                    result.summary.takeIf {
                                        result.outcome == SessionOutcome.FAILED || result.outcome == SessionOutcome.UNKNOWN
                                    },
                            )
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    Log.w(TAG, "Startup failed during ${budget.stage}: ${error.javaClass.simpleName}")
                    if (owns(attempt)) {
                        mutableSession.value =
                            SessionUiState(errorBanner = (error as? SkydiveFailure)?.message ?: "启动失败，请重试。")
                    }
                } finally {
                    watchdog.cancel()
                    attempt.clearHeadsetRoute()
                    if (current === attempt) {
                        current = null
                        mutableSession.value = mutableSession.value.copy(lifecycle = SessionLifecycle.IDLE, speaking = false)
                        mutableVirtualPreview.value = null
                        FreefallService.stop(app, attempt.id)
                        refreshScreenControl()
                    }
                }
            }
        attempt.job.start()
    }

    private fun stopAttempt(
        attempt: SessionAttempt,
        reason: String? = null,
    ) {
        if (!owns(attempt)) return
        mutableSession.value = mutableSession.value.copy(lifecycle = SessionLifecycle.STOPPING, errorBanner = reason, speaking = false)
        mutableVirtualPreview.value = null
        attempt.agent?.cancel() ?: attempt.job.cancel()
        attempt.session?.deactivate()
        attempt.clearHeadsetRoute()
        FreefallService.stop(app, attempt.id)
    }

    fun endSession() {
        current?.let { stopAttempt(it) }
    }

    fun toggleMute() {
        val attempt = current ?: return
        if (!owns(attempt)) return
        val session = attempt.session
        if (session == null) {
            attempt.muted = !attempt.muted
            mutableSession.value = mutableSession.value.copy(micMuted = attempt.muted)
        } else {
            session.toggleMute()
        }
    }

    fun interruptCurrentOutput() {
        val attempt = current ?: return
        if (!owns(attempt) || mutableSession.value.lifecycle == SessionLifecycle.STARTING) return
        attempt.agent?.interruptCurrentWork()
    }

    private fun lockedOperationAllowed(): Boolean =
        settings.current.allowLockedAssistant || (!keyguard.isKeyguardLocked && !keyguard.isDeviceLocked && power.isInteractive)

    fun isSessionDisplay(displayId: Int): Boolean = current?.display?.displayId == displayId

    internal fun allowsVirtualPanel(displayId: Int): Boolean =
        displayId > 0 && mutableSession.value.active && isSessionDisplay(displayId) && lockedOperationAllowed()

    internal fun onVirtualAppsReady(displayId: Int) {
        if (allowsVirtualPanel(displayId)) current?.display?.onAppsReady(displayId)
    }

    internal fun showAssistantSetup(reason: String) {
        if (settings.current.independentControl && current == null) {
            mutableSession.value = mutableSession.value.copy(errorBanner = reason)
        }
    }

    internal fun startFromAssistant(
        fromKeyguard: Boolean,
        headset: HeadsetRequest?,
    ): AssistantLaunchResult {
        val locked = fromKeyguard || keyguard.isKeyguardLocked || keyguard.isDeviceLocked || !power.isInteractive
        val plan = settings.current.phonePlan(assistant = true, virtualSupported = virtualDisplaySupported)
        if (plan.independentControl && locked) return AssistantLaunchResult.NeedsSetup("独立模式需要先解锁手机，再唤醒助手。")
        if (locked && !settings.current.allowLockedAssistant) return AssistantLaunchResult.NeedsSetup(LOCKED_SETUP)
        if (mutableSession.value.active) return AssistantLaunchResult.AlreadyActive
        if (!accountStore.signedIn) {
            return AssistantLaunchResult.NeedsSetup("请打开$appName，登录 ChatGPT。")
        }
        if (plan.independentControl) independentSetup()?.let { return AssistantLaunchResult.NeedsSetup(it) }
        val handsFree = plan.handsFree
        if (handsFree && !virtualDisplaySupported) {
            return AssistantLaunchResult.NeedsSetup("语音助手需要 Android 13 或更高版本，并启用 Shizuku。")
        }
        if (!handsFree && !settings.current.liveMic) {
            return AssistantLaunchResult.NeedsSetup("请打开$appName，开启“实时麦克风”后再使用语音助手。")
        }
        if (!hasMicPermission()) {
            return AssistantLaunchResult.NeedsSetup("请打开$appName，授予麦克风权限。")
        }
        val useVirtual = plan.virtualDisplay
        if (locked && !useVirtual) {
            val detail =
                if (!virtualDisplaySupported) {
                    "锁屏时使用语音助手需要 Android 13 或更高版本，并启用 Shizuku。"
                } else {
                    "如需在锁屏时使用，请在应用设置中启用“免提虚拟屏幕”或“虚拟屏幕（实验性）”。"
                }
            return AssistantLaunchResult.NeedsSetup(detail)
        }
        val profile =
            SessionProfile(
                mode = if (handsFree) SessionMode.VOICE_ASSISTANT else SessionMode.SCREEN_SHARE,
                virtualDisplay = useVirtual,
                independentControl = plan.independentControl,
                forceLiveMic = handsFree,
                forceTts = handsFree,
                headset = headset,
            )
        startSession(cleanPrompt = "", profile = profile, returnToSharedApp = {})
        return AssistantLaunchResult.Started(virtualDisplay = useVirtual, assistantMode = handsFree)
    }

    fun sendVirtualTap(
        normX: Float,
        normY: Float,
    ) {
        val frame = mutableVirtualPreview.value ?: return
        val x = (normX.coerceIn(0f, 1f) * (frame.screenWidth - 1)).toInt()
        val y = (normY.coerceIn(0f, 1f) * (frame.screenHeight - 1)).toInt()
        sendPreviewInput(ScreenPrimitives.tap(ScreenPoint(x, y)))
    }

    fun sendVirtualSwipe(
        normStartX: Float,
        normStartY: Float,
        normEndX: Float,
        normEndY: Float,
    ) {
        val frame = mutableVirtualPreview.value ?: return
        val start =
            ScreenPoint(
                (normStartX.coerceIn(0f, 1f) * (frame.screenWidth - 1)).toInt(),
                (normStartY.coerceIn(0f, 1f) * (frame.screenHeight - 1)).toInt(),
            )
        val end =
            ScreenPoint(
                (normEndX.coerceIn(0f, 1f) * (frame.screenWidth - 1)).toInt(),
                (normEndY.coerceIn(0f, 1f) * (frame.screenHeight - 1)).toInt(),
            )
        val command =
            if (current?.profile?.tv == null) {
                ScreenPrimitives.swipe(start, end, 300)
            } else {
                ScreenPrimitives.scroll(start, wheelTicks(end.x - start.x), wheelTicks(end.y - start.y))
            }
        sendPreviewInput(command)
    }

    /** A finger moving up scrolls down the page, like a negative wheel delta. */
    private fun wheelTicks(distance: Int) = (distance / PREVIEW_PIXELS_PER_TICK).coerceIn(-10, 10)

    fun sendPreviewInput(command: PortalCommand) {
        val attempt = current ?: return
        val session = attempt.session ?: return
        if (!owns(attempt) || !attempt.profile.detached || mutableVirtualPreview.value == null) return
        scope.launch {
            try {
                session.perform(command) { owns(attempt) && mutableVirtualPreview.value != null }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (owns(attempt)) {
                    Log.w(TAG, "Preview input failed: ${error.javaClass.simpleName}")
                    val screen = attempt.profile.tv?.name ?: "虚拟屏幕"
                    Toast.makeText(app, "无法控制$screen。", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    fun interruptSession(reason: String) {
        current?.let { stopAttempt(it, reason) }
    }

    fun isSessionActive(): Boolean = mutableSession.value.active

    fun wantsMicrophone(): Boolean {
        val micWanted = activeProfile?.forceLiveMic == true || settings.current.liveMic
        return micWanted && hasMicPermission() && mutableSession.value.active
    }

    fun wantsWakeLock(): Boolean = mutableSession.value.active && mutableSession.value.detached

    fun notificationSnapshot(): NotificationSnapshot {
        val state = mutableSession.value
        val virtual = state.virtualDisplay
        val paused = !state.detached && backgroundSince.value == null
        val suffix =
            when {
                state.tvName != null -> state.tvName
                state.assistantMode -> "语音助手"
                virtual -> "虚拟屏幕"
                else -> appName
            }
        val title =
            when {
                paused -> "已暂停 · 正在查看$appName"
                state.phase == SessionPhase.CONNECTING -> "正在连接 · $suffix"
                state.speaking -> "正在播报 · $suffix"
                state.phase == SessionPhase.ACTING -> "正在操作 · $suffix"
                state.micIssue != null -> "麦克风不可用 · $suffix"
                state.phase == SessionPhase.THINKING -> "正在思考 · $suffix"
                state.micMuted -> "麦克风已关闭 · $suffix"
                else -> "正在聆听 · $suffix"
            }
        val details =
            when {
                state.micIssue != null -> {
                    state.micIssue
                }

                state.phase == SessionPhase.CONNECTING -> {
                    state.statusLine
                }

                paused -> {
                    state.latestReply ?: "查看本应用时会暂停共享。"
                }

                state.assistantMode -> {
                    state.latestReply
                        ?: state.statusLine.ifBlank { "正在聆听，已启用虚拟屏幕和语音播报。" }
                }

                state.tvName != null -> {
                    state.latestReply ?: state.statusLine.ifBlank { "正在控制${state.tvName}。" }
                }

                virtual -> {
                    state.latestReply ?: state.statusLine.ifBlank { "正在虚拟屏幕上操作应用。" }
                }

                else -> {
                    state.latestReply ?: state.statusLine.ifBlank { "正在与 Skydive 共享屏幕。" }
                }
            }
        val micWanted = activeProfile?.forceLiveMic == true || settings.current.liveMic
        val canInterrupt = !paused && state.canInterrupt
        return NotificationSnapshot(
            title = title,
            details = details,
            pausedInApp = paused,
            micMuted = state.micMuted,
            canToggleMic = micWanted && hasMicPermission(),
            canInterrupt = canInterrupt,
        )
    }

    private fun hasMicPermission(): Boolean =
        ContextCompat.checkSelfPermission(app, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun microphoneProblem(attempt: SessionAttempt): String? =
        when {
            !attempt.profile.forceLiveMic && !settings.current.liveMic -> MICROPHONE_OFF
            !hasMicPermission() -> "请允许本应用使用麦克风。"
            !FreefallService.coversMicrophone(attempt.id) -> "Android 未允许在后台使用麦克风。"
            else -> null
        }

    private fun createSession(
        attempt: SessionAttempt,
        budget: StartupBudget,
    ): AndroidSkydiveSession {
        val profile = attempt.profile

        fun report(
            name: String,
            error: String?,
        ) {
            scope.launch {
                if (lastAttemptId == attempt.id) {
                    routeTracker.report(name, error)
                    if (name == "shizuku-virtual") {
                        virtualDisplayStatus = error ?: "Last connection succeeded."
                        mutableScreenControl.value = mutableScreenControl.value.copy(virtualDisplayStatus = virtualDisplayStatus)
                    }
                    if (this@FreefallController.current == null) refreshScreenControl()
                }
            }
        }
        val current = settings.current
        val virtual = profile.virtualDisplay
        val tv = profile.tv
        val routes =
            if (tv != null) {
                val control =
                    LgTvControl(SsapClient(tv.address, tv.clientKey, tv.certSha256), toasts = { settings.current.tvToasts })
                listOf(
                    ScreenRoute(
                        name = tv.name,
                        transport = control,
                        capture = control::frame,
                        detached = true,
                        television = true,
                        answer = control::toast,
                        prepare = control::open,
                        release = control::close,
                    ),
                )
            } else if (virtual) {
                val host = checkNotNull(shizukuHost)
                val display = checkNotNull(attempt.display)
                listOf(
                    ScreenRoute(
                        name = "shizuku-virtual",
                        transport = display,
                        problem = host::unavailableReason,
                        report = { report("shizuku-virtual", it) },
                        capture = display::frame,
                        supportsPinch = true,
                        detached = true,
                        prepare = display::open,
                        release = display::close,
                    ),
                )
            } else if (profile.independentControl) {
                if (Build.VERSION.SDK_INT < 33) throw SkydiveFailure("无障碍独立模式需要 Android 13 或更高版本。")
                val control =
                    IndependentTransport {
                        owns(attempt) && settings.current.independentControl && accountStore.signedIn && backgroundSince.value != null
                    }
                listOf(
                    ScreenRoute(
                        name = "independent",
                        transport = control,
                        capture = control::frame,
                        supportsPinch = true,
                        prepare = control::open,
                        release = control::close,
                    ),
                )
            } else {
                current.backends.mapNotNull { name ->
                    val report: (String?) -> Unit = { report(name, it) }
                    if (name == "portal") {
                        ScreenRoute(name, portalClient(), ::portalProblem, report)
                    } else {
                        val host = shizukuHost ?: return@mapNotNull null
                        ScreenRoute(name, host.asTransport(), host::unavailableReason, report, host::videoFrame, supportsPinch = true)
                    }
                }
            }
        val signaling =
            SkydiveSignaling(
                access = SubscriptionAccess(accountStore),
                effort = current.effort,
                replies =
                    if (!profile.detached && overlayPermissionGranted(app)) {
                        SkydiveSignaling.Replies.OVERLAY
                    } else {
                        SkydiveSignaling.Replies.IN_APP
                    },
                virtualDisplay = virtual,
                ttsReplies = profile.forceTts || current.ttsMode != TtsMode.OFF,
                notificationsSummary = {
                    if (virtual && owns(attempt) && lockedOperationAllowed() && settings.current.shareNotificationSummary &&
                        FreefallNotificationListener.isPermissionGranted(app)
                    ) {
                        FreefallNotificationListener.formatPromptSummary()
                    } else {
                        null
                    }
                },
                customInstructions = current.customInstructions,
                television = tv != null,
            )
        return AndroidSkydiveSession(
            context = app,
            factory = webRtcFactory,
            signaler = signaling,
            routes = routes,
            settings = settings,
            backgroundSince = backgroundSince,
            forceTts = profile.forceTts,
            headset = profile.headset,
            budget = budget,
            microphone = { microphoneProblem(attempt) },
            unavailable = {
                when {
                    !owns(attempt) -> "会话已结束。"
                    profile.independentControl && !settings.current.independentControl -> "控制模式已更改，请重新开始。"
                    virtual && !lockedOperationAllowed() -> LOCKED_SETUP
                    !accountStore.signedIn -> "你已退出 ChatGPT 登录，会话已停止。"
                    else -> null
                }
            },
            onOpenApp = open@{ openSettings ->
                if ((!owns(attempt) && this@FreefallController.current != null) || keyguard.isKeyguardLocked) return@open
                val intent =
                    Intent(app, MainActivity::class.java).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        if (openSettings) putExtra(MainActivity.EXTRA_OPEN_SETTINGS, true)
                    }
                app.startActivity(intent)
            },
            onEndRequested = { if (owns(attempt)) endSession() },
            onMuteChanged = { muted ->
                if (owns(attempt)) mutableSession.value = mutableSession.value.copy(micMuted = muted)
            },
            onMicrophoneIssue = { issue ->
                // Typing with the microphone turned off is a choice, not a fault.
                val fault = issue.takeUnless { it == MICROPHONE_OFF }
                if (owns(attempt)) mutableSession.value = mutableSession.value.copy(micIssue = fault?.let(::assistantStatus))
            },
            onSpeakingChanged = { speaking ->
                if (owns(attempt)) mutableSession.value = mutableSession.value.copy(speaking = speaking)
            },
            onPreviewFrame = { frame ->
                scope.launch {
                    if (owns(attempt)) mutableVirtualPreview.value = frame
                }
            },
        )
    }

    /** Sends multicast over Wi-Fi or Ethernet even when a VPN or mobile data is the default network. */
    private fun useLocalNetwork(socket: DatagramSocket) {
        val connectivity = app.getSystemService(ConnectivityManager::class.java) ?: return

        @Suppress("DEPRECATION") // There is no synchronous replacement for listing networks.
        val local =
            connectivity.allNetworks.firstOrNull { network ->
                val capabilities = connectivity.getNetworkCapabilities(network) ?: return@firstOrNull false
                !capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                    (
                        capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) ||
                            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)
                    )
            } ?: return
        try {
            local.bindSocket(socket)
        } catch (error: IOException) {
            Log.w(TAG, "Searching for TVs on the default network", error)
        }
    }

    private fun portalClient() =
        PortalClient(
            port = settings.current.portalPort,
            token = { settings.portalToken() ?: error("请在本应用的设置中保存 Portal 访问令牌。") },
            client = portalHttp,
        )

    private suspend fun portalHealth(): PortalHealth? {
        val token = settings.portalToken() ?: return null
        return PortalClient(settings.current.portalPort, { token }, portalHttp).health()
    }

    private suspend fun portalProblem(): String? =
        when (portalHealth()) {
            null -> "Save Portal's token in settings to use Portal."
            PortalHealth.READY -> null
            PortalHealth.UNAUTHORIZED -> "Portal rejected the saved token."
            PortalHealth.UNREACHABLE -> "Portal is not responding on 127.0.0.1:${settings.current.portalPort}."
        }

    private fun probeShizukuRoute(status: String?): ScreenRouteStatus =
        routeTracker.probe(
            access = status,
            virtualDisplay = settings.current.virtualDisplay && virtualDisplaySupported,
        )

    private suspend fun probePortalRoute(): ScreenRouteStatus {
        val problem = portalProblem()
        return when {
            problem == null -> {
                ScreenRouteStatus(
                    "portal",
                    "Portal",
                    ScreenRouteStatus.Health.READY,
                    "Connected on port ${settings.current.portalPort}.",
                )
            }

            !settings.current.hasPortalToken -> {
                ScreenRouteStatus("portal", "Portal", ScreenRouteStatus.Health.SETUP_NEEDED, problem)
            }

            else -> {
                ScreenRouteStatus("portal", "Portal", ScreenRouteStatus.Health.ERROR, problem)
            }
        }
    }

    private companion object {
        const val TAG = "FreefallController"
        const val PREVIEW_PIXELS_PER_TICK = 60
        const val MICROPHONE_OFF = "The microphone is off in Freefall."
        const val LOCKED_SETUP = "请先解锁手机。如需在锁屏时使用，请在应用设置的“语音助手”中开启“允许锁屏时使用”。"
    }
}
