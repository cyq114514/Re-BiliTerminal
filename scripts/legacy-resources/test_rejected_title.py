"""Replay actual Java crop serialization and EntryTarget scoring with synthetic pixels."""
from pathlib import Path
import tempfile
import subprocess
import unittest

from rejected_title import verify
from evidence import verify_result

UI = Path(__file__).resolve().parents[2] / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui"


class RejectedTitleTest(unittest.TestCase):
    def test_original_sample_only(self):
        src = (UI/'HiwearLegacyAutomaticContract.java').read_text()
        entry = (UI/'OfflineFeedDeviceEvidence.java').read_text()
        pair = src.split('// BEGIN REJECTED TITLE PAIR')[1].split('// END REJECTED TITLE PAIR')[0]
        probe = src[src.index('private static final class TitleProbe'):src.index('/** Passive snapshot')]
        score = entry.split('static final class EntryTarget {')[1].split('static EntryTarget target(')[0]
        self.assertNotIn('takeScreenshot',pair)
        self.assertEqual(src.count('titleProof.rejected.save('),1)
        self.assertIn('if(!titleProof.late&&titleProof.rejected!=null)',src.split('if(titleSha==null){')[1])
        with tempfile.TemporaryDirectory() as tmp:
            p=Path(tmp)
            (p/'hiwear-auto').mkdir()
            program = """
import java.io.*;
import java.security.*;
import java.util.*;
class Test {
 static String rect(Rect r){return "";}
 static class Rect {
   int left,top,right,bottom;
   Rect(){}
   Rect(int a,int b,int c,int d){left=a;top=b;right=c;bottom=d;}
   Rect(Rect r){this(r.left,r.top,r.right,r.bottom);}
   int width(){return right-left;}int height(){return bottom-top;}
   int centerX(){return (left+right)/2;}int centerY(){return (top+bottom)/2;}
   boolean contains(Rect r){return r.left>=left&&r.top>=top&&r.right<=right&&r.bottom<=bottom;}
   boolean intersect(int a,int b,int c,int d){return new Rect(a,b,c,d).contains(this);}
   void offset(int x,int y){left+=x;right+=x;top+=y;bottom+=y;}
   void inset(int x,int y){left+=x;right-=x;top+=y;bottom-=y;}
 }
 static class Bitmap {
   int[] data=new Random(100).ints(480*800).toArray();
   int getWidth(){return 480;}int getHeight(){return 800;}
   void getPixels(int[] a,int start,int stride,int x,int y,int w,int h){
     for(int j=0;j<h;j++)System.arraycopy(data,(y+j)*480+x,a,start+j*stride,w);
   }
 }
 static class OfflineFeedDeviceEvidence{static final class EntryTarget{
""" + score + "}" + probe + pair + """
 public static void main(String[] args)throws Exception{
   Bitmap f=new Bitmap();Rect r=new Rect(77,253,169,276);
   int[] m=new Random(101).ints(r.width()*r.height(),0,256).toArray();
   var g=new OfflineFeedDeviceEvidence.EntryTarget(r,r,r,r,m);
   TitleProbe p=new TitleProbe();p.geometry=new int[]{75,250,0,0,0,0,0,251,279,77,253,169,276,75,250,401,532,75,250,401,532};p.lastWindow=130;p.hit(13);
   double[] score=g.score(f);
   if(score[0]>=.45||score[0]<=.001)throw new AssertionError();
   p.score(score,null,g,f);
   if(p.rejected!=null)throw new AssertionError();
   p.hit(13);score[0]=0;
   p.score(score,g,g,f);
   if(p.rejected!=null)throw new AssertionError();
   p.hit(13);p.score(g.score(f),g,g,f); // tie, not an improvement
   if(p.rejected!=null)throw new AssertionError();
   p=new TitleProbe();p.geometry=new int[]{75,250,0,0,0,0,0,251,279,77,253,169,276,75,250,401,532,75,250,401,532};p.lastWindow=130;p.hit(13);
   p.score(g.score(f),g,g,f);
   Arrays.fill(f.data,0);Arrays.fill(m,0);
   p.hit(13);p.score(new double[]{0,0},g,g,f);
   p.rejected.save(new File("."),"round");
   System.out.print(p.bestCoverage+","+p.bestContrast);
 }
}"""
            (p/'Test.java').write_text(program)
            result=subprocess.run(['java','Test.java'],cwd=p,capture_output=True,text=True,timeout=30)
            self.assertEqual(result.returncode,0,result.stderr)
            data=(p/'hiwear-auto/hiwear-auto-round-180-rejected.bin').read_bytes()
            raw=('INSTRUMENTATION_RESULT: stream=FAIL: java.lang.AssertionError: HIWEAR_AUTO_TITLE round recommend physical=480,800 '
                 'counts=152,151,150,150,150,150,150,150,150,150,150,150,150,150 window=130 area=83640 '
                 'shown=75,250,401,532 scroll=75,250,401,532 score='+result.stdout+' late=0 state=1,1,0,2,0,1,1,1,1,0,4,0 warning=0,0'
                 '\n\tat com.RobinNotBad.BiliClient.ui.HiwearLegacyAutomaticContract.touch'
                 '(HiwearLegacyAutomaticContract.java:708)\nINSTRUMENTATION_CODE: 0\n')
            self.assertEqual(verify(data,raw,'round')[:2],(1,130))
            geometry="73,259,0,0,79,297,6,38,6,38,328,273,0,24,480,776,73,240,407,565"
            bound=raw.replace("warning=0,0","warning=0,0 originBracket=1,130;"+geometry+";"+geometry)
            self.assertEqual(verify(data,bound,'round')[:2],(1,130))
            with self.assertRaises(ValueError):verify(data,bound.replace("originBracket=1,130;","originBracket=2,130;"),'round')
            with self.assertRaises(ValueError):verify_result(raw,'21','hiwear-auto-round','180')
            for d,r,s in [(data[:-1],raw,'round'),(data,raw*2,'round'),(data,raw,'square'),
                          (data,raw.replace('window=130','window=131'),'round'),
                          (data,raw.replace('score='+result.stdout,'score=449,18'),'round')]:
                with self.assertRaises(ValueError): verify(d,r,s)
