"""Synthetic host controls only, never a device verdict."""
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from xml.etree import ElementTree as ET

import window_census_diag as d
import hiwear_fixture_ime_host as ime
from contracts.standard import select,materialize
from test_standard_method_contracts import device
from test_hiwear_fixture_ime_host import Guest

SHA="a"*40
ENV={"GITHUB_ACTIONS":"true","RUNNER_ENVIRONMENT":"github-hosted","GITHUB_REPOSITORY":d.REPO,
     "GITHUB_REPOSITORY_ID":str(d.REPO_ID),"GITHUB_EVENT_NAME":"push","GITHUB_REF":d.REF,
     "GITHUB_WORKFLOW_REF":d.WORKFLOW_REF,"GITHUB_REF_NAME":d.BRANCH,"GITHUB_REF_TYPE":"branch","GITHUB_RUN_ATTEMPT":"1","GITHUB_WORKFLOW_SHA":SHA,"GITHUB_SHA":SHA,
     "GITHUB_RUN_ID":"12345","GITHUB_JOB":"round","ANDROID_SERIAL":"emulator-5554",
     "HIWEAR_IME_PIN":"emulator-5554","UI_LABEL":"圆屏手表",**d.ROUND_ENV}
EVENT={"ref":d.REF,"before":"0"*40,"after":SHA,"created":True,"deleted":False,"forced":False,
       "head_commit":{"id":SHA},"repository":{"full_name":d.REPO,"id":d.REPO_ID}}
ROOT=Path(__file__).resolve().parents[2]
PRIVATE="SYNTHETIC_PRIVATE_MUST_NOT_LEAVE"

def event_env(tmp,sha=SHA):
    path=Path(tmp)/"event.json"
    path.write_text(json.dumps(dict(EVENT,after=sha,head_commit={"id":sha})))
    return dict(ENV,GITHUB_EVENT_PATH=str(path),GITHUB_WORKFLOW_SHA=sha,GITHUB_SHA=sha)

def site(name,statement):
    p=ROOT/"app/src/androidTest/java/com/RobinNotBad/BiliClient/ui"/(name+".java")
    matches=[i for i,l in enumerate(p.read_text().splitlines(),1) if l.strip()==statement]
    assert len(matches)==1
    return matches[0]

def sort_trace(pair=True,scale=100):
    a=site("PlayerMoreSortTouch",'AssertionError failure = new AssertionError(missing.getMessage()+" "+detail+visibility,missing);')
    b=site("PlayerMoreSortTouch","awaitSortRetired(inst,beforeWindow,null,pages);")
    c=site("UiSmokeTest",f"PlayerMoreSortTouch.runSettings(inst,{scale/100:.1f}f,false);")
    return ("java.lang.AssertionError: known previous sort Activity/window did not fully retire "
            "old=17 destroyed=true detached=true sameActualDecor=false oldActivity=-103923 nextActivity=998223 correctOwner=true nextId=18"
            " expected=AudioPlayerMoreSortActivity decor=18 retired=17 count=1 active=1 focused=1 exact=1 oldPresent=false"
            " [18/1 layer=0 active=true focus=true bounds=Rect(0, 0 - 384, 384)]"
            " windowRoot=18 fresh=true samePackage=true rootVisible=false"
            " sortVisibility=local=true refreshed=false oldAbsent=true retiredLifecycle=true retiredDetached=true retiredTokenNull=true"+
            (" surfacePair=PRESENTED_HISTORY,NOT_AVAILABLE" if pair else "")+"\n"
            +f" at {d.UI}PlayerMoreSortTouch.awaitSortRetired(PlayerMoreSortTouch.java:{a})\n"
            +f" at {d.UI}PlayerMoreSortTouch.runSettings(PlayerMoreSortTouch.java:{b})\n"
            +f" at {d.UI}UiSmokeTest.playerMoreSortViaActualSettingsAndDrag(UiSmokeTest.java:{c})\n")

def hiwear_trace():
    at=site("HiwearAccountVisualEvidence",'throw new AssertionError("no exact active account/announcement window");')
    return ("java.lang.AssertionError: no exact active account/announcement window\n"
            +f" at {d.UI}HiwearAccountVisualEvidence.awaitOwner(HiwearAccountVisualEvidence.java:{at})\n")

def sidecar(pair=" surfacePair=PRESENTED_HISTORY,NOT_AVAILABLE"):
    return ("HIWEAR_DIAGNOSTIC_ONLY schema=1 tag=round-180\n"
            "123 tap-notice-attachment owner-timeout samples=3 decor=0 foreign=0 mismatch=0 hidden=0 changed=0 root=0 legacy=0 registry=3 exact=0\n"
            "124 tap-notice-attachment first-failure AssertionError\n"
            "125 tap-notice-attachment manual-registry attempts=3 accepted=0 failed=3\n"
            "126 tap-notice-attachment manual-last-rejection return root-or-focus\n"
            "127 tap-notice-attachment manual-root-focus first=1,1,true,true,false second=1,1,true,true,false\n"
            "128 tap-notice-attachment manual-return-identity account-above\n"
            "129 tap-notice-attachment manual-return-probe local=true refreshed=false registryOverlap=true registryRemainder=false "
            "retiredLifecycle=true retiredDetached=true retiredTokenNull=true"+pair+"\n"+PRIVATE+"\n")

def mock_suite(f,fail=True,sort=None,account=None):
    f.mkdir(exist_ok=True)
    selected=d.selected_methods(",".join(d.EXPECTED_CLASSES))
    ids=[c+"#"+m for c,m in selected]
    contract=json.loads(d.CONTRACT.read_text());allowed=set(contract["allowed_skips"])
    failures={d.HIWEAR:account or hiwear_trace(),d.SORT:sort or sort_trace()} if fail else {}
    suite=ET.Element("testsuites")
    tests=ET.SubElement(suite,"testsuite",name="ui-smoke",tests=str(len(ids)),failures=str(len(failures)),
                        errors="0",skipped=str(len(allowed)),time="123")
    props=ET.SubElement(tests,"properties")
    for k,v in (("device.package","com.RobinNotBad.BiliClient.re.test"),("device.sdk","30"),("device.model",PRIVATE)):
        ET.SubElement(props,"property",name=k,value=v)
    lines=[];previous=None
    def bundle(fields,status):
        for k,v in fields.items():lines.append("INSTRUMENTATION_STATUS: "+k+"="+v)
        lines.append("INSTRUMENTATION_STATUS_CODE: "+str(status))
    for i,mid in enumerate(ids,1):
        klass,method=mid.split("#")
        case=ET.SubElement(tests,"testcase",classname=klass,name=method,time="1")
        fields={"class":klass,"test":method,"id":"AndroidJUnitRunner","current":str(i),"numtests":str(len(ids)),
                "stream":klass+":" if klass!=previous else ""}
        bundle(fields,1);previous=klass
        if mid in failures:
            trace=failures[mid];ET.SubElement(case,"failure",message=PRIVATE).text=trace
            bundle(dict(fields,stream=f"Error in {method}({klass}):\n"+trace,stack=trace),-2)
        elif mid in allowed:
            ET.SubElement(case,"skipped");bundle(fields,-3)
        else:bundle(dict(fields,stream="."),0)
    lines.append("INSTRUMENTATION_RESULT: stream=\nTime: 123")
    ran=len(ids)-len(allowed)
    if failures:
        lines.append(f"There were {len(failures)} failures:")
        for i,mid in enumerate((mid for mid in ids if mid in failures),1):
            klass,method=mid.split("#");lines.extend([f"{i}) {method}({klass})",failures[mid]])
        lines.extend(["FAILURES!!!",f"Tests run: {ran},  Failures: {len(failures)}"])
    else:lines.append(f"OK ({ran} tests)")
    lines.append("INSTRUMENTATION_CODE: -1")
    (f/"TEST-ui-smoke.xml").write_bytes(ET.tostring(suite,encoding="UTF-8"))
    (f/"instrumentation.txt").write_text("\n".join(lines)+"\n")
    (f/"stages.txt").write_text("00:01:02 run instrumentation: "+",".join(d.EXPECTED_CLASSES)+"\n")
    (f/"method-contract.json").write_text(json.dumps(contract))
    diag=f/"hiwear-account-diagnostics";diag.mkdir(exist_ok=True)
    (diag/"hiwear-account-round-180-diagnostics.txt").write_text(sidecar())
    return len(ids),len(allowed)

class Identity(unittest.TestCase):
    def test_only_exact_created_attempt_one(self):
        self.assertFalse(d.round_context(ENV,EVENT)["merge_authorized"])
        for k,v in (("GITHUB_REPOSITORY","other/repo"),("GITHUB_REPOSITORY_ID","1"),("GITHUB_RUN_ATTEMPT","2"),
                    ("GITHUB_EVENT_NAME","pull_request"),("GITHUB_EVENT_NAME","workflow_dispatch"),
                    ("GITHUB_REF","refs/heads/main"),("GITHUB_WORKFLOW_REF",d.WORKFLOW_REF+"-wrong"),
                    ("GITHUB_WORKFLOW_SHA","b"*40),("GITHUB_REF_NAME","main"),("GITHUB_REF_TYPE","tag"),("GITHUB_HEAD_REF","fix/branch"),("GITHUB_BASE_REF","main"),
                    ("GITHUB_JOB","build"),("RUNNER_ENVIRONMENT","self-hosted"),("UI_DEVICE_ID","square-watch"),
                    ("UI_API","28"),("UI_SHAPE","square"),("UI_LABEL","other"),("UI_ACCEPTANCE_RUN","true"),("UI_PKG","foreign"),
                    ("CI_EXPECTED_SERIAL","emulator-5556")):
            with self.subTest(k=k),self.assertRaises(ValueError):d.round_context(dict(ENV,**{k:v}),EVENT)
        for k,v in (("created",False),("created",1),("before","b"*40),("after","b"*40),("forced",True),
                    ("deleted",True),("head_commit",{}),("repository",{"full_name":d.REPO,"id":True})):
            with self.subTest(k=k),self.assertRaises(ValueError):d.round_context(ENV,dict(EVENT,**{k:v}))

    def test_unchanged_native_contract_and_narrow_ime(self):
        with tempfile.TemporaryDirectory() as tmp:
            env=event_env(tmp)
            meta=dict(device("round-watch"),wm_size="Physical size: 384x384",wm_density="Physical density: 320")
            ordinary=dict(env,GITHUB_WORKFLOW_REF=d.REPO+"/.github/workflows/ci.yml@refs/pull/329/merge")
            self.assertEqual(select(meta,env),select(meta,ordinary))
            self.assertEqual(materialize(meta,env,False,Path(tmp)/"diag.json").read_bytes(),
                             materialize(meta,ordinary,False,Path(tmp)/"ordinary.json").read_bytes())
            for wrong in (dict(meta,wm_size="Physical size: 400x400"),dict(meta,wm_density="Physical density: 240"),
                          dict(meta,sdk="28"),dict(meta,characteristics="phone"),device("square-watch")):
                with self.assertRaises(ValueError):select(wrong,env)
            with self.assertRaises(ValueError):materialize(meta,env,True,Path(tmp)/"bad.json")
            g=Guest();g.serial="emulator-5554";g.avd="round-watch"
            with patch.dict(os.environ,env,clear=True):
                self.assertEqual(ime.guest(g)["workflow"],d.WORKFLOW_REF);self.assertEqual(g.writes,[])
            with patch.dict(os.environ,dict(env,GITHUB_RUN_ATTEMPT="2"),clear=True),self.assertRaises(ValueError):ime.guest(g)

    def test_pair_exact_bytes_and_same_run_subject(self):
        with tempfile.TemporaryDirectory() as tmp:
            env=event_env(tmp);folder=Path(tmp)/"pair";folder.mkdir()
            for i,n in enumerate(d.APK_NAMES):(folder/n).write_bytes(bytes([i])*8)
            with patch.object(d,"source",return_value={"commit":SHA,"run":"12345"}):
                d.write_pair(folder,dict(env,GITHUB_JOB="build"))
                self.assertEqual(set(d.verify_pair(folder,env)["apks"]),set(d.APK_NAMES))
                (folder/d.APK_NAMES[0]).write_bytes(b"tampered")
                with self.assertRaises(ValueError):d.verify_pair(folder,env)
                (folder/d.APK_NAMES[0]).write_bytes(bytes(8))
                with patch.object(d,"source",return_value={"commit":SHA,"run":"999"}),self.assertRaises(ValueError):d.verify_pair(folder,env)
                (folder/"extra").write_text(PRIVATE)
                with self.assertRaises(ValueError):d.verify_pair(folder,env)

    def test_workflow_only_original_build_round_and_fixed_uploads(self):
        wf=(ROOT/d.WORKFLOW).read_text()
        self.assertIn("branches: ["+d.BRANCH+"]",wf)
        self.assertIn("timeout-minutes: 30",wf);self.assertIn("timeout-minutes: 40",wf)
        self.assertEqual(wf.count("android-emulator-runner@"),1)
        self.assertEqual(wf.count("actions/upload-artifact@"),2)
        self.assertEqual(wf.count("retention-days: 1"),2)
        for bad in ("workflow_dispatch:","pull_request:","secrets.","continue-on-error","assembleRelease","upload-artifact@v","path: ui-report/"):
            self.assertNotIn(bad,wf)

class NativeEvidence(unittest.TestCase):
    def test_native_exact_raw_junit_scope_and_fixed_receipts(self):
        with tempfile.TemporaryDirectory() as tmp:
            f=Path(tmp);total,skips=mock_suite(f)
            xml,suite,cases,counts,duration=d.native_suite(f)
            self.assertEqual(counts,dict(tests=total,passes=total-2-skips,failures=2,errors=0,skipped=skips))
            self.assertEqual(duration,123000)
            out=d.observe_targets(f,xml,suite,cases)
            for k in out:
                self.assertEqual(out[k]["original_method_status"],"FAIL")
                self.assertEqual(out[k]["surface_census"],["PRESENTED_HISTORY","NOT_AVAILABLE"])
            self.assertEqual(out["hiwear_round180"]["category"],"ACCOUNT_ABOVE_REGISTRY")
            self.assertEqual(out["sort_recreation100"]["category"],"ORIGINAL_RECREATION_ASSERTION")
            data=json.dumps(out)
            for secret in (PRIVATE,"-103923","998223","bounds=Rect","windowRoot=18","old=17","384"):self.assertNotIn(secret,data)
            mock_suite(f,fail=False)
            xml,suite,cases,counts,duration=d.native_suite(f)
            out=d.observe_targets(f,xml,suite,cases)
            self.assertTrue(all(v["category"]=="NO_REPRO_OBSERVED" and v["current_compositor_occlusion"]=="UNPROVEN" for v in out.values()))

    def test_native_identity_and_verdict_negative_controls(self):
        with tempfile.TemporaryDirectory() as tmp:
            f=Path(tmp)
            for what in ("wrong-status","second-terminal","truncated","foreign-class","bad-stage","group-split","bad-contract"):
                mock_suite(f);raw=f/"instrumentation.txt";text=raw.read_text()
                if what=="wrong-status":raw.write_text(text.replace("INSTRUMENTATION_STATUS_CODE: -2","INSTRUMENTATION_STATUS_CODE: 0",1))
                if what=="second-terminal":raw.write_text(text+"INSTRUMENTATION_CODE: -1\n")
                if what=="truncated":raw.write_text(text.rsplit("INSTRUMENTATION_CODE:",1)[0])
                if what=="foreign-class":raw.write_text(text.replace(d.EXPECTED_CLASSES[0],"foreign.Class",1))
                if what=="bad-stage":(f/"stages.txt").write_text("00:01:02 run instrumentation: "+d.HIWEAR+"\n")
                if what=="group-split":(f/"instrumentation-groups").mkdir()
                if what=="bad-contract":(f/"method-contract.json").write_text("{}")
                with self.subTest(what=what),self.assertRaises(ValueError):d.native_suite(f)
                if what=="group-split":(f/"instrumentation-groups").rmdir()

    def test_red_only_target_link_and_malformed_probe(self):
        with tempfile.TemporaryDirectory() as tmp:
            f=Path(tmp)
            for suffix in (""," surfacePair=UNKNOWN,arbitrary"," surfacePair=EMPTY,NOT_AVAILABLE "+PRIVATE):
                mock_suite(f,sort=sort_trace(pair=False))
                (f/"hiwear-account-diagnostics"/"hiwear-account-round-180-diagnostics.txt").write_text(sidecar(suffix))
                raw,suite,cases,*_=d.native_suite(f)
                out=d.observe_targets(f,raw,suite,cases)
                self.assertTrue(all(v["original_method_status"]=="FAIL" and "surface_census" not in v for v in out.values()))
            mock_suite(f,account="java.lang.AssertionError: "+PRIVATE+"\n",sort=sort_trace(pair=False,scale=180))
            raw,suite,cases,*_=d.native_suite(f)
            out=d.observe_targets(f,raw,suite,cases)
            self.assertTrue(all(v["category"]=="UNCLASSIFIED_FAILURE" for v in out.values()))

    def test_fence_and_original_status_not_synthesized(self):
        with tempfile.TemporaryDirectory() as tmp:
            env=event_env(tmp);subject=d.context(env);path=Path(tmp)
            with patch.object(d,"source",return_value=subject),patch.object(d,"verify_pair",return_value=subject):
                exit=path/"exit.json";exit.write_text('{"fence_exit":7,"runner_exit":null}')
                result=d.collect(env,report=path/"missing",exit_path=exit)
                self.assertEqual(result["diagnostic_outcome"],"NOT_RUN_FENCE_UNVERIFIED")
                self.assertFalse(result["original_applicable_gates_all_pass"])
                exit.write_text('{"fence_exit":0,"runner_exit":2}')
                result=d.collect(env,report=path/"missing",exit_path=exit)
                self.assertEqual(result["diagnostic_outcome"],"ORIGINAL_RUNNER_RED_UNVERIFIED")
                self.assertFalse(result["raw_junit_and_method_contract_verified"])

    def test_exercise_one_native_runner_preserves_nonzero_and_never_replays(self):
        from types import SimpleNamespace
        for fence,runner in ((9,None),(0,7),(0,0)):
            with tempfile.TemporaryDirectory() as tmp:
                env=event_env(tmp)
                prior=os.getcwd()
                try:
                    os.chdir(tmp)
                    original=[SimpleNamespace(returncode=fence)]
                    if runner is not None:original.append(SimpleNamespace(returncode=runner))
                    with patch.object(d,"verify_pair"),patch.object(d.subprocess,"run",side_effect=original) as calls:
                        rc=d.exercise(env)
                        self.assertEqual(rc,fence if fence else runner)
                        self.assertEqual(calls.call_count,len(original))
                        self.assertEqual(calls.call_args_list[0].args[0],["bash","scripts/ci-isolate-emulator.sh"])
                        if runner is not None:self.assertEqual(calls.call_args_list[1].args[0],["bash","scripts/ui/run-on-device.sh"])
                        self.assertEqual(json.loads(Path("diag-window-exit.json").read_text()),
                                         {"fence_exit":fence,"runner_exit":runner})
                    with patch.object(d,"verify_pair"),patch.object(d.subprocess,"run") as calls,self.assertRaises(ValueError):
                        d.exercise(env)
                    calls.assert_not_called()
                finally:os.chdir(prior)

    def test_complete_collector_red_inconclusive_and_missing_gate(self):
        with tempfile.TemporaryDirectory() as tmp:
            env=event_env(tmp);subject=d.context(env);f=Path(tmp)/"report";f.mkdir()
            pre={"schema":1,"preflight_only":True,"device_checks":"NOT_RUN","merge_authorized":False,"retries":[],
                 "serial":"emulator-5554","expected_api":"30","observed_api":"30","expected_abi":"x86","observed_abi":"x86",
                 "preflight_attempt":"1","preflight":"READY_FOR_FENCE","category":"NONE","phase":"complete","rc":0,
                 "sha":SHA,"run":"12345","run_attempt":"1"}
            (f/"emulator-preflight-emulator-5554-attempt1.json").write_text(json.dumps(pre))
            prior=ime.snapshot(Guest())
            binding={"serial":"emulator-5554","api":"30","profile":"round-watch","avd":"round-watch",
                     "deviceProfile":"wearos_small_round","nativeRound":"1","workflow":d.WORKFLOW_REF,
                     "sha":SHA,"run":"12345","attempt":"1"}
            ime_state={"schema":2,"route":"hosted-wear-30","binding":binding,"state":"verified",
                       "original":prior,"observed":prior,"restored":prior,"originalHidden":True,"observedHidden":True,
                       "restoredHidden":True,"instrumentationExit":0}
            (f/"hiwear-ime-host.json").write_text(json.dumps(ime_state))
            (f/"watch-later-evidence.json").write_text('{"status":"PASS","ignored":"'+PRIVATE+'"}')
            (f/"offline-feed-path-audit.json").write_text('{"result":"PASS"}')
            gates=("- Watch Later original screenshot integrity: exit 0; synthetic\n"
                   "- Offline cached feed private-path audit: exit 0; synthetic\n"
                   "- Clannad device screenrecord (day/night at 1.8x): exit 0; synthetic\n"
                   "- Isolated menu glyphs (API 30): exit 0; synthetic\n")
            (f/"job-summary.md").write_text(gates)
            exit=Path(tmp)/"exit.json"
            meta=dict(device("round-watch"),wm_size="Physical size: 384x384",wm_density="Physical density: 320")
            with patch.object(d,"source",return_value=subject),patch.object(d,"verify_pair",return_value=subject):
                for fail in (True,False):
                    total,skips=mock_suite(f,fail)
                    status={"commit":SHA,"device_id":"round-watch","api":"30","label":"圆屏手表",
                            "run_url":f"https://github.com/{d.REPO}/actions/runs/12345","strict_skip_contract":True,
                            "automatic_test_retry":False,"counts_known":True,"evidence_valid":True,"result":"FAIL" if fail else "PASS",
                            "tests":total,"failures":2 if fail else 0,"errors":0,"skipped":skips,
                            "instrumentation_exit":0,"hiwear_ime_host_exit":0,"screenshots":[PRIVATE],"device":meta}
                    (f/"status.json").write_text(json.dumps(status))
                    exit.write_text(json.dumps({"fence_exit":0,"runner_exit":1 if fail else 0}))
                    result=d.collect(env,report=f,exit_path=exit)
                    self.assertTrue(result["raw_junit_and_method_contract_verified"])
                    self.assertTrue(result["original_ime_restore_verified"])
                    self.assertEqual(result["diagnostic_outcome"],"ORIGINAL_NATIVE_ASSERTION_RED" if fail else "NO_REPRODUCTION_INCONCLUSIVE")
                    self.assertEqual(result["original_applicable_gates_all_pass"],not fail)
                    self.assertFalse(result["merge_authorized"])
                    self.assertNotIn(PRIVATE,json.dumps(result))
                # Even two individually passing targets cannot hide a missing original downstream gate.
                (f/"job-summary.md").write_text(gates.split("- Isolated")[0])
                result=d.collect(env,report=f,exit_path=exit)
                self.assertFalse(result["original_applicable_gates_all_pass"])
                self.assertNotEqual(result["diagnostic_outcome"],"NO_REPRODUCTION_INCONCLUSIVE")
                # Corrupt receipt cannot be converted to a pass or copied to the output.
                status["failures"]=1
                (f/"status.json").write_text(json.dumps(status))
                result=d.collect(env,report=f,exit_path=exit)
                self.assertNotIn("original_report",result)
                self.assertFalse(result["original_applicable_gates_all_pass"])

if __name__=="__main__":
    unittest.main()
