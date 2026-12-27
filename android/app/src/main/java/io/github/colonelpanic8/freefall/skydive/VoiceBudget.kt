package io.github.colonelpanic8.freefall.skydive

import android.annotation.SuppressLint
import android.content.Context
import java.time.LocalDate
import java.time.YearMonth

internal data class VoiceUsage(
    val input: Long,
    val output: Long,
) {
    // Beijing 3.1 Flash costs ¥1.5/M input and ¥12/M output. Keep half-micro-yuan
    // precision across requests and only round up for display and preflight.
    val halfMicros: Long get() = 3 * input + 24 * output
}

internal data class VoiceTotals(
    val dayMicros: Long,
    val monthMicros: Long,
    val dayTokens: Long,
    val monthTokens: Long,
    val uncertainMicros: Long,
)

internal class VoiceReservation(
    val day: LocalDate,
    val micros: Long,
) {
    var settled = false
}

/**
 * On-device list prices before any account-level discounts or trial quota. One shared lock
 * serializes the preview and all sessions. Call reserve/settle on an IO thread. In-flight
 * amounts persist across process death, and late receipts belong to the original local day.
 */
internal class VoiceBudget(
    private val storage: Storage,
    private val today: () -> LocalDate,
) {
    constructor(context: Context) : this(Preferences(context), { LocalDate.now() })

    internal interface Storage {
        fun read(key: String): Long

        fun commit(changes: Map<String, Long>): Boolean
    }

    private class Preferences(
        context: Context,
    ) : Storage {
        private val prefs =
            context.applicationContext.getSharedPreferences("wongpilot.voice.cost", Context.MODE_PRIVATE)

        override fun read(key: String) = prefs.getLong(key, 0L)

        @SuppressLint("UseKtx") // The KTX edit block discards commit()'s success flag.
        override fun commit(changes: Map<String, Long>): Boolean {
            // We need the synchronous return value before a potentially billable call.
            val editor = prefs.edit()
            changes.forEach { (key, value) -> editor.putLong(key, value) }
            return editor.commit()
        }
    }

    private data class Counters(
        val halfMicros: Long,
        val tokens: Long,
        val held: Long,
    ) {
        val micros: Long get() = (halfMicros + 1) / 2 + held

        fun receipt(
            usage: VoiceUsage,
            reserved: Long,
        ) = Counters(
            halfMicros + usage.halfMicros,
            tokens + usage.input + usage.output,
            held - reserved,
        )

        fun values(period: String) = mapOf("$period.cost" to halfMicros, "$period.tokens" to tokens, "$period.held" to held)
    }

    private fun counters(period: String) =
        Counters(
            storage.read("$period.cost"),
            storage.read("$period.tokens"),
            storage.read("$period.held"),
        )

    fun snapshot(): VoiceTotals =
        synchronized(lock) {
            val date = today()
            val day = counters(date.toString())
            val month = counters(YearMonth.from(date).toString())
            VoiceTotals(day.micros, month.micros, day.tokens, month.tokens, month.held)
        }

    fun reserve(
        text: String,
        instruction: String,
        limitFen: Long,
    ): VoiceReservation? =
        synchronized(lock) {
            if (text.isBlank() || limitFen !in 1L..999_999L) return null
            val date = today()
            val day = date.toString()
            val month = YearMonth.from(date).toString()
            // Heuristic only. Pauses, pronunciation and speed can change generated audio
            // length. Include a fixed allowance for short replies and instructions.
            val input = 3L * (text.length.toLong() + instruction.length) + 64L
            val output = 12L * text.length + 96L
            val estimate = (VoiceUsage(input, output).halfMicros + 1) / 2
            val current = counters(month)
            val limit = limitFen * 10_000L
            if (current.halfMicros !in 0L..(2 * limit) || current.held !in 0L..limit) return null
            if (current.micros + estimate > limit) return null
            val dayHeld = storage.read("$day.held")
            if (dayHeld !in 0L..current.held) return null
            val holds = mapOf("$day.held" to dayHeld + estimate, "$month.held" to current.held + estimate)
            if (!storage.commit(holds)) return null
            VoiceReservation(date, estimate)
        }

    /** A missing/invalid receipt keeps the hold. Only a known rejection may release it at zero cost. */
    fun settle(
        reservation: VoiceReservation,
        usage: VoiceUsage?,
    ) {
        synchronized(lock) {
            if (reservation.settled) return
            reservation.settled = true
            val validTokens = 0L..Int.MAX_VALUE.toLong()
            if (usage == null || usage.input !in validTokens || usage.output !in validTokens) return
            val day = reservation.day.toString()
            val month = YearMonth.from(reservation.day).toString()
            val daily = counters(day)
            val monthly = counters(month)
            if (minOf(daily.held, monthly.held) < reservation.micros) return
            storage.commit(
                daily.receipt(usage, reservation.micros).values(day) +
                    monthly.receipt(usage, reservation.micros).values(month),
            )
        }
    }

    private companion object {
        val lock = Any()
    }
}
