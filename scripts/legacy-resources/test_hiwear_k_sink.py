"""Exact source host preflight gates, not Android provider acceptance."""
import subprocess
import tempfile
import unittest
from pathlib import Path
from hiwear_sink_diag import diagnostic

ROOT=Path(__file__).resolve().parents[2]
SRC=ROOT/"app/src/androidTest/java/com/RobinNotBad/BiliClient/hiwear/HiwearSinkPreflight.java"

class KSinkTest(unittest.TestCase):
    def test_actual_worker_terminal_and_timeout(self):
        text=SRC.read_text()
        method=text.split("// BEGIN SINK COMPLETION GATE",1)[1].split("// END SINK COMPLETION GATE",1)[0].split("\n",1)[1]
        source="""import java.util.concurrent.*;import java.util.concurrent.atomic.*;
        class SinkGate {
          METHOD
          public static void main(String[] args)throws Exception{
            AtomicReference<Stage> stage=new AtomicReference<>(Stage.START);
            FutureTask<Void> good=new FutureTask<>(()->{stage.set(Stage.COMPLETE);return null;});good.run();
            awaitComplete(good,stage,1,TimeUnit.SECONDS);
            stage.set(Stage.DELETE);boolean failed=false;
            try{awaitComplete(good,stage,1,TimeUnit.SECONDS);}catch(AssertionError e){failed=true;}
            require(failed,"returned without terminal");
            FutureTask<Void> pending=new FutureTask<>(()->null);stage.set(Stage.COMPLETE);failed=false;
            try{awaitComplete(pending,stage,5,TimeUnit.MILLISECONDS);}catch(TimeoutException e){failed=true;}
            require(failed,"timeout cannot pass");pending.cancel(true);
            FutureTask<Void> error=new FutureTask<>(()->{throw new java.io.IOException();});error.run();failed=false;
            try{awaitComplete(error,stage,1,TimeUnit.SECONDS);}catch(ExecutionException e){failed=true;}
            require(failed,"failed worker cannot pass");
          }
        }""".replace("METHOD",method)
        with tempfile.TemporaryDirectory() as temp:
            p=Path(temp)/"SinkGate.java";p.write_text(source)
            subprocess.run(["java",str(p)],check=True,timeout=30)
        self.assertIn("target.getContentResolver().delete(probe,null,null)==1",text)
        self.assertIn("provider.applicationInfo.uid!=target.getApplicationInfo().uid",text)

    def test_fixed_categorical_provider_diagnostics(self):
        tag="I/HIWEAR-SINK( 123): "
        rows=[tag+"stage=create pid=123 uid=10051 caller=10051",
              tag+"stage=write-ready pid=123 uid=10051 caller=10052",
              tag+"stage=unknown pid=123 uid=10051 caller=10052",
              tag+"stage=delete-complete pid=123 uid=10051 caller=10052 /secret",
              "E/ActivityManager( 11): ANR in com.RobinNotBad.BiliClient.re.test.test:hiwear_fixture_sink (PRIVATE)",
              "E/ActivityManager( 11): ANR in com.RobinNotBad.BiliClient.re.test-other /secret"]
        self.assertEqual(diagnostic(rows),["scope=fixture-only anrs=1 events=2",
            "stage=create pid=123 uid=10051 caller=10051","stage=write-ready pid=123 uid=10051 caller=10052"])
        self.assertEqual(len(diagnostic(rows[:1]*100)),41)
