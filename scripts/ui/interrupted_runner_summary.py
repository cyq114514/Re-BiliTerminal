#!/usr/bin/env python3
"""Red-only observation of the original Standard runner, never failure attribution.

Raw am instrument -r output has no authenticated framing for multiline payloads.
Even an exact protocol prefix or crash/transport signature is only an observation,
not proof of a product/infra cause, pass, or permission to retry.
"""
import json
import os
import re
import stat
import sys

from hiwear_failure_summary import complete_lines, original_suite, JUNIT_LIMIT
from standard_failure_summary import MAX_CASES, selected_methods
from junit_evidence import _suite, _unique_keys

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


def inventory(csv, manifest):
    methods = {cls + "#" + name for cls, name in selected_methods(csv)}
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


class Observation:
    """Recognize complete AndroidJUnitRunner blocks without changing any deadlines."""
    CORE = {b"class", b"test", b"id", b"numtests", b"current"}

    def __init__(self, methods):
        self.methods = methods
        self.fields = {}
        self.completed = set()
        self.active = None
        self.valid = True
        self.finish = False
        self.last = None
        self.result_keys = set()
        self.crash_signature = False
        self.terminal = "NONE_REPORTED"

    def status(self, row):
        field = re.fullmatch(rb"INSTRUMENTATION_STATUS: ([A-Za-z0-9_-]{1,48})=(.*)", row)
        if field:
            key, value = field.groups()
            if key in self.fields or len(self.fields) >= 16 or (key in self.CORE and len(value) > 512):
                self.valid = False
            else:
                self.fields[key] = value if key in self.CORE else b""
            return
        marker = re.fullmatch(rb"INSTRUMENTATION_STATUS_CODE: (0|1|2|-1|-2|-4)", row)
        if not marker:
            self.valid = False
            return
        code = int(marker[1])
        fields, self.fields = self.fields, {}
        if fields.keys() == {b"stream"} and code in (0, 2):
            return
        if fields.keys() == {b"hiwear_boundary"} and code == 2:
            return
        required = self.CORE | {b"stream"}
        allowed = required | ({b"stack"} if code < 0 else set())
        if (not required <= fields.keys() <= allowed or fields[b"id"] != b"AndroidJUnitRunner"
                or fields[b"current"] != str(len(self.completed) + 1).encode()
                or fields[b"numtests"] != str(len(self.methods)).encode()):
            self.valid = False
            return
        try:
            name = (fields[b"class"] + b"#" + fields[b"test"]).decode("ascii")
        except UnicodeDecodeError:
            self.valid = False
            return
        if name not in self.methods or name in self.completed:
            self.valid = False
            return
        if code == 1 and self.active is None:
            self.active = name
        elif code in (0, -1, -2, -4) and self.active == name:
            self.completed.add(name)
            self.active = None
        else:
            self.valid = False
            return
        self.last = (name, STATUS[code])

    def line(self, row):
        if self.finish:
            if row.strip():
                self.valid = False
            return
        if row.startswith(b"INSTRUMENTATION_STATUS"):
            if self.result_keys:
                self.valid = False
            else:
                self.status(row)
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
        obs.line(row)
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
        methods = inventory(csv, manifest)
        if complete_xml(xml, methods):
            return None
        return summary(read_regular(transcript, LIMIT), methods)
    except (OSError, ValueError, TypeError, IndexError, UnicodeError, RecursionError):
        return UNKNOWN


def foreground(raw):
    # Only return fixed categories. Never save the dumpsys activity list.
    lines = complete_lines(raw)
    if not lines or len(raw) > LIMIT:
        return "UNKNOWN"
    found = set()
    for row in lines:
        match = re.match(rb"^\s*(?:mResumedActivity|topResumedActivity)[:=]\s*ActivityRecord\{"
                         rb"[0-9a-f]+ u0 ([^ ]+) t[0-9]+[ }]", row)
        if match:
            found.add(match[1])
    if len(found) != 1:
        return "UNKNOWN"
    component = found.pop()
    if component == (b"com.google.android.wearable.sysui/"
                     b"com.google.android.clockwork.sysui.experiences.charging.ChargingActivity"):
        return "WEAR_CHARGING"
    if component.startswith(b"com.RobinNotBad.BiliClient.re.test/"):
        return "APP"
    return "OTHER"


if __name__ == "__main__":
    if sys.argv[1:] == ["--foreground"]:
        print(foreground(sys.stdin.buffer.read(LIMIT + 1)))
        sys.exit(0)
    result = observe(*sys.argv[1:]) if len(sys.argv) == 5 else UNKNOWN
    if result is not None:
        print(result)
