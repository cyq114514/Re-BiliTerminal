#!/usr/bin/env bash
set -euo pipefail
dp=com.RobinNotBad.BiliClient.re.test
tp=$dp.test
mkdir -p evidence
adb shell getprop ro.build.version.sdk | tr -d '\r' | tee evidence/api | grep -Fx "$1"
adb shell svc power stayon true
adb shell settings put system screen_off_timeout 1800000
if (( $1 >= 26 )); then adb shell wm dismiss-keyguard; fi
sha256sum apks/*.apk > evidence/apks.sha256
adb install -r apks/A.apk | tr -d '\r' | grep -Fx Success
adb install -r -t apks/tests.apk | tr -d '\r' | grep -Fx Success
priv=$(mktemp -d)
cat > "$priv/privacy.xml" <<'XML'
<?xml version="1.0" encoding="utf-8" standalone="yes"?>
<map>
  <boolean name="crash_report_enabled_v2" value="false"/>
  <boolean name="usage_stats_enabled_v2" value="false"/>
  <boolean name="crash_report_notice_v2" value="true"/>
</map>
XML
adb push "$priv/privacy.xml" /data/local/tmp/au-privacy.xml >/dev/null
adb shell "run-as $dp sh -c 'test ! -e shared_prefs/default.xml && mkdir -p shared_prefs && cp /data/local/tmp/au-privacy.xml shared_prefs/default.xml && chmod 600 shared_prefs/default.xml'"
adb shell "run-as $dp cat shared_prefs/default.xml" | tr -d '\r' | diff - "$priv/privacy.xml"
python3 scripts/live-sync/origin.py "$priv" >evidence/origin.txt &
server=$!
trap 'kill "$server" 2>/dev/null || :' EXIT
for i in {1..60}; do
    if grep -qx ready evidence/origin.txt; then break; fi
    sleep 1
done
grep -qx ready evidence/origin.txt
sha256sum "$priv"/*.flv >evidence/fixtures.sha256
failed=0
pactl list short sinks | awk '{print $2}' | grep -Fx live
pactl list short sources | awk '{print $2}' | grep -Fx live.monitor
for lane in base early late opensles; do
    label=$lane
    adb shell am force-stop "$dp"
    tones=evidence/$lane.tones
    /usr/bin/python3 scripts/live-sync/monitor.py capture "$tones" &
    monitor=$!
    sleep 2
    /usr/bin/python3 scripts/live-sync/monitor.py reference "$tones"
    sleep 1
    if ! timeout 75 adb shell am instrument -w -r -e liveSync "$lane" \
        "$tp/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest" > "$priv/$label"; then
        failed=1
    fi
    sleep 1
    /usr/bin/python3 scripts/live-sync/monitor.py reference "$tones"
    sleep 1
    kill "$monitor" || failed=1
    wait "$monitor" || test "$?" = 143
    tr -d '\r' < "$priv/$label" > "$priv/$label.clean"
    if ! grep -Fx "LIVE_SYNC_CAPTURE $lane" "$priv/$label.clean" || ! grep -Fx "INSTRUMENTATION_CODE: -1" "$priv/$label.clean"; then
        echo "FAIL $label"
        grep '^FAIL:' "$priv/$label" | cut -d: -f1-2 | grep -E '^FAIL: [a-zA-Z0-9.$]+$' || :
        failed=1
    fi
    adb shell "run-as $dp cat files/sync-$lane" | tr -d '\r' >"evidence/$label.txt"
done
python3 scripts/live-sync/analyze.py evidence | tee evidence/summary
test "$failed" = 0
