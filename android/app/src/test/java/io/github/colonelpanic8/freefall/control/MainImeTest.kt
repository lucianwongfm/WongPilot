package io.github.colonelpanic8.freefall.control

import android.text.InputType
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MainImeTest {
    // Android returns a new connection wrapper on each lookup. Only the binding token is stable.
    private class Editor {
        var token = Any()
        var revision = 0L
        var owner = OWNER
        var type = InputType.TYPE_CLASS_TEXT
        var composing = false
        var connected = true
        var enabled = true
        var current = true
        var window: String? = "12:$OWNER"
        var value: ImeSnapshot? = ImeSnapshot("", 0, 0, 0)
        val writes = mutableListOf<String>()
        var reads = 0
        var read: suspend (Int, Int) -> ImeSnapshot? = { _, _ -> value }
        var applyEdit: (String) -> Unit = { value = ImeSnapshot(it, it.length, it.length, 0) }

        fun field(): ImeField? =
            if (!connected) {
                null
            } else {
                ImeField(
                    token,
                    owner,
                    type,
                    composing,
                    read = { left, right ->
                        reads++
                        read(left, right)
                    },
                    selectionRevision = revision,
                    commit = {
                        writes += it
                        applyEdit(it)
                    },
                )
            }

        suspend fun insert(text: String = MIXED) {
            MainIme({ enabled }, ::field).insert(text, { current }, { window })
        }

        suspend fun expectFailure(
            reason: String,
            dispatched: Boolean = false,
            draft: String = MIXED,
        ) {
            val failure =
                try {
                    insert(draft)
                    error("Unexpected success")
                } catch (failure: PortalCommandFailure) {
                    failure
                }
            assertEquals(reason, failure.detail)
            assertEquals(dispatched, failure.dispatched)
            assertFalse(failure.recoverable)
            assertFalse(failure.repaired)
            assertEquals(if (dispatched) listOf(draft) else emptyList<String>(), writes)
            assertFalse(failure.toString().contains(MIXED))
            assertFalse(failure.toString().contains(OWNER))
        }
    }

    @Test
    fun `mixed phrases Chinese and supplementary characters use a single intact commit`() =
        runTest {
            for (text in listOf(MIXED, "文件传输助手", "中文🌏123🙂𠀀", "第1行\n第2行，测试！", "中".repeat(80))) {
                val editor = Editor()
                val draft = ScreenPrimitives.inputCommand(text, clear = false).chineseDraft()
                assertEquals(text, draft)
                editor.insert(checkNotNull(draft))
                assertEquals(listOf(text), editor.writes)
            }
            assertNull(ScreenPrimitives.inputCommand("12345", clear = false).chineseDraft())
            assertNull(ScreenPrimitives.inputCommand(MIXED, clear = true).chineseDraft())
            assertNull(ScreenPrimitives.key(66).chineseDraft())
        }

    @Test
    fun `both selection directions preserve surrounding text at a nonzero slice offset`() =
        runTest {
            for (offset in listOf(91, -1)) {
                for ((start, end) in listOf(2 to 4, 4 to 2)) {
                    val editor = Editor()
                    editor.value = ImeSnapshot("🌐旧字尾", start, end, offset)
                    editor.applyEdit = {
                        val cursor = 2 + it.length
                        editor.value = ImeSnapshot("🌐${it}尾", cursor, cursor, offset)
                    }
                    editor.insert()
                    assertEquals(listOf(MIXED), editor.writes)
                }
            }
        }

    @Test
    fun `invalid selections and absent text block writing`() =
        runTest {
            for (sample in listOf(
                null,
                ImeSnapshot("🌏", 1, 1, 0),
                ImeSnapshot("x", -1, 0, 0),
                ImeSnapshot("x", 0, 2, 0),
                ImeSnapshot("", 0, 0, -2),
            )) {
                val editor = Editor()
                editor.value = sample
                editor.expectFailure(IME_NO_SNAPSHOT)
            }
        }

    @Test
    fun `password nontext and composing editors never expose surrounding text`() =
        runTest {
            for (type in listOf(
                InputType.TYPE_NULL,
                InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD,
                InputType.TYPE_CLASS_PHONE,
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD or InputType.TYPE_TEXT_FLAG_MULTI_LINE,
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            )) {
                val editor = Editor()
                editor.type = type
                editor.expectFailure(IME_RESTRICTED)
                assertEquals(0, editor.reads)
            }
            val composing = Editor()
            composing.composing = true
            composing.expectFailure(IME_COMPOSING)
            assertEquals(0, composing.reads)
        }

    @Test
    fun `wait only for initial connection and stop when unavailable`() =
        runTest {
            val late = Editor()
            late.connected = false
            launch {
                delay(60)
                late.connected = true
            }
            late.insert()
            assertEquals(listOf(MIXED), late.writes)
            val missing = Editor()
            missing.connected = false
            missing.expectFailure(IME_NOT_READY)
            assertEquals(0, missing.reads)
        }

    @Test
    fun `mismatched or absent window is refused before reading`() =
        runTest {
            for (anchor in listOf(null, "12:", "12:other.app", OWNER)) {
                val editor = Editor()
                editor.window = anchor
                editor.expectFailure(IME_WRONG_WINDOW)
                assertEquals(0, editor.reads)
            }
        }

    @Test
    fun `focus session owner and window changes never redirect the draft`() =
        runTest {
            suspend fun changed(
                reason: String,
                mutate: Editor.() -> Unit,
            ) {
                val editor = Editor()
                editor.read = { _, _ ->
                    editor.mutate()
                    editor.value
                }
                editor.expectFailure(reason)
            }
            changed(IME_FIELD_CHANGED) { token = Any() }
            changed(TEXT_SNAPSHOT_CHANGED) { revision++ }
            changed(IME_FIELD_CHANGED) { owner = "another.app" }
            changed(IME_FIELD_CHANGED) { connected = false }
            changed(IME_FIELD_CHANGED) { type = InputType.TYPE_CLASS_PHONE }
            changed(IME_WRONG_WINDOW) { window = "13:$OWNER" }
            changed(IME_COMPOSING) { composing = true }
            changed(IME_INTERRUPTED) { current = false }
            changed(IME_NOT_READY) { enabled = false }
        }

    @Test
    fun cursorMovementDuringFinalWindowCheckStopsInputButTheCommittedCursorCanAdvance() =
        runTest {
            val editor = Editor()
            var checks = 0
            val ime = MainIme({ true }, editor::field)
            val failure =
                runCatching {
                    ime.insert(MIXED, { true }) {
                        if (++checks == 2) editor.revision++
                        editor.window
                    }
                }.exceptionOrNull() as PortalCommandFailure
            assertFalse(failure.dispatched)
            assertEquals(TEXT_SNAPSHOT_CHANGED, failure.detail)
            assertTrue(editor.writes.isEmpty())
            editor.applyEdit = {
                editor.revision++
                editor.value = ImeSnapshot(it, it.length, it.length, 0)
            }
            editor.insert()
            assertEquals(listOf(MIXED), editor.writes)
        }

    @Test
    fun `a window switch during the final read stops the edit before dispatch`() =
        runTest {
            val editor = Editor()
            editor.read = { _, _ ->
                if (editor.reads == 2) {
                    delay(5)
                    editor.window = "13:$OWNER"
                }
                editor.value
            }
            editor.expectFailure(IME_WRONG_WINDOW)
            assertEquals(2, editor.reads)
        }

    @Test
    fun `moving cursor changing text and shifting slice all invalidate the pending edit`() =
        runTest {
            for (next in listOf(ImeSnapshot("ab", 1, 1, 0), ImeSnapshot("cd", 2, 2, 0), ImeSnapshot("ab", 2, 2, 1))) {
                val editor = Editor()
                editor.read = { _, _ -> if (editor.reads == 1) ImeSnapshot("ab", 2, 2, 0) else next }
                editor.expectFailure(TEXT_SNAPSHOT_CHANGED)
            }
        }

    @Test
    fun `cancellation during a read cannot leave a delayed write`() =
        runTest {
            val editor = Editor()
            editor.read = { _, _ ->
                delay(100)
                editor.value
            }
            val job = launch { editor.insert() }
            delay(10)
            job.cancelAndJoin()
            assertTrue(job.isCancelled)
            assertEquals(1, editor.reads)
            assertTrue(editor.writes.isEmpty())
        }

    @Test
    fun `delayed readback retries reads without resending text`() =
        runTest {
            val editor = Editor()
            var receipts = 0
            editor.read = { left, _ ->
                if (editor.writes.isEmpty()) {
                    editor.value
                } else {
                    assertTrue(left >= MIXED.length)
                    receipts++
                    if (receipts < 3) null else editor.value
                }
            }
            editor.insert()
            assertEquals(3, receipts)
            assertEquals(listOf(MIXED), editor.writes)
        }

    @Test
    fun `partial missing or mismatched receipt consumes the command without repair`() =
        runTest {
            val length = MIXED.length
            for (receipt in listOf(
                null,
                ImeSnapshot("12345", 5, 5, 0),
                ImeSnapshot(MIXED, length - 1, length - 1, 0),
                ImeSnapshot(MIXED, 0, length, 0),
                ImeSnapshot(MIXED, length, length, 10),
                ImeSnapshot("12345上山打老鼠", length, length, 0),
            )) {
                val editor = Editor()
                editor.applyEdit = { editor.value = receipt }
                editor.expectFailure(TEXT_WRITE_UNVERIFIED, dispatched = true)
            }
        }

    @Test
    fun `unknown slice offset still requires exact neighbours and no duplicate prefix`() =
        runTest {
            val length = MIXED.length
            for (receipt in listOf(
                ImeSnapshot("12345$MIXED", length + 5, length + 5, -1),
                ImeSnapshot("$MIXED$MIXED", length, length, -1),
                ImeSnapshot("$MIXED$MIXED", 2 * length, 2 * length, -1),
            )) {
                val editor = Editor()
                editor.value = ImeSnapshot("", 0, 0, -1)
                editor.applyEdit = { editor.value = receipt }
                editor.expectFailure(TEXT_WRITE_UNVERIFIED, dispatched = true)
            }
        }

    @Test
    fun `lost binding or window after commit cannot be retried`() =
        runTest {
            val lostFocus = Editor()
            lostFocus.applyEdit = { lostFocus.connected = false }
            lostFocus.expectFailure(TEXT_WRITE_UNVERIFIED, dispatched = true)
            val changedWindow = Editor()
            changedWindow.applyEdit = {
                changedWindow.value = ImeSnapshot(it, it.length, it.length, 0)
                changedWindow.window = "41:$OWNER"
            }
            changedWindow.expectFailure(TEXT_WRITE_UNVERIFIED, dispatched = true)
        }

    @Test
    fun `platform errors never expose draft or owner and never cause a second write`() =
        runTest {
            val editor = Editor()
            editor.read = { _, _ -> error("$MIXED $OWNER") }
            editor.expectFailure(IME_NOT_READY)
            val failed = Editor()
            failed.applyEdit = { error("$MIXED $OWNER") }
            failed.expectFailure(TEXT_WRITE_UNVERIFIED, dispatched = true)
            val privateSnapshot = ImeSnapshot(MIXED, 0, 0, 0)
            assertFalse(privateSnapshot.toString().contains(MIXED))
            assertFalse(checkNotNull(failed.field()).toString().contains(OWNER))
        }

    private companion object {
        const val MIXED = "12345上山打老虎"
        const val OWNER = "example.editor"
    }
}
