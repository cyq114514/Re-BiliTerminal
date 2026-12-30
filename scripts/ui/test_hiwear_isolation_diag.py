"""Host-only synthetic admission, pair, and sanitized group receipt controls."""
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from types import SimpleNamespace
from unittest.mock import patch

import hiwear_isolation_diag as d
import hiwear_fixture_ime_host as ime
from contracts.standard import select, materialize
from test_standard_method_contracts import device
from test_hiwear_fixture_ime_host import Guest
from test_hiwear_account_group import sample, xml

SHA="a"*40
ENV={"GITHUB_ACTIONS":"true","RUNNER_ENVIRONMENT":"github-hosted",
     "GITHUB_REPOSITORY":d.REPO,"GITHUB_REPOSITORY_ID":str(d.REPO_ID),
     "GITHUB_EVENT_NAME":"push","GITHUB_REF":d.REF,"GITHUB_WORKFLOW_REF":d.WORKFLOW_REF,
     "GITHUB_RUN_ATTEMPT":"1","GITHUB_WORKFLOW_SHA":SHA,"GITHUB_SHA":SHA,
     "GITHUB_RUN_ID":"12345","GITHUB_JOB":"round","ANDROID_SERIAL":"emulator-5554",
     "HIWEAR_IME_PIN":"emulator-5554",**d.ROUND_ENV}
EVENT={"ref":d.REF,"before":"0"*40,"after":SHA,"created":True,"deleted":False,"forced":False,
       "head_commit":{"id":SHA},"repository":{"full_name":d.REPO,"id":d.REPO_ID}}
ROOT=Path(__file__).resolve().parents[2]


def event_env(tmp):
    path=Path(tmp)/"event.json"
    path.write_text(json.dumps(EVENT))
    return dict(ENV,GITHUB_EVENT_PATH=str(path))


class Identity(unittest.TestCase):
    def test_created_attempt_one_exact_subject_only(self):
        self.assertFalse(d.round_context(ENV,EVENT)["merge_authorized"])
        self.assertEqual(d.round_context(ENV,dict(EVENT,head_commit=None))["commit"],SHA)
        for key,value in (
            ("GITHUB_REPOSITORY","other/repo"),("GITHUB_REPOSITORY_ID","1"),
            ("GITHUB_RUN_ATTEMPT","2"),("GITHUB_EVENT_NAME","pull_request"),
            ("GITHUB_EVENT_NAME","workflow_dispatch"),("GITHUB_EVENT_NAME","schedule"),
            ("GITHUB_REF","refs/heads/main"),("GITHUB_WORKFLOW_REF",d.WORKFLOW_REF+"-wrong"),
            ("GITHUB_WORKFLOW_SHA","b"*40),("GITHUB_SHA","b"*40),
            ("GITHUB_JOB","build"),("RUNNER_ENVIRONMENT","self-hosted"),
            ("UI_DEVICE_ID","square-watch"),("UI_PROFILE","wearos_square"),("UI_ROUND","0"),
            ("UI_TARGET","default"),("UI_API","28"),("CI_EXPECTED_SERIAL","emulator-5556"),
            ("UI_ACCEPTANCE_RUN","true"),("UI_PKG","foreign")):
            with self.subTest(key=key),self.assertRaises(ValueError):
                d.round_context(dict(ENV,**{key:value}),EVENT)
        for key,value in (("created",False),("created",1),("before","b"*40),("after","b"*40),
                          ("forced",True),("deleted",True),("head_commit",{}),
                          ("head_commit",{"id":"b"*40}),("repository",{"full_name":d.REPO,"id":True}),
                          ("repository",{"full_name":d.REPO,"id":d.REPO_ID+1}),
                          ("ref","refs/heads/main")):
            with self.subTest(key=key),self.assertRaises(ValueError):
                d.round_context(ENV,dict(EVENT,**{key:value}))

    def test_original_standard_contract_and_narrow_ime_admission(self):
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
            guest=Guest();guest.serial="emulator-5554";guest.avd="round-watch"
            with patch.dict(os.environ,env,clear=True):
                self.assertEqual(ime.guest(guest)["workflow"],d.WORKFLOW_REF)
                self.assertEqual(guest.writes,[])
                with patch.dict(os.environ,GITHUB_RUN_ATTEMPT="2"),self.assertRaises(ValueError):ime.guest(guest)
                guest.serial="emulator-5556"
                with self.assertRaises(ValueError):ime.guest(guest)
                self.assertEqual(guest.writes,[])

    def test_source_exact_reviewed_blob_diff_and_workflow_scope(self):
        for name,expected in d.REVIEWED.items():
            raw=(ROOT/name).read_bytes()
            self.assertEqual(hashlib.sha1(b"blob "+str(len(raw)).encode()+b"\0"+raw).hexdigest(),expected)
        diff=subprocess.run(["git","diff","--binary","--full-index",d.PARENT,"HEAD","--",*sorted(d.REVIEWED)],
                            cwd=ROOT,capture_output=True,check=True).stdout
        self.assertEqual(hashlib.sha256(diff).hexdigest(),d.REVIEWED_DIFF_SHA256)
        with tempfile.TemporaryDirectory() as tmp:
            env=event_env(tmp)
            calls={("show","-s","--format=%H %P","HEAD"):SHA+" "+d.PARENT,
                   ("show","-s","--format=%T",d.PARENT):d.PARENT_TREE,
                   ("diff-tree","--no-commit-id","--name-only","-r",d.PARENT,"HEAD"):"\n".join(sorted(d.ALLOWED)),
                   ("status","--porcelain","--untracked-files=no"):"",
                   ("show","-s","--format=%T","HEAD"):"b"*40}
            calls.update({("ls-tree","HEAD","--",p):f"100644 blob {b}\t{p}" for p,b in d.REVIEWED.items()})
            with patch.object(d,"git",side_effect=lambda *args:calls[args]),patch.object(d.subprocess,"run",return_value=SimpleNamespace(stdout=diff)):
                self.assertEqual(d.source(env)["reviewed_diff_sha256"],d.REVIEWED_DIFF_SHA256)
                for key,wrong in (
                    (("show","-s","--format=%H %P","HEAD"),SHA+" "+"c"*40),
                    (("show","-s","--format=%T",d.PARENT),"c"*40),
                    (("diff-tree","--no-commit-id","--name-only","-r",d.PARENT,"HEAD"),"unreviewed.java"),
                    (("status","--porcelain","--untracked-files=no"),"dirty")):
                    original=calls[key];calls[key]=wrong
                    with self.assertRaises(ValueError):d.source(env)
                    calls[key]=original
                with patch.object(d.subprocess,"run",return_value=SimpleNamespace(stdout=diff+b"wrong")),self.assertRaises(ValueError):
                    d.source(env)
        workflow=(ROOT/d.WORKFLOW).read_text()
        self.assertIn("branches: ["+d.BRANCH+"]",workflow)
        self.assertEqual(workflow.count("persist-credentials: false"),2)
        for forbidden in ("secrets.","workflow_dispatch:","pull_request:","contents: write","id-token: write","path: ui-report/"):
            self.assertNotIn(forbidden,workflow)
        self.assertEqual(workflow.count("actions/upload-artifact@"),2)
        self.assertIn("path: diag-isolation-pair/",workflow)
        self.assertIn("path: diag-isolation-receipt.json",workflow)
        self.assertIn("api-level: 30",workflow)
        self.assertIn("profile: wearos_small_round",workflow)
        self.assertIn("hiwear_isolation_diag.py exercise",workflow)
        self.assertNotIn("continue-on-error:",workflow)
        self.assertEqual(len(d.EXPECTED_CLASSES),21)
        self.assertEqual(d.group_module().plan(",".join(d.EXPECTED_CLASSES))["hiwear-account"],
                         [d.UI+"HiwearAccountDeviceTest"])
        for cls in d.EXPECTED_CLASSES:
            self.assertTrue((ROOT/"app/src/androidTest/java"/Path(cls.replace(".","/")+".java")).is_file(),cls)
        policy=json.loads(d.CONTRACT.read_text())
        self.assertTrue({x.partition("#")[0] for x in policy["required_methods"]}<=set(d.EXPECTED_CLASSES))

    def test_same_run_pair_hash_and_extra_file_failure(self):
        with tempfile.TemporaryDirectory() as tmp:
            env=event_env(tmp)
            folder=Path(tmp)/"pair";folder.mkdir()
            for filename in d.APK_NAMES:(folder/filename).write_bytes(b"synthetic unsigned fixture"+filename.encode())
            with patch.object(d,"source",side_effect=lambda e:{**d.context(e),"tree":"b"*40}):
                d.write_pair(folder,dict(env,GITHUB_JOB="build"))
                self.assertFalse(d.verify_pair(folder,env)["merge_authorized"])
                with self.assertRaises(ValueError):
                    d.verify_pair(folder,dict(env,GITHUB_RUN_ID="12346"))
                with self.assertRaises(ValueError):d.write_pair(folder,dict(env,GITHUB_JOB="round"))
                (folder/"extra").touch()
                with self.assertRaises(ValueError):d.verify_pair(folder,env)
                (folder/"extra").unlink()
                target=folder/d.APK_NAMES[0];target.write_bytes(b"changed")
                with self.assertRaises(ValueError):d.verify_pair(folder,env)
                target.unlink();target.symlink_to(folder/d.APK_NAMES[1])
                with self.assertRaises((ValueError,OSError)):d.verify_pair(folder,env)


def make_report_fixture(tmp,*,account_fail=False,invalid_ownership=False,runner_exit=0,
                        missing_gate=False,wrong_plan=False,wrong_aggregate=False,missing_raw=False):
    report=Path(tmp)/"report";report.mkdir()
    grouped=report/"instrumentation-groups";grouped.mkdir()
    g=d.group_module()
    plan=g.plan(",".join(d.EXPECTED_CLASSES))
    (grouped/"plan.json").write_bytes(g.canonical_json(plan))
    policy=json.loads(d.CONTRACT.read_text())
    methods=[]
    for cls in plan["remainder"]:
        rows=[(cls,mid.partition("#")[2],"PASS") for mid in policy["required_methods"] if mid.partition("#")[0]==cls]
        rows += [(cls,mid.partition("#")[2],"SKIP") for mid in policy["allowed_skips"] if mid.partition("#")[0]==cls]
        methods.extend(rows or [(cls,"syntheticHostCoverage","PASS")])
    case_sets=[]
    for group in g.GROUPS:
        sub=grouped/group;sub.mkdir()
        raw,rows=sample(group,account_fail,methods_override=methods if group=="remainder" else None)
        if group=="hiwear-account" and invalid_ownership:
            raw=raw.replace("defaultWindowsOff=true","defaultWindowsOff=false",1)
        rawfile=report/"instrumentation.txt" if group=="remainder" else sub/"instrumentation.txt"
        rawfile.write_text(raw)
        xmlfile=sub/"TEST-ui-smoke.xml";xmlfile.write_bytes(xml(rows))
        case_sets.append(rows)
    g.compose([grouped/x/"TEST-ui-smoke.xml" for x in g.GROUPS],report/"TEST-ui-smoke.xml")
    merged={**case_sets[0],**case_sets[1]}
    observed=d.counts(merged)
    if wrong_plan:
        altered={**plan,"remainder":[x for x in plan["remainder"] if not x.endswith("OfflineFeedPlaybackDeviceTest")]}
        (grouped/"plan.json").write_bytes(g.canonical_json(altered))
    if wrong_aggregate:
        (report/"TEST-ui-smoke.xml").write_bytes(xml(case_sets[0]))
    if missing_raw:(grouped/"hiwear-account"/"instrumentation.txt").unlink()
    (report/"method-contract.json").write_text(json.dumps(policy))
    (report/"emulator-preflight-emulator-5554-attempt1.json").write_text(json.dumps({
        "schema":1,"preflight_only":True,"device_checks":"NOT_RUN","merge_authorized":False,"retries":[],
        "serial":"emulator-5554","expected_api":"30","observed_api":"30","expected_abi":"x86",
        "observed_abi":"x86","preflight_attempt":"1","preflight":"READY_FOR_FENCE","category":"NONE",
        "phase":"complete","rc":0,"sha":SHA,"run":ENV["GITHUB_RUN_ID"],"run_attempt":"1"}))
    status={"commit":SHA,"device_id":"round-watch","api":"30","strict_skip_contract":True,
        "result":"FAIL" if account_fail else "INFRA_FAILED" if invalid_ownership else "PASS",
        "counts_known":True,"evidence_valid":not invalid_ownership,
        "tests":observed["tests"],"failures":observed["failures"],"errors":observed["errors"],"skipped":observed["skipped"],
        "instrumentation_exit":2 if invalid_ownership else 0,"hiwear_ime_host_exit":0,
        "device":{"wm_size":"Physical size: 384x384","wm_density":"Physical density: 320"},
        "screenshots":["SENSITIVE_SYNTHETIC_SHOT.png"],"infra_reason":"SENSITIVE_SYNTHETIC_REASON"}
    (report/"status.json").write_text(json.dumps(status))
    (report/"watch-later-evidence.json").write_text(json.dumps({"status":"FAIL" if missing_gate else "PASS","reason":"PRIVATE_SYNTHETIC"}))
    (report/"offline-feed-path-audit.json").write_text('{"result":"PASS"}')
    (report/"job-summary.md").write_text("\n".join((
        "- Watch Later original screenshot integrity: exit "+("2" if missing_gate else "0")+"; see report.",
        "- Offline cached feed private-path audit: exit 0; see report.",
        "- Clannad device screenrecord (day/night at 1.8x): exit 0; see report.",
        "- Isolated menu glyphs (API 30): exit 0; see report."
    )))
    exit_path=Path(tmp)/"exit.json"
    exit_path.write_text(json.dumps({"fence_exit":0,"runner_exit":runner_exit}))
    return report,exit_path


class Collector(unittest.TestCase):
    def observe(self,tmp,report,exit_path):
        env=event_env(tmp)
        subject=d.context(env)
        with patch.object(d,"verify_pair",return_value={**subject,"tree":"b"*40,
                    "apks":{name:("c"*64) for name in d.APK_NAMES}}):
            return d.collect(env,report,exit_path)

    def test_synthetic_complete_shape_proves_only_diagnostic_no_merge(self):
        with tempfile.TemporaryDirectory() as tmp:
            report,exit_path=make_report_fixture(tmp)
            out=self.observe(tmp,report,exit_path)
            self.assertEqual(out["diagnostic_outcome"],"DIAGNOSTIC_APPLICABLE_GATES_PASSED")
            self.assertTrue(out["original_applicable_gates_all_pass"])
            self.assertTrue(out["both_profiles_exclusive_scopes_proved"])
            self.assertTrue(out["aggregate_exact"] and out["original_method_contract_verified"] and out["hard_watchdog_completed"])
            self.assertEqual(out["groups"]["hiwear-account"]["startup"],{"first_listener":True,"default_windows_off":True,"exclusive":True})
            self.assertEqual(out["groups"]["remainder"]["class_count"],20)
            for profile in d.PROFILE_METHODS:
                self.assertEqual(out["groups"]["hiwear-account"]["profiles"][profile]["fixed_receipts"],
                                 {"baseline":1,"acquired":2,"released":2})
            self.assertFalse(out["merge_authorized"])
            self.assertEqual(out["pr_only_external_mp4"],"NOT_RUN")
            self.assertEqual(out["pr_cache_pilot"],"NOT_RUN")
            self.assertNotIn("SENSITIVE_SYNTHETIC",json.dumps(out))
            self.assertNotIn("PRIVATE_SYNTHETIC",json.dumps(out))

    def test_real_failure_shape_partial_ownership_never_green(self):
        with tempfile.TemporaryDirectory() as tmp:
            report,exit_path=make_report_fixture(tmp,account_fail=True,runner_exit=1)
            out=self.observe(tmp,report,exit_path)
            self.assertEqual(out["diagnostic_outcome"],"ORIGINAL_APPLICABLE_RED")
            self.assertFalse(out["original_applicable_gates_all_pass"])
            self.assertTrue(out["aggregate_exact"] and out["original_method_contract_verified"])
            self.assertEqual(out["groups"]["hiwear-account"]["profiles"]["square-100"]["method_status"],"FAIL")
            self.assertEqual(out["groups"]["hiwear-account"]["profiles"]["square-100"]["fixed_receipts"],{"baseline":1,"acquired":1,"released":0})
            self.assertFalse(out["both_profiles_exclusive_scopes_proved"])
            self.assertNotIn("AssertionError",json.dumps(out))
        with tempfile.TemporaryDirectory() as tmp:
            report,exit_path=make_report_fixture(tmp,invalid_ownership=True,runner_exit=2)
            out=self.observe(tmp,report,exit_path)
            self.assertTrue(out["groups"]["hiwear-account"]["raw_junit_verified"])
            self.assertFalse(out["groups"]["hiwear-account"]["ownership_envelopes_verified"])
            self.assertFalse(out["groups"]["hiwear-account"]["startup"]["default_windows_off"])
            self.assertFalse(out["original_applicable_gates_all_pass"])
            self.assertEqual(out["diagnostic_outcome"],"RUNNER_NONZERO_OWNERSHIP_OR_EVIDENCE_UNVERIFIED")

    def test_contradictory_original_scope_gates_and_partial_evidence_red(self):
        for option in ("missing_gate","wrong_plan","wrong_aggregate","missing_raw"):
            with self.subTest(option=option),tempfile.TemporaryDirectory() as tmp:
                report,exit_path=make_report_fixture(tmp,**{option:True})
                out=self.observe(tmp,report,exit_path)
                self.assertFalse(out["original_applicable_gates_all_pass"])
                self.assertNotEqual(out["diagnostic_outcome"],"DIAGNOSTIC_APPLICABLE_GATES_PASSED")
        with tempfile.TemporaryDirectory() as tmp:
            report,exit_path=make_report_fixture(tmp)
            g=d.group_module()
            g.write_first_rc(report/"instrumentation-groups","remainder",42)
            out=self.observe(tmp,report,exit_path)
            self.assertFalse(out["original_applicable_gates_all_pass"])
        with tempfile.TemporaryDirectory() as tmp:
            report,exit_path=make_report_fixture(tmp)
            exit_path.write_text('{"fence_exit":1,"runner_exit":null}')
            out=self.observe(tmp,report,exit_path)
            self.assertEqual(out["diagnostic_outcome"],"NOT_RUN_FENCE_UNVERIFIED")
            self.assertNotIn("groups",out)


if __name__=="__main__":
    unittest.main()
