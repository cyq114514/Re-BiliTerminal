#!/usr/bin/env python3
"""API19 MySpace red-only contrast. Never acts on windows or returns a test verdict."""
import importlib.util
import json
import os
from pathlib import Path
import re
import selectors
import signal
import subprocess
import sys
import time

SCRIPTS=Path(__file__).resolve().parents[1]
# Reuse the Qookie host read/receipt parsers, not its runner or retry logic.
spec=importlib.util.spec_from_file_location("known_focus_observer",SCRIPTS/"legacy-resources"/"qookie-focus-diagnostic.py")
qookie=importlib.util.module_from_spec(spec)
spec.loader.exec_module(qookie)
SCALE = r"(?:100|150|180)"
N = r"[1-9][0-9]{0,19}"
ROOT = r"(?:ANDROID_SYSTEM|SYSTEMUI|LAUNCHER|FOREIGN_OTHER|UNKNOWN)"
AM = r"(?:ACORE_NAME_CRASHED|EMAIL_NAME_CRASHED|LAUNCHER_NAME_CRASHED|UNKNOWN)"
MARK = re.compile(rf"(START|FAIL) pid=({N}) scale=({SCALE}) start=({N}) when=({N})",re.ASCII)
CONTRAST = re.compile(rf"MYSPACE_FOREIGN_FOCUS schema=1 scale=(?P<scale>{SCALE}) pid=(?P<pid>{N}) "
    rf"start=(?P<start>{N}) fail=(?P<fail>{N}) sample=(?P<sample>{N}) "
    rf"bracket=(?P<bracket>STABLE|UNKNOWN) root=(?P<root>{ROOT}) rootId=(?P<root_id>-1|[0-9]{{1,10}}) "
    rf"am=(?P<am>{AM}) amStable=(?P<am_stable>true|false) binding=UNKNOWN downstream=NOT_RUN",re.ASCII)
FAIL = re.compile(r"FAIL java\.lang\.AssertionError: offline retry/banner/focus did not settle after ([0-9]+) "
                  r"ms; lastRetry=true lastClickable=true lastFocus=false lastBanner=false")
OWNER="com.RobinNotBad.BiliClient.ui.MySpaceGridAcceptance"
CLASS="MySpaceGridAcceptance.java"
LIMIT=262144


def exact_failure(raw, scale, source):
    lines=raw.splitlines()
    rows=[(i,CONTRAST.fullmatch(l)) for i,l in enumerate(lines) if l.startswith("MYSPACE_FOREIGN_FOCUS")]
    old=[(i,l) for i,l in enumerate(lines) if l.startswith("MYSPACE_FOCUS_WITNESS")]
    failures=[i for i,l in enumerate(lines) if l.startswith("FAIL ")]
    if (len(rows)!=1 or rows[0][1] is None or len(old)!=1 or len(failures)!=1
            or any("PASS myspace API19" in l for l in lines)):
        raise ValueError("not a single exact focus failure")
    i,m=rows[0]
    x=m.groupdict()
    if i+1!=old[0][0] or i+2!=failures[0] or i+4>=len(lines):
        raise ValueError("failure witness order")
    f=FAIL.fullmatch(lines[i+2])
    age=int(x["fail"])-int(x["start"])
    if f is None or int(f[1])!=age or not 0<age<=120000 or not 0<=int(x["sample"])-int(x["fail"])<=5000 or x["scale"]!=scale:
        raise ValueError("wrong scale or failure interval")
    if (x["bracket"]=="UNKNOWN" and (x["root"],x["root_id"],x["am"],x["am_stable"])!=("UNKNOWN","-1","UNKNOWN","false")
            or x["bracket"]=="STABLE" and (x["root"]=="UNKNOWN" or not 0<=int(x["root_id"])<2**31-1)
            or (x["am"]!="UNKNOWN")!=(x["am_stable"]=="true")):
        raise ValueError("inconsistent contrast")
    witness=old[0][1]
    pairs=re.findall(r"([A-Za-z][A-Za-z0-9]*)=([A-Za-z0-9_,-]+)",witness)
    w=dict(pairs)
    if len(w)!=len(pairs) or not witness.endswith(" capture=NOT_OWNED") or w.get("sdk")!="19" or w.get("failureAgeMs")!=str(age):
        raise ValueError("not the original unowned failure")
    if not (all(w.get(k)=="true" for k in ("currentInstanceResumed","attached","targetAttached","shown","targetShown","sameRoot","sameTarget",
                                          "registryPresent","registryFresh","registryVisible"))
            and all(w.get(k)=="false" for k in ("activityFocus","decorFocus","targetFocus","finishing","destroyed","registrySamePackage"))):
        raise ValueError("not the exact failed focus shape")
    src=source.splitlines()
    for offset,method,statement in ((3,"verify",'throw new AssertionError("offline retry/banner/focus did not settle after "+age+" ms; lastRetry="'),
                                    (4,"onStart","verify();")):
        at=[n for n,row in enumerate(src,1) if row.strip()==statement]
        if len(at)!=1 or lines[i+offset].strip()!=f"at {OWNER}.{method}({CLASS}:{at[0]})":
            raise ValueError("stale source or wrong failure stack")
    x["matches_original_registry_id"]=x["bracket"]=="STABLE" and x["root_id"]==w.get("registryWindowId")
    return x


def provenance(env,out):
    sha,run,attempt,serial=(env.get(k,"") for k in ("GITHUB_SHA","GITHUB_RUN_ID","GITHUB_RUN_ATTEMPT","ANDROID_SERIAL"))
    if (env.get("GITHUB_ACTIONS")!="true" or env.get("RUNNER_ENVIRONMENT")!="github-hosted"
            or serial!="emulator-5554" or not qookie.SHA.fullmatch(sha) or sha=="0"*40
            or not qookie.NUM.fullmatch(run) or not qookie.NUM.fullmatch(attempt)):
        raise ValueError("not disposable hosted guest")
    receipt=qookie.read_json(out/f"emulator-preflight-{serial}-attempt1.json")
    expected={"schema":1,"preflight_only":True,"device_checks":"NOT_RUN","merge_authorized":False,"serial":serial,
        "expected_api":"19","observed_api":"19","preflight_attempt":"1","sha":sha,"run":run,"run_attempt":attempt,
        "preflight":"READY_FOR_FENCE","category":"NONE","phase":"complete","rc":0}
    if not all(type(receipt.get(k)) is type(v) and receipt.get(k)==v for k,v in expected.items()):
        raise ValueError("not the exact preflight guest")
    return {"sha":sha,"run":run,"attempt":attempt,"serial":serial,"api":19}


def limited(command,end,cap=LIMIT):
    # Local adb client only. Never keep raw outside the bounded in-memory buffer.
    overall=end
    # All ADB calls share the original eight-second budget. Leave a
    # small reserve to kill/reap the *local* client, never a guest process.
    end=min(overall-.25,time.monotonic()+2)
    if time.monotonic()>=end:
        raise TimeoutError()
    p=subprocess.Popen(command,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL,start_new_session=True)
    data=bytearray()
    waited=False
    try:
        with selectors.DefaultSelector() as ready:
            ready.register(p.stdout,selectors.EVENT_READ)
            while True:
                left=end-time.monotonic()
                if left<=0 or not ready.select(left):
                    raise TimeoutError()
                block=os.read(p.stdout.fileno(),min(4096,cap+1-len(data)))
                if not block:break
                data.extend(block)
                if len(data)>cap:raise ValueError("oversize guest evidence")
        rc=p.wait(timeout=max(0,end-time.monotonic()))
        waited=True
        if rc!=0:raise ValueError("guest query failed")
        return data.decode("utf-8","strict")
    finally:
        try:
            if not waited:
                # Unreaped local command leader: do not signal a reused PID.
                try:os.killpg(p.pid,signal.SIGKILL)
                except ProcessLookupError:pass
                p.wait(timeout=max(0,min(.25,overall-time.monotonic())))
        finally:p.stdout.close()


def guest(run):
    if run("get-serialno").strip()!="emulator-5554" or run("emu","avd","name").split()!=["myspace-square","OK"]:
        raise ValueError("wrong guest")
    data=qookie.collected(run,"getprop ro.kernel.qemu && getprop ro.build.version.sdk && "
        "if [ -r /proc/sys/kernel/random/boot_id ]; then cat /proc/sys/kernel/random/boot_id; else echo REBILI_BOOT_ID_UNAVAILABLE; fi","myspace identity")
    rows=[l for l in data.splitlines() if not qookie.RELOC.fullmatch(l)]
    if len(rows)!=3 or rows[:2]!=["1","19"]:
        raise ValueError("wrong API or physical guest")
    if rows[2]=="REBILI_BOOT_ID_UNAVAILABLE":
        return None
    if not qookie.BOOT_UUID.fullmatch(rows[2]) or int(rows[2].replace("-",""),16)==0:
        raise ValueError("invalid boot identity")
    return rows[2].lower()


def interval(raw,x):
    parsed=[]
    for l in raw.splitlines():
        m=qookie.THREAD.fullmatch(l)
        if m:parsed.append(m.groups())
        elif "MySpaceFocus" in l: return None
    markers=[]
    for i,(pid,level,tag,body) in enumerate(parsed):
        if tag.strip()!="MySpaceFocus":continue
        m=MARK.fullmatch(body)
        if not m:
            if pid==x["pid"] or "start="+x["start"] in body:return None
            continue
        if m[4]!=x["start"]:continue
        if (level!="I" or pid!=x["pid"] or m[2]!=pid or m[3]!=x["scale"]):
            return None
        markers.append((i,m[1],m[5]))
    if len(markers)!=2 or markers[0][1:]!=("START",x["start"]) or markers[1][1:]!=("FAIL",x["fail"]):
        return None
    active=set();seen=set()
    for pid,level,tag,body in parsed[markers[0][0]+1:markers[1][0]]:
        if level!="E" or tag.strip()!="AndroidRuntime":continue
        if body.startswith("FATAL EXCEPTION:"):active.add(pid)
        elif body.startswith("Process: "):
            m=re.fullmatch(r"Process: (android\.process\.acore|com\.android\.email), PID: ([0-9]+)",body)
            if m and m[2]==pid and pid in active:seen.add(m[1])
            active.discard(pid)
        if len(active)>256:return None
    return seen


def post_focus(raw):
    if (raw is None or raw.splitlines().count("WINDOW MANAGER WINDOWS (dumpsys window windows)")!=1
            or any(bad in raw for bad in ("Permission Denial","DUMP TIMEOUT","Error dumping service","Can't find service"))):
        return "UNKNOWN"
    line=qookie.focus_line(raw)
    if line is None:return "UNKNOWN"
    if qookie.os_observer.FOCUS.fullmatch(line):return "ACORE_ERROR_DIALOG"
    if re.fullmatch(r"\s*mCurrentFocus=Window\{[0-9a-fA-F]+ (?:u\d+ )?Application Error: com\.android\.email\}\s*",line):
        return "EMAIL_ERROR_DIALOG"
    if re.fullmatch(r"\s*mCurrentFocus=Window\{[0-9a-fA-F]+ (?:u\d+ )?com\.RobinNotBad\.BiliClient\.re\.test/com\.RobinNotBad\.BiliClient\.activity\.user\.MySpaceActivity\}\s*",line):
        return "TARGET_MYSPACE"
    if line.strip()=="mCurrentFocus=null":return "NONE"
    return "OTHER_OR_UNKNOWN"


def host_evidence(run,x,end=None):
    same_guest=False;boot_bound=False;wm=None;logs=None
    try:
        first=guest(run)
        try:wm=qookie.collected(run,"dumpsys window windows","myspace post focus")
        except (OSError,ValueError,TimeoutError,subprocess.SubprocessError):pass
        try:logs=qookie.collected(run,"logcat -d -v threadtime -s MySpaceFocus:I AndroidRuntime:E '*:S'","myspace interval")
        except (OSError,ValueError,TimeoutError,subprocess.SubprocessError):pass
        last=guest(run)
        same_guest=first==last
        boot_bound=same_guest and first is not None
    except (OSError,ValueError,TimeoutError,subprocess.SubprocessError):pass
    # A missing boot ID does not establish a bound guest generation.
    if end is not None and time.monotonic()>=end:same_guest=boot_bound=False
    seen=interval(logs,x) if same_guest and logs is not None else None
    focus=post_focus(wm) if same_guest else "UNKNOWN"
    if end is not None and time.monotonic()>=end:
        same_guest=boot_bound=False;seen=None;focus="UNKNOWN"
    return {"same_serial_avd_api":same_guest,"boot_generation_bound":boot_bound,
            "bounded_log_interval_verified":seen is not None,
            "interval_acore_fatal":None if seen is None else "android.process.acore" in seen,
            "interval_email_fatal":None if seen is None else "com.android.email" in seen,
            "post_instrumentation_focus":focus,
            "same_failure_frame":False,"binding":"UNKNOWN"}


def main():
    try:
        scale=sys.argv[1];out=Path("myspace-evidence")
        trace=out/f"{scale}.txt"
        if scale not in ("100","150","180") or out.is_symlink() or trace.is_symlink() or trace.stat().st_size>65536:
            raise ValueError("invalid trace")
        source=SCRIPTS.parent/"app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/MySpaceGridAcceptance.java"
        x=exact_failure(trace.read_text(encoding="utf-8"),scale,source.read_text(encoding="utf-8"))
        ident=provenance(os.environ,out)
        end=time.monotonic()+8
        run=lambda *args:limited(["adb","-s",ident["serial"],*args],end)
        data={"schema":1,**ident,"scope":"failed-fixture-post-deadline-and-post-instrumentation-readonly",
              "scale":scale,"diagnostic_bracket":x["bracket"],"foreign_root_category":x["root"],
              "matches_original_registry_id":x["matches_original_registry_id"],
              "ams_error_name_category":x["am"],"ams_independent_stable":x["am_stable"]=="true",
              "original_job":"FAILURE","device_checks":"UNVERIFIED","automatic_test_retry":False,
              "merge_authorized":False,**host_evidence(run,x,end)}
        with (out/f"{scale}-foreign-focus.json").open("x",encoding="utf-8") as dest:json.dump(data,dest,indent=2);dest.write("\n")
    except (OSError,ValueError,IndexError,TypeError,UnicodeError):
        print("MySpace foreign focus diagnostic unavailable",file=sys.stderr)
        return 1
    return 0

if __name__=="__main__":sys.exit(main())
