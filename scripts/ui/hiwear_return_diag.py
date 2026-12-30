#!/usr/bin/env python3
"""Bind the isolated #329 round UI diagnosis to its one real created branch run."""
import hashlib
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import sys

REPO = "cyq114514/Re-BiliTerminal"
REPO_ID = 1367321164
BRANCH = "diag/hiwear-return-wms-329-e373e5c2"
REF = "refs/heads/" + BRANCH
WORKFLOW = ".github/workflows/diag-hiwear-return-wms-329.yml"
WORKFLOW_REF = REPO + "/" + WORKFLOW + "@" + REF
PARENT = "7c3b55208b0488d8df6c333e474554ac4193dd2b"
PARENT_TREE = "8302beee632c6d2a346a52e18474629e0eb70008"
ORIGINAL_RUN = "52754021019"
ORIGINAL_JOB = "163279103859"
UI = "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/"
REVIEWED = {
    UI + "HiwearAccountVisualEvidence.java": "f7741332ef46e57a1bd102f983899c9b87be936d",
    UI + "HiwearReturnProbe.java": "0808c98812ae9ebce2a970860719dc9783be687c",
    UI + "HiwearReturnWmsHandshake.java": "de7c025d6a7b62ab77b759592abcd271aed546ac",
    "scripts/ui/hiwear_return_wms_host.py": "561a74190cecb68139006168f260382feaadb214",
    "scripts/ui/run-on-device.sh": "1fc5af67b55fc1dae80100d28a20600395d44e13",
    "scripts/ui/test_hiwear_return_probe.py": "f76e6a3cec8b76e6c4434b805ecd9c018ca901de",
    "scripts/ui/test_hiwear_return_wms_host.py": "8952e25608df6da10bdf1ba315555865372b2324",
}
ALLOWED = set(REVIEWED) | {WORKFLOW, "scripts/ui/hiwear_return_diag.py",
                           "scripts/ui/contracts/standard.py", "scripts/ui/hiwear_fixture_ime_host.py",
                           "scripts/ui/test_hiwear_return_diag.py"}
APK_NAMES = ("app-debug.apk", "app-debug-androidTest.apk")
ROUND_ENV = {"UI_DEVICE_ID": "round-watch", "UI_API": "30", "CI_EXPECTED_API": "30",
             "CI_EXPECTED_ABI": "x86", "CI_EXPECTED_SERIAL": "emulator-5554",
             "UI_TARGET": "android-wear", "UI_ARCH": "x86", "UI_PROFILE": "wearos_small_round",
             "UI_AVD": "round-watch", "UI_ROUND": "1", "UI_SHAPE": "round",
             "UI_APK_DIR": "ui-apk", "UI_REPORT_DIR": "ui-report"}
TARGET_METHOD = ("com.RobinNotBad.BiliClient.ui.HiwearAccountDeviceTest"
                 "#explicitAccountAttachmentSquareNormal")
EXACT_PROBE = ("HiWear return probe square-100 local=true refreshed=false registryOverlap=true"
               " registryRemainder=false retiredLifecycle=true retiredDetached=true retiredTokenNull=true")


def require(ok):
    if not ok:
        raise ValueError("unverified diagnostic identity or evidence")


def unique(pairs):
    out = {}
    for key, value in pairs:
        require(key not in out)
        out[key] = value
    return out


def read(path, limit):
    fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK | os.O_CLOEXEC)
    with os.fdopen(fd, "rb") as f:
        info = os.fstat(f.fileno())
        require(stat.S_ISREG(info.st_mode) and 0 < info.st_size <= limit)
        data = f.read(limit + 1)
        require(len(data) == info.st_size)
        return data


def read_json(path, limit=256*1024):
    return json.loads(read(path, limit), object_pairs_hook=unique,
                      parse_constant=lambda _: require(False))


def context(env, payload=None):
    sha = env.get("GITHUB_SHA", "")
    run = env.get("GITHUB_RUN_ID", "")
    require(env.get("GITHUB_ACTIONS") == "true" and env.get("RUNNER_ENVIRONMENT") == "github-hosted"
            and env.get("GITHUB_REPOSITORY") == REPO and env.get("GITHUB_EVENT_NAME") == "push"
            and env.get("GITHUB_REF") == REF and env.get("GITHUB_WORKFLOW_REF") == WORKFLOW_REF
            and env.get("GITHUB_RUN_ATTEMPT") == "1"
            and env.get("GITHUB_WORKFLOW_SHA") == sha
            and re.fullmatch("[a-f0-9]{40}", sha) and sha != "0"*40
            and re.fullmatch("[1-9][0-9]{0,19}", run))
    p = read_json(env["GITHUB_EVENT_PATH"], 2*1024*1024) if payload is None else payload
    require(isinstance(p, dict) and p.get("ref") == REF and p.get("before") == "0"*40
            and p.get("after") == sha and p.get("created") is True and p.get("deleted") is False
            and p.get("forced") is False and "head_commit" in p
            # GitHub's push schema allows null here. The actual after SHA,
            # exact checkout/tree/parent and created-ref checks still bind
            # the source; any non-null head metadata must agree too.
            and (p["head_commit"] is None or isinstance(p["head_commit"], dict)
                 and p["head_commit"].get("id") == sha)
            and isinstance(p.get("repository"), dict)
            and p["repository"].get("full_name") == REPO
            and type(p["repository"].get("id")) is int and p["repository"]["id"] == REPO_ID)
    return {"repo": REPO, "run": run, "attempt": "1", "commit": sha, "parent": PARENT,
            "diagnostic_only": True, "merge_authorized": False}


def round_context(env, payload=None):
    subject = context(env, payload)
    require(env.get("GITHUB_JOB") == "round" and all(env.get(k) == v for k, v in ROUND_ENV.items())
            and env.get("UI_ACCEPTANCE_RUN", "false") == "false"
            and env.get("UI_PKG", "com.RobinNotBad.BiliClient.re.test") == "com.RobinNotBad.BiliClient.re.test")
    return subject


def git(*args):
    return subprocess.run(["git", *args], check=True, capture_output=True, text=True, timeout=10).stdout.strip()


def source(env):
    subject = context(env)
    require(git("show", "-s", "--format=%H %P", "HEAD").split() == [subject["commit"], PARENT]
            and git("show", "-s", "--format=%T", PARENT) == PARENT_TREE
            and set(git("diff-tree", "--no-commit-id", "--name-only", "-r", PARENT, "HEAD").splitlines()) == ALLOWED
            and not git("status", "--porcelain", "--untracked-files=no"))
    for path, blob in REVIEWED.items():
        require(git("ls-tree", "HEAD", "--", path) == f"100644 blob {blob}\t{path}")
    subject["tree"] = git("show", "-s", "--format=%T", "HEAD")
    require(re.fullmatch("[a-f0-9]{40}", subject["tree"]))
    return subject


def file_hash(path):
    fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK | os.O_CLOEXEC)
    with os.fdopen(fd, "rb") as f:
        info = os.fstat(f.fileno())
        require(stat.S_ISREG(info.st_mode) and 0 < info.st_size <= 64*1024*1024)
        h = hashlib.sha256()
        count = 0
        for block in iter(lambda: f.read(128*1024), b""):
            count += len(block)
            require(count <= info.st_size)
            h.update(block)
        require(count == info.st_size)
        return h.hexdigest()


def pair_subject(folder, env):
    subject = source(env)
    subject["apks"] = {name: file_hash(folder/name) for name in APK_NAMES}
    return subject


def write_pair(folder, env):
    require(env.get("GITHUB_JOB") == "build" and {p.name for p in folder.iterdir()} == set(APK_NAMES))
    (folder/"subject.json").write_text(json.dumps(pair_subject(folder, env), sort_keys=True))


def verify_pair(folder, env):
    round_context(env)
    require({p.name for p in folder.iterdir()} == set(APK_NAMES) | {"subject.json"})
    subject = pair_subject(folder, env)
    require(read_json(folder/"subject.json", 4096) == subject)
    return subject


def exercise(env):
    round_context(env)
    require(env.get("ANDROID_SERIAL") == "emulator-5554")
    verify_pair(Path("ui-apk"), env)
    # Ordinary exact runner/fence, no extra input action or test rerun.
    fence = subprocess.run(["bash", "scripts/ci-isolate-emulator.sh"]).returncode
    rc = None if fence else subprocess.run(["bash", "scripts/ui/run-on-device.sh"]).returncode
    Path("diag-round-exit.json").write_text(json.dumps({"fence_exit": fence, "runner_exit": rc}))
    actual = fence if fence else rc
    return 128 - actual if actual < 0 else actual


def preflight(report, subject):
    data = read_json(report/"emulator-preflight-emulator-5554-attempt1.json", 8192)
    expected = {"schema": 1, "preflight_only": True, "device_checks": "NOT_RUN",
                "merge_authorized": False, "retries": [], "serial": "emulator-5554",
                "expected_api": "30", "observed_api": "30", "expected_abi": "x86", "observed_abi": "x86",
                "preflight_attempt": "1", "preflight": "READY_FOR_FENCE", "category": "NONE",
                "phase": "complete", "rc": 0, "sha": subject["commit"], "run": subject["run"], "run_attempt": "1"}
    require(all(data.get(k) == v and type(data.get(k)) is type(v) for k, v in expected.items()))


def wms_receipt(data):
    from hiwear_return_wms_host import ENUMS
    require(data.get("diagnostic_only") is True and data.get("status") in ENUMS)
    status = data["status"]
    if status == "OLD_TITLE_NOT_LISTED":
        require(set(data) == {"status", "diagnostic_only", "old_title_listed"} and data["old_title_listed"] is False)
    else:
        fields = {"old_title_listed", "old_above_notice", "old_has_surface", "old_surface_shown",
                  "old_on_screen", "old_visible", "old_animating_exit", "old_remove_on_exit",
                  "old_destroying", "old_removed"}
        require(set(data) == fields | {"status", "diagnostic_only"} and data["old_title_listed"] is True
                and all(type(data[k]) is bool for k in fields))
        if status == "OLD_TITLE_NO_SURFACE":
            require(not (data["old_has_surface"] or data["old_surface_shown"] or data["old_on_screen"] or data["old_visible"]))
        elif status == "OLD_TITLE_SURFACE_NOT_SHOWN":
            require(data["old_has_surface"] and not data["old_surface_shown"])
        else:
            require(data["old_has_surface"] and data["old_surface_shown"]
                    and data["old_above_notice"] == (status == "OLD_TITLE_SURFACE_SHOWN_ABOVE"))
        require(not (data["old_animating_exit"] or data["old_destroying"]) or not data["old_visible"])
        require(not data["old_destroying"] or not data["old_on_screen"])
    return data


def collect(env, report=Path("ui-report"), exit_path=Path("diag-round-exit.json")):
    """Only fixed counters, booleans and source/fixture binding; never copy raw logs/XML."""
    subject = context(env)
    result = {**subject, "original_required_round_failure": "UNCHANGED", "original_run": ORIGINAL_RUN,
              "original_job": ORIGINAL_JOB, "pr_only_external_mp4": "NOT_RUN",
              "pr_cache_pilot": "NOT_RUN", "round_observation": "UNVERIFIED", "wms": {"status": "UNKNOWN"}}
    try:
        result["subject"] = verify_pair(Path("ui-apk"), env)
        exits = read_json(exit_path, 1024)
        require(set(exits) == {"fence_exit", "runner_exit"} and type(exits["fence_exit"]) is int)
        result["fence_exit"] = exits["fence_exit"]
        if exits["fence_exit"] != 0 and exits["runner_exit"] is None:
            result["round_observation"] = "NOT_RUN_FENCE_UNVERIFIED"
            return result
        require(exits["fence_exit"] == 0 and type(exits["runner_exit"]) is int)
        result["ordinary_runner_exit"] = exits["runner_exit"]
        preflight(report, subject)
        result["original_offline_fence_verified"] = True
        status = read_json(report/"status.json")
        require(status["commit"] == subject["commit"] and status["device_id"] == "round-watch"
                and status["api"] == "30" and status["strict_skip_contract"] is True
                and status["counts_known"] is True and status["result"] in {"PASS", "FAIL", "INFRA_FAILED"}
                and status["device"]["wm_size"] == "Physical size: 384x384"
                and status["device"]["wm_density"] == "Physical density: 320")
        counts = {key: status[key] for key in ("tests", "failures", "errors", "skipped", "instrumentation_exit", "hiwear_ime_host_exit")}
        require(all(type(v) is int and 0 <= v <= 4096 for v in counts.values()) and counts["tests"] > 0
                and counts["failures"] + counts["errors"] + counts["skipped"] <= counts["tests"])
        require(type(status["evidence_valid"]) is bool and isinstance(status["screenshots"], list))
        result["round_observation"] = "ROUND_RUNNER_FAILED" if exits["runner_exit"] else "ROUND_RUNNER_RETURNED_ZERO"
        result["ordinary_reporter_result"] = status["result"]
        result["counts"] = counts
        result["evidence_valid"] = status["evidence_valid"]
        result["screenshots_count"] = len(status["screenshots"])
        # Exact original failing method and exact red-only scoped trace. Never
        # export the raw JUnit message, geometry/IDs, screenshot or log payload.
        from hiwear_failure_summary import account_summary, ACCOUNT_LIMIT
        sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
        from junit_evidence import read_reports
        junit = report/"TEST-ui-smoke.xml"
        read(junit, 4*1024*1024)
        cases, _ = read_reports([junit])
        case = cases.get(TARGET_METHOD)
        require(case is not None and case.status == "FAIL" and exits["runner_exit"] != 0)
        trace = read(report/"hiwear-account-diagnostics/hiwear-account-square-100-diagnostics.txt", ACCOUNT_LIMIT)
        valid, lines = account_summary(trace, "square-100")
        require(valid and EXACT_PROBE in lines and "HiWear return registry square-100 account-above" in lines)
        result["exact_original_red_reproduced"] = True
        result["wms"] = wms_receipt(read_json(report/"hiwear-return-wms.json", 2048))
    except (ValueError, KeyError, IndexError, OSError, TypeError, subprocess.SubprocessError):
        # Missing or invalid evidence remains explicitly unverified.
        pass
    return result


if __name__ == "__main__":
    try:
        mode = sys.argv[1]
        if mode == "guard":
            source(os.environ)
        elif mode == "write-pair":
            write_pair(Path("diag-round-pair"), os.environ)
        elif mode == "verify-pair":
            verify_pair(Path("ui-apk"), os.environ)
        elif mode == "exercise":
            sys.exit(exercise(os.environ))
        elif mode == "collect":
            out = collect(os.environ)
            Path("diag-round-receipt.json").write_text(json.dumps(out, indent=2, sort_keys=True))
        else:
            require(False)
    except (ValueError, KeyError, IndexError, OSError, TypeError, subprocess.SubprocessError):
        sys.exit("isolated diagnostic guard/evidence unavailable; no merge authority")
