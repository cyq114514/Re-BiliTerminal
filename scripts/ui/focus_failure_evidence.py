#!/usr/bin/env python3
"""Extract only a failure-time exact-owner diagnostic PNG; never a test verdict."""
import re
from pathlib import Path
import struct
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "legacy-resources"))
from evidence import screenshot

PATTERNS = {
    "myspace": re.compile(r"^(?:INSTRUMENTATION_RESULT: stream=)?MYSPACE_FOCUS_WITNESS(?: |$)"),
    "au": re.compile(r"^(?:INSTRUMENTATION_RESULT: stream=)?FAIL: java\.lang\.AssertionError: target window never focused id=[0-9]+ AU_FOCUS_WITNESS(?: |$)"),
}


def owned_receipt(text, kind):
    prefix = PATTERNS[kind]
    candidates = [line for line in text.splitlines() if prefix.match(line)]
    if len(candidates) != 1 or not candidates[0].endswith(" capture=OWNED_FAILURE_DIAGNOSTIC"):
        return False
    parts = re.findall(r"([A-Za-z][A-Za-z0-9]*)=([A-Za-z0-9_-]+)", candidates[0])
    fields = dict(parts)
    if len(fields) != len(parts):
        return False
    yes = ("currentInstanceResumed","activityFocus","decorFocus","targetFocus","attached",
           "targetAttached","shown","targetShown","sameRoot","sameTarget","registryPresent",
           "registrySamePackage","registryFresh","registryVisible","afterExactOwner")
    no = ("finishing","destroyed")
    if not all(fields.get(k)=="true" for k in yes) or not all(fields.get(k)=="false" for k in no):
        return False
    try:
        sdk = int(fields["sdk"])
        local = int(fields["localWindowId"])
        if (sdk not in ((19,) if kind=="myspace" else (19,21,28)) or local < 0
                or local != int(fields["targetWindowId"]) or local != int(fields["registryWindowId"])
                or int(fields["tokenIdentity"]) == 0 or fields["tokenIdentity"] != fields["childTokenIdentity"]
                or any(int(fields[k]) == 0 for k in ("activityIdentity","decorIdentity","targetIdentity"))
                or int(fields["failureAgeMs"]) < 0 or int(fields["diagnosticMs"]) < 0):
            return False
        return (sdk==19 and fields.get("registryType")=="-1") or (
                sdk>=21 and fields.get("registryType")=="1"
                and fields.get("registryActive")=="true" and fields.get("registryFocused")=="true")
    except (KeyError,ValueError):
        return False


def validate(encoded):
    if len(encoded) > 2 * 1024 * 1024:
        raise ValueError("oversize diagnostic")
    data = screenshot(encoded)
    if struct.unpack(">II", data[16:24]) != (240, 240):
        raise ValueError("wrong diagnostic framebuffer")
    return data


def main():
    try:
        action, kind, trace = sys.argv[1:4]
        if kind not in PATTERNS or action not in ("check", "copy"):
            return 1
        if not owned_receipt(Path(trace).read_text(encoding="utf-8"), kind):
            return 1
        if action == "copy":
            output = Path(sys.argv[4])
            data = validate(sys.stdin.buffer.read(2 * 1024 * 1024 + 1))
            with output.open("xb") as fp:
                fp.write(data)
        return 0
    except (OSError, UnicodeError, ValueError, IndexError, TypeError):
        print("focus failure diagnostic unavailable", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
