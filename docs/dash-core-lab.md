# DASH core lab

This branch is an A/B experiment, not a production default or an official release.
The experimental APK uses a separate app ID and refuses a local.properties file;
the dedicated signing key is disposable. The normal APK does not expose the
engine selector. No authenticated playback tokens, signed URL strings or headers
are written to the local report. The report is exported only on request.

## Architecture and provenance

BiliClassic (AktuelleKamera/BiliClassic, d91aa33dd921f7f58dc981187d9e1ba8097443d3, GPL-3.0)
is the reference for API-source ordering, per-representation index discovery and
index-directed playback. This branch keeps Re's packaged IJK, Java TLS checks,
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
The lab cap is an IJK queue size, not the first-frame buffering gate.

## Reproducibility

Keep cold runs and same-process warm runs separate; randomize the paired order.
Match audio and video bytes separately, not just the displayed resolution.
Use the same start/seek position, decoder, device and network. Report cold and
warm first target frame, request count, 302s, request-stage timing, startup bytes,
memory and CPU, and keep failed trials. Distinguish live-service, emulator, and
host fixtures. Do not cite the host fixture as phone or watch performance.
