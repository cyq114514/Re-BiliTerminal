"""Host-only simulations of the old adb shell-v1 transport, not Android PASS evidence."""
from pathlib import Path
import subprocess
import tempfile
import unittest

HELPER = Path(__file__).resolve().with_name("queue-first-black.sh")
PACKAGE = "com.RobinNotBad.BiliClient.re.test"


class QueueFirstBlackTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        (self.root / "files").mkdir()
        self.sample = self.root / "files/au-queue-square-pause-first-black.b64"
        self.log = self.root / "au-queue-square-logcat.txt"
        self.log.write_text("I/AU-QA( 12): QUEUE_TOUCH stage=pause shape=square\n")

    def shell(self, body, transport="shell_v1"):
        script = r"""
set -euo pipefail
source "$1"
transport=$2
# Execute the exact production guest probe with a real host sh filesystem.
# shell-v1 loses guest exit status, and returns CR/LF-formatted stdout.
run-as() { shift; "$@"; }
export -f run-as
adb() {
    [[ "$1" == shell ]] || return 2
    case "$transport" in
        shell_v1)
            shift
            bash -c "$*" 2>&1 | sed 's/$/\r/' || :
            return 0 ;;
        offline) echo "adb: device offline" >&2; return 1 ;;
        empty) return 0 ;;
        noisy) printf 'run-as: failed\nAU_FRAME_ABSENT\n'; return 0 ;;
        invalid) printf 'AU_FRAME_PRESENT\nAU_FRAME_ABSENT\n'; return 0 ;;
        fake_absent_transport_error) printf 'AU_FRAME_ABSENT\n'; return 1 ;;
        *) return 2 ;;
    esac
}
""" + body
        return subprocess.run(["bash", "-c", script, "_", str(HELPER), transport],
                              cwd=self.root, capture_output=True, text=True, check=False)

    def presence(self, transport="shell_v1", stage="pause"):
        p = self.shell(f'queue_first_black_presence {PACKAGE} square {stage} au-queue-square-logcat.txt',
                       transport)
        return p.returncode

    def test_real_missing_file_with_masked_guest_exit_is_optional(self):
        # Reproduce the old test's broken status-only existence check.
        old = self.shell(f'adb shell run-as {PACKAGE} ls files/{self.sample.name}')
        self.assertEqual(old.returncode, 0)
        self.assertIn("No such file", old.stdout)
        self.assertEqual(self.presence(), 1)

    def test_existing_regular_file_is_exported_even_without_optional_receipt(self):
        self.sample.write_bytes(b"fixture-only base64 placeholder")
        self.assertEqual(self.presence(), 0)  # Caller must still validate actual PNG content.

    def test_expected_missing_frame_fails_and_present_remains_required(self):
        self.log.write_text("W/AU-QA( 12): QUEUE_COMPOSITOR_BLACK stage=pause count=1 "
                            "screenOn=true exactWindow=8 size=240x240 peakRGB=0\n")
        self.assertEqual(self.presence(), 2)
        self.sample.touch()
        self.assertEqual(self.presence(), 0)

    def test_unowned_black_observation_does_not_require_unowned_capture(self):
        self.log.write_text("W/AU-QA( 12): QUEUE_COMPOSITOR_BLACK stage=pause count=1 "
                            "screenOn=true exactWindow=-1 size=240x240 peakRGB=0\n")
        self.assertEqual(self.presence(), 1)

    def test_malformed_or_duplicate_black_receipt_cannot_waive_missing_frame(self):
        receipt = ("W/AU-QA( 12): QUEUE_COMPOSITOR_BLACK stage=pause count=1 "
                   "screenOn=true exactWindow=8 size=240x240 peakRGB=0\n")
        for malformed in (receipt + receipt, receipt.replace("exactWindow=8", "exactWindow=?"),
                          receipt.replace("peakRGB=0", "peakRGB=")):
            with self.subTest(receipt=malformed):
                self.log.write_text(malformed)
                self.assertEqual(self.presence(), 2)

    def test_truncated_unknown_and_mixed_markers_fail_for_every_stage(self):
        prefix = "W/AU-QA( 12): QUEUE_COMPOSITOR_BLACK"
        good = prefix + (" stage=resume count=1 screenOn=true exactWindow=8 "
                         "size=240x240 peakRGB=0\n")
        for invalid in (prefix + "\n", prefix + " stage=pause\n",
                        good.replace("stage=resume", "stage=unknown"),
                        good + prefix + " stage=once\n", good + good):
            with self.subTest(receipt=invalid):
                self.log.write_text(invalid)
                for stage in ("pause", "resume", "repeat", "once"):
                    self.assertEqual(self.presence(stage=stage), 2)

    def test_distinct_valid_stages_keep_their_actual_owner_expectation(self):
        base = ("W/AU-QA( 12): QUEUE_COMPOSITOR_BLACK stage={} count=1 "
                "screenOn=true exactWindow={} size=240x240 peakRGB=0\n")
        self.log.write_text(base.format("pause", -1) + base.format("resume", 8))
        self.assertEqual(self.presence(), 1)
        self.assertEqual(self.presence(stage="resume"), 2)
        self.assertEqual(self.presence(stage="repeat"), 1)
        resume = self.root / "files/au-queue-square-resume-first-black.b64"
        resume.touch()
        self.assertEqual(self.presence(stage="resume"), 0)

    def test_non_file_missing_log_and_unavailable_directory_are_errors(self):
        self.sample.mkdir()
        self.assertEqual(self.presence(), 2)
        self.sample.rmdir()
        self.sample.parent.rmdir()
        self.assertEqual(self.presence(), 2)
        self.sample.parent.mkdir()
        self.log.unlink()
        self.assertEqual(self.presence(), 2)

    def test_invalid_or_unavailable_transport_never_means_absent(self):
        for transport in ("offline", "empty", "noisy", "invalid", "fake_absent_transport_error"):
            with self.subTest(transport=transport):
                self.assertEqual(self.presence(transport), 2)


if __name__ == "__main__":
    unittest.main()
