"""Exercise the gesture planner, without claiming an Android refresh callback."""
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]
CONTRACT = "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/FavoriteSubscriptionScrollContract.java"


class FavoriteReturnTravelTest(unittest.TestCase):
    def test_unbound_first_row_cannot_overshoot_into_pull_to_refresh(self):
        src = (ROOT / CONTRACT).read_text()
        method = src.split("// BEGIN FAVORITE RETURN TRAVEL")[1].split("// END FAVORITE RETURN TRAVEL")[0]
        self.assertIn("moveUntil(scenario, inst, true, start.height)", src)
        self.assertIn("returnTravel(distance, state.remainingUp, firstHeight, state.slop)", src)
        self.assertIn(CONTRACT, (ROOT / "scripts/ui/prepare-matrix.py").read_text())
        code = """class ReturnTravel {
          METHOD
          static void check(boolean value) { if (!value) throw new AssertionError(); }
          public static void main(String[] args) {
            // Pixel 2, 420 dpi. First three action cards have 40dp content
            // and 4dp margins. Model either rounding of the margins.
            int requested = (1794 - 67) / 3, slop = 21, height = 105, threshold = 168;
            for (int pitch = 125; pitch <= 127; pitch++) {
              for (int offset = 2*pitch; offset < 3*pitch; offset++) {
                check(requested - slop - offset > threshold); // old uncapped drag
                int travel = returnTravel(requested,-1,height,slop);
                check(travel > slop+1 && travel <= offset);
              }
            }
            check(returnTravel(80,-1,height,slop) == 80);
            check(returnTravel(requested,30,height,slop) == 52);
            check(returnTravel(requested,700,height,slop) == requested);
            try {
              returnTravel(requested,-1,slop+1,slop);
              throw new IllegalStateException("unsafe row accepted");
            } catch (AssertionError expected) {}
          }
        }""".replace("METHOD", method)
        with tempfile.TemporaryDirectory() as folder:
            file = Path(folder) / "ReturnTravel.java"
            file.write_text(code)
            subprocess.run(["java", str(file)], check=True, timeout=30)
