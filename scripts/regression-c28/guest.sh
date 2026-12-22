#!/usr/bin/env bash
set -Eeuo pipefail
trap 'echo "::error::offline lane $lane stopped at line $LINENO"' ERR
check_network() {
  python3 - <<'PY'
import socket,os,subprocess
ns=os.readlink('/proc/self/ns/net')
assert os.getuid()!=0 and ns!=os.environ['outer']
assert [n for i,n in socket.if_nameindex()]==['lo']
for af in ['-4','-6']:
    assert not subprocess.check_output(['ip',af,'route','show','default']).strip()
print("ISOLATED",ns,os.environ['BASE'],os.environ['GITHUB_SHA'],os.environ['lane'],'only lo, no default IPv4/IPv6 routes')
PY
}
check_network | tee isolation.txt
adb start-server
args=()
case $lane in
  settings-19|short-*|pull-*|recommend-*|myspace*-*) args=(-skin 240x240 -dpi-device 160) ;;
esac
if [[ $api == 19 ]]; then args+=(-memory 512); fi
if [[ $api == 21 ]]; then args+=(-memory 768); fi
"$ANDROID_HOME/emulator/emulator" -avd "$avd" -port 5554 -no-window -gpu swiftshader_indirect -noaudio -no-boot-anim -no-snapshot -camera-back none -camera-front none "${args[@]}" > "$RUNNER_TEMP/emulator.log" 2>&1 &
pid=$!
cleanup() {
  rc=$?
  trap - EXIT
  if ((rc)); then tail -35 "$RUNNER_TEMP/emulator.log"; fi
  if kill -0 "$pid" 2>/dev/null; then kill -KILL "$pid"; fi
  exit "$rc"
}
trap cleanup EXIT
until timeout 10 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' | grep -Fxq 1; do
  kill -0 "$pid"
  (( SECONDS < 720 ))
  sleep 4
done
check_network | tee -a isolation.txt
[[ $(readlink "/proc/$pid/ns/net") == "$(readlink /proc/self/ns/net)" ]]
[[ $(adb shell getprop ro.build.version.sdk | tr -d '\r') == "$api" ]]
[[ $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 || $(adb shell getprop ro.boot.qemu | tr -d '\r') == 1 ]]
installed=$(adb shell pm list packages | tr -d '\r')
grep -Fxq 'package:android' <<<"$installed"
if grep -Fq com.RobinNotBad.BiliClient <<<"$installed"; then exit 2; fi
echo "Confirmed QEMU API $api in same isolated namespace and package absent before install" | tee -a isolation.txt
adb shell wm size
adb shell wm density
case $suite in
  ui|picker|settings|recommend|myspace|anime)
    for key in window_animation_scale transition_animation_scale animator_duration_scale; do
      adb shell settings put global "$key" 0
    done ;;
esac
# Reuse the embedded assertions verbatim from the pinned workflows.
extract_script() {
  sed -n "/<<'$2'$/,/^          $2$/p" ".github/workflows/$1.yml" | sed '1d;$d;s/^          //' > "$RUNNER_TEMP/assert.sh"
  test -s "$RUNNER_TEMP/assert.sh"
  bash -n "$RUNNER_TEMP/assert.sh"
}
app=com.RobinNotBad.BiliClient.re.test
debug=pairs/app-debug.apk
tests=pairs/app-debug-androidTest.apk
apk=app/build/outputs/apk
mkdir -p "$apk"/{debug,androidTest/debug}
cp "$debug" "$apk/debug/"
case $suite in
  settings|recommend|pull|short) cp pairs/kitkatWatchUiTest.apk "$apk/androidTest/debug/app-debug-androidTest.apk" ;;
esac
case $suite in
  backup)
    adb install -r -t "$debug" | grep Success
    adb install -r -t "$tests" | grep Success
    if ((api >= 23)); then
      for perm in READ_EXTERNAL_STORAGE WRITE_EXTERNAL_STORAGE; do
        adb shell pm grant "$app" "android.permission.$perm"
      done
    fi
    for phase in fresh restart; do
      adb shell am force-stop "$app"
      timeout 100 adb shell am instrument -w -e phase "$phase" "$app.test/qa.offline.BackupProbe" | tee "results/$phase.txt"
      grep -F "PASS BACKUP $phase SDK $api" "results/$phase.txt"
    done ;;
  pages)
    adb shell input keyevent 82
    adb shell svc power stayon true
    adb install -r -t "$debug" | grep Success
    adb install -r -t "$tests" | grep Success
    timeout 150 adb shell am instrument -w -r -e class qa.offline.OfflinePageTest -e scope isolated \
      "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee results/pages.txt
    grep -F 'OK (3 tests)' results/pages.txt ;;
  nickname)
    adb shell input keyevent 82
    adb shell svc power stayon true
    adb shell wm dismiss-keyguard
    adb install -r -t "$debug" | grep Success
    adb install -r -t "$tests" | grep Success
    timeout 120 adb shell am instrument -w -r -e class com.RobinNotBad.BiliClient.ui.PrivateNicknameDeviceTest \
      "$app.test/androidx.test.runner.AndroidJUnitRunner" | tee results/nickname.txt
    grep -F 'OK (1 test)' results/nickname.txt ;;
  consent|interaction|native|wallpaper) bash scripts/regression-c28/extra.sh "$suite" "$api" "$shape" ;;
  dash) bash scripts/dash-core-qa/run-device.sh "$api" "$debug" pairs/kitkatIjkTest.apk ;;
  anime)
    mkdir third-qa-apks
    cp "$debug" third-qa-apks/debug.apk
    cp pairs/kitkatIjkTest.apk third-qa-apks/tests.apk
    if [[ $api == 19 ]]; then shape=kitkat; elif [[ $api == 21 ]]; then shape=lollipop; fi
    bash scripts/animeko-qa/run-device.sh "$api" "${shape:-phone}" ;;
  ui|watch|focus|onboarding)
    export UI_ARCH=x86 UI_API="$api" UI_TARGET="$target" UI_PROFILE="$profile" UI_AVD="$avd" UI_LABEL="$lane"
    export UI_REPORT_DIR=ui-report UI_APK_DIR=ui-apk UI_ACCEPTANCE_RUN=true UI_ROUND=0
    export UI_SHAPE=$shape UI_DEVICE_ID="$shape-watch"
    if [[ $shape == round ]]; then UI_ROUND=1; fi
    if [[ $api == 19 ]]; then UI_SHAPE=legacy-phone; UI_DEVICE_ID=kitkat-phone; fi
    if [[ $api == 26 ]]; then UI_SHAPE=phone-small; UI_DEVICE_ID=small-phone; fi
    mkdir ui-apk
    cp "$debug" "$tests" ui-apk/
    (cd ui-apk && sha256sum *.apk > acceptance.sha256)
    printf 'application_baseline=%s\nrunner_commit=%s\n' "$BASE" "$GITHUB_SHA" > ui-apk/acceptance-build.txt
    if [[ $suite == focus || $suite == onboarding ]]; then bash scripts/regression-c28/focus.sh; elif [[ $suite == watch ]]; then bash scripts/ui/watch-acceptance-on-device.sh; else bash scripts/ui/run-on-device.sh; fi ;;
  settings)
    mkdir -p "settings-baseline/$apk/debug"
    cp pairs/old.apk "settings-baseline/$apk/debug/app-debug.apk"
    if [[ $api == 19 ]]; then shape=legacy-square; elif [[ $api == 21 ]]; then shape=phone; fi
    sed '/^install_apk "settings-baseline\//r scripts/regression-c28/legacy-prefs.sh' scripts/ui/settings-acceptance.sh > "$RUNNER_TEMP/paired.sh"
    grep -q SEEDED_LEGACY_OFF "$RUNNER_TEMP/paired.sh"
    bash "$RUNNER_TEMP/paired.sh" "$api" "$shape"
    sed -n '/^          mkdir -p settings-evidence\//,/^          PY$/p' .github/workflows/settings-acceptance.yml | sed 's/^          //' > "$RUNNER_TEMP/compare.sh"
    test -s "$RUNNER_TEMP/compare.sh"
    bash -euo pipefail "$RUNNER_TEMP/compare.sh" ;;
  qookie)
    mkdir apks
    cp "$debug" apks/app.apk
    cp "$tests" apks/smoke.apk
    cp pairs/kitkatWatchUiTest.apk apks/wheel.apk
    extract_script qookie-159 SCRIPT
    bash "$RUNNER_TEMP/assert.sh" "$api" | tee results/menu.txt ;;
  picker)
    mkdir -p picker-apk/{debug,androidTest/debug}
    cp "$debug" picker-apk/debug/
    cp pairs/watchVideoPickerTest.apk picker-apk/androidTest/debug/app-debug-androidTest.apk
    ffmpeg -hide_banner -loglevel error -f lavfi -i testsrc2=size=160x120:rate=12 -t 12 -an -c:v libx264 -bf 0 -pix_fmt yuv420p -movflags +faststart "$RUNNER_TEMP/RePicker-fixture.mp4"
    bash scripts/ui/watch-video-picker.sh "$api" "${shape:-square}" ;;
  recommend)
    adb shell dumpsys battery unplug
    adb shell input keyevent 224
    adb shell wm dismiss-keyguard
    # The three detail transitions passed. Reproduce only the blocked layout suite.
    adb shell settings put secure doze_always_on 0
    adb shell settings put secure ambient_enabled 0
    adb shell settings put system screen_off_timeout 1800000
    adb shell settings put secure immersive_mode_confirmations confirmed
    sed -n '1,/^shapes=/p; /^# Restore the untouched layout/,$p' scripts/ui/recommend-cards.sh > "$RUNNER_TEMP/cards-only.sh"
    bash "$RUNNER_TEMP/cards-only.sh" "$api" "$shape" ;;
  myspace150|myspace180)
    # The 100% failure stopped the original loop. Start a fresh AVD for each untouched scale.
    cp pairs/mySpaceGridTest.apk "$apk/androidTest/debug/app-debug-androidTest.apk"
    scale=${suite#myspace}
    sed "s/^for scale in 100 150 180; do$/for scale in $scale; do/" scripts/ui/myspace-kitkat.sh > "$RUNNER_TEMP/one-scale.sh"
    grep -Fx "for scale in $scale; do" "$RUNNER_TEMP/one-scale.sh"
    bash "$RUNNER_TEMP/one-scale.sh" ;;
  myspace)
    adb shell settings put global airplane_mode_on 1
    adb shell am broadcast -a android.intent.action.AIRPLANE_MODE --ez state true
    cp pairs/mySpaceGridTest.apk "$apk/androidTest/debug/app-debug-androidTest.apk"
    bash scripts/ui/myspace-kitkat.sh ;;
  pull)
    mkdir evidence
    extract_script kitkat-pull-refresh SCRIPT
    bash "$RUNNER_TEMP/assert.sh" ;;
  short)
    ffmpeg -hide_banner -loglevel error -f lavfi -i testsrc2=size=240x180:rate=12 -f lavfi -i sine=frequency=440 -t 10 -c:v libx264 -preset ultrafast -crf 31 -pix_fmt yuv420p -c:a aac -b:a 32k -movflags +faststart "$RUNNER_TEMP/clip.mp4"
    extract_script short-video-legacy CHECK
    bash "$RUNNER_TEMP/assert.sh" | tee results/short.txt ;;
  cache|live)
    adb shell input keyevent 82
    adb install -r -t "$debug" | grep Success
    adb install -r -t "$tests" | grep Success
    if [[ $suite == cache ]]; then
      bash scripts/ui/make-long-cache-fixture.sh "$RUNNER_TEMP/cache"
      bash scripts/ui/run-long-cache-acceptance.sh "$RUNNER_TEMP/cache" candidate | tee results/cache.txt
      adb logcat -d -s CacheQA:I '*:S' | tee results/cache-trace.txt
      grep -F 'OK (1 test)' results/cache.txt
      grep -F 'SUMMARY suite=candidate all cases observed' results/cache-trace.txt
      grep -F offline_green_frame results/cache-trace.txt
    else
      bash scripts/live-recovery-qa/run-device.sh "$app" "$app.test" results/live
    fi ;;
  *) exit 2 ;;
esac
check_network | tee -a isolation.txt
