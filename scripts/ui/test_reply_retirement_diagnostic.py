"""API29 failure-only dump observations: real parser negative controls, not device evidence."""
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
UI = ROOT / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui"


class ReplyRetirementDiagnosticTest(unittest.TestCase):
    def test_actual_dump_parser(self):
        source = (UI / "ReplyRetirementDumpEvidence.java").read_text()
        source = re.sub(r"^package [^;]+;\n", "", source, count=1, flags=re.M)
        program = source + r'''
class ReplyRetirementControls {
    static final String HOST=ReplyRetirementDumpEvidence.HOST;
    static final String PKG=ReplyRetirementDumpEvidence.PKG;
    static final String WMS="WINDOW MANAGER WINDOWS (dumpsys window windows)\n";
    static final String END="\nRB_REPLY_DUMP_RC=0\n";
    static final String FOOT="  mGlobalConfiguration={fixture}\n  mHasPermanentDpad=false\n";
    static final String INPUT="INPUT MANAGER (dumpsys input)\nInput Dispatcher State:\n"+
        "  DispatchEnabled: true\n  DispatchFrozen: false\n  FocusedDisplayId: 0\n"+
        "  FocusedWindows:\n    displayId=0, name='"+HOST+"'\n"+
        "  TouchStates: <no displays touched>\n  Display: 0\n    Windows:\n";
    static final String MONITORS="  Monitors: <none>\n";
    static final int[] BOUNDS={0,1794,1080,1920};
    static String wm(int i,String name,String pkg,int uid,String type){
        return "  Window #"+i+" Window{abc"+i+" u0 "+name+"}:\n"+
            "    mDisplayId=0 stackId=0 mSession=fixture mClient=fixture\n"+
            "    mOwnerUid="+uid+" mShowToOwnerOnly=false package="+pkg+" appop=NONE\n"+
            "    mAttrs={(0,0)(fillxfill) sim={adjust=pan} ty="+type+" fmt=TRANSLUCENT\n"+
            "      fl=FAKE\n    mHasSurface=true isReadyForDisplay()=true mWindowRemovalAllowed=false\n"+
            "    isOnScreen=true\n    isVisible=true\n";
    }
    static String in(int i,String name,int uid,boolean focus,String type,String box,String region){
        return "      "+i+": name='"+name+"', displayId=0, portalToDisplayId=-1, paused=false, hasFocus="+focus+
            ", hasWallpaper=false, visible=true, canReceiveKeys="+focus+", flags=0x00000000, type=0x"+type+
            ", layer=1, frame="+box+", globalScale=1.000000, windowScale=(1.000000,1.000000), touchableRegion="+
            region+", inputFeatures=0x00000000, ownerPid=200, ownerUid="+uid+", dispatchingTimeout=5000.000ms\n";
    }
    static void eq(Object expected,Object got){if(!expected.equals(got))throw new AssertionError(expected+" != "+got);}
    static void wmBad(String raw){eq(-1,ReplyRetirementDumpEvidence.navigationWindowUid(raw,12345));}
    static String observe(String raw){return ReplyRetirementDumpEvidence.input(raw,12345,10101,1080,1920,540,400,1400,BOUNDS);}
    static void bad(String raw){eq("UNKNOWN",observe(raw));}
    public static void main(String[] args){
        String w1=wm(0,"NavigationBar0","com.android.systemui",10101,"NAVIGATION_BAR");
        String w2=wm(1,HOST,PKG,12345,"BASE_APPLICATION");
        String w=WMS+w1+w2+FOOT+END;
        eq(10101,ReplyRetirementDumpEvidence.navigationWindowUid(w,12345));
        for(String malformed:new String[]{
            w.replace("com.android.systemui","SECRET"), w.replace("mOwnerUid=10101","mOwnerUid=12345"),
            w.replace("ty=NAVIGATION_BAR","ty=SYSTEM_ALERT"), w.replace("isVisible=true","isVisible=false"),
            w.replace("mDisplayId=0","mDisplayId=1"),w.replace("mOwnerUid=10101","mOwnerUid=10101\n    mOwnerUid=10101"),
            w.replace("Window #1","Window #0"),w.replace("abc1","abc0"),w.replace(HOST,"unknown"),
            WMS+w1+FOOT+END,WMS+w1+w2+wm(2,"NavigationBar0","com.android.systemui",10101,"NAVIGATION_BAR")+FOOT+END,
            WMS+w1+w2+FOOT+wm(2,"SECRET","third.party",11111,"BASE_APPLICATION")+END,
            w.replace(FOOT,""),w.replace(END,""),w.replace("RC=0","RC=1"),w+END,w.replace(END,"\nDUMP TIMEOUT"+END),
            w.replace("mHasPermanentDpad","unknown"),w.replace(" isReadyForDisplay()=true"," isReadyForDisplay()=false"),
        })wmBad(malformed);
        String nav=in(0,"NavigationBar0",10101,false,"000007e3","[0,1794][1080,1920]","[0,1794][1080,1920]");
        String host=in(1,HOST,12345,true,"00000001","[0,0][1080,1920]","[0,0][1080,1794]");
        String v=INPUT+nav+host+MONITORS+END;
        String disjoint="inputNavFrameEqualsRegistry=true inputNavSwipeIntersection=NO";
        String overlap="inputNavFrameEqualsRegistry=true inputNavSwipeIntersection=YES";
        eq(disjoint,observe(v));
        // Complete rectangle intersection (not merely nav frame position):
        eq(overlap,observe(v.replace("touchableRegion=[0,1794][1080,1920]","touchableRegion=[539,1399][541,1401]")));
        eq(overlap,observe(v.replace("touchableRegion=[0,1794][1080,1920]","touchableRegion=[540,400][541,401]|[0,1794][1080,1920]")));
        eq(disjoint,observe(v.replace("touchableRegion=[0,1794][1080,1920]","touchableRegion=[0,0][540,1794]|[0,1401][1080,1920]")));
        eq("inputNavFrameEqualsRegistry=false inputNavSwipeIntersection=NO",
            observe(v.replace("frame=[0,1794][1080,1920]","frame=[0,1780][1080,1920]")));
        for(String malformed:new String[]{
            v.replace("name='NavigationBar0'","name='SECRET'"),v.replace("ownerUid=10101","ownerUid=10102"),
            v.replace("type=0x000007e3","type=0x000007e8"),v.replace("hasFocus=false","hasFocus=true"),
            v.replace("visible=true","visible=false"),v.replace("paused=false","paused=true"),
            v.replace("name='"+HOST+"'","name='Launcher'"),v.replace("FocusedDisplayId: 0","FocusedDisplayId: 1"),
            v.replace("displayId=0","displayId=1"),v.replace("DispatchFrozen: false","DispatchFrozen: true"),
            v.replace("DispatchEnabled: true","DispatchEnabled: false"),v.replace("      1:","      0:"),
            INPUT+nav+MONITORS+END,INPUT+nav+host+in(2,"NavigationBar0",10101,false,"000007e3","[0,1794][1080,1920]","[0,1794][1080,1920]")+MONITORS+END,
            v.replace(MONITORS,"  Display: 1\n    Windows: <none>\n"+MONITORS),
            v.replace(MONITORS,""),v.replace(END,""),v.replace("RC=0","RC=1"),v+END,
            v.replace(END,"\nPermission Denial"+END),v.replace("touchableRegion=[0,1794][1080,1920]","touchableRegion=<empty>"),
            v.replace("frame=[0,1794][1080,1920]","frame=[0,1794][1081,1920]"),
            v.replace("frame=[0,1794][1080,1920]","frame=[0,1794][0,1920]"),
            v.replace("touchableRegion=[0,1794][1080,1920]","touchableRegion=[0,1794][1081,1920]"),
            v.replace("touchableRegion=[0,1794][1080,1920]","touchableRegion=[0,1794][0,1920]"),
            v.replace("touchableRegion=[0,1794][1080,1920]","touchableRegion=[0,1794][1080,1920]junk"),
            v.replace("touchableRegion=[0,1794][1080,1920]","touchableRegion=[0,1794][1080,1920]|"),
            v.replace("touchableRegion=[0,1794][1080,1920]","touchableRegion=[0,1794][1080,1920][0,0][1,1]"),
        })bad(malformed);
        eq("UNKNOWN",ReplyRetirementDumpEvidence.input(v,12345,-1,1080,1920,540,400,1400,BOUNDS));
        eq("UNKNOWN",ReplyRetirementDumpEvidence.input(v,12345,10101,1080,1920,1080,400,1400,BOUNDS));
        System.out.println("PARSER_CONTROLS_PASS");
    }
}
'''
        # java single-source mode runs the exact checked-in parser class.
        # Launcher executes the first top-level class; place test main first.
        imports = "\n".join(re.findall(r"^import .*;$", source, re.M))
        parser = re.sub(r"^import .*;\n", "", source, flags=re.M)
        controls = program[len(source):]
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "ReplyRetirementControls.java"
            path.write_text(imports + "\n" + controls + "\n" + parser)
            run = subprocess.run(["java", str(path)], check=True, capture_output=True, text=True, timeout=30)
            self.assertEqual(run.stdout.strip(), "PARSER_CONTROLS_PASS")

    def test_actual_bounded_probe_with_host_stubs(self):
        # Execute actual checked-in probe and parser with controlled Android API
        # stubs. These test cancellation and receipt semantics, not Android.
        sources = [(UI / name).read_text() for name in
                   ('ReplyRetirementProbe.java', 'ReplyRetirementDumpEvidence.java')]
        imports = sorted({line for src in sources for line in src.splitlines()
                          if line.startswith('import java.')})
        body = '\n'.join(re.sub(r"^(?:package|import) [^;]+;\n", "", src, flags=re.M)
                         for src in sources)
        controls = r'''
class ReplyProbeControls {
    static final String PKG=ReplyRetirementDumpEvidence.PKG;
    static final Rect DISPLAY=new Rect(0,0,1080,1920), BAR=new Rect(0,1794,1080,1920);
    static final String THIRD="4:3:2:"+BAR.toShortString()+" ";
    static String mode;static int commands,samples,closed;
    static final SettingRepliesActivity HOST=new SettingRepliesActivity();
    static final DialogActivity OLD=new DialogActivity();
    static final ReplyFragment FRAGMENT=new ReplyFragment();
    static String run(String scenario){
        mode=scenario;commands=samples=closed=0;
        long start=SystemClock.uptimeMillis();
        String result=ReplyRetirementProbe.read(new UiAutomation(),new ActivityScenario<>(HOST),FRAGMENT,
                           PKG,OLD,new View(false),347,348,DISPLAY,THIRD);
        if(SystemClock.uptimeMillis()-start>3500)throw new AssertionError("unbounded diagnostic");
        if(!result.startsWith("mapping=UNKNOWN")||result.contains("SECRET"))throw new AssertionError("unsafe receipt");
        return result;
    }
    static void need(boolean ok,String message){if(!ok)throw new AssertionError(message);}
    public static void main(String[] args){
        String normal=run("valid");
        need(normal.contains("bracket=STABLE")&&normal.contains("inputNavSwipeIntersection=NO")&&commands==2&&samples==2,
            "stable positive contrast: "+normal);
        for(String s:new String[]{"changed-registry","changed-host","changed-local-view","changed-local-token","changed-retired","changed-host-visibility",
                                  "extra-window","bad-local-node","late-local","timeout"}){
            String actual=run(s);
            need(!actual.contains("bracket=STABLE")&&closed>=0,"changed or unavailable bracket "+s+" "+actual);
            if("timeout".equals(s))need(commands==1&&closed>=1,"timeout descriptor closure");
        }
        for(String s:new String[]{"exit-error","partial","oversized","foreign-title","invalid-encoding","shell-throws","second-shell-throws"}){
            String actual=run(s);
            need(actual.contains("input=UNKNOWN")&&!actual.contains("inputNavSwipeIntersection=NO"),
                    "bad evidence accepted "+s+" "+actual);
        }
        Build.VERSION.SDK_INT=30;need("mapping=UNKNOWN".equals(run("valid"))&&commands==0,"wrong API");
        Build.VERSION.SDK_INT=29;Build.HARDWARE="physical";
        need("mapping=UNKNOWN".equals(run("valid"))&&commands==0,"wrong hardware");
        Build.HARDWARE="ranchu";BuildConfig.DEBUG=false;
        need("mapping=UNKNOWN".equals(run("valid"))&&commands==0,"release");
        for(Runnable diagnostic:new Runnable[]{null,()->{},()->{throw new AssertionError("SECRET");},
                                               ()->{throw new IllegalStateException("SECRET");}}){
            AssertionError first=new AssertionError("original");
            Throwable actual=null;
            try{originalFailure(diagnostic,first);}catch(Throwable e){actual=e;}
            need(actual==first,"lost original assertion");
        }
        System.out.println("PROBE_CONTROLS_PASS");
    }
    static void originalFailure(Runnable diagnostic,AssertionError failure){
        /* ACTUAL_CATCH */
    }
    static String wms(){
        return "WINDOW MANAGER WINDOWS (dumpsys window windows)\n"+
            row(0,"NavigationBar0","com.android.systemui",10101,"NAVIGATION_BAR")+
            row(1,ReplyRetirementDumpEvidence.HOST,PKG,12345,"BASE_APPLICATION")+
            "  mGlobalConfiguration={fixture}\n  mHasPermanentDpad=false\n\nRB_REPLY_DUMP_RC=0\n";
    }
    static String row(int i,String name,String pkg,int uid,String type){
        return "  Window #"+i+" Window{abc"+i+" u0 "+name+"}:\n"+
            "    mDisplayId=0 stackId=0 mSession=fixture mClient=fixture\n"+
            "    mOwnerUid="+uid+" mShowToOwnerOnly=false package="+pkg+" appop=NONE\n"+
            "    mAttrs={(0,0)(fillxfill) sim={adjust=pan} ty="+type+" fmt=TRANSLUCENT\n"+
            "    mHasSurface=true isReadyForDisplay()=true mWindowRemovalAllowed=false\n"+
            "    isOnScreen=true\n    isVisible=true\n";
    }
    static String input(){
        return "INPUT MANAGER (dumpsys input)\nInput Dispatcher State:\n  DispatchEnabled: true\n"+
            "  DispatchFrozen: false\n  FocusedDisplayId: 0\n  FocusedWindows:\n"+
            "    displayId=0, name='"+ReplyRetirementDumpEvidence.HOST+"'\n"+
            "  TouchStates: <no displays touched>\n  Display: 0\n    Windows:\n"+
            in(0,"NavigationBar0",10101,false,"000007e3","[0,1794][1080,1920]")+
            in(1,ReplyRetirementDumpEvidence.HOST,12345,true,"00000001","[0,0][1080,1794]")+
            "  Monitors: <none>\n\nRB_REPLY_DUMP_RC=0\n";
    }
    static String in(int i,String name,int uid,boolean focus,String type,String box){
        return "      "+i+": name='"+name+"', displayId=0, portalToDisplayId=-1, paused=false, hasFocus="+focus+
            ", hasWallpaper=false, visible=true, canReceiveKeys="+focus+", flags=0x00000000, type=0x"+type+
            ", layer=1, frame="+box+", globalScale=1.000000, windowScale=(1.000000,1.000000), touchableRegion="+box+
            ", inputFeatures=0x00000000, ownerPid=200, ownerUid="+uid+", dispatchingTimeout=5000.000ms\n";
    }
}
class SystemClock {static long uptimeMillis(){return System.nanoTime()/1000000;}}
class Build {static String HARDWARE="ranchu";static class VERSION {static int SDK_INT=29;}}
class BuildConfig {static boolean DEBUG=true;}
class Rect {
    int left,top,right,bottom;
    Rect(){} Rect(int l,int t,int r,int b){left=l;top=t;right=r;bottom=b;} Rect(Rect r){set(r);}
    void set(Rect r){left=r.left;top=r.top;right=r.right;bottom=r.bottom;}
    boolean isEmpty(){return left>=right||top>=bottom;}
    boolean contains(Rect r){return left<=r.left&&top<=r.top&&right>=r.right&&bottom>=r.bottom;}
    boolean equals(Rect r){return left==r.left&&top==r.top&&right==r.right&&bottom==r.bottom;}
    void offset(int x,int y){left+=x;right+=x;top+=y;bottom+=y;}
    int centerX(){return (left+right)/2;} int height(){return bottom-top;}
    String toShortString(){return "["+left+","+top+"]["+right+","+bottom+"]";}
}
class IBinder {}
class Display {int getDisplayId(){return 0;}}
class AccessibilityNodeInfo {
    int getWindowId(){return "bad-local-node".equals(ReplyProbeControls.mode)?349:347;}
    boolean isVisibleToUser(){return !("changed-host-visibility".equals(ReplyProbeControls.mode)&&ReplyProbeControls.samples==2);}
    String getPackageName(){return ReplyProbeControls.PKG;} void recycle(){}
}
class View {
    static final IBinder TOKEN=new IBinder(), OTHER=new IBinder();
    final boolean attached;View(boolean a){attached=a;}
    IBinder getWindowToken(){return attached?("changed-local-token".equals(ReplyProbeControls.mode)&&ReplyProbeControls.samples==2?OTHER:TOKEN):null;}
    boolean isAttachedToWindow(){return attached;} boolean isShown(){return true;} boolean hasWindowFocus(){return attached;}
    Display getDisplay(){return new Display();}
    AccessibilityNodeInfo createAccessibilityNodeInfo(){return new AccessibilityNodeInfo();}
}
class RecyclerView extends View {
    RecyclerView(){super(true);}
    boolean getLocalVisibleRect(Rect r){r.set(new Rect(0,0,1080,"changed-local-view".equals(ReplyProbeControls.mode)&&ReplyProbeControls.samples==2?1600:1794));return true;}
    void getLocationOnScreen(int[] xy){xy[0]=xy[1]=0;}
}
class ReplyFragment {final RecyclerView recyclerView=new RecyclerView();boolean isResumed(){return true;}}
class Lifecycle {
    enum State {DESTROYED,RESUMED}
    State getCurrentState(){return "changed-retired".equals(ReplyProbeControls.mode)&&ReplyProbeControls.samples==2?State.RESUMED:State.DESTROYED;}
}
class DialogActivity {String getPackageName(){return ReplyProbeControls.PKG;}Lifecycle getLifecycle(){return new Lifecycle();}}
class Window {
    final View d=new View(true);
    View peekDecorView(){return d;}
}
class ApplicationInfo {int uid=12345;}
class SettingRepliesActivity {
    final Window window=new Window();
    String getPackageName(){return ReplyProbeControls.PKG;}
    boolean hasWindowFocus(){return !("changed-host".equals(ReplyProbeControls.mode)&&ReplyProbeControls.samples==2);}
    Window getWindow(){return window;}ApplicationInfo getApplicationInfo(){return new ApplicationInfo();}
}
class ActivityScenario<T> {
    final T activity;ActivityScenario(T a){activity=a;}
    void onActivity(java.util.function.Consumer<T> consumer){
        if("late-local".equals(ReplyProbeControls.mode)){
            try{Thread.sleep(10000);}catch(InterruptedException e){Thread.currentThread().interrupt();}
        }
        consumer.accept(activity);
    }
}
class AccessibilityWindowInfo {
    static final int TYPE_APPLICATION=1;
    final int id,layer;final Rect bounds;
    AccessibilityWindowInfo(int i,int l,Rect r){id=i;layer=l;bounds=r;}
    int getId(){return id;}int getLayer(){return layer;}int getType(){return layer==2?3:1;}
    boolean isActive(){return layer==0;}boolean isFocused(){return layer==0;}
    void getBoundsInScreen(Rect r){r.set(bounds);}void recycle(){}
}
class UiAutomation {
    List<AccessibilityWindowInfo> getWindows(){
        int n=++ReplyProbeControls.samples;
        List<AccessibilityWindowInfo> list=new java.util.ArrayList<>();
        list.add(new AccessibilityWindowInfo(347,0,ReplyProbeControls.DISPLAY));
        list.add(new AccessibilityWindowInfo(348,1,ReplyProbeControls.DISPLAY));
        list.add(new AccessibilityWindowInfo("changed-registry".equals(ReplyProbeControls.mode)&&n==2?5:4,2,ReplyProbeControls.BAR));
        if("extra-window".equals(ReplyProbeControls.mode))list.add(new AccessibilityWindowInfo(400,3,ReplyProbeControls.BAR));
        return list;
    }
    ParcelFileDescriptor executeShellCommand(String command){
        int n=++ReplyProbeControls.commands;
        if(!command.equals((n==1?"dumpsys -t 1 window windows":"dumpsys -t 1 input")+"; printf '\\nRB_REPLY_DUMP_RC=%s\\n' \"$?\""))
            throw new AssertionError("wrong command");
        String mode=ReplyProbeControls.mode;
        if("shell-throws".equals(mode)||("second-shell-throws".equals(mode)&&n==2))throw new IllegalStateException("SECRET");
        if("timeout".equals(mode))return new ParcelFileDescriptor(new InputStream(){
            public int read()throws java.io.IOException{
                try{Thread.sleep(10000);}catch(InterruptedException e){throw new java.io.IOException("SECRET");}
                return -1;
            }
        });
        String raw=n==1?ReplyProbeControls.wms():ReplyProbeControls.input();
        if("exit-error".equals(mode))raw=raw.replace("RC=0","RC=1");
        if("partial".equals(mode))raw=raw.substring(0,raw.length()/2);
        if("foreign-title".equals(mode))raw=raw.replace("NavigationBar0","SECRET");
        if("oversized".equals(mode))raw+="SECRET".repeat(30000);
        byte[] bytes=raw.getBytes(StandardCharsets.UTF_8);
        if("invalid-encoding".equals(mode))bytes[0]=(byte)0xff;
        return new ParcelFileDescriptor(new java.io.ByteArrayInputStream(bytes));
    }
}
class ParcelFileDescriptor {
    final InputStream stream;boolean closed;
    ParcelFileDescriptor(InputStream in){stream=in;}
    synchronized void close()throws java.io.IOException{if(!closed){closed=true;ReplyProbeControls.closed++;stream.close();}}
    static class AutoCloseInputStream extends InputStream {
        final ParcelFileDescriptor fd;
        AutoCloseInputStream(ParcelFileDescriptor fd){this.fd=fd;}
        public int read()throws java.io.IOException{return fd.stream.read();}
        public int read(byte[] b)throws java.io.IOException{return fd.stream.read(b);}
        public void close()throws java.io.IOException{fd.close();}
    }
}
'''
        contract = (UI / "ReplyLoadedCountContract.java").read_text()
        actual = re.search(r"try \{ if\(diagnostic!=null\)diagnostic.run\(\); \}\s*finally \{ throw failure; \}", contract)
        self.assertIsNotNone(actual)
        controls = controls.replace("/* ACTUAL_CATCH */", actual.group())
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "ReplyProbeControls.java"
            path.write_text("\n".join(imports) + "\n" + controls + "\n" + body)
            run = subprocess.run(["java", str(path)], capture_output=True, text=True, timeout=30)
            self.assertEqual(run.returncode, 0, run.stderr)
            self.assertEqual(run.stdout.strip(), "PROBE_CONTROLS_PASS")

    def test_probe_is_post_red_and_preserves_primary_gate(self):
        contract = (UI / "ReplyLoadedCountContract.java").read_text()
        hook = contract[contract.index("    private static void awaitPromptRetirement("):
                        contract.index("    // Read geometry only;")]
        self.assertIn("uptimeMillis()+5000", hook)
        self.assertIn("last.sameHost(previousReady)", hook)
        self.assertIn("SDK_INT==30 && last.staleOwnedFullWindow", hook)
        self.assertLess(hook.index('reportWitness(inst,"REPLY_PROMPT_RETIRE_FAILED '),
                        hook.index("retirementDiagnostic.set("))
        self.assertLess(hook.index("retirementDiagnostic.set("), hook.index("fail(failure);"))
        self.assertEqual(contract.count("retirementDiagnostic.set("), 1)
        self.assertRegex(contract, r"recordFailure\([^\n]+\);\n\s*// Keep the original failure PNG")
        self.assertIn("finally { throw failure; }", contract)
        probe = (UI / "ReplyRetirementProbe.java").read_text()
        self.assertIn("SDK_INT!=29", probe)
        self.assertIn("BUDGET=2400", probe)
        self.assertIn("job.get(remaining(),TimeUnit.MILLISECONDS)", probe)
        self.assertIn("finally{job.cancel(true);close(opened.getAndSet(null));}", probe)
        self.assertIn("if(!before.same(after))return UNKNOWN", probe)
        self.assertIn('static final String UNKNOWN="mapping=UNKNOWN"', probe)
        self.assertIn("r.toShortString()+\" \").equals(third)", probe)
        self.assertEqual(re.findall(r'capture\(ui,"([^"]+)"\)', probe),
                         ["dumpsys -t 1 window windows", "dumpsys -t 1 input"])
        for forbidden in ("setServiceInfo(", "getRoot(", "getRootInActiveWindow(", ".refresh(",
                          ".getTitle(", ".getText(", "injectInputEvent(", "swipe(", "click(",
                          "performAction(", "System.out", "Log."):
            self.assertNotIn(forbidden, probe)


if __name__ == "__main__":
    unittest.main()
