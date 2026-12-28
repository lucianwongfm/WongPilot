package io.github.colonelpanic8.freefall.control

import android.text.InputType
import android.view.KeyEvent
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IndependentInputTest {
    private class Editor {
        var enabled = true
        var current = true
        var token = Any()
        var window: String? = "7:editor.app"
        var type = InputType.TYPE_CLASS_TEXT
        var snapshot: ImeSnapshot? = ImeSnapshot("", 0, 0, 0)
        var reads = 0
        val keys = mutableListOf<Int>()
        val writes = mutableListOf<String>()
        var onKey: () -> Unit = {}
        var onCommit: (String) -> Unit = { snapshot = ImeSnapshot(it, it.length, it.length, 0) }
        private val ime =
            MainIme({ enabled }) {
                ImeField(
                    token = token,
                    owner = "editor.app",
                    inputType = type,
                    composing = false,
                    read = { _, _ ->
                        reads++
                        snapshot
                    },
                    commit = {
                        writes += it
                        onCommit(it)
                    },
                    press = {
                        keys += it
                        onKey()
                    },
                )
            }

        suspend fun run(command: PortalCommand): Boolean = ime.performIndependentInput(command, { current }, { window })

        suspend fun refused(
            command: PortalCommand,
            reason: String,
            attempted: Boolean = false,
        ) {
            val failure = runCatching { run(command) }.exceptionOrNull() as PortalCommandFailure
            assertEquals(reason, failure.detail)
            assertEquals(attempted, failure.dispatched)
            assertFalse(failure.recoverable)
            assertFalse(failure.toString().contains("editor.app"))
            if (!attempted) {
                assertTrue(keys.isEmpty())
                assertTrue(writes.isEmpty())
            }
        }
    }

    @Test
    fun commitsEachPlainMixedAndSupplementaryDraftExactlyOnce() =
        runTest {
            for (draft in listOf("abc XYZ", "12345", "12345上山打老虎", "🌏🌷", " ", "甲\n乙", "𠀀123")) {
                val editor = Editor()
                assertTrue(editor.run(ScreenPrimitives.inputCommand(draft, clear = false)))
                assertEquals(listOf(draft), editor.writes)
                assertTrue(editor.keys.isEmpty())
            }
        }

    @Test
    fun malformedDraftClearAndUnsupportedKeysNeverTouchTheEditor() =
        runTest {
            val commands =
                listOf(
                    ScreenPrimitives.inputCommand("全选", clear = true),
                    ScreenPrimitives.inputCommand("", clear = false),
                    ScreenPrimitives.inputCommand("x".repeat(8193), clear = false),
                    ScreenPrimitives.key(KeyEvent.KEYCODE_POWER),
                    ScreenPrimitives.global(ScreenPrimitives.GLOBAL_HOME),
                    PortalCommand("keyboard/key", buildJsonObject { put("key_code", "66") }),
                    PortalCommand("keyboard/input", buildJsonObject { put("base64_text", "ZQ==") }),
                    PortalCommand(
                        "keyboard/input",
                        buildJsonObject {
                            put("base64_text", "/w==")
                            put("clear", false)
                        },
                    ),
                )
            for (command in commands) {
                val editor = Editor()
                editor.refused(command, "invalid command parameters")
                assertEquals(0, editor.reads)
            }
        }

    @Test
    fun acceptsOnlyEditorKeysWithStableFocus() =
        runTest {
            val editor = Editor()
            val codes = listOf(19, 20, 21, 22, 61, 66, 67)
            for (code in codes) assertTrue(editor.run(ScreenPrimitives.key(code)))
            assertEquals(codes, editor.keys)
            assertTrue(editor.writes.isEmpty())
        }

    @Test
    fun aChangedWindowBindingOrInactiveSessionStopsBothKeysAndText() =
        runTest {
            val press = ScreenPrimitives.key(KeyEvent.KEYCODE_ENTER)
            val text = ScreenPrimitives.inputCommand("draft", clear = false)
            for (command in listOf(press, text)) {
                val inactive = Editor()
                inactive.enabled = false
                inactive.refused(command, IME_NOT_READY)
                val password = Editor()
                password.type = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
                password.refused(command, IME_RESTRICTED)
                assertEquals(0, password.reads)
                val changed = Editor()
                launch {
                    delay(10)
                    changed.window = "8:editor.app"
                }
                changed.refused(command, IME_WRONG_WINDOW)
                val lost = Editor()
                launch {
                    delay(10)
                    lost.token = Any()
                }
                lost.refused(command, IME_FIELD_CHANGED)
                val paused = Editor()
                launch {
                    delay(10)
                    paused.current = false
                }
                paused.refused(command, IME_INTERRUPTED)
            }
        }

    @Test
    fun partialTextOrKeyDeliveryIsUncertainAndNeverReplayed() =
        runTest {
            val editor = Editor()
            editor.onCommit = { editor.snapshot = ImeSnapshot("12345", 5, 5, 0) }
            val draft = "12345上山打老虎"
            editor.refused(ScreenPrimitives.inputCommand(draft, clear = false), TEXT_WRITE_UNVERIFIED, attempted = true)
            assertEquals(listOf(draft), editor.writes)
            editor.onKey = { error("editor.app") }
            editor.refused(ScreenPrimitives.key(66), "the key was only partly delivered", attempted = true)
            assertEquals(listOf(66), editor.keys)
        }
}
