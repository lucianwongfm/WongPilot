package io.github.colonelpanic8.freefall.skydive

import io.github.colonelpanic8.freefall.control.ScreenPoint
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull

// Require two independent main-screen captures after launch or resuming sharing.
// Never carry the warm-up sample into another foreground interval or input generation.
internal class MainScreenWarmup {
    private var token: Long? = null
    private var epoch = -1L
    private var first = 0L

    fun ready(
        frame: TapFrame,
        now: Long,
    ): Boolean {
        if (!frame.currentAt(now) || frame.generation % 2L != 0L) {
            token = null
            return false
        }
        if (frame.visibleSince != token || frame.generation != epoch || frame.capturedAt - first !in 0L..1_500_000_000L) {
            token = frame.visibleSince
            epoch = frame.generation
            first = frame.capturedAt
            return false
        }
        return frame.capturedAt - first >= 65_000_000L
    }
}

enum class MainFrameResult {
    REFRESHED,
    CHANGED,
    NO_CHANGE,
    TIMEOUT,
    INTERRUPTED,
}

internal data class ObservedTap(
    val before: TapFrame,
    val at: ScreenPoint,
    val completed: Long,
)

// This is evidence for the local user only, never proof of the app's response and never permission for a retry.
internal suspend fun awaitMainFrame(
    source: TapFrameSource,
    visible: Long,
    after: Long,
    now: () -> Long,
    tap: ObservedTap? = null,
    valid: () -> Boolean,
): MainFrameResult {
    val generation = source.tapGeneration ?: return MainFrameResult.INTERRUPTED
    if (generation % 2L != 0L || !valid() || source.tapBlocked) return MainFrameResult.INTERRUPTED
    if (tap != null && (tap.before.generation + 2 != generation || tap.before.visibleSince != visible)) {
        return MainFrameResult.INTERRUPTED
    }
    source.requestMainFrame()
    var lastRequest = now()
    var latest: MainFrameResult? = null
    var first: TapFrame? = null
    return withTimeoutOrNull(if (source.throttledCapture) 1_350L else 750L) {
        while (valid() && !source.tapBlocked && source.tapGeneration == generation) {
            val at = now()
            val current = source.tapFrame
            if (current != null && current.visibleSince == visible && current.generation == generation &&
                current.capturedAt > after && current.currentAt(at) && source.framePublished
            ) {
                if (tap == null) return@withTimeoutOrNull MainFrameResult.REFRESHED
                val prior = first
                if (prior == null) {
                    first = current
                } else if (current.capturedAt - prior.capturedAt >= 65_000_000L &&
                    current.capturedAt - tap.completed >= 160_000_000L
                ) {
                    latest = tap.before.changeOutsideTap(prior, current, tap.at)
                    if (latest == MainFrameResult.CHANGED || at - after >= 360_000_000L) return@withTimeoutOrNull latest
                    first = current
                }
            }
            if (at - lastRequest >= 180_000_000L) {
                source.requestMainFrame()
                lastRequest = at
            }
            delay(15)
        }
        MainFrameResult.INTERRUPTED
    } ?: latest ?: MainFrameResult.TIMEOUT
}
