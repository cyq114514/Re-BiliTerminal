#!/usr/bin/env bash
# Optional, isolated debug-emulator check. Install app-debug.apk and app-debug-androidTest.apk first.
# The fixture drives real app result handling and storage, not the system file-chooser UI.
set -euo pipefail

if [[ $# != 2 ]]; then echo "usage: $0 <debug-app-package> <test-package>" >&2; exit 2; fi
package=$1
test_package=$2
[[ "$package" == com.RobinNotBad.BiliClient.re.test && "$test_package" == "$package.test" ]] || {
    echo 'Refusing non-debug app/test package.' >&2; exit 2;
}
if [[ -z "${ANDROID_SERIAL:-}" ]]; then
    mapfile -t serials < <(adb devices | awk '$2 == "device" {print $1}')
    [[ ${#serials[@]} == 1 ]] || { echo 'Set ANDROID_SERIAL for the dedicated emulator.' >&2; exit 2; }
    export ANDROID_SERIAL=${serials[0]}
fi
case "$ANDROID_SERIAL" in emulator-*) ;; *) echo 'Use a dedicated Android emulator only.' >&2; exit 2;; esac
if [[ "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" != 1 &&
      "$(adb shell getprop ro.boot.qemu | tr -d '\r')" != 1 ]]; then exit 2; fi

test_class=com.RobinNotBad.BiliClient.ui.WallpaperPickerRoundTripDeviceTest
runner="$test_package/androidx.test.runner.AndroidJUnitRunner"

phase() {
    local method=$1
    shift
    local output
    adb shell am force-stop "$package"
    output="$(timeout 120 adb shell am instrument -w -r -e wallpaperFixture 1 -e class "$test_class#$method" "$@" "$runner")" || {
        printf '%s\n' "$output"; return 1
    }
    printf '%s\n' "$output"
    grep -Fq 'OK (1 test)' <<< "$output"
}

phase prepareViaActivityResult
for slot in 1 2 1; do
    phase verifyColdLaunchWallpaper -e wallpaperExpectedSlot "$slot"
done
