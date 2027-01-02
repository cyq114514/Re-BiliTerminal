#!/usr/bin/env python3
"""Failure-only legacy boot evidence; no raw log, device command or recovery."""
import argparse
import json
import os
from pathlib import Path
import re
import stat

SAMPLE = 65536
REASONS = ("UNVERIFIED", "PID_CHECK_FAILED", "BOOT_DEADLINE", "IDENTITY_UNVERIFIED")
HINTS = {
    "KVM": rb"(?:kvm.{0,180}(?:permission denied|not available|not supported|failed|error)|(?:could not|failed to|unable to).{0,180}kvm)",
    "GRAPHICS": rb"(?:could not|failed to|unable to|error).{0,180}(?:egl|opengl|vulkan|swiftshader|gpu)",
    "MEMORY": rb"(?:out of memory|cannot allocate memory|bad_alloc|oom[- ]kill)",
    "FILE_OR_IMAGE": rb"(?:no space left on device|cannot open.{0,180}(?:image|avd)|(?:image|avd).{0,180}(?:corrupt|in use|locked))",
    "PROCESS_CRASH": rb"(?:segmentation fault|fatal signal|sigsegv|sigabrt|core dumped)",
    "ADB_TRANSPORT": rb"adb.{0,180}(?:offline|timed out|timeout|connection refused|failed|not connected)",
    "BOOT_LOG_MENTION": rb"(?:boot.completed|boot complete(?:d)?)",
}


def read_regular(path, limit, tail=False):
    """Bound samples and reject nonregular files (including FIFOs/symlinks)."""
    try:
        fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
        with os.fdopen(fd, "rb") as stream:
            info = os.fstat(stream.fileno())
            if not stat.S_ISREG(info.st_mode):
                return "UNREADABLE", None, b""
            size = info.st_size
            if size <= limit:
                raw = stream.read(limit)
                return ("COMPLETE" if raw else "EMPTY"), size, raw
            if not tail:
                return "TOO_LARGE", size, b""
            raw = stream.read(limit)
            stream.seek(max(limit, size - limit))
            raw += b"\n" + stream.read(limit)
            return "HEAD_TAIL", size, raw
    except FileNotFoundError:
        return "MISSING", None, b""
    except OSError:
        return "UNREADABLE", None, b""


def revision(path):
    state, _, raw = read_regular(path, 16384)
    if state != "COMPLETE":
        return None
    records = re.findall(rb"(?m)^Pkg\.Revision[ \t]*=[ \t]*([^\r\n]*)$", raw)
    if len(records) != 1:
        return None
    value = records[0].strip()
    if not re.fullmatch(rb"[0-9]{1,8}(?:\.[0-9]{1,8}){0,3}", value):
        return None
    return value.decode("ascii")


def build(log, reason, elapsed, probe, env):
    data = {"schema": 1, "stage": "boot", "diagnostic_only": True,
            "original_job": "FAILURE", "device_checks": "NOT_RUN",
            "automatic_test_retry": False, "merge_authorized": False,
            "cause": "UNVERIFIED", "failed_gate": reason, "elapsed_seconds": elapsed,
            "last_probe_pipeline_rc": probe}
    for key, name, pattern in (("sha", "GITHUB_SHA", r"[0-9a-f]{40}"),
                               ("run", "GITHUB_RUN_ID", r"[1-9][0-9]{0,19}"),
                               ("attempt", "GITHUB_RUN_ATTEMPT", r"[1-9][0-9]{0,9}"),
                               ("api", "API", "19|21|28")):
        value = env.get(name, "")
        data[key] = value if re.fullmatch(pattern, value) else None
    state, size, raw = read_regular(log, SAMPLE, tail=True)
    data["emulator_log"] = {"state": state, "size_bytes": size,
                            "hints": [name for name, regex in HINTS.items()
                                      if re.search(regex, raw, re.I)]}
    data["emulator_revision"] = None
    data["system_image_revision"] = None
    sdk = env.get("ANDROID_HOME", "")
    api = data["api"]
    if sdk.startswith("/") and api is not None:
        root = Path(sdk)
        image = "android-wear" if api == "28" else "default"
        data["emulator_revision"] = revision(root / "emulator/source.properties")
        data["system_image_revision"] = revision(root / f"system-images/android-{api}/{image}/x86/source.properties")
    return data


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("log")
    parser.add_argument("reason", choices=REASONS)
    parser.add_argument("elapsed", type=int)
    parser.add_argument("probe")
    args = parser.parse_args()
    statuses = args.probe.split()
    probe = None
    if len(statuses) == 3 and all(re.fullmatch(r"[0-9]{1,3}", x) and int(x) <= 255 for x in statuses):
        probe = list(map(int, statuses))
    print(json.dumps(build(args.log, args.reason, max(0, args.elapsed), probe, os.environ), sort_keys=True))


if __name__ == "__main__":
    main()
