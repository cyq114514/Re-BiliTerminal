"""One-shot, app-owned API19 evidence over a private host Unix/guest abstract socket.

No guest shell staging (stock emulator adbd is root and has no unroot service).
Only the existing signed-out test app reads its fixed synthetic sources. The
ADB daemon is a socket relay, not file reader or authorization.
"""
import os
import re
import secrets
import selectors
import socket
import stat
import struct
import subprocess
import tempfile
import time
from pathlib import Path
import hashlib
import json
import sys
from contextlib import contextmanager

APP = "com.RobinNotBad.BiliClient.re.test"
SERIAL = "emulator-5554"
MAX_BYTES = 4 * 1024 * 1024
MAX_TRANSCRIPT = 512 * 1024
SIZES = (32767, 32768, 32769, 65535, 65536, 65537)
SUFFIXES = ("hud-135", "hud-148", "hud-150", "wheel-102-off", "wheel-102-on", "wheel-113-off",
            "wheel-113-on", "wheel-113-rotated-on", "fan-102-off", "fan-102-on", "fan-113-off",
            "fan-113-on", "fan-113-rotated-on")
SHOTS = tuple(
    f"qookie-{width}x240-{dpi}-{suffix}.png"
    for width in (240, 320) for dpi in (160, 288) for suffix in SUFFIXES
) + tuple(
    f"qookie-window-240x240-288-hud-{r}{suffix}.png"
    for r in (135, 148, 150) for suffix in ("", "-seek-0", "-seek-25", "-seek-75", "-seek-100")
) + tuple(f"qookie-240x240-288-{style}-113-default-10-on.png" for style in ("wheel", "fan"))
PREFLIGHT = tuple(f"bytes-{n}.bin" for n in SIZES)
MARKER = "LEGACY_QOOKIE_SOURCE"
# KitKat am execs app_process via the old PTY shell (stdout and stderr share
# the slave). AOSP 4.4.4_r2 bionic linker.cpp emits this exact loader warning;
# the identical line was observed in this API19 job's preceding PM commands.
# It may be a single pre-run prefix, never a runner receipt or a generic filter.
KITKAT_LIBDVM_LINKER_PREFIX = ("WARNING: linker: libdvm.so has text relocations. "
                               "This is wasting memory and is a security risk. Please fix.")
ADB = ["adb", "-s", SERIAL]

RUNNER = APP + ".test/com.RobinNotBad.BiliClient.ui.KitkatWatchUiDeviceTest"
MAX_TOTAL = 69 * MAX_BYTES
REQUEST = b"RBQREQ01"
DATA = b"RBQDATA1"
DONE = b"RBQEND01"
ACK = b"RBQACK01"
META = b"REBILI_APP_META"
OWNER = re.compile(rb"uid=([0-9]+)(?:\([A-Za-z0-9_.-]+\))? "
                   rb"gid=([0-9]+)(?:\([A-Za-z0-9_.-]+\))?"
                   rb"(?: groups=[0-9A-Za-z_.(),-]+)?(?: context=[0-9A-Za-z_:,.-]+)?")


class SocketFailure(Exception):
    def __init__(self, stage, name=None, payload=None):
        super().__init__(stage)
        self.stage, self.name, self.payload = stage, name, payload


def need(ok, stage, name=None, payload=None):
    if not ok:
        raise SocketFailure(stage, name, payload)


def command(args, stage, *, run=subprocess.run, bound=1024, timeout=12):
    try:
        proc = run(ADB + args, stdin=subprocess.DEVNULL, stdout=subprocess.PIPE,
                   stderr=subprocess.PIPE, timeout=timeout, check=False)
    except (OSError, subprocess.SubprocessError):
        if stage == "forward-list":
            print("Qookie forward-list diagnostic command-failed", file=sys.stderr)
        raise SocketFailure(stage) from None
    okay = proc.returncode == 0 and not proc.stderr and len(proc.stdout) <= bound
    if not okay and stage == "forward-list":
        print("Qookie forward-list diagnostic " + json.dumps({
            "hostExitZero": proc.returncode == 0, "stderrEmpty": not proc.stderr,
            "stdoutBounded": len(proc.stdout) <= bound
        }, sort_keys=True), file=sys.stderr)
    need(okay, stage)
    return proc.stdout


def lines(raw, stage):
    raw = raw.replace(b"\r\n", b"\n")
    need(raw.endswith(b"\n") and b"\r" not in raw, stage)
    return raw[:-1].split(b"\n")


def meta(command_text, stage, run, deadline):
    # Only fixed app-owned metadata, never data reads or caller paths.
    remain = deadline - time.monotonic()
    need(remain > 0, "app-meta-deadline")
    raw = command(["shell", f"run-as {APP} {command_text} && echo REBILI_APP_META"],
                  stage, run=run, timeout=min(12, remain))
    rows = lines(raw, stage)
    if len(rows) != 2 or rows[1] != META:
        print("Qookie app metadata framing " + json.dumps({
            "stage": stage, "lines": len(rows), "markers": sum(line == META for line in rows),
            "markerLast": bool(rows and rows[-1] == META),
            "controlLines": sum(any(byte < 32 or 127 <= byte <= 159 for byte in line) for line in rows),
            "exactPlatformWarnings": sum(line == KITKAT_LIBDVM_LINKER_PREFIX.encode("ascii") for line in rows),
        }, sort_keys=True), file=sys.stderr)
        raise SocketFailure(stage)
    return rows[0]


def inventory(mode, records):
    expected = PREFLIGHT if mode == "preflight" else SHOTS if mode == "capture" else ()
    need(bool(expected) and tuple(records) == expected, "socket-inventory")
    total = 0
    for name, (length, sha) in records.items():
        need(type(length) is int and 0 < length <= MAX_BYTES and
             isinstance(sha, str) and re.fullmatch(r"[a-f0-9]{64}", sha), "socket-metadata", name)
        total += length
    need(total <= MAX_TOTAL, "socket-total")
    return expected


def metadata_witness(mode, records, *, run=subprocess.run, expected_uid=None):
    expected = inventory(mode, records)
    deadline = time.monotonic() + 90
    row = meta("id", "app-owner-id", run, deadline)
    owner = OWNER.fullmatch(row)
    app_range = bool(owner is not None and re.fullmatch(rb"[1-9][0-9]{4}", owner[1]) and
                     10000 <= int(owner[1]) <= 19999)
    same_group = bool(owner is not None and owner[1] == owner[2])
    if not (app_range and same_group):
        print("Qookie app identity diagnostic " + json.dumps({
            "idShape": owner is not None, "appUidRange": app_range, "primaryGroupMatches": same_group
        }, sort_keys=True), file=sys.stderr)
        raise SocketFailure("app-owner-id")
    uid = owner[1]
    need(expected_uid is None or uid == expected_uid, "app-owner-changed")
    directory = "qookie-transfer-fixture" if mode == "preflight" else "qookie-geometry"
    path = "files/" + directory

    def witness(source, name, mode_bits, size=None):
        row = meta("ls -ldn " + source, "app-meta-framing", run, deadline)
        pattern = (rb"([^ ]+) +([0-9]+) +([0-9]+) +" +
                   (b"" if size is None else rb"([0-9]+) +") +
                   rb"[0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2} " +
                   re.escape(name.encode("ascii")))
        found = re.fullmatch(pattern, row)
        mode_ok = bool(found is not None and found[1] == mode_bits)
        owner_ok = bool(found is not None and found[2] == found[3] == uid)
        size_ok = (size is None or bool(found is not None and
                   re.fullmatch(rb"[1-9][0-9]{0,6}", found[4]) and int(found[4]) == size))
        if not (found is not None and mode_ok and owner_ok and size_ok):
            print("Qookie app source metadata diagnostic " + json.dumps({
                "directory": size is None, "listingShape": found is not None,
                "modeMatches": mode_ok, "ownerMatches": owner_ok, "sizeMatches": size_ok
            }, sort_keys=True), file=sys.stderr)
        need(found is not None, "app-meta-listing")
        need(mode_ok, "app-meta-mode")
        need(owner_ok, "app-meta-owner")
        need(size_ok, "app-meta-size")

    witness(path, directory, b"drwx------")
    for name in expected:
        filename = name if mode == "preflight" else name + ".b64"
        witness(path + "/" + filename, filename, b"-rw-------", records[name][0])
    print(f"Qookie app metadata verified phase={'before' if expected_uid is None else 'after'} "
          f"sources={len(expected)}", flush=True)
    return uid


PRODUCER_RECEIPTS = {
    "preflight": "qookie-transfer-preflight.txt",
    "capture": "legacy-resources-100.txt",
}
READ_EVIDENCE = frozenset(PRODUCER_RECEIPTS.values()) | {"isolation.txt", "qookie-transfer-preflight.json"}
WRITE_EVIDENCE = frozenset(SHOTS) | {"qookie-transfer-preflight.json",
                                    "qookie-transfer-preflight-runner.txt",
                                    "qookie-transfer-capture-runner.txt"}


def inode(st):
    return st.st_dev, st.st_ino, st.st_uid


@contextmanager
def evidence_directory(out):
    """Open only the exact host CI evidence root; operations use its dirfd."""
    fd = None
    try:
        expected = Path.cwd().resolve(strict=True) / "legacy-evidence"
        need(Path(out).absolute() == expected, "socket-evidence-dir")
        before = expected.lstat()
        need(stat.S_ISDIR(before.st_mode) and before.st_uid == os.getuid() and
             expected.resolve(strict=True) == expected, "socket-evidence-dir")
        fd = os.open(expected, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW | os.O_CLOEXEC)
        opened = os.fstat(fd)
        need(stat.S_ISDIR(opened.st_mode) and inode(opened) == inode(before), "socket-evidence-dir")
    except OSError:
        if fd is not None:
            os.close(fd)
        raise SocketFailure("socket-evidence-dir") from None
    except SocketFailure:
        if fd is not None:
            os.close(fd)
        raise
    try:
        yield expected, fd
    finally:
        os.close(fd)


def read_regular_at(root_fd, name, limit, stage):
    fd = None
    try:
        before = os.stat(name, dir_fd=root_fd, follow_symlinks=False)
        need(stat.S_ISREG(before.st_mode) and before.st_uid == os.getuid() and before.st_nlink == 1, stage)
        # O_NONBLOCK prevents a replaced FIFO from blocking before fstat;
        # O_NOFOLLOW and inode comparison prevent following a substituted link.
        fd = os.open(name, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK | os.O_CLOEXEC,
                     dir_fd=root_fd)
        opened = os.fstat(fd)
        need(stat.S_ISREG(opened.st_mode) and opened.st_nlink == 1 and
             inode(opened) == inode(before), stage)
        with os.fdopen(fd, "rb") as stream:
            fd = None
            return stream.read(limit)
    except OSError:
        raise SocketFailure(stage) from None
    finally:
        if fd is not None:
            os.close(fd)


def read_evidence(out, name, limit, stage):
    need(name in READ_EVIDENCE, stage)
    with evidence_directory(out) as (_, root_fd):
        return read_regular_at(root_fd, name, limit, stage)


def read_producer_receipt(mode, receipt, out):
    name = PRODUCER_RECEIPTS.get(mode)
    need(name is not None, "producer-receipt-path")
    with evidence_directory(out) as (root, root_fd):
        # Reject arbitrary paths/aliases before any receipt read.
        need(Path(receipt).absolute() == root / name, "producer-receipt-path")
        return read_regular_at(root_fd, name, MAX_TRANSCRIPT + 1, "producer-receipt-path")


def write_exclusive_at(root_fd, name, data, stage):
    fd = None
    try:
        fd = os.open(name, os.O_WRONLY | os.O_CREAT | os.O_EXCL | os.O_NOFOLLOW | os.O_CLOEXEC,
                     0o600, dir_fd=root_fd)
        with os.fdopen(fd, "wb") as stream:
            fd = None
            stream.write(data)
    except OSError:
        raise SocketFailure(stage) from None
    finally:
        if fd is not None:
            os.close(fd)


def write_evidence(out, name, data, stage):
    need(name in WRITE_EVIDENCE and isinstance(data, bytes) and len(data) <= MAX_BYTES, stage)
    with evidence_directory(out) as (_, root_fd):
        write_exclusive_at(root_fd, name, data, stage)


def archive_evidence(out, report, payload):
    # Archive only inside a freshly created directory of the verified CI root;
    # no catch-path can follow an outside root, existing directory or symlink.
    need(isinstance(report, bytes) and len(report) <= 4096, "socket-archive")
    with evidence_directory(out) as (_, root_fd):
        name = "qookie-transport-failure"
        os.mkdir(name, mode=0o700, dir_fd=root_fd)
        before = os.stat(name, dir_fd=root_fd, follow_symlinks=False)
        need(stat.S_ISDIR(before.st_mode) and stat.S_IMODE(before.st_mode) == 0o700 and
             before.st_uid == os.getuid(), "socket-archive")
        fd = os.open(name, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW | os.O_CLOEXEC,
                     dir_fd=root_fd)
        try:
            actual = os.fstat(fd)
            need(stat.S_ISDIR(actual.st_mode) and stat.S_IMODE(actual.st_mode) == 0o700 and
                 inode(actual) == inode(before), "socket-archive")
            if payload is not None:
                need(len(payload) <= MAX_BYTES, "socket-archive")
                write_exclusive_at(fd, "received.bin", payload, "socket-archive")
            write_exclusive_at(fd, "receipt.json", report, "socket-archive")
        finally:
            os.close(fd)


def action_identity(out, *, run=subprocess.run):
    need(os.environ.get("GITHUB_ACTIONS") == "true" and
         os.environ.get("RUNNER_ENVIRONMENT") == "github-hosted" and
         os.environ.get("API") == "19" and os.environ.get("ANDROID_SERIAL") == SERIAL,
         "socket-runner")
    proof = read_evidence(out, "isolation.txt", 1025, "socket-fence")
    need(proof == b"Verified clean offline emulator (emulator-5554); loopback fixture port: 0\n",
         "socket-fence")
    need(lines(command(["get-state"], "socket-state", run=run), "socket-state") == [b"device"] and
         lines(command(["get-serialno"], "socket-serial", run=run), "socket-serial") == [SERIAL.encode()],
         "socket-identity")

    def prop(name):
        rows = lines(command(["shell", f"getprop {name}; echo REBILI_PROP"], "socket-property",
                             run=run), "socket-property")
        need(len(rows) == 2 and rows[1] == b"REBILI_PROP", "socket-property")
        return rows[0]

    need(prop("ro.build.version.sdk") == b"19" and prop("sys.boot_completed") == b"1" and
         (prop("ro.kernel.qemu") == b"1" or prop("ro.boot.qemu") == b"1"), "socket-identity")


def endpoint(value, *, remote):
    kind, separator, rest = value.partition(b":")
    if not separator:
        return False
    if kind == b"tcp":
        return bool(re.fullmatch(rb"[1-9][0-9]{0,4}", rest) and int(rest) <= 65535)
    if kind == b"localfilesystem":
        return bool(re.fullmatch(rb"/[A-Za-z0-9._/-]{1,106}", rest) and
                    all(part not in (b"", b".", b"..") for part in rest[1:].split(b"/")))
    if kind in (b"localabstract", b"localreserved"):
        return bool(re.fullmatch(rb"[A-Za-z0-9_.-]{1,107}", rest))
    if remote and kind == b"jdwp":
        return bool(re.fullmatch(rb"[1-9][0-9]{0,9}", rest))
    return False


def forward_list_failure(raw, reason):
    print("Qookie forward-list framing diagnostic " + json.dumps({
        "reason": reason, "byteCount": len(raw), "lfCount": raw.count(b"\n"),
        "trailingLfCount": len(raw) - len(raw.rstrip(b"\n")),
        "hasCR": b"\r" in raw,
        "hasOtherControl": any(c < 32 and c != 10 and c != 13 or 127 <= c <= 159 for c in raw),
    }, sort_keys=True), file=sys.stderr)
    raise SocketFailure("forward-list")


def forwarding_rows(run):
    raw = command(["forward", "--list"], "forward-list", run=run, bound=65536)
    # ADB host adb_query_command prints exactly one LF after the server
    # result (platform-tools 34 and current); format_listeners emits one LF
    # per row. Older host clients may omit that final CLI LF. Accept only
    # these two exact envelopes, never strip arbitrary whitespace/rows.
    if raw in (b"", b"\n"):
        return []
    original = raw
    if raw.endswith(b"\n\n"):
        raw = raw[:-1]
    if not raw.endswith(b"\n") or b"\r" in raw:
        forward_list_failure(original, "envelope")
    result, seen_rows, seen_local = [], set(), set()
    for row in raw[:-1].split(b"\n"):
        if not re.fullmatch(rb"[\x21-\x7e]+ [\x21-\x7e]+ [\x21-\x7e]+", row):
            forward_list_failure(original, "row-framing")
        serial, local, remote = row.split(b" ")
        if (not re.fullmatch(rb"emulator-[0-9]{4,5}", serial) or
                not endpoint(local, remote=False) or not endpoint(remote, remote=True)):
            forward_list_failure(original, "row-grammar")
        if row in seen_rows or local in seen_local:
            forward_list_failure(original, "duplicate-mapping")
        seen_rows.add(row)
        seen_local.add(local)
        result.append((serial.decode("ascii"), local.decode("ascii"), remote.decode("ascii")))
    return result


class Forward:
    """Only a fresh host-owned 0700 namespace and exact serialized mapping."""
    def __init__(self, guest, *, run=subprocess.run):
        self.guest, self.run = guest, run
        self.root = Path(tempfile.mkdtemp(prefix="rebili-q-"))
        self.path = self.root / "socket"
        self.local = "localfilesystem:" + str(self.path)
        self.remote = "localabstract:" + guest
        self.row = (SERIAL, self.local, self.remote)
        self.attempted = False
        self.root_identity = None
        self.socket_identity = None

    def root_witness(self):
        st = self.root.lstat()
        need(self.root.resolve() == self.root and stat.S_ISDIR(st.st_mode) and
             stat.S_IMODE(st.st_mode) == 0o700 and st.st_uid == os.getuid(),
             "forward-host-dir")
        identity = (st.st_dev, st.st_ino, st.st_uid)
        need(self.root_identity is None or identity == self.root_identity, "forward-host-dir")
        self.root_identity = identity

    def matching(self):
        return [row for row in forwarding_rows(self.run)
                if row[1] == self.local or row[2] == self.remote]

    def socket_witness(self):
        self.root_witness()
        st = self.path.lstat()
        need(stat.S_ISSOCK(st.st_mode) and st.st_uid == os.getuid(), "forward-host-socket")
        identity = (st.st_dev, st.st_ino, st.st_uid)
        need(self.socket_identity is None or self.socket_identity == identity, "forward-host-socket")
        self.socket_identity = identity

    def start(self):
        self.root_witness()
        need(not self.path.exists() and not self.path.is_symlink() and
             len(os.fsencode(self.path)) < 100 and not self.matching(), "forward-fresh")
        self.attempted = True
        need(command(["forward", "--no-rebind", self.local, self.remote], "forward-add",
                     run=self.run) == b"", "forward-add")
        need(self.matching() == [self.row], "forward-owner")
        self.socket_witness()

    def close(self):
        self.root_witness()
        if self.attempted:
            rows = self.matching()
            if rows:
                need(rows == [self.row], "forward-owner")
                if self.path.exists() or self.path.is_symlink():
                    self.socket_witness()
                need(command(["forward", "--remove", self.local], "forward-remove",
                             run=self.run) == b"", "forward-remove")
            need(not self.matching(), "forward-remove")
        if self.path.exists() or self.path.is_symlink():
            need(self.attempted and self.socket_identity is not None, "forward-host-socket")
            self.socket_witness()
            self.path.unlink()
        self.root_witness()
        self.root.rmdir()


def ready_rows(mode):
    return [
        ("INSTRUMENTATION_STATUS: stream=REBILI_QOOKIE_CHANNEL_READY " + mode).encode("ascii"),
        b"INSTRUMENTATION_STATUS_CODE: 0",
    ]


def terminal_rows(mode):
    return [
        ("INSTRUMENTATION_RESULT: stream=PASS qookie transfer transport " + mode + " SDK 19").encode("ascii"),
        b"INSTRUMENTATION_CODE: -1",
    ]


class TransferRunner:
    """Bounded transcript of a *second*, transfer-only real instrumentation."""
    def __init__(self, mode, guest, token, *, popen=subprocess.Popen):
        self.mode = mode
        self.stdout, self.stderr = bytearray(), bytearray()
        self.sel = selectors.DefaultSelector()
        self.proc = None
        # Both values are new, short-lived fixture capabilities. Do not log
        # arguments, process exceptions, or unverified transcript text.
        try:
            self.proc = popen(ADB + [
                "shell", "am", "instrument", "-w", "-r", "-e", "suite", "qookie-transfer-send",
                "-e", "qookieMode", mode, "-e", "qookieSocket", guest,
                "-e", "qookieToken", token.hex(), RUNNER
            ], stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                bufsize=0)
            self.sel.register(self.proc.stdout, selectors.EVENT_READ, self.stdout)
            self.sel.register(self.proc.stderr, selectors.EVENT_READ, self.stderr)
        except (OSError, subprocess.SubprocessError, ValueError):
            try:
                self.close()
            except Exception:
                pass
            raise SocketFailure("socket-runner-start") from None

    def pump(self, deadline):
        need(self.sel.get_map() and time.monotonic() < deadline, "socket-runner-deadline")
        remain = deadline - time.monotonic()
        for key, _ in self.sel.select(max(0.0, remain)):
            data = os.read(key.fd, 4096)
            if not data:
                self.sel.unregister(key.fileobj)
                continue
            key.data.extend(data)
            need(len(self.stdout) <= MAX_TRANSCRIPT and not self.stderr, "socket-runner-output")

    def variants(self, final):
        want = ready_rows(self.mode) + (terminal_rows(self.mode) if final else [])
        return (want, [KITKAT_LIBDVM_LINKER_PREFIX.encode("ascii")] + want)

    def ready(self, deadline):
        expected = self.variants(False)
        while True:
            raw = bytes(self.stdout).replace(b"\r\n", b"\n")
            complete, tail = raw.split(b"\n")[:-1], raw.split(b"\n")[-1]
            need(any(complete == v[:len(complete)] for v in expected), "socket-ready-framing")
            if complete in expected:
                need(not tail, "socket-ready-framing")
                return
            self.pump(deadline)

    def finish(self, deadline):
        while self.sel.get_map():
            self.pump(deadline)
        need(self.proc.wait(timeout=max(0.01, deadline-time.monotonic())) == 0 and
             not self.stderr, "socket-runner-terminal")
        raw = bytes(self.stdout)
        need(lines(raw, "socket-runner-terminal") in self.variants(True), "socket-runner-terminal")
        return raw

    def close(self):
        self.sel.close()
        if self.proc is not None:
            if self.proc.poll() is None:
                self.proc.kill()
                self.proc.wait(timeout=5)
            if self.proc.stdout is not None:
                self.proc.stdout.close()
            if self.proc.stderr is not None:
                self.proc.stderr.close()


def timeout(sock, deadline, stage):
    remain = deadline - time.monotonic()
    need(remain > 0, stage)
    sock.settimeout(min(12, remain))


def read_exact(sock, amount, deadline, stage, name=None, evidence=False):
    result = bytearray()
    try:
        while len(result) < amount:
            timeout(sock, deadline, stage)
            part = sock.recv(min(65536, amount - len(result)))
            need(part, stage, name, bytes(result) if evidence else None)
            result.extend(part)
    except (OSError, SocketFailure) as exc:
        raise SocketFailure(stage, name, bytes(result) if evidence else None) from None
    return bytes(result)


def send(sock, data, deadline, stage):
    try:
        timeout(sock, deadline, stage)
        sock.sendall(data)
    except OSError:
        raise SocketFailure(stage) from None


def exchange(sock, mode, records, token, deadline, consume):
    expected = inventory(mode, records)
    need(isinstance(token, bytes) and len(token) == 32, "socket-token")
    request = REQUEST + token + bytes([0 if mode == "preflight" else 1]) + struct.pack(">I", len(expected))
    for name in expected:
        length, sha = records[name]
        request += struct.pack(">I", length) + bytes.fromhex(sha)
    send(sock, request, deadline, "socket-request")
    need(read_exact(sock, 12, deadline, "socket-header") == DATA + struct.pack(">I", len(expected)),
         "socket-header")
    for i, name in enumerate(expected):
        length, sha = records[name]
        need(read_exact(sock, 8, deadline, "socket-frame-header", name) == struct.pack(">II", i, length),
             "socket-frame-header", name)
        payload = read_exact(sock, length, deadline, "socket-frame-bytes", name, evidence=True)
        need(hashlib.sha256(payload).hexdigest() == sha, "socket-source-sha256", name, payload)
        consume(name, payload, records[name])
    need(read_exact(sock, 8, deadline, "socket-end") == DONE, "socket-end")
    send(sock, ACK, deadline, "socket-ack")
    try:
        sock.shutdown(socket.SHUT_WR)
        timeout(sock, deadline, "socket-eof")
        need(sock.recv(1) == b"", "socket-eof")
    except OSError:
        raise SocketFailure("socket-eof") from None


def receive_originals(mode, records, out, consume):
    inventory(mode, records)
    action_identity(out)
    uid = metadata_witness(mode, records)
    token = secrets.token_bytes(32)
    guest = "rebili-qookie-" + secrets.token_hex(12)
    forward = Forward(guest)
    runner = sock = None
    failure = None
    result = None
    try:
        forward.start()
        runner = TransferRunner(mode, guest, token)
        deadline = time.monotonic() + 90
        runner.ready(min(deadline, time.monotonic() + 20))
        forward.socket_witness()
        sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        timeout(sock, deadline, "socket-connect")
        try:
            sock.connect(str(forward.path))
        except OSError:
            raise SocketFailure("socket-connect") from None
        exchange(sock, mode, records, token, deadline, consume)
        result = runner.finish(deadline)
        # Retire the private relay immediately after the second terminal,
        # before checking the closed source metadata again.
        sock.close()
        sock = None
        runner.close()
        runner = None
        forward.close()
        forward = None
        metadata_witness(mode, records, expected_uid=uid)
    except SocketFailure as exc:
        failure = exc
    except Exception:
        # Never export arbitrary exception strings/argv which could contain
        # an ephemeral token, or text from the unauthenticated endpoint.
        failure = SocketFailure("socket-host-io")
    finally:
        # Do not obscure a failed receipt or clean an unknown mapping/path.
        # A hung second instrumentation is bounded by its guest watchdog and
        # the existing disposable-emulator EXIT handler.
        for target in (sock, runner, forward):
            if target is not None:
                try:
                    target.close()
                except Exception:
                    if failure is None:
                        failure = SocketFailure("socket-cleanup")
    if failure is not None:
        raise failure
    write_evidence(out, "qookie-transfer-" + mode + "-runner.txt", result, "socket-runner-proof")
    print(f"Legacy Qookie app-owned socket verified mode={mode} sources={len(records)} "
          f"bytes={sum(length for length, _ in records.values())} owner-before-after=ok terminal=ok cleanup=ok",
          flush=True)
