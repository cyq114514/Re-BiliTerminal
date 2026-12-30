"""Run the device wait itself with virtual time and a controlled main queue."""
from pathlib import Path
import subprocess
import tempfile
import unittest

SOURCE = (Path(__file__).resolve().parents[2] / "app/src/androidTest/java/com/"
          "RobinNotBad/BiliClient/ui/VersionCodenameDeviceTest.java")


class CloseDeadline(unittest.TestCase):
    def test_close(self):
        src = SOURCE.read_text()
        methods = src[src.index("    private static void awaitClosed("):
                      src.index("    private Activity openAndClosePage(")]
        code = """
import java.util.concurrent.*;
class Close {
    METHODS
    static long now, closed;
    static int reads;
    static String mode;
    static Runnable queued;
    static boolean removed;
    static void fail(String msg) { throw new AssertionError(msg); }
    static void assertTrue(String msg, boolean ok) { if (!ok) fail(msg); }
    static class SystemClock {
        static long elapsedRealtime() { return now; }
        static void sleep(long ms) {
            if (ms <= 0 || now + ms > 8000) throw new IllegalStateException();
            now += ms;
        }
    }
    static class Looper { static Looper getMainLooper() { return new Looper(); } }
    static class Handler {
        Handler(Looper ignored) {}
        boolean post(Runnable task) {
            if (mode.equals("blocked")) {
                now = 7999;
                queued = task; // Real FutureTask.get has 1 ms left.
            } else {
                if (mode.equals("late")) now = 9000;
                task.run();
                if (mode.equals("late-return")) now = 8000;
            }
            return true;
        }
        void removeCallbacks(Runnable task) { removed = task == queued; }
    }
    static class R { static class id { static int codename_root; } }
    static class View { boolean isAttachedToWindow() { return mode.equals("attached"); } }
    static class Activity {
        boolean isDestroyed() { reads++; return now >= closed; }
        boolean isFinishing() { return true; }
        View findViewById(int id) { return new View(); }
        boolean hasWindowFocus() {
            if (mode.equals("during")) now = 8000;
            return mode.equals("focused");
        }
    }
    static void check(long at, String scenario, boolean expected) {
        closed = at; mode = scenario; now = reads = 0;
        boolean passed = true;
        try { awaitClosed(new Activity()); }
        catch (AssertionError e) {
            if (!e.getMessage().startsWith("代号页退出后 8s 内没有收尾：")) throw e;
            passed = false;
        }
        if (passed != expected || (passed && (now < at || now >= 8000)) || reads > 90)
            throw new AssertionError(scenario + " at " + at + " now " + now);
    }
    public static void main(String[] args) {
        for (int t : new int[]{0, 7900, 7950, 7999, 8000, 9000, Integer.MAX_VALUE})
            check(t, "ordinary", t < 8000);
        for (String mode : new String[]{"attached", "focused", "during", "late-return"})
            check(0, mode, false);
        check(9000, "late", false);
        if (reads != 0) throw new AssertionError("expired check read the page");
        check(0, "blocked", false);
        queued.run();
        if (!removed || reads != 0) throw new AssertionError("stale callback");
    }
}
""".replace("METHODS", methods)
        with tempfile.TemporaryDirectory() as folder:
            file = Path(folder) / "Close.java"
            file.write_text(code)
            subprocess.run(["java", str(file)], check=True, timeout=30)
