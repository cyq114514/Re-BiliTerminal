"""Allowlisted lifecycle receipts from the isolated synthetic AU cover guest.

Original AU-QA/ijk-proxy/AndroidRuntime capture is unchanged. Only scoped,
fixed numeric witnesses and sanitized event categories are added here; never
copy a raw audio-diag message, even when the test fails.
"""
import re
import sys
from cover_fixture import LEASE_PATTERN, RECEIPT_SCHEMA

THREADTIME = re.compile(
    r"^(\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3})\s+\d+\s+\d+\s+[VDIWEF]\s+(AU-QA|audio-diag)\s*:\s*(.*)$"
)
BOUNDARY = re.compile(r"COVER_FIXTURE_(BEGIN|END) mono=(\d+)")
NUM = r"-?\d+"
BOOL = r"(?:true|false)"
STAGE = r"(?:fixture-start|pixel-pair|pause-(?:before|inject|observation|after|sample)|resume-(?:before|inject|observation|after))"
RECT = rf"{NUM},{NUM},{NUM},{NUM}"
QA = (
    LEASE_PATTERN,
    re.compile(rf"COVER_NATIVE_STATE stage={STAGE} mono=\d+ service={NUM} expected={NUM}"
               rf" native={NUM} song={NUM} expectedSong={NUM} queue={NUM} index={NUM}"
               rf" generation={NUM} position={NUM} duration={NUM} remaining={NUM}"
               rf" servicePlaying={BOOL} nativePlaying={BOOL} readable={BOOL}"),
    re.compile(rf"COVER_TOUCH_TARGET stage=(?:pause|resume) mono=\d+ x={NUM} y={NUM}"
               rf" prev={RECT} play={RECT} next={RECT}"),
    re.compile(rf"COVER_TOUCH_EVENT stage=(?:pause|resume) action=(?:down|up|cancel)"
               rf" hit=(?:prev|play|next|none|overlap) x={NUM} y={NUM} eventMono=\d+"
               rf" receiveMono=\d+ handled={BOOL}"),
    re.compile(r"COVER_TOUCH_DONE stage=(?:pause|resume) elapsed=\d+ down=\d+ up=\d+"
               r" cancel=\d+ wrong=\d+ handled=\d+"),
)

def audio_event(message):
    if message == "onCompletion":
        return "event=completion"
    ignored = re.fullmatch(r"onCompletion 位置=(\d+)/(\d+)，忽略（误报）", message)
    if ignored:
        return f"event=completionIgnored position={ignored[1]} duration={ignored[2]}"
    error = re.fullmatch(r"onError what=(-?\d+) extra=(-?\d+) local=(true|false) index=(\d+)", message)
    if error:
        return f"event=error what={error[1]} extra={error[2]} local={error[3]} index={error[4]}"
    prepare = re.match(r"prepareAndPlay local=(true|false) index=(\d+)/(\d+)(?: |$)", message)
    if prepare:
        return f"event=prepare local={prepare[1]} index={prepare[2]} candidates={prepare[3]}"
    prepared = re.match(r"onPrepared duration=(\d+) local=(true|false)(?: |$)", message)
    if prepared:
        return f"event=prepared duration={prepared[1]} local={prepared[2]}"
    item = re.fullmatch(r"playCurrent: (.*?) aid=-?\d+ cid=-?\d+ index=(\d+)/(\d+)", message)
    if item:
        # Deliberately discard the original title and both identifiers.
        kind = "coverFixture" if item[1] == "cover motion offline fixture" else "other"
        return f"event=track item={kind} index={item[2]} size={item[3]}"
    if message.startswith("本地直读 "):
        return "event=localOpen"
    if message.startswith("service onCreate "):
        return "event=serviceCreate"
    if message == "队列播完，停止服务":
        return "event=queueEnded"
    if message == "playCurrent: 队列为空，停止":
        return "event=emptyQueue"
    seek = re.fullmatch(r"seek 到 (\d+)ms，宽限期 6s", message)
    if seek:
        return f"event=seek position={seek[1]}"
    return None

def extract(lines):
    result = []
    begins = ends = malformed = 0
    active = invalid = False
    for raw in lines:
        row = THREADTIME.fullmatch(raw.rstrip("\r\n"))
        if not row:
            continue
        stamp, tag, message = row.groups()
        boundary = BOUNDARY.fullmatch(message) if tag == "AU-QA" else None
        if boundary:
            if boundary[1] == "BEGIN":
                begins += 1
                invalid |= active or begins != 1
                active = True
            else:
                ends += 1
                invalid |= not active or ends != 1
                active = False
            result.append(f"COVER_DIAG {stamp} {message}")
            continue
        if tag == "AU-QA":
            known = message.startswith(("COVER_NATIVE_STATE","COVER_TOUCH_TARGET","COVER_TOUCH_EVENT",
                                        "COVER_TOUCH_DONE","COVER_FIXTURE_BEGIN","COVER_FIXTURE_END","COVER_FIXTURE_LEASE"))
            if not known:
                continue
            if active and any(pattern.fullmatch(message) for pattern in QA):
                result.append(f"COVER_DIAG {stamp} {message}")
            else:
                # Do not silently discard malformed or out-of-scope cover
                # records, even directly before BEGIN or after END.
                malformed += 1
                reason = "out-of-scope-qa" if not active else "malformed-qa"
                result.append(f"COVER_DIAG {stamp} rejected={reason}")
        elif active:
            event = audio_event(message)
            if event is not None:
                result.append(f"COVER_DIAG {stamp} {event}")
            elif message.startswith(("onCompletion","onError","prepareAndPlay","onPrepared","playCurrent:")):
                malformed += 1
                result.append(f"COVER_DIAG {stamp} rejected=malformed-audio")
    complete = begins == ends == 1 and malformed == 0 and not active and not invalid
    result.append(f"COVER_DIAG summary schema={RECEIPT_SCHEMA} begin={begins} end={ends} malformed={malformed} complete={str(complete).lower()}")
    return result, complete

if __name__ == "__main__":
    records, complete = extract(sys.stdin)
    print("\n".join(records))
    sys.exit(0 if complete else 1)
