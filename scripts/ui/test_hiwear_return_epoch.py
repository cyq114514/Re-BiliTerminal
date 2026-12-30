"""Synthetic tests of the scoped observer renewal; not Android or input evidence."""
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

BASE = Path(__file__).resolve().parents[2] / "app/src/androidTest/java/com/RobinNotBad/BiliClient"


class ReturnEpochPolicyTest(unittest.TestCase):
    def test_exact_lease_and_restoration(self):
        policy = BASE / "ui/HiwearObserverEpochPolicy.java"
        driver = r"""
class EpochCheck {
    static final int FLAG=64;
    static final HiwearObserverEpochPolicy.Config OFF=new HiwearObserverEpochPolicy.Config(1,7,2,10,100,200,1,new String[]{"fixture"});
    static final HiwearObserverEpochPolicy.Config ON=OFF.flags(1|FLAG);
    static final HiwearObserverEpochPolicy.Config FOREIGN=ON.flags(ON.flags|8);
    static void check(boolean ok){if(!ok)throw new AssertionError("check");}
    static class Port implements HiwearObserverEpochPolicy.Port {
        HiwearObserverEpochPolicy.Config state=ON;
        boolean valid=true,stale=true;
        int changes,reads;
        String mode="";
        @Override public HiwearObserverEpochPolicy.Config read(){reads++;return state;}
        @Override public boolean valid(){return valid;}
        @Override public boolean staleSnapshot(){return stale;}
        @Override public boolean change(HiwearObserverEpochPolicy.Config expected,HiwearObserverEpochPolicy.Config desired){
            if(!expected.same(state))return false;
            changes++;
            if(mode.equals("race")&&changes==1){state=FOREIGN;return false;}
            if(mode.equals("silent-off")&&changes==1)return true;
            if(mode.equals("off-throw")&&changes==1){state=desired;throw new IllegalStateException("off");}
            if(mode.equals("restore-miss")&&changes==2)return true;
            if(mode.equals("restore-broken")&&changes>=2)return true;
            state=desired;
            if(mode.equals("concurrent-service")&&changes==1)valid=false;
            if(mode.equals("concurrent-fields")&&changes==1)state=FOREIGN;
            if(mode.equals("changed-after-restore")&&changes==2)valid=false;
            return true;
        }
    }
    static boolean run(Port port){return HiwearObserverEpochPolicy.rotate(OFF,ON,FLAG,port);}
    static Throwable failure(String mode,Port port){
        port.mode=mode;
        try{run(port);throw new IllegalArgumentException("incorrect acceptance");}
        catch(AssertionError|IllegalStateException failure){return failure;}
    }
    public static void main(String[] args){
        Port p=new Port();
        check(run(p)&&p.changes==2&&ON.same(p.state));
        for(String mode:new String[]{"wrongFlags","otherService","notRetired","detachedNotice","wrongToken","liveOverlay","healthyRegistry","otherStage"}){
            p=new Port();
            if(mode.equals("wrongFlags"))p.state=FOREIGN;
            else if(mode.equals("liveOverlay")||mode.equals("healthyRegistry"))p.stale=false;
            else p.valid=false;
            check(!run(p)&&p.changes==0);
        }
        p=new Port();check(!HiwearObserverEpochPolicy.rotate(null,ON,FLAG,p)&&p.changes==0);
        p=new Port();check(!HiwearObserverEpochPolicy.rotate(ON,ON,FLAG,p)&&p.changes==0);
        p=new Port();check(!HiwearObserverEpochPolicy.rotate(OFF,FOREIGN,FLAG,p)&&p.changes==0);
        p=new Port();p.mode="race";check(!run(p)&&p.changes==1&&FOREIGN.same(p.state));
        p=new Port();failure("silent-off",p);check(p.changes==1&&ON.same(p.state));
        p=new Port();Throwable first=failure("off-throw",p);check("off".equals(first.getMessage())&&p.changes==2&&ON.same(p.state));
        p=new Port();failure("concurrent-service",p);check(p.changes==2&&ON.same(p.state));
        p=new Port();failure("restore-miss",p);check(p.changes==3&&ON.same(p.state));
        p=new Port();Throwable broken=failure("restore-broken",p);check(p.changes==3&&OFF.same(p.state)&&broken.getSuppressed().length==1);
        p=new Port();Throwable foreign=failure("concurrent-fields",p);check(p.changes==1&&FOREIGN.same(p.state)&&foreign.getSuppressed().length==1);
        p=new Port();failure("changed-after-restore",p);check(p.changes==2&&ON.same(p.state));
    }
}
"""
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "EpochCheck.java"
            path.write_text("import java.util.Arrays;\n"+driver+policy.read_text().split("import java.util.Arrays;")[1])
            subprocess.run(["java", str(path)], check=True, timeout=25)

    def test_actual_fixture_wrapper_with_synthetic_lifecycle(self):
        def source(name):
            code = (BASE / "ui" / (name + ".java")).read_text()
            code = re.sub(r"^(?:package |import |@androidx.annotation.RequiresApi).*\n", "", code, flags=re.M)
            return code.replace("public final class ", "final class ")
        epoch = re.sub(r"\bConfig\b", "HiwearObserverEpochPolicy.Config", source("HiwearReturnRegistryEpoch"))
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "WrapperCheck.java"
            path.write_text("import java.util.*;\n"+WRAPPER+source("HiwearObserverEpochPolicy")
                            +source("HiwearWindowObserver")+epoch)
            subprocess.run(["java", str(path)], check=True, timeout=25)

    def test_source_preserves_original_gate_and_scopes_actual_witnesses(self):
        owner = (BASE / "ui/HiwearAccountVisualEvidence.java").read_text()
        self.assertIn("long end=SystemClock.uptimeMillis()+6500", owner)
        self.assertIn("root.refresh()&&root.getWindowId()==id", owner)
        self.assertIn("root.isVisibleToUser()", owner)
        contract = (BASE / "hiwear/HiwearAccountUiContract.java").read_text()
        self.assertEqual(contract.count("Api30.renewReturn(observer,runner,noticeUi)"), 1)
        self.assertIn('fixtureIme!=null&&scale==1f&&"square".equals(shape)', contract)
        self.assertIn('Build.VERSION.SDK_INT==30&&Api30.eligibleReturn(announcement,retired)', contract)
        scope = contract.split("try(AutoCloseable observer=returnEpoch?observeReturnNotice(announcement):observeNotice())")[1]
        order = ["visual.awaitOwner(retired)", "Api30.captureReturn", "runner.sendKeyDownUpSync",
                 "retired.isDestroyed()", "announcement.hasWindowFocus()", "Api30.renewReturn", "try{openAccount();}",
                 "throw original;"]
        self.assertEqual([scope.index(x) for x in order], sorted(scope.index(x) for x in order))
        epoch = (BASE / "ui/HiwearReturnRegistryEpoch.java").read_text()
        for rule in ("delegate!=null&&before!=null&&(before.flags&WINDOWS)==0",
                     "before.flags(before.flags|WINDOWS).same(after)",
                     "actual==ui&&runner.getUiAutomation()==ui", "Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES",
                     "enabled.isEmpty()", "Lifecycle.State.DESTROYED", "!old.isAttachedToWindow()",
                     "old.getWindowToken()!=null", "decor.getWindowToken()!=token",
                     "!notice.hasWindowFocus()", "!local.isVisibleToUser()",
                     "matchesRetiredRegistry", "info.flags=desired.flags", "delegate.close()"):
            # The guard checks the old isAttached positive as a rejection.
            if rule == "!old.isAttachedToWindow()":
                self.assertIn("old.isAttachedToWindow()", epoch)
            else:
                self.assertIn(rule, epoch)
        for forbidden in ("sendKey", "sendPointer", "injectInputEvent", "takeScreenshot",
                          "sendAccessibilityEvent", "executeShellCommand", "SystemClock.sleep",
                          "performAction", "OLD_TITLE_NOT_LISTED"):
            self.assertNotIn(forbidden, epoch)


WRAPPER = r"""
class WrapperCheck {
    static final int FLAG=AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS;
    static final Instrumentation runner=new Instrumentation();
    static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    static void run(String mode,int expected){
        HiwearAnnouncementActivity notice=new HiwearAnnouncementActivity();
        HiwearAccountActivity old=new HiwearAccountActivity();
        notice.window.decor.id=10;
        old.window.decor.id=20;
        old.focus=true;
        UiAutomation ui=new UiAutomation();runner.current=ui;
        HiwearReturnProbe.stale=true;
        if(mode.equals("alreadySubscribed"))ui.info.flags|=FLAG;
        if(mode.equals("initialOtherService"))notice.configured="other";
        HiwearReturnRegistryEpoch scope=HiwearReturnRegistryEpoch.open(ui,notice);
        if(mode.equals("initialOtherService"))notice.configured="";
        int writes=ui.writes;
        if(mode.equals("wrongOutgoing"))old.window.decor.id=21;
        if(mode.equals("noCapture")){ /* deliberately unpinned */ }
        else if(mode.equals("beforeWrongToken")){old.window.decor.token=notice.window.decor.token;scope.capture(runner,ui,notice,old,20);}
        else scope.capture(runner,ui,notice,old,20);
        // Only synthetic state, not product or emulator evidence.
        old.focus=false;old.destroyed=true;old.life.state=Lifecycle.State.DESTROYED;
        old.window.decor.attached=false;old.window.decor.token=null;
        notice.focus=true;
        if(mode.equals("configuredService"))notice.configured="other";
        if(mode.equals("enabledService"))notice.access.enabled=true;
        if(mode.equals("wrongLifecycle"))old.life.state=Lifecycle.State.RESUMED;
        if(mode.equals("notDestroyed"))old.destroyed=false;
        if(mode.equals("oldAttached"))old.window.decor.attached=true;
        if(mode.equals("oldToken"))old.window.decor.token=new IBinder();
        if(mode.equals("oldReplaced"))old.window.decor=new View();
        if(mode.equals("newDecor"))notice.window.decor=new View();
        if(mode.equals("newToken"))notice.window.decor.token=new IBinder();
        if(mode.equals("noFocus"))notice.focus=false;
        if(mode.equals("hiddenLocal"))notice.window.decor.visible=false;
        if(mode.equals("sameOutgoingWindow"))notice.window.decor.id=20;
        if(mode.equals("notWatch"))notice.watch=false;
        if(mode.equals("notSquare"))notice.roundUi=true;
        if(mode.equals("wrongApi"))Build.VERSION.SDK_INT=29;
        if(mode.equals("liveOverlay")||mode.equals("healthyRegistry"))HiwearReturnProbe.stale=false;
        if(mode.equals("changedFlags"))ui.info.flags|=8;
        if(mode.equals("changedPackages"))ui.info.packageNames=new String[]{"foreign"};
        if(mode.equals("changedAutomationInstance"))runner.current=new UiAutomation();
        int originalFlags=ui.info.flags;
        scope.renew(runner,mode.equals("wrongAutomation")?new UiAutomation():ui);
        check(ui.writes-writes==expected,mode+" renewal writes");
        check(ui.info.flags==originalFlags,mode+" exact post-renew flags");
        scope.renew(runner,ui);
        check(ui.writes-writes==expected,mode+" duplicate renewal");
        scope.close();
        check((ui.info.flags&FLAG)!=0==mode.equals("alreadySubscribed"),mode+" inherited observer teardown");
        check((ui.info.flags&~FLAG)==(originalFlags&~FLAG),mode+" other flags intact");
        Build.VERSION.SDK_INT=30;
    }
    public static void main(String[] args){
        run("exact",2);
        for(String mode:new String[]{"alreadySubscribed","noCapture","beforeWrongToken","wrongOutgoing","initialOtherService","configuredService",
                "enabledService","wrongLifecycle","notDestroyed","oldAttached","oldToken","oldReplaced",
                "newDecor","newToken","noFocus","hiddenLocal","sameOutgoingWindow","notWatch","notSquare",
                "wrongApi","liveOverlay","healthyRegistry","changedFlags","changedPackages","wrongAutomation","changedAutomationInstance"})
            run(mode,0);
    }
}
class AccessibilityServiceInfo {
    static final int FLAG_RETRIEVE_INTERACTIVE_WINDOWS=64,FEEDBACK_ALL_MASK=-1;
    int flags=1,eventTypes=7,feedbackType=2;long notificationTimeout=10;
    String[] packageNames={"fixture"};
    int getInteractiveUiTimeoutMillis(){return 100;}
    int getNonInteractiveUiTimeoutMillis(){return 200;}
    int getCapabilities(){return 1;}
    AccessibilityServiceInfo copy(){AccessibilityServiceInfo a=new AccessibilityServiceInfo();
        a.flags=flags;a.eventTypes=eventTypes;a.feedbackType=feedbackType;a.notificationTimeout=notificationTimeout;
        a.packageNames=packageNames.clone();return a;}
}
class UiAutomation {
    AccessibilityServiceInfo info=new AccessibilityServiceInfo();int writes;
    AccessibilityServiceInfo getServiceInfo(){return info.copy();}
    void setServiceInfo(AccessibilityServiceInfo next){writes++;info=next.copy();}
}
class Instrumentation {UiAutomation current;UiAutomation getUiAutomation(){return current;}void runOnMainSync(Runnable action){action.run();}}
class BuildConfig {static final boolean DEBUG=true;}
class Build {static String HARDWARE="ranchu";static class VERSION{static int SDK_INT=30;}}
class IBinder {}
class Log {static int i(String tag,String message){return 0;}}
class DisplayMetrics {int widthPixels,heightPixels;}
class Display {int getDisplayId(){return 0;}void getRealMetrics(DisplayMetrics m){m.widthPixels=m.heightPixels=384;}}
class WindowManager {Display getDefaultDisplay(){return new Display();}}
class PackageManager {boolean watch=true;boolean hasSystemFeature(String s){return watch;}}
class Context {
    static final String ACCESSIBILITY_SERVICE="accessibility";
    String configured="";AccessibilityManager access=new AccessibilityManager();
    Object getSystemService(String service){return access;}
    Context getContentResolver(){return this;}
}
class Activity extends Context {
    boolean watch=true,roundUi,focus,destroyed;
    String getPackageName(){return "com.RobinNotBad.BiliClient.re.test";}
    WindowManager getWindowManager(){return new WindowManager();}
    PackageManager getPackageManager(){PackageManager p=new PackageManager();p.watch=watch;return p;}
    Window window=new Window(); Window getWindow(){return window;}
    boolean hasWindowFocus(){return focus;}
    boolean isDestroyed(){return destroyed;}
    boolean isFinishing(){return false;}
}
class Settings {static class Secure {
    static final String ENABLED_ACCESSIBILITY_SERVICES="enabled";
    static String getString(Context c,String key){return c.configured;}
}}
class AccessibilityManager {boolean enabled;List<AccessibilityServiceInfo> getEnabledAccessibilityServiceList(int mask){
    return enabled?Collections.singletonList(new AccessibilityServiceInfo()):Collections.emptyList();}}
class AccessibilityNodeInfo {
    final View v;AccessibilityNodeInfo(View v){this.v=v;}
    int getWindowId(){return v.id;}boolean isVisibleToUser(){return v.visible;}
    CharSequence getPackageName(){return "com.RobinNotBad.BiliClient.re.test";}
    void recycle(){}
}
class View {
    static final int VISIBLE=0;
    boolean attached=true,visible=true;int id;
    IBinder token=new IBinder();
    boolean isAttachedToWindow(){return attached;}
    IBinder getWindowToken(){return token;}
    boolean isShown(){return visible;}
    int getWindowVisibility(){return VISIBLE;}
    Display getDisplay(){return new Display();}
    AccessibilityNodeInfo createAccessibilityNodeInfo(){return new AccessibilityNodeInfo(this);}
}
class Window {View decor=new View();View peekDecorView(){return decor;}}
class ScreenProfile {static class Profile {boolean deviceRound=true,roundUi;}
    static Profile current(Activity a){Profile p=new Profile();p.roundUi=a.roundUi;return p;}}
class Lifecycle {enum State{DESTROYED,RESUMED}State state=State.RESUMED;State getCurrentState(){return state;}}
interface LifecycleOwner {Lifecycle getLifecycle();}
class HiwearAnnouncementActivity extends Activity {}
class HiwearAccountActivity extends Activity implements LifecycleOwner {
    Lifecycle life=new Lifecycle();public Lifecycle getLifecycle(){return life;}
}
class HiwearReturnProbe {
    static boolean stale;
    static boolean matchesRetiredRegistry(UiAutomation u,Activity a,View v,IBinder t,int id,int outgoing,Activity old){
        return stale&&v==a.getWindow().peekDecorView()&&t==v.getWindowToken()&&id==10&&outgoing==20;
    }
}
"""

if __name__ == "__main__":
    unittest.main()
