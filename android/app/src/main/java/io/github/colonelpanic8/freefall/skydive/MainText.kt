package io.github.colonelpanic8.freefall.skydive

import io.github.colonelpanic8.freefall.control.IME_COMPOSING
import io.github.colonelpanic8.freefall.control.IME_FIELD_CHANGED
import io.github.colonelpanic8.freefall.control.IME_INTERRUPTED
import io.github.colonelpanic8.freefall.control.IME_NOT_READY
import io.github.colonelpanic8.freefall.control.IME_NO_SNAPSHOT
import io.github.colonelpanic8.freefall.control.IME_RESTRICTED
import io.github.colonelpanic8.freefall.control.IME_WRONG_WINDOW
import io.github.colonelpanic8.freefall.control.PortalCommand
import io.github.colonelpanic8.freefall.control.PortalCommandFailure
import io.github.colonelpanic8.freefall.control.TEXT_EDITOR_DISABLED
import io.github.colonelpanic8.freefall.control.TEXT_EDITOR_HIDDEN
import io.github.colonelpanic8.freefall.control.TEXT_EDITOR_NOT_READY
import io.github.colonelpanic8.freefall.control.TEXT_NODE_FOCUS_LOST
import io.github.colonelpanic8.freefall.control.TEXT_NODE_FOCUS_PENDING
import io.github.colonelpanic8.freefall.control.TEXT_NODE_OWNER_CHANGED
import io.github.colonelpanic8.freefall.control.TEXT_NODE_REFRESH_FAILED
import io.github.colonelpanic8.freefall.control.TEXT_NODE_WINDOW_CHANGED
import io.github.colonelpanic8.freefall.control.TEXT_SNAPSHOT_CHANGED
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

// No app identifiers, accessibility data or message contents in these labels.
internal fun mainTextLabel(reason: String?): String? =
    when (reason) {
        IME_NOT_READY -> "尚未连接到键盘输入框"
        IME_WRONG_WINDOW -> "键盘输入框与主屏窗口不匹配"
        IME_FIELD_CHANGED -> "键盘输入连接已切换"
        IME_NO_SNAPSHOT -> "无法核对光标附近的文字"
        IME_RESTRICTED -> "不支持密码框或非文字输入框"
        IME_COMPOSING -> "键盘中有尚未确认的候选词"
        IME_INTERRUPTED -> "画面已变化或输入等待超时"
        TEXT_EDITOR_DISABLED -> "输入控件未启用"
        TEXT_EDITOR_HIDDEN -> "系统未确认输入框可见"
        TEXT_EDITOR_NOT_READY -> "当前控件未被识别为可编辑的输入框"
        TEXT_NODE_REFRESH_FAILED -> "无法刷新输入框信息"
        TEXT_NODE_WINDOW_CHANGED -> "输入框所在窗口已变化"
        TEXT_NODE_OWNER_CHANGED -> "输入框所属应用已变化"
        TEXT_NODE_FOCUS_PENDING -> "等待后仍未确认输入框焦点"
        TEXT_NODE_FOCUS_LOST -> "写入前输入框失去焦点"
        TEXT_SNAPSHOT_CHANGED -> "输入框的内容或光标已变化"
        "Editor not ready" -> "输入框画面未稳定"
        "text target changed" -> "输入窗口或输入框已变化"
        "text focus did not stabilize" -> "输入焦点未稳定"
        "no editable text field is focused" -> "当前未选中可编辑的输入框"
        "no focused window on the requested display" -> "当前屏幕没有获得焦点的窗口"
        "no text field is focused" -> "输入框未获得焦点"
        else -> null
    }

// A pause can ONLY offer a new, empty conversation. Never resume or retry a rejected edit.
internal fun canPauseText(
    command: PortalCommand,
    error: PortalCommandFailure,
): Boolean =
    command.method == "keyboard/input" && !error.dispatched && !error.recoverable &&
        !error.repaired && mainTextLabel(error.detail) != null

internal class MainTextRefusal(
    detail: String,
) : SkydiveFailure(
        checkNotNull(mainTextLabel(detail)) + "，这一步未写入。请核对收件人和已有文字，点一下输入框。看到光标后点「重新聆听」，只说还缺的内容。",
        actionReason = detail,
    )

// The keyboard may move the editor while a tap's ripple is still visible. Wait on the
// cancellable side of the IPC boundary. These samples never replace the focused-node gate.
internal suspend fun awaitEditorFrame(
    source: TapFrameSource,
    tap: ObservedTap,
    now: () -> Long,
    active: () -> Boolean,
): TapFrame? {
    val generation = tap.before.generation + 2
    if (!active() || source.tapBlocked || source.tapGeneration != generation) return null
    source.requestMainFrame()
    return withTimeoutOrNull(if (source.throttledCapture) 1_600L else 850L) {
        var baseline: TapFrame? = null
        var lastRequest = now()
        while (active() && !source.tapBlocked && source.tapGeneration == generation) {
            val at = now()
            val frame = source.tapFrame
            if (frame != null && frame.generation == generation && source.framePublished &&
                frame.currentAt(at) && frame.capturedAt > tap.completed
            ) {
                if (frame.visibleSince != tap.before.visibleSince) return@withTimeoutOrNull null
                val first = baseline
                if (first == null || !first.matches(frame, tap.at)) {
                    baseline = frame
                } else if (frame.capturedAt - first.capturedAt >= 85_000_000L &&
                    frame.capturedAt - tap.completed >= 250_000_000L
                ) {
                    return@withTimeoutOrNull frame
                }
            }
            if (at - lastRequest >= 110_000_000L) {
                source.requestMainFrame()
                lastRequest = at
            }
            delay(15)
        }
        null
    }
}
