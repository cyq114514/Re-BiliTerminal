#!/usr/bin/env bash
# Disposable GitHub-hosted Android 4.4 AVD; never run on a user's device.
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted ]]
adb_e() { timeout 120 adb -s "${ANDROID_SERIAL:?verified emulator serial}" "$@"; }
[[ "$(adb_e shell getprop ro.build.version.sdk | tr -d '\r')" == 19 ]]
[[ "$(adb_e shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
app=com.RobinNotBad.BiliClient.re.test
packages=$(adb_e shell pm list packages | tr -d '\r')
grep -Fxq package:android <<< "$packages"
! grep -Fxq "package:$app" <<< "$packages" || exit 1
adb_e shell svc wifi disable
adb_e shell svc data disable
adb_e shell input keyevent 82
adb_e shell svc power stayon true
# The framebuffer must itself be square: wm size on a tall AVD can letterbox UI screenshots.
adb_e shell wm size | tr -d '\r' | grep -Fx 'Physical size: 240x240'
adb_e shell wm density | tr -d '\r' | grep -Fx 'Physical density: 160'
sleep 3
adb_e install -t app/build/outputs/apk/debug/app-debug.apk | grep Success
adb_e install -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk | grep Success
runner="$app.test/com.RobinNotBad.BiliClient.ui.MySpaceGridAcceptance"
adb_e shell pm list instrumentation | tr -d '\r' | grep -F "instrumentation:$runner (target=$app)"
mkdir -p myspace-evidence
for scale in 100 150 180; do
    adb_e shell am force-stop "$app"
    rc=0
    adb_e shell am instrument -w -e scale "$scale" "$runner" |
        tr -d '\r' | tee "myspace-evidence/$scale.txt" || rc=$?
    if (( rc != 0 )) || ! grep -F "PASS myspace API19 scale=$scale" "myspace-evidence/$scale.txt"; then
        # Even a valid failure diagnostic is not a passing frame. Never pull
        # unclaimed/foreign screenshots or replay UI to obtain evidence.
        if python3 -B scripts/ui/focus_failure_evidence.py check myspace "myspace-evidence/$scale.txt"; then
            adb_e shell run-as "$app" cat "files/myspace-grid-$scale-failure.png.b64" </dev/null |
                tr -d '\r\n' | python3 -B scripts/ui/focus_failure_evidence.py copy myspace \
                  "myspace-evidence/$scale.txt" "myspace-evidence/$scale-focus-failure.png" ||
                echo 'owned failure screenshot transport unavailable'
        fi
        python3 -B scripts/ui/myspace_focus_diagnostic.py "$scale" ||
            echo 'MySpace foreign focus diagnostic unavailable'
        if (( rc != 0 )); then exit "$rc"; fi
        exit 1
    fi
    adb_e shell run-as "$app" cat "files/myspace-grid-$scale.png.b64" | tr -d '\r' |
        base64 -d > "myspace-evidence/$scale.png"
    test -s "myspace-evidence/$scale.png"
done
