import unittest

from unittest.mock import patch
import subprocess
from hiwear_native import classify, collect
from evidence import verify_result

RESULT = (b"INSTRUMENTATION_RESULT: shortMsg=Native crash\n"
          b"INSTRUMENTATION_RESULT: longMsg=Native crash: SECRET\nINSTRUMENTATION_CODE: 0\n")
LOG = """I/HiwearAutoStep( 1234): round observer
I/HiwearAutoStep( 1234): round menu-open
I/DEBUG   (   99): pid: 1234, tid: 1235, name: RenderThread  >>> com.RobinNotBad.BiliClient.re.test <<<
I/DEBUG   (   99): signal 11 (SIGSEGV), code 1 (SECRET), fault addr 12345678
I/DEBUG   (   99): backtrace:
I/DEBUG   (   99):     #00 pc 00123456  /system/lib/libhwui.so (SECRET)
I/DEBUG   (   99):     #01 pc 00123456  /private/libhwui.so (SECRET)
"""
SUITE = "hiwear-auto-round"


class NativeDiagnostic(unittest.TestCase):
    def test_same_pid_only_fixed_categories(self):
        self.assertEqual(classify(RESULT, SUITE, LOG),
                         "API21 native lastStep=menu-open thread=render signal=SIGSEGV libs=libhwui,other")
        art = LOG.replace("RenderThread", "DefaultDispatch").replace("libhwui.so (SECRET)", "libart.so (art::gc::SECRET)")
        self.assertEqual(classify(RESULT, SUITE, art),
                         "API21 native lastStep=menu-open thread=dispatcher signal=SIGSEGV libs=libart,other art=0-gc")
        for malformed in (art.replace("(art::","(wrong (art::"),art.replace("(art::","extra (art::"),
                          art.replace("signal 11","backtrace:\nI/DEBUG   (   99): signal 11")):
            hint=classify(RESULT,SUITE,malformed)
            self.assertNotIn("art=",hint)
            self.assertNotIn("SECRET",hint)
        with self.assertRaises(ValueError):
            verify_result(RESULT, "21", SUITE, "180")
        for raw in (LOG.replace("pid: 1234","pid: 1235"), LOG.replace(".test ", ".other "),
                    LOG.replace("SIGSEGV","SECRET"), LOG.replace("99): signal","98): signal"),
                    LOG + LOG[LOG.index("I/DEBUG"):]):
            self.assertEqual(classify(RESULT, SUITE, raw),"API21 native lastStep=menu-open")

    def test_no_unbound_or_replayed_diagnostic(self):
        for failure in (subprocess.TimeoutExpired("adb", 5, output=LOG.encode()),
                        subprocess.CalledProcessError(1, "adb", output=LOG.encode())):
            with patch("hiwear_native.subprocess.check_output", side_effect=failure):
                self.assertIsNone(collect(RESULT, SUITE))
        for raw in (LOG.rstrip(),LOG+"I/HiwearAutoStep( 1234): round menu-title\n", LOG+LOG,LOG.replace("observer","reopen"),LOG.replace("round","square"),
                    LOG.replace("1234): round menu","1235): round menu"),LOG+"x"*1048576):
            self.assertIsNone(classify(RESULT, SUITE, raw))
        for result in (RESULT+RESULT,RESULT.replace(b": 0",b": -1"),RESULT.replace(b"Native crash",b"other")):
            self.assertIsNone(classify(result, SUITE, LOG))
