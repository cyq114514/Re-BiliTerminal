"""Bind both test APKs to one PR merge tree; require a real framework terminal result."""
import base64
import hashlib
import json
import os
import re
import subprocess
import sys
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


def verify_result(text, api, suite, scale):
    check(api in ("19", "21", "28"), "unexpected device")
    check((suite, scale) in (("legacy-resources", "100"), ("codename", "100"), ("codename", "180"), ("menu-glyphs", "180"), ("notifications", "100")),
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
    check(all(line == "INSTRUMENTATION_STATUS_CODE: 0" for line in lines
              if line.startswith("INSTRUMENTATION_STATUS_CODE:")), "unexpected progress code")
    if suite == "notifications":
        from importlib.util import spec_from_file_location, module_from_spec
        spec = spec_from_file_location("notification_evidence", Path(__file__).with_name("notification-evidence.py"))
        module = module_from_spec(spec)
        spec.loader.exec_module(module)
        stages = re.findall(r"NOTIFY_STAGE ([a-z-]+)", text)
        check(stages == list(module.STAGES), "missing or repeated notification stages")
    if suite == "codename":
        observed = [line for line in lines if line.startswith("CODENAME ") and " captured " in line]
        check(observed == [f"CODENAME codename-{scale} captured {page}"
                          for page in ("about", "page", "page-bottom")], "missing or stale rendered screens")


def screenshot(encoded):
    data = base64.b64decode(encoded, validate=True)
    check(data.startswith(b"\x89PNG\r\n\x1a\n\0\0\0\rIHDR") and
              len(data) >= 45 and min(int.from_bytes(data[i:i + 4], "big") for i in (16, 20)) > 0
              and data.endswith(b"\0\0\0\0IEND\xaeB`\x82"), "missing or incomplete PNG screenshot")
    return data


def main(argv):
    if len(argv) == 2 and argv[0] == "screenshot":
        Path(argv[1]).write_bytes(screenshot(sys.stdin.buffer.read()))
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
