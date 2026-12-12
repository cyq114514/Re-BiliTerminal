"""Regression for the same report/gate invoked by run-on-device.sh."""
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path


REPORTER = Path(__file__).with_name("make-report.py")
SMOKE = '<testcase classname="Smoke" name="launch"/>'
SPECIAL = '<testcase classname="Special" name="regression"/>'
SKIPPED = '<testcase classname="Special" name="regression"><skipped/></testcase>'


class ReportGateTest(unittest.TestCase):
    def run_report(self, xml, instrument_exit=0, extra=()):
        with tempfile.TemporaryDirectory() as directory:
            report = Path(directory)
            (report / "TEST-ui-smoke.xml").write_text(xml, encoding="utf-8")
            process = subprocess.run([
                sys.executable, str(REPORTER), "--report-dir", directory,
                "--device-id", "local", "--expect-class", "Smoke",
                "--expect-class", "Special", "--instrumentation-exit", str(instrument_exit), *extra,
            ], capture_output=True, text=True)
            self.assertTrue((report / "status.json").exists(), process.stderr)
            return process.returncode, json.loads((report / "status.json").read_text())

    @staticmethod
    def suite(*tests):
        return f'<testsuite tests="{len(tests)}">' + ''.join(tests) + '</testsuite>'

    def test_all_selected_classes_executed(self):
        code, status = self.run_report(self.suite(SMOKE, SPECIAL))
        self.assertEqual((code, status["result"]), (0, "PASS"))

    def test_missing_or_skipped_special_regression_is_not_pass(self):
        for rows in [(SMOKE,), (SMOKE, SKIPPED)]:
            with self.subTest(rows=rows):
                code, status = self.run_report(self.suite(*rows))
                self.assertEqual((code, status["result"]), (2, "INFRA_FAILED"))
                self.assertIn("Special", status["infra_reason"])

    def test_interrupted_runner_does_not_pass_with_partial_output(self):
        code, status = self.run_report(self.suite(SMOKE, SPECIAL), 124)
        self.assertEqual((code, status["result"]), (2, "INFRA_FAILED"))

    def test_failure_or_error_is_not_pass(self):
        for tag in ("failure", "error"):
            with self.subTest(tag=tag):
                error = f'<testcase classname="Special" name="regression"><{tag}/></testcase>'
                code, status = self.run_report(self.suite(SMOKE, error))
                self.assertEqual((code, status["result"]), (1, "FAIL"))

    def test_failed_launcher_does_not_pass(self):
        code, status = self.run_report(self.suite(SMOKE, SPECIAL), extra=("--cold-start-failed",))
        self.assertEqual((code, status["result"]), (1, "FAIL"))

    def test_bad_or_empty_xml_is_reported(self):
        for bad_xml in ("<testsuite", self.suite(), '<testsuites/>'):
            with self.subTest(bad_xml=bad_xml):
                code, status = self.run_report(bad_xml)
                self.assertEqual((code, status["result"]), (2, "INFRA_FAILED"))
