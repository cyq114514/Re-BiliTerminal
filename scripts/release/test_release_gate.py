import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest import mock

import release_gate as gate

REPO = gate.TRUSTED_REPOSITORY
SHA = "a" * 40
TAG = "v1.6.1"
JOBS = list(gate.REQUIRED_CANDIDATE_JOBS)


def job(name, conclusion="success", status="completed"):
    return {"name": name, "status": status, "conclusion": conclusion}


def full_jobs():
    return [job(name) for name in JOBS] + [{"name": "生成 UI 设备矩阵", "status": "completed", "conclusion": "success"}]


class FakeTransport:
    def __init__(self, routes):
        self.routes = routes
        self.calls = []

    def __call__(self, url, headers):
        path = url.replace("https://api.github.com", "")
        self.calls.append(path)
        for prefix, value in self.routes.items():
            if path.startswith(prefix):
                if callable(value):
                    value = value(path)
                if isinstance(value, Exception):
                    raise value
                if isinstance(value, tuple):
                    body = value[1]
                    if not isinstance(body, (bytes, bytearray)):
                        body = json.dumps(body).encode("utf-8")
                    return value[0], body
                return 200, json.dumps(value).encode("utf-8")
        return 404, b"{}"


def api_with(routes):
    return gate.Api(REPO, "fake-token", transport=FakeTransport(routes))


def push_env(**overrides):
    env = {
        "GITHUB_REPOSITORY": REPO,
        "GITHUB_EVENT_NAME": "push",
        "GITHUB_REF_TYPE": "tag",
        "GITHUB_REF": "refs/tags/" + TAG,
        "GITHUB_SHA": SHA,
    }
    env.update(overrides)
    return env


def push_payload(**overrides):
    payload = {
        "ref": "refs/tags/" + TAG,
        "repository": {"full_name": REPO},
        "created": True,
        "forced": False,
        "deleted": False,
    }
    payload.update(overrides)
    return payload


def candidate_routes(extra=None):
    runs = {
        "total_count": 1,
        "workflow_runs": [{
            "id": 77, "name": "CI", "event": "workflow_dispatch", "head_branch": "main",
            "head_sha": SHA, "status": "completed", "conclusion": "success",
            "repository": {"full_name": REPO}, "html_url": "https://example.invalid/run/77",
        }],
    }
    routes = {
        "/repos/%s/actions/workflows/ci.yml/runs" % REPO: runs,
        "/repos/%s/actions/runs/77/jobs" % REPO: {"total_count": len(full_jobs()), "jobs": full_jobs()},
    }
    if extra:
        routes.update(extra)
    return routes


class ContextTests(unittest.TestCase):
    def test_push_valid(self):
        self.assertEqual((TAG, SHA), gate.validate_push_context(push_env(), push_payload()))

    def test_push_rejects_untrusted_or_non_creation_events(self):
        bad_envs = [
            push_env(GITHUB_REPOSITORY="evil/repo"),
            push_env(GITHUB_EVENT_NAME="pull_request"),
            push_env(GITHUB_REF_TYPE="branch"),
            push_env(GITHUB_REF="refs/heads/main"),
            push_env(GITHUB_REF="refs/tags/v1.6.1/extra"),
            push_env(GITHUB_REF="refs/tags/main"),
            push_env(GITHUB_SHA="not-a-sha"),
        ]
        for env in bad_envs:
            with self.subTest(env=env):
                with self.assertRaises(gate.GateError):
                    gate.validate_push_context(env, push_payload())
        bad_payloads = [
            push_payload(ref="refs/tags/v9.9.9"),
            push_payload(repository={"full_name": "evil/repo"}),
            push_payload(created=False),
            push_payload(created=None),
            push_payload(forced=True),
            push_payload(deleted=True),
            push_payload(created="true"),
            None,
        ]
        for payload in bad_payloads:
            with self.subTest(payload=payload):
                with self.assertRaises(gate.GateError):
                    gate.validate_push_context(push_env(), payload)

    def test_admin_valid_and_confirmation_required(self):
        env = {
            "GITHUB_REPOSITORY": REPO,
            "GITHUB_EVENT_NAME": "workflow_dispatch",
            "GITHUB_REF": "refs/heads/main",
        }
        self.assertEqual(("reissue", TAG), gate.validate_admin_context(env, "reissue", TAG, TAG, "fix metadata"))
        self.assertEqual(("rollback", TAG), gate.validate_admin_context(env, "rollback", TAG, TAG, "bad release"))
        for args in [
            ("reissue", TAG, "v1.6.2", "reason"),
            ("reissue", TAG, TAG, "   "),
            ("reissue", TAG, TAG, ""),
            ("force", TAG, TAG, "reason"),
            ("reissue", "main", "main", "reason"),
        ]:
            with self.subTest(args=args):
                with self.assertRaises(gate.GateError):
                    gate.validate_admin_context(env, *args)
        for overrides in ({"GITHUB_EVENT_NAME": "push"}, {"GITHUB_REF": "refs/tags/" + TAG},
                          {"GITHUB_REPOSITORY": "evil/repo"}):
            with self.subTest(overrides=overrides):
                with self.assertRaises(gate.GateError):
                    gate.validate_admin_context(dict(env, **overrides), "reissue", TAG, TAG, "ok")


class ApiTests(unittest.TestCase):
    def test_api_errors_fail_closed(self):
        for status in (403, 429, 500, 502, 0):
            with self.subTest(status=status):
                api = gate.Api(REPO, "x", transport=lambda url, headers, s=status: (s, b"{}"))
                with self.assertRaises(gate.GateError):
                    api.get("/repos/%s/tags" % REPO)

    def test_invalid_json_fails_closed(self):
        api = gate.Api(REPO, "x", transport=lambda url, headers: (200, b"not-json"))
        with self.assertRaises(gate.GateError):
            api.get("/repos/%s/tags" % REPO)

    def test_incomplete_pagination_fails_closed(self):
        def incomplete(path):
            return {"total_count": 2, "workflow_runs": [{"id": 1}]}

        api = api_with({
            "/repos/%s/actions/workflows/ci.yml/runs?head_sha=%s&per_page=100&page=1" % (REPO, SHA):
                (200, json.dumps(incomplete("")).encode()),
            "/repos/%s/actions/workflows/ci.yml/runs?head_sha=%s&per_page=100&page=2" % (REPO, SHA):
                (200, json.dumps({"total_count": 2, "workflow_runs": []}).encode()),
        })
        with self.assertRaises(gate.GateError):
            gate.candidate_runs(api, REPO, SHA)

    def test_release_lookup_404_is_none_but_errors_block(self):
        api = api_with({})
        self.assertIsNone(gate.release_state(api, REPO, TAG))
        for status in (403, 429, 500):
            bad = gate.Api(REPO, "x", transport=lambda url, headers, s=status: (s, b"{}"))
            with self.subTest(status=status):
                with self.assertRaises(gate.GateError):
                    gate.release_state(bad, REPO, TAG)


class IdentityTests(unittest.TestCase):
    def test_tag_resolution_commit_and_annotated(self):
        commit = {"object": {"type": "commit", "sha": SHA}}
        api = api_with({"/repos/%s/git/ref/tags/%s" % (REPO, TAG): commit})
        self.assertEqual(SHA, gate.resolve_tag_commit(api, REPO, TAG))

        annotated = {
            "/repos/%s/git/ref/tags/%s" % (REPO, TAG): {"object": {"type": "tag", "sha": "b" * 40}},
            "/repos/%s/git/tags/%s" % (REPO, "b" * 40): {"object": {"type": "commit", "sha": SHA}},
        }
        self.assertEqual(SHA, gate.resolve_tag_commit(api_with(annotated), REPO, TAG))

        bad = {"/repos/%s/git/ref/tags/%s" % (REPO, TAG): {"object": {"type": "blob", "sha": SHA}}}
        with self.assertRaises(gate.GateError):
            gate.resolve_tag_commit(api_with(bad), REPO, TAG)
        bad_target = {
            "/repos/%s/git/ref/tags/%s" % (REPO, TAG): {"object": {"type": "tag", "sha": "b" * 40}},
            "/repos/%s/git/tags/%s" % (REPO, "b" * 40): {"object": {"type": "tag", "sha": SHA}},
        }
        with self.assertRaises(gate.GateError):
            gate.resolve_tag_commit(api_with(bad_target), REPO, TAG)

    def test_ancestor_truth_matrix(self):
        for status in ("behind", "identical"):
            data = {"status": status, "base_commit": {"sha": SHA}, "merge_base_commit": {"sha": SHA}}
            api = api_with({"/repos/%s/compare/%s...main" % (REPO, SHA): data})
            gate.verify_main_ancestor(api, REPO, SHA)
        for data in (
            {"status": "ahead", "base_commit": {"sha": SHA}, "merge_base_commit": {"sha": SHA}},
            {"status": "diverged", "base_commit": {"sha": SHA}, "merge_base_commit": {"sha": SHA}},
            {"status": "behind", "base_commit": {"sha": SHA}, "merge_base_commit": {"sha": "c" * 40}},
        ):
            with self.subTest(data=data):
                api = api_with({"/repos/%s/compare/%s...main" % (REPO, SHA): data})
                with self.assertRaises(gate.GateError):
                    gate.verify_main_ancestor(api, REPO, SHA)


class CandidateTests(unittest.TestCase):
    def test_requires_exact_sha_completed_success_all_jobs(self):
        gate.verify_candidate_regression(api_with(candidate_routes()), REPO, SHA)

    def test_missing_or_bad_job_blocks(self):
        for mutation in ("missing", "skipped", "failure", "cancelled", "duplicate"):
            jobs = full_jobs()
            if mutation == "missing":
                jobs = [j for j in jobs if j["name"] != JOBS[0]]
            elif mutation == "duplicate":
                jobs.append(job(JOBS[0]))
            else:
                jobs[0]["conclusion"] = mutation
            routes = candidate_routes({
                "/repos/%s/actions/runs/77/jobs" % REPO: {"total_count": len(jobs), "jobs": jobs},
            })
            with self.subTest(mutation=mutation):
                with self.assertRaises(gate.GateError):
                    gate.verify_candidate_regression(api_with(routes), REPO, SHA)

    def test_non_main_or_failed_or_pr_runs_not_evidence(self):
        base = {
            "id": 77, "name": "CI", "event": "workflow_dispatch", "head_branch": "main",
            "head_sha": SHA, "status": "completed", "conclusion": "success",
            "repository": {"full_name": REPO},
        }
        for overrides in ({"event": "pull_request"}, {"head_branch": "feature"},
                          {"conclusion": "failure"}, {"conclusion": "cancelled"},
                          {"name": "Other"}, {"head_sha": "c" * 40}, {"status": "in_progress"}):
            runs = {"total_count": 1, "workflow_runs": [dict(base, **overrides)]}
            routes = candidate_routes({"/repos/%s/actions/workflows/ci.yml/runs" % REPO: runs})
            with self.subTest(overrides=overrides):
                with self.assertRaises(gate.GateError):
                    gate.verify_candidate_regression(api_with(routes), REPO, SHA)

    def test_job_api_error_fails_closed(self):
        routes = candidate_routes({"/repos/%s/actions/runs/77/jobs" % REPO: (429, {"message": "rate"})})
        with self.assertRaises(gate.GateError):
            gate.verify_candidate_regression(api_with(routes), REPO, SHA)

    def test_newest_eligible_run_selected(self):
        older = {"id": 70, "name": "CI", "event": "push", "head_branch": "main",
                 "head_sha": SHA, "status": "completed", "conclusion": "success",
                 "repository": {"full_name": REPO}}
        newer = {"id": 77, "name": "CI", "event": "workflow_dispatch", "head_branch": "main",
                 "head_sha": SHA, "status": "completed", "conclusion": "success",
                 "repository": {"full_name": REPO}}
        routes = candidate_routes({
            "/repos/%s/actions/workflows/ci.yml/runs" % REPO:
                {"total_count": 2, "workflow_runs": [older, newer]},
            "/repos/%s/actions/runs/70/jobs" % REPO: {"total_count": len(full_jobs()), "jobs": full_jobs()},
        })
        self.assertEqual(77, gate.verify_candidate_regression(api_with(routes), REPO, SHA)["run_id"])


class CommandTests(unittest.TestCase):
    def run_cmd(self, fn, env, routes):
        with tempfile.TemporaryDirectory() as tmp:
            event = Path(tmp) / "event.json"
            event.write_text(json.dumps(push_payload()), encoding="utf-8")
            output = Path(tmp) / "output.txt"
            with mock.patch.dict(os.environ, {"GITHUB_EVENT_PATH": str(event),
                                                       "GITHUB_OUTPUT": str(output)}, clear=False):
                fn(env, api_with(routes))
            return output.read_text(encoding="utf-8") if output.exists() else ""

    def test_push_success_writes_outputs(self):
        routes = candidate_routes({
            "/repos/%s/git/ref/tags/%s" % (REPO, TAG): {"object": {"type": "commit", "sha": SHA}},
            "/repos/%s/compare/%s...main" % (REPO, SHA):
                {"status": "identical", "base_commit": {"sha": SHA}, "merge_base_commit": {"sha": SHA}},
            "/repos/%s/releases/tags/%s" % (REPO, TAG): (404, {}),
        })
        out = self.run_cmd(gate.cmd_push, push_env(), routes)
        self.assertIn("tag=" + TAG, out)
        self.assertIn("tag_sha=" + SHA, out)
        self.assertIn("candidate_run=77", out)

    def test_push_existing_release_or_wrong_tag_sha_fails(self):
        routes = candidate_routes({
            "/repos/%s/git/ref/tags/%s" % (REPO, TAG): {"object": {"type": "commit", "sha": SHA}},
            "/repos/%s/compare/%s...main" % (REPO, SHA):
                {"status": "identical", "base_commit": {"sha": SHA}, "merge_base_commit": {"sha": SHA}},
            "/repos/%s/releases/tags/%s" % (REPO, TAG): {"draft": False, "tag_name": TAG},
        })
        with self.assertRaises(gate.GateError):
            self.run_cmd(gate.cmd_push, push_env(), routes)
        routes["/repos/%s/git/ref/tags/%s" % (REPO, TAG)] = {"object": {"type": "commit", "sha": "c" * 40}}
        routes["/repos/%s/releases/tags/%s" % (REPO, TAG)] = (404, {})
        with self.assertRaises(gate.GateError):
            self.run_cmd(gate.cmd_push, push_env(), routes)

    def test_reissue_requires_existing_release_and_evidence(self):
        env = {"GITHUB_REPOSITORY": REPO, "GITHUB_REF": "refs/heads/main",
               "GITHUB_EVENT_NAME": "workflow_call", "INPUT_TAG": TAG}
        routes = candidate_routes({
            "/repos/%s/releases/tags/%s" % (REPO, TAG): {"draft": False, "tag_name": TAG},
            "/repos/%s/git/ref/tags/%s" % (REPO, TAG): {"object": {"type": "commit", "sha": SHA}},
            "/repos/%s/compare/%s...main" % (REPO, SHA):
                {"status": "behind", "base_commit": {"sha": SHA}, "merge_base_commit": {"sha": SHA}},
        })
        with tempfile.TemporaryDirectory() as tmp:
            output = Path(tmp) / "out"
            with mock.patch.dict(os.environ, {"GITHUB_OUTPUT": str(output)}):
                gate.cmd_reissue(env, api_with(routes))
            self.assertIn("tag_sha=" + SHA, output.read_text())
        for broken in (
            {"GITHUB_REF": "refs/tags/" + TAG},
            {"INPUT_TAG": "1.6.1"},
        ):
            with self.subTest(broken=broken), tempfile.TemporaryDirectory() as tmp:
                with mock.patch.dict(os.environ, {"GITHUB_OUTPUT": tmp + "/out"}):
                    with self.assertRaises(gate.GateError):
                        gate.cmd_reissue(dict(env, **broken), api_with(routes))
        routes_missing = dict(routes)
        routes_missing["/repos/%s/releases/tags/%s" % (REPO, TAG)] = (404, {})
        with self.assertRaises(gate.GateError):
            gate.cmd_reissue(env, api_with(routes_missing))

    def test_admin_rollback_and_reissue_routes(self):
        admin_env = {"GITHUB_REPOSITORY": REPO, "GITHUB_REF": "refs/heads/main",
                     "GITHUB_EVENT_NAME": "workflow_dispatch", "INPUT_TAG": TAG,
                     "CONFIRM_TAG": TAG, "REASON": "explicit maintainer authorization"}
        base = candidate_routes({
            "/repos/%s/releases/tags/%s" % (REPO, TAG): {"draft": False, "tag_name": TAG},
            "/repos/%s/git/ref/tags/%s" % (REPO, TAG): {"object": {"type": "commit", "sha": SHA}},
            "/repos/%s/compare/%s...main" % (REPO, SHA):
                {"status": "behind", "base_commit": {"sha": SHA}, "merge_base_commit": {"sha": SHA}},
        })
        with tempfile.TemporaryDirectory() as tmp:
            output = Path(tmp) / "out"
            with mock.patch.dict(os.environ, {"GITHUB_OUTPUT": str(output)}):
                gate.cmd_admin(dict(admin_env, ACTION="rollback"), api_with(base))
            text = output.read_text()
            self.assertIn("action=rollback", text)
            self.assertNotIn("candidate_run", text)
        with tempfile.TemporaryDirectory() as tmp:
            output = Path(tmp) / "out"
            with mock.patch.dict(os.environ, {"GITHUB_OUTPUT": str(output)}):
                gate.cmd_admin(dict(admin_env, ACTION="reissue"), api_with(base))
            self.assertIn("candidate_run=77", output.read_text())
        for wrong in ({"ACTION": "delete"}, {"CONFIRM_TAG": "v9.9.9"}, {"GITHUB_EVENT_NAME": "push"}):
            with self.subTest(wrong=wrong):
                with self.assertRaises(gate.GateError):
                    with tempfile.TemporaryDirectory() as tmp:
                        with mock.patch.dict(os.environ, {"GITHUB_OUTPUT": tmp + "/o"}):
                            env = dict(admin_env, ACTION="rollback")
                            env.update(wrong)
                            gate.cmd_admin(env, api_with(base))


if __name__ == "__main__":
    unittest.main()
