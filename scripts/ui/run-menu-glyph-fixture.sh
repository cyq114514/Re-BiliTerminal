#!/usr/bin/env bash
# Only the same CI-owned disposable debug AVD after existing smoke/fixture evidence is archived.
set -Eeuo pipefail
[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted ]]
pkg=$1 testpkg=$2 report=$3
[[ $pkg == com.RobinNotBad.BiliClient.re.test && $testpkg == "$pkg.test" && -s "$report/prefs.xml" ]]
case $4 in 1) shape=round;; 0) shape=square;; *) exit 2;; esac
case "$(adb get-serialno)" in emulator-*) ;; *) exit 2;; esac
[[ $(adb shell getprop ro.kernel.qemu | tr -d '\r') == 1 || $(adb shell getprop ro.boot.qemu | tr -d '\r') == 1 ]]
out="$report/menu-glyphs"
mkdir "$out"
diagnose() {
    local rc=$?
    trap - EXIT
    if (( rc != 0 )); then
        local shot
        for shot in menu-media-readiness-failure.png "menu-media-$shape-180.png" \
                menu-media-"$shape"-2col-{short_video,follow_videos,movie}-180.png; do
            if adb shell run-as "$pkg" test -f "/sdcard/Android/data/$pkg/files/ui-shots/$shot"; then
                adb exec-out run-as "$pkg" cat "/sdcard/Android/data/$pkg/files/ui-shots/$shot" > "$out/$shot" || :
            fi
        done
    fi
    exit "$rc"
}
trap diagnose EXIT
# The host captured the ordinary report already. The replay uses precisely the
# suite's reviewed synthetic opt-outs and prior notice acknowledgment.
adb shell pm clear "$pkg" | tr -d '\r' | grep -Fx Success
adb push "$report/prefs.xml" /data/local/tmp/rebili-ui-prefs.xml >/dev/null
adb shell "run-as $pkg sh -c 'mkdir -p shared_prefs && cp /data/local/tmp/rebili-ui-prefs.xml shared_prefs/default.xml && chmod 600 shared_prefs/default.xml'"
adb shell input keyevent 224
adb shell wm dismiss-keyguard
cls=com.RobinNotBad.BiliClient.ui.MenuMediaGlyphDeviceTest
method=menuMediaGlyphsAreDistinctAndNavigate
timeout -k 5 150 adb shell am instrument -w -r -e class "$cls#$method" \
    -e listener com.RobinNotBad.BiliClient.ui.UiReportListener \
    "$testpkg/androidx.test.runner.AndroidJUnitRunner" | tr -d '\r' > "$out/instrumentation.txt"
adb exec-out run-as "$pkg" cat files/ui-report/TEST-ui-smoke.xml > "$out/TEST-menu-glyphs.xml"
# This run gets its own fresh XML + framework terminal, never the preceding suite's receipt.
python3 - "$out" "$cls" "$method" <<'PY'
import sys
import xml.etree.ElementTree as ET
from pathlib import Path
out, cls, method = Path(sys.argv[1]), *sys.argv[2:]
lines = (out / 'instrumentation.txt').read_text().splitlines()
end = [x for x in lines if x.strip()]
assert end[-1:] == ['INSTRUMENTATION_CODE: -1'] and end.count('OK (1 test)') == 1, 'missing JUnit terminal'
assert [x for x in end if x.startswith('INSTRUMENTATION_STATUS_CODE:')] == ['INSTRUMENTATION_STATUS_CODE: 1','INSTRUMENTATION_STATUS_CODE: 0'], 'incomplete/status contradiction'
root = ET.parse(out / 'TEST-menu-glyphs.xml')
[suite] = root.iter('testsuite')
assert [suite.get(k) for k in ('tests','errors','failures','skipped')] == ['1','0','0','0']
[case] = suite.iter('testcase')
assert case.get('classname') == cls and case.get('name') == method and len(case) == 0 and float(case.get('time')) > 0
PY
for variant in "" "-2col-short_video" "-2col-follow_videos" "-2col-movie"; do
    name="menu-media-${shape}${variant}-180.png"
    adb exec-out run-as "$pkg" cat "/sdcard/Android/data/$pkg/files/ui-shots/$name" > "$out/$name"
    python3 -c 'import sys; b=open(sys.argv[1],"rb").read(); assert b.startswith(b"\x89PNG\r\n\x1a\n") and b.endswith(b"IEND\xaeB`\x82"), "incomplete screenshot"' "$out/$name"
done
