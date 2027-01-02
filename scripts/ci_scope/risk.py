"""Frozen-candidate shadow scheduler. Never changes dispatch, never a merge gate."""
import fnmatch
import json
import os
from pathlib import Path
import re
import subprocess
import sys

import plan
import yaml  # Already used by validate-ci.sh; no YAML constructors.
sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "ui"))
import cache_pilot

DEVICES = ("round-watch", "small-phone", "square-watch", "standard-phone")
SPECIAL = ("animeko-playback-acceptance", "indexed-dash-compat", "kitkat-pull-refresh",
           "legacy-resource-compat", "myspace-kitkat", "recommend-card-layout",
           "settings-acceptance", "short-video-legacy", "visual-contract-selftest",
           "watch-video-picker")
# Only verified single-domain leaf fragments with no cross-domain embedding or
# 4-profile androidTest contracts. SearchFragment (base class), SearchMovieFragment
# (4-profile P2LifecycleDeviceTest), SearchVideoFragment (WatchVisualAuditDeviceTest),
# and reply/* (UiSmokeTest on all 4 profiles + ShortVideo/VideoInfo/DynamicInfo/BaseActivity
# + RotaryScrollHelper) intentionally expand to FULL.
TARGET_DOMAINS = {
    "search": {"SearchArticleFragment.java", "SearchBangumiFragment.java",
               "SearchLiveFragment.java", "SearchUserFragment.java"},
}
ACTIONS = {"opened", "reopened", "synchronize", "ready_for_review", "converted_to_draft"}
_LS_TREE_MODE = re.compile(rb"[0-7]{6}\Z")
_LS_TREE_OID = re.compile(rb"[0-9a-f]{40}\Z")
_LS_TREE_TYPES = frozenset({b"blob", b"tree", b"commit"})


def policy(paths, internal, draft):
    reasons, domain_suites = plan.scope(paths)
    all_suites = set(domain_suites) == plan.ALL
    canonical = bool(paths) and all(plan.is_canonical_path(p) for p in paths)
    # Single source of truth with plan.py: any ALL plan (including governance,
    # ambiguous, unknown or empty diffs) can never narrow to LIGHT or TARGETED.
    only_docs = (canonical and not all_suites
                 and reasons == ["documentation"]
                 and all(plan.is_plain_doc_path(p) for p in paths))
    # Only exact audited leaves in one domain. New classes, mixed changes,
    # shared dependencies and unknown or ambiguous paths expand conservatively.
    scopes = ([{domain for domain, leaves in TARGET_DOMAINS.items()
                if p in {plan.ACTIVITY + domain + "/" + leaf for leaf in leaves}} for p in paths]
              if canonical and not all_suites else [])
    content = bool(scopes) and bool(set.intersection(*scopes))
    risk = "LIGHT" if internal and only_docs else "TARGETED" if internal and content else "FULL"
    # Distinguish advisory domain scope/evidence from final required scope/evidence:
    # any FULL policy requires the complete ALL (18/18) scope so future Verdict
    # gates cannot observe a FULL decision with partial required_evidence.
    required_suites = sorted(plan.ALL) if risk == "FULL" else list(domain_suites)
    return {"risk": risk, "reasons": reasons, "scope": required_suites,
            "advisory_domain_scope": list(domain_suites),
            "advisory_domain_evidence": plan.evidence_for(domain_suites),
            "required_evidence": plan.evidence_for(required_suites),
            "preflight": "LIGHT_ONLY_PROPOSAL" if internal and draft and risk != "FULL" else "CANDIDATE",
            "l1_every_pr": sorted(plan.L1),
            "standard_profiles": [] if risk == "LIGHT" else list(DEVICES[:2] if risk == "TARGETED" else DEVICES),
            "specialized_workflows": ["legacy-resource-compat"] if risk == "TARGETED" else list(SPECIAL) if risk == "FULL" else [],
            "max_preflight_candidates": 3, "max_final_merges": 1,
            "suppress_jobs": False, "merge_authorized": False}


def tree_entries(rev, paths):
    """Return {path_bytes: (mode, obj_type)} for exact paths in rev; fail closed on any malformed output."""
    if not isinstance(rev, str) or not plan.SHA.fullmatch(rev) or rev == "0" * 40:
        raise ValueError("invalid ls-tree revision")
    if not paths:
        return {}
    expected = {os.fsencode(p) for p in paths}
    if any(not p for p in expected):
        raise ValueError("empty ls-tree path request")
    raw = plan.git("--literal-pathspecs", "ls-tree", "-rz", rev, "--", *paths)
    if not raw:
        return {}
    if not raw.endswith(b"\0"):
        raise ValueError("ls-tree output missing trailing NUL")
    entries = {}
    for record in raw[:-1].split(b"\0"):
        if not record:
            raise ValueError("empty ls-tree record")
        meta, sep, name = record.partition(b"\t")
        if not sep or not name:
            raise ValueError("malformed ls-tree entry")
        if name not in expected:
            raise ValueError("unexpected ls-tree path")
        if name in entries:
            raise ValueError("duplicate ls-tree path")
        parts = meta.split(b" ")
        if len(parts) != 3:
            raise ValueError("malformed ls-tree metadata")
        mode, obj_type, oid = parts
        if not _LS_TREE_MODE.fullmatch(mode):
            raise ValueError("invalid ls-tree mode")
        if obj_type not in _LS_TREE_TYPES:
            raise ValueError("invalid ls-tree object type")
        if not _LS_TREE_OID.fullmatch(oid) or oid == b"0" * 40:
            raise ValueError("invalid ls-tree object id")
        entries[name] = (mode, obj_type)
    return entries


def rename_or_typechange_reasons(base, merge):
    """Detect renames, copies, or non-regular file typechanges via git diff -M."""
    raw = plan.git("diff", "--no-ext-diff", "--name-status", "-z", "-M", base, merge, "--")
    if not raw:
        return set()
    if not raw.endswith(b"\0"):
        raise ValueError("malformed diff name-status output")
    tokens = raw[:-1].split(b"\0")
    extra = set()
    idx = 0
    while idx < len(tokens):
        code = tokens[idx].decode("ascii", errors="strict")
        if re.fullmatch(r"[RC][0-9]*", code):
            if idx + 2 >= len(tokens) or not tokens[idx + 1] or not tokens[idx + 2]:
                raise ValueError("truncated rename/copy diff record")
            extra.add("renamed-or-copied-path")
            idx += 3
        elif code in ("A", "M", "D"):
            if idx + 1 >= len(tokens) or not tokens[idx + 1]:
                raise ValueError("truncated diff status record")
            idx += 2
        elif code == "T":
            if idx + 1 >= len(tokens) or not tokens[idx + 1]:
                raise ValueError("truncated typechange diff record")
            extra.add("non-regular-file-mode")
            idx += 2
        else:
            raise ValueError("unrecognized diff status")
    return extra


def pattern_unparseable(pat):
    if not isinstance(pat, str) or not pat or pat != pat.strip():
        return True
    if pat.startswith("/") or pat.endswith("/") or any(c in pat for c in "!+?[]{}\\"):
        return True
    if any(ord(c) < 32 or ord(c) == 127 for c in pat):
        return True
    return any(seg in {"", ".", ".."} for seg in pat.split("/"))


def workflow_inventory(sha):
    names = set()
    for raw in plan.git("ls-tree", "-rz", "--name-only", sha, "--", ".github/workflows").split(b"\0"):
        if raw.endswith((b".yml", b".yaml")):
            name = os.fsdecode(raw)
            if not re.fullmatch(r"\.github/workflows/[A-Za-z0-9_-]+\.ya?ml", name):
                raise ValueError("unrecognized workflow filename")
            names.add(name)
    return names


def from_event(event, merge, repository):
    if (event.get("action") not in ACTIONS or event.get("repository", {}).get("full_name") != repository
            or not repository):
        raise ValueError("unrecognized PR action/repository")
    pr = event["pull_request"]
    base_repo = pr.get("base", {}).get("repo")
    head_repo = pr.get("head", {}).get("repo")
    if (type(event.get("number")) is not int or event["number"] <= 0
            or pr.get("number") != event["number"] or pr.get("state") != "open"
            or pr["base"]["ref"] != "main"
            or not isinstance(base_repo, dict) or base_repo.get("full_name") != repository
            or type(pr.get("draft")) is not bool
            or not isinstance(head_repo, dict) or not head_repo.get("full_name")
            or event["action"] == "ready_for_review" and pr["draft"]
            or event["action"] == "converted_to_draft" and not pr["draft"]):
        raise ValueError("invalid PR identity, base or draft transition")
    base, head = pr["base"]["sha"], pr["head"]["sha"]
    if (any(not isinstance(x, str) or not plan.SHA.fullmatch(x) or x == "0" * 40 for x in (base, head, merge))
            or len({base, head, merge}) != 3):
        raise ValueError("invalid commit identity")
    paths = plan.candidate(base, head, merge)
    tree = plan.git("rev-parse", "--verify", "HEAD^{tree}").decode("ascii").strip()
    if not plan.SHA.fullmatch(tree):
        raise ValueError("invalid checkout tree")
    internal = head_repo["full_name"] == repository
    result = policy(paths, internal, pr["draft"])
    regular = (b"100644", b"blob")
    conservative_tags = set()
    if not internal:
        conservative_tags.add("external-fork-pr")
    commits = pr.get("commits")
    if "commits" not in pr or commits is None:
        if result["risk"] != "FULL":
            conservative_tags.add("unverified-commit-count")
    elif type(commits) is not int or commits != 1:
        conservative_tags.add("multi-commit-pr")
    changed_files = pr.get("changed_files")
    if "changed_files" not in pr or changed_files is None:
        if result["risk"] != "FULL":
            conservative_tags.add("unverified-changed-files-count")
    elif type(changed_files) is not int or changed_files != len(paths):
        conservative_tags.add("changed-files-count-mismatch")
    if result["risk"] != "FULL":
        conservative_tags.update(rename_or_typechange_reasons(base, merge))
    if result["risk"] == "TARGETED":
        # These exact ASCII paths are allowlisted, but additions, deletions,
        # renames or non-regular modes (e.g. symlinks) are structural changes.
        old, new = tree_entries(base, paths), tree_entries(merge, paths)
        missing = any(os.fsencode(p) not in old or os.fsencode(p) not in new for p in paths)
        bad_mode = any(old.get(os.fsencode(p)) != regular or new.get(os.fsencode(p)) != regular for p in paths)
        if missing:
            conservative_tags.add("added-or-deleted-code")
        elif bad_mode:
            conservative_tags.add("non-regular-file-mode")
    elif result["risk"] == "LIGHT":
        # Plain docs shortcut requires regular 100644 blobs without deletions, renames or mode changes.
        old, new = tree_entries(base, paths), tree_entries(merge, paths)
        if any(os.fsencode(p) not in new or new[os.fsencode(p)] != regular
               or (os.fsencode(p) in old and old[os.fsencode(p)] != regular) for p in paths):
            conservative_tags.add("deleted-or-non-regular-doc")
    if conservative_tags and result["risk"] != "FULL":
        result = policy(paths, False, pr["draft"])
    if conservative_tags:
        result["reasons"] = sorted(set(result["reasons"]) | conservative_tags)
    dedicated = set(result["specialized_workflows"])
    before, after = workflow_inventory(base), workflow_inventory(merge)
    retired = before - after
    result["retired_workflows_review_required"] = sorted(Path(p).name for p in retired)
    # Preserve requirements from deleted/retargeted base definitions as well.
    versions = [(merge, p) for p in sorted(after)] + [(base, p) for p in sorted(before) if p in retired or p in paths]
    for revision, filename in versions:
        if filename in (".github/workflows/ci.yml", ".github/workflows/ci-scope-advisory.yml"):
            continue
        raw = plan.git("show", revision + ":" + filename)
        if len(raw) > (512 << 10):
            raise ValueError("workflow too large to classify")
        spec = yaml.load(raw, Loader=yaml.BaseLoader)
        triggers = spec.get("on") if isinstance(spec, dict) else None
        ident = Path(filename).name
        if not isinstance(triggers, dict):
            dedicated.add(ident)
            continue
        if "pull_request_target" in triggers:
            dedicated.add(ident)
            if "pull_request" not in triggers:
                continue
        if "pull_request" not in triggers:
            continue
        if (ident == "watch-acceptance.yml" and filename not in paths
                and pr["head"].get("ref") != "audit/watch-acceptance-e95b651"):
            continue  # Historical branch-only job, not real unrelated coverage.
        cfg = triggers.get("pull_request") or {}
        has_ignore = isinstance(cfg, dict) and "paths-ignore" in cfg
        patterns = cfg.get("paths", []) if isinstance(cfg, dict) else []
        if (result["risk"] == "FULL" or has_ignore or not patterns or not isinstance(patterns, list) or
                any(pattern_unparseable(pat) for pat in patterns) or
                any(fnmatch.fnmatchcase(p, pat) or fnmatch.fnmatchcase(p, pat.replace("**/", "*"))
                    for p in paths for pat in patterns)):
            dedicated.add(ident)
    result["specialized_workflows"] = sorted({w if w.endswith((".yml", ".yaml")) else w + ".yml" for w in dedicated})
    if b"[watch-regression]" in plan.git("show", "-s", "--format=%B", head).split():
        for lane in ("round-watch", "square-watch"):
            if lane not in result["standard_profiles"]:
                result["standard_profiles"].append(lane)
    result.update(schema=1, mode="SHADOW", event_action=event["action"],
                  cache_pilot_required=result["risk"] == "FULL" or cache_pilot.select(paths) == "SELECTED",
                  phase="DEVELOPMENT" if pr["draft"] else "FROZEN_REVIEW",
                  candidate={"pr": event["number"], "repository": repository, "base": base,
                             "head": head, "merge": merge, "tree": tree},
                  product_evidence="NOT_RUN", cost_saving_realized=0)
    return result


def main():
    with open(os.environ["GITHUB_EVENT_PATH"], encoding="utf-8") as source:
        result = from_event(json.load(source), os.environ["GITHUB_SHA"], os.environ["GITHUB_REPOSITORY"])
    Path(os.environ["RISK_OUTPUT"]).write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as out:
        print("## Scheduling shadow (no jobs suppressed; not merge evidence)", file=out)
        print(f"- {result['phase']} / {result['risk']} / {result['preflight']}", file=out)
        print("- L1: " + ", ".join(result["l1_every_pr"]), file=out)
        print("- Suggested final Standard devices: " + (", ".join(result["standard_profiles"]) or "none"), file=out)
        print("- Suggested dedicated workflows: " + (", ".join(result["specialized_workflows"]) or "none"), file=out)
        print("- This job executed no product tests. Original runs, including failures, are retained.", file=out)


if __name__ == "__main__":
    try:
        main()
    except (OSError, ValueError, KeyError, TypeError, RecursionError, subprocess.SubprocessError, yaml.YAMLError):
        raise SystemExit("Shadow plan unverifiable; no tests suppressed and no merge evidence.") from None
