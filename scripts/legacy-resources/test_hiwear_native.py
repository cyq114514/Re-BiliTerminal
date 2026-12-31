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

    def test_active_api21_fixture_has_exact_historical_sequence(self):
        # This branch retains the historical Java fixture. Bind its exact
        # checkpoints and existing explicit GC boundary without changing it.
        from pathlib import Path
        source = next((Path(__file__).resolve().parents[2] / "app/src/androidTest").rglob(
            "HiwearLegacyAutomaticContract.java")).read_text(encoding="utf-8")
        self.assertEqual(source.count("System.gc()"), 1)
        self.assertNotIn('step("menu-frame-check")', source)
        self.assertNotIn('step("menu-frames-released")', source)
        positions = []
        for phase in ("menu-retire", "menu-collect", "menu-gc-returned", "menu-prefs-start",
                      "menu-prefs-committed", "recommend-open"):
            marker = f'step("{phase}");'
            self.assertEqual(source.count(marker), 1)
            positions.append(source.index(marker))
        self.assertEqual(positions, sorted(positions))
        boundary = source[positions[0]:positions[-1]]
        self.assertRegex(boundary, r'if\(Build\.VERSION\.SDK_INT==21\)\{[^}]*'
                         r'step\("menu-collect"\);\s*System\.gc\(\);\s*'
                         r'step\("menu-gc-returned"\);\s*step\("menu-prefs-start"\);\s*\}')
        self.assertRegex(boundary, r'step\("menu-prefs-start"\);\s*\}\s*'
                         r'assertTrue\(p\.edit\(\)\.remove\(OK\)\.commit\(\)\);\s*'
                         r'if\(Build\.VERSION\.SDK_INT==21\)step\("menu-prefs-committed"\);')

    def test_distinct_historical_and_natural_gc_red_receipts(self):
        """Synthetic stack fixture matching the observed old red categories, not a raw tombstone."""
        from hiwear_native import STEPS, NATURAL_STEPS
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


class CollectorPrefix(unittest.TestCase):
    # Android 5 debuggerd sends HEADER and BACKTRACE to logcat, not STACK or MAPS.
    trace = LOG.split("signal 11")[0] + """signal 11 (SIGSEGV), code 1 (SEGV_MAPERR), fault addr 0xdeadbeef
I/DEBUG   (   99): backtrace:
I/DEBUG   (   99):     #00 pc 00123456  /system/lib/libart.so
I/DEBUG   (   99):     #01 pc 00123456  /system/lib/libart.so (art::gc::collector::MarkSweep::ScanObject(art::mirror::Object*)+26)
I/DEBUG   (   99):     #02 pc 00123456  /system/lib/libart.so (art::gc::collector::MarkSweep::ProcessMarkStack(bool)+78)
I/DEBUG   (   99):     #03 pc 00123456  /system/lib/libart.so (art::gc::collector::MarkSweep::MarkingPhase()+10)
"""
    old = ("API21 native lastStep=menu-open thread=render signal=SIGSEGV libs=libart,libart,libart,libart"
           " art=1-gc,2-gc,3-gc gcScope=1-collector,2-collector,3-collector")

    def test_same_old_summary_distinct_fault_and_operation(self):
        for code, method, expected in (
                ("1 (SEGV_MAPERR)", "MarkingPhase", "unmapped gcSites=1-ms-scan,2-ms-stack,3-ms-mark"),
                ("2 (SEGV_ACCERR)", "ReclaimPhase", "protection gcSites=1-ms-scan,2-ms-stack,3-ms-reclaim")):
            raw = self.trace.replace("1 (SEGV_MAPERR)", code).replace("MarkingPhase", method)
            with patch("hiwear_native.subprocess.check_output", return_value=raw.encode()) as read:
                self.assertEqual(collect(RESULT, SUITE), self.old + " fault=" + expected)
                read.assert_called_once()
                self.assertEqual(read.call_args.args[0][-5:], ["brief","-s","HiwearAutoStep:I","DEBUG:I","*:S"])
            with self.assertRaises(ValueError):
                verify_result(RESULT, "21", SUITE, "180")

    def test_only_exact_symbols_and_numeric_code_pairs(self):
        for fake in ("SECRET", "MarkingPhaseSECRET", "SECRET(art::gc::collector::MarkSweep::MarkingPhase)"):
            raw = self.trace.replace("MarkingPhase", fake)
            self.assertEqual(classify(RESULT, SUITE, raw), self.old + " fault=unmapped gcSites=1-ms-scan,2-ms-stack")
        for invalid in ("2 (SEGV_MAPERR)", "1 (SEGV_ACCERR)", "1 (SECRET)"):
            self.assertEqual(classify(RESULT, SUITE, self.trace.replace("1 (SEGV_MAPERR)", invalid)), self.old)

    def test_reject_incomplete_interleaved_or_replayed_prefix(self):
        for raw in (self.trace.rstrip(), self.trace.rsplit("I/DEBUG", 1)[0],
                    self.trace.replace("#03", "#02"), self.trace.replace("99):     #02", "98):     #02"),
                    self.trace.replace("#02", "SECRET\x00\nI/DEBUG   (   99):     #02"),
                    self.trace.replace("pid: 1234", "pid: 1235"), self.trace.replace(".test <<<", ".other <<<"),
                    self.trace + self.trace, self.trace + self.trace[self.trace.index("I/DEBUG"):],
                    self.trace.replace("libart.so", "libart.so.SECRET")):
            report = classify(RESULT, SUITE, raw) or ""
            for denied in (" fault=", " gcSites=", "SECRET", "deadbeef", "1234", "RenderThread", "MarkSweep", "art::"):
                self.assertNotIn(denied, report)
        with patch("hiwear_native.subprocess.check_output") as read:
            self.assertIsNone(collect(RESULT + RESULT, SUITE))
            read.assert_not_called()

    def test_prefix_bound_to_both_real_checkpoint_patterns(self):
        from hiwear_native import STEPS
        for shape, phase, thread in (("round", "menu-collect", "UnknownFixture"),
                                     ("square", "recommend-button", "GCDaemon")):
            steps = "".join(f"I/HiwearAutoStep( 1234): {shape} {step}\n"
                            for step in STEPS[:STEPS.index(phase)+1])
            debug = self.trace[self.trace.index("I/DEBUG"):].replace("RenderThread", thread)
            raw = steps + debug + "I/DEBUG   (   99):     #04 pc 00001234  /private/SECRET\n"
            prefix = self.old.replace("menu-open", phase).replace("render", "gc" if shape == "square" else "other")
            suite = "hiwear-auto-" + shape
            self.assertEqual(classify(RESULT, suite, raw.replace("\n", "\r\n")),
                             prefix + " fault=unmapped gcSites=1-ms-scan,2-ms-stack,3-ms-mark")
            self.assertEqual(classify(RESULT, suite, raw.replace("#04", "#00")), prefix)
            self.assertIsNone(classify(RESULT, suite, raw.replace("menu-open", "menu-title")))
            self.assertEqual(classify(RESULT, suite, raw.replace("MarkSweep", "SECRET")), prefix+" fault=unmapped")

    def test_logger_cannot_be_crashing_thread(self):
        raw = self.trace.replace("tid: 1235", "tid: 99")
        self.assertEqual(classify(RESULT, SUITE, raw), self.old)
        main = self.trace.replace("tid: 1235", "tid: 1234")
        self.assertEqual(classify(RESULT, SUITE, main), self.old.replace("render", "main")
                         + " fault=unmapped gcSites=1-ms-scan,2-ms-stack,3-ms-mark")

    def test_only_complete_square_before_round_observer(self):
        from hiwear_native import STEPS
        previous = "".join(f"I/HiwearAutoStep( 4321): square {s}\n" for s in STEPS)
        boundary = "--------- beginning of crash\n"
        current = self.trace.replace("I/DEBUG", boundary+"I/DEBUG", 1)
        expected = self.old+" fault=unmapped gcSites=1-ms-scan,2-ms-stack,3-ms-mark"
        square = current.replace("round", "square")
        for suite, raw in ((SUITE, current), ("hiwear-auto-square", square), (SUITE, previous+current)):
            self.assertEqual(classify(RESULT, suite, "--------- beginning of main\n"+raw), expected)
        reverse = previous.replace("square", "round")+square
        self.assertEqual(classify(RESULT, "hiwear-auto-square", reverse), self.old)
        for bad in (previous.replace("4321", "1234"), previous.replace("4321", "4322", 1),
                    previous.replace("4321", "99"), previous.replace("menu-open", "menu-title"),
                    previous.split("\n", 1)[1], previous.rsplit("I/HiwearAutoStep", 1)[0],
                    previous*2, previous+"I/DEBUG   (   99): SECRET\n", "I/DEBUG (98): \n"+previous,
                    previous+boundary, previous.replace("square", "other")):
            self.assertEqual(classify(RESULT, SUITE, bad+current), self.old)
        self.assertEqual(classify(RESULT, SUITE, current.replace("I/DEBUG", previous+"I/DEBUG", 1)), self.old)

    def test_contiguous_debuggerd_block(self):
        tag = "I/DEBUG   (   99): "
        empty = tag+"\n"
        banner = "--------- beginning of crash\n"
        regs = "".join(tag+"    "+"  ".join(k+" 00000000" for k in keys.split())+"\n" for keys in
                       ("eax ebx ecx edx", "esi edi", "xcs xds xes xfs xss", "eip ebp esp flags"))
        preamble = "".join(tag+s+"\n" for s in (" ".join(["***"]*16), "Build fingerprint: 'fixture'",
                                                  "Revision: '0'", "ABI: 'x86'"))
        trace = self.trace.replace(tag, preamble+tag, 1).replace(tag+"backtrace:", regs+empty+tag+"backtrace:")
        self.assertEqual(classify(RESULT, SUITE, trace), self.old+" fault=unmapped gcSites=1-ms-scan,2-ms-stack,3-ms-mark")
        terminal = empty+tag+"Tombstone written to: /data/tombstones/tombstone_03\n"
        self.assertEqual(classify(RESULT, SUITE, trace+terminal), classify(RESULT, SUITE, trace))
        for marker in ("pid:", "signal", "    eax", "    esi", "    xcs", "    eip", "backtrace:",
                       "    #00", "    #01", "    #02", "    #03"):
            for gap in (empty, "I/DEBUG (98): \n", "\n", banner, tag+"SECRET\n", "bad\x00\n"):
                raw = trace.replace(tag+marker, gap+tag+marker)
                # An unknown code disables only the extra hints. The old
                # parser can legitimately shorten its own summary on noise.
                historical = classify(RESULT, SUITE, raw.replace("SEGV_MAPERR", "OTHER"))
                self.assertEqual(classify(RESULT, SUITE, raw), historical)
        for bad in (trace.replace("    xcs", "    SECRET"), trace.replace(empty, "I/DEBUG (98): \n"),
                    trace.replace("ABI: 'x86'", "ABI: 'other'"), trace.replace(preamble, preamble*2),
                    trace.replace(tag, "I/DEBUG (1234): "), trace.replace(tag, "I/DEBUG (98): ", 1)):
            self.assertEqual(classify(RESULT, SUITE, bad), self.old)



class IntegratedCollectorSequence(unittest.TestCase):
    # A single AVD executes complete square before round. The current prefix
    # can be unambiguous or precede the historical/natural divergence.
    detail = " fault=unmapped gcSites=1-ms-scan,2-ms-stack,3-ms-mark"
    debug = CollectorPrefix.trace[CollectorPrefix.trace.index("I/DEBUG"):]

    @staticmethod
    def prefix(order, shape, pid, phase=None):
        selected = order if phase is None else order[:order.index(phase)+1]
        return "".join(f"I/HiwearAutoStep( {pid}): {shape} {step}\n" for step in selected)

    def old_summary(self, phase):
        return CollectorPrefix.old.replace("menu-open", phase)

    def assert_primary_red(self, suite=SUITE):
        with self.assertRaises(ValueError):
            verify_result(RESULT, "21", suite, "180")

    def test_matching_complete_square_then_round_both_exact_sequences(self):
        from hiwear_native import STEPS, NATURAL_STEPS
        for order, phases in ((STEPS, ("menu-gc-returned", "recommend-feed")),
                              (NATURAL_STEPS, ("menu-frames-released", "recommend-feed"))):
            previous = self.prefix(order, "square", 4321)
            for phase in phases:
                with self.subTest(natural=order is NATURAL_STEPS, phase=phase):
                    current = self.prefix(order, "round", 1234, phase)
                    for raw in (current+self.debug, previous+current+self.debug,
                                ("--------- beginning of main\n"+previous+current+self.debug).replace("\n", "\r\n")):
                        self.assertEqual(classify(RESULT, SUITE, raw),
                                         self.old_summary(phase)+self.detail)
                    self.assert_primary_red()

    def test_pre_divergence_complete_prior_both_exact_sequences(self):
        from hiwear_native import STEPS, NATURAL_STEPS
        phase = "menu-open"
        current = self.prefix(STEPS, "round", 1234, phase)
        self.assertEqual(current, self.prefix(NATURAL_STEPS, "round", 1234, phase))
        for order in (STEPS, NATURAL_STEPS):
            with self.subTest(natural=order is NATURAL_STEPS):
                previous = self.prefix(order, "square", 4321)
                self.assertEqual(classify(RESULT, SUITE, previous+current+self.debug),
                                 self.old_summary(phase)+self.detail)
                self.assert_primary_red()

    def test_mixed_post_divergence_does_not_gain_detail(self):
        from hiwear_native import STEPS, NATURAL_STEPS
        for prior_order, current_order, phase in (
                (STEPS, NATURAL_STEPS, "menu-frame-check"),
                (STEPS, NATURAL_STEPS, "recommend-feed"),
                (NATURAL_STEPS, STEPS, "menu-collect"),
                (NATURAL_STEPS, STEPS, "recommend-feed")):
            with self.subTest(prior_natural=prior_order is NATURAL_STEPS, phase=phase):
                raw = (self.prefix(prior_order, "square", 4321)
                       + self.prefix(current_order, "round", 1234, phase)+self.debug)
                self.assertEqual(classify(RESULT, SUITE, raw), self.old_summary(phase))
                self.assert_primary_red()

    def test_natural_prior_corruption_never_gains_detail(self):
        from hiwear_native import NATURAL_STEPS
        phase = "recommend-feed"
        previous = self.prefix(NATURAL_STEPS, "square", 4321)
        current = self.prefix(NATURAL_STEPS, "round", 1234, phase)
        for bad in (
                previous.replace("4321", "1234"), previous.replace("4321", "99"),
                previous.replace("4321", "4322", 1),
                previous.replace("menu-frame-check", "menu-collect"),
                previous.replace("menu-frames-released", "menu-gc-returned"),
                previous.replace("menu-frame-check", "SECRET"),
                previous.replace("square", "other"),
                previous.split("\n", 1)[1], previous.rsplit("I/HiwearAutoStep", 1)[0],
                previous*2, previous+"I/DEBUG (99): SECRET\n",
                "I/DEBUG (98): \n"+previous,
                previous+"--------- beginning of crash\n--------- beginning of crash\n"):
            with self.subTest(bad=bad):
                report = classify(RESULT, SUITE, bad+current+self.debug) or ""
                self.assertNotIn(" fault=", report)
                self.assertNotIn(" gcSites=", report)
                self.assertNotIn("SECRET", report)
                self.assertNotIn("4321", report)
                self.assert_primary_red()
        # Even a complete natural square receipt is invalid if the current
        # round has begun before it or if the previous shape was round.
        misplaced = current+previous+self.debug
        reverse = previous.replace("square", "round")+current.replace("round", "square")+self.debug
        self.assertEqual(classify(RESULT, SUITE, misplaced), self.old_summary(phase))
        self.assertEqual(classify(RESULT, "hiwear-auto-square", reverse), self.old_summary(phase))
        self.assert_primary_red("hiwear-auto-square")

    def test_hybrid_current_or_invalid_primary_never_gains_detail(self):
        from hiwear_native import STEPS, NATURAL_STEPS
        previous = self.prefix(NATURAL_STEPS, "square", 4321)
        current = self.prefix(NATURAL_STEPS, "round", 1234, "recommend-feed")
        for hybrid in (current.replace("menu-frame-check", "menu-collect"),
                       current.replace("menu-frames-released", "menu-gc-returned"),
                       self.prefix(STEPS, "round", 1234, "recommend-feed").replace(
                           "menu-gc-returned", "menu-frames-released")):
            self.assertIsNone(classify(RESULT, SUITE, previous+hybrid+self.debug))
        valid = previous+current+self.debug
        self.assertIsNone(classify(RESULT+RESULT, SUITE, valid))
        with patch("hiwear_native.subprocess.check_output") as read:
            self.assertIsNone(collect(RESULT+RESULT, SUITE))
            read.assert_not_called()
        self.assert_primary_red()

    def test_api21_debuggerd_terminal_pair_after_complete_frames(self):
        from hiwear_native import NATURAL_STEPS, STEPS
        tag = "I/DEBUG   (   99): "
        trailer = tag+"\n"+tag+"Tombstone written to: /data/tombstones/tombstone_00\n"
        phase = "recommend-button"
        suite = "hiwear-auto-square"
        current = self.prefix(NATURAL_STEPS, "square", 1234, phase)
        debug = self.debug.replace("RenderThread", "GCDaemon")
        old = self.old_summary(phase).replace("render", "gc")
        for end in ("", trailer, trailer.replace("_00", "_09")):
            raw = current+debug+end
            self.assertEqual(classify(RESULT, suite, raw), old+self.detail)
            self.assertEqual(classify(RESULT, suite, raw.replace("\n", "\r\n")), old+self.detail)
        self.assert_primary_red(suite)
        previous = self.prefix(STEPS, "square", 4321)
        raw = previous+self.prefix(STEPS, "round", 1234, "menu-collect")+self.debug+trailer
        self.assertEqual(classify(RESULT, SUITE, raw), self.old_summary("menu-collect")+self.detail)
        self.assert_primary_red()

        for end in (tag+"\n", trailer.split("\n", 1)[1], trailer.replace("99", "98", 1),
                    trailer.replace("99", "98"), trailer.replace("I/DEBUG", "F/DEBUG"),
                    trailer.replace("   99", "  99", 1), trailer.replace("   99", "  99"),
                    trailer.replace("_00", "_10"), trailer.replace("_00", "_00SECRET"),
                    trailer.replace("tombstones/", "private/"), trailer+trailer, trailer+"\n"):
            hint = classify(RESULT, suite, current+debug+end)
            self.assertIn(hint, (old, "API21 native lastStep="+phase))
        for marker in ("#00", "#01", "#02", "#03"):
            frame = tag+"    "+marker
            broken = debug.replace(frame, trailer+frame)
            self.assertNotIn(" fault=", classify(RESULT, suite, current+broken))
