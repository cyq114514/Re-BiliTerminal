"""Offline adversarial controls for the public CLI and actual Actions plan entry point."""
from copy import deepcopy
from io import BytesIO,StringIO
import json
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch
from zipfile import ZipFile

import candidate_audit as gate
import risk
ROOT=gate.ROOT
SUB={"pr":8,"base":"1"*40,"head":"2"*40,"merge":"3"*40,"tree":"4"*40,"repository":gate.REPO}
R={"id":92,"run_attempt":1,"run_number":7,"created_at":"2026-12-22T12:00:07Z","event":"pull_request",
   "path":".github/workflows/ci.yml","head_sha":SUB["head"],"repository":{"full_name":gate.REPO},
   "pull_requests":[{"number":8}],"status":"completed","conclusion":"success"}
STAMP=("2026-12-22T12:00:00Z",False)


def archive(entries):
    b=BytesIO()
    with ZipFile(b,"w") as z:
        for k,v in entries.items():
            z.writestr(k,v if isinstance(v,bytes) else json.dumps(v))
    return ZipFile(BytesIO(b.getvalue()))


def jobspec(name,steps):
    return {"name":name,"run_id":92,"status":"completed","conclusion":"success","steps":[
        {"name":s,"status":"completed","conclusion":"success"} for s in steps]}


def xml(ids):
    text="<testsuite>"
    for key in ids:
        c,m=key.split("#")
        text+=f'<testcase classname="{c}" name="{m}" />'
    return (text+"</testsuite>").encode()


def real_contract(lane="small-phone"):
    return json.loads((ROOT/"scripts/ui/contracts"/f"{lane}-api{gate.UI[lane][1]}.json").read_text())


def ui_fixture(lane):
    names=real_contract(lane)["required_methods"]
    sdk,target,arch,profile,rd,wear=gate.standard.LANES[lane]
    return {"status.json":{"api":sdk,"commit":SUB["merge"],"device_id":lane,
            "run_url":f"https://github.com/{gate.REPO}/actions/runs/92","result":"PASS","counts_known":True,
            "evidence_valid":True,"strict_skip_contract":True,"instrumentation_exit":0,"failures":0,"errors":0,
            "tests":len(names),"executed":len(names),"skipped":0,"device":{"sdk":sdk,"api":sdk,
            "device_id":lane,"target":target,"arch":arch,"profile":profile,"round":rd,"characteristics":"watch" if wear else "phone"}},
            "method-contract.json":real_contract(lane),"TEST-ui-smoke.xml":xml(names)}


def event_fixture():
    return {"number":8,"action":"synchronize","repository":{"full_name":gate.REPO},"pull_request":{
        "number":8,"state":"open","draft":False,"base":{"sha":SUB["base"],"ref":"main","repo":{"full_name":gate.REPO}},
        "head":{"sha":SUB["head"],"ref":"topic","repo":{"full_name":gate.REPO}}}}


class Source:
    def __init__(self,rows):
        self.rows=rows
    def get(self,path):
        return {"total_count":len(self.rows),"workflow_runs":self.rows}


class RiskTests(unittest.TestCase):
    def test_closed_scope(self):
        for paths in ([],["gradle.properties"],["future/module.rb"],["docs/note.md","scripts/new.py"],
                      ["docs/ci-visual-contract.md"],[".github/workflows/x.yml"]):
            with self.subTest(paths=paths):
                d=risk.policy(paths,True,True)
                self.assertEqual((d["risk"],len(d["standard_profiles"])),("FULL",4))
                self.assertEqual(d["preflight"],"CANDIDATE")
                self.assertEqual(set(d["l1_every_pr"]),risk.plan.L1)
                self.assertFalse(d["suppress_jobs"] or d["merge_authorized"])
                self.assertEqual((d["max_preflight_candidates"],d["max_final_merges"]),(3,1))

    def test_trusted_docs_and_targeted(self):
        self.assertEqual(risk.policy(["docs/开发.md"],True,True)["risk"],"LIGHT")
        self.assertEqual(risk.policy([risk.plan.ACTIVITY+"search/SearchFragment.java"],True,False)["standard_profiles"],
                         ["round-watch","small-phone"])
        self.assertEqual(risk.policy(["docs/开发.md"],False,True)["risk"],"FULL")
        self.assertEqual(risk.policy(["docs/开发.md"],False,True)["preflight"],"CANDIDATE")
        self.assertEqual(risk.policy(["docs/开发.md"],True,False)["preflight"],"CANDIDATE")

    def test_workflow_transition_wires_and_unchanged_heavy_default(self):
        wf=risk.yaml.load((ROOT/".github/workflows/ci-scope-advisory.yml").read_text(),Loader=risk.yaml.BaseLoader)
        self.assertEqual(set(wf["on"]["pull_request"]["types"]),risk.ACTIONS)
        self.assertEqual(wf["permissions"],{"contents":"read"})
        self.assertEqual(wf["jobs"]["scope"]["if"],"needs.identity.outputs.status == 'MATCH'")
        self.assertEqual(sum("scripts/ci_scope/risk.py" in t.get("run","") for t in wf["jobs"]["scope"]["steps"]),1)
        for f in ("ci","legacy-resource-compat","indexed-dash-compat","short-video-legacy"):
            self.assertNotIn("ci_scope/risk.py",(ROOT/f".github/workflows/{f}.yml").read_text())

    def test_exact_depth_two_public_plan_and_lifecycle(self):
        with TemporaryDirectory() as td:
            root=Path(td);src=root/"source";dest=root/"candidate";src.mkdir()
            def git(at,*args):
                return subprocess.check_output(["git","-C",str(at),*args],stderr=subprocess.PIPE,text=True).strip()
            git(src,"init","-q","-b","main");git(src,"config","user.name","Test")
            git(src,"config","user.email","test@invalid.local");git(src,"config","commit.gpgsign","false")
            (src/".github/workflows").mkdir(parents=True)
            (src/".github/workflows/new-flow.yaml").write_text("on:\n  pull_request:\n    paths: ['**/SearchFragment.java']\njobs: {}\n")
            f=src/(risk.plan.ACTIVITY+"search/SearchFragment.java");f.parent.mkdir(parents=True);f.touch()
            git(src,"add","-A");git(src,"commit","-qm","base");base=git(src,"rev-parse","HEAD")
            git(src,"switch","-qc","topic");f.write_text("new")
            git(src,"add","-A");git(src,"commit","-qm","fix [watch-regression]");head=git(src,"rev-parse","HEAD")
            git(src,"switch","main");git(src,"merge","-q","--no-ff","topic","-m","test merge");merge=git(src,"rev-parse","HEAD")
            git(root,"clone","--depth=2","-qb","main",src.as_uri(),str(dest))
            self.assertEqual(git(dest,"rev-parse","--is-shallow-repository"),"true")
            event=event_fixture();pr=event["pull_request"];pr["base"]["sha"]=base;pr["head"]["sha"]=head
            env=dict(os.environ,GITHUB_EVENT_PATH=str(root/"event"),GITHUB_REPOSITORY=gate.REPO,
                     GITHUB_SHA=merge,GITHUB_STEP_SUMMARY=str(root/"summary"),RISK_OUTPUT=str(root/"plan"))
            def run(action,draft,ok=True):
                event["action"]=action;pr["draft"]=draft;(root/"event").write_text(json.dumps(event))
                r=subprocess.run([sys.executable,"-B",str(ROOT/"scripts/ci_scope/risk.py")],cwd=dest,env=env,capture_output=True)
                self.assertEqual(r.returncode==0,ok,r.stderr.decode()[-260:])
                if ok:
                    return json.loads((root/"plan").read_text())
            for action,draft in (("opened",True),("ready_for_review",False),("converted_to_draft",True),
                                 ("synchronize",True),("reopened",False)):
                d=run(action,draft)
                self.assertEqual(d["phase"],"DEVELOPMENT" if draft else "FROZEN_REVIEW")
                self.assertEqual(d["risk"],"TARGETED")
                self.assertEqual(d["candidate"]["tree"],git(dest,"rev-parse","HEAD^{tree}"))
                self.assertIn("new-flow.yaml",d["specialized_workflows"])
                self.assertIn("square-watch",d["standard_profiles"])
                self.assertFalse(d["merge_authorized"]);self.assertEqual(d["product_evidence"],"NOT_RUN")
            run("ready_for_review",True,False);run("converted_to_draft",False,False)
            pr["head"]["repo"]["full_name"]="other/fork"
            self.assertEqual(run("opened",False)["risk"],"FULL")
            pr["base"]["sha"],pr["head"]["sha"]=head,base;run("synchronize",False,False)
            pr["base"]["sha"]="a"*40;pr["head"]["sha"]=head;run("synchronize",False,False)
            pr["base"]["sha"]=base;env["GITHUB_SHA"]=base;run("synchronize",False,False)

    def test_removed_or_disabled_new_lane_stays_in_shadow(self):
        names=[".github/workflows/deleted-feature.yml",".github/workflows/retargeted-feature.yml"]
        active=b"on:\n  pull_request:\n    branches: [main]\n"
        def git(*args):
            if args[0]=="ls-tree":
                paths=names if SUB["base"] in args else names[1:]
                return b"".join(p.encode()+b"\0" for p in paths)
            if args[0]=="rev-parse":return SUB["tree"].encode()
            if args[0]=="show" and args[1]=="-s":return b"ordinary commit"
            return active if args[-1].startswith(SUB["base"]+":") else b"on:\n  workflow_dispatch:\n"
        with patch.object(risk.plan,"git",side_effect=git),patch.object(risk.plan,"candidate",return_value=names):
            d=risk.from_event(event_fixture(),SUB["merge"],gate.REPO)
        self.assertEqual(d["retired_workflows_review_required"],["deleted-feature.yml"])
        self.assertTrue({"deleted-feature.yml","retargeted-feature.yml"}<=set(d["specialized_workflows"]))
        self.assertFalse(d["suppress_jobs"] or d["merge_authorized"])

    def test_cross_domain_nonleaf_unknown_and_new_structural_are_full(self):
        search=risk.plan.ACTIVITY+"search/SearchFragment.java";reply=risk.plan.ACTIVITY+"reply/ReplyFragment.java"
        for paths in ([search,reply],[risk.plan.ACTIVITY+"search/nested/Indirect.kt"],
                      [risk.plan.ACTIVITY+"search/Other.java"],[search,"docs/note.md"],
                      [risk.plan.ACTIVITY+"search/SearchActivity.java"]):
            self.assertEqual(risk.policy(paths,True,True)["risk"],"FULL")
        for present in (SUB["base"],SUB["merge"]):
            def git(*args):
                if args[0]=="rev-parse":return SUB["tree"].encode()
                if args[0]=="--literal-pathspecs":return search.encode()+b"\0" if present in args else b""
                return b""
            with patch.object(risk.plan,"candidate",return_value=[search]),patch.object(risk.plan,"git",side_effect=git):
                d=risk.from_event(event_fixture(),SUB["merge"],gate.REPO)
            self.assertEqual(d["risk"],"FULL");self.assertIn("added-or-deleted-code",d["reasons"])
            self.assertTrue({w+".yml" for w in risk.SPECIAL}<=set(d["specialized_workflows"]))

    def test_latest_refuses_newer_red_or_missing_identity(self):
        older=dict(R,id=90);new=dict(R,id=93,conclusion="failure")
        chosen=gate.latest(Source([new,older]),"ci.yml",SUB,STAMP)
        self.assertEqual((chosen["id"],chosen["conclusion"]),(93,"failure"))
        for key,bad in (("head_sha","9"*40),("event","push"),("pull_requests",[]),("path",".github/workflows/local.yml")):
            with self.subTest(key=key),self.assertRaises(gate.Blocked):
                gate.latest(Source([dict(R,**{key:bad})]),"ci.yml",SUB,STAMP)
        self.assertIsNone(gate.latest(Source([dict(R,pull_requests=[{"number":99}])]),"ci.yml",SUB,STAMP))
        for cutoff in [(R["created_at"],True),("2026-12-22T12:01:00Z",True)]:
            with self.assertRaises(gate.Blocked):gate.latest(Source([R]),"ci.yml",SUB,cutoff)
        self.assertEqual(gate.latest(Source([R]),"ci.yml",SUB,(R["created_at"],False)),R)

    def test_draft_stale_and_truncated_remote_history(self):
        class Remote:
            def __init__(self,draft=False,main=SUB["base"],huge=False):self.draft,self.main,self.huge=draft,main,huge
            def get(self,path):
                if path=="pulls/8":
                    pr=event_fixture()["pull_request"]
                    return dict(pr,draft=self.draft,merge_commit_sha=SUB["merge"],created_at=STAMP[0])
                if path=="git/ref/heads/main":return {"object":{"sha":self.main}}
                if self.huge:return [{"event":"other"}]*100
                return [{"event":"ready_for_review","created_at":R["created_at"]}]
        with patch.object(risk,"from_event",return_value={"candidate":SUB}):
            self.assertEqual(gate.snapshot(Remote(),8)[1],(R["created_at"],True))
            for gh in (Remote(draft=True),Remote(main="7"*40),Remote(huge=True)):
                with self.assertRaises(gate.Blocked):gate.snapshot(gh,8)

    def test_failed_skipped_missing_job_step_and_retry(self):
        j=jobspec("example",["exercise","record"]);gate.steps([j],"example",["exercise","record"])
        for jobs in ([],[j,j],[dict(j,status="in_progress")],[dict(j,conclusion="cancelled")],
                     [dict(j,conclusion="failure")],[dict(j,conclusion="skipped")],
                     [dict(j,steps=[])],[dict(j,steps=[dict(j["steps"][0],conclusion="skipped")])]):
            with self.assertRaises(gate.Blocked):gate.steps(jobs,"example",["exercise"])
        class Historic(Source):
            def get(self,path):
                if "/jobs?" in path:
                    return {"total_count":1,"jobs":[dict(j,conclusion="failure" if "/1/" in path else "success")]}
                return super().get(path)
        with patch.object(risk.plan,"git",side_effect=lambda *args:(ROOT/args[-1].split(":")[-1]).read_bytes()):
            for conclusion in ("cancelled","failure","skipped"):
                _,e=gate.observed(Historic([dict(R,conclusion=conclusion)]),{"candidate":SUB},STAMP)
                self.assertEqual(e["standard"]["latest_conclusion"],conclusion)
            _,e=gate.observed(Historic([dict(R,run_attempt=2)]),{"candidate":SUB},STAMP)
            self.assertEqual(e["standard"]["status"],"RETRY_REQUIRES_ORIGINAL_ATTEMPT_REVIEW")
            self.assertEqual([x["unattested_job_states"] for x in e["standard"]["attempts"]],[{"failure":1},{"success":1}])

    def test_build_rehash_and_exact_tree(self):
        items={n:n.encode() for n in gate.APKS}
        receipt={"schema":1,"sha":SUB["merge"],"tree":SUB["tree"],"run_id":str(R["id"]),
                 "attempt":"1","sha256":{n:gate.hashlib.sha256(b).hexdigest() for n,b in items.items()}}
        with archive(dict(items,**{"ci-debug-subject.json":receipt})) as z:gate.build(z,SUB,R)
        for bad in (dict(receipt,tree=SUB["head"]),dict(receipt,attempt="2"),dict(receipt,schema=True),
                    dict(receipt,run_id="97"),dict(receipt,sha256={}),dict(receipt,sha=SUB["base"])):
            with archive(dict(items,**{"ci-debug-subject.json":bad})) as z,self.assertRaises(gate.Blocked):gate.build(z,SUB,R)
        with archive(dict(items,**{gate.APKS[0]:b"another","ci-debug-subject.json":receipt})) as z,self.assertRaises(gate.Blocked):
            gate.build(z,SUB,R)

    def test_raw_junit_and_real_method_contract_not_green_badge(self):
        items=ui_fixture("small-phone")
        with archive(items) as z:self.assertGreater(gate.ui(z,"small-phone",SUB,R)["PASS"],0)
        for key,val in (("commit",SUB["head"]),("evidence_valid",False),("failures",True),("instrumentation_exit",1),
                        ("strict_skip_contract",False),("executed",False),("run_url","an artifact link")):
            bad=deepcopy(items);bad["status.json"][key]=val
            with archive(bad) as z,self.assertRaises(ValueError):gate.ui(z,"small-phone",SUB,R)
        for raw in (b"<testsuite/>",xml(["wrong#green"]),xml(real_contract()["required_methods"][:-1]),
                    b'<testsuite><testcase classname="A" name="a"><skipped/></testcase></testsuite>',
                    b'<!DOCTYPE xml><testsuite/>'):
            with archive(dict(items,**{"TEST-ui-smoke.xml":raw})) as z,self.assertRaises(ValueError):gate.ui(z,"small-phone",SUB,R)

    def test_square_legal_opt_in_only_at_exact_head_and_no_extra_skip(self):
        items=ui_fixture("square-watch");policy=items["method-contract.json"]
        method="com.RobinNotBad.BiliClient.ui.PlayerResumeDeviceTest#roundLiveClockStaysAboveBottomControlsAfterTheyHide"
        cls,m=method.split("#")
        policy["allowed_skips"][method]="Opt-in square Wear visual run selects PlayerResumeDeviceTest; the round-clock assertion requires shape=round."
        raw=items["TEST-ui-smoke.xml"].replace(b"</testsuite>",f'<testcase classname="{cls}" name="{m}"><skipped/></testcase></testsuite>'.encode())
        items["TEST-ui-smoke.xml"]=raw;items["status.json"]["tests"]+=1;items["status.json"]["skipped"]+=1
        with patch.object(risk.plan,"git",return_value=b"note [watch-regression]") as command:
            with archive(items) as z:self.assertEqual(gate.ui(z,"square-watch",SUB,R)["SKIP"],1)
            command.assert_called_once_with("show","-s","--format=%B",SUB["head"])
            for mutation in ("allow-extra","delete-required"):
                bad=deepcopy(items)
                if mutation=="allow-extra":bad["method-contract.json"]["allowed_skips"]["A#bad"]="not reviewed"
                else:bad["method-contract.json"]["required_methods"].pop()
                with archive(bad) as z,self.assertRaisesRegex(gate.Blocked,"METHOD_CONTRACT"):gate.ui(z,"square-watch",SUB,R)
            bad=dict(items,**{"TEST-ui-smoke.xml":raw.replace(m.encode(),b"notThisRoundClock")})
            with archive(bad) as z,self.assertRaises(ValueError):gate.ui(z,"square-watch",SUB,R)
            bad=dict(items);bad.pop("method-contract.json")
            with archive(bad) as z,self.assertRaises(ValueError):gate.ui(z,"square-watch",SUB,R)
        for marker in (b"ordinary commit",b"note-[watch-regression]",b"[watch-regression]-part"):
            with patch.object(risk.plan,"git",return_value=marker),archive(items) as z,self.assertRaisesRegex(gate.Blocked,"METHOD_CONTRACT"):
                gate.ui(z,"square-watch",SUB,R)
        replay=deepcopy(items);replay["status.json"]["commit"]=SUB["head"]
        with patch.object(risk.plan,"git",return_value=b"[watch-regression]"),archive(replay) as z,self.assertRaisesRegex(gate.Blocked,"SUBJECT"):
            gate.ui(z,"square-watch",SUB,R)

    def test_collector_joins_build_job_and_artifacts_not_names(self):
        lane="small-phone";raw={n:n.encode() for n in gate.APKS}
        debug={"schema":1,"sha":SUB["merge"],"tree":SUB["tree"],"run_id":"92","attempt":"1",
               "sha256":{k:gate.hashlib.sha256(v).hexdigest() for k,v in raw.items()}}
        class API(Source):
            def get(self,path):
                if "/jobs?" in path:
                    jobs=[jobspec("规范与环境检查",["环境与仓库自检（6 个只读脚本）"]),
                          jobspec("JVM 单元测试",["执行 JVM 单元测试（含 API19 兼容性守卫）","汇总测试结果（日志 + GitHub Step Summary）"]),
                          jobspec("编译自检（Debug）",["编译 Debug 包 + UI 测试 APK","Record unsigned APK hashes and tested subject (PR only)"]),
                          jobspec("UI 冒烟（小屏手机）",["下载已构建 APK（app + androidTest）","启动 AVD 并执行 UI 冒烟"])]
                    return {"jobs":jobs,"total_count":len(jobs)}
                if "ci.yml/runs" in path:return super().get(path)
                return {"workflow_runs":[],"total_count":0}
            def artifact(self,run,name):
                if name=="Re-BiliTerminal-debug":return archive(dict(raw,**{"ci-debug-subject.json":debug}))
                if name=="unit-test-results":return archive({"test-results/testDebugUnitTest/TEST-Test.xml":xml(["A#x"])})
                if name=="ui-report-small-phone-api26-7":return archive(ui_fixture(lane))
                raise gate.Blocked("MISSING_OR_AMBIGUOUS_ARTIFACT")
        frozen={"candidate":SUB,"standard_profiles":[lane,"square-watch"],"specialized_workflows":["new.yaml"],"cache_pilot_required":True}
        with patch.object(risk.plan,"git",side_effect=lambda *args:(ROOT/args[-1].split(":")[-1]).read_bytes()), \
                patch.object(gate,"snapshot",return_value=(frozen,STAMP)):
            d=gate.audit(API([R]),8);self.assertEqual(d["final_gate"],"INCOMPLETE")
            self.assertFalse(d["merge_authorized"])
            self.assertEqual([d["evidence"][k]["status"] for k in
                 ("debug-build","jvm","small-phone","square-watch","new.yaml","cache-pilot","android-lint-api")],
                 ["APK_HASH_RECEIPT_MATCH_ONLY","JVM_RECEIPTS_ONLY","METHOD_RECEIPTS_VERIFIED_ONLY","MISSING_OR_AMBIGUOUS_JOB",
                  "NOT_RUN","MISSING_OR_AMBIGUOUS_JOB","NOT_ATTESTED"])
            self.assertEqual(d["evidence"]["jvm"]["data"]["coverage"],"PARTIAL_NO_EXPECTED_METHOD_MANIFEST_OR_BUILD_LINK")
            self.assertEqual(d["evidence"]["jvm"]["data"]["observed_terminal_counts"],{"PASS":1})
            self.assertEqual(d["evidence"]["provenance-review"]["status"],"INDEPENDENT_TRANSITIVE_REVIEW_REQUIRED")
            debug["tree"]=SUB["base"]
            with self.assertRaisesRegex(gate.Blocked,"BUILD_SUBJECT_MISMATCH"):gate.audit(API([R]),8)

    def test_legacy_wrong_pair_and_missing_terminal(self):
        subject={"repo":gate.REPO,"base":SUB["base"],"head":SUB["head"],"merge":SUB["merge"],"tree":SUB["tree"],
                 "run":"92","pr":8,"attempt":"1","apks":{"app-debug.apk":"a"*64,"app-debug-androidTest.apk":"b"*64}}
        pair=type("Pair",(),{"source_id":"555","archive_sha256":"c"*64})()
        hand={k:v for k,v in subject.items() if k!="attempt"}
        hand.update(artifact_id="555",artifact_digest="c"*64,artifact_name="legacy-resources-pair-1",
                    producer_attempt="1",device_attempt="1",subject_sha256=gate.hashlib.sha256(gate.legacy.canonical_subject(subject)).hexdigest())
        for cases,why in [({"subject.json":dict(subject,tree="f"*40)},"DIFFERENT_PAIR"),
                          ({"subject.json":subject,"handoff.json":dict(hand,artifact_id="554")},"DIFFERENT_HANDOFF"),
                          ({"subject.json":subject,"handoff.json":hand},"MISSING_OR_AMBIGUOUS_MEMBER")]:
            with archive(cases) as z,self.assertRaisesRegex(gate.Blocked,why):gate.legacy_lane(z,"19",subject,pair)

    def test_legacy_subset_matches_literal_calls_without_visual_claim(self):
        self.assertEqual(set(gate.legacy_inventory()),set(gate.LEGACY_TERMINALS))
        script=(ROOT/"scripts/legacy-resources/device.sh").read_text()
        new=set(gate.legacy_inventory(script+"\nrun_suite additional-suite 100\n"))
        self.assertEqual(new-set(gate.LEGACY_TERMINALS),{("additional-suite","100")})

    def test_cli_never_authorizes_even_after_positive_sample_or_changed_base(self):
        out=StringIO();frozen={"candidate":SUB}
        with patch.object(gate,"snapshot",side_effect=[(frozen,STAMP),({"candidate":dict(SUB,tree="f"*40)},STAMP)]),\
                patch.object(gate,"observed",return_value=(92,{"jvm":{"status":"JVM_RECEIPTS_ONLY"}})),\
                patch.object(sys,"argv",["candidate_audit.py","--pr","8"]),patch("sys.stdout",out):
            self.assertEqual(gate.main(),2)
            self.assertEqual(json.loads(out.getvalue()),{"final_gate":"BLOCKED","reason":"SUBJECT_MOVED_DURING_AUDIT","merge_authorized":False})
        with patch.object(gate,"snapshot",return_value=(frozen,STAMP)),patch.object(gate,"observed",return_value=(92,{})):
            self.assertEqual(gate.audit(None,8)["final_gate"],"INCOMPLETE")


if __name__=="__main__":
    unittest.main()
