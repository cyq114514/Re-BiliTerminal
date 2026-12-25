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


def subject(folder, env, event, sha, raw):
    check(env["GITHUB_EVENT_NAME"] == "pull_request", "not a pull_request")
    check(event["pull_request"]["base"]["ref"] == "main", "not main")
    check(env["GITHUB_REF"] == f"refs/pull/{event['number']}/merge", "not a PR merge ref")
    headers = raw.split("\n\n", 1)[0].splitlines()
    trees = [x[5:] for x in headers if x.startswith("tree ")]
    parents = [x[7:] for x in headers if x.startswith("parent ")]
    ordered = [event["pull_request"][key]["sha"] for key in ("base", "head")]
    check(env["GITHUB_SHA"] == sha and len(trees) == 1 and parents == ordered, "checkout/parents mismatch")
    check(all(re.fullmatch("[0-9a-f]{40}", x) for x in [sha, *parents, *trees]), "invalid object id")
    return {"repo": env["GITHUB_REPOSITORY"], "run": env["GITHUB_RUN_ID"],
            "attempt": env["GITHUB_RUN_ATTEMPT"], "pr": event["number"],
            "merge": sha, "tree": trees[0], "base": parents[0], "head": parents[1],
            "apks": {n: apk_hash(folder / n) for n in ("app-debug.apk", "app-debug-androidTest.apk")}}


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


def watch_later_progress(lines, result_index, suite, api, scale, require_terminal=True):
    """Strict Watch Later-only stream/code envelopes, exact ordered actual proofs."""
    mode = re.fullmatch(r"watch-later-(options|removal)-(square|round)", suite)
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
        return codes, frames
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
        check(sum(x is not None for x in (stage,frame,crown))==1,"malformed Watch Later receipt")
        if stage:
            found.append("stage:"+stage[1])
        elif frame:
            name=frame[1]
            check(name not in frames,"duplicate Watch Later frame")
            diagnostic=frame[5]=="diagnostic"
            check(diagnostic == (name in ("opened","crown")),"diagnostic cannot satisfy actual glyph proof")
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
        expected=["frame:opened","crown"]
        if overflow:expected.append("frame:crown")
        for i in range(4):expected+=pair(f"option{i}")+[f"stage:option{i}"]
        expected+=pair("cancel")+["stage:cancel"]
        if scale=="100":expected.append("stage:ordinary")
    else:
        expected=["stage:filter"] if scale=="100" else []
        expected+=['stage:ordinary']+pair("confirm")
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


def verify_result(text, api, suite, scale):
    check(api in ("19", "21", "28"), "unexpected device")
    check((suite, scale) in (("legacy-resources", "100"), ("codename", "100"), ("codename", "180"), ("menu-glyphs", "180"), ("notifications", "100"), ("player-more-sort", "100"), ("player-more-sort", "180"), ("comment-paging", "100")) or
          (re.fullmatch(r"watch-later-(options|removal)-(square|round)", suite) is not None
           and scale in ("100","150","180")),
          "unexpected suite or scale")
    lines = text.splitlines()
    expected = "PASS " + suite.replace("-", " ") + " SDK " + api
    # Framework instrumentation custom runner uses Activity.RESULT_OK == -1.
    results = [line for line in lines if line.startswith("INSTRUMENTATION_RESULT:")]
    ends = [i for i, line in enumerate(lines) if line.startswith("INSTRUMENTATION_CODE:")]
    check(results == ["INSTRUMENTATION_RESULT: stream=" + expected], "missing or ambiguous runner result")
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
        check(stages == ["defaults", "wbi-default", "legacy-short", "legacy-next", "invalid-no-request", "denial-no-fallback"],
              "missing, repeated or out-of-order comment pagination stages")
    if suite == "codename":
        observed = [line for line in lines if line.startswith("CODENAME ") and " captured " in line]
        check(observed == [f"CODENAME codename-{scale} captured {page}"
                          for page in ("about", "page", "page-bottom")], "missing or stale rendered screens")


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
        check(end + 4 <= len(data) and
              zlib.crc32(data[offset + 4:end]) == int.from_bytes(data[end:end + 4], "big"),
              "truncated/corrupt PNG chunk")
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


def main(argv):
    if len(argv) == 2 and argv[0] == "screenshot":
        Path(argv[1]).write_bytes(screenshot(sys.stdin.buffer.read()))
        return
    if len(argv) == 6 and argv[0] == "watch-images":
        verify_watch_images(Path(argv[1]).read_text(), *argv[2:5], Path(argv[5]))
        return
    if len(argv) == 5 and argv[0] == "result":
        verify_result(Path(argv[1]).read_text(), *argv[2:])
        return
    check(len(argv) == 2 and argv[0] in ("build", "verify"), "expected build|verify FOLDER, or result FILE API SUITE SCALE")
    folder = Path(argv[1])
    def git(*args):
        return subprocess.check_output(["git", *args], text=True)
    data = subject(folder, os.environ, json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text()),
                   git("rev-parse", "HEAD").strip(), git("cat-file", "-p", "HEAD"))
    location = folder / "subject.json"
    if argv[0] == "build":
        with location.open("x") as out:
            json.dump(data, out, sort_keys=True)
    else:
        check(json.loads(location.read_text()) == data, "APK pair/subject/run/attempt mismatch")
    print("Legacy resource acceptance:", data["merge"], data["tree"], data["run"], data["attempt"])


if __name__ == "__main__":
    main(sys.argv[1:])
