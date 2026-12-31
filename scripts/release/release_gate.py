#!/usr/bin/env python3
"""Read-only release authorization gate for Re-BiliTerminal.

The gate never prints credentials and never mutates GitHub state. It fails closed
on malformed events, untrusted repositories, missing/ambiguous candidate
evidence and any non-200 GitHub API response (including 403/429/5xx).
"""
import json
import os
from pathlib import Path
import re
import sys
import urllib.error
import urllib.parse
import urllib.request

TRUSTED_REPOSITORY = "cyq114514/Re-BiliTerminal"
TAG_RE = re.compile(r"v[0-9]+\.[0-9]+\.[0-9]+(?:-?fix[0-9]*)?\Z")
SHA_RE = re.compile(r"[0-9a-f]{40}\Z")
REQUIRED_CANDIDATE_JOBS = (
    "规范与环境检查",
    "编译自检（Debug）",
    "JVM 单元测试",
    "UI 冒烟（圆屏手表）",
    "UI 冒烟（小屏手机）",
    "UI 冒烟（标准手机）",
    "UI 冒烟（方屏手表）",
)


class GateError(Exception):
    pass


def _fail(message):
    raise GateError(message)


def validate_push_context(env, payload, repository=TRUSTED_REPOSITORY):
    """Normal release: only a real tag-creation push from the trusted repo."""
    if env.get("GITHUB_REPOSITORY") != repository:
        _fail("untrusted repository")
    if env.get("GITHUB_EVENT_NAME") != "push":
        _fail("normal release requires a push event")
    if env.get("GITHUB_REF_TYPE") != "tag":
        _fail("normal release requires a tag ref")
    ref = env.get("GITHUB_REF", "")
    if not ref.startswith("refs/tags/"):
        _fail("normal release requires refs/tags/v*")
    tag = ref[len("refs/tags/"):]
    if not TAG_RE.fullmatch(tag):
        _fail("invalid release tag format")
    if not isinstance(payload, dict):
        _fail("missing push payload")
    if payload.get("ref") != ref:
        _fail("payload ref mismatch")
    if not isinstance(payload.get("repository"), dict) or \
            payload["repository"].get("full_name") != repository:
        _fail("payload repository mismatch")
    if payload.get("created") is not True:
        _fail("tag push is not a creation event")
    if payload.get("forced") is not False:
        _fail("forced tag update is forbidden")
    if payload.get("deleted") is not False:
        _fail("tag deletion is forbidden")
    sha = env.get("GITHUB_SHA", "")
    if not SHA_RE.fullmatch(sha):
        _fail("invalid GITHUB_SHA")
    return tag, sha


def validate_admin_context(env, action, tag, confirm_tag, reason,
                           repository=TRUSTED_REPOSITORY):
    """Explicit authorized maintenance: only main workflow_dispatch + confirmation."""
    if env.get("GITHUB_REPOSITORY") != repository:
        _fail("untrusted repository")
    if env.get("GITHUB_EVENT_NAME") != "workflow_dispatch":
        _fail("authorized operation requires workflow_dispatch on main")
    if env.get("GITHUB_REF") != "refs/heads/main":
        _fail("authorized operation must run from refs/heads/main")
    if action not in ("reissue", "rollback"):
        _fail("unsupported authorized action")
    if not isinstance(tag, str) or not TAG_RE.fullmatch(tag):
        _fail("invalid tag format")
    if confirm_tag != tag:
        _fail("confirm_tag must exactly match tag")
    if not isinstance(reason, str) or not reason.strip():
        _fail("non-empty authorization reason is required")
    return action, tag


def load_event(env):
    path = env.get("GITHUB_EVENT_PATH", "")
    if not path:
        _fail("missing GITHUB_EVENT_PATH")
    try:
        raw = Path(path).read_text(encoding="utf-8")
    except OSError:
        _fail("unreadable GITHUB_EVENT_PATH")
    try:
        data = json.loads(raw)
    except ValueError:
        _fail("invalid event JSON")
    if not isinstance(data, dict):
        _fail("event JSON must be an object")
    return data


class Api:
    """Minimal GET-only GitHub REST client with injectable transport for tests."""

    def __init__(self, repository, token, api_url="https://api.github.com", transport=None):
        self.repository = repository
        self.token = token
        self.api_url = api_url.rstrip("/")
        self._transport = transport or self._http_get

    def request(self, path):
        headers = {
            "Accept": "application/vnd.github+json",
            "X-GitHub-Api-Version": "2022-11-28",
        }
        if self.token:
            headers["Authorization"] = "Bearer " + self.token
        return self._transport(self.api_url + path, headers)

    def get(self, path):
        status, body = self.request(path)
        if status != 200:
            _fail("GitHub API HTTP %d for %s" % (status, path.split("?")[0]))
        try:
            data = json.loads(body.decode("utf-8") if isinstance(body, (bytes, bytearray))
                              else body)
        except (UnicodeDecodeError, ValueError):
            _fail("invalid JSON from GitHub API")
        if not isinstance(data, (dict, list)):
            _fail("unexpected GitHub API JSON type")
        return data

    @staticmethod
    def _http_get(url, headers, timeout=20):
        request = urllib.request.Request(url, headers=headers, method="GET")
        try:
            with urllib.request.urlopen(request, timeout=timeout) as response:
                return response.status, response.read()
        except urllib.error.HTTPError as exc:
            return exc.code, b""
        except (urllib.error.URLError, TimeoutError, OSError):
            return 0, b""


def resolve_tag_commit(api, repository, tag):
    quoted = urllib.parse.quote(tag, safe="")
    ref = api.get("/repos/%s/git/ref/tags/%s" % (repository, quoted))
    obj = ref.get("object") if isinstance(ref, dict) else None
    if not isinstance(obj, dict) or not SHA_RE.fullmatch(str(obj.get("sha", ""))):
        _fail("invalid tag ref object")
    if obj.get("type") == "commit":
        return obj["sha"]
    if obj.get("type") == "tag":
        tag_obj = api.get("/repos/%s/git/tags/%s" % (repository, obj["sha"]))
        target = tag_obj.get("object") if isinstance(tag_obj, dict) else None
        if not isinstance(target, dict) or target.get("type") != "commit" or \
                not SHA_RE.fullmatch(str(target.get("sha", ""))):
            _fail("annotated tag does not point to a commit")
        return target["sha"]
    _fail("unsupported tag ref object type")
    return ""


def release_state(api, repository, tag):
    status, body = api.request("/repos/%s/releases/tags/%s" %
                               (repository, urllib.parse.quote(tag, safe="")))
    if status == 404:
        return None
    if status != 200:
        _fail("GitHub API HTTP %d for release lookup" % status)
    try:
        data = json.loads(body.decode("utf-8") if isinstance(body, (bytes, bytearray))
                          else body)
    except (UnicodeDecodeError, ValueError):
        _fail("invalid JSON from release lookup")
    if not isinstance(data, dict):
        _fail("invalid release lookup object")
    return data


def verify_main_ancestor(api, repository, sha, branch="main"):
    data = api.get("/repos/%s/compare/%s...%s" % (repository, sha, branch))
    if not isinstance(data, dict):
        _fail("invalid compare response")
    if data.get("status") not in ("behind", "identical"):
        _fail("tag commit is not reachable from main")
    base = data.get("base_commit") if isinstance(data.get("base_commit"), dict) else {}
    merge_base = data.get("merge_base_commit") if \
        isinstance(data.get("merge_base_commit"), dict) else {}
    if base.get("sha") != sha or merge_base.get("sha") != sha:
        _fail("compare identity does not prove main ancestry")


def candidate_runs(api, repository, sha):
    runs = []
    page = 1
    seen_total = None
    while page <= 5:
        data = api.get("/repos/%s/actions/workflows/ci.yml/runs?head_sha=%s&per_page=100&page=%d"
                       % (repository, sha, page))
        batch = data.get("workflow_runs") if isinstance(data, dict) else None
        total = data.get("total_count") if isinstance(data, dict) else None
        if not isinstance(batch, list) or not isinstance(total, int) or total < 0:
            _fail("invalid workflow runs response")
        if seen_total is None:
            seen_total = total
        elif seen_total != total:
            _fail("inconsistent workflow runs pagination")
        runs.extend(batch)
        if len(runs) >= total or not batch:
            break
        page += 1
    if seen_total is None or len(runs) != seen_total:
        _fail("incomplete workflow runs inventory")
    return runs


def run_jobs(api, repository, run_id):
    jobs = []
    page = 1
    total = None
    while page <= 10:
        data = api.get("/repos/%s/actions/runs/%s/jobs?per_page=100&page=%d" %
                       (repository, run_id, page))
        batch = data.get("jobs") if isinstance(data, dict) else None
        current_total = data.get("total_count") if isinstance(data, dict) else None
        if not isinstance(batch, list) or not isinstance(current_total, int) or current_total < 0:
            _fail("invalid workflow jobs response")
        if total is None:
            total = current_total
        elif total != current_total:
            _fail("inconsistent workflow jobs pagination")
        jobs.extend(batch)
        if len(jobs) >= total:
            break
        if not batch:
            _fail("incomplete workflow jobs inventory")
        page += 1
    if total is None or len(jobs) != total:
        _fail("incomplete workflow jobs inventory")
    return jobs


def verify_candidate_regression(api, repository, sha):
    """Require a success CI run on the exact SHA with checks, build, JVM and all 4 UI lanes."""
    runs = candidate_runs(api, repository, sha)
    eligible = []
    for run in runs:
        if not isinstance(run, dict):
            _fail("invalid run object")
        if run.get("head_sha") != sha or run.get("name") != "CI":
            continue
        if run.get("event") not in ("push", "workflow_dispatch"):
            continue
        if run.get("head_branch") != "main":
            continue
        if run.get("status") != "completed" or run.get("conclusion") != "success":
            continue
        repo_info = run.get("repository") if isinstance(run.get("repository"), dict) else {}
        if repo_info.get("full_name") != repository:
            continue
        run_id = run.get("id")
        if type(run_id) is not int or run_id <= 0:
            _fail("invalid workflow run id")
        eligible.append(run)
    eligible.sort(key=lambda item: int(item["id"]), reverse=True)
    for run in eligible:
        jobs = run_jobs(api, repository, run["id"])
        by_name = {}
        ambiguous = False
        for job in jobs:
            if not isinstance(job, dict):
                _fail("invalid job object")
            name = job.get("name")
            if name in REQUIRED_CANDIDATE_JOBS:
                if name in by_name:
                    ambiguous = True
                    break
                by_name[name] = job
        if ambiguous:
            continue
        if all(name in by_name and by_name[name].get("status") == "completed" and
               by_name[name].get("conclusion") == "success"
               for name in REQUIRED_CANDIDATE_JOBS):
            return {"run_id": run["id"], "event": run["event"],
                    "url": run.get("html_url", "")}
    _fail("no complete candidate regression on exact SHA %s: need a successful CI "
          "main push or workflow_dispatch run with checks, Debug build, JVM tests and "
          "all four UI profiles" % sha)
    return {}


def write_outputs(values):
    path = os.environ.get("GITHUB_OUTPUT")
    if not path:
        return
    with open(path, "a", encoding="utf-8") as stream:
        for key, value in values.items():
            text = str(value)
            if "\n" in text or "\r" in text:
                _fail("invalid output value")
            stream.write("%s=%s\n" % (key, text))


def build_api(env):
    repository = env.get("GITHUB_REPOSITORY", "")
    if repository != TRUSTED_REPOSITORY:
        _fail("untrusted repository")
    token = env.get("GH_TOKEN") or env.get("GITHUB_TOKEN") or ""
    if not token:
        _fail("missing read-only GitHub token for API verification")
    return Api(repository, token, env.get("GITHUB_API_URL", "https://api.github.com"))


def cmd_push(env, api):
    payload = load_event(os.environ)
    tag, sha = validate_push_context(env, payload)
    repository = env["GITHUB_REPOSITORY"]
    tag_sha = resolve_tag_commit(api, repository, tag)
    if tag_sha != sha:
        _fail("tag ref does not resolve to GITHUB_SHA")
    if release_state(api, repository, tag) is not None:
        _fail("release already exists for tag; use the explicit authorized reissue workflow")
    verify_main_ancestor(api, repository, sha)
    evidence = verify_candidate_regression(api, repository, sha)
    write_outputs({"tag": tag, "tag_sha": sha, "candidate_run": evidence["run_id"]})
    print("release gate ok: tag=%s sha=%s candidate_run=%s" %
          (tag, sha, evidence["run_id"]))


def cmd_reissue(env, api):
    repository = env.get("GITHUB_REPOSITORY", "")
    if repository != TRUSTED_REPOSITORY:
        _fail("untrusted repository")
    if env.get("GITHUB_REF") != "refs/heads/main":
        _fail("reissue must run from refs/heads/main")
    if env.get("GITHUB_EVENT_NAME") not in ("workflow_dispatch", "workflow_call"):
        _fail("reissue requires explicit dispatch/call")
    tag = env.get("INPUT_TAG", "")
    if not TAG_RE.fullmatch(tag):
        _fail("invalid tag format")
    release = release_state(api, repository, tag)
    if release is None:
        _fail("reissue requires an existing Release for the same tag")
    if release.get("draft") is True:
        _fail("draft Release cannot be reissued")
    tag_sha = resolve_tag_commit(api, repository, tag)
    verify_main_ancestor(api, repository, tag_sha)
    evidence = verify_candidate_regression(api, repository, tag_sha)
    write_outputs({"tag": tag, "tag_sha": tag_sha, "candidate_run": evidence["run_id"]})
    print("reissue gate ok: tag=%s sha=%s candidate_run=%s" %
          (tag, tag_sha, evidence["run_id"]))


def cmd_admin(env, api):
    action, tag = validate_admin_context(
        env, env.get("ACTION", ""), env.get("INPUT_TAG", ""),
        env.get("CONFIRM_TAG", ""), env.get("REASON", ""))
    repository = env["GITHUB_REPOSITORY"]
    release = release_state(api, repository, tag)
    if release is None:
        _fail("target Release does not exist")
    if release.get("draft") is True:
        _fail("draft Release cannot be authorized")
    tag_sha = resolve_tag_commit(api, repository, tag)
    verify_main_ancestor(api, repository, tag_sha)
    candidate_run = ""
    if action == "reissue":
        candidate_run = str(verify_candidate_regression(api, repository, tag_sha)["run_id"])
    outputs = {"tag": tag, "tag_sha": tag_sha, "action": action}
    if candidate_run:
        outputs["candidate_run"] = candidate_run
    write_outputs(outputs)
    print("authorized %s ok: tag=%s sha=%s%s" %
          (action, tag, tag_sha,
           (" candidate_run=" + candidate_run) if candidate_run else ""))


def main(argv=None):
    args = list(sys.argv[1:] if argv is None else argv)
    if len(args) != 1 or args[0] not in ("push", "reissue", "admin"):
        print("usage: release_gate.py push|reissue|admin", file=sys.stderr)
        return 2
    env = os.environ
    try:
        api = build_api(env)
        if args[0] == "push":
            cmd_push(env, api)
        elif args[0] == "reissue":
            cmd_reissue(env, api)
        else:
            cmd_admin(env, api)
    except GateError as exc:
        print("::error::release gate failed: %s" % exc, file=sys.stderr)
        return 1
    except Exception:
        # Never print arbitrary exception text: keep failures bounded and closed.
        print("::error::release gate failed: unexpected verification error", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
