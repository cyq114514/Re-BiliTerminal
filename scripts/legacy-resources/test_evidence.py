import tempfile
import re
import unittest
from pathlib import Path
from evidence import screenshot, subject, verify_result, verify_native_seek, verify_watch_images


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
    def transcript(suite="codename", api="19", scale="100"):
        frames = "".join("INSTRUMENTATION_STATUS: stream=\nCODENAME codename-" + scale + " captured " + page +
                         "\n\nINSTRUMENTATION_STATUS_CODE: 0\n" for page in ["about", "page", "page-bottom"])
        if suite == "legacy-resources":
            frames = "".join(LegacyEvidence.qookie_receipts())
        elif suite == "player-more-sort":
            frames = "".join("INSTRUMENTATION_STATUS: stream=\n"
                             f"PLAYER_MORE_SORT player-more-{target}-{scale} actualEntry=true untouched=true cancelled=true drag=true recreated=true reopened=true isolated=true\n"
                             "INSTRUMENTATION_STATUS_CODE: 0\n" for target in ("audio","music"))
        elif suite != "codename":
            frames = ""
        return frames + "INSTRUMENTATION_RESULT: stream=PASS " + suite.replace("-", " ") + \
               " SDK " + api + "\nINSTRUMENTATION_CODE: -1\n"

    @staticmethod
    def watch_transcript(mode="options", shape="square", scale="180", api="19", digest="a"*64, overflow=True):
        prefix=f"watch-later-{shape}-{scale}-{mode}"
        parts=[]
        def frame(name,diagnostic=False):
            quality="diagnostic" if diagnostic else "score=0.700000 contrast=35.000"
            parts.append(f"WATCH_LATER_FRAME {prefix}-{name} 240x240 {digest} {quality}")
        def pair(name):
            frame(name+"-first");frame(name)
        def stage(name):
            parts.append(f"WATCH_LATER_STAGE {prefix} {name}")
        if mode=="options":
            frame("opened",True)
            if overflow:
                parts.append(f"WATCH_LATER_CROWN {prefix} overflow=1 direction=forward before=0:50:0 after=0:37:13")
                frame("crown",True)
            else:parts.append(f"WATCH_LATER_CROWN {prefix} overflow=0 direction=none before=0:50:0 after=0:50:0")
            for i in range(4):
                pair(f"option{i}");stage(f"option{i}")
            pair("cancel");stage("cancel")
            if scale=="100":stage("ordinary")
        else:
            if scale=="100":stage("filter")
            stage("ordinary");pair("confirm")
            for name in ("cancelled","failed","success"):pair(name);stage(name)
            for problem in ("http","null-row","missing-aid","zero-aid","null-list"):stage("read-"+problem)
            pair("malformed");pair("reread");stage("reread")
            for name in ("http-failed","missing-failed","null-failed","deferred","repeated"):
                pair(name);stage(name)
        stage("complete")
        return "".join("INSTRUMENTATION_STATUS: stream="+line+"\n\nINSTRUMENTATION_STATUS_CODE: 2\n" for line in parts) + (
          f"INSTRUMENTATION_RESULT: stream=PASS watch later {mode} {shape} SDK {api}\nINSTRUMENTATION_CODE: -1\n")

    def test_watch_later_exact_order_and_fail_closed_receipts(self):
        for api in ("19","21","28"):
            for mode in ("options","removal"):
                for shape in ("square","round"):
                    for scale in ("100","150","180"):
                        suite=f"watch-later-{mode}-{shape}"
                        good=self.watch_transcript(mode,shape,scale,api)
                        verify_result(good,api,suite,scale)
                        if mode=="options":
                            verify_result(self.watch_transcript(mode,shape,scale,api,overflow=False),api,suite,scale)
                        for bad in (good.replace("WATCH_LATER_FRAME ","WATCH_LATER_BOGUS ",1),
                                    good.replace("INSTRUMENTATION_STATUS_CODE: 2","INSTRUMENTATION_STATUS_CODE: 0",1),
                                    good.replace("INSTRUMENTATION_STATUS: stream=","",1),
                                    good.replace(" 240x240 "," 241x240 ",1),
                                    good.replace(f"{scale}-{mode} ",f"999-{mode} ",1),
                                    good.replace(" complete"," incomplete"),
                                    good.replace("INSTRUMENTATION_CODE: -1","INSTRUMENTATION_CODE: 0"),
                                    "INSTRUMENTATION_STATUS: stream=arbitrary\nINSTRUMENTATION_STATUS_CODE: 0\n"+good,
                                    "INSTRUMENTATION_STATUS_CODE: 2\n"+good,
                                    good.replace("score=0.700000 contrast=35.000","score=0.440000 contrast=35.000",1),
                                    good.replace("score=0.700000 contrast=35.000","score=0.700000 contrast=19.000",1),
                                    good.replace("score=0.700000 contrast=35.000","diagnostic",1),
                                    good.replace("after=0:37:13","after=0:50:0",1),
                                    good.replace("direction=forward","direction=backward",1),
                                    re.sub(r"INSTRUMENTATION_STATUS: stream=WATCH_LATER_FRAME [^\n]+-first [^\n]*\n\nINSTRUMENTATION_STATUS_CODE: 2\n","",good,count=1)):
                            if bad==good:continue
                            with self.assertRaises(ValueError):verify_result(bad,api,suite,scale)
                        first=good.split("INSTRUMENTATION_STATUS_CODE: 2\n",1)[0]+"INSTRUMENTATION_STATUS_CODE: 2\n"
                        with self.assertRaises(ValueError):verify_result(first+good,api,suite,scale)
        alien=self.watch_transcript().split("INSTRUMENTATION_RESULT:",1)[0]
        with self.assertRaises(ValueError):verify_result(alien+self.transcript(),"19","codename","100")

    def test_watch_later_binds_original_png_bytes_and_dimensions(self):
        import hashlib,random,struct,zlib
        def chunk(tag,payload):
            return struct.pack(">I",len(payload))+tag+payload+struct.pack(">I",zlib.crc32(tag+payload))
        randomizer=random.Random(84)
        raw=b"".join(b"\0"+bytes(randomizer.randrange(256) for _ in range(240)) for _ in range(240))
        png=(b"\x89PNG\r\n\x1a\n"+chunk(b"IHDR",struct.pack(">IIBBBBB",240,240,8,0,0,0,0))
             +chunk(b"IDAT",zlib.compress(raw))+chunk(b"IEND",b""))
        digest=hashlib.sha256(png).hexdigest()
        text=self.watch_transcript("removal","round","180","19",digest)
        with tempfile.TemporaryDirectory() as temp:
            directory=Path(temp)
            names=("confirm","cancelled","failed","success","malformed","reread","http-failed","missing-failed","null-failed","deferred","repeated")
            for name in names:
                for suffix in ("-first",""):
                    (directory/f"watch-later-round-180-removal-{name}{suffix}.png").write_bytes(png)
            verify_watch_images(text,"19","watch-later-removal-round","180",directory)
            first=directory/"watch-later-round-180-removal-confirm-first.png"
            first.write_bytes(png[:-1])
            with self.assertRaises(ValueError):verify_watch_images(text,"19","watch-later-removal-round","180",directory)
            first.write_bytes(png)
            with self.assertRaises(ValueError):verify_watch_images(text.replace(digest,"b"*64),"19","watch-later-removal-round","180",directory)
            first.unlink()
            with self.assertRaises(FileNotFoundError):verify_watch_images(text,"19","watch-later-removal-round","180",directory)

    def test_receipts(self):
        for api in ("19", "21", "28"):
            for suite, scale in (("legacy-resources", "100"), ("codename", "100"), ("codename", "180"), ("menu-glyphs", "180")):
                with self.subTest(api=api, suite=suite, scale=scale):
                    verify_result(self.transcript(suite, api, scale), api, suite, scale)

    def test_real_sorting_requires_both_ordered_receipts_and_scale(self):
        for api in ("19","21","28"):
            for scale in ("100","180"):
                good = self.transcript("player-more-sort",api,scale)
                verify_result(good,api,"player-more-sort",scale)
                for bad in (good.replace("player-more-music","player-more-audio"),
                            good.replace("drag=true","drag=false"),
                            good.replace("INSTRUMENTATION_STATUS: stream=\n","",1),
                            good.replace("INSTRUMENTATION_STATUS_CODE: 0","INSTRUMENTATION_STATUS_CODE: 2",1),
                            good.replace("recreated=true","recreated=false"),
                            good.replace("player-more-audio-"+scale,"player-more-audio-999"),
                            good.replace("INSTRUMENTATION_CODE: -1","INSTRUMENTATION_CODE: 0")):
                    with self.assertRaises(ValueError):
                        verify_result(bad,api,"player-more-sort",scale)

    @staticmethod
    def sorting_diagnostics():
        # Independent literal raw Android Instrumentation status2 envelopes,
        # intentionally NOT derived from the validator's own allowlist.
        payloads = (
            "PLAYER_MORE_DENSITY_PROBE diagSeq=1 before activity=101 config=320 metrics=320 scaled=2.0 titlePx=28.0",
            "PLAYER_MORE_PAIR_MEASURE_UNAVAILABLE diagSeq=2 attempt=0 first=true second=false viewport=Rect(0, 129 - 384, 384)",
            "PLAYER_MORE_PAIR_GEOMETRY diagSeq=3 attempt=0 viewport=Rect(0, 129 - 384, 384) possible=true shifts=2..19",
            "PLAYER_MORE_PAIR diagSeq=4 direction=up dy=10 actualStroke=25",
            "PLAYER_MORE_STALE_KNOWN_WINDOW diagSeq=5 old=119 destroyed=true detached=true",
            "PLAYER_MORE_RETIRE diagSeq=6 old=119 destroyed=true detached=true reused=false rebound=true",
            # Equal actual measurements may be truthful at separate routes; only a
            # repeated sequence number, not equal measurement content, is invalid.
            "PLAYER_MORE_PAIR diagSeq=7 direction=up dy=10 actualStroke=25",
            "PLAYER_MORE_DENSITY_PROBE diagSeq=8 forced-rebuild activity=202 config=320 metrics=320 scaled=2.0 titlePx=28.0",
            "PLAYER_MORE_DENSITY_PROBE diagSeq=9 ordinary-after-restore activity=303 config=320 metrics=320 scaled=2.0 titlePx=28.0",
        )
        return ["INSTRUMENTATION_STATUS: stream=\n" + item + "\n\nINSTRUMENTATION_STATUS_CODE: 2\n"
                for item in payloads]

    def test_sort_diagnostics_accept_real_multiline_status_only(self):
        receipts = self.sorting_diagnostics()
        for api in ("19", "21", "28"):
            for scale in ("100", "180"):
                base = self.transcript("player-more-sort", api, scale)
                # Interleave diagnostics with the two original independently paired
                # status0 sorting witnesses; no count of status2 can replace either.
                terminal = "INSTRUMENTATION_RESULT: stream=PASS player more sort SDK " + api
                good = "".join(receipts[:4]) + base.replace(terminal, "".join(receipts[4:]) + terminal)
                verify_result(good,api,"player-more-sort",scale)
                missing = good.replace("INSTRUMENTATION_STATUS: stream=\nPLAYER_MORE_SORT player-more-music-"+scale+
                        " actualEntry=true untouched=true cancelled=true drag=true recreated=true reopened=true isolated=true\n"
                        "INSTRUMENTATION_STATUS_CODE: 0\n","")
                self.assertNotEqual(missing,good)
                with self.assertRaises(ValueError):
                    verify_result(missing,api,"player-more-sort",scale)

    def test_sort_diagnostics_reject_unpaired_duplicate_unknown_and_other_suite(self):
        receipts = self.sorting_diagnostics()
        base = self.transcript("player-more-sort","19","100")
        good = "".join(receipts) + base
        cases = (
            good.replace("diagSeq=2","diagSeq=1",1),
            good.replace("diagSeq=2","diagSeq=4",1),
            good.replace("diagSeq=2","diagSeq=0",1),
            good.replace("diagSeq=2","diagSeq=02",1),
            receipts[0]+good,
            good.replace(receipts[1]+receipts[2],receipts[2]+receipts[1],1),
            good.replace("PLAYER_MORE_PAIR_GEOMETRY", "PLAYER_MORE_UNKNOWN",1),
            good.replace("PLAYER_MORE_PAIR_GEOMETRY", "PLAYER_MORE_PAIR_GEOMETRY_FAKE",1),
            good.replace("diagSeq=3 ","",1),
            good.replace("INSTRUMENTATION_STATUS_CODE: 2","INSTRUMENTATION_STATUS_CODE: 0",1),
            good.replace("INSTRUMENTATION_STATUS_CODE: 2","INSTRUMENTATION_STATUS_CODE: -2",1),
            good.replace("INSTRUMENTATION_STATUS_CODE: 2","INSTRUMENTATION_STATUS_CODE: 3",1),
            good.replace("INSTRUMENTATION_STATUS_CODE: 2","",1),
            good.replace("INSTRUMENTATION_STATUS_CODE: 2"," INSTRUMENTATION_STATUS_CODE: 2",1),
            good.replace("INSTRUMENTATION_STATUS: stream=\n"," INSTRUMENTATION_STATUS: stream=\n",1),
            good.replace("PLAYER_MORE_DENSITY_PROBE diagSeq=1"," PLAYER_MORE_DENSITY_PROBE diagSeq=1",1),
            good.replace("INSTRUMENTATION_STATUS: stream=\n","",1),
            good.replace("INSTRUMENTATION_STATUS: stream=\nPLAYER_MORE_","INSTRUMENTATION_STATUS: stream=PLAYER_MORE_",1),
            good.replace(" titlePx=28.0"," INSTRUMENTATION_CODE: -1",1),
            good.replace(" titlePx=28.0"," PLAYER_MORE_SORT bogus",1),
            "".join(receipts[:-1])+base+receipts[-1],
            # A progress record does not count as the required runner terminal.
            good.replace("INSTRUMENTATION_CODE: -1","INSTRUMENTATION_CODE: 0",1),
            "".join(receipts)+"INSTRUMENTATION_RESULT: stream=PASS player more sort SDK 19\nINSTRUMENTATION_CODE: -1\n",
        )
        for bad in cases:
            with self.subTest(output=bad[:190]),self.assertRaises(ValueError):
                verify_result(bad,"19","player-more-sort","100")
        for suite,scale in (("legacy-resources","100"),("codename","100"),("codename","180"),("menu-glyphs","180")):
            foreign=self.transcript(suite,"19",scale)
            for envelope in (receipts[0],receipts[0].replace("INSTRUMENTATION_STATUS_CODE: 2","INSTRUMENTATION_STATUS_CODE: 0")):
                with self.subTest(suite=suite),self.assertRaises(ValueError):
                    verify_result(envelope+foreign,"19",suite,scale)
        from test_notification_evidence import module
        notify = "".join("INSTRUMENTATION_STATUS: stream=NOTIFY_STAGE "+x+
                         "\nINSTRUMENTATION_STATUS_CODE: 0\n" for x in module.STAGES)
        notify += "INSTRUMENTATION_RESULT: stream=PASS notifications SDK 19\nINSTRUMENTATION_CODE: -1\n"
        with self.assertRaises(ValueError):
            verify_result(receipts[0]+notify,"19","notifications","100")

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
        for suite, scale in (("codename", "100"), ("codename", "180"), ("menu-glyphs", "180")):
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
