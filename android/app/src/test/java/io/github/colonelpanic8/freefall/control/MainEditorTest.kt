package io.github.colonelpanic8.freefall.control

import io.github.colonelpanic8.freefall.control.ShizukuPrimitives.Failure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class MainEditorTest {
    private val mixed = "12345上山打老虎"
    private val icon = EditorChild(2, focused = false, editable = false, supportsText = false)
    private val editor = EditorChild(3, focused = true, editable = true, supportsText = true)
    private val pending = EditorChild(3, focused = false, editable = true, supportsText = true)

    private fun candidate(vararg children: EditorChild<Int>?) = singleEditorCandidate(children.size) { children[it] }

    @Test
    fun onlyOneCompleteEditorInASmallWrapperCanBeConsidered() {
        assertEquals(3, candidate(editor))
        assertEquals(3, candidate(icon, pending))
        assertEquals(3, candidate(icon, editor, icon))
        assertNull(candidate(icon))
        assertNull(candidate(editor, null))
        assertNull(candidate(editor, pending))
        assertNull(candidate(editor, EditorChild(9, true, false, false)))
        assertNull(candidate(EditorChild(3, true, true, false)))
        assertNull(candidate(EditorChild(3, true, false, true)))
        for (count in listOf(0, 5, 500)) {
            assertNull(singleEditorCandidate<Int>(count) { error("must not traverse") })
        }
    }

    private fun gate(read: (Int) -> TextFocusSample<Int>): TextFocusGate<Int> {
        var reads = 0
        var time = 0L
        return TextFocusGate(0, { read(++reads) }, {}, { time }, { time += it })
    }

    private fun sample(
        child: EditorChild<Int>,
        wrapper: Int? = 11,
    ) = TextFocusSample(0, 1, "app", true, candidate(icon, child), true, false, child.focused, wrapper = wrapper)

    @Test
    fun childMayAcquireFocusButNeverSwitchParentOrLoseItsIdentity() {
        val stable = gate { if (it == 1) sample(pending) else sample(editor) }
        assertEquals(3, stable.awaitStableField())
        assertEquals(3, stable.currentField())
        for (changed in listOf(sample(editor, null), sample(editor, 12), sample(EditorChild(4, true, true, true)))) {
            for (failureAt in 2..4) {
                val monitor =
                    gate {
                        when (it) {
                            1 -> sample(pending)
                            failureAt -> changed
                            else -> sample(editor)
                        }
                    }
                val failure =
                    assertThrows(Failure::class.java) {
                        monitor.awaitStableField()
                        monitor.currentField()
                    }
                assertFalse(failure.dispatched)
                assertEquals("text target changed", failure.message)
            }
        }
    }

    @Test
    fun pendingCompositeCannotWriteWithoutRealInputFocus() {
        val failure = assertThrows(Failure::class.java) { gate { sample(pending) }.awaitStableField() }
        assertFalse(failure.dispatched)
        assertEquals(TEXT_NODE_FOCUS_PENDING, failure.message)
    }

    @Test
    fun mixedInputNeverEmitsAPartialHardwarePrefix() {
        val edits = mutableListOf<String>()
        val keys = mutableListOf<Int>()
        for (text in listOf(mixed, "上山打老虎", "ABC𠀀")) {
            ShizukuPrimitives.input(
                text,
                clear = false,
                keyEvents = { arrayOf(1, 2, 3, 4, 5) },
                injectKey = keys::add,
                mainDisplay = true,
                editFocusedText = { draft, _ -> edits.add(draft) },
            )
        }
        assertEquals(listOf(mixed, "上山打老虎", "ABC𠀀"), edits)
        assertTrue(keys.isEmpty())
        ShizukuPrimitives.input(
            "12345",
            clear = false,
            keyEvents = { arrayOf(1, 2, 3, 4, 5) },
            injectKey = keys::add,
            mainDisplay = true,
            editFocusedText = { _, _ -> error("unneeded editor") },
        )
        assertEquals(listOf(1, 2, 3, 4, 5), keys)
    }

    @Test
    fun refusingMixedDraftBeforeWriteDoesNotLeaveDigitsOrReinvokeEditor() {
        var attempts = 0
        val failure =
            assertThrows(Failure::class.java) {
                ShizukuPrimitives.input<Int>(
                    mixed,
                    false,
                    keyEvents = { error("partial keys") },
                    injectKey = { error("unexpected key") },
                    mainDisplay = true,
                    editFocusedText = { draft, _ ->
                        attempts++
                        assertEquals(mixed, draft)
                        throw Failure(TEXT_EDITOR_NOT_READY, recoverable = false)
                    },
                )
            }
        assertEquals(1, attempts)
        assertFalse(failure.dispatched)
        assertFalse(canRetryCommandAfterReconnect(failure))
    }

    @Test
    fun explicitSuffixAtExistingCursorIsAppendedOnceWithDelayedFullReceipt() {
        val writes = mutableListOf<String>()
        FocusedTextField(0, "12345", 5, 5).edit(0, "上山打老虎", false, writes::add) { error("moving cursor") }
        assertEquals(listOf(mixed), writes)
        var reads = 0
        val waits = mutableListOf<Long>()
        confirmChineseWrite(writes.single(), { waits += it }) { if (++reads < 3) "12345" else mixed }
        assertEquals(3, reads)
        assertEquals(listOf(45L, 45L), waits)
        assertEquals(listOf(mixed), writes)
    }

    @Test
    fun prefixOnlyOrUnobservableResultIsUncertainAndCannotRetry() {
        for (actual in listOf("12345", "12345上山", null, "other")) {
            var reads = 0
            val failure =
                assertThrows(Failure::class.java) {
                    confirmChineseWrite(mixed, {}) {
                        reads++
                        actual
                    }
                }
            assertEquals(4, reads)
            assertEquals(TEXT_WRITE_UNVERIFIED, failure.message)
            assertTrue(failure.dispatched)
            assertFalse(failure.recoverable)
            assertFalse(canRetryCommandAfterReconnect(failure))
            assertFalse(encodeCommandFailure(failure).toString().contains("12345"))
        }
    }

    @Test
    fun postWriteFocusFailureAbortsAtOnceAndKeepsTheReceiptPrivate() {
        var reads = 0
        val failure =
            assertThrows(Failure::class.java) {
                confirmChineseWrite(mixed, { error("unexpected retry") }) {
                    reads++
                    throw Failure("private message")
                }
            }
        assertEquals(1, reads)
        assertEquals(TEXT_WRITE_UNVERIFIED, failure.message)
        assertTrue(failure.dispatched)
        assertFalse(canRetryCommandAfterReconnect(failure))
    }
}
