"""Exact-source controls; post-failure registry samples are not actual dispatch targets."""
from pathlib import Path
import subprocess
import tempfile
import unittest
import xml.etree.ElementTree as ET

import standard_failure_summary as failure_summary

SOURCE = (Path(__file__).resolve().parents[2]
          / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/OfflineFeedDeviceEvidence.java")


class OfflineSquareDownReceiptTest(unittest.TestCase):
    def test_exact_post_failure_registry_labels_and_scope(self):
        src = SOURCE.read_text()
        start = src.index("// BEGIN SQUARE DOWN POST-FAILURE DIAGNOSTIC.")
        end = src.index("// END SQUARE DOWN POST-FAILURE DIAGNOSTIC.", start)
        program = r'''
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
public final class SquareDown {
    static void need(boolean yes,String why){if(!yes)throw new AssertionError(why);}
    static class Rect {
        int l,t,r,b;
        Rect(){}
        Rect(int l,int t,int r,int b){this.l=l;this.t=t;this.r=r;this.b=b;}
        void set(Rect p){l=p.l;t=p.t;r=p.r;b=p.b;}
        boolean empty(){return l>=r||t>=b;}
        boolean contains(int x,int y){return x>=l&&x<r&&y>=t&&y<b;}
        public boolean equals(Object o){return o instanceof Rect&&l==((Rect)o).l&&t==((Rect)o).t
                &&r==((Rect)o).r&&b==((Rect)o).b;}
    }
    static class Activity {String getPackageName(){return "REDACTED-PACKAGE";}}
    static class androidx {static class annotation {@interface RequiresApi {int value();}}}
    static class android {
        static class content {static class res {static class Configuration {
            static final int UI_MODE_TYPE_MASK=15,UI_MODE_TYPE_WATCH=6;
        }}}
        static class graphics {
            static class Region {
                Rect bounds=new Rect(); Rect hole;
                boolean isEmpty(){return bounds.empty();}
                Rect getBounds(){return bounds;}
                boolean contains(int x,int y){return bounds.contains(x,y)&&(hole==null||!hole.contains(x,y));}
            }
        }
        static class accessibilityservice {
            static class AccessibilityServiceInfo {
                static final int FLAG_RETRIEVE_INTERACTIVE_WINDOWS=64;
                int flags=64;
            }
        }
        static class view { static class accessibility {
            static class AccessibilityNodeInfo {
                int id=17; boolean visible=true; String pkg="REDACTED-PACKAGE"; volatile int recycled;
                final CountDownLatch recycleSignal=new CountDownLatch(1);
                boolean isVisibleToUser(){return visible;}
                String getPackageName(){return pkg;}
                int getWindowId(){return id;}
                void recycle(){recycled++;recycleSignal.countDown();}
            }
            static class AccessibilityWindowInfo {
                static final int TYPE_APPLICATION=1,TYPE_SYSTEM=3;
                int id,layer,display=0,type=TYPE_APPLICATION,recycled;
                boolean active=true,focused=true,throwRegion;
                Rect bounds,region,hole;
                AccessibilityWindowInfo(int id,int layer,int type,Rect bounds){
                    this.id=id;this.layer=layer;this.type=type;this.bounds=bounds;region=bounds;
                }
                int getId(){return id;}
                int getLayer(){return layer;}
                int getDisplayId(){return display;}
                int getType(){return type;}
                boolean isActive(){return active;}
                boolean isFocused(){return focused;}
                void getBoundsInScreen(Rect r){r.set(bounds);}
                void getRegionInScreen(android.graphics.Region r){
                    if(throwRegion)throw new IllegalStateException("PRIVATE EXCEPTION");
                    r.bounds=region;r.hole=hole;
                }
                void recycle(){recycled++;}
            }
        }}
        static class app {
            static class UiAutomation {
                final android.view.accessibility.AccessibilityNodeInfo root=
                        new android.view.accessibility.AccessibilityNodeInfo();
                final android.accessibilityservice.AccessibilityServiceInfo info=
                        new android.accessibilityservice.AccessibilityServiceInfo();
                List<android.view.accessibility.AccessibilityWindowInfo> windows;
                volatile int rootReads,serviceReads,windowReads;
                CountDownLatch blockedRoot,blockedService,blockedWindows;
                final CountDownLatch rootEntered=new CountDownLatch(1);
                android.view.accessibility.AccessibilityNodeInfo getRootInActiveWindow(){
                    rootReads++;rootEntered.countDown();
                    // Fake a Binder read that ignores Java interruption until released.
                    if(blockedRoot!=null)for(;;)try{blockedRoot.await();break;}catch(InterruptedException ignored){}
                    return root;
                }
                static void block(CountDownLatch gate){
                    if(gate!=null)for(;;)try{gate.await();break;}catch(InterruptedException ignored){}
                }
                android.accessibilityservice.AccessibilityServiceInfo getServiceInfo(){
                    serviceReads++;block(blockedService);return info;
                }
                List<android.view.accessibility.AccessibilityWindowInfo> getWindows(){
                    windowReads++;block(blockedWindows);return windows;
                }
            }
        }
    }
    static class Instrumentation {
        final android.app.UiAutomation ui=new android.app.UiAutomation();
        android.app.UiAutomation getUiAutomation(){return ui;}
    }
    ACTUAL
    static final class MotionEvent {static final int ACTION_DOWN=0;}
    static SecurityException injected;
    static void pointer(Instrumentation inst,long now,int action,int x,int from){
        need(now==12&&action==0&&x==180&&from==344,"actual DOWN arguments");
        throw injected;
    }
    static void rejectedDown(Instrumentation inst,Activity a,SquareDownWitness squareRoot){
        long now=12;int x=180,from=344;
        DOWN_BLOCK
    }
    static android.view.accessibility.AccessibilityWindowInfo w(int id,int layer,int type,Rect r){
        return new android.view.accessibility.AccessibilityWindowInfo(id,layer,type,r);
    }
    static final Rect FULL=new Rect(0,0,360,360),BOTTOM=new Rect(0,320,360,360);
    static final String PREFIX="OFFLINE_SQUARE_DOWN_POST_V2 ";
    static void expect(Instrumentation inst,int before,String expected,int root,int service,int windows){
        String got=SquareDownPost30.observe(inst.ui,"REDACTED-PACKAGE",before,180,344,new AtomicBoolean());
        need(got.startsWith(PREFIX+"state="+expected),got);
        need(!got.contains("REDACTED")&&!got.contains("PRIVATE")&&!got.contains("17")
            &&!got.contains("180")&&!got.contains("344"),"privacy "+got);
        need(inst.ui.rootReads==root&&inst.ui.serviceReads==service&&inst.ui.windowReads==windows,
                "unexpected extra query "+got);
        need(inst.ui.root.recycled==root,"root recycled exactly once");
        if(windows>0&&inst.ui.windows!=null)for(var w:inst.ui.windows)if(w!=null)
            need(w.recycled>=1,"window not recycled");
    }
    static Instrumentation fixture(android.view.accessibility.AccessibilityWindowInfo... ws){
        Instrumentation inst=new Instrumentation();inst.ui.windows=Arrays.asList(ws);return inst;
    }
    static void unknown(Instrumentation inst,int before,String state,int root,int service,int windows){
        expect(inst,before,state+" post-owner-region-at-original-point=unknown post-above-system=unknown post-above-application=unknown"
                +" post-above-other=unknown post-equal-hit=unknown",root,service,windows);
    }
    public static void main(String[] args){
        need(squareDownScope(30,false,360,360,0x26),"target watch");
        need(!squareDownScope(29,false,360,360,6)&&!squareDownScope(31,false,360,360,6)
                &&!squareDownScope(30,true,360,360,6)&&!squareDownScope(30,false,384,384,6)
                &&!squareDownScope(30,false,360,359,6)&&!squareDownScope(30,false,360,360,1),
                "out-of-scope guard");
        unknown(fixture(),-1,"pre-root-unavailable",0,0,0);
        Instrumentation inst=fixture();inst.ui.root.id=18;
        unknown(inst,17,"post-root-mismatch",1,0,0);
        inst=fixture();inst.ui.root.pkg="OTHER-PRIVATE";
        unknown(inst,17,"post-root-mismatch",1,0,0);
        inst=fixture();inst.ui.root.visible=false;
        unknown(inst,17,"post-root-mismatch",1,0,0);
        inst=fixture();inst.ui.info.flags=0;
        unknown(inst,17,"tracking-off",1,1,0);need(inst.ui.info.flags==0,"no flag mutation");
        var owner=w(17,5,1,FULL);
        var aboveSystem=w(18,7,3,BOTTOM);
        var aboveApp=w(19,8,1,BOTTOM);
        var equal=w(20,5,3,BOTTOM);
        var lower=w(21,4,3,BOTTOM);
        var otherDisplay=w(22,9,3,BOTTOM);otherDisplay.display=1;
        var miss=w(23,9,3,new Rect(0,10,360,30));
        var hole=w(24,9,3,BOTTOM);hole.hole=new Rect(175,340,185,350);
        var other=w(25,9,4,BOTTOM);
        inst=fixture(owner,aboveSystem,aboveApp,equal,lower,otherDisplay,miss,hole,other);
        expect(inst,17,"post-registry-same-root post-owner-region-at-original-point=hit post-above-system=1 post-above-application=1"
                +" post-above-other=1 post-equal-hit=1",1,1,1);
        owner=w(17,5,1,FULL);owner.hole=new Rect(175,340,185,350);
        expect(fixture(owner),17,"post-registry-same-root post-owner-region-at-original-point=miss post-above-system=0"
                +" post-above-application=0 post-above-other=0 post-equal-hit=0",1,1,1);
        owner=w(17,5,1,FULL);owner.focused=false;
        unknown(fixture(owner),17,"owner-unverified",1,1,1);
        owner=w(17,5,3,FULL);
        unknown(fixture(owner),17,"owner-unverified",1,1,1);
        unknown(fixture(w(17,5,1,FULL),w(17,6,3,BOTTOM)),17,"ambiguous-registry",1,1,1);
        unknown(fixture(w(18,5,1,FULL)),17,"owner-unverified",1,1,1);
        var invalid=w(18,8,3,BOTTOM);invalid.region=new Rect(0,321,360,360);
        unknown(fixture(w(17,5,1,FULL),invalid),17,"region-unavailable",1,1,1);
        var unavailable=w(18,8,3,BOTTOM);unavailable.throwRegion=true;
        unknown(fixture(w(17,5,1,FULL),unavailable),17,"observation-unavailable",1,1,1);
        var unknownDisplay=w(18,8,3,BOTTOM);unknownDisplay.display=-1;
        unknown(fixture(w(17,5,1,FULL),unknownDisplay),17,"display-unavailable",1,1,1);
        // The worker never publishes or touches the exception; a late Binder result is
        // recycled, and the cancellation flag prevents service/window queries.
        Instrumentation blocked=fixture(w(17,5,1,FULL));
        blocked.ui.blockedRoot=new CountDownLatch(1);
        SquareDownWitness before=new SquareDownWitness();
        before.remember(blocked.ui,blocked.ui.root);
        injected=new SecurityException("original",new IllegalStateException("cause"));
        StackTraceElement[] originalStack=injected.getStackTrace();
        Throwable originalCause=injected.getCause();
        long started=System.nanoTime();
        String expired;
        try {
            rejectedDown(blocked,new Activity(),before);
            throw new AssertionError("original DOWN not rethrown");
        } catch(SecurityException actual) {
            need(actual==injected&&actual.getMessage().equals("original")
                    &&actual.getCause()==originalCause&&Arrays.equals(actual.getStackTrace(),originalStack),
                    "original exception, message, cause and stack preserved");
            need(actual.getSuppressed().length==1&&actual.getSuppressed()[0].getStackTrace().length==0,
                    "single fixed suppressed label");
            expired=actual.getSuppressed()[0].getMessage();
        }
        long elapsed=TimeUnit.NANOSECONDS.toMillis(System.nanoTime()-started);
        need(expired.contains("state=observation-timeout")&&elapsed<2500,"bounded result "+expired);
        try{need(blocked.ui.rootEntered.await(2,TimeUnit.SECONDS),"worker not started");}
        catch(InterruptedException interrupted){throw new AssertionError(interrupted);}
        need(blocked.ui.rootReads==1&&blocked.ui.serviceReads==0&&blocked.ui.windowReads==0,"blocked read");
        need(SquareDownPost30.sample(before,"REDACTED-PACKAGE",180,344).contains("state=observer-already-used"),
                "no second worker");
        blocked.ui.blockedRoot.countDown();
        try{need(blocked.ui.root.recycleSignal.await(2,TimeUnit.SECONDS),"late root not recycled");}
        catch(InterruptedException interrupted){throw new AssertionError(interrupted);}
        need(blocked.ui.rootReads==1&&blocked.ui.serviceReads==0&&blocked.ui.windowReads==0,
                "late worker must not query later state");
        need(expired.contains("state=observation-timeout")&&injected.getSuppressed().length==1
                &&injected.getSuppressed()[0].getMessage().equals(expired),
                "late result cannot replace or append to original failure");
        // Repeat the same production bounded observer with separate injected guards
        // for host controls only. Each later Binder boundary may itself stall.
        for(boolean blockWindows:new boolean[]{false,true}){
            var peer=w(17,5,1,FULL);
            Instrumentation late=fixture(peer);
            CountDownLatch gate=new CountDownLatch(1),settled=new CountDownLatch(1);
            if(blockWindows)late.ui.blockedWindows=gate;else late.ui.blockedService=gate;
            AtomicBoolean cancelled=new AtomicBoolean(),used=new AtomicBoolean();
            String timed=SquareDownPost30.bounded(()->{
                try{return SquareDownPost30.observe(late.ui,"REDACTED-PACKAGE",17,180,344,cancelled);}
                finally{settled.countDown();}
            },cancelled,used);
            need(timed.contains("state=observation-timeout")&&cancelled.get()&&used.get(),"later Binder bound");
            need(late.ui.rootReads==1&&late.ui.serviceReads==1&&late.ui.windowReads==(blockWindows?1:0),
                "exact later boundary");
            gate.countDown();
            try{need(settled.await(2,TimeUnit.SECONDS),"late worker did not settle");}
            catch(InterruptedException interrupted){throw new AssertionError(interrupted);}
            need(late.ui.rootReads==1&&late.ui.serviceReads==1&&late.ui.windowReads==(blockWindows?1:0)
                    &&peer.recycled==(blockWindows?1:0),"no further read; late list recycled");
        }
    }
}
'''
        reach = src[src.index("static EntryTarget reach("):src.index("static void pointer(")]
        catch_start = reach.index("try{pointer(inst,now,MotionEvent.ACTION_DOWN,x,from);}")
        catch_end = reach.index("for(int n=1;n<=7;n++)", catch_start)
        program = program.replace("ACTUAL", src[start:end]).replace("DOWN_BLOCK", reach[catch_start:catch_end])
        with tempfile.TemporaryDirectory() as temp:
            p = Path(temp) / "SquareDown.java"
            p.write_text(program)
            subprocess.run(["java", str(p)], check=True, timeout=30)

    def test_exact_catch_rethrows_same_exception_without_retry(self):
        src = SOURCE.read_text()
        reach = src[src.index("static EntryTarget reach("):src.index("static void pointer(")]
        start = reach.index("try{pointer(inst,now,MotionEvent.ACTION_DOWN,x,from);}")
        end = reach.index("for(int n=1;n<=7;n++)", start)
        catch = reach[start:end]
        program = r"""
import java.util.Arrays;
public final class DownCatch {
    static final class MotionEvent {static final int ACTION_DOWN=0;}
    static class Instrumentation {}
    static class Activity {String getPackageName(){return "fixture";}}
    static class SquareDownWitness {}
    static int calls,observations;
    static RuntimeException original;
    static boolean badObservation;
    static void need(boolean b){if(!b)throw new AssertionError("original DOWN behavior changed");}
    static void pointer(Instrumentation inst,long now,int action,int x,int from){
        calls++;need(now==12&&action==0&&x==180&&from==344);
        if(original!=null)throw original;
    }
    static class SquareDownPost30 {
        static String sample(SquareDownWitness before,String pkg,int x,int from){
            observations++;need(before!=null&&pkg.equals("fixture")&&x==180&&from==344);
            if(badObservation)throw new IllegalStateException();
            return "OFFLINE_SQUARE_DOWN_POST_V2 state=observation-timeout";
        }
    }
    static void down(SquareDownWitness squareRoot){
        Instrumentation inst=new Instrumentation();Activity a=new Activity();
        long now=12;int x=180,from=344;
        ACTUAL_CATCH
    }
    static void run(RuntimeException rejected,boolean square,boolean observationFails,
                    int expectedObservations,int expectedSuppressed){
        original=rejected;badObservation=observationFails;
        calls=observations=0;
        StackTraceElement[] stack=rejected==null?null:rejected.getStackTrace();
        Throwable cause=rejected==null?null:rejected.getCause();
        String message=rejected==null?null:rejected.getMessage();
        try{down(square?new SquareDownWitness():null);need(rejected==null);}
        catch(RuntimeException e){
            need(e==rejected&&e.getCause()==cause&&message.equals(e.getMessage())
                    &&Arrays.equals(stack,e.getStackTrace()));
            need(e.getSuppressed().length==expectedSuppressed);
            if(expectedSuppressed==1)
                need(e.getSuppressed()[0].getMessage().equals("OFFLINE_SQUARE_DOWN_POST_V2 state=observation-timeout")
                    &&e.getSuppressed()[0].getStackTrace().length==0);
        }
        need(calls==1&&observations==expectedObservations);
    }
    static SecurityException security(){return new SecurityException("original",new IllegalStateException("cause"));}
    public static void main(String[] args){
        run(null,true,false,0,0);
        run(security(),true,false,1,1);
        run(security(),true,true,1,0);
        run(security(),false,false,0,0);
        run(new IllegalStateException("other"),true,false,0,0);
    }
}
"""
        program = program.replace("ACTUAL_CATCH", catch)
        with tempfile.TemporaryDirectory() as temp:
            p = Path(temp) / "DownCatch.java"
            p.write_text(program)
            subprocess.run(["java", str(p)], check=True, timeout=30)

    def test_exact_listener_failure_xml_keeps_primary_frames_and_suppressed_label(self):
        # Run the unchanged listener callback/count/testcase XML branch as
        # exact source in a host adapter. The host serializer is JDK XML, not
        # Android's implementation; real Android/JUnitRunner is still NOT_RUN.
        listener = SOURCE.with_name("UiReportListener.java").read_text()
        callback = listener[listener.index("public void testFailure(Failure failure)"):
                            listener.index("    @Override\n    public void testAssumptionFailure")]
        count_start = listener.index("        for (TestCase item : order) {")
        counts = listener[count_start:listener.index("        try (FileOutputStream out", count_start)]
        case_start = listener.index("            for (TestCase item : order) {")
        cases = listener[case_start:listener.index('            serializer.endTag(null, "testsuite");', case_start)]
        seconds = listener[listener.index("    private static String seconds("):
                           listener.index("    private static String truncate(")]
        truncate = listener[listener.index("    private static String truncate("):listener.rindex("}")]
        src = SOURCE.read_text().splitlines()
        reach = next(i for i, line in enumerate(src, 1)
                     if line.strip() == "try{pointer(inst,now,MotionEvent.ACTION_DOWN,x,from);}")
        pointer = next(i for i, line in enumerate(src, 1) if "i.sendPointerSync(e)" in line)
        primary = SOURCE.with_name("OfflineFeedPlaybackDeviceTest.java").read_text().splitlines()
        run_line = next(i for i, line in enumerate(primary, 1)
                        if "OfflineFeedDeviceEvidence.reach(inst,listing," in line)
        method_line = next(i for i, line in enumerate(primary, 1)
                           if "run(inst, ScreenProfile.isRoundUi(inst.getTargetContext()), false, false);" in line)
        cls = failure_summary.BASE + "ui.OfflineFeedPlaybackDeviceTest"
        helper = failure_summary.BASE + "ui.OfflineFeedDeviceEvidence"
        method = "cacheFeedRetriesSameFileWithoutNetworkAndReleasesOnPause"
        message = "Injecting to another application requires INJECT_EVENTS permission"
        label = ("OFFLINE_SQUARE_DOWN_POST_V2 state=observation-timeout"
                 " post-owner-region-at-original-point=unknown post-above-system=unknown"
                 " post-above-application=unknown post-above-other=unknown post-equal-hit=unknown")
        program = r"""
import java.io.*;
import java.util.*;
import javax.xml.stream.*;
public final class FailureXml {
    static class TestCase {
        String className="CLASS",name="METHOD",failureMessage,failureTrace;
        long startMs=System.currentTimeMillis(),timeMs;
        boolean skipped=false;
    }
    static class Failure {
        final Throwable failure;
        Failure(Throwable failure){this.failure=failure;}
        String getDescription(){return "fixture";}
        String getMessage(){return failure.getMessage();}
        String getTrace(){StringWriter text=new StringWriter();failure.printStackTrace(new PrintWriter(text));return text.toString();}
    }
    static class HostXmlSerializer {
        final XMLStreamWriter out;
        HostXmlSerializer(XMLStreamWriter out){this.out=out;}
        void startTag(String ns,String tag)throws Exception{out.writeStartElement(tag);}
        void endTag(String ns,String tag)throws Exception{out.writeEndElement();}
        void attribute(String ns,String key,String value)throws Exception{out.writeAttribute(key,value);}
        void text(String value)throws Exception{out.writeCharacters(value);}
    }
    final TestCase item = new TestCase();
    TestCase getCase(String ignored){return item;}
    CALLBACK
    SECONDS
    TRUNCATE
    void write() throws Exception {
        int failures=0,skipped=0;List<TestCase> order=List.of(item);
        COUNTS
        XMLStreamWriter writer=XMLOutputFactory.newFactory().createXMLStreamWriter(System.out,"UTF-8");
        HostXmlSerializer serializer=new HostXmlSerializer(writer);
        serializer.startTag(null,"testsuites");
        serializer.startTag(null,"testsuite");
        serializer.attribute(null,"name","ui-smoke");
        serializer.attribute(null,"tests","1");
        serializer.attribute(null,"failures",String.valueOf(failures));
        serializer.attribute(null,"errors","0");
        serializer.attribute(null,"skipped",String.valueOf(skipped));
        CASES
        serializer.endTag(null,"testsuite");
        serializer.endTag(null,"testsuites");
        writer.flush();
    }
    public static void main(String[] args)throws Exception{
        SecurityException refused=new SecurityException("MESSAGE",new SecurityException("original cause"));
        refused.setStackTrace(new StackTraceElement[]{
            new StackTraceElement("android.app.Instrumentation","sendPointerSync","Instrumentation.java",1117),
            new StackTraceElement("HELPER","pointer","OfflineFeedDeviceEvidence.java",POINTER_LINE),
            new StackTraceElement("HELPER","reach","OfflineFeedDeviceEvidence.java",REACH_LINE),
            new StackTraceElement("CLASS","run","OfflineFeedPlaybackDeviceTest.java",RUN_LINE),
            new StackTraceElement("CLASS","METHOD","OfflineFeedPlaybackDeviceTest.java",METHOD_LINE)});
        AssertionError diagnostic=new AssertionError("LABEL");
        diagnostic.setStackTrace(new StackTraceElement[0]);
        refused.addSuppressed(diagnostic);
        FailureXml listener=new FailureXml();
        listener.testFailure(new Failure(refused));
        listener.write();
    }
}
"""
        for key, value in {"CALLBACK": callback, "SECONDS": seconds, "TRUNCATE": truncate,
                           "COUNTS": counts, "CASES": cases, "POINTER_LINE": str(pointer),
                           "REACH_LINE": str(reach), "RUN_LINE": str(run_line), "METHOD_LINE": str(method_line),
                           "CLASS": cls, "METHOD": method, "HELPER": helper,
                           "MESSAGE": message, "LABEL": label}.items():
            program = program.replace(key, value)
        with tempfile.TemporaryDirectory() as temp:
            p = Path(temp) / "FailureXml.java"
            p.write_text(program)
            result = subprocess.run(["java", str(p)], check=True, capture_output=True, timeout=30)
        suite = ET.fromstring(result.stdout).find("testsuite")
        self.assertEqual(suite.get("failures"), "1")
        self.assertEqual(suite.get("skipped"), "0")
        failure = suite.find("testcase/failure")
        self.assertEqual(failure.get("message"), message)
        self.assertIn("Suppressed: java.lang.AssertionError: "+label, failure.text)
        self.assertIn("Caused by: java.lang.SecurityException: original cause", failure.text)
        selected = failure_summary.selected_methods(cls)
        lines = failure_summary.failure_ids(result.stdout, selected)
        self.assertEqual(len(lines), 1)
        self.assertIn("kind=FAIL", lines[0])
        self.assertIn(f"OfflineFeedPlaybackDeviceTest.java:{run_line}", lines[0])
        self.assertIn(f"OfflineFeedPlaybackDeviceTest.java:{method_line}", lines[0])
        self.assertNotIn(label, lines[0])

    def test_original_pointer_and_round_gates_not_replaced(self):
        src = SOURCE.read_text()
        reach = src[src.index("static EntryTarget reach("):src.index("static void pointer(")]
        self.assertEqual(reach.count("pointer(inst,now,MotionEvent.ACTION_DOWN,x,from)"), 1)
        self.assertEqual(reach.count("pointer(inst,now,MotionEvent.ACTION_UP,x,to)"), 1)
        self.assertIn("for(int n=1;n<=7;n++){SystemClock.sleep(45);pointer", reach)
        self.assertIn("if(guardedRound)windows.requirePath(a,x,from,to)", reach)
        self.assertIn("if(guardedRound)scroll.arm()", reach)
        self.assertIn("scroll.requireMovement(a,up[0])", reach)
        before, after = reach.split("catch(SecurityException rejected)", 1)
        self.assertNotIn("SquareDownPost30.sample", before)
        self.assertIn("if(squareRoot!=null)try{", after)
        self.assertIn("throw rejected;", after)
        self.assertIn("rejected.addSuppressed(label);", after)
        self.assertNotIn("receipt(", after.split("throw rejected;",1)[0])
        self.assertLess(after.index("throw rejected;"), after.index("MotionEvent.ACTION_MOVE"))
        observe = src[src.index("// BEGIN SQUARE DOWN POST-FAILURE"):src.index("// END SQUARE DOWN POST-FAILURE")]
        for unwanted in ("setServiceInfo(", "Thread.sleep(", "SystemClock.sleep(", "sendPointerSync(",
                         "getText(", "getContentDescription(", "getTitle(", "getRoot()"):
            self.assertNotIn(unwanted, observe)
        require = src[src.index("static void requireOwnedWindow("):src.index("static Rect gestureArea(")]
        self.assertEqual(require.count("getRootInActiveWindow()"), 1)
        self.assertIn("if(passiveRoot!=null)passiveRoot.remember(automation,root);", require)
        self.assertIn("rootId=root.getWindowId();automation=ui;", observe)
        self.assertEqual(observe.count("getRootInActiveWindow()"), 1)
        self.assertIn("work.get(250,TimeUnit.MILLISECONDS)", observe)
        self.assertIn("cancelled.set(true);work.cancel(true);", observe)
        self.assertNotIn("getUiAutomation()", observe)
        self.assertNotIn("sendStatus(", observe)


if __name__ == "__main__":
    unittest.main()
