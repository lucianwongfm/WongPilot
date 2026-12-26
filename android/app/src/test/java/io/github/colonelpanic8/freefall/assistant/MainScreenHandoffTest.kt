@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)

package io.github.colonelpanic8.freefall.assistant

import io.github.colonelpanic8.freefall.skydive.SkydiveFailure
import io.github.colonelpanic8.freefall.skydive.StartupBudget
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MainScreenHandoffTest {
    private val handoff = MainScreenHandoff()

    private fun TestScope.budget(limit: Long = 20_000L) = StartupBudget({ testScheduler.currentTime }, { _, _ -> }, limit)

    @Test
    fun `first wake is immediate and next wake waits for noncancellable cleanup`() =
        runTest {
            val events = mutableListOf<String>()
            val previous =
                launch {
                    handoff.acquire(budget())
                    events += "open"
                    try {
                        awaitCancellation()
                    } finally {
                        withContext(NonCancellable) { delay(75) }
                        events += "closed"
                    }
                }
            runCurrent()
            assertEquals(listOf("open"), events)
            previous.cancel()
            val next =
                launch {
                    handoff.acquire(budget())
                    events += "reopened"
                }
            runCurrent()
            assertEquals(listOf("open"), events)
            next.join()
            assertEquals(listOf("open", "closed", "reopened"), events)
            assertEquals(75L, testScheduler.currentTime)
        }

    @Test
    fun `stop while waiting does not open the canceled session or release the old screen`() =
        runTest {
            val previous =
                launch {
                    handoff.acquire(budget())
                    awaitCancellation()
                }
            val waiting =
                launch {
                    handoff.acquire(budget())
                    error("Canceled wake resumed")
                }
            runCurrent()
            waiting.cancelAndJoin()
            var started = false
            val next =
                launch {
                    handoff.acquire(budget())
                    started = true
                }
            runCurrent()
            assertFalse(started)
            previous.cancelAndJoin()
            next.join()
            assertTrue(started)
        }

    @Test
    fun `a stuck previous session fails within the remaining budget without starting late`() =
        runTest {
            val previous =
                launch {
                    handoff.acquire(budget())
                    awaitCancellation()
                }
            runCurrent()
            val failure = runCatching { handoff.acquire(budget(100)) }.exceptionOrNull()
            assertTrue(failure is SkydiveFailure)
            assertEquals(100L, testScheduler.currentTime)
            val bounded = runCatching { handoff.acquire(budget()) }.exceptionOrNull()
            assertTrue(bounded is SkydiveFailure)
            assertEquals(6_600L, testScheduler.currentTime)
            previous.cancelAndJoin()
            handoff.acquire(budget())
            assertEquals(6_600L, testScheduler.currentTime)
        }
}
