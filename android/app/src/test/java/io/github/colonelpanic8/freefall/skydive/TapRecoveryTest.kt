@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package io.github.colonelpanic8.freefall.skydive

import io.github.colonelpanic8.freefall.control.ScreenPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TapRecoveryTest {
    private val screen = SkydiveDisplay(500, 1000, 1000, 2000)
    private val button = ScreenPoint(360, 1240)

    private fun frame(
        at: Long,
        token: Long = 1,
        changed: Boolean = false,
    ): TapFrame {
        val pixels = IntArray(125 * 250)
        if (changed) pixels[155 * 125 + 45] = 0xffffff
        return TapFrame(token, 2, at, screen, pixels)
    }

    @Test
    fun `only two fresh stable captures can authorize the retry`() =
        runTest {
            fun now() = (testScheduler.currentTime + 400L) * 1_000_000L
            var reads = 0
            val why =
                recheckDeclinedTap(frame(0), button, ::now, { true }) {
                    reads++
                    frame(now())
                }
            assertEquals(2, reads)
            assertNull(why)
            assertEquals(100L, testScheduler.currentTime)
        }

    @Test
    fun `a changed target or sharing epoch cannot authorize another tap`() =
        runTest {
            fun now() = (testScheduler.currentTime + 200L) * 1_000_000L
            var reads = 0
            val why =
                recheckDeclinedTap(frame(0), button, ::now, { true }) {
                    frame(now(), changed = ++reads == 2)
                }
            assertEquals("Tap retry target changed", why)
            assertEquals("Tap retry target changed", recheckDeclinedTap(frame(0), button, ::now, { true }) { frame(now(), token = 2) })
        }

    @Test
    fun `stopped operation frozen timestamp and delayed image all block the retry`() =
        runTest {
            fun now() = (testScheduler.currentTime + 100L) * 1_000_000L
            val blocked = "Tap retry unavailable"
            assertEquals(blocked, recheckDeclinedTap(frame(0), button, ::now, { false }) { error("unexpected capture") })
            val frozen = frame(now())
            assertEquals(blocked, recheckDeclinedTap(frame(0), button, ::now, { true }) { frozen })
            assertEquals(
                blocked,
                recheckDeclinedTap(frame(0), button, ::now, { true }) {
                    val image = frame(now())
                    delay(600)
                    image
                },
            )
            assertEquals(
                blocked,
                recheckDeclinedTap(frame(0), button, ::now, { true }) {
                    delay(3_000)
                    frame(now())
                },
            )
        }

    @Test
    fun `loss of authorization between captures suppresses the next capture`() =
        runTest {
            fun now() = (testScheduler.currentTime + 400L) * 1_000_000L
            var reads = 0
            val why =
                recheckDeclinedTap(frame(0), button, ::now, { testScheduler.currentTime < 50 }) {
                    reads++
                    frame(now())
                }
            assertEquals(1, reads)
            assertEquals("Tap retry unavailable", why)
        }

    private fun virtual(
        at: Long,
        sequence: Long,
        timestamp: Long,
        barrier: Long = 100,
    ) = TapFrame(1, 2, at, screen, IntArray(125 * 250), FrameStamp(sequence, timestamp, 3, barrier))

    @Test
    fun `declined virtual tap requires two newer compositions with an unchanged input barrier`() =
        runTest {
            fun now() = (testScheduler.currentTime + 200L) * 1_000_000L
            var sequence = 8L
            val result =
                recheckDeclinedTap(virtual(0, sequence, 400), button, ::now, { true }) {
                    virtual(now(), ++sequence, now())
                }
            assertEquals(10L, sequence)
            assertNull(result)
        }

    @Test
    fun `cached image handed back twice cannot allow a retry even with new local capture times`() =
        runTest {
            fun now() = (testScheduler.currentTime + 400L) * 1_000_000L
            val result =
                recheckDeclinedTap(virtual(0, 5, 400), button, ::now, { true }) {
                    virtual(now(), 6, 500)
                }
            assertEquals("Tap retry unavailable", result)
        }

    @Test
    fun `changed input barrier on second independent composition forbids virtual retry`() =
        runTest {
            fun now() = (testScheduler.currentTime + 400L) * 1_000_000L
            var first = true
            val result =
                recheckDeclinedTap(virtual(0, 5, 400), button, ::now, { true }) {
                    if (first) {
                        first = false
                        virtual(now(), 6, 500)
                    } else {
                        virtual(now(), 7, 600, 550)
                    }
                }
            assertEquals("Tap retry unavailable", result)
        }

    @Test
    fun `a virtual retry cannot silently fall back to a physical capture`() =
        runTest {
            fun now() = (testScheduler.currentTime + 400L) * 1_000_000L
            assertEquals("Tap retry unavailable", recheckDeclinedTap(virtual(0, 5, 400), button, ::now, { true }) { frame(now()) })
        }
}
