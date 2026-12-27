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
