# 下载与缓存（DownloadService 单 worker + download.db + DASH 合成）

> 什么时候读：改下载队列/断点续传/候选重试/DASH 合成/番剧缓存/下载通知/音频本地代理，或排查"队列卡死、假取消、半截文件、通知常驻"时。
> 路径约定：Java 路径省略前缀 `app/src/main/java/com/RobinNotBad/BiliClient/`；清单指 `app/src/main/AndroidManifest.xml`。

## 先读

| 文件 | 关键位置 | 为什么先读 |
| --- | --- | --- |
| `service/DownloadService.java`（1149 行） | 静态状态 `:58-64`；`onStartCommand:147`；单 worker 守卫 `:60,160-164`；`START_STICKY:452` | 下载的全部状态在**静态字段**里（`started/percent/state/section`），UI 直接读；worker 只能有一个 |
| 同上 | 入队 `startDownloadBangumi:961`、`startDownload:994,1035`、`startDownloadBatch:1085` | 三条入队路径 + 批量；`aid+cid` 去重在插库前做 |
| 同上 | `downFile:650`、`downloadFrom:669`、完成收尾 `:396-403`、异常收口 `:440-448` | 候选独立暂存，校验完整后原子替换；成功才删 DB 行 |
| 同上 | `downloadDashPair:600-631`（`MediaMerger.mergeAv:620`） | DASH 双流：视频/音频各下一份再 remux 成 `video.mp4` |
| `helper/sql/DownloadSqlHelper.java` | `download.db` 版本 6 `:13`；建表 `:17-33`；`onUpgrade:35-77` | 列语义：`state/type/qn/download_type/audio_url/epid/season_id/season_type`，v6 加 `media_url/media_headers`（第三方直链缓存）；迁移只 ALTER 不 drop |
| `model/DownloadSection.java` | 字段 `:21-31`；Cursor 兜底 `:32-75`；`isThirdDirect/mediaHeaderMap` | 旧库缺列时按 `getColumnIndex==-1` 兜底，读侧必须兼容 |
| 第三方源缓存（v6） | 入队 `DownloadService.startDownloadThird`；分派 `downloadThirdMedia`；直链 `downloadThird`/`buildDownloadHeaders`；HLS `source/play/HlsDownloader`；入口 `activity/source/SourceDetailActivity` 长按选集 + `ThirdPartyPlayback.resolve` | 两类：`third_mp4`（单文件直链）与 `third_hls`（m3u8 分片，3 并发 + AES-128 解密 + 顺序拼接，分片落 `集目录/segments/` 支持续传）；地址与请求头随任务落库，链接几小时即过期；`SAMPLE-AES`/`EXT-X-BYTERANGE` 明确不支持 |
| `util/MediaMerger.java` | 结果码 `:34-42`；能力边界 `:20-28` | 只 remux 不转码；**杜比 ec-3/FLAC 写不进去** |
| `util/FileUtil.java` | `getVideoDownloadPath:85-105`、`stringToFile:119` | 下载根目录、名称清理及 `.nomedia`；`DownloadDestination` 为新缓存补内容标识 |
| `service/AudioCacheProxy.java` | 上限 `:51`、`cacheDir:109`、`localUrl:131`（返回代理地址 `:134`）、`prefetch:138`、`startServer:185` | 音频本地代理（`audio_cache_v2`，默认80MB）——听歌不卡的关键件 |

## 允许改动

- 下载页/列表 UI、进度文案、批量删除交互（状态字符串 `none/downloading/error` 不改语义）。
- 缓存目录清理策略、`.nomedia` 开关（`save_ban_gallery`）、落盘路径设置项。
- 通知文案/进度刷新频率（ID 与 channel 不动）。
- 音频缓存的默认阈值与日志（`AudioCacheProxy.MAX_CACHE_BYTES`；显式档位由 `AudioCacheBudget` 解析）——改协议不行。

## 禁止 / 慎改（红线）

1. **单 worker 保证**（`:60,160-164`）：允许多 worker = 同一条目被两个线程重复下载、互删目录；`START_STICKY` 重投递正是靠这层挡住的。
2. **`download.db` 版本与列语义**（`DownloadSqlHelper:13-33`）：v5 新增 `epid/season_id/season_type`，v6 新增 `media_url/media_headers`（第三方直链缓存，B 站条目恒为空、语义不变）；`onUpgrade` 必须逐列独立 `ALTER`，**绝不 drop 表**（注释：用户几十条历史记录比一次结构修正重要）。降版本回滚 = 数据丢失。
3. **通知 ID 1027 / channel**（`:80-81`）：与后台播放 1028、音频 1029 共用同一通知空间（`PlaybackService:42-43`、`AudioPlayerService:87-88`），撞 ID 会互相覆盖。
4. **`START_STICKY` 与静态状态复位**（`:151-158,446-448`）：改返回值 = 进程被杀后队列不续跑；漏复位 `started` = 所有下载入口永远提示"队列已在进行中"，只能杀进程。
5. **候选和响应完整性**：不同候选不得拼接。没有可核验的资源版本，不发送 Range，也不接受 416；完整对象可原子发布，单个 206 续传区间只能写入未发布的暂存文件。
6. **`MediaMerger` 结果码与能力边界**（`:34-42`）：失败必须落 `error`，不能当成功；杜比/FLAC 音轨写不进去，别承诺"全格式合成"。
7. **`AudioCacheProxy` 代理协议**（`:134` `http://127.0.0.1:port/a?cid=`）：绑定地址只能 `127.0.0.1`；改 URL 形态 = 音频播放 404/卡顿。
8. **取消语义**（`:446-448`、`onDestroy:803-810`）：取消靠 `started=false` 让循环退出；直接 `interrupt/kill` worker 会让条目永久停在 `downloading`。

## 必查回归清单（按波及面排序）

- [ ] 中断恢复：默认从头下载。开启普通 MP4 续传后检查断流、进程重启、删除任务、清晰度变化和 416 回退，新候选不拼接旧字节；HLS 仍按独立分片恢复。
- [ ] 候选重试：首个候选 403/超时 → 自动换下一条（日志 `候选 i/n 失败`）；全部失败落 `error` 且不锁队列。
- [ ] 多分段/P 下载（`type=video_multi` + `child`）与重名去重；重复点"下载"提示已在队列。
- [ ] DASH 合成：1080P 高码率/4K → `video.mp4` 可播；人为制造合并失败 → 提示重新下载且条目为 `error`。
- [ ] 番剧单集缓存：`video_pgc` + `epid/season_type` 落库 → 下完本地播放（配合 `anime.md`）。
- [ ] 取消/删除/清空：下载中取消只清理本次传输的暂存文件；删除任务不动已有媒体，删除缓存请到本地列表。
- [ ] 前台通知：进度刷新、成功通知（`:396,495`）、退出后通知消失（`:488`）。
- [ ] 音频缓存：命中 `audio_cache_v2`、清理后重新缓存；听歌切曲不卡。
- [ ] 通知权限：声明了 `POST_NOTIFICATIONS`（清单 `:15`），但 targetSdk 26 无需运行时申请——真机 Android 13 表现【未核实】。

## 数据流要点

1. 入队：`aid+cid` 查重 → 插 DB（`state=none`）；worker 建目标目录，首次写入时使用 `.DOWNLOADING` 标记 → `start(-1)` → `onStartCommand` 立即 `startForeground(1027)`（`:149`）。
2. 单 worker：`WORKER_RUNNING.compareAndSet(false,true)`，重复 start/失败重试/`START_STICKY` 重投递都会被拒（`:160-164`）。
3. 取任务 `getFirst:871`：优先上次 `firstDown` 行，被删则回退全表；只跳过 `state=error`（`:887`）。
4. 现取流：播放地址不落库（几小时过期），每次下载现场取；候选来自 `PlayerApi.buildMediaCandidates`（官方 CDN 优先、PCDN 垫底）。
5. 逐候选 `downFile` → `CompletedDownload`：每个响应写到目标同目录的随机临时文件，非空且完整时才替换。新缓存目录由可读标题与 B 站内容标识或第三方直链摘要组成；旧目录不迁移，仍可从本地列表打开。
6. DASH：双轨在下载前检查 Android 版本；`downloadDashPair` 下载双轨后用 `mergeAv` 合并。写入音视频数据时显示百分比，写 MP4 文件尾和发布成品时分别显示「正在封装」「正在保存」，不提前显示完成。合并失败保留队列条目并提示原因。
7. 收尾：成品落盘并清除 `.DOWNLOADING` 后移除队列条目，成功通知打开视频缓存页或听歌模式；失败通知返回下载队列。取流失败的条目不阻断其余任务，队列收尾会报告取流失败的数量。封面在媒体落盘后尽力下载，失败不影响已保存的媒体；返回缓存页时会重扫本地文件。

在「缓存」页的「下载列表」右侧、听歌模式的「播放全部」右侧，以及下载列表的「批量」旁，点放大镜即可按标题或分集名在本机查找；再次打开搜索并点「清除」可恢复完整列表。搜索不联网、不改排序，也不改变连续播放队列。下载列表可先筛选再批量选择；进入批量模式后暂不可改筛选，以免误删。

## 普通 MP4 断点续传

「设置 → 下载与存储」可关闭「普通 MP4 断点续传」。只处理普通 UGC 单个媒体文件，多 P 各自独立。重试重新取播放地址；续传要求原始 durl 只有一段、格式为 MP4、大小已知、实际画质等于所选画质。多段内容不能只发布第一段为成功。无强 ETag 等验证依据时只能从头完整下载。

首选 HTTPS 地址的部分内容保存在应用 cacheDir，按队列 ID 隔离。旧版暂存头部仍可读取，只保留内容身份摘要和强 ETag。续传校验内容 ID、画质、总字节数、主机、端口、路径、原强 ETag、206 精确起点和区间长度，不在候选间拼接。CDN 返回的分段 206 只有通过上述校验才可继续；一次最多处理 48 个续传请求，累计等待响应头到 60 秒后不再开始下一次请求。传输已前进后中断只自动补一次。超时、错误响应或新候选失败不清掉旧暂存；拒绝续传时可尝试一次完整请求。

每个续传任务独占一个可取消的请求作用域。停止服务保留前缀，明确删除任务清掉对应暂存但保留已发布媒体。原子替换仍在缓存目标目录进行：终稿暂存失败时保留完整的私有副本，重试可直接重新保存，不需要再次下载。

不再把 256 MiB 当作单文件大小限制。启用前检查两处可用空间，最多保留 16 个有断点的任务，不为新任务删除其他前缀。私有暂存与最终保存可能同时占用接近两份文件的空间，同一分区也需要预留；空间不足时可走完整下载，或明确提示保存失败。Android 系统回收私有缓存后不能复用已丢失的前缀。

## 常见坑

- 1.2.4：worker 抛未捕获异常 → 线程池吞掉、`started` 仍为 true，之后所有下载入口只提示"队列已在进行中"，只能杀进程；现在所有出口都走 `try/finally` 复位。
- 1.2.4：下载页点返回曾被实现成"假取消"（直接 `finish()` 还弹失败）；取消必须走 `started=false` 语义。
- 曾每条任务重开一次 `download.db`（8 个静态方法各自 `new DownloadSqlHelper().close()`），已改成静态 helper 复用（`../更新日志.md:567-579`）。
- `MediaMerger` 注释建议"失败时保留双文件继续用"，但 `downloadDashPair` 的 `finally` 会删临时双轨（`:627-629`）并落 `error` —— 合并失败只能重下，改这块时两边要一起定。
- `.DOWNLOADING` 标记与 DB 状态必须同步：标记残留会让本地列表隐藏这一项。

## 相关文档

- `../变更记录-番剧缓存-20261114.md`、`../变更记录-缓存听歌与网络错误-20261114.md`
- `../architecture/data-flow.md`（下载/音频缓存数据流）、`../architecture/risk-map.md`
- `../audit/收藏夹音频播放-源码审计.md`、`../更新日志.md`（1.2.3 候选+Range、1.2.4 收尾逻辑、1.3.8 番剧缓存）

## 听歌快速加载的文件所有权

`AudioCacheProxy` 的既有默认目标仍为 **80MB**（best effort，活跃文件可暂时超出），新增可选档位不改变默认，也没有新增主动清理入口。听歌代理 URL 对每次 native 播放发放单独 source id；CID 仍是缓存键。服务持有 source 从 URL 发放到配对 IJK 实际 release 完成；setup 异常和换歌同样经过 AUDIO_OPS，旧释放不能释放新同 CID source。只有实际涉及文件的 Range 请求与预取持使用租约：先取得维护读锁，再领取文件租约，流与文件租约先关闭，最后释放维护读锁。共享每 CID 写锁继承既有网络读和下游写的持锁范围，同 CID 的不同代理连接可能互相等待；未新增主线程阻塞，真实弱网及多代代理性能待测。LRU 仅在无 source pin/使用租约时预留内部、规范正整数 CID.m4s 文件，维护失败尽力保留，不阻塞主线程。

关闭快速加载仍走原有直接播放及关闭后清理路径，但已有 source 在 native 退出前保留，必要时仅透传源站而不持文件租约或访问/写缓存；合法已开始的纯透传可在源退休、缓存清理后完成，但退休 URL 不再允许新请求。最后 source 退休后才允许原有关闭清理；真实文件请求先关闭再允许维护。发行前最后检查已启用且未隔离是本次许可的线性化点，若拒绝发行，则退本次 pin、释放维护读锁并按当前关闭状态合并触发原后台清理，避免关闭动作因短暂 pin 丢失；之后才关闭的已发行合法 source 仍由自己的 pin 保护。文件操作仅在系统 ApplicationInfo.dataDir 的规范 `cache/audio_cache_v2` 内执行，允许系统 dataDir 本身的路径别名，但 cache 与 audio 子目录不允许链接；正整数 CID 文件必须是规范普通文件，新前缀需父目录清单证明同名条目不存在（拒绝悬空链接、非普通文件及不可确认路径）。实际读取、追加及删除前再校验，无法确认就透传或跳过，不读写删除其内容。API19 Java 路径校验不是针对同 UID 外部并发改名的原子 O_NOFOLLOW；应用私有目录与进程租约用于正常并发安全。未知/链接文件不由此删除。native release 无法确认时进程内禁用新的缓存使用和淘汰（既有 source 可透传），退出进程自然重置，不用长期悬挂 source 引用换取删除许可。URL source id 是代次标识而非授权凭据。不承诺马上回收；选择的目标不是文件删除授权，其他主动清理需另验收。

### 音频缓存档位（显式选择）

「设置 → 下载与存储 → 音频缓存上限」可选自动、16MB、32MB、64MB、80MB。沿用原 #294 的 `cache_audio_limit_index` 中 0=自动、1=16、2=32、3=64，仅追加 4=80；缺失或无效值为 80（与旧正式版完全一致），读取不写入默认、不重新解释既有合法值。该键按整数档位验收备份/导入。大小口径为 MiB，界面沿用 MB。

点击选择只修改偏好，不触发清理或启动扫描。下一次原有后台前缀维护按当前档位决定安全 LRU 目标；改变档位会终止尚未进行的旧目标淘汰，之后再按新值维护。显式自动档在该后台维护时按设备内存及可信缓存分区 `StatFs` 判断：低 RAM 或有效 memoryClass≤64MB，或可信可用空间<512MiB，取16MB；否则32MB。已知正总容量下的0可用与未知统计不同，未知不会被当成低容量，固定档不探测设备空间。没有新的后台线程、额外权限或读取用户下载文件。

预算仍是尽力目标而非硬实时限制。实际文件删除沿用 #297 的规范私有目录、source pin、Range/预取 lease、每 CID reservation 和身份复核；活跃/未验证文件不因降低目标而失去保护，允许暂时超限。已淘汰的旧前缀在下次合法听歌时可正常回源；快速加载原开关、停用后的安全清理、播放方式及音量设置不改。

## 存储空间只读分类

「设置 → 下载与存储 → 存储空间占用」在后台单次遍历：应用内部 cache、主外置存储的本应用 cache，以及已配置且互不重叠的主共享存储视频/图片目录。递归发现的缓存 APK 单列；应用缓存中的 Glide 图片、音频代理缓存和其他文件分别统计。数值为文件逻辑长度，配置下载目录可能含其他文件，不代表逐文件归属或实际物理空间。

统计本身不创建目录、维护 .nomedia、读取文件内容或执行删除；本页不修改图片磁盘缓存上限（默认 64MB，可在设置中调整）或音频缓存上限（默认 80MB，可单独调整）。拒绝链接跳转、根目录重叠、宽泛目录及其他应用 Android 目录；无法验证的自定义目录（包括非主共享存储）及读取失败按类别注明：已取得的部分数据写“已计”，完全未取得的写“未取得”，只有确认为空才显示完整 0B。每次扫描共享最多 4096 个文件/目录、8 层深度及约 2 秒的协作时间预算；Android 4.4 的单次目录读取无法强制中断，预算在文件系统操作之间生效。离开页面取消，返回重新扫描；同一时间仅一个遍历任务，阻塞期间只保留最近一次待扫描请求。路径复核无法提供针对并发改名的原子快照，数值为估算。可用/设备总空间读取失败时显示“未取得”，不当成 0B。

本页另有「清理图片缓存」手动操作：只在前台通过实际确认弹窗授权，单一短生命周期后台任务调用 Glide 原有 `clearDiskCache()`。清理前只核查规范私有 `ApplicationInfo.dataDir/cache/image_manager_disk_cache` 下的可识别普通文件，拒绝缓存根或子目录链接、不可读取/搜索的目录和未知条目；Java 路径检查并非针对同 UID 并发改名的原子锁。不扫描或删除下载文件、音频缓存、其他路径、内存图片池、账号和设置；不会增加自动清理任务。返回后重新观察实际缓存状态，不承诺已释放的物理空间或图片不会重新生成。未确认离开页即取消；已经确认的工作可完成，离开的页面不重启统计。
