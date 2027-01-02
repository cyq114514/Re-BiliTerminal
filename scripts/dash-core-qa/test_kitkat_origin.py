"""Exercise run-device.sh through its pre-install boundary. No device or APK is used."""
import json
import os
from pathlib import Path
import shutil
import signal
import subprocess
import sys
import tempfile
import time
import unittest
from unittest import mock


HERE = Path(__file__).resolve().parent
ADB = """#!/bin/sh
case "$*" in
  "shell getprop ro.kernel.qemu") echo 1 ;;
  "shell getprop ro.build.version.sdk") echo 21 ;;
  "get-serialno") echo emulator-5554 ;;
  "emu avd name") echo dash_au21; echo OK ;;
  "shell wm size") echo 'Physical size: 240x240' ;;
  "shell wm density") echo 'Physical density: 160' ;;
  "shell svc power stayon true"|"shell settings put system screen_off_timeout 1800000") ;;
  "install -r debug.apk") echo install >> calls; echo Success; exit 73 ;;
  *) echo unexpected >> calls; exit 99 ;;
esac
"""
AAPT = """#!/bin/sh
case "$3" in
  debug.apk) echo "package: name='com.RobinNotBad.BiliClient.re.test'" ;;
  tests.apk) echo "package: name='com.RobinNotBad.BiliClient.re.test.test'" ;;
  *) exit 1 ;;
esac
"""


class OriginEntry(unittest.TestCase):
    def run_entry(self, fault):
        with tempfile.TemporaryDirectory() as folder:
            root = Path(folder)
            for name in ("adb", "aapt"):
                tool = root / name
                tool.write_text(ADB if name == "adb" else AAPT)
                tool.chmod(0o700)
            for name in ("debug.apk", "tests.apk", "calls"):
                (root / name).touch()
            for name in ("run-device.sh", "queue-first-black.sh", "fixture.sh", "check-markers.py",
                         "origin_guard.py"):
                if (HERE / name).exists():
                    shutil.copyfile(HERE / name, root / name)
            # Change only the temporary synthetic server. The shell, TLS, Range request,
            # generated media and install boundary are the repository's actual code.
            source = (HERE / "fixture.py").read_text()
            marker = "            route,track=m.groups()"
            self.assertEqual(source.count(marker), 1)
            inject = {
                "video": "if track=='video':self.send_error(404);return",
                "audio": "if track=='audio':self.send_error(404);return",
                "stall": "if track=='audio':time.sleep(30)",
                "wrong-bytes": "if track=='audio':data[track]=b'XX'+data[track][2:]",
                "stale": "if track=='video':hashes[track]='0'*64",
                "wrong-range": "if track=='video':self.headers.replace_header('Range','bytes=1-2')",
                "ok": "pass",
                "ignore-term": "pass",
            }[fault]
            source = source.replace(marker, marker + "\n            " + inject)
            if fault == "ignore-term":
                source = source.replace("        h.serve_forever()",
                                        "        import signal;signal.signal(signal.SIGTERM,signal.SIG_IGN)\n"
                                        "        h.serve_forever()")
            source = source.replace("        h.serve_forever()",
                                    "        import os;Path('pid').write_text(str(os.getpid()))\n"
                                    "        h.serve_forever()")
            (root / "fixture.py").write_text(source)
            env = dict(PATH=folder + os.pathsep + os.defpath, AAPT=str(root / "aapt"), TMPDIR=folder)
            started = time.monotonic()
            run = subprocess.run(["bash", "run-device.sh", "21", "debug.apk", "tests.apk", "au"],
                                 env=env, cwd=root, capture_output=True, text=True, timeout=45)
            elapsed = time.monotonic() - started
            out = root / "dash-core-qa-device/au"
            self.assertTrue((out / "fixture.json").stat().st_size)
            reached = fault in ("ok", "ignore-term")
            self.assertEqual((root / "calls").read_text().splitlines(), ["install"] if reached else [])
            self.assertEqual((out / "apk-install-started.txt").is_file(), reached)
            if reached:
                self.assertEqual(run.returncode, 73, run.stderr)
                rows = [json.loads(row) for row in (out / "origin.jsonl").read_text().splitlines()]
                self.assertEqual([(r["track"], r["status"], r["body_bytes"]) for r in rows],
                                 [("video", 206, 2), ("audio", 206, 2)])
                if fault == "ignore-term":
                    self.assertIn("forced-stop", run.stderr)
            else:
                self.assertNotEqual(run.returncode, 0)
                self.assertIn("DASH_ORIGIN readiness", run.stderr)
            self.assertFalse(list(root.glob("tmp.*/s.key")))
            self.assertFalse(Path("/proc", (root / "pid").read_text()).exists(), "origin still running")
            if fault != "ignore-term":
                self.assertNotIn("DASH_ORIGIN stop failed", run.stderr)
            if fault == "stall":
                self.assertIn("audio-TimeoutError", run.stderr)
            print(f"fixture-control {fault} elapsed={elapsed:.2f}s", flush=True)

    def test_connect_budget_before_request_only(self):
        import origin_guard
        poll = mock.Mock()
        poll.poll.return_value = []
        for track, attempts in (("video", 25), ("audio", 1)):
            with mock.patch.object(origin_guard.http.client, "HTTPSConnection") as client, \
                    mock.patch.object(time, "sleep") as sleep:
                client.return_value.connect.side_effect = ConnectionRefusedError()
                with self.assertRaises(ConnectionRefusedError):
                    origin_guard.probe(None, None, track, {}, poll)
                self.assertEqual(client.return_value.connect.call_count, attempts)
                self.assertEqual(sleep.call_count, attempts - 1)
                client.return_value.request.assert_not_called()
        with mock.patch.object(origin_guard.http.client, "HTTPSConnection") as client:
            client.return_value.request.side_effect = ConnectionRefusedError()
            with self.assertRaises(ConnectionRefusedError):
                origin_guard.probe(None, None, "video", {}, poll)
            self.assertEqual(client.return_value.request.call_count, 1)

    def test_shared_deadline_spans_both_tracks(self):
        import origin_guard
        calls = []
        def alarm(seconds):
            calls.append(seconds)
            signal.setitimer(signal.ITIMER_REAL, .2 if seconds else 0)

        previous = signal.getsignal(signal.SIGALRM)
        try:
            with tempfile.TemporaryDirectory() as folder, mock.patch.object(signal, "alarm", alarm), \
                    mock.patch.object(origin_guard.ssl, "create_default_context"), \
                    mock.patch.object(origin_guard, "probe") as probe:
                root = Path(folder)
                (root / "fixture.json").write_text('{"video": {}, "audio": {}}')
                probe.side_effect = lambda ctx, media, track, *args: time.sleep(2 if track == "audio" else 0)
                with self.assertRaisesRegex(origin_guard.GuardFailure, "audio-readiness-deadline"):
                    origin_guard.ready(root, root, None)
                self.assertEqual(calls, [15, 0])
        finally:
            signal.setitimer(signal.ITIMER_REAL, 0)
            signal.signal(signal.SIGALRM, previous)

    def test_never_signal_unrelated_child(self):
        # Same parent and interpreter, but a different command and private directory.
        other = subprocess.Popen([sys.executable, "-c", "import time;time.sleep(30)"])
        try:
            run = subprocess.run([sys.executable, str(HERE / "origin_guard.py"), "stop",
                                  str(other.pid), "not-owned", "not-owned"],
                                 capture_output=True, text=True, timeout=5)
            self.assertNotEqual(run.returncode, 0)
            self.assertIn("unverified-owner", run.stderr)
            self.assertIsNone(other.poll())
            # Exercise the actual exit trap with an unowned PID and a fresh private dir.
            script = (HERE / "run-device.sh").read_text()
            trap = script[script.index("cleanup()"):script.index("trap cleanup EXIT") + len("trap cleanup EXIT")]
            for original, expected in ((0, 2), (73, 73)):
                with tempfile.TemporaryDirectory() as folder:
                    run = subprocess.run(["bash", "-c", "set -euo pipefail\n" + trap + f"\nexit {original}"],
                                         env=dict(PATH=os.defpath, server=str(other.pid), script=str(HERE),
                                                  priv=folder, out=folder), capture_output=True, timeout=5)
                    self.assertEqual(run.returncode, expected)
                    self.assertIn(b"unverified-owner", run.stderr)
                    self.assertIsNone(other.poll())
        finally:
            other.kill()
            other.wait(timeout=3)

    def test_entry(self):
        for fault in ("video", "audio", "wrong-range", "stale", "wrong-bytes", "ok", "stall", "ignore-term"):
            with self.subTest(fault=fault):
                self.run_entry(fault)
