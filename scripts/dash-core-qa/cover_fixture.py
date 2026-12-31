"""Bounded stream-copy fixture and exact lifecycle acceptance for AU cover motion.

Only the existing synthetic AAC input from fixture.sh is repeated. The current
Indexed DASH device job has a hard 38 min limit; the cover instrumentation is
also capped at that limit. Require 120 s reserve at the first actual native
owner pin, without seeking, replacing media or extending any UI assertion.
"""
import argparse
from decimal import Decimal, InvalidOperation, ROUND_FLOOR
import json
from pathlib import Path
import re
import subprocess

INSTRUMENT_TIMEOUT_SECONDS = 38 * 60
INITIAL_REMAINING_MS = (INSTRUMENT_TIMEOUT_SECONDS + 120) * 1000
MIN_DURATION_MS = 2430 * 1000
MAX_DURATION_MS = 2460 * 1000
MAX_BYTES = 24 * 1024 * 1024
# 204 complete copies of the original 12-second AAC, including codec padding.
STREAM_LOOP = 203
PROBE_CAP = 16384
RECEIPT_CAP = 16 * 1024 * 1024
STAMP = r"\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3}"
RECEIPT_SCHEMA = "cover-lease-v2"
LEASE_PATTERN = re.compile(
    r"COVER_FIXTURE_LEASE mono=(?P<mono>\d+) service=(?P<service>-?\d+)"
    r" native=(?P<native>-?\d+) song=(?P<song>-?\d+) queue=(?P<queue>\d+)"
    r" index=(?P<index>\d+) generation=(?P<generation>\d+)"
    r" duration=(?P<duration>\d+) position=(?P<position>\d+) remaining=(?P<remaining>\d+)")


def require(ok, message):
    if not ok:
        raise ValueError(message)


def duration_ms(value):
    require(isinstance(value, str) and re.fullmatch(r"\d+(?:\.\d{1,9})?", value),
            "invalid ffprobe duration")
    try:
        return int((Decimal(value) * 1000).to_integral_value(rounding=ROUND_FLOOR))
    except (InvalidOperation, ValueError, OverflowError):
        raise ValueError("invalid ffprobe duration") from None


def validate_probe(probe, actual_bytes):
    require(type(actual_bytes) is int and 0 < actual_bytes < MAX_BYTES, "cover fixture size outside bound")
    require(isinstance(probe, dict) and isinstance(probe.get("format"), dict), "missing ffprobe format")
    streams = probe.get("streams")
    require(isinstance(streams, list) and len(streams) == 1 and isinstance(streams[0], dict),
            "cover fixture must contain exactly one audio stream")
    stream = streams[0]
    require(stream.get("codec_type") == "audio" and stream.get("codec_name") == "aac"
            and stream.get("sample_rate") == "48000" and stream.get("channels") == 1,
            "cover fixture changed the original AAC format")
    info = probe["format"]
    require(info.get("size") == str(actual_bytes), "ffprobe size mismatch")
    duration = duration_ms(info.get("duration"))
    require(MIN_DURATION_MS <= duration <= MAX_DURATION_MS, "cover fixture duration outside bound")
    return {"schema": RECEIPT_SCHEMA, "duration_ms": duration, "bytes": actual_bytes,
            "instrument_timeout_seconds": INSTRUMENT_TIMEOUT_SECONDS,
            "initial_remaining_ms": INITIAL_REMAINING_MS, "stream_loop": STREAM_LOOP}


def validate_host_receipt(info):
    require(isinstance(info, dict) and set(info) == {
        "schema","duration_ms","bytes","instrument_timeout_seconds","initial_remaining_ms","stream_loop"},
        "missing or unknown cover fixture preflight fields")
    require(info["schema"] == RECEIPT_SCHEMA
            and all(type(info[k]) is int for k in ("duration_ms","bytes","instrument_timeout_seconds",
                                                   "initial_remaining_ms","stream_loop"))
            and MIN_DURATION_MS <= info["duration_ms"] <= MAX_DURATION_MS
            and 0 < info["bytes"] < MAX_BYTES
            and info["instrument_timeout_seconds"] == INSTRUMENT_TIMEOUT_SECONDS
            and info["initial_remaining_ms"] == INITIAL_REMAINING_MS
            and info["stream_loop"] == STREAM_LOOP, "cover fixture preflight contract mismatch")
    return info


def verify(path):
    path = Path(path)
    require(path.is_file() and not path.is_symlink(), "missing regular cover fixture")
    actual_bytes = path.stat().st_size
    require(0 < actual_bytes < MAX_BYTES, "cover fixture size outside bound")
    try:
        result = subprocess.run(
            ["ffprobe", "-v", "error", "-show_entries",
             "stream=codec_type,codec_name,sample_rate,channels:format=duration,size",
             "-of", "json", str(path)],
            stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL,
            timeout=15, check=True)
        require(0 < len(result.stdout) <= PROBE_CAP, "ffprobe output outside bound")
        probe = json.loads(result.stdout)
    except (OSError, subprocess.SubprocessError, UnicodeError, json.JSONDecodeError):
        raise ValueError("cover fixture ffprobe unavailable or invalid") from None
    return validate_host_receipt(validate_probe(probe, actual_bytes))


def create(source, target):
    source, target = Path(source), Path(target)
    require(source.is_file() and not source.is_symlink() and not target.exists()
            and not target.is_symlink(), "missing source or occupied cover fixture path")
    try:
        subprocess.run(
            ["ffmpeg", "-nostdin", "-loglevel", "error", "-stream_loop", str(STREAM_LOOP),
             "-i", str(source), "-map", "0:a:0", "-c", "copy", "-movflags", "+faststart",
             "-fs", str(MAX_BYTES), str(target)],
            stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
            timeout=60, check=True)
    except (OSError, subprocess.SubprocessError):
        raise ValueError("bounded cover fixture stream-copy failed") from None
    return verify(target)


def validate_lifecycle(lines):
    """Inspect only the original sanitizer's COVER_DIAG receipt, fail closed.

    Receipt completeness does not prove uninterrupted playback. A real
    completion can restart the singleton same item and replace the native
    owner before the visible cover checks. Require one preparation and one
    actual initial lease throughout the existing cover proof.
    """
    boundary = []
    summaries = []
    tracks = []
    prepares = []
    prepared = []
    leases = []
    completions = []
    ignored_durations = []
    pending_completion = None
    tagged = []
    for index, raw in enumerate(lines):
        line = raw.rstrip("\r\n")
        if not line.startswith("COVER_DIAG"):
            continue
        tagged.append(index)
        match = re.fullmatch(rf"COVER_DIAG summary schema={RECEIPT_SCHEMA} begin=(\d+) end=(\d+) malformed=(\d+) complete=(true|false)", line)
        if match:
            summaries.append((index, match.groups()))
            continue
        match = re.fullmatch(rf"COVER_DIAG {STAMP} COVER_FIXTURE_(BEGIN|END) mono=(\d+)", line)
        if match:
            boundary.append((index, match[1], int(match[2])))
            continue
        row = re.fullmatch(rf"COVER_DIAG {STAMP} (.+)", line)
        match = LEASE_PATTERN.fullmatch(row[1]) if row else None
        if match:
            leases.append((index,{key:int(value) for key,value in match.groupdict().items()}))
            continue
        require(not re.fullmatch(rf"COVER_DIAG {STAMP} rejected=.*", line),
                "cover fixture lifecycle receipt contains a rejected record")
        match = re.fullmatch(rf"COVER_DIAG {STAMP} event=(.+)", line)
        if not match:
            # The existing sanitizer may also emit fixed native/touch witnesses.
            # No raw log data or unknown event may substitute for a lease.
            require(re.fullmatch(rf"COVER_DIAG {STAMP} COVER_(?:NATIVE_STATE|TOUCH_TARGET|TOUCH_EVENT|TOUCH_DONE) [ -~]+", line),
                    "unknown sanitized cover lifecycle record")
            continue
        event = match[1]
        # AudioPlayerService logs onCompletion before checking its existing
        # early false-completion guard. Its next audio event is the fixed
        # completionIgnored receipt only when position+1500<duration and
        # the callback returned without restarting. Never infer a pair from
        # an orphan ignore or skip any intervening audio event.
        ignored = re.fullmatch(r"completionIgnored position=(\d+) duration=(\d+)", event)
        if ignored:
            position, duration = int(ignored[1]), int(ignored[2])
            require(pending_completion is not None and position+1500<duration,
                    "unpaired or invalid ignored cover completion")
            ignored_durations.append(duration)
            pending_completion = None
            continue
        if pending_completion is not None:
            completions.append(pending_completion)
            pending_completion = None
        if event == "completion":
            pending_completion = index
        elif re.fullmatch(r"track item=(?:coverFixture|other) index=\d+ size=\d+", event):
            tracks.append((index, event))
        elif re.fullmatch(r"prepare local=(?:true|false) index=\d+ candidates=\d+", event):
            prepares.append((index, event))
        else:
            p = re.fullmatch(r"prepared duration=(\d+) local=(true|false)", event)
            if p:
                prepared.append((index, int(p[1]), p[2]))
            else:
                require(re.fullmatch(
                    r"(?:error what=-?\d+ extra=-?\d+ local=(?:true|false) index=\d+|localOpen|serviceCreate|queueEnded|emptyQueue|seek position=\d+)",
                    event), "unknown sanitized cover lifecycle event")
    require(len(tagged)>=3 and summaries == [(tagged[-1],("1", "1", "0", "true"))]
            and len(boundary) == 2 and [x[1] for x in boundary] == ["BEGIN", "END"]
            and boundary[0][0]==tagged[0] and boundary[1][0]==tagged[-2]
            and boundary[0][2] < boundary[1][2], "cover fixture lifecycle evidence incomplete")
    require(not completions and pending_completion is None,
            "cover fixture reached real completion during identity proof")
    require(len(tracks) == len(prepares) == len(prepared) == len(leases) == 1,
            "cover fixture track, preparation or initial native lease not unique")
    require(tracks[0][1] == "track item=coverFixture index=0 size=1"
            and prepares[0][1] == "prepare local=true index=0 candidates=1"
            and prepared[0][2] == "true", "cover fixture was not the exact singleton local preparation")
    index, lease = leases[0]
    mono,duration,position,remaining=(lease[k] for k in ("mono","duration","position","remaining"))
    require(boundary[0][0] < tracks[0][0] < prepares[0][0] < prepared[0][0]
            < index < boundary[1][0]
            and boundary[0][2] <= mono <= boundary[1][2], "cover fixture lifecycle ordering invalid")
    require(all(lease[k]!=0 for k in ("service","native","song")) and lease["index"]==0
            and lease["queue"]>=0 and lease["generation"]>=0, "initial actual cover singleton owner invalid")
    require(duration == prepared[0][1] and MIN_DURATION_MS <= duration <= MAX_DURATION_MS
            and 0 <= position < duration and remaining == duration-position
            and remaining >= INITIAL_REMAINING_MS, "initial actual native cover remaining time outside bound")
    require(all(d == duration for d in ignored_durations), "ignored completion duration mismatch")
    return {"schema": RECEIPT_SCHEMA, "duration_ms": duration, "initial_remaining_ms": remaining,
            "preparations": 1, "completions": 0, "ignored_completion_pairs": len(ignored_durations),
            "actual_initial_lease": True}


def main():
    ap = argparse.ArgumentParser()
    sub = ap.add_subparsers(dest="action", required=True)
    c = sub.add_parser("create")
    c.add_argument("source")
    c.add_argument("target")
    v = sub.add_parser("verify")
    v.add_argument("target")
    sub.add_parser("timeout-seconds")
    l = sub.add_parser("lifecycle")
    l.add_argument("receipt")
    args = ap.parse_args()
    try:
        if args.action == "timeout-seconds":
            print(INSTRUMENT_TIMEOUT_SECONDS)
            return
        if args.action == "create":
            result = create(args.source,args.target)
        elif args.action == "verify":
            result = verify(args.target)
        else:
            path = Path(args.receipt)
            require(path.is_file() and not path.is_symlink() and 0 < path.stat().st_size <= RECEIPT_CAP,
                    "missing or oversized cover lifecycle receipt")
            with path.open(encoding="utf-8",errors="replace") as stream:
                result = validate_lifecycle(stream)
        print(json.dumps(result,sort_keys=True,allow_nan=False))
    except (OSError, ValueError) as exc:
        # Only fixed diagnostics defined above; no source paths, URLs or raw log text.
        ap.exit(1, "cover fixture preflight/lifecycle rejected: "+(str(exc) if isinstance(exc, ValueError) else "file unavailable")+"\n")


if __name__ == "__main__":
    main()
