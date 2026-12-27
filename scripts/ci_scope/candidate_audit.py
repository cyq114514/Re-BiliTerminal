"""Read-only operator audit against the exact PR merge checkout. Never a merge gate."""
import argparse
from collections import Counter
from datetime import datetime
import hashlib
import io
import json
from pathlib import Path
import re
import resource
import subprocess
import sys
from tempfile import TemporaryDirectory
from types import SimpleNamespace
from zipfile import BadZipFile, ZipFile

import risk
ROOT = Path(__file__).resolve().parents[2]
sys.path[:0] = [str(ROOT/"scripts"), str(ROOT/"scripts/ui/contracts"),
                str(ROOT/"scripts/legacy-resources"), str(ROOT/"scripts/ui")]
from junit_evidence import read_reports, check_contract
import standard
import cache_pilot
import evidence as legacy

REPO = "cyq114514/Re-BiliTerminal"
UI = {"round-watch":("圆屏手表","30"), "square-watch":("方屏手表","30"),
      "small-phone":("小屏手机","26"), "standard-phone":("标准手机","29")}
APKS = ("debug/app-debug.apk", "androidTest/debug/app-debug-androidTest.apk")
MAX = 96 * 1024 * 1024


class Blocked(ValueError):
    pass


def need(ok, reason):
    if not ok:
        raise Blocked(reason)


def unique(items):
    obj = dict(items)
    need(len(items) == len(obj), "DUPLICATE_JSON_FIELD")
    return obj


def data(raw):
    return json.loads(raw, object_pairs_hook=unique)


class Github:
    """Use authenticated read-only API endpoints, not arbitrary evidence paths."""
    def raw(self, path, limit, jq=None):
        with TemporaryDirectory() as d:
            with open(Path(d)/"out","w+b") as output:
                cmd = ["gh","api","--hostname","github.com","repos/"+REPO+"/"+path]
                if jq:
                    cmd += ["--jq",jq]
                proc = subprocess.run(cmd, stdout=output, stderr=subprocess.DEVNULL, timeout=90,
                                      preexec_fn=lambda: resource.setrlimit(resource.RLIMIT_FSIZE,(limit+1,limit+1)))
                need(proc.returncode == 0 and 0 < output.tell() <= limit, "API_READ_UNVERIFIED")
                output.seek(0)
                return output.read()

    def get(self, path):
        return data(self.raw(path, 5<<20, "map({event, created_at})" if "/timeline?" in path else None))

    def artifact(self, run, name):
        arts = self.get(f"actions/runs/{run['id']}/artifacts?per_page=100")
        need(arts["total_count"] == len(arts["artifacts"]), "TRUNCATED_ARTIFACT_LIST")
        found = [a for a in arts["artifacts"] if a["name"] == name]
        need(len(found)==1, "MISSING_OR_AMBIGUOUS_ARTIFACT")
        a, = found
        need(type(a["id"]) is int and a["id"] > 0 and a["expired"] is False
             and type(a["size_in_bytes"]) is int and 0 < a["size_in_bytes"] <= MAX, "EXPIRED_OR_OVERSIZED_ARTIFACT")
        raw = self.raw(f"actions/artifacts/{a['id']}/zip",MAX)
        need(len(raw)==a["size_in_bytes"], "ARTIFACT_LENGTH_MISMATCH")
        digest = hashlib.sha256(raw).hexdigest()
        if a.get("digest"):
            need(a["digest"]=="sha256:"+digest, "ARTIFACT_DIGEST_MISMATCH")
        archive = ZipFile(io.BytesIO(raw))
        archive.source_id = str(a["id"])
        archive.archive_sha256 = digest
        return archive


def member(z,name,max_size):
    members = [m for m in z.infolist() if m.filename == name]
    need(len(members)==1 and 0 < members[0].file_size <= max_size,"MISSING_OR_AMBIGUOUS_MEMBER")
    return z.read(members[0])


def instant(s):
    return datetime.strptime(s,"%Y-%m-%dT%H:%M:%SZ")


def snapshot(gh,number):
    pr = gh.get(f"pulls/{number}")
    need(pr["number"]==number and pr["state"]=="open" and pr["draft"] is False
         and pr["base"]["ref"]=="main" and pr["base"]["repo"]["full_name"]==REPO, "STALE_OR_DRAFT")
    main = gh.get("git/ref/heads/main")["object"]["sha"]
    need(pr["base"]["sha"]==main,"STALE_MAIN")
    event={"number":number,"action":"synchronize","repository":{"full_name":REPO},"pull_request":pr}
    frozen=risk.from_event(event,pr["merge_commit_sha"],REPO)
    cutoff, strict = pr["created_at"], False
    for page in range(1,11):
        items=gh.get(f"issues/{number}/timeline?per_page=100&page={page}")
        need(isinstance(items,list),"TIMELINE_UNVERIFIABLE")
        for e in items:
            if e.get("event") in {"convert_to_draft","ready_for_review","reopened","head_ref_force_pushed"}:
                if instant(e["created_at"]) >= instant(cutoff):
                    cutoff, strict=e["created_at"],True
        if len(items)<100:
            break
    else:
        raise Blocked("TRUNCATED_TIMELINE")
    return frozen,(cutoff,strict)


def latest(gh,filename,subject,cutoff):
    need(re.fullmatch(r"[A-Za-z0-9_-]+\.ya?ml",filename),"UNKNOWN_WORKFLOW_FILENAME")
    page=gh.get(f"actions/workflows/{filename}/runs?event=pull_request&head_sha={subject['head']}&per_page=100")
    rows=page["workflow_runs"]
    need(page["total_count"]==len(rows),"TRUNCATED_RUN_LIST")
    selected=[]
    for r in rows:
        need(r.get("path")==f".github/workflows/{filename}" and r["event"]=="pull_request"
             and r["head_sha"]==subject["head"] and r["repository"]["full_name"]==REPO,"MISBOUND_RUN_RECORD")
        prs=r.get("pull_requests") or []
        need(prs,"UNBOUND_PR_RUN")
        if any(p["number"]==subject["pr"] for p in prs):
            selected.append(r)
    if not selected:
        return None
    r=max(selected,key=lambda x:(instant(x["created_at"]),x["id"]))
    need(type(r["id"]) is int and r["id"]>0 and type(r["run_attempt"]) is int and r["run_attempt"]>0,"INVALID_RUN_IDENTITY")
    need(instant(r["created_at"])>instant(cutoff[0]) or not cutoff[1] and
         instant(r["created_at"])==instant(cutoff[0]),"RUN_PREDATES_FREEZE_OR_TIMESTAMP_AMBIGUOUS")
    return r


def steps(jobs,name,required):
    entries=[j for j in jobs if j["name"]==name]
    need(len(entries)==1,"MISSING_OR_AMBIGUOUS_JOB")
    j,=entries
    need(j["status"]=="completed","JOB_INCOMPLETE")
    if j["conclusion"]!="success":
        raise Blocked({"skipped":"JOB_SKIPPED","cancelled":"JOB_CANCELLED","failure":"JOB_FAILED"}
                      .get(j["conclusion"],"JOB_NOT_SUCCESSFUL"))
    for step in required:
        matching=[s for s in j["steps"] if s["name"]==step]
        need(len(matching)==1 and matching[0]["status"]=="completed" and
             matching[0]["conclusion"]=="success","REQUIRED_STEP_NOT_EXECUTED")


def build(z,sub,run):
    d=data(member(z,"ci-debug-subject.json",8192))
    expected={"schema":1,"sha":sub["merge"],"tree":sub["tree"],
              "attempt":str(run["run_attempt"]),"run_id":str(run["id"]),
              "sha256":{n:hashlib.sha256(member(z,n,64<<20)).hexdigest() for n in APKS}}
    need(json.dumps(d,sort_keys=True)==json.dumps(expected,sort_keys=True),"BUILD_SUBJECT_MISMATCH")
    return expected


def junit(xmls,contract=None):
    need(0<len(xmls)<=3000 and sum(map(len,xmls))<=32<<20,"JUNIT_LIMIT")
    with TemporaryDirectory() as d:
        files=[]
        for i,raw in enumerate(xmls):
            need(b"<!DOCTYPE" not in raw.upper() and b"<!ENTITY" not in raw.upper() and b"\x00" not in raw,"UNSUPPORTED_XML")
            f=Path(d)/f"{i}.xml";f.write_bytes(raw);files.append(f)
        cases,_=read_reports(files)
        check_contract(cases,SimpleNamespace(expect_method=[],contract=contract,required=True))
    counts=Counter(row.status for row in cases.values())
    need(counts["PASS"]>0 and not(counts["FAIL"] or counts["ERROR"]),"NO_PASSING_TERMINAL")
    return counts


def ui(z,lane,sub,run):
    status=data(member(z,"status.json",1<<20))
    expected={"device_id":lane,"api":UI[lane][1],"commit":sub["merge"],
              "run_url":f"https://github.com/{REPO}/actions/runs/{run['id']}","result":"PASS",
              "counts_known":True,"evidence_valid":True,"strict_skip_contract":True,
              "instrumentation_exit":0,"failures":0,"errors":0}
    need(all(json.dumps(status.get(k))==json.dumps(v) for k,v in expected.items()),"UI_SUBJECT_OR_OUTCOME")
    device=status["device"]
    need(device["device_id"]==lane and device["sdk"]==expected["api"],"WRONG_DEVICE")
    env={"GITHUB_ACTIONS":"true","GITHUB_REPOSITORY":REPO,
         "GITHUB_WORKFLOW_REF":REPO+"/.github/workflows/ci.yml@refs/pull/"+str(sub["pr"])+"/merge"}
    # Exactly the verified PR head, never the merge message or receipt's own flag.
    opt_in=lane in ("round-watch","square-watch") and b"[watch-regression]" in risk.plan.git(
        "show","-s","--format=%B",sub["head"]).split()
    with TemporaryDirectory() as d:
        contract=standard.materialize(device,env,opt_in,Path(d)/"method-contract.json")
        actual=data(member(z,"method-contract.json",256<<10))
        need(json.dumps(actual,sort_keys=True)==json.dumps(data(contract.read_bytes()),sort_keys=True),
             "WRONG_OR_MISSING_METHOD_CONTRACT")
        counts=junit([member(z,"TEST-ui-smoke.xml",4<<20)],contract)
    need(all(type(status.get(k)) is int and status[k]==v for k,v in {
        "executed":counts["PASS"],"skipped":counts["SKIP"],"tests":sum(counts.values())}.items()),"COUNT_MISMATCH")
    return dict(counts)


LEGACY_TERMINALS=(("legacy-resources","100"),("hiwear-manual","100"),("hiwear-manual","180"),
                  ("codename","100"),("codename","180"),("rotary-sensitivity","180"),("menu-glyphs","180"),
                  ("player-more-sort","100"),("player-more-sort","180"),("notifications","100"),("comment-paging","100"))


def legacy_inventory(subject=None):
    """Only count literal dispatcher calls; never execute shell from a PR."""
    if subject is None:
        subject=(ROOT/"scripts/legacy-resources/device.sh").read_text(encoding="utf-8")
    need(len(subject)<=512<<10,"LEGACY_DISPATCHER_TOO_LARGE")
    calls=[]
    for line in subject.splitlines():
        match=re.match(r'^\s*run_suite\s+([A-Za-z][A-Za-z0-9-]*)\s+([0-9]+|"\$scale")\s*$',line)
        if match:
            suite,scale=match.groups()
            calls.extend((suite,n) for n in (("100","180") if scale=='"$scale"' else (scale,)))
    if 'evidence.py result "$out" "$API" notifications 100' in subject:
        calls.append(("notifications","100"))
    return sorted(set(calls))


def legacy_lane(z,api,subject,pair):
    need(data(member(z,"subject.json",8192))==subject,"LEGACY_DIFFERENT_PAIR")
    expected={k:v for k,v in subject.items() if k!="attempt"}
    expected.update(artifact_id=pair.source_id,artifact_digest=pair.archive_sha256,
                    artifact_name="legacy-resources-pair-1",producer_attempt="1",device_attempt="1",
                    subject_sha256=hashlib.sha256(legacy.canonical_subject(subject)).hexdigest())
    need(data(member(z,"handoff.json",8192))==expected,"LEGACY_DIFFERENT_HANDOFF")
    for suite,scale in LEGACY_TERMINALS:
        legacy.verify_result(member(z,f"{suite}-{scale}.txt",2<<20).decode("utf-8"),api,suite,scale)
    return len(LEGACY_TERMINALS)


def run_jobs(gh,run,attempt):
    j=gh.get(f"actions/runs/{run['id']}/attempts/{attempt}/jobs?per_page=100")
    need(j["total_count"]==len(j["jobs"]) and all(e["run_id"]==run["id"] for e in j["jobs"]),"MISBOUND_JOB_LIST")
    return j["jobs"]


def legacy_runs(gh,r,sub):
    need(r["status"]=="completed" and r["conclusion"]=="success","LEGACY_NOT_GREEN")
    need(r["run_attempt"]==1,"RETRY_REQUIRES_ORIGINAL_ATTEMPT_REVIEW")
    jobs=run_jobs(gh,r,1)
    steps(jobs,"pair",["Build once with the Dalvik-compatible instrumentation runner"])
    with gh.artifact(r,"legacy-resources-pair-1") as pair:
        subject={"base":sub["base"],"head":sub["head"],"merge":sub["merge"],"tree":sub["tree"],
                 "repo":REPO,"pr":sub["pr"],"run":str(r["id"]),"attempt":"1",
                 "apks":{n:hashlib.sha256(member(pair,n,64<<20)).hexdigest()
                         for n in ("app-debug.apk","app-debug-androidTest.apk")}}
        need(data(member(pair,"subject.json",8192))==subject,"LEGACY_PAIR_SUBJECT_MISMATCH")
        count={}
        for api in ("19","21","28"):
            steps(jobs,f"device ({api})",["Validate successful pair producer outputs before download",
                  "Check pair, start fresh isolated AVD, exercise actual screens"])
            with gh.artifact(r,f"legacy-resources-api{api}-1") as z:
                count[api]=legacy_lane(z,api,subject,pair)
    known=set(LEGACY_TERMINALS)
    reviewed=set(legacy_inventory())
    selected=set(legacy_inventory(risk.plan.git("show",sub["merge"]+":scripts/legacy-resources/device.sh").decode("utf-8")))
    return {"run":r["id"],"attempt":1,"verified_terminal_reports_per_api":count,
            "literal_selection_comparison":{"known_terminal_count":len(known),
                 "literal_candidates_in_reviewed_script":len(reviewed),"literal_candidates_in_merge_script":len(selected),
                 "unparsed_literal_terminal_count":len(selected-known),"expected_literal_missing_count":len(known-selected),
                 "reviewed_and_candidate_literal_sets_match":reviewed==selected},
            "coverage":"PARTIAL_DYNAMIC_SELECTION_NOT_VERIFIED","visual_review":"SEPARATE_REVIEW_REQUIRED"}


def run_history(gh,run):
    attempts=[]
    for i in range(1,min(run["run_attempt"],10)+1):
        counts=Counter()
        for j in run_jobs(gh,run,i):
            key=j["conclusion"] if j["status"]=="completed" else "in_progress_or_queued"
            counts[key if key in ("success","failure","skipped","cancelled","timed_out","in_progress_or_queued") else "other"]+=1
        attempts.append({"attempt":i,"unattested_job_states":dict(counts)})
    return {"status":"RETRY_REQUIRES_ORIGINAL_ATTEMPT_REVIEW" if run["run_attempt"]>1 else "STANDARD_NOT_SUCCESSFUL",
            "run":run["id"],"latest_conclusion":run["conclusion"],"attempts":attempts,"history_truncated":run["run_attempt"]>10}


def observed(gh,frozen,cutoff):
    sub,out=frozen["candidate"],{}
    def record(key,fn,result_status):
        try:
            out[key]={"status":result_status,"data":fn()}
        except Blocked as exc:
            out[key]={"status":str(exc)}
        except (ValueError,OSError,KeyError,TypeError,BadZipFile,RuntimeError,RecursionError):
            out[key]={"status":"INVALID_OR_UNREADABLE_EVIDENCE"}
    # Trusted reviewer checkout, but workflow equality alone does not attest its
    # transitive scripts, Gradle execution, dynamic test sources or inputs.
    for wf in ("ci.yml","legacy-resource-compat.yml"):
        path=".github/workflows/"+wf
        need(risk.plan.git("show",sub["merge"]+":"+path)==(ROOT/path).read_bytes(),"REVIEW_WORKFLOW_BINDING_FIRST")
    out["provenance-review"]={"status":"INDEPENDENT_TRANSITIVE_REVIEW_REQUIRED",
                              "note":"No source digest manifest covering all workflow call chains was verified"}
    r=latest(gh,"ci.yml",sub,cutoff)
    need(r is not None,"STANDARD_NOT_RUN")
    if r["status"]!="completed" or r["conclusion"]!="success" or r["run_attempt"]!=1:
        return r["id"],{"standard":run_history(gh,r)}
    jobs=run_jobs(gh,r,1)
    steps(jobs,"编译自检（Debug）",["编译 Debug 包 + UI 测试 APK","Record unsigned APK hashes and tested subject (PR only)"])
    with gh.artifact(r,"Re-BiliTerminal-debug") as z:
        pair_subject=build(z,sub,r)
    out["debug-build"]={"status":"APK_HASH_RECEIPT_MATCH_ONLY",
                        "note":"Not attestation of installation or independently reviewed build steps"}
    record("repo-config-security",lambda:steps(jobs,"规范与环境检查",["环境与仓库自检（6 个只读脚本）"]),
           "REQUIRED_STEPS_EXECUTED")
    def unit():
        steps(jobs,"JVM 单元测试",["执行 JVM 单元测试（含 API19 兼容性守卫）","汇总测试结果（日志 + GitHub Step Summary）"])
        with gh.artifact(r,"unit-test-results") as z:
            names=[m.filename for m in z.infolist() if re.fullmatch(r"(?:[\w.-]+/)*TEST-[\w.$-]+\.xml",m.filename)]
            allowed=set(names)
            need(0<len(names)<=3000 and sum(m.file_size for m in z.infolist() if m.filename in allowed)<=32<<20,"JUNIT_LIMIT")
            return {"observed_terminal_counts":dict(junit([member(z,n,4<<20) for n in names])),
                    "coverage":"PARTIAL_NO_EXPECTED_METHOD_MANIFEST_OR_BUILD_LINK"}
    record("jvm",unit,"JVM_RECEIPTS_ONLY")
    out["android-lint-api"]={"status":"NOT_ATTESTED","note":"JVM API guards do not prove lintDebug executed"}
    if frozen["cache_pilot_required"]:
        def cache():
            steps(jobs,"Cache pilot (API26, unsigned, offline)",["Verify reused APK hashes and build subject",
                  "Run candidate cache acceptance on one clean API26 x86 AVD","Record measured evidence (no raw logs or media)"])
            with gh.artifact(r,f"cache-pilot-api26-{r['id']}-1") as z:
                v=data(member(z,"evidence.json",32768))
            need(v["status"]=="PASS" and v["subject"]=={"BASE_SHA":sub["base"],"HEAD_SHA":sub["head"],
                 "GITHUB_SHA":sub["merge"],"GITHUB_RUN_ID":str(r["id"]),"GITHUB_RUN_ATTEMPT":"1"}
                 and v["verified_build"]==pair_subject and v["executed_methods"]==[cache_pilot.METHOD],"CACHE_SUBJECT_OR_TERMINAL")
            cache_pilot.verified({"sdk":v["measured_sdk"],"suite":"candidate","executed_methods":1,
                                  "scenarios":v["scenarios"],"verified_normal_resume":v["verified_normal_resume"]})
            return {"methods":1,"270MiB":"PREFIX_ONLY"}
        record("cache-pilot",cache,"CACHE_RECEIPT_MATCH_ONLY")
    for lane in frozen["standard_profiles"]:
        def run_ui():
            steps(jobs,"UI 冒烟（"+UI[lane][0]+"）",["下载已构建 APK（app + androidTest）","启动 AVD 并执行 UI 冒烟"])
            with gh.artifact(r,f"ui-report-{lane}-api{UI[lane][1]}-{r['run_number']}") as z:
                return {"observed_terminal_counts":ui(z,lane,sub,r),
                        "coverage":"PARTIAL_NO_INSTALLED_APK_DIGEST_OR_DYNAMIC_CASE_INVENTORY"}
        record(lane,run_ui,"METHOD_RECEIPTS_VERIFIED_ONLY")
    for w in frozen["specialized_workflows"]:
        def specialist():
            run=latest(gh,w,sub,cutoff)
            if w=="legacy-resource-compat.yml" and run:
                receipts=legacy_runs(gh,run,sub)
                need(latest(gh,w,sub,cutoff)==run,"RUN_MOVED_DURING_AUDIT")
                return receipts
            return {"state":"NOT_RUN"} if run is None else {"run":run["id"],"attempt":run["run_attempt"],
                    "state":run["status"],"conclusion":run["conclusion"],"device_evidence":"NOT_ATTESTED"}
        record(w,specialist,"RUN_METADATA_ONLY")
        if out[w]["status"]=="RUN_METADATA_ONLY":
            if "verified_terminal_reports_per_api" in out[w]["data"]:
                out[w]["status"]="TERMINALS_VERIFIED_ONLY"
            elif out[w]["data"]["state"]=="NOT_RUN":
                out[w]["status"]="NOT_RUN"
    need(latest(gh,"ci.yml",sub,cutoff)==r,"RUN_MOVED_DURING_AUDIT")
    return r["id"],out


def audit(gh,number):
    frozen,cutoff=snapshot(gh,number)
    rid,out=observed(gh,frozen,cutoff)
    need(snapshot(gh,number)==(frozen,cutoff),"SUBJECT_MOVED_DURING_AUDIT")
    return {"candidate":frozen["candidate"],"standard_run":rid,"freeze_boundary":cutoff,
            "evidence":out,"merge_authorized":False,"final_gate":"INCOMPLETE","production_jobs_suppressed":False}


def main():
    p=argparse.ArgumentParser(description=__doc__)
    p.add_argument("--pr",type=int,required=True)
    n=p.parse_args().pr
    if n<1:
        p.error("expected a positive PR number")
    try:
        report=audit(Github(),n)
    except (Blocked,OSError,KeyError,ValueError,TypeError,AttributeError,subprocess.SubprocessError,
            BadZipFile,risk.yaml.YAMLError,RecursionError) as e:
        report={"final_gate":"BLOCKED","reason":str(e) if isinstance(e,Blocked) else "UNVERIFIABLE","merge_authorized":False}
    print(json.dumps(report,ensure_ascii=False,indent=2))
    return 2


if __name__=="__main__":
    sys.exit(main())
