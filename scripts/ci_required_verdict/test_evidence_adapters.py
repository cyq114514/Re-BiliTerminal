"""Offline tests for protocol v2 artifact evidence adapters (no network)."""
import hashlib
import io
import json
import os
import re
import sys
import unittest
import warnings
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
for rel in ("scripts/ci_release_guard", "scripts/ci_required_verdict"):
    p = str(ROOT / rel)
    if p not in sys.path:
        sys.path.insert(0, p)

import evidence_adapters as ea

REPO = "cyq114514/Re-BiliTerminal"
BASE = "1" * 40
HEAD = "2" * 40
MERGE = "3" * 40
TREE = "4" * 40
RUN_ID = 9001
RUN_NUMBER = 1639
JOB_ID = 7001
INVENTORY_PATH = "scripts/ci_required_verdict/jvm_unit_test_inventory.json"
CONTRACT_PATH = "scripts/ui/contracts/round-watch-api30.json"
CANDIDATE = {
    "repository": REPO, "pr": 512, "base": BASE, "head": HEAD,
    "merge": MERGE, "tree": TREE, "parents": [BASE, HEAD],
}
APP_BYTES = b"app-debug-apk-bytes"
TEST_BYTES = b"app-debug-androidTest-apk-bytes"


def make_zip(entries):
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w", compression=zipfile.ZIP_DEFLATED) as z:
        for name, data in entries.items():
            info = zipfile.ZipInfo(name, date_time=(2027, 1, 1, 0, 0, 0))
            info.external_attr = 0o644 << 16
            z.writestr(info, data)
    return buf.getvalue()


def xml_suite(classname, methods, skipped=()):
    rows = []
    for m in methods:
        if m in skipped:
            rows.append(f'<testcase name="{m}" classname="{classname}" time="0.1"><skipped/></testcase>')
        else:
            rows.append(f'<testcase name="{m}" classname="{classname}" time="0.1"/>')
    return (
        f'<testsuite name="{classname}" tests="{len(methods)}" skipped="{len(skipped)}" '
        f'failures="0" errors="0" time="0.3">{"".join(rows)}</testsuite>'
    ).encode("utf-8")


def base_ctx(artifact_name, check_id="build", artifact_id=700, job_id=JOB_ID):
    return {
        "check_id": check_id, "artifact_name": artifact_name, "artifact_id": artifact_id,
        "run_id": RUN_ID, "run_attempt": 1, "job_id": job_id,
        "run_number": RUN_NUMBER, "candidate": CANDIDATE,
    }


def junit_cfg(inventory_path=INVENTORY_PATH):
    return {
        "adapter": "junit_xml",
        "artifact_name": "unit-test-results",
        "role": "junit_xml",
        "entry_prefix": "test-results/testDebugUnitTest/",
        "upload_step": "上传测试报告（XML + HTML）",
        "inventory_path": inventory_path,
    }


def debug_cfg():
    return {
        "adapter": "debug_pair",
        "artifact_name": "Re-BiliTerminal-debug",
        "role": "apk_pair",
        "upload_step": "上传 Debug 包与 UI 测试 APK",
    }


def device_cfg():
    return {
        "adapter": "device_report",
        "artifact_prefix": "ui-report-round-watch-api30-",
        "device_id": "round-watch",
        "api": "30",
        "contract_path": CONTRACT_PATH,
        "upload_step": "上传 UI 测试报告与截图（始终）",
        "preflight_role": "preflight",
        "junit_role": "junit",
    }


def inventory_bytes(required, allowed=None):
    return json.dumps(
        {"version": 1, "required_methods": list(required), "allowed_skips": allowed or {}},
        sort_keys=True,
    ).encode("utf-8")


def subject(overrides=None):
    doc = {
        "schema": 1,
        "sha": MERGE,
        "tree": TREE,
        "run_id": str(RUN_ID),
        "attempt": "1",
        "sha256": {
            "debug/app-debug.apk": hashlib.sha256(APP_BYTES).hexdigest(),
            "androidTest/debug/app-debug-androidTest.apk": hashlib.sha256(TEST_BYTES).hexdigest(),
        },
    }
    if overrides:
        doc.update(overrides)
    return json.dumps(doc, sort_keys=True).encode("utf-8")


def debug_entries(subject_bytes=None):
    return {
        "debug/app-debug.apk": APP_BYTES,
        "androidTest/debug/app-debug-androidTest.apk": TEST_BYTES,
        "ci-debug-subject.json": subject() if subject_bytes is None else subject_bytes,
    }


DEVICE_CONTRACT_OBJ = {
    "version": 1,
    "required_methods": ["com.DeviceUiTest#runs"],
    "allowed_skips": {"com.DeviceUiTest#skippedAllowed": "intentionally skipped on watch"},
}
DEVICE_CONTRACT = json.dumps(DEVICE_CONTRACT_OBJ, sort_keys=True, indent=2).encode("utf-8")


def device_entries():
    xml = xml_suite("com.DeviceUiTest", ["runs", "skippedAllowed"], skipped=("skippedAllowed",))
    serial = "emulator-5554"
    device_info = {
        "device_id": "round-watch", "label": "圆屏手表", "avd": "round-watch", "api": "30",
        "target": "android-wear", "arch": "x86", "profile": "wearos_small_round", "round": "1",
        "model": "sdk_gwear_x86", "device": "generic_x86_arm", "sdk": "30", "release": "11",
        "characteristics": "emulator,nosdcard,watch", "wm_size": "Physical size: 384x384",
        "wm_density": "Physical density: 320", "user_rotation": "null", "accelerometer_rotation": "1",
    }
    preflight = {
        "schema": 1, "preflight_only": True, "device_checks": "NOT_RUN",
        "merge_authorized": False, "retries": [], "serial": serial,
        "expected_api": "30", "observed_api": "30", "preflight_attempt": "1",
        "sha": MERGE, "run": str(RUN_ID), "run_attempt": "1",
        "expected_abi": "x86", "observed_abi": "x86", "preflight": "READY_FOR_FENCE",
        "category": "NONE", "phase": "complete", "rc": 0,
    }
    status = {
        "counts_known": True, "evidence_valid": True, "device_id": "round-watch",
        "label": "圆屏手表", "api": "30", "result": "PASS", "infra_reason": "",
        "failure_classification": "COMPLETE", "device_execution": "EXECUTED",
        "automatic_test_retry": False, "tests": 2, "failures": 0, "errors": 0,
        "skipped": 1, "duration_seconds": 3.5, "executed": 1,
        "skipped_methods": ["com.DeviceUiTest#skippedAllowed"],
        "strict_skip_contract": True, "instrumentation_exit": 0,
        "hiwear_ime_host_exit": 0, "device": device_info,
        "screenshots": ["00.png"],
        "diff": {"baseline_available": False, "changed_pages": [], "baseline_missing": []},
        "run_url": f"https://github.com/{REPO}/actions/runs/{RUN_ID}",
        "commit": MERGE, "generated_at": "2027-01-01T11:44:00+00:00",
    }
    return {
        "TEST-ui-smoke.xml": xml,
        "method-contract.json": DEVICE_CONTRACT,
        "device-info.json": json.dumps(device_info, sort_keys=True).encode("utf-8"),
        "status.json": json.dumps(status, sort_keys=True).encode("utf-8"),
        f"emulator-preflight-{serial}-attempt1.json": json.dumps(preflight, sort_keys=True).encode("utf-8"),
        "index.html": b"<html></html>",
    }


def device_ctx():
    return base_ctx("ui-report-round-watch-api30-1639", "ui-round", 9100, 7100)


class AdapterConfigTests(unittest.TestCase):
    def test_valid_configs_and_invalid_shapes(self):
        ea.validate_adapter_config(junit_cfg())
        ea.validate_adapter_config(debug_cfg())
        ea.validate_adapter_config(device_cfg())
        self.assertEqual(ea.adapter_roles(junit_cfg()), ["junit_xml"])
        self.assertEqual(ea.adapter_roles(debug_cfg()), ["apk_pair"])
        self.assertEqual(ea.adapter_roles(device_cfg()), ["preflight", "junit"])
        self.assertEqual(ea.adapter_artifact_name(device_cfg(), {"run_number": RUN_NUMBER}),
                         "ui-report-round-watch-api30-1639")
        for bad in (
            {},
            {"adapter": "unknown", "artifact_name": "x", "role": "r"},
            {"adapter": "debug_pair", "artifact_name": "x", "role": "r", "upload_step": "s", "extra": 1},
            {**debug_cfg(), "artifact_name": "../x"},
            {**debug_cfg(), "role": "../r"},
            {**debug_cfg(), "upload_step": ""},
            {**debug_cfg(), "upload_step": "x\ny"},
            {**junit_cfg(), "entry_prefix": "../escape/"},
            {**junit_cfg(), "entry_prefix": "/abs/"},
            {**junit_cfg(), "entry_prefix": "a/%2e%2e/"},
            {**junit_cfg(), "entry_prefix": "no-trailing-slash"},
            {**junit_cfg(), "inventory_path": "../inventory.json"},
            {**junit_cfg(), "inventory_path": "a/b%2e.json"},
            {**junit_cfg(), "inventory_path": "a/b.txt"},
            {**device_cfg(), "artifact_prefix": "no-trailing-dash"},
            {**device_cfg(), "device_id": "../x"},
            {**device_cfg(), "api": "30x"},
            {**device_cfg(), "contract_path": "../anon.json"},
            {**device_cfg(), "preflight_role": "junit"},
            {**device_cfg(), "junit_role": "bad role"},
            {**device_cfg(), "device_id": "unknown-device"},
            {**device_cfg(), "api": "29"},
            {**device_cfg(), "artifact_prefix": "ui-report-round-watch-api29-"},
            {**device_cfg(), "contract_path": "scripts/ui/contracts/small-phone-api26.json"},
            {**device_cfg(), "device_id": "small-phone"},
        ):
            with self.subTest(bad=bad):
                with self.assertRaises(ea.AdapterError):
                    ea.validate_adapter_config(bad)


class ZipSafetyTests(unittest.TestCase):
    def _raw_and_meta(self, entries):
        raw = make_zip(entries)
        return raw, len(raw), hashlib.sha256(raw).hexdigest()

    def test_valid_archive_roundtrip_and_digest_binding(self):
        raw, size, digest = self._raw_and_meta({"a/b.txt": b"hello"})
        self.assertEqual(ea.parse_zip_archive(raw, size, digest), {"a/b.txt": b"hello"})
        with self.assertRaises(ea.AdapterError):
            ea.parse_zip_archive(raw, size + 1, digest)
        with self.assertRaises(ea.AdapterError):
            ea.parse_zip_archive(raw, size, "0" * 64)

    def test_traversal_symlink_directories_and_duplicates_rejected(self):
        for bad_name in ("../evil.txt", "a/../evil.txt", "/abs.txt", "a\\b.txt", "a//b.txt"):
            with self.subTest(bad_name=bad_name):
                raw = make_zip({bad_name: b"x"})
                with self.assertRaises(ea.AdapterError):
                    ea.parse_zip_archive(raw, len(raw), hashlib.sha256(raw).hexdigest())

        with warnings.catch_warnings():
            warnings.simplefilter("ignore")
            buf = io.BytesIO()
            with zipfile.ZipFile(buf, "w") as z:
                info = zipfile.ZipInfo("a.txt", date_time=(2027, 1, 1, 0, 0, 0))
                z.writestr(info, b"one")
                z.writestr(info, b"two")
            raw = buf.getvalue()
            with self.assertRaises(ea.AdapterError):
                ea.parse_zip_archive(raw, len(raw), hashlib.sha256(raw).hexdigest())

        buf = io.BytesIO()
        with zipfile.ZipFile(buf, "w") as z:
            info = zipfile.ZipInfo("dir/", date_time=(2027, 1, 1, 0, 0, 0))
            z.writestr(info, b"")
        raw = buf.getvalue()
        with self.assertRaises(ea.AdapterError):
            ea.parse_zip_archive(raw, len(raw), hashlib.sha256(raw).hexdigest())


class JunitAdapterTests(unittest.TestCase):
    def test_multiple_xml_files_are_all_bound_and_complete_list_checked(self):
        xml1 = xml_suite("com.ExampleOneTest", ("a", "b"))
        xml2 = xml_suite("com.ExampleTwoTest", ("c",))
        prefix = "test-results/testDebugUnitTest/"
        entries = {
            prefix + "TEST-com.ExampleOneTest.xml": xml1,
            prefix + "TEST-com.ExampleTwoTest.xml": xml2,
            "reports/tests/testDebugUnitTest/index.html": b"<html></html>",
        }
        inventory = inventory_bytes(
            ["com.ExampleOneTest#a", "com.ExampleOneTest#b", "com.ExampleTwoTest#c"]
        )
        result = ea.run_adapter(
            junit_cfg(), entries, base_ctx("unit-test-results", "unit-test", job_id=7002),
            trusted_files={INVENTORY_PATH: inventory},
        )
        self.assertIsNone(result["binding"])
        self.assertEqual([e["role"] for e in result["evidence"]], ["junit_xml", "junit_xml__002"])
        self.assertEqual(result["evidence"][0]["entry_path"], prefix + "TEST-com.ExampleOneTest.xml")
        self.assertEqual(result["evidence"][0]["content_text"].encode("utf-8"), xml1)
        self.assertEqual(result["evidence"][1]["content_text"].encode("utf-8"), xml2)
        self.assertEqual(result["summary"]["cases"], 3)
        self.assertEqual(result["summary"]["passed"], 3)
        self.assertEqual(result["summary"]["required_methods"], 3)
        self.assertEqual(result["summary"]["xml_files"], 2)

    def test_missing_from_inventory_or_extra_tests_behavior(self):
        prefix = "test-results/testDebugUnitTest/"
        entries = {prefix + "TEST-com.ExampleTest.xml": xml_suite("com.ExampleTest", ("a",))}
        ctx = base_ctx("unit-test-results", "unit-test", job_id=7002)
        # Missing required method from the trusted JVM inventory blocks.
        with self.assertRaisesRegex(ea.AdapterError, "junit-contract-failed"):
            ea.run_adapter(
                junit_cfg(), entries, ctx,
                trusted_files={INVENTORY_PATH: inventory_bytes(
                    ["com.ExampleTest#a", "com.ExampleTest#deleted"])},
            )
        # Extra new tests beyond the baseline inventory are allowed (inventory subset).
        result = ea.run_adapter(
            junit_cfg(), entries, ctx,
            trusted_files={INVENTORY_PATH: inventory_bytes(["com.ExampleTest#a"])},
        )
        self.assertEqual(result["summary"]["passed"], 1)
        # Missing/unreadable trusted inventory blocks.
        with self.assertRaises(ea.AdapterError):
            ea.run_adapter(junit_cfg(), entries, ctx, trusted_files=None)
        # Unapproved skip in a required lane blocks.
        skipped = {prefix + "TEST-com.ExampleTest.xml": xml_suite(
            "com.ExampleTest", ("a",), skipped=("a",))}
        with self.assertRaises(ea.AdapterError):
            ea.run_adapter(
                junit_cfg(), skipped, ctx,
                trusted_files={INVENTORY_PATH: inventory_bytes(["com.ExampleTest#a"])},
            )

    def test_bad_junit_suites_do_not_produce_evidence(self):
        prefix = "test-results/testDebugUnitTest/"
        ctx = base_ctx("unit-test-results", "unit-test", job_id=7002)
        inventory = inventory_bytes(["com.T#x"])
        bad_xmls = (
            ("failed", b'<testsuite name="T" tests="1" failures="1"><testcase classname="T" name="x"><failure message="boom"/></testcase></testsuite>'),
            ("skipped", b'<testsuite name="T" tests="1" skipped="1"><testcase classname="T" name="x"><skipped/></testcase></testsuite>'),
            ("count-mismatch", b'<testsuite name="T" tests="2"><testcase classname="T" name="x"/></testsuite>'),
            ("empty", b'<testsuite name="T" tests="0"></testsuite>'),
        )
        for label, xml in bad_xmls:
            with self.subTest(label=label):
                entries = {prefix + "TEST-T.xml": xml}
                with self.assertRaises(ea.AdapterError):
                    ea.run_adapter(junit_cfg(), entries, ctx,
                                   trusted_files={INVENTORY_PATH: inventory})
        duplicate = {
            prefix + "TEST-A.xml": xml_suite("com.DupTest", ("same",)),
            prefix + "TEST-B.xml": xml_suite("com.DupTest", ("same",)),
        }
        with self.assertRaises(ea.AdapterError):
            ea.run_adapter(junit_cfg(), duplicate, ctx, trusted_files={INVENTORY_PATH: inventory})
        for entries in (
            {},
            {prefix + "not-a-test.xml": xml_suite("com.X", ("a",))},
            {"other/TEST-com.X.xml": xml_suite("com.X", ("a",))},
            {prefix + "TEST-com.X.xml": b"<!DOCTYPE foo><testsuite/>"},
            {prefix + "TEST-com.X.xml": b"\xff\xfe"},
        ):
            with self.assertRaises(ea.AdapterError):
                ea.run_adapter(junit_cfg(), entries, ctx,
                               trusted_files={INVENTORY_PATH: inventory})

    def test_checked_in_jvm_inventory_matches_all_source_test_methods(self):
        path = ROOT / INVENTORY_PATH
        doc = json.loads(path.read_text(encoding="utf-8"))
        self.assertEqual(set(doc), {"version", "required_methods", "allowed_skips"})
        self.assertEqual(doc["version"], 1)
        self.assertEqual(doc["allowed_skips"], {})
        self.assertEqual(len(doc["required_methods"]), len(set(doc["required_methods"])))
        static = set()
        src_root = ROOT / "app" / "src" / "test" / "java"
        for dirpath, _dirs, files in os.walk(src_root):
            for f in sorted(files):
                if not f.endswith(".java"):
                    continue
                p = Path(dirpath) / f
                cls = ".".join(p.relative_to(src_root).with_suffix("").parts)
                src = p.read_text(encoding="utf-8")
                src = re.sub(r"/\*.*?\*/", "", src, flags=re.S)
                src = re.sub(r"//.*", "", src)
                for m in re.finditer(r"@(?:Test|Parameterized\.Test)\b", src):
                    mm = re.search(r"\b(?:void|[\w<>\[\], ?]+)\s+(\w+)\s*\(", src[m.end():m.end() + 800])
                    if mm:
                        static.add(cls + "#" + mm.group(1))
        self.assertEqual(set(doc["required_methods"]), static)


class DebugPairAdapterTests(unittest.TestCase):
    def test_valid_debug_pair_verifies_subject_and_returns_binding(self):
        result = ea.run_adapter(debug_cfg(), debug_entries(), base_ctx("Re-BiliTerminal-debug"))
        self.assertEqual(result["evidence"][0]["role"], "apk_pair")
        self.assertEqual(result["evidence"][0]["entry_path"], "ci-debug-subject.json")
        self.assertEqual(json.loads(result["evidence"][0]["content_text"])["sha"], MERGE)
        self.assertEqual(result["binding"], {
            "merge": MERGE, "tree": TREE, "run_id": RUN_ID, "run_attempt": 1,
            "job_id": JOB_ID, "subject_entry": "ci-debug-subject.json",
        })
        self.assertEqual(result["summary"]["apk_sha256"]["debug/app-debug.apk"],
                         hashlib.sha256(APP_BYTES).hexdigest())
        self.assertIn("limitation", result["summary"])

    def test_debug_pair_identity_tampering_and_malformed_subjects_rejected(self):
        ctx = base_ctx("Re-BiliTerminal-debug")
        bad_subjects = (
            ("wrong-merge-sha", subject(overrides={"sha": "f" * 40})),
            ("wrong-tree", subject(overrides={"tree": "f" * 40})),
            ("wrong-run", subject(overrides={"run_id": "9999"})),
            ("wrong-attempt", subject(overrides={"attempt": "2"})),
            ("wrong-apk-digest", subject(overrides={"sha256": {
                "debug/app-debug.apk": "a" * 64,
                "androidTest/debug/app-debug-androidTest.apk": hashlib.sha256(TEST_BYTES).hexdigest(),
            }})),
            ("bad-schema", subject(overrides={"schema": 2})),
            ("extra-key", subject(overrides={"extra": 1})),
            ("duplicate-key", b'{"schema":1,"schema":1}'),
            ("non-json", b"not json"),
        )
        for label, raw in bad_subjects:
            with self.subTest(label=label):
                with self.assertRaises(ea.AdapterError):
                    ea.run_adapter(debug_cfg(), debug_entries(raw), ctx)

        entries = debug_entries()
        entries.pop("ci-debug-subject.json")
        with self.assertRaises(ea.AdapterError):
            ea.run_adapter(debug_cfg(), entries, ctx)
        entries = debug_entries()
        entries["extra.txt"] = b"x"
        with self.assertRaises(ea.AdapterError):
            ea.run_adapter(debug_cfg(), entries, ctx)
        entries = {
            "debug/app-debug.apk": APP_BYTES,
            "androidTest/debug/app-debug-androidTest.apk": APP_BYTES,
            "ci-debug-subject.json": subject(overrides={"sha256": {
                "debug/app-debug.apk": hashlib.sha256(APP_BYTES).hexdigest(),
                "androidTest/debug/app-debug-androidTest.apk": hashlib.sha256(APP_BYTES).hexdigest(),
            }}),
        }
        with self.assertRaises(ea.AdapterError):
            ea.run_adapter(debug_cfg(), entries, ctx)


class DeviceReportAdapterTests(unittest.TestCase):
    def _run(self, entries=None, trusted=None, ctx=None, cfg=None):
        return ea.run_adapter(
            cfg or device_cfg(), entries or device_entries(), ctx or device_ctx(),
            trusted_files=trusted if trusted is not None else {CONTRACT_PATH: DEVICE_CONTRACT},
        )

    def test_valid_device_report_emits_preflight_and_junit_with_binding(self):
        result = self._run()
        self.assertEqual([e["role"] for e in result["evidence"]], ["preflight", "junit"])
        self.assertEqual(result["evidence"][0]["entry_path"],
                         "emulator-preflight-emulator-5554-attempt1.json")
        self.assertEqual(result["evidence"][1]["entry_path"], "TEST-ui-smoke.xml")
        self.assertEqual(result["binding"], {
            "merge": MERGE, "tree": TREE, "run_id": RUN_ID, "run_attempt": 1,
            "job_id": 7100, "subject_entry": "status.json",
        })
        self.assertEqual(result["summary"]["device_id"], "round-watch")
        self.assertEqual(result["summary"]["api"], "30")
        self.assertEqual(result["summary"]["xml_tests"], 2)
        self.assertEqual(result["summary"]["passed"], 1)
        self.assertEqual(result["summary"]["skipped"], 1)
        self.assertEqual(result["summary"]["skipped_methods"], ["com.DeviceUiTest#skippedAllowed"])

    def test_device_report_tampering_and_incomplete_evidence_rejected(self):
        def mutate(member, mutate_fn):
            entries = device_entries()
            obj = json.loads(entries[member].decode("utf-8"))
            mutate_fn(obj)
            entries[member] = json.dumps(obj, sort_keys=True).encode("utf-8")
            return entries

        bad_cases = [
            ("status-fail", mutate("status.json", lambda s: s.update(result="FAIL")), None),
            ("status-evidence", mutate("status.json", lambda s: s.update(evidence_valid=False)), None),
            ("status-commit", mutate("status.json", lambda s: s.update(commit="f" * 40)), None),
            ("status-run-url", mutate("status.json", lambda s: s.update(run_url="https://evil/x")), None),
            ("status-retry", mutate("status.json", lambda s: s.update(automatic_test_retry=True)), None),
            ("status-counts", mutate("status.json", lambda s: s.update(tests=3)), None),
            ("status-device", mutate("status.json", lambda s: s.update(device_id="small-phone")), None),
            ("status-extra-key", mutate("status.json", lambda s: s.update(extra=1)), None),
            ("status-generated", mutate("status.json", lambda s: s.update(generated_at="bad")), None),
            ("preflight-sha", mutate(
                "emulator-preflight-emulator-5554-attempt1.json",
                lambda p: p.update(sha="f" * 40)), None),
            ("preflight-run", mutate(
                "emulator-preflight-emulator-5554-attempt1.json",
                lambda p: p.update(run="9999")), None),
            ("preflight-api", mutate(
                "emulator-preflight-emulator-5554-attempt1.json",
                lambda p: p.update(expected_api="29")), None),
            ("device-api", mutate("device-info.json", lambda d: d.update(api="29")), None),
            ("preflight-abi-null-both", mutate(
                "emulator-preflight-emulator-5554-attempt1.json",
                lambda p: p.update(expected_abi=None, observed_abi=None)), None),
            ("preflight-abi-null-expected", mutate(
                "emulator-preflight-emulator-5554-attempt1.json",
                lambda p: p.update(expected_abi=None)), None),
            ("preflight-abi-null-observed", mutate(
                "emulator-preflight-emulator-5554-attempt1.json",
                lambda p: p.update(observed_abi=None)), None),
            ("preflight-abi-wrong", mutate(
                "emulator-preflight-emulator-5554-attempt1.json",
                lambda p: p.update(expected_abi="arm64-v8a", observed_abi="arm64-v8a")), None),
            ("preflight-abi-contradictory", mutate(
                "emulator-preflight-emulator-5554-attempt1.json",
                lambda p: p.update(observed_abi="arm64-v8a")), None),
            ("preflight-api-contradictory", mutate(
                "emulator-preflight-emulator-5554-attempt1.json",
                lambda p: p.update(observed_api="29")), None),
            ("preflight-not-only", mutate(
                "emulator-preflight-emulator-5554-attempt1.json",
                lambda p: p.update(preflight_only=False)), None),
            ("preflight-device-checks", mutate(
                "emulator-preflight-emulator-5554-attempt1.json",
                lambda p: p.update(device_checks="EXECUTED")), None),
            ("preflight-retries", mutate(
                "emulator-preflight-emulator-5554-attempt1.json",
                lambda p: p.update(retries=[{"attempt": 1}])), None),
            ("device-abi-arch", mutate("device-info.json", lambda d: d.update(arch="arm64-v8a")), None),
            ("device-target", mutate("device-info.json", lambda d: d.update(target="default")), None),
            ("device-profile", mutate("device-info.json", lambda d: d.update(profile="pixel_2")), None),
            ("device-round", mutate("device-info.json", lambda d: d.update(round="0")), None),
            ("device-watch-char", mutate("device-info.json",
                                         lambda d: d.update(characteristics="emulator,nosdcard")), None),
            ("device-shape-size", mutate("device-info.json",
                                         lambda d: d.update(wm_size="Physical size: 480x800")), None),
            ("device-density", mutate("device-info.json",
                                      lambda d: d.update(wm_density="bad")), None),
            ("contract-diff", dict(device_entries(), **{"method-contract.json": inventory_bytes(
                ["com.DeviceUiTest#runs"])}), None),
            ("no-trusted-contract", device_entries(), {}),
            ("wrong-trusted-contract", device_entries(),
             {CONTRACT_PATH: inventory_bytes(["com.Other#x"])}),
        ]
        for label, entries, trusted in bad_cases:
            with self.subTest(label=label):
                with self.assertRaises(ea.AdapterError):
                    self._run(entries=entries, trusted=trusted)

        # JUnit missing a required method from the contract.
        entries = device_entries()
        xml = xml_suite("com.DeviceUiTest", ["runs"], skipped=())
        entries["TEST-ui-smoke.xml"] = xml
        status = json.loads(entries["status.json"])
        status.update(tests=1, skipped=0, executed=1, skipped_methods=[])
        entries["status.json"] = json.dumps(status).encode("utf-8")
        bad_contract = json.dumps({
            "version": 1, "required_methods": ["com.DeviceUiTest#runs", "com.DeviceUiTest#missing"],
            "allowed_skips": {},
        }).encode("utf-8")
        entries["method-contract.json"] = bad_contract
        with self.assertRaisesRegex(ea.AdapterError, "ui-contract-failed"):
            self._run(entries=entries, trusted={CONTRACT_PATH: bad_contract})

        # Unapproved skipped method.
        entries = device_entries()
        strict_contract = json.dumps({
            "version": 1, "required_methods": ["com.DeviceUiTest#runs"],
            "allowed_skips": {},
        }).encode("utf-8")
        entries = device_entries()
        entries["method-contract.json"] = strict_contract
        with self.assertRaisesRegex(ea.AdapterError, "ui-contract-failed"):
            self._run(entries=entries, trusted={CONTRACT_PATH: strict_contract})

        # Duplicate/missing preflight files and missing members.
        entries = device_entries()
        entries["emulator-preflight-emulator-5556-attempt1.json"] = entries[
            "emulator-preflight-emulator-5554-attempt1.json"
        ]
        with self.assertRaisesRegex(ea.AdapterError, "missing-or-ambiguous-preflight"):
            self._run(entries=entries)
        for member in ("TEST-ui-smoke.xml", "status.json", "device-info.json", "method-contract.json"):
            entries = device_entries()
            entries.pop(member)
            with self.assertRaises(ea.AdapterError):
                self._run(entries=entries)


if __name__ == "__main__":
    unittest.main()
