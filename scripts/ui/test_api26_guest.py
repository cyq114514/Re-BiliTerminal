"""Exercise the existing Standard interruption path without a device."""
import os
from pathlib import Path
import shutil
import sys
import tempfile
import unittest
from unittest.mock import patch

import api26_guest as guest
import test_interrupted_standard_runner as standard

SESSION = "abc123"
READY = b"I/RBOfflineHarness( 2012): RB_OFFLINE_CAPTURE_READY:abc123\n"
INIT = b"I/init    (    1): type=1400 audit(0.0:4): private-token\n"
SIGNALS = (b"I/auditd  ( 1330): type=2000 audit(0.0:1): initialized\n" + INIT +
           b"I/vold    ( 1340): Vold 3.0 firing up\n"
           b"I/qemu-props( 1350): private-token\nI/boot-pipe( 1351): private-token\n")


def boundary(path, offset=len(READY)):
    info = path.stat()
    return f"{info.st_dev}:{info.st_ino}:{offset}"


@unittest.skipUnless(sys.platform.startswith("linux"), "hosted Linux file controls required")
class GuestLogTest(unittest.TestCase):
    def test_session_and_complete_lines(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)/"brief"
            for data in (b"", READY, READY * 2 + INIT, READY.replace(b"abc123", b"stale1") + INIT,
                         READY + INIT.replace(b"    1", b"   77"), READY + INIT + b"cut",
                         READY + INIT + b"x"*524288 + b"\n"):
                path.write_bytes(data)
                self.assertEqual(guest.hints(path, SESSION, boundary(path)), "UNKNOWN")
            path.write_bytes(READY + INIT)
            self.assertEqual(guest.hints(path, SESSION, boundary(path)), "init4")
            for offset in (len(READY)-1, len(READY)+1, len(READY+INIT)):
                self.assertEqual(guest.hints(path, SESSION, boundary(path, offset)), "UNKNOWN")

    def test_hidden_duplicate_size_replacement_and_live_change(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)/"brief"
            for extra in (READY, READY.replace(b"abc123", b"stale1")):
                path.write_bytes(READY + b"x"*300000 + b"\n" + extra + b"x"*600000 + b"\n" + INIT)
                self.assertEqual(guest.hints(path, SESSION, boundary(path)), "UNKNOWN")
            with path.open("ab") as stream:
                stream.truncate(32*1024*1024+1)
            self.assertEqual(guest.hints(path, SESSION, boundary(path)), "UNKNOWN")
            prior = boundary(path)
            path.rename(Path(tmp)/"old")
            path.write_bytes(READY + INIT)
            self.assertEqual(guest.hints(path, SESSION, prior), "UNKNOWN")
            first = path.stat()
            path.write_bytes(READY + INIT*2)
            with patch.object(guest.os, "fstat", side_effect=[first, path.stat()]):
                self.assertEqual(guest.hints(path, SESSION, boundary(path)), "UNKNOWN")


@unittest.skipUnless(sys.platform.startswith("linux") and all(shutil.which(cmd) for cmd in
                     ("bash", "stat", "timeout")), "hosted Linux runner tools required")
class GuestRunnerTest(unittest.TestCase):
    def run_lane(self, mode="255", status="ok", late=False, api="26", serial="emulator-5554"):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)/"brief"
            path.write_bytes(b"prefix\n" if late else READY)
            suffix = Path(tmp)/"suffix"
            suffix.write_bytes((READY if late else b"") + SIGNALS)
            prefix = standard.PREFIX + """
UI_DEVICE_ID=small-phone
UI_API=$LANE
HIWEAR_WEAR_IME=
OFFLINE_CAPTURE_ID=abc123
OFFLINE_CAPTURE_STATUS=$CAPTURE
"""
            env = dict(LANE=api, CAPTURE=status, OFFLINE_LOG_RAW=str(path), SUFFIX=str(suffix),
                       ANDROID_SERIAL=serial, CI_EXPECTED_SERIAL="emulator-5554", CI_EXPECTED_API="26",
                       GITHUB_ACTIONS="true", RUNNER_ENVIRONMENT="github-hosted")
            adb = standard.FAKE_ADB.replace('case "$1:', 'echo call >> "$EVENTS"\ncase "$1:').replace(
                '  shell:am:instrument)', '  shell:am:instrument)\n    cat "$SUFFIX" >> "$OFFLINE_LOG_RAW"')
            with patch.dict(os.environ, env), patch.object(standard, "PREFIX", prefix), \
                    patch.object(standard, "FAKE_ADB", adb):
                proc, events, data = standard.InterruptedStandardRunnerTest().run_block(mode, missing=True)
            self.assertEqual(events.count("one instrumentation"), 1)
            self.assertEqual(events.count("call"), 1 if mode == "0" else 6)
            self.assertNotIn("private-token", proc.stdout + proc.stderr + str(data))
            self.assertNotIn("TRAPPED", proc.stdout)
            return proc, events

    def test_original_failures_and_no_new_adb(self):
        for mode, expected in (("255", 255), ("timeout", 124), ("signal", 143), ("1", 1)):
            proc, events = self.run_lane(mode)
            self.assertEqual(proc.returncode, expected)
            self.assertNotIn("ordinary continuation", events)
            self.assertIn(f"API26 rc={expected} elapsed_s=", proc.stdout)
            self.assertIn("untimed_log_hints=audit1,init4,vold,qemu_props,boot_pipe "
                          "same_guest=UNKNOWN cause=UNKNOWN", proc.stdout)

    def test_failed_unknown_and_late_ready(self):
        for status, late in (("clear", True), ("ready", True), ("ready", False), ("", False),
                             ("unknown", False), ("ok", True)):
            proc, _ = self.run_lane(status=status, late=late)
            self.assertEqual(proc.returncode, 255)
            self.assertIn("untimed_log_hints=UNKNOWN", proc.stdout)

    def test_wrong_scope_and_success(self):
        proc, _ = self.run_lane(serial="emulator-5556")
        self.assertIn("untimed_log_hints=UNKNOWN", proc.stdout)
        proc, _ = self.run_lane(api="28")
        self.assertNotIn("untimed_log_hints", proc.stdout)
        proc, events = self.run_lane("0")
        self.assertEqual(proc.returncode, 0)
        self.assertNotIn("untimed_log_hints", proc.stdout)
        self.assertIn("ordinary continuation", events)
