package io.github.colonelpanic8.freefall.control

import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlin.coroutines.resume

internal sealed interface IndependentAction {
    data class Global(
        val action: Int,
    ) : IndependentAction

    data class Stroke(
        val start: ScreenPoint,
        val end: ScreenPoint,
    )

    data class Gesture(
        val duration: Long,
        val strokes: List<Stroke>,
    ) : IndependentAction
}

/** All coordinates are physical pixels in the last captured default display. Never clamp to another target. */
internal fun PortalCommand.independentAction(
    width: Int,
    height: Int,
): IndependentAction {
    fun reject(): Nothing = throw PortalCommandFailure("invalid command parameters", dispatched = false)

    fun number(key: String): Int = (params[key] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: reject()

    fun point(
        x: String,
        y: String,
    ): ScreenPoint {
        val p = ScreenPoint(number(x), number(y))
        if (p.x !in 0 until width || p.y !in 0 until height) reject()
        return p
    }

    fun stroke(suffix: String) =
        IndependentAction.Stroke(point("start${suffix}X", "start${suffix}Y"), point("end${suffix}X", "end${suffix}Y"))

    fun duration() = number("duration").toLong().takeIf { it in 1L..2_000L } ?: reject()

    return when (method) {
        "global" -> {
            val action = number("action")
            when (action) {
                ScreenPrimitives.GLOBAL_BACK,
                ScreenPrimitives.GLOBAL_HOME,
                ScreenPrimitives.GLOBAL_NOTIFICATIONS,
                -> IndependentAction.Global(action)

                else -> reject()
            }
        }

        "tap" -> {
            val p = point("x", "y")
            IndependentAction.Gesture(ScreenPrimitives.TAP_MS, listOf(IndependentAction.Stroke(p, p)))
        }

        "swipe" -> {
            IndependentAction.Gesture(duration(), listOf(stroke("")))
        }

        "pinch" -> {
            IndependentAction.Gesture(duration(), listOf(stroke("A"), stroke("B")))
        }

        else -> {
            reject()
        }
    }
}

/**
 * A true dispatch return only means queued. Cancellation/timeout after acceptance is
 * ambiguous, so never report it as a refusal that could be replayed.
 */
internal suspend fun awaitIndependentGesture(
    durationMs: Long,
    current: () -> Boolean,
    dispatch: (complete: (Boolean) -> Unit) -> Boolean,
) {
    val completed =
        withTimeoutOrNull(durationMs + 1_200L) {
            suspendCancellableCoroutine<Boolean> { continuation ->
                if (!current() || !continuation.isActive) {
                    throw PortalCommandFailure("Interrupted before dispatch", dispatched = false)
                }
                val accepted =
                    dispatch { success ->
                        if (continuation.isActive) continuation.resume(success)
                    }
                if (!accepted) throw PortalCommandFailure("touch was not accepted", dispatched = false)
            }
        }
    if (completed != true) throw PortalCommandFailure("the gesture was only partly delivered")
}
