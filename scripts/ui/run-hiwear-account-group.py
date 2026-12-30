#!/usr/bin/env python3
"""One preplanned, isolated HiWear class on hosted API30 Wear.

No device replay: validate disjoint class partition, retain raw per-group
runner/JUnit, and compose original unchanged testsuite elements only.
This is a test-harness ownership experiment, never proof of a product fix.
"""
import argparse
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from junit_evidence import _suite, EvidenceError
from hiwear_failure_summary import JUNIT_LIMIT
sys.path.insert(0,str(Path(__file__).resolve().parents[1]/"legacy-resources"))
from hiwear_boundary import project as project_boundary, PHASES as BOUNDARY_PHASES

PKG = "com.RobinNotBad.BiliClient.re.test"
ACCOUNT = "com.RobinNotBad.BiliClient.ui.HiwearAccountDeviceTest"
SMOKE = "com.RobinNotBad.BiliClient.ui.UiSmokeTest"
ACCOUNT_METHODS = {"explicitAccountAttachmentSquareNormal", "explicitAccountAttachmentRoundHigh"}
DEADLINE = 1650
WATCHDOG_GRACE = 2
WORK_BUDGET = DEADLINE-WATCHDOG_GRACE
RAW_LIMIT = 32*1024*1024
SUMMARY_LIMIT = 512*1024
PLAN_LIMIT = 64*1024
RC_LIMIT = 256
FIRST_RC = "first-nonzero.json"
GROUPS = ("remainder", "hiwear-account")
MANUAL = "com.RobinNotBad.BiliClient.ui.HiwearAnnouncementDeviceTest#"
MANUAL_TAGS = {MANUAL+"manualReadOnlySquareAtNormalScale":"square-100",
               MANUAL+"manualReadOnlyRoundAtHighScale":"round-180"}
GROUP_MARKERS = {
    "remainder": "HIWEAR_GROUP_START group=remainder firstListener=true",
    "hiwear-account": "HIWEAR_GROUP_START group=hiwear-account firstListener=true defaultWindowsOff=true exclusive=true",
}
OWNER_PREFIX = "HIWEAR_GROUP_OWNER "


def need(ok, message):
    if not ok:
        raise EvidenceError(message)


class OwnershipEvidenceError(EvidenceError):
    """Structurally complete raw/JUnit but failed extra ownership proof."""


def need_ownership(ok, message):
    if not ok:
        raise OwnershipEvidenceError(message)


def plan(classes):
    items = classes.split(",")
    need(len(items) > 1 and len(items) == len(set(items))
         and all(re.fullmatch(r"com\.RobinNotBad\.BiliClient\.[A-Za-z0-9_.$]+", name)
                 for name in items), "invalid/duplicate original whole-class selector")
    need(ACCOUNT in items and SMOKE in items, "missing original account or smoke class")
    result = {"remainder": [x for x in items if x != ACCOUNT], "hiwear-account": [ACCOUNT]}
    need(sum(len(xs) for xs in result.values()) == len(items) and
         set(items) == set(result["remainder"]) | set(result["hiwear-account"]) and
         not set(result["remainder"]) & set(result["hiwear-account"]), "partition is not exact")
    return result


def canonical_json(value):
    return (json.dumps(value,sort_keys=True,separators=(",",":"))+"\n").encode("ascii")


def regular_stat(path):
    info=path.lstat()
    need(stat.S_ISREG(info.st_mode) and info.st_nlink==1,"not an original regular evidence file")
    return info


def bounded_regular(path, limit, *, allow_empty=False):
    """Read exactly a bounded regular file, never a link/FIFO/accepted truncation."""
    before=regular_stat(path)
    need((allow_empty or before.st_size>0) and before.st_size<=limit,"evidence size outside bound")
    fd=os.open(path,os.O_RDONLY|os.O_NOFOLLOW|os.O_NONBLOCK)
    with os.fdopen(fd,"rb") as handle:
        opened=os.fstat(handle.fileno())
        need((opened.st_dev,opened.st_ino,opened.st_size,opened.st_mtime_ns)==
             (before.st_dev,before.st_ino,before.st_size,before.st_mtime_ns)
             and stat.S_ISREG(opened.st_mode) and opened.st_nlink==1,"evidence changed before read")
        data=handle.read(limit+1)
        after=os.fstat(handle.fileno())
        need(len(data)==opened.st_size and len(data)<=limit and
             (after.st_dev,after.st_ino,after.st_size,after.st_mtime_ns)==
             (opened.st_dev,opened.st_ino,opened.st_size,opened.st_mtime_ns),
             "evidence truncated/changed during read")
    return data


def bounded_cases(path):
    try:
        source=ET.fromstring(bounded_regular(path,JUNIT_LIMIT))
        rows,_=_suite(source)
    except (ET.ParseError,RecursionError,ValueError):
        raise EvidenceError("invalid bounded original JUnit XML") from None
    cases={}
    for row in rows:
        need(row.id not in cases,"duplicate original method evidence")
        cases[row.id]=row
    return source,cases


def normalized_rc(value):
    need(type(value) is int and (-64<=value<0 or 1<=value<=255),"invalid actual command exit")
    return value if value>0 else 128-value


def write_first_rc(grouped, group, rc):
    """Publish only an observed nonzero subprocess return, before optional pulls."""
    normalized_rc(rc)
    need(group in GROUPS,"invalid first rc group")
    target=grouped/FIRST_RC
    tmp=grouped/(FIRST_RC+".partial")
    need(not target.exists() and not target.is_symlink(),"first actual rc already recorded")
    with tmp.open("xb") as output:
        output.write(canonical_json({"schema":1,"group":group,"rc":rc}))
        output.flush()
        os.fsync(output.fileno())
    os.replace(tmp,target)


def verify_first_rc(report, classes):
    """Parent invokes only after a fresh grouped watchdog exits nonzero."""
    grouped=Path(report)/"instrumentation-groups"
    need(grouped.is_dir() and not grouped.is_symlink(),"missing fresh group directory")
    expected=plan(classes)
    need(bounded_regular(grouped/"plan.json",PLAN_LIMIT)==canonical_json(expected),"group plan identity differs")
    encoded=bounded_regular(grouped/FIRST_RC,RC_LIMIT)
    value=json.loads(encoded)
    need(type(value) is dict and set(value)=={"schema","group","rc"} and type(value["schema"]) is int
         and value["schema"]==1 and value["group"] in GROUPS and encoded==canonical_json(value),
         "invalid first actual command rc receipt")
    group=value["group"]
    result=normalized_rc(value["rc"])
    # The receipt records the actual subprocess return, not proof of its tests.
    # A zero-length original stream can be genuine for a transport failure.
    d=grouped/group
    need(d.is_dir() and not d.is_symlink(),"missing original command group")
    raw=Path(report)/"instrumentation.txt" if group=="remainder" else d/"instrumentation.txt"
    regular_stat(raw)
    return result


def status_fields(block):
    """Decode one raw Bundle emitted by pinned AndroidX runner / a fixture."""
    fields = {}
    key = None
    for line in block:
        if line.startswith("INSTRUMENTATION_STATUS:"):
            match = re.fullmatch(r"INSTRUMENTATION_STATUS: ([A-Za-z0-9_]+)=(.*)", line)
            need(match is not None and match[1] not in fields, "duplicate/malformed group status field")
            key = match[1]
            fields[key] = [match[2]]
        else:
            need(key in {"stream", "stack"}, "unbound group status continuation")
            fields[key].append(line)
    need(bool(fields), "empty group status envelope")
    return {key: "\n".join(parts).strip() for key,parts in fields.items()}


def parse_terminal(text, xml_cases, group, classes):
    """The actual raw AndroidJUnitRunner status envelopes bind all XML rows."""
    lines = [line for line in text.splitlines() if line.strip()]
    terminals = [i for i, l in enumerate(lines) if l.startswith("INSTRUMENTATION_CODE:")]
    results = [i for i, l in enumerate(lines) if l.startswith("INSTRUMENTATION_RESULT:")]
    need(len(terminals) == len(results) == 1 and terminals[0] == len(lines)-1 and
         lines[-1] == "INSTRUMENTATION_CODE: -1" and
         lines[results[0]].startswith("INSTRUMENTATION_RESULT: stream="),
         "missing/ambiguous actual group terminal")
    end = results[0]
    block = []
    active = None
    starts, finished, numbers = {}, {}, set()
    markers, owner = [], []
    boundary_methods=set()
    count = None
    previous_class = None
    for line in lines[:end]:
        if not line.startswith("INSTRUMENTATION_STATUS_CODE:"):
            block.append(line)
            continue
        m = re.fullmatch(r"INSTRUMENTATION_STATUS_CODE: (-?\d+)", line)
        need(m is not None, "malformed group status")
        code = int(m[1])
        fields = status_fields(block)
        stream_only=set(fields)=={"stream"}
        # Ownership markers must be standalone status-2 stream bundles, never
        # embedded in a real method header, verbose trace, or another status.
        markers_sideband=any("HIWEAR_GROUP_START" in value or "HIWEAR_GROUP_OWNER" in value
                             for value in fields.values())
        if code == 2 and set(fields)=={"hiwear_boundary"}:
            # Existing failure-only manual-announcement diagnostic; preserve it
            # without treating it as a JUnit completion.
            diagnostic=fields["hiwear_boundary"]
            # Reuse the existing bounded numeric v1 schema and exact phase
            # allowlist, including its two actual unchanged length31/32 phases.
            projected=list(project_boundary([("INSTRUMENTATION_STATUS: hiwear_boundary="+diagnostic).encode("ascii")]))
            need(not markers_sideband and group=="remainder" and active in MANUAL_TAGS and
                 active not in boundary_methods and diagnostic.startswith("v1 "+MANUAL_TAGS[active]+" ") and
                 len(projected)==1,"unexpected/duplicate announcement failure diagnostic")
            boundary_methods.add(active)
            block = []
            continue
        if code == 2 or code == 0 and stream_only:
            # Existing fixtures send stream-only progress at status 0 and 2.
            # A real method's status retains all metadata.
            need(stream_only, "ambiguous group progress status")
            stream=fields["stream"]
            if markers_sideband:
                need(code==2 and "\n" not in stream and
                     (stream.startswith("HIWEAR_GROUP_START ") or stream.startswith(OWNER_PREFIX)),
                     "embedded/ambiguous ownership receipt")
                if stream.startswith("HIWEAR_GROUP_START "):
                    need(active is None and not starts and "HIWEAR_GROUP_OWNER" not in stream,
                         "late or ambiguous group startup receipt")
                    markers.append(stream)
                else:
                    need(group=="hiwear-account" and active is not None and "HIWEAR_GROUP_START" not in stream,
                         "unowned observer scope receipt")
                    owner.append((active,stream))
            else:
                # Ordinary original progress can be emitted between methods;
                # it can never satisfy a method/ownership/terminal proof.
                need(stream and stream!=".", "ambiguous method progress")
            block = []
            continue
        # Pinned runner 1.5.2 InstrumentationResultPrinter.java: six method
        # fields always; only failure/error and assumption-failure add stack.
        expected={"class","test","id","current","numtests","stream"}
        if code in {-1,-2,-4}:
            expected.add("stack")
        need(not markers_sideband and set(fields)==expected and
             fields["id"] == "AndroidJUnitRunner" and fields["class"] in classes and
             re.fullmatch(r"[1-9][0-9]*", fields["current"]) and
             re.fullmatch(r"[1-9][0-9]*", fields["numtests"]),
             "unexpected group method metadata or hidden ownership marker")
        n, total = int(fields["current"]), int(fields["numtests"])
        mid = fields["class"]+"#"+fields["test"]
        need(1 <= n <= total and (count is None or count == total), "group numtests/current drift")
        count = total
        need(mid in xml_cases, "group runtime method absent from XML")
        stream=fields["stream"]
        if code == 1:
            heading=fields["class"]+":" if fields["class"]!=previous_class else ""
            need(active is None and mid not in starts and n not in numbers and
                 n==len(starts)+1 and stream==heading,
                 "duplicate/nested/out-of-order group method start or wrong class heading")
            starts[mid] = (n,stream)
            numbers.add(n)
            active = mid
            previous_class = fields["class"]
        else:
            need(code in {0, -1, -2, -3, -4} and active == mid and starts[mid][0] == n and mid not in finished,
                 "contradictory group terminal method status")
            if code==0:
                need(stream==".", "successful method has non-success stream")
            elif code in {-3,-4}:
                need(stream==starts[mid][1] and (code!=-4 or bool(fields["stack"])),
                     "ignored/assumption status differs from start or lacks trace")
            else:
                display=fields["test"]+"("+fields["class"]+")"
                heading, sep, trace=stream.partition("\n")
                need(sep and fields["stack"] and trace.strip()==fields["stack"] and
                     heading in ("Error in "+display+":","Process crashed while executing "+display+":"),
                     "failed method lacks its original error stream/stack")
            finished[mid] = ("PASS" if code == 0 else "SKIP" if code in {-3,-4} else "FAIL", code)
            active = None
        block = []
    need(not block and active is None and count is not None and count == len(xml_cases)
         and numbers == set(range(1,count+1)) and set(starts) == set(finished) == set(xml_cases),
         "missing/extra group method execution")
    need({c.classname for c in xml_cases.values()} == set(classes), "group class execution differs from partition")
    need(all(finished[k][0] == ("FAIL" if row.status == "ERROR" else row.status)
             for k,row in xml_cases.items()), "raw method outcome disagrees with XML")
    need(all(finished[mid][1]==-2 and xml_cases[mid].status=="FAIL" for mid in boundary_methods),
         "failure-only manual announcement diagnostic contradicts method verdict")
    # check real summary, not a synthetic replay terminal. JUnit runCount excludes
    # ignored methods (-3) but includes assumptions (-4).
    summary = lines[end][len("INSTRUMENTATION_RESULT: stream="):].strip()
    tail = ([summary] if summary else []) + [l.strip() for l in lines[end+1:-1]]
    need(not any(l.startswith(("INSTRUMENTATION_STATUS:", "INSTRUMENTATION_STATUS_CODE:",
                              "INSTRUMENTATION_FAILED", "INSTRUMENTATION_ABORTED")) or
                 "HIWEAR_GROUP_START" in l or "HIWEAR_GROUP_OWNER" in l for l in tail),
         "actual method/progress/failed status after group result")
    # InstrumentationResultPrinter delegates this stream to JUnit TextListener.
    # NumberFormat permits localized decimal/group separators in elapsed time.
    need(tail and re.fullmatch(r"Time: [0-9][0-9.,]{0,20}",tail[0]) and
         sum(x.startswith("Time: ") for x in tail)==1, "missing or ambiguous final JUnit elapsed time")
    ran = count - sum(code == -3 for _,code in finished.values())
    failures = sum(status == "FAIL" for status,_ in finished.values())
    if failures:
        heading="There was 1 failure:" if failures==1 else f"There were {failures} failures:"
        failed_rows=[xml_cases[mid] for mid,(status,_) in finished.items() if status=="FAIL"]
        expected_headers=[f"{i}) {row.name}({row.classname})" for i,row in enumerate(failed_rows,1)]
        reported_headers=[x for x in tail[2:-2] if re.fullmatch(r"[1-9][0-9]*\) .+",x)]
        need(len(tail)>=5 and tail[1]==heading and tail[-2]=="FAILURES!!!" and
             expected_headers==reported_headers and
             tail.count("FAILURES!!!")==1 and
             re.fullmatch(rf"Tests run: {ran},\s+Failures: {failures}",tail[-1]) and
             sum(x.startswith("Tests run: ") for x in tail)==1 and
             sum(x.startswith(("There was ","There were ")) for x in tail)==1 and
             not any(x.startswith("OK (") for x in tail),
             "actual group failure summary differs")
    else:
        need(tail == [tail[0],f"OK ({ran} test"+(")" if ran==1 else "s)")],
             "actual group success summary differs")
    if group == "hiwear-account":
        need({row.name for row in xml_cases.values()} == ACCOUNT_METHODS, "missing original HiWear whole-class methods")
    # Only structurally verified original method receipts reach this point.
    # An additional proof failure must be red without losing valid JUnit rows.
    need_ownership(markers == [GROUP_MARKERS[group]], "fresh default observer ownership receipt absent")
    if group == "hiwear-account":
        for mid,row in xml_cases.items():
            profile = "square-100" if row.name == "explicitAccountAttachmentSquareNormal" else "round-180"
            actual = [msg for found,msg in owner if found==mid]
            expected = [f"{OWNER_PREFIX}{profile} baseline off=true exclusive=true",
                        f"{OWNER_PREFIX}{profile} acquired owned=true exact=true",
                        f"{OWNER_PREFIX}{profile} released exact=true",
                        f"{OWNER_PREFIX}{profile} acquired owned=true exact=true",
                        f"{OWNER_PREFIX}{profile} released exact=true"]
            # A genuine failed test may have stopped partway, never invent its
            # missing ownership proof or accept contradictory partial receipts.
            need_ownership(actual == expected[:len(actual)], "contradictory partial ownership evidence")
            if row.status == "PASS":
                need_ownership(actual == expected, "passing account method lacked both actual exclusive observer scopes")
    else:
        need(not owner, "unexpected isolated ownership evidence in ordinary group")


class AggregateDeadlineExceeded(TimeoutError):
    """Original single 1650s instrument/collection budget exhausted."""


def remaining(end):
    value=end-time.monotonic()
    if value<=0:
        raise AggregateDeadlineExceeded("original aggregate instrumentation deadline exhausted")
    return value


def budget(end):
    if end is not None:
        remaining(end)


def compose(reports, target, end=None):
    """Original per-run XML stays immutable; preserve exact suite children/outcomes."""
    budget(end)
    cases={}
    root=ET.Element("testsuites")
    for report in reports:
        budget(end)
        src,group_cases=bounded_cases(report)
        budget(end)
        need(src.tag=="testsuites" and len(src)==1 and src[0].tag=="testsuite" and
             not set(cases)&set(group_cases),"wrong original listener XML structure or duplicate method")
        cases.update(group_cases)
        root.append(src[0])
    partial=target.with_name(target.name+".partial")
    need(not target.exists() and not partial.exists(),"refusing stale combined report")
    budget(end)
    ET.ElementTree(root).write(partial,encoding="utf-8",xml_declaration=True)
    budget(end)
    _,combined=bounded_cases(partial)
    need(combined==cases,"composed report lost or changed original methods")
    budget(end)
    os.replace(partial,target)
    budget(end)


def failure_status(failure):
    return 124 if isinstance(failure,(subprocess.TimeoutExpired,AggregateDeadlineExceeded)) else 2


def run(args):
    # Hard parent watchdog gives 1648 seconds of work plus 2 seconds maximum
    # termination grace, covering interpreter/plan setup and all local I/O.
    end=time.monotonic()+WORK_BUDGET
    group_plan = plan(args.classes)
    root = Path(args.report)
    target = root/"TEST-ui-smoke.xml"
    need(args.pkg == PKG and args.test_pkg == PKG+".test", "not the disposable test package")
    need(os.environ.get("GITHUB_ACTIONS") == "true" and os.environ.get("RUNNER_ENVIRONMENT") == "github-hosted"
         and os.environ.get("UI_DEVICE_ID") in {"round-watch","square-watch"}
         and os.environ.get("UI_API") == "30"
         and re.fullmatch(r"emulator-555[46]",os.environ.get("ANDROID_SERIAL","")),
         "not the hosted standard API30 Wear guest")
    need(not target.exists() and not (root/"instrumentation.txt").exists(),
         "refusing stale original host report")
    # Caller preserved exact original fixture arguments; no caller-defined class/listener.
    extra = args.instrumentation_args
    if extra and extra[0] == "--":
        extra=extra[1:]
    need(len(extra)%3==0 and all(extra[i]=="-e" and extra[i+1] in
         {"p2_fixture","clannadRecord","hiwearFixtureIme","watchVisualAudit","shape","toy_fixture","downloadDashFixture"}
         for i in range(0,len(extra),3)) and
         len({extra[i+1] for i in range(0,len(extra),3)})==len(extra)//3,
         "unexpected instrumentation arguments")
    need("hiwearFixtureIme" in extra and extra[extra.index("hiwearFixtureIme")+1]=="hosted-wear-30",
         "missing original hosted fixture IME")
    grouped = root/"instrumentation-groups"
    grouped.mkdir()
    # This is only a plan/coverage receipt, not a test outcome.
    encoded_plan=canonical_json(group_plan)
    need(len(encoded_plan)<=PLAN_LIMIT,"original group plan exceeds bound")
    (grouped/"plan.json").write_bytes(encoded_plan)
    reports = []
    status = 0
    for group in GROUPS:
        d=grouped/group
        xml_file=d/"TEST-ui-smoke.xml"
        raw=root/"instrumentation.txt" if group=="remainder" else d/"instrumentation.txt"
        # Only the test listener's two fixed evidence files are removed; no
        # app prefs/data/cache/PNG or IME settings are touched.
        try:
            remaining(end)
            d.mkdir()
            subprocess.run(["adb","shell","run-as",PKG,"rm","-f","files/ui-report/TEST-ui-smoke.xml",
                                  "files/ui-report/summary.txt"],timeout=min(8,remaining(end)),check=True,
                                 stdout=subprocess.PIPE,stderr=subprocess.PIPE)
            command=["adb","shell","am","instrument","-w","-r","-e","class",",".join(group_plan[group]),
                     *extra,"-e","hiwearObserverGroup",group,"-e","listener",
                     "com.RobinNotBad.BiliClient.ui.UiReportListener",
                     args.test_pkg+"/androidx.test.runner.AndroidJUnitRunner"]
            with raw.open("xb") as output:
                result=subprocess.run(command,stdout=output,stderr=subprocess.STDOUT,timeout=remaining(end))
                # Save actual first nonzero command immediately, before any
                # collection/parse/compose error could replace it.
                rc=result.returncode
                if rc!=0:
                    status=status or normalized_rc(rc)
                    write_first_rc(grouped,group,rc)
            remaining(end)
            # Retain the listener's exact output, including partial evidence.
            with xml_file.open("xb") as output:
                pull=subprocess.run(["adb","exec-out","run-as",PKG,"cat","files/ui-report/TEST-ui-smoke.xml"],
                                    stdout=output,stderr=subprocess.DEVNULL,timeout=min(8,remaining(end)))
            remaining(end)
            need(pull.returncode==0,"original group XML pull failed")
            _,cases=bounded_cases(xml_file)
            remaining(end)
            original_raw=bounded_regular(raw,RAW_LIMIT).decode("utf-8")
            remaining(end)
            try:
                parse_terminal(original_raw,cases,group,group_plan[group])
            except OwnershipEvidenceError:
                # Preserve independently verified original outcomes even
                # when fresh/exclusive ownership cannot be proved. Gate red.
                status=status or 2
            reports.append(xml_file)
            remaining(end)
            with (d/"summary.txt").open("xb") as output:
                subprocess.run(["adb","exec-out","run-as",PKG,"cat","files/ui-report/summary.txt"],
                               stdout=output,stderr=subprocess.DEVNULL,timeout=min(8,remaining(end)))
            remaining(end)
            # Historical summary is optional and never a verdict; protect the
            # same report cap on any actual file retained for inspection.
            need(regular_stat(d/"summary.txt").st_size<=SUMMARY_LIMIT,"summary evidence size outside bound")
            remaining(end)
            if status:
                print("isolated instrumentation group incomplete:",group,file=sys.stderr)
                break
        except (OSError,ValueError,subprocess.SubprocessError,ET.ParseError,RecursionError,MemoryError) as failure:
            # No group is retried. Raw/individual partial evidence stays
            # available; the first nonzero instrument rc always wins.
            print("isolated instrumentation group incomplete:",group,file=sys.stderr)
            status=status or failure_status(failure)
            break
    try:
        if reports:
            compose(reports,target,end)
        remaining(end)  # deadline applies even after composing the final XML
    except (OSError,ValueError,subprocess.SubprocessError,ET.ParseError,RecursionError,MemoryError) as failure:
        print("isolated aggregate report incomplete; original group files retained",file=sys.stderr)
        status=status or failure_status(failure)
    if status or len(reports)!=2:
        return status or 2
    return 0


def main():
    if sys.argv[1:2]==["--first-nonzero-receipt"]:
        reader=argparse.ArgumentParser()
        reader.add_argument("--first-nonzero-receipt",required=True)
        reader.add_argument("--classes",required=True)
        args=reader.parse_args()
        try:
            print(verify_first_rc(args.first_nonzero_receipt,args.classes))
            return 0
        except (ValueError,OSError,TypeError,UnicodeError):
            return 2
    parser=argparse.ArgumentParser()
    parser.add_argument("--report",required=True)
    parser.add_argument("--pkg",required=True)
    parser.add_argument("--test-pkg",required=True)
    parser.add_argument("--classes",required=True)
    parser.add_argument("instrumentation_args",nargs=argparse.REMAINDER)
    try:
        return run(parser.parse_args())
    except (ValueError,OSError,subprocess.SubprocessError,ET.ParseError,RecursionError,MemoryError):
        print("isolated account instrumentation evidence incomplete; preserve original failure, no replay",file=sys.stderr)
        return 2


if __name__=="__main__":
    sys.exit(main())
