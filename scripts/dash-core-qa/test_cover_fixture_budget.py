"""Real offline old-media negative and new-media duration/PCM positive.
Run with FFmpeg/ffprobe, just as the existing device fixture preparation does.
This is a media-budget test, not an Android playback/owner reproduction.
"""
from pathlib import Path
import subprocess
import tempfile
import unittest

DIR = Path(__file__).resolve().parent


def run(*args, **kwargs):
    return subprocess.run([str(a) for a in args], check=True, capture_output=True, **kwargs)


def pcm_at(media, seconds):
    return run("ffmpeg", "-nostdin", "-v", "error", "-ss", seconds, "-i", media,
               "-map", "0:a:0", "-t", "0.25", "-f", "s16le", "-acodec", "pcm_s16le",
               "-ac", "1", "-ar", "48000", "-").stdout


class CoverMotionFixtureBudgetTest(unittest.TestCase):
    def test_old_real_media_is_exhausted_inside_allowed_window_new_is_not(self):
        with tempfile.TemporaryDirectory() as work:
            root = Path(work)
            # Use the exact existing source generator and AU remux path.
            run("bash", DIR / "fixture.sh", root / "media")
            au, old, new = (root / n for n in ("au.m4a", "old.m4a", "new.m4a"))
            run("ffmpeg", "-nostdin", "-loglevel", "error", "-i", root / "media/audio.mp4",
                "-map", "0:a:0", "-c", "copy", "-movflags", "+faststart", au)
            # Original implementation: eight copies, only about 96s of audio.
            run("ffmpeg", "-nostdin", "-loglevel", "error", "-stream_loop", "7", "-i", au,
                "-map", "0:a:0", "-c", "copy", "-movflags", "+faststart", old)
            helper = DIR / "cover-motion-fixture.sh"
            rejected = subprocess.run(["bash", str(helper), "--check", str(old)],
                                      capture_output=True)
            self.assertNotEqual(rejected.returncode, 0)
            self.assertIn(b"insufficient or invalid audio duration", rejected.stderr)
            # 120s is within the existing 190.5s sum of explicit successful-path
            # wait windows, before the extra device sync/startup reserve.
            # Decode real PCM at that point: the old fixture has no audio left.
            self.assertEqual(len(pcm_at(old, "120")), 0)
            built = run("bash", helper, au, new)
            self.assertIn(b"minimumMs=240000 explicitWaitBudgetMs=190500", built.stdout)
            self.assertEqual(len(pcm_at(new, "120")), 24000)
            self.assertEqual(len(pcm_at(new, "240")), 24000)
            self.assertIn(b"minimumMs=240000", run("bash", helper, "--check", new).stdout)
            # The existing device gate runs the same validated helper, not a
            # separate host-only generator or a changed playback assertion.
            self.assertIn('bash "$script/cover-motion-fixture.sh" "$priv/au.m4a" "$priv/au-cover-motion.m4a"',
                          (DIR / "run-device.sh").read_text())


if __name__ == "__main__":
    unittest.main()
