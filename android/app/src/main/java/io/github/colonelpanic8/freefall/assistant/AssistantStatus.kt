package io.github.colonelpanic8.freefall.assistant

// Only translate display copies. Keep the original diagnostic strings for recovery and logs.
internal fun assistantStatus(message: String): String =
    when {
        message.startsWith("Watching the screen. ") -> "正在查看屏幕。" + statusLabel(message.removePrefix("Watching the screen. "))
        message.endsWith(TIMEOUT) -> statusLabel(message.removeSuffix(TIMEOUT)) + "超时。请检查连接后重试。"
        else -> statusLabel(message)
    }

private fun statusLabel(message: String): String =
    when (message) {
        "Starting Freefall" -> "正在启动"
        "Starting the background service" -> "正在启动后台服务"
        "Starting screen control" -> "正在启动屏幕控制"
        "Starting the microphone" -> "正在启动麦克风"
        "First microphone buffer received" -> "已收到麦克风音频"
        "Closing the previous phone session" -> "正在结束上一次主屏会话"
        "Closing the previous connection" -> "正在关闭上一次连接"
        "Waiting for the network" -> "正在等待网络连接"
        "Preparing WebRTC" -> "正在准备实时连接"
        "Connecting to Skydive" -> "正在连接 Skydive"
        "Opening the secure connection" -> "正在建立安全连接"
        "Connecting to the phone screen…" -> "正在连接手机屏幕…"
        "Connecting to the TV screen…" -> "正在连接电视屏幕…"
        "Interrupted. Reconnecting before the next request…" -> "已打断，正在重新连接…"
        "Sending your message…" -> "正在发送你的请求…"
        "Message received" -> "已收到请求"
        "Checking the action…" -> "正在检查操作…"
        "Waiting…" -> "正在等待…"
        "Listening and watching" -> "正在聆听并查看屏幕"
        "The microphone is off in Freefall." -> "麦克风已关闭"
        "Speech recognition returned no words. Try again.", "Speech recognition did not catch any words. Try again." -> "未识别到语音，请重试。"
        "Speech recognition needs a network connection." -> "语音识别需要网络连接。"
        "Speech recognition could not record audio." -> "语音识别无法录音。"
        "Microphone muted" -> "麦克风已静音"
        "Android has disabled microphone access." -> "Android 已停用麦克风访问权限。"
        "Android is silencing Freefall's microphone." -> "Android 已将本应用的麦克风静音。"
        "The microphone could not start." -> "无法启动麦克风。"
        "Stopped Freefall." -> "会话已停止。"
        "Freefall stopped. OpenAI blocked an action." -> "OpenAI 已拦截操作，会话已停止。"
        "Long press" -> "长按"
        "Scroll" -> "滚动"
        "Drag" -> "拖动"
        "Type text" -> "输入文字"
        "Open apps" -> "打开应用列表"
        "Open notifications" -> "打开通知列表"
        "Open app by name" -> "按名称启动应用"
        "Enter" -> "回车"
        "Back" -> "返回"
        "Home" -> "回到主屏"
        "Backspace" -> "退格"
        "Tab" -> "制表键"
        "Up" -> "向上"
        "Down" -> "向下"
        "Left" -> "向左"
        "Right" -> "向右"
        "Previous command failed" -> "前一步未完成"
        "Stale capture" -> "参考画面已过期"
        "Sharing paused" -> "屏幕共享已暂停"
        "Safety check pending" -> "安全检查尚未完成"
        "Interrupted or safety check" -> "操作被中断或正在进行安全检查"
        "No new frame after input" -> "未收到操作后的新画面"
        else -> dynamicStatus(message)
    }

private fun dynamicStatus(message: String): String =
    when {
        message.startsWith("Tap (") -> message.replaceFirst("Tap ", "点击 ")
        message.startsWith("Zoom in (") -> message.replaceFirst("Zoom in ", "放大 ")
        message.startsWith("Zoom out (") -> message.replaceFirst("Zoom out ", "缩小 ")
        message.startsWith("Speech recognition failed (") -> message.replaceFirst("Speech recognition failed ", "语音识别失败 ")
        else -> message
    }

private const val TIMEOUT = " timed out. Check the connection and try again."
