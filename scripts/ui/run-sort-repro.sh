#!/usr/bin/env bash
# Device callback only. The pinned Standard action owns the API30 Wear AVD.
# Usage: bash scripts/ui/run-sort-repro.sh ui-apk new-local-evidence-directory
set -Eeuo pipefail
umask 077
cd "$(git -C "$(dirname "$0")" rev-parse --show-toplevel)"
[[ $# == 2 && ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted ]]
[[ ${GITHUB_JOB:-} == sort-repro && ${GITHUB_EVENT_NAME:-} == pull_request &&
   ${GITHUB_REPOSITORY:-} == cyq114514/Re-BiliTerminal &&
   ${GITHUB_WORKFLOW_REF:-} == "$GITHUB_REPOSITORY/.github/workflows/round-sort-repro.yml@"* &&
   ${GITHUB_HEAD_REF:-} == ci/round-sort-repro-r4-20270102 && ${GITHUB_BASE_REF:-} == main ]]
apk=$1 out=$2
mkdir -- "$out"
trap 'echo "HOLD at line $LINENO" >&2' ERR
# Authenticate the dedicated subject again inside the action-owned callback.
python3 -B scripts/ui/sort_repro_subject.py
export PATH="$ANDROID_HOME/platform-tools:$PATH"
expected_adb="$ANDROID_HOME/platform-tools/adb"
[[ -x "$expected_adb" ]]
observed_adb=$(command -v adb)
observed_adb=$(realpath -e -- "$observed_adb")
expected_adb=$(realpath -e -- "$expected_adb")
[[ "$observed_adb" == "$expected_adb" ]]
printf '%s\n' SDK_ADB_PATH_VERIFIED > "$out/tool-paths.txt"
python3 -B scripts/ui/cache_pilot.py verify-subject "$apk"
cp "$apk/ci-debug-subject.json" "$out/"
app=$apk/debug/app-debug.apk
testapk=$apk/androidTest/debug/app-debug-androidTest.apk
pkg=com.RobinNotBad.BiliClient.re.test
cls=com.RobinNotBad.BiliClient.ui.UiSmokeTest
method=playerMoreSortViaActualSettingsAndDrag
aapt=$(find "${ANDROID_HOME:?}/build-tools" -maxdepth 2 -name aapt2 -type f | sort -V | tail -1)
version=$("$aapt" dump badging "$app" | sed -n "s/^package: .*versionName='\([A-Za-z0-9._+-]*\)'.*$/\1/p")
python3 -B scripts/ui/sort_repro.py prefs "$version" > "$out/prefs.xml"

export ANDROID_SERIAL=emulator-5554 CI_EXPECTED_SERIAL=emulator-5554 CI_EXPECTED_API=30 CI_EXPECTED_ABI=x86 CI_PREFLIGHT_DIR="$out"
# Never start, stop, or remove the AVD here; the action owns its lifecycle.
devices=$(timeout -k 2 15 adb devices | tr -d '\r')
[[ "$devices" == $'List of devices attached\nemulator-5554\tdevice' ]]
device() { timeout -k 2 20 adb -s "$ANDROID_SERIAL" "$@"; }
[[ $(device emu avd name | tr -d '\r') == $'round-watch\nOK' ]]
[[ $(device shell getprop sys.boot_completed | tr -d '\r') == 1 ]]
bash scripts/ci-isolate-emulator.sh
[[ $(device emu avd name | tr -d '\r') == $'round-watch\nOK' ]]
bash scripts/ui/prepare-media-tools.sh verify
{
    device shell wm size
    device shell wm density
    device shell am get-config
    device shell pm list features
} | tr -d '\r' > "$out/profile.txt"
grep -Fx 'Physical size: 384x384' "$out/profile.txt"
grep -Fx 'Physical density: 320' "$out/profile.txt"
grep -Fx 'feature:android.hardware.type.watch' "$out/profile.txt"
grep -Eq '^config: .*[-]round-' "$out/profile.txt"
if grep -q '^Override' "$out/profile.txt"; then exit 3; fi

# One clean install, same opt-outs, real cold start and stop as Standard.
for file in "$app" "$testapk"; do timeout -k 2 90 adb install -r -t "$file"; done
device shell pm clear "$pkg" | tr -d '\r' | grep -Fx Success
for perm in READ_EXTERNAL_STORAGE WRITE_EXTERNAL_STORAGE; do
    device shell pm grant "$pkg" "android.permission.$perm" || :
done
device push "$out/prefs.xml" /data/local/tmp/rebili-ui-prefs.xml
device shell "run-as $pkg sh -c 'mkdir -p shared_prefs && cp /data/local/tmp/rebili-ui-prefs.xml shared_prefs/default.xml && chmod 600 shared_prefs/default.xml'"
for k in window_animation_scale transition_animation_scale animator_duration_scale; do
    device shell settings put global "$k" 0
done
device shell settings put system accelerometer_rotation 0
device shell settings put system screen_off_timeout 1800000
device shell input keyevent KEYCODE_WAKEUP
device shell wm dismiss-keyguard
device shell input keyevent 82
device shell svc power stayon true
device shell settings put secure doze_always_on 0
device shell settings put system ambient_enabled 0
device shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER \
    -n "$pkg/com.RobinNotBad.BiliClient.LauncherDefault" > "$out/cold-start.txt"
grep -q '^Status: ok' "$out/cold-start.txt"
sleep 6
device shell am force-stop "$pkg"
device shell svc wifi disable
device shell svc data disable
device logcat -c
tmp=$(mktemp -d "${RUNNER_TEMP:?}/sort-receipt.XXXXXXXX")
trap 'primary=$?; rm -rf -- "$tmp" || :; exit "$primary"' EXIT
rc=0
timeout -k 5 270 adb shell am instrument -w -r -e class "$cls#$method" -e p2_fixture 1 \
    -e sortRepro round-v1 -e listener com.RobinNotBad.BiliClient.ui.UiReportListener \
    "$pkg.test/androidx.test.runner.AndroidJUnitRunner" > "$out/instrumentation.txt" 2>&1 || rc=$?
echo "$rc" > "$out/exit.txt"
device exec-out run-as "$pkg" cat files/ui-report/TEST-ui-smoke.xml > "$out/case.xml" || :
device logcat -d -v threadtime -s AU-QA:I | grep -E 'AU-QA *: (SORT_POST |PLAYER_MORE_)' > "$out/events.txt" || :
device pull "/sdcard/Android/data/$pkg/files/ui-shots" "$out/shots" || :
if grep -Fq '[sort-empty-v1 ' "$out/case.xml" &&
    device exec-out run-as "$pkg" cat files/sort-post.txt > "$tmp/post" &&
    grep -q '^SORT_POST_V1 afterFailure=true ' "$tmp/post"; then
    cp "$tmp/post" "$out/sort-post.txt"
    if device exec-out run-as "$pkg" cat files/sort-post.png > "$tmp/png" &&
        python3 -B scripts/ui/sort_repro.py check-shot "$tmp/png"; then
        cp "$tmp/png" "$out/sort-post.png"
    fi
fi
verify_rc=0
python3 -B scripts/ui/sort_repro.py verify "$out" || verify_rc=$?
if (( rc != 0 )); then exit "$rc"; fi
exit "$verify_rc"
