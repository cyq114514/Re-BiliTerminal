"""Red-only console diagnostics must not replace existing AU acceptance."""
import importlib.util
from pathlib import Path
import unittest

DIR = Path(__file__).resolve().parent
JAVA = (DIR.parent.parent / "app/src/androidTest/java/com/RobinNotBad/BiliClient"
        / "activity/music/AudioGainDeviceChecks.java")
spec = importlib.util.spec_from_file_location("cover_evidence", DIR / "cover-lifecycle-evidence.py")
evidence = importlib.util.module_from_spec(spec)
spec.loader.exec_module(evidence)


def brief(message, pid=123):
    return f"I/AU-QA   ( {pid}): {message}\n"


def clean(message):
    return f"COVER_DIAG 12-25 05:00:01.000 {message}\n"


def state(stage, mono=120, actual=10, position=94000):
    return (f"AU_COVER_TRANSITION stage={stage} mono={mono} service=7 expected=10"
            f" native={actual} song=4 expectedSong=4 queue=2 index=0 generation=8"
            f" position={position} duration=96256 remaining={96256-position}"
            " servicePlaying=true nativePlaying=true readable=true")


def fixture(states, events=(), *, pid=123, complete=True):
    return ([brief("COVER_FIXTURE_BEGIN mono=100")]
            + [brief(s, pid) for s in states]
            + [brief("COVER_FIXTURE_END mono=200"),
               clean("COVER_FIXTURE_BEGIN mono=100")]
            + [clean(event) for event in events]
            + [clean("COVER_FIXTURE_END mono=200"),
               f"COVER_DIAG summary begin=1 end=1 malformed=0 complete={str(complete).lower()}\n"])


class CoverTransitionFailureTest(unittest.TestCase):
    def summarize(self, rows):
        return "\n".join(evidence.transition_failure_summary(rows))

    def test_real_owner_replacement_sample_and_completion_sequence(self):
        rows = fixture([state("round-closed"), state("square-start", 130, 11, 50)],
                       ["event=completion", "event=track item=coverFixture index=0 size=1",
                        "event=prepared duration=96256 local=true"])
        report = self.summarize(rows)
        self.assertIn("ownerScope=complete eventScope=complete", report)
        self.assertIn("stage=round-closed mono=120 service=7 expected=10 native=10", report)
        self.assertIn("stage=square-start mono=130 service=7 expected=10 native=11", report)
        self.assertIn("position=50 duration=96256 remaining=96206", report)
        self.assertIn("completionObserved=1 ignoredObserved=0 postCompletionTrackObserved=1", report)
        self.assertIn("legalCompletion=unknown", report)
        self.assertIn("stage=square-opened state=unknown", report)

    def test_ignored_completion_never_claims_a_legal_restart(self):
        report = self.summarize(fixture([state("round-closed")], [
            "event=completion", "event=completionIgnored position=1000 duration=96000",
            "event=track item=coverFixture index=0 size=1"]))
        self.assertIn("completionObserved=1 ignoredObserved=1 postCompletionTrackObserved=0", report)
        self.assertIn("legalCompletion=unknown", report)

    def test_missing_unavailable_duplicate_and_out_of_range_states(self):
        report = self.summarize(fixture([
            state("round-closing"), state("round-closed"), state("round-closed"),
            "AU_COVER_TRANSITION stage=square-opened unavailable=true",
            state("square-start", 999)]))
        for stage in ("round-closed", "square-opened", "square-start", "square-after-refresh"):
            self.assertIn(f"stage={stage} state=unknown", report)

    def test_scope_or_malformed_data_is_unknown_and_never_echoed(self):
        private = "private-title-or-path"
        for rows in (
            fixture([state("round-closed") + " secret=" + private]),
            fixture([state("round-closed")], pid=456),
            [brief("COVER_FIXTURE_BEGIN mono=100"), brief(state("round-closed"))],
            fixture([state("square-start"), state("round-closed")]),
            fixture([state("round-closed")]) + [brief(state("square-start"))],
        ):
            with self.subTest(rows=len(rows)):
                report = self.summarize(rows)
                self.assertNotIn(private, report)
                self.assertIn("ownerScope=unknown eventScope=unknown", report)
                self.assertIn("completion=unknown", report)
                self.assertNotIn("native=10", report)

    def test_incomplete_events_and_misplaced_event_do_not_become_completion(self):
        for rows in (
            fixture([state("round-closed")], ["event=completion"], complete=False),
            fixture([state("round-closed")]) + [clean("event=completion")],
            fixture([state("round-closed")], ["event=completion"] * 25),
        ):
            report = self.summarize(rows)
            self.assertIn("completion=unknown", report)
            self.assertNotIn("postCompletionTrackObserved=", report)

    def test_clean_projection_uses_only_allowlisted_event_fields(self):
        private = "local-personal-title /private/path"
        # The old strict parser ignores the new distinct marker, and emits only
        # scoped numeric categories, never the original audio-diag strings.
        def row(tag, message):
            return f"12-25 05:00:01.000 123 456 I {tag}: {message}\n"
        result, ok = evidence.extract([
            row("AU-QA", "COVER_FIXTURE_BEGIN mono=100"),
            row("AU-QA", state("round-closed")),
            row("audio-diag", f"playCurrent: {private} aid=12 cid=34 index=0/1"),
            row("AU-QA", "COVER_FIXTURE_END mono=200"),
        ])
        self.assertTrue(ok)
        self.assertNotIn(private, "\n".join(result))
        self.assertNotIn("AU_COVER_TRANSITION", "\n".join(result))
        self.assertIn("event=track item=other index=0 size=1", "\n".join(result))
        report = self.summarize(fixture([state("round-closed")], [
            "event=completion", f"event=track item={private} index=0 size=1"]))
        self.assertNotIn(private, report)
        self.assertIn("completion=unknown", report)

    def test_source_keeps_original_owner_assertion_and_red_path(self):
        java = JAVA.read_text()
        current = java.index("IjkMediaPlayer current=coverNative();", java.index(
            "private static long coverNativeClock"))
        receipt = java.index("coverTransitionReceipt(expected,expectedItem,transitionStage,current,true)", current)
        guard = java.index('require(current==expected&&expected!=null,"actual native audio owner changed:', receipt)
        self.assertLess(current, receipt)
        self.assertLess(receipt, guard)
        self.assertIn('coverNativeClock(inst,expected,true,"square motion start",expectedItem,"square-start")', java)
        self.assertIn('require(after>before+150,"square view transition did not preserve native clock")', java)
        script = (DIR / "run-device.sh").read_text()
        fail = script.index("au_failed=1", script.index('|| [[ $(grep -Fxc "$marker"'))
        projection = script.index("--transition-failure", fail)
        self.assertLess(fail, projection)
        self.assertNotIn("AU_COVER_FAILURE", (DIR / "kitkat-shards.py").read_text())


if __name__ == "__main__":
    unittest.main()
