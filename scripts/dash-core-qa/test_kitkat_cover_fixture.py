"""Host controls shared by the API19/21/28 cover-motion guest."""
import importlib.util
import json
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[1]
sys.path.insert(0, str(HERE))
import cover_fixture as cover

spec = importlib.util.spec_from_file_location("cover_receipt", HERE / "cover-lifecycle-evidence.py")
receipt = importlib.util.module_from_spec(spec)
spec.loader.exec_module(receipt)


def probe(duration="2448.0", size=20000000):
    return {"streams": [{"codec_type": "audio", "codec_name": "aac",
                         "sample_rate": "48000", "channels": 1}],
            "format": {"duration": duration, "size": str(size)}}


STAMP = "12-30 17:55:41.700"
PREFIX = "COVER_DIAG "+STAMP+" "
VALID = [
    PREFIX+"COVER_FIXTURE_BEGIN mono=100",
    PREFIX+"event=track item=coverFixture index=0 size=1",
    PREFIX+"event=localOpen",
    PREFIX+"event=prepare local=true index=0 candidates=1",
    PREFIX+"event=prepared duration=2452000 local=true",
    PREFIX+"COVER_FIXTURE_LEASE mono=500 service=1 native=2 song=3 queue=4 index=0 generation=5 duration=2452000 position=300 remaining=2451700",
    PREFIX+"COVER_FIXTURE_END mono=600",
    "COVER_DIAG summary schema=cover-lease-v2 begin=1 end=1 malformed=0 complete=true",
]


class CoverFixtureTest(unittest.TestCase):
    def test_probe_and_fail_closed_controls(self):
        valid = cover.validate_probe(probe(), 20000000)
        self.assertEqual(valid["schema"],"cover-lease-v2")
        self.assertEqual(valid,cover.validate_host_receipt(valid))
        self.assertEqual(valid["duration_ms"], 2448000)
        self.assertEqual(valid["instrument_timeout_seconds"], 38*60)
        self.assertEqual(valid["initial_remaining_ms"], 2400000)
        self.assertEqual(valid["stream_loop"], 203)
        for duration in ("96.171", "2400.0", "2429.999", "2460.001", "NaN", "Infinity",
                         "-2450", "2.448e3", "", None, 2448):
            with self.subTest(duration=duration), self.assertRaises(ValueError):
                cover.validate_probe(probe(duration), 20000000)
        for size in (0, cover.MAX_BYTES, cover.MAX_BYTES+1):
            with self.assertRaises(ValueError):
                cover.validate_probe(probe(size=size), size)
        with self.assertRaises(ValueError):
            cover.validate_probe(probe(size=20000001), 20000000)
        for replacement in ([], [probe()["streams"][0]]*2,
                            [{"codec_type": "audio", "codec_name": "mp3", "sample_rate": "48000", "channels": 1}],
                            [{"codec_type": "video", "codec_name": "aac", "sample_rate": "48000", "channels": 1}],
                            [{"codec_type": "audio", "codec_name": "aac", "sample_rate": "44100", "channels": 1}]):
            p = probe()
            p["streams"] = replacement
            with self.assertRaises(ValueError):
                cover.validate_probe(p, 20000000)
        for bad in (dict(valid,schema="v1"),dict(valid,duration_ms=96000),
                    dict(valid,initial_remaining_ms=1200),dict(valid,stream_loop=7),
                    dict(valid,instrument_timeout_seconds=38),dict(valid,bytes=True),
                    {k:v for k,v in valid.items() if k!="schema"},dict(valid,ignored=True)):
            with self.assertRaises(ValueError):cover.validate_host_receipt(bad)
        with tempfile.TemporaryDirectory() as directory:
            candidate=Path(directory)/"synthetic.m4a"
            candidate.write_bytes(b"fixture")
            for err in (FileNotFoundError(), subprocess.TimeoutExpired("ffprobe",15),
                        subprocess.CalledProcessError(1,"ffprobe")):
                with patch.object(cover.subprocess,"run",side_effect=err), self.assertRaisesRegex(ValueError,"ffprobe"):
                    cover.verify(candidate)

    def test_real_same_aac_old_negative_and_bounded_new_positive(self):
        # Deliberately use the original repository generator, not any external song/media.
        with tempfile.TemporaryDirectory() as directory:
            d=Path(directory)
            subprocess.run(["bash",str(HERE/"fixture.sh"),str(d/"media")],
                           check=True,timeout=60,stdout=subprocess.DEVNULL)
            src=d/"au.m4a"
            subprocess.run(["ffmpeg","-nostdin","-loglevel","error","-i",str(d/"media/audio.mp4"),
                            "-map","0:a:0","-c","copy","-movflags","+faststart",str(src)],
                           check=True,timeout=30)
            old=d/"old-cover.m4a"
            subprocess.run(["ffmpeg","-nostdin","-loglevel","error","-stream_loop","7","-i",str(src),
                            "-map","0:a:0","-c","copy","-movflags","+faststart",str(old)],
                           check=True,timeout=30)
            old_duration=float(subprocess.check_output(
                ["ffprobe","-v","error","-show_entries","format=duration","-of","default=nw=1:nk=1",str(old)],timeout=15))
            self.assertGreater(old_duration,95)
            self.assertLess(old_duration,98)
            with self.assertRaisesRegex(ValueError,"duration outside bound"):
                cover.verify(old)
            new=d/"long-cover.m4a"
            checked=cover.create(src,new)
            self.assertEqual(checked,cover.verify(new))
            self.assertGreaterEqual(checked["duration_ms"],cover.MIN_DURATION_MS)
            self.assertLessEqual(checked["duration_ms"],cover.MAX_DURATION_MS)
            self.assertLess(checked["bytes"],cover.MAX_BYTES)
            # Preserve the older real-PCM exhaustion controls without building
            # a second, shorter fixture: old input is exhausted at 120 seconds,
            # the authoritative long stream-copy decodes at both 120 and 240.
            def pcm_at(path, seconds):
                # Count actual 48 kHz decoded samples, not rounded AAC loop
                # timestamps. The trim only removes samples; it cannot pad EOF.
                return subprocess.check_output(["ffmpeg","-nostdin","-v","error","-ss",str(seconds),
                    "-i",str(path),"-map","0:a:0","-af","aresample=48000,atrim=end_sample=12000",
                    "-f","s16le","-acodec","pcm_s16le","-ac","1","-ar","48000","-"],timeout=30)
            self.assertEqual(len(pcm_at(old, 120)),0)
            self.assertEqual(len(pcm_at(new, 120)),24000)
            self.assertEqual(len(pcm_at(new, 240)),24000)
            # Seek into a deliberately short real tail of the old fixture:
            # a nonempty but incomplete quarter-second must stay incomplete.
            partial = pcm_at(old, f"{old_duration - 0.125:.6f}")
            self.assertGreater(len(partial),0)
            self.assertLess(len(partial),24000)
            self.assertEqual(len(partial) % 2,0)
            # Compressed packet payloads from the first actual AAC interval are
            # byte-identical: this is stream-copy, not a different audio source.
            def packets(path):
                raw=subprocess.check_output(["ffprobe","-v","error","-select_streams","a:0",
                    "-read_intervals","%+#8","-show_packets","-show_data_hash","sha256",
                    "-show_entries","packet=data_hash","-of","json",str(path)],timeout=15)
                return [p["data_hash"] for p in json.loads(raw)["packets"]]
            source_hashes=packets(src)
            self.assertEqual(len(source_hashes),8)
            self.assertEqual(source_hashes,packets(new))
            print(f"cover fixture actual old={old_duration:.3f}s rejected; new={checked['duration_ms']}ms bytes={checked['bytes']} first8AAC=identical")

    def test_lifecycle_complete_and_exact_negative_controls(self):
        ok=cover.validate_lifecycle(VALID)
        self.assertEqual(ok,{"schema":"cover-lease-v2","duration_ms":2452000,"initial_remaining_ms":2451700,
                             "preparations":1,"completions":0,"ignored_completion_pairs":0,"actual_initial_lease":True})
        # The service logs the generic completion before the guarded ignore.
        # Only the exact immediately paired false-completion receipt qualifies.
        ignored=VALID[:6]+[PREFIX+"event=completion",
                            PREFIX+"event=completionIgnored position=300 duration=2452000"]+VALID[6:]
        self.assertEqual(cover.validate_lifecycle(ignored),dict(ok,ignored_completion_pairs=1))
        for invalid in (
            VALID[:6]+[PREFIX+"event=completion"]+VALID[6:],
            VALID[:6]+[PREFIX+"event=completionIgnored position=300 duration=2452000"]+VALID[6:],
            VALID[:6]+[PREFIX+"event=completion",PREFIX+"event=completionIgnored position=2451000 duration=2452000"]+VALID[6:],
            VALID[:6]+[PREFIX+"event=completion",PREFIX+"event=completionIgnored position=300 duration=2453000"]+VALID[6:],
            VALID[:6]+[PREFIX+"event=completion",PREFIX+"event=localOpen",
                       PREFIX+"event=completionIgnored position=300 duration=2452000"]+VALID[6:],
            VALID[:6]+[VALID[3],VALID[4]]+VALID[6:],
            VALID[:6]+[VALID[1]]+VALID[6:],
            VALID[:5]+VALID[6:],
            VALID[:2]+[VALID[5]]+VALID[2:5]+VALID[6:],
            [x.replace("position=300 remaining=2451700","position=60000 remaining=2392000") for x in VALID],
            [x.replace("remaining=2451700","remaining=2451000") for x in VALID],
            [x.replace("duration=2452000 position","duration=2451000 position") for x in VALID],
            [x.replace(" index=0 generation=5"," index=1 generation=5") for x in VALID],
            [x.replace(" native=2 song=3"," native=0 song=3") for x in VALID],
            [x.replace("schema=cover-lease-v2 ","") for x in VALID],
            [x.replace("schema=cover-lease-v2","schema=cover-lease-v1") for x in VALID],
            [x.replace("complete=true","complete=false") for x in VALID],
            [x.replace("malformed=0","malformed=1") for x in VALID],
            [x.replace("item=coverFixture","item=other") for x in VALID],
            VALID+[VALID[-1]],
            VALID[:6]+[PREFIX+"rejected=malformed-qa"]+VALID[6:],
            VALID[:6]+[PREFIX+"event=prepare unknown"]+VALID[6:],
            VALID[:6]+[PREFIX+"COVER_FIXTURE_LEASE unknown"]+VALID[6:],
        ):
            with self.assertRaises(ValueError):
                cover.validate_lifecycle(invalid)

    def test_sanitizer_preserves_only_new_fixed_lease_witness(self):
        def row(tag,message):
            return f"{STAMP} 100 101 I {tag}: {message}"
        raw=[
            row("AU-QA","COVER_FIXTURE_BEGIN mono=100"),
            row("audio-diag","playCurrent: cover motion offline fixture aid=9 cid=9 index=0/1"),
            row("audio-diag","prepareAndPlay local=true index=0/1 source=fixture-private"),
            row("audio-diag","onPrepared duration=2452000 local=true"),
            row("AU-QA","COVER_FIXTURE_LEASE mono=500 service=1 native=2 song=3 queue=4 index=0 generation=5 duration=2452000 position=300 remaining=2451700"),
            row("AU-QA","COVER_FIXTURE_END mono=600"),
        ]
        rows,complete=receipt.extract(raw)
        self.assertTrue(complete)
        self.assertIn(PREFIX+"COVER_FIXTURE_LEASE mono=500 service=1 native=2 song=3 queue=4 index=0 generation=5 duration=2452000 position=300 remaining=2451700",rows)
        self.assertNotIn("fixture-private","\n".join(rows))
        self.assertTrue(cover.validate_lifecycle(rows)["actual_initial_lease"])
        malformed=raw[:4]+[raw[4]+" unknown=1"]+raw[5:]
        rows,complete=receipt.extract(malformed)
        self.assertFalse(complete)
        with self.assertRaises(ValueError):
            cover.validate_lifecycle(rows)

    def test_source_bounds_pin_and_existing_gates(self):
        workflow=(REPO/".github/workflows/indexed-dash-compat.yml").read_text()
        self.assertRegex(workflow,r"(?ms)^  device:\n(?:(?!^  \w).)*?timeout-minutes:\s*38")
        runner=(HERE/"run-device.sh").read_text()
        self.assertIn('python3 -B "$script/cover_fixture.py" create "$priv/au.m4a" "$priv/au-cover-motion.m4a"',runner)
        self.assertIn('timeout -k 5s "${cover_timeout}s" adb shell am instrument',runner)
        self.assertIn('python3 -B "$script/cover_fixture.py" lifecycle "$out/au-round-animation-logcat.txt"',runner)
        self.assertEqual(runner.count("cover_fixture.py\" create"),1)
        self.assertIn('-c copy -movflags +faststart "$priv/au.m4a"',runner)
        java=(REPO/"app/src/androidTest/java/com/RobinNotBad/BiliClient/activity/music/AudioGainDeviceChecks.java").read_text()
        for name,value in (("MIN_DURATION",cover.MIN_DURATION_MS),("MAX_DURATION",cover.MAX_DURATION_MS),
                           ("MIN_REMAINING",cover.INITIAL_REMAINING_MS)):
            self.assertIn(f"COVER_{name}_MS={value}L",java)
        scope=java.split("private static void runCoverFixture(",1)[1].split("private static String selectedLyricText",1)[0]
        order=["IjkMediaPlayer expected=pinCoverFixture(inst,item)", "Object expectedItem=item;", "inst.startActivitySync",
               "verifyRoundCoverMotion(inst,player,prefs,ctx,expected)",
               'coverNativeClock(inst,expected,true,"round page closed",expectedItem,"round-closed")',
               "verifySquareCoverMotion(inst,prefs,ctx,expected,expectedItem)"]
        self.assertEqual([scope.index(s) for s in order],sorted(scope.index(s) for s in order))
        self.assertNotIn("expected=coverNative()",scope)
        self.assertNotIn("AudioPlayerService.getCurrentItem()",scope)
        self.assertIn("require(current==expected&&expected!=null",java)
        self.assertIn("require(after>before+150",java)
        self.assertIn("verifyCoverPixels(inst,player,expected)",java)
        self.assertIn("tapCoverTransport(inst,player,owner,expected,true",java)
        service=(REPO/"app/src/main/java/com/RobinNotBad/BiliClient/service/AudioPlayerService.java").read_text()
        complete=service.split("mp.setOnCompletionListener",1)[1]
        events=['diag("onCompletion");','posNow + 1500 < durationMs','，忽略（误报）','return;']
        start=complete.index(events[0])
        window=complete[start:]
        self.assertEqual([window.index(x) for x in events],sorted(window.index(x) for x in events))


if __name__ == "__main__":
    unittest.main()
