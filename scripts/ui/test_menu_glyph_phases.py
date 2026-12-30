"""Exercise the actual EXIT trap without a device or a real adb."""
import os
from pathlib import Path
import subprocess
import tempfile
import unittest

SCRIPT = Path(__file__).with_name("run-menu-glyph-fixture.sh")
PKG = "com.RobinNotBad.BiliClient.re.test"
FAKE = r'''#!/bin/bash
set -eu
case "$*" in
    get-serialno) echo emulator-5554; exit ;;
    "shell getprop "*) echo 1; exit ;;
    "shell pm clear "*) stage=clear ;;
    "push "*) stage=push-prefs ;;
    "shell run-as "*" test -f "*) echo probe >> "$PROBES"; exit 77 ;;
    "shell run-as "*) stage=install-prefs ;;
    "shell input "*) stage=wake ;;
    "shell wm "*) stage=unlock ;;
    "shell am instrument "*) stage=instrument ;;
    *TEST-ui-smoke.xml) stage=read-xml ;;
    *files/menu-glyphs/*) stage=copy-shot ;;
    *) exit 98 ;;
esac
if [[ "$stage" == "$FAIL" ]]; then exit "$CODE"; fi
case "$stage" in
    clear) echo Success ;;
    instrument) printf 'INSTRUMENTATION_STATUS_CODE: 1\nINSTRUMENTATION_STATUS_CODE: 0\nOK (1 test)\nINSTRUMENTATION_CODE: -1\n' ;;
    read-xml)
        if [[ "$FAIL" == verify ]]; then echo '<testsuites/>'; exit; fi
        echo '<testsuites><testsuite tests="1" failures="0" errors="0" skipped="0"><testcase classname="com.RobinNotBad.BiliClient.ui.MenuMediaGlyphDeviceTest" name="menuMediaGlyphsAreDistinctAndNavigate" time="1"/></testsuite></testsuites>' ;;
    copy-shot) printf '\x89PNG\r\n\x1a\nIEND\xaeB`\x82' ;;
esac
'''


class MenuGlyphPhases(unittest.TestCase):
    def exercise(self, failure, code=255, shape="0"):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root/"prefs.xml").write_text("fixture")
            adb = root/"adb"
            adb.write_text(FAKE)
            adb.chmod(0o700)
            probes = root/"probes"
            env = dict(os.environ, GITHUB_ACTIONS="true", RUNNER_ENVIRONMENT="github-hosted",
                       PATH=tmp+os.pathsep+os.environ["PATH"], FAIL=failure, CODE=str(code), PROBES=str(probes))
            run = subprocess.run(["bash", SCRIPT, PKG, PKG+".test", tmp, shape],
                                 env=env, capture_output=True, text=True, timeout=10)
            markers = [s for s in run.stderr.splitlines() if s.startswith("MENU_GLYPH_FAILURE")]
            if not failure:
                self.assertEqual(run.returncode, 0, run.stderr)
                self.assertEqual(markers, [])
                self.assertFalse(probes.exists())
                self.assertEqual(len(list((root/"menu-glyphs").glob("*.png"))), 4)
            else:
                # pipefail returns the last failed command (grep or PNG validator).
                expected = 1 if failure in ("clear", "verify", "copy-shot") else code
                self.assertEqual(run.returncode, expected, run.stderr)
                self.assertEqual(markers, [f"MENU_GLYPH_FAILURE phase={failure} rc={expected}"])
                self.assertEqual(probes.read_text().splitlines(), ["probe"]*5)

    def test_exit_preserves_original_failure_before_all_cleanup_probes(self):
        for stage in ("clear", "push-prefs", "install-prefs", "wake", "unlock",
                      "instrument", "read-xml", "verify", "copy-shot"):
            with self.subTest(stage=stage):
                self.exercise(stage)
        self.exercise("instrument", 124)

    def test_success_does_not_emit_failure_or_probe(self):
        for shape in ("0", "1"):
            self.exercise("", shape=shape)
