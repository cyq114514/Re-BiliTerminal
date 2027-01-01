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
        String fault;
        void sendStatus(int code,Bundle bundle){
            if(code!=2 || !bundle.text.startsWith("\nAU_ANIMATION_PHASE phase="))throw new AssertionError();
            if(++sends==1 && fault.equals("send"))throw new RuntimeException("secret");
        }
        Object startActivitySync(Intent intent) throws Exception {
            calls++;
            if(fault.equals("throw"))throw new IllegalStateException("original");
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
            System.out.println("#"+fault);
            try {launch(inst,null,new CoverOwnerState());if(fault.equals("throw"))throw new AssertionError();}
            catch(IllegalStateException e){if(!fault.equals("throw")||!"original".equals(e.getMessage()))throw e;}
            if(inst.calls!=1 || inst.sends!=(fault.equals("other")?0:fault.equals("throw")?1:2))
                throw new AssertionError("launch or status count changed");
        }
    }
    // TRACE
}
"""


class CoverTraceTest(unittest.TestCase):
    def test_real_calls_and_no_new_status(self):
        java = JAVA.read_text()
        trace = java[java.index("private enum AuAnimationPhase"):java.index("// END AU AFTER STALE")]
        start = java.index("Intent launch=new Intent(ctx,AudioPlayerActivity.class)")
        launch = java[start:java.index("requireWatchViewport(player);", start)]
        with tempfile.TemporaryDirectory() as tmp:
            source = Path(tmp)/"Probe.java"
            source.write_text(STUBS.replace("// TRACE", trace).replace("// LAUNCH", launch))
            rows = subprocess.check_output(["java", str(source), "wait", "throw", "send", "other"],
                                           timeout=25).splitlines()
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
        self.assertNotEqual(groups[b"#wait"][3][-2], b"runner=NA")
        self.assertEqual(edges[b"#throw"], normal[:3])
        self.assertEqual(edges[b"#send"], [normal[0], b"STATUS_ERROR"] + normal[2:])
        self.assertEqual(edges[b"#other"], [])
