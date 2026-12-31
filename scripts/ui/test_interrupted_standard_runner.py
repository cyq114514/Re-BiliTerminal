"""Run the actual Standard instrumentation/failed-evidence shell block."""
import json
import os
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
  shell:am:instrument)
    echo "one instrumentation" >> "$EVENTS"
    echo "original synthetic runner output"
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
TEST_CSV=Smoke
TEST_ARGS=()
EXPECTED_ARGS=(--expect-class Smoke)
COLD_START_ARGS=()
TEST_PKG=fixture
PKG=fixture
UI_DEVICE_ID="${UI_DEVICE_ID:-sample}"
UI_LABEL=sample
UI_API=30
OFFLINE_CAPTURE_ENABLED=true
OFFLINE_PATH_EXIT=0
offline_log_finish() {
    printf '{"result":"FAIL"}\n' > "$1"
    echo "offline retired" >> "$EVENTS"
    return 1
}
# Exercise the real shell timeout or signal, but shorten only the synthetic
# instrument process's timeout (1650s standard / 2100s round-watch).
timeout() {
    if [[ "$1" == 1650 || "$1" == 2100 ]]; then
        echo "$1" >> "$TIMEOUT_LOG"
    fi
    if [[ ( "$1" == 1650 || "$1" == 2100 ) && "$MODE" == timeout ]]; then
        shift; command timeout .15 "$@"
    else
        command timeout "$@"
    fi
}
python3() {
    if [[ "${1:-}" == -B && "${2:-}" == scripts/ui/hiwear_fixture_ime_host.py ]]; then
        echo "IME $3 ${5:-}" >> "$EVENTS"
        if [[ "$3" == prepare ]]; then return "$PREPARE"; fi
        return "$FINISH"
    fi
    command python3 "$@"
}
'''

class InterruptedStandardRunnerTest(unittest.TestCase):
    def run_block(self, mode, finish=0, prepare=0, missing=False, stage_fail=False, device_id="sample"):
        # Use exactly the live script block, including its original ERR trap
        # semantics and actual reporter. No Android call escapes our fake adb.
        text = RUNNER.read_text()
        start = text.index("HIWEAR_IME_HOST_EXIT=0\n")
        end = text.index('\nstage "pull screenshots / reports / logcat"', start)
        block = PREFIX + text[start:end] + '\necho "ordinary continuation" >> "$EVENTS"\n'
        with tempfile.TemporaryDirectory() as td:
            tmp = Path(td)
            adb = tmp / "adb"
            adb.write_text(FAKE_ADB); adb.chmod(0o700)
            report = tmp / "report"; report.mkdir()
            (report / "screenshots").mkdir(); (report / "logcat").mkdir()
            events = tmp / "events"; events.touch()
            timeout_log = tmp / "timeout.log"; timeout_log.touch()
            env = dict(os.environ,PATH=str(tmp)+os.pathsep+os.environ["PATH"],
                REPORT=str(report), EVENTS=str(events), TIMEOUT_LOG=str(timeout_log),
                UI_DEVICE_ID=device_id, MODE=str(mode),
                PREPARE=str(prepare), FINISH=str(finish),
                MISSING_XML=str(missing).lower(),STAGE_FAIL=str(stage_fail).lower(),TEST_XML=XML)
            env.pop("UI_INSTRUMENT_TIMEOUT", None)
            proc = subprocess.run(["bash","-c",block],cwd=ROOT,
                env=env,
                timeout=15,capture_output=True,text=True)
            data = {p.relative_to(report).as_posix():p.read_text(errors="replace")
                    for p in report.rglob("*") if p.is_file()}
            data["_timeout_log"] = timeout_log.read_text().splitlines()
            return proc,events.read_text().splitlines(),data

    def test_failed_instrumentation_retains_raw_status_and_attempts_evidence_once(self):
        for mode,expected in (("255",255),("timeout",124),("signal",143),("1",1)):
            with self.subTest(mode=mode):
                proc,events,data = self.run_block(mode, finish=2)
                self.assertEqual(proc.returncode,expected,proc.stdout+proc.stderr)
                self.assertNotIn("TRAPPED",proc.stdout)
                self.assertEqual(events.count("one instrumentation"),1)
                self.assertIn(f"IME finish {expected}",events)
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

    def test_partial_xml_is_not_promoted_by_failed_read_or_fallback(self):
        proc,events,data=self.run_block("255",missing=True)
        self.assertEqual(proc.returncode,255,proc.stdout+proc.stderr)
        self.assertIn("fallback read junit",events)
        self.assertEqual(data["ui-report/TEST-ui-smoke.xml"],"<truncated")
        status=json.loads(data["status.json"])
        self.assertFalse(status["counts_known"])
        self.assertFalse(status["evidence_valid"])
        self.assertEqual(status["instrumentation_exit"],255)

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
        self.assertEqual(data["_timeout_log"],["1650"])
        self.assertNotIn("status.json",data)

    def test_round_watch_uses_extended_instrument_timeout(self):
        proc,events,data=self.run_block("0",device_id="round-watch")
        self.assertEqual(proc.returncode,0,proc.stdout+proc.stderr)
        self.assertEqual(data["_timeout_log"],["2100"])
        proc_t,events_t,data_t=self.run_block("timeout",finish=2,device_id="round-watch")
        self.assertEqual(proc_t.returncode,124,proc_t.stdout+proc_t.stderr)
        self.assertEqual(data_t["_timeout_log"],["2100"])
        self.assertEqual(json.loads(data_t["status.json"])["instrumentation_exit"],124)
