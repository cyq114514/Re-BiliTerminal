#!/usr/bin/env bash
# Synthetic, copyright-free fixtures; included in the test APK only.
set -euo pipefail
cd "$(dirname "$0")/.."
assets=app/src/androidTest/assets/classic-fixture
mkdir -p "$assets"
ffmpeg -hide_banner -loglevel error -nostdin -y \
  -f lavfi -i 'color=c=red:s=1920x1080:r=10:d=60' \
  -f lavfi -i 'color=c=lime:s=1920x1080:r=10:d=24' \
  -f lavfi -i 'sine=frequency=440:sample_rate=44100:duration=84' \
  -filter_complex '[0:v][1:v]concat=n=2:v=1:a=0,format=yuv420p[v]' \
  -map '[v]' -map 2:a -c:v libx264 -threads 2 -preset veryfast -tune zerolatency \
  -profile:v baseline -level 4.0 -g 20 -keyint_min 20 -sc_threshold 0 -crf 33 \
  -c:a aac -b:a 64k -movflags +faststart "$assets/combined.mp4"
for track in video audio; do
    if test "$track" = video; then select=v; else select=a; fi
    ffmpeg -hide_banner -loglevel error -nostdin -y -i "$assets/combined.mp4" \
      -map "0:$select:0" -c copy -movflags +dash+frag_keyframe+empty_moov+global_sidx \
      -frag_duration 2000000 -f mp4 "$assets/$track.m4s"
done
python3 - "$assets" <<'PY'
import json, pathlib, subprocess as sp, sys
root = pathlib.Path(sys.argv[1])
def probe(f):
    return json.loads(sp.check_output(["ffprobe", "-v", "error", "-show_streams", "-of", "json",
                                      str(root/f)]))["streams"]
def fingerprint(f, track):
    return sp.check_output(["ffmpeg", "-hide_banner", "-loglevel", "error", "-nostdin",
        "-i", str(root/f), "-map", "0:"+track+":0", "-c", "copy", "-f", "hash", "-hash", "sha256", "-"])
combined = probe("combined.mp4")
assert len(combined) == 2 and combined[0]["width"] == 1920 and combined[0]["height"] == 1080
for track, name, codec in [("v", "video.m4s", "h264"), ("a", "audio.m4s", "aac")]:
    streams = probe(name)
    assert len(streams) == 1 and streams[0]["codec_name"] == codec
    assert b"sidx" in (root/name).read_bytes()[:8192]
    assert fingerprint(name, track) == fingerprint("combined.mp4", track)
    print("PASS: 1080p MP4 and DASH share the same", codec, "packet payloads")
PY
