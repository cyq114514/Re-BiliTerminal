#!/usr/bin/env bash
# Separate GitHub-hosted Linux/KVM job only. Preinstall API30 android-wear x86.
# Usage: bash scripts/ui/run-sort-repro.sh ui-apk new-local-evidence-directory
set -Eeuo pipefail
umask 077
cd "$(git -C "$(dirname "$0")" rev-parse --show-toplevel)"
[[ $# == 2 && ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted ]]
[[ ${GITHUB_JOB:-} == sort-repro && ${GITHUB_EVENT_NAME:-} == pull_request &&
   ${GITHUB_REPOSITORY:-} == cyq114514/Re-BiliTerminal &&
   ${GITHUB_WORKFLOW_REF:-} == "$GITHUB_REPOSITORY/.github/workflows/round-sort-repro.yml@"* &&
   ${GITHUB_HEAD_REF:-} == ci/round-sort-repro-r3-20270102 && ${GITHUB_BASE_REF:-} == main ]]
apk=$1 out=$2
mkdir -- "$out"
trap 'echo "HOLD at line $LINENO" >&2' ERR
# Bind every tool lookup to the exact official SDK paths provisioned by this job.
sdk_bin=${SORT_SDK_CMDLINE_BIN:?}
[[ "$sdk_bin" == "$ANDROID_HOME"/cmdline-tools/*/bin ]]
export PATH="$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$sdk_bin:$PATH"
bind_tool() {
    local name=$1 expected=$2 observed
    [[ -x "$expected" ]] || return 1
    observed=$(command -v "$name") || return 1
    observed=$(realpath -e -- "$observed") || return 1
    expected=$(realpath -e -- "$expected") || return 1
    [[ "$observed" == "$expected" ]]
}
bind_tool adb "$ANDROID_HOME/platform-tools/adb"
bind_tool emulator "$ANDROID_HOME/emulator/emulator"
bind_tool avdmanager "$sdk_bin/avdmanager"
printf '%s\n' SDK_TOOL_PATHS_VERIFIED > "$out/tool-paths.txt"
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
devices=$(timeout -k 2 15 adb devices | tr -d '\r')
[[ $devices == 'List of devices attached' ]]
# Fail before provisioning unless safe bounded Linux pidfd cleanup is available.
python3 -B scripts/ui/sort_cleanup.py supported
home=$(mktemp -d "${RUNNER_TEMP:?}/sort.XXXXXXXX")
export ANDROID_AVD_HOME=$home
name=sort-${home##*.}
pid= birth=
cleanup() {
    local primary=$? cleanup_rc=0
    trap - EXIT
    if [[ -n $pid ]]; then
        python3 -B scripts/ui/sort_cleanup.py stop "$pid" "$$" "$birth" > "$out/cleanup.txt" 2>&1 || cleanup_rc=$?
    else
        printf '%s\n' 'NO_EMULATOR_STARTED' > "$out/cleanup.txt"
    fi
    if [[ -f $home/boot.log ]]; then cp "$home/boot.log" "$out/boot.log" || cleanup_rc=1; fi
    # Never remove an AVD still running or not proven retired.
    if [[ $cleanup_rc == 0 ]]; then
        rm -rf -- "$home" || cleanup_rc=$?
    fi
    if [[ $primary != 0 ]]; then exit "$primary"; fi
    exit "$cleanup_rc"
}
trap cleanup EXIT
trap 'exit 143' TERM
trap 'exit 130' INT
timeout -k 2 60 avdmanager create avd -n "$name" -k 'system-images;android-30;android-wear;x86' \
    -d wearos_small_round <<<no
"$ANDROID_HOME/emulator/emulator" -avd "$name" -port 5554 -wipe-data -no-snapshot \
    -no-window -gpu swiftshader_indirect -noaudio -no-boot-anim -camera-back none -camera-front none \
    >"$home/boot.log" 2>&1 &
pid=$!
birth=$(python3 -B scripts/ui/sort_cleanup.py identity "$pid" "$$")
device() { timeout -k 2 20 adb -s "$ANDROID_SERIAL" "$@"; }
timeout -k 2 90 adb wait-for-device
device emu avd name | tr -d '\r' | grep -Fx "$name"
timeout -k 2 240 adb shell 'until [ "$(getprop sys.boot_completed)" = 1 ]; do sleep 2; done'
kill -0 "$pid"
bash scripts/ci-isolate-emulator.sh
device emu avd name | tr -d '\r' | grep -Fx "$name"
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
rc=0
timeout -k 5 270 adb shell am instrument -w -r -e class "$cls#$method" -e p2_fixture 1 \
    -e sortRepro round-v1 -e listener com.RobinNotBad.BiliClient.ui.UiReportListener \
    "$pkg.test/androidx.test.runner.AndroidJUnitRunner" > "$out/instrumentation.txt" 2>&1 || rc=$?
echo "$rc" > "$out/exit.txt"
device exec-out run-as "$pkg" cat files/ui-report/TEST-ui-smoke.xml > "$out/case.xml" || :
device logcat -d -v threadtime -s AU-QA:I | grep -E 'AU-QA *: (SORT_POST |PLAYER_MORE_)' > "$out/events.txt" || :
device pull "/sdcard/Android/data/$pkg/files/ui-shots" "$out/shots" || :
if grep -Fq '[sort-empty-v1 ' "$out/case.xml" &&
    device exec-out run-as "$pkg" cat files/sort-post.txt > "$home/post" &&
    grep -q '^SORT_POST_V1 afterFailure=true ' "$home/post"; then
    cp "$home/post" "$out/sort-post.txt"
    if device exec-out run-as "$pkg" cat files/sort-post.png > "$home/png" &&
        python3 -B scripts/ui/sort_repro.py check-shot "$home/png"; then
        cp "$home/png" "$out/sort-post.png"
    fi
fi
python3 -B scripts/ui/sort_repro.py verify "$out"
