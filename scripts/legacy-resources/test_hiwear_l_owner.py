"""API21 fallback never treats an invisible active root as a positive owner."""
import subprocess
import tempfile
from pathlib import Path
import unittest

ROOT=Path(__file__).resolve().parents[2]
SRC=ROOT/"app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/HiwearAccountVisualEvidence.java"

class OwnerLTests(unittest.TestCase):
    def test_visible_exact_independent_owner_only(self):
        s=SRC.read_text()
        method=s[s.index("    static boolean mayCheckLegacyInvisible("):s.index("    static boolean hiddenResultAccepted(")]
        source="""class OwnerL{
        METHOD
        static void need(boolean v){if(!v)throw new AssertionError();}
        public static void main(String[] args){
          need(mayCheckLegacyInvisible(21,true,true,true,false,true));
          need(!mayCheckLegacyInvisible(19,true,true,true,false,true));
          need(!mayCheckLegacyInvisible(28,true,true,true,false,true));
          need(!mayCheckLegacyInvisible(21,false,true,true,false,true));
          need(!mayCheckLegacyInvisible(21,true,false,true,false,true));
          need(!mayCheckLegacyInvisible(21,true,true,false,false,true));
          need(!mayCheckLegacyInvisible(21,true,true,true,true,true));
          need(!mayCheckLegacyInvisible(21,true,true,true,false,false));
          need(legacyVisibleRegistryPair(true,true,false,true,true,false,true,true));
          for(int i=0;i<8;i++){
            boolean[] v={true,true,false,true,true,false,true,true};v[i]=!v[i];
            need(!legacyVisibleRegistryPair(v[0],v[1],v[2],v[3],v[4],v[5],v[6],v[7]));
          }
        }
        }""".replace("METHOD",method)
        with tempfile.TemporaryDirectory() as tmp:
            p=Path(tmp)/"OwnerL.java";p.write_text(source)
            subprocess.run(["java",str(p)],check=True,timeout=30)
        self.assertIn("PointerWindow first=Api21.pointer(runner,a,local,null)",s)
        self.assertIn("PointerWindow second=Api21.pointer(runner,a,local,null)",s)
        self.assertIn("legacyRegistryActivity==a&&legacyRegistryOwner==owner",s)
        self.assertIn("if(!requiresPointerRegistry(a,owner))",s)
        self.assertIn("owner==ownedWindow(a)&&score[0]>=.45&&score[1]>=20",s)
        self.assertIn("proof.snapshot.same(snapshot(a,view,scrollId,true))&&clearPointerNow",s)
