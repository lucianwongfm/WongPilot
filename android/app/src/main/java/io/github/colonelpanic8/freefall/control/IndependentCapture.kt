package io.github.colonelpanic8.freefall.control

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable

/** Only a rate-limit response (null) permits another read. A frame is never cached or replayed. */
internal class IndependentCapture(
    private val uptime: () -> Long,
) {
    private val mutex = Mutex()
    private var lastRequest = -INTERVAL_MS

    suspend fun <F : Closeable> next(
        valid: () -> Boolean,
        matches: (F) -> Boolean,
        request: suspend () -> F?,
    ): F =
        mutex.withLock {
            repeat(2) {
                delay(INTERVAL_MS - (uptime() - lastRequest))
                if (!valid()) throw CaptureRejected(false)
                var pending: F? = null
                try {
                    // Keep ownership across the timeout boundary, including prompt cancellation.
                    withTimeoutOrNull(1_600L) {
                        lastRequest = uptime()
                        pending = request()
                        true
                    } ?: throw CaptureRejected(false)
                    val frame = pending ?: return@repeat
                    if (!valid() || !matches(frame)) throw CaptureRejected(false)
                    pending = null
                    return@withLock frame
                } finally {
                    pending?.close()
                }
            }
            throw CaptureRejected(false)
        }

    private companion object {
        const val INTERVAL_MS = 345L
    }
}
