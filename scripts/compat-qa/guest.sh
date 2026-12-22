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
  compat-19|settings-19|short-*|pull-*|recommend-*|myspace*-*) args=(-skin 240x240 -dpi-device 160) ;;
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
app=com.RobinNotBad.BiliClient.re.test
for key in window_animation_scale transition_animation_scale animator_duration_scale; do
    adb shell settings put global "$key" 0
done
bash scripts/ci-isolate-emulator.sh | tee -a isolation.txt
adb shell dumpsys battery unplug
adb shell settings put secure doze_always_on 0
adb shell settings put system ambient_enabled 0
adb shell wm dismiss-keyguard
if [[ $suite == compat ]]; then
  adb shell input keyevent 82
  adb shell svc power stayon true
  adb shell settings put system screen_off_timeout 1800000
  if ((api >= 21)); then adb shell wm density 160; fi
  adb install -t pairs/app-debug.apk | grep Success
  adb install -t pairs/app-debug-androidTest.apk | grep Success
  runner="$app.test/com.RobinNotBad.BiliClient.ui.KitkatWatchUiDeviceTest"
  for section in legacy-resources codename; do
    adb shell am force-stop "$app"
    adb shell am instrument -w -e suite "$section" -e scale 100 -e shape phone "$runner" | tr -d '\r' | tee "results/$section.txt"
    grep -F "PASS ${section/-/ } SDK $api" "results/$section.txt"
  done
else
  export UI_ARCH=x86 UI_API="$api" UI_TARGET="$target" UI_PROFILE="$profile" UI_AVD="$avd" UI_LABEL="$lane"
  export UI_REPORT_DIR=ui-report UI_APK_DIR=pairs UI_ACCEPTANCE_RUN=true UI_ROUND=0
  export UI_SHAPE=$shape UI_DEVICE_ID="$shape-watch"
  if [[ $shape == round ]]; then UI_ROUND=1; fi
  sed '/^QUALIFIED_CLASSES=()/,$d' scripts/ui/run-on-device.sh > "$RUNNER_TEMP/setup.sh"
  source "$RUNNER_TEMP/setup.sh"
  methods=(MenuBadgeRefreshTest)
  if [[ $suite == probes && $api == 28 ]]; then
    methods+=(PrivateNicknameDeviceTest)
    if [[ $shape == square ]]; then methods+=(WearEdgeMotionDeviceTest#recommendationScrollClickReuseAndMotionOff); fi
  elif [[ $suite == probes ]]; then
    methods=(PlayerResumeDeviceTest#qualityDialogsWorkUnderNativePlayerTheme)
  fi
  failed=0
  for m in "${methods[@]}"; do
    adb logcat -c
    rc=0
    timeout 220 adb shell am instrument -w -r -e class "com.RobinNotBad.BiliClient.ui.$m" "${TEST_ARGS[@]}" \
      "$TEST_PKG/androidx.test.runner.AndroidJUnitRunner" | tee "results/$m.txt" || rc=$?
    adb logcat -d -s WearProbe:I | tee "results/$m-times.txt"
    if [[ $rc != 0 ]] || ! grep -Fq 'OK (1 test)' "results/$m.txt" || grep -Eq 'INSTRUMENTATION_STATUS_CODE: -|FAILURES!!!' "results/$m.txt"; then failed=1; fi
  done
  check_network | tee -a isolation.txt
  exit "$failed"
fi
check_network | tee -a isolation.txt
