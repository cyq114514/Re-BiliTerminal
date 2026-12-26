#!/usr/bin/env python3
"""Advisory CI scope, not an execution record or merge gate (stdlib only)."""
import json
import os
from pathlib import Path
import re
import subprocess
import sys


L1 = frozenset({"repo-config-security", "debug-build", "android-lint-api", "jvm"})
ALL = L1 | {"site-checks", "content-browsing", "social-reply", "account-session",
            "settings-migration", "watch-ui", "visual-regression", "player-media",
            "cache-resume", "live-routes", "bangumi-sources", "compat-matrix",
            "player-performance", "unsigned-release"}
UI = {"watch-ui", "visual-regression", "compat-matrix"}
MEDIA = UI | {"player-media", "player-performance", "cache-resume", "live-routes",
              "bangumi-sources", "unsigned-release"}
APP = "app/src/main/java/com/RobinNotBad/BiliClient/"
ACTIVITY = APP + "activity/"
SHA = re.compile(r"[0-9a-f]{40}\Z")


def path_scope(path):
    # Only narrow well-understood paths. Watch fixtures are not equivalent to devices.
    if path.startswith(("site/", "netlify/", "scripts/site/")) or path == "netlify.toml":
        return "site", {"site-checks"}
    if path in {"AGENTS.md", "CONTRIBUTING.md"} or path.startswith((".github/", ".codebuddy/")):
        return "ci-or-governance", ALL
    if (path.startswith("docs/") or "/" not in path) and path.lower().endswith(".md"):
        return "documentation", set()
    if path.startswith(("ijkplayer-java/", APP + "service/dash/", ACTIVITY + "player/",
                        ACTIVITY + "music/", ACTIVITY + "video/shortvideo/",
                        ACTIVITY + "live/", "scripts/dash-core-qa/", "scripts/ijk-api19/",
                        "scripts/live-recovery-qa/")) or path in {
                            APP + "service/DashPlaybackProxy.java", APP + "api/PlayerApi.java"}:
        return "media", MEDIA
    if path.startswith((ACTIVITY + "reply/", ACTIVITY + "dynamic/", ACTIVITY + "message/")):
        return "social", UI | {"social-reply", "account-session", "content-browsing"}
    if path.startswith((APP + "source/", ACTIVITY + "source/", "scripts/animeko-qa/")):
        return "bangumi", MEDIA | {"bangumi-sources"}
    if path.startswith((ACTIVITY + "settings/",)):
        # Settings affect consumers all over the application, not just the layout.
        return "settings-and-consumers", ALL
    if path.startswith((ACTIVITY + "search/", ACTIVITY + "article/")):
        return "content", UI | {"content-browsing", "social-reply"}
    if path.startswith(("gradle/", "DanmakuFlameMaster/", "brotlij/", "app/src/main/res/",
                        "app/src/main/cpp/", "app/libs/", APP + "util/", APP + "ui/",
                        APP + "adapter/", ACTIVITY + "base/")) or path in {
                            "settings.gradle", "gradlew", "gradle.properties",
                            "app/src/main/AndroidManifest.xml"} or path.endswith(".gradle"):
        return "shared", ALL
    # Includes unmapped tests, new modules, shared models/APIs and toolchain changes.
    return "unknown", ALL


def scope(paths):
    expected = set(L1)
    reasons = set()
    for path in paths:
        reason, more = path_scope(path)
        expected.update(more)
        reasons.add(reason)
    if not reasons:
        reasons.add("empty-diff")
        expected.update(ALL)
    return sorted(reasons), sorted(expected)


def git(*args):
    return subprocess.check_output(["git", *args])


def main_history():
    """Positive first-parent evidence for base drift only. Never change/test another tree."""
    remote = dict(timeout=20, stderr=subprocess.DEVNULL,
                  env=dict(os.environ, GIT_TERMINAL_PROMPT="0"))
    try:
        # A common depth-2 PR checkout cannot see the event's old base. Only on
        # mismatch, fetch a bounded main history with no tags/submodules or credentials.
        subprocess.run(["git", "fetch", "--quiet", "--no-tags", "--no-recurse-submodules",
                        "--depth=64", "origin", "refs/heads/main"], check=True, **remote)
        chain = git("rev-list", "--first-parent", "--max-count=64", "FETCH_HEAD").decode("ascii").split()
    except (OSError, subprocess.SubprocessError, UnicodeError):
        return []
    return chain if chain and all(SHA.fullmatch(x) for x in chain) else []


def verify_subject(base, head, merge):
    """Check the frozen PR event; it is never proof of current merge eligibility."""
    fields = [base, head, merge]
    result = {"schema_version": 2, "mode": "advisory", "checks": "NOT_RUN",
              "merge_authorized": False, "status": "UNVERIFIABLE", "reason": "invalid-event-sha"}
    for key, value in zip(("event_base", "event_head", "event_merge"), fields):
        result[key] = value if SHA.fullmatch(value) else None
    if (not all(result[key] for key in ("event_base", "event_head", "event_merge"))
            or len(set(fields)) != 3 or "0" * 40 in fields):
        return result
    try:
        tip = git("rev-parse", "--verify", "HEAD").decode("ascii").strip()
        parents = git("rev-list", "--parents", "-n1", "HEAD").decode("ascii").split()
    except (OSError, subprocess.CalledProcessError, UnicodeError):
        result["reason"] = "missing-checkout"
        return result
    if (len(parents) != 3 or parents[0] != tip or len(set(parents)) != 3
            or not all(SHA.fullmatch(s) for s in parents)):
        result["reason"] = "missing-ordered-merge-parents"
        return result
    result.update(checkout_sha=tip, actual_base=parents[1], actual_head=parents[2])
    if tip != merge or parents[2] != head:
        result["reason"] = "checkout-or-pr-head-mismatch"
    elif parents[1] == base:
        result.update(status="MATCH", reason="exact-frozen-event-subject")
    else:
        chain = main_history()
        if chain:
            result["observed_main"] = chain[0]
        if base in chain and parents[1] in chain:
            result.update(status="SUPERSEDED", reason="verified-base-drift")
        else:
            result["reason"] = "unproven-base-mismatch"
    return result


def report_subject():
    result = verify_subject(os.environ.get("BASE_SHA", ""), os.environ.get("HEAD_SHA", ""),
                            os.environ.get("GITHUB_SHA", ""))
    status = result["status"]
    Path(os.environ["SUBJECT_OUTPUT"]).write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as out:
        out.write("status=" + status + "\n")
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as out:
        out.write("## Frozen event identity: " + status + "\n\n")
        out.write("This identity job executes no product checks. NOT_RUN; not merge evidence.\n\n")
        out.write("\n".join(f"- {k}: `{v}`" for k, v in result.items()) + "\n")
    if status == "UNVERIFIABLE":
        print("::error::Scope identity unverifiable: " + result["reason"])
        return 1
    if status == "SUPERSEDED":
        print("::notice::Verified base drift; scope plan is NOT_RUN. Test a fresh event before merging.")
    return 0


def candidate(base, head, merge):
    subjects = (base, head, merge)
    if any(not SHA.fullmatch(sha) for sha in subjects):
        raise ValueError("missing or invalid event SHA")
    if git("rev-parse", "--verify", "HEAD").strip().decode("ascii") != merge:
        raise ValueError("checkout differs from event merge candidate")
    # rev-list sees the raw ordered base/head parents when checkout fetch-depth >= 2.
    actual = git("rev-list", "--parents", "-n1", merge).decode("ascii").split()
    if actual != [merge, base, head]:
        raise ValueError("merge parents do not match event base and head")
    # Compare the tree actually tested to its base, including both sides of renames.
    # NUL separation treats spaces/newlines/non-ASCII as filename data.
    raw = git("diff", "--no-ext-diff", "--no-renames", "--name-only", "-z", base, merge, "--")
    if raw and not raw.endswith(b"\0"):
        raise ValueError("invalid changed-path list")
    return [os.fsdecode(p) for p in raw.split(b"\0") if p]


def manifest(base, head, merge, paths):
    reasons, suites = scope(paths)
    return {
        "schema_version": 1,
        "mode": "advisory",
        "subject": {"base_sha": base, "head_sha": head, "merge_sha": merge},
        "changed_paths_count": len(paths),
        "selection_reasons": reasons,
        "planned_suites": [{"suite": s, "status": "NOT_RUN"} for s in suites],
    }


def main():
    base, head, merge = (os.environ[k] for k in ("BASE_SHA", "HEAD_SHA", "GITHUB_SHA"))
    result = manifest(base, head, merge, candidate(base, head, merge))
    result["observed_host_checks"] = {
        name: "PASS" if os.environ.get(var) == "success" else "NOT_VERIFIED"
        for name, var in (("diff-whitespace", "WHITESPACE_OUTCOME"), ("markdown-relative-links", "LINKS_OUTCOME"),
                          ("classifier-and-policy-selftests", "SELFTEST_OUTCOME"))
    }
    Path(os.environ["SCOPE_OUTPUT"]).write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    # No PR-authored filenames, titles, refs, or messages in Markdown/shell commands.
    lines = ["## CI 2.0 / advisory scope（仅计划）", "",
             "完整产品检查均为 **NOT_RUN**；本 job 单独验证的轻量项目见下。",
             "", f"- base: `{base}`", f"- PR head: `{head}`", f"- tested merge: `{merge}`",
             f"- paths: {result['changed_paths_count']}; reason: " + ", ".join(result["selection_reasons"]),
             "", "Host-only: " + ", ".join(f"{k}={v}" for k, v in result["observed_host_checks"].items()),
             "", "| Planned suite | Here |", "| --- | --- |"]
    lines.extend("| " + s["suite"] + " | NOT_RUN |" for s in result["planned_suites"])
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as out:
        out.write("\n".join(lines) + "\n")


if __name__ == "__main__":
    if sys.argv[1:] == ["--check-subject"]:
        raise SystemExit(report_subject())
    main()
