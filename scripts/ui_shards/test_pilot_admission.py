"""Simulated platform admission failures. No real tokens, dispatch, or emulator."""
import base64
import copy
import hashlib
import json
from pathlib import Path
import sys
import unittest
from uuid import UUID

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from ui_shards import pilot_admission as p
from ui_shards.test_cohort_inputs import fixture, f, sha


def blob_route(routes, path, ref, raw):
    digest = hashlib.sha1(b"blob %d\0" % len(raw) + raw).hexdigest()
    routes[f"{p.BASE}/contents/{path}?ref={ref}"] = {
        "type": "file", "path": path, "sha": digest, "encoding": "base64",
        "content": base64.b64encode(raw).decode("ascii"),
    }
    return digest


def fixture_full():
    routes, producer = fixture()
    controller = {"repository_id": producer["repository_id"], "sha": "9"*40,
                  "tree": producer["tree"], "workflow_id": 3210}
    ctl_sha, wf_id = controller["sha"], controller["workflow_id"]
    controller["workflow_blob"] = blob_route(routes, p.WORKFLOW_PATH, ctl_sha, b"synthetic controller blob\n")
    std = blob_route(routes, p.STANDARD_PATH, ctl_sha, b"synthetic Standard blob\n")
    blob_route(routes, p.STANDARD_PATH, producer["sha"], b"synthetic Standard blob\n")
    routes[f"{p.BASE}/branches/main"] = {"name": "main", "commit": {"sha": ctl_sha}, "protected": True}
    routes[f"{p.BASE}/git/commits/{ctl_sha}"] = {"sha": ctl_sha, "tree": {"sha": producer["tree"]}}
    routes[f"{p.BASE}/actions/workflows/{wf_id}"] = {
        "id": wf_id, "name": p.WORKFLOW_NAME, "path": p.WORKFLOW_PATH, "state": "active"}
    routes[f"{p.BASE}/actions/runs/{producer['run']}/attempts/1"]["pull_requests"] = [
        {"number": f.PR, "head": {"sha": f.HEAD, "repo": {"id": f.REPO_ID}},
         "base": {"sha": f.BASE, "repo": {"id": f.REPO_ID}}}]
    plan = dict(schema=1, controller=controller, producer=producer, pr=f.PR,
                standard_workflow_blob=std, topology="3shard",
                declared_at="2027-01-01T11:46:00Z", deadline="2027-01-02T00:00:00Z",
                slots=[{"number": i, "nonce": sha(f"slot:{i}".encode())} for i in range(1, 11)])
    _, _, plan["policy_sha256"] = p.build_shard_plan(
        p.candidate(plan), producer["recipe_sha256"], topology="3shard", include_monolithic=True)
    ph = p.v.sha(plan)
    res = dict(schema=1, plan_sha256=ph, bound_at="2027-01-01T11:49:00Z", slots=[])
    rows = []
    repo = {"id": f.REPO_ID, "full_name": p.REPO}
    for slot in plan["slots"]:
        number, nonce = slot["number"], slot["nonce"]
        run = 12000 + number
        routes[f"{p.BASE}/actions/runs/{run}"] = {
            "id": run, "workflow_id": wf_id, "event": "workflow_dispatch", "head_sha": ctl_sha,
            "head_branch": "main", "run_attempt": 1, "path": p.WORKFLOW_PATH,
            "name": p.WORKFLOW_NAME, "display_title": p.run_title(ph, number, nonce),
            "created_at": "2027-01-01T11:47:00Z", "updated_at": "2027-01-01T11:59:00Z",
            "repository": repo, "head_repository": repo, "run_number": 100 + number,
            "status": "completed", "conclusion": "success",
        }
        reservation = dict(number=number, nonce=nonce, run=run, registered_at="2027-01-01T11:48:00Z", jobs={})
        jobs = []
        for lane in p.LANES:
            n = 1 + len(rows)
            job, aid = 40000 + n, 48000 + n
            reservation["jobs"][lane] = {"job": job, "registered_at": res["bound_at"]}
            jobs.append(dict(name="Pilot / " + lane, id=job, run_id=run, run_attempt=1,
                             head_sha=ctl_sha, head_branch="main", workflow_name=p.WORKFLOW_NAME,
                             labels=["ubuntu-latest"], runner_id=n, runner_name="synthetic-runner",
                             status="completed", conclusion="success",
                             started_at="2027-01-01T11:50:00Z", completed_at="2027-01-01T11:58:00Z"))
            row = dict(run=run, attempt=1, job=job, evidence_id=aid, lane=lane, build=dict(producer),
                       boot_id=str(UUID(int=n)), history=["PASS"], raw_sha256=sha(f"raw:{n}".encode()),
                       expires_at="2027-01-02T12:00:00Z", runner_session_sha256=sha(f"session:{n}".encode()),
                       workflow=wf_id, policy_sha256=plan["policy_sha256"], device_id=p.c.DEVICE_ID,
                       profile=p.c.PROFILE, api=p.c.API, abi=p.c.ABI)
            rows.append(row)
            routes[f"{p.BASE}/actions/artifacts/{aid}"] = dict(
                id=aid, name=p.artifact_name(nonce, lane), digest="sha256:"+row["raw_sha256"],
                size_in_bytes=4000, expired=False, expires_at=row["expires_at"],
                created_at="2027-01-01T11:55:00Z", updated_at="2027-01-01T11:56:00Z",
                workflow_run=dict(id=run, repository_id=f.REPO_ID, head_repository_id=f.REPO_ID,
                                  head_sha=ctl_sha))
        routes[f"{p.BASE}/actions/runs/{run}/attempts/1/jobs?per_page=100"] = dict(total_count=len(jobs), jobs=jobs)
        res["slots"].append(reservation)
    return routes, plan, ph, res, rows


class PilotAdmission(unittest.TestCase):
    def probe(self, routes, plan, pin, res, rows):
        self.client = p.c.sc.ReadOnlyGitHubClient(transport=f.FakeTransport(routes))
        out = p.inspect(plan, pin, self.client, now=f.NOW, reservation=res,
                        reservation_sha256=p.v.sha(res) if res is not None else None, rows=rows)
        for key in ("dispatch_authorized", "device_execution_authorized", "merge_authorized",
                    "release_authorized", "replace_existing_gate", "trusted_observer_verified",
                    "installer_verified", "provisioner_verified", "real_android_verified",
                    "ready_for_maintainer_review", "consumer_raw_evidence_verified"):
            self.assertIs(out[key], False, key)
        self.assertEqual(out["real_rounds_verified"], 0)
        self.assertTrue(out["shadow_only"])
        self.assertTrue(set(p.BLOCKERS) <= set(out["blocking_reasons"]))
        self.assertTrue(all(x["method"] == "GET" for x in self.client.calls))
        self.assertLessEqual(len(self.client.calls), 80)
        return out

    def test_even_every_platform_receipt_and_40_rows_are_not_real_proof(self):
        routes, plan, pin, res, rows = fixture_full()
        out = self.probe(routes, plan, pin, res, rows)
        self.assertTrue(out["platform_census_complete"], out["blocking_reasons"])
        self.assertTrue(out["producer_archive_bytes_matched"])
        self.assertEqual(len(out["slots"]), 10)
        self.assertEqual(out["consumer_artifact_metadata_matches"], 40)
        self.assertTrue(out["offline_ledger"]["inventory_consistent"])
        # No caller-supplied proof knobs are allowed.
        for k in ("trusted_observer_verified", "installer_verified", "provisioner_verified"):
            plan[k] = True
            self.assertIn("bad-pilot-plan", self.probe(routes, plan, p.v.sha(plan), res, rows)["blocking_reasons"])
            del plan[k]

    def test_injected_transport_exceptions_never_escape_or_disclose(self):
        routes, plan, pin, res, rows = fixture_full()
        marker = "SYNTHETIC_SECRET_MARKER"
        class NoString:
            def __str__(self):
                raise RuntimeError(marker)
        for exception in (p.c.Invalid(marker), RuntimeError(marker), OSError(marker),
                          p.c.Invalid(NoString()), p.c.Invalid(marker, "other")):
            with self.subTest(exception=type(exception).__name__):
                def fail(path):
                    raise exception
                client = p.c.sc.ReadOnlyGitHubClient(transport=fail)
                out = p.inspect(plan, pin, client, now=f.NOW, reservation=res,
                                reservation_sha256=p.v.sha(res), rows=rows)
                self.assertNotIn(marker, json.dumps(out))
                self.assertIn("platform-or-evidence-unavailable", out["blocking_reasons"])
                self.assertFalse(out["platform_census_complete"])
                for key in ("dispatch_authorized", "device_execution_authorized", "merge_authorized",
                            "release_authorized", "ready_for_maintainer_review", "real_android_verified"):
                    self.assertIs(out[key], False)
                self.assertEqual(out["real_rounds_verified"], 0)

    def test_non_json_ledger_exception_text_is_not_serialized(self):
        routes, plan, pin, res, rows = fixture_full()
        marker = "SYNTHETIC_SECRET_MARKER"
        class BadField:
            def __eq__(self, other):
                raise p.c.Invalid(marker)
        rows[0]["policy_sha256"] = BadField()
        out = self.probe(routes, plan, pin, res, rows)
        self.assertNotIn(marker, json.dumps(out))
        self.assertIn("platform-or-evidence-unavailable", out["blocking_reasons"])
        self.assertIsNone(out["offline_ledger"])
        self.assertFalse(out["platform_census_complete"])

    def test_same_bytes_substituted_artifact_and_unpinned_plan(self):
        routes, plan, pin, res, rows = fixture_full()
        rows[-1]["build"]["artifact_id"] += 1
        out = self.probe(routes, plan, pin, res, rows)
        self.assertIn("different-frozen-build", out["offline_ledger"]["issues"])
        self.assertEqual(out["consumer_artifact_metadata_matches"], 0)
        plan["producer"]["artifact_id"] += 1  # hash unchanged, ID changed
        out = self.probe(routes, plan, pin, res, rows)
        self.assertIn("plan-pin-mismatch", out["blocking_reasons"])
        self.assertFalse(out["producer_archive_bytes_matched"])

    def test_first_attempt_current_run_and_exact_job_attempt(self):
        for target, field in (("run", "run_attempt"), ("job", "run_attempt")):
            with self.subTest(target=target):
                routes, plan, pin, res, rows = fixture_full()
                rid = res["slots"][0]["run"]
                path = f"{p.BASE}/actions/runs/{rid}"
                if target == "run":
                    routes[path][field] = 2
                else:
                    routes[path+"/attempts/1/jobs?per_page=100"]["jobs"][0][field] = 2
                out = self.probe(routes, plan, pin, res, rows)
                self.assertFalse(out["platform_census_complete"])
                self.assertIn("foreign-run-or-nonfirst-attempt" if target == "run" else
                              "job-identity-or-runner-label-mismatch", out["blocking_reasons"])

    def test_late_equal_second_reservation_is_not_prior_registration(self):
        routes, plan, pin, res, rows = fixture_full()
        res["bound_at"] = "2027-01-01T11:50:00Z"
        self.assertIn("late-slot-reservation", self.probe(routes, plan, pin, res, rows)["blocking_reasons"])
        res["bound_at"] = "2027-01-01T11:51:00Z"
        self.assertIn("late-slot-reservation", self.probe(routes, plan, pin, res, rows)["blocking_reasons"])

    def test_no_waiver_or_four_shard_substitution_for_three_shards(self):
        routes, plan, pin, res, rows = fixture_full()
        del res["slots"][-1]["jobs"][p.LANES[-1]]
        self.assertIn("four-required-lanes", self.probe(routes, plan, pin, res, rows)["blocking_reasons"])
        plan["topology"] = "4shard"
        self.assertIn("required-three-shards", self.probe(routes, plan, p.v.sha(plan), res, rows)["blocking_reasons"])

    def test_run_lineage_nonce_and_consecutive_numbers(self):
        for key, val, reason in (
                ("head_sha", "c"*40, "foreign-run-or-nonfirst-attempt"),
                ("head_branch", "untrusted", "foreign-run-or-nonfirst-attempt"),
                ("display_title", "unreserved", "foreign-run-or-nonfirst-attempt"),
                ("run_number", 102, "nonconsecutive-workflow-runs")):
            with self.subTest(key=key):
                routes, plan, pin, res, rows = fixture_full()
                route = f"{p.BASE}/actions/runs/{res['slots'][-1]['run']}"
                routes[route][key] = val
                self.assertIn(reason, self.probe(routes, plan, pin, res, rows)["blocking_reasons"])

    def test_runner_foreign_label_missing_runner_and_untrusted_main(self):
        for key, val, reason in (
                ("labels", ["self-hosted"], "job-identity-or-runner-label-mismatch"),
                ("runner_id", None, "missing-platform-runner"),
                ("runner_name", "", "missing-platform-runner")):
            routes, plan, pin, res, rows = fixture_full()
            route = f"{p.BASE}/actions/runs/{res['slots'][0]['run']}/attempts/1/jobs?per_page=100"
            routes[route]["jobs"][0][key] = val
            self.assertIn(reason, self.probe(routes, plan, pin, res, rows)["blocking_reasons"])
        routes, plan, pin, res, rows = fixture_full()
        routes[f"{p.BASE}/branches/main"]["protected"] = False
        out = self.probe(routes, plan, pin, res, rows)
        self.assertIn("controller-main-not-protected", out["blocking_reasons"])

    def test_ledger_first_failure_partial_or_nonindependent_guest(self):
        for mutation, issue in (
                (lambda r: r[-1].update(history=["INFRA_FAIL","PASS"]), "not-uninterrupted-first-pass"),
                (lambda r: r[-1].update(boot_id=r[0]["boot_id"]), "guest-identity"),
                (lambda r: r[-1].update(runner_session_sha256=r[0]["runner_session_sha256"]), "runner-session-replayed"),
                (lambda r: r.pop(), "incomplete-lanes")):
            routes, plan, pin, res, rows = fixture_full()
            mutation(rows)
            out = self.probe(routes, plan, pin, res, rows)
            self.assertIn(issue, out["offline_ledger"]["issues"])
            self.assertFalse(out["offline_ledger"]["inventory_consistent"])

    def test_consumer_artifact_metadata_mismatch_and_platform_first_red(self):
        routes, plan, pin, res, rows = fixture_full()
        routes[f"{p.BASE}/actions/artifacts/{rows[-1]['evidence_id']}"]["workflow_run"]["id"] += 1
        self.assertIn("consumer-artifact-run-mismatch", self.probe(routes, plan, pin, res, rows)["blocking_reasons"])
        routes, plan, pin, res, rows = fixture_full()
        rid = res["slots"][0]["run"]
        routes[f"{p.BASE}/actions/runs/{rid}"]["conclusion"] = "failure"
        routes[f"{p.BASE}/actions/runs/{rid}/attempts/1/jobs?per_page=100"]["jobs"][0]["conclusion"] = "failure"
        self.assertIn("ledger-job-not-exact-platform-success", self.probe(routes, plan, pin, res, rows)["blocking_reasons"])

    def test_drift_retention_and_missing_future_workflow_fail_closed(self):
        for kind in ("main", "expiry", "workflow", "parent"):
            routes, plan, pin, res, rows = fixture_full()
            if kind == "main":
                routes[f"{p.BASE}/branches/main"]["commit"]["sha"] = "c"*40
                reason = "main-drift-or-malformed"
            elif kind == "expiry":
                routes[f"{p.BASE}/actions/artifacts/{plan['producer']['artifact_id']}"]["expires_at"] = plan["deadline"]
                reason = "producer-retention-or-preregistration-window-insufficient"
            elif kind == "workflow":
                del routes[f"{p.BASE}/actions/workflows/{plan['controller']['workflow_id']}"]
                reason = "platform-or-evidence-unavailable"
            else:
                routes[f"{p.BASE}/actions/runs/{plan['producer']['run']}/attempts/1"]["pull_requests"][0]["number"] += 1
                reason = "producer-pr-unbound"
            with self.subTest(kind=kind):
                self.assertIn(reason, self.probe(routes, plan, pin, res, rows)["blocking_reasons"])


if __name__ == "__main__":
    unittest.main()
