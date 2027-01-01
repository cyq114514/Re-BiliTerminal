"""Exercise the exact test-only blocker diagnostic over a synthetic accessibility registry.

Call-order comparison uses the pre-diagnostic predicates. This is host evidence,
not Android, compositor, or real input evidence.
"""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2] / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui"
SORT = ROOT / "PlayerMoreSortTouch.java"
EVIDENCE = ROOT / "OfflineFeedDeviceEvidence.java"
PLAYBACK = ROOT / "OfflineFeedPlaybackDeviceTest.java"


def section(source, start, end):
    first = source.index(start)
    return source[first:source.index(end, first)]


class OfflineBlockerOwnerProbeTest(unittest.TestCase):
    def test_scope(self):
        playback = PLAYBACK.read_text()
        self.assertEqual(playback.count("finishBlocker(inst, cover, playing, round && !highZoom);"), 1)
        self.assertEqual(playback.count("exercisePausedResume(inst,ctx,playing,round && !highZoom);"), 1)
        self.assertEqual(playback.count("finishBlocker(inst, blocker, a, diagnoseRoundLowZoom)"), 1)
        finish = section(EVIDENCE.read_text(), "    static void finishBlocker(", "    // BEGIN OFFLINE BLOCKER REGISTRY")
        self.assertIn("finishBlocker(inst, blocker, feed, false);", finish)
        self.assertIn("if (Build.VERSION.SDK_INT != 30)", finish)
        self.assertEqual(finish.count("await(3000,"), 1)
        self.assertEqual(finish.count("SystemClock.uptimeMillis() + 3000"), 1)
        self.assertEqual(finish.count("SystemClock.sleep(90)"), 1)
        self.assertEqual(finish.count("windows.ui.getWindows()"), 1)
        self.assertNotIn("getRootInActiveWindow", finish)
        self.assertNotIn("capture(", finish)
        self.assertIn('failure="offline feed did not recover its active application window"', finish)

    def test_paused_cleanup_preserves_first_failure(self):
        body = PLAYBACK.read_text().split('LocalListActivity blocker=openBackgroundBlocker(inst,a,"paused");')[1]
        header = section(body, 'try (AutoCloseable cleanup=', 'assertTrue("actively paused')
        program = """
class OfflineFeedDeviceEvidence {
    static int calls;
    static AssertionError failure;
    static void finishBlocker(int inst,int blocker,int a,boolean trace){
        calls++;
        if(!trace)throw new AssertionError("lost diagnostic scope");
        if(failure!=null)throw failure;
    }
    static void exercise(AssertionError first) throws Exception {
        int inst=1,blocker=2,a=3;
        boolean diagnoseRoundLowZoom=true;
""" + header + """
            if(first!=null)throw first;
        }
    }
    public static void main(String[] args) throws Exception {
        for(int i=0;i<4;i++){
            calls=0;
            AssertionError first=(i&1)==0?null:new AssertionError("retirement");
            failure=(i&2)==0?null:new AssertionError("owner");
            AssertionError actual=null;
            try{exercise(first);}catch(AssertionError e){actual=e;}
            if(calls!=1||actual!=(first!=null?first:failure))throw new AssertionError("primary");
            if(i==3&&(actual.getSuppressed().length!=1||actual.getSuppressed()[0]!=failure))
                throw new AssertionError("secondary");
        }
    }
}"""
        with tempfile.TemporaryDirectory() as temp:
            filename = Path(temp) / "OfflineFeedDeviceEvidence.java"
            filename.write_text(program)
            subprocess.run(["java",str(filename)],check=True,timeout=30)

    def test_exact_java_predicates_and_call_order(self):
        sort = SORT.read_text()
        probe = section(sort, "    // BEGIN OFFLINE BLOCKER OWNER PROBE", "    // END OFFLINE BLOCKER OWNER PROBE")
        observe = section(sort, "    private static int observeWindow(", "    @androidx.annotation.RequiresApi(21)")
        current = section(sort, "    public static int currentWindow(", "    public static int ownedWindow(")
        evidence = section(EVIDENCE.read_text(), "    static void finishBlocker(", "    // END OFFLINE BLOCKER REGISTRY PROBE")
        program = r'''
import java.util.*;
class OfflineBlockerProbe {
  static final List<String> events = new ArrayList<>();
  static void need(boolean value, String what){if(!value)throw new AssertionError(what);}
  static void reset(){events.clear();SystemClock.now=0;}
  static class Build {static class VERSION {static int SDK_INT=30;}}
  static class SystemClock {
    static long now;
    static long uptimeMillis(){events.add("time");return now;}
    static void sleep(long duration){need(duration==90,"sleep changed");events.add("sleep");now+=duration;}
  }
  static class android { static class view { static class accessibility {
    static class AccessibilityWindowInfo {
      static final int TYPE_APPLICATION=1;
      final int id,type; final boolean active,focused;
      AccessibilityWindowInfo(int id,boolean active,boolean focused,int type){
        this.id=id;this.active=active;this.focused=focused;this.type=type;
      }
      int getId(){events.add("id:"+id);return id;}
      boolean isActive(){events.add("active:"+id);return active;}
      boolean isFocused(){events.add("focused:"+id);return focused;}
      int getType(){events.add("type:"+id);return type;}
      void recycle(){events.add("recycleWindow:"+id);}
    }
  }}}
  static class AccessibilityNodeInfo {
    final int id;final String pkg;final boolean fresh,visible;
    AccessibilityNodeInfo(int id,String pkg,boolean fresh,boolean visible){this.id=id;this.pkg=pkg;this.fresh=fresh;this.visible=visible;}
    boolean refresh(){events.add("refresh");return fresh;}
    int getWindowId(){events.add("nodeId");return id;}
    String getPackageName(){events.add("package");return pkg;}
    boolean isVisibleToUser(){events.add("visible");return visible;}
    void recycle(){events.add("recycleNode");}
  }
  static class View {
    boolean attached=true;
    boolean isAttachedToWindow(){return attached;}
    boolean isShown(){return true;}
    boolean hasWindowFocus(){return true;}
    Object getWindowToken(){return this;}
    AccessibilityNodeInfo createAccessibilityNodeInfo(){throw new AssertionError("unexpected detail read");}
  }
  static class Window {
    final View decor=new View();
    View getDecorView(){return decor;}
  }
  static class Activity {
    final Window window=new Window();boolean focus=true,destroyed=false;
    String getPackageName(){events.add("activityPackage");return "fixture";}
    Window getWindow(){return window;}
    boolean hasWindowFocus(){return focus;}
    boolean isFinishing(){return destroyed;}
    boolean isDestroyed(){return destroyed;}
    void finish(){events.add("finish");destroyed=true;window.decor.attached=false;}
  }
  static class Instrumentation {
    final int[] decors; final AccessibilityNodeInfo[] nodes;
    final List<android.view.accessibility.AccessibilityWindowInfo> windows;
    int di=0,ni=0;
    final UiAutomation ui=new UiAutomation(this);
    Instrumentation(int[] d,AccessibilityNodeInfo[] n,List<android.view.accessibility.AccessibilityWindowInfo>w){
      decors=d;nodes=n;windows=w;
    }
    UiAutomation getUiAutomation(){return ui;}
    void runOnMainSync(Runnable r){events.add("unexpectedMainSync");r.run();}
  }
  static class UiAutomation {
    final Instrumentation i;
    UiAutomation(Instrumentation i){this.i=i;}
    AccessibilityNodeInfo getRootInActiveWindow(){events.add("root");return i.nodes[Math.min(i.ni++,i.nodes.length-1)];}
    List<android.view.accessibility.AccessibilityWindowInfo> getWindows(){events.add("windows");return i.windows;}
  }
  static class RoundEntryWindows implements AutoCloseable {
    final UiAutomation ui;
    RoundEntryWindows(Instrumentation i){events.add("open");ui=i.getUiAutomation();}
    void refreshObserver(){events.add("refreshObserver");}
    public void close(){events.add("close");}
  }
  interface Check {boolean get();}
  static void main(Runnable action){events.add("main");action.run();}
  static boolean await(long timeout,Check c){need(timeout==3000,"pre-wait changed");events.add("preWait");return c.get();}
  static void assertTrue(String msg,boolean value){need(value,msg);}
  static void fail(String message){throw new AssertionError(message);}

  static class PlayerMoreSortTouch {
    static int decorWindow(Instrumentation i,Activity a){events.add("decor");return i.decors[Math.min(i.di++,i.decors.length-1)];}
    static class InteractiveWindows21 {
      static int observe(Instrumentation i,Activity a,int d,int x,StringBuilder b,Object ignored){
        throw new AssertionError("unexpected interactive diagnostic query");
      }
    }
    OWNER_SOURCE
    OBSERVE_SOURCE
    CURRENT_SOURCE
  }
  EVIDENCE_SOURCE

  // Pre-diagnostic exact SDK30 ownership and registry decisions.
  static int priorOwner(Instrumentation i,Activity a) {
    int decor=PlayerMoreSortTouch.decorWindow(i,a);
    AccessibilityNodeInfo node=i.getUiAutomation().getRootInActiveWindow();
    try {
      boolean fresh=node!=null&&node.refresh();
      int active=node==null?-1:node.getWindowId();
      boolean app=node!=null&&a.getPackageName().contentEquals(node.getPackageName()==null?"":node.getPackageName());
      boolean visible=node!=null&&node.isVisibleToUser();
      boolean stable=fresh&&decor>=0&&active==decor&&app&&visible&&PlayerMoreSortTouch.decorWindow(i,a)==decor;
      return stable?decor:-1;
    }finally{if(node!=null)node.recycle();}
  }
  static boolean priorRegistry(Instrumentation i,Activity feed,int owner,
                               List<android.view.accessibility.AccessibilityWindowInfo> snapshot){
    for(android.view.accessibility.AccessibilityWindowInfo w:snapshot)
      if(owner>=0&&w.getId()==owner&&w.isActive()&&w.isFocused()
          &&w.getType()==android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION
          &&priorOwner(i,feed)==owner)return true;
    return false;
  }
  static void priorFinish(Instrumentation inst,Activity blocker,Activity feed){
    if(Build.VERSION.SDK_INT!=30){main(blocker::finish);return;}
    try(RoundEntryWindows windows=new RoundEntryWindows(inst)){
      main(blocker::finish);
      assertTrue("covering cache screen did not retire",await(3000,()->
          blocker.isDestroyed()&&!blocker.getWindow().getDecorView().isAttachedToWindow()
          &&feed.hasWindowFocus()&&!feed.isFinishing()&&!feed.isDestroyed()));
      long deadline=SystemClock.uptimeMillis()+3000;
      do{
        int owner=priorOwner(inst,feed);
        List<android.view.accessibility.AccessibilityWindowInfo> snapshot=windows.ui.getWindows();
        try{if(priorRegistry(inst,feed,owner,snapshot))return;}
        finally{for(android.view.accessibility.AccessibilityWindowInfo w:snapshot)w.recycle();}
        SystemClock.sleep(90);
      }while(SystemClock.uptimeMillis()<deadline);
      fail("offline feed did not recover its active application window");
    }
  }
  static AccessibilityNodeInfo node(int id,String pkg,boolean fresh,boolean visible){return new AccessibilityNodeInfo(id,pkg,fresh,visible);}
  static android.view.accessibility.AccessibilityWindowInfo win(int id,boolean active,boolean focused,int type){
    return new android.view.accessibility.AccessibilityWindowInfo(id,active,focused,type);
  }
  static Instrumentation fixture(int[] d,AccessibilityNodeInfo n,List<android.view.accessibility.AccessibilityWindowInfo>w){
    return new Instrumentation(d,new AccessibilityNodeInfo[]{n},w);
  }
  static void checkOwner(int[] d,AccessibilityNodeInfo n,int want,String reason){
    reset();int prior=priorOwner(fixture(d,n,List.of()),new Activity());List<String> old=List.copyOf(events);
    need(prior==want,"oracle owner result");
    reset();int plain=PlayerMoreSortTouch.currentWindow(fixture(d,n,List.of()),new Activity());
    need(plain==prior&&events.equals(old),"plain owner reads "+reason);
    reset();PlayerMoreSortTouch.BlockerOwnerProbe p=new PlayerMoreSortTouch.BlockerOwnerProbe();
    int actual=PlayerMoreSortTouch.currentWindow(fixture(d,n,List.of()),new Activity(),p);
    need(actual==prior&&events.equals(old),"probed owner reads "+reason);
    need(p.result.name().equals(reason),"observed reason "+p.result);
  }
  static void checkRegistry(int owner,List<android.view.accessibility.AccessibilityWindowInfo>w,
                            int[] d,AccessibilityNodeInfo n,String stage,String suffix){
    reset();boolean prior=priorRegistry(fixture(d,n,w),new Activity(),owner,w);List<String> old=List.copyOf(events);
    reset();BlockerStage plain=scanBlockerWindows(fixture(d,n,w),new Activity(),owner,w,null);
    need((plain==BlockerStage.PROVED)==prior&&events.equals(old),"plain registry sequence "+stage);
    reset();BlockerTrace trace=new BlockerTrace();trace.initial.result=PlayerMoreSortTouch.BlockerOwnerResult.ROOT_MISSING;
    BlockerStage actual=scanBlockerWindows(fixture(d,n,w),new Activity(),owner,w,trace);
    need((actual==BlockerStage.PROVED)==prior&&actual.name().equals(stage)&&events.equals(old),"probed registry "+stage);
    if(!prior){trace.rejected(actual);need(trace.describe("original").equals("original [blocker-owner-v1 polls=1 "+suffix+"=1]"),"fixed receipt "+suffix);}
    else need(trace.describe("original").equals("original"),"successful registry emitted receipt");
  }
  static String finish(boolean old,boolean diagnostic,Instrumentation inst,boolean focus){
    Activity feed=new Activity();feed.focus=focus;
    try{
      if(old)priorFinish(inst,new Activity(),feed);
      else finishBlocker(inst,new Activity(),feed,diagnostic);
      return "PASS";
    }catch(AssertionError failure){return failure.getMessage();}
  }
  static void checkFinish(int sdk,boolean focus,AccessibilityNodeInfo n,int[] d,
      List<android.view.accessibility.AccessibilityWindowInfo>w,String wantSuffix){
    Build.VERSION.SDK_INT=sdk;
    reset();String original=finish(true,false,fixture(d,n,w),focus);List<String> old=List.copyOf(events);
    reset();String plain=finish(false,false,fixture(d,n,w),focus);
    need(plain.equals(original)&&events.equals(old),"plain finish differs");
    reset();String observed=finish(false,true,fixture(d,n,w),focus);
    need(observed.equals(original+wantSuffix)&&events.equals(old),"diagnostic changed original finish or reads");
    if(!wantSuffix.isEmpty())need(Collections.frequency(events,"windows")==34&&Collections.frequency(events,"sleep")==34,"original poll count");
  }
  public static void main(String[] args){
    AccessibilityNodeInfo ok=node(43,"fixture",true,true),foreign=node(43,"other",true,true);
    checkOwner(new int[]{43},null,-1,"ROOT_MISSING");
    checkOwner(new int[]{43},node(43,"fixture",false,true),-1,"ROOT_STALE");
    checkOwner(new int[]{-1},ok,-1,"DECOR_UNDEFINED");
    checkOwner(new int[]{43},node(44,"fixture",true,true),-1,"WINDOW_MISMATCH");
    checkOwner(new int[]{43},foreign,-1,"FOREIGN_ROOT");
    checkOwner(new int[]{43},node(43,"fixture",true,false),-1,"ROOT_HIDDEN");
    checkOwner(new int[]{43,44},ok,-1,"DECOR_CHANGED");
    checkOwner(new int[]{43,43},ok,43,"PROVED");
    var eligible=win(43,true,true,1);
    checkRegistry(-1,List.of(eligible),new int[]{43},ok,"INITIAL_OWNER","initial_ROOT_MISSING");
    checkRegistry(43,List.of(win(44,true,true,1)),new int[]{43},ok,"REGISTRY_MISSING","REGISTRY_MISSING");
    checkRegistry(43,List.of(win(43,false,true,1)),new int[]{43},ok,"REGISTRY_INACTIVE","REGISTRY_INACTIVE");
    checkRegistry(43,List.of(win(43,true,false,1)),new int[]{43},ok,"REGISTRY_UNFOCUSED","REGISTRY_UNFOCUSED");
    checkRegistry(43,List.of(win(43,true,true,2)),new int[]{43},ok,"REGISTRY_NON_APPLICATION","REGISTRY_NON_APPLICATION");
    checkRegistry(43,List.of(eligible),new int[]{43},null,"RECHECK_OWNER","recheck_ROOT_MISSING");
    checkRegistry(43,List.of(eligible),new int[]{44},node(44,"fixture",true,true),"RECHECK_OWNER","recheck_OTHER_PROVED_OWNER");
    checkRegistry(43,List.of(eligible,win(43,false,true,1)),new int[]{43},null,"RECHECK_OWNER","recheck_ROOT_MISSING");
    checkRegistry(43,List.of(eligible,eligible),new int[]{43,44,43,43},ok,"PROVED","");
    checkRegistry(43,List.of(eligible,win(44,true,true,1)),new int[]{43},ok,"PROVED","");
    // Exact original 34 poll timeout (fake monotonic clock), no extra query or gesture.
    checkFinish(30,true,null,new int[]{43},List.of(eligible)," [blocker-owner-v1 polls=34 initial_ROOT_MISSING=34]");
    checkFinish(30,true,ok,new int[]{43},List.of(win(43,true,false,1))," [blocker-owner-v1 polls=34 REGISTRY_UNFOCUSED=34]");
    // Stale ROOT_HIDDEN triggers exactly one observer refresh; persistent hidden root still fails closed.
    Build.VERSION.SDK_INT=30;
    AccessibilityNodeInfo hidden=node(43,"fixture",true,false);
    reset();String hiddenResult=finish(false,true,fixture(new int[]{43},hidden,List.of(eligible)),true);
    need(hiddenResult.equals("offline feed did not recover its active application window [blocker-owner-v1 polls=34 initial_ROOT_HIDDEN=34]"),"persistent ROOT_HIDDEN failed closed");
    need(Collections.frequency(events,"refreshObserver")==1,"persistent ROOT_HIDDEN refreshed exactly once");
    reset();
    Instrumentation recovers=new Instrumentation(new int[]{43},new AccessibilityNodeInfo[]{hidden,ok,ok},List.of(eligible));
    String recoveredResult=finish(false,true,recovers,true);
    need(recoveredResult.equals("PASS"),"refreshed visible root recovers");
    need(Collections.frequency(events,"refreshObserver")==1,"recovered ROOT_HIDDEN refreshed exactly once");
    checkFinish(30,true,ok,new int[]{43},List.of(eligible),"");
    checkFinish(30,false,ok,new int[]{43},List.of(eligible),"");
    for(int sdk:new int[]{19,21,28,29,31})checkFinish(sdk,true,ok,new int[]{43},List.of(eligible),"");
    BlockerTrace cap=new BlockerTrace();
    for(int i=0;i<35;i++)cap.rejected(BlockerStage.REGISTRY_MISSING);
    need(cap.describe("original").equals("original"),"out-of-bound receipt");
    System.out.println("offline blocker: 8 owner, 10 registry, 9 full path + overflow controls");
  }
}
'''
        for marker, fragment in (("OWNER_SOURCE", probe), ("OBSERVE_SOURCE", observe),
                                 ("CURRENT_SOURCE", current), ("EVIDENCE_SOURCE", evidence)):
            program = program.replace(marker, fragment, 1)
        with tempfile.TemporaryDirectory() as temp:
            filename = Path(temp) / "OfflineBlockerProbe.java"
            filename.write_text(program)
            subprocess.run(["java", str(filename)], check=True, timeout=45)


if __name__ == "__main__":
    unittest.main()
