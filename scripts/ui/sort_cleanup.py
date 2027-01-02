"""Bounded, identity-checked cleanup of the one child emulator of a repro shell."""
import os
import select
import signal
import sys
from pathlib import Path


def identity(pid, parent):
    try:
        raw = Path(f"/proc/{pid}/stat").read_bytes()
    except FileNotFoundError:
        return None
    # /proc stat's comm can itself contain spaces and parentheses.
    fields = raw.rsplit(b") ", 1)[1].split()
    if int(fields[1]) != parent:
        raise ValueError("foreign parent")
    return fields[19].decode("ascii")  # field 22, starttime ticks


def supported():
    if not hasattr(os, "pidfd_open") or not hasattr(signal, "pidfd_send_signal"):
        raise RuntimeError("pidfd unavailable")
    os.close(os.pidfd_open(os.getpid()))


def stop(pid, parent, birth):
    if not birth.isdecimal():
        # A child that failed before we established identity is never signalled.
        if identity(pid, parent) is None:
            return "ALREADY_EXITED"
        raise ValueError("unverified start time")
    try:
        fd = os.pidfd_open(pid)
    except ProcessLookupError:
        return "ALREADY_EXITED"
    try:
        actual = identity(pid, parent)
        if actual is None:
            return "ALREADY_EXITED"
        if actual != birth:
            raise ValueError("identity changed")
        poll = select.poll()
        poll.register(fd, select.POLLIN)
        if poll.poll(0):
            return "ALREADY_EXITED"
        for sig, budget, label in ((signal.SIGTERM, 8000, "TERM_EXIT"),
                                   (signal.SIGKILL, 3000, "KILL_EXIT")):
            try:
                signal.pidfd_send_signal(fd, sig)
            except ProcessLookupError:
                return "ALREADY_EXITED"
            if poll.poll(budget):
                return label
        raise TimeoutError("owned emulator still live")
    finally:
        os.close(fd)


if __name__ == "__main__":
    try:
        if sys.argv[1:] == ["supported"]:
            supported()
        elif len(sys.argv) == 4 and sys.argv[1] == "identity":
            print(identity(int(sys.argv[2]), int(sys.argv[3])) or "")
        elif len(sys.argv) == 5 and sys.argv[1] == "stop":
            print(stop(int(sys.argv[2]), int(sys.argv[3]), sys.argv[4]))
        else:
            raise ValueError("unknown operation")
    except (OSError, ValueError, RuntimeError, TimeoutError):
        print("CLEANUP_UNVERIFIED", file=sys.stderr)
        raise SystemExit(1)
