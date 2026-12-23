"""Exercise both shipped commands with offline fixtures representative of Gradle and UiReportListener."""
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPTS = Path(__file__).resolve().parents[1]
PASS = '<testcase classname="watch.Controls" name="tap" time=".05"/>'
SKIP = '<testcase classname="watch.Controls" name="rotate"><skipped/></testcase>'
FAIL = '<testcase classname="watch.Audio" name="gain"><failure message="wrong gain"/></testcase>'
SKIP_ID = "watch.Controls#rotate"
TAP_ID = "watch.Controls#tap"


def suite(*cases, **attrib):
    attrs = {"tests": len(cases), **attrib}
    return "<testsuite " + " ".join(f'{k}="{v}"' for k,v in attrs.items()) + ">" + "".join(cases) + "</testsuite>"


class JunitEvidenceCLI(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)

    def call(self, kind, xml, *args, additional=None):
        for f in self.root.glob("TEST-*.xml"):
            f.unlink()
        primary = self.root / "TEST-ui-smoke.xml"
        if xml is not None:
            primary.write_text(xml, encoding="utf-8")
        if additional is not None:
            (self.root / "TEST-other.xml").write_text(additional, encoding="utf-8")
        cmd = ([str(SCRIPTS / "summarize-tests.py"), str(self.root)] if kind == "jvm" else
               [str(SCRIPTS / "ui/make-report.py"), "--report-dir", str(self.root), "--device-id", "test"])
        env = {"PYTHONDONTWRITEBYTECODE": "1", "GITHUB_STEP_SUMMARY": str(self.root / "summary.md")}
        proc = subprocess.run([sys.executable, *cmd, *map(str,args)], capture_output=True,
                              text=True, env=env, check=False)
        if kind == "ui":
            payload = json.loads((self.root / "status.json").read_text())
            result = payload["result"]
            if result == "PASS":
                self.assertGreater(payload["executed"], 0)
        else:
            result = next((v.removeprefix("## JVM 单元测试：") for v in proc.stdout.splitlines()
                           if v.startswith("## JVM 单元测试：")), None)
        self.assertIsNotNone(result, proc.stderr)
        return proc.returncode, result

    def contract(self, methods=(), skips=None, raw=None):
        path = self.root / "required.json"
        path.write_text(raw if raw is not None else json.dumps(
            {"version": 1, "required_methods": list(methods), "allowed_skips": skips or {}}))
        return path

    def test_recursive_read_of_actual_producer_shapes(self):
        wrapped = '<testsuites tests="1" failures="0"><testsuite name="UI" tests="1" failures="0" errors="0" skipped="0" time=".1">' + PASS + '</testsuite></testsuites>'
        for kind in ("jvm", "ui"):
            for xml in (wrapped, suite(PASS,name="watch.Controls",skipped=0,time=".1")):
                with self.subTest(kind=kind, xml=xml):
                    self.assertEqual(self.call(kind, xml, "--contract", self.contract([TAP_ID])), (0,"PASS"))

    def test_later_nested_failure_and_error_not_shadowed_by_first_good_suite(self):
        for kind in ("jvm","ui"):
            for row in (FAIL, FAIL.replace("failure","error")):
                xml = "<testsuites>" + suite(PASS) + "<testsuite>" + suite(row) + "</testsuite></testsuites>"
                with self.subTest(kind=kind, row=row):
                    self.assertEqual(self.call(kind, xml, "--required"), (1,"FAIL"))
                    self.assertEqual(self.call(kind, xml), (int(kind == "ui"),"FAIL"))

    def test_no_false_green_for_empty_invalid_partial_duplicate_or_all_skipped(self):
        for kind in ("jvm","ui"):
            for xml in (None, "<bad", "<bad/>", "<testsuites/>", suite(), suite(SKIP),
                        suite(PASS, tests=2), suite(PASS, errors=1),
                        suite(PASS, skipped=1), suite(PASS, PASS),
                        suite('<testcase classname="a" name="m" status="notrun"/>'),
                        suite('<testcase classname="a"/>'), suite('<testcase name="m"/>'),
                        suite('<testcase classname="a" name="m"><skipped/><error/></testcase>'),
                        '<testsuites tests="2">' + suite(PASS) + '</testsuites>'):
                with self.subTest(kind=kind, xml=xml):
                    code, result = self.call(kind, xml)
                    self.assertEqual(code, 2)
                    self.assertNotEqual(result, "PASS")
        for extra in ("<broken", suite(PASS)):
            self.assertEqual(self.call("jvm", suite(PASS), additional=extra)[0], 2)

    def test_failed_named_method_is_a_failed_gate_even_without_required_flag(self):
        self.assertEqual(self.call("jvm", suite(FAIL), "--expect-method", "watch.Audio#gain"), (1, "FAIL"))

    def test_unsupported_or_incomplete_explicit_status_never_counts_as_pass(self):
        for kind in ("jvm", "ui"):
            for status in ("failed", "notexecuted", "made-up", "error", "disabled", "run", "", "  "):
                case = f'<testcase classname="watch.Controls" name="tap" status="{status}"/>'
                with self.subTest(kind=kind, status=status):
                    code, result = self.call(kind, suite(case), "--expect-method", TAP_ID)
                    self.assertEqual(code, 2)
                    self.assertNotEqual(result, "PASS")

    def test_conflicting_status_is_invalid_even_with_an_outcome_or_allowed_skip(self):
        contract = self.contract([TAP_ID], {SKIP_ID: "rotation not applicable"})
        for kind in ("jvm", "ui"):
            for status, tag in (("passed", "failure"), ("passed", "skipped"), ("failed", "error"),
                                ("error", "failure"), ("ignored", "error"), ("made-up", "skipped")):
                extra = f'<testcase classname="watch.Controls" name="rotate" status="{status}"><{tag}/></testcase>'
                with self.subTest(kind=kind, status=status, tag=tag):
                    self.assertEqual(self.call(kind, suite(PASS, extra), "--contract", contract)[0], 2)

    def test_explicit_status_agrees_with_standard_outcome_and_skip_contract_still_applies(self):
        for kind in ("jvm", "ui"):
            passed = PASS.replace('time=".05"', 'time=".05" status="Passed"')
            for status in ("skipped", "disabled", "ignored", "notrun", "notexecuted"):
                skip = SKIP.replace('name="rotate"', f'name="rotate" status="{status}"')
                with self.subTest(kind=kind, status=status):
                    contract = self.contract([TAP_ID], {SKIP_ID: "rotation not applicable"})
                    self.assertEqual(self.call(kind, suite(passed, skip), "--contract", contract), (0, "PASS"))
                    self.assertEqual(self.call(kind, suite(passed, skip), "--required")[0], 2)
            for status, tag in (("failed", "failure"), ("ERROR", "error")):
                failed = f'<testcase classname="watch.Controls" name="tap" status="{status}"><{tag}/></testcase>'
                self.assertEqual(self.call(kind, suite(failed), "--required"), (1, "FAIL"))

    def test_unknown_counts_are_distinct_from_observed_skips(self):
        self.call("ui", "<truncated")
        status = json.loads((self.root / "status.json").read_text())
        self.assertFalse(status["counts_known"])
        self.assertFalse(status["evidence_valid"])
        self.assertIn("未知", (self.root / "job-summary.md").read_text())
        self.call("ui", suite(SKIP))
        status = json.loads((self.root / "status.json").read_text())
        self.assertTrue(status["counts_known"])
        self.assertFalse(status["evidence_valid"])
        self.assertEqual((status["tests"], status["skipped"], status["executed"]), (1, 1, 0))
        self.call("jvm", "<truncated")
        self.assertIn("未知", (self.root / "summary.md").read_text())

    def test_expected_method_in_class_must_actually_run(self):
        for kind in ("jvm","ui"):
            for xml in (suite(PASS), suite(PASS,SKIP)):
                with self.subTest(kind=kind, xml=xml):
                    self.assertEqual(self.call(kind, xml, "--expect-method",SKIP_ID)[0], 2)

    def test_exact_allowed_skip_is_optional_and_does_not_waive_other_methods(self):
        for kind in ("jvm","ui"):
            with self.subTest(kind=kind):
                doc = self.contract([TAP_ID],{SKIP_ID:"Only the physical phone orientation lane rotates."})
                self.assertEqual(self.call(kind,suite(PASS,SKIP),"--contract",doc),(0,"PASS"))
                self.assertEqual(self.call(kind,suite(PASS),"--contract",doc),(0,"PASS"))
                self.assertEqual(self.call(kind,suite(PASS,SKIP),"--required")[0],2)
                self.assertEqual(self.call(kind,suite(PASS,SKIP.replace('name="rotate"','name="other"')),
                                           "--contract",doc)[0],2)
                self.assertEqual(self.call(kind,suite(SKIP),"--contract",self.contract([],{SKIP_ID:"device"}))[0],2)

    def test_invalid_contract_is_never_ignored(self):
        for raw in ('{"version":1,"version":1,"required_methods":[],"allowed_skips":{}}',
                    '{"version":1,"required_methods":[],"allowed_skips":{"watch.Controls#rotate":""}}',
                    '{"version":1,"required_methods":["Bad"],"allowed_skips":{}}',
                    '{"version":1,"required_methods":[]}', '{}', '['):
            self.assertEqual(self.call("ui",suite(PASS),"--contract",self.contract(raw=raw))[0],2)
        self.assertEqual(self.call("jvm",suite(PASS),"--contract",self.contract(
            [TAP_ID],{TAP_ID:"must not overlap"}))[0],2)
        self.assertEqual(self.call("jvm",suite(PASS),"--contract",self.root / "missing.json")[0],2)


if __name__ == "__main__":
    unittest.main()
