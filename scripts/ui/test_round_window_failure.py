import unittest
from unittest.mock import patch
import standard_failure_summary as s
from test_standard_failure_summary import row, suite

ENTRY = (s.BASE + "ui.OfflineFeedPlaybackDeviceTest", "cacheFeedRetriesSameFileWithoutNetworkAndReleasesOnPause")
SORT = (s.BASE + "ui.UiSmokeTest", "playerMoreSortViaActualSettingsAndDrag")
FRAME = " at " + s.BASE + "ui."
HEADER = "java.lang.AssertionError: "
NOTE = "\tSuppressed: java.lang.IllegalStateException: WINDOW_EVIDENCE post-failure "
PATH = ("entry check=2 path=192,53,193,357 owner=17,1,3,true,true,0,0,384,384,17,app,true,true "
        "other=19,3,4,false,false,0,349,384,384,19,systemui,true,false png=false")
DECOR = "true,false,false,true,true,true,true,384,384,384,384,true,0,0,384,384,0,0,384,384"


def site(source, statement):
    raw = (s.SOURCE / "com/RobinNotBad/BiliClient/ui" / (source + ".java")).read_text(encoding="utf-8")
    matches = [i for i, line in enumerate(raw.splitlines(), 1) if line.strip() == statement]
    if len(matches) != 1:
        raise AssertionError("real failure site must be unique")
    return matches[0]


ENTRY_SITE = site("OfflineFeedDeviceEvidence",
                  'assertFalse("actual round entry path overlaps a higher/ambiguous window",Rect.intersects(path,bounds));')
SORT_SITE = site("PlayerMoreSortTouch",
                 'AssertionError failure = new AssertionError(missing.getMessage()+" "+detail,missing);')
CASES = [
    (ENTRY, "actual round entry path overlaps a higher/ambiguous window",
     f"OfflineFeedDeviceEvidence$RoundEntryWindows.requirePath(OfflineFeedDeviceEvidence.java:{ENTRY_SITE})", PATH),
    (SORT, "known previous sort Activity/window did not fully retire old=173",
     f"PlayerMoreSortTouch.awaitSortRetired(PlayerMoreSortTouch.java:{SORT_SITE})",
     "sort old=173 prior=none sameClass=true current=" + DECOR + " active=174,app,true,false png=false"),
]


class WindowFailure(unittest.TestCase):
    def test_only_bound_primary_failures_emit_bounded_observations(self):
        selected = s.selected_methods(ENTRY[0]+","+SORT[0])
        for key, reason, frame, fields in CASES:
            primary = HEADER + reason + "\n" + FRAME + frame + "\n"
            note = NOTE + fields + "\n"
            trace = primary + note
            output = s.failure_ids(suite([row(*key, "failure", trace)], failures=1), selected)
            self.assertEqual(len(output), 1)
            self.assertIn("kind=FAIL", output[0])
            self.assertTrue(output[0].endswith("WINDOW_EVIDENCE post-failure " + fields))
            for bad in (trace + note, trace[:-1], trace.replace(".ui.", ".other."),
                        trace.replace(",app,", ",SECRET,"), primary + "Caused by: other\n" + note,
                        primary + note.rstrip() + " SECRET\n", trace.replace("384", "999999"),
                        trace.replace("AssertionError", "Exception"),
                        trace.replace(" post-failure ", " "),
                        trace.replace(f".java:{ENTRY_SITE if key == ENTRY else SORT_SITE})", ".java:1)"),
                        trace.replace(f".java:{ENTRY_SITE if key == ENTRY else SORT_SITE})", ".java:99999)"),
                        trace.replace("png=false", "png=true")):
                self.assertFalse(s.window_observation(key, bad))
                rejected = s.failure_ids(suite([row(*key, "failure", bad)], failures=1), selected)
                self.assertEqual(len(rejected), 1)
                self.assertIn("kind=FAIL", rejected[0])
                self.assertNotIn("WINDOW_EVIDENCE", rejected[0])
            self.assertFalse(s.window_observation(SORT if key == ENTRY else ENTRY, trace))

    def test_unknown_or_changing_window_reports_metadata_only(self):
        key, reason, frame, fields = CASES[0]
        primary = HEADER + reason + "\n" + FRAME + frame + "\n"
        for group in ("unknown", "other", "android", "systemui", "app"):
            metadata = fields.replace("19,systemui,true,false", "20," + group + ",false,false")
            trace = primary + NOTE + metadata + "\n"
            self.assertTrue(s.window_observation(key, trace).endswith("png=false"))
            self.assertFalse(s.window_observation(key, trace.replace("png=false", "png=true")))
        self.assertFalse(s.window_observation(key, primary.replace(reason, reason + " SECRET")
                                              + NOTE + fields + "\n"))
        with patch.object(s, "bounded", return_value=None):
            self.assertFalse(s.window_observation(key, primary + NOTE + fields + "\n"))
        with patch.object(s, "bounded", side_effect=OSError("unavailable")):
            self.assertFalse(s.window_observation(key, primary + NOTE + fields + "\n"))

    def test_device_helper_has_no_capture_or_foreign_text_path(self):
        # Privacy invariant specific to the new post-failure helper. This is a
        # source check, not a claim of executing its Android failure path.
        helper = (s.SOURCE / "com/RobinNotBad/BiliClient/ui/RoundWindowFailure.java").read_text(encoding="utf-8")
        for forbidden in ("takeScreenshot", "Bitmap", "PixelCopy", "PlayerMoreSortTouch.save",
                          "getText(", "getContentDescription(", "getViewIdResourceName("):
            self.assertNotIn(forbidden, helper)
        self.assertEqual(helper.count('png=false"'), 2)
