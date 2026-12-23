"""Run explicitly (requires Pillow); all data here is synthetic, not an app screenshot."""
import hashlib
import importlib.util
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from types import SimpleNamespace
from unittest import mock

from PIL import Image, ImageDraw

SCRIPT = Path(__file__).with_name("visual-contract.py")
module = importlib.util.spec_from_file_location("visual_contract", SCRIPT)
vc = importlib.util.module_from_spec(module)
module.loader.exec_module(vc)


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def suite(cases, *, n=2, errors=0, failures=0, skipped=0):
    return (f'<testsuite tests="{n}" errors="{errors}" failures="{failures}" skipped="{skipped}">' +
            cases + '</testsuite>')


def put(path, obj):
    path.write_text(json.dumps(obj), encoding="utf-8")


class ContractTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.base, self.candidate = self.root / "base", self.root / "candidate"
        d = {"profile":"test-watch", "api":30, "abi":"x86", "shape":"native-round", "width":80,
             "height":80, "dpi":160, "ui_scale":150, "font_scale":100, "locale":"zh-CN",
             "system_image":"synthetic-v1", "fixture":"fixture-v1"}
        self.contract = {"schema":1, "baseline":None, "device":d, "pages":{}}
        self.args = SimpleNamespace(contract=self.root/"contract.json", baseline=self.base,
                                    candidate=self.candidate, head="b"*40, run="456", attempt=1,
                                    job="891", sample="round-morning", receipt_sha256=None, mode="required")
        for folder, sha, run in [(self.base, "a"*40, "123"), (self.candidate, "b"*40, "456")]:
            folder.mkdir()
            captures = {}
            for i, name in enumerate(["reply", "other"]):
                img = Image.new("RGB", (80,80), (11+i,2,3))
                ImageDraw.Draw(img).rectangle((9,21,15,29), fill=(200,100,30))
                filename = folder/(name+".png")
                img.save(filename)
                captures[name] = hashlib.sha256(filename.read_bytes()).hexdigest()
                self.contract["pages"][name] = {"sha256":captures[name], "test":"Fixture#"+name,
                    "tolerance":2, "max_changed":100, "masks":[{"rect":[0,0,8,4],"reason":"clock"}],
                    "controls":{"action":{"rect":[8,20,18,31],"max_changed":3}}}
            xml = folder/"results.xml"
            xml.write_text(suite('<testcase classname="Fixture" name="reply"/>'
                                 '<testcase classname="Fixture" name="other"/>'))
            origin = {"run":run,"sha":sha,"attempt":1,"job":"891" if folder==self.candidate else "831",
                      "sample":"round-morning"}
            put(folder/"evidence.json", dict(origin,schema=1,device=d,captures=captures,junit_sha256=digest(xml)))
            receipt = digest(folder/"evidence.json")
            if folder == self.candidate:
                self.args.receipt_sha256 = receipt
            else:
                self.contract["baseline"] = dict(origin,receipt_sha256=receipt)
        put(self.args.contract, self.contract)

    def mutate(self, fn, folder=None):
        folder = folder or self.candidate
        path = folder/"evidence.json"
        obj = json.loads(path.read_text())
        fn(obj)
        put(path,obj)
        if folder == self.candidate:
            self.args.receipt_sha256 = digest(path)
        else:
            self.contract["baseline"]["receipt_sha256"] = digest(path)
            put(self.args.contract,self.contract)

    def rehash(self, name="reply", folder=None):
        folder = folder or self.candidate
        digest = hashlib.sha256((folder/(name+".png")).read_bytes()).hexdigest()
        self.mutate(lambda e:e["captures"].update({name:digest}), folder)

    def paint(self, rect, colour):
        path = self.candidate/"reply.png"
        with Image.open(path) as im:
            img = im.convert("RGB")
        ImageDraw.Draw(img).rectangle(rect, fill=colour)
        img.save(path)
        self.rehash()

    def expect(self, status, gate="FAIL"):
        result = vc.run(self.args)
        self.assertEqual((result["status"], result["gate"]), (status, gate), result)
        return result

    def test_exact_and_explicit_mask_match(self):
        self.expect("MATCH","PASS")
        self.paint((0,0,7,3),(255,255,255))
        self.expect("MATCH","PASS")

    def test_missing_control_fails_even_when_within_frame_budget(self):
        self.paint((9,21,15,29),(11,2,3))
        r = self.expect("DIFFERENT")
        self.assertEqual(r["pages"]["reply"]["controls"]["action"],63)

    def test_single_channel_changed_even_if_luminance_nearly_identical(self):
        self.paint((9,21,15,29),(200,100,33))
        self.expect("DIFFERENT")

    def test_mask_cannot_cover_control(self):
        self.contract["pages"]["reply"]["masks"][0]["rect"]=[7,19,9,21]
        put(self.args.contract,self.contract)
        self.expect("INVALID_EVIDENCE")

    def test_missing_file_and_unlisted_required_page(self):
        self.mutate(lambda e:e["captures"].pop("reply"))
        self.expect("INVALID_EVIDENCE")
        self.rehash()
        (self.candidate/"reply.png").unlink()
        self.expect("INVALID_EVIDENCE")

    def test_duplicate_image_different_encoding_rejected(self):
        with Image.open(self.candidate/"other.png") as im:
            im.save(self.candidate/"reply.png", compress_level=0)
        self.rehash()
        self.expect("INVALID_EVIDENCE")

    def test_stale_or_substituted_img(self):
        self.paint((11,25,11,25),(22,33,44))
        self.mutate(lambda e:e["captures"].update(reply=self.contract["pages"]["reply"]["sha256"]))
        self.expect("INVALID_EVIDENCE")

    def test_reviewed_digest_pinned_even_if_baseline_receipt_changed(self):
        p = self.base/"reply.png"
        with Image.open(p) as im:
            img = im.copy()
        img.putpixel((0,0),(22,33,44))
        img.save(p)
        self.rehash(folder=self.base)
        self.expect("INVALID_EVIDENCE")

    def test_reject_corrupt_or_wrong_dimensions(self):
        p = self.candidate/"reply.png"
        Image.new("RGB",(70,70)).save(p)
        self.rehash()
        self.expect("INCOMPARABLE")
        p.write_bytes((self.base/"reply.png").read_bytes()[:40])
        self.rehash()
        self.expect("INVALID_EVIDENCE")

    def test_wrong_device_or_source_run(self):
        for key,value in [("shape","forced-round"),("abi","armeabi-v7a"),("dpi",320),("ui_scale",100)]:
            old = self.contract["device"][key]
            self.mutate(lambda e:e["device"].update({key:value}))
            self.expect("INCOMPARABLE")
            self.mutate(lambda e:e["device"].update({key:old}))
        self.args.head = "f"*40
        self.expect("INCOMPARABLE")
        self.args.head = "b"*40
        self.args.run = "123"
        self.expect("INCOMPARABLE")

    def test_duplicate_json_receipt(self):
        receipt = self.candidate/"evidence.json"
        receipt.write_text('{"schema":1,"schema":1}')
        self.args.receipt_sha256 = digest(receipt)
        self.assertIn("duplicate JSON key", self.expect("INVALID_EVIDENCE")["reason"])

    def xml(self, data, repin=True):
        path = self.candidate/"results.xml"
        path.write_text(data)
        if repin:
            self.mutate(lambda e:e.update(junit_sha256=digest(path)))

    def test_skipped_failed_missing_junit(self):
        for test, count, status in [('<skipped/>', {"skipped":1}, "SKIPPED"),
                                    ('<failure/>', {"failures":1}, "TEST_FAILED"),
                                    ('<error/>', {"errors":1}, "TEST_FAILED")]:
            self.xml(suite('<testcase classname="Fixture" name="reply">'+test+'</testcase>',n=1,**count))
            self.expect(status)
        self.xml(suite('<testcase classname="Fixture" name="unrelated"/>',n=1))
        self.expect("NOT_EXECUTED")
        self.xml(suite('',n=0))
        self.expect("NOT_EXECUTED")
        self.xml(suite('<testcase classname="Fixture" name="reply"/>'*2))
        self.expect("INVALID_EVIDENCE")

    def test_failed_or_unknown_case_status_never_passes(self):
        for value, status in [("failed","TEST_FAILED"),("notexecuted","SKIPPED"),("notrun","SKIPPED"),
                              ("pending","NOT_EXECUTED")]:
            self.xml(suite('<testcase classname="Fixture" name="reply" status="'+value+'"/>',n=1))
            self.expect(status)
        self.xml(suite('<testcase classname="Fixture" name="reply" result="failed"/>',n=1))
        self.expect("INVALID_EVIDENCE")

    def test_android_emitter_shape_and_counters(self):
        s = suite('<properties><property name="device.sdk" value="30"/></properties>'
                  '<testcase classname="Fixture" name="reply" time="0.1"/>'
                  '<testcase classname="Fixture" name="other"/>')
        self.xml('<testsuites>'+s+'</testsuites>')
        self.expect("MATCH","PASS")

    def test_suite_setup_error_and_stale_or_broken_aggregates(self):
        rows = '<testcase classname="Fixture" name="reply"/><testcase classname="Fixture" name="other"/>'
        for xml in [suite('<error message="setup"/>'+rows),suite(rows, errors=1),suite(rows, n=3),
                    '<testsuite>'+rows+'</testsuite>', '<testsuites errors="1">'+suite(rows)+'</testsuites>',
                    suite(rows).replace('<testsuite ','<testsuite status="failed" '),
                    suite(rows).replace('name="other"/>','name="other"><unknown/></testcase>')]:
            self.xml(xml)
            self.expect("INVALID_EVIDENCE")

    def test_stale_xml_or_receipt_and_wrong_attempt_job_sample(self):
        self.xml(suite('<testcase classname="Fixture" name="reply"/>'
                       '<testcase classname="Fixture" name="other" time="1"/>'), repin=False)
        self.expect("INVALID_EVIDENCE")
        self.mutate(lambda e:e.update(junit_sha256=digest(self.candidate/"results.xml")))
        for key, wrong in [("attempt",2),("job","832"),("sample","other-sample")]:
            old = getattr(self.args,key)
            setattr(self.args,key,wrong)
            self.expect("INCOMPARABLE")
            setattr(self.args,key,old)
        self.args.receipt_sha256="3"*64
        self.expect("INVALID_EVIDENCE")

    def test_symlinked_evidence_and_ancestors_fail(self):
        p = self.root/"aliased"
        p.symlink_to(self.candidate, target_is_directory=True)
        self.args.candidate=p
        self.expect("INVALID_EVIDENCE")
        self.args.candidate=self.candidate
        xml=self.candidate/"results.xml"
        xml.unlink()
        xml.symlink_to(self.base/"results.xml")
        self.expect("INVALID_EVIDENCE")

    def test_missing_dependency(self):
        with mock.patch.dict(sys.modules,{"PIL":None}):
            self.expect("NOT_EXECUTED")

    def test_non_approved_or_missing_baseline_never_passes(self):
        self.args.baseline=None
        self.expect("NO_BASELINE")
        self.args.mode="report"
        self.expect("NO_BASELINE","NOT_REQUIRED")
        self.args.mode="required"
        self.args.baseline=self.base
        self.contract["baseline"]=None
        for spec in self.contract["pages"].values():
            spec["sha256"] = None
        put(self.args.contract,self.contract)
        self.expect("NO_BASELINE")

    def test_cli_status_not_silent(self):
        cmd=[sys.executable,str(SCRIPT),"--contract",str(self.args.contract),"--candidate",
             str(self.candidate),"--head",self.args.head,"--run",self.args.run,"--attempt","1",
             "--job",self.args.job,"--sample",self.args.sample,"--receipt-sha256",self.args.receipt_sha256]
        for mode,code,gate in [("report",0,"NOT_REQUIRED"),("required",1,"FAIL")]:
            p=subprocess.run(cmd+["--mode",mode],capture_output=True,text=True,check=False)
            self.assertEqual((p.returncode,json.loads(p.stdout)["gate"]),(code,gate))


if __name__ == "__main__":
    unittest.main()
