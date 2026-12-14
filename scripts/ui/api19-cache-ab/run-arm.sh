#!/usr/bin/env bash
# Called inside the existing API19 emulator lifecycle hook, once per fresh disposable device.
set -euo pipefail
[[ "$#" == 4 ]] || { echo "usage: run-arm.sh <baseline|fixed> <build-directory> <fixture.mp4> <absent-evidence-dir>"; exit 2; }
role="$1"; builds="$2"; fixture="$3"; out="$4"
[[ "$role" == baseline || "$role" == fixed ]] || exit 2
HERE="$(cd "$(dirname "$0")" && pwd)"
: "${ANDROID_SERIAL:?Use an isolated clean emulator-NNNN}"
[[ "$ANDROID_SERIAL" =~ ^emulator-[0-9]+$ && ! -e "$out" && -f "$fixture" ]] || exit 2
ADB=(adb -s "$ANDROID_SERIAL")
device() { timeout --kill-after=2s "$@"; }
prop() { device 4s "${ADB[@]}" shell getprop "$1" | tr -d '\r'; }
[[ "$(prop ro.kernel.qemu)" == 1 && "$(prop ro.build.version.sdk)" == 19 ]] || { echo "Not a KitKat emulator"; exit 2; }
[[ "$(prop ro.product.cpu.abi)" == x86 ]] || { echo "Expected x86 source-proxy platform"; exit 2; }
app="$builds/$role/app.apk"; testapk="$builds/$role/test.apk"
[[ -f "$app" && -f "$testapk" ]] || exit 2
pkg=com.RobinNotBad.BiliClient.re.test
runner="$pkg.test/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest"
for id in "$pkg" "$pkg.test"; do
  installed="$(device 5s "${ADB[@]}" shell pm list packages "$id" | tr -d '\r')"
  if grep -Fxq "package:$id" <<<"$installed"; then
      echo "Refusing to test over existing app data; use a clean secondary AVD"; exit 2
  fi
done
mkdir -p "$out"
{
  echo "role=$role"; echo "serial=$ANDROID_SERIAL"; cat "$builds/$role/source-sha.txt"
  prop ro.build.fingerprint; prop ro.product.cpu.abi
  device 5s "${ADB[@]}" shell wm size; device 5s "${ADB[@]}" shell wm density
  sha256sum "$app" "$testapk" "$fixture"
} >"$out/provenance.txt"
device 45s "${ADB[@]}" install "$app" | tee "$out/install-app.txt"
grep -q Success "$out/install-app.txt"
device 45s "${ADB[@]}" install "$testapk" | tee "$out/install-test.txt"
grep -q Success "$out/install-test.txt"
device 5s "${ADB[@]}" shell input keyevent 82
"$HERE/fixture.sh" verify-installed "$app" "$pkg" app | tee "$out/verify-app.txt"
"$HERE/fixture.sh" verify-installed "$testapk" "$pkg.test" test | tee "$out/verify-test.txt"
expected="$(sha256sum "$fixture")"; expected="${expected%% *}"
[[ "$expected" =~ ^[0-9a-f]{64}$ ]]
device 5s "${ADB[@]}" shell svc wifi disable
device 5s "${ADB[@]}" shell svc data disable
device 35s "${ADB[@]}" shell am instrument -w -r -e abMode seed -e abSha256 "$expected" "$runner" \
    2>&1 | tee "$out/seed.txt"
tr -d '\r' <"$out/seed.txt" | grep -Fx "AB_RESULT seed PASS sha256=$expected" ||
    { echo "API19 test app did not confirm a fresh, byte-identical fixture in its media directory"; exit 2; }

bad=0
infra=0
for mode in audio texture surface route; do
  launch_rc=0
  device 75s "${ADB[@]}" shell am instrument -w -r -e abMode "$mode" "$runner" \
      >"$out/$mode.txt" 2>&1 || launch_rc=$?
  if [[ "$launch_rc" != 0 ]] || ! grep -q "AB_RESULT $mode " "$out/$mode.txt"; then
    printf '%s INFRA %s\n' "$mode" "$launch_rc" | tee -a "$out/summary.txt"
    infra=1
  elif grep -q "AB_RESULT $mode PASS" "$out/$mode.txt"; then
    grep "AB_RESULT $mode PASS" "$out/$mode.txt" | tee -a "$out/summary.txt"
  else
    grep "AB_RESULT $mode FAIL" "$out/$mode.txt" | tee -a "$out/summary.txt"
    bad=1
  fi
done
# Keep synthetic captures only. Redirect inside the shell before run-as,
# then pull the binary file: KitKat adbd does not support exec-out.
local_token="$(mktemp)"
suffix="${local_token##*.}"
rm -f -- "$local_token"
[[ "$suffix" =~ ^[A-Za-z0-9]+$ ]] || exit 2
capture_dir="/data/local/tmp/rebili-ab19-$suffix"
raw="$(device 5s "${ADB[@]}" shell "umask 077; mkdir '$capture_dir' && echo AB98_CAPTURE_DIR_READY" | tr -d '\r')"
grep -Fxq AB98_CAPTURE_DIR_READY <<<"$raw" || { echo 'Could not reserve API19 evidence scratch'; exit 2; }
cleanup_capture() {
  device 5s "${ADB[@]}" shell "rm -f '$capture_dir/evidence.png'; rmdir '$capture_dir'" >/dev/null 2>&1 || true
}
trap cleanup_capture EXIT
capture_evidence() {
  local name="$1" remote="$capture_dir/evidence.png" reply
  [[ "$name" =~ ^[a-z0-9-]+$ ]] || return 1
  reply="$(device 7s "${ADB[@]}" shell "umask 077; rm -f '$remote' && run-as '$pkg' cat 'files/ab19-evidence/$name.png' > '$remote' && echo AB98_EVIDENCE_READY" | tr -d '\r')" || return 1
  grep -Fxq AB98_EVIDENCE_READY <<<"$reply" || return 1
  device 7s "${ADB[@]}" pull "$remote" "$out/$name.png" >/dev/null
}
for name in audio-cache-entry audio-controls audio-paused audio-resumed \
            texture-cache-entry texture-1200ms surface-cache-entry surface-1200ms \
            route-cache-entry route-failure route-player; do
  if ! capture_evidence "$name"; then
    printf 'Synthetic evidence capture unavailable: %s\n' "$name" >&2
    rm -f -- "$out/$name.png"
  elif [[ "$(od -An -N8 -tx1 "$out/$name.png" | tr -d ' \n')" != 89504e470d0a1a0a ]]; then
    rm -f -- "$out/$name.png"
  fi
done
device 6s "${ADB[@]}" logcat -d -s AB19Fixture:I >"$out/fixture-log.txt" || true
(( !infra )) || exit 2
pair=0
texture_ms="$(sed -nE 's/.*AB_RESULT texture PASS actual=([0-9]+).*/\1/p' "$out/texture.txt")"
surface_ms="$(sed -nE 's/.*AB_RESULT surface PASS actual=([0-9]+).*/\1/p' "$out/surface.txt")"
if [[ "$texture_ms" =~ ^[0-9]+$ && "$surface_ms" =~ ^[0-9]+$ ]]; then
  delta=$((texture_ms - surface_ms)); if (( delta < 0 )); then delta=$((-delta)); fi
  if (( delta <= 200 )); then pair=1; fi
  printf 'renderer clocks texture=%s surface=%s delta=%sms comparable=%s\n' \
      "$texture_ms" "$surface_ms" "$delta" "$pair" | tee -a "$out/summary.txt"
fi
if [[ "$role" == fixed ]]; then
  (( pair )) || { echo "No comparable actual-position renderer pair"; exit 2; }
  for name in audio-controls audio-paused audio-resumed texture-1200ms surface-1200ms route-player; do
    [[ -s "$out/$name.png" ]] || { echo "Missing expected $name evidence"; exit 2; }
  done
  (( !bad )) || exit 1
fi
# Baseline Android observations (e.g. hidden pause) are data, never a claimed passing result.
