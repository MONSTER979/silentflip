# 静音开关 Mute Switch

一个桌面图标，点一下把手机切到静音，再点一下恢复原音量。图标会跟着状态变。
像 iPhone 侧边的物理拨片，只不过它在桌面上。

| 状态 | 图标 | 名字 |
|---|---|---|
| 有声 | 白喇叭 + 绿色声波 | 静音开关 |
| 已静音 | 灰喇叭 + 红色叉 | 已静音 |

## 功能

- **一键静音**：勿扰切到「完全静默」+ 所有音量流压到最小值 + 关来电振动
- **一键恢复**：按静音前逐条备份的值还原，包括振动与勿扰状态
- **图标联动**：用两个 `activity-alias` 切换桌面图标与名称
- **快捷磁贴**：下拉面板里也有「静音」磁贴，状态与桌面图标同步
- **不需要 root**，不需要无障碍，不需要 Shizuku

## 为什么要「勿扰权限」

Android 15/16 上第三方应用已经改不了媒体音量：`setStreamVolume(MUSIC, 0)` 被系统静默忽略，
逐级 `adjustStreamVolume(ADJUST_LOWER)` 也一样（本项目在 vivo V2548A / Android 16 上实测，
日志里是 `s3 60->60 blocked`）。铃声、闹钟、通知还能改，媒体不行。

所以媒体静音只能靠把勿扰切到 `INTERRUPTION_FILTER_NONE`，这需要用户授予「勿扰访问权限」。

另外：Android 13+ 的应用如果没授予 `POST_NOTIFICATIONS`，在某些 ROM 上根本不会出现在
「勿扰权限」列表里 —— 本项目首次点击会先申请通知权限，就是为了这个。

## 首次使用（一次性两步）

1. 点图标 → 系统问「允许通知」→ 允许
2. 再点图标 → 自动跳到「勿扰权限」列表 → 找到「静音开关」打开 → 返回

之后每次点图标都是直接切换，不再有任何弹窗。

## 构建

需要 JDK 17+ 和 Android SDK（`platforms;android-34`、`build-tools;34.0.0`）。
不用 Gradle，直接走 `aapt2 → javac → d8 → zipalign → apksigner`：

```sh
export ANDROID_HOME=/path/to/android-sdk
./build.sh          # 产物在 build/MuteSwitch.apk
```

- 首次构建会自动生成本地调试签名 `debug.keystore`（已在 `.gitignore` 里，不会进仓库）
- 要发布正式版就设置 `KEYSTORE` / `KS_PASS` / `KEY_ALIAS` / `KEY_PASS` 环境变量
- 在非 x86_64 机器上（Termux、proot 等）官方 build-tools 的二进制跑不了，需要额外设置
  `R8_JAR` 指向 [r8.jar](https://maven.google.com/web/index.html#com.android.tools:r8)

也可以让 GitHub Actions 构建：推送后在 Actions 页面的 Artifacts 里下载 APK。

## 安装

```sh
adb install -r build/MuteSwitch.apk
```

或把 APK 拷到手机上点击安装。

## 已知限制

- `STREAM_BLUETOOTH_SCO`、`STREAM_VOICE_CALL` 的系统下限是 1 不是 0，压不到绝对静音
- 若勿扰被其他应用或系统开关关掉，图标状态会不同步；再点一次会走「恢复」，属正常
- 静音生效依赖勿扰处于「完全静默」，如果系统把勿扰改回「仅优先」，媒体会重新有声音
- 目前只在 vivo V2548A / Android 16 上完整验证过，其他 ROM 行为可能不同

## 代码结构

```
AndroidManifest.xml              两个 activity-alias + QS 磁贴声明
src/com/dsh/mute/MuteCore.java   静音/恢复/图标切换的全部逻辑
src/com/dsh/mute/MainActivity.java  点图标 → 切换 → 退出
src/com/dsh/mute/MuteTile.java   下拉快捷磁贴
res/                             自适应图标与磁贴图标
build.sh                         无 Gradle 构建脚本
```

运行日志写在 `/sdcard/Android/data/<包名>/files/log.txt`，每次切换记录策略状态和每条流的前后值，
排查时很有用。

## License

[MIT](LICENSE)

---

## English

A tiny Android app that turns your launcher icon into a mute switch: tap it to silence the phone,
tap again to restore. The icon itself switches between "on" and "muted".

On Android 15/16 third-party apps can no longer change the media volume (`setStreamVolume` is
silently ignored), so silencing the media stream goes through Do Not Disturb
(`INTERRUPTION_FILTER_NONE`), which requires the user to grant notification policy access once.
No root, no accessibility service, no Shizuku.

Build without Gradle: `ANDROID_HOME=/path/to/sdk ./build.sh`. On non-x86_64 hosts also set
`R8_JAR`. Licensed under MIT.
