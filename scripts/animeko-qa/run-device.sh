#!/usr/bin/env bash
set -euo pipefail
api=${1:?}; shape=${2:?}; dp=com.RobinNotBad.BiliClient.re.test; tp=$dp.test
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = "$api"
mkdir -p third-qa-results
adb install -r third-qa-apks/debug.apk
adb install -r third-qa-apks/tests.apk
adb shell input keyevent 82 || true
for lane in manual auto denied; do
  adb shell am force-stop "$dp"
  adb shell am instrument -w -e episodeFixture "$lane" "$tp/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest" | tee "third-qa-results/$lane.txt"
  if [[ "$lane" == denied ]]; then
    grep -F "PASS EPISODE-DENIAL api=$api" "third-qa-results/$lane.txt"
  else
    grep -F "PASS EPISODE-PIXELS lane=$lane api=$api " "third-qa-results/$lane.txt"
  fi
done
