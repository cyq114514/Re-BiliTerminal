"""Exercise real host boot-loop and failed cleanup diagnostic without an AVD."""
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

import boot_diag

ROOT = Path(__file__).resolve().parents[2]
SOURCE = (ROOT / "scripts/legacy-resources/device.sh").read_text()


class BootDiagTests(unittest.TestCase):
    def test_evidence_is_bounded_redacted_and_subject_bound(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            log = root / "emulator.log"
            log.write_bytes(b"ERROR: Could not initialize KVM SECRET_HEAD\n" +
                            b"X" * (3 * boot_diag.SAMPLE) +
                            b"\nADB connection refused SECRET_TAIL\n")
            sdk = root / "sdk"
            emu = sdk / "emulator/source.properties"
            emu.parent.mkdir(parents=True)
            emu.write_text("Pkg.Revision=36.4.9\nPkg.Desc=SECRET_VERSION\n")
            image = sdk / "system-images/android-19/default/x86/source.properties"
            image.parent.mkdir(parents=True)
            image.write_text("Pkg.Revision=5\n")
            env = {"GITHUB_SHA": "a" * 40, "GITHUB_RUN_ID": "42", "GITHUB_RUN_ATTEMPT": "1",
                   "API": "19", "ANDROID_HOME": str(sdk)}
            data = boot_diag.build(log, "BOOT_DEADLINE", 548, [124, 0, 1], env)
            self.assertEqual(data["emulator_log"]["state"], "HEAD_TAIL")
            self.assertEqual(data["emulator_log"]["hints"], ["KVM", "ADB_TRANSPORT"])
            self.assertEqual(data["last_probe_pipeline_rc"], [124, 0, 1])
            self.assertEqual(data["emulator_revision"], "36.4.9")
            self.assertEqual(data["system_image_revision"], "5")
            self.assertEqual(data["sha"], "a" * 40)
            self.assertEqual(data["device_checks"], "NOT_RUN")
            self.assertEqual(data["cause"], "UNVERIFIED")
            self.assertFalse(data["automatic_test_retry"])
            self.assertNotIn("SECRET", json.dumps(data))
            self.assertNotIn(str(root), json.dumps(data))
            emu.write_text("Pkg.Revision=1\nPkg.Revision=2\n")
            self.assertIsNone(boot_diag.revision(emu))

    def test_absent_empty_symlink_and_fifo(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            log = root / "log"
            self.assertEqual(boot_diag.read_regular(log, 10)[0], "MISSING")
            log.touch()
            self.assertEqual(boot_diag.read_regular(log, 10)[0], "EMPTY")
            link = root / "link"
            link.symlink_to(log)
            self.assertEqual(boot_diag.read_regular(link, 10)[0], "UNREADABLE")
            pipe = root / "pipe"
            os.mkfifo(pipe)
            self.assertEqual(boot_diag.read_regular(pipe, 10)[0], "UNREADABLE")
            log.write_bytes(b"a" * 100)
            self.assertEqual(boot_diag.read_regular(log, 10, tail=True)[2], b"a" * 10 + b"\n" + b"a" * 10)

    def test_actual_gate_original_red_and_bounded_cleanup(self):
        cleanup = SOURCE[SOURCE.index("cleanup() {"):SOURCE.index("    # Only optional diagnostics share")]
        loop = SOURCE[SOURCE.index("start=$SECONDS\nboot_reason="):SOURCE.index("[[ $(adb get-serialno)")]
        # Use real extracted gates; mock only ADB/time/PID/diagnostic timeout.
        # The diagnostic must leave the original red unchanged even if it fails.
        shell = r'''set -Eeuo pipefail
pid=12345
legacy_phase=boot
mkdir legacy-evidence
printf 'ERROR: adb connection refused PRIVATE_TOKEN\n' > "$RUNNER_TEMP/legacy-emulator.log"
timeout(){
    if [[ "$1" == 8 ]]; then
        [[ "$*" == '8 adb shell getprop sys.boot_completed' ]]
        if [[ "$MODE" == success || "$MODE" == output_but_timeout ]]; then printf '1\r\n'; else printf '0\r\n'; fi
        if [[ "$MODE" == output_but_timeout || "$MODE" == deadline || "$MODE" == diag_failed ]]; then return 124; fi
        return 0
    fi
    [[ "$1 $2 $3 $4" == '--kill-after=1 5 python3 -B' ]]
    if [[ "$MODE" == diag_failed ]]; then printf 'partial PRIVATE_TOKEN'; return 124; fi
    shift 2
    [[ "$1" == python3 && "$2" == -B ]]
    "$1" "$2" "$HELPER" "${@:4}"
}
kill(){ [[ "$*" == '-0 12345' ]]; [[ "$MODE" != pid_gone ]]; }
sleep(){ [[ "$1" == 3 ]]; SECONDS=$(( SECONDS + 540 )); }
'''
        for mode, reason, probe in (("success", None, None), ("pid_gone", "PID_CHECK_FAILED", [0, 0, 1]),
                                   ("deadline", "BOOT_DEADLINE", [124, 0, 1]),
                                   ("output_but_timeout", "BOOT_DEADLINE", [124, 0, 0]),
                                   ("diag_failed", None, None)):
            with self.subTest(mode=mode), tempfile.TemporaryDirectory() as tmp:
                env = dict(os.environ, MODE=mode, RUNNER_TEMP=tmp, API="19", HELPER=str(Path(boot_diag.__file__)))
                run = subprocess.run(["bash", "-c", shell + cleanup + '\nexit "$rc"\n}\ntrap cleanup EXIT\n' + loop + '\nlegacy_phase=isolation\necho next-stage\n'],
                                     env=env, cwd=tmp, text=True, capture_output=True, timeout=10)
                self.assertEqual(run.returncode, 0 if mode == "success" else 1, run.stderr)
                self.assertEqual("next-stage" in run.stdout, mode == "success")
                report = Path(tmp) / "legacy-evidence"
                diag = report / "boot-diagnostic.json"
                self.assertEqual(diag.exists(), reason is not None)
                self.assertFalse((report / ".boot-diagnostic.tmp").exists())
                self.assertNotIn("PRIVATE_TOKEN", run.stdout + run.stderr)
                if reason is not None:
                    data = json.loads(diag.read_text())
                    self.assertEqual(data["failed_gate"], reason)
                    self.assertEqual(data["last_probe_pipeline_rc"], probe)
                    self.assertEqual(data["device_checks"], "NOT_RUN")
                    self.assertNotIn("PRIVATE_TOKEN", diag.read_text())
                if mode == "diag_failed":
                    self.assertIn("LEGACY_BOOT_DIAGNOSTIC_UNAVAILABLE", run.stderr)
