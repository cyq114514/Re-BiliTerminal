"""Offline contract: synthetic records exercise the exporter, never count as device passes."""
import importlib.util
import json
from pathlib import Path
import tempfile
import unittest

DIR=Path(__file__).parent
spec=importlib.util.spec_from_file_location("shards",DIR/"kitkat-shards.py")
s=importlib.util.module_from_spec(spec);spec.loader.exec_module(s)
EXPECTED={"au-square.txt","au-round.txt","au-round-animation.txt","au-queue-square.txt","au-queue-round.txt","ugc-mirror.txt","native-single-file-proxy.txt",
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
        for shard,f,marker in s.cases():
            receipts="".join("INSTRUMENTATION_STATUS: stream=\n"+line+"\nINSTRUMENTATION_STATUS_CODE: 2\n" for line in s.MORE_RECEIPTS) if f=="au-round-animation.txt" else ""
            (self.root/shard/f).write_text(receipts+marker+"\n"+("INSTRUMENTATION_CODE: -1\n" if f=="au-round-animation.txt" or f.startswith("au-queue-") else ""))
        self.synthetic_frames()
    def synthetic_frames(self):
        # Structural placeholder bytes only: these do not attest real PNG pixels.
        for surface in ("music","queue"):
            for view in s.MORE_FRAMES + (("stale-seek",) if surface=="queue" else ()):
                (self.root/"au"/f"au-animation-{surface}-{view}.png").write_bytes(
                    b"\x89PNG\r\n\x1a\n\0\0\0\rIHDR"+(240).to_bytes(4,"big")*2+b"\0\0\0\0IEND\xaeB`\x82")
        (self.root/"au"/"au-round-animation-logcat.txt").touch()
        for shape in ("square","round"):
            (self.root/"au"/("au-queue-"+shape+"-logcat.txt")).touch()
            for stage in ("pause","resume","repeat","once"):
                (self.root/"au"/f"au-queue-{shape}-{stage}.png").write_bytes(
                    b"\x89PNG\r\n\x1a\n\0\0\0\rIHDR"+(240).to_bytes(4,"big")*2+b"\0\0\0\0IEND\xaeB`\x82")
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
    def native(self,api):
        for shard,dim in (("au","240x240"),("core","320x640")):
            for phase in ("boot","end"):
                (self.root/shard/f"native-geometry-{phase}.txt").write_text(f"Physical size: {dim}\nPhysical density: 160\n")
        for shard,f,marker in s.cases(api):
            receipts="".join("INSTRUMENTATION_STATUS: stream=\n"+line+"\nINSTRUMENTATION_STATUS_CODE: 2\n" for line in s.MORE_RECEIPTS) if f=="au-round-animation.txt" else ""
            (self.root/shard/f).write_text(receipts+marker+"\nINSTRUMENTATION_CODE: -1\n")
        self.synthetic_frames()
    def test_queue_marker_without_raw_terminal_rejected_on_kitkat(self):
        p=self.root/"au"/"au-queue-square.txt"
        good=p.read_text()
        for bad in (good.splitlines()[0]+"\n",good.replace("INSTRUMENTATION_CODE: -1","INSTRUMENTATION_CODE: -10"),
                    good+"INSTRUMENTATION_RESULT: stack=failed\n"):
            p.write_text(bad)
            with self.assertRaises(ValueError):s.export(self.root)
        p.write_text(good)
    def test_missing_queue_control_frame_rejected(self):
        (self.root/"au"/"au-queue-round-repeat.png").unlink()
        with self.assertRaises(FileNotFoundError):s.export(self.root)
    def test_native21_complete_including_proxy_and_rapid_cases(self):
        self.native(21);s.export(self.root,21)
        self.assertEqual(set(json.loads((self.root/"legacy-native-combined.json").read_text())["cases"]),
                         EXPECTED|{"au-round-animation.txt","p2rapid-6.txt","p2rapid-7.txt"})
    def test_native28_complete_including_relay(self):
        self.native(28);s.export(self.root,28)
        self.assertEqual(set(json.loads((self.root/"legacy-native-combined.json").read_text())["cases"]),
                         (EXPECTED-{"ugc-mirror.txt","native-single-file-proxy.txt","native-single-file-proxy-fails.txt","short-transport.txt","short-native-soft.txt"})|
                         {"au-round-animation.txt","p2rapid-6.txt","p2rapid-7.txt","short-relay-refresh.txt"})
    def test_native_missing_or_contradictory_raw_terminal_rejected(self):
        self.native(28);p=self.root/"core"/"p2rapid-7.txt";good=p.read_text()
        for bad in (good.splitlines()[0]+"\n",good+"INSTRUMENTATION_CODE: -1\n",
                    good.replace("-1","-10"),good.replace("INSTRUMENTATION_CODE", "INSTRUMENTATION_STATUS_CODE"),
                    good.replace("INSTRUMENTATION_CODE: -1","INSTRUMENTATION_RESULT: stack=failure\nINSTRUMENTATION_CODE: -1")):
            p.write_text(bad)
            with self.assertRaises(ValueError):s.export(self.root,28)
        p.write_text(good);p.unlink()
        with self.assertRaises(FileNotFoundError):s.export(self.root,28)
    def test_native_viewport_override_and_missing_frame_rejected(self):
        self.native(21);p=self.root/"au"/"native-geometry-end.txt";good=p.read_text()
        p.write_text(good+"Override size: 240x240\n")
        with self.assertRaises(ValueError):s.export(self.root,21)
        p.write_text(good);(self.root/"au"/"au-animation-music-lyrics.png").unlink()
        with self.assertRaises(FileNotFoundError):s.export(self.root,21)
    def test_more_receipts_and_actual_frame_names_are_required(self):
        p=self.root/"au"/"au-round-animation.txt";good=p.read_text()
        for bad in (good.replace(s.MORE_RECEIPTS[0]+"\n",""),
                    good.replace(s.MORE_RECEIPTS[0],s.MORE_RECEIPTS[1]),
                    good.replace("focusOwner=true","focusOwner=false"),
                    good.replace(s.MORE_RECEIPTS[2]+"\n",""),
                    good.replace("nativeReplacement=true","nativeReplacement=false"),
                    good.replace("INSTRUMENTATION_STATUS: stream=\n","",1),
                    good.replace("INSTRUMENTATION_STATUS_CODE: 2","INSTRUMENTATION_STATUS_CODE: 0",1)):
            p.write_text(bad)
            with self.assertRaises(ValueError):s.export(self.root)
        p.write_text(good)
        (self.root/"au"/"au-animation-music-sort-after.png").unlink()
        with self.assertRaises(FileNotFoundError):s.export(self.root)

    def test_wiring_each_guest_fixed_serial_fence_and_joint_requirement(self):
        wf=(DIR.parent.parent/".github/workflows/indexed-dash-compat.yml").read_text()
        for shard,serial in (("au","5554"),("core","5556")):
            self.assertIn("avd-name: dash_"+shard+"19\n          emulator-port: "+serial+"\n          force-avd-creation: true",wf)
            self.assertIn("export ANDROID_SERIAL=emulator-"+serial+" && bash scripts/ci-isolate-emulator.sh dash-fixture && bash scripts/dash-core-qa/run-device.sh 19 dash-compat-apks/debug.apk dash-compat-apks/tests.apk "+shard+"\n",wf)
        self.assertIn('test "$AU/$CORE" = success/success',wf)
        self.assertNotIn('continue-on-error:',wf)
        self.assertIn("if: matrix.api != 19",wf)
        for shard,serial in (("au","5554"),("core","5556")):
            self.assertIn("avd-name: dash_"+shard+"${{ matrix.api }}\n          emulator-port: "+serial+"\n          force-avd-creation: true",wf)
            self.assertIn("export ANDROID_SERIAL=emulator-"+serial+" && bash scripts/ci-isolate-emulator.sh dash-fixture && bash scripts/dash-core-qa/run-device.sh ${{ matrix.api }} dash-compat-apks/debug.apk dash-compat-apks/tests.apk "+shard+"\n",wf)
        self.assertIn("python3 scripts/dash-core-qa/kitkat-shards.py dash-core-qa-device ${{ matrix.api }}",wf)

if __name__=="__main__":unittest.main()
