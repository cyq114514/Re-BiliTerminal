import unittest
import standard_failure_summary as s
from test_standard_failure_summary import row, suite

ENTRY = (s.BASE + "ui.OfflineFeedPlaybackDeviceTest", "cacheFeedRetriesSameFileWithoutNetworkAndReleasesOnPause")
SORT = (s.BASE + "ui.UiSmokeTest", "playerMoreSortViaActualSettingsAndDrag")
FRAME = " at " + s.BASE + "ui."
HEADER = "java.lang.AssertionError: "
NOTE = "\tSuppressed: java.lang.IllegalStateException: WINDOW_EVIDENCE "
PATH = ("entry check=2 path=192,53,193,357 owner=17,1,3,true,true,0,0,384,384,17,app,true,true "
        "other=19,3,4,false,false,0,349,384,384,19,systemui,true,false png=true")
DECOR = "true,false,false,true,true,true,true,384,384,384,384,true,0,0,384,384,0,0,384,384"
CASES = [
    (ENTRY, "actual round entry path overlaps a higher/ambiguous window",
     "OfflineFeedDeviceEvidence$RoundEntryWindows.requirePath(OfflineFeedDeviceEvidence.java:223)", PATH),
    (SORT, "known previous sort Activity/window did not fully retire old=173",
     "PlayerMoreSortTouch.awaitSortRetired(PlayerMoreSortTouch.java:775)",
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
            self.assertTrue(output[0].endswith("WINDOW_EVIDENCE " + fields))
            for bad in (trace + note, trace[:-1], trace.replace(".ui.", ".other."),
                        trace.replace(",app,", ",SECRET,"), primary + "Caused by: other\n" + note,
                        primary + note.rstrip() + " SECRET\n", trace.replace("384", "999999"),
                        trace.replace("AssertionError", "Exception")):
                self.assertFalse(s.window_observation(key, bad))
            self.assertFalse(s.window_observation(SORT if key == ENTRY else ENTRY, trace))
