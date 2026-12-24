import tempfile
import unittest
from pathlib import Path
from evidence import screenshot, subject, verify_result


class LegacyEvidence(unittest.TestCase):
    @staticmethod
    def qookie_receipts():
        # Literal independent case ordering and representative measurements, not
        # generated from the parser's own expected list.
        lines = []

        def emit(message):
            lines.append("INSTRUMENTATION_STATUS: stream=" + message + "\nINSTRUMENTATION_STATUS_CODE: 2\n")

        for stem in ("qookie-240x240-160", "qookie-320x240-160", "qookie-240x240-288", "qookie-320x240-288"):
            for orbit in ("135.0", "148.0", "150.0"):
                seek = (" seekCallbacks=4 seekWidth=90 seekValues=0,14950,45050,60000"
                        if stem == "qookie-240x240-288" else " seekCallbacks=0 seekWidth=0 seekValues=none")
                emit(f"QOOKIE_HUD_PRE_DRAW {stem} orbit={orbit} calls=1 progressScrollX=524238 onlineScrollX=0 visibleGlyphRegions=28"
                     " thumbGap=2 thumbTrackDelta=0.5 timeGlyphs=17 minGlyphCorrelation=0.73" + seek)
            for style in ("wheel", "fan"):
                cases = [("102.0", 0, "18.0"), ("113.0", 0, "18.0"), ("113.0", 1, "18.0")]
                if stem == "qookie-240x240-288":
                    cases.append(("113.0", 0, "10.0"))
                for ring, rotation, label in cases:
                    emit(f"QOOKIE_NAMES {stem} style={style} ring={ring} rotation={rotation} labelSp={label} "
                         "minGlyph=10.567968x11.421876 stacked=2 badges=15.4455185,15.445541 glyphs=16")
        return lines

    @staticmethod
    def transcript(suite="codename", api="19", scale="100"):
        frames = "".join("INSTRUMENTATION_STATUS: stream=\nCODENAME codename-" + scale + " captured " + page +
                         "\n\nINSTRUMENTATION_STATUS_CODE: 0\n" for page in ["about", "page", "page-bottom"])
        if suite == "legacy-resources":
            frames = "".join(LegacyEvidence.qookie_receipts())
        elif suite != "codename":
            frames = ""
        return frames + "INSTRUMENTATION_RESULT: stream=PASS " + suite.replace("-", " ") + \
               " SDK " + api + "\nINSTRUMENTATION_CODE: -1\n"

    def test_receipts(self):
        for api in ("19", "21", "28"):
            for suite, scale in (("legacy-resources", "100"), ("codename", "100"), ("codename", "180"), ("menu-glyphs", "180")):
                with self.subTest(api=api, suite=suite, scale=scale):
                    verify_result(self.transcript(suite, api, scale), api, suite, scale)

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

    def test_qookie_progress_is_complete_and_exclusive_to_legacy_resources(self):
        receipts = self.qookie_receipts()
        good = self.transcript("legacy-resources")
        terminal = self.transcript("menu-glyphs").replace("menu glyphs", "legacy resources")
        self.assertEqual(len(receipts), 38)
        self.assertEqual(good, "".join(receipts) + terminal)
        # Match the device's 0.01px floating-point allowance at the same
        # physical glyph threshold, rather than reject an honest boundary value.
        verify_result(good.replace("10.567968x11.421876", "8.99x10.99", 1),
                      "19", "legacy-resources", "100")
        swapped = "".join([receipts[1], receipts[0], *receipts[2:]]) + terminal
        for bad in (terminal, good.replace(receipts[0], "", 1), good.replace(receipts[-1], "", 1),
                    good.replace(receipts[0], receipts[0] * 2, 1), swapped,
                    good.replace(receipts[0], receipts[1], 1),
                    good.replace("calls=1", "calls=0", 1), good.replace("visibleGlyphRegions=28", "visibleGlyphRegions=27", 1),
                    good.replace("progressScrollX=524238", "progressScrollX=NaN", 1),
                    good.replace("thumbGap=2", "thumbGap=-1", 1),
                    good.replace("thumbTrackDelta=0.5", "thumbTrackDelta=1.01", 1),
                    good.replace("timeGlyphs=17", "timeGlyphs=16", 1),
                    good.replace("minGlyphCorrelation=0.73", "minGlyphCorrelation=0.44", 1),
                    good.replace("minGlyphCorrelation=0.73", "minGlyphCorrelation=NaN", 1),
                    good.replace("seekCallbacks=4", "seekCallbacks=3", 1),
                    good.replace("seekWidth=90", "seekWidth=0", 1),
                    good.replace("seekValues=0,14950,45050,60000", "seekValues=0,14950,45050,59999", 1),
                    good.replace("seekValues=0,14950,45050,60000", "seekValues=0,16000,45050,60000", 1),
                    good.replace("seekValues=0,14950,45050,60000", "seekValues=none", 1),
                    good.replace("seekCallbacks=0 seekWidth=0 seekValues=none",
                                 "seekCallbacks=4 seekWidth=90 seekValues=0,14950,45050,60000", 1),
                    good.replace("minGlyph=10.567968", "minGlyph=8.9", 1),
                    good.replace("x11.421876", "x10.9", 1), good.replace("x11.421876", "xInfinity", 1),
                    good.replace("stacked=2", "stacked=9", 1), good.replace("glyphs=16", "glyphs=15", 1),
                    good.replace("badges=15.4455185,15.445541", "badges=7,15.445541", 1),
                    good.replace("QOOKIE_NAMES", "QOOKIE_UNKNOWN", 1),
                    good.replace("labelSp=10.0", "labelSp=18.0", 1),
                    good.replace("INSTRUMENTATION_STATUS_CODE: 2", "INSTRUMENTATION_STATUS_CODE: 0", 1),
                    good.replace("INSTRUMENTATION_STATUS_CODE: 2", "INSTRUMENTATION_STATUS_CODE: -2", 1),
                    good.replace("INSTRUMENTATION_STATUS_CODE: 2", "", 1),
                    good.replace(receipts[0], "INSTRUMENTATION_STATUS: stream=unrelated\nINSTRUMENTATION_STATUS_CODE: 2\n", 1),
                    good.replace(receipts[0], "", 1).replace("INSTRUMENTATION_CODE: -1", receipts[0] + "INSTRUMENTATION_CODE: -1"),
                    good.replace("INSTRUMENTATION_CODE: -1", "INSTRUMENTATION_CODE: 0"),
                    good + "INSTRUMENTATION_CODE: -1\n", good + "Process crashed"):
            with self.subTest(output=bad[:100]), self.assertRaises(ValueError):
                verify_result(bad, "19", "legacy-resources", "100")
        for suite, scale in (("codename", "100"), ("codename", "180"), ("menu-glyphs", "180")):
            normal = self.transcript(suite, scale=scale)
            with self.subTest(suite=suite, scale=scale), self.assertRaises(ValueError):
                verify_result(receipts[0] + normal, "19", suite, scale)
            with self.subTest(suite=suite, scale=scale, orphan=True), self.assertRaises(ValueError):
                verify_result(receipts[0].replace("INSTRUMENTATION_STATUS_CODE: 2", "INSTRUMENTATION_STATUS_CODE: 0") + normal,
                              "19", suite, scale)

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
        corrupt = bytearray(frame)
        corrupt[42] ^= 0x80
        no_pixels = frame[:33] + chunk(b"IEND", b"")
        duplicate_header = frame[:33] + frame[8:]
        for value in (b"", b"ADB error", base64.b64encode(frame[:-5]),
                      base64.b64encode(b"not a PNG"), base64.b64encode(corrupt),
                      base64.b64encode(no_pixels), base64.b64encode(duplicate_header)):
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
