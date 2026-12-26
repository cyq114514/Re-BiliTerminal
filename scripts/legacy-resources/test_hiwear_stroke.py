"""Compile the exact pure method used by the physical drag; no Android UI claim."""
import subprocess
import tempfile
import unittest
from pathlib import Path


class HiwearPhysicalStrokeTest(unittest.TestCase):
    def test_measured_touch_slop_and_direction(self):
        root=Path(__file__).resolve().parents[2]
        source=(root/"app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/HiwearAccountVisualEvidence.java").read_text()
        method=source.split("// BEGIN HIWEAR PHYSICAL STROKE (host-tested exact source)",1)[1].split("// END HIWEAR PHYSICAL STROKE",1)[0]
        probe="""class HiwearPhysicalStroke {
          METHOD
          static void need(boolean ok){if(!ok)throw new AssertionError();}
          public static void main(String[] args){
            // Previously the arbitrary >24px span rejected this valid measured case.
            int[] up=measuredStroke(100,120,90,8,true),down=measuredStroke(100,120,-90,8,true);
            need(up!=null && up[0]==120 && up[1]==100);
            need(down!=null && down[0]==100 && down[1]==120);
            need(measuredStroke(100,120,90,17,true)==null); // actual slop makes this unsafe
            need(measuredStroke(100,120,90,8,false)==null); // no scroll range in direction
            need(measuredStroke(100,115,90,8,true)==null);
            need(measuredStroke(100,120,0,8,true)==null);
            need(measuredStroke(120,100,4,8,true)==null);
            need(movedAsRequested(15,35,20)&&movedAsRequested(35,15,-20));
            need(!movedAsRequested(15,15,20)&&!movedAsRequested(15,15,-20));
            need(!movedAsRequested(15,35,-20)&&!movedAsRequested(35,15,20)&&!movedAsRequested(15,35,0));
            // Actual API30 first failed 29px slop / 33px uniformly split raw
            // gesture; planned travel now includes slop and 3 real post-cross moves.
            int[] near=measuredStroke(131,357,33,29,true);
            need(near!=null&&near[0]-near[1]==63);
            int[] pt=strokeWaypoints(near[0],near[1],29);
            need(pt!=null&&near[0]-pt[1]==30&&pt[2]<pt[1]&&pt[3]<pt[2]&&pt[4]==near[1]);
            need(strokeWaypoints(200,167,29)==null);
            need(strokeWaypoints(167,230,29)[1]==197);

            for(int want:new int[]{Integer.MIN_VALUE,-80,-1,1,80,Integer.MAX_VALUE}){
              int[] s=measuredStroke(20,210,want,12,true);
              need(s!=null && s[0]>=20 && s[0]<=210 && s[1]>=20 && s[1]<=210);
              need(Math.abs(s[0]-s[1])>=16 && Integer.signum(s[0]-s[1])==Integer.signum(want));
            }
          }
        }""".replace("METHOD",method)
        with tempfile.TemporaryDirectory() as temp:
            p=Path(temp)/"HiwearPhysicalStroke.java";p.write_text(probe)
            subprocess.run(["java",str(p)],check=True,timeout=30)
