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
    if text.lstrip().startswith("INSTRUMENTATION_STATUS:"):
        api_match=re.search(r"INSTRUMENTATION_RESULT: stream=PASS hiwear manual SDK (19|21|28)\n",text)
        check(api_match is not None,"missing legacy API receipt")
        frames=hiwear_transcript(text,api_match[1],scale)[shape]
    else:
        frames=hiwear_shape(text.splitlines(),shape,scale)
    for stage,first,second,width,height in frames:
        for suffix,digest in (("-first",first),("",second)):
            data=(folder/f"hiwear-{shape}-{scale}-{stage}{suffix}.png").read_bytes()
            check(hashlib.sha256(data).hexdigest()==digest,"HiWear screenshot digest mismatch")
            check(screenshot(base64.b64encode(data))==data,"invalid original PNG")
            check(struct.unpack(">II",data[16:24])==(width,height),"HiWear screenshot dimensions mismatch")


def verify_result(text, api, suite, scale):
    check(api in ("19", "21", "28"), "unexpected device")
    check((suite, scale) in (("legacy-resources", "100"), ("codename", "100"), ("codename", "180"), ("menu-glyphs", "180"), ("notifications", "100"), ("player-more-sort", "100"), ("player-more-sort", "180"), ("comment-paging", "100"), ("hiwear-manual", "100"), ("hiwear-manual", "180")),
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
    qookie_progress(lines, result_index, suite, api, sort_codes)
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
    if suite == "hiwear-manual":
        hiwear_transcript(text, api, scale)
    elif any("HIWEAR_" in line for line in lines):
        raise ValueError("unexpected HiWear receipt in another suite")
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
    if len(argv) == 5 and argv[0] == "hiwear-frames":
        verify_hiwear_files(Path(argv[1]), Path(argv[2]), argv[3], argv[4])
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
