"""Run the actual pure Android-test drag geometry on a host JDK (no guest/device)."""
import subprocess
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
SOURCE = ROOT / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/OfflineFeedDeviceEvidence.java"

class OfflineEntrySafeDragTest(unittest.TestCase):
    def test_actual_interior_geometry_and_negative_control(self):
        source = SOURCE.read_text()
        start = source.index("// BEGIN ENTRY INTERIOR PURE GEOMETRY")
        end = source.index("// END ENTRY INTERIOR PURE GEOMETRY.", start)
        actual = source[source.index("static int[] entryInteriorBounds", start):end]
        harness = """
        public static void main(String[] args) {
            // Actual prior round raw: 384px, 320dpi, slop16, area159..384.
            int[] safe=entryInteriorBounds(0,159,384,384,384,384,0,0,0,0,16,2f);
            if (safe==null||safe[0]!=33||safe[1]!=159||safe[2]!=351||safe[3]!=351||safe[4]!=33)
                throw new AssertionError("real round safe interior");
            if (378<safe[3]||safe[3]-5<=safe[1]+16)
                throw new AssertionError("old OS edge point remained usable or no real drag");
            // Actual published gesture insets larger than the fallback win.
            int[] insets=entryInteriorBounds(0,159,384,384,384,384,46,0,70,54,16,2f);
            if(insets==null||insets[0]!=46||insets[2]!=314||insets[3]!=330)
                throw new AssertionError("measured inset not honored");
            if(entryInteriorBounds(0,348,384,384,384,384,0,0,0,0,16,2f)!=null)
                throw new AssertionError("insufficient physical scroll span accepted");
            if(entryInteriorBounds(0,159,384,384,384,384,0,0,0,-1,16,2f)!=null||
               entryInteriorBounds(0,159,384,384,384,384,0,0,0,0,16,Float.NaN)!=null)
                throw new AssertionError("invalid actual metrics accepted");
        }
        """
        with tempfile.TemporaryDirectory() as temp:
            p = Path(temp) / "EntryGeometry.java"
            p.write_text("public final class EntryGeometry {\n" + actual + harness + "\n}\n")
            subprocess.run(["java", str(p)], check=True, timeout=30)

    def test_actual_reveal_keeps_real_owned_gesture_and_signed_movement(self):
        source = SOURCE.read_text()
        reach = source[source.index("static EntryTarget reach("):source.index("static void pointer(")]
        self.assertIn("drag<=9", reach)
        self.assertIn("if(guardedRound)main(()->safe.set(Insets29.roundEntryInterior", reach)
        self.assertIn("windows.requirePath(a,x,from,to);", reach)
        self.assertIn("scroll.requireMovement(a,up[0])", reach)
        self.assertIn("pointer(inst,now,MotionEvent.ACTION_DOWN,x,from)", reach)
        self.assertIn("pointer(inst,now,MotionEvent.ACTION_UP,x,to)", reach)
        self.assertIn("score[0]>=.45&&score[1]>=20", reach)
        self.assertIn("if(successive>=2)", reach)
        self.assertNotIn("injectInputEvent", reach)
        self.assertIn('ENTRY_OVERLAP_ASSERTION="actual round entry path overlaps a higher/ambiguous window"', source)
        self.assertIn("boolean overlap=Rect.intersects(path,bounds);", source)
        self.assertIn("assertFalse(overlap?entryOverlapWithRegion(path,bounds,layer,ownerLayer,owner,ownerBounds,w,from,to):ENTRY_OVERLAP_ASSERTION,overlap);", source)
        self.assertIn("up?dy>0:dy<0", source)
        self.assertIn("sendPointerSync(e)", source)

if __name__ == "__main__":
    unittest.main()
