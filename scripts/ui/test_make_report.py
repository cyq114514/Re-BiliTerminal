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
    def run_report(self, xml, instrument_exit=0, extra=(), receipt=None):
        with tempfile.TemporaryDirectory() as directory:
            report = Path(directory)
            if xml is not None:
                (report / "TEST-ui-smoke.xml").write_text(xml, encoding="utf-8")
            if receipt is not None:
                (report / "emulator-preflight-emulator-5554-attempt1.json").write_text(json.dumps(receipt))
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

    def test_unverified_result_is_not_proven_infrastructure_or_retried(self):
        code,status=self.run_report(self.suite(SMOKE, SPECIAL),124)
        self.assertEqual(status["failure_classification"],"DEVICE_OR_EVIDENCE_UNVERIFIED")
        self.assertEqual(status["device_execution"],"UNVERIFIED")
        self.assertIs(status["automatic_test_retry"],False)

    def test_matching_preflight_receipt_is_not_run_wrong_subject_stays_unknown(self):
        receipt={"schema":1,"preflight":"FAILURE","device_checks":"NOT_RUN",
                 "merge_authorized":False,"sha":"a"*40,"expected_api":"19",
                 "category":"INFRASTRUCTURE_TRANSPORT_CONFIRMED"}
        args=("--commit","a"*40,"--api","19")
        _,status=self.run_report(None,999,args,receipt)
        self.assertEqual((status["failure_classification"],status["device_execution"]),
                         ("INFRASTRUCTURE_TRANSPORT_CONFIRMED","NOT_RUN"))
        for bad in (dict(receipt,sha="b"*40),dict(receipt,preflight="READY_FOR_FENCE"),
                    dict(receipt,category="ARBITRARY_PRIVATE_MESSAGE"),dict(receipt,merge_authorized=True)):
            _,status=self.run_report(None,999,args,bad)
            self.assertEqual((status["failure_classification"],status["device_execution"]),
                             ("DEVICE_OR_EVIDENCE_UNVERIFIED","UNVERIFIED"))
        _,status=self.run_report(self.suite(SMOKE,'<testcase classname="Special" name="regression"><failure/></testcase>'),
                                 1,args,receipt)
        self.assertEqual(status["failure_classification"],"DEVICE_ASSERTION_OR_TEST_ERROR")
        self.assertEqual(status["result"],"FAIL")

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
