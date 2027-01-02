"""Offline consistency & strict negative controls for CI 2.1 M6 final acceptance matrix (R2)."""
import copy
import hashlib
import json
import unittest

import acceptance_matrix as am

v = am.v

NOW = "2027-01-01T12:00:00Z"
FIRST_OBS = "2027-01-01T11:30:00Z"
OBS = "2027-01-01T11:45:00Z"
COLLECTED = "2027-01-01T11:55:00Z"
EXP = "2027-01-01T15:45:00Z"


class TenRoundBundleFixture:
    def __init__(self, n=10):
        self.repo = "cyq114514/Re-BiliTerminal"
        self.cand = {
            "repository": self.repo,
            "pr": 601,
            "base": "a" * 40,
            "head": "b" * 40,
            "merge": "c" * 40,
            "tree": "d" * 40,
            "parents": ["a" * 40, "b" * 40],
        }
        self.target = {
            "device_id": "round-watch",
            "profile": "wearos_small_round",
            "api": 30,
            "abi": "x86",
        }
        self.pair = {
            "pair_artifact_id": 9001,
            "archive_sha256": "1" * 64,
            "app_sha256": "2" * 64,
            "test_sha256": "3" * 64,
        }
        self.req_ev = list(am.TEN_ROUND_DEVICE_POLICIES["round-watch"]["required_evidence"])
        self.manifest = {}
        self.receipts = {}
        self.contents = {}
        self.rounds = []
        self._next_job = 8000
        self._next_art = 50000
        for rnum in range(1, n + 1):
            self.add_round(rnum)

    def register_evidence(self, run_id, run_attempt, job_id, role, content_text=None, uri_override=None):
        text = content_text if content_text is not None else json.dumps(
            {"run": run_id, "attempt": run_attempt, "job": job_id, "role": role, "ok": True},
            sort_keys=True,
        )
        raw_bytes = text.encode("utf-8")
        digest = hashlib.sha256(raw_bytes).hexdigest()
        self._next_art += 1
        art_id = self._next_art
        entry_path = f"evidence/{role}.json"
        uri = uri_override if uri_override is not None else am.canonical_service_uri(
            self.repo, run_id, run_attempt, job_id, art_id, entry_path
        )
        self.manifest[digest] = {
            "role": role,
            "repository": self.repo,
            "run_id": run_id,
            "run_attempt": run_attempt,
            "job_id": job_id,
            "artifact_id": art_id,
            "artifact_entry_path": entry_path,
            "content_type": "application/json",
            "byte_size": len(raw_bytes),
            "sha256": digest,
            "source_uri": uri,
        }
        self.contents[digest] = text
        return digest

    def make_pre_apk_payload(self, run_id, job_id, guest_sha, observed_at=FIRST_OBS, proof_override=None):
        proof_keys = sorted(am.PRE_APK_INFRA_PROOFS["pre-apk-emulator-infra"])
        if proof_override is not None:
            proofs = proof_override
        else:
            proofs = {
                k: self.register_evidence(
                    run_id, 1, job_id, f"pre_apk_proof_{k}",
                    content_text=json.dumps({"proof": k, "run": run_id, "job": job_id}, sort_keys=True),
                )
                for k in proof_keys
            }
        return json.dumps(
            {
                "schema": am.PRE_APK_INFRA_SCHEMA,
                "classification": "INFRA_FAIL",
                "failure_kind": "pre-apk-emulator-infra",
                "candidate": copy.deepcopy(self.cand),
                "run_id": run_id,
                "run_attempt": 1,
                "job_id": job_id,
                "guest_sha256": guest_sha,
                "pre_apk_proofs": proofs,
                "app_installed": False,
                "product_executed": False,
                "terminal_reached": False,
                "observed_at": observed_at,
            },
            sort_keys=True,
        )

    def add_round(self, rnum):
        self._next_job += 1
        job_id = self._next_job
        run_id = 12000 + rnum
        dev = {
            **self.target,
            "run_id": run_id,
            "run_attempt": 1,
            "job_id": job_id,
            "guest_sha256": v.sha(f"guest:{rnum}:final"),
        }
        digests = {role: self.register_evidence(run_id, 1, job_id, role) for role in self.req_ev}
        raw = {
            "candidate": copy.deepcopy(self.cand),
            "round": rnum,
            "build_pair": copy.deepcopy(self.pair),
            "device": copy.deepcopy(dev),
            "status": "PASS",
            "evidence_digests": copy.deepcopy(digests),
            "observed_at": OBS,
            "expires_at": EXP,
        }
        rsha = v.sha(raw)
        self.receipts[rsha] = raw
        self.rounds.append(
            {
                "round": rnum,
                "build_pair": copy.deepcopy(self.pair),
                "device": dev,
                "attempts": 1,
                "first_attempt_status": None,
                "first_attempt_receipt_sha256": None,
                "final_status": "PASS",
                "observed_at": OBS,
                "expires_at": EXP,
                "evidence_digests": digests,
                "receipt_sha256": rsha,
            }
        )

    def attach_retry(self, round_index, first_status, *, attach_first_receipt=True, infra_payload_override=None):
        """Convert round_index (0-based) into a 2-attempt run (failed-job rerun attempt=2)."""
        r = self.rounds[round_index]
        old_rsha = r["receipt_sha256"]
        self.receipts.pop(old_rsha)
        # Re-register final evidence under run_attempt=2 with a new job_id.
        for old_ev in r["evidence_digests"].values():
            self.manifest.pop(old_ev, None)
            self.contents.pop(old_ev, None)
        first_job_id = r["device"]["job_id"]
        self._next_job += 1
        second_job_id = self._next_job
        run_id = r["device"]["run_id"]
        r["device"]["run_attempt"] = 2
        r["device"]["job_id"] = second_job_id
        r["attempts"] = 2
        r["first_attempt_status"] = first_status
        new_digests = {role: self.register_evidence(run_id, 2, second_job_id, role) for role in self.req_ev}
        r["evidence_digests"] = new_digests
        final_raw = {
            "candidate": copy.deepcopy(self.cand),
            "round": r["round"],
            "build_pair": copy.deepcopy(r["build_pair"]),
            "device": copy.deepcopy(r["device"]),
            "status": r["final_status"],
            "evidence_digests": copy.deepcopy(new_digests),
            "observed_at": r["observed_at"],
            "expires_at": r["expires_at"],
        }
        new_rsha = v.sha(final_raw)
        r["receipt_sha256"] = new_rsha
        self.receipts[new_rsha] = final_raw

        if not attach_first_receipt:
            r["first_attempt_receipt_sha256"] = None
            return

        first_guest = v.sha(f"guest:{r['round']}:attempt1")
        fdev = {
            **self.target,
            "run_id": run_id,
            "run_attempt": 1,
            "job_id": first_job_id,
            "guest_sha256": first_guest,
        }
        if first_status == "INFRA_FAIL":
            payload = (
                infra_payload_override
                if infra_payload_override is not None
                else self.make_pre_apk_payload(run_id, first_job_id, first_guest)
            )
            fdigests = {
                am.PRE_APK_INFRA_ROLE: self.register_evidence(
                    run_id, 1, first_job_id, am.PRE_APK_INFRA_ROLE, content_text=payload
                )
            }
        else:
            fdigests = {
                "product_failure_trace": self.register_evidence(
                    run_id, 1, first_job_id, "product_failure_trace"
                )
            }
        first_raw = {
            "candidate": copy.deepcopy(self.cand),
            "round": r["round"],
            "build_pair": copy.deepcopy(self.pair),
            "device": fdev,
            "status": first_status,
            "evidence_digests": fdigests,
            "observed_at": FIRST_OBS,
            "expires_at": EXP,
        }
        fsha = v.sha(first_raw)
        self.receipts[fsha] = first_raw
        r["first_attempt_receipt_sha256"] = fsha

    def build(self):
        return {
            "version": 2,
            "candidate": copy.deepcopy(self.cand),
            "target_device": copy.deepcopy(self.target),
            "required_evidence": list(self.req_ev),
            "build_pair": copy.deepcopy(self.pair),
            "collected_at": COLLECTED,
            "rounds": copy.deepcopy(self.rounds),
            "evidence_manifest": copy.deepcopy(self.manifest),
            "receipts": copy.deepcopy(self.receipts),
            "evidence_contents": copy.deepcopy(self.contents),
        }

    def go(self, bundle=None):
        b = self.build() if bundle is None else bundle
        return am.evaluate_ten_round_stability(b, v.sha(b), NOW)


class AcceptanceMatrixTests(unittest.TestCase):
    def assert_no_authority(self, result):
        for key in ("ready_for_acceptance", "gate_authority", "merge_authorized", "release_authorized"):
            self.assertIs(result[key], False)
        self.assertEqual(result["device_checks"], "NOT_RUN")

    def assert_shadow_positive(self, result):
        self.assert_no_authority(result)
        self.assertIs(result["structure_matches"], True)
        self.assertEqual(result["status"], "STRUCTURAL_MATCH")
        self.assertTrue(result["shadow_only"])
        self.assertEqual(result["online_server_fetch"], "NOT_RUN")
        self.assertIsNone(result["observed_infra_rate_pct"])
        self.assertIsNone(result["evidence_completeness_pct"])

    def assert_blocked(self, result):
        self.assert_no_authority(result)
        self.assertIs(result["structure_matches"], False)
        self.assertEqual(result["status"], "BLOCKED")
        self.assertTrue(result["reasons"])

    def test_caller_cannot_lower_fixed_device_or_matrix_floor(self):
        bundle = TenRoundBundleFixture(10).build()
        result = am.evaluate_ten_round_stability(bundle, v.sha(bundle), NOW, device_policies={
            "round-watch": {"api": 30, "abi": "x86", "profile": "wearos_small_round",
                            "required_evidence": ["preflight"]}
        })
        self.assert_blocked(result)
        self.assertIn("caller-device-policy-override-forbidden", result["reasons"])
        summary = am.validate_matrix_completeness(required_combinations=())
        self.assert_no_authority(summary)
        self.assertFalse(summary["complete"])
        self.assertEqual(len(summary["missing"]["required_combinations_floor"]), len(am.REQUIRED_COMBINATIONS))
        lanes = copy.deepcopy(list(am.REGRESSION_LANES))
        lanes[0]["test_classes"] = []
        summary = am.validate_matrix_completeness(lanes=lanes)
        self.assertFalse(summary["complete"])
        self.assertIn(lanes[0]["id"], summary["missing"]["lane_policy"])

    def test_short_or_malformed_evidence_cannot_be_structural_success(self):
        self.assert_blocked(TenRoundBundleFixture(9).go())
        fx = TenRoundBundleFixture(10)
        bundle = fx.build()
        r = bundle["rounds"][0]
        old = r["receipt_sha256"]
        raw = bundle["receipts"].pop(old)
        # Even if the malformed apparent evidence set matches required roles and is re-hashed,
        # it is not a valid evidence digest map.
        r["evidence_digests"] = list(r["evidence_digests"])
        raw["evidence_digests"] = r["evidence_digests"]
        r["receipt_sha256"] = v.sha(raw)
        bundle["receipts"][r["receipt_sha256"]] = raw
        self.assert_blocked(am.evaluate_ten_round_stability(bundle, v.sha(bundle), NOW))
        bundle = fx.build()
        r = bundle["rounds"][0]
        raw = bundle["receipts"].pop(r["receipt_sha256"])
        raw["round"] = True
        r["receipt_sha256"] = v.sha(raw)
        bundle["receipts"][r["receipt_sha256"]] = raw
        self.assert_blocked(am.evaluate_ten_round_stability(bundle, v.sha(bundle), NOW))

    def test_retry_first_receipt_must_be_unexpired_and_first_job_unique(self):
        fx = TenRoundBundleFixture(10)
        fx.attach_retry(2, "INFRA_FAIL", attach_first_receipt=True)
        bundle = fx.build()
        r = bundle["rounds"][2]
        raw = bundle["receipts"].pop(r["first_attempt_receipt_sha256"])
        raw["expires_at"] = FIRST_OBS
        r["first_attempt_receipt_sha256"] = v.sha(raw)
        bundle["receipts"][r["first_attempt_receipt_sha256"]] = raw
        result = am.evaluate_ten_round_stability(bundle, v.sha(bundle), NOW)
        self.assert_blocked(result)
        self.assertIn("round-3-first-attempt-lineage-invalid", result["reasons"])
        bundle = fx.build()
        r = bundle["rounds"][2]
        raw = bundle["receipts"].pop(r["first_attempt_receipt_sha256"])
        raw["device"]["job_id"] = bundle["rounds"][0]["device"]["job_id"]
        r["first_attempt_receipt_sha256"] = v.sha(raw)
        bundle["receipts"][r["first_attempt_receipt_sha256"]] = raw
        result = am.evaluate_ten_round_stability(bundle, v.sha(bundle), NOW)
        self.assert_blocked(result)
        self.assertIn("reused-job-id-across-rounds", result["reasons"])

    def test_matrix_covers_all_required_dimensions_and_existing_repo_files(self):
        summary = am.validate_matrix_completeness()
        self.assertTrue(summary["complete"], summary)
        self.assertEqual(summary["coverage_scope"],"static-plan-only")
        self.assert_no_authority(summary)
        self.assertEqual(summary["stage_count"], 5)
        self.assertEqual(summary["fault_injection_count"], 8)
        self.assertEqual(summary["missing"]["repo_files"], [])
        self.assertEqual(summary["missing"]["combinations"], [])
        self.assertGreaterEqual(summary["required_combination_count"], 35)
        self.assertFalse(summary["targets_achieved"])
        # Verify combination checking is NOT fooled by global per-dimension unions:
        # removing scale 1.5x from recommend-cards breaks (19, "square", "1.5x", "recommend-cards")
        # even though 1.5x still exists in settings/kitkat-pull-refresh and recommend-cards still exists at 1.0x/1.8x.
        mutated_lanes = copy.deepcopy(list(am.REGRESSION_LANES))
        for lane in mutated_lanes:
            if lane["id"] == "recommend-cards-api19-30":
                lane["scales"] = ["1.0x", "1.8x"]
        mut_summary = am.validate_matrix_completeness(lanes=mutated_lanes)
        self.assertFalse(mut_summary["complete"])
        self.assertEqual(mut_summary["missing"]["scales"], [])  # global union still looks full!
        self.assertIn([19, "square", "1.5x", "recommend-cards"], mut_summary["missing"]["combinations"])
        # Verify explicitly requested domains are mapped to real test classes.
        by_feature = {feat: [] for feat in am.REQUIRED_FEATURES}
        for lane in am.REGRESSION_LANES:
            for feat in lane["features"]:
                by_feature[feat].append(lane["id"])
        for feat in (
            "myspace", "image-and-video-picker", "recommend-cards", "settings-upgrade",
            "comments-and-replies", "notifications", "favorites-and-subscriptions", "watch-later",
        ):
            self.assertTrue(by_feature[feat], f"feature {feat} must be mapped to concrete lanes")

    def test_ten_round_positive_clean_and_verified_infra_retry(self):
        # 1. Synthetic ten rounds match the strict structure, never real acceptance.
        fx = TenRoundBundleFixture(10)
        ok = fx.go()
        self.assert_shadow_positive(ok)
        self.assertEqual(ok["distinct_guests"], 10)
        self.assertEqual(ok["offline_bundle_evidence_completeness_pct"], 100.0)

        # 2. One round with verified pre-APK INFRA retry (real first receipt + real parsed payload + fresh guest)
        fx_infra = TenRoundBundleFixture(10)
        fx_infra.attach_retry(2, "INFRA_FAIL", attach_first_receipt=True)
        out_infra = fx_infra.go()
        self.assert_shadow_positive(out_infra)
        self.assertEqual(out_infra["infra_first_failures"], 1)
        self.assertEqual(out_infra["distinct_guests"], 11)

    def test_r2_four_dot_illegal_inputs_and_boolean_self_attestation_are_rejected(self):
        # Dot Counterexample 1: Product failure retried to PASS -> MUST BE BLOCKED (FLAKY)
        fx1 = TenRoundBundleFixture(10)
        fx1.attach_retry(3, "PRODUCT_FAIL", attach_first_receipt=True)
        out1 = fx1.go()
        self.assert_blocked(out1)
        self.assertTrue(any("flaky" in r for r in out1["reasons"]), out1["reasons"])

        # Dot Counterexample 2: Forged SHA / invalid pair_artifact_id (string/bool/zero-sha) -> BLOCKED
        for mut_label, mut_fn in (
            ("non-hex-app-sha", lambda b: b["build_pair"].__setitem__("app_sha256", "not-a-sha")),
            ("zero-app-sha", lambda b: b["build_pair"].__setitem__("app_sha256", "0" * 64)),
            ("string-artifact-id", lambda b: b["build_pair"].__setitem__("pair_artifact_id", "9001")),
            ("bool-artifact-id", lambda b: b["build_pair"].__setitem__("pair_artifact_id", True)),
        ):
            with self.subTest(mut_label=mut_label):
                b = TenRoundBundleFixture(10).build()
                mut_fn(b)
                out2 = am.evaluate_ten_round_stability(b, v.sha(b), NOW)
                self.assert_blocked(out2)

        # Dot Counterexample 3: Duplicate round numbers (two rounds numbered 1) -> BLOCKED
        fx3 = TenRoundBundleFixture(10)
        b3 = fx3.build()
        b3["rounds"][1]["round"] = 1
        old_sha = b3["rounds"][1]["receipt_sha256"]
        raw = b3["receipts"].pop(old_sha)
        raw["round"] = 1
        new_sha = v.sha(raw)
        b3["receipts"][new_sha] = raw
        b3["rounds"][1]["receipt_sha256"] = new_sha
        out3 = am.evaluate_ten_round_stability(b3, v.sha(b3), NOW)
        self.assert_blocked(out3)
        self.assertIn("duplicate-round-number", out3["reasons"])
        self.assertIn("noncontiguous-or-duplicate-round-numbers", out3["reasons"])

        # Dot Counterexample 4a: INFRA retry with NO first-attempt raw receipt -> BLOCKED
        fx4a = TenRoundBundleFixture(10)
        fx4a.attach_retry(5, "INFRA_FAIL", attach_first_receipt=False)
        out4a = fx4a.go()
        self.assert_blocked(out4a)
        self.assertIn("round-6-missing-first-attempt-raw-receipt", out4a["reasons"])

        # Dot Counterexample 4b: INFRA retry with role-only stub payload (no real classification/proofs) -> BLOCKED
        fx4b = TenRoundBundleFixture(10)
        fx4b.attach_retry(
            5, "INFRA_FAIL", attach_first_receipt=True,
            infra_payload_override=json.dumps({"role": "pre_apk_infra_failure", "ok": True}),
        )
        out4b = fx4b.go()
        self.assert_blocked(out4b)
        self.assertTrue(any("invalid-pre-apk-infra-payload" in r for r in out4b["reasons"]), out4b["reasons"])

        # Extra Counterexample 5: Boolean `evidence_complete: True` self-attestation is rejected by schema
        b5 = TenRoundBundleFixture(10).build()
        b5["rounds"][0]["evidence_complete"] = True
        out5 = am.evaluate_ten_round_stability(b5, v.sha(b5), NOW)
        self.assert_blocked(out5)

        # Extra Counterexample 6: External fake source_uri or tampered evidence bytes -> BLOCKED
        b6 = TenRoundBundleFixture(10).build()
        first_ev = next(iter(b6["evidence_manifest"]))
        b6["evidence_manifest"][first_ev]["source_uri"] = "https://evil.example/fake.json"
        out6 = am.evaluate_ten_round_stability(b6, v.sha(b6), NOW)
        self.assert_blocked(out6)
        self.assertTrue(any("untrusted-evidence-source-uri" in r for r in out6["reasons"]), out6["reasons"])

        b7 = TenRoundBundleFixture(10).build()
        first_ev7 = next(iter(b7["evidence_contents"]))
        b7["evidence_contents"][first_ev7] = "TAMPERED_BYTES"
        out7 = am.evaluate_ten_round_stability(b7, v.sha(b7), NOW)
        self.assert_blocked(out7)
        self.assertTrue(any("forged-evidence-digest" in r for r in out7["reasons"]), out7["reasons"])

        # R3 Counterexample A (Dot): shrinking bundle.required_evidence to ["preflight"] only MUST be rejected
        # against the independent fixed device policy (never accept self-reported shrunken scope).
        fx8 = TenRoundBundleFixture(10)
        b8 = fx8.build()
        b8["required_evidence"] = ["preflight"]
        out8 = am.evaluate_ten_round_stability(b8, v.sha(b8), NOW)
        self.assert_blocked(out8)
        self.assertIn("reduced-or-mismatched-required-evidence-policy", out8["reasons"])
        self.assertTrue(out8["shadow_only"])
        self.assertEqual(out8["online_server_fetch"], "NOT_RUN")

        # R3 Counterexample B (Dot): all 5 pre_apk_proofs filled with same nonexistent digest MUST be rejected.
        fx9 = TenRoundBundleFixture(10)
        proof_keys = sorted(am.PRE_APK_INFRA_PROOFS["pre-apk-emulator-infra"])
        r_target = fx9.rounds[4]
        bad_payload = fx9.make_pre_apk_payload(
            r_target["device"]["run_id"],
            r_target["device"]["job_id"],
            v.sha(f"guest:{r_target['round']}:attempt1"),
            proof_override={k: "9" * 64 for k in proof_keys},
        )
        fx9.attach_retry(4, "INFRA_FAIL", attach_first_receipt=True, infra_payload_override=bad_payload)
        out9 = fx9.go()
        self.assert_blocked(out9)
        self.assertTrue(any("invalid-pre-apk-infra-payload" in r for r in out9["reasons"]), out9["reasons"])


    def _rebind_uri(self, entry):
        entry["source_uri"] = am.canonical_service_uri(
            entry["repository"], entry["run_id"], entry["run_attempt"], entry["job_id"],
            entry["artifact_id"], entry["artifact_entry_path"])

    def _rewrite_receipt(self, bundle, row, rewrite):
        old = row["receipt_sha256"]
        receipt = bundle["receipts"].pop(old)
        rewrite(row, receipt)
        row["receipt_sha256"] = v.sha(receipt)
        bundle["receipts"][row["receipt_sha256"]] = receipt

    def test_distinct_runs_even_when_job_ids_receipts_and_uris_rebound(self):
        bundle = TenRoundBundleFixture(10).build()
        for row in bundle["rounds"]:
            def rewrite(row, receipt):
                row["device"]["run_id"] = 777777
                receipt["device"]["run_id"] = 777777
            self._rewrite_receipt(bundle, row, rewrite)
        for entry in bundle["evidence_manifest"].values():
            entry["run_id"] = 777777
            self._rebind_uri(entry)
        result = am.evaluate_ten_round_stability(bundle, v.sha(bundle), NOW)
        self.assert_blocked(result)
        self.assertIn("reused-workflow-run-across-rounds", result["reasons"])
        self.assertEqual(result["distinct_runs"], 1)

    def test_artifact_id_is_immutable_owner_with_unique_entries(self):
        # Mutually consistent URIs still cannot reassign one object to other jobs.
        for mode in ("all-cross-job", "reuse-build", "duplicate-member"):
            bundle = TenRoundBundleFixture(10).build()
            entries = list(bundle["evidence_manifest"].values())
            first = entries[0]
            for entry in (entries if mode != "duplicate-member" else entries[1:2]):
                entry["artifact_id"] = (bundle["build_pair"]["pair_artifact_id"]
                                        if mode == "reuse-build" else first["artifact_id"])
                if mode == "duplicate-member":
                    entry["artifact_entry_path"] = first["artifact_entry_path"]
                self._rebind_uri(entry)
            result = am.evaluate_ten_round_stability(bundle, v.sha(bundle), NOW)
            with self.subTest(mode=mode):
                self.assert_blocked(result)
                detail = {"all-cross-job":"cross-job-artifact-id-reuse",
                          "reuse-build":"build-artifact-reused-as-evidence",
                          "duplicate-member":"duplicate-artifact-entry-or-evidence"}[mode]
                self.assertTrue(any(detail in r for r in result["reasons"]))
        # Multiple exact, distinct members from one immutable artifact in one job ARE legal.
        bundle = TenRoundBundleFixture(10).build()
        entries = list(bundle["evidence_manifest"].values())
        aid = entries[0]["artifact_id"]
        for entry in entries:
            if entry["job_id"] == entries[0]["job_id"]:
                entry["artifact_id"] = aid
                self._rebind_uri(entry)
        self.assert_shadow_positive(am.evaluate_ten_round_stability(bundle, v.sha(bundle), NOW))

    def test_retry_first_attempt_artifact_cannot_be_reassigned_to_final_job(self):
        fx = TenRoundBundleFixture(10)
        fx.attach_retry(0, "INFRA_FAIL")
        bundle = fx.build()
        row = bundle["rounds"][0]
        evidence = bundle["receipts"][row["first_attempt_receipt_sha256"]]["evidence_digests"]
        first = bundle["evidence_manifest"][evidence[am.PRE_APK_INFRA_ROLE]]
        final_entry = bundle["evidence_manifest"][next(iter(row["evidence_digests"].values()))]
        first["artifact_id"] = final_entry["artifact_id"]
        self._rebind_uri(first)
        res = am.evaluate_ten_round_stability(bundle, v.sha(bundle), NOW)
        self.assert_blocked(res)
        self.assertIn("round-1-missing-or-unverified-first-attempt-infra-evidence",res["reasons"])

    def test_first_pass_separate_from_structurally_recovered_infra(self):
        fx = TenRoundBundleFixture(10)
        clean = fx.go()
        self.assert_shadow_positive(clean)
        self.assertEqual(clean["offline_bundle_uninterrupted_first_pass_rounds"], 10)
        self.assertEqual(clean["reported_first_failures"], [])
        fx.attach_retry(2, "INFRA_FAIL")
        res = fx.go()
        self.assert_shadow_positive(res)
        self.assertEqual(res["offline_bundle_uninterrupted_first_pass_rounds"], 9)
        self.assertEqual(res["reported_first_failures"], [{"round":3,"status":"INFRA_FAIL"}])
        self.assertEqual(res["infra_first_failures"],1)
        fx = TenRoundBundleFixture(10)
        fx.attach_retry(2, "PRODUCT_FAIL")
        res = fx.go()
        self.assert_blocked(res)
        self.assertEqual(res["reported_first_failures"], [{"round":3,"status":"PRODUCT_FAIL"}])
        self.assertEqual(res["offline_bundle_uninterrupted_first_pass_rounds"],9)

    def test_fixed_standard_device_profiles_exact_not_generic_tokens(self):
        for device, profile in (("small-phone","Nexus One"), ("standard-phone","pixel_2")):
            fx=TenRoundBundleFixture(10)
            policy=am.TEN_ROUND_DEVICE_POLICIES[device]
            fx.target={"device_id":device,"profile":profile,"api":policy["api"],"abi":"x86"}
            fx.req_ev=list(policy["required_evidence"])
            fx.manifest.clear(); fx.contents.clear(); fx.receipts.clear(); fx.rounds.clear()
            for i in range(1,11):
                fx.add_round(i)
            with self.subTest(device=device):
                self.assert_shadow_positive(fx.go())
        self.assertEqual(am.validate_matrix_completeness()["required_combination_count"],37)
        for label in ("Nexus 5", "pixel_2 ", "Pixel_2"):
            b=fx.build()
            b["target_device"]["profile"]=label
            res=am.evaluate_ten_round_stability(b,v.sha(b),NOW)
            self.assert_blocked(res)
            self.assertIn("target-device-policy-mismatch",res["reasons"])

    def test_reject_noncanonical_repository_and_zero_candidate(self):
        for key, value in (("repository","other/repo"), ("tree","0"*40)):
            fx=TenRoundBundleFixture(10)
            b=fx.build()
            b["candidate"][key]=value
            res=am.evaluate_ten_round_stability(b,v.sha(b),NOW)
            self.assert_blocked(res)
            self.assertIn("unexpected-repository" if key=="repository" else "zero-candidate-sha",res["reasons"])

if __name__ == "__main__":
    unittest.main()
