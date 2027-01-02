"""Execute failure-only actual host parser with strict markers, provenance and fake pinned ADB."""
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

HERE=Path(__file__).resolve().parent
SPEC=importlib.util.spec_from_file_location("qookie_focus",HERE/"qookie-focus-diagnostic.py")
D=importlib.util.module_from_spec(SPEC);SPEC.loader.exec_module(D)

BODY=("actual focused HUD pre-draw not delivered qookie-240x240-160 orbit=135.0 "
      "preDrawCalls=100 actual=240x240 hostFocus=false hudFocus=false "
      "qookieDiagSeq=1 qookieDiagPid=1234 qookieDiagOwner=456 qookieDiagStart=1000 qookieDiagFail=10000 "
      "focusSampleElapsed=10300 focusCategory=ANDROID_SYSTEM activeRootFresh=true activeRootVisible=true "
      "activeRootDefined=true rootBoundsKnown=true exactRootOwner=false localDecorWindow=17 localHudWindow=17 "
      "localSameToken=true activeOwnPackage=false ownWindow=-1")
# Explicit exact framework envelope (avoid implicit concatenation after dynamic +).
def failed(body=BODY):
    return (D.RAW_PREFIX+body+"\nINSTRUMENTATION_STATUS_CODE: 2\n"+D.FAIL_PREFIX+body+
            "\n  at synthetic.Frame\nINSTRUMENTATION_CODE: 0\n")

def logmark(stage,elapsed,seq=1,pid=1234,prefix_pid=None):
    return (f"12-26 08:17:30.000 {pid if prefix_pid is None else prefix_pid} 9 I QookieFocus : "
            f"{stage} seq={seq} pid={pid} owner=456 fixture=qookie-240x240-160 orbit=135.0 elapsed={elapsed}")
def crash(pid=999,reported=None):
    return (f"12-26 08:17:31.000 {pid} 7 E AndroidRuntime: FATAL EXCEPTION: main\n"
            f"12-26 08:17:31.001 {pid} 7 E AndroidRuntime: Process: android.process.acore, PID: {pid if reported is None else reported}\n"
            f"12-26 08:17:31.002 {pid} 7 E AndroidRuntime: android.database.sqlite.SQLiteConstraintException: PRIVATE_NOT_EXPORTED\n"
            f"12-26 08:17:31.003 {pid} 7 E AndroidRuntime:     at com.android.providers.contacts.ContactsProvider2.onCreate(ContactsProvider2.java:1)")

class QookieFocusDiagnosticTest(unittest.TestCase):
    def test_exact_raw_and_original_missing_marker_fail_closed(self):
        w=D.raw_failure(failed());self.assertEqual(w["category"],"ANDROID_SYSTEM")
        self.assertEqual(w["fail"],"10000")
        bad=[failed().replace("INSTRUMENTATION_CODE: 0","INSTRUMENTATION_CODE: -1"),
             failed()+D.FAIL_PREFIX+BODY,
             failed().replace("qookieDiagOwner=456","qookieDiagOwner=0"),
             failed().replace("localHudWindow=17","localHudWindow=2147483647"),
             failed().replace("focusSampleElapsed=10300","focusSampleElapsed=9000"),
             failed().replace("activeOwnPackage=false","activeOwnPackage=true"),
             failed().replace("ownWindow=-1","ownWindow=17"),
             failed().replace("focusCategory=ANDROID_SYSTEM","focusCategory=UNSANITIZED.Foreign.Package"),
             failed().replace("qookieDiagSeq=1","obsoleteMarker=1"),
             failed().replace(D.FAIL_PREFIX+BODY,D.FAIL_PREFIX+BODY+" changed"),
             failed()+"PASS legacy resources SDK 19\n"]
        for text in bad:
            with self.subTest(text=text[:100]):
                with self.assertRaises(ValueError):D.raw_failure(text)

    def test_same_sample_framework_receipt_is_diagnostic_only(self):
        later="mCurrentFocus=Window{ab123 u0 Application Error: android.process.acore}"
        old=D.classify(D.raw_failure(failed()),later,None)
        self.assertEqual(old["in_runner_framework_dialog"],"UNKNOWN")
        self.assertEqual(old["in_runner_actual_window_owner_uid"],"UNKNOWN")
        self.assertTrue(old["post_instrumentation_acore_dialog"])
        suffix=" frameworkDialog=ACORE_CRASH_NODES frameworkPackageUid=SYSTEM_1000 actualWindowOwnerUid=UNKNOWN"
        new=BODY+suffix
        witness=D.raw_failure(failed(new))
        result=D.classify(witness,None,None)
        self.assertEqual(result["in_runner_framework_dialog"],"ACORE_CRASH_NODES")
        self.assertEqual(result["in_runner_framework_package_uid"],"SYSTEM_1000")
        self.assertEqual(result["in_runner_actual_window_owner_uid"],"UNKNOWN")
        self.assertIsNone(result["acore_runtime_between_markers"])
        for bad in (new.replace("focusCategory=ANDROID_SYSTEM","focusCategory=FOREIGN_OTHER"),
                    new.replace("activeRootFresh=true","activeRootFresh=false"),
                    new.replace("activeRootVisible=true","activeRootVisible=false"),
                    new.replace("activeRootDefined=true","activeRootDefined=false"),
                    new.replace("rootBoundsKnown=true","rootBoundsKnown=false"),
                    new.replace("actualWindowOwnerUid=UNKNOWN","actualWindowOwnerUid=1000"),
                    new.replace("frameworkDialog=ACORE_CRASH_NODES","frameworkDialog=UNKNOWN"),
                    new.replace("frameworkPackageUid=SYSTEM_1000","frameworkPackageUid=2000")):
            with self.subTest(bad=bad):
                with self.assertRaises(ValueError):D.raw_failure(failed(bad))
        unknown=BODY+" frameworkDialog=UNKNOWN frameworkPackageUid=UNKNOWN actualWindowOwnerUid=UNKNOWN"
        self.assertEqual(D.raw_failure(failed(unknown))["dialog"],"UNKNOWN")
        self.assertEqual(D.raw_failure(failed(new.replace("SYSTEM_1000","UNKNOWN")))["package_uid"],"UNKNOWN")

    def test_duplicate_framework_fields_in_prefix_are_ambiguous(self):
        suffix=" frameworkDialog=ACORE_CRASH_NODES frameworkPackageUid=SYSTEM_1000 actualWindowOwnerUid=UNKNOWN"
        for field in ("frameworkDialog=UNKNOWN", "frameworkPackageUid=UNKNOWN",
                      "actualWindowOwnerUid=UNKNOWN", "frameworkDialog=ACORE_CRASH_NODES"):
            bad=BODY.replace("preDrawCalls=100","preDrawCalls=100 "+field)+suffix
            with self.subTest(field=field):
                with self.assertRaises(ValueError):D.raw_failure(failed(bad))
        # A legacy receipt must have *none* of the new fields, not a hidden partial occurrence.
        with self.assertRaises(ValueError):
            D.raw_failure(failed(BODY.replace("preDrawCalls=100","preDrawCalls=100 frameworkDialog=ACORE_CRASH_NODES")))

    def test_failure_envelope_order_and_contradictory_terminal(self):
        original=failed()
        status=D.RAW_PREFIX+BODY+"\n"
        code="INSTRUMENTATION_STATUS_CODE: 2\n"
        result=D.FAIL_PREFIX+BODY+"\n"
        terminal="INSTRUMENTATION_CODE: 0\n"
        prior=D.STATUS_PREFIX+"QOOKIE_HUD_PRE_DRAW qookie-240x240-160 orbit=135.0 calls=10\n"+code
        supplement=D.STATUS_PREFIX+D.ATTACH_DIAGNOSTIC+"\n"+code
        # Later legitimate Qookie cases can have prior progress; the exact
        # post-failure screenshot-unavailable status is diagnostic only.
        self.assertEqual(D.raw_failure(prior+original.replace(result,supplement+result))["category"],"ANDROID_SYSTEM")
        for bad in (
            original.replace(code,""),
            original.replace(code,code+code),
            original.replace(status+code,"").replace(result,result+status+code),
            original.replace(code+"INSTRUMENTATION_RESULT:", "INSTRUMENTATION_RESULT:"),
            original.replace(result,D.STATUS_PREFIX+"QOOKIE_NAMES qookie-240x240-160 style=wheel\n"+result),
            original.replace(result,supplement+supplement+result),
            original.replace(result,D.STATUS_PREFIX+"PASS legacy resources SDK 19\n"+code+result),
            original.replace(terminal,"PASS legacy resources SDK 19\n"+terminal),
            original.replace(terminal,"INSTRUMENTATION_STATUS: stream=PASS legacy resources SDK 19\n"+code+terminal),
            original.replace(terminal,supplement+terminal),
            original+status+code,
        ):
            with self.subTest(bad=bad[:100]):
                with self.assertRaises(ValueError):D.raw_failure(bad)

    def test_exact_interval_and_post_focus_separate_no_foreign_raw(self):
        w=D.raw_failure(failed())
        outside=crash(777)
        inside=crash()
        raw=outside+"\n"+logmark("START",1000)+"\n"+inside+"\n"+logmark("FAIL",10000)+"\n"+crash(888)
        focus="mCurrentFocus=Window{ab123 u0 Application Error: android.process.acore}"
        result=D.classify(w,focus,raw)
        self.assertEqual(result["acore_runtime_pids"],[999])
        self.assertTrue(result["acore_runtime_between_markers"])
        self.assertTrue(result["markers_verified"])
        self.assertEqual(result["post_instrumentation_focus_category"],"ACORE_ERROR_DIALOG")
        self.assertTrue(result["post_instrumentation_acore_dialog"])
        self.assertEqual(result["in_runner_sample_delay_ms"],300)
        self.assertNotIn("PRIVATE_NOT_EXPORTED",json.dumps(result))
        self.assertNotIn("Window{",json.dumps(result))
        self.assertNotIn("android.process.acore",json.dumps(result))
        only_outside=outside+"\n"+logmark("START",1000)+"\n"+logmark("FAIL",10000)
        no_cause=D.classify(w,"mCurrentFocus=null",only_outside)
        self.assertFalse(no_cause["acore_runtime_between_markers"])
        self.assertEqual(no_cause["acore_runtime_pids"],[])
        # Same post focus is not an interval crash or early-infra result.
        self.assertIsNone(D.classify(w,focus,None)["acore_runtime_between_markers"])
        self.assertEqual(D.classify(w,focus+"\n mCurrentFocus=null",raw)["post_instrumentation_focus_category"],"UNAVAILABLE")

    def test_interval_cannot_bind_stale_wrong_or_ambiguous_marker(self):
        w=D.raw_failure(failed())
        for log in (logmark("START",1000)+"\n"+crash(),
                    logmark("START",1000,seq=2)+"\n"+crash()+"\n"+logmark("FAIL",10000),
                    logmark("START",999)+"\n"+crash()+"\n"+logmark("FAIL",10000),
                    logmark("START",1000,prefix_pid=55)+"\n"+crash()+"\n"+logmark("FAIL",10000),
                    logmark("START",1000)+"\n"+logmark("START",1000)+"\n"+crash()+"\n"+logmark("FAIL",10000),
                    logmark("FAIL",10000)+"\n"+crash()+"\n"+logmark("START",1000)):
            result=D.classify(w,None,log)
            self.assertFalse(result["markers_verified"])
            self.assertIsNone(result["acore_runtime_between_markers"])
            self.assertEqual(result["acore_frames"],[])
        mismatch=logmark("START",1000)+"\n"+crash(999,888)+"\n"+logmark("FAIL",10000)
        self.assertFalse(D.classify(w,None,mismatch)["acore_runtime_between_markers"])

    def test_conflicting_same_pid_sequence_even_alongside_valid_pair(self):
        w=D.raw_failure(failed())
        start=logmark("START",1000)
        end=logmark("FAIL",10000)
        conflicting=[
            start.replace("owner=456","owner=457"),
            end.replace("fixture=qookie-240x240-160","fixture=qookie-320x240-160"),
            end.replace("orbit=135.0","orbit=148.0"),
            start.replace("elapsed=1000","elapsed=unknown"),
            start.replace("seq=1","seq=01"),
            start.replace("seq=1","seq=1extra"),
            start.replace("seq=1","seq=2 seq=1"),
            start.replace("seq=1 ",""),
            start.replace(" I QookieFocus"," E QookieFocus"),
            logmark("START",1000,pid=4321,prefix_pid=1234),
            logmark("FAIL",10000,pid=1234,prefix_pid=4321),
        ]
        for conflict in conflicting:
            with self.subTest(conflict=conflict):
                self.assertFalse(D.classify(w,None,start+"\n"+conflict+"\n"+crash()+"\n"+end)["markers_verified"])
        # An actual other sequence or another process is not our marker.
        unrelated=logmark("START",1001,seq=2)+"\n"+logmark("START",1001,pid=2222)
        self.assertTrue(D.classify(w,None,start+"\n"+unrelated+"\n"+crash()+"\n"+end)["acore_runtime_between_markers"])

    def test_exact_handoff_and_fenced_host_provenance(self):
        with tempfile.TemporaryDirectory() as tmp:
            p=Path(tmp);phase=p/"phase";phase.write_text("device-exercise\n")
            sha="a"*40;env=dict(GITHUB_SHA=sha,GITHUB_RUN_ID="42",GITHUB_RUN_ATTEMPT="1",
                         ANDROID_SERIAL="emulator-5554",GITHUB_ACTIONS="true",RUNNER_ENVIRONMENT="github-hosted",
                         API="19",CI_PHASE_FILE=str(phase),GITHUB_REPOSITORY="cyq114514/Re-BiliTerminal")
            receipt=dict(schema=1,preflight_only=True,device_checks="NOT_RUN",merge_authorized=False,serial="emulator-5554",
                         expected_api="19",observed_api="19",preflight_attempt="1",sha=sha,run="42",run_attempt="1",
                         preflight="READY_FOR_FENCE",category="NONE",phase="complete",rc=0)
            name=p/"emulator-preflight-emulator-5554-attempt1.json";name.write_text(json.dumps(receipt))
            hand=p/"handoff.json";value=dict(merge=sha,run="42",device_attempt="1",repo=env["GITHUB_REPOSITORY"],
                          producer_attempt="1",apks={"app-debug.apk":"1"*64,"app-debug-androidTest.apk":"2"*64},
                          base="b"*40,head="c"*40,tree="d"*40,pr=274);hand.write_text(json.dumps(value))
            subject=p/"subject.json";subject_value={k:value[k] for k in ("apks","base","head","merge","tree","pr","repo","run")}
            subject_value["attempt"]="1";subject.write_text(json.dumps(subject_value))
            self.assertEqual(D.provenance(env,p)["serial"],"emulator-5554")
            for key,val in (("GITHUB_RUN_ID","43"),("ANDROID_SERIAL","phone"),("API","21"),("RUNNER_ENVIRONMENT","self-hosted")):
                with self.assertRaises(ValueError):D.provenance(dict(env,**{key:val}),p)
            for key,val in (("sha","b"*40),("rc",1),("merge_authorized",True),("expected_api","21"),("serial","emulator-5556")):
                name.write_text(json.dumps(dict(receipt,**{key:val})))
                with self.assertRaises(ValueError):D.provenance(env,p)
            name.write_text(json.dumps(receipt));hand.write_text(json.dumps(dict(value,device_attempt="2")))
            with self.assertRaises(ValueError):D.provenance(env,p)
            hand.write_text(json.dumps(value));subject.write_text(json.dumps(dict(subject_value,tree="e"*40)))
            with self.assertRaises(ValueError):D.provenance(env,p)
            subject.write_text(json.dumps(subject_value));phase.write_text("apk-install\n")
            with self.assertRaises(ValueError):D.provenance(env,p)

    def test_read_only_guest_identity_and_terminal_receipt(self):
        boot="01234567-89ab-cdef-0123-456789abcdef"
        def fixture(changes=None):
            calls=[]
            def run(*args):
                calls.append(args)
                reads=sum(call==("get-serialno",) for call in calls)
                profile=dict(serial="emulator-5554",avd="legacy-resources",qemu="1",api="19",boot=boot)
                profile.update((changes or {}).get(reads,{}))
                if args==("get-serialno",):return profile["serial"]+"\n"
                if args==("emu","avd","name"):return profile["avd"]+"\nOK\n"
                command=args[1]
                if command.startswith("getprop ro.kernel.qemu"):return profile["qemu"]+"\nREBILI_EXIT=0\n"
                if command.startswith("getprop ro.build.version.sdk"):return profile["api"]+"\nREBILI_EXIT=0\n"
                if command.startswith("if [ -r /proc/sys/kernel/random/boot_id ]"):
                    return profile["boot"]+"\nREBILI_EXIT=0\n"
                if command.startswith("dumpsys window windows"):return "mCurrentFocus=null\nREBILI_EXIT=0\n"
                if command.startswith("logcat -d"):return logmark("START",1000)+"\nREBILI_EXIT=0\n"
                raise AssertionError(args)
            return run,calls
        run,calls=fixture()
        reading=D.guest_readings(run)
        self.assertIn("mCurrentFocus=null",reading[0]);self.assertTrue(reading[2])
        self.assertEqual(len(calls),17)
        for stage in (1,2,3):
            for attr,changed in (("serial","emulator-5556"),("avd","foreign"),("qemu","0"),("api","21"),
                                 ("boot","00000000-0000-0000-0000-000000000000"),("boot","invalid"),
                                 ("boot",boot+"\n"+boot)):
                with self.subTest(stage=stage,attr=attr,changed=changed):
                    with self.assertRaises(ValueError):D.guest_readings(fixture({stage:{attr:changed}})[0])
        for stage in (2,3):
            for replacement in ("01234567-89ab-cdef-0123-456789abcdee",D.BOOT_UNAVAILABLE):
                with self.subTest(stage=stage,replacement=replacement):
                    with self.assertRaises(ValueError):D.guest_readings(fixture({stage:{"boot":replacement}})[0])
        # Exact fallback remains possible on a kernel without readable boot ID;
        # no stale/malformed/unavailable transition is allowed.
        fallback={stage:{"boot":D.BOOT_UNAVAILABLE} for stage in (1,2,3)}
        self.assertFalse(D.guest_readings(fixture(fallback)[0])[2])
        fallback[3]={"boot":boot}
        with self.assertRaises(ValueError):D.guest_readings(fixture(fallback)[0])
        with self.assertRaises(ValueError):D.guest_readings(lambda *args:"unknown")
        with self.assertRaises(ValueError):D.collected(lambda *args:"REBILI_EXIT=0\n1\nREBILI_EXIT=0","getprop fake","fake")

    def test_cleanup_retains_original_failure(self):
        source=(HERE/"device.sh").read_text()
        call=source.index("python3 -B scripts/legacy-resources/qookie-focus-diagnostic.py")
        self.assertLess(source.index("rc=$?",source.index("cleanup()")),call)
        self.assertLess(call,source.index('kill -TERM "$pid"'))
        self.assertIn('exit "$rc"',source)
        self.assertIn('[[ $API == 19 && -n ${app:-} ]]',source)
        self.assertIn('python3 -B scripts/legacy-resources/evidence.py result "$out" "$API" "$suite" "$scale"',source)
        qookie=(HERE.parents[1]/"app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/QookieGeometryEvidence.java").read_text()
        diagnostics=(HERE.parents[1]/"app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/QookieFocusDiagnostics.java").read_text()
        self.assertIn("long end = SystemClock.uptimeMillis() + 9000",qookie)
        self.assertIn("&& host.hasWindowFocus())",qookie)
        self.assertIn("throw new AssertionError(msg)",qookie)
        self.assertIn("if(focusMarker!=null)focusMarker.failure()",qookie)
        self.assertIn("if(!before.exact||!first.local.same(before.local)",diagnostics)
        self.assertIn("if(after.exact&&before.local.same(after.local)",diagnostics)
        self.assertNotIn("getText(",diagnostics)
        self.assertNotIn("performAction(",diagnostics)

if __name__=="__main__":
    unittest.main()
