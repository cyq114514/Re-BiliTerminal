import tempfile
import unittest
from pathlib import Path
from evidence import screenshot, subject, verify_result, verify_native_seek, verify_rotary_screenshots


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
                if stem == "qookie-240x240-288":
                    seek = (" seekCallbacks=4 seekWidth=90 seekValues=0,15333,45333,60000 seekPixels=0,23,68,90"
                            " seekInputs=0:60:60.0:10.0:100:100.0:10.0:50:90:10:60.0:100.0:1:0:1:0;"
                            "25:83:83.0:33.0:100:100.0:10.0:50:90:10:83.0:100.0:1:3:1:0;"
                            "75:128:128.0:78.0:100:100.0:10.0:50:90:10:128.0:100.0:1:3:1:0;"
                            "100:150:150.0:100.0:100:100.0:10.0:50:90:10:150.0:100.0:1:3:1:0")
                else:
                    seek = " seekCallbacks=0 seekWidth=0 seekValues=none seekPixels=none seekInputs=none"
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
    def rotary_receipts(api, second="single"):
        # Literal fixture cases independent of device or parser code. The original
        # physical field receipt remains paired with the real lifecycle/Back proof.
        w = 240 if api == "19" else 320
        frame = f"0,0,{w},{w}"
        threshold = w // 8
        windows = "false" if api == "19" else "true"
        lines = []

        def emit(message):
            lines.append("INSTRUMENTATION_STATUS: stream=\n" + message + "\n\nINSTRUMENTATION_STATUS_CODE: 0\n")

        def glyph(part, count):
            return (f"{part}Glyphs={count} {part}Frames=2 {part}Corr=681 {part}Ink=815 "
                    f"{part}Blank=899 {part}TitleCorr=715 {part}Frame={w}x{w} {part}Sha=" + "a" * 64)

        for tier, raw, stored in (("detail", "999", "150"), ("comment", "55", "55"), ("general", "3", "10")):
            mode = second if tier == "detail" else "single"
            frame_case, window_case = mode == "frame", mode == "window"
            before = f"0,0,{w},{w // 2}" if frame_case else frame
            two = frame_case or window_case
            dismiss = frame if two else "none"
            visible = "true" if window_case else "false"
            bounds = f"[0,{w // 2}][{w},{w}];" if window_case else "none"
            dismissal_available = windows if two else "false"
            emit(f"ROTARY_LEAVE_WITNESS tier={tier} sameOwner=true ownerAtPause={stored} targetAtPause={stored} "
                 f"app={stored} target={stored} resumed=true paused=true stopped=true destroyed=true parentReturned=true "
                 f"actualBack=true disk=true backCount={2 if two else 1} pairsBeforeFinalBack=0 imeInitiallyVisible={str(two).lower()} "
                 f"imeDismissed={str(two).lower()} frameOccluded={str(frame_case).lower()} "
                 f"frameDismissed={str(frame_case).lower()} windowDismissed={str(window_case).lower()} "
                 f"threshold={threshold} tolerance=8 baseline={frame} beforeBack={before} dismissalFrame={dismiss} "
                 f"firstWindowAvailable={windows} firstWindowVisible={visible} firstWindowBounds={bounds} "
                 f"dismissalWindowAvailable={dismissal_available} dismissalWindowVisible=false dismissalWindowBounds=none "
                 "created=true resumes=1 pauses=1 stops=1 destroys=1 parentResumes=1 otherChildren=0 "
                 "callbackMain=true order=CSRPTD dispatchBackDown=1 dispatchBackUp=1 dispatchBackHandled=2 dispatchBackPairs=1")
            labels = {"detail": 12, "comment": 12, "general": 13}
            emit(f"ROTARY_LEGACY {tier} dpi=288 initial=50 raw={raw} stored={stored} touched=true frame={w}x{w} "
                 + glyph("label", labels[tier]) + " " + glyph("editor", 2))
        emit("ROTARY_REOPEN_WITNESS detail=150 comment=55 general=10 actualResumed=true "
             + " ".join(glyph(name, count) for name, count in (("detail", 3), ("comment", 2), ("general", 2))))
        return "".join(lines)

    @staticmethod
    def transcript(suite="codename", api="19", scale="100", second="single"):
        frames = "".join("INSTRUMENTATION_STATUS: stream=\nCODENAME codename-" + scale + " captured " + page +
                         "\n\nINSTRUMENTATION_STATUS_CODE: 0\n" for page in ["about", "page", "page-bottom"])
        if suite == "legacy-resources":
            frames = "".join(LegacyEvidence.qookie_receipts())
        elif suite == "rotary-sensitivity":
            frames = LegacyEvidence.rotary_receipts(api, second)
        elif suite != "codename":
            frames = ""
        return frames + "INSTRUMENTATION_RESULT: stream=PASS " + suite.replace("-", " ") + \
               " SDK " + api + "\nINSTRUMENTATION_CODE: -1\n"

    def test_receipts(self):
        for api in ("19", "21", "28"):
            for suite, scale in (("legacy-resources", "100"), ("codename", "100"), ("codename", "180"), ("menu-glyphs", "180"), ("rotary-sensitivity", "180")):
                with self.subTest(api=api, suite=suite, scale=scale):
                    verify_result(self.transcript(suite, api, scale), api, suite, scale)

    def test_rotary_requires_real_touch_and_ordered_exact_values(self):
        good = self.transcript("rotary-sensitivity", "19", "180")
        verify_result(good, "19", "rotary-sensitivity", "180")
        for changed in (good.replace("touched=true", "touched=false", 1),
                        good.replace("initial=50", "initial=25", 1),
                        good.replace("stored=150", "stored=149", 1),
                        good.replace("frame=240x240", "frame=320x320", 1),
                        good.replace("ROTARY_LEGACY detail", "ROTARY_LEGACY comment", 1),
                        good.replace("ROTARY_LEGACY general", "OMITTED")):
            with self.assertRaises(ValueError):
                verify_result(changed, "19", "rotary-sensitivity", "180")

    def test_rotary_actual_label_editor_and_reopen_frames_cannot_be_stale_or_missing(self):
        good = self.transcript("rotary-sensitivity", "19", "180")
        verify_result(good, "19", "rotary-sensitivity", "180")
        for bad in (good.replace("labelGlyphs=12", "labelGlyphs=11", 1),
                    good.replace("labelFrames=2", "labelFrames=1", 1),
                    good.replace("labelTitleCorr=715", "labelTitleCorr=449", 1),
                    good.replace("labelCorr=681", "labelCorr=449", 1),
                    good.replace("labelInk=815", "labelInk=599", 1),
                    good.replace("labelBlank=899", "labelBlank=599", 1),
                    good.replace("labelFrame=240x240", "labelFrame=240x320", 1),
                    good.replace("labelSha=" + "a"*64, "labelSha=" + "b"*63, 1),
                    good.replace("editorGlyphs=2", "editorGlyphs=1", 1),
                    good.replace("editorTitleCorr=715", "editorTitleCorr=0", 1),
                    good.replace("editorFrames=2", "editorFrames=1", 1),
                    good.replace("detailGlyphs=3", "detailGlyphs=2", 1),
                    good.replace("generalFrames=2", "generalFrames=1", 1),
                    good.replace("generalFrame=240x240", "generalFrame=360x360", 1),
                    good.replace("commentTitleCorr=715", "commentTitleCorr=0", 1),
                    good.replace(" labelGlyphs=12", "", 1)):
            with self.subTest(output=bad[:200]), self.assertRaises(ValueError):
                verify_result(bad, "19", "rotary-sensitivity", "180")

    def test_rotary_png_must_match_exact_checked_compositor_receipt(self):
        import hashlib
        import struct
        import zlib

        def chunk(tag, payload):
            return (struct.pack(">I", len(payload)) + tag + payload
                    + struct.pack(">I", zlib.crc32(tag + payload)))

        def png(rgb):
            # Tiny compressed synthetic host fixture, NOT device visual evidence.
            return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">2I5B", 240, 240, 8, 2, 0, 0, 0))
                    + chunk(b"IDAT", zlib.compress((b"\0" + rgb * 240) * 240)) + chunk(b"IEND", b""))

        actual = png(b"\x12\x34\x56")
        stale = png(b"\x17\x39\x57")  # intact PNG, identical dimensions, wrong actual bytes
        good = self.transcript("rotary-sensitivity", "19", "180").replace("a"*64, hashlib.sha256(actual).hexdigest())
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            for tier in ("detail", "comment", "general"):
                for suffix in ("", "-label", "-reopened"):
                    (folder / ("rotary-legacy-" + tier + suffix + ".png")).write_bytes(actual)
            verify_rotary_screenshots(good, "19", folder)
            (folder / "rotary-legacy-comment-reopened.png").write_bytes(stale)
            with self.assertRaises(ValueError):
                verify_rotary_screenshots(good, "19", folder)

    def test_rotary_lifecycle_and_reopen_must_be_paired_and_exact(self):
        good = self.transcript("rotary-sensitivity", "19", "180")
        verify_result(good, "19", "rotary-sensitivity", "180")
        start = good.index("INSTRUMENTATION_STATUS: stream=\nROTARY_LEAVE_WITNESS")
        mid = good.index("INSTRUMENTATION_STATUS: stream=\nROTARY_LEGACY detail")
        end = good.index("INSTRUMENTATION_STATUS: stream=\nROTARY_LEAVE_WITNESS tier=comment")
        leave, field = good[start:mid], good[mid:end]
        for bad in (good.replace(leave, "", 1), good.replace(leave, leave * 2, 1),
                    field + leave + good[end:],
                    good.replace("ROTARY_LEAVE_WITNESS tier=detail", "ROTARY_LEAVE_WITNESS tier=comment", 1),
                    good.replace("sameOwner=true", "sameOwner=false", 1),
                    good.replace("ownerAtPause=150", "ownerAtPause=50", 1),
                    good.replace("targetAtPause=150", "targetAtPause=50", 1),
                    good.replace("parentReturned=true", "parentReturned=false", 1),
                    good.replace("actualBack=true", "actualBack=false", 1),
                    good.replace("disk=true", "disk=false", 1),
                    good.replace("stops=1", "stops=0", 1), good.replace("destroys=1", "destroys=0", 1),
                    good.replace("callbackMain=true", "callbackMain=false", 1),
                    good.replace("order=CSRPTD", "order=CSRTPD", 1),
                    good.replace("otherChildren=0", "otherChildren=1", 1),
                    good.replace("resumes=1", "resumes=2", 1),
                    good.replace("dispatchBackDown=1", "dispatchBackDown=3", 1),
                    good.replace("dispatchBackUp=1", "dispatchBackUp=0", 1),
                    good.replace("dispatchBackPairs=1", "dispatchBackPairs=0", 1),
                    good.replace("pairsBeforeFinalBack=0", "pairsBeforeFinalBack=1", 1),
                    good.replace("dispatchBackDown=1 dispatchBackUp=1 dispatchBackHandled=2 dispatchBackPairs=1",
                                 "dispatchBackDown=0 dispatchBackUp=0 dispatchBackHandled=0 dispatchBackPairs=0", 1),
                    good.replace("disk=true backCount=", "disk=true disk=true backCount=", 1),
                    good.replace("ROTARY_REOPEN_WITNESS", "OMITTED"),
                    good.replace("general=10 actualResumed=true", "general=11 actualResumed=true"),
                    good.replace("INSTRUMENTATION_STATUS_CODE: 0", "INSTRUMENTATION_STATUS_CODE: 2", 1),
                    good.replace("INSTRUMENTATION_RESULT: stream=PASS", "ROTARY_TITLE_DIAGNOSTIC actualTap=true\nINSTRUMENTATION_RESULT: stream=PASS"),
                    good.replace("INSTRUMENTATION_RESULT: stream=PASS", "INSTRUMENTATION_STATUS: stream=\nROTARY_LEAVE_WITNES bogus\n\nINSTRUMENTATION_STATUS_CODE: 0\nINSTRUMENTATION_RESULT: stream=PASS"),
                    good.replace("INSTRUMENTATION_RESULT: stream=PASS", "INSTRUMENTATION_STATUS: stream=\nROTARY_UNKNOWN x\n\nINSTRUMENTATION_STATUS_CODE: 0\nINSTRUMENTATION_RESULT: stream=PASS"),
                    good.replace("INSTRUMENTATION_RESULT: stream=PASS", "INSTRUMENTATION_STATUS_CODE: 0\nINSTRUMENTATION_RESULT: stream=PASS"),
                    good.replace("INSTRUMENTATION_RESULT: stream=PASS", "INSTRUMENTATION_STATUS: stream=orphan\nINSTRUMENTATION_RESULT: stream=PASS")):
            with self.subTest(output=bad[:200]), self.assertRaises(ValueError):
                verify_result(bad, "19", "rotary-sensitivity", "180")

    def test_rotary_second_back_requires_real_ime_dismissal(self):
        single = self.transcript("rotary-sensitivity", "19", "180")
        frame = self.transcript("rotary-sensitivity", "19", "180", "frame")
        window = self.transcript("rotary-sensitivity", "28", "180", "window")
        verify_result(frame, "19", "rotary-sensitivity", "180")
        verify_result(window, "28", "rotary-sensitivity", "180")
        # A first Back pair can be delivered and dismiss the IME; the final Back
        # must add another complete pair on the same actual window.
        both = window.replace("pairsBeforeFinalBack=0", "pairsBeforeFinalBack=1", 1).replace(
            "dispatchBackDown=1 dispatchBackUp=1 dispatchBackHandled=2 dispatchBackPairs=1",
            "dispatchBackDown=2 dispatchBackUp=2 dispatchBackHandled=4 dispatchBackPairs=2", 1)
        verify_result(both, "28", "rotary-sensitivity", "180")
        for api, bad in (("19", single.replace("backCount=1", "backCount=2", 1)),
                         ("19", frame.replace("dismissalFrame=0,0,240,240", "dismissalFrame=0,0,240,120", 1)),
                         ("19", frame.replace("frameDismissed=true", "frameDismissed=false", 1)),
                         ("19", frame.replace("imeDismissed=true", "imeDismissed=false", 1)),
                         ("28", window.replace("firstWindowBounds=[0,160][320,320];", "firstWindowBounds=none", 1)),
                         ("28", window.replace("firstWindowBounds=[0,160][320,320];", "firstWindowBounds=[0,320][320,320];", 1)),
                         ("28", window.replace("dismissalWindowAvailable=true", "dismissalWindowAvailable=false", 1)),
                         ("28", both.replace("dispatchBackPairs=2", "dispatchBackPairs=1", 1)),
                         ("28", window.replace("dismissalWindowVisible=false dismissalWindowBounds=none",
                                               "dismissalWindowVisible=true dismissalWindowBounds=[0,160][320,320];", 1)),
                         ("28", window.replace("windowDismissed=true", "windowDismissed=false", 1))):
            with self.subTest(api=api, output=bad[:200]), self.assertRaises(ValueError):
                verify_result(bad, api, "rotary-sensitivity", "180")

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

    def test_comment_paging_requires_all_real_read_stage_receipts(self):
        names = ["defaults", "wbi-default", "legacy-short", "legacy-next", "invalid-no-request", "denial-no-fallback"]
        good = "".join("INSTRUMENTATION_STATUS: stream=COMMENT_PAGING_STAGE " + name + "\nINSTRUMENTATION_STATUS_CODE: 0\n" for name in names)
        good += self.transcript("comment-paging")
        verify_result(good, "19", "comment-paging", "100")
        for bad in (self.transcript("comment-paging"), good.replace("legacy-next", "legacy-short"),
                    good.replace("denial-no-fallback", "fallback"), good.replace("CODE: -1", "CODE: 0")):
            with self.assertRaises(ValueError):
                verify_result(bad, "19", "comment-paging", "100")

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
                    good.replace("seekValues=0,15333,45333,60000", "seekValues=0,15333,45333,59999", 1),
                    good.replace("seekValues=0,15333,45333,60000", "seekValues=0,16000,45333,60000", 1),
                    good.replace("seekValues=0,15333,45333,60000", "seekValues=none", 1),
                    good.replace("seekPixels=0,23,68,90", "seekPixels=0,24,68,90", 1),
                    good.replace("25:83:83.0:33.0", "25:83:85.0:35.0", 1),
                    good.replace("25:83:83.0:33.0", "25:83:83.0:35.0", 1),
                    good.replace("25:83:83.0:33.0", "25:85:85.0:35.0", 1),
                    good.replace("90:10:83.0:100.0:1:3:1:0", "90:10:80.0:100.0:1:3:1:0", 1),
                    good.replace("90:10:83.0:100.0:1:3:1:0", "90:10:83.0:100.0:1:1:1:0", 1),
                    good.replace("90:10:83.0:100.0:1:3:1:0", "90:10:83.0:100.0:1:3:1:1", 1),
                    good.replace("seekInputs=0:60:", "seekInputs=none0:60:", 1),
                    good.replace("seekCallbacks=0 seekWidth=0 seekValues=none",
                                 "seekCallbacks=4 seekWidth=90 seekValues=0,15333,45333,60000", 1),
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
        for suite, scale in (("codename", "100"), ("codename", "180"), ("menu-glyphs", "180"), ("rotary-sensitivity", "180")):
            normal = self.transcript(suite, scale=scale)
            with self.subTest(suite=suite, scale=scale), self.assertRaises(ValueError):
                verify_result(receipts[0] + normal, "19", suite, scale)
            with self.subTest(suite=suite, scale=scale, orphan=True), self.assertRaises(ValueError):
                verify_result(receipts[0].replace("INSTRUMENTATION_STATUS_CODE: 2", "INSTRUMENTATION_STATUS_CODE: 0") + normal,
                              "19", suite, scale)

    def test_native_seek_rejects_one_and_a_half_pixel_resample(self):
        # The real F API19 failure at 75% was pixel66 of width86, 46046ms.
        # Even a truthful callback/local event and only one pixel from the
        # rounded target (65) must not bypass the original percent bound.
        prefix = ("0:60:60.0:10.0:100:100.0:10.0:50:90:10:60.0:100.0:1:0:1:0;"
                  "25:82:82.0:32.0:100:100.0:10.0:50:90:10:82.0:100.0:1:5:1:0;")
        suffix = ";100:146:146.0:96.0:100:100.0:10.0:50:90:10:146.0:100.0:1:5:1:0"
        correct = prefix + "75:125:125.0:75.0:100:100.0:10.0:50:90:10:125.0:100.0:1:5:1:0" + suffix
        verify_native_seek(86, "0,15348,45348,60000", "0,22,65,86", correct, "19")
        extrapolated = prefix + "75:125:126.0:76.0:100:100.0:10.0:50:90:10:126.0:100.0:1:5:1:0" + suffix
        with self.assertRaisesRegex(ValueError, "callback does not match delivered integer pixel"):
            verify_native_seek(86, "0,15348,46046,60000", "0,22,66,86", extrapolated, "19")

    def test_notifications_cannot_contain_qookie_progress(self):
        from test_notification_evidence import module
        normal = "".join("INSTRUMENTATION_STATUS: stream=NOTIFY_STAGE " + stage
                         + "\nINSTRUMENTATION_STATUS_CODE: 0\n" for stage in module.STAGES)
        normal += "INSTRUMENTATION_RESULT: stream=PASS notifications SDK 19\nINSTRUMENTATION_CODE: -1\n"
        verify_result(normal,"19","notifications","100")
        for foreign in (self.qookie_receipts()[0],
                        self.qookie_receipts()[0].replace("INSTRUMENTATION_STATUS_CODE: 2", "INSTRUMENTATION_STATUS_CODE: 0")):
            with self.assertRaises(ValueError):
                verify_result(foreign + normal,"19","notifications","100")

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
