#!/usr/bin/env bash
# Run only reported failures with original offline setup and unchanged assertions.
set -Eeuo pipefail
prefix=com.RobinNotBad.BiliClient.ui
stall="$prefix.PlayerBatteryAudioDeviceTest#stalledOnlineVodReloadsOnceAndResumesNearItsPosition"
case "$lane" in
  focus-26) selected="$stall"; count=1 ;;
  focus-28-square)
    selected="$prefix.UiSmokeTest#videoDetailPage,$prefix.WearEdgeMotionDeviceTest#recommendationScrollClickReuseAndMotionOff,$stall"; count=3 ;;
  focus-28-round) selected="$prefix.UiSmokeTest#homeRecommendPage"; count=1 ;;
  focus-30-round) selected="$prefix.PlayerResumeDeviceTest#qualityDialogsWorkUnderNativePlayerTheme,$prefix.PlayerResumeDeviceTest#sideControlsKeepTheirGeometryUntilFadeCompletes"; count=2 ;;
  onboarding-28-round)
    sed '/^marker=watch-acceptance-reinstall-v1/,$d' scripts/ui/watch-acceptance-on-device.sh > "$RUNNER_TEMP/onboarding.sh"
    echo 'exit "$fresh_exit"' >> "$RUNNER_TEMP/onboarding.sh"
    exec bash "$RUNNER_TEMP/onboarding.sh" ;;
  *) exit 2 ;;
esac
# Pin the same preference, synthetic media and per-shape fixture setup.
sed '/^QUALIFIED_CLASSES=()/,$d' scripts/ui/run-on-device.sh > "$RUNNER_TEMP/setup.sh"
source "$RUNNER_TEMP/setup.sh"
timeout 650 adb shell am instrument -w -r -e class "$selected" "${TEST_ARGS[@]}" \
    -e listener com.RobinNotBad.BiliClient.ui.UiReportListener \
    "$TEST_PKG/androidx.test.runner.AndroidJUnitRunner" | tee results/filtered.txt
grep -F 'OK (' results/filtered.txt | grep -E "OK \\($count tests?\\)"
if grep -Eq 'INSTRUMENTATION_STATUS_CODE: -|FAILURES!!!' results/filtered.txt; then exit 1; fi
