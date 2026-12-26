package io.github.colonelpanic8.freefall.control

import io.github.colonelpanic8.freefall.skydive.FrameStamp
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.util.Base64

/** In-process operations on the Apps panel. Never pass a label or intent to the privileged helper. */
internal interface VirtualAppsPage {
    fun present(displayId: Int): Boolean

    fun ready(displayId: Int): Boolean

    fun open(
        displayId: Int,
        label: String,
    ): AppOpenResult

    fun search(
        displayId: Int,
        text: String,
        clear: Boolean,
    ): Boolean

    fun fallback(displayId: Int): Boolean
}

internal const val OPEN_VIRTUAL_APP = "apps/open"

private fun validLabel(value: String): Boolean =
    value.isNotBlank() && validGridText(value) &&
        value.none { it.isISOControl() || it in "/\\:@" || it == '\u2028' || it == '\u2029' }

internal fun openVirtualApp(label: String): PortalCommand {
    require(validLabel(label))
    return PortalCommand(OPEN_VIRTUAL_APP, buildJsonObject { put("label", label.trim()) })
}

internal enum class GridAction(
    val failure: String? = null,
    val changed: Boolean = false,
) {
    OUTSIDE,
    LAUNCH(changed = true),
    SEARCH(changed = true),
    CHOICES("app candidates shown", true),
    DUPLICATES("multiple apps match", true),
    MISSING("app not found on grid", true),
    BROWSE("search unavailable on grid", true),
    UNAVAILABLE("virtual Apps panel not ready"),
    FAILED("launcher unavailable on virtual display", true),
    INVALID("invalid command parameters"),
}

/** Called synchronously on the UI thread after revalidating the session and display. */
internal fun VirtualAppsPage.route(
    displayId: Int,
    request: PortalCommand,
): GridAction {
    val opening = request.method == OPEN_VIRTUAL_APP
    if (displayId <= 0 || (!opening && request.method != "keyboard/input")) return GridAction.INVALID
    if (!present(displayId)) return if (opening) GridAction.UNAVAILABLE else GridAction.OUTSIDE
    if (!ready(displayId)) return GridAction.UNAVAILABLE

    fun field(key: String) = (request.params[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    if (opening) {
        val label = field("label")?.takeIf(::validLabel) ?: return GridAction.INVALID
        return when (open(displayId, label)) {
            AppOpenResult.OPENED -> GridAction.LAUNCH
            AppOpenResult.FILTERED -> GridAction.CHOICES
            AppOpenResult.AMBIGUOUS -> GridAction.DUPLICATES
            AppOpenResult.NOT_FOUND -> GridAction.MISSING
            AppOpenResult.UNAVAILABLE -> GridAction.UNAVAILABLE
            AppOpenResult.FAILED -> GridAction.FAILED
        }
    }

    // Literal keyboard input on our own grid can update the search field, never launch an app.
    val encoded = field("base64_text")?.takeIf { it.length <= 512 } ?: return GridAction.INVALID
    val clear = (request.params["clear"] as? JsonPrimitive)?.takeUnless { it.isString }?.booleanOrNull ?: return GridAction.INVALID
    val text =
        try {
            Base64.getDecoder().decode(encoded).decodeToString(throwOnInvalidSequence = true)
        } catch (_: IllegalArgumentException) {
            return GridAction.INVALID
        } catch (_: java.nio.charset.CharacterCodingException) {
            return GridAction.INVALID
        }
    if (!validGridText(text)) return GridAction.INVALID
    if (search(displayId, text, clear)) return GridAction.SEARCH
    return if (fallback(displayId)) GridAction.BROWSE else GridAction.UNAVAILABLE
}

/**
 * In-process grid updates do not issue Binder inputs. Hold cached images behind an equivalent
 * display-local barrier until a real newer buffer arrives. The helper's next input supersedes it.
 */
internal class GridFrameBarrier {
    private var sequence = 0L
    private var before = 0L
    private var changedAt = 0L
    private var requested = false

    @Synchronized
    fun changed(now: Long) {
        before = sequence
        changedAt = now
        requested = false
    }

    @Synchronized
    fun observe(
        frame: FrameStamp,
        now: Long,
        redraw: (Long) -> Unit,
    ): FrameStamp {
        sequence = maxOf(sequence, frame.sequence)
        if (changedAt == 0L) return frame
        if (frame.lastInputNanos >= changedAt) {
            changedAt = 0L
            return frame
        }
        val guarded = frame.copy(lastInputSequence = maxOf(frame.lastInputSequence, before), lastInputNanos = changedAt)
        if (!guarded.fresh && !requested && now - changedAt >= 350_000_000L && frame.sequence > 0) {
            requested = true
            redraw(frame.sequence)
        }
        return guarded
    }
}
