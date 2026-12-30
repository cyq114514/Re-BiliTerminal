#!/usr/bin/env bash
# The artwork same-native test deliberately must not reach ordinary queue EOF.
# Existing explicit successful-path wait windows add up to 190.5 seconds:
# 6 rotations 67.2s; paired pixels 28s; 5 playing freezes 21.75s;
# pause touch/observation 10.5s; 4 real taps 26.8s; 3 page settles 9s;
# More search at animation scale 300 11.7s; round disposal 4s;
# real square proof 11.55s. Excludes pause time and non-bounded UI sync/startup.
# Reserve at least 240s of actual audio; 24 copies of the 12s fixture ~289s,
# with no new media source, altered speed, reduced action or changed deadline.
set -euo pipefail
check() {
    local duration
    duration=$(ffprobe -v error -select_streams a:0 -show_entries stream=duration \
        -of default=noprint_wrappers=1:nokey=1 "$1")
    python3 - "$duration" <<'PY'
from decimal import Decimal, InvalidOperation
import sys
try:
    seconds = Decimal(sys.argv[1])
    valid = seconds.is_finite() and Decimal("240") <= seconds <= Decimal("360")
except InvalidOperation:
    valid = False
if not valid:
    sys.exit("COVER_FIXTURE_BUDGET insufficient or invalid audio duration (240-360s required)")
print(f"COVER_FIXTURE_BUDGET durationMs={int(seconds*1000)} minimumMs=240000 explicitWaitBudgetMs=190500")
PY
}
if [[ $# == 2 && "$1" == --check ]]; then
    check "$2"
elif [[ $# == 2 ]]; then
    test ! -e "$2"
    ffmpeg -nostdin -loglevel error -stream_loop 23 -i "$1" -map 0:a:0 \
        -c copy -movflags +faststart "$2"
    check "$2"
else
    exit 2
fi
