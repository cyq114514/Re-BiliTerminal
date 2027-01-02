"""Source-bound, red-only observations on complete original raw status blocks."""
import json
from pathlib import Path
import tempfile
import unittest

import interrupted_runner_summary as evidence

def block(name,index,count,code):
    cls,method=name.split("#")
    # AndroidJUnitRunner's actual -r status fields. Stream/stack contents are
    # opaque and receipt-only blocks do not count as test progress.
    return (f"INSTRUMENTATION_STATUS: class={cls}\r\n"
            f"INSTRUMENTATION_STATUS: current={index}\r\n"
            "INSTRUMENTATION_STATUS: id=AndroidJUnitRunner\r\n"
            f"INSTRUMENTATION_STATUS: numtests={count}\r\n"
            "INSTRUMENTATION_STATUS: stream=\r\n"
            f"INSTRUMENTATION_STATUS: test={method}\r\n"
            f"INSTRUMENTATION_STATUS_CODE: {code}\r\n").encode("ascii")




PREFIX = "com.RobinNotBad.BiliClient.ui."
FIRST = PREFIX + "UiSmokeTest#rotationSmoke"
SECOND = PREFIX + "ToyCookieDeviceTest#firstPageLoadsAfterCookieSyncAndLogoutClearsIt"
METHODS = {FIRST, SECOND}
SENSITIVE = b"Cookie=private-fixture-secret /data/local/private/path"
CRASH = b"INSTRUMENTATION_RESULT: shortMsg=Process crashed.\r\nINSTRUMENTATION_CODE: 0\r\n"
ADB = b"adb: device 'emulator-5554' not found\r\n"


class Transcript(unittest.TestCase):
    def start(self, name=FIRST, pos=1):
        return block(name, pos, len(METHODS), 1)

    def finish(self, name=FIRST, pos=1, code=0):
        return block(name, pos, len(METHODS), code)

    def check(self, raw, method="NONE", status="UNKNOWN", terminal="NONE_REPORTED"):
        result = evidence.summary(raw, METHODS)
        self.assertEqual(result, f"Standard interrupted runner: cause=UNKNOWN last={method} status={status} terminal={terminal}")
        self.assertNotIn(SENSITIVE.decode(), result)

    def test_last_complete_status_break_before_next_method(self):
        self.check(self.start(), FIRST, "STARTED")
        self.check(self.start() + self.finish(), FIRST, "END_REPORTED")
        self.check(self.start() + self.finish() + self.start(SECOND, 2), SECOND, "STARTED")
        raw = self.start() + b"INSTRUMENTATION_STATUS: stream=" + SENSITIVE + b"\nINSTRUMENTATION_STATUS_CODE: 2\n"
        self.check(raw, FIRST, "STARTED")

    def test_exact_terminal_signatures_never_classify_cause(self):
        self.check(self.start() + CRASH, FIRST, "STARTED", "PROCESS_CRASH_SIGNATURE")
        self.check(self.start() + b"INSTRUMENTATION_STATUS: stream=" + SENSITIVE + b"\nINSTRUMENTATION_STATUS_CODE: 2\n" + CRASH,
                   FIRST, "STARTED", "PROCESS_CRASH_SIGNATURE")
        self.check(self.start() + ADB, FIRST, "STARTED", "ADB_MISSING_SIGNATURE")
        self.check(ADB, terminal="ADB_MISSING_SIGNATURE")
        self.check(self.start() + b"adb: error: closed\n", FIRST, "STARTED", "ADB_CLOSED_SIGNATURE")
        end = b"INSTRUMENTATION_RESULT: stream=\nTime: 2\nINSTRUMENTATION_CODE: -1\n"
        self.check(self.start() + self.finish() + self.start(SECOND, 2) + self.finish(SECOND, 2) + end,
                   SECOND, "END_REPORTED", "RUNNER_END_REPORTED")

    def test_prior_product_failure_and_assumption_are_not_passes(self):
        fail = self.finish(code=-2).replace(b"INSTRUMENTATION_STATUS: stream=", b"INSTRUMENTATION_STATUS: stack=" + SENSITIVE + b"\nINSTRUMENTATION_STATUS: stream=")
        self.check(self.start() + fail, FIRST, "FAILURE_REPORTED")
        self.check(self.start() + self.finish(code=-1), FIRST, "ERROR_REPORTED")
        self.check(self.start() + self.finish(code=-4), FIRST, "ASSUMPTION_REPORTED")
        self.check(self.start() + fail + self.start(SECOND, 2), SECOND, "STARTED")
    def test_invalid_protocol_never_emits_partial_attribution(self):
        start = self.start()
        bad = (
            b"", b"Cookie=private-fixture-secret", start[:-1], start + b"INSTRUMENTATION_STATUS: class=partial\n",
            start + self.start(), start + self.finish(SECOND), start + self.finish(pos=2),
            start.replace(b"numtests=2", b"numtests=3"), start.replace(b"id=AndroidJUnitRunner", b"id=other"),
            start.replace(b"current=1", b"current=01"), start.replace(b"STATUS_CODE: 1", b"STATUS_CODE: 01"),
            start.replace(b"test=rotationSmoke", b"test=UnlistedSecret"),
            start + self.finish() + self.start(), start + self.finish() + self.start(SECOND, 1),
            start + b"INSTRUMENTATION_STATUS: class=duplicate\nINSTRUMENTATION_STATUS: class=duplicate\n",
            start + b"INSTRUMENTATION_CODE: -1\n", start + b"INSTRUMENTATION_CODE: 0\n",
            start + b"INSTRUMENTATION_RESULT: stream=\nINSTRUMENTATION_CODE: -1\n",
            start + CRASH + CRASH, start + CRASH + ADB, start + ADB + CRASH,
            start + CRASH + self.finish(), start + ADB + b"forged trailing output\n",
            start + b"INSTRUMENTATION_RESULT: shortMsg=Process crashed.\n",
            start + b"INSTRUMENTATION_RESULT: shortMsg=Process crashed.\nINSTRUMENTATION_RESULT: shortMsg=Process crashed.\nINSTRUMENTATION_CODE: 0\n",
            start + b"INSTRUMENTATION_RESULT: shortMsg=Process crashed. extra\nINSTRUMENTATION_CODE: 0\n",
            start + b"INSTRUMENTATION_RESULT: longMsg=" + SENSITIVE + b"\n" + CRASH,
            start + b"INSTRUMENTATION_STATUS: stream=\n" + ADB + b"INSTRUMENTATION_STATUS_CODE: 2\n",
            start + b"INSTRUMENTATION_STATUS: stream=\n" + CRASH,
            start + b"adb: device 'emulator-5556' not found\n", start + b"INSTRUMENTATION_FAILED: " + SENSITIVE + b"\n",
            start + b"\0\n", start + b"\rbroken\n", start + b"x" * 65537 + b"\n",
        )
        for i, raw in enumerate(bad):
            with self.subTest(case=i):
                self.assertEqual(evidence.summary(raw, METHODS), evidence.UNKNOWN)

    def test_opaque_payload_never_becomes_a_diagnostic_label(self):
        opaque = b"INSTRUMENTATION_STATUS: stream=" + SENSITIVE + b"\nmessage says INSTRUMENTATION_CODE: 0\nINSTRUMENTATION_STATUS_CODE: 2\n"
        self.check(self.start() + opaque, FIRST, "STARTED")


class EntryPoint(unittest.TestCase):
    def test_foreground_is_bounded_unambiguous_and_redacted(self):
        app = b"mResumedActivity: ActivityRecord{ab1 u0 com.RobinNotBad.BiliClient.re.test/.Main t1}\n"
        other = b"topResumedActivity=ActivityRecord{a u0 private/Secret t2}\n"
        self.assertEqual(evidence.foreground(app), "APP")
        self.assertEqual(evidence.foreground(other), "OTHER")
        for sample in (b"", app[:-1], app + other, b"x" * evidence.LIMIT + app):
            self.assertEqual(evidence.foreground(sample), "UNKNOWN")


    def test_checked_in_source_inventory_and_incomplete_xml(self):
        cls, name = SECOND.split("#")
        with tempfile.TemporaryDirectory() as td:
            root = Path(td)
            manifest, xml, trace = (root / n for n in ("policy.json", "report.xml", "trace.txt"))
            manifest.write_text(json.dumps({"version":1, "required_methods":[SECOND], "allowed_skips":{}}))
            trace.write_bytes(block(SECOND, 1, 1, 1) + CRASH)
            self.assertIn(f"last={SECOND} status=STARTED terminal=PROCESS_CRASH_SIGNATURE",
                          evidence.observe(trace, xml, manifest, cls))
            xml.write_text('<testsuites><testsuite name="ui-smoke" tests="1"><testcase classname="' + cls + '" name="' + name + '"/></testsuite></testsuites>')
            self.assertIsNone(evidence.observe(trace, xml, manifest, cls))
            xml.write_text('<truncated')
            self.assertIn(f"last={SECOND}", evidence.observe(trace, xml, manifest, cls))
            trace.unlink()
            self.assertEqual(evidence.observe(trace, xml, manifest, cls), evidence.UNKNOWN)
            trace.symlink_to(manifest)
            self.assertEqual(evidence.observe(trace, xml, manifest, cls), evidence.UNKNOWN)
            trace.unlink()
            trace.write_bytes(block(SECOND, 1, 1, 1) + CRASH)
            for bad in (
                '{"version":1,"version":1,"required_methods":["' + SECOND + '"],"allowed_skips":{}}',
                json.dumps({"version":True, "required_methods":[SECOND], "allowed_skips":{}}),
                json.dumps({"version":1, "required_methods":[SECOND, SECOND], "allowed_skips":{}}),
                json.dumps({"version":1, "required_methods":[SECOND], "allowed_skips":{SECOND:"bad overlap"}}),
                json.dumps({"version":1, "required_methods":[FIRST], "allowed_skips":{}}),
            ):
                manifest.write_text(bad)
                with self.assertRaises(ValueError):
                    evidence.inventory(cls, manifest)
                self.assertEqual(evidence.observe(trace, xml, manifest, cls), evidence.UNKNOWN)
            self.assertEqual(evidence.observe(trace, xml, manifest, "unselected." + cls), evidence.UNKNOWN)


if __name__ == "__main__":
    unittest.main()
