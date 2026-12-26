package io.github.colonelpanic8.freefall.control

import io.github.colonelpanic8.freefall.control.ShizukuPrimitives.Failure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ShizukuTextFocusTest {
    private fun sample(
        field: Int? = 8,
        focused: Boolean = true,
        display: Int = 0,
        window: Int = 42,
        owner: String = "app",
        editable: Boolean = true,
        password: Boolean = false,
        nodeFocused: Boolean = field != null,
        enabled: Boolean = true,
        visible: Boolean = true,
    ) = TextFocusSample(
        display,
        window,
        owner,
        focused,
        field,
        editable,
        password,
        nodeFocused,
        enabled = enabled,
        visible = visible,
    )

    private fun unavailableEditors() =
        listOf(
            sample(enabled = false) to TEXT_EDITOR_DISABLED,
            sample(visible = false) to TEXT_EDITOR_HIDDEN,
            sample(editable = false) to TEXT_EDITOR_NOT_READY,
        )

    private var now = 0L
    private var reads = 0

    private fun gate(
        open: () -> Unit = {},
        read: (Int) -> TextFocusSample<Int>?,
    ) = TextFocusGate(
        displayId = 0,
        read = { read(++reads) },
        checkOpen = open,
        now = { now },
        pause = { now += it },
    )

    private fun blocked(
        expected: String,
        operation: () -> Unit,
    ) {
        val error = assertThrows(Failure::class.java) { operation() }
        assertEquals(expected, error.message)
        assertFalse(error.dispatched)
        assertFalse(error.recoverable)
        assertFalse(canRetryCommandAfterReconnect(error))
    }

    @Test
    fun `only the main display clears cached nodes once before the first focus read`() {
        for (display in listOf(0, 7)) {
            val trace = mutableListOf<String>()
            val monitor =
                TextFocusGate(
                    displayId = display,
                    read = {
                        trace += "read"
                        sample(display = display)
                    },
                    checkOpen = {},
                    now = { now },
                    pause = { now += it },
                    clearMainCache = { trace += "clear" },
                )
            assertEquals(8, monitor.awaitStableField())
            assertEquals(8, monitor.currentField())
            val prefix = if (display == 0) listOf("clear") else emptyList()
            assertEquals(prefix + List(3) { "read" }, trace)
        }
    }

    @Test
    fun `a cache error neither skips validation nor reacquires a rejected field`() {
        var clears = 0
        val monitor =
            TextFocusGate(
                displayId = 0,
                read = { sample(password = ++reads == 1) },
                checkOpen = {},
                now = { now },
                pause = { now += it },
                clearMainCache = {
                    clears++
                    throw IllegalStateException("cache unavailable")
                },
            )
        blocked("cannot safely insert into a password field") { monitor.awaitStableField() }
        assertEquals(1, reads)
        assertEquals(1, clears)
        assertEquals(0L, now)
    }

    @Test
    fun `first rejected node is never replaced and only main screen reports a specific reason`() {
        val reasons = listOf(TEXT_NODE_REFRESH_FAILED, TEXT_NODE_WINDOW_CHANGED, TEXT_NODE_OWNER_CHANGED, TEXT_NODE_FOCUS_LOST)
        for (display in listOf(0, 7)) {
            reasons.forEachIndexed { index, reason ->
                now = 0L
                val waitingForInitialFocus = display == 0 && reason == TEXT_NODE_FOCUS_LOST
                var probes = 0
                var writes = 0

                fun probeAllowed(step: Int): Boolean {
                    check(index >= step)
                    return index > step
                }

                val monitor =
                    TextFocusGate(
                        displayId = display,
                        read = {
                            probes++
                            val focus =
                                readTextNodeFocus(
                                    displayId = display,
                                    refreshed = index > 0,
                                    sameWindow = { probeAllowed(1) },
                                    sameOwner = { probeAllowed(2) },
                                    focused = { probeAllowed(3) },
                                )
                            sample(display = display, nodeFocused = focus)
                        },
                        checkOpen = {},
                        now = { now },
                        pause = { now += it },
                    )
                val expected =
                    when {
                        waitingForInitialFocus -> TEXT_NODE_FOCUS_PENDING
                        display == 0 -> reason
                        else -> "text target changed"
                    }
                blocked(expected) {
                    monitor.awaitStableField()
                    writes++
                }
                assertEquals(if (waitingForInitialFocus) 11 else 1, probes)
                assertEquals(0, writes)
                assertEquals(if (waitingForInitialFocus) 450L else 0L, now)
            }
        }
    }

    @Test
    fun firstFocusRaceWaitsForTwoGoodSamplesAndChecksAgainBeforeOneWrite() {
        val trace = mutableListOf<String>()
        val monitor =
            TextFocusGate(
                displayId = 0,
                read = {
                    val focus = readTextNodeFocus(0, true, { true }, { true }, { ++reads > 2 })
                    trace += if (focus) "ready" else "pending"
                    sample(nodeFocused = focus)
                },
                checkOpen = {},
                now = { now },
                pause = { now += it },
                clearMainCache = { trace += "clear" },
            )
        assertEquals(8, monitor.awaitStableField())
        assertEquals(135L, now)
        val writes = mutableListOf<String>()
        val target = FocusedTextField(0, "", 0, 0)
        target.edit(
            0,
            "测试输入🌱",
            false,
            setText = writes::add,
            setCursor = { error("cursor should not change") },
            verifyBeforeWrite = {
                assertEquals(8, monitor.currentField())
                target.requireUnchanged(FocusedTextField(0, "", 0, 0))
            },
        )
        assertEquals(listOf("clear", "pending", "clear", "pending", "clear", "ready", "ready", "ready"), trace)
        assertEquals(listOf("测试输入🌱"), writes)
    }

    @Test
    fun searchEditorAppearingAfterAnInitiallyEmptyWindowStillHasToStabilize() {
        val calls = mutableListOf<Int>()
        val monitor =
            TextFocusGate(
                displayId = 0,
                read = {
                    when (++reads) {
                        1 -> sample(field = null)
                        2 -> sample(nodeFocused = false)
                        else -> sample()
                    }
                },
                checkOpen = {},
                now = { now },
                pause = { now += it },
                clearMainCache = { calls += reads },
            )
        assertEquals(8, monitor.awaitStableField())
        assertEquals(8, monitor.currentField())
        assertEquals(5, reads)
        assertEquals(listOf(0, 1, 2), calls)
    }

    @Test
    fun mainPendingFocusNeverMigratesToAnotherFieldWindowOrDisplay() {
        val changes =
            listOf(
                sample(field = 9) to "text target changed",
                sample(field = null) to "text target changed",
                sample(window = 23) to "text target changed",
                sample(owner = "another") to "text target changed",
                sample(focused = false) to "text target changed",
                sample(display = 7) to "the focused field is on another display",
                sample(password = true) to "cannot safely insert into a password field",
            ) + unavailableEditors()
        for ((changed, reason) in changes) {
            reads = 0
            val monitor = gate { if (it == 1) sample(nodeFocused = false) else changed }
            blocked(reason) { monitor.awaitStableField() }
            assertEquals(2, reads)
        }
    }

    @Test
    fun mainPendingFocusIsBoundedAndCancelledBeforeWriting() {
        val pending = gate { sample(nodeFocused = false) }
        blocked(TEXT_NODE_FOCUS_PENDING) { pending.awaitStableField() }
        assertEquals(450L, now)
        assertEquals(11, reads)
        now = 0L
        val closed = gate(open = { check(now == 0L) }) { sample(nodeFocused = false) }
        blocked("text focus check interrupted") { closed.awaitStableField() }
        assertEquals(45L, now)
        assertEquals(12, reads)
    }

    @Test
    fun onlyUnboundMainNodesCanWaitAndPasswordsNeverWait() {
        val password = gate { sample(password = true, nodeFocused = false) }
        blocked("cannot safely insert into a password field") { password.awaitStableField() }
        assertEquals(0L, now)
        reads = 0
        val readOnly = gate { sample(editable = false, nodeFocused = false) }
        blocked(TEXT_EDITOR_NOT_READY) { readOnly.awaitStableField() }
        assertEquals(450L, now)
        assertEquals(11, reads)
        now = 0L
        reads = 0
        val bound = gate { sample(nodeFocused = it == 1) }
        blocked(TEXT_NODE_FOCUS_LOST) { bound.awaitStableField() }
        assertEquals(2, reads)
        assertEquals(45L, now)
    }

    @Test
    fun mainEditorNotReadyExpiresWithSpecificReasonWithoutDispatch() {
        val combined =
            listOf(
                sample(enabled = false, visible = false, editable = false) to TEXT_EDITOR_DISABLED,
                sample(visible = false, editable = false) to TEXT_EDITOR_HIDDEN,
            )
        for ((initial, reason) in unavailableEditors() + combined) {
            reads = 0
            now = 0L
            val monitor = gate { initial }
            blocked(reason) { monitor.awaitStableField() }
            assertEquals(11, reads)
            assertEquals(450L, now)
        }
    }

    @Test
    fun editorReadinessAndFocusStabilityUseOneBudgetAndRespectCancellation() {
        val lastProbe = gate { sample(editable = it >= 11) }
        blocked("text focus did not stabilize") { lastProbe.awaitStableField() }
        assertEquals(11, reads)
        assertEquals(450L, now)
        reads = 0
        now = 0L
        val cancelled = gate(open = { check(now == 0L) }) { sample(visible = it > 1) }
        blocked("text focus check interrupted") { cancelled.awaitStableField() }
        assertEquals(1, reads)
        assertEquals(45L, now)
    }

    @Test
    fun sameEditorBecomingReadyRequiresTwoStableReadsAndOneFinalCheckForOneWrite() {
        for ((initial, _) in unavailableEditors()) {
            reads = 0
            now = 0L
            val monitor = gate { if (it <= 2) initial else sample() }
            val field = monitor.awaitStableField()
            assertEquals(8, field)
            assertEquals(4, reads)
            assertEquals(135L, now)
            val writes = mutableListOf<String>()
            FocusedTextField(0, "", 0, 0).edit(
                0,
                "文件传输助手",
                false,
                setText = writes::add,
                setCursor = { error("unexpected cursor change") },
                verifyBeforeWrite = { assertEquals(field, monitor.currentField()) },
            )
            assertEquals(5, reads)
            assertEquals(listOf("文件传输助手"), writes)
        }
    }

    @Test
    fun pendingEditorCannotDisappearChangeIdentityOrBecomeAPassword() {
        val changes =
            listOf(
                sample(field = null) to "text target changed",
                sample(field = 9) to "text target changed",
                sample(owner = "other") to "text target changed",
                sample(window = 43) to "text target changed",
                sample(display = 7) to "the focused field is on another display",
                sample(password = true, editable = false) to "cannot safely insert into a password field",
            )
        for ((initial, _) in unavailableEditors()) {
            for ((changed, reason) in changes) {
                reads = 0
                now = 0L
                val monitor = gate { if (it == 1) initial else changed }
                blocked(reason) { monitor.awaitStableField() }
                assertEquals(2, reads)
                assertEquals(45L, now)
            }
        }
    }

    @Test
    fun onceReadyTheEditorCannotRegressEvenBrieflyBeforeWrite() {
        for ((changed, reason) in unavailableEditors()) {
            for (badRead in 2..3) {
                now = 0L
                reads = 0
                val monitor = gate { if (it == badRead) changed else sample() }
                blocked(reason) {
                    monitor.awaitStableField()
                    monitor.currentField()
                }
                assertEquals(badRead, reads)
                assertEquals(45L, now)
            }
        }
    }

    @Test
    fun unusableVirtualEditorAndUnfocusedMainWindowWithNodeFailImmediately() {
        val unfocused = gate { sample(focused = false) }
        blocked("no editable text field is focused") { unfocused.awaitStableField() }
        assertEquals(1, reads)
        assertEquals(0L, now)
        for ((initial, _) in unavailableEditors()) {
            val virtual =
                TextFocusGate(
                    displayId = 7,
                    read = {
                        sample(display = 7, editable = initial.editable, enabled = initial.enabled, visible = initial.visible)
                    },
                    checkOpen = {},
                    now = { now },
                    pause = { error("virtual editor cannot wait") },
                )
            blocked("no editable text field is focused") { virtual.awaitStableField() }
        }
    }

    @Test
    fun lateFocusLossNeverReacquiresOrEditsEvenIfTheNodeWouldReturn() {
        val monitor = gate { sample(nodeFocused = it != 1 && it != 4) }
        val field = monitor.awaitStableField()
        val writes = mutableListOf<String>()
        blocked(TEXT_NODE_FOCUS_LOST) {
            FocusedTextField(0, "", 0, 0).edit(
                0,
                "测试",
                false,
                setText = writes::add,
                setCursor = { error("cursor should not change") },
                verifyBeforeWrite = { assertEquals(field, monitor.currentField()) },
            )
        }
        assertEquals(4, reads)
        assertTrue(writes.isEmpty())
    }

    @Test
    fun `focus arrives in the same active window and writes mixed text exactly once`() {
        val monitor =
            gate {
                when (it) {
                    1 -> sample(field = null, focused = false)
                    2 -> sample(field = null)
                    else -> sample()
                }
            }
        val writes = mutableListOf<String>()
        val field = monitor.awaitStableField()
        assertEquals(8, field)
        assertEquals(4, reads)
        assertEquals(135L, now)
        FocusedTextField(0, "a", 1, 1).edit(0, "你好🌏", false, writes::add) { error("unexpected cursor change") }
        assertEquals(listOf("a你好🌏"), writes)
    }

    @Test
    fun `no known active application never waits for a different app to appear`() {
        val monitor = gate { if (it == 1) null else sample() }
        blocked("no focused window on the requested display") { monitor.awaitStableField() }
        assertEquals(1, reads)
        assertEquals(0L, now)
    }

    @Test
    fun `pending initial focus expires without a dispatch or helper restart`() {
        val monitor = gate { sample(field = null) }
        blocked("text focus did not stabilize") { monitor.awaitStableField() }
        assertEquals(450L, now)
        assertEquals(11, reads)
    }

    @Test
    fun `slow metadata cannot approve a field after timeout`() {
        val monitor =
            gate {
                if (it == 2) now += 451L
                sample()
            }
        blocked("text focus did not stabilize") { monitor.awaitStableField() }
        assertEquals(2, reads)
    }

    @Test
    fun `the same display and application window are required during focus acquisition`() {
        for (bad in listOf(sample(window = 43), sample(owner = "other"), sample(owner = ""), sample(window = -1))) {
            val monitor = gate { if (it % 2 == 1) sample(field = null, focused = false) else bad }
            blocked("text target changed") { monitor.awaitStableField() }
        }
        val monitor = gate { sample(display = 42) }
        blocked("the focused field is on another display") { monitor.awaitStableField() }
    }

    @Test
    fun `focus loss or another node aborts before dispatch even in the same window`() {
        for (bad in listOf(sample(field = 9), sample(field = null), sample(field = null, focused = false))) {
            val monitor = gate { if (it % 2 == 1) sample() else bad }
            blocked("text target changed") { monitor.awaitStableField() }
        }
        val monitor = gate { sample(field = null, focused = it % 2 == 1) }
        blocked("text target changed") { monitor.awaitStableField() }
    }

    @Test
    fun `password fields are rejected immediately including clear`() {
        val hidden = gate { sample(password = true) }
        blocked("cannot safely insert into a password field") { hidden.awaitStableField() }
        assertEquals(0L, now)
        val password = FocusedTextField(0, null, 0, 0, password = true)
        blocked("cannot safely insert into a password field") {
            password.edit(0, "你好", true, { error("wrote") }, { error("moved") })
        }
    }

    @Test
    fun `a change in editability or password state during validation cancels the edit`() {
        val monitor = gate { sample(editable = it == 1) }
        blocked(TEXT_EDITOR_NOT_READY) { monitor.awaitStableField() }
        val hidden = gate { sample(password = it > 3) }
        blocked("cannot safely insert into a password field") { hidden.awaitStableField() }
    }

    @Test
    fun `session closure and query exceptions do not log field values`() {
        val monitor = gate(open = { if (now > 0) error("private application detail") }) { sample() }
        blocked("text focus check interrupted") { monitor.awaitStableField() }
        val failure = gate { error("private field value") }
        blocked("text focus check interrupted") { failure.awaitStableField() }
    }

    @Test
    fun `focus lost after text was written prevents cursor restoration without another write`() {
        val monitor = gate { if (it < 3) sample() else sample(field = 9) }
        monitor.awaitStableField()
        val writes = mutableListOf<String>()
        val error =
            assertThrows(Failure::class.java) {
                FocusedTextField(0, "ab", 1, 1).edit(0, "中", false, writes::add) {
                    monitor.currentField()
                    error("cursor reached changed target")
                }
            }
        assertEquals(listOf("a中b"), writes)
        assertTrue(error.dispatched)
        assertFalse(error.recoverable)
        assertFalse(canRetryCommandAfterReconnect(error))
    }
}
