"""Bind both test APKs to one PR merge tree; require a real framework terminal result."""
import base64
import hashlib
import json
import os
import re
import math
import struct
import subprocess
import sys
import zlib
from pathlib import Path
from wear_ime import fixture_component, verify_route
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "ci_pair"))
from pr_lineage import clean_graph, verified_stale


def check(ok, message):
    if not ok:
        raise ValueError(message)


def apk_hash(path):
    check(path.is_file() and path.stat().st_size > 0, f"missing/empty {path.name}")
    with path.open("rb") as apk:
        digest = hashlib.sha256()
        for chunk in iter(lambda: apk.read(1024 * 1024), b""):
            digest.update(chunk)
        return digest.hexdigest()


def positive_number(value, field, max_digits=20):
    check(isinstance(value, str) and re.fullmatch(r"[1-9][0-9]{0," + str(max_digits - 1) + r"}", value) is not None,
          "missing or invalid " + field)
    return value


def sha256_value(value, field):
    check(isinstance(value, str) and re.fullmatch(r"[0-9a-f]{64}", value) is not None,
          "missing or invalid " + field)
    return value


def merge_identity(env, event, sha, raw):
    check(env["GITHUB_EVENT_NAME"] == "pull_request", "not a pull_request")
    check(event["pull_request"]["base"]["ref"] == "main", "not main")
    check(env["GITHUB_REF"] == f"refs/pull/{event['number']}/merge", "not a PR merge ref")
    headers = raw.split("\n\n", 1)[0].splitlines()
    trees = [x[5:] for x in headers if x.startswith("tree ")]
    parents = [x[7:] for x in headers if x.startswith("parent ")]
    ordered = [event["pull_request"][key]["sha"] for key in ("base", "head")]
    check(env["GITHUB_SHA"] == sha and len(trees) == 1 and len(parents) == 2
          and len(set(parents)) == 2 and parents[1] == ordered[1], "checkout/parents mismatch")
    check(all(re.fullmatch("[0-9a-f]{40}", x) for x in [sha, *parents, *trees, *ordered]), "invalid object id")
    data = {"repo": env["GITHUB_REPOSITORY"], "run": positive_number(env.get("GITHUB_RUN_ID"), "workflow run"),
            "attempt": positive_number(env.get("GITHUB_RUN_ATTEMPT"), "producing attempt", 9), "pr": event["number"],
            "merge": sha, "tree": trees[0], "base": parents[0], "head": parents[1]}
    if parents[0] != ordered[0]:
        data["lineage"] = verified_stale(Path.cwd(), env, event, sha, trees[0], parents)
    return data


def subject(folder, env, event, sha, raw):
    return dict(merge_identity(env, event, sha, raw),
                apks={n: apk_hash(folder / n) for n in ("app-debug.apk", "app-debug-androidTest.apk")})


def canonical_subject(data):
    return json.dumps(data, sort_keys=True).encode("utf-8")


def producer_outputs(data):
    """Build-step outputs survive a GitHub failed-job-only retry."""
    return {"producer_attempt": positive_number(data["attempt"], "producing attempt", 9),
            "subject_sha256": hashlib.sha256(canonical_subject(data)).hexdigest()}


def producer_binding(env):
    """Validate successful upstream outputs before the artifact action runs.

    In particular, a blank artifact-ids input means download all artifacts. A
    single positive ID is mandatory; never probe an earlier attempt or run.
    """
    producer = positive_number(env.get("PAIR_PRODUCER_ATTEMPT"), "successful pair attempt", 9)
    device = positive_number(env.get("GITHUB_RUN_ATTEMPT"), "device attempt", 9)
    check(int(producer) <= int(device), "pair producer belongs to a future attempt")
    artifact_id = positive_number(env.get("PAIR_ARTIFACT_ID"), "successful pair artifact ID")
    # v4 parses artifact IDs as JavaScript numbers. Reject integer aliases.
    check(int(artifact_id) <= 2**53 - 1, "artifact ID outside exact integer range")
    return {"run": positive_number(env.get("GITHUB_RUN_ID"), "workflow run"),
            "producer_attempt": producer, "device_attempt": device,
            "artifact_name": "legacy-resources-pair-" + producer,
            "artifact_id": artifact_id,
            "artifact_digest": sha256_value(env.get("PAIR_ARTIFACT_DIGEST"), "successful pair archive digest"),
            "subject_sha256": sha256_value(env.get("PAIR_SUBJECT_SHA256"), "successful pair subject digest")}


def verify_pair(folder, env, event, sha, raw):
    binding = producer_binding(env)
    # download-artifact selects the successful producer's immutable artifact ID
    # in the current run. The action checks its service archive digest (v4 may
    # warn on mismatch); we retain the producer's archive identity and enforce
    # exact canonical subject bytes and both individual APK hashes ourselves.
    expected_names = {"subject.json", "app-debug.apk", "app-debug-androidTest.apk"}
    check(folder.is_dir() and not folder.is_symlink() and {p.name for p in folder.iterdir()} == expected_names
          and all((folder/n).is_file() and not (folder/n).is_symlink() for n in expected_names),
          "missing or unexpected pair contents")
    producer_env = dict(env, GITHUB_RUN_ATTEMPT=binding["producer_attempt"])
    data = subject(folder, producer_env, event, sha, raw)
    record = (folder/"subject.json").read_bytes()
    check(hashlib.sha256(record).hexdigest() == binding["subject_sha256"]
          and record == canonical_subject(data), "APK pair/subject/run/producer attempt mismatch")
    handoff = dict(binding, repo=data["repo"], pr=data["pr"], merge=data["merge"], tree=data["tree"],
                   base=data["base"], head=data["head"], apks=data["apks"])
    if "lineage" in data:
        handoff["lineage"] = data["lineage"]
    return data, handoff


def verify_native_seek(width, values, pixels, inputs, api):
    """Validate actual delivered coordinates against the tested AOSP mapping."""
    values = list(map(int, values.split(",")))
    pixels = list(map(int, pixels.split(",")))
    records = inputs.split(";")
    check(len(values) == len(pixels) == len(records) == 4 and
          values[0] == 0 and values[-1] == 60000 and values == sorted(set(values)),
          "invalid native endpoint or gesture sequence")

    def float32(v):
        return struct.unpack(">f", struct.pack(">f", v))[0]

    for percent, value, pixel, receipt in zip((0, 25, 75, 100), values, pixels, records):
        fields = receipt.split(":")
        check(len(fields) == 16 and all(re.fullmatch(r"\d+(?:\.\d+)?", f) for f in fields),
              "malformed delivered seek input")
        p, tx, rx, lx, ty, ry, ly, viewx, viewy, padding, thumbx, thumby, down, move, up, cancel = map(float, fields)
        check(p == percent and all(math.isfinite(f) and 0 <= f <= 2000 for f in (tx, rx, lx, ty, ry, ly, viewx, viewy, padding, thumbx, thumby))
              and all(f == int(f) for f in (p, tx, ty, viewx, viewy, padding, down, move, up, cancel))
              and down == up == 1 and cancel == 0 and (move == 0 if percent == 0 else move >= 2),
              "invalid native gesture delivery")
        check(abs(rx - tx) <= 1 and abs(ry - ty) <= 1 and
              abs(rx - (viewx + lx)) <= 1 and abs(ry - (viewy + ly)) <= 1 and
              abs(thumbx - rx) <= 2 and abs(thumby - ry) <= 2,
              "native injected/received/thumb coordinate mismatch")
        # AOSP's native event pixel and progress rounding are single-precision
        # Java arithmetic. Verify the actual receipt, not a relaxed target %.
        rounded = api == "28"
        local_pixel = int(lx + .5) if rounded else int(lx)
        expected_pixel = max(0, min(width, local_pixel - int(padding)))
        target_pixel = int(width * percent / 100 + .5)
        expected_progress = float32(float32(expected_pixel / width) * 60000)
        expected_value = int(expected_progress + .5) if rounded else int(expected_progress)
        # Retain the prior strict absolute percentage bound as well: at a
        # half-pixel target, rounding the target first must not allow 1.5px.
        one_pixel = (60000 + width - 1) // width + 2
        check(tx == viewx + padding + target_pixel and expected_pixel == pixel and
              abs(pixel - target_pixel) <= (0 if percent in (0, 100) else 1) and
              abs(value - 60000 * percent // 100) <= (0 if percent in (0, 100) else one_pixel)
              and value == expected_value,
              "native seek callback does not match delivered integer pixel")


SORT_DIAGNOSTIC_PREFIXES = (
    "PLAYER_MORE_PAIR_MEASURE_UNAVAILABLE", "PLAYER_MORE_PAIR_GEOMETRY",
    "PLAYER_MORE_PAIR", "PLAYER_MORE_RETIRE", "PLAYER_MORE_STALE_KNOWN_WINDOW",
    "PLAYER_MORE_DENSITY_PROBE",
)


def sort_diagnostic_progress(lines, result_index, suite):
    """Allow only the known multiline diagnostic envelopes, not acceptance witnesses."""
    compact = [(index, line.strip()) for index, line in enumerate(lines) if line.strip()]
    stream = "INSTRUMENTATION_STATUS: stream="
    pattern = re.compile(r"(" + "|".join(map(re.escape, SORT_DIAGNOSTIC_PREFIXES)) +
                         r") diagSeq=([1-9][0-9]*) (.+)")
    paired_codes = set()
    next_sequence = 1
    for position, (index, value) in enumerate(compact):
        if value.startswith(stream + "PLAYER_MORE_"):
            raise ValueError("sorting progress must be an actual multiline stream envelope")
        if not value.startswith("PLAYER_MORE_") or value.startswith("PLAYER_MORE_SORT "):
            continue
        m = pattern.fullmatch(value)
        check(suite == "player-more-sort" and m is not None and
              0 < position < len(compact) - 1 and lines[index] == value
              and lines[compact[position - 1][0]] == stream
              and lines[compact[position + 1][0]] == "INSTRUMENTATION_STATUS_CODE: 2"
              and compact[position + 1][0] < result_index,
              "unknown or unpaired sorting diagnostic")
        check(int(m[2]) == next_sequence and "INSTRUMENTATION_" not in m[3]
              and "PLAYER_MORE_SORT " not in m[3], "duplicate, reordered or malformed sorting diagnostic")
        paired_codes.add(compact[position + 1][0])
        next_sequence += 1
    return paired_codes


def qookie_progress(lines, result_index, suite, api, sort_codes):
    """Only the legacy resource runner emits the fixed Qookie evidence sequence."""
    status = "INSTRUMENTATION_STATUS: stream="
    marker = status + "QOOKIE_"
    receipts = []
    paired = []
    for index, line in enumerate(lines):
        if not line.startswith("INSTRUMENTATION_STATUS_CODE:"):
            continue
        if line == "INSTRUMENTATION_STATUS_CODE: 0" or index in sort_codes:
            continue
        check(suite == "legacy-resources" and line == "INSTRUMENTATION_STATUS_CODE: 2" and
              0 < index < result_index and lines[index - 1].startswith(marker), "unexpected progress code")
        paired.append(index - 1)
        receipts.append(lines[index - 1][len(status):])
    check(paired == [i for i, line in enumerate(lines) if line.startswith(marker)],
          "unpaired Qookie progress receipt")
    if suite != "legacy-resources":
        return

    # The order is the order of actual layout/resolution/style cases, not just a
    # count that could be satisfied by repeating a single easy case.
    expected = []
    for dpi in (160, 288):
        for width in (240, 320):
            stem = f"qookie-{width}x240-{dpi}"
            for orbit in (135, 148, 150):
                expected.append(("hud", f"QOOKIE_HUD_PRE_DRAW {stem} orbit={orbit}.0"))
            for style in ("wheel", "fan"):
                for ring, rotation in ((102, 0), (113, 0), (113, 1)):
                    expected.append(("names", f"QOOKIE_NAMES {stem} style={style} ring={ring}.0 rotation={rotation} labelSp=18.0"))
                if width == 240 and dpi == 288:
                    expected.append(("names", f"QOOKIE_NAMES {stem} style={style} ring=113.0 rotation=0 labelSp=10.0"))

    check(len(receipts) == len(expected) == 38, "missing/extra Qookie progress receipts")
    decimal = r"(\d+(?:\.\d+)?)"
    for receipt, (kind, prefix) in zip(receipts, expected):
        if kind == "hud":
            m = re.fullmatch(re.escape(prefix) +
                             r" calls=(\d+) progressScrollX=(-?\d+) onlineScrollX=(-?\d+) visibleGlyphRegions=28"
                             r" thumbGap=(\d+) thumbTrackDelta=" + decimal +
                             r" timeGlyphs=17 minGlyphCorrelation=" + decimal +
                             r" seekCallbacks=(\d+) seekWidth=(\d+) seekValues=(none|\d+,\d+,\d+,\d+)"
                             r" seekPixels=(none|\d+,\d+,\d+,\d+) seekInputs=(none|[0-9.:;,-]+)", receipt)
            check(m is not None and int(m[1]) >= 1 and
                  all(-2**31 <= int(m[i]) < 2**31 for i in (2, 3)) and
                  0 <= int(m[4]) <= 240 and 0 <= float(m[5]) <= 1 and .45 <= float(m[6]) <= 1.000001,
                  "invalid or out-of-order HUD pre-draw/thumb/glyph receipt")
            if prefix.startswith("QOOKIE_HUD_PRE_DRAW qookie-240x240-288 "):
                check(int(m[7]) == 4 and 0 < int(m[8]) <= 240 and all(m[i] != "none" for i in (9, 10, 11)),
                      "missing native seek gesture receipts")
                verify_native_seek(int(m[8]), m[9], m[10], m[11], api)
            else:
                check(m[7] == "0" and m[8] == "0" and all(m[i] == "none" for i in (9, 10, 11)),
                      "unexpected native seek receipt")
        else:
            m = re.fullmatch(re.escape(prefix) + r" minGlyph=" + decimal + "x" + decimal +
                             r" stacked=(\d+) badges=" + decimal + "," + decimal + r" glyphs=16", receipt)
            check(m is not None and 8.99 <= float(m[1]) <= 240 and 10.99 <= float(m[2]) <= 240 and
                  0 <= int(m[3]) <= 8 and all(8 <= float(m[i]) <= 120 for i in (4, 5)),
                  "invalid or out-of-order wheel name receipt")


HIWEAR_STAGES = ("entry", "before", "loaded", "bottom")
HIWEAR_FRAME = re.compile(
    r"HIWEAR_FRAME (square|round)-(100|180) (entry|before|loaded|bottom) "
    r"sha=([0-9a-f]{64}),([0-9a-f]{64}) px=(\d+)x(\d+) owner=(-?\d+) window=(\d+) "
    r"ink=(\d+),(\d+),(\d+),(\d+) q=(\d+),(\d+) contrast=(\d+),(\d+) scroll=(\d+)")
HIWEAR_COMPLETE = re.compile(
    r"HIWEAR_MANUAL (square|round)-(100|180) reads=4 explicit=true denial=true retired=true touch=true crown=true "
    r"density=(\d+) owners=(-?\d+),(-?\d+),(-?\d+) restored=true")


def hiwear_shape(lines, shape, scale):
    check(shape in ("square", "round") and scale in ("100", "180") and len(lines) == 5, "unexpected HiWear receipt count/shape")
    frames=[]
    seen_frame_digests=set()
    owners=[]
    windows=[]
    scrolls=[]
    dimensions=[]
    for stage,line in zip(HIWEAR_STAGES,lines[:4]):
        match=HIWEAR_FRAME.fullmatch(line)
        check(match is not None and match.groups()[:3]==(shape,scale,stage),"invalid or misordered HiWear frame")
        width,height,owner,window,l,t,r,b,q1,q2,c1,c2,scroll=map(int,match.groups()[5:])
        check(100<=width<=4096 and 100<=height<=4096 and owner!=0 and window>=0
              and 0<=l<r<=width and 0<=t<b<=height and 450<=q1<=1000 and 450<=q2<=1000
              and 20<=c1<=255 and 20<=c2<=255 and scroll>=0,"invalid physical HiWear glyph proof")
        check(not seen_frame_digests.intersection((match[4],match[5])),"stale screenshot reused between stages")
        seen_frame_digests.update((match[4],match[5]))
        frames.append((stage,match[4],match[5],width,height))
        owners.append(owner);windows.append(window);scrolls.append(scroll);dimensions.append((width,height))
    done=HIWEAR_COMPLETE.fullmatch(lines[4])
    check(done is not None and done.groups()[:2]==(shape,scale),"missing full HiWear behavior receipt")
    dpi,original,rebuilt,ordinary=map(int,done.groups()[2:])
    check(80<=dpi<=1600 and len({original,rebuilt,ordinary})==3 and 0 not in (original,rebuilt,ordinary)
          and not {original,rebuilt,ordinary}.intersection(owners)
          and owners[0]!=owners[1] and owners[1:]==[owners[1]]*3
          and windows[1:]==[windows[1]]*3 and len(set(dimensions))==1 and scrolls[3]>scrolls[2],
          "wrong HiWear window, scroll or fresh density ownership")
    return frames


def hiwear_transcript(text,api,scale):
    # API19's boxed linker prints a benign startup warning to stdout before
    # instrumentation output. It is not a runner status and has no owner.
    lines=[line for line in text.splitlines() if line.strip()
           and not line.startswith("WARNING: linker: ")]
    end=["INSTRUMENTATION_RESULT: stream=PASS hiwear manual SDK "+api,"INSTRUMENTATION_CODE: -1"]
    check(len(lines)==22 and lines[-2:]==end,"missing/extra/truncated HiWear transcript")
    receipts=[]
    for i in range(0,20,2):
        prefix="INSTRUMENTATION_STATUS: stream="
        check(lines[i].startswith(prefix) and lines[i+1]=="INSTRUMENTATION_STATUS_CODE: 0",
              "unknown/orphan HiWear stream or status")
        receipts.append(lines[i][len(prefix):])
    verified={shape:hiwear_shape(receipts[i*5:(i+1)*5],shape,scale)
              for i,shape in enumerate(("square","round"))}
    dims={(width,height) for stages in verified.values() for _,_,_,width,height in stages}
    check(len(dims)==1 and (api!="19" or dims=={(240,240)}),"wrong physical legacy HiWear display")
    return verified


def verify_hiwear_files(folder,transcript,shape,scale):
    text=transcript.read_text()
    # API19's boxed linker prints a benign warning before instrumentation output;
    # strip it before deciding whether this is a legacy transcript or the direct
    # UI receipt file.
    lines=[line for line in text.splitlines() if not line.startswith("WARNING: linker: ")]
    if "\n".join(lines).lstrip().startswith("INSTRUMENTATION_STATUS:"):
        api_match=re.search(r"INSTRUMENTATION_RESULT: stream=PASS hiwear manual SDK (19|21|28)\n",text)
        check(api_match is not None,"missing legacy API receipt")
        frames=hiwear_transcript(text,api_match[1],scale)[shape]
    else:
        frames=hiwear_shape(lines,shape,scale)
    for stage,first,second,width,height in frames:
        for suffix,digest in (("-first",first),("",second)):
            data=(folder/f"hiwear-{shape}-{scale}-{stage}{suffix}.png").read_bytes()
            check(hashlib.sha256(data).hexdigest()==digest,"HiWear screenshot digest mismatch")
            check(screenshot(base64.b64encode(data))==data,"invalid original PNG")
            check(struct.unpack(">II",data[16:24])==(width,height),"HiWear screenshot dimensions mismatch")
def _watch_records(lines, result_index, mode, scale):
    # API19's boxed linker emits a benign startup warning on stdout before the
    # instrumentation stream. It has no owner and must not be parsed as a receipt.
    nonempty = [(index, line) for index, line in enumerate(lines)
                if line.strip() and not line.startswith("WARNING: linker: ")]
    stream = "INSTRUMENTATION_STATUS: stream="
    codes = set()
    frames = {}
    found = []
    if mode is None:
        check(not any("WATCH_LATER_" in line for line in lines), "unexpected Watch Later evidence")
        return codes, frames, found, None, nonempty
    prefix = f"watch-later-{mode[2]}-{scale}-{mode[1]}"
    # No arbitrary status0/status2, unknown markers, leading/trailing garbage,
    # unpaired multiline streams or hidden duplicate phases in this new runner.
    progress = [(index,line) for index,line in nonempty if index<result_index]
    pos=0
    overflow=None
    while pos<len(progress):
        index,line=progress[pos]
        check(line.startswith(stream), "unexpected or orphan Watch Later stream")
        message=line[len(stream):]
        if not message:
            pos+=1
            check(pos<len(progress),"truncated Watch Later stream")
            _,message=progress[pos]
        pos+=1
        check(pos<len(progress),"orphan Watch Later status")
        code_index,code=progress[pos]
        check(code=="INSTRUMENTATION_STATUS_CODE: 2","wrong/unpaired Watch Later status")
        codes.add(code_index)
        pos+=1
        stage=re.fullmatch(r"WATCH_LATER_STAGE "+re.escape(prefix)+r" ([a-z0-9-]+)",message)
        frame=re.fullmatch(r"WATCH_LATER_FRAME "+re.escape(prefix)+
                           r"-([a-z0-9-]+) ([1-9][0-9]{0,3})x([1-9][0-9]{0,3}) ([0-9a-f]{64})"
                           r" (diagnostic|score=([0-9]+(?:\.[0-9]+)?) contrast=([0-9]+(?:\.[0-9]+)?))",message)
        crown=re.fullmatch(r"WATCH_LATER_CROWN "+re.escape(prefix)+
                           r" overflow=([01]) direction=(none|forward|backward)"
                           r" before=(\d+):(-?\d+):(-?\d+) after=(\d+):(-?\d+):(-?\d+)",message)
        sample=r"([0-9]{1,4}:-?[0-9]{1,6}:-?[0-9]{1,7})"
        listing=re.fullmatch(r"WATCH_LATER_LIST "+re.escape(prefix)+r" (fits|forward|backward)="
                             +sample+">"+sample+r"(?:>"+sample+r" padding=([0-9]{1,4}),([0-9]{1,4}) height=([1-9][0-9]{0,3}))?",message)
        check(sum(x is not None for x in (stage,frame,crown,listing))==1,"malformed Watch Later receipt")
        if listing:
            check(mode[1]=="options" and not found, "wrong list witness owner")
            if listing[1]=="fits":
                check(listing[2]==listing[3] and listing[4] is None, "unstable fitting list")
            else:
                check(listing[4] is not None and int(listing[5])+int(listing[6])<int(listing[7]),
                      "collapsed or incomplete list")
                def position(raw):
                    row,top,_=map(int,raw.split(":"))
                    return row,-top
                a,b,c=map(position,listing.group(2,3,4))
                check((a<b>c if listing[1]=="forward" else a>b<c), "missing actual list reversal")
            found.append("list")
        elif stage:
            found.append("stage:"+stage[1])
        elif frame:
            name=frame[1]
            check(name not in frames,"duplicate Watch Later frame")
            diagnostic=frame[5]=="diagnostic"
            check(diagnostic == (name in ("opened","crown","last-card","first-card")),"diagnostic cannot satisfy actual glyph proof")
            if not diagnostic:
                check(.45<=float(frame[6])<=1.000001 and 20<=float(frame[7])<=255,
                      "actual complete glyph/blank score below threshold")
            frames[name]=(int(frame[2]),int(frame[3]),frame[4])
            found.append("frame:"+name)
        else:
            check(mode[1]=="options" and overflow is None,"duplicate or unexpected crown receipt")
            overflow=int(crown[1])
            direction=crown[2]
            before=tuple(int(crown[i]) for i in (3,4,5))
            after=tuple(int(crown[i]) for i in (6,7,8))
            # Actual first visible row and its top, not estimated offset alone.
            movement=(after[0]>before[0])-(after[0]<before[0]) if after[0]!=before[0] else (before[1]>after[1])-(before[1]<after[1])
            check((overflow==0 and direction=="none" and before==after)
                  or (overflow==1 and ((direction=="forward" and movement>0) or (direction=="backward" and movement<0))),
                  "unproven actual crown overflow/direction")
            found.append("crown")
    return codes, frames, found, overflow, nonempty


def _options_order(overflow, scale):
    def pair(name): return ["frame:"+name+"-first","frame:"+name]
    expected=["list","frame:last-card","stage:last-back","frame:first-card","frame:opened","crown"]
    if overflow:expected.append("frame:crown")
    for i in range(4):expected+=pair(f"option{i}")+[f"stage:option{i}"]
    expected+=pair("cancel")+["stage:cancel"]
    if scale=="100":expected.append("stage:ordinary")
    return expected


def watch_later_progress(lines, result_index, suite, api, scale, require_terminal=True):
    """Strict Watch Later-only stream/code envelopes, exact ordered actual proofs."""
    mode = re.fullmatch(r"watch-later-(options|removal)-(square|round)", suite)
    codes, frames, found, overflow, nonempty = _watch_records(lines, result_index, mode, scale)
    if mode is None:
        return codes, frames
    if require_terminal:
        terminal=[line for index,line in nonempty if index>=result_index]
        check(len(terminal)==2 and terminal[0].startswith("INSTRUMENTATION_RESULT: stream=")
              and terminal[1]=="INSTRUMENTATION_CODE: -1", "post-terminal Watch Later evidence")
    else:
        # Standard callers already verified the actual AndroidJUnitRunner
        # method start and successful terminal; never invent a Legacy result.
        check(result_index==len(lines), "unconsumed Watch Later method progress")
    def pair(name): return ["frame:"+name+"-first","frame:"+name]
    if mode[1]=="options":
        check(overflow is not None,"missing actual crown overflow disposition")
        expected = _options_order(overflow, scale)
    else:
        expected=["stage:filter"] if scale=="100" else []
        expected+=["stage:ordinary"]+pair("confirm")
        for name in ("cancelled","failed","success"):expected+=pair(name)+["stage:"+name]
        expected+=["stage:read-"+x for x in ("http","null-row","missing-aid","zero-aid","null-list")]
        expected+=pair("malformed")+pair("reread")+["stage:reread"]
        for name in ("http-failed","missing-failed","null-failed","deferred","repeated"):
            expected+=pair(name)+["stage:"+name]
    check(found==expected+["stage:complete"],"missing/reordered/repeated Watch Later evidence")
    geometries={size[:2] for size in frames.values()}
    check(len(geometries)==1 and (api!="19" or geometries=={(240,240)}),"inconsistent physical Watch Later screenshots")
    return codes,frames


def verify_watch_images(text, api, suite, scale, directory):
    verify_result(text, api, suite, scale)
    lines = text.splitlines()
    end = next(i for i,line in enumerate(lines) if line.startswith("INSTRUMENTATION_RESULT:"))
    _, frames = watch_later_progress(lines, end, suite, api, scale)
    mode = re.fullmatch(r"watch-later-(options|removal)-(square|round)", suite)
    check(mode is not None, "not a Watch Later suite")
    prefix = f"watch-later-{mode[2]}-{scale}-{mode[1]}"
    verify_watch_frame_files(frames,prefix,directory)


def verify_watch_frame_files(frames,prefix,directory,expected_size=None,fetch=None):
    """Same original PNG integrity for legacy and standard Watch Later only.
    An optional standard caller can retrieve a missing exact fixture file.
    A mismatching present file is never overwritten by a fallback.
    """
    names=set()
    for name,(w,h,digest) in frames.items():
        filename=f"{prefix}-{name}.png"
        check(re.fullmatch(r"watch-later-(?:round|square)-(?:100|150|180)-(?:options|removal)-[a-z0-9-]+\.png",filename) is not None,
              "invalid Watch Later fixture filename")
        path=directory/filename
        check(not path.is_symlink(), "unexpected Watch Later screenshot link")
        missing=not path.exists()
        if missing and fetch is not None:
            raw=fetch(filename)
        else:
            raw=path.read_bytes()
        check(expected_size is None or (w,h)==expected_size,"Watch Later receipt dimensions differ from actual device")
        check(hashlib.sha256(raw).hexdigest()==digest and len(raw)>=500
              and (int.from_bytes(raw[16:20],"big"),int.from_bytes(raw[20:24],"big"))==(w,h)
              and screenshot(base64.b64encode(raw))==raw,"missing or changed original Watch Later PNG")
        if missing:
            path.write_bytes(raw)
        names.add(filename)
    return names

def verify_rotary_receipts(lines, terminal, api):
    """Require the three physical field frames PLUS each actual parent-return
    lifecycle, durable tier, and final real reopen. A diagnostic title tap can
    never substitute for a failed physical Back."""
    def markers(name):
        found = [(i, line) for i, line in enumerate(lines) if name in line]
        for i, line in found:
            check(line.startswith(name + " ") and 0 < i < terminal
                  and lines[i - 1] == "INSTRUMENTATION_STATUS: stream="
                  and i + 2 < terminal and lines[i + 1] == ""
                  and lines[i + 2] == "INSTRUMENTATION_STATUS_CODE: 0",
                  "malformed or unpaired rotary receipt")
        return found

    def rect(value, optional=False):
        if optional and value == "none":
            return None
        check(re.fullmatch(r"-?\d+,-?\d+,-?\d+,-?\d+", value) is not None, "bad rotary visible frame")
        r = tuple(map(int, value.split(",")))
        check(r[2] > r[0] and r[3] > r[1], "empty rotary visible frame")
        return r

    def window(v, prefix):
        available = v[prefix + "Available"] == "true"
        visible = v[prefix + "Visible"] == "true"
        bounds = v[prefix + "Bounds"]
        check(v[prefix + "Available"] in ("true", "false") and v[prefix + "Visible"] in ("true", "false"),
              "invalid IME window state")
        if visible:
            pattern = r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\];"
            check(available and re.fullmatch("(?:" + pattern + ")+", bounds) is not None,
                  "missing physical IME window bounds")
            for actual in re.finditer(pattern, bounds):
                x0, y0, x1, y1 = map(int, actual.groups())
                check(x1 > x0 and y1 > y0, "empty IME window bounds")
        else:
            check(bounds == "none", "hidden IME has contradictory bounds")
        if api == "19":
            check(not available and not visible, "API19 has no interactive IME window enumeration")
        return available, visible

    def leave(receipt, tier, stored):
        keys = ("tier sameOwner ownerAtPause targetAtPause app target resumed paused stopped destroyed "
                "parentReturned actualBack disk backCount pairsBeforeFinalBack imeInitiallyVisible imeDismissed frameOccluded "
                "frameDismissed windowDismissed threshold tolerance baseline beforeBack dismissalFrame "
                "firstWindowAvailable firstWindowVisible firstWindowBounds dismissalWindowAvailable "
                "dismissalWindowVisible dismissalWindowBounds created resumes pauses stops destroys "
                "parentResumes otherChildren callbackMain order dispatchBackDown dispatchBackUp dispatchBackHandled dispatchBackPairs").split()
        parts = receipt.split(" ")[1:]
        check(len(parts) == len(keys) and all(p.count("=") == 1 and p.split("=")[0] == k
              for p, k in zip(parts, keys)), "malformed, missing or repeated rotary leave field")
        v = dict(p.split("=") for p in parts)
        if stored is None:
            check(v["tier"] == tier and all(v[k] == "null" for k in ("ownerAtPause", "targetAtPause"))
                  and all(v[k] == "-1" for k in ("app", "target")), "deliberate empty/cancel changed an unset rotary tier")
        else:
            check(v["tier"] == tier and all(v[k] == str(stored) for k in
                  ("ownerAtPause", "targetAtPause", "app", "target")), "wrong saved rotary tier or owner value")
        check(all(v[k] == "true" for k in ("sameOwner", "resumed", "paused", "stopped", "destroyed",
              "parentReturned", "actualBack", "disk", "created", "callbackMain")),
              "missing actual lifecycle, return, disk or Back evidence")
        numeric = ("backCount", "pairsBeforeFinalBack", "threshold", "tolerance", "resumes", "pauses", "stops", "destroys",
                   "parentResumes", "otherChildren", "dispatchBackDown", "dispatchBackUp", "dispatchBackHandled", "dispatchBackPairs")
        check(all(re.fullmatch(r"\d+", v[k]) is not None for k in numeric), "invalid rotary counts")
        n = {k: int(v[k]) for k in numeric}
        check(n["backCount"] in (1, 2) and n["otherChildren"] == 0 and n["destroys"] == 1
              and min(n["resumes"], n["pauses"], n["stops"], n["parentResumes"]) > 0,
              "missing/ambiguous exact rotary Activity lifecycle")
        order = v["order"]
        check(re.fullmatch(r"CS[SRPT]*R[SRPT]*P[SRPT]*T[SRPT]*D", order) is not None
              and order.count("R") == n["resumes"] and order.count("P") == n["pauses"]
              and order.count("T") == n["stops"] and order.count("D") == n["destroys"],
              "wrong exact owner callback order or count")
        check(1 <= n["dispatchBackPairs"] <= min(n["dispatchBackDown"], n["dispatchBackUp"])
              and n["dispatchBackDown"] <= n["backCount"] and n["dispatchBackUp"] <= n["backCount"]
              and n["dispatchBackHandled"] <= n["dispatchBackDown"] + n["dispatchBackUp"]
              and 0 <= n["pairsBeforeFinalBack"] < n["backCount"]
              and n["dispatchBackPairs"] == n["pairsBeforeFinalBack"] + 1,
              "missing final complete owned Back DOWN/UP dispatch or inconsistent counts")
        flags = ("imeInitiallyVisible", "imeDismissed", "frameOccluded", "frameDismissed", "windowDismissed")
        check(all(v[k] in ("true", "false") for k in flags), "invalid rotary IME proof flag")
        b = {k: v[k] == "true" for k in flags}
        baseline, before = rect(v["baseline"]), rect(v["beforeBack"])
        after = rect(v["dismissalFrame"], optional=True)
        threshold, tolerance = n["threshold"], n["tolerance"]
        check(threshold >= max(4, (baseline[3] - baseline[1]) // 8) and 2 <= tolerance <= 12,
              "invalid IME physical measurement threshold")
        same_edges = lambda a, c: all(abs(a[i] - c[i]) <= tolerance for i in (0, 1, 2))
        height = lambda a: a[3] - a[1]
        occluded = (baseline[3] - before[3] >= threshold and height(baseline) - height(before) >= threshold
                    and same_edges(baseline, before))
        first_available, first_visible = window(v, "firstWindow")
        after_available, after_visible = window(v, "dismissalWindow")
        check(b["frameOccluded"] == occluded and b["imeInitiallyVisible"] == (occluded or first_visible),
              "contradictory rotary initial IME state")
        if n["backCount"] == 1:
            check(after is None and not after_available and not after_visible
                  and not b["imeDismissed"] and not b["frameDismissed"] and not b["windowDismissed"],
                  "single Back claims unobserved IME dismissal")
        else:
            check(after is not None, "second Back lacks actual after-frame")
            frame_dismissed = (occluded and after[3] - before[3] >= threshold
                               and abs(after[3] - baseline[3]) <= tolerance
                               and abs(height(after) - height(baseline)) <= tolerance
                               and same_edges(baseline, after))
            window_dismissed = first_available and first_visible and after_available and not after_visible
            check(b["imeDismissed"] and b["frameDismissed"] == frame_dismissed
                  and b["windowDismissed"] == window_dismissed and (frame_dismissed or window_dismissed)
                  and (not occluded or frame_dismissed) and (not first_visible or window_dismissed)
                  and not after_visible, "second Back without actual owned IME visible-to-hidden proof")
        return v

    def glyph_proof(parts, name, expected_glyphs, physical):
        keys = [name + suffix for suffix in ("Glyphs", "Frames", "Corr", "Ink", "Blank", "TitleCorr", "Frame", "Sha")]
        check(len(parts) == len(keys) and all(p.count("=") == 1 and p.split("=")[0] == k
              for p, k in zip(parts, keys)), "missing or malformed actual rotary compositor metrics")
        v = dict(p.split("=") for p in parts)
        check(v[name + "Glyphs"] == str(expected_glyphs) and v[name + "Frames"] == "2"
              and v[name + "Frame"] == f"{physical[0]}x{physical[1]}"
              and re.fullmatch(r"[0-9a-f]{64}", v[name + "Sha"]) is not None,
              "wrong actual rotary glyph count, stable frame count or display")
        for suffix, minimum in (("Corr", 450), ("Ink", 600), ("Blank", 600), ("TitleCorr", 450)):
            value = v[name + suffix]
            check(re.fullmatch(r"\d+", value) is not None and minimum <= int(value) <= 1000,
                  "actual rotary compositor glyph/blank/owner-title evidence failed")

    def wear_edit_witness(token, raw, stored):
        # The physical IME buffer and Done receipt are NOT proof that the
        # application's own EditText actually received the input. In particular,
        # a real Done can clear focus and synchronously clamp/save before the
        # instrumentation reads the field. Require actual same-owner callbacks in
        # exact order, not values reconstructed from the expected buffer.
        prefix = "wearEditWitness="
        check(token.startswith(prefix), "missing armed actual Wear editor callback receipt")
        samples = [part.split(",") for part in token[len(prefix):].split(";")]
        raw, saved = str(raw), str(stored)

        def sample(event, text, focus, pref):
            # Ordered actual flags: window, same screen, live editor, mapped
            # editor, same preferences, source callback, main thread, active.
            return [event, text, text, focus] + ["1"] * 8 + [pref, pref]

        entered = [sample("arm", "50", "1", "unset"), sample("text", raw, "1", "unset")]
        focused = entered + [sample("after", raw, "1", "unset")]
        normalized = entered + ([] if raw == saved else [sample("text", saved, "0", "unset")]) + [
            sample("pref", saved, "0", saved), sample("loss", saved, "0", saved),
            sample("after", saved, "0", saved)]
        check(samples == focused or samples == normalized,
              "wrong actual Wear editor raw/normalization/focus/pref order, identity or source")

    leaves, fields, reopened = markers("ROTARY_LEAVE_WITNESS"), markers("ROTARY_LEGACY"), markers("ROTARY_REOPEN_WITNESS")
    check(not any("ROTARY_TITLE_DIAGNOSTIC" in l for l in lines), "title diagnostic cannot replace a physical Back")
    check(len(leaves) == len(fields) == 3 and len(reopened) == 1, "missing or repeated rotary leave/field/reopen receipts")
    positions = []
    physical = None
    selected_ime = None
    for ((leave_index, leave_text), (field_index, receipt), tier, raw, stored, label_count) in zip(
            leaves, fields, ("detail", "comment", "general"), (999, 55, 3), (150, 55, 10), (12, 12, 13)):
        positions.extend((leave_index, field_index))
        leave(leave_text, tier, stored)
        prefix = f"ROTARY_LEGACY {tier} dpi=288 initial=50 raw={raw} stored={stored} touched=true frame="
        match = re.fullmatch(re.escape(prefix) + r"(\d+)x(\d+) (.+)", receipt)
        check(match is not None, "wrong rotary field receipt")
        size = (int(match[1]), int(match[2]))
        check(min(size) > 0 and (api != "19" or size == (240, 240)),
              "API19 rotary proof must use the actual 240x240 compositor")
        check(physical is None or physical == size, "rotary screenshots have different physical displays")
        physical = size
        parts = match[3].split(" ")
        check(len(parts) >= 16 and (api == "28" or len(parts) == 16), "missing/extra actual label/editor compositor evidence")
        glyph_proof(parts[:8], "label", label_count, size)
        glyph_proof(parts[8:16], "editor", 2, size)
        if api == "28":
            # Full-screen Wear IME must commit via its actual visible Done key;
            # a discarded IME edit is not an app settings persistence failure.
            proof = parts[16:28]
            keys = ("imeDigits imeDeleteTouches imeDone imeWindowClosed imeCommitted imeDoneFrame imeDoneSha imeDonePoint imeDoneComponent imeDoneWindowPackage imeDoneBuffered imeDoneAppBefore").split()
            check(len(proof) == len(keys) and all(p.count("=") == 1 and p.split("=")[0] == k
                  for p, k in zip(proof, keys)), "missing actual Wear IME Done/commit proof")
            v = dict(p.split("=") for p in proof)
            check(v["imeDigits"] == str(raw) and v["imeCommitted"] == str(raw)
                  and v["imeDeleteTouches"] == "2" and v["imeDone"] == v["imeWindowClosed"] == "true"
                  and v["imeDoneBuffered"] == str(raw) and v["imeDoneAppBefore"] == "50"
                  and v["imeDoneFrame"] == f"{size[0]}x{size[1]}" and re.fullmatch(r"[0-9a-f]{64}", v["imeDoneSha"]),
                  "actual Wear numeric/Done committed value or compositor binding missing")
            hit = re.fullmatch(r"(\d+),(\d+)", v["imeDonePoint"])
            check(hit is not None and 0 <= int(hit[1]) < size[0] and 0 <= int(hit[2]) < size[1],
                  "actual Wear Done touch outside physical display")
            component = fixture_component(v["imeDoneComponent"], v["imeDoneWindowPackage"])
            check(selected_ime is None or component == selected_ime, "androidTest fixture keyboard owner changed across rotary tiers")
            selected_ime = component
            check(len(parts) >= 29, "missing actual Wear editor witness after physical Done")
            wear_edit_witness(parts[28], raw, stored)
            cancel = parts[29:]
            if tier == "detail":
                check(len(cancel) > 19 and cancel[:2] == ["imeCancelTyped=9", "imeCancelDelete=true"]
                      and cancel[2] == f"imeCancelFrame={size[0]}x{size[1]}"
                      and re.fullmatch(r"imeCancelSha=[0-9a-f]{64}", cancel[3]) is not None
                      and cancel[4:6] == ["imeCancelComponent=" + component, "imeCancelWindowPackage=" + v["imeDoneWindowPackage"]]
                      and cancel[6:10] == ["imeCancelBuffered=empty", "imeCancelAppBefore=50",
                                           "imeCancelOld=50", "imeCancelAfterDismissal=50"]
                      and cancel[18] == "wearCancelProof",
                      "missing real deliberate-empty Wear IME cancellation proof")
                # Old 50 before the actual cancel touch is itself an independently
                # paired genuine editor frame, not merely an existing PNG file.
                glyph_proof(cancel[10:18], "cancelEditor", 2, size)
                negative = leave("CANCEL " + " ".join(cancel[19:]), "detail", None)
                check(negative["backCount"] == "2" and negative["firstWindowVisible"] == "true"
                      and negative["windowDismissed"] == "true", "Wear cancel must prove actual IME dismissal and parent Back")
            else:
                check(not cancel, "extra Wear cancel proof outside the detail negative control")
    positions.append(reopened[0][0])
    check(positions == sorted(positions) and len(set(positions)) == len(positions),
          "out-of-order rotary leave/field/reopen receipts")
    reopen_prefix = "ROTARY_REOPEN_WITNESS detail=150 comment=55 general=10 actualResumed=true "
    check(reopened[0][1].startswith(reopen_prefix), "missing actual final reopened rotary values")
    parts = reopened[0][1][len(reopen_prefix):].split(" ")
    check(len(parts) == 24, "missing actual reopened compositor evidence")
    for i, (tier, count) in enumerate((("detail", 3), ("comment", 2), ("general", 2))):
        glyph_proof(parts[8*i:8*(i+1)], tier, count, physical)
    # This custom framework suite emits exactly seven status0 stream envelopes.
    # Unknown/truncated ROTARY markers, extra status fields, and orphan status
    # codes cannot be silently ignored around otherwise valid positive receipts.
    check(not any(("ROTARY_" in line or line.startswith("ROTARY")) and i not in positions
                  for i, line in enumerate(lines)), "unknown/truncated rotary evidence")
    fields = [i for i, line in enumerate(lines) if line.startswith("INSTRUMENTATION_STATUS:")]
    codes = [i for i, line in enumerate(lines) if line.startswith("INSTRUMENTATION_STATUS_CODE:")]
    check(fields == [i - 1 for i in positions] and codes == [i + 2 for i in positions],
          "extra or orphan rotary status envelope")


ACCOUNT_STAGES=("remember","trust","remember-on","provider","challenge","trust-on","history-file","history")
ACCOUNT_CHECKED=(0,0,1,1,-1,1,-1,-1)
ACCOUNT_CONSENTS=(0,0,1,1,1,2,0,0)


def account_frames(records,shape,scale,expected_native,expected_ime=False):
    check(expected_native in ("0","1"),"unknown native account matrix profile")
    check(shape in ("square","round") and scale in ("100","180"),"unexpected account profile")
    check(len(records)==len(ACCOUNT_STAGES)+1,"missing/repeated account frame or summary")
    frames=[]
    for row,stage,checked,consents in zip(records,ACCOUNT_STAGES,ACCOUNT_CHECKED,ACCOUNT_CONSENTS):
        pattern=(rf"ACCOUNT_UI_FRAME account-{shape}-{scale} {stage} sha=([0-9a-f]{{64}}),([0-9a-f]{{64}})"
                 r" px=([1-9][0-9]*)x([1-9][0-9]*) owner=(-?[1-9][0-9]*) window=([0-9]+)"
                 r" native=([01]) logical=([01]) viewport=([0-9]+),([0-9]+),([0-9]+),([0-9]+) point=([0-9]+),([0-9]+)"
                 r" ink=([0-9]+),([0-9]+),([0-9]+),([0-9]+)"
                 r" q=([0-9]+),([0-9]+) contrast=([0-9]+),([0-9]+) checked=(-?\d+) consentMask=([0-3]) scroll=([0-9]+)")
        m=re.fullmatch(pattern,row)
        check(m is not None,"invalid/out-of-order actual account glyph receipt")
        first,second=m[1],m[2]
        width,height,owner,window=map(int,m.groups()[2:6])
        native,logical=m.groups()[6:8]
        vl,vt,vr,vb,x,y,left,top,right,bottom=map(int,m.groups()[8:18])
        q1,q2,c1,c2,state,consentMask,scroll=map(int,m.groups()[18:])
        check(0<=window<2147483647 and width<=2048 and height<=2048 and width*height<=3500000 and
              0<=left<right<=width and 0<=top<bottom<=height and
              8<=(right-left)*(bottom-top)<=200000 and
              450<=q1<=1000 and 450<=q2<=1000 and 20<=c1<=255 and 20<=c2<=255
              and state==checked and consentMask==consents,"account glyph geometry/correlation/control state invalid")
        check(native==expected_native and logical==("1" if shape=="round" else "0"),
              "observed native/selected account shapes differ from matrix")
        check(0<=vl<=left<right<=vr<=width and 0<=vt<=top<bottom<=vb<=height and
              left<=x<right and top<=y<bottom and x==(left+right)//2 and y==(top+bottom)//2,
              "account glyph or evidence point outside attached viewport")
        if native=="1" or logical=="1":
            radius=min(width,height)//2-2
            pts=((left,top),(right-1,top),(left,bottom-1),(right-1,bottom-1),(x,y))
            check(radius>0 and all((px-width//2)**2+(py-height//2)**2<=radius**2 for px,py in pts),
                  "account glyph extents/point outside physical or selected circle")
        frames.append((stage,first,second,width,height,owner,window,(left,top,right,bottom)))
    summary=re.fullmatch(rf"ACCOUNT_UI account-{shape}-{scale} consent=true mfa=true cancelled=true replaced=true "
                         r"backup=true history=true exported=true sharedChooser=true restored=true stableInsets=true insetGeometry=(-?[0-9]{1,5}(?:,-?[0-9]{1,5}){13}) width=([1-9][0-9]*) height=([1-9][0-9]*)"+
                         (r" fixtureImeCommits=8 imeRestored=true stockHandwriting=NOT_RUN" if expected_ime else ""),records[-1])
    check(summary is not None,"missing actual account completion/restore receipt")
    dims={(f[3],f[4]) for f in frames}
    check(dims=={(int(summary[2]),int(summary[3]))},"mixed account screenshot dimensions")
    origin,top,deep,shallow,height,inset,*pads=map(int,summary[1].split(","))
    screen_height=int(summary[3])
    check(-2048<=origin<=2048 and 1<top<screen_height and 16<height<=screen_height and
          -104<=deep<0 and 0<=shallow<=2 and 0<=inset<=screen_height,
          "invalid actual inset displacement witness")
    expected=[]
    for y,h in ((top,height),(top,height-1),(top,height-2),(top+3,height-8)):
        t=max(0,inset-y) if expected_native=="1" or shape=="round" else 0
        b=max(0,y+h+inset-screen_height) if expected_native=="1" or shape=="round" else 0
        expected.extend((0,0) if t+b>=h else (t,b))
    check(pads==expected,"persistent insets differ from stable layout geometry")
    old={(f[5],f[6]) for f in frames[:6]};new={(f[5],f[6]) for f in frames[6:]}
    check(len(old)==1 and len(new)==1 and next(iter(old))[0]!=next(iter(new))[0],"wrong account/reopened activity owner")
    return frames


def account_raw(text,mode,scale=None,*,expected_native,expected_ime=False):
    check(mode in ("legacy","standard") and (not expected_ime or mode=="standard"),"bad account receipt source")
    lines=[line for line in text.splitlines() if line.strip()]
    actual_results=[i for i,line in enumerate(lines) if line.startswith("INSTRUMENTATION_RESULT:")]
    terminals=[i for i,line in enumerate(lines) if line.startswith("INSTRUMENTATION_CODE:")]
    check(bool(actual_results) and len(terminals)==1 and terminals[0]==len(lines)-1 and
          lines[terminals[0]]=="INSTRUMENTATION_CODE: -1" and 0<actual_results[0]<terminals[0] and
          all(i<terminals[0] for i in actual_results),"missing/reordered actual account result or terminal")
    boundary=actual_results[0]
    if mode=="legacy":
        check(len(actual_results)==1 and re.fullmatch(r"INSTRUMENTATION_RESULT: stream=PASS hiwear account SDK (19|21|28)",lines[boundary]) is not None,
              "missing actual legacy account result")
    else:
        # Actual AndroidJUnitRunner raw format observed in existing device runs.
        # Its JUnit verdict remains separately checked by the existing CI report.
        check(sum(lines[i]=="INSTRUMENTATION_RESULT: stream=" for i in actual_results)==1,
              "missing actual AndroidJUnitRunner result stream")
    records=[];pairs=[]
    marker="INSTRUMENTATION_STATUS: stream="
    code="INSTRUMENTATION_STATUS_CODE: "+("0" if mode=="legacy" else "2")
    for i,line in enumerate(lines):
        # Every known prefix, even truncated or malformed markers, must be accounted for.
        # Nothing account-related may appear after the first actual final result.
        if "ACCOUNT_UI" not in line:continue
        check(i<boundary and i+1<boundary,"post-result/orphan account proof")
        if mode=="legacy":
            check(line.startswith(marker+"ACCOUNT_UI"),"orphan/malformed legacy account proof")
            value=line[len(marker):]
        else:
            check(i>0 and lines[i-1]==marker and line.startswith("ACCOUNT_UI"),"orphan/malformed standard account proof")
            value=line
        check(value.startswith("ACCOUNT_UI_FRAME account-") or value.startswith("ACCOUNT_UI account-"),
              "invalid/truncated account marker")
        check(lines[i+1]==code,"invalid account progress status")
        records.append(value);pairs.append(i+1)
    check(len(records)==2*(len(ACCOUNT_STAGES)+1),"missing/duplicated raw account shape receipts")
    if mode=="legacy":
        check([i for i,line in enumerate(lines) if line==code]==pairs,"unexpected account fixture status")
    blocks=[records[i:i+len(ACCOUNT_STAGES)+1] for i in (0,len(ACCOUNT_STAGES)+1)]
    keys=[];out={}
    for block in blocks:
        header=re.match(r"ACCOUNT_UI_FRAME account-(square|round)-(100|180) ",block[0])
        check(header is not None,"missing raw account shape identity")
        key=(header[1],header[2]);keys.append(key)
        out[key]=(block,account_frames(block,*key,expected_native,expected_ime))
    expected=[("square",scale),("round",scale)] if mode=="legacy" else [("square","100"),("round","180")]
    check(keys==expected if mode=="legacy" else set(keys)==set(expected),"wrong/mixed raw account shapes")
    return out


def decoded_account_ink(data,width,height,ink):
    """Validate original native RGB/RGBA8 compositor PNG, CRC, exact bounded zlib,
    scanline filters, opacity and real contrast in the asserted full-glyph rectangle."""
    check(0<len(data)<=8*1024*1024 and screenshot(base64.b64encode(data))==data,"invalid account PNG")
    check(struct.unpack(">II",data[16:24])==(width,height),"account PNG off-shape")
    pos,channels,parts,ended,closed=8,None,[],False,False
    while pos<len(data):
        size,tag=struct.unpack(">I4s",data[pos:pos+8]);end=pos+size+12;chunk=data[pos+8:end-4]
        if tag==b"IHDR":
            w,h,depth,mode,comp,filt,interlace=struct.unpack(">IIBBBBB",chunk)
            check(pos==8 and (w,h,depth,comp,filt,interlace)==(width,height,8,0,0,0) and mode in (2,6),"account PNG mode/geometry")
            channels=3 if mode==2 else 4
        elif tag==b"tRNS":raise ValueError("transparent account screen")
        elif tag==b"IDAT":
            check(channels is not None and not closed,"nonconsecutive account PNG pixels");parts.append(chunk)
        elif tag==b"IEND":ended=True;check(end==len(data),"account PNG trailer")
        else:
            if parts:closed=True
            check(bool(tag[0]&32),"unexpected critical account PNG chunk")
        pos=end
    check(ended and channels and parts,"account PNG missing data")
    stride=width*channels;size=height*(stride+1)
    try:
        decoder=zlib.decompressobj();raw=decoder.decompress(b"".join(parts),size+1)
    except zlib.error as exc:raise ValueError("invalid account compressed pixels") from exc
    check(len(raw)==size and decoder.eof and not decoder.unused_data and not decoder.unconsumed_tail,"wrong account pixel stream")
    prior=bytearray(stride);values=[]
    left,top,right,bottom=ink
    for y in range(height):
        offset=y*(stride+1);mode=raw[offset];row=bytearray(raw[offset+1:offset+1+stride])
        check(mode<=4,"unknown account scanline filter")
        for i in range(stride):
            a=row[i-channels] if i>=channels else 0;b=prior[i];c=prior[i-channels] if i>=channels else 0
            if mode==1:pred=a
            elif mode==2:pred=b
            elif mode==3:pred=(a+b)//2
            elif mode==4:
                p=a+b-c;pa,pb,pc=abs(p-a),abs(p-b),abs(p-c)
                pred=a if pa<=pb and pa<=pc else b if pb<=pc else c
            else:pred=0
            row[i]=(row[i]+pred)&255
        if channels==4:check(row[3::4].count(255)==width,"nonopaque account compositor frame")
        if top<=y<bottom:
            for x in range(left,right):
                i=x*channels;values.append((row[i]+2*row[i+1]+row[i+2])//4)
        prior=row
    check(bool(values),"missing account glyph pixels")
    low,high=min(values),max(values)
    check(high-low>=20 and sum(v>=low+10 for v in values)>=8
          and sum(v<=high-10 for v in values)>=8,"blank/low-contrast actual account glyph pixels")


def verify_account_files(folder,receipt,raw,shape,scale,mode,expected_native,expected_ime=False):
    grouped=account_raw(raw.read_text(),mode,scale if mode=="legacy" else None,expected_native=expected_native,expected_ime=expected_ime)
    records,frames=grouped[(shape,scale)]
    check(receipt.read_text().splitlines()==records,"account sidecar differs from exact raw instrumentation receipts")
    for stage,first,second,width,height,owner,window,ink in frames:
        for suffix,digest in (("-first",first),("",second)):
            data=(folder/f"hiwear-account-{shape}-{scale}-{stage}{suffix}.png").read_bytes()
            check(hashlib.sha256(data).hexdigest()==digest,"account screenshot digest mismatch")
            decoded_account_ink(data,width,height,ink)


def watch_failure_fields(lines, result, suite):
    """Only data captured by the failing fixture, never its raw assertion or exception text."""
    if not re.fullmatch(r"watch-later-removal-(square|round)", suite):
        return ""
    index = lines.index(result)
    if index + 2 >= len(lines) or lines[-1:] != ["INSTRUMENTATION_CODE: 0"]:
        return ""
    marker = lines[index + 1]
    if sum(line.startswith(("WL_CONFIRM", "WL_FILTER")) for line in lines) != 1:
        return ""
    number, flag = r"[0-9]{1,5}", r"(?:true|false)"
    pair, counts = f"{number},{number}", f"{number},{number},{number}"
    if result.startswith("INSTRUMENTATION_RESULT: stream=FAIL: java.lang.AssertionError: actual horizontal filter swipe did not move: "):
        method = "readableFilter"
        pattern = (rf"WL_FILTER slop={number} screen={pair} round={flag} strip={pair} child=(?:-1|{number}) "
                   rf"pad={pair} offset={pair} range={number} y={number} sentX=(?:{number},){{6}}{number} "
                   rf"active={flag} attached={flag} sameRoot={flag} focus={flag} verticalAncestor={flag}")
    elif result.startswith("INSTRUMENTATION_RESULT: stream=FAIL: java.lang.AssertionError: failure must retain exact original menu; "):
        method = "awaitConfirmation"
        pattern = (rf"WL_CONFIRM xy={pair} before={counts} after={counts} final={counts} "
                   rf"owner=(?:confirm|menu|other) attached={flag},{flag}")
    else:
        return ""
    if not re.fullmatch(r"\s*at com\.RobinNotBad\.BiliClient\.ui\.WatchLaterMenuContract\."+method
                        +r"\(WatchLaterMenuContract\.java:[1-9][0-9]{0,4}\)", lines[index + 2]):
        return ""
    return (" " + marker) if re.fullmatch(pattern, marker) else ""


# Red-only call-site bindings for WatchLaterMenuContract.java. The host
# source-lock test checks these exact lines against the checked-out Java file.
WATCH_LATER_OPTIONS_SOURCE = {
    "await_throw": 1792, "require_throw": 1794,
    "hold_wait": 750, "snackbar_wait": 681, "menu_wait": 796,
    "open_hold": 618, "open_menu": 619, "open_last": 380, "open_first": 386,
    "ordinary_open": 409, "run_options": 182, "runner_options": 148,
    "last_back_wait": 382, "cancel_wait": 401,
    "ordinary_action_wait": 412, "ordinary_back_wait": 414,
    "hold_settled": 686, "hold_scroll": 725, "settled_wait": 1333,
    "scroll_snackbar_wait": 1359, "scroll_before": 1364,
    "scroll_up_wait": 1408, "scroll_after": 1415,
    "list_crown": 379, "list_initial": 333, "list_second": 335, "list_after": 365,
    "options_begin": 378, "options_end": 417,
}


def watch_later_timeout_receipt(locations, scale):
    """Select the final actual options callsite; unknown timeout chains stay raw red."""
    source = WATCH_LATER_OPTIONS_SOURCE
    def at(method, name):
        return method, str(source[name])
    run = at("run", "run_options")
    if (len(locations) < 3 or locations[0] != at("await", "await_throw")
            or locations[-1] != run):
        return None
    site, path = locations[-2], locations[1:-2]
    last = at("options", "open_last")
    first = at("options", "open_first")
    if site in (last, first):
        # Each consecutive frame is one real source call. Missing or inserted
        # frames cannot borrow a different stage's completed receipt.
        hold = at("openRow", "open_hold")
        menu = at("openRow", "open_menu")
        pre = (
            [at("physicalLongPress", "snackbar_wait"), hold],
            [at("settledScroll", "settled_wait"), at("physicalLongPress", "hold_settled"), hold],
            [at("scroll", "scroll_snackbar_wait"), at("physicalLongPress", "hold_scroll"), hold],
            [at("scroll", "scroll_up_wait"), at("physicalLongPress", "hold_scroll"), hold],
            [at("settledScroll", "settled_wait"), at("scroll", "scroll_before"),
             at("physicalLongPress", "hold_scroll"), hold],
            [at("settledScroll", "settled_wait"), at("scroll", "scroll_after"),
             at("physicalLongPress", "hold_scroll"), hold],
        )
        card = (
            [at("physicalLongPress", "hold_wait"), hold],
            [at("awaitDialog", "menu_wait"), menu],
        )
        if path in pre:
            return "stage:last-back" if site == first else "list"
        if path in card:
            return "frame:first-card" if site == first else "frame:last-card"
        return None
    direct = {
        at("options", "last_back_wait"): "frame:last-card",
        at("options", "cancel_wait"): "frame:cancel",
    }
    if scale == "100":
        direct.update({
            at("options", "ordinary_action_wait"): "stage:cancel",
            at("options", "ordinary_back_wait"): "stage:cancel",
        })
    if site in direct:
        return direct[site] if not path else None
    if site == at("options", "ordinary_open"):
        return ("stage:cancel" if scale == "100"
                and path == [at("awaitDialog", "menu_wait")] else None)
    if site == at("options", "list_crown"):
        if path in ([at("settledScroll", "settled_wait"), at("verifyListCrown", name)]
                    for name in ("list_initial", "list_second", "list_after")):
            return "start"
    return None  # no precise source/phase claim for unknown primary await chains


def watch_later_non_timeout_locations(locations):
    """Retain the existing bounded non-timeout assertion diagnostics."""
    source = WATCH_LATER_OPTIONS_SOURCE
    def at(method, name):
        return method, str(source[name])
    last = at("options", "open_last")
    first = at("options", "open_first")
    run = at("run", "run_options")
    opening = [i for i, (method, _) in enumerate(locations) if method == "openRow"]
    if opening:
        if opening != [len(locations) - 3] or opening[0] == 0:
            return False
        i = opening[0]
        if (locations[i+1] not in (last, first) or locations[i+2] != run
                or (locations[i-1][0], locations[i]) not in (
                    ("physicalLongPress", at("openRow", "open_hold")),
                    ("awaitDialog", at("openRow", "open_menu")))):
            return False
    return locations[0][0] != "require" or locations[0] == at("require", "require_throw")


def options_failure(lines, suite, result, scale):
    """Red only. Require the actual primary call chain into the KitKat runner."""
    unavailable = "runner-fail frames=unavailable"
    end = "INSTRUMENTATION_CODE: 0"
    if (len(lines) > 512 or any(len(line) > 2048 for line in lines)
            or not re.fullmatch(r"INSTRUMENTATION_RESULT: stream=FAIL: java\.lang\.AssertionError(?:: .*)?", result)
            or sum(line.lstrip().startswith("INSTRUMENTATION_RESULT") for line in lines) != 1
            or [line for line in lines if line.lstrip().startswith("INSTRUMENTATION_CODE")] != [end]
            or lines[-1:] != [end] or scale not in ("100","150","180")):
        return unavailable
    index = lines.index(result)
    owner = r"[\t ]+at com\.RobinNotBad\.BiliClient\.ui\."
    locations = []
    source = WATCH_LATER_OPTIONS_SOURCE
    for line in lines[index+1:-1]:
        if re.fullmatch(owner+rf"KitkatWatchUiDeviceTest\.onStart\(KitkatWatchUiDeviceTest\.java:{source['runner_options']}\)", line):
            break
        frame = re.fullmatch(owner+r"WatchLaterMenuContract\.(require|await|options|run|verifyListCrown|"
                             r"physicalLongPress|openRow|awaitDialog|settledScroll|readable|crown|back|tap|"
                             r"proof|capture|active|scroll|pointer|saveFrame)\(WatchLaterMenuContract\.java:([1-9]\d{0,3})\)",
                             line, re.ASCII)
        if not frame or int(frame[2]) > source["require_throw"]:
            return unavailable
        locations.append(frame.groups())
    else:
        return unavailable
    if len(locations) < 2 or locations[-2][0] != "options" or locations[-1] != ("run", str(source["run_options"])):
        return unavailable
    if not source["options_begin"] <= int(locations[-2][1]) < source["options_end"]:
        return unavailable
    receipt = None
    if locations[0][0] == "await":
        receipt = watch_later_timeout_receipt(locations, scale)
        if receipt is None:
            return unavailable
    elif not watch_later_non_timeout_locations(locations):
        return unavailable
    mode = re.fullmatch(r"watch-later-(options)-(round|square)", suite)
    prefix = f"watch-later-{mode[2]}-{scale}-options"
    progress = [line for line in lines[:index] if line.strip()]
    # A post-failure diagnostic is never a completed action.
    if (len(progress) >= 2 and progress[-1] == "INSTRUMENTATION_STATUS_CODE: 2" and
            re.fullmatch(r"INSTRUMENTATION_STATUS: stream=WATCH_LATER_FRAME "+prefix+
                         r"-failure [1-9][0-9]{0,3}x[1-9][0-9]{0,3} [0-9a-f]{64} diagnostic", progress[-2])):
        progress = progress[:-2]
    try:
        _, _, found, overflow, _ = _watch_records(progress, len(progress), mode, scale)
    except (ValueError, OverflowError):
        return unavailable
    expected = _options_order(overflow, scale)
    if found != expected[:len(found)]:
        return unavailable
    last = expected[len(found)-1] if found else "start"
    if receipt is not None and last != receipt:
        return unavailable
    return "runner-fail frames=" + ",".join(f"{method}:{number}" for method,number in locations[:4]) + " last=" + last


def watch_predown_fields(lines, result, suite, scale, api):
    """Bound to the original KitKat removal pre-DOWN failing call, red only."""
    if (api, suite, scale) != ("19", "watch-later-removal-square", "150") or lines[-1:] != ["INSTRUMENTATION_CODE: 0"]:
        return ""
    prefix = "INSTRUMENTATION_RESULT: stream=FAIL: java.lang.AssertionError: long press exact adapter/holder/target changed before DOWN stage="
    m = re.fullmatch(re.escape(prefix)+r"(outer-owner|inner-owner|holder|list-motion|row-identity|row-geometry|point)",result)
    if m is None or sum("changed before DOWN stage=" in line for line in lines) != 1:
        return ""
    try:
        src = Path(__file__).resolve().parents[2] / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/WatchLaterMenuContract.java"
        source = src.read_text(encoding="utf-8").splitlines()
        def site(statement):
            hits = [n for n,line in enumerate(source,1) if line.strip()==statement]
            return hits[0] if len(hits)==1 else -1
        frames = (("require",site('private static void require(boolean ok,String message) { if (!ok) throw new AssertionError(message); }')),
                  ("physicalLongPress",site('require(preDownOwned,preDownMessage);')),
                  ("openRow",site("physicalLongPress(aid);")))
        index = lines.index(result)
        for offset,(method,at) in enumerate(frames,1):
            frame = f"at com.RobinNotBad.BiliClient.ui.WatchLaterMenuContract.{method}(WatchLaterMenuContract.java:{at})"
            if at<0 or lines[index+offset].strip()!=frame:
                return ""
    except (OSError, UnicodeError, IndexError):
        return ""
    return " WL_PREDOWN stage="+m[1]


def terminal_diagnostic(lines, suite="", scale="", api=""):
    # The runner includes stack traces in stream=FAIL. Never echo its message,
    # arguments, window titles, package names outside the fixture, or arbitrary text.
    results = [line for line in lines if line.startswith("INSTRUMENTATION_RESULT:")]
    if len(results) != 1:
        return "missing" if not results else "multiple"
    if not results[0].startswith("INSTRUMENTATION_RESULT: stream=FAIL: "):
        return "unexpected"
    if re.fullmatch(r"watch-later-options-(round|square)", suite):
        return options_failure(lines, suite, results[0], scale)
    frames = []
    watch = re.fullmatch(r"watch-later-(?:options|removal)-(?:round|square)", suite)
    primary = False
    for line in lines:
        if watch:
            if line == results[0]:
                primary = True
                continue
            if not primary:
                continue
            if not line.lstrip().startswith("at "):
                break
        match = re.fullmatch(
            r"\s*at com\.RobinNotBad\.BiliClient\.ui\.[\w.$<>]+\("
            r"(HiwearManualAnnouncementContract|LegacyResourcesAcceptance|KitkatWatchUiDeviceTest"
            r"|LegacyRotarySensitivityAcceptance|PlayerMoreSortTouch|NotificationAcceptance"
            r"|QookieGeometryEvidence|QookieControlsDeviceTest|CodenameAcceptance)\.java:([1-9][0-9]{0,4})\)", line)
        if watch and not match:
            match = re.fullmatch(
                r"\s*at com\.RobinNotBad\.BiliClient\.ui\.(WatchLaterMenuContract)\."
                r"[a-zA-Z_$][a-zA-Z0-9_$]{0,127}\(\1\.java:([1-9][0-9]{0,4})\)", line)
        if not match and suite == "hiwear-account":
            for owner, name in (("hiwear", "HiwearAccountUiContract"), ("ui", "HiwearAccountVisualEvidence")):
                match = re.fullmatch(
                    r"\s*at com\.RobinNotBad\.BiliClient\." + owner + r"\.(" + name + r")\."
                    r"[a-zA-Z_$][a-zA-Z0-9_$]{0,127}\(\1\.java:([1-9][0-9]{0,4})\)", line)
                if match:
                    break
        if match:
            frames.append(match[1] + ":" + match[2])
            if len(frames) == 4:
                break
    details = ""
    if any(frame.startswith("CodenameAcceptance:") for frame in frames):
        flags = re.search(r",focus=(?:true|false),resumed=(?:true|false),destroyed=(?:true|false)"
                          r",attached=(?:true|false),sameToken=(?:true|false),warningAck=(?:true|false)"
                          r",finishing=(?:true|false),visibleRequired=(?:true|false),", results[0])
        if flags:
            details = " " + flags[0][1:-1]
    return "runner-fail frames=" + (",".join(frames) or "unavailable") + details + watch_failure_fields(lines, results[0], suite) + watch_predown_fields(lines, results[0], suite, scale, api)


HIWEAR_AUTO_SUITES = ("hiwear-auto-square", "hiwear-auto-round")


def hiwear_auto_text(raw):
    """Accept exact UTF-8 LF/CRLF framing without repairing damaged receipts."""
    if isinstance(raw, bytes):
        raw = raw.decode("utf-8", errors="strict")
    check(isinstance(raw, str), "invalid automatic announcement transcript")
    # The bytes-to-text boundary must preserve literal CR until after complete
    # CRLF pairs are normalized. str.splitlines() accepts other separators
    # (including VT, FF, NEL), and universal newline mode accepts lone CR.
    text = raw.replace("\r\n", "\n")
    check(text.endswith("\n") and not re.search(r"[\x00-\x09\x0b-\x1f\x7f-\x9f\u2028\u2029]", text),
          "invalid automatic announcement transcript framing")
    return text


def hiwear_auto_warning_evidence(api, ack, probes):
    return (ack in (0,1) and 0<=probes<=60 and ack<=probes
            and (api=="28" or (ack,probes)==(0,0)))


def hiwear_auto_geometry_diagnostic(header, primary, suite, api=None, preceding=()):
    """Only fixed shape/phase/numeric fields bound to the primary test frame."""
    if suite not in HIWEAR_AUTO_SUITES:
        return ""
    shape=suite.rsplit("-",1)[1]
    prefix="INSTRUMENTATION_RESULT: stream=FAIL: java.lang.AssertionError: "
    if not header.startswith(prefix):
        return ""
    marker=header[len(prefix):]
    methods=set(frame[2] for line,frame in primary
                if frame[1]=="com.RobinNotBad.BiliClient.ui.HiwearLegacyAutomaticContract"
                and re.fullmatch(r".*\(HiwearLegacyAutomaticContract\.java:[1-9][0-9]{0,4}\)",line))
    number=r"[0-9]{1,4}"
    signed=r"-?[0-9]{1,4}"
    pair=rf"{number},{number}"
    point=rf"{signed},{signed}"
    rect=rf"{point},{point}"
    if "touch" in methods and re.fullmatch(
            rf"HIWEAR_AUTO_RETURN {shape} (?:menu|recommend) host=[01],[01],[01],[01] root=[0-4]",marker):
        return " " + marker
    badge=re.fullmatch(rf"HIWEAR_AUTO_BADGE {shape} (?:later|reopen) physical=({pair}) profile=({pair})"
                       rf" origin={point} viewport={rect} padding={pair},{pair}"
                       rf" badgeAt={point} badgeSize=({pair}) visible=([01]) bounds=({rect})"
                       rf" depth=(na|{signed}) transformed=[01] scroll=[01],[01]",marker)
    # An exact source frame binds the marker; a message from another
    # method, nested cause, or pre-result log cannot supply geometry.
    if badge and any(m=="badge" or re.fullmatch(r"lambda\$badge\$[0-9]+",m) for m in methods):
        w,h=map(int,badge[1].split(","))
        pw,ph=map(int,badge[2].split(","))
        bw,bh=map(int,badge[3].split(","))
        l,t,r,b=map(int,badge[5].split(","))
        if 100<=w<=2000 and 100<=h<=2000 and 0<pw<=w and 0<ph<=h:
            if badge[4]=="0" and badge[6]=="na":
                return " " + marker  # no actual visible rectangle is claimed
            if badge[4]=="1" and badge[6]!="na" and bw>0 and bh>0 and l<r and t<b:
                # Match RoundGeometry.maxCornerDepth's Java float operations.
                # Exact offscreen and unsafe-arc predicates are independent
                # of the displayed ceil depth (1 px rounding allowance).
                radius=min(w,h)//2-2
                f32=lambda x: struct.unpack("f",struct.pack("f",x))[0]
                depth=f32(max(f32(math.hypot(x-w//2,y-h//2)) for x in (l,r) for y in (t,b))-radius)
                unsafe=l<0 or t<0 or r>w or b>h or (shape=="round" and depth>0)
                if unsafe and abs(int(badge[6])-math.ceil(depth))<=1:
                    return " " + marker
    title_and_origin,menu_sep,menu=marker.partition(" menuOrigin=")
    prefix,origin_sep,origin=title_and_origin.partition(" originBracket=")
    if menu_sep and (not origin_sep or shape!="square"):
        return ""
    title_marker,sep,control=prefix.partition(" menuControl=")
    title=re.fullmatch(rf"HIWEAR_AUTO_TITLE {shape} (?:menu|recommend) physical=({pair})"
                       rf" counts=({number}(?:,{number}){{13}}) window=(-1|[0-9]{{1,10}})"
                       rf" area=([0-9]{{1,9}}) shown={rect} scroll={rect} score=({number}),({number}) late=([01])"
                       rf" state=({number}(?:,{number}){{11}}) warning=([01]),(0|[1-9][0-9]?)",title_marker)
    if title and "touch" in methods:
        w,h=map(int,title[1].split(","))
        counts=list(map(int,title[2].split(",")))
        window,area,coverage,contrast=map(int,title.groups()[2:6])
        late=int(title[7]); state=list(map(int,title[8].split(",")))
        ack,probes=map(int,title.groups()[8:10])
        if sep:
            ref=re.fullmatch(r"([1-9][0-9]{0,3}),([01]),(0|[1-9][0-9]{0,3}),(0|[1-9][0-9]{0,2})",control)
            if (not ref or api!="21" or (w,h)!=(480,800) or late
                    or not title_marker.startswith(f"HIWEAR_AUTO_TITLE {shape} recommend ")):
                return ""
            index,same,cov,delta=map(int,ref.groups())
            if (index>counts[-1] or cov>1000 or delta>255
                    or (same and (coverage,contrast)!=(cov,delta))):
                return ""
        if origin_sep:
            match=re.fullmatch(r"([1-9][0-9]{0,3}),(0|[1-9][0-9]{0,9});"
                               r"(-?[0-9]{1,4}(?:,-?[0-9]{1,4}){19});"
                               r"(-?[0-9]{1,4}(?:,-?[0-9]{1,4}){19})",origin)
            if (not match or api!="21" or (w,h)!=(480,800) or late
                    or (coverage>=450 and contrast>=20)
                    or not title_marker.startswith(f"HIWEAR_AUTO_TITLE {shape} recommend ")):
                return ""
            index,bound_window=map(int,match.groups()[:2])
            if index>min(6,counts[-1]) or bound_window!=window:
                return ""
            snapshots=list(match.groups()[2:])
            if menu_sep:
                anchor=re.fullmatch(r"(0|[1-9][0-9]{0,4}),([0-9a-f]{64});"
                                    r"(-?[0-9]{1,4}(?:,-?[0-9]{1,4}){19});"
                                    r"(-?[0-9]{1,4}(?:,-?[0-9]{1,4}){19})",menu)
                if not anchor or int(anchor[1])==bound_window:
                    return ""
                # Match only the earlier Menu receipt's window and title PNG, not another
                # phase's SHA, unpaired text or post-failure output. Never a PASS receipt.
                lines=[s for s in preceding if s.strip()]
                indices=[i for i,s in enumerate(lines) if s.startswith("HIWEAR_AUTO square-180 menu ")]
                if len(indices)!=1:
                    return ""
                i=indices[0]
                n=r"[0-9]{1,5}"
                rect=rf"{n}(?:,{n}){{3}}"
                digest=r"[0-9a-f]{64}"
                binding=(rf"HIWEAR_AUTO square-180 menu w=480 h=800 physicalDpi={n} dpi={n} native=0 logical=0 "
                         rf"window={anchor[1]} x={n} y={n} strokes=[0-6] title={anchor[2]} first={digest} "
                         rf"touch={digest} after={digest} titleInk={rect} touchInk={rect} requests=2 warningAck=0 warningProbes=0")
                if (not 0<i<len(lines)-1 or lines[i-1]!="INSTRUMENTATION_STATUS: stream="
                        or lines[i+1]!="INSTRUMENTATION_STATUS_CODE: 0" or not re.fullmatch(binding,lines[i])):
                    return ""
                snapshots.extend(anchor.groups()[2:])
            for value in snapshots:
                values=list(map(int,value.split(",")))
                if any(abs(n)>4096 for n in values):
                    return ""
                if any(l>=r or t>=b for l,t,r,b in (values[8:12],values[12:16],values[16:20])):
                    return ""
        if (100<=w<=2000 and 100<=h<=2000 and counts[0]>0
                and all(a>=b for a,b in zip(counts,counts[1:]))
                and -1<=window<=2147483647 and 0<=area<=999999999
                and 0<=coverage<=1000 and 0<=contrast<=255
                and (counts[-1]>0 or (coverage,contrast)==(0,0))
                and bool(late)==(coverage>=450 and contrast>=20)
                and (counts[8]==0 or area>=64)
                and state[0] in (0,1,2) and state[3] in (0,1,2)
                and all(state[i] in (0,1) for i in (1,2,4,5,6,7,8,9))
                and hiwear_auto_warning_evidence(api,ack,probes) and probes<=counts[0]):
            return " " + marker
    return ""


def hiwear_auto_failure_diagnostic(raw, suite=None, api=None):
    """Red-only attribution for the framework runner's *actual* failed result.

    Android Log.getStackTraceString() normally indents Java stack frames
    with TAB. This diagnostic is separate from the acceptance parser, which
    still rejects every non-LF control character. Never print message text,
    arbitrary class names or unbound source locations.
    """
    if not isinstance(raw, (str, bytes)) or len(raw) > 128 * 1024:
        return "auto-failure diagnostic=unavailable framing=oversize-or-invalid"
    try:
        if isinstance(raw, bytes):
            raw = raw.decode("utf-8", errors="strict")
        else:
            raw.encode("utf-8", errors="strict")
    except UnicodeError:
        return "auto-failure diagnostic=unavailable framing=invalid-utf8"
    text = raw.replace("\r\n", "\n")
    if not text.endswith("\n"):
        return "auto-failure diagnostic=unavailable framing=truncated"
    # Only a leading TAB in an actual Java stack/continuation may be used
    # to recover failure context. Lone CR and alternate line boundaries
    # may never be interpreted as evidence, even in this red-only path.
    if re.search(r"[\x00-\x08\x0b-\x1f\x7f-\x9f\u2028\u2029]", text):
        return "auto-failure diagnostic=unavailable framing=invalid-control"
    lines = text.split("\n")[:-1]
    results = [i for i,line in enumerate(lines) if line.lstrip(" \t").startswith("INSTRUMENTATION_RESULT:")]
    codes = [i for i,line in enumerate(lines) if line.lstrip(" \t").startswith("INSTRUMENTATION_CODE:")]
    # A complete LF transcript can still lack a valid runner result
    # (including an Android shortMsg process crash). Distinguish only the
    # exact known terminal markers and capped envelope counts; no payloads.
    terminal = ("missing" if not codes else "multiple" if len(codes)!=1 else
                "canceled" if lines[codes[0]]=="INSTRUMENTATION_CODE: 0" else
                "ok" if lines[codes[0]]=="INSTRUMENTATION_CODE: -1" else "other")
    crashed=any(lines[i] in ("INSTRUMENTATION_RESULT: shortMsg=Process crashed.",
                            "INSTRUMENTATION_RESULT: shortMsg=Process crashed") for i in results)
    status_error=any(line.startswith(("INSTRUMENTATION_FAILED:","INSTRUMENTATION_ABORTED:",
                                      "INSTRUMENTATION_STATUS: Error=",
                                      "INSTRUMENTATION_STATUS: stack=")) for line in lines)
    unavailable = ("auto-failure diagnostic=unavailable framing=" + ("tab-present" if "\t" in text else "lf")
                   + f" results={min(2,len(results))} terminal={terminal} crash={int(crashed)} statusError={int(status_error)}")
    kinds = (
        "java.lang.AssertionError", "junit.framework.AssertionFailedError",
        "java.lang.IllegalStateException", "java.lang.IllegalArgumentException",
        "java.lang.RuntimeException", "java.lang.NullPointerException",
        "java.lang.SecurityException", "java.lang.UnsupportedOperationException",
        "java.lang.ClassCastException", "java.io.IOException",
        "android.view.WindowManager$BadTokenException",
    )
    # Android L may use a shortMsg/longMsg pair instead of the test runner
    # stream. Report only a corroborated, fixed class in a canceled envelope.
    if (api=="21" and suite in HIWEAR_AUTO_SUITES and terminal=="canceled"
            and not status_error and "\t" not in text and codes==[len(lines)-1]
            and results==[len(lines)-3,len(lines)-2]):
        for kind in (*kinds,"java.lang.OutOfMemoryError","java.lang.StackOverflowError",
                     "android.view.InflateException","android.content.res.Resources$NotFoundException","Native crash"):
            short="INSTRUMENTATION_RESULT: shortMsg="+kind
            long="INSTRUMENTATION_RESULT: longMsg="+kind
            pair=[lines[i] for i in results]
            if short in pair and any(value==long or value.startswith(long+": ") for value in pair):
                return unavailable+" platformPair="+kind.replace(" ","-")
    if len(results) != 1 or len(codes) != 1 or not results[0] < codes[0]:
        return unavailable
    start, end = results[0], codes[0]
    if lines[end] != "INSTRUMENTATION_CODE: 0" or any(line for line in lines[end+1:]):
        return unavailable
    header = re.fullmatch(r"INSTRUMENTATION_RESULT: stream=FAIL: (" + "|".join(map(re.escape,kinds))
                          + r")(?:: [^\t]*)?", lines[start])
    if not header or any("\t" in line for line in lines[:start]):
        return unavailable
    # The primary stack must be contiguous within the unique failure
    # envelope. Nothing before the header or inside a cause/suppressed
    # message is a source frame. Verify the full primary stack shape,
    # collecting only explicit class/file pairs from this test's helpers.
    class_name = r"[a-zA-Z_$][a-zA-Z0-9_.$-]{0,255}"
    method_name = r"(?:[a-zA-Z_$][a-zA-Z0-9_$-]{0,127}|<init>|<clinit>)"
    # Desugared frames may say D8$$SyntheticClass:0, and Kotlin/obfuscated
    # framework frames may use another basename. They are frame separators
    # only, never reported: the fixed .java and positive line gate below
    # applies to every location that can be printed.
    java_frame = re.compile(r"[ \t]+at (" + class_name + r")\.(" + method_name + r")"
                            r"\((?:[a-zA-Z_$][a-zA-Z0-9_.$-]{0,127}(?::[0-9]{1,5})?"
                            r"|Native Method|Unknown Source)\)")
    permitted_frames = ("HiwearLegacyAutomaticContract", "OfflineFeedDeviceEvidence",
                        "HiwearAccountVisualEvidence", "KitkatWatchUiDeviceTest",
                        "LegacyResourcesAcceptance")
    primary = []
    tail_started = False
    used_tab = False
    for line in lines[start+1:end]:
        if not line:
            tail_started = True
            continue
        frame = java_frame.fullmatch(line)
        if frame:
            used_tab |= "\t" in line
            if not tail_started:
                primary.append((line,frame))
            continue
        # Log.getStackTraceString may append a suppressed exception or a
        # cause. Do not attribute any such frame to the primary exception.
        # Do not accept arbitrary text containing tabs as stack syntax.
        if re.fullmatch(r"[ \t]*(?:Caused by: |Suppressed: )" + class_name + r"(?:: [^\t]*)?",line) or \
                re.fullmatch(r"[ \t]+\.\.\. [1-9][0-9]{0,4} more",line):
            tail_started = True
            used_tab |= "\t" in line
            continue
        return unavailable
    if not primary:
        return unavailable
    frames = []
    for line,frame in primary:
        for name in permitted_frames:
            if re.fullmatch(r"com\.RobinNotBad\.BiliClient\.ui\." + re.escape(name) +
                            r"(?:\$[a-zA-Z0-9_$]{1,127})?", frame[1]):
                location = re.fullmatch(r".*\(" + name + r"\.java:([1-9][0-9]{0,4})\)",line)
                if location:
                    frames.append(name + ":" + location[1])
                    break
        if len(frames) == 4:
            break
    return ("auto-failure diagnostic=runner-fail framing=" + ("tabbed-stack" if used_tab else "lf")
            + " exception=" + header[1] + " primary_frames=" + (",".join(frames) or "unavailable")
            + hiwear_auto_geometry_diagnostic(lines[start],primary,suite,api,lines[:start]))


def hiwear_auto_receipts(text, api, suite, scale):
    """Only the two exact real pointer cases and final OFF receipt are accepted."""
    check(api in ("19", "21", "28") and scale == "180" and suite in
          HIWEAR_AUTO_SUITES, "unknown automatic announcement case")
    shape = suite.rsplit("-", 1)[1]
    compact = [line for line in hiwear_auto_text(text).split("\n") if line.strip()]
    terminal = f"INSTRUMENTATION_RESULT: stream=PASS hiwear auto {shape} SDK {api}"
    check(compact[-2:] == [terminal, "INSTRUMENTATION_CODE: -1"] and compact.count(terminal) == 1,
          "automatic announcement lacks exact successful terminal")
    pairs = []
    for i, line in enumerate(compact):
        if "HIWEAR_" not in line:
            continue
        check(line.startswith(("HIWEAR_AUTO ", "HIWEAR_AUTO_OFF "))
              and i>0 and i<len(compact)-2 and compact[i-1]=="INSTRUMENTATION_STATUS: stream="
              and compact[i+1]=="INSTRUMENTATION_STATUS_CODE: 0", "unpaired automatic announcement evidence")
        pairs.append(line)
    check(compact.count("INSTRUMENTATION_STATUS_CODE: 0") == 3 and len(pairs) == 3
          and pairs[2] == f"HIWEAR_AUTO_OFF {shape}-180 requests=4 read=1 badge=1 popup=0 active=0",
          "missing/repeated automatic announcement actions or OFF receipt")
    n = r"([0-9]{1,5})"
    digest = r"([0-9a-f]{64})"
    rectangle = r"([0-9]{1,5},[0-9]{1,5},[0-9]{1,5},[0-9]{1,5})"
    records = []
    profiles = []
    total_ack=0
    for line,case,requests in zip(pairs,("menu","recommend"),(2,4)):
        m = re.fullmatch(f"HIWEAR_AUTO {shape}-180 {case} w="+n+" h="+n+" physicalDpi="+n+" dpi="+n
                         +f" native=0 logical={int(shape=='round')} window="+n+" x="+n+" y="+n
                         +" strokes="+n+" title="+digest+" first="+digest+" touch="+digest+" after="+digest
                         +" titleInk="+rectangle+" touchInk="+rectangle+f" requests={requests}"
                         +r" warningAck=([01]) warningProbes=(0|[1-9][0-9]?)",line)
        check(m is not None,"wrong, reordered or incomplete automatic announcement evidence")
        ack,probes=map(int,m.groups()[14:16])
        check(hiwear_auto_warning_evidence(api,ack,probes) and (total_ack==0 or probes==0),
              "invalid API28 warning recovery receipt or probes after acknowledgement")
        total_ack+=ack
        w,h,physical,dpi,owner,x,y,strokes = map(int,m.groups()[:8])
        check(100<=w<=2000 and 100<=h<=2000 and (api!="19" or (w,h,physical)==(240,240,160))
              and 80<=physical<=640 and abs(dpi-int(physical*1.8))<=1 and owner>=0
              and 0<=x<w and 0<=y<h and 0<=strokes<=6, "invalid automatic announcement physical evidence")
        def inside(r):
            l,t,rgt,b=r
            if not (0<=l<rgt<=w and 0<=t<b<=h):return False
            if shape=="square":return True
            radius=min(w,h)/2-2
            return max(abs(l-w/2),abs(rgt-w/2))**2+max(abs(t-h/2),abs(b-h/2))**2<=radius**2
        title_ink,touch_ink=(tuple(map(int,v.split(","))) for v in m.groups()[12:14])
        check(inside(title_ink) and inside(touch_ink)
              and touch_ink[0]<=x<touch_ink[2] and touch_ink[1]<=y<touch_ink[3],
              "automatic announcement label/touch outside measured safe area")
        hashes=m.groups()[8:12]
        check(hashes[2]!=hashes[3], "automatic announcement modal never changed")
        records.append((case,w,h,hashes,title_ink,touch_ink))
        profiles.append((w,h,physical,dpi))
    check(profiles[0] == profiles[1], "inconsistent physical device geometry or density")
    check(total_ack<=1,"API28 debug warning recovery must be one-shot per process")
    return records


def verify_hiwear_auto_images(text,api,suite,scale,folder):
    verify_result(text,api,suite,scale)
    shape=suite.rsplit("-",1)[1]
    # Bind only files named by validated raw receipts; no generated substitute.
    for case,w,h,hashes,title_ink,touch_ink in hiwear_auto_receipts(text,api,suite,scale):
        for stage,expected,ink in zip(("title","touch-first","touch","after"),hashes,(title_ink,touch_ink,touch_ink,(0,0,w,h))):
            data=(folder/f"hiwear-auto-{shape}-180-{case}-{stage}.png").read_bytes()
            check(hashlib.sha256(data).hexdigest()==expected,"automatic announcement PNG digest mismatch")
            decoded_account_ink(data,w,h,ink)


IMAGE_BUDGET_SUITE = re.compile(r"image-budget-(set|cold)-(square|round)")


def image_budget_receipt(lines, result, api, suite, scale):
    case = IMAGE_BUDGET_SUITE.fullmatch(suite)
    check(case is not None, "unexpected image-budget suite")
    phase, shape = case.groups()
    check(scale == ("100" if shape == "square" else "180"), "wrong image-budget scale")
    clean = [line for line in lines if line.strip()]
    terminal = clean.index(result)
    witnesses = [i for i, line in enumerate(clean) if "IMAGE_BUDGET" in line]
    check(len(witnesses) == 1, "missing/repeated image-budget witness")
    i = witnesses[0]
    check(0 < i < terminal - 1 and clean[i - 1] == "INSTRUMENTATION_STATUS: stream="
          and clean[i + 1] == "INSTRUMENTATION_STATUS_CODE: 0",
          "unpaired image-budget witness")
    prefix = (rf"IMAGE_BUDGET {phase} api={api} shape={shape} scale={scale} "
              rf"dpi={160 if scale == '100' else 288} pid=([1-9][0-9]{{0,9}}) px=([1-9][0-9]{{0,3}})x([1-9][0-9]{{0,3}})")
    digest = r"([0-9a-f]{64})"
    if phase == "set":
        tail = (r" entry=true default=64 stored=1 canceled=true oldFactory=64 back=true before="
                + digest + r" selected=" + digest)
    else:
        tail = r" entry=true stored=1 factory=16 back=true migration=2 restored=true reopened=" + digest
    match = re.fullmatch(prefix + tail, clean[i])
    check(match is not None, "invalid image-budget witness")
    pid, width, height = map(int, match.groups()[:3])
    check(pid < 2**31 and 0 < width <= 4096 and 0 < height <= 4096
          and (api != "19" or (width, height) == (240, 240)), "wrong image-budget process/display")
    return pid, (width, height), match.groups()[3:]


def verify_image_budget_pair(directory, api, shape, scale):
    check(shape in ("square", "round") and scale == ("100" if shape == "square" else "180"),
          "unknown image-budget test configuration")
    receipts = {}
    for phase in ("set", "cold"):
        suite = f"image-budget-{phase}-{shape}"
        raw = (directory / f"{suite}-{scale}.txt").read_bytes()
        verify_result(raw, api, suite, scale)
        text = hiwear_auto_text(raw)
        terminal = f"INSTRUMENTATION_RESULT: stream=PASS image budget {phase} {shape} SDK {api}"
        pid, dims, hashes = image_budget_receipt(text.split("\n"), terminal, api, suite, scale)
        receipts[phase] = pid, dims
        stages = ("before", "selected") if phase == "set" else ("reopened",)
        check(len(hashes) == len(stages), "missing image-budget frame identity")
        for stage, expected in zip(stages, hashes):
            path = directory / f"image-budget-{shape}-{scale}-{stage}.png"
            check(not path.is_symlink(), "unexpected image-budget screenshot link")
            raw_png = path.read_bytes()
            check(screenshot(base64.b64encode(raw_png)) == raw_png
                  and struct.unpack(">II", raw_png[16:24]) == dims
                  and hashlib.sha256(raw_png).hexdigest() == expected, "image-budget frame differs from actual witness")
    check(receipts["set"][0] != receipts["cold"][0]
          and receipts["set"][1] == receipts["cold"][1],
          "image-budget phases did not prove different processes on the same display")


def verify_result(text, api, suite, scale):
    check(api in ("19", "21", "28"), "unexpected device")
    check((suite, scale) in (("legacy-resources", "100"), ("codename", "100"), ("codename", "180"), ("menu-glyphs", "180"), ("notifications", "100"), ("player-more-sort", "100"), ("player-more-sort", "180"), ("comment-paging", "100"), ("hiwear-manual", "100"), ("hiwear-manual", "180"), ("hiwear-account", "100"), ("hiwear-account", "180"), ("rotary-sensitivity", "180")) or
          (re.fullmatch(r"watch-later-(options|removal)-(square|round)", suite) is not None
           and scale in ("100","150","180")) or
          (suite in HIWEAR_AUTO_SUITES and scale=="180") or
          (IMAGE_BUDGET_SUITE.fullmatch(suite) is not None
           and scale == ("100" if suite.endswith("-square") else "180")),
          "unexpected suite or scale")
    if suite in HIWEAR_AUTO_SUITES:
        try:
            text = hiwear_auto_text(text)
        except ValueError:
            # Keep the strict rejection and raw file. The optional bounded
            # diagnostic explains a red result, never repairs it into a pass.
            raise ValueError("invalid automatic announcement transcript framing; "
                             + hiwear_auto_failure_diagnostic(text,suite,api)) from None
        lines = text.split("\n")
    elif IMAGE_BUDGET_SUITE.fullmatch(suite):
        text = hiwear_auto_text(text)
        lines = text.split("\n")
    else:
        lines = text.splitlines()
    expected = "PASS " + suite.replace("-", " ") + " SDK " + api
    # Framework instrumentation custom runner uses Activity.RESULT_OK == -1.
    results = [line for line in lines if line.startswith("INSTRUMENTATION_RESULT:")]
    ends = [i for i, line in enumerate(lines) if line.startswith("INSTRUMENTATION_CODE:")]
    if results != ["INSTRUMENTATION_RESULT: stream=" + expected]:
        diagnostic = (hiwear_auto_failure_diagnostic(text,suite,api) if suite in HIWEAR_AUTO_SUITES
                      else terminal_diagnostic(lines, suite, scale, api))
        raise ValueError(f"missing or ambiguous runner result api={api} suite={suite} scale={scale} "
                         + diagnostic)
    check(len(ends) == 1 and lines[ends[0]] == "INSTRUMENTATION_CODE: -1" and
          not any(line.strip() for line in lines[ends[0] + 1:]), "missing/conflicting terminal code")
    check(lines.index(results[0]) < ends[0], "out-of-order terminal")
    bad = ("INSTRUMENTATION_FAILED", "INSTRUMENTATION_ABORTED", "FAILURES!!!", "FAIL:",
           "Process crashed", "INSTRUMENTATION_STATUS: stack=", "INSTRUMENTATION_STATUS: Error=")
    check(not any(fragment in text for fragment in bad), "instrumentation reported a failure")
    result_index = lines.index(results[0])
    sort_codes = sort_diagnostic_progress(lines, result_index, suite)
    watch_codes, _ = watch_later_progress(lines, result_index, suite, api, scale)
    qookie_progress(lines, result_index, suite, api, sort_codes | watch_codes)
    if suite == "player-more-sort":
        expected_sort = [f"PLAYER_MORE_SORT player-more-{target}-{scale} actualEntry=true untouched=true cancelled=true drag=true recreated=true reopened=true isolated=true"
                         for target in ("audio", "music")]
        actual = []
        compact = [line.strip() for line in lines if line.strip()]
        result_index = compact.index(results[0])
        for index,line in enumerate(compact):
            if line.startswith("PLAYER_MORE_SORT "):
                check(0 < index < result_index-1 and compact[index-1] == "INSTRUMENTATION_STATUS: stream="
                      and compact[index+1] == "INSTRUMENTATION_STATUS_CODE: 0", "unpaired real sorting receipt")
                actual.append(line)
        check(actual == expected_sort, "missing, reordered or repeated real sorting receipts")
    elif any("PLAYER_MORE_SORT " in line for line in lines):
        raise ValueError("unexpected sorting receipt in another suite")
    if suite == "notifications":
        from importlib.util import spec_from_file_location, module_from_spec
        spec = spec_from_file_location("notification_evidence", Path(__file__).with_name("notification-evidence.py"))
        module = module_from_spec(spec)
        spec.loader.exec_module(module)
        stages = re.findall(r"NOTIFY_STAGE ([a-z-]+)", text)
        check(stages == list(module.STAGES), "missing or repeated notification stages")
    if suite == "comment-paging":
        marker = "INSTRUMENTATION_STATUS: stream=COMMENT_PAGING_STAGE "
        stages = []
        for i, line in enumerate(lines):
            if line.startswith(marker):
                after = next((j for j in range(i + 1, len(lines)) if lines[j].strip()), len(lines))
                check(after < lines.index(results[0]) and lines[after] == "INSTRUMENTATION_STATUS_CODE: 0",
                      "unpaired comment paging stage")
                stages.append(line[len(marker):])
        check(stages == ["defaults", "wbi-default", "legacy-short", "legacy-next", "invalid-no-request", "denial-no-fallback",
                  "comment-end-viewport", "dynamic-end-viewport"],
              "missing, repeated or out-of-order comment pagination stages")
    if suite=="hiwear-account":
        grouped=account_raw(text,"legacy",scale,expected_native="0")  # pinned Nexus One / wearos_square legacy lanes
        dims={(f[3],f[4]) for _,frames in grouped.values() for f in frames}
        check(len(dims)==1 and (api!="19" or dims=={(240,240)}),"wrong account screenshot dimensions")
    elif any("ACCOUNT_UI " in line or "ACCOUNT_UI_FRAME " in line for line in lines):
        raise ValueError("unexpected account receipt in another suite")
    if suite == "hiwear-manual":
        hiwear_transcript(text, api, scale)
    elif suite in HIWEAR_AUTO_SUITES:
        hiwear_auto_receipts(text,api,suite,scale)
    elif any("HIWEAR_" in line for line in lines):
        raise ValueError("unexpected HiWear receipt in another suite")
    if IMAGE_BUDGET_SUITE.fullmatch(suite):
        image_budget_receipt(lines, results[0], api, suite, scale)
    elif any("IMAGE_BUDGET " in line for line in lines):
        raise ValueError("unexpected image-budget witness in another suite")
    if suite == "rotary-sensitivity":
        verify_rotary_receipts(lines, lines.index(results[0]), api)
    if suite == "codename":
        observed = [line for line in lines if line.startswith("CODENAME ") and " captured " in line]
        check(observed == [f"CODENAME codename-{scale} captured {page}"
                          for page in ("about", "page", "page-bottom", "clannad-about",
                                       "clannad-family", "clannad-bottom")], "missing or stale rendered screens")


class CorruptChunk(ValueError):
    """PNG envelope present but an internal length or CRC is invalid."""


def screenshot(encoded):
    data = base64.b64decode(encoded, validate=True)
    check(data.startswith(b"\x89PNG\r\n\x1a\n\0\0\0\rIHDR") and
              len(data) >= 45 and min(int.from_bytes(data[i:i + 4], "big") for i in (16, 20)) > 0
              and data.endswith(b"\0\0\0\0IEND\xaeB`\x82"), "missing or incomplete PNG screenshot")
    # Validate the complete transport, not only the signature and trailer. This
    # does not alter the original pixels or replace the device-side glyph checks.
    offset = 8
    saw_idat = saw_end = False
    while offset < len(data):
        check(offset + 12 <= len(data), "truncated PNG chunk")
        size = int.from_bytes(data[offset:offset + 4], "big")
        tag = data[offset + 4:offset + 8]
        end = offset + 8 + size
        if (end + 4 > len(data) or
                zlib.crc32(data[offset + 4:end]) != int.from_bytes(data[end:end + 4], "big")):
            raise CorruptChunk("truncated/corrupt PNG chunk")
        if offset == 8:
            check(tag == b"IHDR" and size == 13, "invalid PNG header")
        elif tag == b"IHDR":
            raise ValueError("repeated PNG header")
        elif tag == b"IDAT":
            saw_idat |= size > 0
        elif tag == b"IEND":
            check(size == 0 and end + 4 == len(data), "invalid PNG end")
            saw_end = True
        offset = end + 4
    check(saw_idat and saw_end, "missing PNG image data/end")
    return data


def verify_rotary_screenshots(raw, api, folder):
    """Bind all nine actual PNGs to their exact successful device receipts."""
    verify_result(raw, api, "rotary-sensitivity", "180")
    if api == "28":
        owners = re.findall(r" imeDoneComponent=([^\s]+) imeDoneWindowPackage=([^\s]+)(?: |$)", raw, re.MULTILINE)
        check(len(owners) == 3 and len(set(owners)) == 1, "missing stable androidTest fixture IME owner receipts")
        verify_route(json.loads((folder / "wear-ime-route.json").read_text()), *owners[0])
    reopened = re.search(r"^ROTARY_REOPEN_WITNESS [^\n]*", raw, re.MULTILINE)[0]
    for tier in ("detail", "comment", "general"):
        field = re.search(r"^ROTARY_LEGACY " + tier + r" [^\n]*", raw, re.MULTILINE)[0]
        pairs = [("", "editor", field), ("-label", "label", field), ("-reopened", tier, reopened)]
        if api == "28":
            pairs.append(("-ime-done", "imeDone", field))
            if tier == "detail":
                pairs.extend((("-ime-cancel", "imeCancel", field), ("-cancel-editor", "cancelEditor", field)))
        for suffix, part, line in pairs:
            receipt = re.search(r" " + part + r"Frame=(\d+)x(\d+) " + part + r"Sha=([0-9a-f]{64})(?: |$)", line)
            check(receipt is not None, "missing paired rotary PNG identity")
            data = (folder / ("rotary-legacy-" + tier + suffix + ".png")).read_bytes()
            screenshot(base64.b64encode(data))  # same strict transport CRC checks
            check(struct.unpack(">II", data[16:24]) == (int(receipt[1]), int(receipt[2]))
                  and hashlib.sha256(data).hexdigest() == receipt[3],
                  "actual rotary PNG differs from checked compositor receipt")


def verify_menu_images(directory):
    raw = (directory / "menu-glyphs-180.txt").read_bytes()
    text = raw.decode("utf-8").replace("\r\n", "\n")
    check(text.endswith("\n") and not re.search(r"[\x00-\x09\x0b-\x1f\x7f-\x9f\u2028\u2029]", text),
          "invalid menu line framing")
    lines = [line for line in text.split("\n") if line]
    expected = {f"menu-media-{shape}{variant}-180.png" for shape in ("square", "round")
                for variant in ("", "-2col-short_video", "-2col-follow_videos", "-2col-movie")}
    terminal = "INSTRUMENTATION_RESULT: stream=PASS menu glyphs SDK 21"
    check(lines.count(terminal) == 1, "missing menu terminal")
    for i, line in enumerate(lines):
        if "MENU_PNG" not in line:
            continue
        hit = re.fullmatch(r"INSTRUMENTATION_STATUS: stream=MENU_PNG ([a-z0-9_-]+[.]png) ([0-9a-f]{64})", line)
        check(hit and hit[1] in expected and i+1 < lines.index(terminal)
              and lines[i+1] == "INSTRUMENTATION_STATUS_CODE: 0", "unexpected menu PNG receipt")
        expected.remove(hit[1])
        check(hashlib.sha256((directory / hit[1]).read_bytes()).hexdigest() == hit[2], "menu PNG digest mismatch")
    check(not expected, "missing menu PNG receipts")


def main(argv):
    if len(argv) == 2 and argv[0] == "menu-images":
        verify_menu_images(Path(argv[1]))
        return
    if len(argv) == 2 and argv[0] == "screenshot":
        Path(argv[1]).write_bytes(screenshot(sys.stdin.buffer.read()))
        return
    if len(argv) in (8,9) and argv[0] == "hiwear-account-frames":
        route=argv[8] if len(argv)==9 else "none"
        check(route in ("none","hosted-wear-30"),"unknown account input route")
        verify_account_files(Path(argv[1]), Path(argv[2]), Path(argv[3]), argv[4], argv[5], argv[6], argv[7],route=="hosted-wear-30")
        return
    if len(argv) == 5 and argv[0] == "hiwear-frames":
        verify_hiwear_files(Path(argv[1]), Path(argv[2]), argv[3], argv[4])
        return
    if len(argv) == 6 and argv[0] == "hiwear-auto-images":
        verify_hiwear_auto_images(Path(argv[1]).read_bytes(), *argv[2:5], Path(argv[5]))
        return
    if len(argv) == 6 and argv[0] == "watch-images":
        verify_watch_images(Path(argv[1]).read_text(), *argv[2:5], Path(argv[5]))
        return
    if len(argv) == 4 and argv[0] == "rotary-screenshots":
        verify_rotary_screenshots(Path(argv[1]).read_text(), argv[2], Path(argv[3]))
        return
    if len(argv) == 5 and argv[0] == "image-budget-pair":
        verify_image_budget_pair(Path(argv[4]), argv[1], argv[2], argv[3])
        return
    if len(argv) == 5 and argv[0] == "result":
        strict = argv[3] in HIWEAR_AUTO_SUITES or IMAGE_BUDGET_SUITE.fullmatch(argv[3]) is not None
        verify_result(Path(argv[1]).read_bytes() if strict else Path(argv[1]).read_text(), *argv[2:])
        return
    if argv == ["producer"]:
        binding = producer_binding(os.environ)
        print("Legacy pair producer:", binding["run"], binding["producer_attempt"], binding["device_attempt"], binding["artifact_id"])
        return
    check(argv == ["preflight"] or (len(argv) == 2 and argv[0] == "build") or (len(argv) == 3 and argv[0] == "verify"),
          "expected preflight, build FOLDER, verify FOLDER HANDOFF, producer, or result FILE API SUITE SCALE")
    clean_graph(Path.cwd())
    def git(*args):
        return subprocess.check_output(["git", "--no-replace-objects", *args], text=True)
    event = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text())
    sha, raw = git("rev-parse", "HEAD").strip(), git("cat-file", "-p", "HEAD")
    clean_graph(Path.cwd())
    if argv == ["preflight"]:
        data = merge_identity(os.environ, event, sha, raw)
        print("Legacy candidate identity verified:", data["merge"], data.get("lineage", {}).get("identity", "EXACT_EVENT"))
        return
    folder = Path(argv[1])
    if argv[0] == "build":
        data = subject(folder, os.environ, event, sha, raw)
        with (folder/"subject.json").open("xb") as out:
            out.write(canonical_subject(data))
        with Path(os.environ["GITHUB_OUTPUT"]).open("a", encoding="utf-8") as out:
            for name, value in producer_outputs(data).items():
                out.write(f"{name}={value}\n")
    else:
        data, handoff = verify_pair(folder, os.environ, event, sha, raw)
        with Path(argv[2]).open("x", encoding="utf-8") as out:
            json.dump(handoff, out, sort_keys=True)
        print("Legacy pair accepted:", handoff["artifact_id"], handoff["producer_attempt"], handoff["device_attempt"])
    print("Legacy resource acceptance:", data["merge"], data["tree"], data["run"], data["attempt"])


if __name__ == "__main__":
    main(sys.argv[1:])
