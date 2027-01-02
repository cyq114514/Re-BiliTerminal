"""Pre-install readiness and bounded teardown for the CI-owned DASH TLS origin."""
import http.client
import json
import os
from pathlib import Path
import select
import signal
import ssl
import sys
import time


class GuardFailure(Exception):
    """Only fixed, local categories are safe to report."""


def require(condition, category):
    if not condition:
        raise GuardFailure(category)


def probe(context, media, track, identity, poll):
    # Direct loopback only. No environment proxy, redirect or system CA fallback.
    conn = http.client.HTTPSConnection("127.0.0.1", 18726, context=context, timeout=1)
    try:
        # Retry only a refused initial connect, before sending any HTTP request.
        for attempt in range(25):
            require(not poll.poll(0), "origin-exited")
            try:
                conn.connect()
                break
            except ConnectionRefusedError:
                if track != "video" or attempt == 24:
                    raise
                time.sleep(.5)
        conn.request("GET", f"/cdn/{track}.mp4", headers={"Range": "bytes=0-1"})
        with conn.getresponse() as reply:
            headers = reply.headers
            require(reply.status == 206 and not headers.get_all("Transfer-Encoding")
                    and headers.get_all("Content-Length") == ["2"]
                    and headers.get_all("Content-Type") == [track + "/mp4"]
                    and headers.get_all("Content-Range") == [f"bytes 0-1/{identity['bytes']}"]
                    and headers.get_all("ETag") == ['"' + identity["sha256"] + '"'],
                    "invalid-range-or-identity")
            with (media / (track + ".mp4")).open("rb") as original:
                data = reply.read(3)
                require(len(data) == 2 and data == original.read(2), "wrong-body")
    finally:
        conn.close()


def deadline(*_):
    raise GuardFailure("readiness-deadline")


def ready(priv, out, poll):
    signal.signal(signal.SIGALRM, deadline)
    signal.alarm(15)  # shared ceiling, including slow TLS or a trickling response
    try:
        context = ssl.create_default_context(cafile=str(priv / "ca.crt"))
        info = json.loads((out / "fixture.json").read_text())
        for track in ("video", "audio"):
            try:
                probe(context, priv / "media", track, info[track], poll)
            except Exception as exc:
                reason = str(exc) if isinstance(exc, GuardFailure) else type(exc).__name__
                raise GuardFailure(track + "-" + reason) from exc
        require(not poll.poll(0), "origin-exited")
    finally:
        signal.alarm(0)


def exited(poll, timeout_ms):
    events = poll.poll(timeout_ms)
    if not events:
        return False
    require(len(events) == 1 and events[0][1] & select.POLLIN, "unverified-stop")
    return True


def guard(action, pid, priv, out):
    # Pin the task before checking ownership. Never send a signal by numeric PID
    # or port, even if the server exits between inspection and teardown.
    fd = os.pidfd_open(pid)
    try:
        proc = Path("/proc") / str(pid)
        expected = [str(Path(__file__).with_name("fixture.py")), "serve", priv + "/media",
                    "--port", "18726", "--trace", out + "/origin.jsonl",
                    "--cert", priv + "/s.crt", "--key", priv + "/s.key"]
        require(f"PPid:\t{os.getppid()}" in (proc / "status").read_text().splitlines()
                and (proc / "exe").samefile(sys.executable)
                and (proc / "cmdline").read_bytes().split(b"\0")[1:] ==
                [os.fsencode(arg) for arg in expected] + [b""], "unverified-owner")
        poll = select.poll()
        poll.register(fd, select.POLLIN)
        if action == "readiness":
            ready(Path(priv), Path(out), poll)
            return
        require(action == "stop", "unknown-action")
        signal.pidfd_send_signal(fd, signal.SIGTERM)
        if not exited(poll, 2000):
            signal.pidfd_send_signal(fd, signal.SIGKILL)
            require(exited(poll, 1000), "stop-timeout")
            raise GuardFailure("forced-stop")
    finally:
        os.close(fd)


if __name__ == "__main__":
    action, pid, priv, out = sys.argv[1:]
    try:
        guard(action, int(pid), priv, out)
    except Exception as exc:
        reason = str(exc) if isinstance(exc, GuardFailure) else type(exc).__name__
        sys.exit(f"DASH_ORIGIN {action} failed: {reason}")
