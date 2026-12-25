"""Host-only tests of the real DASH failure branch; no device or compositor PASS."""
import base64
import os
from pathlib import Path
import struct
import subprocess
import tempfile
import unittest
import zlib

SCRIPTS = Path(__file__).resolve().parent
RUNNER = (SCRIPTS / "run-device.sh").read_text()
START = RUNNER.index('    if [[ "$lane_failed" != 0 ]]; then')
END = RUNNER.index("\n    fi\ndone", START) + len("\n    fi")
FAILURE_BRANCH = RUNNER[START:END]


def fixture_png(width=320, height=640):
    def chunk(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data))
    header = struct.pack(">IIBBBBB", width, height, 8, 0, 0, 0, 0)
    # Synthetic host image purely for testing transport/CRC/geometry. Never a device proof.
    pixels = (b"\0" * (width + 1)) * height
    return b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", header) + chunk(b"IDAT", zlib.compress(pixels)) + chunk(b"IEND", b"")


class FailureEvidence(unittest.TestCase):
    def run_failure(self, image, saved="true", api="19", acore=False):
        with tempfile.TemporaryDirectory() as directory:
            d = Path(directory)
            adb = d / "adb"
            # Replace all guest commands in the extracted actual shell failure
            # branch and its real scoped observation helper. No actual adb.
            adb.write_text('''#!/usr/bin/env python3
import os,sys
a=sys.argv[1:]
if a == ["shell","run-as","com.RobinNotBad.BiliClient.re.test","cat","files/dash-settings-failure.png.b64"]:
    print(os.environ["TEST_FRAME_B64"]);sys.exit(0)
if a == ["shell","dumpsys window windows; echo REBILI_EXIT=$?"]:
    if os.environ["TEST_ACORE"]=="true":
        print("mCurrentFocus=Window{1234 u0 Application Error: android.process.acore}")
    else:
        print("mCurrentFocus=null")
    print("REBILI_EXIT=0");sys.exit(0)
if a == ["shell","logcat -d -v brief -s AndroidRuntime:E '*:S'; echo REBILI_EXIT=$?"]:
    print("REBILI_EXIT=0");sys.exit(0)
raise SystemExit(4)
''')
            adb.chmod(0o755)
            raw = d / "default.txt"
            first = "FAIL: java.lang.AssertionError: original focus failure | DASH_SETTINGS_FAILURE_FRAME saved=" + saved + " rootPkg=unknown\n"
            raw.write_text(first)
            (d / "native-geometry-boot.txt").write_text("Physical size: 320x640\nPhysical density: 160\n")
            env = dict(os.environ, PATH=str(d) + os.pathsep + os.environ["PATH"],
                       TEST_FRAME_B64=base64.b64encode(image).decode("ascii"), TEST_ACORE=str(acore).lower(),
                       lane_failed="1", evidence=str(raw), dp="com.RobinNotBad.BiliClient.re.test",
                       out=str(d), lane="default", api=api, script=str(SCRIPTS))
            ran = subprocess.run(["bash", "-c", "set -euo pipefail\n" + FAILURE_BRANCH], env=env,
                                 capture_output=True, text=True, timeout=15)
            self.assertEqual(ran.returncode, 1)  # diagnostics never turn a failed lane green
            self.assertEqual(raw.read_text(), first)  # retain the original failing assertion
            self.assertFalse((d / "kitkat-geometry-core-end.json").exists())
            self.assertFalse((d / "kitkat-os-core-end.json").exists())
            if api == "19":
                self.assertTrue((d / "kitkat-os-core-failure.json").is_file())
                self.assertEqual((d / "kitkat-os-failed.txt").exists(), acore)
            frame = d / "default-settings-failure.png"
            return frame.read_bytes() if frame.exists() else None

    def test_exact_original_valid_png_preserved_and_red_on_both_geometry_paths(self):
        source = fixture_png()
        self.assertEqual(self.run_failure(source, acore=True), source)
        self.assertEqual(self.run_failure(source, api="21"), source)

    def test_invalid_or_unclaimed_frame_cannot_be_exported(self):
        source = fixture_png()
        self.assertIsNone(self.run_failure(source, saved="false"))
        self.assertIsNone(self.run_failure(source[:-12]))  # no end
        corrupted = bytearray(source); corrupted[40] ^= 1
        self.assertIsNone(self.run_failure(bytes(corrupted)))  # original header/trailer, bad chunk
        self.assertIsNone(self.run_failure(fixture_png(240, 240)))  # wrong physical guest
        self.assertIsNone(self.run_failure(fixture_png(240, 240), api="21"))

if __name__ == "__main__":
    unittest.main()
