package io.github.colonelpanic8.freefall.control

import android.text.InputType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.util.Base64

internal const val IME_NOT_READY = "ime connection unavailable"
internal const val IME_WRONG_WINDOW = "ime window mismatch"
internal const val IME_FIELD_CHANGED = "ime binding changed"
internal const val IME_NO_SNAPSHOT = "ime surrounding text unavailable"
internal const val IME_RESTRICTED = "ime unsuitable field"
internal const val IME_COMPOSING = "ime composition active"
internal const val IME_INTERRUPTED = "ime action expired"

private const val CONTEXT = 32
private const val MAX_DRAFT = 8_192

internal fun PortalCommand.chineseDraft(): String? = insertionDraft()?.takeIf { it.containsHan() }

internal fun PortalCommand.insertionDraft(): String? {
    if (method != "keyboard/input") return null
    if ((params["clear"] as? JsonPrimitive)?.booleanOrNull != false) return null
    val encoded = (params["base64_text"] as? JsonPrimitive)?.content ?: return null
    return try {
        Base64
            .getDecoder()
            .decode(encoded)
            .decodeToString(throwOnInvalidSequence = true)
    } catch (_: IllegalArgumentException) {
        throw PortalCommandFailure("invalid command parameters", dispatched = false)
    } catch (_: java.nio.charset.CharacterCodingException) {
        throw PortalCommandFailure("invalid command parameters", dispatched = false)
    }
}

// Neither these objects nor exception messages should expose the draft in logs.
internal class ImeField(
    val token: Any,
    val owner: String,
    val inputType: Int,
    val composing: Boolean,
    val read: suspend (Int, Int) -> ImeSnapshot?,
    val commit: (String) -> Unit,
    val selectionRevision: Long = 0,
    val press: ((Int) -> Unit)? = null,
)

internal class ImeSnapshot(
    private val text: String,
    private val start: Int,
    private val end: Int,
    private val offset: Int,
) {
    private val left get() = minOf(start, end)
    private val right get() = maxOf(start, end)

    private fun valid(index: Int) =
        index in 0..text.length &&
            !(index in 1 until text.length && text[index - 1].isHighSurrogate() && text[index].isLowSurrogate())

    fun usable() = offset >= -1 && valid(start) && valid(end)

    fun sameAs(other: ImeSnapshot) = start == other.start && end == other.end && offset == other.offset && text == other.text

    // SurroundingText indexes are relative to its slice. -1 means the absolute offset
    // is unknown. Require the exact insertion, both visible neighbours and the cursor.
    fun confirms(
        inserted: String,
        after: ImeSnapshot,
    ): Boolean {
        if (!after.usable() || after.start != after.end || after.left < inserted.length) return false
        val at = after.left - inserted.length
        if (offset >= 0 && after.offset >= 0 && offset.toLong() + left != after.offset.toLong() + at) return false
        return after.text.regionMatches(at, inserted, 0, inserted.length) &&
            after.text.substring(0, at) == text.substring(0, left) &&
            after.text.substring(after.right) == text.substring(right)
    }
}

private fun refuse(reason: String): Nothing = throw PortalCommandFailure(reason, dispatched = false)

/**
 * Runs on Main. Only reads may suspend. An attempted commit always consumes this
 * command, including exceptions, disconnects and missing or partial receipts.
 */
internal class MainIme(
    val enabled: () -> Boolean,
    private val editor: () -> ImeField?,
) {
    suspend fun insert(
        draft: String,
        current: () -> Boolean,
        window: suspend () -> String?,
    ) {
        if (draft.length !in 1..MAX_DRAFT) refuse("invalid command parameters")
        edit(draft, current, window) { target -> target.commit(draft) }
    }

    suspend fun press(
        code: Int,
        current: () -> Boolean,
        window: suspend () -> String?,
    ) {
        edit(null, current, window) { target -> checkNotNull(target.press).invoke(code) }
    }

    private suspend fun edit(
        draft: String?,
        current: () -> Boolean,
        window: suspend () -> String?,
        dispatch: (ImeField) -> Unit,
    ) {
        var attempted = false
        try {
            if (!current()) refuse(IME_INTERRUPTED)
            val initial = editor()
            val anchor = window() ?: refuse(IME_WRONG_WINDOW)
            val owner = anchor.substringAfter(':', "")
            val windowId = anchor.substringBefore(':').toIntOrNull()
            if (windowId == null || windowId < 0 || owner.isBlank()) refuse(IME_WRONG_WINDOW)
            var first = initial
            // Only wait for the initial connection. Never transfer to another one.
            for (attempt in 0..6) {
                if (!current()) refuse(IME_INTERRUPTED)
                if (first != null) break
                if (attempt > 0) delay(35)
                first = editor()
            }
            val pinned = first ?: refuse(IME_NOT_READY)

            fun bound(): ImeField {
                val field = editor() ?: refuse(IME_FIELD_CHANGED)
                if (field.token !== pinned.token || field.inputType != pinned.inputType || field.owner != pinned.owner) {
                    refuse(IME_FIELD_CHANGED)
                }
                if (field.owner != owner) refuse(IME_WRONG_WINDOW)
                if (!attempted && pinned.selectionRevision != field.selectionRevision) refuse(TEXT_SNAPSHOT_CHANGED)
                val type = field.inputType
                if ((type and InputType.TYPE_MASK_CLASS) != InputType.TYPE_CLASS_TEXT ||
                    (type and InputType.TYPE_MASK_VARIATION) in passwordTypes
                ) {
                    refuse(IME_RESTRICTED)
                }
                if (field.composing) refuse(IME_COMPOSING)
                return field
            }

            suspend fun snapshot(): ImeSnapshot {
                if (!current()) refuse(IME_INTERRUPTED)
                return bound().read(CONTEXT, CONTEXT)?.takeIf { it.usable() } ?: refuse(IME_NO_SNAPSHOT)
            }

            val before = snapshot()
            delay(32)
            if (!before.sameAs(snapshot())) refuse(TEXT_SNAPSHOT_CHANGED)
            if (window() != anchor) refuse(IME_WRONG_WINDOW)
            currentCoroutineContext().ensureActive()
            if (!enabled()) refuse(IME_NOT_READY)
            val target = bound()
            if (draft == null && target.press == null) refuse(IME_NOT_READY)
            if (!current()) refuse(IME_INTERRUPTED)
            attempted = true
            dispatch(target)
            // Keys can change focus intentionally. Their receipt means dispatch only.
            if (draft == null) return

            // The target may apply the edit asynchronously. Read only, never replay.
            repeat(5) { attempt ->
                if (attempt > 0) delay(50)
                currentCoroutineContext().ensureActive()
                val after = bound().read(CONTEXT + draft.length, CONTEXT)
                if (after != null && before.confirms(draft, after)) {
                    if (window() != anchor) refuse(IME_WRONG_WINDOW)
                    bound()
                    return
                }
            }
            throw PortalCommandFailure(TEXT_WRITE_UNVERIFIED, dispatched = true)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (attempted) {
                val reason = if (draft == null) "the key was only partly delivered" else TEXT_WRITE_UNVERIFIED
                throw PortalCommandFailure(reason, dispatched = true)
            }
            if (error is PortalCommandFailure) throw error
            refuse(IME_NOT_READY)
        }
    }

    private companion object {
        val passwordTypes =
            setOf(
                InputType.TYPE_TEXT_VARIATION_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
                InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            )
    }
}
