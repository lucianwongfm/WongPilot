package io.github.colonelpanic8.freefall.control

/** One policy per virtual display. All decisions run under the ImageReader state lock. */
internal class VirtualRedraw {
    private var fallbackFor = 0L
    private var requestedSequence = 0L

    fun needsRedraw(
        sequence: Long,
        timestampNanos: Long?,
        lastInputSequence: Long,
        lastInputNanos: Long,
        nowNanos: Long,
        refreshAfterSequence: Long,
    ): Boolean {
        // A second independent sample may be needed even when the first post-input
        // buffer was valid. A newer buffer arriving during IPC already satisfies the request.
        if (refreshAfterSequence != 0L) {
            if (refreshAfterSequence <= 0L || refreshAfterSequence != sequence ||
                timestampNanos == null || requestedSequence == sequence
            ) {
                return false
            }
            requestedSequence = sequence
            return true
        }

        // A no-op gesture may never produce a buffer. Keep the ordinary single
        // fallback per input independent of any explicit confirmation request.
        if (lastInputNanos == 0L || fallbackFor == lastInputNanos || nowNanos - lastInputNanos < 350_000_000L) return false
        if (sequence > lastInputSequence && (timestampNanos ?: 0L) > lastInputNanos) return false
        fallbackFor = lastInputNanos
        return true
    }
}
