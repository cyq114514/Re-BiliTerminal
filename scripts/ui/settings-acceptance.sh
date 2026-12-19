#!/usr/bin/env bash
# Ephemeral GitHub-hosted emulator only. The package must be absent before we begin.
set -euo pipefail
api=${1:?API}; shape=${2:?shape}
case "$api/$shape" in 19/phone|21/phone|28/round|30/square) ;; *) exit 2;; esac
[[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted ]]
device() { timeout 150s adb -e "$@"; }
prop() { device shell getprop "$1" | tr -d '\r'; }
[[ "$(prop ro.kernel.qemu)" == 1 || "$(prop ro.boot.qemu)" == 1 ]]
[[ "$(prop ro.build.version.sdk)" == "$api" ]]
app=com.RobinNotBad.BiliClient.re.test
runner="$app.test/com.RobinNotBad.BiliClient.ui.KitkatWatchUiDeviceTest"
installed=$(device shell pm list packages "$app" | tr -d '\r')
[[ -z "$installed" ]]
dest=settings-evidence
mkdir "$dest"
device shell svc wifi disable
device shell svc data disable
device shell svc power stayon true
device shell input keyevent 82
if [[ "$shape" != phone ]]; then
    device shell wm size 240x240
fi
device shell wm density 160
sleep 4
{
    echo "before=$(git -C settings-baseline rev-parse HEAD) after=$(git rev-parse HEAD)"
    echo "api=$api shape=$shape"
    device shell wm size
    device shell wm density
    device shell cat /proc/meminfo | grep MemTotal
} | tee "$dest/results.txt"

install_apk() {
    device install -t "$@" | grep -F Success
}
apk=app/build/outputs/apk
install_apk "settings-baseline/$apk/debug/app-debug.apk"
install_apk "$apk/androidTest/debug/app-debug-androidTest.apk"

run_stage() {
    local phase=$1 scale=$2 page log="$RUNNER_TEMP/settings-stage.log"
    echo "Running $phase $scale%" | tee -a "$dest/results.txt"
    device shell am force-stop "$app"
    device shell am instrument -w -e suite settings -e phase "$phase" -e scale "$scale" \
        -e shape "$shape" "$runner" | tr -d '\r' | tee "$log"
    # Whitelist each screenshot by name. Never upload the app data directory or logcat.
    local pages=()
    if [[ "$phase" == before ]]; then
        pages=(home)
        if [[ "$scale" == 100 ]]; then pages+=(search player); fi
    elif [[ "$phase" == after ]]; then
        pages=(home scrolled search player toggled)
    fi
    for page in "${pages[@]}"; do
        device pull "/sdcard/Android/data/$app/files/$phase-$scale-$page.png" "$dest/"
    done
    grep -F "PASS settings SDK $api" "$log" | tee -a "$dest/results.txt"
}
for scale in 100 150 180; do run_stage before "$scale"; done
device shell am force-stop "$app"
install_apk -r "$apk/debug/app-debug.apk"
for scale in 100 150 180; do run_stage after "$scale"; done
run_stage cold 100
