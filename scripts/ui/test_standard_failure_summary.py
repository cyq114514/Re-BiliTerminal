"""Real original-suite method attribution, separate from merge/test verdicts."""
import json
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch
from xml.sax.saxutils import escape, quoteattr

import standard_failure_summary as s

UI = s.BASE + "ui."
SMOKE = UI + "UiSmokeTest"
PLAYER = UI + "PlayerResumeDeviceTest"
KNOWN = "playerMoreSortViaActualSettingsAndDrag"
NON_REQUIRED = "textureDrawsNewFramesAfterBackgroundAndManualPauseStaysPaused"

def row(cls, method, kind="", raw=""):
    outcome = f"<{kind} message='SYNTHETIC_PRIVATE'>{escape(raw)}</{kind}>" if kind else ""
    return f'<testcase classname={quoteattr(cls)} name={quoteattr(method)}>{outcome}</testcase>'

def suite(rows, failures=0, errors=0, skipped=0):
    return (f'<testsuites><testsuite name="ui-smoke" tests="{len(rows)}" failures="{failures}" '
            f'errors="{errors}" skipped="{skipped}">' + "".join(rows) +
            "</testsuite></testsuites>").encode("utf-8")

class StandardFailureSummaryTest(unittest.TestCase):
    def setUp(self):
        self.selected = s.selected_methods(SMOKE + "," + PLAYER)

    def test_sort_primary_recreation_receipt_never_emits_window_ids_or_text(self):
        def site(name, statements):
            p=s.SOURCE/"com/RobinNotBad/BiliClient/ui"/(name+".java")
            hits=[i for i,line in enumerate(p.read_text(encoding="utf-8").splitlines(),1)
                  if line.strip() in statements]
            self.assertEqual(len(hits),1)
            return hits[0]
        catch=site("PlayerMoreSortTouch",{
            '}catch(AssertionError missing){throw new AssertionError(missing.getMessage()+" "+detail,missing);}',
            'AssertionError failure = new AssertionError(missing.getMessage()+" "+detail,missing);',
            'AssertionError failure = new AssertionError(missing.getMessage()+" "+detail+visibility,missing);'})
        recreate=site("PlayerMoreSortTouch",{"awaitSortRetired(inst,beforeWindow,null,pages);"})
        call=site("UiSmokeTest",{"PlayerMoreSortTouch.runSettings(inst,1.0f,false);"})
        primary=(f" at {UI}PlayerMoreSortTouch.awaitSortRetired(PlayerMoreSortTouch.java:{catch})\n"
                 f" at {UI}PlayerMoreSortTouch.runSettings(PlayerMoreSortTouch.java:{recreate})\n"
                 f" at {SMOKE}.{KNOWN}(UiSmokeTest.java:{call})\n")
        header=("java.lang.AssertionError: known previous sort Activity/window did not fully retire "
                "old=17 destroyed=true detached=true sameActualDecor=false "
                "oldActivity=-103923 nextActivity=998223 correctOwner=true nextId=18")
        registry=(" expected=AudioPlayerMoreSortActivity decor=18 retired=17 count=2 active=1 focused=1 exact=1 oldPresent=true"
                  " [17/1 layer=2 active=false focus=false bounds=Rect(0, 0 - 384, 384)]"
                  " [18/1 layer=1 active=true focus=true bounds=Rect(0, 0 - 384, 384)]"
                  " windowRoot=18 fresh=true samePackage=true rootVisible=false retiredRootAbsent=true")
        key=(SMOKE,KNOWN)
        trace=header+registry+"\n"+primary
        expected=("sort recreation scale=100 destroyed=true detached=true sameDecor=false correctOwner=true"
                  " nextDefined=true reusedId=false registrySample=true count=2 active=1 focused=1 exact=1"
                  " oldPresent=true rootSample=true fresh=true samePackage=true visible=false retiredRootAbsent=true"
                  " candidateBoundsEmpty=false rootIdMatches=true")
        self.assertEqual(s.sort_recreate_primary(key,trace),expected)
        single = trace.replace("count=2", "count=1").replace("oldPresent=true", "oldPresent=false").replace(
            " [17/1 layer=2 active=false focus=false bounds=Rect(0, 0 - 384, 384)]", "").replace(
            " retiredRootAbsent=true", "")
        empty = single.replace("384, 384", "0, 0")
        suffix = (" [sort-empty-v1 polls=65 hits=61 streak=60 resumed=true"
                  " decorRecheck=true secondEmpty=true]")
        bound = empty.replace("rootVisible=false", "rootVisible=false"+suffix)
        for receipt, target in ((bound, "audio"), (bound.replace("AudioPlayer", "MusicPlayer"), "music"),
                                (bound.replace("streak=60", "streak=0").replace("decorRecheck=true", "decorRecheck=false"), "audio")):
            result, = s.failure_ids(suite([row(*key, "failure", receipt)], failures=1), self.selected)
            self.assertIn("kind=FAIL", result)
            self.assertIn("sort recreation scale=100", result)
            self.assertTrue(result.endswith(" target="+target+receipt.splitlines()[0].split("rootVisible=false")[1]), result)
            self.assertNotIn("nextId=", result)
        for bad in (bound.replace("0, 0 - 0, 0", "0, 0 - 384, 384"), bound.replace("hits=61", "hits=66"),
                    bound.replace("polls=65", "polls=109"), bound.replace("streak=60", "streak=0"),
                    bound.replace("streak=60", "streak=62"), bound.replace("resumed=true", "resumed=false"),
                    bound.replace("windowRoot=18", "windowRoot=19"), bound.replace("detached=true", "detached=false"),
                    bound.replace("secondEmpty=true", "secondEmpty=SECRET"), bound.replace(suffix, suffix*2),
                    bound.replace("rootVisible=false", "rootVisible=true"), header+suffix+"\n"+primary):
            self.assertEqual(s.sort_recreate_primary(key, bad), "")
        high = site("UiSmokeTest", {"PlayerMoreSortTouch.runSettings(inst,1.8f,false);"})
        single = single.replace(f"UiSmokeTest.java:{call}", f"UiSmokeTest.java:{high}")
        for size, empty in (("384, 384", "false"), ("0, 0", "true"), ("0, 384", "true")):
            for root, matches in (("18", "true"), ("19", "false")):
                sample = single.replace("384, 384", size).replace("windowRoot=18", "windowRoot="+root)
                report = s.failure_ids(suite([row(*key,"failure",sample)],failures=1), self.selected)
                self.assertEqual(len(report), 1)
                self.assertIn("kind=FAIL", report[0])
                self.assertIn("sort recreation scale=180", report[0])
                self.assertTrue(report[0].endswith(f" candidateBoundsEmpty={empty} rootIdMatches={matches}"))
                for private in ("windowRoot=", "bounds=", "384", "nextId="):
                    self.assertNotIn(private, report[0])
        witness = (" sortVisibility=local=true refreshed=false oldAbsent=true "
                   "retiredLifecycle=true retiredDetached=true retiredTokenNull=true")
        classified = single.replace("rootVisible=false", "rootVisible=false"+witness)
        self.assertTrue(s.sort_recreate_primary(key, classified).endswith(witness))
        for bad in (classified.replace("count=1", "count=2"), classified.replace("fresh=true", "fresh=false"),
                    classified.replace("local=true", "local=SECRET"), classified.replace("retiredDetached=true","retiredDetached=unknown"),
                    classified.replace(witness,witness+witness), classified.replace("windowRoot=18","windowRoot=19"),
                    trace.replace("retiredRootAbsent=true","retiredRootAbsent=true"+witness)):
            self.assertEqual(s.sort_recreate_primary(key,bad),"")
        no_root = single.replace(" windowRoot=18 fresh=true samePackage=true rootVisible=false", "")
        self.assertTrue(s.sort_recreate_primary(key, no_root).endswith("rootSample=false candidateBoundsEmpty=false"))
        no_match = no_root.replace("exact=1", "exact=0").replace("[18/1", "[19/1")
        self.assertTrue(s.sort_recreate_primary(key, no_match).endswith("rootSample=false"))
        short=header.replace("destroyed=true","destroyed=false").replace("correctOwner=true nextId=18","correctOwner=false nextId=-1")
        self.assertIn("registrySample=false",s.sort_recreate_primary(key,short+"\n"+primary))
        result=s.failure_ids(suite([row(*key,"failure",trace)],failures=1),self.selected)
        self.assertEqual(len(result),1)
        self.assertTrue(result[0].endswith(expected))
        for private in ("998223","-103923","17/1","windowRoot","bounds=Rect","SYNTHETIC_PRIVATE"):
            self.assertNotIn(private,result[0])
        for bad in (trace.replace(f".java:{recreate})", ".java:1)",1),
                    trace.replace(f".java:{catch})", ".java:99999)",1),trace[:-1],
                    trace.replace("old=17 ","old=17 SECRET "),trace.replace("count=2","count=3"),
                    trace.replace("focused=1","focused=2"),trace.replace("retired=17","retired=-1"),
                    trace.replace("oldPresent=true","oldPresent=false"),
                    trace.replace("rootVisible=false","rootVisible=false SECRET"),
                    trace.replace("fresh=true","fresh=unknown"),
                    single.replace("windowRoot=18", "windowRoot=2147483647"),
                    single.replace("windowRoot=18", "windowRoot=-1"),
                    single.replace("windowRoot=18", "windowRoot=18 windowRoot=18"),
                    single.replace("nextActivity=998223", "nextActivity=2147483648"),
                    single.replace("0, 0 - 384", "-2147483648, 0 - 384"),
                    single.replace("[18/1", "[2147483648/1"),
                    single.replace("384, 384", "-1, 384"),
                    single.replace("384, 384", "384, 2147483648"),
                    single.replace("bounds=", "bounds=Rect(0, 0 - 0, 0) bounds="),
                    trace.replace("[17/1", "[18/1").replace("oldPresent=true", "oldPresent=false").replace(
                        " retiredRootAbsent=true", ""),
                    trace.replace("windowRoot=18", "windowRoot=19"),
                    trace.replace("bounds=Rect","bounds=SECRET"),
                    trace.replace("java.lang.AssertionError: ","java.lang.RuntimeException: "),
                    header+registry+"\nCaused by: irrelevant\n"+primary):
            self.assertEqual(s.sort_recreate_primary(key,bad),"")
            rejected=s.failure_ids(suite([row(*key,"failure",bad)],failures=1),self.selected)
            self.assertEqual(len(rejected),1)
            self.assertIn("kind=FAIL",rejected[0])
            self.assertNotIn("sort recreation scale=",rejected[0])
        self.assertEqual(s.sort_recreate_primary((SMOKE,"unrelated"),trace),"")
        encoded=suite([row(*key,"failure",trace)],failures=1).replace(b"\n",b"&#10;",1)
        self.assertNotIn("sort recreation scale=",s.failure_ids(encoded,self.selected)[0])

    def test_switch_only_reports_exact_checked_in_primary_helper_frames(self):
        name = "commentPreferenceSwitchesAreRealAndIndependent"
        helper = "ReplyPreferencesDeviceContract"
        frame = f" at {UI}{helper}.settings({helper}.java:117)\n"
        entry = f" at {SMOKE}.{name}(UiSmokeTest.java:226)\n"
        def report(trace, method=name):
            xml = suite([row(SMOKE, method, "failure", "java.lang.AssertionError: SECRET\n" + trace)], failures=1)
            return s.failure_ids(xml, self.selected)[0]
        self.assertTrue(report(frame + entry).endswith("frames=" + helper + ".java:117,UiSmokeTest.java:226"))
        for other in (frame.replace(UI, "wrong."), frame.replace(":117", ":99999"),
                      frame.replace(".java", "Other.java"), frame.replace(":117", ":0"),
                      frame.rstrip() + " SECRET\n", frame + entry + "Caused by: x\n" + frame.replace(":117", ":119")):
            result = report(other + entry)
            self.assertNotIn("SECRET", result)
            self.assertNotIn(":119", result)
            if "Caused by" not in other:
                self.assertNotIn(helper, result)
        self.assertNotIn(helper, report(frame + entry, KNOWN))
        self.assertNotIn(helper, report(frame))
        self.assertNotIn(helper, report(entry + frame))

    def test_player_more_reports_only_exact_primary_helper_frames(self):
        helper = "PlayerMoreSortTouch"
        frame = f" at {UI}{helper}.await({helper}.java:57)\n"
        entry = f" at {SMOKE}.{KNOWN}(UiSmokeTest.java:190)\n"
        expected = f"Standard failed {SMOKE}#{KNOWN} kind=FAIL frames=UiSmokeTest.java:190"

        def report(trace, method=KNOWN):
            xml = suite([row(SMOKE, method, "failure",
                             "java.lang.AssertionError: SYNTHETIC_PRIVATE\n" + trace)], failures=1)
            out = s.failure_ids(xml, self.selected)[0]
            self.assertNotIn("SYNTHETIC_PRIVATE", out)
            return out

        self.assertEqual(report(frame + entry),
                         f"Standard failed {SMOKE}#{KNOWN} kind=FAIL frames={helper}.java:57,UiSmokeTest.java:190")
        for other in (frame.replace(UI, "wrong."), frame.replace(":57", ":99999"),
                      frame.replace(".java", "Other.java")):
            self.assertEqual(report(other + entry), expected)
        self.assertNotIn(helper, report(frame + entry, "commentPreferenceSwitchesAreRealAndIndependent"))
        self.assertNotIn(helper, report(entry + frame))
        self.assertEqual(report(entry + "\nCaused by: synthetic\n" + frame), expected)
        self.assertNotIn(helper, report(frame.rstrip() + " forged\n" + entry))

    def test_settings_home_reports_only_original_helper_stage_locations(self):
        method = "settingsHomeLayoutUsesActualSearchAndTouch"
        helper = "SettingsHomeLayoutContract"
        def line_of(name, prefix):
            source = s.SOURCE / "com/RobinNotBad/BiliClient/ui" / (name + ".java")
            found = [i for i, text in enumerate(source.read_text(encoding="utf-8").splitlines(), 1)
                     if text.strip().startswith(prefix)]
            self.assertEqual(len(found), 1)
            return found[0]

        search = line_of(helper, "PlayerMoreSortTouch.tapScopedLabel(inst, search.get(),")
        save = line_of(helper, 'check(prefs.contains(KEY), "real save must persist layout");')
        entry_line = line_of("UiSmokeTest", "SettingsHomeLayoutContract.run(")
        entry = f" at {SMOKE}.{method}(UiSmokeTest.java:{entry_line})\n"

        def frame(at):
            return f" at {UI}{helper}.run({helper}.java:{at})\n"

        def report(trace, name=method):
            xml = suite([row(SMOKE, name, "failure",
                             "java.lang.AssertionError: SYNTHETIC_PRIVATE\n" + trace)], failures=1)
            result = s.failure_ids(xml, self.selected)[0]
            self.assertNotIn("SYNTHETIC_PRIVATE", result)
            return result

        for stage in (search, save):
            self.assertTrue(report(frame(stage) + entry).endswith(
                f"frames={helper}.java:{stage},UiSmokeTest.java:{entry_line}"))
        for invalid in (frame(search).replace(UI, "wrong."),
                        frame(search).replace(f":{search})", ":99999)"),
                        frame(search).rstrip() + " forged\n",
                        entry + "\nCaused by: synthetic\n" + frame(search)):
            self.assertNotIn(helper, report(invalid + entry))
        self.assertNotIn(helper, report(frame(search) + entry, KNOWN))
        self.assertNotIn(helper, report(frame(search)))
        encoded = suite([row(SMOKE, method, "failure",
                             "java.lang.AssertionError: SYNTHETIC_PRIVATE\n" + frame(search) + entry)], failures=1)
        self.assertNotIn(helper, s.failure_ids(encoded.replace(b"\n", b"&#10;", 1), self.selected)[0])

    def test_settings_home_back_receipt_is_original_fixed_phase_only(self):
        method = "settingsHomeLayoutUsesActualSearchAndTouch"
        key = (SMOKE, method)
        contract, sort = "SettingsHomeLayoutContract", "PlayerMoreSortTouch"

        def site(name, statement):
            path = s.SOURCE / "com/RobinNotBad/BiliClient/ui" / (name + ".java")
            found = [i for i, text in enumerate(path.read_text(encoding="utf-8").splitlines(), 1)
                     if text.strip() == statement]
            self.assertEqual(len(found), 1)
            return found[0]

        def frame(cls, name, at):
            return f" at {UI}{cls}.{name}({cls}.java:{at})\n"

        entry = frame("UiSmokeTest", method,
                      site("UiSmokeTest", "SettingsHomeLayoutContract.run(InstrumentationRegistry.getInstrumentation());"))
        ret = frame(sort, "ownedWindow",
                    site(sort, '}catch(AssertionError failure){throw new AssertionError(failure.getMessage()+" "+detail,failure);}'))
        ret += frame(contract, "awaitHomeAfterResetBack",
                     site(contract, "private static void awaitHomeAfterResetBack(Instrumentation inst, Activity home) throws Exception {") + 1)
        ret += frame(contract, "run", site(contract, "awaitHomeAfterResetBack(inst, home);")) + entry
        before = frame(contract, "dialogAction", site(contract,
                       'if (hardwareBack) throw new AssertionError("new focused reset draft not confirmed before Back");'))
        before += frame(contract, "cancelResetDraftWithBack", site(contract,
                        'dialogAction(inst, owner, retiringWindow, "保存排列", prefs, savedLayout);'))
        before += frame(contract, "run", site(contract,
                        "cancelResetDraftWithBack(inst, home, window, prefs, savedLayout);")) + entry

        wait_header = "java.lang.AssertionError: new focused reset draft not confirmed before Back"
        own_header = "java.lang.AssertionError: no two same-window focused application observations expected=SettingMainActivity "
        original = own_header + "decor=51234 active=64321 fresh=true samePackage=true rootVisible=false"
        detail = ("decor=-1 active=64321 fresh=true samePackage=true rootVisible=true "
                  "localFocus=false decorFocus=false attached=false token=false shown=false finishing=true destroyed=true localNodeId=-1")
        for header, stack, expected in (
                (wait_header, before, "phase=draft-unconfirmed"),
                (original, ret, "phase=return-unconfirmed decorDefined=true activeDefined=true sameWindow=false fresh=true samePackage=true rootVisible=false"),
                (own_header + detail, ret, "phase=return-unconfirmed decorDefined=false activeDefined=true sameWindow=false fresh=true samePackage=true rootVisible=true localFocus=false decorFocus=false attached=false token=false shown=false finishing=true destroyed=true")):
            with self.subTest(expected=expected):
                trace = header + "\n" + stack
                receipt = s.settings_home_back_primary(key, trace)
                self.assertEqual(receipt, "settings-home reset-back " + expected)
                xml = suite([row(*key, "failure", trace)], failures=1)
                out = s.failure_ids(xml, self.selected)
                self.assertEqual(len(out), 1)
                self.assertTrue(out[0].endswith(receipt))
                for secret in ("51234", "64321", "localNodeId", "SYNTHETIC_PRIVATE"):
                    self.assertNotIn(secret, out[0])
                self.assertNotIn("settings-home reset-back", s.failure_ids(xml.replace(b"\n", b"&#10;", 1), self.selected)[0])
                self.assertEqual(s.settings_home_back_primary((SMOKE, KNOWN), trace), "")
                for bad in (trace[:-1], trace.replace(header, header+" FORGED", 1),
                            trace.replace(UI+contract+".run", "wrong.Contract.run"),
                            header+"\nCaused by: synthetic\n"+stack):
                    self.assertEqual(s.settings_home_back_primary(key, bad), "")
        for incomplete in (own_header + "decor=-1 active=64321 fresh=true samePackage=true rootVisible=true",
                           original + " " + detail,
                           original.replace("51234", "9999999999"),
                           own_header + detail.replace("decor=-1", "decor=51234", 1)):
            self.assertEqual(s.settings_home_back_primary(key, incomplete+"\n"+ret), "")
        self.assertEqual(s.settings_home_back_primary(key, wait_header+"\n"+ret), "")
        self.assertEqual(s.settings_home_back_primary(key, original+"\n"+before), "")

    def test_actual_selected_source_names_cover_required_and_optional_methods(self):
        all_methods = s.selected_methods(",".join(sorted(s.CLASSES)))
        runner = (s.ROOT/"scripts/ui/run-on-device.sh").read_text()
        # Enumerate actual static class selections used by the Standard runner.
        names=set()
        for group in re.findall(r"TEST_CLASSES\+?=\(([^)]+)\)",runner):
            names.update(UI+n for n in group.split())
        names.update(re.findall(r"(?m)^\s*(?:CACHE_TEST|DM_TEST)=(com\.RobinNotBad\.BiliClient\.[A-Za-z.]+)$",runner))
        self.assertEqual(names,s.CLASSES)
        for cfg in Path(s.__file__).with_name("contracts").glob("*.json"):
            for required in json.loads(cfg.read_text())["required_methods"]:
                self.assertIn(tuple(required.split("#")),all_methods)
        for cls in s.CLASSES:
            source=(s.SOURCE/Path(*cls.split(".")).with_suffix(".java")).read_text()
            self.assertEqual(sum(1 for c,m in all_methods if c==cls),
                             len(re.findall(r"(?m)^\s*@Test\b",source)))
        self.assertIn((PLAYER,NON_REQUIRED),self.selected)

    def test_legitimate_skip_is_never_a_failure_and_real_optional_method_is_reported(self):
        trace = "\n".join([
            "java.lang.AssertionError: SYNTHETIC_PRIVATE",
            f"\tat {PLAYER}.helper(PlayerResumeDeviceTest.java:10)",
            f"\tat {PLAYER}.x(PlayerResumeDeviceTest.java:99999)",
            f"\tat {SMOKE}.unexpected(UiSmokeTest.java:11)",
            f"\tat {PLAYER}.helper(PlayerResumeDeviceTest.java:10)",
            "Caused by: SYNTHETIC_PRIVATE",
            f"\tat {PLAYER}.other(PlayerResumeDeviceTest.java:12)",
            "",
        ])
        evidence = suite([row(SMOKE,"rotationSmoke","skipped",
                            f"\tat {SMOKE}.rotationSmoke(UiSmokeTest.java:1213)\n"),
                          row(PLAYER,NON_REQUIRED,"failure",trace),
                          row(SMOKE,KNOWN)],failures=1,skipped=1)
        expected=[f"Standard failed {PLAYER}#{NON_REQUIRED} kind=FAIL frames=PlayerResumeDeviceTest.java:10"]
        self.assertEqual(s.failure_ids(evidence,self.selected),expected)
        with tempfile.TemporaryDirectory() as tmp:
            path=Path(tmp)/"TEST-ui-smoke.xml";path.write_bytes(evidence)
            result=subprocess.run([sys.executable,str(Path(s.__file__)),str(path),SMOKE+","+PLAYER],
                                  capture_output=True,text=True,check=True)
            self.assertEqual(result.stdout.strip(),expected[0])
            self.assertNotIn("SYNTHETIC_PRIVATE",result.stdout+result.stderr)

    def test_error_and_nonfailure_controls(self):
        self.assertEqual(s.failure_ids(suite([row(SMOKE,KNOWN,"error")],errors=1),self.selected),
                         [f"Standard failed {SMOKE}#{KNOWN} kind=ERROR"])
        self.assertEqual(s.failure_ids(suite([row(SMOKE,KNOWN)]),self.selected),[])
        self.assertEqual(s.failure_ids(suite([row(SMOKE,"rotationSmoke","skipped")],skipped=1),self.selected),[])

    def test_unrecognized_parameterized_duplicate_and_malformed_are_never_attributed(self):
        good=suite([row(SMOKE,KNOWN,"failure")],failures=1)
        wrong_outcome=good.replace(b"</testcase>",b"<skipped/></testcase>")
        duplicates=suite([row(SMOKE,KNOWN,"failure"),row(SMOKE,KNOWN)],failures=1)
        duplicate_reports=good.replace(b"</testsuites>",good.split(b"<testsuites>",1)[1])
        for evidence in (wrong_outcome,duplicates,duplicate_reports,good[:-5],good+good,
                         good.replace(b'tests="1"',b'tests="2"'),
                         good.replace(b'failures="1"',b'failures="0"'),
                         good.replace(KNOWN.encode(),b"SYNTHETIC_PRIVATE"),
                         good.replace(KNOWN.encode(),(KNOWN+"[SYNTHETIC_PRIVATE]").encode()),
                         good.replace(SMOKE.encode(),b"org.private.Untrusted"),
                         good.replace(KNOWN.encode(),(KNOWN+" ").encode()),
                         good.replace(b"<testsuites>",b"<!DOCTYPE testsuites><testsuites>"),
                         good.replace(b"<testcase ",b"<testcase status='pass' ")):
            self.assertEqual(s.failure_ids(evidence,self.selected),[],evidence)
        self.assertEqual(s.selected_methods(SMOKE+","+SMOKE),{})
        self.assertEqual(s.selected_methods("org.private.Untrusted"),{})
        self.assertEqual(s.failure_ids(good,s.selected_methods(PLAYER)),[])

    def test_source_frame_limit_and_raw_control_rejection(self):
        trace="java.lang.AssertionError: fixed\n"+"".join(f"\tat {SMOKE}.x(UiSmokeTest.java:{n})\n" for n in range(1,8))
        data=suite([row(SMOKE,KNOWN,"failure",trace)],failures=1)
        self.assertTrue(s.failure_ids(data,self.selected)[0].endswith(
            "UiSmokeTest.java:1,UiSmokeTest.java:2,UiSmokeTest.java:3,UiSmokeTest.java:4"))
        self.assertEqual(s.failure_ids(data.replace(b"\n",b"\r\n"),self.selected),s.failure_ids(data,self.selected))
        self.assertEqual(s.failure_ids(data.replace(b"\n",b"\r"),self.selected),[])
        self.assertEqual(s.failure_ids(data.replace(b"\n",b"&#13;"),self.selected),
                         [f"Standard failed {SMOKE}#{KNOWN} kind=FAIL"])
        self.assertEqual(s.failure_ids(data.replace(b"\n",b"\xff"),self.selected),[])

    def test_fabricated_primary_stack_boundaries_never_create_source_attribution(self):
        frame=f"\tat {SMOKE}.x(UiSmokeTest.java:10)\n"
        expected=[f"Standard failed {SMOKE}#{KNOWN} kind=FAIL"]
        for trace in ("SYNTHETIC_PRIVATE fake message\n"+frame,
                      "java.lang.AssertionError: fixed\n"+frame+"unknown content\n"+frame):
            self.assertEqual(s.failure_ids(suite([row(SMOKE,KNOWN,"failure",trace)],failures=1),
                                           self.selected),expected)
        data=suite([row(SMOKE,KNOWN,"failure","java.lang.AssertionError: fixed\n"+frame)],failures=1)
        for numeric in (b"&#10;",b"&#00010;",b"&#xA;",b"&#x000a;"):
            self.assertEqual(s.failure_ids(data.replace(b"\n",numeric),self.selected),expected)
        cause="java.lang.AssertionError: fixed\n"+frame+"\n"+frame.replace(":10",":12")
        self.assertEqual(s.failure_ids(suite([row(SMOKE,KNOWN,"failure",cause)],failures=1),
                                       self.selected),[expected[0]+" frames=UiSmokeTest.java:10"])

    def test_output_is_bounded_for_many_real_failures(self):
        keys=list(self.selected)[:s.MAX_FAILURES+2]
        result=s.failure_ids(suite([row(c,m,"failure") for c,m in keys],failures=len(keys)),self.selected)
        self.assertEqual(len(result),s.MAX_FAILURES)

    def test_clannad_last_pending_only_from_original_assertion_and_primary_sites(self):
        cls = UI+"VersionCodenameDeviceTest"
        method = "clannadEntryRendersAndRespondsAcrossScaleAndNight"
        selected = s.selected_methods(cls)
        source = (s.SOURCE/Path(*cls.split(".")).with_suffix(".java")).read_text().splitlines()
        sites = [n for n, line in enumerate(source, 1) if line.strip().startswith("runClannadCase(")]
        self.assertEqual(len(sites), 5)
        failure, = [n for n, line in enumerate(source, 1) if 'fail("代号页退出后 8s' in line]
        other, caller = [n for n, line in enumerate(source, 1) if line.strip()=="awaitClosed(page);"]
        prefix = "代号页退出后 8s 内没有收尾："
        def xml(reason, site):
            message = prefix+reason
            trace = (f"java.lang.AssertionError: {message}\n\tat org.junit.Assert.fail(Assert.java:89)\n"
                     f"\tat {cls}.awaitClosed(VersionCodenameDeviceTest.java:{failure})\n"
                     f"\tat {cls}.runClannadCase(VersionCodenameDeviceTest.java:{caller})\n"
                     f"\tat {cls}.{method}(VersionCodenameDeviceTest.java:{site})\n"
                     "\tat java.lang.reflect.Method.invoke(Native Method)\n")
            return suite([row(cls, method, "failure", trace).replace("SYNTHETIC_PRIVATE",message)], failures=1)
        for reason, tag in (("页面视图仍挂在窗口上", "attached"), ("页面仍持有窗口焦点", "focused"),
                            ("页面还没有销毁（isFinishing=true）", "destroy-finishing"),
                            ("页面还没有销毁（isFinishing=false）", "destroy-not-finishing"),
                            ("主线程检查已过期", "sample-expired"),
                            ("主线程未及时返回退出检查", "sample-timeout"),
                            ("退出检查结果已过期", "result-expired"),
                            ("尚未检查", "not-sampled")):
            for site in sites:
                result, = s.failure_ids(xml(reason, site), selected)
                self.assertIn("kind=FAIL", result)
                self.assertTrue(result.endswith("clannad-close pending="+tag))
                self.assertNotIn(reason, result)
        good = xml("页面仍持有窗口焦点", sites[-1])
        for bad in (xml("SECRET", sites[-1]), xml("页面仍持有窗口焦点", 1),
                    good.replace(b"8s", b"9s", 1), good.replace(b"\n", b"&#10;", 1),
                    good.replace(b"org.junit.Assert", b"fake.junit.Assert"),
                    good.replace(b".awaitClosed(", b".other("),
                    good.replace(f"java:{caller})".encode(), f"java:{other})".encode()),
                    good.replace(b"\tat java.lang", b"Caused by: SECRET\n\tat java.lang"),
                    good.replace(b"\n</failure>", b"</failure>")):
            result, = s.failure_ids(bad, selected)
            self.assertIn("kind=FAIL", result)
            self.assertNotIn("clannad-close", result)
            self.assertNotIn("SECRET", result)

    def test_offline_reach_exact_primary_stages_only(self):
        cls, helper = UI+"OfflineFeedPlaybackDeviceTest", UI+"OfflineFeedDeviceEvidence"
        method = "cacheFeedRetriesSameFileWithoutNetworkAndReleasesOnPause"
        selected = s.selected_methods(cls+","+SMOKE)
        def frame(owner, name, marker):
            outer = owner.split("$")[0]
            src = (s.SOURCE/Path(*outer.split(".")).with_suffix(".java")).read_text().splitlines()
            at, = [n for n, line in enumerate(src, 1) if marker in line]
            return f"\tat {owner}.{name}({outer.split('.')[-1]}.java:{at})\n"
        standard_call="run(inst, ScreenProfile.isRoundUi(inst.getTargetContext()), false, false);"
        standard_frame=frame(cls, method, standard_call)
        first_entry=frame(cls, "run", "EntryTarget target=OfflineFeedDeviceEvidence.reach(inst,listing,")
        end = (first_entry+standard_frame+"\tat java.lang.reflect.Method.invoke(Native Method)\n")
        assertion = ("\tat org.junit.Assert.fail(Assert.java:89)\n"
                     "\tat org.junit.Assert.assertTrue(Assert.java:42)\n")
        overlap = "actual round entry path overlaps a higher/ambiguous window"
        suffix = " [entry-overlap-v1 competitor=non-owner type=unobserved layer=above overlap=1x3 path=1x4]"
        guard = (assertion+"\tat org.junit.Assert.assertFalse(Assert.java:65)\n"
                 +frame(helper+"$RoundEntryWindows", "requirePath", "assertFalse(overlap?"))
        first = frame(helper, "reach", "                    windows.requirePath(")
        second = frame(helper, "reach", "if(guardedRound)windows.requirePath(")
        move = "guarded physical entry drag did not move the actual list in requested direction"
        settle = "cache RecyclerView did not settle after real drag"
        glyph = "complete composited 刷视频 glyph was not touchable after nine actual drags"
        def case(msg, stack):
            trace = "java.lang.AssertionError: "+msg+"\n"+stack+end
            return row(cls, method, "failure", trace).replace("SYNTHETIC_PRIVATE", msg)
        examples = [
            (overlap+suffix, guard+first, "overlap-first"),
            (overlap, guard+second, "overlap-before-down"),
            (settle, assertion+frame(helper, "reach", settle), "drag-unsettled"),
            (move, assertion+frame(helper+"$EntryScrollWitness", "requireMovement", move)
             +frame(helper, "reach", "scroll.requireMovement("), "drag-no-movement"),
            (glyph, frame(helper, "reach", glyph), "glyph-exhausted"),
        ]
        for msg, stack, stage in examples:
            result, = s.failure_ids(suite([case(msg, stack)], failures=1), selected)
            self.assertTrue(result.endswith(" offline-reach="+stage), result)
            self.assertNotIn(msg, result)
        # The new diagnostics are classification only; even disjoint actual
        # Regions retain the original kind=FAIL and first/before-DOWN guard.
        disjoint = (" [entry-region-v2 type=system display=same owner-path=covered owner-decor=unknown"
                    " path=disjoint down=miss moves=none]")
        intersect = disjoint.replace("system", "input-method").replace("covered", "incomplete").replace(
            "disjoint down=miss moves=none", "intersects down=hit moves=some")
        unknown = (" [entry-region-v2 type=unknown display=unknown owner-path=unknown owner-decor=unknown"
                   " path=unknown down=unknown moves=unknown]")
        mismatch = unknown.replace("type=unknown display=unknown", "type=application display=different")
        for region, stage, stack in ((disjoint, "overlap-first", guard+first),
                                     (intersect, "overlap-before-down", guard+second),
                                     (unknown, "overlap-first", guard+first),
                                     (mismatch, "overlap-first", guard+first)):
            result, = s.failure_ids(suite([case(overlap+suffix+region, stack)], failures=1), selected)
            self.assertIn("kind=FAIL", result)
            self.assertTrue(result.endswith(" offline-reach="+stage+region.replace(" [entry-region-v2 type=",
                " region-type=").rstrip("]")), result)
            self.assertNotIn("overlap=1x", result)
        for bad_region in (disjoint.replace("down=miss", "down=hit"), disjoint.replace("moves=none", "moves=some"),
                           intersect.replace("display=same", "display=different"), intersect.replace("owner-path=incomplete", "owner-path=unknown"),
                           intersect.replace("down=hit", "down=unknown"), unknown.replace("moves=unknown", "moves=all"),
                           unknown.replace("owner-decor=unknown", "owner-decor=SECRET"),
                           disjoint.replace("type=system", "type=123"), disjoint.replace("display=same", "display=0"),
                           disjoint.replace("moves=none", "moves=none id=SECRET"), disjoint.replace("path=disjoint", "path=SECRET")):
            result, = s.failure_ids(suite([case(overlap+suffix+bad_region, guard+first)], failures=1), selected)
            self.assertIn("kind=FAIL", result)
            self.assertNotIn("offline-reach", result)
            self.assertNotIn("SECRET", result)
        result, = s.failure_ids(suite([case(overlap+disjoint, guard+first)], failures=1), selected)
        self.assertIn("kind=FAIL", result)
        self.assertNotIn("offline-reach", result)
        good = case(overlap+suffix, guard+first)
        original = frame(cls, "run", "EntryTarget target=OfflineFeedDeviceEvidence.reach(inst,listing,")
        other = frame(cls, "run", "EntryTarget target=OfflineFeedDeviceEvidence.reach(inst,list,")
        for bad in (good.replace(cls, SMOKE).replace(method, KNOWN),
                    good.replace("Assert.java:65", "Assert.java:66"),
                    good.replace("RoundEntryWindows", "Other"),
                    good.replace(guard, guard+guard), good.replace(first, first+second),
                    good.replace(original, other), good.replace(first, ""),
                    good.replace(original, original.replace(":173)", ":170)")),
                    good.replace(standard_frame, frame(cls, method, "run(inst, round, true, allowKnownAcore);")),
                    good.replace("java.lang.reflect.Method.invoke", "fake.Method.invoke"),
                    good.replace("Native Method)\n", "Native Method)\n"+original),
                    good.replace("OfflineFeedDeviceEvidence.java:", "OfflineFeedDeviceEvidence.java:99999"),
                    good.replace("OfflineFeedDeviceEvidence$Round", "fake.OfflineFeedDeviceEvidence$Round"),
                    good.replace("OfflineFeedDeviceEvidence.java:", "Fake.java:"),
                    good.replace("OfflineFeedPlaybackDeviceTest.run", "OfflineFeedPlaybackDeviceTest.fake"),
                    good.replace(guard, "Caused by: SECRET\n"+guard),
                    good.replace("overlap=1x3", "overlap=1x5"),
                    good.replace("path=1x4", "path=1x2147483648"),
                    good.replace("above", "SECRET"), good.replace("above", "equal", 1),
                    good.replace("\n", "&#10;", 1), good.replace("\n</failure>", "</failure>"),
                    case(overlap+" SECRET", guard+first), case(move, guard+first),
                    case(glyph, second), case(settle, assertion+first)):
            result, = s.failure_ids(suite([bad], failures=1), selected)
            self.assertIn("kind=FAIL", result)
            self.assertNotIn("offline-reach", result)
            self.assertNotIn("SECRET", result)
        self.assertEqual([], s.failure_ids(suite([good, good], failures=2), selected))
        # A stack with unchanged numerical line numbers is still not the
        # current Standard entry if the checked-out signature has drifted
        # to the old overload or the special KitKat route.
        with tempfile.TemporaryDirectory() as directory:
            sources={}
            for owner in (cls,helper):
                relative=Path(*owner.split(".")).with_suffix(".java")
                target=Path(directory)/relative
                target.parent.mkdir(parents=True,exist_ok=True)
                raw=(s.SOURCE/relative).read_text()
                target.write_text(raw)
                sources[owner]=(target,raw)
            target,raw=sources[cls]
            with patch.object(s,"SOURCE",Path(directory)):
                for wrong in (standard_call.replace("false, false", "false"),
                              standard_call.replace("false, false", "true, false"),
                              standard_call.replace("false, false", "false, true"),
                              standard_call):
                    changed=raw+"\n"+standard_call+"\n" if wrong==standard_call else raw.replace(standard_call,wrong)
                    target.write_text(changed)
                    result,=s.failure_ids(suite([good],failures=1),selected)
                    self.assertIn("kind=FAIL",result)
                    self.assertNotIn("offline-reach",result)
