"""Actual failure-only screenshot CLI and original-terminal behavior regressions."""
import base64
import hashlib
from pathlib import Path
import struct
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest
import zlib

SCRIPT=Path(__file__).with_name("focus_failure_evidence.py")

def png(width=240,height=240,pixel=255):
    def chunk(tag,data):
        return struct.pack(">I",len(data))+tag+data+struct.pack(">I",zlib.crc32(tag+data)&0xffffffff)
    return (b"\x89PNG\r\n\x1a\n"+chunk(b"IHDR",struct.pack(">IIBBBBB",width,height,8,0,0,0,0))
            +chunk(b"IDAT",zlib.compress((b"\0"+bytes([pixel])*width)*height))+chunk(b"IEND",b""))


def receipt(kind,data=None):
    digest=hashlib.sha256(png() if data is None else data).hexdigest()
    prefix="MYSPACE_FOCUS_WITNESS" if kind=="myspace" else (
        "FAIL: java.lang.AssertionError: target window never focused id=2131297256 AU_FOCUS_WITNESS")
    sdk="19" if kind=="myspace" else "28"
    typ="-1" if kind=="myspace" else "1"
    actual="-1" if kind=="myspace" else "8"
    actual_bounds="0,0,0,0" if kind=="myspace" else "0,0,240,240"
    yes=("currentInstanceResumed","activityFocus","decorFocus","targetFocus","attached","targetAttached",
         "shown","targetShown","sameRoot","sameTarget","registryPresent","registrySamePackage",
         "registryFresh","registryVisible","afterExactOwner")
    line=(prefix+" sdk="+sdk+" failureAgeMs=4501 activityIdentity=11 decorIdentity=12 targetIdentity=13"
            +" tokenIdentity=22 childTokenIdentity=22 targetId=2131297256 localWindowId=8 targetWindowId=8"
            +" localBounds=0,0,240,240 registryWindowId=8 registryType="+typ+" registryActive=true registryFocused=true"
            +" registryActualWindowId="+actual+" registryNodeBounds=0,0,240,240 registryActualBounds="+actual_bounds
            +" "+" ".join(k+"=true" for k in yes)
            +" finishing=false destroyed=false pngSha256="+digest+" diagnosticMs=30 capture=OWNED_FAILURE_DIAGNOSTIC\n")
    if kind=="myspace":
        line+="FAIL java.lang.AssertionError: offline retry/banner/focus did not settle after 4501 ms; lastRetry=true lastClickable=true lastFocus=false lastBanner=false\n"
    return line


class FocusFailureTest(unittest.TestCase):
    def run_cli(self,kind,trace,data=None,repeat=False):
        with TemporaryDirectory() as tmp:
            d=Path(tmp);p=d/"trace.txt";p.write_text(trace);out=d/"diagnostic.png"
            args=[sys.executable,"-B",str(SCRIPT),"check" if data is None else "copy",kind,str(p)]
            if data is not None:args.append(str(out))
            r=subprocess.run(args,input=data,capture_output=True)
            if repeat:
                first=out.read_bytes()
                again=subprocess.run(args,input=data,capture_output=True)
                self.assertNotEqual(again.returncode,0)
                self.assertEqual(out.read_bytes(),first)
            return r.returncode,out.read_bytes() if out.exists() else None

    def test_actual_cli_accepts_exact_owner_and_complete_pixels_only(self):
        for kind in ("myspace","au"):
            valid=receipt(kind)
            self.assertEqual(self.run_cli(kind,valid),(0,None))
            data=png()
            self.assertEqual(self.run_cli(kind,valid,base64.b64encode(data),repeat=True),(0,data))
            for invalid in (b"bad",base64.b64encode(data[:-12]),base64.b64encode(png(239,240)),base64.b64encode(png(pixel=17)),
                            base64.b64encode(data[:30]+bytes([data[30]^1])+data[31:])):
                code,image=self.run_cli(kind,valid,invalid)
                self.assertNotEqual(code,0)
                self.assertIsNone(image)

    def test_wrong_window_stale_marker_and_unowned_diagnostic_never_copied(self):
        for kind in ("myspace","au"):
            good=receipt(kind)
            variants=(good+good,good.replace("registryWindowId=8","registryWindowId=9"),
                      good.replace("childTokenIdentity=22","childTokenIdentity=23"),
                      good.replace("currentInstanceResumed=true","currentInstanceResumed=false"),
                      good.replace("registrySamePackage=true","registrySamePackage=false"),
                      good.replace("targetFocus=true","targetFocus=false"),
                      good.replace("afterExactOwner=true","afterExactOwner=false"),
                      good.replace("capture=OWNED_FAILURE_DIAGNOSTIC","capture=NOT_OWNED"),
                      good.replace("targetAttached=true","targetAttached=true targetAttached=true"),
                      "AU_FOCUS_WITNESS capture=OWNED_FAILURE_DIAGNOSTIC",
                      "MYSPACE_FOCUS_WITNESS capture=OWNED_FAILURE_DIAGNOSTIC")
            for trace in variants:
                with self.subTest(kind=kind,trace=trace):
                    code,image=self.run_cli(kind,trace,base64.b64encode(png()))
                    self.assertNotEqual(code,0);self.assertIsNone(image)

    def test_undefined_actual_or_geometry_mismatch_cannot_claim_failure_frame(self):
        for kind in ("myspace","au"):
            good=receipt(kind)
            undefined=good
            for field in ("localWindowId","targetWindowId","registryWindowId","registryActualWindowId"):
                undefined=undefined.replace(field+"=8",field+"=2147483647")
            variants=[undefined,good.replace("localBounds=0,0,240,240","localBounds=0,0,120,120"),
                      good.replace("registryNodeBounds=0,0,240,240","registryNodeBounds=0,0,241,240"),
                      good.replace("registryNodeBounds=0,0,240,240","registryNodeBounds=0,0,0,0"),
                      good.replace("pngSha256=","pngSha256="+"a"*64+" pngSha256="),
                      good.replace("pngSha256=","pngSha256=z"),
                      good+"PASS "+("myspace API19 scale=100" if kind=="myspace" else "AU-ANIMATION api=28")+"\n"]
            if kind=="au":
                variants.extend((good.replace("registryActualWindowId=8","registryActualWindowId=9"),
                                 good.replace("registryActualWindowId=8","registryActualWindowId=2147483647"),
                                 good.replace("registryActualBounds=0,0,240,240","registryActualBounds=1,0,241,240"),
                                 good.replace("registryActive=true","registryActive=false"),
                                 good.replace("registryFocused=true","registryFocused=false"),
                                 good.replace("id=2131297256 AU_","id=2131297257 AU_")))
            else:
                variants.extend((good.splitlines()[0]+"\n",good.replace("after 4501 ms","after 4502 ms"),
                                 good.replace("FAIL java.lang.AssertionError:","FAIL java.lang.IllegalStateException:")))
            for trace in variants:
                with self.subTest(kind=kind,trace=trace):
                    self.assertNotEqual(self.run_cli(kind,trace)[0],0)
                    code,image=self.run_cli(kind,trace,base64.b64encode(png()))
                    self.assertNotEqual(code,0);self.assertIsNone(image)

    def test_post_failure_capture_does_not_replace_actual_fixture_verdict(self):
        root=Path(__file__).resolve().parents[2]
        myspace=(root/"scripts/ui/myspace-kitkat.sh").read_text()
        indexed=(root/"scripts/dash-core-qa/run-device.sh").read_text()
        self.assertIn("if (( rc != 0 )); then exit \"$rc\"; fi\n        exit 1",myspace)
        self.assertIn("au_failed=1\n            # The exact failed control",indexed)
        helper=(root/"app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/FailureWindowWitness.java").read_text()
        self.assertIn("before.same(after)&&next!=null&&next.owns(after)&&next.id==observed.id",helper)
        self.assertNotIn("performClick(",helper)
        self.assertNotIn("sendPointerSync(",helper)


if __name__=="__main__":
    unittest.main()
