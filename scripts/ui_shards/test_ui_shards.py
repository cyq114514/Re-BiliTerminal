"""Comprehensive unit, integration, security confinement, and Dot counterexample tests for Phase 2 UI shard execution layer."""
import copy
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
for extra in (ROOT / "scripts", ROOT / "scripts/ci_verdict", ROOT / "scripts/legacy-resources"):
    if str(extra) not in sys.path:
        sys.path.insert(0, str(extra))

import shadow as verdict_v1
import sharded_verdict as verdict_v2
from ui_shards import cli as shards_cli
from ui_shards.collector import (
    UNVERIFIED_WITNESS_AUTHORITY_REASON,
    collect_and_evaluate,
    render_markdown_summary,
    write_collection_outputs,
)
from ui_shards.executor import (
    AdbShardBackend,
    ExecutionError,
    FaultSpec,
    GUEST_EXIT_MARK,
    ORIGIN_REAL_AVD,
    ORIGIN_SIMULATED,
    ProvisionedGuest,
    RunContext,
    ShardExecutor,
    SimulatedShardBackend,
    derive_guest_identity,
    inject_simulated_illegal_replay,
    sha256_bytes,
    verify_apk_pair_on_disk,
)
from ui_shards.plan import (
    MONOLITHIC_CLASSES,
    MONOLITHIC_GATES,
    MONOLITHIC_LANE_ID,
    MONOLITHIC_REQUIRED_EVIDENCE,
    PAIR_VARIANT,
    PlanError,
    SHARD_GROUP_ID,
    TOPOLOGIES,
    build_shard_plan,
    discover_monolithic_inventory,
    write_plan_bundle,
)
from ui_shards.safe_io import ConfinedRoot, SafeIOError, build_valid_mp4_bytes, compute_confined_tree_digest, inspect_mp4_container
from ui_shards.shadow_compare import (
    MIN_REAL_ACCEPTANCE_ROUNDS,
    aggregate_shadow_rounds,
    compare_shadow_round,
    render_shadow_comparison_markdown,
    write_shadow_comparison_outputs,
)
from ui_shards.sim_evidence import make_blank_png

NOW = "2027-01-01T12:00:00Z"
OBS = "2027-01-01T11:30:00Z"
EXP = "2027-01-08T11:30:00Z"


def make_candidate():
    return {
        "repository": "cyq114514/Re-BiliTerminal",
        "pr": 402,
        "base": "a" * 40,
        "head": "b" * 40,
        "merge": "c" * 40,
        "tree": "d" * 40,
        "parents": ["a" * 40, "b" * 40],
    }


def make_pair(candidate, recipe, artifact_id=8801, app_seed="app", test_seed="test"):
    return {
        "subject": verdict_v1.sha(candidate),
        "variant": PAIR_VARIANT,
        "recipe_sha256": recipe,
        "producer_run": 9001,
        "producer_attempt": 1,
        "producer_job": 4001,
        "artifact_id": artifact_id,
        "archive_sha256": verdict_v1.sha(f"archive:{artifact_id}"),
        "app_sha256": verdict_v1.sha(f"{app_seed}:{artifact_id}"),
        "test_sha256": verdict_v1.sha(f"{test_seed}:{artifact_id}"),
    }


def _guest_out(value: str) -> str:
    return f"{value}\n{GUEST_EXIT_MARK}0\n"


class PlannerSourceBindingTests(unittest.TestCase):
    def test_real_source_inventory_matches_21_classes_99_methods_42_required_1_skip(self):
        mono = discover_monolithic_inventory(ROOT)
        self.assertEqual(len(mono["classes"]), 21)
        self.assertEqual(len(mono["expected_methods"]), 99)
        self.assertEqual(len(mono["required_methods"]), 42)
        self.assertEqual(len(mono["allowed_skips"]), 1)
        self.assertIn("com.RobinNotBad.BiliClient.ui.UiSmokeTest#settingsHomeLayoutUsesActualSearchAndTouch", mono["required_methods"])
        self.assertIn("com.RobinNotBad.BiliClient.ui.UiSmokeTest#rotationSmoke", mono["allowed_skips"])

    def test_both_topologies_preserve_exact_100_percent_methods_gates_and_evidence(self):
        cand = make_candidate()
        recipe = "f" * 64
        expected_counts = {
            "3shard": {"round-core": 65, "round-hiwear": 6, "round-media": 28},
            "4shard": {"round-smoke": 35, "round-ui": 30, "round-hiwear": 6, "round-media": 28},
        }
        for topo, counts in expected_counts.items():
            with self.subTest(topology=topo):
                plan, policy, pin = build_shard_plan(cand, recipe, topology=topo, include_monolithic=True)
                self.assertEqual(pin, verdict_v1.sha(policy))
                self.assertTrue(plan["shadow_only"])
                self.assertFalse(plan["merge_authorized"])
                self.assertFalse(plan["replace_existing_gate"])
                self.assertEqual(
                    {lid: len(s["expected_methods"]) for lid, s in plan["shards"].items()},
                    counts,
                )
                self.assertEqual(sum(counts.values()), 99)
                for s in plan["shards"].values():
                    self.assertLess(s["timeout_seconds"], 1650)
                grp = policy["shard_groups"][SHARD_GROUP_ID]
                self.assertTrue(grp["require_same_pair"])
                self.assertTrue(grp["require_distinct_guests"])
                self.assertEqual(set(grp["expected_gates"]), set(MONOLITHIC_GATES))
                self.assertEqual(set(grp["expected_required_evidence"]), set(MONOLITHIC_REQUIRED_EVIDENCE))

    def test_planner_rejects_dropped_class_split_class_dropped_gate_or_extra_monolithic_evidence(self):
        cand = make_candidate()
        recipe = "f" * 64

        bad_drop = copy.deepcopy(TOPOLOGIES["3shard"])
        bad_drop["round-media"]["classes"] = bad_drop["round-media"]["classes"][:-1]
        with self.assertRaisesRegex(PlanError, "missing classes"):
            build_shard_plan(cand, recipe, custom_shards=bad_drop)

        bad_dup = copy.deepcopy(TOPOLOGIES["3shard"])
        bad_dup["round-hiwear"]["classes"] = bad_dup["round-hiwear"]["classes"] + (MONOLITHIC_CLASSES[0],)
        with self.assertRaisesRegex(PlanError, "split/duplicated class"):
            build_shard_plan(cand, recipe, custom_shards=bad_dup)

        bad_gate = copy.deepcopy(TOPOLOGIES["3shard"])
        bad_gate["round-media"]["gates"] = tuple(g for g in bad_gate["round-media"]["gates"] if g != "external-mp4")
        with self.assertRaisesRegex(PlanError, "sharded gates union mismatch"):
            build_shard_plan(cand, recipe, custom_shards=bad_gate)

        mono_extra = discover_monolithic_inventory(ROOT)
        mono_extra["required_evidence"].append("extra_monolithic_only_receipt")
        with self.assertRaisesRegex(PlanError, "sharded required_evidence union mismatch"):
            build_shard_plan(cand, recipe, topology="3shard", monolithic_override=mono_extra)

    def test_write_plan_bundle_emits_valid_contracts_and_pinned_policy(self):
        cand = make_candidate()
        recipe = "f" * 64
        plan, policy, pin = build_shard_plan(cand, recipe, topology="3shard", include_monolithic=True)
        with tempfile.TemporaryDirectory() as tmp:
            out = write_plan_bundle(Path(tmp), plan, policy)
            self.assertEqual((out / "policy.sha256").read_text().strip(), pin)
            for lid in ("round-core", "round-hiwear", "round-media", MONOLITHIC_LANE_ID):
                self.assertTrue((out / "contracts" / f"{lid}-method-contract.json").is_file())


class SafeIOAndConfinementTests(unittest.TestCase):
    def test_rejects_parent_dir_symlink_leaf_symlink_path_traversal_and_hardlink(self):
        with tempfile.TemporaryDirectory() as outside_tmp, tempfile.TemporaryDirectory() as root_tmp:
            outside = Path(outside_tmp)
            root = Path(root_tmp)
            secret = outside / "outside.txt"
            secret.write_text("outside data", encoding="utf-8")

            # Real nested file works
            (root / "sub").mkdir()
            real_f = root / "sub" / "ok.txt"
            real_f.write_text("hello", encoding="utf-8")

            # Parent directory symlink pointing outside root
            (root / "linked_parent").symlink_to(outside)
            # Leaf symlink inside real parent
            (root / "sub" / "linked_leaf.txt").symlink_to(secret)
            # Hardlink (st_nlink == 2)
            hard = root / "sub" / "hard.txt"
            os.link(real_f, hard)

            with ConfinedRoot(root) as view:
                # 1. Parent directory symlink MUST be rejected (even though leaf is a regular file!)
                with self.assertRaises(SafeIOError):
                    view.read_bytes("linked_parent/outside.txt")
                with self.assertRaises(SafeIOError):
                    view.list_dir("linked_parent")
                with self.assertRaises(SafeIOError):
                    view.exists_or_link("linked_parent/outside.txt")
                with self.assertRaises(SafeIOError):
                    view.open_subroot("linked_parent")

                # 2. Leaf symlink MUST be rejected
                with self.assertRaises(SafeIOError):
                    view.read_bytes("sub/linked_leaf.txt")

                # 3. Path traversal & absolute paths MUST be rejected
                for bad_path in ("../outside.txt", "sub/../../outside.txt", "/etc/hosts", "sub//ok.txt", "sub/./ok.txt", "sub\\ok.txt"):
                    with self.subTest(bad_path=bad_path), self.assertRaises(SafeIOError):
                        view.read_bytes(bad_path)

                # 4. Hardlink (nlink == 2) MUST be rejected on both links
                with self.assertRaises(SafeIOError):
                    view.read_bytes("sub/hard.txt")
                with self.assertRaises(SafeIOError):
                    view.read_bytes("sub/ok.txt")

                # Unlinking hardlink restores nlink == 1 -> regular file readable again
                hard.unlink()
                data, _ = view.read_bytes("sub/ok.txt")
                self.assertEqual(data, b"hello")

    def test_mp4_container_inspector_accepts_valid_and_rejects_corrupt_truncated_or_hollow(self):
        import shutil
        import struct

        raw = build_valid_mp4_bytes(384, 384, 3.5)
        w, h, dur = inspect_mp4_container(raw)
        self.assertEqual((w, h), (384, 384))
        self.assertAlmostEqual(dur, 3.5, places=2)

        # When ffprobe is installed on the host (e.g. Linux CI), verify real ffprobe agrees!
        ffprobe_bin = shutil.which("ffprobe")
        if ffprobe_bin:
            with tempfile.TemporaryDirectory() as tmp:
                mp4_p = Path(tmp) / "real.mp4"
                mp4_p.write_bytes(raw)
                proc = subprocess.run(
                    [ffprobe_bin, "-v", "error", "-select_streams", "v:0",
                     "-show_entries", "stream=width,height:format=duration", "-of", "json", str(mp4_p)],
                    capture_output=True, text=True, timeout=20, check=False,
                )
                self.assertEqual(proc.returncode, 0, proc.stderr)
                parsed = json.loads(proc.stdout)
                self.assertEqual(len(parsed["streams"]), 1)
                self.assertEqual((parsed["streams"][0]["width"], parsed["streams"][0]["height"]), (384, 384))
                self.assertTrue(1.0 <= float(parsed["format"]["duration"]) <= 15.0)

        # Exact reproduction of R2 hollow tkhd-only MP4 (missing mdhd/minf/stbl/stsd) MUST be rejected!
        def _box(bt, pl):
            return struct.pack(">I4s", 8 + len(pl), bt) + pl
        hollow_moov = _box(
            b"moov",
            _box(b"mvhd", struct.pack(">IIIII", 0, 0, 0, 1000, 3500) + b"\x00" * 80)
            + _box(
                b"trak",
                _box(b"tkhd", struct.pack(">IIIIII", 3, 0, 0, 1, 0, 3500) + b"\x00" * 52 + struct.pack(">II", 384 << 16, 384 << 16))
                + _box(b"mdia", _box(b"hdlr", struct.pack(">II", 0, 0) + b"vide" + b"\x00" * 16)),
            ),
        )
        hollow_mp4 = _box(b"ftyp", b"isom\x00\x00\x02\x00isom") + hollow_moov + _box(b"mdat", b"\x00" * 2048)

        for bad in (b"not-an-mp4" * 200, raw[:500], raw[:-10], hollow_mp4):
            with self.assertRaises(SafeIOError):
                inspect_mp4_container(bad)


class GuestIdentityAndAdbBackendStrictnessTests(unittest.TestCase):
    def test_guest_identity_depends_only_on_real_boot_id_even_with_different_host_process_ids(self):
        boot_a = "11111111-2222-4333-8444-555555555555"
        boot_b = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"

        g1 = derive_guest_identity(boot_a)
        g2 = derive_guest_identity(boot_a.upper())
        self.assertIsNotNone(g1)
        self.assertEqual(g1, g2)
        self.assertNotEqual(g1, derive_guest_identity(boot_b))

        for bad in (None, "", "   ", "not-a-uuid", "00000000-0000-0000-0000-000000000000", "unobserved-1"):
            with self.subTest(bad=bad):
                self.assertIsNone(derive_guest_identity(bad))

        cand = make_candidate()
        recipe = "f" * 64
        plan, policy, pin = build_shard_plan(cand, recipe, topology="3shard")
        ctx = RunContext(
            candidate=cand, policy_sha256=pin, run=9001, run_attempt=1,
            runner="gh-ubuntu-24", observed_at=OBS, expires_at=EXP, pair=make_pair(cand, recipe),
        )

        # 1. Same boot_id with DIFFERENT optional host_process_id values MUST yield identical guest & fail closed!
        with tempfile.TemporaryDirectory() as tmp:
            backend = SimulatedShardBackend(faults={
                "round-core": FaultSpec(kind="pass", override_boot_id=boot_a, override_host_process_id="qemu-pid:1001:start:100"),
                "round-hiwear": FaultSpec(kind="pass", override_boot_id=boot_a, override_host_process_id="qemu-pid:2002:start:200"),
            })
            ShardExecutor(backend).execute_plan(plan, ctx, Path(tmp))
            res = collect_and_evaluate(policy, pin, Path(tmp), NOW, allow_simulated=True)
            self.assertFalse(res["verdict"]["evidence_complete_and_green"])
            self.assertEqual(res["verdict"]["shard_groups"][SHARD_GROUP_ID]["status"], "UNKNOWN")
            self.assertIn("cross-shard-shared-guest", res["verdict"]["shard_groups"][SHARD_GROUP_ID]["reasons"])
            self.assertIn("shared-raw-boot-id", res["diagnostics"]["round-core"])

        # 2. Different boot_ids sharing the SAME host_process_id MUST ALSO fail closed!
        with tempfile.TemporaryDirectory() as tmp:
            backend = SimulatedShardBackend(faults={
                "round-core": FaultSpec(kind="pass", override_boot_id=boot_a, override_host_process_id="qemu-pid:7777:start:777"),
                "round-hiwear": FaultSpec(kind="pass", override_boot_id=boot_b, override_host_process_id="qemu-pid:7777:start:777"),
            })
            ShardExecutor(backend).execute_plan(plan, ctx, Path(tmp))
            res = collect_and_evaluate(policy, pin, Path(tmp), NOW, allow_simulated=True)
            self.assertFalse(res["verdict"]["evidence_complete_and_green"])
            self.assertEqual(res["verdict"]["shard_groups"][SHARD_GROUP_ID]["status"], "UNKNOWN")
            self.assertIn("shared-host-process-identity", res["diagnostics"]["round-core"])

        # 3. Pre-APK offline attempt-1 (host_process_id=procX) retrying on attempt-2 with SAME host_process_id=procX MUST fail closed!
        with tempfile.TemporaryDirectory() as tmp:
            backend = SimulatedShardBackend(faults={
                ("round-hiwear", 1): FaultSpec(
                    kind="pre-apk-infra",
                    preboot_offline_host_process_only=True,
                    override_host_process_id="qemu-pid:5555:start:555",
                ),
                ("round-hiwear", 2): FaultSpec(
                    kind="pass",
                    override_boot_id=boot_b,
                    override_host_process_id="qemu-pid:5555:start:555",
                ),
            })
            ShardExecutor(backend).execute_plan(plan, ctx, Path(tmp))
            res = collect_and_evaluate(policy, pin, Path(tmp), NOW, allow_simulated=True)
            self.assertFalse(res["verdict"]["evidence_complete_and_green"])
            self.assertEqual(res["verdict"]["lanes"]["round-hiwear"]["status"], "UNKNOWN")
            self.assertIn("shared-host-process-identity", res["diagnostics"]["round-hiwear"])

        # 4. Self-reported meta['guest'] WITHOUT raw guest-identity.json, or tampered digest/witness -> MUST fail closed!
        with tempfile.TemporaryDirectory() as tmp:
            backend = SimulatedShardBackend(faults={"round-media": FaultSpec(kind="pass", omit_guest_identity_file=True)})
            ShardExecutor(backend).execute_plan(plan, ctx, Path(tmp))
            res_missing = collect_and_evaluate(policy, pin, Path(tmp), NOW, allow_simulated=True)
            self.assertFalse(res_missing["verdict"]["evidence_complete_and_green"])
            self.assertEqual(res_missing["verdict"]["lanes"]["round-media"]["status"], "UNKNOWN")
            self.assertTrue(any("missing-guest-identity-evidence" in d for d in res_missing["diagnostics"]["round-media"]))

        with tempfile.TemporaryDirectory() as tmp:
            ShardExecutor(SimulatedShardBackend()).execute_plan(plan, ctx, Path(tmp))
            meta_p = Path(tmp) / "round-media" / "attempt-1" / "shard-execution-meta.json"
            m = json.loads(meta_p.read_text(encoding="utf-8"))
            m["guest"] = "a" * 64
            meta_p.write_text(json.dumps(m), encoding="utf-8")
            res_tamper_digest = collect_and_evaluate(policy, pin, Path(tmp), NOW, allow_simulated=True)
            self.assertFalse(res_tamper_digest["verdict"]["evidence_complete_and_green"])
            self.assertTrue(any("guest-digest-mismatch" in d for d in res_tamper_digest["diagnostics"]["round-media"]))

        with tempfile.TemporaryDirectory() as tmp:
            ShardExecutor(SimulatedShardBackend()).execute_plan(plan, ctx, Path(tmp))
            gi_p = Path(tmp) / "round-media" / "attempt-1" / "guest-identity.json"
            gi = json.loads(gi_p.read_text(encoding="utf-8"))
            gi["boot_id_witness"] = gi["boot_id"] + "\n"  # missing REBILI_GUEST_EXIT=0 witness!
            gi_p.write_text(json.dumps(gi), encoding="utf-8")
            res_tamper_wit = collect_and_evaluate(policy, pin, Path(tmp), NOW, allow_simulated=True)
            self.assertFalse(res_tamper_wit["verdict"]["evidence_complete_and_green"])
            self.assertTrue(any("invalid-boot-id-witness" in d for d in res_tamper_wit["diagnostics"]["round-media"]))

    def _make_full_adb_mock(
        self,
        *,
        boot_id="11111111-2222-4333-8444-555555555555",
        boot_id_seq=None,
        avd_name="wearos_small_round",
        avd_name_seq=None,
        fail_on=None,
        bad_prop=None,
        bad_device_info_sdk=None,
    ):
        calls = []
        boot_counter = [0]
        avd_counter = [0]
        sdk_counter = [0]

        def fake_run(cmd, **kwargs):
            calls.append(cmd)
            joined = " ".join(cmd)
            if fail_on and fail_on in joined:
                return subprocess.CompletedProcess(cmd, 1, stdout="", stderr=f"injected fail: {fail_on}")
            if "ci-isolate-emulator.sh" in joined or "preflight.py" in joined:
                pf_dir = Path(kwargs["env"]["CI_PREFLIGHT_DIR"])
                serial = kwargs["env"]["ANDROID_SERIAL"]
                att = kwargs["env"]["CI_PREFLIGHT_ATTEMPT"]
                pf = {
                    "schema": 1, "preflight_only": True, "device_checks": "NOT_RUN", "merge_authorized": False,
                    "retries": [], "serial": serial, "expected_api": "30", "observed_api": "30",
                    "expected_abi": "x86", "observed_abi": "x86", "preflight_attempt": att,
                    "sha": kwargs["env"]["GITHUB_SHA"], "run": kwargs["env"]["GITHUB_RUN_ID"],
                    "run_attempt": kwargs["env"]["GITHUB_RUN_ATTEMPT"], "preflight": "READY_FOR_FENCE",
                    "category": "NONE", "phase": "complete", "rc": 0,
                }
                (pf_dir / f"emulator-preflight-{serial}-attempt{att}.json").write_text(json.dumps(pf), encoding="utf-8")
                return subprocess.CompletedProcess(cmd, 0, stdout=f"{serial}\n", stderr="")
            if "get-serialno" in joined:
                return subprocess.CompletedProcess(cmd, 0, stdout=f"{kwargs['env']['ANDROID_SERIAL']}\n", stderr="")
            if "emu avd name" in joined:
                idx = avd_counter[0]
                avd_counter[0] += 1
                cur_avd = avd_name_seq[min(idx, len(avd_name_seq) - 1)] if avd_name_seq else avd_name
                if cur_avd is None:
                    return subprocess.CompletedProcess(cmd, 1, stdout="", stderr="no avd")
                return subprocess.CompletedProcess(cmd, 0, stdout=f"{cur_avd}\nOK\n", stderr="")
            if "getprop ro.kernel.qemu" in joined:
                return subprocess.CompletedProcess(cmd, 0, stdout=_guest_out("1"), stderr="")
            if "boot_id" in joined:
                idx = boot_counter[0]
                boot_counter[0] += 1
                cur_boot = boot_id_seq[min(idx, len(boot_id_seq) - 1)] if boot_id_seq else boot_id
                if cur_boot is None:
                    return subprocess.CompletedProcess(cmd, 1, stdout="", stderr="no boot_id")
                return subprocess.CompletedProcess(cmd, 0, stdout=_guest_out(cur_boot), stderr="")
            if "getprop ro.build.version.sdk" in joined:
                sdk_counter[0] += 1
                if bad_device_info_sdk is not None and sdk_counter[0] == 2:
                    return subprocess.CompletedProcess(cmd, 0, stdout=_guest_out(bad_device_info_sdk), stderr="")
                return subprocess.CompletedProcess(cmd, 0, stdout=_guest_out(bad_prop or "30"), stderr="")
            if "getprop ro.product.cpu.abi" in joined:
                return subprocess.CompletedProcess(cmd, 0, stdout=_guest_out("x86"), stderr="")
            if "getprop ro.product.model" in joined:
                return subprocess.CompletedProcess(cmd, 0, stdout=_guest_out("Wear OS Emulator"), stderr="")
            if "getprop ro.product.device" in joined:
                return subprocess.CompletedProcess(cmd, 0, stdout=_guest_out("generic_x86"), stderr="")
            if "getprop ro.build.version.release" in joined:
                return subprocess.CompletedProcess(cmd, 0, stdout=_guest_out("11"), stderr="")
            if "getprop ro.build.characteristics" in joined:
                return subprocess.CompletedProcess(cmd, 0, stdout=_guest_out("emulator,nosdcard,watch"), stderr="")
            if "wm size" in joined:
                return subprocess.CompletedProcess(cmd, 0, stdout=_guest_out("Physical size: 384x384"), stderr="")
            if "wm density" in joined:
                return subprocess.CompletedProcess(cmd, 0, stdout=_guest_out("Physical density: 320"), stderr="")
            if "aapt2 dump badging" in joined:
                if "androidTest" in joined:
                    return subprocess.CompletedProcess(cmd, 0, stdout="package: name='com.RobinNotBad.BiliClient.re.test.test'\n", stderr="")
                return subprocess.CompletedProcess(cmd, 0, stdout="package: name='com.RobinNotBad.BiliClient.re.test' versionName='1.6.1'\n", stderr="")
            if "am start" in joined:
                return subprocess.CompletedProcess(cmd, 0, stdout="Status: ok\n", stderr="")
            if "CLANNAD_FRESH" in joined:
                return subprocess.CompletedProcess(cmd, 0, stdout="CLANNAD_FRESH\n", stderr="")
            if "am instrument" in joined:
                return subprocess.CompletedProcess(cmd, 0, stdout="OK (6 tests)\nINSTRUMENTATION_CODE: -1\n", stderr="")
            if "TEST-ui-smoke.xml" in joined:
                return subprocess.CompletedProcess(cmd, 0, stdout="<testsuites/>", stderr="")
            return subprocess.CompletedProcess(cmd, 0, stdout="ok\n", stderr="")

        return fake_run, calls

    def test_adb_backend_fails_closed_on_missing_boot_id_missing_device_prop_or_failed_setup(self):
        cand = make_candidate()
        recipe = "f" * 64
        plan, _, pin = build_shard_plan(cand, recipe, topology="3shard")
        shard = plan["shards"]["round-hiwear"]
        ctx = RunContext(
            candidate=cand, policy_sha256=pin, run=9001, run_attempt=1,
            runner="gh-ubuntu-24", observed_at=OBS, expires_at=EXP, pair=make_pair(cand, recipe),
        )

        # 0. Missing or simulated host_process_id on AdbShardBackend -> fail-closed BEFORE install!
        for bad_hp in (None, "sim-qemu-pid:1001:start:100", "fake-proc:123"):
            with self.subTest(bad_hp=bad_hp), tempfile.TemporaryDirectory() as tmp:
                runner, calls = self._make_full_adb_mock()
                out = AdbShardBackend(
                    serial="emulator-5554",
                    host_process_id=bad_hp,
                    runner=runner,
                ).run_attempt(shard, ctx, Path(tmp) / "a1", 1)
                self.assertEqual(out.conclusion, "failure")
                self.assertEqual(out.failure_hint, "missing-real-host-process-id")
                self.assertFalse(out.apk_installed)
                self.assertFalse(any("install" in c for c in calls))

        # 1. Missing boot_id after preflight -> fail-closed with guest=None, no install!
        with tempfile.TemporaryDirectory() as tmp:
            runner, calls = self._make_full_adb_mock(boot_id=None)
            out = AdbShardBackend(
                serial="emulator-5554",
                host_process_id="qemu-pid:1001:start:100",
                runner=runner,
            ).run_attempt(shard, ctx, Path(tmp) / "a1", 1)
            self.assertEqual(out.conclusion, "failure")
            self.assertIsNone(out.guest)
            self.assertEqual(out.failure_hint, "missing-real-guest-boot-id")
            self.assertFalse(out.apk_installed)
            self.assertFalse(any("install" in c for c in calls))

        # 2. Failed wm size read -> fail-closed WITHOUT backfilling 384x384!
        with tempfile.TemporaryDirectory() as tmp:
            runner, calls = self._make_full_adb_mock(fail_on="wm size")
            out = AdbShardBackend(
                serial="emulator-5554",
                host_process_id="qemu-pid:1002:start:100",
                runner=runner,
            ).run_attempt(shard, ctx, Path(tmp) / "a1", 1)
            self.assertEqual(out.conclusion, "failure")
            self.assertEqual(out.failure_hint, "missing-or-invalid-wm-size")
            self.assertFalse(out.apk_installed)
            self.assertFalse((Path(tmp) / "a1" / "device-info.json").exists())

        # 3. Wrong live SDK (29 != 30) -> fail-closed WITHOUT backfilling 30!
        with tempfile.TemporaryDirectory() as tmp:
            runner, _ = self._make_full_adb_mock(bad_device_info_sdk="29")
            out = AdbShardBackend(
                serial="emulator-5554",
                host_process_id="qemu-pid:1003:start:100",
                runner=runner,
            ).run_attempt(shard, ctx, Path(tmp) / "a1", 1)
            self.assertEqual(out.conclusion, "failure")
            self.assertEqual(out.failure_hint, "live-sdk-mismatch:29")
            self.assertFalse(out.apk_installed)

        # 4. Failed pm clear or svc wifi disable -> fail-closed!
        for step in ("pm clear", "svc wifi disable", "dumpsys battery unplug"):
            with self.subTest(step=step), tempfile.TemporaryDirectory() as tmp:
                runner, calls = self._make_full_adb_mock(fail_on=step)
                out = AdbShardBackend(
                    serial="emulator-5554",
                    host_process_id="qemu-pid:1004:start:100",
                    runner=runner,
                ).run_attempt(shard, ctx, Path(tmp) / "a1", 1)
                self.assertEqual(out.conclusion, "failure")
                self.assertFalse(out.instrumentation_started)
                self.assertFalse(any("instrument" in c for c in calls))

    def test_adb_backend_pre_apk_failure_leaves_clean_dir_and_retries_only_with_real_host_provisioner(self):
        cand = make_candidate()
        recipe = "f" * 64
        plan, _, pin = build_shard_plan(cand, recipe, topology="3shard")
        shard = plan["shards"]["round-hiwear"]
        ctx = RunContext(
            candidate=cand, policy_sha256=pin, run=9001, run_attempt=1,
            runner="gh-ubuntu-24", observed_at=OBS, expires_at=EXP, pair=make_pair(cand, recipe),
        )

        # Emit genuine preflight.py FAILURE receipt on attempt 1, then clean pass on attempt 2!
        def two_attempt_runner(cmd, **kwargs):
            joined = " ".join(cmd)
            att = kwargs["env"].get("CI_PREFLIGHT_ATTEMPT", "1")
            if ("ci-isolate-emulator.sh" in joined or "preflight.py" in joined) and att == "1":
                pf_dir = Path(kwargs["env"]["CI_PREFLIGHT_DIR"])
                serial = kwargs["env"]["ANDROID_SERIAL"]
                pf = {
                    "schema": 1, "preflight_only": True, "device_checks": "NOT_RUN", "merge_authorized": False,
                    "retries": [{"attempt": 1, "phase": "get-state", "first_rc": 1, "first_signal": "error: device offline",
                                 "reason": "ADB_OFFLINE", "second_rc": 1}],
                    "serial": serial, "expected_api": "30", "observed_api": None,
                    "expected_abi": "x86", "observed_abi": None, "preflight_attempt": "1",
                    "sha": kwargs["env"]["GITHUB_SHA"], "run": kwargs["env"]["GITHUB_RUN_ID"],
                    "run_attempt": kwargs["env"]["GITHUB_RUN_ATTEMPT"], "preflight": "FAILURE",
                    "category": "INFRASTRUCTURE_TRANSPORT_CONFIRMED", "phase": "get-state", "rc": 1,
                }
                (pf_dir / f"emulator-preflight-{serial}-attempt1.json").write_text(json.dumps(pf), encoding="utf-8")
                return subprocess.CompletedProcess(cmd, 1, stdout="", stderr="offline")
            if "boot_id" in joined and att == "1":
                return subprocess.CompletedProcess(cmd, 1, stdout="", stderr="offline")
            base_runner, _ = self._make_full_adb_mock(boot_id="22222222-3333-4444-8555-666666666666")
            return base_runner(cmd, **kwargs)

        # Case A: WITHOUT host guest_provisioner -> clean attempt-1 dir (NO screenshots/logcat!), NO attempt-2!
        with tempfile.TemporaryDirectory() as tmp:
            backend_no_prov = AdbShardBackend(
                serial="emulator-5554",
                host_process_id="qemu-pid:1001:start:100",
                guest_provisioner=None,
                runner=two_attempt_runner,
            )
            summary = ShardExecutor(backend_no_prov).execute_lane(shard, ctx, Path(tmp) / "round-hiwear", 5001)
            self.assertEqual(len(summary["attempts"]), 1)
            self.assertEqual(summary["job_conclusion"], "failure")
            a1_entries = {p.name for p in (Path(tmp) / "round-hiwear" / "attempt-1").iterdir()}
            self.assertEqual(
                a1_entries,
                {"emulator-preflight-emulator-5554-attempt1.json", "guest-identity.json", "shard-execution-meta.json"},
            )

        # Case B: WITH real host guest_provisioner returning distinct process & serial -> clean retry into attempt-2!
        provisioned_calls = []
        def real_provisioner(lp, c, prev_guest):
            provisioned_calls.append(prev_guest)
            return ProvisionedGuest(serial="emulator-5556", host_process_id="qemu-pid:2002:start:200")

        with tempfile.TemporaryDirectory() as tmp:
            backend_with_prov = AdbShardBackend(
                serial="emulator-5554",
                host_process_id="qemu-pid:1001:start:100",
                guest_provisioner=real_provisioner,
                runner=two_attempt_runner,
            )
            summary = ShardExecutor(backend_with_prov).execute_lane(shard, ctx, Path(tmp) / "round-hiwear", 5001)
            self.assertEqual(len(provisioned_calls), 1)
            self.assertEqual(len(summary["attempts"]), 2)
            self.assertEqual(summary["job_conclusion"], "success")
            self.assertNotEqual(summary["attempts"][0]["guest"], summary["attempts"][1]["guest"])


class DotCounterexamplesAndEndToEndTests(unittest.TestCase):
    def _run_scenario(self, topology="3shard", include_monolithic=False, faults=None, omit_lanes=(), now_utc=NOW):
        cand = make_candidate()
        recipe = "f" * 64
        plan, policy, pin = build_shard_plan(cand, recipe, topology=topology, include_monolithic=include_monolithic)
        pair = make_pair(cand, recipe)
        ctx = RunContext(
            candidate=cand, policy_sha256=pin, run=9001, run_attempt=1,
            runner="gh-ubuntu-24", observed_at=OBS, expires_at=EXP, pair=pair,
        )
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        art_root = Path(tmp.name) / "artifacts"
        out_root = Path(tmp.name) / "verdict_out"
        executor = ShardExecutor(SimulatedShardBackend(faults=faults or {}))
        executor.execute_plan(plan, ctx, art_root, omit_lanes=omit_lanes)
        res = collect_and_evaluate(
            policy, pin, art_root, now_utc,
            compare_monolithic=MONOLITHIC_LANE_ID if include_monolithic else None,
            compare_shard_group=SHARD_GROUP_ID if include_monolithic else None,
            allow_simulated=True,
        )
        self.assertTrue(res["simulated_evidence_only"])
        self.assertFalse(res["real_android_verified"])
        write_collection_outputs(out_root, policy, pin, res)
        return plan, policy, pin, res, art_root, out_root

    def _run_clean_then_mutate(self, mutate_fn, topology="3shard", allow_simulated=True):
        cand = make_candidate()
        recipe = "f" * 64
        plan, policy, pin = build_shard_plan(cand, recipe, topology=topology)
        ctx = RunContext(
            candidate=cand, policy_sha256=pin, run=9001, run_attempt=1,
            runner="gh-ubuntu-24", observed_at=OBS, expires_at=EXP, pair=make_pair(cand, recipe),
        )
        with tempfile.TemporaryDirectory() as tmp:
            art_root = Path(tmp) / "artifacts"
            ShardExecutor(SimulatedShardBackend()).execute_plan(plan, ctx, art_root)
            mutate_fn(art_root)
            return collect_and_evaluate(policy, pin, art_root, NOW, allow_simulated=allow_simulated)

    # ---- Dot's 3 Explicit False-Green Counterexamples (MUST ALL BE REJECTED!) ----

    def test_dot_counterexample_1_clannad_status_txt_with_zero_mp4s_rejected(self):
        def remove_mp4s(root: Path):
            rec_dir = root / "round-core" / "attempt-1" / "clannad-recordings"
            for mp4 in rec_dir.glob("*.mp4"):
                mp4.unlink()
        res = self._run_clean_then_mutate(remove_mp4s)
        self.assertFalse(res["verdict"]["evidence_complete_and_green"])
        self.assertEqual(res["verdict"]["lanes"]["round-core"]["status"], "UNKNOWN")
        self.assertTrue(any("clannad-missing-mp4" in d for d in res["diagnostics"]["round-core"]))

    def test_dot_counterexample_2_watch_later_json_with_zero_pngs_rejected(self):
        def remove_wl_pngs(root: Path):
            shots = root / "round-core" / "attempt-1" / "screenshots"
            for png in shots.glob("watch-later-*.png"):
                png.unlink()
        res = self._run_clean_then_mutate(remove_wl_pngs)
        self.assertFalse(res["verdict"]["evidence_complete_and_green"])
        self.assertEqual(res["verdict"]["lanes"]["round-core"]["status"], "UNKNOWN")
        self.assertTrue(any("watch-later-zero-pngs" in d for d in res["diagnostics"]["round-core"]))

    def test_dot_counterexample_3_hiwear_fake_status_pass_receipt_with_zero_pngs_rejected(self):
        def forge_fake_hiwear(root: Path):
            att = root / "round-hiwear" / "attempt-1"
            for png in (att / "screenshots").glob("hiwear-*.png"):
                png.unlink()
            for tag in ("square-100", "round-180"):
                (att / "hiwear-manual" / f"hiwear-{tag}.txt").write_text(
                    f"HIWEAR_MANUAL_RECEIPT tag={tag} status=PASS frames=8\n", encoding="utf-8"
                )
        res = self._run_clean_then_mutate(forge_fake_hiwear)
        self.assertFalse(res["verdict"]["evidence_complete_and_green"])
        self.assertEqual(res["verdict"]["lanes"]["round-hiwear"]["status"], "UNKNOWN")
        self.assertTrue(any("missing-hiwear-manual-png" in d for d in res["diagnostics"]["round-hiwear"]))

    def test_dot_counterexample_3b_hiwear_fake_text_even_with_unrelated_pngs_rejected(self):
        def forge_fake_hiwear_text_only(root: Path):
            att = root / "round-hiwear" / "attempt-1"
            for tag in ("square-100", "round-180"):
                (att / "hiwear-manual" / f"hiwear-{tag}.txt").write_text(
                    f"HIWEAR_MANUAL_RECEIPT tag={tag} status=PASS frames=8\n", encoding="utf-8"
                )
        res = self._run_clean_then_mutate(forge_fake_hiwear_text_only)
        self.assertFalse(res["verdict"]["evidence_complete_and_green"])
        self.assertEqual(res["verdict"]["lanes"]["round-hiwear"]["status"], "UNKNOWN")
        self.assertTrue(any("hiwear-manual-authoritative-fail" in d for d in res["diagnostics"]["round-hiwear"]))

    def test_tampering_parent_symlink_cross_attempt_and_forged_gate_receipts_all_rejected(self):
        # 1. Parent directory symlink (screenshots -> external dir with identical valid PNGs!) MUST fail closed
        with tempfile.TemporaryDirectory() as external_tmp:
            ext_shots = Path(external_tmp) / "ext-shots"
            def symlink_screenshots_parent(root: Path):
                shots = root / "round-core" / "attempt-1" / "screenshots"
                shots.rename(ext_shots)
                shots.symlink_to(ext_shots)
            res = self._run_clean_then_mutate(symlink_screenshots_parent)
            self.assertFalse(res["verdict"]["evidence_complete_and_green"])
            self.assertEqual(res["verdict"]["lanes"]["round-core"]["status"], "UNKNOWN")
            self.assertTrue(any("confined-dir-open-failed" in d for d in res["diagnostics"]["round-core"]))

        # 2. Tampered single Watch Later PNG byte MUST fail authoritative verify_standard()
        def tamper_one_wl_png(root: Path):
            shots = root / "round-core" / "attempt-1" / "screenshots"
            first_wl = sorted(shots.glob("watch-later-*.png"))[0]
            first_wl.write_bytes(make_blank_png(384, 384, tag_text="tampered"))
        res_wl = self._run_clean_then_mutate(tamper_one_wl_png)
        self.assertFalse(res_wl["verdict"]["evidence_complete_and_green"])
        self.assertTrue(any("watch-later-authoritative-fail" in d for d in res_wl["diagnostics"]["round-core"]))

        # 3. Tampered Clannad MP4 bytes (valid size, garbage non-MP4 body) MUST fail container inspection
        def corrupt_clannad_mp4(root: Path):
            mp4 = root / "round-core" / "attempt-1" / "clannad-recordings" / "rebili-clannad-day-180.mp4"
            mp4.write_bytes(b"NOT_AN_MP4_CONTAINER" * 200)
        res_cl = self._run_clean_then_mutate(corrupt_clannad_mp4)
        self.assertFalse(res_cl["verdict"]["evidence_complete_and_green"])
        self.assertTrue(any("clannad-invalid-mp4" in d for d in res_cl["diagnostics"]["round-core"]))

        # 4. Missing Menu Glyphs PNG while XML still says PASS MUST fail closed
        def delete_menu_glyph_png(root: Path):
            (root / "round-core" / "attempt-1" / "menu-glyphs" / "menu-media-round-180.png").unlink()
        res_mg = self._run_clean_then_mutate(delete_menu_glyph_png)
        self.assertFalse(res_mg["verdict"]["evidence_complete_and_green"])
        self.assertTrue(any("missing-menu-glyphs-png" in d for d in res_mg["diagnostics"]["round-core"]))

        # 5. Missing offline-cache-fixture.sha256 while audit JSON says PASS MUST fail closed
        def delete_offline_sha(root: Path):
            (root / "round-media" / "attempt-1" / "offline-cache-fixture.sha256").unlink()
        res_of = self._run_clean_then_mutate(delete_offline_sha)
        self.assertFalse(res_of["verdict"]["evidence_complete_and_green"])
        self.assertTrue(any("missing-offline-cache-fixture-sha256" in d for d in res_of["diagnostics"]["round-media"]))

        # 6. Missing external-mp4-api30.png while run.txt says rendered MUST fail closed
        def delete_ext_png(root: Path):
            (root / "round-media" / "attempt-1" / "external-mp4" / "external-mp4-api30.png").unlink()
        res_ext = self._run_clean_then_mutate(delete_ext_png)
        self.assertFalse(res_ext["verdict"]["evidence_complete_and_green"])
        self.assertTrue(any("missing-external-mp4-png" in d for d in res_ext["diagnostics"]["round-media"]))

        # 7. Cross-attempt / cross-run HiWear IME receipt (wrong run id inside binding) MUST fail closed
        def cross_run_ime(root: Path):
            p = root / "round-hiwear" / "attempt-1" / "hiwear-ime-host.json"
            obj = json.loads(p.read_text(encoding="utf-8"))
            obj["binding"]["run"] = "999999"
            p.write_text(json.dumps(obj), encoding="utf-8")
        res_ime = self._run_clean_then_mutate(cross_run_ime)
        self.assertFalse(res_ime["verdict"]["evidence_complete_and_green"])
        self.assertTrue(any("hiwear-ime-host-verification-failed" in d for d in res_ime["diagnostics"]["round-hiwear"]))

        # 8. Cross-attempt copied shard-execution-meta.json (execution=2 placed in attempt-1) MUST fail closed
        def cross_attempt_meta(root: Path):
            p = root / "round-media" / "attempt-1" / "shard-execution-meta.json"
            obj = json.loads(p.read_text(encoding="utf-8"))
            obj["execution"] = 2
            p.write_text(json.dumps(obj), encoding="utf-8")
        res_ca = self._run_clean_then_mutate(cross_attempt_meta)
        self.assertFalse(res_ca["verdict"]["evidence_complete_and_green"])
        self.assertTrue(any("cross-attempt-or-lane-meta-mismatch" in d for d in res_ca["diagnostics"]["round-media"]))

    def test_3shard_and_4shard_clean_runs_pass_pr371_cli_and_monolithic_equivalence(self):
        for topo, expected_shard_guests in (("3shard", 3), ("4shard", 4)):
            with self.subTest(topology=topo):
                _, _, pin, res, _, out_root = self._run_scenario(topology=topo, include_monolithic=True)
                verdict = res["verdict"]
                self.assertTrue(verdict["evidence_complete_and_green"], res["diagnostics"])
                self.assertTrue(verdict["shadow_only"])
                self.assertFalse(verdict["merge_authorized"])
                self.assertFalse(verdict["replace_existing_gate"])
                grp = verdict["shard_groups"][SHARD_GROUP_ID]
                self.assertEqual(grp["status"], "PASS")
                self.assertEqual(grp["expected_total_methods"], 99)
                self.assertEqual(grp["observed_total_methods"], 99)
                self.assertEqual(grp["distinct_guests"], expected_shard_guests)
                self.assertEqual(grp["distinct_apk_pairs"], 1)
                self.assertEqual(grp["observed_skips"], ["com.RobinNotBad.BiliClient.ui.UiSmokeTest#rotationSmoke"])
                cmp_out = verdict["monolithic_vs_sharded"]
                self.assertEqual(cmp_out["comparison"], "EQUIVALENT_PASS")
                self.assertEqual(cmp_out["monolithic_guests"], 1)
                self.assertEqual(cmp_out["sharded_guests"], expected_shard_guests)

                proc = subprocess.run(
                    [
                        sys.executable, "-B", str(Path(verdict_v2.__file__).resolve()),
                        "--policy", str(out_root / "policy.json"),
                        "--inventory", str(out_root / "inventory.json"),
                        "--receipts", str(out_root / "receipts.json"),
                        "--policy-sha256", pin,
                        "--inventory-sha256", res["inventory_sha256"],
                        "--now-utc", NOW,
                        "--compare-monolithic", MONOLITHIC_LANE_ID,
                        "--compare-shard-group", SHARD_GROUP_ID,
                    ],
                    text=True, capture_output=True, timeout=10,
                )
                self.assertEqual(proc.returncode, 0, proc.stderr + proc.stdout)
                cli_out = json.loads(proc.stdout)
                self.assertTrue(cli_out["evidence_complete_and_green"])
                self.assertEqual(cli_out["monolithic_vs_sharded"]["comparison"], "EQUIVALENT_PASS")
                md = render_markdown_summary(res)
                self.assertIn("EQUIVALENT_PASS", md)
                self.assertIn("99/99", md)

    def test_pre_apk_infra_retry_pass_exhausted_and_same_guest_blocked(self):
        _, _, _, res_ok, art_ok, _ = self._run_scenario(
            faults={
                ("round-hiwear", 1): FaultSpec(kind="pre-apk-infra"),
                ("round-hiwear", 2): FaultSpec(kind="pass"),
            }
        )
        self.assertTrue(res_ok["verdict"]["evidence_complete_and_green"])
        self.assertEqual([a["status"] for a in res_ok["verdict"]["lanes"]["round-hiwear"]["attempts"]], ["INFRA_FAIL", "PASS"])
        self.assertEqual(res_ok["verdict"]["shard_groups"][SHARD_GROUP_ID]["distinct_guests"], 4)
        self.assertTrue((art_ok / "round-hiwear" / "attempt-1" / "emulator-preflight-emulator-5554-attempt1.json").is_file())

        _, _, _, res_ex, art_ex, _ = self._run_scenario(
            faults={
                ("round-hiwear", 1): FaultSpec(kind="pre-apk-infra"),
                ("round-hiwear", 2): FaultSpec(kind="pre-apk-infra"),
            }
        )
        self.assertFalse(res_ex["verdict"]["evidence_complete_and_green"])
        self.assertEqual(res_ex["verdict"]["lanes"]["round-hiwear"]["status"], "INFRA_FAIL")
        self.assertFalse((art_ex / "round-hiwear" / "attempt-3").exists())

        _, _, _, res_same, _, _ = self._run_scenario(
            faults={
                ("round-hiwear", 1): FaultSpec(kind="pre-apk-infra"),
                ("round-hiwear", 2): FaultSpec(kind="pass", force_retry_on_same_guest=True),
            }
        )
        self.assertFalse(res_same["verdict"]["evidence_complete_and_green"])
        self.assertEqual(res_same["verdict"]["lanes"]["round-hiwear"]["status"], "UNKNOWN")
        self.assertIn("cross-shard-shared-guest", res_same["verdict"]["shard_groups"][SHARD_GROUP_ID]["reasons"])

    def test_all_post_gates_failing_individually_yield_fixture_fail_not_pass_or_infra(self):
        gate_to_lane = [
            ("round-core", "watch-later-evidence"),
            ("round-core", "clannad-recordings"),
            ("round-core", "menu-glyphs"),
            ("round-hiwear", "hiwear-ime-host"),
            ("round-hiwear", "hiwear-manual-frames"),
            ("round-hiwear", "hiwear-account-frames"),
            ("round-media", "offline-feed-path-audit"),
            ("round-media", "external-mp4"),
        ]
        for lane_id, gate in gate_to_lane:
            with self.subTest(lane=lane_id, gate=gate):
                _, _, _, res, _, _ = self._run_scenario(
                    faults={lane_id: FaultSpec(kind="fixture-fail", target_gate=gate)}
                )
                verdict = res["verdict"]
                self.assertFalse(verdict["evidence_complete_and_green"])
                self.assertEqual(verdict["lanes"][lane_id]["status"], "FIXTURE_FAIL", res["diagnostics"][lane_id])
                self.assertEqual(verdict["shard_groups"][SHARD_GROUP_ID]["status"], "FIXTURE_FAIL")
                self.assertEqual(len(verdict["lanes"][lane_id]["attempts"]), 1)

    def test_forged_status_json_and_illegal_product_replay_become_blocking(self):
        _, _, _, res_a, _, _ = self._run_scenario(faults={"round-hiwear": FaultSpec(kind="forged-status-pass")})
        self.assertFalse(res_a["verdict"]["evidence_complete_and_green"])
        self.assertEqual(res_a["verdict"]["lanes"]["round-hiwear"]["status"], "UNKNOWN")

        # Illegal simulated product-fail replay -> FLAKY (blocking)
        cand = make_candidate()
        recipe = "f" * 64
        plan, policy, pin = build_shard_plan(cand, recipe, topology="3shard")
        ctx = RunContext(
            candidate=cand, policy_sha256=pin, run=9001, run_attempt=1,
            runner="gh-ubuntu-24", observed_at=OBS, expires_at=EXP, pair=make_pair(cand, recipe),
        )
        with tempfile.TemporaryDirectory() as tmp:
            backend = SimulatedShardBackend(faults={
                ("round-hiwear", 1): FaultSpec(kind="product-fail"),
                ("round-hiwear", 2): FaultSpec(kind="pass"),
            })
            ShardExecutor(backend).execute_plan(plan, ctx, Path(tmp), omit_lanes=("round-hiwear",))
            inject_simulated_illegal_replay(backend, plan["shards"]["round-hiwear"], ctx, Path(tmp) / "round-hiwear", 5099)
            res_flaky = collect_and_evaluate(policy, pin, Path(tmp), NOW, allow_simulated=True)
            self.assertFalse(res_flaky["verdict"]["evidence_complete_and_green"])
            self.assertEqual(res_flaky["verdict"]["lanes"]["round-hiwear"]["status"], "FLAKY")

    def test_full_cli_fault_injection_matrix_passes_for_3shard_and_4shard(self):
        for topo in ("3shard", "4shard"):
            with self.subTest(topology=topo):
                ok, report = shards_cli.run_fault_injection_matrix(topology=topo, repo_root=ROOT)
                self.assertTrue(ok, json.dumps([r for r in report if not r["ok"]], indent=2))
                self.assertEqual(len(report), 24)
                for row in report:
                    self.assertTrue(row["simulated_evidence_only"])
                    self.assertFalse(row["real_android_verified"])

    def test_monolithic_classes_match_live_run_on_device_script_for_hosted_pr_round_watch(self):
        src = (ROOT / "scripts/ui/run-on-device.sh").read_text(encoding="utf-8")
        prefix = "com.RobinNotBad.BiliClient.ui."
        found = set()
        for match in re.finditer(r"TEST_CLASSES\+?\=\(([^)]+)\)", src):
            for tok in match.group(1).split():
                found.add(prefix + tok)
        for var in ("CACHE_TEST", "DM_TEST"):
            m = re.search(rf"{var}=([A-Za-z0-9_.]+)", src)
            self.assertIsNotNone(m)
            found.add(m.group(1))
        excluded = {
            prefix + "WatchVisualAuditDeviceTest",
            prefix + "PlayerLayoutEditorDeviceTest",
            prefix + "QookieControlsDeviceTest",
            prefix + "ToyCookieDeviceTest",
        }
        self.assertTrue(excluded <= found)
        self.assertEqual(found - excluded, set(MONOLITHIC_CLASSES))

    def test_verify_apk_pair_on_disk_checks_exact_sha256_and_rejects_mismatch(self):
        cand = make_candidate()
        recipe = "f" * 64
        with tempfile.TemporaryDirectory() as tmp:
            app_apk = Path(tmp) / "app-debug.apk"
            test_apk = Path(tmp) / "app-debug-androidTest.apk"
            app_apk.write_bytes(b"fake-app")
            test_apk.write_bytes(b"fake-test")
            pair = make_pair(cand, recipe)
            pair["app_sha256"] = sha256_bytes(b"fake-app")
            pair["test_sha256"] = sha256_bytes(b"fake-test")
            self.assertEqual(verify_apk_pair_on_disk(Path(tmp), pair, cand, recipe), (app_apk, test_apk))
            app_apk.write_bytes(b"tampered")
            with self.assertRaisesRegex(ExecutionError, "APK digest on disk disagrees"):
                verify_apk_pair_on_disk(Path(tmp), pair, cand, recipe)


def _promote_simulated_tree_to_real_avd_fixture(art_root: Path, *, keep_sim_host_proc: bool = False):
    """Test helper: rewrite simulated origin tags & host process IDs to real-avd structure (testing collector real-avd path ONLY)."""
    for meta_p in art_root.rglob("shard-execution-meta.json"):
        m = json.loads(meta_p.read_text(encoding="utf-8"))
        m["evidence_origin"] = ORIGIN_REAL_AVD
        meta_p.write_text(json.dumps(m, sort_keys=True, indent=2) + "\n", encoding="utf-8")
    for gi_p in art_root.rglob("guest-identity.json"):
        g = json.loads(gi_p.read_text(encoding="utf-8"))
        g["evidence_origin"] = ORIGIN_REAL_AVD
        if g.get("source") == "simulated-kernel-boot-id":
            g["source"] = "adb-kernel-boot-id"
        elif g.get("source") == "simulated-host-provisioner-process":
            g["source"] = "host-provisioner-process"
        if not keep_sim_host_proc and isinstance(g.get("host_process_id"), str) and g["host_process_id"].startswith("sim-"):
            real_hp = g["host_process_id"][4:]
            g["host_process_id"] = real_hp
            for cp in (g.get("checkpoints") or {}).values():
                if isinstance(cp, dict):
                    cp["host_process_id"] = real_hp
        gi_p.write_text(json.dumps(g, sort_keys=True, indent=2) + "\n", encoding="utf-8")


def _materialize_raw_round_clone(
    template_root: Path,
    dest_root: Path,
    round_idx: int,
    *,
    origin: str = ORIGIN_REAL_AVD,
    run_id: int = None,
    run_attempt: int = 1,
    share_boot: str = None,
    share_proc: str = None,
    override_pair: dict = None,
):
    """Clone a complete authoritative raw-artifact round tree with distinct per-round run/job/boot_id/host_process_id/timing."""
    import shutil
    from datetime import datetime, timedelta, timezone

    shutil.copytree(template_root, dest_root)
    eff_run = run_id if run_id is not None else (9100 + round_idx)
    lane_dirs = sorted(p for p in dest_root.iterdir() if p.is_dir())
    obs_dt = datetime(2027, 1, 1, 11, 30, 0, tzinfo=timezone.utc)

    for lane_idx, lane_dir in enumerate(lane_dirs, 1):
        att_dir = lane_dir / "attempt-1"
        job_id = 60000 + round_idx * 100 + lane_idx
        boot_id = (
            share_boot
            if (share_boot and lane_idx == 1)
            else f"{round_idx:08x}-2222-4333-8444-{lane_idx:012x}"
        )
        hp_prefix = "qemu-pid" if origin == ORIGIN_REAL_AVD else "sim-qemu-pid"
        host_proc = (
            share_proc
            if (share_proc and lane_idx == 1)
            else f"{hp_prefix}:{20000 + round_idx * 100 + lane_idx}:start:{1700000000 + round_idx}"
        )
        guest_sha = derive_guest_identity(boot_id)
        boot_wit = f"{boot_id}\n{GUEST_EXIT_MARK}0\n"

        # 1. Update preflight receipt binding (run / run_attempt)
        for pf_p in att_dir.glob("emulator-preflight-*.json"):
            pf = json.loads(pf_p.read_text(encoding="utf-8"))
            pf["run"] = str(eff_run)
            pf["run_attempt"] = str(run_attempt)
            pf_p.write_text(json.dumps(pf, indent=2) + "\n", encoding="utf-8")

        # 2. Update hiwear-ime-host.json binding if present
        ime_p = att_dir / "hiwear-ime-host.json"
        if ime_p.is_file():
            ime = json.loads(ime_p.read_text(encoding="utf-8"))
            if isinstance(ime.get("binding"), dict):
                ime["binding"]["run"] = str(eff_run)
                ime["binding"]["attempt"] = str(run_attempt)
            ime_p.write_text(json.dumps(ime, sort_keys=True, indent=2) + "\n", encoding="utf-8")

        # 3. Update guest-identity.json (schema v2, origin, source, boot_id, host_process_id, all 3 checkpoints)
        gi_p = att_dir / "guest-identity.json"
        gi = json.loads(gi_p.read_text(encoding="utf-8"))
        gi["evidence_origin"] = origin
        gi["source"] = "adb-kernel-boot-id" if origin == ORIGIN_REAL_AVD else "simulated-kernel-boot-id"
        gi["boot_id"] = boot_id
        gi["boot_id_witness"] = boot_wit
        gi["host_process_id"] = host_proc
        for cp in (gi.get("checkpoints") or {}).values():
            cp["boot_id"] = boot_id
            cp["boot_id_witness"] = boot_wit
            cp["host_process_id"] = host_proc
        gi_p.write_text(json.dumps(gi, sort_keys=True, indent=2) + "\n", encoding="utf-8")

        # 4. Update shard-execution-meta.json (run, run_attempt, job, guest, origin, pair, positive timing)
        meta_p = att_dir / "shard-execution-meta.json"
        meta = json.loads(meta_p.read_text(encoding="utf-8"))
        meta["evidence_origin"] = origin
        meta["run"] = eff_run
        meta["run_attempt"] = run_attempt
        meta["job"] = job_id
        meta["guest"] = guest_sha
        pair_obj = copy.deepcopy(override_pair) if override_pair is not None else copy.deepcopy(meta["pair"])
        pair_obj["producer_run"] = eff_run
        pair_obj["producer_attempt"] = 1
        pair_obj["producer_job"] = 40000 + round_idx
        pair_obj["artifact_id"] = 88000 + round_idx
        meta["pair"] = pair_obj
        base_dur = 1700.0 if lane_dir.name == MONOLITHIC_LANE_ID else (780.0 - lane_idx * 80.0)
        dur = round(base_dur + round_idx * 5.0, 1)
        meta["duration_seconds"] = dur
        meta["started_at"] = (obs_dt - timedelta(seconds=round(dur))).strftime("%Y-%m-%dT%H:%M:%SZ")
        meta["finished_at"] = obs_dt.strftime("%Y-%m-%dT%H:%M:%SZ")
        meta_p.write_text(json.dumps(meta, sort_keys=True, indent=2) + "\n", encoding="utf-8")

        # 5. Update lane-execution.json (job, guest)
        le_p = lane_dir / "lane-execution.json"
        le = json.loads(le_p.read_text(encoding="utf-8"))
        le["job"] = job_id
        for att in le.get("attempts", []):
            att["guest"] = guest_sha
        le_p.write_text(json.dumps(le, sort_keys=True, indent=2) + "\n", encoding="utf-8")

    return dest_root


class AvdIdentityConsistencyIsolationAndShadowCompareTests(unittest.TestCase):
    def _adb_helper(self, **kwargs):
        return GuestIdentityAndAdbBackendStrictnessTests()._make_full_adb_mock(**kwargs)

    def test_real_avd_pre_to_post_identity_checkpoints_pass_and_detect_mid_run_drift(self):
        cand = make_candidate()
        recipe = "f" * 64
        plan, policy, pin = build_shard_plan(cand, recipe, topology="3shard")
        shard = plan["shards"]["round-hiwear"]
        ctx = RunContext(
            candidate=cand, policy_sha256=pin, run=9001, run_attempt=1,
            runner="gh-ubuntu-24", observed_at=OBS, expires_at=EXP, pair=make_pair(cand, recipe),
        )
        boot_1 = "11111111-2222-4333-8444-555555555555"
        boot_2 = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"

        # 1. Clean AdbShardBackend run records all 3 matching real-avd checkpoints.
        with tempfile.TemporaryDirectory() as tmp:
            runner, _ = self._adb_helper(boot_id=boot_1)
            out = AdbShardBackend(
                serial="emulator-5554",
                host_process_id="qemu-pid:4100:start:100",
                runner=runner,
            ).run_attempt(shard, ctx, Path(tmp) / "a1", 1)
            self.assertEqual(out.conclusion, "success")
            self.assertEqual(out.evidence_origin, ORIGIN_REAL_AVD)
            gi = json.loads((Path(tmp) / "a1" / "guest-identity.json").read_text(encoding="utf-8"))
            self.assertEqual(gi["schema"], 2)
            self.assertEqual(gi["evidence_origin"], ORIGIN_REAL_AVD)
            self.assertEqual(gi["source"], "adb-kernel-boot-id")
            self.assertEqual(set(gi["checkpoints"]), {"pre_install", "post_instrument", "post_gates"})
            for cp in gi["checkpoints"].values():
                self.assertEqual(cp["boot_id"], boot_1)
                self.assertEqual(cp["avd_name"], "wearos_small_round")
                self.assertTrue(cp["qemu"])

        # 2. Boot ID changes at post_instrument (2nd checkpoint) -> fail closed BEFORE post-gates!
        with tempfile.TemporaryDirectory() as tmp:
            runner, calls = self._adb_helper(boot_id_seq=[boot_1, boot_2, boot_2])
            out = AdbShardBackend(
                serial="emulator-5554",
                host_process_id="qemu-pid:4101:start:101",
                runner=runner,
            ).run_attempt(shard, ctx, Path(tmp) / "a1", 1)
            self.assertEqual(out.conclusion, "failure")
            self.assertEqual(out.failure_hint, "avd-identity-drift:post-instrument")
            self.assertFalse(any("hiwear-frames" in " ".join(c) for c in calls))

        # 3. AVD name changes at post_instrument -> fail closed!
        with tempfile.TemporaryDirectory() as tmp:
            runner, _ = self._adb_helper(boot_id=boot_1, avd_name_seq=["wearos_small_round", "other_avd_profile"])
            out = AdbShardBackend(
                serial="emulator-5554",
                host_process_id="qemu-pid:4102:start:102",
                runner=runner,
            ).run_attempt(shard, ctx, Path(tmp) / "a1", 1)
            self.assertEqual(out.conclusion, "failure")
            self.assertEqual(out.failure_hint, "avd-identity-drift:post-instrument")

        # 4. Boot ID changes at post_gates (3rd checkpoint) -> fail closed!
        with tempfile.TemporaryDirectory() as tmp:
            runner, _ = self._adb_helper(boot_id_seq=[boot_1, boot_1, boot_2])
            out = AdbShardBackend(
                serial="emulator-5554",
                host_process_id="qemu-pid:4103:start:103",
                runner=runner,
            ).run_attempt(shard, ctx, Path(tmp) / "a1", 1)
            self.assertEqual(out.conclusion, "failure")
            self.assertEqual(out.failure_hint, "avd-identity-drift:post-gates")

        # 5. Collector rejects missing post_gates checkpoint OR pre/post drift on disk!
        with tempfile.TemporaryDirectory() as tmp:
            art = Path(tmp) / "artifacts"
            ShardExecutor(SimulatedShardBackend()).execute_plan(plan, ctx, art)
            gi_p = art / "round-hiwear" / "attempt-1" / "guest-identity.json"
            gi = json.loads(gi_p.read_text(encoding="utf-8"))
            del gi["checkpoints"]["post_gates"]
            gi_p.write_text(json.dumps(gi), encoding="utf-8")
            res_inc = collect_and_evaluate(policy, pin, art, NOW, allow_simulated=True)
            self.assertFalse(res_inc["verdict"]["evidence_complete_and_green"])
            self.assertTrue(any("incomplete-avd-identity-checkpoints" in d for d in res_inc["diagnostics"]["round-hiwear"]))

        with tempfile.TemporaryDirectory() as tmp:
            art = Path(tmp) / "artifacts"
            ShardExecutor(SimulatedShardBackend(faults={
                "round-media": FaultSpec(kind="pass", drift_checkpoint="post_gates"),
            })).execute_plan(plan, ctx, art)
            res_drift = collect_and_evaluate(policy, pin, art, NOW, allow_simulated=True)
            self.assertFalse(res_drift["verdict"]["evidence_complete_and_green"])
            self.assertTrue(any("avd-pre-post-identity-mismatch:post_gates" in d for d in res_drift["diagnostics"]["round-media"]))

    def test_simulated_evidence_is_strictly_isolated_from_real_avd_mode(self):
        cand = make_candidate()
        recipe = "f" * 64
        plan, policy, pin = build_shard_plan(cand, recipe, topology="3shard")
        ctx = RunContext(
            candidate=cand, policy_sha256=pin, run=9001, run_attempt=1,
            runner="gh-ubuntu-24", observed_at=OBS, expires_at=EXP, pair=make_pair(cand, recipe),
        )

        # 1. Default real mode (allow_simulated=False) MUST reject simulated evidence!
        with tempfile.TemporaryDirectory() as tmp:
            art = Path(tmp) / "artifacts"
            ShardExecutor(SimulatedShardBackend()).execute_plan(plan, ctx, art)
            res_real_mode = collect_and_evaluate(policy, pin, art, NOW)  # default allow_simulated=False!
            self.assertFalse(res_real_mode["verdict"]["evidence_complete_and_green"])
            self.assertFalse(res_real_mode["real_android_verified"])
            self.assertTrue(res_real_mode["simulated_evidence_only"])
            self.assertEqual(res_real_mode["verdict"]["shard_groups"][SHARD_GROUP_ID]["status"], "UNKNOWN")
            self.assertTrue(any("simulated-evidence-rejected-in-real-mode" in d for d in res_real_mode["diagnostics"]["round-core"]))

            # Even simulated cancelled attempts MUST fail closed as UNKNOWN in real mode.
            art_cancel = Path(tmp) / "artifacts_cancel"
            ShardExecutor(SimulatedShardBackend(faults={"round-media": FaultSpec(kind="cancelled")})).execute_plan(plan, ctx, art_cancel)
            res_cancel = collect_and_evaluate(policy, pin, art_cancel, NOW)
            self.assertEqual(res_cancel["verdict"]["lanes"]["round-media"]["status"], "UNKNOWN")

        # 2. Forging evidence_origin="real-avd" while leaving source="simulated-kernel-boot-id" MUST fail closed!
        with tempfile.TemporaryDirectory() as tmp:
            art = Path(tmp) / "artifacts"
            ShardExecutor(SimulatedShardBackend(faults={
                "round-hiwear": FaultSpec(
                    kind="pass",
                    override_evidence_origin=ORIGIN_REAL_AVD,
                    override_host_process_id="qemu-pid:4999:start:100",
                ),
            })).execute_plan(plan, ctx, art)
            res_contra = collect_and_evaluate(policy, pin, art, NOW, allow_simulated=True)
            self.assertFalse(res_contra["verdict"]["evidence_complete_and_green"])
            self.assertTrue(any("evidence-origin-contradiction" in d for d in res_contra["diagnostics"]["round-hiwear"]))

        # 3. Mixing 1 real-avd shard + 2 simulated shards MUST fail closed EVEN WITH allow_simulated=True!
        with tempfile.TemporaryDirectory() as tmp:
            art = Path(tmp) / "artifacts"
            ShardExecutor(SimulatedShardBackend()).execute_plan(plan, ctx, art)
            _promote_simulated_tree_to_real_avd_fixture(art / "round-hiwear")
            res_mixed = collect_and_evaluate(policy, pin, art, NOW, allow_simulated=True)
            self.assertFalse(res_mixed["verdict"]["evidence_complete_and_green"])
            self.assertFalse(res_mixed["real_android_verified"])
            self.assertEqual(res_mixed["evidence_origin"], "mixed-or-unknown")
            self.assertIn("mixed-real-and-simulated-evidence", res_mixed["diagnostics"]["_origin"])
            self.assertIn("mixed-real-and-simulated-evidence", res_mixed["verdict"]["shard_groups"][SHARD_GROUP_ID]["reasons"])

        # 4. Locally relabeled real-avd structure WITHOUT an independent trusted witness:
        #    passes structural protocol check ONLY, while real_android_verified MUST remain False!
        with tempfile.TemporaryDirectory() as tmp:
            art = Path(tmp) / "artifacts"
            ShardExecutor(SimulatedShardBackend()).execute_plan(plan, ctx, art)
            _promote_simulated_tree_to_real_avd_fixture(art)
            res_struct_only = collect_and_evaluate(policy, pin, art, NOW)  # allow_simulated=False, trusted_witness=None!
            self.assertTrue(res_struct_only["verdict"]["evidence_complete_and_green"], res_struct_only["diagnostics"])
            self.assertTrue(res_struct_only["structural_evidence_valid"])
            self.assertEqual(res_struct_only["evidence_origin"], ORIGIN_REAL_AVD)
            self.assertFalse(res_struct_only["simulated_evidence_only"])
            self.assertFalse(res_struct_only["trusted_witness_verified"])
            self.assertFalse(res_struct_only["real_android_verified"])
            self.assertIn("missing-independent-trusted-witness", res_struct_only["trusted_witness_issues"])
            md = render_markdown_summary(res_struct_only)
            self.assertIn("缺少独立可信见证，非真实设备验收", md)

        # 5. real-avd evidence carrying a simulated host_process_id (sim-qemu-pid:*) or missing host_process_id MUST fail closed!
        with tempfile.TemporaryDirectory() as tmp:
            art = Path(tmp) / "artifacts_sim_hp"
            ShardExecutor(SimulatedShardBackend()).execute_plan(plan, ctx, art)
            _promote_simulated_tree_to_real_avd_fixture(art, keep_sim_host_proc=True)
            res_sim_hp = collect_and_evaluate(policy, pin, art, NOW)
            self.assertFalse(res_sim_hp["verdict"]["evidence_complete_and_green"])
            self.assertFalse(res_sim_hp["real_android_verified"])
            self.assertTrue(any("simulated-host-process-in-real-mode" in d for d in res_sim_hp["diagnostics"]["round-core"]))

        with tempfile.TemporaryDirectory() as tmp:
            art = Path(tmp) / "artifacts_no_hp"
            ShardExecutor(SimulatedShardBackend(faults={
                "round-hiwear": FaultSpec(kind="pass", omit_host_process_id=True),
            })).execute_plan(plan, ctx, art)
            _promote_simulated_tree_to_real_avd_fixture(art)
            res_no_hp = collect_and_evaluate(policy, pin, art, NOW)
            self.assertFalse(res_no_hp["verdict"]["evidence_complete_and_green"])
            self.assertTrue(any("missing-real-host-process-id" in d for d in res_no_hp["diagnostics"]["round-hiwear"]))

    def test_shadow_compare_single_round_and_cli(self):
        cand = make_candidate()
        recipe = "f" * 64
        plan, policy, pin = build_shard_plan(cand, recipe, topology="3shard", include_monolithic=True)
        ctx = RunContext(
            candidate=cand, policy_sha256=pin, run=9001, run_attempt=1,
            runner="gh-ubuntu-24", observed_at=OBS, expires_at=EXP, pair=make_pair(cand, recipe),
        )

        # 1. Clean simulated round: rejected in real mode, EQUIVALENT_PASS in explicit simulated mode.
        with tempfile.TemporaryDirectory() as tmp:
            art = Path(tmp) / "round-01"
            ShardExecutor(SimulatedShardBackend(faults={
                MONOLITHIC_LANE_ID: FaultSpec(kind="pass", override_duration_seconds=1800.0),
                "round-core": FaultSpec(kind="pass", override_duration_seconds=840.0),
                "round-hiwear": FaultSpec(kind="pass", override_duration_seconds=420.0),
                "round-media": FaultSpec(kind="pass", override_duration_seconds=660.0),
            })).execute_plan(plan, ctx, art)

            rec_real = compare_shadow_round(policy, pin, art, NOW)  # default allow_simulated=False
            self.assertEqual(rec_real["comparison"], "INCOMPLETE_EVIDENCE")
            self.assertIn("simulated-evidence-rejected-in-real-mode", rec_real["reasons"])
            self.assertFalse(rec_real["real_android_verified"])

            rec_sim = compare_shadow_round(policy, pin, art, NOW, allow_simulated=True)
            self.assertEqual(rec_sim["comparison"], "EQUIVALENT_PASS")
            self.assertTrue(rec_sim["shadow_only"])
            self.assertFalse(rec_sim["merge_authorized"])
            self.assertFalse(rec_sim["replace_existing_gate"])
            self.assertTrue(rec_sim["simulated_evidence_only"])
            self.assertFalse(rec_sim["real_android_verified"])
            self.assertTrue(rec_sim["method_diff"]["exact_match"])
            self.assertTrue(rec_sim["gate_diff"]["exact_match"])
            self.assertEqual(rec_sim["timing"]["monolithic_wall_seconds"], 1800.0)
            self.assertEqual(rec_sim["timing"]["sharded_max_wall_seconds"], 840.0)
            self.assertEqual(rec_sim["timing"]["sharded_total_runner_seconds"], 1920.0)
            self.assertEqual(rec_sim["timing"]["wall_time_delta_seconds"], -960.0)

            # Verify CLI shadow-compare subcommand
            import contextlib
            import io
            policy_p = Path(tmp) / "policy.json"
            policy_p.write_text(json.dumps(policy, sort_keys=True), encoding="utf-8")
            out_dir = Path(tmp) / "cmp_out"
            buf = io.StringIO()
            with contextlib.redirect_stdout(buf):
                rc = shards_cli.main([
                    "shadow-compare",
                    "--policy", str(policy_p),
                    "--policy-sha256", pin,
                    "--round-dir", str(art),
                    "--now-utc", NOW,
                    "--allow-simulated",
                    "--out-dir", str(out_dir),
                ])
            self.assertEqual(rc, 0)
            cli_payload = json.loads(buf.getvalue())
            self.assertEqual(cli_payload["comparison"], "EQUIVALENT_PASS")
            self.assertTrue(cli_payload["simulated_evidence_only"])
            self.assertFalse(cli_payload["real_android_verified"])
            self.assertTrue((out_dir / "shadow-comparison.json").is_file())
            md = (out_dir / "shadow-comparison.md").read_text(encoding="utf-8")
            self.assertIn("非真实 Android 设备证据", md)
            self.assertIn("EQUIVALENT_PASS", md)

        # 2. Divergent round pinpoints exact method diff.
        with tempfile.TemporaryDirectory() as tmp:
            art = Path(tmp) / "round-div"
            ShardExecutor(SimulatedShardBackend(faults={
                "round-hiwear": FaultSpec(kind="product-fail"),
            })).execute_plan(plan, ctx, art)
            rec_div = compare_shadow_round(policy, pin, art, NOW, allow_simulated=True)
            self.assertEqual(rec_div["comparison"], "DIVERGENT_VERDICT")
            self.assertFalse(rec_div["method_diff"]["exact_match"])
            self.assertEqual(len(rec_div["method_diff"]["status_diffs"]), 1)

        # 3. Equivalent blocking round (same method fails in monolithic and in round-hiwear).
        target_method = plan["shards"]["round-hiwear"]["expected_methods"][0]
        with tempfile.TemporaryDirectory() as tmp:
            art = Path(tmp) / "round-eq-blk"
            ShardExecutor(SimulatedShardBackend(faults={
                MONOLITHIC_LANE_ID: FaultSpec(kind="product-fail", target_method=target_method),
                "round-hiwear": FaultSpec(kind="product-fail", target_method=target_method),
            })).execute_plan(plan, ctx, art)
            rec_blk = compare_shadow_round(policy, pin, art, NOW, allow_simulated=True)
            self.assertEqual(rec_blk["comparison"], "EQUIVALENT_BLOCKING")
            self.assertEqual(rec_blk["method_diff"]["status_diffs"], {})

    def test_dot_r4_counterexample_repeated_hollow_summary_dict_never_ready(self):
        """Dot's exact R4 counterexample: repeating a hollow forged summary dict 10x MUST fail closed."""
        cand = make_candidate()
        recipe = "f" * 64
        plan, policy, pin = build_shard_plan(cand, recipe, topology="3shard", include_monolithic=True)

        forged_hollow = {
            "schema": 1,
            "kind": "shadow-round-comparison",
            "round_id": "forged-round",
            "evidence_origin": ORIGIN_REAL_AVD,
            "comparison": "EQUIVALENT_PASS",
            "real_android_verified": True,
            "monolithic_status": "PASS",
            "sharded_status": "PASS",
            "candidate": {},  # missing candidate identity!
            "policy_sha256": pin,
            "observed_boot_ids": [],  # missing boot IDs!
            "observed_host_procs": [],  # missing host process IDs!
            "timing": {},  # missing timing evidence!
        }

        # Case A: Exact Dot repro without policy/now_utc
        res_no_ctx = aggregate_shadow_rounds([copy.deepcopy(forged_hollow) for _ in range(10)], required_rounds=10)
        self.assertFalse(res_no_ctx["ready_for_maintainer_review"])
        self.assertFalse(res_no_ctx["real_android_verified"])
        self.assertFalse(res_no_ctx["reverified_from_raw_artifacts"])
        self.assertEqual(res_no_ctx["counts"]["EQUIVALENT_PASS"], 0)
        self.assertEqual(res_no_ctx["counts"]["INCOMPLETE_EVIDENCE"], 10)
        for expected_reason in (
            "missing-pinned-policy-for-reverification",
            "unverified-summary-only-round",
            "duplicate-round-id",
            "missing-or-invalid-candidate",
            "missing-boot-id-evidence",
            "missing-host-process-identity",
            "missing-or-invalid-timing-evidence",
        ):
            self.assertIn(expected_reason, res_no_ctx["blocking_reasons"])

        # Case B: Even when pinned policy + now_utc ARE provided, summary-only dicts STILL fail closed!
        res_with_ctx = aggregate_shadow_rounds(
            [copy.deepcopy(forged_hollow) for _ in range(10)],
            policy=policy,
            policy_sha256=pin,
            now_utc=NOW,
            required_rounds=10,
        )
        self.assertFalse(res_with_ctx["ready_for_maintainer_review"])
        self.assertFalse(res_with_ctx["real_android_verified"])
        self.assertEqual(res_with_ctx["counts"]["EQUIVALENT_PASS"], 0)
        self.assertIn("unverified-summary-only-round", res_with_ctx["blocking_reasons"])

        # Case C: Forged dict claiming EQUIVALENT_PASS & real-avd while pointing to a simulated/failing disk dir -> recomputed from raw!
        ctx = RunContext(
            candidate=cand, policy_sha256=pin, run=9001, run_attempt=1,
            runner="gh-ubuntu-24", observed_at=OBS, expires_at=EXP, pair=make_pair(cand, recipe),
        )
        with tempfile.TemporaryDirectory() as tmp:
            sim_dir = Path(tmp) / "round-sim"
            ShardExecutor(SimulatedShardBackend(faults={"round-hiwear": FaultSpec(kind="product-fail")})).execute_plan(plan, ctx, sim_dir)
            forged_pointing_to_disk = dict(forged_hollow, round_id="round-sim", artifacts_root=str(sim_dir))
            res_recomp = aggregate_shadow_rounds(
                [forged_pointing_to_disk],
                policy=policy,
                policy_sha256=pin,
                now_utc=NOW,
                required_rounds=1,
                allow_simulated=False,
            )
            self.assertFalse(res_recomp["ready_for_maintainer_review"])
            self.assertFalse(res_recomp["real_android_verified"])
            self.assertEqual(res_recomp["counts"]["EQUIVALENT_PASS"], 0)
            self.assertEqual(res_recomp["counts"]["INCOMPLETE_EVIDENCE"], 1)

    def _build_external_witness_contract_fixture(self, round_dirs, policy, policy_sha):
        """Build an out-of-band server/host witness object strictly for witness-verifier contract tests (NOT real Android)."""
        rounds_map = {}
        art_seq = 500000
        cand = policy["candidate"]
        repo = cand["repository"]
        for rdir in round_dirs:
            rid = rdir.name
            lanes_map = {}
            run_id = None
            run_attempt = None
            apk_pair = None
            for lane_dir in sorted(p for p in rdir.iterdir() if p.is_dir()):
                lid = lane_dir.name
                att_dir = lane_dir / "attempt-1"
                meta = json.loads((att_dir / "shard-execution-meta.json").read_text(encoding="utf-8"))
                gi = json.loads((att_dir / "guest-identity.json").read_text(encoding="utf-8"))
                run_id = meta["run"]
                run_attempt = meta["run_attempt"]
                apk_pair = meta["pair"]
                art_seq += 1
                with ConfinedRoot(lane_dir) as lv:
                    tree_sha = compute_confined_tree_digest(lv)
                hp = gi["host_process_id"]
                m = re.fullmatch(r"qemu-pid:([0-9]+):start:([0-9]+)", hp)
                self.assertIsNotNone(m, f"unexpected host_process_id format in fixture: {hp}")
                lanes_map[lid] = {
                    "job": meta["job"],
                    "runner": meta["runner"],
                    "artifact_id": art_seq,
                    "artifact_sha256": tree_sha,
                    "avd_host_process": {
                        "attempt-1": {
                            "qemu_pid": int(m.group(1)),
                            "process_start_ticks": int(m.group(2)),
                            "host_process_id": hp,
                            "serial": gi["serial"],
                            "avd_name": policy["lanes"][lid]["profile"],
                            "boot_id": gi["boot_id"],
                        }
                    },
                }
            rounds_map[rid] = {
                "schema": 1,
                "kind": "ci-trusted-real-avd-round-witness",
                "producer": {
                    "platform": "github-actions",
                    "trust_source": "server-api",
                    "issuer": "github-actions-server-api",
                    "repository": repo,
                    "workflow": ".github/workflows/ci.yml",
                    "workflow_ref": f"{repo}/.github/workflows/ci.yml@refs/pull/{cand['pr']}/merge",
                },
                "candidate": copy.deepcopy(cand),
                "policy_sha256": policy_sha,
                "run": run_id,
                "run_attempt": run_attempt,
                "apk_pair_artifact": {
                    "artifact_id": apk_pair["artifact_id"],
                    "producer_run": apk_pair["producer_run"],
                    "producer_attempt": apk_pair["producer_attempt"],
                    "producer_job": apk_pair["producer_job"],
                    "archive_sha256": apk_pair["archive_sha256"],
                    "app_sha256": apk_pair["app_sha256"],
                    "test_sha256": apk_pair["test_sha256"],
                    "recipe_sha256": apk_pair["recipe_sha256"],
                },
                "lanes": lanes_map,
            }
        return {
            "schema": 1,
            "kind": "ci-trusted-real-avd-cohort-witness",
            "rounds": rounds_map,
        }

    def test_raw_disk_10_round_structural_positive_never_claims_real_device_and_rejects_mutations(self):
        """Simulated-clone 10-round raw-disk positive validates STRUCTURE ONLY (real_android_verified & ready ALWAYS False without witness)."""
        cand = make_candidate()
        recipe = "f" * 64
        plan, policy, pin = build_shard_plan(cand, recipe, topology="3shard", include_monolithic=True)
        base_pair = make_pair(cand, recipe, artifact_id=8801)
        other_pair = make_pair(cand, recipe, artifact_id=8802)
        ctx = RunContext(
            candidate=cand, policy_sha256=pin, run=9100, run_attempt=1,
            runner="gh-ubuntu-24", observed_at=OBS, expires_at=EXP, pair=base_pair,
        )

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            template_dir = root / "template-round"
            ShardExecutor(SimulatedShardBackend()).execute_plan(plan, ctx, template_dir)

            # Build 10 distinct cloned raw-disk rounds (locally labeled real-avd, NO independent witness!).
            cloned_dirs = [
                _materialize_raw_round_clone(template_dir, root / f"round-{i:02d}", i, origin=ORIGIN_REAL_AVD)
                for i in range(1, 11)
            ]

            # 1. STRUCTURAL POSITIVE ONLY: format & cross-round invariants pass,
            #    YET real_android_verified=False and ready_for_maintainer_review=False!
            cohort_struct = aggregate_shadow_rounds(
                cloned_dirs,
                policy=policy,
                policy_sha256=pin,
                now_utc=NOW,
                required_rounds=10,
                allow_simulated=False,
            )
            self.assertTrue(cohort_struct["reverified_from_raw_artifacts"])
            self.assertEqual(cohort_struct["reverified_rounds"], 10)
            self.assertEqual(cohort_struct["counts"]["EQUIVALENT_PASS"], 10)
            self.assertTrue(cohort_struct["structural_cohort_valid"], cohort_struct["structural_blocking_reasons"])
            self.assertEqual(cohort_struct["structural_blocking_reasons"], [])
            # Critical R6 invariant: cloned local files MUST NEVER self-certify as real Android or READY!
            self.assertFalse(cohort_struct["trusted_witness_verified"])
            self.assertFalse(cohort_struct["real_android_verified"])
            self.assertFalse(cohort_struct["ready_for_maintainer_review"])
            self.assertIn("missing-independent-trusted-witness", cohort_struct["blocking_reasons"])
            self.assertTrue(cohort_struct["shadow_only"])
            self.assertFalse(cohort_struct["merge_authorized"])
            self.assertFalse(cohort_struct["replace_existing_gate"])
            for k in (
                "monolithic_wall_p50_seconds", "monolithic_wall_p90_seconds",
                "sharded_max_wall_p50_seconds", "sharded_max_wall_p90_seconds",
                "sharded_total_runner_p50_seconds", "sharded_total_runner_p90_seconds",
                "wall_time_delta_p50_seconds", "wall_time_delta_p90_seconds",
            ):
                self.assertIsNotNone(cohort_struct["timing_summary"][k])

            # 2. Diagnostic 2-round baseline: structural_cohort_valid=True, diagnostic_only=True, NEVER ready!
            c_two_diag = aggregate_shadow_rounds(cloned_dirs[:2], policy=policy, policy_sha256=pin, now_utc=NOW, required_rounds=2)
            self.assertTrue(c_two_diag["structural_cohort_valid"], c_two_diag["structural_blocking_reasons"])
            self.assertTrue(c_two_diag["diagnostic_only"])
            self.assertFalse(c_two_diag["real_android_verified"])
            self.assertFalse(c_two_diag["ready_for_maintainer_review"])
            self.assertIn(f"below-minimum-real-acceptance-rounds:2<{MIN_REAL_ACCEPTANCE_ROUNDS}", c_two_diag["blocking_reasons"])

            # 3. NEGATIVE: 9/10 rounds -> insufficient-rounds:9/10 & diagnostic_only=True
            c_nine = aggregate_shadow_rounds(cloned_dirs[:9], policy=policy, policy_sha256=pin, now_utc=NOW, required_rounds=10)
            self.assertFalse(c_nine["structural_cohort_valid"])
            self.assertTrue(c_nine["diagnostic_only"])
            self.assertFalse(c_nine["ready_for_maintainer_review"])
            self.assertIn("insufficient-rounds:9/10", c_nine["blocking_reasons"])

            # 4. NEGATIVE: Duplicate round directory (round-01 passed twice)
            c_dup_dir = aggregate_shadow_rounds([cloned_dirs[0], cloned_dirs[0]], policy=policy, policy_sha256=pin, now_utc=NOW, required_rounds=2)
            self.assertFalse(c_dup_dir["structural_cohort_valid"])
            self.assertFalse(c_dup_dir["ready_for_maintainer_review"])
            for reason in (
                "duplicate-round-artifacts-root",
                "duplicate-round-id",
                "duplicate-round-inventory",
                "duplicate-run-attempt-across-rounds",
                "cross-round-shared-boot-id",
                "cross-round-shared-host-process",
            ):
                self.assertIn(reason, c_dup_dir["structural_blocking_reasons"])

            # 5. NEGATIVE: Symlinked round directory aliasing round-01 under new name
            sym_round = root / "round-symlink-10"
            sym_round.symlink_to(cloned_dirs[0])
            c_sym = aggregate_shadow_rounds([cloned_dirs[0], sym_round], policy=policy, policy_sha256=pin, now_utc=NOW, required_rounds=2)
            self.assertFalse(c_sym["structural_cohort_valid"])
            self.assertIn("symlink-round-artifacts-root", c_sym["structural_blocking_reasons"])

            # 6. NEGATIVE: Reused (run, run_attempt) across two distinct rounds
            same_run_r2 = _materialize_raw_round_clone(template_dir, root / "mut-same-run", 11, origin=ORIGIN_REAL_AVD, run_id=9101)
            c_same_run = aggregate_shadow_rounds([cloned_dirs[0], same_run_r2], policy=policy, policy_sha256=pin, now_utc=NOW, required_rounds=2)
            self.assertFalse(c_same_run["structural_cohort_valid"])
            self.assertIn("duplicate-run-attempt-across-rounds", c_same_run["structural_blocking_reasons"])

            # 7. NEGATIVE: Cross-round boot_id reuse
            dup_boot_r2 = _materialize_raw_round_clone(
                template_dir, root / "mut-dup-boot", 12, origin=ORIGIN_REAL_AVD,
                share_boot="00000001-2222-4333-8444-000000000001",
            )
            c_dup_boot = aggregate_shadow_rounds([cloned_dirs[0], dup_boot_r2], policy=policy, policy_sha256=pin, now_utc=NOW, required_rounds=2)
            self.assertFalse(c_dup_boot["structural_cohort_valid"])
            self.assertIn("cross-round-shared-boot-id", c_dup_boot["structural_blocking_reasons"])

            # 8. NEGATIVE: Cross-round host_process_id reuse
            dup_proc_r2 = _materialize_raw_round_clone(
                template_dir, root / "mut-dup-proc", 13, origin=ORIGIN_REAL_AVD,
                share_proc="qemu-pid:20101:start:1700000001",
            )
            c_dup_proc = aggregate_shadow_rounds([cloned_dirs[0], dup_proc_r2], policy=policy, policy_sha256=pin, now_utc=NOW, required_rounds=2)
            self.assertFalse(c_dup_proc["structural_cohort_valid"])
            self.assertIn("cross-round-shared-host-process", c_dup_proc["structural_blocking_reasons"])

            # 9. NEGATIVE: Different APK pair content -> cross-round-apk-pair-mismatch
            diff_pair_r2 = _materialize_raw_round_clone(
                template_dir, root / "mut-diff-pair", 14, origin=ORIGIN_REAL_AVD, override_pair=other_pair
            )
            c_diff_pair = aggregate_shadow_rounds([cloned_dirs[0], diff_pair_r2], policy=policy, policy_sha256=pin, now_utc=NOW, required_rounds=2)
            self.assertFalse(c_diff_pair["structural_cohort_valid"])
            self.assertIn("cross-round-apk-pair-mismatch", c_diff_pair["structural_blocking_reasons"])

            # 10. NEGATIVE: Zero/missing timing in 1 lane -> rejected!
            bad_time_r2 = _materialize_raw_round_clone(template_dir, root / "mut-bad-time", 15, origin=ORIGIN_REAL_AVD)
            mp = bad_time_r2 / "round-hiwear" / "attempt-1" / "shard-execution-meta.json"
            m = json.loads(mp.read_text(encoding="utf-8"))
            m["duration_seconds"] = 0.0
            mp.write_text(json.dumps(m), encoding="utf-8")
            c_bad_time = aggregate_shadow_rounds([cloned_dirs[0], bad_time_r2], policy=policy, policy_sha256=pin, now_utc=NOW, required_rounds=2)
            self.assertFalse(c_bad_time["structural_cohort_valid"])
            self.assertIn("missing-or-invalid-timing-evidence", c_bad_time["structural_blocking_reasons"])

            # 11. NEGATIVE: Missing post_gates checkpoint in 1 lane -> rejected!
            no_cp_r2 = _materialize_raw_round_clone(template_dir, root / "mut-no-cp", 16, origin=ORIGIN_REAL_AVD)
            gp = no_cp_r2 / "round-media" / "attempt-1" / "guest-identity.json"
            g = json.loads(gp.read_text(encoding="utf-8"))
            del g["checkpoints"]["post_gates"]
            gp.write_text(json.dumps(g), encoding="utf-8")
            c_no_cp = aggregate_shadow_rounds([cloned_dirs[0], no_cp_r2], policy=policy, policy_sha256=pin, now_utc=NOW, required_rounds=2)
            self.assertFalse(c_no_cp["structural_cohort_valid"])
            self.assertIn("incomplete-round-guest-checkpoints", c_no_cp["structural_blocking_reasons"])

            # 12. NEGATIVE: Missing host_process_id in 1 lane -> rejected!
            no_hp_r2 = _materialize_raw_round_clone(template_dir, root / "mut-no-hp", 17, origin=ORIGIN_REAL_AVD)
            gp2 = no_hp_r2 / "round-core" / "attempt-1" / "guest-identity.json"
            g2 = json.loads(gp2.read_text(encoding="utf-8"))
            g2["host_process_id"] = None
            for cp in g2["checkpoints"].values():
                cp["host_process_id"] = None
            gp2.write_text(json.dumps(g2), encoding="utf-8")
            c_no_hp = aggregate_shadow_rounds([cloned_dirs[0], no_hp_r2], policy=policy, policy_sha256=pin, now_utc=NOW, required_rounds=2)
            self.assertFalse(c_no_hp["structural_cohort_valid"])
            self.assertIn("missing-host-process-identity", c_no_hp["structural_blocking_reasons"])

            # 13. NEGATIVE: Mixing simulated-local into real-avd -> rejected even with allow_simulated=True!
            sim_r2 = _materialize_raw_round_clone(template_dir, root / "mut-sim-10", 18, origin=ORIGIN_SIMULATED)
            for allow_sim in (False, True):
                c_mixed = aggregate_shadow_rounds(
                    [cloned_dirs[0], sim_r2], policy=policy, policy_sha256=pin, now_utc=NOW,
                    required_rounds=2, allow_simulated=allow_sim,
                )
                self.assertFalse(c_mixed["structural_cohort_valid"])
                self.assertFalse(c_mixed["real_android_verified"])
                self.assertFalse(c_mixed["ready_for_maintainer_review"])
                self.assertIn("mixed-real-and-simulated-rounds", c_mixed["structural_blocking_reasons"])

            # 14. 10-round simulated-local cohort -> structural valid, NEVER real_android_verified, NEVER ready!
            sim_dirs = [
                _materialize_raw_round_clone(template_dir, root / f"sim-round-{i:02d}", 20 + i, origin=ORIGIN_SIMULATED)
                for i in range(1, 11)
            ]
            c_sim10 = aggregate_shadow_rounds(
                sim_dirs, policy=policy, policy_sha256=pin, now_utc=NOW,
                required_rounds=10, allow_simulated=True,
            )
            self.assertTrue(c_sim10["reverified_from_raw_artifacts"])
            self.assertTrue(c_sim10["structural_cohort_valid"], c_sim10["structural_blocking_reasons"])
            self.assertEqual(c_sim10["counts"]["EQUIVALENT_PASS"], 10)
            self.assertTrue(c_sim10["simulated_evidence_only"])
            self.assertFalse(c_sim10["trusted_witness_verified"])
            self.assertFalse(c_sim10["real_android_verified"])
            self.assertFalse(c_sim10["ready_for_maintainer_review"])
            self.assertIn("simulated-evidence-not-eligible-for-gate-review", c_sim10["blocking_reasons"])

    def test_independent_trusted_witness_and_10_round_hard_floor_contract(self):
        """Witness-verifier contract test (NOT real Android execution): verifies external witness enforcement & immutable 10-round floor."""
        import contextlib
        import io

        cand = make_candidate()
        recipe = "f" * 64
        plan, policy, pin = build_shard_plan(cand, recipe, topology="3shard", include_monolithic=True)
        base_pair = make_pair(cand, recipe, artifact_id=8801)
        ctx = RunContext(
            candidate=cand, policy_sha256=pin, run=9200, run_attempt=1,
            runner="gh-ubuntu-24", observed_at=OBS, expires_at=EXP, pair=base_pair,
        )

        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            template_dir = root / "template-round"
            ShardExecutor(SimulatedShardBackend()).execute_plan(plan, ctx, template_dir)
            dirs = [
                _materialize_raw_round_clone(template_dir, root / f"round-{i:02d}", i, origin=ORIGIN_REAL_AVD)
                for i in range(1, 11)
            ]
            witness = self._build_external_witness_contract_fixture(dirs, policy, pin)

            # 1. Hard floor: EVEN WITH a structurally matching external witness JSON, required_rounds=2 (or 9 rounds)
            #    MUST stay diagnostic_only, real_android_verified=False, and ready_for_maintainer_review=False!
            c_2_wit = aggregate_shadow_rounds(
                dirs[:2], policy=policy, policy_sha256=pin, now_utc=NOW,
                required_rounds=2, trusted_witness=witness,
            )
            self.assertTrue(c_2_wit["structural_cohort_valid"])
            self.assertTrue(c_2_wit["witness_structure_matched"])
            self.assertFalse(c_2_wit["trusted_witness_verified"])
            self.assertFalse(c_2_wit["real_android_verified"])
            self.assertTrue(c_2_wit["diagnostic_only"])
            self.assertFalse(c_2_wit["ready_for_maintainer_review"])
            self.assertIn("below-minimum-real-acceptance-rounds:2<10", c_2_wit["blocking_reasons"])
            self.assertIn("insufficient-rounds:2/10", c_2_wit["blocking_reasons"])
            self.assertIn(UNVERIFIED_WITNESS_AUTHORITY_REASON, c_2_wit["blocking_reasons"])

            c_9_wit = aggregate_shadow_rounds(
                dirs[:9], policy=policy, policy_sha256=pin, now_utc=NOW,
                required_rounds=9, trusted_witness=witness,
            )
            self.assertTrue(c_9_wit["witness_structure_matched"])
            self.assertFalse(c_9_wit["trusted_witness_verified"])
            self.assertFalse(c_9_wit["real_android_verified"])
            self.assertTrue(c_9_wit["diagnostic_only"])
            self.assertFalse(c_9_wit["ready_for_maintainer_review"])
            self.assertIn("below-minimum-real-acceptance-rounds:9<10", c_9_wit["blocking_reasons"])

            # 2. Full 10 rounds + matching external witness JSON (offline, unsigned):
            #    ONLY proves witness_structure_matched=True; real_android_verified & READY MUST remain False!
            c_10_wit = aggregate_shadow_rounds(
                dirs, policy=policy, policy_sha256=pin, now_utc=NOW,
                required_rounds=10, trusted_witness=witness,
            )
            self.assertTrue(c_10_wit["structural_cohort_valid"])
            self.assertTrue(c_10_wit["witness_structure_matched"])
            self.assertFalse(c_10_wit["diagnostic_only"])
            self.assertFalse(c_10_wit["trusted_witness_verified"])
            self.assertFalse(c_10_wit["real_android_verified"])
            self.assertFalse(c_10_wit["ready_for_maintainer_review"])
            self.assertEqual(c_10_wit["blocking_reasons"], [UNVERIFIED_WITNESS_AUTHORITY_REASON])
            self.assertTrue(c_10_wit["shadow_only"])
            self.assertFalse(c_10_wit["merge_authorized"])
            self.assertFalse(c_10_wit["replace_existing_gate"])
            md = render_shadow_comparison_markdown(c_10_wit)
            self.assertIn("未接通独立验签/只读采集器，非真实设备验收", md)
            self.assertIn("10/10", md)

            # 3. CLI evaluates external witness JSON outside round dirs (exits 1 because offline JSON is never READY),
            #    and hard-rejects witness files placed inside a round dir!
            policy_p = root / "policy.json"
            policy_p.write_text(json.dumps(policy, sort_keys=True), encoding="utf-8")
            ext_wit_p = root / "external-server-witness.json"
            ext_wit_p.write_text(json.dumps(witness, sort_keys=True), encoding="utf-8")
            out_dir = root / "wit_out"
            cli_args = [
                "shadow-compare",
                "--policy", str(policy_p),
                "--policy-sha256", pin,
                "--now-utc", NOW,
                "--required-rounds", "10",
                "--trusted-witness", str(ext_wit_p),
                "--out-dir", str(out_dir),
            ]
            for d in dirs:
                cli_args.extend(["--round-dir", str(d)])
            buf = io.StringIO()
            with contextlib.redirect_stdout(buf):
                rc = shards_cli.main(cli_args)
            self.assertEqual(rc, 1)
            cli_res = json.loads(buf.getvalue())
            self.assertTrue(cli_res["structural_cohort_valid"])
            self.assertTrue(cli_res["witness_structure_matched"])
            self.assertFalse(cli_res["trusted_witness_verified"])
            self.assertFalse(cli_res["real_android_verified"])
            self.assertFalse(cli_res["ready_for_maintainer_review"])

            # Witness placed inside round-01 MUST be rejected by CLI!
            inside_wit = dirs[0] / "self-witness.json"
            inside_wit.write_text(json.dumps(witness, sort_keys=True), encoding="utf-8")
            bad_cli_args = [a if a != str(ext_wit_p) else str(inside_wit) for a in cli_args]
            with self.assertRaises(SystemExit) as cm:
                shards_cli.main(bad_cli_args)
            self.assertIn("trusted-witness-must-be-outside-artifacts-root", str(cm.exception))
            inside_wit.unlink()

            # 4. Every single witness tampering case MUST fail witness_structure_matched AND keep READY=False!
            tamper_cases = []

            w_bad_plat = copy.deepcopy(witness)
            w_bad_plat["rounds"]["round-01"]["producer"]["platform"] = "local"
            tamper_cases.append(("untrusted-platform", w_bad_plat, "witness-untrusted-producer-platform"))

            w_bad_issuer = copy.deepcopy(witness)
            w_bad_issuer["rounds"]["round-01"]["producer"]["issuer"] = "local-self-signed"
            tamper_cases.append(("untrusted-issuer", w_bad_issuer, "witness-untrusted-issuer"))

            w_bad_art = copy.deepcopy(witness)
            w_bad_art["rounds"]["round-01"]["lanes"]["round-hiwear"]["artifact_sha256"] = "0" * 64
            tamper_cases.append(("bad-artifact-digest", w_bad_art, "witness-artifact-digest-mismatch"))

            w_bad_job = copy.deepcopy(witness)
            w_bad_job["rounds"]["round-01"]["lanes"]["round-hiwear"]["job"] += 999
            tamper_cases.append(("bad-job-id", w_bad_job, "witness-job-mismatch"))

            w_bad_apk = copy.deepcopy(witness)
            w_bad_apk["rounds"]["round-01"]["apk_pair_artifact"]["app_sha256"] = "9" * 64
            tamper_cases.append(("bad-apk-pair", w_bad_apk, "witness-apk-pair-mismatch"))

            w_bad_hp = copy.deepcopy(witness)
            w_bad_hp["rounds"]["round-01"]["lanes"]["round-core"]["avd_host_process"]["attempt-1"]["qemu_pid"] = 999999
            tamper_cases.append(("bad-host-process", w_bad_hp, "witness-host-process-mismatch"))

            w_bad_boot = copy.deepcopy(witness)
            w_bad_boot["rounds"]["round-01"]["lanes"]["round-core"]["avd_host_process"]["attempt-1"]["boot_id"] = "aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee"
            tamper_cases.append(("bad-boot-id", w_bad_boot, "witness-boot-id-mismatch"))

            w_dup_art_id = copy.deepcopy(witness)
            w_dup_art_id["rounds"]["round-02"]["lanes"]["round-core"]["artifact_id"] = (
                w_dup_art_id["rounds"]["round-01"]["lanes"]["round-core"]["artifact_id"]
            )
            tamper_cases.append(("dup-server-artifact-id", w_dup_art_id, "duplicate-witness-artifact-id-across-rounds"))

            for label, bad_w, expected_token in tamper_cases:
                with self.subTest(tamper=label):
                    res_t = aggregate_shadow_rounds(
                        dirs[:2], policy=policy, policy_sha256=pin, now_utc=NOW,
                        required_rounds=2, trusted_witness=bad_w,
                    )
                    self.assertFalse(res_t["witness_structure_matched"])
                    self.assertFalse(res_t["trusted_witness_verified"])
                    self.assertFalse(res_t["real_android_verified"])
                    self.assertFalse(res_t["ready_for_maintainer_review"])
                    self.assertTrue(
                        any(expected_token in item for item in res_t["trusted_witness_issues"]),
                        f"{label}: expected {expected_token} in {res_t['trusted_witness_issues']}",
                    )


if __name__ == "__main__":
    unittest.main()
