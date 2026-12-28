#!/usr/bin/env bash
# Ephemeral GitHub-hosted emulator only. The package must be absent before we begin.
set -Eeuo pipefail
trap 'echo "::error::settings harness failed at line $LINENO (API ${api:-unset}, ${shape:-unset})"' ERR
api=${1:?API}; shape=${2:?shape}
case "$api/$shape" in 19/legacy-square|21/phone|28/round|30/square) ;; *) exit 2;; esac
[[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted ]]
# When the job starts a Wear guest on a non-default port, reuse its serial
# for the guard and ALL later package/fixture commands (never switch to -e).
if [[ $api/$shape == 28/round ]]; then
    export ANDROID_SERIAL=emulator-5556  # Port owned by this workflow's manual Wear AVD.
else
    serial=$(timeout 10 adb get-serialno); export ANDROID_SERIAL="$serial"
fi
dest=settings-evidence
mkdir "$dest"
CI_EXPECTED_API="$api" CI_PREFLIGHT_DIR="$dest" bash scripts/ci-isolate-emulator.sh
device() { timeout 150s adb -s "$ANDROID_SERIAL" "$@"; }
prop() { device shell getprop "$1" | tr -d '\r'; }
[[ "$(prop ro.kernel.qemu)" == 1 || "$(prop ro.boot.qemu)" == 1 ]]
[[ "$(prop ro.build.version.sdk)" == "$api" ]]
app=com.RobinNotBad.BiliClient.re.test
runner="$app.test/com.RobinNotBad.BiliClient.ui.KitkatWatchUiDeviceTest"
# Old Dalvik can mix linker diagnostics into the shell stdout. Require a real Android
# package-manager response and test exact package records, not whether stdout is empty.
installed=$(device shell pm list packages | tr -d '\r')
grep -Fxq 'package:android' <<< "$installed"
if grep -Fxq "package:$app" <<< "$installed" || grep -Fxq "package:$app.test" <<< "$installed"; then
    echo "target or instrumentation already installed; refusing to modify it" >&2; exit 1
fi
device shell svc wifi disable
device shell svc data disable
device shell svc power stayon true
device shell settings put system screen_off_timeout 1800000
if [[ "$shape" == round || "$shape" == square ]]; then
    # Same offline Wear fixture as run-on-device.sh. Avoid the ambient clock stealing focus.
    device shell settings put secure doze_always_on 0
    device shell settings put system ambient_enabled 0
fi
device shell input keyevent 82
# The API 19 square is a 240 px legacy phone framebuffer, not a Wear round-screen API.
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
    if (( api >= 21 )); then device shell input keyevent 224; fi
    if (( api >= 26 )); then device shell wm dismiss-keyguard; fi
    device shell am force-stop "$app"
    local code=0
    if device shell am instrument -w -e suite settings -e phase "$phase" -e scale "$scale" \
            -e shape "$shape" "$runner" | tr -d '\r' | tee "$log"; then
        :
    else
        code=$?
        echo "::error::instrumentation transport exited with code $code (phase=$phase scale=$scale)"
        if [[ -r /sys/fs/cgroup/memory.events ]]; then
            grep -E '^oom(_kill)? [0-9]+$' /sys/fs/cgroup/memory.events || true
        fi
    fi
    # Whitelist each screenshot by name. Never upload the app data directory or logcat.
    local pages=()
    if [[ "$phase" == before ]]; then
        pages=(home)
        if [[ "$scale" == 100 ]]; then pages+=(search player); fi
    elif [[ "$phase" == after ]]; then
        pages=(home scrolled search player toggled engine-choice)
        if (( api >= 29 )); then pages+=(engine-choice-start); fi
    fi
    # The legacy default API21 image can have no mounted shared/external storage. Export
    # only named offline images from the disposable Debug app; Base64 survives API19 shell CRLF.
    local success=true filename exported
    if (( code != 0 )) || ! grep -F "PASS settings SDK $api" "$log" | tee -a "$dest/results.txt"; then
        success=false
        pages+=(menu-focus-failure)
        # The device starts empty and offline. Only export package/class or power-state markers,
        # never activity extras, UI text, full dumps or user data.
        device shell dumpsys window windows | grep -E 'mCurrentFocus=|mFocusedApp=' | head -2 || true
        device shell dumpsys power | grep -E 'mWakefulness=|Display Power: state=' | head -2 || true
    fi
    local existing
    existing=$(device shell run-as "$app" ls "files/settings-acceptance" | tr -d '\r') || existing=
    for page in platform-api-warning engine-choice-indexed-result engine-choice-original-result; do
        if grep -Fxq "$phase-$scale-$page.png.b64" <<< "$existing"; then
            pages+=("$page")
        fi
    done
    for page in "${pages[@]}"; do
        filename="$phase-$scale-$page.png"
        if ! exported=$(device shell run-as "$app" cat "files/settings-acceptance/$filename.b64" | tr -d '\r') || [[ "$exported" != iVBOR* ]]; then
            if [[ "$success" == true ]]; then echo "missing screenshot: $filename" >&2; return 1; fi
            continue
        fi
        printf '%s' "$exported" | base64 -d > "$dest/$filename"
    done
    [[ "$success" == true ]]
}
for scale in 100 150 180; do run_stage before "$scale"; done
device shell am force-stop "$app"
install_apk -r "$apk/debug/app-debug.apk"
for scale in 100 150 180; do run_stage after "$scale"; done
run_stage cold 100

# 版本代号彩蛋在旧系统上的验收：复用同一台模拟器与同一个测试 APK（KitkatWatchUiDeviceTest 的
# codename 套件），一次缩放一个进程。放在最后，设置页各阶段的证据此时已经落盘。
run_codename() {
    local scale=$1 log="$RUNNER_TEMP/codename-stage.log"
    echo "Running codename $scale%" | tee -a "$dest/results.txt"
    if (( api >= 21 )); then device shell input keyevent 224; fi
    if (( api >= 26 )); then device shell wm dismiss-keyguard; fi
    device shell am force-stop "$app"
    local code=0
    device shell am instrument -w -e suite codename -e scale "$scale" -e shape "$shape" "$runner" \
        | tr -d '\r' | tee "$log" || code=$?
    if (( code != 0 )); then
        echo "::error::instrumentation transport exited with code $code (suite=codename scale=$scale)"
    fi
    local page filename exported
    for page in about page page-bottom clannad-about clannad-family clannad-bottom; do
        filename="codename-$scale-$page.png"
        if ! exported=$(device shell run-as "$app" cat "files/settings-acceptance/$filename.b64" | tr -d '\r') \
            || [[ "$exported" != iVBOR* ]]; then
            echo "missing screenshot: $filename" >&2
            return 1
        fi
        printf '%s' "$exported" | base64 -d > "$dest/$filename"
    done
    grep -F "PASS codename SDK $api" "$log" | tee -a "$dest/results.txt"
}
for scale in 100 150 180; do run_codename "$scale"; done
