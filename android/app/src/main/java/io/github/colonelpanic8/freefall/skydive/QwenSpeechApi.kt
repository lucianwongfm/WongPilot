package io.github.colonelpanic8.freefall.skydive

import io.github.colonelpanic8.freefall.auth.obj
import io.github.colonelpanic8.freefall.auth.str
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okio.BufferedSink
import okio.ByteString.Companion.decodeBase64
import java.io.EOFException
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit

/** Only local, display-safe messages. Never include server messages, request data or raw exception causes. */
internal class VoiceApiException(
    val reason: String,
    val unbilled: Boolean = false,
) : Exception(reason)

/** Beijing Model Studio HTTP SSE. A single reservation covers exactly one POST, including on network failure. */
internal class QwenSpeechApi(
    client: OkHttpClient = OkHttpClient(),
) {
    private val http =
        client
            .newBuilder()
            .retryOnConnectionFailure(false)
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(6, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(150, TimeUnit.SECONDS)
            .build()

    /** Delivers PCM16 mono in order, with backpressure, on the IO thread. Cancellation closes even a stalled read. */
    suspend fun stream(
        workspace: String,
        apiKey: String,
        text: String,
        instruction: String,
        onAudio: (ByteArray) -> Unit,
    ): VoiceUsage =
        withContext(Dispatchers.IO) {
            val call = http.newCall(request(workspace, apiKey, text, instruction))
            suspendCancellableCoroutine { continuation ->
                continuation.invokeOnCancellation { call.cancel() }
                val result =
                    runCatching {
                        ensureActive()
                        call.execute().use { response ->
                            readStream(response) { pcm ->
                                ensureActive()
                                onAudio(pcm)
                            }
                        }
                    }.recoverCatching { error ->
                        when (error) {
                            is VoiceApiException, is CancellationException -> throw error
                            is InterruptedIOException -> throw VoiceApiException("百炼语音请求超时")
                            is EOFException -> throw VoiceApiException("百炼语音数据不完整或超出限制")
                            is IOException -> throw VoiceApiException("百炼语音连接失败，请检查网络和北京业务空间 ID")
                            is Exception -> throw VoiceApiException("百炼语音数据异常或无法播放")
                            else -> throw error
                        }
                    }
                continuation.resumeWith(result)
            }
        }

    private fun request(
        workspace: String,
        apiKey: String,
        text: String,
        instruction: String,
    ): Request {
        if (!validWorkspace(workspace)) throw VoiceApiException("请填写北京业务空间 ID，或留空使用公共域名", true)
        if (apiKey.length !in 1..512 || apiKey.any { it !in '!'..'~' }) throw VoiceApiException("请检查百炼 API Key 格式", true)
        if (text.isBlank() || text.length > 8192 || instruction.length > 1024) throw VoiceApiException("语音内容或指令长度异常", true)
        val host = workspace.trim().ifEmpty { "trial" }
        val body =
            buildJsonObject {
                put("model", "qwen-audio-3.1-tts-flash")
                putJsonObject("input") {
                    put("voice", "xuxiaoqiao_v3.1")
                    put("text", text)
                    put("format", "pcm")
                    put("sample_rate", SAMPLE_RATE)
                    if (instruction.isNotBlank()) put("instruction", instruction)
                }
            }.toString().toByteArray()
        return Request
            .Builder()
            .url("https://$host.cn-beijing.maas.aliyuncs.com/api/v1/services/audio/tts/SpeechSynthesizer")
            .header("Authorization", "Bearer $apiKey")
            .header("X-DashScope-SSE", "enable")
            .header("Accept", "text/event-stream")
            .post(
                object : RequestBody() {
                    override fun contentType() = "application/json".toMediaType()

                    override fun contentLength() = body.size.toLong()

                    // Also prevent automatic 503/421 follow-ups in OkHttp.
                    override fun isOneShot() = true

                    override fun writeTo(sink: BufferedSink) {
                        sink.write(body)
                    }
                },
            ).build()
    }

    private fun readStream(
        response: Response,
        onAudio: (ByteArray) -> Unit,
    ): VoiceUsage {
        if (!response.isSuccessful) {
            val code =
                if (response.code == 403) {
                    runCatching {
                        Json.parseToJsonElement(response.peekBody(4096L).string()).jsonObject.str("code")
                    }.getOrNull()
                } else {
                    null
                }
            throw rejection(response.code, code.orEmpty())
        }
        val source = response.body.source()
        var audioBytes = 0
        var available = 10 * 1024 * 1024
        // Bailian sends a single JSON object per data line. Ignore heartbeat, event name, and id lines.
        while (!source.exhausted()) {
            val line = source.readUtf8LineStrict(1024 * 1024L)
            available -= line.length + 1
            if (available < 0) throw VoiceApiException("百炼语音数据超出限制")
            if (!line.startsWith("data:") && !line.startsWith("{")) continue
            val event = Json.parseToJsonElement(line.removePrefix("data:").trimStart()).jsonObject
            val code = event.str("code")
            if (!code.isNullOrBlank() && code != "200") throw rejection(200, code, audioBytes > 0)
            val output = event.obj("output") ?: throw VoiceApiException("百炼语音未返回有效数据")
            val data = output.obj("audio")?.str("data")
            if (!data.isNullOrEmpty()) {
                val pcm = data.decodeBase64() ?: throw VoiceApiException("百炼音频解码失败")
                audioBytes += pcm.size
                if (pcm.size == 0 || pcm.size % 2 != 0 || audioBytes > SAMPLE_RATE * 2 * 120) {
                    throw VoiceApiException("百炼音频格式或长度异常")
                }
                onAudio(pcm.toByteArray())
            }
            // sentence-end usage is cumulative. Only settle the final stop event, and never fetch audio.url.
            if (output.str("finish_reason") == "stop") {
                if (audioBytes == 0) throw VoiceApiException("百炼未返回可播放的语音")
                val usage = event.obj("usage") ?: throw VoiceApiException("百炼未返回最终用量")
                return VoiceUsage(tokens(usage, "input_tokens"), tokens(usage, "output_tokens"))
            }
        }
        throw VoiceApiException("百炼语音流提前中断")
    }

    private fun tokens(
        usage: JsonObject,
        key: String,
    ): Long =
        (usage[key] as? JsonPrimitive)?.longOrNull?.takeIf { it in 0..10_000_000L }
            ?: throw VoiceApiException("百炼返回的用量异常")

    private fun rejection(
        status: Int,
        code: String = "",
        partial: Boolean = false,
    ): VoiceApiException =
        when {
            status == 401 || code == "InvalidApiKey" -> {
                VoiceApiException("请检查百炼北京地域的 API Key", !partial)
            }

            status == 429 || code.startsWith("Throttling") -> {
                VoiceApiException("百炼语音调用过于频繁，请稍后再试", !partial)
            }

            code == "AllocationQuota.FreeTierOnly" -> {
                VoiceApiException("百炼免费额度已用完或到期", !partial)
            }

            code.startsWith("AllocationQuota") || code == "Arrearage" -> {
                VoiceApiException("请检查百炼免费额度和账户余额", !partial)
            }

            status == 403 || code == "AccessDenied" -> {
                VoiceApiException("百炼拒绝访问，请检查模型权限、业务空间和额度", !partial)
            }

            status == 404 -> {
                VoiceApiException("请检查北京业务空间 ID 和语音模型可用性", true)
            }

            status in 300..399 -> {
                VoiceApiException("已阻止百炼语音请求重定向")
            }

            status == 400 || code == "InvalidParameter" -> {
                VoiceApiException("请检查百炼语音内容、指令和音色配置")
            }

            else -> {
                VoiceApiException("百炼语音服务暂时不可用")
            }
        }

    companion object {
        const val SAMPLE_RATE = 24_000
        private val workspaceLabel = Regex("[a-zA-Z0-9](?:[a-zA-Z0-9-]{0,61}[a-zA-Z0-9])?")

        fun validWorkspace(workspace: String): Boolean {
            val label = workspace.trim()
            return label.isEmpty() ||
                (
                    label.matches(
                        workspaceLabel,
                    ) && !label.startsWith("sk-", ignoreCase = true) && !label.startsWith("st-", ignoreCase = true)
                )
        }
    }
}
