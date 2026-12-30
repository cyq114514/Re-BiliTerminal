"""Diagnostic-specific identity controls. The real guest still uses the original method contract and IME fences."""
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from contracts import hiwear_round_diagnostic as d
from contracts import standard
import hiwear_fixture_ime_host as ime
from test_hiwear_fixture_ime_host import Guest

class OneRound(unittest.TestCase):
    def setUp(self):
        temp=tempfile.TemporaryDirectory();self.addCleanup(temp.cleanup)
        self.event=Path(temp.name)/"event.json"
        self.sha="b"*40;self.source="a"*40
        self.env={**d.ENV,**d.DEVICE,"ANDROID_SERIAL":"emulator-5554","HIWEAR_IME_PIN":"emulator-5554",
                  "GITHUB_RUN_ID":"123","GITHUB_SHA":self.sha,"GITHUB_WORKFLOW_SHA":self.sha,
                  "HIWEAR_DIAG_SOURCE":self.source,"GITHUB_EVENT_PATH":str(self.event)}
        self.payload={"repository":{"full_name":d.REPO},"created":True,"forced":False,"deleted":False,
                      "head_commit":{"id":self.sha},"ref":d.REF,"before":"0"*40,"after":self.sha}
        self.event.write_text(json.dumps(self.payload))
        self.answers={("rev-parse","HEAD"):self.sha,("show","-s","--format=%P","HEAD"):self.source,
          ("show","-s","--format=%P","HEAD^"):d.CLEANUP,
          ("show","-s","--format=%P %T",d.CLEANUP):d.PROBE+" "+d.CLEANUP_TREE,
          ("show","-s","--format=%P %T",d.PROBE):d.BASE+" "+d.PROBE_TREE,
          ("diff","--name-only","HEAD^","HEAD"):d.FILE,
          ("diff","--name-only",d.CLEANUP,self.source):"\n".join(d.IDENTITY_FILES)}

    def test_scope_and_subject(self):
        with patch.object(d,"git",side_effect=lambda *args:self.answers[args]):
            self.assertTrue(d.subject(self.env))
            for key in (*d.ENV,*d.DEVICE,"ANDROID_SERIAL","GITHUB_WORKFLOW_SHA","GITHUB_RUN_ID","GITHUB_SHA",
                        "HIWEAR_DIAG_SOURCE","GITHUB_EVENT_PATH","UI_ACCEPTANCE_RUN"):
                with self.subTest(key=key):
                    self.assertFalse(d.subject(dict(self.env,**{key:"wrong"})))
            for key,bad in (("created",False),("deleted",True),("forced",True),("ref","refs/heads/main"),
                            ("head_commit",None),("before",self.sha),("after",self.source),
                            ("repository",{"full_name":"other/repo"})):
                self.event.write_text(json.dumps(dict(self.payload,**{key:bad})))
                self.assertFalse(d.subject(self.env))
            self.event.write_text(json.dumps(self.payload))
            for key,val in list(self.answers.items()):
                self.answers[key]=val+"x"
                self.assertFalse(d.subject(self.env))
                self.answers[key]=val

    def test_measured_native_round_and_same_policy(self):
        from test_standard_method_contracts import device,ENV
        watch=device("round-watch")
        # Both direct script and package imports resolve to the same checker implementation.
        with patch.object(standard,"diagnostic_subject",return_value=True), patch.object(ime,"diagnostic_subject",return_value=True):
            self.assertEqual(standard.select(watch,self.env),standard.select(watch,ENV))
            with self.assertRaises(ValueError): standard.select(device("square-watch"),self.env)
            with self.assertRaises(ValueError): standard.select(dict(watch,sdk="21"),self.env)
            with self.assertRaises(ValueError): standard.materialize(watch,self.env,True,self.event)
            def guest(*args):
                if args==("get-serialno",):return "emulator-5554"
                if args==("emu","avd","name"):return "round-watch\nOK"
                return Guest()(*args)
            with patch.dict("os.environ",self.env,clear=True):
                self.assertEqual(ime.guest(guest)["workflow"],d.WF)
                with self.assertRaises(Exception): ime.guest(lambda *args:"emulator-5556")
        with patch.object(standard,"diagnostic_subject",return_value=False):
            with self.assertRaises(ValueError): standard.select(watch,self.env)
