"""Untimed hints from the existing private API26 log. Never probe adb or infer a reboot."""
import os
import re
import stat
import sys

UNKNOWN = "UNKNOWN"
# Untrusted logcat hints only. No message bodies, arbitrary tags or PIDs are exported.
SIGNALS = {
    "audit1": rb"auditd *\( *[1-9]\d{0,6}\): [^\n]{0,100}audit\(0\.0:1\):",
    "init4": rb"init *\( *1\): [^\n]{0,100}audit\(0\.0:4\):",
    "vold": rb"vold *\( *[1-9]\d{0,6}\): Vold [0-9.]+ .*firing up",
    "qemu_props": rb"qemu-props *\( *[1-9]\d{0,6}\): ",
    "boot_pipe": rb"boot-pipe *\( *[1-9]\d{0,6}\): ",
}


def hints(path, session, boundary):
    if not re.fullmatch("[A-Za-z0-9]{6}", session) or not re.fullmatch(r"[0-9]+:[0-9]+:[0-9]+", boundary):
        return UNKNOWN
    device, inode, offset = map(int, boundary.split(":"))
    # Require one stable, complete bounded file. Never infer uniqueness
    # from separate head/tail slices of a live or truncated stream.
    limit = 32 * 1024 * 1024
    with os.fdopen(os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK), "rb") as stream:
        before = os.fstat(stream.fileno())
        if (not stat.S_ISREG(before.st_mode) or (before.st_dev, before.st_ino) != (device, inode)
                or not 0 < offset < before.st_size <= limit):
            return UNKNOWN
        data = stream.read(before.st_size)
        if len(data) != before.st_size or not data.endswith(b"\n"):
            return UNKNOWN
        marker = b"RB_OFFLINE_CAPTURE_READY"
        if data.count(marker) != 1:
            return UNKNOWN
        ready = re.search(rb"(?m)^I/RBOfflineHarness *\( *[1-9]\d{0,6}\): " + marker +
                          b":" + session.encode() + rb"\r?\n", data)
        if not ready or ready.end() > offset:
            return UNKNOWN
        start = max(offset, len(data) - 524288)
        tail = data[start:]
        if data[start-1:start] != b"\n":
            tail = tail.partition(b"\n")[2]
        for after in (os.fstat(stream.fileno()), os.stat(path, follow_symlinks=False)):
            if (not os.path.samestat(before, after) or before.st_size != after.st_size
                    or before.st_mtime_ns != after.st_mtime_ns or before.st_ctime_ns != after.st_ctime_ns):
                return UNKNOWN
    return ",".join(name for name, pattern in SIGNALS.items()
                    if re.search(rb"(?m)^[VDIWEF]/" + pattern, tail)) or UNKNOWN


if __name__ == "__main__":
    try:
        print(hints(*sys.argv[1:]))
    except (OSError, ValueError):
        print(UNKNOWN)
