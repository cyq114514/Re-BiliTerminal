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
    "tap-announcement-load", "tap-notice-attachment", "tap-remember", "tap-trust",
    "tap-login", "tap-login-name", "tap-login-password", "tap-provider", "tap-otp", "tap-verify",
    "tap-logout", "logout-consent", "tap-query", "tap-cancel", "tap-save-cancel-fixture", "tap-save-fixture",
    "tap-export-fixture", "tap-share-fixture", "tap-editor-other",
}
OWNER_PROBES = ("decor", "foreign", "mismatch", "hidden", "changed", "root", "legacy", "registry", "exact")
EXCEPTIONS = {
    "AssertionError", "IllegalStateException", "IllegalArgumentException",
    "RuntimeException", "IOException", "FileNotFoundException", "SecurityException",
    "NullPointerException", "InterruptedException", "TimeoutException",
    "ActivityNotFoundException", "BadTokenException", "InvocationTargetException",
    "ExecutionException", "IndexOutOfBoundsException", "UnsupportedOperationException",
    "ClassCastException", "ErrnoException", "JSONException", "RemoteException",
}
UI = "com.RobinNotBad.BiliClient.ui."
MANUAL = {"manualReadOnlySquareAtNormalScale", "manualReadOnlyRoundAtHighScale"}
CASES = {
    **{(UI + "HiwearAnnouncementDeviceTest", method): ((UI, "HiwearManualAnnouncementContract"),)
       for method in sorted(MANUAL)},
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
    summary = [f"HiWear diagnostic {tag} phase={phase} exception={exc}"]
    registry_timeout = 0
    # Only a unique, complete categorical owner-timeout immediately before the
    # first failure in the same fixed phase. Never log registry/owner IDs,
    # package strings, text or input. These are observations, not verdicts.
    if exc == "AssertionError" and phase in PHASES:
        index = lines.index(failure[0])
        observations = [line for line in lines[1:] if b" owner-timeout " in line]
        probe = (rb"[0-9]{1,12} " + re.escape(phase.encode("ascii"))
                 + rb" owner-timeout samples=([1-9][0-9]?)"
                 + b"".join(b" " + name.encode("ascii") + rb"=(0|[1-9][0-9]?)" for name in OWNER_PROBES))
        hit = re.fullmatch(probe, lines[index - 1]) if index > 1 and len(observations) == 1 else None
        if hit is not None:
            values = list(map(int, hit.groups()))
            if values[0] <= 80 and sum(values[1:]) == values[0]:
                counts = " ".join(f"{name}={count}" for name, count in zip(OWNER_PROBES, values[1:]))
                summary.append(f"HiWear owner timeout {tag} phase={phase} samples={values[0]} {counts}")
                if values[0] == values[1 + OWNER_PROBES.index("registry")]:
                    registry_timeout = values[0]
    if exc == "AssertionError" and phase == "tap-login-name":
        position = lines.index(failure[0])
        markers = [line for line in lines if b" ime-timeout " in line]
        if len(markers) == 1 and position > 1 and markers[0] == lines[position - 1]:
            hit = re.fullmatch(rb"[0-9]{1,12} tap-login-name ime-timeout "
                               rb"((?:0|[1-9][0-9]?)(?:,(?:0|[1-9][0-9]?)){9})", markers[0])
            if hit:
                values = list(map(int, hit[1].split(b",")))
                if 0 < values[0] <= 84 and all(a >= b for a, b in zip(values, values[1:])):
                    fields = "polls accepted exact noIme owner editor marker clear captured painted".split()
                    summary.append("HiWear IME timeout " + tag + " " + " ".join(
                        f"{name}={value}" for name, value in zip(fields, values)))
    # Only the first failed pre-touch proof in the two fixed submission fixtures.
    # This is observed category, not a diagnosis or a successful touch.
    if exc == "AssertionError" and phase in ("tap-login", "tap-verify"):
        position = lines.index(failure[0])
        markers = [line for line in lines if b" verify-pre-touch " in line]
        if len(markers) == 1 and position > 1 and markers[0] == lines[position - 1]:
            hit = re.fullmatch(rb"[0-9]{1,12} " + re.escape(phase.encode("ascii")) +
                               rb" verify-pre-touch (owner-changed|snapshot-unavailable|snapshot-changed)", markers[0])
            if hit:
                summary.append(f"HiWear verify pre-touch {tag} phase={phase} reason={hit[1].decode('ascii')}")
    # The scoped API30 manual attachment fallback has no effect on the
    # verdict. Accept only its unique fixed count receipt immediately after
    # the original first failure; never echo paths, window IDs or dump text.
    if phase == "tap-notice-attachment":
        position = lines.index(failure[0])
        manual = [line for line in lines[1:] if b" manual-registry " in line]
        pattern = (rb"[0-9]{1,12} tap-notice-attachment manual-registry attempts=([1-9][0-9]{0,3})"
                   rb" accepted=(0|[1-9][0-9]{0,3}) failed=(0|[1-9][0-9]{0,3})")
        hit = re.fullmatch(pattern, lines[position + 1]) if len(manual) == 1 and position + 1 < len(lines) else None
        if hit:
            attempted, accepted, failed = map(int, hit.groups())
            if accepted + failed == attempted:
                summary.append(f"HiWear manual registry {tag} attempts={attempted} accepted={accepted} failed={failed}")
                reasons = [line for line in lines[1:] if b" manual-last-rejection " in line]
                if failed and len(reasons) == 1 and lines[position+2:position+3] == reasons:
                    reason = re.fullmatch(rb"[0-9]{1,12} tap-notice-attachment manual-last-rejection "
                                          rb"(initial|return) (unknown|ime|route|root-or-focus|geometry|token)", reasons[0])
                    if reason:
                        summary.append(f"HiWear last registry rejection {tag} {reason[1].decode('ascii')} {reason[2].decode('ascii')}")
                        # Bind to this exact failed owner wait, not a prior success,
                        # a later diagnostic query or arbitrary window metadata.
                        if (exc == "AssertionError" and registry_timeout
                                and attempted >= registry_timeout and failed >= registry_timeout
                                and reason[2] == b"root-or-focus"):
                            samples = [line for line in lines[1:] if b" manual-root-focus " in line]
                            if len(samples) == 1 and lines[position+3:position+4] == samples:
                                pair = manual_focus_summary(samples[0])
                                if pair:
                                    summary.append(f"HiWear rejected registry pair {tag} {pair}")
                                    if (reason[1] == b"return" and failed == attempted == registry_timeout
                                            and pair == "first=1,1,true,true,false second=1,1,true,true,false"):
                                        ids = [x for x in lines if b" manual-return-identity " in x]
                                        if len(ids) == 1 and lines[position+4:position+5] == ids:
                                            kind = re.fullmatch(rb"[0-9]{1,12} tap-notice-attachment "
                                                                rb"manual-return-identity (account-above|other-layout)", ids[0])
                                            if kind:
                                                summary.append(f"HiWear return registry {tag} {kind[1].decode('ascii')}")
                                                if kind[1] == b"account-above" and tag == "square-100":
                                                    probes = [x for x in lines if b" manual-return-window-probe " in x]
                                                    if len(probes) == 1 and probes[0] == lines[-1] and lines.index(probes[0]) > position+4:
                                                        result = manual_return_window_summary(probes[0])
                                                        if result:
                                                            summary.append(result)
    return True, summary



def manual_return_window_summary(line):
    """Only fixed enums/booleans; a changed topology cannot disclose later state."""
    tri = rb"[u01]"
    rel = rb"[u0123]"
    # WM: relation, view-visible, has-surface, ready, anim, remove-exit,
    # destroying, removed, draw-state (1..5), app-type (1..3), not-touchable.
    wm = b",".join([rel] + [tri] * 7 + [rb"[u12345]", rb"[u123]", tri])
    # Input: relation, visible, focus, paused, not-touchable, empty,
    # overlaps the actual target rect, application type.
    inp = b",".join([rel] + [tri] * 6 + [rb"[u123]"])
    m = re.fullmatch(rb"[0-9]{1,12} tap-notice-attachment manual-return-window-probe stable=([01]) "
                     rb"baseline=(" + rel + b"," + rel + rb",[01],[01]) a11y=(" + b",".join([tri]*6) +
                     rb") wa=(" + wm + rb") wn=(" + wm + rb") ia=(" + inp + rb") in=(" + inp +
                     rb") finding=(unknown|old-interactive-window|retiring-or-registry|stale-registry-suspected)", line)
    if not m:
        return ""
    stable,base,regions,wa,wn,ia,inn,kind = (v.decode("ascii") for v in m.groups())
    b,a,w,n,i,j = (v.split(",") for v in (base,regions,wa,wn,ia,inn))
    if stable == "0" and (any(x != "u" for xs in (a,w,n,i,j) for x in xs) or kind != "unknown"):
        return ""
    if kind != "unknown":
        if not (stable == "1" and b == ["1","1","1","1"] and a[0] == "1"
                and n[0] == j[0] == "1" and "u" not in n+j and n[9] in ("1","2") and j[7] in ("1","2")
                and n[9] == j[7] and n[10] == j[4] and j[1] == j[2] == "1"):
            return ""
        if kind == "stale-registry-suspected":
            valid = w[0] == i[0] == "0"
        elif kind == "old-interactive-window":
            valid = (w[0] == i[0] == "1" and "u" not in w+i and w[9] in ("1","2") and i[7] in ("1","2")
                     and w[9] == i[7] and w[10] == i[4] and i[2] == "0" and w[2] == i[1] == i[6] == a[3] == "1" and i[3:6] == ["0","0","0"])
        else:
            valid = w[0] == "1" and "u" not in w and (
                (i[0] == "0" and w[2] == "0") or (i[0] == "1" and "u" not in i and
                    w[9] in ("1","2") and i[7] in ("1","2") and w[9] == i[7] and w[10] == i[4] and i[2] == "0" and
                    (w[2] == "0" or i[1] == "0" or i[4] == "1" or i[5] == "1")))
        if not valid:
            return ""
    return ("HiWear return window diagnostic square-100 stable=" + stable + " baseline=" + base +
            " a11y=" + regions + " wa=" + wa + " wn=" + wn + " ia=" + ia + " in=" + inn + " finding=" + kind)


def manual_focus_summary(line):
    count = rb"(0|[1-9][0-9]?)"
    flag = rb"(true|false)"
    sample = b",".join((count, count, flag, flag, rb"(true|false|u)"))
    both = re.fullmatch(rb"[0-9]{1,12} tap-notice-attachment manual-root-focus first="
                        + sample + rb" second=" + sample, line)
    if both is None:
        return ""
    parsed = []
    for groups in (both.groups()[:5], both.groups()[5:]):
        active, focused = int(groups[0]), int(groups[1])
        own_active, own_focused = groups[2:4]
        visible = groups[4]
        if ((own_active == b"true" and active == 0)
                or (own_focused == b"true" and focused == 0)
                or ((visible != b"u") != (own_active == own_focused == b"true"))):
            return ""
        exact = active == focused == 1 and own_active == own_focused == visible == b"true"
        parsed.append((exact, ",".join(part.decode("ascii") for part in groups)))
    if parsed[0][0] and parsed[1][0]:
        return ""  # The root-or-focus rejection cannot contain two exact roots.
    return "first=" + parsed[0][1] + " second=" + parsed[1][1]


def original_suite(xml_bytes, exact_outer=False):
    """Strict, bounded, single original UiReportListener suite; no verdict."""
    if not xml_bytes or len(xml_bytes) > JUNIT_LIMIT:
        return None
    # The original Android listener writes UTF-8. XML's automatic EOL
    # normalization would otherwise turn a lone CR into a fabricated stack
    # line boundary. Normalize genuine CRLF explicitly, reject leftover CR
    # and non-UTF-8 before parsing. This is only optional red attribution.
    xml_bytes = xml_bytes.replace(b"\r\n", b"\n")
    if b"\r" in xml_bytes or b"\x00" in xml_bytes:
        return None
    try:
        xml_text = xml_bytes.decode("utf-8")
    except UnicodeDecodeError:
        return None
    declaration = re.match(r"\A\ufeff?<\?xml(?=[ \t\n])[^?]*\?>", xml_text)
    if declaration:
        encoding = re.search(r"""\bencoding[ \t\n]*=[ \t\n]*(['"])([^'"]+)\1""",
                             declaration[0])
        if encoding and encoding[2].lower() != "utf-8":
            return None
    if re.search(r"<!\s*(?:DOCTYPE|ENTITY)\b", xml_text, re.I):
        return None
    try:
        root = ET.fromstring(xml_text)
    except (ET.ParseError, ValueError):
        return None
    if root.tag != "testsuites" or len(root) != 1:
        return None
    suite = root[0]
    # New general attribution uses the exact original listener outer shape;
    # the existing HiWear diagnostic keeps its prior compatible parsing.
    if exact_outer and (root.attrib or (root.text or "").strip() or (suite.tail or "").strip()):
        return None
    if suite.tag != "testsuite" or suite.get("name") != "ui-smoke":
        return None
    return suite


def failed_locations(xml_bytes):
    """Bind fixed package, class, file, line to a unique failing JUnit method."""
    suite = original_suite(xml_bytes)
    if suite is None:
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
        trace = failure.text.split("\n")
        if key[1] in MANUAL:
            # Do not attribute secondary exceptions or causes to the primary failure.
            primary = []
            for line in trace[1:]:
                if not re.match(r"^[ \t]+at ", line):
                    break
                primary.append(line)
            trace = primary
        for line in trace:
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
        if key[1] in MANUAL and seen and trace and re.fullmatch(
                r"[ \t]+at " + re.escape(UI) + r"HiwearManualAnnouncementContract[.]painted\("
                r"HiwearManualAnnouncementContract[.]java:[1-9][0-9]{0,4}\)", trace[0]):
            header = "no two real stable complete glyph frames loaded "
            message = failure.get("message", "")
            match = re.fullmatch(header + r"([1-9][0-9]{0,2}(?:,(?:0|[1-9][0-9]{0,2})){5})", message)
            if match and failure.text.split("\n", 1)[0] == "java.lang.AssertionError: " + message:
                counts = list(map(int, match[1].split(",")))
                if counts[0] <= 134 and counts == sorted(counts, reverse=True):
                    output.append(f"HiWear loaded {key[1]} polls/owners/targets/frames/stable/qualified={match[1]}")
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
