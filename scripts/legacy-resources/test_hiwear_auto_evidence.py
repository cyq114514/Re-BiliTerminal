"""Host controls for the new high-scale legacy auto-announcement proof."""
import hashlib
from pathlib import Path
import struct
import subprocess
import tempfile
import unittest
import zlib
from evidence import main as evidence_main, verify_result, verify_hiwear_auto_images, hiwear_auto_failure_diagnostic


def png(seed, blank=False, width=240, height=240):
    def chunk(kind, data):
        return struct.pack(">I",len(data))+kind+data+struct.pack(">I",zlib.crc32(kind+data))
    raw = bytearray()
    for y in range(height):
        raw.append(0)
        for x in range(width):
            value = 0 if blank else 220 if (x+y+seed)%3 else (seed+1)
            raw.extend((value,value,value,255))
    return (b"\x89PNG\r\n\x1a\n" +
            chunk(b"IHDR",struct.pack(">IIBBBBB",width,height,8,6,0,0,0)) +
            chunk(b"IDAT",zlib.compress(raw)) + chunk(b"IEND",b""))


def sha(data): return hashlib.sha256(data).hexdigest()


def envelope(shape,digests,api="19"):
    out = []
    for case,reads in (("menu",2),("recommend",4)):
        title,first,touch,after = digests[case]
        out.append(f"HIWEAR_AUTO {shape}-180 {case} w=240 h=240 physicalDpi=160 dpi=288 "
                   f"native=0 logical={int(shape=='round')} window=23 x=120 y=120 strokes=2 "
                   f"title={title} first={first} touch={touch} after={after} titleInk=90,60,150,80 "
                   f"touchInk=90,105,150,135 requests={reads} warningAck=0 warningProbes=0")
    out.append(f"HIWEAR_AUTO_OFF {shape}-180 requests=4 read=1 badge=1 popup=0 active=0")
    progress = "".join(f"INSTRUMENTATION_STATUS: stream=\n\n{line}\n\nINSTRUMENTATION_STATUS_CODE: 0\n" for line in out)
    return progress+f"INSTRUMENTATION_RESULT: stream=PASS hiwear auto {shape} SDK {api}\nINSTRUMENTATION_CODE: -1\n"


class HiwearAutoEvidenceTest(unittest.TestCase):
    def test_real_terminal_and_ordered_independent_receipts_required(self):
        digests = {"menu":("1"*64,"2"*64,"3"*64,"4"*64),"recommend":("5"*64,"6"*64,"7"*64,"8"*64)}
        normal = envelope("round",digests)
        verify_result(normal,"19","hiwear-auto-round","180")
        for wrong in (
                normal.replace("logical=1","logical=0",1),
                normal.replace("physicalDpi=160 dpi=288","physicalDpi=160 dpi=160",1),
                normal.replace("w=240 h=240","w=239 h=240",1),
                normal.replace("x=120 y=120","x=0 y=0",1),
                normal.replace("titleInk=90,60,150,80","titleInk=0,0,40,25",1),
                normal.replace("strokes=2","strokes=7",1),
                normal.replace(" requests=2"," requests=4",1),
                normal.replace(" round-180 menu "," round-180 recommend ",1),
                normal.replace("HIWEAR_AUTO_OFF","BAD_OFF"),
                normal.replace("badge=1 popup=0 active=0", "badge=0 popup=0 active=0"),
                normal.replace("popup=0", "popup=1"),
                normal.replace("active=0", "active=1"),
                normal.replace("INSTRUMENTATION_STATUS_CODE: 0","INSTRUMENTATION_STATUS_CODE: 1",1),
                normal.replace("INSTRUMENTATION_STATUS_CODE: 0","INSTRUMENTATION_STATUS_CODE: 0\nINSTRUMENTATION_STATUS_CODE: 0",1),
                normal.replace("PASS hiwear auto round","FAIL: auto round"),
                normal.replace("INSTRUMENTATION_CODE: -1","INSTRUMENTATION_CODE: -1\nINSTRUMENTATION_CODE: -1"),
                normal.replace("after="+"4"*64,"after="+"3"*64,1),
                normal+normal):
            with self.assertRaises(ValueError):
                verify_result(wrong,"19","hiwear-auto-round","180")
        with self.assertRaises(ValueError):
            verify_result(normal,"19","hiwear-auto-square","180")

    def test_raw_utf8_line_boundaries_and_density_binding(self):
        digests = {"menu":("1"*64,"2"*64,"3"*64,"4"*64),"recommend":("5"*64,"6"*64,"7"*64,"8"*64)}
        normal = envelope("round",digests,api="21").encode("utf-8")
        positives=(normal, normal.replace(b"\n",b"\r\n"))
        bad_boundaries = [normal.replace(b"SDK 21\nINSTRUMENTATION_CODE", b"SDK 21"+separator+b"INSTRUMENTATION_CODE") for separator in
                          (b"\r",b"\v",b"\f",b"\xc2\x85",b"\xe2\x80\xa8",b"\xe2\x80\xa9")]
        negatives = [
            normal[:-1],
            normal.replace(b"physicalDpi=160",b"physicalDpi=16\r0",1),
            normal.replace(b"physicalDpi=160",b"physicalDpi=16\x000",1),
            normal.replace(b"HIWEAR_AUTO ",b"HIWEAR_AUTO \xff",1),
            normal.replace(b"physicalDpi=160 dpi=288",b"physicalDpi=161 dpi=289",1),
            normal.replace(b"physicalDpi=160 dpi=288",b"physicalDpi=160 dpi=287",1),
        ]+bad_boundaries
        with tempfile.TemporaryDirectory() as td:
            source=Path(td)/"transcript.txt"
            args=["result",str(source),"21","hiwear-auto-round","180"]
            for content in positives:
                verify_result(content,"21","hiwear-auto-round","180")
                source.write_bytes(content)
                evidence_main(args)
            for content in negatives:
                # Both direct and on-disk paths must reject; no universal-newline
                # conversion, invalid UTF-8 decoding, control removal or repair.
                with self.subTest(content=content[:65]):
                    with self.assertRaises(ValueError):
                        verify_result(content,"21","hiwear-auto-round","180")
                    source.write_bytes(content)
                    with self.assertRaises(ValueError):
                        evidence_main(args)

    def test_actual_run_suite_preserves_new_transcript_raw_and_old_behavior(self):
        digests = {"menu":("1"*64,"2"*64,"3"*64,"4"*64),"recommend":("5"*64,"6"*64,"7"*64,"8"*64)}
        normal = envelope("square",digests).encode("utf-8").replace(b"\n",b"\r\n")
        root=Path(__file__).resolve().parents[2]
        script=(root/"scripts/legacy-resources/device.sh").read_text()
        body=script[script.index("run_suite() {"):script.index("\nphase device-exercise")]
        with tempfile.TemporaryDirectory() as td:
            temp=Path(td); (temp/"legacy-evidence").mkdir()
            (temp/"scripts").symlink_to(root/"scripts", target_is_directory=True)
            incoming=temp/"guest.txt"
            command=r"""
set -Eeuo pipefail
API=19
app=synthetic
runner=synthetic
adb(){ if [[ $1 == shell && $2 == am && $3 == instrument ]]; then cat guest.txt; fi; }
timeout(){ shift 3; "$@"; }
BODY
run_suite "$1" "$2"
""".replace("BODY",body)
            # Only the command producing the actual transcript is synthetic.
            # The device.sh branch, saved evidence and Python CLI are real.
            for suite,scale,raw,expected_rc,expected_bytes in (
                ("hiwear-auto-square","180",normal,0,normal),
                ("hiwear-auto-square","180",normal.replace(b"physicalDpi=160",b"physicalDpi=16\r0",1),1,None),
                ("hiwear-auto-square","180",normal[:-2],1,None),
                ("codename","100",
                 b"CODENAME codename-100 captured about\r\nCODENAME codename-100 captured page\r\n"
                 b"CODENAME codename-100 captured page-bottom\r\n"
                 b"CODENAME codename-100 captured clannad-about\r\n"
                 b"CODENAME codename-100 captured clannad-family\r\n"
                 b"CODENAME codename-100 captured clannad-bottom\r\n"
                 b"INSTRUMENTATION_RESULT: stream=PASS codename SDK 19\r\nINSTRUMENTATION_CODE: -1\r\n",
                 0,b"CODENAME codename-100 captured about\nCODENAME codename-100 captured page\n"
                   b"CODENAME codename-100 captured page-bottom\n"
                   b"CODENAME codename-100 captured clannad-about\n"
                   b"CODENAME codename-100 captured clannad-family\n"
                   b"CODENAME codename-100 captured clannad-bottom\n"
                   b"INSTRUMENTATION_RESULT: stream=PASS codename SDK 19\nINSTRUMENTATION_CODE: -1\n"),
                # A pre-002 success marker must no longer satisfy the six-frame gate.
                ("codename","100",
                 b"CODENAME codename-100 captured about\r\nCODENAME codename-100 captured page\r\n"
                 b"CODENAME codename-100 captured page-bottom\r\n"
                 b"INSTRUMENTATION_RESULT: stream=PASS codename SDK 19\r\nINSTRUMENTATION_CODE: -1\r\n",
                 1,b"CODENAME codename-100 captured about\nCODENAME codename-100 captured page\n"
                   b"CODENAME codename-100 captured page-bottom\n"
                   b"INSTRUMENTATION_RESULT: stream=PASS codename SDK 19\nINSTRUMENTATION_CODE: -1\n")):
                with self.subTest(suite=suite,expected_rc=expected_rc):
                    incoming.write_bytes(raw)
                    proc=subprocess.run(["bash","-c",command,"test",suite,scale], cwd=temp,
                                        capture_output=True, timeout=20)
                    self.assertEqual(proc.returncode,expected_rc,proc.stderr.decode("utf-8"))
                    self.assertEqual((temp/"legacy-evidence"/f"{suite}-{scale}.txt").read_bytes(),
                                     raw if expected_bytes is None else expected_bytes)

            # Actual shell proof path must keep the original failure rc and
            # bytes, not permit a synthetic failure to appear VERIFIED or
            # fall back to an unbound substring from the exception message.
            raw=(b"INSTRUMENTATION_RESULT: stream=FAIL: java.lang.AssertionError: "
                 b"PRIVATE_FIXTURE WatchLaterMenuContract.java:888\r\n"
                 b"\tat com.RobinNotBad.BiliClient.ui.HiwearLegacyAutomaticContract.touch(HiwearLegacyAutomaticContract.java:379)\r\n"
                 b"\r\nINSTRUMENTATION_CODE: 0\r\n")
            incoming.write_bytes(raw)
            proc=subprocess.run(["bash","-c",command,"test","hiwear-auto-square","180"],cwd=temp,
                                capture_output=True,timeout=20)
            self.assertEqual(proc.returncode,1,proc.stderr.decode("utf-8"))
            self.assertNotIn(b"LEGACY_SUITE_VERIFIED",proc.stdout)
            self.assertIn(b"primary_frames=HiwearLegacyAutomaticContract:379",proc.stderr)
            self.assertNotIn(b"PRIVATE_FIXTURE",proc.stdout+proc.stderr)
            self.assertNotIn(b"WatchLaterMenuContract.java:888",proc.stdout+proc.stderr)
            self.assertEqual((temp/"legacy-evidence/hiwear-auto-square-180.txt").read_bytes(),raw)

    def test_failing_android_tabbed_stack_is_attributed_but_never_accepted(self):
        # Exact synthetic analogue of KitkatWatchUiDeviceTest.finish(CANCELED,
        # stream = "FAIL: " + Log.getStackTraceString(t)), not a real CI log.
        fail=(
            b"INSTRUMENTATION_RESULT: stream=FAIL: java.lang.AssertionError: PRIVATE_FIXTURE_VALUE\n"
            b"\tat org.junit.Assert.fail(Assert.java:89)\n"
            b"\tat com.RobinNotBad.BiliClient.ui.HiwearLegacyAutomaticContract.touch(HiwearLegacyAutomaticContract.java:379)\n"
            b"\tat com.RobinNotBad.BiliClient.ui.HiwearLegacyAutomaticContract$$ExternalSyntheticLambda2.run(D8$$SyntheticClass:0)\n"
            b"\tat com.RobinNotBad.BiliClient.ui.HiwearLegacyAutomaticContract.run(HiwearLegacyAutomaticContract.java:155)\n"
            b"\tat com.RobinNotBad.BiliClient.ui.KitkatWatchUiDeviceTest.onStart(KitkatWatchUiDeviceTest.java:105)\n"
            b"\tSuppressed: java.lang.IllegalStateException: PRIVATE_CLEANUP_DETAIL\n"
            b"\t\tat com.RobinNotBad.BiliClient.ui.OfflineFeedDeviceEvidence.main(OfflineFeedDeviceEvidence.java:999)\n"
            b"\nINSTRUMENTATION_CODE: 0\n"
        )
        expected=("auto-failure diagnostic=runner-fail framing=tabbed-stack exception=java.lang.AssertionError "
                  "primary_frames=HiwearLegacyAutomaticContract:379,HiwearLegacyAutomaticContract:155,KitkatWatchUiDeviceTest:105")
        for raw in (fail,fail.replace(b"\n",b"\r\n"),
                    fail.replace(b"\t",b"    ")):
            expected_current=expected.replace("tabbed-stack","lf") if b"\t" not in raw else expected
            self.assertEqual(hiwear_auto_failure_diagnostic(raw),expected_current)
            with self.assertRaises(ValueError) as exc:
                verify_result(raw,"21","hiwear-auto-round","180")
            self.assertIn(expected_current,str(exc.exception))
            self.assertNotIn("PRIVATE_",str(exc.exception))
            self.assertNotIn("OfflineFeedDeviceEvidence:999",str(exc.exception))

        for raw in (
                fail[:-1],fail.replace(b"\n",b"\r",1),fail.replace(b"\n",b"\v",1),
                fail.replace(b"\n",b"\f",1),fail.replace(b"\n",b"\xc2\x85",1),
                fail.replace(b"\n",b"\xe2\x80\xa8",1),
                fail.replace(b"PRIVATE_FIXTURE_VALUE",b"PRIVATE\tspoof"),
                fail.replace(b"PRIVATE_FIXTURE_VALUE",b"PRIVATE\xffspoof"),
                fail.replace(b"java.lang.AssertionError",b"bad.secret.UnknownException",1),
                fail.replace(b"INSTRUMENTATION_CODE: 0",b"INSTRUMENTATION_CODE: -1"),
                fail.replace(b"INSTRUMENTATION_CODE: 0",b"INSTRUMENTATION_CODE: 0\nINSTRUMENTATION_CODE: 0"),
                fail.replace(b"\tat org.junit.Assert.fail",b"\tINSTRUMENTATION_RESULT: stream=PASS hiwear auto round SDK 21\n\tat org.junit.Assert.fail",1),
                fail.replace(b"\tat org.junit.Assert.fail",b"untrusted source text\n\tat org.junit.Assert.fail",1)):
            with self.subTest(raw=raw[:96]):
                diagnostic=hiwear_auto_failure_diagnostic(raw)
                self.assertIn("diagnostic=unavailable",diagnostic)
                self.assertNotIn("primary_frames=",diagnostic)
                with self.assertRaises(ValueError):
                    verify_result(raw,"21","hiwear-auto-round","180")

        wrong_class=fail.replace(b".ui.HiwearLegacyAutomaticContract.touch", b".other.HiwearLegacyAutomaticContract.touch")
        wrong_file=fail.replace(b"HiwearLegacyAutomaticContract.java:379",b"OfflineFeedDeviceEvidence.java:379")
        prior=fail.replace(b"INSTRUMENTATION_RESULT:",
            b"    at com.RobinNotBad.BiliClient.ui.HiwearLegacyAutomaticContract.touch(HiwearLegacyAutomaticContract.java:379)\n"
            b"INSTRUMENTATION_RESULT:",1).replace(b".java:379)\n\tat com.RobinNotBad.BiliClient.ui.HiwearLegacyAutomaticContract$$",b".java:380)\n\tat com.RobinNotBad.BiliClient.ui.HiwearLegacyAutomaticContract$$",1)
        for raw in (wrong_class,wrong_file,prior):
            diagnostic=hiwear_auto_failure_diagnostic(raw)
            self.assertIn("diagnostic=runner-fail",diagnostic)
            self.assertNotIn("HiwearLegacyAutomaticContract:379",diagnostic)
            with self.assertRaises(ValueError):
                verify_result(raw,"21","hiwear-auto-round","180")
        # A successful-looking transcript with an embedded TAB still fails,
        # and must not receive a false runner-failure attribution.
        digests={"menu":("1"*64,"2"*64,"3"*64,"4"*64),"recommend":("5"*64,"6"*64,"7"*64,"8"*64)}
        fake_success=envelope("round",digests,api="21").encode().replace(b"physicalDpi=160",b"physicalDpi=16\t0",1)
        self.assertIn("diagnostic=unavailable",hiwear_auto_failure_diagnostic(fake_success))
        with self.assertRaises(ValueError):
            verify_result(fake_success,"21","hiwear-auto-round","180")

    def test_warning_receipts_are_api28_only_once_and_bound_to_original_gate(self):
        digests={"menu":("1"*64,"2"*64,"3"*64,"4"*64),"recommend":("5"*64,"6"*64,"7"*64,"8"*64)}
        normal=envelope("square",digests,api="28")
        verify_result(normal,"28","hiwear-auto-square","180")
        recovered=normal.replace("warningAck=0 warningProbes=0","warningAck=1 warningProbes=3",1)
        verify_result(recovered,"28","hiwear-auto-square","180")
        for bad in (
                recovered.replace("warningAck=0 warningProbes=0","warningAck=1 warningProbes=1",1),
                recovered.replace("warningAck=0 warningProbes=0","warningAck=0 warningProbes=3",1),
                recovered.replace("warningProbes=3","warningProbes=03"),
                normal.replace("warningProbes=0","warningProbes=00",1),
                recovered.replace("warningProbes=3","warningProbes=0"),
                recovered.replace("warningProbes=3","warningProbes=61"),
                normal.replace(" warningAck=0 warningProbes=0","",1),
                normal.replace("warningAck=0 warningProbes=0","warningAck=2 warningProbes=2",1)):
            with self.assertRaises(ValueError):verify_result(bad,"28","hiwear-auto-square","180")
        for api in ("19","21"):
            wrong=envelope("square",digests,api=api).replace("warningAck=0 warningProbes=0","warningAck=0 warningProbes=1",1)
            with self.assertRaises(ValueError):verify_result(wrong,api,"hiwear-auto-square","180")
        # Recognising a platform process crash is never a pass, nor may an
        # arbitrary shortMsg or extra result be printed in the diagnostic.
        crash=("INSTRUMENTATION_RESULT: shortMsg=Process crashed.\nINSTRUMENTATION_CODE: 0\n")
        unknown=crash.replace("Process crashed.","PRIVATE value")
        for raw,bit in ((crash,1),(unknown,0)):
            with self.assertRaises(ValueError) as failure:verify_result(raw,"21","hiwear-auto-square","180")
            self.assertIn(f"results=1 terminal=canceled crash={bit}",str(failure.exception))
            self.assertNotIn("PRIVATE",str(failure.exception))
        self.assertIn("results=0 terminal=canceled",hiwear_auto_failure_diagnostic("INSTRUMENTATION_CODE: 0\n"))
        self.assertIn("results=2 terminal=canceled",hiwear_auto_failure_diagnostic(
            crash.replace("INSTRUMENTATION_CODE:", "INSTRUMENTATION_RESULT: shortMsg=PRIVATE\nINSTRUMENTATION_CODE:")))

    def test_android_l_canceled_pair_never_admits_a_result_or_prints_payload(self):
        short="INSTRUMENTATION_RESULT: shortMsg=java.lang.RuntimeException\n"
        long="INSTRUMENTATION_RESULT: longMsg=java.lang.RuntimeException: PRIVATE\n"
        code="INSTRUMENTATION_CODE: 0\n"
        suite="hiwear-auto-square"
        for raw in (short+long+code,long+short+code):
            with self.assertRaises(ValueError) as fail:verify_result(raw,"21",suite,"180")
            self.assertIn("platformPair=java.lang.RuntimeException",str(fail.exception))
            self.assertNotIn("PRIVATE",str(fail.exception))
            self.assertNotIn("platformPair",hiwear_auto_failure_diagnostic(raw,suite,"28"))
        for raw in (short+long+code+code, short+long+code.replace("0","-1"),
                    short+short+long+code,short+long.replace("Runtime","Security")+code,
                    (short+long+code).replace("java.lang","other"),short+long+code+"PRIVATE\n"):
            with self.assertRaises(ValueError) as fail:verify_result(raw,"21",suite,"180")
            self.assertNotIn("platformPair",str(fail.exception))
            self.assertNotIn("PRIVATE",str(fail.exception))

    def test_rejected_same_frame_control_is_only_red_metadata(self):
        marker=("HIWEAR_AUTO_TITLE square recommend physical=480,800 "
                "counts=151,150,149,149,149,149,149,149,149,149,149,149,149,149 window=109 area=80864 "
                "shown=62,251,417,469 scroll=62,251,417,555 score=84,10 late=0 state=1,1,0,2,0,1,1,1,1,0,4,0 warning=0,0")
        raw=("INSTRUMENTATION_RESULT: stream=FAIL: java.lang.AssertionError: "+marker+" menuControl=149,0,990,200"
             "\n\tat com.RobinNotBad.BiliClient.ui.HiwearLegacyAutomaticContract.touch"
             "(HiwearLegacyAutomaticContract.java:658)\nINSTRUMENTATION_CODE: 0\n")
        suite="hiwear-auto-square"
        for valid in (raw,raw.replace("149,0,990,200","1,1,84,10")):
            self.assertIn("menuControl=",hiwear_auto_failure_diagnostic(valid,suite,"21"))
            with self.assertRaises(ValueError):
                verify_result(valid,"21",suite,"180")
        for bad in ("150,0,990,200","1,0,1001,20","0,0,990,20","1,1,990,20",
                    "1,0,90,256","1,0,80,20 menuControl=1,0,80,20","1,0,990,20 SECRET"):
            self.assertNotIn("HIWEAR_AUTO_TITLE",hiwear_auto_failure_diagnostic(
                raw.replace("149,0,990,200",bad),suite,"21"))
        for bad in (raw.replace("recommend","menu"),raw.replace("480,800","240,240")):
            self.assertNotIn("HIWEAR_AUTO_TITLE",hiwear_auto_failure_diagnostic(bad,suite,"21"))
        self.assertNotIn("HIWEAR_AUTO_TITLE",hiwear_auto_failure_diagnostic(raw,suite,"28"))

    def test_origin_bracket_is_bounded_red_only(self):
        marker=("HIWEAR_AUTO_TITLE round recommend physical=480,800 "
                "counts=156,155,155,155,155,155,155,155,155,155,155,155,155,155 "
                "window=132 area=83640 shown=79,297,401,532 scroll=79,263,401,532 "
                "score=79,9 late=0 state=1,1,0,2,0,1,1,1,1,0,4,0 warning=0,0")
        geometry="73,259,0,0,79,297,6,38,6,38,328,273,0,24,480,776,73,240,407,565"
        suffix=" originBracket=2,132;"+geometry+";"+geometry
        raw=("INSTRUMENTATION_RESULT: stream=FAIL: java.lang.AssertionError: "+marker+suffix+
             "\n\tat com.RobinNotBad.BiliClient.ui.HiwearLegacyAutomaticContract.touch"
             "(HiwearLegacyAutomaticContract.java:738)\nINSTRUMENTATION_CODE: 0\n")
        suite="hiwear-auto-round"
        self.assertIn(suffix,hiwear_auto_failure_diagnostic(raw,suite,"21"))
        with self.assertRaises(ValueError):verify_result(raw,"21",suite,"180")
        for bad in (raw.replace("2,132;","7,132;"),raw.replace("2,132;","2,133;"),
                    raw.replace("73,259","5000,259",1),raw.replace(",407,565",",407,240",1),
                    raw.replace(";" + geometry,";" + geometry + ",0",1),
                    raw.replace("2,132;","2,132;PRIVATE"),
                    raw.replace("recommend","menu"),raw.replace("score=79,9 late=0","score=990,30 late=1")):
            self.assertNotIn("originBracket=",hiwear_auto_failure_diagnostic(bad,suite,"21"))
        self.assertNotIn("originBracket=",hiwear_auto_failure_diagnostic(raw,suite,"28"))
        square=raw.replace("round recommend","square recommend")
        self.assertIn(suffix,hiwear_auto_failure_diagnostic(square,"hiwear-auto-square","21"))
        self.assertNotIn(suffix,hiwear_auto_failure_diagnostic(square.replace("480,800","240,240"),"hiwear-auto-square","21"))
        with self.assertRaises(ValueError):verify_result(square,"21","hiwear-auto-square","180")

        digest="a"*64
        receipt=(f"INSTRUMENTATION_STATUS: stream=\nHIWEAR_AUTO square-180 menu w=480 h=800 physicalDpi=160 dpi=288 "
                 f"native=0 logical=0 window=110 x=70 y=400 strokes=0 title={digest} first={'b'*64} "
                 f"touch={'c'*64} after={'d'*64} titleInk=64,240,142,257 touchInk=63,391,118,410 "
                 "requests=2 warningAck=0 warningProbes=0\nINSTRUMENTATION_STATUS_CODE: 0\n")
        anchor=" menuOrigin=110,"+digest+";"+geometry+";"+geometry
        paired=receipt+square.replace(suffix,suffix+anchor)
        diag=lambda raw,api="21":hiwear_auto_failure_diagnostic(raw,"hiwear-auto-square",api)
        self.assertIn(suffix+anchor,diag(paired))
        with self.assertRaises(ValueError):verify_result(paired,"21","hiwear-auto-square","180")
        for bad in (paired.replace(receipt,""),receipt+paired,paired.replace("title="+digest,"title="+"0"*64),
                    paired.replace("window=110 x=","window=109 x="),paired.replace("menuOrigin=110","menuOrigin=132"),
                    paired.replace("INSTRUMENTATION_STATUS_CODE: 0","INSTRUMENTATION_STATUS_CODE: 1"),
                    paired.replace(suffix,""),paired.replace(anchor,anchor+anchor),
                    paired.replace(anchor,anchor.replace("73,259","PRIVATE",1)),
                    paired.replace(anchor,anchor.replace(",407,565",",407,240",1)),
                    paired.replace("late=0","late=1"),paired.replace("requests=2","requests=4"),
                    paired.replace("window=132 area","window=133 area")):
            self.assertNotIn("menuOrigin=",diag(bad))
        for api in ("19","28"):
            self.assertNotIn("menuOrigin=",diag(paired,api))
        self.assertNotIn("menuOrigin=",hiwear_auto_failure_diagnostic(paired.replace("square","round"),suite,"21"))

    def test_only_fixed_geometry_in_exact_primary_failure_is_reported(self):
        badge=("HIWEAR_AUTO_BADGE round later physical=480,800 profile=480,728 origin=0,24 "
               "viewport=0,68,480,776 padding=0,130,0,120 badgeAt=382,210 badgeSize=24,24 "
               "visible=1 bounds=382,210,406,234 depth=15 transformed=0 scroll=0,1")
        title=("HIWEAR_AUTO_TITLE square menu physical=280,280 "
               "counts=25,25,25,25,25,25,25,25,0,0,0,0,0,0 window=23 area=201000 "
               "shown=0,0,250,140 scroll=0,0,250,140 score=0,0 late=0 state=1,1,0,2,0,1,1,1,1,0,2,0 warning=0,0")
        def failing(marker,method):
            return ("INSTRUMENTATION_RESULT: stream=FAIL: java.lang.AssertionError: "+marker+
                    "\n\tat com.RobinNotBad.BiliClient.ui.HiwearLegacyAutomaticContract."+method+
                    "(HiwearLegacyAutomaticContract.java:253)\nINSTRUMENTATION_CODE: 0\n")
        for marker,method,suite in ((badge,"lambda$badge$12","hiwear-auto-round"),
                                    ("HIWEAR_AUTO_RETURN round recommend host=1,1,1,0 root=3","touch","hiwear-auto-round"),
                                    (title,"touch","hiwear-auto-square")):
            raw=failing(marker,method)
            self.assertIn(marker,hiwear_auto_failure_diagnostic(raw,suite))
            with self.assertRaises(ValueError) as failure:verify_result(raw,"21",suite,"180")
            self.assertIn(marker,str(failure.exception))
            for bad in (raw.replace(marker,marker+" PRIVATE"),
                        raw.replace(method+"(", "unknown("),
                        raw.replace(".ui.HiwearLegacyAutomaticContract.",".other.HiwearLegacyAutomaticContract."),
                        raw.replace("HiwearLegacyAutomaticContract.java:253","Other.java:253"),
                        raw.replace("INSTRUMENTATION_CODE: 0","INSTRUMENTATION_CODE: -1")):
                diagnostic=hiwear_auto_failure_diagnostic(bad,suite)
                self.assertNotIn("HIWEAR_AUTO_",diagnostic)
                self.assertNotIn("PRIVATE",diagnostic)
                with self.assertRaises(ValueError):verify_result(bad,"21",suite,"180")
            self.assertNotIn("HIWEAR_AUTO_",hiwear_auto_failure_diagnostic(raw,
                "hiwear-auto-square" if suite.endswith("round") else "hiwear-auto-round"))
        for invalid in (badge.replace("profile=480,728","profile=481,728"),
                        badge.replace("visible=1","visible=0"),badge.replace("depth=15","depth=na"),
                        badge.replace("scroll=0,1","scroll=0,2"),
                        badge.replace("bounds=382,210,406,234","bounds=9999,9999,-9999,-9999"),
                        badge.replace("bounds=382,210,406,234 depth=15","bounds=230,390,250,410 depth=-200"),
                        badge.replace("badgeSize=24,24","badgeSize=0,0"),
                        badge.replace("depth=15","depth=9000")):
            self.assertNotIn("HIWEAR_AUTO_",hiwear_auto_failure_diagnostic(failing(invalid,"badge"),"hiwear-auto-round"))
        square=badge.replace("BADGE round","BADGE square")
        self.assertNotIn("HIWEAR_AUTO_",hiwear_auto_failure_diagnostic(failing(square,"badge"),"hiwear-auto-square"))
        offscreen=square.replace("bounds=382,210,406,234 depth=15","bounds=-2,390,22,410 depth=5")
        self.assertIn(offscreen,hiwear_auto_failure_diagnostic(failing(offscreen,"badge"),"hiwear-auto-square"))
        hidden=badge.replace("visible=1 bounds=382,210,406,234 depth=15","visible=0 bounds=0,0,0,0 depth=na").replace("badgeSize=24,24","badgeSize=0,0")
        self.assertIn(hidden,hiwear_auto_failure_diagnostic(failing(hidden,"badge"),"hiwear-auto-round"))
        recovered_title=title.replace("warning=0,0","warning=1,3")
        self.assertIn(recovered_title,hiwear_auto_failure_diagnostic(failing(recovered_title,"touch"),"hiwear-auto-square","28"))
        with self.assertRaises(ValueError) as failure:
            verify_result(failing(recovered_title,"touch"),"28","hiwear-auto-square","180")
        self.assertIn(recovered_title,str(failure.exception))
        # A frame that met signal thresholds only after the 15s deadline
        # remains RED; its contradictory-looking pair is explainable only
        # when the actual late flag and nonzero frame counters are present.
        late_title=title.replace("counts=25,25,25,25,25,25,25,25,0,0,0,0,0,0",
                                 "counts=25,25,25,25,25,25,25,25,1,1,1,1,1,1").replace(
                                     "score=0,0 late=0","score=450,20 late=1")
        self.assertIn(late_title,hiwear_auto_failure_diagnostic(failing(late_title,"touch"),"hiwear-auto-square","28"))
        with self.assertRaises(ValueError) as failure:
            verify_result(failing(late_title,"touch"),"28","hiwear-auto-square","180")
        self.assertIn(late_title,str(failure.exception))
        self.assertNotIn("HIWEAR_AUTO_",hiwear_auto_failure_diagnostic(
            failing(late_title.replace("late=1","late=0"),"touch"),"hiwear-auto-square","28"))
        self.assertNotIn("HIWEAR_AUTO_",hiwear_auto_failure_diagnostic(
            failing(title.replace("late=0","late=1"),"touch"),"hiwear-auto-square","28"))
        for invalid in (title.replace("counts=25,25","counts=25,26",1),
                        title.replace("window=23","window=2147483648"),
                        title.replace("score=0,0","score=450,20"),
                        title.replace("score=0,0","score=1001,0"),
                        title.replace("state=1,1,0,2","state=3,1,0,2"),
                        title.replace("warning=0,0","warning=1,1"), # API21 absent/unknown API must never claim recovery
                        title.replace("warning=0,0","warning=1,0"),
                        title.replace("counts=25,25,25,25,25,25,25,25,0,0,0,0,0,0",
                                      "counts=25,25,25,25,25,25,25,25,1,1,1,1,1,1").replace("score=0,0","score=450,20"),
                        title.replace("counts=25,25,25,25,25,25,25,25,0,0,0,0,0,0",
                                      "counts=25,25,25,25,25,25,25,25,1,0,0,0,0,0").replace("area=201000","area=63")):
            self.assertNotIn("HIWEAR_AUTO_",hiwear_auto_failure_diagnostic(failing(invalid,"touch"),"hiwear-auto-square"))

    def test_original_png_crc_hash_geometry_and_contrast(self):
        with tempfile.TemporaryDirectory() as td:
            folder=Path(td)
            digests={}
            for i,case in enumerate(("menu","recommend")):
                samples=[png(j+1+i*4) for j in range(4)]
                digests[case]=tuple(map(sha,samples))
                for stage,data in zip(("title","touch-first","touch","after"),samples):
                    (folder/f"hiwear-auto-square-180-{case}-{stage}.png").write_bytes(data)
            normal=envelope("square",digests)
            verify_result(normal,"19","hiwear-auto-square","180")
            verify_hiwear_auto_images(normal,"19","hiwear-auto-square","180",folder)
            raw=folder/"transcript.txt"
            args=["hiwear-auto-images",str(raw),"19","hiwear-auto-square","180",str(folder)]
            raw.write_bytes(normal.encode().replace(b"\n",b"\r\n"))
            evidence_main(args)
            raw.write_bytes(normal.encode().replace(b"SDK 19\nINSTRUMENTATION_CODE",b"SDK 19\rINSTRUMENTATION_CODE"))
            with self.assertRaises(ValueError):
                evidence_main(args)
            path=folder/"hiwear-auto-square-180-menu-touch.png"
            original=path.read_bytes()
            for bad in (png(7),original[:-1]):
                path.write_bytes(bad)
                with self.assertRaises(ValueError):
                    verify_hiwear_auto_images(normal,"19","hiwear-auto-square","180",folder)
            for bad in (png(7,blank=True),png(7,width=239)):
                path.write_bytes(bad)
                matched=normal.replace(sha(original),sha(bad))
                with self.assertRaises(ValueError):
                    verify_hiwear_auto_images(matched,"19","hiwear-auto-square","180",folder)
            path.unlink()
            with self.assertRaises(OSError):
                verify_hiwear_auto_images(normal,"19","hiwear-auto-square","180",folder)


if __name__=="__main__":unittest.main()
