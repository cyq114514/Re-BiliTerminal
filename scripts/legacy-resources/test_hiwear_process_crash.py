import hashlib
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from evidence import verify_result
from hiwear_native import STEPS
from hiwear_process_crash import bare_crash, binding, capture, classify

SUITE="hiwear-auto-round"
RESULT=(b"INSTRUMENTATION_STATUS: stream=\r\nHIWEAR_AUTO synthetic-menu\r\n"
        b"\r\nINSTRUMENTATION_STATUS_CODE: 0\r\n"
        b"INSTRUMENTATION_RESULT: shortMsg=Process crashed.\r\nINSTRUMENTATION_CODE: 0\r\n")
STAGE="menu-retire"
PREFIX="".join("I/HiwearAutoStep( 1234): round "+s+"\n" for s in STEPS[:STEPS.index(STAGE)+1])
NATIVE=PREFIX+"""I/DEBUG   (   99): pid: 1234, tid: 1235, name: GCDaemon  >>> com.RobinNotBad.BiliClient.re.test <<<
I/DEBUG   (   99): signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr deadbeef
I/DEBUG   (   99): backtrace:
I/DEBUG   (   99):     #00 pc 00123456  /system/lib/libart.so (SECRET)
"""
JAVA=PREFIX+"""E/AndroidRuntime( 1234): FATAL EXCEPTION: main
E/AndroidRuntime( 1234): Process: com.RobinNotBad.BiliClient.re.test, PID: 1234
E/AndroidRuntime( 1234): SECRET exception details
"""


class CrashEvidence(unittest.TestCase):
    def test_bare_envelope_is_red_and_not_native(self):
        self.assertTrue(bare_crash(RESULT,SUITE))
        with self.assertRaises(ValueError):
            verify_result(RESULT,"21",SUITE,"180")
        for raw in (RESULT[:-2],RESULT+RESULT,RESULT.replace(b"CODE: 0\r\n",b"CODE: -1\r\n"),
                    RESULT.replace(b"Process crashed.",b"Native crash"),RESULT+b"payload\n",
                    RESULT.replace(b"Process crashed.",b"Process crashed. SECRET")):
            self.assertFalse(bare_crash(raw,SUITE))

    def test_only_owned_complete_phase_and_native_or_java(self):
        for raw,kind in ((NATIVE,"NATIVE_SIGNAL"),(JAVA,"JAVA_FATAL")):
            out=classify(raw,SUITE)
            self.assertEqual(out["observation"],kind)
            self.assertEqual(out["phase"],STAGE)
            self.assertEqual(out["app_pid"],1234)
            self.assertNotIn("SECRET",json.dumps(out))
            self.assertNotIn("deadbeef",json.dumps(out))
            self.assertNotIn("00123456",json.dumps(out))
        self.assertEqual(classify(NATIVE,SUITE)["libs"],["libart"])
        self.assertEqual(classify(NATIVE,SUITE)["thread"],"gc")
        for raw in (NATIVE+JAVA[len(PREFIX):],NATIVE.replace("pid: 1234,","pid: 5678,"),
                    NATIVE.replace("99): signal","98): signal"),NATIVE.replace("SIGSEGV","invented"),
                    JAVA.replace("PID: 1234","PID: 5678"),JAVA.replace("re.test,","other,"),
                    JAVA.replace("E/AndroidRuntime( 1234): FATAL","E/AndroidRuntime( 5678): FATAL"),
                    NATIVE+PREFIX,NATIVE[:-1],NATIVE.replace("round menu-open","round duplicate marker"),
                    NATIVE.replace("round menu-open","round SECRET phase")):
            self.assertEqual(classify(raw,SUITE)["observation"],"UNKNOWN")

    def test_exact_handoff_binding_and_no_write_on_replayed_guest(self):
        with tempfile.TemporaryDirectory() as td:
            d=Path(td)
            path=d/(SUITE+"-180.txt")
            path.write_bytes(RESULT)
            subject=dict(repo="cyq114514/Re-BiliTerminal",run="12345678901",attempt="1",pr=342,
                         merge="a"*40,tree="b"*40,head="c"*40,base="d"*40,apks={})
            raw=json.dumps(subject,sort_keys=True).encode()
            (d/"subject.json").write_bytes(raw)
            digest=hashlib.sha256(raw).hexdigest()
            handoff=dict(subject,subject_sha256=digest,producer_attempt="1",device_attempt="2")
            (d/"handoff.json").write_text(json.dumps(handoff))
            preflight=dict(serial="emulator-5554",expected_api="21",observed_api="21",
                           sha=subject["merge"],run=subject["run"],run_attempt="2",
                           preflight="READY_FOR_FENCE",phase="complete",rc=0,preflight_only=True)
            (d/"emulator-preflight-emulator-5554-attempt1.json").write_text(json.dumps(preflight))
            (d/"isolation.txt").write_text("Verified clean offline emulator (emulator-5554); loopback fixture port: 0\n")
            env=dict(GITHUB_ACTIONS="true",RUNNER_ENVIRONMENT="github-hosted",API="21",
                     ANDROID_SERIAL="emulator-5554",GITHUB_REPOSITORY=subject["repo"],
                     GITHUB_RUN_ID=subject["run"],GITHUB_RUN_ATTEMPT="2",GITHUB_SHA=subject["merge"],
                     PAIR_SUBJECT_SHA256=digest)
            self.assertEqual(binding(d,env)["attempt"],"2")
            for key in ("GITHUB_RUN_ID","GITHUB_RUN_ATTEMPT","GITHUB_SHA","PAIR_SUBJECT_SHA256","ANDROID_SERIAL","API"):
                with self.assertRaises(ValueError):
                    binding(d,dict(env,**{key:"other"}))
            target=d/(SUITE+"-180-process-crash.json")
            with patch("hiwear_process_crash.qemu_identity",return_value={"pid":1,"start_ticks":100}), \
                 patch("hiwear_process_crash.guest_identity",side_effect=["x","y"]), \
                 patch("hiwear_process_crash.logcat",return_value=NATIVE.encode()):
                with self.assertRaises(ValueError):
                    capture(path,SUITE,"1",env)
                self.assertFalse(target.exists())
            with patch("hiwear_process_crash.qemu_identity",return_value={"pid":1,"start_ticks":100}), \
                 patch("hiwear_process_crash.guest_identity",return_value="a"*64), \
                 patch("hiwear_process_crash.logcat",return_value=NATIVE.encode()):
                capture(path,SUITE,"1",env)
                out=json.loads(target.read_bytes())
                self.assertEqual(out["transcript_sha256"],hashlib.sha256(RESULT).hexdigest())
                self.assertEqual(out["run"],subject["run"])
                self.assertFalse(out["merge_authorized"])
                self.assertTrue(out["diagnostic_only"])
                self.assertEqual(out["observation"],"NATIVE_SIGNAL")
                self.assertNotIn("SECRET",target.read_text())
                with self.assertRaises(FileExistsError):
                    capture(path,SUITE,"1",env)


if __name__ == "__main__":
    unittest.main()
