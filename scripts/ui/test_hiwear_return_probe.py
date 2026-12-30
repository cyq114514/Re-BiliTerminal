"""Exercise the diagnostic with fake Android interfaces, never as a device verdict."""
from pathlib import Path
import subprocess
import tempfile
import unittest

SRC = Path(__file__).resolve().parents[2] / "app/src/androidTest/java/com/RobinNotBad/BiliClient"


class ReturnProbeTest(unittest.TestCase):
    def test_scope_and_original_failure(self):
        s = (SRC / "hiwear/HiwearAccountUiContract.java").read_text()
        self.assertEqual(s.count("visual.returnFailure("), 1)
        hook = s.split("waitFor(()->announcement.hasWindowFocus());\n                try{openAccount();}")[1]
        self.assertTrue(hook.strip().startswith("catch(AssertionError original){"))
        self.assertIn('if(fixtureIme!=null&&scale==1f&&"square".equals(shape))', hook)
        self.assertIn("}catch(Throwable ignored){}\n                    throw original;", hook)
        self.assertIn('require(BuildConfig.DEBUG && PKG.equals(context.getPackageName())', s)
        v = (SRC / "ui/HiwearAccountVisualEvidence.java").read_text()
        self.assertIn("counts[OwnerProbe.REGISTRY.ordinal()]==samples&&manualRegistryAttempts==samples", v)
        self.assertIn("long end=SystemClock.uptimeMillis()+6500", v)

    def test_original_error_survives_probe_error(self):
        text = (SRC / "hiwear/HiwearAccountUiContract.java").read_text()
        start = text.index("try{openAccount();}")
        end = text.index("\n            }", start)
        hook = text[start:end]
        program = """
class Driver {
    static Object fixtureIme=new Object(),noticeUi=new Object(),announcement=new Object(),retired=new Object();
    static float scale=1f;static String shape="square";static Driver visual=new Driver();
    static AssertionError failure=new AssertionError();static boolean fail=false;static int calls;
    static void openAccount(){if(fail)throw failure;}
    void returnFailure(Object u,Object a,Object retired,AssertionError x){calls++;throw new Error();}
    static void act(){HOOK}
    public static void main(String[] args){
        act();if(calls!=0)throw new Error();
        fail=true;
        for(String s:new String[]{"round","square"}){
            shape=s;
            try{act();throw new Error();}catch(AssertionError x){if(x!=failure)throw new Error();}
            if(calls!=("square".equals(shape)?1:0))throw new Error();
        }
    }
}"""
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "Driver.java"
            path.write_text(program.replace("HOOK", hook))
            subprocess.run(["java", str(path)], check=True, timeout=25)

    def test_exact_reader_with_synthetic_windows(self):
        v = (SRC / "ui/HiwearAccountVisualEvidence.java").read_text()
        identity = v.split("// BEGIN RETAINED RETURN IDENTITY")[1].split("// END RETAINED")[0]
        code = (SRC / "ui/HiwearReturnProbe.java").read_text().split("@androidx.annotation.RequiresApi(30)")[1]
        code = code.replace("android.util.DisplayMetrics", "DisplayMetrics").replace("android.graphics.RegionIterator", "RegionIterator")
        self.assertNotIn("setServiceInfo", code)
        self.assertNotIn("takeScreenshot", code)
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "Driver.java"
            path.write_text("import java.util.*;import java.util.concurrent.*;import java.util.concurrent.atomic.*;\n"+HARNESS+
                            "class HiwearAccountVisualEvidence {"+identity+"}\n"+code)
            subprocess.run(["java", str(path)], check=True, timeout=25)


HARNESS = r"""
class Driver {
    static String mode, pkg="com.RobinNotBad.BiliClient.re.test";
    static int count,released;static boolean sorting;
    static View decor=new View();
    static IBinder token=new IBinder();
    static View retiredView=new View(){
        boolean isAttachedToWindow(){return is("retiredAttached");}
        IBinder getWindowToken(){return is("retiredAttached")?token:null;}
    };
    static boolean is(String scenario){return mode.equals(scenario);}
    static void run(String scenario,String expected){
        count=0;released=0;mode=scenario;sorting=false;
        String g="2:1:1:false:false:[0,0][384,384];1:1:0:true:true:[0,0][384,384];";
        String got=HiwearReturnProbe.read(new UiAutomation(),new HiwearAnnouncementActivity(),
                decor,token,1,2,g,is("changedBefore")?"":g,new HiwearAccountActivity());
        if(!Objects.equals(expected,got)||count>2||expected==null&&count!=0||is("extra")&&released!=3)
            throw new AssertionError(scenario+" "+got);
    }
    static void sort(String scenario,String expected){
        count=0;released=0;mode=scenario;sorting=true;
        Activity a=new MusicPlayerMoreSortActivity(false),old=new MusicPlayerMoreSortActivity(true);
        AtomicReference<Activity> resumed=new AtomicReference<>(a);
        if(is("notResumed"))resumed.set(old);
        String got=HiwearReturnProbe.readSort(new UiAutomation(),a,old,retiredView,1,2,resumed);
        if(!Objects.equals(expected,got)||count>2||expected==null&&count!=0)
            throw new AssertionError("sort "+scenario+" "+got);
    }
    static void hostRun(String before,String after,String result,String expected,int expectedCalls){
        count=0;released=0;mode=before;sorting=false;
        int[] calls={0};
        String got=HiwearReturnProbe.readHost(new UiAutomation(),new HiwearAnnouncementActivity(),
                decor,token,1,2,new HiwearAccountActivity(),deadline->{
                    calls[0]++;
                    mode=after;
                    return result;
                });
        if(!Objects.equals(expected,got)||count>4||calls[0]!=expectedCalls)
            throw new AssertionError("host "+before+" "+after+" "+got+" calls="+calls[0]);
    }
    public static void main(String[] args){
        String overlap=" refreshed=false registryOverlap=true registryRemainder=";
        String retired=" retiredLifecycle=true retiredDetached=true retiredTokenNull=true";
        run("cross","local=true"+overlap+"false"+retired);
        run("both","local=false"+overlap+"false"+retired);
        run("partial","local=true"+overlap+"true"+retired);
        run("outside","local=true refreshed=false registryOverlap=false registryRemainder=true"+retired);
        run("retiredNotDestroyed","local=true"+overlap+"false"+retired.replace("Lifecycle=true","Lifecycle=false"));
        run("retiredAttached","local=true"+overlap+"false"+retired.replace("Detached=true","Detached=false").replace("TokenNull=true","TokenNull=false"));
        run("oldDecorGone","local=true"+overlap+"false"+retired.replace("Detached=true","Detached=unknown").replace("TokenNull=true","TokenNull=unknown"));
        run("unstableRetirement","unknown");
        sort("sortCross","local=true refreshed=false oldAbsent=true"+retired);
        sort("both","local=false refreshed=false oldAbsent=true"+retired);
        for(String s:new String[]{"notWatch","scale100","notResumed","wrongApp","size"})sort(s,null);
        for(String s:new String[]{"oldPresent","visibleAgain","stale","wrongId","unstableLocal","unstableRetirement","token","deadline","exception"})sort(s,"unknown");
        for(String s:new String[]{"changedBefore","wrongApp","size"})run(s,null);
        for(String s:new String[]{"token","decor","visibleAgain","stale","wrongPackage","wrongId","node",
                "bounds","layer","missing","duplicate","unstableRegion","unstableLocal","deadline","exception",
                "unfocused","differentDisplay","rectLimit","badRoot","replaced","extra"})run(s,"unknown");
        String witness="OLD_TITLE_SURFACE_SHOWN_ABOVE";
        hostRun("cross","cross",witness,witness,1);
        hostRun("cross","cross","UNKNOWN","UNKNOWN",1);
        for(String bad:new String[]{"partial","both","retiredAttached","retiredNotDestroyed","unstableRegion","token","missing","unfocused","stale"})
            hostRun(bad,"cross",witness,"UNKNOWN",0);
        for(String bad:new String[]{"partial","both","retiredAttached","retiredNotDestroyed","token","missing","unfocused","stale","visibleAgain","wrongId"})
            hostRun("cross",bad,witness,"UNKNOWN",1);
    }
}
class BuildConfig {static boolean DEBUG=true;}
class Build {static class VERSION {static int SDK_INT=30;} static String HARDWARE="ranchu";}
class SystemClock extends Driver {static long uptimeMillis(){return is("deadline")&&count==2?500:0;}}
class Looper {static Looper getMainLooper(){return new Looper();}}
class Handler {Handler(Looper l){} boolean post(Runnable r){r.run();return true;}void removeCallbacks(Runnable r){}}
class IBinder {}
class DisplayMetrics {int widthPixels=384,heightPixels=384;}
class Activity extends Driver {
    String getPackageName(){return is("wrongApp")?"foreign":pkg;}
    Activity getWindowManager(){return this;} Activity getDefaultDisplay(){return this;}
    void getRealMetrics(DisplayMetrics dm){if(is("size"))dm.heightPixels=320;}
    Activity getWindow(){return this;} View peekDecorView(){return is("decor")?new View():decor;}
    boolean hasWindowFocus(){return !is("unfocused");}boolean isFinishing(){return false;}boolean isDestroyed(){return false;}
    Pref getSharedPreferences(String name,int mode){return new Pref();}
    Manager getPackageManager(){return new Manager();}
}
class Pref {float getFloat(String key,float fallback){return Driver.is("scale100")?1:1.8f;}}
class Manager {boolean hasSystemFeature(String name){return !Driver.is("notWatch");}}
interface LifecycleOwner {Lifecycle getLifecycle();}
class Lifecycle extends Driver {
    enum State{DESTROYED,STARTED}
    State getCurrentState(){return is("retiredNotDestroyed")||is("unstableRetirement")&&count==2?State.STARTED:State.DESTROYED;}
}
class HiwearAnnouncementActivity extends Activity {}
class HiwearAccountActivity extends Activity implements LifecycleOwner {
    public Lifecycle getLifecycle(){return new Lifecycle();}
    View peekDecorView(){return is("oldDecorGone")?null:retiredView;}
}
class MusicPlayerMoreSortActivity extends Activity implements LifecycleOwner {
    final boolean old;
    MusicPlayerMoreSortActivity(boolean old){this.old=old;}
    public Lifecycle getLifecycle(){return new Lifecycle();}
}
class AudioPlayerMoreSortActivity extends MusicPlayerMoreSortActivity {AudioPlayerMoreSortActivity(){super(false);}}
class ScreenProfile {static class Profile{boolean deviceRound=true,roundUi=false;}static Profile current(Activity a){return new Profile();}}
class View extends Driver {
    static int VISIBLE=0; int getWindowVisibility(){return 0;}
    boolean isShown(){return true;} boolean isAttachedToWindow(){return true;}
    IBinder getWindowToken(){return is("token")?new IBinder():token;}
    View getDisplay(){return this;} int getDisplayId(){return 0;}
    AccessibilityNodeInfo createAccessibilityNodeInfo(){return new AccessibilityNodeInfo(true);}
}
class UiAutomation extends Driver {
    List<AccessibilityWindowInfo> getWindows(){
        count++;
        if(is("exception"))throw new SecurityException();
        if(is("missing"))return Collections.emptyList();
        if(is("extra"))return Arrays.asList(new AccessibilityWindowInfo(1),new AccessibilityWindowInfo(2),new AccessibilityWindowInfo(3));
        if(sorting&&!is("oldPresent"))return Arrays.asList(new AccessibilityWindowInfo(1));
        return Arrays.asList(new AccessibilityWindowInfo(is("duplicate")?1:is("replaced")?3:2),new AccessibilityWindowInfo(1));
    }
}
class AccessibilityWindowInfo extends Driver {
    static int TYPE_APPLICATION=1;int id;
    AccessibilityWindowInfo(int id){this.id=id;}
    int getId(){return id;}int getType(){return 1;}int getDisplayId(){return is("differentDisplay")?1:0;}
    int getLayer(){return is("layer")?0:id-1;}boolean isActive(){return id==1;}boolean isFocused(){return id==1;}
    void getRegionInScreen(Region r){r.bits=id==1?15:is("outside")?9:is("partial")||is("unstableRegion")&&count==2?11:15;}
    AccessibilityNodeInfo getRoot(){return new AccessibilityNodeInfo(false);}void recycle(){released++;}
}
class AccessibilityNodeInfo extends Driver {
    boolean local;AccessibilityNodeInfo(boolean l){local=l;}
    boolean refresh(){return !is("stale");}
    boolean isVisibleToUser(){return local?!is("both")&&(!is("unstableLocal")||count==1):is("visibleAgain");}
    int getWindowId(){return is("wrongId")?2:1;}String getPackageName(){return is("wrongPackage")?"foreign":pkg;}
    void getBoundsInScreen(Rect r){r.bits=is("badRoot")?0:is("bounds")&&local?2:6;}
    public boolean equals(Object o){return !is("node");}void recycle(){}
}
class Rect {
    int bits;Rect(){}Rect(int a,int b,int c,int d){bits=15;}
    boolean isEmpty(){return bits==0;}boolean contains(Rect r){return (bits&r.bits)==r.bits;}
    public boolean equals(Object o){return ((Rect)o).bits==bits;}
}
class Region {
    int bits;Region(){}Region(Region r){bits=r.bits;}enum Op{INTERSECT,DIFFERENCE}
    boolean isEmpty(){return bits==0;}Rect getBounds(){return new Rect(0,0,384,384);}
    boolean op(Rect b,Op op){bits&=b.bits;return !isEmpty();}
    boolean op(Region r,Op op){bits&=op==Op.INTERSECT?r.bits:~r.bits;return !isEmpty();}
    public boolean equals(Object o){return bits==((Region)o).bits;}
}
class RegionIterator extends Driver {RegionIterator(Region r){}boolean next(Rect r){return is("rectLimit");}}
"""
