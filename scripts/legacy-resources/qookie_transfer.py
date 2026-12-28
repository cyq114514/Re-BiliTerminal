"""API19-only transport of fixed, synthetic Qookie evidence; no recapture or retries."""
import argparse
import hashlib
import json
import os
import re
import secrets
import struct
import subprocess
import tempfile
from pathlib import Path

from evidence import screenshot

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


class TransportFailure(Exception):
    def __init__(self, stage, payload=None):
        super().__init__(stage)
        self.stage = stage
        self.payload = payload


def require(ok, stage):
    if not ok:
        raise TransportFailure(stage)


def exact_lines(raw):
    require(len(raw) <= MAX_TRANSCRIPT and raw.endswith(b"\n"), "receipt-framing")
    raw = raw.replace(b"\r\n", b"\n")
    require(b"\r" not in raw, "receipt-framing")
    try:
        return raw.decode("utf-8").split("\n")[:-1]
    except UnicodeDecodeError:
        raise TransportFailure("receipt-framing") from None


def terminal(lines, expected):
    result = "INSTRUMENTATION_RESULT: stream=" + expected
    results = [line for line in lines if line.startswith("INSTRUMENTATION_RESULT:")]
    codes = [i for i, line in enumerate(lines) if line.startswith("INSTRUMENTATION_CODE:")]
    require(results == [result] and len(codes) == 1 and lines[codes[0]] == "INSTRUMENTATION_CODE: -1"
            and lines.index(result) < codes[0] and not any(line.strip() for line in lines[codes[0]+1:])
            and not any(any(b in line for b in ("INSTRUMENTATION_FAILED", "INSTRUMENTATION_ABORTED",
                    "FAILURES!!!", "FAIL:", "Process crashed", "INSTRUMENTATION_STATUS: stack=",
                    "INSTRUMENTATION_STATUS: Error=")) for line in lines), "runner-receipt")
    return lines.index(result)


def preflight_framing_diagnostic(lines, result, inventory):
    # Red only. Report the shape of this bounded, original synthetic receipt,
    # never its text, names, hashes or a replacement success witness.
    code = next(i for i, line in enumerate(lines) if line.startswith("INSTRUMENTATION_CODE:"))
    before = lines[:result]
    matched = [(i, SOURCE_RECEIPT.fullmatch(line)) for i, line in enumerate(before)]
    matched = [(i, match) for i, match in matched if match is not None]
    status = "INSTRUMENTATION_STATUS_CODE: 0"
    recognized = {i for i, _ in matched}
    unknown = [i for i, line in enumerate(before)
               if bool(line.strip()) and i not in recognized and line != status]
    warning_indices = [i for i in unknown if before[i] == KITKAT_LIBDVM_LINKER_PREFIX]
    report = {
        "lineCount": len(lines),
        "resultIndex": result,
        "codeIndex": code,
        "emptyBefore": sum(line == "" for line in before),
        "whitespaceBefore": sum(bool(line) and not line.strip() for line in before),
        "sourceMarkersBefore": sum(MARKER in line for line in before),
        "sourceRecordsBefore": len(matched),
        "sourcePairsBefore": sum(i + 1 < result and lines[i + 1] == status for i, _ in matched),
        "sourceOrderMatches": tuple(match.group(1) for _, match in matched) == inventory,
        "statusZeroBefore": sum(line == status for line in before),
        "unknownNonWhitespaceBefore": len(unknown),
        "unknownNonWhitespaceAtFirst": 0 in unknown,
        "unknownNonWhitespaceAfterFirst": sum(i > 0 for i in unknown),
        "exactLibdvmLinkerWarningBefore": len(warning_indices),
        "exactLibdvmLinkerWarningAtFirst": 0 in warning_indices,
        "exactLibdvmLinkerWarningAfterFirst": sum(i > 0 for i in warning_indices),
        "controlLines": sum(any(ord(c) < 32 or 127 <= ord(c) <= 159 for c in line) for line in lines),
        "emptyBetweenTerminal": sum(line == "" for line in lines[result + 1:code]),
        "nonemptyBetweenTerminal": sum(bool(line) for line in lines[result + 1:code]),
        "emptyAfterCode": sum(line == "" for line in lines[code + 1:]),
        "nonemptyAfterCode": sum(bool(line) for line in lines[code + 1:]),
    }
    print("Legacy Qookie preflight framing diagnostic " + json.dumps(report, sort_keys=True),
          file=os.sys.stderr)


SOURCE_RECEIPT = re.compile(r"INSTRUMENTATION_STATUS: stream=LEGACY_QOOKIE_SOURCE ([a-z0-9.-]+)"
                            r" length=([1-9][0-9]{0,6}) sha=([a-f0-9]{64})")


def source_receipts(raw, *, fixture=False):
    original = exact_lines(raw)
    # Only the dedicated, fixed API19 receipt may have this optional exact
    # first line. No trimming, generic warning filtering, or second removal.
    prefix = int(bool(fixture and original and original[0] == KITKAT_LIBDVM_LINKER_PREFIX))
    lines = original[prefix:]
    result = terminal(lines, "PASS qookie transfer preflight SDK 19" if fixture else "PASS legacy resources SDK 19")
    inventory = PREFLIGHT if fixture else SHOTS
    if fixture and (result != 2 * len(inventory) or len(lines) != result + 2):
        # Describe the complete original failure, not a filtered transcript.
        preflight_framing_diagnostic(original, result + prefix, inventory)
        raise TransportFailure("preflight-framing")
    result_map = {}
    for i, line in enumerate(lines):
        if MARKER not in line:
            continue
        m = SOURCE_RECEIPT.fullmatch(line)
        require(m is not None and i+1 < result and lines[i+1] == "INSTRUMENTATION_STATUS_CODE: 0",
                "source-receipt")
        name, length, sha = m.group(1), int(m.group(2)), m.group(3)
        require(name in inventory and name not in result_map and length <= MAX_BYTES, "source-inventory")
        result_map[name] = (length, sha)
    require(tuple(result_map) == inventory, "source-inventory")
    if fixture:
        print(f"Legacy Qookie preflight platform prefix recognized={prefix}", file=os.sys.stderr)
    return result_map


def verify_source(payload, expected):
    length, sha = expected
    require(isinstance(length, int) and 0 < length <= MAX_BYTES and re.fullmatch(r"[a-f0-9]{64}", sha),
            "source-metadata")
    if payload is None or len(payload) != length:
        raise TransportFailure("source-length", payload)
    if hashlib.sha256(payload).hexdigest() != sha:
        raise TransportFailure("source-sha256", payload)


def validate_png(name, payload):
    # Reuse the exact repository decoder; do not repair Base64 or alter any pixel.
    try:
        image = screenshot(payload)
        width = 320 if name.startswith("qookie-320x240-") else 240
        if not (len(image) > 500 and struct.unpack(">II",image[16:24]) == (width, 240)):
            raise ValueError("invalid expected Qookie dimensions")
        return image
    except (ValueError, struct.error):
        raise TransportFailure("png-evidence", payload) from None


def shell_lines(run, script, stage):
    try:
        proc = run(ADB + ["shell", script], stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                   timeout=12, check=False)
    except (OSError, subprocess.SubprocessError):
        raise TransportFailure(stage) from None
    require(proc.returncode == 0 and not proc.stderr and len(proc.stdout) <= 1024, stage)
    out = proc.stdout.replace(b"\r\n", b"\n")
    require(b"\r" not in out and out.endswith(b"\n"), stage)
    return out[:-1].split(b"\n")


def listing_diagnostic(lines, pattern, marker, mode, directory, stage):
    # Red only, on the already bounded shell response. Preserve the original
    # strict failure stage without leaking any guest text, path, ID or mode.
    matched = [(i, pattern.fullmatch(line)) for i, line in enumerate(lines)]
    matched = [(i, fields) for i, fields in matched if fields is not None]
    recognized = {i for i, _ in matched}
    report = {
        "stage": stage,
        "lineCount": len(lines),
        "markerCount": sum(line == marker for line in lines),
        "markerAtLast": bool(lines and lines[-1] == marker),
        "emptyLines": sum(line == b"" for line in lines),
        "whitespaceLines": sum(bool(line) and not line.strip() for line in lines),
        "expectedPathListingCount": len(matched),
        "expectedModeCount": sum(fields[1] == mode for _, fields in matched),
        "expectedOwnerCount": sum(fields[2] == fields[3] == b"2000" for _, fields in matched),
        "unknownNonWhitespaceCount": sum(bool(line.strip()) and i not in recognized and line != marker
                                         for i, line in enumerate(lines)),
        "exactLibdvmWarningCount": sum(line == KITKAT_LIBDVM_LINKER_PREFIX.encode("ascii") for line in lines),
        "controlLines": sum(any(byte < 32 or 127 <= byte <= 159 for byte in line) for line in lines),
    }
    if not directory:
        report["boundedSizeCount"] = sum(bool(re.fullmatch(rb"[1-9][0-9]{0,6}", fields[4]))
                                         and int(fields[4]) <= MAX_BYTES for _, fields in matched)
    print("Legacy Qookie stage listing diagnostic " + json.dumps(report, sort_keys=True), file=os.sys.stderr)


def permission_witness(lines, basename, *, directory):
    # Android 4.4.4 toolbox ls -ln prints the numeric uid/gid, no nlink,
    # a decimal byte count only for regular files, then date, time and basename.
    stage = "stage-dir" if directory else "stage-file"
    marker = b"REBILI_CREATED" if directory else b"REBILI_COPIED"
    mode = b"drwx------" if directory else b"-rw-------"
    pattern = re.compile(rb"([^ ]+) +([0-9]+) +([0-9]+) +" +
                         (b"" if directory else rb"([0-9]+) +") +
                         rb"[0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}:[0-9]{2} " +
                         re.escape(basename.encode("ascii")))
    if len(lines) != 2 or lines[1] != marker:
        listing_diagnostic(lines, pattern, marker, mode, directory, stage + "-framing")
        raise TransportFailure(stage + "-framing")
    fields = pattern.fullmatch(lines[0])
    if fields is None:
        listing_diagnostic(lines, pattern, marker, mode, directory, stage + "-listing")
        raise TransportFailure(stage + "-listing")
    require(fields[1] == mode, stage + "-mode")
    require(fields[2] == fields[3] == b"2000", stage + "-owner")
    if not directory:
        require(re.fullmatch(rb"[1-9][0-9]{0,6}", fields[4]) and int(fields[4]) <= MAX_BYTES,
                stage + "-size")
        return int(fields[4])


def pull_once(run, stage_path):
    with tempfile.TemporaryDirectory(prefix="rebili-qookie-bytes-") as temp:
        path = Path(temp) / "payload"
        ok = False
        try:
            proc = run(ADB + ["pull", stage_path, str(path)], stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                       timeout=12, check=False)
            ok = proc.returncode == 0
        except (OSError, subprocess.SubprocessError):
            pass
        payload = path.read_bytes() if path.is_file() and path.stat().st_size <= MAX_BYTES else None
        if not ok or payload is None:
            raise TransportFailure("pull-once", payload)
        return payload


def transfer_once(name, expected, *, run=subprocess.run, pull=pull_once):
    if name in SHOTS:
        source = "files/qookie-geometry/" + name + ".b64"
    elif name in PREFLIGHT:
        source = "files/qookie-transfer-fixture/" + name
    else:
        raise TransportFailure("not-fixed-fixture")
    # Fresh shell-owned directory, no permission expansion, no external storage.
    # Remote redirection is opened by the shell, not by changing the app's permissions.
    # Stock KitKat mksh lacks the optional printf builtin and toolbox has no
    # printf executable. Its echo builtin writes these fixed, option-free
    # ASCII markers with one LF, without any dynamic arguments.
    stage = "/data/local/tmp/rebili-qookie-" + secrets.token_hex(12)
    dest = stage + "/payload"
    created = False
    staged = None
    failure = None
    result = None
    try:
        create = shell_lines(run, f"umask 077; mkdir {stage} && ls -ldn {stage} && echo REBILI_CREATED",
                             "stage-create")
        permission_witness(create, stage.rsplit("/", 1)[1], directory=True)
        created = True
        copied = shell_lines(run, f"umask 077; run-as {APP} cat {source} >{dest} && ls -ln {dest} && "
                             "echo REBILI_COPIED", "copy-once")
        staged = permission_witness(copied, "payload", directory=False)
        result = pull(run, dest)  # exactly one binary sync-service receive
        if len(result) != staged:
            raise TransportFailure("pull-length", result)
        verify_source(result, expected)
    except TransportFailure as exc:
        failure = exc
    finally:
        if created:
            try:
                # Ownership can change after the creation/copy witness. Never
                # unlink an unknown payload or a directory we cannot revalidate.
                # These fixed path/mode/owner/size checks apply only to the
                # random shell-private namespace of this offline test AVD;
                # they are not an adversarial same-UID TOCTOU guarantee.
                check_dir = shell_lines(run, f"ls -ldn {stage} && echo REBILI_CREATED",
                                        "cleanup-dir-check")
                permission_witness(check_dir, stage.rsplit("/", 1)[1], directory=True)
                if staged is not None:
                    check_file = shell_lines(run, f"ls -ln {dest} && echo REBILI_COPIED",
                                             "cleanup-file-check")
                    require(permission_witness(check_file, "payload", directory=False) == staged,
                            "cleanup-file-size-changed")
                    command = f"rm {dest} && rmdir {stage}"
                else:
                    # No validated regular payload exists. At most retire a
                    # proven-empty directory. rmdir itself rejects nonempty.
                    command = f"rmdir {stage}"
                clean = shell_lines(run, command + " && echo REBILI_CLEANED", "cleanup")
                require(clean == [b"REBILI_CLEANED"], "cleanup")
            except TransportFailure as exc:
                # Never hide the original failed data receipt behind cleanup.
                # Keep fixed cleanup-phase identifiers, not permission/path text.
                print("Legacy Qookie fixture cleanup failed stage=" + exc.stage, file=os.sys.stderr)
                if failure is None:
                    failure = TransportFailure("cleanup", result)
    if failure is not None:
        raise failure
    return result


def archive_failure(out, name, expected, exc):
    # Called only for the fixed synthetic Qookie/preflight inventory, never account data.
    print(f"Legacy Qookie transfer failed name={name} stage={exc.stage}", file=os.sys.stderr)
    try:
        folder = out / "qookie-transport-failure"
        folder.mkdir(exist_ok=False)
        payload = exc.payload
        report = {"name": name, "stage": exc.stage, "expectedLength": expected[0], "expectedSha256": expected[1]}
        if payload is not None and len(payload) <= MAX_BYTES:
            (folder / "received.bin").write_bytes(payload)
            report.update(receivedLength=len(payload), receivedSha256=hashlib.sha256(payload).hexdigest())
        (folder / "receipt.json").write_text(json.dumps(report, sort_keys=True) + "\n")
    except OSError:
        # Archiving must not replace the original transport exception.
        print("Legacy Qookie original failed bytes archive incomplete", file=os.sys.stderr)


def expected_preflight():
    records = []
    for name, size in zip(PREFLIGHT, SIZES):
        known = bytes((i * 131 + 17) & 255 for i in range(size))
        records.append({"name": name, "length": size, "sha256": hashlib.sha256(known).hexdigest()})
    return records


def run_preflight(raw, out):
    records = source_receipts(raw, fixture=True)
    proof = []
    for name, size in zip(PREFLIGHT, SIZES):
        known = bytes((i * 131 + 17) & 255 for i in range(size))
        expected = len(known), hashlib.sha256(known).hexdigest()
        require(records[name] == expected, "preflight-producer")
        try:
            received = transfer_once(name, expected)
            if received != known:
                raise TransportFailure("byte-preflight", received)
        except TransportFailure as exc:
            archive_failure(out, name, expected, exc)
            raise
        proof.append({"name": name, "length": expected[0], "sha256": expected[1]})
    with (out / "qookie-transfer-preflight.json").open("x") as f:
        json.dump(proof, f, indent=2)
        f.write("\n")


def run_capture(raw, out):
    try:
        with (out / "qookie-transfer-preflight.json").open("rb") as f:
            raw_proof = f.read(4097)
        require(len(raw_proof) <= 4096, "preflight-required")
        proof = json.loads(raw_proof)
    except (OSError, ValueError):
        raise TransportFailure("preflight-required") from None
    require(proof == expected_preflight(), "preflight-required")
    records = source_receipts(raw)
    for name, expected in records.items():
        try:
            payload = transfer_once(name, expected)
            image = validate_png(name, payload)
            with (out / name).open("xb") as f:
                f.write(image)
        except TransportFailure as exc:
            archive_failure(out, name, expected, exc)
            raise
    print(f"Legacy Qookie source-bound original frames verified={len(records)}")


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("mode", choices=("preflight", "capture"))
    parser.add_argument("receipt", type=Path)
    parser.add_argument("out", type=Path)
    args = parser.parse_args()
    try:
        require(os.environ.get("GITHUB_ACTIONS") == "true" and os.environ.get("RUNNER_ENVIRONMENT") == "github-hosted"
                and os.environ.get("API") == "19" and os.environ.get("ANDROID_SERIAL") == SERIAL,
                "not-api19-isolated-runner")
        with args.receipt.open("rb") as receipt:
            raw = receipt.read(MAX_TRANSCRIPT + 1)
        if args.mode == "preflight":
            run_preflight(raw, args.out)
        else:
            run_capture(raw, args.out)
    except TransportFailure as exc:
        print(f"Legacy Qookie transport rejected stage={exc.stage}", file=os.sys.stderr)
        return 1
    except OSError:
        print("Legacy Qookie transport host I/O failed", file=os.sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
