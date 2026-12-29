#!/usr/bin/env bash
# Ephemeral GitHub-hosted emulator only. The package must be absent before we begin.
set -Eeuo pipefail
trap 'echo "::error::settings harness failed at line $LINENO (API ${api:-unset}, ${shape:-unset})"' ERR
# BEGIN SETTINGS NATIVE SQUARE AVD
prepare_native_square() {
    # android-emulator-runner@v2 creates its fresh default test AVD before
    # running this hook. Only change the same five native geometry keys
    # used by scripts/legacy-resources/device.sh, not memory, image or other AVDs.
    [[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted ]]
    [[ -n "${ANDROID_AVD_HOME:-}" && -d "$ANDROID_AVD_HOME" && ! -L "$ANDROID_AVD_HOME" ]]
    local avd="$ANDROID_AVD_HOME/test.avd"
    local config="$avd/config.ini"
    [[ -d "$avd" && ! -L "$avd" && -f "$config" && ! -L "$config" ]]
    sed -Ei '/^(hw\.lcd\.(width|height|density)|skin\.(name|path))[[:space:]]*=/d' "$config"
    printf '%s\n' 'hw.lcd.width=240' 'hw.lcd.height=240' 'hw.lcd.density=160' 'skin.name=240x240' 'skin.path=_no_skin' >>"$config"
    echo "Configured disposable API19 AVD native 240x240 dpi160 before boot"
}
if [[ "${1:-}" == prepare-api19-native-square ]]; then
    [[ $# == 1 ]]
    prepare_native_square
    exit 0
fi
# END SETTINGS NATIVE SQUARE AVD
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
# BEGIN SETTINGS NATIVE SQUARE GEOMETRY
verify_native_square() {
    # Command substitution removes trailing LF. Restore it so old adb shell-v1
    # LF, CRLF and CRCRLF are normalized only at the actual line boundaries.
    # The known KitKat linker notice is the sole optional line per probe.
    python3 -B - "$1" "$2" <<'PY'
import re
import sys

warning = "WARNING: linker: libdvm.so has text relocations. This is wasting memory and is a security risk. Please fix."


def exact(raw, expected):
    normalized = re.sub(r"\r{1,2}\n", "\n", raw + "\n")
    return normalized in (expected + "\n", warning + "\n" + expected + "\n")


if not (exact(sys.argv[1], "Physical size: 240x240")
        and exact(sys.argv[2], "Physical density: 160")):
    sys.exit("Settings API19 requires native Physical size: 240x240 and Physical density: 160, without overrides")
print("Verified native API19 240x240 dpi160 (no overrides)")
PY
}
# END SETTINGS NATIVE SQUARE GEOMETRY

# API19 must boot a real 240x240 framebuffer at 160 dpi. A 480x800
# physical screen overridden to 240x240 gives letterboxed compositor pixels
# whose coordinates no longer match the real palette/physical-touch checks.
# Keep the existing size/density setup for every other shape unchanged.
if [[ "$api/$shape" != 19/legacy-square ]]; then
    if [[ "$shape" != phone ]]; then
        device shell wm size 240x240
    fi
    device shell wm density 160
fi
sleep 4
if [[ "$api/$shape" == 19/legacy-square ]]; then
    native_size=$(device shell wm size)
    native_density=$(device shell wm density)
fi
{
    echo "before=$(git -C settings-baseline rev-parse HEAD) after=$(git rev-parse HEAD)"
    echo "api=$api shape=$shape"
    if [[ "$api/$shape" == 19/legacy-square ]]; then
        printf '%s\n' "$native_size" "$native_density"
    else
        device shell wm size
        device shell wm density
    fi
    device shell cat /proc/meminfo | grep MemTotal
} | tee "$dest/results.txt"
if [[ "$api/$shape" == 19/legacy-square ]]; then
    verify_native_square "$native_size" "$native_density" | tee -a "$dest/results.txt"
fi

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
