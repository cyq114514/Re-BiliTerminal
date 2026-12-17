#!/usr/bin/env bash
# Synthetic 1:00 and 31:10 local video, 30:30 red->green marker. No remote account or media.
set -euo pipefail
out=${1:?fixture directory required}
mkdir -p "$out"
src="$out/.source.mp4"
ffmpeg -y -hide_banner -loglevel error -f lavfi -i 'color=red:s=320x180:r=5:d=1870' \
  -f lavfi -i 'sine=frequency=440:sample_rate=16000:duration=1870' -map 0:v -map 1:a \
  -vf "drawbox=x=0:y=0:w=iw:h=ih:color=lime:t=fill:enable='gte(t,1830)'" \
  -c:v libx264 -threads 2 -preset ultrafast -g 25 -keyint_min 25 -sc_threshold 0 \
  -c:a aac -b:a 32k -movflags +faststart "$src"
for track in v a; do
  ffmpeg -y -hide_banner -loglevel error -i "$src" -map "0:$track" -c copy \
    -movflags +frag_keyframe+empty_moov+dash+global_sidx -frag_duration 5000000 "$out/d$track.mp4"
done
ffmpeg -y -hide_banner -loglevel error -i "$src" -c copy -t 60 -movflags +faststart "$out/short.mp4"
ffmpeg -y -hide_banner -loglevel error -i "$src" -c copy -metadata comment=alpha -movflags +faststart "$out/long.mp4"
ffmpeg -y -hide_banner -loglevel error -i "$src" -c copy -metadata comment=bravo -movflags +faststart "$out/changed.mp4"
test "$(wc -c < "$out/long.mp4")" -eq "$(wc -c < "$out/changed.mp4")"
if cmp -s "$out/long.mp4" "$out/changed.mp4";then echo 'representation validator fixtures are identical';exit 2;fi
(cd "$out";sha256sum {short,long,changed,dv,da}.mp4 > fixtures.sha256)
