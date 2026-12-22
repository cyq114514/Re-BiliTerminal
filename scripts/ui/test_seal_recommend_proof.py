"""Synthetic host tests only. These fixtures are not Android captures."""
import hashlib
import importlib.util
import json
from pathlib import Path
import struct
import tempfile
import unittest
import zlib

spec = importlib.util.spec_from_file_location("seal_rec",Path(__file__).with_name("seal-recommend-proof.py"))
m = importlib.util.module_from_spec(spec)
spec.loader.exec_module(m)


class SealTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        def chunk(tag, value):
            body = tag + value
            return struct.pack(">I",len(value))+body+struct.pack(">I",zlib.crc32(body))
        self.png = b"\x89PNG\r\n\x1a\n"+chunk(b"IHDR",struct.pack(">2I5B",240,240,8,2,0,0,0))+chunk(
            b"IDAT",zlib.compress(bytes((240*3+1)*240)))+chunk(b"IEND",b"")
        (self.root/"grid.png").write_bytes(self.png)
        self.c,self.n=m.CASE.split("#")
        self.xml=(f'<testsuite tests="1" failures="0" errors="0" skipped="0"><testcase '
                  f'classname="{self.c}" name="{self.n}"/></testsuite>')
        (self.root/"results.xml").write_text(self.xml)
        d=dict(api=19,abi="x86",profile="offline-test",shape="square",width=240,height=240,dpi=160,
               ui_scale=180,font_scale=100,locale="en_US",system_image="synthetic",fixture="recommend-grid-two-offline-v1")
        (self.root/"device.json").write_text(json.dumps(d))

    def seal(self):
        return m.seal(self.root,"a"*40,"1234",2,"987",19,"square")

    def test_binds_observed_inputs_and_rejects_stale_receipt(self):
        digest=self.seal()
        data=(self.root/"evidence.json").read_bytes()
        self.assertEqual(hashlib.sha256(data).hexdigest(),digest)
        v=json.loads(data)
        self.assertEqual((v["attempt"],v["job"],v["captures"]["grid"],v["junit_sha256"]),
                         (2,"987",hashlib.sha256(self.png).hexdigest(),hashlib.sha256(self.xml.encode()).hexdigest()))
        with self.assertRaises(ValueError): self.seal()

    def test_wrong_case_cannot_substitute(self):
        (self.root/"results.xml").write_text(self.xml.replace(self.n,"other"))
        with self.assertRaises(ValueError): self.seal()

    def test_unexecuted_is_not_green(self):
        (self.root/"results.xml").write_text(self.xml.replace("/>",' status="notexecuted"/>'))
        with self.assertRaises(m.v.Issue): self.seal()

    def test_truncated_frame(self):
        (self.root/"grid.png").write_bytes(self.png[:-2])
        with self.assertRaises(ValueError): self.seal()

    def test_wrong_device(self):
        (self.root/"device.json").write_text((self.root/"device.json").read_text().replace("square","forced-round"))
        with self.assertRaises(ValueError): self.seal()

    def test_missing_xml(self):
        (self.root/"results.xml").unlink()
        with self.assertRaises(ValueError): self.seal()


if __name__ == "__main__":
    unittest.main()
