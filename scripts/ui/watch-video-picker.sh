#!/usr/bin/env bash
set -euo pipefail
# Only on empty, disposable hosted AVDs, never on a maintainer's device.
[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted ]]
api=${1:?}; shape=${2:?}; app=com.RobinNotBad.BiliClient.re.test
# When the job starts a Wear guest on a non-default port, reuse its serial
# for the guard and ALL later package/fixture commands (never switch to -e).
if [[ $api/$shape == 28/round ]]; then
    export ANDROID_SERIAL=emulator-5556  # Port owned by this workflow's manual Wear AVD.
else
    serial=$(timeout 10 adb get-serialno); export ANDROID_SERIAL="$serial"
fi
CI_EXPECTED_API="$api" CI_PREFLIGHT_DIR=picker-evidence bash scripts/ci-isolate-emulator.sh
a() { timeout 150 adb -s "$ANDROID_SERIAL" "$@"; }
p() { a shell getprop "$1" | tr -d '\r'; }
[[ "$(p ro.kernel.qemu)" == 1 || "$(p ro.boot.qemu)" == 1 ]]
[[ "$(p ro.build.version.sdk)" == "$api" ]]
a shell svc wifi disable; a shell svc data disable; a shell input keyevent 82
if [[ $shape == square ]]; then
    a shell wm size 240x240
    a shell wm density 160
    a shell wm size | grep -F '240x240'
elif [[ $shape == round ]]; then
    a shell am get-config | grep -Eq '(^|[-[:space:]])round([-[:space:]]|$)'
else exit 1; fi
a shell settings put system screen_off_timeout 1800000
# KitKat/Lollipop's Nexus One profile has no default SD image. Wait for vold to mount
# the dedicated disposable card; android-19 adb does not relay remote exit status.
storage=0
for _ in {1..35}; do
    if a shell 'mkdir -p /sdcard/Movies && touch /sdcard/Movies/.repicker-ready && echo RE_PICKER_STORAGE_READY' 2>/dev/null | grep -Fq RE_PICKER_STORAGE_READY; then
        storage=1; break
    fi
    sleep 2
done
[[ $storage == 1 ]] || { echo 'Synthetic public media volume not mounted'; exit 1; }
a push "$RUNNER_TEMP/RePicker-fixture.mp4" /sdcard/Movies/RePicker-fixture.mp4
flag=()
if (( api >= 23 )); then flag+=(-g); fi
a install -t "${flag[@]}" picker-apk/debug/app-debug.apk | grep -F Success
a install -t "${flag[@]}" picker-apk/androidTest/debug/app-debug-androidTest.apk | grep -F Success
mkdir -p picker-evidence
a shell am instrument -w "$app.test/com.RobinNotBad.BiliClient.ui.WatchVideoPickerRunner" | tr -d '\r' | tee picker-evidence/instrumentation.txt
grep -F "PASS cache picker: cancel, resolver order, MediaStore, IJK clock SDK $api" picker-evidence/instrumentation.txt
