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
if [[ $suite == myspace ]]; then
  # Recreate the original namespace-only fixture. QEMU/ADB are confined before launch.
  adb shell settings put global airplane_mode_on 1
  adb shell am broadcast -a android.intent.action.AIRPLANE_MODE --ez state true
  apk=app/build/outputs/apk
  mkdir -p "$apk"/{debug,androidTest/debug}
  cp pairs/app-debug.apk "$apk/debug/"
  cp pairs/app-debug-androidTest.apk "$apk/androidTest/debug/"
  bash scripts/ui/myspace-kitkat.sh
else
  export UI_ARCH=x86 UI_API="$api" UI_TARGET="$target" UI_PROFILE="$profile" UI_AVD="$avd" UI_LABEL="$lane"
  export UI_REPORT_DIR=ui-report UI_APK_DIR=pairs UI_ACCEPTANCE_RUN=true UI_ROUND=0
  export UI_SHAPE=$shape UI_DEVICE_ID="$shape-watch"
  if [[ $shape == round ]]; then UI_ROUND=1; fi
  sed '/^QUALIFIED_CLASSES=()/,$d' scripts/ui/run-on-device.sh > "$RUNNER_TEMP/setup.sh"
  source "$RUNNER_TEMP/setup.sh"
  methods=(WearEdgeMotionDeviceTest#recommendationScrollClickReuseAndMotionOff)
  # The host contains only lo before adb and QEMU launch. Observe the same cold start
  # without the additional guest fast-failure rule to discriminate focus from I/O.
  (
    for n in {1..14}; do
      sleep 2
      adb shell dumpsys window windows | grep -F mCurrentFocus=
    done
  ) &
  observer=$!
  failed=0
  for m in "${methods[@]}"; do
    adb logcat -c
    rc=0
    timeout 220 adb shell am instrument -w -r -e class "com.RobinNotBad.BiliClient.ui.$m" "${TEST_ARGS[@]}" \
      "$TEST_PKG/androidx.test.runner.AndroidJUnitRunner" | tee "results/$m.txt" || rc=$?
    adb logcat -d -s WearProbe:I | tee "results/$m-times.txt"
    if [[ $rc != 0 ]] || ! grep -Fq 'OK (1 test)' "results/$m.txt" || grep -Eq 'INSTRUMENTATION_STATUS_CODE: -|FAILURES!!!' "results/$m.txt"; then failed=1; fi
  done
  if kill -0 "$observer" 2>/dev/null; then kill "$observer"; fi
  check_network | tee -a isolation.txt
  exit "$failed"
fi
check_network | tee -a isolation.txt
