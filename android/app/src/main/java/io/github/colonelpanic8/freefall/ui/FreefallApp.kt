package io.github.colonelpanic8.freefall.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.net.toUri
import io.github.colonelpanic8.freefall.SessionUiState
import io.github.colonelpanic8.freefall.auth.ChatGptAccount
import io.github.colonelpanic8.freefall.auth.SignInState
import io.github.colonelpanic8.freefall.control.PortalCommand
import io.github.colonelpanic8.freefall.control.ScreenControlStatus
import io.github.colonelpanic8.freefall.control.ScreenPrimitives
import io.github.colonelpanic8.freefall.control.ScreenRouteStatus
import io.github.colonelpanic8.freefall.control.ShizukuControlHost
import io.github.colonelpanic8.freefall.data.OverlayRestMode
import io.github.colonelpanic8.freefall.data.SettingsSnapshot
import io.github.colonelpanic8.freefall.data.ThemeMode
import io.github.colonelpanic8.freefall.data.TtsMode
import io.github.colonelpanic8.freefall.skydive.SessionPhase
import io.github.colonelpanic8.freefall.skydive.VirtualPreviewFrame
import io.github.colonelpanic8.freefall.skydive.phoneLogLine
import io.github.colonelpanic8.freefall.tv.PairedTv
import io.github.colonelpanic8.freefall.tv.TvSetupState
import kotlin.math.hypot

@Composable
internal fun FreefallApp(
    session: SessionUiState,
    virtualPreview: VirtualPreviewFrame?,
    settings: SettingsSnapshot,
    account: ChatGptAccount?,
    signInState: SignInState,
    screenControl: ScreenControlStatus,
    canDrawOverlay: Boolean,
    canReadNotifications: Boolean,
    ignoringBatteryOptimizations: Boolean,
    shizukuSupported: Boolean,
    virtualDisplaySupported: Boolean,
    settingsOpen: Boolean,
    onOpenSettings: () -> Unit,
    onCloseSettings: () -> Unit,
    onStartSignIn: () -> Unit,
    onCancelSignIn: () -> Unit,
    onSignOut: () -> Unit,
    onRequestShizuku: () -> Unit,
    onOpenShizuku: () -> Unit,
    onRestartShizuku: () -> Unit,
    onRefreshRoutes: () -> Unit,
    onSavePortal: (Int, String) -> Unit,
    onLiveMicChange: (Boolean) -> Unit,
    onEffortChange: (String) -> Unit,
    onCustomInstructionsChange: (String) -> Unit,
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
    onVirtualTap: (Float, Float) -> Unit,
    onVirtualSwipe: (Float, Float, Float, Float) -> Unit,
    onPreviewInput: (PortalCommand) -> Unit,
    onFloatingPillChange: (Boolean) -> Unit,
    onRestModeChange: (OverlayRestMode) -> Unit,
    onTapFeedbackChange: (Boolean) -> Unit,
    onShowInkChange: (Boolean) -> Unit,
    onClearOnStopChange: (Boolean) -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    onSubmit: (String?) -> Unit,
    onStartVoiceAssistant: () -> Unit,
    onDictate: () -> Unit,
    onResume: () -> Unit,
    onInterrupt: () -> Unit,
    onEndSession: () -> Unit,
    onDismissError: () -> Unit,
    tvs: List<PairedTv>,
    tvSetup: TvSetupState,
    tvActions: TvActions,
) {
    var draft by rememberSaveable { mutableStateOf("") }
    val signedIn = account != null
    val tv = tvs.firstOrNull { it.id == settings.tvTarget }
    val controls = screenControl.forSelectedMode(settings.independentControl)
    val ready = signedIn && (tv != null || controls.ready)

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            FreefallTopBar(
                session = session,
                onOpenSettings = onOpenSettings,
            )
        },
    ) { innerPadding ->
        Box(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .imePadding()
                    .navigationBarsPadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier.widthIn(max = 560.dp).fillMaxSize(),
            ) {
                Column(
                    modifier =
                        Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    session.errorBanner?.let { error ->
                        val shizukuRoute = controls.routes.firstOrNull { it.id == "shizuku" }
                        val setupMessage =
                            if (settings.independentControl) {
                                controls.routes.firstOrNull()?.detail
                            } else {
                                shizukuRoute?.detail?.let(::settingsStatus)
                            }
                        val duplicatedByCard =
                            !session.active &&
                                account != null &&
                                tv == null &&
                                !controls.ready &&
                                error == setupMessage
                        if (!duplicatedByCard) {
                            val shizukuIssue =
                                shizukuRoute?.health == ScreenRouteStatus.Health.ERROR ||
                                    controls.shizukuAccess == ShizukuControlHost.SERVER_STOPPED
                            val showShizukuRecovery =
                                !settings.independentControl && tv == null && !session.active && shizukuSupported &&
                                    controls.ready && shizukuIssue
                            ErrorBanner(
                                message = error,
                                onDismiss = onDismissError,
                                onRestartShizuku = if (showShizukuRecovery && controls.shizukuReady) onRestartShizuku else null,
                                onOpenShizuku = if (showShizukuRecovery) onOpenShizuku else null,
                            )
                        }
                    }

                    if (session.active) {
                        ActiveSessionContent(
                            session = session,
                            virtualPreview = virtualPreview,
                            onVirtualTap = onVirtualTap,
                            onVirtualSwipe = onVirtualSwipe,
                            onPreviewInput = onPreviewInput,
                        )
                    } else {
                        ReadyAndSetupContent(
                            settings = settings,
                            account = account,
                            signInState = signInState,
                            screenControl = controls,
                            canDrawOverlay = canDrawOverlay,
                            shizukuSupported = shizukuSupported,
                            virtualDisplaySupported = virtualDisplaySupported,
                            lastReply = session.latestReply,
                            lastSummary = session.lastResult?.summary,
                            onStartSignIn = onStartSignIn,
                            onCancelSignIn = onCancelSignIn,
                            onRequestShizuku = onRequestShizuku,
                            onOpenShizuku = onOpenShizuku,
                            onRestartShizuku = onRestartShizuku,
                            onRefreshRoutes = onRefreshRoutes,
                            onOpenSettings = onOpenSettings,
                            onLiveMicChange = onLiveMicChange,
                            onPickSuggestion = { draft = it },
                            tvs = tvs,
                            tv = tv,
                            tvSetup = tvSetup,
                            tvActions = tvActions,
                        )
                        // Keep diagnostics visible if a failed phone session already returned to setup.
                        if (tv == null && session.lastResult != null &&
                            session.steps.lastOrNull()?.backend in setOf("shizuku", "shizuku-virtual", "portal", "independent")
                        ) {
                            SessionActions(session)
                        }
                    }
                }

                // Bottom controls & composer
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (session.active) {
                        val extra = LocalFreefallColors.current
                        val canInterrupt = session.canInterrupt
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Button(
                                onClick = onEndSession,
                                modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                                shape = CircleShape,
                                colors = ButtonDefaults.buttonColors(containerColor = extra.danger, contentColor = Color.White),
                            ) {
                                LeadGlyph(LeadGlyphKind.SQUARE, Color.White)
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = if (canInterrupt && !session.detached) "结束" else "结束会话",
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (canInterrupt) {
                                OutlinedButton(
                                    onClick = onInterrupt,
                                    modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                                    shape = CircleShape,
                                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                                ) {
                                    Text(
                                        text = "中断",
                                        style = MaterialTheme.typography.labelLarge,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            if (!session.detached) {
                                Button(
                                    onClick = onResume,
                                    modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                                    shape = CircleShape,
                                ) {
                                    Icon(Icons.Filled.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("继续", style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    } else if (ready) {
                        if (draft.isBlank()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                if (settings.liveMic) {
                                    Button(
                                        onClick = { onSubmit(null) },
                                        modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                                        shape = CircleShape,
                                    ) {
                                        LeadGlyph(LeadGlyphKind.FILLED, MaterialTheme.colorScheme.onPrimary)
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            text =
                                                when {
                                                    tv != null -> "开始聆听"
                                                    settings.independentControl -> "共享主屏并聆听"
                                                    virtualDisplaySupported -> "共享屏幕"
                                                    else -> "开始聆听"
                                                },
                                            style = MaterialTheme.typography.labelLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                if (tv == null && !settings.independentControl && virtualDisplaySupported) {
                                    OutlinedButton(
                                        onClick = if (controls.shizukuReady) onStartVoiceAssistant else onRequestShizuku,
                                        modifier = Modifier.weight(1f).heightIn(min = 52.dp),
                                        shape = CircleShape,
                                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
                                    ) {
                                        Icon(
                                            DictateIcon,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            text = if (controls.shizukuReady) "虚拟屏助手" else "设置 Shizuku",
                                            style = MaterialTheme.typography.labelLarge,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (session.active || ready) {
                        ComposerBar(
                            draft = draft,
                            onDraftChange = { draft = it },
                            placeholder = if (session.active) "继续提问…" else "输入请求…",
                            onSend = {
                                val text = draft.trim()
                                if (text.isNotEmpty()) {
                                    draft = ""
                                    onSubmit(text)
                                }
                            },
                            onDictate = onDictate,
                        )
                    }
                }
            }
        }
    }

    if (settingsOpen) {
        SettingsSheet(
            settings = settings,
            account = account,
            screenControl = controls,
            canDrawOverlay = canDrawOverlay,
            canReadNotifications = canReadNotifications,
            ignoringBatteryOptimizations = ignoringBatteryOptimizations,
            shizukuSupported = shizukuSupported,
            virtualDisplaySupported = virtualDisplaySupported,
            onDismiss = onCloseSettings,
            onEffortChange = onEffortChange,
            onCustomInstructionsChange = onCustomInstructionsChange,
            sessionActive = session.active,
            onIndependentControlChange = onIndependentControlChange,
            onPreferredRouteChange = onPreferredRouteChange,
            onVirtualDisplayChange = onVirtualDisplayChange,
            onAssistantHandsFreeChange = onAssistantHandsFreeChange,
            onAllowLockedChange = onAllowLockedChange,
            onNotificationSummaryChange = onNotificationSummaryChange,
            onRequestMicrophone = onRequestMicrophone,
            microphoneGranted = microphoneGranted,
            defaultAssistant = defaultAssistant,
            onTtsModeChange = onTtsModeChange,
            onAssistantRetriggerInterruptChange = onAssistantRetriggerInterruptChange,
            onRequestShizuku = onRequestShizuku,
            onOpenShizuku = onOpenShizuku,
            onRestartShizuku = onRestartShizuku,
            onRefreshRoutes = onRefreshRoutes,
            onSavePortal = onSavePortal,
            onFloatingPillChange = onFloatingPillChange,
            onRestModeChange = onRestModeChange,
            onTapFeedbackChange = onTapFeedbackChange,
            onShowInkChange = onShowInkChange,
            onClearOnStopChange = onClearOnStopChange,
            onThemeModeChange = onThemeModeChange,
            onSignOut = onSignOut,
            tvs = tvs,
            tvSetup = tvSetup,
            tvActions = tvActions,
        )
    }
}

@Composable
private fun FreefallTopBar(
    session: SessionUiState,
    onOpenSettings: () -> Unit,
) {
    val extra = LocalFreefallColors.current
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .statusBarsPadding()
                .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        FreefallWordmark()
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (session.active) {
                val activeVirtual = session.detached && session.phase != SessionPhase.CONNECTING
                Surface(
                    shape = CircleShape,
                    color =
                        if (activeVirtual) {
                            MaterialTheme.colorScheme.primaryContainer
                        } else {
                            MaterialTheme.colorScheme.tertiaryContainer
                        },
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        LeadGlyph(
                            kind = if (session.phase == SessionPhase.CONNECTING) LeadGlyphKind.SPINNER else LeadGlyphKind.FILLED,
                            color = if (activeVirtual) MaterialTheme.colorScheme.primary else extra.amber,
                        )
                        Text(
                            text =
                                when {
                                    session.phase == SessionPhase.CONNECTING -> "正在连接"
                                    session.speaking -> "正在朗读"
                                    session.assistantMode -> "语音助手"
                                    session.tvName != null -> "TV"
                                    session.detached -> "虚拟屏"
                                    else -> "已暂停"
                                },
                            style = MaterialTheme.typography.labelMedium,
                            color =
                                if (activeVirtual) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onTertiaryContainer
                                },
                        )
                    }
                }
            }
            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier.size(48.dp),
            ) {
                Icon(
                    Icons.Filled.Settings,
                    contentDescription = "设置",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun ReadyAndSetupContent(
    settings: SettingsSnapshot,
    account: ChatGptAccount?,
    signInState: SignInState,
    screenControl: ScreenControlStatus,
    canDrawOverlay: Boolean,
    shizukuSupported: Boolean,
    virtualDisplaySupported: Boolean,
    lastReply: String?,
    lastSummary: String?,
    onStartSignIn: () -> Unit,
    onCancelSignIn: () -> Unit,
    onRequestShizuku: () -> Unit,
    onOpenShizuku: () -> Unit,
    onRestartShizuku: () -> Unit,
    onRefreshRoutes: () -> Unit,
    onOpenSettings: () -> Unit,
    onLiveMicChange: (Boolean) -> Unit,
    onPickSuggestion: (String) -> Unit,
    tvs: List<PairedTv>,
    tv: PairedTv?,
    tvSetup: TvSetupState,
    tvActions: TvActions,
) {
    val context = LocalContext.current
    val extra = LocalFreefallColors.current
    val colors = MaterialTheme.colorScheme

    // Readiness status chips
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        StatusChip(
            label =
                account?.plan?.let { "ChatGPT ${it.replaceFirstChar(Char::uppercase)}" } ?: if (account != null) "ChatGPT" else "登录",
            active = account != null,
            accent = if (account != null) colors.primary else extra.amber,
            onClick = { if (account == null) onStartSignIn() else onOpenSettings() },
        )
        if (tv == null) {
            StatusChip(
                label = screenControl.activeRoute?.label ?: if (settings.independentControl) "独立控制未连接" else "屏幕控制",
                active = screenControl.ready,
                accent = if (screenControl.ready) colors.primary else extra.amber,
                onClick = {
                    if (!settings.independentControl && !screenControl.ready && shizukuSupported) onRequestShizuku() else onOpenSettings()
                },
            )
        }
        if (tv == null) {
            StatusChip(
                label = if (canDrawOverlay) "悬浮窗已开" else "悬浮窗已关",
                active = canDrawOverlay,
                accent = if (canDrawOverlay) colors.primary else colors.onSurfaceVariant,
                onClick = {
                    if (!canDrawOverlay && Build.VERSION.SDK_INT >= 26) context.openOverlayPermissionSettings() else onOpenSettings()
                },
            )
        }
        if (tv == null && !settings.independentControl && virtualDisplaySupported && settings.virtualDisplay) {
            StatusChip(
                label = "虚拟屏幕",
                active = true,
                accent = colors.primary,
                onClick = onOpenSettings,
            )
        }
    }

    TargetPicker(tvs = tvs, tv = tv, setup = tvSetup, actions = tvActions)

    // Account sign-in flow when not signed in
    if (account == null) {
        SignInCard(
            signInState = signInState,
            onStartSignIn = onStartSignIn,
            onCancelSignIn = onCancelSignIn,
        )
    } else if (tv == null && settings.independentControl && Build.VERSION.SDK_INT >= 33) {
        val inputEnabled = assistedInputEnabled()
        if (!screenControl.ready || !inputEnabled) {
            IndependentSetupCard(screenControl, inputEnabled, onRefreshRoutes)
        }
    } else if (tv == null && !screenControl.ready) {
        val shizukuRoute = screenControl.routes.firstOrNull { it.id == "shizuku" }
        val shizukuErrored = shizukuSupported && shizukuRoute?.health == ScreenRouteStatus.Health.ERROR
        val shizukuStopped = shizukuSupported && screenControl.shizukuAccess == ShizukuControlHost.SERVER_STOPPED
        val showOpenShizuku =
            shizukuSupported &&
                (shizukuStopped || shizukuErrored || shizukuRoute?.detail == ShizukuControlHost.PERMISSION_DENIED)
        BorderedCard {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    when {
                        shizukuErrored -> "请检查屏幕控制"
                        shizukuStopped -> "Shizuku 未运行"
                        else -> "启用屏幕控制"
                    },
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    shizukuRoute?.detail?.let(::settingsStatus)
                        ?: "增强模式通过 Shizuku 或本地 Portal 共享屏幕并执行点击。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant,
                )
                if (Build.VERSION.SDK_INT >= 33) {
                    Text(
                        "只用主屏？在「设置 → 屏幕控制」选择无障碍独立模式，重启后无需无线调试。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    if (shizukuErrored) {
                        Button(onClick = onRestartShizuku, shape = CircleShape, modifier = Modifier.heightIn(min = 40.dp)) {
                            Text("重启辅助服务")
                        }
                    } else if (shizukuStopped) {
                        Button(onClick = onOpenShizuku, shape = CircleShape, modifier = Modifier.heightIn(min = 40.dp)) {
                            Text("打开 Shizuku")
                        }
                        OutlinedButton(
                            onClick = onRequestShizuku,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, colors.outlineVariant),
                            modifier = Modifier.heightIn(min = 40.dp),
                        ) {
                            Text("检查 Shizuku")
                        }
                    } else if (shizukuSupported) {
                        Button(onClick = onRequestShizuku, shape = CircleShape, modifier = Modifier.heightIn(min = 40.dp)) {
                            Text("授予 Shizuku 权限")
                        }
                    }
                    if (showOpenShizuku && !shizukuStopped) {
                        OutlinedButton(
                            onClick = onOpenShizuku,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, colors.outlineVariant),
                            modifier = Modifier.heightIn(min = 40.dp),
                        ) {
                            Text("打开 Shizuku")
                        }
                    }
                    OutlinedButton(
                        onClick = onOpenSettings,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, colors.outlineVariant),
                        modifier = Modifier.heightIn(min = 40.dp),
                    ) {
                        Text(if (Build.VERSION.SDK_INT >= 33) "设置屏幕控制" else "配置 Portal")
                    }
                }
            }
        }
    }

    // Live mic + Overlay summary card
    BorderedCard {
        Column {
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .toggleable(value = settings.liveMic, role = Role.Switch, onValueChange = onLiveMicChange)
                        .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(DictateIcon, contentDescription = null, tint = colors.primary, modifier = Modifier.size(22.dp))
                Column(Modifier.weight(1f)) {
                    Text("实时麦克风", style = MaterialTheme.typography.titleMedium)
                    Text(
                        when {
                            !settings.liveMic -> "通过打字或听写发出指令"
                            tv != null -> "锁屏时也可以说出指令"
                            settings.independentControl -> "解锁后可在其他应用中唤醒助手"
                            else -> "在其他应用中也能说出指令"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                Switch(checked = settings.liveMic, onCheckedChange = null)
            }
            if (tv != null) return@Column
            HorizontalDivider(Modifier.padding(vertical = 10.dp), color = colors.outlineVariant)
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                FreefallMark(size = 22.dp)
                Column(Modifier.weight(1f)) {
                    Text("Skydive 悬浮窗", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (canDrawOverlay) {
                            if (settings.floatingPill) "屏幕标注、点击波纹和悬浮条" else "屏幕标注和点击波纹"
                        } else {
                            "在应用内和通知中查看回复"
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
                if (!canDrawOverlay && Build.VERSION.SDK_INT >= 26) {
                    TextButton(onClick = { context.openOverlayPermissionSettings() }) { Text("允许") }
                } else {
                    Text(
                        effortName(settings.effort),
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurfaceVariant,
                        modifier =
                            Modifier
                                .clip(CircleShape)
                                .border(1.dp, colors.outlineVariant, CircleShape)
                                .clickable(onClick = onOpenSettings)
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                    )
                }
            }
        }
    }

    if (account != null && (tv != null || screenControl.ready)) {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val samples =
                if (tv != null) {
                    listOf("打开 YouTube", "屏幕上有什么？", "调低音量")
                } else {
                    listOf("解释当前画面", "打开时钟", "指出 Wi-Fi 设置的位置")
                }
            samples.forEach { sample ->
                Surface(
                    onClick = { onPickSuggestion(sample) },
                    shape = CircleShape,
                    color = colors.surfaceContainerLowest,
                    border = BorderStroke(1.dp, colors.outlineVariant),
                ) {
                    Text(
                        text = sample,
                        style = MaterialTheme.typography.labelMedium,
                        color = colors.onSurface,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }

    if (!lastReply.isNullOrBlank()) {
        ReplyCard(reply = lastReply, label = "上次回复")
    }
    if (!lastSummary.isNullOrBlank()) {
        Text(
            text = sessionMessage(lastSummary),
            style = MaterialTheme.typography.bodyMedium,
            color = colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp),
        )
    }
}

@Composable
private fun SignInCard(
    signInState: SignInState,
    onStartSignIn: () -> Unit,
    onCancelSignIn: () -> Unit,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    BorderedCard {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("使用 ChatGPT 登录", style = MaterialTheme.typography.titleMedium)
            when (signInState) {
                SignInState.Idle -> {
                    Text(
                        "本应用通过你的 ChatGPT 订阅直接连接 OpenAI Skydive。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                    Button(
                        onClick = onStartSignIn,
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text("用设备码登录", style = MaterialTheme.typography.labelLarge)
                    }
                }

                SignInState.Requesting -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        Text("正在请求登录码…", style = MaterialTheme.typography.bodyMedium)
                    }
                }

                is SignInState.Waiting -> {
                    Text(
                        "请在浏览器中输入此一次性验证码，授权本应用。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = colors.surfaceContainerLowest,
                        border = BorderStroke(1.dp, colors.outlineVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        SelectionContainer {
                            Text(
                                text = signInState.userCode,
                                style = DeviceCodeTextStyle,
                                color = colors.onSurface,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 14.dp),
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = { copyText(context, signInState.userCode, "登录码") },
                            shape = CircleShape,
                            border = BorderStroke(1.dp, colors.outlineVariant),
                            modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                        ) {
                            Text("复制登录码")
                        }
                        Button(
                            onClick = {
                                copyText(context, signInState.userCode, "登录码")
                                runCatching {
                                    context.startActivity(Intent(Intent.ACTION_VIEW, signInState.verificationUrl.toUri()))
                                }
                            },
                            shape = CircleShape,
                            modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                        ) {
                            Text("打开浏览器")
                        }
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                            Text("等待授权…", style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                        }
                        TextButton(onClick = onCancelSignIn) { Text("取消") }
                    }
                }

                is SignInState.Failed -> {
                    Text(signInState.message, style = MaterialTheme.typography.bodyMedium, color = colors.error)
                    Button(
                        onClick = onStartSignIn,
                        shape = CircleShape,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 44.dp),
                    ) {
                        Text("重试")
                    }
                }
            }
        }
    }
}

@Composable
private fun ActiveSessionContent(
    session: SessionUiState,
    virtualPreview: VirtualPreviewFrame?,
    onVirtualTap: (Float, Float) -> Unit,
    onVirtualSwipe: (Float, Float, Float, Float) -> Unit,
    onPreviewInput: (PortalCommand) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    BorderedCard {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text =
                    when {
                        session.phase == SessionPhase.CONNECTING -> "正在连接…"
                        session.micIssue != null -> "麦克风不可用"
                        session.speaking -> if (session.assistantMode) "语音助手正在朗读" else "正在朗读…"
                        session.assistantMode -> "语音助手运行中"
                        session.tvName != null -> "正在控制 ${session.tvName}"
                        session.detached -> "虚拟屏幕运行中"
                        else -> "共享已暂停"
                    },
                style = MaterialTheme.typography.headlineSmall,
            )
            Text(
                text =
                    when {
                        session.phase == SessionPhase.CONNECTING -> {
                            session.statusLine.ifBlank { "正在连接 OpenAI Skydive…" }
                        }

                        session.micIssue != null -> {
                            session.micIssue
                        }

                        session.assistantMode -> {
                            session.statusLine.ifBlank {
                                "正在虚拟屏幕上操作应用并朗读回复，可在下方查看或切换到其他应用。"
                            }
                        }

                        session.tvName != null -> {
                            session.statusLine.ifBlank { "你可以锁屏或切换应用。轻触画面可操作电视。" }
                        }

                        session.detached -> {
                            session.statusLine.ifBlank {
                                "Skydive 正在虚拟屏幕上操作应用。可留在此处查看或切换到其他应用。"
                            }
                        }

                        else -> {
                            "打开本应用时，Skydive 看不到你的屏幕，也听不到声音。点“继续”或发送新指令即可返回原应用。"
                        }
                    },
                style = MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
        }
    }

    if (session.detached) {
        VirtualDisplayPreviewCard(
            preview = virtualPreview,
            title = session.tvName ?: "虚拟屏幕",
            buttons =
                listOf(
                    "返回" to ScreenPrimitives.global(ScreenPrimitives.GLOBAL_BACK),
                    "主页" to ScreenPrimitives.global(ScreenPrimitives.GLOBAL_HOME),
                    if (session.tvName != null) {
                        "OK" to ScreenPrimitives.key(ScreenPrimitives.KEYCODE_ENTER)
                    } else {
                        "通知" to ScreenPrimitives.global(ScreenPrimitives.GLOBAL_NOTIFICATIONS)
                    },
                ),
            onTap = onVirtualTap,
            onSwipe = onVirtualSwipe,
            onButton = onPreviewInput,
        )
    }

    session.latestReply?.takeIf { it.isNotBlank() }?.let { reply ->
        ReplyCard(reply = reply, label = "最新回复")
    }

    SessionActions(session)
}

@Composable
private fun SessionActions(session: SessionUiState) {
    val colors = MaterialTheme.colorScheme
    if (session.steps.isNotEmpty()) {
        var expanded by rememberSaveable { mutableStateOf(false) }
        BorderedCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().clickable { expanded = !expanded },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "${if (session.tvName != null) "电视操作" else "手机操作 · PHONE ACTIONS"} (${session.steps.size})",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.onSurfaceVariant,
                    )
                    Icon(
                        if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown,
                        contentDescription = null,
                        tint = colors.onSurfaceVariant,
                    )
                }
                if (expanded) {
                    HorizontalDivider(color = colors.outlineVariant)
                    if (session.tvName == null && session.steps.size > 30) {
                        Text(
                            text = "仅显示最近 30 条操作",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.onSurfaceVariant,
                        )
                    }
                    session.steps.takeLast(30).forEach { step ->
                        Text(
                            text = if (session.tvName == null) step.phoneLogLine() else "#${step.number} [${step.status}] ${step.detail}",
                            style = ActionLogTextStyle,
                            color = if (step.status == "ok") colors.onSurface else colors.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReplyCard(
    reply: String,
    label: String,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    var copied by remember(reply) { mutableStateOf(false) }
    BorderedCard {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = colors.primary)
                TextButton(
                    onClick = {
                        copyText(context, reply, "回复")
                        copied = true
                    },
                ) {
                    Text(if (copied) "已复制" else "复制")
                }
            }
            SelectionContainer {
                Text(reply, style = MaterialTheme.typography.bodyLarge, color = colors.onSurface)
            }
        }
    }
}

@Composable
private fun ErrorBanner(
    message: String,
    onDismiss: () -> Unit,
    onRestartShizuku: (() -> Unit)? = null,
    onOpenShizuku: (() -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = colors.errorContainer,
        border = BorderStroke(1.dp, colors.error),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = sessionMessage(message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.onErrorContainer,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onDismiss) {
                    Text("关闭", color = colors.onErrorContainer)
                }
            }
            if (onRestartShizuku != null || onOpenShizuku != null) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (onRestartShizuku != null) {
                        OutlinedButton(
                            onClick = onRestartShizuku,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, colors.error),
                            modifier = Modifier.heightIn(min = 36.dp),
                        ) {
                            Text("重启辅助服务", color = colors.onErrorContainer)
                        }
                    }
                    if (onOpenShizuku != null) {
                        OutlinedButton(
                            onClick = onOpenShizuku,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, colors.error),
                            modifier = Modifier.heightIn(min = 36.dp),
                        ) {
                            Text("打开 Shizuku", color = colors.onErrorContainer)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusChip(
    label: String,
    active: Boolean,
    accent: Color,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (active) colors.primaryContainer.copy(alpha = 0.45f) else colors.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.outlineVariant),
        modifier = Modifier.heightIn(min = 32.dp),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            LeadGlyph(if (active) LeadGlyphKind.FILLED else LeadGlyphKind.RING, accent)
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun ComposerBar(
    draft: String,
    onDraftChange: (String) -> Unit,
    placeholder: String,
    onSend: () -> Unit,
    onDictate: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val send = {
        // The keyboard would cover the preview and the reply.
        focus.clearFocus()
        onSend()
    }
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        OutlinedTextField(
            value = draft,
            onValueChange = onDraftChange,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp),
            placeholder = { Text(placeholder, color = colors.onSurfaceVariant) },
            maxLines = 3,
            shape = RoundedCornerShape(24.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
            keyboardActions = KeyboardActions(onSend = { send() }),
            colors =
                OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = colors.surfaceContainerLowest,
                    unfocusedContainerColor = colors.surfaceContainerLowest,
                    focusedBorderColor = colors.primary,
                    unfocusedBorderColor = colors.outlineVariant,
                ),
        )
        val hasText = draft.isNotBlank()
        Surface(
            onClick = if (hasText) send else onDictate,
            shape = CircleShape,
            color = if (hasText) colors.primary else colors.surfaceContainerHigh,
            border = if (hasText) null else BorderStroke(1.dp, colors.outlineVariant),
            modifier = Modifier.size(48.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = if (hasText) SendIcon else DictateIcon,
                    contentDescription = if (hasText) "发送" else "听写",
                    tint = if (hasText) colors.onPrimary else colors.onSurface,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
    }
}

@Composable
private fun VirtualDisplayPreviewCard(
    preview: VirtualPreviewFrame?,
    title: String,
    buttons: List<Pair<String, PortalCommand>>,
    onTap: (Float, Float) -> Unit,
    onSwipe: (Float, Float, Float, Float) -> Unit,
    onButton: (PortalCommand) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var expanded by rememberSaveable { mutableStateOf(false) }

    BorderedCard {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = title.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.primary,
                )
                if (preview != null) {
                    TextButton(onClick = { expanded = true }) {
                        Text("展开")
                    }
                }
            }

            if (preview != null && !preview.bitmap.isRecycled) {
                VirtualDisplayViewport(
                    preview = preview,
                    modifier = Modifier.heightIn(max = 420.dp),
                    onTap = onTap,
                    onSwipe = onSwipe,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    buttons.forEach { (label, command) ->
                        OutlinedButton(
                            onClick = { onButton(command) },
                            modifier = Modifier.weight(1f).heightIn(min = 40.dp),
                            border = BorderStroke(1.dp, colors.outlineVariant),
                        ) {
                            Text(label, style = MaterialTheme.typography.labelLarge)
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                    Text(
                        text = "正在等待画面…",
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant,
                    )
                }
            }
        }
    }

    if (expanded && preview != null && !preview.bitmap.isRecycled) {
        Dialog(
            onDismissRequest = { expanded = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Surface(
                modifier = Modifier.fillMaxSize(),
                color = colors.background,
            ) {
                Column(
                    modifier =
                        Modifier
                            .fillMaxSize()
                            .statusBarsPadding()
                            .navigationBarsPadding()
                            .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        VirtualDisplayViewport(
                            preview = preview,
                            modifier = Modifier.fillMaxSize(),
                            onTap = onTap,
                            onSwipe = onSwipe,
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        buttons.forEach { (label, command) ->
                            OutlinedButton(
                                onClick = { onButton(command) },
                                modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                                border = BorderStroke(1.dp, colors.outlineVariant),
                            ) {
                                Text(label)
                            }
                        }
                        Button(
                            onClick = { expanded = false },
                            modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                        ) {
                            Text("关闭")
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VirtualDisplayViewport(
    preview: VirtualPreviewFrame,
    modifier: Modifier = Modifier,
    onTap: (Float, Float) -> Unit,
    onSwipe: (Float, Float, Float, Float) -> Unit,
) {
    val aspect = (preview.screenWidth.toFloat() / preview.screenHeight.coerceAtLeast(1).toFloat()).coerceIn(0.3f, 3f)
    val imageBitmap = remember(preview.bitmap) { preview.bitmap.asImageBitmap() }
    val shape = RoundedCornerShape(10.dp)
    Image(
        bitmap = imageBitmap,
        contentDescription = "实时预览",
        contentScale = ContentScale.FillBounds,
        modifier =
            modifier
                .aspectRatio(aspect)
                .clip(shape)
                .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val start = down.position
                        var last = start
                        var moved = false
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            last = change.position
                            if (hypot((last.x - start.x).toDouble(), (last.y - start.y).toDouble()) > 24.0) {
                                moved = true
                            }
                            if (moved) change.consume()
                            if (!change.pressed) break
                        }
                        if (size.width > 0 && size.height > 0) {
                            val sx = (start.x / size.width).coerceIn(0f, 1f)
                            val sy = (start.y / size.height).coerceIn(0f, 1f)
                            if (moved) {
                                val ex = (last.x / size.width).coerceIn(0f, 1f)
                                val ey = (last.y / size.height).coerceIn(0f, 1f)
                                onSwipe(sx, sy, ex, ey)
                            } else {
                                onTap(sx, sy)
                            }
                        }
                    }
                },
    )
}

private fun copyText(
    context: Context,
    value: String,
    label: String,
) {
    val clipboard = context.getSystemService(ClipboardManager::class.java) ?: return
    clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
    Toast.makeText(context, "已复制$label", Toast.LENGTH_SHORT).show()
}

private val phoneSummary = Regex("""Session ended after (\d+) phone inputs?\.""")

private fun sessionMessage(value: String): String {
    phoneSummary.matchEntire(value)?.let { return "会话已结束，共派发 " + it.groupValues[1] + " 次手机操作。" }
    return io.github.colonelpanic8.freefall.assistant
        .assistantStatus(value)
        .replace("Freefall", "本应用")
}
