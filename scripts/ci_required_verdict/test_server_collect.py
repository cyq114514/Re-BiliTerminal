"""Offline fixtures for CI 2.1 Phase 4 read-only server collector (protocol v2)."""
import base64
import copy
import hashlib
import io
import json
import sys
import unittest
import warnings
import zipfile
from pathlib import Path
from urllib.parse import urlencode

ROOT = Path(__file__).resolve().parents[2]
for rel in ("scripts/ci_release_guard", "scripts/ci_required_verdict"):
    p = str(ROOT / rel)
    if p not in sys.path:
        sys.path.insert(0, p)

import required_verdict as rv
import server_collect as sc

REPO = "cyq114514/Re-BiliTerminal"
PR = 512
BASE = "1" * 40
HEAD = "2" * 40
MERGE = "3" * 40
TREE = "4" * 40
BLOB = "5" * 40
NOW = "2027-01-01T12:00:00Z"
CREATED = "2027-01-01T11:40:00Z"
COMPLETED = "2027-01-01T11:45:00Z"
WF_PATH = ".github/workflows/ci.yml"
WF_ID = 1001
RUN_ID = 9001
RUN_NUMBER = 1639
REPO_ID = 1367321164
SUITE_ID = 555
CHECKS = ("规范与环境检查", "JVM 单元测试")


def default_spec():
    return {
        "version": 1,
        "base_branch": "main",
        "required_checks": {
            "checks": {
                "check_name": CHECKS[0],
                "workflow_path": WF_PATH,
                "required_evidence": ["repo_checks"],
                "max_age_seconds": 3600,
                "allow_infra_retry": False,
            },
            "unit-test": {
                "check_name": CHECKS[1],
                "workflow_path": WF_PATH,
                "required_evidence": ["junit_xml"],
                "max_age_seconds": 3600,
                "allow_infra_retry": False,
            },
        },
    }


def default_routes():
    def contents(sha):
        return f"/repos/{REPO}/contents/{WF_PATH}?" + urlencode({"ref": sha})

    jobs = []
    for i, name in enumerate(CHECKS):
        jobs.append({
            "id": 7001 + i,
            "name": name,
            "status": "completed",
            "conclusion": "success",
            "run_id": RUN_ID,
            "run_attempt": 1,
            "head_sha": HEAD,
            "workflow_name": "CI",
            "started_at": CREATED,
            "completed_at": COMPLETED,
            "steps": [],
        })
    check_runs = []
    for i, name in enumerate(CHECKS):
        check_runs.append({
            "id": 8001 + i,
            "name": name,
            "status": "completed",
            "conclusion": "success",
            "app": {"slug": "github-actions"},
            "check_suite": {"id": SUITE_ID},
        })
    runs_query = urlencode({"event": "pull_request", "head_sha": HEAD, "per_page": 100})
    return {
        f"/repos/{REPO}/pulls/{PR}": {
            "number": PR,
            "state": "open",
            "draft": False,
            "merged": False,
            "merge_commit_sha": MERGE,
            "base": {"ref": "main", "sha": BASE, "repo": {"id": REPO_ID, "full_name": REPO}},
            "head": {"ref": "feat/test", "sha": HEAD, "repo": {"id": REPO_ID, "full_name": REPO}},
        },
        f"/repos/{REPO}/git/commits/{MERGE}": {
            "sha": MERGE,
            "tree": {"sha": TREE},
            "parents": [{"sha": BASE}, {"sha": HEAD}],
        },
        f"/repos/{REPO}/git/ref/heads/main": {
            "ref": "refs/heads/main",
            "object": {"sha": BASE},
        },
        f"/repos/{REPO}/actions/workflows?per_page=100": {
            "total_count": 1,
            "workflows": [{"id": WF_ID, "path": WF_PATH, "state": "active", "name": "CI"}],
        },
        contents(BASE): {"type": "file", "path": WF_PATH, "sha": BLOB, "encoding": "base64", "content": ""},
        contents(MERGE): {"type": "file", "path": WF_PATH, "sha": BLOB, "encoding": "base64", "content": ""},
        f"/repos/{REPO}/actions/runs?{runs_query}": {
            "total_count": 1,
            "workflow_runs": [{
                "id": RUN_ID,
                "workflow_id": WF_ID,
                "name": "CI",
                "path": WF_PATH,
                "event": "pull_request",
                "head_sha": HEAD,
                "head_branch": "feat/test",
                "run_number": RUN_NUMBER,
                "check_suite_id": SUITE_ID,
                "run_attempt": 1,
                "status": "completed",
                "conclusion": "success",
                "created_at": CREATED,
                "updated_at": COMPLETED,
                "repository": {"id": REPO_ID, "full_name": REPO},
                "head_repository": {"id": REPO_ID, "full_name": REPO},
            }],
        },
        f"/repos/{REPO}/actions/runs/{RUN_ID}/attempts/1/jobs?per_page=100": {
            "total_count": len(jobs),
            "jobs": jobs,
        },
        f"/repos/{REPO}/commits/{HEAD}/check-runs?per_page=100": {
            "total_count": len(check_runs),
            "check_runs": check_runs,
        },
        f"/repos/{REPO}/commits/{MERGE}/check-runs?per_page=100": {
            "total_count": 0,
            "check_runs": [],
        },
        f"/repos/{REPO}/git/trees/{BASE}?recursive=1": {
            "sha": BASE, "truncated": False, "tree": [],
        },
        f"/repos/{REPO}/git/trees/{MERGE}?recursive=1": {
            "sha": MERGE, "truncated": False, "tree": [],
        },
    }


class FakeTransport:
    def __init__(self, routes):
        self.routes = routes
        self.seen = []

    def __call__(self, path):
        self.seen.append(path)
        if path not in self.routes:
            return 404, b'{"message":"Not Found"}'
        value = self.routes[path]
        if isinstance(value, tuple):
            return value
        return 200, json.dumps(value, sort_keys=True, ensure_ascii=False).encode("utf-8")


def collect(routes=None, spec=None, pr=PR, now=NOW, token=None):
    transport = FakeTransport(routes if routes is not None else default_routes())
    client = sc.ReadOnlyGitHubClient(token=token, transport=transport)
    result = sc.collect_pr_verdict(client, REPO, pr, spec if spec is not None else default_spec(), now)
    return client, result


class SecondCallTransport(FakeTransport):
    def __init__(self, routes, target, second_value):
        super().__init__(routes)
        self.target = target
        self.second_value = second_value
        self.count = 0

    def __call__(self, path):
        if path == self.target:
            self.count += 1
            if self.count >= 2:
                return 200, json.dumps(self.second_value, sort_keys=True).encode("utf-8")
        return super().__call__(path)


def make_zip(entries):
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", compression=zipfile.ZIP_DEFLATED) as z:
        for name, data in entries.items():
            info = zipfile.ZipInfo(name, date_time=(2027, 1, 1, 0, 0, 0))
            info.external_attr = 0o644 << 16
            z.writestr(info, data)
    return buf.getvalue()


def add_artifact_routes(routes, name, artifact_id, raw, *, expired=False,
                        created_at=COMPLETED, updated_at=None, expires_at="2027-01-08T11:45:00Z"):
    digest = "sha256:" + hashlib.sha256(raw).hexdigest()
    routes[f"/repos/{REPO}/actions/runs/{RUN_ID}/artifacts?per_page=100"] = {
        "total_count": 1,
        "artifacts": [{
            "id": artifact_id,
            "name": name,
            "size_in_bytes": len(raw),
            "digest": digest,
            "expired": expired,
            "created_at": created_at,
            "updated_at": created_at if updated_at is None else updated_at,
            "expires_at": expires_at,
            "workflow_run": {
                "id": RUN_ID,
                "head_sha": HEAD,
                "head_branch": "feat/test",
                "repository_id": REPO_ID,
                "head_repository_id": REPO_ID,
            },
        }],
    }
    routes[f"/repos/{REPO}/actions/artifacts/{artifact_id}/zip"] = (200, raw)
    return routes


def add_upload_step(routes, job_index, step_name, start, end):
    jobs_key = f"/repos/{REPO}/actions/runs/{RUN_ID}/attempts/1/jobs?per_page=100"
    routes[jobs_key]["jobs"][job_index]["steps"] = [{
        "number": 1, "name": step_name, "status": "completed", "conclusion": "success",
        "started_at": start, "completed_at": end,
    }, {
        "number": 2, "name": "检出代码", "status": "completed", "conclusion": "success",
        "started_at": CREATED, "completed_at": "2027-01-01T11:40:10Z",
    }]
    return routes


def attach_job_log(routes, job_id, *, merge=MERGE, pr=PR, upload_step=None,
                   artifact_name=None, artifact_id=None, raw=None,
                   upload_ts=COMPLETED, extra_lines=()):
    lines = [
        "2027-01-01T11:40:02Z ##[group]Run actions/checkout@v4",
        f"2027-01-01T11:40:03Z --depth=1 origin +{merge}:refs/remotes/pull/{pr}/merge",
        f"2027-01-01T11:40:04Z  * [new ref]         {merge} -> pull/{pr}/merge",
        "2027-01-01T11:40:04Z /usr/bin/git checkout --progress --force refs/remotes/pull/%d/merge" % pr,
        f"2027-01-01T11:40:05Z HEAD is now at {merge[:7]} Merge test into base",
    ]
    if upload_step is not None:
        digest = hashlib.sha256(raw).hexdigest()
        size = len(raw)
        lines += [
            f"{upload_ts} Artifact {artifact_name}.zip successfully finalized. Artifact ID {artifact_id}",
            f"{upload_ts} SHA256 digest of uploaded artifact zip is {digest}",
            f"{upload_ts} Uploaded bytes {size}",
            f"{upload_ts} Artifact {artifact_name} has been successfully uploaded! "
            f"Final size is {size} bytes. Artifact ID is {artifact_id}",
        ]
    for ts, content in extra_lines:
        lines.append(f"{ts} {content}")
    routes[f"/repos/{REPO}/actions/jobs/{job_id}/logs"] = (200, "\n".join(lines).encode("utf-8"))
    return routes


def checks_step_lines():
    return [
        ("2027-01-01T11:41:05Z", "./scripts/check-env.sh"),
        ("2027-01-01T11:41:05Z", "./scripts/check-repo.sh"),
        ("2027-01-01T11:41:05Z", "./scripts/check-links.sh"),
        ("2027-01-01T11:41:05Z", "./scripts/validate-ci.sh"),
        ("2027-01-01T11:41:05Z", "./scripts/check-tests.sh"),
        ("2027-01-01T11:41:05Z",
         "python3 -B -m unittest discover -s scripts/ui -p 'test_*.py'"),
        ("2027-01-01T11:41:10Z", "环境可用。下一步：scripts/check-repo.sh 检查仓库规范。"),
        ("2027-01-01T11:41:20Z", "仓库规范检查通过。"),
        ("2027-01-01T11:41:30Z", "相对链接检查通过。"),
        ("2027-01-01T11:41:40Z", "CI 配置静态检查通过。"),
        ("2027-01-01T11:41:50Z", "测试体系不变量检查通过。"),
        ("2027-01-01T11:42:10Z", "Ran 2 tests in 0.5s"),
        ("2027-01-01T11:42:11Z", "OK"),
    ]


def add_tree_routes(routes, base_entries, merge_entries, *, truncated=False):
    for ref, entries, flag in ((BASE, base_entries, False), (MERGE, merge_entries, truncated)):
        routes[f"/repos/{REPO}/git/trees/{ref}?recursive=1"] = {
            "sha": ref,
            "truncated": flag,
            "tree": [
                {"path": path, "mode": "100644", "type": "blob", "sha": sha}
                for path, sha in sorted(entries.items())
            ],
        }
    return routes


def add_trusted_file(routes, path, text, ref=BASE):
    raw = text.encode("utf-8")
    sha = hashlib.sha1(b"blob %d\0" % len(raw) + raw).hexdigest()
    queried = f"/repos/{REPO}/contents/{path}?" + urlencode({"ref": ref})
    routes[queried] = {
        "type": "file", "path": path, "sha": sha, "encoding": "base64",
        "content": base64.b64encode(raw).decode("ascii"),
    }
    return routes


def debug_pair_zip():
    app, test = b"app-debug-bytes", b"androidTest-bytes"
    doc = {
        "schema": 1, "sha": MERGE, "tree": TREE,
        "run_id": str(RUN_ID), "attempt": "1",
        "sha256": {
            "debug/app-debug.apk": hashlib.sha256(app).hexdigest(),
            "androidTest/debug/app-debug-androidTest.apk": hashlib.sha256(test).hexdigest(),
        },
    }
    return make_zip({
        "debug/app-debug.apk": app,
        "androidTest/debug/app-debug-androidTest.apk": test,
        "ci-debug-subject.json": json.dumps(doc, sort_keys=True).encode("utf-8"),
    })


def junit_zip():
    xml = (
        b'<testsuite name="com.ExampleTest" tests="2" skipped="0" failures="0" errors="0" time="0.2">'
        b'<testcase name="one" classname="com.ExampleTest" time="0.1"/>'
        b'<testcase name="two" classname="com.ExampleTest" time="0.1"/>'
        b"</testsuite>"
    )
    return make_zip({
        "test-results/testDebugUnitTest/TEST-com.ExampleTest.xml": xml,
        "reports/tests/testDebugUnitTest/index.html": b"<html></html>",
    })


def adapter_spec(check_id, check_name, role, evidence, adapter):
    return {
        "version": 2,
        "base_branch": "main",
        "protected_paths": list(sc.TRUSTED_PROTECTED_PATHS),
        "required_checks": {
            check_id: {
                "check_name": check_name,
                "workflow_path": WF_PATH,
                "required_evidence": [evidence],
                "max_age_seconds": 3600,
                "allow_infra_retry": False,
                "artifact_adapters": [adapter],
            }
        },
    }


class ServerCollectorTests(unittest.TestCase):
    def test_happy_api_shape_still_fails_closed_without_binding_or_adapters(self):
        client, out = collect(token="ghp_SECRET_TOKEN_123")
        self.assertEqual(out["version"], 2)
        self.assertEqual(out["protocol"], sc.PROTOCOL)
        self.assertTrue(out["shadow_only"])
        self.assertFalse(out["merge_authorized"])
        self.assertFalse(out["replace_existing_checks"])
        self.assertFalse(out["publish_check_run"])
        self.assertFalse(out["check_run_published"])
        self.assertFalse(out["evidence_complete_and_green"])
        self.assertEqual(out["verdict"], "BLOCKED_INCOMPLETE_EVIDENCE")
        self.assertIn("evidence_adapters_not_implemented", out["collector_reasons"])
        self.assertIn("merge_checkout_binding_unverified", out["collector_reasons"])
        self.assertFalse(out["collection"]["online_read_performed"])
        self.assertFalse(out["collection"]["check_run_write_attempted"])
        v1 = out["verdict_v1"]
        self.assertEqual(v1["verdict"], "BLOCKED_INCOMPLETE_EVIDENCE")
        self.assertEqual(v1["online_server_fetch"], "NOT_RUN")
        for cid in ("checks", "unit-test"):
            item = v1["checks"][cid]
            self.assertEqual(item["status"], "UNKNOWN")
            self.assertIn("non-passing-status:UNKNOWN", item["reasons"])
            self.assertIn("missing-required-evidence-digests", item["reasons"])
        self.assertTrue(out["collection"]["requests"])
        for call in out["collection"]["requests"]:
            self.assertEqual(call["method"], "GET")
            self.assertTrue(call["path"].startswith(f"/repos/{REPO}/"))
            self.assertEqual(call["status"], 200)
            self.assertEqual(len(call["body_sha256"]), 64)
        self.assertNotIn("ghp_SECRET_TOKEN_123", json.dumps(out))
        client_text = json.dumps(client.calls)
        self.assertNotIn("ghp_SECRET_TOKEN_123", client_text)
        self.assertTrue(any("/pulls/512" in call["path"] for call in client.calls))

    def test_get_only_path_validation_and_http_errors_never_leak_token(self):
        client = sc.ReadOnlyGitHubClient(token="ghp_SECRET_TOKEN_123", transport=FakeTransport({}))
        for verb in ("post", "put", "patch", "delete", "request_write"):
            self.assertFalse(hasattr(client, verb))
        for bad in (
            "https://api.github.com/repos/a/b",
            "/repos/../etc",
            "/repos/a/../b",
            "/repos/a/b?access_token=1",
            "/repos/a/b?per_page=1&per_page=2",
            "/repos/a/b#frag",
        ):
            with self.assertRaises((sc.CollectError, rv.v.Invalid)):
                client.get_json(bad)

        client302 = sc.ReadOnlyGitHubClient(
            token="ghp_SECRET_TOKEN_123",
            transport=FakeTransport({f"/repos/{REPO}/pulls/{PR}": (302, b"")}),
        )
        out302 = sc.collect_pr_verdict(client302, REPO, PR, default_spec(), NOW)
        self.assertEqual(out302["verdict"], "BLOCKED_INCOMPLETE_EVIDENCE")
        self.assertIn("http-302", out302["global_reasons"])
        self.assertEqual(out302["collection"]["requests"], [])
        self.assertNotIn("ghp_SECRET_TOKEN_123", json.dumps(out302))

        client500 = sc.ReadOnlyGitHubClient(
            token="ghp_SECRET_TOKEN_123",
            transport=FakeTransport({f"/repos/{REPO}/pulls/{PR}": (500, b"secret body")}),
        )
        out500 = sc.collect_pr_verdict(client500, REPO, PR, default_spec(), NOW)
        self.assertIn("http-500", out500["global_reasons"])
        self.assertNotIn("secret body", json.dumps(out500))
        self.assertNotIn("ghp_SECRET_TOKEN_123", json.dumps(out500))

    def test_merge_parents_mismatch_and_pr_identity_errors_block(self):
        routes = default_routes()
        routes[f"/repos/{REPO}/git/commits/{MERGE}"]["parents"][1] = {"sha": "f" * 40}
        _client, out = collect(routes)
        self.assertFalse(out["evidence_complete_and_green"])
        self.assertIn("pr-base-head-merge-parent-mismatch", out["global_reasons"])
        self.assertNotIn("verdict_v1", out)

        _c2, out2 = collect(default_routes(), pr=0)
        self.assertIn("invalid-pr-number", out2["global_reasons"])
        routes_mismatch = default_routes()
        routes_mismatch[f"/repos/{REPO}/pulls/{PR + 1}"] = copy.deepcopy(
            routes_mismatch[f"/repos/{REPO}/pulls/{PR}"]
        )
        _c3, out3 = collect(routes_mismatch, pr=PR + 1)
        self.assertIn("pr-number-mismatch", out3["global_reasons"])
        _c4, out4 = collect(default_routes(), spec={"version": 1, "base_branch": "main",
                                                    "required_checks": {}, "extra": True})
        self.assertIn("unexpected-schema", out4["global_reasons"])

    def test_workflow_blob_changed_in_pr_fails_base_pin(self):
        routes = default_routes()
        merge_contents = next(k for k in routes if f"/contents/{WF_PATH}" in k and MERGE in k)
        routes[merge_contents]["sha"] = "f" * 40
        _client, out = collect(routes)
        self.assertFalse(out["evidence_complete_and_green"])
        v1 = out["verdict_v1"]
        reasons = v1["checks"]["checks"]["reasons"]
        self.assertIn("untrusted-workflow-sha", reasons)
        self.assertEqual(v1["checks"]["checks"]["verdict"], "BLOCKED_UNTRUSTED_PRODUCER")
        self.assertEqual(out["policy_sha256"], v1["policy_sha256"])

    def test_truncated_inventory_missing_job_and_attempt_budget_block(self):
        routes = default_routes()
        runs_key = next(k for k in routes if "/actions/runs?" in k)
        routes[runs_key]["total_count"] = 2
        _c, out = collect(routes)
        self.assertIn("run-inventory-truncated", out["global_reasons"])
        self.assertFalse(out["evidence_complete_and_green"])

        routes = default_routes()
        jobs_key = next(k for k in routes if "/jobs?" in k)
        routes[jobs_key]["total_count"] = 3
        _c, out = collect(routes)
        self.assertIn("job-inventory-truncated", out["global_reasons"])

        routes = default_routes()
        head_key = f"/repos/{REPO}/commits/{HEAD}/check-runs?per_page=100"
        routes[head_key]["total_count"] = 17
        _c, out = collect(routes)
        self.assertIn("check-run-inventory-truncated", out["global_reasons"])

        routes = default_routes()
        routes[jobs_key]["jobs"] = [j for j in routes[jobs_key]["jobs"] if j["name"] == CHECKS[0]]
        routes[jobs_key]["total_count"] = 1
        head_key = f"/repos/{REPO}/commits/{HEAD}/check-runs?per_page=100"
        routes[head_key]["check_runs"] = [
            cr for cr in routes[head_key]["check_runs"] if cr["name"] == CHECKS[0]
        ]
        routes[head_key]["total_count"] = 1
        _c, out = collect(routes)
        self.assertEqual(out["verdict_v1"]["checks"]["unit-test"]["verdict"], "BLOCKED_MISSING")
        self.assertFalse(out["evidence_complete_and_green"])

        routes = default_routes()
        routes[runs_key]["workflow_runs"][0]["run_attempt"] = 3
        _c, out = collect(routes)
        self.assertIn("run-attempt-exceeds-budget", out["global_reasons"])

    def test_duplicate_names_and_check_run_job_mismatch_are_blocked(self):
        routes = default_routes()
        jobs_key = next(k for k in routes if "/jobs?" in k)
        routes[jobs_key]["jobs"].append(copy.deepcopy(routes[jobs_key]["jobs"][0]))
        routes[jobs_key]["jobs"][-1]["id"] = 7999
        routes[jobs_key]["total_count"] = 3
        _c, out = collect(routes)
        self.assertIn("duplicate-job-name", out["collector_reasons"])
        self.assertFalse(out["evidence_complete_and_green"])

        routes = default_routes()
        head_key = f"/repos/{REPO}/commits/{HEAD}/check-runs?per_page=100"
        routes[head_key]["check_runs"].append({
            "id": 8999,
            "name": CHECKS[0],
            "status": "completed",
            "conclusion": "success",
            "app": {"slug": "github-actions"},
            "check_suite": {"id": SUITE_ID},
        })
        routes[head_key]["total_count"] = 3
        _c, out = collect(routes)
        self.assertIn("duplicate-check-run-name-head", out["collector_reasons"])
        self.assertFalse(out["evidence_complete_and_green"])

        routes = default_routes()
        routes[head_key]["check_runs"][0]["conclusion"] = "failure"
        _c, out = collect(routes)
        self.assertIn("check-run-job-status-mismatch", out["collector_reasons"])
        self.assertFalse(out["evidence_complete_and_green"])

    def test_attempt_two_status_mapping_and_timestamp_validation(self):
        routes = default_routes()
        runs_key = next(k for k in routes if "/actions/runs?" in k)
        jobs_key = next(k for k in routes if "/attempts/1/jobs?" in k)
        routes[runs_key]["workflow_runs"][0]["run_attempt"] = 2
        for job in routes[jobs_key]["jobs"]:
            job["run_attempt"] = 2
        jobs_key2 = f"/repos/{REPO}/actions/runs/{RUN_ID}/attempts/2/jobs?per_page=100"
        routes[jobs_key2] = routes.pop(jobs_key)
        _c, out = collect(routes)
        self.assertEqual(out["verdict_v1"]["checks"]["checks"]["attempts"], 2)
        self.assertEqual(out["verdict_v1"]["checks"]["checks"]["first_attempt_status"], "UNKNOWN")
        self.assertIn("missing-first-attempt-raw-receipt", out["verdict_v1"]["checks"]["checks"]["reasons"])
        self.assertFalse(out["evidence_complete_and_green"])

        routes = default_routes()
        jobs_key = next(k for k in routes if "/jobs?" in k)
        routes[jobs_key]["jobs"][0]["conclusion"] = "skipped"
        routes[jobs_key]["jobs"][0]["status"] = "completed"
        head_key = f"/repos/{REPO}/commits/{HEAD}/check-runs?per_page=100"
        routes[head_key]["check_runs"][0]["conclusion"] = "skipped"
        _c, out = collect(routes)
        self.assertEqual(out["verdict_v1"]["checks"]["checks"]["status"], "SKIPPED")
        self.assertFalse(out["evidence_complete_and_green"])

        routes = default_routes()
        routes[jobs_key]["jobs"][0]["completed_at"] = "not-a-timestamp"
        _c, out = collect(routes)
        self.assertIn("invalid-timestamp", out["global_reasons"])
        self.assertFalse(out["evidence_complete_and_green"])

    def test_malformed_json_duplicate_keys_and_bad_transport_status_block(self):
        class RawTransport:
            def __init__(self, raw):
                self.raw = raw

            def __call__(self, path):
                return 200, self.raw

        client = sc.ReadOnlyGitHubClient(transport=RawTransport(b'{"a":1,"a":2}'))
        out = sc.collect_pr_verdict(client, REPO, PR, default_spec(), NOW)
        self.assertIn("duplicate-key", out["global_reasons"])
        self.assertFalse(out["evidence_complete_and_green"])

        client2 = sc.ReadOnlyGitHubClient(transport=RawTransport(b"not json"))
        out2 = sc.collect_pr_verdict(client2, REPO, PR, default_spec(), NOW)
        self.assertIn("malformed-json", out2["global_reasons"])

        client3 = sc.ReadOnlyGitHubClient(transport=lambda path: ("200", b"{}"))
        out3 = sc.collect_pr_verdict(client3, REPO, PR, default_spec(), NOW)
        self.assertIn("invalid-transport-status", out3["global_reasons"])
        self.assertFalse(out3["evidence_complete_and_green"])


class ServerCollectorR2Tests(unittest.TestCase):
    def test_closed_or_merged_pr_rejected_before_evaluation(self):
        for field, value in (("state", "closed"), ("merged", True), ("state", "merged")):
            with self.subTest(field=field, value=value):
                routes = default_routes()
                routes[f"/repos/{REPO}/pulls/{PR}"][field] = value
                _client, out = collect(routes)
                self.assertFalse(out["evidence_complete_and_green"])
                self.assertIn("pr-closed-or-merged", out["global_reasons"])
                self.assertNotIn("verdict_v1", out)
                self.assertFalse(out["merge_authorized"])
                self.assertFalse(out["publish_check_run"])

    def test_current_base_ref_mismatch_blocks(self):
        routes = default_routes()
        routes[f"/repos/{REPO}/git/ref/heads/main"]["object"]["sha"] = "f" * 40
        _client, out = collect(routes)
        self.assertIn("candidate-base-ref-mismatch", out["global_reasons"])
        self.assertFalse(out["evidence_complete_and_green"])
        self.assertNotIn("verdict_v1", out)

    def test_candidate_or_base_ref_change_during_collection_blocks(self):
        pull_key = f"/repos/{REPO}/pulls/{PR}"
        changed_pr = copy.deepcopy(default_routes()[pull_key])
        changed_pr["head"]["sha"] = "f" * 40
        transport = SecondCallTransport(default_routes(), pull_key, changed_pr)
        out = sc.collect_pr_verdict(
            sc.ReadOnlyGitHubClient(transport=transport), REPO, PR, default_spec(), NOW
        )
        self.assertIn("candidate-identity-changed-during-collection", out["global_reasons"])
        self.assertFalse(out["evidence_complete_and_green"])

        base_key = f"/repos/{REPO}/git/ref/heads/main"
        changed_ref = copy.deepcopy(default_routes()[base_key])
        changed_ref["object"]["sha"] = "f" * 40
        transport2 = SecondCallTransport(default_routes(), base_key, changed_ref)
        out2 = sc.collect_pr_verdict(
            sc.ReadOnlyGitHubClient(transport=transport2), REPO, PR, default_spec(), NOW
        )
        self.assertIn("base-ref-changed-during-collection", out2["global_reasons"])
        self.assertFalse(out2["evidence_complete_and_green"])

        merge_key = f"/repos/{REPO}/git/commits/{MERGE}"
        changed_commit = copy.deepcopy(default_routes()[merge_key])
        changed_commit["tree"]["sha"] = "f" * 40
        transport3 = SecondCallTransport(default_routes(), merge_key, changed_commit)
        out3 = sc.collect_pr_verdict(
            sc.ReadOnlyGitHubClient(transport=transport3), REPO, PR, default_spec(), NOW
        )
        self.assertIn("candidate-identity-changed-during-collection", out3["global_reasons"])
        self.assertFalse(out3["evidence_complete_and_green"])

    def test_encoded_traversal_and_slash_paths_rejected(self):
        client = sc.ReadOnlyGitHubClient(transport=FakeTransport({}))
        for bad in (
            "/repos/a/b%2e%2e/c",
            "/repos/a/%2e%2e/b",
            "/repos/a/b%2fc",
            "/repos/a/b%2Fc",
            "/repos/a%5c..%5cb",
            "/repos/a/b/..%2f",
            "/repos/a/b?ref=%2e%2e%2fmain",
        ):
            with self.subTest(bad=bad):
                with self.assertRaises((sc.CollectError, rv.v.Invalid)):
                    client.get_json(bad)

    def test_artifact_storage_redirect_allowlist(self):
        for ok in (
            "https://abc.blob.core.windows.net/container/object?sig=1",
            "https://pipelines.actions.githubusercontent.com/abc/def?sig=1",
        ):
            self.assertEqual(sc._storage_url(ok), ok)
        for bad in (
            "http://abc.blob.core.windows.net/x",
            "https://evil.example/x",
            "https://abc.blob.core.windows.net.evil.example/x",
            "https://user:pass@abc.blob.core.windows.net/x",
            "https://abc.blob.core.windows.net/x#frag",
            "https://abc.blob.core.windows.net/x\\y",
            "https://abc.blob.core.windows.net/x y",
            None,
        ):
            with self.subTest(bad=bad):
                with self.assertRaises(sc.CollectError):
                    sc._storage_url(bad)

    def _debug_routes(self, raw=None, expired=False, artifact_id=9001):
        routes = default_routes()
        jobs_key = f"/repos/{REPO}/actions/runs/{RUN_ID}/attempts/1/jobs?per_page=100"
        routes[jobs_key]["jobs"][0]["name"] = "编译自检（Debug）"
        head_key = f"/repos/{REPO}/commits/{HEAD}/check-runs?per_page=100"
        routes[head_key]["check_runs"][0]["name"] = "编译自检（Debug）"
        raw = debug_pair_zip() if raw is None else raw
        add_artifact_routes(routes, "Re-BiliTerminal-debug", artifact_id, raw, expired=expired)
        add_upload_step(routes, 0, "上传 Debug 包与 UI 测试 APK",
                        "2027-01-01T11:44:50Z", COMPLETED)
        attach_job_log(routes, 7001, upload_step="上传 Debug 包与 UI 测试 APK",
                       artifact_name="Re-BiliTerminal-debug", artifact_id=artifact_id, raw=raw)
        return routes, raw

    def _debug_spec(self):
        return adapter_spec(
            "build", "编译自检（Debug）", "apk_pair", "apk_pair",
            {"adapter": "debug_pair", "artifact_name": "Re-BiliTerminal-debug",
             "role": "apk_pair", "upload_step": "上传 Debug 包与 UI 测试 APK"},
        )

    def test_debug_pair_adapter_verifies_check_but_stage_never_authorizes(self):
        routes, raw = self._debug_routes()
        _client, out = collect(routes, self._debug_spec())
        self.assertFalse(out["evidence_complete_and_green"])
        self.assertEqual(out["verdict"], sc.FINAL_STAGE_VERDICT)
        self.assertTrue(out["verdict_v1"]["evidence_complete_and_green"])
        self.assertEqual(out["verdict_v1"]["verdict"], "SHADOW_READY")
        check = out["verdict_v1"]["checks"]["build"]
        self.assertEqual(check["status"], "PASS")
        self.assertEqual(check["verdict"], "PASS")
        self.assertEqual(out["collector_reasons"], [sc.STAGE_REASON])
        self.assertEqual(out["collection"]["adapters_used"], ["debug_pair"])
        self.assertEqual(out["collection"]["merge_checkout_binding"], "VERIFIED_FOR_ALL_REQUIRED_CHECKS")
        self.assertEqual(out["collection"]["adapter_results"][0]["status"], "VERIFIED")
        paths = [r["path"] for r in out["collection"]["requests"]]
        self.assertTrue(any(p.endswith("/artifacts?per_page=100") for p in paths))
        self.assertTrue(any(p.endswith("/artifacts/9001/zip") for p in paths))
        self.assertTrue(all(r["method"] == "GET" for r in out["collection"]["requests"]))
        artifact_calls = [
            r for r in out["collection"]["requests"] if r["path"].endswith("/artifacts/9001/zip")
        ]
        self.assertEqual(len(artifact_calls), 1)
        self.assertEqual(artifact_calls[0]["body_sha256"], hashlib.sha256(raw).hexdigest())
        self.assertFalse(out["publish_check_run"])
        self.assertFalse(out["check_run_published"])

    def test_junit_adapter_uses_checkout_log_as_merge_binding(self):
        routes = default_routes()
        raw = junit_zip()
        add_artifact_routes(routes, "unit-test-results", 9002, raw)
        add_upload_step(routes, 1, "上传测试报告（XML + HTML）",
                        "2027-01-01T11:44:50Z", COMPLETED)
        attach_job_log(routes, 7002, upload_step="上传测试报告（XML + HTML）",
                       artifact_name="unit-test-results", artifact_id=9002, raw=raw)
        add_trusted_file(
            routes, "scripts/ci_required_verdict/jvm_unit_test_inventory.json",
            json.dumps({"version": 1, "required_methods": [
                "com.ExampleTest#one", "com.ExampleTest#two"], "allowed_skips": {}}),
        )
        spec = adapter_spec(
            "unit-test", "JVM 单元测试", "junit_xml", "junit_xml",
            {
                "adapter": "junit_xml", "artifact_name": "unit-test-results",
                "role": "junit_xml", "entry_prefix": "test-results/testDebugUnitTest/",
                "upload_step": "上传测试报告（XML + HTML）",
                "inventory_path": "scripts/ci_required_verdict/jvm_unit_test_inventory.json",
            },
        )
        _client, out = collect(routes, spec)
        self.assertEqual(out["verdict"], "BLOCKED_INCOMPLETE_EVIDENCE")
        self.assertFalse(out["evidence_complete_and_green"])
        self.assertEqual(out["verdict_v1"]["verdict"], "BLOCKED_INCOMPLETE_EVIDENCE")
        check = out["verdict_v1"]["checks"]["unit-test"]
        self.assertEqual(check["status"], "UNKNOWN")
        self.assertNotIn("missing-required-evidence-digests", check["reasons"])
        self.assertIn("evidence-unauthenticated:junit_xml", out["collector_reasons"])
        self.assertIn(sc.STAGE_REASON, out["collector_reasons"])
        result = out["collection"]["adapter_results"][0]
        self.assertEqual(result["status"], "VERIFIED")
        self.assertEqual(result["execution_authentication"], "UNAUTHENTICATED_LOG_ONLY")
        self.assertEqual(result["cases"], 2)
        self.assertEqual(result["passed"], 2)
        self.assertEqual(result["xml_files"], 1)
        self.assertEqual(out["collection"]["adapters_used"], ["junit_xml"])
        self.assertEqual(out["collection"]["merge_checkout_binding"], "UNVERIFIED")

    def test_adapter_expired_missing_truncated_and_download_mismatch_block(self):
        routes, raw = self._debug_routes(expired=True)
        _c, out = collect(routes, self._debug_spec())
        self.assertEqual(out["verdict_v1"]["checks"]["build"]["status"], "UNKNOWN")
        self.assertIn("evidence-adapter-failed:debug_pair:artifact-expired", out["collector_reasons"])
        self.assertEqual(out["collection"]["adapter_results"][0]["status"], "REJECTED")
        self.assertFalse(out["verdict_v1"]["evidence_complete_and_green"])

        routes, _raw = self._debug_routes()
        artifacts_key = f"/repos/{REPO}/actions/runs/{RUN_ID}/artifacts?per_page=100"
        routes[artifacts_key]["artifacts"] = []
        routes[artifacts_key]["total_count"] = 0
        _c, out2 = collect(routes, self._debug_spec())
        self.assertIn("evidence-adapter-failed:debug_pair:artifact-not-found-or-ambiguous",
                      out2["collector_reasons"])
        self.assertFalse(out2["evidence_complete_and_green"])

        routes, _raw = self._debug_routes()
        routes[artifacts_key]["total_count"] = 2
        _c, out3 = collect(routes, self._debug_spec())
        self.assertIn("artifact-inventory-truncated", out3["global_reasons"])
        self.assertNotIn("verdict_v1", out3)

        routes, raw = self._debug_routes()
        routes[f"/repos/{REPO}/actions/artifacts/9001/zip"] = (200, raw + b"x")
        _c, out4 = collect(routes, self._debug_spec())
        self.assertIn(
            "evidence-adapter-failed:debug_pair:artifact-download-failed:artifact-archive-size-or-digest-mismatch",
            out4["collector_reasons"],
        )
        self.assertFalse(out4["evidence_complete_and_green"])

    def test_v2_adapter_spec_validation_blocks(self):
        base = self._debug_spec()
        cases = []
        missing_adapters = copy.deepcopy(base)
        del missing_adapters["required_checks"]["build"]["artifact_adapters"]
        cases.append(("missing-artifact-adapters-key", missing_adapters, "unexpected-schema"))
        wrong_role = copy.deepcopy(base)
        wrong_role["required_checks"]["build"]["artifact_adapters"][0]["role"] = "other_role"
        cases.append(("role-not-required", wrong_role, "adapter-role-not-required"))
        duplicate = copy.deepcopy(base)
        duplicate["required_checks"]["build"]["artifact_adapters"].append(
            copy.deepcopy(duplicate["required_checks"]["build"]["artifact_adapters"][0])
        )
        cases.append(("duplicate-role", duplicate, "duplicate-adapter-role"))
        bad_prefix = adapter_spec(
            "unit-test", "JVM 单元测试", "junit_xml", "junit_xml",
            {
                "adapter": "junit_xml", "artifact_name": "unit-test-results",
                "role": "junit_xml", "entry_prefix": "../escape/",
                "upload_step": "上传测试报告（XML + HTML）",
                "inventory_path": "scripts/ci_required_verdict/jvm_unit_test_inventory.json",
            },
        )
        cases.append(("bad-prefix", bad_prefix, "invalid-entry-prefix"))
        for label, spec, expected in cases:
            with self.subTest(label=label):
                _c, out = collect(default_routes(), spec)
                self.assertIn(expected, out["global_reasons"])
                self.assertFalse(out["evidence_complete_and_green"])
                self.assertNotIn("verdict_v1", out)


class ServerCollectorR3Tests(unittest.TestCase):
    def test_expired_by_time_and_producer_job_step_time_binding_regression(self):
        routes, _raw = ServerCollectorR2Tests()._debug_routes()
        artifacts_key = f"/repos/{REPO}/actions/runs/{RUN_ID}/artifacts?per_page=100"
        art = routes[artifacts_key]["artifacts"][0]
        art["expires_at"] = "2027-01-01T11:50:00Z"  # after created/updated but before NOW=12:00
        _c, out = collect(routes, ServerCollectorR2Tests()._debug_spec())
        self.assertEqual(out["verdict_v1"]["checks"]["build"]["status"], "UNKNOWN")
        self.assertIn("evidence-adapter-failed:debug_pair:artifact-expired-by-time",
                      out["collector_reasons"])
        self.assertNotEqual(out["verdict_v1"]["verdict"], "SHADOW_READY")
        self.assertFalse(out["evidence_complete_and_green"])

        routes, _raw = ServerCollectorR2Tests()._debug_routes()
        art = routes[artifacts_key]["artifacts"][0]
        art["created_at"] = "2027-01-01T11:44:00Z"
        art["updated_at"] = "2027-01-01T11:44:00Z"
        _c, out = collect(routes, ServerCollectorR2Tests()._debug_spec())
        self.assertIn("evidence-adapter-failed:debug_pair:artifact-not-uploaded-by-job-step",
                      out["collector_reasons"])
        self.assertEqual(out["verdict_v1"]["checks"]["build"]["status"], "UNKNOWN")

        jobs_key = f"/repos/{REPO}/actions/runs/{RUN_ID}/attempts/1/jobs?per_page=100"
        routes, _raw = ServerCollectorR2Tests()._debug_routes()
        routes[jobs_key]["jobs"][0]["steps"][0]["name"] = "上传测试报告（XML + HTML）"
        _c, out = collect(routes, ServerCollectorR2Tests()._debug_spec())
        self.assertIn("evidence-adapter-failed:debug_pair:missing-or-ambiguous-upload-step",
                      out["collector_reasons"])
        self.assertFalse(out["evidence_complete_and_green"])

        routes, _raw = ServerCollectorR2Tests()._debug_routes()
        routes[jobs_key]["jobs"][0]["steps"][0]["conclusion"] = "failure"
        _c, out = collect(routes, ServerCollectorR2Tests()._debug_spec())
        self.assertIn("evidence-adapter-failed:debug_pair:upload-step-not-successful",
                      out["collector_reasons"])

        routes, _raw = ServerCollectorR2Tests()._debug_routes()
        routes[jobs_key]["jobs"][0]["steps"][0]["started_at"] = "2027-01-01T11:45:30Z"
        _c, out = collect(routes, ServerCollectorR2Tests()._debug_spec())
        self.assertIn("evidence-adapter-failed:debug_pair:artifact-not-uploaded-by-job-step",
                      out["collector_reasons"])

    def test_job_and_run_identity_binding_fields_are_enforced(self):
        jobs_key = f"/repos/{REPO}/actions/runs/{RUN_ID}/attempts/1/jobs?per_page=100"
        for label, field, value in (
            ("job-run-id", "run_id", 9999),
            ("job-head-sha", "head_sha", "f" * 40),
            ("job-workflow-name", "workflow_name", "Other workflow"),
            ("job-started-before-run", "started_at", "2027-01-01T11:39:00Z"),
        ):
            with self.subTest(label=label):
                routes, _raw = ServerCollectorR2Tests()._debug_routes()
                routes[jobs_key]["jobs"][0][field] = value
                _c, out = collect(routes, ServerCollectorR2Tests()._debug_spec())
                self.assertFalse(out["evidence_complete_and_green"])
                self.assertNotIn("verdict_v1", out)
                self.assertTrue(any(r in out["global_reasons"] for r in (
                    "malformed-job-or-run-binding", "job-time-binding-mismatch")), out["global_reasons"])
        routes, _raw = ServerCollectorR2Tests()._debug_routes()
        routes[f"/repos/{REPO}/actions/runs/{RUN_ID}/artifacts?per_page=100"]["artifacts"][0][
            "workflow_run"]["repository_id"] = 42
        _c, out = collect(routes, ServerCollectorR2Tests()._debug_spec())
        self.assertIn("evidence-adapter-failed:debug_pair:artifact-workflow-run-mismatch",
                      out["collector_reasons"])
        routes, _raw = ServerCollectorR2Tests()._debug_routes()
        routes[f"/repos/{REPO}/actions/runs/{RUN_ID}/artifacts?per_page=100"]["artifacts"][0][
            "name"] = "Re-BiliTerminal-debug-other"
        _c, out = collect(routes, ServerCollectorR2Tests()._debug_spec())
        self.assertIn("evidence-adapter-failed:debug_pair:artifact-not-found-or-ambiguous",
                      out["collector_reasons"])

    def test_jvm_complete_inventory_contract_enforced_by_collector(self):
        import test_evidence_adapters as evt
        routes = default_routes()
        add_upload_step(routes, 1, "上传测试报告（XML + HTML）",
                        "2027-01-01T11:44:50Z", COMPLETED)
        raw = junit_zip()
        add_artifact_routes(routes, "unit-test-results", 9002, raw)
        attach_job_log(routes, 7002, upload_step="上传测试报告（XML + HTML）",
                       artifact_name="unit-test-results", artifact_id=9002, raw=raw)
        inventory = {"version": 1, "required_methods": [
            "com.ExampleTest#one", "com.ExampleTest#missing"], "allowed_skips": {}}
        add_trusted_file(routes, evt.INVENTORY_PATH, json.dumps(inventory))
        spec = adapter_spec(
            "unit-test", "JVM 单元测试", "junit_xml", "junit_xml",
            {
                "adapter": "junit_xml", "artifact_name": "unit-test-results",
                "role": "junit_xml", "entry_prefix": "test-results/testDebugUnitTest/",
                "upload_step": "上传测试报告（XML + HTML）",
                "inventory_path": evt.INVENTORY_PATH,
            },
        )
        _c, out = collect(routes, spec)
        self.assertIn("evidence-adapter-failed:junit_xml:junit-contract-failed",
                      out["collector_reasons"])
        self.assertNotEqual(out["verdict_v1"]["verdict"], "SHADOW_READY")
        self.assertFalse(out["evidence_complete_and_green"])

    def _device_routes_and_spec(self, entries_mutator=None):
        import test_evidence_adapters as evt
        routes = default_routes()
        jobs_key = f"/repos/{REPO}/actions/runs/{RUN_ID}/attempts/1/jobs?per_page=100"
        head_key = f"/repos/{REPO}/commits/{HEAD}/check-runs?per_page=100"
        routes[jobs_key]["jobs"][1]["name"] = "UI 冒烟（圆屏手表）"
        routes[head_key]["check_runs"][1]["name"] = "UI 冒烟（圆屏手表）"
        entries = evt.device_entries()
        if entries_mutator:
            entries = entries_mutator(entries)
        raw = make_zip(entries)
        add_artifact_routes(routes, "ui-report-round-watch-api30-1639", 9100, raw)
        add_upload_step(routes, 1, "上传 UI 测试报告与截图（始终）",
                        "2027-01-01T11:44:00Z", COMPLETED)
        attach_job_log(routes, 7002, upload_step="上传 UI 测试报告与截图（始终）",
                       artifact_name="ui-report-round-watch-api30-1639", artifact_id=9100, raw=raw)
        add_trusted_file(routes, evt.CONTRACT_PATH, evt.DEVICE_CONTRACT.decode("utf-8"))
        spec = {
            "version": 2, "base_branch": "main",
            "protected_paths": list(sc.TRUSTED_PROTECTED_PATHS),
            "required_checks": {
                "ui-round": {
                    "check_name": "UI 冒烟（圆屏手表）",
                    "workflow_path": WF_PATH,
                    "required_evidence": ["preflight", "junit"],
                    "max_age_seconds": 3600,
                    "allow_infra_retry": True,
                    "artifact_adapters": [evt.device_cfg()],
                }
            },
        }
        return routes, spec

    def test_device_report_adapter_verifies_check_but_stage_never_authorizes(self):
        routes, spec = self._device_routes_and_spec()
        _c, out = collect(routes, spec)
        self.assertEqual(out["verdict"], sc.FINAL_STAGE_VERDICT)
        self.assertFalse(out["evidence_complete_and_green"])
        self.assertTrue(out["verdict_v1"]["evidence_complete_and_green"])
        self.assertEqual(out["verdict_v1"]["verdict"], "SHADOW_READY")
        check = out["verdict_v1"]["checks"]["ui-round"]
        self.assertEqual(check["status"], "PASS")
        self.assertEqual(check["verdict"], "PASS")
        self.assertEqual(out["collector_reasons"], [sc.STAGE_REASON])
        self.assertEqual(out["collection"]["adapters_used"], ["device_report"])
        self.assertEqual(out["collection"]["merge_checkout_binding"], "VERIFIED_FOR_ALL_REQUIRED_CHECKS")
        result = out["collection"]["adapter_results"][0]
        self.assertEqual(result["status"], "VERIFIED")
        self.assertEqual(result["device_id"], "round-watch")
        self.assertEqual(result["xml_tests"], 2)
        self.assertEqual(result["skipped"], 1)
        self.assertEqual(result["preflight_file"], "emulator-preflight-emulator-5554-attempt1.json")
        paths = [r["path"] for r in out["collection"]["requests"]]
        self.assertTrue(any("/contents/scripts/ui/contracts/round-watch-api30.json" in p for p in paths))
        self.assertTrue(any(p.endswith("/artifacts/9100/zip") for p in paths))
        self.assertFalse(out["publish_check_run"])

    def test_device_report_tampering_blocks_via_collector(self):
        def tamper(entries):
            obj = json.loads(entries["status.json"].decode("utf-8"))
            obj["result"] = "FAIL"
            entries["status.json"] = json.dumps(obj).encode("utf-8")
            return entries

        routes, spec = self._device_routes_and_spec(tamper)
        _c, out = collect(routes, spec)
        self.assertEqual(out["verdict_v1"]["checks"]["ui-round"]["status"], "UNKNOWN")
        self.assertIn("evidence-adapter-failed:device_report:status-report-not-complete-pass",
                      out["collector_reasons"])
        self.assertFalse(out["evidence_complete_and_green"])

        routes, spec = self._device_routes_and_spec()
        spec["required_checks"]["ui-round"]["artifact_adapters"][0]["preflight_role"] = "junit"
        _c, out2 = collect(routes, spec)
        self.assertIn("duplicate-adapter-role", out2["global_reasons"])
        self.assertFalse(out2["evidence_complete_and_green"])


class ServerCollectorR4Tests(unittest.TestCase):
    def test_multiple_workflow_runs_select_latest_regardless_of_order(self):
        for order in (("old", "new"), ("new", "old")):
            with self.subTest(order=order):
                routes = default_routes()
                runs_key = next(k for k in routes if "/actions/runs?" in k)
                new_run = routes[runs_key]["workflow_runs"][0]
                old_run = copy.deepcopy(new_run)
                old_run.update({
                    "id": RUN_ID - 1, "run_number": RUN_NUMBER - 1,
                    "check_suite_id": SUITE_ID + 1,
                    "created_at": "2027-01-01T11:30:00Z",
                    "updated_at": "2027-01-01T11:35:00Z",
                })
                # A same-head older run must not shift the selected run's time window.
                by_label = {"old": old_run, "new": new_run}
                routes[runs_key]["workflow_runs"] = [by_label[label] for label in order]
                routes[runs_key]["total_count"] = 2
                _c, out = collect(routes)
                self.assertIn("verdict_v1", out)
                self.assertNotIn("job-time-binding-mismatch", out["global_reasons"])
                self.assertNotIn("malformed-job-or-run-binding", out["global_reasons"])
                self.assertTrue(out["verdict_v1"]["checks"]["checks"]["run_id"] == RUN_ID)
                self.assertTrue(out["verdict_v1"]["checks"]["unit-test"]["run_id"] == RUN_ID)
                self.assertFalse(out["evidence_complete_and_green"])

        # Also verify tie-breaking when two runs share created_at: larger id/newer attempt wins.
        routes = default_routes()
        runs_key = next(k for k in routes if "/actions/runs?" in k)
        new_run = routes[runs_key]["workflow_runs"][0]
        old_run = copy.deepcopy(new_run)
        old_run.update({"id": RUN_ID - 1, "run_number": RUN_NUMBER - 1,
                        "check_suite_id": SUITE_ID + 1})
        routes[runs_key]["workflow_runs"] = [new_run, old_run]
        routes[runs_key]["total_count"] = 2
        _c, out = collect(routes)
        self.assertIn("verdict_v1", out)
        self.assertEqual(out["verdict_v1"]["checks"]["checks"]["run_id"], RUN_ID)

    def test_wrong_branch_or_repository_rejected_even_when_metadata_agree(self):
        routes, _raw = ServerCollectorR2Tests()._debug_routes()
        runs_key = next(k for k in routes if "/actions/runs?" in k)
        runs_key = [k for k in routes if "/actions/runs?" in k][0]
        art_key = f"/repos/{REPO}/actions/runs/{RUN_ID}/artifacts?per_page=100"
        routes[runs_key]["workflow_runs"][0]["head_branch"] = "evil/other-branch"
        routes[art_key]["artifacts"][0]["workflow_run"]["head_branch"] = "evil/other-branch"
        _c, out = collect(routes, ServerCollectorR2Tests()._debug_spec())
        self.assertIn("run-head-ref-mismatch", out["global_reasons"])
        self.assertNotIn("verdict_v1", out)
        self.assertFalse(out["evidence_complete_and_green"])

        routes, _raw = ServerCollectorR2Tests()._debug_routes()
        runs_key = [k for k in routes if "/actions/runs?" in k][0]
        routes[runs_key]["workflow_runs"][0]["head_repository"] = {"id": 424242, "full_name": "attacker/fork"}
        routes[art_key]["artifacts"][0]["workflow_run"]["head_repository_id"] = 424242
        _c, out = collect(routes, ServerCollectorR2Tests()._debug_spec())
        self.assertIn("run-head-repository-mismatch", out["global_reasons"])
        self.assertNotIn("verdict_v1", out)
        self.assertFalse(out["evidence_complete_and_green"])

        routes, _raw = ServerCollectorR2Tests()._debug_routes()
        routes[runs_key]["workflow_runs"][0]["repository"]["id"] = 424242
        routes[art_key]["artifacts"][0]["workflow_run"]["repository_id"] = 424242
        _c, out = collect(routes, ServerCollectorR2Tests()._debug_spec())
        self.assertIn("run-repository-mismatch", out["global_reasons"])
        self.assertNotIn("verdict_v1", out)
        self.assertFalse(out["evidence_complete_and_green"])


    def test_multiple_workflows_and_interleaved_runs_select_latest_per_workflow(self):
        routes = default_routes()
        wf2 = ".github/workflows/indexed-dash-compat.yml"
        blob2 = "6" * 40
        routes[f"/repos/{REPO}/actions/workflows?per_page=100"]["total_count"] = 2
        routes[f"/repos/{REPO}/actions/workflows?per_page=100"]["workflows"].append(
            {"id": 2002, "path": wf2, "state": "active", "name": "Indexed DASH compat"}
        )
        for ref in (BASE, MERGE):
            routes[f"/repos/{REPO}/contents/{wf2}?" + urlencode({"ref": ref})] = {
                "type": "file", "path": wf2, "sha": blob2, "encoding": "base64", "content": "",
            }
        runs_key = [k for k in routes if "/actions/runs?" in k][0]
        base_run = routes[runs_key]["workflow_runs"][0]
        old_ci = copy.deepcopy(base_run)
        old_ci.update({"id": RUN_ID - 1, "run_number": RUN_NUMBER - 1,
                       "check_suite_id": SUITE_ID + 1,
                       "created_at": "2027-01-01T11:30:00Z",
                       "updated_at": "2027-01-01T11:35:00Z"})
        wf2_new = copy.deepcopy(base_run)
        wf2_new.update({"id": 9101, "workflow_id": 2002, "name": "Indexed DASH compat",
                        "path": wf2, "run_number": 71, "check_suite_id": 557,
                        "created_at": "2027-01-01T11:38:00Z",
                        "updated_at": "2027-01-01T11:44:00Z"})
        wf2_old = copy.deepcopy(wf2_new)
        wf2_old.update({"id": 9100, "run_number": 70, "check_suite_id": 558,
                        "created_at": "2027-01-01T11:25:00Z",
                        "updated_at": "2027-01-01T11:29:00Z"})
        routes[runs_key]["workflow_runs"] = [wf2_new, old_ci, base_run, wf2_old]
        routes[runs_key]["total_count"] = 4
        head_key = f"/repos/{REPO}/commits/{HEAD}/check-runs?per_page=100"
        routes[head_key]["check_runs"].append({
            "id": 8003, "name": "device (19)", "status": "completed", "conclusion": "success",
            "app": {"slug": "github-actions"}, "check_suite": {"id": 557},
        })
        routes[head_key]["total_count"] = len(routes[head_key]["check_runs"])
        routes["/repos/%s/actions/runs/9101/attempts/1/jobs?per_page=100" % REPO] = {
            "total_count": 1,
            "jobs": [{
                "id": 7101, "name": "device (19)", "status": "completed", "conclusion": "success",
                "run_id": 9101, "run_attempt": 1, "head_sha": HEAD,
                "workflow_name": "Indexed DASH compat",
                "started_at": "2027-01-01T11:38:10Z", "completed_at": "2027-01-01T11:44:00Z",
                "steps": [],
            }],
        }
        spec = {
            "version": 1, "base_branch": "main",
            "required_checks": {
                "checks": {
                    "check_name": "规范与环境检查", "workflow_path": WF_PATH,
                    "required_evidence": ["repo_checks"], "max_age_seconds": 3600,
                    "allow_infra_retry": False,
                },
                "dash": {
                    "check_name": "device (19)", "workflow_path": wf2,
                    "required_evidence": ["dash_receipt"], "max_age_seconds": 3600,
                    "allow_infra_retry": True,
                },
            },
        }
        _c, out = collect(routes, spec)
        self.assertIn("verdict_v1", out)
        self.assertNotIn("job-time-binding-mismatch", out["global_reasons"])
        self.assertEqual(out["verdict_v1"]["checks"]["checks"]["run_id"], RUN_ID)
        self.assertEqual(out["verdict_v1"]["checks"]["dash"]["run_id"], 9101)
        self.assertEqual(out["verdict_v1"]["checks"]["dash"]["job_id"], 7101)
        self.assertFalse(out["evidence_complete_and_green"])

    def test_job_completed_after_run_updated_at_is_not_a_false_red(self):
        # GitHub's run.updated_at can lag behind completed job timestamps.
        routes = default_routes()
        runs_key = [k for k in routes if "/actions/runs?" in k][0]
        routes[runs_key]["workflow_runs"][0]["updated_at"] = "2027-01-01T11:43:00Z"
        _c, out = collect(routes)
        self.assertIn("verdict_v1", out)
        self.assertNotIn("job-time-binding-mismatch", out["global_reasons"])
        self.assertEqual(out["verdict_v1"]["checks"]["checks"]["run_id"], RUN_ID)
        self.assertFalse(out["evidence_complete_and_green"])

class ServerCollectorR4ExtraTests(unittest.TestCase):
    def test_checks_job_adapter_verifies_required_step_and_log_checkout(self):
        routes = default_routes()
        jobs_key = f"/repos/{REPO}/actions/runs/{RUN_ID}/attempts/1/jobs?per_page=100"
        routes[jobs_key]["jobs"][0]["steps"] = [
            {"number": 1, "name": "环境与仓库自检（6 个只读脚本）", "status": "completed",
             "conclusion": "success", "started_at": "2027-01-01T11:41:00Z",
             "completed_at": "2027-01-01T11:43:00Z"},
            {"number": 2, "name": "检出代码", "status": "completed", "conclusion": "success",
             "started_at": CREATED, "completed_at": "2027-01-01T11:40:10Z"},
        ]
        attach_job_log(routes, 7001, extra_lines=checks_step_lines())
        spec = adapter_spec(
            "checks", "规范与环境检查", "repo_checks", "repo_checks",
            {"adapter": "checks_job", "role": "repo_checks",
             "required_step": "环境与仓库自检（6 个只读脚本）"},
        )
        _c, out = collect(routes, spec)
        self.assertEqual(out["verdict"], "BLOCKED_INCOMPLETE_EVIDENCE")
        self.assertFalse(out["evidence_complete_and_green"])
        self.assertEqual(out["verdict_v1"]["verdict"], "BLOCKED_INCOMPLETE_EVIDENCE")
        self.assertEqual(out["verdict_v1"]["checks"]["checks"]["status"], "UNKNOWN")
        self.assertIn("evidence-unauthenticated:checks_job", out["collector_reasons"])
        self.assertIn(sc.STAGE_REASON, out["collector_reasons"])
        result = out["collection"]["adapter_results"][0]
        self.assertEqual(result["adapter"], "checks_job")
        self.assertEqual(result["status"], "VERIFIED")
        self.assertEqual(result["execution_authentication"], "UNAUTHENTICATED_LOG_ONLY")
        self.assertEqual(result["scripts_verified"], 6)
        self.assertEqual(result["ui_unit_tests_passed"], 2)
        paths = [r["path"] for r in out["collection"]["requests"]]
        self.assertTrue(any(p.endswith("/actions/jobs/7001/logs") for p in paths))
        self.assertFalse(out["publish_check_run"])

    def test_missing_or_tampered_job_log_blocks_producer_binding(self):
        # Missing job log route.
        routes, _raw = ServerCollectorR2Tests()._debug_routes()
        routes.pop(f"/repos/{REPO}/actions/jobs/7001/logs")
        _c, out = collect(routes, ServerCollectorR2Tests()._debug_spec())
        self.assertIn("evidence-adapter-failed:job_log:job-log-unavailable:http-404",
                      out["collector_reasons"])
        self.assertEqual(out["verdict_v1"]["checks"]["build"]["status"], "UNKNOWN")

        log_key = f"/repos/{REPO}/actions/jobs/7001/logs"

        def mutated(mutator):
            routes, _raw = ServerCollectorR2Tests()._debug_routes()
            status, text = routes[log_key]
            routes[log_key] = (status, mutator(text.decode("utf-8")).encode("utf-8"))
            return routes

        # Wrong checkout merge SHA and wrong PR ref.
        routes = mutated(lambda t: t.replace(MERGE, "f" * 40))
        _c, out = collect(routes, ServerCollectorR2Tests()._debug_spec())
        self.assertIn("evidence-adapter-failed:job_log:checkout-log-wrong-merge-sha",
                      out["collector_reasons"])
        self.assertEqual(out["verdict_v1"]["checks"]["build"]["status"], "UNKNOWN")

        routes = mutated(lambda t: t.replace(f"pull/{PR}/merge", f"pull/{PR}/head"))
        _c, out = collect(routes, ServerCollectorR2Tests()._debug_spec())
        self.assertIn("evidence-adapter-failed:job_log:checkout-log-missing-command",
                      out["collector_reasons"])

        routes = mutated(lambda t: t.replace(
            f"HEAD is now at {MERGE[:7]}", "HEAD is now at ffffffff"))
        _c, out = collect(routes, ServerCollectorR2Tests()._debug_spec())
        self.assertIn("evidence-adapter-failed:job_log:checkout-log-head-mismatch",
                      out["collector_reasons"])

        # Upload log artifact ID / digest / size mismatch.
        routes = mutated(lambda t: t.replace("Artifact ID 9001", "Artifact ID 9999")
                         .replace("Artifact ID is 9001", "Artifact ID is 9999"))
        _c, out = collect(routes, ServerCollectorR2Tests()._debug_spec())
        self.assertIn("evidence-adapter-failed:debug_pair:upload-log:upload-log-artifact-id-mismatch",
                      out["collector_reasons"])
        self.assertEqual(out["verdict_v1"]["checks"]["build"]["status"], "UNKNOWN")

        routes = mutated(lambda t: t.replace(
            "SHA256 digest of uploaded artifact zip is " + hashlib.sha256(
                ServerCollectorR2Tests()._debug_routes()[1]).hexdigest(),
            "SHA256 digest of uploaded artifact zip is " + "0" * 64))
        _c, out = collect(routes, ServerCollectorR2Tests()._debug_spec())
        self.assertIn("evidence-adapter-failed:debug_pair:upload-log:upload-log-digest-mismatch",
                      out["collector_reasons"])

        _routes_tmp, _raw_tmp = ServerCollectorR2Tests()._debug_routes()
        actual_size = len(_raw_tmp)
        routes = mutated(lambda t: t.replace(f"Uploaded bytes {actual_size}",
                                             f"Uploaded bytes {actual_size + 1}")
                         .replace(f"Final size is {actual_size} bytes",
                                  f"Final size is {actual_size + 1} bytes"))
        _c, out = collect(routes, ServerCollectorR2Tests()._debug_spec())
        self.assertIn("evidence-adapter-failed:debug_pair:upload-log:upload-log-size-mismatch",
                      out["collector_reasons"])

        # Upload log lines outside the trusted upload-step window are ignored.
        routes = mutated(lambda t: t.replace(COMPLETED + " Artifact", "2027-01-01T11:40:05Z Artifact")
                         .replace(COMPLETED + " SHA256", "2027-01-01T11:40:05Z SHA256")
                         .replace(COMPLETED + " Uploaded", "2027-01-01T11:40:05Z Uploaded")
                         .replace(COMPLETED + " Artifact Re-BiliTerminal-debug has",
                                  "2027-01-01T11:40:05Z Artifact Re-BiliTerminal-debug has"))
        _c, out = collect(routes, ServerCollectorR2Tests()._debug_spec())
        self.assertIn("evidence-adapter-failed:debug_pair:upload-log:upload-log-artifact-id-mismatch",
                      out["collector_reasons"])

    def test_device_adapter_rejects_null_or_wrong_abi_and_shape_in_collector(self):
        import test_evidence_adapters as evt

        def tamper(fn):
            def mutate(entries):
                obj = json.loads(entries["emulator-preflight-emulator-5554-attempt1.json"].decode())
                fn(obj)
                entries["emulator-preflight-emulator-5554-attempt1.json"] = json.dumps(obj).encode()
                return entries
            return mutate

        for label, fn, expected in (
            ("null-abi", lambda p: p.update(expected_abi=None, observed_abi=None),
             "preflight-abi-mismatch"),
            ("wrong-observed-abi", lambda p: p.update(observed_abi="arm64-v8a"),
             "preflight-abi-mismatch"),
            ("wrong-api", lambda p: p.update(observed_api="29"), "preflight-api-mismatch"),
        ):
            with self.subTest(label=label):
                routes, spec = ServerCollectorR3Tests()._device_routes_and_spec(tamper(fn))
                _c, out = collect(routes, spec)
                self.assertEqual(out["verdict_v1"]["checks"]["ui-round"]["status"], "UNKNOWN")
                self.assertIn(f"evidence-adapter-failed:device_report:{expected}",
                              out["collector_reasons"])
                self.assertFalse(out["evidence_complete_and_green"])


class ServerCollectorR5ReviewTests(unittest.TestCase):
    def _checks_routes(self, extra_lines, *, with_step=True):
        routes = default_routes()
        jobs_key = f"/repos/{REPO}/actions/runs/{RUN_ID}/attempts/1/jobs?per_page=100"
        if with_step:
            routes[jobs_key]["jobs"][0]["steps"] = [
                {"number": 1, "name": "环境与仓库自检（6 个只读脚本）", "status": "completed",
                 "conclusion": "success", "started_at": "2027-01-01T11:41:00Z",
                 "completed_at": "2027-01-01T11:43:00Z"},
                {"number": 2, "name": "检出代码", "status": "completed", "conclusion": "success",
                 "started_at": CREATED, "completed_at": "2027-01-01T11:40:10Z"},
            ]
        attach_job_log(routes, 7001, extra_lines=extra_lines)
        spec = adapter_spec(
            "checks", "规范与环境检查", "repo_checks", "repo_checks",
            {"adapter": "checks_job", "role": "repo_checks",
             "required_step": "环境与仓库自检（6 个只读脚本）"},
        )
        return routes, spec

    def test_checks_rejects_hello_only_log_without_six_script_credentials(self):
        routes, spec = self._checks_routes([("2027-01-01T11:41:30Z", "hello")])
        _c, out = collect(routes, spec)
        self.assertEqual(out["verdict_v1"]["checks"]["checks"]["status"], "UNKNOWN")
        self.assertNotEqual(out["verdict_v1"]["verdict"], "SHADOW_READY")
        self.assertIn("evidence-adapter-failed:checks_job:check-script-command-missing",
                      out["collector_reasons"])
        self.assertFalse(out["evidence_complete_and_green"])

    def test_checks_rejects_late_head_change_even_with_valid_script_markers(self):
        extra = checks_step_lines() + [
            ("2027-01-01T11:42:30Z", "HEAD is now at fffffff different tree"),
            ("2027-01-01T11:42:31Z", "hello"),
        ]
        routes, spec = self._checks_routes(extra)
        _c, out = collect(routes, spec)
        self.assertEqual(out["verdict_v1"]["checks"]["checks"]["status"], "UNKNOWN")
        self.assertIn("evidence-adapter-failed:job_log:log-head-changed-from-merge",
                      out["collector_reasons"])
        self.assertNotEqual(out["verdict_v1"]["verdict"], "SHADOW_READY")
        self.assertFalse(out["evidence_complete_and_green"])

    def test_checks_rejects_missing_completion_marker(self):
        extra = [entry for entry in checks_step_lines()
                 if entry[1] != "测试体系不变量检查通过。"]
        routes, spec = self._checks_routes(extra)
        _c, out = collect(routes, spec)
        self.assertIn("evidence-adapter-failed:checks_job:check-script-completion-missing",
                      out["collector_reasons"])
        self.assertNotEqual(out["verdict_v1"]["verdict"], "SHADOW_READY")

    def test_log_end_identity_rejects_branch_switch_and_other_git_checkout(self):
        base = [entry for entry in checks_step_lines()]
        for label, extra, expected in (
            ("branch-switch", ("2027-01-01T11:42:30Z", "Switched to branch 'main'"),
             "log-branch-change-observed"),
            ("git-checkout-other", ("2027-01-01T11:42:30Z",
                                    "[command]/usr/bin/git checkout main"),
             "log-git-checkout-different-ref"),
            ("hard-reset", ("2027-01-01T11:42:30Z",
                            "[command]/usr/bin/git reset --hard HEAD"),
             "log-hard-reset-observed"),
        ):
            with self.subTest(label=label):
                routes, spec = self._checks_routes(base + [extra])
                _c, out = collect(routes, spec)
                self.assertIn(f"evidence-adapter-failed:job_log:{expected}",
                              out["collector_reasons"])
                self.assertNotEqual(out["verdict_v1"]["verdict"], "SHADOW_READY")

    def test_protected_paths_must_match_base_tree_before_any_adapter_evidence(self):
        base_tree = {
            "scripts/ui/make-report.py": "a" * 40,
            "app/src/test/java/ExampleTest.java": "b" * 40,
            "scripts/check-tests.sh": "c" * 40,
            "app/src/main/java/App.java": "d" * 40,
        }
        routes, _raw = ServerCollectorR2Tests()._debug_routes()
        add_tree_routes(routes, base_tree, base_tree)
        # Unprotected product change is allowed.
        merge_same = dict(base_tree, **{"app/src/main/java/App.java": "e" * 40})
        add_tree_routes(routes, base_tree, merge_same)
        spec = ServerCollectorR2Tests()._debug_spec()
        spec["protected_paths"] = list(sc.TRUSTED_PROTECTED_PATHS)
        _c, out = collect(routes, spec)
        self.assertEqual(out["verdict"], sc.FINAL_STAGE_VERDICT)
        self.assertEqual(out["verdict_v1"]["checks"]["build"]["status"], "PASS")
        self.assertEqual(out["collector_reasons"], [sc.STAGE_REASON])

        for label, changed in (
            ("modified-report", dict(base_tree, **{"scripts/ui/make-report.py": "f" * 40})),
            ("added-test", dict(base_tree, **{"app/src/test/java/NewTest.java": "f" * 40})),
            ("deleted-check-tests", {k: v for k, v in base_tree.items()
                                     if k != "scripts/check-tests.sh"}),
        ):
            with self.subTest(label=label):
                routes, _raw = ServerCollectorR2Tests()._debug_routes()
                add_tree_routes(routes, base_tree, changed if label != "modified-report" else changed)
                _c, out = collect(routes, spec)
                self.assertIn("protected-path-modified-count:1", out["collector_reasons"])
                self.assertTrue(any(r.startswith("protected-path-modified:")
                                    for r in out["collector_reasons"]))
                self.assertEqual(out["verdict_v1"]["checks"]["build"]["status"], "UNKNOWN")
                self.assertNotEqual(out["verdict_v1"]["verdict"], "SHADOW_READY")
                self.assertFalse(out["evidence_complete_and_green"])

        routes, _raw = ServerCollectorR2Tests()._debug_routes()
        add_tree_routes(routes, base_tree, base_tree, truncated=True)
        _c, out = collect(routes, spec)
        self.assertIn("tree-inventory-truncated-or-malformed", out["global_reasons"])
        self.assertNotIn("verdict_v1", out)
        self.assertFalse(out["evidence_complete_and_green"])

    def test_protected_path_spec_validation(self):
        spec = ServerCollectorR2Tests()._debug_spec()
        for bad in (["../x"], ["/abs"], ["a/%2e%2e"], ["a//b"], ["scripts/ui/", "scripts/ui/"]):
            with self.subTest(bad=bad):
                s2 = copy.deepcopy(spec)
                s2["protected_paths"] = bad
                _c, out = collect(default_routes(), s2)
                self.assertFalse(out["evidence_complete_and_green"])
                self.assertNotIn("verdict_v1", out)

    def test_v2_spec_requires_complete_trusted_protected_policy(self):
        # Removing protected_paths from a v2 spec must block.
        spec = ServerCollectorR2Tests()._debug_spec()
        missing = copy.deepcopy(spec)
        missing.pop("protected_paths")
        _c, out = collect(default_routes(), missing)
        self.assertIn("protected-paths-missing", out["global_reasons"])
        self.assertNotIn("verdict_v1", out)
        self.assertFalse(out["evidence_complete_and_green"])

        # Incomplete coverage of the trusted base policy blocks with the missing entry.
        for removed, expected in (
            ("gradlew", "gradlew"),
            ("gradle/", "gradle/"),
            ("app/build.gradle", "app/build.gradle"),
            ("scripts/ci_scope/", "scripts/ci_scope/"),
            ("scripts/ci_emulator/", "scripts/ci_emulator/"),
        ):
            with self.subTest(removed=removed):
                incomplete = copy.deepcopy(spec)
                incomplete["protected_paths"] = [
                    p for p in sc.TRUSTED_PROTECTED_PATHS if p != removed
                ]
                _c, out = collect(default_routes(), incomplete)
                self.assertIn(f"protected-paths-incomplete:{expected}", out["global_reasons"])
                self.assertNotIn("verdict_v1", out)
                self.assertFalse(out["evidence_complete_and_green"])

    def test_example_policy_covers_all_trusted_protected_paths(self):
        example = json.loads((Path(__file__).resolve().parent / "policy_spec.example.json").read_text("utf-8"))
        sc.validate_policy_spec(example)
        for required in (
            "gradlew", "gradlew.bat", "gradle/", "settings.gradle", "build.gradle",
            "app/build.gradle", "gradle.properties", "scripts/ci_scope/",
            "scripts/ci_emulator/", "app/src/test/", "app/src/androidTest/",
        ):
            self.assertIn(required, sc.TRUSTED_PROTECTED_PATHS)
            self.assertTrue(any(sc._covers_protected(entry, required)
                                for entry in example["protected_paths"]), required)


if __name__ == "__main__":
    unittest.main()
