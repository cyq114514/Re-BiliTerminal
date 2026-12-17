#!/usr/bin/env bash
# CI-only utility: operates only on an emulator and independent, debuggable QA packages.
set -euo pipefail
api=${1:?19/21/28}; release=${2:?release APK}; debug=${3:?debug APK}; tests=${4:?instrumentation APK}
case "$api" in 19|21|28) ;;*) exit 2;;esac
script="$(cd "$(dirname "$0")" && pwd)"
case "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" in 1) ;;*) echo 'A disposable emulator is required'; exit 2;;esac
test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = "$api"
aapt="${AAPT:-$(find "${ANDROID_SDK_ROOT:-${ANDROID_HOME:?}}/build-tools" -name aapt | sort -V | tail -1)}"
pkg(){ "$aapt" dump badging "$1" | sed -n "s/^package: name='\([^']*\)'.*/\1/p"; }
rp=$(pkg "$release"); dp=$(pkg "$debug"); tp=$(pkg "$tests")
test "$rp" != "com.RobinNotBad.BiliClient.re"; test "$dp" = "$rp.test"; test "$tp" = "$dp.test"
out="${DASH_REWRITE_OUTPUT:-dash-core-qa-device}"; test ! -e "$out"; mkdir -p "$out"; priv=$(mktemp -d);server=''
cleanup(){ if [[ -n "$server" ]]; then kill "$server" 2>/dev/null || :;wait "$server" 2>/dev/null || :; fi; rm -rf "$priv"; }
trap cleanup EXIT
bash "$script/fixture.sh" "$priv/media" > "$out/fixture.json"
openssl req -new -newkey rsa:2048 -x509 -sha256 -nodes -days 2 -subj /CN=QA-DASH-Ephemeral-CA -addext basicConstraints=critical,CA:TRUE -addext keyUsage=critical,keyCertSign,cRLSign -keyout "$priv/ca.key" -out "$priv/ca.crt" 2>/dev/null
openssl req -new -newkey rsa:2048 -nodes -subj /CN=10.0.2.2 -keyout "$priv/s.key" -out "$priv/s.csr" 2>/dev/null
printf 'subjectAltName=IP:10.0.2.2,IP:127.0.0.1\nkeyUsage=digitalSignature,keyEncipherment\nextendedKeyUsage=serverAuth\nbasicConstraints=critical,CA:FALSE\n' > "$priv/ext"
openssl x509 -req -sha256 -days 2 -in "$priv/s.csr" -CA "$priv/ca.crt" -CAkey "$priv/ca.key" -CAcreateserial -extfile "$priv/ext" -out "$priv/s.crt" 2>/dev/null
ca=$(openssl x509 -in "$priv/ca.crt" -outform der | base64 -w0) # public cert only
python3 "$script/fixture.py" serve "$priv/media" --port 18726 --trace "$out/origin.jsonl" --cert "$priv/s.crt" --key "$priv/s.key" &
server=$!
for i in {1..25}; do curl -fsS --connect-timeout 1 --cacert "$priv/ca.crt" -r 0-1 https://127.0.0.1:18726/cdn/video.mp4 >/dev/null && break; sleep .5; done
curl -fsS --cacert "$priv/ca.crt" -r 0-1 https://127.0.0.1:18726/cdn/audio.mp4 >/dev/null
(cd "$(dirname "$release")" && sha256sum "$(basename "$release")") > "$out/release.sha256"
adb install -r "$release" | tee "$out/release-install.txt"
grep -q 'Success' "$out/release-install.txt"
adb install -r "$debug";adb install -r "$tests"
readarray -t spec < <(python3 - "$out/fixture.json" <<'PY'
import json,sys
x=json.load(open(sys.argv[1]))
for t in ('video','audio'):
 for k in ('initialization','indexRange'):
  print(x[t][k])
PY
)
# Diagnostic separate route, not mixed into paired direct measurements. No preexisting account needed.
for lane in old indexed indexed302; do
    adb shell am instrument -w -e indexedFixture 1 -e expectedSdk "$api" -e coreLane "$lane" -e fixtureCa "$ca" \
        -e vi "${spec[0]}" -e vx "${spec[1]}" -e ai "${spec[2]}" -e ax "${spec[3]}" \
        "$tp/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest" | tee "$out/$lane.txt"
    grep -F "PASS DASH-PIXELS lane=$lane api=$api " "$out/$lane.txt"
done
