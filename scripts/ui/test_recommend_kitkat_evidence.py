"""Compile and exercise the pure identity for KitKat focus diagnostics and the isolated exact crash action."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

HERE = Path(__file__).resolve()
SOURCE = HERE.parents[2]/"app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/RecommendCardsAcceptance.java"

class KitkatSystemEvidenceTest(unittest.TestCase):
    def test_exact_identity_and_unknown_dialogs(self):
        source=SOURCE.read_text()
        pure=source.split("// BEGIN PURE KITKAT SYSTEM ERROR IDENTITY",1)[1].split("// END PURE KITKAT SYSTEM ERROR IDENTITY",1)[0]
        self.assertIsNotNone(shutil.which("java"),"Java source launcher required for real pure classifier")
        with tempfile.TemporaryDirectory() as td:
            java=Path(td)/"KitkatIdentityCheck.java"
            java.write_text('public class KitkatIdentityCheck {\n'+pure+r'''
            static void require(boolean c) { if(!c) throw new AssertionError(); }
            public static void main(String[] a) {
                require(systemStringIdentity(1,"android","string","aerr_process","aerr_process"));
                require(!systemStringIdentity(0,"android","string","aerr_process","aerr_process"));
                require(!systemStringIdentity(1,"unknown","string","aerr_process","aerr_process"));
                require(!systemStringIdentity(1,"android","id","aerr_process","aerr_process"));
                require(!systemStringIdentity(1,"android","string","permission","aerr_process"));
                String exact="fixed synthetic process crash";
                require(exactSystemNode(exact,exact,false,"android","android.widget.TextView",1,1,true,true,false));
                require(!exactSystemNode(null,"PRIVATE",false,"android","android.widget.TextView",1,1,true,true,false));
                require(!exactSystemNode(exact,"contains "+exact,false,"android","android.widget.TextView",1,1,true,true,false));
                require(!exactSystemNode(exact,exact,false,"other","android.widget.TextView",1,1,true,true,false));
                require(!exactSystemNode(exact,exact,false,"android","android.widget.TextView",1,2,true,true,false));
                require(!exactSystemNode(exact,exact,false,"android","android.widget.TextView",1,1,false,true,false));
                require(!exactSystemNode(exact,exact,false,"android","android.widget.TextView",-1,-1,true,true,false));
                require(!exactSystemNode(exact,exact,false,"android","android.widget.TextView",Integer.MAX_VALUE,Integer.MAX_VALUE,true,true,false));
                require(exactSystemNode(exact,exact,false,"android","android.widget.TextView",0,0,true,true,false));
                require(exactSystemNode(exact,exact,true,"android","android.widget.Button",1,1,true,true,true));
                require(!exactSystemNode(exact,exact,true,"android","android.widget.Button",1,1,true,false,true));
                require(!exactSystemNode(exact,exact,true,"android","android.widget.Button",1,1,true,true,false));
                require(!exactSystemNode(exact,exact,true,"android","android.widget.TextView",1,1,true,true,true));
                for (int mask=0;mask<16;mask++) {
                    for (String kind : new String[]{"acore-crash","acore-anr","other",null}) {
                        boolean observed=knownAcoreCrash((mask&1)==0?19:30,(mask&2)!=0,
                                (mask&4)==0,(mask&8)==0,kind);
                        require(observed==(mask==0 && "acore-crash".equals(kind)));
                    }
                }
                require(kitkatErrorKind(true,true,1,0,1,0).equals("acore-crash"));
                require(kitkatErrorKind(true,true,0,1,1,1).equals("acore-anr"));
                require(kitkatErrorKind(true,false,1,0,1,0).equals("other"));
                require(kitkatErrorKind(false,true,1,0,1,0).equals("other"));
                require(kitkatErrorKind(true,true,2,0,1,0).equals("other"));
                require(kitkatErrorKind(true,true,1,1,1,1).equals("other"));
                require(kitkatErrorKind(true,true,0,0,1,0).equals("other"));
                require(kitkatErrorKind(true,true,0,1,1,0).equals("other"));
                require(kitkatErrorKind(true,true,1,0,2,0).equals("other"));
            }
            }''')
            # Source-file launcher compiles and runs the *actual* extracted
            # Java methods (also works in the cloud JRE with jdk.compiler).
            subprocess.run(["java",str(java)],check=True,cwd=td,capture_output=True,timeout=20)
        evidence=source.split("private static String systemErrorText(",1)[1].split("private String focusEvidence(",1)[0]
        for unwanted in ("performAction(", "ACTION_CLICK", ".click(", ".dismiss(", "takeScreenshot(", "sendPointerSync("):
            self.assertNotIn(unwanted,evidence)
        self.assertIn('getIdentifier(key, "string", "android")', evidence)
        self.assertIn('resourceName.equals(node.getViewIdResourceName())', evidence)
        self.assertIn('again.getWindowId() == id', evidence)
        self.assertIn('root.equals(again)', evidence)
        self.assertIn('!node.refresh()', evidence)
        self.assertIn('id == Integer.MAX_VALUE', evidence)
        self.assertIn('(same ? kind : "other")',evidence)
        action=source.split("private void acknowledgeAcore(",1)[1].split("private Bitmap textFrame(",1)[0]
        self.assertEqual(action.count("button.performAction("),1)
        self.assertLess(action.index("acoreAttempted = true"),action.index("button.performAction("))
        self.assertIn("kitkatFocusEvidence(observed)",action)
        self.assertIn("kitkatFocusEvidence(fresh)",action)
        self.assertIn("root.equals(fresh[0])",action)
        self.assertIn('!"android:id/button1".equals(button.getViewIdResourceName())',action)
        self.assertIn("SystemClock.elapsedRealtime() >= deadline",action)
        self.assertIn("exactSystemNode(close",action)
        self.assertNotIn("sendPointerSync",action)
        # The diagnostic carries only finite labels, booleans and bounded
        # counts; no unrecognised text, process or ID is included in its print.
        report=evidence.split('return prefix + " exactError="',1)[1].split(";",1)[0]
        self.assertNotIn("getText()",report)
        self.assertNotIn("getPackageName()",report)
        self.assertNotIn("getViewIdResourceName()",report)

if __name__ == "__main__":
    unittest.main()
