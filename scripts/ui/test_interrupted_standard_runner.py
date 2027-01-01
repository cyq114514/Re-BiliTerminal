"""Run the actual Standard instrumentation/failed-evidence shell block."""
import json
import os
import shutil
from pathlib import Path
import subprocess
import tempfile
import unittest

UI = Path(__file__).resolve().parent
ROOT = UI.parents[1]
RUNNER = UI / "run-on-device.sh"
XML = '<testsuite tests="1"><testcase classname="Smoke" name="launch"/></testsuite>'
FAKE_ADB = r'''#!/bin/bash
set -euo pipefail
case "$1:${2:-}:${3:-}" in
  shell:cat:/proc/sys/kernel/random/boot_id)
    echo "boot sample" >> "$EVENTS"
    if grep -q "one instrumentation" "$EVENTS"; then
      case "$BOOT_CASE" in
        changed) echo 22222222-1111-4111-8111-111111111111; exit 0 ;;
        offline) echo 'adb: error: device offline' >&2; exit 1 ;;
        invalid) echo 'private-malformed-output'; exit 0 ;;
      esac
    fi
    echo 11111111-1111-4111-8111-111111111111
    ;;
  shell:am:instrument)
    echo "one instrumentation" >> "$EVENTS"
    if [[ -n "${SYNTHETIC_TRANSCRIPT:-}" ]]; then printf '%s' "$SYNTHETIC_TRANSCRIPT"
    else echo "original synthetic runner output"; fi
    case "$MODE" in
      timeout) sleep 5 ;;
      signal) kill -TERM "$$" ;;
      *) exit "$MODE" ;;
    esac
    ;;
  exec-out:run-as:*)
    echo "read junit" >> "$EVENTS"
    if [[ "$MISSING_XML" == true ]]; then printf '<truncated'; exit 1; fi
    printf '%s' "$TEST_XML"
    ;;
  pull:*ui-report/TEST-ui-smoke.xml:*)
    echo "fallback read junit" >> "$EVENTS"
    exit 1
    ;;
  pull:*ui-shots:*)
    echo "read screenshots" >> "$EVENTS"
    mkdir -p "$3"
    printf 'synthetic unverified partial frame' > "$3/frame.png"
    ;;
  shell:dumpsys:activity)
    echo "read foreground" >> "$EVENTS"
    echo 'mResumedActivity: ActivityRecord{cab u0 com.google.android.wearable.sysui/com.google.android.clockwork.sysui.experiences.charging.ChargingActivity t7}'
    ;;
  logcat:-d:*)
    echo "read logcat" >> "$EVENTS"
    printf 'synthetic fixture log\n'
    ;;
  *) echo "unexpected guest command" >&2; exit 99 ;;
esac
'''
PREFIX = r'''
set -Eeuo pipefail
stage() {
    if [[ "$STAGE_FAIL" == true && ( "$*" == instrumentation\ exit=* || "$*" == collect\ interrupted* ) ]]; then return 7; fi
    printf '%s\n' "$*"
}
fail_stage() { local status=$?; echo "TRAPPED $status"; exit "$status"; }
trap fail_stage ERR
HIWEAR_WEAR_IME=hosted-wear-30
HIWEAR_IME_SERIAL=emulator-5554
TEST_CSV=${SELECTED_CSV:-Smoke}
TEST_ARGS=(-e shape round)
EXPECTED_ARGS=(--expect-class Smoke)
COLD_START_ARGS=()
TEST_PKG=fixture
PKG=fixture
UI_DEVICE_ID=round-watch
if [[ -n "${BOOT_CASE:-}" ]]; then
    UI_DEVICE_ID=small-phone
    HIWEAR_WEAR_IME=none
    TEST_ARGS=(-e shape phone-small)
fi
UI_LABEL=sample
UI_API=30
if [[ -n "${BOOT_CASE:-}" ]]; then UI_API=26; fi
OFFLINE_CAPTURE_ENABLED=true
OFFLINE_PATH_EXIT=0
offline_log_finish() {
    printf '{"result":"FAIL"}\n' > "$1"
    echo "offline retired" >> "$EVENTS"
    return 1
}
'''

class InterruptedStandardRunnerTest(unittest.TestCase):
    def run_block(self, mode, finish=0, prepare=0, missing=False, stage_fail=False, *, transcript="", selected="", contract=None, runner_text=None, fail_diag=False, boot_case=""):
        # Use exactly the live script block, including its original ERR trap
        # semantics and actual reporter. No Android call escapes our fake adb.
        text = RUNNER.read_text() if runner_text is None else runner_text
        start = text.index("HIWEAR_IME_HOST_EXIT=0\n")
        end = text.index('\nstage "pull screenshots / reports / logcat"', start)
        block = PREFIX + text[start:end] + '\necho "ordinary continuation" >> "$EVENTS"\n'
        with tempfile.TemporaryDirectory() as td:
            tmp = Path(td)
            adb = tmp / "adb"
            adb.write_text(FAKE_ADB); adb.chmod(0o700)
            # Use an external command like production. Bash 3 can fire ERR
            # inside a shell-function wrapper even under the caller's || guard.
            python = tmp / "python3"
            python.write_text(r'''#!/bin/bash
    if [[ "${1:-}" == -B && "${2:-}" == scripts/ui/interrupted_runner_summary.py && "${FAIL_DIAG:-false}" == true ]]; then
        printf '%s\n' 'synthetic unexpected Python error Cookie=private-fixture-secret /private/path' >&2
        exit 7
    fi
    if [[ "${1:-}" == -B && "${2:-}" == scripts/ui/hiwear_fixture_ime_host.py ]]; then
        echo "IME $3 ${5:-}" >> "$EVENTS"
        if [[ "$3" == prepare ]]; then exit "$PREPARE"; fi
        exit "$FINISH"
    fi
    exec "$REAL_PYTHON" "$@"
''')
            python.chmod(0o700)
            timer = tmp / "timeout"
            timer.write_text(r'''#!/bin/bash
if [[ "$1" == 1650 && "$MODE" == timeout ]]; then shift; set -- .15 "$@"; fi
exec "$REAL_TIMEOUT" "$@"
''')
            timer.chmod(0o700)
            report = tmp / "report"; report.mkdir()
            (report / "screenshots").mkdir(); (report / "logcat").mkdir()
            events = tmp / "events"; events.touch()
            policy = tmp / "method-contract.json"
            if contract is not None:
                policy.write_text(json.dumps(contract))
            proc = subprocess.run(["bash","-c",block],cwd=ROOT,
                env=dict(os.environ,PATH=str(tmp)+os.pathsep+os.environ["PATH"],
                    REAL_PYTHON=shutil.which("python3"), REAL_TIMEOUT=shutil.which("timeout"), REPORT=str(report), EVENTS=str(events),MODE=str(mode),
                    PREPARE=str(prepare), FINISH=str(finish), BOOT_CASE=boot_case,
                    MISSING_XML=str(missing).lower(),STAGE_FAIL=str(stage_fail).lower(),TEST_XML=XML,
                    SYNTHETIC_TRANSCRIPT=transcript, SELECTED_CSV=selected,
                    METHOD_CONTRACT=str(policy) if contract is not None else "", FAIL_DIAG=str(fail_diag).lower()),
                timeout=15,capture_output=True,text=True)
            data = {p.relative_to(report).as_posix():p.read_text(errors="replace")
                    for p in report.rglob("*") if p.is_file()}
            return proc,events.read_text().splitlines(),data

    def test_failed_instrumentation_retains_raw_status_and_attempts_evidence_once(self):
        for mode,expected in (("255",255),("timeout",124),("signal",143),("1",1)):
            with self.subTest(mode=mode):
                proc,events,data = self.run_block(mode, finish=2)
                self.assertEqual(proc.returncode,expected,proc.stdout+proc.stderr)
                self.assertNotIn("TRAPPED",proc.stdout)
                self.assertEqual(events.count("one instrumentation"),1)
                self.assertIn(f"IME finish {expected}",events)
                self.assertLess(events.index("read foreground"), events.index(f"IME finish {expected}"))
                self.assertIn("limit_s=1650 foreground=WEAR_CHARGING", proc.stdout)
                self.assertIn("offline retired",events)
                self.assertIn("read junit",events)
                self.assertIn("read screenshots",events)
                self.assertEqual(events.count("read logcat"),2)
                self.assertNotIn("ordinary continuation",events)
                self.assertIn("original synthetic runner output",data["instrumentation.txt"])
                self.assertEqual(data["TEST-ui-smoke.xml"],XML)
                status=json.loads(data["status.json"])
                self.assertEqual(status["instrumentation_exit"],expected)
                self.assertEqual(status["hiwear_ime_host_exit"],2)
                self.assertEqual(status["result"],"INFRA_FAILED")
                self.assertFalse(status["evidence_valid"])
                self.assertIn("acceptance UNVERIFIED; no replay",data["job-summary.md"])

    def test_small_phone_interruption_observes_boot_without_replaying_or_exporting_ids(self):
        for case, expected in (("same", "SAME"), ("changed", "CHANGED"),
                               ("offline", "OFFLINE"), ("invalid", "UNKNOWN")):
            with self.subTest(case=case):
                proc, events, data = self.run_block("255", missing=True, boot_case=case)
                self.assertEqual(proc.returncode, 255)
                self.assertEqual(events.count("one instrumentation"), 1)
                self.assertEqual(events.count("boot sample"), 2)
                self.assertLess(events.index("boot sample"), events.index("one instrumentation"))
                self.assertNotIn("read foreground", events)
                self.assertIn("boot_identity=" + expected + " cause=UNKNOWN", proc.stdout)
                self.assertEqual(json.loads(data["status.json"])["instrumentation_exit"], 255)
                for private in ("1111-4111", "private-malformed-output"):
                    self.assertNotIn(private, proc.stdout + proc.stderr + "".join(data.values()))
        proc, events, _ = self.run_block("0", boot_case="same")
        self.assertEqual(proc.returncode, 0)
        self.assertEqual(events.count("boot sample"), 1)
        self.assertNotIn("boot_identity=", proc.stdout)

    def test_partial_xml_is_not_promoted_by_failed_read_or_fallback(self):
        proc,events,data=self.run_block("255",missing=True)
        self.assertEqual(proc.returncode,255,proc.stdout+proc.stderr)
        self.assertIn("fallback read junit",events)
        self.assertEqual(data["ui-report/TEST-ui-smoke.xml"],"<truncated")
        status=json.loads(data["status.json"])
        self.assertFalse(status["counts_known"])
        self.assertFalse(status["evidence_valid"])
        self.assertEqual(status["instrumentation_exit"],255)

    def test_incomplete_xml_emits_only_new_original_runner_observation(self):
        from test_interrupted_runner_summary import block
        method = "com.RobinNotBad.BiliClient.ui.ToyCookieDeviceTest#firstPageLoadsAfterCookieSyncAndLogoutClearsIt"
        trace = (block(method, 1, 1, 1) +
                 b"INSTRUMENTATION_STATUS: stream=Cookie=private-fixture-secret /private/path\nINSTRUMENTATION_STATUS_CODE: 2\n"
                 b"INSTRUMENTATION_RESULT: shortMsg=Process crashed.\nINSTRUMENTATION_CODE: 0\n").decode("ascii")
        policy = {"version":1, "required_methods":[method], "allowed_skips":{}}
        # Previous shell block had no transcript attribution at all. Exercise
        # that exact behavior by removing just the optional new call; it
        # still fails, retains the original raw artifact, and does not replay.
        source = RUNNER.read_text()
        start = source.index("        # An interrupted runner may have no complete XML.")
        end = source.index('        timeout -k 2 8 adb pull "/sdcard/Android/data/$PKG/files/ui-shots"', start)
        old = source[:start] + source[end:]
        kwargs = dict(missing=True, transcript=trace, selected=method.split("#")[0], contract=policy)
        old_proc, old_events, old_data = self.run_block("255", runner_text=old, **kwargs)
        proc, events, data = self.run_block("255", **kwargs)
        expected = f"Standard interrupted runner: cause=UNKNOWN last={method} status=STARTED terminal=PROCESS_CRASH_SIGNATURE"
        self.assertNotIn("Standard interrupted runner:", old_proc.stderr)
        self.assertIn(expected, proc.stderr)
        self.assertNotIn("private-fixture-secret", proc.stdout + proc.stderr)
        self.assertNotIn("/private/path", proc.stdout + proc.stderr)
        self.assertEqual((old_proc.returncode, proc.returncode), (255, 255))
        self.assertEqual(old_events, events)
        self.assertEqual(events.count("one instrumentation"), 1)
        self.assertEqual(old_data["instrumentation.txt"], data["instrumentation.txt"])
        self.assertIn("private-fixture-secret", data["instrumentation.txt"])
        self.assertEqual(json.loads(data["status.json"])["instrumentation_exit"], 255)

    def test_unavailable_optional_transcript_parser_keeps_fixed_unknown_and_original_rc(self):
        from interrupted_runner_summary import UNKNOWN
        method = "com.RobinNotBad.BiliClient.ui.ToyCookieDeviceTest#firstPageLoadsAfterCookieSyncAndLogoutClearsIt"
        kwargs = dict(missing=True, selected=method.split("#")[0],
                      contract={"version":1, "required_methods":[method], "allowed_skips":{}}, fail_diag=True)
        proc, events, data = self.run_block("255", **kwargs)
        self.assertEqual(proc.returncode, 255)
        self.assertIn(UNKNOWN, proc.stderr)
        self.assertNotIn("private-fixture-secret", proc.stderr + proc.stdout)
        self.assertNotIn("/private/path", proc.stderr + proc.stdout)
        self.assertEqual(events.count("one instrumentation"), 1)
        self.assertEqual(json.loads(data["status.json"])["instrumentation_exit"], 255)
        # A host-only fixture retirement failure must not be mislabeled as an
        # interrupted instrumentation command.
        proc, events, data = self.run_block("0", finish=2, **kwargs)
        self.assertEqual(proc.returncode, 2)
        self.assertNotIn("Standard interrupted runner:", proc.stderr)
        self.assertEqual(json.loads(data["status.json"])["instrumentation_exit"], 0)

    def test_fixture_finish_failure_cannot_be_reported_pass(self):
        proc,events,data=self.run_block("0",finish=2)
        self.assertEqual(proc.returncode,2,proc.stdout+proc.stderr)
        status=json.loads(data["status.json"])
        self.assertEqual((status["instrumentation_exit"],status["hiwear_ime_host_exit"],
                          status["result"]),(0,2,"INFRA_FAILED"))
        self.assertFalse(status["evidence_valid"])
        self.assertNotIn("ordinary continuation",events)

    def test_optional_stage_failure_does_not_replace_original_error(self):
        proc,events,data=self.run_block("255",stage_fail=True)
        self.assertEqual(proc.returncode,255,proc.stdout+proc.stderr)
        self.assertNotIn("TRAPPED",proc.stdout)
        self.assertIn("read junit",events)
        self.assertNotIn("ordinary continuation",events)
        self.assertEqual(json.loads(data["status.json"])["instrumentation_exit"],255)

    def test_prepare_failure_fails_closed_before_any_instrumentation(self):
        proc,events,data=self.run_block("0",prepare=2)
        self.assertEqual(proc.returncode,2)
        self.assertEqual(events,["IME prepare "])
        self.assertNotIn("instrumentation.txt",data)
        self.assertNotIn("status.json",data)

    def test_success_still_runs_unchanged_ordinary_suite_evidence_path(self):
        proc,events,data=self.run_block("0")
        self.assertEqual(proc.returncode,0,proc.stdout+proc.stderr)
        self.assertEqual(events,["IME prepare ","one instrumentation","IME finish 0",
                                 "offline retired","ordinary continuation"])
        self.assertNotIn("status.json",data)
