"""Real host parser and bounded local command controls; no emulator or product verdict."""
import json
import re
from pathlib import Path
import subprocess
import sys
import tempfile
import time
import unittest
from unittest.mock import patch

import myspace_focus_diagnostic as d

ROOT=Path(__file__).resolve().parents[2]
UI=ROOT/"app/src/androidTest/java/com/RobinNotBad/BiliClient/ui"
SOURCE=(UI/"MySpaceGridAcceptance.java").read_text()
PROBE=(UI/"MySpaceFocusContrast.java").read_text()

def at(statement):
    line,=[i for i,l in enumerate(SOURCE.splitlines(),1) if l.strip()==statement]
    return line

def trace(scale="100"):
    return (
        "GRID ms=779 focus=false retry=true clickable=true banner=true\n"
        "GRID ms=3316 focus=false retry=true clickable=true banner=false\n"
        f"MYSPACE_FOREIGN_FOCUS schema=1 scale={scale} pid=4000 start=1000 fail=16873 sample=17000 "
        "bracket=STABLE root=ANDROID_SYSTEM rootId=1 am=ACORE_NAME_CRASHED amStable=true binding=UNKNOWN downstream=NOT_RUN\n"
        "MYSPACE_FOCUS_WITNESS sdk=19 failureAgeMs=15873 currentInstanceResumed=true activityFocus=false decorFocus=false targetFocus=false "
        "attached=true targetAttached=true shown=true targetShown=true finishing=false destroyed=false sameRoot=true sameTarget=true "
        "registryPresent=true registryFresh=true registryVisible=true registrySamePackage=false registryWindowId=1 capture=NOT_OWNED\n"
        "FAIL java.lang.AssertionError: offline retry/banner/focus did not settle after 15873 ms; lastRetry=true lastClickable=true lastFocus=false lastBanner=false\n"
        f"\tat {d.OWNER}.verify({d.CLASS}:"+str(at('throw new AssertionError("offline retry/banner/focus did not settle after "+age+" ms; lastRetry="'))+")\n"
        f"\tat {d.OWNER}.onStart({d.CLASS}:"+str(at("verify();"))+")\n"
        "\tat android.app.Instrumentation$InstrumentationThread.run(Instrumentation.java:1701)\n"
    )

def line(pid,tag,body,level="I"):
    return f"01-01 08:47:44.000 {pid} {pid} {level} {tag}: {body}\n"

START=line(4000,"MySpaceFocus","START pid=4000 scale=100 start=1000 when=1000")
FAIL=line(4000,"MySpaceFocus","FAIL pid=4000 scale=100 start=1000 when=16873")
FATAL=line(4001,"AndroidRuntime","FATAL EXCEPTION: main","E")
ERROR=line(4001,"AndroidRuntime","Process: android.process.acore, PID: 4001","E")
WINDOW="WINDOW MANAGER WINDOWS (dumpsys window windows)\n  mCurrentFocus=Window{abc u0 Application Error: android.process.acore}\n"
BOOT="12345678-1234-4321-9876-111111111111"

class MySpaceFocusDiagnosticTest(unittest.TestCase):
    def test_exact_failure_and_source_binding(self):
        for scale in ("100","150","180"):
            x=d.exact_failure(trace(scale),scale,SOURCE)
            self.assertTrue(x["matches_original_registry_id"])
        raw=trace()
        for bad in (raw.replace("focus=false","focus=true"),): # grid progress is not attribution
            self.assertEqual(d.exact_failure(bad,"100",SOURCE)["bracket"],"STABLE")
        witness=raw.splitlines()[2]
        for bad in (raw.replace(witness+"\n",""),raw+witness+"\n",raw+"PASS myspace API19 scale=100\n",
                    raw.replace("lastFocus=false","lastFocus=true"),raw.replace("lastBanner=false","lastBanner=true"),
                    raw.replace("registrySamePackage=false","registrySamePackage=true"),
                    raw.replace("capture=NOT_OWNED","capture=OWNED_FAILURE_DIAGNOSTIC"),
                    raw.replace("failureAgeMs=15873","failureAgeMs=15872"),
                    raw.replace("binding=UNKNOWN","binding=CONFIRMED"),raw.replace("amStable=true","amStable=false"),
                    raw.replace("rootId=1","rootId=-1"),raw.replace("sample=17000","sample=1000"),
                    raw.replace("MYSPACE_FOCUS_WITNESS","MYSPACE_FOCUS_WITNESS SECRET").replace("FAIL java.","OTHER java.")):
            with self.subTest(mutant=bad.splitlines()[2][:100]):
                with self.assertRaises(ValueError):d.exact_failure(bad,"100",SOURCE)
        with self.assertRaises(ValueError):d.exact_failure(raw,"150",SOURCE)
        with self.assertRaises(ValueError):d.exact_failure(raw,"100","\n"+SOURCE)
    def test_interval_and_focus_categories(self):
        x=d.exact_failure(trace(),"100",SOURCE)
        self.assertEqual(d.interval(START+FATAL+ERROR+FAIL,x),{"android.process.acore"})
        self.assertEqual(d.interval(FATAL+ERROR+START+FAIL,x),set())
        self.assertEqual(d.interval(START+ERROR+FAIL,x),set())
        self.assertEqual(d.interval(START+FATAL+ERROR.replace("PID: 4001","PID: 5001")+FAIL,x),set())
        for raw in (START+FAIL+FAIL,FAIL+START,START,START+FAIL.replace("scale=100","scale=180"),
                     START+FAIL.replace("pid=4000","pid=9999"),START+FAIL.replace("when=16873","when=16874"),
                     START+"MySpaceFocus SECRET\n"+FAIL):
            self.assertIsNone(d.interval(raw,x))
        self.assertEqual(d.post_focus(WINDOW),"ACORE_ERROR_DIALOG")
        self.assertEqual(d.post_focus(WINDOW.replace("android.process.acore","com.android.email")),"EMAIL_ERROR_DIALOG")
        self.assertEqual(d.post_focus(WINDOW.replace("android.process.acore","SECRET")),"OTHER_OR_UNKNOWN")
        self.assertEqual(d.post_focus(WINDOW+"  mCurrentFocus=null\n"),"UNKNOWN")
        self.assertEqual(d.post_focus(WINDOW+"Permission Denial\n"),"UNKNOWN")
        self.assertEqual(d.post_focus("  mCurrentFocus=Window{abc u0 Application Error: android.process.acore}\n"),"UNKNOWN")
    def test_actual_pure_guest_identity(self):
        body=PROBE.split("// BEGIN PURE MYSPACE CATEGORIES",1)[1].split("// END PURE MYSPACE CATEGORIES",1)[0]
        code=r'''
class MySpaceCategories {
    static final String PKG="com.RobinNotBad.BiliClient.re.test",UNKNOWN="UNKNOWN";
    static void need(boolean b){if(!b)throw new AssertionError();}
    public static void main(String[] args){
        need(rootCategory(PKG).equals("OWN"));need(rootCategory("android").equals("ANDROID_SYSTEM"));
        need(rootCategory("com.android.systemui").equals("SYSTEMUI"));
        need(rootCategory("com.android.launcher2").equals("LAUNCHER"));
        need(rootCategory("android.process.acore").equals("FOREIGN_OTHER"));
        need(rootCategory("android.secret").equals("FOREIGN_OTHER"));need(rootCategory(null).equals(UNKNOWN));
        for(int i=0;i<128;i++){
            String result=errorCategory((i&1)==0?1:2,(i&2)==0?1:2,1,(i&4)==0?41:0,
                (i&8)==0?10123:0,(i&16)==0?42:41,(i&32)==0?10124:10123,(i&64)==0?"android.process.acore":"secret");
            need(result.equals(i==0?"ACORE_NAME_CRASHED":UNKNOWN));
        }
    }
}
'''
        code=code.replace("    static void need(boolean b)",body+"\n    static void need(boolean b)")
        with tempfile.TemporaryDirectory() as directory:
            p=Path(directory)/"MySpaceCategories.java";p.write_text(code)
            r=subprocess.run(["java",str(p)],capture_output=True,text=True,timeout=20)
            self.assertEqual(r.returncode,0,r.stderr)
    def test_actual_guest_worker_does_not_start_late_queries(self):
        # Run the real probe with controlled Android API stubs. Late Binder
        # calls deliberately ignore interrupts; the test verifies no new
        # query is initiated when the late result finally arrives.
        imports="\n".join(re.findall(r"^import java\..*;$",PROBE,re.M))+"\nimport java.util.concurrent.CountDownLatch;"
        source=re.sub(r"^(?:package|import) [^;]+;\n","",PROBE,flags=re.M).replace("android.util.Log.i","Log.i")
        stubs=r'''
class MySpaceWorkerControls {
    static volatile String mode;
    static final java.util.concurrent.atomic.AtomicInteger roots=new java.util.concurrent.atomic.AtomicInteger(),
        refreshes=new java.util.concurrent.atomic.AtomicInteger(), ams=new java.util.concurrent.atomic.AtomicInteger();
    static CountDownLatch late;
    static void need(boolean b,String reason){if(!b)throw new AssertionError(reason);}
    static void delay(){
        long until=System.nanoTime()+1650000000L;
        while(System.nanoTime()<until)try{Thread.sleep(Math.max(1,(until-System.nanoTime())/1000000));}
        catch(InterruptedException ignored){/* simulate noninterruptible Binder */}
    }
    static String run(String scenario)throws Exception{
        mode=scenario;roots.set(0);refreshes.set(0);ams.set(0);late=new CountDownLatch(1);
        Activity a=new Activity();
        java.lang.reflect.Method observe=MySpaceFocusContrast.class.getDeclaredMethod("observe",Instrumentation.class,
            Activity.class,View.class,FailureWindowWitness.Registry.class);
        observe.setAccessible(true);
        long before=SystemClock.uptimeMillis();
        String result=(String)observe.invoke(new MySpaceFocusContrast(),new Instrumentation(),a,a.target,new FailureWindowWitness.Registry());
        need(SystemClock.uptimeMillis()-before<1800,"unbounded probe");
        return result;
    }
    public static void main(String[] args)throws Exception{
        String ok=run("stable");
        need(ok.equals("bracket=STABLE root=ANDROID_SYSTEM rootId=1 am=ACORE_NAME_CRASHED amStable=true"),ok);
        need(roots.get()==2&&ams.get()==2&&refreshes.get()==2,"two actual bounded witnesses");
        need(run("changed-root").startsWith("bracket=UNKNOWN"),"different root not attributable");
        need(run("unknown-am").contains("am=UNKNOWN amStable=false"),"unavailable AMS remains unknown");
        String result=run("late-root");
        need(result.startsWith("bracket=UNKNOWN"),"late Binder accepted");
        need(late.await(3,TimeUnit.SECONDS),"late Binder never returned");
        Thread.sleep(150);
        need(roots.get()==1&&refreshes.get()==0&&ams.get()==0,"new remote query after root cancellation");
        result=run("late-am");
        need(result.startsWith("bracket=UNKNOWN"),"late AMS accepted");
        need(late.await(3,TimeUnit.SECONDS),"late AMS never returned");
        Thread.sleep(150);
        need(roots.get()==1&&refreshes.get()==1&&ams.get()==1,"new remote query after AMS cancellation");
        result=run("late-main");
        need(result.startsWith("bracket=UNKNOWN"),"late local callback accepted");
        need(late.await(3,TimeUnit.SECONDS),"late main callback never returned");
        Thread.sleep(150);
        need(roots.get()==0&&ams.get()==0,"new query after expired main callback");
        System.out.println("WORKER_NEGATIVES_PASS");
    }
}
class SystemClock {static long uptimeMillis(){return System.nanoTime()/1000000;}}
class Build {static class VERSION{static int SDK_INT=19;}}
class Process {static int myPid(){return 4000;}static int myUid(){return 10100;}}
class Log {static void i(String t,String s){}}
class IBinder {}
class View {
    static final int NO_ID=-1; final IBinder token=new IBinder();View root=this;
    IBinder getWindowToken(){return root.token;}boolean hasWindowFocus(){return false;}
    boolean isAttachedToWindow(){return true;}boolean isShown(){return true;}
    View getRootView(){return root;}int getId(){return 7;}
}
class Window {final View decor;Window(View d){decor=d;}View peekDecorView(){return decor;}}
class Activity {
    final View decor=new View(),target=new View();Activity(){target.root=decor;}
    Window getWindow(){return new Window(decor);}boolean hasWindowFocus(){return false;}
    boolean isFinishing(){return false;}boolean isDestroyed(){return false;}
    String getPackageName(){return "com.RobinNotBad.BiliClient.re.test";}
    View findViewById(int id){return target;}
}
class FailureWindowWitness {static class Registry {boolean resumed(Activity a){return true;}}}
class Looper {static Looper getMainLooper(){return new Looper();}}
class Handler {
    Handler(Looper l){}
    boolean post(Runnable r){
        if("late-main".equals(MySpaceWorkerControls.mode)){
            Thread t=new Thread(()->{MySpaceWorkerControls.delay();r.run();MySpaceWorkerControls.late.countDown();});
            t.setDaemon(true);t.start();
        }else r.run();
        return true;
    }
    void removeCallbacks(Runnable r){}
}
class Rect {boolean isEmpty(){return false;}public boolean equals(Object r){return r instanceof Rect;}}
class AccessibilityNodeInfo {
    final int id;AccessibilityNodeInfo(int id){this.id=id;}
    boolean refresh(){MySpaceWorkerControls.refreshes.incrementAndGet();return true;}
    boolean isVisibleToUser(){return true;}int getWindowId(){return id;}
    String getPackageName(){return "android";}void getBoundsInScreen(Rect r){}void recycle(){}
    public boolean equals(Object n){return n instanceof AccessibilityNodeInfo&&((AccessibilityNodeInfo)n).id==id;}
}
class UiAutomation {
    AccessibilityNodeInfo getRootInActiveWindow(){
        int n=MySpaceWorkerControls.roots.incrementAndGet();
        if("late-root".equals(MySpaceWorkerControls.mode)){MySpaceWorkerControls.delay();MySpaceWorkerControls.late.countDown();}
        return new AccessibilityNodeInfo("changed-root".equals(MySpaceWorkerControls.mode)&&n==2?2:1);
    }
}
class ActivityManager {
    static class ProcessErrorStateInfo{static final int CRASHED=1;int condition=1,pid=4001,uid=10101;String processName="android.process.acore";}
    List<ProcessErrorStateInfo> getProcessesInErrorState(){
        MySpaceWorkerControls.ams.incrementAndGet();
        if("late-am".equals(MySpaceWorkerControls.mode)){MySpaceWorkerControls.delay();MySpaceWorkerControls.late.countDown();}
        return "unknown-am".equals(MySpaceWorkerControls.mode)?null:java.util.Collections.singletonList(new ProcessErrorStateInfo());
    }
}
class Context {static final String ACTIVITY_SERVICE="activity";Object getSystemService(String name){return new ActivityManager();}}
class Instrumentation {UiAutomation getUiAutomation(){return new UiAutomation();}Context getTargetContext(){return new Context();}}
'''
        with tempfile.TemporaryDirectory() as directory:
            p=Path(directory)/"MySpaceWorkerControls.java"
            p.write_text(imports+"\n"+stubs+"\n"+source)
            r=subprocess.run(["java",str(p)],capture_output=True,text=True,timeout=20)
            self.assertEqual(r.returncode,0,r.stderr)
            self.assertEqual(r.stdout.strip(),"WORKER_NEGATIVES_PASS")

    def test_provenance_and_host_snapshot_are_separate(self):
        env={"GITHUB_ACTIONS":"true","RUNNER_ENVIRONMENT":"github-hosted","GITHUB_SHA":"a"*40,
             "GITHUB_RUN_ID":"123","GITHUB_RUN_ATTEMPT":"1","ANDROID_SERIAL":"emulator-5554"}
        receipt={"schema":1,"preflight_only":True,"device_checks":"NOT_RUN","merge_authorized":False,"serial":"emulator-5554",
                 "expected_api":"19","observed_api":"19","preflight_attempt":"1","sha":"a"*40,"run":"123","run_attempt":"1",
                 "preflight":"READY_FOR_FENCE","category":"NONE","phase":"complete","rc":0}
        with tempfile.TemporaryDirectory() as directory:
            out=Path(directory);p=out/"emulator-preflight-emulator-5554-attempt1.json"
            p.write_text(json.dumps(receipt));self.assertEqual(d.provenance(env,out)["api"],19)
            for key,value in (("run","124"),("sha","b"*40),("observed_api","21"),("merge_authorized",True),("rc",False)):
                p.write_text(json.dumps({**receipt,key:value}))
                with self.assertRaises(ValueError):d.provenance(env,out)
            p.write_text(json.dumps(receipt))
            with self.assertRaises(ValueError):d.provenance({**env,"ANDROID_SERIAL":"emulator-5556"},out)
        x=d.exact_failure(trace(),"100",SOURCE)
        def runner(after=BOOT,missing=False):
            boots=iter([BOOT,after])
            def run(*args):
                if args==("get-serialno",):return "emulator-5554\n"
                if args==("emu","avd","name"):return "myspace-square\nOK\n"
                command=args[1]
                if command.startswith("getprop ro.kernel.qemu"):
                    return "1\n19\n"+next(boots)+"\nREBILI_EXIT=0\n"
                if command.startswith("dumpsys window windows"):return WINDOW+("REBILI_EXIT=1\n" if missing else "REBILI_EXIT=0\n")
                if command.startswith("logcat -d -v threadtime"):return START+FATAL+ERROR+FAIL+"REBILI_EXIT=0\n"
                raise AssertionError("unexpected guest command")
            return run
        good=d.host_evidence(runner(),x)
        self.assertEqual(good["post_instrumentation_focus"],"ACORE_ERROR_DIALOG")
        self.assertTrue(good["interval_acore_fatal"])
        self.assertFalse(good["same_failure_frame"]);self.assertEqual(good["binding"],"UNKNOWN")
        changed=d.host_evidence(runner(after="22345678-1234-4321-9876-111111111111"),x)
        self.assertFalse(changed["same_serial_avd_api"]);self.assertIsNone(changed["interval_acore_fatal"])
        self.assertEqual(changed["post_instrumentation_focus"],"UNKNOWN")
        partial=d.host_evidence(runner(missing=True),x)
        self.assertEqual(partial["post_instrumentation_focus"],"UNKNOWN");self.assertTrue(partial["interval_acore_fatal"])
        expired=d.host_evidence(runner(),x,time.monotonic()-1)
        self.assertEqual(expired["post_instrumentation_focus"],"UNKNOWN")
        self.assertIsNone(expired["interval_acore_fatal"])
        calls=[]
        def wrong_guest(*args):
            calls.append(args)
            return "wrong-serial"
        wrong=d.host_evidence(wrong_guest,x)
        self.assertEqual(calls,[("get-serialno",)])
        self.assertEqual(wrong["post_instrumentation_focus"],"UNKNOWN")
    def test_local_process_cap_deadline_and_readonly_source(self):
        self.assertEqual(d.limited([sys.executable,"-c","print('ok')"],time.monotonic()+2,32),"ok\n")
        with self.assertRaises(ValueError):d.limited([sys.executable,"-c","print('x'*10000)"],time.monotonic()+2,32)
        before=time.monotonic()
        with self.assertRaises(TimeoutError):d.limited([sys.executable,"-c","import time;time.sleep(20)"],before+.6,32)
        self.assertLess(time.monotonic()-before,2)
        for forbidden in ("performAction(","getText(","takeScreenshot(","setServiceInfo(","sendPointerSync(","executeShellCommand(","requestFocus(",".finish()"):
            self.assertNotIn(forbidden,PROBE)
        self.assertIn("BUDGET=1200",PROBE)
        self.assertIn("job.get(remaining(),TimeUnit.MILLISECONDS)",PROBE)
        self.assertIn("finally{job.cancel(true);}",PROBE)
        self.assertIn("handler.removeCallbacks(work)",PROBE)
        self.assertIn("while (SystemClock.uptimeMillis() < settleUntil)",SOURCE)
        self.assertIn("settleUntil = SystemClock.uptimeMillis() + 15000",SOURCE)
        self.assertLess(SOURCE.index("MySpaceFocusContrast.capture"),SOURCE.index('trace.append("MYSPACE_FOCUS_WITNESS")'))
        self.assertIn('catch(Throwable unavailable){}',SOURCE)
        self.assertIn('throw new AssertionError("offline retry/banner/focus did not settle after "+age',SOURCE)
        self.assertIn('check(); // A late Binder result never starts another remote query.',PROBE)
        shell=(ROOT/"scripts/ui/myspace-kitkat.sh").read_text()
        self.assertIn("for scale in 100 150 180; do",shell)
        self.assertIn('myspace_focus_diagnostic.py "$scale"',shell)
        self.assertIn('if (( rc != 0 )); then exit "$rc"; fi\n        exit 1',shell)

if __name__=="__main__":unittest.main()
