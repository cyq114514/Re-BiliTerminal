#!/usr/bin/env python3
"""Authoritative-format synthetic artifact builders for SimulatedShardBackend & fault injection.

Every file emitted here satisfies the EXACT real repository validators (`evidence.py`,
`verify-watch-later-standard.py`, `hiwear_fixture_ime_host.py`, `junit_evidence.py`,
`check_offline_feed_log.py`, `run-menu-glyph-fixture.sh`, `external-mp4-fixture/run.sh`,
and Clannad ISO BMFF MP4 container validation) — ZERO shortcut stubs.
"""
import hashlib
import importlib.util
import json
from pathlib import Path
import struct
import sys
import zlib

ROOT = Path(__file__).resolve().parents[2]
for extra in (ROOT / "scripts", ROOT / "scripts/legacy-resources", ROOT / "scripts/ui"):
    if str(extra) not in sys.path:
        sys.path.insert(0, str(extra))

from ui_shards.safe_io import build_valid_mp4_bytes

_WL_SPEC = importlib.util.spec_from_file_location(
    "verify_watch_later_standard_mod",
    ROOT / "scripts/ui/verify-watch-later-standard.py",
)
VERIFY_WATCH_LATER = importlib.util.module_from_spec(_WL_SPEC)
_WL_SPEC.loader.exec_module(VERIFY_WATCH_LATER)

_BASE_PNG_CACHE = {}


def _png_chunk(tag: bytes, payload: bytes) -> bytes:
    return struct.pack(">I", len(payload)) + tag + payload + struct.pack(">I", zlib.crc32(tag + payload) & 0xFFFFFFFF)


def make_high_contrast_png(width: int = 384, height: int = 384, tag_text: str = "base") -> bytes:
    """Build a valid 8-bit RGB PNG (non-transparent, high-contrast across center ink box) with unique digest."""
    key = (width, height)
    if key not in _BASE_PNG_CACHE:
        # Alternate dark (20,20,20) and light (235,235,235) pixels across every row so ANY ink rect
        # of size >= 8x8 has contrast 215 >= 20 and >= 8 dark + >= 8 light pixels.
        row_pixels = bytearray(width * 3)
        for x in range(width):
            v = 235 if (x % 2 == 0) else 20
            row_pixels[3 * x] = v
            row_pixels[3 * x + 1] = v
            row_pixels[3 * x + 2] = v
        row_a = b"\x00" + bytes(row_pixels)
        row_pixels_b = bytearray(width * 3)
        for x in range(width):
            v = 20 if (x % 2 == 0) else 235
            row_pixels_b[3 * x] = v
            row_pixels_b[3 * x + 1] = v
            row_pixels_b[3 * x + 2] = v
        row_b = b"\x00" + bytes(row_pixels_b)
        raw = b"".join(row_a if (y % 2 == 0) else row_b for y in range(height))
        ihdr = _png_chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0))
        idat = _png_chunk(b"IDAT", zlib.compress(raw, level=1))
        _BASE_PNG_CACHE[key] = (ihdr, idat)
    ihdr, idat = _BASE_PNG_CACHE[key]
    # Ancillary tEXt chunk (lowercase 't' -> bit 5 set) gives each frame a unique SHA-256 while remaining
    # 100% valid under evidence.screenshot() and evidence.decoded_account_ink().
    txt = _png_chunk(b"tEXt", b"FrameTag\x00" + tag_text.encode("ascii", "replace"))
    iend = _png_chunk(b"IEND", b"")
    return b"\x89PNG\r\n\x1a\n" + ihdr + idat + txt + iend


def make_blank_png(width: int = 384, height: int = 384, tag_text: str = "blank") -> bytes:
    """Build a valid RGB PNG with uniform flat gray pixels (fails decoded_account_ink contrast check)."""
    row = b"\x00" + bytes([128, 128, 128] * width)
    raw = row * height
    return (
        b"\x89PNG\r\n\x1a\n"
        + _png_chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 2, 0, 0, 0))
        + _png_chunk(b"IDAT", zlib.compress(raw, level=1))
        + _png_chunk(b"tEXt", b"FrameTag\x00" + tag_text.encode("ascii", "replace"))
        + _png_chunk(b"IEND", b"")
    )


def _status2(msg: str) -> str:
    return f"INSTRUMENTATION_STATUS: stream=\n{msg}\nINSTRUMENTATION_STATUS_CODE: 2\n"


def _watch_later_method_block(name: str, current: int, numtests: int, code: int) -> str:
    return (
        f"INSTRUMENTATION_STATUS: class={VERIFY_WATCH_LATER.CLASS}\n"
        f"INSTRUMENTATION_STATUS: current={current}\n"
        "INSTRUMENTATION_STATUS: id=AndroidJUnitRunner\n"
        f"INSTRUMENTATION_STATUS: numtests={numtests}\n"
        f"INSTRUMENTATION_STATUS: stream={'.' if code == 0 else ''}\n"
        f"INSTRUMENTATION_STATUS: test={name}\n"
        f"INSTRUMENTATION_STATUS_CODE: {code}\n"
    )


def _watch_later_scale_stream(mode: str, shape: str, scale: str, width: int, height: int, png_digest: str):
    """Emit exact ordered WATCH_LATER_* status2 stream + set of required PNG filenames for one scale."""
    prefix = f"watch-later-{shape}-{scale}-{mode}"
    lines = []
    names = []

    def add_stage(st):
        lines.append(_status2(f"WATCH_LATER_STAGE {prefix} {st}"))

    def add_frame(fname, diagnostic=False):
        names.append(f"{prefix}-{fname}.png")
        tail = "diagnostic" if diagnostic else "score=0.92 contrast=180.0"
        lines.append(_status2(f"WATCH_LATER_FRAME {prefix}-{fname} {width}x{height} {png_digest} {tail}"))

    def add_pair(base):
        add_frame(f"{base}-first", diagnostic=False)
        add_frame(base, diagnostic=False)

    if mode == "options":
        lines.append(_status2(f"WATCH_LATER_LIST {prefix} fits=0:0:0>0:0:0"))
        add_frame("last-card", diagnostic=True)
        add_stage("last-back")
        add_frame("first-card", diagnostic=True)
        add_frame("opened", diagnostic=True)
        lines.append(_status2(f"WATCH_LATER_CROWN {prefix} overflow=0 direction=none before=0:0:0 after=0:0:0"))
        for i in range(4):
            add_pair(f"option{i}")
            add_stage(f"option{i}")
        add_pair("cancel")
        add_stage("cancel")
        if scale == "100":
            add_stage("ordinary")
        add_stage("complete")
    else:
        if scale == "100":
            add_stage("filter")
        add_stage("ordinary")
        add_pair("confirm")
        for st in ("cancelled", "failed", "success"):
            add_pair(st)
            add_stage(st)
        for st in ("read-http", "read-null-row", "read-missing-aid", "read-zero-aid", "read-null-list"):
            add_stage(st)
        add_pair("malformed")
        add_pair("reread")
        add_stage("reread")
        for st in ("http-failed", "missing-failed", "null-failed", "deferred", "repeated"):
            add_pair(st)
            add_stage(st)
        add_stage("complete")

    return "".join(lines), names


def emit_watch_later_artifacts(attempt_dir: Path, device_info: dict, numtests: int, *, fail_gate: bool = False):
    """Write real Watch Later PNGs + transcript blocks + verified watch-later-evidence.json."""
    shots_dir = attempt_dir / "screenshots"
    shots_dir.mkdir(exist_ok=True)
    width, height = 384, 384
    shape = "round"
    png_data = make_high_contrast_png(width, height, tag_text=f"wl-{attempt_dir.name}")
    png_sha = hashlib.sha256(png_data).hexdigest()

    parts = []
    all_names = set()
    for idx, (method, (mode, scales)) in enumerate(VERIFY_WATCH_LATER.METHODS.items(), 1):
        parts.append(_watch_later_method_block(method, idx, numtests, 1))
        for scale in scales:
            stream_chunk, names = _watch_later_scale_stream(mode, shape, scale, width, height, png_sha)
            parts.append(stream_chunk)
            all_names.update(names)
        parts.append(_watch_later_method_block(method, idx, numtests, 0))

    for fname in sorted(all_names):
        (shots_dir / fname).write_bytes(png_data)

    if fail_gate:
        # Remove one required PNG so authoritative verify_standard() fails cleanly!
        victim = sorted(all_names)[0]
        (shots_dir / victim).unlink()
        receipt = {"status": "FAIL", "reason": "injected missing Watch Later PNG", "diagnostic_pngs": []}
        (attempt_dir / "watch-later-evidence.json").write_text(json.dumps(receipt, indent=2) + "\n", encoding="utf-8")
        return "".join(parts), 2

    return "".join(parts), 0


def finalize_watch_later_receipt(attempt_dir: Path, device_info: dict):
    """Run the REAL verify-watch-later-standard.py verify_standard() on disk and write watch-later-evidence.json."""
    transcript = (attempt_dir / "instrumentation.txt").read_text(encoding="utf-8")
    receipt = VERIFY_WATCH_LATER.verify_standard(device_info, transcript, attempt_dir / "screenshots")
    (attempt_dir / "watch-later-evidence.json").write_text(json.dumps(receipt, indent=2) + "\n", encoding="utf-8")
    return receipt


def emit_hiwear_manual_artifacts(attempt_dir: Path, *, fail_gate: bool = False):
    """Write real 5-line HIWEAR_FRAME/HIWEAR_MANUAL receipts + 16 distinct valid PNGs."""
    shots_dir = attempt_dir / "screenshots"
    shots_dir.mkdir(exist_ok=True)
    hm_dir = attempt_dir / "hiwear-manual"
    hm_dir.mkdir(exist_ok=True)
    width, height = 384, 384
    stages = ("entry", "before", "loaded", "bottom")

    for shape, scale in (("square", "100"), ("round", "180")):
        lines = []
        for idx, stage in enumerate(stages):
            p1 = make_high_contrast_png(width, height, tag_text=f"hm-{shape}-{scale}-{stage}-first-{attempt_dir.name}")
            p2 = make_high_contrast_png(width, height, tag_text=f"hm-{shape}-{scale}-{stage}-second-{attempt_dir.name}")
            d1 = hashlib.sha256(p1).hexdigest()
            d2 = hashlib.sha256(p2).hexdigest()
            (shots_dir / f"hiwear-{shape}-{scale}-{stage}-first.png").write_bytes(p1)
            (shots_dir / f"hiwear-{shape}-{scale}-{stage}.png").write_bytes(p2)
            owner = 1001 if idx == 0 else 1002
            scroll = 0 if idx < 3 else 120
            lines.append(
                f"HIWEAR_FRAME {shape}-{scale} {stage} sha={d1},{d2} px={width}x{height} "
                f"owner={owner} window=42 ink=120,120,260,260 q=900,910 contrast=200,205 scroll={scroll}"
            )
        lines.append(
            f"HIWEAR_MANUAL {shape}-{scale} reads=4 explicit=true denial=true retired=true touch=true crown=true "
            "density=320 owners=2001,2002,2003 restored=true"
        )
        (hm_dir / f"hiwear-{shape}-{scale}.txt").write_text("\n".join(lines) + "\n", encoding="utf-8")

    if fail_gate:
        # Corrupt one PNG byte so evidence.verify_hiwear_files() rejects digest mismatch!
        target = shots_dir / "hiwear-round-180-bottom.png"
        target.write_bytes(make_high_contrast_png(width, height, tag_text="tampered-manual"))
        return 2
    return 0


def emit_hiwear_account_artifacts(attempt_dir: Path, *, fail_gate: bool = False):
    """Write real ACCOUNT_UI_FRAME/ACCOUNT_UI sidecars + 32 valid high-contrast PNGs + transcript lines."""
    shots_dir = attempt_dir / "screenshots"
    shots_dir.mkdir(exist_ok=True)
    hm_dir = attempt_dir / "hiwear-manual"
    hm_dir.mkdir(exist_ok=True)
    width, height = 128, 128
    stages = ("remember", "trust", "remember-on", "provider", "challenge", "trust-on", "history-file", "history")
    checked = (0, 0, 1, 1, -1, 1, -1, -1)
    consents = (0, 0, 1, 1, 1, 2, 0, 0)

    # Stable insetGeometry matching evidence.account_frames() for native=1 (128x128):
    # origin=0, top=16, deep=-10, shallow=0, height=96, inset=20 -> pads for 4 probes:
    # (16,96): t=4, b=4; (16,95): t=4, b=3; (16,94): t=4, b=2; (19,88): t=1, b=0
    inset_geom = "0,16,-10,0,96,20,4,4,4,3,4,2,1,0"
    transcript_parts = []

    for shape, scale in (("square", "100"), ("round", "180")):
        logical = "1" if shape == "round" else "0"
        records = []
        for idx, (stage, chk, cons) in enumerate(zip(stages, checked, consents)):
            p1 = make_high_contrast_png(width, height, tag_text=f"ha-{shape}-{scale}-{stage}-first-{attempt_dir.name}")
            p2 = make_high_contrast_png(width, height, tag_text=f"ha-{shape}-{scale}-{stage}-second-{attempt_dir.name}")
            d1 = hashlib.sha256(p1).hexdigest()
            d2 = hashlib.sha256(p2).hexdigest()
            (shots_dir / f"hiwear-account-{shape}-{scale}-{stage}-first.png").write_bytes(p1)
            (shots_dir / f"hiwear-account-{shape}-{scale}-{stage}.png").write_bytes(p2)
            owner = 3001 if idx < 6 else 3002
            window = 51 if idx < 6 else 52
            rec = (
                f"ACCOUNT_UI_FRAME account-{shape}-{scale} {stage} sha={d1},{d2} px={width}x{height} "
                f"owner={owner} window={window} native=1 logical={logical} "
                "viewport=24,24,104,104 point=64,64 ink=44,44,84,84 "
                f"q=900,910 contrast=200,205 checked={chk} consentMask={cons} scroll=0"
            )
            records.append(rec)
            transcript_parts.append(_status2(rec))
        summary = (
            f"ACCOUNT_UI account-{shape}-{scale} consent=true mfa=true cancelled=true replaced=true "
            f"backup=true history=true exported=true sharedChooser=true restored=true stableInsets=true "
            f"insetGeometry={inset_geom} width={width} height={height} "
            "fixtureImeCommits=8 imeRestored=true stockHandwriting=NOT_RUN"
        )
        records.append(summary)
        transcript_parts.append(_status2(summary))
        (hm_dir / f"hiwear-account-{shape}-{scale}.txt").write_text("\n".join(records) + "\n", encoding="utf-8")

    if fail_gate:
        # Replace one account PNG with a blank low-contrast image -> fails decoded_account_ink/digest!
        (shots_dir / "hiwear-account-round-180-history.png").write_bytes(make_blank_png(width, height, tag_text="blank"))
        return "".join(transcript_parts), 2
    return "".join(transcript_parts), 0


def emit_hiwear_ime_receipt(attempt_dir: Path, lane_plan: dict, ctx, serial: str, *, fail_gate: bool = False):
    """Write real schema-v2 hiwear-ime-host.json matching scripts/ui/hiwear_fixture_ime_host.py."""
    binding = {
        "serial": serial,
        "api": str(lane_plan["api"]),
        "profile": lane_plan["device_id"],
        "avd": lane_plan["profile"],
        "deviceProfile": lane_plan["profile"],
        "nativeRound": lane_plan["round"],
        "workflow": f"{ctx.candidate['repository']}/{lane_plan['workflow']}@refs/pull/{ctx.candidate['pr']}/merge",
        "sha": ctx.candidate["merge"],
        "run": str(ctx.run),
        "attempt": str(ctx.run_attempt),
    }
    snap = {
        "default": "com.google.android.inputmethod.latin/.LatinIME",
        "enabled": ["com.google.android.inputmethod.latin/.LatinIME"],
        "enabled_setting": "com.google.android.inputmethod.latin/.LatinIME",
        "installed": [
            "com.google.android.inputmethod.latin/.LatinIME",
            "com.RobinNotBad.BiliClient.re.test.test/com.RobinNotBad.BiliClient.hiwear.HiwearFixtureImeService",
        ],
        "subtype": "null",
        "system_packages": ["com.google.android.inputmethod.latin"],
        "test_packages": ["com.RobinNotBad.BiliClient.re.test.test"],
    }
    bad_snap = dict(snap, default="com.RobinNotBad.BiliClient.re.test.test/com.RobinNotBad.BiliClient.hiwear.HiwearFixtureImeService")
    payload = {
        "schema": 2,
        "route": "hosted-wear-30",
        "binding": binding,
        "original": snap,
        "originalHidden": True,
        "observed": bad_snap if fail_gate else snap,
        "observedHidden": True,
        "restored": snap,
        "restoredHidden": True,
        "instrumentationExit": 0,
        "state": "fallback-red" if fail_gate else "verified",
    }
    (attempt_dir / "hiwear-ime-host.json").write_text(json.dumps(payload, sort_keys=True, indent=2) + "\n", encoding="utf-8")
    return 2 if fail_gate else 0


_MP4_CACHE = {}


def _make_clannad_mp4_and_probe(width: int, height: int, duration_seconds: float):
    """Build a genuine decodable MP4 (preferring real ffmpeg when present, else Photo-JPEG ISO BMFF MP4)."""
    import shutil
    import subprocess
    import tempfile

    key = (width, height, duration_seconds)
    if key in _MP4_CACHE:
        return _MP4_CACHE[key]

    mp4_bytes = None
    ffmpeg_bin = shutil.which("ffmpeg")
    if ffmpeg_bin:
        with tempfile.TemporaryDirectory(prefix="rebili-sim-mp4-") as tmp:
            out_path = Path(tmp) / "clip.mp4"
            for vcodec_args in (
                ["-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p"],
                ["-c:v", "mpeg4", "-pix_fmt", "yuv420p"],
                ["-c:v", "mjpeg"],
            ):
                proc = subprocess.run(
                    [
                        ffmpeg_bin, "-hide_banner", "-loglevel", "error", "-y",
                        "-f", "lavfi", "-i", f"color=c=blue:s={width}x{height}:r=2",
                        "-t", f"{duration_seconds:.3f}",
                        *vcodec_args, "-movflags", "+faststart", "-an",
                        str(out_path),
                    ],
                    capture_output=True, text=True, timeout=30, check=False,
                )
                if proc.returncode == 0 and out_path.is_file() and out_path.stat().st_size > 1000:
                    mp4_bytes = out_path.read_bytes()
                    break

    if mp4_bytes is None:
        mp4_bytes = build_valid_mp4_bytes(width=width, height=height, duration_seconds=duration_seconds)

    probe_json = {
        "streams": [{"width": width, "height": height}],
        "format": {"duration": f"{duration_seconds:.3f}"},
    }
    ffprobe_bin = shutil.which("ffprobe")
    if ffprobe_bin:
        with tempfile.TemporaryDirectory(prefix="rebili-sim-probe-") as tmp:
            p = Path(tmp) / "clip.mp4"
            p.write_bytes(mp4_bytes)
            proc = subprocess.run(
                [ffprobe_bin, "-v", "error", "-select_streams", "v:0",
                 "-show_entries", "stream=width,height:format=duration", "-of", "json", str(p)],
                capture_output=True, text=True, timeout=20, check=False,
            )
            if proc.returncode == 0 and (proc.stdout or "").strip():
                probe_json = json.loads(proc.stdout)

    _MP4_CACHE[key] = (mp4_bytes, probe_json)
    return mp4_bytes, probe_json


def emit_clannad_artifacts(attempt_dir: Path, *, fail_gate: bool = False):
    """Write real Clannad decodable MP4 files + ffprobe JSON sidecars + status.txt."""
    rec_dir = attempt_dir / "clannad-recordings"
    rec_dir.mkdir(exist_ok=True)
    status_lines = []
    for theme, dur in (("day", 3.5), ("night", 4.0)):
        name = f"rebili-clannad-{theme}-180.mp4"
        mp4_path = rec_dir / name
        if fail_gate and theme == "night":
            status_lines.append(f"{name} unavailable or invalid (invalid-metadata); native recording NOT VERIFIED")
            continue
        raw, probe_json = _make_clannad_mp4_and_probe(384, 384, dur)
        mp4_path.write_bytes(raw)
        (rec_dir / f"{name}.json").write_text(json.dumps(probe_json, indent=2) + "\n", encoding="utf-8")
        status_lines.append(f"{name} verified original video container")
    (rec_dir / "status.txt").write_text("\n".join(status_lines) + "\n", encoding="utf-8")
    return 2 if fail_gate else 0


def emit_menu_glyphs_artifacts(attempt_dir: Path, write_junit_fn, *, fail_gate: bool = False):
    """Write real menu-glyphs XML + instrumentation.txt + 4 valid PNGs matching run-menu-glyph-fixture.sh."""
    mg_dir = attempt_dir / "menu-glyphs"
    mg_dir.mkdir(exist_ok=True)
    cls = "com.RobinNotBad.BiliClient.ui.MenuMediaGlyphDeviceTest"
    method = "menuMediaGlyphsAreDistinctAndNavigate"
    write_junit_fn(
        mg_dir / "TEST-menu-glyphs.xml",
        {f"{cls}#{method}": "FAIL" if fail_gate else "PASS"},
        suite_name="menu-glyphs",
    )
    inst_lines = [
        f"INSTRUMENTATION_STATUS: class={cls}",
        f"INSTRUMENTATION_STATUS: test={method}",
        "INSTRUMENTATION_STATUS_CODE: 1",
        f"INSTRUMENTATION_STATUS: class={cls}",
        f"INSTRUMENTATION_STATUS: test={method}",
        f"INSTRUMENTATION_STATUS_CODE: {'-2' if fail_gate else '0'}",
        "INSTRUMENTATION_RESULT: stream=",
        "FAILURES!!!" if fail_gate else "OK (1 test)",
        "INSTRUMENTATION_CODE: -1",
    ]
    (mg_dir / "instrumentation.txt").write_text("\n".join(inst_lines) + "\n", encoding="utf-8")
    for variant in ("", "-2col-short_video", "-2col-follow_videos", "-2col-movie"):
        fname = f"menu-media-round{variant}-180.png"
        (mg_dir / fname).write_bytes(make_high_contrast_png(384, 384, tag_text=f"mg-{variant}-{attempt_dir.name}"))
    return 1 if fail_gate else 0


def emit_offline_feed_artifacts(attempt_dir: Path, *, fail_gate: bool = False):
    """Write real offline-feed-path-audit.json + offline-cache-fixture.sha256."""
    mp4_sha = hashlib.sha256(f"offline-mp4:{attempt_dir.name}".encode()).hexdigest()
    ts_sha = hashlib.sha256(f"offline-ts:{attempt_dir.name}".encode()).hexdigest()
    (attempt_dir / "offline-cache-fixture.sha256").write_text(
        f"{mp4_sha}  offline-cache-fixture.mp4\n{ts_sha}  offline-cache-fixture.ts\n",
        encoding="utf-8",
    )
    payload = (
        {
            "complete_window": True,
            "marker_counts": {"ready": 1, "begin": 1, "end": 1, "drain": 1},
            "markers_ordered": True,
            "capture_status": "ok",
            "harness_sentinels_match": True,
            "raw_line_count": 42,
            "captured_lines": 18,
            "private_path_matches": 0,
            "native_source_log_records": 4,
            "source_basename_matches": 0,
            "result": "PASS",
        }
        if not fail_gate
        else {
            "complete_window": True,
            "marker_counts": {"ready": 1, "begin": 1, "end": 1, "drain": 1},
            "markers_ordered": True,
            "capture_status": "ok",
            "harness_sentinels_match": True,
            "raw_line_count": 42,
            "captured_lines": 18,
            "private_path_matches": 2,
            "native_source_log_records": 4,
            "source_basename_matches": 1,
            "result": "FAIL",
            "reason": "injected private path leak",
        }
    )
    (attempt_dir / "offline-feed-path-audit.json").write_text(json.dumps(payload, sort_keys=True, indent=2) + "\n", encoding="utf-8")
    return 1 if fail_gate else 0


def emit_external_mp4_artifacts(attempt_dir: Path, api: int, *, fail_gate: bool = False):
    """Write real external-mp4/run.txt + external-mp4-api30.png matching external-mp4-fixture/run.sh."""
    ext_dir = attempt_dir / "external-mp4"
    ext_dir.mkdir(exist_ok=True)
    if fail_gate:
        text = (
            f"API {api}, player uid=10123, provider uid=10124\n"
            "Observed fixture handoff: denied\n"
            "The native player never rendered the generated fixture\n"
        )
        (ext_dir / "run.txt").write_text(text, encoding="utf-8")
        (ext_dir / f"external-mp4-api{api}-granted-diagnostics.txt").write_text("failure diagnostic\n", encoding="utf-8")
        return 1
    text = (
        f"API {api}, player uid=10123, provider uid=10124\n"
        "Observed fixture handoff: denied\n"
        "Rejected denied without opening the provider or resuming PlayerActivity\n"
        "Observed fixture handoff: revoked\n"
        "Rejected revoked without opening the provider or resuming PlayerActivity\n"
        "Observed fixture handoff: granted\n"
        "Different-UID granted MP4 rendered; denied and revoked cases did not open the provider.\n"
    )
    (ext_dir / "run.txt").write_text(text, encoding="utf-8")
    (ext_dir / f"external-mp4-api{api}.png").write_bytes(make_high_contrast_png(384, 384, tag_text=f"ext-{attempt_dir.name}"))
    return 0
