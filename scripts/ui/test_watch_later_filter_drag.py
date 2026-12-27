"""Exercise the actual Android-test coordinate generator. No devices or fake PASS receipts."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

SRC = Path(__file__).resolve().parents[2] / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/WatchLaterFilterDrag.java"
HARNESS = """package com.RobinNotBad.BiliClient.ui;
public class FilterDragTest {
    // HSV resets lastMotionX when the child first loses the stream to interception.
    // Only motion after that sample can scroll the parent in the same gesture.
    static int delivered(boolean original, int start, int end, int slop) {
        int origin = start, sign = Integer.signum(end - start), previous = start;
        boolean intercepted = false;
        for (int i=0; i<=5; i++) {
            int x = original ? start + (end-start)*i/5 : WatchLaterFilterDrag.coordinate(start,end,slop,i);
            if (i==0 && x!=start || i==5 && x!=end || sign*(x-previous)<0 || sign*(end-x)<0)
                throw new AssertionError("not a single bounded directional stroke");
            if (!intercepted && sign*(x-start)>slop) { intercepted = true; origin = x; }
            previous = x;
        }
        return intercepted ? sign*(end-origin) : 0;
    }
    public static void main(String[] unused) {
        // Old deterministic counterexamples near either end of a narrow viewport.
        for (int slop : new int[]{8,12,18,32}) for (int dir : new int[]{-1,1}) {
            int start=256,end=start+dir*(slop+3);
            if (delivered(true,start,end,slop)!=0 || delivered(false,start,end,slop)<2)
                throw new AssertionError("regression control: short swipe did not distinguish the two paths");
        }
        for (int slop=1; slop<=32; slop++) for(int d=slop+3;d<=128;d++)
            for (int dir : new int[]{-1,1})
                if (delivered(false,256,256+dir*d,slop)<2) throw new AssertionError("lost drag");
        try { WatchLaterFilterDrag.coordinate(20,24,4,5); }
        catch(IllegalArgumentException expected) { return; }
        throw new AssertionError("insufficient real span accepted");
    }
}"""


class FilterDragRegression(unittest.TestCase):
    def test_short_strokes_leave_real_post_intercept_motion(self):
        with tempfile.TemporaryDirectory() as tmp:
            java = Path(tmp)/"FilterDragTest.java"
            java.write_text(HARNESS)
            javac = shutil.which("javac")
            compiler = [javac] if javac else ["java","-m","jdk.compiler/com.sun.tools.javac.Main"]
            subprocess.run(compiler+["-d",tmp,str(SRC),str(java)],check=True,timeout=30)
            subprocess.run(["java","-cp",tmp,"com.RobinNotBad.BiliClient.ui.FilterDragTest"],check=True,timeout=15)
