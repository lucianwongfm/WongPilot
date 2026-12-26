package io.github.colonelpanic8.freefall.control

import android.view.Display
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.RequiresApi
import io.github.colonelpanic8.freefall.control.ShizukuPrimitives.Failure

/** Metadata only. Never read a keyboard, overlay or other display's accessibility tree. */
internal class TextWindow(
    val id: Int,
    val display: Int,
    val type: Int,
    val focused: Boolean,
    val active: Boolean,
)

internal fun textApplicationWindow(
    displayId: Int,
    windows: List<TextWindow>,
): TextWindow? {
    if (displayId < 0 || windows.any { it.display != displayId }) return null
    val focused = windows.filter { it.focused }
    val activeApps = windows.filter { it.active && it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
    if (focused.size > 1 || activeApps.size > 1) return null

    val focus = focused.singleOrNull()
    val app =
        when {
            focus == null -> activeApps.singleOrNull()

            focus.type == AccessibilityWindowInfo.TYPE_APPLICATION -> focus

            // On a virtual display the IME may briefly own focus. Only use the unique active
            // application as an identity anchor while waiting. It cannot supply a field yet.
            displayId > 0 && focus.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD -> activeApps.singleOrNull()

            else -> null
        } ?: return null
    if (app.id < 0 || windows.count { it.id == app.id } != 1 || activeApps.any { it.id != app.id }) return null
    return app
}

/** Null reads are unsafe. Only an explicit pending result may be polled before binding. */
internal sealed interface TextFocusRead<out T : Any> {
    val displayId: Int
    val windowId: Int?
}

internal class PendingTextWindow(
    override val displayId: Int,
    override val windowId: Int?,
) : TextFocusRead<Nothing>

/**
 * Recognize an empty virtual display, an IME, or a single inactive app waiting for focus.
 * Don't read an inactive window's tree. Remember its id so another app cannot replace it.
 */
internal fun pendingVirtualWindow(
    displayId: Int,
    windows: List<TextWindow>,
): PendingTextWindow? {
    if (displayId <= 0 || windows.size > 2 || windows.any { it.display != displayId || it.id < 0 }) return null
    if (windows.size == 2 && windows[0].id == windows[1].id) return null
    val app = windows.singleOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }
    val ime = windows.singleOrNull { it.type == AccessibilityWindowInfo.TYPE_INPUT_METHOD }
    if (windows.any { it !== app && it !== ime } || app?.focused == true || app?.active == true) return null
    return PendingTextWindow(displayId, app?.id)
}

internal const val TEXT_EDITOR_DISABLED = "text editor disabled"
internal const val TEXT_EDITOR_HIDDEN = "text editor hidden"
internal const val TEXT_EDITOR_NOT_READY = "text editor not ready"

/** A verified application window. A missing field is allowed only before the first input focus. */
internal class TextFocusSample<T : Any>(
    override val displayId: Int,
    override val windowId: Int,
    val owner: String,
    val focused: Boolean,
    val field: T?,
    val editable: Boolean,
    val password: Boolean,
    val nodeFocused: Boolean = field != null,
    val enabled: Boolean = true,
    val visible: Boolean = true,
    // For a composite control pin the wrapper as well as its focused child.
    val wrapper: T? = null,
) : TextFocusRead<T> {
    fun editorProblem(): String? =
        when {
            !enabled -> TEXT_EDITOR_DISABLED
            !visible -> TEXT_EDITOR_HIDDEN
            !editable -> TEXT_EDITOR_NOT_READY
            else -> null
        }
}

@RequiresApi(30)
internal fun <T> checkingTextFocus(read: () -> T): T =
    try {
        if (Thread.currentThread().isInterrupted) throw InterruptedException()
        read()
    } catch (failure: Failure) {
        throw Failure(failure.message ?: "text focus check interrupted", dispatched = failure.dispatched, recoverable = false)
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
        throw Failure("text focus check interrupted", recoverable = false)
    } catch (_: Exception) {
        // Do not expose the field, package, or raw exception in the command error.
        throw Failure("text focus check interrupted", recoverable = false)
    }

/** Poll read-only metadata. No command, action or text is ever retried by this gate. */
@RequiresApi(30)
internal class TextFocusGate<T : Any>(
    private val displayId: Int,
    private val read: () -> TextFocusRead<T>?,
    private val checkOpen: () -> Unit,
    private val now: () -> Long,
    private val pause: (Long) -> Unit,
    private val clearMainCache: () -> Unit = {},
) {
    private var windowId: Int? = null
    private var owner: String? = null
    private var pendingWindow = false
    private var windowFocused = false
    private var pendingNode: T? = null
    private var pendingReason: String? = null
    private var wrapper: T? = null
    private var bound: T? = null

    private fun probe(): T? =
        checkingTextFocus {
            checkOpen()
            if (displayId == Display.DEFAULT_DISPLAY && bound == null) {
                // An initial focus lookup can race IME startup. Refresh only before binding.
                // A cache miss or unsupported clear cannot replace any of the checks below.
                try {
                    clearMainCache()
                } catch (_: RuntimeException) {
                    // Continue with the normal window, node and selection checks.
                }
                checkOpen()
            }
            val sample = read() ?: throw Failure(NO_WINDOW, recoverable = false)
            if (sample.displayId != displayId) throw Failure("the focused field is on another display", recoverable = false)
            if (windowId != null && sample.windowId != windowId) throw Failure("text target changed", recoverable = false)
            windowId = sample.windowId
            if (sample is PendingTextWindow) {
                if (displayId <= 0 || bound != null) throw Failure(NO_WINDOW, recoverable = false)
                pendingWindow = true
                checkOpen()
                return@checkingTextFocus null
            }
            pendingWindow = false
            if (sample !is TextFocusSample || sample.owner.isBlank() || sample.windowId < 0 ||
                (owner != null && sample.owner != owner)
            ) {
                throw Failure("text target changed", recoverable = false)
            }
            owner = sample.owner
            // Until a field is bound, the same virtual app can lose and regain focus during
            // IME startup. Once bound, never reacquire a field, even in the same window.
            if (windowFocused && !sample.focused && (displayId <= 0 || bound != null)) {
                throw Failure("text target changed", recoverable = false)
            }
            windowFocused = sample.focused
            val field = sample.field
            val expected = bound ?: pendingNode
            if (expected != null && (field != expected || sample.wrapper != wrapper)) {
                throw Failure("text target changed", recoverable = false)
            }
            if (field != null) {
                if (sample.password) throw Failure("cannot safely insert into a password field", recoverable = false)
                if (!sample.nodeFocused && (displayId != Display.DEFAULT_DISPLAY || bound != null)) {
                    val reason = if (displayId == Display.DEFAULT_DISPLAY) TEXT_NODE_FOCUS_LOST else "text target changed"
                    throw Failure(reason, recoverable = false)
                }
                val problem = sample.editorProblem()
                if (!sample.focused || (problem != null && displayId != Display.DEFAULT_DISPLAY)) {
                    throw Failure("no editable text field is focused", recoverable = false)
                }
                // The initial window can report a real node before the editor is ready.
                // Never accept a regression after an editable node has been observed.
                if (problem != null && (bound != null || pendingReason == TEXT_NODE_FOCUS_PENDING)) {
                    throw Failure(problem, recoverable = false)
                }
                wrapper = sample.wrapper
                if (problem != null || !sample.nodeFocused) {
                    // Read metadata only. No focus action, replacement field or input retry.
                    pendingReason = problem ?: TEXT_NODE_FOCUS_PENDING
                    pendingNode = field
                    checkOpen()
                    return@checkingTextFocus null
                }
            }
            pendingNode = null
            pendingReason = null
            checkOpen()
            field
        }

    private fun expired(): Nothing =
        throw Failure(
            when {
                pendingWindow -> NO_WINDOW
                pendingNode != null -> checkNotNull(pendingReason)
                else -> "text focus did not stabilize"
            },
            recoverable = false,
        )

    fun awaitStableField(): T {
        val start = now()
        val budget = if (displayId > 0) VIRTUAL_BUDGET_MS else BUDGET_MS
        val maxChecks = (budget / INTERVAL_MS).toInt() + 1
        repeat(maxChecks) { index ->
            if (now() - start !in 0L..budget) expired()
            val field = probe()
            if (now() - start !in 0L..budget) expired()
            if (field != null) {
                // probe already proved that the same node is still focused on the same display.
                if (bound != null) return field
                bound = field
            }
            if (index + 1 == maxChecks || now() - start > budget - INTERVAL_MS) expired()
            checkingTextFocus { pause(INTERVAL_MS) }
        }
        expired()
    }

    /** Only for restoring a selection after a confirmed edit. Never acquire a new field here. */
    fun currentField(): T {
        if (bound == null) throw Failure("text target changed", recoverable = false)
        return probe() ?: throw Failure("text target changed", recoverable = false)
    }

    private companion object {
        const val NO_WINDOW = "no focused window on the requested display"
        const val BUDGET_MS = 450L
        const val INTERVAL_MS = 45L
        const val VIRTUAL_BUDGET_MS = 900L
    }
}
