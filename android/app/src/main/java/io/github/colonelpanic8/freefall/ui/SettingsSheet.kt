@file:OptIn(ExperimentalMaterial3Api::class)

package io.github.colonelpanic8.freefall.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.RequiresApi
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.SecureFlagPolicy
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.LifecycleResumeEffect
import io.github.colonelpanic8.freefall.R
import io.github.colonelpanic8.freefall.auth.ChatGptAccount
import io.github.colonelpanic8.freefall.control.ScreenControlStatus
import io.github.colonelpanic8.freefall.control.ScreenRouteStatus
import io.github.colonelpanic8.freefall.control.isWongPilotInputEnabled
import io.github.colonelpanic8.freefall.data.FreefallSettings
import io.github.colonelpanic8.freefall.data.OverlayRestMode
import io.github.colonelpanic8.freefall.data.SettingsSnapshot
import io.github.colonelpanic8.freefall.data.ThemeMode
import io.github.colonelpanic8.freefall.data.TtsMode
import io.github.colonelpanic8.freefall.tv.PairedTv
import io.github.colonelpanic8.freefall.tv.TvSetupState

internal fun Context.openOverlayPermissionSettings() {
    try {
        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "package:$packageName".toUri()))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "请在 Android 设置中允许 ${getString(R.string.app_name)} 显示在其他应用上层。", Toast.LENGTH_LONG).show()
    }
}

internal fun Context.openAssistantSettings() {
    try {
        startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
    } catch (_: ActivityNotFoundException) {
        try {
            startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "请在 Android 中打开“设置 → 应用 → 默认应用 → 数字助理应用”。", Toast.LENGTH_LONG).show()
        }
    }
}

internal fun Context.openNotificationListenerSettings() {
    try {
        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "请在 Android 中打开“设置 → 通知 → 通知读取、回复和控制”。", Toast.LENGTH_LONG).show()
    }
}

internal fun Context.openBatteryOptimizationSettings() {
    try {
        startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
    } catch (_: ActivityNotFoundException) {
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:$packageName".toUri()))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "请在 Android 设置中将 ${getString(R.string.app_name)} 的电池用量设为“不受限制”。", Toast.LENGTH_LONG).show()
        }
    }
}

private enum class SettingsPage {
    MAIN,
    VOICE_ASSISTANT,
    VOICE_OUTPUT,
}

@Composable
internal fun SettingsSheet(
    settings: SettingsSnapshot,
    account: ChatGptAccount?,
    screenControl: ScreenControlStatus,
    canDrawOverlay: Boolean,
    canReadNotifications: Boolean,
    ignoringBatteryOptimizations: Boolean,
    shizukuSupported: Boolean,
    virtualDisplaySupported: Boolean,
    onDismiss: () -> Unit,
    onEffortChange: (String) -> Unit,
    onCustomInstructionsChange: (String) -> Unit,
    sessionActive: Boolean,
    onIndependentControlChange: (Boolean) -> Unit,
    onPreferredRouteChange: (String) -> Unit,
    onVirtualDisplayChange: (Boolean) -> Unit,
    onAssistantHandsFreeChange: (Boolean) -> Unit,
    onAllowLockedChange: (Boolean) -> Unit,
    onNotificationSummaryChange: (Boolean) -> Unit,
    onRequestMicrophone: () -> Unit,
    microphoneGranted: Boolean,
    defaultAssistant: Boolean,
    onTtsModeChange: (TtsMode) -> Unit,
    onAssistantRetriggerInterruptChange: (Boolean) -> Unit,
    onRequestShizuku: () -> Unit,
    onOpenShizuku: () -> Unit,
    onRestartShizuku: () -> Unit,
    onRefreshRoutes: () -> Unit,
    onSavePortal: (Int, String) -> Unit,
    onFloatingPillChange: (Boolean) -> Unit,
    onRestModeChange: (OverlayRestMode) -> Unit,
    onTapFeedbackChange: (Boolean) -> Unit,
    onShowInkChange: (Boolean) -> Unit,
    onClearOnStopChange: (Boolean) -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    onSignOut: () -> Unit,
    tvs: List<PairedTv>,
    tvSetup: TvSetupState,
    tvActions: TvActions,
) {
    val context = LocalContext.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var page by remember { mutableStateOf(SettingsPage.MAIN) }
    var portalPortText by remember(settings.portalPort) { mutableStateOf(settings.portalPort.toString()) }
    var portalTokenText by remember { mutableStateOf("") }
    var showPortalEditor by remember { mutableStateOf(false) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        properties =
            ModalBottomSheetProperties(
                securePolicy = if (page == SettingsPage.VOICE_OUTPUT) SecureFlagPolicy.SecureOn else SecureFlagPolicy.Inherit,
            ),
        containerColor = MaterialTheme.colorScheme.surface,
        tonalElevation = 0.dp,
    ) {
        if (page == SettingsPage.VOICE_OUTPUT) {
            VoiceSettingsPage(
                ttsMode = settings.ttsMode,
                onTtsModeChange = onTtsModeChange,
                onBack = { page = SettingsPage.MAIN },
                onDone = onDismiss,
            )
            return@ModalBottomSheet
        }
        if (page == SettingsPage.VOICE_ASSISTANT) {
            VoiceAssistantSettingsPage(
                settings = settings,
                signedIn = account != null,
                screenControl = screenControl,
                defaultAssistant = defaultAssistant,
                microphoneGranted = microphoneGranted,
                onRequestShizuku = onRequestShizuku,
                onRequestMicrophone = onRequestMicrophone,
                onAllowLockedChange = onAllowLockedChange,
                onNotificationSummaryChange = onNotificationSummaryChange,
                canReadNotifications = canReadNotifications,
                ignoringBatteryOptimizations = ignoringBatteryOptimizations,
                virtualDisplaySupported = virtualDisplaySupported,
                onBack = { page = SettingsPage.MAIN },
                onDone = onDismiss,
                onAssistantHandsFreeChange = onAssistantHandsFreeChange,
                onTtsModeChange = onTtsModeChange,
                onAssistantRetriggerInterruptChange = onAssistantRetriggerInterruptChange,
            )
            return@ModalBottomSheet
        }

        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("设置", style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = onDismiss) { Text("完成") }
            }

            // 1. Reasoning effort
            SectionLabel("推理强度", trailing = "下次会话生效")
            SegmentedRow(
                options = FreefallSettings.EFFORTS.map { it to effortName(it) },
                selected = settings.effort,
                onSelect = onEffortChange,
            )

            // 1b. Custom instructions
            SectionLabel("自定义指令", trailing = "下次会话生效")
            CustomInstructionsField(saved = settings.customInstructions, onChange = onCustomInstructionsChange)

            BorderedCard(modifier = Modifier.clickable { page = SettingsPage.VOICE_OUTPUT }) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Text("语音与费用", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "徐小俏 · 情绪与强度 · 试听 · 每月预算",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text("配置 ›", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
            }

            // 2. Screen control
            SectionLabel("屏幕控制", trailing = if (sessionActive) "结束会话后可切换模式" else null)
            if (Build.VERSION.SDK_INT >= 33) {
                SegmentedRow(
                    options = listOf("independent" to "无障碍独立模式", "enhanced" to "增强模式"),
                    selected = if (settings.independentControl) "independent" else "enhanced",
                    enabled = !sessionActive,
                    onSelect = { value ->
                        val independent = value == "independent"
                        if (independent != settings.independentControl) onIndependentControlChange(independent)
                    },
                )
            }
            if (settings.independentControl && Build.VERSION.SDK_INT >= 33) {
                IndependentSetupCard(screenControl, assistedInputEnabled(), onRefreshRoutes)
            } else {
                if (Build.VERSION.SDK_INT >= 33) {
                    Text(
                        "增强模式可使用虚拟屏幕。只操作手机主屏时，可以切换到无障碍独立模式，重启后无需无线调试。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                SegmentedRow(
                    options = listOf("shizuku" to "优先用 Shizuku", "portal" to "优先用 Portal"),
                    selected = settings.backends.firstOrNull() ?: "shizuku",
                    onSelect = onPreferredRouteChange,
                )
                if (Build.VERSION.SDK_INT >= 33) AssistedInputCard()
            }

            if (!settings.independentControl && virtualDisplaySupported) {
                BorderedCard {
                    SettingSwitchRow(
                        title = "虚拟屏幕（实验性）",
                        subtitle =
                            "通过 Shizuku 在虚拟屏幕上运行已登录的应用。锁屏使用权限可在“语音助手”中设置。",
                        checked = settings.virtualDisplay,
                        onCheckedChange = onVirtualDisplayChange,
                    )
                }
            }

            // 2b. Voice Assistant (dedicated sub-page)
            SectionLabel("语音助手")
            val assistantSummary =
                buildList {
                    if (settings.independentControl) {
                        add("解锁后操作主屏")
                        if (!settings.liveMic) add("请在首页打开实时麦克风")
                    } else if (virtualDisplaySupported) {
                        when {
                            settings.assistantHandsFree -> add("免提虚拟屏幕")
                            settings.virtualDisplay -> add("虚拟屏幕")
                            else -> add("手机主屏")
                        }
                    }
                    if (!settings.independentControl) {
                        if (settings.allowLockedAssistant) add("允许锁屏使用")
                        if (canReadNotifications && settings.shareNotificationSummary) add("已开启通知摘要")
                    }
                    if (isEmpty()) add("唤醒手势和语音设置")
                }.joinToString(" · ")
            BorderedCard(
                modifier = Modifier.clickable { page = SettingsPage.VOICE_ASSISTANT },
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text("语音助手", style = MaterialTheme.typography.titleMedium)
                        Text(
                            assistantSummary,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = "配置 ›",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            if (!settings.independentControl) {
                BorderedCard {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        screenControl.routes.forEachIndexed { index, route ->
                            if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            RouteStatusRow(route)
                        }
                        FlowRow(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (shizukuSupported) {
                                OutlinedButton(
                                    onClick = onRequestShizuku,
                                    modifier = Modifier.heightIn(min = 40.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                ) {
                                    Text("请求 Shizuku 授权", style = MaterialTheme.typography.labelLarge)
                                }
                                OutlinedButton(
                                    onClick = onOpenShizuku,
                                    modifier = Modifier.heightIn(min = 40.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                ) {
                                    Text("打开 Shizuku", style = MaterialTheme.typography.labelLarge)
                                }
                                OutlinedButton(
                                    onClick = onRestartShizuku,
                                    modifier = Modifier.heightIn(min = 40.dp),
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                ) {
                                    Text("重启辅助服务", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                            OutlinedButton(
                                onClick = { showPortalEditor = !showPortalEditor },
                                modifier = Modifier.heightIn(min = 40.dp),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            ) {
                                Text("Portal", style = MaterialTheme.typography.labelLarge)
                            }
                        }

                        if (showPortalEditor) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            Text(
                                "本地 Portal 服务器（127.0.0.1）",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                OutlinedTextField(
                                    value = portalPortText,
                                    onValueChange = { portalPortText = it.filter(Char::isDigit).take(5) },
                                    label = { Text("端口") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    modifier = Modifier.weight(0.35f),
                                )
                                OutlinedTextField(
                                    value = portalTokenText,
                                    onValueChange = { portalTokenText = it },
                                    label = { Text(if (settings.hasPortalToken) "替换令牌" else "访问令牌") },
                                    singleLine = true,
                                    visualTransformation = PasswordVisualTransformation(),
                                    modifier = Modifier.weight(0.65f),
                                )
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.End,
                            ) {
                                TextButton(onClick = onRefreshRoutes) { Text("测试连接") }
                                Button(
                                    onClick = {
                                        val port = portalPortText.toIntOrNull()?.coerceIn(1, 65535) ?: settings.portalPort
                                        onSavePortal(port, portalTokenText)
                                        portalTokenText = ""
                                        showPortalEditor = false
                                        onRefreshRoutes()
                                    },
                                    modifier = Modifier.heightIn(min = 40.dp),
                                ) {
                                    Text("保存 Portal 设置")
                                }
                            }
                        }
                    }
                }
            }

            TvSettings(settings, tvs, tvSetup, tvActions)

            // 3. Overlay
            SectionLabel("Skydive 悬浮窗")
            BorderedCard {
                Column {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("显示在其他应用上层", style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (canDrawOverlay) "已授权，可显示标注和悬浮控制条" else "显示标注和悬浮控制条需要此权限",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!canDrawOverlay && Build.VERSION.SDK_INT >= 26) {
                            TextButton(onClick = { context.openOverlayPermissionSettings() }) { Text("授权") }
                        } else {
                            LeadGlyph(LeadGlyphKind.FILLED, MaterialTheme.colorScheme.primary)
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    SettingSwitchRow(
                        title = "悬浮控制条",
                        subtitle = "在应用上方显示可拖动的小型控制条",
                        checked = settings.floatingPill,
                        onCheckedChange = onFloatingPillChange,
                    )
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("闲置时显示为", style = MaterialTheme.typography.titleMedium)
                            Text(
                                "控制条闲置 4 秒后的样式",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Box(Modifier.fillMaxWidth(0.45f)) {
                            SegmentedRow(
                                options = listOf("BEAD" to "圆点", "PILL" to "长条"),
                                selected = settings.restMode.name,
                                onSelect = { onRestModeChange(OverlayRestMode.valueOf(it)) },
                            )
                        }
                    }
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    SettingSwitchRow(
                        title = "显示点击波纹和滑动轨迹",
                        subtitle = "用动画显示 Skydive 的操作位置",
                        checked = settings.tapFeedback,
                        onCheckedChange = onTapFeedbackChange,
                    )
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    SettingSwitchRow(
                        title = "显示屏幕标注",
                        subtitle = "关闭后隐藏笔迹和提示框，保留标注内容",
                        checked = settings.showInk,
                        onCheckedChange = onShowInkChange,
                    )
                    HorizontalDivider(Modifier.padding(vertical = 8.dp), color = MaterialTheme.colorScheme.outlineVariant)
                    SettingSwitchRow(
                        title = "结束时清除标注",
                        subtitle = "会话结束时移除屏幕上的笔迹",
                        checked = settings.clearOnStop,
                        onCheckedChange = onClearOnStopChange,
                    )
                }
            }

            // 4. Appearance
            SectionLabel("外观")
            SegmentedRow(
                options = listOf("SYSTEM" to "跟随系统", "LIGHT" to "浅色", "DARK" to "深色"),
                selected = settings.themeMode.name,
                onSelect = { onThemeModeChange(ThemeMode.valueOf(it)) },
            )

            // 5. Account
            if (account != null) {
                SectionLabel("账号")
                BorderedCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                account.description.replaceFirst("ChatGPT account", "ChatGPT 账号"),
                                style = MaterialTheme.typography.titleMedium,
                            )
                            Text(
                                "ChatGPT 订阅 · Skydive WebRTC",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        OutlinedButton(
                            onClick = onSignOut,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        ) {
                            Text("退出登录")
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun CustomInstructionsField(
    saved: String,
    onChange: (String) -> Unit,
) {
    // The stored value is trimmed, so binding the field to it would eat spaces and newlines while typing.
    var draft by remember { mutableStateOf(saved) }
    val colors = MaterialTheme.colorScheme
    OutlinedTextField(
        value = draft,
        onValueChange = {
            draft = it
            onChange(it)
        },
        modifier = Modifier.fillMaxWidth(),
        label = { Text("给 Skydive 的指令") },
        placeholder = { Text("请用中文回复。发送消息前先问我。", color = colors.onSurfaceVariant) },
        supportingText = {
            Text("每次会话都会将这些指令发送给 Skydive，包括语音助手会话。请勿填写密码。")
        },
        minLines = 3,
        maxLines = 8,
        shape = MaterialTheme.shapes.medium,
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
        colors =
            OutlinedTextFieldDefaults.colors(
                focusedContainerColor = colors.surfaceContainerLowest,
                unfocusedContainerColor = colors.surfaceContainerLowest,
                focusedBorderColor = colors.primary,
                unfocusedBorderColor = colors.outlineVariant,
            ),
    )
}

@RequiresApi(33)
@Composable
internal fun assistedInputEnabled(): Boolean {
    val context = LocalContext.current
    var enabled by remember(context) { mutableStateOf(isWongPilotInputEnabled(context)) }
    LifecycleResumeEffect(context) {
        val manager = context.getSystemService(AccessibilityManager::class.java)
        val listener =
            AccessibilityManager.AccessibilityServicesStateChangeListener {
                enabled = isWongPilotInputEnabled(context)
            }
        manager?.addAccessibilityServicesStateChangeListener(context.mainExecutor, listener)
        enabled = isWongPilotInputEnabled(context)
        onPauseOrDispose { manager?.removeAccessibilityServicesStateChangeListener(listener) }
    }
    return enabled
}

@Composable
internal fun IndependentSetupCard(
    screenControl: ScreenControlStatus,
    inputEnabled: Boolean,
    onRefresh: () -> Unit,
) {
    val context = LocalContext.current
    val control = screenControl.routes.firstOrNull { it.id == "independent" }
    val connected = control?.health == ScreenRouteStatus.Health.READY
    BorderedCard {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("解锁后操作手机主屏", style = MaterialTheme.typography.titleMedium)
            Text(
                "无需 Shizuku 或无线调试。重启后请先解锁，等服务连接后再唤醒助手。会话期间，主屏画面会发给 Skydive，请避开敏感页面。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            ServiceStatus(
                name = stringResource(R.string.independent_control_name),
                state = if (connected) "已连接" else "未连接",
                active = connected,
                detail = "查看屏幕、确认当前窗口并执行点击和滑动。",
            )
            if (!connected) {
                Text(
                    control?.detail ?: "正在检查独立控制服务…",
                    style = MaterialTheme.typography.bodyMedium,
                    color = LocalFreefallColors.current.amber,
                )
            }
            ServiceStatus(
                name = stringResource(R.string.auxiliary_input_name),
                state = if (inputEnabled) "已开启" else "未开启",
                active = inputEnabled,
                detail = "需要打字时请开启，允许读取和编辑当前输入框。保留原来的键盘。",
            )
            if (!connected || !inputEnabled) {
                Text(
                    "在系统无障碍设置的「已安装的应用程序」中分别开启。只开快捷方式无效。",
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { context.openAssistedInputSettings() }) { Text("无障碍设置") }
                TextButton(onClick = onRefresh) { Text("重新检查") }
            }
        }
    }
}

@Composable
private fun ServiceStatus(
    name: String,
    state: String,
    active: Boolean,
    detail: String,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(name, modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Text(
                state,
                style = MaterialTheme.typography.labelLarge,
                color = if (active) MaterialTheme.colorScheme.primary else LocalFreefallColors.current.amber,
            )
        }
        Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@RequiresApi(33)
@Composable
private fun AssistedInputCard() {
    val context = LocalContext.current
    val enabled = assistedInputEnabled()
    BorderedCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.auxiliary_input_name), style = MaterialTheme.typography.titleMedium)
            Text(
                "使用 Shizuku 操作主屏时，可一次输入中文和数字。开启后，服务可读取和编辑当前输入框。无需更换键盘，关闭后恢复原输入方式。",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    if (enabled) "已开启" else "未开启（可选）",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { context.openAssistedInputSettings() }) { Text("无障碍设置") }
            }
        }
    }
}

private fun Context.openAssistedInputSettings() {
    try {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    } catch (_: ActivityNotFoundException) {
        Toast.makeText(this, "请在系统无障碍设置中查找 ${getString(R.string.app_name)} 的服务。", Toast.LENGTH_LONG).show()
    } catch (_: SecurityException) {
        Toast.makeText(this, "系统限制了无障碍设置，请联系设备管理员。", Toast.LENGTH_LONG).show()
    }
}

@RequiresApi(37)
@Composable
private fun HeadsetPermissionRow() {
    val context = LocalContext.current
    val permission = Manifest.permission.BLUETOOTH_CONNECT

    fun allowed() = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(allowed()) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { granted = allowed() }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text("蓝牙耳机", style = MaterialTheme.typography.titleMedium)
            Text(
                if (granted) {
                    "已授予“附近的设备”权限，可用耳机发出语音指令。"
                } else {
                    "可选。授予“附近的设备”权限后，即可使用唤醒 ${stringResource(R.string.app_name)} 的耳机麦克风。"
                },
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        if (!granted) TextButton(onClick = { request.launch(permission) }) { Text("授权") }
    }
}

@Composable
private fun VoiceAssistantSettingsPage(
    settings: SettingsSnapshot,
    signedIn: Boolean,
    screenControl: ScreenControlStatus,
    defaultAssistant: Boolean,
    microphoneGranted: Boolean,
    onRequestShizuku: () -> Unit,
    onRequestMicrophone: () -> Unit,
    onAllowLockedChange: (Boolean) -> Unit,
    onNotificationSummaryChange: (Boolean) -> Unit,
    canReadNotifications: Boolean,
    ignoringBatteryOptimizations: Boolean,
    virtualDisplaySupported: Boolean,
    onBack: () -> Unit,
    onDone: () -> Unit,
    onAssistantHandsFreeChange: (Boolean) -> Unit,
    onTtsModeChange: (TtsMode) -> Unit,
    onAssistantRetriggerInterruptChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val appName = stringResource(R.string.app_name)
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            TextButton(onClick = onBack) { Text("‹ 设置") }
            Text("语音助手", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = onDone) { Text("完成") }
        }

        SectionLabel("基础设置")
        BorderedCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    if (signedIn) "已登录 ChatGPT" else "请在应用首页登录 ChatGPT。",
                    style = MaterialTheme.typography.titleMedium,
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("麦克风", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (microphoneGranted) "已授权" else "语音指令需要麦克风权限",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                    if (!microphoneGranted) TextButton(onClick = onRequestMicrophone) { Text("授权") }
                }
                if (Build.VERSION.SDK_INT >= 37) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    HeadsetPermissionRow()
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                if (settings.independentControl) {
                    val route = screenControl.routes.firstOrNull { it.id == "independent" }
                    Text("无障碍独立模式", style = MaterialTheme.typography.titleMedium)
                    Text(
                        when {
                            route?.health != ScreenRouteStatus.Health.READY -> route?.detail ?: "正在检查独立控制服务…"
                            !settings.liveMic -> "请在首页打开实时麦克风，再使用助理手势唤醒。"
                            else -> "已连接。解锁后用助理手势唤醒，助手会操作当前主屏。"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (route?.health != ScreenRouteStatus.Health.READY) {
                        TextButton(onClick = { context.openAssistedInputSettings() }) { Text("无障碍设置") }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Shizuku", style = MaterialTheme.typography.titleMedium)
                            Text(
                                screenControl.shizukuAccess?.let(::settingsStatus) ?: "正在检查服务状态…",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                        if (virtualDisplaySupported && !screenControl.shizukuReady) {
                            TextButton(onClick = onRequestShizuku) { Text("设置") }
                        }
                    }
                    Text("虚拟屏幕", style = MaterialTheme.typography.titleMedium)
                    Text(
                        when {
                            !virtualDisplaySupported -> "需要 Android 13 或更高版本，并安装 Shizuku。"
                            !screenControl.shizukuReady -> "请启动 Shizuku 并允许 $appName 连接。"
                            else -> screenControl.virtualDisplayStatus?.let(::settingsStatus) ?: "开始会话时会检查连接状态。"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("默认数字助理", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (defaultAssistant) "已将 $appName 设为默认数字助理。" else "选择 $appName 后，可通过助理手势唤醒。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    TextButton(onClick = { context.openAssistantSettings() }) { Text("选择") }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                if (!settings.independentControl) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("通知使用权", style = MaterialTheme.typography.titleMedium)
                            Text(
                                if (canReadNotifications) {
                                    "已授权。打开虚拟屏幕上的通知列表时，Skydive 会看到列表内容。"
                                } else {
                                    "允许 $appName 在虚拟屏幕上读取、打开和清除通知。"
                                },
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        if (!canReadNotifications) {
                            TextButton(onClick = { context.openNotificationListenerSettings() }) { Text("授权") }
                        } else {
                            LeadGlyph(LeadGlyphKind.FILLED, MaterialTheme.colorScheme.primary)
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("不限制电池用量", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (ignoringBatteryOptimizations) {
                                "已取消电池限制，可能有助于从休眠状态恢复连接。"
                            } else {
                                "取消电池限制可能有助于 $appName 从休眠状态恢复连接。"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!ignoringBatteryOptimizations) {
                        TextButton(onClick = { context.openBatteryOptimizationSettings() }) { Text("授权") }
                    } else {
                        LeadGlyph(LeadGlyphKind.FILLED, MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        // 2. Session & speech
        SectionLabel("唤醒与语音播报")
        BorderedCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (!settings.independentControl && virtualDisplaySupported) {
                    SettingSwitchRow(
                        title = "免提虚拟屏幕",
                        subtitle =
                            "唤醒时自动打开麦克风和语音播报，即使普通会话中已关闭这两项。" +
                                "Skydive 会看到虚拟屏幕上的应用列表。要在主屏操作，请同时关闭此项和“虚拟屏幕（实验性）”，打开实时麦克风，再使用系统助理手势唤醒。",
                        checked = settings.assistantHandsFree,
                        onCheckedChange = onAssistantHandsFreeChange,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingSwitchRow(
                        title = "允许锁屏时使用",
                        subtitle =
                            "任何人唤醒 $appName 后，即可在不解锁的情况下使用你已登录的应用并听到回复。" +
                                "Android 可能会点亮锁屏。此设置适用于所有虚拟屏幕会话。",
                        checked = settings.allowLockedAssistant,
                        onCheckedChange = onAllowLockedChange,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SettingSwitchRow(
                        title = "共享通知摘要",
                        subtitle =
                            "授予通知使用权后，每次开始虚拟屏幕会话时，都会将最近最多 10 条通知发送给 Skydive，" +
                                "即使你从未打开通知列表。",
                        checked = settings.shareNotificationSummary,
                        onCheckedChange = onNotificationSummaryChange,
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("普通会话的语音播报", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (settings.independentControl) {
                            "独立模式仅在解锁后使用。想听到主屏回复，请选「始终」。"
                        } else {
                            "免提虚拟屏幕模式始终会朗读回复。"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                SegmentedRow(
                    options = listOf("OFF" to "关闭", "LOCKED" to "仅锁屏时", "ALWAYS" to "始终"),
                    selected = settings.ttsMode.name,
                    onSelect = { onTtsModeChange(TtsMode.valueOf(it)) },
                )
            }
        }

        // 3. Interrupting
        SectionLabel("中断会话")
        BorderedCard {
            SettingSwitchRow(
                title = "再次使用唤醒手势时中断会话",
                subtitle =
                    "使用唤醒手势可停止播报和排队中的操作，并在同一屏幕上开启新对话。" +
                        "等助手开始聆听后再说话。",
                checked = settings.assistantRetriggerInterrupt,
                onCheckedChange = onAssistantRetriggerInterruptChange,
            )
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
internal fun SectionLabel(
    title: String,
    trailing: String? = null,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (trailing != null) {
            Text(
                text = trailing,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun BorderedCard(
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        tonalElevation = 0.dp,
        shadowElevation = 0.dp,
    ) {
        Box(Modifier.padding(14.dp)) { content() }
    }
}

@Composable
internal fun SettingSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
                .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            Text(subtitle, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun RouteStatusRow(route: ScreenRouteStatus) {
    val extra = LocalFreefallColors.current
    val (glyph, color) =
        when (route.health) {
            ScreenRouteStatus.Health.READY -> LeadGlyphKind.FILLED to MaterialTheme.colorScheme.primary
            ScreenRouteStatus.Health.SETUP_NEEDED -> LeadGlyphKind.RING to extra.amber
            ScreenRouteStatus.Health.ERROR -> LeadGlyphKind.FILLED to MaterialTheme.colorScheme.error
        }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        LeadGlyph(glyph, color)
        Column(Modifier.weight(1f)) {
            Text(route.label, style = MaterialTheme.typography.titleMedium)
            Text(
                settingsStatus(route.detail),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
internal fun SegmentedRow(
    options: List<Pair<String, String>>,
    selected: String,
    onSelect: (String) -> Unit,
    enabled: Boolean = true,
) {
    val colors = MaterialTheme.colorScheme
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(colors.surfaceContainerLowest)
                .border(1.dp, colors.outlineVariant, RoundedCornerShape(12.dp))
                .padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        options.forEach { (value, label) ->
            val isSelected = value == selected
            Box(
                modifier =
                    Modifier
                        .weight(1f)
                        .heightIn(min = 36.dp)
                        .clip(RoundedCornerShape(9.dp))
                        .background(if (isSelected) colors.primaryContainer else colors.surfaceContainerLowest)
                        .selectable(selected = isSelected, enabled = enabled, role = Role.RadioButton) { onSelect(value) }
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isSelected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}
