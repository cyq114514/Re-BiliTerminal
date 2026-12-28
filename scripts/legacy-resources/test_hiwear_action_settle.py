"""Exercise the actual KitKat pre-capture policy. Real pixels still require a device."""
from pathlib import Path
import subprocess
import tempfile
import unittest


class ActionSettleTest(unittest.TestCase):
    def test_continuity_and_broken_runs(self):
        root = Path(__file__).resolve().parents[2]
        src = (root / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/HiwearAccountVisualEvidence.java").read_text()
        policy = src.split("// BEGIN KITKAT ACTION SETTLE")[1].split("// END KITKAT ACTION SETTLE")[0]
        program = """class SettleTest {
            static class R { static class id {
                static int hiwear_account_scroll=10,hiwear_login=1,hiwear_cancel=2,hiwear_logout=3;
            }}
            static final class Snapshot {
                final int label;
                Snapshot(int label){this.label=label;}
                boolean same(Snapshot other){return label==other.label;}
            }
            static void check(boolean b){if(!b)throw new AssertionError();}
        """ + policy + """
            public static void main(String[] args){
                for(int action=1;action<=3;action++){
                    check(needsActionSettle(19,true,10,action));
                    check(!needsActionSettle(19,false,10,action));
                    check(!needsActionSettle(19,true,11,action));
                    check(!needsActionSettle(21,true,10,action));
                    check(!needsActionSettle(30,true,10,action));
                }
                check(!needsActionSettle(19,true,10,4));
                Object token=new Object();
                Snapshot label=new Snapshot(1);
                for(int fault=0;fault<8;fault++){
                    ActionSettle gate=new ActionSettle();
                    check(!gate.ready(100,7,token,20,label));
                    check(!gate.ready(599,7,token,20,new Snapshot(1)));
                    check(gate.ready(600,7,token,20,label));
                    check(!gate.ready(fault==0?99:680,fault==1?-1:fault==2?8:7,
                            fault==3?null:fault==4?new Object():token,fault==5?21:20,
                            fault==6?null:fault==7?new Snapshot(2):label));
                    check(!gate.ready(800,7,token,20,label));
                    check(!gate.ready(1299,7,token,20,label));
                    check(gate.ready(1300,7,token,20,label));
                }
            }
        }"""
        with tempfile.TemporaryDirectory() as directory:
            file = Path(directory) / "SettleTest.java"
            file.write_text(program)
            subprocess.run(["java", str(file)], check=True, timeout=30)
