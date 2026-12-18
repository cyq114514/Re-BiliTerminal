#!/usr/bin/env bash
# Fixed public-domain synthetic frame marker; may be freely regenerated offline.
set -eu
root="${1:?empty fixture directory}"; mkdir -p "$root"
for name in video.mp4 audio.mp4; do test ! -e "$root/$name" || { echo 'Refusing to overwrite fixture' >&2; exit 2; }; done
# Red first four seconds; bright green after 4s. Moving inset prevents a frozen video from passing.
# 12 s + 1 s independent fragments. Dimensions are configurable, never represent Bilibili qn.
size="${FIXTURE_SIZE:-320x180}"
case "$size" in 320x180|1280x720|1920x1080) ;; *) exit 2;; esac
ffmpeg -nostdin -hide_banner -loglevel error -f lavfi -i "color=red:s=$size:r=12:d=12" \
 -f lavfi -i 'testsrc2=s=96x64:r=12:d=12' -filter_complex "[0:v]drawbox=x=0:y=0:w=iw:h=ih:color=lime:t=fill:enable='gte(t,4)'[bg];[bg][1:v]overlay=0:0[v]" \
 -map '[v]' -an -threads 1 -c:v libx264 -preset ultrafast -crf 30 -pix_fmt yuv420p -g 12 -keyint_min 12 -sc_threshold 0 \
 -movflags +frag_keyframe+empty_moov+dash+global_sidx -frag_duration 1000000 "$root/video.mp4"
ffmpeg -nostdin -hide_banner -loglevel error -f lavfi -i 'sine=frequency=440:sample_rate=48000:duration=12' \
 -vn -threads 1 -c:a aac -b:a 64k -movflags +frag_keyframe+empty_moov+dash+global_sidx -frag_duration 1000000 "$root/audio.mp4"
python3 "$(dirname "$0")/fixture.py" info "$root"
