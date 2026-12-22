"""Validate decoded fixture pixels (not the filter expression or container metadata)."""
import subprocess
import sys

# Includes all rapid-queue inputs (0.6, 2.2, 3.2, 6.0s). Use frame centres away
# from transition boundaries as well, with the same RGB thresholds as PixelProbe.
MARKERS = [(0.6, "red"), (2.2, "red"), (3.25, "blue"), (5.5, "blue"),
           (6.0, "green"), (7.0, "green"), (8.0, "yellow"), (11.0, "yellow")]


def check(video):
    for sec, expected in MARKERS:
        # Seek after input: fragmented synthetic MP4 may not expose a fast-seek index.
        rgb = subprocess.check_output(["ffmpeg", "-nostdin", "-loglevel", "error",
            "-i", str(video), "-ss", str(sec), "-frames:v", "1", "-vf",
            "format=rgb24,crop=1:1:iw/2:ih/2", "-f", "rawvideo", "-threads", "1", "-"])
        if len(rgb) != 3:
            raise ValueError(f"{sec}s: no RGB centre pixel")
        high, low = tuple(v > 155 for v in rgb), tuple(v < 100 for v in rgb)
        colors = {"red": high[0] and low[1] and low[2], "green": low[0] and high[1] and low[2],
                  "blue": low[0] and low[1] and high[2], "yellow": high[0] and high[1] and low[2]}
        if not colors[expected]:
            raise ValueError(f"{sec}s: expected {expected}, decoded {list(rgb)}")
    return len(MARKERS)


if __name__ == "__main__":
    print(f"PASS: {check(sys.argv[1])} decoded centre samples")
