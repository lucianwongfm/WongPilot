package io.github.colonelpanic8.freefall.skydive

import kotlin.math.abs

internal const val NTP_EPOCH_MILLIS = 2_208_988_800_000L

/** Sampled together. Only elapsed time includes deep sleep without following wall clock edits. */
internal data class FrameClocks(
    val wall: Long,
    val elapsed: Long,
    val uptime: Long,
)

internal data class FrameTime(
    val videoNtp: Long,
    val captureNtp: Long,
    val elapsed: Long,
    val captureUptime: Long,
    val sleep: Long,
)

/**
 * WebRTC derives video NTP from a process-wide offset against CLOCK_MONOTONIC.
 * Approximate that offset from the first local submission, never from a remote command.
 * A wall-clock change alone, or a suspend during capture, cannot establish a match.
 */
internal class VideoTimeBase {
    private var origin: FrameClocks? = null

    @Synchronized
    fun submitted(
        now: FrameClocks,
        frameUptime: Long,
        captureElapsed: Long,
        captureUptime: Long,
    ): FrameTime? {
        if (frameUptime !in captureUptime..now.uptime || now.elapsed - captureElapsed !in 0L..500L) return null
        if (abs((now.elapsed - captureElapsed) - (now.uptime - captureUptime)) > 5L) return null
        val first = origin ?: now.also { origin = it }
        val awake = now.uptime - first.uptime
        val sleep = now.elapsed - first.elapsed - awake
        if (sleep < 1_000L || abs(now.wall - first.wall - awake - sleep) > 250L) return null
        return FrameTime(
            videoNtp = NTP_EPOCH_MILLIS + first.wall + (frameUptime - first.uptime),
            captureNtp = NTP_EPOCH_MILLIS + now.wall - (now.elapsed - captureElapsed),
            elapsed = captureElapsed,
            captureUptime = captureUptime,
            sleep = sleep,
        )
    }
}

internal data class FrameMatch(
    val time: FrameTime? = null,
    // Fixed diagnostic labels and durations only. Do not include the command or screen content.
    val issue: String? = null,
)

/** Only timing metadata for this stream, never pixels, audio, or command contents. */
internal class MainFrameTimes(
    private val clock: () -> FrameClocks,
) {
    private data class Entry(
        val visible: Long,
        val generation: Long,
        val time: FrameTime,
    )

    private val recent = ArrayDeque<Entry>()
    private var peerStart = 0L
    private var wallTimeSeen = false

    @Synchronized
    fun beginPeer() {
        recent.clear()
        peerStart = clock().wall + NTP_EPOCH_MILLIS
        wallTimeSeen = false
    }

    @Synchronized
    fun clear() = recent.clear()

    @Synchronized
    fun add(
        visible: Long,
        generation: Long,
        time: FrameTime,
    ) {
        if (generation % 2L != 0L || peerStart == 0L || time.captureNtp < peerStart) return
        if (recent.size >= 180) recent.removeFirst()
        recent.addLast(Entry(visible, generation, time))
    }

    /** Only a unique, already submitted frame from the current input boundary can qualify. */
    @Synchronized
    fun match(
        capture: Long,
        minimumCapture: Long,
        visible: Long,
        generation: Long,
    ): FrameMatch {
        if (capture <= 0L || peerStart == 0L) return FrameMatch(issue = "没有可核对的时间记录")
        // Once this connection has used the normal timeline, do not reinterpret
        // an older wall timestamp as a new frame from another clock.
        if (capture >= peerStart - 1_000L) wallTimeSeen = true
        if (capture >= minimumCapture) return normal
        if (wallTimeSeen) return FrameMatch(issue = "本次连接沿用系统时间")
        if (recent.isEmpty()) return FrameMatch(issue = "没有稳定的休眠计时记录")
        // Allow timestamp alignment and rounding only when identifying the local frame.
        val entry = recent.singleOrNull { capture in (it.time.videoNtp - 6L)..(it.time.videoNtp + 6L) }
        if (entry == null) {
            val nearest = recent.minOf { abs(it.time.videoNtp - capture) }
            return FrameMatch(issue = "未唯一匹配主屏画面，最小偏差 $nearest ms")
        }
        if (entry.visible != visible || entry.generation != generation) return FrameMatch(issue = "主屏或操作步骤已变化")
        val time = entry.time
        val now = clock()
        val age = now.elapsed - time.elapsed
        if (age !in 0L..15_000L) return FrameMatch(issue = "主屏画面超出核对时限")
        if (abs(now.uptime - time.captureUptime - age) > 10L ||
            abs(now.wall + NTP_EPOCH_MILLIS - time.captureNtp - age) > 10L
        ) {
            return FrameMatch(issue = "等待期间手机计时已变化")
        }
        // Use the beginning of capture, with a margin, not encode or receipt time.
        if (time.captureNtp - 12L < minimumCapture) return FrameMatch(issue = "画面采集时间仍早于操作要求")
        return FrameMatch(time = time)
    }

    private companion object {
        val normal = FrameMatch()
    }
}
