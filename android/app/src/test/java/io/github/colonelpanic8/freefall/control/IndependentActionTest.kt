package io.github.colonelpanic8.freefall.control

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class IndependentActionTest {
    private val a = ScreenPoint(0, 0)
    private val b = ScreenPoint(1439, 3119)

    @Test
    fun preservesTapAndLongPressAtScreenEdges() {
        val point = ScreenPoint(555, 1937)
        val tap = ScreenPrimitives.tap(point).independentAction(1440, 3120) as IndependentAction.Gesture
        assertEquals(ScreenPrimitives.TAP_MS, tap.duration)
        assertEquals(listOf(IndependentAction.Stroke(point, point)), tap.strokes)
        val hold = ScreenPrimitives.swipe(b, b, ScreenPrimitives.LONG_PRESS_MS).independentAction(1440, 3120)
        assertEquals(IndependentAction.Gesture(1_000, listOf(IndependentAction.Stroke(b, b))), hold)
    }

    @Test
    fun twoFingerGestureUsesBothPathsWithTheSameDuration() {
        val p = ScreenPoint(550, 902)
        val q = ScreenPoint(850, 2190)
        val pinch = ScreenPrimitives.pinch(p, a, q, b, 350).independentAction(1440, 3120)
        val strokes = listOf(IndependentAction.Stroke(p, a), IndependentAction.Stroke(q, b))
        assertEquals(IndependentAction.Gesture(350L, strokes), pinch)
    }

    @Test
    fun allowsOnlyPhoneNavigationAndValidPhysicalCoordinates() {
        for (id in listOf(ScreenPrimitives.GLOBAL_BACK, ScreenPrimitives.GLOBAL_HOME, ScreenPrimitives.GLOBAL_NOTIFICATIONS)) {
            assertEquals(IndependentAction.Global(id), ScreenPrimitives.global(id).independentAction(1440, 3120))
        }
        val invalid =
            listOf(
                ScreenPrimitives.global(5),
                ScreenPrimitives.global(8),
                ScreenPrimitives.inputCommand("abc", false),
                ScreenPrimitives.key(66),
                ScreenPrimitives.remote("home"),
                ScreenPrimitives.tap(ScreenPoint(1440, 10)),
                ScreenPrimitives.tap(ScreenPoint(-1, 90)),
                ScreenPrimitives.swipe(b, ScreenPoint(10, 3120), 50),
                ScreenPrimitives.pinch(a, b, b, ScreenPoint(0, -1), 50),
                ScreenPrimitives.swipe(a, b, 0),
                ScreenPrimitives.pinch(a, b, b, a, 2001),
                PortalCommand("tap", buildJsonObject { put("x", 1) }),
                PortalCommand("global", buildJsonObject { put("action", "1") }),
            )
        invalid.forEach { command ->
            val failure = assertThrows(PortalCommandFailure::class.java) { command.independentAction(1440, 3120) }
            assertFalse(failure.dispatched)
        }
    }

    @Test
    fun waitsForCompletionWithoutReplaying() =
        runTest {
            var dispatched = 0
            val callback = CompletableDeferred<(Boolean) -> Unit>()
            val result =
                async {
                    awaitIndependentGesture(50, { true }) { complete ->
                        dispatched++
                        callback.complete(complete)
                        true
                    }
                }
            val complete = callback.await()
            assertFalse(result.isCompleted)
            complete(true)
            result.await()
            assertEquals(1, dispatched)
        }

    @Test
    fun failsClosedOnPauseRefusalCancellationOrMissingReceipt() =
        runTest {
            var attempts = 0

            suspend fun failure(
                active: Boolean,
                accepted: Boolean,
                cancelled: Boolean,
            ): PortalCommandFailure =
                try {
                    awaitIndependentGesture(50, { active }) { complete ->
                        attempts++
                        if (cancelled) complete(false)
                        accepted
                    }
                    error("Expected refusal")
                } catch (error: PortalCommandFailure) {
                    error
                }

            assertFalse(failure(active = false, accepted = true, cancelled = false).dispatched)
            assertEquals(0, attempts)
            assertFalse(failure(active = true, accepted = false, cancelled = false).dispatched)
            assertTrue(failure(active = true, accepted = true, cancelled = true).dispatched)
            assertTrue(failure(active = true, accepted = true, cancelled = false).dispatched)
            assertEquals(3, attempts)
        }

    @Test
    fun lateCompletionAfterSessionCancellationIsIgnored() =
        runTest {
            val callback = CompletableDeferred<(Boolean) -> Unit>()
            val gesture =
                async {
                    awaitIndependentGesture(50, { true }) { complete ->
                        callback.complete(complete)
                        true
                    }
                }
            val complete = callback.await()
            gesture.cancelAndJoin()
            complete(true)
            assertTrue(gesture.isCancelled)
        }
}
