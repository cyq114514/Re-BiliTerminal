#!/usr/bin/env bash
set -euo pipefail
api=${1:?}; shape=${2:?}; dp=com.RobinNotBad.BiliClient.re.test; tp=$dp.test
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = "$api"
mkdir -p third-qa-results
adb install -r third-qa-apks/debug.apk
adb install -r third-qa-apks/tests.apk
adb shell input keyevent 82 || true
lanes=(manual auto denied)
if [[ -f app/src/androidTest/java/com/RobinNotBad/BiliClient/source/SourceCatalogRestoreDeviceTest.java ]]; then lanes+=(catalog); fi
for lane in "${lanes[@]}"; do
  adb shell am force-stop "$dp"
  adb shell am instrument -w -e episodeFixture "$lane" -e shape "$shape" "$tp/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest" | tee "third-qa-results/$lane.txt"
  if [[ "$lane" == catalog ]]; then
    grep -F "PASS EPISODE-CATALOG api=$api" "third-qa-results/$lane.txt"
  elif [[ "$lane" == denied ]]; then
    grep -F "PASS EPISODE-DENIAL api=$api" "third-qa-results/$lane.txt"
  else
    grep -F "PASS EPISODE-PIXELS lane=$lane api=$api " "third-qa-results/$lane.txt"
    adb exec-out run-as "$dp" cat "files/episode-$lane.png" > "third-qa-results/$lane.png"
    python3 -c 'import struct,sys; b=open(sys.argv[1],"rb").read(24); assert b[:8] == b"\x89PNG\r\n\x1a\n"; print("capture",*struct.unpack(">II",b[16:24]))' "third-qa-results/$lane.png"
  fi
done
