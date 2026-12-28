"""Host-only negative tests for the exact Watch Later standard artifact gate."""
import hashlib
import importlib.util
import random
import re
import struct
import sys
import tempfile
import unittest
import zlib
from pathlib import Path

UI = Path(__file__).resolve().parent
# evidence.py now imports wear_ime once both legacy suites share it; put its
# directory on the path before verify-watch-later-standard loads evidence.py
# (this test is run directly from scripts/ui by unittest discover).
sys.path.insert(0, str(UI.parent / "legacy-resources"))
SPEC = importlib.util.spec_from_file_location("verify_watch_later_standard", UI / "verify-watch-later-standard.py")
VERIFY = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(VERIFY)
# The Legacy suite's independently constructed literal receipt ordering is
# reused with *real* AndroidJUnitRunner form boundaries, not a fake terminal.
import test_evidence as legacy_cases

DEVICE = {"device_id": "square-watch", "api": "30", "sdk": "30", "round": "0",
          "wm_size": "Physical size: 360x360"}


def png_bytes():
    def chunk(tag, payload):
        return struct.pack(">I",len(payload))+tag+payload+struct.pack(">I",zlib.crc32(tag+payload))
    rand = random.Random(183)
    raw = b"".join(b"\0"+bytes(rand.randrange(256) for _ in range(360)) for _ in range(360))
    return (b"\x89PNG\r\n\x1a\n"+chunk(b"IHDR",struct.pack(">IIBBBBB",360,360,8,0,0,0,0))
            +chunk(b"IDAT",zlib.compress(raw))+chunk(b"IEND",b""))


def method_block(name, index, code):
    return (f"INSTRUMENTATION_STATUS: class={VERIFY.CLASS}\n"
            f"INSTRUMENTATION_STATUS: current={index}\n"
            "INSTRUMENTATION_STATUS: id=AndroidJUnitRunner\n"
            "INSTRUMENTATION_STATUS: numtests=62\n"
            f"INSTRUMENTATION_STATUS: stream={' .' if code == 0 else ''}\n"
            f"INSTRUMENTATION_STATUS: test={name}\n"
            f"INSTRUMENTATION_STATUS_CODE: {code}\n")


def fixture(digest, shape="square"):
    # Unrelated old status2 is present before, between and after Watch Later;
    # the companion must not make new requirements of any other test.
    other = "INSTRUMENTATION_STATUS: stream=\nOTHER_STATUS real\n\nINSTRUMENTATION_STATUS_CODE: 2\n"
    text = other
    for index, name in enumerate(VERIFY.METHODS, 17):
        mode, scales = VERIFY.METHODS[name]
        text += method_block(name,index,1)
        for scale in scales:
            raw = legacy_cases.LegacyEvidence.watch_transcript(mode,shape,scale,"19",digest)
            text += raw.split("INSTRUMENTATION_RESULT:",1)[0].replace(" 240x240 "," 360x360 ")
        text += method_block(name,index,0)+other
    return text+"INSTRUMENTATION_RESULT: stream=\nOK (62 tests)\nINSTRUMENTATION_CODE: -1\n"


class WatchLaterStandard(unittest.TestCase):
    def setUp(self):
        self.png=png_bytes()
        self.digest=hashlib.sha256(self.png).hexdigest()
        self.transcript=fixture(self.digest)
        self.temp=tempfile.TemporaryDirectory()
        self.folder=Path(self.temp.name)
        # Literal raw receipt names, each full synthetic PNG independently
        # written for the host verification exercise (not device evidence).
        self.names=set(re.findall(r"WATCH_LATER_FRAME (watch-later-[a-z0-9-]+) 360x360 ",self.transcript))
        for stem in self.names:
            (self.folder/(stem+".png")).write_bytes(self.png)

    def tearDown(self):
        self.temp.cleanup()

    def test_actual_private_retrieval_validates_both_card_witnesses_at_all_scales(self):
        from unittest.mock import patch
        names = {f"watch-later-square-{scale}-options-{end}-card.png"
                 for end in ("first", "last") for scale in ("100", "150", "180")}
        for name in names:
            (self.folder / name).unlink()
        with patch.object(VERIFY.subprocess, "run") as adb:
            adb.return_value.stdout = self.png
            adb.return_value.returncode = 0
            fetch = lambda name: VERIFY.retrieve(VERIFY.PKG, name)
            result = VERIFY.verify_standard(DEVICE, self.transcript, self.folder, fetch)
            self.assertEqual(result["png_count"], len(self.names))
            self.assertCountEqual([call.args[0] for call in adb.call_args_list],
                    [["adb", "exec-out", "run-as", VERIFY.PKG, "cat", "files/watch-later-menu/" + name]
                     for name in names])
            for suffix in ("removal-first-card", "options-second-card", "options-last-card-first"):
                with self.assertRaises(ValueError):
                    fetch("watch-later-square-180-" + suffix + ".png")
            self.assertEqual(adb.call_count, len(names))

    def test_exact_six_groups_and_all_original_pngs(self):
        result=VERIFY.verify_standard(DEVICE,self.transcript,self.folder)
        self.assertEqual(result["status"],"PASS")
        self.assertEqual(len(result["groups"]),6)
        self.assertEqual(result["png_count"],len(self.names))
        self.assertEqual({g["scale"] for g in result["groups"]},{"100","150","180"})
        # Exact multiline status2 layout observed in previous real AndroidJUnitRunner transcripts.
        multiline=self.transcript.replace("INSTRUMENTATION_STATUS: stream=WATCH_LATER_","INSTRUMENTATION_STATUS: stream=\nWATCH_LATER_")
        self.assertEqual(VERIFY.verify_standard(DEVICE,multiline,self.folder)["status"],"PASS")
        # Exact multiline class heading, completion dot and final time/count
        # format seen in an actual previous AndroidJUnitRunner transcript.
        name=next(iter(VERIFY.METHODS))
        start=method_block(name,17,1)
        end=method_block(name,17,0)
        historical=(self.transcript
            .replace(start,start.replace("stream=\n","stream=\n"+VERIFY.CLASS+":\n"),1)
            .replace(end,end.replace("stream= .\n","stream=\n.\n"),1)
            .replace("INSTRUMENTATION_RESULT: stream=\nOK","INSTRUMENTATION_RESULT: stream=\n\nTime: 794.307\n\nOK"))
        self.assertEqual(VERIFY.verify_standard(DEVICE,historical,self.folder)["status"],"PASS")

    def test_runner_elapsed_time_grouping(self):
        # Round watch API 30 reported this elapsed time after 89 tests.
        def timed(value):
            return self.transcript.replace("OK (62 tests)", "Time: "+value+"\n\nOK (62 tests)")

        self.assertEqual(VERIFY.verify_standard(DEVICE,timed("1,146.824"),self.folder)["status"],"PASS")
        for invalid in ("1,14.824", "1,146,82", "1,,146", "1,146.824 FAILED", "1,146\nTime: 1"):
            with self.subTest(value=invalid), self.assertRaises(ValueError):
                VERIFY.terminal_subject(timed(invalid))

    def test_missing_retrieval_or_bad_present_png_never_passes(self):
        name=sorted(self.names)[0]+".png"
        path=self.folder/name
        path.unlink()
        with self.assertRaises(FileNotFoundError):VERIFY.verify_standard(DEVICE,self.transcript,self.folder)
        fetched=[]
        def exact_fetch(filename):
            fetched.append(filename)
            self.assertEqual(filename,name)
            return self.png
        self.assertEqual(VERIFY.verify_standard(DEVICE,self.transcript,self.folder,exact_fetch)["status"],"PASS")
        self.assertEqual(fetched,[name])
        self.assertEqual(path.read_bytes(),self.png)
        # Bad present bytes are retained as failure evidence, not overwritten by another fetch.
        path.write_bytes(self.png[:-1])
        with self.assertRaises(ValueError):VERIFY.verify_standard(DEVICE,self.transcript,self.folder,exact_fetch)
        self.assertEqual(fetched,[name])
        path.unlink()
        with self.assertRaises(ValueError):VERIFY.verify_standard(DEVICE,self.transcript,self.folder,lambda _: self.png[:-2])
        self.assertFalse(path.exists())
        path.write_bytes(self.png)
        with self.assertRaises(ValueError):
            VERIFY.verify_standard(DEVICE,self.transcript.replace(self.digest,"b"*64,1),self.folder)
        (self.folder/"watch-later-square-100-options-unexpected.png").write_bytes(self.png)
        with self.assertRaises(ValueError):VERIFY.verify_standard(DEVICE,self.transcript,self.folder)

    def test_raw_status_count_owner_shape_and_false_green(self):
        text=self.transcript
        actual_frame=re.search(r"INSTRUMENTATION_STATUS: stream=WATCH_LATER_FRAME [^\n]+\n\nINSTRUMENTATION_STATUS_CODE: 2\n",text).group()
        method=next(iter(VERIFY.METHODS))
        start=method_block(method,17,1)
        end=method_block(method,17,0)
        invalid=[
            text.replace(actual_frame,"",1),
            text.replace(actual_frame,actual_frame*2,1),
            actual_frame+text,
            text.replace(start,"",1),
            text.replace(end,end.replace("STATUS_CODE: 0","STATUS_CODE: -2"),1),
            text.replace(end,end.replace("current=17","current=18"),1),
            text.replace(start,start.replace("class="+VERIFY.CLASS,"class=Other"),1),
            text.replace(start,start.replace("test="+method,"test=otherTest"),1),
            text.replace(start,start+end,1),
            text.replace(start,start+"INSTRUMENTATION_STATUS_CODE: 0\n",1),
            text.replace(start,start+"INSTRUMENTATION_STATUS: stream=Unknown\nINSTRUMENTATION_STATUS_CODE: 2\n",1),
            text.replace("watch-later-square-180-options","watch-later-round-180-options",1),
            text.replace("watch-later-square-180-options","watch-later-square-150-options",1),
            text.replace(" 360x360 "," 361x360 ",1),
            text.replace("WATCH_LATER_CROWN","WATCH_LATER_UNKNOWN",1),
        ]
        for i,bad in enumerate(invalid):
            self.assertNotEqual(bad,text,i)
            with self.subTest(case=i), self.assertRaises(ValueError):
                VERIFY.verify_standard(DEVICE,bad,self.folder)
        with self.assertRaises(ValueError):
            VERIFY.verify_standard(dict(DEVICE,round="1"),text,self.folder)
        with self.assertRaises(ValueError):
            VERIFY.verify_standard(dict(DEVICE,wm_size="Physical size: 361x360"),text,self.folder)

    def test_contradictory_metadata_or_runner_terminal_rejected_with_valid_frames(self):
        text=self.transcript
        method=next(iter(VERIFY.METHODS))
        start,end = method_block(method,17,1),method_block(method,17,0)
        def add_field(block, field):
            return block.replace("INSTRUMENTATION_STATUS_CODE:", "INSTRUMENTATION_STATUS: "+field+"\nINSTRUMENTATION_STATUS_CODE:")
        def rewrite(block, field):
            return text.replace(block,add_field(block,field),1)
        # Independent V3 review reproduced the first seven false green
        # cases with all original PNGs unchanged. Cover additional malformed
        # and missing envelopes and misleading success counts, too.
        bad = {
            "lowercase error on success": rewrite(end,"error=an actual failure"),
            "shortMsg on success": rewrite(end,"shortMsg=Process crashed"),
            "stack on start": rewrite(start,"stack=java.lang.AssertionError"),
            "duplicate stream": rewrite(end,"stream=."),
            "terminal code zero": text.replace("INSTRUMENTATION_CODE: -1","INSTRUMENTATION_CODE: 0"),
            "duplicate terminal": text+"INSTRUMENTATION_CODE: -1\n",
            "terminal shortMsg": text.replace("INSTRUMENTATION_CODE:", "INSTRUMENTATION_RESULT: shortMsg=Process crashed\nINSTRUMENTATION_CODE:"),
            "terminal error": text.replace("INSTRUMENTATION_CODE:", "INSTRUMENTATION_RESULT: error=failed\nINSTRUMENTATION_CODE:"),
            "terminal extra stream": text.replace("INSTRUMENTATION_CODE:", "INSTRUMENTATION_RESULT: stream=OK (62 tests)\nINSTRUMENTATION_CODE:"),
            "missing result": text.replace("INSTRUMENTATION_RESULT: stream=\n",""),
            "missing terminal": text.replace("INSTRUMENTATION_CODE: -1\n",""),
            "early result": "INSTRUMENTATION_RESULT: stream=\n"+text,
            "after terminal": text+"unowned trailing output\n",
            "after summary": text.replace("INSTRUMENTATION_CODE:", "orphan before terminal\nINSTRUMENTATION_CODE:"),
            "orphan before result": text.replace("INSTRUMENTATION_RESULT:", "INSTRUMENTATION_STATUS: stream=orphan\nINSTRUMENTATION_RESULT:"),
            "wrong test count": text.replace("OK (62 tests)","OK (63 tests)"),
            "failed terminal summary": text.replace("OK (62 tests)","FAILURES!!!\nTests run: 62, Failures: 1"),
            "explicit failure field": rewrite(end,"failure=expected true"),
            "explicit abort field": rewrite(start,"aborted=true"),
            "missing stream success": text.replace(end,end.replace("INSTRUMENTATION_STATUS: stream= .\n",""),1),
            "stream error completion": text.replace(end,end.replace("stream= .","stream=Error: failed"),1),
            "non-stream continuation": text.replace(start,start.replace("current=17\n","current=17\nnot stream metadata\n"),1),
            "malformed method duplicate": text.replace(end,end+end.replace("test="+method,"test= "+method),1),
        }
        for label,raw in bad.items():
            self.assertNotEqual(raw,text,label)
            with self.subTest(case=label), self.assertRaises(ValueError):
                VERIFY.verify_standard(DEVICE,raw,self.folder)
        self.assertEqual(VERIFY.verify_standard(DEVICE,text,self.folder)["status"],"PASS")

    def test_red_partial_only_preserves_named_original_diagnostics(self):
        name="watch-later-square-180-options-failure.png"
        raw=(f"INSTRUMENTATION_STATUS: stream=WATCH_LATER_FRAME {name[:-4]} 360x360 {self.digest} diagnostic\n"
             "INSTRUMENTATION_STATUS_CODE: 2\n")
        bad=raw.replace("-failure ","-unknown ")
        retrieved=[]
        def fetch(filename):
            retrieved.append(filename)
            return self.png
        stored=VERIFY.partial_diagnostics(DEVICE,raw+bad,self.folder,fetch)
        self.assertEqual(stored,[name]); self.assertEqual(retrieved,[name])
        with self.assertRaises(ValueError):VERIFY.verify_standard(DEVICE,raw+bad,self.folder,fetch)


class WatchLaterLegacyViewportSource(unittest.TestCase):
    """API19 source regression only; actual KitKat touches still require Android CI."""

    @staticmethod
    def check_viewport(source):
        method = source.split("private Rect paddedViewport(View view){", 1)[1].split(
            "private boolean scrollPathOwned", 1)[0]
        # Only the AndroidX override is allowed. Framework ViewGroup's accessor
        # appeared in API21, and either test scroll-container branch must retain
        # the actual padded viewport rather than quietly fall back to global rect.
        code = re.sub(r"//[^\n]*", "", method)
        calls = re.findall(r"\(\((\w+)\)view\)\.getClipToPadding\(\)", code)
        if calls != ["RecyclerView"] or len(re.findall(r"\.\s*getClipToPadding\s*\(",code)) != 1:
            raise AssertionError("API19 unsafe or missing RecyclerView clip getter")
        if (":view instanceof ScrollView||view instanceof HorizontalScrollView;" not in method
                or "if(clipPadding)" not in method
                or "if(!clip.intersect(inner))clip.setEmpty();" not in method):
            raise AssertionError("actual scroll viewport padding intersection missing")

    def test_legacy_padded_viewport_api_source_guard_and_negatives(self):
        file = UI.parent.parent / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/WatchLaterMenuContract.java"
        source = file.read_text(encoding="utf-8")
        self.check_viewport(source)
        for bad in (source.replace("((RecyclerView)view).getClipToPadding()", "((ViewGroup)view).getClipToPadding()"),
                    source.replace(":view instanceof ScrollView||view instanceof HorizontalScrollView;", ":false;"),
                    source.replace("if(!clip.intersect(inner))clip.setEmpty();", "clip = visible(view);")):
            self.assertNotEqual(bad, source)
            with self.assertRaises(AssertionError):
                self.check_viewport(bad)


class WatchLaterFilterAndConfirmationSource(unittest.TestCase):
    """Exact compatibility/fixture guard; the actual Android behaviors still require device CI."""

    @staticmethod
    def check_filter(source):
        code=re.sub(r"//[^\n]*","",source)
        if "strip.setFillViewport(false);" not in code or "strip.setFillViewport(true);" in code:
            raise AssertionError("KitKat narrow-overflow filter lost its natural width")
        if not all(x in code for x in ("if(!best.overflow)", "lp.weight=best.overflow?0:1;",
                                      "band.betterThan(best,xy[1])", "gestureRadius")):
            raise AssertionError("filter safe measured no-overflow vs overflow policy missing")

    @staticmethod
    def check_confirmation(source):
        method=source.split("private void tapConfirmation(View owner,String label)",1)[1].split(
            "private void awaitConfirmation(",1)[0]
        if (method.count("pointer(down,MotionEvent.ACTION_DOWN")!=1
                or method.count("pointer(down,MotionEvent.ACTION_UP")!=1
                or "previous.same(before)" not in method or "before.same(after)" not in method
                or "stable.same(fresh)" not in method or "belongsTo(expected,topmostAt(owner,x,y))" not in method
                or "before.pixels.score(frame)" not in method):
            raise AssertionError("destructive confirmation must prove real stable same target before one gesture")

    def test_filter_native_width_and_confirmation_single_touch_guards(self):
        root=UI.parent.parent
        filter_source=(root/"app/src/main/java/com/RobinNotBad/BiliClient/activity/user/WatchLaterPageFit.java").read_text(encoding="utf-8")
        fixture=(root/"app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/WatchLaterMenuContract.java").read_text(encoding="utf-8")
        self.check_filter(filter_source)
        self.check_confirmation(fixture)
        for invalid in (filter_source.replace("strip.setFillViewport(false);","strip.setFillViewport(true);"),
                        filter_source.replace("if(!best.overflow)","if(false)"),
                        filter_source.replace("lp.weight=best.overflow?0:1;","lp.weight=0;")):
            with self.assertRaises(AssertionError):self.check_filter(invalid)
        for invalid in (fixture.replace("previous.same(before)","true"),
                        fixture.replace("stable.same(fresh)","true"),
                        fixture.replace("belongsTo(expected,topmostAt(owner,x,y))","true"),
                        fixture.replace("pointer(down,MotionEvent.ACTION_DOWN,x,y);pending=true;",
                                        "pointer(down,MotionEvent.ACTION_DOWN,x,y);pointer(down,MotionEvent.ACTION_DOWN,x,y);pending=true;")):
            with self.assertRaises(AssertionError):self.check_confirmation(invalid)


if __name__=="__main__":
    unittest.main()
