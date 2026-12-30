"""Synthetic parser/transport negatives, not actual Android or CI validation."""
import json
from pathlib import Path
import subprocess
import tempfile
import time
import unittest

import hiwear_return_wms_host as host

NONCE = "de" * 16
CAPTURE = "Ab123C"
STATUS = "OLD_TITLE_SURFACE_SHOWN_ABOVE"


def record(index, title, *, has=True, shown=True, visible=True, exiting=False):
    b = str(has).lower()
    v = str(visible).lower()
    s = str(shown).lower()
    return [f"  Window #{index} Window{{a123{index} u0 {title}{' EXITING' if exiting else ''}}}:",
            "    mDisplayId=0 rootTaskId=42 mSession=fixture mClient=fixture",
            f"    mOwnerUid=1234 showForAllUsers=false package={host.PKG} appop=NONE",
            "    mAttrs={(-1,-1) ty=BASE_APPLICATION fmt=TRANSLUCENT}",
            f"    mHasSurface={b} isReadyForDisplay()={b} mWindowRemovalAllowed=false",
            *([f"      Surface: shown={s} layer=1 alpha=1.0 rect=(0.0,0.0) 384 x 384 transform=(1.0, 0.0, 1.0, 0.0)"] if has else []),
            *(["    mAnimatingExit=true mRemoveOnExit=true mDestroying=false mRemoved=false"] if exiting else []),
            f"    isOnScreen={v}", f"    isVisible={v}"]


def dump(*windows):
    return ("\n".join([host.HEADER, *[line for window in windows for line in window],
                       "", "  mGlobalConfiguration={fixture}", "  mInTouchMode=true",
                       "  global private fixture footer ignored", "", host.COMPLETE, ""])).encode()


def begin(nonce=NONCE, pid=123):
    return f"I/HiwearWmsDiag( {pid}): BEGIN {nonce}\n"


def end(status=STATUS, nonce=NONCE, pid=123):
    return f"I/HiwearWmsDiag( {pid}): END {nonce} {status}\n"


def drain():
    return f"I/RBOfflineHarness( 4): RB_OFFLINE_CAPTURE_DRAIN:{CAPTURE}\n"


class Parser(unittest.TestCase):
    def test_only_notice(self):
        self.assertEqual(host.parse(dump(record(0, host.NOTICE))),
                         {"status": "OLD_TITLE_NOT_LISTED", "old_title_listed": False})

    def test_old_states(self):
        notice = record(1, host.NOTICE)
        for kwargs, status in [
            ({"has": False, "shown": False, "visible": False}, "OLD_TITLE_NO_SURFACE"),
            ({"shown": False}, "OLD_TITLE_SURFACE_NOT_SHOWN"),
            ({"exiting": True, "visible": False}, STATUS),
        ]:
            with self.subTest(status=status):
                result = host.parse(dump(record(0, host.OLD, **kwargs), notice))
                self.assertEqual(result["status"], status)
                self.assertTrue(result["old_title_listed"])
                self.assertTrue(result["old_above_notice"])
                self.assertTrue(all(isinstance(v, bool) or k == "status" for k, v in result.items()))
                self.assertNotIn(host.PKG, json.dumps(result))
        self.assertEqual(host.parse(dump(record(0, host.NOTICE), record(1, host.OLD)))["status"],
                         "OLD_TITLE_SURFACE_SHOWN_BELOW")

    def test_reject_ambiguous_titles_and_order(self):
        for raw in [dump(record(0, host.OLD)), dump(record(0, host.NOTICE + ".Renamed")),
                    dump(record(0, host.OLD + ".Renamed"), record(1, host.NOTICE)),
                    dump(record(0, host.NOTICE), record(1, host.NOTICE)),
                    dump(record(0, host.NOTICE), record(1, host.OLD), record(2, host.OLD)),
                    dump(record(9, host.NOTICE)),
                    dump(record(0, host.NOTICE, visible=False))]:
            self.assertEqual(host.parse(raw), {"status": "UNKNOWN"})

    def test_reject_incomplete_and_malformed(self):
        good = dump(record(0, host.OLD), record(1, host.NOTICE))
        for raw in [b"", good[:-1], good.replace(host.COMPLETE.encode(), b""), good + b"DUMP TIMEOUT\n",
                    good.replace(b"  mInTouchMode=true\n", b""),
                    good.replace(b"  mGlobalConfiguration={fixture}\n", b""),
                    good.replace(b"mDisplayId=0", b"mDisplayId=1", 1),
                    good.replace(b"mHasSurface=true", b"mHasSurface=maybe", 1),
                    good.replace(b"Surface: shown=true", b"Surface: shown=maybe", 1),
                    good.replace(b"alpha=1.0", b"alpha=E", 1),
                    good.replace(b"isVisible=true\n", b"isVisible=true\n    isVisible=maybe\n", 1),
                    good.replace(b"isOnScreen=true\n", b"isOnScreen=true\n    isOnScreen=true\n", 1),
                    good.replace(host.PKG.encode()+b" appop", b"foreign appop", 1),
                    good.replace(b" u0 ", b" u1 ", 1),
                    good.replace(b"a1231 u0", b"a1230 u0"),
                    good.replace(b"mOwnerUid=1234", b"mOwnerUid=9999", 1),
                    good.replace(b"ty=BASE_APPLICATION", b"ty=APPLICATION_STARTING", 1),
                    good.replace(b"  Window #0", b"    Window #0", 1),
                    good.replace(b" u0 "+host.OLD.encode(), b" u0 "+host.OLD.encode()+b" EXITING", 1),
                    b"\xff"+good, good + b"a"*host.LIMIT]:
            self.assertEqual(host.parse(raw), {"status": "UNKNOWN"})


class HostProtocol(unittest.TestCase):
    def test_inspect_scope_and_sanitization(self):
        calls = []
        with tempfile.TemporaryDirectory() as d:
            stop = Path(d) / "stop"
            def run(args, seconds, cap=host.LIMIT):
                calls.append((args, seconds, cap))
                if len(calls) == 1:
                    return dump(record(0, host.OLD), record(1, host.NOTICE))
                return b""
            result = host.inspect("emulator-5554", NONCE, stop, run)
            self.assertEqual(result["status"], STATUS)
            self.assertEqual(len(calls), 2)
            self.assertTrue(all(c[0][:5] == ["adb", "-s", "emulator-5554", "shell", "-T"] for c in calls))
            self.assertIn("dumpsys -t 1 window " + host.PKG + "/", calls[0][0][-1])
            self.assertEqual(calls[0][0][-1].count("test -f "), 2)
            self.assertIn(STATUS, calls[1][0][-1])
            self.assertNotIn(host.NOTICE, calls[1][0][-1])
            stop.touch()
            self.assertEqual(host.inspect("emulator-5554", NONCE, stop, run)["status"], "UNKNOWN")
            self.assertEqual(len(calls), 2)
            with self.assertRaises(ValueError):
                host.inspect("usb-device", NONCE, stop, run)
            with self.assertRaises(ValueError):
                host.inspect("emulator-5554", "bad;cmd", stop, run)

    def test_no_ack_for_bad_dump_expired_or_dead_lease(self):
        for failure in ("lease", "dump", "stop"):
            with tempfile.TemporaryDirectory() as d:
                stop = Path(d) / "stop"
                calls = []
                def run(args, seconds, cap=host.LIMIT):
                    calls.append(args)
                    if failure == "lease":
                        raise subprocess.CalledProcessError(1, args)
                    if len(calls) == 1:
                        if failure == "stop":
                            stop.touch()
                            return dump(record(0, host.NOTICE))
                        return b"partial"
                    return b""
                self.assertEqual(host.inspect("emulator-5554", NONCE, stop, run)["status"], "UNKNOWN")
                self.assertEqual(len(calls), 1)

    def test_log_handshake_requires_one_causal_pair_and_drain(self):
        for parts, count, status in [
            ([begin(), end(), drain()], 1, STATUS),
            ([drain()], 0, "NOT_REQUESTED"),
            ([end(), drain()], 0, "UNKNOWN"),
            ([begin(), begin(), end(), drain()], 1, "UNKNOWN"),
            ([begin(), end(pid=456), drain()], 1, "UNKNOWN"),
            ([begin(), end("OLD_TITLE_NOT_LISTED"), drain()], 1, "UNKNOWN"),
            ([begin(), end(), end(), drain()], 1, "UNKNOWN"),
            ([begin(), end("UNKNOWN"), drain()], 1, "UNKNOWN"),
            ([begin("aa"*16), end(), drain()], 0, "UNKNOWN"),
        ]:
            with tempfile.TemporaryDirectory() as d:
                raw, out = Path(d)/"raw", Path(d)/"receipt.json"
                calls = []
                raw.write_text("private unrelated fixture log\n" + "".join(parts))
                def inspect(*args):
                    calls.append(args)
                    return {"status": STATUS, "old_above_notice": True}
                host.watch(raw, out, "emulator-5554", NONCE, CAPTURE, Path(d)/"stop", inspect)
                receipt = json.loads(out.read_text())
                self.assertEqual(receipt["status"], status)
                self.assertEqual(len(calls), count)
                self.assertNotIn("private", out.read_text())
                self.assertNotIn(NONCE, out.read_text())
                self.assertTrue(receipt["diagnostic_only"])

    def test_missing_drain_and_lost_host_receipt_are_unknown(self):
        with tempfile.TemporaryDirectory() as d:
            raw, out = Path(d)/"raw", Path(d)/"receipt.json"
            raw.write_text(begin() + end())
            host.watch(raw, out, "emulator-5554", NONCE, CAPTURE, Path(d)/"stop",
                       lambda *_: {"status": STATUS}, wait_seconds=.05)
            self.assertEqual(json.loads(out.read_text())["status"], "UNKNOWN")
        with tempfile.TemporaryDirectory() as d:
            raw, out = Path(d)/"raw", Path(d)/"receipt.json"
            raw.write_text(begin() + end() + drain())
            host.watch(raw, out, "emulator-5554", NONCE, CAPTURE, Path(d)/"stop",
                       lambda *_: {"status": "UNKNOWN"})
            self.assertEqual(json.loads(out.read_text())["status"], "UNKNOWN")

    def test_command_deadline_and_cap(self):
        self.assertEqual(host.command(["printf", "ok"], 1, 2), b"ok")
        with self.assertRaises(ValueError):
            host.command(["printf", "long"], 1, 3)
        start = time.monotonic()
        with self.assertRaises((ValueError, subprocess.SubprocessError)):
            host.command(["sleep", "10"], .2, 64)
        self.assertLess(time.monotonic() - start, 1.5)

    def test_source_boundary(self):
        root = Path(__file__).resolve().parents[2]
        runner = (root / "scripts/ui/run-on-device.sh").read_text()
        self.assertIn("timeout 1650 adb shell am instrument -w -r", runner)
        self.assertIn('"$TEST_PKG/androidx.test.runner.AndroidJUnitRunner" > "$REPORT/instrumentation.txt" 2>&1 || INSTRUMENT_EXIT=$?', runner)
        self.assertEqual(runner.count("scripts/ui/hiwear_return_wms_host.py"), 1)
        self.assertIn('offline_log_alive; then', runner)
        src = root / "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui"
        helper = (src/"HiwearReturnWmsHandshake.java").read_text()
        self.assertNotIn("executeShellCommand", helper)
        self.assertNotIn("sendPointerSync", helper)
        self.assertNotIn("setServiceInfo", helper)
        self.assertIn("OsConstants.O_NOFOLLOW", helper)
        probe = (src/"HiwearReturnProbe.java").read_text()
        self.assertIn("private static final long BUDGET=500", probe)
        self.assertIn("Sample post=sample(ui),postAgain=sample(ui);", probe)


if __name__ == "__main__":
    unittest.main()
