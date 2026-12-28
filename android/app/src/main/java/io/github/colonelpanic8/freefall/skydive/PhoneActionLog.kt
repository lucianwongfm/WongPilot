package io.github.colonelpanic8.freefall.skydive

import io.github.colonelpanic8.freefall.control.ShizukuControlHost
import io.github.colonelpanic8.freefall.control.TEXT_WRITE_UNVERIFIED

// Only fixed local labels and numeric tap positions belong in the phone log.
// Never interpolate input text, untrusted command names, route names or exception details.
private val tapCoordinates = Regex("""Tap \(([0-9]{1,5}), ([0-9]{1,5})\)""")

private fun PhoneActionStep.actionName(): String =
    when (kind) {
        "click" -> {
            val point = tapCoordinates.matchEntire(detail)
            when {
                point != null -> "点击 (${point.groupValues[1]}, ${point.groupValues[2]})"
                detail == "Long press" -> "长按"
                else -> "点击"
            }
        }

        "sleep" -> {
            "等待"
        }

        "move" -> {
            "移动指针"
        }

        "scroll" -> {
            "滚动"
        }

        "release", "drag" -> {
            "拖动"
        }

        "pinch" -> {
            "缩放"
        }

        "notifications" -> {
            "打开通知"
        }

        "apps" -> {
            "打开应用列表"
        }

        "open_app" -> {
            "按名称启动应用"
        }

        "text" -> {
            "输入文字"
        }

        "press", "hotkey" -> {
            when (detail) {
                "Type text" -> "输入文字"
                "Enter" -> "回车"
                "Back" -> "返回"
                "Home" -> "回到主屏"
                "Backspace" -> "退格"
                "Tab" -> "制表键"
                "Left", "Right", "Up", "Down" -> "方向键"
                else -> "按键"
            }
        }

        else -> {
            "手机操作"
        }
    }

private fun reasonLabel(reason: String?): String? =
    when (reason) {
        "Drawing failed" -> "屏幕标注未完成"
        "Screen changed" -> "页面已变化"
        "Screen changed during dispatch" -> "派发期间页面已变化"
        "input outcome unknown" -> "输入结果尚未确认"
        "invalid command parameters" -> "指令参数无效"
        "Tap retry target changed" -> "再次派发前发现目标位置已变化"
        "Tap retry unavailable" -> "无法确认点击是否能安全恢复"
        "Target changed" -> "目标位置的内容已变化"
        "Screen or target changed" -> "页面或目标位置已变化"
        "Screen paused or changed" -> "共享暂停或页面已变化"
        "Screen not stable", "Waiting for stable target" -> "画面尚未稳定"
        "Frame stream too slow" -> "画面更新超时"
        "No new virtual frame" -> "虚拟屏未返回点击后的新画面"
        "Virtual frame not stable" -> "虚拟屏尚未返回两帧稳定画面"
        "Virtual input changed" -> "检测到其他虚拟屏操作，已停止连点"
        "No fresh screen", "No new frame after input", "No new frame after tap" -> "未收到操作后的新画面"
        "Tap reference expired", "Stale capture" -> "参考画面已过期"
        "Sharing paused" -> "屏幕共享已暂停"
        "Not a single tap" -> "当前指令不是单次点击"
        "Safety check pending" -> "安全检查尚未完成"
        "Interrupted or safety check" -> "操作被中断或正在进行安全检查"
        "Tap interrupted", "Session interrupted", "Interrupted before dispatch" -> "操作已中断"
        "Previous command failed", "Another action failed" -> "前一步未完成"
        "app candidates shown" -> "名称未完全匹配，已显示候选应用"
        "multiple apps match" -> "有多个同名应用，请先确认"
        "app not found on grid" -> "未找到应用，已返回完整应用列表"
        "search unavailable on grid" -> "搜索框未就绪或没有匹配项，已恢复应用列表"
        "virtual Apps panel not ready" -> "请先返回虚拟屏应用列表并等待加载"
        "launcher unavailable on virtual display" -> "当前应用无法在虚拟屏启动"
        "Focus changed", "text target changed" -> "输入窗口或输入框已变化"
        "text focus did not stabilize" -> "输入焦点未稳定"
        "text focus check interrupted" -> "输入焦点检查被中断"
        "no focused window on the requested display" -> "目标屏幕没有获得焦点的窗口"
        "no text field is focused" -> "输入框未获得焦点"
        "no editable text field is focused" -> "当前焦点不在可编辑的输入框中"
        "cannot safely insert into a password field" -> "已阻止写入密码框"
        "the focused field is on another display" -> "输入框在另一块屏幕上"
        "the field did not expose its text" -> "无法确认输入框中的原文"
        "the field did not report a valid selection" -> "无法确认光标或选区位置"
        TEXT_WRITE_UNVERIFIED -> "已尝试写入，未核对到完整文字，请先检查草稿"
        "the field did not confirm the text edit" -> "输入框未确认写入结果"
        "the text edit may have been applied" -> "文字可能已写入"
        "text was set but the cursor could not be restored" -> "文字已写入，光标未能复位"
        "typing may have been partly delivered", "typing was only partly delivered" -> "文字可能已部分输入"
        "typing was not accepted" -> "系统未接受文字输入"
        "the key was only partly delivered" -> "按键事件可能只执行了一部分"
        "the key was not accepted" -> "系统未接受按键"
        "touch was not accepted", "Touch not accepted" -> "系统未接受触摸事件"
        "the gesture was only partly delivered", "the pinch gesture was only partly delivered" -> "手势可能只执行了一部分"
        "the system refused the action" -> "系统拒绝了操作"
        "Control unavailable" -> "屏幕控制不可用"
        "No confirmation" -> "未收到执行确认"
        ShizukuControlHost.NOT_INSTALLED -> "尚未安装 Shizuku"
        ShizukuControlHost.SERVER_STOPPED -> "Shizuku 未运行"
        ShizukuControlHost.UPDATE_SHIZUKU -> "Shizuku 版本过低"
        ShizukuControlHost.SURFACE_REQUIRED, ShizukuControlHost.NOT_ALLOWED, ShizukuControlHost.PERMISSION_DENIED -> "Shizuku 尚未授权"
        ShizukuControlHost.HELPER_FRAME_TIMEOUT -> "Shizuku 截屏超时"
        ShizukuControlHost.HELPER_TIMEOUT -> "Shizuku 辅助服务启动超时"
        ShizukuControlHost.HELPER_TIMEOUT_DURING_INPUT -> "输入时 Shizuku 辅助服务超时"
        ShizukuControlHost.HELPER_STOPPED -> "Shizuku 辅助服务已停止"
        ShizukuControlHost.HELPER_STOPPED_DURING_INPUT -> "输入时 Shizuku 辅助服务已停止"
        else -> mainTextLabel(reason)
    }

internal fun safePhoneReason(reason: String?): String? = reason?.takeIf { reasonLabel(it) != null }

internal fun PhoneActionStep.phoneLogLine(): String {
    val state =
        when (status) {
            "ok" -> "派发成功"
            "not_dispatched" -> "未派发"
            "unsupported" -> "不支持"
            else -> "结果未知"
        }
    val route =
        when (backend) {
            "independent" -> "无障碍独立模式"
            "shizuku" -> "Shizuku"
            "shizuku-virtual" -> "Shizuku 虚拟屏"
            "portal" -> "Portal"
            else -> "手机"
        }
    val skipReason = detail.takeIf { kind == "click" && it.startsWith("Tap skipped: ") }?.removePrefix("Tap skipped: ")
    val explanation =
        reasonLabel(reason ?: skipReason) ?: when (status) {
            "ok" -> null
            "unsupported" -> "指令不受支持或参数无效"
            "not_dispatched" -> "派发条件未满足"
            else -> "未收到明确的操作结果"
        }
    return buildString {
        append("#$number  [$state] ${actionName()}")
        if (auxiliaryInput) append(if (status == "ok") " · 辅助输入已核对" else " · 辅助输入")
        if (retried) append(" · 已重试一次")
        if (explanation != null) append("\n$explanation")
        staleByMs?.let { append("（比允许时间早 $it ms）") }
        if ((staleByMs ?: 0L) >= 60_000L && isMainPhoneRoute(backend)) {
            append("\n时差异常，")
            append(clockIssue ?: "未匹配本次主屏画面")
        }
        matchedSleepMs?.let { append("\n已核对本次主屏画面（休眠时差 $it ms）") }
        blockedBy?.let { append("（见第 $it 条）") }
        when (frameResult) {
            MainFrameResult.REFRESHED -> append("\n已刷新主屏，未重放旧操作")
            MainFrameResult.CHANGED -> append("\n主屏有变化，仍需核对结果")
            MainFrameResult.NO_CHANGE -> append("\n未检测到明显变化，未补点")
            MainFrameResult.TIMEOUT -> append("\n等待新画面超时，请核对主屏")
            MainFrameResult.INTERRUPTED -> append("\n画面核对中断")
            null -> Unit
        }
        if (state == "结果未知") append("，请先核对屏幕")
        append("\n$route")
        if (waitMs > 0) append(" · 等待画面 $waitMs ms")
        append(" · 执行 ${durationMs.coerceAtLeast(0L)} ms")
    }
}
