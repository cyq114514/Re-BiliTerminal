"""Actual parser positives/negatives; synthetic DEX tables are not device evidence."""
import hashlib
from pathlib import Path
import struct
import tempfile
import unittest
import zipfile
import zlib
from hiwear_primary_dex import PROVIDER, FRAMEWORK_PROVIDER, apk_witness, verify

def dex(names):
    strings=sorted({FRAMEWORK_PROVIDER,*names})
    ns=nt=len(strings);nc=len(names)
    so=112;to=so+4*ns;co=to+4*nt;start=co+32*nc
    data=bytearray(start);data[:8]=b"dex\n035\0"
    for off,val in ((36,112),(40,0x12345678),(0x38,ns),(0x3c,so),(0x40,nt),(0x44,to),(0x60,nc),(0x64,co)):
        struct.pack_into("<I",data,off,val)
    for i,s in enumerate(strings):
        struct.pack_into("<I",data,so+4*i,len(data));data+=bytes([len(s)])+s+b"\0"
        struct.pack_into("<I",data,to+4*i,i)
    for j,name in enumerate(names):
        struct.pack_into("<III",data,co+32*j,strings.index(name),1,strings.index(FRAMEWORK_PROVIDER))
    struct.pack_into("<I",data,32,len(data));data[12:32]=hashlib.sha1(data[32:]).digest()
    struct.pack_into("<I",data,8,zlib.adler32(data[12:])&0xffffffff)
    return bytes(data)

class PrimaryDexTests(unittest.TestCase):
    def apk(self,folder,items):
        p=Path(folder)/"test.apk"
        with zipfile.ZipFile(p,"w") as z:
            for n,b in items:z.writestr(n,b)
        return p
    def test_exact_primary_actual_class_def(self):
        with tempfile.TemporaryDirectory() as t:
            p=self.apk(t,[("classes.dex",dex([PROVIDER])),("classes2.dex",dex([b"Lsome/Other;"]))])
            witness=apk_witness(p);verify(witness)
            self.assertEqual(witness["fixture_defs"][0]["dex"],"classes.dex")
            self.assertEqual(witness["apk_sha256"],hashlib.sha256(p.read_bytes()).hexdigest())

    def test_secondary_missing_duplicate_nested_and_corrupt_rejected(self):
        other=b"Lsome/Other;";nested=PROVIDER[:-1]+b"$Nested;"
        fixtures=[
            [("classes.dex",dex([other])),("classes2.dex",dex([PROVIDER]))],
            [("classes.dex",dex([other]))],
            [("classes.dex",dex([PROVIDER])),("classes2.dex",dex([PROVIDER]))],
            [("classes.dex",dex([PROVIDER])),("classes2.dex",dex([nested]))],
            [("classes.dex",dex([PROVIDER])[:-1]+b"X")],
        ]
        for items in fixtures:
            with self.subTest(items=[v[0] for v in items]),tempfile.TemporaryDirectory() as t:
                with self.assertRaises(ValueError):verify(apk_witness(self.apk(t,items)))

    def test_only_legacy_androidtest_dex_component_configured(self):
        root=Path(__file__).resolve().parents[2]
        text=(root/"app/build.gradle").read_text()
        block=text[text.index("// API19 launches the separate androidTest-only"):text.index("// Robolectric 默认")]
        self.assertIn("if (project.hasProperty('kitkatWatchUiTest'))",block)
        self.assertIn("def legacyTest = variant.androidTest",block)
        self.assertIn("legacyTest.dexing.multiDexKeepProguard.set",block)
        self.assertNotIn("variant.dexing",block)
        source=(root/"app/src/androidTest/java/com/RobinNotBad/BiliClient/hiwear/HiwearFixtureDocuments.java").read_text()
        self.assertTrue(all(v.startswith(("android.","java.")) for v in __import__("re").findall(r"^import ([^;]+);",source,__import__("re").M)))
