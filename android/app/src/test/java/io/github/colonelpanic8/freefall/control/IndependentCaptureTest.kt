@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package io.github.colonelpanic8.freefall.control

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.Closeable

class IndependentCaptureTest {
    private class Frame : Closeable {
        var closed = false

        override fun close() {
            check(!closed)
            closed = true
        }
    }

    private suspend fun refused(block: suspend () -> Frame): CaptureRejected =
        try {
            block().close()
            error("Unexpected frame")
        } catch (failure: CaptureRejected) {
            failure
        }

    @Test
    fun intervalRefusalMayOnlyRetryOnceAndNeverReusesPixels() =
        runTest {
            val gate = IndependentCapture { testScheduler.currentTime }
            val attempts = mutableListOf<Long>()
            val first =
                gate.next({ true }, { true }) {
                    attempts.add(testScheduler.currentTime)
                    if (attempts.size == 1) null else Frame()
                }
            assertFalse(first.closed)
            first.close()
            refused {
                gate.next<Frame>({ true }, { true }) {
                    attempts.add(testScheduler.currentTime)
                    null
                }
            }
            assertEquals(listOf(0L, 345L, 690L, 1_035L), attempts)
        }

    @Test
    fun pauseDuringThrottleStopsTheSecondScreenshot() =
        runTest {
            val gate = IndependentCapture { testScheduler.currentTime }
            var active = true
            var calls = 0
            val waiting =
                async {
                    refused {
                        gate.next<Frame>({ active }, { true }) {
                            calls++
                            null
                        }
                    }
                }
            delay(100L)
            active = false
            waiting.await()
            assertEquals(1, calls)
        }

    @Test
    fun returnsNoPixelsAfterPauseOrDisplayChange() =
        runTest {
            val gate = IndependentCapture { testScheduler.currentTime }
            val paused = Frame()
            var visible = true
            refused {
                gate.next({ visible }, { true }) {
                    visible = false
                    paused
                }
            }
            assertTrue(paused.closed)
            val rotated = Frame()
            refused { gate.next({ true }, { false }) { rotated } }
            assertTrue(rotated.closed)
        }

    @Test
    fun timeoutAndSecureWindowAreNotRetried() =
        runTest {
            val gate = IndependentCapture { testScheduler.currentTime }
            var calls = 0
            val timeout =
                refused {
                    gate.next({ true }, { true }) {
                        calls++
                        delay(5_000L)
                        Frame()
                    }
                }
            assertFalse(timeout.secure)
            assertEquals(1, calls)
            val secure =
                refused {
                    gate.next<Frame>({ true }, { true }) {
                        calls++
                        throw CaptureRejected(true)
                    }
                }
            assertTrue(secure.secure)
            assertEquals(2, calls)
        }
}
