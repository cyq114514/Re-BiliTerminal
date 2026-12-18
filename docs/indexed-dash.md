# 内置播放器：可选的索引式 DASH

DASH 和新版索引分段实现默认开启；已明确关闭 DASH 或选用原版的设置保留。可在「设置 → 内置播放器设置 → 解码与渲染」关闭 DASH 以改用 MP4，或把「DASH 实现」切回原版，重新打开视频后生效。「记录 DASH 诊断」独立且默认关闭；显式开启后会保存固定事件名和数值，不写 URL、请求头、Cookie、账号或媒体标识。单文件在本机最多保留 8 次会话、256 KiB，用户可主动分享，不会自动上传。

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
