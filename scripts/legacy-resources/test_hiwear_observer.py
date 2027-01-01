"""Compile the real test observer against a copy-on-read, fallible service."""
from pathlib import Path
import subprocess
import tempfile
import unittest

BASE = Path(__file__).resolve().parents[2] / "app/src/androidTest/java/com/RobinNotBad/BiliClient"


class ObserverTest(unittest.TestCase):
    def test_restores_only_own_flag_and_preserves_primary(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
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
                    public int flags=1, writes, failMask;
                    public AccessibilityServiceInfo getServiceInfo(){
                        AccessibilityServiceInfo info=new AccessibilityServiceInfo();
                        info.flags=flags;return info;
                    }
                    public void setServiceInfo(AccessibilityServiceInfo info){
                        flags=info.flags;
                        if((++writes & failMask)!=0)throw new IllegalStateException("write"+writes);
                    }
                }
            """)
            (root / "ScopeCheck.java").write_text("""
                import android.app.UiAutomation;
                import com.RobinNotBad.BiliClient.ui.HiwearWindowObserver;
                public class ScopeCheck {
                    static void check(boolean ok){if(!ok)throw new AssertionError();}
                    public static void main(String[] args){
                        for(int initial:new int[]{1,65}){
                            UiAutomation ui=new UiAutomation();ui.flags=initial;
                            try(var scope=HiwearWindowObserver.open(ui)){
                                check(ui.flags==65);
                                ui.flags|=8;
                            }
                            check(ui.flags==(initial|8)&&ui.writes==(initial==1?2:0));
                        }
                        for(int mask:new int[]{0,1,2,3}){
                            UiAutomation ui=new UiAutomation();ui.failMask=mask;
                            AssertionError primary=new AssertionError("ownership");
                            try(var scope=HiwearWindowObserver.open(ui)){
                                throw primary;
                            }catch(Throwable failure){
                                if((mask&1)==0)check(failure==primary);
                                else check("write1".equals(failure.getMessage()));
                                check(failure.getSuppressed().length==((mask&2)==0?0:1));
                                if((mask&2)!=0)check("write2".equals(failure.getSuppressed()[0].getMessage()));
                            }
                            check(ui.flags==1&&ui.writes==2);
                        }
                        // refresh() toggles WINDOWS off then on only when active, preserving other flags.
                        check(!HiwearWindowObserver.refresh(null));
                        UiAutomation inactive=new UiAutomation();inactive.flags=9;
                        check(!HiwearWindowObserver.refresh(inactive)&&inactive.flags==9&&inactive.writes==0);
                        UiAutomation active=new UiAutomation();active.flags=65|8;
                        check(HiwearWindowObserver.refresh(active)&&active.flags==(65|8)&&active.writes==2);
                        UiAutomation failing=new UiAutomation();failing.flags=65|8;failing.failMask=1;
                        try{HiwearWindowObserver.refresh(failing);throw new AssertionError("expected write1");}
                        catch(IllegalStateException e){check("write1".equals(e.getMessage()));}
                        check(failing.flags==(65|8)&&failing.writes==2);
                    }
                }
            """)
            subprocess.run(["java", "-m", "jdk.compiler/com.sun.tools.javac.Main", "-d", temp, str(BASE/"ui/HiwearWindowObserver.java"),
                            *map(str, root.glob("*.java"))], check=True, timeout=30)
            subprocess.run(["java", "-cp", temp, "ScopeCheck"], check=True, timeout=15)

    def test_subscription_is_scoped_after_fixture_guards(self):
        legacy = (BASE / "ui/HiwearLegacyAutomaticContract.java").read_text()
        self.assertLess(legacy.index("SharedPreferencesUtil.cookies"), legacy.index("runner.getUiAutomation()"))
        self.assertIn("try(HiwearWindowObserver observer=Build.VERSION.SDK_INT==28", legacy)
        self.assertIn("missing.addSuppressed(diagnostic);", legacy)
        account = (BASE / "hiwear/HiwearAccountUiContract.java").read_text()
        self.assertIn('Build.VERSION.SDK_INT!=30||!context.getPackageManager().hasSystemFeature("android.hardware.type.watch")',account)
        self.assertEqual(2,account.count("try(AutoCloseable observer=observeNotice())"))

    def test_outgoing_account_witness_before_back(self):
        source=(BASE / "hiwear/HiwearAccountUiContract.java").read_text()
        scope=source.split("try(AutoCloseable observer=observeNotice())")[2]
        order=["fixtureIme.restore();","fixtureIme.complete()","visual.awaitOwner(retired);",
               "runner.sendKeyDownUpSync","retired.isDestroyed()","announcement.hasWindowFocus()","openAccount();"]
        self.assertEqual([scope.index(x) for x in order],sorted(scope.index(x) for x in order))
