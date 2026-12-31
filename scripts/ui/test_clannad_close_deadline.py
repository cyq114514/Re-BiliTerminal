"""Run the device wait itself with virtual time and a controlled main queue."""
from pathlib import Path
import subprocess
import tempfile
import unittest

SOURCE = (Path(__file__).resolve().parents[2] / "app/src/androidTest/java/com/"
          "RobinNotBad/BiliClient/ui/VersionCodenameDeviceTest.java")


class CloseDeadline(unittest.TestCase):
    def test_close(self):
        src = SOURCE.read_text()
        methods = src[src.index("    private static void awaitClosed("):
                      src.index("    private Activity openAndClosePage(")]
        code = """
import java.util.concurrent.*;
class Close {
    METHODS
    static long now, closed;
    static int reads;
    static String mode;
    static Runnable queued;
    static boolean removed;
    static void fail(String msg) { throw new AssertionError(msg); }
    static void assertTrue(String msg, boolean ok) { if (!ok) fail(msg); }
    static class SystemClock {
        static long elapsedRealtime() { return now; }
        static void sleep(long ms) {
            if (ms <= 0 || now + ms > 8000) throw new IllegalStateException();
            now += ms;
        }
    }
    static class Looper { static Looper getMainLooper() { return new Looper(); } }
    static class Handler {
        Handler(Looper ignored) {}
        boolean post(Runnable task) {
            if (mode.equals("blocked")) {
                now = 7999;
                queued = task; // Real FutureTask.get has 1 ms left.
            } else {
                if (mode.equals("late")) now = 9000;
                task.run();
                if (mode.equals("late-return")) now = 8000;
            }
            return true;
        }
        void removeCallbacks(Runnable task) { removed = task == queued; }
    }
    static class R { static class id { static int codename_root; } }
    static class View { boolean isAttachedToWindow() { return mode.equals("attached"); } }
    static class Activity {
        boolean isDestroyed() { reads++; return now >= closed; }
        boolean isFinishing() { return true; }
        View findViewById(int id) { return new View(); }
        boolean hasWindowFocus() {
            if (mode.equals("during")) now = 8000;
            return mode.equals("focused");
        }
    }
    static void check(long at, String scenario, boolean expected) {
        closed = at; mode = scenario; now = reads = 0;
        boolean passed = true;
        try { awaitClosed(new Activity()); }
        catch (AssertionError e) {
            if (!e.getMessage().startsWith("代号页退出后 8s 内没有收尾：")) throw e;
            passed = false;
        }
        if (passed != expected || (passed && (now < at || now >= 8000)) || reads > 90)
            throw new AssertionError(scenario + " at " + at + " now " + now);
    }
    public static void main(String[] args) {
        for (int t : new int[]{0, 7900, 7950, 7999, 8000, 8100, 9000, 10000, Integer.MAX_VALUE})
            check(t, "ordinary", t < 8000);
        for (String mode : new String[]{"attached", "focused", "during", "late-return"})
            check(0, mode, false);
        check(9000, "late", false);
        if (reads != 0) throw new AssertionError("expired check read the page");
        check(0, "blocked", false);
        queued.run();
        if (!removed || reads != 0) throw new AssertionError("stale callback");
    }
}
""".replace("METHODS", methods)
        with tempfile.TemporaryDirectory() as folder:
            file = Path(folder) / "Close.java"
            file.write_text(code)
            subprocess.run(["java", str(file)], check=True, timeout=30)


    def test_passive_gate_real_model_and_strict_deadline(self):
        # Compile exactly the pure model used by the Android observer; no copied
        # state machine and no fake platform lifecycle claims.
        model = SOURCE.with_name("ClannadCloseGate.java").read_text()
        model = model.replace("package com.RobinNotBad.BiliClient.ui;", "", 1)
        code = """
class PassiveCloseProbe {
    static final Object page = new Object(), about = new Object(), root = new Object(), family = new Object();
    static final long begin = 2000, end = begin + 8000;
    static void check(boolean value, String message) { if (!value) throw new AssertionError(message); }
    static ClannadCloseGate fresh() {
        ClannadCloseGate g = new ClannadCloseGate(page, about, root, family);
        g.beforeBack(1000);
        check(!g.signal("pre-resume event", 1500), "pre-start event posted");
        check(!g.startSample(1500), "pre-start sample read");
        g.begin(begin);
        check(!g.signal("stale timestamp", begin-1), "stale event posted");
        return g;
    }
    static void sample(ClannadCloseGate g, Object p, Object a, Object r, Object f,
                       boolean resumed, boolean destroyed, boolean attached, boolean focused,
                       boolean motion, long start, long finish) {
        check(g.startSample(start), "expected actual requested sample");
        g.observe(p, a, r, f, resumed, destroyed, true, attached, focused, motion, start, finish);
    }
    static void normal(ClannadCloseGate g, long at) {
        sample(g, page, about, root, family, true, true, false, false, false, at, at);
    }
    static void requirePending(Object p, Object a, Object r, Object f,
                               boolean resumed, boolean destroyed, boolean attached, boolean focused,
                               boolean motion, String expected) {
        ClannadCloseGate g = fresh();
        check(g.signal("initial", begin), "initial post");
        sample(g,p,a,r,f,resumed,destroyed,attached,focused,motion,begin,begin+1);
        check(!g.complete(begin+2) && g.failure(end).equals(expected), expected);
    }
    static ClannadCloseGate attachedInitial() {
        ClannadCloseGate g=fresh();
        check(g.signal("initial",begin),"initial");
        sample(g,page,about,root,family,true,true,true,false,false,begin,begin+92);
        check(!g.complete(begin+92),"attached initial passed");
        return g;
    }
    static void finalPending(Object p, Object a, Object r, Object f,
                             boolean resumed, boolean destroyed, boolean attached, boolean focused,
                             boolean motion, String expected) {
        ClannadCloseGate g=attachedInitial();
        long finalAt=end-ClannadCloseGate.FINAL_SAMPLE_LEAD_MS;
        check(g.requestFinalSample(finalAt),"final observation not requested");
        sample(g,p,a,r,f,resumed,destroyed,attached,focused,motion,finalAt,finalAt+1);
        check(!g.complete(finalAt+1) && g.failure(end).equals(expected),expected);
        check(!g.requestFinalSample(finalAt+2) && !g.startSample(finalAt+2),"final observation repeated");
    }
    public static void main(String[] args) {
        long finalAt=end-ClannadCloseGate.FINAL_SAMPLE_LEAD_MS;
        ClannadCloseGate silent=attachedInitial();
        check(silent.waitBudget(begin+92)==finalAt-begin-92,"wrong final wake point");
        check(!silent.requestFinalSample(finalAt-1),"early final observation");
        check(silent.requestFinalSample(finalAt),"missing one final observation");
        check(!silent.requestFinalSample(finalAt+1),"duplicate final observation");
        normal(silent,finalAt+1);
        check(silent.complete(finalAt+1) && !silent.complete(end),"silent exact close/late caller");
        check(silent.diagnostics().contains("posts=2 samples=2") &&
              silent.diagnostics().contains("finalConsidered=true finalPosted=true"),"not exactly one extra observation");

        finalPending(page,about,root,family,true,true,true,false,false,"页面视图仍挂在窗口上");
        finalPending(new Object(),about,root,family,true,true,false,false,false,"页面观察对象已变化");
        finalPending(page,new Object(),root,family,true,true,false,false,false,"页面观察对象已变化");
        finalPending(page,about,new Object(),family,true,true,false,false,false,"页面观察对象已变化");
        finalPending(page,about,root,new Object(),true,true,false,false,false,"页面观察对象已变化");
        finalPending(page,about,root,family,false,true,false,false,false,"关于页未保持 RESUMED");
        finalPending(page,about,root,family,true,false,false,false,false,"页面还没有销毁（isFinishing=true）");
        finalPending(page,about,root,family,true,true,false,true,false,"页面仍持有窗口焦点");
        finalPending(page,about,root,family,true,true,false,false,true,"页面仍有动画运行中");

        ClannadCloseGate lateStart=attachedInitial();
        check(lateStart.requestFinalSample(finalAt),"final queued");
        check(!lateStart.startSample(end) && !lateStart.complete(end),"late final read");
        ClannadCloseGate lateFinish=attachedInitial();
        check(lateFinish.requestFinalSample(finalAt),"final queued");
        sample(lateFinish,page,about,root,family,true,true,false,false,false,end-1,end);
        check(!lateFinish.complete(end-1)&&!lateFinish.complete(end),"late final completion");
        ClannadCloseGate expired=attachedInitial();
        check(!expired.requestFinalSample(end),"post-deadline final request");

        ClannadCloseGate event=attachedInitial();
        check(event.signal("real detach",finalAt-1),"real event pending");
        check(!event.requestFinalSample(finalAt),"duplicate event and final post");
        normal(event,finalAt);
        check(event.complete(finalAt) && event.diagnostics().contains("posts=2 samples=2"),"event coalescing");
        ClannadCloseGate observing=attachedInitial();
        check(observing.signal("real detach",finalAt-1) && observing.startSample(finalAt-1),"real sample underway");
        check(!observing.requestFinalSample(finalAt),"duplicate while sampling");
        observing.observe(page,about,root,family,true,true,true,false,false,false,finalAt-1,finalAt);
        check(observing.complete(finalAt),"ongoing event lost");
        ClannadCloseGate done=fresh();
        check(done.signal("initial",begin),"initial"); normal(done,begin);
        check(!done.requestFinalSample(finalAt),"completed gate got extra work");
        ClannadCloseGate cancelledFinal=attachedInitial();cancelledFinal.cancel();
        check(!cancelledFinal.requestFinalSample(finalAt),"cancelled got final");
        ClannadCloseGate rejectedFinal=attachedInitial();rejectedFinal.postRejected();
        check(!rejectedFinal.requestFinalSample(finalAt),"rejected got final");

        for (long delay : new long[]{0,7900,7950,7999}) {
            ClannadCloseGate g = fresh();
            check(g.signal("actual event", begin+delay), "on-time event rejected");
            normal(g,begin+delay);
            check(g.complete(begin+delay), "on-time close rejected "+delay);
            check(!g.complete(end), "late return accepted");
        }
        for (long late : new long[]{8000,8100,10000}) {
            ClannadCloseGate g = fresh();
            check(g.signal("initial", begin),"initial");
            sample(g,page,about,root,family,true,false,true,true,true,begin,begin+1);
            check(!g.signal("late destruction", begin+late), "late event posted "+late);
            check(!g.startSample(begin+late), "late observer read "+late);
            check(!g.complete(begin+late), "late destruction accepted "+late);
        }
        ClannadCloseGate late = fresh();
        check(late.signal("last event",end-1),"sample queued");
        sample(late,page,about,root,family,true,true,false,false,false,end-1,end);
        check(!late.complete(end-1) && !late.complete(end),"sample read past deadline");

        requirePending(new Object(),about,root,family,true,true,false,false,false,"页面观察对象已变化");
        requirePending(page,new Object(),root,family,true,true,false,false,false,"页面观察对象已变化");
        requirePending(page,about,new Object(),family,true,true,false,false,false,"页面观察对象已变化");
        requirePending(page,about,root,new Object(),true,true,false,false,false,"页面观察对象已变化");
        requirePending(page,about,root,family,false,true,false,false,false,"关于页未保持 RESUMED");
        requirePending(page,about,root,family,true,false,false,false,false,"页面还没有销毁（isFinishing=true）");
        requirePending(page,about,root,family,true,true,true,false,false,"页面视图仍挂在窗口上");
        requirePending(page,about,root,family,true,true,false,true,false,"页面仍持有窗口焦点");
        requirePending(page,about,root,family,true,true,false,false,true,"页面仍有动画运行中");

        ClannadCloseGate coalesced = fresh();
        check(coalesced.signal("initial",begin),"initial");
        check(!coalesced.signal("destroy callback",begin+1),"duplicate queued post");
        check(!coalesced.signal("detach callback",begin+2),"duplicate queued post");
        sample(coalesced,page,about,root,family,true,false,true,false,false,begin+3,begin+4);
        // Remaining time and condition waits alone must not create any new main post.
        for (long t=begin+4;t<begin+500;t+=100) {
            check(!coalesced.complete(t),"close falsely complete");
            check(coalesced.remaining(t)>0,"unexpected deadline");
            check(!coalesced.startSample(t),"polling generated extra main task");
        }
        check(coalesced.signal("real teardown event",begin+500),"fresh event missing");
        normal(coalesced,begin+500);
        check(coalesced.complete(begin+501),"actual event didn't complete");
        check(coalesced.signal("new focus owner",begin+502),"new event missing");
        check(!coalesced.complete(begin+502),"stale snapshot accepted after new event");
        sample(coalesced,page,about,root,family,true,true,false,true,false,begin+503,begin+504);
        check(!coalesced.complete(begin+504),"focused owner accepted");
        check(coalesced.diagnostics().contains("posts=3 samples=3"),"not event-driven");

        ClannadCloseGate noEvents = fresh();
        check(noEvents.signal("initial",begin),"initial");
        sample(noEvents,page,about,root,family,true,false,true,false,false,begin,begin+1);
        for (long t=begin+1;t<end;t+=100) {
            check(!noEvents.startSample(t) && !noEvents.complete(t),"clock wait produced measurement");
        }
        check(!noEvents.complete(end) && noEvents.diagnostics().contains("posts=1 samples=1"),
                "no-event timeout repeated samples");
        ClannadCloseGate overlapping = fresh();
        check(overlapping.signal("initial",begin) && overlapping.startSample(begin),"initial started");
        check(overlapping.signal("relevant event while sampling",begin+1),"new event lost");
        overlapping.observe(page,about,root,family,true,true,true,false,false,false,begin,begin+1);
        check(!overlapping.complete(begin+1),"stale snapshot accepted while new work queued");
        normal(overlapping,begin+2);
        check(overlapping.complete(begin+2),"fresh snapshot rejected");

        ClannadCloseGate cancelled = fresh();
        check(cancelled.signal("initial",begin),"initial");
        cancelled.cancel();
        check(!cancelled.startSample(begin+1),"cancelled task could inspect views");
        cancelled.observe(page,about,root,family,true,true,true,false,false,false,begin+1,begin+1);
        check(!cancelled.complete(begin+1) && cancelled.remaining(begin+1)==0
                && !cancelled.signal("late event",begin+1),"cancelled gate accepted an event");

        ClannadCloseGate blocked = fresh();
        check(blocked.signal("initial",begin),"initial");
        check(blocked.failure(end).equals("主线程未及时返回退出检查"),"queued timeout not reported");
        check(!blocked.startSample(end),"expired queued work read views");
        ClannadCloseGate rejected = fresh();
        check(rejected.signal("initial",begin),"initial");
        rejected.postRejected();
        check(!rejected.complete(begin) && rejected.remaining(begin)==0,"rejected post hidden");

        ClannadCloseGate noFresh = fresh();
        // A direct stale snapshot, without an actual post/sample after begin, cannot pass.
        noFresh.observe(page,about,root,family,true,true,true,false,false,false,1500,1500);
        check(!noFresh.complete(begin), "pre-start snapshot accepted");
    }
}
""" + model
        with tempfile.TemporaryDirectory() as folder:
            file = Path(folder) / "PassiveCloseProbe.java"
            file.write_text(code)
            subprocess.run(["java", str(file)], check=True, timeout=30)

    def test_passive_integration_keeps_real_back_and_original_gate(self):
        src = SOURCE.read_text()
        observer = SOURCE.with_name("ClannadPassiveCloseObserver.java").read_text()
        self.assertIn(
            "observer.register();\n                        touchClannad(page, first, true);\n"
            "                        if (animation) awaitMotion(family, true);\n"
            "                        else assertMotionDisabled(family);\n"
            "                        observer.beforeBack();\n                        device.pressBack();\n"
            "                        awaitResumed(about);\n                        awaitClannadClosed(observer);\n"
            '                        assertFalse("detached page still animating",', src)
        # No production/idle API, repeated main-post polling, or second Back.
        self.assertEqual(observer.count("main.post(sample)"), 1)
        self.assertIn("gate.wait(left);", observer)
        self.assertIn("postRequested(gate.requestFinalSample(now));", observer)
        self.assertIn("long left = gate.waitBudget(now);", observer)
        for forbidden in ("waitForIdle", "postDelayed", "SystemClock.sleep", "pressBack(", "activityIdle("):
            self.assertNotIn(forbidden, observer)
        for bound in ("registerActivityLifecycleCallbacks(this)", "root.addOnAttachStateChangeListener(this)",
                      "family.addOnAttachStateChangeListener(this)", "addOnWindowFocusChangeListener(this)",
                      "unregisterActivityLifecycleCallbacks(this)", "removeOnAttachStateChangeListener(this)",
                      "removeOnWindowFocusChangeListener(this)", "gate.cancel();", "main.removeCallbacks(sample)",
                      "page.isDestroyed()", "root.isAttachedToWindow()", "page.hasWindowFocus()",
                      "family.hasTransientState()", "resumed == about"):
            self.assertIn(bound, observer)

    def test_observer_actual_registration_cleanup_and_event_coalescing(self):
        """Execute the actual observer against a controlled host callback queue.

        These minimal API adapters model listener order/ownership and cancellation;
        they explicitly do not verify real Android framework lifecycle behavior.
        """
        stubs = {
            "android/os/Bundle.java": "package android.os; public class Bundle {}",
            "android/os/Looper.java": """
package android.os;
public class Looper { public static Looper getMainLooper() { return new Looper(); } }
""",
            "android/os/SystemClock.java": """
package android.os;
public class SystemClock { public static volatile long now; public static long elapsedRealtime(){return now;} }
""",
            "android/os/Handler.java": """
package android.os;
import java.util.*;
public class Handler {
    public static final ArrayDeque<Runnable> queue = new ArrayDeque<>();
    public static int posts;
    public static volatile boolean autoCleanup=true;
    public Handler(Looper l) {}
    public boolean post(Runnable r) {
        synchronized(queue){
            posts++;
            if(!autoCleanup || !(r instanceof java.util.concurrent.FutureTask)){
                queue.add(r);queue.notifyAll();return true;
            }
        }
        r.run(); // controlled successful main dispatch of cleanup in host fixture
        return true;
    }
    public void removeCallbacks(Runnable r) { synchronized(queue){queue.remove(r);} }
    public static int size(){ synchronized(queue){return queue.size();} }
    public static void awaitPost() throws InterruptedException {
        synchronized(queue) {
            long end=java.lang.System.currentTimeMillis()+1500;
            while(queue.isEmpty() && java.lang.System.currentTimeMillis()<end) queue.wait(10);
            if(queue.isEmpty())throw new AssertionError("initial post missing");
        }
    }
    public static void drain(){ for(;;){Runnable r; synchronized(queue){r=queue.poll();} if(r==null)return; r.run();} }
}
""",
            "android/app/Application.java": """
package android.app;
import java.util.*;
import android.os.Bundle;
public class Application {
  public final List<ActivityLifecycleCallbacks> listeners=new ArrayList<>();
  public boolean failUnregister;
  public int unregisterAttempts;
  public void registerActivityLifecycleCallbacks(ActivityLifecycleCallbacks c){listeners.add(c);}
  public void unregisterActivityLifecycleCallbacks(ActivityLifecycleCallbacks c){
      unregisterAttempts++;
      if(failUnregister)throw new IllegalStateException("controlled first removal failure");
      listeners.remove(c);
  }
  public void resume(Activity a){for(ActivityLifecycleCallbacks c:new ArrayList<>(listeners))c.onActivityResumed(a);}
  public void destroy(Activity a){for(ActivityLifecycleCallbacks c:new ArrayList<>(listeners))c.onActivityDestroyed(a);}
  public interface ActivityLifecycleCallbacks {
    void onActivityCreated(Activity a, Bundle b); void onActivityStarted(Activity a);
    void onActivityResumed(Activity a); void onActivityPaused(Activity a); void onActivityStopped(Activity a);
    void onActivitySaveInstanceState(Activity a, Bundle b); void onActivityDestroyed(Activity a);
  }
}
""",
            "android/app/Activity.java": """
package android.app;
import android.view.View;
public class Activity {
  public final Application app; public final View root=new View(), family=new View();
  public boolean destroyed, finishing, focus=true;
  public int reads;
  public Activity(Application app){this.app=app;}
  public Application getApplication(){return app;}
  public boolean isDestroyed(){reads++;return finishing || destroyed;}
  public boolean isFinishing(){return finishing;}
  public boolean hasWindowFocus(){return focus;}
  public View findViewById(int id){return id==1?root:family;}
}
""",
            "android/view/ViewTreeObserver.java": """
package android.view;
import java.util.*;
public class ViewTreeObserver {
  public interface OnWindowFocusChangeListener {void onWindowFocusChanged(boolean focused);}
  public final List<OnWindowFocusChangeListener> listeners=new ArrayList<>();
  public boolean reject;
  public boolean isAlive(){return true;}
  public void addOnWindowFocusChangeListener(OnWindowFocusChangeListener l){
      if(reject)throw new IllegalStateException("registration fixture failure"); listeners.add(l);
  }
  public void removeOnWindowFocusChangeListener(OnWindowFocusChangeListener l){listeners.remove(l);}
  public void focus(boolean f){for(OnWindowFocusChangeListener l:new ArrayList<>(listeners))l.onWindowFocusChanged(f);}
}
""",
            "android/view/View.java": """
package android.view;
import java.util.*;
public class View {
  public interface OnAttachStateChangeListener {
     void onViewAttachedToWindow(View v); void onViewDetachedFromWindow(View v);
  }
  public final List<OnAttachStateChangeListener> listeners=new ArrayList<>();
  public final ViewTreeObserver observer=new ViewTreeObserver();
  public boolean attached=true, motion;
  public View decor;
  public View getRootView(){return decor==null?this:decor;}
  public Object getWindowToken(){return attached?this:null;}
  public boolean isAttachedToWindow(){return attached;}
  public boolean hasTransientState(){return motion;}
  public void addOnAttachStateChangeListener(OnAttachStateChangeListener l){listeners.add(l);}
  public void removeOnAttachStateChangeListener(OnAttachStateChangeListener l){listeners.remove(l);}
  public ViewTreeObserver getViewTreeObserver(){return observer;}
  // The callback occurs before the attachment field changes: a queued fresh
  // main snapshot must see the final state, not the callback's transient state.
  public void detach(){for(OnAttachStateChangeListener l:new ArrayList<>(listeners))l.onViewDetachedFromWindow(this); attached=false;}
}
""",
            "androidx/test/platform/app/InstrumentationRegistry.java": """
package androidx.test.platform.app;
public class InstrumentationRegistry {
    public static Runnable beforeNextMainSync;
    public static InstrumentationRegistry getInstrumentation(){return new InstrumentationRegistry();}
    public void runOnMainSync(Runnable r){
        Runnable delay=beforeNextMainSync;beforeNextMainSync=null;if(delay!=null)delay.run();
        r.run();
    }
}
""",
            "androidx/test/runner/lifecycle/Stage.java": """
package androidx.test.runner.lifecycle; public enum Stage { RESUMED, STOPPED, DESTROYED }
""",
            "androidx/test/runner/lifecycle/ActivityLifecycleMonitorRegistry.java": """
package androidx.test.runner.lifecycle;
import android.app.Activity;
import java.util.*;
public class ActivityLifecycleMonitorRegistry {
    public static volatile Activity resumed;
    public static ActivityLifecycleMonitorRegistry getInstance(){return new ActivityLifecycleMonitorRegistry();}
    public Stage getLifecycleStageOf(Activity a){return a.destroyed?Stage.DESTROYED:Stage.STOPPED;}
    public Collection<Activity> getActivitiesInStage(Stage s){return resumed==null?Collections.emptyList():Collections.singletonList(resumed);}
}
""",
            "com/RobinNotBad/BiliClient/R.java": """
package com.RobinNotBad.BiliClient;
public class R { public static class id {public static final int codename_root=1, codename_dango_family=2;} }
""",
        }
        harness = """
package com.RobinNotBad.BiliClient.ui;
import android.app.*;
import android.os.*;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import java.util.concurrent.*;
class ObserverProbe {
    static void check(boolean ok,String msg){if(!ok)throw new AssertionError(msg);}
    static void cleaned(Activity page,Application app){
        check(app.listeners.isEmpty() && page.root.listeners.isEmpty()
            && page.family.listeners.isEmpty() && page.root.observer.listeners.isEmpty()
            && Handler.size()==0,"observers or main callbacks leaked");
    }
    static ClannadPassiveCloseObserver observer(Activity page,Activity about){
        return new ClannadPassiveCloseObserver(page,about,page.root,page.family);
    }
    static FutureTask<String> start(ClannadPassiveCloseObserver watch,int time) throws Exception {
        SystemClock.now=time;
        FutureTask<String> task=new FutureTask<>(()->watch.awaitClosed(time));
        Thread thread=new Thread(task); thread.setDaemon(true);thread.start();
        Handler.awaitPost(); return task;
    }
    static void clockWake(ClannadPassiveCloseObserver watch,long time) throws Exception {
        // Model the timed condition wake without sleeping for the 7.5s Android
        // deadline. This is a host scheduler control, not a lifecycle event.
        java.lang.reflect.Field field=ClannadPassiveCloseObserver.class.getDeclaredField("gate");
        field.setAccessible(true);
        Object gate=field.get(watch);
        synchronized(gate){SystemClock.now=time;gate.notifyAll();}
    }
    public static void main(String[] args) throws Exception {
        Application app=new Application();
        Activity page=new Activity(app),about=new Activity(app);
        page.root.observer.reject=true; // fail after lifecycle/root/family were registered
        boolean failed=false;
        try(ClannadPassiveCloseObserver watch=observer(page,about)){watch.register();}
        catch(AssertionError expected){failed=true;}
        check(failed,"partial registration failure did not fail");
        cleaned(page,app);
        page.root.observer.reject=false;
        int posts=Handler.posts;
        try(ClannadPassiveCloseObserver watch=observer(page,about)){
            // Synthetic registration delay consumes old motion, proving why the
            // actual fixture must register before its fresh final long-hold.
            page.family.motion=true;
            androidx.test.platform.app.InstrumentationRegistry.beforeNextMainSync=()->{
                SystemClock.now+=2000;page.family.motion=false;
            };
            watch.register();
            check(!page.family.motion,"registration delay control didn't expire old motion");
            page.family.motion=true; // fresh actual-hold witness is in the device fixture
            watch.beforeBack();
            check(page.family.motion,"pure beforeBack consumed fresh motion");
            ActivityLifecycleMonitorRegistry.resumed=about;
            page.focus=false;
            app.resume(about); // before the gate starts: no main post
            check(Handler.posts==posts,"pre-start event scheduled");
            int began=(int)SystemClock.now+100;
            FutureTask<String> result=start(watch,began);
            Handler.drain();
            check(!result.isDone() && Handler.size()==0,"still-attached page accepted");
            check(Handler.posts==posts+1,"not one initial sample");
            SystemClock.now=began+200;
            page.destroyed=true;
            page.family.motion=false;
            app.destroy(page);
            page.root.detach();page.family.detach();page.root.observer.focus(false);
            check(Handler.size()==1 && Handler.posts==posts+2,"callbacks weren't coalesced");
            Handler.drain();
            check(result.get(1,TimeUnit.SECONDS)==null,"actual teardown rejected");
        }
        cleaned(page,app);
        SystemClock.now=0; // independent virtual-clock fixture
        Activity second=new Activity(app),anotherAbout=new Activity(app);
        FutureTask<String> cancelled;
        int reads;
        try(ClannadPassiveCloseObserver watch=observer(second,anotherAbout)){
            watch.register(); watch.beforeBack();
            ActivityLifecycleMonitorRegistry.resumed=anotherAbout;
            cancelled=start(watch,1000);
            reads=second.reads;
        }
        cleaned(second,app);
        Handler.drain();
        check(cancelled.get(1,TimeUnit.SECONDS).equals("退出观察已取消")
            && second.reads==reads,"cancelled queued callback did not retire");
        Activity third=new Activity(app),thirdAbout=new Activity(app);
        try(ClannadPassiveCloseObserver watch=observer(third,thirdAbout)){
            watch.register();watch.beforeBack();
            ActivityLifecycleMonitorRegistry.resumed=thirdAbout;
            FutureTask<String> late=start(watch,2000);
            reads=third.reads;
            // Initial snapshot queued within budget, but main queue runs only after 8.1s.
            SystemClock.now=10100;
            third.destroyed=true;third.focus=false;third.root.attached=false;
            Handler.drain();
            check(late.get(1,TimeUnit.SECONDS)!=null && third.reads==reads,
                "late callback inspected or accepted actual state");
        }
        cleaned(third,app);

        SystemClock.now=0; // the same observed no-event gap, controlled in host only
        for (boolean silentlyDetached : new boolean[]{true,false}) {
            Activity silent=new Activity(app),silentAbout=new Activity(app);
            silent.root.decor=new android.view.View();
            silent.root.decor.attached=false;
            try(ClannadPassiveCloseObserver watch=observer(silent,silentAbout)){
                watch.register();watch.beforeBack();
                ActivityLifecycleMonitorRegistry.resumed=silentAbout;
                silent.destroyed=true;silent.focus=false;silent.root.attached=true;
                int initialPosts=Handler.posts;
                FutureTask<String> result=start(watch,1000);
                Handler.drain();
                check(!result.isDone() && Handler.size()==0 && Handler.posts==initialPosts+1,
                      "initial attached sample");
                long last=1000+8000-ClannadCloseGate.FINAL_SAMPLE_LEAD_MS;
                if(silentlyDetached){
                    // The independent gate must discover actual closed state even
                    // when no listener notification arrives in this host control.
                    silent.root.attached=false;silent.family.attached=false;
                }
                clockWake(watch,last);
                Handler.awaitPost();
                check(Handler.posts==initialPosts+2 && Handler.size()==1,"one final actual post");
                Handler.drain();
                if(silentlyDetached){
                    check(result.get(1,TimeUnit.SECONDS)==null,"silent exact close missed");
                }else{
                    check(!result.isDone(),"attached final sample accepted");
                    check(watch.diagnostics().contains("stage=DESTROYED reported=true")
                            && watch.diagnostics().contains("rootAttached=true focused=false rootToken=true decorAttached=false decorToken=false"),
                          "lost independent root and decor evidence");
                    clockWake(watch,9000);
                    check(result.get(1,TimeUnit.SECONDS).equals("页面视图仍挂在窗口上"),
                          "still attached at final observation not red");
                }
                check(Handler.posts==initialPosts+2 && Handler.size()==0,"extra final post");
            }
            cleaned(silent,app);
            SystemClock.now=0;
        }

        // BaseActivity.isDestroyed() also returns true on finish(), before actual destruction.
        Activity retiring=new Activity(app),host=new Activity(app);
        try(ClannadPassiveCloseObserver watch=observer(retiring,host)){
            watch.register();watch.beforeBack();
            ActivityLifecycleMonitorRegistry.resumed=host;
            retiring.focus=false;retiring.finishing=true;
            retiring.root.attached=false;retiring.family.attached=false;
            FutureTask<String> result=start(watch,1000);
            Handler.drain();
            check(watch.diagnostics().contains("pending=页面还没有销毁"),
                  "finishing alone accepted as destroyed");
            retiring.destroyed=true;
            app.destroy(retiring);
            Handler.drain();
            check(result.get(1,TimeUnit.SECONDS)==null,"actual destroyed page rejected");
        }
        cleaned(retiring,app);
        SystemClock.now=0;

        Activity cleanupFail=new Activity(app), cleanupAbout=new Activity(app);
        int attempts=app.unregisterAttempts;
        app.failUnregister=true;
        boolean cleanupRejected=false;
        try(ClannadPassiveCloseObserver watch=observer(cleanupFail,cleanupAbout)){
            watch.register();
        } catch(AssertionError error) {
            cleanupRejected=error.getMessage().equals("退出观察清理失败");
        }
        check(cleanupRejected&&app.unregisterAttempts==attempts+1,"first unregistration failure hidden");
        check(cleanupFail.root.listeners.isEmpty() && cleanupFail.family.listeners.isEmpty()
                && cleanupFail.root.observer.listeners.isEmpty(),"first failure prevented later listener cleanup");
        int afterFailure=Handler.posts;
        app.resume(cleanupAbout); // first listener still present if unregistration API failed
        check(Handler.posts==afterFailure && Handler.size()==0,"cancelled residual listener created a sample");
        app.failUnregister=false;app.listeners.clear(); // synthetic fixture cleanup

        Activity timeoutPage=new Activity(app), timeoutAbout=new Activity(app);
        Handler.autoCleanup=false;
        AssertionError original=new AssertionError("original strict red");
        try(ClannadPassiveCloseObserver watch=observer(timeoutPage,timeoutAbout)){
            watch.register();
            throw original;
        } catch(AssertionError error) {
            check(error==original && error.getSuppressed().length==1
                    && error.getSuppressed()[0].getMessage().equals("退出观察清理超时"),
                "cleanup timeout replaced original strict failure");
        }
        check(Handler.size()==1,"deferred cleanup discarded");
        Handler.autoCleanup=true;Handler.drain();
        cleaned(timeoutPage,app);

        Activity otherwisePass=new Activity(app),passAbout=new Activity(app);
        Handler.autoCleanup=false;
        boolean timeoutRejected=false;
        try(ClannadPassiveCloseObserver watch=observer(otherwisePass,passAbout)){
            watch.register();
        } catch(AssertionError error) {
            timeoutRejected=error.getMessage().equals("退出观察清理超时");
        }
        check(timeoutRejected,"cleanup timeout falsely passed successful body");
        Handler.autoCleanup=true;Handler.drain();
        cleaned(otherwisePass,app);
    }
}
"""
        with tempfile.TemporaryDirectory() as folder:
            base = Path(folder)
            for rel, text in stubs.items():
                file = base / rel
                file.parent.mkdir(parents=True, exist_ok=True)
                file.write_text(text)
            package = base / "com/RobinNotBad/BiliClient/ui"
            package.mkdir(parents=True, exist_ok=True)
            for name in ("ClannadCloseGate.java", "ClannadPassiveCloseObserver.java"):
                (package / name).write_bytes(SOURCE.with_name(name).read_bytes())
            (package / "ObserverProbe.java").write_text(harness)
            classes = base / "classes"
            classes.mkdir()
            subprocess.run(["java", "-m", "jdk.compiler/com.sun.tools.javac.Main",
                            "-source", "11", "-target", "11", "-d", str(classes),
                            *map(str, base.rglob("*.java"))], check=True, timeout=30)
            subprocess.run(["java", "-cp", str(classes),
                            "com.RobinNotBad.BiliClient.ui.ObserverProbe"], check=True, timeout=30)
