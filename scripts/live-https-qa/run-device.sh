#!/usr/bin/env bash
# Disposable CI fixture: both HTTPS clients must authenticate a fresh test-only CA.
set -euo pipefail
script=$(cd "$(dirname "$0")" && pwd)
pkg=${1:?test app package}; test_pkg=${2:?instrumentation package}; out=${3:?report directory}
[[ "$pkg" == com.RobinNotBad.BiliClient.re.test && "$test_pkg" == "$pkg.test" ]]
[[ $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 || $(adb shell getprop ro.boot.qemu | tr -d '\r') == 1 ]]
mkdir -p "$out"
priv=$(mktemp -d)
pids=()
cleanup() {
  for pid in "${pids[@]}"; do kill "$pid" 2>/dev/null || :; wait "$pid" 2>/dev/null || :; done
  rm -rf -- "$priv"
}
trap cleanup EXIT
ffmpeg -hide_banner -loglevel error -f lavfi -i color=c=red:s=320x180:r=15 \
  -f lavfi -i sine=frequency=350:sample_rate=44100 -t 6 \
  -c:v libx264 -profile:v baseline -pix_fmt yuv420p -g 15 -c:a aac \
  -f flv "$priv/live.flv"
ffmpeg -hide_banner -loglevel error -i "$priv/live.flv" -c copy -f mpegts "$priv/live.ts"
openssl req -new -newkey rsa:2048 -x509 -sha256 -nodes -days 2 -subj /CN=QA-Live-Ephemeral-CA \
  -addext basicConstraints=critical,CA:TRUE -addext keyUsage=critical,keyCertSign,cRLSign \
  -keyout "$priv/ca.key" -out "$priv/ca.pem" 2>/dev/null
port=18751
for lane in rsa p521; do
  if [[ "$lane" == rsa ]]; then
    openssl genpkey -algorithm RSA -pkeyopt rsa_keygen_bits:2048 -out "$priv/$lane.key" 2>/dev/null
  else
    openssl genpkey -algorithm EC -pkeyopt ec_paramgen_curve:secp521r1 -out "$priv/$lane.key" 2>/dev/null
  fi
  openssl req -new -sha256 -subj /CN=10.0.2.2 -key "$priv/$lane.key" -out "$priv/$lane.csr"
  printf 'subjectAltName=IP:10.0.2.2,IP:127.0.0.1\nkeyUsage=digitalSignature\nextendedKeyUsage=serverAuth\nbasicConstraints=critical,CA:FALSE\n' > "$priv/ext"
  openssl x509 -req -sha256 -days 2 -in "$priv/$lane.csr" -CA "$priv/ca.pem" -CAkey "$priv/ca.key" \
    -CAcreateserial -extfile "$priv/ext" -out "$priv/$lane.pem" 2>/dev/null
  python3 "$script/origin.py" --media "$priv" --lane "$lane" --port "$port" \
    --cert "$priv/$lane.pem" --key "$priv/$lane.key" > "$out/$lane.jsonl" &
  pids+=("$!")
  for i in {1..12}; do
    curl -fsS --connect-timeout 1 --cacert "$priv/ca.pem" -A FixtureProbe -e 'https://www.bilibili.com/' "https://127.0.0.1:$port/index.m3u8" >/dev/null 2>&1 && break
    sleep 0.3
  done
  curl -fsS --cacert "$priv/ca.pem" -A FixtureProbe -e 'https://www.bilibili.com/' "https://127.0.0.1:$port/index.m3u8" >/dev/null
  port=$((port+1))
done
ca=$(openssl x509 -in "$priv/ca.pem" -outform der | base64 -w0)
class=com.RobinNotBad.BiliClient.service.dashqa.LiveHttpsFixtureTest
for port in 18751 18752; do
  for format in flv hls; do
    for path in native relay; do
      log="$out/$port-$format-$path.txt"
      adb shell am force-stop "$pkg"
      set +e
      timeout 36s adb shell am instrument -w -r -e class "$class" -e liveFixtureCa "$ca" \
        -e liveFixturePort "$port" -e liveFixtureFormat "$format" -e liveFixturePath "$path" \
        "$test_pkg/androidx.test.runner.AndroidJUnitRunner" > "$log"
      result=$?
      set -e
      cat "$log"
      test "$result" = 0
      grep -q 'LIVE_TLS fixture=' "$log"
      grep -q 'OK (1 test)' "$log"
      adb shell am force-stop "$pkg"
    done
  done
done
