# MuteFlip

一个桌面图标，点一下把手机切到静音，再点一下恢复原音量。图标会跟着状态变。
像 iPhone 侧边的物理拨片，只不过它在桌面上。

不依赖厂商 ROM、不需要 root、不需要无障碍、不需要 Shizuku，Android 8.0（API 26）及以上通用。


| 状态 | 图标 | 名字 |
|---|---|---|
| 有声 | 白喇叭 + 绿色声波 | MuteFlip |
| 已静音 | 灰喇叭 + 红色叉 | Muted |

## 功能

- **一键静音**：所有音量流压到系统最小值 + 关来电振动 +（拿得到权限时）勿扰切「完全静默」
- **一键恢复**：按静音前逐条备份的值还原，连勿扰原本的状态一起还原
- **图标联动**：用两个 `activity-alias` 切换桌面图标与名称
- **快捷磁贴**：下拉面板里的「静音」磁贴，状态与桌面图标同步
- **重启自校正**：开机后按系统真值重新校正图标，不会和现实脱节
- **状态以系统真值为准**：音量被其他应用或音量键改动后，点一下仍然做对的事

## 为什么要「勿扰权限」

各家 ROM 对第三方应用改音量的限制不一样：

| 环境 | 媒体音量 | 结论 |
|---|---|---|
| 原生 / AOSP 系 | `setStreamVolume` 正常可用 | 不需要勿扰权限也能全静音 |
| vivo / 部分国产 ROM | `setStreamVolume` 被静默忽略，`adjustStreamVolume` 也无效（实测日志 `s3 60->60 blocked`） | 媒体静音只能靠勿扰「完全静默」 |

所以本应用先尽量直接改音量，改不动的部分交给勿扰兜底；勿扰权限拿不到时，铃声、闹钟、
通知仍然能被压到最小，只是媒体可能还有声音（会有提示）。

另外：Android 13+ 的应用如果没授予 `POST_NOTIFICATIONS`，在部分 ROM 上根本不会出现在
「勿扰权限」列表里 —— 首次点击会先申请通知权限，就是为了这个。

## 桌面小部件（带点击动画）

1x1 的拨片小部件：长按桌面空白处 → 小部件 → MuteFlip → 拖到桌面。
点击时描边红绿过渡、斜线生长、图标回弹，约 0.42 秒（10 帧 × 42ms）。
RemoteViews 不支持补间动画，所以是逐帧重绘位图实现的。

## 首次使用（一次性）

1. 点图标 → 系统问「允许通知」→ 允许
2. 再点图标 → 自动跳到「勿扰权限」列表 → 找到「MuteFlip」打开 → 返回

之后每次点图标都是直接切换，不再有弹窗。

## 构建

需要 JDK 17+ 和 Android SDK（`platforms;android-34`、`build-tools;34.0.0`）。
不用 Gradle，直接走 `aapt2 → javac → d8 → zipalign → apksigner`：

```sh
export ANDROID_HOME=/path/to/android-sdk
./build.sh          # 产物在 build/MuteSwitch.apk
```

- 首次构建会自动生成本地调试签名 `debug.keystore`（已在 `.gitignore` 里，不会进仓库）
- 发布正式版请覆盖签名参数：`KEYSTORE=/path/release.jks KS_PASS=... KEY_ALIAS=... KEY_PASS=... ./build.sh`
- 在非 x86_64 机器上（Termux、proot 等）官方 build-tools 的二进制跑不了，需要额外设置
  `R8_JAR` 指向 [r8.jar](https://maven.google.com/web/index.html#com.android.tools:r8)

也可以让 GitHub Actions 构建：推送后在 Actions 页面的 Artifacts 里下载 APK。

## 正式发布与签名

仓库里不带任何私钥。日常构建用自动生成的调试签名；正式发布走 `release` 工作流。

先在 **Settings → Secrets and variables → Actions** 配置四个 Secret：

| Secret | 内容 |
|---|---|
| `KEYSTORE_BASE64` | `base64 -w0 release.jks` 的输出 |
| `KEYSTORE_PASSWORD` | keystore 口令 |
| `KEY_ALIAS` | 密钥别名 |
| `KEY_PASSWORD` | 密钥口令 |

然后打 tag 推送：

```sh
git tag v1.9
git push origin v1.9
```

`release` 工作流会用正式密钥签名、生成 APK 并创建 GitHub Release。
`versionCode` 取 workflow 运行序号（单调递增），`versionName` 取 tag 去掉 `v`。

本地用同一套密钥构建：

```sh
KEYSTORE=/path/release.jks KS_PASS=*** KEY_ALIAS=*** KEY_PASS=*** \
  VERSION_CODE=9 VERSION_NAME=1.9 ./build.sh
```

## 安装

```sh
adb install -r build/MuteSwitch.apk
```

或把 APK 拷到手机上点击安装。

## 已知限制

- `STREAM_BLUETOOTH_SCO`、`STREAM_VOICE_CALL` 的系统下限是 1 不是 0，压不到绝对静音
- 若勿扰被其他应用或系统开关改动，图标会跟着系统状态走；再点一次会走「恢复」流程
- 部分 ROM 对「勿扰权限」有自己的入口，找不到时可以在系统设置里搜「勿扰权限」或「免打扰权限」
- 只在 vivo V2548A / Android 16 与 API 34 SDK 上完整验证，其他机型按上表原理应当通用

## 代码结构

```
AndroidManifest.xml                 两个 activity-alias + QS 磁贴 + 开机自校正
src/com/dsh/mute/MuteCore.java      静音/恢复/状态判定/图标切换的全部逻辑
src/com/dsh/mute/MainActivity.java  点图标 → 切换 → 退出
src/com/dsh/mute/MuteTile.java      下拉快捷磁贴
src/com/dsh/mute/BootReceiver.java  开机与升级后校正图标
res/values{,-en}/strings.xml        中英文案
build.sh                            无 Gradle 构建脚本
```

运行日志写在 `/sdcard/Android/data/<包名>/files/log.txt`，每次切换记录系统版本、权限状态
和每条流的前后值，排查兼容性问题时很有用。

## License

[MIT](LICENSE)

---

## English

A tiny Android app that turns your launcher icon into a mute switch: tap it to silence the phone,
tap again to restore. The icon itself switches between "on" and "muted".

Works on stock and OEM ROMs alike (Android 8.0+). The app tries to lower every audio stream
directly; where an OEM blocks media volume changes (some vivo/ColorOS builds silently ignore
`setStreamVolume`), it falls back to Do Not Disturb `INTERRUPTION_FILTER_NONE`, which needs the
notification policy access permission the user grants once.

No root, no accessibility service, no Shizuku. Build without Gradle:
`ANDROID_HOME=/path/to/sdk ./build.sh`. Licensed under MIT.
