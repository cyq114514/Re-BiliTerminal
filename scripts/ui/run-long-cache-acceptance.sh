#!/usr/bin/env bash
# Run against a fresh emulator Debug install with the matching androidTest APK installed.
set -euo pipefail
fixture=${1:?fixture directory required}
suite=${2:-candidate}
case "$suite" in baseline|candidate) ;; *) echo 'Expected baseline or candidate';exit 2;; esac
app=com.RobinNotBad.BiliClient.re.test
runner="$app.test/androidx.test.runner.AndroidJUnitRunner"
adb=${ADB:-adb}
if [ "$("$adb" shell getprop ro.kernel.qemu | tr -d '\r')" != 1 ] &&
   [ "$("$adb" shell getprop ro.boot.qemu | tr -d '\r')" != 1 ]; then
    echo 'This offline download test is permitted only in a fresh Android emulator.'
    exit 3
fi
test -s "$fixture/fixtures.sha256"
(cd "$fixture";sha256sum -c fixtures.sha256)
path=/data/local/tmp/astra-cache-fixtures-qa
"$adb" shell mkdir -p "$path"
"$adb" shell run-as "$app" mkdir -p files/astra-cache-fixtures
for media in short long changed dv da; do
    "$adb" push "$fixture/$media.mp4" "$path/$media.mp4" >/dev/null
    "$adb" shell "run-as $app sh -c 'cat $path/$media.mp4 > files/astra-cache-fixtures/$media.mp4'"
done
"$adb" shell am instrument -w -r -e cacheAcceptance "$suite" \
    -e class com.RobinNotBad.BiliClient.service.DownloadCacheAcceptanceDeviceTest "$runner"
