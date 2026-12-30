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
    static Object fixtureIme=new Object(),noticeUi=new Object(),announcement=new Object();
    static float scale=1f;static String shape="square";static Driver visual=new Driver();
    static AssertionError failure=new AssertionError();static boolean fail=false;static int calls;
    static void openAccount(){if(fail)throw failure;}
    void returnFailure(Object u,Object a,AssertionError x){calls++;throw new Error();}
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
            path.write_text("import java.util.*;import java.util.concurrent.*;\n"+HARNESS+
                            "class HiwearAccountVisualEvidence {"+identity+"}\n"+code)
            subprocess.run(["java", str(path)], check=True, timeout=25)


HARNESS = r"""
class Driver {
    static String mode, pkg="com.RobinNotBad.BiliClient.re.test";
    static int count,released;
    static View decor=new View();
    static IBinder token=new IBinder();
    static boolean is(String scenario){return mode.equals(scenario);}
    static void run(String scenario,String expected){
        count=0;released=0;mode=scenario;
        String g="2:1:1:false:false:[0,0][384,384];1:1:0:true:true:[0,0][384,384];";
        String got=HiwearReturnProbe.read(new UiAutomation(),new HiwearAnnouncementActivity(),
                decor,token,1,2,g,is("changedBefore")?"":g);
        if(!Objects.equals(expected,got)||count>2||expected==null&&count!=0||is("extra")&&released!=3)
            throw new AssertionError(scenario+" "+got);
    }
    public static void main(String[] args){
        String overlap=" refreshed=false registryOverlap=true registryRemainder=";
        run("cross","local=true"+overlap+"false");
        run("both","local=false"+overlap+"false");
        run("partial","local=true"+overlap+"true");
        run("outside","local=true refreshed=false registryOverlap=false registryRemainder=true");
        for(String s:new String[]{"changedBefore","wrongApp","size"})run(s,null);
        for(String s:new String[]{"token","decor","visibleAgain","stale","wrongPackage","wrongId","node",
                "bounds","layer","missing","duplicate","unstableRegion","unstableLocal","deadline","exception",
                "unfocused","differentDisplay","rectLimit","badRoot","replaced","extra"})run(s,"unknown");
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
}
class HiwearAnnouncementActivity extends Activity {}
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
