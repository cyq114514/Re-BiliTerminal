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
adb shell input keyevent 82
adb shell svc power stayon true
adb install -t pairs/app-debug.apk | grep Success
adb install -t pairs/app-debug-androidTest.apk | grep Success
adb logcat -c
testpkg="$app.test/androidx.test.runner.AndroidJUnitRunner"
method=com.RobinNotBad.BiliClient.ui.DefaultGridBadgeAcceptance
timeout 120 adb shell am instrument -w -r -e class "$method" "$testpkg" | tr -d '\r' | tee results/grid.txt
adb logcat -d -s WearProbe:I | tee results/grid-observations.txt
grep -Fx 'OK (1 test)' results/grid.txt
grep -Fx "INSTRUMENTATION_STATUS: class=$method" results/grid.txt
test "$(grep -c 'INSTRUMENTATION_STATUS_CODE: 0$' results/grid.txt)" = 1
! grep -Eq 'INSTRUMENTATION_STATUS_CODE: -|FAILURES!!!' results/grid.txt || exit 1
check_network | tee -a isolation.txt
