"""Exact baseline/fatal-exit guard for the separate API30 HiWear CI IME.

The device contract normally selects and restores per test. This host guard
does not select anything. A hard instrumentation failure may bypass finally;
only recover the exact verified prior settings on this same disposable AVD.
Even successful fallback is RED, never a replacement for real test evidence.
"""
import json
import os
from pathlib import Path
import re
import shlex
import stat
import sys
import tempfile
import time

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "legacy-resources"))
from wear_ime import adb, package, require, snapshot, validate_snapshot

TARGET = "com.RobinNotBad.BiliClient.re.test"
TEST = TARGET + ".test"
FIXTURE = TEST + "/com.RobinNotBad.BiliClient.hiwear.HiwearFixtureImeService"
ROTARY = TEST + "/com.RobinNotBad.BiliClient.ui.RotaryFixtureImeService"
STOCK = {"com.google.android.inputmethod.latin", "com.android.inputmethod.latin",
         "com.google.android.apps.handwriting.ime"}

MAX_BASELINE=32768
BASELINE_KEYS={"schema","route","binding","original","originalHidden","state","observed","observedHidden","restored","restoredHidden"}

def guest(call=adb):
    serial=call("get-serialno")
    pinned=os.environ.get("HIWEAR_IME_PIN")
    profile=os.environ.get("UI_DEVICE_ID")
    sha=os.environ.get("GITHUB_SHA","")
    run=os.environ.get("GITHUB_RUN_ID","")
    attempt=os.environ.get("GITHUB_RUN_ATTEMPT","")
    workflow=os.environ.get("GITHUB_WORKFLOW_REF","")
    avd=os.environ.get("UI_AVD")
    expected={"round-watch":("wearos_small_round","1"),"square-watch":("wearos_square","0")}
    workflow_ok=(workflow.startswith("cyq114514/Re-BiliTerminal/.github/workflows/ci.yml@")
                 and bool(workflow.partition("@")[2]))
    if workflow.startswith("cyq114514/Re-BiliTerminal/.github/workflows/diag-hiwear-isolation-main.yml@"):
        from hiwear_isolation_diag import round_context
        round_context(os.environ)
        workflow_ok=profile=="round-watch" and serial=="emulator-5554"
    require(os.environ.get("GITHUB_ACTIONS") == "true" and os.environ.get("RUNNER_ENVIRONMENT") == "github-hosted"
            and os.environ.get("GITHUB_REPOSITORY")=="cyq114514/Re-BiliTerminal"
            and os.environ.get("UI_API") == "30" and profile in expected
            and os.environ.get("UI_TARGET")=="android-wear" and os.environ.get("UI_ARCH")=="x86"
            and (os.environ.get("UI_PROFILE"),os.environ.get("UI_ROUND"))==expected[profile]
            and avd==profile and workflow_ok
            and os.environ.get("UI_PKG", TARGET) == TARGET
            and serial in {"emulator-5554", "emulator-5556"} and pinned==serial
            and os.environ.get("ANDROID_SERIAL")==serial
            and re.fullmatch(r"[0-9a-f]{40}",sha) and sha!="0"*40 and re.fullmatch(r"[1-9][0-9]{0,19}",run)
            and re.fullmatch(r"[1-9][0-9]{0,9}",attempt)
            and call("shell", "getprop", "ro.build.version.sdk") == "30"
            and "watch" in call("shell","getprop","ro.build.characteristics").split(",")
            and call("emu","avd","name").splitlines()==[avd,"OK"]
            and (call("shell", "getprop", "ro.kernel.qemu") == "1" or
                 call("shell", "getprop", "ro.boot.qemu") == "1"),
            "HiWear fixture IME host guard requires exact pinned hosted run/API30 Wear AVD")
    return {"serial":serial,"api":"30","profile":profile,"avd":avd,"deviceProfile":expected[profile][0],
            "nativeRound":expected[profile][1],"workflow":workflow,"sha":sha,"run":run,"attempt":attempt}

def unique_object(pairs):
    obj={}
    for key,value in pairs:
        require(key not in obj,"duplicate baseline JSON key")
        obj[key]=value
    return obj

def ordinary_parent(path):
    require(path.is_absolute() and path.parent.is_dir() and path.parent==path.parent.resolve(),
            "baseline path must have an ordinary canonical parent")

def owned_regular(info):
    return (stat.S_ISREG(info.st_mode) and info.st_uid==os.getuid() and info.st_nlink==1
            and 0<info.st_size<=MAX_BASELINE)

def reject_json_constant(value):
    raise ValueError("non-finite baseline JSON constant")

def read_baseline(path):
    ordinary_parent(path)
    before=path.lstat()
    require(owned_regular(before),"ordinary owned bounded baseline required")
    fd=os.open(path,os.O_RDONLY|os.O_NOFOLLOW|os.O_NONBLOCK|os.O_CLOEXEC)
    with os.fdopen(fd,"rb") as stream:
        info=os.fstat(stream.fileno())
        require(owned_regular(info) and (before.st_dev,before.st_ino)==(info.st_dev,info.st_ino),
                "ordinary exact baseline file required")
        raw=stream.read(MAX_BASELINE+1)
        require(len(raw)==info.st_size and len(raw)<=MAX_BASELINE,"baseline file changed/oversize")
    return json.loads(raw.decode("utf-8"),object_pairs_hook=unique_object,parse_constant=reject_json_constant)

def write_state(path,state,initial=False):
    ordinary_parent(path)
    data=(json.dumps(state,sort_keys=True,indent=2)+"\n").encode("utf-8")
    require(0<len(data)<=MAX_BASELINE,"baseline diagnostic bound")
    if initial:
        fd=os.open(path,os.O_WRONLY|os.O_CREAT|os.O_EXCL|os.O_NOFOLLOW|os.O_CLOEXEC,0o600)
        with os.fdopen(fd,"wb") as out:out.write(data)
        return
    # Never follow a symlink or replace an unverified nonregular target.
    info=path.lstat()
    require(owned_regular(info),"ordinary baseline for atomic update")
    fd,name=tempfile.mkstemp(prefix=".hiwear-ime-state-",dir=path.parent)
    try:
        with os.fdopen(fd,"wb") as out:out.write(data)
        os.replace(name,path)
    finally:
        if os.path.exists(name):os.unlink(name)

def hidden(call):
    values = set(re.findall(r"(?<![A-Za-z0-9_])mInputShown=(true|false)(?![A-Za-z0-9_])",
                            call("shell", "dumpsys", "input_method")))
    return {"false": True, "true": False}.get(next(iter(values))) if len(values)==1 else None

FIXTURES={FIXTURE,ROTARY}
# Allow a second stable read when registration first appears at sample three.
# The 12-second deadline and all identity checks still apply.
REGISTRATION_LIMIT=6

def baseline_inventory(prior,require_registered=True):
    validate_snapshot(prior)
    installed=set(prior["installed"])
    require((not require_registered or FIXTURES<=installed)
            and package(prior["default"]) in STOCK and prior["default"] in prior["enabled"]
            and prior["test_packages"]==sorted([TARGET,TEST]) and TEST not in prior["system_packages"]
            and all(c in FIXTURES or package(c) in prior["system_packages"] for c in installed),
            "unexpected original stock/fixture IME service inventory")

def baseline_valid(prior):
    baseline_inventory(prior,True)

def parse_package_services(raw):
    # API30 PackageManagerShellCommand prints a numbered ResolveInfo list.
    # Parse only the two exact ServiceInfo sections, not ApplicationInfo or
    # raw dump text. Unexpected/unknown format is a failed witness.
    require(len(raw)<=65536,"bounded exact ServiceInfo query")
    lines=raw.splitlines()
    require(lines and lines[0].strip()=="2 services found:","two actual services required")
    sections=re.split(r"(?m)^\s*Service #([0-9]+):\s*$",raw)
    require(len(sections)==5 and sections[1]=="0" and sections[3]=="1",
            "exact numbered ServiceInfo sections")
    result={}
    for section in (sections[2],sections[4]):
        blocks=re.split(r"(?m)^\s*ServiceInfo:\s*$",section)
        require(len(blocks)==2,"one ServiceInfo per resolved service")
        body=re.split(r"(?m)^\s*ApplicationInfo:\s*$",blocks[1],maxsplit=1)[0]
        def value(key):
            found=re.findall(r"(?<!\S)"+key+r"=(\S+)",body)
            require(len(found)==1,"missing or repeated fixed ServiceInfo field")
            return found[0]
        component=value("packageName")+"/"+value("name")
        require(component in FIXTURES and component not in result,"unexpected or duplicate fixture service")
        entry={"enabled":value("enabled")=="true","exported":value("exported")=="true",
               "binding":value("permission")=="android.permission.BIND_INPUT_METHOD"}
        require(all(entry.values()),"fixture ServiceInfo is disabled/not exported/wrong binding")
        result[component]=entry
    require(set(result)==FIXTURES,"both exact fixture components required")
    return result

def package_services(call):
    # Pure PackageManager query of only our installed androidTest APK; no
    # starting, enabling, authorizing, or touching any keyboard or account.
    intent=("-a","android.view.InputMethod","-p",TEST)
    components=call("shell","cmd","package","query-services","--components","--user","current",*intent).splitlines()
    require(len(components)==2 and set(components)==FIXTURES,
            "both actual fixture services not resolvable via PackageManager")
    return parse_package_services(call("shell","cmd","package","query-services","--user","current",*intent))

def unchanged_registration(initial,now,shown):
    baseline_inventory(now,False)
    # Only newly registered previously missing TEST components may appear.
    # No changes in stock selection, subtype, enabled services, package set,
    # actual hidden window state or system/foreign IME inventory.
    return (shown is True and set(initial["installed"])<=set(now["installed"])<=set(initial["installed"])|FIXTURES
            and all(initial[k]==now[k] for k in ("default","enabled","enabled_setting","subtype","system_packages","test_packages"))
            and not FIXTURES.intersection(now["enabled"]))

def registered_baseline(path,binding,initial,initial_hidden,call, phase=lambda _:None):
    phase("prepare-inventory")
    baseline_inventory(initial,False)
    if FIXTURES<=set(initial["installed"]):
        return initial,initial_hidden
    # Preserve first real missing inventory and exact guest/run identity even
    # when a later bounded read-only registration observation succeeds.
    reg=path.with_name("hiwear-ime-registration.json")
    state={"schema":1,"binding":binding,"initial":initial,"initialHidden":initial_hidden,
           "packageServices":None,"attempts":[],"finalPackageServices":None,"state":"missing-registration"}
    phase("registration-record")
    write_state(reg,state,initial=True)
    try:
        phase("registration-initial-state")
        require(initial_hidden is True and not FIXTURES.intersection(initial["enabled"]),
                "initial stock keyboard must remain actually hidden and fixtures disabled")
        started=time.monotonic();previous=None
        observed_installed=set(initial["installed"])
        phase("registration-identity")
        require(binding==guest(call),"guest changed before exact PM query")
        phase("registration-service-query")
        state["packageServices"]=package_services(call);write_state(reg,state)
        phase("registration-identity")
        require(binding==guest(call),"guest changed after exact PM query")
        for attempt in range(1,REGISTRATION_LIMIT+1):
            phase("registration-deadline")
            require(time.monotonic()-started<=12,"bounded fixture registration observation exhausted")
            time.sleep(.6)
            phase("registration-identity")
            require(binding==guest(call),"guest changed before registration snapshot")
            phase("registration-snapshot")
            now=snapshot(call);shown=hidden(call)
            phase("registration-identity")
            require(binding==guest(call),"guest changed after registration snapshot")
            phase("registration-inventory")
            state["attempts"].append({"attempt":attempt,"inventory":now,"hidden":shown})
            write_state(reg,state)
            require(unchanged_registration(initial,now,shown) and observed_installed<=set(now["installed"]),
                    "registration changed original stock/guest inventory or removed a newly registered service")
            observed_installed=set(now["installed"])
            phase("registration-deadline")
            require(time.monotonic()-started<=12,"bounded fixture registration observation exhausted")
            if FIXTURES<=set(now["installed"]):
                baseline_valid(now)
                if previous==now:
                    phase("registration-final-service-query")
                    state["finalPackageServices"]=package_services(call)
                    phase("registration-final-state")
                    require(binding==guest(call) and state["finalPackageServices"]==state["packageServices"]
                            and snapshot(call)==now and hidden(call) is True,
                            "final exact registration/stock/hidden state changed")
                    require(binding==guest(call),"guest changed before accepting registered baseline")
                    require(time.monotonic()-started<=12,"bounded fixture registration observation exhausted")
                    state["state"]="registered-stable";write_state(reg,state)
                    return now,shown
                previous=now
            else:
                previous=None
        phase("registration-not-stable")
        raise ValueError("both fixture IMEs not stably registered")
    except Exception as failure:
        # Never log raw PM payload or allow registration failure to become a
        # selected/restored baseline. Existing actual test remains NOT_RUN.
        state["state"]="failed";state["failureKind"]=type(failure).__name__;write_state(reg,state)
        raise

def enabled_entries(state):
    return {entry.split(";",1)[0]:entry for entry in state["enabled_setting"].split(":")}

def allowed(prior,now):
    baseline_valid(prior);validate_snapshot(now)
    old=enabled_entries(prior);current=enabled_entries(now)
    return (now["installed"]==prior["installed"] and now["system_packages"]==prior["system_packages"]
            and now["test_packages"]==prior["test_packages"]
            and set(prior["enabled"]) <= set(now["enabled"]) <= set(prior["enabled"])|{FIXTURE}
            and now["default"] in (prior["default"],FIXTURE)
            and all(current.get(c)==entry for c,entry in old.items() if c!=FIXTURE))

def prepare(path,call=adb,phase=lambda _:None):
    phase("prepare-guest")
    binding=guest(call)
    phase("prepare-snapshot")
    initial=snapshot(call)
    phase("prepare-hidden")
    initial_hidden=hidden(call)
    phase("prepare-identity")
    require(binding==guest(call),"guest changed during original read-only inventory")
    prior,prior_hidden=registered_baseline(path,binding,initial,initial_hidden,call,phase)
    state={"schema":2,"route":"hosted-wear-30","binding":binding,"original":prior,"originalHidden":prior_hidden,
           "state":"baseline","observed":None,"observedHidden":None,"restored":None,"restoredHidden":None}
    phase("prepare-identity")
    require(binding==guest(call),"actual original AVD/run identity changed during baseline")
    phase("prepare-record")
    write_state(path,state,initial=True)
    phase("prepare-inventory")
    baseline_valid(prior)
    phase("prepare-hidden")
    require(state["originalHidden"] is True,"actual original disposable IME show state is not proven hidden")
    print("HiWear fixture IME host baseline verified (no selection/mutation)")

def finish(path,instrumentation_exit,call=adb,phase=lambda _:None):
    phase("finish-guest")
    binding=guest(call)
    phase("finish-binding")
    state=read_baseline(path)
    require(type(state) is dict and set(state)==BASELINE_KEYS and type(state["schema"]) is int and state["schema"]==2
            and state["route"]=="hosted-wear-30" and state["binding"]==binding and state["state"]=="baseline"
            and state["originalHidden"] is True and all(state[k] is None for k in
                ("observed","observedHidden","restored","restoredHidden")),
            "invalid or stale/cross-device exact fixture host baseline")
    prior=state["original"];baseline_valid(prior)
    def same_guest():
        require(binding==guest(call),"pinned AVD/run identity changed; no unrelated mutation or acceptance")
    def mutate(*args):
        same_guest();call(*args)
    phase("finish-observation")
    now=snapshot(call);shown=hidden(call);same_guest()
    phase("finish-record")
    state.update(observed=now,observedHidden=shown,instrumentationExit=instrumentation_exit,state="observed")
    write_state(path,state)
    if now==prior:
        phase("finish-hidden")
        require(shown is True,"IME settings restored but actual original hidden state unknown/changed")
        same_guest()
        state.update(state="verified",restored=now,restoredHidden=shown);write_state(path,state)
        print("HiWear fixture IME actual host baseline unchanged/restored")
        return 0
    phase("finish-recovery-authorization")
    require(allowed(prior,now),"unexpected foreign IME state; refusing unrelated writes")
    phase("finish-recovery")
    state["state"]="recovering";write_state(path,state)
    if now["default"]!=prior["default"]:
        mutate("shell","ime","set",shlex.quote(prior["default"]))
    if FIXTURE not in prior["enabled"] and FIXTURE in now["enabled"]:
        mutate("shell","ime","disable",shlex.quote(FIXTURE))
    same_guest();after=snapshot(call)
    require(allowed(prior,after) and after["enabled"]==prior["enabled"] and after["default"]==prior["default"],
            "cleanup did not restore exact prior IME inventory/selection")
    if after["subtype"]!=prior["subtype"]:
        args=("delete","secure","selected_input_method_subtype") if prior["subtype"]=="null" else (
            "put","secure","selected_input_method_subtype",prior["subtype"])
        mutate("shell","settings",*args)
    phase("finish-recovery-verification")
    same_guest();after=snapshot(call);after_hidden=hidden(call);same_guest()
    state.update(state="fallback-red",restored=after,restoredHidden=after_hidden)
    write_state(path,state)
    require(after==prior and after_hidden is True,"fallback actual original settings/show state not exact")
    print("HiWear fixture IME host fallback restored state; original lane remains RED")
    return 2

def main(argv,phase=lambda _:None):
    require(len(argv) in (2,3),"expected prepare FILE or finish FILE INSTRUMENT_EXIT")
    action,path=argv[0],Path(argv[1])
    if action=="prepare" and len(argv)==2:
        prepare(path,phase=phase);return 0
    require(action=="finish" and len(argv)==3 and re.fullmatch(r"[0-9]{1,3}",argv[2]),"invalid host cleanup arguments")
    return finish(path,int(argv[2]),phase=phase)

# Fixed code-controlled locations, never exception/IME identifiers or dump text.
PHASES=frozenset({
    "arguments","prepare-guest","prepare-snapshot","prepare-hidden","prepare-identity",
    "prepare-inventory","prepare-record","registration-record","registration-initial-state",
    "registration-identity","registration-service-query","registration-deadline",
    "registration-snapshot","registration-inventory","registration-final-service-query",
    "registration-final-state","registration-not-stable","finish-guest","finish-binding",
    "finish-observation","finish-record","finish-hidden","finish-recovery-authorization",
    "finish-recovery","finish-recovery-verification",
})

def guarded_main(argv):
    observed="arguments"
    def phase(value):
        nonlocal observed
        observed=value if value in PHASES else "unknown"
    try:
        return main(argv,phase)
    except Exception:
        print("HiWear fixture IME host guard failed closed; "
              f"phase={observed}; see bounded baseline artifact",file=sys.stderr)
        return 2

if __name__=="__main__":
    sys.exit(guarded_main(sys.argv[1:]))
