import json
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest

ROOT = Path(__file__).resolve().parents[2]
HERE = ROOT / "scripts/ci_emulator"
sys.path.insert(0, str(HERE))
from preflight import failure_receipt

STUB = r"""#!/usr/bin/env python3
import os,sys
from pathlib import Path
a=sys.argv[1:]; c=os.environ["CASE"]; p=Path(os.environ["TRACE"])
with p.open("a") as f: f.write(repr(a)+"\n")
marker="REBILI_PREFLIGHT_EXIT="
def answer(value, code=0):
    e="\r\r\n" if os.environ["MOCK_API"]=="19" else "\n"
    sys.stdout.buffer.write((value+e+marker+str(code)+e).encode());sys.exit(0)
def hit(key,retry=True):
    flag=p.with_suffix("."+key)
    if flag.exists():return False
    flag.touch();return True
if a==["get-serialno"]: print("emulator-5554");sys.exit()
if a[:2]!=["-s","emulator-5554"]:sys.exit(77)
b=a[2:]
if b==["get-state"]:
    if c in ("offline","both") and hit("state"):
        print("error: device offline",file=sys.stderr);sys.exit(1)
    if c=="unknown":
        print("UNRELATED_PRIVATE_DIAG",file=sys.stderr);sys.exit(1)
    print("device")
elif b==["get-serialno"]: print("emulator-5556" if c=="mismatch" else "emulator-5554")
elif b==["root"]:
    if c in ("root","both") and hit("root"):
        print("adb: unable to connect for root: closed",file=sys.stderr);sys.exit(1)
    if c=="rootfailed":
        print("adb: unable to connect for root: closed",file=sys.stderr);sys.exit(1)
    p.with_suffix(".root-ok").touch()
elif b==["wait-for-device"]:pass
elif len(b)==2 and b[0]=="shell" and b[1].endswith("; echo "+marker+"$?"):
    cmd=b[1].split("; ")[0]
    if cmd.startswith("getprop ro.") and cmd.endswith("qemu"):
        answer("0" if c=="hardware" else "1")
    if cmd=="getprop sys.boot_completed":answer("0" if c=="boot" else "1")
    if cmd=="getprop ro.build.version.sdk":
        if c=="remote-error":answer(os.environ["MOCK_API"],1)
        if c=="embedded-cr":answer("1\r9")
        if c=="duplicate":answer(os.environ["MOCK_API"]+"\n"+marker+"0")
        answer("21" if c=="wrong-api" else os.environ["MOCK_API"])
    if cmd=="getprop ro.product.cpu.abi":
        abi=os.environ.get("MOCK_ABI","x86")
        if c=="wrong-abi":answer("arm64-v8a")
        if c=="after-root-wrong-abi" and p.with_suffix(".root-ok").exists():answer("x86_64")
        if c=="empty-abi":answer("")
        if c=="duplicate-abi":answer(abi+"\n"+abi)
        if c=="abi-remote-error":answer(abi,1)
        answer(abi)
    if cmd=="pm list packages":
        if c=="dirty":answer("package:android\npackage:com.RobinNotBad.BiliClient.re.test")
        if c=="fake-success":answer("package:android\nUNTRUSTED")
        answer("package:android\npackage:com.example.testfixture")
    if cmd=="id":answer("uid=2000(shell)" if c=="uid" else "uid=0(root) gid=0(root)")
else:sys.exit(79)
"""

class PreflightTests(unittest.TestCase):
    def probe(self, case, api="19", attempt="1", fence=False, **kwargs):
        with TemporaryDirectory() as tmp:
            d=Path(tmp); adb=d/"adb"; adb.write_text(STUB); adb.chmod(0o700)
            env=dict(os.environ, GITHUB_ACTIONS="true",RUNNER_ENVIRONMENT="github-hosted",
                     ANDROID_SERIAL="emulator-5554",CI_EXPECTED_API=api,CI_EXPECTED_ABI="",UI_API="",TEST_API="",API="",
                     GITHUB_REPOSITORY="owner/repo",
                     GITHUB_WORKFLOW_REF="owner/repo/.github/workflows/legacy-resource-compat.yml@refs/pull/42/merge",
                     GITHUB_JOB="device", UI_DEVICE_ID="", UI_ARCH="", UI_PROFILE="", UI_AVD="",
                     UI_TARGET="", UI_LABEL="", UI_ROUND="", UI_SHAPE="", UI_ACCEPTANCE_RUN="",
                     CI_PREFLIGHT_DIR=tmp,CI_PREFLIGHT_ATTEMPT=attempt,
                     GITHUB_SHA="a"*40,GITHUB_RUN_ID="42",GITHUB_RUN_ATTEMPT="1",
                     PATH=tmp+os.pathsep+os.environ["PATH"], CASE=case,MOCK_API=api,TRACE=str(d/"trace"))
            for key,value in kwargs.items():
                if value is None: env.pop(key,None)
                else: env[key]=value
            command=(["bash",str(ROOT/"scripts/ci-isolate-emulator.sh")] if fence else
                     [sys.executable,"-B",str(HERE/"preflight.py")])
            ran=subprocess.run(command,cwd=d,env=env,text=True,capture_output=True,timeout=15)
            receipts=list(d.glob("emulator-preflight-*.json"))
            data=json.loads(receipts[0].read_text()) if receipts else None
            trace=(d/"trace").read_text() if (d/"trace").exists() else ""
            return ran,data,trace

    def test_read_actual_failure_receipts_and_reject_contradictions(self):
        with TemporaryDirectory() as tmp:
            def read(receipt):
                path = Path(tmp) / "emulator-preflight-emulator-5554-attempt1.json"
                path.write_text(json.dumps(receipt))
                return failure_receipt(tmp, sha="a"*40, run="42", run_attempt="1",
                                       serial="emulator-5554", api="19", expected_abi="x86")

            for case in ("unknown", "wrong-api", "dirty", "wrong-abi", "uid", "both", "rootfailed"):
                ran, r, _ = self.probe(case, CI_EXPECTED_ABI="x86")
                self.assertNotEqual(ran.returncode, 0)
                self.assertEqual(read(r)["classification"], r["category"], case)
                if case == "both":
                    self.assertIsNone(read(dict(r, blocked_signal="error: device offline")))
                    self.assertIsNone(read({k:v for k,v in r.items() if k != "blocked_signal"}))
            event = r["retries"][0]
            for key in r:
                self.assertIsNone(read({k:v for k,v in r.items() if k != key}), key)
            for patch in (dict(rc=True), dict(rc=0), dict(rc=2), dict(retries=[]),
                          dict(retries=[event,event]), dict(observed_api="28"),
                          dict(phase="get-state"), dict(observed_abi=None), dict(expected_abi=None)):
                self.assertIsNone(read(dict(r, **patch)), patch)
            for patch in (dict(attempt=True), dict(attempt=2), dict(first_rc=False),
                          dict(second_rc=0), dict(second_rc=None), dict(first_signal=[]),
                          dict(reason="ADB_OFFLINE"), dict(first_signal="error: device offline")):
                self.assertIsNone(read(dict(r, retries=[dict(event, **patch)])), patch)
            self.assertIsNotNone(read(dict(r, rc=None, retries=[dict(event, second_rc=None)])))

    def test_use_actual_api19_shell_v1_and_21_28_without_presuming_device_test(self):
        for api in ("19","21","28","30"):
            ran,r,trace=self.probe("ok",api)
            self.assertEqual(ran.returncode,0,ran.stderr)
            self.assertEqual(ran.stdout,"emulator-5554\n")
            self.assertEqual((r["observed_api"],r["device_checks"],r["merge_authorized"]),
                             (api,"NOT_RUN",False))
            self.assertEqual(r["preflight"],"READY_FOR_FENCE")
            self.assertNotIn("install",trace)
            self.assertNotIn("settings",trace)

    def test_fail_closed_before_any_privileged_operation_on_mismatches(self):
        for case in ("mismatch","hardware","boot","wrong-api","remote-error","embedded-cr",
                     "duplicate","dirty","fake-success","unknown"):
            with self.subTest(case=case):
                ran,r,trace=self.probe(case)
                self.assertNotEqual(ran.returncode,0)
                self.assertEqual(r["preflight"],"FAILURE")
                self.assertEqual(r["device_checks"],"NOT_RUN")
                self.assertIs(r["merge_authorized"],False)
                self.assertNotIn("'root'",trace)
                self.assertNotIn("UNRELATED_PRIVATE_DIAG",ran.stdout+ran.stderr+json.dumps(r))
                self.assertEqual(r["retries"],[])

    def test_one_budget_across_confirmed_transients_and_retry_guest(self):
        for case,attempt,want,attempts in [("offline","1",True,1),("root","1",True,1),
                ("rootfailed","1",False,1),("both","1",False,1),("root","2",False,0),
                ("offline","2",False,0)]:
            with self.subTest(case=case,attempt=attempt):
                ran,r,trace=self.probe(case,attempt=attempt)
                self.assertEqual(ran.returncode==0,want)
                self.assertEqual(len(r["retries"]),attempts)
                if attempts:
                    self.assertNotEqual(r["retries"][0]["first_rc"],0)
                    self.assertIn("first_signal",r["retries"][0])
                    self.assertIn("second_rc",r["retries"][0])
                self.assertNotIn("install",trace)
        ran,r,trace=self.probe("uid")
        self.assertNotEqual(ran.returncode,0)
        self.assertEqual(r["phase"],"root-id")

    def test_package_parser_rejects_missing_and_conflicting_guest_terminal(self):
        sys.path.insert(0,str(HERE))
        from preflight import inspect_inventory,InventoryFailure
        base=b"package:android\r\r\npackage:com.example.synthetic"
        self.assertEqual(inspect_inventory(base+b"\r\r\nREBILI_EXIT=0\r\r\n","REBILI_EXIT="),
                         {"package_count":2,"relocation_count":0})
        for tail in (b"",b"\nREBILI_EXIT=1",b"\nREBILI_EXIT=0\nextraneous",
                     b"\nREBILI_EXIT=0\nREBILI_EXIT=0"):
            with self.subTest(tail=tail),self.assertRaises(InventoryFailure):
                inspect_inventory(base+tail,"REBILI_EXIT=")

    def test_x86_constraint_retained_inside_cache_preflight(self):
        ok,receipt,trace=self.probe("ok","26",CI_EXPECTED_ABI="x86")
        self.assertEqual(ok.returncode,0)
        self.assertEqual(receipt["expected_abi"],"x86")
        self.assertEqual(receipt["observed_abi"],"x86")
        bad,receipt,trace=self.probe("wrong-abi","26",CI_EXPECTED_ABI="x86")
        self.assertNotEqual(bad.returncode,0)
        self.assertEqual(receipt["phase"],"abi")
        self.assertNotIn("'root'",trace)

    def test_exact_abi_encodings_and_no_cross_architecture_acceptance(self):
        # A mocked guest proves exact property matching, not actual ARM execution.
        for abi in ("x86", "x86_64", "armeabi-v7a", "arm64-v8a"):
            with self.subTest(abi=abi):
                ran,r,trace=self.probe("ok","26",CI_EXPECTED_ABI=abi,MOCK_ABI=abi)
                self.assertEqual(ran.returncode,0,ran.stderr)
                self.assertEqual((r["expected_abi"],r["observed_abi"]),(abi,abi))
                self.assertEqual(trace.count("getprop ro.product.cpu.abi"),2)
                self.assertEqual(r["device_checks"],"NOT_RUN")
                self.assertIs(r["merge_authorized"],False)
        for expected,actual in (("x86","x86_64"),("x86_64","x86"),
                                ("armeabi-v7a","arm64-v8a"),("arm64-v8a","armeabi-v7a"),
                                ("x86","armeabi-v7a"),("arm64-v8a","x86_64")):
            with self.subTest(expected=expected,actual=actual):
                ran,r,trace=self.probe("ok","26",CI_EXPECTED_ABI=expected,MOCK_ABI=actual)
                self.assertNotEqual(ran.returncode,0)
                self.assertEqual((r["phase"],r["category"]),("abi","DEVICE_IDENTITY"))
                self.assertNotIn("'root'",trace)
                self.assertNotIn("install",trace)

    def test_abi_mismatch_stops_actual_fence_wrapper_before_guest_mutation(self):
        standard={"GITHUB_WORKFLOW_REF":"owner/repo/.github/workflows/ci.yml@refs/pull/42/merge",
                  "GITHUB_JOB":"ui-smoke","UI_DEVICE_ID":"small-phone","UI_ARCH":"x86","UI_API":"26",
                  "CI_EXPECTED_ABI":"x86"}
        for case,phase,rooted in (("wrong-abi","abi",False),("after-root-wrong-abi","after-root-abi",True),
                                  ("empty-abi","abi",False),("duplicate-abi","abi",False),
                                  ("abi-remote-error","abi",False)):
            with self.subTest(case=case):
                ran,r,trace=self.probe(case,"26",fence=True,**standard)
                self.assertNotEqual(ran.returncode,0)
                self.assertEqual(r["phase"],phase)
                self.assertEqual(r["device_checks"],"NOT_RUN")
                self.assertIs(r["merge_authorized"],False)
                self.assertEqual(trace.count("'root'"),int(rooted))
                for mutation in ("mkdir", "push", "install", "iptables", "settings", "fence.sh"):
                    self.assertNotIn(mutation,trace)
                self.assertNotIn("Verified clean offline emulator",ran.stdout)
                self.assertEqual(r["observed_abi"],"x86" if rooted else None)

    def test_legacy_unset_abi_preserved_invalid_encoding_before_adb(self):
        ran,r,trace=self.probe("ok",CI_EXPECTED_ABI="")
        self.assertEqual(ran.returncode,0,ran.stderr)
        self.assertIsNone(r["expected_abi"])
        self.assertIsNone(r["observed_abi"])
        self.assertNotIn("getprop ro.product.cpu.abi",trace)
        for abi in ("x86 ","X86","aarch64","x86_64h","armv7"):
            with self.subTest(abi=abi):
                ran,r,trace=self.probe("ok",CI_EXPECTED_ABI=abi)
                self.assertNotEqual(ran.returncode,0)
                self.assertEqual((r["category"],r["phase"]),
                                 ("CANDIDATE_OR_CONFIGURATION","expected-abi"))
                self.assertEqual(trace,"")

    def test_standard_producer_rejects_missing_conflicting_or_unknown_binding_before_adb(self):
        standard={"GITHUB_WORKFLOW_REF":"owner/repo/.github/workflows/ci.yml@refs/pull/42/merge",
                  "GITHUB_JOB":"ui-smoke","UI_DEVICE_ID":"small-phone","UI_ARCH":"x86",
                  "UI_API":"26","CI_EXPECTED_ABI":"x86"}
        for changes in ({"CI_EXPECTED_ABI":None,"MOCK_ABI":"arm64-v8a"},
                        {"CI_EXPECTED_ABI":"","MOCK_ABI":"arm64-v8a"},
                        {"CI_EXPECTED_ABI":"x86_64","MOCK_ABI":"x86_64"},
                        {"CI_EXPECTED_ABI":"X86"}, {"UI_ARCH":"X86"}, {"UI_ARCH":None},
                        {"UI_DEVICE_ID":None}, {"UI_DEVICE_ID":"unknown"}, {"GITHUB_JOB":None},
                        {"GITHUB_JOB":"checks"}, {"GITHUB_JOB":"cache-pilot"},
                        {"GITHUB_WORKFLOW_REF":None}, {"GITHUB_WORKFLOW_REF":None,"GITHUB_JOB":"device"},
                        {"GITHUB_WORKFLOW_REF":"owner/repo/.github/workflows/legacy-resource-compat.yml@refs/pull/42/merge"},
                        {"CI_EXPECTED_ABI":None,"UI_DEVICE_ID":None,"UI_ARCH":None,"UI_API":None}):
            for fence in (False,True):
                with self.subTest(changes=changes,fence=fence):
                    ran,r,trace=self.probe("ok","26",fence=fence,**dict(standard,**changes))
                    self.assertNotEqual(ran.returncode,0)
                    self.assertEqual((r["category"],r["phase"]),
                                     ("CANDIDATE_OR_CONFIGURATION","expected-abi"))
                    self.assertEqual(trace,"") # no ADB at all: no root, fence, settings or install
                    self.assertEqual(r["device_checks"],"NOT_RUN")
                    self.assertIs(r["merge_authorized"],False)

    def test_standard_all_four_profiles_cache_and_unwired_watch_kitkat(self):
        ci="owner/repo/.github/workflows/ci.yml@refs/pull/42/merge"
        for device,api in (("round-watch","30"),("small-phone","26"),
                           ("standard-phone","29"),("square-watch","30")):
            with self.subTest(device=device):
                ran,r,trace=self.probe("ok",api,GITHUB_WORKFLOW_REF=ci,GITHUB_JOB="ui-smoke",
                                      UI_DEVICE_ID=device,UI_API=api,UI_ARCH="x86",CI_EXPECTED_ABI="x86")
                self.assertEqual(ran.returncode,0,ran.stderr)
                self.assertEqual((r["expected_abi"],r["observed_abi"]),("x86","x86"))
                self.assertEqual(trace.count("getprop ro.product.cpu.abi"),2)
        ran,r,trace=self.probe("ok","26",GITHUB_WORKFLOW_REF=ci,GITHUB_JOB="cache-pilot",
                               CI_EXPECTED_ABI="x86")
        self.assertEqual(ran.returncode,0,ran.stderr)
        self.assertEqual((r["expected_abi"],r["observed_abi"]),("x86","x86"))
        for options in ({"GITHUB_WORKFLOW_REF":"owner/repo/.github/workflows/watch-acceptance.yml@refs/pull/42/merge",
                         "GITHUB_JOB":"device","UI_DEVICE_ID":"kitkat-phone","UI_API":"19",
                         "UI_ARCH":"x86","UI_ACCEPTANCE_RUN":"true"},
                        {"GITHUB_WORKFLOW_REF":"owner/repo/.github/workflows/indexed-dash-compat.yml@refs/pull/42/merge",
                         "GITHUB_JOB":"device"}):
            ran,r,trace=self.probe("ok","19",CI_EXPECTED_ABI=None,**options)
            self.assertEqual(ran.returncode,0,ran.stderr)
            self.assertIsNone(r["expected_abi"])
            self.assertIsNone(r["observed_abi"])
            self.assertNotIn("getprop ro.product.cpu.abi",trace)

    def test_non_hosted_conflicting_expected_sdk_and_physical_serial(self):
        for opt in ({"GITHUB_ACTIONS":"false"},{"UI_API":"28"},{"ANDROID_SERIAL":"usb-real-device"},{"CI_EXPECTED_API":""}):
            ran,r,trace=self.probe("ok",**opt)
            self.assertNotEqual(ran.returncode,0)
            self.assertEqual(trace,"")
