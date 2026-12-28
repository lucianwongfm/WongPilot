# Build WongPilot

[Home](README.md) · [安装指南](android/SETUP.zh-CN.md) · [License](LICENSE)

This repository contains the standalone Android client. The original Freefall desktop and Linux tools live [upstream](https://github.com/colonelpanic8/freefall/tree/v0.18.1). You do not need a ChatGPT session, device credentials or a release key to run the local JVM tests.

## Toolchain used for 5.6 and 5.7

- JDK 21, targeting JVM 17
- Android SDK Platform `android-37.1` and Build Tools `37.0.0`
- Gradle 9.9.4, Android Gradle Plugin 9.5.3 and Kotlin 2.5.0. See the [version catalog](android/gradle/libs.versions.toml) and [wrapper](android/gradle/wrapper/gradle-wrapper.properties).

Set `JAVA_HOME` and `ANDROID_HOME` to the installed JDK and SDK. The wrapper and Maven dependencies need network access on the first build. With cached dependencies, Gradle also supports `--offline`.

```sh
git clone https://github.com/lucianwongfm/WongPilot.git
cd WongPilot/android
./gradlew :app:testDebugUnitTest :app:ktlintCheck :app:lintDebug :app:assembleDebug
```

On Windows, use `gradlew.bat`. The debug APK is in `app/build/outputs/apk/debug/`. Its application ID ends in `.debug`, so its login and permissions are separate. Voice tests use simulated responses and require no Model Studio key. Keep all personal credentials out of test fixtures.

## Release identity

The 5.7 release keeps application ID `io.github.colonelpanic8.freefall.taptest` for upgrades from earlier WongPilot test builds. A matching signing key is required for an in-place update. The upstream Freefall package and this package have separate settings.

For your own release use `./gradlew :app:assembleRelease`. The [signing block](android/app/build.gradle.kts) supports `ANDROID_KEYSTORE_FILE`, `ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD`. Supply all four privately to sign your own package. Keep keys and passwords outside the repository. A separately signed build cannot update the distributed APK. For independent distribution use a unique application ID, your own branding and signing identity, and keep upstream attribution and dependency notices.

## 中文构建说明

本仓库只包含安卓工程。准备 JDK 21、Android SDK 平台 `android-37.1` 和构建工具 `37.0.0`，设置环境变量后执行上面的命令。首次构建需要下载依赖。单元测试无需登录、连接真机或提供发布签名。调试版带 `.debug` 后缀，授权和登录独立。私钥与密码不要放进 Git。若要自行分发，请独立命名、签名，保留上游版权及相关依赖声明。
