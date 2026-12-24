#!/usr/bin/env bash
# Distinct anonymous video patterns. Reuse the existing test clip's audio track;
# no production media or change to the original player fixtures.
set -euo pipefail
audio=$1
out=$2
test -s "$audio"
mkdir -p "$out"
ffmpeg -hide_banner -loglevel error -f lavfi -i 'color=c=red:s=240x180:r=12' \
    -stream_loop -1 -i "$audio" -map 0:v:0 -map 1:a:0 -t 40 \
    -c:v libx264 -preset ultrafast -crf 30 -pix_fmt yuv420p -g 12 -keyint_min 12 -sc_threshold 0 \
    -c:a copy -movflags +faststart "$out/offline-cache-fixture.mp4"
ffmpeg -hide_banner -loglevel error -f lavfi -i 'color=c=blue:s=240x180:r=12' \
    -stream_loop -1 -i "$audio" -map 0:v:0 -map 1:a:0 -t 40 \
    -c:v libx264 -preset ultrafast -crf 30 -pix_fmt yuv420p -g 12 -keyint_min 12 -sc_threshold 0 \
    -c:a copy -f mpegts "$out/offline-cache-fixture.ts"
( cd "$out" && sha256sum offline-cache-fixture.mp4 offline-cache-fixture.ts > offline-cache-fixture.sha256 )
