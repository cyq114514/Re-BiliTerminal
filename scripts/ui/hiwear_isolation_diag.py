#!/usr/bin/env python3
"""One created-push, main-pinned HiWear isolation observation. Never merge evidence."""
import hashlib
import importlib.util
import math
from collections import Counter
from types import SimpleNamespace
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import sys

REPO = "cyq114514/Re-BiliTerminal"
REPO_ID = 1367321164
BRANCH = "diag/hiwear-isolation-main-488902a2"
REF = "refs/heads/" + BRANCH
WORKFLOW = ".github/workflows/diag-hiwear-isolation-main.yml"
WORKFLOW_REF = REPO + "/" + WORKFLOW + "@" + REF
PARENT = "488902a275db121a003b234205ff419ec3b3746a"
PARENT_TREE = "aad127bc5b0f031bf1148b239841f79fda397f7c"
REVIEWED_TIP = "d88b9580d81c3ad6a004e201ccc298ce51820dc9"
REVIEWED_TREE = "7a1ee458e1aede4e65e3bb7f08086c1529397c1d"
REVIEWED_DIFF_SHA256 = "f3a8154dfe2f5da04f5b3e30381caaa1f9146c006a1d6cc11e34b736e8f8a752"
REVIEWED = {
    "app/src/androidTest/java/com/RobinNotBad/BiliClient/hiwear/HiwearAccountUiContract.java":
        "cd4408dd32a763a9fad79397c1430ae12eca6b32",
    "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/UiReportListener.java":
        "e862c85449346e23e2ea2b6c06546a278ef569b4",
    "scripts/legacy-resources/hiwear_boundary.py": "7ac39d747652eb3d99537bb35d69b1820aaa1156",
    "scripts/ui/run-hiwear-account-group.py": "0544a5e0365551293dd897bfeff6f9b193425fb6",
    "scripts/ui/run-on-device.sh": "6dae332676ca78d194cb6450affe0cd22c236e36",
    "scripts/ui/test_hiwear_account_group.py": "bc311522a1e9160396c2b7150a75e88d65f3be10",
}
ALLOWED = set(REVIEWED) | {WORKFLOW, "scripts/ui/hiwear_isolation_diag.py",
                           "scripts/ui/contracts/standard.py", "scripts/ui/hiwear_fixture_ime_host.py",
                           "scripts/ui/test_hiwear_isolation_diag.py"}
APK_NAMES = ("app-debug.apk", "app-debug-androidTest.apk")
ROUND_ENV = {"UI_DEVICE_ID": "round-watch", "UI_API": "30", "CI_EXPECTED_API": "30",
             "CI_EXPECTED_ABI": "x86", "CI_EXPECTED_SERIAL": "emulator-5554",
             "UI_TARGET": "android-wear", "UI_ARCH": "x86", "UI_PROFILE": "wearos_small_round",
             "UI_AVD": "round-watch", "UI_ROUND": "1", "UI_SHAPE": "round",
             "UI_APK_DIR": "ui-apk", "UI_REPORT_DIR": "ui-report"}
# Static exact ordinary hosted API30 round class selection in frozen run-on-device.sh.
# Do not select a method subset, opt in WatchVisualAudit, or enable PR-only jobs.
UI = "com.RobinNotBad.BiliClient.ui."
EXPECTED_CLASSES = tuple(UI + name for name in (
    "UiSmokeTest", "RoundLayoutDeviceTest", "DanmakuRetirementDeviceTest",
    "P2LifecycleDeviceTest", "RotarySensitivityDeviceTest", "VersionCodenameDeviceTest",
    "HiwearAnnouncementDeviceTest", "HiwearAccountDeviceTest", "HiwearProfileLoginDeviceTest",
    "BuiltinImagePickerDeviceTest", "PlayerResumeDeviceTest", "PlayerBatteryAudioDeviceTest",
    "PlayerResourceGrowthDeviceTest", "ShortVideoLoadDeviceTest", "OfflineFeedPlaybackDeviceTest",
    "WearEdgeMotionDeviceTest", "UserInfoRotaryDeviceTest", "RoundInsetLayoutLoopDeviceTest",
    "PrivateNicknameDeviceTest")) + (
        "com.RobinNotBad.BiliClient.service.DownloadDashMergeDeviceTest",
        "com.RobinNotBad.BiliClient.activity.message.PrivateMsgHistoryGestureDeviceTest")
PROFILE_METHODS = {
    "square-100": UI+"HiwearAccountDeviceTest#explicitAccountAttachmentSquareNormal",
    "round-180": UI+"HiwearAccountDeviceTest#explicitAccountAttachmentRoundHigh",
}
CONTRACT = Path(__file__).resolve().parent/"contracts/round-watch-api30.json"


def require(ok):
    if not ok:
        raise ValueError("unverified diagnostic identity or evidence")


def unique(pairs):
    out = {}
    for key, value in pairs:
        require(key not in out)
        out[key] = value
    return out


def read(path, limit):
    fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK | os.O_CLOEXEC)
    with os.fdopen(fd, "rb") as f:
        info = os.fstat(f.fileno())
        require(stat.S_ISREG(info.st_mode) and 0 < info.st_size <= limit)
        data = f.read(limit + 1)
        require(len(data) == info.st_size)
        return data


def read_json(path, limit=256*1024):
    return json.loads(read(path, limit), object_pairs_hook=unique,
                      parse_constant=lambda _: require(False))


def context(env, payload=None):
    sha = env.get("GITHUB_SHA", "")
    run = env.get("GITHUB_RUN_ID", "")
    require(env.get("GITHUB_ACTIONS") == "true" and env.get("RUNNER_ENVIRONMENT") == "github-hosted"
            and env.get("GITHUB_REPOSITORY") == REPO and env.get("GITHUB_REPOSITORY_ID")==str(REPO_ID)
            and env.get("GITHUB_EVENT_NAME") == "push" and env.get("GITHUB_JOB") in {"build","round"}
            and env.get("GITHUB_REF") == REF and env.get("GITHUB_WORKFLOW_REF") == WORKFLOW_REF
            and env.get("GITHUB_RUN_ATTEMPT") == "1"
            and env.get("GITHUB_WORKFLOW_SHA") == sha
            and re.fullmatch("[a-f0-9]{40}", sha) and sha != "0"*40
            and re.fullmatch("[1-9][0-9]{0,19}", run))
    p = read_json(env["GITHUB_EVENT_PATH"], 2*1024*1024) if payload is None else payload
    require(isinstance(p, dict) and p.get("ref") == REF and p.get("before") == "0"*40
            and p.get("after") == sha and p.get("created") is True and p.get("deleted") is False
            and p.get("forced") is False and "head_commit" in p
            # GitHub's push schema allows null here. The actual after SHA,
            # exact checkout/tree/parent and created-ref checks still bind
            # the source; any non-null head metadata must agree too.
            and (p["head_commit"] is None or isinstance(p["head_commit"], dict)
                 and p["head_commit"].get("id") == sha)
            and isinstance(p.get("repository"), dict)
            and p["repository"].get("full_name") == REPO
            and type(p["repository"].get("id")) is int and p["repository"]["id"] == REPO_ID)
    return {"repo": REPO, "run": run, "attempt": "1", "commit": sha, "parent": PARENT,
            "reviewed_tip":REVIEWED_TIP,"reviewed_tree":REVIEWED_TREE,"reviewed_diff_sha256":REVIEWED_DIFF_SHA256,
            "diagnostic_only": True, "merge_authorized": False}


def round_context(env, payload=None):
    subject = context(env, payload)
    require(env.get("GITHUB_JOB") == "round" and all(env.get(k) == v for k, v in ROUND_ENV.items())
            and env.get("UI_ACCEPTANCE_RUN", "false") == "false"
            and env.get("UI_PKG", "com.RobinNotBad.BiliClient.re.test") == "com.RobinNotBad.BiliClient.re.test")
    return subject


def git(*args):
    return subprocess.run(["git", *args], check=True, capture_output=True, text=True, timeout=10).stdout.strip()


def source(env):
    subject = context(env)
    require(git("show", "-s", "--format=%H %P", "HEAD").split() == [subject["commit"], PARENT]
            and git("show", "-s", "--format=%T", PARENT) == PARENT_TREE
            and set(git("diff-tree", "--no-commit-id", "--name-only", "-r", PARENT, "HEAD").splitlines()) == ALLOWED
            and not git("status", "--porcelain", "--untracked-files=no"))
    for path, blob in REVIEWED.items():
        require(git("ls-tree", "HEAD", "--", path) == f"100644 blob {blob}\t{path}")
    reviewed_diff=subprocess.run(["git","diff","--binary","--full-index",PARENT,"HEAD","--",*sorted(REVIEWED)],
                                 check=True,capture_output=True,timeout=10).stdout
    require(hashlib.sha256(reviewed_diff).hexdigest()==REVIEWED_DIFF_SHA256)
    subject["tree"] = git("show", "-s", "--format=%T", "HEAD")
    require(re.fullmatch("[a-f0-9]{40}", subject["tree"]))
    return subject


def file_hash(path):
    fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK | os.O_CLOEXEC)
    with os.fdopen(fd, "rb") as f:
        info = os.fstat(f.fileno())
        require(stat.S_ISREG(info.st_mode) and 0 < info.st_size <= 64*1024*1024)
        h = hashlib.sha256()
        count = 0
        for block in iter(lambda: f.read(128*1024), b""):
            count += len(block)
            require(count <= info.st_size)
            h.update(block)
        require(count == info.st_size)
        return h.hexdigest()


def pair_subject(folder, env):
    subject = source(env)
    subject["apks"] = {name: file_hash(folder/name) for name in APK_NAMES}
    return subject


def write_pair(folder, env):
    require(env.get("GITHUB_JOB") == "build" and folder.is_dir() and not folder.is_symlink()
            and {p.name for p in folder.iterdir()} == set(APK_NAMES))
    (folder/"subject.json").write_text(json.dumps(pair_subject(folder, env), sort_keys=True))


def verify_pair(folder, env):
    round_context(env)
    require(folder.is_dir() and not folder.is_symlink() and
            {p.name for p in folder.iterdir()} == set(APK_NAMES) | {"subject.json"})
    subject = pair_subject(folder, env)
    require(read_json(folder/"subject.json", 4096) == subject)
    return subject


def write_exit(path,fence,runner):
    temp=path.with_name(path.name+".tmp")
    with temp.open("x") as f:
        json.dump({"fence_exit":fence,"runner_exit":runner},f,sort_keys=True)
    os.replace(temp,path)


def exercise(env):
    round_context(env)
    require(env.get("ANDROID_SERIAL")=="emulator-5554")
    verify_pair(Path("ui-apk"),env)
    # The original fence and ordinary round runner are unchanged reviewed blobs.
    # Keep their potentially verbose logs local to this disposable diagnostic.
    exit_path=Path("diag-isolation-exit.json")
    require(not exit_path.exists())
    with Path("diag-isolation-command.log").open("xb") as log:
        fence=subprocess.run(["bash","scripts/ci-isolate-emulator.sh"],
                             stdout=log,stderr=subprocess.STDOUT).returncode
        write_exit(exit_path,fence,None)
        if fence:
            return 128-fence if fence<0 else fence
        rc=subprocess.run(["bash","scripts/ui/run-on-device.sh"],
                          stdout=log,stderr=subprocess.STDOUT).returncode
        write_exit(exit_path,fence,rc)
        print("Diagnostic ordinary runner finished; exit="+str(rc))
        return 128-rc if rc<0 else rc


def preflight(report, subject):
    data=read_json(report/"emulator-preflight-emulator-5554-attempt1.json",8192)
    expected={"schema":1,"preflight_only":True,"device_checks":"NOT_RUN",
              "merge_authorized":False,"retries":[],"serial":"emulator-5554",
              "expected_api":"30","observed_api":"30","expected_abi":"x86","observed_abi":"x86",
              "preflight_attempt":"1","preflight":"READY_FOR_FENCE","category":"NONE",
              "phase":"complete","rc":0,"sha":subject["commit"],"run":subject["run"],"run_attempt":"1"}
    require(all(data.get(k)==v and type(data.get(k)) is type(v) for k,v in expected.items()))


def group_module():
    spec=importlib.util.spec_from_file_location("grouped_isolation",
            Path(__file__).resolve().parent/"run-hiwear-account-group.py")
    module=importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def counts(cases):
    values=Counter(row.status for row in cases.values())
    return {"tests":len(cases),"passes":values["PASS"],"failures":values["FAIL"],
            "errors":values["ERROR"],"skipped":values["SKIP"]}


def receipt_streams(raw):
    # Caller already proved the full raw envelope structure with the frozen
    # group parser, even if its extra ownership proof was explicitly red.
    lines=[line for line in raw.splitlines() if line.strip()]
    return [line for i,line in enumerate(lines) if 0<i<len(lines)-1 and
            lines[i-1]=="INSTRUMENTATION_STATUS: stream=" and
            lines[i+1]=="INSTRUMENTATION_STATUS_CODE: 2" and
            line.startswith(("HIWEAR_GROUP_START ","HIWEAR_GROUP_OWNER "))]


def group_observation(g, report, group, classes):
    folder=report/"instrumentation-groups"/group
    rawfile=report/"instrumentation.txt" if group=="remainder" else folder/"instrumentation.txt"
    xmlfile=folder/"TEST-ui-smoke.xml"
    result={"raw_present":rawfile.is_file(),"junit_present":xmlfile.is_file(),
            "raw_junit_verified":False,"ownership_envelopes_verified":False}
    try:
        root,cases=g.bounded_cases(xmlfile)
        raw=g.bounded_regular(rawfile,g.RAW_LIMIT).decode("utf-8")
        try:
            g.parse_terminal(raw,cases,group,classes)
            ownership=True
        except g.OwnershipEvidenceError:
            ownership=False
        require(root.tag=="testsuites" and len(root)==1 and root[0].tag=="testsuite")
        seconds=float(root[0].get("time","nan"))
        require(math.isfinite(seconds) and 0<=seconds<=g.DEADLINE)
        result.update({"raw_junit_verified":True,"ownership_envelopes_verified":ownership,
                       "class_count":len(classes),"counts":counts(cases),
                       "junit_duration_ms":round(seconds*1000)})
        lines=receipt_streams(raw)
        if group=="remainder":
            matches=[re.fullmatch(r"HIWEAR_GROUP_START group=remainder firstListener=(true|false)",x)
                     for x in lines if x.startswith("HIWEAR_GROUP_START ")]
            if len(matches)==1 and matches[0]:
                result["startup"]={"first_listener":matches[0][1]=="true"}
        else:
            matches=[re.fullmatch(r"HIWEAR_GROUP_START group=hiwear-account firstListener=(true|false) "
                                  r"defaultWindowsOff=(true|false) exclusive=(true|false)",x)
                     for x in lines if x.startswith("HIWEAR_GROUP_START ")]
            if len(matches)==1 and matches[0]:
                result["startup"]={key:matches[0][i]=="true" for i,key in enumerate(
                        ("first_listener","default_windows_off","exclusive"),1)}
            result["profiles"]={}
            for profile,method in PROFILE_METHODS.items():
                base=f"HIWEAR_GROUP_OWNER {profile} "
                fields={"baseline":lines.count(base+"baseline off=true exclusive=true"),
                        "acquired":lines.count(base+"acquired owned=true exact=true"),
                        "released":lines.count(base+"released exact=true")}
                result["profiles"][profile]={"method_status":cases[method].status,
                                             "fixed_receipts":fields,
                                             "both_scopes_proved":ownership and fields=={"baseline":1,"acquired":2,"released":2}}
                if cases[method].status=="FAIL":
                    # Preserve only the original red-only classifier's exact
                    # fixed booleans, never its raw trace, activity or geometry.
                    from hiwear_failure_summary import account_summary, ACCOUNT_LIMIT
                    try:
                        trace=read(report/"hiwear-account-diagnostics"/f"hiwear-account-{profile}-diagnostics.txt",ACCOUNT_LIMIT)
                        valid,projections=account_summary(trace,profile)
                        if valid:
                            expected=(f"HiWear return probe {profile} local=true refreshed=false registryOverlap=true"
                                      " registryRemainder=false retiredLifecycle=true retiredDetached=true retiredTokenNull=true")
                            result["profiles"][profile]["old_retired_overlap_probe_observed"]=(
                                expected in projections and f"HiWear return registry {profile} account-above" in projections)
                    except (ValueError,OSError,TypeError):
                        pass
        return result,cases
    except (ValueError,OSError,KeyError,TypeError,RecursionError):
        # No output of original paths/trace/class strings or unverified proof.
        return result,None


def original_gate_receipts(report):
    """Project only exact known receipt enum/exit values; no source log contents."""
    out={}
    for name,file,key in (
        ("watch_later","watch-later-evidence.json","status"),
        ("offline_path","offline-feed-path-audit.json","result")):
        try:
            value=read_json(report/file,256*1024).get(key)
            if value in {"PASS","FAIL"}:out[name]=value
        except (ValueError,OSError,TypeError,AttributeError):
            pass
    try:
        lines=read(report/"job-summary.md",256*1024).decode("utf-8").splitlines()
        patterns={
            "watch_later_exit":r"- Watch Later original screenshot integrity: exit ([0-9]{1,3});.*",
            "offline_path_exit":r"- Offline cached feed private-path audit: exit ([0-9]{1,3});.*",
            "clannad_record_exit":r"- Clannad device screenrecord \(day/night at 1\.8x\): exit ([0-9]{1,3});.*",
            "menu_glyph_exit":r"- Isolated menu glyphs \(API 30\): exit ([0-9]{1,3});.*"}
        for key,pattern in patterns.items():
            matches=[m for row in lines if (m:=re.fullmatch(pattern,row))]
            if len(matches)==1 and int(matches[0][1])<=255:
                out[key]=int(matches[0][1])
    except (ValueError,OSError,UnicodeError):
        pass
    return out


def collect(env, report=Path("ui-report"), exit_path=Path("diag-isolation-exit.json")):
    """Only fixed observation/exit/count/receipt fields; no raw evidence archive."""
    subject=round_context(env)
    result={**subject,"original_required_checks":"UNCHANGED","pr_only_external_mp4":"NOT_RUN",
            "pr_cache_pilot":"NOT_RUN","watch_visual_opt_in":"NOT_RUN",
            "hard_budget_seconds":1650,"work_budget_seconds":1648,"termination_grace_seconds":2,
            "diagnostic_outcome":"UNVERIFIED","original_applicable_gates_all_pass":False,
            "aggregate_exact":False,"original_method_contract_verified":False,
            "both_profiles_exclusive_scopes_proved":False}
    try:
        result["subject"]=verify_pair(Path("ui-apk"),env)
        exits=read_json(exit_path,1024)
        require(set(exits)=={"fence_exit","runner_exit"} and type(exits["fence_exit"]) is int)
        fence=exits["fence_exit"]
        require(-64<=fence<=255)
        result["fence_exit"]=fence
        if fence!=0:
            require(exits["runner_exit"] is None)
            result["diagnostic_outcome"]="NOT_RUN_FENCE_UNVERIFIED"
            return result
        preflight(report,subject)
        result["original_offline_fence_verified"]=True
        rc=exits["runner_exit"]
        require(rc is None or type(rc) is int and -64<=rc<=255)
        result["ordinary_runner_exit"]=rc
        if rc is not None and rc!=0:
            result["diagnostic_outcome"]="RUNNER_NONZERO_UNVERIFIED"
        g=group_module()
        plan=g.plan(",".join(EXPECTED_CLASSES))
        require(g.bounded_regular(report/"instrumentation-groups"/"plan.json",g.PLAN_LIMIT)==g.canonical_json(plan))
        result["original_class_partition_verified"]=True
        result["groups"]={}
        all_cases={}
        all_groups=True
        for group in g.GROUPS:
            observation,cases=group_observation(g,report,group,plan[group])
            result["groups"][group]=observation
            if cases is None:
                all_groups=False
            else:
                require(not set(all_cases)&set(cases))
                all_cases.update(cases)
        account=result["groups"]["hiwear-account"]
        result["both_profiles_exclusive_scopes_proved"]=(account["ownership_envelopes_verified"]
            and account.get("startup")=={"first_listener":True,"default_windows_off":True,"exclusive":True}
            and all(account.get("profiles",{}).get(p,{}).get("both_scopes_proved") is True for p in PROFILE_METHODS))
        if all_groups:
            duration=sum(result["groups"][group]["junit_duration_ms"] for group in g.GROUPS)
            require(0<=duration<=g.DEADLINE*1000)
            result["group_junit_total_duration_ms"]=duration
            _,aggregate=g.bounded_cases(report/"TEST-ui-smoke.xml")
            require(aggregate==all_cases)
            result["aggregate_exact"]=True
            require(read_json(report/"method-contract.json",65536)==read_json(CONTRACT,65536))
            from junit_evidence import check_contract
            check_contract(aggregate,SimpleNamespace(expect_method=[],contract=CONTRACT,required=True),EXPECTED_CLASSES)
            result["original_method_contract_verified"]=True
        receipt_path=report/"instrumentation-groups"/g.FIRST_RC
        receipt_present=receipt_path.exists() or receipt_path.is_symlink()
        result["first_nonzero_receipt_present"]=receipt_present
        try:
            result["first_observed_nonzero_rc"]=g.verify_first_rc(report,",".join(EXPECTED_CLASSES))
        except (ValueError,OSError,TypeError):
            result["first_observed_nonzero_rc"]=None
        result["original_gate_receipts"]=original_gate_receipts(report)
        status=read_json(report/"status.json")
        require(status["commit"]==subject["commit"] and status["device_id"]=="round-watch"
                and status["api"]=="30" and status["strict_skip_contract"] is True
                and status["result"] in {"PASS","FAIL","INFRA_FAILED"} and
                type(status["counts_known"]) is bool and type(status["evidence_valid"]) is bool and
                status["device"]["wm_size"]=="Physical size: 384x384" and
                status["device"]["wm_density"]=="Physical density: 320")
        observed={k:status[k] for k in ("tests","failures","errors","skipped","instrumentation_exit","hiwear_ime_host_exit")}
        require(all(type(v) is int and 0<=v<=4096 for v in observed.values()) and
                observed["instrumentation_exit"]<=255 and observed["hiwear_ime_host_exit"]<=255 and
                observed["failures"]+observed["errors"]+observed["skipped"]<=observed["tests"] and
                isinstance(status["screenshots"],list) and len(status["screenshots"])<=4096)
        if result["first_observed_nonzero_rc"] is not None:
            require(result["first_observed_nonzero_rc"]==observed["instrumentation_exit"] and
                    rc==observed["instrumentation_exit"])
        result["ordinary_reporter_result"]=status["result"]
        result["report_counts_known"]=status["counts_known"]
        result["report_counts"]=observed
        result["ordinary_reporter_evidence_valid"]=status["evidence_valid"]
        result["screenshots_count"]=len(status["screenshots"])
        if result["aggregate_exact"]:
            aggregate_counts=counts(all_cases)
            require(status["counts_known"] is True and all(observed[k]==aggregate_counts[k]
                            for k in ("tests","failures","errors","skipped")))
        result["hard_watchdog_completed"]= (result["aggregate_exact"] and observed["instrumentation_exit"]==0)
        receipts=result["original_gate_receipts"]
        exact_receipts=(receipts=={"watch_later":"PASS","offline_path":"PASS","watch_later_exit":0,
                                  "offline_path_exit":0,"clannad_record_exit":0,"menu_glyph_exit":0})
        all_pass=(rc==0 and status["result"]=="PASS" and status["evidence_valid"] is True
                  and observed["instrumentation_exit"]==0 and observed["hiwear_ime_host_exit"]==0
                  and not receipt_present and observed["failures"]==observed["errors"]==0
                  and len(status["screenshots"])>0
                  and result["aggregate_exact"] and result["original_method_contract_verified"]
                  and result["both_profiles_exclusive_scopes_proved"] and result["groups"]["remainder"]["ownership_envelopes_verified"]
                  and exact_receipts)
        if all_pass:
            result["original_applicable_gates_all_pass"]=True
            result["diagnostic_outcome"]="DIAGNOSTIC_APPLICABLE_GATES_PASSED"
        elif rc is not None and rc!=0:
            if (result["aggregate_exact"] and result["original_method_contract_verified"] and
                    observed["instrumentation_exit"]==0 and
                    all(x["ownership_envelopes_verified"] for x in result["groups"].values())):
                result["diagnostic_outcome"]="ORIGINAL_APPLICABLE_RED"
            else:
                result["diagnostic_outcome"]="RUNNER_NONZERO_OWNERSHIP_OR_EVIDENCE_UNVERIFIED"
        else:
            result["diagnostic_outcome"]="OWNERSHIP_OR_EVIDENCE_UNVERIFIED"
    except (ValueError,KeyError,IndexError,OSError,TypeError,RecursionError,subprocess.SubprocessError):
        pass
    return result


if __name__=="__main__":
    try:
        mode=sys.argv[1]
        if mode=="guard":
            source(os.environ)
        elif mode=="write-pair":
            write_pair(Path("diag-isolation-pair"),os.environ)
        elif mode=="verify-pair":
            verify_pair(Path("ui-apk"),os.environ)
        elif mode=="exercise":
            sys.exit(exercise(os.environ))
        elif mode=="collect":
            out=collect(os.environ)
            with Path("diag-isolation-receipt.json").open("x") as f:
                json.dump(out,f,indent=2,sort_keys=True)
            print("Diagnostic only: "+out["diagnostic_outcome"])
            sys.exit(0 if out["original_applicable_gates_all_pass"] else 2)
        else:
            require(False)
    except (ValueError,KeyError,IndexError,OSError,TypeError,RecursionError,subprocess.SubprocessError):
        sys.exit("isolated diagnostic guard/evidence unavailable; no merge authority")
