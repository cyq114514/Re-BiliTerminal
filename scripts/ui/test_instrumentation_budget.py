"""Host-only controls of the original-byte, one-child tail supervisor."""
import importlib.util
import io
import json
import os
from pathlib import Path
import signal
import subprocess
import sys
import tempfile
import time
import unittest

HERE=Path(__file__).resolve().parent
spec=importlib.util.spec_from_file_location("instrumentation_budget",HERE/"instrumentation-budget.py")
budget=importlib.util.module_from_spec(spec)
spec.loader.exec_module(budget)
RESOURCE,ROTATION=budget.RESOURCE,budget.ROTATION
OTHERS=[f"com.RobinNotBad.BiliClient.ui.TestFixture#m{i}" for i in range(97)]
METHODS={RESOURCE,ROTATION,*OTHERS}


def block(name,index,count,code):
    cls,method=name.split("#")
    # AndroidJUnitRunner's actual -r status fields. Stream/stack contents are
    # opaque and receipt-only blocks do not count as test progress.
    return (f"INSTRUMENTATION_STATUS: class={cls}\r\n"
            f"INSTRUMENTATION_STATUS: current={index}\r\n"
            "INSTRUMENTATION_STATUS: id=AndroidJUnitRunner\r\n"
            f"INSTRUMENTATION_STATUS: numtests={count}\r\n"
            "INSTRUMENTATION_STATUS: stream=\r\n"
            f"INSTRUMENTATION_STATUS: test={method}\r\n"
            f"INSTRUMENTATION_STATUS_CODE: {code}\r\n").encode("ascii")


def progress_prefix(methods=METHODS):
    other=sorted(methods-{RESOURCE,ROTATION})
    # Exactly three not-started methods after the active resource method.
    before=[ROTATION,*other[:-3]]
    assert len(before)==len(methods)-4
    chunks=[]
    for pos,name in enumerate(before,1):
        chunks += [block(name,pos,len(methods),1),block(name,pos,len(methods),-4 if name==ROTATION else 0)]
    chunks += [b"INSTRUMENTATION_STATUS: stream=synthetic fixed receipt\r\nINSTRUMENTATION_STATUS_CODE: 0\r\n",
               b"INSTRUMENTATION_STATUS: stream=synthetic progress receipt\r\nINSTRUMENTATION_STATUS_CODE: 2\r\n",
               b"INSTRUMENTATION_STATUS: hiwear_boundary=v1 synthetic\r\nINSTRUMENTATION_STATUS_CODE: 2\r\n",
               block(RESOURCE,len(before)+1,len(methods),1)]
    return b"".join(chunks),other[-3:]


def suffix(methods,remaining):
    pos=len(methods)-3
    chunks=[block(RESOURCE,pos,len(methods),0)]
    for pos,name in enumerate(remaining,pos+1):
        chunks += [block(name,pos,len(methods),1),block(name,pos,len(methods),0)]
    return b"".join(chunks)+b"INSTRUMENTATION_CODE: -1\r\n"


class Inventory(unittest.TestCase):
    def test_direct_source_and_opaque_literals(self):
        cls="com.RobinNotBad.BiliClient.ui.Example"
        source=r'''package com.RobinNotBad.BiliClient.ui;
import org.junit.Test;
/* @Test public void fake() {} */
@RunWith(AndroidJUnit4.class)
public class Example {
    @Test(timeout = 150_000) public void first() throws Exception {
        String ignored="@Test public void invented(){}";
        char brace='}';
    }
    // @Test public void secondFake(){}
    @Test public void second() {}
}'''
        self.assertEqual(budget.direct_tests(source,cls),{cls+"#first",cls+"#second"})
        for old,new in (
            ("public class Example {","public class Example extends Other {"),
            ("AndroidJUnit4.class","Parameterized.class"),
            ("@Test public void second() {}","class Nested { @Test public void second() {} }"),
            ("@Test public void second() {}","@Ignore @Test public void second() {}"),
            ("@Test public void second() {}","@Test public void first() {}"),
            ("@Test public void second() {}","@Test public void second(int x) {}"),
            ("@Test public void second() {}","@Test(expected = Exception.class) public void second() {}"),
            ('String ignored=',r'String \u0069gnored='),
            ("@Test public void second() {}","@Test public void second() {"),
        ):
            with self.subTest(new=new):
                with self.assertRaises(budget.Ineligible):
                    budget.direct_tests(source.replace(old,new),cls)

    def test_exact_live_class_inventory_and_device_route(self):
        with tempfile.TemporaryDirectory() as d:
            root=Path(d)
            cls=[x.split("#")[0] for x in (RESOURCE,ROTATION)]
            for name in (RESOURCE,ROTATION):
                c,m=name.split("#");package,simple=c.rsplit(".",1)
                p=root/"app/src/androidTest/java"/Path(*c.split(".")).with_suffix(".java")
                p.parent.mkdir(parents=True,exist_ok=True)
                p.write_text(f"package {package}; @RunWith(AndroidJUnit4.class) public class {simple} {{ @Test public void {m}(){{}} }}")
            manifest=root/"contract.json"
            manifest.write_text(json.dumps({"version":1,"required_methods":[RESOURCE],"allowed_skips":{ROTATION:"watch"}}))
            env=dict(GITHUB_ACTIONS="true",RUNNER_ENVIRONMENT="github-hosted",GITHUB_EVENT_NAME="pull_request",
                     UI_DEVICE_ID="round-watch",UI_API="30",UI_TARGET="android-wear",UI_ARCH="x86",
                     UI_PROFILE="wearos_small_round",UI_ROUND="1",UI_SHAPE="round",CI_EXPECTED_API="30",
                     CI_EXPECTED_SERIAL="emulator-5554",ANDROID_SERIAL="emulator-5554",CI_UI_JOB_START_NS="1000000000")
            cmd=["adb","shell","am","instrument","-w","-r"]
            for k,v in {"class":",".join(cls),"p2_fixture":"1","clannadRecord":"round-watch","hiwearFixtureIme":"hosted-wear-30",
                        "shape":"round","downloadDashFixture":"true","listener":"com.RobinNotBad.BiliClient.ui.UiReportListener"}.items():
                cmd+=["-e",k,v]
            cmd+=[budget.APP+".test/androidx.test.runner.AndroidJUnitRunner"]
            inv,stamp=budget.qualify(root,cmd,manifest,env,2_000_000_000)
            self.assertEqual(inv,{RESOURCE,ROTATION});self.assertEqual(stamp,1)
            # The source-derived count can grow, with no hard-coded count.
            q=root/"app/src/androidTest/java"/Path(*cls[0].split(".")).with_suffix(".java")
            q.write_text(q.read_text()[:-2]+" @Test public void additional(){} }")
            self.assertEqual(len(budget.qualify(root,cmd,manifest,env,2_000_000_000)[0]),3)
            for key,value in (("UI_API","29"),("GITHUB_EVENT_NAME","push"),("UI_ROUND","0"),
                              ("UI_DEVICE_ID","square-watch"),("CI_EXPECTED_SERIAL","emulator-5556"),
                              ("CI_UI_JOB_START_NS","3000000000")):
                with self.subTest(key=key):
                    with self.assertRaises(budget.Ineligible):
                        budget.qualify(root,cmd,manifest,dict(env,**{key:value}),2_000_000_000)
            with self.assertRaises(budget.Ineligible):
                budget.qualify(root,cmd[:-1]+["-e","numShards","2",cmd[-1]],manifest,env,2_000_000_000)
            good=json.loads(manifest.read_text())
            for version in (True,1.0,"1",2):
                with self.subTest(version=version):
                    manifest.write_text(json.dumps(dict(good,version=version)))
                    with self.assertRaises(budget.Ineligible):
                        budget.qualify(root,cmd,manifest,env,2_000_000_000)


class StatusProtocol(unittest.TestCase):
    def prefix(self,at=1628.0):
        p=budget.Progress(METHODS)
        data,self.remaining=progress_prefix()
        # Split arbitrarily to exercise incremental boundaries.
        for i in range(0,len(data),71):p.feed(data[i:i+71],at)
        self.assertTrue(p.valid)
        self.assertEqual(len(p.completed),95)
        self.assertEqual(p.active[:2],(RESOURCE,96))
        return p

    def test_old_deadline_red_new_full_original_terminal(self):
        p=self.prefix()
        self.assertTrue(p.can_tail(1650))
        self.assertFalse(p.complete())  # Partial evidence never passes.
        p.feed(suffix(METHODS,self.remaining),1655)
        self.assertTrue(p.complete())
        self.assertEqual(p.completed,METHODS)
        self.assertEqual(p.skipped,{ROTATION})

    def test_progress_must_be_recent_and_exact_late_resource(self):
        p=self.prefix(1600)
        self.assertFalse(p.can_tail(1650))
        for key,code in ((b"stream",0),(b"stream",2),(b"hiwear_boundary",2)):
            p.feed(b"INSTRUMENTATION_STATUS: "+key+b"=not progress\nINSTRUMENTATION_STATUS_CODE: "+str(code).encode()+b"\n",1649)
            self.assertTrue(p.valid)
            self.assertFalse(p.can_tail(1650))
        p=self.prefix()
        p.feed(b"INSTRUMENTATION_STATUS: class=partial",1649)
        self.assertFalse(p.can_tail(1650))
        p=budget.Progress(METHODS);p.feed(block(RESOURCE,1,99,1),1640)
        self.assertFalse(p.can_tail(1650))

    def test_only_source_proven_classless_receipts_and_canonical_codes_can_qualify(self):
        pre,_=progress_prefix()
        invalid=(pre+b"INSTRUMENTATION_STATUS: unknown=ignored\nINSTRUMENTATION_STATUS_CODE: 2\n",
                 pre+b"INSTRUMENTATION_STATUS: stack=ignored\nINSTRUMENTATION_STATUS_CODE: 0\n",
                 pre+b"INSTRUMENTATION_STATUS: hiwear_boundary=ignored\nINSTRUMENTATION_STATUS_CODE: 0\n",
                 pre+b"INSTRUMENTATION_STATUS: hiwear_boundary=ignored\nINSTRUMENTATION_STATUS: stream=ignored\nINSTRUMENTATION_STATUS_CODE: 2\n",
                 pre+b"INSTRUMENTATION_STATUS_CODE: 2\n",
                 pre.replace(b"INSTRUMENTATION_STATUS_CODE: 1\r\n",b"INSTRUMENTATION_STATUS_CODE: 01\r\n",1),
                 pre.replace(b"INSTRUMENTATION_STATUS_CODE: -4\r\n",b"INSTRUMENTATION_STATUS_CODE: -04\r\n",1),
                 pre.replace(b"INSTRUMENTATION_STATUS_CODE: 0\r\n",b"INSTRUMENTATION_STATUS_CODE: -00\r\n",1))
        self.assertTrue(self.prefix().can_tail(1650))
        for i,raw in enumerate(invalid):
            with self.subTest(case=i):
                p=budget.Progress(METHODS);p.feed(raw,1628)
                self.assertFalse(p.valid)
                self.assertFalse(p.can_tail(1650))

    def test_wrong_count_duplicates_wrong_device_result_and_incomplete(self):
        p=self.prefix()
        filters=(block(RESOURCE,96,98,0),block(RESOURCE,97,99,0),
                 block(OTHERS[0],96,99,0),block(RESOURCE,96,99,1),
                 block(RESOURCE,96,99,-2),block(RESOURCE,96,99,-4),
                 b"INSTRUMENTATION_STATUS_CODE: 0\n",
                 b"INSTRUMENTATION_CODE: -1\n",
                 b"INSTRUMENTATION_STATUS: class=bad\nINSTRUMENTATION_STATUS: class=bad\n",
                 b"INSTRUMENTATION_STATUS_CODE: 99999\n")
        for raw in filters:
            q=self.prefix();q.feed(raw,1651)
            self.assertFalse(q.valid,raw)
            self.assertFalse(q.complete())
        q=self.prefix();q.feed(block(RESOURCE,96,99,0),1651)
        self.assertFalse(q.complete())
        # A duplicate/mismatched status after admission cannot pass.
        q.feed(block(ROTATION,97,99,1),1652)
        self.assertFalse(q.valid)
        q=self.prefix();q.feed(suffix(METHODS,self.remaining),1652)
        self.assertTrue(q.complete())
        q.feed(b"INSTRUMENTATION_CODE: -1\n",1653)
        self.assertFalse(q.complete())


class ShellRoute(unittest.TestCase):
    def test_exact_hosted_round_guard_preserves_all_other_original_routes(self):
        source=(HERE/"run-on-device.sh").read_text()
        start=source.index("INSTRUMENT_COMMAND=(adb shell am instrument -w -r")
        end=source.index('\nif [[ "$HIWEAR_WEAR_IME" == hosted-wear-30 ]]; then',start)
        setup=r'''set -eu
TEST_CSV=fixture; TEST_ARGS=(); TEST_PKG=fixture; INSTRUMENT_EXIT=0
timeout() { printf 'original %s\n' "$1"; return 7; }
python3() { printf 'qualified %s\n' "$2"; return 8; }
'''
        shell=setup+source[start:end]+"\nprintf '%s\\n' \"$INSTRUMENT_EXIT\""
        eligible=dict(METHOD_CONTRACT="contract.json",UI_DEVICE_ID="round-watch",UI_API="30",
                      WATCH_VISUAL_AUDIT="false",GITHUB_ACTIONS="true",RUNNER_ENVIRONMENT="github-hosted",
                      GITHUB_EVENT_NAME="pull_request")
        cases=[({},True),({"UI_DEVICE_ID":"square-watch"},False),({"UI_DEVICE_ID":"small-phone","UI_API":"26"},False),
               ({"UI_DEVICE_ID":"standard-phone","UI_API":"29"},False),({"UI_API":"28"},False),
               ({"METHOD_CONTRACT":None},False),({"METHOD_CONTRACT":""},False),
               ({"WATCH_VISUAL_AUDIT":None},False),({"WATCH_VISUAL_AUDIT":"true"},False),
               ({"GITHUB_EVENT_NAME":"push"},False),({"GITHUB_ACTIONS":"false"},False),
               ({"RUNNER_ENVIRONMENT":"self-hosted"},False)]
        with tempfile.TemporaryDirectory() as tmp:
            for overrides,expected in cases:
                with self.subTest(overrides=overrides):
                    env={**eligible,**overrides,"REPORT":tmp,"PATH":os.environ["PATH"]}
                    env={key:value for key,value in env.items() if value is not None}
                    proc=subprocess.run(["bash","-c",shell],env=env,capture_output=True,text=True,check=True)
                    self.assertEqual(proc.stdout,"8\n" if expected else "7\n")
                    self.assertEqual((Path(tmp)/"instrumentation.txt").read_text(),
                                     "qualified scripts/ui/instrumentation-budget.py\n" if expected else "original 1650\n")


class ChildSupervisor(unittest.TestCase):
    def command(self,prefix,delay,suffix_bytes,extra=""):
        source=("import os,sys,time,signal;"
                +extra+
                f"os.write(1,{prefix!r});time.sleep({delay});os.write(1,{suffix_bytes!r})")
        return [sys.executable,"-c",source]

    def run_case(self,cmd,**timing):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/"receipt.json";out=io.BytesIO()
            rc=budget.supervise(cmd,METHODS,timing.pop("job_start",time.monotonic()),p,
                                output=out,**timing)
            return rc,out.getvalue(),json.loads(p.read_text())

    def test_actual_child_old_timeout_new_tail_preserves_every_byte(self):
        # Use very small host-only test budgets; production constants are not
        # configurable by environment or command arguments.
        methods={RESOURCE,ROTATION,*OTHERS[:4]}
        pre,remaining=progress_prefix(methods);post=suffix(methods,remaining)
        cmd=self.command(pre,2.0,post)
        old=subprocess.run(["timeout","1.5",*cmd],capture_output=True,timeout=5)
        self.assertEqual(old.returncode,124)
        self.assertEqual(old.stdout,pre)
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/"receipt.json";out=io.BytesIO()
            rc=budget.supervise(cmd,methods,time.monotonic(),p,base=1.5,tail=2,
                                no_progress=3,job=30,reserve=2,output=out)
            self.assertEqual(rc,0)
            self.assertEqual(out.getvalue(),pre+post)
            self.assertEqual(json.loads(p.read_text())["state"],"TAIL_COMPLETE")

    def test_stalled_late_protocol_and_insufficient_job_reserve(self):
        pre,remaining=progress_prefix()
        cases=[
            self.command(pre,5,b""),
            self.command(pre,1.2,block(RESOURCE,96,98,0),""),
        ]
        for cmd in cases:
            rc,out,proof=self.run_case(cmd,base=.7,tail=1.5,no_progress=1.4,job=30,reserve=2)
            self.assertEqual(rc,124)
            self.assertTrue(out.startswith(pre))
            self.assertIn(proof["reason"],{"TAIL_LIMIT","TAIL_PROTOCOL","TAIL_NOT_QUALIFIED"})
        rc,out,proof=self.run_case(self.command(pre,2,b""),job_start=time.monotonic()-2,
                                   base=.7,tail=1.5,no_progress=2,job=4,reserve=1)
        self.assertEqual(rc,124)
        self.assertEqual(proof["reason"],"TAIL_NOT_QUALIFIED")
        # Before reserving bounded TERM/KILL/drain, this exact short valid
        # child could finish its tail, but the job could lose post-gate time.
        rc,out,proof=self.run_case(self.command(pre,1.2,suffix(METHODS,remaining)),
                                   job_start=time.monotonic()-1,base=.7,tail=1.5,
                                   no_progress=3,job=10,reserve=2)
        self.assertEqual(rc,124)
        self.assertEqual(proof["reason"],"TAIL_NOT_QUALIFIED")
        self.assertEqual(out,pre)

    def test_ordinary_exit_unchanged_even_without_tail_protocol(self):
        rc,out,proof=self.run_case([sys.executable,"-c","print('ordinary original bytes')"],
                                  base=3,tail=1,no_progress=1,job=30,reserve=2)
        self.assertEqual((rc,out),(0,b"ordinary original bytes\n"))
        self.assertEqual(proof["state"],"BASE_COMPLETE")
        rc,out,proof=self.run_case([sys.executable,"-c","import sys; print('original red');sys.exit(7)"],
                                  base=3,tail=1,no_progress=1,job=30,reserve=2)
        self.assertEqual((rc,out),(7,b"original red\n"))
        self.assertEqual(proof["reason"],"CHILD_NONZERO")

    def test_timeout_kills_term_ignoring_local_child(self):
        pre,_=progress_prefix()
        cmd=self.command(pre,30,b"","signal.signal(signal.SIGTERM,signal.SIG_IGN);")
        before=time.monotonic()
        rc,out,proof=self.run_case(cmd,base=.7,tail=.7,no_progress=1,job=30,reserve=2)
        self.assertEqual(rc,124)
        self.assertTrue(out.startswith(pre))
        self.assertLess(time.monotonic()-before,7)
        self.assertNotEqual(proof["reason"],"CLEANUP_UNVERIFIED")

    def test_forward_signal_to_single_child_group(self):
        with tempfile.TemporaryDirectory() as d:
            receipt=Path(d)/"receipt.json";pidfile=Path(d)/"pid"
            child=[sys.executable,"-c",f"import os,time,pathlib;pathlib.Path({str(pidfile)!r}).write_text(str(os.getpid()));print('ready',flush=True);time.sleep(30)"]
            source=(f"import runpy,time,pathlib; m=runpy.run_path({str(HERE/'instrumentation-budget.py')!r});"
                    f"raise SystemExit(m['supervise']({child!r},{METHODS!r},time.monotonic(),pathlib.Path({str(receipt)!r}),base=15,tail=1,no_progress=2,job=30,reserve=2))")
            proc=subprocess.Popen([sys.executable,"-c",source],stdout=subprocess.PIPE,stderr=subprocess.PIPE)
            try:
                self.assertEqual(proc.stdout.readline(),b"ready\n")
                pid=int(pidfile.read_text())
                proc.send_signal(signal.SIGTERM)
                proc.communicate(timeout=6)
                self.assertEqual(proc.returncode,128+signal.SIGTERM)
                with self.assertRaises(ProcessLookupError):os.kill(pid,0)
                self.assertEqual(json.loads(receipt.read_text())["reason"],"SIGNAL")
            finally:
                if proc.poll() is None:
                    proc.kill();proc.wait(timeout=5)


if __name__=="__main__":
    unittest.main()
