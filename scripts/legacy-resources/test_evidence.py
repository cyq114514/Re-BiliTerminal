import tempfile
import re
import unittest
import json
from unittest import mock
import evidence
from pathlib import Path
from evidence import (screenshot, subject, verify_result, verify_native_seek, verify_watch_images, terminal_diagnostic, verify_rotary_screenshots,
                      canonical_subject, producer_outputs, producer_binding, verify_pair, verify_hiwear_files,
                      verify_account_files, account_raw, ACCOUNT_STAGES, ACCOUNT_CHECKED, ACCOUNT_CONSENTS,
                      WATCH_LATER_OPTIONS_SOURCE)


class LegacyEvidence(unittest.TestCase):
    def test_list_primary_frames_are_bound_to_suite_and_file(self):
        suite = "watch-later-options-round"
        fail = "INSTRUMENTATION_RESULT: stream=FAIL: java.lang.AssertionError: SECRET"
        frame = " at com.RobinNotBad.BiliClient.ui.WatchLaterMenuContract.options(WatchLaterMenuContract.java:381)"
        runner = " at com.RobinNotBad.BiliClient.ui.KitkatWatchUiDeviceTest.onStart(KitkatWatchUiDeviceTest.java:148)"
        chain = [frame, frame.replace("options", "run").replace(":381", ":182"), runner]
        terminal = "INSTRUMENTATION_CODE: 0"
        prefix = self.watch_transcript(shape="round").splitlines()[:6]
        lines = prefix + [fail] + chain + [terminal]
        self.assertEqual("runner-fail frames=options:381,run:182 last=frame:last-card",
                         terminal_diagnostic(lines, suite, "180"))
        with self.assertRaisesRegex(ValueError, "last=frame:last-card"):
            verify_result("\n".join(lines), "19", suite, "180")
        for bad in (lines[:-1], lines + [terminal], lines + [fail], prefix + lines,
                    [fail, "Caused by: SECRET"] + chain + [terminal],
                    [fail, frame.replace(".ui.", ".foreign.")] + lines[-3:],
                    [fail, frame.replace(":381", ":100000")] + lines[-3:],
                    [fail, frame + " SECRET"] + lines[-3:],
                    [fail, frame.replace("options", "unknown")] + lines[-3:],
                    lines[:-2] + [runner.replace(":148", ":138"), terminal],
                    lines[:-2] + [runner.replace(":148", ":140"), terminal],
                    lines[:-2] + [runner.replace(":148", ":144"), terminal],
                    lines[:-2] + [runner.replace(":148", ":147"), terminal],
                    lines[:-2] + [runner.replace(":148", ":222"), terminal]):
            self.assertNotIn("options:", terminal_diagnostic(bad, suite, "180"))
        self.assertNotIn("options:", terminal_diagnostic(lines, suite, "100"))
        self.assertNotIn("WatchLaterMenuContract", terminal_diagnostic(lines, "hiwear-account"))

    def test_watch_later_timeout_source_binding_matches_checked_out_java(self):
        root = Path(__file__).resolve().parents[2] / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui"
        source = (root / "WatchLaterMenuContract.java").read_text().splitlines()
        runner = (root / "KitkatWatchUiDeviceTest.java").read_text().splitlines()
        anchors = {
            "await_throw": "throw new AssertionError(error);",
            "require_throw": "private static void require(boolean ok,String message)",
            "hold_wait": "await(() -> {", "snackbar_wait": "await(() -> {", "menu_wait": "await(() -> {",
            "open_hold": "physicalLongPress(aid);", "open_menu": "return awaitDialog(null, true);",
            "open_last": "View last = openRow(C);", "open_first": "View menu = openRow(A);",
            "ordinary_open": "View ordinary = awaitDialog(null, true);",
            "last_back_wait": "await(() -> active() == activity.getWindow().getDecorView()",
            "cancel_wait": '4500, "actual menu cancel");',
            "ordinary_action_wait": '3000, "generic action must keep its original dialog");',
            "ordinary_back_wait": '4000, "generic menu Back");',
            "hold_settled": "ScrollWitness witness=settledScroll(host,activity.recyclerView);",
            "hold_scroll": "scroll(host,activity.recyclerView,forward[0],desired[0]);",
            "settled_wait": "await(() -> {",
            "scroll_snackbar_wait": "await(() -> {",
            "scroll_before": "ScrollWitness before=settledScroll(root,list);",
            "scroll_up_wait": '700,"scroll owner changed before UP");',
            "scroll_after": "ScrollWitness after=settledScroll(root,list);",
            "list_crown": "verifyListCrown();",
            "list_initial": "ScrollWitness before = settledScroll(root, list);",
            "list_second": "ScrollWitness second = settledScroll(root, list);",
            "list_after": "ScrollWitness after = settledScroll(root, list);",
            "run_options": "if (stateMode) removal(); else options();",
            "options_begin": "private void options() throws Exception {",
        }
        numbers = WATCH_LATER_OPTIONS_SOURCE
        for name, statement in anchors.items():
            with self.subTest(name=name):
                self.assertIn(statement, source[numbers[name] - 1])
        self.assertIn("return mayReleaseCard(host,second,limit);", source[numbers["hold_wait"]])
        self.assertIn("gone", source[numbers["snackbar_wait"]])
        self.assertIn("View root = active();", source[numbers["menu_wait"]])
        self.assertIn('"last card menu dismissed"', source[numbers["last_back_wait"]])
        self.assertIn("actual scroll window did not settle", "\n".join(
            source[numbers["settled_wait"]-1:numbers["settled_wait"]+10]))
        self.assertIn("known status snackbar covers list scroll", "\n".join(
            source[numbers["scroll_snackbar_wait"]-1:numbers["scroll_snackbar_wait"]+4]))
        self.assertEqual("}", source[numbers["options_end"] - 2].strip())
        expected='Integer.parseInt(watchLaterScale), watchLaterSuite.contains("-removal-")).run();'
        self.assertEqual([n for n,line in enumerate(runner,1) if line.strip()==expected],
                         [numbers["runner_options"]])
        self.assertEqual('new WatchLaterMenuContract(this, watchLaterSuite.endsWith("-round"),',
                         runner[numbers["runner_options"] - 2].strip())
        expected_result="""result.putString("stream", "PASS " + watchLaterSuite.replace('-', ' ') + " SDK " + Build.VERSION.SDK_INT);"""
        self.assertEqual(expected_result, runner[numbers["runner_options"]].strip())

    def test_watch_later_current_pre_and_post_up_timeout_call_sites(self):
        suite = "watch-later-options-round"
        failure = "INSTRUMENTATION_RESULT: stream=FAIL: java.lang.AssertionError: fixture failure"
        end = "INSTRUMENTATION_CODE: 0"
        progress = self.watch_transcript(shape="round").splitlines()[:12]
        def frame(method, line, owner="WatchLaterMenuContract"):
            return f" at com.RobinNotBad.BiliClient.ui.{owner}.{method}({owner}.java:{line})"
        final = [frame("options", 386), frame("run", 182),
                 frame("onStart", 148, "KitkatWatchUiDeviceTest"), end]
        before = progress + [failure, frame("await", 1792), frame("physicalLongPress", 750),
                             frame("openRow", 618)] + final
        after = progress + [failure, frame("await", 1792), frame("awaitDialog", 796),
                            frame("openRow", 619)] + final
        for lines, chain in ((before, "await:1792,physicalLongPress:750,openRow:618,options:386"),
                             (after, "await:1792,awaitDialog:796,openRow:619,options:386")):
            expected = "runner-fail frames=" + chain + " last=frame:first-card"
            self.assertEqual(expected, terminal_diagnostic(lines, suite, "180"))
            with self.assertRaisesRegex(ValueError, "last=frame:first-card"):
                verify_result("\n".join(lines), "19", suite, "180")
            raw = "\n".join(lines)
            for invalid in (raw.replace(":1792)", ":1729)"), raw.replace(":1792)", ":1770)"),
                            raw.replace(":1792)", ":1780)"),
                            raw.replace(":386)", ":380)"), raw.replace(":386)", ":385)"),
                            raw.replace(":148)", ":138)"),
                            raw.replace(":148)", ":140)"),
                            raw.replace(":148)", ":144)"),
                            raw.replace(":148)", ":147)"),
                            raw.replace(":148)", ":222)"),
                            raw.replace(":750)", ":740)").replace(":796)", ":733)"),
                            raw.replace(":618)", ":619)") if lines is before else raw.replace(":619)", ":618)"),
                            "\n".join(lines[:9] + lines[12:])):
                self.assertEqual("runner-fail frames=unavailable",
                                 terminal_diagnostic(invalid.splitlines(), suite, "180"))
                with self.assertRaises(ValueError):
                    verify_result(invalid, "19", suite, "180")
        # Preserve the first-card predecessor, the earlier real snackbar wait,
        # and the generic scale-100 options route handled by the same parser.
        last = progress[:6] + before[12:]
        last = [line.replace(":386)", ":380)") for line in last]
        self.assertIn("last=frame:last-card", terminal_diagnostic(last, suite, "180"))
        snackbar = progress[:9] + [line.replace(":750)", ":681)") for line in before[12:]]
        self.assertIn("last=stage:last-back", terminal_diagnostic(snackbar, suite, "180"))
        ordinary = self.watch_transcript(shape="round", scale="100").splitlines()
        cut = next(i for i, line in enumerate(ordinary) if line.endswith("-options ordinary"))
        ordinary = ordinary[:cut] + [failure, frame("await", 1792), frame("awaitDialog", 796),
                    frame("options", 409), frame("run", 182),
                    frame("onStart", 148, "KitkatWatchUiDeviceTest"), end]
        self.assertIn("last=stage:cancel", terminal_diagnostic(ordinary, suite, "100"))

    def test_watch_later_opening_timeout_requires_actual_frames_and_preceding_receipt(self):
        suite = "watch-later-options-round"
        failure = "INSTRUMENTATION_RESULT: stream=FAIL: java.lang.AssertionError: SECRET"
        end = "INSTRUMENTATION_CODE: 0"
        def frame(method, number, owner="WatchLaterMenuContract"):
            return f" at com.RobinNotBad.BiliClient.ui.{owner}.{method}({owner}.java:{number})"
        def check_timeout(progress, calls, scale, accepted):
            lines = progress + [failure, frame("await",1792)] + [
                frame(method,line) for method,line in calls] + [
                frame("run",182), frame("onStart",148,"KitkatWatchUiDeviceTest"), end]
            actual = terminal_diagnostic(lines, suite, scale)
            if accepted:
                self.assertTrue(actual.startswith("runner-fail frames=await:1792,"), actual)
                self.assertNotIn("SECRET", actual)
            else:
                self.assertEqual("runner-fail frames=unavailable", actual)
            with self.assertRaises(ValueError):  # diagnostic cannot change an actual red
                verify_result("\n".join(lines), "19", suite, scale)
        for scale in ("100","150","180"):
            transcript = self.watch_transcript(shape="round",scale=scale).splitlines()
            def prefix(receipt):
                i = next(i for i,line in enumerate(transcript) if receipt in line)
                return transcript[:i+3]
            for action, expected_pre, expected_card in ((380,"WATCH_LATER_LIST", "-last-card "),
                                                       (386," last-back", "-first-card ")):
                pre, card = prefix(expected_pre), prefix(expected_card)
                for chain in (
                    [("physicalLongPress",681)],
                    [("settledScroll",1333),("physicalLongPress",686)],
                    [("scroll",1359),("physicalLongPress",725)],
                    [("scroll",1408),("physicalLongPress",725)],
                    [("settledScroll",1333),("scroll",1364),("physicalLongPress",725)],
                    [("settledScroll",1333),("scroll",1415),("physicalLongPress",725)]):
                    calls = chain + [("openRow",618),("options",action)]
                    check_timeout(pre,calls,scale,True)
                    check_timeout(card,calls,scale,False)
                    check_timeout(pre,calls[1:],scale,False)
                for child, childline, openline in (("physicalLongPress",750,618),("awaitDialog",796,619)):
                    calls = [(child,childline),("openRow",openline),("options",action)]
                    check_timeout(card,calls,scale,True)
                    check_timeout(pre,calls,scale,False)
                    check_timeout(card,calls[1:],scale,False)  # omitted physical/menu frame
                    check_timeout(card,[calls[0],calls[2]],scale,False)  # omitted openRow
                for chain in ([("options",action)],
                              [("openRow",618),("options",action)],
                              [("openRow",619),("options",action)],
                              [("readable",1052),("options",action)],
                              [("settledScroll",1333),("physicalLongPress",725),("openRow",618),("options",action)],
                              [("scroll",1359),("physicalLongPress",686),("openRow",618),("options",action)]):
                    check_timeout(pre,chain,scale,False)
            last_card = prefix("-last-card ")
            cancel_frame = prefix(f"watch-later-round-{scale}-options-cancel ")
            cancelled = prefix(f"watch-later-round-{scale}-options cancel")
            for call, right, wrong in (([("options",382)],last_card,cancelled),
                                        ([("options",401)],cancel_frame,last_card),
                                        ([("options",412)],cancelled,cancel_frame),
                                        ([("options",414)],cancelled,cancel_frame),
                                        ([("awaitDialog",796),("options",409)],cancelled,cancel_frame)):
                allowed = call[-1][1] in (382,401) or scale == "100"
                check_timeout(right,call,scale,allowed)
                check_timeout(wrong,call,scale,False)
            for line in (379,380,381,383,384,385,386,389,391,400,409,413,416):
                check_timeout(last_card,[("options",line)],scale,False)
            for call, right in (([("options",382)],last_card),
                               ([("options",401)],cancel_frame),
                               ([("options",412)],cancelled),
                               ([("options",414)],cancelled),
                               ([("awaitDialog",796),("options",409)],cancelled)):
                # Even the right receipt cannot authenticate an invented frame.
                check_timeout(right,[("readable",1052)]+call,scale,False)
                check_timeout(prefix("WATCH_LATER_LIST"),[("readable",1052)]+call,scale,False)
            check_timeout(prefix(" last-back"),[("readable",1052),("options",382)],scale,False)
            for crown_call in (333,335,365):
                chain = [("settledScroll",1333),("verifyListCrown",crown_call),("options",379)]
                check_timeout([],chain,scale,True)
                check_timeout(prefix("WATCH_LATER_LIST"),chain,scale,False)
                check_timeout([],chain[1:],scale,False)
                check_timeout([],chain[:1]+chain[2:],scale,False)
                check_timeout([], [("readable",1052)]+chain,scale,False)
                check_timeout([], [("settledScroll",1333),("verifyListCrown",334),("options",379)],scale,False)
                check_timeout([], [("settledScroll",1334),("verifyListCrown",crown_call),("options",379)],scale,False)
            # Unknown call chains are still a failure, with the original artifact,
            # but do not claim a precise diagnosed source/phase or last receipt.
            for unknown in ([("readable",1052),("options",391)],
                            [("proof",1724),("options",392)],
                            [("tap",1656),("options",400)],
                            [("settledScroll",1333),("crown",390),("options",389)],
                            [("readable",1052),("options",410)],
                            [("awaitDialog",796),("options",410)]):
                check_timeout(cancelled,unknown,scale,False)

    def test_account_diagnostics_bind_package_class_and_file_and_never_accept_failure(self):
        fail = "INSTRUMENTATION_RESULT: stream=FAIL: SECRET"
        for owner, name in (("hiwear", "HiwearAccountUiContract"), ("ui", "HiwearAccountVisualEvidence")):
            line = f" at com.RobinNotBad.BiliClient.{owner}.{name}.run({name}.java:234)"
            lines = [fail, line]
            self.assertEqual("runner-fail frames=" + name + ":234", terminal_diagnostic(lines, "hiwear-account"))
            self.assertEqual("multiple", terminal_diagnostic(lines + [fail], "hiwear-account"))
            self.assertNotIn(name, terminal_diagnostic(lines, "hiwear-manual"))
            with self.assertRaises(ValueError):
                verify_result("\n".join(lines), "19", "hiwear-account", "100")
            for bad in (line.replace(owner + ".", "other."), line.replace(name + ".java", "Other.java"),
                        line.replace(":234", ":0"), line.replace(":234", ":100000"), line + " SECRET"):
                self.assertEqual("runner-fail frames=unavailable", terminal_diagnostic([fail,bad], "hiwear-account"))

    def test_watch_failure_fields_are_bounded_diagnostics_not_passes(self):
        examples = [
            ("actual horizontal filter swipe did not move: ", "readableFilter",
             "WL_FILTER slop=15 screen=240,240 round=false strip=218,46 child=240 pad=8,8 "
             "offset=0,0 range=38 y=45 sentX=210,194,192,190,188,186,186 active=true attached=true "
             "sameRoot=true focus=true verticalAncestor=false"),
            ("failure must retain exact original menu; ", "awaitConfirmation",
             "WL_CONFIRM xy=105,157 before=0,1,0 after=0,1,0 final=0,1,0 owner=confirm attached=true,true")]
        for reason, method, marker in examples:
            # The source result may contain arbitrary user-like payloads. Never echo it.
            first = "INSTRUMENTATION_RESULT: stream=FAIL: java.lang.AssertionError: " + reason + "SECRET https://private.invalid"
            frame = "    at com.RobinNotBad.BiliClient.ui.WatchLaterMenuContract." + method + "(WatchLaterMenuContract.java:931)"
            lines = [first, marker, frame, "INSTRUMENTATION_CODE: 0"]
            suite = "watch-later-removal-round"
            self.assertIn(marker, terminal_diagnostic(lines, suite))
            self.assertNotIn("SECRET", terminal_diagnostic(lines, suite))
            with self.assertRaises(ValueError):
                verify_result("\n".join(lines), "28", suite, "180")
            for invalid in ([first, marker + " EXTRA", frame, lines[-1]], [first, marker, "fake", lines[-1]],
                            [first, marker, frame, marker, lines[-1]], lines+[first], lines[:-1],
                            [first, marker.replace("=0,", "=123456,"), frame, lines[-1]]):
                self.assertNotIn(" WL_", terminal_diagnostic(invalid, suite))
            self.assertNotIn(" WL_", terminal_diagnostic(lines, "legacy-resources"))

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
    def wear_edit_receipt(raw, stored, focused=False):
        # Independent literal callback fixture, not imported from the parser.
        arm = "arm,50,50,1,1,1,1,1,1,1,1,1,unset,unset"
        typed = f"text,{raw},{raw},1,1,1,1,1,1,1,1,1,unset,unset"
        if focused:
            final = f"after,{raw},{raw},1,1,1,1,1,1,1,1,1,unset,unset"
            return "wearEditWitness=" + ";".join((arm, typed, final))
        actual = [arm, typed]
        if raw != stored:
            actual.append(f"text,{stored},{stored},0,1,1,1,1,1,1,1,1,unset,unset")
        actual.extend((
            f"pref,{stored},{stored},0,1,1,1,1,1,1,1,1,{stored},{stored}",
            f"loss,{stored},{stored},0,1,1,1,1,1,1,1,1,{stored},{stored}",
            f"after,{stored},{stored},0,1,1,1,1,1,1,1,1,{stored},{stored}"))
        return "wearEditWitness=" + ";".join(actual)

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
            wear = ""
            if api == "28":
                wear = (f" imeDigits={raw} imeDeleteTouches=2 imeDone=true imeWindowClosed=true imeCommitted={raw} "
                        f"imeDoneFrame={w}x{w} imeDoneSha=" + "a"*64 + " imeDonePoint=160,160"
                        " imeDoneComponent=com.RobinNotBad.BiliClient.re.test.test/com.RobinNotBad.BiliClient.ui.RotaryFixtureImeService"
                        " imeDoneWindowPackage=com.RobinNotBad.BiliClient.re.test.test"
                        f" imeDoneBuffered={raw} imeDoneAppBefore=50 "
                        + LegacyEvidence.wear_edit_receipt(raw, stored))
                if tier == "detail":
                    # Independent literal negative control receipt, actual IME
                    # cancel followed by a real owned parent Back, unchanged key.
                    wear += (f" imeCancelTyped=9 imeCancelDelete=true imeCancelFrame={w}x{w} imeCancelSha=" + "a"*64
                             + " imeCancelComponent=com.RobinNotBad.BiliClient.re.test.test/com.RobinNotBad.BiliClient.ui.RotaryFixtureImeService"
                             " imeCancelWindowPackage=com.RobinNotBad.BiliClient.re.test.test"
                             " imeCancelBuffered=empty imeCancelAppBefore=50"
                             + " imeCancelOld=50 imeCancelAfterDismissal=50 " + glyph("cancelEditor", 2)
                             + " wearCancelProof tier=detail sameOwner=true ownerAtPause=null targetAtPause=null "
                             "app=-1 target=-1 resumed=true paused=true stopped=true destroyed=true parentReturned=true "
                             "actualBack=true disk=true backCount=2 pairsBeforeFinalBack=0 imeInitiallyVisible=true imeDismissed=true "
                             "frameOccluded=false frameDismissed=false windowDismissed=true "
                             f"threshold={threshold} tolerance=8 baseline={frame} beforeBack={frame} dismissalFrame={frame} "
                             f"firstWindowAvailable=true firstWindowVisible=true firstWindowBounds=[0,0][{w},{w}]; "
                             "dismissalWindowAvailable=true dismissalWindowVisible=false dismissalWindowBounds=none "
                             "created=true resumes=1 pauses=1 stops=1 destroys=1 parentResumes=1 otherChildren=0 callbackMain=true "
                             "order=CSRPTD dispatchBackDown=1 dispatchBackUp=1 dispatchBackHandled=2 dispatchBackPairs=1")
            emit(f"ROTARY_LEGACY {tier} dpi=288 initial=50 raw={raw} stored={stored} touched=true frame={w}x{w} "
                 + glyph("label", labels[tier]) + " " + glyph("editor", 2) + wear)
        emit("ROTARY_REOPEN_WITNESS detail=150 comment=55 general=10 actualResumed=true "
             + " ".join(glyph(name, count) for name, count in (("detail", 3), ("comment", 2), ("general", 2))))
        return "".join(lines)

    @staticmethod
    def transcript(suite="codename", api="19", scale="100", second="single"):
        frames = "".join("INSTRUMENTATION_STATUS: stream=\nCODENAME codename-" + scale + " captured " + page +
                         "\n\nINSTRUMENTATION_STATUS_CODE: 0\n" for page in ["about", "page", "page-bottom",
                                                                          "clannad-about", "clannad-family", "clannad-bottom"])
        if suite == "legacy-resources":
            frames = "".join(LegacyEvidence.qookie_receipts())
        elif suite == "rotary-sensitivity":
            frames = LegacyEvidence.rotary_receipts(api, second)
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
            sample="forward=0:50:0>0:30:20>0:49:1 padding=18,18 height=200" if overflow else "fits=0:50:0>0:50:0"
            parts.append(f"WATCH_LATER_LIST {prefix} {sample}")
            frame("last-card",True)
            stage("last-back")
            frame("first-card",True)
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
                        for bad in (good.replace("0:49:1","0:30:99",1),
                                    good.replace("forward=","backward=",1),
                                    good.replace("height=200","height=36",1),
                                    good.replace("last-back","complete",1),
                                    good.replace("WATCH_LATER_LIST","WATCH_LATER_OTHER",1),
                                    good.replace("WATCH_LATER_FRAME ","WATCH_LATER_BOGUS ",1),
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
            for suite, scale in (("legacy-resources", "100"), ("codename", "100"), ("codename", "180"), ("menu-glyphs", "180"), ("rotary-sensitivity", "180")):
                with self.subTest(api=api, suite=suite, scale=scale):
                    verify_result(self.transcript(suite, api, scale), api, suite, scale)

    @staticmethod
    def account_records(shape,scale,digests=None,native="0"):
        digests=digests or {stage:("f"*64,"f"*64) for stage in ACCOUNT_STAGES}
        logical=int(shape=="round")
        out=[]
        for i,(stage,state,consents) in enumerate(zip(ACCOUNT_STAGES,ACCOUNT_CHECKED,ACCOUNT_CONSENTS)):
            owner,window=(111,31) if i<6 else (222,32)
            first,second=digests[stage]
            out.append(f"ACCOUNT_UI_FRAME account-{shape}-{scale} {stage} sha={first},{second} px=240x240 "
                       f"owner={owner} window={window} native={native} logical={logical} "
                       f"viewport=0,20,240,240 point=120,110 ink=90,90,150,130 q=700,720 contrast=50,45 checked={state} consentMask={consents} scroll={10*i}")
        inset_geometry="0,38,-103,1,202,33,"+("0,33,0,32,0,31,0,28" if native=="1" or logical else "0,0,0,0,0,0,0,0")
        out.append(f"ACCOUNT_UI account-{shape}-{scale} consent=true mfa=true cancelled=true replaced=true "
                   f"backup=true history=true exported=true sharedChooser=true restored=true stableInsets=true insetGeometry={inset_geometry} width=240 height=240")
        return out

    @staticmethod
    def account_envelope(records,mode):
        if mode=="legacy":return "".join("INSTRUMENTATION_STATUS: stream="+r+"\nINSTRUMENTATION_STATUS_CODE: 0\n" for r in records)
        return "".join("INSTRUMENTATION_STATUS: stream=\n"+r+"\n\nINSTRUMENTATION_STATUS_CODE: 2\n" for r in records)

    @staticmethod
    def standard_result():
        # Raw AndroidJUnitRunner final stream envelope observed on R2 real standard UI:
        # result stream line, multiline Time/OK, then one terminal -1. Synthetic fixture below.
        return "INSTRUMENTATION_RESULT: stream=\n\nTime: 783.52\n\nOK (85 tests)\n\n\nINSTRUMENTATION_CODE: -1\n"

    def test_account_requires_both_actual_shape_receipts(self):
        good=self.account_envelope(self.account_records("square","180")+self.account_records("round","180"),"legacy")+self.transcript("hiwear-account","19","180")
        verify_result(good,"19","hiwear-account","180")
        standard=self.account_envelope(self.account_records("round","180")+self.account_records("square","100"),"standard")+self.standard_result()
        self.assertEqual(set(account_raw(standard,"standard",expected_native="0")),{("square","100"),("round","180")})
        # Actual Android may use valid window 0, unlike undefined Integer.MAX_VALUE.
        self.assertEqual(len(account_raw(standard.replace("window=31","window=0"),"standard",expected_native="0")),2)
        legacy_result=self.transcript("hiwear-account","19","180")
        legacy_records=self.account_envelope(self.account_records("square","180")+self.account_records("round","180"),"legacy")
        standard_records=self.account_envelope(self.account_records("round","180")+self.account_records("square","100"),"standard")
        # Every account progress pair must be before *any* actual result, not just -1.
        for mode,terminal,records,scale in (("legacy",legacy_result,legacy_records,"180"),
                                           ("standard",self.standard_result(),standard_records,None)):
            result_only=terminal.rsplit("INSTRUMENTATION_CODE: -1",1)[0]
            moved=result_only+records+"INSTRUMENTATION_CODE: -1\n"
            valid=records+terminal
            invalid=[moved,records,valid+"ACCOUNT_UI_FRAME\n",valid.replace("window=31","window=2147483647")]
            for malformed in ("ACCOUNT_UI_FRAME","ACCOUNT_UI_FRAM","ACCOUNT_UI"):
                invalid.append(valid.replace("INSTRUMENTATION_CODE: -1",malformed+"\nINSTRUMENTATION_CODE: -1"))
                invalid.append(malformed+"\n"+valid)
                invalid.append("INSTRUMENTATION_STATUS: stream="+malformed+"\n"+valid)
            for bad in invalid:
                with self.assertRaises(ValueError):account_raw(bad,mode,scale,expected_native="0")
        # Standard uses true multiline progress 2; legacy exclusively uses direct progress 0.
        inline_standard=standard.replace("INSTRUMENTATION_STATUS: stream=\nACCOUNT_UI","INSTRUMENTATION_STATUS: stream=ACCOUNT_UI")
        with self.assertRaises(ValueError):account_raw(inline_standard,"standard",expected_native="0")
        for bad in (good.replace(self.account_envelope(self.account_records("round","180"),"legacy"),""),
                    good.replace("account-round","account-square"),good.replace("restored=true","restored=false",1),
                    good.replace("stableInsets=true","stableInsets=false",1),good.replace(" stableInsets=true","",1),good.replace("202,33,0,33,0,32","202,33,0,33,136,0",1),
                    good.replace("px=240x240","px=320x240",1),good.replace("q=700,720","q=44,720",1),
                    good.replace("contrast=50,45","contrast=0,45",1),good.replace("checked=0","checked=1",1),
                    good.replace("consentMask=0","consentMask=1",1),
                    good.replace("owner=222 window=32","owner=111 window=31"),
                    good.replace("ink=90,90,150,130","ink=220,220,235,235",1),
                    good.replace("INSTRUMENTATION_STATUS_CODE: 0","INSTRUMENTATION_STATUS_CODE: 1",1)):
            # The off-circle ink mutation must apply to a round receipt, not the
            # physically valid square screen; rewrite specifically if only square changed.
            if "ink=220,220,235,235" in bad:
                bad=bad.replace("ink=220,220,235,235","ink=90,90,150,130",1)
                rows=bad.splitlines()
                for i,line in enumerate(rows):
                    if "ACCOUNT_UI_FRAME account-round" in line:
                        rows[i]=line.replace("ink=90,90,150,130","ink=220,220,235,235");break
                bad="\n".join(rows)+"\n"
            with self.assertRaises(ValueError):verify_result(bad,"19","hiwear-account","180")

    def test_account_hosted_wear_requires_exact_test_ime_commit_and_restoration(self):
        records=self.account_records("round","180")+self.account_records("square","100")
        old=self.account_envelope(records,"standard")+self.standard_result()
        self.assertEqual(len(account_raw(old,"standard",expected_native="0")),2)
        with self.assertRaises(ValueError):account_raw(old,"standard",expected_native="0",expected_ime=True)
        tail=" fixtureImeCommits=8 imeRestored=true stockHandwriting=NOT_RUN"
        actual=self.account_envelope([r+tail if r.startswith("ACCOUNT_UI account-") else r for r in records],"standard")+self.standard_result()
        self.assertEqual(len(account_raw(actual,"standard",expected_native="0",expected_ime=True)),2)
        with self.assertRaises(ValueError):account_raw(actual,"standard",expected_native="0")
        for bad in (actual.replace("fixtureImeCommits=8","fixtureImeCommits=7",1),
                    actual.replace("imeRestored=true","imeRestored=false",1),
                    actual.replace("stockHandwriting=NOT_RUN","stockHandwriting=PASS",1),
                    actual.replace(tail,"",1),actual.replace(tail,tail+tail,1)):
            with self.assertRaises(ValueError):account_raw(bad,"standard",expected_native="0",expected_ime=True)

    def test_account_native_mask_viewport_and_matrix_identity(self):
        # The old center-only gate accepted a rectangle whose top-right corner is clipped.
        center="point=120,110 ink=90,90,150,130"
        corner="point=170,55 ink=110,25,230,85"
        assert (170-120)**2+(55-120)**2<118**2 and (229-120)**2+(25-120)**2>118**2
        def run(native,square=None,round_=None,expected=None):
            square=square or self.account_records("square","100",native=native)
            round_=round_ or self.account_records("round","180",native=native)
            raw=self.account_envelope(square+round_,"standard")+self.standard_result()
            return account_raw(raw,"standard",expected_native=expected if expected is not None else native)
        # Exactly the same ink is legitimate on a true rectangle in square UI.
        sq=lambda n:[r.replace(center,corner) for r in self.account_records("square","100",native=n)]
        self.assertEqual(len(run("0",sq("0"))),2)
        self.assertEqual(len(run("1")),2)
        for native,square,round_,expected in [
                ("1",sq("1"),None,"1"),("1",None,None,"0"),("0",None,None,"1"),
                ("0",None,[r.replace(center,corner) for r in self.account_records("round","180")],"0"),
                ("0",[r.replace("native=0","native=1",1) if i==1 else r for i,r in enumerate(sq("0"))],None,"0"),
                ("1",[r.replace("logical=0","logical=1") for r in self.account_records("square","100",native="1")],None,"1"),
                ("0",[r.replace("viewport=0,20,240,240","viewport=0,95,240,240") for r in sq("0")],None,"0"),
                ("0",[r.replace("point=170,55","point=5,55") for r in sq("0")],None,"0"),
                ("0",None,None,"")]:
            with self.assertRaises(ValueError):run(native,square,round_,expected)

    def test_account_raw_binding_and_decoded_nonblank_opaque_pixels(self):
        import hashlib,struct,zlib
        def png(kind="good",width=240,height=240):
            def chunk(tag,data):return struct.pack(">I",len(data))+tag+data+struct.pack(">I",zlib.crc32(tag+data))
            rows=[]
            for y in range(height):
                row=bytearray([0])
                for x in range(width):
                    value=220 if kind!="black" and (x+y)%2 else 4 if kind!="black" else 0
                    row.extend((value,value,value,128 if kind=="transparent" and x==100 and y==100 else 255))
                rows.append(row)
            return (b"\x89PNG\r\n\x1a\n"+chunk(b"IHDR",struct.pack(">IIBBBBB",width,height,8,6,0,0,0))+
                    chunk(b"IDAT",zlib.compress(b"".join(rows)))+chunk(b"IEND",b""))
        with tempfile.TemporaryDirectory() as temp:
            folder=Path(temp);sidecar=folder/"account.txt";raw=folder/"raw.txt"
            valid=png();digest=hashlib.sha256(valid).hexdigest()
            digests={stage:(digest,digest) for stage in ACCOUNT_STAGES}
            for stage in ACCOUNT_STAGES:
                for suffix in ("-first",""):
                    (folder/f"hiwear-account-square-100-{stage}{suffix}.png").write_bytes(valid)
            round_records=self.account_records("round","180",digests)
            def bind(d):
                records=self.account_records("square","100",d)
                sidecar.write_text("\n".join(records)+"\n")
                raw.write_text(self.account_envelope(round_records+records,"standard")+self.standard_result())
            bind(digests)
            verify_account_files(folder,sidecar,raw,"square","100","standard","0")
            # Still-real opaque PNGs and matching sidecar cannot authorize post-result or
            # malformed raw receipts. The temporal boundary is an independent required gate.
            normal_raw=raw.read_text();progress=normal_raw.split("INSTRUMENTATION_RESULT: stream=",1)[0]
            terminal=self.standard_result()
            result_only=terminal.rsplit("INSTRUMENTATION_CODE: -1",1)[0]
            for wrong in (result_only+progress+"INSTRUMENTATION_CODE: -1\n",
                          normal_raw.replace("INSTRUMENTATION_CODE: -1","ACCOUNT_UI_FRAM\nINSTRUMENTATION_CODE: -1"),
                          normal_raw.replace("window=31","window=2147483647")):
                raw.write_text(wrong)
                with self.assertRaises(ValueError):verify_account_files(folder,sidecar,raw,"square","100","standard","0")
            raw.write_text(normal_raw)
            sidecar.write_text(sidecar.read_text().replace("contrast=50,45","contrast=51,45",1))
            with self.assertRaisesRegex(ValueError,"differs from exact raw"):verify_account_files(folder,sidecar,raw,"square","100","standard","0")
            for variant in (png("black"),png("transparent"),png(width=239)):
                (folder/"hiwear-account-square-100-remember-first.png").write_bytes(variant)
                altered=dict(digests);altered["remember"]=(hashlib.sha256(variant).hexdigest(),digest)
                bind(altered)
                with self.assertRaises(ValueError):verify_account_files(folder,sidecar,raw,"square","100","standard","0")

    @staticmethod
    def hiwear_shape_records(shape, scale, hashes=None):
        records=[]
        for j,stage in enumerate(("entry","before","loaded","bottom")):
            first,second=hashes[j] if hashes else (str(j+1)*64,str(j+5)*64)
            owner,window=(111,41) if j==0 else (222,42)
            records.append(f"HIWEAR_FRAME {shape}-{scale} {stage} sha={first},{second} px=240x240 "
                           f"owner={owner} window={window} ink=40,70,190,95 q=555,678 contrast=35,42 scroll={50*j}")
        records.append(f"HIWEAR_MANUAL {shape}-{scale} reads=4 explicit=true denial=true retired=true "
                       "touch=true crown=true density=160 owners=311,322,333 restored=true")
        return records

    def test_runner_failure_identifies_stage_without_message_or_untrusted_frames(self):
        result = "INSTRUMENTATION_RESULT: stream=FAIL: java.lang.AssertionError: secret\n"
        frame = "\tat com.RobinNotBad.BiliClient.ui.Example.secret(HiwearManualAnnouncementContract.java:171)\n"
        for raw, category in (("", "missing"), (result * 2, "multiple"),
                              (result.replace("FAIL", "INVALID"), "unexpected"),
                              (result + frame.replace("HiwearManualAnnouncementContract", "secret"),
                               "runner-fail frames=unavailable"),
                              (result + frame * 6, "runner-fail frames=" +
                               ",".join(["HiwearManualAnnouncementContract:171"] * 4))):
            with self.assertRaises(ValueError) as error:
                verify_result(raw, "21", "hiwear-manual", "180")
            self.assertEqual(str(error.exception),
                             "missing or ambiguous runner result api=21 suite=hiwear-manual scale=180 " + category)

    def test_codename_diagnostic_only_reports_known_flags_and_frames(self):
        flags = ("focus=false,resumed=true,destroyed=false,attached=true,sameToken=true,"
                 "warningAck=false,finishing=false,visibleRequired=false")
        raw = ("INSTRUMENTATION_RESULT: stream=FAIL: secret," + flags + ",activePackage=secret\n"
               " at com.RobinNotBad.BiliClient.ui.CodenameAcceptance.awaitView(CodenameAcceptance.java:230)\n")
        for payload, detail in ((raw, " " + flags), (raw.replace("resumed=true", "resumed=secret"), "")):
            with self.assertRaises(ValueError) as error:
                verify_result(payload, "28", "codename", "180")
            self.assertEqual(str(error.exception), "missing or ambiguous runner result api=28 suite=codename "
                             "scale=180 runner-fail frames=CodenameAcceptance:230" + detail)

    def test_hiwear_manual_requires_both_real_shape_receipts(self):
        for api in ("19","21","28"):
            for scale in ("100","180"):
                body="".join("INSTRUMENTATION_STATUS: stream="+record+"\nINSTRUMENTATION_STATUS_CODE: 0\n"
                             for shape in ("square","round") for record in self.hiwear_shape_records(shape,scale))
                terminal=self.transcript("hiwear-manual",api,scale);good=body+terminal
                verify_result(good,api,"hiwear-manual",scale)
                for bad in (good.replace("round-","square-",1),good.replace("reads=4","reads=5",1),
                            good.replace("retired=true","retired=false",1),good.replace("crown=true","crown=false",1),
                            good.replace("q=555","q=100",1),good.replace("px=240x240","px=320x240",1),
                            good.replace("owners=311,322,333","owners=311,311,333",1),
                            good.replace("owner=222 window=42","owner=111 window=42",1),
                            good.replace("sha="+"2"*64,"sha="+"1"*64,1),
                            terminal,body+"HIWEAR_FRAME\n"+terminal,
                            body+"INSTRUMENTATION_STATUS_CODE: 0\n"+terminal,
                            body+"INSTRUMENTATION_STATUS: stream=unknown HIWEAR_OTHER\nINSTRUMENTATION_STATUS_CODE: 0\n"+terminal,
                            body+"INSTRUMENTATION_STATUS: stream=HIWEAR_MANUAL square-100\nINSTRUMENTATION_STATUS_CODE: 0\n"+terminal,
                            good.replace("INSTRUMENTATION_RESULT:", "INSTRUMENTATION_STATUS_CODE: 0\nINSTRUMENTATION_RESULT:",1),
                            good.replace("INSTRUMENTATION_STATUS_CODE: 0","INSTRUMENTATION_STATUS_CODE: 2",1)):
                    with self.assertRaises(ValueError):
                        verify_result(bad,api,"hiwear-manual",scale)

    @staticmethod
    def png(color):
        import struct,zlib
        def chunk(kind,value):
            return struct.pack(">I",len(value))+kind+value+struct.pack(">I",zlib.crc32(kind+value))
        return (b"\x89PNG\r\n\x1a\n"+chunk(b"IHDR",struct.pack(">IIBBBBB",240,240,8,2,0,0,0))
                +chunk(b"IDAT",zlib.compress((b"\0"+bytes(color)*240)*240))+chunk(b"IEND",b""))

    def test_hiwear_transfer(self):
        import base64
        import hashlib
        import subprocess
        from unittest.mock import patch
        from evidence_transfer import transfer

        original = self.png((1, 2, 3))
        damaged = original[:-13] + bytes([original[-13] ^ 1]) + original[-12:]
        digest = hashlib.sha256(original).hexdigest()
        bad_digest = hashlib.sha256(damaged).hexdigest()
        app = "com.RobinNotBad.BiliClient.re.test"
        def encode(data):
            return base64.b64encode(data) + b":HIWEAR_EXIT=0\n"
        bad, good = encode(damaged), encode(original)
        wrong = encode(self.png((7, 8, 9)))
        for expected, replies, calls, success in (
                (digest, [good], 1, True),
                (digest, [good[:-1] + b"\r\n"], 1, True),
                (digest, [good[:-1] + b"\r\r\n"], 1, True),
                (digest, [base64.b64encode(original)], 1, False),
                (digest, [bad[:-2] + b"1\n", good], 1, False),
                (digest, [good + b":HIWEAR_EXIT=0\n"], 1, False),
                (digest, [good[:30] + b"\r\n" + good[30:]], 1, False),
                (digest, [bad, good[:-2] + b"1\n"], 2, False),
                (digest, [bad, good], 2, True),
                (digest, [bad, bad, good], 2, False),
                (bad_digest, [bad, good], 1, False),
                (digest, [wrong, good], 1, False),
                (digest, [bad, wrong], 2, False),
                (digest, [b"", good], 1, False),
                (digest, [b"cat: error", good], 1, False),
                (digest, [subprocess.CalledProcessError(1, "adb"), good], 1, False)):
            with self.subTest(expected=expected, calls=calls), tempfile.TemporaryDirectory() as directory:
                folder = Path(directory)
                body = "".join("INSTRUMENTATION_STATUS: stream=" + record + "\nINSTRUMENTATION_STATUS_CODE: 0\n"
                               for shape in ("square", "round")
                               for record in self.hiwear_shape_records(shape, "100"))
                (folder / "hiwear-manual-100.txt").write_text(
                    body.replace("5"*64, expected, 1) + self.transcript("hiwear-manual", "21", "100"))
                target = folder / "hiwear-square-100-entry.png"
                args = folder, app, "21", "square", "100", "entry"
                with patch("subprocess.check_output", side_effect=replies) as read:
                    if success:
                        transfer(*args)
                        self.assertEqual(target.read_bytes(), original)
                    else:
                        with self.assertRaises((ValueError, subprocess.CalledProcessError)):
                            transfer(*args)
                        self.assertFalse(target.exists())
                    self.assertEqual(read.call_count, calls)
                    for call in read.call_args_list:
                        self.assertEqual(call.args[0], ["adb", "shell",
                            f"run-as {app} cat files/hiwear-manual/{target.name}.b64; echo :HIWEAR_EXIT=$?"])
                    if calls == 2:
                        record = json.loads((folder / f"{target.name}.read-1.json").read_text())
                        self.assertEqual(record["received"], bad_digest)

    def test_hiwear_actual_png_digest_and_dimension_binding(self):
        import hashlib
        png = self.png
        with tempfile.TemporaryDirectory() as directory:
            folder=Path(directory);hashes=[]
            for j,stage in enumerate(("entry","before","loaded","bottom")):
                pair=[]
                for k,suffix in enumerate(("-first","")):
                    data=png((j*40,k*60,122));file=folder/f"hiwear-square-100-{stage}{suffix}.png"
                    file.write_bytes(data);pair.append(hashlib.sha256(data).hexdigest())
                hashes.append(pair)
            receipt=folder/"receipt.txt"
            good="\n".join(self.hiwear_shape_records("square","100",hashes))+"\n"
            receipt.write_text(good);verify_hiwear_files(folder,receipt,"square","100")
            path=folder/"hiwear-square-100-entry.png"
            data=path.read_bytes();path.write_bytes(png((0,33,122)))
            with self.assertRaises(ValueError):verify_hiwear_files(folder,receipt,"square","100")
            path.write_bytes(data);receipt.write_text(good.replace("px=240x240","px=320x240"))
            with self.assertRaises(ValueError):verify_hiwear_files(folder,receipt,"square","100")
            receipt.write_text(good)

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

    def test_wear_done_and_cancel_pngs_are_bound_to_the_actual_ime_receipts(self):
        import hashlib
        import struct
        import zlib
        def chunk(tag, payload):
            return struct.pack(">I", len(payload)) + tag + payload + struct.pack(">I", zlib.crc32(tag + payload))
        def png(rgb):
            return (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", struct.pack(">2I5B", 320, 320, 8, 2, 0, 0, 0))
                    + chunk(b"IDAT", zlib.compress((b"\0" + rgb * 320) * 320)) + chunk(b"IEND", b""))
        actual, stale = png(b"\x22\x33\x44"), png(b"\x22\x33\x45")
        good = self.transcript("rotary-sensitivity", "28", "180").replace("a"*64, hashlib.sha256(actual).hexdigest())
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            for tier in ("detail", "comment", "general"):
                for suffix in ("", "-label", "-reopened", "-ime-done") + (("-ime-cancel", "-cancel-editor") if tier == "detail" else ()):
                    (folder / ("rotary-legacy-" + tier + suffix + ".png")).write_bytes(actual)
            # Synthetic route receipt generated by the independent mock guest
            # command path; never represents a physical device result.
            from test_wear_ime import Guest
            from wear_ime import prepare, restore
            route = folder / "wear-ime-route.json"
            guest = Guest()
            prepare(route, guest); restore(route, guest)
            verify_rotary_screenshots(good, "28", folder)
            valid_route = route.read_text()
            route.unlink()
            with self.assertRaises((OSError, ValueError)): verify_rotary_screenshots(good, "28", folder)
            route.write_text(valid_route)
            wrong = json.loads(valid_route); wrong["state"] = "prepared"
            route.write_text(json.dumps(wrong))
            with self.assertRaises(ValueError): verify_rotary_screenshots(good, "28", folder)
            route.write_text(valid_route)
            for name in ("rotary-legacy-general-ime-done.png", "rotary-legacy-detail-ime-cancel.png", "rotary-legacy-detail-cancel-editor.png"):
                (folder/name).write_bytes(stale)
                with self.assertRaises(ValueError): verify_rotary_screenshots(good, "28", folder)
                (folder/name).write_bytes(actual)

    def test_wear_rotary_requires_physical_ime_done_and_separate_empty_cancel(self):
        good = self.transcript("rotary-sensitivity", "28", "180")
        verify_result(good, "28", "rotary-sensitivity", "180")
        for bad in (good.replace("imeDone=true", "imeDone=false", 1),
                    good.replace("imeDoneBuffered=999", "imeDoneBuffered=99", 1),
                    good.replace("imeDoneAppBefore=50", "imeDoneAppBefore=999", 1),
                    good.replace("imeDeleteTouches=2", "imeDeleteTouches=1", 1),
                    good.replace("imeCancelBuffered=empty", "imeCancelBuffered=9", 1),
                    good.replace("imeCancelAppBefore=50", "imeCancelAppBefore=0", 1),
                    good.replace("imeCancelAfterDismissal=50", "imeCancelAfterDismissal=0", 1),
                    good.replace("imeCommitted=999", "imeCommitted=50", 1),
                    good.replace("imeWindowClosed=true", "imeWindowClosed=false", 1),
                    good.replace("imeDonePoint=160,160", "imeDonePoint=320,160", 1),
                    good.replace("imeDoneWindowPackage=com.RobinNotBad.BiliClient.re.test.test", "imeDoneWindowPackage=com.google.android.apps.handwriting.ime", 1),
                    good.replace("imeDoneComponent=com.RobinNotBad.BiliClient.re.test.test/com.RobinNotBad.BiliClient.ui.RotaryFixtureImeService", "imeDoneComponent=com.RobinNotBad.BiliClient.re.test.test/com.RobinNotBad.BiliClient.ui.OtherIme", 1),
                    good.replace("imeCancelWindowPackage=com.RobinNotBad.BiliClient.re.test.test", "imeCancelWindowPackage=com.android.inputmethod.latin", 1),
                    good.replace("imeCancelDelete=true", "imeCancelDelete=false", 1),
                    good.replace("wearCancelProof", "missingCancelProof", 1),
                    good.replace("ownerAtPause=null", "ownerAtPause=150", 1),
                    good.replace("imeCancelOld=50", "imeCancelOld=150", 1),
                    good.replace("imeCancelSha=" + "a"*64, "imeCancelSha=" + "a"*63, 1),
                    good.replace("cancelEditorGlyphs=2", "cancelEditorGlyphs=1", 1),
                    good.replace("cancelEditorFrames=2", "cancelEditorFrames=1", 1),
                    good.replace("cancelEditorCorr=681", "cancelEditorCorr=449", 1),
                    good.replace("cancelEditorTitleCorr=715", "cancelEditorTitleCorr=449", 1),
                    good.replace("cancelEditorFrame=320x320", "cancelEditorFrame=320x240", 1),
                    good.replace("cancelEditorSha=" + "a"*64, "cancelEditorSha=" + "a"*63, 1),
                    good.replace("firstWindowBounds=[0,0][320,320];", "firstWindowBounds=none", 1),
                    good.replace("windowDismissed=true", "windowDismissed=false", 1)):
            with self.subTest(output=bad[:200]), self.assertRaises(ValueError):
                verify_result(bad, "28", "rotary-sensitivity", "180")

    def test_wear_actual_owned_raw_callback_and_ordered_normalization_or_focused_raw(self):
        good = self.transcript("rotary-sensitivity", "28", "180")
        verify_result(good, "28", "rotary-sensitivity", "180")
        # Each tier independently can remain focused until the old mandatory
        # physical Back/pause/disk/reopen checks; mixing actual paths is legal.
        for mask in range(1, 8):
            actual = good
            for bit, (raw, stored) in enumerate((("999", "150"), ("55", "55"), ("3", "10"))):
                if mask & (1 << bit):
                    actual = actual.replace(self.wear_edit_receipt(raw, stored),
                                            self.wear_edit_receipt(raw, stored, focused=True), 1)
            verify_result(actual, "28", "rotary-sensitivity", "180")

        detail = self.wear_edit_receipt("999", "150")
        events = detail.split("=", 1)[1].split(";")
        def receipt(samples):
            return "wearEditWitness=" + ";".join(samples)
        def changed(index, field, value):
            new = events[:]
            parts = new[index].split(",")
            parts[field] = value
            new[index] = ",".join(parts)
            return receipt(new)
        bad = ["", "wearEditWitness=999", "wearEditWitness=999,150", "wearEditWitness=expected-only",
               receipt(events[1:]), receipt(events[:1] + events[2:]),
               receipt(events[:1] + [events[2], events[1]] + events[3:]),
               receipt(events[:2] + [events[3], events[2]] + events[4:]),
               receipt(events[:4] + [events[5], events[4]]), receipt(events + [events[-1]]),
               receipt(events[:2] + [events[1]] + events[2:]),
               changed(1, 1, "150"), changed(1, 2, "9999"), changed(1, 3, "0"),
               changed(1, 12, "150"), changed(1, 13, "150"), changed(2, 1, "999"),
               changed(2, 12, "150"), changed(3, 13, "149"), changed(4, 3, "1"),
               changed(5, 0, "expected"), changed(5, 12, "unset")]
        for field in range(4, 12):
            for stage in (0, 1, 2, 3, 4, 5):
                bad.append(changed(stage, field, "0"))
        for invalid in bad:
            with self.subTest(receipt=invalid), self.assertRaises(ValueError):
                verify_result(good.replace(detail, invalid, 1), "28", "rotary-sensitivity", "180")

        # A focus-retained snapshot still requires the independent armed raw
        # callback and no selected-tier persistence before the real Back.
        focused = self.wear_edit_receipt("999", "150", focused=True)
        for invalid in (focused.replace("text,999,999", "text,150,150", 1),
                        focused.replace("after,999,999", "after,150,150", 1),
                        focused.replace("unset,unset", "150,150", 1),
                        focused.replace(";text,999,999,1,1,1,1,1,1,1,1,1,unset,unset", "")):
            with self.assertRaises(ValueError):
                verify_result(good.replace(detail, invalid, 1), "28", "rotary-sensitivity", "180")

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
        names = ["defaults", "wbi-default", "legacy-short", "legacy-next", "invalid-no-request", "denial-no-fallback",
                  "comment-end-viewport", "dynamic-end-viewport"]
        good = "".join("INSTRUMENTATION_STATUS: stream=COMMENT_PAGING_STAGE " + name + "\nINSTRUMENTATION_STATUS_CODE: 0\n" for name in names)
        good += self.transcript("comment-paging")
        verify_result(good, "19", "comment-paging", "100")
        for bad in (self.transcript("comment-paging"), good.replace("legacy-next", "legacy-short"),
                    good.replace("comment-end-viewport", "dynamic-end-viewport"),
                    good.replace("denial-no-fallback", "fallback"), good.replace("CODE: -1", "CODE: 0")):
            with self.assertRaises(ValueError):
                verify_result(bad, "19", "comment-paging", "100")

    def test_reject_incomplete_or_conflicting_results(self):
        good = self.transcript()
        for bad in ("", good.replace("SDK 19", "SDK 21"), good.replace("stream=PASS", "stream=FAIL"),
                    good.replace("INSTRUMENTATION_CODE: -1", ""), good.replace("CODE: -1", "CODE: 0"),
                    good + "INSTRUMENTATION_CODE: -1\n", good.replace("CODE: 0", "CODE: -2"),
                    good.replace("captured about", "captured page"), good.replace("captured clannad-family", "captured clannad-about"),
                    good.replace("codename-100", "codename-180"),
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

    @staticmethod
    def pair_fixture(folder, attempt="1"):
        env = dict(GITHUB_EVENT_NAME="pull_request", GITHUB_REF="refs/pull/211/merge", GITHUB_SHA="a"*40,
                   GITHUB_REPOSITORY="o/r", GITHUB_RUN_ID="8", GITHUB_RUN_ATTEMPT=attempt)
        event = {"number": 211, "pull_request": {"head": {"sha": "b"*40}, "base": {"sha": "c"*40, "ref": "main"}}}
        raw = "tree " + "d"*40 + "\nparent " + "c"*40 + "\nparent " + "b"*40 + "\n\ncommit message"
        (folder/"app-debug.apk").write_bytes(b"synthetic application")
        (folder/"app-debug-androidTest.apk").write_bytes(b"synthetic test")
        data = subject(folder, env, event, "a"*40, raw)
        (folder/"subject.json").write_bytes(canonical_subject(data))
        outputs = producer_outputs(data)
        # Actual successful uploader action supplies immutable ID/ZIP digest.
        # These literal synthetic fixture values exercise host receipt binding,
        # not a claim that a remote runner/archive has been exercised.
        env.update(PAIR_PRODUCER_ATTEMPT=outputs["producer_attempt"], PAIR_SUBJECT_SHA256=outputs["subject_sha256"],
                   PAIR_ARTIFACT_ID="12345", PAIR_ARTIFACT_DIGEST="e"*64)
        return env, event, raw, data

    def test_stale_pair_lineage_must_be_reproved_and_not_relabelled(self):
        import copy
        import hashlib
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            env, event, raw, exact = self.pair_fixture(folder)
            self.assertNotIn("lineage", exact)
            newer = "f" * 40
            stale_raw = raw.replace("parent " + "c" * 40, "parent " + newer)
            lineage = {"identity": "VERIFIED_STALE_BASE", "event_base": "c" * 40,
                       "actual_base": newer, "event_head": "b" * 40,
                       "tested_merge": "a" * 40, "merge_authorized": False}
            with mock.patch.object(evidence, "verified_stale", return_value=lineage) as proof:
                producer = subject(folder, env, event, "a" * 40, stale_raw)
                record = canonical_subject(producer)
                (folder/"subject.json").write_bytes(record)
                env.update(PAIR_SUBJECT_SHA256=hashlib.sha256(record).hexdigest())
                consumer, handoff = verify_pair(folder, env, event, "a" * 40, stale_raw)
                self.assertEqual(producer, consumer)
                self.assertEqual((producer["base"], producer["lineage"]), (newer, lineage))
                self.assertEqual((handoff["base"], handoff["lineage"]), (newer, lineage))
                self.assertEqual(proof.call_count, 2)
            with mock.patch.object(evidence, "verified_stale", side_effect=ValueError("proof missing")):
                with self.assertRaises(ValueError):
                    verify_pair(folder, env, event, "a" * 40, stale_raw)
            # A maliciously recomputed subject digest cannot relabel either
            # base/head/merge or promote tested evidence to authorization.
            bads = [exact]
            for key, value in (("event_base", newer), ("actual_base", "c"*40),
                               ("tested_merge", "b"*40), ("merge_authorized", True)):
                bad = copy.deepcopy(producer)
                bad["lineage"][key] = value
                bads.append(bad)
            missing = copy.deepcopy(producer)
            del missing["lineage"]
            bads.append(missing)
            bads.append(dict(producer, base="c"*40))
            with mock.patch.object(evidence, "verified_stale", return_value=lineage):
                for bad in bads:
                    record = canonical_subject(bad)
                    (folder/"subject.json").write_bytes(record)
                    with self.subTest(bad=bad), self.assertRaises(ValueError):
                        verify_pair(folder, dict(env, PAIR_SUBJECT_SHA256=hashlib.sha256(record).hexdigest()),
                                    event, "a"*40, stale_raw)

    def test_legacy_pair_first_attempt_and_partial_retry_share_exact_successful_producer(self):
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            env, event, raw, first = self.pair_fixture(folder)
            data, receipt = verify_pair(folder, env, event, "a"*40, raw)
            self.assertEqual(first, data)
            self.assertEqual((receipt["producer_attempt"], receipt["device_attempt"], receipt["artifact_name"],
                              receipt["artifact_id"], receipt["artifact_digest"]),
                             ("1", "1", "legacy-resources-pair-1", "12345", "e"*64))
            retry = dict(env, GITHUB_RUN_ATTEMPT="2")
            again, receipt2 = verify_pair(folder, retry, event, "a"*40, raw)
            self.assertEqual(first, again)
            self.assertEqual(receipt2, dict(receipt, device_attempt="2"))
            # In a full retry the successful new pair publishes its own attempt
            # and identity; old attempt1 outputs must not accept its manifest.
            rebuilt_env, event, raw, rebuilt = self.pair_fixture(folder, "2")
            rebuilt_env.update(PAIR_ARTIFACT_ID="67890", PAIR_ARTIFACT_DIGEST="f"*64)
            actual, new_receipt = verify_pair(folder, rebuilt_env, event, "a"*40, raw)
            self.assertEqual(rebuilt, actual)
            self.assertEqual((new_receipt["producer_attempt"], new_receipt["device_attempt"], new_receipt["artifact_id"]),
                             ("2", "2", "67890"))
            with self.assertRaises(ValueError): verify_pair(folder, retry, event, "a"*40, raw)

    def test_legacy_pair_producer_outputs_fail_closed_before_download(self):
        with tempfile.TemporaryDirectory() as tmp:
            env, _, _, _ = self.pair_fixture(Path(tmp))
            for key in ("PAIR_PRODUCER_ATTEMPT", "PAIR_ARTIFACT_ID", "PAIR_ARTIFACT_DIGEST", "PAIR_SUBJECT_SHA256"):
                missing = dict(env); del missing[key]
                with self.subTest(key=key), self.assertRaises(ValueError): producer_binding(missing)
            for key, values in (("PAIR_PRODUCER_ATTEMPT", ("", "0", "2", "01", "1,2")),
                                ("PAIR_ARTIFACT_ID", ("", "0", "12,34", "012", " 12", "9007199254740992")),
                                ("PAIR_ARTIFACT_DIGEST", ("", "f"*63, "x"*64)),
                                ("PAIR_SUBJECT_SHA256", ("", "f"*63, "x"*64)),
                                ("GITHUB_RUN_ATTEMPT", ("", "0", "01")),
                                ("GITHUB_RUN_ID", ("", "08", "other-run"))):
                for value in values:
                    with self.subTest(key=key, value=value), self.assertRaises(ValueError):
                        producer_binding(dict(env, **{key: value}))

    def test_legacy_pair_rejects_wrong_commit_or_run_and_modified_or_missing_pair(self):
        import hashlib
        with tempfile.TemporaryDirectory() as tmp:
            p = Path(tmp); env, event, raw, data = self.pair_fixture(p)
            retry = dict(env, GITHUB_RUN_ATTEMPT="2")
            for changed in (dict(retry, GITHUB_RUN_ID="9"), dict(retry, GITHUB_REPOSITORY="other/repo"),
                            dict(retry, GITHUB_SHA="e"*40), dict(retry, GITHUB_REF="refs/pull/212/merge"),
                            dict(retry, PAIR_PRODUCER_ATTEMPT="2"), dict(retry, PAIR_SUBJECT_SHA256="f"*64)):
                with self.subTest(env=changed), self.assertRaises(ValueError): verify_pair(p, changed, event, "a"*40, raw)
            for changed_raw in (raw.replace("tree " + "d"*40, "tree " + "e"*40),
                                raw.replace("parent " + "c"*40, "parent " + "f"*40)):
                with self.assertRaises(ValueError): verify_pair(p, retry, event, "a"*40, changed_raw)
            for which in ("app-debug.apk", "app-debug-androidTest.apk"):
                path = p/which; original = path.read_bytes(); path.write_bytes(b"other APK")
                with self.assertRaises(ValueError): verify_pair(p, retry, event, "a"*40, raw)
                path.unlink()
                with self.assertRaises(ValueError): verify_pair(p, retry, event, "a"*40, raw)
                path.write_bytes(original)
            subject_file = p/"subject.json"; record = subject_file.read_bytes()
            # A semantically equivalent but altered manifest is not the exact
            # producer receipt, even if a substituted digest is supplied.
            altered = record + b"\n"
            subject_file.write_bytes(altered)
            with self.assertRaises(ValueError):
                verify_pair(p, dict(retry, PAIR_SUBJECT_SHA256=hashlib.sha256(altered).hexdigest()), event, "a"*40, raw)
            subject_file.unlink()
            with self.assertRaises(ValueError): verify_pair(p, retry, event, "a"*40, raw)
            subject_file.write_bytes(record)
            extra = p/"stale-pair.apk"; extra.write_bytes(b"old")
            with self.assertRaises(ValueError): verify_pair(p, retry, event, "a"*40, raw)
            extra.unlink(); verify_pair(p, retry, event, "a"*40, raw)

    def test_legacy_pair_cli_build_and_retry_on_exact_synthetic_git_merge(self):
        import hashlib
        import json
        import os
        import subprocess
        import sys
        script = Path(__file__).with_name("evidence.py").resolve()
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            env = dict(os.environ, GIT_CONFIG_NOSYSTEM="1", GIT_CONFIG_GLOBAL=os.devnull,
                       GIT_AUTHOR_NAME="Host fixture", GIT_AUTHOR_EMAIL="fixture@example.invalid",
                       GIT_COMMITTER_NAME="Host fixture", GIT_COMMITTER_EMAIL="fixture@example.invalid")
            def git(*args, content=None):
                return subprocess.check_output(["git", *args], cwd=root, env=env, input=content).decode().strip()
            git("init", "-q")
            tree = git("mktree", content=b"")
            base = git("commit-tree", tree, "-m", "fixture base")
            head = git("commit-tree", tree, "-p", base, "-m", "fixture head")
            merge = git("commit-tree", tree, "-p", base, "-p", head, "-m", "fixture merge")
            git("update-ref", "refs/heads/fixture", merge)
            git("symbolic-ref", "HEAD", "refs/heads/fixture")
            pair = root/"pair"; pair.mkdir()
            (pair/"app-debug.apk").write_bytes(b"synthetic app APK")
            (pair/"app-debug-androidTest.apk").write_bytes(b"synthetic test APK")
            event = root/"event.json"
            event.write_text(json.dumps({"number": 211, "pull_request": {"head": {"sha": head}, "base": {"sha": base, "ref": "main"}}}))
            outputs = root/"outputs.txt"
            env.update(GITHUB_EVENT_NAME="pull_request", GITHUB_REF="refs/pull/211/merge", GITHUB_SHA=merge,
                       GITHUB_REPOSITORY="o/r", GITHUB_RUN_ID="8", GITHUB_RUN_ATTEMPT="1",
                       GITHUB_EVENT_PATH=str(event), GITHUB_OUTPUT=str(outputs))
            def cli(args, current, expect_success=True):
                run = subprocess.run([sys.executable, "-B", str(script), *args], cwd=root, env=current,
                                     capture_output=True, text=True, timeout=10)
                self.assertEqual(run.returncode == 0, expect_success, run.stderr)
            cli(["preflight"], env)
            cli(["build", "pair"], env)
            values = dict(line.split("=", 1) for line in outputs.read_text().splitlines())
            record = (pair/"subject.json").read_bytes()
            self.assertEqual(values, {"producer_attempt": "1", "subject_sha256": hashlib.sha256(record).hexdigest()})
            # Simulate only the official successful upload action's outputs; the
            # actual workflow download-action uses this immutable current-run ID.
            retry = dict(env, GITHUB_RUN_ATTEMPT="2", PAIR_PRODUCER_ATTEMPT=values["producer_attempt"],
                         PAIR_SUBJECT_SHA256=values["subject_sha256"], PAIR_ARTIFACT_ID="12345", PAIR_ARTIFACT_DIGEST="e"*64)
            cli(["producer"], retry)
            cli(["verify", "pair", "handoff.json"], retry)
            handoff = json.loads((root/"handoff.json").read_text())
            self.assertEqual((handoff["producer_attempt"], handoff["device_attempt"], handoff["run"], handoff["merge"], handoff["tree"],
                              handoff["base"], handoff["head"], handoff["artifact_id"]),
                             ("1", "2", "8", merge, tree, base, head, "12345"))
            self.assertEqual(record, (pair/"subject.json").read_bytes())
            missing = dict(retry); del missing["PAIR_ARTIFACT_ID"]
            cli(["producer"], missing, False)
            cli(["verify", "pair", "bad.json"], dict(retry, GITHUB_RUN_ID="9"), False)
            self.assertFalse((root/"bad.json").exists())
            # The ordinary exact event path must refuse local graph rewrites
            # as well, even when replacement headers themselves look valid.
            replacement = git("commit-tree", tree, "-p", base, "-p", head, "-m", "replacement")
            git("replace", merge, replacement)
            cli(["preflight"], env, False)
            cli(["verify", "pair", "bad-replacement.json"], retry, False)
            self.assertFalse((root/"bad-replacement.json").exists())
            git("replace", "-d", merge)  # fixture teardown only
            graft = root/".git/info/grafts"
            graft.write_text(merge + " " + head + "\n")
            cli(["preflight"], env, False)
            cli(["verify", "pair", "bad-graft.json"], retry, False)
            self.assertFalse((root/"bad-graft.json").exists())
            self.assertEqual(graft.read_text(), merge + " " + head + "\n")
            graft.unlink()
            git("update-ref", "refs/heads/fixture", head)
            cli(["verify", "pair", "bad-checkout.json"], retry, False)
            self.assertFalse((root/"bad-checkout.json").exists())

    def test_legacy_pair_workflow_selects_only_successful_producer_id(self):
        # Inspect the actual checked-in workflow, not a second copy of the
        # selection algorithm. No dependency on external YAML Python packages.
        workflow = (Path(__file__).resolve().parents[2]/".github/workflows/legacy-resource-compat.yml").read_text()
        pair, device = workflow.split("\n  device:\n", 1)
        for expected in ("producer_attempt: ${{ steps.build_pair.outputs.producer_attempt }}",
                         "subject_sha256: ${{ steps.build_pair.outputs.subject_sha256 }}",
                         "artifact_id: ${{ steps.upload_pair.outputs.artifact-id }}",
                         "artifact_digest: ${{ steps.upload_pair.outputs.artifact-digest }}",
                         "name: legacy-resources-pair-${{ steps.build_pair.outputs.producer_attempt }}", "overwrite: false"):
            self.assertIn(expected, pair)
        for expected in ("PAIR_PRODUCER_ATTEMPT: ${{ needs.pair.outputs.producer_attempt }}",
                         "PAIR_SUBJECT_SHA256: ${{ needs.pair.outputs.subject_sha256 }}",
                         "PAIR_ARTIFACT_ID: ${{ needs.pair.outputs.artifact_id }}",
                         "PAIR_ARTIFACT_DIGEST: ${{ needs.pair.outputs.artifact_digest }}",
                         "artifact-ids: ${{ needs.pair.outputs.artifact_id }}", "merge-multiple: true"):
            self.assertIn(expected, device)
        self.assertLess(device.index("evidence.py producer"), device.index("actions/download-artifact@v4"))
        self.assertEqual(device.count("actions/download-artifact@v4"), 1)
        self.assertNotIn("name: legacy-resources-pair-${{ github.run_attempt }}", device)
        self.assertNotIn("github-token:", device)
        self.assertNotIn("pattern:", device)
        self.assertNotIn("run-id:", device)
        runner = Path(__file__).with_name("device.sh").read_text()
        self.assertLess(runner.index("evidence.py verify pair legacy-evidence/handoff.json"), runner.index("sdkmanager --install"))
