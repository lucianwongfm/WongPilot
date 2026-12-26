[![WongPilot 5.5 安卓语音控制，示例草稿为 12345上山打老虎](branding/wongpilot.svg)](https://github.com/lucianwongfm/WongPilot/releases/tag/v5.5)

# WongPilot 安卓语音助手

**[下载 5.5 安装包](https://github.com/lucianwongfm/WongPilot/releases/download/v5.5/WongPilot-0.18.1-5.5.apk)**　·　[安装与故障排查](android/SETUP.zh-CN.md)　·　[English](README.md)　·　[隐私与权限](SECURITY.md#中文说明)　·　[发布页](https://github.com/lucianwongfm/WongPilot/releases/tag/v5.5)

我让手机打一句「**12345上山打老虎**」，结果它只打出了「**12345**」。

后来，这句儿歌就成了我每次改完都要试的口令。我想要的很简单，手机停在哪个应用里，我说一句，它就能在眼前的输入框把整句话打完，平时还用我自己的键盘。5.5 为此加了一个可选的无障碍辅助输入服务。

我在 Ivan Malison 的 [Freefall 安卓客户端](https://github.com/colonelpanic8/freefall/tree/v0.18.1/android) 基础上做了 WongPilot。它通过你的 ChatGPT 账号连接 Skydive，应用界面以简体中文为主。

> [!IMPORTANT]
> 在线会话会把共享画面和开启的麦克风音频传给 Skydive，助手可以操作已经登录的应用。**当前没有应用白名单。** 避开私人聊天、密码、验证码、支付和交易页面。请留在屏幕前，核对收件人和草稿后再自行发送。[如何停止和撤销授权](SECURITY.md#中文说明)

## 先试两句

| 准备 | 说出指令 | 检查结果 |
| --- | --- | --- |
| 计算器清零 | “依次点数字七、八、九，每个按钮实际点一次。” | 屏幕应显示 **789**。 |
| 打开空白便签，看到光标 | “在这里一次输入 12345上山打老虎，只留草稿，不要发送。” | 应完整出现一次 **12345上山打老虎**，中间没有空格。 |

先用空白便签。要测微信，可以自己打开「文件传输助手」，确认当前画面没有私人内容。口令里的「不要发送」只能表达你的要求，应用没有强制拦截发送的开关。

## 手机配置

我用的是[三星 Galaxy S26 Ultra（SM-S9480）](https://www.samsung.com/hk/support/model/SM-S9480LBITGY/)，系统为 **Android 17 / One UI 9.0**。5.5 在这台手机上通过 Shizuku 操作主屏，并开启了辅助输入。其他机型和系统版本仍需实测。

| 想做什么 | 需要什么 |
| --- | --- |
| 安装 APK | Android 7.0（API 24）起。包含 ARM64、ARMv7、x86、x86-64 原生库。 |
| 用 Shizuku 操作主屏 | Android 11（API 30）起。Shizuku 已运行，且单独授权给 WongPilot。 |
| 使用 5.5 中文和数字混输 | **Android 13（API 33）起**，通过 Shizuku 操作主屏，开启辅助输入，输入框支持系统输入连接。 |
| 语音和共享画面 | 麦克风、可用的 H.264 屏幕编码器、稳定网络，以及有 Skydive 使用权限和剩余额度的 ChatGPT 账号。 |
| 存储和内存 | APK 约 56.5 MiB，安装时需额外空间。没有测出最低内存或指定芯片门槛。 |

想复现我的用法，建议直接从 **Android 13 及以上**开始。华为、荣耀等机型请先确认系统能安装 Android APK、支持相关安卓接口，并允许调试、后台服务和无障碍授权。仅凭品牌或系统版本名称无法判断兼容性。

## 按我的主屏设置使用

1. [安装并启动 Shizuku](https://shizuku.rikka.app/zh-hans/guide/setup/)，允许 WongPilot 连接。在 WongPilot 选择「用设备码登录」，完成 ChatGPT 登录并授权麦克风。
2. 选「此手机」。在「屏幕控制」里选「优先用 Shizuku」，关闭「虚拟屏幕（实验性）」。在「语音助手」里关闭「免提虚拟屏幕」，回首页打开「实时麦克风」。
3. 需要中文混输时，进入「屏幕控制 → WongPilot 辅助输入 → 无障碍设置」。仅在信任安装包时启用，返回确认显示「已开启」。[遇到系统拒绝授权怎么办](android/SETUP.zh-CN.md#受限设置)
4. 点「共享屏幕」，或把默认数字助理设为 WongPilot，再用手机原来的助理手势唤醒。出现「正在聆听」后说话。「虚拟屏助手」会另开一块屏幕。

[查看完整安装流程、三星权限说明和故障排查 →](android/SETUP.zh-CN.md)

## 我做了哪些改动

- **主屏唤醒**。可以回到眼前的应用操作。调整休眠后的画面时间校验，旧画面上的过期指令不直接重放。
- **连续点击**。在「手机操作」中能看到每一步的派发状态、耗时和拒绝原因。派发成功后，仍要看实际画面是否符合预期。
- **中文草稿**。符合条件时，把单条指令里的汉字和数字一起交给当前输入框，再检查光标和周边内容。若结果无法确认，先看已有草稿再决定是否补写。纯数字沿用原来的输入方式。

[源码构建](BUILDING.md) · [版本和校验值](CHANGELOG.md) · [反馈问题](https://github.com/lucianwongfm/WongPilot/issues)

[Lucian Wong](https://github.com/lucianwongfm) 基于 Ivan Malison 的 [Freefall v0.18.1](https://github.com/colonelpanic8/freefall/tree/v0.18.1/android) 独立修改。保留[上游 MIT 许可](LICENSE)和[第三方声明](THIRD_PARTY_NOTICES.md)。本项目由社区独立维护，与 OpenAI、三星、腾讯及上游维护者无官方隶属或背书关系。Skydive 的开放范围、使用额度和条款由服务提供方决定。
