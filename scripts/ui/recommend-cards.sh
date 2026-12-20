#!/usr/bin/env bash
set -euo pipefail
api=${1:?}; shape=${2:?}
[[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted ]]
a() { timeout 120s adb -e "$@"; }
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
a shell wm size 240x240
a shell wm density 160
if ((api>=23)); then a shell am get-config | grep -Eq '(^|[-[:space:]])round([-[:space:]]|$)'; fi
if ((api>=26)); then a shell wm dismiss-keyguard; fi
a shell input keyevent 82
a install -t app/build/outputs/apk/debug/app-debug.apk | grep -F Success
a install -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk | grep -F Success
for scale in 100 150 180; do
    if ((api >= 21)); then a shell input keyevent 224; fi
    if ((api >= 26)); then a shell wm dismiss-keyguard; fi
    a shell am force-stop "$app"
    a shell am instrument -w -e suite recommend-cards -e scale "$scale" -e shape "$shape" \
        "$app.test/com.RobinNotBad.BiliClient.ui.KitkatWatchUiDeviceTest" | tr -d '\r' | tee "recommend-evidence/result-$scale.txt"
    if ! grep -Fq "PASS recommendation cards SDK $api" "recommend-evidence/result-$scale.txt"; then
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
