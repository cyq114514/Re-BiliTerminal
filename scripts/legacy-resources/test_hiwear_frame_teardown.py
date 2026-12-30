"""Exercise extracted fixture ownership code with fake Bitmap objects, not a device/ART verdict."""
from pathlib import Path
import subprocess
import tempfile
import unittest

SOURCE = Path(__file__).resolve().parents[2] / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/HiwearLegacyAutomaticContract.java"


class FixtureFrameTeardown(unittest.TestCase):
    def test_strict_menu_fence_and_scoped_capture(self):
        source = SOURCE.read_text()
        self.assertNotIn("System.gc()", source)
        self.assertEqual(source.count("runner.getUiAutomation().takeScreenshot()"), 1)
        self.assertEqual(source.count("captureFixtureFrame()"), 4)  # definition + 3 original sites
        start = source.index('step("menu-frame-check");')
        finish = source.index('step("menu-frames-released");', start)
        fence = source[start:finish]
        self.assertIn("runner.waitForIdleSync();", fence)
        self.assertIn("dialog()==null && managerField(managerHostField)==null\n"
                      "                        && managerField(managerActiveField)==null", fence)
        self.assertIn("assertFalse(inFlight.get());", fence)
        self.assertIn('assertTrue("all fixture screenshot frames recycled",fixtureFrames.isEmpty());', fence)
        self.assertNotIn("SystemClock.sleep", fence)
        self.assertLess(source.index('receipt("menu",page,dismiss,2);retire(page);page=null;'), start)
        self.assertLess(finish, source.index('step("recommend-open");', finish))
        self.assertIn('a.isDestroyed()&&!decor[0].isAttachedToWindow()&&decor[0].getWindowToken()==null', source)
        self.assertIn("accepted=!(score[0]<.45||score[1]<20);", source)
        for gate in ('try(FixtureFrame shot=captureFixtureFrame())',
                     'try(FixtureFrame shot=realFrame(o,g,titleProof))',
                     'try(FixtureFrame shot=realFrame(fixed,g))',
                     'try(FixtureFrame second=realFrame(fixed,g))',
                     'try(FixtureFrame after=captureFixtureFrame())'):
            self.assertEqual(source.count(gate), 1)
        self.assertIn("finally{template.recycle();}", source)
        self.assertIn("frame.compress(Bitmap.CompressFormat.PNG,100,png)", source)
        self.assertIn("titleDeadline=SystemClock.uptimeMillis()+15000", source)
        self.assertIn("end=SystemClock.uptimeMillis()+20000", source)
        self.assertIn("MotionEvent.ACTION_DOWN,x,y", source)
        self.assertIn("MotionEvent.ACTION_UP,x,y", source)

    def test_actual_ownership_source_and_failure_precedence(self):
        source = SOURCE.read_text()
        field = source[source.index("    private final java.util.Set<Bitmap> fixtureFrames"):
                       source.index("    private HiwearLegacyAutomaticContract", source.index("    private final java.util.Set<Bitmap> fixtureFrames"))]
        implementation = source[source.index("    private final class FixtureFrame"):
                                source.index("    private String[] touch")]
        self.assertIn("bitmap.isRecycled()", implementation)
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "Driver.java"
            path.write_text(HARNESS.replace("FIELD_IMPL", field).replace("FRAME_IMPL", implementation))
            subprocess.run(["java", str(path)], check=True, timeout=25)


HARNESS = r"""
class Driver {
    static void assertTrue(String message,boolean value) { if(!value)throw new AssertionError(message); }
    static void assertTrue(boolean value) { assertTrue("boolean",value); }
    static void assertFalse(String message,boolean value) { assertTrue(message,!value); }
    static void check(boolean value){assertTrue(value);}
    static class Bitmap {
        int w=384,h=384; boolean recycled,ignoreRecycle,throwRecycle; int releases;
        int getWidth(){return w;} int getHeight(){return h;}
        boolean isRecycled(){return recycled;}
        void recycle(){
            releases++;
            if(throwRecycle)throw new IllegalStateException("recycle failure");
            if(!ignoreRecycle)recycled=true;
        }
    }
    static class Runner {
        Bitmap next;
        Runner getUiAutomation(){return this;}
        Bitmap takeScreenshot(){return next;}
    }
    final Runner runner=new Runner();
    static class Display {int widthPixels=384,heightPixels=384;}
    final Display physical=new Display();
    static class Owned {}
    boolean active=true,changedAfterCapture;
    int focusReads;
    boolean exactActive(Owned o){return active&&(!changedAfterCapture||focusReads++==0);}
    static class OfflineFeedDeviceEvidence {
        static class EntryTarget {
            double[] scores={.7,40};
            RuntimeException failure;
            double[] score(Bitmap b){if(failure!=null)throw failure;return scores;}
        }
    }
    OfflineFeedDeviceEvidence.EntryTarget acceptedMenu;
    static class TitleProbe {
        RuntimeException failure;
        void hit(int x){}
        void score(double[] s,OfflineFeedDeviceEvidence.EntryTarget a,OfflineFeedDeviceEvidence.EntryTarget g,Bitmap b){
            if(failure!=null)throw failure;
        }
    }
    FIELD_IMPL
    FRAME_IMPL

    static void mustFail(Runnable work){
        try {work.run();} catch(AssertionError expected){return;}
        throw new AssertionError("expected ownership failure");
    }
    void menuFence(){assertTrue("fixture frame fence",fixtureFrames.isEmpty());}
    public static void main(String[] args){
        Driver d=new Driver();Owned o=new Owned();
        OfflineFeedDeviceEvidence.EntryTarget g=new OfflineFeedDeviceEvidence.EntryTarget();
        d.runner.next=null;check(d.captureFixtureFrame()==null);d.menuFence();

        Bitmap a=new Bitmap();d.runner.next=a;
        FixtureFrame first=d.captureFixtureFrame();mustFail(d::menuFence);
        mustFail(d::captureFixtureFrame); // same object cannot be owned twice
        first.close();check(a.releases==1&&a.isRecycled());d.menuFence();
        mustFail(first::close); // no double release

        Bitmap external=new Bitmap();d.runner.next=external;FixtureFrame invalid=d.captureFixtureFrame();
        external.recycle();mustFail(invalid::close);mustFail(d::menuFence);
        // Failed cases use a new fixture, just as a red instrument process is not reused.
        d=new Driver();
        Bitmap ignored=new Bitmap();ignored.ignoreRecycle=true;d.runner.next=ignored;
        FixtureFrame bad=d.captureFixtureFrame();mustFail(bad::close);mustFail(d::menuFence);

        d=new Driver();Bitmap good=new Bitmap();d.runner.next=good;
        try(FixtureFrame frame=d.realFrame(o,g)){check(frame!=null&&frame.bitmap==good&&!good.isRecycled());mustFail(d::menuFence);}
        check(good.releases==1&&good.isRecycled());d.menuFence();

        Bitmap wrong=new Bitmap();wrong.w=240;d.runner.next=wrong;
        check(d.realFrame(o,g)==null&&wrong.releases==1&&wrong.isRecycled());d.menuFence();
        Bitmap stale=new Bitmap();d.runner.next=stale;d.changedAfterCapture=true;d.focusReads=0;
        check(d.realFrame(o,g)==null&&stale.isRecycled());d.menuFence();d.changedAfterCapture=false;
        Bitmap badScore=new Bitmap();d.runner.next=badScore;g.scores=new double[]{.44,40};
        check(d.realFrame(o,g)==null&&badScore.isRecycled());d.menuFence();g.scores=new double[]{.7,40};

        RuntimeException original=new IllegalArgumentException("original score failure");
        g.failure=original;Bitmap throwing=new Bitmap();d.runner.next=throwing;
        try{d.realFrame(o,g);throw new AssertionError("expected failure");}
        catch(RuntimeException failure){check(failure==original&&failure.getSuppressed().length==0);}
        check(throwing.releases==1&&throwing.isRecycled());d.menuFence();

        Bitmap cleanup=new Bitmap();cleanup.throwRecycle=true;d.runner.next=cleanup;
        try{d.realFrame(o,g);throw new AssertionError("expected failure");}
        catch(RuntimeException failure){check(failure==original&&failure.getSuppressed().length==1);}
        mustFail(d::menuFence);
    }
}
"""
