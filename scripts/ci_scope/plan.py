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
GOVERNANCE_BASENAMES = frozenset({"agents.md", "contributing.md", "design.md", "codenames.md"})

# Planning-only mapping of every scope to expected workflows, lanes, receipts and
# automation status. Every entry carries execution_status="NOT_RUN" and never
# represents an executed or passing test result.
SCOPE_EVIDENCE = {
    "repo-config-security": {
        "execution_status": "NOT_RUN",
        "automation_status": "PLANNED_AUTOMATED_PARTIAL",
        "workflows": ["ci.yml", "ci-scope-advisory.yml"],
        "lanes": ["checks", "scope"],
        "required_receipts": ["check-repo.sh", "validate-ci.sh", "check-tests.sh", "check-links.sh",
                              "test_ci_stopgap_contract.py", "test_release_lookup.py"],
    },
    "debug-build": {
        "execution_status": "NOT_RUN",
        "automation_status": "PLANNED_AUTOMATED_PARTIAL",
        "workflows": ["ci.yml"],
        "lanes": ["build"],
        "required_receipts": ["Re-BiliTerminal-debug", "ci-debug-subject.json", "verify-ijk-package.py"],
    },
    "android-lint-api": {
        "execution_status": "NOT_RUN",
        "automation_status": "UNAUTOMATED_MANUAL_REQUIRED",
        "workflows": ["ci.yml"],
        "lanes": ["unit-test (LegacyApiGuardTest only; lintDebug not executed)"],
        "required_receipts": ["LegacyApiGuardTest", "lintDebug-report (not automated)"],
    },
    "jvm": {
        "execution_status": "NOT_RUN",
        "automation_status": "PLANNED_AUTOMATED_PARTIAL",
        "workflows": ["ci.yml"],
        "lanes": ["unit-test"],
        "required_receipts": ["unit-test-results", "TEST-*.xml"],
    },
    "site-checks": {
        "execution_status": "NOT_RUN",
        "automation_status": "PLANNED_METADATA_ONLY",
        "workflows": ["ci.yml"],
        "lanes": ["checks (site scripts)", "manual/release deploy-site & pages-deploy"],
        "required_receipts": ["check-links.sh", "scripts/site/assemble.sh", "node scripts/test-console.mjs (not wired on PR)"],
    },
    "content-browsing": {
        "execution_status": "NOT_RUN",
        "automation_status": "PLANNED_AUTOMATED_PARTIAL",
        "workflows": ["ci.yml", "recommend-card-layout.yml", "myspace-kitkat.yml", "kitkat-pull-refresh.yml"],
        "lanes": ["round-watch", "small-phone", "recommend-api19-square", "recommend-api30-round", "myspace-kitkat"],
        "required_receipts": ["ui-report-* (status.json + method-contract.json + TEST-ui-smoke.xml)",
                              "recommend-cards-api*", "ci_pair binding"],
    },
    "social-reply": {
        "execution_status": "NOT_RUN",
        "automation_status": "PLANNED_AUTOMATED_PARTIAL",
        "workflows": ["ci.yml", "legacy-resource-compat.yml"],
        "lanes": ["round-watch", "small-phone", "square-watch", "standard-phone", "legacy-api19/21/28"],
        "required_receipts": ["ui-report-*", "legacy-resources terminal transcripts"],
    },
    "account-session": {
        "execution_status": "NOT_RUN",
        "automation_status": "PLANNED_AUTOMATED_PARTIAL",
        "workflows": ["ci.yml", "legacy-resource-compat.yml"],
        "lanes": ["unit-test", "round-watch", "small-phone", "legacy-api19/21/28"],
        "required_receipts": ["unit-test-results", "ui-report-*", "HiwearAccount/ProfileLogin receipts"],
    },
    "settings-migration": {
        "execution_status": "NOT_RUN",
        "automation_status": "PLANNED_AUTOMATED_PARTIAL",
        "workflows": ["settings-acceptance.yml"],
        "lanes": ["settings-19-legacy-square", "settings-21-phone", "settings-28-round", "settings-30-square"],
        "required_receipts": ["settings-pair-binding.json", "settings-pair-apk-sha256.txt",
                              "settings-evidence/results.txt", "settings-evidence/diff/summary.json"],
    },
    "watch-ui": {
        "execution_status": "NOT_RUN",
        "automation_status": "PLANNED_AUTOMATED_PARTIAL",
        "workflows": ["ci.yml", "watch-video-picker.yml", "legacy-resource-compat.yml"],
        "lanes": ["round-watch", "square-watch", "watch-video-picker"],
        "required_receipts": ["ui-report-round-watch-*", "ui-report-square-watch-*",
                              "method-contract.json", "emulator-preflight-*.json"],
    },
    "visual-regression": {
        "execution_status": "NOT_RUN",
        "automation_status": "PLANNED_AUTOMATED_PARTIAL",
        "workflows": ["ci.yml", "visual-contract-selftest.yml", "settings-acceptance.yml", "recommend-card-layout.yml"],
        "lanes": ["round-watch", "square-watch", "small-phone", "standard-phone", "visual-contract-selftest"],
        "required_receipts": ["ui-report-* screenshots + status.json", "settings-evidence/diff/summary.json",
                              "recommend-evidence/*"],
    },
    "player-media": {
        "execution_status": "NOT_RUN",
        "automation_status": "PLANNED_AUTOMATED_PARTIAL",
        "workflows": ["ci.yml", "indexed-dash-compat.yml", "short-video-legacy.yml", "animeko-playback-acceptance.yml"],
        "lanes": ["round-watch", "small-phone", "indexed-dash-api19/21/28", "short-video-api19/21/28", "animeko"],
        "required_receipts": ["DASH AU/CORE terminal receipts", "short-video pair + terminal transcripts",
                              "verify-ijk-package.py", "ui-report-*"],
    },
    "cache-resume": {
        "execution_status": "NOT_RUN",
        "automation_status": "PLANNED_AUTOMATED_PARTIAL",
        "workflows": ["ci.yml", "indexed-dash-compat.yml", "short-video-legacy.yml"],
        "lanes": ["cache-pilot (API26)", "indexed-dash-api19/21/28", "short-video-api19/21/28"],
        "required_receipts": ["cache-pilot verdict (270MiB PREFIX_ONLY + normal-resume + dash-cache)",
                              "ci-debug-subject.json"],
    },
    "live-routes": {
        "execution_status": "NOT_RUN",
        "automation_status": "UNAUTOMATED_MANUAL_REQUIRED",
        "workflows": ["ci.yml", "legacy-resource-compat.yml"],
        "lanes": ["unit-test", "manual/device live-recovery-qa"],
        "required_receipts": ["unit-test-results", "manual live relay/resync verification (not automated)"],
    },
    "bangumi-sources": {
        "execution_status": "NOT_RUN",
        "automation_status": "PLANNED_AUTOMATED_PARTIAL",
        "workflows": ["animeko-playback-acceptance.yml", "ci.yml"],
        "lanes": ["unit-test", "animeko-playback-acceptance"],
        "required_receipts": ["unit-test-results", "animeko playback acceptance receipt"],
    },
    "compat-matrix": {
        "execution_status": "NOT_RUN",
        "automation_status": "PLANNED_AUTOMATED_PARTIAL",
        "workflows": ["ci.yml", "legacy-resource-compat.yml", "indexed-dash-compat.yml",
                      "short-video-legacy.yml", "settings-acceptance.yml", "recommend-card-layout.yml"],
        "lanes": ["round-watch (API30)", "square-watch (API30)", "small-phone (API26)",
                  "standard-phone (API29)", "API19/21/28 legacy & DASH/short-video"],
        "required_receipts": ["4-device ui-report-*", "emulator-preflight-*.json", "API19/21/28 transcripts"],
    },
    "player-performance": {
        "execution_status": "NOT_RUN",
        "automation_status": "UNAUTOMATED_MANUAL_REQUIRED",
        "workflows": ["ci.yml", "indexed-dash-compat.yml"],
        "lanes": ["manual/device perf benchmark (shadow only)"],
        "required_receipts": ["bounded startup/frame/audio-clock timings (manual review required)"],
    },
    "unsigned-release": {
        "execution_status": "NOT_RUN",
        "automation_status": "UNAUTOMATED_MANUAL_REQUIRED",
        "workflows": ["ci.yml"],
        "lanes": ["manual/RC unsigned assembleRelease + resource smoke (not run on ordinary PR)"],
        "required_receipts": ["unsigned APK SHA256", "aapt2 tutorial resource smoke (>=6)",
                              "verify-ijk-package.py armeabi-v7a"],
    },
}

_MEDIA_PREFIXES = (
    "ijkplayer-java/", APP + "service/dash/", ACTIVITY + "player/", ACTIVITY + "music/",
    ACTIVITY + "video/shortvideo/", ACTIVITY + "video/local/", ACTIVITY + "live/",
    APP + "util/audio/", "scripts/dash-core-qa/", "scripts/ijk-api19/", "scripts/live-recovery-qa/",
)
_MEDIA_FILES = {
    APP + "service/DashPlaybackProxy.java", APP + "service/DashQueueTransfer.java",
    APP + "service/AudioPlayerService.java", APP + "service/AudioAbLoop.java",
    APP + "service/LatestAudioWork.java", APP + "api/PlayerApi.java",
    APP + "api/ShortVideoFeedApi.java", APP + "util/IjkBackend.java",
    APP + "util/RoundPlayerUi.java", APP + "util/AudioTrackPicker.java",
    APP + "util/AudioProgressStore.java",
}
_CACHE_PREFIXES = (
    APP + "helper/sql/", APP + "service/Download", APP + "service/AudioCache",
    APP + "util/AudioCache", APP + "util/Download",
)
_CACHE_FILES = {
    APP + "service/AuCachePolicy.java", APP + "helper/CustomGlideModule.java",
    ACTIVITY + "DownloadActivity.java", APP + "util/CompletedDownload.java",
    APP + "util/GlideImageCacheCleaner.java", APP + "util/GlideUtil.java",
    APP + "util/ImageCacheBudget.java",
}
_SHARED_FILES = {
    "settings.gradle", "settings.gradle.kts", "gradlew", "gradlew.bat", "gradle.properties",
    "app/proguard-rules.pro", "app/src/main/AndroidManifest.xml",
    "app/src/debug/AndroidManifest.xml", "app/src/androidTest/AndroidManifest.xml",
    APP + "BiliTerminal.java", APP + "ErrorCatch.java",
    ACTIVITY + "reply/ReplyFragment.java",
}
_SHARED_PREFIXES = (
    "gradle/", "DanmakuFlameMaster/", "brotlij/", "app/src/main/res/",
    "app/src/main/cpp/", "app/src/main/jniLibs/", "app/src/debug/", "app/libs/",
    APP + "util/", APP + "ui/", APP + "adapter/", ACTIVITY + "base/",
)


def is_canonical_path(path):
    """Accept only clean relative POSIX paths; fail closed on traversal or control chars."""
    if not isinstance(path, str) or not path or len(path) > 4096:
        return False
    if path.startswith("/") or path.endswith("/") or "\\" in path:
        return False
    if any(ord(c) < 32 or ord(c) == 127 for c in path):
        return False
    parts = path.split("/")
    return all(part and part not in {".", ".."} for part in parts)


def is_governance_path(path):
    """Governance/CI contract files always override directory and Markdown narrowing."""
    if not is_canonical_path(path):
        return False
    lower = path.lower()
    base = lower.rsplit("/", 1)[-1]
    return (lower == "docs/ci-visual-contract.md"
            or lower.startswith("docs/development/")
            or base in GOVERNANCE_BASENAMES
            or path.startswith((".github/", ".codebuddy/",
                                "scripts/ci_scope/", "scripts/ci_verdict/",
                                "scripts/ci_release_guard/")))


def is_plain_doc_path(path):
    """Ordinary Markdown only; governance and non-canonical paths are excluded."""
    if not is_canonical_path(path) or is_governance_path(path):
        return False
    return (path.startswith("docs/") or path in {"readme.md", "README.md"}) and path.lower().endswith(".md")


def path_scope(path):
    if not is_canonical_path(path):
        return "ambiguous-path", ALL
    if is_governance_path(path):
        return "ci-or-governance", ALL
    # Only narrow well-understood paths. Watch fixtures are not equivalent to devices.
    if path.startswith(("site/", "netlify/", "scripts/site/")) or path == "netlify.toml":
        return "site", {"site-checks"}
    if is_plain_doc_path(path):
        return "documentation", set()
    if (path.startswith(_MEDIA_PREFIXES) or path in _MEDIA_FILES
            or path.startswith((APP + "util/Dash", APP + "util/Player", APP + "api/Audio"))):
        return "media", MEDIA
    if path.startswith(_CACHE_PREFIXES) or path in _CACHE_FILES:
        return "cache-download", ALL
    if path in _SHARED_FILES:
        return "shared", ALL
    if path.startswith((ACTIVITY + "reply/", ACTIVITY + "dynamic/", ACTIVITY + "message/")):
        return "social", UI | {"social-reply", "account-session", "content-browsing"}
    if path.startswith((APP + "source/", ACTIVITY + "source/", "scripts/animeko-qa/")):
        return "bangumi", MEDIA | {"bangumi-sources"}
    if path.startswith((ACTIVITY + "settings/",)):
        # Settings affect consumers all over the application, not just the layout.
        return "settings-and-consumers", ALL
    if path.startswith((ACTIVITY + "search/", ACTIVITY + "article/")):
        return "content", UI | {"content-browsing", "social-reply"}
    if path.startswith(_SHARED_PREFIXES) or path.endswith((".gradle", ".gradle.kts")):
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


def evidence_for(suites):
    return {s: SCOPE_EVIDENCE[s] for s in suites}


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
        "advisory_domain_evidence": evidence_for(suites),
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
