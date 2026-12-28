# Set up WongPilot 5.7 on your main screen

[English overview](../README.md) · [简体中文](SETUP.zh-CN.md) · [Permissions and data](../SECURITY.md)

For everyday use on an unlocked **Android 13+** phone, choose [Independent mode](#independent-mode). After a restart, unlock the phone and let Android reconnect the service. You can leave wireless debugging off. Skydive still needs internet access and an eligible ChatGPT account. The labels below match the Chinese interface.

## 1. Get the right package

Download [WongPilot-0.18.1-5.7.apk](https://github.com/lucianwongfm/WongPilot/releases/download/v5.7/WongPilot-0.18.1-5.7.apk) from the [5.7 release](https://github.com/lucianwongfm/WongPilot/releases/tag/v5.7). Verify the file against [SHA256SUMS.txt](https://github.com/lucianwongfm/WongPilot/releases/download/v5.7/SHA256SUMS.txt) and check the [signing certificate](../CHANGELOG.md). The source archives are for developers.

If you have the official 5.6 APK, choose **Update** to keep your settings. If Android reports a signature conflict, cancel and check the source. Uninstalling or clearing storage removes local settings. Revoke any temporary installer permission afterwards.

Tap **用设备码登录** (sign in with a device code) if needed. Complete your own request on the official login page and keep the code private. Select **此手机** (this phone) if shown.

## Independent mode

**Switch once after upgrading.** The default is still **增强模式** (Enhanced mode). End any active session, open **⚙ → 屏幕控制** (screen control) and select **无障碍独立模式**. WongPilot remembers your choice.

1. Tap **无障碍设置**. In Android **Accessibility → Installed apps**, review and enable **WongPilot 独立控制**. Enable the service itself, even if a shortcut already exists.
2. Return to WongPilot. Check for **已连接** (connected). For typing, also enable **WongPilot 辅助输入** as described in [step 4](#4-enable-mixed-chinese-and-numeric-input). [If Android blocks a switch](#restricted-settings)
3. On the home screen enable **实时麦克风** (live microphone) and allow microphone access for voice commands. Continue to [step 5](#5-start-and-stop-a-test). Skip Shizuku setup.

Independent control can capture the main screen, inspect the focused window and perform gestures. During an active session, screen images and enabled microphone audio go to Skydive. Keep sensitive screens closed. Unlocking after a reboot does not start a session. Android screenshot timing can slow repeated actions.

## Enhanced mode

End the session and choose **⚙ → 屏幕控制 → 增强模式** to restore Shizuku, Portal and your virtual display preferences. Use Shizuku for virtual display and supported lock-screen workflows. Switching modes leaves Android accessibility permissions in place. You can revoke each service in Android settings.

## 2. Start Shizuku and grant access

**Enhanced mode with Shizuku only.**

1. Install [Shizuku](https://shizuku.rikka.app/download/) from its project site. Use a trusted Wi-Fi network and allow pairing notifications. Follow the [official wireless setup](https://shizuku.rikka.app/guide/setup/).
2. On Samsung, Developer options are normally revealed by tapping **Settings → About phone → Software information → Build number** seven times. Under Developer options, follow the debugging prerequisites shown in Shizuku. Open **Wireless debugging**.
3. Start **Pairing** in Shizuku. In Android's wireless debugging page, choose **Pair device with pairing code**. Enter that code only in Shizuku's pairing notification on this phone. Pair only your own device.
4. Return to Shizuku, tap **Start** and check that the service is running. Pairing alone does not start it.
5. In WongPilot, choose **授予 Shizuku 权限** and approve the request. Check **Authorized applications** in Shizuku for **WongPilot**. Only approve the build you trust.

Wireless startup generally has to be repeated after a reboot. A change of network alone is no reason to delete an existing pairing. Debugging grants significant control. When done, stop the service and disable debugging if you no longer need it.

## 3. Sign in and choose the physical display

For **Enhanced mode on the main screen**, sign in as in step 1, select **此手机** and enable **实时麦克风**. In **⚙ → 屏幕控制**, choose **优先用 Shizuku** and turn off **虚拟屏幕（实验性）**. Under **语音助手**, turn off **免提虚拟屏幕** as well. Leave lock-screen use and notification summaries off unless you need them.

## 4. Enable mixed Chinese and numeric input

For typing in **Independent mode** or mixed text with Shizuku on the main screen, enable **WongPilot 辅助输入** on Android 13+. It can read text around the cursor and edit the active field. Review [permissions](../SECURITY.md) first.

1. Tap **⚙ → 屏幕控制 → 无障碍设置** in the card for your mode.
2. In **Accessibility → Installed apps**, enable **WongPilot 辅助输入**. You can keep your usual keyboard. TalkBack is unnecessary.
3. Return to WongPilot and check for **已开启** (enabled). You can turn the service off in the same system menu. Independent control can still tap and swipe without it.

### Restricted settings

If Android refuses access, verify the APK source first. Follow [Google’s per-app instructions](https://support.google.com/android/answer/12623953?hl=en). Go to **Settings → Apps → WongPilot → ⋮ → Allow restricted settings** and authenticate if asked. Return to **Accessibility** and enable the intended service. The first step only makes the switch available.

On some Samsung builds, tap the help link in the warning to see your device's path. If the option is missing or blocked by policy, leave it off. Keep system protections enabled.

## 5. Start and stop a test

To start over another app, select WongPilot in **语音助手 → 默认数字助理 → 选择** and use your phone's assistant gesture or button. This changes which assistant handles the shortcut. It does not add a wake word. To keep your current assistant, tap **共享主屏并聆听** in Independent mode or **共享屏幕** in Enhanced mode and return to the target app.

- **After reboot**. With Independent mode selected, restart and unlock the phone. Leave Shizuku stopped and wireless debugging off. Once Android reconnects, open Calculator, clear it, invoke the assistant and wait for **正在聆听**. Ask it to tap 7, 8 and 9 once each. Check for **789**. End the session and verify **无障碍独立模式** under **手机操作**.
- **Mixed input**. Focus a blank note. Start a new session and say “在当前输入框一次输入 12345上山打老虎，只留草稿，不要发送。” Check for exactly one copy. **输入文字 · 辅助输入已核对** confirms the local insertion only. Verify the recipient and any delivery yourself.
- **Stop sharing**. Use the red stop control or **结束会话**. Returning to WongPilot can just pause sharing. Allow notifications for a stop action or enable **Skydive 悬浮窗** for on-screen controls. End the session before opening anything private.

## Voice replies

For spoken replies while unlocked, select **设置 → 语音与费用 → 普通会话的语音播报 → 始终**. You can keep the system voice or opt into Xu Xiaoqiao (徐小俏). End screen sharing before entering a key. Go to **设置 → 语音与费用**, and turn on **徐小俏 · 云端语音**. Enter your [Beijing API key](https://bailian.console.aliyun.com/cn-beijing/model/settings/api-key). A blank workspace ID uses the public trial endpoint and still consumes quota. For a dedicated endpoint, enter just the workspace ID. Cloud speech sends the text to be read to Model Studio, including any personal information in the reply.

To use only free credits, first open **查看百炼免费额度** and find `qwen-audio-3.1-tts-flash`. Check that credits are available and the free-tier-only switch is active before you preview. Charges may apply otherwise.

Try **自动** and **自然**, then tap **保存并试听**. Check **最近播报** below the settings to see which voice played. Automatic mode selects a tone from keywords in the reply. Lock-screen replies, stop notices and replies over 400 UTF-16 units use system speech. So do replies whose first audio chunk times out. Interrupted audio is never replayed automatically.

Previews count toward usage. The default monthly budget is ¥10. Set it to zero to stop cloud synthesis. The device reserves estimated costs at [Beijing list prices](https://help.aliyun.com/zh/model-studio/model-pricing) before each request, then reconciles against the final usage event. Missing receipts keep the estimate in the local calendar month's total. Free credits and usage elsewhere are excluded. The bill can exceed this estimate. Check the [Model Studio quota page](https://bailian.console.aliyun.com/cn-beijing/costing-balance/free-quota) for `qwen-audio-3.1-tts-flash`, expiry and free-tier-only protection. See [privacy and revocation](../SECURITY.md).

## Troubleshooting

| Symptom | Next check |
| --- | --- |
| Independent control is disconnected after reboot | Unlock the phone and tap **重新检查**. If Android disabled the service, re-enable **WongPilot 独立控制**. If manual sharing works, check the default assistant, microphone permission and **实时麦克风**. |
| You see a grid of apps | End the virtual session. Select Independent mode or turn off **both** virtual display switches in step 3 and use the system assistant gesture or screen sharing. |
| Wi-Fi changed to mobile data | Check internet access. Only the Shizuku route needs Shizuku running and authorized. End the old session, start a fresh one on the stable network and inspect the current screen before issuing any new command. |
| Only digits appear | Check the cursor, service status and main-screen route. Check whether the model split the sentence into multiple actions. Inspect the draft and add only missing text. |
| Editor unavailable, changed or still composing | Finish any pending keyboard suggestion, switch from voice-message mode to text, then focus the intended field. Some custom editors do not expose a compatible connection. |
| **未派发** or **参考画面已过期** | This step was withheld. Earlier steps may have run. Inspect the current state before trying again. |
| **派发成功** or write unverified | Check what the target app actually did. Never repeat a send, post or entire draft on the strength of a status line. |
| Access denied or usage exhausted | Confirm the signed-in account can use Skydive and has quota left. Reinstalling does not create access. |

For [bug reports](https://github.com/lucianwongfm/WongPilot/issues), use a harmless example and include model, Android/ROM, app version, screen route, keyboard and the relevant action status. Remove names, codes, notifications and private text.
