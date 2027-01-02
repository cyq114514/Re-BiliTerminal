"""Exact isolated sort diagnostic subject; never a Standard identity."""
import json
import os
import re
import sys

REPO = "cyq114514/Re-BiliTerminal"
HEAD = "ci/round-sort-repro-r4-20270102"
EXPECTED = {
    "GITHUB_ACTIONS": "true", "RUNNER_ENVIRONMENT": "github-hosted",
    "GITHUB_JOB": "sort-repro", "GITHUB_EVENT_NAME": "pull_request",
    "GITHUB_REPOSITORY": REPO, "GITHUB_HEAD_REF": HEAD, "GITHUB_BASE_REF": "main",
    "UI_DEVICE_ID": "round-watch", "UI_API": "30", "UI_ARCH": "x86",
    "UI_TARGET": "android-wear", "UI_PROFILE": "wearos_small_round",
    "UI_AVD": "round-watch", "UI_ROUND": "1", "UI_SHAPE": "round",
    "CI_EXPECTED_API": "30", "CI_EXPECTED_ABI": "x86",
    "CI_EXPECTED_SERIAL": "emulator-5554",
}


def valid(env, event):
    if any(env.get(k) != v for k, v in EXPECTED.items()):
        return False
    ref = env.get("GITHUB_REF", "")
    match = re.fullmatch(r"refs/pull/([1-9][0-9]*)/merge", ref)
    if not match or env.get("GITHUB_WORKFLOW_REF") != REPO + "/.github/workflows/round-sort-repro.yml@" + ref:
        return False
    try:
        pr, repo = event["pull_request"], event["repository"]
        head, base = pr["head"], pr["base"]
        repo_id = repo["id"]
        return (event["action"] in ("opened", "reopened", "synchronize")
                and type(event["number"]) is int and event["number"] == int(match[1])
                and type(pr["number"]) is int and pr["number"] == event["number"]
                and pr["state"] == "open" and head["ref"] == HEAD and base["ref"] == "main"
                and type(repo_id) is int and repo_id > 0
                and all(type(r["id"]) is int and r["id"] == repo_id and r["full_name"] == REPO
                        for r in (repo, head["repo"], base["repo"])))
    except (KeyError, TypeError, ValueError, AttributeError):
        return False


def unique(pairs):
    obj = dict(pairs)
    if len(obj) != len(pairs):
        raise ValueError("duplicate event field")
    return obj


if __name__ == "__main__":
    try:
        with open(os.environ["GITHUB_EVENT_PATH"], "rb") as src:
            raw = src.read((2 << 20) + 1)
        if len(raw) > 2 << 20:
            raise ValueError("event size")
        if valid(os.environ, json.loads(raw, object_pairs_hook=unique)):
            raise SystemExit(0)
    except (KeyError, OSError, UnicodeError, ValueError):
        pass
    print("SORT_REPRO_SUBJECT_UNVERIFIED", file=sys.stderr)
    raise SystemExit(2)
