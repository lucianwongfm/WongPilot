package io.github.colonelpanic8.freefall.skydive

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class CloudVoiceTest {
    private class Memory(
        private val onCommit: () -> Unit = {},
    ) : VoiceBudget.Storage {
        val saved = mutableMapOf<String, Long>()

        override fun read(key: String) = saved[key] ?: 0L

        override fun commit(changes: Map<String, Long>): Boolean {
            onCommit()
            saved.putAll(changes)
            return true
        }
    }

    private class Player : VoicePlayer {
        val frames = mutableListOf<Byte>()
        val playing = CompletableDeferred<Unit>()
        var closed = false
        var drained = false

        override val started get() = frames.isNotEmpty()

        override suspend fun write(pcm: ByteArray) {
            frames += pcm.toList()
            playing.complete(Unit)
        }

        override suspend fun drain() {
            drained = true
        }

        override fun close() {
            closed = true
        }
    }

    private val budget = VoiceBudget(Memory()) { LocalDate.of(2026, 12, 27) }
    private val options = VoiceOptions(enabled = true, hasKey = true)
    private val player = Player()

    @Test
    fun styles() {
        assertFalse(VoiceOptions().enabled)
        assertEquals(1000L, VoiceOptions().limitFen)
        assertEquals(VoiceMood.CALM, options.resolve("已完成，请核对转账金额"))
        assertEquals(VoiceMood.CALM, options.resolve("发送失败"))
        assertEquals(VoiceMood.LIVELY, options.resolve("找到了！"))
        assertEquals(VoiceMood.FRIENDLY, options.resolve("想听听吗？"))
        assertEquals(VoiceMood.CALM, options.copy(mood = VoiceMood.CALM).resolve("恭喜你"))
        val instructions =
            VoiceMood.entries.flatMap { mood ->
                VoiceIntensity.entries.map { intensity ->
                    options.copy(mood = mood, intensity = intensity).instruction("用户的私人信息")
                }
            }
        assertTrue(instructions.all { it.length <= 50 && !it.contains("私人信息") })
        assertEquals(9, instructions.toSet().size)
        assertTrue(validVoiceKey("sk-" + "x".repeat(32)))
        assertTrue(validVoiceKey("st-" + "x".repeat(32)))
        assertFalse(validVoiceKey("sk-short"))
        assertFalse(validVoiceKey("sk-aaaaaaaaaaaa\r\nbbb"))
    }

    @Test
    fun noCloudWithoutOptInOrBudget() =
        runTest {
            val voice = CloudVoice(budget) { _, _, _, _, _ -> error("unexpected request") }
            for (choice in listOf(VoiceOptions(), options.copy(limitFen = 0), options.copy(limitFen = 1))) {
                val result = voice.play("测试".repeat(60), choice, { "fixture" }, Player())
                assertTrue(result.useSystem)
                assertEquals(0, budget.snapshot().monthMicros)
            }
            assertTrue(voice.play("测试", options, { null }, Player()).useSystem)
            assertTrue(voice.play("测".repeat(401), options, { "fixture" }, Player()).useSystem)
            assertEquals(0, budget.snapshot().monthMicros)
        }

    @Test
    fun streamsInOrderAndSettlesOnce() =
        runTest {
            val voice =
                CloudVoice(budget) { _, _, text, instruction, onAudio ->
                    assertTrue(budget.snapshot().uncertainMicros > 0)
                    assertEquals("找到了！", text)
                    assertEquals(options.instruction(text), instruction)
                    onAudio(byteArrayOf(1, 2))
                    player.playing.await()
                    onAudio(byteArrayOf(3, 4))
                    VoiceUsage(10, 20)
                }
            val result = voice.play("找到了！", options, { "fixture" }, player)
            assertFalse(result.useSystem)
            assertTrue(result.status.contains("轻快"))
            assertTrue(player.closed && player.drained)
            assertEquals(listOf<Byte>(1, 2, 3, 4), player.frames)
            assertEquals(VoiceTotals(255, 255, 30, 30, 0), budget.snapshot())
        }

    @Test
    fun rejectedKeyFallsBackWithoutSpending() =
        runTest {
            val voice = CloudVoice(budget) { _, _, _, _, _ -> throw VoiceApiException("密钥无效", true) }
            val result = voice.play("试音", options, { "fixture" }, player)
            assertTrue(result.useSystem && player.closed)
            assertTrue(result.status.contains("密钥无效"))
            assertEquals(0L, budget.snapshot().monthMicros)
        }

    @Test
    fun lostConnectionBeforePlaybackKeepsEstimateAndFallsBack() =
        runTest {
            var calls = 0
            val voice =
                CloudVoice(budget) { _, _, _, _, _ ->
                    calls++
                    error("private-data")
                }
            val result = voice.play("试音", options, { "fixture" }, player)
            assertTrue(result.useSystem && player.closed)
            assertFalse(result.status.contains("private-data"))
            assertEquals(1, calls)
            assertTrue(budget.snapshot().uncertainMicros > 0)
        }

    @Test
    fun doesNotRepeatPartialSpeech() =
        runTest {
            val voice =
                CloudVoice(budget) { _, _, _, _, onAudio ->
                    onAudio(byteArrayOf(1, 2))
                    player.playing.await()
                    throw VoiceApiException("网络中断")
                }
            val result = voice.play("试音", options, { "fixture" }, player)
            assertFalse(result.useSystem)
            assertTrue(player.closed && player.started)
            assertTrue(budget.snapshot().uncertainMicros > 0)
        }

    @Test
    fun stalledFirstFrameReturnsToSystemAndCancelsRequest() =
        runTest {
            var stopped = false
            val voice =
                CloudVoice(budget) { _, _, _, _, _ ->
                    try {
                        awaitCancellation()
                    } finally {
                        stopped = true
                    }
                }
            val result = voice.play("试音", options, { "fixture" }, player)
            assertTrue(result.useSystem && result.status.contains("超时"))
            assertTrue(stopped && player.closed && !player.started)
            assertTrue(budget.snapshot().uncertainMicros > 0)
        }

    @Test
    fun stopBeforeRequestDoesNotConsumeBudget() =
        runTest {
            lateinit var consumer: Job
            var sent = false
            val ledger = VoiceBudget(Memory { consumer.cancel() }) { LocalDate.of(2026, 12, 27) }
            val voice =
                CloudVoice(ledger) { _, _, _, _, _ ->
                    sent = true
                    VoiceUsage(1, 1)
                }
            val job =
                launch {
                    consumer = checkNotNull(currentCoroutineContext()[Job])
                    voice.play("试音", options, { "fixture" }, player)
                }
            job.join()
            assertTrue(job.isCancelled && player.closed)
            assertFalse(sent)
            assertEquals(0, ledger.snapshot().monthMicros)
        }

    @Test
    fun stopCancelsTheStreamAndDoesNotTriggerLocalFallback() =
        runTest {
            val voice =
                CloudVoice(budget) { _, _, _, _, onAudio ->
                    onAudio(byteArrayOf(1, 2))
                    awaitCancellation()
                }
            val job =
                launch {
                    voice.play("试音", options, { "fixture" }, player)
                    error("Stop should propagate cancellation")
                }
            player.playing.await()
            job.cancelAndJoin()
            assertTrue(job.isCancelled && player.closed)
            assertTrue(budget.snapshot().uncertainMicros > 0)
        }
}
