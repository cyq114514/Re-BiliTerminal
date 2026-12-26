#!/usr/bin/env python3
"""Prove every known test-only APK consumer fails closed on actual install commands.

Synthetic adb shell only; no real devices, APKs or credentials. Extract exact
commands from checked-in workflow/scripts, including their real success gate.
"""
import subprocess
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
COMMON = "com.RobinNotBad.BiliClient.re.test"
CASES = (
    (
        "scripts/ui/run-long-cache-acceptance.sh",
        '"${device[@]}" install "$app_apk"',
        '"${device[@]}" install -t "$test_apk"',
        '"${device[@]}" install "$test_apk"',
        '"${device[@]}" shell pm list instrumentation | tr -d \'\\r\' | grep -Fxq "instrumentation:$runner (target=$app)"',
        "target.apk", "test.apk", "androidx.test.runner.AndroidJUnitRunner", True,
    ),
    (
        "scripts/dash-core-qa/run-device.sh",
        'adb install -r "$debug"',
        'adb install -r -t "$tests"',
        'adb install -r "$tests"',
        'adb shell pm list instrumentation | tr -d \'\\r\' | grep -Fx "instrumentation:$tp/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest (target=$dp)"',
        "target.apk", "test.apk", "com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest", False,
    ),
    (
        ".github/workflows/short-video-legacy.yml",
        "adb install -r app/build/outputs/apk/debug/app-debug.apk",
        "adb install -r -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk",
        "adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk",
        'adb shell pm list instrumentation | tr -d \'\\r\' | grep -Fx "instrumentation:$app.test/com.RobinNotBad.BiliClient.ui.KitkatWatchUiDeviceTest (target=$app)"',
        "app/build/outputs/apk/debug/app-debug.apk",
        "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk",
        "com.RobinNotBad.BiliClient.ui.KitkatWatchUiDeviceTest", False,
    ),
    (
        "scripts/animeko-qa/run-device.sh",
        "adb install -r third-qa-apks/debug.apk",
        "adb install -r -t third-qa-apks/tests.apk",
        "adb install -r third-qa-apks/tests.apk",
        'adb shell pm list instrumentation | tr -d \'\\r\' | grep -Fx "instrumentation:$tp/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest (target=$dp)"',
        "third-qa-apks/debug.apk", "third-qa-apks/tests.apk",
        "com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest", False,
    ),
)
SUCCESS = " | tr -d '\\r' | grep -Fx Success"

MOCK = r"""
set -euo pipefail
mode=$1; target=$2; instrument=$3; cls=$4
app=com.RobinNotBad.BiliClient.re.test
dp=$app; tp=$dp.test; runner="$tp/$cls"
app_apk=$target; test_apk=$instrument; debug=$target; tests=$instrument
device=(adb -s emulator-5554)
adb() {
    if [[ $1 == -s ]]; then
        [[ $2 == emulator-5554 ]] || return 97
        shift 2
    fi
    if [[ "$*" == "shell pm list instrumentation" ]]; then
        printf 'registration-attempt\n' >&2
        [[ $mode == missing-registration ]] || printf 'instrumentation:%s (target=%s)\r\n' "$runner" "$app"
        return 0
    fi
    [[ $1 == install ]] || return 97
    shift
    local allow=0 path
    for path in "$@"; do
        case "$path" in -t) allow=1 ;; -r) ;; *) break ;; esac
    done
    if [[ $path == "$target" ]]; then
        printf 'target-install:allow=%s\n' "$allow" >&2
        [[ $allow == 0 ]] || return 97
        if [[ $mode == target-false-zero ]]; then printf 'Failure [INSTALL_FAILED_INVALID_APK]\r\n'; return 0; fi
        printf 'Success\r\n'; return 0
    fi
    [[ $path == "$instrument" ]] || return 97
    printf 'test-install:allow=%s\n' "$allow" >&2
    if [[ $allow == 0 ]]; then printf 'Failure [INSTALL_FAILED_TEST_ONLY]\r\n'; return 1; fi
    if [[ $mode == test-false-zero ]]; then printf 'Failure [INSTALL_FAILED_TEST_ONLY]\r\n'; return 0; fi
    if [[ $mode == test-nonzero ]]; then printf 'Success\r\n'; return 1; fi
    printf 'Success\r\n'
}
"""

class TestOnlyApkInstallContract(unittest.TestCase):
    def block(self, case):
        path, target, test, old, registration, _, _, _, redir = case
        source = (ROOT / path).read_text()
        lines = [line.strip() for line in source.splitlines()]
        self.assertIn("set -euo pipefail", lines)
        extension = " >&2" if redir else ""
        commands = [target + SUCCESS + extension, test + SUCCESS + extension, registration]
        for command in commands:
            self.assertEqual(lines.count(command), 1, (path, command))
        self.assertNotIn(old, lines)
        start = lines.index(commands[0])
        self.assertEqual(lines[start:start + 3], commands)
        return "\n".join(lines[start:start + 3])

    @staticmethod
    def simulate(case, code, mode):
        _, _, _, _, _, target, instrument, cls, _ = case
        return subprocess.run(
            ["bash", "-c", MOCK + "\n" + code, "synthetic-adb", mode, target, instrument, cls],
            text=True, capture_output=True, timeout=10, check=False,
        )

    def test_actual_install_blocks_accept_only_the_known_test_apk(self):
        for case in CASES:
            with self.subTest(path=case[0]):
                result = self.simulate(case, self.block(case), "normal")
                self.assertEqual(result.returncode, 0, result.stderr)
                self.assertIn("target-install:allow=0", result.stderr)
                self.assertIn("test-install:allow=1", result.stderr)
                self.assertIn("registration-attempt", result.stderr)

    def test_old_test_only_invocation_is_rejected(self):
        for case in CASES:
            with self.subTest(path=case[0]):
                path, target, _, old, _, _, _, _, _ = case
                result = self.simulate(case, target + "\n" + old, "normal")
                self.assertNotEqual(result.returncode, 0, path)
                self.assertIn("test-install:allow=0", result.stderr)
                self.assertIn("INSTALL_FAILED_TEST_ONLY", result.stdout)

    def test_actual_install_blocks_reject_false_success_and_missing_registration(self):
        for case in CASES:
            for mode in ("target-false-zero", "test-false-zero", "test-nonzero", "missing-registration"):
                with self.subTest(path=case[0], mode=mode):
                    result = self.simulate(case, self.block(case), mode)
                    self.assertNotEqual(result.returncode, 0, result.stderr)
                    if mode == "target-false-zero":
                        self.assertNotIn("test-install:", result.stderr)
                    if mode != "missing-registration":
                        self.assertNotIn("registration-attempt", result.stderr)

if __name__ == "__main__":
    unittest.main()
