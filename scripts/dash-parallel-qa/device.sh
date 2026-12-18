#!/usr/bin/env bash
# Synthetic fixture + exact signed package, no account, CI-only disposable QEMU device.
set -euo pipefail
api=${1:?}; shape=${2:?}; mode=${3:?}; apks=${4:-parallel-apks}; out=${5:-parallel-evidence}
case "$api:$shape:$mode" in 19:legacy:smoke|21:legacy:smoke|28:round:smoke|28:square:smoke|28:square:bench) ;;*) exit 2;;esac
pkg=com.RobinNotBad.BiliClient.re.dashparallel;testpkg=$pkg.test
test "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" = 1
test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = "$api"
test ! -e "$out"; mkdir -p "$out"
priv=$(mktemp -d); server=''
stop(){ if [[ -n $server ]];then kill "$server" 2>/dev/null || :;wait "$server" 2>/dev/null || :;server='';fi; }
trap 'stop; rm -rf "$priv"' EXIT
(cd "$apks";sha256sum -c SHA256SUMS)
adb install -r "$apks/Re-DASH-parallel-release.apk";adb install -r "$apks/instrumentation.apk"
installed=$(adb shell pm path "$pkg" | tr -d '\r' | sed -n 's/^package://p')
test -n "$installed"; adb pull "$installed" "$priv/installed.apk" >/dev/null
cmp "$priv/installed.apk" "$apks/Re-DASH-parallel-release.apk"
sha256sum "$priv/installed.apk" | awk '{print $1}' > "$out/installed-apk.sha256"
cat "$apks/SOURCE" > "$out/source-commit.txt"
runner=$testpkg/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest
# Same signed app under test on all targets. Images, screenshot and UI paths never use real hardware/accounts.
settings_failed=0
adb shell am instrument -w -e indexedFixture 1 -e experimentCase settings -e shape "$shape" "$runner" > "$out/settings.txt" || settings_failed=1
if [[ $settings_failed == 0 ]] && grep -F 'PASS DASH-PARALLEL-SETTINGS' "$out/settings.txt";then
  python3 - "$out/settings.txt" "$out/settings.png" <<'PYSCREEN' || settings_failed=1
import sys,pathlib,base64
f,p=map(pathlib.Path,sys.argv[1:]);lines=f.read_text().splitlines();prefix="DASH_QA_SCREENSHOT "
shot=[line[len(prefix):] for line in lines if line.startswith(prefix)]
f.write_text("\n".join(line for line in lines if not line.startswith(prefix))+"\n")
assert len(shot)==1 and len(shot[0])<=550000
b=base64.b64decode(shot[0],validate=True);assert b.startswith(b"\x89PNG\r\n\x1a\n");p.write_bytes(b)
PYSCREEN
else
  sed -n '/^FAIL: /p' "$out/settings.txt";settings_failed=1
fi
bash scripts/dash-core-qa/fixture.sh "$priv/media" > "$out/fixture.json"
# Hosted Ubuntu's system Python ships python3-cryptography. Guest clocks may trail
# the host; keep strict validity verification and give both test certificates 1 hour of margin.
/usr/bin/python3 scripts/dash-parallel-qa/fixture_tls.py "$priv"
ca=$(openssl x509 -in "$priv/ca.crt" -outform der | base64 -w0)
readarray -t ranges < <(python3 -c "import json,sys;x=json.load(open(sys.argv[1]));print(*(x[t][k] for t in ['video','audio'] for k in ['initialization','indexRange']),sep='\n')" "$out/fixture.json")
fails=$settings_failed; samples=0
sample(){
  local lane=$1 scene=$2 warmth=$3 pause=$4 redirect=$5 run=$6
  local name="$scene-$warmth-$pause-$redirect-$lane-$run"
  local dir="$out/$name";mkdir -p "$dir";samples=$((samples+1))
  python3 scripts/dash-core-qa/fixture.py serve "$priv/media" --trace "$dir/origin.jsonl" --body-pause-ms "$pause" --cert "$priv/s.crt" --key "$priv/s.key" & server=$!
  local ready=0
  for x in {1..40};do
    if [[ $(curl -s --cacert "$priv/ca.crt" --connect-timeout 1 -o /dev/null -w '%{http_code}' https://127.0.0.1:18726/health || :) == 404 ]];then ready=1;break;fi
    sleep .1
  done
  if [[ $ready == 0 ]];then stop;exit 3;fi
  # A fresh instrumentation invocation restarts the app process; a warm trial primes the same process and HTTP client's pool on a traffic-tagged warmup route.
  timeout 150 adb shell am instrument -w -e indexedFixture 1 -e expectedSdk "$api" -e experimentCase "$scene" -e coreLane "$lane" -e warmth "$warmth" -e redirect "$redirect" -e fixtureCa "$ca" \
    -e vi "${ranges[0]}" -e vx "${ranges[1]}" -e ai "${ranges[2]}" -e ax "${ranges[3]}" "$runner" > "$dir/frame.txt" || :
  sleep .35; stop
  if grep -q "^PASS DASH-PIXELS lane=$lane api=$api " "$dir/frame.txt" && [[ -s "$dir/origin.jsonl" ]];then
     python3 scripts/dash-parallel-qa/origin_report.py "$dir/origin.jsonl" > "$dir/origin-summary.json"
  else
     sed -n '/^FAIL: /p' "$dir/frame.txt";printf 'FAIL: %s\n' "$name";fails=$((fails+1))
  fi
}
if [[ $mode == smoke ]];then
  if [[ $api == 28 ]];then
    sample p12 export cold 0 0 1
    adb pull "/sdcard/Android/data/$pkg/files/dash-qa/synthetic-dash-core.txt" "$out/synthetic-dash-core.txt" >/dev/null || fails=$((fails+1))
  fi
  for lane in old indexed off p12;do sample "$lane" start cold 0 0 1;done
  for pause in 150 250;do for lane in indexed p12;do sample "$lane" start cold "$pause" 0 1;done;done
  for lane in indexed p12;do sample "$lane" burst cold 150 1 1;sample "$lane" resume warm 250 0 1;sample "$lane" resumeProd cold 150 1 1;done
  if [[ $api == 19 ]];then
    # Explicit off, requested-on under KitKat gate, and the unmodified indexed path:
    # independent observations of the same burst; no synthetic event/position injected.
    sample off burst cold 150 1 1
  fi
  # One rapid-seek trial failed on API28 square. Keep repetitions rather
  # than dropping the entire failed shape or masking a stale seek callback.
  if [[ $shape == square || $shape == legacy ]];then
    # Preserve the exact failing Android 9 square scenario; repeat more than ten times.
    repetitions=10
    if [[ $shape == square ]];then repetitions=20;fi
    for ((i=2;i<=repetitions;i++));do
      if ((i%2));then pair=(indexed p12);else pair=(p12 indexed);fi
      if [[ $api == 19 ]];then
        case $((i%3)) in 0) pair=(indexed off p12);;1) pair=(p12 indexed off);;2) pair=(off p12 indexed);;esac
      fi
      for lane in "${pair[@]}";do sample "$lane" burst cold 150 1 "$i";done
    done
  fi
else
  for i in {1..10};do
    # Alternate pair order; do not pool different RTT/body pauses, scenes, images or process temperatures.
    lanes=(indexed p12);if (( i%2==0 ));then lanes=(p12 indexed);fi
    for p in 'start cold 0' 'start warm 0' 'start cold 150' 'start cold 250' 'resume cold 150' 'resumeProd cold 150';do
      read -r scene warmth pause <<< "$p"
      for lane in "${lanes[@]}";do sample "$lane" "$scene" "$warmth" "$pause" 0 "$i";done
    done
  done
fi
python3 scripts/dash-parallel-qa/report.py "$out" > "$out/summary.json"
echo "attempted=$samples failed=$fails" | tee "$out/result.txt"
test "$fails" -eq 0
