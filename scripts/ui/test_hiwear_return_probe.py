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
        self.assertIn('if(fixtureIme!=null&&((scale==1f&&"square".equals(shape))||(scale==1.8f&&"round".equals(shape))))', hook)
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
    void returnFailure(Object u,Object a,Object retired,AssertionError x,String tag){calls++;if(!tag.equals(scale==1f?"square-100":"round-180"))throw new AssertionError("tag");throw new Error();}
    static void act(){HOOK}
    public static void main(String[] args){
        act();if(calls!=0)throw new Error();
        fail=true;
        for(String s:new String[]{"round","square"})for(float f:new float[]{1f,1.5f,1.8f}){
            shape=s;scale=f;calls=0;
            try{act();throw new Error();}catch(AssertionError x){if(x!=failure)throw new Error();}
            if(calls!=(("square".equals(shape)&&scale==1f||"round".equals(shape)&&scale==1.8f)?1:0))throw new Error();
        }
        fixtureIme=null;calls=0;shape="square";scale=1f;
        try{act();throw new Error();}catch(AssertionError x){if(x!=failure)throw new Error();}
        if(calls!=0)throw new Error();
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
        parser = (SRC / "ui/HiwearServerWindowEvidence.java").read_text()
        parser = parser[parser.index("final class HiwearServerWindowEvidence"):]
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "Driver.java"
            path.write_text("import java.util.*;import java.util.concurrent.*;import java.util.concurrent.atomic.*;"
                            "import java.io.*;import java.nio.*;import java.nio.charset.*;import java.util.regex.*;\n"+HARNESS+
                            "class HiwearAccountVisualEvidence {"+identity+"}\n"+code+"\n"+parser)
            subprocess.run(["java", str(path)], check=True, timeout=25)


HARNESS = r"""
class Driver {
    static String mode, pkg="com.RobinNotBad.BiliClient.re.test";
    static int count,released,shells,refreshes;static boolean sorting,roundHigh;
    static View decor=new View();
    static IBinder token=new IBinder();
    static View retiredView=new View(){
        boolean isAttachedToWindow(){return is("retiredAttached");}
        IBinder getWindowToken(){return is("retiredAttached")?token:null;}
    };
    static boolean is(String scenario){return mode.equals(scenario);}
    static void run(String scenario,String expected){
        count=0;released=0;mode=scenario;sorting=false;roundHigh=false;
        String g="2:1:1:false:false:[0,0][384,384];1:1:0:true:true:[0,0][384,384];";
        if(is("rectWatch")||is("wrongRect"))g=g.replace("384,384","412,502");
        String got=HiwearReturnProbe.read(new UiAutomation(),new HiwearAnnouncementActivity(),
                decor,token,1,2,g,is("changedBefore")?"":g,new HiwearAccountActivity(),"square-100");
        if(!Objects.equals(expected,got)||count>2||expected==null&&count!=0||is("extra")&&released!=3)
            throw new AssertionError(scenario+" "+got);
    }
    static void sort(String scenario,String expected){
        count=0;released=0;mode=scenario;sorting=true;roundHigh=false;
        Activity a=new MusicPlayerMoreSortActivity(false),old=new MusicPlayerMoreSortActivity(true);
        AtomicReference<Activity> resumed=new AtomicReference<>(a);
        if(is("notResumed"))resumed.set(old);
        String got=HiwearReturnProbe.readSort(new UiAutomation(),a,old,retiredView,1,2,resumed);
        if(!Objects.equals(expected,got)||count>2||expected==null&&count!=0)
            throw new AssertionError("sort "+scenario+" "+got);
    }
    static final String AMS="ACCESSIBILITY MANAGER (dumpsys accessibility)\n\ncurrentUserId=0\nDisplay[0] : \n";
    static final String WMS="WINDOW MANAGER WINDOWS (dumpsys window windows)\n";
    static final String NOTICE=pkg+"/com.RobinNotBad.BiliClient.activity.announcement.HiwearAnnouncementActivity";
    static final String ACCOUNT=pkg+"/com.RobinNotBad.BiliClient.hiwear.HiwearAccountActivity";
    static final String FOOTER="\n  mGlobalConfiguration={fixture}\n  mHasPermanentDpad=false\n  mSystemBooted=true mDisplayEnabled=true\n  Animation settings: disabled=false window=1.0 transition=1.0 animator=1.0\n";
    static String row(int id,boolean lower){
        return "Window[AccessibilityWindowInfo[title=SECRET, displayId=0, id="+id+", type=TYPE_APPLICATION, layer="+(lower?0:1)+
                ", region=SkRegion((0,0,384,384)), bounds=Rect(0, 0 - 384, 384), focused="+lower+
                ", active="+lower+", pictureInPicture=false, hasParent=false, isAnchored=false, hasChildren=false]]";
    }
    static String window(int index,String component,boolean show){
        return "  Window #"+index+" Window{abc"+index+" u0 "+component+"}:\n"+
                "    mDisplayId=0 rootTaskId=1 mSession=fixture mClient=fixture\n"+
                "    mOwnerUid=10000 showForAllUsers=false package="+pkg+" appop=NONE\n"+
                "    mActivityRecord=ActivityRecord{abcd u0 "+component+" t1}\n"+
                "    mHasSurface="+show+" isReadyForDisplay()="+show+" mWindowRemovalAllowed=false\n"+
                "    isOnScreen="+show+"\n    isVisible="+show+"\n";
    }
    static void eq(String expected,String observed){if(!expected.equals(observed))throw new AssertionError(expected+" != "+observed);}
    static void parsers(){
        String one=AMS+row(1,true)+"\n",two=AMS+row(2,false)+",\n"+row(1,true)+"\n";
        eq("old-not-listed",HiwearServerWindowEvidence.accessibility(one,1,2,384,384));
        eq("old-listed",HiwearServerWindowEvidence.accessibility(two,1,2,384,384));
        String unknown="unknown";
        for(String bad:new String[]{null,one.trim(),one.replace("id=1","id=7"),one.replace("Display[0]","Display[1]"),
                one.replace("currentUserId=0","currentUserId=10"),one.replace("title=SECRET","title=SECRET, displayId=0"),
                one.replace("layer=0","layer=1"),one.replace("focused=true","focused=false"),
                one.replace("SkRegion((0,0,384,384))","SECRET"),one.replace("SkRegion((0,0,384,384))","SkRegion((0,0,320,320))"),
                one.replace("SkRegion((0,0,384,384))","SkRegion((0,0,384,384)(0,0,384,384))"),
                two.replace("id=2","id=1"),two.replace(",\nWindow","\nWindow"),two+row(2,false)+"\n",
                two+"Display[1] : \n"+row(2,false)+"\n",two+"*** SERVICE DUMP TIMEOUT\n",
                "X".repeat(HiwearServerWindowEvidence.MAX_BYTES+1),one.replace("384, 384","320, 320")})
            eq(unknown,HiwearServerWindowEvidence.accessibility(bad,1,2,384,384));
        String wmOne=WMS+window(0,NOTICE,true)+FOOTER,wmTwo=WMS+window(0,ACCOUNT,true)+window(1,NOTICE,true)+FOOTER;
        eq("primary-old-not-listed",HiwearServerWindowEvidence.windows(wmOne));
        eq("primary-old-visible",HiwearServerWindowEvidence.windows(wmTwo));
        eq("primary-old-nonvisible",HiwearServerWindowEvidence.windows(WMS+window(0,ACCOUNT,false)+window(1,NOTICE,true)+FOOTER));
        eq("primary-old-mixed",HiwearServerWindowEvidence.windows(WMS+window(0,ACCOUNT,false).replace("isOnScreen=false","isOnScreen=true")+window(1,NOTICE,true)+FOOTER));
        // Reproduce the R1 false absence: a complete account row after
        // the required global footer must invalidate the whole observation.
        eq(unknown,HiwearServerWindowEvidence.windows(wmOne+window(1,ACCOUNT,true)));
        for(String bad:new String[]{null,wmOne.trim(),wmOne.replace("mDisplayId=0","mDisplayId=1"),
                wmOne+window(1,NOTICE,true),wmOne+"  Window #malformed\n",
                wmOne.replace("  mSystemBooted=",window(1,ACCOUNT,true)+"  mSystemBooted="),
                wmOne+window(1,ACCOUNT,true).replace("  Window #","    Window #"),
                wmOne.replace("package="+pkg,"package=foreign"),wmOne.replace("mActivityRecord=","missing="),
                wmOne.replace("mSystemBooted=true","mSystemBooted=false"),wmOne.replace("isOnScreen=true","isOnScreen=false"),
                wmTwo.replace("Window #1","Window #0"),wmTwo.replace("abc1","abc0"),
                WMS+window(0,NOTICE,true)+window(1,NOTICE,true)+FOOTER,
                wmOne.replace("  mGlobalConfiguration=","  Remove pending for:\n  Remove #0 Window{abe u0 "+ACCOUNT+"}:\n  mGlobalConfiguration="),
                wmOne.replace("    isVisible=true","    isVisible=true\n    isVisible=false"),
                wmOne.replace("  Animation settings:","  unknown:"),
                wmOne.replace("  mHasPermanentDpad=false\n",""),
                wmOne.replace("  mGlobalConfiguration=","  unrecognized auxiliary section\n  mGlobalConfiguration="),
                WMS+window(0,NOTICE,true)+window(1,ACCOUNT,true).replace(ACCOUNT,"other-title")+FOOTER,
                wmOne+"*** SERVICE DUMP TIMEOUT\n","X".repeat(HiwearServerWindowEvidence.MAX_BYTES+1)})
            eq(unknown,HiwearServerWindowEvidence.windows(bad));
    }
    static void contrast(String scenario,String expected){
        mode=scenario;sorting=false;roundHigh=false;count=0;released=0;shells=0;refreshes=0;
        String g="2:1:1:false:false:[0,0][384,384];1:1:0:true:true:[0,0][384,384];";
        String observed=HiwearReturnProbe.contrast(new UiAutomation(),new HiwearAnnouncementActivity(),
                decor,token,1,2,g,g,new HiwearAccountActivity(),"square-100");
        eq(expected,observed);
        if(refreshes!=0||shells>2)throw new Error("contrast changed registry");
    }
    public static void main(String[] args){
        parsers();
        contrast("cross","server=old-not-listed wms=primary-old-not-listed");
        contrast("serverListed","server=old-listed wms=primary-old-visible");
        contrast("oversized","server=unknown wms=primary-old-not-listed");
        contrast("invalidUtf8","server=unknown wms=primary-old-not-listed");
        for(String s:new String[]{"unstableRegion","unstableRetirement","token","deadline","exception","extra"})
            contrast(s,"unknown");
        String overlap=" refreshed=false registryOverlap=true registryRemainder=";
        String retired=" retiredLifecycle=true retiredDetached=true retiredTokenNull=true";
        run("rectWatch","local=true"+overlap+"false"+retired);
        run("wrongRect","unknown");
        run("cross","local=true"+overlap+"false"+retired);
        roundHigh=true;mode="cross";count=0;
        String g="2:1:1:false:false:[0,0][320,320];1:1:0:true:true:[0,0][320,320];";
        eq("local=true"+overlap+"false"+retired,
                HiwearReturnProbe.read(new UiAutomation(),new HiwearAnnouncementActivity(),decor,token,1,2,g,g,new HiwearAccountActivity(),"round-180"));
        roundHigh=false;
        run("both","local=false"+overlap+"false"+retired);
        run("partial","local=true"+overlap+"true"+retired);
        run("outside","local=true refreshed=false registryOverlap=false registryRemainder=true"+retired);
        run("retiredNotDestroyed","local=true"+overlap+"false"+retired.replace("Lifecycle=true","Lifecycle=false"));
        run("retiredAttached","local=true"+overlap+"false"+retired.replace("Detached=true","Detached=false").replace("TokenNull=true","TokenNull=false"));
        run("oldDecorGone","local=true"+overlap+"false"+retired.replace("Detached=true","Detached=unknown").replace("TokenNull=true","TokenNull=unknown"));
        run("unstableRetirement","unknown");
        sort("sortCross","local=true refreshed=false oldAbsent=true"+retired);
        sort("both","local=false refreshed=false oldAbsent=true"+retired);
        for(String s:new String[]{"notWatch","scale100","notResumed","wrongApp","size","rectWatch"})sort(s,null);
        for(String s:new String[]{"oldPresent","visibleAgain","stale","wrongId","unstableLocal","unstableRetirement","token","deadline","exception"})sort(s,"unknown");
        for(String s:new String[]{"changedBefore","wrongApp","size","notWatch"})run(s,null);
        for(String s:new String[]{"token","decor","visibleAgain","stale","wrongPackage","wrongId","node",
                "bounds","layer","missing","duplicate","unstableRegion","unstableLocal","deadline","exception",
                "unfocused","differentDisplay","rectLimit","badRoot","replaced","extra"})run(s,"unknown");
    }
}
class BuildConfig {static boolean DEBUG=true;}
class Build {static class VERSION {static int SDK_INT=30;} static String HARDWARE="ranchu";}
class SystemClock extends Driver {static long uptimeMillis(){return is("deadline")&&count==2?2400:0;}}
class Looper {static Looper getMainLooper(){return new Looper();}}
class Handler {Handler(Looper l){} boolean post(Runnable r){r.run();return true;}void removeCallbacks(Runnable r){}}
class IBinder {}
class DisplayMetrics {int widthPixels=384,heightPixels=384;}
class Activity extends Driver {
    String getPackageName(){return is("wrongApp")?"foreign":pkg;}
    Activity getWindowManager(){return this;} Activity getDefaultDisplay(){return this;}
    void getRealMetrics(DisplayMetrics dm){if(is("size"))dm.heightPixels=320;if(roundHigh)dm.widthPixels=dm.heightPixels=320;
        if(is("rectWatch")||is("wrongRect")){dm.widthPixels=412;dm.heightPixels=502;}}
    Activity getWindow(){return this;} View peekDecorView(){return is("decor")?new View():decor;}
    boolean hasWindowFocus(){return !is("unfocused");}boolean isFinishing(){return false;}boolean isDestroyed(){return false;}
    Pref getSharedPreferences(String name,int mode){return new Pref();}
    Manager getPackageManager(){return new Manager();}
}
class Pref {float getFloat(String key,float fallback){return Driver.roundHigh||Driver.sorting&&!Driver.is("scale100")?1.8f:1f;}}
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
class ScreenProfile {static class Profile{boolean deviceRound=!Driver.roundHigh&&!Driver.is("rectWatch")&&!Driver.is("wrongRect"),roundUi=Driver.roundHigh;}static Profile current(Activity a){return new Profile();}}
class View extends Driver {
    static int VISIBLE=0; int getWindowVisibility(){return 0;}
    boolean isShown(){return true;} boolean isAttachedToWindow(){return true;}
    IBinder getWindowToken(){return is("token")?new IBinder():token;}
    View getDisplay(){return this;} int getDisplayId(){return 0;}
    AccessibilityNodeInfo createAccessibilityNodeInfo(){return new AccessibilityNodeInfo(true);}
}
class ParcelFileDescriptor {
    final byte[] data;
    ParcelFileDescriptor(byte[] d){data=d;}
    void close(){}
    static class AutoCloseInputStream extends ByteArrayInputStream {
        AutoCloseInputStream(ParcelFileDescriptor fd){super(fd.data);}
    }
}
class UiAutomation extends Driver {
    ParcelFileDescriptor executeShellCommand(String command){
        shells++;
        byte[] bytes;
        if(command.equals("dumpsys -t 1 accessibility")){
            if(is("oversized"))bytes=new byte[HiwearServerWindowEvidence.MAX_BYTES+1];
            else if(is("invalidUtf8"))bytes=new byte[]{(byte)0xc0,(byte)0xaf};
            else bytes=(AMS+(is("serverListed")?row(2,false)+",\n":"")+row(1,true)+"\n").getBytes(StandardCharsets.UTF_8);
        }else if(command.equals("dumpsys -t 1 window windows")){
            bytes=(WMS+(is("serverListed")?window(0,ACCOUNT,true)+window(1,NOTICE,true):window(0,NOTICE,true))+FOOTER).getBytes(StandardCharsets.UTF_8);
        }else throw new Error("unapproved command");
        return new ParcelFileDescriptor(bytes);
    }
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
    boolean refresh(){refreshes++;return !is("stale");}
    boolean isVisibleToUser(){return local?!is("both")&&(!is("unstableLocal")||count==1):is("visibleAgain");}
    int getWindowId(){return is("wrongId")?2:1;}String getPackageName(){return is("wrongPackage")?"foreign":pkg;}
    void getBoundsInScreen(Rect r){r.bits=is("badRoot")?0:is("bounds")&&local?2:6;}
    public boolean equals(Object o){return !is("node");}void recycle(){}
}
class Rect {
    int bits,w,h;Rect(){}Rect(int a,int b,int c,int d){bits=15;w=c;h=d;}
    boolean isEmpty(){return bits==0;}boolean contains(Rect r){return (bits&r.bits)==r.bits;}
    public boolean equals(Object o){Rect r=(Rect)o;return r.bits==bits&&r.w==w&&r.h==h;}
}
class Region {
    int bits;Region(){}Region(Region r){bits=r.bits;}enum Op{INTERSECT,DIFFERENCE}
    boolean isEmpty(){return bits==0;}Rect getBounds(){return Driver.is("rectWatch")?new Rect(0,0,412,502):Driver.roundHigh?new Rect(0,0,320,320):new Rect(0,0,384,384);}
    boolean op(Rect b,Op op){bits&=b.bits;return !isEmpty();}
    boolean op(Region r,Op op){bits&=op==Op.INTERSECT?r.bits:~r.bits;return !isEmpty();}
    public boolean equals(Object o){return bits==((Region)o).bits;}
}
class RegionIterator extends Driver {RegionIterator(Region r){}boolean next(Rect r){return is("rectLimit");}}
"""
