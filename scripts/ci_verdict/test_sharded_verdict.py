"""Negative and equivalence controls for CI 2.1 P1 unified sharded verdict protocol v2 (offline)."""
import copy
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

import shadow as v1
import sharded_verdict as v2

NOW = "2027-01-01T12:00:00Z"
OBS = "2027-01-01T11:30:00Z"
EXP = "2027-01-08T11:30:00Z"


class ShardedFixture:
    def __init__(self, include_monolithic=False):
        self.c = dict(
            repository="cyq114514/Re-BiliTerminal",
            pr=401,
            base="a" * 40,
            head="b" * 40,
            merge="c" * 40,
            tree="d" * 40,
            parents=["a" * 40, "b" * 40],
        )
        self.recipe = "f" * 64
        lanes = {
            "round-core": self._lane(
                "core",
                ["Core#a", "Core#b"],
                ["Core#a", "Core#b", "Core#rot"],
                {"Core#rot": "Wear OS skips system rotation."},
                ["cold-start", "watch-later"],
                ["preflight", "junit", "watch_later"],
            ),
            "round-hiwear": self._lane(
                "hiwear",
                ["Hiwear#a"],
                ["Hiwear#a"],
                {},
                ["cold-start", "hiwear-frames"],
                ["preflight", "junit", "hiwear"],
            ),
            "round-media": self._lane(
                "media",
                ["Media#a"],
                ["Media#a", "Media#b"],
                {},
                ["cold-start", "external-mp4"],
                ["preflight", "junit", "mp4"],
            ),
            "optional-docs": {
                **self._lane(None, ["Docs#link"], ["Docs#link"], {}, ["links"], ["link_log"]),
                "device_id": None,
                "api": None,
                "abi": None,
                "required": False,
                "reason": "unchanged-domain",
                "pair_variant": None,
                "recipe_sha256": None,
                "retry": None,
            },
        }
        if include_monolithic:
            lanes["round-watch-monolithic"] = self._lane(
                None,
                ["Core#a", "Core#b", "Hiwear#a", "Media#a"],
                ["Core#a", "Core#b", "Core#rot", "Hiwear#a", "Media#a", "Media#b"],
                {"Core#rot": "Wear OS skips system rotation."},
                ["cold-start", "watch-later", "hiwear-frames", "external-mp4"],
                ["preflight", "junit", "watch_later", "hiwear", "mp4"],
            )
        self.policy = {
            "version": 2,
            "candidate": copy.deepcopy(self.c),
            "lanes": lanes,
            "shard_groups": {
                "round-watch": {
                    "workflow": ".github/workflows/ci.yml",
                    "device_id": "round-watch",
                    "profile": "wearos_small_round",
                    "api": 30,
                    "abi": "x86",
                    "shards": ["round-core", "round-hiwear", "round-media"],
                    "expected_methods": ["Core#a", "Core#b", "Core#rot", "Hiwear#a", "Media#a", "Media#b"],
                    "expected_required_methods": ["Core#a", "Core#b", "Hiwear#a", "Media#a"],
                    "expected_allowed_skips": {"Core#rot": "Wear OS skips system rotation."},
                    "expected_gates": ["cold-start", "watch-later", "hiwear-frames", "external-mp4"],
                    "expected_required_evidence": ["preflight", "junit", "watch_later", "hiwear", "mp4"],
                    "require_same_pair": True,
                    "require_distinct_guests": True,
                }
            },
        }
        self.ledger = {
            "version": 2,
            "candidate": copy.deepcopy(self.c),
            "policy": v1.sha(self.policy),
            "lanes": {
                lid: {"job_conclusion": "skipped" if not spec["required"] else "success", "attempts": []}
                for lid, spec in self.policy["lanes"].items()
            },
        }
        self.bundle = {"version": 2, "entries": {}}
        self._next_job = 500
        self._next_guest = 1

    def _lane(self, shard, req, expected, skips, gates, evidence):
        return {
            "workflow": ".github/workflows/ci.yml",
            "device_id": "round-watch",
            "profile": "wearos_small_round",
            "api": 30,
            "abi": "x86",
            "shard": shard,
            "required": True,
            "reason": None,
            "methods": req,
            "expected_methods": expected,
            "allowed_skips": skips,
            "gates": gates,
            "required_evidence": evidence,
            "pair_variant": "standard-debug",
            "recipe_sha256": self.recipe,
            "retry": "pre-apk-emulator-infra",
        }

    def pair(self, artifact_id=88, app="4" * 64, test="5" * 64, archive="3" * 64):
        return {
            "subject": v1.sha(self.c),
            "variant": "standard-debug",
            "recipe_sha256": self.recipe,
            "producer_run": 900,
            "producer_attempt": 1,
            "producer_job": 401,
            "artifact_id": artifact_id,
            "archive_sha256": archive,
            "app_sha256": app,
            "test_sha256": test,
        }

    def sync_policy_pin(self):
        """Re-pin ledger and all existing receipts after mutating self.policy."""
        new_pin = v1.sha(self.policy)
        self.ledger["policy"] = new_pin
        new_entries = {}
        for lid, obs in self.ledger["lanes"].items():
            for ref in obs["attempts"]:
                raw = self.bundle["entries"][ref["receipt_sha256"]]
                raw["policy"] = new_pin
                digest = v1.sha(raw)
                ref["receipt_sha256"] = digest
                new_entries[digest] = raw
        self.bundle["entries"] = new_entries

    def add(self, lane_id, kind="terminal", job=None, guest=None, pair=None, expired=False, expires_at=EXP):
        spec = self.policy["lanes"][lane_id]
        refs = self.ledger["lanes"][lane_id]["attempts"]
        n = len(refs) + 1
        if job is None:
            if refs:
                job = refs[0]["binding"]["job"]
            else:
                self._next_job += 1
                job = self._next_job
        if guest is None:
            guest = f"{self._next_guest:064x}"
            self._next_guest += 1
        b = {
            "workflow": spec["workflow"],
            "run": 900,
            "run_attempt": 1,
            "job": job,
            "runner": "gh-ubuntu-24",
            "device_id": spec["device_id"],
            "api": spec["api"],
            "abi": spec["abi"],
            "shard": spec["shard"],
            "guest": guest,
            "execution": n,
        }
        terminal = kind == "terminal"
        conclusion = {
            "terminal": "success",
            "cancelled": "cancelled",
            "not-run": "skipped",
            "timeout": "timed_out",
        }.get(kind, "failure")
        if terminal:
            methods = {m: ("SKIP" if m in spec["allowed_skips"] else "PASS") for m in spec["expected_methods"]}
        elif kind == "product":
            methods = {spec["methods"][0]: "FAIL"}
        else:
            methods = {}
        digests = {k: v1.sha(f"{lane_id}:{n}:{k}") for k in spec["required_evidence"]}
        skip_details = {}
        for m, st in methods.items():
            if st == "SKIP":
                ev_key = "junit" if "junit" in digests else spec["required_evidence"][0]
                skip_details[m] = {
                    "reason": spec["allowed_skips"][m],
                    "evidence_key": ev_key,
                    "evidence_sha256": digests[ev_key],
                }
        used_pair = pair if pair is not None else (
            self.pair() if terminal or kind in v2.PRE_APK_RETRY_KINDS else None
        )
        raw = {
            "candidate": copy.deepcopy(self.c),
            "policy": self.ledger["policy"],
            "lane": lane_id,
            "profile": spec["profile"],
            "binding": copy.deepcopy(b),
            "pair": copy.deepcopy(used_pair),
            "methods": methods,
            "skip_details": skip_details,
            "gates": {g: "PASS" for g in spec["gates"]} if terminal else {},
            "counts": {
                k: sum(st == k.upper() for st in methods.values())
                for k in ("pass", "fail", "error", "skip")
            },
            "evidence": {
                "observed_at": OBS,
                "expires_at": expires_at,
                "expired": expired,
                "digests": digests,
            },
            "terminal": terminal,
        }
        ref = {
            "binding": b,
            "conclusion": conclusion,
            "kind": kind,
            "proof": {k: v1.sha(f"{lane_id}:{n}:{k}") for k in v2.PROOFS_V2[kind]},
            "pair": copy.deepcopy(used_pair),
            "receipt_sha256": v1.sha(raw),
        }
        refs.append(ref)
        self.bundle["entries"][ref["receipt_sha256"]] = raw
        self.ledger["lanes"][lane_id]["job_conclusion"] = conclusion
        return raw, ref

    def repin(self, ref, raw):
        self.bundle["entries"].pop(ref["receipt_sha256"], None)
        ref["receipt_sha256"] = v1.sha(raw)
        self.bundle["entries"][ref["receipt_sha256"]] = raw

    def pass_all_shards(self):
        for lid in ("round-core", "round-hiwear", "round-media"):
            self.add(lid, "terminal")

    def go(self, now_utc=NOW):
        return v2.evaluate_v2(
            self.policy,
            self.ledger,
            self.bundle,
            v1.sha(self.policy),
            v1.sha(self.ledger),
            now_utc,
        )

    def run_cli(self, now_utc=NOW, extra_args=()):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            args = [sys.executable, "-B", str(Path(v2.__file__).resolve()), "--now-utc", now_utc]
            for name, obj in (("policy", self.policy), ("inventory", self.ledger), ("receipts", self.bundle)):
                p = root / name
                p.write_text(json.dumps(obj), encoding="utf-8")
                args.extend(["--" + name, str(p)])
            args.extend(["--policy-sha256", v1.sha(self.policy), "--inventory-sha256", v1.sha(self.ledger)])
            args.extend(extra_args)
            proc = subprocess.run(args, text=True, capture_output=True, timeout=5)
            return proc.returncode, json.loads(proc.stdout), proc.stderr


class ShardedVerdictTests(unittest.TestCase):
    def test_all_shards_pass_and_optional_lane_not_required(self):
        f = ShardedFixture()
        f.pass_all_shards()
        out = f.go()
        self.assertTrue(out["evidence_complete_and_green"])
        self.assertTrue(out["shadow_only"])
        self.assertFalse(out["merge_authorized"])
        self.assertFalse(out["replace_existing_gate"])
        self.assertEqual(out["lanes"]["optional-docs"]["status"], "NOT_REQUIRED")
        grp = out["shard_groups"]["round-watch"]
        self.assertEqual(grp["status"], "PASS")
        self.assertEqual(grp["distinct_guests"], 3)
        self.assertEqual(grp["distinct_apk_pairs"], 1)
        self.assertEqual(grp["observed_total_methods"], 6)
        self.assertEqual(grp["observed_skips"], ["Core#rot"])
        self.assertEqual(grp["observed_skip_details"]["Core#rot"]["reason"], "Wear OS skips system rotation.")
        self.assertEqual(grp["observed_skip_details"]["Core#rot"]["shard_lane"], "round-core")
        self.assertEqual(grp["observed_skip_details"]["Core#rot"]["evidence_key"], "junit")
        self.assertEqual(
            set(grp["observed_required_evidence"]),
            {"preflight", "junit", "watch_later", "hiwear", "mp4"},
        )
        self.assertEqual(
            [item["shard_lane"] for item in grp["observed_required_evidence"]["preflight"]],
            ["round-core", "round-hiwear", "round-media"],
        )
        self.assertEqual(
            [item["shard_lane"] for item in grp["observed_required_evidence"]["watch_later"]],
            ["round-core"],
        )

    def test_all_nine_result_states_supported_and_blocking(self):
        mapping = {
            "product": "PRODUCT_FAIL",
            "pre-apk-emulator-infra": "INFRA_FAIL",
            "fixture": "FIXTURE_FAIL",
            "timeout": "TIMEOUT",
            "cancelled": "CANCELLED",
            "not-run": "NOT_RUN",
            "unknown": "UNKNOWN",
        }
        for kind, expected in mapping.items():
            with self.subTest(kind=kind):
                f = ShardedFixture()
                f.add("round-core", "terminal")
                f.add("round-hiwear", kind)
                f.add("round-media", "terminal")
                out = f.go()
                self.assertFalse(out["evidence_complete_and_green"])
                self.assertEqual(out["lanes"]["round-hiwear"]["status"], expected)
                self.assertEqual(out["shard_groups"]["round-watch"]["status"], expected)

    def test_single_pre_apk_infra_retry_retains_first_failure_and_passes(self):
        f = ShardedFixture()
        f.add("round-core", "terminal")
        _, first = f.add("round-hiwear", "pre-apk-emulator-infra")
        f.add("round-hiwear", "terminal")
        f.add("round-media", "terminal")
        out = f.go()
        self.assertTrue(out["evidence_complete_and_green"])
        self.assertEqual(out["lanes"]["round-hiwear"]["status"], "PASS")
        self.assertEqual(
            out["lanes"]["round-hiwear"]["attempts"][0],
            {"status": "INFRA_FAIL", "receipt_sha256": first["receipt_sha256"]},
        )
        self.assertEqual(out["shard_groups"]["round-watch"]["status"], "PASS")
        self.assertEqual(out["shard_groups"]["round-watch"]["distinct_guests"], 4)

    def test_product_fail_retry_becomes_flaky_and_blocks_group(self):
        f = ShardedFixture()
        f.add("round-core", "terminal")
        f.add("round-hiwear", "product")
        f.add("round-hiwear", "terminal")
        f.add("round-media", "terminal")
        out = f.go()
        self.assertFalse(out["evidence_complete_and_green"])
        self.assertEqual(out["lanes"]["round-hiwear"]["status"], "FLAKY")
        self.assertEqual(out["shard_groups"]["round-watch"]["status"], "FLAKY")

    def test_fixture_timeout_cancelled_cannot_retry_to_pass(self):
        for kind in ("fixture", "timeout", "cancelled", "unknown", "not-run"):
            with self.subTest(kind=kind):
                f = ShardedFixture()
                f.add("round-core", "terminal")
                f.add("round-hiwear", kind)
                f.add("round-hiwear", "terminal")
                f.add("round-media", "terminal")
                out = f.go()
                self.assertFalse(out["evidence_complete_and_green"])
                self.assertEqual(out["lanes"]["round-hiwear"]["status"], "UNKNOWN")
                self.assertEqual(out["shard_groups"]["round-watch"]["status"], "UNKNOWN")

    def test_r2_counterexample_disabling_distinct_guests_or_same_pair_is_rejected(self):
        # Counterexample 1: require_distinct_guests=False with shared guest MUST NOT go green.
        f1 = ShardedFixture()
        shared = "9" * 64
        f1.add("round-core", "terminal", guest=shared)
        f1.add("round-hiwear", "terminal", guest=shared)
        f1.add("round-media", "terminal")
        f1.policy["shard_groups"]["round-watch"]["require_distinct_guests"] = False
        f1.sync_policy_pin()
        with self.assertRaisesRegex(v1.Invalid, "distinct-guests-constraint-disabled"):
            f1.go()
        rc, out, _ = f1.run_cli()
        self.assertEqual(rc, 1)
        self.assertFalse(out["evidence_complete_and_green"])
        self.assertEqual(out["status"], "UNKNOWN")
        self.assertEqual(out["reason"], "distinct-guests-constraint-disabled")

        # Counterexample 2: require_same_pair=False with two APK pairs MUST NOT go green.
        f2 = ShardedFixture()
        f2.add("round-core", "terminal", pair=f2.pair(artifact_id=88, app="4" * 64))
        f2.add("round-hiwear", "terminal", pair=f2.pair(artifact_id=89, app="7" * 64))
        f2.add("round-media", "terminal", pair=f2.pair(artifact_id=88, app="4" * 64))
        f2.policy["shard_groups"]["round-watch"]["require_same_pair"] = False
        f2.sync_policy_pin()
        with self.assertRaisesRegex(v1.Invalid, "same-pair-constraint-disabled"):
            f2.go()
        rc, out, _ = f2.run_cli()
        self.assertEqual(rc, 1)
        self.assertFalse(out["evidence_complete_and_green"])
        self.assertEqual(out["status"], "UNKNOWN")
        self.assertEqual(out["reason"], "same-pair-constraint-disabled")

        # Even when runtime observations happen to be clean, disabling either flag still fails closed.
        for flag, expected_reason in (
            ("require_distinct_guests", "distinct-guests-constraint-disabled"),
            ("require_same_pair", "same-pair-constraint-disabled"),
        ):
            with self.subTest(flag=flag):
                f3 = ShardedFixture()
                f3.pass_all_shards()
                f3.policy["shard_groups"]["round-watch"][flag] = False
                f3.sync_policy_pin()
                with self.assertRaisesRegex(v1.Invalid, expected_reason):
                    f3.go()

    def test_r2_counterexample_shard_group_bypass_missing_duplicate_or_incomplete_member(self):
        # Counterexample 3: deleting entire shard_groups MUST NOT allow shards to pass green.
        f1 = ShardedFixture()
        f1.pass_all_shards()
        f1.policy["shard_groups"] = {}
        f1.sync_policy_pin()
        with self.assertRaisesRegex(v1.Invalid, "unassigned-shard-lanes"):
            f1.go()
        rc, out, _ = f1.run_cli()
        self.assertEqual(rc, 1)
        self.assertFalse(out["evidence_complete_and_green"])
        self.assertEqual(out["status"], "UNKNOWN")
        self.assertEqual(out["reason"], "unassigned-shard-lanes")

        # Leaving one shard lane outside any shard group fails closed as UNKNOWN.
        f2 = ShardedFixture()
        f2.pass_all_shards()
        f2.policy["shard_groups"]["round-watch"]["shards"] = ["round-core", "round-hiwear"]
        f2.policy["shard_groups"]["round-watch"]["expected_methods"] = ["Core#a", "Core#b", "Core#rot", "Hiwear#a"]
        f2.policy["shard_groups"]["round-watch"]["expected_required_methods"] = ["Core#a", "Core#b", "Hiwear#a"]
        f2.policy["shard_groups"]["round-watch"]["expected_gates"] = ["cold-start", "watch-later", "hiwear-frames"]
        f2.policy["shard_groups"]["round-watch"]["expected_required_evidence"] = ["preflight", "junit", "watch_later", "hiwear"]
        f2.sync_policy_pin()
        with self.assertRaisesRegex(v1.Invalid, "unassigned-shard-lanes"):
            f2.go()

        # Putting the same shard lane into two shard groups fails closed.
        f3 = ShardedFixture()
        f3.pass_all_shards()
        f3.policy["shard_groups"]["round-watch-dup"] = copy.deepcopy(f3.policy["shard_groups"]["round-watch"])
        f3.sync_policy_pin()
        with self.assertRaisesRegex(v1.Invalid, "duplicate-shard-group-membership"):
            f3.go()

        # Putting a non-shard lane inside a shard group fails closed.
        f4 = ShardedFixture(include_monolithic=True)
        f4.pass_all_shards()
        f4.add("round-watch-monolithic", "terminal")
        f4.policy["shard_groups"]["round-watch"]["shards"].append("round-watch-monolithic")
        f4.sync_policy_pin()
        with self.assertRaisesRegex(v1.Invalid, "non-shard-lane-in-group"):
            f4.go()

        # Missing execution for one shard member (attempts=[]) yields UNKNOWN and fails closed.
        f5 = ShardedFixture()
        f5.add("round-core", "terminal")
        f5.add("round-hiwear", "terminal")
        # round-media has no attempts
        out5 = f5.go()
        self.assertFalse(out5["evidence_complete_and_green"])
        self.assertEqual(out5["lanes"]["round-media"]["status"], "UNKNOWN")
        self.assertEqual(out5["shard_groups"]["round-watch"]["status"], "UNKNOWN")
        self.assertIn("missing-shard-execution", out5["shard_groups"]["round-watch"]["reasons"])

    def test_r2_skip_must_bind_raw_reason_and_evidence_digest(self):
        # 1. Missing skip_details for an actually SKIPped method -> rejected.
        f1 = ShardedFixture()
        raw, ref = f1.add("round-core", "terminal")
        raw["skip_details"].clear()
        f1.repin(ref, raw)
        f1.add("round-hiwear", "terminal")
        f1.add("round-media", "terminal")
        with self.assertRaisesRegex(v1.Invalid, "skip-details-mismatch"):
            f1.go()

        # 2. Extra skip_details for a PASSed method -> rejected.
        f2 = ShardedFixture()
        raw, ref = f2.add("round-core", "terminal")
        raw["skip_details"]["Core#a"] = {
            "reason": "fabricated",
            "evidence_key": "junit",
            "evidence_sha256": raw["evidence"]["digests"]["junit"],
        }
        f2.repin(ref, raw)
        f2.add("round-hiwear", "terminal")
        f2.add("round-media", "terminal")
        with self.assertRaisesRegex(v1.Invalid, "skip-details-mismatch"):
            f2.go()

        # 3. Altered skip reason (does not match policy allowed_skips byte-for-byte) -> rejected.
        f3 = ShardedFixture()
        raw, ref = f3.add("round-core", "terminal")
        raw["skip_details"]["Core#rot"]["reason"] = "Skipped because emulator was slow."
        f3.repin(ref, raw)
        f3.add("round-hiwear", "terminal")
        f3.add("round-media", "terminal")
        with self.assertRaisesRegex(v1.Invalid, "unapproved-skip-reason"):
            f3.go()

        # 4. Evidence digest does not match raw evidence map -> rejected.
        f4 = ShardedFixture()
        raw, ref = f4.add("round-core", "terminal")
        raw["skip_details"]["Core#rot"]["evidence_sha256"] = "0" * 64
        f4.repin(ref, raw)
        f4.add("round-hiwear", "terminal")
        f4.add("round-media", "terminal")
        with self.assertRaisesRegex(v1.Invalid, "unbound-skip-evidence"):
            f4.go()

        # 5. Evidence key not present in raw evidence digests -> rejected.
        f5 = ShardedFixture()
        raw, ref = f5.add("round-core", "terminal")
        raw["skip_details"]["Core#rot"]["evidence_key"] = "nonexistent_log"
        f5.repin(ref, raw)
        f5.add("round-hiwear", "terminal")
        f5.add("round-media", "terminal")
        with self.assertRaisesRegex(v1.Invalid, "unbound-skip-evidence"):
            f5.go()

    def test_cross_shard_shared_guest_or_apk_mismatch_blocks(self):
        # Shared AVD guest across two shards must fail closed.
        f = ShardedFixture()
        shared = "9" * 64
        f.add("round-core", "terminal", guest=shared)
        f.add("round-hiwear", "terminal", guest=shared)
        f.add("round-media", "terminal")
        out = f.go()
        self.assertFalse(out["evidence_complete_and_green"])
        self.assertEqual(out["shard_groups"]["round-watch"]["status"], "UNKNOWN")
        self.assertIn("cross-shard-shared-guest", out["shard_groups"]["round-watch"]["reasons"])

        # Reusing shard A's failed attempt-1 guest on shard B must also block.
        f2 = ShardedFixture()
        f2.add("round-core", "pre-apk-emulator-infra", guest=shared)
        f2.add("round-core", "terminal")
        f2.add("round-hiwear", "terminal", guest=shared)
        f2.add("round-media", "terminal")
        out2 = f2.go()
        self.assertFalse(out2["evidence_complete_and_green"])
        self.assertIn("cross-shard-shared-guest", out2["shard_groups"]["round-watch"]["reasons"])

        # Different APK pairs across shards must fail closed.
        f3 = ShardedFixture()
        f3.add("round-core", "terminal", pair=f3.pair(artifact_id=88, app="4" * 64))
        f3.add("round-hiwear", "terminal", pair=f3.pair(artifact_id=89, app="7" * 64))
        f3.add("round-media", "terminal", pair=f3.pair(artifact_id=88, app="4" * 64))
        out3 = f3.go()
        self.assertFalse(out3["evidence_complete_and_green"])
        self.assertIn("cross-shard-apk-pair-mismatch", out3["shard_groups"]["round-watch"]["reasons"])

    def test_expired_missing_evidence_wrong_abi_and_workflow_fail_closed(self):
        # Expired timestamp (now > expires_at)
        f = ShardedFixture()
        f.add("round-core", "terminal", expires_at="2027-01-01T11:59:59Z")
        f.add("round-hiwear", "terminal")
        f.add("round-media", "terminal")
        out = f.go(now_utc=NOW)
        self.assertFalse(out["evidence_complete_and_green"])
        self.assertEqual(out["lanes"]["round-core"]["status"], "UNKNOWN")
        self.assertEqual(out["lanes"]["round-core"]["reason"], "expired-evidence")
        self.assertEqual(out["shard_groups"]["round-watch"]["status"], "UNKNOWN")

        # Expired boolean flag
        f2 = ShardedFixture()
        f2.add("round-core", "terminal", expired=True)
        f2.add("round-hiwear", "terminal")
        f2.add("round-media", "terminal")
        self.assertFalse(f2.go()["evidence_complete_and_green"])

        # Missing required raw evidence digest
        f3 = ShardedFixture()
        raw, ref = f3.add("round-core", "terminal")
        raw["evidence"]["digests"].pop("watch_later")
        f3.repin(ref, raw)
        f3.add("round-hiwear", "terminal")
        f3.add("round-media", "terminal")
        with self.assertRaises(v1.Invalid):
            f3.go()

        # Future-dated observed_at (> now_utc) must fail closed.
        f5 = ShardedFixture()
        f5.pass_all_shards()
        with self.assertRaises(v1.Invalid):
            f5.go(now_utc="2027-01-01T11:00:00Z")

        # Non-terminal product/infra failure without any raw evidence digest must fail closed.
        f6 = ShardedFixture()
        f6.add("round-core", "terminal")
        raw6, ref6 = f6.add("round-hiwear", "product")
        raw6["evidence"]["digests"].clear()
        f6.repin(ref6, raw6)
        f6.add("round-media", "terminal")
        with self.assertRaises(v1.Invalid):
            f6.go()

        # Wrong ABI or workflow in binding
        for field, bad_val in (("abi", "armeabi-v7a"), ("workflow", ".github/workflows/other.yml")):
            with self.subTest(field=field):
                f4 = ShardedFixture()
                raw, ref = f4.add("round-core", "terminal")
                raw["binding"][field] = bad_val
                ref["binding"][field] = bad_val
                f4.repin(ref, raw)
                f4.add("round-hiwear", "terminal")
                f4.add("round-media", "terminal")
                with self.assertRaises(v1.Invalid):
                    f4.go()

    def test_smuggled_method_missing_method_and_cli_fail_closed(self):
        # Missing one non-required method breaks exact expected_methods contract.
        f = ShardedFixture()
        f.add("round-core", "terminal")
        f.add("round-hiwear", "terminal")
        raw, ref = f.add("round-media", "terminal")
        raw["methods"].pop("Media#b")
        raw["counts"]["pass"] -= 1
        f.repin(ref, raw)
        with self.assertRaises(v1.Invalid):
            f.go()

        # CLI smoke (positive)
        f2 = ShardedFixture()
        f2.pass_all_shards()
        rc, parsed, stderr = f2.run_cli()
        self.assertEqual(rc, 0, stderr)
        self.assertTrue(parsed["evidence_complete_and_green"])
        self.assertFalse(parsed["merge_authorized"])
        self.assertFalse(parsed["replace_existing_gate"])

    def test_external_monolithic_vs_sharded_equivalence_and_drift_detection(self):
        # 1. Equivalent PASS with independent external monolithic lane + 3-shard group
        f = ShardedFixture(include_monolithic=True)
        f.pass_all_shards()
        f.add("round-watch-monolithic", "terminal")
        out = f.go()
        cmp_out = v2.compare_monolithic_and_sharded(
            out, f.policy, f.ledger, f.bundle, "round-watch-monolithic", "round-watch"
        )
        self.assertEqual(cmp_out["comparison"], "EQUIVALENT_PASS")
        self.assertTrue(cmp_out["shadow_only"])
        self.assertFalse(cmp_out["merge_authorized"])
        self.assertFalse(cmp_out["replace_existing_gate"])
        self.assertEqual(cmp_out["distinct_apk_pairs"], 1)
        self.assertEqual(cmp_out["monolithic_guests"], 1)
        self.assertEqual(cmp_out["sharded_guests"], 3)

        # CLI comparison mode passes when equivalent
        rc, cli_out, stderr = f.run_cli(
            extra_args=("--compare-monolithic", "round-watch-monolithic", "--compare-shard-group", "round-watch")
        )
        self.assertEqual(rc, 0, stderr)
        self.assertEqual(cli_out["monolithic_vs_sharded"]["comparison"], "EQUIVALENT_PASS")

        # 2. Divergent verdict (monolithic PASS vs shard PRODUCT_FAIL)
        f_div = ShardedFixture(include_monolithic=True)
        f_div.add("round-core", "terminal")
        f_div.add("round-hiwear", "product")
        f_div.add("round-media", "terminal")
        f_div.add("round-watch-monolithic", "terminal")
        out_div = f_div.go()
        cmp_div = v2.compare_monolithic_and_sharded(
            out_div, f_div.policy, f_div.ledger, f_div.bundle, "round-watch-monolithic", "round-watch"
        )
        self.assertEqual(cmp_div["comparison"], "DIVERGENT_VERDICT")

        # 3. External monolithic gate has an extra post-gate not covered by shards -> INCOMPLETE_EVIDENCE
        f_drift = ShardedFixture(include_monolithic=True)
        f_drift.policy["lanes"]["round-watch-monolithic"]["gates"].append("extra-monolithic-only-gate")
        f_drift.sync_policy_pin()
        f_drift.pass_all_shards()
        f_drift.add("round-watch-monolithic", "terminal")
        out_drift = f_drift.go()
        cmp_drift = v2.compare_monolithic_and_sharded(
            out_drift, f_drift.policy, f_drift.ledger, f_drift.bundle, "round-watch-monolithic", "round-watch"
        )
        self.assertEqual(cmp_drift["comparison"], "INCOMPLETE_EVIDENCE")
        self.assertIn("monolithic-and-sharded-gates-mismatch", cmp_drift["reasons"])
        rc_drift, cli_drift, _ = f_drift.run_cli(
            extra_args=("--compare-monolithic", "round-watch-monolithic", "--compare-shard-group", "round-watch")
        )
        self.assertEqual(rc_drift, 1)
        self.assertFalse(cli_drift["evidence_complete_and_green"])

        # 4. Shared guest between monolithic lane and one shard -> INCOMPLETE_EVIDENCE
        f_guest = ShardedFixture(include_monolithic=True)
        shared_guest = "a" * 64
        f_guest.add("round-core", "terminal", guest=shared_guest)
        f_guest.add("round-hiwear", "terminal")
        f_guest.add("round-media", "terminal")
        f_guest.add("round-watch-monolithic", "terminal", guest=shared_guest)
        out_guest = f_guest.go()
        cmp_guest = v2.compare_monolithic_and_sharded(
            out_guest, f_guest.policy, f_guest.ledger, f_guest.bundle, "round-watch-monolithic", "round-watch"
        )
        self.assertEqual(cmp_guest["comparison"], "INCOMPLETE_EVIDENCE")
        self.assertIn("monolithic-and-sharded-shared-guest", cmp_guest["reasons"])

        # 5. Monolithic uses a different APK pair than shards -> INCOMPLETE_EVIDENCE
        f_pair = ShardedFixture(include_monolithic=True)
        f_pair.pass_all_shards()
        f_pair.add("round-watch-monolithic", "terminal", pair=f_pair.pair(artifact_id=99, app="8" * 64))
        out_pair = f_pair.go()
        cmp_pair = v2.compare_monolithic_and_sharded(
            out_pair, f_pair.policy, f_pair.ledger, f_pair.bundle, "round-watch-monolithic", "round-watch"
        )
        self.assertEqual(cmp_pair["comparison"], "INCOMPLETE_EVIDENCE")
        self.assertIn("monolithic-and-sharded-apk-pair-mismatch", cmp_pair["reasons"])

        # 6. R3 counterexample: monolithic requires an extra raw evidence receipt not collected by any shard -> NOT EQUIVALENT_PASS!
        f_ev = ShardedFixture(include_monolithic=True)
        f_ev.policy["lanes"]["round-watch-monolithic"]["required_evidence"].append("extra_original_receipt")
        f_ev.sync_policy_pin()
        f_ev.pass_all_shards()
        f_ev.add("round-watch-monolithic", "terminal")
        out_ev = f_ev.go()
        cmp_ev = v2.compare_monolithic_and_sharded(
            out_ev, f_ev.policy, f_ev.ledger, f_ev.bundle, "round-watch-monolithic", "round-watch"
        )
        self.assertEqual(cmp_ev["comparison"], "INCOMPLETE_EVIDENCE")
        self.assertIn("monolithic-and-sharded-required-evidence-mismatch", cmp_ev["reasons"])
        self.assertIn("monolithic-and-sharded-observed-evidence-mismatch", cmp_ev["reasons"])
        rc_ev, cli_ev, _ = f_ev.run_cli(
            extra_args=("--compare-monolithic", "round-watch-monolithic", "--compare-shard-group", "round-watch")
        )
        self.assertEqual(rc_ev, 1)
        self.assertFalse(cli_ev["evidence_complete_and_green"])

        # 7. Shard group declares expected_required_evidence not produced by any shard -> rejected.
        f_sev = ShardedFixture()
        f_sev.pass_all_shards()
        f_sev.policy["shard_groups"]["round-watch"]["expected_required_evidence"].append("extra_original_receipt")
        f_sev.sync_policy_pin()
        with self.assertRaisesRegex(v1.Invalid, "shard-required-evidence-mismatch"):
            f_sev.go()

    def test_r4_shaped_98_method_external_inventory_passes_and_detects_missing_method(self):
        """Exercise external trusted R4-shaped 64/6/28 (98 total, 41 required, 1 skip) inventory."""
        core_all = [f"CoreClass#m{i}" for i in range(63)] + ["UiSmokeTest#rotationSmoke"]
        core_req = [f"CoreClass#m{i}" for i in range(29)]
        hiwear_all = [f"HiwearClass#m{i}" for i in range(6)]
        media_all = [f"MediaClass#m{i}" for i in range(28)]
        media_req = [f"MediaClass#m{i}" for i in range(6)]
        skip_map = {"UiSmokeTest#rotationSmoke": "Wear OS emulator skips system rotation."}
        mono_gates = [
            "cold-start", "junit-contract", "visual-diff", "clannad-record", "watch-later",
            "menu-glyph", "hiwear-ime", "hiwear-manual", "hiwear-account",
            "offline-feed-log", "download-dash-merge", "external-mp4",
        ]

        f = ShardedFixture()
        f.policy["lanes"] = {
            "round-watch-monolithic": f._lane(
                None,
                core_req + hiwear_all + media_req,
                core_all + hiwear_all + media_all,
                skip_map,
                mono_gates,
                ["preflight", "junit", "watch_later", "hiwear", "mp4"],
            ),
            "round-core": f._lane(
                "core",
                core_req,
                core_all,
                skip_map,
                ["cold-start", "junit-contract", "visual-diff", "clannad-record", "watch-later", "menu-glyph"],
                ["preflight", "junit", "watch_later"],
            ),
            "round-hiwear": f._lane(
                "hiwear",
                hiwear_all,
                hiwear_all,
                {},
                ["cold-start", "junit-contract", "visual-diff", "hiwear-ime", "hiwear-manual", "hiwear-account"],
                ["preflight", "junit", "hiwear"],
            ),
            "round-media": f._lane(
                "media",
                media_req,
                media_all,
                {},
                ["cold-start", "junit-contract", "visual-diff", "offline-feed-log", "download-dash-merge", "external-mp4"],
                ["preflight", "junit", "mp4"],
            ),
        }
        f.policy["shard_groups"] = {
            "round-watch-api30": {
                "workflow": ".github/workflows/ci.yml",
                "device_id": "round-watch",
                "profile": "wearos_small_round",
                "api": 30,
                "abi": "x86",
                "shards": ["round-core", "round-hiwear", "round-media"],
                "expected_methods": core_all + hiwear_all + media_all,
                "expected_required_methods": core_req + hiwear_all + media_req,
                "expected_allowed_skips": skip_map,
                "expected_gates": mono_gates,
                "expected_required_evidence": ["preflight", "junit", "watch_later", "hiwear", "mp4"],
                "require_same_pair": True,
                "require_distinct_guests": True,
            }
        }
        f.ledger["lanes"] = {
            lid: {"job_conclusion": "success", "attempts": []} for lid in f.policy["lanes"]
        }
        f.sync_policy_pin()
        for lid in ("round-watch-monolithic", "round-core", "round-hiwear", "round-media"):
            f.add(lid, "terminal")
        out = f.go()
        self.assertTrue(out["evidence_complete_and_green"])
        grp = out["shard_groups"]["round-watch-api30"]
        self.assertEqual(grp["expected_total_methods"], 98)
        self.assertEqual(grp["observed_total_methods"], 98)
        self.assertEqual(grp["observed_skips"], ["UiSmokeTest#rotationSmoke"])
        cmp_out = v2.compare_monolithic_and_sharded(
            out, f.policy, f.ledger, f.bundle, "round-watch-monolithic", "round-watch-api30"
        )
        self.assertEqual(cmp_out["comparison"], "EQUIVALENT_PASS")

        # Independent runs (monolithic vs 3 shards) naturally produce distinct raw bytes/timestamps
        # and therefore distinct SHA-256 digests for same-named evidence roles (e.g. preflight/junit/watch_later).
        # Equivalence does NOT require identical evidence bytes across independent runs, but every
        # artifact's role, provenance (monolithic or shard_lane), and actual digest MUST be independently verifiable.
        mono_ev = cmp_out["monolithic_required_evidence"]
        sharded_ev = cmp_out["sharded_required_evidence"]
        self.assertEqual(set(mono_ev), {"preflight", "junit", "watch_later", "hiwear", "mp4"})
        self.assertEqual(set(sharded_ev), {"preflight", "junit", "watch_later", "hiwear", "mp4"})
        for role in ("preflight", "junit", "watch_later"):
            shard_digests = {item["sha256"] for item in sharded_ev[role]}
            self.assertNotIn(mono_ev[role], shard_digests)
            self.assertTrue(all(len(d) == 64 for d in shard_digests))


if __name__ == "__main__":
    unittest.main()
