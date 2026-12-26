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
           "short-video-legacy", "visual-contract-selftest", "watch-video-picker")
TARGET_DOMAINS = {
    "search": {"SearchFragment.java", "SearchArticleFragment.java", "SearchBangumiFragment.java",
               "SearchMovieFragment.java", "SearchUserFragment.java", "SearchLiveFragment.java",
               "SearchVideoFragment.java"},
    "reply": {"ReplyInfoActivity.java", "ReplyFragment.java", "WriteReplyActivity.java"},
}
ACTIONS = {"opened", "reopened", "synchronize", "ready_for_review", "converted_to_draft"}


def policy(paths, internal, draft):
    reasons, suites = plan.scope(paths)
    only_docs = bool(paths) and all(p.lower().endswith(".md") and
                                    (p.startswith("docs/") or p in {"readme.md", "README.md"})
                                    and p != "docs/ci-visual-contract.md" for p in paths)
    # Only exact audited leaves in one domain. New classes, mixed changes,
    # shared dependencies and unknown paths expand conservatively.
    scopes = [{domain for domain, leaves in TARGET_DOMAINS.items()
               if p in {plan.ACTIVITY + domain + "/" + leaf for leaf in leaves}} for p in paths]
    content = bool(scopes) and bool(set.intersection(*scopes))
    risk = "LIGHT" if internal and only_docs else "TARGETED" if internal and content else "FULL"
    return {"risk": risk, "reasons": reasons, "scope": suites,
            "preflight": "LIGHT_ONLY_PROPOSAL" if internal and draft and risk != "FULL" else "CANDIDATE",
            "l1_every_pr": sorted(plan.L1),
            "standard_profiles": [] if risk == "LIGHT" else list(DEVICES[:2] if risk == "TARGETED" else DEVICES),
            "specialized_workflows": ["legacy-resource-compat"] if risk == "TARGETED" else list(SPECIAL) if risk == "FULL" else [],
            "max_preflight_candidates": 3, "max_final_merges": 1,
            "suppress_jobs": False, "merge_authorized": False}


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
    if (type(event.get("number")) is not int or event["number"] <= 0
            or pr.get("number") != event["number"] or pr.get("state") != "open"
            or pr["base"]["ref"] != "main" or pr["base"]["repo"]["full_name"] != repository
            or type(pr.get("draft")) is not bool or not pr["head"]["repo"]["full_name"]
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
    result = policy(paths, pr["head"]["repo"]["full_name"] == repository, pr["draft"])
    if result["risk"] == "TARGETED":
        # These exact ASCII paths are allowlisted, but even a known basename
        # added or removed is an unknown structural change.
        def names(rev):
            return set(plan.git("--literal-pathspecs", "ls-tree", "-rz", "--name-only",
                                rev, "--", *paths).split(b"\0"))
        old, new = names(base), names(merge)
        if any(os.fsencode(p) not in old or os.fsencode(p) not in new for p in paths):
            result = policy(paths, False, pr["draft"])
            result["reasons"] = sorted(set(result["reasons"]) | {"added-or-deleted-code"})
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
        if "pull_request" not in triggers:
            continue
        if (ident == "watch-acceptance.yml" and filename not in paths
                and pr["head"].get("ref") != "audit/watch-acceptance-e95b651"):
            continue  # Historical branch-only job, not real unrelated coverage.
        cfg = triggers.get("pull_request") or {}
        patterns = cfg.get("paths", []) if isinstance(cfg, dict) else []
        if (result["risk"] == "FULL" or not patterns or not isinstance(patterns, list) or
                any(not isinstance(p, str) or any(c in p for c in "!+?[]{}\\") for p in patterns) or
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
                  candidate={"pr":event["number"], "repository":repository, "base":base,
                             "head":head, "merge":merge, "tree":tree},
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
