package io.github.colonelpanic8.freefall.control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Path
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.annotation.RequiresApi
import androidx.core.util.size
import io.github.colonelpanic8.freefall.skydive.ScreenFrame
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asExecutor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Android binds the service on unlock. Binding alone never starts a session, capture or input. */
@RequiresApi(33)
internal class IndependentControlService : AccessibilityService() {
    private data class Screen(
        val width: Int,
        val height: Int,
        val rotation: Int,
    )

    private val captures = IndependentCapture(SystemClock::uptimeMillis)

    @Volatile private var lastScreen: Screen? = null

    @Volatile var epoch = 0L
        private set

    override fun onServiceConnected() {
        super.onServiceConnected()
        // Only ask for the focused window on demand, without prefetching its descendants.
        setCacheEnabled(false)
        invalidate()
        connected.value = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = invalidate()

    private fun invalidate() {
        epoch++
        lastScreen = null
    }

    private fun disconnect() {
        invalidate()
        connected.compareAndSet(this, null)
    }

    override fun onUnbind(intent: Intent): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    fun usable(): Boolean {
        if (connected.value !== this) return false
        val guard = getSystemService(KeyguardManager::class.java) ?: return false
        if (guard.isKeyguardLocked || guard.isDeviceLocked || getSystemService(PowerManager::class.java)?.isInteractive != true) {
            return false
        }
        return getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)?.state == Display.STATE_ON
    }

    private fun screen(): Screen? {
        val display = getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY) ?: return null
        val bounds = getSystemService(WindowManager::class.java)?.maximumWindowMetrics?.bounds ?: return null
        return Screen(bounds.width(), bounds.height(), display.rotation)
    }

    /** Only the active IME operation asks for focus metadata. Ignore other apps' trees and never read node text. */
    fun focusedWindow(): String? {
        val generation = epoch
        if (!usable()) return null
        clearCache()
        val displays = windowsOnAllDisplays
        for (index in 0 until displays.size) {
            if (displays.keyAt(index) != Display.DEFAULT_DISPLAY && displays.valueAt(index).any { it.isFocused }) return null
        }
        val windows = displays[Display.DEFAULT_DISPLAY].orEmpty()
        val metadata = windows.map { TextWindow(it.id, it.displayId, it.type, it.isFocused, it.isActive) }
        val focus = textApplicationWindow(Display.DEFAULT_DISPLAY, metadata)?.takeIf { it.focused } ?: return null
        val root = windows.singleOrNull { it.id == focus.id }?.getRoot(0) ?: return null
        if (root.windowId != focus.id || root.isPassword) return null
        val owner = root.packageName?.toString()?.takeIf { it.isNotBlank() && it != packageName } ?: return null
        val editor = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        if (editor != null && (editor.isPassword || editor.windowId != focus.id || editor.packageName?.toString() != owner)) return null
        return "${focus.id}:$owner".takeIf { usable() && epoch == generation }
    }

    suspend fun capture(current: () -> Boolean): ScreenFrame {
        val generation = epoch
        val bounds = screen() ?: throw CaptureRejected(false)

        fun valid() = generation == epoch && usable() && bounds == screen() && current()
        return captures
            .next<ScreenFrame>(
                valid = ::valid,
                matches = { it.display.screenWidth == bounds.width && it.display.screenHeight == bounds.height },
                request = { screenshot(::valid) },
            ).also { lastScreen = bounds }
    }

    private suspend fun screenshot(valid: () -> Boolean): ScreenFrame? =
        suspendCancellableCoroutine { continuation ->
            val callback =
                object : TakeScreenshotCallback {
                    override fun onSuccess(screenshot: ScreenshotResult) {
                        val frame =
                            try {
                                val source =
                                    screenshot.hardwareBuffer.use { buffer ->
                                        if (!continuation.isActive) return
                                        Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                                    } ?: throw CaptureRejected(false)
                                try {
                                    ScreenFrame.scaled(source)
                                } catch (error: Exception) {
                                    source.recycle()
                                    throw error
                                }
                            } catch (_: Exception) {
                                continuation.resumeWithException(CaptureRejected(false))
                                return
                            }
                        continuation.resume(frame) { _, stale, _ -> stale.close() }
                    }

                    override fun onFailure(errorCode: Int) {
                        if (errorCode == ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT) {
                            continuation.resume(null)
                        } else {
                            val secure = Build.VERSION.SDK_INT >= 34 && errorCode == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW
                            continuation.resumeWithException(CaptureRejected(secure))
                        }
                    }
                }
            if (!continuation.isActive || !valid()) throw CaptureRejected(false)
            takeScreenshot(Display.DEFAULT_DISPLAY, Dispatchers.Default.asExecutor(), callback)
        }

    suspend fun perform(
        command: PortalCommand,
        current: () -> Boolean,
    ): Boolean {
        val generation = epoch
        return withContext(Dispatchers.Main.immediate) {
            val bounds = lastScreen ?: throw PortalCommandFailure("Control unavailable", dispatched = false)
            if (bounds != screen()) throw PortalCommandFailure("Screen changed", dispatched = false)

            fun valid() = generation == epoch && usable() && bounds == screen() && current()
            val action = command.independentAction(bounds.width, bounds.height)
            try {
                when (action) {
                    is IndependentAction.Global -> {
                        if (!valid()) throw PortalCommandFailure("Interrupted before dispatch", dispatched = false)
                        if (!performGlobalAction(action.action)) {
                            throw PortalCommandFailure("the system refused the action", dispatched = false)
                        }
                    }

                    is IndependentAction.Gesture -> {
                        val gesture = action.description()
                        awaitIndependentGesture(action.duration, ::valid) { complete ->
                            dispatchGesture(
                                gesture,
                                object : GestureResultCallback() {
                                    override fun onCompleted(gestureDescription: GestureDescription) = complete(true)

                                    override fun onCancelled(gestureDescription: GestureDescription) = complete(false)
                                },
                                null,
                            )
                        }
                    }
                }
                if (generation != epoch || !usable()) throw PortalCommandFailure("input outcome unknown")
                true
            } catch (error: CancellationException) {
                throw error
            } catch (_: RuntimeException) {
                throw PortalCommandFailure("input outcome unknown")
            }
        }
    }

    private fun IndependentAction.Gesture.description(): GestureDescription {
        val builder = GestureDescription.Builder().setDisplayId(Display.DEFAULT_DISPLAY)
        for ((start, end) in strokes) {
            val path = Path()
            path.moveTo(start.x.toFloat(), start.y.toFloat())
            if (start != end) path.lineTo(end.x.toFloat(), end.y.toFloat())
            builder.addStroke(GestureDescription.StrokeDescription(path, 0L, duration))
        }
        return builder.build()
    }

    companion object {
        private val connected = MutableStateFlow<IndependentControlService?>(null)
        val live: StateFlow<IndependentControlService?> = connected.asStateFlow()
    }
}
