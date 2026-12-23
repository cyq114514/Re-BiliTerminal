"""Offline contract: synthetic records exercise the exporter, never count as device passes."""
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

DIR=Path(__file__).parent
spec=importlib.util.spec_from_file_location("shards",DIR/"kitkat-shards.py")
s=importlib.util.module_from_spec(spec);spec.loader.exec_module(s)
EXPECTED={"au-square.txt","au-round.txt","ugc-mirror.txt","native-single-file-proxy.txt",
          "native-single-file-proxy-fails.txt","default.txt","old.txt","indexed.txt","indexed302.txt",
          "p2.txt","short-transport.txt","short-native-soft.txt"}

class Test(unittest.TestCase):
    def setUp(self):
        self.temp=tempfile.TemporaryDirectory();self.addCleanup(self.temp.cleanup)
        self.root=Path(self.temp.name)
        for shard,dim,serial in (("au","240x240","5554"),("core","320x640","5556")):
            d=self.root/shard;d.mkdir()
            (d/"apk-sha256.txt").write_text("0"*64+"\n"+"1"*64+"\n")
            (d/"fixture.json").write_text(json.dumps({k:{"sha256":c*64} for k,c in (("audio","a"),("video","b"))}))
            (d/"origin.jsonl").write_text("{}\n")
            for stage in s.stages(shard):
                (d/("kitkat-os-"+stage+".json")).write_text(json.dumps({"acore_crash":False,"os_dialog":False,"acore_frames":[]}))
            for phase in ("boot","end"):
                stage=shard+"-"+phase
                (d/("kitkat-geometry-"+stage+".json")).write_text(json.dumps({"avd":"dash_"+shard+"19","serial":"emulator-"+serial,"geometry":[{"Physical":dim},{"Physical":"160"}],"stage":stage}))
        for name in ("au-screen.txt","au-square-logcat.txt","au-round-logcat.txt"):
            (self.root/"au"/name).touch()
        for shard,f,marker in s.cases():(self.root/shard/f).write_text(marker+"\n")
    def test_complete_set_and_projection(self):
        s.export(self.root)
        self.assertEqual(set(json.loads((self.root/"kitkat-combined.json").read_text())["cases"]),EXPECTED)
        for f in EXPECTED:self.assertTrue((self.root/f).exists())
    def test_each_omitted_case_rejected(self):
        for shard,f,_ in s.cases():
            p=self.root/shard/f;orig=p.read_text();p.unlink()
            with self.subTest(f=f), self.assertRaises(FileNotFoundError):s.export(self.root)
            self.assertFalse((self.root/"kitkat-combined.json").exists());p.write_text(orig)
    def test_missing_shard_terminal_or_incorrect_native_geometry(self):
        p=self.root/"core"/"kitkat-geometry-core-end.json";obj=json.loads(p.read_text());p.unlink()
        with self.assertRaises(FileNotFoundError):s.export(self.root)
        obj["geometry"][0]={"Physical":"240x240","Override":"320x480"};p.write_text(json.dumps(obj))
        with self.assertRaisesRegex(ValueError,"unverified core-end"):s.export(self.root)
    def test_cross_guest_or_binary_or_fixture_mismatch(self):
        for p,bad in [(self.root/"core"/"kitkat-geometry-core-boot.json", (self.root/"au"/"kitkat-geometry-au-boot.json").read_text()),
                      (self.root/"au"/"apk-sha256.txt","2"*64+"\n"+"1"*64+"\n"),
                      (self.root/"au"/"fixture.json","{}")]:
            old=p.read_text();p.write_text(bad)
            with self.subTest(f=p.name),self.assertRaises(ValueError):s.export(self.root)
            p.write_text(old)
    def test_duplicate_pass_failure_or_observed_os_crash_not_green(self):
        p=self.root/"au"/"au-square.txt";line=p.read_text()
        for bad in (line+line, line+"FAIL: java.lang.AssertionError\n"):
            p.write_text(bad)
            with self.assertRaisesRegex(ValueError,"contradicted"):s.export(self.root)
        p.write_text(line);(self.root/"core"/"kitkat-os-failed.txt").touch()
        with self.assertRaisesRegex(ValueError,"observed system crash"):s.export(self.root)
    def test_explicit_android_failures_override_an_earlier_pass(self):
        p=self.root/"core"/"old.txt"; success=p.read_text()
        for line in ("INSTRUMENTATION_FAILED: result missing", "INSTRUMENTATION_RESULT: shortMsg=Process crashed.",
                     "INSTRUMENTATION_RESULT: shortMsg=unexpected", "INSTRUMENTATION_CODE: 0",
                     "INSTRUMENTATION_CODE: 1", "INSTRUMENTATION_CODE: nope", "INSTRUMENTATION_ABORTED: ending",
                     "Process crashed."):
            p.write_text(success+line+"\n")
            with self.subTest(status=line),self.assertRaisesRegex(ValueError,"contradicted"):s.export(self.root)
        p.write_text(success+"INSTRUMENTATION_CODE: -1\n")
        s.export(self.root)
    def test_wiring_each_guest_fixed_serial_fence_and_joint_requirement(self):
        wf=(DIR.parent.parent/".github/workflows/indexed-dash-compat.yml").read_text()
        for shard,serial in (("au","5554"),("core","5556")):
            self.assertIn("avd-name: dash_"+shard+"19\n          emulator-port: "+serial+"\n          force-avd-creation: true",wf)
            self.assertIn("export ANDROID_SERIAL=emulator-"+serial+" && bash scripts/ci-isolate-emulator.sh dash-fixture && bash scripts/dash-core-qa/run-device.sh 19 dash-compat-apks/debug.apk dash-compat-apks/tests.apk "+shard+"\n",wf)
        self.assertIn('test "$AU/$CORE" = success/success',wf)
        self.assertNotIn('continue-on-error:',wf)
        self.assertIn("if: matrix.api != 19",wf)

if __name__=="__main__":unittest.main()
