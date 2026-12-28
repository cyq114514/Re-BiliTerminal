"""Host-only negative controls for a failing API19 cache-header observation."""
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

import verify_short_hidden_receipts as h

GUARD = 'assertTrue("cache header never exposes a clickable 刷视频 card focus=" + entryState[0]'
WRAPPER = "run(inst, round, true);"
RUNNER = 'OfflineFeedPlaybackDeviceTest.run(this, "round".equals(offlineFeedShape));'
NOTE = "    Suppressed: java.lang.IllegalStateException: "
META = ("OFFLINE_ENTRY_FOCUS_EVIDENCE post-failure sdk=19 shape=square last=false,true,true,true "
        "owner=false,false,false,unknown decor=true,true,false,true,240,240,true,0,0,240,240,0,0,240,240 "
        "activeRoot=12,android,true,0,0,240,240 png=false")


def real_site(source, statement):
    rows = (h._JAVA_UI / (source + ".java")).read_text(encoding="utf-8").splitlines()
    matches = [i for i, line in enumerate(rows, 1) if line.strip() == statement]
    if len(matches) != 1:
        raise AssertionError("checked-in source must have unique failure site")
    return matches[0]


ENTRY_SITE = real_site("OfflineFeedPlaybackDeviceTest", GUARD)
WRAPPER_SITE = real_site("OfflineFeedPlaybackDeviceTest", WRAPPER)
RUNNER_SITE = real_site("KitkatWatchUiDeviceTest", RUNNER)
ENTRY_FRAME = f"  at {h._CLASS_UI}OfflineFeedPlaybackDeviceTest.run(OfflineFeedPlaybackDeviceTest.java:{ENTRY_SITE})"
WRAPPER_FRAME = f"  at {h._CLASS_UI}OfflineFeedPlaybackDeviceTest.run(OfflineFeedPlaybackDeviceTest.java:{WRAPPER_SITE})"
RUNNER_FRAME = f"  at {h._CLASS_UI}KitkatWatchUiDeviceTest.onStart(KitkatWatchUiDeviceTest.java:{RUNNER_SITE})"
TRACE = (h._FOCUS_HEADER + "false present=true visible=true clickable=true\n"
         + "  at org.junit.Assert.assertTrue(Assert.java:42)\n"
         + ENTRY_FRAME + "\n" + WRAPPER_FRAME + "\n" + RUNNER_FRAME + "\n"
         + NOTE + META + "\nINSTRUMENTATION_CODE: 0\n")


class LegacyEntryFocusFailureTest(unittest.TestCase):
    def test_only_bound_fixture_metadata_is_formatted_and_failure_persists(self):
        self.assertEqual(h.legacy_entry_focus_observation(TRACE, "square", "19"), META)
        for status in ("unknown", "none", "stale", "12,other,true,0,0,240,240",
                       "12,launcher,false,0,0,240,240", "12,app,true,0,0,240,240"):
            partial = META.replace("12,android,true,0,0,240,240", status)
            self.assertEqual(h.legacy_entry_focus_observation(TRACE.replace(META, partial), "square", "19"), partial)
        for shape, api in (("round", "19"), ("square", "21"), ("square", None), ("SECRET", "19")):
            self.assertFalse(h.legacy_entry_focus_observation(TRACE, shape, api))
        bad = (
            TRACE.replace("png=false", "png=true"),
            TRACE.replace("sdk=19", "sdk=21"),
            TRACE.replace("shape=square", "shape=round"),
            TRACE.replace("last=false", "last=true"),
            TRACE.replace("focus=false", "focus=false SECRET"),
            TRACE.replace("12,android", "12,SECRET"),
            TRACE.replace("owner=false,false,false,unknown", "owner=false,false,false,true"),
            TRACE.replace(ENTRY_FRAME, ENTRY_FRAME.replace(f":{ENTRY_SITE})", ":1)")),
            TRACE.replace(RUNNER_FRAME, RUNNER_FRAME.replace(f":{RUNNER_SITE})", ":99999)")),
            TRACE.replace(WRAPPER_FRAME+"\n", ""),
            TRACE.replace(ENTRY_FRAME+"\n"+WRAPPER_FRAME, WRAPPER_FRAME+"\n"+ENTRY_FRAME),
            TRACE.replace(NOTE, "  Caused by: "),
            TRACE.replace("INSTRUMENTATION_CODE: 0", "INSTRUMENTATION_CODE: -1"),
            TRACE + "INSTRUMENTATION_CODE: 0\n",
            TRACE.replace(META, META + " SECRET"),
            TRACE.replace("owner=false,false,false,unknown", "owner=unknown"),
            "OFFLINE_ENTRY_TOUCH synthetic\n" + TRACE,
            "INSTRUMENTATION_FAILED: synthetic\n" + TRACE,
            TRACE.replace(NOTE + META + "\n", NOTE + META + "\n" + NOTE + META + "\n"),
            TRACE.replace(NOTE + META + "\n", ""),
        )
        for trace in bad:
            self.assertFalse(h.legacy_entry_focus_observation(trace, "square", "19"))
        with patch.object(h, "_focus_site", return_value=None):
            self.assertFalse(h.legacy_entry_focus_observation(TRACE, "square", "19"))

        # Actual verifier entrypoint: even accepted diagnostic metadata leaves
        # the original failed gate red; rejected metadata cannot leak markers.
        with tempfile.TemporaryDirectory() as directory:
            transcript = Path(directory) / "short-result-offline-square"
            for trace, good in ((TRACE, True), (bad[0], False), (bad[8], False)):
                transcript.write_text(trace, encoding="utf-8")
                result = subprocess.run([sys.executable, "-B", h.__file__, str(transcript)],
                                        env={**os.environ, "TEST_API": "19"},
                                        capture_output=True, text=True)
                self.assertEqual(result.returncode, 1)
                self.assertIn("Hidden-control receipt verification failed:", result.stderr)
                self.assertEqual("OFFLINE_ENTRY_FOCUS_EVIDENCE" in result.stderr, good)
                self.assertEqual(META in result.stderr, good)
                self.assertNotIn("SECRET", result.stderr)
            transcript.write_text(TRACE, encoding="utf-8")
            self.assertFalse(h.legacy_entry_focus_file(transcript, "21"))
            self.assertFalse(h.legacy_entry_focus_file(Path(directory) / "other-square", "19"))

    def test_new_android_helper_never_captures_or_reads_window_content(self):
        helper = (h._JAVA_UI / "LegacyEntryFocusFailure.java").read_text(encoding="utf-8")
        for forbidden in ("takeScreenshot", "Bitmap", "PixelCopy", "getText(",
                          "getContentDescription(", "getWindows(", "sendPointerSync", "injectInputEvent"):
            self.assertNotIn(forbidden, helper)
        self.assertEqual(helper.count('png=false"'), 1)
