"""Regression for the same report/gate invoked by run-on-device.sh."""
import json
import os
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
    def run_report(self, xml, instrument_exit=0, extra=(), receipt=None, receipt_name="emulator-preflight-emulator-5554-attempt1.json", env_extra=None, extra_receipt=False, contradictory=None):
        with tempfile.TemporaryDirectory() as directory:
            report = Path(directory)
            if xml is not None:
                (report / "TEST-ui-smoke.xml").write_text(xml, encoding="utf-8")
            if receipt is not None:
                (report / receipt_name).write_text(json.dumps(receipt))
                if extra_receipt:
                    (report / "emulator-preflight-emulator-5556-attempt1.json").write_text(json.dumps(receipt))
            if contradictory:
                path=report/contradictory
                if contradictory in ("screenshots","logcat","diff"):
                    path.mkdir()
                else:
                    path.write_text("{}" if contradictory=="device-info.json" else "")
            env=dict(os.environ, GITHUB_RUN_ID="17", GITHUB_RUN_ATTEMPT="2",
                     CI_EXPECTED_SERIAL="emulator-5554", ANDROID_SERIAL="emulator-5554",
                     CI_EXPECTED_ABI="", UI_ARCH="", GITHUB_ACTIONS="", GITHUB_REPOSITORY="",
                     GITHUB_WORKFLOW_REF="", GITHUB_JOB="", UI_DEVICE_ID="", UI_ACCEPTANCE_RUN="")
            for key,value in (env_extra or {}).items():
                if value is None: env.pop(key,None)
                else: env[key]=value
            process = subprocess.run([
                sys.executable, str(REPORTER), "--report-dir", directory,
                "--device-id", "local", "--expect-class", "Smoke",
                "--expect-class", "Special", "--instrumentation-exit", str(instrument_exit), *extra,
            ], capture_output=True, text=True, env=env)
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
        receipt={"schema":1,"preflight_only":True,"preflight":"FAILURE","device_checks":"NOT_RUN",
                 "merge_authorized":False,"sha":"a"*40,"expected_api":"19","serial":"emulator-5554",
                 "run":"17","run_attempt":"2","preflight_attempt":"1","phase":"get-state",
                 "expected_abi":None,"observed_abi":None,"observed_api":None,"rc":1,
                 "retries":[{"attempt":1,"phase":"get-state","first_rc":1,"second_rc":1,
                             "first_signal":"error: device offline","reason":"ADB_OFFLINE"}],
                 "category":"INFRASTRUCTURE_TRANSPORT_CONFIRMED"}
        args=("--commit","a"*40,"--api","19")
        _,status=self.run_report(None,999,args,receipt)
        self.assertEqual((status["failure_classification"],status["device_execution"]),
                         ("INFRASTRUCTURE_TRANSPORT_CONFIRMED","NOT_RUN"))
        for bad in ({k:v for k,v in receipt.items() if k not in {"rc","retries","observed_api"}},
                    dict(receipt,observed_api="28",rc=0,retries=[]),dict(receipt,retries=[]),
                    dict(receipt,sha="b"*40),dict(receipt,preflight="READY_FOR_FENCE"),
                    dict(receipt,category="ARBITRARY_PRIVATE_MESSAGE"),dict(receipt,merge_authorized=True),
                    dict(receipt,run="16"),dict(receipt,run_attempt="1"),dict(receipt,serial="emulator-5556"),
                    dict(receipt,phase="packages"),dict(receipt,expected_api="21"),dict(receipt,preflight_attempt="2")):
            _,status=self.run_report(None,999,args,bad)
            self.assertEqual((status["failure_classification"],status["device_execution"]),
                             ("DEVICE_OR_EVIDENCE_UNVERIFIED","UNVERIFIED"))
        for opts in ({"receipt_name":"emulator-preflight-emulator-5556-attempt1.json"},
                     {"receipt_name":"emulator-preflight-emulator-5554-attempt2.json"},
                     {"extra_receipt":True},
                     {"env_extra":{"GITHUB_RUN_ID":""}},
                     {"env_extra":{"ANDROID_SERIAL":"emulator-5556"}},
                     {"env_extra":{"CI_EXPECTED_SERIAL":"","ANDROID_SERIAL":""}}):
            _,status=self.run_report(None,999,args,receipt,**opts)
            self.assertEqual(status["device_execution"],"UNVERIFIED")
        # Malformed or empty existing test artifacts still contradict NOT_RUN.
        for xml in ("<malformed", ""):
            code,status=self.run_report(xml,999,args,receipt)
            self.assertEqual((code,status["device_execution"]),(2,"UNVERIFIED"))
        for file in ("stages.txt","cold-start.txt","instrumentation.txt","device-info.json",
                     "screenshots","logcat","diff","method-contract.json"):
            code,status=self.run_report(None,999,args,receipt,contradictory=file)
            self.assertEqual((code,status["device_execution"]),(2,"UNVERIFIED"))
        code,status=self.run_report(None,999,args+("--cold-start-failed",),receipt)
        self.assertEqual((code,status["result"],status["failure_classification"],status["device_execution"]),
                         (1,"FAIL","DEVICE_ASSERTION_OR_TEST_ERROR","UNVERIFIED"))
        _,status=self.run_report(self.suite(SMOKE,'<testcase classname="Special" name="regression"><failure/></testcase>'),
                                 1,args,receipt)
        self.assertEqual(status["failure_classification"],"DEVICE_ASSERTION_OR_TEST_ERROR")
        self.assertEqual(status["result"],"FAIL")

    def test_standard_preflight_abi_receipt_uses_job_not_receipt(self):
        receipt={"schema":1,"preflight_only":True,"preflight":"FAILURE","device_checks":"NOT_RUN",
                 "merge_authorized":False,"sha":"a"*40,"expected_api":"26","serial":"emulator-5554",
                 "run":"17","run_attempt":"2","preflight_attempt":"1","phase":"abi",
                 "expected_abi":"x86","observed_abi":None,"observed_api":"26","rc":None,
                 "retries":[],"category":"DEVICE_IDENTITY"}
        args=("--commit","a"*40,"--api","26")
        standard={"GITHUB_ACTIONS":"true","GITHUB_REPOSITORY":"owner/repo",
                  "GITHUB_WORKFLOW_REF":"owner/repo/.github/workflows/ci.yml@refs/pull/42/merge",
                  "GITHUB_JOB":"ui-smoke","UI_DEVICE_ID":"small-phone","CI_EXPECTED_ABI":"x86","UI_ARCH":"x86"}
        after_root=dict(receipt,phase="after-root-abi",observed_abi="x86")
        transport=dict(receipt,phase="get-state",category="INFRASTRUCTURE_TRANSPORT_CONFIRMED",
                       observed_api=None,rc=1,retries=[{"attempt":1,"phase":"get-state","first_rc":1,
                       "second_rc":1,"first_signal":"error: device offline","reason":"ADB_OFFLINE"}])
        for proof in (receipt,after_root,transport):
            with self.subTest(phase=proof["phase"]):
                code,status=self.run_report(None,999,args,proof,env_extra=standard)
                self.assertEqual((code,status["result"],status["failure_classification"],status["device_execution"]),
                                 (2,"INFRA_FAILED",proof["category"],"NOT_RUN"))
                self.assertIs(status["automatic_test_retry"],False)
        old_null=dict(receipt,phase="packages",category="DEVICE_NOT_CLEAN",expected_abi=None)
        for proof in (old_null,dict(receipt,expected_abi="x86_64"),
                      dict(receipt,expected_abi="arm64-v8a"),dict(receipt,observed_abi="x86_64"),
                      dict(after_root,observed_abi="arm64-v8a"),dict(receipt,sha="b"*40),
                      dict(receipt,serial="emulator-5556")):
            with self.subTest(proof=proof):
                code,status=self.run_report(None,999,args,proof,env_extra=standard)
                self.assertEqual((code,status["failure_classification"],status["device_execution"]),
                                 (2,"DEVICE_OR_EVIDENCE_UNVERIFIED","UNVERIFIED"))
        for env,proof in ((dict(standard,CI_EXPECTED_ABI=""),old_null),
                          (dict(standard,CI_EXPECTED_ABI=""),receipt),
                          (dict(standard,CI_EXPECTED_ABI="X86"),receipt),
                          (dict(standard,CI_EXPECTED_ABI="x86 "),receipt),
                          (dict(standard,UI_ARCH=""),receipt),
                          (dict(standard,UI_ARCH="x86_64"),receipt),
                          (dict(standard,CI_EXPECTED_ABI="x86_64"),dict(receipt,expected_abi="x86_64")),
                          (dict(standard,CI_EXPECTED_ABI="",GITHUB_WORKFLOW_REF=""),old_null),
                          (dict(standard,CI_EXPECTED_ABI="",UI_ACCEPTANCE_RUN="true"),old_null),
                          (dict(standard,GITHUB_WORKFLOW_REF=""),receipt),
                          (dict(standard,GITHUB_WORKFLOW_REF="",UI_ARCH=""),receipt),
                          (dict(standard,GITHUB_WORKFLOW_REF="owner/repo/.github/workflows/legacy-resource-compat.yml@refs/pull/42/merge"),receipt),
                          (dict(standard,GITHUB_REPOSITORY="other/repo"),receipt),
                          (dict(standard,GITHUB_JOB=""),receipt),
                          (dict(standard,GITHUB_JOB="cache-pilot"),receipt),
                          (dict(standard,UI_DEVICE_ID=""),receipt)):
            with self.subTest(env=env):
                code,status=self.run_report(None,999,args,proof,env_extra=env)
                self.assertEqual((code,status["failure_classification"],status["device_execution"]),
                                 (2,"DEVICE_OR_EVIDENCE_UNVERIFIED","UNVERIFIED"))

    def test_existing_unwired_watch_acceptance_retains_null_receipt_only(self):
        receipt={"schema":1,"preflight_only":True,"preflight":"FAILURE","device_checks":"NOT_RUN",
                 "merge_authorized":False,"sha":"a"*40,"expected_api":"19","serial":"emulator-5590",
                 "run":"17","run_attempt":"2","preflight_attempt":"1","phase":"packages",
                 "expected_abi":None,"observed_abi":None,"observed_api":"19","rc":None,
                 "retries":[],"category":"DEVICE_NOT_CLEAN"}
        args=("--commit","a"*40,"--api","19")
        legacy={"GITHUB_ACTIONS":"true","GITHUB_REPOSITORY":"owner/repo",
                "GITHUB_WORKFLOW_REF":"owner/repo/.github/workflows/watch-acceptance.yml@refs/pull/42/merge",
                "GITHUB_JOB":"device","UI_DEVICE_ID":"kitkat-phone",
                "UI_ACCEPTANCE_RUN":"true","CI_EXPECTED_SERIAL":"emulator-5590",
                "ANDROID_SERIAL":"emulator-5590","UI_ARCH":"x86","CI_EXPECTED_ABI":""}
        name="emulator-preflight-emulator-5590-attempt1.json"
        for configured in ("",None):
            with self.subTest(configured=configured):
                code,status=self.run_report(None,999,args,receipt,receipt_name=name,
                                            env_extra=dict(legacy,CI_EXPECTED_ABI=configured))
                self.assertEqual((code,status["failure_classification"],status["device_execution"]),
                                 (2,"DEVICE_NOT_CLEAN","NOT_RUN"))
        for abi in ("x86","x86_64","arm64-v8a"):
            with self.subTest(unexpected_configured_abi=abi):
                proof=dict(receipt,expected_abi=abi,observed_abi=abi)
                env=dict(legacy,CI_EXPECTED_ABI=abi,UI_ARCH=abi)
                code,status=self.run_report(None,999,args,proof,receipt_name=name,env_extra=env)
                self.assertEqual((code,status["failure_classification"],status["device_execution"]),
                                 (2,"DEVICE_OR_EVIDENCE_UNVERIFIED","UNVERIFIED"))
        for env,proof in ((legacy,dict(receipt,expected_abi="x86",observed_abi="x86")),
                          (dict(legacy,UI_ACCEPTANCE_RUN="false"),receipt),
                          (dict(legacy,GITHUB_JOB=""),receipt),
                          (dict(legacy,GITHUB_WORKFLOW_REF=""),receipt),
                          (dict(legacy,GITHUB_WORKFLOW_REF="owner/repo/.github/workflows/ci.yml@refs/pull/42/merge"),receipt)):
            code,status=self.run_report(None,999,args,proof,receipt_name=name,env_extra=env)
            self.assertEqual((code,status["failure_classification"],status["device_execution"]),
                             (2,"DEVICE_OR_EVIDENCE_UNVERIFIED","UNVERIFIED"))

    def test_local_explicit_abi_binding_still_matches_current_receipt(self):
        receipt={"schema":1,"preflight_only":True,"preflight":"FAILURE","device_checks":"NOT_RUN",
                 "merge_authorized":False,"sha":"a"*40,"expected_api":"26","serial":"emulator-5554",
                 "run":"17","run_attempt":"2","preflight_attempt":"1","phase":"packages",
                 "expected_abi":"x86","observed_abi":"x86","observed_api":"26","rc":None,
                 "retries":[],"category":"DEVICE_NOT_CLEAN"}
        code,status=self.run_report(None,999,("--commit","a"*40,"--api","26"),receipt,
                                    env_extra={"CI_EXPECTED_ABI":"x86","UI_ARCH":"x86"})
        self.assertEqual((code,status["failure_classification"],status["device_execution"]),
                         (2,"DEVICE_NOT_CLEAN","NOT_RUN"))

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
