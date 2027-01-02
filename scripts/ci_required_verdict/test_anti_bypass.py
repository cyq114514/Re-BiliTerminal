"""Anti-bypass host controls for CI 2.1 P4 Required Verdict (shadow only).

Each case models one concrete bypass attempt against the offline evaluator:
producer spoofing, stale/expired green evidence, duplicate/conflicting checks,
candidate drift, run-attempt budget tampering, manifest path/URI tampering,
unreferenced receipts/evidence, retry receipt reuse, input digest mismatch, and
Stage-2 cutover when the new gate would miss a legacy failure.

All outcomes stay shadow-only: passing means the evaluator refuses to authorize
the merge unless every strict condition is met, never that a real GitHub gate
exists.
"""
import json
import sys
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
for rel in ("scripts/ci_release_guard", "scripts/ci_required_verdict"):
    p = str(ROOT / rel)
    if p not in sys.path:
        sys.path.insert(0, p)

import required_verdict as rv
from test_required_verdict import NOW, OBS, VerdictFixture

v1 = rv.v


def fixture_with(target_cid, target_status="PASS", **kwargs):
    """All required checks pass except target_cid, which is added last with overrides."""
    f = VerdictFixture()
    for cid in f.policy["required_checks"]:
        if cid != target_cid:
            f.add(cid, "PASS")
    f.add(target_cid, target_status, **kwargs)
    return f


class AntiBypassTests(unittest.TestCase):
    def test_full_pass_stays_non_authorizing_shadow_only(self):
        f = VerdictFixture()
        f.pass_all()
        out = f.go()
        self.assertTrue(out["evidence_complete_and_green"])
        self.assertEqual(out["verdict"], "SHADOW_READY")
        self.assertTrue(out["shadow_only"])
        self.assertFalse(out["merge_authorized"])
        self.assertFalse(out["replace_existing_checks"])
        self.assertEqual(out["online_server_fetch"], "NOT_RUN")
        self.assertEqual(out["uri_check_scope"], "offline-logical-locator-only")

    def test_producer_event_ref_path_id_and_app_spoofing_rejected(self):
        pr = VerdictFixture().c["pr"]
        cases = (
            ("push-event", {"event": "push"}),
            ("dispatch-event", {"event": "workflow_dispatch"}),
            ("pr-head-ref", {"ref": f"refs/pull/{pr}/head"}),
            ("main-ref", {"ref": "refs/heads/main"}),
            ("wrong-workflow-id", {"workflow_id": 9999}),
            ("wrong-workflow-path", {"workflow_path": ".github/workflows/rogue.yml"}),
            ("untrusted-app", {"app_slug": "custom-gate-app"}),
        )
        for label, kwargs in cases:
            with self.subTest(label=label):
                f = fixture_with("ui-round", "PASS", **kwargs)
                out = f.go()
                self.assertFalse(out["evidence_complete_and_green"])
                self.assertEqual(out["checks"]["ui-round"]["verdict"], "BLOCKED_UNTRUSTED_PRODUCER")
                self.assertIn("untrusted-producer-or-workflow", out["checks"]["ui-round"]["reasons"])

    def test_wrong_workflow_sha_and_candidate_drift_rejected(self):
        f = fixture_with("ui-round", "PASS", workflow_sha="1" * 40)
        out = f.go()
        self.assertFalse(out["evidence_complete_and_green"])
        self.assertEqual(out["checks"]["ui-round"]["verdict"], "BLOCKED_UNTRUSTED_PRODUCER")
        self.assertIn("untrusted-workflow-sha", out["checks"]["ui-round"]["reasons"])

        for label, mutate in (
            ("head-drift", lambda c: c.update(head="f" * 40) or c["parents"].__setitem__(1, c["head"])),
            ("tree-drift", lambda c: c.update(tree="f" * 40)),
            ("base-drift", lambda c: c.update(base="f" * 40) or c["parents"].__setitem__(0, c["base"])),
        ):
            with self.subTest(label=label):
                f2 = VerdictFixture()
                for cid in ("checks", "build", "unit-test", "dash-compat"):
                    f2.add(cid, "PASS")
                cand = json.loads(json.dumps(f2.c))
                mutate(cand)
                f2.add("ui-round", "PASS", candidate=cand)
                out2 = f2.go()
                self.assertFalse(out2["evidence_complete_and_green"])
                self.assertEqual(out2["checks"]["ui-round"]["verdict"], "BLOCKED_STALE_OR_DRIFT")
                self.assertIn("candidate-sha-or-tree-drift", out2["checks"]["ui-round"]["reasons"])

    def test_duplicate_check_observation_is_conflict_not_green(self):
        f = fixture_with("ui-round", "PASS")
        f.add("ui-round", "PASS")
        out = f.go()
        self.assertFalse(out["evidence_complete_and_green"])
        self.assertEqual(out["checks"]["ui-round"]["verdict"], "BLOCKED_CONFLICT")
        self.assertIn("conflicting-duplicate-check-observations", out["checks"]["ui-round"]["reasons"])

    def test_stale_expired_superseded_and_future_evidence_rejected(self):
        cases = (
            ("not-latest", {"latest": False}, NOW, "BLOCKED_STALE_OR_DRIFT",
             "stale-green-superseded-by-newer-run"),
            ("expired-flag", {"expired": True}, NOW, "BLOCKED_STALE_OR_DRIFT",
             "expired-or-stale-evidence"),
            ("past-max-age", {}, "2027-01-01T13:30:00Z", "BLOCKED_STALE_OR_DRIFT",
             "expired-or-stale-evidence"),
            ("future-observed", {"observed_at": "2027-01-01T12:05:00Z"}, NOW,
             "BLOCKED_STALE_OR_DRIFT", "observed-after-snapshot-collection"),
        )
        for label, kwargs, now_utc, category, reason in cases:
            with self.subTest(label=label):
                f = fixture_with("ui-round", "PASS", **kwargs)
                out = f.go(now_utc=now_utc)
                self.assertFalse(out["evidence_complete_and_green"])
                self.assertEqual(out["checks"]["ui-round"]["verdict"], category)
                self.assertIn(reason, out["checks"]["ui-round"]["reasons"])

    def test_attempt_budget_and_run_identity_mixing_rejected(self):
        f1 = fixture_with("ui-round", "PASS", run_attempt=2, attempts=1)
        out1 = f1.go()
        self.assertFalse(out1["evidence_complete_and_green"])
        self.assertEqual(out1["checks"]["ui-round"]["verdict"], "BLOCKED_CONFLICT")
        self.assertIn("run-attempt-mismatch-for-single-attempt", out1["checks"]["ui-round"]["reasons"])

        f2 = fixture_with(
            "ui-round", "PASS", run_attempt=3, attempts=2,
            first_attempt_status="INFRA_FAIL", first_attempt_receipt_sha256="1" * 64,
        )
        out2 = f2.go()
        self.assertFalse(out2["evidence_complete_and_green"])
        self.assertIn("unauthorized-run-attempt-count", out2["checks"]["ui-round"]["reasons"])

        # Same (workflow_id, run_id) must not mix different workflow_sha definitions.
        f3 = VerdictFixture()
        f3.add("checks", "PASS", run_id=10001, workflow_sha=f3.wf_sha)
        f3.add("build", "PASS", run_id=10001, workflow_sha="f" * 40)
        f3.add("unit-test", "PASS")
        f3.add("ui-round", "PASS")
        f3.add("dash-compat", "PASS")
        out3 = f3.go()
        self.assertFalse(out3["evidence_complete_and_green"])
        self.assertIn("BLOCKED_CROSS_ATTEMPT_MIX", out3["blocking_categories"])
        self.assertIn("inconsistent-workflow-sha-in-run", out3["checks"]["checks"]["reasons"])

    def test_manifest_path_traversal_and_uri_mutation_rejected(self):
        f = VerdictFixture()
        f.pass_all()
        entry = next(iter(f.snapshot["evidence_manifest"].values()))
        entry["artifact_entry_path"] = "../../escape.json"
        rc, out, _stderr = f.run_cli()
        self.assertEqual(rc, 1)
        self.assertFalse(out["evidence_complete_and_green"])
        self.assertEqual(out["reason"], "invalid-artifact-entry-path")

        f2 = VerdictFixture()
        f2.pass_all()
        target = next(iter(f2.snapshot["evidence_manifest"].values()))
        target["source_uri"] += "?raw=1"
        out2 = f2.go()
        self.assertFalse(out2["evidence_complete_and_green"])
        self.assertIn(
            f"untrusted-evidence-source-uri:{target['role']}",
            out2["checks"][target["check_id"]]["reasons"],
        )

    def test_unreferenced_receipt_and_evidence_rejected(self):
        f1 = VerdictFixture()
        f1.pass_all()
        f1.receipts["entries"]["1" * 64] = {"orphan": True}
        out1 = f1.go()
        self.assertFalse(out1["evidence_complete_and_green"])
        self.assertIn("extra-unreferenced-receipts", out1["global_reasons"])
        self.assertIn("BLOCKED_INCOMPLETE_EVIDENCE", out1["blocking_categories"])

        f2 = VerdictFixture()
        f2.pass_all()
        f2.register_evidence("checks", 9000 + 1001, 1, 7000, "unused_extra_role")
        out2 = f2.go()
        self.assertFalse(out2["evidence_complete_and_green"])
        self.assertIn("extra-unreferenced-evidence", out2["global_reasons"])

    def test_retry_first_attempt_receipt_cannot_be_reused_or_cross_bound(self):
        f = VerdictFixture()
        for cid in ("checks", "build", "unit-test", "dash-compat"):
            f.add(cid, "PASS", run_attempt=1)
        first_sha, _ = f.add_first_attempt_receipt(
            "ui-round", "INFRA_FAIL", run_id=10001, first_job_id=7910
        )
        f.add(
            "ui-round", "PASS", run_id=10001, run_attempt=2, job_id=7911,
            attempts=2, first_attempt_status="INFRA_FAIL", first_attempt_receipt_sha256=first_sha,
        )
        # Reuse the proven first-attempt receipt for another required check.
        f.add(
            "dash-compat", "PASS", run_id=10002, run_attempt=2, job_id=7912,
            attempts=2, first_attempt_status="INFRA_FAIL", first_attempt_receipt_sha256=first_sha,
        )
        out = f.go()
        self.assertFalse(out["evidence_complete_and_green"])
        self.assertNotEqual(out["checks"]["dash-compat"]["verdict"], "PASS")
        self.assertIn("first-attempt-lineage-mismatch", out["checks"]["dash-compat"]["reasons"])
        self.assertIn("reused-first-attempt-receipt", out["checks"]["ui-round"]["reasons"])

    def test_untrusted_pins_and_extra_schema_fields_rejected(self):
        f = VerdictFixture()
        f.pass_all()
        with self.assertRaises(rv.v.Invalid):
            rv.evaluate_required_verdict(
                f.policy, f.snapshot, f.receipts, "1" * 64, v1.sha(f.snapshot), NOW
            )
        f.snapshot["observations"][0]["unexpected"] = True
        rc, out, _stderr = f.run_cli()
        self.assertEqual(rc, 1)
        self.assertFalse(out["evidence_complete_and_green"])

    def test_stage2_cutover_blocker_when_verdict_misses_legacy_failure(self):
        legacy_red = {
            "规范与环境检查": "success",
            "编译自检（Debug）": "failure",
            "JVM 单元测试": "success",
            "UI 冒烟（圆屏手表）": "success",
            "device (19)": "success",
        }
        f = VerdictFixture()
        f.pass_all()
        cmp_out = rv.compare_with_legacy_checks(f.go(), legacy_red)
        self.assertEqual(cmp_out["comparison"], "VERDICT_MISSED_LEGACY_FAILURE")
        self.assertTrue(cmp_out["cutover_blocker"])
        self.assertTrue(cmp_out["shadow_only"])
        self.assertFalse(cmp_out["merge_authorized"])

        rc, cli_out, _stderr = f.run_cli(legacy_checks=legacy_red)
        self.assertEqual(rc, 1)
        self.assertFalse(cli_out["evidence_complete_and_green"])
        self.assertTrue(cli_out["parallel_comparison"]["cutover_blocker"])
        self.assertEqual(cli_out["parallel_comparison"]["comparison"], "VERDICT_MISSED_LEGACY_FAILURE")

        legacy_green = dict(legacy_red, **{"编译自检（Debug）": "success"})
        self.assertEqual(
            rv.compare_with_legacy_checks(f.go(), legacy_green)["comparison"], "CONCORDANT_PASS"
        )


if __name__ == "__main__":
    unittest.main()
