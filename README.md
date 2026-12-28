[![WongPilot brings Skydive to Android. A sunset photo with a sailboat becomes a WeChat Moments draft.](branding/wongpilot.svg)](https://github.com/lucianwongfm/WongPilot/releases/tag/v5.7)

# WongPilot by [Lucian Wong](https://github.com/lucianwongfm)

**WongPilot brings Skydive to your Android phone.** Tell it what you want to get done. It reads the screen, chooses the next step and works across the apps you already use.

**[Download the 5.7 APK](https://github.com/lucianwongfm/WongPilot/releases/download/v5.7/WongPilot-0.18.1-5.7.apk)**　·　[Setup guide](android/SETUP.md)　·　[简体中文](README.zh-CN.md)　·　[Privacy & permissions](SECURITY.md)　·　[Release files](https://github.com/lucianwongfm/WongPilot/releases/tag/v5.7)

**New in 5.7** · On Android 13+, [Independent mode](android/SETUP.md#independent-mode) lets you control your unlocked phone without Shizuku or wireless debugging. After a reboot, unlock the phone, let Android reconnect the service and wake WongPilot as usual.

> “Find the sunset photo I took yesterday, the one with a sailboat. Write a one-line caption for WeChat Moments and show me the draft.”

Several shots might have the same orange sky. The sailboat is the clue. Skydive can open the gallery, compare the photos and pick the one that matches. It can then open WeChat, attach that photo and write a caption. I can see the photo and the words together before deciding whether to post.

**Skydive interprets your request. WongPilot lets it see and operate the phone.** As the screen changes, Skydive can check what happened and adjust its next tap, swipe or text entry. If it opens the wrong photo, for example, it can go back and look again.

## What I use it for

| Task | What I ask it to do |
| --- | --- |
| **Read stock charts and draw lines** | Open my market app, find a stock on my watchlist and switch to the daily chart. Use the app’s drawing tool to connect the last two lows and show me which points it picked. |
| **Post to WeChat Moments** | Pick a photo that fits my description, write a short caption in my tone and prepare the post. I check the picture, wording and audience before asking it to publish. |
| **Send WeChat messages** | Find a contact, distinguish between similar names and draft a reply that fits the conversation. I check the recipient and wording before asking it to send. |
| **Find photos** | Look through a group of similar shots by date and visual details. “Find the one where everyone is looking at the camera.” |
| **Catch up on email** | Find the latest message in a thread, compare it with the earlier replies and tell me what changed, what is due and who needs an answer. |
| **Research on the web** | Open a browser, compare two product pages and tell me which differences matter for the way I plan to use them. |

These are examples from my workflow. Results depend on what the app shows, which tools it offers and what Skydive can recognize. A chart annotation is for review. Keep order entry and account management manual.

> [!IMPORTANT]
> Skydive receives the shared screen and enabled microphone audio. It can act in apps you are signed into. **There is no per-app allowlist or guaranteed pause before sending or publishing.** Stay present, check the actual screen and keep sensitive messages, credentials, payments and trading accounts out of view. [How to stop and revoke access](SECURITY.md)

WongPilot connects to Skydive through your ChatGPT account. The app interface is primarily Simplified Chinese. The [English guide](android/SETUP.md) includes the Chinese button labels and two first-run checks you can do in a blank note and Calculator.

## Voice replies and cost controls

When I ask “Did you find the photo?”, I want to hear the answer while I look at the pictures. **Xu Xiaoqiao (徐小俏)** can read a reply in a warm, calm or upbeat voice. Auto picks a tone from the words in the reply. You can preview the same line at three levels of expression.

Cloud speech starts **off**. Enabling it sends the text to be read to Alibaba Cloud Model Studio in Beijing using your own key. Previews count toward usage. The app estimates daily and monthly costs and checks a local budget before each request. [Set up the voice and review costs](android/SETUP.md#voice-replies) · [What leaves the phone](SECURITY.md)

## Will it run on my phone?

My phone is a [Samsung Galaxy S26 Ultra (SM-S9480)](https://www.samsung.com/hk/support/model/SM-S9480LBITGY/) running **Android 17 / One UI 9.0**. Other devices and Android variants may handle accessibility permissions and background services differently.

| Capability | Requirement |
| --- | --- |
| Install the APK | Android 7.0 (API 24) or later. The APK includes ARM64, ARMv7, x86 and x86-64 libraries. |
| Independent mode | **Android 13 (API 33) or later**, an unlocked main screen and the **WongPilot 独立控制** accessibility service. |
| Control the main screen via Shizuku | Android 11 (API 30) or later, Shizuku running and WongPilot authorized. |
| Enter Chinese and numbers together | Android 13+ in either main-screen mode, **WongPilot 辅助输入** enabled and a compatible text editor. |
| Speak and share a screen | A working microphone, H.264 screen encoding, a stable internet connection and a ChatGPT account with Skydive access and available usage. |
| Storage and memory | APK download is about 56.5 MiB. Leave extra space for installation. No measured minimum RAM or specific chipset requirement. |

On Huawei, Honor and other phones, check that the system supports Android APKs, the required Android APIs and the services you want to enable.

## Set up main-screen voice control

1. Sign in with **用设备码登录**. Select **此手机** (this phone), grant microphone access and turn on **实时麦克风**.
2. Open **⚙ → 屏幕控制 → 无障碍独立模式**. Enhanced mode stays selected until you switch. WongPilot remembers your choice.
3. Tap **无障碍设置** and review the permissions. Enable **WongPilot 独立控制** for screen capture, window checks and gestures. For typing, also enable **WongPilot 辅助输入** so it can read and edit the active field. Keep your usual keyboard. You don’t need TalkBack. [If Android blocks the switch](android/SETUP.md#restricted-settings)
4. Tap **共享主屏并聆听**, or set WongPilot as your default digital assistant and use your usual assistant gesture. Speak when you see **正在聆听**. Tap the red stop button when done.

**After a restart**, look for **已连接** (connected) in WongPilot. If Android disabled a service, re-enable it in Accessibility. Independent mode needs internet access for Skydive. Screen capture limits may slow repeated taps.

**For a virtual display or lock-screen use**, end your session, switch to **增强模式** (Enhanced mode) and [start Shizuku](https://shizuku.rikka.app/guide/setup/). Your previous Shizuku, Portal and virtual display preferences are preserved.

[Full first-run walkthrough, Samsung permissions and troubleshooting →](android/SETUP.md)

## What I changed in WongPilot

- **Main-screen sessions.** Voice activation can return you to the app in front of you. Actions use refreshed screen references, including after sleep. Stale commands are discarded.
- **Consecutive taps.** Action history distinguishes an input being dispatched from seeing the expected result. You can inspect timing, rejected actions and dependencies in **手机操作**.
- **Chinese drafts.** On eligible fields, one command containing Han characters can submit the entire string through Android’s input connection. The client checks the surrounding text and cursor. If the outcome is uncertain, inspect the draft before retrying.

## Source and credits

[Build from source](BUILDING.md) · [5.7 notes and checksums](CHANGELOG.md) · [Report a reproducible issue](https://github.com/lucianwongfm/WongPilot/issues)

Based on Ivan Malison’s [Freefall v0.18.1 for Android](https://github.com/colonelpanic8/freefall/tree/v0.18.1/android). [MIT license](LICENSE) · [Third-party notices](THIRD_PARTY_NOTICES.md)

WongPilot is an independent community project. It has no affiliation with or endorsement from OpenAI, Samsung, Tencent or the upstream maintainers. The provider controls Skydive access, availability and terms.
