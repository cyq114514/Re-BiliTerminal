#!/usr/bin/env python3
"""API19 failed-HUD diagnostics only. Read the current isolated guest, never interact/retry/pass."""
import importlib.util
import json
import os
from pathlib import Path
import re
import subprocess
import sys

SCRIPTS=Path(__file__).resolve().parents[1]
sys.path.insert(0,str(SCRIPTS))
from ci_emulator.preflight import RELOC

# Reuse the Indexed API19 exact AOSP crash/window classifier, not the retry runner.
spec=importlib.util.spec_from_file_location("kitkat_os_observer",SCRIPTS/"dash-core-qa"/"kitkat-au-guest.py")
os_observer=importlib.util.module_from_spec(spec)
spec.loader.exec_module(os_observer)

SHA=re.compile(r"[0-9a-f]{40}")
NUM=re.compile(r"[1-9][0-9]{0,19}")
FIXTURE=r"qookie-(?:240|320)x240-(?:160|288)"
ORBIT=r"(?:135|148|150)\.0"
CATEGORY=r"(?:OWN_EXACT|OWN_OTHER|ANDROID_SYSTEM|SYSTEMUI|LAUNCHER|FOREIGN_OTHER|UNKNOWN|UNAVAILABLE)"
BOOL=r"(?:true|false)"
OWN_ID=r"(?:-1|[0-9]{1,10})"
RAW_PREFIX="INSTRUMENTATION_STATUS: stream=QOOKIE_HUD_ATTACH_FAILED "
FAIL_PREFIX="INSTRUMENTATION_RESULT: stream=FAIL: java.lang.AssertionError: "
RAW=re.compile(
    rf"actual focused HUD pre-draw not delivered (?P<fixture>{FIXTURE}) orbit=(?P<orbit>{ORBIT}) .+?"
    rf" qookieDiagSeq=(?P<seq>[1-9][0-9]{{0,9}}) qookieDiagPid=(?P<pid>[1-9][0-9]{{0,9}})"
    rf" qookieDiagOwner=(?P<owner>-?[0-9]{{1,10}}) qookieDiagStart=(?P<start>[0-9]{{1,20}})"
    rf" qookieDiagFail=(?P<fail>[0-9]{{1,20}}) focusSampleElapsed=(?P<sample>[0-9]{{1,20}}) focusCategory=(?P<category>{CATEGORY})"
    rf" activeRootFresh=(?P<fresh>{BOOL}) activeRootVisible=(?P<visible>{BOOL}) activeRootDefined=(?P<defined>{BOOL}) rootBoundsKnown=(?P<bounds>{BOOL})"
    rf" exactRootOwner=(?P<exact>{BOOL}) localDecorWindow=(?P<decor>{OWN_ID}) localHudWindow=(?P<hud>{OWN_ID})"
    rf" localSameToken=(?P<token>{BOOL}) activeOwnPackage=(?P<own>{BOOL}) ownWindow=(?P<window>{OWN_ID})"
    r"(?: frameworkDialog=(?P<dialog>UNKNOWN|ACORE_CRASH_NODES) frameworkPackageUid=(?P<package_uid>UNKNOWN|SYSTEM_1000)"
    r" actualWindowOwnerUid=(?P<window_uid>UNKNOWN))?"
)
THREAD=re.compile(r"^\d\d-\d\d \d\d:\d\d:\d\d\.\d{3}\s+([0-9]+)\s+[0-9]+\s+([A-Z])\s+([^:]+?)\s*:\s?(.*)$")
MARKER=re.compile(
    rf"(START|FAIL) seq=([1-9][0-9]{{0,9}}) pid=([1-9][0-9]{{0,9}}) owner=(-?[0-9]{{1,10}}) "
    rf"fixture=({FIXTURE}) orbit=({ORBIT}) elapsed=([0-9]{{1,20}})"
)
FOCUS_LINE=re.compile(r"^\s*mCurrentFocus=(?:null|Window\{[0-9a-fA-F]+ .+\})\s*$")
STATUS_PREFIX="INSTRUMENTATION_STATUS: stream="
STATUS_CODE="INSTRUMENTATION_STATUS_CODE: 2"
PRIOR_PROGRESS=re.compile(
    rf"QOOKIE_(?:HUD_PRE_DRAW|NAMES) {FIXTURE} .+|"
    r"QOOKIE_HUD_GEOMETRY_DIAGNOSTIC_UNAVAILABLE [A-Za-z0-9_]+"
)
ATTACH_DIAGNOSTIC="QOOKIE_HUD_ATTACH_DIAGNOSTIC_UNAVAILABLE"
BOOT_UNAVAILABLE="REBILI_BOOT_ID_UNAVAILABLE"
BOOT_UUID=re.compile(r"[0-9a-fA-F]{8}(?:-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}")


def raw_failure(text):
    lines=text.splitlines()
    rows=[line[len(RAW_PREFIX):] for line in lines if line.startswith(RAW_PREFIX)]
    results=[line for line in lines if line.startswith("INSTRUMENTATION_RESULT:")]
    codes=[line for line in lines if line.startswith("INSTRUMENTATION_CODE:")]
    if len(rows)!=1 or results!=[FAIL_PREFIX+rows[0]] or codes!=["INSTRUMENTATION_CODE: 0"]:
        raise ValueError("not a single actual HUD assertion failure")
    status=lines.index(RAW_PREFIX+rows[0])
    result=lines.index(results[0])
    terminal=lines.index(codes[0])
    if not status < result < terminal or any(line.strip() for line in lines[terminal+1:]):
        raise ValueError("invalid failure terminal")
    # The real runner sends code 2 immediately after each one-line Qookie
    # stream. Permit prior real progress and the optional diagnostic supplement
    # but never an orphaned/misordered status or a contradictory result.
    i=0
    supplement=False
    while i<result:
        line=lines[i]
        if not line.strip() or RELOC.fullmatch(line):
            i+=1
            continue
        if (not line.startswith(STATUS_PREFIX) or i+1>=result
                or lines[i+1]!=STATUS_CODE):
            raise ValueError("invalid failure status envelope")
        receipt=line[len(STATUS_PREFIX):]
        if i==status:
            pass
        elif i<status and PRIOR_PROGRESS.fullmatch(receipt):
            pass
        elif i>status and receipt==ATTACH_DIAGNOSTIC and not supplement:
            supplement=True
        else:
            raise ValueError("unexpected or contradictory failure progress")
        i+=2
    if any(line.strip() and not re.fullmatch(r"\s+at .+",line)
           for line in lines[result+1:terminal]):
        raise ValueError("unexpected failure result continuation")
    match=RAW.fullmatch(rows[0])
    if not match:
        raise ValueError("missing exact focus marker")
    x=match.groupdict()
    if (int(x["owner"])==0 or not 0<int(x["fail"])-int(x["start"])<=60000
            or not 0<=int(x["sample"])-int(x["fail"])<=30000):
        raise ValueError("invalid diagnostic timing/owner")
    ids=[int(x[k]) for k in ("decor","hud","window")]
    if any(v < -1 or v >= 2**31-1 for v in ids):
        raise ValueError("undefined reported own ID")
    if x["exact"]=="true":
        if (x["category"]!="OWN_EXACT" or len(set(ids))!=1 or ids[0]<0
                or any(x[k]!="true" for k in ("fresh","visible","defined","bounds","own","token"))):
            raise ValueError("inconsistent exact local ownership")
    elif x["category"]=="OWN_EXACT" or ids[2]!=-1:
        raise ValueError("ambiguous local ownership")
    if (x["category"] in ("OWN_EXACT","OWN_OTHER"))!=(x["own"]=="true"):
        raise ValueError("ambiguous active root category")
    # Backward-compatible old receipts retain UNKNOWN, independently of any
    # later host mCurrentFocus observation. Actual owner UID is never inferred
    # from the registry package UID or the root's package name.
    expected_fields=1 if x["dialog"] is not None else 0
    if any(len(re.findall(r"\b"+key+r"\s*=",rows[0]))!=expected_fields
           for key in ("frameworkDialog","frameworkPackageUid","actualWindowOwnerUid")):
        raise ValueError("duplicate or partial framework witness")
    x["dialog"]=x["dialog"] or "UNKNOWN"
    x["package_uid"]=x["package_uid"] or "UNKNOWN"
    x["window_uid"]=x["window_uid"] or "UNKNOWN"
    if x["dialog"]=="ACORE_CRASH_NODES":
        if (x["category"]!="ANDROID_SYSTEM" or x["exact"]!="false"
                or any(x[k]!="true" for k in ("fresh","visible","defined","bounds"))):
            raise ValueError("inconsistent framework root witness")
    elif x["package_uid"]!="UNKNOWN":
        raise ValueError("ambiguous framework package UID")
    return x


def interval_log(raw, witness):
    """Only the exact same failing sequence's AndroidRuntime:E lines. Never return raw UI text."""
    parsed=[]
    for line in raw.splitlines():
        m=THREAD.fullmatch(line)
        if m:
            pid,level,tag,body=m.groups()
            parsed.append((pid,level,tag.strip(),body))
    markers=[]
    key=tuple(witness[k] for k in ("seq","pid","owner","fixture","orbit"))
    for i,(pid,level,tag,body) in enumerate(parsed):
        if tag!="QookieFocus":
            continue
        # A second conflicting receipt for this process/sequence invalidates
        # attribution instead of silently filtering it by a complete key.
        seqs=re.findall(r"(?<!\S)seq=([0-9]+)",body)
        claimed_pids=re.findall(r"(?<!\S)pid=([0-9]+)",body)
        same_pid=(pid.lstrip("0")==witness["pid"] or
                  any(value.lstrip("0")==witness["pid"] for value in claimed_pids))
        if not same_pid or (seqs and all(value.lstrip("0")!=witness["seq"] for value in seqs)):
            continue
        m=MARKER.fullmatch(body)
        if not m or level!="I" or pid!=witness["pid"] or tuple(m.groups()[1:6])!=key:
            return None
        markers.append((i,m[1],m[7]))
    if (len(markers)!=2 or markers[0][1:]!=("START",witness["start"])
            or markers[1][1:]!=("FAIL",witness["fail"]) or markers[0][0]>=markers[1][0]):
        return None
    return "\n".join(f"E/AndroidRuntime({pid}): {body}" for pid,level,tag,body
                     in parsed[markers[0][0]+1:markers[1][0]] if level=="E" and tag=="AndroidRuntime")


def focus_line(raw):
    rows=[line for line in raw.splitlines() if line.strip().startswith("mCurrentFocus=")]
    return rows[0] if len(rows)==1 and FOCUS_LINE.fullmatch(rows[0]) else None


def classify(witness, raw_window, raw_log):
    interval=interval_log(raw_log,witness) if raw_log is not None else None
    focus=focus_line(raw_window) if raw_window is not None else None
    category="UNAVAILABLE"
    if focus is not None:
        if os_observer.FOCUS.fullmatch(focus):
            category="ACORE_ERROR_DIALOG"
        elif focus.strip()=="mCurrentFocus=null":
            category="NONE"
        else:
            # No raw foreign component/tag/label is ever emitted.
            category="OTHER_OR_UNKNOWN"
    actual=os_observer.os_evidence(focus or "",interval or "")
    pids=set()
    for line in (interval or "").splitlines():
        m=os_observer.LOG.fullmatch(line)
        if m:
            pid,body=m.groups();process=os_observer.PROC.fullmatch(body)
            if process and process[1]==pid:pids.add(int(pid))
    return {
        "in_runner_post_deadline_root_category":witness["category"],
        "in_runner_framework_dialog":witness["dialog"],
        "in_runner_framework_package_uid":witness["package_uid"],
        "in_runner_actual_window_owner_uid":witness["window_uid"],
        "in_runner_sample_delay_ms":int(witness["sample"])-int(witness["fail"]),
        "in_runner_exact_owned_window":witness["exact"]=="true",
        "in_runner_active_root_fresh":witness["fresh"]=="true","in_runner_active_root_visible":witness["visible"]=="true",
        "in_runner_active_root_defined":witness["defined"]=="true","in_runner_root_bounds_known":witness["bounds"]=="true",
        "in_runner_local_same_token":witness["token"]=="true",
        "markers_verified":interval is not None,"acore_runtime_between_markers":None if interval is None else actual["acore_crash"],
        "acore_runtime_pids":None if interval is None else sorted(pids)[:8],
        "acore_frames":actual["acore_frames"] if interval is not None else [],
        "post_instrumentation_focus_category":category,
        "post_instrumentation_acore_dialog":None if focus is None else actual["os_dialog"],
    }


def read_json(path):
    if not path.is_file() or path.is_symlink() or path.stat().st_size>16384:
        raise ValueError("unavailable identity")
    def pairs(items):
        out={}
        for k,v in items:
            if k in out:raise ValueError("duplicate identity")
            out[k]=v
        return out
    return json.loads(path.read_text(),object_pairs_hook=pairs)


def provenance(env, out):
    sha=env.get("GITHUB_SHA","");run=env.get("GITHUB_RUN_ID","");attempt=env.get("GITHUB_RUN_ATTEMPT","")
    serial=env.get("ANDROID_SERIAL","")
    if (env.get("GITHUB_ACTIONS")!="true" or env.get("RUNNER_ENVIRONMENT")!="github-hosted"
            or env.get("API")!="19" or serial!="emulator-5554" or not SHA.fullmatch(sha)
            or sha=="0"*40 or not NUM.fullmatch(run) or not NUM.fullmatch(attempt)):
        raise ValueError("unverified hosted subject")
    phase=Path(env["CI_PHASE_FILE"])
    if phase.is_symlink() or phase.stat().st_size>64 or phase.read_bytes()!=b"device-exercise\n":
        raise ValueError("not actual device exercise failure")
    receipt=read_json(out/f"emulator-preflight-{serial}-attempt1.json")
    handoff=read_json(out/"handoff.json")
    subject=read_json(out/"subject.json")
    expected={"schema":1,"preflight_only":True,"device_checks":"NOT_RUN","merge_authorized":False,
              "serial":serial,"expected_api":"19","observed_api":"19","preflight_attempt":"1",
              "sha":sha,"run":run,"run_attempt":attempt,"preflight":"READY_FOR_FENCE",
              "category":"NONE","phase":"complete","rc":0}
    if (not all(type(receipt.get(k)) is type(v) and receipt.get(k)==v for k,v in expected.items())
            or handoff.get("merge")!=sha or handoff.get("run")!=run or handoff.get("device_attempt")!=attempt
            or not env.get("GITHUB_REPOSITORY") or handoff.get("repo")!=env.get("GITHUB_REPOSITORY")
            or not all(handoff.get(k) is not None and handoff.get(k)==subject.get(k)
                       for k in ("apks","base","head","merge","tree","pr","repo","run"))
            or not handoff.get("producer_attempt") or handoff.get("producer_attempt")!=subject.get("attempt")):
        raise ValueError("invalid device handoff")
    return {"sha":sha,"run":run,"attempt":attempt,"serial":serial,"api":"19","phase":"device-exercise"}


def adb_reader(serial):
    def run(*args):
        data=subprocess.check_output(["adb","-s",serial,*args],timeout=8,stderr=subprocess.DEVNULL)
        if len(data)>2*1024*1024:raise ValueError("oversize diagnostics")
        return data.decode("utf-8","replace")
    return run


def collected(run, command, source):
    # Same exact terminal remote success from the existing KitKat observer; reject any conflicting interior witness.
    body=os_observer.collect(run,command,source)
    if any(line.startswith("REBILI_EXIT=") for line in body.splitlines()):
        raise ValueError("conflicting remote exit")
    return body


def guest_identity(run):
    serial=run("get-serialno").strip()
    avd=run("emu","avd","name").split()
    if serial!="emulator-5554" or avd!=["legacy-resources","OK"]:
        raise ValueError("wrong disposable guest")
    for name,expected in (("ro.kernel.qemu","1"),("ro.build.version.sdk","19")):
        body=collected(run,"getprop "+name,name)
        if [line for line in body.splitlines() if not RELOC.fullmatch(line)]!=[expected]:
            raise ValueError("wrong guest")
    # Older guest kernels may not expose a readable boot ID. Only that exact
    # observed case can fall back to the repeated serial/AVD/qemu/API identity.
    body=collected(run,"if [ -r /proc/sys/kernel/random/boot_id ]; then cat /proc/sys/kernel/random/boot_id; else echo "+BOOT_UNAVAILABLE+"; fi","boot identity")
    rows=[line for line in body.splitlines() if not RELOC.fullmatch(line)]
    if rows==[BOOT_UNAVAILABLE]:
        boot=None
    elif len(rows)==1 and BOOT_UUID.fullmatch(rows[0]) and int(rows[0].replace("-",""),16)!=0:
        boot=rows[0].lower()
    else:
        raise ValueError("ambiguous boot identity")
    return serial,avd[0],"1","19",boot


def guest_readings(run):
    identity=guest_identity(run)
    window=log=None
    try:window=collected(run,"dumpsys window windows","focus")
    except (OSError,ValueError,subprocess.SubprocessError):pass
    if guest_identity(run)!=identity:
        raise ValueError("guest replaced during focus collection")
    try:log=collected(run,"logcat -d -v threadtime -s QookieFocus:I AndroidRuntime:E '*:S'","logcat")
    except (OSError,ValueError,subprocess.SubprocessError):pass
    if guest_identity(run)!=identity:
        raise ValueError("guest replaced during log collection")
    return window,log,identity[-1] is not None


def main():
    out=Path("legacy-evidence")
    raw=out/"legacy-resources-100.txt"
    if not raw.is_file() or raw.is_symlink() or raw.stat().st_size>131072:return
    try:
        witness=raw_failure(raw.read_text())
        identity=provenance(os.environ,out)
    except (OSError,ValueError,KeyError):
        return
    window=log=None
    guest_bound=False
    boot_available=None
    try:
        window,log,boot_available=guest_readings(adb_reader(identity["serial"]))
        guest_bound=True
    except (OSError,ValueError,subprocess.SubprocessError):pass
    data={"schema":1,**identity,"scope":"failure-root-and-post-instrumentation-readonly",
          "fixture":witness["fixture"],"orbit":witness["orbit"],"diagnostic_seq":int(witness["seq"]),
          "diagnostic_pid":int(witness["pid"]),"diagnostic_owner":int(witness["owner"]),"classification":"DEVICE_TEST_OR_EVIDENCE",
          "device_checks":"UNVERIFIED","original_job":"FAILURE","automatic_test_retry":False,"merge_authorized":False,
          "guest_identity_bound":guest_bound,"guest_boot_id_available":boot_available,
          **classify(witness,window,log)}
    with (out/"qookie-focus-diagnostic.json").open("x",encoding="utf-8") as dest:
        json.dump(data,dest,indent=2);dest.write("\n")


if __name__=="__main__":
    main()
