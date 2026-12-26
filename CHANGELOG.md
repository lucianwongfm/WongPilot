# WongPilot 5.5

[Release files](https://github.com/lucianwongfm/WongPilot/releases/tag/v5.5) · [English setup](android/SETUP.md) · [中文安装指南](android/SETUP.zh-CN.md)

**Android version** `0.18.1-tap.5.5` · **Version code** `3011` · **Upstream** [Freefall v0.18.1](https://github.com/colonelpanic8/freefall/tree/v0.18.1/android)

- Adds optional Android 13+ accessibility input for a single Chinese or mixed Chinese and numeric draft on the main screen via Shizuku. Checks the current editor before writing and verifies its reply afterwards.
- Retains voice activation, consecutive taps, screen freshness checks, earlier typing paths and the optional virtual display. The new input service leaves your default keyboard alone.
- The maintainer reported normal operation on a Samsung Galaxy S26 Ultra (SM-S9480) with Android 17 and One UI 9.0. Automated checks covered 338 JVM tests, ktlint, Android debug lint, debug assembly and APK signature and alignment checks. Custom editors and other phones still need verification.

**中文**　新增可选的主屏无障碍辅助输入，用于一次写入含有汉字的中文或数字混合草稿。保留已有唤醒、连续点击、画面校验、原输入方式和虚拟屏功能。三星 Galaxy S26 Ultra 实机反馈正常，其他机型和定制输入控件仍需实测。

## Verify the download · 校验下载

| File | Value |
| --- | --- |
| APK | `WongPilot-0.18.1-5.5.apk` (59,188,065 bytes) |
| SHA-256 | `ba3813d89aed80927b5832d42fa9be69431852e875a13227208e10a005d6ac35` |
| Signing certificate SHA-256 | `f9f16556214777c74c12ca0593e6710d9411fcc0c1a0db59f1d6274a5f22184a` |
| Signing certificate name | `CN=Freefall Tap Test Local` |

The certificate name comes from the earlier test builds. This is a self-signed community release. On macOS run `shasum -a 256 WongPilot-0.18.1-5.5.apk`, on Linux run `sha256sum WongPilot-0.18.1-5.5.apk`, or on Windows use `Get-FileHash .\WongPilot-0.18.1-5.5.apk -Algorithm SHA256`. With Android Build Tools, run `apksigner verify --print-certs WongPilot-0.18.1-5.5.apk`. Stop if a fingerprint differs.

本版本沿用早期测试版的自签名证书。上表分别列出安装包摘要和签名证书指纹。两者含义不同，请逐项核对。任何一项不符都请停止安装。
