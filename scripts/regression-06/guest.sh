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
bash scripts/ci-isolate-emulator.sh | tee -a isolation.txt
export UI_ARCH=x86 UI_API="$api" UI_TARGET="$target" UI_PROFILE="$profile" UI_AVD="$avd" UI_LABEL="$lane"
export UI_REPORT_DIR=ui-report UI_APK_DIR=pairs UI_ACCEPTANCE_RUN=true UI_ROUND=0
export UI_SHAPE=$shape UI_DEVICE_ID="$shape-watch"
if [[ $shape == round ]]; then UI_ROUND=1; fi
case $lane in
  focus-28-round) method=UiSmokeTest#homeRecommendPage ;;
  focus-28-square) method=WearEdgeMotionDeviceTest#recommendationScrollClickReuseAndMotionOff ;;
  nickname-28-square) method=PrivateNicknameDeviceTest#longNicknameMovesWithoutEllipsisAndRebindResets ;;
  *) exit 2 ;;
esac
# Same original preparation, no changes to the signed Debug test APK or method.
sed '/^QUALIFIED_CLASSES=()/,$d' scripts/ui/run-on-device.sh > "$RUNNER_TEMP/setup.sh"
source "$RUNNER_TEMP/setup.sh"
selected=com.RobinNotBad.BiliClient.ui.$method
# Background observer only. Never dump raw UI hierarchies or logcat.
(
  for n in 1 2 3 4 5 6 7; do
    sleep 4
    timeout 5 adb shell dumpsys window windows | grep -E 'mCurrentFocus=|mFocusedApp=' | head -2
    if [[ $n == 2 || $n == 6 ]]; then timeout 5 adb exec-out screencap -p > "results/observe-$n.png"; fi
  done
) > results/focus.txt &
observer=$!
rc=0
timeout 250 adb shell am instrument -w -r -e class "$selected" "${TEST_ARGS[@]}" \
  -e listener com.RobinNotBad.BiliClient.ui.UiReportListener \
  "$TEST_PKG/androidx.test.runner.AndroidJUnitRunner" | tee results/filtered.txt || rc=$?
if kill -0 "$observer" 2>/dev/null; then kill "$observer"; fi
if wait "$observer"; then echo "Observer completed"; else echo "Observer exit $?"; fi
cat results/focus.txt
check_network | tee -a isolation.txt
[[ $rc == 0 ]]
grep -F 'OK (1 test)' results/filtered.txt
if grep -Eq 'INSTRUMENTATION_STATUS_CODE: -|FAILURES!!!' results/filtered.txt; then exit 1; fi
