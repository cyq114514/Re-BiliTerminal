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

    def test_reopen_stages_bound_to_ordered_same_process_crash(self):
        from hiwear_native import STEPS
        from pathlib import Path
        stages = ["reopen", "reopen-badge", "disable", "disabled-badge", "disabled-state",
                  "disabled-owner", "off-reported"]
        self.assertEqual(STEPS[-len(stages):], stages)
        source = next((Path(__file__).resolve().parents[2] / "app/src/androidTest").rglob(
            "HiwearLegacyAutomaticContract.java")).read_text(encoding="utf-8")
        position = 0
        for phase in stages:
            marker = f'step("{phase}");'
            self.assertEqual(source.count(marker), 1)
            position = source.index(marker, position)
        debug = LOG[LOG.index("I/DEBUG"):].replace("RenderThread", "GCDaemon").replace(
            "libhwui.so (SECRET)", "libart.so (art::gc::collector::SECRET)")
        steps = ""
        for phase in STEPS:
            steps += f"I/HiwearAutoStep( 1234): round {phase}\n"
            if phase in stages:
                self.assertEqual(classify(RESULT, SUITE, steps+debug),
                    f"API21 native lastStep={phase} thread=gc signal=SIGSEGV libs=libart,other art=0-gc gcScope=0-collector")
        for bad in (steps.replace("round disable\n", "round SECRET\n"),
                    steps.replace("1234): round disabled-owner", "1235): round disabled-owner"),
                    steps.replace("round disable\n", "round reopen\n"), steps+steps):
            self.assertIsNone(classify(RESULT, SUITE, bad+debug))
        nested = debug.replace("collector", "unknown.so (art::gc::collector")
        self.assertNotIn("gcScope=", classify(RESULT, SUITE, steps+nested))
        for scope in ("Heap", "accounting", "space", "collectorExtra", "SECRET"):
            hint = classify(RESULT, SUITE, steps+debug.replace("collector", scope))
            self.assertNotIn("SECRET", hint)
            self.assertEqual("gcScope=" in hint, scope in ("Heap", "accounting", "space"))
        with self.assertRaises(ValueError):
            verify_result(RESULT, "21", SUITE, "180")

    def test_menu_boundary_requires_exact_prefix_and_preserves_failure(self):
        from hiwear_native import STEPS
        start = STEPS.index("menu-collect")
        stages = ["menu-collect", "menu-gc-returned", "menu-prefs-start",
                  "menu-prefs-committed", "recommend-open"]
        self.assertEqual(STEPS[start:start+5], stages)
        debug = LOG[LOG.index("I/DEBUG"):]
        for shape in ("square", "round"):
            suite = "hiwear-auto-" + shape
            steps = [f"I/HiwearAutoStep( 1234): {shape} {s}\n" for s in STEPS[:start+5]]
            for i, phase in enumerate(stages):
                prefix = "".join(steps[:start+i+1])
                self.assertEqual(classify(RESULT, suite, prefix+debug),
                    f"API21 native lastStep={phase} thread=render signal=SIGSEGV libs=libhwui,other")
            for i in range(start+1, start+4):
                for replacement in ([], [steps[i]]*2, [steps[i].replace("1234", "1235")]):
                    bad = "".join(steps[:i]+replacement+steps[i+1:])
                    self.assertIsNone(classify(RESULT, suite, bad+debug))
            with self.assertRaises(ValueError):
                verify_result(RESULT, "21", suite, "180")

    def test_distinct_historical_and_natural_gc_red_receipts(self):
        """Synthetic stack fixture matching the observed old red categories, not a raw tombstone."""
        from hiwear_native import STEPS, NATURAL_STEPS
        from pathlib import Path
        source = next((Path(__file__).resolve().parents[2] / "app/src/androidTest").rglob(
            "HiwearLegacyAutomaticContract.java")).read_text(encoding="utf-8")
        self.assertNotIn("System.gc()", source)
        self.assertNotIn('step("menu-collect")', source)
        self.assertNotIn('step("menu-gc-returned")', source)
        pos = 0
        for phase in ("menu-frame-check", "menu-frames-released", "menu-prefs-start",
                      "menu-prefs-committed", "recommend-open"):
            self.assertEqual(source.count(f'step("{phase}");'), 1)
            pos = source.index(f'step("{phase}");', pos)
        # Only the observed collector categories are reconstructed; all PCs,
        # thread names and symbols here are deliberately synthetic values.
        debug = ('I/DEBUG   (   99): pid: 1234, tid: 1235, name: SyntheticWorker  '
                 '>>> com.RobinNotBad.BiliClient.re.test <<<\n'
                 'I/DEBUG   (   99): signal 11 (SIGSEGV), code 1 (SECRET)\n'
                 'I/DEBUG   (   99): backtrace:\n'
                 'I/DEBUG   (   99):     #00 pc 00000001  /system/lib/libart.so (SECRET)\n')
        debug += ''.join(f'I/DEBUG   (   99):     #0{i} pc 00000001  /system/lib/libart.so '
                         '(art::gc::collector::Synthetic)\n' for i in (1, 2, 3))
        def prefix(order, phase, shape):
            return ''.join(f"I/HiwearAutoStep( 1234): {shape} {s}\n"
                           for s in order[:order.index(phase)+1])
        suffix = (" thread=other signal=SIGSEGV libs=libart,libart,libart,libart"
                  " art=1-gc,2-gc,3-gc gcScope=1-collector,2-collector,3-collector")
        for shape in ("square", "round"):
            suite = "hiwear-auto-" + shape
            for order, phases in ((STEPS, ("menu-collect", "menu-gc-returned")),
                                  (NATURAL_STEPS, ("menu-frame-check", "menu-frames-released",
                                                   "menu-prefs-start", "recommend-feed"))):
                for phase in phases:
                    hint = classify(RESULT, suite, prefix(order, phase, shape)+debug)
                    self.assertEqual(hint, "API21 native lastStep="+phase+suffix)
                    self.assertNotIn("SECRET", hint)
                    with self.assertRaises(ValueError):
                        verify_result(RESULT, "21", suite, "180")
            new = prefix(NATURAL_STEPS, "recommend-open", shape)
            old = prefix(STEPS, "recommend-open", shape)
            for malformed in (new.replace("menu-frame-check", "menu-collect"),
                              old.replace("menu-gc-returned", "menu-frames-released"),
                              new.replace(f"{shape} menu-frames-released\n", f"{shape} menu-frame-check\n"),
                              new.replace(f"1234): {shape} menu-frames-released",
                                          f"1235): {shape} menu-frames-released"),
                              new.replace(f"I/HiwearAutoStep( 1234): {shape} menu-frame-check\n", "")):
                self.assertIsNone(classify(RESULT, suite, malformed+debug))
            self.assertIsNone(classify(RESULT.replace(b": 0", b": -1"), suite, new+debug))
