"""Exercise the existing Standard interruption path without a device."""
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

import api26_guest as guest
import test_interrupted_standard_runner as standard

SESSION = "abc123"
READY = b"I/RBOfflineHarness( 2012): RB_OFFLINE_CAPTURE_READY:abc123\n"
INIT = b"I/init    (    1): type=1400 audit(0.0:4): private-token\n"
BOOT_PIPE_HEARTBEAT = b"I/boot-pipe( 1400): done populating /dev/random\n"
SIGNALS = (b"I/auditd  ( 1330): type=2000 audit(0.0:1): initialized\n" + INIT +
           b"I/vold    ( 1340): Vold 3.0 firing up\n"
           b"I/qemu-props( 1350): private-token\n" + BOOT_PIPE_HEARTBEAT)
PRE_RESET = (
    b"E/AndroidRuntime( 1000): *** FATAL EXCEPTION IN SYSTEM PROCESS: private-system-token\n"
    b"W/Watchdog( 1001): *** WATCHDOG KILLING SYSTEM PROCESS: private-watchdog-token\n"
    b"E/RescueParty( 1002): private-rescue-token\n"
    b"E/init    (    1): Critical process 'audioserver' died 4 times in 4 minutes, rebooting now\n"
    b"W/lowmemorykiller( 1004): Kill 'private-package' (pid 1, uid 0), to free 1000kB\n"
    b"E/libc    ( 1005): Fatal signal 11 (SIGSEGV), code 1, private-native-token\n"
)
BOOT_HINTS = "audit1,init4,vold,qemu_props"


def boundary(path, offset=len(READY)):
    info = path.stat()
    return f"{info.st_dev}:{info.st_ino}:{offset}"


@unittest.skipUnless(os.name == "posix" and hasattr(os, "O_NOFOLLOW"), "POSIX file controls required")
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

    def test_scan_states_distinguish_complete_no_hint_from_invalid(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)/"brief"
            for data, expected in (
                (READY + BOOT_PIPE_HEARTBEAT, ("UNKNOWN", "COMPLETE")),
                (READY + SIGNALS, (BOOT_HINTS, "COMPLETE")),
                (READY, ("UNKNOWN", "INVALID_RANGE")),
                (READY + INIT + b"private-partial", ("UNKNOWN", "INCOMPLETE_DATA")),
                (READY * 2 + INIT, ("UNKNOWN", "INVALID_MARKER")),
                (READY.replace(b"abc123", b"stale1") + INIT, ("UNKNOWN", "INVALID_MARKER")),
            ):
                path.write_bytes(data)
                self.assertEqual(guest.scan(path, SESSION, boundary(path)), expected)
                self.assertEqual(guest.hints(path, SESSION, boundary(path)), expected[0])
            path.write_bytes(READY + INIT)
            self.assertEqual(guest.scan(path, "bad", boundary(path)), ("UNKNOWN", "INVALID_BINDING"))
            self.assertEqual(guest.scan(path, SESSION, "bad"), ("UNKNOWN", "INVALID_BINDING"))
            # File replacement and size-limit cases must not claim a complete scan.
            prior = boundary(path)
            path.rename(Path(tmp)/"old")
            path.write_bytes(READY + INIT)
            self.assertEqual(guest.scan(path, SESSION, prior), ("UNKNOWN", "INVALID_BINDING"))
            with path.open("ab") as stream:
                stream.truncate(32*1024*1024+1)
            self.assertEqual(guest.scan(path, SESSION, boundary(path)), ("UNKNOWN", "SIZE_LIMIT"))
            path.write_bytes(READY + INIT)
            prior = path.stat()
            path.write_bytes(READY + INIT*2)
            with patch.object(guest.os, "fstat", side_effect=[prior, path.stat()]):
                self.assertEqual(guest.scan(path, SESSION, boundary(path)), ("UNKNOWN", "SNAPSHOT_CHANGED"))

    def test_cli_scan_state_is_opt_in_and_never_prints_raw_errors(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)/"private-path"
            path.write_bytes(READY + INIT)
            args = [str(path), SESSION, boundary(path)]
            cmd = [sys.executable, "-B", guest.__file__]
            for options, expected in (([], "init4\n"), (["--scan-state"], "init4 COMPLETE\n")):
                proc = subprocess.run(cmd + options + args, text=True, capture_output=True, check=True)
                self.assertEqual(proc.stdout, expected)
                self.assertEqual(proc.stderr, "")
            path.unlink()
            proc = subprocess.run(cmd + ["--scan-state"] + args, text=True, capture_output=True, check=True)
            self.assertEqual(proc.stdout, "UNKNOWN READ_ERROR\n")
            self.assertEqual(proc.stderr, "")

    def test_periodic_boot_pipe_is_never_a_boot_hint_or_reset_boundary(self):
        # Verified against passing API26 run 53179696960: boot-pipe emits
        # "done populating /dev/random" every 60s during healthy execution.
        # Old code emitted false-positive "boot_pipe" and treated it as a
        # reset boundary, truncating real faults that occurred afterwards.
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)/"brief"
            path.write_bytes(READY + BOOT_PIPE_HEARTBEAT * 5)
            self.assertEqual(guest.hints(path, SESSION, boundary(path)), "UNKNOWN")
            # Real EOF-truncated interruption after periodic boot-pipe heartbeats:
            # no new boot line arrives on the dead adb logcat reader, so faults
            # after boot-pipe must still be surfaced with distinct tail_ labels.
            path.write_bytes(READY + BOOT_PIPE_HEARTBEAT * 3 + PRE_RESET)
            result = guest.hints(path, SESSION, boundary(path))
            self.assertEqual(
                result,
                "tail_system_fatal,tail_watchdog,tail_rescue,"
                "tail_service_reboot,tail_lmk,tail_native_fatal",
            )
            self.assertNotIn("boot_pipe", result)
            self.assertNotIn("pre_", result)

    def test_pre_reset_fixed_hints_need_real_boot_boundary_and_hide_raw_text(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)/"brief"
            path.write_bytes(READY + BOOT_PIPE_HEARTBEAT + PRE_RESET + SIGNALS)
            result = guest.hints(path, SESSION, boundary(path))
            self.assertEqual(result, BOOT_HINTS + ",pre_system_fatal,pre_watchdog,pre_rescue,"
                                       "pre_service_reboot,pre_lmk,pre_native_fatal")
            for secret in ("private-system-token", "private-watchdog-token", "private-rescue-token",
                           "private-package", "private-native-token", "audioserver", "Fatal signal",
                           "boot_pipe"):
                self.assertNotIn(secret, result)
            # Signatures only before the pre-instrumentation boundary never leak in.
            path.write_bytes(PRE_RESET + READY + SIGNALS)
            self.assertEqual(guest.hints(path, SESSION, boundary(path, len(PRE_RESET) + len(READY))),
                             BOOT_HINTS)
            # Signatures after the first real boot-start line are not pre-reset evidence.
            path.write_bytes(READY + SIGNALS + PRE_RESET)
            self.assertEqual(guest.hints(path, SESSION, boundary(path)), BOOT_HINTS)
            # Without any real boot-start boundary, faults are labeled tail_, never pre_.
            path.write_bytes(READY + PRE_RESET)
            self.assertEqual(
                guest.hints(path, SESSION, boundary(path)),
                "tail_system_fatal,tail_watchdog,tail_rescue,"
                "tail_service_reboot,tail_lmk,tail_native_fatal",
            )

    def test_fault_window_is_bounded_and_line_aligned_for_both_pre_and_tail(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)/"brief"
            late = PRE_RESET.splitlines(keepends=True)[-1]
            far = PRE_RESET.splitlines(keepends=True)[0]
            filler = b"I/chatty  ( 1006): private-filler-line\n"
            # Crash rows farther than 256 KiB before boot boundary are ignored.
            path.write_bytes(READY + far + filler * 12000 + late + SIGNALS)
            self.assertEqual(guest.hints(path, SESSION, boundary(path)),
                             BOOT_HINTS + ",pre_native_fatal")
            # Same 256 KiB bound applies to tail_ mode when no boot line is present.
            path.write_bytes(READY + far + filler * 12000 + late)
            self.assertEqual(guest.hints(path, SESSION, boundary(path)), "tail_native_fatal")
            # A crash row straddling the window start is cut, never half-matched.
            head = b"p" * 10 + late
            need = 262144 + 20 - len(head)
            body_tail = filler * (need // len(filler))
            rem = need - len(body_tail)
            if rem:
                body_tail += b"q" * (rem - 1) + b"\n"
            pre = head + body_tail
            self.assertEqual(len(pre), 262144 + 20)
            path.write_bytes(READY + pre + SIGNALS)
            self.assertEqual(guest.hints(path, SESSION, boundary(path)), BOOT_HINTS)
            path.write_bytes(READY + pre)
            self.assertEqual(guest.hints(path, SESSION, boundary(path)), "UNKNOWN")
            # Matching still requires the row to begin at a real line boundary.
            path.write_bytes(READY + b"I/tag( 1007): prefix" + far + SIGNALS)
            self.assertEqual(guest.hints(path, SESSION, boundary(path)), BOOT_HINTS)
            path.write_bytes(READY + b"I/tag( 1007): prefix" + far)
            self.assertEqual(guest.hints(path, SESSION, boundary(path)), "UNKNOWN")


@unittest.skipUnless(sys.platform.startswith("linux") and all(shutil.which(cmd) for cmd in
                     ("bash", "stat", "timeout")), "hosted Linux runner tools required")
class GuestRunnerTest(unittest.TestCase):
    def run_lane(self, mode="255", status="ok", late=False, api="26", serial="emulator-5554", suffix_data=SIGNALS):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)/"brief"
            path.write_bytes(b"prefix\n" if late else READY)
            suffix = Path(tmp)/"suffix"
            suffix.write_bytes((READY if late else b"") + suffix_data)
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
            self.assertIn("untimed_log_hints=audit1,init4,vold,qemu_props "
                          "same_guest=UNKNOWN cause=UNKNOWN scan_state=COMPLETE", proc.stdout)

    def test_failed_unknown_and_late_ready(self):
        for status, late in (("clear", True), ("ready", True), ("ready", False), ("", False),
                             ("unknown", False), ("ok", True)):
            proc, _ = self.run_lane(status=status, late=late)
            self.assertEqual(proc.returncode, 255)
            self.assertIn("untimed_log_hints=UNKNOWN", proc.stdout)

    def test_no_hint_and_partial_scan_remain_same_nonzero_failure(self):
        for suffix_data, scan_state in (
            (BOOT_PIPE_HEARTBEAT, "COMPLETE"),
            (b"private-partial", "INCOMPLETE_DATA"),
            (b"", "INVALID_RANGE"),
        ):
            proc, _ = self.run_lane(suffix_data=suffix_data)
            self.assertEqual(proc.returncode, 255)
            self.assertIn("untimed_log_hints=UNKNOWN same_guest=UNKNOWN cause=UNKNOWN "
                          f"scan_state={scan_state}", proc.stdout)
            self.assertNotIn("private-partial", proc.stdout + proc.stderr)
        proc, _ = self.run_lane(status="ready")
        self.assertIn("scan_state=NOT_READY", proc.stdout)
        proc, _ = self.run_lane(serial="emulator-5556")
        self.assertIn("scan_state=NO_BOUNDARY", proc.stdout)

    def test_wrong_scope_and_success(self):
        proc, _ = self.run_lane(serial="emulator-5556")
        self.assertIn("untimed_log_hints=UNKNOWN", proc.stdout)
        proc, _ = self.run_lane(api="28")
        self.assertNotIn("untimed_log_hints", proc.stdout)
        proc, events = self.run_lane("0")
        self.assertEqual(proc.returncode, 0)
        self.assertNotIn("untimed_log_hints", proc.stdout)
        self.assertIn("ordinary continuation", events)
