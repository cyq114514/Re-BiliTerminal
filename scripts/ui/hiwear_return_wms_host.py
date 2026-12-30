#!/usr/bin/env python3
"""Observational API30 HiWear return diagnosis, never an acceptance receipt.

Watch the *existing* ephemeral offline log, and only after the specific red
fixture signals its live lease, inspect the named WMS windows once. No new log
reader in the guest, no raw WMS bytes on disk/stdout, and no input or retry.
"""
import json
import os
from pathlib import Path
import re
import selectors
import shlex
import signal
import subprocess
import sys
import time

PKG = "com.RobinNotBad.BiliClient.re.test"
CLASS = "com.RobinNotBad.BiliClient."
NOTICE = PKG + "/" + CLASS + "activity.announcement.HiwearAnnouncementActivity"
OLD = PKG + "/" + CLASS + "hiwear.HiwearAccountActivity"
HEADER = "WINDOW MANAGER WINDOWS (dumpsys window windows)"
COMPLETE = "RB_HIWEAR_WMS_COMPLETE"
LIMIT = 128 * 1024
ENUMS = {"OLD_TITLE_NOT_LISTED", "OLD_TITLE_NO_SURFACE",
         "OLD_TITLE_SURFACE_NOT_SHOWN", "OLD_TITLE_SURFACE_SHOWN_ABOVE",
         "OLD_TITLE_SURFACE_SHOWN_BELOW"}
MARKER = re.compile(rb"I/HiwearWmsDiag\s*\(\s*([0-9]{1,10})\): (BEGIN|END) ([a-f0-9]{32})(?: ([A-Z_]+))?")
WINDOW = re.compile(r"  Window #([0-9]+) Window\{([a-f0-9]+) u0 ([^{}\r\n]+)\}:")


def require(ok):
    if not ok:
        raise ValueError("unverified diagnostic")


def single(block, prefix, pattern):
    hits = [line for line in block if line.lstrip().startswith(prefix)]
    require(len(hits) == 1)
    match = re.fullmatch(pattern, hits[0])
    require(match is not None)
    return match


def booleans(block):
    single(block, "mDisplayId", r"    mDisplayId=0(?: rootTaskId=[0-9]+)? mSession=.+ mClient=.+")
    uid = single(block, "mOwnerUid", r"    mOwnerUid=([0-9]+) showForAllUsers=(?:true|false) package="
                 + re.escape(PKG) + r" appop=.+")[1]
    attrs = single(block, "mAttrs", r"    mAttrs=\{.*")[0]
    require(re.findall(r" ty=([^ }]+)", attrs) == ["BASE_APPLICATION"])
    has = single(block, "mHasSurface", r"    mHasSurface=(true|false) isReadyForDisplay\(\)=(?:true|false) "
                 r"mWindowRemovalAllowed=(?:true|false)")[1] == "true"
    onscreen = single(block, "isOnScreen", r"    isOnScreen=(true|false)")[1] == "true"
    visible = single(block, "isVisible", r"    isVisible=(true|false)")[1] == "true"
    surfaces = [line for line in block if line.lstrip().startswith("Surface:")]
    shown = False
    if surfaces:
        require(len(surfaces) == 1 and has)
        shown = single(surfaces, "Surface:", r"      Surface: shown=(true|false) layer=-?[0-9]+ "
                       r"alpha=-?[0-9]+(?:\.[0-9]+)?(?:[Ee][+-]?[0-9]+)? rect=\(.+\) .+ transform=\(.+\)")[1] == "true"
    else:
        require(not has)
    flags = [line for line in block if line.lstrip().startswith("mAnimatingExit")]
    if flags:
        f = single(flags, "mAnimatingExit", r"    mAnimatingExit=(true|false) mRemoveOnExit=(true|false) "
                   r"mDestroying=(true|false) mRemoved=(true|false)")
        retirement = dict(zip(("animating_exit", "remove_on_exit", "destroying", "removed"),
                              (b == "true" for b in f.groups())))
    # WindowState prints this group only if any flag is true. An absent group
    # on a complete block means all false for this particular dumpsys schema.
    else:
        retirement = dict.fromkeys(("animating_exit", "remove_on_exit", "destroying", "removed"), False)
    require(has or not (onscreen or visible))
    require(not (retirement["animating_exit"] or retirement["destroying"]) or not visible)
    require(not retirement["destroying"] or not onscreen)
    return uid, {"has_surface": has, "surface_shown": shown, "on_screen": onscreen,
                 "visible": visible, **retirement}


def parse(raw):
    """Return an allowlisted category and boolean fields only, or UNKNOWN."""
    try:
        require(0 < len(raw) <= LIMIT and raw.endswith(b"\n"))
        lines = raw.decode("utf8").splitlines()
        require(lines and lines[0] == HEADER and lines.count(HEADER) == 1 and
                lines[-1] == COMPLETE and lines.count(COMPLETE) == 1)
        require(not any(x in raw for x in (b"DUMP TIMEOUT", b"Permission Denial",
                                           b"Bad window command", b"Error dumping")))
        footers = [i for i, l in enumerate(lines) if l.startswith("  mGlobalConfiguration=")]
        require(len(footers) == 1)
        footer = footers[0]
        single(lines[footer:], "mInTouchMode", r"  mInTouchMode=(true|false)")
        headers = [(i, WINDOW.fullmatch(l)) for i, l in enumerate(lines)
                   if l.lstrip().startswith("Window #")]
        require(1 <= len(headers) <= 2 and all(m and i < footer for i, m in headers))
        require(headers[0][0] == 1)
        found = {}
        object_ids = set()
        uids = set()
        for n, (i, match) in enumerate(headers):
            require(int(match[1]) == n)
            require(match[2] not in object_ids)
            object_ids.add(match[2])
            title = match[3].removesuffix(" EXITING")
            require(title in (NOTICE, OLD) and title not in found)
            upper = headers[n + 1][0] if n + 1 < len(headers) else footer
            block = []
            ended = False
            for line in lines[i + 1:upper]:
                if line.lstrip().startswith("Window #"):
                    raise ValueError("unexpected window header")
                if line and not line.startswith("    "):
                    ended = True
                if not ended:
                    block.append(line)
                # No second selected header or re-entry into another four-space
                # WindowState section: only the final global footer is ignored.
            require(not ended or n == len(headers) - 1)
            uid, state = booleans(block)
            uids.add(uid)
            require(match[3].endswith(" EXITING") == state["animating_exit"])
            found[title] = (n, state)
        require(NOTICE in found and len(uids) == 1)
        n, notice = found[NOTICE]
        require(all(notice[k] for k in ("has_surface", "surface_shown", "on_screen", "visible")))
        if OLD not in found:
            return {"status": "OLD_TITLE_NOT_LISTED", "old_title_listed": False}
        o, old = found[OLD]
        above = o < n
        if not old["has_surface"]:
            status = "OLD_TITLE_NO_SURFACE"
        elif not old["surface_shown"]:
            status = "OLD_TITLE_SURFACE_NOT_SHOWN"
        else:
            status = "OLD_TITLE_SURFACE_SHOWN_ABOVE" if above else "OLD_TITLE_SURFACE_SHOWN_BELOW"
        return {"status": status, "old_title_listed": True, "old_above_notice": above,
                **{"old_" + k: v for k, v in old.items()}}
    except (ValueError, UnicodeError, IndexError):
        return {"status": "UNKNOWN"}


def command(argv, seconds, cap=LIMIT):
    """Host-owned deadline and byte cap; timeout is also an independent guard.
    Never print partial output/stderr, and never leak a subprocess on error.
    A remote Binder service may continue its own work; no atomic WMS claim.
    """
    deadline = time.monotonic() + seconds
    p = subprocess.Popen(["timeout", "-k", "0.2", str(seconds), *argv],
                         stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, start_new_session=True)
    try:
        out = bytearray()
        with selectors.DefaultSelector() as sel:
            fd = p.stdout.fileno()
            os.set_blocking(fd, False)
            sel.register(fd, selectors.EVENT_READ)
            while True:
                left = deadline - time.monotonic()
                require(left > 0 and sel.select(left))
                part = os.read(fd, min(8192, cap + 1 - len(out)))
                if not part:
                    break
                out.extend(part)
                require(len(out) <= cap)
        require(p.wait(timeout=max(0., deadline - time.monotonic())) == 0)
        require(time.monotonic() < deadline)
        return bytes(out)
    finally:
        # GNU timeout isolates its command in the same process group. Even if
        # this watcher is terminated, that outer timeout bounds the ADB client.
        try:
            os.killpg(p.pid, signal.SIGKILL)
        except ProcessLookupError:
            pass
        p.stdout.close()
        p.wait(timeout=.5)


def inspect(serial, nonce, stopped, run=command):
    require(serial == "emulator-5554" and re.fullmatch(r"[a-f0-9]{32}", nonce))
    adb = ["adb", "-s", serial, "shell", "-T", "-n"]
    active = "files/.hiwear-wms-" + nonce + ".active"
    ack = "files/.hiwear-wms-" + nonce + ".ack"
    tmp = ack + ".tmp"
    try:
        require(not stopped.exists())
        lease = "timeout -k 1 1 run-as " + PKG + " test -f " + active
        # Check the lease on the guest itself immediately before and after the
        # named dump. A late/retired request cannot furnish a complete sentinel.
        # These are ordered checks, not a claim of indivisible WMS sampling.
        dump = (lease + " && timeout -k 1 1.2 dumpsys -t 1 window " + PKG
                + "/ && " + lease + " && printf '\\n" + COMPLETE + "\\n'")
        data = parse(run(adb + [dump], 1.9))
        require(data["status"] in ENUMS and not stopped.exists())
        # One atomic, test-private synthetic ACK; only while request is live.
        # Nonce/status/path are fixed grammar; no values from the raw dump.
        status = data["status"]
        script = (f"test -f {active} && test ! -e {ack} && test ! -e {tmp} "
                  f"&& umask 077 && printf '%s\\n' '{nonce} {status}' > {tmp} "
                  f"&& test -f {active} && mv {tmp} {ack}")
        run(adb + ["timeout -k 1 1 run-as " + PKG + " sh -c " + shlex.quote(script)], .75, 64)
        return data
    except (ValueError, OSError, subprocess.SubprocessError):
        return {"status": "UNKNOWN"}


def watch(raw, output, serial, nonce, capture, stopped, inspect_once=inspect, wait_seconds=1655):
    require(serial == "emulator-5554" and re.fullmatch(r"[a-f0-9]{32}", nonce)
            and re.fullmatch(r"[A-Za-z0-9]{6}", capture))
    start, finish, invalid, result, drained = None, None, False, {"status": "UNKNOWN"}, False
    pending = bytearray()
    skip_line = False
    drain_seen = time.monotonic() + wait_seconds
    with raw.open("rb", buffering=0) as stream:
        while time.monotonic() < drain_seen:
            part = stream.read(8192)
            if not part:
                # The already-existing private live collector is drained by
                # its original owner. Do not start a second log source.
                time.sleep(.025)
                continue
            for fragment in part.splitlines(keepends=True):
                if not skip_line:
                    pending.extend(fragment)
                    if len(pending) > 16384:
                        invalid = True
                        skip_line = True
                        pending.clear()
                if not fragment.endswith(b"\n"):
                    continue
                if skip_line:
                    skip_line = False
                    continue
                line = bytes(pending).rstrip(b"\r\n")
                pending.clear()
                if re.fullmatch(rb"I/RBOfflineHarness\s*\(\s*[0-9]+\): RB_OFFLINE_CAPTURE_DRAIN:"
                                + capture.encode("ascii"), line):
                    drained = True
                    break
                if b"/HiwearWmsDiag" not in line:
                    continue
                m = MARKER.fullmatch(line)
                if not m or m[3].decode("ascii") != nonce:
                    invalid = True
                    continue
                if m[2] == b"BEGIN" and not m[4] and start is None and finish is None and not invalid:
                    start = m[1]  # in-memory correlation only; no PID in output
                    result = inspect_once(serial, nonce, stopped)
                elif m[2] == b"END" and start == m[1] and finish is None and m[4]:
                    finish = m[4].decode("ascii")
                else:
                    invalid = True
            if drained:
                break
    receipt = {"diagnostic_only": True, "status": "UNKNOWN"}
    if drained and not invalid and start is None and finish is None:
        receipt["status"] = "NOT_REQUESTED"
    elif drained and not invalid and start is not None and result["status"] in ENUMS and finish == result["status"]:
        receipt.update(result)
    temp = output.with_suffix(".tmp")
    try:
        with temp.open("x", encoding="ascii") as dest:
            json.dump(receipt, dest, sort_keys=True)
        os.replace(temp, output)
    finally:
        temp.unlink(missing_ok=True)


def terminated(_signum, _frame):
    raise SystemExit(0)


if __name__ == "__main__":
    signal.signal(signal.SIGTERM, terminated)
    try:
        require(len(sys.argv) == 7)
        watch(Path(sys.argv[1]), Path(sys.argv[2]), sys.argv[3], sys.argv[4], sys.argv[5], Path(sys.argv[6]))
    except (ValueError, OSError, subprocess.SubprocessError):
        # Never expose raw content or paths through traceback/logs.
        sys.exit(1)
