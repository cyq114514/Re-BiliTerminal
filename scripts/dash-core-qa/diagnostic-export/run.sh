#!/usr/bin/env bash
# One fresh GitHub-hosted stock API28 guest. No workflow changes, release key or real account.
set -euo pipefail
ROOT="$(cd "$(dirname "$0")" && pwd)"
script="$ROOT/.."
debug="${1:?reviewed debug APK}"; tests="${2:?reviewed AndroidTest APK}"
debug_sha="${3:?reviewed debug SHA256}"; tests_sha="${4:?reviewed AndroidTest SHA256}"; out="${5:?new output directory}"
[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted && ${ANDROID_SERIAL:-} == emulator-5556 ]]
[[ "$debug_sha" =~ ^[0-9a-f]{64}$ && "$tests_sha" =~ ^[0-9a-f]{64}$ ]]
test "$(sha256sum "$debug" | cut -d' ' -f1)" = "$debug_sha"; test "$(sha256sum "$tests" | cut -d' ' -f1)" = "$tests_sha"
device(){ timeout --kill-after=2s 25s adb -s emulator-5556 "$@"; }
test "$(device shell getprop ro.kernel.qemu | tr -d '\r')" = 1
test "$(device shell getprop ro.build.version.sdk | tr -d '\r')" = 28
test "$(device emu avd name | tr -d '\r')" = "$(printf 'dash_core28\nOK')"
test "$(device shell getprop ro.product.cpu.abi | tr -d '\r')" = x86
test ! -e "$out"; mkdir -p "$out"
work="$(mktemp -d)"; server=''; installed=false; instrument_rc=not_run
receiver=org.rebili.fixture.dashreceiver; dp=com.RobinNotBad.BiliClient.re.test; tp="$dp.test"
cleanup(){
  rc=$?; trap - EXIT
  if [[ -n "$server" ]]; then kill "$server" 2>/dev/null || :; wait "$server" 2>/dev/null || :; fi
  if [[ "$installed" == true ]]; then device uninstall "$receiver" >/dev/null 2>&1 || :; fi
  rm -rf "$work"
  printf 'device_exit=%s instrumentation_rc=%s\n' "$rc" "$instrument_rc" > "$out/terminal.txt"
  exit "$rc"
}
trap cleanup EXIT; trap 'exit 124' TERM
for pkg in "$dp" "$tp" "$receiver"; do
  inventory="$(device shell pm list packages "$pkg" | tr -d '\r')"
  if grep -Fxq "package:$pkg" <<<"$inventory"; then echo 'fresh guest required'; exit 1; fi
done
CI_EXPECTED_API=28 CI_EXPECTED_ABI=x86 DASH_REWRITE_OUTPUT="$out" bash "$script/../ci-isolate-emulator.sh" dash-fixture
device shell svc power stayon true
device shell settings put system screen_off_timeout 1800000
device shell wm dismiss-keyguard
{ device shell wm size; device shell wm density; } | tr -d '\r' > "$out/native-geometry-boot.txt"
test "$(wc -l < "$out/native-geometry-boot.txt")" -eq 2
grep -Ex 'Physical size: [1-9][0-9]*x[1-9][0-9]*' "$out/native-geometry-boot.txt"
grep -Ex 'Physical density: [1-9][0-9]*' "$out/native-geometry-boot.txt"
printf '%s\n%s\n' "$debug_sha" "$tests_sha" > "$out/apk-sha256.txt"
sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:?SDK required}}"
tools="${BUILD_TOOLS:-$(find "$sdk/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -1)}"
android_jar="${ANDROID_JAR:-$(find "$sdk/platforms" -name android.jar | sort -V | tail -1)}"
package(){ "$tools/aapt" dump badging "$1" | sed -n "s/^package: name='\([^']*\)'.*/\1/p"; }
test "$(package "$debug")" = "$dp"; test "$(package "$tests")" = "$tp"
bash "$ROOT/short-fixture.sh" "$work/media" > "$out/fixture.json"
cp "$work/media/"*-probe.json "$out/"
openssl req -new -newkey rsa:2048 -x509 -sha256 -nodes -days 2 -subj /CN=QA-DASH-Ephemeral-CA -addext basicConstraints=critical,CA:TRUE -addext keyUsage=critical,keyCertSign,cRLSign -keyout "$work/ca.key" -out "$work/ca.crt" 2>/dev/null
openssl req -new -newkey rsa:2048 -nodes -subj /CN=10.0.2.2 -keyout "$work/server.key" -out "$work/server.csr" 2>/dev/null
printf 'subjectAltName=IP:10.0.2.2,IP:127.0.0.1\nkeyUsage=digitalSignature,keyEncipherment\nextendedKeyUsage=serverAuth\nbasicConstraints=critical,CA:FALSE\n' > "$work/ext"
openssl x509 -req -sha256 -days 2 -in "$work/server.csr" -CA "$work/ca.crt" -CAkey "$work/ca.key" -CAcreateserial -extfile "$work/ext" -out "$work/server.crt" 2>/dev/null
ca="$(openssl x509 -in "$work/ca.crt" -outform der | base64 -w0)"
python3 "$script/fixture.py" serve "$work/media" --port 18726 --trace "$out/origin.jsonl" --cert "$work/server.crt" --key "$work/server.key" & server=$!
for i in {1..25}; do
  if curl -fsS --connect-timeout 1 --max-time 2 --cacert "$work/ca.crt" -r 0-1 https://127.0.0.1:18726/cdn/video.mp4 >/dev/null; then break; fi
  sleep .3
done
for n in video audio; do
  status="$(curl -fsS --max-time 3 --cacert "$work/ca.crt" -r 0-1 -o "$work/$n-range" -w '%{http_code}' "https://127.0.0.1:18726/cdn/$n.mp4")"
  test "$status" = 206; test "$(wc -c < "$work/$n-range")" -eq 2
  cmp -n 2 "$work/$n-range" "$work/media/$n.mp4"
done
printf 'APK_INSTALL_STARTED\n' > "$out/apk-install-started.txt"
device install "$debug" | tr -d '\r' | grep -Fx Success
device install -t "$tests" | tr -d '\r' | grep -Fx Success
device shell pm list instrumentation | tr -d '\r' | grep -Fx "instrumentation:$tp/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest (target=$dp)"
cat > "$work/privacy.xml" <<'XML'
<?xml version="1.0" encoding="utf-8" standalone="yes"?>
<map>
  <boolean name="crash_report_enabled_v2" value="false"/>
  <boolean name="usage_stats_enabled_v2" value="false"/>
  <boolean name="crash_report_notice_v2" value="true"/>
</map>
XML
device push "$work/privacy.xml" /data/local/tmp/dash-qa-privacy.xml >/dev/null
device shell "run-as $dp sh -c 'test ! -e shared_prefs/default.xml && mkdir -p shared_prefs && cp /data/local/tmp/dash-qa-privacy.xml shared_prefs/default.xml && chmod 600 shared_prefs/default.xml'"
device shell "run-as $dp cat shared_prefs/default.xml" | tr -d '\r' | diff - "$work/privacy.xml"
device shell rm -f /data/local/tmp/dash-qa-privacy.xml
# Build receiver as distinct UID with disposable test key. No release key.
mkdir -p "$work/classes" "$work/dex"
"$tools/aapt2" link --manifest "$ROOT/AndroidManifest.xml" -I "$android_jar" -o "$work/receiver-base.apk"
javac --release 8 -cp "$android_jar" -d "$work/classes" "$ROOT/DashExportReceiver.java"
jar cf "$work/classes.jar" -C "$work/classes" .
"$tools/d8" --min-api 19 --lib "$android_jar" --output "$work/dex" "$work/classes.jar"
(cd "$work/dex"; zip -q "$work/receiver-base.apk" classes.dex)
"$tools/zipalign" -f 4 "$work/receiver-base.apk" "$work/receiver-aligned.apk"
keytool -genkeypair -keystore "$work/receiver.jks" -storepass fixture-local-only -keypass fixture-local-only \
    -alias disposable-fixture -dname CN=DisposableFixture -keyalg RSA -keysize 2048 -validity 2 >/dev/null 2>&1
"$tools/apksigner" sign --ks "$work/receiver.jks" --ks-pass pass:fixture-local-only --key-pass pass:fixture-local-only \
    --min-sdk-version 19 --out "$work/receiver.apk" "$work/receiver-aligned.apk"
test "$(package "$work/receiver.apk")" = "$receiver"
device install "$work/receiver.apk" | tr -d '\r' | grep -Fx Success; installed=true
receipt_log(){ device logcat -d -v raw -s DASH-EXPORT-RECEIPT:I '*:S' | tr -d '\r' | sed '/^--------- beginning of /d; /^[[:space:]]*$/d'; }
receipt_log > "$out/receiver-before.txt"; test ! -s "$out/receiver-before.txt"
readarray -t spec < <(python3 - "$out/fixture.json" <<'PY'
import json,sys
x=json.load(open(sys.argv[1]))
for t in ("video","audio"):
 for k in ("initialization","indexRange"): print(x[t][k])
PY
)
test "${#spec[@]}" = 4
set +e
timeout -k 5s 120s adb -s emulator-5556 shell am instrument -w -r \
  -e indexedFixture 1 -e expectedSdk 28 -e coreLane diagnostic-export \
  -e fixtureCa "$ca" -e vi "${spec[0]}" -e vx "${spec[1]}" -e ai "${spec[2]}" -e ax "${spec[3]}" \
  "$tp/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest" | tr -d '\r' | tee "$out/diagnostic-export.txt"
pipeline=("${PIPESTATUS[@]}"); set -e; instrument_rc="${pipeline[0]}";test "${pipeline[1]}/${pipeline[2]}" = 0/0
for i in {1..20}; do
    receipt_log > "$out/receiver.txt"; if [[ -s "$out/receiver.txt" ]]; then break; fi; sleep .3
done
{ device shell wm size; device shell wm density; } | tr -d '\r' > "$out/native-geometry-end.txt"
cmp "$out/native-geometry-boot.txt" "$out/native-geometry-end.txt"
python3 "$ROOT/verify.py" "$out/diagnostic-export.txt" "$out/receiver.txt" "$instrument_rc" | tee "$out/verified.txt"
