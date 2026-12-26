#!/usr/bin/env python3
"""Extract only a failure-time exact-owner diagnostic PNG; never a test verdict."""
import re
import hashlib
from pathlib import Path
import struct
import sys

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "legacy-resources"))
from evidence import screenshot

PATTERNS = {
    "myspace": re.compile(r"^(?:INSTRUMENTATION_RESULT: stream=)?MYSPACE_FOCUS_WITNESS(?: |$)"),
    "au": re.compile(r"^(?:INSTRUMENTATION_RESULT: stream=)?FAIL: java\.lang\.AssertionError: target window never focused id=[0-9]+ AU_FOCUS_WITNESS(?: |$)"),
}


def rect(value):
    parts = tuple(int(x) for x in value.split(","))
    if len(parts)!=4 or parts[0]>=parts[2] or parts[1]>=parts[3]:
        raise ValueError("invalid bounds")
    return parts


def contains(outer, inner):
    return outer[0]<=inner[0] and outer[1]<=inner[1] and outer[2]>=inner[2] and outer[3]>=inner[3]


def defined(value):
    return 0<=value<2**31-1


def owned_receipt(text, kind):
    prefix = PATTERNS[kind]
    lines=text.splitlines()
    candidates=[(i,line) for i,line in enumerate(lines) if prefix.match(line)]
    if len(candidates)!=1:
        return None
    index,line=candidates[0]
    if not line.endswith(" capture=OWNED_FAILURE_DIAGNOSTIC"):
        return None
    if any(re.match(r"^(?:INSTRUMENTATION_RESULT: stream=)?PASS (?:myspace API19|AU-ANIMATION)\b",other)
           for other in lines):
        return None
    parts = re.findall(r"([A-Za-z][A-Za-z0-9]*)=([A-Za-z0-9_,-]+)",line)
    fields=dict(parts)
    if len(fields)!=len(parts):
        return None
    yes=("currentInstanceResumed","activityFocus","decorFocus","targetFocus","attached",
         "targetAttached","shown","targetShown","sameRoot","sameTarget","registryPresent",
         "registrySamePackage","registryFresh","registryVisible","afterExactOwner")
    if not all(fields.get(k)=="true" for k in yes) or not all(fields.get(k)=="false" for k in ("finishing","destroyed")):
        return None
    try:
        sdk=int(fields["sdk"]);local=int(fields["localWindowId"]);age=int(fields["failureAgeMs"])
        local_bounds=rect(fields["localBounds"])
        node_bounds=rect(fields["registryNodeBounds"])
        digest=fields["pngSha256"]
        if (sdk not in ((19,) if kind=="myspace" else (19,21,28))
                or not defined(local) or local!=int(fields["targetWindowId"]) or local!=int(fields["registryWindowId"])
                or not contains(local_bounds,node_bounds)
                or int(fields["tokenIdentity"])==0 or fields["tokenIdentity"]!=fields["childTokenIdentity"]
                or any(int(fields[k])==0 for k in ("activityIdentity","decorIdentity","targetIdentity"))
                or age<0 or int(fields["diagnosticMs"])<0 or not re.fullmatch(r"[a-f0-9]{64}",digest)):
            return None
        if sdk==19:
            if fields["registryType"]!="-1" or fields["registryActualWindowId"]!="-1":
                return None
        elif (fields["registryType"]!="1" or not defined(int(fields["registryActualWindowId"]))
                or int(fields["registryActualWindowId"])!=local
                or rect(fields["registryActualBounds"])!=local_bounds
                or fields["registryActive"]!="true" or fields["registryFocused"]!="true"):
            return None
        if kind=="myspace":
            fail=re.compile(r"^FAIL java\.lang\.AssertionError: offline retry/banner/focus did not settle after ([0-9]+) ms; lastRetry=(?:true|false) lastClickable=(?:true|false) lastFocus=(?:true|false) lastBanner=(?:true|false)$")
            # The fixture's actual assertion follows the witness, before cleanup.
            if index+1>=len(lines) or not (m:=fail.fullmatch(lines[index+1])) or int(m.group(1))!=age:
                return None
        elif int(fields["id"])!=int(fields["targetId"]):
            return None
        return digest
    except (KeyError,ValueError):
        return None


def validate(encoded, expected_sha):
    if len(encoded)>2*1024*1024:
        raise ValueError("oversize diagnostic")
    data=screenshot(encoded)
    if struct.unpack(">II",data[16:24])!=(240,240):
        raise ValueError("wrong diagnostic framebuffer")
    if hashlib.sha256(data).hexdigest()!=expected_sha:
        raise ValueError("diagnostic not the witnessed original frame")
    return data


def main():
    try:
        action, kind, trace = sys.argv[1:4]
        if kind not in PATTERNS or action not in ("check", "copy"):
            return 1
        digest=owned_receipt(Path(trace).read_text(encoding="utf-8"),kind)
        if digest is None:
            return 1
        if action == "copy":
            output = Path(sys.argv[4])
            data = validate(sys.stdin.buffer.read(2 * 1024 * 1024 + 1),digest)
            with output.open("xb") as fp:
                fp.write(data)
        return 0
    except (OSError, UnicodeError, ValueError, IndexError, TypeError):
        print("focus failure diagnostic unavailable", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
