#!/usr/bin/env python3
"""根据触发事件生成 ui-smoke 的设备矩阵（GitHub Actions job output）。

PR: 圆屏手表 + 小屏手机；同仓库 main PR 标题可用 [watch-regression] 加方屏专项
main push: 标准手机 + 方屏手表
main push（推送到既有分支且 HEAD 提交说明含独立标记 [watch-regression]）: 圆屏手表 + 方屏手表
schedule / workflow_dispatch: 全部四种
tag push: 空矩阵（发版链不跑 UI 测试）
"""
import json
import os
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


def is_watch_regression_pr(event):
    if event != "pull_request":
        return False
    event_path = os.environ.get("GITHUB_EVENT_PATH")
    ref = os.environ.get("GITHUB_REF", "")
    repo = os.environ.get("GITHUB_REPOSITORY")
    checkout_sha = os.environ.get("GITHUB_SHA")
    if not event_path or not repo or not checkout_sha:
        return False
    try:
        with open(event_path, encoding="utf-8") as source:
            payload = json.load(source)
    except (OSError, ValueError):
        return False
    pr = payload.get("pull_request") if isinstance(payload, dict) else None
    number = payload.get("number") if isinstance(payload, dict) else None
    if not isinstance(pr, dict) or type(number) is not int or number <= 0:
        return False
    if ref != f"refs/pull/{number}/merge":
        return False
    head, base = pr.get("head"), pr.get("base")
    if not isinstance(head, dict) or not isinstance(base, dict) or base.get("ref") != "main":
        return False
    for side in (head, base):
        side_repo = side.get("repo")
        if not isinstance(side_repo, dict) or side_repo.get("full_name") != repo:
            return False
    title = pr.get("title")
    if not isinstance(title, str) or "[watch-regression]" not in title.split():
        return False
    # The opening webhook can have a null or stale merge_commit_sha. Confirm the
    # actual checkout instead: exactly this workflow SHA and a two-parent PR merge.
    try:
        parent_line = subprocess.run(
            ["git", "show", "-s", "--format=%H %P", "HEAD"],
            check=True, capture_output=True, text=True, timeout=5).stdout.split()
    except (OSError, subprocess.SubprocessError):
        return False
    return len(parent_line) == 3 and parent_line[0] == checkout_sha and parent_line[2] == head.get("sha")


# Device test scripts can use the same gate without writing workflow outputs.
if sys.argv[1:] == ["--check-watch-regression"]:
    raise SystemExit(0 if is_watch_regression_push(
        os.environ.get("GITHUB_EVENT_NAME"), os.environ.get("GITHUB_REF")) or is_watch_regression_pr(
        os.environ.get("GITHUB_EVENT_NAME")) else 1)

EVENT = os.environ.get("EVENT_NAME", "")
REF = os.environ.get("REF_NAME", "")
INPUT = (os.environ.get("UI_DEVICES") or "all").strip().lower()

if EVENT == "push" and REF.startswith("refs/tags/"):
    selected = []
elif EVENT == "pull_request":
    selected = ["round-watch", "small-phone"]
    if is_watch_regression_pr(EVENT):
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
