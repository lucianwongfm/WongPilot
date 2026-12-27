# Set up WongPilot on your main screen

[English overview](../README.md) · [简体中文](SETUP.zh-CN.md) · [Permissions and data](../SECURITY.md)

Use an unlocked phone running **Android 13 or later** for the complete 5.6 workflow. You need internet access and a ChatGPT account with access to Skydive. The labels below match the Chinese interface. This guide uses the physical display. No computer, root access or keyboard change is needed on a phone that supports Shizuku wireless startup.

## 1. Get the right package

Download **WongPilot-0.18.1-5.6.apk** from [v5.6](https://github.com/lucianwongfm/WongPilot/releases/tag/v5.6). The source archives are for developers. Check the [file digest and signing certificate](../CHANGELOG.md) before installing. The app icon has a gold W and a light arrow.

Existing 5.5 users can choose **Update**. If Android reports a signature conflict, cancel and check the source. Uninstalling or clearing storage removes local settings. Never turn off device-wide protection to make an installation work. If you granted temporary installer permission, remove it afterwards.

## 2. Start Shizuku and grant access

1. Install [Shizuku](https://shizuku.rikka.app/download/) from its project site. Use a trusted Wi-Fi network and allow pairing notifications. Follow the [official wireless setup](https://shizuku.rikka.app/guide/setup/).
2. On Samsung, Developer options are normally revealed by tapping **Settings → About phone → Software information → Build number** seven times. Under Developer options, follow the debugging prerequisites shown in Shizuku. Open **Wireless debugging**.
3. Start **Pairing** in Shizuku. In Android's wireless debugging page, choose **Pair device with pairing code**. Enter that code only in Shizuku's pairing notification on this phone. Pair only your own device.
4. Return to Shizuku, tap **Start** and check that the service is running. Pairing alone does not start it.
5. In WongPilot, choose **授予 Shizuku 权限** and approve the request. Check **Authorized applications** in Shizuku for **WongPilot**. Only approve the build you trust.

Wireless startup generally has to be repeated after a reboot. A change of network alone is no reason to delete an existing pairing. Debugging grants significant control. When done, stop the service and disable debugging if you no longer need it.

## 3. Sign in and choose the physical display

- On the home screen, tap **用设备码登录** (sign in with a device code). Complete your own request on the official login page and return to the app. Keep the code private. If you used the copy code control, clear it from clipboard history.
- Select **此手机** (this phone), if shown. Allow microphone access for voice and switch on **实时麦克风** (live microphone). Allow notifications to keep the session stop action available.
- In the gear menu under **屏幕控制** (screen control), select **优先用 Shizuku** (prefer Shizuku). Turn **虚拟屏幕（实验性）** (experimental virtual display) **off**.
- Under **语音助手** (voice assistant), turn **免提虚拟屏幕** (hands-free virtual display) **off** as well. It defaults to on for a fresh install. Leave lock-screen use and notification summaries off. For spoken replies while unlocked, choose **普通会话的语音播报 → 始终**.
- To show an on-screen stop button, enable the floating control under **Skydive 悬浮窗** and approve display over other apps. You can stop from the app or its notification without an overlay.

## 4. Enable mixed Chinese and numeric input

This optional service can read and edit the focused text field. Review [what it can access](../SECURITY.md) before enabling it.

1. Open **WongPilot → ⚙ → 屏幕控制 → WongPilot 辅助输入 → 无障碍设置**.
2. In Android **Accessibility → Installed apps**, select **WongPilot 辅助输入** and review the prompt. If you accept, enable the service itself. A shortcut alone is insufficient.
3. Return to WongPilot. The card should show **已开启** (enabled). Your usual keyboard stays selected. Disable this service in the same system menu at any time. Without it, earlier input methods remain available, with mixed-text limitations.

### Restricted settings

If Android refuses access and you have verified the APK, follow [Google’s per-app instructions](https://support.google.com/android/answer/12623953?hl=en). Go to **Settings → Apps → WongPilot → ⋮ → Allow restricted settings** and authenticate if asked. Then **return to Accessibility** and enable the service. The first step only makes the switch available.

On some Samsung builds, tap the help link in the warning to see your device's path. If the option is missing or blocked by policy, leave it off. Keep system protections enabled.

## 5. Start and stop a test

Open a blank note with no personal data. To invoke WongPilot directly over the note, set **语音助手 → 默认数字助理** to WongPilot and use your phone's configured assistant gesture or button. This changes which assistant handles the shortcut. It does not create a new wake word. Alternatively, start **共享屏幕** (or **开始聆听** on some devices) from WongPilot and return to the note. **虚拟屏助手** opens the separate display.

Wait for **正在聆听**. Say “在当前输入框一次输入 12345上山打老虎，只留草稿，不要发送。” Check for exactly one copy. End the session with the red stop button or **结束会话** and inspect **手机操作**. The line **输入文字 · 辅助输入已核对** means the editor reported the expected local insertion. It cannot verify a recipient or delivery.

If you want to try taps too, clear Calculator, start a new session and ask it to tap **7**, **8**, **9** in order. Check for **789**. End the session before switching to anything private.

## Voice replies

Xu Xiaoqiao (徐小俏) is optional. You can keep using your system voice. End screen sharing before entering a key. Go to **设置 → 语音与费用**, turn on **徐小俏 · 云端语音**, and choose **始终** for main-screen replies. Enter your [Beijing API key](https://bailian.console.aliyun.com/cn-beijing/model/settings/api-key). A blank workspace ID uses the public trial endpoint and still consumes quota. For a dedicated endpoint, enter just the workspace ID. Cloud speech sends the text to be read to Model Studio, including any personal information in the reply.

To use only free credits, first open **查看百炼免费额度** and find `qwen-audio-3.1-tts-flash`. Check that credits are available and the free-tier-only switch is active before you preview. Charges may apply otherwise.

Try **自动** and **自然**, then tap **保存并试听**. Check **最近播报** below the settings to see which voice played. Automatic mode selects a tone from keywords in the reply. Lock-screen replies, stop notices and replies over 400 UTF-16 units use system speech. So do replies whose first audio chunk times out. Interrupted audio is never replayed automatically.

Previews count toward usage. The default monthly budget is ¥10. Set it to zero to stop cloud synthesis. The device reserves estimated costs at [Beijing list prices](https://help.aliyun.com/zh/model-studio/model-pricing) before each request, then reconciles against the final usage event. Missing receipts keep the estimate in the local calendar month's total. Free credits and usage elsewhere are excluded. The bill can exceed this estimate. Check the [Model Studio quota page](https://bailian.console.aliyun.com/cn-beijing/costing-balance/free-quota) for `qwen-audio-3.1-tts-flash`, expiry and free-tier-only protection. See [privacy and revocation](../SECURITY.md).

## Troubleshooting

| Symptom | Next check |
| --- | --- |
| You see a grid of apps | End the virtual session. Turn off **both** virtual display switches in step 3 and use the system assistant gesture or screen sharing. |
| Wi-Fi changed to mobile data | Check internet access, Shizuku's running status and WongPilot's authorization separately. End the old session, start a fresh one on the stable network and inspect the current screen before issuing any new command. |
| Only digits appear | Check the cursor, service status and main-screen route. Check whether the model split the sentence into multiple actions. Inspect the draft and add only missing text. |
| Editor unavailable, changed or still composing | Finish any pending keyboard suggestion, switch from voice-message mode to text, then focus the intended field. Some custom editors do not expose a compatible connection. |
| **未派发** or **参考画面已过期** | This step was withheld. Earlier steps may have run. Inspect the current state before trying again. |
| **派发成功** or write unverified | Check what the target app actually did. Never repeat a send, post or entire draft on the strength of a status line. |
| Access denied or usage exhausted | Confirm the signed-in account can use Skydive and has quota left. Reinstalling does not create access. |

For [bug reports](https://github.com/lucianwongfm/WongPilot/issues), use a harmless example and include model, Android/ROM, app version, screen route, keyboard and the relevant action status. Remove names, codes, notifications and private text.
