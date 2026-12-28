package io.github.colonelpanic8.freefall.control

import android.os.SystemClock
import android.view.KeyEvent
import androidx.annotation.RequiresApi
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** The only physical keys emitted by SkydiveCommands for a phone editor. */
private val editorKeys =
    setOf(
        KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_DEL,
        KeyEvent.KEYCODE_TAB,
        KeyEvent.KEYCODE_DPAD_UP,
        KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT,
        KeyEvent.KEYCODE_DPAD_RIGHT,
    )

// The caller is on Main and owns the active, unlocked main-screen session.
// There is no fallback to another control route or a different IME connection.
@RequiresApi(33)
internal suspend fun independentInput(
    command: PortalCommand,
    current: () -> Boolean,
    window: () -> String?,
): Boolean {
    val ime = MainIme({ WongPilotInputService.connected() }, { WongPilotInputService.current() })
    val start = SystemClock.elapsedRealtime()
    return ime.performIndependentInput(command, { SystemClock.elapsedRealtime() - start in 0L..500L && current() }, window)
}

internal suspend fun MainIme.performIndependentInput(
    command: PortalCommand,
    current: () -> Boolean,
    window: () -> String?,
): Boolean {
    fun invalid(): Nothing = throw PortalCommandFailure("invalid command parameters", dispatched = false)

    if (!current()) throw PortalCommandFailure(IME_INTERRUPTED, dispatched = false)
    if (!enabled()) throw PortalCommandFailure(IME_NOT_READY, dispatched = false)
    when (command.method) {
        "keyboard/input" -> {
            // Skydive inserts at the cursor or replaces a selection. Never
            // silently reinterpret a clear-and-replace command as an insert.
            val clear = command.params["clear"] as? JsonPrimitive ?: invalid()
            val encoded = command.params["base64_text"] as? JsonPrimitive ?: invalid()
            if (clear.isString || !encoded.isString || encoded.content.length > 32_768) invalid()
            val draft = command.insertionDraft() ?: invalid()
            insert(draft, current) { window() }
        }

        "keyboard/key" -> {
            val key = command.params["key_code"] as? JsonPrimitive ?: invalid()
            if (key.isString) invalid()
            val code = key.intOrNull?.takeIf { it in editorKeys } ?: invalid()
            press(code, current) { window() }
        }

        else -> {
            invalid()
        }
    }
    return true
}
