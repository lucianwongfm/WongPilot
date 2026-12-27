package io.github.colonelpanic8.freefall.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.TextObfuscationMode
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedSecureTextField
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.colonelpanic8.freefall.data.TtsMode
import io.github.colonelpanic8.freefall.skydive.FreefallTts
import io.github.colonelpanic8.freefall.skydive.VoiceBudget
import io.github.colonelpanic8.freefall.skydive.VoiceIntensity
import io.github.colonelpanic8.freefall.skydive.VoiceMood
import io.github.colonelpanic8.freefall.skydive.VoiceOptions
import io.github.colonelpanic8.freefall.skydive.VoiceSettings
import io.github.colonelpanic8.freefall.skydive.VoiceTotals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.math.RoundingMode

private val yuanPattern = Regex("[0-9]{0,4}(?:[.][0-9]{0,2})?")

private fun yuan(fen: Long): String = BigDecimal.valueOf(fen, 2).stripTrailingZeros().toPlainString()

private fun cost(micros: Long): String =
    when {
        micros == 0L -> "¥0.00"
        micros < 100L -> "< ¥0.0001"
        else -> "¥" + BigDecimal.valueOf(micros, 6).setScale(4, RoundingMode.HALF_UP).toPlainString()
    }

@Composable
internal fun VoiceSettingsPage(
    ttsMode: TtsMode,
    onTtsModeChange: (TtsMode) -> Unit,
    onBack: () -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current.applicationContext
    val settings = remember(context) { VoiceSettings(context) }
    val budget = remember(context) { VoiceBudget(context) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    val browser = LocalUriHandler.current
    var speaking by remember { mutableStateOf(false) }
    val player = remember(context) { FreefallTts(context) { speaking = it } }
    DisposableEffect(player) {
        onDispose { player.close() }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { player.stop() }

    var saved by remember { mutableStateOf<VoiceOptions?>(null) }
    var draft by remember { mutableStateOf(VoiceOptions()) }
    var limit by remember { mutableStateOf("") }
    // Never render a saved credential or persist the replacement in activity saved state.
    val key = remember { TextFieldState() }
    var mode by remember(ttsMode) { mutableStateOf(ttsMode) }
    var busy by remember { mutableStateOf(false) }
    var askClear by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var status by remember { mutableStateOf("") }
    var totals by remember { mutableStateOf<VoiceTotals?>(null) }

    fun openConsole(page: String) {
        player.stop()
        try {
            browser.openUri("https://bailian.console.aliyun.com/cn-beijing/$page")
        } catch (_: Exception) {
            error = "无法打开浏览器，请在电脑上登录百炼北京区控制台。"
        }
    }

    fun load(options: VoiceOptions) {
        saved = options
        draft = options
        limit = yuan(options.limitFen)
        key.clearText()
    }

    LaunchedEffect(settings) {
        withContext(Dispatchers.IO) { runCatching { settings.read() } }
            .onSuccess(::load)
            .onFailure { error = "无法读取语音设置，请返回后重试。" }
    }
    LaunchedEffect(lifecycle, settings) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val snapshot =
                    withContext(Dispatchers.IO) {
                        runCatching { settings.lastStatus() to budget.snapshot() }.getOrNull()
                    }
                status = snapshot?.first ?: "暂时无法读取用量"
                totals = snapshot?.second
                delay(if (speaking) 600L else 2_000L)
            }
        }
    }

    val fen =
        limit
            .takeIf(yuanPattern::matches)
            ?.toBigDecimalOrNull()
            ?.movePointRight(2)
            ?.toLong()
    val dirty = saved != null && (draft != saved || mode != ttsMode || key.text.isNotEmpty() || saved?.limitFen != fen)

    fun persist(
        play: Boolean = false,
        clear: Boolean = false,
    ) {
        if (busy || saved == null) return
        if (!clear && fen == null) {
            error = "每月预算应为 0 至 9999.99 元，最多两位小数。"
            return
        }
        val options = draft.copy(limitFen = fen ?: 0L)
        val replacement = key.text.toString().trim()
        focus.clearFocus()
        player.stop()
        busy = true
        error = null
        scope.launch {
            try {
                val result =
                    withContext(Dispatchers.IO) {
                        runCatching {
                            val problem =
                                if (clear) {
                                    settings.clearKey()
                                    null
                                } else {
                                    settings.save(options, replacement)
                                }
                            problem to if (problem == null) settings.read() else null
                        }.getOrNull()
                    }
                val updated = result?.second
                if (updated == null) {
                    error = result?.first ?: "语音设置保存失败，请重试。"
                    return@launch
                }
                if (clear) {
                    mode = ttsMode
                } else if (mode != ttsMode) {
                    onTtsModeChange(mode)
                }
                load(updated)
                if (play && updated.enabled && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    player.preview()
                }
            } finally {
                busy = false
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(enabled = !busy, onClick = onBack) { Text("‹ 设置") }
            Text("语音与费用", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(enabled = !busy, onClick = onDone) { Text(if (dirty) "放弃更改" else "完成") }
        }
        if (saved == null) {
            Text(error ?: "正在读取设置…")
            return@Column
        }
        Column(
            modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BorderedCard {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingSwitchRow(
                        title = "徐小俏 · 云端语音",
                        subtitle = "千问 3.1 Flash · 北京区",
                        checked = draft.enabled,
                        onCheckedChange = {
                            if (!busy) {
                                player.stop()
                                if (!it) key.clearText()
                                draft = draft.copy(enabled = it)
                                error = null
                            }
                        },
                    )
                    Note("开启后，待朗读的回复会发送给阿里云，可能包含微信或邮件内容。试听也会消耗额度，超出后可能收费。")
                    if (!draft.enabled) Note("关闭并保存即可使用手机系统语音。")
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Text("普通会话的语音播报", style = MaterialTheme.typography.titleSmall)
                    SegmentedRow(
                        options = listOf("OFF" to "关闭", "LOCKED" to "仅锁屏时", "ALWAYS" to "始终"),
                        selected = mode.name,
                        onSelect = { if (!busy) mode = TtsMode.valueOf(it) },
                    )
                    Note("主屏唤醒后想听到回复，请选「始终」。锁屏、会话停止提示和超过 400 字的回复使用系统语音。")
                }
            }
            if (draft.enabled || draft.hasKey) {
                SectionLabel("百炼账户", trailing = if (draft.hasKey) "已保存密钥" else "待配置")
                BorderedCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedSecureTextField(
                            state = key,
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp),
                            label = { Text(if (draft.hasKey) "更换 API Key（留空保留）" else "北京区 API Key") },
                            textObfuscationMode = TextObfuscationMode.Hidden,
                        )
                        OutlinedTextField(
                            value = draft.workspace,
                            onValueChange = {
                                draft = draft.copy(workspace = it.trim())
                                error = null
                            },
                            enabled = !busy,
                            modifier = Modifier.fillMaxWidth(),
                            singleLine = true,
                            shape = RoundedCornerShape(12.dp),
                            label = { Text("北京业务空间 ID（选填）") },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Ascii, autoCorrectEnabled = false),
                        )
                        Note("留空使用百炼公共试用域名，仍计用量。正式使用建议填写专属 ID。")
                        Note("密钥在本机加密保存。请使用单独的受限密钥，勿分享给他人。")
                        TextButton(onClick = { openConsole("model/settings/api-key") }, enabled = !busy) {
                            Text("前往百炼获取 API Key ↗")
                        }
                        if (draft.hasKey) {
                            TextButton(enabled = !busy, onClick = { askClear = true }) {
                                Text("删除密钥并关闭云端语音", color = MaterialTheme.colorScheme.error)
                            }
                        }
                    }
                }
            }
            if (draft.enabled) {
                SectionLabel("说话风格")
                BorderedCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Note("自动模式下，遇到风险提示或失败消息会放缓语气，完成任务时更轻快。")
                        SegmentedRow(
                            options = VoiceMood.entries.map { it.name to it.label },
                            selected = draft.mood.name,
                            onSelect = { if (!busy) draft = draft.copy(mood = VoiceMood.valueOf(it)) },
                        )
                        Note("情绪强度")
                        SegmentedRow(
                            options = VoiceIntensity.entries.map { it.name to it.label },
                            selected = draft.intensity.name,
                            onSelect = { if (!busy) draft = draft.copy(intensity = VoiceIntensity.valueOf(it)) },
                        )
                    }
                }
            }

            SectionLabel("本机费用估算", trailing = "按原价 · 含试听")
            BorderedCard {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    totals?.let { VoiceMeter(it, fen) }
                    OutlinedTextField(
                        value = limit,
                        onValueChange = {
                            limit = it.replace(',', '.')
                            error = null
                        },
                        enabled = !busy,
                        isError = fen == null,
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        shape = RoundedCornerShape(12.dp),
                        label = { Text("每月预算（元）") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    )
                    if (fen == null) Note("请输入 0 至 9999.99，最多两位小数。")
                    Note("填 0 或剩余预算不足时使用系统语音。按每百万 Token 输入 1.5 元、输出 12 元估算，未扣免费额度。")
                    Note("仅在本机按预估费用提前检查，实际费用可能超出预算。以百炼账单为准，建议在控制台开启「免费额度用完即停」。")
                    Note("在百炼查找 qwen-audio-3.1-tts-flash，核对剩余额度和到期日。")
                    TextButton(onClick = { openConsole("costing-balance/free-quota") }, enabled = !busy) {
                        Text("查看百炼免费额度 ↗")
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (error != null) {
            Text(error.orEmpty(), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
        } else if (dirty) {
            Note("更改保存后生效")
        } else if (status.isNotBlank()) {
            Note("最近播报 · $status")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(
                modifier = Modifier.weight(1f),
                enabled = dirty && !busy,
                onClick = { persist() },
            ) { Text(if (busy) "保存中…" else "保存") }
            if (speaking) {
                Button(modifier = Modifier.weight(1f), onClick = { player.stop() }) { Text("停止试听") }
            } else if (draft.enabled) {
                Button(
                    modifier = Modifier.weight(1f),
                    enabled = !busy && (fen ?: 0) > 0,
                    onClick = { persist(play = true) },
                ) { Text(if (dirty) "保存并试听" else "试听徐小俏") }
            }
        }
    }
    if (askClear) {
        AlertDialog(
            title = { Text("删除本机密钥？") },
            text = { Text("将切回系统语音，放弃未保存的更改。已有费用记录会保留。") },
            onDismissRequest = { askClear = false },
            dismissButton = { TextButton(onClick = { askClear = false }) { Text("取消") } },
            confirmButton = {
                TextButton(onClick = {
                    askClear = false
                    persist(clear = true)
                }) { Text("删除", color = MaterialTheme.colorScheme.error) }
            },
        )
    }
}

@Composable
private fun Note(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun VoiceMeter(
    totals: VoiceTotals,
    limitFen: Long?,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Note("今日")
            Text(cost(totals.dayMicros), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Text("${totals.dayTokens} Token", style = MaterialTheme.typography.labelMedium)
        }
        Column(Modifier.weight(1f)) {
            Note("本月")
            Text(cost(totals.monthMicros), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            Text("${totals.monthTokens} Token", style = MaterialTheme.typography.labelMedium)
        }
    }
    if (limitFen != null && limitFen > 0L) {
        val ratio = (totals.monthMicros / (limitFen * 10_000f)).coerceIn(0f, 1f)
        LinearProgressIndicator(progress = { ratio }, modifier = Modifier.fillMaxWidth())
        if (ratio >= 1f) Note("本月预算已用完，后续回复改用系统语音。")
    }
    if (totals.uncertainMicros > 0) {
        Note("本月含未结算预留 ${cost(totals.uncertainMicros)}，Token 仅统计已确认用量。")
    }
}
