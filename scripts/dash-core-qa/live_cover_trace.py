"""Passive API28 launch diagnostics. Never decide a test result; never store raw logs."""
import os
import re
import selectors
import signal
import subprocess
import sys
import time

from device_budget import LAUNCH, WORK_SECONDS

# logcat -v threadtime (Android 9, main buffer). Bind the self-reported PID
# to the logging PID. TID distinguishes the observer from the runner.
HEADER = re.compile(rb"[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2}:[0-9]{2}\.[0-9]{3} +([1-9][0-9]{0,9}) +([1-9][0-9]{0,9}) I AU-Phase *: (.+)")
LEASE = re.compile(rb" pid=([1-9][0-9]{0,9}) intent=(-?[0-9]{1,10}) native=(-?[0-9]{1,10}) queue=([0-9]{1,19}) generation=([0-9]{1,10}) ")
MAX_LINE, MAX_INPUT, MAX_ROWS = 384, 256 * 1024, 32
COMMAND = ("adb", "-s", "emulator-5554", "logcat", "-b", "main", "-v", "threadtime", "-s", "AU-Phase:I", "*:S")


def sanitize(line):
    head = HEADER.fullmatch(line)
    if head and LAUNCH.fullmatch(head[3]):
        lease = LEASE.search(head[3])
        if lease and lease[1] == head[1]:
            return lease.groups(), head[3], b"log_tid=" + head[2] + b" " + head[3]
    return None


def capture(source, stop, output):
    # Neither an incomplete line nor a valid-looking suffix of an overlong line
    # may be promoted. Commit each complete record immediately, even at cutoff.
    tail, discard, count, total = b"", False, 0, 0
    owner = None
    deadline = time.monotonic() + WORK_SECONDS
    with selectors.DefaultSelector() as poll:
        poll.register(source, selectors.EVENT_READ, "log")
        poll.register(stop, selectors.EVENT_READ, "stop")
        while count < MAX_ROWS and total < MAX_INPUT:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                return
            ready = poll.select(remaining)
            for key, _ in ready:
                if key.data == "stop":
                    # The controlling shell only closes this pipe; it never writes.
                    return
                chunk = os.read(key.fd, min(8192, MAX_INPUT - total))
                if not chunk:
                    return
                total += len(chunk)
                parts = chunk.split(b"\n")
                for part in parts[:-1]:
                    line = tail + part
                    if not discard and len(line) <= MAX_LINE:
                        parsed = sanitize(line)
                        if parsed is not None and owner is None:
                            if parsed[1].startswith(b"launch=ENTER_SEND ") and parsed[1].endswith(b"runner=NA main=NA"):
                                owner = parsed[0]
                        if parsed is not None and owner == parsed[0]:
                            row = parsed[2]
                            output.write(b"host_seen_ns=%d " % time.monotonic_ns() + row + b"\n")
                            count += 1
                            if count == MAX_ROWS:
                                return
                    tail, discard = b"", False
                last = parts[-1]
                if not discard:
                    if len(tail) + len(last) <= MAX_LINE:
                        tail += last
                    else:
                        tail, discard = b"", True


def main(path):
    # Same supervised process group as instrumentation. The pipe's write end is
    # not inherited by the reader or adb. Normal close and worker timeout are
    # independent of instrumentation stdout and never add a wait to that call.
    with open(path, "xb", buffering=0) as output:
        def stopped(_sig, _frame):
            raise InterruptedError("observer stopped")
        for sig in (signal.SIGHUP, signal.SIGINT, signal.SIGTERM):
            signal.signal(sig, stopped)
        child = subprocess.Popen(COMMAND, stdin=subprocess.DEVNULL,
                                 stdout=subprocess.PIPE, stderr=subprocess.DEVNULL)
        try:
            capture(child.stdout, sys.stdin, output)
        finally:
            child.stdout.close()
            child.kill()
            child.wait()


if __name__ == "__main__":
    try:
        main(sys.argv[1])
    except (OSError, ValueError):
        sys.exit(1)  # Missing/partial diagnostic only; no effect on test status.
