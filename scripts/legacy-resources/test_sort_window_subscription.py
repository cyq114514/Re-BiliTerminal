"""Execute the real sort handoff against a copy-on-read interactive-window service."""
from pathlib import Path
import subprocess
import tempfile
import unittest

UI = Path(__file__).resolve().parents[2] / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui"


class SortSubscriptionTest(unittest.TestCase):
    def test_transition_subscription_and_cleanup(self):
        text = (UI / "PlayerMoreSortTouch.java").read_text()
        begin = text.index("int beforeRecreate=pages.createdCount(type(target));")
        handoff = text[begin:text.index("require(pages.createdCount(type(target))", begin)]
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            (root / "AccessibilityServiceInfo.java").write_text("""
                package android.accessibilityservice;
                public class AccessibilityServiceInfo {
                    public static final int FLAG_RETRIEVE_INTERACTIVE_WINDOWS=64;
                    public int flags;
                }
            """)
            (root / "UiAutomation.java").write_text("""
                package android.app;
                import android.accessibilityservice.AccessibilityServiceInfo;
                public class UiAutomation {
                    public int flags, writes, clears;
                    public AccessibilityServiceInfo getServiceInfo(){
                        AccessibilityServiceInfo info=new AccessibilityServiceInfo();
                        info.flags=flags;return info;
                    }
                    // Single observer, like AccessibilityWindowManager.stopTrackingWindowsLocked.
                    public void setServiceInfo(AccessibilityServiceInfo info){
                        if((flags&64)!=0&&(info.flags&64)==0)clears++;
                        flags=info.flags;writes++;
                    }
                }
            """)
            (root / "SortCheck.java").write_text("""
                import android.app.UiAutomation;
                import com.RobinNotBad.BiliClient.ui.HiwearWindowObserver;
                class SortCheck {
                    static class Build {static class VERSION {static int SDK_INT;}}
                    final UiAutomation ui=new UiAutomation();
                    final SortCheck inst=this,ctx=this,pages=this;
                    final int target=1;
                    float scale=1.0f;
                    boolean watch,fail,continuous,retirement,awaited;
                    final AssertionError primary=new AssertionError("retired window still present");
                    class Activity {
                        void recreate(){continuous=(ui.flags&64)!=0;ui.flags|=8;}
                    }
                    class SortWindow {
                        boolean requestedScale100;
                    }
                    int createdCount(int t){return 1;}
                    int type(int t){return t;}
                    UiAutomation getUiAutomation(){return ui;}
                    SortCheck getPackageManager(){return this;}
                    boolean hasSystemFeature(String feature){
                        if(!"android.hardware.type.watch".equals(feature))throw new AssertionError();
                        return watch;
                    }
                    void runOnMainSync(Runnable call){call.run();}
                    SortWindow captureSortWindow(SortCheck inst,Activity a){return new SortWindow();}
                    void awaitSortRetired(SortCheck inst,SortWindow old,Activity back,SortCheck pages){
                        retirement=true;
                        for(int i=0;i<2;i++){
                            try(var read=HiwearWindowObserver.open(ui)){
                                if((ui.flags&64)==0)throw new AssertionError();
                            }
                            continuous&=(ui.flags&64)!=0;
                        }
                        if(fail)throw primary;
                    }
                    Activity await(SortCheck inst,int type,Activity sorting){
                        awaited=true;continuous&=(ui.flags&64)!=0;return new Activity();
                    }
                    void exercise()throws Exception{
                        Activity sorting=new Activity();
            """ + handoff + """
                        if(recreated==null)throw new AssertionError();
                    }
                    public static void main(String[] args)throws Exception{
                        for(int sdk:new int[]{30,29,28,21,19})for(boolean watch:new boolean[]{true,false})
                        for(int initial:new int[]{1,65})for(boolean fail:new boolean[]{true,false}){
                            Build.VERSION.SDK_INT=sdk;
                            SortCheck c=new SortCheck();c.watch=watch;c.fail=fail;c.ui.flags=initial;
                            try{c.exercise();if(fail)throw new AssertionError();}
                            catch(AssertionError e){if(!fail||e!=c.primary)throw e;}
                            boolean wear=sdk==30&&watch;
                            if(c.continuous!=(initial==65||wear))throw new AssertionError("subscription gap");
                            if(!c.retirement||c.awaited==fail||c.ui.flags!=(initial|8)
                                ||c.ui.clears!=(initial==65?0:wear?1:2))throw new AssertionError("scope");
                        }
                    }
                }
            """)
            subprocess.run(["java","-m","jdk.compiler/com.sun.tools.javac.Main","-d",folder,
                            str(UI/"HiwearWindowObserver.java"),*map(str,root.glob("*.java"))],
                           check=True,timeout=30)
            subprocess.run(["java","-cp",folder,"SortCheck"],check=True,timeout=15)
