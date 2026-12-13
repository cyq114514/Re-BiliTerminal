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
cleanup() {
  if (( INSTALLED )); then "${ADB[@]}" uninstall "$FIXTURE" >/dev/null || true; fi
  rm -rf -- "$WORK"
}
trap cleanup EXIT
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
  "${ADB[@]}" shell am force-stop "$APP_ID"
  "${ADB[@]}" shell am force-stop "$FIXTURE"
  "${ADB[@]}" logcat -b main -c # disposable CI emulator only
  "${ADB[@]}" shell am start -W -n "$FIXTURE/.DriveActivity" --es case "$1" --es target "$APP_ID"
}
logs() { "${ADB[@]}" logcat -b main -d -s ExternalMp4Fixture:I; }
player_visible() {
  # Tested frameworks expose resumption separately from the task's historic activity records.
  local listing
  listing="$("${ADB[@]}" shell dumpsys activity activities)"
  grep -E '(mResumedActivity|topResumedActivity)' <<<"$listing" | grep -q 'activity.player.PlayerActivity'
}
for mode in denied revoked; do
  dispatch "$mode"
  sleep 3
  result="$(logs)"
  grep -q "dispatch $mode" <<<"$result"
  if [[ "$mode" == revoked ]]; then grep -q 'explicit test grant revoked' <<<"$result"; fi
  if player_visible || grep -q "provider open $mode.mp4" <<<"$result"; then
    echo "App opened an ungranted/revoked fixture: $mode"; exit 1
  fi
done

dispatch granted
[[ -z "${OUT_DIR:-}" ]] || mkdir -p "$OUT_DIR"
frame=0
for run in $(seq 1 30); do
  if player_visible; then
    "${ADB[@]}" exec-out screencap -p >"$WORK/frame.png"
    if ffmpeg -nostdin -hide_banner -loglevel error -i "$WORK/frame.png" -vf scale=64:64 \
        -f rawvideo -pix_fmt rgb24 -y "$WORK/frame.rgb" &&
        python3 - "$WORK/frame.rgb" <<'PY'
import sys
rgb = open(sys.argv[1], 'rb').read()
if len(rgb) != 64*64*3:
    raise SystemExit(1)
magenta = sum(r > 165 and b > 165 and g < 90 for r,g,b in zip(rgb[::3], rgb[1::3], rgb[2::3]))
raise SystemExit(0 if magenta >= 256 else 1)
PY
    then frame=1; break; fi
  fi
  sleep 1
done
result="$(logs)"
grep -q 'dispatch granted' <<<"$result"
grep -Eq "provider open granted\.mp4 uid=$APP_UID([^0-9]|$)" <<<"$result"
(( frame )) || { echo "The native player never rendered the generated fixture"; exit 1; }
if [[ -n "${OUT_DIR:-}" ]]; then cp "$WORK/frame.png" "$OUT_DIR/external-mp4-api$EXPECTED_API.png"; fi
echo "Different-UID granted MP4 rendered; denied and revoked cases did not open the provider."
