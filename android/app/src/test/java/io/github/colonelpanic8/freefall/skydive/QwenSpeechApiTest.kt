package io.github.colonelpanic8.freefall.skydive

import io.github.colonelpanic8.freefall.auth.str
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QwenSpeechApiTest {
    private val chunk = """data:{"output":{"type":"sentence-synthesis","audio":{"data":"AQIDBA=="},"finish_reason":"null"}}"""
    private val stop =
        """data:{"output":{"finish_reason":"stop","audio":{"data":"","url":"https://example.org/a.wav"}},""" +
            """"usage":{"input_tokens":11,"output_tokens":30,"total_tokens":41}}"""

    // Always return fixtures from the application interceptor, before any network or DNS access.
    private fun fixture(
        body: String,
        status: Int = 200,
        inspect: (Interceptor.Chain) -> Unit = {},
    ): QwenSpeechApi {
        val client =
            OkHttpClient
                .Builder()
                .addInterceptor { chain ->
                    inspect(chain)
                    Response
                        .Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(status)
                        .message("fixture")
                        .body(body.toResponseBody())
                        .build()
                }.build()
        return QwenSpeechApi(client)
    }

    @Test
    fun `posts Xu Xiaoqiao with instructions and counts only the final cumulative usage`() =
        runTest {
            val frames =
                """
                : keepalive
                event:result
                data: {"output":{"type":"sentence-begin","finish_reason":null}}

                $chunk
                data:{"output":{"type":"sentence-end"},"usage":{"input_tokens":6,"output_tokens":12}}

                data: {"output":{"type":"sentence-synthesis","audio":{"data":"BQY="}}}
                $stop
                """.trimIndent() + "\n"
            val words = "试试「徐小俏」\n\"你好！\""
            val audio = Buffer()
            var calls = 0
            val api =
                fixture(frames) { chain ->
                    calls++
                    val request = chain.request()
                    assertEquals("POST", request.method)
                    assertEquals("https", request.url.scheme)
                    assertEquals("llm-123.cn-beijing.maas.aliyuncs.com", request.url.host)
                    assertEquals("/api/v1/services/audio/tts/SpeechSynthesizer", request.url.encodedPath)
                    assertEquals("enable", request.header("X-DashScope-SSE"))
                    assertEquals("Bearer fixture-key", request.header("Authorization"))
                    val body = checkNotNull(request.body)
                    assertTrue(body.isOneShot())
                    val bytes = Buffer()
                    body.writeTo(bytes)
                    val json = Json.parseToJsonElement(bytes.readUtf8()).jsonObject
                    assertEquals("qwen-audio-3.1-tts-flash", json.str("model"))
                    val input = json.getValue("input").jsonObject
                    assertEquals("xuxiaoqiao_v3.1", input.str("voice"))
                    assertEquals("24000", input["sample_rate"].toString())
                    assertEquals("pcm", input.str("format"))
                    assertEquals("活泼", input.str("instruction"))
                    assertEquals(words, input.str("text"))
                    assertFalse(json.toString().contains("fixture-key"))
                }
            val usage = api.stream(" llm-123 ", "fixture-key", words, "活泼") { audio.write(it) }
            assertEquals(VoiceUsage(11, 30), usage)
            assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6), audio.readByteArray())
            assertEquals(1, calls)
        }

    @Test
    fun `blank workspace uses Beijing trial and never substitutes a different endpoint on rejection`() =
        runTest {
            var calls = 0
            val api =
                fixture("secret", 401) { chain ->
                    assertEquals("trial.cn-beijing.maas.aliyuncs.com", chain.request().url.host)
                    calls++
                }
            val error = rejected(api)
            assertTrue(error.unbilled)
            assertTrue(error.reason.contains("API Key"))
            assertEquals(1, calls)
        }

    @Test
    fun `rejects untrusted hosts and malformed credentials locally`() =
        runTest {
            val api = fixture("") { throw AssertionError("Unexpected POST") }
            for (workspace in listOf("a.b", "/path", "a@b", "a:443", "sk-secret", "st-secret", "x".repeat(64), "-a", "a-")) {
                assertTrue(rejected(api, workspace).unbilled)
            }
            assertTrue(rejected(api, key = "secret\r\nKey: abc").unbilled)
        }

    @Test
    fun `partial audio and uncertain failures never refund the budget or expose the upstream error`() =
        runTest {
            val quota = """data:{"code":"AllocationQuota.FreeTierOnly","message":"secret"}""" + "\n"
            val quotaOnly = rejected(fixture(quota.removePrefix("data:"), 403))
            assertTrue(quotaOnly.unbilled && quotaOnly.reason.contains("免费额度"))
            assertTrue(rejected(fixture(quota)).unbilled)
            assertFalse(rejected(fixture("$chunk\n$quota")).unbilled)
            assertFalse(rejected(fixture("secret", 503)).unbilled)
            assertFalse(rejected(fixture("secret", 307)).unbilled)
            assertFalse(rejected(fixture("$chunk\n")).unbilled)
            assertFalse(rejected(fixture("$stop\n")).unbilled)
            assertFalse(rejected(fixture("$chunk\n$stop\n".replace("AQIDBA==", "???"))).unbilled)
            assertFalse(rejected(fixture("$chunk\n$stop\n".replace("30", "-1"))).unbilled)
            assertFalse(rejected(fixture("data:secret\n")).unbilled)
        }

    @Test
    fun `caller cancellation cancels the call and suppresses remaining PCM`() =
        runTest {
            lateinit var call: okhttp3.Call
            val api = fixture("$chunk\n$chunk\n$stop\n") { call = it.call() }
            var count = 0
            val job =
                launch {
                    api.stream("", "fixture-key", "试音", "") {
                        count++
                        cancel()
                    }
                }
            job.join()
            assertTrue(job.isCancelled)
            assertTrue(call.isCanceled())
            assertEquals(1, count)
        }

    private suspend fun rejected(
        api: QwenSpeechApi,
        workspace: String = "",
        key: String = "secret",
    ): VoiceApiException {
        val error = runCatching { api.stream(workspace, key, "secret", "") {} }.exceptionOrNull() as VoiceApiException
        assertFalse(error.reason.contains("secret"))
        assertNull(error.cause)
        return error
    }
}
