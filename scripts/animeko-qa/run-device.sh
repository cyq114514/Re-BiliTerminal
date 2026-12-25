#!/usr/bin/env bash
set -euo pipefail
api=${1:?}; shape=${2:?}; dp=com.RobinNotBad.BiliClient.re.test; tp=$dp.test
# Pin the same clean guest for the fence and every later adb command.
serial=$(adb get-serialno); export ANDROID_SERIAL="$serial"
bash scripts/ci-isolate-emulator.sh
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = "$api"
mkdir -p third-qa-results
adb install -r third-qa-apks/debug.apk | tr -d '\r' | grep -Fx Success
adb install -r -t third-qa-apks/tests.apk | tr -d '\r' | grep -Fx Success
adb shell pm list instrumentation | tr -d '\r' | grep -Fx "instrumentation:$tp/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest (target=$dp)"
adb shell input keyevent 82 || true
lanes=(manual auto denied refresh-manual refresh-auto)
if [[ -f app/src/androidTest/java/com/RobinNotBad/BiliClient/source/SourceCatalogRestoreDeviceTest.java ]]; then lanes+=(catalog); fi
if [[ "$api" == 28 ]]; then lanes+=(web); fi
for lane in "${lanes[@]}"; do
  adb shell am force-stop "$dp"
  adb shell am instrument -w -e episodeFixture "$lane" -e shape "$shape" "$tp/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest" | tee "third-qa-results/$lane.txt"
  if [[ "$lane" == web && "$shape" != phone ]] && grep -F "PASS WEB-UNAVAILABLE api=28" "third-qa-results/$lane.txt"; then
    continue
  fi
  if [[ "$lane" == catalog ]]; then
    grep -F "PASS EPISODE-CATALOG api=$api" "third-qa-results/$lane.txt"
  elif [[ "$lane" == denied ]]; then
    grep -F "PASS EPISODE-DENIAL api=$api" "third-qa-results/$lane.txt"
  else
    grep -F "PASS EPISODE-PIXELS lane=$lane api=$api " "third-qa-results/$lane.txt"
    adb shell run-as "$dp" cat "files/episode-$lane.png.b64" | tr -d '[:space:]' | base64 --decode > "third-qa-results/$lane.png"
    python3 - "third-qa-results/$lane.png" <<'PY'
import struct, sys, zlib
with open(sys.argv[1], 'rb') as f:
    assert f.read(8) == b"\x89PNG\r\n\x1a\n"
    size = None
    while True:
        n, tag = struct.unpack(">I4s", f.read(8))
        data = f.read(n)
        assert len(data) == n and (zlib.crc32(tag + data) & 0xffffffff) == struct.unpack(">I", f.read(4))[0]
        if tag == b"IHDR": size = struct.unpack(">II", data[:8])
        if tag == b"IEND":
            assert size and n == 0 and not f.read(1)
            print("capture", *size)
            break
PY
  fi
done
