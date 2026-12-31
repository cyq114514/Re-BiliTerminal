#!/usr/bin/env python3
"""One hosted round instrumentation, with a fail-closed, progress-qualified tail.

The original stdout/stderr bytes and JUnit/fixture gates remain authoritative.
This process supervisor can only grant a short opportunity to finish; it never
turns a partial status stream into a successful original run.
"""
import argparse
import json
import os
from pathlib import Path
import re
import selectors
import signal
import subprocess
import sys
import time

BASE = 1650.0
TAIL = 90.0
NO_PROGRESS = 40.0
JOB = 2400.0
POST_RESERVE = 420.0
# Keep TERM (2s), KILL (2s), bounded pipe drain (1s), and polling
# overhead outside the protected post-gate interval.
CLEANUP_RESERVE = 6.0
MAX_REMAINING = 3
RESOURCE = "com.RobinNotBad.BiliClient.ui.PlayerResourceGrowthDeviceTest#repeatedPlayerOpenCloseResourceGrowth"
ROTATION = "com.RobinNotBad.BiliClient.ui.UiSmokeTest#rotationSmoke"
APP = "com.RobinNotBad.BiliClient.re.test"
CLASS = re.compile(r"com\.RobinNotBad\.BiliClient(?:\.[A-Za-z_$][A-Za-z0-9_$]*)+")
IDENT = re.compile(r"[A-Za-z_$][A-Za-z0-9_$]*")
# Tail only supports ordinary direct AndroidJUnit4 tests. Source uncertainty
# disables the tail, not any device test. Comments and literals cannot supply
# a class or annotated test declaration.
TOKEN = re.compile(r'\s+|//[^\r\n]*|/\*[\s\S]*?\*/|"(?:\\[^\r\n]|[^"\\\r\n])*"|'
                   r"'(?:\\[^\r\n]|[^'\\\r\n])+'|[A-Za-z_$][A-Za-z0-9_$]*|[0-9][0-9_]*|[^\s]")


class Ineligible(ValueError):
    """Unsupported source/route; use the original timeout exactly."""


def java_tokens(text):
    # Java Unicode escapes are translated before lexical analysis. Do not
    # pretend this small conservative inventory reader is a Java compiler.
    if re.search(r"\\u+[0-9a-fA-F]{4}", text) or '"""' in text:
        raise Ineligible("source-syntax")
    tokens = []
    end = 0
    for m in TOKEN.finditer(text):
        if m.start() != end:
            raise Ineligible("source-syntax")
        end = m.end()
        value = m.group()
        if value.isspace() or value.startswith(("//", "/*")):
            continue
        if value in ('"', "'") or (value == "/" and text[m.end():m.end()+1] == "*"):
            raise Ineligible("source-syntax")
        # A literal is opaque; no identifier, brace or annotation can be
        # introduced by its contents.
        tokens.append("<literal>" if value.startswith(('"', "'")) else value)
    if end != len(text):
        raise Ineligible("source-syntax")
    return tokens


def direct_tests(text, class_name):
    tokens = java_tokens(text)
    package, simple = class_name.rsplit(".", 1)
    expected_package = ["package", *package.replace(".", " . ").split(), ";"]
    if tokens[:len(expected_package)] != expected_package:
        raise Ineligible("source-package")
    # Explicitly disallow custom/parameterized runners, inherited tests and
    # ignored methods. The existing selected classes are public direct tests.
    runners = []
    classes = []
    depth = 0
    all_tests = 0
    methods = set()
    for i, item in enumerate(tokens):
        if item == "@" and tokens[i+1:i+2] == ["Ignore"]:
            raise Ineligible("source-ignore")
        if item == "@" and tokens[i+1:i+2] == ["RunWith"]:
            runners.append(tokens[i+2:i+7])
        if depth == 0 and item == "class":
            if tokens[i+1:i+3] == [simple, "{"] and tokens[i-1:i] in (["public"], ["final"]):
                classes.append(simple)
            elif tokens[i-1:i] != ["."]:
                raise Ineligible("source-class")
        if item == "@" and tokens[i+1:i+2] == ["Test"]:
            all_tests += 1
            if depth != 1:
                raise Ineligible("source-nested-test")
            j = i+2
            if tokens[j:j+1] == ["("]:
                if (tokens[j+1:j+3] != ["timeout","="] or
                        not re.fullmatch(r"[0-9][0-9_]*", tokens[j+3]) or tokens[j+4:j+5] != [")"]):
                    raise Ineligible("source-test-annotation")
                j += 5
            if tokens[j:j+2] != ["public","void"] or j+5 > len(tokens):
                raise Ineligible("source-test-declaration")
            name = tokens[j+2]
            if not IDENT.fullmatch(name) or tokens[j+3:j+5] != ["(",")"]:
                raise Ineligible("source-test-declaration")
            j += 5
            if tokens[j:j+1] == ["throws"]:
                j += 1
                while j < len(tokens) and (IDENT.fullmatch(tokens[j]) or tokens[j] in (".",",")):
                    j += 1
            if tokens[j:j+1] != ["{"] or name in methods:
                raise Ineligible("source-test-declaration")
            methods.add(name)
        if item == "{":
            depth += 1
        elif item == "}":
            depth -= 1
            if depth < 0:
                raise Ineligible("source-syntax")
    if (depth or classes != [simple] or not methods or all_tests != len(methods)
            or runners not in ([], [["(","AndroidJUnit4",".","class",")"]])):
        raise Ineligible("source-runner")
    return {class_name+"#"+name for name in methods}


def inventory(root, selected):
    if not selected or len(set(selected)) != len(selected):
        raise Ineligible("selected-classes")
    out = set()
    for name in selected:
        if not CLASS.fullmatch(name):
            raise Ineligible("selected-classes")
        path = root / "app/src/androidTest/java" / Path(*name.split(".")).with_suffix(".java")
        data = path.read_text(encoding="utf-8")
        methods = direct_tests(data,name)
        if out.intersection(methods):
            raise Ineligible("duplicate-source-method")
        out.update(methods)
    if RESOURCE not in out or ROTATION not in out:
        raise Ineligible("source-contract")
    return out


def qualify(root, command, contract, env, now_ns):
    # The shell caller independently pins the measured standard lane. Treat
    # any altered invocation, shard, annotation filter or uncertain clock as
    # ineligible rather than changing the original cutoff.
    if (env.get("GITHUB_ACTIONS")!="true" or env.get("RUNNER_ENVIRONMENT")!="github-hosted"
            or env.get("GITHUB_EVENT_NAME")!="pull_request" or env.get("UI_DEVICE_ID")!="round-watch"
            or env.get("UI_API")!="30" or env.get("UI_TARGET")!="android-wear"
            or env.get("UI_ARCH")!="x86" or env.get("UI_PROFILE")!="wearos_small_round"
            or env.get("UI_ROUND")!="1" or env.get("UI_SHAPE")!="round"
            or env.get("CI_EXPECTED_API")!="30" or env.get("CI_EXPECTED_SERIAL")!="emulator-5554"
            or env.get("ANDROID_SERIAL")!="emulator-5554"):
        raise Ineligible("device")
    stamp=env.get("CI_UI_JOB_START_NS","")
    if not re.fullmatch(r"[1-9][0-9]{0,19}",stamp):
        raise Ineligible("job-clock")
    job_start=int(stamp)
    if job_start>now_ns or now_ns-job_start >= JOB*1_000_000_000:
        raise Ineligible("job-clock")
    if command[:6]!=["adb","shell","am","instrument","-w","-r"]:
        raise Ineligible("command")
    args=command[6:]
    if not args or args[-1]!=APP+".test/androidx.test.runner.AndroidJUnitRunner":
        raise Ineligible("command")
    args=args[:-1]
    if len(args)%3:
        raise Ineligible("command")
    options={}
    for i in range(0,len(args),3):
        flag,key,value=args[i:i+3]
        if flag!="-e" or key in options:
            raise Ineligible("command")
        options[key]=value
    known={"class","p2_fixture","clannadRecord","hiwearFixtureIme","shape","downloadDashFixture","listener"}
    if (set(options)!=known or options["p2_fixture"]!="1" or options["clannadRecord"]!="round-watch"
            or options["hiwearFixtureIme"]!="hosted-wear-30" or options["shape"]!="round"
            or options["downloadDashFixture"]!="true"
            or options["listener"]!="com.RobinNotBad.BiliClient.ui.UiReportListener"):
        raise Ineligible("command")
    methods=inventory(root,options["class"].split(","))
    proof=json.loads(contract.read_text(encoding="utf-8"))
    if (set(proof)!={"version","required_methods","allowed_skips"} or type(proof["version"]) is not int or proof["version"]!=1
            or not isinstance(proof["required_methods"],list)
            or len(set(proof["required_methods"]))!=len(proof["required_methods"])
            or not set(proof["required_methods"])<=methods
            or not isinstance(proof["allowed_skips"],dict)
            or set(proof["allowed_skips"])!={ROTATION}
            or not isinstance(proof["allowed_skips"][ROTATION],str)
            or not proof["allowed_skips"][ROTATION].strip()):
        raise Ineligible("method-contract")
    return methods,job_start/1_000_000_000


class Progress:
    """Bounded original AndroidJUnitRunner status blocks; never a verdict."""
    KEYS={b"class",b"test",b"id",b"numtests",b"current",b"stream",b"stack"}
    CORE={b"class",b"test",b"id",b"numtests",b"current"}
    def __init__(self, methods):
        self.methods=frozenset(methods)
        self.buffer=bytearray()
        self.fields={}
        self.valid=True
        self.completed=set()
        self.skipped=set()
        self.active=None
        self.last_progress=None
        self.last_terminal=None
        self.finish=False

    def feed(self, chunk, now):
        if not self.valid:
            return
        self.buffer.extend(chunk)
        while self.valid:
            end=self.buffer.find(b"\n")
            if end<0:
                if len(self.buffer)>65536:self.valid=False
                return
            if end>65536:
                self.valid=False
                return
            row=bytes(self.buffer[:end]);del self.buffer[:end+1]
            if row.endswith(b"\r"):row=row[:-1]
            self.line(row,now)

    def line(self,row,now):
        field=re.fullmatch(rb"INSTRUMENTATION_STATUS: ([A-Za-z0-9_-]{1,48})=(.*)",row)
        if field:
            key,value=field.groups()
            if self.finish or key in self.fields or len(self.fields)>=16 or (key in self.CORE and len(value)>512):
                self.valid=False
            else:
                # Only runner identity fields are kept; fixture receipts (including
                # source-proven status 2 stream/hiwear_boundary) are opaque.
                self.fields[key]=value if key in self.CORE else b""
            return
        code=re.fullmatch(rb"INSTRUMENTATION_STATUS_CODE: (-?[0-9]{1,3})",row)
        if code:
            number=int(code[1])
            if code[1]!=str(number).encode("ascii"):
                self.valid=False
            else:self.status(number,now)
            return
        terminal=re.fullmatch(rb"INSTRUMENTATION_CODE: (-?[0-9]{1,3})",row)
        if terminal:
            if (self.finish or self.fields or terminal[1]!=b"-1" or self.active is not None
                    or self.completed!=self.methods or self.skipped!={ROTATION}):
                self.valid=False
            else:self.finish=True
            return
        if row.startswith((b"INSTRUMENTATION_STATUS:",b"INSTRUMENTATION_STATUS_CODE:",b"INSTRUMENTATION_CODE:")):
            self.valid=False

    def accepts_completion(self,code,name):
        return code==0 or code==-4 and name==ROTATION

    def status(self,code,now):
        f,self.fields=self.fields,{}
        if self.finish:
            self.valid=False;return
        if not self.CORE.intersection(f):
            # The selected fixtures originally send a single stream key (0/2),
            # or the HiWear red-only boundary key (2). These are report-only;
            # unknown, hybrid, missing or mis-coded blocks cannot qualify a tail.
            if (code,frozenset(f)) not in {(0,frozenset({b"stream"})),
                                           (2,frozenset({b"stream"})),
                                           (2,frozenset({b"hiwear_boundary"}))}:
                self.valid=False
            return
        if (not self.CORE<=f.keys() or b"stream" not in f or not f.keys()<=self.KEYS
                or f[b"id"]!=b"AndroidJUnitRunner" or (code in (0,1) and b"stack" in f)):
            self.valid=False;return
        if (not re.fullmatch(rb"[1-9][0-9]{0,3}",f[b"current"])
                or f[b"numtests"]!=str(len(self.methods)).encode("ascii")):
            self.valid=False;return
        try: name=(f[b"class"]+b"#"+f[b"test"]).decode("ascii")
        except UnicodeDecodeError:
            self.valid=False;return
        pos=int(f[b"current"])
        if name not in self.methods or pos!=len(self.completed)+1 or name in self.completed:
            self.valid=False;return
        if code==1 and self.active is None:
            self.active=(name,pos,now)
        elif self.accepts_completion(code,name) and self.active is not None and self.active[:2]==(name,pos):
            self.completed.add(name)
            if code==-4:self.skipped.add(name)
            self.active=None
            self.last_terminal=now
        else:
            self.valid=False;return
        self.last_progress=now

    def can_tail(self,now,limit=NO_PROGRESS):
        return (self.valid and not self.finish and self.active is not None
                and self.active[0]==RESOURCE and self.active[1]==len(self.completed)+1
                and 0<=len(self.methods)-self.active[1]<=MAX_REMAINING
                and self.skipped=={ROTATION}
                and self.last_terminal is not None and 0<=now-self.last_terminal<limit
                and 0<=now-self.active[2]<limit and not self.fields and not self.buffer)

    def complete(self):
        return self.valid and self.finish and not self.buffer and self.active is None and self.completed==self.methods


def write_receipt(path,state,reason,progress=None):
    data={"schema":1,"state":state,"reason":reason}
    if progress is not None:
        data.update(expected=len(progress.methods),completed=len(progress.completed),
                    active_index=progress.active[1] if progress.active else None)
    try:
        tmp=path.with_name(path.name+".tmp")
        tmp.write_text(json.dumps(data,sort_keys=True)+"\n",encoding="ascii")
        os.replace(tmp,path)
        return True
    except OSError:
        return False


def terminate(proc):
    # The selected adb client is an isolated process group: no orphan, no
    # replay, no manipulation of the guest or other runner processes.
    for sig,wait in ((signal.SIGTERM,2),(signal.SIGKILL,2)):
        try:os.killpg(proc.pid,sig)
        except ProcessLookupError:pass
        try:proc.wait(timeout=wait)
        except subprocess.TimeoutExpired:continue
        try:os.killpg(proc.pid,0)
        except ProcessLookupError:return True
    return False


def supervise(command,methods,job_start,receipt,*,base=BASE,tail=TAIL,
              no_progress=NO_PROGRESS,job=JOB,reserve=POST_RESERVE,clock=time.monotonic,
              output=None):
    output=sys.stdout.buffer if output is None else output
    if not write_receipt(receipt,"BASE","START"):return 125
    progress=Progress(methods)
    start=clock();base_end=start+base
    hard_end=base_end+tail
    admitted=False;reason="BASE_TIMEOUT";cancelled=0;red=False
    def interrupt(sig,frame):
        nonlocal cancelled
        cancelled=sig
    def admit(now,proc):
        nonlocal admitted,reason
        if (proc.poll() is not None or not progress.can_tail(now,no_progress)
                or hard_end+CLEANUP_RESERVE>job_start+job-reserve or now>=hard_end):
            reason="TAIL_NOT_QUALIFIED";return False
        if not write_receipt(receipt,"TAIL","RECENT_EXACT_RESOURCE_PROGRESS",progress):
            reason="RECEIPT_UNAVAILABLE";return False
        admitted=True
        return True
    def tail_valid(now):
        nonlocal reason
        if (not progress.valid or now>=hard_end or progress.last_progress is None
                or (not progress.finish and now-progress.last_progress>=no_progress)):
            reason="TAIL_PROTOCOL" if not progress.valid else "TAIL_LIMIT"
            return False
        return True
    old={sig:signal.signal(sig,interrupt) for sig in (signal.SIGINT,signal.SIGTERM,signal.SIGHUP)}
    try:
        try:proc=subprocess.Popen(command,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,start_new_session=True)
        except FileNotFoundError:
            write_receipt(receipt,"STOP","COMMAND_NOT_FOUND");return 127
        except OSError:
            write_receipt(receipt,"STOP","COMMAND_ERROR");return 126
        with proc.stdout as pipe, selectors.DefaultSelector() as sel:
            sel.register(pipe,selectors.EVENT_READ);eof=False
            try:
                while True:
                    now=clock();rc=proc.poll()
                    if cancelled:
                        reason="SIGNAL";red=True;break
                    # Qualify on previously received original progress; neither
                    # late bytes nor a late child exit may rescue the cutoff.
                    if not admitted and now>=base_end and not admit(now,proc):
                        red=True;break
                    if admitted and not tail_valid(now):
                        red=True;break
                    if rc is not None and eof:
                        if rc!=0:
                            write_receipt(receipt,"STOP","CHILD_NONZERO",progress)
                            return rc if rc>0 else 128-rc
                        if admitted and not progress.complete():
                            write_receipt(receipt,"STOP","TAIL_INCOMPLETE",progress);return 124
                        if admitted and not write_receipt(receipt,"TAIL_COMPLETE","ORIGINAL_RUNNER_COMPLETE",progress):return 124
                        if not admitted:write_receipt(receipt,"BASE_COMPLETE","CHILD_ZERO",progress)
                        return 0
                    deadline=hard_end if admitted else base_end
                    if admitted and not progress.finish:
                        deadline=min(deadline,progress.last_progress+no_progress)
                    wait=max(0.0,min(.2,deadline-clock()))
                    for _key,_mask in sel.select(wait):
                        chunk=os.read(pipe.fileno(),65536)
                        stamp=clock()
                        if not chunk:
                            sel.unregister(pipe);eof=True;continue
                        output.write(chunk);output.flush()
                        # If a read straddled the base cutoff, decide admission
                        # on the old state BEFORE interpreting the new chunk.
                        if not admitted and stamp>=base_end and not admit(stamp,proc):
                            red=True;break
                        if admitted and not tail_valid(stamp):
                            red=True;break
                        progress.feed(chunk,stamp)
                    if red:break
            except OSError:
                reason="SUPERVISOR_IO";red=True
            finally:
                if red or proc.poll() is None:
                    if not terminate(proc):reason="CLEANUP_UNVERIFIED"
                # Preserve already emitted pipe bytes after the bounded kill;
                # do not interpret them as newly qualified progress.
                if not eof:
                    os.set_blocking(pipe.fileno(),False)
                    end=time.monotonic()+1
                    while time.monotonic()<end:
                        try:chunk=os.read(pipe.fileno(),65536)
                        except OSError:break
                        if not chunk:break
                        try:output.write(chunk);output.flush()
                        except OSError:reason="SUPERVISOR_IO";break
        write_receipt(receipt,"STOP",reason,progress)
        return 128+cancelled if cancelled else 124
    finally:
        for sig,h in old.items():signal.signal(sig,h)


def main():
    parser=argparse.ArgumentParser()
    parser.add_argument("--contract",type=Path,required=True)
    parser.add_argument("--receipt",type=Path,required=True)
    parser.add_argument("command",nargs=argparse.REMAINDER)
    a=parser.parse_args()
    command=a.command[1:] if a.command[:1]==["--"] else a.command
    if not command:return 125
    try:
        methods,job_start=qualify(Path(__file__).resolve().parents[2],command,a.contract,os.environ,time.monotonic_ns())
    except (OSError,ValueError,IndexError,UnicodeError,TypeError):
        write_receipt(a.receipt,"BASE_ONLY","INELIGIBLE_SOURCE_OR_ROUTE")
        os.execvp("timeout",["timeout",str(int(BASE)),*command])
    if not write_receipt(a.receipt,"BASE","START"):
        os.execvp("timeout",["timeout",str(int(BASE)),*command])
    return supervise(command,methods,job_start,a.receipt)


if __name__=="__main__":
    raise SystemExit(main())
