"""Created-push diagnostic isolation, subject and red-only receipt controls."""
import hashlib
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import hiwear_return_diag as d
from hiwear_return_wms_host import parse
from test_hiwear_return_wms_host import dump, record, host
from test_hiwear_fixture_ime_host import Guest
import hiwear_fixture_ime_host as ime
from contracts.standard import select, materialize
from test_standard_method_contracts import device

SHA = "a"*40
ENV = {"GITHUB_ACTIONS": "true", "RUNNER_ENVIRONMENT": "github-hosted",
       "GITHUB_REPOSITORY": d.REPO, "GITHUB_EVENT_NAME": "push", "GITHUB_REF": d.REF,
       "GITHUB_WORKFLOW_REF": d.WORKFLOW_REF, "GITHUB_RUN_ATTEMPT": "1",
       "GITHUB_WORKFLOW_SHA": SHA, "GITHUB_SHA": SHA, "GITHUB_RUN_ID": "12345", "GITHUB_JOB": "round",
       "ANDROID_SERIAL": "emulator-5554", "HIWEAR_IME_PIN": "emulator-5554", **d.ROUND_ENV}
EVENT = {"ref": d.REF, "before": "0"*40, "after": SHA, "created": True, "deleted": False, "forced": False,
         "head_commit": {"id": SHA}, "repository": {"full_name": d.REPO, "id": d.REPO_ID}}


class Identity(unittest.TestCase):
    def test_exact_created_push_only(self):
        self.assertFalse(d.round_context(ENV, EVENT)["merge_authorized"])
        for k, v in (("GITHUB_REPOSITORY", "other/repo"), ("GITHUB_RUN_ATTEMPT", "2"),
                     ("GITHUB_EVENT_NAME", "pull_request"), ("GITHUB_EVENT_NAME", "workflow_dispatch"),
                     ("GITHUB_EVENT_NAME", "schedule"), ("GITHUB_REF", "refs/heads/main"),
                     ("GITHUB_WORKFLOW_REF", d.REPO + "/.github/workflows/ci.yml@" + d.REF),
                     ("GITHUB_WORKFLOW_REF", d.WORKFLOW_REF+"other"), ("GITHUB_WORKFLOW_SHA", "b"*40),
                     ("GITHUB_SHA", "b"*40), ("GITHUB_JOB", "build"), ("UI_DEVICE_ID", "square-watch"),
                     ("UI_API", "28"), ("UI_TARGET", "default"), ("UI_ARCH", "x86_64"),
                     ("UI_SHAPE", "square"), ("UI_ROUND", "0"), ("CI_EXPECTED_SERIAL", "emulator-5556"),
                     ("UI_ACCEPTANCE_RUN", "true"), ("UI_PKG", "foreign"), ("RUNNER_ENVIRONMENT", "self-hosted")):
            with self.subTest(k=k, v=v), self.assertRaises(ValueError):
                d.round_context(dict(ENV, **{k:v}), EVENT)
        for k, v in (("created", False), ("created", 1), ("forced", True), ("deleted", True),
                     ("before", "a"*40), ("after", "b"*40), ("head_commit", "malformed"),
                     ("head_commit", {}), ("head_commit", []),
                     ("head_commit", {"id": "b"*40}), ("ref", "refs/heads/main"),
                     ("repository", {"full_name": "other/repo", "id": d.REPO_ID}),
                     ("repository", {"full_name": d.REPO}), ("repository", {"full_name": d.REPO, "id": True}),
                     ("repository", {"full_name": d.REPO, "id": str(d.REPO_ID)}),
                     ("repository", {"full_name": d.REPO, "id": d.REPO_ID+1})):
            with self.subTest(k=k, v=v), self.assertRaises(ValueError):
                d.round_context(ENV, dict(EVENT, **{k:v}))

    def test_documented_null_head_metadata_still_binds_exact_after(self):
        event = dict(EVENT, head_commit=None)
        self.assertEqual(d.round_context(ENV, event)["commit"], SHA)
        for bad in ({k:v for k,v in event.items() if k!="head_commit"},
                    dict(event, after="b"*40), dict(event, created=False), dict(event, before="a"*40)):
            with self.assertRaises(ValueError):
                d.round_context(ENV, bad)

    def test_exact_round_contract_and_no_formal_relabel(self):
        with tempfile.TemporaryDirectory() as tmp:
            event = Path(tmp)/"event.json"
            event.write_text(json.dumps(EVENT))
            env = dict(ENV, GITHUB_EVENT_PATH=str(event))
            meta = dict(device("round-watch"), wm_size="Physical size: 384x384", wm_density="Physical density: 320")
            ordinary = dict(env, GITHUB_WORKFLOW_REF=d.REPO + "/.github/workflows/ci.yml@refs/pull/329/merge")
            self.assertEqual(select(meta, env), select(meta, ordinary))
            self.assertEqual(materialize(meta, env, False, Path(tmp)/"diag.json").read_bytes(),
                             materialize(meta, ordinary, False, Path(tmp)/"ordinary.json").read_bytes())
            for bad in (dict(meta, wm_size="Physical size: 400x400"),
                        dict(meta, wm_density="Physical density: 240"),
                        dict(meta, sdk="28"), dict(meta, characteristics="phone"),
                        device("square-watch")):
                with self.assertRaises(ValueError):
                    select(bad, env)
            with self.assertRaises(ValueError):
                materialize(meta, env, True, Path(tmp)/"bad.json")

    def test_ime_host_guard_only_exact_new_lane(self):
        with tempfile.TemporaryDirectory() as tmp:
            event = Path(tmp)/"event.json"
            event.write_text(json.dumps(EVENT))
            guest = Guest()
            guest.serial = "emulator-5554"
            guest.avd = "round-watch"
            env = dict(ENV, GITHUB_EVENT_PATH=str(event))
            with patch.dict(os.environ, env, clear=True):
                self.assertEqual(ime.guest(guest)["workflow"], d.WORKFLOW_REF)
                self.assertEqual(guest.writes, [])
                with patch.dict(os.environ, GITHUB_RUN_ATTEMPT="2"):
                    with self.assertRaises(ValueError):
                        ime.guest(guest)
                guest.serial = "emulator-5556"
                with self.assertRaises(ValueError):
                    ime.guest(guest)
                self.assertEqual(guest.writes, [])

    def test_source_diff_scope_and_workflow(self):
        root = Path(__file__).resolve().parents[2]
        for name, expected in d.REVIEWED.items():
            raw = (root/name).read_bytes()
            self.assertEqual(hashlib.sha1(b"blob " + str(len(raw)).encode() + b"\0" + raw).hexdigest(), expected)
        workflow = (root/d.WORKFLOW).read_text()
        self.assertIn("branches: ["+d.BRANCH+"]", workflow)
        self.assertEqual(workflow.count("persist-credentials: false"), 2)
        self.assertNotIn("secrets.", workflow)
        self.assertNotIn("workflow_dispatch:", workflow)
        self.assertNotIn("pull_request:", workflow)
        self.assertNotIn("schedule:", workflow)
        self.assertNotIn("continue-on-error", workflow)
        self.assertNotIn("GITHUB_WORKFLOW_REF:", workflow)
        self.assertNotIn("GITHUB_EVENT_NAME:", workflow)
        self.assertIn("path: diag-round-receipt.json", workflow)
        self.assertNotIn("path: ui-report/", workflow)


class Evidence(unittest.TestCase):
    def test_pair_reject_changed_extra_and_symlink(self):
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            subject = d.context(ENV, EVENT)
            def fake_source(_):
                return {**subject, "tree": "b"*40}
            for name in d.APK_NAMES:
                (folder/name).write_bytes(b"synthetic APK test")
            with patch.object(d, "source", fake_source), patch.object(d, "round_context", lambda *_: subject):
                d.write_pair(folder, dict(ENV, GITHUB_JOB="build"))
                self.assertEqual(d.verify_pair(folder, ENV)["apks"][d.APK_NAMES[0]],
                                 hashlib.sha256(b"synthetic APK test").hexdigest())
                (folder/d.APK_NAMES[0]).write_bytes(b"changed")
                with self.assertRaises(ValueError):
                    d.verify_pair(folder, ENV)
                (folder/d.APK_NAMES[0]).write_bytes(b"synthetic APK test")
                extra=folder/"extra"
                extra.write_bytes(b"extra")
                with self.assertRaises(ValueError):
                    d.verify_pair(folder, ENV)
                extra.unlink()
                real=folder/d.APK_NAMES[1]
                real.rename(extra)
                real.symlink_to(extra)
                with self.assertRaises((ValueError, OSError)):
                    d.verify_pair(folder, ENV)

    def test_wms_allowlist_only(self):
        raw = parse(dump(record(0, host.OLD), record(1, host.NOTICE)))
        witness = {**raw, "diagnostic_only": True}
        self.assertEqual(d.wms_receipt(witness), witness)
        for k,v in (("raw_window","private"),("old_has_surface",False),("old_above_notice",False),
                    ("old_visible",1),("old_destroying",True),("diagnostic_only",False),("status","PASS")):
            with self.assertRaises(ValueError):
                d.wms_receipt(dict(witness, **{k:v}))

    def test_receipt_requires_exact_red_junit_trace_and_preflight(self):
        subject = d.context(ENV, EVENT)
        witness = {**parse(dump(record(0, host.OLD), record(1, host.NOTICE))), "diagnostic_only": True}
        trace = ("HIWEAR_DIAGNOSTIC_ONLY schema=1 tag=square-100\n"
                 "123 tap-notice-attachment owner-timeout samples=3 decor=0 foreign=0 mismatch=0 hidden=0 changed=0 root=0 legacy=0 registry=3 exact=0\n"
                 "124 tap-notice-attachment first-failure AssertionError\n"
                 "125 tap-notice-attachment manual-registry attempts=3 accepted=0 failed=3\n"
                 "126 tap-notice-attachment manual-last-rejection return root-or-focus\n"
                 "127 tap-notice-attachment manual-root-focus first=1,1,true,true,false second=1,1,true,true,false\n"
                 "128 tap-notice-attachment manual-return-identity account-above\n"
                 "129 tap-notice-attachment manual-return-probe local=true refreshed=false registryOverlap=true registryRemainder=false retiredLifecycle=true retiredDetached=true retiredTokenNull=true\n")
        preflight={"schema":1,"preflight_only":True,"device_checks":"NOT_RUN","merge_authorized":False,
                   "retries":[],"serial":"emulator-5554","expected_api":"30","observed_api":"30",
                   "expected_abi":"x86","observed_abi":"x86","preflight_attempt":"1",
                   "preflight":"READY_FOR_FENCE","category":"NONE","phase":"complete","rc":0,
                   "sha":SHA,"run":ENV["GITHUB_RUN_ID"],"run_attempt":"1"}
        status={"commit":SHA,"device_id":"round-watch","api":"30","strict_skip_contract":True,
                "counts_known":True,"result":"FAIL","device":{"wm_size":"Physical size: 384x384",
                "wm_density":"Physical density: 320"},"tests":1,"failures":1,"errors":0,"skipped":0,
                "instrumentation_exit":0,"hiwear_ime_host_exit":0,"evidence_valid":True,"screenshots":["fixture.png"]}
        cls,method=d.TARGET_METHOD.split("#")
        with tempfile.TemporaryDirectory() as tmp:
            report=Path(tmp)
            path=report/"hiwear-account-diagnostics"/"hiwear-account-square-100-diagnostics.txt"
            path.parent.mkdir()
            path.write_text(trace)
            exit_path=report/"exit.json"
            exit_path.write_text(json.dumps({"fence_exit":0,"runner_exit":1}))
            pf=report/"emulator-preflight-emulator-5554-attempt1.json"
            pf.write_text(json.dumps(preflight))
            (report/"status.json").write_text(json.dumps(status))
            (report/"hiwear-return-wms.json").write_text(json.dumps(witness))
            junit=report/"TEST-ui-smoke.xml"
            xml=f'<testsuite tests="1" failures="1"><testcase classname="{cls}" name="{method}"><failure>PRIVATE</failure></testcase></testsuite>'
            junit.write_text(xml)
            with patch.object(d,"context",lambda *_:subject),patch.object(d,"verify_pair",lambda *_:subject):
                rec=d.collect(ENV,report,exit_path)
                self.assertTrue(rec["exact_original_red_reproduced"])
                self.assertEqual(rec["wms"],witness)
                self.assertNotIn("PRIVATE",json.dumps(rec))
                self.assertFalse(rec["merge_authorized"])
                self.assertEqual(rec["pr_only_external_mp4"],"NOT_RUN")
                path.write_text(trace.replace("account-above","other-layout"))
                self.assertEqual(d.collect(ENV,report,exit_path)["wms"],{"status":"UNKNOWN"})
                path.write_text(trace)
                junit.write_text(xml.replace(method,"unrelated"))
                self.assertEqual(d.collect(ENV,report,exit_path)["wms"],{"status":"UNKNOWN"})
                junit.write_text(xml)
                pf.write_text(json.dumps(dict(preflight,retries=[{"attempt":1}])))
                self.assertEqual(d.collect(ENV,report,exit_path)["wms"],{"status":"UNKNOWN"})

    def test_missing_subject_is_unverified_and_no_raw(self):
        subject = d.context(ENV, EVENT)
        with patch.object(d, "context", lambda *_: subject), patch.object(d, "verify_pair", side_effect=ValueError("private")):
            result = d.collect(ENV)
        self.assertEqual(result["wms"], {"status":"UNKNOWN"})
        self.assertFalse(result["merge_authorized"])
        self.assertEqual(result["pr_only_external_mp4"],"NOT_RUN")
        self.assertNotIn("private", json.dumps(result))


if __name__ == "__main__":
    unittest.main()
