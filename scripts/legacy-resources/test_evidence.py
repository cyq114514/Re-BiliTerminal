import tempfile
import unittest
from pathlib import Path
from evidence import screenshot, subject, verify_result


class LegacyEvidence(unittest.TestCase):
    @staticmethod
    def transcript(suite="codename", api="19", scale="100"):
        frames = "".join("INSTRUMENTATION_STATUS: stream=\nCODENAME codename-" + scale + " captured " + page +
                         "\n\nINSTRUMENTATION_STATUS_CODE: 0\n" for page in ["about", "page", "page-bottom"])
        return (frames if suite == "codename" else "") + "INSTRUMENTATION_RESULT: stream=PASS " + suite.replace("-", " ") + \
               " SDK " + api + "\nINSTRUMENTATION_CODE: -1\n"

    def test_receipts(self):
        for api in ("19", "21", "28"):
            for suite, scale in (("legacy-resources", "100"), ("codename", "100"), ("codename", "180"), ("menu-glyphs", "180")):
                with self.subTest(api=api, suite=suite, scale=scale):
                    verify_result(self.transcript(suite, api, scale), api, suite, scale)

    def test_notification_receipt_requires_every_stage(self):
        from test_notification_evidence import module
        good = "".join("INSTRUMENTATION_STATUS: stream=NOTIFY_STAGE " + stage
                       + "\nINSTRUMENTATION_STATUS_CODE: 0\n" for stage in module.STAGES)
        good += "INSTRUMENTATION_RESULT: stream=PASS notifications SDK 19\nINSTRUMENTATION_CODE: -1\n"
        verify_result(good, "19", "notifications", "100")
        for bad in (good.replace("NOTIFY_STAGE growth", "NOTIFY_STAGE decrease"),
                    good.replace("NOTIFY_STAGE logout", "NOTIFY_STAGE unexpected"),
                    good.replace("INSTRUMENTATION_CODE: -1", "INSTRUMENTATION_CODE: 0")):
            with self.assertRaises(ValueError):
                verify_result(bad, "19", "notifications", "100")

    def test_reject_incomplete_or_conflicting_results(self):
        good = self.transcript()
        for bad in ("", good.replace("SDK 19", "SDK 21"), good.replace("stream=PASS", "stream=FAIL"),
                    good.replace("INSTRUMENTATION_CODE: -1", ""), good.replace("CODE: -1", "CODE: 0"),
                    good + "INSTRUMENTATION_CODE: -1\n", good.replace("CODE: 0", "CODE: -2"),
                    good.replace("captured about", "captured page"), good.replace("codename-100", "codename-180"),
                    good + "Process crashed", "INSTRUMENTATION_RESULT: shortMsg=Process crashed\n" + good,
                    "INSTRUMENTATION_STATUS: stack=exception\n" + good, good + good):
            with self.subTest(output=bad):
                with self.assertRaises(ValueError):
                    verify_result(bad, "19", "codename", "100")

    def test_screenshot_transport_rejects_missing_or_incomplete_png(self):
        import base64
        import struct
        import zlib

        def chunk(tag, payload):
            return (struct.pack(">I", len(payload)) + tag + payload +
                    struct.pack(">I", zlib.crc32(tag + payload)))
        frame = (b"\x89PNG\r\n\x1a\n" +
                 chunk(b"IHDR", struct.pack(">2I5B", 1, 1, 8, 2, 0, 0, 0)) +
                 chunk(b"IDAT", zlib.compress(b"\x00\x12\x34\x56")) +
                 chunk(b"IEND", b""))
        self.assertEqual(screenshot(base64.b64encode(frame)), frame)
        for value in (b"", b"ADB error", base64.b64encode(frame[:-5]),
                      base64.b64encode(b"not a PNG")):
            with self.subTest(encoded=value), self.assertRaises(ValueError):
                screenshot(value)

    def test_build_binding(self):
        env = dict(GITHUB_EVENT_NAME="pull_request", GITHUB_REF="refs/pull/211/merge", GITHUB_SHA="a"*40,
                   GITHUB_REPOSITORY="o/r", GITHUB_RUN_ID="8", GITHUB_RUN_ATTEMPT="1")
        event = {"number": 211, "pull_request": {"head": {"sha": "b"*40}, "base": {"sha": "c"*40, "ref": "main"}}}
        raw = "tree " + "d"*40 + "\nparent " + "c"*40 + "\nparent " + "b"*40 + "\n\ncommit message"
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp)
            (p/"app-debug.apk").write_bytes(b"application")
            (p/"app-debug-androidTest.apk").write_bytes(b"test")
            a = subject(p, env, event, "a"*40, raw)
            for before, after in (("GITHUB_RUN_ATTEMPT", "2"), ("GITHUB_RUN_ID", "9")):
                self.assertNotEqual(a, subject(p, {**env, before: after}, event, "a"*40, raw))
            for wrong in (raw.replace("parent " + "c"*40, "parent " + "b"*40),
                          raw.replace("tree " + "d"*40, "tree not-a-sha")):
                with self.assertRaises(ValueError):
                    subject(p, env, event, "a"*40, wrong)
            with self.assertRaises(ValueError):
                subject(p, env, event, "e"*40, raw)
            (p/"app-debug.apk").write_bytes(b"other")
            self.assertNotEqual(a, subject(p, env, event, "a"*40, raw))
            (p/"app-debug-androidTest.apk").write_bytes(b"")
            with self.assertRaises(ValueError):
                subject(p, env, event, "a"*40, raw)
