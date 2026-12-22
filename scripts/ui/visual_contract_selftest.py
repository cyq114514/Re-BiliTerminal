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
        self.contract = {"schema":1, "baseline_sha":"a"*40, "baseline_run":"123", "device":d, "pages":{}}
        self.args = SimpleNamespace(contract=self.root/"contract.json", baseline=self.base,
                                    candidate=self.candidate, head="b"*40, run="456", mode="required")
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
            put(folder/"evidence.json", {"schema":1,"run":run,"sha":sha,"device":d,"captures":captures})
            (folder/"results.xml").write_text('<testsuite><testcase classname="Fixture" name="reply"/>'
                                             '<testcase classname="Fixture" name="other"/></testsuite>')
        put(self.args.contract, self.contract)

    def mutate(self, fn, folder=None):
        folder = folder or self.candidate
        path = folder/"evidence.json"
        obj = json.loads(path.read_text())
        fn(obj)
        put(path,obj)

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
        (self.candidate/"evidence.json").write_text('{"schema":1,"schema":1}')
        self.expect("INVALID_EVIDENCE")

    def test_skipped_failed_missing_junit(self):
        xml = self.candidate/"results.xml"
        for testcase, status in [('<testcase classname="Fixture" name="reply"><skipped/></testcase>',"SKIPPED"),
                                 ('<testcase classname="Fixture" name="reply" status="notrun"/>',"SKIPPED"),
                                 ('<testcase classname="Fixture" name="reply"><failure/></testcase>',"TEST_FAILED"),
                                 ('<testcase classname="Fixture" name="unrelated"/>',"NOT_EXECUTED"),
                                 ('',"NOT_EXECUTED")]:
            xml.write_text("<testsuite>"+testcase+"</testsuite>")
            self.expect(status)
        xml.write_text('<testsuite><testcase classname="Fixture" name="reply"/>'
                       '<testcase classname="Fixture" name="reply"/></testsuite>')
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
        self.contract.update(baseline_run=None, baseline_sha=None)
        for spec in self.contract["pages"].values():
            spec["sha256"] = None
        put(self.args.contract,self.contract)
        self.expect("NO_BASELINE")

    def test_cli_status_not_silent(self):
        cmd=[sys.executable,str(SCRIPT),"--contract",str(self.args.contract),"--candidate",
             str(self.candidate),"--head",self.args.head,"--run",self.args.run]
        for mode,code,gate in [("report",0,"NOT_REQUIRED"),("required",1,"FAIL")]:
            p=subprocess.run(cmd+["--mode",mode],capture_output=True,text=True,check=False)
            self.assertEqual((p.returncode,json.loads(p.stdout)["gate"]),(code,gate))


if __name__ == "__main__":
    unittest.main()
