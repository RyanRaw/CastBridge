# 投屏补音（CastBridge）

> 本文是截至 v1.7 的详细开发/排障记录，保留技术细节供查阅；当前版本与安装说明以仓库根目录的
> [README.md](../README.md) 为准。v1.8 主要改动为界面文案精简、版本号显示和发布准备。

给小米手机的 **系统 Miracast（无线投屏）** 补声音的 App。适用于电视自带的 Miracast
接收端（如 TCL `com.tcl.miracast`）画面正常、但媒体音频被静音的情况。

手机端采集手机声音（可选只推视频/媒体声音或全部声音），不压缩，以 10 ms 一包
PCM16/UDP 发到局域网；电视端用
`AudioTrack` 播放。**画面仍由系统 Miracast 负责，本 App 不替代、不接管投屏画面。**

当前版本 **1.7**（versionCode 9），已安装在：

- 手机：小米 24031PN0DC / `aurorapro`，Android 17 / SDK 37（HyperOS / KernelSU）
- 电视：TCL `tcl_mt5879_cn`，Android 11 / SDK 30，`armeabi-v7a`

APK：`CastBridge-1.7.apk`（与 `app/build/outputs/apk/debug/app-debug.apk` 相同，
SHA-256 `d69917946725aa3cc05d1e0474f0f53cbbff75e204f8bf35f6e549ca1bc2d827`）。

> 协议从 1.3 起是 **version 2**（20 字节头里的 reserved u16 改为 session ID）；
> 1.2（version 1）与 1.3～1.7 不互通。手机和电视都建议装 1.7。

## 1.7 更新摘要

- **新增“声音范围”单选**：
  - **只推视频/媒体声音**（默认，沿用之前行为）；
  - **推送全部声音（含通知、闹钟、提示音等）**。
  - 普通模式按 usage 过滤；Root 视频继续用 `REMOTE_SUBMIX`（不创建
    MediaProjection），Root 全部由 root 静默创建系统级 MediaProjection 并降权到
    UID 1000 用 `AudioPlaybackCapture` 采集全部可采集 usage。两种 Root 路径都没有
    授权弹窗；全部路径会有系统级投影会话，可能显示系统录制指示。
  - 切换后需要重新开始补音才生效。
- Root 模式有 root 走直采、无 root 自动普通模式；投屏自动补音仍需实际 root 可用
  （1.6 行为）。
- 电视端新 session/停流后重建 AudioTrack，修复旧轨停在 inactive 的问题（1.6 行为）。
- 采样率实测没有收益，保留 48 kHz、不增加采样率选项（1.6 结论）。

## Root 模式：绕过录制/投射授权

非 Root 模式下，Android 只提供 `MediaProjection + AudioPlaybackCapture` 这条正常内录
通路；系统“录制/投射”授权不能由普通 API 省略。

检测到 root 时，Root 模式有两条都不出现系统授权页的采集路径：

- **视频/媒体声音（默认）**：root 采集进程（`app_process`，uid 0）使用隐藏音源
  `REMOTE_SUBMIX`（source 8）直接读取系统远程混音，**不创建 MediaProjection**。
  实测该源能取到媒体、游戏、未知类型和 UI 提示音，但取不到通知/闹钟；所以它对应
  “视频/媒体声音”。
- **全部声音**：root 子进程调用隐藏接口
  `IMediaProjectionManager.createProjection(1000, "android", TYPE_SCREEN_CAPTURE,
  false, displayId=0)` 创建系统级 MediaProjection，再降权到 UID 1000，用
  `AudioPlaybackCapture` 和 `CaptureUsages.ALL` 采集所有可采集 usage（媒体、游戏、
  未知、通知、闹钟、铃音、提示音、导航/辅助等）。**不经过系统授权页**；但
  `dumpsys media_projection` 会显示 `packageName: android, uid: 1000` 的投影，系统也
  可能显示正常的录制指示。
- 两条路径的 PCM16 都由 root 子进程通过 stdout 管道交给 App，再由 App 加协议头经
  UDP 发到电视。画面继续走系统 Miracast。
- Root 模式不向 App 申请 `RECORD_AUDIO`；全部声音的采集在 UID 1000 的系统身份下
  进行。Root 路径仍只会为 App 授予通知权限用于前台服务通知。

界面位置：

- “开始补音”下方的 **声音范围**：
  - 只推视频/媒体声音（默认）
  - 推送全部声音（含通知、闹钟、提示音等）
- “自动化（手机端）”区域：
  - **Root 模式：有 root 绕过录制/投射授权，无 root 自动普通模式**
  - **投屏连接后自动开始补音（需 Root 可用）**

行为：

- 打开 Root 模式本身不再要求 root（只是保存偏好并显示提示）。
- 点“开始补音”时先做 `su -c id` 检测：
  - 成功：按当前声音范围启动 root 采集（无授权弹窗）；
  - 失败/超时：自动转入普通 MediaProjection 流程（需要的录音/通知权限提示照常出现）。
- 普通流程仍是：先投屏，后在 App 点“开始补音”，允许录音，并在系统弹窗中选择
  “分享本机屏幕/整个屏幕”。
- 自动补音在开启时单独检查实际 root；没有可用 root 会取消勾选并提示“无 root 请手动
  点开始补音（普通模式）”。也就是说：
  - **Root 模式选项**：有 root 绕过，无 root 自动普通（手动开始）；
  - **投屏后自动补音**：需要实际 root 可用，不承诺无 root 下的无人值守启动。
- 声音范围运行中切换不会重启当前采集，界面会提示“重新开始补音后生效”。自动补音
  会在下一次投屏触发时按当时保存的声音范围启动。

Root 模式使用前提：手机已 root（本机为 KernelSU，`/system/bin/su`），并在 root 管理器
中允许“投屏补音”使用 root。本机已允许。

1.7 实测：

- **Root 视频/媒体**：`RootCaptureMain media`，采集进程 uid 0；`root sender started ...
  sounds=media`；`dumpsys media_projection` 为空；`SystemUIDialog` 0；TV 1.7 本 App
  AudioTrack active，延迟 **147.15 ms**。
- **Root 全部声音**：`RootCaptureMain all`，采集进程 uid **1000**；
  `root sender started ... sounds=all`；`dumpsys media_projection` 有
  `packageName: android / uid: 1000 / type: TYPE_SCREEN_CAPTURE / started` 的投影；
  `SystemUIDialog` 0；TV 1.7 本 App AudioTrack active，延迟 **147.37 ms**，发送电平
  持续有量。
- UI 单选实测：点“推送全部声音”后 prefs 变为 `audio_all_sounds=true`，出现“声音范围
  已保存，重新开始补音后生效”提示。
- 1.6 实测（root 视频路径）：手动开始日志 `root check rc=0 ok=true` →
  `root notification grant rc=0 ok=true` → `root sender started ... session=33057`；
  两个服务 `isForeground=true`、类型 `0x40000000`（specialUse）。
- 没有为测试专门撤销 KSU 对“投屏补音”的授权来触发 `su` 拒绝；无 root 时的回退是
  上面同一套普通流程（普通模式此前验证过）。

## 投屏后自动补音

在开启实际可用的 root 后，打开 **投屏连接后自动开始补音**：

- App 保留一个 `specialUse` 前台服务 `CastMonitorService`，通知为
  “投屏补音 · 等待投屏”；它用 `DisplayManager` 的 presentation display 监听 Miracast
  连接（本机 WFD display 标记 `FLAG_PRESENTATION`）。
- 每次检测到**新的** Wi-Fi Display 连接（`display added`）后，自动通过 root 启动
  `BridgeService` 的 Root sender（后台启动 FGS 受限，所以用 root 调
  `am start-foreground-service`），随后启动 root 采集进程。**不需要打开 App、不需要
  点“开始补音”、没有系统授权弹窗。自动补音按当时保存的声音范围启动：保存“视频”
  时走 `REMOTE_SUBMIX`，保存“全部”时走系统级静默投影 + `AudioPlaybackCapture`。
- 检测到投屏断开（`display removed` 且没有其他 presentation display）后约 0.4 秒
  自动停止 root 采集并结束 `BridgeService`；监听服务继续等待下一次投屏。
- 手动点“停止补音”后，本次投屏不会再次自动启动；断开并重新投屏后会再次触发。
- 自动监听依赖 App 后台运行；系统杀死监听服务后需要再打开一次 App。手机重启后
  `BootReceiver` 会尝试恢复（`auto_start_on_cast=true` 时），但本轮没有专门做手机
  重启验证。
- 电视端从 1.6 起在每次新 session 或停流恢复时重建 AudioTrack，修复此前“收包正常但
  轨一直 inactive、没声音”的复用问题。

1.6 实测（Root 视频路径，两个屏幕都亮着、手机投屏重新连接）：

- 断开后日志：`cast monitor display removed id=21` → `cast disconnected; stopping root
  sender`；BridgeService 和 root `app_process` 退出，CastMonitorService 保持
  `isForeground=true`。
- 重新投屏后：`display added id=23 presentation=true` →
  `root start sender service rc=0 ok=true` → `root sender started ... session=28635`；
  `media_projection` 会话数 0、`SystemUIDialog` 0。
- 电视端日志在新 session 处连续出现 `receiver track rate=48000 ...` 和
  `receiver track started, underrunCount=0`（1.6 重建轨）；AudioFlinger 本 App 轨
  active（track id 86，1440r，延迟 **146.36 ms**，underrun 768）。用户确认
  **“已自动出声且同步”**。
- 1.5 时已实测断开/重连自动启停并在 146.52 ms 下同步；1.6 的改动是 Root 回退与 TV
  重建轨，自动监听逻辑未变。

## 采样率实测结论（无收益，不加选项）

目的：看改变手机采集/UDP 的采样率（电视端仍为 30 ms 有效缓冲、10 ms 包）能否降低
电视端音频延迟。测试使用 Root `REMOTE_SUBMIX` 探针 + 1.6 电视端，同一投屏环境，
通过 `dumpsys media.audio_flinger` 读取本 App 活跃轨的 `Latency`。

| 采样率 | 有效样本数 | 延迟中位数 / 范围（ms） | 观察 |
|---|---:|---|---|
| 48 kHz | 6 | **146.60** / 144.86～147.39 | 电视端原生存缓冲中位 1440 帧（30 ms） |
| 44.1 kHz | 6 | **146.02** / 145.31～147.00 | 中位 1323 帧（30 ms） |
| 16 kHz | 6 | **145.52** / 144.07～146.78 | 中位 480 帧（30 ms） |
| 32 kHz | 1 | 139.37 | 单次时 FrmRdy 704/960（缓冲未满），不可直接比较 |
| 96 kHz | 1 | 147.61 | 满缓冲 2880/2880，略高 |
| 192 kHz | 1 | 146.79 | 满缓冲 5760/5760，略高 |

- 48k、44.1k、16k 的重复样本中位数只差 **1.08 ms**，低于测试波动，不构成可感知收益。
- 较早单次看到的 44.1k 132.62 ms、16k 133.82 ms 是 AudioTrack `FrmRdy` 分别只有
  882/1323（20 ms）和 256/480（16 ms）的瞬间；补齐到 30 ms 后回到 146 ms 左右。
- 96k/192k 更高采样率增加数据量，未降低延迟。电视输出本身是 48 kHz，非 48 kHz
  会引入重采样，没有优势。
- 结论：**保留 48 kHz，不提供采样率下拉选项**。这不是降低本链路延迟的方向。

## 电视端开机/更新后自启动

电视端由 `BootReceiver` 处理 `BOOT_COMPLETED` / `MY_PACKAGE_REPLACED`，且只对电视
角色启动接收服务。TCL 默认会拦截第三方后台启动，本机已放行（可恢复）：

1. **TCL 安全卫士** `安全卫士 > 权限管理 > 应用自动启动`：
   - 顶部 **自动管理策略** 已切到**手动管理（关）**；否则不能单独放行。
   - “投屏补音”的 **允许应用自启动**、**允许应用关联启动** 均为开。
   - 副作用：其他 App 现在默认不自动启动；可在同一列表里逐个打开。恢复自动策略可能
     使本 App 的开机广播再次被 TCL 拦截。
2. **TCL AppBootPolicy 白名单**：`content://com.tcl.providers.config/AppBootPolicy`
   的 `autoStartWhiteList`、`assocStartWhiteList`、`serviceStartForegroundWhiteList`、
   `startServiceWhiteList`、`restartServiceWhiteList` 均加入 `dev.dsh.castbridge`。
   - 工具：`python3 tools/tcl_appboot_whitelist.py status|apply|restore`
   - 原始备份 `tcl_appboot_policy_original.json`；应用快照 `tcl_appboot_policy_applied.json`。
   - 只开安全卫士时，`BootReceiver` 能收到广播，但日志会
     `block startForeground for dev.dsh.castbridge`，随后被 `FreezeManager` 冻结；
     AppBootPolicy 加白后 `startForegroundCount=1 / isForeground=true`，不再被拦。
3. TCL 固件/云端策略或自动策略更新可能覆盖 AppBootPolicy；若重启后没有自动接收，
   运行 `tcl_appboot_whitelist.py status` 检查，必要时 `apply` 再重启，或手动打开一次
   电视端 App。

实测：

- TV 1.4 曾完成冷启动验证：`BOOT_COMPLETED` 自动启动接收服务，未再被冻结。
- TV 1.6 覆盖安装后 `MY_PACKAGE_REPLACED` 自动拉起服务：日志
  `auto-start receiver for ...MY_PACKAGE_REPLACED`，`startForegroundCount=1`、
  `isForeground=true`。TV 1.7 覆盖安装后接收服务同样自启并持续收包
  （`isForeground=true`）。1.6/1.7 未再重做一次电视冷启动（BootReceiver 逻辑未改）。

## 授权边界（Root 与非 Root 的区别）

- **非 Root 模式**：`AudioPlaybackCapture` 必须绑定 `MediaProjection`，系统“录制/投射”
  授权是 Android 允许采集应用内音频的必要入口，正常 API 无法省略。App 不读取或发送
  画面，但系统授权弹窗仍然存在。
- **Root 视频/媒体（检测到 root）**：使用 root 隐藏音源 `REMOTE_SUBMIX` 直接采集，
  **不创建 MediaProjection**，不出现录制/投射授权弹窗，也不向 App 申请
  `RECORD_AUDIO`。
- **Root 全部声音（检测到 root）**：root 子进程通过隐藏接口程序化创建一个属于
  `android`（UID 1000）的系统级 MediaProjection，再以 UID 1000 用
  `AudioPlaybackCapture` 按 usage 过滤采集。**不出现授权页**，但确实创建了系统级
  投影会话（`dumpsys media_projection` 可见 `packageName: android`），可能触发系统
  录制指示；这不是普通 App 用户授权获得的 token。仅在有 root 且 root 管理器允许
  本 App 时可用。
- 两条 Root 路径都只适合本机已授权 root 的个人环境；这是非标准通路。
- **Root 模式选项但未检测到 root**：自动走普通 MediaProjection/权限授权流程，不会
  假装绕过授权。
- 两条路都不接管电视的 Miracast 画面；视频仍由系统/电视原厂投屏负责。

## 使用顺序与停止

1. 电视端保持接收服务运行。白名单生效时，开机或覆盖安装后自动启动；否则打开一次
   “投屏补音”，点 Home 返回投屏，让它留在后台。
2. 在手机 App 的“声音范围”选择 **只推视频/媒体声音**（默认）或 **推送全部声音**；
   切换后需要重新开始补音才生效。
3. 手机上发起系统 Miracast，连到电视。
4. 手机会采集当前音频：
   - Root 模式开 + 自动补音开 + root 可用：连上投屏后自动开始，不用点按钮。
   - Root 模式开但未开自动补音：在手机 App 点“开始补音”；检测到 root 则 root 直采，
     否则自动进入普通授权流程。
   - 关闭 Root 模式：点“开始补音”，在系统弹窗允许录音/录制投射（建议选整个屏幕）。
5. 切到视频 App 播放。画面仍由系统投屏显示，声音由电视端补音 App 播放。

**顺序提醒：** 普通模式如果先开始补音再连系统 Miracast，MIUI 会撤销活跃的
MediaProjection（日志 `MediaProjectionManagerService: Stopped active MediaProjection`），
采集会停。Root 视频模式不创建 MediaProjection，理论上不会被这条撤销机制影响；
Root 全部模式创建的是系统级投影，不等同于 App 的录制会话。两种 Root 模式都只实测了
“先投屏、后开始/自动启动”的流程。

- 手机停止：App 内“停止补音”或通知栏“停止”。开启自动补音时，停止当前采集不会关闭
  监听；断开投屏才会自动停当前采集。
- 电视停止：打开电视端 App 点“停止接收”或通知栏“停止”；不用时建议停止以释放音频
  焦点。停止后下次开机/更新（或手动打开）才恢复。
- 手机/电视需在同一局域网。手机仍连着电视蓝牙时建议断开，避免电视经蓝牙又出声。

## 延迟实测与 1.2～1.7 改动

`dumpsys media.audio_flinger` 的 `Latency` 是电视端本 App AudioTrack 的估计，不含
手机采集、网络和视频端绝对延迟；本轮没有外部高速相机做视频绝对延迟测量，口型结论
来自用户在电视上的实际听看确认。

| 版本 | 条件 | 本 App 音频轨实测 |
|---|---|---|
| 1.1 | 真实投屏 + 手机采集（MediaProjection） | 约 199.7～213.7 ms |
| 1.2 | 合成音 | 189.69 ms；`lowLatency=true` 但电视 `perfMode=0` |
| 1.3 | 真实投屏 + 手机采集（MediaProjection） | 204.76 ms |
| 1.4 | 真实投屏 + 手机采集（MediaProjection） | 145.69 ms（覆盖安装后 145.03 ms），空闲基准 111.67 ms |
| 1.5 | Root 模式手动 / 自动重连 | 145.85 / 146.52 ms |
| **1.6** | **Root 模式自动重连（TV 重建轨）** | **146.36 ms** |
| 1.6 | 采样率 A/B 重复测试（48k/44.1k/16k） | 中位数 146.60 / 146.02 / 145.52 ms |
| **1.7** | **Root 视频/媒体（TV 1.7）** | **147.15 ms** |
| **1.7** | **Root 全部声音（UID 1000 系统级投影，TV 1.7）** | **147.37 ms** |

同一时刻 TCL Miracast 自己的音频轨约 189.69～250.03 ms（增益 `-inf`，所以原厂投屏
听不到声音）。1.4 起用户确认同步；1.5/1.6 Root 视频模式均确认“能听到，口型一致”/
“已自动出声且同步”。1.7 两种 Root 模式的 TV 轨均 active 且持续有信号，没有让用户
重复做 1.7 的视听确认。

实现要点：

- 1.2：双侧 API 缓冲减半并尝试 `PERFORMANCE_MODE_LOW_LATENCY`；电视不支持快通路。
- 1.3：UDP 头加入 **16 位 session ID**（version 2）；接收端按 session 重同步，不再
  把手机重新开始采集的 seq=0 当迟到包；丢包不补写静音；接收队列积压丢弃旧包。
- 1.4：电视端 `AudioTrack.setBufferSizeInFrames(3×10 ms)=1440 frames`
  （`capacity=4330`，日志 `target=1440 actual=1440`），把有效缓冲压到 30 ms。
- 1.5：
  - 真正的 Root 模式：root 采集进程 `RootCaptureMain`（`REMOTE_SUBMIX`）→ 管道 →
    `RootSenderEngine` → UDP；不创建 MediaProjection。
  - `CastMonitorService` 监听 presentation display 自动启停 Root 采集。
- 1.6：
  - Root 模式改为“有 root 直采、无 root 自动普通模式”，手动开始时 `su` 检测；
    Root 模式开关本身不因无 root 报错，自动补音开关开启时检查实际 root。
  - `ReceiverEngine` 在新 session 或 500 ms 停流后释放旧 AudioTrack，下次收到数据
    重建，修复停流后旧轨无法重新 active、以及自动重连后无声的问题。
  - 采样率测试未发现收益，保持 48k。
- 1.7：
  - 新增声音范围单选与偏好 `audio_all_sounds`；普通模式 `SenderEngine` 使用
    `CaptureUsages.forScope(...)` 构造 usage 集合。
  - Root 视频保持 `REMOTE_SUBMIX`（scope=media，uid 0）；Root 全部使用隐藏
    `IMediaProjectionManager.createProjection` 创建系统级投影并降权到 UID 1000，
    以 `AudioPlaybackCapture` 的 ALL usage 集合采集（scope=all）。
  - UI 运行中切换 scope 会提示“重新开始补音后生效”，不打断当前采集。

## 已知限制

- Root 视频依赖隐藏音源 `REMOTE_SUBMIX`（source 8）和 `app_process` 以 uid 0 运行；
  Root 全部依赖隐藏 `IMediaProjectionManager.createProjection`、系统 UID 1000 和
  `AudioPlaybackCapture`，只在本次 Android 17 / HyperOS 这台机器实测，系统/厂商升级
  可能改变。若 root 模式启动失败，可在下一次点“开始补音”时重新检测；也可直接关闭
  Root 模式走普通流程。
- Root 全部会创建一个属于 `android`（UID 1000）的系统级 MediaProjection 会话；虽然
  没有用户授权弹窗，但 `dumpsys media_projection` 可见，系统可能显示录制指示。这是
  root 静默创建的投影，不是普通 App 通过系统授权得到的 token。
- “全部声音”仍使用 `AudioPlaybackCapture` 的 usage 过滤，因此通话/紧急等隐私用途
  绝不会采集；明确设置 `allowAudioPlaybackCapture=false` 的 App 仍可能不出声；
  系统通知/提示音是否被采集还取决于 SystemUI/系统是否允许捕获。若某个视频 App 在
  “全部”模式下无声、切回“视频/媒体声音”正常，请用视频模式或换用允许内录的 App。
- 声音范围运行中切换不会改变当前采集，必须停止后重新“开始补音”；自动补音使用保存
  的偏好，下一次投屏触发时生效。
- Root 模式需要 root 管理器对“投屏补音”放行；`su` 被拒绝或不可用时，手动开始会走
  普通授权流程。自动补音的开关检查的是**实际 root 可用性**，没有 root 时不会启用
  无人值守自动启动（需要手动点“开始补音”）；这是 Android 系统授权限制。
- 自动补音需要 `CastMonitorService` 前台服务持续运行；被省电/厂商清扫后需重新打开
  App。手机重启后的监听恢复已写 `BootReceiver` 尝试，但未做独立重启验证。
- 电视端自启动依赖 TCL 安全卫士的手动策略 + AppBootPolicy 白名单；固件/云端重置后
  需重新放行。为让本 App 放行已把手动管理策略改成全局手动，其他 App 默认不自启。
- 电视无低延迟音频快通路（`perfMode=0`），所以仅能通过 30 ms 有效缓冲把电视端
  延迟降到 ~146 ms；画面端的绝对延迟无法由本 App 测量或调整。采样率不改变这个
  下限（重复测试中位数差异 ≤1.1 ms）。
- 非 Root 模式仍要求先投屏后补音；丢包在测试环境约 0.03%～1.4% 不等，不能保证所有
  网络环境。
- 受 DRM 保护的视频或禁止内录的 App 可能采集不到声音；UDP 无鉴权/加密，仅适合自家
  局域网；手动填 IP，无自动发现。
- debug 签名；作为个人局域网工具可用。旧 `CastBridge-1.1.apk`、`1.4.apk`、`1.5.apk`、
  `1.6.apk` 仍在目录中，交付与 README 以 `CastBridge-1.7.apk` 为准。

## 工程结构

```
app/src/main/java/dev/dsh/castbridge/
  MainActivity.java       单 APK 双端界面；手机端 Root 模式（有 root 绕过/无 root 回退）
                          与投屏自动补音选项；声音范围（视频/全部）单选；
                          Root 检测异步执行
  BridgeService.java      mediaProjection / mediaPlayback / specialUse 前台服务；
                          ACTION_START_SENDER（MediaProjection）与 ACTION_START_ROOT_SENDER（Root）
  SenderEngine.java       手机端 AudioPlaybackCapture → PCM16 UDP（普通模式）
  RootHelper.java         su 检查、通知权限、用 root 启动 sender 服务
  CaptureUsages.java      普通模式与 Root 全部模式共用的 MEDIA / ALL usage 集合
  RootCaptureMain.java    root 子进程：视频用 REMOTE_SUBMIX(uid 0)；全部用隐藏接口
                          静默创建系统级 MediaProjection、降权 UID 1000 后
                          AudioPlaybackCapture → stdout PCM
  RootSenderEngine.java   管理 root 子进程，把 stdout PCM → UDP；按 scope 传参
  CastMonitorService.java specialUse FGS；监听 presentation display 自动启停 Root 采集
  ReceiverEngine.java     电视端 UDP → AudioTrack；焦点、30 ms 有效缓冲、新会话/停流重建轨
  BootReceiver.java       电视角色：BOOT_COMPLETED/MY_PACKAGE_REPLACED 启动接收；
                          手机角色：auto_start 开启时启动 CastMonitorService
  Protocol.java           20 字节大端头 + 小端 PCM16；version 2；默认 UDP 45678
  BridgeState.java        进程内状态
  ToneTest.java           电视喇叭测试音
  ReceiverMain.java       仅诊断用：app_process 直接跑接收引擎
tools/tv_install.py              TCL ADB 安装绕过脚本（带恢复校验）
tools/tcl_appboot_whitelist.py   TCL AppBootPolicy 查询/加白名单/恢复
tcl_install_config_original.json 本机电视原始 InstallConfig 备份
tcl_appboot_policy_original.json 本机电视原始 AppBootPolicy 备份
tcl_appboot_policy_applied.json  加入本 App 后的 AppBootPolicy 快照
CastBridge-1.7.apk               当前交付 APK
```

UDP 头（20 字节，大端）：`magic("CAB1") u32 | version u8(=2) | channels u8 |
session u16 | sequence u32 | sampleRate u32 | frames u16 | bits u16`，随后是交错、小端
PCM16 数据，默认 48 kHz 双声道、每包 10 ms；48 kHz 失败回退 44.1 kHz。
电视端队列最多积压 24 包，播放线程保留约 4 包（约 40 ms），有效 AudioTrack 缓冲
30 ms；停流或新 session 时丢弃旧轨、重建轨道。
Root 采集子进程 stdout 开头为 16 字节握手 `CBR1|rate|channels|frames`（大端），随后
是 PCM16 小端数据。

## 重新安装/构建

```bash
cd /root/projects/CastBridge
export JAVA_HOME=/root/.tc/jdk-21.0.13.1+2
export PATH="$JAVA_HOME/bin:$PATH"
./gradlew --offline app:assembleDebug
```

环境：Gradle 9.4.1、AGP 9.2.1、Kotlin 插件 2.4.0（AGP 9 依赖，离线缓存）、
`compileSdk 37`，Android SDK 位于 `/root/.tc/android-sdk`。

手机重装（当前手机 ADB 已关闭；本次用设备 root shell）：

```text
cp app/build/outputs/apk/debug/app-debug.apk /data/local/tmp/CastBridge-1.7.apk
pm install -r /data/local/tmp/CastBridge-1.7.apk
rm /data/local/tmp/CastBridge-1.7.apk
```

如使用临时 ADB，请装完立即关闭 ADB（`tools/adb-phone.sh` 可管理）。

电视重装（TCL 安装验证开启时）：

```bash
python3 tools/tv_install.py app/build/outputs/apk/debug/app-debug.apk
```

`tools/tv_install.py` 会读取并备份当前电视 InstallConfig，临时把 `config_content` 设为
`false`，用 `adb install -r` 安装，然后在 `finally` 中恢复原始 JSON 并逐字校验。
**不要在配置被改动期间重启电视**。已实测恢复后与原始值完全一致；如中断导致残留，
恢复 `tcl_install_config_original.json`，或改用“U 盘 → TCL 安全卫士 → 应用管理 →
应用安装 → 选 APK”。

Root/自动补音使用：

1. 在手机 root 管理器（本机 KernelSU）中允许“投屏补音”（已放行）。
2. 打开手机 App，在“声音范围”选择“只推视频/媒体声音”（默认）或“推送全部声音”；
   切换后需重新开始补音。
3. 滚到“自动化（手机端）”：
   - 勾选 **Root 模式**（不会立即要求 root）；
   - 需要无人值守自动补音时再勾选 **投屏连接后自动开始补音**；本机会检测实际 root。
4. 先让系统 Miracast 连上电视。自动补音开启时，新投屏连接会自动启动 root 采集；
   否则在手机 App 点“开始补音”，检测到 root 走直采，没有 root 自动走普通授权流程。

参考（TCL 安装拦截根因与绕过方式）：

- [halo-tv issue #117：tcl_mt5879_cn 安装校验链](https://github.com/Null9797/halo-tv/issues/117)
- [StudyOnTV issue #237：2026-12 固件仅剩 U 盘+安全卫士通道](https://github.com/chadyi/StudyOnTV/issues/237)
- [aerial-tv：tcl_mt5879_cn 设备与安装限制说明](https://github.com/pengchujin/aerial-tv/blob/main/docs/devices/tcl-mt5879-cn.md)
- [ffalcon-t982-debloat：LauncherStrategy 与临时禁用安装器的说明](https://github.com/bozhang0419/ffalcon-t982-debloat)

## 调试速查

```text
手机手动 Root 检测：
  logcat -d -s CastBridge | grep -E 'root check|root start|root sender|root sent|root notification'
  dumpsys media_projection                         # Root 视频应为空；Root 全部为 packageName android/uid 1000
  dumpsys window | grep -c SystemUIDialog          # 应为 0
  ps -A -o PID,UID,NAME,ARGS | grep -E 'castbridge|RootCaptureMain'
        # 视频：uid 0 RootCaptureMain media；全部：uid 1000 RootCaptureMain all
  run-as dev.dsh.castbridge cat shared_prefs/settings.xml | grep audio_all_sounds

手机自动补音：
  logcat -d -s CastBridge | grep -E 'display added|display removed|cast disconnected|auto-start root|root start sender'
  dumpsys activity services dev.dsh.castbridge      # CastMonitorService / BridgeService
  dumpsys display | grep -m1 activeDisplayState

电视：
  dumpsys activity services dev.dsh.castbridge      # isForeground=true/startForegroundCount
  logcat -d -s CastBridge | tail -30                # receiver session/track rate/track started/resume/packets
  dumpsys media.audio_flinger > 本地文件             # 不要直接接管道/head，先落文件
       查 Tracks of which N are active、本 App 轨 1323r/1440r/2880r 等和 Latency
TCL 自启动：python3 tools/tcl_appboot_whitelist.py status
```

Root 模式下 `su` 由 App 以自身 UID 调用；若 KSU 未放行会先等待授权，本机已授权。
如果 `root start sender service` 被拒绝，检查 root 授权和
`logcat -s CastBridge`；自动补音失败时建议先关闭再打开该复选框（重新检查 root）。

当前 1.7 的关键日志示例：

```text
root capture stderr: RootCaptureMain scope=media rate=48000 uid=0
root sender started 192.168.4.123:45678 rate=48000 ch=2 frames=480 session=9495 sounds=media
root capture stderr: RootCaptureMain scope=all rate=48000 uid=1000
root sender started 192.168.4.123:45678 rate=48000 ch=2 frames=480 session=3627 sounds=all
root check rc=0 ok=true out=uid=0(root) ... context=u:r:ksu:s0
receiver track rate=48000 ch=2 min=17320 buffer=17320 lowLatency=true perfMode=0
receiver track started, underrunCount=0
```
