"""API19-only transport of fixed, synthetic Qookie evidence; no recapture or retries."""
import argparse
import hashlib
import json
import os
import re
import struct
from pathlib import Path

from evidence import screenshot

# Stock KitKat emulator adbd remains root after the existing offline fence
# and has no unroot service. Do not accept root-owned staging or alter it:
# this module now validates source receipts, and the app-owned socket module
# transfers originals from the debuggable synthetic test process.
from qookie_socket_transport import (APP, SERIAL, MAX_BYTES, MAX_TRANSCRIPT, SIZES, SHOTS, PREFLIGHT,
                                     MARKER, KITKAT_LIBDVM_LINKER_PREFIX, SocketFailure, receive_originals,
                                     evidence_directory, read_evidence, read_producer_receipt,
                                     write_evidence, archive_evidence)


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


def archive_failure(out, name, expected, exc):
    # Only fixed synthetic Qookie/preflight sources; an invalid output root or
    # fence must never lead to a catch-path archive on an outside directory.
    if exc.stage in {"socket-runner", "socket-evidence-dir", "socket-fence",
                     "producer-receipt-path", "socket-state", "socket-serial",
                     "socket-property", "socket-identity"}:
        return
    if name not in SHOTS and name not in PREFLIGHT and name != "session":
        return
    try:
        with evidence_directory(out):
            pass
    except SocketFailure:
        return
    print(f"Legacy Qookie transfer failed name={name} stage={exc.stage}", file=os.sys.stderr)
    try:
        payload = exc.payload
        report = {"name": name, "stage": exc.stage, "expectedLength": expected[0], "expectedSha256": expected[1]}
        if payload is not None and len(payload) <= MAX_BYTES:
            report.update(receivedLength=len(payload), receivedSha256=hashlib.sha256(payload).hexdigest())
        else:
            payload = None
        archive_evidence(out, (json.dumps(report, sort_keys=True) + "\n").encode("utf-8"), payload)
    except (OSError, SocketFailure):
        # Archiving must not replace the original transport exception.
        print("Legacy Qookie original failed bytes archive incomplete", file=os.sys.stderr)


def expected_preflight():
    records = []
    for name, size in zip(PREFLIGHT, SIZES):
        known = bytes((i * 131 + 17) & 255 for i in range(size))
        records.append({"name": name, "length": size, "sha256": hashlib.sha256(known).hexdigest()})
    return records


def checked_session(mode, records, out, consume):
    try:
        # Validate the host root before calling transport, even if the
        # transport-side identity check itself would reject it.
        with evidence_directory(out):
            pass
        receive_originals(mode, records, out, consume)
    except SocketFailure as exc:
        if exc.name in records:
            archive_failure(out, exc.name, records[exc.name], exc)
        else:
            # Session failures precede or follow a source; don't misattribute
            # unknown data to the first file or export unbound bytes.
            archive_failure(out, "session", (None, None), SocketFailure(exc.stage))
        raise TransportFailure(exc.stage, exc.payload) from None


def run_preflight(raw, out):
    records = source_receipts(raw, fixture=True)
    proof = expected_preflight()
    known = {name: bytes((i * 131 + 17) & 255 for i in range(size))
             for name, size in zip(PREFLIGHT, SIZES)}
    for row in proof:
        require(records[row["name"]] == (row["length"], row["sha256"]), "preflight-producer")

    def consume(name, received, expected):
        if received != known[name]:
            raise SocketFailure("byte-preflight", name, received)

    checked_session("preflight", records, out, consume)
    write_evidence(out, "qookie-transfer-preflight.json",
                   (json.dumps(proof, indent=2) + "\n").encode("utf-8"), "preflight-proof-output")


def run_capture(raw, out):
    try:
        raw_proof = read_evidence(out, "qookie-transfer-preflight.json", 4097, "preflight-required")
        require(len(raw_proof) <= 4096, "preflight-required")
        proof = json.loads(raw_proof)
    except SocketFailure as exc:
        raise TransportFailure(exc.stage) from None
    except (OSError, ValueError):
        raise TransportFailure("preflight-required") from None
    require(proof == expected_preflight(), "preflight-required")
    records = source_receipts(raw)

    def consume(name, payload, expected):
        try:
            image = validate_png(name, payload)
            write_evidence(out, name, image, "png-evidence-output")
        except TransportFailure as exc:
            raise SocketFailure(exc.stage, name, exc.payload) from None

    checked_session("capture", records, out, consume)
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
        raw = read_producer_receipt(args.mode, args.receipt, args.out)
        if args.mode == "preflight":
            run_preflight(raw, args.out)
        else:
            run_capture(raw, args.out)
    except (TransportFailure, SocketFailure) as exc:
        print(f"Legacy Qookie transport rejected stage={exc.stage}", file=os.sys.stderr)
        return 1
    except OSError:
        print("Legacy Qookie transport host I/O failed", file=os.sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
