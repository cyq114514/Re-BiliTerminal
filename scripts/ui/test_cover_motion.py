"""Exercise the same deadline and pixel matcher used by the Android fixture."""
from pathlib import Path
import subprocess
import tempfile
import unittest


class CoverMotionTest(unittest.TestCase):
    def test_late_pairs_and_stationary_brightness_are_not_motion(self):
        src = Path(__file__).resolve().parents[2] / (
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/CoverMotionEvidence.java")
        harness = """package com.RobinNotBad.BiliClient.ui;
class Cases {
    static void check(boolean ok) { if (!ok) throw new AssertionError(); }

    static int[] blocks(int offset, int one, int two) {
        int[] pixels = new int[48 * 8];
        for (int y = 1; y < 7; y++) for (int x = 8; x < 14; x++) {
            int p = y * 48 + x + offset;
            pixels[p] = 0xff000000 | (one * 0x010101);
            pixels[p + 16] = 0xff000000 | (two * 0x010101);
        }
        return pixels;
    }

    static boolean motion(int[] before, int[] after, int[] screen) {
        return CoverMotionEvidence.visibleMotion(96, 116, 48, true, before, after, before, screen);
    }

    public static void main(String[] args) {
        CoverMotionEvidence.RowReady row = new CoverMotionEvidence.RowReady();
        Object card = new Object(), token = new Object();
        check(!row.sample(0,24000,card,token,true,0,1,240,90));
        check(!row.sample(249,24000,card,token,true,0,1,240,90));
        check(row.sample(250,24000,card,token,true,0,1,240,90));
        check(!row.sample(260,24000,card,token,false,0,1,240,90));
        check(!row.sample(600,24000,card,token,true,0,1,240,90));
        check(!row.sample(900,24000,card,token,true,0,2,240,90));
        check(!row.sample(1200,24000,card,new Object(),true,0,2,240,90));
        check(!row.sample(1500,24000,new Object(),token,true,0,2,240,90));
        check(!row.sample(1800,24000,card,token,true,0,2,240,90));
        check(!row.sample(24000,24000,card,token,true,0,2,240,90));
        int[] prior = blocks(0, 144, 144), bright = blocks(0, 192, 96), shift = blocks(-5, 144, 144);
        check(!motion(prior, prior, prior));
        check(!motion(prior, bright, bright));
        check(!motion(prior, shift, prior));
        check(!motion(prior, prior, shift));
        check(!CoverMotionEvidence.visibleMotion(0, 0, 48, true, prior, shift, prior, shift));
        check(motion(prior, shift, shift));
        CoverMotionEvidence.Observation d = new CoverMotionEvidence.Observation();
        check(!CoverMotionEvidence.visibleMotion(96, 116, 48, true, prior, shift, prior, prior, d));
        check(d.compared == 1 && d.localPairs == 1 && d.screenPairs == 0 && d.jointPairs == 0);
        check(!CoverMotionEvidence.visibleMotion(96, 116, 48, true, prior, prior, prior, shift, d));
        check(d.compared == 2 && d.localPairs == 1 && d.screenPairs == 1 && d.jointPairs == 0);
        check(!CoverMotionEvidence.visibleMotion(96, 116, 48, true, prior, bright, prior, bright, d));
        check(d.compared == 3 && d.localPairs == 2 && d.screenPairs == 2 && d.jointPairs == 1);
        check(!CoverMotionEvidence.visibleMotion(0, 0, 48, true, prior, shift, prior, shift, d));
        check(d.compared == 4 && d.localPairs == 2 && d.screenPairs == 2 && d.jointPairs == 1);
        check(CoverMotionEvidence.visibleMotion(96, 116, 48, true, prior, shift, prior, shift, d));
        check(d.compared == 5 && d.localPairs == 3 && d.screenPairs == 3 && d.jointPairs == 2);
        // Diagnostic counters cannot commit movement nor make a late pair eligible.
        boolean[] changed = {true, true};
        for (long[] times : new long[][]{{5000,5000},{5001,5002},{4999,5000},{4999,5001},{4500,4499}}) {
            for (int index = 0; index < 3; index++) {
                CoverMotionEvidence e = new CoverMotionEvidence(100);
                for (int i = 0; i < index; i++) e.record(110+i*50, 120+i*50, new boolean[2]);
                e.record(100+times[0], 100+times[1], changed);
                check(e.expired && !e.moved[0] && !e.moved[1] && e.samples == index);
            }
        }
        CoverMotionEvidence ok = new CoverMotionEvidence(100);
        ok.record(110, 120, changed);
        check(!ok.moved[0] && !ok.moved[1]);
        ok.record(5098, 5099, changed);
        check(!ok.expired && ok.samples == 2 && ok.moved[0] && ok.moved[1]);
    }
}
"""
        with tempfile.TemporaryDirectory() as folder:
            main = Path(folder) / "Cases.java"
            main.write_text(harness)
            subprocess.run(["java", "-m", "jdk.compiler/com.sun.tools.javac.Main", "-d", folder,
                            str(src), str(main)], check=True)
            subprocess.run(["java", "-cp", folder, "com.RobinNotBad.BiliClient.ui.Cases"], check=True)
