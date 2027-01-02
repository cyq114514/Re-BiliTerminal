import io
import os
from pathlib import Path
from contextlib import contextmanager
import signal
import subprocess
import tempfile
import threading
import time
import unittest
from unittest.mock import patch

import live_cover_trace as live

HERE = Path(__file__).resolve().parent
PREFIX = b"01-02 04:30:37.766  3965  3967 I AU-Phase: "
OWNER = b" mono=12345 pid=3965 intent=91664467 native=158424717 queue=4 generation=1 "
ENTER = PREFIX + b"launch=ENTER_SEND" + OWNER + b"runner=NA main=NA"
SAMPLE = PREFIX + b"launch=CALL" + OWNER + b"runner=ACTIVITY_WAIT main=POLL"


class CoverLive(unittest.TestCase):
    def collect(self, data, *, chunk_size=2053):
        out = io.BytesIO()
        with self.pipe() as (reader, writer), self.pipe() as (stop, _):
            def send():
                try:
                    for n in range(0, len(data), chunk_size):
                        os.write(writer.fileno(), data[n:n + chunk_size])
                except BrokenPipeError:
                    pass
                finally:
                    writer.close()
            t = threading.Thread(target=send)
            t.start()
            try:
                live.capture(reader, stop, out)
            finally:
                reader.close()
                t.join(2)
                self.assertFalse(t.is_alive())
        return out.getvalue()

    @staticmethod
    @contextmanager
    def pipe():
        r, w = os.pipe()
        with os.fdopen(r, "rb") as reader, os.fdopen(w, "wb") as writer:
            yield reader, writer

    def test_privacy_same_owner_and_bounded_partial_lines(self):
        bad = [SAMPLE.replace(a, b) for a, b in [
            (b" 3965 ", b" 3981 "), (b"intent=91664467", b"intent=0"),
            (b"native=158424717", b"native=1"), (b"queue=4", b"queue=5"),
            (b"generation=1", b"generation=2"), (b"AU-Phase", b"AU-Secret"),
            (b" main=POLL", b" main=URL"), (b"04:30:37.766", b"04x30:37.766")]]
        # Even a full secondary launch cannot replace the captured launch owner.
        bad += [ENTER.replace(b"generation=1", b"generation=2"), b"secret", SAMPLE+b"'token'",
                b"x" * 20000 + SAMPLE]
        data = b"\n".join([SAMPLE, ENTER, *bad, SAMPLE]) + b"\n" + SAMPLE
        for n in [1, 553, 8190]:
            rows = self.collect(data, chunk_size=n).splitlines()
            self.assertEqual(len(rows), 2)
            self.assertRegex(rows[0], rb"^host_seen_ns=[1-9][0-9]* log_tid=3967 launch=ENTER_SEND ")
            self.assertIn(b"runner=ACTIVITY_WAIT main=POLL", rows[1])
            self.assertLessEqual(int(rows[0].split()[0][13:]), int(rows[1].split()[0][13:]))
            self.assertNotIn(b"secret", b"".join(rows))

    def test_bounds_no_bind_or_truncation_false_pass(self):
        self.assertEqual(self.collect(SAMPLE + b"\n"), b"")
        self.assertEqual(self.collect(b"x" * (live.MAX_INPUT + 100) + b"\n" + ENTER + b"\n"), b"")
        rows = self.collect(b"\n".join([ENTER]+[SAMPLE]*80)+b"\n").splitlines()
        self.assertEqual(len(rows), live.MAX_ROWS)
        self.assertLess(sum(map(len, rows)), live.MAX_ROWS * (live.MAX_LINE + 64))

    def test_lifecycle_sample_is_scoped_fixed_and_optional(self):
        added = SAMPLE + b" life=RESUMED idle=NO"
        missing = SAMPLE + b" life=UNAVAILABLE idle=UNAVAILABLE"
        wrong = [added.replace(a,b) for a,b in [
            (b"launch=CALL",b"launch=RETURN"), (b"ACTIVITY_WAIT",b"NA"),
            (b"main=POLL",b"main=NA"), (b"RESUMED",b"sensitive"),
            (b"idle=NO",b"idle=missing"), (b"queue=4",b"queue=5"),
            (b"pid=3965",b"pid=3966")]]
        rows = self.collect(b"\n".join([ENTER, SAMPLE, *wrong, added, missing])+b"\n").splitlines()
        self.assertEqual(len(rows), 4)
        self.assertTrue(rows[-2].endswith(b"life=RESUMED idle=NO"))
        self.assertTrue(rows[-1].endswith(b"life=UNAVAILABLE idle=UNAVAILABLE"))

    def test_silent_reader_has_its_own_deadline(self):
        with self.pipe() as (source, _w), self.pipe() as (stop, _end), patch.object(live, "WORK_SECONDS", .05):
            out = io.BytesIO()
            start = time.monotonic()
            live.capture(source, stop, out)
            self.assertLess(time.monotonic()-start, 1)
            self.assertEqual(out.getvalue(), b"")

    def run_worker(self, api, fault, expected, *, signal_worker=False):
        shell = (HERE / "run-device.sh").read_text()
        block = shell[shell.index("        cover_trace_fd=''"):shell.index('        echo "AU_HOST animation returned')]
        with tempfile.TemporaryDirectory() as folder:
            tmp = Path(folder)
            # Exercise the actual Bash redirection, actual timeout, pipeline, and
            # real Python subprocess/filter. Use a fake adb in place of a guest.
            adb = tmp / "adb"
            adb.write_text("""#!/usr/bin/env python3
import os, signal, sys, time
from pathlib import Path
p=Path(os.environ['out'])
if 'logcat' in sys.argv:
    assert sys.argv[1:] == %r, sys.argv
    (p/'observer.pid').write_text(str(os.getpid()))
    if os.environ['fault']=='no-log': sys.exit(72)
    os.write(1, %r)
    while True: signal.pause()
if sys.argv[1:5] != ['shell','am','instrument','-w']: sys.exit(88)
(p/'launch').write_text('once', encoding='ascii')
if os.environ['fault'] in ('timeout', 'cut'): time.sleep(60)
time.sleep(.3)
sys.exit(7 if os.environ['fault']=='original' else 0)
""" % (list(live.COMMAND[1:]), ENTER+b"\n"+SAMPLE+b"\n"))
            adb.chmod(0o700)
            snippet = 'set -euo pipefail; au_failed=0\n' + block + '\nprintf "%s %s\\n" "${animation_rc[*]}" "$au_failed"'
            env = dict(os.environ, PATH=f"{tmp}:{os.environ['PATH']}", script=str(HERE), out=str(tmp),
                       tp="test", api=api, au_bytes="1", fault=fault, cover_timeout="0.65")
            with subprocess.Popen(["bash", "-c", snippet], env=env, stdout=subprocess.PIPE,
                                  stderr=subprocess.PIPE, start_new_session=True) as proc:
                try:
                    if signal_worker:
                        end = time.monotonic()+3
                        while time.monotonic()<end and not (tmp/'cover-launch-live.txt').exists():
                            time.sleep(.01)
                        while time.monotonic()<end and (not (tmp/'launch').exists() or
                                b"ACTIVITY_WAIT" not in (tmp/'cover-launch-live.txt').read_bytes()):
                            time.sleep(.01)
                        self.assertIn(b"ACTIVITY_WAIT", (tmp/'cover-launch-live.txt').read_bytes())
                        os.killpg(proc.pid, signal.SIGTERM)
                    stdout, stderr = proc.communicate(timeout=4)
                finally:
                    if proc.poll() is None:
                        os.killpg(proc.pid, signal.SIGKILL)
                if not signal_worker:
                    self.assertEqual(proc.returncode, 0, stderr)
                    self.assertEqual(stdout.splitlines()[-1], expected, stderr)
                else:
                    self.assertNotEqual(proc.returncode, 0)
                self.assertTrue((tmp/"launch").exists())
            if api == "28" and fault != "no-log":
                self.assertIn(b"ACTIVITY_WAIT", (tmp/"cover-launch-live.txt").read_bytes())
            elif api != "28":
                self.assertFalse((tmp/"cover-launch-live.txt").exists())
            pid = tmp/"observer.pid"
            if pid.exists():
                path = Path("/proc") / pid.read_text() / "stat"
                end = time.monotonic()+1
                def running():
                    try:
                        return not path.read_text().split(") ")[1].startswith("Z ")
                    except FileNotFoundError:
                        return False
                while running() and time.monotonic()<end:
                    time.sleep(.01)
                self.assertFalse(running())

    def test_actual_shell_original_pass_failure_timeout_and_observer_failure(self):
        for api, fault, result in [("28","pass",b"0 0 0 0"), ("28","original",b"7 0 0 1"),
                                    ("28","no-log",b"0 0 0 0"), ("28","timeout",b"124 0 0 1"),
                                    ("21","original",b"7 0 0 1")]:
            with self.subTest(api=api,fault=fault):
                self.run_worker(api,fault,result)

    def test_signal_group_keeps_pre_cut_snapshot_and_no_live_observer(self):
        self.run_worker("28","cut",None,signal_worker=True)
