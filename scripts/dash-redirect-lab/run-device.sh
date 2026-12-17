#!/usr/bin/env bash
set -euo pipefail
cd "$(git rev-parse --show-toplevel)"
api="${1:?Android API level required}"
app="com.RobinNotBad.BiliClient.re.redirectlab.test"
test_pkg="$app.test"
mkdir -p dash-redirect-device
(cd dash-redirect-artifact && sha256sum -c SHA256SUMS)
fixture="$(mktemp -d)"
server=""
cleanup() {
  if [[ -n "$server" ]]; then kill "$server" || true; fi
  rm -rf "$fixture"
}
trap cleanup EXIT
ffmpeg -v error -f lavfi -i 'testsrc2=320x180:r=15' -t 15 -an -c:v libx264 -pix_fmt yuv420p \
  -preset ultrafast -movflags frag_keyframe+empty_moov+default_base_moof "$fixture/video.mp4"
ffmpeg -v error -f lavfi -i 'sine=frequency=440:sample_rate=44100' -t 15 -vn -c:a aac \
  -movflags frag_keyframe+empty_moov+default_base_moof "$fixture/audio.m4a"
python3 scripts/dash-redirect-lab/fixture-server.py "$fixture" &
server=$!
for _ in {1..20}; do curl -fsS --range 0-1 http://127.0.0.1:18726/video.mp4 >/dev/null && break; sleep 1; done
curl -fsS --range 0-1 http://127.0.0.1:18726/audio.m4a >/dev/null
# Ensure the deliverable installs, separately from the non-obfuscated legacy harness.
adb install -r dash-redirect-artifact/Re-DASH-redirect-lab-release.apk | tee dash-redirect-device/release-install.txt
grep -qx 'Success' dash-redirect-device/release-install.txt
adb install -r dash-redirect-artifact/re-dash-legacy-debug.apk
adb install -r dash-redirect-artifact/re-dash-legacy-tests.apk
for reuse in 0 1; do
  adb shell am instrument -w -e legacyExpectedSdk "$api" \
    -e kitkatFixture http://10.0.2.2:18726/video.mp4 -e legacyDashAudio http://10.0.2.2:18726/audio.m4a \
    -e legacyRedirectReuse "$reuse" "$test_pkg/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest" |
    tee "dash-redirect-device/native-${api}-reuse-${reuse}.txt"
  grep -F "PASS: API $api DASH unified IJK software playback" "dash-redirect-device/native-${api}-reuse-${reuse}.txt"
done
