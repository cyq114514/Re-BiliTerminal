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
                    f"API21 native lastStep={phase} thread=gc signal=SIGSEGV libs=libart,other art=0-gc gcScope=0-collector"
                    + (" relpc4=UNKNOWN exactElf=UNKNOWN" if phase=="disabled-badge" else ""))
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


    def test_round_disabled_gc_uses_only_four_mapped_relative_pcs(self):
        from hiwear_native import STEPS
        steps = "".join("I/HiwearAutoStep( 1234): round "+s+"\n"
                        for s in STEPS[:STEPS.index("disabled-badge")+1])
        log = ("I/DEBUG   (   99): ")
        sig = "signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0xdeadbeef"
        rows = ["pid: 1234, tid: 1235, name: GCDaemon  >>> com.RobinNotBad.BiliClient.re.test <<<",
                sig, "backtrace:", "    #00 pc 00000100  /system/lib/libart.so"]
        rows += [f"    #0{i} pc 00000{i}10  /system/lib/libart.so (art::gc::collector::SyntheticSecret::Run()+5)"
                 for i in (1,2,3)]
        rows.append("    #04 pc 00000700  /system/lib/libc.so")
        raw = steps+"".join(log+x+"\n" for x in rows)
        envelope = RESULT.replace(b"SECRET", b"Segmentation fault")
        result = classify(envelope, SUITE, raw)
        self.assertTrue(result.endswith(" relpc4=00000100,00000110,00000210,00000310 exactElf=UNKNOWN"))
        self.assertIn("relpc4=UNKNOWN", classify(RESULT, SUITE, raw))
        self.assertEqual(result, classify(envelope.replace(b"\n", b"\r\n"), SUITE, raw))
        self.assertNotIn("deadbeef", result)
        self.assertNotIn("SyntheticSecret", result)
        # Compare with a second relative layout. Never infer a common runtime/ELF.
        self.assertIn("relpc4=000001f0,00000110,00000210,00000310",
                      classify(envelope, SUITE, raw.replace("00000100", "000001f0")))
        self.assertNotEqual(result, classify(envelope, SUITE, raw.replace("00000100", "000001f0")))
        regs = raw.replace(log+"backtrace:\n",log+"    eax 00000000  ebx 00000000\n"+log+"backtrace:\n")
        self.assertEqual(result, classify(envelope, SUITE, regs))
        for broken in (
                raw.replace(log+"backtrace:", log+"tid: 4321 name: foreign\n"+log+"backtrace:"),
                raw.replace(log+"backtrace:", log+"new debuggerd section\n"+log+"backtrace:"),
                raw+log+"pid=4321 tid=4322\n", raw+log+rows[4]+"\n",                raw.replace("#00 pc 00000100", "#00 pc 00000000"),
                raw.replace("00000100", "deadbeef"), raw.replace("00000100", "01000000"),
                raw.replace("00000100", "0x100"), raw.replace("00000100", "0000ABCD"),
                raw.replace("00000100", "010001100"), raw.replace("#01 pc", "#02 pc"),
                raw.replace("/system/lib/libart.so", "/other/libart.so", 1),
                raw.replace("/system/lib/libart.so", "<unknown>", 1),
                raw.replace(log+rows[2], "bad debug header\n"+log+rows[2]),
                raw.replace(log+rows[4], "unrelated line SECRET\n"+log+rows[4]),
                raw.replace(log+rows[4], "F/DEBUG (   88): "+rows[4]),
                raw+log+rows[3]+"\n", raw+log+rows[0]+"\n", raw+log+sig+"\n",
                raw.replace("tid: 1235", "tid: 1234"), raw.replace("pid: 1234,", "pid: 4321,"),
                raw.replace("GCDaemon", "HeapTaskDaemon"), raw.replace("code 1 (SEGV_MAPERR)", "code SECRET"),
                raw.replace("round disabled-badge\n", "round disabled-state\n"), raw[:-1],
                raw.replace(log+rows[-1]+"\n", ""), raw.replace(rows[-1], "    #06 pc 00000700  /system/lib/libc.so"),
                raw.replace("libart.so", "libart.so (BuildId: f00d)", 1),
                raw+"x"*1048577, raw.replace("SIGSEGV", "SIGABRT"),
                raw.replace("libart.so", "libart.so\x01", 1)):
            hint = classify(envelope, SUITE, broken) or ""
            self.assertNotRegex(hint, r"relpc4=[a-f0-9]")
            self.assertNotIn("SECRET", hint)
        # An absent fourth-frame delimiter cannot pass the device verdict.
        with self.assertRaises(ValueError):
            verify_result(RESULT, "21", SUITE, "180")
