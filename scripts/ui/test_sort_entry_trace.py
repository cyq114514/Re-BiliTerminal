"""Compile the actual settled gate with pure host fakes; no Android/device claims."""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT=Path(__file__).resolve().parents[2]
JAVA=ROOT/"app/src/androidTest/java/com/RobinNotBad/BiliClient/ui"
TEXT=(JAVA/"PlayerMoreSortTouch.java").read_text()
TRACE=(JAVA/"SortEntryTrace.java").read_text().split("\n",1)[1]
GATE=TEXT[TEXT.index("    private static Proof settled("):TEXT.index("    private static void recheck(")]

class EntryTraceTest(unittest.TestCase):
    def test_exact_gate_and_finite_diagnostic(self):
        program=TRACE+"""
class Host {
 static String mode, calls; static int time, poll, reads, frames;
 static class Instrumentation{} static class Activity{}
 static class SystemClock {static long uptimeMillis(){return time;}static void sleep(long n){time+=n;}}
 static class Bitmap {
   static class Config {static final int ARGB_8888=1;}
   final int id;
   Bitmap(){this(++frames);}
   Bitmap(int id){this.id=id;}
   Bitmap copy(int c,boolean b){return mode.equals("late-copy-null")?null:new Bitmap(id);}
   void recycle(){}
 }
 static class android {static class util {static class Log {static void i(String a,String b){}}}}
 interface Capture {void save(Activity a,String s,Bitmap b)throws Exception;}
 interface Glyphs {java.util.List<OfflineFeedDeviceEvidence.EntryTarget> read();}
 static class OfflineFeedDeviceEvidence {
   static class EntryTarget {int ink; double[] score(Bitmap b){return mode.equals("score")?new double[]{.44,20}:new double[]{.8,30};}}
   static Bitmap capture(Instrumentation i,Activity a){calls+="C";if(mode.equals("frame")){time+=500;return null;}return new Bitmap();}
 }
 static class Proof {Bitmap frame;java.util.List<OfflineFeedDeviceEvidence.EntryTarget> targets;int window;
   Proof(Bitmap b,java.util.List<OfflineFeedDeviceEvidence.EntryTarget> t,int w){frame=b;targets=t;window=w;}void close(){} }
 static class EntryGlyphProbe implements Glyphs {
   final SortEntryTrace trace=new SortEntryTrace();SortEntryTrace.Sample last=SortEntryTrace.UNAVAILABLE;int failures=0;
   java.util.List<String> report;
   public java.util.List<OfflineFeedDeviceEvidence.EntryTarget> read(){return data();}
   SortEntryTrace.Observation record(java.util.List<OfflineFeedDeviceEvidence.EntryTarget> b,java.util.List<OfflineFeedDeviceEvidence.EntryTarget> a,
     boolean frame,int win,int next,SortEntryTrace.Sample p,SortEntryTrace.Sample q,boolean same,boolean match,boolean stable){
     if(mode.equals("late-unavailable")&&frame){trace.unavailable();return null;}
     return trace.observe(SortEntryTrace.outcome(b!=null,frame,win==next,a!=null,same,same,match,stable),win,next,p,q);}
   void failure(SortEntryTrace.FrameSource source,SortEntryTrace.Observation retained){
     failures++;report=trace.report(source,retained);}

 }
 static int currentWindow(Instrumentation i,Activity a){calls+="W";return mode.equals("window")?((++poll)%2==0?8:7):7;}
 static java.util.List<OfflineFeedDeviceEvidence.EntryTarget> data(){
   calls+="R";reads++;
   if(mode.equals("before")||mode.equals("after")&&reads%2==0
       ||mode.equals("late-omitted")&&(reads<9||reads>10)
       ||mode.startsWith("late-")&&!mode.equals("late-omitted")&&reads>2)return null;
   OfflineFeedDeviceEvidence.EntryTarget t=new OfflineFeedDeviceEvidence.EntryTarget();t.ink=mode.equals("moving")?reads:1;
   return java.util.Collections.singletonList(t);
 }
 static java.util.List<OfflineFeedDeviceEvidence.EntryTarget> read(Instrumentation i,Glyphs g){return g.read();}
 static boolean same(java.util.List<OfflineFeedDeviceEvidence.EntryTarget> a,java.util.List<OfflineFeedDeviceEvidence.EntryTarget> b){
   return a!=null&&b!=null&&a.get(0).ink==b.get(0).ink;
 }
 static boolean sameFrame(Bitmap a,Bitmap b){return !mode.equals("unstable");}
 static void saveOwnedFailure(Instrumentation i,Activity a,Capture c){
   if(c!=null)try{c.save(a,"readiness-failure",new Bitmap(99));}catch(Exception ignored){}
 }
 """+GATE+"""
 static void require(boolean b){if(!b)throw new AssertionError("host assertion");}
 static String run(String m,boolean enabled)throws Exception {
   mode=m;calls="";time=reads=poll=0;EntryGlyphProbe probe=new EntryGlyphProbe();boolean passed;
   try{settled(new Instrumentation(),new Activity(),enabled?probe:Host::data,"fixed",null).close();passed=true;}
   catch(AssertionError e){require(e.getMessage().startsWith("compositor not settled for fixed:"));passed=false;}
   require(passed==m.equals("pass"));require(probe.failures==(enabled&&!passed?1:0));
   if(!passed)require(time>=7000);
   return calls+":"+time+":"+reads;
 }
 static void retainedAttribution(String m,int expectedFrame,String expectedSource)throws Exception{
   mode=m;calls="";time=reads=poll=frames=0;EntryGlyphProbe probe=new EntryGlyphProbe();
   int[] saved={-1};
   try {settled(new Instrumentation(),new Activity(),probe,"fixed",(a,s,b)->{
       saved[0]=b.id;if(m.equals("late-save-failure"))throw new IllegalStateException();
     }).close();throw new AssertionError("false pass");}
   catch(AssertionError e){require(e.getMessage().startsWith("compositor not settled for fixed:"));}
   require(saved[0]==expectedFrame&&probe.failures==1);
   String header=probe.report.get(0);
   System.out.println(m+" saved="+saved[0]+" "+header);
   if(!header.contains(expectedSource))throw new AssertionError("retained-frame attribution missing or wrong");
   if(expectedSource.equals("frame_source=RETAINED_SAMPLE")){
      int n=m.equals("late-omitted")?9:1;
      require(header.contains("frame_observation={n="+n+" result=MATCH window=7 after=7"));
      require(probe.report.get(probe.report.size()-1).contains("result=BEFORE_MISSING"));
      if(n==9)for(String row:probe.report.subList(1,probe.report.size()))require(!row.startsWith("n=9 "));
   }else require(!header.contains("frame_observation="));
 }
 public static void main(String[] args)throws Exception{
   for(String m:new String[]{"pass","before","after","window","moving","frame","score","unstable"})
      require(run(m,true).equals(run(m,false)));
   require(SortEntryTrace.admitted(30,true,true,384,384,320,1f,false));
   require(!SortEntryTrace.admitted(28,true,true,384,384,320,1f,false));
   require(!SortEntryTrace.admitted(30,true,false,384,384,320,1f,false));
   require(!SortEntryTrace.admitted(30,false,true,384,384,320,1f,false));
   require(!SortEntryTrace.admitted(30,true,true,360,384,320,1f,false));
   require(!SortEntryTrace.admitted(30,true,true,384,384,321,1f,false));
   require(!SortEntryTrace.admitted(30,true,true,384,384,320,1.8f,false));
   require(!SortEntryTrace.admitted(30,true,true,384,384,320,1f,true));
   SortEntryTrace tr=new SortEntryTrace();
   Object marker=new Object(){public String toString(){throw new AssertionError("identity serialized");}};
   SortEntryTrace.Sample a=new SortEntryTrace.Sample(SortEntryTrace.Missing.PRESENT,marker,Integer.MAX_VALUE,-3000,27);
   SortEntryTrace.Sample b=new SortEntryTrace.Sample(SortEntryTrace.Missing.GLYPH_REJECTED,null,3);
   for(int i=0;i<200;i++)tr.observe(SortEntryTrace.Outcome.AFTER_MISSING,149,149,a,b);
   java.util.List<String> records=tr.report();require(records.size()==17);
   require(records.get(0).contains("total=200 omitted=184"));require(records.get(0).contains("AFTER_MISSING=200"));
   require(records.get(1).contains("before=PRESENT,NA,NA,27"));require(records.get(16).contains("n=200 "));
   require(SortEntryTrace.outcome(true,true,true,true,false,false,false,false)==SortEntryTrace.Outcome.GEOMETRY_CHANGED);
   require(SortEntryTrace.outcome(true,true,true,true,true,false,false,false)==SortEntryTrace.Outcome.MASK_CHANGED);
   require(SortEntryTrace.outcome(true,true,true,false,false,false,false,false)==SortEntryTrace.Outcome.AFTER_MISSING);
   retainedAttribution("late-retained",1,"frame_source=RETAINED_SAMPLE");
   retainedAttribution("late-omitted",1,"frame_source=RETAINED_SAMPLE");
   retainedAttribution("late-unavailable",1,"frame_source=UNBOUND_RETAINED");
   retainedAttribution("before",99,"frame_source=UNBOUND_FALLBACK");
   retainedAttribution("late-copy-null",99,"frame_source=UNBOUND_FALLBACK");
   retainedAttribution("late-save-failure",1,"frame_source=UNBOUND_SAVE_FAILED");
   System.out.println("actual gate call parity, no false PASS, bounded fixed fields");
 }
}
"""
        with tempfile.TemporaryDirectory() as tmp:
            path=Path(tmp)/"Host.java"
            path.write_text(program)
            subprocess.run(["javac",str(path)],check=True,capture_output=True,text=True)
            result=subprocess.run(["java","-cp",tmp,"Host"],capture_output=True,text=True)
            self.assertEqual(result.returncode,0,result.stdout+result.stderr)
            self.assertIn("actual gate call parity",result.stdout)

    def test_scope_and_original_invariants(self):
        self.assertEqual(TEXT.count("firstAudioEntryProbe(main,scale,legacy)"),1)
        self.assertIn("if (!legacy && target == audio)",TEXT)
        self.assertIn("a.getClass()!=SettingMainActivity.class",TEXT)
        self.assertIn("if(probe!=null)probe.failure(frameSource,retainedObservation);",GATE)
        self.assertIn("retainedObservation=diagnostic==null?null:frameObservation;",GATE)
        self.assertIn("SystemClock.uptimeMillis()+7000",GATE)
        self.assertIn("score[0]>=.45&&score[1]>=20",GATE)
        self.assertIn("boolean stable=match&&prior!=null&&prior.window==window&&same(prior.targets,before)&&sameFrame(prior.frame,frame);",GATE)
        self.assertIn("window==after?read(inst,provider):null",GATE)
        probe=TEXT[TEXT.index("    private static final class EntryGlyphProbe"):TEXT.index("    private static Proof settled(")]
        for forbidden in ("runOnMainSync", "waitForIdle", "sendStatus", ".sleep(", "post(", "sendPointer", "tap(", "drag(", "recreate("):
            self.assertNotIn(forbidden,probe)
        self.assertIn("return labels(a,this",probe)
