package io.github.colonelpanic8.freefall.control

import android.app.UiAutomation
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.Display
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import androidx.annotation.RequiresApi
import io.github.colonelpanic8.freefall.control.ShizukuPrimitives.Failure

internal const val TEXT_NODE_REFRESH_FAILED = "text node refresh failed"
internal const val TEXT_NODE_WINDOW_CHANGED = "text node window changed"
internal const val TEXT_NODE_OWNER_CHANGED = "text node owner changed"
internal const val TEXT_NODE_FOCUS_PENDING = "text node focus not acquired"
internal const val TEXT_NODE_FOCUS_LOST = "text node focus lost"
internal const val TEXT_SNAPSHOT_CHANGED = "text snapshot changed"
internal const val TEXT_WRITE_UNVERIFIED = "text edit not verified"

internal fun String.containsHan(): Boolean = codePoints().anyMatch { Character.isIdeographic(it) }

// After ACTION_SET_TEXT even a lost response is a possible edit. Never report a
// preflight failure, insert the suffix, or re-send the original command.
@RequiresApi(30)
internal fun confirmChineseWrite(
    expected: String,
    pause: (Long) -> Unit,
    read: () -> String?,
) {
    try {
        repeat(4) { attempt ->
            if (attempt > 0) pause(45L)
            if (read() == expected) return
        }
    } catch (_: InterruptedException) {
        Thread.currentThread().interrupt()
    } catch (_: Exception) {
        // Abort immediately if the window, identity, focus or password state changed.
    }
    throw Failure(TEXT_WRITE_UNVERIFIED, dispatched = true, recoverable = false)
}

@RequiresApi(30)
private fun rejectTextTarget(
    displayId: Int,
    reason: String,
): Nothing = throw Failure(if (displayId == Display.DEFAULT_DISPLAY) reason else "text target changed", recoverable = false)

// Do not query further properties after a failed refresh or an identity mismatch.
@RequiresApi(30)
internal inline fun readTextNodeFocus(
    displayId: Int,
    refreshed: Boolean,
    sameWindow: () -> Boolean,
    sameOwner: () -> Boolean,
    focused: () -> Boolean,
): Boolean {
    when {
        !refreshed -> rejectTextTarget(displayId, TEXT_NODE_REFRESH_FAILED)
        !sameWindow() -> rejectTextTarget(displayId, TEXT_NODE_WINDOW_CHANGED)
        !sameOwner() -> rejectTextTarget(displayId, TEXT_NODE_OWNER_CHANGED)
    }
    val hasFocus = focused()
    if (!hasFocus && displayId != Display.DEFAULT_DISPLAY) rejectTextTarget(displayId, TEXT_NODE_FOCUS_LOST)
    // Main display only. The gate may wait for this exact node before binding.
    return hasFocus
}

@RequiresApi(30)
internal fun UiAutomation.editFocusedText(
    displayId: Int,
    text: String,
    clear: Boolean,
    checkOpen: () -> Unit = {},
) {
    val gate =
        TextFocusGate(
            displayId = displayId,
            read = { readTextFocus(displayId) },
            checkOpen = checkOpen,
            now = if (displayId == Display.DEFAULT_DISPLAY) SystemClock::elapsedRealtime else SystemClock::uptimeMillis,
            pause = { Thread.sleep(it) },
            clearMainCache = {
                if (Build.VERSION.SDK_INT >= 34) clearCache()
            },
        )

    // Read the selection and contents only from the final, refreshed node.
    fun snapshot(field: AccessibilityNodeInfo) =
        checkingTextFocus {
            if (field.isPassword) throw Failure("cannot safely insert into a password field", recoverable = false)
            FocusedTextField(
                displayId = displayId,
                text = if (clear || field.isShowingHintText) null else field.text?.toString(),
                showingHint = field.isShowingHintText,
                password = field.isPassword,
                start = field.textSelectionStart,
                end = field.textSelectionEnd,
            )
        }

    var field = gate.awaitStableField()
    val target = snapshot(field)
    var submittedText: String? = null
    target.edit(
        displayId,
        text,
        clear,
        setText = { value ->
            checkOpen()
            val arguments = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
            field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, arguments).also { accepted ->
                if (accepted && displayId == Display.DEFAULT_DISPLAY && text.containsHan()) submittedText = value
            }
        },
        setCursor = { offset ->
            checkOpen()
            val arguments =
                Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, offset)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, offset)
                }
            gate.currentField().performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, arguments)
        },
        verifyBeforeWrite = {
            field = gate.currentField()
            target.requireUnchanged(snapshot(field))
        },
    )
    submittedText?.let { expected ->
        confirmChineseWrite(expected, { Thread.sleep(it) }) {
            val current = gate.currentField()
            if (current.isShowingHintText) null else current.text?.toString()
        }
    }
}

@RequiresApi(30)
private fun UiAutomation.readTextFocus(displayId: Int): TextFocusRead<AccessibilityNodeInfo>? {
    val windows = windowsOnAllDisplays[displayId].orEmpty()
    val metadata = windows.map { TextWindow(it.id, it.displayId, it.type, it.isFocused, it.isActive) }
    val candidate = textApplicationWindow(displayId, metadata) ?: return pendingVirtualWindow(displayId, metadata)
    val window = windows.singleOrNull { it.id == candidate.id } ?: return null
    if (window.displayId != displayId || window.type != AccessibilityWindowInfo.TYPE_APPLICATION ||
        window.isFocused != candidate.focused || window.isActive != candidate.active
    ) {
        return null
    }
    val root = window.root ?: return if (displayId > 0) PendingTextWindow(displayId, window.id) else null
    val owner = root.packageName?.toString() ?: return null
    if (root.windowId != window.id) return null
    val reported = if (window.isFocused) root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) else null

    fun refreshedFocus(node: AccessibilityNodeInfo) =
        readTextNodeFocus(
            displayId,
            refreshed = node.refresh(),
            sameWindow = { node.windowId == window.id },
            sameOwner = { node.packageName?.toString() == owner },
            focused = { node.isFocused },
        )

    val focused = reported != null && refreshedFocus(reported)
    // A custom editor can expose its container to findFocus. Consider only a small,
    // non-root wrapper with no text interface of its own. Never search the app tree.
    val child =
        if (displayId == Display.DEFAULT_DISPLAY && Build.VERSION.SDK_INT >= 33 &&
            reported != null && reported != root && reported.isEnabled && reported.isVisibleToUser &&
            !reported.isPassword && !reported.isEditable && !reported.canSetText() && reported.inputType == 0
        ) {
            singleEditorCandidate(reported.childCount) { index ->
                val item = reported.getChild(index, 0) ?: return@singleEditorCandidate null
                if (item.windowId != window.id || item.packageName?.toString() != owner ||
                    item == reported || item == root || item.getParent(0) != reported
                ) {
                    return@singleEditorCandidate null
                }
                EditorChild(
                    node = item,
                    focused = item.isFocused,
                    editable = item.isEditable,
                    supportsText = !item.isPassword && item.canSetText(),
                )
            }
        } else {
            null
        }
    val field = child ?: reported
    val nodeFocused = if (child == null) focused else refreshedFocus(child)
    if (child != null && (Build.VERSION.SDK_INT < 33 || !child.canSetText() || child.getParent(0) != reported)) {
        rejectTextTarget(displayId, "text target changed")
    }
    return TextFocusSample(
        displayId = window.displayId,
        windowId = window.id,
        owner = owner,
        focused = window.isFocused,
        field = field,
        editable = field?.isEditable == true,
        password = field?.isPassword == true,
        nodeFocused = nodeFocused,
        enabled = field?.isEnabled == true,
        visible = field?.isVisibleToUser == true,
        wrapper = if (child == null) null else reported,
    )
}

private fun AccessibilityNodeInfo.canSetText() = actionList.any { it.id == AccessibilityNodeInfo.ACTION_SET_TEXT }

internal class EditorChild<T : Any>(
    val node: T,
    val focused: Boolean,
    val editable: Boolean,
    val supportsText: Boolean,
)

// Return metadata for one direct editor only, never an instruction to focus it.
// Its identity is pinned while waiting. Focus, visibility and editability must
// still pass on the refreshed child twice, then again before writing.
internal fun <T : Any> singleEditorCandidate(
    count: Int,
    read: (Int) -> EditorChild<T>?,
): T? {
    if (count !in 1..4) return null
    var found: T? = null
    repeat(count) { index ->
        val child = read(index) ?: return null
        if (child.focused || child.editable) {
            if (found != null || !child.editable || !child.supportsText) return null
            found = child.node
        }
    }
    return found
}

@RequiresApi(30)
internal class FocusedTextField(
    private val displayId: Int,
    private val text: CharSequence?,
    private val start: Int,
    private val end: Int,
    private val password: Boolean = false,
    private val showingHint: Boolean = false,
) {
    fun requireUnchanged(current: FocusedTextField) {
        if (displayId != current.displayId || start != current.start || end != current.end ||
            showingHint != current.showingHint || current.password || text?.toString() != current.text?.toString()
        ) {
            rejectTextTarget(displayId, TEXT_SNAPSHOT_CHANGED)
        }
    }

    fun edit(
        requestedDisplay: Int,
        input: String,
        clear: Boolean,
        setText: (String) -> Boolean,
        setCursor: (Int) -> Boolean,
    ) = edit(requestedDisplay, input, clear, setText, setCursor, {})

    fun edit(
        requestedDisplay: Int,
        input: String,
        clear: Boolean,
        setText: (String) -> Boolean,
        setCursor: (Int) -> Boolean,
        verifyBeforeWrite: () -> Unit,
    ) {
        if (displayId != requestedDisplay) throw Failure("the focused field is on another display", recoverable = false)
        if (password) throw Failure("cannot safely insert into a password field", recoverable = false)

        val existing = if (clear || showingHint) "" else text?.toString()
        if (existing == null && (start != 0 || end != 0)) {
            throw Failure("the field did not expose its text", recoverable = false)
        }
        val value = existing.orEmpty()
        val replaceAll = clear || (value.isEmpty() && start == -1 && end == -1)
        val from = if (replaceAll) 0 else minOf(start, end)
        val to = if (replaceAll) value.length else maxOf(start, end)
        if (!value.validOffset(from) || !value.validOffset(to)) {
            throw Failure("the field did not report a valid selection", recoverable = false)
        }
        val updated = value.replaceRange(from, to, input)
        checkingTextFocus(verifyBeforeWrite)
        // ACTION_SET_TEXT moves the cursor to the end. A suffix needs a second action.
        if (!dispatch { setText(updated) }) {
            throw Failure("the field did not confirm the text edit", dispatched = true, recoverable = false)
        }
        if (to < value.length && !dispatch { setCursor(from + input.length) }) {
            throw Failure("text was set but the cursor could not be restored", dispatched = true, recoverable = false)
        }
    }

    private fun String.validOffset(offset: Int): Boolean =
        offset in 0..length &&
            !(offset in 1 until length && this[offset - 1].isHighSurrogate() && this[offset].isLowSurrogate())

    private inline fun dispatch(action: () -> Boolean): Boolean =
        try {
            action()
        } catch (_: Exception) {
            throw Failure("the text edit may have been applied", dispatched = true, recoverable = false)
        }
}
