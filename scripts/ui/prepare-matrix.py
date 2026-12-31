#!/usr/bin/env python3
"""根据触发事件生成 ui-smoke 的设备矩阵（GitHub Actions job output）。

PR: 圆屏手表 + 小屏手机；PR 的 HEAD 提交说明可用 [watch-regression] 加方屏专项
main push: 标准手机 + 方屏手表
main push（推送到既有分支且 HEAD 提交说明含独立标记 [watch-regression]）: 圆屏手表 + 方屏手表
schedule / workflow_dispatch: 全部四种
tag push: 空矩阵（发版链不跑 UI 测试）
"""
import json
import os
from pathlib import Path
import re
import subprocess
import sys

DEVICES = {
    "round-watch": {
        "id": "round-watch", "label": "圆屏手表", "api": "30", "target": "android-wear",
        "arch": "x86", "profile": "wearos_small_round", "avd": "round-watch",
        "round": "1", "shape": "round",
    },
    "small-phone": {
        "id": "small-phone", "label": "小屏手机", "api": "26", "target": "default",
        "arch": "x86", "profile": "Nexus One", "avd": "small-phone",
        "round": "0", "shape": "phone-small",
    },
    "standard-phone": {
        "id": "standard-phone", "label": "标准手机", "api": "29", "target": "default",
        "arch": "x86", "profile": "pixel_2", "avd": "standard-phone",
        "round": "0", "shape": "phone-standard",
    },
    "square-watch": {
        "id": "square-watch", "label": "方屏手表", "api": "30", "target": "android-wear",
        "arch": "x86", "profile": "wearos_square", "avd": "square-watch",
        "round": "0", "shape": "square",
    },
}

def is_watch_regression_push(event, ref):
    if event != "push" or ref not in ("main", "refs/heads/main"):
        return False
    event_path = os.environ.get("GITHUB_EVENT_PATH")
    checkout_sha = os.environ.get("GITHUB_SHA")
    if not event_path or not checkout_sha:
        return False
    try:
        with open(event_path, encoding="utf-8") as source:
            payload = json.load(source)
    except (OSError, ValueError):
        return False
    if not isinstance(payload, dict) or payload.get("ref") != "refs/heads/main":
        return False
    if any(payload.get(flag) is not False for flag in ("created", "deleted", "forced")):
        return False
    # Confirm the requested lanes are for the exact revision the workflow checked out.
    head = payload.get("head_commit")
    if not isinstance(head, dict) or payload.get("after") != checkout_sha or head.get("id") != checkout_sha:
        return False
    message = head.get("message")
    # Commit text is data only; never print it or pass it to another command.
    return isinstance(message, str) and "[watch-regression]" in message.split()


def is_watch_regression_pr(event, ref):
    if event != "pull_request" or not isinstance(ref, str):
        return False
    if not re.fullmatch(r"(?:refs/pull/)?[1-9][0-9]*/merge", ref):
        return False
    checkout_sha = os.environ.get("GITHUB_SHA")
    if not checkout_sha:
        return False
    try:
        # GitHub checks out a synthetic merge; only its verified second parent
        # (the PR head) may opt in. This adds an unsigned, no-secret UI lane only.
        parent_line = subprocess.run(
            ["git", "show", "-s", "--format=%H %P", "HEAD"],
            check=True, capture_output=True, text=True, timeout=5).stdout.split()
        if len(parent_line) != 3 or parent_line[0] != checkout_sha:
            return False
        message = subprocess.run(
            ["git", "show", "-s", "--format=%B", parent_line[2]],
            check=True, capture_output=True, text=True, timeout=5).stdout
    except (OSError, subprocess.SubprocessError):
        return False
    return "[watch-regression]" in message.split()


# All four existing profiles consume these files directly. Use the ordered PR
# candidate already checked by the cache pilot; do not use branch names or GitHub
# changed_files lists (which truncate and may describe a different head).
EVIDENCE_FILES = {
    ".github/workflows/ci.yml", "scripts/ui/prepare-matrix.py",
    "scripts/ui/run-on-device.sh", "scripts/ui/make-report.py",
    "scripts/ui/prepare-media-tools.sh",
    "scripts/junit_evidence.py", "scripts/ci_scope/plan.py",
    "scripts/ci-isolate-emulator.sh",
    "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/UiReportListener.java",
    # Both native watch shapes have rejected the high-scale return to the notice.
    "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/HiwearAccountVisualEvidence.java",
    # Return travel also needs the tall API 29 viewport, absent from small/round PR lanes.
    "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/FavoriteSubscriptionScrollContract.java",
    # Clannad's strict exit evidence has failed on the standard API29 phone;
    # fixture/model/observer changes must exercise that real profile before merge.
    "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/VersionCodenameDeviceTest.java",
    "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/ClannadCloseGate.java",
    "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/ClannadPassiveCloseObserver.java",
}


def needs_full_evidence_matrix(env):
    sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "ci_scope"))
    from plan import candidate
    try:
        paths = candidate(env["BASE_SHA"], env["HEAD_SHA"], env["GITHUB_SHA"])
    except (KeyError, OSError, ValueError, subprocess.SubprocessError):
        # This is scheduling only, never a verdict on an unidentified subject.
        print("UI evidence scope unverifiable; selecting all standard profiles")
        return True
    return not paths or any(path in EVIDENCE_FILES or path.startswith(("scripts/ui/contracts/", "scripts/ci_emulator/"))
                            for path in paths)


# Device test scripts can use the same gate without writing workflow outputs.
if sys.argv[1:] == ["--check-watch-regression"]:
    raise SystemExit(0 if is_watch_regression_push(
        os.environ.get("GITHUB_EVENT_NAME"), os.environ.get("GITHUB_REF")) or is_watch_regression_pr(
        os.environ.get("GITHUB_EVENT_NAME"), os.environ.get("GITHUB_REF") or os.environ.get("GITHUB_REF_NAME")) else 1)

EVENT = os.environ.get("EVENT_NAME", "")
REF = os.environ.get("REF_NAME", "")
INPUT = (os.environ.get("UI_DEVICES") or "all").strip().lower()

if EVENT == "push" and REF.startswith("refs/tags/"):
    selected = []
elif EVENT == "pull_request":
    selected = ["round-watch", "small-phone"]
    if sys.argv[1:] == ["--candidate-scope"] and needs_full_evidence_matrix(os.environ):
        selected = list(DEVICES)
    elif is_watch_regression_pr(EVENT, REF):
        selected.append("square-watch")
elif EVENT == "push":
    selected = (["round-watch", "square-watch"] if is_watch_regression_push(EVENT, REF)
                else ["standard-phone", "square-watch"])
elif EVENT == "schedule":
    selected = list(DEVICES)
elif EVENT == "workflow_dispatch":
    if INPUT in ("", "all"):
        selected = list(DEVICES)
    else:
        selected = [x for x in (s.strip() for s in INPUT.split(",")) if x in DEVICES]
else:
    selected = []

matrix = {"include": [DEVICES[x] for x in selected]}

out = os.environ.get("GITHUB_OUTPUT")
line = "matrix=" + json.dumps(matrix, ensure_ascii=False, separators=(",", ":"))
has_ui = "has_ui=" + ("true" if selected else "false")
print("ui devices: " + (", ".join(selected) if selected else "(none)"))
if out:
    with open(out, "a", encoding="utf-8") as f:
        f.write(line + "\n" + has_ui + "\n")
else:
    print(line)
    print(has_ui)
