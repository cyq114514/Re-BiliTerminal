"""Shared, scoped observation of the KitKat acore boot crash.

The AOSP KitKat ContactsProvider occasionally crashes ``android.process.acore``
while booting, before any APK is installed.  Only that OS-owned failure is
retryable; business assertions and every other failure stay terminal.
"""

from __future__ import annotations

import importlib.util
import json
import os
from pathlib import Path
import subprocess
import sys


MARKER = b"OS_INFRA_FAILURE: android.process.acore\n"
API19 = "19"
_GUEST_MODULE = None


def adb_output(serial, *args, timeout=15):
    command = ["adb"]
    if serial:
        command += ["-s", serial]
    command += list(args)
    return subprocess.check_output(
        command, timeout=timeout, stderr=subprocess.DEVNULL
    ).decode("utf-8", "replace")


def _guest():
    global _GUEST_MODULE
    if _GUEST_MODULE is None:
        path = Path(__file__).with_name("kitkat-au-guest.py")
        spec = importlib.util.spec_from_file_location("kitkat_au_guest_shared", path)
        module = importlib.util.module_from_spec(spec)
        spec.loader.exec_module(module)
        _GUEST_MODULE = module
    return _GUEST_MODULE


def marker_is_acore(path):
    try:
        return Path(path).read_bytes() == MARKER
    except OSError:
        return False


def resolve_serial(env=None, adb=adb_output):
    env = os.environ if env is None else env
    serial = (env.get("ANDROID_SERIAL") or "").strip()
    if serial:
        return serial
    try:
        raw = adb(None, "get-serialno")
    except Exception:
        return None
    for line in raw.splitlines():
        serial = line.strip()
        if serial and serial != "unknown":
            return serial
    return None


def device_sdk(serial, adb=adb_output):
    return adb(serial, "shell", "getprop", "ro.build.version.sdk").strip()


def detect(serial, adb=adb_output):
    guest = _guest()

    def run(*args):
        return adb(serial, *args)

    window = guest.collect(run, "dumpsys window windows", "window")
    logs = guest.collect(
        run, "logcat -d -v brief -s AndroidRuntime:E '*:S'", "logcat"
    )
    return guest.os_evidence(window, logs)


def write_failure(out_dir, evidence, **extra):
    directory = Path(out_dir)
    directory.mkdir(parents=True, exist_ok=True)
    payload = {
        "acore_crash": bool(evidence.get("acore_crash")),
        "os_dialog": bool(evidence.get("os_dialog")),
        "acore_frames": list(evidence.get("acore_frames") or []),
    }
    payload.update(extra)
    (directory / "kitkat-acore-guard.json").write_text(
        json.dumps(payload, sort_keys=True) + "\n"
    )
    (directory / "kitkat-os-failed.txt").write_bytes(MARKER)


def guard(out_dir, serial=None, *, env=None, adb=adb_output):
    """Return 0 clean/other API, 1 exact acore evidence, 2 guard unavailable."""
    try:
        serial = serial or resolve_serial(env, adb=adb)
        if serial is None:
            raise RuntimeError("no adb serial")
        sdk = device_sdk(serial, adb=adb)
    except Exception as error:
        print(
            "[kitkat-acore-guard] adb unavailable: %s" % error,
            file=sys.stderr,
            flush=True,
        )
        return 2
    if sdk != API19:
        return 0
    try:
        evidence = detect(serial, adb=adb)
    except Exception as error:
        print(
            "[kitkat-acore-guard] observation failed: %s" % error,
            file=sys.stderr,
            flush=True,
        )
        return 2
    if evidence["os_dialog"] or evidence["acore_crash"]:
        write_failure(out_dir, evidence, api=sdk, serial=serial)
        print("OS_INFRA_FAILURE: android.process.acore", file=sys.stderr, flush=True)
        return 1
    return 0
