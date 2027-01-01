"""Offline contract: synthetic records exercise the exporter, never count as device passes."""
import importlib.util
import json
import hashlib
import struct
import subprocess
import sys
import zlib
from pathlib import Path
import tempfile
import unittest
import short_reference_fixture as short_ref

DIR=Path(__file__).parent
spec=importlib.util.spec_from_file_location("shards",DIR/"kitkat-shards.py")
s=importlib.util.module_from_spec(spec);spec.loader.exec_module(s)
EXPECTED={"au-square.txt","au-round.txt","au-round-animation.txt","au-queue-square.txt","au-queue-round.txt","ugc-mirror.txt","native-single-file-proxy.txt",
          "native-single-file-proxy-fails.txt","default.txt","old.txt","indexed.txt","indexed302.txt",
          "p2.txt","supply.txt","midplay.txt","midplay-indexed.txt","short-transport.txt","short-native-soft.txt","short-ref-off.txt"}

BOUNDARY="LYRIC_BOUNDARY_QA branch=clamp lines=3 page=120.0 clip=43,168 block=120.0 center=108.0 expected=108.0 ink=53,167 rows=100,101,102 minRowScore=0.7 minRowContrast=80.0"

# Structural placeholder: host fixtures do not attest real PNG pixels.
PNG_STUB=b"\x89PNG\r\n\x1a\n\0\0\0\rIHDR"+(240).to_bytes(4,"big")*2+b"\0\0\0\0IEND\xaeB\x60\x82"
def png_chunk(kind,data):
    return struct.pack(">I",len(data))+kind+data+struct.pack(">I",zlib.crc32(kind+data))

def wrapped_png(raw=None,mode=2):
    # Valid synthetic 240x240 pixels with 9 known bright grid points.
    if raw is None:
        rows=[]
        for y in range(240):
            line=bytearray(240*3)
            if y==0:
                for x in range(0,36,4):line[x*3:x*3+3]=b"\xff\xff\xff"
            rows.append(b"\0"+line)
        raw=b"".join(rows)
    return (b"\x89PNG\r\n\x1a\n"+png_chunk(b"IHDR",struct.pack(">IIBBBBB",240,240,8,mode,0,0,0))
            +png_chunk(b"IDAT",zlib.compress(raw))+png_chunk(b"IEND",b""))

def rgba_wrapped_png(alpha):
    rows=[]
    for y in range(240):
        line=bytearray((0,0,0,alpha)*240)
        if y==0:
            for x in range(0,36,4):line[x*4:x*4+3]=b"\xff\xff\xff"
        rows.append(b"\0"+line)
    return wrapped_png(b"".join(rows),mode=6)

QUIET_PNG=wrapped_png()
PNG_HASH=hashlib.sha256(QUIET_PNG).hexdigest()
ORDINARY=(" branch=clamp lines=2 page=120.0 clip=43,168 block=70.0 center=120.0 expected=120.0"
          " ink=90,150 rows=100,101 minRowScore=0.7 minRowContrast=80.0")

def wrapped_records(boundary=BOUNDARY):
    records=[]
    owner="1,2,3,4,0,5,6,7,1000,12000"
    for index,stage in enumerate(("wrap","boundary","wrap-static")):
        row=boundary if stage=="boundary" else "LYRIC_WRAPPED_QA stage="+stage+ORDINARY
        geom=hashlib.sha256(row.rsplit(" minRowScore=",1)[0].encode()).hexdigest()
        action=10000+index*4000
        start=action+10;quiet=action+1420
        for seq in (1,2):
            pre=quiet+100+seq*150;begin=pre+10;end=begin+20;post=end+10
            records.append(f"LYRIC_WRAPPED_FRAME stage={stage} seq={seq} attempt={seq} action={action}"
                " initialHint=0 initialShown=true"
                f" start={start} quiet={quiet} pre={pre} begin={begin} end={end} post={post}"
                f" hintPre=8 shownPre=false hintPost=8 shownPost=false motion={'false' if stage=='wrap-static' else 'true'}"
                f" anchor={owner} before={owner} after={owner} page=lyric paused=true focusSame=true"
                f" geometry={geom} png={PNG_HASH} gridBright=9 score=0.7 contrast=80.0 contextScore=0.7 contextContrast=80.0"
                " minRowScore=0.7 minRowContrast=80.0")
        records.append(row)
    return records

def paired(line):return "INSTRUMENTATION_STATUS: stream=\n"+line+"\nINSTRUMENTATION_STATUS_CODE: 2\n"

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
            receipts="".join("INSTRUMENTATION_STATUS: stream=\n"+line+"\nINSTRUMENTATION_STATUS_CODE: 2\n" for line in s.MORE_RECEIPTS+wrapped_records()) if f=="au-round-animation.txt" else ""
            (self.root/shard/f).write_text(receipts+marker+"\n"+("INSTRUMENTATION_CODE: -1\n" if f=="au-round-animation.txt" or f.startswith("au-queue-") else ""))
        self.synthetic_frames()
        self.synthetic_short_reference(19)
    def synthetic_frames(self):
        # Structural placeholder bytes only: these do not attest real PNG pixels.
        for surface in ("music","queue"):
            for view in s.MORE_FRAMES + (s.COVER_FRAMES + ("stale-seek",) if surface=="queue" else ()):
                (self.root/"au"/f"au-animation-{surface}-{view}.png").write_bytes(
                    QUIET_PNG if view.startswith("lyrics-wrap") else PNG_STUB)
        # Synthetic receipt structure exercises exporter rejection paths only.
        def native(stage,playing,mono):
            return ("COVER_NATIVE_STATE stage="+stage+" mono="+str(mono)
                    +" service=1 expected=2 native=2 song=3 expectedSong=3 queue=4 index=0 generation=5"
                    " position=1000 duration=2452000 remaining=2451000"
                    " servicePlaying="+playing+" nativePlaying="+playing+" readable=true")
        rows=["COVER_FIXTURE_BEGIN mono=100","event=serviceCreate",
              "event=track item=coverFixture index=0 size=1","event=localOpen",
              "event=prepare local=true index=0 candidates=1","event=prepared duration=2452000 local=true",
              "COVER_FIXTURE_LEASE mono=100 service=1 native=2 song=3 queue=4 index=0 generation=5"
              " duration=2452000 position=300 remaining=2451700",
              native("fixture-start","true",101),native("pixel-pair","true",104)]
        for stage,playing,base in (("pause","true",110),("resume","false",140)):
            rows.extend([native(stage+"-before",playing,base),
                         native(stage+"-observation",playing,base+1),
                         native(stage+"-inject",playing,base+2)])
            rows.append("COVER_TOUCH_TARGET stage="+stage+" mono="+str(base+3)+" x=120 y=103"
                        " prev=24,64,88,143 play=88,67,152,139 next=152,64,216,143")
            for index,action in enumerate(("down","up")):
                rows.append("COVER_TOUCH_EVENT stage="+stage+" action="+action+" hit=play x=120 y=103"
                            +" eventMono="+str(base-40+index)+" receiveMono="+str(base+4+index)+" handled=true")
            rows.append(native(stage+"-after",playing,base+7))
            rows.append("COVER_TOUCH_DONE stage="+stage+" elapsed=4 down=1 up=1 cancel=0 wrong=0 handled=2")
            if stage=="pause":rows.extend([native("pause-sample","false",base+9),
                                           native("pause-sample","false",base+10)])
        rows.append("COVER_FIXTURE_END mono=200")
        (self.root/"au"/"au-round-animation-logcat.txt").write_text(
            "\n".join("COVER_DIAG 12-25 05:00:01.000 "+row for row in rows)
            +"\nCOVER_DIAG summary schema=cover-lease-v2 begin=1 end=1 malformed=0 complete=true\n")
        (self.root/"au"/"au-cover-fixture.json").write_text(json.dumps({
            "schema":"cover-lease-v2","duration_ms":2452000,"bytes":20100000,
            "instrument_timeout_seconds":2280,"initial_remaining_ms":2400000,"stream_loop":203}))
        (self.root/"au"/"au-cover-lifecycle.json").write_text(json.dumps({
            "schema":"cover-lease-v2","duration_ms":2452000,"initial_remaining_ms":2451700,
            "preparations":1,"completions":0,"ignored_completion_pairs":0,"actual_initial_lease":True}))
        for shape in ("square","round"):
            (self.root/"au"/("au-queue-"+shape+"-logcat.txt")).touch()
            for stage in ("pause","resume","repeat","once"):
                (self.root/"au"/f"au-queue-{shape}-{stage}.png").write_bytes(
                    b"\x89PNG\r\n\x1a\n\0\0\0\rIHDR"+(240).to_bytes(4,"big")*2+b"\0\0\0\0IEND\xaeB`\x82")
    def synthetic_short_reference(self,api):
        # Structural host test only: none of these values claim actual device playback.
        core=self.root/"core"
        fixture={}
        for track,(count,scale,ticks) in short_ref.SPECS.items():
            prefix=[80000]*23+[76000,1000] if track=="video" else []
            q,r=divmod(ticks-sum(prefix),count-len(prefix))
            durations=prefix+[q+1]*r+[q]*(count-len(prefix)-r)
            parts=[]
            offset=20
            for i,duration in enumerate(durations):
                size=short_ref.TARGET_BYTES if track=="video" and i==24 else 256
                parts.append([offset,offset+size-1,duration]);offset+=size
            fixture[track]={"sha256":("a" if track=="audio" else "b")*64,"bytes":offset,"initialization":"0-9",
                            "indexRange":"10-19","timescale":scale,"earliest":0,"parts":parts}
        (core/"short-reference-fixture.json").write_text(json.dumps(fixture))
        rows=[]
        for lane in ("short-ref-off",) if api==19 else short_ref.LANES:
            on=lane=="short-ref-on"
            (core/(lane+".txt")).write_text(f"PASS DASH-SHORT-REFERENCE api={api} lane={lane} analyzeduration=100 indexed=true"
                " startupMs=110000 crossedMs=122000 endSeekMs=397000 completedMs=404500 durationMs=404667"
                " framesAfterBoundary=20 completionCount=1 seeks=2 redGreenBlue=true audio=true"
                f" p2BeforeSeek={str(on).lower()} videoHits={int(on)} audioHits={int(on)} nativeError=0\n"
                +"INSTRUMENTATION_CODE: -1\n")
            for track,parts in (("video",(24,25,83)),("audio",(23,24,80))):
                for i in parts:
                    lo,hi,_=fixture[track]["parts"][i]
                    rows.append({"route":lane,"track":track,"status":206,"range_requested":True,
                                 "lo":lo,"hi":hi,"body_bytes":hi-lo+1})
        (core/"origin.jsonl").write_text("".join(json.dumps(r)+"\n" for r in rows))
        for lane in ("short-ref-off",) if api==19 else short_ref.LANES:
            (core/(lane+"-origin.json")).write_text(json.dumps(short_ref.verify_device(core,api,lane)))
    def cli_export(self,api):
        # Exactly the workflow's real script entry point (not an import-only
        # test), on the same synthetic shard fixtures for each supported API.
        subprocess.run([sys.executable,"-B",str(DIR/"kitkat-shards.py"),str(self.root),str(api)],
                       cwd=DIR.parent.parent,check=True,timeout=30)
    def test_complete_set_and_projection(self):
        self.cli_export(19)
        self.assertEqual(set(json.loads((self.root/"kitkat-combined.json").read_text())["cases"]),EXPECTED)
        for f in EXPECTED:self.assertTrue((self.root/f).exists())
    def test_short_reference_cannot_pass_on_early_completion_missing_next_bytes_or_wrong_scope(self):
        core=self.root/"core"
        marker=core/"short-ref-off.txt";valid=marker.read_text()
        for bad in (valid.replace("completedMs=404500","completedMs=119754"),
                    valid.replace("crossedMs=122000","crossedMs=119754"),
                    valid.replace("redGreenBlue=true","redGreenBlue=false"),
                    valid.replace("analyzeduration=100","analyzeduration=4000000"),
                    valid.replace("p2BeforeSeek=false","p2BeforeSeek=true"),
                    valid.replace("completionCount=1","completionCount=2"),valid+valid):
            marker.write_text(bad)
            with self.assertRaises(ValueError):s.export(self.root)
        marker.write_text(valid)
        origins=core/"origin.jsonl";raw=origins.read_text()
        rows=[json.loads(x) for x in raw.splitlines()]
        for i in (0,1,2,3,4,5):
            bad=[dict(r) for r in rows];bad[i]["body_bytes"]-=1
            origins.write_text("".join(json.dumps(r)+"\n" for r in bad))
            with self.assertRaises(ValueError):s.export(self.root)
        origins.write_text(raw)
        summary=core/"short-ref-off-origin.json";actual=summary.read_text()
        summary.write_text(actual.replace('"completedMs": 404500','"completedMs": 119754'))
        with self.assertRaises(ValueError):s.export(self.root)
        summary.write_text(actual)
        s.export(self.root)

    def test_short_reference_kitkat_missing_code_does_not_erase_raw_failures(self):
        # Actual new verifier and combined exporter, with a structurally valid
        # synthetic marker/origin. API19 may omit the terminal only if clean.
        core=self.root/"core"
        marker=core/"short-ref-off.txt"
        valid=marker.read_text()
        pass_only=valid.replace("INSTRUMENTATION_CODE: -1\n","")
        expected=short_ref.verify_device(core,19,"short-ref-off")
        marker.write_text(pass_only)
        self.assertEqual(short_ref.verify_device(core,19,"short-ref-off"),expected)
        for line in ("INSTRUMENTATION_STATUS_CODE: -2",
                     "  INSTRUMENTATION_STATUS_CODE: -1  ",
                     "INSTRUMENTATION_RESULT: stack=java.lang.AssertionError: synthetic",
                     "  INSTRUMENTATION_STATUS: Error=synthetic",
                     "INSTRUMENTATION_STATUS: error=synthetic",
                     "  INSTRUMENTATION_RESULT: shortMsg=synthetic",
                     "java.lang.RuntimeException: synthetic",
                     "  java.lang.AssertionError: synthetic",
                     "Caused by: android.os.DeadObjectException",
                     "FAIL synthetic",
                     "  INSTRUMENTATION_FAILED: synthetic",
                     "INSTRUMENTATION_ABORTED: synthetic",
                     "Process crashed."):
            for raw in (pass_only+line+"\n",pass_only+line+"\nINSTRUMENTATION_CODE: -1\n"):
                marker.write_text(raw)
                with self.subTest(line=line),self.assertRaises(ValueError):
                    short_ref.verify_device(core,19,"short-ref-off")
                with self.assertRaises(ValueError):s.export(self.root)
        for raw in ("INSTRUMENTATION_CODE: -1\n"+pass_only,
                    valid+"INSTRUMENTATION_CODE: -1\n",
                    valid+"trailing result text\n",
                    pass_only+"INSTRUMENTATION_CODE: 0\n",
                    pass_only+"INSTRUMENTATION_CODE: missing\n",
                    pass_only+"INSTRUMENTATION_CODE\n"):
            marker.write_text(raw)
            with self.subTest(raw=raw),self.assertRaises(ValueError):
                short_ref.verify_device(core,19,"short-ref-off")
            with self.assertRaises(ValueError):s.export(self.root)
        marker.write_text(pass_only)
        s.export(self.root)
        self.assertTrue((self.root/"kitkat-combined.json").is_file())

    def test_short_reference_api21_28_require_clean_ordered_terminal(self):
        for api in (21,28):
            self.native(api)
            core=self.root/"core"
            for lane in short_ref.LANES:
                marker=core/(lane+".txt")
                valid=marker.read_text()
                self.assertEqual(short_ref.verify_device(core,api,lane)["api"],api)
                pass_only=valid.replace("INSTRUMENTATION_CODE: -1\n","")
                for bad in (pass_only,"INSTRUMENTATION_CODE: -1\n"+pass_only,
                            pass_only+"INSTRUMENTATION_STATUS_CODE: -2\nINSTRUMENTATION_CODE: -1\n",
                            pass_only+"INSTRUMENTATION_RESULT: stack=synthetic\nINSTRUMENTATION_CODE: -1\n"):
                    marker.write_text(bad)
                    with self.subTest(api=api,lane=lane),self.assertRaises(ValueError):
                        short_ref.verify_device(core,api,lane)
                    with self.assertRaises(ValueError):s.export(self.root,api)
                marker.write_text(valid)

    def test_launcher_ack_requires_complete_actual_default_lane_receipt_and_original_frame(self):
        from kitkat_launcher_ack import MARKERS
        core=self.root/"core"
        p=core/"default.txt";good=p.read_bytes()
        frame=core/"default-launcher-before.png"
        image=(b"\x89PNG\r\n\x1a\n"+png_chunk(b"IHDR",struct.pack(">IIBBBBB",320,640,8,2,0,0,0))
               +png_chunk(b"IDAT",zlib.compress(b"\0"*(320*3+1)*640))+png_chunk(b"IEND",b""))
        markers=b"\n".join(MARKERS)+b"\n"
        for invalid in (markers+good+markers, markers[:-1]+good, good+markers,
                        MARKERS[0]+b"\n"+good, good):
            p.write_bytes(invalid);frame.write_bytes(image)
            with self.assertRaises(ValueError):s.export(self.root)
        p.write_bytes(markers+good);frame.unlink()
        with self.assertRaises(ValueError):s.export(self.root)
        frame.write_bytes(image)
        other=core/"indexed.txt";before=other.read_bytes();other.write_bytes(markers+before)
        with self.assertRaisesRegex(ValueError,"unexpected Launcher accommodation"):s.export(self.root)
        other.write_bytes(before)
        s.export(self.root)
        self.assertEqual((self.root/frame.name).read_bytes(),image)

    def test_email_ack_requires_original_default_lane_terminal_and_exclusive_frame(self):
        from kitkat_email_ack import MARKERS
        from kitkat_launcher_ack import MARKERS as LAUNCHER
        core=self.root/"core"
        p=core/"default.txt";good=p.read_bytes()
        frame=core/"default-email-before.png"
        image=(b"\x89PNG\r\n\x1a\n"+png_chunk(b"IHDR",struct.pack(">IIBBBBB",320,640,8,2,0,0,0))
               +png_chunk(b"IDAT",zlib.compress(b"\0"*(320*3+1)*640))+png_chunk(b"IEND",b""))
        markers=b"\n".join(MARKERS)+b"\n"
        for invalid in (markers+good+markers, good+markers, MARKERS[0]+b"\n"+good, good,
                        markers+good+b"FAIL: original product failure\n"):
            p.write_bytes(invalid);frame.write_bytes(image)
            with self.assertRaises(ValueError):s.export(self.root)
        p.write_bytes(markers+good);frame.unlink()
        with self.assertRaises(ValueError):s.export(self.root)
        frame.write_bytes(image)
        # Even allowing KitKat's legitimate absent success terminal, explicit
        # negative runner records must never be hidden behind an Email receipt.
        terminal=b"INSTRUMENTATION_CODE: -1\n"
        clean=(markers+good).replace(terminal,b"")
        for suffix in (b"INSTRUMENTATION_STATUS_CODE: -2\n",b"  INSTRUMENTATION_STATUS_CODE: -2\n",
                       b"INSTRUMENTATION_RESULT: stack=java.lang.AssertionError: actual failed\n",
                       b"java.lang.AssertionError: actual failed\n",b"java.lang.RuntimeException: actual failed\n",
                       b"FAIL: actual failed\n",b"INSTRUMENTATION_RESULT: shortMsg=process crashed\n",
                       b"INSTRUMENTATION_FAILED\n",terminal+terminal,terminal+b"trailing unrelated line\n",
                       b"INSTRUMENTATION_CODE: 0\n"):
            p.write_bytes(clean+suffix)
            with self.subTest(suffix=suffix),self.assertRaises(ValueError):s.export(self.root)
        import shutil
        for ending in (b"",terminal):
            # Exporter intentionally refuses overwriting a prior combined result.
            # Validate each clean variant in a separate fresh copy.
            p.write_bytes(clean+ending)
            with tempfile.TemporaryDirectory() as tmp:
                fresh=Path(tmp)/"fresh"
                shutil.copytree(self.root,fresh)
                s.export(fresh)
        launch=core/"default-launcher-before.png";launch.write_bytes(image)
        p.write_bytes(b"\n".join(LAUNCHER)+b"\n"+markers+good)
        with self.assertRaises(ValueError):s.export(self.root)
        launch.unlink();p.write_bytes(markers+good)
        other=core/"indexed.txt";before=other.read_bytes();other.write_bytes(markers+before)
        with self.assertRaisesRegex(ValueError,"unexpected Email accommodation"):s.export(self.root)
        other.write_bytes(before)
        s.export(self.root)
        self.assertEqual((self.root/frame.name).read_bytes(),image)

    def test_indexed_resume_requires_separate_correct_mode_and_intentional_replay(self):
        p=self.root/"core"/"midplay-indexed.txt"
        good=p.read_text()
        for bad in ((self.root/"core"/"midplay.txt").read_text(),good.replace("replay=true","replay=false"),
                    good+"FAIL: interrupted\n",good+good):
            p.write_text(bad)
            with self.assertRaisesRegex(ValueError,"missing/contradicted midplay-indexed"):s.export(self.root)
    def test_single_file_resume_requires_retirement_and_same_tracks(self):
        p=self.root/"core"/"midplay.txt"
        good=p.read_text()
        for flag in ("retired","sameTracks","replay"):
            p.write_text(good.replace(flag+"=true",flag+"=false"))
            with self.assertRaisesRegex(ValueError,"missing/contradicted midplay"):s.export(self.root)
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
    def test_retry_history_does_not_replace_the_current_successful_shard(self):
        history=self.root/"kitkat-os-retry"/"core-attempt1";history.mkdir(parents=True)
        (history/"kitkat-os-failed.txt").write_text("OS_INFRA_FAILURE: android.process.acore\n")
        s.export(self.root)
        self.assertFalse((self.root/"kitkat-os-failed.txt").exists())
        self.assertTrue((history/"kitkat-os-failed.txt").is_file())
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
            receipts="".join("INSTRUMENTATION_STATUS: stream=\n"+line+"\nINSTRUMENTATION_STATUS_CODE: 2\n" for line in s.MORE_RECEIPTS+wrapped_records()) if f=="au-round-animation.txt" else ""
            (self.root/shard/f).write_text(receipts+marker+"\nINSTRUMENTATION_CODE: -1\n")
        self.synthetic_frames()
        self.synthetic_short_reference(api)
    def test_queue_marker_without_raw_terminal_rejected_on_kitkat(self):
        p=self.root/"au"/"au-queue-square.txt"
        good=p.read_text()
        for bad in (good.splitlines()[0]+"\n",good.replace("INSTRUMENTATION_CODE: -1","INSTRUMENTATION_CODE: -10"),
                    good+"INSTRUMENTATION_RESULT: stack=failed\n"):
            p.write_text(bad)
            with self.assertRaises(ValueError):s.export(self.root)
        p.write_text(good)
    def test_missing_cover_motion_frame_rejected(self):
        for name in ("cover-a","cover-b","cover-pause-target","cover-resume-target"):
            p=self.root/"au"/f"au-animation-queue-{name}.png"
            old=p.read_bytes();p.unlink()
            with self.subTest(frame=name),self.assertRaises(FileNotFoundError):s.export(self.root)
            p.write_bytes(old)
    def test_missing_wrapped_lyric_frame_rejected(self):
        for name in ("lyrics-wrap","lyrics-wrap-first","lyrics-wrap-static","lyrics-wrap-static-first","lyrics-wrap-boundary","lyrics-wrap-boundary-first"):
            frame=self.root/"au"/f"au-animation-queue-{name}.png"
            old=frame.read_bytes();frame.unlink()
            with self.subTest(frame=name),self.assertRaises(FileNotFoundError):s.export(self.root)
            frame.write_bytes(old)
    def test_missing_queue_control_frame_rejected(self):
        (self.root/"au"/"au-queue-round-repeat.png").unlink()
        with self.assertRaises(FileNotFoundError):s.export(self.root)
    def test_native21_complete_including_proxy_and_rapid_cases(self):
        self.native(21);self.cli_export(21)
        self.assertEqual(set(json.loads((self.root/"legacy-native-combined.json").read_text())["cases"]),
                         EXPECTED|{"au-round-animation.txt","p2rapid-6.txt","p2rapid-7.txt","short-ref-on.txt"})
    def test_native28_complete_including_relay(self):
        self.native(28);self.cli_export(28)
        self.assertEqual(set(json.loads((self.root/"legacy-native-combined.json").read_text())["cases"]),
                         (EXPECTED-{"ugc-mirror.txt","native-single-file-proxy.txt","native-single-file-proxy-fails.txt","short-transport.txt","short-native-soft.txt"})|
                         {"au-round-animation.txt","p2rapid-6.txt","p2rapid-7.txt","short-relay-refresh.txt","short-ref-on.txt"})
    def test_animation_phases_never_substitute_for_real_acceptance(self):
        self.native(28)
        path=self.root/"au"/"au-round-animation.txt"
        phase="INSTRUMENTATION_STATUS: stream=\nAU_ANIMATION_PHASE phase=COVER_START_ACTIVITY_ENTER\nINSTRUMENTATION_STATUS_CODE: 2\n"
        good=path.read_text().replace("PASS AU-ANIMATION",phase+"PASS AU-ANIMATION")
        terminal="INSTRUMENTATION_CODE: -1\n"
        for replacement in ("",terminal*2,"INSTRUMENTATION_CODE: -10\n",
                            "INSTRUMENTATION_RESULT: stack=AssertionError\n"+terminal,phase):
            path.write_text(good.replace(terminal,replacement))
            with self.assertRaises(ValueError):s.export(self.root,28)
        path.write_text(good)
        self.cli_export(28)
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
    def test_boundary_receipt_distinguishes_full_ink_and_actual_fit(self):
        p=self.root/"au"/"au-round-animation.txt";good=p.read_text()
        overflow=BOUNDARY.replace("branch=clamp","branch=overflow-leading").replace(
            "block=120.0 center=108.0 expected=108.0","block=126.0 center=105.5 expected=105.5")
        # Keep genuine-format frame/geometry binding for both valid overflow
        # on old API and invalid overflow on API28.
        replacement="".join(map(paired,wrapped_records(overflow)))
        original="".join(map(paired,wrapped_records()))
        self.assertIn(original,good)
        p.write_text(good.replace(original,replacement))
        compact=[x.strip() for x in p.read_text().splitlines() if x.strip()]
        s.lyric_boundary_receipt(compact,19,len(compact)-1,self.root/"au")
        late=good.replace(paired(BOUNDARY),"").replace("INSTRUMENTATION_CODE: -1",paired(BOUNDARY)+"INSTRUMENTATION_CODE: -1")
        for bad in (good.replace(BOUNDARY+"\n",""),good.replace(BOUNDARY,BOUNDARY+"\n"+BOUNDARY),
                    good.replace(BOUNDARY,"LYRIC_BOUNDARY_QA"),
                    good.replace(BOUNDARY,BOUNDARY+"\nLYRIC_BOUNDARY_Q"),
                    good.replace(BOUNDARY,BOUNDARY+"\nLYRIC_BOUND"),
                    good.replace(BOUNDARY,BOUNDARY+"\nLYRIC_BOUNDARY_QA\ttruncated"),
                    good.replace(paired(BOUNDARY),"INSTRUMENTATION_RESULT: stream=\n"+paired(BOUNDARY)),
                    late,
                    good.replace("branch=clamp","branch=overflow-leading"),
                    good.replace("block=120.0","block=126.0"),
                    good.replace("center=108.0","center=120.0"),
                    good.replace("ink=53,167","ink=53,169"),
                    good.replace("rows=100,101,102","rows=100,0,102"),
                    good.replace("rows=100,101,102","rows=57600,57600,57600"),
                    good.replace("rows=100,101,102","rows=9000,9000,9000"),
                    good.replace("minRowScore=0.7","minRowScore=0.44"),
                    good.replace("minRowContrast=80.0","minRowContrast=19.0"),
                    good.replace(BOUNDARY+"\nINSTRUMENTATION_STATUS_CODE: 2",BOUNDARY+"\nINSTRUMENTATION_STATUS_CODE: 0")):
            self.assertNotEqual(bad,good)
            p.write_text(bad)
            with self.subTest(bad=bad[-160:]),self.assertRaises(ValueError):s.export(self.root)
        self.native(28);p.write_text(p.read_text().replace(original,replacement))
        with self.assertRaises(ValueError):s.export(self.root,28)

    def test_wrapped_pair_rejects_overlay_stale_owner_clock_and_order(self):
        p=self.root/"au"/"au-round-animation.txt";good=p.read_text()
        frames=wrapped_records()
        first,second=frames[:2]
        for bad in (good.replace(paired(first),""),
                    good.replace(paired(first),paired(first)*2),
                    good.replace(first,first+"\nLYRIC_WRAPPED_FR"),
                    good.replace(paired(first)+paired(second),paired(second)+paired(first)),
                    good.replace("hintPre=8","hintPre=0",1),
                    good.replace("shownPost=false","shownPost=true",1),
                    good.replace("initialHint=0 initialShown=true","initialHint=0 initialShown=false",1),
                    good.replace("initialHint=0 initialShown=true","initialHint=8 initialShown=false",1),
                    good.replace("motion=false","motion=true",1),
                    good.replace("after=1,2,3,4,0,5,6,7,1000,12000","after=1,9,3,4,0,5,6,7,1000,12000",1),
                    good.replace("before=1,2,3,4,0,5,6,7,1000,12000","before=1,2,3,4,0,5,6,7,2000,12000",1),
                    good.replace("focusSame=true","focusSame=false",1),
                    good.replace("page=lyric paused=true","page=play paused=true",1),
                    good.replace("quiet=11420 pre=11670","quiet=11660 pre=11670",1),
                    good.replace("attempt=2 action=10000","attempt=3 action=10000",1),
                    good.replace("post=11710","post=15000",1),
                    good.replace("contextScore=0.7","contextScore=0.2",1),
                    good.replace("score=0.7 contrast=80.0","score=0.7 contrast=19.0",1),
                    good.replace("png="+PNG_HASH,"png="+"0"*64,1)):
            self.assertNotEqual(bad,good)
            p.write_text(bad)
            with self.subTest(bad=bad[-140:]),self.assertRaises(ValueError):s.export(self.root)
        p.write_text(good)
        # Correct-size header/footer alone must not accept a different stale capture.
        img=self.root/"au"/"au-animation-queue-lyrics-wrap-first.png"
        self.assertEqual(img.read_bytes(),QUIET_PNG)
        img.write_bytes(wrapped_png(b"\0"*(240*(240*3+1))))
        with self.assertRaisesRegex(ValueError,"PNG mismatch/stale"):s.export(self.root)

    def test_wrapped_png_matching_hash_damaged_pixels_never_pass(self):
        p=self.root/"au"/"au-round-animation.txt";good=p.read_text()
        img=self.root/"au"/"au-animation-queue-lyrics-wrap-first.png"
        self.assertEqual(s.decoded_wrapped_grid(QUIET_PNG),9)
        self.assertEqual(s.decoded_wrapped_grid(rgba_wrapped_png(255)),9)
        # Bind the *correct digest of damaged bytes* so hash matching alone
        # cannot satisfy the new actual PNG decoder.
        wrong_filter=bytes([5])+b"\0"*(240*(240*3+1)-1)
        wrong_grid=wrapped_png(b"\0"*(240*(240*3+1)))
        crc_corrupt=QUIET_PNG[:45]+bytes([QUIET_PNG[45]^1])+QUIET_PNG[46:]
        transparent_rgb=QUIET_PNG[:33]+png_chunk(b"tRNS",struct.pack(">HHH",255,255,255))+QUIET_PNG[33:]
        for damaged in (PNG_STUB,QUIET_PNG[:-1],crc_corrupt,wrapped_png(b"\0"),
                        wrapped_png(wrong_filter),wrong_grid,wrapped_png(mode=0),
                        rgba_wrapped_png(0),rgba_wrapped_png(128),transparent_rgb):
            img.write_bytes(damaged)
            p.write_text(good.replace("png="+PNG_HASH,"png="+hashlib.sha256(damaged).hexdigest(),1))
            with self.subTest(size=len(damaged)),self.assertRaises(ValueError):s.export(self.root)

    def test_cover_transport_receipt_missing_duplicate_wrong_hit_or_owner_rejected(self):
        p=self.root/"au"/"au-round-animation-logcat.txt";good=p.read_text()
        line=next(row for row in good.splitlines() if "stage=pause action=down" in row)
        startup=next(row for row in good.splitlines() if "stage=fixture-start" in row)
        summary="COVER_DIAG summary schema=cover-lease-v2 begin=1 end=1 malformed=0 complete=true"
        noncenter="\n".join(row.replace("x=120 y=103","x=89 y=68") if "stage=pause " in row else row
                             for row in good.splitlines())+"\n"
        cases=(good.replace(line+"\n",""),good.replace(line,line+"\n"+line),
               good.replace("stage=pause action=down hit=play","stage=pause action=down hit=next"),
               good.replace("expected=2 native=2","expected=2 native=9",1),
               good.replace("complete=true","complete=false"),noncenter,
               good.replace("eventMono=70 receiveMono=114","eventMono=50000 receiveMono=0",1),
               good.replace("service=1 expected=2","service=0 expected=2"),
               good.replace(startup,startup.replace("index=0 generation=5","index=1 generation=5")),
               good.replace(summary,"COVER_DIAG 12-25 05:00:01.000 rejected=malformed-qa\n"+summary),
               good.replace(summary,"COVER_DIAG\n"+summary),
               good.replace(summary,"COVER_DIAG\ttruncated\n"+summary),
               good.replace(summary,startup+"\n"+summary),
               good.replace("stage=fixture-start mono=101","stage=fixture-start mono=199"),
               good.replace("stage=pause-sample mono=120","stage=pause-sample mono=141"))
        for bad in cases:
            self.assertNotEqual(bad,good)
            p.write_text(bad)
            with self.subTest(bad=bad[:60]),self.assertRaises(ValueError):s.export(self.root)
        p.write_text(good)

    def test_new_cover_v2_lifecycle_and_actual_strict_exporter_agree(self):
        # Regression: the isolated lifecycle parser once accepted the new
        # lease while the actual final AU/core exporter rejected that same
        # receipt as an unknown COVER_DIAG union member.
        p=self.root/"au"/"au-round-animation-logcat.txt";good=p.read_text()
        expected=json.loads((self.root/"au"/"au-cover-lifecycle.json").read_text())
        self.assertEqual(s.cover_fixture.validate_lifecycle(good.splitlines()),expected)
        self.assertEqual(s.cover_transport_receipt(good.splitlines()),expected)
        lease=next(row for row in good.splitlines() if "COVER_FIXTURE_LEASE " in row)
        startup=next(row for row in good.splitlines() if "stage=fixture-start" in row)
        # These altered receipts pass the bounded lifecycle helper, but MUST
        # fail the actual stricter cross-witness owner/timeline validation.
        after_start=good.replace(lease+"\n","").replace(startup,startup+"\n"+lease)
        wrong_duration=good.replace("event=prepared duration=2452000","event=prepared duration=2453000")
        wrong_duration=wrong_duration.replace(lease,lease.replace("duration=2452000","duration=2453000")
                                                    .replace("remaining=2451700","remaining=2452700"))
        cross_witness=(good.replace(lease,lease.replace("service=1","service=9")),
                       good.replace(lease,lease.replace("native=2","native=9")),
                       good.replace(lease,lease.replace("song=3","song=9")),
                       good.replace(lease,lease.replace("queue=4","queue=9")),
                       good.replace(lease,lease.replace("generation=5","generation=9")),
                       good.replace(lease,lease.replace("mono=100","mono=103")),
                       after_start,wrong_duration)
        for bad in cross_witness:
            self.assertNotEqual(bad,good)
            s.cover_fixture.validate_lifecycle(bad.splitlines())
            with self.subTest(lease=bad.splitlines()[6]),self.assertRaisesRegex(ValueError,"initial cover fixture lease"):
                s.cover_transport_receipt(bad.splitlines())
        invalid_schema_or_lease=(good.replace(lease+"\n",""),good.replace(lease,lease+"\n"+lease),
            good.replace("schema=cover-lease-v2 ",""),good.replace("cover-lease-v2","cover-lease-v1"),
            good.replace(lease,lease.replace("index=0","index=1")),
            good.replace(lease,lease.replace("mono=100","mono=99")),
            good.replace(lease,lease.replace("position=300 remaining=2451700","position=60000 remaining=2392000")),
            good.replace(lease,lease.replace("position=300 remaining=2451700","position=300 remaining=2451701")),
            good.replace(lease,lease.replace("duration=2452000","duration=96000")))
        for bad in invalid_schema_or_lease:
            with self.assertRaises(ValueError):s.cover_transport_receipt(bad.splitlines())
        # Old receipt structure with old-duration native states and no v2
        # lease was previously admissible; never treat it as new evidence.
        old="\n".join(row.replace("duration=2452000 remaining=2451000","duration=96000 remaining=95000")
                         .replace("schema=cover-lease-v2 ","")
                         for row in good.splitlines() if "COVER_FIXTURE_LEASE " not in row and " event=" not in row)
        with self.assertRaises(ValueError):s.cover_transport_receipt(old.splitlines())
        s.export(self.root)
        for name in ("au-cover-fixture.json","au-cover-lifecycle.json"):
            self.assertTrue((self.root/name).is_file())

    def test_export_requires_preflight_and_matching_actual_v2_receipts(self):
        for name in ("au-cover-fixture.json","au-cover-lifecycle.json"):
            path=self.root/"au"/name;good=path.read_text()
            path.unlink()
            with self.subTest(missing=name),self.assertRaisesRegex(ValueError,"missing/oversized cover v2"):
                s.export(self.root)
            path.write_text(good)
        preflight=self.root/"au"/"au-cover-fixture.json";good=preflight.read_text()
        bad=json.loads(good);bad["duration_ms"]=96000
        preflight.write_text(json.dumps(bad))
        with self.assertRaisesRegex(ValueError,"cover fixture preflight contract mismatch"):s.export(self.root)
        preflight.write_text(good)
        lifecycle=self.root/"au"/"au-cover-lifecycle.json";good=lifecycle.read_text()
        bad=json.loads(good);bad["initial_remaining_ms"]-=1
        lifecycle.write_text(json.dumps(bad))
        with self.assertRaisesRegex(ValueError,"mismatched actual cover v2 lifecycle"):s.export(self.root)
        lifecycle.write_text(good)
        s.export(self.root)

    def test_wiring_each_guest_fixed_serial_fence_and_joint_requirement(self):
        wf=(DIR.parent.parent/".github/workflows/indexed-dash-compat.yml").read_text()
        for shard,serial in (("au","5554"),("core","5556")):
            self.assertIn("avd-name: dash_"+shard+"19\n          emulator-port: "+serial+"\n          force-avd-creation: true",wf)
            self.assertIn("export ANDROID_SERIAL=emulator-"+serial+" && python3 -B scripts/dash-core-qa/device_budget.py fence ${{ matrix.api }} "+shard+" && python3 scripts/dash-core-qa/kitkat-os-retry.py --shard "+shard+" --debug dash-compat-apks/debug.apk --tests dash-compat-apks/tests.apk\n",wf)
        self.assertIn('test "$AU/$CORE" = success/success',wf)
        self.assertNotIn('continue-on-error:',wf)
        self.assertIn("if: matrix.api != 19",wf)
        for shard,serial in (("au","5554"),("core","5556")):
            self.assertIn("avd-name: dash_"+shard+"${{ matrix.api }}\n          emulator-port: "+serial+"\n          force-avd-creation: true",wf)
            self.assertIn("export ANDROID_SERIAL=emulator-"+serial+" && python3 -B scripts/dash-core-qa/device_budget.py fence ${{ matrix.api }} "+shard+" && CI_EXPECTED_API=${{ matrix.api }} bash scripts/ci-isolate-emulator.sh dash-fixture && bash scripts/dash-core-qa/run-device.sh ${{ matrix.api }} dash-compat-apks/debug.apk dash-compat-apks/tests.apk "+shard+"\n",wf)
        self.assertIn("python3 scripts/dash-core-qa/kitkat-shards.py dash-core-qa-device ${{ matrix.api }}",wf)

class CoverLifecycleEvidenceTest(unittest.TestCase):
    def setUp(self):
        spec=importlib.util.spec_from_file_location("cover_evidence",DIR/"cover-lifecycle-evidence.py")
        self.evidence=importlib.util.module_from_spec(spec);spec.loader.exec_module(self.evidence)

    @staticmethod
    def record(tag, message, n=0):
        return f"12-25 05:00:01.{n:03d}   123   456 I {tag}: {message}\n"

    def test_scope_and_private_fields_never_emitted(self):
        r=self.record
        records,complete=self.evidence.extract([
            r("audio-diag","onCompletion"),
            r("AU-QA","COVER_FIXTURE_BEGIN mono=100",1),
            r("audio-diag","playCurrent: local-personal-title aid=123 cid=456 index=0/1",2),
            r("audio-diag","本地直读 /private/local-file",3),
            r("audio-diag","prepareAndPlay local=true index=0/1 host=example.invalid src=/private/local-file",4),
            r("audio-diag","onPrepared duration=96000 local=true host=example.invalid",5),
            r("AU-QA","COVER_TOUCH_EVENT stage=pause action=down hit=play x=120 y=103 eventMono=102 receiveMono=103 handled=true",6),
            r("audio-diag","onCompletion",7),
            r("audio-diag","onError what=-10000 extra=0 local=true index=0",8),
            r("audio-diag","unrecognized https://example.invalid/private",10),
            r("AU-QA","COVER_FIXTURE_END mono=200",11),
            r("audio-diag","onError what=123 extra=0 local=true index=0",12),
        ])
        self.assertTrue(complete)
        result="\n".join(records)
        self.assertIn("event=track item=other index=0 size=1",result)
        self.assertIn("event=localOpen",result)
        self.assertIn("event=prepare local=true index=0 candidates=1",result)
        self.assertIn("event=prepared duration=96000 local=true",result)
        self.assertIn("event=completion",result)
        self.assertIn("event=error what=-10000 extra=0 local=true index=0",result)
        self.assertIn("action=down hit=play",result)
        for secret in ("local-personal-title","/private","example.invalid","aid=123","cid=456",
                       "action=up hit=play","what=123"):
            self.assertNotIn(secret,result)
        self.assertEqual(result.count("event=completion"),1)

    def test_malformed_known_receipt_rejected_without_exposure(self):
        r=self.record
        records,complete=self.evidence.extract([
            r("AU-QA","COVER_FIXTURE_BEGIN mono=100"),
            r("AU-QA","COVER_TOUCH_EVENT stage=pause action=up hit=play x=120 y=103 eventMono=105 receiveMono=106 handled=true extra=/private"),
            r("AU-QA","COVER_FIXTURE_END mono=200"),
        ])
        self.assertFalse(complete)
        self.assertIn("rejected=malformed-qa","\n".join(records))
        self.assertNotIn("/private","\n".join(records))

    def test_incomplete_duplicate_or_unscoped_receipt_not_complete(self):
        r=self.record;begin=r("AU-QA","COVER_FIXTURE_BEGIN mono=100")
        end=r("AU-QA","COVER_FIXTURE_END mono=200")
        malformed_end=r("AU-QA","COVER_FIXTURE_END mono=x")
        stray=r("AU-QA","COVER_TOUCH_EVENT stage=pause action=down hit=play x=120 y=103 eventMono=102 receiveMono=103 handled=true")
        malformed_audio=r("audio-diag","onError what=broken /private")
        for lines in ([],[begin],[end],[end,begin],[begin,begin,end],[begin,end,end],
                      [begin,end,malformed_end],[malformed_end,begin,end],[stray,begin,end],
                      [begin,end,stray],[begin,malformed_audio,end]):
            with self.subTest(lines=lines):
                records,complete=self.evidence.extract(lines)
                self.assertFalse(complete)
                self.assertIn("complete=false",records[-1])

if __name__=="__main__":unittest.main()
