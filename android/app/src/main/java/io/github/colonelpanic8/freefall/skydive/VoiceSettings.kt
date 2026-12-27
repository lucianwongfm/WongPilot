package io.github.colonelpanic8.freefall.skydive

import android.content.Context
import androidx.core.content.edit
import io.github.colonelpanic8.freefall.auth.SecretStore

internal enum class VoiceMood(
    val label: String,
) {
    AUTO("自动"),
    FRIENDLY("温柔"),
    CALM("沉稳"),
    LIVELY("轻快"),
}

internal enum class VoiceIntensity(
    val label: String,
) {
    SOFT("克制"),
    NATURAL("自然"),
    STRONG("鲜明"),
}

internal data class VoiceOptions(
    val enabled: Boolean = false,
    val workspace: String = "",
    val hasKey: Boolean = false,
    val mood: VoiceMood = VoiceMood.AUTO,
    val intensity: VoiceIntensity = VoiceIntensity.NATURAL,
    val limitFen: Long = 1000L,
) {
    fun resolve(text: String): VoiceMood =
        when {
            mood != VoiceMood.AUTO -> mood
            serious.containsMatchIn(text) -> VoiceMood.CALM
            positive.containsMatchIn(text) -> VoiceMood.LIVELY
            else -> VoiceMood.FRIENDLY
        }

    // The style instruction is always selected locally. Never interpolate the reply or any task input.
    fun instruction(text: String): String {
        val tone =
            when (resolve(text)) {
                VoiceMood.CALM -> "语气沉稳清晰，节奏平稳，重要信息稍作停顿。"
                VoiceMood.LIVELY -> "带着微笑轻快地说，像和朋友分享好消息。"
                else -> "语气温柔亲切，像在身边聊天，句尾放轻。"
            }
        val strength =
            when (intensity) {
                VoiceIntensity.SOFT -> "情绪克制，语调起伏小。"
                VoiceIntensity.NATURAL -> "自然表达情绪，按语意停顿。"
                VoiceIntensity.STRONG -> "情感饱满，重音和语调起伏鲜明。"
            }
        return tone + strength
    }

    private companion object {
        val serious =
            Regex(
                "失败|没有|无法|不能|未能|没能|未完成|出错|异常|抱歉|风险|警告|确认|核对|验证码|密码|支付|付款|转账|银行|金额|交易|股票|期货|买入|卖出|止损|亏损|error|failed|warning",
                RegexOption.IGNORE_CASE,
            )
        val positive = Regex("搞定|完成|好啦|找到了|找到啦|好消息|成功|太好了|已发|已打开|已帮|恭喜|done|success", RegexOption.IGNORE_CASE)
    }
}

internal class VoiceSettings(
    context: Context,
) {
    private val prefs = context.applicationContext.getSharedPreferences("wongpilot.voice", Context.MODE_PRIVATE)
    private val secrets = SecretStore(context)

    fun read(): VoiceOptions =
        VoiceOptions(
            enabled = prefs.getBoolean("enabled", false),
            workspace = prefs.getString("workspace", "").orEmpty(),
            hasKey = secrets.contains(KEY),
            mood = VoiceMood.entries.firstOrNull { it.name == prefs.getString("mood", null) } ?: VoiceMood.AUTO,
            intensity = VoiceIntensity.entries.firstOrNull { it.name == prefs.getString("intensity", null) } ?: VoiceIntensity.NATURAL,
            limitFen = prefs.getLong("limitFen", 1000L),
        )

    fun key(): String? = secrets.read(KEY)?.takeIf(::validVoiceKey)

    fun save(
        options: VoiceOptions,
        replacementKey: String,
    ): String? {
        val replacement = replacementKey.trim()
        if (options.limitFen !in 0L..999_999L) return "请检查每月预算。"
        if (!QwenSpeechApi.validWorkspace(options.workspace)) return "请填写北京业务空间 ID 或留空，不能填写密钥或网址。"
        if (replacement.isNotEmpty() && !validVoiceKey(replacement)) return "请检查百炼 API Key，需以 sk- 或 st- 开头，不能包含空格。"
        if (options.enabled && replacement.isEmpty() && key() == null) return "请先填写北京区 API Key。"
        if (replacement.isNotEmpty()) secrets.write(KEY, replacement)
        prefs.edit {
            putBoolean("enabled", options.enabled)
            putString("workspace", options.workspace.trim())
            putString("mood", options.mood.name)
            putString("intensity", options.intensity.name)
            putLong("limitFen", options.limitFen)
            remove("status")
        }
        return null
    }

    fun clearKey() {
        prefs.edit {
            putBoolean("enabled", false)
            remove("status")
        }
        secrets.clear(KEY)
    }

    fun lastStatus() = prefs.getString("status", "").orEmpty()

    fun recordStatus(message: String) {
        prefs.edit { putString("status", message) }
    }

    private companion object {
        const val KEY = "wongpilot.bailian.tts"
    }
}

internal fun validVoiceKey(key: String) =
    (key.startsWith("sk-") || key.startsWith("st-")) && key.length in 12..512 && key.all { it in '!'..'~' }
