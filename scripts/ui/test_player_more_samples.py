"""Exercise the actual settling loop against the original call traces, without Android."""
from pathlib import Path
import subprocess as sp
import tempfile
import unittest

UI = Path(__file__).resolve().parents[2] / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui"
p = (UI / "PlayerMoreSortTouch.java").read_text()
o = (UI / "OfflineFeedDeviceEvidence.java").read_text()


def cut(s,start,end):
    i=s.index(start)
    return s[i:s.index(end,i)]
java="""
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;
class Probe {
 static class Activity {}
 static class Instrumentation { void runOnMainSync(Runnable r){r.run();} }
 static class Rect { int y; Rect(int n){y=n;} Rect(Rect r){y=r.y;}
   public boolean equals(Object o){return o instanceof Rect && ((Rect)o).y==y;}
   public String toString(){return "Rect(27,"+y+"-219,"+(y+27)+")";} }
 static class Bitmap {
   int seq; Bitmap(int n){seq=n;} enum Config {ARGB_8888}
   Bitmap copy(Config c,boolean m){trace+="C";return new Bitmap(seq);}
   void recycle(){trace+="R";} int getWidth(){return 1;} int getHeight(){return 1;}
   void getPixels(int[] p,int a,int b,int c,int d,int e,int f){trace+="P";p[0]=kind.equals("body")?seq*255:0;}
 }
 static int iteration,readNo,saved; static String kind,trace;
 static class OfflineFeedDeviceEvidence {
    static Bitmap capture(Instrumentation i,Activity a){trace+="F";return kind.equals("noFrame")?null:new Bitmap(iteration);}
    static class EntryTarget {
       Rect card,title,ink,crop; int[] mask={1};
       EntryTarget(){card=title=ink=crop=new Rect(223);}
       double[] score(Bitmap b){trace+="S";return new double[]{kind.equals("low")?.4499:.45,20};}
""" +cut(o,'boolean same(EntryTarget t)','double[] score(Bitmap screen)')+"""
    }
 }
 static List<String> logs=new ArrayList<>();
 static class android {static class util {static class Log {
    static void i(String tag,String s){logs.add(s);}
    static void w(String tag,String s){throw new AssertionError(s);}
 }}}
 static class SystemClock { static long uptimeMillis(){trace+="T";return 3500L*iteration++;}
    static void sleep(long ms){trace+=ms==80?"A":"B";readNo=0;} }
 interface Capture {void save(Activity a,String name,Bitmap b);}
 static int currentWindow(Instrumentation i,Activity a){
   trace+="W";
   if(kind.equals("noOwner"))return -1;
   return kind.equals("owner")&&iteration==2&&readNo==1?150:149;
 }
 static List<OfflineFeedDeviceEvidence.EntryTarget> sample(){
   trace+="G";
   if(kind.equals("fallback")||(kind.equals("earlier")||kind.equals("saveFail"))&&iteration==2)return null;
   var t=new OfflineFeedDeviceEvidence.EntryTarget();
   if(++readNo==2&&iteration==2)switch(kind){
     case "missing":return null;
     case "mask":t.mask[0]=2;break;
     case "title":t.title=new Rect(224);break;
     case "position":t.ink=new Rect(224);break;
   }
   return List.of(t);
 }
""" + cut(p,'interface Glyphs','private static List<OfflineFeedDeviceEvidence.EntryTarget> labels')+cut(p,'private static List<OfflineFeedDeviceEvidence.EntryTarget> read(','private static void recheck(')+"""
 // T clock, W owner, G glyph read, F capture, S score, P pixel row, C copy,
 // R recycle, A/B original 80/90 ms sleep, D diagnostic sink.
 static void check(String mode,String expected,String detail)throws Exception{
   kind=mode;iteration=readNo=0;saved=-1;logs.clear();trace="";
   try(Proof ok=settled(new Instrumentation(),new Activity(),Probe::sample,"label",(a,n,b)->{
      trace+="D";saved=b.seq;if(mode.equals("saveFail"))throw new AssertionError("sink");
   })){
      if(detail!=null)throw new IllegalStateException("unexpected PASS "+mode);
   }catch(AssertionError fail){
      if(detail==null||!fail.getMessage().contains("compositor not settled for label: ")||
         !fail.getMessage().contains(detail))throw fail;
      if(mode.equals("earlier")&&saved!=1)throw new AssertionError("wrong bitmap");
   }
   if(!trace.equals(expected))throw new AssertionError(mode+" "+trace+" != "+expected);
 }
 public static void main(String[] args)throws Exception{
    String first="TWGFWGSCBT", rejected=first+"WGFWGSRRCRBTDR";
    check("stable",first+"WGFWGSPPRRR",null);
    check("missing",rejected,"source=TERMINAL sample=2 sampleReason=AFTER_NULL");
    check("position",rejected,"sampleReason=INK_CHANGED");
    check("title",rejected,"sampleReason=TITLE_CHANGED");
    check("mask",rejected,"sampleReason=MASK_CHANGED");
    check("owner",first+"WGFWSRRBTDR","source=EARLIER sample=1 sampleReason=FIRST_MATCH");
    check("earlier",first+"WGRATDR","reason=BEFORE_NULL lastTarget=1 lastTargetReason=FIRST_MATCH missingRun=1 source=EARLIER sample=1 sampleReason=FIRST_MATCH sampleStartToExitMs=7000");
    check("fallback","TWGATWGATWFWDR","lastTarget=0 lastTargetReason=NONE missingRun=2 source=POST_TIMEOUT");
    check("noOwner","TWATWATW","reason=NO_OWNER");
    check("noFrame","TWGFTWGFTWF","reason=NO_FRAME");
    check("low","TWGFWGSCRBTWGFWGSRCRBTDR","sampleReason=SCORE_LOW");
    check("body",first+"WGFWGSPPRRCBTDRR","sampleReason=FRAME_CHANGED");
    check("saveFail",first+"WGRATDR","source=SAVE_FAILED");
 }
}
"""


class PlayerMoreSamples(unittest.TestCase):
    def test_real_guard_and_original_traces(self):
        with tempfile.TemporaryDirectory() as d:
            path = Path(d) / "Probe.java"
            path.write_text(java)
            sp.run(["java", str(path)], check=True, timeout=35)


if __name__ == "__main__":
    unittest.main()
