"""Required evidence for the two real, disposable storage-image-clear cases.

The existing Legacy suite keeps its original result verifier; this extra gate
binds the new physical touches and PNGs to one successful instrumentation transcript.
"""
import hashlib
from pathlib import Path
import re
import sys

from evidence import check, decoded_account_ink

PROFILES = {"19": (240, 240), "21": (480, 800), "28": (360, 360)}
SHAPES = (("square", "100", 160), ("round", "180", 288))
MARKER = "STORAGE_IMAGE_CLEAR"


def receipts(raw, api):
    check(api in PROFILES, "unexpected storage fixture API")
    # Only canonical CRLF is normalized. Never repair embedded control bytes
    # or accept a status marker from the failure/result text itself.
    check(isinstance(raw, bytes), "expected unmodified instrumentation bytes")
    text = raw.decode("utf-8", errors="strict").replace("\r\n", "\n")
    check(text.endswith("\n") and not re.search(r"[\x00-\x09\x0b-\x1f\x7f-\x9f\u2028\u2029]", text),
          "invalid storage transcript framing")
    lines = [line for line in text.split("\n") if line.strip()]
    terminal = f"INSTRUMENTATION_RESULT: stream=PASS legacy resources SDK {api}"
    check([line for line in lines if line.startswith("INSTRUMENTATION_RESULT:")] == [terminal]
          and lines[-2:] == [terminal, "INSTRUMENTATION_CODE: -1"]
          and sum(line.startswith("INSTRUMENTATION_CODE:") for line in lines) == 1,
          "missing/conflicting storage terminal result")
    check(not any(fragment in text for fragment in (
        "INSTRUMENTATION_FAILED", "INSTRUMENTATION_ABORTED", "FAILURES!!!", "FAIL:",
        "Process crashed", "INSTRUMENTATION_STATUS: stack=", "INSTRUMENTATION_STATUS: Error="))
        and not any(line.startswith("INSTRUMENTATION_STATUS_CODE: -") for line in lines),
          "failed storage fixture may not provide success evidence")
    indices = [i for i, line in enumerate(lines) if MARKER in line]
    check(len(indices) == 2, "missing/repeated storage cleanup witness")
    width, height = PROFILES[api]
    hashes = {}
    process = None
    for index, (shape, scale, dpi) in zip(indices, SHAPES):
        check(0 < index < len(lines) - 3
              and lines[index - 1] == "INSTRUMENTATION_STATUS: stream="
              and lines[index + 1] == "INSTRUMENTATION_STATUS_CODE: 0",
              "storage witness absent from a successful status envelope")
        pattern = (rf"{MARKER} api={api} shape={shape} scale={scale} dpi={dpi} px={width}x{height} "
                   r"pid=([1-9][0-9]{0,9}) cancel=true confirm=true rebuilt=true sentinel=true "
                   r"before=([0-9a-f]{64}) after=([0-9a-f]{64})")
        match = re.fullmatch(pattern, lines[index])
        check(match is not None, "wrong/ambiguous storage case identity")
        pid = int(match[1])
        check(pid < 2**31 and (process is None or process == pid), "storage cases must share one real instrumentation")
        process = pid
        for stage, digest in (("confirm", match[2]), ("result", match[3])):
            hashes[f"storage-image-clear-{shape}-{scale}-{stage}.png"] = digest
    check(len(hashes) == 4 and len(set(hashes.values())) == 4, "missing/reused storage compositor frame")
    return hashes, (width, height)


def verify(folder, raw, api):
    expected, (width, height) = receipts(raw, api)
    for name, digest in expected.items():
        path = folder / name
        check(path.is_file() and not path.is_symlink() and 0 < path.stat().st_size <= 8*1024*1024,
              "missing/invalid storage compositor frame")
        data = path.read_bytes()
        check(hashlib.sha256(data).hexdigest() == digest, "storage compositor frame digest mismatch")
        # Reuse the already verified native decoder: original dimensions,
        # complete PNG/CRC/filters/opaque nonblank RGB(A), no resampling.
        decoded_account_ink(data, width, height, (0, 0, width, height))


if __name__ == "__main__":
    check(len(sys.argv) == 4, "expected raw transcript, API and evidence folder")
    verify(Path(sys.argv[3]), Path(sys.argv[1]).read_bytes(), sys.argv[2])
    print(f"STORAGE_IMAGE_CLEAR_VERIFIED api={sys.argv[2]} cases=2 frames=4 hashes=ok native_png=ok")
