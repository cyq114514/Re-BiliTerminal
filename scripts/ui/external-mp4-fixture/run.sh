#!/usr/bin/env bash
# Opt-in device test; caller installs the exact debug app on a disposable emulator first.
set -euo pipefail
ROOT="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
: "${ANDROID_SERIAL:?Set ANDROID_SERIAL to a disposable emulator-NNNN}"
: "${ANDROID_SDK_ROOT:=${ANDROID_HOME:-}}"
: "${ANDROID_SDK_ROOT:?Set ANDROID_SDK_ROOT}"
: "${APP_ID:=com.RobinNotBad.BiliClient.re.test}"
: "${EXPECTED_API:?Set EXPECTED_API to the test emulator API}"
[[ "$ANDROID_SERIAL" =~ ^emulator-[0-9]+$ ]] || { echo "Refusing non-emulator device"; exit 2; }
ADB=(adb -s "$ANDROID_SERIAL")
[[ "$("${ADB[@]}" shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]] || { echo "Not an Android emulator"; exit 2; }
[[ "$("${ADB[@]}" shell getprop ro.build.version.sdk | tr -d '\r')" == "$EXPECTED_API" ]] || { echo "Wrong emulator API"; exit 2; }
[[ "$APP_ID" =~ ^[A-Za-z][A-Za-z0-9_.]*$ ]] || { echo "Invalid Android package"; exit 2; }
"${ADB[@]}" shell run-as "$APP_ID" id | grep -q 'uid=' || { echo "Install candidate debug APK first"; exit 2; }

FIXTURE=org.rebiliterminal.fixture.externalmp4
if "${ADB[@]}" shell pm list packages "$FIXTURE" | tr -d '\r' | grep -qx "package:$FIXTURE"; then
  echo "Refusing to replace an already installed test fixture. Use a clean emulator."
  exit 2
fi
WORK="$(mktemp -d)"
INSTALLED=0
CASE_MODE=
CAPTURE_DIR=
device() { timeout --kill-after=1s "$@"; }
diagnostics() {
  local file="$WORK/fixture-diagnostics.txt" sample
  {
    printf 'API %s, case %s, target uid=%s, fixture uid=%s\n' \
        "$EXPECTED_API" "$CASE_MODE" "${APP_UID:-unknown}" "${FIXTURE_UID:-unknown}"
    device 4s "${ADB[@]}" logcat -b main -d -s ExternalMp4Fixture:I ActivityManager:I ActivityTaskManager:I AndroidRuntime:E 2>&1 \
        | grep -E 'ExternalMp4Fixture|ExternalLocalVideoActivity|activity\.player\.PlayerActivity|org\.rebiliterminal\.fixture\.externalmp4' \
        | tail -n 60 || true
    if [[ "$EXPECTED_API" == 19 && "$CASE_MODE" == granted ]]; then
      printf '\nNative player and renderer (synthetic fixture only):\n'
      device 4s "${ADB[@]}" logcat -b main -d -s IJKMEDIA:V IjkMediaPlayer:V \
          ijk-load:V player:V MediaCodec:V ACodec:V OMXClient:V BufferQueue:W \
          SurfaceTexture:W GLConsumer:W AndroidRuntime:E 2>&1 | tail -n 100 || true
      printf '\nCompositor probe attempts:\n'
      tail -n 45 "$WORK/frame-metrics.txt" 2>/dev/null || true
    fi
    device 4s "${ADB[@]}" shell dumpsys activity activities 2>&1 \
        | grep -E 'mResumedActivity|topResumedActivity|ExternalLocalVideoActivity|activity\.player\.PlayerActivity|org\.rebiliterminal\.fixture\.externalmp4' \
        | tail -n 40 || true
  } >"$file"
  if [[ -n "${OUT_DIR:-}" ]]; then
    mkdir -p "$OUT_DIR"
    cp "$file" "$OUT_DIR/external-mp4-api$EXPECTED_API-$CASE_MODE-diagnostics.txt"
    if [[ "$EXPECTED_API" == 19 && "$CASE_MODE" == granted ]]; then
      for sample in first last; do
        if [[ -s "$WORK/frame-$sample.png" ]]; then
          cp "$WORK/frame-$sample.png" "$OUT_DIR/external-mp4-api19-granted-$sample.png"
        fi
      done
    fi
  fi
  cat "$file"
}
prepare_legacy_capture() {
  local suffix="${WORK##*.}" dir raw
  [[ "$suffix" =~ ^[A-Za-z0-9]+$ ]] || return 1
  dir="/data/local/tmp/rebili-pr74-$suffix"
  raw="$(device 4s "${ADB[@]}" shell "umask 077; mkdir '$dir' && echo AB74_CAPTURE_DIR_READY" | tr -d '\r')" || return 1
  grep -Fxq AB74_CAPTURE_DIR_READY <<<"$raw" || return 1
  CAPTURE_DIR="$dir"
}
capture_frame() {
  if [[ "$EXPECTED_API" == 19 ]]; then
    local target="$CAPTURE_DIR/frame.png" raw
    # KitKat adbd has no exec-out. Keep PNG bytes out of the legacy shell PTY.
    raw="$(device 4s "${ADB[@]}" shell "rm -f '$target' && screencap -p '$target' && echo AB74_FRAME_READY" | tr -d '\r')" || return 1
    grep -Fxq AB74_FRAME_READY <<<"$raw" || { echo "No API19 screencap completion marker" >&2; return 1; }
    device 5s "${ADB[@]}" pull "$target" "$WORK/frame.png" >&2
  else
    device 4s "${ADB[@]}" exec-out screencap -p >"$WORK/frame.png"
  fi
}
cleanup() {
  local rc=$?
  if [[ "$rc" != 0 && -n "$CASE_MODE" ]]; then diagnostics || true; fi
  if [[ -n "$CAPTURE_DIR" ]]; then
    device 5s "${ADB[@]}" shell "rm -f '$CAPTURE_DIR/frame.png'; rmdir '$CAPTURE_DIR'" >/dev/null 2>&1 || true
  fi
  if (( INSTALLED )); then device 6s "${ADB[@]}" uninstall "$FIXTURE" >/dev/null || true; fi
  rm -rf -- "$WORK"
  return "$rc"
}
trap cleanup EXIT
trap 'exit 124' TERM
BUILD_TOOLS="${BUILD_TOOLS:-$(find "$ANDROID_SDK_ROOT/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)}"
ANDROID_JAR="${ANDROID_JAR:-$(find "$ANDROID_SDK_ROOT/platforms" -name android.jar | sort -V | tail -1)}"
[[ -f "$ANDROID_JAR" && -x "$BUILD_TOOLS/aapt2" && -x "$BUILD_TOOLS/d8" ]]
mkdir -p "$WORK/assets" "$WORK/classes" "$WORK/dex"
ffmpeg -hide_banner -loglevel error -f lavfi -i 'color=c=magenta:s=160x120:r=10:d=16' \
  -c:v libx264 -profile:v baseline -pix_fmt yuv420p -movflags +faststart -an "$WORK/assets/color.mp4"
"$BUILD_TOOLS/aapt2" link --manifest "$ROOT/AndroidManifest.xml" -I "$ANDROID_JAR" \
  -A "$WORK/assets" -o "$WORK/fixture-base.apk"
javac --release 8 -cp "$ANDROID_JAR" -d "$WORK/classes" "$ROOT/DriveActivity.java" "$ROOT/FixtureProvider.java"
jar cf "$WORK/classes.jar" -C "$WORK/classes" .
"$BUILD_TOOLS/d8" --min-api 19 --lib "$ANDROID_JAR" --output "$WORK/dex" "$WORK/classes.jar"
(cd "$WORK/dex"; zip -q "$WORK/fixture-base.apk" classes.dex)
"$BUILD_TOOLS/zipalign" -f 4 "$WORK/fixture-base.apk" "$WORK/fixture-aligned.apk"
keytool -genkeypair -keystore "$WORK/fixture-test.jks" -storepass fixture-local-only \
  -keypass fixture-local-only -alias disposable-fixture -dname CN=DisposableFixture \
  -keyalg RSA -keysize 2048 -validity 2 >/dev/null 2>&1
"$BUILD_TOOLS/apksigner" sign --ks "$WORK/fixture-test.jks" --ks-pass pass:fixture-local-only \
  --key-pass pass:fixture-local-only --min-sdk-version 19 \
  --out "$WORK/fixture.apk" "$WORK/fixture-aligned.apk"
"${ADB[@]}" install "$WORK/fixture.apk" | grep -q Success
INSTALLED=1

package_uid() { "${ADB[@]}" shell dumpsys package "$1" | tr -d '\r' | sed -nE 's/^[[:space:]]*(userId|appId)=([0-9]+).*/\2/p' | head -1; }
APP_UID="$(package_uid "$APP_ID")"
FIXTURE_UID="$(package_uid "$FIXTURE")"
[[ "$APP_UID" =~ ^[0-9]+$ && "$FIXTURE_UID" =~ ^[0-9]+$ && "$APP_UID" != "$FIXTURE_UID" ]] || {
  echo "Did not establish distinct target/provider UIDs"; exit 1;
}
echo "API $EXPECTED_API, player uid=$APP_UID, provider uid=$FIXTURE_UID"
dispatch() {
  CASE_MODE="$1"
  device 4s "${ADB[@]}" shell am force-stop "$APP_ID"
  device 4s "${ADB[@]}" shell am force-stop "$FIXTURE"
  device 4s "${ADB[@]}" logcat -b main -c # disposable CI emulator only
  # The fixture immediately hands off and finishes; wait_dispatch proves delivery on every API.
  device 8s "${ADB[@]}" shell am start -n "$FIXTURE/.DriveActivity" --es case "$CASE_MODE" --es target "$APP_ID"
}
logs() { device 3s "${ADB[@]}" logcat -b main -d -s ExternalMp4Fixture:I; }
activity_listing() { device 4s "${ADB[@]}" shell dumpsys activity activities; }
player_visible() {
  # KitKat uses mResumedActivity; newer displays may use topResumedActivity.
  grep -E '(mResumedActivity|topResumedActivity)' <<<"$1" | grep -q 'activity.player.PlayerActivity'
}
wait_dispatch() {
  local mode="$1" result deadline=$((SECONDS + 13))
  while (( SECONDS < deadline )); do
    if result="$(logs)" && grep -q "dispatch $mode" <<<"$result" &&
        grep -q "handoff $mode" <<<"$result"; then
      if [[ "$mode" != revoked ]] || grep -q 'explicit test grant revoked' <<<"$result"; then
        echo "Observed fixture handoff: $mode"
        return 0
      fi
    fi
    sleep 1
  done
  echo "Timed out waiting for the separate-UID fixture handoff: $mode"
  return 1
}
for mode in denied revoked; do
  dispatch "$mode"
  wait_dispatch "$mode"
  # Observe after the real handoff, not after just the adb shell command. A
  # missing dump cannot be treated as evidence of successful rejection.
  deadline=$((SECONDS + 4))
  while :; do
    result="$(logs)"
    listing="$(activity_listing)"
    if player_visible "$listing" || grep -q "provider open $mode.mp4" <<<"$result"; then
      echo "App opened an ungranted/revoked fixture: $mode"; exit 1
    fi
    (( SECONDS < deadline )) || break
    sleep 1
  done
  echo "Rejected $mode without opening the provider or resuming PlayerActivity"
done

dispatch granted
wait_dispatch granted
[[ -z "${OUT_DIR:-}" ]] || mkdir -p "$OUT_DIR"
frame=0
attempt=0
if [[ "$EXPECTED_API" == 19 ]]; then
  prepare_legacy_capture || { echo "Could not reserve API19 screenshot directory"; exit 2; }
fi
deadline=$((SECONDS + 30))
while (( SECONDS < deadline )); do
  (( attempt += 1 ))
  printf 'attempt=%d elapsed=%ds\n' "$attempt" "$SECONDS" >>"$WORK/frame-metrics.txt"
  if listing="$(activity_listing)" && player_visible "$listing" &&
      capture_frame 2>>"$WORK/frame-metrics.txt"; then
    if timeout --kill-after=1s 4s ffmpeg -nostdin -hide_banner -loglevel error -i "$WORK/frame.png" -vf scale=64:64 \
        -f rawvideo -pix_fmt rgb24 -y "$WORK/frame.rgb" 2>>"$WORK/frame-metrics.txt"; then
      if [[ "$EXPECTED_API" == 19 && -n "${OUT_DIR:-}" ]]; then
        [[ -s "$WORK/frame-first.png" ]] || cp "$WORK/frame.png" "$WORK/frame-first.png"
        cp "$WORK/frame.png" "$WORK/frame-last.png"
      fi
      if python3 - "$WORK/frame.rgb" "$WORK/frame.png" >>"$WORK/frame-metrics.txt" <<'PY'
import sys
rgb = open(sys.argv[1], 'rb').read()
if len(rgb) != 64*64*3:
    raise SystemExit(1)
magenta = sum(r > 165 and b > 165 and g < 90 for r,g,b in zip(rgb[::3], rgb[1::3], rgb[2::3]))
from struct import unpack
with open(sys.argv[2], 'rb') as png:
    width, height = unpack('>II', png.read(24)[16:24])
non_black = sum(max(r,g,b) > 24 for r,g,b in zip(rgb[::3], rgb[1::3], rgb[2::3]))
print(f'{width}x{height} non-black={non_black}/4096 magenta={magenta}/4096 (require 256)')
raise SystemExit(0 if magenta >= 256 else 1)
PY
      then frame=1; break; fi
    else
      echo "Could not decode the compositor PNG" >>"$WORK/frame-metrics.txt"
    fi
  else
    echo "No resumed player listing or compositor screenshot" >>"$WORK/frame-metrics.txt"
  fi
  sleep 1
done
result="$(logs)"
grep -q 'handoff granted' <<<"$result"
grep -Eq "provider open granted\.mp4 uid=$APP_UID([^0-9]|$)" <<<"$result"
(( frame )) || { echo "The native player never rendered the generated fixture"; exit 1; }
if [[ -n "${OUT_DIR:-}" ]]; then cp "$WORK/frame.png" "$OUT_DIR/external-mp4-api$EXPECTED_API.png"; fi
echo "Different-UID granted MP4 rendered; denied and revoked cases did not open the provider."
