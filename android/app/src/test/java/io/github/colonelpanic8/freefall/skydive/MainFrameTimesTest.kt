package io.github.colonelpanic8.freefall.skydive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MainFrameTimesTest {
    private val video = VideoTimeBase()
    private var elapsed = 1_001_000L
    private var wallAdjustment = 0L
    private var extraSleep = 0L
    private val history =
        MainFrameTimes {
            FrameClocks(elapsed + wallAdjustment, elapsed, elapsed - 824_056L - extraSleep)
        }.apply { beginPeer() }
    private val boundary = NTP_EPOCH_MILLIS + 1_000_000L
    private val remote = boundary - 822_056L

    private fun stamp(t: FrameClocks) = video.submitted(t, t.uptime, t.elapsed - 40L, t.uptime - 40L)

    private fun sleepFrame(): FrameTime {
        elapsed = 1_002_000L
        assertNull(stamp(FrameClocks(100_000L, 100_000L, 100_000L)))
        return checkNotNull(stamp(FrameClocks(1_002_000L, 1_002_000L, 177_944L)))
    }

    @Test
    fun progressesWithVideoAfterDeepSleep() {
        val first = sleepFrame()
        assertEquals(824_056L, first.sleep)
        assertEquals(1_001_960L + NTP_EPOCH_MILLIS, first.captureNtp)
        history.add(7, 0, first)
        assertEquals(first, history.match(remote, boundary, 7, 0).time)
        elapsed += 1_966
        val second = checkNotNull(stamp(FrameClocks(elapsed, elapsed, 179_910)))
        history.add(7, 0, second)
        assertEquals(second, history.match(boundary - 820_090, boundary, 7, 0).time)
    }

    @Test
    fun wallChangeAloneOrSleepDuringCaptureIsNotEvidence() {
        assertNull(stamp(FrameClocks(100_000, 100_000, 100_000)))
        assertNull(stamp(FrameClocks(1_002_000, 177_944, 177_944)))
        assertNull(stamp(FrameClocks(1_003_000, 1_002_000, 177_944)))
        assertNull(video.submitted(FrameClocks(1_002_000, 1_002_000, 177_944), 177_942, 1_001_803, 177_900))
        assertNull(video.submitted(FrameClocks(1_002_000, 1_002_000, 177_944), 177_945, 1_001_956, 177_900))
    }

    @Test
    fun rejectsMismatchedAmbiguousAndNonpositiveTimes() {
        val first = sleepFrame()
        history.add(7, 0, first)
        assertNull(history.match(remote - 7, boundary, 7, 0).time)
        assertNull(history.match(0, boundary, 7, 0).time)
        assertNull(history.match(Long.MIN_VALUE, boundary, 7, 0).time)
        assertEquals(first, history.match(remote + 2, boundary, 7, 0).time)
        history.add(7, 0, first.copy(videoNtp = first.videoNtp + 5))
        assertNull(history.match(remote + 1, boundary, 7, 0).time)
        assertNull(history.match(Long.MAX_VALUE, boundary, 7, 0).time)
    }

    @Test
    fun neverPromotesFrameCapturedBeforeInputOrResume() {
        val first = sleepFrame()
        history.add(7, 0, first)
        assertNull(history.match(remote, first.captureNtp + 1, 7, 0).time)
        assertNull(history.match(remote, first.captureNtp - 5, 7, 0).time)
        assertNull(history.match(remote, boundary, 8, 0).time)
        assertNull(history.match(remote, boundary, 7, 2).time)
        assertNull(history.match(remote, boundary, 7, 1).time)
        history.clear()
        assertNull(history.match(remote, boundary, 7, 0).time)
        history.add(7, 1, first)
        assertNull(history.match(remote, boundary, 7, 1).time)
    }

    @Test
    fun normalPeerClockLocksOutAnAlternateInterpretationAcrossResume() {
        val first = sleepFrame()
        history.add(7, 0, first)
        assertNull(history.match(boundary + 2_001L, boundary, 7, 0).time)
        history.clear()
        history.add(7, 0, first)
        assertNull(history.match(remote, boundary, 7, 0).time)
        history.beginPeer()
        assertNull(history.match(remote, boundary, 7, 0).time)
        history.add(7, 0, first)
        assertNull(history.match(remote, boundary, 7, 0).time)
        elapsed += 100
        val next = checkNotNull(stamp(FrameClocks(elapsed, elapsed, 178_044)))
        history.add(7, 0, next)
        assertEquals(next, history.match(remote + 100, boundary, 7, 0).time)
    }

    @Test
    fun changingClockDuringNetworkWaitInvalidatesOldMatch() {
        history.add(7, 0, sleepFrame())
        elapsed += 2_000L
        wallAdjustment = 2_000L
        assertNull(history.match(remote, boundary, 7, 0).time)
        wallAdjustment = 0L
        extraSleep = 1_950L
        assertNull(history.match(remote, boundary, 7, 0).time)
    }

    @Test
    fun boundedHistoryRejectsExpiredFramesEvenIfPhoneWasAsleep() {
        val first = sleepFrame()
        history.add(7, 0, first)
        elapsed += 15_001L
        assertNull(history.match(remote, boundary, 7, 0).time)
        elapsed = first.elapsed - 1L
        assertNull(history.match(remote, boundary, 7, 0).time)
        elapsed = first.elapsed + 1_000L
        repeat(180) { history.add(7, 0, first.copy(videoNtp = first.videoNtp + (it + 1) * 100L)) }
        assertNull(history.match(remote, boundary, 7, 0).time)
    }
}
