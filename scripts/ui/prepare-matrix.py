#!/usr/bin/env python3
"""根据触发事件生成 ui-smoke 的设备矩阵（GitHub Actions job output）。

PR: 圆屏手表 + 小屏手机；PR 的 HEAD 提交说明可用 [watch-regression] 加方屏专项
main push: 标准手机 + 方屏手表
main push（推送到既有分支且 HEAD 提交说明含独立标记 [watch-regression]）: 圆屏手表 + 方屏手表
schedule / workflow_dispatch: 全部四种
tag push: 空矩阵（发版链不跑 UI 测试）
"""
import hashlib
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


def watch_regression_pr_status(event, ref):
    """True/False for a verified head message, None for missing/unknown evidence."""
    if event != "pull_request" or not isinstance(ref, str):
        return None
    if not re.fullmatch(r"(?:refs/pull/)?[1-9][0-9]*/merge", ref):
        return None
    checkout_sha = os.environ.get("GITHUB_SHA")
    if not checkout_sha:
        return None
    try:
        # GitHub checks out a synthetic merge; only its verified second parent
        # (the PR head) may opt in. This adds an unsigned, no-secret UI lane only.
        parent_line = subprocess.run(
            ["git", "show", "-s", "--format=%H %P", "HEAD"],
            check=True, capture_output=True, text=True, timeout=5).stdout.split()
        if len(parent_line) != 3 or parent_line[0] != checkout_sha:
            return None
        message = subprocess.run(
            ["git", "show", "-s", "--format=%B", parent_line[2]],
            check=True, capture_output=True, text=True, timeout=5).stdout
    except (OSError, subprocess.SubprocessError):
        return None
    if not message.strip():
        return None
    return "[watch-regression]" in message.split()


def is_watch_regression_pr(event, ref):
    # The existing watch opt-in predicate and ordinary lane selection are
    # unchanged. Only the new plain-doc exception requires positive absence.
    return watch_regression_pr_status(event, ref) is True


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
    # Manual HiWear marker/capture evidence has also failed on the tall API 29 viewport.
    "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/HiwearManualAnnouncementContract.java",
    "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/HiwearPaintTiming.java",
    "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/OfflineFeedDeviceEvidence.java",
    # Return travel also needs the tall API 29 viewport, absent from small/round PR lanes.
    "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/FavoriteSubscriptionScrollContract.java",
    # Settings migration and picker controls have distinct round/square/tall geometry.
    "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/SettingsAcceptance.java",
    # Clannad return to the About viewport has failed at 180% night scale on API 29.
    "app/src/main/java/com/RobinNotBad/BiliClient/ui/widget/AboutMarqueeScrollView.java",
    "app/src/main/res/layout/activity_setting_about.xml",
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



# Only the known plain Markdown documentation namespace. This is deliberately a
# strict subset of the previous PR paths-ignore, not a product-risk whitelist:
# AGENTS.md, .github, docs/development, the visual contract, site files, mode
# changes, and any other path require the existing/conservative UI selection.
def ordinary_markdown(path):
    return (path in {"README.md", "readme.md", "docs/README.md",
                     "docs/modules/anime.md", "docs/modules/crash-console.md",
                     "docs/modules/download.md", "docs/modules/network.md",
                     "docs/modules/player.md", "docs/modules/settings.md"}
            or re.fullmatch(r"docs/audit/ci-2\.1-(?:baseline|scope-shadow)-[0-9]{8}\.md", path) is not None)


def ui_docs_scope(env, watch_status):
    """Prove a previously excluded pure-doc PR; otherwise never reduce a lane.

    Fetch-depth 2 can prove a single direct head parent via its raw commit
    header, without fetching deeper history. Requiring head tree == synthetic
    tested tree makes the old PR three-dot diff identical to our base→merge
    diff. The 300-file limit is conservative; never reason from GitHub's
    truncated changed-files list. Selection is not a product verdict.
    """
    sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "ci_scope"))
    from plan import candidate, git
    try:
        base, head, merge = (env[k] for k in ("BASE_SHA", "HEAD_SHA", "GITHUB_SHA"))
        paths = candidate(base, head, merge)
    except (KeyError, OSError, ValueError, subprocess.SubprocessError, UnicodeError):
        return "CONSERVATIVE"
    # Preserve the earlier UI routing for real workloads, even if this proof
    # cannot classify their events. Ambiguous previously ignored-only diffs
    # receive all four profiles rather than a new skip.
    if paths and not all(p.startswith(("docs/", "site/")) or p.endswith(".md") for p in paths):
        return "DEFAULT"
    if (watch_status is not False or not paths or len(paths) > 300
            or not all(ordinary_markdown(p) for p in paths)):
        return "CONSERVATIVE"
    try:
        def unique(pairs):
            obj = dict(pairs)
            if len(obj) != len(pairs):
                raise ValueError("duplicate event field")
            return obj

        with open(env["GITHUB_EVENT_PATH"], "rb") as source:
            raw_event = source.read((2 << 20) + 1)
        if len(raw_event) > 2 << 20:
            return "CONSERVATIVE"
        event = json.loads(raw_event, object_pairs_hook=unique)
        pr, repository = event["pull_request"], event["repository"]
        br, hr = pr["base"], pr["head"]
        number, repo_id = event["number"], repository["id"]
        repo_name = env["GITHUB_REPOSITORY"]
        if not repo_name:
            return "CONSERVATIVE"
        if (event["action"] not in {"opened", "reopened", "synchronize"}
                or type(number) is not int or number <= 0 or type(pr["number"]) is not int
                or pr["number"] != number
                or pr["state"] != "open" or type(pr["changed_files"]) is not int
                or pr["changed_files"] != len(paths)
                or env["REF_NAME"] not in (f"{number}/merge", f"refs/pull/{number}/merge")
                or br["ref"] != "main" or br["sha"] != base or hr["sha"] != head
                or repository["full_name"] != repo_name or type(repo_id) is not int or repo_id <= 0
                or any(r["full_name"] != repo_name or type(r["id"]) is not int or r["id"] != repo_id
                       for r in (br["repo"], hr["repo"]))):
            return "CONSERVATIVE"
        # The raw parent field remains visible at depth 2, unlike rev-list on
        # a shallow head. Restrict to a single directly based PR commit.
        size = int(git("cat-file", "-s", head).strip())
        if not 0 < size <= 65536:
            return "CONSERVATIVE"
        raw_commit = git("cat-file", "commit", head)
        if (len(raw_commit) != size
                or hashlib.sha1(f"commit {size}\0".encode("ascii") + raw_commit).hexdigest() != head):
            return "CONSERVATIVE"
        raw_header, separator, raw_message = raw_commit.partition(b"\n\n")
        header = raw_header.splitlines()
        encodings = [line[9:].lower() for line in header if line.startswith(b"encoding ")]
        # A valid API-created Git commit may omit a final newline.
        # The exact Git object length and hash above already prove completeness.
        if not separator or encodings not in ([], [b"utf-8"]):
            return "CONSERVATIVE"
        message = raw_message.decode("utf-8")
        # The message read used by the normal opt-in must agree with the raw
        # verified commit about marker absence. Invalid, ambiguous or partial
        # text cannot authorize an exception to the device matrix.
        if (not message.strip() or "[watch-regression]" in message.split()
                or any((ord(c) < 32 and c not in "\t\n\r") or ord(c) == 127 for c in message)):
            return "CONSERVATIVE"
        parents = [s[7:] for s in header if s.startswith(b"parent ")]
        if parents != [base.encode("ascii")]:
            return "CONSERVATIVE"
        if git("rev-parse", head + "^{tree}") != git("rev-parse", merge + "^{tree}"):
            return "CONSERVATIVE"
        raw = git("diff", "--raw", "--no-abbrev", "--no-ext-diff", "--no-renames",
                  "-z", base, merge, "--")
        if not raw.endswith(b"\0"):
            return "CONSERVATIVE"
        records = raw[:-1].split(b"\0")
        if len(records) != 2 * len(paths):
            return "CONSERVATIVE"
        observed = set()
        for record, raw_path in zip(records[::2], records[1::2]):
            path = raw_path.decode("ascii")
            match = re.fullmatch(rb":(000000|100644) 100644 ([0-9a-f]{40}) ([0-9a-f]{40}) ([AM])", record)
            if (not match or not ordinary_markdown(path) or path in observed
                    or match[3] == b"0" * 40 or match[2] == match[3]
                    or (match[4] == b"A") != (match[1] == b"000000" and match[2] == b"0" * 40)
                    or (match[4] == b"M" and (match[1] != b"100644" or match[2] == b"0" * 40))):
                return "CONSERVATIVE"
            observed.add(path)
        if observed == set(paths):
            return "VERIFIED_OLD_DOCS_ONLY"
    except (KeyError, OSError, ValueError, TypeError, AttributeError, subprocess.SubprocessError, UnicodeError):
        pass
    return "CONSERVATIVE"


# Device test scripts can use the same gate without writing workflow outputs.
if sys.argv[1:] == ["--check-watch-regression"]:
    raise SystemExit(0 if is_watch_regression_push(
        os.environ.get("GITHUB_EVENT_NAME"), os.environ.get("GITHUB_REF")) or is_watch_regression_pr(
        os.environ.get("GITHUB_EVENT_NAME"), os.environ.get("GITHUB_REF") or os.environ.get("GITHUB_REF_NAME")) else 1)

EVENT = os.environ.get("EVENT_NAME", "")
REF = os.environ.get("REF_NAME", "")
INPUT = (os.environ.get("UI_DEVICES") or "all").strip().lower()
ui_scope = "SELECTED"

if EVENT == "push" and REF.startswith("refs/tags/"):
    selected = []
elif EVENT == "pull_request":
    selected = ["round-watch", "small-phone"]
    candidate_scope = sys.argv[1:] == ["--candidate-scope"]
    if candidate_scope and needs_full_evidence_matrix(os.environ):
        selected = list(DEVICES)
    else:
        try:
            watch_status = watch_regression_pr_status(EVENT, REF)
        except UnicodeError:
            if not candidate_scope:
                raise
            selected = list(DEVICES)
        else:
            if watch_status is True:
                selected.append("square-watch")
            elif candidate_scope:
                docs_scope = ui_docs_scope(os.environ, watch_status)
                if docs_scope == "VERIFIED_OLD_DOCS_ONLY":
                    selected = []
                    ui_scope = "NOT_REQUIRED"
                elif docs_scope == "CONSERVATIVE":
                    selected = list(DEVICES)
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

if not selected and ui_scope != "NOT_REQUIRED":
    ui_scope = "NOT_RUN"
if ui_scope == "NOT_REQUIRED":
    # No PR-authored filename, message or title is printed. Never call this PASS.
    print("UI NOT_REQUIRED: verified previously excluded plain-Markdown PR; L1 still required")
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as f:
            print("## UI scheduling: NOT_REQUIRED (planning only)\n"
                  "Verified previously excluded plain-Markdown PR. No UI tests executed. "
                  "Normal L1 checks still required; not product/merge evidence.", file=f)

matrix = {"include": [DEVICES[x] for x in selected]}

out = os.environ.get("GITHUB_OUTPUT")
line = "matrix=" + json.dumps(matrix, ensure_ascii=False, separators=(",", ":"))
has_ui = "has_ui=" + ("true" if selected else "false")
print("ui devices: " + (", ".join(selected) if selected else "(none)"))
if out:
    with open(out, "a", encoding="utf-8") as f:
        f.write(line + "\n" + has_ui + "\n" + "ui_scope=" + ui_scope + "\n")
else:
    print(line)
    print(has_ui)
    print("ui_scope=" + ui_scope)
