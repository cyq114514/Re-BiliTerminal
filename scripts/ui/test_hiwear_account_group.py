"""Host-only synthetic protocol controls; never device evidence."""
import argparse
import importlib.util
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import time
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ET

HERE=Path(__file__).resolve().parent
spec=importlib.util.spec_from_file_location("hiwear_account_group",HERE/"run-hiwear-account-group.py")
g=importlib.util.module_from_spec(spec)
spec.loader.exec_module(g)
from junit_evidence import Case, read_reports

OFF="com.RobinNotBad.BiliClient.ui.OfflineFeedPlaybackDeviceTest"
CLASSES=",".join((g.SMOKE,g.ACCOUNT,OFF))
ENV={"GITHUB_ACTIONS":"true","RUNNER_ENVIRONMENT":"github-hosted","UI_DEVICE_ID":"round-watch",
     "UI_API":"30","ANDROID_SERIAL":"emulator-5554"}


def sample(group,fail=False,methods_override=None):
    if group=="remainder":
        methods=[(g.SMOKE,"otherSmoke","PASS"),(g.SMOKE,"rotationSmoke","SKIP"),(OFF,"actualOffline","PASS")]
    else:
        methods=[(g.ACCOUNT,"explicitAccountAttachmentSquareNormal","FAIL" if fail else "PASS"),
                 (g.ACCOUNT,"explicitAccountAttachmentRoundHigh","PASS")]
    if methods_override is not None:
        methods=methods_override
    cases={}
    lines=["INSTRUMENTATION_STATUS: stream=",g.GROUP_MARKERS[group],"INSTRUMENTATION_STATUS_CODE: 2"]
    failures=[]
    previous=None
    # Shapes follow Google's pinned runner-1.5.2-sources.jar, SHA256
    # 188f6e40732dda9451d70121a12a31f6411bb3ae598d58193e494ff27e111700
    # InstrumentationResultPrinter.java; these are synthetic host controls,
    # never device/acquired CI outcomes.
    for n,(cls,name,status) in enumerate(methods,1):
        fields=[f"INSTRUMENTATION_STATUS: class={cls}",f"INSTRUMENTATION_STATUS: current={n}",
                "INSTRUMENTATION_STATUS: id=AndroidJUnitRunner",f"INSTRUMENTATION_STATUS: numtests={len(methods)}"]
        method=[f"INSTRUMENTATION_STATUS: test={name}"]
        start_stream=["INSTRUMENTATION_STATUS: stream="]+([cls+":"] if cls!=previous else [])
        previous=cls
        lines+=fields+start_stream+method+["INSTRUMENTATION_STATUS_CODE: 1"]
        # Existing suites include both 0 and 2 custom progress statuses.
        lines+=["INSTRUMENTATION_STATUS: stream=","actual original fixture progress","INSTRUMENTATION_STATUS_CODE: 0"]
        if group=="hiwear-account":
            profile="square-100" if "Square" in name else "round-180"
            phases=("baseline off=true exclusive=true","acquired owned=true exact=true","released exact=true",
                    "acquired owned=true exact=true","released exact=true")
            if status=="FAIL":phases=phases[:2]
            for phase in phases:
                lines+=["INSTRUMENTATION_STATUS: stream=",f"HIWEAR_GROUP_OWNER {profile} {phase}","INSTRUMENTATION_STATUS_CODE: 2"]
        if status=="PASS":
            terminal=["INSTRUMENTATION_STATUS: stream=."]
            code=0
        elif status=="SKIP":
            terminal=["INSTRUMENTATION_STATUS: stack=org.junit.AssumptionViolatedException: synthetic watch assumption",
                      "\tat fixture.Runner.test(Runner.java:17)"]+start_stream
            code=-4
        else:
            trace=["java.lang.AssertionError: bad","\tat fixture.Runner.test(Runner.java:17)"]
            display=f"{name}({cls})"
            terminal=["INSTRUMENTATION_STATUS: stack="+trace[0],*trace[1:],
                      "INSTRUMENTATION_STATUS: stream=","Error in "+display+":",*trace]
            failures.append((display,trace))
            code=-2
        lines+=fields+terminal+method+[f"INSTRUMENTATION_STATUS_CODE: {code}"]
        case=Case(cls,name,status,1.0,"bad" if status=="FAIL" else "")
        cases[case.id]=case
    lines+=["INSTRUMENTATION_RESULT: stream=","Time: 3"]
    if failures:
        lines+=["There was 1 failure:" if len(failures)==1 else f"There were {len(failures)} failures:"]
        for i,(display,trace) in enumerate(failures,1):
            lines += [f"{i}) {display}",*trace]
        lines+=["FAILURES!!!",f"Tests run: {len(methods)},  Failures: {len(failures)}"]
    else:
        lines += [f"OK ({len(methods)} tests)"]
    lines+=["INSTRUMENTATION_CODE: -1"]
    return "\n".join(lines)+"\n",cases


def xml(cases):
    root=ET.Element("testsuites")
    suite=ET.SubElement(root,"testsuite",tests=str(len(cases)),failures=str(sum(x.status=="FAIL" for x in cases.values())),
                        skipped=str(sum(x.status=="SKIP" for x in cases.values())),errors="0",time=str(len(cases)))
    for row in cases.values():
        case=ET.SubElement(suite,"testcase",classname=row.classname,name=row.name,time=str(row.time))
        if row.status=="FAIL":ET.SubElement(case,"failure",message=row.message).text="actual trace"
        if row.status=="SKIP":ET.SubElement(case,"skipped")
    return ET.tostring(root,encoding="utf-8")


class GroupTest(unittest.TestCase):
    def test_exact_whole_class_partition(self):
        self.assertEqual(g.plan(CLASSES),{"remainder":[g.SMOKE,OFF],"hiwear-account":[g.ACCOUNT]})
        for x in (CLASSES+","+g.ACCOUNT,g.SMOKE,OFF+","+g.ACCOUNT,CLASSES+"#method",CLASSES+",",
                  CLASSES+",other.Test"):
            with self.subTest(x=x),self.assertRaises(ValueError):g.plan(x)

    def test_actual_raw_and_xml_groups(self):
        for group,classes in g.plan(CLASSES).items():
            text,cases=sample(group)
            g.parse_terminal(text,cases,group,classes)
        text,cases=sample("hiwear-account",True)
        g.parse_terminal(text,cases,"hiwear-account",[g.ACCOUNT])
        with self.assertRaises(ValueError):
            g.parse_terminal(text.replace("owned=true","owned=false",1),cases,"hiwear-account",[g.ACCOUNT])
        # The original Watch Later raw contract tolerates unrelated progress
        # outside active methods. It does not become test completion evidence.
        text,cases=sample("remainder")
        unrelated="INSTRUMENTATION_STATUS: stream=\nOTHER_STATUS real\nINSTRUMENTATION_STATUS_CODE: 2\n"
        g.parse_terminal(unrelated+text,cases,"remainder",[g.SMOKE,OFF])

    def test_pinned_ignored_and_process_crash_error_shapes(self):
        text,cases=sample("remainder")
        ignored=text.replace("INSTRUMENTATION_STATUS: stack=org.junit.AssumptionViolatedException: synthetic watch assumption\n"
                             "\tat fixture.Runner.test(Runner.java:17)\n","",1)
        ignored=ignored.replace("INSTRUMENTATION_STATUS_CODE: -4","INSTRUMENTATION_STATUS_CODE: -3",1)
        ignored=ignored.replace("OK (3 tests)","OK (2 tests)")
        g.parse_terminal(ignored,cases,"remainder",[g.SMOKE,OFF])
        text,cases=sample("hiwear-account",True)
        error=text.replace("Error in explicitAccountAttachmentSquareNormal","Process crashed while executing explicitAccountAttachmentSquareNormal")
        g.parse_terminal(error,cases,"hiwear-account",[g.ACCOUNT])
        deprecated=text.replace("INSTRUMENTATION_STATUS_CODE: -2","INSTRUMENTATION_STATUS_CODE: -1")
        g.parse_terminal(deprecated,cases,"hiwear-account",[g.ACCOUNT])

    def test_strict_per_code_fields_and_unique_summary(self):
        text,cases=sample("hiwear-account")
        for bad in (
            text.replace("INSTRUMENTATION_RESULT: stream=","INSTRUMENTATION_RESULT: stream=INSTRUMENTATION_FAILED"),
            text.replace("OK (2 tests)","OK (1 test)\nOK (2 tests)"),
            text.replace("INSTRUMENTATION_STATUS: stream=.\n","INSTRUMENTATION_STATUS: stack=java.lang.AssertionError: hidden\nINSTRUMENTATION_STATUS: stream=.\n",1),
            text.replace("INSTRUMENTATION_STATUS: stream=.\n","",1),
            text.replace("INSTRUMENTATION_STATUS: stream=.\n","INSTRUMENTATION_STATUS: stream=.\nHIWEAR_GROUP_OWNER square-100 acquired owned=true exact=true\n",1),
            text.replace("INSTRUMENTATION_STATUS: stream=.\n","INSTRUMENTATION_STATUS: stream=ERROR\n",1),
            text.replace(g.ACCOUNT+":\n","",1),
            text.replace("current=1","current=TEMP").replace("current=2","current=1").replace("current=TEMP","current=2"),
            text.replace("Time: 3","Time: 3\nTime: 4"),
            text.replace("Time: 3","INSTRUMENTATION_FAILED: hidden\nTime: 3"),
        ):
            self.assertNotEqual(bad,text)
            with self.assertRaises(ValueError):g.parse_terminal(bad,cases,"hiwear-account",[g.ACCOUNT])
        failed,rows=sample("hiwear-account",True)
        for bad in (
            failed.replace("There was 1 failure:","There were 2 failures:"),
            failed.replace("Tests run: 2,  Failures: 1","Tests run: 1,  Failures: 1\nTests run: 2,  Failures: 1"),
            failed.replace("Error in explicitAccountAttachmentSquareNormal","Error in wrongMethod"),
            failed.replace("1) explicitAccountAttachmentSquareNormal","1) wrongMethod"),
            failed.replace("java.lang.AssertionError: bad","java.lang.AssertionError: different",1),
        ):
            self.assertNotEqual(bad,failed)
            with self.assertRaises(ValueError):g.parse_terminal(bad,rows,"hiwear-account",[g.ACCOUNT])

    def test_group_missing_or_contradictory_is_rejected(self):
        text,cases=sample("hiwear-account")
        owner=g.OWNER_PREFIX+"square-100 acquired owned=true exact=true"
        for bad in (
            text.replace("defaultWindowsOff=true","defaultWindowsOff=false"),
            text.replace("firstListener=true","firstListener=false"),
            text.replace("exclusive=true","exclusive=false",1),
            text.replace(owner,owner.replace("owned=true","owned=false"),1),
            text.replace("INSTRUMENTATION_CODE: -1","INSTRUMENTATION_CODE: 0"),
            text+"INSTRUMENTATION_CODE: -1\n",
            text.replace("current=2","current=1"),
            text.replace("numtests=2","numtests=3"),
            text.replace("INSTRUMENTATION_STATUS_CODE: 1","INSTRUMENTATION_STATUS_CODE: 2",1),
            text.replace("INSTRUMENTATION_STATUS_CODE: 0","INSTRUMENTATION_STATUS_CODE: -2",1),
            text.replace("OK (2 tests)","OK (1 test)"),
            text.replace("Time: 3","INSTRUMENTATION_STATUS: stream=late\nINSTRUMENTATION_STATUS_CODE: 2\nTime: 3"),
            text.replace(g.GROUP_MARKERS["hiwear-account"],"HIWEAR_GROUP_START group=remainder firstListener=true"),
            text.replace(g.ACCOUNT,OFF)):
            with self.subTest(bad=bad[:90]),self.assertRaises(ValueError):
                g.parse_terminal(bad,cases,"hiwear-account",[g.ACCOUNT])
        with self.assertRaises(ValueError):
            g.parse_terminal(text,{k:v for k,v in cases.items() if "Round" in k},"hiwear-account",[g.ACCOUNT])

    def test_legacy_runner_never_queries_androidx_group_arguments(self):
        source=(HERE.parents[1]/"app/src/androidTest/java/com/RobinNotBad/BiliClient/hiwear/HiwearAccountUiContract.java").read_text()
        api30=source.split("private static class Api30 {",1)[1].split("// Register before either transition",1)[0]
        outer=source.replace(api30,"")
        self.assertEqual(api30.count("InstrumentationRegistry.getArguments()"),2)
        self.assertNotIn("InstrumentationRegistry.getArguments()",outer)
        guard=outer.split("private boolean isolatedGroup(){",1)[1].split("}",1)[0]
        checks=('Build.VERSION.SDK_INT==30','hasSystemFeature("android.hardware.type.watch")',
                '"androidx.test.runner.AndroidJUnitRunner".equals(runner.getClass().getName())',
                '&&Api30.isolatedGroup()')
        order=[guard.index(x) for x in checks]
        self.assertEqual(order,sorted(order))
        self.assertIn('if(isolatedGroup())requireIsolatedBaseline();',outer)

    def test_preserve_existing_manual_announcement_diagnostic_envelope(self):
        ann="com.RobinNotBad.BiliClient.ui.HiwearAnnouncementDeviceTest"
        manual="manualReadOnlySquareAtNormalScale"
        diagnostic="INSTRUMENTATION_STATUS: hiwear_boundary=v1 square-100 before-back 123 124 -1 -1 -1\nINSTRUMENTATION_STATUS_CODE: 2\n"
        def fixture(method,status):
            text,cases=sample("remainder",methods_override=[(g.SMOKE,"otherSmoke","PASS"),(ann,method,status)])
            anchor=text.index("INSTRUMENTATION_STATUS_CODE: 1",text.index(ann))+len("INSTRUMENTATION_STATUS_CODE: 1\n")
            return text,cases,text[:anchor]+diagnostic+text[anchor:]
        text,cases,with_diagnostic=fixture(manual,"FAIL")
        g.parse_terminal(with_diagnostic,cases,"remainder",[g.SMOKE,ann])
        for bad in (diagnostic+text,
                    with_diagnostic.replace("hiwear_boundary=","test="),
                    with_diagnostic.replace("square-100 before-back","round-180 before-back"),
                    with_diagnostic.replace("before-back 123","invalid-phase 123"),
                    with_diagnostic.replace("before-back 123","second-before-single-system-back-extra 123"),
                    with_diagnostic.replace("123 124 -1","9999 124 -1"),
                    with_diagnostic.replace(diagnostic,diagnostic+diagnostic),
                    with_diagnostic.replace("INSTRUMENTATION_STATUS_CODE: -2","INSTRUMENTATION_STATUS_CODE: -1")):
            with self.assertRaises(ValueError):
                g.parse_terminal(bad,cases,"remainder",[g.SMOKE,ann])
        for method,status in ((manual,"PASS"),("automaticMenuAndRecommendation","FAIL"),
                              ("manualReadOnlyRoundAtHighScale","FAIL")):
            _,wrong_rows,bad=fixture(method,status)
            with self.assertRaises(ValueError):
                g.parse_terminal(bad,wrong_rows,"remainder",[g.SMOKE,ann])

    def test_all_actual_manual_boundary_phases_and_genuine_long_phase_red(self):
        ann="com.RobinNotBad.BiliClient.ui.HiwearAnnouncementDeviceTest"
        manual_round="manualReadOnlyRoundAtHighScale"
        manual_square="manualReadOnlySquareAtNormalScale"
        # Exactly the ten existing source phases; two valid second-* phases
        # exceed the optional legacy reporter's historical 30-character regex.
        phases=sorted(x.decode("ascii") for x in g.BOUNDARY_PHASES)
        self.assertEqual(len(phases),10)
        self.assertIn("second-before-single-system-back",phases)
        self.assertIn("second-original-about-witnessed",phases)
        self.assertGreater(len("second-original-about-witnessed"),30)
        def fixture(method,tag,phase):
            text,cases=sample("remainder",methods_override=[(g.SMOKE,"otherSmoke","PASS"),
                        (OFF,"actualOffline","PASS"),(ann,method,"FAIL")])
            anchor=text.index("INSTRUMENTATION_STATUS_CODE: 1",text.index(ann))+len("INSTRUMENTATION_STATUS_CODE: 1\n")
            diagnostic=f"INSTRUMENTATION_STATUS: hiwear_boundary=v1 {tag} {phase} 123 124 12 3 1\nINSTRUMENTATION_STATUS_CODE: 2\n"
            return text[:anchor]+diagnostic+text[anchor:],cases
        for method,tag in ((manual_square,"square-100"),(manual_round,"round-180")):
            for phase in phases:
                with self.subTest(method=method,phase=phase):
                    raw,rows=fixture(method,tag,phase)
                    g.parse_terminal(raw,rows,"remainder",[g.SMOKE,OFF,ann])
                    self.assertEqual(rows[ann+"#"+method].status,"FAIL")
        # Full original grouped execution keeps the real manual failure in the
        # aggregate instead of falsely classifying its diagnostic as invalid.
        with tempfile.TemporaryDirectory() as d,patch.dict(os.environ,ENV,clear=True):
            root=Path(d)
            args=argparse.Namespace(report=d,pkg=g.PKG,test_pkg=g.PKG+".test",classes=CLASSES+","+ann,
                                   instrumentation_args=["-e","hiwearFixtureIme","hosted-wear-30"])
            groups=[]
            long_raw,long_rows=fixture(manual_round,"round-180","second-before-single-system-back")
            def data(group):
                return (long_raw,long_rows) if group=="remainder" else sample("hiwear-account")
            def fake(cmd,**kwargs):
                if "instrument" in cmd:
                    group=cmd[cmd.index("hiwearObserverGroup")+1];groups.append(group)
                    kwargs["stdout"].write(data(group)[0].encode())
                elif "cat" in cmd:
                    if cmd[-1].endswith(".xml"):kwargs["stdout"].write(xml(data(groups[-1])[1]))
                    else:kwargs["stdout"].write(b"original summary")
                return subprocess.CompletedProcess(cmd,0)
            with patch.object(g.subprocess,"run",side_effect=fake):
                self.assertEqual(g.run(args),0) # original reporter, not raw command, returns assertion red
            self.assertEqual(groups,list(g.GROUPS))
            merged,_=read_reports([root/"TEST-ui-smoke.xml"])
            self.assertEqual(merged[ann+"#"+manual_round].status,"FAIL")
            self.assertIn("actual trace",(root/"TEST-ui-smoke.xml").read_text())
            self.assertIn("second-before-single-system-back",(root/"instrumentation.txt").read_text())

    def test_compose_preserves_actual_failure_and_skips(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)
            _,a=sample("remainder")
            _,b=sample("hiwear-account",True)
            for name,data in (("a.xml",a),("b.xml",b)):(p/name).write_bytes(xml(data))
            g.compose([p/"a.xml",p/"b.xml"],p/"combined.xml")
            cases,_=read_reports([p/"combined.xml"])
            self.assertEqual(cases,{**a,**b})
            self.assertIn("actual trace",(p/"combined.xml").read_text())
            with self.assertRaises(ValueError):g.compose([p/"a.xml",p/"a.xml"],p/"duplicate.xml")

    def test_mock_runner_executes_exact_once_budget_and_keeps_real_red(self):
        with tempfile.TemporaryDirectory() as d,patch.dict(os.environ,ENV,clear=True):
            root=Path(d)
            args=argparse.Namespace(report=d,pkg=g.PKG,test_pkg=g.PKG+".test",classes=CLASSES,
                                   instrumentation_args=["--","-e","hiwearFixtureIme","hosted-wear-30"])
            groups=[]
            limits=[]
            def fake(cmd,**kwargs):
                if "instrument" in cmd:
                    group=cmd[cmd.index("hiwearObserverGroup")+1]
                    groups.append(group)
                    limits.append(kwargs["timeout"])
                    self.assertEqual(cmd[cmd.index("class")+1],",".join(g.plan(CLASSES)[group]))
                    self.assertIn("hosted-wear-30",cmd)
                    kwargs["stdout"].write(sample(group,group=="hiwear-account")[0].encode())
                elif "cat" in cmd:
                    if cmd[-1].endswith(".xml"):
                        kwargs["stdout"].write(xml(sample(groups[-1],groups[-1]=="hiwear-account")[1]))
                    else:kwargs["stdout"].write(b"original summary")
                else:
                    self.assertEqual(cmd,["adb","shell","run-as",g.PKG,"rm","-f",
                                          "files/ui-report/TEST-ui-smoke.xml","files/ui-report/summary.txt"])
                return subprocess.CompletedProcess(cmd,0)
            with patch.object(g.subprocess,"run",side_effect=fake):
                self.assertEqual(g.run(args),0)
            self.assertEqual(groups,list(g.GROUPS))
            self.assertGreater(limits[0],limits[1])
            self.assertLessEqual(limits[0],1650)
            merged,_=read_reports([root/"TEST-ui-smoke.xml"])
            self.assertEqual(len(merged),5)
            self.assertEqual(sum(x.status=="FAIL" for x in merged.values()),1)
            self.assertEqual(sum(x.status=="SKIP" for x in merged.values()),1)
            self.assertEqual((root/"instrumentation.txt").read_text(),sample("remainder")[0])
            self.assertEqual((root/"instrumentation-groups/hiwear-account/instrumentation.txt").read_text(),
                             sample("hiwear-account",True)[0])

    def test_verified_original_red_survives_failed_extra_ownership_gate(self):
        with tempfile.TemporaryDirectory() as d,patch.dict(os.environ,ENV,clear=True):
            root=Path(d)
            args=argparse.Namespace(report=d,pkg=g.PKG,test_pkg=g.PKG+".test",classes=CLASSES,
                                   instrumentation_args=["--","-e","hiwearFixtureIme","hosted-wear-30"])
            groups=[]
            def fake(cmd,**kwargs):
                if "instrument" in cmd:
                    group=cmd[cmd.index("hiwearObserverGroup")+1]
                    groups.append(group)
                    raw=sample(group,group=="hiwear-account")[0]
                    if group=="hiwear-account":
                        raw=raw.replace("defaultWindowsOff=true","defaultWindowsOff=false",1)
                    kwargs["stdout"].write(raw.encode())
                elif "cat" in cmd:
                    if cmd[-1].endswith(".xml"):
                        kwargs["stdout"].write(xml(sample(groups[-1],groups[-1]=="hiwear-account")[1]))
                    else:kwargs["stdout"].write(b"original summary")
                return subprocess.CompletedProcess(cmd,0)
            with patch.object(g.subprocess,"run",side_effect=fake):
                self.assertEqual(g.run(args),2)
            self.assertEqual(groups,list(g.GROUPS))
            merged,_=read_reports([root/"TEST-ui-smoke.xml"])
            self.assertEqual(len(merged),5)
            self.assertEqual(sum(r.status=="FAIL" for r in merged.values()),1)
            self.assertIn("actual trace",(root/"TEST-ui-smoke.xml").read_text())
            self.assertIn("defaultWindowsOff=false",(root/"instrumentation-groups/hiwear-account/instrumentation.txt").read_text())

    def test_mock_transport_failure_stops_without_replay(self):
        with tempfile.TemporaryDirectory() as d,patch.dict(os.environ,ENV,clear=True):
            args=argparse.Namespace(report=d,pkg=g.PKG,test_pkg=g.PKG+".test",classes=CLASSES,
                                   instrumentation_args=["-e","hiwearFixtureIme","hosted-wear-30"])
            groups=[]
            def fake(cmd,**kwargs):
                if "instrument" in cmd:
                    groups.append(cmd[cmd.index("hiwearObserverGroup")+1])
                    kwargs["stdout"].write(b"interrupted")
                    return subprocess.CompletedProcess(cmd,124)
                return subprocess.CompletedProcess(cmd,0)
            with patch.object(g.subprocess,"run",side_effect=fake):
                self.assertEqual(g.run(args),124)
            self.assertEqual(groups,["remainder"])
            self.assertFalse((Path(d)/"TEST-ui-smoke.xml").exists())

    def test_single_budget_includes_both_pulls_and_final_compose(self):
        for phase in ("xml","summary","compose"):
            with self.subTest(phase=phase),tempfile.TemporaryDirectory() as d,patch.dict(os.environ,ENV,clear=True):
                root=Path(d)
                args=argparse.Namespace(report=d,pkg=g.PKG,test_pkg=g.PKG+".test",classes=CLASSES,
                                       instrumentation_args=["-e","hiwearFixtureIme","hosted-wear-30"])
                clock=[0.0]
                groups=[]
                original_compose=g.compose
                def fake(cmd,**kwargs):
                    if "instrument" in cmd:
                        group=cmd[cmd.index("hiwearObserverGroup")+1]
                        groups.append(group)
                        kwargs["stdout"].write(sample(group)[0].encode())
                        if group=="hiwear-account" and phase=="xml":clock[0]=g.WORK_BUDGET-.1
                    elif "cat" in cmd:
                        is_xml=cmd[-1].endswith(".xml")
                        if is_xml:kwargs["stdout"].write(xml(sample(groups[-1])[1]))
                        else:kwargs["stdout"].write(b"original summary")
                        if groups[-1]=="hiwear-account":
                            if phase=="summary" and is_xml:clock[0]=g.WORK_BUDGET-.1
                            if phase==("xml" if is_xml else "summary"):
                                self.assertGreater(kwargs["timeout"],0)
                                self.assertLess(kwargs["timeout"],.101)
                                clock[0]=g.WORK_BUDGET+.1   # return after deadline despite bounded request
                    return subprocess.CompletedProcess(cmd,0)
                def slow_compose(reports,target,end):
                    if phase=="compose": clock[0]=g.WORK_BUDGET-.1
                    original_compose(reports,target,end)
                    if phase=="compose": clock[0]=g.WORK_BUDGET+.1
                with patch.object(g.time,"monotonic",side_effect=lambda:clock[0]), \
                     patch.object(g.subprocess,"run",side_effect=fake), \
                     patch.object(g,"compose",side_effect=slow_compose):
                    self.assertEqual(g.run(args),124)
                self.assertEqual(groups,list(g.GROUPS))
                self.assertTrue((root/"instrumentation-groups/hiwear-account/instrumentation.txt").is_file())
                self.assertTrue((root/"instrumentation-groups/remainder/TEST-ui-smoke.xml").is_file())

    def test_deadline_during_composition_keeps_partial_not_promoted(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)
            for n,group in (("a.xml","remainder"),("b.xml","hiwear-account")):
                (p/n).write_bytes(xml(sample(group)[1]))
            clock=[1649.9]
            original_write=ET.ElementTree.write
            def late_write(tree,file,*args,**kwargs):
                original_write(tree,file,*args,**kwargs)
                clock[0]=1650.1
            with patch.object(g.time,"monotonic",side_effect=lambda:clock[0]), \
                 patch.object(ET.ElementTree,"write",new=late_write), \
                 self.assertRaises(g.AggregateDeadlineExceeded):
                g.compose([p/"a.xml",p/"b.xml"],p/"combined.xml",1650)
            self.assertFalse((p/"combined.xml").exists())
            self.assertTrue((p/"combined.xml.partial").is_file())
            self.assertTrue((p/"a.xml").is_file() and (p/"b.xml").is_file())

    def test_first_actual_nonzero_exit_survives_later_evidence_failures(self):
        for actual,later in ((42,"pull"),(42,"compose"),(124,"compose"),(-15,"summary"),(42,"nested"),(42,"compose_recursion")):
            with self.subTest(actual=actual,later=later),tempfile.TemporaryDirectory() as d,patch.dict(os.environ,ENV,clear=True):
                root=Path(d)
                args=argparse.Namespace(report=d,pkg=g.PKG,test_pkg=g.PKG+".test",classes=CLASSES,
                                       instrumentation_args=["-e","hiwearFixtureIme","hosted-wear-30"])
                groups=[]
                original_compose=g.compose
                def fake(cmd,**kwargs):
                    if "instrument" in cmd:
                        group=cmd[cmd.index("hiwearObserverGroup")+1]
                        groups.append(group)
                        kwargs["stdout"].write(sample(group,group=="hiwear-account")[0].encode())
                        result=actual if group=="hiwear-account" else 0
                        return subprocess.CompletedProcess(cmd,result)
                    if "cat" in cmd:
                        is_xml=cmd[-1].endswith(".xml")
                        if is_xml and groups[-1]=="hiwear-account" and later=="nested":
                            kwargs["stdout"].write(b"<testsuites>"*1100+b"</testsuites>"*1100)
                        elif is_xml:kwargs["stdout"].write(xml(sample(groups[-1],groups[-1]=="hiwear-account")[1]))
                        else:kwargs["stdout"].write(b"original summary")
                        if groups[-1]=="hiwear-account" and later==("pull" if is_xml else "summary"):
                            raise subprocess.TimeoutExpired(cmd,kwargs["timeout"])
                    return subprocess.CompletedProcess(cmd,0)
                def maybe_fail_compose(reports,target,end):
                    if later=="compose":raise OSError("synthetic compose failure")
                    if later=="compose_recursion":raise RecursionError("synthetic malformed-composition failure")
                    original_compose(reports,target,end)
                with patch.object(g.subprocess,"run",side_effect=fake),patch.object(g,"compose",side_effect=maybe_fail_compose):
                    self.assertEqual(g.run(args),actual if actual>0 else 128-actual)
                self.assertEqual(groups,list(g.GROUPS))
                self.assertTrue((root/"instrumentation-groups/hiwear-account/instrumentation.txt").is_file())
                self.assertTrue((root/"instrumentation-groups/hiwear-account/TEST-ui-smoke.xml").is_file())
                self.assertEqual(g.verify_first_rc(root,CLASSES),actual if actual>0 else 128-actual)

    def test_fresh_atomic_first_nonzero_receipt_bounds(self):
        with tempfile.TemporaryDirectory() as d:
            root=Path(d)
            grouped=root/"instrumentation-groups"
            grouped.mkdir()
            (grouped/"remainder").mkdir()
            (root/"instrumentation.txt").touch()
            (grouped/"plan.json").write_bytes(g.canonical_json(g.plan(CLASSES)))
            target=grouped/g.FIRST_RC
            partial=grouped/(g.FIRST_RC+".partial")
            partial.write_bytes(g.canonical_json({"schema":1,"group":"remainder","rc":42}))
            with self.assertRaises((OSError,ValueError)):g.verify_first_rc(root,CLASSES)
            partial.unlink()
            g.write_first_rc(grouped,"remainder",-15)
            self.assertEqual(g.verify_first_rc(root,CLASSES),143)
            with self.assertRaises(ValueError):g.write_first_rc(grouped,"remainder",42)
            for invalid in (b"x"*(g.RC_LIMIT+1),b"{}",b'{"group":"remainder","rc":42,"rc":42,"schema":1}\n',
                            g.canonical_json({"schema":1,"group":"remainder","rc":0}),
                            g.canonical_json({"schema":1,"group":"remainder","rc":256}),
                            g.canonical_json({"schema":1,"group":"remainder","rc":True}),
                            g.canonical_json({"schema":1,"group":"invented","rc":42}),
                            g.canonical_json({"schema":1,"group":"hiwear-account","rc":42})):
                target.write_bytes(invalid)
                with self.assertRaises((ValueError,OSError)):g.verify_first_rc(root,CLASSES)
            target.write_bytes(g.canonical_json({"schema":1,"group":"remainder","rc":42}))
            with self.assertRaises(ValueError):g.verify_first_rc(root,CLASSES+",com.RobinNotBad.BiliClient.Other")
            target.unlink()
            alias=root/"alias"
            alias.write_bytes(g.canonical_json({"schema":1,"group":"remainder","rc":42}))
            target.symlink_to(alias)
            with self.assertRaises((ValueError,OSError)):g.verify_first_rc(root,CLASSES)

    def test_bounded_original_files_reject_oversize_changed_empty_and_links(self):
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)/"original"
            p.write_bytes(b"abcd")
            self.assertEqual(g.bounded_regular(p,4),b"abcd")
            with self.assertRaises(ValueError):g.bounded_regular(p,3)
            previous=g.regular_stat(p)
            def truncate(path):
                path.write_bytes(b"a")
                return previous
            with patch.object(g,"regular_stat",side_effect=truncate),self.assertRaises(ValueError):
                g.bounded_regular(p,4)
            p.write_bytes(b"")
            with self.assertRaises(ValueError):g.bounded_regular(p,4)
            alias=p.with_name("alias")
            alias.symlink_to(p)
            with self.assertRaises(ValueError):g.bounded_regular(alias,4,allow_empty=True)
            with p.open("wb") as large:
                large.truncate(g.JUNIT_LIMIT+1)
            with self.assertRaises(ValueError):g.bounded_cases(p)
            with p.open("wb") as large:
                large.truncate(g.RAW_LIMIT+1)
            with self.assertRaises(ValueError):g.bounded_regular(p,g.RAW_LIMIT)

    def run_actual_watchdog(self,phase,rc,*,ignore_term=False,stale=False):
        # Run the real shell watchdog/receipt-validation block and a real
        # subprocess using the actual grouped helper with synthetic adb/raw
        # phases. Only this test's timeout command scales the fixed production
        # 1648+2 seconds down; no test-only production bypass or device access.
        runner=(HERE/"run-on-device.sh").read_text()
        start=runner.index("ISOLATED_HIWEAR_GROUP=false\n")
        end=runner.index('\nif [[ "$HIWEAR_WEAR_IME" == hosted-wear-30 ]]; then',start)
        block=runner[start:end]
        prefix=r"""
set -Eeuo pipefail
stage() { printf '%s\n' "$*"; }
METHOD_CONTRACT=fixture
UI_API=30
HIWEAR_WEAR_IME=hosted-wear-30
UI_DEVICE_ID=round-watch
TEST_ARGS=(-e hiwearFixtureIme hosted-wear-30)
INSTRUMENT_EXIT=0
timeout() {
    if [[ "$1" == -k && "$2" == 2 && "$3" == 1648 ]]; then
        shift 3
        command timeout -k .15 1 "$@"
    else command timeout "$@"; fi
}
"""
        child=r"""
import argparse, os, signal, subprocess, sys, time
from pathlib import Path
sys.path.insert(0,str(Path.cwd()/"scripts/ui"))
from test_hiwear_account_group import g, sample, xml
parser=argparse.ArgumentParser()
for key in ("report","pkg","test-pkg","classes"):
    parser.add_argument("--"+key,required=True)
parser.add_argument("instrumentation_args",nargs=argparse.REMAINDER)
args=parser.parse_args()
phase=os.environ["SLOW_PHASE"]
rc=int(os.environ["FAKE_RC"])
events=Path(os.environ["EVENTS"])
groups=[]
def event(value):
    with events.open("a") as f:f.write(value+"\n")
def slow(value):
    event("slow:"+value)
    if os.environ.get("IGNORE_TERM")=="true":
        signal.signal(signal.SIGTERM,signal.SIG_IGN)
    time.sleep(8)
def fake(cmd,**kwargs):
    if "instrument" in cmd:
        group=cmd[cmd.index("hiwearObserverGroup")+1]
        groups.append(group);event("instrument:"+group)
        kwargs["stdout"].write(sample(group)[0].encode())
        if phase=="before-return":slow(phase)
        return subprocess.CompletedProcess(cmd,rc if group=="remainder" else 0)
    if "cat" in cmd:
        if cmd[-1].endswith(".xml"):kwargs["stdout"].write(xml(sample(groups[-1])[1]))
        else:kwargs["stdout"].write(b"original summary")
    return subprocess.CompletedProcess(cmd,0)
original_read=g.bounded_regular
def slow_read(path,*a,**kw):
    if Path(path).name=="instrumentation.txt" and phase in ("raw","corrupt"):
        if phase=="corrupt":
            (Path(args.report)/"instrumentation-groups"/g.FIRST_RC).write_bytes(b"corrupt")
        slow(phase)
    return original_read(path,*a,**kw)
original_parse=g.parse_terminal
def slow_parse(*a,**kw):
    if phase=="parse":slow(phase)
    return original_parse(*a,**kw)
original_compose=g.compose
def slow_compose(*a,**kw):
    if phase=="compose":slow(phase)
    return original_compose(*a,**kw)
g.subprocess.run=fake
g.bounded_regular=slow_read
g.parse_terminal=slow_parse
g.compose=slow_compose
sys.exit(g.run(args))
"""
        wrapper=r"""#!/bin/bash
set -e
if [[ "$#" -ge 3 && "$1" == -B && "$2" == scripts/ui/run-hiwear-account-group.py && "$3" == --report ]]; then
    shift 2
    exec "$REAL_PYTHON" -B "$WATCHDOG_CHILD" "$@"
fi
exec "$REAL_PYTHON" "$@"
"""
        with tempfile.TemporaryDirectory() as d:
            tmp=Path(d);report=tmp/"report";report.mkdir()
            fake_bin=tmp/"bin";fake_bin.mkdir()
            fake_python=fake_bin/"python3";fake_python.write_text(wrapper);fake_python.chmod(0o700)
            child_path=tmp/"child.py";child_path.write_text(child)
            events=tmp/"events";events.touch()
            if stale:
                (report/"instrumentation-groups").mkdir()
                (report/"instrumentation-groups"/g.FIRST_RC).write_bytes(g.canonical_json({"schema":1,"group":"remainder","rc":42}))
            env=dict(os.environ,**ENV,REPORT=str(report),PKG=g.PKG,TEST_PKG=g.PKG+".test",TEST_CSV=CLASSES,
                     PATH=str(fake_bin)+os.pathsep+os.environ["PATH"],REAL_PYTHON=sys.executable,
                     WATCHDOG_CHILD=str(child_path),EVENTS=str(events),SLOW_PHASE=phase,FAKE_RC=str(rc),
                     IGNORE_TERM=str(ignore_term).lower())
            begin=time.monotonic()
            proc=subprocess.run(["bash","-c",prefix+block+'\nexit "$INSTRUMENT_EXIT"\n'],
                                cwd=HERE.parents[1],env=env,capture_output=True,text=True,timeout=6)
            elapsed=time.monotonic()-begin
            self.assertLess(elapsed,5.0,proc.stdout+proc.stderr)
            files={p.relative_to(report).as_posix() for p in report.rglob("*") if p.is_file()}
            return proc,events.read_text().splitlines(),files

    def test_actual_watchdog_slow_reads_parse_compose_and_first_actual_rc(self):
        for phase in ("raw","parse","compose"):
            for rc in (0,42):
                with self.subTest(phase=phase,rc=rc):
                    proc,events,files=self.run_actual_watchdog(phase,rc)
                    self.assertIn("slow:"+phase,events,proc.stdout+proc.stderr)
                    if rc:
                        self.assertEqual(proc.returncode,rc,proc.stdout+proc.stderr)
                        self.assertIn("original actual nonzero command exit=42 retained",proc.stdout)
                        self.assertIn("instrumentation-groups/"+g.FIRST_RC,files)
                    else:
                        self.assertIn(proc.returncode,(124,137),proc.stdout+proc.stderr)
                        self.assertIn("original command rc unverified",proc.stdout)
                        self.assertNotIn("instrumentation-groups/"+g.FIRST_RC,files)
                    expected=["instrument:remainder"]+(["instrument:hiwear-account"] if phase=="compose" and not rc else [])
                    self.assertEqual([row for row in events if row.startswith("instrument:")],expected)
                    self.assertIn("instrumentation.txt",files)
                    self.assertNotIn("TEST-ui-smoke.xml",files) # never promote a partial combined report

    def test_actual_watchdog_before_observed_rc_corruption_and_freshness(self):
        proc,events,files=self.run_actual_watchdog("before-return",42,ignore_term=True)
        self.assertIn(proc.returncode,(124,137))
        self.assertIn("slow:before-return",events)
        self.assertIn("original command rc unverified",proc.stdout)
        self.assertNotIn("instrumentation-groups/"+g.FIRST_RC,files)
        proc,events,files=self.run_actual_watchdog("corrupt",42)
        self.assertIn(proc.returncode,(124,137))
        self.assertIn("slow:corrupt",events)
        self.assertIn("original command rc unverified",proc.stdout)
        proc,events,_=self.run_actual_watchdog("raw",42,stale=True)
        self.assertEqual(proc.returncode,2)
        self.assertFalse(events)
        self.assertIn("report not fresh; no execution",proc.stdout)

    def test_wiring_preserves_original_receipts_and_single_privacy_stream(self):
        runner=(HERE/"run-on-device.sh").read_text()
        self.assertIn('timeout 1650 adb shell am instrument -w -r',runner)
        self.assertIn('run-hiwear-account-group.py --report "$REPORT"',runner)
        self.assertIn('timeout -k 2 1648 python3 -B scripts/ui/run-hiwear-account-group.py',runner)
        self.assertIn('--first-nonzero-receipt "$REPORT" --classes "$TEST_CSV"',runner)
        self.assertIn('hiwear-account-frames "$REPORT/screenshots" "$account_receipt" "$HIWEAR_ACCOUNT_TRANSCRIPT"',runner)
        self.assertEqual(runner.count('offline_log_start'),1)
        self.assertEqual(runner.count('offline_log_finish '),1)
        self.assertEqual(runner.count('hiwear_fixture_ime_host.py prepare'),1)
        self.assertEqual(runner.count('hiwear_fixture_ime_host.py finish'),1)
        self.assertIn('verify-watch-later-standard.py "$REPORT" "$PKG"',runner)


if __name__=="__main__":
    unittest.main()
