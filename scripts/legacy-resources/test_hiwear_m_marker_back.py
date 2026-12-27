"""M owner marker is not a functional-label bypass; Back diagnostics never replace the gate."""
import subprocess
import tempfile
from pathlib import Path
import unittest

ROOT=Path(__file__).resolve().parents[2]
EVIDENCE=ROOT/"app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/HiwearAccountVisualEvidence.java"
MANUAL=EVIDENCE.with_name("HiwearManualAnnouncementContract.java")

class MarkerBackMTest(unittest.TestCase):
    def test_fixed_line_complete_ink_not_clipped(self):
        s=EVIDENCE.read_text()
        physical=s[s.index("    static boolean physicalInkInside("):s.index("    // END HIWEAR PHYSICAL GLYPH GEOMETRY")]
        line=s.split("// BEGIN COMPLETE FIXED IME LINE INK",1)[1].split("// END COMPLETE FIXED IME LINE INK",1)[0]
        source="""class Marker {
        METHODS
        static void need(boolean b){if(!b)throw new AssertionError();}
        static int[] alpha(){
          int[] p=new int[40*20];
          for(int y=6;y<12;y++)for(int x=10;x<26;x++)p[y*40+x]=255;
          return p;
        }
        static int[] scan(int[] a,int originX,int originY,int showR,int viewportT){
          return completeImeLineInk(a,40,20,2,16,originX,originY,0,0,showR,384,0,viewportT,384,384,384,384,true,false);
        }
        public static void main(String[] args){
          int[] a=alpha(),box=scan(a,100,120,384,50);
          need(box!=null&&box[0]==10&&box[1]==6&&box[2]==26&&box[3]==12);
          need(scan(alpha(),100,120,120,50)==null); // actual view clipping
          need(scan(alpha(),100,120,384,130)==null); // actual viewport clipping
          need(scan(alpha(),0,0,384,0)==null); // physical native circle
          a=alpha();a[2*40+10]=96;need(scan(a,100,120,384,50)==null);
          a=alpha();a[15*40+10]=255;need(scan(a,100,120,384,50)==null);
          a=alpha();a[6*40]=255;need(scan(a,100,120,384,50)==null);
          a=alpha();a[6*40+39]=255;need(scan(a,100,120,384,50)==null);
          need(scan(new int[800],100,120,384,50)==null);
          a=new int[800];for(int x=10;x<18;x++)a[6*40+x]=255;
          need(scan(a,100,120,384,50)==null); // thin/dot proof denied
          need(scan(new int[799],100,120,384,50)==null);
        }
        }""".replace("METHODS",physical+line)
        with tempfile.TemporaryDirectory() as tmp:
            j=Path(tmp)/"Marker.java";j.write_text(source)
            subprocess.run(["java",str(j)],check=True,timeout=30)
        self.assertIn("Build.VERSION.SDK_INT!=30||!surface.nativeRound||surface.logicalRound",s)
        self.assertIn("R.id.hiwear_account_privacy",s)
        self.assertIn("FIXED_PRIVACY.contentEquals(text.getText())",s)
        self.assertIn("FIXED_PRIVACY.contentEquals(layout.getText())",s)
        self.assertIn("layout.getEllipsisCount(line)!=0",s)
        self.assertIn("token==other.token&&line==other.line&&glyph.same(other.glyph)",s)
        self.assertIn("score[0]>=.45&&score[1]>=20",s)
        self.assertIn("SystemClock.uptimeMillis()-stableSince>=300",s)
        self.assertEqual(s.count("fixedPrivacyLine(a,s,window)"),1)
        self.assertEqual(s.count("ownMarker(a,scrollId)"),2)
        self.assertIn("clearPointerNow(a,owner,pointPath(hit.centerX(),hit.centerY()))",s)

    def test_back_original_route_and_pre_cleanup_trace(self):
        s=MANUAL.read_text()
        self.assertEqual(s.count("sendSingleBack();"),2)
        self.assertNotIn("sendKeyDownUpSync",s)
        self.assertEqual(s.count("KeyEvent.KEYCODE_BACK"),2)
        self.assertIn("new KeyEvent(down,down,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_BACK",s)
        self.assertIn("new KeyEvent(down,SystemClock.uptimeMillis(),KeyEvent.ACTION_UP,KeyEvent.KEYCODE_BACK",s)
        self.assertIn("firstPage = page = runner.waitForMonitorWithTimeout",s)
        self.assertIn("firstPage!=rebuilt.activity && firstPage!=ordinary.activity",s)
        self.assertEqual(s.count('awaitOwnedWindow(about);'),2)
        self.assertIn("long until=SystemClock.uptimeMillis()+6500;",s)
        self.assertIn('require(page.isFinishing()||page.isDestroyed(),"actual back closed first announcement");',s)
        self.assertIn('require(page.isFinishing()||page.isDestroyed(),"actual second back closed announcement");',s)
        self.assertIn("if(backAttempted)saveBackFailure(t);\n            throw t;\n        } finally {",s)
        self.assertIn('backObserve("first-failure-before-cleanup",true);',s)
        self.assertIn("unregisterActivityLifecycleCallbacks(backLifecycle)",s)
        self.assertIn("HIWEAR_BACK_DIAGNOSTIC_ONLY",s)
        self.assertIn("backTrace.size()>=64",s)
        self.assertIn("Math.min(12,windows.size())",s)
        for filename in ("scripts/ui/run-on-device.sh","scripts/legacy-resources/device.sh"):
            source=(ROOT/filename).read_text()
            self.assertIn("HIWEAR_BACK_DIAGNOSTIC_ONLY",source)
            self.assertIn("-back-diagnostics.txt",source)
            self.assertIn("-le 65536",source)

class LoadedTitleTest(unittest.TestCase):
    def test_one_physical_stroke_only_before_paint_on_low_forced_round_title(self):
        s=MANUAL.read_text()
        policy=s[s.index("    static int titleStroke("):s.index("    private Painted reveal(")]
        source="""class Placement {
        POLICY
        static void need(boolean ok){if(!ok)throw new AssertionError();}
        public static void main(String[] args){
            need(titleStroke(true,1080,1920,1200,82)==240);
            need(titleStroke(true,1080,1920,1042,82)==0);
            need(titleStroke(true,1080,1920,800,82)==0);
            need(titleStroke(false,1080,1920,1200,82)==0);
            need(titleStroke(true,240,240,190,24)==0);
            need(titleStroke(true,1080,1920,1200,0)==0);
        }
        }""".replace("POLICY",policy)
        with tempfile.TemporaryDirectory() as tmp:
            j=Path(tmp)/"Placement.java";j.write_text(source)
            subprocess.run(["java",str(j)],check=True,timeout=30)
        self.assertIn('drag==0&&HEAD.equals(marker)&&"round-180".equals(caseTag)',s)
        self.assertIn('if(stroke>0){physicalScroll(a,stroke);continue;}',s)
        self.assertIn('boolean same=target.same(latest)&&after==id;',s)
        self.assertIn('boolean good=same&&score[0]>=.45&&score[1]>=20;',s)
        self.assertIn('if(good&&priorWindow==id&&target.same(previous)&&priorScore!=null&&previousFrame!=null)',s)
