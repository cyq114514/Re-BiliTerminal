"""Optional failure evidence copy is not authorization for a successful device run."""
import base64
import struct
import subprocess
import tempfile
import unittest
import zlib
from pathlib import Path


class HiwearFailureTransportTest(unittest.TestCase):
    def test_copy_keeps_failed_status_and_only_fixed_original_artifacts(self):
        root=Path(__file__).resolve().parents[2]
        source=(root/"scripts/legacy-resources/device.sh").read_text()
        # Run the actual extraction/decoder (mock adb only). Old ADB can exit 0 with
        # an error string, so a correct marker and explicit file witness are required.
        body=source[source.index("copy_menu_shot() {"):source.index("# Actual API28 test-only key refresh diagnostics")]
        def chunk(tag,part):
            return struct.pack(">I",len(part))+tag+part+struct.pack(">I",zlib.crc32(tag+part))
        png=b"\x89PNG\r\n\x1a\n"+chunk(b"IHDR",struct.pack(">IIBBBBB",240,240,8,2,0,0,0))+chunk(b"IDAT",zlib.compress((b"\0"+b"\1\2\3"*240)*240))+chunk(b"IEND",b"")
        with tempfile.TemporaryDirectory() as td:
            temp=Path(td);(temp/"legacy-evidence").mkdir();(temp/"scripts").symlink_to(root/"scripts",target_is_directory=True)
            local=temp/"files/hiwear-account";local.mkdir(parents=True)
            genuine=("HIWEAR_DIAGNOSTIC_ONLY schema=1 tag=square-100\n"
                     "123 shot-remember first-failure AssertionError\n"
                     "123 shot-remember contract-line 54321\nSECRET fixture data\n")
            (local/"hiwear-account-square-100-diagnostics.txt").write_text(genuine)
            (local/"hiwear-account-round-100-diagnostics.txt").write_text("untrusted remote error despite successful exit\n")
            for shot in ("square-100-first-failure","square-100-remember-first","stranger","square-100-history"):
                (local/("hiwear-account-"+shot+".png.b64")).write_bytes(b"invalid" if shot.endswith("history") else base64.b64encode(png))
            manual=temp/"files/hiwear-manual";manual.mkdir()
            marker="HIWEAR_MARKER_DIAGNOSTIC_ONLY schema=1 tag=round-180 stage=loaded\nrender score\n"
            (manual/"hiwear-round-180-loaded-marker-diagnostics.txt").write_text(marker)
            (manual/"hiwear-round-180-loaded-first-failure.png.b64").write_bytes(base64.b64encode(png))
            (manual/"hiwear-round-180-bottom-marker-diagnostics.txt").write_text("invalid marker")
            command=r"""
set -Eeuo pipefail
app=synthetic
timeout(){ shift; "$@"; }
adb(){
  if [[ $1 == shell && $2 == run-as && $4 == cat ]]; then
      if [[ -f $5 ]]; then cat "$5"; else echo "file not found"; fi
  elif [[ $1 == shell && $# == 2 ]]; then
      local f
      f=$(printf '%s' "$2" | sed -n 's/.*\[ -f "\([^"]*\)" \].*/\1/p')
      if [[ -f "$f" ]]; then echo LEGACY_EVIDENCE_PRESENT; fi
  else return 2; fi
}
BODY
# Mirrors the real EXIT cleanup call and retains the original first error.
onexit(){ local rc=$?; trap - EXIT; copy_hiwear_marker_failure || :; copy_hiwear_failure || :; exit "$rc"; }
trap onexit EXIT
exit 23
""".replace("BODY",body)
            r=subprocess.run(["bash","-c",command],cwd=temp,capture_output=True,text=True,timeout=30)
            self.assertEqual(r.returncode,23,r.stderr)
            self.assertIn("HiWear diagnostic square-100 phase=shot-remember exception=AssertionError",r.stderr)
            self.assertNotIn("SECRET",r.stderr)
            self.assertNotIn("54321",r.stderr)  # unbound sidecar frame never becomes a source line
            out=temp/"legacy-evidence"
            self.assertEqual((out/"hiwear-account-square-100-first-failure.png").read_bytes(),png)
            self.assertEqual((out/"hiwear-account-square-100-remember-first.png").read_bytes(),png)
            self.assertEqual((out/"hiwear-account-diagnostics/hiwear-account-square-100-diagnostics.txt").read_text(),genuine)
            self.assertFalse((out/"hiwear-account-square-100-history.png").exists())
            self.assertFalse((out/"hiwear-account-stranger.png").exists())
            self.assertFalse((out/"hiwear-account-diagnostics/hiwear-account-round-100-diagnostics.txt").exists())
            self.assertFalse((out/"hiwear-account-square-100.txt").exists())
            self.assertEqual((out/"hiwear-round-180-loaded-marker-diagnostics.txt").read_text(),marker)
            self.assertEqual((out/"hiwear-round-180-loaded-first-failure.png").read_bytes(),png)
            self.assertFalse((out/"hiwear-round-180-bottom-marker-diagnostics.txt").exists())
            self.assertFalse((out/"hiwear-round-180-loaded.png").exists())

class MenuTransportTest(unittest.TestCase):
    def test_lollipop_menu_non_pty_single_read_no_repair(self):
        root=Path(__file__).resolve().parents[2]
        source=(root/"scripts/legacy-resources/device.sh").read_text()
        body=source[source.index("copy_menu_shot() {"):source.index("# Old ADB can return zero")]
        def chunk(t,b):
            return struct.pack(">I",len(b))+t+b+struct.pack(">I",zlib.crc32(t+b))
        png=b"\x89PNG\r\n\x1a\n"+chunk(b"IHDR",struct.pack(">IIBBBBB",1,1,8,2,0,0,0))+chunk(b"IDAT",zlib.compress(bytes(4)))+chunk(b"IEND",b"")
        for api,directory,mode,data,ok in [(21,"menu-glyphs","exec-out",base64.b64encode(png),True),
                (21,"menu-glyphs","exec-out",base64.b64encode(png)[:-1],False),
                (21,"menu-glyphs","exec-out",base64.b64encode(png[:-6]+bytes(6)),False),
                (19,"menu-glyphs","shell",base64.b64encode(png),True),
                (21,"hiwear-account","shell",base64.b64encode(png),True)]:
            with tempfile.TemporaryDirectory() as d:
                path=Path(d)
                (path/"legacy-evidence").mkdir()
                (path/"scripts").symlink_to(root/"scripts",target_is_directory=True)
                (path/"data").write_bytes(data)
                cmd='''set -Eeuo pipefail
app=synthetic
API=$1
timeout(){ shift; "$@"; }
adb(){ echo "$*" >>calls; cat data; }
'''+body+'\ncopy_menu_shot frame.png "$2"'
                r=subprocess.run(["bash","-c",cmd,"test",str(api),directory],cwd=d,capture_output=True,timeout=10)
                self.assertEqual((path/"calls").read_text().splitlines(),[f"{mode} run-as synthetic cat files/{directory}/frame.png.b64"])
                self.assertEqual(r.returncode==0,ok)
                out=path/"legacy-evidence/frame.png"
                self.assertEqual(out.read_bytes() if out.exists() else None,png if ok else None)

    def test_exact_menu_digest_binding(self):
        import hashlib
        from evidence import verify_menu_images
        with tempfile.TemporaryDirectory() as d:
            p=Path(d)
            receipts=[]
            for shape in ("square","round"):
                for variant in ("","-2col-short_video","-2col-follow_videos","-2col-movie"):
                    name=f"menu-media-{shape}{variant}-180.png"
                    data=name.encode()
                    (p/name).write_bytes(data)
                    receipts.append(f"INSTRUMENTATION_STATUS: stream=MENU_PNG {name} {hashlib.sha256(data).hexdigest()}\n\nINSTRUMENTATION_STATUS_CODE: 0\n")
            terminal="INSTRUMENTATION_RESULT: stream=PASS menu glyphs SDK 21\n"
            raw=p/"menu-glyphs-180.txt"
            good="".join(receipts)+terminal
            raw.write_text(good)
            verify_menu_images(p)
            raw.write_bytes(good.replace("\n","\r\n").encode())
            verify_menu_images(p)
            for invalid in (good.replace("MENU_PNG","MENU_\rPNG"),good[:-1],good.replace("\n","\r"),good.replace("\n","\v"),good+receipts[0],good.replace(receipts[0],receipts[1]),good.replace(receipts[0],""),good.replace("CODE: 0","CODE: 1")):
                raw.write_text(invalid)
                with self.assertRaises(ValueError):verify_menu_images(p)
            raw.write_text(good)
            (p/name).write_bytes(b"changed")
            with self.assertRaises(ValueError):verify_menu_images(p)
