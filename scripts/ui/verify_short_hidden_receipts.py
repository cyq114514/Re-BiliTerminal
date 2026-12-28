#!/usr/bin/env python3
"""Validate actual paired instrumentation receipts for the short-video hidden-control probe."""
import os
import re
import struct
import sys
import zlib
from pathlib import Path

SEEK = re.compile(r"OFFLINE_SEEK format=(MP4|TS) before=([0-9]{1,10}) requested=([0-9]{1,10}) landed=([0-9]{1,10}) clock=advanced")
ARM = re.compile(r"OFFLINE_HIDDEN_CONTROL_ARM seek=real nativeSame=true naturalHide=true elapsedMs=([0-9]{1,10}) earlyShownMs=([0-9]{1,10})")
GEOMETRY = re.compile(r"OFFLINE_HIDDEN_HIT_GEOMETRY rawHidden=Rect\((-?[0-9]+), (-?[0-9]+) - (-?[0-9]+), (-?[0-9]+)\) actualVideo=Rect\(([0-9]+), ([0-9]+) - ([0-9]+), ([0-9]+)\) point=([0-9]+),([0-9]+)")
VISUAL = re.compile(r"OFFLINE_HIDDEN_CONTROL_VISUAL frames=2 sameOwner=true fullRegion=true width=240 height=240 radius=([0-9]+) video=([0-9]+),([0-9]+),([0-9]+),([0-9]+) red=([0-9]+) black=([0-9]+) bad=0 firstMs=([0-9]+) secondMs=([0-9]+) budget=6000")
HIDDEN = "OFFLINE_HIDDEN_CONTROL_TOUCH overlap=true realReveal=1 visiblePause=true visibleResume=true nativeSame=true clock=advanced"
NAMES = ("OFFLINE_SEEK", "OFFLINE_HIDDEN_CONTROL_ARM", "OFFLINE_HIDDEN_HIT_GEOMETRY", "OFFLINE_HIDDEN_CONTROL_VISUAL", "OFFLINE_HIDDEN_CONTROL_TOUCH")


def relevant(line):
    # Discover malformed/full/truncated markers too, rather than counting only matches
    # that happen to pass the exact regex. Other OFFLINE_* evidence remains independent.
    for token in re.findall(r"(?<![A-Za-z0-9_])OFFLINE_[A-Za-z0-9_]*", line, re.IGNORECASE):
        token = token.upper()
        if (token.startswith("OFFLINE_HIDDEN_CONTROL") or token.startswith("OFFLINE_HIDDEN_HIT") or token.startswith("OFFLINE_SEEK")
                or any(name.startswith(token) for name in NAMES)):
            return True
    return False


def verify(text):
    lines = text.splitlines()
    mp4 = []
    ts = []
    arms = []
    geometry = []
    visual = []
    hidden = []
    for i, line in enumerate(lines):
        if not relevant(line):
            continue
        # Actual sendStatus(2, stream= "\n" + marker + "\n") creates these four
        # exact lines. An orphan, inline extra text or result/error line is not proof.
        if (i < 1 or i + 2 >= len(lines)
                or lines[i - 1] != "INSTRUMENTATION_STATUS: stream="
                or lines[i + 1] != ""
                or lines[i + 2] != "INSTRUMENTATION_STATUS_CODE: 2"):
            raise ValueError("unpaired hidden-control instrumentation receipt")
        m = SEEK.fullmatch(line)
        arm = ARM.fullmatch(line)
        bounds = GEOMETRY.fullmatch(line)
        pixels = VISUAL.fullmatch(line)
        if m:
            before, requested, landed = map(int, m.groups()[1:])
            if (abs(requested - before) < 3500 or abs(landed - requested) > 1400
                    or (requested > before and landed - before < 3500)
                    or (requested < before and before - landed < 2100)):
                raise ValueError("invalid physical seek receipt")
            (mp4 if m[1] == "MP4" else ts).append(i)
        elif arm:
            elapsed, early = map(int, arm.groups())
            if not 0 <= early < 3500 <= elapsed or early >= elapsed:
                raise ValueError("hidden-control natural timer receipt out of range")
            arms.append(i)
        elif bounds:
            values = tuple(map(int, bounds.groups()))
            l, t, r, b, vl, vt, vr, vb, x, y = values
            if not (l <= x < r and t <= y < b and 0 <= vl <= x < vr <= 240 and 0 <= vt <= y < vb <= 240):
                raise ValueError("unsafe actual hidden overlap geometry")
            geometry.append((i, values))
        elif pixels:
            values = tuple(map(int, pixels.groups()))
            radius, vl, vt, vr, vb, red, black, first, second = values
            if not (radius in (0, 118) and 0 <= vl < vr <= 240 and 0 <= vt < vb <= 240
                    and red > 0 and black > 0 and 0 <= first <= second - 100 and second <= 6000):
                raise ValueError("invalid two-frame hidden visual receipt")
            expected = expected_pixels((vl, vt, vr, vb), radius)
            if (red, black) != expected:
                raise ValueError("incomplete hidden physical pixel coverage")
            visual.append((i, values))
        elif line == HIDDEN:
            hidden.append(i)
        else:
            raise ValueError("malformed hidden-control receipt")
    if any(len(items) != 1 for items in (mp4, arms, geometry, visual, hidden)):
        raise ValueError("missing or duplicate MP4, natural-hide, geometry, visual or true-touch receipt")
    if not mp4[0] < arms[0] < geometry[0][0] < visual[0][0] < hidden[0]:
        raise ValueError("hidden-control receipts out of order")
    radius, vl, vt, vr, vb, red, black, _, _ = visual[0][1]
    bounds = geometry[0][1]
    if tuple(bounds[4:8]) != (vl, vt, vr, vb) or not in_screen(bounds[8], bounds[9], radius):
        raise ValueError("visual and actual touch geometry differ")
    # The ordinary fixture always seeks TS after returning from the repaired MP4.
    # If the initially selected item was the good TS, there is one earlier TS seek.
    if len(ts) not in (1, 2) or ts[-1] <= hidden[0] or (len(ts) == 2 and ts[0] >= mp4[0]):
        raise ValueError("invalid existing TS seek sequence")
    return (vl, vt, vr, vb), radius, (red, black)


def in_screen(x, y, radius):
    return radius == 0 or (x - 120) ** 2 + (y - 120) ** 2 <= radius ** 2


def expected_pixels(video, radius):
    l, t, r, b = video
    red = black = 0
    for y in range(240):
        for x in range(240):
            if not in_screen(x, y, radius):
                continue
            if l <= x < r and t <= y < b:
                red += 1
            else:
                black += 1
    return red, black


def decode_png(data):
    # Decode only native Android noninterlaced 240² RGB/RGBA screenshots. Strict
    # CRC, terminal and bounded zlib stream; never treat a PNG header as pixels.
    if len(data) > 1024 * 1024 or not data.startswith(b"\x89PNG\r\n\x1a\n"):
        raise ValueError("invalid hidden proof PNG")
    pos, channel, parts, ended = 8, None, [], False
    while pos < len(data):
        if len(data) - pos < 12:
            raise ValueError("truncated PNG")
        size, kind = struct.unpack(">I4s", data[pos:pos+8])
        stop = pos + 12 + size
        if stop > len(data):
            raise ValueError("truncated PNG chunk")
        chunk = data[pos+8:stop-4]
        if zlib.crc32(kind + chunk) != struct.unpack(">I", data[stop-4:stop])[0]:
            raise ValueError("invalid PNG CRC")
        if kind == b"IHDR":
            if pos != 8 or size != 13:
                raise ValueError("invalid PNG header")
            w, h, depth, mode, comp, filt, interlace = struct.unpack(">IIBBBBB", chunk)
            if (w, h, depth, comp, filt, interlace) != (240, 240, 8, 0, 0, 0) or mode not in (2, 6):
                raise ValueError("unexpected native hidden proof geometry")
            channel = 3 if mode == 2 else 4
        elif channel is None:
            raise ValueError("PNG header missing")
        elif kind == b"IDAT":
            parts.append(chunk)
        elif kind == b"IEND":
            if size != 0 or stop != len(data):
                raise ValueError("invalid PNG terminal")
            ended = True
        elif not (kind[0] & 32):
            raise ValueError("unexpected critical PNG chunk")
        pos = stop
    if not ended or not parts or channel is None:
        raise ValueError("incomplete hidden proof PNG")
    stride = 240 * channel
    expected = 240 * (stride + 1)
    stream = zlib.decompressobj()
    raw = stream.decompress(b"".join(parts), expected + 1)
    if len(raw) != expected or not stream.eof or stream.unused_data or stream.unconsumed_tail:
        raise ValueError("invalid hidden proof pixel stream")
    rows, previous = [], bytearray(stride)
    for y in range(240):
        offset = y * (stride + 1)
        mode = raw[offset]
        row = bytearray(raw[offset+1:offset+1+stride])
        if mode > 4:
            raise ValueError("unknown PNG scan filter")
        for i in range(stride):
            a = row[i - channel] if i >= channel else 0
            b = previous[i]
            c = previous[i - channel] if i >= channel else 0
            if mode == 1:
                pred = a
            elif mode == 2:
                pred = b
            elif mode == 3:
                pred = (a + b) // 2
            elif mode == 4:
                p = a + b - c
                pa, pb, pc = abs(p-a), abs(p-b), abs(p-c)
                pred = a if pa <= pb and pa <= pc else b if pb <= pc else c
            else:
                pred = 0
            row[i] = (row[i] + pred) & 255
        rows.append(row)
        previous = row
    return rows, channel


def check_png(data, video, radius, counts):
    rows, channel = decode_png(data)
    l, t, r, b = video
    red = black = 0
    for y, row in enumerate(rows):
        for x in range(240):
            if not in_screen(x, y, radius):
                continue
            i = x * channel
            rv, gv, bv = row[i:i+3]
            if channel == 4 and row[i+3] != 255:
                raise ValueError("nonopaque actual hidden proof")
            if l <= x < r and t <= y < b:
                red += 1
                if rv < 235 or gv > 12 or bv > 12:
                    raise ValueError("stale or occluded hidden video pixels")
            else:
                black += 1
                if max(rv, gv, bv) > 12:
                    raise ValueError("stale letterbox controls")
    if (red, black) != counts:
        raise ValueError("hidden PNG coverage differs from actual receipt")


def verify_terminal(text, shape):
    lines = text.splitlines()
    result = [i for i, line in enumerate(lines) if line.startswith("INSTRUMENTATION_RESULT:")]
    code = [i for i, line in enumerate(lines) if line.startswith("INSTRUMENTATION_CODE:")]
    passed = [i for i, line in enumerate(lines) if line.startswith("PASS offline-cache-feed ")
              or line.startswith("INSTRUMENTATION_RESULT: stream=PASS offline-cache-feed ")]
    if len(result) != 1 or len(code) != 1 or len(passed) != 1 or result[0] >= code[0]:
        raise ValueError("missing, duplicate or out-of-order instrumentation terminal")
    # The real legacy adb envelope can be inline or a stream header followed by
    # its PASS line. No later status, receipt, second result, or other nonempty
    # output can intervene before the unique final code or follow it.
    tail = [line for line in lines[result[0]:] if line]
    marker = rf"PASS offline-cache-feed {shape} SDK (19|21)"
    inline = (len(tail) == 2 and re.fullmatch(r"INSTRUMENTATION_RESULT: stream=" + marker, tail[0]))
    split = (len(tail) == 3 and tail[0] == "INSTRUMENTATION_RESULT: stream="
             and re.fullmatch(marker, tail[1]))
    if not (inline or split) or tail[-1] != "INSTRUMENTATION_CODE: -1":
        raise ValueError("invalid or nonfinal instrumentation PASS terminal")
    if any(i >= result[0] for i, line in enumerate(lines) if relevant(line)):
        raise ValueError("hidden-control receipt was emitted after result")


def verify_artifacts(transcript):
    if transcript.name.endswith("-round"):
        shape, expected_radius = "round", 118
    elif transcript.name.endswith("-square"):
        shape, expected_radius = "square", 0
    else:
        raise ValueError("unknown native shape evidence")
    text = transcript.read_text(encoding="utf-8")
    verify_terminal(text, shape)
    video, radius, counts = verify(text)
    if radius != expected_radius:
        raise ValueError("visual receipt shape mismatch")
    for suffix in ("-controls-hidden-overlap-first.png", "-controls-hidden-overlap.png"):
        check_png(Path(str(transcript) + suffix).read_bytes(), video, radius, counts)


# Optional post-failure metadata, independent of the mandatory failed verdict.
_FOCUS_LIMIT = 1024 * 1024
_FOCUS_MARKER = "OFFLINE_ENTRY_FOCUS_EVIDENCE"
_JAVA_UI = Path(__file__).resolve().parents[2] / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui"
_CLASS_UI = "com.RobinNotBad.BiliClient.ui."
_FOCUS_HEADER = ("INSTRUMENTATION_RESULT: stream=FAIL: java.lang.AssertionError: "
                 "cache header never exposes a clickable 刷视频 card focus=")
_FLAG = r"(?:true|false)"


def _focus_site(source, statement):
    # Only these checked-in, fixed paths are passed below, never transcript input.
    try:
        with (_JAVA_UI / (source + ".java")).open("rb") as stream:
            raw = stream.read(256 * 1024 + 1)
        if len(raw) > 256 * 1024:
            return None
        matches = [i for i, line in enumerate(raw.decode("utf-8").splitlines(), 1)
                   if line.strip() == statement]
        return matches[0] if len(matches) == 1 else None
    except (OSError, UnicodeError):
        return None


def legacy_entry_focus_observation(text, shape, api):
    """Red-only known API19 offline-cache header failure; never echoes device text."""
    if (shape not in ("square", "round") or api != "19"
            or len(text) > _FOCUS_LIMIT or "\r" in text or not text.endswith("\n")
            or text.count(_FOCUS_MARKER) != 1):
        return ""
    lines = [line for line in text.split("\n") if line]
    results = [i for i, line in enumerate(lines) if line.startswith("INSTRUMENTATION_RESULT:")]
    codes = [i for i, line in enumerate(lines) if line.startswith("INSTRUMENTATION_CODE:")]
    if len(results) != 1 or codes != [len(lines)-1] or lines[-1] != "INSTRUMENTATION_CODE: 0":
        return ""
    if any(line.startswith(("PASS offline-cache-feed ", "INSTRUMENTATION_FAILED",
                            "INSTRUMENTATION_ABORTED", "INSTRUMENTATION_STATUS_CODE: -"))
           or "OFFLINE_ENTRY_TOUCH " in line or "OFFLINE_STAGE " in line for line in lines):
        return ""
    start = results[0]
    head = re.fullmatch(re.escape(_FOCUS_HEADER) + rf"({_FLAG}) present=({_FLAG})"
                        + rf" visible=({_FLAG}) clickable=({_FLAG})", lines[start])
    if head is None or "false" not in head.groups():
        return ""
    sources = [
        ("OfflineFeedPlaybackDeviceTest", "run",
         'assertTrue("cache header never exposes a clickable 刷视频 card focus=" + entryState[0]'),
        ("OfflineFeedPlaybackDeviceTest", "run", "run(inst, round, true);"),
        ("KitkatWatchUiDeviceTest", "onStart",
         'OfflineFeedPlaybackDeviceTest.run(this, "round".equals(offlineFeedShape));'),
    ]
    frames = []
    for source, method, statement in sources:
        site = _focus_site(source, statement)
        if site is None:
            return ""
        frames.append(re.compile(r"[ \t]+at " + re.escape(_CLASS_UI+source+"."+method)
                                 + r"\(" + re.escape(source) + r"\.java:" + str(site) + r"\)"))
    primary = re.compile(r"[ \t]+at [A-Za-z0-9_$.]{1,512}\("
                         r"(?:[A-Za-z0-9_$.]{1,128}:[1-9][0-9]{0,4}|Native Method|Unknown Source)\)")
    matched = 0
    for line in lines[start+1:]:
        if not primary.fullmatch(line):
            break
        if matched < len(frames) and frames[matched].fullmatch(line):
            matched += 1
    if matched != len(frames) or len(line) > 1024:
        return ""
    num = r"-?[0-9]{1,5}"
    rect = ",".join([num]*4)
    owner = rf"(?:unknown|{_FLAG},{_FLAG},{_FLAG},unknown)"
    decor = rf"(?:unknown|none|{_FLAG},{_FLAG},{_FLAG},{_FLAG},{num},{num},{_FLAG},{rect},{rect})"
    root = rf"(?:none|unknown|stale|{num},(?:unknown|app|android|systemui|launcher|other),{_FLAG},{rect})"
    last = ",".join(head.groups())
    note = re.fullmatch(r"[ \t]+Suppressed: java\.lang\.IllegalStateException: "
                        + rf"({_FOCUS_MARKER} post-failure sdk=19 shape={shape} last={last} "
                        + rf"owner=({owner}) decor=({decor}) activeRoot={root} png=false)", line)
    if note is None or (note[2] == "unknown") != (note[3] == "unknown"):
        return ""
    return note[1]


def legacy_entry_focus_file(transcript, api):
    # The action's existing TEST_API comes from the checked AVD matrix, not device
    # text. Shape must match the exact known per-shape artifact filename.
    match = re.fullmatch(r"short-result-offline-(square|round)", transcript.name)
    if api != "19" or match is None:
        return ""
    try:
        with transcript.open("rb") as stream:
            raw = stream.read(_FOCUS_LIMIT + 1)
        if len(raw) > _FOCUS_LIMIT:
            return ""
        return legacy_entry_focus_observation(raw.decode("utf-8"), match[1], api)
    except (OSError, UnicodeError):
        return ""


if __name__ == "__main__":
    try:
        if len(sys.argv) != 2:
            raise ValueError("expected one instrumentation transcript")
        verify_artifacts(Path(sys.argv[1]))
    except (OSError, UnicodeError, ValueError, struct.error, zlib.error) as exc:
        # Do not emit raw app text or any source paths from the transcript.
        print("Hidden-control receipt verification failed:", type(exc).__name__, file=sys.stderr)
        if len(sys.argv) == 2:
            observation = legacy_entry_focus_file(Path(sys.argv[1]), os.environ.get("TEST_API"))
            if observation:
                print(observation, file=sys.stderr)
        sys.exit(1)
