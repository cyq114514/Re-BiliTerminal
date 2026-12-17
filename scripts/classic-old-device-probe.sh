#!/usr/bin/env bash
set -euo pipefail
mkdir -p experiment-evidence
(cd experiment-input; sha256sum -c SHA256SUMS.txt; test "$(cat SOURCE-COMMIT.txt)" = a82bf60e08c2e770a7a94a891f2279afdcdbb2c5)
target=com.RobinNotBad.BiliClient.re.classiclab
a="$(bash scripts/verify-classic-lab-release.sh --v1-cert experiment-input/Re-BiliClassic-Lab-Release.apk)"
b="$(bash scripts/verify-classic-lab-release.sh --v1-cert experiment-harness/ClassicLab-Release-AndroidTest.apk)"
test "$a" = "$b"
collect() {
  {
    echo "=== SDK ==="
    adb shell getprop ro.build.version.sdk || true
    echo "=== Simulated storage paths ==="
    adb shell 'ls -ld /sdcard /storage/emulated/0 /mnt/sdcard /sdcard/Download /sdcard/Download/ReBiliClassicLab' || true
    adb shell mount | grep -E '(/storage|/mnt/(shell|media|sdcard))' || true
    echo "=== App download permission ==="
    adb shell dumpsys package "$target" | grep 'android.permission.WRITE_EXTERNAL_STORAGE' || true
  } > experiment-evidence/storage-state.txt 2>&1
}
trap collect EXIT
bash scripts/run-classic-lab-device.sh "$1"
