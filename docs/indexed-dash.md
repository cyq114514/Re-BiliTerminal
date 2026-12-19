# 内置播放器：可选的索引式 DASH

DASH 默认关闭，未设置过的用户使用 MP4；已有手动保存的开关和实现选择保留。可在「设置 → 内置播放器设置 → 解码与渲染」手动开启 DASH，未另选实现时使用新版索引分段。可在「DASH 实现」切回原版，重新打开视频后生效。「记录 DASH 诊断」独立且默认关闭；显式开启后会保存固定事件名和数值，不写 URL、请求头、Cookie、账号或媒体标识。单文件在本机最多保留 8 次会话、256 KiB，用户可主动分享，不会自动上传。

## 起播预取

每轨 SIDX 解析完成后，代理独立预取起播段。续播和指定时间跳转按各轨时间轴选段，保留 IJK 在跳转前对第 0 段的探测。若索引探测已覆盖目标段，直接使用已有数据。首段沿用原来的相邻段合并上限，不额外缓存整段。

匹配的请求最多等待预取 1.2 秒，随后按原路径重试。上游首字节就绪后，未被接管的响应最多保留 3 秒。范围不符、索引回退或会话关闭时取消不再需要的预取。诊断中用 `startup_hit` 的请求编号关联 `range` 和 `first_body_ms`，检查双轨是否重叠。命中只表示复用上游响应，实际首帧仍需在设备上测量。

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
