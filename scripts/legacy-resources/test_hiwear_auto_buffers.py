"""Compare the exact automatic title predicate with and without unused tail rows."""
import subprocess
import tempfile
from pathlib import Path
import unittest

UI=Path(__file__).resolve().parents[2]/"app/src/androidTest/java/com/RobinNotBad/BiliClient/ui"


class AutoBuffers(unittest.TestCase):
    def test_whole_line_ink_unchanged(self):
        visual=(UI/"HiwearAccountVisualEvidence.java").read_text()
        auto=(UI/"HiwearLegacyAutomaticContract.java").read_text()
        physical=visual[visual.index("    static boolean physicalInkInside("):visual.index("    // END HIWEAR PHYSICAL GLYPH GEOMETRY")]
        line=visual.split("// BEGIN COMPLETE FIXED IME LINE INK",1)[1].split("// END COMPLETE FIXED IME LINE INK",1)[0]
        rows=auto[auto.index("    static int titleRows("):auto.index("    private OfflineFeedDeviceEvidence.EntryTarget titleGlyph(")]
        with tempfile.TemporaryDirectory() as folder:
            p=Path(folder)/"Check.java"
            p.write_text("import java.util.Arrays; class Check {"+physical+line+rows+"""
                static int[] scan(int[] pixels,int top,int bottom,int left,boolean round){
                    return completeImeLineInk(pixels,40,pixels.length/40,top,bottom,left,96,
                        0,0,240,240,0,0,240,240,240,240,false,round);
                }
                public static void main(String[] args){
                    int good=0,bad=0;
                    for(int top=0;top<5;top++)for(int bottom=3;bottom<=128;bottom++){
                        int rows=titleRows(128,top,bottom);
                        for(int edge:new int[]{-1,top,bottom-1,127}){
                            int[] a=new int[40*128];
                            for(int y=top+1;y<bottom-1;y++)Arrays.fill(a,40*y+2,40*y+27,255);
                            if(edge>=0)a[40*edge+10]=200;
                            for(int left:new int[]{-4,0,100})for(boolean round:new boolean[]{false,true}){
                                int[] before=scan(a,top,bottom,left,round);
                                int[] after=rows==0?null:scan(Arrays.copyOf(a,40*rows),top,bottom,left,round);
                                if(!Arrays.equals(before,after))throw new AssertionError();
                                if(before==null)bad++;else good++;
                            }
                        }
                    }
                    if(good==0||bad==0||titleRows(224,3,32)!=35)throw new AssertionError();
                }
            }""")
            subprocess.run(["java",str(p)],check=True,timeout=20)
        self.assertIn("completeImeLineInk(alpha,w,rows,top,bottom",auto)
        self.assertIn("if(w<8||h<8||(long)w*h>200000)return null;",auto)
        self.assertIn("frame.compress(Bitmap.CompressFormat.PNG,100,png)",auto)
