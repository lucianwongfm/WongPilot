package io.github.colonelpanic8.freefall.control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.InputMethod
import android.content.Intent
import android.os.SystemClock
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.inputmethod.EditorInfo
import androidx.annotation.RequiresApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference

/**
 * No window-tree access, gestures, keyboard replacement, broadcasts or external input API.
 * Only an active main-screen command in this process can obtain an editor. Never retain
 * surrounding text or a connection across commands. Lifecycle and commit run on Main.
 */
@RequiresApi(33)
class WongPilotInputService : AccessibilityService() {
    private var generation = Any()
    private var composing = false
    private var selectionRevision = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        generation = Any()
        live = WeakReference(this)
    }

    override fun onCreateInputMethod(): InputMethod =
        object : InputMethod(this) {
            override fun onStartInput(
                attribute: EditorInfo,
                restarting: Boolean,
            ) {
                super.onStartInput(attribute, restarting)
                // Restarts also invalidate the old binding, even if fieldId is reused.
                generation = Any()
                composing = false
            }

            override fun onFinishInput() {
                generation = Any()
                composing = false
                super.onFinishInput()
            }

            override fun onUpdateSelection(
                oldSelStart: Int,
                oldSelEnd: Int,
                newSelStart: Int,
                newSelEnd: Int,
                candidatesStart: Int,
                candidatesEnd: Int,
            ) {
                // Reject a changed selection even if it moved back while a remote read
                // or a final window check was outstanding. No cursor history is kept.
                if (oldSelStart != newSelStart || oldSelEnd != newSelEnd) selectionRevision++
                composing = candidatesStart >= 0 && candidatesEnd > candidatesStart
            }
        }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() {
        generation = Any()
    }

    private fun disconnect() {
        generation = Any()
        if (live.get() === this) live.clear()
    }

    override fun onUnbind(intent: Intent): Boolean {
        disconnect()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    private fun editor(): ImeField? {
        val method = inputMethod ?: return null
        if (!method.currentInputStarted) return null
        val info = method.currentInputEditorInfo ?: return null
        val owner = info.packageName ?: return null
        if (owner == packageName) return null
        val connection = method.currentInputConnection ?: return null
        val type = info.inputType
        val token = generation
        val pending = composing
        return ImeField(
            token = token,
            owner = owner,
            inputType = type,
            composing = pending,
            read = { before, after ->
                // Reading a remote editor can block. Never block Android's IME lifecycle.
                withContext(Dispatchers.IO) {
                    val value = connection.getSurroundingText(before, after, 0) ?: return@withContext null
                    ImeSnapshot(value.text.toString(), value.selectionStart, value.selectionEnd, value.offset)
                }
            },
            commit = { text -> connection.commitText(text, 1, null) },
            selectionRevision = selectionRevision,
            press = { code ->
                // Both events go to this same IME binding. Never reacquire another
                // editor or replay the down event if the key changed focus.
                val down = SystemClock.uptimeMillis()
                connection.sendKeyEvent(KeyEvent(down, down, KeyEvent.ACTION_DOWN, code, 0))
                connection.sendKeyEvent(KeyEvent(down, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0))
            },
        )
    }

    internal companion object {
        private var live = WeakReference<WongPilotInputService>(null)

        fun connected(): Boolean = live.get() != null

        fun current(): ImeField? = live.get()?.editor()
    }
}
