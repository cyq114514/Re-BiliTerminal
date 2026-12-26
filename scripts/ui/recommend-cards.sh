#!/usr/bin/env bash
set -euo pipefail
[[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted ]]
if [[ ${1:-} == prepare ]]; then
    cfg="${ANDROID_AVD_HOME:?}/recommend-cards.avd/config.ini"
    [[ -f "$cfg" ]]
    # wm size changes only the logical viewport; Wear's emulated mask remains centered
    # on the original physical screen. Keep the profile and set the framebuffer before boot.
    sed -Ei '/^(hw\.lcd\.(width|height|density)|skin\.(name|path)|showDeviceFrame)[[:space:]]*=/d' "$cfg"
    printf '%s\n' 'hw.lcd.width=240' 'hw.lcd.height=240' 'hw.lcd.density=160' 'skin.name=240x240' 'skin.path=_no_skin' 'showDeviceFrame=no' >> "$cfg"
    exit 0
fi
api=${1:?}; shape=${2:?}
[[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted ]]
[[ "${ANDROID_SERIAL:-}" =~ ^emulator-[0-9]+$ ]]
a() { timeout 120s adb -s "$ANDROID_SERIAL" "$@"; }
prop() { a shell getprop "$1" | tr -d '\r'; }
[[ "$(prop ro.kernel.qemu)" == 1 || "$(prop ro.boot.qemu)" == 1 ]]
[[ "$(prop ro.build.version.sdk)" == "$api" ]]
app=com.RobinNotBad.BiliClient.re.test
mkdir -p recommend-evidence
a shell svc wifi disable
a shell svc data disable
a shell svc power stayon true
a shell settings put system screen_off_timeout 1800000
if [[ "$shape" == round ]]; then
    a shell settings put secure doze_always_on 0
    a shell settings put system ambient_enabled 0
fi
size_report=$(a shell wm size | tr -d '\r')
actual_size=$(printf '%s\n' "$size_report" | sed -n 's/^Physical size: //p')
printf 'native framebuffer from wm=%s\n' "$actual_size"
[[ "$actual_size" == 240x240 ]] || { echo "::error::physical screen not 240x240"; exit 1; }
# Some API 19 images keep the profile's stock physical DPI (independent of pixel mask).
# A 160 physical density is insufficient when an override is present. Do not
# force a configuration change on a fresh guest already at the expected DPI.
effective_density() {
    a shell wm density | python3 -c '
import re, sys
raw = sys.stdin.buffer.read().replace(b"\r\n", b"\n")
warning = b"WARNING: linker: libdvm.so has text relocations. This is wasting memory and is a security risk. Please fix."
data = b"\n".join(line for line in raw.split(b"\n") if line != warning)
match = re.fullmatch(rb"Physical density: ([1-9][0-9]{1,3})(?:\nOverride density: ([1-9][0-9]{1,3}))?\n?", data)
if not match:
    sys.exit(1)
print(int(match[2] or match[1]))
'
}
initial_density=$(effective_density) || { echo "::error::ambiguous initial DPI"; exit 1; }
if [[ $initial_density != 160 ]]; then
    a shell wm density 160
fi
[[ $(effective_density) == 160 ]] || { echo "::error::effective DPI not 160"; exit 1; }
printf 'recommendation effective DPI before=%s verified=160\n' "$initial_density"
if ((api>=23)); then a shell am get-config | grep -Eq '(^|[-[:space:]])round([-[:space:]]|$)'; fi
if ((api>=26)); then a shell wm dismiss-keyguard; fi
a shell input keyevent 82
a install -t app/build/outputs/apk/debug/app-debug.apk | grep -F Success
a install -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk | grep -F Success
# Measure the actual recommendation → detail transition independently of card screenshots.
# The legacy AVD additionally exercises the user-facing forced round setting at the same
# dimensions as its square control; it is not a physical round-display test.
# Only copy the live frame the instrumentation wrote on a focus failure (network-fenced test AVD).
export_focus_frame() {
    ((api == 30)) || return 0
    local live="recommend-evidence/failed-$1-live.png" scale_arg="$2"
    if a shell run-as "$app" cat "files/rec-focus-$scale_arg.png.b64" | tr -d '\r\n' | base64 -d > "$live.tmp" && [[ -s "$live.tmp" ]]; then
        mv "$live.tmp" "$live"
    else
        rm -f "$live.tmp" # only our incomplete diagnostic
    fi
}
shapes=("$shape")
if [[ "$shape" == square ]]; then shapes+=(forced-round); fi
for detail_shape in "${shapes[@]}"; do
    # Application attaches its density before instrumentation runs. Begin each
    # shape with a clean 1.0x account-free fixture, not the preceding shape's 1.8x.
    a shell pm clear "$app" | grep -F Success
    for scale in 100 150 180; do
        if ((api >= 21)); then a shell input keyevent 224; fi
        if ((api >= 26)); then a shell wm dismiss-keyguard; fi
        a shell am force-stop "$app"
        if ! a shell am instrument -w -e suite recommend-cards -e detailOnly yes -e scale "$scale" -e shape "$detail_shape" \
            "$app.test/com.RobinNotBad.BiliClient.ui.KitkatWatchUiDeviceTest" | tr -d '\r' | tee "recommend-evidence/detail-$detail_shape-$scale.txt" ||
                ! grep -Fq "PASS recommendation cards SDK $api" "recommend-evidence/detail-$detail_shape-$scale.txt"; then
            export_focus_frame "detail-$detail_shape-$scale" "$scale"
            exit 1
        fi
    done
done
# Restore the untouched layout acceptance test's clean install state after the focused test.
a shell pm clear "$app" | grep -F Success
for scale in 100 150 180; do
    if ((api >= 21)); then a shell input keyevent 224; fi
    if ((api >= 26)); then a shell wm dismiss-keyguard; fi
    a shell am force-stop "$app"
    if ! a shell am instrument -w -e suite recommend-cards -e scale "$scale" -e shape "$shape" \
        "$app.test/com.RobinNotBad.BiliClient.ui.KitkatWatchUiDeviceTest" | tr -d '\r' | tee "recommend-evidence/result-$scale.txt" ||
            ! grep -Fq "PASS recommendation cards SDK $api" "recommend-evidence/result-$scale.txt"; then
        # This is the verified disposable, offline, empty-account AVD. Preserve the actual
        # compositor image when a system window obscures the recommendation screenshot.
        export_focus_frame "cards-$shape-$scale" "$scale"
        a exec-out screencap -p > "recommend-evidence/after-exit-$shape-$scale.png" || true
        # Only allowlisted app/framework stack locations, no exception messages, URLs, or raw logcat.
        # A fatal exception from Android's main thread otherwise appears only as "Process crashed".
        if (( api >= 21 )); then
            a shell logcat -b crash -d -v raw -s AndroidRuntime:E | tr -d '\r' | awk '
              /^FATAL EXCEPTION:/ { target=0 }
              /^Process:/ { target=($2 == "com.RobinNotBad.BiliClient.re.test,") }
              target && /^(Caused by: )?[[:alnum:]_.$]+(Exception|Error)(:|$)/ {
                line=$0; sub(/^Caused by: /,"",line); sub(/:.*/,"",line); print "exception=" line
              }
              target && /^[[:space:]]*at (com\.RobinNotBad\.BiliClient\.|android\.|androidx\.|java\.)/ {
                if (match($0, /at [[:alnum:]_.$]+\([[:alnum:]_.$:<> -]+\)/)) print substr($0,RSTART,RLENGTH)
              }
            ' | head -100 || true
        fi
        exit 1
    fi
    for mode in 1 2; do
        a shell run-as "$app" cat "files/rec-$scale-$mode.png.b64" | tr -d '\r\n' | base64 -d > "recommend-evidence/$scale-$mode.png"
        test -s "recommend-evidence/$scale-$mode.png"
    done
done
