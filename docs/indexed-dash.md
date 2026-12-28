# 内置播放器：可选的索引式 DASH

DASH 默认关闭，未设置过的用户使用 MP4；已有手动保存的开关和实现选择保留。可在「设置 → 内置播放器设置 → 解码与渲染」手动开启 DASH，未另选实现时使用新版索引分段。可在「DASH 实现」切回原版，重新打开视频后生效。「记录 DASH 诊断」独立且默认关闭；显式开启后会保存固定事件名和数值，不写 URL、请求头、Cookie、账号或媒体标识。单文件在本机最多保留 8 次会话、256 KiB，用户可主动分享，不会自动上传。

## 起播预取

每轨 SIDX 解析完成后，代理独立预取起播段。续播和指定时间跳转按各轨时间轴选段，保留 IJK 在跳转前对第 0 段的探测。若索引探测已覆盖目标段，直接使用已有数据。首段沿用原来的相邻段合并上限，不额外缓存整段。

匹配的请求最多等待预取 1.2 秒，随后按原路径重试。上游首字节就绪后，未被接管的响应最多保留 3 秒。范围不符、索引回退或会话关闭时取消不再需要的预取。诊断中用 `startup_hit` 的请求编号关联 `range` 和 `first_body_ms`，检查双轨是否重叠。命中只表示复用上游响应，实际首帧仍需在设备上测量。

## 连续播放与相邻分片

普通索引模式会在同一条 Range 中顺带读取最多三个连续后继分片，视频上限 384 KiB，音频上限 48 KiB。过去即使第二片已经完整到达，播放器也要等第三、四片全部读完。100 毫秒后仍未读完时，代理会为第二片重新发起请求，后续请求又可能覆盖部分相同范围。

生产者现在每次读取后在同一把锁下公布已到达的字节数，后续只追加到该范围之外。读取方只在当前请求的最后一个字节也已到达时返回该区间。仍使用原来的 100 毫秒等待上限。缺失字节不会用零填充，也不会把不同响应拼成一个分片。没有调整队列容量、重试次数、连接池、302 校验、MP4 或并行选项。

### 对照方法

- `ContinuousSupplyTest` 使用回环 HTTP 验证提前 EOF、跳转和关闭时的隔离，以及 32 对合成分片的请求数。两对后启动的每对 85 毫秒消费模型仅用于诊断，不代表 IJK 实际缓冲。
- JVM 的 `AdjacentRangeBoundaryTest` 通过代理的回环 HTTP 地址取分片。合成上游分别在第二片到齐和还差一个字节时阻塞。前者必须命中，后者必须另取完整分片。两者都核验每个字节。
- Indexed DASH compatibility 的 `supply` 用例沿用隔离模拟器、临时 HTTPS 源与软件解码器。合成片长 48 秒，每片约 0.5 秒。第 20 片起每次媒体请求等待 535 毫秒，同一响应后继片之间间隔 60 毫秒。设备播放至 11 秒和 19 秒后各标记一个新视频请求。源端分别在响应体中途停供 1.4 秒，保持连接。该场景控制每次请求延迟，没有模拟固定带宽或断网重连。
- IJK 从红色起始画面定位到 6 秒的绿色画面，核验音频和播放时钟，再暂停、恢复。从约 8 秒至 38 秒记录 `BUFFER` 通知与 `QUEUE` 样本。样本依次包含设备单调时间、播放位置、视频和音频缓存时长（毫秒）及累计 Surface 帧数。重复开始通知在结束前只计一次。
- 中段必须采到蓝、红、绿三种指定画面，23 秒前后都要有正音频缓存。约 30 秒内容用时上限 42 秒，最多 6 次缓冲且合计不超过 9 秒，终点不能仍在缓冲。预算给两次共 2.8 秒的停供预留约三倍余量，另留时钟和调度开销。`SUPPLY` 按轨统计起始片序号 ≥20 的请求、源端实际写出的字节与区间重叠。每轨重复字节占比最多 20%，避免常态重取整个相邻区间。源端计时与设备单调时钟分开记录。

## Architecture and provenance

BiliClassic (AktuelleKamera/BiliClassic, d91aa33dd921f7f58dc981187d9e1ba8097443d3, GPL-3.0)
is the reference for API-source ordering, per-representation index discovery and
index-directed playback. The implementation keeps Re's packaged IJK, Java TLS checks,
player Activity, controls and decode selection. It does not transplant Classic's
WolfSSL trust behavior, native binaries, or system-decoder MPEG-TS route.

The current Re native FFmpeg does not consume a literal SegmentBase/indexRange:
a controlled test with the Git-matched x86 ELF produced identical HTTP ranges
with a BaseURL manifest, a SegmentBase manifest, and a deliberately unavailable
SegmentBase initialization URL. Thus the new core maps validated SIDX entries
to local bounded segment paths using compatible manifest structures. If the
index is unavailable, it uses the existing full-resource DASH semantics and
records the fallback. Signed URI reuse is short-lived and guarded by validators.
The same video and audio representations go to either engine.

The diagnostic `video_render_notification` event is the native notification
and is not a guarantee that a pixel has been presented. Device validation must
independently check the rendered target frame after seek and playback progression.
The configured cap is an IJK queue size, not the first-frame buffering gate.

## Reproducibility

Keep cold runs and same-process warm runs separate; randomize the paired order.
Match audio and video bytes separately, not just the displayed resolution.
Use the same start/seek position, decoder, device and network. Report cold and
warm first target frame, request count, 302s, request-stage timing, startup bytes,
memory and CPU, and keep failed trials. Distinguish live-service, emulator, and
host fixtures. Do not cite the host fixture as phone or watch performance.

### 可选的并行字节预读取

DASH 仍默认关闭；启用 DASH 时优先使用索引式实现。Android 5.0 及以上可另外手动打开「音视频并行请求与预读取（实验性）」，重新打开视频生效。关闭时（或 Android 4.4）继续沿用主线既有的两路起播响应预热；开启后改用有界、可增量消费的两路预读取，不同时运行两套预热，也不会修改 MP4 或原版 DASH。用户主动跳转时停止进一步预读取、保留已被播放器消费的响应，并用串行提交机制确保只处理最新位置。诊断默认关闭，可用原有导出入口做对照；此开关不保证所有设备、片源或网络均有收益。
