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
                   r"before=([0-9a-f]{64}) after=([0-9a-f]{64}) retired=true warning=(true|false)")
        match = re.fullmatch(pattern, lines[index])
        check(match is not None, "wrong/ambiguous storage case identity")
        check(match[4] == "false" or (api == "28" and shape == "square"), "unexpected warning action")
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


def failure_diagnostic(raw, api):
    """Report only exact allowed fixed fields from the primary failed storage frame.

    Never promote an invalid result, print raw exception/log content, or infer a
    specific system overlay. The original old-suite result gate remains red.
    """
    if api not in PROFILES:
        return ""
    try:
        lines = [line for line in raw.decode("utf-8", errors="strict").splitlines() if line.strip()]
    except UnicodeError:
        return ""
    results = [line for line in lines if line.startswith("INSTRUMENTATION_RESULT:")]
    if (len(results) != 1 or lines[-1:] != ["INSTRUMENTATION_CODE: 0"]
            or sum(line.startswith("INSTRUMENTATION_CODE:") for line in lines) != 1):
        return ""
    prefix = "INSTRUMENTATION_RESULT: stream=FAIL: java.lang.AssertionError: "
    if not results[0].startswith(prefix):
        return ""
    value = results[0][len(prefix):]
    flag = r"(?:true|false)"
    owner = r"(?:none|unknown|app|android|systemui|launcher|other)"
    profile = r"shape=(?:square|round) dpi=[0-9]{1,4}"
    size = r"[0-9]{1,5}x[0-9]{1,5}"
    ready = rf"STORAGE_CLEAR_READY {profile} focus={flag} finishing={flag} destroyed={flag} rows=[0-9]{{1,3}} owner={owner}"
    action = (rf"STORAGE_CLEAR_ACTION {profile} action=(?:cancel|confirm) owner={owner} "
              rf"(?:target=false|target=true size={size} clip={size} viewport={size} "
              rf"scroll={flag} y=-?[0-9]{{1,5}} up={flag} down={flag} settled={flag})")
    method = "reachStorageView" if re.fullmatch(ready, value) else "touchConfirmation" if re.fullmatch(action, value) else None
    if method is None:
        return ""
    primary = lines[lines.index(results[0])+1:]
    # Only the exception's direct stack, not a later cause or log line.
    direct = []
    for line in primary:
        if not re.match(r"\s*at ", line):
            break
        direct.append(line)
    expected = (r"\s*at com\.RobinNotBad\.BiliClient\.ui\.LegacyResourcesAcceptance\." + method
                + r"\(LegacyResourcesAcceptance\.java:[1-9][0-9]{0,4}\)")
    return value if any(re.fullmatch(expected, line) for line in direct) else ""


if __name__ == "__main__":
    if len(sys.argv) == 4 and sys.argv[1] == "diagnostic":
        value = failure_diagnostic(Path(sys.argv[2]).read_bytes(), sys.argv[3])
        if value:
            print(value)
        sys.exit(0)
    check(len(sys.argv) == 4, "expected raw transcript, API and evidence folder")
    raw = Path(sys.argv[1]).read_bytes()
    verify(Path(sys.argv[3]), raw, sys.argv[2])
    print("STORAGE_WINDOW retired=true warning=" + ("true" if b" warning=true" in raw else "false"))
    print(f"STORAGE_IMAGE_CLEAR_VERIFIED api={sys.argv[2]} cases=2 frames=4 hashes=ok native_png=ok")
