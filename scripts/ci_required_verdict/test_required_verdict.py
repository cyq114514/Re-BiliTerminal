"""Offline negative controls & parallel-shadow tests for CI 2.1 P4 Required Verdict (R3)."""
import copy
import hashlib
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
for rel in ("scripts/ci_release_guard", "scripts/ci_required_verdict"):
    p = str(ROOT / rel)
    if p not in sys.path:
        sys.path.insert(0, p)

import required_verdict as rv
import test_shadow as release_fx

v1 = rv.v

NOW = "2027-01-01T12:00:00Z"
FIRST_OBS = "2027-01-01T11:30:00Z"
OBS = "2027-01-01T11:45:00Z"
COLLECTED = "2027-01-01T11:55:00Z"
EXP = "2027-01-01T15:45:00Z"


class VerdictFixture:
    def __init__(self):
        self.c = {
            "repository": "cyq114514/Re-BiliTerminal",
            "pr": 512,
            "base": "a" * 40,
            "head": "b" * 40,
            "merge": "c" * 40,
            "tree": "d" * 40,
            "parents": ["a" * 40, "b" * 40],
        }
        self.wf_sha = "e" * 40
        self.policy = {
            "version": 1,
            "candidate": copy.deepcopy(self.c),
            "required_checks": {
                "checks": self._spec("规范与环境检查", 1001, ".github/workflows/ci.yml", ["repo_checks"]),
                "build": self._spec("编译自检（Debug）", 1001, ".github/workflows/ci.yml", ["apk_pair"]),
                "unit-test": self._spec("JVM 单元测试", 1001, ".github/workflows/ci.yml", ["junit_xml"]),
                "ui-round": self._spec(
                    "UI 冒烟（圆屏手表）", 1001, ".github/workflows/ci.yml",
                    ["preflight", "junit"], allow_infra_retry=True,
                ),
                "dash-compat": self._spec(
                    "device (19)", 2002, ".github/workflows/indexed-dash-compat.yml",
                    ["preflight", "dash_receipt"], allow_infra_retry=True,
                ),
            },
        }
        self.snapshot = {
            "version": 1,
            "candidate": copy.deepcopy(self.c),
            "policy_sha256": v1.sha(self.policy),
            "collected_at": COLLECTED,
            "observations": [],
            "evidence_manifest": {},
        }
        self.receipts = {"version": 1, "entries": {}, "evidence_contents": {}}
        self._next_job = 7000
        self._next_artifact = 40000

    def _spec(self, check_name, wf_id, wf_path, evidence, allow_infra_retry=False):
        return {
            "check_name": check_name,
            "workflow_id": wf_id,
            "workflow_path": wf_path,
            "expected_workflow_sha": self.wf_sha,
            "trusted_app_slug": "github-actions",
            "allowed_events": ["pull_request"],
            "required_evidence": evidence,
            "max_age_seconds": 3600,
            "allow_infra_retry": allow_infra_retry,
        }

    def register_evidence(
        self,
        cid,
        run_id,
        run_attempt,
        job_id,
        role,
        *,
        content_text=None,
        source_uri_override=None,
        artifact_id=None,
    ):
        """Add one verified evidence artifact bound to exact GitHub Actions service provenance."""
        text = content_text if content_text is not None else json.dumps(
            {"check": cid, "run": run_id, "attempt": run_attempt, "job": job_id, "role": role, "verified": True},
            sort_keys=True,
        )
        raw_bytes = text.encode("utf-8")
        digest = hashlib.sha256(raw_bytes).hexdigest()
        if artifact_id is None:
            self._next_artifact += 1
            artifact_id = self._next_artifact
        entry_path = f"evidence/{role}.json"
        source_uri = source_uri_override if source_uri_override is not None else rv.canonical_service_uri(
            self.c["repository"], run_id, run_attempt, job_id, artifact_id, entry_path
        )
        self.snapshot["evidence_manifest"][digest] = {
            "role": role,
            "check_id": cid,
            "repository": self.c["repository"],
            "run_id": run_id,
            "run_attempt": run_attempt,
            "producer_job_id": job_id,
            "artifact_id": artifact_id,
            "artifact_entry_path": entry_path,
            "content_type": "application/json",
            "byte_size": len(raw_bytes),
            "sha256": digest,
            "source_uri": source_uri,
        }
        self.receipts["evidence_contents"][digest] = text
        return digest

    def make_pre_apk_infra_payload(
        self, cid, run_id, job_id, failure_kind="pre-apk-emulator-infra", observed_at=FIRST_OBS,
        register_proofs=True, proof_override=None,
    ):
        proof_keys = sorted(rv.PRE_APK_INFRA_PROOFS[failure_kind])
        if proof_override is not None:
            proofs = proof_override
        elif register_proofs:
            proofs = {
                k: self.register_evidence(
                    cid, run_id, 1, job_id, f"pre_apk_proof_{k}",
                    content_text=json.dumps({"proof": k, "run": run_id, "job": job_id}, sort_keys=True),
                )
                for k in proof_keys
            }
        else:
            proofs = {k: v1.sha(f"unregistered:{job_id}:{k}") for k in proof_keys}
        return json.dumps(
            {
                "schema": rv.PRE_APK_INFRA_SCHEMA,
                "classification": "INFRA_FAIL",
                "failure_kind": failure_kind,
                "candidate": copy.deepcopy(self.c),
                "run_id": run_id,
                "run_attempt": 1,
                "job_id": job_id,
                "guest_sha256": v1.sha(f"guest:{run_id}:{job_id}:attempt1"),
                "pre_apk_proofs": proofs,
                "app_installed": False,
                "product_executed": False,
                "terminal_reached": False,
                "observed_at": observed_at,
            },
            sort_keys=True,
        )

    def add_first_attempt_receipt(
        self,
        cid,
        status,
        *,
        run_id,
        first_job_id,
        workflow_sha=None,
        observed_at=FIRST_OBS,
        include_pre_apk_proof=True,
        infra_payload_override=None,
    ):
        spec = self.policy["required_checks"][cid]
        fprod = {
            "app_slug": "github-actions",
            "workflow_id": spec["workflow_id"],
            "workflow_path": spec["workflow_path"],
            "workflow_sha": self.wf_sha if workflow_sha is None else workflow_sha,
            "run_id": run_id,
            "run_attempt": 1,
            "job_id": first_job_id,
            "event": "pull_request",
            "ref": f"refs/pull/{self.c['pr']}/merge",
        }
        digests = {}
        if include_pre_apk_proof:
            if status == "INFRA_FAIL":
                payload = (
                    infra_payload_override
                    if infra_payload_override is not None
                    else self.make_pre_apk_infra_payload(cid, run_id, first_job_id, observed_at=observed_at)
                )
                digests[rv.PRE_APK_INFRA_ROLE] = self.register_evidence(
                    cid, run_id, 1, first_job_id, rv.PRE_APK_INFRA_ROLE, content_text=payload
                )
            else:
                digests["product_failure_trace"] = self.register_evidence(
                    cid, run_id, 1, first_job_id, "product_failure_trace"
                )
        raw = {
            "candidate": copy.deepcopy(self.c),
            "check_id": cid,
            "check_name": spec["check_name"],
            "producer": fprod,
            "status": status,
            "evidence_digests": digests,
            "observed_at": observed_at,
            "expires_at": EXP,
        }
        sha = v1.sha(raw)
        self.receipts["entries"][sha] = raw
        return sha, raw

    def add(
        self,
        cid,
        status="PASS",
        *,
        check_name=None,
        app_slug="github-actions",
        workflow_id=None,
        workflow_path=None,
        workflow_sha=None,
        run_id=None,
        run_attempt=1,
        job_id=None,
        event="pull_request",
        ref=None,
        candidate=None,
        latest=True,
        attempts=1,
        first_attempt_status=None,
        first_attempt_receipt_sha256=None,
        observed_at=OBS,
        expires_at=EXP,
        expired=False,
        evidence_digests=None,
        source_uri_override=None,
    ):
        spec = self.policy["required_checks"][cid]
        if job_id is None:
            self._next_job += 1
            job_id = self._next_job
        if run_id is None:
            run_id = 9000 + spec["workflow_id"]
        prod = {
            "app_slug": app_slug,
            "workflow_id": spec["workflow_id"] if workflow_id is None else workflow_id,
            "workflow_path": spec["workflow_path"] if workflow_path is None else workflow_path,
            "workflow_sha": self.wf_sha if workflow_sha is None else workflow_sha,
            "run_id": run_id,
            "run_attempt": run_attempt,
            "job_id": job_id,
            "event": event,
            "ref": f"refs/pull/{self.c['pr']}/merge" if ref is None else ref,
        }
        cand = copy.deepcopy(self.c) if candidate is None else candidate
        if evidence_digests is None:
            digests = {
                role: self.register_evidence(
                    cid, run_id, run_attempt, job_id, role, source_uri_override=source_uri_override
                )
                for role in spec["required_evidence"]
            }
        else:
            digests = evidence_digests
        raw = {
            "candidate": copy.deepcopy(cand),
            "check_id": cid,
            "check_name": spec["check_name"] if check_name is None else check_name,
            "producer": copy.deepcopy(prod),
            "status": status,
            "evidence_digests": copy.deepcopy(digests),
            "observed_at": observed_at,
            "expires_at": expires_at,
        }
        rdigest = v1.sha(raw)
        obs = {
            "check_id": cid,
            "check_name": raw["check_name"],
            "producer": prod,
            "candidate": cand,
            "status": status,
            "latest_for_candidate": latest,
            "attempts": attempts,
            "first_attempt_status": first_attempt_status,
            "first_attempt_receipt_sha256": first_attempt_receipt_sha256,
            "observed_at": observed_at,
            "expires_at": expires_at,
            "expired": expired,
            "evidence_digests": digests,
            "receipt_sha256": rdigest,
        }
        self.snapshot["observations"].append(obs)
        self.receipts["entries"][rdigest] = raw
        return obs, raw

    def pass_all(self):
        for cid in self.policy["required_checks"]:
            self.add(cid, "PASS")

    def go(self, now_utc=NOW):
        return rv.evaluate_required_verdict(
            self.policy,
            self.snapshot,
            self.receipts,
            v1.sha(self.policy),
            v1.sha(self.snapshot),
            now_utc,
        )

    def run_cli(self, now_utc=NOW, legacy_checks=None):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            args = [sys.executable, "-B", str(Path(rv.__file__).resolve()), "--now-utc", now_utc]
            for name, obj in (("policy", self.policy), ("snapshot", self.snapshot), ("receipts", self.receipts)):
                p = root / name
                p.write_text(json.dumps(obj), encoding="utf-8")
                args.extend(["--" + name, str(p)])
            args.extend(["--policy-sha256", v1.sha(self.policy), "--snapshot-sha256", v1.sha(self.snapshot)])
            if legacy_checks is not None:
                lp = root / "legacy.json"
                lp.write_text(json.dumps(legacy_checks), encoding="utf-8")
                args.extend(["--legacy-checks", str(lp)])
            proc = subprocess.run(args, text=True, capture_output=True, timeout=5)
            return proc.returncode, json.loads(proc.stdout), proc.stderr


class RequiredVerdictTests(unittest.TestCase):
    def test_complete_trusted_candidate_returns_shadow_ready_non_authorizing(self):
        f = VerdictFixture()
        f.pass_all()
        out = f.go()
        self.assertTrue(out["evidence_complete_and_green"])
        self.assertEqual(out["verdict"], "SHADOW_READY")
        self.assertTrue(out["shadow_only"])
        self.assertFalse(out["merge_authorized"])
        self.assertFalse(out["replace_existing_checks"])
        self.assertEqual(len(out["verdict_digest"]), 64)

        rc, cli_out, stderr = f.run_cli()
        self.assertEqual(rc, 0, stderr)
        self.assertEqual(cli_out["verdict"], "SHADOW_READY")
        self.assertFalse(cli_out["merge_authorized"])

    def test_r3_spoofed_external_uri_and_role_only_infra_evidence_are_rejected(self):
        # R3 Counterexample 1: External/spoofed source_uri MUST be rejected even with valid SHA-256 bytes.
        for bad_uri in (
            "https://evil.example/fake/preflight.json",
            "actions://runs/job/7004/preflight.json",
            "https://api.github.com/repos/other/repo/actions/runs/10001/attempts/1/jobs/7004/artifacts/40001/evidence/preflight.json",
        ):
            with self.subTest(bad_uri=bad_uri):
                f = VerdictFixture()
                for cid in ("checks", "build", "unit-test", "dash-compat"):
                    f.add(cid, "PASS")
                f.add("ui-round", "PASS", source_uri_override=bad_uri)
                out = f.go()
                self.assertFalse(out["evidence_complete_and_green"])
                self.assertEqual(out["checks"]["ui-round"]["verdict"], "BLOCKED_UNTRUSTED_PRODUCER")
                self.assertIn("untrusted-evidence-source-uri:preflight", out["checks"]["ui-round"]["reasons"])

        # R3 Counterexample 2a: INFRA retry with role name `pre_apk_infra_failure` but generic stub payload
        # (no real classification / no pre-APK proofs) MUST be rejected.
        f2 = VerdictFixture()
        for cid in ("checks", "build", "unit-test", "dash-compat"):
            f2.add(cid, "PASS", run_attempt=1)
        first_sha, _ = f2.add_first_attempt_receipt(
            "ui-round", "INFRA_FAIL", run_id=10001, first_job_id=7950,
            infra_payload_override=json.dumps({"role": "pre_apk_infra_failure", "verified": True}),
        )
        f2.add(
            "ui-round", "PASS", run_id=10001, run_attempt=2, job_id=7951,
            attempts=2, first_attempt_status="INFRA_FAIL", first_attempt_receipt_sha256=first_sha,
        )
        out2 = f2.go()
        self.assertFalse(out2["evidence_complete_and_green"])
        self.assertTrue(any(r.startswith("invalid-pre-apk-infra-evidence:") for r in out2["checks"]["ui-round"]["reasons"]))

        # R3 Counterexample 2b: INFRA payload claiming app_installed=True or PRODUCT_FAIL classification MUST be rejected.
        for field, bad_val in (
            ("app_installed", True),
            ("product_executed", True),
            ("classification", "PRODUCT_FAIL"),
            ("failure_kind", "unknown-infra"),
        ):
            with self.subTest(field=field, bad_val=bad_val):
                f3 = VerdictFixture()
                for cid in ("checks", "build", "unit-test", "dash-compat"):
                    f3.add(cid, "PASS", run_attempt=1)
                doc = json.loads(f3.make_pre_apk_infra_payload("ui-round", 10001, 7960))
                doc[field] = bad_val
                first_sha3, _ = f3.add_first_attempt_receipt(
                    "ui-round", "INFRA_FAIL", run_id=10001, first_job_id=7960,
                    infra_payload_override=json.dumps(doc, sort_keys=True),
                )
                f3.add(
                    "ui-round", "PASS", run_id=10001, run_attempt=2, job_id=7961,
                    attempts=2, first_attempt_status="INFRA_FAIL", first_attempt_receipt_sha256=first_sha3,
                )
                out3 = f3.go()
                self.assertFalse(out3["evidence_complete_and_green"])
                self.assertTrue(any(r.startswith("invalid-pre-apk-infra-evidence:") for r in out3["checks"]["ui-round"]["reasons"]))

        # R4 Counterexample (Dot): all 5 pre_apk_proofs filled with the same nonexistent digest MUST be rejected,
        # and 5 distinct nonexistent digests MUST also be rejected.
        proof_keys = sorted(rv.PRE_APK_INFRA_PROOFS["pre-apk-emulator-infra"])
        for label, bad_proofs in (
            ("same-nonexistent-digest", {k: "9" * 64 for k in proof_keys}),
            ("distinct-nonexistent-digests", {k: v1.sha(f"missing:{k}") for k in proof_keys}),
        ):
            with self.subTest(label=label):
                f4 = VerdictFixture()
                for cid in ("checks", "build", "unit-test", "dash-compat"):
                    f4.add(cid, "PASS", run_attempt=1)
                bad_payload = f4.make_pre_apk_infra_payload(
                    "ui-round", 10001, 7970, proof_override=bad_proofs
                )
                first_sha4, _ = f4.add_first_attempt_receipt(
                    "ui-round", "INFRA_FAIL", run_id=10001, first_job_id=7970,
                    infra_payload_override=bad_payload,
                )
                f4.add(
                    "ui-round", "PASS", run_id=10001, run_attempt=2, job_id=7971,
                    attempts=2, first_attempt_status="INFRA_FAIL", first_attempt_receipt_sha256=first_sha4,
                )
                out4 = f4.go()
                self.assertFalse(out4["evidence_complete_and_green"])
                self.assertEqual(out4["online_server_fetch"], "NOT_RUN")
                self.assertTrue(any(r.startswith("invalid-pre-apk-infra-evidence:") for r in out4["checks"]["ui-round"]["reasons"]))

    def test_r2_five_dot_counterexamples_are_all_rejected(self):
        # 1. Wrong workflow_sha
        f1 = VerdictFixture()
        for cid in ("checks", "build", "unit-test", "dash-compat"):
            f1.add(cid, "PASS")
        f1.add("ui-round", "PASS", workflow_sha="1" * 40)
        out1 = f1.go()
        self.assertFalse(out1["evidence_complete_and_green"])
        self.assertEqual(out1["checks"]["ui-round"]["verdict"], "BLOCKED_UNTRUSTED_PRODUCER")
        self.assertIn("untrusted-workflow-sha", out1["checks"]["ui-round"]["reasons"])

        # 2. run_attempt=99
        f2 = VerdictFixture()
        for cid in ("checks", "build", "unit-test", "dash-compat"):
            f2.add(cid, "PASS")
        f2.add("ui-round", "PASS", run_attempt=99)
        out2 = f2.go()
        self.assertFalse(out2["evidence_complete_and_green"])
        self.assertIn("unauthorized-run-attempt-count", out2["checks"]["ui-round"]["reasons"])

        # 3. INFRA retry without first-attempt raw receipt
        f3 = VerdictFixture()
        for cid in ("checks", "build", "unit-test", "dash-compat"):
            f3.add(cid, "PASS")
        f3.add("ui-round", "PASS", run_attempt=2, attempts=2, first_attempt_status="INFRA_FAIL",
               first_attempt_receipt_sha256=None)
        out3 = f3.go()
        self.assertFalse(out3["evidence_complete_and_green"])
        self.assertIn("missing-first-attempt-raw-receipt", out3["checks"]["ui-round"]["reasons"])

        # 4. observed_at > collected_at
        f4 = VerdictFixture()
        for cid in ("checks", "build", "unit-test", "dash-compat"):
            f4.add(cid, "PASS")
        f4.add("ui-round", "PASS", observed_at="2027-01-01T11:58:00Z")
        out4 = f4.go()
        self.assertFalse(out4["evidence_complete_and_green"])
        self.assertEqual(out4["checks"]["ui-round"]["verdict"], "BLOCKED_STALE_OR_DRIFT")
        self.assertIn("observed-after-snapshot-collection", out4["checks"]["ui-round"]["reasons"])

        # 5. Arbitrary 64-hex digest not in manifest & tampered bytes
        f5a = VerdictFixture()
        for cid in ("checks", "build", "unit-test", "dash-compat"):
            f5a.add(cid, "PASS")
        f5a.add("ui-round", "PASS", evidence_digests={"preflight": "1" * 64, "junit": "2" * 64})
        self.assertFalse(f5a.go()["evidence_complete_and_green"])

        f5b = VerdictFixture()
        f5b.pass_all()
        target_ev = next(iter(f5b.receipts["evidence_contents"]))
        f5b.receipts["evidence_contents"][target_ev] = "TAMPERED_PAYLOAD_BYTES"
        self.assertFalse(f5b.go()["evidence_complete_and_green"])

    def test_valid_infra_retry_with_verified_first_attempt_receipt_and_real_payload_passes(self):
        f = VerdictFixture()
        for cid in ("checks", "build", "unit-test", "dash-compat"):
            f.add(cid, "PASS", run_attempt=1)
        first_sha, _ = f.add_first_attempt_receipt(
            "ui-round", "INFRA_FAIL", run_id=10001, first_job_id=7910, include_pre_apk_proof=True
        )
        f.add(
            "ui-round", "PASS",
            run_id=10001, run_attempt=2, job_id=7911,
            attempts=2, first_attempt_status="INFRA_FAIL",
            first_attempt_receipt_sha256=first_sha,
        )
        out = f.go()
        self.assertTrue(out["evidence_complete_and_green"])
        self.assertEqual(out["verdict"], "SHADOW_READY")
        self.assertEqual(out["checks"]["ui-round"]["first_attempt_status"], "INFRA_FAIL")
        self.assertEqual(out["checks"]["ui-round"]["first_attempt_receipt_sha256"], first_sha)

    def test_missing_skipped_cancelled_timeout_in_progress_and_failures_all_fail_closed(self):
        f_miss = VerdictFixture()
        for cid in ("checks", "build", "unit-test", "ui-round"):
            f_miss.add(cid, "PASS")
        self.assertEqual(f_miss.go()["checks"]["dash-compat"]["verdict"], "BLOCKED_MISSING")

        for bad_status in (
            "SKIPPED", "NOT_RUN", "NOT_REQUIRED", "IN_PROGRESS",
            "CANCELLED", "TIMEOUT", "INFRA_FAIL", "PRODUCT_FAIL",
            "FIXTURE_FAIL", "FLAKY", "UNKNOWN",
        ):
            with self.subTest(status=bad_status):
                f = VerdictFixture()
                for cid in ("checks", "build", "unit-test", "dash-compat"):
                    f.add(cid, "PASS")
                f.add("ui-round", bad_status)
                self.assertFalse(f.go()["evidence_complete_and_green"])

    def test_product_retry_flaky_and_stage2_comparison_and_release_guard_interop(self):
        # Product failure retried to PASS -> BLOCKED_FLAKY
        f4 = VerdictFixture()
        for cid in ("checks", "build", "unit-test", "dash-compat"):
            f4.add(cid, "PASS")
        first_sha, _ = f4.add_first_attempt_receipt(
            "ui-round", "PRODUCT_FAIL", run_id=10001, first_job_id=7920, include_pre_apk_proof=True
        )
        f4.add(
            "ui-round", "PASS", run_id=10001, run_attempt=2, job_id=7921,
            attempts=2, first_attempt_status="PRODUCT_FAIL", first_attempt_receipt_sha256=first_sha,
        )
        out4 = f4.go()
        self.assertFalse(out4["evidence_complete_and_green"])
        self.assertEqual(out4["checks"]["ui-round"]["verdict"], "BLOCKED_FLAKY")

        # Stage-2 parallel comparison + #350 release guard interop
        legacy_all_green = {
            "规范与环境检查": "success",
            "编译自检（Debug）": "success",
            "JVM 单元测试": "success",
            "UI 冒烟（圆屏手表）": "success",
            "device (19)": "success",
        }
        f = VerdictFixture()
        f.pass_all()
        out = f.go()
        self.assertEqual(rv.compare_with_legacy_checks(out, legacy_all_green)["comparison"], "CONCORDANT_PASS")
        legacy_red = dict(legacy_all_green, **{"UI 冒烟（小屏手机）": "failure"})
        self.assertTrue(rv.compare_with_legacy_checks(out, legacy_red)["cutover_blocker"])

        a, o = release_fx.sample("new")
        a["rc"]["gate_digest"] = out["verdict_digest"]
        o["rc"]["gate_digest"] = out["verdict_digest"]
        a["grant"] = release_fx.approval_binding(a, o)
        res = release_fx.compare(a, o, release_fx.NOW)
        self.assertEqual(res.observation, "MATCH_NEW")
        self.assertTrue(res.shadow_only)
        self.assertFalse(res.authorizes_any_action)


if __name__ == "__main__":
    unittest.main()
