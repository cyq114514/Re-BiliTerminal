#!/usr/bin/env bash
# Disposable GitHub-hosted AVD only. No prior app install or first-launch telemetry.
# Supply the ordinary, unsigned Debug pair (not the -PkitkatIjkTest harness).
# For historical A/B run the same typed-evidence test harness against both target APKs.
# Older runner APKs without cacheRun/cacheCase are incompatible, not baseline passes.
# Stdout = JSON verdict; stderr = sanitized protocol trace; do not archive raw logcat/stacks.
set -euo pipefail
fixture=${1:?fixture directory required}
suite=${2:?candidate or baseline}
app_apk=${3:?Debug target APK}; test_apk=${4:?matching AndroidJUnitRunner test APK}
case "$suite" in baseline|candidate) ;; *) echo 'Expected baseline or candidate';exit 2;; esac
app=com.RobinNotBad.BiliClient.re.test
runner="$app.test/androidx.test.runner.AndroidJUnitRunner"
script_dir=$(cd "$(dirname "$0")" && pwd)
# The existing guard verifies GitHub-hosted, qemu/serial and package absence, then
# fences IPv4/IPv6 before installation. It fails closed on a previously used AVD.
serial=$(timeout 10 adb get-serialno); [[ $serial =~ ^emulator-[0-9]+$ ]]
export ANDROID_SERIAL="$serial"
# Historical baseline/candidate callers may use different SDKs. Require
# their explicit expected API and keep same-serial fixture receipts separate.
: "${CI_EXPECTED_API:?supply the expected SDK for this device fixture}"
CI_PREFLIGHT_DIR="${CI_PREFLIGHT_DIR:-${RUNNER_TEMP:?}/cache-$suite-preflight}"   bash "$script_dir/../ci-isolate-emulator.sh" >&2
device=(adb -s "$serial")
sdk=$("${device[@]}" shell getprop ro.build.version.sdk | tr -d '\r')
[[ $sdk =~ ^[0-9]{2,3}$ ]] || { echo "Cannot determine emulator SDK" >&2; exit 3; }
aapt=${AAPT:-$(find "${ANDROID_SDK_ROOT:-${ANDROID_HOME:?}}/build-tools" -name aapt | sort -V | tail -1)}
pkg() { "$aapt" dump badging "$1" | sed -n "s/^package: name='\([^']*\)'.*/\1/p"; }
[[ $(pkg "$app_apk") == "$app" && $(pkg "$test_apk") == "$app.test" ]]
"${device[@]}" install "$app_apk" | tr -d '\r' | grep -Fx Success >&2
"${device[@]}" install -t "$test_apk" | tr -d '\r' | grep -Fx Success >&2
"${device[@]}" shell pm list instrumentation | tr -d '\r' | grep -Fxq "instrumentation:$runner (target=$app)"
test -s "$fixture/fixtures.sha256"
(cd "$fixture";sha256sum -c fixtures.sha256) >&2
path=/data/local/tmp/astra-cache-fixtures-qa
"${device[@]}" shell mkdir -p "$path"
"${device[@]}" shell run-as "$app" mkdir -p files/astra-cache-fixtures
for media in short long changed dv da; do
    "${device[@]}" push "$fixture/$media.mp4" "$path/$media.mp4" >/dev/null
    "${device[@]}" shell "run-as $app sh -c 'cat $path/$media.mp4 > files/astra-cache-fixtures/$media.mp4'"
done
# shell-v1 may report transport success for a failed test. Conversely, do not emit
# a passing JSON result if adb fails after printing an otherwise complete stream.
umask 077
raw=$(mktemp "${TMPDIR:-/tmp}/rebili-cache-evidence.XXXXXXXX")
trap 'rm -f "$raw"' EXIT
if ! "${device[@]}" shell am instrument -w -r -e cacheAcceptance "$suite" \
    -e class 'com.RobinNotBad.BiliClient.service.DownloadCacheAcceptanceDeviceTest#realServicePersistsValidatedRangesAndRendersLongOfflineFile' "$runner" > "$raw"; then
    python3 "$script_dir/cache-verdict.py" "$sdk" "$suite" --diagnostic-only < "$raw"
    echo 'adb instrumentation transport failed' >&2
    exit 1
fi
python3 "$script_dir/cache-verdict.py" "$sdk" "$suite" < "$raw"
