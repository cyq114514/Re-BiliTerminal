"""Exercise the actual pure initial editor tap state, not Android UI/IME acceptance."""
import subprocess
import tempfile
import unittest
from pathlib import Path


class HiwearInitialEditActivationTest(unittest.TestCase):
    def test_only_deliberate_tap_sequence_releases(self):
        repo=Path(__file__).resolve().parents[2]
        source=(repo/"app/src/main/java/com/RobinNotBad/BiliClient/hiwear/HiwearCredentialEditText.java").read_text()
        methods=source.split("// BEGIN HIWEAR EDIT ACTIVATION (host-tested exact state + distance)",1)[1].split("// END HIWEAR EDIT ACTIVATION",1)[0]
        body="""class InitialEditProbe {
          SOURCE
          static void need(boolean v){if(!v)throw new AssertionError();}
          public static void main(String[] args){
            InitialTap t=new InitialTap();
            need(!t.finish(10,10,1,8,100,100));need(!t.mayLongPress());
            t.begin(10,10,1);need(t.mayLongPress());t.observe(12,12,1,8);
            need(t.finish(11,11,1,8,100,100));need(!t.mayLongPress());
            t.begin(10,10,1);t.observe(28,10,1,8);t.observe(10,10,1,8);
            need(!t.mayLongPress()&&!t.finish(10,10,1,8,100,100)); // drag-back never unlocks
            t.begin(10,10,1);t.cancel();need(!t.finish(10,10,1,8,100,100));
            t.begin(10,10,1);t.observe(10,10,2,8);need(!t.finish(10,10,1,8,100,100));
            t.begin(1,1,1);need(!t.finish(-1,1,1,8,100,100));
            t.begin(10,10,2);need(!t.finish(10,10,1,8,100,100));
            t.begin(5,5,1);need(!t.finish(Float.NaN,5,1,8,100,100));
            need(stayedWithinTap(7,7,0,0,10));
            need(!stayedWithinTap(8,8,0,0,10));
          }
        }""".replace("SOURCE",methods)
        with tempfile.TemporaryDirectory() as t:
            path=Path(t)/"InitialEditProbe.java";path.write_text(body)
            subprocess.run(["java",str(path)],check=True,timeout=30)
