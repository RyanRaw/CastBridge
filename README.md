# CastBridge · 投屏补音

[简体中文](#简体中文) | [English](#english)

<p align="center">
  <img src="docs/screenshots/phone.png" width="300" alt="CastBridge phone UI v1.8">
  &nbsp;&nbsp;
  <img src="docs/screenshots/tv.png" width="650" alt="CastBridge Android TV UI v1.8">
</p>

**CastBridge adds the missing audio to a Miracast TV.**  
**给系统 Miracast 投屏补上声音。**

APK v1.8 (versionCode 10) · SHA-256 `a02601a77ae97b992b6ffa67a2b243106662bac5698fb12be282aa9e10e5e56a`

## 简体中文

### 这个 App 做什么

有些电视自带 Miracast：画面投上去正常，声音却听不到。CastBridge 在手机和电视上各运行
一份（同一个 APK），把手机声音用局域网 UDP 送到电视端播放。

- **只补声音**：画面仍由系统 Miracast / 电视自带接收端显示，本 App 不传视频，也不接管投屏。
- 同一个 Wi-Fi 下使用；手机和电视端 App 都需运行（电视端可由开机/更新广播自动启动）。
- 普通模式使用系统授权；已 root 的手机可选择 **Root 模式**，不弹出录制/投射授权页。
- 可选 **视频/媒体声音**（默认）或 **全部声音**（增加通知、闹钟、铃声、提示音等）。

### 已测平台

真实设备验证，不是理论兼容性列表：

| 角色 | 设备 | 系统 | 实测 |
|---|---|---|---|
| 手机 | Xiaomi 24031PN0DC (`aurorapro`) | Android 17 / SDK 37，HyperOS，KernelSU | 普通模式、Root 模式、自动补音、全部声音 |
| 电视 | TCL `tcl_mt5879_cn`（`armeabi-v7a`） | Android 11 / SDK 30 | 接收、AudioTrack 播放、开机/更新自启动 |
| 链路 | 手机系统 Miracast（WFD）→ TCL 自带投屏 | — | 视频正常、电视原厂音频无声场景 |

最低 `minSdk 29`（Android 10）。**只在这台手机和这台电视上实测**；其他机型、其他 Android
版本和其他投屏接收端没有验证。1.8 主要改动是界面文案和版本号，采集逻辑与 1.7 相同。

### 界面

- 手机端：截图左侧，`手机端 · v1.8 (10)`。
- 电视端：截图右侧，`电视端 · v1.8 (10)`。

### 快速使用

1. 电视安装并打开 CastBridge，让它保持后台接收。白名单生效时，电视开机或 App 更新后
   会自动启动；若未启动，打开一次即可。
2. 手机安装同一个 APK。先连好系统 Miracast，让画面出现在电视。
3. 手机 App 选声音范围（默认“只推视频/媒体声音”），点“开始补音”。开启“投屏后自动补音”
   且 root 可用时，新投屏连接会自动开始，不用手动点。
4. 播放视频。**先投屏、后补音**；顺序反了，普通模式下 MIUI 会停止采集。
5. 切换声音范围后需停止并重新“开始补音”。

### 普通模式与 Root 模式

- **普通模式**：`MediaProjection + AudioPlaybackCapture`。系统会显示“录制/投射”授权，
  可采集媒体/游戏等声音；视频画面仍走系统投屏。
- **Root 模式**：在 KernelSU 等 root 管理器里允许本 App。点“开始补音”时检测 `su`，有 root
  则走 root 采集，无 root 自动回落普通流程。
  - **视频/媒体**：root 子进程用隐藏音源 `REMOTE_SUBMIX`，不创建 MediaProjection，
    不弹授权界面。
  - **全部声音**：root 使用隐藏接口静默创建一个系统级 MediaProjection（属于
    `android` / UID 1000），再用 `AudioPlaybackCapture` 采集通知、闹钟、铃音、提示音等
    usage。**没有授权弹窗**；但系统投影会话会存在，可能显示系统录制指示，系统升级后
    也可能失效。
- 投屏后自动补音需要**实际可用的 root**；无 root 时开关会提示并改用普通模式手动开始。
- 自动监听依赖 App 后台运行。手动停止后，本次投屏不会再次自动启动；断开并重新投屏
  会再次触发。

### 声音范围

| 选项 | 采集范围 |
|---|---|
| 只推视频/媒体声音（默认） | 媒体、游戏、未分类的 App 声音 |
| 推送全部声音 | 再增加通知、闹钟、铃音、系统提示、导航/辅助等可采集 usage |

限制：

- 通话、紧急等隐私用途系统禁止采集，“全部声音”也不包含它们。
- 明确禁止音频捕获的 App 可能仍然无声；系统通知/提示音是否被捕获取决于系统策略。
- UDP 无加密、无鉴权，只适合可信局域网；未做设备自动发现，需手填电视 IP。
- APK 为 debug 签名；这个项目不是屏幕镜像/录屏 App，不传输画面。
- 更完整的开发记录、TCL 细节和排障命令见
  [docs/technical-notes.zh-CN.md](docs/technical-notes.zh-CN.md)。

### 下载与安装

从 [Releases](https://github.com/RyanRaw/CastBridge/releases/latest) 下载
`CastBridge-1.8.apk`，手机和电视都安装它（还是同一个 APK）。

TCL 电视可能拦截 ADB 安装。本仓库的 `tools/` 包含本机验证过的辅助脚本：

```bash
# 需要 adb 在 PATH 中；可用 ADB=/path/to/adb 覆盖
python3 tools/tv_install.py CastBridge-1.8.apk <TV-IP>:5555
python3 tools/tcl_appboot_whitelist.py --serial <TV-IP>:5555 status
```

TCL 的自动启动还需要在电视安全卫士中手动允许本 App 自启动，并把本 App 加入 TCL
`AppBootPolicy` 白名单；脚本会备份并恢复配置。**安装脚本临时修改 InstallConfig 时
不要重启电视。** 这些工具只针对文中已测的 TCL 固件，其他电视不保证适用。

### 构建

需要 JDK 17、Android SDK Platform 37 和 Android Build-Tools 36.1.0。仓库使用 Gradle
wrapper（9.4.1）：

```bash
./gradlew app:assembleDebug
# 输出：app/build/outputs/apk/debug/app-debug.apk
```

数据面：48 kHz、PCM16、10 ms 一包、UDP 45678；电视端有效缓冲 30 ms。实测
AudioFlinger 本 App 音频轨约 146–147 ms（仅 TV AudioTrack 延迟，不等于端到端绝对延迟）。
采样率对比没有带来可感知收益，因此不提供采样率选项。

### 许可

本仓库暂未指定开源许可证；默认由作者保留所有权利。

## English

### What this app does

Some TVs mirror the Miracast picture but give no sound. CastBridge runs on both the phone
and the TV (the **same APK**) and sends the phone's audio to the TV over the local network
with UDP.

- **Audio only**: the picture stays on the system Miracast / TV's built-in receiver.
  CastBridge does not transport video and does not replace screen mirroring.
- Phone and TV must be on the same Wi-Fi. The TV app must stay running (it can be started
  by boot / package-update broadcasts).
- Standard mode uses the Android capture consent. A rooted phone can use **Root mode**
  without any “record/capture” consent screen.
- Choose **Video / media sound** (default) or **All sounds** (also notification, alarm,
  ringtone and system prompt usages).

### Tested platforms

Verified on real hardware — this is not a general compatibility matrix:

| Role | Device | OS | Tested |
|---|---|---|---|
| Phone | Xiaomi 24031PN0DC (`aurorapro`) | Android 17 / SDK 37, HyperOS, KernelSU | Standard mode, Root mode, auto-start, all-sounds mode |
| TV | TCL `tcl_mt5879_cn` (`armeabi-v7a`) | Android 11 / SDK 30 | Receiving, AudioTrack playback, boot/update auto-start |
| Path | Phone system Miracast (WFD) → TCL built-in receiver | — | Video OK but TV's own audio is muted |

Minimum SDK is 29 (Android 10). **Only this phone and this TV were tested**; other devices,
Android versions and Miracast receivers are unverified. v1.8 mainly cleans up the UI copy
and adds the version label; the capture logic is unchanged from v1.7.

### Screenshots

Phone: left, `手机端 · v1.8 (10)`. TV: right, `电视端 · v1.8 (10)`.

### Quick start

1. Install and open CastBridge on the TV, leave it receiving in the background. Where the
   TCL whitelist is configured it auto-starts after boot or app updates; otherwise opening
   the app once is enough.
2. Install the same APK on the phone. Connect system Miracast to the TV first.
3. On the phone pick the sound scope (default: video/media), then tap **Start**.
   If **auto-start on cast** is enabled and root is usable, a new cast starts it automatically.
4. Play your video. Cast first, then start audio: in standard mode, MIUI stops capture if
   you start capture before connecting the cast.
5. After changing the sound scope, stop and start again.

### Standard vs Root mode

- **Standard mode**: `MediaProjection + AudioPlaybackCapture`. Android shows the capture
  consent; media/game usages are captured. The video still goes through system Miracast.
- **Root mode**: allow CastBridge in KernelSU (or another root manager). The app runs
  `su` when starting: if root is available it uses the root path, otherwise it falls back
  to the standard flow.
  - **Video / media**: a root helper uses the hidden `REMOTE_SUBMIX` source. No
    MediaProjection is created and no consent screen appears.
  - **All sounds**: root programs a system-level MediaProjection for `android` / UID 1000
    through a hidden API, then uses `AudioPlaybackCapture` with notification, alarm,
    ringtone, prompt and other usages added. **No consent dialog**, but the system
    projection session exists and a system recording indicator may appear. This is a
    non-standard root path and may break with Android updates.
- **Auto-start on cast requires actual usable root**. Without root the checkbox is refused
  and you start audio manually in standard mode. The listener must stay alive in the
  background. Stopping manually does not re-arm auto-start until the cast disconnects and
  reconnects.

### Sound scope

| Option | Captured usages |
|---|---|
| Video / media only (default) | Media, game and unclassified app audio |
| All sounds | Above plus notification, alarm, ringtone, system prompt, navigation/assistance and other capturable usages |

Limits:

- Calls, emergency and other privacy-restricted usages are never captured.
- Apps that explicitly disallow audio capture may stay silent in either mode. Whether a
  system notification sound is actually captured depends on Android/SystemUI policy.
- UDP is unencrypted and unauthenticated; use it only on a trusted LAN. There is no
  automatic discovery; enter the TV IP manually.
- The APK is debug-signed. This is not a screen recorder or a screen-mirroring app.
- More detailed development notes, TCL specifics and debug commands (Chinese):
  [docs/technical-notes.zh-CN.md](docs/technical-notes.zh-CN.md).

### Download and install

Download `CastBridge-1.8.apk` from
[Releases](https://github.com/RyanRaw/CastBridge/releases/latest) and install it on both
the phone and the TV (one APK).

TCL TVs may block ADB installs. The tested helpers are included:

```bash
# adb must be in PATH, or set ADB=/path/to/adb
python3 tools/tv_install.py CastBridge-1.8.apk <TV-IP>:5555
python3 tools/tcl_appboot_whitelist.py --serial <TV-IP>:5555 status
```

TV auto-start also requires allowing the app in TCL's security/auto-start UI and its
`AppBootPolicy` whitelist; the helper backs up and restores the provider config. **Do not
reboot the TV while the install helper has InstallConfig temporarily changed.** These
helpers target only the tested TCL firmware and are not guaranteed on other TVs.

### Build

JDK 17, Android SDK Platform 37 and Android Build-Tools 36.1.0 are required. The repository
uses the Gradle wrapper (9.4.1):

```bash
./gradlew app:assembleDebug
# apk: app/build/outputs/apk/debug/app-debug.apk
```

Data path: 48 kHz PCM16, 10 ms UDP packets on port 45678; the TV uses a 30 ms effective
AudioTrack buffer. The measured TV-side AudioFlinger latency for the app's track was about
146–147 ms (TV track latency only, not a calibrated end-to-end number). Sampling-rate tests
showed no meaningful latency gain, so there is no sample-rate setting.

### License

No open-source license has been specified yet. All rights reserved by the author.
