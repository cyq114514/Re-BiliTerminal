"""Exercise actual Java trace/launch calls with synthetic framework boundaries."""
from pathlib import Path
import subprocess
import tempfile
import unittest

from device_budget import LAUNCH

JAVA = next((Path(__file__).resolve().parents[2]/"app/src/androidTest").rglob("AudioGainDeviceChecks.java"))
STUBS = r"""
class Probe {
    static class Build { static class VERSION { static int SDK_INT=28; } }
    static class SystemClock { static long elapsedRealtime(){ return System.nanoTime()/1000000; } }
    static class Bundle { String text; void putString(String key,String value){text=value;} }
    static class Intent {
        static int FLAG_ACTIVITY_NEW_TASK=1;
        Intent(Object ctx,Class<?> cls){}
        Intent addFlags(int flags){return this;}
    }
    static class AudioPlayerActivity {}
    static class CoverLaunchWitness28 {
        static int observed,closed;
        static boolean race;
        static volatile Thread sampler;
        static java.util.concurrent.CountDownLatch snapshotStarted, launchClosed;
        static CoverLaunchWitness28 attach(Object ctx,Intent i){observed++;return new CoverLaunchWitness28();}
        static String snapshot(CoverLaunchWitness28 w){
            if(race){
                sampler=Thread.currentThread();
                snapshotStarted.countDown();
                try {
                    if(!launchClosed.await(12,java.util.concurrent.TimeUnit.SECONDS))
                        throw new AssertionError("launch never closed");
                } catch(InterruptedException e){throw new AssertionError(e);}
            }
            return " life=RESUMED idle=NO";
        }
        void close(){closed++;if(race)launchClosed.countDown();}
    }
    static class CoverOwnerState {
        Object current=new Object();
        long queueGeneration=12;
        int resolving=34;
    }
    static final java.util.concurrent.CountDownLatch sample=new java.util.concurrent.CountDownLatch(1);
    static class android {
        static class os {
            static class Process { static int myPid(){return 42;} }
            static class Looper {
                static Looper getMainLooper(){return new Looper();}
                Thread getThread(){return Thread.currentThread();}
            }
        }
        static class util { static class Log {
            static int i(String tag,String text){
                if(tag.equals("AU-Phase") && text.startsWith("launch=")){
                    System.out.println(text);
                    if(!text.contains("runner=NA"))sample.countDown();
                }
                return 0;
            }
        }}
    }
    static class Instrumentation {
        int calls,sends;
        Object getTargetContext(){return null;}
        String fault;
        void sendStatus(int code,Bundle bundle){
            if(code!=2 || !bundle.text.startsWith("\nAU_ANIMATION_PHASE phase="))throw new AssertionError();
            if(++sends==1 && fault.equals("send"))throw new RuntimeException("secret");
        }
        Object startActivitySync(Intent intent) throws Exception {
            calls++;
            if(CoverLaunchWitness28.race
                    && !CoverLaunchWitness28.snapshotStarted.await(12,java.util.concurrent.TimeUnit.SECONDS))
                throw new AssertionError("observer never began lifecycle sample");
            if(fault.equals("throw")||fault.equals("race-throw"))throw new IllegalStateException("original");
            if(fault.equals("wait") && !sample.await(12,java.util.concurrent.TimeUnit.SECONDS))
                throw new AssertionError("observer never sampled");
            return new AudioPlayerActivity();
        }
    }
    static void launch(Instrumentation inst,Object ctx,CoverOwnerState lease) throws Exception {
        AudioPlayerActivity player;
        // LAUNCH
        if(player==null)throw new AssertionError();
    }
    public static void main(String[] args)throws Exception {
        for(String fault:args){
            Instrumentation inst=new Instrumentation();
            inst.fault=fault;
            Build.VERSION.SDK_INT=fault.equals("other")?21:28;
            CoverLaunchWitness28.observed=CoverLaunchWitness28.closed=0;
            CoverLaunchWitness28.race=fault.startsWith("race");
            CoverLaunchWitness28.sampler=null;
            CoverLaunchWitness28.snapshotStarted=new java.util.concurrent.CountDownLatch(1);
            CoverLaunchWitness28.launchClosed=new java.util.concurrent.CountDownLatch(1);
            boolean throwsOriginal=fault.equals("throw")||fault.equals("race-throw");
            System.out.println("#"+fault);
            try {launch(inst,null,new CoverOwnerState());if(throwsOriginal)throw new AssertionError();}
            catch(IllegalStateException e){if(!throwsOriginal||!"original".equals(e.getMessage()))throw e;}
            // Test-only synchronization, outside launch: force observer completion before output assertions.
            if(CoverLaunchWitness28.race){
                Thread sampler=CoverLaunchWitness28.sampler;
                if(sampler==null)throw new AssertionError("no race sample");
                sampler.join(5000);
                if(sampler.isAlive())throw new AssertionError("observer not stopped");
            }
            if(inst.calls!=1 || inst.sends!=(fault.equals("other")?0:throwsOriginal?1:2))
                throw new AssertionError("launch or status count changed");
            int expected=fault.equals("other")?0:1;
            if(CoverLaunchWitness28.observed!=expected||CoverLaunchWitness28.closed!=expected)
                throw new AssertionError("witness not paired");
        }
    }
    // TRACE
}
"""


class CoverTraceTest(unittest.TestCase):
    @staticmethod
    def run_probe(*faults):
        java = JAVA.read_text()
        trace = java[java.index("private enum AuAnimationPhase"):java.index("// END AU AFTER STALE")]
        start = java.index("Intent launch=new Intent(ctx,AudioPlayerActivity.class)")
        launch = java[start:java.index("requireWatchViewport(player);", start)]
        with tempfile.TemporaryDirectory() as tmp:
            source = Path(tmp)/"Probe.java"
            source.write_text(STUBS.replace("// TRACE", trace).replace("// LAUNCH", launch))
            return subprocess.check_output(["java", str(source), *faults], timeout=25).splitlines()

    def test_real_calls_and_no_new_status(self):
        rows = self.run_probe("wait", "throw", "send", "other")
        groups = {}
        for row in rows:
            if row.startswith(b"#"):
                group = groups[row] = []
            else:
                self.assertIsNotNone(LAUNCH.fullmatch(row))
                self.assertIn(b" queue=12 generation=34 ", row)
                group.append(row.split())
        for group in groups.values():
            self.assertLessEqual(len({tuple(row[2:7]) for row in group}), 1)
            times = [int(row[1].split(b"=")[1]) for row in group]
            self.assertEqual(times, sorted(times))
        normal = [b"ENTER_SEND", b"ENTER_SENT", b"CALL", b"RETURN", b"EXIT_SEND", b"EXIT_SENT"]
        edges = {key: [row[0][7:] for row in group] for key, group in groups.items()}
        self.assertEqual(edges[b"#wait"], normal[:3] + [b"CALL"] + normal[3:])
        self.assertNotIn(b"runner=NA", groups[b"#wait"][3])
        self.assertTrue(any(v.startswith(b"runner=") for v in groups[b"#wait"][3]))
        self.assertEqual(groups[b"#wait"][3][-2:], [b"life=RESUMED", b"idle=NO"])
        self.assertEqual(edges[b"#throw"], normal[:3])
        self.assertEqual(edges[b"#send"], [normal[0], b"STATUS_ERROR"] + normal[2:])
        self.assertEqual(edges[b"#other"], [])

    def test_lifecycle_sample_crossing_return_or_cancel_is_discarded(self):
        # The mock lifecycle read cannot finish until the original launch either
        # returns or throws, and its finally has closed the witness. R5 emitted
        # this late RESUMED observation as CALL; neither case may publish it.
        rows = self.run_probe("race-return", "race-throw")
        groups = {}
        for row in rows:
            if row.startswith(b"#"):
                group = groups[row] = []
            else:
                self.assertIsNotNone(LAUNCH.fullmatch(row))
                self.assertNotIn(b" life=", row, "late lifecycle observation")
                group.append(row.split()[0][7:])
        self.assertEqual(groups[b"#race-return"],
                         [b"ENTER_SEND", b"ENTER_SENT", b"CALL", b"RETURN", b"EXIT_SEND", b"EXIT_SENT"])
        self.assertEqual(groups[b"#race-throw"], [b"ENTER_SEND", b"ENTER_SENT", b"CALL"])
