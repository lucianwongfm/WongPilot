package io.github.colonelpanic8.freefall.assistant

import io.github.colonelpanic8.freefall.skydive.StartupBudget
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex

/** A stopped agent can still be finishing an input and closing its microphone and overlays. */
internal class MainScreenHandoff {
    private val screen = Mutex()

    suspend fun acquire(budget: StartupBudget) {
        val attempt = currentCoroutineContext().job
        attempt.ensureActive()

        fun releaseOnCompletion() {
            // Register before returning from the timeout scope, even if its deadline expires.
            attempt.invokeOnCompletion { screen.unlock(attempt) }
        }

        if (screen.tryLock(attempt)) {
            releaseOnCompletion()
            return
        }
        budget.run("Closing the previous phone session", 6_500L) {
            screen.lock(attempt)
            releaseOnCompletion()
        }
    }
}
