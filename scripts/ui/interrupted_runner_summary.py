#!/usr/bin/env python3
"""Red-only observation of the original Standard runner, never failure attribution.

Raw am instrument -r output has no authenticated framing for multiline payloads.
Even an exact protocol prefix or crash/transport signature is only an observation,
not proof of a product/infra cause, pass, or permission to retry.
"""
import importlib.util
import json
import os
from pathlib import Path
import re
import stat
import sys

from hiwear_failure_summary import complete_lines, original_suite, JUNIT_LIMIT
from standard_failure_summary import CLASSES, MAX_CASES, SOURCE_LIMIT
from junit_evidence import _suite, _unique_keys

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[1]
spec = importlib.util.spec_from_file_location("instrumentation_budget", HERE / "instrumentation-budget.py")
budget = importlib.util.module_from_spec(spec)
spec.loader.exec_module(budget)

LIMIT = 4 * 1024 * 1024
UNKNOWN = "Standard interrupted runner: cause=UNKNOWN last=NONE status=UNKNOWN terminal=UNKNOWN"
STATUS = {1: "STARTED", 0: "END_REPORTED", -1: "ERROR_REPORTED",
          -2: "FAILURE_REPORTED", -4: "ASSUMPTION_REPORTED"}
ADB = {
    b"adb: device offline": "ADB_OFFLINE_SIGNATURE",
    b"adb: error: device offline": "ADB_OFFLINE_SIGNATURE",
    b"adb: device 'emulator-5554' not found": "ADB_MISSING_SIGNATURE",
    b"adb: error: closed": "ADB_CLOSED_SIGNATURE",
}


def read_regular(path, limit):
    # Device artifacts are not trusted paths. Bound the read and reject
    # symlinks, FIFOs and other non-regular files without echoing filenames.
    fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    with os.fdopen(fd, "rb") as stream:
        if not stat.S_ISREG(os.fstat(stream.fileno()).st_mode):
            raise ValueError("not a regular file")
        raw = stream.read(limit + 1)
    if len(raw) > limit:
        raise ValueError("oversize")
    return raw


def inventory(root, csv, manifest):
    selected = csv.split(",")
    if len(selected) != len(set(selected)) or not set(selected) <= CLASSES:
        raise ValueError("class contract")
    methods = set()
    for cls in selected:
        path = root / "app/src/androidTest/java" / Path(*cls.split(".")).with_suffix(".java")
        methods.update(budget.direct_tests(read_regular(path, SOURCE_LIMIT).decode("utf-8"), cls))
    if not 0 < len(methods) <= MAX_CASES or any(len(x.split("#")[1]) > 128 for x in methods):
        raise ValueError("method inventory")
    policy = json.loads(read_regular(manifest, 65536), object_pairs_hook=_unique_keys)
    if (not isinstance(policy, dict) or set(policy) != {"version", "required_methods", "allowed_skips"}
            or type(policy["version"]) is not int or policy["version"] != 1
            or not isinstance(policy["required_methods"], list) or not policy["required_methods"]
            or not isinstance(policy["allowed_skips"], dict)):
        raise ValueError("method contract")
    required, skips = policy["required_methods"], policy["allowed_skips"]
    if (not all(isinstance(x, str) and x in methods for x in required)
            or len(set(required)) != len(required)
            or set(required) & skips.keys()
            or not all(k in methods and isinstance(v, str) and v.strip() for k, v in skips.items())):
        raise ValueError("method contract")
    return methods


def complete_xml(path, methods):
    # The ordinary XML reporter remains authoritative. A valid complete
    # membership report already has independent attribution; don't duplicate it.
    try:
        suite = original_suite(read_regular(path, JUNIT_LIMIT), exact_outer=True)
        if suite is None:
            return False
        rows, _ = _suite(suite)
        return len(rows) == len(methods) and {row.id for row in rows} == methods
    except (OSError, ValueError, UnicodeError, RecursionError):
        return False


class Observation(budget.Progress):
    """Use the existing source/identity/status-block parser, but no budget policy."""
    def __init__(self, methods):
        super().__init__(methods)
        self.last = None
        self.result_keys = set()
        self.crash_signature = False
        self.terminal = "NONE_REPORTED"

    def accepts_completion(self, code, name):
        # A seen failure/assumption is an observed runner code, not a pass.
        # Ignore without a start is unsupported by the direct-test inventory.
        return code in (0, -1, -2, -4)

    def can_tail(self, now, limit=None):
        return False

    def complete(self):
        return False

    def status(self, code, now):
        before = self.active
        super().status(code, now)
        if self.valid:
            if code == 1 and self.active != before:
                self.last = (self.active[0], STATUS[code])
            elif before is not None and self.active is None:
                self.last = (before[0], STATUS[code])

    def line(self, row, now):
        if self.finish:
            if row.strip():
                self.valid = False
            return
        if row.startswith(b"INSTRUMENTATION_STATUS"):
            if self.result_keys:
                self.valid = False
            else:
                super().line(row, now)
                if not row.startswith((b"INSTRUMENTATION_STATUS:", b"INSTRUMENTATION_STATUS_CODE:")):
                    self.valid = False
            return
        result = re.fullmatch(rb"INSTRUMENTATION_RESULT: (shortMsg|stream)=(.*)", row)
        if result:
            key, value = result.groups()
            if self.fields or key in self.result_keys:
                self.valid = False
            else:
                self.result_keys.add(key)
                if key == b"shortMsg":
                    self.crash_signature = value == b"Process crashed."
            return
        if row.startswith(b"INSTRUMENTATION_CODE:"):
            if self.fields:
                self.valid = False
            elif (row == b"INSTRUMENTATION_CODE: 0" and self.crash_signature
                  and self.result_keys == {b"shortMsg"}):
                # Android 8.0 ActivityManagerService.handleAppDiedLocked
                # emits this exact shortMsg-only bundle and RESULT_CANCELED.
                # Extra/opaque result keys cannot qualify this signature.
                self.terminal = "PROCESS_CRASH_SIGNATURE"
            elif (row == b"INSTRUMENTATION_CODE: -1" and self.result_keys == {b"stream"}
                  and self.active is None and self.completed == self.methods):
                self.terminal = "RUNNER_END_REPORTED"
            else:
                self.valid = False
            self.finish = True
            return
        if row in ADB and not self.fields and not self.result_keys:
            self.terminal = ADB[row]
            self.finish = True
            return
        # A malformed reserved marker or a terminal inside a still-open status
        # is uncertain, not a second usable observation. Opaque stream/stack
        # continuations are never retained or printed.
        if row.startswith((b"INSTRUMENTATION_", b"adb:")):
            self.valid = False
        elif row.strip() and not ({b"stream", b"stack"} & self.fields.keys()
                                  or b"stream" in self.result_keys):
            self.valid = False


def summary(raw, methods):
    lines = complete_lines(raw)
    if not lines or len(raw) > LIMIT or b"\x00" in raw:
        return UNKNOWN
    obs = Observation(methods)
    for row in lines:
        if len(row) > 65536:
            return UNKNOWN
        obs.line(row, 0)
        if not obs.valid:
            return UNKNOWN
    if obs.fields or (obs.result_keys and not obs.finish):
        return UNKNOWN
    if obs.last is None and not obs.finish:
        return UNKNOWN
    name, status = obs.last if obs.last else ("NONE", "UNKNOWN")
    return f"Standard interrupted runner: cause=UNKNOWN last={name} status={status} terminal={obs.terminal}"


def observe(transcript, xml, manifest, csv):
    try:
        methods = inventory(ROOT, csv, manifest)
        if complete_xml(xml, methods):
            return None
        return summary(read_regular(transcript, LIMIT), methods)
    except (OSError, ValueError, TypeError, IndexError, UnicodeError, RecursionError):
        return UNKNOWN


if __name__ == "__main__":
    result = observe(*sys.argv[1:]) if len(sys.argv) == 5 else UNKNOWN
    if result is not None:
        print(result)
