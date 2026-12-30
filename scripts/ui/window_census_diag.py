#!/usr/bin/env python3
"""One created-push native round window census. No grouped isolation, PR spoof, retry or merge evidence."""
import hashlib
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
BRANCH = "diag/window-census-main-488902a2-r2"
REF = "refs/heads/" + BRANCH
WORKFLOW = ".github/workflows/diag-window-census-main.yml"
WORKFLOW_REF = REPO + "/" + WORKFLOW + "@" + REF
PARENT = "488902a275db121a003b234205ff419ec3b3746a"
PARENT_TREE = "aad127bc5b0f031bf1148b239841f79fda397f7c"
REVIEWED_TIP = "d42a06b181555aa40efdf78419e3544f0f410444"
REVIEWED_TREE = "b9a2a3bcf04ab76d3b5fccb2a89b48e2239bdab8"
REVIEWED_DIFF_SHA256 = "6c791ef4f732c55e08a19507552828e24719c436693da073f435f2713789bf72"
REVIEWED = {
    'app/src/androidTest/java/com/RobinNotBad/BiliClient/hiwear/HiwearAccountUiContract.java': 'db39c87b1a55acc01f40a17e7685b3b2e8dfc5f7',
    'app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/HiwearAccountVisualEvidence.java': '98be7d53b99574321f0b599f4839ffd099d66b65',
    'app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/HiwearReturnProbe.java': 'ed14113a66d2fcab255e8639d15559cd426095b2',
    'scripts/ui/hiwear_failure_summary.py': 'ff155f4b8b405168d1134436663b8cc409ef0612',
    'scripts/ui/standard_failure_summary.py': '64bea5d44e2562b854a09887382a636cc8880f3d',
    'scripts/ui/test_hiwear_failure_summary.py': '4ef5d6285d8d863e201e481165df887eaa9f297d',
    'scripts/ui/test_hiwear_return_probe.py': 'e48f08ffb505697d8fc3e6d6a7a53969e50e95d6',
    'scripts/ui/test_standard_failure_summary.py': '43e02168fd983a22d205778c0e970a7936f5bd87',
}
WRAPPER = {WORKFLOW, "scripts/ui/window_census_diag.py", "scripts/ui/contracts/standard.py",
           "scripts/ui/hiwear_fixture_ime_host.py", "scripts/ui/test_window_census_diag.py"}
ALLOWED = set(REVIEWED) | WRAPPER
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
HIWEAR = UI+"HiwearAccountDeviceTest#explicitAccountAttachmentRoundHigh"
SORT = UI+"UiSmokeTest#playerMoreSortViaActualSettingsAndDrag"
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
        require(stat.S_ISREG(info.st_mode) and info.st_nlink==1 and 0 < info.st_size <= limit)
        data = f.read(limit + 1)
        after=os.fstat(f.fileno())
        require(len(data)==info.st_size and (after.st_size,after.st_mtime_ns,after.st_ino)==(info.st_size,info.st_mtime_ns,info.st_ino))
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
            and env.get("GITHUB_REF_NAME")==BRANCH and env.get("GITHUB_REF_TYPE")=="branch"
            and env.get("GITHUB_RUN_ATTEMPT") == "1"
            and env.get("GITHUB_WORKFLOW_SHA") == sha
            and not env.get("GITHUB_HEAD_REF") and not env.get("GITHUB_BASE_REF")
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
            and env.get("UI_LABEL")=="圆屏手表"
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
    # Full frozen candidate SHA/tree and wrapper hash are recorded for the
    # independent pre-push reviewer; R2 itself is bound by exact reviewed blobs
    # and full-index projection. No self-referential expected commit hash.
    for path in WRAPPER:
        require(re.fullmatch(r"100644 blob [0-9a-f]{40}\t"+re.escape(path),
                             git("ls-tree","HEAD","--",path)))
    subject["wrapper_diff_sha256"]=hashlib.sha256(subprocess.run(
        ["git","diff","--binary","--full-index",PARENT,"HEAD","--",*sorted(WRAPPER)],
        check=True,capture_output=True,timeout=10).stdout).hexdigest()
    subject["full_diff_sha256"]=hashlib.sha256(subprocess.run(
        ["git","diff","--binary","--full-index",PARENT,"HEAD"],
        check=True,capture_output=True,timeout=10).stdout).hexdigest()
    return subject


def file_hash(path):
    fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK | os.O_CLOEXEC)
    with os.fdopen(fd, "rb") as f:
        info = os.fstat(f.fileno())
        require(stat.S_ISREG(info.st_mode) and info.st_nlink==1 and 0 < info.st_size <= 64*1024*1024)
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
    require(env.get("ANDROID_SERIAL")=="emulator-5554" and not Path("ui-report").exists())
    verify_pair(Path("ui-apk"),env)
    # The original fence and ungrouped ordinary round runner are untouched base blobs.
    # Keep their potentially verbose logs local to this disposable diagnostic.
    exit_path=Path("diag-window-exit.json")
    require(not exit_path.exists())
    with Path("diag-window-command.log").open("xb") as log:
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
    require(report.is_dir() and not report.is_symlink())
    data=read_json(report/"emulator-preflight-emulator-5554-attempt1.json",8192)
    expected={"schema":1,"preflight_only":True,"device_checks":"NOT_RUN",
              "merge_authorized":False,"retries":[],"serial":"emulator-5554",
              "expected_api":"30","observed_api":"30","expected_abi":"x86","observed_abi":"x86",
              "preflight_attempt":"1","preflight":"READY_FOR_FENCE","category":"NONE",
              "phase":"complete","rc":0,"sha":subject["commit"],"run":subject["run"],"run_attempt":"1"}
    require(all(data.get(k)==v and type(data.get(k)) is type(v) for k,v in expected.items()))


# Keep the exact runner's raw per-method status proof, not an isolated-group
# substitute; consume only the bounded original files and never emit raw strings.
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"legacy-resources"))
from junit_evidence import _suite, check_contract
from hiwear_failure_summary import original_suite, JUNIT_LIMIT, ACCOUNT_LIMIT, account_summary
from standard_failure_summary import selected_methods, sort_recreate_primary, MAX_CASES
from hiwear_boundary import PHASES as BOUNDARY_PHASES
MANUAL=UI+"HiwearAnnouncementDeviceTest#"
MANUAL_TAGS={MANUAL+"manualReadOnlySquareAtNormalScale":"square-100",
             MANUAL+"manualReadOnlyRoundAtHighScale":"round-180"}
def need(ok, _message):
    require(ok)

def status_fields(block):
    """Decode one raw Bundle emitted by pinned AndroidX runner / a fixture."""
    fields = {}
    key = None
    for line in block:
        if line.startswith("INSTRUMENTATION_STATUS:"):
            match = re.fullmatch(r"INSTRUMENTATION_STATUS: ([A-Za-z0-9_]+)=(.*)", line)
            need(match is not None and match[1] not in fields, "duplicate/malformed native status field")
            key = match[1]
            fields[key] = [match[2]]
        else:
            need(key in {"stream", "stack"}, "unbound native status continuation")
            fields[key].append(line)
    need(bool(fields), "empty native status envelope")
    return {key: "\n".join(parts).strip() for key,parts in fields.items()}


def parse_terminal(text, xml_cases, classes):
    """The actual raw AndroidJUnitRunner status envelopes bind all XML rows."""
    lines = [line for line in text.splitlines() if line.strip()]
    terminals = [i for i, l in enumerate(lines) if l.startswith("INSTRUMENTATION_CODE:")]
    results = [i for i, l in enumerate(lines) if l.startswith("INSTRUMENTATION_RESULT:")]
    need(len(terminals) == len(results) == 1 and terminals[0] == len(lines)-1 and
         lines[-1] == "INSTRUMENTATION_CODE: -1" and
         lines[results[0]].startswith("INSTRUMENTATION_RESULT: stream="),
         "missing/ambiguous actual native terminal")
    end = results[0]
    block = []
    active = None
    starts, finished, numbers = {}, {}, set()
    boundary_methods=set()
    count = None
    previous_class = None
    for line in lines[:end]:
        if not line.startswith("INSTRUMENTATION_STATUS_CODE:"):
            block.append(line)
            continue
        m = re.fullmatch(r"INSTRUMENTATION_STATUS_CODE: (-?\d+)", line)
        need(m is not None, "malformed native status")
        code = int(m[1])
        fields = status_fields(block)
        stream_only=set(fields)=={"stream"}
        # Ownership markers must be standalone status-2 stream bundles, never
        # embedded in a real method header, verbose trace, or another status.
        markers_sideband=any("HIWEAR_GROUP_START" in value or "HIWEAR_GROUP_OWNER" in value
                             for value in fields.values())
        if code == 2 and set(fields)=={"hiwear_boundary"}:
            # Existing manual failure sideband: do not project its content here.
            diagnostic=fields["hiwear_boundary"]
            method=MANUAL_TAGS.get(active)
            # Ignore no arbitrary sidebands. Validate exact fixed phase/fields,
            # including phase names already emitted by the checked-in fixture.
            m=re.fullmatch(r"v1 ([a-z]+-[0-9]+) ([a-z-]{1,40}) ([0-9]{1,4}) ([0-9]{1,4})"
                           r" (-1|[0-9]{1,2}) (-1|[0-9]{1,2}) (-1|[0-9]{1,2})",diagnostic)
            need(not markers_sideband and method is not None and active not in boundary_methods and m
                 and m[1]==method and m[2].encode("ascii") in BOUNDARY_PHASES
                 and max(map(int,m.groups()[2:4]))<=4096 and max(map(int,m.groups()[4:]))<=63,
                 "invalid fixed original sideband")
            boundary_methods.add(active)
            block=[]
            continue
        if code == 2 or code == 0 and stream_only:
            need(stream_only and not markers_sideband and fields["stream"] and fields["stream"]!=".",
                 "ambiguous native progress bundle")
            block=[]
            continue
        # Pinned runner 1.5.2 InstrumentationResultPrinter.java: six method
        # fields always; only failure/error and assumption-failure add stack.
        expected={"class","test","id","current","numtests","stream"}
        if code in {-1,-2,-4}:
            expected.add("stack")
        need(not markers_sideband and set(fields)==expected and
             fields["id"] == "AndroidJUnitRunner" and fields["class"] in classes and
             re.fullmatch(r"[1-9][0-9]*", fields["current"]) and
             re.fullmatch(r"[1-9][0-9]*", fields["numtests"]),
             "unexpected native method metadata or hidden ownership marker")
        n, total = int(fields["current"]), int(fields["numtests"])
        mid = fields["class"]+"#"+fields["test"]
        need(1 <= n <= total and (count is None or count == total), "native numtests/current drift")
        count = total
        need(mid in xml_cases, "native runtime method absent from XML")
        stream=fields["stream"]
        if code == 1:
            heading=fields["class"]+":" if fields["class"]!=previous_class else ""
            need(active is None and mid not in starts and n not in numbers and
                 n==len(starts)+1 and stream==heading,
                 "duplicate/nested/out-of-order native method start or wrong class heading")
            starts[mid] = (n,stream)
            numbers.add(n)
            active = mid
            previous_class = fields["class"]
        else:
            need(code in {0, -1, -2, -3, -4} and active == mid and starts[mid][0] == n and mid not in finished,
                 "contradictory native terminal method status")
            if code==0:
                need(stream==".", "successful method has non-success stream")
            elif code in {-3,-4}:
                need(stream==starts[mid][1] and (code!=-4 or bool(fields["stack"])),
                     "ignored/assumption status differs from start or lacks trace")
            else:
                display=fields["test"]+"("+fields["class"]+")"
                heading, sep, trace=stream.partition("\n")
                need(sep and fields["stack"] and trace.strip()==fields["stack"] and
                     heading in ("Error in "+display+":","Process crashed while executing "+display+":"),
                     "failed method lacks its original error stream/stack")
            finished[mid] = ("PASS" if code == 0 else "SKIP" if code in {-3,-4} else "FAIL", code)
            active = None
        block = []
    need(not block and active is None and count is not None and count == len(xml_cases)
         and numbers == set(range(1,count+1)) and set(starts) == set(finished) == set(xml_cases),
         "missing/extra native method execution")
    need({c.classname for c in xml_cases.values()} == set(classes), "native class execution differs from partition")
    need(all(finished[k][0] == ("FAIL" if row.status == "ERROR" else row.status)
             for k,row in xml_cases.items()), "raw method outcome disagrees with XML")
    need(all(finished[mid][1]==-2 and xml_cases[mid].status=="FAIL" for mid in boundary_methods),
         "failure-only manual announcement diagnostic contradicts method verdict")
    # check real summary, not a synthetic replay terminal. JUnit runCount excludes
    # ignored methods (-3) but includes assumptions (-4).
    summary = lines[end][len("INSTRUMENTATION_RESULT: stream="):].strip()
    tail = ([summary] if summary else []) + [l.strip() for l in lines[end+1:-1]]
    need(not any(l.startswith(("INSTRUMENTATION_STATUS:", "INSTRUMENTATION_STATUS_CODE:",
                              "INSTRUMENTATION_FAILED", "INSTRUMENTATION_ABORTED")) or
                 "HIWEAR_GROUP_START" in l or "HIWEAR_GROUP_OWNER" in l for l in tail),
         "actual method/progress/failed status after native result")
    # InstrumentationResultPrinter delegates this stream to JUnit TextListener.
    # NumberFormat permits localized decimal/group separators in elapsed time.
    need(tail and re.fullmatch(r"Time: [0-9][0-9.,]{0,20}",tail[0]) and
         sum(x.startswith("Time: ") for x in tail)==1, "missing or ambiguous final JUnit elapsed time")
    ran = count - sum(code == -3 for _,code in finished.values())
    failures = sum(status == "FAIL" for status,_ in finished.values())
    if failures:
        heading="There was 1 failure:" if failures==1 else f"There were {failures} failures:"
        failed_rows=[xml_cases[mid] for mid,(status,_) in finished.items() if status=="FAIL"]
        expected_headers=[f"{i}) {row.name}({row.classname})" for i,row in enumerate(failed_rows,1)]
        reported_headers=[x for x in tail[2:-2] if re.fullmatch(r"[1-9][0-9]*\) .+",x)]
        need(len(tail)>=5 and tail[1]==heading and tail[-2]=="FAILURES!!!" and
             expected_headers==reported_headers and
             tail.count("FAILURES!!!")==1 and
             re.fullmatch(rf"Tests run: {ran},\s+Failures: {failures}",tail[-1]) and
             sum(x.startswith("Tests run: ") for x in tail)==1 and
             sum(x.startswith(("There was ","There were ")) for x in tail)==1 and
             not any(x.startswith("OK (") for x in tail),
             "actual native failure summary differs")
    else:
        need(tail == [tail[0],f"OK ({ran} test"+(")" if ran==1 else "s)")],
             "actual native success summary differs")
    return finished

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



def native_suite(report):
    """Independently corroborate the one unchanged full native command; no replay."""
    require(report.is_dir() and not report.is_symlink())
    csv=",".join(EXPECTED_CLASSES)
    stages=read(report/"stages.txt",512*1024).decode("utf-8").splitlines()
    actual=[line for line in stages if "run instrumentation:" in line]
    require(len(actual)==1 and re.fullmatch(r"[0-9]{2}:[0-9]{2}:[0-9]{2} run instrumentation: "+re.escape(csv),actual[0]))
    require(not (report/"instrumentation-groups").exists() and not (report/"instrumentation-groups").is_symlink())
    xml=read(report/"TEST-ui-smoke.xml",JUNIT_LIMIT)
    suite=original_suite(xml,exact_outer=True)
    require(suite is not None and all(child.tag in {"testcase","properties"} for child in suite)
            and len(suite.findall("properties"))==1)
    props=suite.find("properties")
    values=unique([(p.get("name"),p.get("value")) for p in props])
    require(all(p.tag=="property" for p in props)
            and values.get("device.package")=="com.RobinNotBad.BiliClient.re.test" and values.get("device.sdk")=="30")
    rows,seconds=_suite(suite)
    require(0 < len(rows) <= MAX_CASES and math.isfinite(seconds) and 0<=seconds<=1650)
    counts=Counter(row.status for row in rows)
    for k,n in (("tests",len(rows)),("failures",counts["FAIL"]),("errors",counts["ERROR"]),("skipped",counts["SKIP"])):
        require(suite.get(k)==str(n))
    cases=unique([(row.id,row) for row in rows])
    selected=selected_methods(csv)
    require(selected and all((row.classname,row.name) in selected for row in rows))
    require(read_json(report/"method-contract.json",65536)==read_json(CONTRACT,65536))
    check_contract(cases,SimpleNamespace(expect_method=[],contract=CONTRACT,required=True),EXPECTED_CLASSES)
    raw=read(report/"instrumentation.txt",32*1024*1024).decode("utf-8")
    parse_terminal(raw,cases,EXPECTED_CLASSES)
    return xml,suite,cases,{"tests":len(rows),"passes":counts["PASS"],"failures":counts["FAIL"],
                            "errors":counts["ERROR"],"skipped":counts["SKIP"]},round(seconds*1000)


def target_case(suite, key):
    klass,method=key.split("#")
    matches=[case for case in suite.findall("testcase") if case.get("classname")==klass and case.get("name")==method]
    require(len(matches)==1)
    return matches[0]


def primary_hiwear(case):
    failure=case.find("failure")
    if failure is None or len(failure) or not failure.text:
        return False
    lines=failure.text.split("\n")
    helper=Path(__file__).resolve().parents[2]/"app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/HiwearAccountVisualEvidence.java"
    statement='throw new AssertionError("no exact active account/announcement window");'
    at=[i for i,line in enumerate(read(helper,256*1024).decode("utf-8").splitlines(),1) if line.strip()==statement]
    return (len(at)==1 and len(lines)>=3 and lines[-1]=="" and "\r" not in failure.text
            and lines[0]=="java.lang.AssertionError: no exact active account/announcement window"
            and re.fullmatch(r"[ \t]+at "+re.escape(UI+"HiwearAccountVisualEvidence.awaitOwner(HiwearAccountVisualEvidence.java:"+str(at[0])+")"),lines[1]) is not None)


def observe_targets(report, xml, suite, cases):
    out={}
    # The original per-test status is always truthful; an unknown probe never
    # relabels that status or claims the absence of a currently visible surface.
    for name,key in (("hiwear_round180",HIWEAR),("sort_recreation100",SORT)):
        status=cases[key].status
        out[name]={"original_method_status":status,"category":("NO_REPRO_OBSERVED" if status=="PASS" else "UNCLASSIFIED_FAILURE"),
                   "current_compositor_occlusion":"UNPROVEN"}
    if cases[HIWEAR].status=="FAIL" and primary_hiwear(target_case(suite,HIWEAR)):
        diag=out["hiwear_round180"]
        diag["category"]="ORIGINAL_OWNER_ASSERTION"
        try:
            folder=report/"hiwear-account-diagnostics"
            require(folder.is_dir() and not folder.is_symlink())
            valid,lines=account_summary(read(folder/"hiwear-account-round-180-diagnostics.txt",ACCOUNT_LIMIT),"round-180")
            require(valid)
            prefixes=("HiWear owner timeout round-180 ","HiWear manual registry round-180 ",
                      "HiWear last registry rejection round-180 ","HiWear rejected registry pair round-180 ",
                      "HiWear return registry round-180 ","HiWear return probe round-180 ")
            # R2's reviewed reducer emits only bounded fixed booleans/counts/enums.
            # No unrestricted source strings or raw trace can enter this projection.
            diag["fixed_observations"]=[line for line in lines if line.startswith(prefixes)]
            if "HiWear return registry round-180 account-above" in lines:
                diag["category"]="ACCOUNT_ABOVE_REGISTRY"
            pairs=[re.search(r" surfacePair=([A-Z_]+),([A-Z_]+)$",line) for line in lines
                   if line.startswith("HiWear return probe round-180 ")]
            if pairs:
                require(len(pairs)==1)
                diag["surface_census"]=(list(pairs[0].groups()) if pairs[0] else "UNKNOWN")
        except (ValueError,OSError,TypeError,RecursionError):
            pass
    if cases[SORT].status=="FAIL":
        case=target_case(suite,SORT)
        failure=case.find("failure")
        if failure is not None and not len(failure) and not re.search(rb"&#(?:0*10|[xX]0*[aA]);",xml):
            fixed=sort_recreate_primary(tuple(SORT.split("#")),failure.text or "")
            if fixed.startswith("sort recreation scale=100 "):
                diag=out["sort_recreation100"]
                diag["category"]="ORIGINAL_RECREATION_ASSERTION"
                diag["fixed_observation"]=fixed
                m=re.search(r" surfacePair=([A-Z_]+),([A-Z_]+)$",fixed)
                if " sortVisibility=" in fixed:
                    diag["surface_census"]=list(m.groups()) if m else "UNKNOWN"
    return out


def observed_report(report, subject, counts):
    status=read_json(report/"status.json")
    require(status.get("commit")==subject["commit"] and status.get("device_id")=="round-watch"
            and status.get("api")=="30" and status.get("label")=="圆屏手表"
            and status.get("run_url")==f"https://github.com/{REPO}/actions/runs/{subject['run']}"
            and status.get("strict_skip_contract") is True and status.get("automatic_test_retry") is False
            and status.get("counts_known") is True and type(status.get("evidence_valid")) is bool
            and status.get("result") in {"PASS","FAIL","INFRA_FAILED"}
            and all(type(status.get(k)) is int and status[k]==counts[k] for k in ("tests","failures","errors","skipped"))
            and all(type(status.get(k)) is int and -64<=status[k]<=255 for k in ("instrumentation_exit","hiwear_ime_host_exit"))
            and isinstance(status.get("screenshots"),list) and len(status["screenshots"])<=4096)
    d=status["device"]
    require((d.get("device_id"),d.get("api"),d.get("sdk"),d.get("target"),d.get("arch"),d.get("profile"),d.get("round"))
            ==("round-watch","30","30","android-wear","x86","wearos_small_round","1")
            and d.get("wm_size")=="Physical size: 384x384" and d.get("wm_density")=="Physical density: 320"
            and "watch" in d.get("characteristics","").split(","))
    if counts["failures"] or counts["errors"]:require(status["result"]=="FAIL")
    return {"original_result":status["result"],"evidence_valid":status["evidence_valid"],
            "instrumentation_exit":status["instrumentation_exit"],"ime_host_exit":status["hiwear_ime_host_exit"],
            "screenshot_count":len(status["screenshots"])}


def ime_verified(report,subject,original):
    from hiwear_fixture_ime_host import BASELINE_KEYS,baseline_valid
    state=read_json(report/"hiwear-ime-host.json",32768)
    baseline_valid(state["original"])
    binding={"serial":"emulator-5554","api":"30","profile":"round-watch","avd":"round-watch",
             "deviceProfile":"wearos_small_round","nativeRound":"1","workflow":WORKFLOW_REF,
             "sha":subject["commit"],"run":subject["run"],"attempt":"1"}
    # Never emit IME identity, inventory, user text or raw state.
    return (set(state)==BASELINE_KEYS|{"instrumentationExit"} and type(state["schema"]) is int and state["schema"]==2
            and state["route"]=="hosted-wear-30" and state["binding"]==binding and state["state"]=="verified"
            and state["originalHidden"] is True and state["observedHidden"] is True and state["restoredHidden"] is True
            and state["original"]==state["observed"]==state["restored"] and original["ime_host_exit"]==0
            and type(state["instrumentationExit"]) is int and state["instrumentationExit"]==original["instrumentation_exit"])


def collect(env,report=Path("ui-report"),exit_path=Path("diag-window-exit.json"),pair=Path("ui-apk")):
    round_context(env)
    subject=source(env)
    result={**subject,"original_required_checks":"UNCHANGED","pr_only_external_mp4":"NOT_RUN",
            "pr_cache_pilot":"NOT_RUN","watch_visual_opt_in":"NOT_RUN","other_devices":"NOT_RUN",
            "full_main_regression":"NOT_RUN","ordinary_instrumentation_budget_seconds":1650,
            "diagnostic_outcome":"UNVERIFIED","original_applicable_gates_all_pass":False,
            "raw_junit_and_method_contract_verified":False,"current_compositor_occlusion":"UNPROVEN"}
    try:
        result["subject"]=verify_pair(pair,env)
        exits=read_json(exit_path,1024)
        require(set(exits)=={"fence_exit","runner_exit"} and type(exits["fence_exit"]) is int)
        fence=exits["fence_exit"]
        require(-64<=fence<=255)
        result["fence_exit"]=fence
        if fence!=0:
            require(exits["runner_exit"] is None)
            result["diagnostic_outcome"]="NOT_RUN_FENCE_UNVERIFIED"
            return result
        rc=exits["runner_exit"]
        require(rc is None or type(rc) is int and -64<=rc<=255)
        result["ordinary_runner_exit"]=rc
        if rc is not None and rc!=0:result["diagnostic_outcome"]="ORIGINAL_RUNNER_RED_UNVERIFIED"
        preflight(report,subject)
        result["original_offline_fence_verified"]=True
        xml,suite,cases,counts,duration=native_suite(report)
        result.update(raw_junit_and_method_contract_verified=True,counts=counts,
                      native_junit_duration_ms=duration,original_class_count=len(EXPECTED_CLASSES),
                      target_methods=observe_targets(report,xml,suite,cases))
        original=observed_report(report,subject,counts)
        result["original_report"]=original
        result["original_ime_restore_verified"]=ime_verified(report,subject,original)
        gates=original_gate_receipts(report)
        result["original_gate_receipts"]=gates
        all_pass=(rc==0 and original["original_result"]=="PASS" and original["evidence_valid"] is True
                  and original["instrumentation_exit"]==original["ime_host_exit"]==counts["failures"]==counts["errors"]==0
                  and original["screenshot_count"]>0 and result["original_ime_restore_verified"] is True
                  and gates=={"watch_later":"PASS","offline_path":"PASS","watch_later_exit":0,
                              "offline_path_exit":0,"clannad_record_exit":0,"menu_glyph_exit":0})
        result["original_applicable_gates_all_pass"]=all_pass
        if all_pass:
            result["diagnostic_outcome"]="NO_REPRODUCTION_INCONCLUSIVE"
        elif rc is not None and rc!=0 and (counts["failures"] or counts["errors"]):
            result["diagnostic_outcome"]="ORIGINAL_NATIVE_ASSERTION_RED"
        elif rc is not None and rc!=0:
            result["diagnostic_outcome"]="ORIGINAL_RUNNER_RED_UNVERIFIED"
    except (ValueError,KeyError,IndexError,OSError,TypeError,AttributeError,RecursionError,subprocess.SubprocessError):
        pass
    return result


if __name__=="__main__":
    try:
        mode=sys.argv[1]
        if mode=="guard":
            source(os.environ)
        elif mode=="write-pair":
            write_pair(Path("diag-window-pair"),os.environ)
        elif mode=="verify-pair":
            verify_pair(Path("ui-apk"),os.environ)
        elif mode=="exercise":
            sys.exit(exercise(os.environ))
        elif mode=="collect":
            out=collect(os.environ)
            with Path("diag-window-receipt.json").open("x") as f:
                json.dump(out,f,indent=2,sort_keys=True)
            print("Diagnostic only: "+out["diagnostic_outcome"])
            sys.exit(0 if out["original_applicable_gates_all_pass"] else 2)
        else:
            require(False)
    except (ValueError,KeyError,IndexError,OSError,TypeError,AttributeError,RecursionError,subprocess.SubprocessError):
        sys.exit("window census diagnostic identity/evidence unavailable; no merge authority")
