#!/usr/bin/env bash
set -euo pipefail
profile="${1:?expected CI device label}"
mkdir -p experiment-evidence
adb install -r experiment-input/Re-BiliClassic-Lab-Release.apk
adb install -r experiment-harness/ClassicLab-Release-AndroidTest.apk
target=com.RobinNotBad.BiliClient.re.classiclab
instrument="$target.test/androidx.test.runner.AndroidJUnitRunner"
sdk="$(adb shell getprop ro.build.version.sdk | tr -d '\r')"
if [[ "$sdk" -ge 23 && "$sdk" -le 28 ]]; then
  adb shell pm grant "$target" android.permission.WRITE_EXTERNAL_STORAGE
fi
run_instrument() {
  local logfile="$1" filter="$2"
  shift 2
  adb shell am instrument -w -r -e class "$filter" "$@" "$instrument" | tee "$logfile"
  grep -Eq '^OK \([1-9][0-9]* tests?\)' "$logfile"
  ! grep -Eq 'FAILURES|INSTRUMENTATION_FAILED|shortMsg=|INSTRUMENTATION_STATUS_CODE: -[1234]' "$logfile" || exit 1
}
run_instrument experiment-evidence/seed.txt 'com.RobinNotBad.BiliClient.classic.diag.ClassicInterruptedDeviceTest#seed'
adb shell am force-stop "$target"
run_instrument experiment-evidence/recovery.txt 'com.RobinNotBad.BiliClient.classic.diag.ClassicInterruptedDeviceTest#recover'
run_instrument experiment-evidence/playback.txt 'com.RobinNotBad.BiliClient.classic.ClassicPortDeviceTest'
if [[ "$profile" == round-watch || "$profile" == square-watch ]]; then
  run_instrument experiment-evidence/diagnostics.txt 'com.RobinNotBad.BiliClient.classic.diag.ClassicDiagnosticsDeviceTest' -e classicCapture true
  adb pull /sdcard/Download/ReBiliClassicLab/ClassicDiagnostics-UI.png experiment-evidence/ClassicDiagnostics-UI.png
  test -s experiment-evidence/ClassicDiagnostics-UI.png
else
  run_instrument experiment-evidence/diagnostics.txt 'com.RobinNotBad.BiliClient.classic.diag.ClassicDiagnosticsDeviceTest'
fi
sample="$(adb shell 'for f in /sdcard/Download/ReBiliClassicLab/Classic-all-*.zip; do echo "$f"; done' | tr -d '\r' | LC_ALL=C sort | tail -1)"
[[ "$sample" =~ ^/sdcard/Download/ReBiliClassicLab/Classic-all-[0-9]{13}-[0-9a-f]{8}\.zip$ ]]
adb pull "$sample" "$RUNNER_TEMP/classic-sample-unverified.zip"
if ! python3 scripts/verify-classic-lab-sample.py "$RUNNER_TEMP/classic-sample-unverified.zip"; then
  rm -f "$RUNNER_TEMP/classic-sample-unverified.zip"
  exit 1
fi
mv "$RUNNER_TEMP/classic-sample-unverified.zip" experiment-evidence/ClassicLab-Sanitized-Sample.zip
