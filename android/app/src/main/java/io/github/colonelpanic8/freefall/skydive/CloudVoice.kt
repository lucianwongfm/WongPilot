package io.github.colonelpanic8.freefall.skydive

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable

internal interface VoicePlayer : Closeable {
    val started: Boolean

    suspend fun write(pcm: ByteArray)

    suspend fun drain()
}

internal data class VoiceResult(
    val useSystem: Boolean,
    val status: String,
)

/** Called on IO. Never replay a partial reply, and never retry a potentially billable request. */
internal class CloudVoice(
    private val budget: VoiceBudget,
    private val fetch: suspend (String, String, String, String, (ByteArray) -> Unit) -> VoiceUsage,
) {
    suspend fun play(
        text: String,
        options: VoiceOptions,
        key: () -> String?,
        player: VoicePlayer,
    ): VoiceResult =
        player.use {
            if (!options.enabled) return VoiceResult(true, "")
            if (options.limitFen == 0L) return system("月预算设为 0")
            if (text.length > 400) return system("回复较长")
            try {
                val token = key() ?: return system("请重新填写百炼 API Key")
                val instruction = options.instruction(text)
                currentCoroutineContext().ensureActive()
                val hold = budget.reserve(text, instruction, options.limitFen) ?: return system("剩余预算不足或无法预留")
                // Reserve before launching any child so cancellation cannot skip accounting.
                var receipt: VoiceUsage? = VoiceUsage(0, 0)
                try {
                    coroutineScope {
                        // The API reader enforces a 120-second total PCM limit. Reading independently
                        // lets us settle as soon as the last event arrives, even on slow playback.
                        val audio = Channel<ByteArray>(Channel.UNLIMITED)
                        launch {
                            try {
                                currentCoroutineContext().ensureActive()
                                receipt = null
                                receipt = fetch(options.workspace, token, text, instruction) { audio.trySend(it).getOrThrow() }
                            } catch (error: Exception) {
                                if (error is VoiceApiException && error.unbilled) receipt = VoiceUsage(0, 0)
                                audio.close(error)
                                if (error is CancellationException) throw error
                            } finally {
                                budget.settle(hold, receipt)
                                audio.close()
                            }
                        }
                        val first =
                            withTimeoutOrNull(8_000L) { audio.receive() }
                                ?: throw VoiceApiException("等待百炼语音超时")
                        player.write(first)
                        for (pcm in audio) player.write(pcm)
                        player.drain()
                    }
                } finally {
                    if (!hold.settled) budget.settle(hold, receipt)
                }
                VoiceResult(false, "徐小俏 · ${options.resolve(text).label} · ${options.intensity.label} · 已播报")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                currentCoroutineContext().ensureActive()
                val reason = (error as? VoiceApiException)?.reason ?: "云端语音暂时无法播放"
                if (player.started) VoiceResult(false, "$reason，播报中断，未重读") else system(reason)
            }
        }

    private fun system(reason: String) = VoiceResult(true, "$reason，改用系统语音")
}
