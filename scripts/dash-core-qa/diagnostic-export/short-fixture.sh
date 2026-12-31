#!/usr/bin/env bash
# Real complete short tracks; SIDX authored by ffmpeg, not byte truncations.
set -euo pipefail
root="${1:?new fixture directory}"
script="$(cd "$(dirname "$0")/.." && pwd)"
mkdir -p "$root"
for n in video audio; do test ! -e "$root/$n.mp4"; done
ffmpeg -nostdin -hide_banner -loglevel error -f lavfi -i 'testsrc2=s=320x180:r=12:d=5' \
 -an -threads 1 -c:v libx264 -preset ultrafast -crf 30 -pix_fmt yuv420p -g 12 -keyint_min 12 -sc_threshold 0 \
 -movflags +frag_keyframe+empty_moov+dash+global_sidx -frag_duration 1000000 "$root/video.mp4"
ffmpeg -nostdin -hide_banner -loglevel error -f lavfi -i 'sine=frequency=440:sample_rate=48000:duration=5' \
 -vn -threads 1 -c:a aac -b:a 64k -movflags +frag_keyframe+empty_moov+dash+global_sidx -frag_duration 1000000 "$root/audio.mp4"
for n in video audio; do
 ffmpeg -nostdin -hide_banner -v error -xerror -i "$root/$n.mp4" -f null -
 ffprobe -v error -show_entries stream=codec_name,codec_type,duration -of json "$root/$n.mp4" > "$root/$n-probe.json"
done
python3 - "$root" <<'PY'
import json,sys
from pathlib import Path
root=Path(sys.argv[1])
for name,codec in (("video","h264"),("audio","aac")):
    streams=json.loads((root/(name+"-probe.json")).read_text())["streams"]
    assert len(streams)==1 and streams[0]["codec_type"]==name and streams[0]["codec_name"]==codec
    assert 4.95<=float(streams[0]["duration"])<=5.12
PY
python3 "$script/fixture.py" info "$root"
