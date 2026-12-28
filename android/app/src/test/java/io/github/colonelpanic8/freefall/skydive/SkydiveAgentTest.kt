@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package io.github.colonelpanic8.freefall.skydive

import io.github.colonelpanic8.freefall.auth.str
import io.github.colonelpanic8.freefall.control.PortalCommand
import io.github.colonelpanic8.freefall.control.PortalCommandFailure
import io.github.colonelpanic8.freefall.control.ShizukuControlHost
import io.github.colonelpanic8.freefall.control.TEXT_EDITOR_HIDDEN
import io.github.colonelpanic8.freefall.control.TEXT_EDITOR_NOT_READY
import io.github.colonelpanic8.freefall.control.TEXT_NODE_FOCUS_PENDING
import io.github.colonelpanic8.freefall.control.TEXT_WRITE_UNVERIFIED
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SkydiveAgentTest {
    private val peer = FakePeer()
    private val agent = SkydiveAgent(peer, currentTimeMillis = { 1_000 })
    private val tap = ready("tap", """"type":"computer.click","button":"left"""")
    private val done = ready("done", """"type":"computer.hangup"""")

    @Test
    fun `post input frame needs both a newer sequence and a newer producer timestamp`() {
        assertTrue(FrameStamp(1, 50, 0, 0).fresh)
        assertFalse(FrameStamp(8, 120, 8, 100).fresh)
        assertFalse(FrameStamp(9, 90, 8, 100).fresh)
        assertFalse(FrameStamp(9, 100, 8, 100).fresh)
        assertTrue(FrameStamp(9, 101, 8, 100).fresh)
    }

    @Test
    fun `replayed IDs and older frames cannot issue a second tap`() =
        runTest {
            val move = ready("move", """"type":"computer.move","x":{"absolute":124},"y":{"relative":-200}""")
            peer.batch(move, tap)
            peer.batch(tap)
            peer.batch(ready("retry", """"type":"computer.click"""", 2_208_988_800_990L))
            peer.batch(done)
            val result = agent.run("Tap one button") {}
            assertEquals(SessionOutcome.COMPLETED, result.outcome)
            assertEquals(listOf("succeeded", "succeeded", "succeeded", "failed", "succeeded"), peer.statuses())
            assertEquals(
                """{"x":248,"y":600}""",
                peer.inputs
                    .single()
                    .params
                    .toString(),
            )
            assertEquals(1, agent.effects)
            assertEquals(1, peer.visuals.size)
            assertTrue(peer.closed)
        }

    @Test
    fun `text the screen refuses fails one command and leaves the session running`() =
        runTest {
            peer.execute = { if (peer.inputs.size == 1) throw SkydiveRejected("no text field is focused") }
            peer.batch(ready("type", """"type":"computer.text","text":"hello""""))
            peer.batch(tap)
            peer.batch(done)
            val result = agent.run("Type a search") {}
            assertEquals(SessionOutcome.COMPLETED, result.outcome)
            assertEquals(listOf("failed", "succeeded", "succeeded"), peer.statuses())
            assertEquals(1, agent.effects)
        }

    @Test
    fun `separate taps without capture timestamps need a post-input frame`() =
        runTest {
            peer.execute = { peer.frameAfterInput = false }
            peer.batch(tap, ready("same-batch", """"type":"computer.click""""))
            peer.batch(ready("next-batch", """"type":"computer.click""""))
            val result = async { agent.run("Tap once") {} }
            runCurrent()
            assertEquals(1, peer.inputs.size)
            assertFalse(result.isCompleted)
            peer.frameAfterInput = true
            peer.batch(done)
            assertEquals(SessionOutcome.COMPLETED, result.await().outcome)
            assertEquals(listOf("succeeded", "failed", "failed", "succeeded"), peer.statuses())
        }

    @Test
    fun `follow-ups interrupt a wait and gate input until input accepted`() =
        runTest {
            peer.batch(ready("sleep", """"type":"computer.sleep","ms":50000"""))
            val result = async { agent.run("One task") {} }
            runCurrent()
            agent.sendFollowUp("Use the bottom option")
            runCurrent()
            val request = peer.sent.first { it["type"]?.jsonPrimitive?.content == "input.text.append" }
            assertEquals("Use the bottom option", request["text"]?.jsonPrimitive?.content)
            peer.event("""{"type":"input.accepted","client_event_id":"other"}""")
            peer.batch(ready("before", """"type":"computer.click""""))
            peer.event("""{"type":"input.accepted","client_event_id":${request["event_id"]}}""")
            peer.batch(tap)
            peer.batch(done)
            assertEquals(SessionOutcome.COMPLETED, result.await().outcome)
            assertEquals(listOf("failed", "failed", "succeeded", "succeeded"), peer.statuses())
        }

    @Test
    fun `stop waits for accepted input and skips subsequent inputs`() =
        runTest {
            val writing = CompletableDeferred<Unit>()
            peer.execute = { writing.await() }
            peer.batch(tap, ready("next", """"type":"computer.click""""))
            val result = async { agent.run("Two taps") {} }
            runCurrent()
            assertEquals(1, peer.inputs.size)
            agent.cancel()
            runCurrent()
            assertFalse(peer.closed)
            writing.complete(Unit)
            val ended = result.await()
            assertEquals(SessionOutcome.COMPLETED, ended.outcome)
            assertTrue(peer.closed)
            assertEquals(1, agent.effects)
            assertEquals(1, peer.inputs.size)
        }

    @Test
    fun `safety block stops session and displays stop reason`() =
        runTest {
            peer.event("""{"type":"computer.safety.started"}""")
            peer.batch(tap)
            peer.event("""{"type":"computer.safety.finished","outcome":"blocked","explanation":"private"}""")
            peer.batch(done)
            val result = agent.run("Tap") {}
            assertEquals(SessionOutcome.FAILED, result.outcome)
            assertTrue(peer.closed)
            assertEquals(listOf("Freefall stopped. OpenAI blocked an action."), peer.stopReasons)
            assertEquals(emptyList<PortalCommand>(), peer.inputs)
        }

    @Test
    fun `reply labels update both in-app state and overlay reply peek`() =
        runTest {
            peer.batch(ready("reply", """"type":"computer.ink","tool":"text1","text":"Tap the gear icon","points":["40,90"]"""))
            peer.batch(done)
            val replies = mutableListOf<String>()
            val result = agent.run("Where are settings?") { it.latestReply?.let(replies::add) }
            assertEquals(SessionOutcome.COMPLETED, result.outcome)
            assertEquals("Tap the gear icon", replies.last())
            assertEquals(listOf("Tap the gear icon"), peer.replies)
            assertEquals("Tap the gear icon", (peer.drawn.single() as SkydiveInk.Mark).label)
        }

    @Test
    fun `local @ff zoom executes pinch, requires fresh frame, and rejects malformed @ff without typing`() =
        runTest {
            peer.supportsPinch = true
            peer.execute = { peer.frameAfterInput = false }
            peer.batch(
                ready("z1", """"type":"computer.text","text":"@ff zoom in 250,500""""),
                ready("z2", """"type":"computer.text","text":"@ff zoom in""""),
            )
            peer.batch(ready("z3", """"type":"computer.text","text":"@ff zoom out""""))
            val result = async { agent.run("Zoom in on the map") {} }
            runCurrent()
            assertEquals(1, peer.inputs.size)
            assertEquals("pinch", peer.inputs.single().method)
            assertTrue(peer.visuals.single() is InputVisual.Pinch)
            peer.frameAfterInput = true
            peer.batch(ready("bad", """"type":"computer.text","text":"@ff bogus""""))
            peer.batch(done)
            val ended = result.await()
            assertEquals(SessionOutcome.COMPLETED, ended.outcome)
            assertEquals(listOf("succeeded", "failed", "failed", "failed", "succeeded"), peer.statuses())
            assertEquals(1, peer.inputs.size)
            assertEquals("pinch", ended.steps.first().kind)
        }

    @Test
    fun `interrupt abandons pending inputs and queued batches and reopens on a fresh connection`() =
        runTest {
            peer.batch(
                ready("sleep", """"type":"computer.sleep","ms":50000"""),
                ready("skipped", """"type":"computer.click""""),
            )
            val result = async { agent.run("Wait then tap") {} }
            runCurrent()
            val old = peer.events
            peer.batch(tap)
            peer.batch(done)
            agent.sendFollowUp("Stale follow-up")
            agent.interruptCurrentWork()
            agent.sendFollowUp("Fresh request")
            runCurrent()
            assertFalse(result.isCompleted)
            assertEquals(1, peer.reconnections)
            assertTrue(peer.events !== old)
            assertTrue(peer.inputs.isEmpty())
            val followUp = peer.sent.single { it.str("type") == "input.text.append" }
            assertEquals("Fresh request", followUp.str("text"))
            peer.batch(ready("tooEarly", """"type":"computer.click""""))
            peer.event("""{"type":"input.accepted","client_event_id":${followUp["event_id"]}}""")
            peer.batch(tap)
            peer.batch(done)
            assertEquals(SessionOutcome.COMPLETED, result.await().outcome)
            assertEquals(listOf("failed", "succeeded", "succeeded"), peer.statuses())
            assertEquals(1, peer.inputs.size)
        }

    @Test
    fun `interrupt while previewing an input prevents dispatch and drops late acknowledgments`() =
        runTest {
            val phases = mutableListOf<SessionPhase>()
            peer.onShowInput = { awaitCancellation() }
            peer.batch(tap)
            val result = async { agent.run("Tap") { phases += it.phase } }
            runCurrent()
            assertEquals(1, peer.visuals.size)
            val old = peer.events
            agent.interruptCurrentWork()
            runCurrent()
            old.trySend("""{"type":"input.accepted","client_event_id":"late"}""")
            old.trySend("""{"type":"computer.label.updated","text":"Stale reply"}""")
            runCurrent()
            assertEquals(SessionPhase.LISTENING, phases.last())
            assertTrue(peer.inputs.isEmpty())
            assertTrue(peer.replies.isEmpty())
            peer.batch(done)
            assertEquals(SessionOutcome.COMPLETED, result.await().outcome)
        }

    @Test
    fun `interrupt discards held modifiers even for a command already dispatched`() =
        runTest {
            val accepted = CompletableDeferred<Unit>()
            peer.execute = { accepted.await() }
            peer.batch(tap, ready("queued", """"type":"computer.text","text":"old""""))
            val result = async { agent.run("Type") {} }
            runCurrent()
            agent.interruptCurrentWork()
            runCurrent()
            assertEquals(0, peer.reconnections)
            accepted.complete(Unit)
            runCurrent()
            assertEquals(1, peer.inputs.size)
            assertEquals(1, peer.reconnections)
            peer.batch(ready("hold", """"type":"computer.hold","key":"shift""""))
            runCurrent()
            assertEquals(
                1,
                peer.sent
                    .last()["held_modifiers"]
                    ?.jsonArray
                    ?.size,
            )
            agent.interruptCurrentWork()
            runCurrent()
            peer.batch(ready("new", """"type":"computer.text","text":"fresh""""))
            peer.batch(done)
            assertEquals(SessionOutcome.COMPLETED, result.await().outcome)
            assertTrue(
                peer.sent
                    .last()
                    .getValue("held_modifiers")
                    .jsonArray
                    .isEmpty(),
            )
            assertEquals(2, peer.inputs.size)
        }

    @Test
    fun `pre-dispatch Shizuku failure stops session with exact reason and stop notice`() =
        runTest {
            peer.execute = { throw SkydiveFailure(ShizukuControlHost.SERVER_STOPPED, inputUncertain = false) }
            peer.batch(tap)
            val result = agent.run("Tap once") {}
            assertEquals(SessionOutcome.FAILED, result.outcome)
            assertEquals(ShizukuControlHost.SERVER_STOPPED, result.summary)
            assertEquals(listOf(ShizukuControlHost.SERVER_STOPPED), peer.stopReasons)
            assertEquals("not_dispatched", result.steps.single().status)
        }

    @Test
    fun `uncertain Shizuku failure preserves diagnosis instead of generic unknown text`() =
        runTest {
            peer.execute = {
                throw SkydiveFailure(ShizukuControlHost.HELPER_STOPPED_DURING_INPUT, inputUncertain = true)
            }
            peer.batch(tap)
            val result = agent.run("Tap once") {}
            assertEquals(SessionOutcome.UNKNOWN, result.outcome)
            assertEquals(ShizukuControlHost.HELPER_STOPPED_DURING_INPUT, result.summary)
            assertEquals(listOf(ShizukuControlHost.HELPER_STOPPED_DURING_INPUT), peer.stopReasons)
            assertEquals("outcome_unknown", result.steps.single().status)
        }

    @Test
    fun `stream failure after connecting displays stop notice with exact reason`() =
        runTest {
            peer.onStream = { throw SkydiveFailure(ShizukuControlHost.SERVER_STOPPED) }
            val result = agent.run("Watch screen") {}
            assertEquals(SessionOutcome.FAILED, result.outcome)
            assertEquals(ShizukuControlHost.SERVER_STOPPED, result.summary)
            assertEquals(listOf(ShizukuControlHost.SERVER_STOPPED), peer.stopReasons)
        }

    @Test
    fun `screen control failure messages distinguish repaired, partial, and semantic failures`() {
        val repaired =
            formatScreenControlFailure(
                "shizuku",
                PortalCommandFailure("touch was not accepted", dispatched = false, recoverable = true, repaired = true),
            )
        assertTrue(repaired.contains("even after restarting Freefall's Shizuku helper"))
        assertTrue(repaired.contains("Open Shizuku and restart it"))

        val partial =
            formatScreenControlFailure(
                "shizuku",
                PortalCommandFailure("the gesture was only partly delivered", dispatched = true, recoverable = true, repaired = false),
            )
        assertTrue(partial.contains("Check the screen"))
        assertTrue(partial.contains("restart Shizuku"))

        val semantic =
            formatScreenControlFailure(
                "shizuku",
                PortalCommandFailure("no text field is focused", dispatched = false, recoverable = false, repaired = false),
            )
        assertFalse(semantic.contains("Shizuku"))
        assertTrue(semantic.contains("no text field is focused"))

        val portalDefault = formatScreenControlFailure("portal", PortalCommandFailure("accessibility timeout"))
        assertTrue(portalDefault.contains("accessibility timeout"))
        assertTrue(portalDefault.contains("Check the screen"))
    }

    private val panel = SkydiveDisplay(500, 1000, 1000, 2000)
    private val row = listOf(75, 180, 300)

    private fun digit(
        index: Int,
        capture: Long = 0L,
    ) = ready("digit-$index", """"type":"computer.click","x":${row[index]},"y":620""", capture)

    private fun sample(
        generation: Long,
        atMs: Long,
        change: (IntArray) -> Unit = {},
    ): TapFrame {
        val pixels = IntArray(125 * 250)
        change(pixels)
        return TapFrame(0L, generation, atMs * 1_000_000, panel, pixels)
    }

    private fun TestScope.calculator(
        frameDelay: Long = 100L,
        redraw: (IntArray) -> Unit = {},
    ): SkydiveAgent {
        peer.tapFrame = sample(0, 0)
        peer.execute = {
            val generation = 2L * peer.inputs.size
            peer.frameAfterInput = false
            launch {
                repeat(28) {
                    delay(frameDelay)
                    if (peer.inputs.size * 2L != generation || peer.closed) return@launch
                    peer.tapFrame =
                        sample(generation, testScheduler.currentTime) { pixels ->
                            // Only the result changes, away from the keypad.
                            pixels.fill(0xffffff, 20, 20 + generation.toInt() * 16)
                            redraw(pixels)
                        }
                    peer.frameAfterInput = true
                }
            }
        }
        return SkydiveAgent(peer, nanoTime = { testScheduler.currentTime * 1_000_000 }, currentTimeMillis = { 1_000 })
    }

    @Test
    fun `three separate taps in one update wait for two fresh frames each and never replay an ID`() =
        runTest {
            val live = calculator()
            peer.batch(digit(0), digit(1), digit(2))
            peer.batch(digit(2))
            peer.batch(done)
            val result = async { live.run("789") {} }
            runCurrent()
            assertEquals(1, peer.inputs.size)
            advanceTimeBy(180)
            assertEquals(1, peer.inputs.size)
            advanceTimeBy(110)
            assertEquals(2, peer.inputs.size)
            assertEquals(3, result.await().effects)
            assertEquals(
                row.map { it * 2 },
                peer.inputs.map {
                    it.params
                        .getValue("x")
                        .jsonPrimitive.content
                        .toInt()
                },
            )
            assertTrue(peer.statuses().all { it == "succeeded" })
        }

    @Test
    fun `slow frame arriving after the first receipt can unlock the second batch`() =
        runTest {
            val live = calculator(frameDelay = 510)
            peer.batch(digit(0))
            peer.batch(digit(1))
            peer.batch(done)
            assertEquals(2, live.run("78") {}.effects)
            assertEquals(listOf("succeeded", "succeeded", "succeeded"), peer.statuses())
        }

    @Test
    fun `two seconds of sleep followed by a new click still validates the new picture`() =
        runTest {
            val live = calculator()
            peer.batch(digit(0), ready("sleep", """"type":"computer.sleep","ms":2000"""), digit(1))
            peer.batch(done)
            assertEquals(2, live.run("78") {}.effects)
        }

    @Test
    fun `unchanged generation times out without a second click`() =
        runTest {
            val live = calculator()
            peer.execute = { peer.frameAfterInput = false }
            peer.batch(digit(0), digit(1), digit(2))
            peer.batch(done)
            val result = live.run("789") {}
            assertEquals(1, result.effects)
            assertEquals(1, peer.inputs.size)
            assertTrue(result.steps[1].detail.contains("No new frame"))
            assertEquals("not_dispatched", result.steps[1].status)
        }

    @Test
    fun `a new page blocks the remaining taps`() =
        runTest {
            val live = calculator { it.fill(0xffffff) }
            peer.batch(digit(0), digit(1), digit(2))
            peer.batch(done)
            val result = live.run("789") {}
            assertEquals(1, result.effects)
            assertTrue(result.steps[1].detail.contains("changed"))
        }

    @Test
    fun `one replaced button blocks a queued tap even when the rest stays the same`() =
        runTest {
            val live = calculator { it[155 * 125 + 45] = 0xffffff }
            peer.batch(digit(0), digit(1))
            peer.batch(done)
            assertEquals(1, live.run("78") {}.effects)
        }

    @Test
    fun `safety check queued during a frame wait stops dispatch`() =
        runTest {
            val live = calculator()
            launch {
                delay(150)
                peer.tapBlocked = true
            }
            peer.batch(digit(0), digit(1))
            peer.batch(done)
            assertEquals(1, live.run("78") {}.effects)
        }

    @Test
    fun `leaving the shared screen while waiting stops the tap`() =
        runTest {
            val live = calculator()
            launch {
                delay(130)
                peer.visibleSinceMillis = null
                delay(120)
                peer.visibleSinceMillis = 250L
                peer.batch(done)
            }
            peer.batch(digit(0), digit(1))
            assertEquals(1, live.run("78") {}.effects)
        }

    @Test
    fun `stop during a frame wait never sends the second tap`() =
        runTest {
            val live = calculator()
            peer.batch(digit(0), digit(1))
            val result = async { live.run("78") {} }
            advanceTimeBy(120)
            live.cancel()
            result.await()
            assertEquals(1, peer.inputs.size)
        }

    @Test
    fun `older remote capture still cannot issue another tap`() =
        runTest {
            val live = calculator()
            peer.batch(digit(0))
            peer.batch(digit(1, 2_208_988_800_990L))
            peer.batch(done)
            val result = live.run("78") {}
            assertEquals(1, result.effects)
            assertTrue(result.steps[1].detail.contains("Stale capture"))
        }

    @Test
    fun `queued next batch fails after page change even if frame arrived before acknowledgment`() =
        runTest {
            val live = calculator { it.fill(0xffffff) }
            peer.batch(digit(0))
            peer.batch(digit(1))
            peer.batch(done)
            val result = live.run("78") {}
            assertEquals(1, result.effects)
            assertTrue(result.steps[1].detail.contains("changed"))
        }

    @Test
    fun `queued safety check before preview returns prevents even the first phone tap`() =
        runTest {
            val live = calculator()
            peer.onShowInput = { peer.tapBlocked = true }
            peer.batch(digit(0), digit(1))
            peer.batch(done)
            assertEquals(0, live.run("78") {}.effects)
            assertTrue(peer.inputs.isEmpty())
        }

    @Test
    fun `a new remote capture can address a changed screen in an independent batch`() =
        runTest {
            val live = calculator { it.fill(0xffffff) }
            peer.batch(digit(0))
            peer.batch(digit(1, 2_208_988_801_101L))
            peer.batch(done)
            assertEquals(2, live.run("78") {}.effects)
        }

    @Test
    fun `third button changed after first tap stays blocked even when second tap is safe`() =
        runTest {
            val live = calculator { it[155 * 125 + 75] = 0xffffff }
            peer.batch(digit(0), digit(1), digit(2))
            peer.batch(done)
            val result = live.run("789") {}
            assertEquals(2, result.effects)
            assertEquals("not_dispatched", result.steps.last().status)
            assertTrue(
                result.steps
                    .last()
                    .detail
                    .contains("changed"),
            )
        }

    @Test
    fun `a single gesture per command still works with pointer moves and a shared capture in one batch`() =
        runTest {
            val live = calculator()
            val capture = 2_208_988_800_950L
            peer.batch(
                digit(0, capture),
                ready("move-8", """"type":"computer.move","x":180,"y":620""", capture),
                ready("press-8", """"type":"computer.click"""", capture),
                ready("move-9", """"type":"computer.move","x":300,"y":620""", capture),
                ready("press-9", """"type":"computer.click"""", capture),
            )
            peer.batch(done)
            assertEquals(3, live.run("789") {}.effects)
            assertTrue(peer.statuses().all { it == "succeeded" })
            assertEquals(3, peer.inputs.size)
        }

    @Test
    fun `nine calculator buttons retain order across a single batch with stable frames`() =
        runTest {
            val live = calculator()
            val buttons = listOf(790, 620, 450).flatMap { y -> row.map { x -> x to y } }
            val items =
                buttons.mapIndexed { i, (x, y) ->
                    ready("k$i", """"type":"computer.click","x":$x,"y":$y""")
                }
            peer.batch(*items.toTypedArray())
            peer.batch(done)
            val result = live.run("123456789") {}
            assertEquals(9, result.effects)
            val touched =
                peer.inputs.map {
                    it.params
                        .getValue("x")
                        .jsonPrimitive.content
                        .toInt() to
                        it.params
                            .getValue("y")
                            .jsonPrimitive.content
                            .toInt()
                }
            assertEquals(buttons.map { (x, y) -> x * 2 to y * 2 }, touched)
            assertTrue(result.steps.drop(1).all { it.waitMs >= 160 && !it.retried && it.status == "ok" })
            assertTrue(
                result.steps
                    .last()
                    .phoneLogLine()
                    .contains("等待画面"),
            )
        }

    @Test
    fun `slow screens get additional time only while frames are arriving`() =
        runTest {
            val live = calculator(frameDelay = 940)
            peer.batch(digit(0), digit(1), digit(2))
            peer.batch(done)
            val result = live.run("789") {}
            assertEquals(3, result.effects)
            assertTrue(result.steps[1].waitMs in 1_850..2_400)
        }

    @Test
    fun `a frozen frame cannot extend the deadline or trigger a retry`() =
        runTest {
            val live = calculator()
            peer.execute = {
                peer.frameAfterInput = false
                launch {
                    delay(130)
                    peer.frameAfterInput = true
                    peer.tapFrame = sample(2, 130)
                }
            }
            peer.batch(digit(0), digit(1))
            peer.batch(done)
            val result = live.run("78") {}
            assertEquals(1, result.effects)
            assertTrue(result.steps.last().waitMs in 1_400..1_500)
            assertEquals("Waiting for stable target", result.steps.last().reason)
        }

    @Test
    fun `explicit click count guards every repetition and never repeats an acknowledged ID`() =
        runTest {
            val live = calculator()
            val three = ready("triple", """"type":"computer.click","x":180,"y":620,"count":3""")
            peer.batch(three)
            peer.batch(three)
            peer.batch(done)
            assertEquals(3, live.run("888") {}.effects)
            assertEquals(3, peer.inputs.size)
            assertEquals(listOf("succeeded", "succeeded", "succeeded"), peer.statuses())
        }

    @Test
    fun `explicit triple click stops after page change and reports partial input accurately`() =
        runTest {
            val live = calculator { it.fill(0xffffff) }
            peer.batch(ready("triple", """"type":"computer.click","x":180,"y":620,"count":3"""))
            peer.batch(done)
            val result = live.run("888") {}
            assertEquals(1, peer.inputs.size)
            assertEquals(1, result.effects)
            assertEquals(listOf("failed", "succeeded"), peer.statuses())
            assertEquals("Screen or target changed", result.steps.last().reason)
            assertFalse(result.steps.last().retried)
        }

    @Test
    fun `focus errors give no private data to the log`() =
        runTest {
            val live = calculator()
            peer.execute = { throw SkydiveFailure("text refused", actionReason = "text focus did not stabilize") }
            peer.batch(ready("write", """"type":"computer.text","text":"保密订单七号""""))
            val result = live.run("write") {}
            assertEquals(1, peer.inputs.size)
            assertEquals("not_dispatched", result.steps.single().status)
            val text = result.steps.single().phoneLogLine()
            assertTrue(text.contains("输入焦点未稳定"))
            assertFalse(text.contains("保密订单"))
            assertFalse(
                result.steps
                    .single()
                    .toString()
                    .contains("保密订单"),
            )
        }

    @Test
    fun `safety event while showing preview prevents typing and submitting`() =
        runTest {
            val live = calculator()
            peer.onShowInput = { peer.tapBlocked = true }
            peer.batch(
                digit(0),
                ready("write", """"type":"computer.text","text":"你好""""),
                ready("enter", """"type":"computer.press","key":"enter""""),
            )
            peer.batch(done)
            val result = live.run("type") {}
            assertEquals(0, peer.inputs.size)
            assertEquals(3, result.steps.size)
            assertTrue(result.steps.all { it.status == "not_dispatched" })
        }

    @Test
    fun `one successful transport retry is visible and is not a new command`() =
        runTest {
            val live = calculator()
            peer.retriedInput = true
            peer.batch(digit(0))
            peer.batch(digit(0))
            peer.batch(done)
            val result = live.run("7") {}
            assertEquals(1, result.effects)
            assertTrue(result.steps.single().retried)
            assertTrue(
                result.steps
                    .single()
                    .phoneLogLine()
                    .contains("已重试一次"),
            )
        }

    private enum class VirtualSurface {
        ACTIVE,
        STATIC,
        FROZEN,
        REUSED_TIMESTAMP,
        REUSED_SEQUENCE,
        NO_BARRIER,
        SWAPPED_PAGE,
        MANUAL,
        SAFETY,
    }

    // Shizuku keeps a 720x1600 display alive independently of the phone's foreground.
    // Model both a new buffer and repeated reads of the same Image at 10 fps.
    private fun TestScope.voiceCalculator(
        surface: VirtualSurface = VirtualSurface.ACTIVE,
        frameDelay: Long = 100L,
    ): SkydiveAgent {
        val screen = SkydiveDisplay(576, 1280, 720, 1600)
        val baseTime = 8_000_000_000L
        var sequence = 3L
        var requested = 0L
        peer.screen = screen
        peer.backend = "shizuku-virtual"
        peer.visibleSinceMillis = 800
        peer.epoch = 0L
        peer.onRedraw = { requested = it }

        fun now() = testScheduler.currentTime * 1_000_000L

        fun sample(
            stamp: FrameStamp,
            generation: Long,
        ): TapFrame {
            val pixels = IntArray(screen.width / 4 * (screen.height / 4))
            pixels.fill(0xeeeeee, 64, 64 + generation.toInt() * 24)
            if (surface == VirtualSurface.SWAPPED_PAGE && generation > 0) pixels.fill(0xffffff)
            return TapFrame(800, generation, now(), screen, pixels, stamp)
        }
        peer.tapFrame = sample(FrameStamp(sequence, baseTime - 1L, 0L, 0L), 0L)
        peer.execute = {
            val generation = 2L * peer.inputs.size
            val inputSeq = sequence
            val barrier = now() + baseTime
            val inputTime = if (surface == VirtualSurface.NO_BARRIER) 0L else barrier
            var produced = barrier
            peer.frameAfterInput = false
            launch {
                repeat(40) { index ->
                    delay(frameDelay)
                    if (peer.inputs.size * 2L != generation || peer.closed) return@launch
                    val fresh =
                        index == 0 ||
                            when (surface) {
                                VirtualSurface.FROZEN -> false
                                VirtualSurface.STATIC -> requested == sequence
                                else -> true
                            }
                    if (fresh) {
                        if (index == 0 || surface != VirtualSurface.REUSED_TIMESTAMP) produced = baseTime + now()
                        if (index == 0 || surface != VirtualSurface.REUSED_SEQUENCE) sequence++
                    }
                    if (index == 1 && surface == VirtualSurface.MANUAL) peer.epoch = generation + 2L
                    if (index == 1 && surface == VirtualSurface.SAFETY) peer.tapBlocked = true
                    peer.tapFrame = sample(FrameStamp(sequence, produced, inputSeq, inputTime), generation)
                    peer.frameAfterInput = true
                }
            }
        }
        return SkydiveAgent(peer, nanoTime = ::now, currentTimeMillis = { 1_000 + testScheduler.currentTime })
    }

    @Test
    fun `only phone and virtual Shizuku routes opt into tap validation`() {
        assertTrue(tracksPhoneTaps("independent", detached = false, television = false))
        assertFalse(tracksPhoneTaps("independent", detached = true, television = false))
        assertFalse(tracksPhoneTaps("independent", detached = false, television = true))
        assertTrue(tracksPhoneTaps("shizuku-virtual", detached = true, television = false))
        assertTrue(tracksPhoneTaps("shizuku", detached = false, television = false))
        assertFalse(tracksPhoneTaps("shizuku", detached = true, television = false))
        assertFalse(tracksPhoneTaps("shizuku-virtual", detached = true, television = true))
        assertFalse(tracksPhoneTaps("portal", detached = false, television = false))
    }

    @Test
    fun `voice virtual calculator nine distinct taps use display coordinates with new buffers`() =
        runTest {
            val live = voiceCalculator()
            val buttons = listOf(1040, 912, 784).flatMap { y -> listOf(88, 220, 356).map { x -> x to y } }
            val items =
                buttons.mapIndexed { i, (x, y) ->
                    ready("v$i", """"type":"computer.click","x":$x,"y":$y""", 2_208_988_800_950L)
                }
            peer.batch(*items.toTypedArray())
            peer.batch(*items.toTypedArray())
            peer.batch(done)
            val result = live.run("123456789") {}
            assertEquals(9, result.effects)
            assertEquals(
                buttons.map { (x, y) -> x * 5 / 4 to y * 5 / 4 },
                peer.inputs.map {
                    it.params
                        .getValue("x")
                        .jsonPrimitive.content
                        .toInt() to
                        it.params
                            .getValue("y")
                            .jsonPrimitive.content
                            .toInt()
                },
            )
            assertTrue(result.steps.drop(1).all { it.waitMs >= 160 && it.phoneLogLine().contains("Shizuku 虚拟屏") })
            assertTrue(peer.redraws.isEmpty())
        }

    @Test
    fun `voice second batch on a static calculator requests one real new composition per continuation`() =
        runTest {
            val live = voiceCalculator(VirtualSurface.STATIC)
            peer.batch(digit(0))
            peer.batch(ready("pause", """"type":"computer.sleep","ms":800"""), digit(1))
            peer.batch(digit(2))
            peer.batch(done)
            assertEquals(3, live.run("789") {}.effects)
            assertEquals(listOf(4L, 6L), peer.redraws)
        }

    @Test
    fun `voice move and click after another click remains ordered`() =
        runTest {
            val live = voiceCalculator()
            peer.batch(
                digit(0),
                ready("move", """"type":"computer.move","x":180,"y":620"""),
                ready("next", """"type":"computer.click""""),
                digit(2),
            )
            peer.batch(done)
            assertEquals(3, live.run("789") {}.effects)
            assertEquals(
                listOf(93, 225, 375),
                peer.inputs.map {
                    it.params
                        .getValue("x")
                        .jsonPrimitive.content
                        .toInt()
                },
            )
        }

    @Test
    fun `voice repeated tap count waits each time and ignores a repeated command id`() =
        runTest {
            val live = voiceCalculator(VirtualSurface.STATIC)
            val repeat = ready("three", """"type":"computer.click","x":220,"y":784,"count":3""")
            peer.batch(repeat)
            peer.batch(repeat)
            peer.batch(done)
            val result = live.run("888") {}
            assertEquals(3, result.effects)
            assertTrue(result.steps.drop(1).all { it.waitMs >= 300 })
            assertEquals(2, peer.redraws.size)
        }

    @Test
    fun `voice slow images still permit a stable follow-up`() =
        runTest {
            val live = voiceCalculator(frameDelay = 930L)
            peer.batch(digit(0), digit(1))
            peer.batch(done)
            val result = live.run("78") {}
            assertEquals(2, result.effects)
            assertTrue(result.steps.last().waitMs >= 1_850L)
        }

    private fun checkVirtualStop(
        surface: VirtualSurface,
        expected: String,
    ) = runTest {
        val live = voiceCalculator(surface)
        peer.batch(digit(0), digit(1), digit(2))
        peer.batch(done)
        val result = live.run("789") {}
        assertEquals(1, result.effects)
        assertEquals(1, peer.inputs.size)
        assertEquals(expected, result.steps[1].reason)
        assertEquals("not_dispatched", result.steps[1].status)
        assertTrue(result.steps[1].phoneLogLine().contains("Shizuku 虚拟屏"))
        assertEquals("Previous command failed", result.steps[2].reason)
        assertTrue(peer.redraws.size <= 2)
    }

    @Test
    fun `rereading the same virtual buffer never authorizes a tap`() = checkVirtualStop(VirtualSurface.FROZEN, "Virtual frame not stable")

    @Test
    fun `new sequence with a reused producer timestamp does not count twice`() =
        checkVirtualStop(VirtualSurface.REUSED_TIMESTAMP, "Virtual frame not stable")

    @Test
    fun `new timestamp without a new virtual sequence cannot authorize a tap`() =
        checkVirtualStop(VirtualSurface.REUSED_SEQUENCE, "Virtual frame not stable")

    @Test
    fun `missing input barrier blocks the voice continuation`() = checkVirtualStop(VirtualSurface.NO_BARRIER, "No new virtual frame")

    @Test
    fun `voice calculator page replacement blocks remaining taps`() =
        checkVirtualStop(VirtualSurface.SWAPPED_PAGE, "Screen or target changed")

    @Test
    fun `manual input on the preview cancels a pending voice continuation`() =
        checkVirtualStop(VirtualSurface.MANUAL, "Virtual input changed")

    @Test
    fun `safety check interrupts pending virtual tap`() = checkVirtualStop(VirtualSurface.SAFETY, "Tap interrupted")

    @Test
    fun `manual preview change between aiming and dispatch cancels the first tap`() =
        runTest {
            val live = voiceCalculator()
            peer.onShowInput = { peer.epoch = 2L }
            peer.batch(digit(0))
            peer.batch(done)
            assertEquals(0, live.run("7") {}.effects)
            assertTrue(peer.inputs.isEmpty())
        }

    private fun virtualVoice() {
        peer.backend = "shizuku-virtual"
        peer.supportsPinch = true
    }

    @Test
    fun `home page open is once only and rejects pending text until a fresh app frame`() =
        runTest {
            virtualVoice()
            val open = ready("open", """"type":"computer.text","text":"@ff open 计算器"""")
            val text = """"type":"computer.text","text":"计算器""""
            peer.execute = { peer.frameAfterInput = false }
            peer.batch(open, ready("queued", text))
            peer.batch(open)
            peer.batch(ready("late", text))
            peer.batch(done)
            val result = agent.run("") {}
            assertEquals(SessionOutcome.COMPLETED, result.outcome)
            assertEquals(listOf("apps/open"), peer.inputs.map { it.method })
            assertEquals(listOf("succeeded", "failed", "succeeded", "failed", "succeeded"), peer.statuses())
            val log = result.steps.first().phoneLogLine()
            assertTrue(log.contains("按名称启动应用"))
            assertFalse(log.contains("计算器"))
        }

    @Test
    fun `undelivered focus refusal keeps listening, drops pending keys and accepts next request`() =
        runTest {
            virtualVoice()
            val live = voiceCalculator()
            val query = ready("input", """"type":"computer.text","text":"计算器"""")
            val reason = "no focused window on the requested display"
            peer.execute = {
                if (peer.inputs.last().method == "keyboard/input") throw SkydiveRejected(reason)
            }
            peer.batch(ready("focus", """"type":"computer.click","x":125,"y":69"""))
            peer.batch(query, ready("enter", """"type":"computer.press","key":"enter""""))
            peer.batch(query)
            peer.batch(ready("follow", """"type":"computer.text","text":"@ff open 计算器""""))
            peer.batch(done)
            val result = live.run("") {}
            assertEquals(SessionOutcome.COMPLETED, result.outcome)
            assertTrue(peer.stopReasons.isEmpty())
            assertEquals(listOf("tap", "keyboard/input", "apps/open"), peer.inputs.map { it.method })
            assertEquals(listOf("succeeded", "failed", "failed", "failed", "succeeded", "succeeded"), peer.statuses())
            assertEquals(reason, result.steps[1].reason)
            assertEquals("not_dispatched", result.steps[1].status)
            assertEquals(2, result.effects)
        }

    @Test
    fun `ambiguous app choice blocks stale commands and exposes no names`() =
        runTest {
            virtualVoice()
            peer.execute = {
                if (peer.inputs.last().method == "apps/open") throw SkydiveRejected("multiple apps match")
            }
            peer.batch(ready("ambiguous", """"type":"computer.text","text":"@ff open 私密应用""""))
            peer.batch(ready("old", """"type":"computer.click"""", 2_208_988_800_990L))
            peer.batch(ready("browse", """"type":"computer.scroll","dy":200""", 2_208_988_801_100L))
            peer.batch(done)
            val result = agent.run("") {}
            assertEquals(listOf("apps/open", "swipe"), peer.inputs.map { it.method })
            assertEquals(SessionOutcome.COMPLETED, result.outcome)
            assertEquals("Stale capture", result.steps[1].reason)
            assertTrue(
                result.steps
                    .first()
                    .phoneLogLine()
                    .contains("同名应用"),
            )
            assertFalse(result.steps.toString().contains("私密应用"))
        }

    @Test
    fun `uncertain text still terminates without executing a follow-up launch`() =
        runTest {
            virtualVoice()
            peer.execute = { throw SkydiveFailure("input outcome unknown", inputUncertain = true) }
            peer.batch(ready("input", """"type":"computer.text","text":"测试""""))
            peer.batch(ready("follow", """"type":"computer.text","text":"@ff open 计算器""""))
            peer.batch(done)
            val result = agent.run("") {}
            assertEquals(SessionOutcome.UNKNOWN, result.outcome)
            assertEquals(listOf("keyboard/input"), peer.inputs.map { it.method })
        }

    @Test
    fun `voice launch then 789 follows a real virtual frame and never types digits`() =
        runTest {
            virtualVoice()
            val live = voiceCalculator()
            peer.batch(ready("open", """"type":"computer.text","text":"@ff open 计算器""""))
            peer.batch(digit(0), digit(1), digit(2))
            peer.batch(done)
            val result = live.run("打开计算器并依次点 7 8 9") {}
            assertEquals(SessionOutcome.COMPLETED, result.outcome)
            assertEquals(listOf("apps/open", "tap", "tap", "tap"), peer.inputs.map { it.method })
            assertEquals(4, result.effects)
            assertTrue(result.steps.all { it.status == "ok" })
            assertTrue(result.steps.takeLast(2).all { it.waitMs >= 160L })
        }

    @Test
    fun `voice launch then five separate taps on 8 are never merged or replayed`() =
        runTest {
            virtualVoice()
            val live = voiceCalculator(VirtualSurface.STATIC)
            peer.batch(ready("open", """"type":"computer.text","text":"@ff open Calculator""""))
            val presses =
                (1..5).map { ready("eight-$it", """"type":"computer.click","x":220,"y":784""") }.toTypedArray()
            peer.batch(*presses)
            peer.batch(*presses)
            peer.batch(done)
            val result = live.run("连续点击 8 五次") {}
            assertEquals(SessionOutcome.COMPLETED, result.outcome)
            assertEquals(6, result.effects)
            assertEquals(5, peer.inputs.count { it.method == "tap" })
            assertEquals(
                1,
                peer.inputs
                    .drop(1)
                    .distinct()
                    .size,
            )
        }

    @Test
    fun `safety check blocks virtual launch`() =
        runTest {
            virtualVoice()
            peer.event("""{"type":"computer.safety.started"}""")
            peer.batch(ready("open", """"type":"computer.text","text":"@ff open 计算器""""))
            peer.event("""{"type":"computer.safety.finished","outcome":"blocked"}""")
            peer.batch(done)
            val result = agent.run("") {}
            assertEquals(SessionOutcome.FAILED, result.outcome)
            assertTrue(peer.inputs.isEmpty())
        }

    private fun TestScope.mainAgent(): SkydiveAgent {
        peer.backend = "shizuku"
        peer.epoch = 0L
        peer.tapFrame = sample(0, testScheduler.currentTime)
        return SkydiveAgent(
            peer,
            nanoTime = { testScheduler.currentTime * 1_000_000L },
            currentTimeMillis = { testScheduler.currentTime + 1_000L },
        )
    }

    @Test
    fun mainWakeWaitsForScreenAndIsCancellable() =
        runTest {
            val live = mainAgent()
            val gate = CompletableDeferred<Unit>()
            peer.onScreenStart = { gate.await() }
            peer.batch(tap)
            val progress = mutableListOf<SessionPhase>()
            val result = async { live.run("") { progress += it.phase } }
            runCurrent()
            assertTrue(progress.all { it == SessionPhase.CONNECTING })
            assertTrue(peer.inputs.isEmpty())
            live.cancel()
            gate.complete(Unit)
            result.await()
            assertTrue(peer.inputs.isEmpty())
            assertTrue(peer.closed)
        }

    @Test
    fun mainWarmupRequiresTwoCurrentSamplesOnSameSurface() {
        val gate = MainScreenWarmup()

        fun ready(
            token: Long,
            ms: Long,
            epoch: Long = 0,
            age: Long = 0,
        ) = gate.ready(TapFrame(token, epoch, ms * 1_000_000L, panel, IntArray(125 * 250)), (ms + age) * 1_000_000L)
        assertFalse(ready(0, 1))
        assertFalse(ready(0, 1))
        assertFalse(ready(10, 100))
        assertFalse(ready(10, 105))
        assertTrue(ready(10, 200))
        assertFalse(ready(10, 280, 1))
        assertFalse(ready(10, 360, 2))
        assertFalse(ready(10, 480, 2, 501))
        assertFalse(ready(10, 1000, 2))
        assertTrue(ready(10, 1100, 2))
    }

    @Test
    fun mainScreenShowsTheHiddenFailureAndRefreshesBeforeReportingIt() =
        runTest {
            val live = mainAgent()
            val origin = 2_208_988_800_000L
            val hidden = ready("cursor", """"type":"computer.move","x":170""", origin - 8)
            val visible = (0..3).map { ready("drag$it", """"type":"computer.drag","x":120,"y":450""", origin + 1) }
            peer.batch(hidden, *visible.toTypedArray(), digit(1, origin + 1))
            peer.batch(ready("text", """"type":"computer.text","text":"private-content"""", origin - 3))
            peer.batch(hidden, ready("dependent", """"type":"computer.click"""", origin + 10))
            peer.batch(digit(2, origin + 350))
            peer.batch(done)
            peer.onStream = {
                repeat(20) {
                    delay(100)
                    peer.tapFrame = sample(peer.epoch!!, testScheduler.currentTime)
                }
                awaitCancellation()
            }
            val task = async { live.run("") {} }
            advanceTimeBy(80)
            assertTrue(peer.sent.isEmpty())
            assertTrue(peer.inputs.isEmpty())
            val result = task.await()
            assertEquals(1, peer.inputs.size)
            assertEquals(1, peer.visuals.size)
            assertEquals(1, result.effects)
            assertEquals("move", result.steps.first().kind)
            assertEquals(8L, result.steps.first().staleByMs)
            assertEquals(MainFrameResult.REFRESHED, result.steps.first().frameResult)
            assertTrue(result.steps.subList(1, 6).all { it.blockedBy == 1 && it.reason == "Previous command failed" })
            assertEquals("Stale capture", result.steps[6].reason)
            assertEquals(MainFrameResult.REFRESHED, result.steps[6].frameResult)
            assertEquals(1, result.steps[7].blockedBy)
            assertTrue(result.steps[4].phoneLogLine().contains("见第 1 条"))
            assertTrue(
                result.steps
                    .first()
                    .phoneLogLine()
                    .contains("早 8 ms"),
            )
            assertTrue(result.steps.none { it.phoneLogLine().contains("private-content") })
            assertEquals(MainFrameResult.NO_CHANGE, result.steps.last().frameResult)
            assertTrue(
                result.steps
                    .last()
                    .phoneLogLine()
                    .contains("未补点"),
            )
            assertTrue(peer.mainRequests >= 3)
        }

    @Test
    fun newMainBatchAfterTextWaitsForNewFrame() =
        runTest {
            val live = mainAgent()
            peer.batch(ready("type", """"type":"computer.text","text":"计算器""""))
            peer.batch(digit(1))
            peer.batch(done)
            peer.execute = {
                peer.frameAfterInput = false
                launch {
                    delay(130)
                    peer.tapFrame = sample(peer.epoch!!, testScheduler.currentTime)
                    peer.frameAfterInput = true
                }
            }
            val task = async { live.run("") {} }
            advanceTimeBy(110)
            assertTrue(peer.sent.isEmpty())
            assertEquals(1, peer.inputs.size)
            val result = task.await()
            assertEquals(listOf("keyboard/input", "tap"), peer.inputs.map { it.method })
            assertEquals(2, result.effects)
            assertTrue(peer.mainRequests > 0)
        }

    @Test
    fun missingMainFramesTimeOutWithoutRepeatingClicks() =
        runTest {
            val live = mainAgent()
            peer.batch(tap)
            peer.batch(tap)
            peer.batch(done)
            peer.execute = { peer.frameAfterInput = false }
            val result = live.run("") {}
            assertEquals(1, peer.inputs.size)
            assertEquals(MainFrameResult.TIMEOUT, result.steps.single().frameResult)
            assertTrue(testScheduler.currentTime in 700L..800L)
        }

    @Test
    fun changedScreenDoesNotAuthorizeMainTapReplay() =
        runTest {
            val live = mainAgent()
            peer.batch(digit(0), digit(1))
            peer.batch(digit(0))
            peer.batch(done)
            peer.onStream = {
                repeat(40) {
                    delay(100)
                    peer.tapFrame = sample(peer.epoch!!, testScheduler.currentTime) { it.fill(0xffffff) }
                }
                awaitCancellation()
            }
            val result = live.run("") {}
            assertEquals(1, peer.inputs.size)
            assertEquals("Screen or target changed", result.steps.last().reason)
        }

    @Test
    fun independentWakeWaitsForThrottledFramesAndDoesNotReplayTheLastDigit() =
        runTest {
            val live = mainAgent()
            peer.backend = "independent"
            peer.onStream = {
                repeat(16) {
                    delay(450)
                    peer.tapFrame =
                        sample(peer.epoch!!, testScheduler.currentTime) {
                            it.fill(if (peer.inputs.size % 2 == 1) 0xffffff else 0, 5000, 5020)
                        }
                }
                awaitCancellation()
            }
            peer.batch(digit(0), digit(1), digit(2))
            peer.batch(digit(2))
            peer.batch(done)
            val result = live.run("789") {}
            assertEquals(3, result.effects)
            assertEquals(3, peer.inputs.size)
            assertTrue(result.steps.all { it.backend == "independent" && it.frameResult == MainFrameResult.CHANGED })
            assertTrue(result.steps.all { "无障碍独立模式" in it.phoneLogLine() })
        }

    @Test
    fun independentEditorWaitsForSlowFramesAndWritesOnlyOnce() =
        runTest {
            val live = mainAgent()
            peer.backend = "independent"
            peer.onStream = {
                repeat(12) {
                    delay(465)
                    peer.tapFrame = sample(peer.epoch!!, testScheduler.currentTime)
                }
                awaitCancellation()
            }
            peer.batch(digit(1), draft)
            peer.batch(draft)
            peer.batch(done)
            val result = live.run("") {}
            assertEquals(listOf("tap", "keyboard/input"), peer.inputs.map { it.method })
            assertEquals(2, result.effects)
            assertTrue(peer.restartPrompts.isEmpty())
        }

    @Test
    fun mainRepeatedAndLongTapSequencesUseTheOriginalTwoFrameChecks() =
        runTest {
            val live = mainAgent()
            peer.onStream = {
                repeat(65) {
                    delay(100)
                    peer.tapFrame =
                        sample(peer.epoch!!, testScheduler.currentTime) { pixels ->
                            pixels.fill(if (peer.inputs.size % 2 == 1) 0xffffff else 0, 5000, 5020)
                        }
                }
                awaitCancellation()
            }
            val five = (1..5).map { ready("repeat$it", """"type":"computer.click","x":180,"y":620""") }
            val nine = (0..8).map { ready("key$it", """"type":"computer.click","x":${row[it % 3]},"y":${620 - 100 * (it / 3)}""") }
            peer.batch(*five.toTypedArray())
            peer.batch(*nine.toTypedArray())
            peer.batch(*nine.toTypedArray())
            peer.batch(done)
            val result = live.run("") {}
            assertEquals(14, result.effects)
            assertEquals(14, peer.inputs.size)
            assertTrue(result.steps.all { it.frameResult == MainFrameResult.CHANGED })
            assertTrue(testScheduler.currentTime <= 3600L)
        }

    @Test
    fun mainMonitorIgnoresTouchAnimationAndSystemBarAndRequiresConsistentChange() {
        val before = sample(0, 0)
        val touch =
            io.github.colonelpanic8.freefall.control
                .ScreenPoint(500, 1000)

        fun adjusted(
            time: Long,
            pixels: Boolean,
        ) = sample(2, time) {
            it.fill(0xffffff, 0, 200)
            it.fill(0xffffff, 125 * 125 + 57, 125 * 125 + 67)
            if (pixels) it.fill(0xffffff, 6000, 6030)
        }
        assertEquals(MainFrameResult.NO_CHANGE, before.changeOutsideTap(adjusted(100, false), adjusted(200, false), touch))
        assertEquals(MainFrameResult.NO_CHANGE, before.changeOutsideTap(adjusted(100, false), adjusted(200, true), touch))
        assertEquals(MainFrameResult.CHANGED, before.changeOutsideTap(adjusted(100, true), adjusted(200, true), touch))
    }

    @Test
    fun mainSafetyCheckDuringRefreshDoesNotAllowLateTap() =
        runTest {
            val live = mainAgent()
            peer.batch(ready("stale", """"type":"computer.click"""", 2_208_988_799_990L))
            peer.event("""{"type":"computer.safety.started"}""")
            peer.batch(digit(1))
            peer.event("""{"type":"computer.safety.finished","outcome":"blocked"}""")
            val task = async { live.run("") {} }
            advanceTimeBy(30)
            peer.tapBlocked = true
            val result = task.await()
            assertEquals(0, result.effects)
            assertEquals(MainFrameResult.INTERRUPTED, result.steps.first().frameResult)
            assertTrue(peer.inputs.isEmpty())
        }

    private val draft = ready("draft", """"type":"computer.text","text":"演示草稿"""")
    private val submit = ready("submit", """"type":"computer.press","key":"enter"""")

    private fun TestScope.publishMainFrames() {
        peer.onStream = {
            repeat(50) {
                delay(100)
                peer.tapFrame = sample(peer.epoch!!, testScheduler.currentTime)
            }
            awaitCancellation()
        }
    }

    private val openComposer = ready("compose", """"type":"computer.click","button":"right","x":450,"y":65""")

    @Test
    fun longPressWaitsForTheNewComposerAndNeverBecomesATapSequence() =
        runTest {
            val live = mainAgent()
            publishMainFrames()
            peer.batch(openComposer, draft)
            peer.batch(done)
            val result = live.run("") {}
            assertEquals(listOf("swipe", "keyboard/input"), peer.inputs.map { it.method })
            assertEquals(2, result.effects)
            assertTrue(result.steps.last().waitMs >= 250)
            assertTrue(peer.restartPrompts.isEmpty())
        }

    @Test
    fun openingComposerThenSelectingBodyUsesNewFramesAtBothSteps() =
        runTest {
            val live = mainAgent()
            publishMainFrames()
            peer.batch(openComposer)
            peer.batch(digit(1))
            peer.batch(draft)
            peer.batch(done)
            val result = live.run("") {}
            assertEquals(listOf("swipe", "tap", "keyboard/input"), peer.inputs.map { it.method })
            assertEquals(3, result.effects)
            assertTrue(result.steps.take(2).all { it.frameResult == MainFrameResult.NO_CHANGE })
            assertTrue(result.steps.last().waitMs > 0L)
            assertTrue(peer.restartPrompts.isEmpty())
        }

    @Test
    fun noPostLongPressFrameBlocksTextAndQueuedEnterWithoutRetry() =
        runTest {
            val live = mainAgent()
            peer.batch(openComposer, draft, submit)
            peer.batch(done)
            val result = live.run("") {}
            assertEquals(listOf("swipe"), peer.inputs.map { it.method })
            assertEquals("Editor not ready", result.steps[1].reason)
            assertTrue(result.steps[1].waitMs >= 800)
            assertTrue(result.steps.drop(1).all { it.status == "not_dispatched" })
            assertEquals(1, peer.restartPrompts.size)
            assertEquals(0, peer.reconnections)
        }

    @Test
    fun nonEditableSearchDropsEnterAndNextBatchWithoutLeakingDraft() =
        runTest {
            val live = mainAgent()
            publishMainFrames()
            peer.batch(digit(1))
            peer.batch(digit(2))
            peer.batch(draft, submit)
            peer.batch(digit(0))
            peer.batch(done)
            peer.execute = {
                if (peer.inputs.last().method == "keyboard/input") throw MainTextRefusal(TEXT_EDITOR_NOT_READY)
            }
            val result = live.run("") {}
            assertEquals(listOf("tap", "tap", "keyboard/input"), peer.inputs.map { it.method })
            assertEquals(2, result.effects)
            assertEquals("not_dispatched", result.steps[2].status)
            assertTrue(result.steps[2].phoneLogLine().contains("未被识别为可编辑"))
            assertEquals(3, result.steps[3].blockedBy)
            assertTrue(peer.restartPrompts.single().contains("未写入"))
            assertTrue(peer.sent.none { it.toString().contains("演示草稿") })
            assertEquals(0, peer.reconnections)
        }

    @Test
    fun separateNumericInputFollowedByRejectedChineseSuffixIsNeverReplayed() =
        runTest {
            val live = mainAgent()
            publishMainFrames()
            val prefix = ready("numeric", """"type":"computer.text","text":"12345"""")
            val suffix = ready("chinese", """"type":"computer.text","text":"上山打老虎"""")
            peer.batch(prefix)
            peer.batch(suffix, submit)
            peer.batch(prefix)
            peer.batch(done)
            peer.execute = {
                if (peer.inputs.size == 2) throw MainTextRefusal(TEXT_EDITOR_HIDDEN)
            }
            val result = live.run("") {}
            assertEquals(listOf("keyboard/input", "keyboard/input"), peer.inputs.map { it.method })
            assertEquals(1, result.effects)
            assertEquals("not_dispatched", result.steps[1].status)
            assertTrue(result.steps[1].phoneLogLine().contains("未确认输入框可见"))
            assertTrue(peer.restartPrompts.single().contains("只说还缺的内容"))
            assertEquals(2, result.steps[2].blockedBy)
            assertTrue(result.steps.none { it.phoneLogLine().contains("上山打老虎") })
            assertEquals(0, peer.reconnections)
        }

    @Test
    fun aPartialChineseReceiptStopsQueuedSubmissionAndNeverOffersToRetry() =
        runTest {
            val live = mainAgent()
            val mixed = ready("mixed", """"type":"computer.text","text":"12345上山打老虎"""")
            peer.execute = { throw SkydiveFailure("请先核对草稿", inputUncertain = true, actionReason = TEXT_WRITE_UNVERIFIED) }
            peer.batch(mixed, submit)
            peer.batch(digit(1))
            peer.batch(done)
            val result = live.run("") {}
            assertEquals(SessionOutcome.UNKNOWN, result.outcome)
            assertEquals("outcome_unknown", result.steps.first().status)
            assertTrue(
                result.steps
                    .first()
                    .phoneLogLine()
                    .contains("未核对到完整文字"),
            )
            assertTrue(peer.restartPrompts.isEmpty())
            assertEquals(listOf("keyboard/input"), peer.inputs.map { it.method })
            assertEquals(0, peer.reconnections)
            val text = PortalCommand("keyboard/input", JsonObject(emptyMap()))
            assertFalse(canPauseText(text, PortalCommandFailure(TEXT_WRITE_UNVERIFIED, dispatched = true)))
            assertFalse(canPauseText(text, PortalCommandFailure(TEXT_WRITE_UNVERIFIED, dispatched = false)))
        }

    @Test
    fun unresolvedInitialFocusDropsSubmitAndAsksToSelectTheEditorWithoutReplaying() =
        runTest {
            val live = mainAgent()
            publishMainFrames()
            peer.batch(digit(0), draft, submit)
            peer.batch(digit(2))
            peer.batch(done)
            peer.execute = {
                if (peer.inputs.last().method == "keyboard/input") throw MainTextRefusal(TEXT_NODE_FOCUS_PENDING)
            }
            val result = live.run("") {}
            assertEquals(listOf("tap", "keyboard/input"), peer.inputs.map { it.method })
            assertEquals(1, result.effects)
            assertEquals("not_dispatched", result.steps[1].status)
            assertTrue(result.steps[1].phoneLogLine().contains("等待后仍未确认输入框焦点"))
            assertTrue(peer.restartPrompts.single().contains("看到光标"))
            assertTrue(peer.restartPrompts.none { it.contains("演示草稿") })
            val text = PortalCommand("keyboard/input", JsonObject(emptyMap()))
            assertTrue(canPauseText(text, PortalCommandFailure(TEXT_NODE_FOCUS_PENDING, dispatched = false)))
            assertFalse(canPauseText(text, PortalCommandFailure(TEXT_NODE_FOCUS_PENDING, dispatched = true)))
        }

    @Test
    fun rejectedMainDraftRequiresExplicitChoiceAndDropsAllQueuedCommands() =
        runTest {
            val live = mainAgent()
            publishMainFrames()
            peer.batch(digit(1), draft, submit)
            peer.batch(digit(2))
            peer.batch(done)
            val approval = CompletableDeferred<Boolean>()
            peer.approveRestart = { approval.await() }
            peer.execute = {
                if (peer.inputs.last().method == "keyboard/input") throw MainTextRefusal("text target changed")
            }
            val running = async { live.run("") {} }
            advanceTimeBy(600)
            runCurrent()
            assertEquals(1, peer.restartPrompts.size)
            assertTrue(peer.restartPrompts.single().contains("未写入"))
            assertFalse(peer.restartPrompts.single().contains("演示草稿"))
            assertFalse(peer.closed)
            assertEquals(0, peer.reconnections)
            assertEquals(listOf("succeeded", "failed", "failed"), peer.statuses())
            assertEquals(listOf("tap", "keyboard/input"), peer.inputs.map { it.method })
            approval.complete(true)
            runCurrent()
            assertEquals(1, peer.reconnections)
            peer.batch(done)
            val result = running.await()
            assertEquals(1, result.effects)
            assertEquals(2, peer.inputs.size)
            assertEquals("not_dispatched", result.steps[1].status)
            assertEquals("text target changed", result.steps[1].reason)
            assertTrue(result.steps[1].waitMs >= 250)
            assertEquals(2, result.steps[2].blockedBy)
            assertTrue(result.steps.none { it.phoneLogLine().contains("演示草稿") })
            assertTrue(peer.sent.none { it.toString().contains("演示草稿") })
        }

    @Test
    fun declinedRestartEndsLocallyAndNeverSubmits() =
        runTest {
            val live = mainAgent()
            peer.batch(draft, submit)
            peer.batch(digit(1))
            peer.batch(done)
            peer.execute = { throw MainTextRefusal("no text field is focused") }
            val result = live.run("") {}
            assertEquals(0, result.effects)
            assertEquals(0, peer.reconnections)
            assertEquals(1, peer.restartPrompts.size)
            assertTrue(result.summary.contains("未写入"))
            assertEquals(listOf("keyboard/input"), peer.inputs.map { it.method })
            assertTrue(peer.closed)
        }

    @Test
    fun cancelledRestartDoesNotReconnect() =
        runTest {
            val live = mainAgent()
            peer.batch(draft)
            peer.execute = { throw MainTextRefusal("text focus did not stabilize") }
            peer.approveRestart = { awaitCancellation() }
            val task = async { live.run("") {} }
            runCurrent()
            assertEquals(1, peer.restartPrompts.size)
            live.cancel()
            task.join()
            assertTrue(peer.closed)
            assertEquals(0, peer.reconnections)
        }

    @Test
    fun missingEditorFramesBlockTextAndQueuedSubmitBeforeControl() =
        runTest {
            val live = mainAgent()
            peer.batch(digit(1), draft)
            peer.batch(submit)
            peer.batch(done)
            val result = live.run("") {}
            assertEquals("Editor not ready", result.steps[1].reason)
            assertTrue(result.steps[1].waitMs >= 850)
            assertEquals(1, peer.restartPrompts.size)
            assertEquals(listOf("tap"), peer.inputs.map { it.method })
        }

    @Test
    fun freshMainEditorAcrossBatchesAcceptsExactlyOneDraft() =
        runTest {
            val live = mainAgent()
            publishMainFrames()
            peer.batch(digit(1))
            peer.batch(draft)
            peer.batch(done)
            val result = live.run("") {}
            assertEquals(listOf("tap", "keyboard/input"), peer.inputs.map { it.method })
            assertEquals(2, result.effects)
            assertTrue(peer.restartPrompts.isEmpty())
            assertTrue(testScheduler.currentTime >= 250)
        }

    @Test
    fun layoutChangesUnderDispatchLockAbortDraftAndDiscardQueuedEnter() =
        runTest {
            val live = mainAgent()
            publishMainFrames()
            peer.beforeLock = {
                if (it.method == "keyboard/input") {
                    peer.tapFrame = sample(peer.epoch!!, testScheduler.currentTime) { pixels -> pixels.fill(0xffffff) }
                }
            }
            peer.batch(digit(1), draft)
            peer.batch(submit)
            peer.batch(done)
            val result = live.run("") {}
            assertEquals(listOf("tap"), peer.inputs.map { it.method })
            assertEquals("Editor not ready", result.steps.last().reason)
            assertEquals(1, peer.restartPrompts.size)
        }

    @Test
    fun keyboardAnimationMustSettleBeforeDraft() =
        runTest {
            val live = mainAgent()
            peer.onStream = {
                repeat(8) { index ->
                    delay(100)
                    peer.tapFrame =
                        sample(peer.epoch!!, testScheduler.currentTime) { pixels ->
                            if (index == 1) pixels.fill(0xffffff)
                        }
                }
                awaitCancellation()
            }
            peer.batch(digit(1), draft)
            peer.batch(done)
            val result = live.run("") {}
            assertEquals(listOf("tap", "keyboard/input"), peer.inputs.map { it.method })
            assertTrue(result.steps[1].waitMs >= 400L)
            assertTrue(peer.restartPrompts.isEmpty())
        }

    @Test
    fun uncertainTextOutcomeCannotBecomeFreshVoicePrompt() =
        runTest {
            val live = mainAgent()
            peer.execute = { throw SkydiveFailure("text target changed", inputUncertain = true) }
            peer.batch(draft, submit)
            peer.batch(done)
            val result = live.run("") {}
            assertEquals(SessionOutcome.UNKNOWN, result.outcome)
            assertEquals("outcome_unknown", result.steps.first().status)
            assertTrue(peer.restartPrompts.isEmpty())
            assertEquals(listOf("keyboard/input"), peer.inputs.map { it.method })
            assertEquals(0, peer.reconnections)
        }

    @Test
    fun onlyKnownPreWriteFocusRefusalsCanOfferRestart() {
        val text = PortalCommand("keyboard/input", JsonObject(emptyMap()))
        val changed = "text target changed"
        assertTrue(canPauseText(text, PortalCommandFailure(changed, dispatched = false)))
        assertFalse(canPauseText(text, PortalCommandFailure(changed)))
        assertFalse(canPauseText(text, PortalCommandFailure(changed, dispatched = false, repaired = true)))
        assertFalse(canPauseText(text, PortalCommandFailure(changed, dispatched = false, recoverable = true)))
        assertFalse(canPauseText(text.copy(method = "tap"), PortalCommandFailure(changed, dispatched = false)))
        assertFalse(canPauseText(text, PortalCommandFailure("password field", dispatched = false)))
        assertFalse(canPauseText(text, PortalCommandFailure("unknown result", dispatched = false)))
    }

    private fun TestScope.mainAfterSleep(): SkydiveAgent {
        peer.backend = "shizuku"
        peer.epoch = 0L
        val visible = 1_000_000L
        val clock = VideoTimeBase()
        clock.submitted(FrameClocks(100_000, 100_000, 100_000), 99_990, 99_980, 99_980)
        val submitted = clock.submitted(FrameClocks(1_002_000, 1_002_000, 177_944), 177_944, 1_001_960, 177_904)
        var start = 1_000_000L
        peer.mainFrameTimes =
            MainFrameTimes {
                val now = start + testScheduler.currentTime
                FrameClocks(now, now, now - 824_056L)
            }.apply { beginPeer() }
        start = 1_002_000L
        peer.mainFrameTimes!!.add(visible, 0, checkNotNull(submitted))
        peer.visibleSinceMillis = visible

        fun current() = TapFrame(visible, peer.epoch!!, testScheduler.currentTime * 1_000_000L, panel, IntArray(125 * 250))
        peer.tapFrame = current()
        peer.onStream = {
            repeat(40) {
                delay(100)
                peer.tapFrame = current()
            }
            awaitCancellation()
        }
        return SkydiveAgent(
            peer,
            nanoTime = { testScheduler.currentTime * 1_000_000L },
            currentTimeMillis = { 1_002_000L + testScheduler.currentTime },
        )
    }

    @Test
    fun threeMainTapsAfterSleepKeepOrderAndExactCount() =
        runTest {
            val live = mainAfterSleep()
            val remote = NTP_EPOCH_MILLIS + 1_000_000L - 822_056L
            peer.batch(digit(0, remote), digit(1, remote), digit(2, remote))
            peer.batch(done)
            val result = live.run("789") {}
            assertEquals(3, result.effects)
            assertEquals(
                row.map { it * 2 },
                peer.inputs.map {
                    it.params
                        .getValue("x")
                        .jsonPrimitive.content
                        .toInt()
                },
            )
            assertTrue(result.steps.all { it.matchedSleepMs == 824_056L })
        }

    @Test
    fun matchesOnlyTheCurrentMainFrameAfterSleepAndNeverRepeatsAnInput() =
        runTest {
            val live = mainAfterSleep()
            val remote = NTP_EPOCH_MILLIS + 1_000_000L - 822_056L
            val move = ready("cursor", """"type":"computer.move","x":180,"y":620""", remote)
            val press = ready("press", """"type":"computer.click"""", remote)
            peer.batch(move, press)
            peer.batch(press)
            peer.batch(digit(2, remote))
            peer.batch(done)
            val result = live.run("") {}
            assertEquals(listOf("tap"), peer.inputs.map { it.method })
            assertEquals(1, result.effects)
            assertEquals(824_056L, result.steps.first().matchedSleepMs)
            assertTrue(
                result.steps
                    .first()
                    .phoneLogLine()
                    .contains("已核对本次主屏画面"),
            )
            assertEquals("Stale capture", result.steps.last().reason)
            assertEquals(824_056L, result.steps.last().staleByMs)
            assertEquals("主屏或操作步骤已变化", result.steps.last().clockIssue)
            assertTrue(
                result.steps
                    .last()
                    .phoneLogLine()
                    .contains("时差异常"),
            )
        }

    @Test
    fun unmatchedStalePointerStillCancelsDependentDrag() =
        runTest {
            val live = mainAgent()
            publishMainFrames()
            peer.mainFrameTimes =
                MainFrameTimes {
                    val now = 1_002_000 + testScheduler.currentTime
                    FrameClocks(now, now, now - 824_056L)
                }.apply { beginPeer() }
            val old = NTP_EPOCH_MILLIS - 820_090
            peer.batch(
                ready("cursor", """"type":"computer.move","x":180,"y":620""", old),
                ready("drag", """"type":"computer.drag","x":180,"y":420""", old),
            )
            peer.batch(done)
            val result = live.run("") {}
            assertTrue(peer.inputs.isEmpty())
            assertEquals("Stale capture", result.steps.first().reason)
            assertEquals(1, result.steps.last().blockedBy)
            assertEquals("没有稳定的休眠计时记录", result.steps.first().clockIssue)
            assertEquals(MainFrameResult.REFRESHED, result.steps.first().frameResult)
        }

    private fun ready(
        id: String,
        command: String,
        capture: Long = 0,
    ) = """{"op":"ready","command_id":"$id","input_video_capture_ntp_ms":$capture,"command":{$command}}"""

    private class FakePeer :
        SkydiveSession,
        TapFrameSource {
        override val throttledCapture get() = backend == "independent"
        override val tracksTaps get() =
            if (backend ==
                "fixture"
            ) {
                tapFrame != null
            } else {
                tracksPhoneTaps(backend, backend == "shizuku-virtual", television)
            }
        var epoch: Long? = null
        override val tapGeneration get() = epoch ?: tapFrame?.generation
        override val tapInFlight get() = epoch?.let { it % 2 != 0L } == true
        var onRedraw: (Long) -> Unit = {}
        val redraws = mutableListOf<Long>()

        override fun requestTapRedraw(afterSequence: Long) {
            redraws += afterSequence
            onRedraw(afterSequence)
        }

        var screen = SkydiveDisplay(500, 1000, 1000, 2000)
        override var tapFrame: TapFrame? = null
        override var mainFrameTimes: MainFrameTimes? = null
        var mainRequests = 0

        override fun requestMainFrame() {
            mainRequests++
        }

        override val framePublished get() = frameAfterInput
        var onScreenStart: suspend () -> Unit = {}

        override suspend fun awaitScreenStart() = onScreenStart()

        override var tapBlocked = false
        override var retriedInput = false
        override var backend = "fixture"
        override var supportsPinch = false
        override var streamProblem: String? = null
        override var visibleSinceMillis: Long? = 0L
        override var frameAfterInput = true
        override var events = Channel<String>(Channel.UNLIMITED)
        val restartPrompts = mutableListOf<String>()
        var approveRestart: suspend () -> Boolean = { false }

        override suspend fun confirmTextRestart(message: String): Boolean {
            restartPrompts += message
            return approveRestart()
        }

        var reconnections = 0
        var onShowInput: suspend () -> Unit = {}
        var onStream: suspend () -> Nothing = { awaitCancellation() }

        override fun interrupt() = Unit

        override suspend fun reconnect(): SkydiveDisplay {
            reconnections++
            events = Channel(Channel.UNLIMITED)
            return connect("")
        }

        val sent = mutableListOf<JsonObject>()
        val inputs = mutableListOf<PortalCommand>()
        val visuals = mutableListOf<InputVisual>()
        var closed = false
        var beforeLock: (PortalCommand) -> Unit = {}
        var execute: suspend () -> Unit = {}
        val drawn = mutableListOf<SkydiveInk>()
        val labels = mutableListOf<String?>()
        val replies = mutableListOf<String?>()
        val stopReasons = mutableListOf<String>()

        override suspend fun showStopReason(reason: String) {
            stopReasons += reason
        }

        override suspend fun showLabel(text: String?) {
            labels += text
        }

        override suspend fun showReply(text: String?) {
            replies += text
        }

        override suspend fun showInput(visual: InputVisual) {
            visuals += visual
            onShowInput()
        }

        override suspend fun draw(ink: SkydiveInk): String? {
            drawn += ink
            return null
        }

        fun event(json: String) = events.trySend(json).getOrThrow()

        fun batch(vararg updates: String) = event("""{"type":"computer.commands","updates":[${updates.joinToString()}]}""")

        fun statuses() =
            sent.flatMap { it["results"]?.jsonArray.orEmpty() }.map {
                it.jsonObject
                    .getValue("status")
                    .jsonPrimitive.content
            }

        override suspend fun connect(goal: String) = screen

        override suspend fun stream(): Nothing = onStream()

        override fun send(event: String) = sent.add(Json.parseToJsonElement(event).jsonObject)

        override fun moveCursor(
            x: Int,
            y: Int,
        ) = Unit

        override suspend fun perform(
            command: PortalCommand,
            current: () -> Boolean,
        ): Boolean {
            beforeLock(command)
            if (!current()) return false
            epoch = epoch?.plus(1)
            try {
                if (epoch != null && !current()) return false
                inputs += command
                execute()
                return true
            } finally {
                epoch = epoch?.plus(1)
            }
        }

        override suspend fun close() {
            closed = true
        }
    }
}
