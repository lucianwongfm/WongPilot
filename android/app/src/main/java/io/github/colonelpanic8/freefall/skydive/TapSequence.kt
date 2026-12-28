package io.github.colonelpanic8.freefall.skydive

import io.github.colonelpanic8.freefall.control.ScreenPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

// TV names are user-defined, so a name alone can never enable the phone tap policy.
internal fun tracksPhoneTaps(
    backend: String,
    detached: Boolean,
    television: Boolean,
): Boolean = !television && if (detached) backend == "shizuku-virtual" else isMainPhoneRoute(backend)

internal fun isMainPhoneRoute(backend: String) = backend == "shizuku" || backend == "independent"

/** The phone routes provide these samples. No bitmap is logged or persisted. */
internal interface TapFrameSource {
    val mainFrameTimes: MainFrameTimes? get() = null
    val throttledCapture: Boolean get() = false
    val tracksTaps: Boolean
    val tapGeneration: Long? get() = tapFrame?.generation

    fun requestTapRedraw(afterSequence: Long) {}

    fun requestMainFrame() {}

    val framePublished: Boolean get() = true

    val tapFrame: TapFrame?
    val tapBlocked: Boolean get() = false

    val tapInFlight: Boolean get() = false
    val retriedInput: Boolean get() = false
    val usedAuxiliaryInput: Boolean get() = false
    val refusal: String? get() = null

    fun safetyCheckHandled() {}
}

/** Small, immutable RGB sample taken before painting the software pointer. */
internal class TapFrame(
    val visibleSince: Long,
    val generation: Long,
    val capturedAt: Long,
    private val display: SkydiveDisplay,
    private val pixels: IntArray,
    val stamp: FrameStamp? = null,
) {
    private val width = display.width / 4
    private val height = display.height / 4

    fun currentAt(now: Long): Boolean =
        now - capturedAt in 0L..500_000_000L &&
            (stamp == null || stamp.usable)

    // The producer clock can precede the Binder acknowledgment. Compare producer
    // timestamps with producer barriers, and local capture times with local completion.
    fun followsTapOn(previous: TapFrame): Boolean {
        val old = previous.stamp ?: return stamp == null
        val image = stamp ?: return false
        return image.usable && image.lastInputNanos > old.lastInputNanos &&
            image.lastInputSequence >= old.sequence && image.timestampNanos > old.timestampNanos
    }

    fun advancesWithoutInput(previous: TapFrame): Boolean {
        val old = previous.stamp ?: return stamp == null
        val image = stamp ?: return false
        return image.usable && image.sameInput(old) &&
            image.sequence > old.sequence && image.timestampNanos > old.timestampNanos
    }

    fun stillCurrent(
        source: TapFrameSource,
        target: ScreenPoint,
        now: Long,
    ): Boolean {
        val live = source.tapFrame ?: return false
        val epoch = source.tapGeneration ?: return false
        if (epoch != generation && !(source.tapInFlight && epoch == generation + 1)) return false
        if (live.generation != generation || live.capturedAt < capturedAt ||
            (!source.tapInFlight && !live.currentAt(now)) || source.tapBlocked
        ) {
            return false
        }
        if (live.stamp != stamp && !live.advancesWithoutInput(this)) return false
        return live === this || matches(live, target)
    }

    // Compare only stable changes away from the pointer, touch animation and system bars.
    // A clock, HUD or unrelated app animation can still change pixels. Do not infer a successful tap.
    fun changeOutsideTap(
        first: TapFrame,
        last: TapFrame,
        point: ScreenPoint,
    ): MainFrameResult {
        if (display != first.display || display != last.display || visibleSince != first.visibleSince ||
            visibleSince != last.visibleSince || first.generation != generation + 2 || last.generation != first.generation ||
            pixels.size != width * height || pixels.size != first.pixels.size || pixels.size != last.pixels.size ||
            width == 0 || height == 0
        ) {
            return MainFrameResult.INTERRUPTED
        }
        val cx = (point.x.toLong() * width / display.screenWidth).toInt()
        val cy = (point.y.toLong() * height / display.screenHeight).toInt()
        val radius = (minOf(width, height) / 9).coerceAtLeast(3)
        val threshold = (pixels.size / 4000).coerceAtLeast(5)

        fun differs(
            a: Int,
            b: Int,
        ) = abs((a and 255) - (b and 255)) > 24 ||
            abs(((a shr 8) and 255) - ((b shr 8) and 255)) > 24 ||
            abs(((a shr 16) and 255) - ((b shr 16) and 255)) > 24
        var changed = 0
        for (y in height / 20 until height - height / 20) {
            for (x in 0 until width) {
                if (abs(x - cx) <= radius && abs(y - cy) <= radius) continue
                val i = y * width + x
                if (differs(pixels[i], last.pixels[i]) && !differs(first.pixels[i], last.pixels[i]) &&
                    differs(pixels[i], first.pixels[i]) && ++changed >= threshold
                ) {
                    return MainFrameResult.CHANGED
                }
            }
        }
        return MainFrameResult.NO_CHANGE
    }

    // Allow small updates such as a number changing, but never reuse a changed button.
    fun matches(
        other: TapFrame,
        target: ScreenPoint,
    ): Boolean {
        if (visibleSince != other.visibleSince || display != other.display) return false
        if (target.x !in 0 until display.screenWidth || target.y !in 0 until display.screenHeight) return false
        if (width == 0 || height == 0 || pixels.size != width * height || pixels.size != other.pixels.size) return false
        val cx = (target.x.toLong() * width / display.screenWidth).toInt()
        val cy = (target.y.toLong() * height / display.screenHeight).toInt()
        val radius = (minOf(width, height) / 14).coerceAtLeast(3)
        val budget = pixels.size / 25
        var changed = 0
        for (index in pixels.indices) {
            val a = pixels[index]
            val b = other.pixels[index]
            if (a == b) continue
            if (abs((a and 255) - (b and 255)) <= 24 &&
                abs(((a shr 8) and 255) - ((b shr 8) and 255)) <= 24 &&
                abs(((a shr 16) and 255) - ((b shr 16) and 255)) <= 24
            ) {
                continue
            }
            if (++changed > budget || (abs(index % width - cx) <= radius && abs(index / width - cy) <= radius)) {
                return false
            }
        }
        return true
    }
}

/** Validate only a new, ordinary tap following a successful ordinary tap. Never replay an input. */
internal class TapSequence(
    private val source: TapFrameSource,
    private val before: TapFrame,
    private val completedAt: Long,
    private val now: () -> Long,
    previous: TapSequence? = null,
) {
    // A previous click may change a later button without changing the next button.
    // Keep only the initial and the latest sample, not the entire sequence.
    private val origin: TapFrame = previous?.origin ?: before

    private fun sameTarget(
        frame: TapFrame,
        target: ScreenPoint,
    ): Boolean = before.matches(frame, target) && (origin === before || origin.matches(frame, target))

    fun recent(): Boolean = now() - completedAt in 0L..MAX_SEQUENCE_GAP_NS

    private fun followsInput(frame: TapFrame): Boolean =
        recent() &&
            completedAt - before.capturedAt in 0L..MAX_BASE_AGE_NS &&
            frame.generation == before.generation + 2 &&
            frame.visibleSince == before.visibleSince &&
            frame.capturedAt >= completedAt && frame.followsTapOn(before)

    fun valid(target: ScreenPoint): Boolean {
        val frame = source.tapFrame ?: return false
        // During helper recovery streaming is suspended. The transport must independently
        // capture and validate two new frames before a second Binder call may be made.
        return !source.tapBlocked && followsInput(frame) && (frame.currentAt(now()) || source.tapInFlight) &&
            sameTarget(frame, target)
    }

    // Independent clicks can arrive in one batch. They must see new frames, even after a sleep.
    suspend fun waitForTarget(
        target: ScreenPoint,
        current: () -> Boolean,
        onValidated: (TapFrame, TapFrame) -> Unit = { _, _ -> },
    ): String? {
        if (!recent() || completedAt - before.capturedAt !in 0L..MAX_BASE_AGE_NS) return "Tap reference expired"
        val start = now()
        var deadline = start + INITIAL_BUDGET_NS
        var first: TapFrame? = null
        var lastSample = Long.MIN_VALUE
        var lastBuffer: TapFrame? = null
        var redrawAfter = 0L
        var redraws = 0
        var lastAdvance = start
        var problem = "No new frame after tap"
        val ready =
            withTimeoutOrNull(HARD_LIMIT_MS) {
                while (current() && !source.tapBlocked && recent()) {
                    val time = now()
                    if (time > deadline) return@withTimeoutOrNull false
                    val frame = source.tapFrame
                    val priorBuffer = lastBuffer
                    if (before.stamp != null && (source.tapGeneration ?: 0L) > before.generation + 2) {
                        problem = "Virtual input changed"
                        return@withTimeoutOrNull false
                    }
                    if (frame != null && frame.capturedAt > lastSample && followsInput(frame) && frame.currentAt(time) &&
                        (priorBuffer == null || frame.advancesWithoutInput(priorBuffer))
                    ) {
                        lastBuffer = frame
                        lastAdvance = time
                        // Only actual new frames can extend the deadline. Keep the total wait bounded.
                        val interval =
                            if (lastSample == Long.MIN_VALUE) {
                                (time - start).coerceAtLeast(0L)
                            } else {
                                frame.capturedAt - lastSample
                            }
                        lastSample = frame.capturedAt
                        val extra = (interval + 250_000_000L).coerceIn(400_000_000L, 1_450_000_000L)
                        deadline = maxOf(deadline, time + extra)
                        if (!sameTarget(frame, target)) {
                            problem = "Screen or target changed"
                            first = null
                        } else {
                            problem = "Waiting for stable target"
                            val prior = first
                            if (prior == null || !prior.matches(frame, target)) {
                                first = frame
                            } else if (frame.capturedAt - prior.capturedAt >= MIN_SEPARATION_NS &&
                                frame.capturedAt - completedAt >= SETTLE_NS &&
                                (
                                    frame.stamp == null ||
                                        frame.stamp.timestampNanos - checkNotNull(prior.stamp).timestampNanos >= MIN_SEPARATION_NS
                                )
                            ) {
                                onValidated(prior, frame)
                                return@withTimeoutOrNull true
                            }
                        }
                    }
                    // On a static virtual surface the same Image can be read many times.
                    // Ask for a new composition only if no newer buffer has already arrived.
                    val observed = lastBuffer?.stamp
                    if (observed != null && time - lastAdvance >= REDRAW_STALL_NS && redraws < 2 &&
                        observed.sequence != redrawAfter && !source.tapBlocked && current()
                    ) {
                        redraws++
                        redrawAfter = observed.sequence
                        source.requestTapRedraw(redrawAfter)
                    }
                    delay(20)
                }
                problem = if (recent()) "Tap interrupted" else "Tap reference expired"
                false
            }
        if (ready == true) return null
        if (before.stamp != null && (problem == "Waiting for stable target" || problem == "No new frame after tap")) {
            return if (lastBuffer == null) "No new virtual frame" else "Virtual frame not stable"
        }
        return problem
    }

    private companion object {
        const val MAX_SEQUENCE_GAP_NS = 4_500_000_000L
        const val MAX_BASE_AGE_NS = 800_000_000L
        const val REDRAW_STALL_NS = 200_000_000L
        const val SETTLE_NS = 160_000_000L
        const val MIN_SEPARATION_NS = 70_000_000L
        const val INITIAL_BUDGET_NS = 1_400_000_000L
        const val HARD_LIMIT_MS = 2_800L
    }
}

/** A failed dispatch may be retried only after the helper reports that no input was sent.
 * These local samples are never supplied to the remote session or used for the next action. */
internal suspend fun recheckDeclinedTap(
    baseline: TapFrame,
    target: ScreenPoint,
    now: () -> Long,
    active: () -> Boolean,
    capture: suspend () -> TapFrame?,
): String? {
    fun current() = active() && now() - baseline.capturedAt in 0L..3_000_000_000L
    val unavailable = "Tap retry unavailable"
    val changed = "Tap retry target changed"
    var reason: String? = unavailable
    try {
        val finished =
            withTimeoutOrNull(1_200L) {
                var previous: TapFrame? = null
                repeat(2) {
                    if (!current()) return@withTimeoutOrNull
                    val start = now()
                    val frame = capture() ?: return@withTimeoutOrNull
                    if (!current() || !frame.currentAt(now()) || frame.capturedAt < start ||
                        frame.generation != baseline.generation || frame.capturedAt <= baseline.capturedAt ||
                        !frame.advancesWithoutInput(previous ?: baseline)
                    ) {
                        return@withTimeoutOrNull
                    }
                    val prior = previous
                    if (!baseline.matches(frame, target) || (prior != null && !prior.matches(frame, target))) {
                        reason = changed
                        return@withTimeoutOrNull
                    }
                    if (prior == null) {
                        previous = frame
                        delay(100)
                    } else if (frame.capturedAt - prior.capturedAt >= 90_000_000L && current()) {
                        reason = null
                    }
                }
            }
        if (finished == null) return unavailable
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        return unavailable
    }
    return reason
}
