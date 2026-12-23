import json, os, io, struct, tempfile, unittest, zipfile
from unittest.mock import patch
from pathlib import Path
import measure_guard as g


class ProbeGuard(unittest.TestCase):
    def test_empty_pins_refused(self):
        with patch.dict(os.environ, {"EXPECT_BASE":"UNSET", "EXPECT_HEAD":"a"*40, "EXPECT_MERGE":"f"*40}):
            with self.assertRaises(ValueError):
                g.pins()

    def test_remote_requires_current_pr_and_ancestry(self):
        b, h, m, p = [c*40 for c in "abcd"]
        data = {"pulls/211":{"merged":True,"base":{"ref":"main"},"merge_commit_sha":p},
                "pulls/222":{"state":"open","base":{"ref":"main","sha":b},
                             "head":{"repo":{"full_name":g.REPO},"sha":h},"merge_commit_sha":m},
                f"compare/{p}...{b}":{"status":"ahead"}, "git/ref/heads/main":{"object":{"sha":b}}}
        with patch.dict(os.environ, {"EXPECT_BASE":b, "EXPECT_HEAD":h, "EXPECT_MERGE":m, "GITHUB_REPOSITORY":g.REPO}), \
                patch.object(g,"out",side_effect=lambda *args:json.dumps(data[args[-1].split(g.REPO+"/",1)[1]])):
            g.remote()
            data["git/ref/heads/main"]["object"]["sha"] = h
            with self.assertRaises(ValueError):
                g.remote()
            data["git/ref/heads/main"]["object"]["sha"] = b
            data[f"compare/{p}...{b}"]["status"]="diverged"
            with self.assertRaises(ValueError):
                g.remote()

    def test_signed_or_corrupt_negative(self):
        with tempfile.TemporaryDirectory() as td:
            path=Path(td)/"x.apk"
            def make(signature=None):
                with zipfile.ZipFile(path,"w",compression=zipfile.ZIP_STORED) as z:
                    z.writestr("AndroidManifest.xml",b"fake")
                    z.writestr("lib/armeabi-v7a/a.so",b"x")
                    if signature:
                        z.writestr(signature,b"s")
            make()
            self.assertIn("lib/armeabi-v7a/a.so",g.apk_aux(path))
            for signature in ("META-INF/CERT.RSA","META-INF/DEMO.SF","META-INF/SIG-ALT"):
                make(signature)
                with self.assertRaises(ValueError): g.apk_aux(path)
            # Insert an APK signing block before the central directory and move the EOCD offset.
            make()
            data=path.read_bytes()
            with zipfile.ZipFile(path) as z: pos=z.start_dir
            block=struct.pack("<QQ",24,24) + b"APK Sig Block 42"
            data=bytearray(data[:pos] + block + data[pos:])
            eocd=data.rindex(b"PK\x05\x06"); struct.pack_into("<I",data,eocd+16,pos+len(block))
            path.write_bytes(data)
            with self.assertRaisesRegex(ValueError,"signing block"): g.apk_aux(path)
