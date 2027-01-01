"""Bounded red-only diagnostics for Android L's *bare* Process crashed result.

Do not publish raw logcat, register contents, exception messages, native addresses,
or tombstones. An owned crash marker is a clue, never a verdict or proof of cause.
"""
import hashlib
import json
import os
from pathlib import Path
import re
import selectors
import subprocess
import sys
import time

from evidence import hiwear_auto_failure_diagnostic
from hiwear_native import LIBS, STEPS

SERIAL = "emulator-5554"
APP = "com.RobinNotBad.BiliClient.re.test"
SUITES = ("hiwear-auto-square", "hiwear-auto-round")
LIMIT = 1024 * 1024
PID = r"[1-9][0-9]{0,6}"
HEX40 = r"[0-9a-f]{40}"
UNKNOWN = "UNKNOWN"


def bare_crash(result, suite):
    if suite not in SUITES or not isinstance(result, bytes):
        return False
    if hiwear_auto_failure_diagnostic(result, suite, "21") != (
            "auto-failure diagnostic=unavailable framing=lf results=1 terminal=canceled crash=1 statusError=0"):
        return False
    lines = result.replace(b"\r\n", b"\n").split(b"\n")
    return (lines[-1:] == [b""] and lines[-2] == b"INSTRUMENTATION_CODE: 0"
            and lines[-3] in (b"INSTRUMENTATION_RESULT: shortMsg=Process crashed.",
                              b"INSTRUMENTATION_RESULT: shortMsg=Process crashed"))


def classify(raw, suite):
    """Only a single ordered, same-PID checkpoint stream in the current guest."""
    empty = {"phase": UNKNOWN, "app_pid": None, "observation": UNKNOWN}
    if suite not in SUITES or len(raw) > LIMIT or not raw.endswith("\n"):
        return empty
    shape = suite.rsplit("-", 1)[-1]
    rows = raw.replace("\r\n", "\n").split("\n")
    step = re.compile(r"I/HiwearAutoStep *\( *("+PID+r")\): "+shape+r" ([a-z-]{1,24})")
    steps = [(i, *m.groups()) for i, line in enumerate(rows) if (m := step.fullmatch(line))]
    if any(re.match(r"I/HiwearAutoStep *\( *[0-9]+\): "+shape+r"\b", line) and not step.fullmatch(line) for line in rows):
        return empty
    if not steps or [s for _, _, s in steps] != STEPS[:len(steps)] or len({p for _,p,_ in steps}) != 1:
        return empty
    last, pid, phase = steps[-1]
    out = {"phase": phase, "app_pid": int(pid), "observation": UNKNOWN}
    debug = re.compile(r"[IF]/DEBUG *\( *("+PID+r")\): ([ -~]{1,1024})")
    debug_rows = [(i,*m.groups()) for i,line in enumerate(rows[steps[0][0]+1:],steps[0][0]+1)
                  if (m := debug.fullmatch(line))]
    heads = [i for i,(_,_,s) in enumerate(debug_rows) if s.lstrip().startswith("pid:")]
    runtime = re.compile(r"E/AndroidRuntime *\( *"+pid+r"\): ([ -~]{1,1024})")
    java = [(i,m[1]) for i,line in enumerate(rows[steps[0][0]+1:],steps[0][0]+1)
            if (m := runtime.fullmatch(line))]
    fatal = [(i,msg) for i,msg in java if msg.startswith("FATAL EXCEPTION: ")]
    processes = [(i,msg) for i,msg in java if msg.startswith("Process: ")]
    java_owned = (len(fatal) == 1 and len(processes) == 1 and last < fatal[0][0]
                  and processes[0][0] == fatal[0][0]+1
                  and processes[0][1] == "Process: "+APP+", PID: "+pid)
    # A Java fatal plus a debuggerd header is ambiguous; do not choose a cause.
    if java_owned and not heads:
        out.update(observation="JAVA_FATAL", thread=("main" if fatal[0][1] == "FATAL EXCEPTION: main" else "other"))
        return out
    if fatal or processes or len(heads) != 1:
        return out
    i = heads[0]
    row, logger, header = debug_rows[i]
    owner = re.fullmatch(r"pid: "+pid+r", tid: ("+PID+r"), name: ([ -~]{1,32}?) +>>> "+re.escape(APP)+r" <<<",header)
    if row <= last or not owner or any(p != logger for _,p,_ in debug_rows[i:]):
        return out
    tid, name = owner.groups()
    messages = [s for _,_,s in debug_rows[i+1:]]
    signal = re.fullmatch(r"signal (11 \(SIGSEGV\)|6 \(SIGABRT\)|7 \(SIGBUS\)|4 \(SIGILL\)|8 \(SIGFPE\)), code [ -~]{1,256}", messages[0]) if messages else None
    if not signal or debug_rows[i+1][0]!=row+1 or sum(s.startswith("signal ") for s in messages) != 1:
        return out
    roles = {"GCDaemon":"gc", "HeapTaskDaemon":"heap", "RenderThread":"render",
             "FinalizerDaemon":"finalizer", "ReferenceQueueD":"reference"}
    out.update(observation="NATIVE_SIGNAL", tid=int(tid), signal=signal[1].split("(")[1][:-1],
               thread="main" if tid == pid else roles.get(name, "other"))
    if messages.count("backtrace:") == 1:
        libs = []
        backtrace=messages.index("backtrace:")
        origin=debug_rows[i+1+backtrace][0]
        for n,line in enumerate(messages[backtrace+1:][:4]):
            if debug_rows[i+2+backtrace+n][0] != origin+1+n:
                break
            frame = re.fullmatch(r" +#0"+str(n)+r" +pc +[0-9a-f]{8} +/system/lib/(lib[A-Za-z0-9_]+)\.so(?: .*)?",line)
            if not frame:
                break
            libs.append(frame[1] if frame[1] in LIBS else "other")
        if libs:
            out["libs"] = libs
    return out


def binding(directory, env):
    """Reuse the prior verified pair and isolation receipts, including retry identity."""
    def require(ok):
        if not ok:
            raise ValueError
    def read(name):
        path = directory / name
        require(path.is_file() and not path.is_symlink() and path.stat().st_size <= 16384)
        return json.loads(path.read_bytes())
    require(env.get("GITHUB_ACTIONS") == "true" and env.get("RUNNER_ENVIRONMENT") == "github-hosted"
            and env.get("API") == "21" and env.get("ANDROID_SERIAL") == SERIAL)
    pair = read("handoff.json")
    subject_path = directory/"subject.json"
    require(subject_path.is_file() and not subject_path.is_symlink() and subject_path.stat().st_size <= 16384)
    subject = subject_path.read_bytes()
    data=json.loads(subject)
    preflight = read("emulator-preflight-emulator-5554-attempt1.json")
    run, attempt, sha = (env.get(k, "") for k in ("GITHUB_RUN_ID","GITHUB_RUN_ATTEMPT","GITHUB_SHA"))
    require(bool(re.fullmatch(PID + r"[0-9]{0,13}", run)) and bool(re.fullmatch(PID, attempt))
            and bool(re.fullmatch(HEX40, sha)))
    require(pair["repo"] == env.get("GITHUB_REPOSITORY") and pair["run"] == run
            and pair["device_attempt"] == attempt and pair["merge"] == sha
            and pair["subject_sha256"] == hashlib.sha256(subject).hexdigest() == env.get("PAIR_SUBJECT_SHA256")
            and bool(re.fullmatch(HEX40, pair["tree"]))
            and all(data[key]==pair[key] for key in ("repo","run","merge","tree","head","base","pr","apks"))
            and data["attempt"]==pair["producer_attempt"])
    require(preflight["serial"] == SERIAL and preflight["expected_api"] == preflight["observed_api"] == "21"
            and preflight["sha"] == sha and preflight["run"] == run and preflight["run_attempt"] == attempt
            and preflight["preflight"] == "READY_FOR_FENCE" and preflight["phase"] == "complete"
            and preflight["rc"] == 0 and preflight["preflight_only"] is True)
    isolation=directory/"isolation.txt"
    require(isolation.is_file() and not isolation.is_symlink() and isolation.stat().st_size<=16384
            and "Verified clean offline emulator (emulator-5554); loopback fixture port: 0" in isolation.read_text().splitlines())
    return {"run":run,"attempt":attempt,"merge":sha,"tree":pair["tree"],"subject_sha256":pair["subject_sha256"],
            "api":21,"serial":SERIAL}


def qemu_identity(pid):
    if not re.fullmatch(PID,pid):
        raise ValueError
    root = Path("/proc")/pid
    if not re.fullmatch(r"(?:qemu-system-(?:i386|x86_64)|emulator)(?:-headless)?", Path(os.readlink(root/"exe")).name):
        raise ValueError
    stat = (root/"stat").read_text().rsplit(")",1)[1].split()
    return {"pid":int(pid),"start_ticks":int(stat[19])}


def guest_identity():
    data = subprocess.check_output(["adb","-s",SERIAL,"shell","getprop ro.build.version.sdk; cat /proc/sys/kernel/random/boot_id"],
                                   stderr=subprocess.DEVNULL,timeout=3)
    rows = data.decode("ascii").replace("\r\n","\n").splitlines()
    if len(rows)!=2 or rows[0]!="21" or not re.fullmatch(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}",rows[1]):
        raise ValueError
    return hashlib.sha256(rows[1].encode("ascii")).hexdigest()


def logcat():
    """Exactly one private, size- and time-bounded read of the original guest."""
    args = ["adb","-s",SERIAL,"logcat","-b","main","-b","system","-b","crash","-d","-v","brief",
            "-s","HiwearAutoStep:I","DEBUG:I","AndroidRuntime:E","*:S"]
    deadline = time.monotonic()+5
    with subprocess.Popen(args,stdout=subprocess.PIPE,stderr=subprocess.DEVNULL) as child:
        try:
            with selectors.DefaultSelector() as selector:
                selector.register(child.stdout,selectors.EVENT_READ)
                buf=bytearray()
                while True:
                    left=deadline-time.monotonic()
                    if left<=0 or not selector.select(left):
                        raise subprocess.TimeoutExpired(args,5)
                    chunk=os.read(child.stdout.fileno(), min(65536,LIMIT+1-len(buf)))
                    if not chunk:
                        break
                    buf.extend(chunk)
                    if len(buf)>LIMIT:
                        raise ValueError
                if child.wait(timeout=max(0,deadline-time.monotonic()))!=0:
                    raise ValueError
                return bytes(buf)
        finally:
            if child.poll() is None:
                child.kill()
                child.wait()


def capture(path,suite,pid,env=None):
    if not path.is_file() or path.is_symlink() or path.stat().st_size>128*1024:
        return
    result=path.read_bytes()
    if not bare_crash(result,suite):
        return
    env = os.environ if env is None else env
    receipt=binding(path.parent,env)
    if path.name != suite+"-180.txt":
        raise ValueError
    host=qemu_identity(pid)
    boot=guest_identity()
    raw=logcat()
    if qemu_identity(pid)!=host or guest_identity()!=boot:
        raise ValueError
    receipt.update(schema=1,diagnostic_only=True,merge_authorized=False,suite=suite,scale=180,
                   runner_result="PROCESS_CRASHED",transcript_sha256=hashlib.sha256(result).hexdigest(),
                   host_qemu=host,guest_boot_sha256=boot,**classify(raw.decode("ascii","replace"),suite))
    with (path.parent/(suite+"-180-process-crash.json")).open("x",encoding="ascii") as out:
        json.dump(receipt,out,sort_keys=True)
        out.write("\n")


if __name__ == "__main__":
    try:
        capture(Path(sys.argv[1]),sys.argv[2],sys.argv[3])
    except (OSError,ValueError,KeyError,IndexError,TypeError,subprocess.SubprocessError):
        print("API21 process-crash diagnostic unavailable (original failure retained)",file=sys.stderr)
