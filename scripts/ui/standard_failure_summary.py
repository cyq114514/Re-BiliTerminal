#!/usr/bin/env python3
"""Optional fixed failure IDs for original Standard UiReportListener evidence.

The JUnit gate remains the authority. Only exact runner-selected test classes
and checked-in @Test method identifiers may be printed, never device-supplied
messages, parameter names or arbitrary stack text.
"""
from pathlib import Path
import re
import sys

from hiwear_failure_summary import bounded, original_suite, JUNIT_LIMIT
sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from junit_evidence import _suite, EvidenceError

ROOT = Path(__file__).resolve().parents[2]
BASE = "com.RobinNotBad.BiliClient."
SOURCE = ROOT / "app/src/androidTest/java"
CLASSES = frozenset({
    *(BASE + "ui." + c for c in (
        "UiSmokeTest", "RoundLayoutDeviceTest", "DanmakuRetirementDeviceTest",
        "P2LifecycleDeviceTest", "RotarySensitivityDeviceTest", "VersionCodenameDeviceTest",
        "HiwearAnnouncementDeviceTest", "HiwearAccountDeviceTest",
        "WatchVisualAuditDeviceTest", "BuiltinImagePickerDeviceTest",
        "PlayerResumeDeviceTest", "PlayerBatteryAudioDeviceTest", "PlayerResourceGrowthDeviceTest",
        "ShortVideoLoadDeviceTest", "OfflineFeedPlaybackDeviceTest", "WearEdgeMotionDeviceTest",
        "UserInfoRotaryDeviceTest", "RoundInsetLayoutLoopDeviceTest", "PrivateNicknameDeviceTest",
        "PlayerLayoutEditorDeviceTest", "QookieControlsDeviceTest", "ToyCookieDeviceTest",
    )),
    BASE + "service.DownloadDashMergeDeviceTest",
    BASE + "activity.message.PrivateMsgHistoryGestureDeviceTest",
})
# Only actual checked-in no-argument JUnit @Test declarations, not attributes
# from XML. The Standard fixtures use these two forms (one or two lines).
TEST_METHOD = re.compile(
    r"(?m)^[ \t]*@Test(?:\([^\n]*\))?\s+public[ \t]+void[ \t]+"
    r"([A-Za-z_$][A-Za-z0-9_$]{0,127})[ \t]*\(\s*\)"
)
MAX_CASES = 256
MAX_FAILURES = 12
SOURCE_LIMIT = 256 * 1024


def selected_methods(csv):
    classes = csv.split(",")
    if not classes or len(classes) != len(set(classes)) or not set(classes) <= CLASSES:
        return {}
    methods = {}
    for classname in classes:
        # Construct paths only from the fixed class enum, never XML IDs.
        raw = bounded(SOURCE / Path(*classname.split(".")).with_suffix(".java"), SOURCE_LIMIT)
        if raw is None:
            return {}
        source = raw.decode("utf-8")
        if not re.search(r"(?m)^package " + re.escape(classname.rsplit(".", 1)[0]) + r";$", source):
            return {}
        names = TEST_METHOD.findall(source)
        if not names or len(names) != len(set(names)):
            return {}
        for name in names:
            methods[(classname, name)] = len(source.splitlines())
    return methods


JAVA_NAME = r"[A-Za-z_$][A-Za-z0-9_$]{0,127}"
EXCEPTION_HEADER = re.compile(
    r"(?:" + JAVA_NAME + r"\.)+(?:" + JAVA_NAME + r")?(?:Error|Exception|Throwable)(?::[^\r\n]*)?"
)
PRIMARY_FRAME = re.compile(
    r"[ \t]+at (?:" + JAVA_NAME + r"\.)+" + JAVA_NAME +
    r"\((?:[A-Za-z0-9_$.]{1,128}:[1-9][0-9]{0,4}|Native Method|Unknown Source)\)"
)


def primary_frames(trace, classname, maxline):
    if not trace.endswith("\n") or "\r" in trace:
        return []
    lines = trace.split("\n")
    if len(lines[0]) > 2048 or not EXCEPTION_HEADER.fullmatch(lines[0]):
        return []
    simple = classname.rsplit(".", 1)[1]
    exact = re.compile(r"[ \t]+at " + re.escape(classname) + r"\." + JAVA_NAME +
                       r"\(" + re.escape(simple) + r"\.java:([1-9][0-9]{0,4})\)")
    fixed = []
    for line in lines[1:]:
        if not line.strip() or line.lstrip().startswith(("Caused by:", "Suppressed:")):
            break
        if len(line) > 512 or not PRIMARY_FRAME.fullmatch(line):
            return []
        hit = exact.fullmatch(line)
        if hit and int(hit[1]) <= maxline:
            value = f"{simple}.java:{hit[1]}"
            if len(fixed) < 4 and value not in fixed:
                fixed.append(value)
    return fixed


def window_failure_site(source, statement):
    """Find the one checked-in assertion site, never trust a device line number."""
    try:
        raw = bounded(SOURCE / "com/RobinNotBad/BiliClient/ui" / (source + ".java"), SOURCE_LIMIT)
        if raw is None:
            return None
        matches = [n for n, line in enumerate(raw.decode("utf-8").splitlines(), 1)
                   if line.strip() == statement]
    except (OSError, UnicodeError):
        return None
    return matches[0] if len(matches) == 1 else None


def window_observation(key, trace):
    """Only fixed metadata on a matching primary failure; always post-failure, no PNG."""
    entry = (BASE+"ui.OfflineFeedPlaybackDeviceTest", "cacheFeedRetriesSameFileWithoutNetworkAndReleasesOnPause")
    sort = (BASE+"ui.UiSmokeTest", "playerMoreSortViaActualSettingsAndDrag")
    if key not in (entry, sort) or trace.count("WINDOW_EVIDENCE") != 1 or "\r" in trace:
        return ""
    lines = trace.split("\n")
    header = "java.lang.AssertionError: "
    if not trace.endswith("\n") or len(lines[0]) > 2048:
        return ""
    if key == entry:
        if lines[0] != header + "actual round entry path overlaps a higher/ambiguous window":
            return ""
        helper = "OfflineFeedDeviceEvidence$RoundEntryWindows.requirePath"
        statement = 'assertFalse("actual round entry path overlaps a higher/ambiguous window",Rect.intersects(path,bounds));'
    else:
        if not lines[0].startswith(header + "known previous sort Activity/window did not fully retire "):
            return ""
        helper = "PlayerMoreSortTouch.awaitSortRetired"
        statement = 'AssertionError failure = new AssertionError(missing.getMessage()+" "+detail,missing);'
    source = helper.split(".")[0].split("$")[0]
    site = window_failure_site(source, statement)
    if site is None:
        return ""
    exact = re.compile(r"[ \t]+at " + re.escape(BASE+"ui."+helper) +
                       r"\(" + re.escape(source) + r"\.java:" + str(site) + r"\)")
    seen = False
    for line in lines[1:]:
        if not PRIMARY_FRAME.fullmatch(line):
            break
        if len(line) > 512:
            return ""
        if exact.fullmatch(line):
            seen = True
    if not seen or len(line) > 1024:
        return ""
    number, flag = r"-?[0-9]{1,5}", r"(?:true|false)"
    rect = ",".join([number]*4)
    root = rf"(?:none|{number},(?:unknown|app|android|systemui|other),{flag},{flag})"
    window = ",".join([number]*3 + [flag]*2 + [rect, root])
    decor = "(?:none|" + ",".join([flag]*7 + [number]*4 + [flag, rect, rect]) + ")"
    fields = (rf"entry check=[12] path={rect} owner={window} other={window}" if key == entry else
              rf"sort old={number} prior={decor} sameClass={flag} current={decor} active={root}")
    result = re.fullmatch(r"[ \t]+Suppressed: java\.lang\.IllegalStateException: "
                          + rf"(WINDOW_EVIDENCE post-failure {fields} png=false)", line)
    return result[1] if result else ""


def failure_ids(xml_bytes, selected):
    suite = original_suite(xml_bytes, exact_outer=True)
    if suite is None or not selected:
        return []
    cases = suite.findall("testcase")
    # The original listener reports all four counts. Reject multiple reports,
    # nested suites, mismatched counts, unknown/parameterized IDs and dormant
    # assumption failures containing a failing node.
    counts = ("tests", "failures", "errors", "skipped")
    if (not 0 < len(cases) <= MAX_CASES
            or any(child.tag not in ("properties", "testcase") for child in suite)
            or len(suite.findall("properties")) > 1
            or any(not re.fullmatch(r"0|[1-9][0-9]{0,2}", suite.get(key, "")) for key in counts)):
        return []
    try:
        rows, _ = _suite(suite)
    except (EvidenceError, ValueError, OverflowError):
        return []
    keys = [(c.get("classname"), c.get("name")) for c in cases]
    if len(keys) != len(set(keys)) or not set(keys) <= selected.keys() or len(rows) != len(cases):
        return []
    failures = []
    for key, row, case in zip(keys, rows, cases):
        if row.status not in ("FAIL", "ERROR"):
            continue
        node = case.find("failure" if row.status == "FAIL" else "error")
        if node is None or len(node):
            return []
        classname, method = key
        line = f"Standard failed {classname}#{method} kind={row.status}"
        # Optional fully bounded primary frames. An XML-decoded numeric LF
        # must never create an apparent physical stack boundary.
        trace = node.text or ""
        fixed = []
        if not re.search(rb"&#(?:0*10|[xX]0*[aA]);", xml_bytes):
            fixed = primary_frames(trace, classname, selected[key])
            # These settings tests delegate touch and persistence checks to
            # exact checked-in helpers. Report only their primary stack locations.
            helper = {
                (BASE + "ui.UiSmokeTest", "commentPreferenceSwitchesAreRealAndIndependent"):
                    BASE + "ui.ReplyPreferencesDeviceContract",
                (BASE + "ui.UiSmokeTest", "playerMoreSortViaActualSettingsAndDrag"):
                    BASE + "ui.PlayerMoreSortTouch",
            }.get(key)
            if fixed and helper is not None:
                raw = bounded(SOURCE / Path(*helper.split(".")).with_suffix(".java"), SOURCE_LIMIT)
                if raw:
                    entry = re.search(r"(?m)^[ \t]+at " + re.escape(classname + "." + method)
                                      + r"\(" + re.escape(fixed[0]) + r"\)$", trace)
                    locations = primary_frames(trace[:entry.start()], helper, len(raw.splitlines())) if entry else []
                    if locations:
                        fixed = locations[:3] + fixed[:1]
        if fixed:
            line += " frames=" + ",".join(fixed)
        if not re.search(rb"&#(?:0*10|[xX]0*[aA]);", xml_bytes):
            observation = window_observation(key, trace)
            if observation:
                line += " " + observation
        failures.append(line)
    return failures[:MAX_FAILURES]


def main(argv):
    if len(argv) != 2:
        return 2
    try:
        rows = failure_ids(bounded(argv[0], JUNIT_LIMIT), selected_methods(argv[1]))
    except (OSError, ValueError, UnicodeError):
        return 1
    for row in rows:
        print(row)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
