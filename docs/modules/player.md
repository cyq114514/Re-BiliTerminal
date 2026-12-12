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

## IJK DASH 实验包（仅 Debug）

普通构建保留 `app/libs`。实验包使用 [BiliClassic 480e3a9](https://github.com/AktuelleKamera/BiliClassic/tree/480e3a95e84aad23737156babf6256a24a0a4f36/player/src/main/jniLibs) 的配套三库，参考该项目的 LocalStreamProxy 和 [IJK 分支](https://github.com/AktuelleKamera/ijkplayer) 的单文件 DASH 模式。未更换 Java 封装。原生库来自上游预编译产物，尚未复现其构建，发布前需另核对对应源码及许可。

```sh
./scripts/prepare-ijk-dash.sh
./gradlew -PijkDash :app:assembleDebug
```

准备脚本可传已有 BiliClassic Git 仓库路径，须包含上述提交。产物在 `app/build`，执行 clean 后需重新准备。用 ARM64 模拟器时追加 `-PemuArm64`，此时仅补齐 IJK 的 ARM64 库，不能据此认定其他 JNI 功能都可用。

- 选择内置播放器，普通投稿经 `PlayerApi.getOnlineVideo` 请求 fnval=4048 和 fourk=1。普通 AAC 配合同档优先 AVC，必要时选 HEVC。菜单按实际下发且通过筛选的视频轨去重。缺档时选择不高于请求值的最高可用档，没有合适组合时取 MP4。清晰度切换、换 P 和互动视频跳转走相同选轨规则。没有自动码率切换。
- 实验版全局、移动数据和 Wi-Fi 默认清晰度均增加 480P、720P 60帧、1080P 高码率、1080P 60帧、4K。60 帧档、4K 和 HEVC 要求开启硬解，且 Android 5.0 以上系统报告有支持该尺寸和帧率的解码器。默认仍为 360P。常规包仍只提供原三档默认值。
- `DashPlaybackProxy` 只监听回环地址，一个播放器对应一个随机路径。MPD 引用视频和音频两个本地端点，OkHttp 分别按源域设置媒体头、转发 Range，只跟随 B 站白名单域的 HTTPS 重定向（最多 3 跳），每跳重算媒体头。上游响应失败时，在写出本地响应头前尝试同轨备用地址。IJK 报错后重新取一次 durl 并走单文件代理。释放播放器时关闭代理。
- 实验包在整个进程中使用另一套 IJK 库。B 站番剧和短视频（含预缓冲）通过单文件代理播放，短视频继续使用原有候选地址重试和硬解回退。直播、第三方源和后台音频等没有接入此代理，需单独回归 HTTPS 和解码能力。验证真实投稿时检查长视频拖动、清晰度切换、切 P、后台恢复、弹幕同步以及失效链接回退。

### 原生仪器测试

准备一个支持 HTTP Range 的本地服务，在同一目录提供 15 秒的 H.264 视频 `v.mp4` 和 AAC 音频 `a.mp4`（独立 fMP4 文件）。例如用 FFmpeg 生成测试素材：

```sh
ffmpeg -f lavfi -i testsrc2=s=160x90:r=15:d=15 -f lavfi -i sine=duration=15 \
  -map 0:v -c:v libx264 -g 15 -movflags frag_keyframe+empty_moov+dash v.mp4 \
  -map 1:a -c:a aac -movflags frag_keyframe+empty_moov+dash a.mp4
adb reverse tcp:18936 tcp:18936
./gradlew -PijkDash -PemuArm64 :app:connectedDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.RobinNotBad.BiliClient.service.DashPlaybackTest \
  -Pandroid.testInstrumentationRunnerArguments.dashFixture=http://127.0.0.1:18936/
```

测试覆盖双轨识别、播放时钟、跳转至 9 秒、单文件打开和双轨首选地址返回 404 后的备用地址切换。没有传入素材地址时不运行该专项测试。

## 播放器按钮布局

- 从「内置播放器设置 → 播放器布局编辑器」进入，顶部切换编辑目标，不改变正在使用的播放器样式。新版、旧版各有竖屏、横屏、圆屏三份布局。圆屏适配优先于方向。预览只显示可编辑区，实际播放仍按视频类型、功能开关决定按钮是否出现。
- 拖到空白处移动，靠近网格吸附，拖到另一按钮上交换。小屏可先点选，再从「调整」列表换位。支持左右镜像、统一尺寸上限、不透明度和单键隐藏，保留播放、更多。隐藏按钮在编辑器中带删除线，可再次选中。尺寸受可用空间和间距限制。
- 「重置」只重置草稿，保存后删除当前方案并恢复原 XML。无配置或配置无效时沿用原布局。保存后重新进入播放页生效。首次编辑以规则网格为起点，未改动直接保存仍保留默认布局。
- Qookie 使用圆盘八槽换位。圆盘设置有独立入口。编辑后仍沿用原顺序串、显隐和随心功能设置。旧顺序只列部分按钮时，保存前提示补齐槽位。
- 回归时检查横竖屏来回切换、软旋转、长按音量、更多菜单、显隐、分 P、清晰度和直播。检查退出未保存、重置撤销、设置备份恢复。设备测试见 `PlayerLayoutEditorDeviceTest`，配置测试见 `PlayerLayoutConfigTest`。
