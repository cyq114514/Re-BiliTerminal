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
        "HiwearAnnouncementDeviceTest", "HiwearAccountDeviceTest", "HiwearProfileLoginDeviceTest",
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


def sort_recreate_primary(key, trace):
    """Last existing failed sample only (not a new post-timeout observation)."""
    sort = (BASE + "ui.UiSmokeTest", "playerMoreSortViaActualSettingsAndDrag")
    if key != sort or not trace.endswith("\n") or "\r" in trace:
        return ""
    lines = trace.split("\n")
    if len(lines) < 5 or len(lines[0]) > 2048:
        return ""
    # Resolve exact checked-in recreation and catch sites, not guessed line numbers.
    try:
        helper = bounded(SOURCE / "com/RobinNotBad/BiliClient/ui/PlayerMoreSortTouch.java", SOURCE_LIMIT)
        smoke = bounded(SOURCE / "com/RobinNotBad/BiliClient/ui/UiSmokeTest.java", SOURCE_LIMIT)
        if helper is None or smoke is None:
            return ""
        def site(raw, statements):
            found = [n for n, line in enumerate(raw.decode("utf-8").splitlines(), 1)
                     if line.strip() in statements]
            return found[0] if len(found) == 1 else None
        failed = site(helper, {
            '}catch(AssertionError missing){throw new AssertionError(missing.getMessage()+" "+detail,missing);}',
            'AssertionError failure = new AssertionError(missing.getMessage()+" "+detail,missing);',
            'AssertionError failure = new AssertionError(missing.getMessage()+" "+detail+visibility,missing);'})
        recreate = site(helper, {"awaitSortRetired(inst,beforeWindow,null,pages);"})
        scale = None
        for label, call in (("100", "PlayerMoreSortTouch.runSettings(inst,1.0f,false);"),
                            ("180", "PlayerMoreSortTouch.runSettings(inst,1.8f,false);")):
            at = site(smoke, {call})
            if at is not None and re.fullmatch(
                    r"[ \t]+at " + re.escape(sort[0] + "." + sort[1] +
                    f"(UiSmokeTest.java:{at})"), lines[3]):
                scale = label
        if failed is None or recreate is None or scale is None:
            return ""
    except (OSError, UnicodeError):
        return ""
    for line, name, at in ((lines[1], "awaitSortRetired", failed), (lines[2], "runSettings", recreate)):
        frame = BASE + f"ui.PlayerMoreSortTouch.{name}(PlayerMoreSortTouch.java:{at})"
        if not re.fullmatch(r"[ \t]+at " + re.escape(frame), line):
            return ""

    number = r"(?:0|-?[1-9][0-9]{0,9})"
    count = r"(?:0|[1-9][0-9]?)"
    flag = r"(?:true|false)"
    lifetime = re.fullmatch(
        r"java\.lang\.AssertionError: known previous sort Activity/window did not fully retire "
        + rf"old=({number}) destroyed=({flag}) detached=({flag}) sameActualDecor=({flag}) "
        + rf"oldActivity={number} nextActivity={number} correctOwner=({flag}) nextId=({number})(.*)", lines[0])
    if lifetime is None:
        return ""
    # All numeric fields in this bounded Java witness are signed ints.
    if any(not -2147483648 <= int(n) <= 2147483647 for n in re.findall(r"-?[0-9]+", lines[0])):
        return ""
    old, destroyed, detached, same, correct, following, tail = lifetime.groups()
    old, following = int(old), int(following)
    if not 0 <= old < 2147483647 or not -1 <= following < 2147483647:
        return ""
    if correct == "false" and (following != -1 or same == "true"):
        return ""
    state = (f"sort recreation scale={scale} destroyed={destroyed} detached={detached} sameDecor={same}"
             f" correctOwner={correct} nextDefined={str(following >= 0).lower()}"
             f" reusedId={str(following == old).lower()}")
    empty_sample = re.search(
        r" \[sort-empty-v1 polls=([1-9][0-9]{0,2}) hits=([1-9][0-9]{0,2}) streak=(0|[1-9][0-9]{0,2})"
        rf" resumed=({flag}) decorRecheck=({flag}) secondEmpty=({flag})\]$", tail)
    if empty_sample:
        tail = tail[:empty_sample.start()]
    visibility = None
    if " sortVisibility=" in tail:
        if tail.count(" sortVisibility=") != 1:
            return ""
        tail, visibility = tail.rsplit(" sortVisibility=", 1)
        witness = re.fullmatch(r"unknown|local=(?:true|false) refreshed=false oldAbsent=true "
                               r"retiredLifecycle=(?:true|false) retiredDetached=(true|false|unknown) "
                               r"retiredTokenNull=(true|false|unknown)", visibility)
        if (not witness or (witness[1] == "unknown") != (witness[2] == "unknown")):
            return ""
    if tail in ("", " "):
        return state + " registrySample=false" if visibility is None and not empty_sample else ""

    layer = (rf" \[({number})/({number}) layer={number} active=({flag}) focus=({flag}) "
             rf"bounds=Rect\(({number}), ({number}) - ({number}), ({number})\)\]")
    root = rf" windowRoot=(?P<rootId>{number}) fresh=(?P<fresh>{flag}) samePackage=(?P<samePkg>{flag}) rootVisible=(?P<visible>{flag})"
    observed = re.fullmatch(
        rf" expected=(?P<target>Audio|Music)PlayerMoreSortActivity decor=(?P<decor>{number}) retired=(?P<retired>{number}) "
        rf"count=(?P<count>{count}) active=(?P<active>{count}) focused=(?P<focused>{count}) exact=(?P<exact>{count}) "
        rf"oldPresent=(?P<oldPresent>{flag})(?P<layers>(?:{layer})*)"
        rf"(?:{root})?(?: retiredRootAbsent=(?P<absent>{flag}))?", tail)
    if observed is None or following < 0 or correct != "true" or destroyed != "true":
        return ""
    fields = observed.groupdict()
    retired = -1 if following == old else old
    if int(fields["decor"]) != following or int(fields["retired"]) != retired:
        return ""
    windows, empty = [], {}
    for wid, kind, act, focus, left, top, right, bottom in re.findall(layer, fields["layers"]):
        wid = int(wid)
        if not 0 <= wid < 2147483647 or wid in empty:
            return ""
        left, top, right, bottom = map(int, (left, top, right, bottom))
        if left > right or top > bottom or max(right-left, bottom-top) > 2147483647:
            return ""
        empty[wid] = left == right or top == bottom
        windows.append((wid, int(kind), act, focus))
    total, active, focused, exact = (int(fields[k]) for k in ("count", "active", "focused", "exact"))
    if (total != len(windows) or active != sum(w[2] == "true" for w in windows)
            or focused != sum(w[3] == "true" for w in windows)
            or exact != sum(w == (following, 1, "true", "true") for w in windows)
            or (fields["oldPresent"] == "true") != any(w[0] == retired for w in windows)):
        return ""
    root_sample = fields["fresh"] is not None
    if root_sample and (active, focused, exact) != (1, 1, 1):
        return ""
    state += (f" registrySample=true count={total} active={active} focused={focused} exact={exact}"
              f" oldPresent={fields['oldPresent']} rootSample={str(root_sample).lower()}")
    if root_sample:
        state += f" fresh={fields['fresh']} samePackage={fields['samePkg']} visible={fields['visible']}"
    if fields["absent"] is not None:
        if not root_sample or fields["oldPresent"] != "true":
            return ""
        state += " retiredRootAbsent=" + fields["absent"]
    if exact == 1:
        state += " candidateBoundsEmpty=" + str(empty[following]).lower()
    if root_sample:
        root_id = int(fields["rootId"])
        if not 0 <= root_id < 2147483647 or (fields["absent"] is not None and root_id != following):
            return ""
        state += " rootIdMatches=" + str(root_id == following).lower()
    if empty_sample:
        polls, hits, streak = map(int, empty_sample.groups()[:3])
        stable = empty_sample.groups()[3:] == ("true",)*3
        # The original loop sleeps 65 ms per rejection within 7000 ms.
        if not (visibility is None and detached == "true" and same == "false" and following != old
                and total == active == focused == exact == 1 and fields["oldPresent"] == "false"
                and root_sample and root_id == following and empty[following]
                and fields["fresh"] == fields["samePkg"] == "true" and fields["visible"] == "false"
                and streak <= hits <= polls <= 108 and (streak > 0) == stable):
            return ""
        state += " target="+fields["target"].lower()+empty_sample[0]
    if visibility is not None:
        # Only the exact previous single-window high-scale recreation failure
        # can cite this post-failure observation. Never output IDs or raw text.
        if not (scale == "180" and destroyed == detached == "true" and same == "false"
                and following != old and total == active == focused == exact == 1
                and fields["oldPresent"] == "false" and root_sample and root_id == following
                and not empty[following] and fields["fresh"] == fields["samePkg"] == "true"
                and fields["visible"] == "false"):
            return ""
        state += " sortVisibility=" + visibility
    return state


def clannad_close_primary(key, node, trace):
    """Classify only the original last pending sample, never a later window state."""
    cls = BASE + "ui.VersionCodenameDeviceTest"
    method = "clannadEntryRendersAndRespondsAcrossScaleAndNight"
    if key != (cls, method):
        return ""
    message = node.get("message", "")
    prefix = "代号页退出后 8s 内没有收尾："
    pending = {
        prefix+"页面还没有销毁（isFinishing=true）": "destroy-finishing",
        prefix+"页面还没有销毁（isFinishing=false）": "destroy-not-finishing",
        prefix+"页面视图仍挂在窗口上": "attached",
        prefix+"页面仍持有窗口焦点": "focused",
        prefix+"主线程检查已过期": "sample-expired",
        prefix+"主线程未及时返回退出检查": "sample-timeout",
        prefix+"退出检查结果已过期": "result-expired",
        prefix+"尚未检查": "not-sampled",
    }.get(message)
    if not pending or not trace.endswith("\n") or "\r" in trace:
        return ""
    lines = trace[:-1].split("\n")
    if (len(lines) < 5 or lines[0] != "java.lang.AssertionError: "+message
            or not re.fullmatch(r"[ \t]+at org\.junit\.Assert\.fail\(Assert\.java:[1-9][0-9]{0,4}\)", lines[1])
            or any(not PRIMARY_FRAME.fullmatch(line) for line in lines[2:])
            or any(cls+"." in line for line in lines[5:])):
        return ""
    try:
        raw = bounded(SOURCE / "com/RobinNotBad/BiliClient/ui/VersionCodenameDeviceTest.java", SOURCE_LIMIT)
        if not raw:
            return ""
        source = [line.strip() for line in raw.decode("utf-8").splitlines()]
    except (OSError, UnicodeError):
        return ""
    def matches(frame, name, statement):
        if source.count(statement) != 1:
            return False
        at = source.index(statement)+1
        return frame.lstrip(" \t") == f"at {cls}.{name}(VersionCodenameDeviceTest.java:{at})"
    # A different entry also calls awaitClosed(page). Bind the Clannad call to its
    # preceding return to About and the following transient-state assertion.
    sites = [n for n in range(1, len(source)-1) if source[n] == "awaitClosed(page);"
             and source[n-1] == "awaitResumed(about);"
             and source[n+1].startswith('assertFalse("detached page still animating",')]
    if (not matches(lines[2], "awaitClosed", 'fail("代号页退出后 8s 内没有收尾：" + pending);')
            or len(sites) != 1 or lines[3].lstrip(" \t") !=
            f"at {cls}.runClannadCase(VersionCodenameDeviceTest.java:{sites[0]+1})"):
        return ""
    for args in ("false, 1f, false, false, false", "false, 1.5f, true, false, false",
                 "true, 1.5f, false, true, false", "false, 1.8f, false, false, record",
                 "true, 1.8f, false, false, record"):
        if matches(lines[4], method, f"runClannadCase({args});"):
            return "clannad-close pending="+pending
    return ""


def offline_reach_primary(key, node, trace):
    """Classify only the checked-in cache entry call, never the second reach caller."""
    cls = BASE+"ui.OfflineFeedPlaybackDeviceTest"
    helper = BASE+"ui.OfflineFeedDeviceEvidence"
    method = "cacheFeedRetriesSameFileWithoutNetworkAndReleasesOnPause"
    if key != (cls, method) or not trace.endswith("\n") or "\r" in trace:
        return ""
    msg = node.get("message", "")
    lines = trace[:-1].split("\n")
    if (lines[0] != "java.lang.AssertionError: "+msg
            or any(len(x) > 512 or not PRIMARY_FRAME.fullmatch(x) for x in lines[1:])):
        return ""
    try:
        sources = {}
        for owner in (cls, helper):
            raw = bounded(SOURCE / Path(*owner.split(".")).with_suffix(".java"), SOURCE_LIMIT)
            if not raw:
                return ""
            sources[owner] = [x.partition("//")[0].strip() for x in raw.decode("utf-8").splitlines()]
    except (OSError, UnicodeError):
        return ""

    def frame(owner, name, statement):
        outer = owner.split("$")[0]
        src = sources[outer]
        if src.count(statement) != 1:
            return None
        return f"at {owner}.{name}({outer.split('.')[-1]}.java:{src.index(statement)+1})"

    # JUnit 4.13.2: assertFalse -> assertTrue -> fail. Bind the entire
    # application stack, including the exact assertion and both caller sites.
    assertion = ["at org.junit.Assert.fail(Assert.java:89)",
                 "at org.junit.Assert.assertTrue(Assert.java:42)"]
    caller = [frame(cls, "run", "OfflineFeedDeviceEvidence.EntryTarget target="
                    "OfflineFeedDeviceEvidence.reach(inst,listing,(frame,name)->saveProof(ctx,frame,name));"),
              frame(cls, method, "run(inst, ScreenProfile.isRoundUi(inst.getTargetContext()), false, false);")]
    frames = [x.lstrip(" \t") for x in lines[1:]]

    def stage(label, inner, statement):
        chain = inner+[frame(helper, "reach", statement)]+caller
        tail = frames[len(chain):]
        if (frames[:len(chain)] != chain or not tail
                or tail[0] != "at java.lang.reflect.Method.invoke(Native Method)"
                or any(BASE in x or "org.junit.Assert." in x for x in tail)):
            return ""
        return "offline-reach="+label

    overlap = "actual round entry path overlaps a higher/ambiguous window"
    match = re.fullmatch(re.escape(overlap)+r" \[entry-overlap-v1 competitor=non-owner "
                         r"type=unobserved layer=(?:above|equal) overlap=1x([1-9][0-9]{0,9}) "
                         r"path=1x([1-9][0-9]{0,9})\](?: \[entry-region-v2 "
                         r"type=(application|input-method|system|accessibility-overlay|split-screen-divider|unknown) "
                         r"display=(same|different|unknown) owner-path=(covered|incomplete|unknown) "
                         r"owner-decor=unknown path=(intersects|disjoint|unknown) down=(hit|miss|unknown) "
                         r"moves=(all|some|none|unknown)\])?", msg)
    if msg == overlap or (match and int(match[1]) <= int(match[2]) <= 2147483647):
        region = ""
        if match and match[3]:
            kind, display, owner, path, down, moves = match.groups()[2:]
            if ((path == "unknown" and (owner, down, moves) != ("unknown",)*3)
                    or (path != "unknown" and (display != "same" or "unknown" in (owner, down, moves)))
                    or (path == "disjoint" and (down, moves) != ("miss", "none"))):
                return ""
            region = (f" region-type={kind} display={display} owner-path={owner} owner-decor=unknown"
                      f" path={path} down={down} moves={moves}")
        guard = assertion+["at org.junit.Assert.assertFalse(Assert.java:65)",
                           frame(helper+"$RoundEntryWindows", "requirePath",
                                 "assertFalse(overlap?entryOverlapWithRegion(path,bounds,layer,ownerLayer,"
                                 "owner,ownerBounds,w,from,to):ENTRY_OVERLAP_ASSERTION,overlap);")]
        classified = (stage("overlap-first", guard, "windows.requirePath(a,x,from,to);")
                      or stage("overlap-before-down", guard, "if(guardedRound)windows.requirePath(a,x,from,to);"))
        return classified+region if classified else ""
    if msg == "cache RecyclerView did not settle after real drag":
        return stage("drag-unsettled", assertion, 'assertTrue("'+msg+'",await(4000,()->a.hasWindowFocus()'
                     '&&a.<RecyclerView>findViewById(R.id.recyclerView).getScrollState()==RecyclerView.SCROLL_STATE_IDLE));')
    if msg == "guarded physical entry drag did not move the actual list in requested direction":
        witness = frame(helper+"$EntryScrollWitness", "requireMovement", 'assertTrue("'+msg+'",up?dy>0:dy<0);')
        return stage("drag-no-movement", assertion+[witness],
                     'if(guardedRound)receipt(inst,"OFFLINE_ENTRY_SCROLL_WITNESS dy="+'
                     'scroll.requireMovement(a,up[0])+" actualSameList=true");')
    if msg == "complete composited 刷视频 glyph was not touchable after nine actual drags":
        return stage("glyph-exhausted", [], 'throw new AssertionError("'+msg+'");')
    return ""


def settings_home_back_primary(key, trace):
    """Bounded classification of the original failing reset-draft/Back stage only."""
    smoke = BASE + "ui.UiSmokeTest"
    method = "settingsHomeLayoutUsesActualSearchAndTouch"
    contract = BASE + "ui.SettingsHomeLayoutContract"
    helper = BASE + "ui.PlayerMoreSortTouch"
    if key != (smoke, method) or not trace.endswith("\n") or "\r" in trace:
        return ""
    lines = trace.split("\n")
    if len(lines) < 6 or len(lines[0]) > 2048:
        return ""

    def source(classname):
        raw = bounded(SOURCE / Path(*classname.split(".")).with_suffix(".java"), SOURCE_LIMIT)
        return raw.decode("utf-8").splitlines() if raw is not None else []

    def site(body, statement):
        found = [i for i, line in enumerate(body, 1) if line.strip() == statement]
        return found[0] if len(found) == 1 else None

    def matches(line, cls, name, at):
        if at is None:
            return False
        frame = f"{cls}.{name}({cls.rsplit('.', 1)[1]}.java:{at})"
        return re.fullmatch(r"[ \t]+at " + re.escape(frame), line) is not None

    try:
        ui, layout, sort = source(smoke), source(contract), source(helper)
        entry = site(ui, "SettingsHomeLayoutContract.run(InstrumentationRegistry.getInstrumentation());")
        if not matches(lines[4], smoke, method, entry):
            return ""
        if lines[0] == "java.lang.AssertionError: new focused reset draft not confirmed before Back":
            timeout = site(layout, 'if (hardwareBack) throw new AssertionError("new focused reset draft not confirmed before Back");')
            delegate = site(layout, 'dialogAction(inst, owner, retiringWindow, "保存排列", prefs, savedLayout);')
            caller = site(layout, "cancelResetDraftWithBack(inst, home, window, prefs, savedLayout);")
            if (matches(lines[1], contract, "dialogAction", timeout)
                    and matches(lines[2], contract, "cancelResetDraftWithBack", delegate)
                    and matches(lines[3], contract, "run", caller)):
                return "settings-home reset-back phase=draft-unconfirmed"
            return ""
        owner_start = site(layout, "private static void awaitHomeAfterResetBack(Instrumentation inst, Activity home) throws Exception {")
        if owner_start is None or layout[owner_start].strip() != "PlayerMoreSortTouch.ownedWindow(inst, home);":
            return ""
        catch = site(sort, '}catch(AssertionError failure){throw new AssertionError(failure.getMessage()+" "+detail,failure);}')
        caller = site(layout, "awaitHomeAfterResetBack(inst, home);")
        if not (matches(lines[1], helper, "ownedWindow", catch)
                and matches(lines[2], contract, "awaitHomeAfterResetBack", owner_start + 1)
                and matches(lines[3], contract, "run", caller)):
            return ""
    except (OSError, UnicodeError, IndexError):
        return ""

    number = r"-1|0|[1-9][0-9]{0,9}"
    flag = r"true|false"
    # Exact final observation from ownedWindow; no subsequent re-observation,
    # no raw window IDs, arbitrary text, package names or device-supplied reason strings.
    match = re.fullmatch(
        r"java\.lang\.AssertionError: no two same-window focused application observations "
        + rf"expected=SettingMainActivity decor=({number}) active=({number}) fresh=({flag}) "
        + rf"samePackage=({flag}) rootVisible=({flag})"
        + rf"(?: localFocus=({flag}) decorFocus=({flag}) attached=({flag}) token=({flag}) "
          rf"shown=({flag}) finishing=({flag}) destroyed=({flag}) localNodeId=({number}))?", lines[0])
    if match is None:
        return ""
    decor, active, fresh, same, visible, local, decor_focus, attached, token, shown, finishing, destroyed, local_id = match.groups()
    decor, active = int(decor), int(active)
    if max(decor, active, int(local_id) if local_id is not None else -1) > 2147483647:
        return ""
    if (decor < 0) != (local is not None):
        return ""
    output = ("settings-home reset-back phase=return-unconfirmed"
              + f" decorDefined={str(decor >= 0).lower()} activeDefined={str(active >= 0).lower()}"
              + f" sameWindow={str(decor >= 0 and decor == active).lower()} fresh={fresh}"
              + f" samePackage={same} rootVisible={visible}")
    if local is not None:
        output += (f" localFocus={local} decorFocus={decor_focus} attached={attached} token={token}"
                   f" shown={shown} finishing={finishing} destroyed={destroyed}")
    return output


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
            # These UI tests delegate touch and persistence checks to
            # exact checked-in helpers. Report only their primary stack locations.
            helper = {
                (BASE + "ui.UiSmokeTest", "commentEndHintFollowsViewport"):
                    BASE + "ui.EndHintDeviceContract",
                (BASE + "ui.UiSmokeTest", "dynamicEndHintFollowsViewport"):
                    BASE + "ui.EndHintDeviceContract",
                (BASE + "ui.UiSmokeTest", "commentPreferenceSwitchesAreRealAndIndependent"):
                    BASE + "ui.ReplyPreferencesDeviceContract",
                (BASE + "ui.UiSmokeTest", "playerMoreSortViaActualSettingsAndDrag"):
                    BASE + "ui.PlayerMoreSortTouch",
                (BASE + "ui.UiSmokeTest", "settingsHomeLayoutUsesActualSearchAndTouch"):
                    BASE + "ui.SettingsHomeLayoutContract",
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
        if row.status == "FAIL" and not re.search(rb"&#(?:0*10|[xX]0*[aA]);", xml_bytes):
            if fixed:
                reach = offline_reach_primary(key, node, trace)
                if reach:
                    line += " " + reach
                close = clannad_close_primary(key, node, trace)
                if close:
                    line += " " + close
            retirement = sort_recreate_primary(key, trace)
            if retirement:
                line += " " + retirement
            reset = settings_home_back_primary(key, trace)
            if reset:
                line += " " + reset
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
