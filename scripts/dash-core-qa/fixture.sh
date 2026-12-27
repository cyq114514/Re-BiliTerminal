#!/usr/bin/env bash
# Fixed public-domain synthetic frame marker; may be freely regenerated offline.
set -eu
root="${1:?empty fixture directory}"; mkdir -p "$root"
for name in video.mp4 audio.mp4; do test ! -e "$root/$name" || { echo 'Refusing to overwrite fixture' >&2; exit 2; }; done
# The centre reports playback position; red also covers the legal 2.2s intermediate rapid seek.
# Blue exposes the coalesced 3.2s target; only the final ~6s seek can land on green.
# Yellow exposes an overshoot. The small animated inset is outside the centre sample.
# 12 s + 1 s independent fragments. Dimensions are configurable, never represent Bilibili qn.
duration=12; gop=12; fragment=1000000; bands=""
if [[ ${2:-} == supply ]]; then
    duration=48; gop=6; fragment=500000
    bands=",drawbox=w=iw:h=ih:color=blue:t=fill:enable='between(t,14,18)',drawbox=w=iw:h=ih:color=red:t=fill:enable='between(t,22,26)',drawbox=w=iw:h=ih:color=lime:t=fill:enable='between(t,31,35)'"
fi
size="${FIXTURE_SIZE:-320x180}"
case "$size" in 320x180|1280x720|1920x1080) ;; *) exit 2;; esac
ffmpeg -nostdin -hide_banner -loglevel error -f lavfi -i "color=red:s=$size:r=12:d=$duration" \
 -f lavfi -i "testsrc2=s=96x64:r=12:d=$duration" -filter_complex "[0:v]drawbox=w=iw:h=ih:color=blue:t=fill:enable='gte(t,3)',drawbox=w=iw:h=ih:color=lime:t=fill:enable='gte(t,6)',drawbox=w=iw:h=ih:color=yellow:t=fill:enable='gte(t,7.5)'${bands}[bg];[bg][1:v]overlay=0:0[v]" \
 -map '[v]' -an -threads 1 -c:v libx264 -preset ultrafast -crf 30 -pix_fmt yuv420p -g "$gop" -keyint_min "$gop" -sc_threshold 0 \
 -movflags +frag_keyframe+empty_moov+dash+global_sidx -frag_duration "$fragment" "$root/video.mp4"
ffmpeg -nostdin -hide_banner -loglevel error -f lavfi -i "sine=frequency=440:sample_rate=48000:duration=$duration" \
 -vn -threads 1 -c:a aac -b:a 64k -movflags +frag_keyframe+empty_moov+dash+global_sidx -frag_duration "$fragment" "$root/audio.mp4"
python3 "$(dirname "$0")/check-markers.py" "$root/video.mp4" >&2
python3 "$(dirname "$0")/fixture.py" info "$root"
