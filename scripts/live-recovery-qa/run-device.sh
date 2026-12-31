#!/usr/bin/env bash
# Only disposable emulator/debug instrumentation. All certs and untrusted private keys are ephemeral.
set -euo pipefail
script=$(cd "$(dirname "$0")" && pwd)
pkg=${1:?test app package}; test_pkg=${2:?instrumentation package}; out=${3:?report directory}
mode=${4:-legacy}; shape=${5:-}
[[ "$mode" == legacy && -z "$shape" || "$mode" == manual && ("$shape" == square || "$shape" == round || "$shape" == round240) ]]
if [[ "$shape" == round240 ]]; then
  # Only the already selected native round API30 PR lane may override display.
  [[ "${GITHUB_HEAD_REF:-}" == fix/live-manual-resync-1231 && "${UI_DEVICE_ID:-}" == round-watch
     && "${UI_ROUND:-}" == 1 && "${UI_API:-}" == 30 ]]
fi
[[ "$pkg" == com.RobinNotBad.BiliClient.re.test && "$test_pkg" == "$pkg.test" ]]
# Verify the exact selected disposable guest before any host/guest fixture work.
source "$script/reverse.sh"
# Host ownership-contract tests are isolated mocked adb calls, never the selected AVD.
python3 -B "$script/test_reverse.py"
live_qa_select_guest
mkdir -p "$out"
priv=$(mktemp -d)
pid=; display_override=0; old_size=; old_density=; old_size_state=; old_density_state=; vod_created=0
wm_state() {
  timeout -k 2 8 adb -s "$LIVE_QA_REVERSE_OWNER" shell wm "$1" | tr -d '\r'
}
cleanup() {
  local status=$? restore_failed=0
  if [[ "$LIVE_QA_REVERSE_OWNED" == 1 ]]; then
    timeout -k 2 8 adb -s "$LIVE_QA_REVERSE_OWNER" shell am force-stop "$pkg" || restore_failed=1
    live_qa_remove_reverse || { echo 'LIVE_QA_REVERSE cleanup not verified' >&2; restore_failed=1; }
  fi
  if [[ -n "$pid" ]]; then kill "$pid" 2>/dev/null || :; wait "$pid" 2>/dev/null || :; fi
  if [[ "$vod_created" == 1 ]]; then
    adb shell am force-stop "$pkg" || restore_failed=1
    adb shell run-as "$pkg" rm -f files/live-resync-vod.mp4 || restore_failed=1
  fi
  if [[ "$display_override" == 1 ]]; then
    local display_restore_failed=0 restored_size= restored_density=
    if live_qa_guest "$LIVE_QA_REVERSE_OWNER"; then
      timeout -k 2 8 adb -s "$LIVE_QA_REVERSE_OWNER" shell am force-stop "$pkg" || display_restore_failed=1
      timeout -k 2 8 adb -s "$LIVE_QA_REVERSE_OWNER" shell wm size "${old_size:-reset}" || display_restore_failed=1
      timeout -k 2 8 adb -s "$LIVE_QA_REVERSE_OWNER" shell wm density "${old_density:-reset}" || display_restore_failed=1
      # A failing adb command may emit matching stdout; independently require
      # successful restore commands and BOTH independent successful readbacks.
      restored_size=$(wm_state size) || display_restore_failed=1
      restored_density=$(wm_state density) || display_restore_failed=1
      if (( display_restore_failed != 0 )) ||
         [[ "$restored_size" != "$old_size_state" || "$restored_density" != "$old_density_state" ]]; then
        echo 'LIVE_QA_DISPLAY restore command/readback mismatch' >&2
        restore_failed=1
      else
        printf '%s\n' 'LIVE_QA_DISPLAY_RESTORED original_size_density=verified'
      fi
    else
      echo 'LIVE_QA_DISPLAY restore guest not verified' >&2
      restore_failed=1
    fi
  fi
  rm -rf -- "$priv"
  if (( status == 0 && restore_failed != 0 )); then exit 1; fi
}
trap cleanup EXIT

# The legacy lane retains its original six-second source and deadlines.
# The independent manual lane needs a finite but longer synthetic source while
# the tester actually opens, cancels and scrolls the playback confirmation.
duration=6; [[ "$mode" != manual ]] || duration=90
ffmpeg -hide_banner -loglevel error -f lavfi -i color=c=red:s=320x180:r=15 \
  -f lavfi -i sine=frequency=350:sample_rate=44100 -t "$duration" \
  -c:v libx264 -profile:v baseline -pix_fmt yuv420p -g 15 -c:a aac \
  -f flv "$priv/live.flv"
# Exactly 3 red two-second segments, then 5 green two-second segments; timestamps are continuous.
ffmpeg -hide_banner -loglevel error -f lavfi -i color=c=red:s=320x180:r=15:d=6 \
  -f lavfi -i color=c=lime:s=320x180:r=15:d=10 \
  -f lavfi -i sine=frequency=350:sample_rate=44100:duration=16 \
  -filter_complex '[0:v][1:v]concat=n=2:v=1:a=0[v]' -map '[v]' -map 2:a \
  -c:v libx264 -profile:v baseline -pix_fmt yuv420p -g 30 -keyint_min 30 -sc_threshold 0 -c:a aac \
  -f segment -segment_time 2 -segment_format mpegts "$priv/part%d.ts"
for i in {0..7}; do test -s "$priv/part$i.ts"; done
host=relay-fixture.bilivideo.com; port=18753
openssl req -new -newkey rsa:2048 -x509 -sha256 -nodes -days 2 -subj /CN=QA-Live-Recovery-Ephemeral-CA \
  -addext basicConstraints=critical,CA:TRUE -addext keyUsage=critical,keyCertSign,cRLSign \
  -keyout "$priv/ca.key" -out "$priv/ca.pem" 2>/dev/null
openssl req -new -newkey rsa:2048 -nodes -subj "/CN=$host" -keyout "$priv/server.key" -out "$priv/server.csr" 2>/dev/null
printf 'subjectAltName=DNS:%s\nkeyUsage=digitalSignature\nextendedKeyUsage=serverAuth\nbasicConstraints=critical,CA:FALSE\n' "$host" > "$priv/ext"
openssl x509 -req -sha256 -days 2 -in "$priv/server.csr" -CA "$priv/ca.pem" -CAkey "$priv/ca.key" \
  -CAcreateserial -extfile "$priv/ext" -out "$priv/server.pem" 2>/dev/null
python3 "$script/origin.py" --media "$priv" --port "$port" --cert "$priv/server.pem" --key "$priv/server.key" > "$out/origin.jsonl" &
pid=$!
ready=(curl --noproxy '*' --cacert "$priv/ca.pem" --resolve "$host:$port:127.0.0.1" -fsS --connect-timeout 1 "https://$host:$port/ready")
for i in {1..12}; do
  "${ready[@]}" >/dev/null 2>&1 && break
  sleep 0.3
done
"${ready[@]}" >/dev/null
# The host's local TLS listener is ready before any guest endpoint is published.
# GitHub's offline fence allows loopback, not 10.0.2.2:18753. Do NOT alter it.
live_qa_install_reverse
ca=$(openssl x509 -in "$priv/ca.pem" -outform der | base64 -w0)
class=com.RobinNotBad.BiliClient.source.play.LiveHttpsRelayDeviceTest
if [[ "$mode" == legacy ]]; then
  for lane in flv hls activity; do
    method=playsVerifiedLoopbackFixture
    deadline=50s
    if [[ "$lane" == activity ]]; then method=activityRecoversExactRouteAndRetiresOldRelay; deadline=73s; fi
    log="$out/$lane.txt"
    adb shell am force-stop "$pkg"
    timeout "$deadline" adb shell am instrument -w -r -e class "$class#$method" -e relayFixtureCa "$ca" -e relayFixtureTransport guest-loopback-18753 -e relayLane "$lane" \
      "$test_pkg/androidx.test.runner.AndroidJUnitRunner" > "$log" || { cat "$log"; exit 1; }
    cat "$log"
    grep -q "LIVE_RECOVERY_QA lane=$lane" "$log"
    grep -q 'OK (1 test)' "$log"
    adb shell am force-stop "$pkg"
  done
else
  adb shell am force-stop "$pkg"
  if [[ "$shape" == square || "$shape" == round240 ]]; then
    # Actual effective 240×240 display in the disposable guest, not a scaled
    # screenshot. For round240 verify the native round profile BEFORE override.
    # Restore the exact original physical/override state on every exit.
    live_qa_guest "$LIVE_QA_REVERSE_OWNER"
    old_size_state=$(wm_state size) || { echo 'LIVE_QA_DISPLAY original size read failed' >&2; exit 1; }
    old_density_state=$(wm_state density) || { echo 'LIVE_QA_DISPLAY original density read failed' >&2; exit 1; }
    [[ "$old_size_state" =~ ^Physical\ size:\ [0-9]+x[0-9]+($'\n'Override\ size:\ [0-9]+x[0-9]+)?$ ]]
    [[ "$old_density_state" =~ ^Physical\ density:\ [0-9]+($'\n'Override\ density:\ [0-9]+)?$ ]]
    if [[ "$shape" == round240 ]]; then
      [[ "$old_size_state" == 'Physical size: 384x384' && "$old_density_state" == 'Physical density: 320' ]]
    fi
    old_size=$(sed -n 's/^Override size: \([0-9]*x[0-9]*\)$/\1/p' <<< "$old_size_state")
    old_density=$(sed -n 's/^Override density: \([0-9]*\)$/\1/p' <<< "$old_density_state")
    display_override=1
    timeout -k 2 8 adb -s "$LIVE_QA_REVERSE_OWNER" shell wm size 240x240
    timeout -k 2 8 adb -s "$LIVE_QA_REVERSE_OWNER" shell wm density 160
    applied_size=$(wm_state size) || { echo 'LIVE_QA_DISPLAY applied size read failed' >&2; exit 1; }
    applied_density=$(wm_state density) || { echo 'LIVE_QA_DISPLAY applied density read failed' >&2; exit 1; }
    [[ "$applied_size" == "$(head -1 <<< "$old_size_state")"$'\n''Override size: 240x240' ]]
    [[ "$applied_density" == "$(head -1 <<< "$old_density_state")"$'\n''Override density: 160' ]]
    printf '%s\n' "LIVE_QA_DISPLAY effective=240x240 density=160 shape=$shape"
  fi
  ffmpeg -hide_banner -loglevel error -f lavfi -i color=c=green:s=160x96:r=15 \
    -t 25 -c:v libx264 -profile:v baseline -pix_fmt yuv420p -an "$priv/vod.mp4"
  adb shell -T run-as "$pkg" mkdir -p files
  vod_created=1
  adb shell -T "run-as $pkg sh -c 'cat > files/live-resync-vod.mp4'" < "$priv/vod.mp4"
  log="$out/manual-$shape.txt"
  timeout 135s adb shell am instrument -w -r -e class "$class#manualResyncViaPhysicalMenu" \
    -e relayFixtureCa "$ca" -e relayFixtureTransport guest-loopback-18753 -e relayLane manual -e manualShape "$shape" \
    "$test_pkg/androidx.test.runner.AndroidJUnitRunner" > "$log" || { cat "$log"; exit 1; }
  cat "$log"
  grep -Fq "LIVE_RECOVERY_QA lane=manual shape=$shape actual_touch=1 cancel_dismiss_race=1 background_closed=1 manual_replacements=1 old_capability_revoked=1 exit_drained=1 vod_hidden=1" "$log"
  grep -q 'OK (1 test)' "$log"
  adb shell am force-stop "$pkg"
fi
python3 - "$out/origin.jsonl" "$mode" <<'PY'
import json, sys
rows = [json.loads(line) for line in open(sys.argv[1])]
def seen(kind):
    return [row for row in rows if row["kind"] == kind]
assert not seen("header_rejected") and not seen("path_or_fixture_query_rejected"), "unexpected origin request"
assert any(row["streaming"] for row in seen("flv")), "chunked FLV missing"
if sys.argv[2] == "manual":
    assert len(seen("flv")) >= 2, "manual lane did not open replacement FLV"
    print("LIVE_RECOVERY_QA manual origin verified")
    sys.exit(0)
assert len(seen("master")) >= 3 and len(seen("master_redirect")) >= 3, "verified master not refreshed"
seq = {row["sequence"] for row in seen("window")}
assert 0 in seq and len(seq) >= 3, "child playlist not refreshed across two intervals"
segments = {row["index"] for row in seen("segment")}
assert any(i < 3 for i in segments) and any(i >= 3 for i in segments), "no later-window media"
print("LIVE_RECOVERY_QA origin verified: strict fixture headers/queries; refreshed window count", len(seq))
PY
