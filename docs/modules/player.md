# 播放器与媒体（6 条播放路径 + native 生命周期）

> 什么时候读：改 `PlayerActivity` / `JumpToPlayerActivity` / 弹幕 / 字幕 / 直播 / 后台播放 / 进度上报，或排查黑屏、退出卡死、native 泄漏时。
> 路径约定：Java 路径省略前缀 `app/src/main/java/com/RobinNotBad/BiliClient/`；清单指 `app/src/main/AndroidManifest.xml`。

## 先读

| 文件 | 关键位置 | 为什么先读 |
| --- | --- | --- |
| `activity/player/PlayerActivity.java`（6,544 行） | `onCreate:641` `getExtras:538` `MPPrepare:1684` `onPrepared:1869` `onPause:3827` `onStop:3866` `onDestroy:3893` | 单页承载全部内置播放的主体。**定向阅读法**：只读这 7 个方法 + 下一行的线程段，不要从头读 |
| 同上 | `PLAYER_OPS:1448` `retirePlayer:1458` `runAfterPlayerReleased:1474` `ijkSurface:168` | native release 线程模型与 Surface 单实例假设，播放页最高风险处 |
| `api/PlayerApi.java` | `startGettingUrl:173` `jumpToPlayer:762` `getVideo:353` `getVideoDash:309` `getBangumi:421` | 全部路径的统一入口；`jumpToPlayer` 按 SP `player` 二分内置/外部播放器 |
| `activity/video/JumpToPlayerActivity.java` | `launcher:41` `requestVideo:137` `jump:166` | 取流中转页：`isBangumi()` 走 PGC，否则投稿视频；退出补报去重在 `:68-78` |
| `model/PlayerData.java` | 类型枚举 `:11-16`；`durationMs:29`；`extraHeaders:56` | 跨层唯一契约（Parcelable），字段变动=四条链路同时抖动 |
| `service/PlaybackService.java` | `start:72` `stop:80`、通知 ID 1028 `:43` | 后台保活+通知遥控；回调直接调 `PlayerActivity.serviceTogglePlay:3750` |
| `activity/video/shortvideo/ShortVideoFeedFragment.java` | `dropPlayer:461` `applyPlayerOptions:419` `onDestroyView:1529` | 短视频是**另一套播放器实现**（TextureView + 单实例复用），改核心要改两处 |
| `helper/MediaSessionHelper.java` | 类注释 `:11-21` | API21+ 类型隔离层，解释了"点播放就闪退"的历史根因 |

## 允许改动

- 播放页内部 UI、手势、缩放、字幕渲染、清晰度选择弹层、错误提示文案。
- 弹幕渲染参数（字号/速度/透明度/最大行数/同屏上限）与屏蔽词逻辑（`PlayerActivity:3121-3206` 一带）。
- 新增播放器设置项（key 表范式：`activity/settings/SettingTerminalPlayerActivity.java:43`，同时守 `settings.md` 的 SP 规则）。
- 后台播放/通知文案、`PlayerSentinel` 阶段名（`:643,660,675,1863,1890`）。
- 投屏入口与遥控器（`cast/**`、`api/CastApi`、`activity/cast/**`）：只读 TV 端 playurl 与 SOAP，不碰 `PLAYER_OPS`/`ijkSurface`。
- 进度上报节流常量与日志（`PROGRESS_REPORT_INTERVAL_MS:306`），前提是不改去重语义。

## 禁止 / 慎改（红线）

1. **`PLAYER_OPS` 线程模型**（`:1448`）：改回主线程 `release()` = 退出/切清晰度 ANR（`:1442-1447` 注释写明这是历史 ANR 直接来源）；改多线程 = 新实例可能先于旧 release 建好，同一 `ijkSurface` 双挂 → 黑屏/泄漏。
2. **`ijkSurface` 单实例**（`:168,1472,1600`）：`setDisplay` 必须"先换新再放旧"，顺序反了播放器会持有已释放 Surface。
3. **`getExtras` 的 extra 键名**（`:538-640`）：`url/danmaku/title/aid/cid/mid/epid/seasonId/seasonType/durationMs/bvid/headers/third_party/third_danmaku_*/live_mode/progress/clipInfoList`，改名会同时打断跳转页、番剧、直播、第三方源四条链路。
4. **弹幕必须在主线程渲染**（`:763-785`、`streamDanmakuOnUi:2724`）：后台线程调 `streamDanmaku/prepare` 抛 `CalledFromWrongThreadException`，并中断同一 lambda 后面的 `setDisplay`，表现为"停在装填弹幕中 + 进度 00:00/00:00"（本地缓存弹幕分支曾如此）。
5. **MediaSession 不得搬回 PlayerActivity**：API21 类型进入 Activity 方法签名后，`BaseActivity:584` 的 EventBus `getMethods()` 反射在 4.4/5.0 抛 `NoClassDefFoundError` → 点播放闪退。
6. **进度上报口径**（`maybeReportProgress:2229`、`reportProgressNow:2244`、跳转页去重 `JumpToPlayerActivity:68-78`）：重复补报会把"看完 -1"冲成"看到最后一秒"；去掉去重会出现同秒两条参数相同的上报（真机日志已见）。
7. **后台播放语义**（`:3831-3835,3848`）：暂停态也起前台服务 = 通知常驻；`onResume` 不 `stop` = 通知残留。
8. **`loadLibrariesOnce:676` 与 `app/libs/*.so`**：so 不可重建，加载失败是 `SIGSEGV`，Java 层捕不到。
9. **媒体候选与请求头**：`buildMediaCandidates:213` 的 CDN 优先级、`mediaHeadersFor:288` 的 Cookie 出域规则，改错等于把 SESSDATA 发给第三方 PCDN（见 `network.md`）。

## 必查回归清单（按波及面排序）

- [ ] 6 条路径各播一次：在线 / 番剧 / 直播 / 本地缓存 / 第三方源 / 短视频。
- [ ] 切清晰度、切 P、换源；连续快速切 3 次（`switchToken:3890` 竞态守卫仍生效）。
- [ ] 后台播放 + 通知：开 `player_background` → Home → 通知可暂停/停止 → 回前台通知消失。
- [ ] 熄屏 / 来电 / 耳机拔出（`becomingNoisyReceiver:429`）；切后台再回来不黑屏（`surfaceLostWhileBackground:215` + `onResume:3843` 内 `:3851-3856`）。
- [ ] 弹幕四路：在线 protobuf / 本地 XML / 第三方弹弹play / Feed 模式；长按加速后弹幕不消失。
- [ ] 进度：普通视频退出、切后台、看完（-1）；番剧心跳；经跳转页退出不重复上报。
- [ ] 退出后无 native / 5 个 Timer（`:191`）泄漏；`PlayerSentinel` 不残留"异常退出"。
- [ ] 投屏：普通视频与番剧各投一次；退出遥控器页后电视继续播、顶部胶囊能回去；停止投屏电视停下。
- [ ] `-PemuArm64` 只用于 TLS 仪器化测试：该模式追加 `arm64-v8a`，而 ijk 无 arm64 so，播放相关必崩（`app/build.gradle:111-116`）。

## 数据流要点（6 条路径）

1. **在线投稿**：`VideoInfoFragment:795` → `startGettingUrl:173` → 跳转页 `getVideo:353` → `jumpToPlayer:762` → `PlayerActivity`（SP `player=terminalPlayer` 才内置，否则交给外部播放器）。
2. **番剧**：`BangumiInfoFragment:735` → 跳转页 `getBangumi:421`（PGC v2/v1，见 `anime.md`）→ 同上。
3. **直播**：`LiveInfoActivity:171` 取好地址后直接 `jumpToPlayer`，带 `live_mode`；弹幕走 WebSocket。
4. **本地**：`LocalListActivity:296` / `LocalPageChooseActivity:85` / `LocalVideoAdapter:105` → `jumpToPlayer`。
5. **第三方源**：`SourceDetailActivity:305` → `ThirdPartyPlayback.start` → `ThirdPartyPlayback:290` 调 `jumpToPlayer(data, true)` **强制内置**（外部播放器拿不到 Referer/UA）。
6. **短视频**：菜单 `MenuActivity:73` → `ShortVideoPlayerActivity` → `ShortVideoFeedFragment`，**不经过** `PlayerActivity`。
7. **投屏**（2026-12-05 新增）：播放页右侧「更多」里的投屏按钮 → `cast/CastDeviceDialog` 搜 SSDP 设备 → `api/CastApi` 取 TV 端 mp4 直链 → `cast/CastSession` 发 SOAP。手机端只暂停本地播放；遥控器页 `activity/cast/CastRemoteActivity` 只做遥控，**退出不结束投屏**；全局状态胶囊挂在 `BaseActivity`，开关 key `cast_capsule`。
音频另属 `AudioPlayerService` + `AudioPlayerActivity` 体系（通知 1029），不在本页。

## 互动视频回溯

- 从播放器「更多」进入「回到上一次选择」。仅在本次播放走过分支后出现，普通视频和作者禁回溯的剧情无入口。
- 手动选择成功才保留该选择点，自动分支不会覆盖。回溯恢复节点、显示选项时的时间点和选择前的剧情变量，不写入跨会话记录。
- 同片段直接回跳并重开选项；跨片段先取流，取流失败保留当前播放。已有地址但新片段首帧前报错时，尝试重新打开原片段。
- 回归：分支条件在回溯后重新判断；同片段、跨片段、取流失败、重选另一路、作者禁回溯；新旧/Qookie 控制栏。

## 视频投票（仅查看）

- 仅内置播放器的 B 站在线投稿支持。读公开弹幕视图 `/x/v2/dm/web/view` 的 `#VOTE#` 指令；不携带登录 Cookie，不影响普通弹幕、播放或自动暂停。
- 仅在对应播放时间窗口于「更多」显示投票入口（新旧布局及 Qookie）；手动点开可查看题目和票数，也可前往 B 站对应分 P 与时间位置投票。本应用不提交视频投票。
- 回归：`BV1Wy4y1m7Xu` 约 7:42 的投票、向前后拖动、切 P、切清晰度、弱网与无投票视频。

## 常见坑

- 切后台回来黑屏（1.2.3fix）：`surfaceChanged` 补挂载 + 暂停态 `seek(±1ms)` 强制重解一帧，与 `onResume` 的 250ms 恢复是两条互补路径。
- `onPrepared` 迟到（1.2.9）：必须按 `inBackground:225` 拦后台起播，否则退后台瞬间出声。
- 投屏期间**禁止写本地进度**（`castStarted` 守卫在 `maybeReportProgress/reportProgressNow` 首行）：手机是暂停态，退出播放页会把"投屏前"的旧位置写回服务端，覆盖电视上已看的进度。
- 投屏只覆盖 B 站在线视频与番剧：直播、本地文件、第三方源的投屏按钮在 `getExtras` 里直接隐藏；TV 接口把长视频切成多段时，DLNA 只能播第一段（已用 toast 明示）。
- 弹幕"整屏消失"/长按加速后反复消失（1.3.5）：已改成按播放位置投放，不要再引入"按墙钟推进"的假设。
- 顶栏渐隐黑不作用于播放页：`BaseActivity.setRound` 只挂 BaseActivity 子类，`PlayerActivity:153` 直接继承 `Activity`（`../更新日志.md:124`）。

## 相关文档

- `../architecture/risk-map.md`（高风险调用链全集）、`../architecture/data-flow.md`（播放链路时序）
- `../audit/弹幕消失-排查报告-20261105.md`、`../更新日志.md`（1.2.3 / 1.2.4 / 1.3.5 / 1.3.8）
- `../../app/AGENTS.md` §2（播放页强制约束）、`../development/commands.md`（构建与仪器化命令）

## 默认 IJK 与 DASH

Debug 和 Release 都从 `app/libs` 打包同一套新版 IJK（`libijkffmpeg.so`、`libijksdl.so`、
`libijkplayer.so`）。Debug 保留 ARMv7 和 x86，Release 保留 ARMv7，不加第二套播放器。
内置播放器、短视频和后台音频共用原 JNI 接口。内置点播默认使用 MP4。Android 4.4 及以上可手动开启 DASH，未另选实现时使用新版索引分段；没有可用 DASH 源或播放失败时沿用现有回退。升级保留明确保存的开关和实现选择，不读取更早的旧键。
开关位于「设置 → 内置播放器设置 → 解码与渲染 → 启用 DASH 播放」。关闭后，下次取流使用 MP4，画质偏好临时映射到不高于原值的单文件档位，重新开启时恢复原偏好。
直播和第三方直连不经过点播的 DASH 代理，下载和后台音频的独立取流策略不受开关控制。
原有 `-PijkDash`、`-PijkDashDual`、`-PijkDashUpstream`、`-PijkApi19` 开关不再参与选择。
`-PemuArm64` 仍仅用于需要 ARM64 模拟器的非播放器测试，未新增 ARM64 IJK。

- 直播原生网络在准备前报告 HTTP 状态 0、I/O 错误 -5，且现有备用线路用尽时，实验分支只允许一次同一可信 HTTPS:443 线路的 Java 传输恢复；不重新领流、不切换其他 CDN、不向额外域发送登录态。不跳跨域重定向、不放宽系统证书校验。不适用点播、番剧、直播已出画后掉线或非可信地址。
- Java 恢复的本地回环端口只接收随机会话路径。FLV 限直播从头读取；常规 TS/fMP4 HLS 每次重新请求播放列表并在本地重写引用，保留来源 URL 的相对解析和编码后的查询串。超限、跨域重定向、密钥 URI、LL-HLS 扩展或无法验证的媒体停止恢复。退出/重开前关闭回环、取消在途请求；仅记录路线类别、HTTP 状态及固定错误原因。

- 普通投稿和 B 站番剧开启 DASH 后请求 fnval=4048、fourk=1。普通 AAC 配合同档优先 AVC，必要时选 HEVC；
  缺档时选择不高于请求值的最高可用档，没有合适组合则回退 MP4。不自动切换码率。
- DASH 默认档位仍为 360P。自动选档时，60 帧档、4K 和 HEVC 必须有已启用且支持对应尺寸和帧率的硬件解码器。
- 内置播放器手动切换画质时，服务端已下发所选档位、音视频流可用但未通过设备解码能力检查的档位可在风险提示后仅尝试本次。仍要求精确匹配档位，权限与流地址校验不变；不写入默认画质，不影响自动选档或设置中的强制画质。
- 内置点播启用 IJK 的精确跳转，协调目标附近的音频和视频帧；单次原生等待超时设为 750 毫秒，直播和纯音频不启用。暂停态跳转仍等待解码完成或画面提交，不把解封装完成当作画面已刷新。
- `DashPlaybackProxy` 只监听回环地址，分别按源域设置媒体头、转发 Range、跟随受限 HTTPS 重定向，
  并在写响应头前尝试同轨备用地址；IJK 报错后仍走一次 durl 回退。

### 源码重建与包校验

原生库来自 [AktuelleKamera/ijkplayer fcd780d](https://github.com/AktuelleKamera/ijkplayer/commit/fcd780d737aa71ff4bd50f23353b77f73ab6a655)
和 [wolfSSL 3c5eead](https://github.com/wolfSSL/wolfssl/tree/3c5eead44904df64e6a5a1f4ebdce377d35a849a) 构建（wolfSSL 的 [GPLv3 许可全文](../../app/src/main/res/raw/wolfssl_gpl_v3.txt) 随应用提供），以 API 19 为 JNI 兼容目标。此版本包含大尺寸 YUV 纹理渲染和 EGL 恢复修复。
原有 ARMv7、x86 库使用 macOS 版 NDK r10e（Rosetta）构建。内部短 SIDX 引用提前结束修复
沿用同一 API 19 兼容补丁、IJK/wolfSSL 源码版本和 FFmpeg 配置，回补
[FFmpeg f606872ed0e2224c6809870c2116273f768a80b0](https://github.com/FFmpeg/FFmpeg/commit/f606872ed0e2224c6809870c2116273f768a80b0)
（jiangjie，2024-09-02，FFmpeg 原有 LGPL 许可）：在重开分片解封装器**之前**清除旧的
is_restart_needed 标志，以便探测一个内部短分片时能正确设置下一分片标志。
未整体升级 FFmpeg、改变解码选项或默认 DASH/并行设置。
在 Linux x86_64 使用官方 NDK r10e 归档
（SHA-256：`ee5f405f3b57c4f5c3b3b8b5d495ae12b660e03d2112e4ed5c728d349f1e520c`）可重建：

```sh
export ANDROID_NDK_R10E=/path/to/android-ndk-r10e
./scripts/ijk-api19/prepare-ijk-api19-lab.sh x86 app/build/ijk-api19
./scripts/ijk-api19/prepare-ijk-api19-lab.sh armv7a app/build/ijk-api19
python3 scripts/ijk-api19/stage-ijk-api19.py app/build/ijk-api19 app/libs app/build/ijk-verified armeabi-v7a x86
./gradlew :app:assembleDebug :app:assembleRelease
python3 scripts/ijk-api19/verify-ijk-package.py app/build/outputs/apk/debug/app-debug.apk armeabi-v7a x86
```

重建验证目录不替换正在使用的库。升级时应核对源码与补丁、ELF 依赖和两种 ABI 的实际运行结果，
再只更新 `app/libs` 内三件 IJK 文件及 `scripts/ijk-api19/prebuilt` 对应的构建记录、有效配置和校验清单。入库的配置快照去掉行尾空白并归一化临时目录，原始配置哈希仍保留。
CI 核对打包输入 SHA-256、APK 架构与库名，不打包独立的 DASH 旁路库。
新版保留 VP9 软解/Opus、VP8、H.263、MPEG‑4 Part 2、FLV、HLS、WebM 和 MPEG-TS，
使用 Android 系统 CA 验证 HTTPS。旧库的 RTMPE/RTMPTE 不在此构建中；不能据此认定旧协议完全等价。
真实直播可起播，但现有模拟器未通过 10 分钟实时长播，尚无真机结论。

### 短分片提前完成回归

合成夹具使用 404.6875 秒 H.264/404.671333 秒静音 AAC，84/81 条完整 SIDX 引用、
视频第 24 条仅一帧（119.75 秒，0.0625 秒，合法 free box 补齐 24430 字节）。
主机使用相同 FFmpeg 4.4.8 和精确旧 IJK dashdec.c，在生产分析参数
analyzeduration=100、每次 HTTP 206 完整的条件下，旧代码 rc=0 却只解出
119.75/119.765333 秒；仅该上游顺序修复后解到 404.625/404.629333 秒。
无短片段对照双方通过；把短片段移到 179.75 秒时旧代码改在约 180 秒结束。
这些为主机解封装证据，不是 Android 或真实 B 站播放证明。

Indexed DASH compatibility 的短引用固定用例分别在 API19/21/28（API19 仅关闭并行）
使用已打包 IJK，按生产历史起播路径从 110 秒真实定位，必须自然播放过第 24 条并
读取绿色 Surface 像素、真实音频渲染和 122 秒之后的时钟；不得在此过程中跳过短引用
或出现提前完成。随后真实定位 397 秒，必须看到蓝色末段像素与真正完成回调；同时
校验首个定位阶段并行模式实际是否消费预取，以及源端第 24、25 条与轨道末尾的
完整 Range 证据。完整原有 AU、DASH、MP4、缓存、触控门禁仍保留。该候选的 Android
设备结果必须由实际 CI 独立提供，不以任何主机结果标记通过。

实际 #354 的 Indexed DASH CI（[52983885148](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52983885148)）：
API21/28 的并行关闭、开启四组均真实跨过 122 秒并在约 404.45 秒完成，有原始
Surface、音频和 Range 证据；API19 AU/UGC 已通过，原有首次 DASH 设置检查被
“Unfortunately, Email has stopped.” 系统窗口遮挡，短引用用例尚未执行。原始
失败截图保存在该运行的 API19 产物。仅在 fresh fenced CORE19 的首次 OFF 等待中，
原有 7 秒期限内，精确系统 Email APK、独占 UID、唯一 CRASHED 进程及同 PID
的受限 /proc 身份（PID/Tgid、UID、cmdline、前后 starttime 一致）、同一活跃系统
窗体和唯一系统 OK 控件全部证实后，允许一次关闭该已知
无关崩溃窗口。必须保留原始遮挡截图、独立完整收据并验证同一真实设置窗体恢复
焦点且原开关为 OFF；后续设置及所有播放器断言照常执行。不可重跑失败断言、
禁用系统应用或把未知/应用自身崩溃标成基础设施故障。API19 的
getRunningAppProcesses 会排除 CRASHED 进程；如同 PID 的 proc 身份不可读或不符，
按未知失败处理，不能凭弹窗文字关闭。此次专门处置在实际设备
发生该弹窗并验证回归前仍为未验证；未出现弹窗只代表未覆盖该处置。

### 原生仪器测试

准备一个支持 HTTP Range 的本地服务，在同一目录提供 15 秒的 H.264 视频 `v.mp4` 和 AAC 音频 `a.mp4`（独立 fMP4 文件）。例如用 FFmpeg 生成测试素材：

```sh
ffmpeg -f lavfi -i testsrc2=s=160x90:r=15:d=15 -f lavfi -i sine=duration=15 \
  -map 0:v -c:v libx264 -g 15 -movflags frag_keyframe+empty_moov+dash v.mp4 \
  -map 1:a -c:a aac -movflags frag_keyframe+empty_moov+dash a.mp4
adb reverse tcp:18936 tcp:18936
./gradlew :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.RobinNotBad.BiliClient.service.DashPlaybackTest \
  -Pandroid.testInstrumentationRunnerArguments.dashFixture=http://127.0.0.1:18936/
```

测试覆盖双轨识别、播放时钟、非关键帧跳转至 9.35 秒后的解码回调与时钟恢复、单文件打开和双轨首选地址返回 404 后的备用地址切换。没有传入素材地址时不运行该专项测试。
上游源码候选可用相同的 Range 服务另提供 VP9 + Opus 的 WebM，并额外设置
`-Pandroid.testInstrumentationRunnerArguments.vp9Fixture=http://127.0.0.1:18936/vp9.webm`。
这个回归主动关闭 MediaCodec，检查 VP9、Opus 解码器以及实际解出的 VP9 帧。旧系统矩阵的纯视频
样片不能直接用于此用例；用 `ffprobe` 确认样片同时包含视频和音频轨：

```sh
ffmpeg -f lavfi -i testsrc2=s=176x144:r=15:d=4 -f lavfi -i sine=frequency=523:sample_rate=48000 \
  -map 0:v:0 -map 1:a:0 -c:v libvpx-vp9 -c:a libopus -shortest vp9.webm
ffprobe -v error -show_entries stream=codec_name,codec_type -of csv=p=0 vp9.webm
# vp9,video
# opus,audio
```

#### Android 4.4 兼容验收

在带 x86 镜像的 Android 4.4（API 19）模拟器上，用同一个 Range 服务提供 H.264 MP4。API 19
没有 `adb reverse`，原生 Android 模拟器访问宿主机使用 `10.0.2.2`。测试依赖 Dalvik 的原生
Instrumentation，避免 AndroidX runner 在应用初始化前无法加载 tracing 类。

```sh
./gradlew -PkitkatIjkTest :app:assembleDebug :app:assembleDebugAndroidTest
adb -s <api19-serial> install --no-streaming -r -t app/build/outputs/apk/debug/app-debug.apk
adb -s <api19-serial> install --no-streaming -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s <api19-serial> shell am instrument -w -r -e kitkatFixture http://10.0.2.2:18936/v.mp4 \
  com.RobinNotBad.BiliClient.re.test.test/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest
```

该用例检查 KitKat 支持手动开启 DASH 且默认使用单文件，并验证原生库加载、软件解码和播放进度。
首次运行以上命令测试 MP4。再用同一条命令在测试类名前加 `-e legacyDashAudio http://10.0.2.2:18936/a.mp4`，
使用上面的 15 秒双轨样片验证代理生成的 MPD、音视频双轨识别和播放时钟。
可传 `-e legacyExpectedSdk 21` 测 Android 5.0；x86 模拟器不替代 ARMv7 真机验证。

## 圆屏音频歌词阅读

手动纵向滑动或转表冠时固定选中的歌词行，不随播放时钟移动。结束触摸或最后一次有效表冠操作后 5 秒恢复跟随；分数表冠输入和边缘处持续操作也会延续阅读。当前播放器实际接受进度拖动后，立即回到目标时间的歌词，再以真实播放时钟更新。原横纵手势互斥、方屏布局和现有播放器控制路径不变。同一首歌的旧页面、取消的拖动或被替换的 native 实例不能重置新页面的歌词阅读。

## 播放器按钮布局

- 从「内置播放器设置 → 播放器布局编辑器」进入，顶部切换编辑目标，不改变正在使用的播放器样式。新版、旧版各有竖屏、横屏、圆屏三份布局。圆屏适配优先于方向。预览只显示可编辑区，实际播放仍按视频类型、功能开关决定按钮是否出现。
- 拖到空白处移动，靠近网格吸附，拖到另一按钮上交换。小屏可先点选，再从「调整」列表换位。支持左右镜像、统一尺寸上限、不透明度和单键隐藏，保留播放、更多。隐藏按钮在编辑器中带删除线，可再次选中。尺寸受可用空间和间距限制。
- 点选侧边按钮可单独设尺寸上限，不改变其他按钮、时间文字和进度条的位置。只改尺寸时保留播放页原布局；已移动、隐藏或调整不透明度的方案继续使用自定义布局。实际尺寸不会超过该设备为按钮留出的空间。
- 「重置」只重置草稿，保存后删除当前方案并恢复原 XML。无配置或配置无效时沿用原布局。保存后重新进入播放页生效。首次编辑以规则网格为起点，未改动直接保存仍保留默认布局。
- Qookie 使用圆盘八槽换位。圆盘设置有独立入口。编辑后仍沿用原顺序串、显隐和随心功能设置。旧顺序只列部分按钮时，保存前提示补齐槽位。
- 回归时检查横竖屏来回切换、软旋转、长按音量、更多菜单、显隐、分 P、清晰度和直播。检查退出未保存、重置撤销、设置备份恢复。设备测试见 `PlayerLayoutEditorDeviceTest`，配置测试见 `PlayerLayoutConfigTest`。

## 内置点播启动与重试

- 普通视频和官方番剧优先启动播放器，弹幕、字幕等附加请求在后台执行。弹幕晚到时对齐当前进度。
- 普通视频和官方番剧在跳转页取流超过 25 秒可点击重试。每次请求使用独立的播放参数，超时后旧请求的结果会被丢弃。
- 播放页等待画面或 IJK 准备时，5 秒后可点播放键重新取流。前台准备超过 25 秒，或 DASH 报错时，每次起播最多自动重取一次单文件。仅缺少画面 Surface 时直接提示重试。手动重试沿用清晰度和进度，重新按 DASH 设置取流。直播、第三方源和本地播放不走该取流策略。
- 复测时分别模拟取流断网、音视频主地址返回 403、准备中退出和恢复网络后重试。检查只启动一次、进度保留、切 P 后旧请求不覆盖新视频。实验室开启「调试日志落文件」后，按 `ijk-load` 查看地址、准备和首帧耗时，按 `ijk-proxy` 查看音视频候选序号和 HTTP 状态，按 `ijk-err` 查看播放器错误码。

### 手表更多菜单与时间跳转

- 普通和 Qookie 的「更多」展开时暂停控制栏自动隐藏，手动收起后恢复计时。
- 进度跳转保留数字键盘，并提供「插入冒号」按钮，可输入总秒数、`mm:ss` 或 `hh:mm:ss`。

- 画质菜单以实际选轨或服务端明确返回的档位为准；未知不猜测。已知降档在首帧后提示，网络画质偏好与兼容回退不变。

### 短视频的推荐来源

「设置 → 推荐与搜索 → 短视频使用首页推荐」下次进入短视频时生效。默认关闭，保留原竖屏信息流；开启后复用首页的 App／网页推荐和 UP 主、标题屏蔽规则，只把普通投稿接到短视频播放器。两个入口的 App 推荐分页游标相互独立。首页推荐来源播到末尾时继续取下一批，不转去拉相关推荐；被屏蔽或去重导致空页时，一次最多向下试三页，不把暂时无内容当作永久到底。

此入口参考 [BiliTerminal-RE 的短视频来源说明](https://github.com/zisekongling/BiliTerminal-RE/blob/b8d7219816a8a9cddb54ca29f4daeb8d5b761fd6/docs/FEATURES.md)，沿用本仓库自己的 Java 播放、推荐和取流实现。

短视频长按触发倍速后锁住这一次滑动，松手或系统取消时恢复之前的倍速；没有进入倍速时，上下刷和其他手势不变。仍沿用本项目的 2 倍档与「长按倍速」开关。

### 增强短视频加载策略（Fork）

「设置 → 实验室 → 短视频」默认开启，下次进入短视频生效。在线短视频和下一条预缓冲都优先用会话自己的本地代理。每个候选和每次跳转只接受已有官方媒体域名的 HTTPS 地址，实际连接时校验全部 DNS 记录。最多跟随三次跳转，不携带账号 Cookie。没有合格地址时显示取流失败，不把被拒绝的链接交给原生播放器直连。

关闭后恢复原策略，Android 6.0 以下先尝试原生直连，较新系统沿用原单文件代理。普通视频、DASH、本地缓存和后台音频不使用这个实验开关。

### 直播音画错位的手动恢复

直播与点播 DASH 使用不同取流路径。「更多」中的刷新图标（或 qookie
直播详情里的「重连直播」）只在直播使用：详情操作区可固定显示，需滚动时
置于原可复制信息之前。点选进入独立的短确认框；最终确认后才重建当前直播播放器，短暂中断
播放并尝试清除旧的缓冲与音画时钟。保留当前线路及已有的安全重连流程，
不会改动 DASH、并行请求、解码/音频输出配置或自动延迟。
它不是音频延迟滑块，也不保证能修复源站或物理音频设备造成的固定偏差。

手动确认只属于当前播放器实例。退出页面、切换实例、取消或重复点击
不允许触发晚到的重连。点播功能不显示该入口。既有的暂停/继续、
错误重试、自动安全降级均保留。

设备测试沿用 `scripts/live-recovery-qa/run-device.sh` 的本地合成视频、
真实 IJK 与经过验证的临时 TLS 中转。测试源仅监听宿主 127.0.0.1:18753；
隔离模拟器使用同端口精确 adb reverse，拒绝已有映射及 TCP 端口别名、
不覆盖或清理其他映射，退出时核对并删除本次映射。TLS 仍验证原合成域名与
临时 CA，不修改生产域名信任或 CI 防火墙、无线隔离。原 65s/73s 设备门禁、旧能力 URL
失效和过期回调断言保留。独立 manual lane 覆盖三种配置：实际 240×240 方屏有效
显示尺寸、原生 384×384 圆屏 AVD 的 1.8 倍 qookie UI，以及同一圆屏 AVD
临时调整到 240×240/160dpi 的强制圆屏 1.8 倍 UI（核对并恢复显示设置，
不是 OEM 真机），测量控件及物理安全区、
发送真实触摸后验证同线路重连；同一 UI turn 内制造取消/关闭后晚到点击，
验证退后台关闭相关弹窗、重复点击不重建、点播无入口，确认后立即退出并
经过播放器 FIFO 与主线程排空不启动新实例。仅指定修复分支运行这两种
额外设备验收。模拟器显示与中转验证不等同于实际扬声器同步计量；
物理偏差及本次用户报告根因仍须单独验证。
