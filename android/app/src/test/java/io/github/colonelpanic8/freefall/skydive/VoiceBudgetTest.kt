package io.github.colonelpanic8.freefall.skydive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.concurrent.Callable
import java.util.concurrent.Executors

class VoiceBudgetTest {
    private class Memory : VoiceBudget.Storage {
        val values = mutableMapOf<String, Long>()
        var writable = true

        override fun read(key: String) = values[key] ?: 0L

        override fun commit(changes: Map<String, Long>): Boolean {
            if (writable) values.putAll(changes)
            return writable
        }
    }

    private val file = Memory()
    private var date = LocalDate.of(2026, 12, 30)
    private val ledger = VoiceBudget(file) { date }
    private val empty = VoiceTotals(0, 0, 0, 0, 0)
    private val message = "说".repeat(30)

    @Test
    fun `receipt replaces reserve and rounds only the aggregate cost`() {
        val first = checkNotNull(ledger.reserve("欢迎使用百炼语音合成。", "轻松", 1000))
        ledger.settle(first, VoiceUsage(11, 30))
        assertEquals(VoiceTotals(377, 377, 41, 41, 0), ledger.snapshot())
        val next = checkNotNull(ledger.reserve("一", "", 1000))
        ledger.settle(first, VoiceUsage(500, 400))
        ledger.settle(next, VoiceUsage(1, 0))
        assertEquals(VoiceTotals(378, 378, 42, 42, 0), ledger.snapshot())
        assertTrue(file.values.keys.all { it.matches(Regex("""[0-9-]+\.(cost|tokens|held)""")) })
    }

    @Test
    fun `simultaneous callers share the same headroom before making a request`() {
        val pool = Executors.newFixedThreadPool(4)
        try {
            val calls = List(16) { Callable { VoiceBudget(file) { date }.reserve(message, "", 1) } }
            val admitted = pool.invokeAll(calls).mapNotNull { it.get() }.single()
            assertEquals(admitted.micros, ledger.snapshot().uncertainMicros)
            assertEquals(admitted.micros, ledger.snapshot().monthMicros)
            ledger.settle(admitted, VoiceUsage(0, 0))
            assertEquals(empty, ledger.snapshot())
            assertNotNull(ledger.reserve(message, "", 1))
        } finally {
            pool.shutdownNow()
        }
    }

    @Test
    fun `missing usage and process death both keep the charge reserved`() {
        val first = checkNotNull(ledger.reserve(message, "", 1))
        ledger.settle(first, null)
        val second = checkNotNull(ledger.reserve(message, "自然", 2))
        assertTrue(second.micros > first.micros)
        val restarted = VoiceBudget(file) { date }
        val pending = first.micros + second.micros
        assertEquals(VoiceTotals(pending, pending, 0, 0, pending), restarted.snapshot())
        assertNull(restarted.reserve(message, "", 1))
    }

    @Test
    fun `late receipts use the original day even across month and year boundaries`() {
        val first = checkNotNull(ledger.reserve(message, "", 1))
        date = date.plusDays(1)
        ledger.settle(first, VoiceUsage(2, 1))
        assertEquals(VoiceTotals(0, 15, 0, 3, 0), ledger.snapshot())
        val second = checkNotNull(ledger.reserve(message, "", 1))
        date = date.plusDays(1)
        assertEquals(empty, ledger.snapshot())
        val jan = checkNotNull(ledger.reserve(message, "", 1))
        ledger.settle(second, VoiceUsage(2, 4))
        assertEquals(jan.micros, ledger.snapshot().monthMicros)
        date = date.minusDays(1)
        assertEquals(VoiceTotals(51, 66, 6, 9, 0), ledger.snapshot())
    }

    @Test
    fun `actual cost can exceed an estimate and then blocks further traffic`() {
        val first = checkNotNull(ledger.reserve(message, "", 1))
        ledger.settle(first, VoiceUsage(2, 1000))
        assertEquals(12_003L, ledger.snapshot().monthMicros)
        assertNull(ledger.reserve("一", "", 1))
        val next = checkNotNull(ledger.reserve("一", "", 2))
        ledger.settle(next, VoiceUsage(-1, Long.MAX_VALUE))
        assertEquals(next.micros, ledger.snapshot().uncertainMicros)
        assertEquals(1002L, ledger.snapshot().monthTokens)
    }

    @Test
    fun `invalid cap or failed persistence cannot admit cloud speech`() {
        assertNull(ledger.reserve(message, "", 0))
        assertNull(ledger.reserve(message, "", Long.MAX_VALUE))
        assertNull(ledger.reserve(" ", "快乐", 10))
        assertNull(ledger.reserve(message.repeat(20), "", 1))
        file.writable = false
        assertNull(ledger.reserve(message, "", 1000))
        assertEquals(empty, ledger.snapshot())
    }

    @Test
    fun `invalid persisted counters cannot create extra headroom`() {
        file.values["2026-12.cost"] = Long.MAX_VALUE
        assertNull(ledger.reserve(message, "", 1000))
        file.values.clear()
        file.values["2026-12.held"] = -1
        assertNull(ledger.reserve(message, "", 1000))
        file.values.clear()
        file.values["2026-12-30.held"] = 10
        assertNull(ledger.reserve(message, "", 1000))
    }
}
