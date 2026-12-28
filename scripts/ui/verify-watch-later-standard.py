#!/usr/bin/env python3
"""Bind only Watch Later's six real standard-device cases to their original PNGs.

The ordinary AndroidJUnitRunner and XML gates remain independent. A method's
status1/status0 envelope owns its actual status2 records; no synthetic terminal
is generated to make a standard case look like a legacy runner.
"""
import importlib.util
import json
import re
import subprocess
import sys
from pathlib import Path

SCRIPT = Path(__file__).resolve()
# evidence.py imports its shared wear_ime helper as a sibling module; add that
# directory before loading it from the scripts/ui parent.
sys.path.insert(0, str(SCRIPT.parents[1] / "legacy-resources"))
SPEC = importlib.util.spec_from_file_location("watch_later_legacy_evidence",
                                               SCRIPT.parents[1] / "legacy-resources" / "evidence.py")
EVIDENCE = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(EVIDENCE)
check = EVIDENCE.check
CLASS = "com.RobinNotBad.BiliClient.ui.UiSmokeTest"
METHODS = {
    "watchLaterMenuOptionsAreReachable": ("options", ("180", "150", "100")),
    "watchLaterMenuRetiresOnlyRemovedItem": ("removal", ("100", "150", "180")),
}
LANES = {"standard-phone": ("29", "square"), "small-phone": ("26", "square"),
         "square-watch": ("30", "square"), "round-watch": ("30", "round")}
STREAM = "INSTRUMENTATION_STATUS: stream="
STATUS = "INSTRUMENTATION_STATUS_CODE:"
RESULT = "INSTRUMENTATION_RESULT: stream="
TERMINAL = "INSTRUMENTATION_CODE: -1"
METHOD_FIELDS = {"class", "current", "id", "numtests", "stream", "test"}
PKG = "com.RobinNotBad.BiliClient.re.test"
OPTIONS = ("option0", "option1", "option2", "option3", "cancel")
REMOVAL = ("confirm", "cancelled", "failed", "success", "malformed", "reread",
           "http-failed", "missing-failed", "null-failed", "deferred", "repeated")
FRAME = re.compile(r"WATCH_LATER_FRAME watch-later-(square|round)-(100|150|180)-(options|removal)"
                   r"-([a-z0-9-]+) ([1-9][0-9]{0,3})x([1-9][0-9]{0,3}) ([0-9a-f]{64})"
                   r" (diagnostic|score=([0-9]+(?:\.[0-9]+)?) contrast=([0-9]+(?:\.[0-9]+)?))")
MARKER = re.compile(r"WATCH_LATER_(?:FRAME|STAGE|CROWN|LIST) watch-later-(square|round)-(100|150|180)-(options|removal)(?:[- ])")


def device_info(info):
    lane = info.get("device_id")
    check(lane in LANES, "not a standard Watch Later profile")
    api, shape = LANES[lane]
    check(str(info.get("api")) == api and str(info.get("sdk")) == api
          and str(info.get("round")) == ("1" if shape == "round" else "0"),
          "Watch Later host/device identity differs")
    sizes = re.findall(r"(?:Physical|Override) size: ([1-9][0-9]{0,3})x([1-9][0-9]{0,3})",
                       str(info.get("wm_size", "")))
    check(bool(sizes), "missing physical device frame")
    return api, shape, tuple(map(int, sizes[-1]))


def bundles(text):
    """Raw blocks ending in a real status code; leave unrelated runner data alone."""
    block = []
    for line in text.splitlines():
        if line.startswith(STATUS):
            yield block, line
            block = []
        elif line.strip():
            block.append(line)
    yield block, None


def field(block, name):
    prefix = "INSTRUMENTATION_STATUS: " + name + "="
    return [line[len(prefix):] for line in block if line.startswith(prefix)]


def marker(block, code):
    check(code == STATUS+" 2", "Watch Later progress not a real status2")
    if len(block) == 1 and block[0].startswith(STREAM):
        message = block[0][len(STREAM):]
    elif len(block) == 2 and block[0] == STREAM:
        message = block[1]
    else:
        raise ValueError("orphan/multiline/extra Watch Later fields")
    check(message.startswith("WATCH_LATER_"), "unknown Watch Later owner status")
    return message



def terminal_subject(text):
    """Require the actual runner terminal, not an XML or synthetic substitute."""
    lines = [line for line in text.splitlines() if line.strip()]
    result = [i for i, line in enumerate(lines)
              if line.lstrip().startswith("INSTRUMENTATION_RESULT")]
    terminal = [i for i, line in enumerate(lines)
                if line.lstrip().startswith("INSTRUMENTATION_CODE")]
    check(len(result) == len(terminal) == 1 and terminal[0] == len(lines)-1
          and result[0] < terminal[0] and lines[result[0]].startswith(RESULT)
          and lines[-1] == TERMINAL, "missing/ambiguous Watch Later runner terminal")
    summary = [lines[result[0]][len(RESULT):].strip()]
    summary.extend(line.strip() for line in lines[result[0]+1:-1])
    summary = [line for line in summary if line]
    # The genuine InstrumentationResultPrinter stream has optional elapsed
    # time followed by the JUnit success count. Error/stack/aborted text and
    # any other protocol or trailing data are not a successful terminal.
    # JUnit may group elapsed seconds in thousands on long emulator runs.
    if summary and re.fullmatch(r"Time: (?:[0-9]+|[1-9][0-9]{0,2}(?:,[0-9]{3})+)(?:\.[0-9]+)?", summary[0]):
        summary.pop(0)
    count = re.fullmatch(r"OK \(([1-9][0-9]*) tests?\)", summary[0]) if len(summary) == 1 else None
    check(count is not None, "Watch Later runner did not report a unique successful test summary")
    return "\n".join(lines[:result[0]]), count[1]


def own_fields(block, code):
    """Validate only the two required methods' real status1/status0 envelopes."""
    check(code in (STATUS+" 1", STATUS+" 0"), "Watch Later required method failed/skipped/aborted")
    fields = {}
    owner = None
    for line in block:
        if line.startswith("INSTRUMENTATION_STATUS: "):
            name, separator, value = line[len("INSTRUMENTATION_STATUS: "):].partition("=")
            check(separator and name in METHOD_FIELDS and name not in fields,
                  "unknown/duplicate Watch Later method metadata")
            fields[name] = [value]
            owner = name
        else:
            check(owner == "stream" and not line.lstrip().startswith("INSTRUMENTATION_"),
                  "orphan Watch Later method metadata")
            fields[owner].append(line)
    check(set(fields) == METHOD_FIELDS, "missing Watch Later method metadata")
    check(fields["class"] == [CLASS] and fields["id"] == ["AndroidJUnitRunner"]
          and len(fields["test"]) == 1 and fields["test"][0] in METHODS
          and not any("WATCH_LATER_" in line for line in block),
          "ambiguous Watch Later method boundary")
    current, numtests = fields["current"][0], fields["numtests"][0]
    check(re.fullmatch(r"[1-9][0-9]*", current) is not None
          and re.fullmatch(r"[1-9][0-9]*", numtests) is not None
          and 1 <= int(current) <= int(numtests), "invalid Watch Later method index")
    # Actual runner stream is empty or the current class heading on entry,
    # and a single dot on successful completion (including multiline forms).
    stream = " ".join(fields["stream"]).strip()
    check(stream in ("", CLASS+":") if code == STATUS+" 1" else stream == ".",
          "contradictory Watch Later method stream")
    return fields["test"][0], current, numtests

def groups(text, shape):
    active = None
    complete = set()
    collected = {}
    indices=set()
    test_count=None
    raw, terminal_count = terminal_subject(text)
    for block, code in bundles(raw):
        check(code is not None or not block, "orphan runner metadata before terminal")
        tests = field(block, "test")
        # Recognize malformed whitespace on a would-be required test name
        # too, so it cannot evade the strict owner envelope as unrelated data.
        own = [line for line in block
               if (match := re.fullmatch(r"\s*INSTRUMENTATION_STATUS:\s*test\s*=\s*(\w+)\s*", line))
               and match[1] in METHODS]
        if own:
            check(len(own) == 1 and len(tests) == 1, "ambiguous Watch Later method boundary")
            key = own_fields(block, code)
            method, current, numtests = key
            check(numtests == terminal_count, "Watch Later method/runner test count differs")
            if code == STATUS+" 1":
                check(active is None and method not in complete and current not in indices
                      and (test_count is None or test_count==numtests), "duplicate/nested Watch Later method start")
                indices.add(current)
                test_count=numtests
                active = key
                collected[method] = {}
            elif code == STATUS+" 0":
                check(active == key, "Watch Later method completion without exact start")
                complete.add(method)
                active = None
            else:
                raise ValueError("Watch Later required method failed/skipped/aborted")
        elif active is not None:
            message = marker(block, code)
            match = MARKER.match(message)
            mode, scales = METHODS[active[0]]
            check(match is not None and match[1] == shape and match[3] == mode,
                  "Watch Later marker attributed to wrong method/device")
            per_scale = collected[active[0]]
            scale = match[2]
            if scale not in per_scale:
                check(len(per_scale) < len(scales) and scale == scales[len(per_scale)],
                      "missing/reordered Watch Later UI scale")
                per_scale[scale] = []
            check(scale == next(reversed(per_scale)), "interleaved Watch Later UI scale")
            per_scale[scale].extend(block + [code])
        else:
            check(not any("WATCH_LATER_" in line for line in block),
                  "unowned Watch Later marker outside required method")
    check(active is None and complete == set(METHODS), "required Watch Later methods not completed")
    for name, (_, scales) in METHODS.items():
        check(tuple(collected[name]) == scales, "missing Watch Later UI scale")
    return collected


def verify_standard(info, transcript, directory, fetch=None):
    api, shape, size = device_info(info)
    expected = set()
    reports = []
    for method, scale_groups in groups(transcript, shape).items():
        mode, _ = METHODS[method]
        for scale, lines in scale_groups.items():
            suite = f"watch-later-{mode}-{shape}"
            _, frames = EVIDENCE.watch_later_progress(lines, len(lines), suite, api, scale, require_terminal=False)
            prefix = f"watch-later-{shape}-{scale}-{mode}"
            names = EVIDENCE.verify_watch_frame_files(frames, prefix, directory, size, fetch)
            check(not (expected & names), "duplicate Watch Later artifact name")
            expected.update(names)
            reports.append({"method": method, "scale": scale, "frames": len(names)})
    actual = {p.name for p in directory.glob("watch-later-*.png") if p.is_file()}
    check(actual == expected, "unexpected or missing Watch Later PNG in report")
    return {"status": "PASS", "device": info["device_id"], "shape": shape,
            "width": size[0], "height": size[1], "groups": reports, "png_count": len(expected)}


def retrieve(pkg, name):
    match=re.fullmatch(r"watch-later-(?:round|square)-(?:100|150|180)-(options|removal)-([a-z0-9-]+)\.png",name)
    check(pkg==PKG and match is not None,"not exact debug fixture file")
    proof_names=OPTIONS if match[1]=="options" else REMOVAL
    diagnostics=("opened","crown","last-card","first-card","failure") if match[1]=="options" else ("failure",)
    check(match[2] in diagnostics or match[2] in proof_names or match[2] in [n+"-first" for n in proof_names],
          "not one of the fixed Watch Later fixture PNG names")
    result = subprocess.run(["adb", "exec-out", "run-as", pkg, "cat", "files/watch-later-menu/"+name],
                            stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, timeout=12, check=False)
    check(result.returncode == 0 and result.stdout, "missing original Watch Later private PNG")
    return result.stdout


def partial_diagnostics(info, transcript, directory, fetch=None):
    """Retain real, hash-bound before/failure images on an expected old-product red.
    This never supplies a PASS and only accepts exact per-fixture allowlisted names."""
    _, shape, size = device_info(info)
    written = set()
    seen = set()
    for block, code in bundles(transcript):
        if not any("WATCH_LATER_FRAME " in line for line in block):
            continue
        try:
            match = FRAME.fullmatch(marker(block, code))
            if match is None or match[1] != shape:
                continue
            _, scale, mode, name = match.group(1, 2, 3, 4)
            diagnostics = ("opened", "crown", "last-card", "first-card", "failure") if mode == "options" else ("failure",)
            proof_names = OPTIONS if mode == "options" else REMOVAL
            valid = name in diagnostics or name in proof_names or name in [x+"-first" for x in proof_names]
            check(valid and (match[8] == "diagnostic") == (name in diagnostics),
                  "not a known Watch Later diagnostic/proof frame")
            if name not in diagnostics:
                check(.45 <= float(match[9]) <= 1.000001 and 20 <= float(match[10]) <= 255,
                      "unproven glyph score")
            prefix = f"watch-later-{shape}-{scale}-{mode}"
            key = (prefix, name)
            check(key not in seen, "repeated diagnostic frame")
            seen.add(key)
            names = EVIDENCE.verify_watch_frame_files({name:(int(match[5]), int(match[6]), match[7])},
                                                      prefix, directory, size, fetch)
            written.update(names)
        except (ValueError, OSError, subprocess.SubprocessError):
            continue
    return sorted(written)


def main():
    if len(sys.argv) != 3:
        raise SystemExit("Usage: verify-watch-later-standard.py REPORT DEBUG_PACKAGE")
    report, pkg = Path(sys.argv[1]), sys.argv[2]
    directory = report / "screenshots"
    info,transcript=None,None
    fetch = lambda name: retrieve(pkg, name)
    try:
        info=json.loads((report/"device-info.json").read_text())
        transcript=(report/"instrumentation.txt").read_text(errors="replace")
        receipt = verify_standard(info, transcript, directory, fetch)
        exit_code = 0
    except (ValueError, OSError, subprocess.SubprocessError) as error:
        # In particular when the old code genuinely fails before completion,
        # keep diagnostics while preserving ordinary instrumentation's red result.
        try:
            diagnostics = partial_diagnostics(info, transcript, directory, fetch) if info is not None and transcript is not None else []
        except (ValueError, OSError, subprocess.SubprocessError):
            diagnostics = []
        receipt = {"status": "FAIL", "reason": str(error), "diagnostic_pngs": diagnostics}
        exit_code = 2
    (report / "watch-later-evidence.json").write_text(json.dumps(receipt, indent=2)+"\n")
    print("Watch Later original screenshot evidence:", receipt["status"],
          receipt.get("png_count", len(receipt.get("diagnostic_pngs", []))))
    return exit_code


if __name__ == "__main__":
    raise SystemExit(main())
