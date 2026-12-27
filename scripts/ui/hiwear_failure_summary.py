#!/usr/bin/env python3
"""Optional red-only diagnostics from the isolated HiWear fixtures, never a verdict."""
from pathlib import Path
import re
import sys
import xml.etree.ElementTree as ET

ACCOUNT_LIMIT = 131072
JUNIT_LIMIT = 4 * 1024 * 1024
TAGS = {"square-100", "square-180", "round-100", "round-180"}
PHASES = {
    "start", "baseline-density", "sink-preflight", "initial-announcement",
    "fixture-ime-select", "account-entry-ready", "restore-density-rebuilt",
    "restore-density-ordinary", "legacy-storage-preflight", "backup-preserve",
    "backup-full", "backup-default", "export-self-monitor-result",
    "export-provider-monitor-result", "shot-remember", "shot-trust",
    "shot-remember-on", "shot-provider", "shot-challenge", "shot-trust-on",
    "shot-history-file", "shot-history",
}
EXCEPTIONS = {
    "AssertionError", "IllegalStateException", "IllegalArgumentException",
    "RuntimeException", "IOException", "FileNotFoundException", "SecurityException",
    "NullPointerException", "InterruptedException", "TimeoutException",
    "ActivityNotFoundException", "BadTokenException", "InvocationTargetException",
    "ExecutionException", "IndexOutOfBoundsException", "UnsupportedOperationException",
    "ClassCastException", "ErrnoException", "JSONException", "RemoteException",
}
UI = "com.RobinNotBad.BiliClient.ui."
CASES = {
    (UI + "HiwearAnnouncementDeviceTest", "automaticMenuAndRecommendation"): (
        (UI, "HiwearAutomaticContract"),
    ),
    (UI + "HiwearAccountDeviceTest", "explicitAccountAttachmentSquareNormal"): (
        ("com.RobinNotBad.BiliClient.hiwear.", "HiwearAccountUiContract"),
        (UI, "HiwearAccountVisualEvidence"),
    ),
    (UI + "HiwearAccountDeviceTest", "explicitAccountAttachmentRoundHigh"): (
        ("com.RobinNotBad.BiliClient.hiwear.", "HiwearAccountUiContract"),
        (UI, "HiwearAccountVisualEvidence"),
    ),
}


def bounded(path, limit):
    with Path(path).open("rb") as source:
        data = source.read(limit + 1)
    return data if len(data) <= limit else None


def complete_lines(data):
    """Only complete LF/CRLF lines; embedded CR and a truncated edge are not evidence."""
    if not data or not data.endswith(b"\n"):
        return None
    data = data.replace(b"\r\n", b"\n")
    if b"\r" in data:
        return None
    return data.split(b"\n")[:-1]


def account_summary(data, tag):
    """Return (well-formed diagnostic envelope, optional fixed-category line)."""
    if tag not in TAGS or data is None or len(data) > ACCOUNT_LIMIT:
        return False, []
    lines = complete_lines(data)
    marker = b"HIWEAR_DIAGNOSTIC_ONLY"
    header = (f"HIWEAR_DIAGNOSTIC_ONLY schema=1 tag={tag}").encode("ascii")
    if not lines or lines[0] != header or sum(line.lstrip().startswith(marker) for line in lines) != 1:
        return False, []
    failure = [line for line in lines[1:] if b" first-failure " in line]
    if len(failure) != 1:
        return True, []
    match = re.fullmatch(rb"[0-9]{1,12} ([a-z0-9-]{1,48}) first-failure ([A-Za-z][A-Za-z0-9_]{0,47})",
                         failure[0])
    if match is None:
        return True, []
    phase, exc = (part.decode("ascii") for part in match.groups())
    if phase not in PHASES:
        tap = re.fullmatch(r"tap-resource-(-1|[1-9][0-9]{0,9})", phase)
        if tap is None or int(tap[1]) > 2147483647:
            return True, []
        # A generated Android resource ID varies across APKs. Report the fixed
        # operation category only, not a value supplied by a diagnostic file.
        phase = "tap-resource"
    if exc not in EXCEPTIONS:
        return True, []
    # Sidecar contract-line numbers alone do not prove a class/file identity:
    # derive location from the exact runner's legacy stack or JUnit below.
    return True, [f"HiWear diagnostic {tag} phase={phase} exception={exc}"]


def failed_locations(xml_bytes):
    """Bind fixed package, class, file, line to a unique failing JUnit method."""
    if not xml_bytes or len(xml_bytes) > JUNIT_LIMIT:
        return []
    # The original Android listener writes UTF-8. XML's automatic EOL
    # normalization would otherwise turn a lone CR into a fabricated stack
    # line boundary. Normalize genuine CRLF explicitly, reject leftover CR
    # and non-UTF-8 before parsing. This is only optional red attribution.
    xml_bytes = xml_bytes.replace(b"\r\n", b"\n")
    if b"\r" in xml_bytes or b"\x00" in xml_bytes:
        return []
    try:
        xml_text = xml_bytes.decode("utf-8")
    except UnicodeDecodeError:
        return []
    declaration = re.match(r"\A\ufeff?<\?xml(?=[ \t\n])[^?]*\?>", xml_text)
    if declaration:
        encoding = re.search(r"""\bencoding[ \t\n]*=[ \t\n]*(['"])([^'"]+)\1""",
                             declaration[0])
        if encoding and encoding[2].lower() != "utf-8":
            return []
    if re.search(r"<!\s*(?:DOCTYPE|ENTITY)\b", xml_text, re.I):
        return []
    try:
        root = ET.fromstring(xml_text)
    except (ET.ParseError, ValueError):
        return []
    if root.tag != "testsuites" or len(root) != 1:
        return []
    suite = root[0]
    if suite.tag != "testsuite" or suite.get("name") != "ui-smoke":
        return []
    output = []
    for key, allowed in CASES.items():
        cases = [case for case in suite.findall("testcase")
                 if (case.get("classname"), case.get("name")) == key]
        if len(cases) != 1:
            continue
        case = cases[0]
        failures = case.findall("failure")
        if len(failures) != 1 or case.find("skipped") is not None or case.find("error") is not None:
            continue
        failure = failures[0]
        # Numeric XML references can decode into CR even after literal line
        # endings were checked. Never interpret such a trace as physical lines.
        if (len(failure) or not failure.text or not failure.text.endswith("\n")
                or "\r" in failure.text):
            continue
        # Do not inspect or print failure-message attributes, input text or
        # arbitrary stacks. Only exact class/file bindings with bounded lines.
        seen = []
        for line in failure.text.split("\n"):
            for package, name in allowed:
                frame = re.fullmatch(
                    r"[ \t]+at " + re.escape(package + name) +
                    r"\.[A-Za-z_$][A-Za-z0-9_$]{0,127}\(" + re.escape(name) +
                    r"\.java:([1-9][0-9]{0,4})\)", line)
                if frame:
                    location = f"{name}.java:{frame[1]}"
                    if location not in seen:
                        seen.append(location)
                    break
            if len(seen) >= 4:
                break
        output.extend(f"HiWear failed {key[1]} {location}" for location in seen)
    return output


def main(args):
    try:
        if len(args) == 3 and args[0] == "account":
            valid, lines = account_summary(bounded(args[1], ACCOUNT_LIMIT), args[2])
            if not valid:
                return 1
        elif len(args) == 2 and args[0] == "junit":
            lines = failed_locations(bounded(args[1], JUNIT_LIMIT))
        else:
            return 2
    except (OSError, ValueError):
        return 1
    for line in lines:
        print(line)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
