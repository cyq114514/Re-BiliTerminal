"""Execute actual bracket-selection and one-capture gate with deterministic host doubles."""
from pathlib import Path
import subprocess
import tempfile
import unittest

SRC=next((Path(__file__).resolve().parents[2]/"app/src/androidTest/java").rglob("HiwearLegacyAutomaticContract.java"))

class SquareOrigin(unittest.TestCase):
    def test_bounded_existing_capture_and_owners(self):
        source=SRC.read_text()
        code=source[source.index("    private OfflineFeedDeviceEvidence.EntryTarget acceptedMenu;"):source.index("    private String[] touch(")]
        store=source.split('if(Build.VERSION.SDK_INT==21&&"menu".equals(phase)){')[1].split('}finally{shot.recycle();}')[0]
        store=store[:store.rfind('}')]
        self.assertLess(source.index('titleSha=save(phase,"title",shot)'),source.index(store.strip()))
        program="""
class Probe {
 static class Build {static class VERSION {static int SDK_INT;}}
 static class Owned {int window=116;}
 static class Bitmap {int getWidth(){return 480;}int getHeight(){return 800;}void recycle(){}}
 static class Runner {int shots;Runner getUiAutomation(){return this;}Bitmap takeScreenshot(){shots++;return new Bitmap();}}
 static class Rejected {int window(){return 116;}}
 static class TitleProbe {
   int originAttempts;int[] beforeOrigin,afterOrigin;String originBracket="";Rejected rejected;
   void hit(int n){} void score(double[] v,Object a,Object b,Bitmap f){}
   static String numbers(int[] a){return ""+a[0];}
 }
 static class OfflineFeedDeviceEvidence {static class EntryTarget{
   double[] value={.45,20}; double[] score(Bitmap f){return value;}
 }}
 static class Display {int widthPixels=480,heightPixels=800;}
 Display physical=new Display();boolean round;int ownerReads,extraSelects;
 final Runner runner=new Runner();
 boolean exactActive(Owned o,TitleProbe origin,boolean after){
   ownerReads++;
   if(origin!=null){extraSelects++;if(after)origin.afterOrigin=new int[]{72};else origin.beforeOrigin=new int[]{71};}
   return true;
 }
""" +code+ """
 void accepted(TitleProbe titleProof,OfflineFeedDeviceEvidence.EntryTarget g,Owned o,String titleSha){
""" +store+ """
 }
 static void require(boolean v){if(!v)throw new AssertionError();}
 public static void main(String[] args){
   for(int sdk:new int[]{19,21,28}) for(boolean round:new boolean[]{false,true}){
     Probe p=new Probe();Build.VERSION.SDK_INT=sdk;p.round=round;
     var o=new Owned();var g=new OfflineFeedDeviceEvidence.EntryTarget();var menu=new TitleProbe();
     o.window=115;
     require(p.realFrame(o,g,menu)!=null);p.accepted(menu,g,o,"abc");
     require(menu.originAttempts==(sdk==21&&!round?1:0));
     o.window=116;
     var rec=new TitleProbe();g.value=new double[]{.44999,225};
     for(int i=0;i<8;i++){
       require(p.realFrame(o,g,rec)==null); // high contrast alone cannot pass
       rec.rejected=new Rejected();rec.originBracket="pair";
       if(i==0)require(p.menuOrigin(rec).equals(sdk==21&&!round?" menuOrigin=115,abc;71;72":""));
     }
     require(rec.originAttempts==(sdk==21?6:0));
     require(rec.beforeOrigin==null&&rec.afterOrigin==null);
     require(p.extraSelects==2*(rec.originAttempts+menu.originAttempts));
     require(p.ownerReads==18&&p.runner.shots==9);
     g.value=new double[]{.9999,19.99};require(p.realFrame(o,g)==null);
     require(p.ownerReads==20&&p.runner.shots==10);
     if(sdk==21&&!round){
       p.menuWindow=116;require(p.menuOrigin(rec).isEmpty());
       p.physical.widthPixels=479;require(!p.squareOriginCase());
     }
   }
 }
}
"""
        with tempfile.TemporaryDirectory() as d:
            file=Path(d)/"Probe.java"
            file.write_text(program)
            run=subprocess.run(["java",str(file)],cwd=d,timeout=30,capture_output=True,text=True)
            self.assertEqual(run.returncode,0,run.stderr)
