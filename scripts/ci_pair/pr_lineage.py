"""Positive, bounded proof of an advanced PR base (never merge authorization)."""
import os
from pathlib import Path
import re
import subprocess

REPO = "cyq114514/Re-BiliTerminal"
REPO_ID = 1367321164
SHA = re.compile(r"[0-9a-f]{40}\Z")


def sha(value):
    return isinstance(value, str) and bool(SHA.fullmatch(value)) and value != "0" * 40


def require(condition):
    if not condition:
        raise ValueError("unverified stale PR merge identity")


def git(root, *args):
    return subprocess.check_output(["git", "--no-replace-objects", *args], cwd=root, stderr=subprocess.DEVNULL,
                                   timeout=5).decode("ascii").strip()


def clean_graph(root):
    """Reject local graph overrides, without editing refs, grafts or objects."""
    try:
        # An alternate replacement namespace or graft file is not part of the
        # fresh hosted checkout contract. Reject even if an override is inert.
        require("GIT_REPLACE_REF_BASE" not in os.environ and "GIT_GRAFT_FILE" not in os.environ)
        require(git(root, "for-each-ref", "--format=%(refname)", "refs/replace/") == "")
        grafts = Path(git(root, "rev-parse", "--git-path", "info/grafts"))
        require(str(grafts) != ".")
        if not grafts.is_absolute():
            grafts = Path(root) / grafts
        try:
            grafts.lstat()  # also rejects an empty file or dangling symlink
        except FileNotFoundError:
            pass
        else:
            require(False)
    except (OSError, subprocess.SubprocessError, UnicodeError, ValueError):
        raise ValueError("unverified local Git graph") from None


def raw_identity(root):
    clean_graph(root)
    tip = git(root, "rev-parse", "--verify", "HEAD")
    size = int(git(root, "cat-file", "-s", "HEAD"))
    require(0 < size <= 65536 and sha(tip))
    raw = subprocess.check_output(["git", "--no-replace-objects", "cat-file", "commit", "HEAD"], cwd=root,
                                  stderr=subprocess.DEVNULL, timeout=5)
    require(len(raw) == size and b"\n\n" in raw)
    headers = raw.split(b"\n\n", 1)[0].splitlines()
    trees = [line[5:].decode("ascii") for line in headers if line.startswith(b"tree ")]
    parents = [line[7:].decode("ascii") for line in headers if line.startswith(b"parent ")]
    require(len(trees) == 1 and all(sha(x) for x in trees))
    clean_graph(root)
    return tip, trees[0], parents


def main_history(root):
    # Same fail-closed bounded history method used by the cache/Scope pilot.
    # Public HTTPS origin only, no supplied auth token, no credential prompts,
    # no ref checkout and no writes to the remote. Worktree remains unchanged.
    clean_graph(root)
    subprocess.run(["git", "--no-replace-objects", "fetch", "--quiet", "--no-tags", "--no-recurse-submodules",
                    "--depth=64", "origin", "refs/heads/main"], cwd=root, check=True, timeout=20,
                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
                   env=dict(os.environ, GIT_TERMINAL_PROMPT="0"))
    clean_graph(root)
    history = git(root, "rev-list", "--first-parent", "--max-count=64", "FETCH_HEAD").split()
    clean_graph(root)
    return history


def verified_stale(root, env, event, merge, tree, parents):
    """Return only invariant lineage fields, independently proven in each job.

    Call only for base mismatch. Exact event receipts remain unchanged. A
    later main tip observed by a consumer can differ; only the positively
    proven ordering of the two bases is bound, and the tested merge is exact.
    """
    try:
        pr = event["pull_request"]
        base, head = pr["base"]["sha"], pr["head"]["sha"]
        num = event["number"]
        require(type(num) is int and num > 0 and type(pr["number"]) is int and pr["number"] == num)
        require(event.get("action") in ("opened", "reopened", "synchronize"))
        require(env.get("GITHUB_ACTIONS") == "true" and env.get("RUNNER_ENVIRONMENT") == "github-hosted"
                and env.get("GITHUB_EVENT_NAME") == "pull_request" and env.get("GITHUB_SERVER_URL") == "https://github.com"
                and env.get("GITHUB_REPOSITORY") == REPO and env.get("GITHUB_REPOSITORY_ID") == str(REPO_ID)
                and env.get("GITHUB_REF") == f"refs/pull/{num}/merge" and env.get("GITHUB_SHA") == merge)
        for repo in (event["repository"], pr["base"]["repo"]):
            require(repo["full_name"] == REPO and type(repo["id"]) is int and repo["id"] == REPO_ID)
        require(pr["base"]["ref"] == "main" and type(pr["head"]["repo"]["id"]) is int and pr["head"]["repo"]["id"] > 0)
        require(len(parents) == 2 and parents[1] == head and all(sha(s) for s in (merge, tree, base, head, *parents))
                and len({merge, base, head, parents[0]}) == 4)
        root = Path(root)
        identity = (merge, tree, list(parents))
        require(raw_identity(root) == identity)
        require(git(root, "remote", "get-url", "origin") in ("https://github.com/" + REPO, "https://github.com/" + REPO + ".git"))
        chain = main_history(root)
        require(0 < len(chain) <= 64 and len(set(chain)) == len(chain) and all(sha(x) for x in chain)
                and parents[0] in chain and base in chain and chain.index(parents[0]) < chain.index(base))
        require(raw_identity(root) == identity)
        return {"identity": "VERIFIED_STALE_BASE", "event_base": base, "actual_base": parents[0],
                "event_head": head, "tested_merge": merge, "merge_authorized": False}
    except (KeyError, TypeError, OSError, subprocess.SubprocessError, UnicodeError, ValueError):
        # No raw command output, URLs, payload fields, or credentials.
        raise ValueError("unverified stale PR merge identity") from None
