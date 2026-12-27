"""Actual API21 L history failure: platform touch interception wrongly uses its unpadded extent."""
import subprocess
import tempfile
from pathlib import Path
import unittest

ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / "app/src/main/java/com/RobinNotBad/BiliClient/hiwear/HiwearAccountScrollView.java"

class PaddedRangeMTest(unittest.TestCase):
    def test_exact_range_and_real_old_negative(self):
        source = SOURCE.read_text()
        body = source.split("// BEGIN LEGACY ACCOUNT PADDED RANGE", 1)[1].split("// END LEGACY ACCOUNT PADDED RANGE", 1)[0]
        java = """class PaddedRange {
        METHODS
        static void require(boolean b){if(!b)throw new AssertionError();}
        public static void main(String[] args){
          // Real L API21 history layout: child bottom745 < unpadded parent762;
          // old canScrollVertically(1) is false, but native touch range is217.
          require(745-762<0);
          int range=legacyPaddedRange(21,true,true,1,762,549,196,234,196,745);
          require(range==217&&paddedCanMove(range,0,1)&&!paddedCanMove(range,0,-1));
          require(paddedCanMove(range,116,1)&&paddedCanMove(range,116,-1));
          require(!paddedCanMove(range,217,1)&&paddedCanMove(range,217,-1));
          require(!paddedCanMove(range,218,1)&&paddedCanMove(range,218,-1));
          require(!paddedCanMove(0,0,1)&&!paddedCanMove(0,0,-1)&&!paddedCanMove(range,116,0));
          require(legacyPaddedRange(19,true,true,1,240,180,60,50,60,240)==50);
          require(legacyPaddedRange(21,true,true,1,240,100,60,50,60,160)==0);
          require(legacyPaddedRange(21,true,true,1,240,130,60,50,60,190)==0);
          require(legacyPaddedRange(21,true,true,1,240,131,60,50,60,191)==1);
          require(legacyPaddedRange(21,false,true,1,762,549,196,234,196,745)==-1);
          require(legacyPaddedRange(22,true,true,1,762,549,196,234,196,745)==-1);
          require(legacyPaddedRange(30,true,true,1,762,549,196,234,196,745)==-1);
          require(legacyPaddedRange(21,true,false,1,762,549,196,234,196,745)==-1);
          require(legacyPaddedRange(21,true,true,0,762,549,196,234,196,745)==-1);
          require(legacyPaddedRange(21,true,true,2,762,549,196,234,196,745)==-1);
          require(legacyPaddedRange(21,true,true,1,200,549,196,234,196,745)==-1);
          require(legacyPaddedRange(21,true,true,1,762,549,196,234,195,744)==-1);
          require(legacyPaddedRange(21,true,true,1,762,549,196,234,196,744)==-1);
          require(legacyPaddedRange(21,true,true,1,762,0,196,234,196,196)==-1);
        }
        }""".replace("METHODS", body)
        with tempfile.TemporaryDirectory() as tmp:
            p=Path(tmp)/"PaddedRange.java";p.write_text(java)
            subprocess.run(["java",str(p)],check=True,timeout=30)
        self.assertIn("extends RotaryScrollView",source)
        self.assertIn("super.canScrollVertically(direction)",source)
        self.assertNotIn("onInterceptTouchEvent(",source)
        self.assertNotIn("onTouchEvent(",source)
        self.assertNotIn("scrollTo(",source)
        self.assertNotIn("scrollBy(",source)
        layouts=list((ROOT/"app/src/main/res").glob("layout*/activity_hiwear_account.xml"))
        self.assertEqual(len(layouts),1)
        self.assertEqual(layouts[0].read_text().count("HiwearAccountScrollView"),2)
