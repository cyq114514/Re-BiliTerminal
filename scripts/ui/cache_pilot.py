"""Route one unsigned cache pilot and report its bounded on-device verdict (stdlib only)."""
import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import time

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "ci_scope"))
from plan import SHA, candidate, main_history
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from ci_emulator.preflight import failure_receipt

JAVA = "com/RobinNotBad/BiliClient/"
APP = "app/src/main/java/" + JAVA
TEST = "app/src/androidTest/java/" + JAVA
PILOT_FILES = {".github/workflows/ci.yml", "scripts/ci-isolate-emulator.sh",
               "scripts/ui/cache_pilot.py", "scripts/ui/test_cache_pilot.py",
               "scripts/ui/cache-verdict.py", "scripts/ui/test_cache_verdict.py",
               "scripts/ui/run-long-cache-acceptance.sh", "scripts/ui/make-long-cache-fixture.sh"}
BUILD_FILES = {"settings.gradle", "settings.gradle.kts", "gradle.properties", "gradlew", "gradlew.bat",
               "app/src/main/AndroidManifest.xml", "app/src/debug/AndroidManifest.xml",
               "app/src/androidTest/AndroidManifest.xml"}
# The pilot exercises DownloadService through its real storage, HTTP, mux and playback
# dependencies. Conservative for these shared modules; never infer coverage for other paths.
DEPS = ("service/", "helper/sql/", "util/", "model/", "api/", "source/play/", "source/model/",
        "activity/video/local/", "activity/player/", "BiliTerminal.")
TESTS = ("service/Download", "service/dashqa/")
METHOD = JAVA.replace("/", ".") + "service.DownloadCacheAcceptanceDeviceTest#realServicePersistsValidatedRangesAndRendersLongOfflineFile"
HASH_CASES = ("short-default", "long-default", "long-explicit-on", "long-explicit-off",
              "long-no-validator", "long-wrong206", "long-changed-representation")
# A complete hash also occurs after a fallback/redownload; it is not a resume witness.
NORMAL_RESUME = ("long-default", "long-explicit-on", "short-default")
EXPECTED = {**dict.fromkeys(HASH_CASES, "COMPLETE_HASH"), "long-270MiB": "PREFIX_ONLY",
            "offline-long": "PIXELS_CLOCK", "dash-cache": "MUX_PIXELS_CLOCK"}


def select(paths):
    for p in paths:
        if (p in PILOT_FILES or p in BUILD_FILES or p == TEST + "service/CacheRangeEvidence.java" or p.endswith((".gradle", ".gradle.kts")) or
                p.startswith(("gradle/", "ijkplayer-java/", "app/libs/", "app/src/main/cpp/",
                              "app/src/main/jniLibs/", "app/src/debug/java/", "scripts/ci_scope/", "scripts/ci_emulator/")) or
                (p.startswith(APP) and p[len(APP):].startswith(DEPS)) or
                (p.startswith(TEST) and p[len(TEST):].startswith(TESTS))):
            return "SELECTED"
    return "NOT_SELECTED"


def ordered_base(env):
    base, head, merge = (env[k] for k in ("BASE_SHA", "HEAD_SHA", "GITHUB_SHA"))
    if len({base, head, merge}) != 3 or any(not SHA.fullmatch(x) or x == "0" * 40 for x in (base, head, merge)):
        raise ValueError("invalid event subject")
    def git_checked(*args):
        return subprocess.check_output(["git", *args], stderr=subprocess.DEVNULL,
                                       timeout=5).decode("ascii").split()
    if git_checked("rev-parse", "--verify", "HEAD") != [merge]:
        raise ValueError("checkout differs from event merge candidate")
    parents = git_checked("rev-list", "--parents", "-n1", "HEAD")
    if (len(parents) != 3 or len(set(parents)) != 3 or parents[0] != merge or parents[2] != head
            or any(not SHA.fullmatch(x) or x == "0" * 40 for x in parents)):
        raise ValueError("unverified ordered merge candidate")
    if any(git_checked("cat-file", "-t", parent) != ["commit"] for parent in parents[1:]):
        raise ValueError("missing ordered parent commit")
    return parents[1]


def stale_base_proven(env, actual_base):
    # Only the real GitHub pull-request merge checkout may use this additive
    # fallback. Fetch is the existing bounded, noninteractive main-history
    # query, never a checkout or an alternate tested tree.
    repo = env.get("GITHUB_REPOSITORY", "")
    if (env.get("GITHUB_SERVER_URL") != "https://github.com"
            or not re.fullmatch(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+", repo)
            or not re.fullmatch(r"refs/pull/[1-9][0-9]*/merge", env.get("GITHUB_REF", ""))):
        return False
    origin = subprocess.check_output(["git", "remote", "get-url", "origin"],
                                     stderr=subprocess.DEVNULL, timeout=5).decode("ascii").strip()
    if origin not in ("https://github.com/" + repo, "https://github.com/" + repo + ".git"):
        return False
    chain = main_history()
    event_base = env["BASE_SHA"]
    return (len(chain) <= 64 and len(set(chain)) == len(chain)
            and all(SHA.fullmatch(x) for x in chain)
            and actual_base in chain and event_base in chain
            and chain.index(actual_base) < chain.index(event_base))


def selection(env):
    """Plan one actual candidate; stale base can only expand, never skip a lane."""
    if env.get("GITHUB_EVENT_NAME") != "pull_request":
        return "NOT_APPLICABLE", "", "NOT_APPLICABLE"
    unknown = ("UNVERIFIABLE", "", "UNVERIFIABLE")
    try:
        actual_base = ordered_base(env)
        paths = candidate(actual_base, env["HEAD_SHA"], env["GITHUB_SHA"])
        if not paths:
            return unknown
        if actual_base == env["BASE_SHA"]:
            return select(paths), actual_base, "EXACT_EVENT"
        if stale_base_proven(env, actual_base):
            # Different frozen base: never infer a negative scope result, even
            # if the actual diff looks unrelated to cache. Execute the full
            # pilot on the exact synthetic checkout, not the old event tree.
            return "SELECTED", actual_base, "VERIFIED_STALE_BASE"
    except (KeyError, OSError, ValueError, subprocess.SubprocessError, UnicodeError):
        pass
    return unknown


def route(env):
    return selection(env)[0]


def verify_selection(env):
    """Independently recheck checkout, both parents and ancestry in consumer."""
    measured = selection(env)
    if (measured[0] != "SELECTED" or measured !=
            (env.get("DECISION"), env.get("PLANNED_ACTUAL_BASE_SHA"), env.get("PLANNED_IDENTITY"))):
        raise ValueError("unverified cache selection")
    return measured


def verified_selection_subject(env):
    # After the device run, rebind successful consumer outputs to the local
    # candidate. The validated selection did not authorize a merge.
    actual = ordered_base(env)
    identity = env.get("SELECTION_IDENTITY")
    if (env.get("GITHUB_EVENT_NAME") != "pull_request" or env.get("SELECTION_OUTCOME") != "success"
            or env.get("SELECTION_ACTUAL_BASE_SHA") != actual
            or identity != ("EXACT_EVENT" if actual == env["BASE_SHA"] else "VERIFIED_STALE_BASE")):
        raise ValueError("unverified selection receipt")
    return {"event_base_sha": env["BASE_SHA"], "actual_base_sha": actual,
            "head_sha": env["HEAD_SHA"], "merge_sha": env["GITHUB_SHA"],
            "identity": identity, "merge_authorized": False}


def verified(data):
    if (not isinstance(data, dict) or data.get("sdk") != 26 or data.get("suite") != "candidate" or
            type(data.get("executed_methods")) is not int or data["executed_methods"] != 1 or
            data.get("scenarios") != EXPECTED):
        raise ValueError("no complete API26 candidate verdict")
    witnessed = data.get("verified_normal_resume")
    if (not isinstance(witnessed, list) or len(witnessed) != len(NORMAL_RESUME) or
            not all(isinstance(x, str) for x in witnessed) or set(witnessed) != set(NORMAL_RESUME)):
        raise ValueError("missing, duplicate or unexpected normal-resume witness")
    return EXPECTED, list(NORMAL_RESUME)  # reconstruct from the independent allowlist


def build_subject(env, directory):
    """Compare APK bytes and actual checkout from this CI run/attempt, not just artifact names."""
    root = Path(directory)
    sha = env["GITHUB_SHA"]
    run, attempt = (env[k] for k in ("GITHUB_RUN_ID", "GITHUB_RUN_ATTEMPT"))
    if not SHA.fullmatch(sha) or not all(re.fullmatch(r"[0-9]+", x) for x in (run, attempt)):
        raise ValueError("invalid build subject")
    def rev(revision):
        return subprocess.check_output(["git", "rev-parse", "--verify", revision], text=True).strip()
    if rev("HEAD") != sha:
        raise ValueError("artifact checkout differs from the candidate")
    result = {"schema": 1, "sha": sha, "tree": rev("HEAD^{tree}"), "run_id": run, "attempt": attempt,
              "sha256": {}}
    for apk in ("debug/app-debug.apk", "androidTest/debug/app-debug-androidTest.apk"):
        digest = hashlib.sha256()
        with (root / apk).open("rb") as fp:
            while chunk := fp.read(1 << 20):
                digest.update(chunk)
        result["sha256"][apk] = digest.hexdigest()
    return result


def verified_build_subject(env, directory):
    """Treat the downloaded receipt as untrusted input; return only local measurements."""
    receipt = Path(directory) / "ci-debug-subject.json"
    if receipt.is_symlink() or not receipt.is_file() or receipt.stat().st_size > 4096:
        raise ValueError("missing or invalid build receipt")
    def unique(items):
        result = dict(items)
        if len(result) != len(items):
            raise ValueError("duplicate build receipt field")
        return result
    data = json.loads(receipt.read_text(encoding="utf-8"), object_pairs_hook=unique)
    measured = build_subject(env, directory)
    # Canonical comparison also separates JSON true and 1, unlike Python dict equality.
    if json.dumps(data, sort_keys=True) != json.dumps(measured, sort_keys=True):
        raise ValueError("invalid build receipt")
    return measured


def report(env, directory):
    # Publish only numeric IDs/SHAs, fixed case codes, elapsed times and a
    # whitelisted diagnostic event list. Never upload unfiltered adb output.
    report_dir = Path(directory)
    report_dir.mkdir(parents=True, exist_ok=True)
    subject = {k: env.get(k) for k in ("BASE_SHA", "HEAD_SHA", "GITHUB_SHA", "GITHUB_RUN_ID", "GITHUB_RUN_ATTEMPT")}
    if not all(SHA.fullmatch(subject[k] or "") for k in ("BASE_SHA","HEAD_SHA","GITHUB_SHA")) or not all(
            re.fullmatch(r"[0-9]+", subject[k] or "") for k in ("GITHUB_RUN_ID","GITHUB_RUN_ATTEMPT")):
        raise ValueError("missing run subject")
    started = env.get("PILOT_STARTED", "")
    elapsed = int(time.time()) - int(started) if started.isdigit() else None
    state = "NOT_RUN" if env.get("EMULATOR_OUTCOME") in ("skipped", "") else "NO_VERIFIED_VERDICT"
    payload = {"schema": 1, "subject": subject, "status": state, "target_device": "API26 default x86; emulator",
               "elapsed_seconds_after_checkout": elapsed, "executed_methods": None, "scenarios": {}}
    # Never copy or upload the source JSON (it may contain arbitrary fields). Recompute
    # the two local digests only for a selected pilot with a successful validation step.
    try:
        payload["verified_selection"] = verified_selection_subject(env)
    except (KeyError, OSError, ValueError, subprocess.SubprocessError, UnicodeError):
        pass
    if env.get("PROVENANCE_OUTCOME") == "success" and "verified_selection" in payload:
        try:
            payload["verified_build"] = verified_build_subject(env, env["PILOT_APK_DIR"])
        except (KeyError, OSError, ValueError, subprocess.CalledProcessError):
            pass
    if env.get("EMULATOR_OUTCOME") == "success" and "verified_build" in payload:
        try:
            raw = Path(env["PILOT_VERDICT"]).read_text(encoding="utf-8")
            scenarios, resumed = verified(json.loads(raw))
        except (KeyError, OSError, ValueError):
            pass
        else:
            payload.update(status="PASS", measured_sdk=26, executed_methods=[METHOD], scenarios=scenarios,
                           verified_normal_resume=resumed)
    # Exact terminal event codes only (the parser already redacts remote details).
    trace = Path(env.get("PILOT_TRACE", ""))
    allowed = set()
    allowed.update("case " + k + " " + v for k, v in EXPECTED.items())
    allowed.update("resume " + name for name in payload.get("verified_normal_resume", ()))
    allowed.update(("device-suite candidate:26",
                    "INSTRUMENTATION_FAILED failure-detail-redacted", "INSTRUMENTATION_ABORTED failure-detail-redacted"))
    logs = []
    if trace.is_file():
        with trace.open(errors="replace") as fp:
            for line in fp:
                if not line.startswith('{"cache_protocol":'):
                    continue
                try:
                    events = json.loads(line)["cache_protocol"]
                except (KeyError, ValueError, TypeError):
                    continue
                if not isinstance(events, list):
                    continue
                logs.extend(x for x in events if isinstance(x, str) and
                            (x in allowed or re.fullmatch(r"INSTRUMENTATION_(?:STATUS_)?CODE: -?[0-9]{1,3}", x)))
    verdict = Path(env.get("PILOT_VERDICT", ""))
    if (payload["status"] != "PASS" and env.get("EMULATOR_OUTCOME") == "failure"
            and "verified_build" in payload and env.get("PILOT_PREFLIGHT_DIR") and not logs
            and (not verdict.exists() or (verdict.is_file() and verdict.stat().st_size == 0))):
        proof = failure_receipt(env["PILOT_PREFLIGHT_DIR"], sha=env.get("GITHUB_SHA"),
                                run=env.get("GITHUB_RUN_ID"), run_attempt=env.get("GITHUB_RUN_ATTEMPT"),
                                serial="emulator-5554", api="26", expected_abi="x86")
        if proof is not None:
            payload["preflight_failure"] = proof
    payload["protocol_events"] = logs[:60]
    (report_dir / "evidence.json").write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    with open(env["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
        print("## API26 cache pilot · " + payload["status"], file=summary)
        print(f"Tested `{subject['GITHUB_SHA']}`; elapsed from checkout: {elapsed}s. ", file=summary)
        if payload["status"] == "PASS":
            print("1 method; seven complete-hash cases; three independently witnessed suffix resumes "
                  "(short-default, long-default, long-explicit-on). 270 MiB is **prefix only**, not a completed download. "
                  "Offline playback pixels/clock and muxed DASH pixels/clock verified (synthetic media).", file=summary)
        else:
            print("No validated terminal success. Inspect failed Actions step and redacted protocol events; "
                  "do not count scenarios as passing.", file=summary)
        print("No API19/21, hardware, signed Release, or production CDN evidence.", file=summary)
    return 0 if payload["status"] == "PASS" else 1


if __name__ == "__main__":
    if sys.argv[1:] == ["select"]:
        decision, actual_base, identity = selection(os.environ)
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
            print("decision=" + decision, file=output)
            print("actual_base=" + actual_base, file=output)
            print("identity=" + identity, file=output)
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
            print("API26 cache pilot: " + decision + " / " + identity +
                  " (planning only; no device or merge authorization).", file=summary)
    elif sys.argv[1:] == ["verify-selection"]:
        try:
            _, actual_base, identity = verify_selection(os.environ)
        except ValueError:
            raise SystemExit("unverified cache selection; no device provisioned") from None
        with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as output:
            print("actual_base=" + actual_base, file=output)
            print("identity=" + identity, file=output)
    elif len(sys.argv) == 3 and sys.argv[1] in ("write-subject", "verify-subject"):
        directory = Path(sys.argv[2])
        receipt = directory / "ci-debug-subject.json"
        if sys.argv[1] == "write-subject":
            receipt.write_text(json.dumps(build_subject(os.environ, directory), indent=2) + "\n", encoding="utf-8")
        else:
            try:
                verified_build_subject(os.environ, directory)
            except (KeyError, OSError, ValueError, subprocess.CalledProcessError):
                raise SystemExit("unverified build receipt; re-run all jobs") from None
    elif len(sys.argv) == 3 and sys.argv[1] == "report":
        raise SystemExit(report(os.environ, sys.argv[2]))
    else:
        raise SystemExit("usage: cache_pilot.py {select,verify-selection} | {write-subject,verify-subject,report} DIRECTORY")
