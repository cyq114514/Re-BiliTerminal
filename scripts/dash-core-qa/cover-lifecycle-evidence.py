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

# Failure-only console projection, separate from extract() and the original
# COVER_DIAG acceptance grammar. It uses the existing artifact's two sections:
# the AU-QA brief rows plus approved, already sanitized threadtime events.
TRANSITION_STAGES = ("round-closing", "round-closed", "square-opened",
                     "square-start", "square-after-refresh")
TRANSITION = re.compile(
    rf"AU_COVER_TRANSITION stage=({'|'.join(TRANSITION_STAGES)}) "
    rf"(mono=\d+ service={NUM} expected={NUM} native={NUM} song={NUM} expectedSong={NUM}"
    rf" queue={NUM} index={NUM} generation={NUM} position={NUM} duration={NUM}"
    rf" remaining={NUM} servicePlaying={BOOL} nativePlaying={BOOL} readable={BOOL}|unavailable=true)"
)
BRIEF_QA = re.compile(r"^I/AU-QA\s*\(\s*(\d+)\):\s*(.*)$")
CLEAN_DIAG = re.compile(r"^COVER_DIAG (\d{2}-\d{2} \d{2}:\d{2}:\d{2}\.\d{3}) (.+)$")
TRANSITION_EVENTS = re.compile(
    r"event=(?:completion|completionIgnored position=\d+ duration=\d+"
    r"|error what=-?\d+ extra=-?\d+ local=(?:true|false) index=\d+"
    r"|track item=(?:coverFixture|other) index=\d+ size=\d+"
    r"|prepare local=(?:true|false) index=\d+ candidates=\d+"
    r"|prepared duration=\d+ local=(?:true|false)|localOpen|serviceCreate|queueEnded|emptyQueue|seek position=\d+)"
)

def transition_failure_summary(lines):
    """Print limited evidence, not a verdict. No raw audio-diag or log lines."""
    states = {stage: [] for stage in TRANSITION_STAGES}
    raw_boundaries = []
    clean_boundaries = []
    clean_summaries = []
    events = []
    active_pid = None
    clean_active = clean_invalid = False
    last_stage = -1
    invalid = False
    for raw in lines:
        line = raw.rstrip("\r\n")
        brief = BRIEF_QA.fullmatch(line)
        if brief:
            pid, msg = brief.groups()
            boundary = BOUNDARY.fullmatch(msg)
            if boundary:
                kind, mono = boundary.groups()
                raw_boundaries.append((pid, kind, int(mono)))
                if kind == "BEGIN":
                    invalid |= active_pid is not None
                    active_pid = pid
                else:
                    invalid |= active_pid != pid
                    active_pid = None
            elif msg.startswith(("COVER_FIXTURE_BEGIN", "COVER_FIXTURE_END")):
                # An extra malformed boundary is still evidence of an
                # ambiguous owner scope, not an ignorable diagnostic.
                invalid = True
            elif msg.startswith("AU_COVER_TRANSITION "):
                state = TRANSITION.fullmatch(msg)
                if active_pid != pid or state is None:
                    invalid = True
                else:
                    stage, evidence = state.groups()
                    rank = TRANSITION_STAGES.index(stage)
                    invalid |= rank < last_stage
                    last_stage = rank
                    states[stage].append(evidence)
        elif line.startswith("I/AU-QA") and any(
                marker in line for marker in ("COVER_FIXTURE_BEGIN", "COVER_FIXTURE_END")):
            invalid = True
        if line.startswith("COVER_DIAG summary "):
            clean_invalid |= clean_active or bool(clean_summaries)
            clean_summaries.append(line)
            continue
        clean = CLEAN_DIAG.fullmatch(line)
        if clean:
            stamp, msg = clean.groups()
            clean_invalid |= bool(clean_summaries)
            boundary = BOUNDARY.fullmatch(msg)
            if boundary:
                clean_boundaries.append((boundary[1], int(boundary[2])))
                if boundary[1] == "BEGIN":
                    clean_invalid |= clean_active
                    clean_active = True
                else:
                    clean_invalid |= not clean_active
                    clean_active = False
            elif not clean_active:
                clean_invalid = True
            elif TRANSITION_EVENTS.fullmatch(msg):
                events.append((stamp, msg))
            elif not any(pattern.fullmatch(msg) for pattern in QA):
                # Every sanitized record in the scope must have been
                # admitted by the original grammar. Never trust a
                # contradictory complete receipt over rejected or unknown
                # rows, including malformed extra boundaries.
                clean_invalid = True
        elif line.startswith("COVER_DIAG"):
            clean_invalid = True
    raw_scope = (not invalid and active_pid is None and len(raw_boundaries) == 2
                 and raw_boundaries[0][0] == raw_boundaries[1][0]
                 and [b[1] for b in raw_boundaries] == ["BEGIN", "END"]
                 and raw_boundaries[0][2] < raw_boundaries[1][2])
    clean_scope = (raw_scope and not clean_invalid and not clean_active
                   and clean_boundaries == [(b[1], b[2]) for b in raw_boundaries]
                   and clean_summaries == [f"COVER_DIAG summary schema={RECEIPT_SCHEMA} begin=1 end=1 malformed=0 complete=true"])
    out = ["AU_COVER_FAILURE ownerScope=" + ("complete" if raw_scope else "unknown")
           + " eventScope=" + ("complete" if clean_scope else "unknown")]
    for stage in TRANSITION_STAGES:
        values = states[stage]
        if raw_scope and len(values) == 1 and values[0] != "unavailable=true":
            mono = int(values[0].split(" ", 1)[0].split("=", 1)[1])
            if raw_boundaries[0][2] <= mono <= raw_boundaries[1][2]:
                out.append(f"AU_COVER_FAILURE stage={stage} {values[0]}")
                continue
        out.append(f"AU_COVER_FAILURE stage={stage} state=unknown")
    # The product emits completion before its current-position/ignored check.
    # Expose the exact allowlisted events in order, not a claim of natural EOF.
    # When the scoped transcript is incomplete or unexpectedly large, say unknown.
    if not clean_scope or len(events) > 24:
        out.append("AU_COVER_FAILURE completion=unknown ignored=unknown postCompletionTrack=unknown")
    else:
        completion = ignored = after_completion = completed_track = 0
        for stamp, msg in events:
            out.append(f"AU_COVER_FAILURE {stamp} {msg}")
            if msg == "event=completion":
                completion += 1
                after_completion = 1
            elif msg.startswith("event=completionIgnored "):
                ignored += 1
                after_completion = 0
            elif msg.startswith("event=error "):
                after_completion = 0
            elif msg == "event=track item=coverFixture index=0 size=1" and after_completion:
                completed_track += 1
                after_completion = 0
        out.append(f"AU_COVER_FAILURE completionObserved={completion} ignoredObserved={ignored}"
                   f" postCompletionTrackObserved={completed_track} legalCompletion=unknown")
    return out

if __name__ == "__main__":
    if len(sys.argv) == 3 and sys.argv[1] == "--transition-failure":
        try:
            with open(sys.argv[2], encoding="utf-8", errors="replace") as receipt:
                print("\n".join(transition_failure_summary(receipt)))
        except OSError:
            print("AU_COVER_FAILURE ownerScope=unknown eventScope=unknown completion=unknown")
    elif len(sys.argv) == 1:
        records, complete = extract(sys.stdin)
        print("\n".join(records))
        sys.exit(0 if complete else 1)
    else:
        sys.exit(2)
