import io, unittest, struct, hashlib, zipfile, tempfile
from pathlib import Path
from measure_mcu_apks import metrics, compare, LICENSE
license_bytes = (Path(__file__).parent / "fixtures/material-color-utilities.txt").read_bytes()

class SizeChecks(unittest.TestCase):
    def mk(self, tmp, name, methods=2, lic=None, abi="armeabi-v7a", bad=False):
        f = Path(tmp)/name
        with zipfile.ZipFile(f, "w", compression=zipfile.ZIP_DEFLATED) as z:
            d=bytearray(112+8*methods); d[:8]=b"dex\n035\x00"; struct.pack_into("<III", d,32,len(d),112,0x12345678)
            struct.pack_into("<II",d,88,methods,120 if bad else 112)
            z.writestr("classes.dex",d); z.writestr("lib/"+abi+"/libmock.so", b"x")
            if lic: z.writestr(LICENSE,lic)
        return f
    def test_deltas(self):
        with tempfile.TemporaryDirectory() as t:
            a=metrics(self.mk(t,"a.apk")); b=metrics(self.mk(t,"b.apk",methods=5,lic=license_bytes))
            d=compare(a,b)["delta"]
            self.assertEqual((d["method_refs"],d["dex_bytes"],d["license_bytes"]), (3,24,len(license_bytes)))
    def test_bad_license_and_abi(self):
        with tempfile.TemporaryDirectory() as t:
            a=metrics(self.mk(t,"a.apk"))
            for kw in ({"lic":b"wrong"},{"lic":None},{"lic":license_bytes,"abi":"x86"}):
                with self.assertRaises(ValueError): compare(a,metrics(self.mk(t,"b.apk",**kw)))
    def test_reject_bad_table(self):
        with tempfile.TemporaryDirectory() as t:
            with self.assertRaises(ValueError): metrics(self.mk(t,"a.apk",bad=True))

if __name__ == '__main__':
    unittest.main()
