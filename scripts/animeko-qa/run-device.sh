#!/usr/bin/env bash
set -euo pipefail
api=${1:?}; shape=${2:?}; dp=com.RobinNotBad.BiliClient.re.test; tp=$dp.test
ci_error() {
  local msg=$1
  msg=${msg//%/%25}
  msg=${msg//$'\r'/}
  msg=${msg//$'\n'/%0A}
  printf '%s\n' "CI_ERROR $msg" >&2
  if [[ "${GITHUB_ACTIONS:-}" == "true" ]]; then printf '::error::%s\n' "$msg"; fi
}
# Pin the same clean guest for the fence and every later adb command.
serial=$(adb get-serialno); export ANDROID_SERIAL="$serial"
bash scripts/ci-isolate-emulator.sh
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = "$api"
mkdir -p third-qa-results
install_out=$(adb install -r third-qa-apks/debug.apk 2>&1 | tr -d '\r') || install_out="adb install failed"
if ! grep -Fxq Success <<<"$install_out"; then ci_error "Animeko $shape API$api debug APK install: $install_out"; exit 1; fi
install_out=$(adb install -r -t third-qa-apks/tests.apk 2>&1 | tr -d '\r') || install_out="adb install failed"
if ! grep -Fxq Success <<<"$install_out"; then ci_error "Animeko $shape API$api test APK install: $install_out"; exit 1; fi
instrumentation_lines=$(adb shell pm list instrumentation | tr -d '\r') || instrumentation_lines="pm list failed"
if ! grep -Fxq "instrumentation:$tp/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest (target=$dp)" <<<"$instrumentation_lines"; then
  ci_error "Animeko $shape API$api instrumentation declaration was not installed; expected $tp/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest (target=$dp); actual=$instrumentation_lines"
  exit 1
fi
# The real app window is authoritative now (the runner rejects a selected row
# that is actually behind an OS/dialog overlay). Seed the same fresh-install
# notice/consent flags used by the other isolated device fixtures so the
# crash-report consent dialog cannot cover SourceDetailActivity on first run.
cat > third-qa-results/seed-prefs.xml <<'XML'
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map>
    <boolean name="setup" value="true" />
    <boolean name="disclaimer_shown" value="true" />
    <boolean name="night_reminder_enable" value="false" />
    <boolean name="crash_report_enabled_v2" value="false" />
    <boolean name="crash_report_notice_v2" value="true" />
    <boolean name="crash_report_notice_121" value="true" />
    <boolean name="usage_stats_enabled_v2" value="false" />
    <boolean name="update_check_on_start" value="false" />
    <int name="update_log_seen_code" value="2147483647" />
</map>
XML
adb push third-qa-results/seed-prefs.xml /data/local/tmp/rebili-animeko-prefs.xml >/dev/null
adb shell "run-as $dp sh -c 'mkdir -p shared_prefs && cp /data/local/tmp/rebili-animeko-prefs.xml shared_prefs/default.xml && chmod 600 shared_prefs/default.xml'"
adb shell rm -f /data/local/tmp/rebili-animeko-prefs.xml
adb shell input keyevent 82 || true
# Read only fixed, private fixture evidence; the original strict PNG CRC gate
# also validates diagnostic images. Never let a diagnostic replace the first red.
validate_png() {
    python3 - "$1" <<'PY'
import struct, sys, zlib
with open(sys.argv[1], 'rb') as f:
    assert f.read(8) == b"\x89PNG\r\n\x1a\n"
    size = None
    while True:
        n, tag = struct.unpack(">I4s", f.read(8))
        data = f.read(n)
        assert len(data) == n and (zlib.crc32(tag + data) & 0xffffffff) == struct.unpack(">I", f.read(4))[0]
        if tag == b"IHDR": size = struct.unpack(">II", data[:8])
        if tag == b"IEND":
            assert size and n == 0 and not f.read(1)
            print("capture", *size)
            break
PY

}
copy_window_failure() {
  local lane=$1 path="third-qa-results/$1-window-failure.png"
  [[ "$lane" =~ ^(manual|auto|refresh-manual|refresh-auto|web)$ ]] || return 1
  if ! timeout 12 adb shell run-as "$dp" cat "files/episode-$lane-window-failure.png.b64" 2>/dev/null \
      | tr -d '[:space:]' | base64 --decode > "$path.tmp"; then
    rm -f "$path.tmp"; return 1
  fi
  if ! validate_png "$path.tmp"; then rm -f "$path.tmp"; return 1; fi
  mv "$path.tmp" "$path"
}
observe_kitkat() {
  if [[ "$api" == 19 ]]; then
    python3 -B scripts/animeko-qa/window-guard.py observe "$1" third-qa-results
  fi
}
lane=boot
preserve_failure() {
  local rc=$?
  trap - EXIT
  if (( rc != 0 )); then
    if [[ -f "third-qa-results/$lane.txt" ]]; then
      local failed_line
      failed_line=$(grep -aE 'FAIL:|AssertionError|EPISODE_WINDOW|INSTRUMENTATION_FAILED|Process crashed|test timed out' \
        "third-qa-results/$lane.txt" | tail -3 | tr '\n' ' ' || true)
      [[ -z "$failed_line" ]] || ci_error "Animeko $shape API$api lane=$lane rc=$rc: $failed_line"
    else
      ci_error "Animeko $shape API$api lane=$lane failed rc=$rc before a result file was written"
    fi
    # Prefer the original actual compositor captured before Activity cleanup.
    # If unavailable (including preflight failure), current guest screen is only
    # a separately named diagnostic, not a successful measurement or substitute.
    if ! copy_window_failure "$lane"; then
      local diagnostic="third-qa-results/$lane-failure-screen.png"
      if timeout 12 adb exec-out screencap -p > "$diagnostic.tmp" 2>/dev/null \
          && validate_png "$diagnostic.tmp"; then mv "$diagnostic.tmp" "$diagnostic" || :
      else rm -f "$diagnostic.tmp" || :; fi
    fi
    observe_kitkat failure || :
  fi
  exit "$rc"
}
trap preserve_failure EXIT
observe_kitkat boot
lanes=(manual auto denied refresh-manual refresh-auto)
if [[ -f app/src/androidTest/java/com/RobinNotBad/BiliClient/source/SourceCatalogRestoreDeviceTest.java ]]; then lanes+=(catalog); fi
if [[ "$api" == 28 ]]; then lanes+=(web); fi
for lane in "${lanes[@]}"; do
  observe_kitkat "pre-$lane"
  adb shell am force-stop "$dp"
  adb shell am instrument -w -e episodeFixture "$lane" -e shape "$shape" "$tp/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest" | tee "third-qa-results/$lane.txt"
  if [[ "$lane" == web && "$shape" != phone ]] && grep -F "PASS WEB-UNAVAILABLE api=28" "third-qa-results/$lane.txt"; then
    continue
  fi
  if [[ "$lane" == catalog ]]; then
    grep -F "PASS EPISODE-CATALOG api=$api" "third-qa-results/$lane.txt"
  elif [[ "$lane" == denied ]]; then
    grep -F "PASS EPISODE-DENIAL api=$api" "third-qa-results/$lane.txt"
  else
    grep -F "PASS EPISODE-PIXELS lane=$lane api=$api " "third-qa-results/$lane.txt"
    adb shell run-as "$dp" cat "files/episode-$lane.png.b64" | tr -d '[:space:]' | base64 --decode > "third-qa-results/$lane.png"
    validate_png "third-qa-results/$lane.png"
    if ! python3 -B scripts/animeko-qa/window-guard.py receipt "third-qa-results/$lane.txt" "$lane" "$api" "third-qa-results/$lane.png" \
        > "third-qa-results/$lane-receipt-gate.txt" 2>&1; then
      ci_error "Animeko $shape API$api lane=$lane receipt gate: $(tail -3 "third-qa-results/$lane-receipt-gate.txt" | tr '\n' ' ')"
      exit 1
    fi
  fi
  observe_kitkat "post-$lane"
done
lane=end
observe_kitkat end
trap - EXIT
