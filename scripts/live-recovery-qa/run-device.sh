#!/usr/bin/env bash
# Only disposable emulator/debug instrumentation. All certs and untrusted private keys are ephemeral.
set -euo pipefail
script=$(cd "$(dirname "$0")" && pwd)
pkg=${1:?test app package}; test_pkg=${2:?instrumentation package}; out=${3:?report directory}
[[ "$pkg" == com.RobinNotBad.BiliClient.re.test && "$test_pkg" == "$pkg.test" ]]
[[ $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 || $(adb shell getprop ro.boot.qemu | tr -d '\r') == 1 ]]
mkdir -p "$out"
priv=$(mktemp -d)
pid=
cleanup() {
  if [[ -n "$pid" ]]; then kill "$pid" 2>/dev/null || :; wait "$pid" 2>/dev/null || :; fi
  rm -rf -- "$priv"
}
trap cleanup EXIT

ffmpeg -hide_banner -loglevel error -f lavfi -i color=c=red:s=320x180:r=15 \
  -f lavfi -i sine=frequency=350:sample_rate=44100 -t 6 \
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
ca=$(openssl x509 -in "$priv/ca.pem" -outform der | base64 -w0)
class=com.RobinNotBad.BiliClient.source.play.LiveHttpsRelayDeviceTest
for lane in flv hls activity; do
  method=playsVerifiedLoopbackFixture
  deadline=50s
  if [[ "$lane" == activity ]]; then method=activityRecoversExactRouteAndRetiresOldRelay; deadline=73s; fi
  log="$out/$lane.txt"
  adb shell am force-stop "$pkg"
  timeout "$deadline" adb shell am instrument -w -r -e class "$class#$method" -e relayFixtureCa "$ca" -e relayLane "$lane" \
    "$test_pkg/androidx.test.runner.AndroidJUnitRunner" > "$log" || { cat "$log"; exit 1; }
  cat "$log"
  grep -q "LIVE_RECOVERY_QA lane=$lane" "$log"
  grep -q 'OK (1 test)' "$log"
  adb shell am force-stop "$pkg"
done
python3 - "$out/origin.jsonl" <<'PY'
import json, sys
rows = [json.loads(line) for line in open(sys.argv[1])]
def seen(kind):
    return [row for row in rows if row["kind"] == kind]
assert not seen("header_rejected") and not seen("path_or_fixture_query_rejected"), "unexpected origin request"
assert any(row["streaming"] for row in seen("flv")), "chunked FLV missing"
assert len(seen("master")) >= 3 and len(seen("master_redirect")) >= 3, "verified master not refreshed"
seq = {row["sequence"] for row in seen("window")}
assert 0 in seq and len(seq) >= 3, "child playlist not refreshed across two intervals"
segments = {row["index"] for row in seen("segment")}
assert any(i < 3 for i in segments) and any(i >= 3 for i in segments), "no later-window media"
print("LIVE_RECOVERY_QA origin verified: strict fixture headers/queries; refreshed window count", len(seq))
PY
