#!/usr/bin/env bash
# Offline 1080p marker fixture. Copy-remux the same encoded packets into DASH and MP4.
set -euo pipefail
out=${1:?fixture output directory required}
mkdir -p "$out"
ffmpeg -y -hide_banner -loglevel error -f lavfi -i 'color=red:s=1920x1080:r=12:d=84' \
  -f lavfi -i 'testsrc2=s=160x90:r=12:d=84' -f lavfi -i 'sine=frequency=440:sample_rate=48000:duration=84' \
  -filter_complex "[0:v]drawbox=x=0:y=0:w=iw:h=ih:color=lime:t=fill:enable='gte(t,60)'[bg];[bg][1:v]overlay=0:0[v]" \
  -map '[v]' -map 2:a -c:v libx264 -threads 2 -preset ultrafast -crf 33 -pix_fmt yuv420p \
  -g 12 -keyint_min 12 -sc_threshold 0 -c:a aac -b:a 96k -movflags +faststart "$out/resume-mux.mp4"
for track in v a; do
  ffmpeg -y -hide_banner -loglevel error -i "$out/resume-mux.mp4" -map "0:$track" -c copy \
    -movflags +frag_keyframe+empty_moov+dash+global_sidx -frag_duration 1000000 "$out/resume-$track.mp4"
done
