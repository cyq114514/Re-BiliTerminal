"""Untimed hints from the existing private API26 log. Never probe adb or infer a reboot or cause."""
import os
import re
import stat
import sys

UNKNOWN = "UNKNOWN"
# Untrusted logcat hints only. No message bodies, arbitrary tags or PIDs are exported.
# Note: boot-pipe emits periodic 60s "/dev/random" heartbeats during normal passing
# API26 runs (verified on run 53179696960) and is intentionally excluded here.
SIGNALS = {
    "audit1": rb"auditd *\( *[1-9]\d{0,6}\): [^\n]{0,100}audit\(0\.0:1\):",
    "init4": rb"init *\( *1\): [^\n]{0,100}audit\(0\.0:4\):",
    "vold": rb"vold *\( *[1-9]\d{0,6}\): Vold [0-9.]+ .*firing up",
    "qemu_props": rb"qemu-props *\( *[1-9]\d{0,6}\): ",
}
# Fixed system/native fault signatures exported as fixed names only; matched
# bytes, package names, addresses and PIDs never leave here.
# Prefix "pre_" is used only when a real boot-start boundary exists in the same
# stream; prefix "tail_" is used when the stream ended/truncated without a new
# boot-start line (the common case when adbd disconnects on guest reset).
FAULT_SIGNALS = {
    "system_fatal": rb"E/AndroidRuntime *\( *[1-9]\d{0,6}\): \*\*\* FATAL EXCEPTION IN SYSTEM PROCESS",
    "watchdog": rb"[EW]/Watchdog *\( *[1-9]\d{0,6}\): \*\*\* WATCHDOG KILLING SYSTEM PROCESS",
    "rescue": rb"[VDIWEF]/RescueParty *\( *[1-9]\d{0,6}\): ",
    "service_reboot": rb"[VDIWEF]/init *\( *1\): [^\n]{0,160}[Rr]ebooting",
    "lmk": rb"[VDIWEF]/(?:lowmemorykiller|lmkd) *\( *[1-9]\d{0,6}\): [^\n]{0,80}[Kk]ill",
    "native_fatal": rb"[VDIWEF]/libc *\( *[1-9]\d{0,6}\): Fatal signal",
}
FAULT_WINDOW = 256 * 1024


def _bounded_window(buf, end, limit):
    start = max(0, end - limit)
    window = buf[start:end]
    if start > 0 and buf[start - 1:start] != b"\n":
        window = window.partition(b"\n")[2]
    return window


def scan(path, session, boundary):
    # States describe this bounded private-file scan only. COMPLETE plus
    # UNKNOWN means no recognized hint in the inspected window, not that a
    # reboot or a fault has been disproved (the reader may have disconnected).
    # Never export paths, exceptions, file sizes, offsets or raw log lines.
    if not re.fullmatch("[A-Za-z0-9]{6}", session) or not re.fullmatch(r"[0-9]+:[0-9]+:[0-9]+", boundary):
        return UNKNOWN, "INVALID_BINDING"
    device, inode, offset = map(int, boundary.split(":"))
    # Require one stable, complete bounded file. Never infer uniqueness
    # from separate head/tail slices of a live or truncated stream.
    limit = 32 * 1024 * 1024
    with os.fdopen(os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK), "rb") as stream:
        before = os.fstat(stream.fileno())
        if not stat.S_ISREG(before.st_mode) or (before.st_dev, before.st_ino) != (device, inode):
            return UNKNOWN, "INVALID_BINDING"
        if before.st_size > limit:
            return UNKNOWN, "SIZE_LIMIT"
        if not 0 < offset < before.st_size:
            return UNKNOWN, "INVALID_RANGE"
        data = stream.read(before.st_size)
        if len(data) != before.st_size or not data.endswith(b"\n"):
            return UNKNOWN, "INCOMPLETE_DATA"
        marker = b"RB_OFFLINE_CAPTURE_READY"
        if data.count(marker) != 1:
            return UNKNOWN, "INVALID_MARKER"
        ready = re.search(rb"(?m)^I/RBOfflineHarness *\( *[1-9]\d{0,6}\): " + marker +
                          b":" + session.encode() + rb"\r?\n", data)
        if not ready or ready.end() > offset:
            return UNKNOWN, "INVALID_MARKER"
        start = max(offset, len(data) - 524288)
        tail = data[start:]
        if data[start-1:start] != b"\n":
            tail = tail.partition(b"\n")[2]
        matches = [(re.search(rb"(?m)^[VDIWEF]/" + pattern, tail), name)
                   for name, pattern in SIGNALS.items()]
        boot_hits = [name for found, name in matches if found]
        boundaries = [found.start() for found, _ in matches if found]
        if boundaries:
            window = _bounded_window(tail, min(boundaries), FAULT_WINDOW)
            fault_prefix = "pre_"
        else:
            window = _bounded_window(tail, len(tail), FAULT_WINDOW)
            fault_prefix = "tail_"
        fault_hits = [fault_prefix + name for name, pattern in FAULT_SIGNALS.items()
                      if re.search(rb"(?m)^" + pattern, window)]
        for after in (os.fstat(stream.fileno()), os.stat(path, follow_symlinks=False)):
            if (not os.path.samestat(before, after) or before.st_size != after.st_size
                    or before.st_mtime_ns != after.st_mtime_ns or before.st_ctime_ns != after.st_ctime_ns):
                return UNKNOWN, "SNAPSHOT_CHANGED"
    return ",".join(boot_hits + fault_hits) or UNKNOWN, "COMPLETE"


def hints(path, session, boundary):
    return scan(path, session, boundary)[0]


if __name__ == "__main__":
    args = sys.argv[1:]
    with_state = args[:1] == ["--scan-state"]
    if with_state:
        args = args[1:]
    try:
        result, state = scan(*args)
    except (OSError, ValueError):
        result, state = UNKNOWN, "READ_ERROR"
    if with_state:
        print(result, state)
    else:
        print(result)
