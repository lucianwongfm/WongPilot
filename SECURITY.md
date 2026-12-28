# Privacy, permissions and reporting

[Overview](README.md) · [中文说明](#中文说明)

WongPilot can act on your behalf. **Use it on a device you control, stay present, and start on an empty screen.** A wrong tap can have a real effect even when a later action fails. There is no per-app allowlist or guaranteed confirmation before sending, posting, deleting or purchasing. Do not let it handle sensitive actions. A virtual display can share the same app accounts and data as your phone.

## What a session can access

| Capability | What it does and what you can limit |
| --- | --- |
| ChatGPT / Skydive | The client authenticates with OpenAI and uses an online Skydive session. Screen video, enabled microphone audio, requests, custom instructions and interaction results can reach the service. Keep secrets out of custom instructions. The service provider's terms, privacy controls and usage limits apply. |
| Shizuku | Gives the authorized client elevated control of the selected screen, including capture, taps, swipes and input. Only grant access to builds you trust. Keep pairing and debugging under your control. |
| WongPilot 独立控制 (5.7) | A separate Android 13+ accessibility service has permission to capture the main screen, inspect the focused window and perform gestures. Only active, user-started independent sessions use these capabilities. Screens are shared with Skydive. Android can keep this permission enabled even after you switch modes. |
| WongPilot 辅助输入 | This optional Android 13+ accessibility input method can read text around the selection and edit the active field. Its Android service permission remains enabled until revoked. The service does not request the accessibility window tree. Screen sharing is a separate capability. |
| Microphone and overlay | The live mic sends audio during a session. The overlay shows status, replies and stop controls over other apps. Nearby people can see or hear replies. |
| Optional Xu Xiaoqiao speech | Off by default. When enabled, spoken replies may include private chat or email content. The voice client sends these texts or a fixed preview, preset style instructions and your own API key directly to Alibaba Cloud Model Studio in Beijing. It sends no screen images or microphone recordings to that voice API. Skydive sharing still applies separately. |
| Notifications and locked use | Showing the session notification is separate from reading other apps' notifications. Leave notification access, notification summaries and lock-screen operation off unless needed. Opting into summaries can send up to ten recent notifications at the start of a virtual session. |
| Other routes | Bluetooth headset support, local TV control and the optional Portal route have separate setup. You can leave them unused for the main-screen workflow. |

The client stores sign-in secrets locally using an Android Keystore key. This protection does not conceal personal information visible in shared frames. End the session before switching to private chats, banking, trading, health records, passwords or verification codes. If recording a demo, use synthetic data and hide notifications first.

### How assisted input works

An eligible single insertion containing Han characters on the Shizuku main display goes through the [accessibility input service](android/app/src/main/java/io/github/colonelpanic8/freefall/control/WongPilotInputService.kt). [MainIme](android/app/src/main/java/io/github/colonelpanic8/freefall/control/MainIme.kt) checks the active window, field, selection and nearby text before attempting one commit. It refuses fields marked as passwords, incompatible types and active composition. It checks the result through the editor without automatically repeating an uncertain commit. This input path does not use the clipboard or replace your default keyboard.

An app can mislabel a field. A model can split one request into several actions. A verified insertion does not establish who will receive the draft. Check the actual screen.

## Stop and revoke access

1. Tap the red stop control or **结束会话** in WongPilot or its notification. Confirm that the session ended. Returning to WongPilot can merely pause sharing.
2. Disable **WongPilot 独立控制** and **WongPilot 辅助输入** under Android Accessibility. Revoke WongPilot in Shizuku's authorized apps. Stop Shizuku if no other tool depends on it.
3. Restore your previous default digital assistant if you changed it. Revoke microphone, overlay and notification access separately in Android Settings. Turn off debugging or forget pairings when no longer needed.
4. Sign out with **退出登录** in WongPilot if you are done using the account on this device. Never share login or pairing codes.
5. If you enabled cloud speech, separately select **语音与费用 → 删除密钥并关闭云端语音**. Signing out of ChatGPT leaves the independent voice key in place. Removing it from the phone does not revoke it at the provider. Use a dedicated restricted key or a short-lived token, and revoke persistent keys in the provider console when done.

## Report privately

Do not post real chats, recordings, raw session logs, account data, device codes, tokens or signing material in an issue. For a security concern, contact the maintainer through the [profile contact link](https://github.com/lucianwongfm) with a short, redacted description. For ordinary bugs, share a minimal reproduction with a blank note or Calculator.

## 中文说明

**只在自己有权操作的手机上使用，并全程留意屏幕。** 没有按应用限制操作的白名单，也没有保证在发送、发布、删除或购买前强制确认的机制。虚拟屏中的应用可能使用你手机上已有的账号和数据。请勿让助手办理敏感事项。

- **在线会话**会将共享画面、开启的麦克风音频、请求、自定义指令和操作结果等传给 Skydive。登录凭据由 Android Keystore 密钥在本机加密保存。屏幕内容仍可能外发。避免共享聊天记录、金融账户、医疗信息、密码和验证码。录制演示先隐藏通知并使用模拟内容。
- **Shizuku** 可让获授权的应用截取画面、点击、滑动和输入。只在自己控制的设备上配对，不要分享配对码和登录码。
- **5.7 的独立控制**需要另行授权。它能截取主屏、获取窗口信息、执行手势。仅在你主动发起的独立主屏会话中使用，画面会发给 Skydive。切回增强模式不会自动撤销系统授权。
- **辅助输入**能读取光标或选区附近的文字并编辑当前输入框。授权会持续到你关闭它。它未申请读取无障碍窗口树，独立的屏幕共享仍可看到画面。支持的主屏中文输入会检查窗口、输入框和文字，尝试整句写入一次后核对。遇到密码类型、选词未结束等情况会拒绝。此路径无需剪贴板或改默认键盘。控件可能标记有误，模型也可能拆分指令，仍需核对草稿和收件人。
- **徐小俏语音**默认关闭。启用后，语音接口会把待朗读的回复或试听句、风格指令和鉴权密钥直接发往阿里云百炼北京区。回复可能包含微信、邮件等私人内容。这个语音接口不接收屏幕图像和麦克风录音，原有的 Skydive 共享规则仍适用。建议使用独立受限密钥或临时密钥。退出 ChatGPT 后密钥仍在本机，需另行点击「语音与费用 → 删除密钥并关闭云端语音」。要使长期密钥失效，还需前往百炼控制台撤销。
- **通知和锁屏**。显示会话通知与读取其他应用通知是两种权限。默认建议关闭通知读取、通知摘要和锁屏操作。主动开启通知摘要后，虚拟屏会话开始时可能发送最近最多十条通知。悬浮窗和语音播报可能让旁人看到或听到回复。
- **结束与撤销**。点红色停止按钮，或从应用、通知中点「结束会话」，确认已结束。单纯切回首页可能只是暂停。然后在系统无障碍设置关闭独立控制和辅助输入，在 Shizuku 撤销 WongPilot 授权。按需恢复原默认助理，收回麦克风、悬浮窗和通知使用权。不再使用调试时关闭调试或取消配对，必要时在应用内「退出登录」。
- **反馈**。普通问题请用空白便签或计算器复现。安全问题请通过[主页联系方式](https://github.com/lucianwongfm)私下说明，公开 Issue 不要上传真实聊天、录屏、原始日志、账号、密钥或验证码。
