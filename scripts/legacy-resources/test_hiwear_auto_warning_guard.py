"""Actual pure Java guard and existing debug-warning identity, no Android action on host."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[2]
CONTRACT=ROOT/"app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/HiwearLegacyAutomaticContract.java"
POLICY=ROOT/"app/src/main/java/com/RobinNotBad/BiliClient/util/DebugWarningPolicy.java"

class OldAutoWarningGuardTest(unittest.TestCase):
    def test_api21_response_needs_rendered_feed_inside_original_budget(self):
        source=CONTRACT.read_text()
        gate=source.split("    static final class FeedGate {",1)[1].split("    private final FeedGate",1)[0]
        with tempfile.TemporaryDirectory() as td:
            java=Path(td)/"FeedGateCheck.java"
            java.write_text("import java.io.IOException; class FeedGateCheck { static final class FeedGate {"+gate+r"""
                static void blocked(FeedGate gate) {
                    try{gate.await(1);throw new AssertionError();}catch(IOException expected){}
                }
                public static void main(String[] args)throws Exception{
                    FeedGate cold=new FeedGate();
                    blocked(cold);
                    cold.complete(false);blocked(cold);
                    FeedGate ready=new FeedGate();
                    ready.complete(true);ready.await(1);
                    Thread.currentThread().interrupt();
                    blocked(new FeedGate());
                    if(!Thread.interrupted())throw new AssertionError();
                }
            }""")
            subprocess.run(["java",str(java)],check=True,cwd=td,timeout=20)
        self.assertIn("calls.incrementAndGet()==3 && Build.VERSION.SDK_INT==21",source)
        self.assertIn("if(c.call().isCanceled())",source)
        self.assertIn("feedGate.complete(false);",source)
        title=source.split("final long titleDeadline=SystemClock.uptimeMillis()+15000",1)[1].split("feedGate.complete(true);",1)[0]
        for witness in ("feedRequested.get()", "feed.hasWindowFocus()", "feed.emptyView.isShown()",
                        "feed.emptyView.isLaidOut()", "managerField(managerHostField)==feed",
                        "SystemClock.uptimeMillis()<titleDeadline"):
            self.assertIn(witness,title)

    def test_actual_gate_and_existing_exact_policy(self):
        source=CONTRACT.read_text()
        guard=source.split("// BEGIN PURE API28 WARNING RECOVERY GUARD",1)[1].split("// END PURE API28 WARNING RECOVERY GUARD",1)[0]
        with tempfile.TemporaryDirectory() as td:
            harness=Path(td)/"WarningGuardCheck.java"
            harness.write_text("import com.RobinNotBad.BiliClient.util.DebugWarningPolicy;\npublic class WarningGuardCheck {\n"+guard+r'''
                static int total;
                static void c(boolean v){if(!v)throw new AssertionError("control "+total); total++;}
                public static void main(String[] x){
                    c(WarningRecoveryGate.eligible(28,true,true,true,true,true,false));
                    c(!WarningRecoveryGate.eligible(21,true,true,true,true,true,false));
                    c(!WarningRecoveryGate.eligible(19,true,true,true,true,true,false));
                    c(!WarningRecoveryGate.eligible(28,false,true,true,true,true,false));
                    c(!WarningRecoveryGate.eligible(28,true,false,true,true,true,false));
                    c(!WarningRecoveryGate.eligible(28,true,true,false,true,true,false));
                    c(!WarningRecoveryGate.eligible(28,true,true,true,false,true,false));
                    c(!WarningRecoveryGate.eligible(28,true,true,true,true,false,false));
                    c(!WarningRecoveryGate.eligible(28,true,true,true,true,true,true));

                    // Unknown dialog (strict helper returns false) does not
                    // consume the successful acknowledgement and cannot pass
                    // the title gate. Bound probes by the original deadline.
                    WarningRecoveryGate g=new WarningRecoveryGate();
                    c(g.begin(100,15100));g.completed(false);
                    c(!g.acknowledged() && g.probes()==1);
                    c(!g.begin(349,15100));c(g.begin(350,15100));
                    g.completed(true);
                    c(g.acknowledged() && g.probes()==2);
                    c(!g.begin(600,15100));c(!g.begin(16000,30000));
                    WarningRecoveryGate h=new WarningRecoveryGate();
                    for(int tm=100;tm<15100;tm+=250){c(h.begin(tm,15100));h.completed(false);}
                    c(h.probes()==60 && !h.acknowledged());
                    c(!h.begin(15100,15100));

                    // Compile the actual reused policy source, not a copied
                    // string-matching implementation. Only the exact AOSP
                    // debug message, an owned app window and its same-token
                    // enabled/clickable OK may qualify.
                    String pkg="com.RobinNotBad.BiliClient.re.test";
                    String msg=DebugWarningPolicy.WARNING_MESSAGE;
                    c(DebugWarningPolicy.isOwnedInProcessApplicationWindow(2,2,true,true,true,true,true,pkg,pkg,pkg));
                    c(!DebugWarningPolicy.isOwnedInProcessApplicationWindow(3,2,true,true,true,true,true,pkg,pkg,pkg));
                    c(!DebugWarningPolicy.isOwnedInProcessApplicationWindow(2,2,true,true,true,true,true,"android",pkg,pkg));
                    c(!DebugWarningPolicy.isOwnedInProcessApplicationWindow(2,2,true,true,true,true,true,pkg,"other",pkg));
                    c(!DebugWarningPolicy.isOwnedInProcessApplicationWindow(2,2,true,true,true,false,true,pkg,pkg,pkg));
                    c(!DebugWarningPolicy.isOwnedInProcessApplicationWindow(2,2,true,false,true,true,true,pkg,pkg,pkg));
                    c(DebugWarningPolicy.isExactInProcessDialog(true,true,true,true,true,true,msg,"OK",null,"OK"));
                    c(!DebugWarningPolicy.isExactInProcessDialog(false,true,true,true,true,true,msg,"OK",null,"OK"));
                    c(!DebugWarningPolicy.isExactInProcessDialog(true,true,true,true,true,true,"unknown app permission","OK",null,"OK"));
                    c(!DebugWarningPolicy.isExactInProcessDialog(true,true,true,true,true,true,msg,"Allow",null,"OK"));
                    c(!DebugWarningPolicy.isExactInProcessDialog(true,true,true,true,false,true,msg,"OK",null,"OK"));
                    c(!DebugWarningPolicy.isActiveRootOwned(42,-1,1));
                    c(!DebugWarningPolicy.isOwnedApplicationWindow(3,1,true,true,42,42,pkg,pkg));
                    c(!DebugWarningPolicy.isExactDialogButton(42,42,42,43,msg,"OK",null,"OK",true,true));
                    c(!DebugWarningPolicy.isExactDialogButton(42,42,42,42,msg+" extra","OK",null,"OK",true,true));
                    int invalid=Integer.MAX_VALUE;
                    c(!DebugWarningPolicy.isOwnedApplicationWindow(1,1,true,true,invalid,invalid,pkg,pkg));
                    c(!DebugWarningPolicy.isActiveRootOwned(invalid,1,1));
                    c(!DebugWarningPolicy.isExactDialogButton(invalid,invalid,invalid,invalid,msg,"OK",null,"OK",true,true));
                    c(DebugWarningPolicy.isOwnedApplicationWindow(1,1,true,true,0,0,pkg,pkg));
                    c(DebugWarningPolicy.isActiveRootOwned(0,1,1));
                    c(DebugWarningPolicy.isExactDialogButton(0,0,0,0,msg,"OK",null,"OK",true,true));
                    System.out.println("warning guard/policy controls="+total);
                }
            }''')
            compiler=shutil.which("javac")
            cmd=[compiler] if compiler else ["java","-m","jdk.compiler/com.sun.tools.javac.Main"]
            subprocess.run(cmd+["-d",td,str(POLICY),str(harness)],check=True,capture_output=True,timeout=20)
            run=subprocess.run(["java","-cp",td,"WarningGuardCheck"],check=True,capture_output=True,text=True,timeout=20)
            self.assertRegex(run.stdout,r"warning guard/policy controls=[0-9]+")
            self.assertGreater(int(run.stdout.strip().split("=")[1]),80)

        # Check the actual integration — the approved helper is the only
        # acknowledgement path, inside the bound guard, not a direct
        # manager call or extra title retry.
        self.assertLess(source.index('assertNotNull("connected window observer",runner.getUiAutomation())'),
                        source.index('page=open(MenuActivity.class)'))
        self.assertIn('if(node.getWindowId()<0)return null;',source)
        self.assertIn('active.getWindowId()!=o.window',source)
        self.assertEqual(source.count("Api28DebugWarning.acknowledge(runner)"),1)
        guarded=source.split("if(WarningRecoveryGate.eligible(",1)[1].split("if(glyph[0]!=null",1)[0]
        self.assertIn("Build.VERSION.SDK_INT,owner[0]==null,state[3]!=2",guarded)
        self.assertIn("state[0]==1,state[5]==1,state[6]==1,state[4]==1",guarded)
        self.assertIn("warningRecovery.begin(SystemClock.uptimeMillis(),titleDeadline)",guarded)
        self.assertIn("warningRecovery.completed(Api28DebugWarning.acknowledge(runner))",guarded)
        self.assertIn("final long titleDeadline=SystemClock.uptimeMillis()+15000",source)
        self.assertIn("accepted=!(score[0]<.45||score[1]<20);",source)
        title=source.split("while(SystemClock.uptimeMillis()<titleDeadline)",1)[1].split("if(titleSha==null)",1)[0]
        frame=title.split("try(FixtureFrame shot=realFrame(o,g,titleProof))",1)[1].split('titleSha=save(phase,"title",shot.bitmap)',1)[0]
        self.assertIn("SystemClock.uptimeMillis()>=titleDeadline",frame)
        self.assertIn("titleProof.lateFrame();break;",frame)
        self.assertIn("long remaining=titleDeadline-SystemClock.uptimeMillis()",title)
        self.assertIn("Math.min(80,remaining)",title)
        for forbidden in ("HiwearAnnouncementManager.present(", "HiwearAnnouncementManager.autoCheck(",
                          "executeShellCommand(", "setHiddenApi"):
            self.assertNotIn(forbidden,source)

if __name__=="__main__":
    unittest.main()
