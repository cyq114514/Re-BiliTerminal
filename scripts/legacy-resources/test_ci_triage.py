import json
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest

import yaml

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
WORKFLOW = ROOT / ".github/workflows/legacy-resource-compat.yml"


class TriageTests(unittest.TestCase):
    def test_failed_job_receipt_via_public_entrypoint(self):
        for outcomes, phase, result in [
            (("failure", "skipped", "skipped"), None, ("producer", "NOT_RUN")),
            (("success", "failure", "skipped"), None, ("fetch", "NOT_RUN")),
            (("success", "success", "failure"), "boot", ("boot", "NOT_RUN")),
            (("success", "success", "failure"), "isolation", ("isolation", "NOT_RUN")),
            (("success", "success", "failure"), "device-exercise", ("device-exercise", "UNVERIFIED")),
            (("success", "success", "failure"), None, ("unknown", "UNVERIFIED")),
            (("success", "success", "failure"), "SENSITIVE\ninjected=1", ("unknown", "UNVERIFIED")),
            (("success", "success", "success"), "boot", ("unknown", "UNVERIFIED")),
        ]:
            with self.subTest(outcomes=outcomes, phase=phase), TemporaryDirectory() as tmp:
                root = Path(tmp)
                if phase is not None:
                    (root / "phase").write_text(phase + "\n")
                env = dict(os.environ, PRODUCER=outcomes[0], FETCH=outcomes[1], EXERCISE=outcomes[2],
                           CI_PHASE_FILE=str(root / "phase"), GITHUB_STEP_SUMMARY=str(root / "summary"),
                           GITHUB_SHA="SENSITIVE", API="19", GITHUB_RUN_ATTEMPT="2", GITHUB_RUN_ID="123")
                cmd = subprocess.run([sys.executable, "-B", str(HERE / "triage.py")], cwd=root,
                                     env=env, capture_output=True, text=True, check=True)
                raw = (root / "legacy-evidence/triage.json").read_text()
                self.assertNotIn("SENSITIVE", raw + (root / "summary").read_text() + cmd.stdout + cmd.stderr)
                data = json.loads(raw)
                self.assertEqual((data["stage"], data["device_checks"]), result)
                self.assertEqual((data["run"], data["attempt"], data["api"], data["sha"]), ("123", "2", "19", None))
                self.assertEqual(data["original_job"], "FAILURE")
                self.assertIs(data["automatic_test_retry"], False)
                self.assertIs(data["merge_authorized"], False)

    def test_workflow_cannot_retry_or_absorb_original_failure(self):
        job = yaml.load(WORKFLOW.read_text(), Loader=yaml.BaseLoader)["jobs"]["device"]
        steps = job["steps"]
        ids = {s["id"]: s for s in steps if "id" in s}
        self.assertEqual(ids["exercise"]["run"], "bash scripts/legacy-resources/device.sh")
        self.assertFalse(any("continue-on-error" in s for s in [job] + steps))
        self.assertEqual(sum("device.sh" in s.get("run","") for s in steps), 1)
        diag = next(s for s in steps if "triage.py" in s.get("run", ""))
        self.assertTrue(diag["if"].startswith("failure() && !cancelled()"))
        for key, sid in [("PRODUCER","producer"),("FETCH","fetch_pair"),("EXERCISE","exercise")]:
            self.assertEqual(diag["env"][key], "${{ steps." + sid + ".outcome }}")
        self.assertLess(steps.index(ids["exercise"]), steps.index(diag))
        self.assertEqual(steps[-1]["with"]["path"], "legacy-evidence/")
        self.assertEqual(steps[-1]["with"]["if-no-files-found"], "error")

    def test_first_adb_error_preserved_and_only_recognized_transient_retried(self):
        # Full real isolation entry point, stopped before changing any firewall state.
        stub = """#!/bin/bash
if [[ $1 == get-serialno ]]; then echo emulator-5554; exit; fi
shift 2
case "$*" in
  get-state) echo device ;;
  get-serialno) echo emulator-5554 ;;
  'shell getprop ro.kernel.qemu; echo REBILI_PREFLIGHT_EXIT=$?') echo 1; echo REBILI_PREFLIGHT_EXIT=0 ;;
  'shell getprop sys.boot_completed; echo REBILI_PREFLIGHT_EXIT=$?') echo 1; echo REBILI_PREFLIGHT_EXIT=0 ;;
  'shell getprop ro.build.version.sdk; echo REBILI_PREFLIGHT_EXIT=$?') echo 19; echo REBILI_PREFLIGHT_EXIT=0 ;;
  'shell pm list packages; echo REBILI_PREFLIGHT_EXIT=$?') echo package:android; echo REBILI_PREFLIGHT_EXIT=0 ;;
  root) echo root >> "$TRACE"
     if [[ $MODE == transport && $(wc -l < "$TRACE") == 1 ]]; then
        echo 'adb: unable to connect for root: closed' >&2
     else echo 'SENSITIVE transport detail' >&2; fi; exit 1 ;;
  wait-for-device) exit 0 ;;
  *) exit 9 ;;
esac
"""
        for mode, count in [("transport", 2), ("other", 1)]:
            with self.subTest(mode=mode), TemporaryDirectory() as tmp:
                root = Path(tmp)
                (root / "adb").write_text(stub)
                (root / "adb").chmod(0o700)
                env = dict(os.environ, GITHUB_ACTIONS="true", RUNNER_ENVIRONMENT="github-hosted",
                           PATH=tmp + os.pathsep + os.environ["PATH"], TRACE=str(root / "trace"), MODE=mode, CI_PREFLIGHT_DIR=tmp, ANDROID_SERIAL="emulator-5554", CI_EXPECTED_API="19")
                run = subprocess.run(["bash", str(ROOT / "scripts/ci-isolate-emulator.sh")], env=env,
                                     capture_output=True, text=True, timeout=10)
                self.assertNotEqual(run.returncode, 0)
                self.assertEqual(len((root / "trace").read_text().splitlines()), count)
                if count == 2:
                    self.assertIn("attempt=1", run.stderr)
                    self.assertIn("attempt=2", run.stderr)
                else:
                    self.assertNotIn("attempt=2", run.stderr)
                self.assertNotIn("SENSITIVE", run.stdout + run.stderr)
