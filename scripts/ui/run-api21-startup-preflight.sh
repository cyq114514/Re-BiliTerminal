#!/usr/bin/env bash
set -euo pipefail

lane="${1:?expected baseline or candidate}"
case "$lane" in
    baseline|candidate) ;;
    *) exit 2;;
esac
out=api21-evidence
mkdir -p "$out"
package=com.RobinNotBad.BiliClient.re.test
runner="$package.test/androidx.test.runner.AndroidJUnitRunner"
fixture="$out/api21-startup-fixture.mp4"
apk=app/build/outputs/apk/debug/app-debug.apk
test_apk=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
test_class=com.RobinNotBad.BiliClient.ui.Api21StartupSurfacePreflightTest
trap 'adb logcat -d -v threadtime > "$out/logcat.txt" 2>&1 || true; adb pull /sdcard/api21-initial.png "$out/" >/dev/null 2>&1 || true; adb pull /sdcard/api21-settled.png "$out/" >/dev/null 2>&1 || true' EXIT

{
    echo "build_sha=$(git rev-parse HEAD)"
    echo "tested_player_sha=$(git hash-object app/src/main/java/com/RobinNotBad/BiliClient/activity/player/PlayerActivity.java)"
    echo "lane=$lane"
    sha256sum "$apk" "$test_apk"
    adb shell getprop ro.build.version.release
    adb shell getprop ro.build.version.sdk
    adb shell getprop ro.product.cpu.abi
} | tee "$out/environment.txt"
[[ "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" == 21 ]]
[[ "$(adb shell getprop ro.product.cpu.abi | tr -d '\r')" == x86 ]]
adb shell wm size 360x360
adb shell wm density 160
adb shell input keyevent 82
adb shell svc wifi disable
adb shell svc data disable

adb install -r -t "$apk"
adb install -r -t "$test_apk"
adb shell pm list instrumentation | tr -d '\r' | grep -F "$runner"
ffmpeg -hide_banner -loglevel error -nostdin -y -threads 2 \
    -f lavfi -i 'testsrc2=size=240x180:rate=12' \
    -f lavfi -i 'sine=frequency=440:sample_rate=44100' \
    -t 28 -c:v libx264 -threads 2 -pix_fmt yuv420p -profile:v baseline \
    -preset ultrafast -g 12 -c:a aac -ac 1 -b:a 32k -movflags +faststart "$fixture"
adb push "$fixture" /data/local/tmp/api21-startup-fixture.mp4
adb shell "run-as $package sh -c 'mkdir -p files && cat /data/local/tmp/api21-startup-fixture.mp4 > files/api21-startup-fixture.mp4'"
adb shell rm /data/local/tmp/api21-startup-fixture.mp4
rm -f "$fixture"

timeout 240 adb shell am instrument -w -r \
    -e class "$test_class" -e api21_lane "$lane" "$runner" | tee "$out/instrumentation.txt"
grep -Eq 'OK \(1 test\)' "$out/instrumentation.txt"
grep -Fq "API21_STARTUP_${lane^^}_VERIFIED" "$out/instrumentation.txt"
! grep -Eq '(FAILURES!!!|Unable to find instrumentation|shortMsg=Process crashed|INSTRUMENTATION_STATUS_CODE: -[1-9])' "$out/instrumentation.txt"
