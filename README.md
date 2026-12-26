[![WongPilot 5.5 — Voice control for Android. A draft reads 12345上山打老虎.](branding/wongpilot.svg)](https://github.com/lucianwongfm/WongPilot/releases/tag/v5.5)

# WongPilot for Android

**[Download the 5.5 APK](https://github.com/lucianwongfm/WongPilot/releases/download/v5.5/WongPilot-0.18.1-5.5.apk)**　·　[Setup guide](android/SETUP.md)　·　[简体中文](README.zh-CN.md)　·　[Privacy & permissions](SECURITY.md)　·　[Release files](https://github.com/lucianwongfm/WongPilot/releases/tag/v5.5)

I asked my phone to type **12345上山打老虎**. It got as far as **12345**.

That little nursery rhyme became my test for WongPilot. I wanted to speak one sentence, watch it appear in the app I was already using, and keep my usual keyboard. Version 5.5 adds an optional Android accessibility input service for exactly that.

WongPilot is my Android fork of [Ivan Malison’s Freefall](https://github.com/colonelpanic8/freefall/tree/v0.18.1/android). It connects to Skydive through your ChatGPT account. The **app interface is primarily Simplified Chinese**. The English guide includes the actual Chinese button labels.

> [!IMPORTANT]
> During a live session, Skydive receives the shared screen and enabled microphone audio and can act in apps you are signed into. **There is no per-app allowlist.** Keep private chats, credentials, payments and trading screens out of the session. Stay present and check drafts before sending. [How to stop and revoke access](SECURITY.md)

## Two things to try

| Start here | Say this | Check on your phone |
| --- | --- | --- |
| Calculator, cleared | “Tap 7, 8 and 9 in order. Tap each button once.” | The display should read **789**. |
| A blank note, cursor visible | “在这里一次输入 12345上山打老虎，只留草稿，不要发送。” | Look for **12345上山打老虎** exactly once, with no extra space. |

Start in a blank note. For a WeChat check, open **File Transfer Assistant** (文件传输助手) yourself and make sure the visible conversation contains no private information. The instruction to leave a draft is a request to the model. It cannot guarantee that nothing will be sent.

## Will it run on my phone?

I tested 5.5 on a [Samsung Galaxy S26 Ultra (SM-S9480)](https://www.samsung.com/hk/support/model/SM-S9480LBITGY/) with **Android 17 / One UI 9.0**, using the **main display**, Shizuku and the optional input service. That is one working setup. Other models and ROMs are unverified.

| Capability | Requirement |
| --- | --- |
| Install the APK | Android 7.0 (API 24) or later. The APK includes ARM64, ARMv7, x86 and x86-64 libraries. |
| Control the main screen via Shizuku | Android 11 (API 30) or later, Shizuku running and WongPilot authorized. |
| Use the 5.5 Chinese + number input path | **Android 13 (API 33) or later**, Shizuku on the main screen, the optional service enabled and a compatible text editor. |
| Speak and share a screen | A working microphone, H.264 screen encoding, a stable internet connection and a ChatGPT account with Skydive access and available usage. |
| Storage and memory | APK download is about 56.5 MiB. Leave extra space for installation. No measured minimum RAM or specific chipset requirement. |

For this workflow, start with **Android 13+**. The APK installation floor alone does not establish feature support. Manufacturer restrictions on debugging, background services or accessibility can affect setup. Check the actual Android API and available settings on Huawei, Honor and other devices. Systems without Android APK support cannot run this build.

## Set up main-screen voice control

1. [Install and start Shizuku](https://shizuku.rikka.app/guide/setup/). Approve WongPilot when prompted. Sign in with **用设备码登录** and grant microphone access.
2. Select **此手机**. Under **屏幕控制**, choose **优先用 Shizuku** and turn off **虚拟屏幕（实验性）**. Under **语音助手**, turn off **免提虚拟屏幕**. Turn on **实时麦克风**.
3. For mixed Chinese text, open **屏幕控制 → WongPilot 辅助输入 → 无障碍设置**. Enable the service only if you trust the APK. Check that WongPilot shows **已开启**. [If Android blocks the switch](android/SETUP.md#restricted-settings)
4. Tap **共享屏幕** or select WongPilot as your default digital assistant and use the system assistant gesture. Wait for **正在聆听**. The **虚拟屏助手** button starts a separate display.

[Full first-run walkthrough, Samsung permissions and troubleshooting →](android/SETUP.md)

## What changed from Freefall

- **Main-screen sessions.** Voice activation can return you to the app in front of you. Actions use refreshed screen references, including after sleep. Stale commands are discarded.
- **Consecutive taps.** Action history distinguishes an input being dispatched from seeing the expected result. You can inspect timing, rejected actions and dependencies in **手机操作**.
- **Chinese drafts.** On eligible fields, one command containing Han characters can submit the entire string through Android’s input connection. The client checks the surrounding text and cursor. If the outcome is uncertain, inspect the draft before retrying. Numeric-only commands keep their existing path.

## Source and credits

[Build from source](BUILDING.md) · [5.5 notes and checksums](CHANGELOG.md) · [Report a reproducible issue](https://github.com/lucianwongfm/WongPilot/issues)

Independent community project by [Lucian Wong](https://github.com/lucianwongfm), based on [Freefall v0.18.1](https://github.com/colonelpanic8/freefall/tree/v0.18.1/android) by Ivan Malison. [MIT license](LICENSE) · [Third-party notices](THIRD_PARTY_NOTICES.md). No affiliation with or endorsement by OpenAI, Samsung, Tencent or the upstream maintainers. Skydive access, availability and terms are controlled by the service provider.
