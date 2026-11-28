# BiliTerminal-RE / Revival 功能移植评估与 Plan

> 调研日期：2026-11-05  
> 目标项目：`Re-BiliTerminal-workspace-20261105`  
> 方式：短任务子代理分仓库取证 + 主代理逐项复核；只读分析，未构建、未运行 APK、未修改项目代码。

## 一、结论

**不建议合并任一仓库，也不建议引入 Kotlin 或替换播放内核。最佳路线是：以 Revival 的 Java 实现为低成本参考，以 RE 的独立策略类和 API 为功能参考，逐项用当前项目的 Java + XML 架构重写。**

首批推荐顺序：

1. **Wi-Fi / 移动数据独立默认画质**（Revival）
2. **跳到指定时间**（RE）
3. **横滑调进度灵敏度**（RE）
4. **AI 视频摘要**（RE）
5. **本地缓存视频断点续播**（RE；涉及本地行为变更，先确认）
6. **只读视频笔记**（RE）
7. **存储占用统计，再评估安全清理**（Revival；删除行为必须先确认）

`SAF 外置存储`、`跨稿件通用连播`、`触摸锁定`有价值，但影响面更大，应在前述功能分别验收后再做。`多线程下载`、`ExoPlayer 替换`、`兼容中继`、`整仓 Kotlin 重构`不进入近期计划。

## 二、仓库对比与移植成本

| 项目 | 核实状态 | 技术形态 | 适合借鉴 | 主要成本/风险 |
|---|---|---|---|---|
| `zisekongling/BiliTerminal-RE` | `main@0a53239d76e27c8e8d6d7531551a86c69a054e80`；556 commits；最近提交 `2026-11-04T22:08:12+08:00` | 基于 BiliClient 2.7.0；Kotlin + Java；`minSdk 19`；Java 17；功能面广 | 播放器策略、AI 摘要、视频笔记、本地续播、外观与下载策略 | 当前项目无 Kotlin 插件且使用 Java 11，不能整文件照搬；UI/Activity 多数需重写 |
| `jiabenguiyin/BiliTerminal-Revival` | `main@60d4559d58b47be22853f85ca9fc7204850c2747`；13 commits；最近提交 `2026-11-04T10:08:45+08:00` | Java；`compileSdk 33`；依赖与当前项目接近；额外含 SAF、ExoPlayer 等 | 分网络画质、存储管理、用户关系、举报、队列策略、SAF | 历史被压缩为 13 个提交，增量溯源不如 RE；不能整仓替换；部分实现跨播放器、数据库和存储全链路 |
| 当前 `Re-BiliTerminal` | README：1.2.8 / 20261103，基于 BiliClient 2.9.8；工作区还有未发布改动 | Java + XML；`minSdk 19`、`targetSdk 26`；Java 11；ijkplayer + 本地 DFM | 保留现有架构与已修复行为 | 当前播放器、弹幕、下载已有大量本地修复，整文件覆盖会回退这些修复 |

证据：

- RE 定位与 Kotlin 重构：`/tmp/BiliTerminal-RE/readme.md:16-18`
- RE 构建环境：`/tmp/BiliTerminal-RE/app/build.gradle:1-4,140-151`
- Revival 构建环境：`/tmp/rbt-revival/app/build.gradle:13-35,100-103,117-162`
- 当前项目定位：`readme.md:30-41,194-200`
- 当前构建环境：`app/build.gradle:26-44,88-91,101-138`

### 两处文档/代码不一致，不能照单全收

1. RE README 声称 DASH 合并“含 faststart 优化”（`readme.md:80`），但其 `MediaMerger.kt:19-21` 明确写着 **moov 在文件尾**，全仓检索也未发现实际 faststart 实现。因此“移植 faststart”没有可靠源码基础。
2. Revival README 写 Android 4.0.4 / API 15（`readme.md:32-42`），但 `app/build.gradle:28-35` 实际为 `minSdk 14`。不能把其兼容声明直接当作当前项目降级依据。

## 三、当前项目已有，不应重复移植

| 已有能力 | 当前项目证据 |
|---|---|
| 一键三连 | `LikeCoinFavApi.java:39-41`；`VideoInfoFragment.java:523-560` |
| 隐私模式 | `SettingPrefActivity.java:28-32`；`HistoryApi.java:86-88` |
| 推荐去重 | `RecommendActivity.java:31-37,69-71,84-95` |
| 后台播放、短视频、多账号、番剧选集/跳过、精细音量、横滑调进度 | `readme.md:67-96` |
| 动态带图/投票/话题/定时发布 | `DynamicApi.java:148-154`；`SendDynamicActivity.java:178-201,300-301` |
| DASH 音视频合并 | `DownloadService.java:180-182,568-600`；`MediaMerger.java` |
| Range 断点续传与长度校验 | `DownloadService.java:616-680` |
| 收藏夹纯音频队列 | `docs/更新日志.md:89-100`；`AudioPlayerService.java`、`AudioQueueApi.java` |
| 搜索排序/分类拖动、设置搜索、主题配色 | `readme.md:88-96` |
| 多 P/多集自动连播 | `PlayerActivity.java:1538-1539,4643-4650` |

**结论：不要依据两个仓库的 README 功能表直接建任务，必须先对当前源码去重。**

## 四、值得移植的功能分级

> P0/P1/P2/P3 是建议实施顺序，不是缺陷严重度。成本为相对级别：S=少量文件；M=单模块多文件；L=跨模块；XL=存储/播放器等全链路。

| 优先级 | 功能 | 来源与代码证据 | 价值 | 成本 | 移植判断 |
|---|---|---|---|---|---|
| P0 | Wi-Fi / 移动数据独立默认画质 | Revival `NetworkPlaybackQuality.java:9-18`；`PlaybackQualityPolicy.java:6-17` | 手表/旧手机流量与清晰度兼顾 | M | **首批推荐**；默认“跟随全局”，保证老用户行为不变；手动清晰度优先 |
| P0 | 跳到指定时间 | RE `PlayerSeekPolicies.kt:73-132` | 小屏拖进度困难，收益直接 | S-M | **首批推荐**；纯秒、`mm:ss`、`hh:mm:ss`，直播隐藏 |
| P0 | 横滑调进度灵敏度 | RE `PlayerSeekPolicies.kt:8-70` | 低 DPI/小屏防误跳 | S-M | **首批推荐**；默认 1.0x，不能改变现有手感 |
| P1 | AI 视频摘要 | RE `VideoInfoApi.java:265-279`；`VideoInfoFragment.kt:592-605` | 低成本内容增强 | S-M | **推荐**；复用当前 WBI/登录/弹窗，处理无摘要与多 P cid |
| P1 | 本地缓存视频断点续播 | RE `LocalVideoProgress.kt:14-43`；`VideoMetaManager.kt:65-102` | 离线观看核心能力 | L | **推荐但先确认行为**；仅 `TYPE_LOCAL`，绝不能改变在线“只信服务端”口径 |
| P1 | 存储占用统计 | Revival `AppStorageManager.java:50-63`；`SettingStorageActivity.java:37-38` | 老设备空间紧张 | M | **先做只读统计**；清理另过删除行为门禁 |
| P1（需确认） | 图片/临时文件安全清理 | Revival `AppStorageManager.java:64-98`；`SettingStorageActivity.java:52-61` | 可回收空间 | M | 白名单清理；不得误删视频、账号、记录；必须有二次确认与结果反馈 |
| P2 | 只读视频笔记 | RE `NoteApi.java:19-35,49-205,248-260` | 学习内容有价值 | L | API/模型多为 Java 可参考，UI 用 Java + XML 重写；先做文本/图片/时间标签，不做撰写 |
| P2 | 播放器触摸锁定 | RE `PlayerLockPolicy.kt`；`PlayerActivity.kt:1314-1462` | 手表防误触价值高 | L | 有价值但后置；会介入返回键、控制栏、字幕、手势和切集，需完整播放器回归 |
| P2 | 拉黑/移出黑名单 | Revival `UserRelationApi.java:49-51`；`UserRelationActions.java:85-104` | 补全用户关系操作 | M | 当前已有关注/取关，可最小扩展 act=5/6；未发现完整黑名单列表实现，不扩大为“黑名单中心” |
| P2 | 评论/视频/动态举报 | Revival `ReplyApi.java:369-463`；`VideoReportApi.java`；`DynamicReportApi.java` | 内容治理补全 | L | 可做，但需先实测接口、理由编号和官方证明分支；不保证静态代码仍可用 |
| P3 | SAF 外置 SD 卡 | Revival `VideoStorageUtil.java:32-35,67-74`；`SAF_PATCH_NOTES.md:15-43` | 存储扩展价值高 | XL | 独立专项；涉及新依赖、数据库、下载、扫描、播放、删除、授权失效，不与其他功能捆绑 |
| P3 | UP/合集/收藏/缓存通用连播 | Revival `CollectionPlaybackQueue.java:7-106`；`FavoritePlaybackSource.java`；`CachedPlaybackSnapshot.java` | 连播体验完整 | XL | 可复用纯队列策略思路，但当前已有新音频队列，先稳定并统一队列边界，避免两套状态机 |
| P3 | 创作中心稿件管理/删除 | Revival `CreatorArchiveApi.java:125-188`；`CreatorArchiveActivity.java:108-162` | 创作者有用 | L | 先只读列表；永久删除必须独立确认，不随普通功能一起上线 |
| 暂缓 | 本人弹幕边框 | Revival `SelfDanmakuStyle.java:7-47` | 体验增强 | L | 要改 DFM parser/model/renderer；当前弹幕刚经历多轮稳定性修复，暂不为装饰功能扩大风险 |
| 暂缓 | 分片多线程/并行下载 | RE `DownloadService.kt:1399-1416`；`SegmentDownloadPolicy.kt` | 可能提速 | XL | 当前已有可靠单连接续传；低端设备资源代价与文件损坏风险需基准证明，不默认移植 |
| 不做 | 兼容中继 | Revival `readme.md:28-42` | 弱网可用性 | 高 | 与当前“登录信息按域隔离、媒体链路不携带会话”的安全边界冲突，除非另行完成威胁建模 |
| 不做 | ExoPlayer 替换、整仓 Kotlin 化 | Revival `app/build.gradle:145-157`；RE `readme.md:18` | 架构变化 | 极高 | 不属于功能移植，且会覆盖当前 ijk/DFM 修复成果 |

## 五、串行实施 Plan

每阶段单独交付、单独验收，**不并行铺开**。后一阶段只有在前一阶段验收通过后才启动。每阶段均以最小 diff 实现，不整文件覆盖上游。

### 阶段 0：冻结基线与回归清单

- 保存当前工作区 diff，特别是未发布的番剧、音频队列、弹幕、搜索和 UI 修复。
- 建立播放器基线：在线视频、多 P、番剧、本地缓存、直播、后台恢复、横滑、±N 秒、弹幕同步。
- 建立下载基线：普通 MP4、DASH、多 P、暂停/继续、失败重试、本地删除。
- 当前没有 `testImplementation`，也未检索到 `*Test.java/*Test.kt`；若补 JUnit 属于新依赖，需先经用户确认。否则只能交付构建 + 真机证据，不能声称自动化覆盖。

**出口**：基线构建成功，核心路径有改前记录；若基线已有失败，先登记，不能把它算作移植后回归。

### 阶段 1：分网络默认画质（Revival）

- 用 Java 写纯策略：网络类型 `UNKNOWN/MOBILE/WIFI`，设置值“跟随全局/指定画质”。
- 手动选择清晰度始终覆盖网络默认值；未知网络、VPN 无法识别时回退原 `play_qn`。
- 全仓枚举 `play_qn` 读取点，只改**播放默认画质**；下载默认画质不在本阶段改变。
- 接入视频、番剧、短视频等实际播放入口，设置项同步进入设置搜索。

**验收**：Wi-Fi、移动数据、未知网络、手动覆盖、设置持久化、冷启动、短视频/长视频/番剧；下载画质保持不变。  
**回滚**：移除两个策略类与设置 UI，恢复原 `play_qn` 读取点。

### 阶段 2：播放器精确控制（RE，两个子批次串行）

**2A 跳到指定时间**

- Java 重写解析策略，不引入 Kotlin；支持全角冒号、非法段、溢出、超片长钳制。
- 复用现有统一 seek 入口，确保弹幕使用同一跳转链路；直播不显示入口。

**2B 横滑灵敏度**

- 默认 1.0x；提供有限档位，不开放任意浮点输入。
- 只缩放横滑换算，不改起滑阈值、缩放拖动画布、双击和 ±N 秒。

**验收**：非法输入不跳、暂停态跳转、跳转后弹幕不反复清空、放大画面拖动不冲突、直播无入口、默认手感不变。  
**回滚**：分别独立回滚 2A/2B，互不影响。

### 阶段 3：AI 视频摘要（RE）

- 在当前 `VideoInfoApi` 增加 conclusion 请求，复用现有 WBI 签名、Cookie 与错误处理。
- 详情页增加入口和加载态；使用当前选页对应 cid，不固定取第一 P。
- 明确处理未登录、无摘要、接口失败、视频切换后的迟到响应。

**验收**：有摘要/无摘要/未登录/断网/多 P/快速离开页面；不阻塞详情页打开。  
**回滚**：删除 API 方法和入口，其他详情逻辑不变。

### 阶段 4：本地缓存断点续播（RE，先确认行为）

推荐方案：在每个缓存目录写 `.video_meta.json`，只保存本地播放进度与必要元数据。相比修改下载数据库，它不需要数据库迁移，且目录移动时进度可随文件走。

- 仅作用于 `PlayerData.TYPE_LOCAL`；在线视频和番剧仍走当前服务端进度。
- 只移植进度所需模型与读写，不带入 `FolderManager`。
- 读写使用同一“已看完”判定；损坏 JSON 回退从头播；避免频繁重复写盘。
- 多 P 必须按实际目录/cid 隔离；退出、切后台、进程被杀分别验证。
- 需用户先决定：是否默认开启，以及隐私模式下是否禁止写本地进度。

**验收**：单文件、DASH、多 P、看到结尾、进度超过片长、损坏元数据、进程被杀、目录移动；在线番剧进度对照组完全不变。  
**回滚**：停用本地读写并删除新增调用；已写 `.video_meta.json` 是否清理由用户决定，不自动删用户文件。

### 阶段 5：只读视频笔记（RE）

- 复用其 Java API 解析思路，注意字符串形式的长笔记 ID，避免数字精度丢失。
- 新 Java + XML 页面，先支持文本、样式、图片、时间标签；不做撰写/编辑。
- 时间标签复用统一 seek；未登录、无笔记、79502/79503、网络失败分别提示。

**验收**：无笔记、纯文本、图片、时间标签、长 ID、异常响应、小屏滚动。  
**回滚**：移除笔记页面和详情入口，不影响专栏/动态解析。

### 阶段 6：存储统计与安全清理（Revival）

- 6A 只读统计：图片缓存、临时文件、更新包、可用空间；不删除任何内容。
- 6B 在用户同意删除行为后，才加入白名单清理；明确保留视频、登录账号、记录和用户自定义媒体目录。
- 清理放后台线程，有并发保护、二次确认、实际释放字节和失败数反馈。

**验收**：自定义目录与缓存目录重叠、符号链接/异常路径、并发点击、清理中退出、无权限、更新包路径变化；不得误删用户内容。  
**回滚**：6B 可直接移除清理按钮；6A 只读统计可独立保留。

### 后续独立专项

依次再评估：触摸锁定 → 拉黑/举报 → SAF → 通用连播 → 创作中心。每个专项必须重新做影响面分析，不能沿用本 Plan 直接动代码。

## 六、验证与交付要求

每一阶段交付都必须包含：

1. 变更摘要：文件与增删行数。
2. 验证证据：实际命令与输出、真机步骤与结果；不能只写“验证通过”。
3. 已知限制与未验证项：尤其是 API 19 老设备、低端手表内存、移动网络/VPN、B 站接口变化。
4. 下一步：用户需要安装的产物、复测路径与需提供的日志。
5. 回滚：该阶段最小反向 diff；不得通过整仓覆盖回滚，避免误伤后续已验收功能。

建议真机矩阵：现有 PJZ110 用于最新系统回归；至少再补一台 API 19-23 设备或模拟器。RE 自己也声明 API 19-23 只做静态审计、未真机验证（`RE/readme.md:175-181`），不能把上游声明当成兼容性证据。

## 七、许可与边界

- 两个来源仓库和当前项目均为 GPL-3.0，代码移植需保留版权、来源和许可声明。
- RE README 另注明界面为 CC BY-NC-SA（`RE/readme.md:185-191`）；复制界面资源、截图或设计资产前要单独核查，不等同于只复制 GPL 代码。
- 不改 `versionName/versionCode`、包名、签名、minSdk、ABI，除非用户另行明确要求。
- 不引入 Kotlin、ExoPlayer、DocumentFile、JUnit 等新依赖，除非对应阶段先说明必要性并经用户确认。

## 八、验证证据与未验证项

### 已实际执行的只读核查

```text
RE:      main 0a53239d76e27c8e8d6d7531551a86c69a054e80
         2026-11-04T22:08:12+08:00 | docs: 可选功能挂点表补上播放页接管片源一行
         556 commits
Revival: main 60d4559d58b47be22853f85ca9fc7204850c2747
         2026-11-04T10:08:45+08:00 | build: keep the Gradle wrapper executable on Linux
         13 commits
```

- 使用子代理分别复核 RE、Revival 和当前项目候选功能，主代理又直接读取了关键文件原文。
- 当前项目测试检索：`app/src` 下 `*Test.java`、`*Test.kt` 均为 0；Gradle 中 `testImplementation/androidTestImplementation/testOptions` 无命中。
- 项目源码改动：**0 文件**；仅生成本评估文档。

### 未验证项

- 未编译三个仓库，未安装或运行 RE/Revival APK，未真机验证其功能。
- 所有“接口可用、功能有效”均仅为源码可确认，不代表 2026-11-05 的 B 站线上接口仍可用。
- Revival 只有 13 个提交，未完整恢复其相对原 BiliClient 的全部历史增量。
- 当前项目存在未发布改动；本评估以当前工作树为准，不以 2026-11-01 的 Git HEAD 代替工作树。
- 对 AI 摘要、视频笔记、内容举报等“当前未发现”的结论来自全量关键词检索与相关路径精读，实施前仍应做一次入口级复核。

## 九、下一步需要用户决定

建议直接批准 **阶段 1 → 2A → 2B → 阶段 3** 作为第一串交付；每个阶段仍单独验收。

另外三项需要你明确选择：

1. 本地缓存续播是否默认开启，隐私模式下是否不写本地进度？
2. 存储功能是否只做只读统计，还是允许在白名单与二次确认下清理？
3. 是否允许为 SAF/测试设施新增依赖？未批准前对应专项不启动。

## 十、2026-11-28 增量复核（RE +697 commits）

> 方式：两仓库克隆到 `/tmp/re-eval-20261128/` 只读分析（部分克隆 RE、完整克隆 Revival），未运行其脚本；对照本仓库 1.3.9 工作树逐项 grep 去重。

**结论：Revival 无新增（仍 13 commits，HEAD `60d4559`），本评估第四/五节对其的分级全部维持原样；RE 自 2026-11-05 基线 `0a53239` 后新增 697 提交（至 26.11.28，155 个 feat），播放器已全面 Kotlin 化（`PlayerActivity.kt`），只能功能参考、Java 重写。**

### 已落地（本次按第十节结论直接实施）

| 修复 | 本仓库提交 | 来源 |
|---|---|---|
| DFM `recordRenderingTime` 空链表竞态：`removeFirst` → `pollFirst` | `6ab2566` | RE `33b979eb`（控制台崩溃 #416，真机栈） |
| `MediaMerger` DASH 合并前守卫 API<25 MediaMuxer B 帧 native 崩溃，新增 `RESULT_UNSUPPORTED` + 诚实文案 + `MediaMergerBFrameTest` | `ac3f621` | RE `d82db42b`（Android 5.1 真机复现） |

### 本仓库 1.3.9 已具备，RE 清单中无需再移植

分网络画质、跳到指定时间、横滑灵敏度、AI 摘要、本地缓存续播、视频笔记、空间内搜索、分享面板（视频/私信）、片头片尾跳过（`SegmentSkipController`）——均已在阶段 1~5 期间落地或原已有。

### RE 新增功能候选（按建议顺序，均需按第五节方式逐阶段验收）

| 顺序 | 功能 | RE 侧证据 | 成本 | 备注 |
|---|---|---|---|---|
| 1 | SponsorBlock 跳广告片段（默认关） | `api/SponsorBlockApi.kt`（221 行，哈希前缀查询不上传 BV、独立 OkHttpClient 不带 Cookie、失败返回空表） | M | 接入现有 `SegmentSkipController`，架构同构 |
| 2 | 拖动进度条缩略图预览 | `PlayerApi.java getVideoShot()`（Java 可直接参考，`x/player/videoshot`） | M | UI 接本仓库播放器手势层；圆屏价值一般 |
| 3 | 直播间榜单三榜（大航海/粉丝团/礼物价） | `LiveRankApi` 相关 feat（26.11.27~28） | M | 本仓库 `LiveApi.java` 无此块 |
| 4 | 私信会话级治理（免打扰/标已读/末条时间/聊天设置页） | 26.11.18~21 一批 message feat | M | 与 2026-11-27 已落地的私信撤回衔接 |
| 5 | 推荐流「减少推荐/屏蔽作者」+ 合集定位上次观看 + 收藏夹整夹全选 | 26.11.09~28 各一条 | S-M | 小功能，可打包一批 |
| 6 | 弹幕屏蔽词两侧同一套归一化（全角/键帽变体逃逸） | RE `2a1a33ae` | S | 先比对两侧屏蔽词实现是否同源 |

### 明确不移植（RE 新增中）

新版播放器界面/槽位布局/界面形态切换（整套 Kotlin 重构，与本仓库圆屏适配体系冲突）；灵动岛（RE 自己已「暂时关闭并隐藏入口」）；主题背景图/玻璃质感三档（MD3 视觉体系刚收口）；更新通道三档/静默下载（触碰 `update.json` 红线）；短信登录官方链路（登录态敏感面）。

### 验证记录

- 本次两项修复：`./gradlew :app:assembleDebug` 通过；`:app:testDebugUnitTest --rerun-tasks` 30 套件 / 264 用例 / 0 失败 0 跳过（含新增 3 用例）。
- `git diff --check`：`DrawHandler.java` 等被报 trailing whitespace 均为 index 本就 CRLF 的既有存储风格（`git ls-files --eol` 证实），非本次引入。
- CI：未推送，状态 NOT RUN。
