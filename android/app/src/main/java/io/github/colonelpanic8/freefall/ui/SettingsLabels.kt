package io.github.colonelpanic8.freefall.ui

import io.github.colonelpanic8.freefall.control.ScreenControlStatus
import io.github.colonelpanic8.freefall.control.ShizukuControlHost

// Settings and route checks arrive on separate flows. Do not offer controls
// or recovery shortcuts for the previous mode while a new check is pending.
internal fun ScreenControlStatus.forSelectedMode(independent: Boolean): ScreenControlStatus =
    if (routes.all { (it.id == "independent") == independent }) this else ScreenControlStatus()

// Only localize the display label. Stored preferences and API values use the original identifiers.
internal fun effortName(value: String): String =
    when (value) {
        "none" -> "无"
        "xlow" -> "极低"
        "low" -> "低"
        "medium" -> "中"
        "high" -> "高"
        "xhigh" -> "极高"
        else -> value
    }

private val connectedPort = Regex("""Connected on port ([0-9]{1,5})\.""")
private val unreachablePort = Regex("""Portal is not responding on 127\.0\.0\.1:([0-9]{1,5})\.""")

// Route status strings also drive setup and recovery decisions. Keep translations at the UI boundary.
internal fun settingsStatus(message: String): String =
    when (message) {
        ShizukuControlHost.NOT_INSTALLED -> "尚未安装 Shizuku。如需使用此服务，请先安装并启动。"
        ShizukuControlHost.SERVER_STOPPED -> "Shizuku 未运行。请打开 Shizuku，启动服务后返回本应用。"
        ShizukuControlHost.UPDATE_SHIZUKU -> "请将 Shizuku 升级到 11 或更高版本，再使用屏幕控制。"
        ShizukuControlHost.PERMISSION_DENIED -> "授权请求被拒绝。请在 Shizuku 中允许本应用访问后重试。"
        ShizukuControlHost.SURFACE_REQUIRED -> "请先打开一次本应用，完成 Shizuku 授权。"
        ShizukuControlHost.ALLOWED -> "Shizuku 正在运行，本应用已获授权。"
        ShizukuControlHost.NOT_ALLOWED -> "Shizuku 正在运行，本应用尚未获授权。"
        ShizukuControlHost.HELPER_TIMEOUT -> "辅助服务启动超时。请重启 Shizuku 后再试。"
        ShizukuControlHost.HELPER_FRAME_TIMEOUT -> "辅助服务截屏超时。请重启 Shizuku 后再试。"
        ShizukuControlHost.HELPER_STOPPED -> "辅助服务已停止。请重试，若仍有问题，请重启 Shizuku。"
        ShizukuControlHost.HELPER_STOPPED_DURING_INPUT -> "输入时辅助服务已停止。请先核对屏幕，再决定是否重试或重启 Shizuku。"
        ShizukuControlHost.HELPER_TIMEOUT_DURING_INPUT -> "输入时辅助服务未响应。请先核对屏幕，再决定是否重试或重启 Shizuku。"
        "Shizuku helper restarted." -> "已重启 Shizuku 辅助服务。"
        "Requires Android 11 or later." -> "需要 Android 11 或更高版本。"
        "Save Portal's token in settings to use Portal." -> "如需使用 Portal，请先在设置中保存访问令牌。"
        "Portal rejected the saved token." -> "Portal 拒绝了已保存的访问令牌。"
        "Last connection succeeded." -> "上次连接成功。"
        "Screen capture failed." -> "未能获取屏幕画面。"
        "The Apps screen did not open on Freefall’s virtual display." -> "无法在虚拟屏幕上打开应用列表。"
        "Android did not create a valid virtual display." -> "Android 未能创建可用的虚拟屏幕。"
        "Android refused an unlocked virtual display." -> "Android 拒绝创建未锁定的虚拟屏幕。"
        "Virtual display operation timed out." -> "虚拟屏幕操作超时。"
        "Virtual display operation cancelled.", "Virtual input was cancelled." -> "虚拟屏幕操作已取消。"
        "Virtual display is closed", "The virtual display is closed." -> "虚拟屏幕已关闭。"
        "This Android build cannot wake the virtual display independently." -> "当前系统无法单独唤醒虚拟屏幕。"
        "This Android build does not allow Shizuku to create an unlocked virtual display." -> "当前系统不允许 Shizuku 创建未锁定的虚拟屏幕。"
        "Android refused to create a virtual display." -> "Android 拒绝创建虚拟屏幕。"
        "The virtual display shares the phone’s power state. Wake the phone and try again." -> "虚拟屏幕与手机共用电源状态。请唤醒手机后再试。"
        "The virtual display did not wake." -> "未能唤醒虚拟屏幕。"
        else -> localizedRouteError(message)
    }

private fun localizedRouteError(message: String): String {
    connectedPort.matchEntire(message)?.let { return "已连接到端口 ${it.groupValues[1]}。" }
    unreachablePort.matchEntire(message)?.let { return "本机 127.0.0.1:${it.groupValues[1]} 上的 Portal 未响应。" }
    return when {
        message.startsWith("Screen control could not finish the gesture") -> {
            "手势可能只执行了一部分。请先核对屏幕，若点击持续失败，请重启 Shizuku。"
        }

        message.contains("lost contact during input") || message.contains("stopped responding during input") -> {
            "输入时连接中断，请先核对屏幕，再决定是否重试。"
        }

        message.startsWith("Screen control failed") && message.contains("even after restarting") -> {
            "重启辅助服务后仍无法控制屏幕。请重启 Shizuku。"
        }

        message.startsWith("Screen control failed") -> {
            "屏幕控制失败。请尝试重启辅助服务或 Shizuku。"
        }

        message.startsWith("Screen control refused") -> {
            "屏幕控制请求被拒绝。请检查连接和授权。"
        }

        else -> {
            "屏幕控制出现异常，请检查连接和授权，并核对屏幕上的操作结果。"
        }
    }
}

internal fun tvPairingMessage(message: String): String =
    when (message) {
        "No LG TV answered. Turn it on, join the same Wi-Fi, or enter its address." -> "未找到 LG 电视。请打开电视并连接同一 Wi-Fi，或手动输入电视地址。"
        "Enter the TV's IP address, such as 192.168.1.20." -> "请输入电视的 IP 地址，例如 192.168.1.20。"
        "Allow Freefall to use nearby devices in Android settings to reach your TV." -> "请在 Android 设置中授予本应用“附近的设备”权限，以便连接电视。"
        "Nobody accepted the prompt on the TV. Try again when you can see it." -> "未在电视上确认配对。请在能看到电视提示时重试。"
        "The TV's identity changed. If you reset it, forget it here and pair again." -> "电视的身份已变更。若你重置过电视，请在此取消配对后重新配对。"
        "The TV no longer recognizes this phone. Forget it and pair again." -> "电视已无法识别此手机。请取消配对后重新配对。"
        "The TV did not answer. Check it and try again.", "The TV did not answer in time." -> "电视未响应。请检查电视后重试。"
        "The TV returned no pairing key." -> "电视未返回配对密钥。"
        "The TV closed the connection." -> "电视已断开连接。"
        else -> if (message.startsWith("The TV refused")) "电视拒绝了连接请求。" else "无法连接到电视。请检查网络和电视地址。"
    }
