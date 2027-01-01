#!/usr/bin/env python3
"""CI 2.1 Phase 4 read-only Required Verdict collector, protocol v2 R6 (shadow only).

Read-only, GET-only GitHub REST collector that assembles a pinned policy/snapshot/
receipt set for one PR candidate and delegates the strict verdict decision to the
M5 offline evaluator (scripts/ci_required_verdict/required_verdict.py).

Hard boundaries:
- Only HTTP GET to https://api.github.com (artifact archive downloads may follow a
  single 302 to an allowlisted GitHub storage host WITHOUT forwarding the token);
  API redirects are refused; token read from GH_TOKEN/GITHUB_TOKEN and never logged,
  printed or embedded in output records.
- NEVER publishes a check-run, status, comment, dispatch or release. Output always
  carries publish_check_run=False, check_run_published=False, merge_authorized=False
  and shadow_only=True.
- Closed/merged PRs are refused. The current base branch ref is fetched and must
  equal the candidate base; the PR/base ref/merge commit are re-read after collection
  and any change blocks with candidate-changed reasons.
- Protocol R6 never returns green: STAGE_REASON is always present, so top-level
  evidence_complete_and_green is always False even when evidence adapters verify a
  check and the v1 evaluator emits SHADOW_READY. No check-run is ever published.
- Workflow pins are derived from the PR base tree (trusted baseline), never from
  PR-authored policy files; a workflow modified inside the PR is observed under its
  merge-tree blob SHA, fails the base pin, and never gets adapters run on it.
"""
import argparse
import base64
from datetime import datetime, timedelta, timezone
import hashlib
import json
import os
import re
import sys
import urllib.error
import urllib.parse
import urllib.request

import evidence_adapters as ea
import required_verdict as rv

v = rv.v

PROTOCOL = "ci21-required-verdict-v2-readonly-r6"
API_ORIGIN = "https://api.github.com"
MAX_BODY = 4 * 1024 * 1024
MAX_REQUESTS = 80
MAX_ARTIFACT_SIZE = ea.MAX_ARTIFACT_SIZE
REPO_RE = r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+"
WORKFLOW_PATH_RE = r"\.github/workflows/[A-Za-z0-9_-]+\.ya?ml"
REF_RE = r"[A-Za-z0-9._/-]{1,200}"
ALLOWED_QUERY_KEYS = frozenset({"ref", "per_page", "event", "head_sha", "recursive"})
SPEC_KEYS = "version base_branch required_checks"
CHECK_SPEC_KEYS_V1 = "check_name workflow_path required_evidence max_age_seconds allow_infra_retry"
CHECK_SPEC_KEYS_V2 = CHECK_SPEC_KEYS_V1 + " artifact_adapters"
STAGE_REASON = "shadow_readonly_stage_no_authorization"
FINAL_STAGE_VERDICT = "BLOCKED_SHADOW_READONLY_STAGE"
# Fixed protection policy from trusted collector/base code. A v2 spec must cover
# every entry (extra entries are allowed) and the effective comparison always
# includes this baseline even if a spec tries to narrow coverage.
TRUSTED_PROTECTED_PATHS = (
    ".github/workflows/",
    "gradlew",
    "gradlew.bat",
    "gradle/",
    "settings.gradle",
    "settings.gradle.kts",
    "build.gradle",
    "build.gradle.kts",
    "gradle.properties",
    "app/build.gradle",
    "app/build.gradle.kts",
    "scripts/check-env.sh",
    "scripts/check-repo.sh",
    "scripts/check-links.sh",
    "scripts/validate-ci.sh",
    "scripts/check-tests.sh",
    "scripts/junit_evidence.py",
    "scripts/ui/",
    "scripts/ci_scope/",
    "scripts/ci_verdict/",
    "scripts/ci_required_verdict/",
    "scripts/ci_emulator/",
    "scripts/short-video-ci/",
    "scripts/ci_pair/",
    "scripts/legacy-resources/",
    "scripts/ijk-api19/",
    "scripts/ci-prepare-sdk.sh",
    "app/src/test/",
    "app/src/androidTest/",
)


def _covers_protected(entry, required):
    if entry == required:
        return True
    return entry.endswith("/") and required.startswith(entry)
ARTIFACT_PATH_RE = re.compile(r"/repos/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+/actions/artifacts/[1-9][0-9]*/zip\Z")
JOB_LOG_PATH_RE = re.compile(r"/repos/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+/actions/jobs/[1-9][0-9]*/logs\Z")
MAX_LOG_SIZE = 32 * 1024 * 1024
STORAGE_HOST_RE = re.compile(
    r"(?:[a-z0-9-]+[.])+(?:blob[.]core[.]windows[.]net|actions[.]githubusercontent[.]com)\Z"
)
DIGEST_HEADER_RE = re.compile(r"sha256:([0-9a-f]{64})\Z")


class CollectError(ValueError):
    pass


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def _utc(dt):
    return dt.astimezone(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")


def _parse_ts(value):
    rv.parse_utc(value)
    return datetime.strptime(value, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc)


def _require_ts(value, reason):
    _require(type(value) is str, reason)
    try:
        return _parse_ts(value)
    except rv.v.Invalid:
        raise CollectError(reason) from None


def _is_h40(value):
    return type(value) is str and re.fullmatch(v.H40, value) is not None


def _nonneg_int(value):
    return type(value) is int and 0 <= value <= 2**53 - 1


def _pos_int(value):
    return type(value) is int and 1 <= value <= 2**53 - 1


def _require(ok, reason):
    if not ok:
        raise CollectError(reason)


def _storage_url(location):
    """Allow only a single 302 to GitHub's artifact storage, never arbitrary hosts."""
    _require(
        type(location) is str
        and 1 <= len(location) <= 2048
        and re.fullmatch(r"[!-~]+", location) is not None
        and "#" not in location
        and "\\" not in location,
        "invalid-artifact-storage-redirect",
    )
    try:
        u = urllib.parse.urlsplit(location)
    except ValueError:
        raise CollectError("invalid-artifact-storage-redirect") from None
    host = u.hostname or ""
    _require(
        u.scheme == "https"
        and u.username is None
        and u.password is None
        and not u.fragment
        and u.port in (None, 443)
        and bool(u.path)
        and STORAGE_HOST_RE.fullmatch(host) is not None,
        "unapproved-artifact-storage-redirect",
    )
    return location


class ReadOnlyGitHubClient:
    """GET-only client; no write verb exists on this class by design."""

    def __init__(self, token=None, timeout=15, max_requests=MAX_REQUESTS, transport=None):
        v.check(_pos_int(timeout) and 1 <= timeout <= 120, "invalid-timeout")
        v.check(_pos_int(max_requests) and 1 <= max_requests <= MAX_REQUESTS, "invalid-max-requests")
        self._token = token if token else None
        self._timeout = timeout
        self._max_requests = max_requests
        self._transport = transport
        self.online = transport is None
        self.calls = []

    @staticmethod
    def validate_path(path):
        v.check(type(path) is str and 1 <= len(path) <= 512, "invalid-api-path")
        v.check(
            not any(ord(c) < 33 or ord(c) == 127 for c in path)
            and "\\" not in path
            and "#" not in path
            and "//" not in path
            and "%" not in path,
            "invalid-api-path",
        )
        v.check(path.startswith("/repos/"), "untrusted-api-path")
        try:
            split = urllib.parse.urlsplit(path)
        except ValueError:
            raise v.Invalid("invalid-api-path") from None
        v.check(not split.scheme and not split.netloc and split.fragment == "", "untrusted-api-path")
        v.check(all(part not in ("", ".", "..") for part in split.path.split("/")[2:]), "untrusted-api-path")
        if split.query:
            try:
                pairs = urllib.parse.parse_qsl(split.query, keep_blank_values=True, strict_parsing=True)
            except ValueError:
                raise v.Invalid("untrusted-api-query") from None
            keys = [k for k, _ in pairs]
            v.check(keys and set(keys) <= ALLOWED_QUERY_KEYS and len(keys) == len(set(keys)), "untrusted-api-query")
        return path

    def _api_headers(self):
        headers = {
            "Accept": "application/vnd.github+json",
            "X-GitHub-Api-Version": "2022-11-28",
            "User-Agent": "rebili-ci21-readonly-collector",
        }
        if self._token:
            headers["Authorization"] = "Bearer " + self._token
        return headers

    def _http_get_json(self, path):
        url = API_ORIGIN + path
        req = urllib.request.Request(url, method="GET", headers=self._api_headers())
        opener = urllib.request.build_opener(_NoRedirect)
        try:
            with opener.open(req, timeout=self._timeout) as resp:
                if resp.geturl() != url:
                    raise CollectError("response-url-mismatch")
                raw = resp.read(MAX_BODY + 1)
                if len(raw) > MAX_BODY:
                    raise CollectError("response-too-large")
                return 200, raw
        except urllib.error.HTTPError as exc:
            raise CollectError(f"http-{exc.code}") from None
        except CollectError:
            raise
        except Exception:
            raise CollectError("transport-error") from None

    def _record(self, path, raw):
        self.calls.append(
            {
                "method": "GET",
                "path": path,
                "status": 200,
                "body_sha256": hashlib.sha256(raw).hexdigest(),
            }
        )

    def get_json(self, path):
        self.validate_path(path)
        if len(self.calls) >= self._max_requests:
            raise CollectError("request-budget-exceeded")
        if self._transport is not None:
            status, raw = self._transport(path)
        else:
            status, raw = self._http_get_json(path)
        if type(status) is not int or status != 200:
            raise CollectError(f"http-{status}" if type(status) is int else "invalid-transport-status")
        if type(raw) is not bytes or len(raw) > MAX_BODY:
            raise CollectError("invalid-response-body")
        try:
            obj = json.loads(
                raw.decode("utf-8", "strict"),
                object_pairs_hook=v.pairs,
                parse_constant=lambda _: v.invalid_number(),
            )
        except rv.v.Invalid as exc:
            raise CollectError(str(exc)) from None
        except (ValueError, UnicodeDecodeError, RecursionError):
            raise CollectError("malformed-json") from None
        self._record(path, raw)
        return obj

    def _http_download_artifact(self, path, expected_size, expected_sha256):
        url = API_ORIGIN + path
        opener = urllib.request.build_opener(_NoRedirect)
        req = urllib.request.Request(url, method="GET", headers=self._api_headers())
        location = None
        try:
            with opener.open(req, timeout=self._timeout) as resp:
                raise CollectError("missing-artifact-redirect")
        except urllib.error.HTTPError as exc:
            try:
                if exc.code != 302:
                    raise CollectError(f"artifact-http-{exc.code}")
                location = _storage_url(exc.headers.get("Location"))
            finally:
                exc.close()
        if location is None:
            raise CollectError("missing-artifact-redirect")
        host = urllib.parse.urlsplit(location).hostname or ""
        # The signed storage URL is fetched WITHOUT the GitHub token or API headers.
        storage_req = urllib.request.Request(
            location, method="GET", headers={"User-Agent": "rebili-ci21-readonly-collector"}
        )
        try:
            with opener.open(storage_req, timeout=self._timeout) as resp:
                if resp.status != 200:
                    raise CollectError("artifact-storage-status")
                raw = resp.read(expected_size + 1)
        except urllib.error.HTTPError as exc:
            raise CollectError(f"artifact-storage-http-{exc.code}") from None
        except CollectError:
            raise
        except Exception:
            raise CollectError("artifact-storage-transport-error") from None
        if len(raw) > expected_size:
            raise CollectError("artifact-archive-size-mismatch")
        if len(raw) != expected_size or hashlib.sha256(raw).hexdigest() != expected_sha256:
            raise CollectError("artifact-archive-digest-mismatch")
        self.calls.append(
            {
                "method": "GET",
                "path": path,
                "status": 200,
                "body_sha256": expected_sha256,
                "storage_host": host,
            }
        )
        return raw

    def _download_redirect_raw(self, path, max_size, error_prefix):
        url = API_ORIGIN + path
        opener = urllib.request.build_opener(_NoRedirect)
        req = urllib.request.Request(url, method="GET", headers=self._api_headers())
        location = None
        try:
            with opener.open(req, timeout=self._timeout) as resp:
                raise CollectError("missing-download-redirect")
        except urllib.error.HTTPError as exc:
            try:
                if exc.code != 302:
                    raise CollectError(f"{error_prefix}-http-{exc.code}")
                location = _storage_url(exc.headers.get("Location"))
            finally:
                exc.close()
        if location is None:
            raise CollectError("missing-download-redirect")
        host = urllib.parse.urlsplit(location).hostname or ""
        storage_req = urllib.request.Request(
            location, method="GET", headers={"User-Agent": "rebili-ci21-readonly-collector"}
        )
        try:
            with opener.open(storage_req, timeout=self._timeout) as resp:
                if resp.status != 200:
                    raise CollectError(f"{error_prefix}-storage-status")
                raw = resp.read(max_size + 1)
        except urllib.error.HTTPError as exc:
            raise CollectError(f"{error_prefix}-storage-http-{exc.code}") from None
        except CollectError:
            raise
        except Exception:
            raise CollectError(f"{error_prefix}-storage-transport-error") from None
        if len(raw) > max_size:
            raise CollectError(f"{error_prefix}-too-large")
        return raw, host

    def download_job_log_raw(self, path, max_bytes=MAX_LOG_SIZE):
        v.check(type(path) is str and JOB_LOG_PATH_RE.fullmatch(path) is not None, "invalid-job-log-path")
        self.validate_path(path)
        _require(_pos_int(max_bytes) and max_bytes <= MAX_LOG_SIZE, "invalid-log-size-limit")
        if len(self.calls) >= self._max_requests:
            raise CollectError("request-budget-exceeded")
        if self._transport is not None:
            status, raw = self._transport(path)
            if type(status) is not int or status != 200:
                raise CollectError(f"http-{status}" if type(status) is int else "invalid-transport-status")
            if type(raw) is not bytes or len(raw) > max_bytes:
                raise CollectError("invalid-log-response-body")
            self._record(path, raw)
            return raw
        raw, host = self._download_redirect_raw(path, max_bytes, "job-log")
        self.calls.append({
            "method": "GET", "path": path, "status": 200,
            "body_sha256": hashlib.sha256(raw).hexdigest(),
            "storage_host": host,
        })
        return raw

    def download_artifact_raw(self, path, expected_size, expected_sha256):
        """Download one artifact zip (read-only) and verify exact size + SHA-256."""
        v.check(type(path) is str and ARTIFACT_PATH_RE.fullmatch(path) is not None, "invalid-artifact-path")
        self.validate_path(path)
        _require(type(expected_size) is int and 0 < expected_size <= MAX_ARTIFACT_SIZE, "invalid-artifact-size")
        _require(type(expected_sha256) is str and ea.H64.fullmatch(expected_sha256) is not None, "invalid-artifact-digest")
        if len(self.calls) >= self._max_requests:
            raise CollectError("request-budget-exceeded")
        if self._transport is not None:
            status, raw = self._transport(path)
            if type(status) is not int or status != 200:
                raise CollectError(f"http-{status}" if type(status) is int else "invalid-transport-status")
            if type(raw) is not bytes or len(raw) > MAX_ARTIFACT_SIZE:
                raise CollectError("invalid-artifact-response-body")
            if len(raw) != expected_size or hashlib.sha256(raw).hexdigest() != expected_sha256:
                raise CollectError("artifact-archive-size-or-digest-mismatch")
            self._record(path, raw)
            return raw
        return self._http_download_artifact(path, expected_size, expected_sha256)


def validate_policy_spec(spec):
    v.check(type(spec) is dict, "unexpected-schema")
    has_protected = "protected_paths" in spec
    v.exact(spec, SPEC_KEYS + (" protected_paths" if has_protected else ""))
    version = spec["version"]
    v.check(type(version) is int and version in (1, 2), "unsupported-spec-version")
    if version == 2:
        v.check(has_protected, "protected-paths-missing")
    if has_protected:
        pp = spec["protected_paths"]
        v.check(type(pp) is list and 1 <= len(pp) <= 200, "invalid-protected-paths")
        seen = set()
        for entry in pp:
            v.check(
                type(entry) is str
                and 1 <= len(entry) <= 200
                and not entry.startswith("/")
                and "\\" not in entry
                and "%" not in entry
                and "//" not in entry
                and all(
                    part not in ("", ".", "..")
                    for part in entry.rstrip("/").split("/")
                )
                and re.fullmatch(r"[A-Za-z0-9_.-]+(?:/[A-Za-z0-9_.-]+)*/?", entry) is not None,
                "invalid-protected-path",
            )
            v.check(entry not in seen, "duplicate-protected-path")
            seen.add(entry)
        for required in TRUSTED_PROTECTED_PATHS:
            v.check(any(_covers_protected(entry, required) for entry in pp),
                    f"protected-paths-incomplete:{required}")
    v.check(
        type(spec["base_branch"]) is str
        and re.fullmatch(REF_RE, spec["base_branch"]) is not None
        and not spec["base_branch"].startswith("refs/")
        and "%" not in spec["base_branch"],
        "invalid-base-branch",
    )
    checks = spec["required_checks"]
    v.index(checks)
    v.check(bool(checks), "empty-required-checks-spec")
    seen_names = set()
    for cid, item in sorted(checks.items()):
        v.token(cid)
        v.exact(item, CHECK_SPEC_KEYS_V1 if version == 1 else CHECK_SPEC_KEYS_V2)
        rv.check_name_token(item["check_name"])
        v.token(item["workflow_path"], WORKFLOW_PATH_RE)
        roles = v.names(item["required_evidence"])
        v.check(bool(roles), "empty-required-evidence")
        v.check(_pos_int(item["max_age_seconds"]) and item["max_age_seconds"] <= 7 * 24 * 3600, "invalid-max-age")
        v.check(type(item["allow_infra_retry"]) is bool, "invalid-retry-flag")
        v.check(item["check_name"] not in seen_names, "duplicate-policy-check-name")
        seen_names.add(item["check_name"])
        if version == 2:
            adapters = item["artifact_adapters"]
            v.check(type(adapters) is list and len(adapters) <= 16, "invalid-artifact-adapters")
            if any(type(a) is dict and a.get("adapter") == "checks_job" for a in adapters):
                v.check(len(adapters) == 1, "checks-job-adapter-must-be-sole")
            seen_roles = set()
            for cfg in adapters:
                try:
                    ea.validate_adapter_config(cfg)
                except ea.AdapterError as exc:
                    raise CollectError(str(exc)) from None
                for role in ea.adapter_roles(cfg):
                    v.check(role in roles, "adapter-role-not-required")
                    v.check(role not in seen_roles, "duplicate-adapter-role")
                    seen_roles.add(role)
    return spec


def _collection_meta(calls, online=False, used=(), summaries=(), binding="UNVERIFIED"):
    return {
        "mode": "read_only_online",
        "online_read_performed": bool(online),
        "api_origin": API_ORIGIN,
        "evidence_adapters": "PARTIAL_READONLY",
        "adapters_implemented": list(ea.ADAPTER_NAMES),
        "adapters_used": sorted(set(used)),
        "merge_checkout_binding": binding,
        "check_run_write_attempted": False,
        "adapter_results": list(summaries),
        "requests": list(calls),
    }


def _blocked_shell(reason, calls=None, candidate=None, online=False):
    reasons = sorted({reason, STAGE_REASON}) if reason else [STAGE_REASON]
    return {
        "version": 2,
        "protocol": PROTOCOL,
        "gate_name": "CI / Required Verdict",
        "shadow_only": True,
        "merge_authorized": False,
        "replace_existing_checks": False,
        "publish_check_run": False,
        "check_run_published": False,
        "verdict": "BLOCKED_INCOMPLETE_EVIDENCE",
        "evidence_complete_and_green": False,
        "blocking_categories": ["BLOCKED_INCOMPLETE_EVIDENCE"],
        "global_reasons": reasons,
        "collector_reasons": reasons,
        "candidate": candidate,
        "collection": _collection_meta(calls, online),
    }


def _fetch_pr(client, repo, pr, base_branch):
    obj = client.get_json(f"/repos/{repo}/pulls/{pr}")
    _require(type(obj) is dict, "malformed-pr")
    _require(obj.get("number") == pr, "pr-number-mismatch")
    _require(obj.get("state") == "open" and obj.get("merged") is False, "pr-closed-or-merged")
    _require(type(obj.get("draft")) is bool, "malformed-pr-draft")
    base, head = obj.get("base"), obj.get("head")
    _require(type(base) is dict and type(head) is dict, "malformed-pr-refs")
    _require(
        type(base.get("ref")) is str
        and base["ref"] == base_branch
        and type(base.get("repo")) is dict
        and base["repo"].get("full_name") == repo
        and _pos_int(base["repo"].get("id")),
        "pr-base-mismatch",
    )
    _require(
        type(head.get("ref")) is str
        and 1 <= len(head["ref"]) <= 255
        and not any(ord(c) < 32 or ord(c) == 127 for c in head["ref"])
        and type(head.get("repo")) is dict
        and _pos_int(head["repo"].get("id"))
        and type(head["repo"].get("full_name")) is str
        and head["repo"]["full_name"],
        "malformed-pr-head-identity",
    )
    _require(_is_h40(base.get("sha")) and _is_h40(head.get("sha")), "malformed-pr-sha")
    _require(_is_h40(obj.get("merge_commit_sha")), "missing-merge-commit")
    meta = {
        "base_repo_id": base["repo"]["id"],
        "head_repo_id": head["repo"]["id"],
        "head_repo_full_name": head["repo"]["full_name"],
        "head_ref": head["ref"],
    }
    return base["sha"], head["sha"], obj["merge_commit_sha"], meta


def _fetch_base_ref(client, repo, base_branch):
    obj = client.get_json(f"/repos/{repo}/git/ref/heads/{base_branch}")
    _require(type(obj) is dict and obj.get("ref") == f"refs/heads/{base_branch}", "malformed-base-ref")
    target = obj.get("object")
    _require(type(target) is dict and _is_h40(target.get("sha")), "malformed-base-ref")
    return target["sha"]


def _fetch_merge_candidate(client, repo, pr, base_sha, head_sha, merge_sha):
    commit = client.get_json(f"/repos/{repo}/git/commits/{merge_sha}")
    _require(type(commit) is dict and commit.get("sha") == merge_sha, "merge-commit-mismatch")
    tree = commit.get("tree")
    _require(type(tree) is dict and _is_h40(tree.get("sha")), "malformed-merge-tree")
    parents = commit.get("parents")
    _require(type(parents) is list and len(parents) == 2, "malformed-merge-parents")
    parent_shas = [p.get("sha") if type(p) is dict else None for p in parents]
    _require(all(_is_h40(s) for s in parent_shas), "malformed-merge-parents")
    _require(parent_shas == [base_sha, head_sha], "pr-base-head-merge-parent-mismatch")
    candidate = {
        "repository": repo,
        "pr": pr,
        "base": base_sha,
        "head": head_sha,
        "merge": merge_sha,
        "tree": tree["sha"],
        "parents": parent_shas,
    }
    v.candidate(candidate)
    return candidate


def _reverify_candidate(client, repo, pr, spec, candidate, pr_meta):
    base_sha, head_sha, merge_sha, now_meta = _fetch_pr(client, repo, pr, spec["base_branch"])
    _require(
        base_sha == candidate["base"]
        and head_sha == candidate["head"]
        and merge_sha == candidate["merge"]
        and now_meta == pr_meta,
        "candidate-identity-changed-during-collection",
    )
    now_base_ref = _fetch_base_ref(client, repo, spec["base_branch"])
    _require(now_base_ref == candidate["base"], "base-ref-changed-during-collection")
    commit = client.get_json(f"/repos/{repo}/git/commits/{merge_sha}")
    _require(type(commit) is dict and commit.get("sha") == merge_sha, "candidate-identity-changed-during-collection")
    tree = commit.get("tree")
    parents = commit.get("parents")
    _require(
        type(tree) is dict
        and tree.get("sha") == candidate["tree"]
        and type(parents) is list
        and [p.get("sha") if type(p) is dict else None for p in parents] == candidate["parents"],
        "candidate-identity-changed-during-collection",
    )


def _resolve_workflows(client, repo, spec):
    data = client.get_json(f"/repos/{repo}/actions/workflows?per_page=100")
    _require(type(data) is dict and type(data.get("workflows")) is list, "malformed-workflows")
    workflows = data["workflows"]
    _require(_nonneg_int(data.get("total_count")), "malformed-workflows-total")
    _require(data["total_count"] == len(workflows) and len(workflows) <= 100, "workflows-inventory-truncated")
    paths = sorted({item["workflow_path"] for item in spec["required_checks"].values()})
    resolved = {}
    for path in paths:
        matches = [w for w in workflows if type(w) is dict and w.get("path") == path]
        _require(len(matches) == 1, "workflow-not-found-or-ambiguous")
        w = matches[0]
        _require(_pos_int(w.get("id")), "malformed-workflow-id")
        _require(w.get("state") == "active", "workflow-inactive")
        resolved[path] = w["id"]
    return resolved


def _content_blob(client, repo, path, ref):
    quoted = urllib.parse.urlencode({"ref": ref})
    obj = client.get_json(f"/repos/{repo}/contents/{path}?{quoted}")
    _require(
        type(obj) is dict and obj.get("type") == "file" and obj.get("path") == path and _is_h40(obj.get("sha")),
        "malformed-workflow-content",
    )
    return obj["sha"]


def _fetch_trusted_file(client, repo, path, ref, cache):
    key = (path, ref)
    if key in cache:
        return cache[key]
    quoted = urllib.parse.urlencode({"ref": ref})
    obj = client.get_json(f"/repos/{repo}/contents/{path}?{quoted}")
    _require(
        type(obj) is dict
        and obj.get("type") == "file"
        and obj.get("path") == path
        and _is_h40(obj.get("sha"))
        and obj.get("encoding") == "base64"
        and type(obj.get("content")) is str,
        "malformed-trusted-file",
    )
    compact = "".join(obj["content"].split())
    try:
        raw = base64.b64decode(compact, validate=True)
    except (ValueError, TypeError):
        raise CollectError("malformed-trusted-file-content") from None
    _require(0 < len(raw) <= ea.MAX_TRUSTED_FILE_BYTES, "invalid-trusted-file-size")
    blob = b"blob %d\0" % len(raw) + raw
    _require(hashlib.sha1(blob).hexdigest() == obj["sha"], "trusted-file-sha-mismatch")
    cache[key] = raw
    return raw


def _fetch_tree_blobs(client, repo, ref):
    obj = client.get_json(f"/repos/{repo}/git/trees/{ref}?recursive=1")
    _require(
        type(obj) is dict
        and type(obj.get("tree")) is list
        and obj.get("truncated") is False,
        "tree-inventory-truncated-or-malformed",
    )
    blobs = {}
    for item in obj["tree"]:
        _require(
            type(item) is dict
            and type(item.get("path")) is str
            and type(item.get("type")) is str
            and type(item.get("sha")) is str
            and type(item.get("mode")) is str,
            "malformed-tree-entry",
        )
        if item["type"] == "blob":
            _require(_is_h40(item["sha"]), "malformed-tree-entry")
            _require(len(blobs) < 100000, "tree-inventory-too-large")
            blobs[item["path"]] = (item["mode"], item["sha"])
    return blobs


def _protected_diff(base_tree, merge_tree, prefixes):
    def protected(path):
        return any(
            path.startswith(prefix) if prefix.endswith("/") else path == prefix
            for prefix in prefixes
        )
    return [
        path for path in sorted(set(base_tree) | set(merge_tree))
        if protected(path) and base_tree.get(path) != merge_tree.get(path)
    ]


def _fetch_runs(client, repo, head_sha):
    path = (
        f"/repos/{repo}/actions/runs?"
        + urllib.parse.urlencode({"event": "pull_request", "head_sha": head_sha, "per_page": 100})
    )
    data = client.get_json(path)
    _require(type(data) is dict and type(data.get("workflow_runs")) is list, "malformed-runs")
    runs = data["workflow_runs"]
    _require(_nonneg_int(data.get("total_count")), "malformed-runs-total")
    _require(data["total_count"] == len(runs) and len(runs) <= 100, "run-inventory-truncated")
    return runs


def _fetch_jobs(client, repo, run_id, attempt):
    data = client.get_json(f"/repos/{repo}/actions/runs/{run_id}/attempts/{attempt}/jobs?per_page=100")
    _require(type(data) is dict and type(data.get("jobs")) is list, "malformed-jobs")
    jobs = data["jobs"]
    _require(_nonneg_int(data.get("total_count")), "malformed-jobs-total")
    _require(data["total_count"] == len(jobs) and len(jobs) <= 100, "job-inventory-truncated")
    return jobs


def _fetch_check_runs(client, repo, sha):
    data = client.get_json(f"/repos/{repo}/commits/{sha}/check-runs?per_page=100")
    _require(type(data) is dict and type(data.get("check_runs")) is list, "malformed-check-runs")
    checks = data["check_runs"]
    _require(_nonneg_int(data.get("total_count")), "malformed-check-runs-total")
    _require(data["total_count"] == len(checks) and len(checks) <= 100, "check-run-inventory-truncated")
    return checks


def _fetch_artifacts(client, repo, run_id):
    data = client.get_json(f"/repos/{repo}/actions/runs/{run_id}/artifacts?per_page=100")
    _require(type(data) is dict and type(data.get("artifacts")) is list, "malformed-artifacts")
    artifacts = data["artifacts"]
    _require(_nonneg_int(data.get("total_count")), "malformed-artifacts-total")
    _require(data["total_count"] == len(artifacts) and len(artifacts) <= 100, "artifact-inventory-truncated")
    return artifacts


def _map_job_status(job):
    status = job.get("status")
    conclusion = job.get("conclusion")
    if status != "completed":
        return "IN_PROGRESS" if status in ("queued", "in_progress", "waiting", "requested", "pending") else "UNKNOWN"
    if conclusion == "cancelled":
        return "CANCELLED"
    if conclusion == "timed_out":
        return "TIMEOUT"
    if conclusion == "skipped":
        return "SKIPPED"
    if conclusion == "success":
        return "SUCCESS_UNVERIFIED"
    return "UNKNOWN"


class _CheckBlocked(Exception):
    def __init__(self, reason):
        super().__init__(reason)
        self.reason = reason


def _verify_artifact_meta(artifact, cfg, job, run, head_sha, repo, now_dt):
    expected_name = ea.adapter_artifact_name(cfg, {"run_number": run["run_number"]})
    _require(type(artifact) is dict and artifact.get("name") == expected_name, "artifact-name-mismatch")
    aid = artifact.get("id")
    _require(_pos_int(aid), "malformed-artifact-id")
    size = artifact.get("size_in_bytes")
    _require(_nonneg_int(size) and 0 < size <= MAX_ARTIFACT_SIZE, "invalid-artifact-size")
    digest = artifact.get("digest")
    match = DIGEST_HEADER_RE.fullmatch(digest) if type(digest) is str else None
    _require(match is not None, "malformed-artifact-digest")
    _require(type(artifact.get("expired")) is bool and artifact["expired"] is False, "artifact-expired")
    created = _require_ts(artifact.get("created_at"), "malformed-artifact-created-at")
    updated = _require_ts(artifact.get("updated_at"), "malformed-artifact-updated-at")
    expires = _require_ts(artifact.get("expires_at"), "malformed-artifact-expires-at")
    _require(created <= updated <= expires, "invalid-artifact-time-order")
    _require(now_dt < expires, "artifact-expired-by-time")
    wr = artifact.get("workflow_run")
    _require(
        type(wr) is dict
        and wr.get("id") == run["id"]
        and wr.get("head_sha") == head_sha
        and wr.get("head_branch") == run["head_branch"]
        and wr.get("repository_id") == run["repository"]["id"]
        and wr.get("head_repository_id") == run["head_repository"]["id"],
        "artifact-workflow-run-mismatch",
    )
    job_started = _require_ts(job.get("started_at"), "malformed-job-started-at")
    job_completed = _require_ts(job.get("completed_at"), "malformed-job-completed-at")
    _require(job_completed <= now_dt, "job-completed-in-future")
    steps = job.get("steps")
    _require(type(steps) is list and 0 < len(steps) <= 100, "malformed-job-steps")
    for st in steps:
        _require(
            type(st) is dict
            and _pos_int(st.get("number"))
            and type(st.get("name")) is str
            and type(st.get("status")) is str
            and (st.get("conclusion") is None or type(st.get("conclusion")) is str)
            and (st.get("started_at") is None or type(st.get("started_at")) is str)
            and (st.get("completed_at") is None or type(st.get("completed_at")) is str),
            "malformed-job-step",
        )
        if st.get("started_at") is not None:
            _require_ts(st["started_at"], "malformed-job-step")
        if st.get("completed_at") is not None:
            _require_ts(st["completed_at"], "malformed-job-step")
    upload = [st for st in steps if st.get("name") == cfg["upload_step"]]
    _require(len(upload) == 1, "missing-or-ambiguous-upload-step")
    step = upload[0]
    _require(step.get("status") == "completed" and step.get("conclusion") == "success",
             "upload-step-not-successful")
    step_started = _require_ts(step.get("started_at"), "malformed-upload-step-time")
    step_completed = _require_ts(step.get("completed_at"), "malformed-upload-step-time")
    _require(
        step_started <= step_completed
        and job_started <= step_started
        and step_completed <= job_completed
        and step_started <= created <= updated <= step_completed,
        "artifact-not-uploaded-by-job-step",
    )
    return aid, size, match.group(1)


def _fetch_job_log(client, repo, job_id, cache):
    if job_id in cache:
        return cache[job_id]
    path = f"/repos/{repo}/actions/jobs/{job_id}/logs"
    try:
        raw = client.download_job_log_raw(path)
    except CollectError as exc:
        raise _CheckBlocked(f"job-log-unavailable:{exc}") from None
    cache[job_id] = raw
    return raw


def _adapt_check(client, repo, artifact_cache, trusted_cache, job_log_cache, base_sha,
                 candidate, run, job, head_sha, cid, item, now_dt):
    """Run configured artifact adapters; returns (status, evidence, summaries, failures)."""
    adapters = item["artifact_adapters"]
    evidence, summaries = [], []
    if not adapters:
        return "UNKNOWN", [], [{"check_id": cid, "adapter": None, "status": "NOT_CONFIGURED"}], [
            "evidence_adapters_not_implemented", "merge_checkout_binding_unverified"
        ]
    first = adapters[0]
    try:
        raw_log = _fetch_job_log(client, repo, job["id"], job_log_cache)
        log_binding = ea.verify_checkout_log(
            raw_log, job, candidate, run["id"], run["run_attempt"]
        )
    except _CheckBlocked as blocked:
        summaries.append({
            "check_id": cid, "adapter": "job_log", "status": "REJECTED", "reason": blocked.reason,
        })
        return "UNKNOWN", [], summaries, [f"evidence-adapter-failed:job_log:{blocked.reason}"]
    except ea.AdapterError as exc:
        summaries.append({
            "check_id": cid, "adapter": "job_log", "status": "REJECTED", "reason": str(exc),
        })
        return "UNKNOWN", [], summaries, [f"evidence-adapter-failed:job_log:{exc}"]

    if first.get("adapter") == "checks_job":
        try:
            ctx = {
                "check_id": cid, "artifact_name": "job-log", "artifact_id": job["id"],
                "run_id": run["id"], "run_attempt": run["run_attempt"], "job_id": job["id"],
                "run_number": run["run_number"], "candidate": dict(candidate),
            }
            result = ea.checks_job_result(raw_log, first, ctx, job)
        except ea.AdapterError as exc:
            summaries.append({
                "check_id": cid, "adapter": "checks_job", "status": "REJECTED", "reason": str(exc),
            })
            return "UNKNOWN", [], summaries, [f"evidence-adapter-failed:checks_job:{exc}"]
        summaries.append({
            "check_id": cid, **result["summary"], "status": "VERIFIED",
            "execution_authentication": "UNAUTHENTICATED_LOG_ONLY",
        })
        return "UNKNOWN", result["evidence"], summaries, ["evidence-unauthenticated:checks_job"]

    artifacts = artifact_cache.get(run["id"])
    if artifacts is None:
        artifacts = _fetch_artifacts(client, repo, run["id"])
        artifact_cache[run["id"]] = artifacts
    found_binding = None
    unauthenticated_kinds = []
    for cfg in adapters:
        kind = cfg["adapter"]
        name = ea.adapter_artifact_name(cfg, {"run_number": run["run_number"]})
        try:
            matches = [a for a in artifacts if type(a) is dict and a.get("name") == name]
            if len(matches) != 1:
                raise _CheckBlocked("artifact-not-found-or-ambiguous")
            artifact = matches[0]
            try:
                aid, size, digest_hex = _verify_artifact_meta(
                    artifact, cfg, job, run, head_sha, repo, now_dt
                )
            except CollectError as exc:
                raise _CheckBlocked(str(exc)) from None
            try:
                ea.verify_upload_log(raw_log, artifact, name, job, cfg["upload_step"])
            except ea.AdapterError as exc:
                raise _CheckBlocked(f"upload-log:{exc}") from None
            path = f"/repos/{repo}/actions/artifacts/{aid}/zip"
            try:
                raw = client.download_artifact_raw(path, size, digest_hex)
            except (CollectError, rv.v.Invalid) as exc:
                raise _CheckBlocked(f"artifact-download-failed:{exc}") from None
            try:
                entries = ea.parse_zip_archive(raw, size, digest_hex)
                ctx = {
                    "check_id": cid,
                    "artifact_name": name,
                    "artifact_id": aid,
                    "run_id": run["id"],
                    "run_attempt": run["run_attempt"],
                    "job_id": job["id"],
                    "run_number": run["run_number"],
                    "candidate": dict(candidate),
                }
                trusted_path = ea.adapter_trusted_path(cfg)
                trusted_files = None
                if trusted_path is not None:
                    try:
                        trusted_files = {
                            trusted_path: _fetch_trusted_file(
                                client, repo, trusted_path, base_sha, trusted_cache
                            )
                        }
                    except CollectError as exc:
                        raise _CheckBlocked(f"trusted-file-failed:{exc}") from None
                result = ea.run_adapter(cfg, entries, ctx, trusted_files=trusted_files)
            except ea.AdapterError as exc:
                raise _CheckBlocked(str(exc)) from None
        except _CheckBlocked as blocked:
            summaries.append({
                "check_id": cid, "adapter": kind, "artifact_name": name,
                "upload_step": cfg["upload_step"],
                "status": "REJECTED", "reason": blocked.reason,
            })
            return "UNKNOWN", [], summaries, [f"evidence-adapter-failed:{kind}:{blocked.reason}"]
        auth = "ARTIFACT_CONTENT_BOUND" if result["binding"] is not None else "UNAUTHENTICATED_LOG_ONLY"
        if auth == "UNAUTHENTICATED_LOG_ONLY":
            unauthenticated_kinds.append(kind)
        summaries.append({
            "check_id": cid, **result["summary"], "status": "VERIFIED",
            "upload_step": cfg["upload_step"], "execution_authentication": auth,
        })
        for ev in result["evidence"]:
            evidence.append({**ev, "artifact_id": aid})
        if result["binding"] is not None:
            if any(
                result["binding"].get(k) != log_binding.get(k)
                for k in ("merge", "tree", "run_id", "run_attempt", "job_id")
            ):
                summaries[-1] = {
                    "check_id": cid, "adapter": kind, "artifact_name": name,
                    "upload_step": cfg["upload_step"],
                    "status": "REJECTED", "reason": "adapter-log-binding-conflict",
                }
                return "UNKNOWN", [], summaries, ["evidence-adapter-failed:adapter-log-binding-conflict"]
            if found_binding is not None and found_binding != result["binding"]:
                summaries[-1] = {
                    "check_id": cid, "adapter": kind, "artifact_name": name,
                    "upload_step": cfg["upload_step"],
                    "status": "REJECTED", "reason": "conflicting-adapter-bindings",
                }
                return "UNKNOWN", [], summaries, ["evidence-adapter-failed:conflicting-adapter-bindings"]
            found_binding = result["binding"]
        elif found_binding is None:
            found_binding = log_binding
    roles = {ev["role"] for ev in evidence}
    missing = set(item["required_evidence"]) - roles
    if missing:
        reason = "evidence-adapter-missing-required-role:" + sorted(missing)[0]
        return "UNKNOWN", [], summaries, [reason]
    if found_binding is None:
        return "UNKNOWN", evidence, summaries, ["merge_checkout_binding_unverified"]
    if unauthenticated_kinds:
        # Log-only checkout/execution lines cannot exclude silent tree changes; keep
        # the verified evidence for audit but never promote it to PASS.
        return "UNKNOWN", evidence, summaries, [
            "evidence-unauthenticated:" + ",".join(sorted(set(unauthenticated_kinds)))
        ]
    if (
        found_binding.get("merge") != candidate["merge"]
        or found_binding.get("tree") != candidate["tree"]
        or found_binding.get("run_id") != run["id"]
        or found_binding.get("run_attempt") != run["run_attempt"]
        or found_binding.get("job_id") != job["id"]
    ):
        return "UNKNOWN", [], summaries, ["evidence-adapter-binding-mismatch"]
    return "PASS", evidence, summaries, []


def _register_evidence(repo, cid, run, job, candidate, evidence, manifest, contents):
    """Build manifest/content entries atomically; returns digest map or raises _CheckBlocked."""
    local_manifest, local_contents, digests = {}, {}, {}
    for ev in evidence:
        raw = ev["content_text"].encode("utf-8")
        digest = hashlib.sha256(raw).hexdigest()
        if digest in local_manifest or digest in manifest:
            raise _CheckBlocked("duplicate-evidence-content")
        if ev["role"] in digests:
            raise _CheckBlocked("duplicate-evidence-role")
        entry_path = ev["entry_path"]
        try:
            v.token(entry_path, r"[A-Za-z0-9_][A-Za-z0-9_.-]*(?:/[A-Za-z0-9_][A-Za-z0-9_.-]*)*")
        except rv.v.Invalid:
            raise _CheckBlocked("invalid-evidence-entry-path") from None
        if ev.get("source_kind") == "job_log":
            if entry_path != "job-log.txt" or ev["content_type"] != "text/plain":
                raise _CheckBlocked("invalid-job-log-evidence-entry")
            local_manifest[digest] = {
                "role": ev["role"],
                "check_id": cid,
                "repository": repo,
                "run_id": run["id"],
                "run_attempt": run["run_attempt"],
                "producer_job_id": job["id"],
                "source_kind": "job_log",
                "artifact_entry_path": "job-log.txt",
                "content_type": "text/plain",
                "byte_size": len(raw),
                "sha256": digest,
                "source_uri": rv.canonical_job_log_uri(
                    repo, run["id"], run["run_attempt"], job["id"]
                ),
            }
        else:
            local_manifest[digest] = {
                "role": ev["role"],
                "check_id": cid,
                "repository": repo,
                "run_id": run["id"],
                "run_attempt": run["run_attempt"],
                "producer_job_id": job["id"],
                "artifact_id": ev["artifact_id"],
                "artifact_entry_path": entry_path,
                "content_type": ev["content_type"],
                "byte_size": len(raw),
                "sha256": digest,
                "source_uri": rv.canonical_service_uri(
                    repo, run["id"], run["run_attempt"], job["id"], ev["artifact_id"], entry_path
                ),
            }
        local_contents[digest] = ev["content_text"]
        digests[ev["role"]] = digest
    manifest.update(local_manifest)
    contents.update(local_contents)
    return digests


def _collect_inputs(client, repo, pr, spec, now_utc):
    v.check(type(repo) is str and re.fullmatch(REPO_RE, repo) is not None, "invalid-repository")
    v.check(_pos_int(pr), "invalid-pr-number")
    now_dt = _parse_ts(now_utc)
    validate_policy_spec(spec)
    spec_version = spec["version"]

    base_sha, head_sha, merge_sha, pr_meta = _fetch_pr(client, repo, pr, spec["base_branch"])
    current_base_sha = _fetch_base_ref(client, repo, spec["base_branch"])
    _require(current_base_sha == base_sha, "candidate-base-ref-mismatch")
    candidate = _fetch_merge_candidate(client, repo, pr, base_sha, head_sha, merge_sha)
    workflow_ids = _resolve_workflows(client, repo, spec)

    base_blobs, merge_blobs = {}, {}
    for path in sorted(workflow_ids):
        base_blobs[path] = _content_blob(client, repo, path, base_sha)
        merge_blobs[path] = _content_blob(client, repo, path, merge_sha)

    runs = _fetch_runs(client, repo, head_sha)
    selected = {}
    for run in runs:
        _require(
            type(run) is dict
            and _pos_int(run.get("id"))
            and _pos_int(run.get("workflow_id"))
            and _pos_int(run.get("run_attempt"))
            and _pos_int(run.get("run_number"))
            and _nonneg_int(run.get("check_suite_id"))
            and type(run.get("path")) is str
            and type(run.get("name")) is str
            and type(run.get("head_branch")) is str
            and type(run.get("repository")) is dict
            and _pos_int(run["repository"].get("id"))
            and run["repository"].get("full_name") == repo
            and type(run.get("head_repository")) is dict
            and _pos_int(run["head_repository"].get("id"))
            and type(run["head_repository"].get("full_name")) is str,
            "malformed-run",
        )
        path = run["path"]
        if path not in workflow_ids or run["workflow_id"] != workflow_ids[path]:
            continue
        _require(run.get("event") == "pull_request", "unexpected-run-event")
        _require(run.get("head_sha") == head_sha, "run-head-mismatch")
        _require(run.get("head_branch") == pr_meta["head_ref"], "run-head-ref-mismatch")
        _require(run["repository"]["id"] == pr_meta["base_repo_id"], "run-repository-mismatch")
        _require(
            run["head_repository"]["id"] == pr_meta["head_repo_id"]
            and run["head_repository"]["full_name"] == pr_meta["head_repo_full_name"],
            "run-head-repository-mismatch",
        )
        _require(run.get("run_attempt") in (1, 2), "run-attempt-exceeds-budget")
        _require(run.get("created_at") is not None and run.get("updated_at") is not None,
                 "missing-run-time")
        run_created_dt = _parse_ts(run["created_at"])
        run_updated_dt = _parse_ts(run["updated_at"])
        _require(run_created_dt <= run_updated_dt, "invalid-run-time-order")
        key = (run["created_at"], run["id"], run["run_attempt"])
        if path not in selected or key > selected[path][0]:
            selected[path] = (key, run, run_created_dt, run_updated_dt)

    head_check_runs = _fetch_check_runs(client, repo, head_sha)
    merge_check_runs = _fetch_check_runs(client, repo, merge_sha)

    required_names = {item["check_name"] for item in spec["required_checks"].values()}
    collector_reasons = set()
    protected_diff = []
    protected_prefixes = list(dict.fromkeys(list(TRUSTED_PROTECTED_PATHS) + list(spec.get("protected_paths", []))))
    if protected_prefixes:
        base_tree = _fetch_tree_blobs(client, repo, base_sha)
        merge_tree = _fetch_tree_blobs(client, repo, merge_sha)
        protected_diff = _protected_diff(base_tree, merge_tree, protected_prefixes)
        if protected_diff:
            collector_reasons.add("protected-path-modified:" + protected_diff[0])
            collector_reasons.add(f"protected-path-modified-count:{len(protected_diff)}")

    for label, checks in (("head", head_check_runs), ("merge", merge_check_runs)):
        for cr in checks:
            _require(
                type(cr) is dict and _pos_int(cr.get("id")) and type(cr.get("name")) is str,
                "malformed-check-run",
            )
        for name in sorted(required_names):
            named = [cr for cr in checks if cr["name"] == name]
            if len(named) > 1:
                collector_reasons.add(f"duplicate-check-run-name-{label}")

    policy = {"version": 1, "candidate": dict(candidate), "required_checks": {}}
    observations = []
    receipts_entries = {}
    evidence_manifest = {}
    evidence_contents = {}
    artifact_cache = {}
    trusted_cache = {}
    job_log_cache = {}
    adapter_summaries = []
    used_adapters = []

    jobs_by_path = {}
    for cid, item in sorted(spec["required_checks"].items()):
        path = item["workflow_path"]
        workflow_matches_base = merge_blobs[path] == base_blobs[path]
        policy["required_checks"][cid] = {
            "check_name": item["check_name"],
            "workflow_id": workflow_ids[path],
            "workflow_path": path,
            "expected_workflow_sha": base_blobs[path],
            "trusted_app_slug": "github-actions",
            "allowed_events": ["pull_request"],
            "required_evidence": list(item["required_evidence"]),
            "max_age_seconds": item["max_age_seconds"],
            "allow_infra_retry": item["allow_infra_retry"],
        }
        if path not in selected:
            continue
        run, run_created_dt, run_updated_dt = selected[path][1], selected[path][2], selected[path][3]
        if path not in jobs_by_path:
            jobs_by_path[path] = _fetch_jobs(client, repo, run["id"], run["run_attempt"])
        jobs = jobs_by_path[path]
        matches = [j for j in jobs if type(j) is dict and j.get("name") == item["check_name"]]
        if not matches:
            continue
        if len(matches) > 1:
            collector_reasons.add("duplicate-job-name")
            continue
        job = matches[0]
        _require(
            _pos_int(job.get("id"))
            and type(job.get("status")) is str
            and type(job.get("run_attempt")) is int
            and job.get("run_id") == run["id"]
            and job.get("run_attempt") == run["run_attempt"]
            and job.get("head_sha") == head_sha
            and job.get("workflow_name") == run["name"]
            and (job.get("started_at") is None or type(job.get("started_at")) is str)
            and (job.get("completed_at") is None or type(job.get("completed_at")) is str),
            "malformed-job-or-run-binding",
        )
        if job["status"] == "completed":
            _require(type(job.get("started_at")) is str and type(job.get("completed_at")) is str,
                     "malformed-job-completed-at")
            job_started_dt = _parse_ts(job["started_at"])
            job_completed_dt = _parse_ts(job["completed_at"])
            _require(
                run_created_dt <= job_started_dt <= job_completed_dt <= now_dt,
                "job-time-binding-mismatch",
            )
        if job.get("started_at") is not None:
            started_dt = _parse_ts(job["started_at"])
            _require(run_created_dt <= started_dt, "job-time-binding-mismatch")
        completed_at = job.get("completed_at")
        if completed_at is not None:
            observed_dt = _parse_ts(completed_at)
        else:
            observed_dt = now_dt
        observed_at = _utc(observed_dt)
        expires_at = _utc(observed_dt + timedelta(seconds=item["max_age_seconds"]))

        suite = run["check_suite_id"]
        cr_matches = [
            cr for cr in head_check_runs
            if cr["name"] == item["check_name"]
            and type(cr.get("check_suite")) is dict
            and cr["check_suite"].get("id") == suite
        ]
        producer_basic_ok = False
        if len(cr_matches) != 1:
            collector_reasons.add("check-run-binding-missing-or-ambiguous")
            app_slug = "UNOBSERVED"
        else:
            check_run = cr_matches[0]
            app = check_run.get("app")
            app_slug = app.get("slug") if type(app) is dict and type(app.get("slug")) is str else "UNOBSERVED"
            status_match = (
                check_run.get("conclusion") == job.get("conclusion")
                and check_run.get("status") == job.get("status")
            )
            if not status_match:
                collector_reasons.add("check-run-job-status-mismatch")
            producer_basic_ok = app_slug == "github-actions" and status_match

        attempt = run["run_attempt"]
        raw_status = _map_job_status(job)
        evidence = []
        evidence_digests = {}
        if raw_status == "SUCCESS_UNVERIFIED":
            status = "UNKNOWN"
            if spec_version == 2 and attempt == 1 and producer_basic_ok and workflow_matches_base and not protected_diff:
                used_adapters.extend(cfg["adapter"] for cfg in item["artifact_adapters"])
                status, evidence, summaries, failures = _adapt_check(
                    client, repo, artifact_cache, trusted_cache, job_log_cache, base_sha,
                    candidate, run, job, head_sha, cid, item, now_dt,
                )
                adapter_summaries.extend(summaries)
                collector_reasons.update(failures)
                if evidence:
                    try:
                        evidence_digests = _register_evidence(
                            repo, cid, run, job, candidate, evidence,
                            evidence_manifest, evidence_contents,
                        )
                    except _CheckBlocked as blocked:
                        evidence_digests = {}
                        status = "UNKNOWN"
                        collector_reasons.add(blocked.reason)
                        adapter_summaries.append({
                            "check_id": cid, "adapter": None, "status": "REJECTED",
                            "reason": blocked.reason,
                        })
            elif protected_diff:
                pass
            elif attempt != 1:
                collector_reasons.add("merge_checkout_binding_unverified")
            elif not workflow_matches_base:
                collector_reasons.add("workflow-modified-in-pr-blocks-evidence")
                if not item.get("artifact_adapters"):
                    collector_reasons.add("evidence_adapters_not_implemented")
            else:
                collector_reasons.add("evidence_adapters_not_implemented")
                collector_reasons.add("merge_checkout_binding_unverified")
        else:
            status = raw_status

        producer = {
            "app_slug": app_slug,
            "workflow_id": run["workflow_id"],
            "workflow_path": path,
            "workflow_sha": merge_blobs[path],
            "run_id": run["id"],
            "run_attempt": attempt,
            "job_id": job["id"],
            "event": run["event"],
            "ref": f"refs/pull/{pr}/merge",
        }
        raw = {
            "candidate": dict(candidate),
            "check_id": cid,
            "check_name": item["check_name"],
            "producer": dict(producer),
            "status": status,
            "evidence_digests": dict(evidence_digests),
            "observed_at": observed_at,
            "expires_at": expires_at,
        }
        rdigest = v.sha(raw)
        receipts_entries[rdigest] = raw
        observations.append(
            {
                "check_id": cid,
                "check_name": item["check_name"],
                "producer": producer,
                "candidate": dict(candidate),
                "status": status,
                "latest_for_candidate": True,
                "attempts": attempt,
                "first_attempt_status": "UNKNOWN" if attempt == 2 else None,
                "first_attempt_receipt_sha256": None,
                "observed_at": observed_at,
                "expires_at": expires_at,
                "expired": False,
                "evidence_digests": dict(evidence_digests),
                "receipt_sha256": rdigest,
            }
        )

    _reverify_candidate(client, repo, pr, spec, candidate, pr_meta)

    snapshot = {
        "version": 1,
        "candidate": dict(candidate),
        "policy_sha256": v.sha(policy),
        "collected_at": now_utc,
        "observations": observations,
        "evidence_manifest": evidence_manifest,
    }
    receipts = {"version": 1, "entries": receipts_entries, "evidence_contents": evidence_contents}
    return candidate, policy, snapshot, receipts, sorted(collector_reasons), sorted(set(used_adapters)), adapter_summaries


def collect_pr_verdict(client, repo, pr, spec, now_utc):
    """Read-only collect + evaluate. Never raises for API/input errors; always blocked."""
    try:
        (
            candidate, policy, snapshot, receipts, collector_reasons,
            used_adapters, adapter_summaries,
        ) = _collect_inputs(client, repo, pr, spec, now_utc)
        policy_sha = v.sha(policy)
        snapshot_sha = v.sha(snapshot)
        v1_out = rv.evaluate_required_verdict(
            policy, snapshot, receipts, policy_sha, snapshot_sha, now_utc
        )
    except (CollectError, rv.v.Invalid) as exc:
        return _blocked_shell(str(exc), calls=getattr(client, "calls", []), online=getattr(client, "online", False))
    except (ValueError, TypeError, KeyError, OSError, RecursionError):
        return _blocked_shell(
            "collector-internal-invalid-input",
            calls=getattr(client, "calls", []), online=getattr(client, "online", False),
        )

    all_reasons = sorted(set(collector_reasons) | {STAGE_REASON})
    v1_green = bool(v1_out.get("evidence_complete_and_green"))
    final_green = False  # R6 read-only stage never authorizes/publishes
    final_verdict = FINAL_STAGE_VERDICT if v1_green else v1_out.get("verdict", "BLOCKED_INCOMPLETE_EVIDENCE")
    blocking = set(v1_out.get("blocking_categories", []))
    if v1_green:
        blocking.add(FINAL_STAGE_VERDICT)
    all_checks_pass = bool(v1_out.get("checks")) and all(
        item.get("verdict") == "PASS" for item in v1_out.get("checks", {}).values()
    )
    binding_state = "VERIFIED_FOR_ALL_REQUIRED_CHECKS" if all_checks_pass else "UNVERIFIED"
    global_reasons = sorted(set(v1_out.get("global_reasons", [])) | set(all_reasons))
    return {
        "version": 2,
        "protocol": PROTOCOL,
        "gate_name": "CI / Required Verdict",
        "shadow_only": True,
        "merge_authorized": False,
        "replace_existing_checks": False,
        "publish_check_run": False,
        "check_run_published": False,
        "verdict": final_verdict,
        "evidence_complete_and_green": final_green,
        "blocking_categories": sorted(blocking),
        "global_reasons": global_reasons,
        "collector_reasons": all_reasons,
        "candidate": candidate,
        "evaluated_at": now_utc,
        "policy_spec_sha256": v.sha(spec),
        "policy_sha256": policy_sha,
        "snapshot_sha256": snapshot_sha,
        "verdict_v1": v1_out,
        "collection": _collection_meta(
            getattr(client, "calls", []), getattr(client, "online", False),
            used_adapters, adapter_summaries, binding_state,
        ),
    }


def main(argv=None):
    p = argparse.ArgumentParser(description="Read-only CI 2.1 Required Verdict collector (protocol v2 R6).")
    p.add_argument("--repo", required=True)
    p.add_argument("--pr", type=int, required=True)
    p.add_argument("--policy-spec", required=True)
    p.add_argument("--now-utc", required=True)
    p.add_argument("--timeout", type=int, default=15)
    p.add_argument("--max-requests", type=int, default=MAX_REQUESTS)
    a = p.parse_args(argv)
    token = os.environ.get("GH_TOKEN") or os.environ.get("GITHUB_TOKEN")
    try:
        spec = v.read(a.policy_spec)
        _parse_ts(a.now_utc)
        client = ReadOnlyGitHubClient(token=token, timeout=a.timeout, max_requests=a.max_requests)
    except (ValueError, OSError, RecursionError) as exc:
        reason = str(exc) if isinstance(exc, rv.v.Invalid) else "invalid-input"
        out = _blocked_shell(reason)
    else:
        out = collect_pr_verdict(client, a.repo, a.pr, spec, a.now_utc)
    print(json.dumps(out, sort_keys=True, separators=(",", ":"), ensure_ascii=True))
    return 0 if out["evidence_complete_and_green"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
