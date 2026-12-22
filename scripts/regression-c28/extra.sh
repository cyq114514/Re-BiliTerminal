#!/usr/bin/env bash
set -Eeuo pipefail
suite=$1 api=$2 shape=$3
app=com.RobinNotBad.BiliClient.re.test
adb shell input keyevent 82
adb shell svc power stayon true
adb install -r -t pairs/app-debug.apk | grep Success
testapk=pairs/app-debug-androidTest.apk
if [[ $suite == native && $api -lt 28 ]]; then testapk=pairs/kitkatIjkTest.apk; fi
adb install -r -t "$testapk" | grep Success
runner="$app.test/androidx.test.runner.AndroidJUnitRunner"
case $suite in
  consent)
    for phase in fresh restart; do
      adb shell am force-stop "$app"
      timeout 120 adb shell am instrument -w -e phase "$phase" "$app.test/qa.offline.ConsentProbe" | tee "results/$phase.txt"
      grep -F "PASS CONSENT $phase SDK $api" "results/$phase.txt"
    done ;;
  wallpaper) bash scripts/ui/run-wallpaper-picker-fixture.sh "$app" "$app.test" | tee results/wallpaper.txt ;;
  interaction)
    adb shell settings put secure ambient_enabled 0
    adb shell wm dismiss-keyguard
    prefix=com.RobinNotBad.BiliClient.ui
    classes="$prefix.InteractionBacktrackMenuDeviceTest,$prefix.PrivateNicknameDeviceTest,$prefix.MenuBadgeRefreshTest,$prefix.Watch4FeedbackDeviceTest"
    timeout 300 adb shell am instrument -w -r -e class "$classes" -e interaction_watch_shape "$shape" "$runner" | tee results/interaction.txt
    grep -F 'OK (6 tests)' results/interaction.txt ;;
  native)
    ffmpeg -v error -f lavfi -i testsrc2=s=160x90:r=15:d=15 -f lavfi -i sine=duration=15 \
      -map 0:v -c:v libx264 -g 15 -movflags frag_keyframe+empty_moov+dash v.mp4 \
      -map 1:a -c:a aac -movflags frag_keyframe+empty_moov+dash a.mp4
    python3 scripts/regression-c28/ranges.py > results/ranges.txt 2>&1 &
    origin=$!
    trap 'kill "$origin"' EXIT
    curl -fsS --retry 5 --retry-connrefused -r 1-5 http://127.0.0.1:18936/v.mp4 | wc -c | grep -x 5
    url=http://10.0.2.2:18936/
    if ((api < 28)); then
      for mode in MP4 DASH; do
        args=()
        if [[ $mode == DASH ]]; then args=(-e legacyDashAudio "${url}a.mp4"); fi
        timeout 100 adb shell am instrument -w -r -e kitkatFixture "${url}v.mp4" -e legacyExpectedSdk "$api" "${args[@]}" \
          "$app.test/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest" | tee "results/$mode.txt"
        grep -F "PASS: API $api $mode unified IJK software playback" "results/$mode.txt"
      done
    else
      # Per docs/modules/player.md, pass the permitted device loopback address to OkHttp.
      adb reverse tcp:18936 tcp:18936
      prefix=com.RobinNotBad.BiliClient.service.DashPlaybackTest
      cases="$prefix#openSingleFileFallback,$prefix#openBothTracksAndSeek,$prefix#retryFailedVideoAndAudioIndependently"
      timeout 155 adb shell am instrument -w -r -e class "$cases" \
        -e dashFixture http://127.0.0.1:18936/ "$runner" | tee results/seek.txt
      grep -F 'OK (3 tests)' results/seek.txt
      if grep -Eq 'INSTRUMENTATION_STATUS_CODE: -|FAILURES!!!' results/seek.txt; then exit 1; fi
    fi ;;
  *) exit 2 ;;
esac
