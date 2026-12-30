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
copy_shot() {
    local name=$1
    adb exec-out run-as "$pkg" cat "files/menu-glyphs/$name" | \
        python3 -c 'import pathlib,sys; b=sys.stdin.buffer.read(); assert b.startswith(b"\x89PNG\r\n\x1a\n") and b.endswith(b"IEND\xaeB`\x82"), "incomplete screenshot"; pathlib.Path(sys.argv[1]).write_bytes(b)' "$out/$name"
}
diagnose() {
    local rc=$?
    trap - EXIT
    if (( rc != 0 )); then
        # Report before the five best-effort probes, which may fail independently.
        printf 'MENU_GLYPH_FAILURE phase=%s rc=%d\n' "$phase" "$rc" >&2 || :
        local shot
        for shot in menu-media-readiness-failure.png "menu-media-$shape-180.png" \
                menu-media-"$shape"-2col-{short_video,follow_videos,movie}-180.png; do
            if adb shell run-as "$pkg" test -f "files/menu-glyphs/$shot"; then
                copy_shot "$shot" || :
            fi
        done
    fi
    exit "$rc"
}
phase=clear
trap diagnose EXIT
# The host captured the ordinary report already. The replay uses precisely the
# suite's reviewed synthetic opt-outs and prior notice acknowledgment.
adb shell pm clear "$pkg" | tr -d '\r' | grep -Fx Success
phase=push-prefs
adb push "$report/prefs.xml" /data/local/tmp/rebili-ui-prefs.xml >/dev/null
phase=install-prefs
adb shell "run-as $pkg sh -c 'mkdir -p shared_prefs && cp /data/local/tmp/rebili-ui-prefs.xml shared_prefs/default.xml && chmod 600 shared_prefs/default.xml'"
phase=wake
adb shell input keyevent 224
phase=unlock
adb shell wm dismiss-keyguard
cls=com.RobinNotBad.BiliClient.ui.MenuMediaGlyphDeviceTest
method=menuMediaGlyphsAreDistinctAndNavigate
phase=instrument
timeout -k 5 150 adb shell am instrument -w -r -e class "$cls#$method" \
    -e listener com.RobinNotBad.BiliClient.ui.UiReportListener \
    "$testpkg/androidx.test.runner.AndroidJUnitRunner" | tr -d '\r' > "$out/instrumentation.txt"
phase=read-xml
adb exec-out run-as "$pkg" cat files/ui-report/TEST-ui-smoke.xml > "$out/TEST-menu-glyphs.xml"
# This run gets its own fresh XML + framework terminal, never the preceding suite's receipt.
phase=verify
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
phase=copy-shot
for variant in "" "-2col-short_video" "-2col-follow_videos" "-2col-movie"; do
    name="menu-media-${shape}${variant}-180.png"
    copy_shot "$name"
done
