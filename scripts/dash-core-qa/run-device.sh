#!/usr/bin/env bash
# CI-only: exercise Debug and its instrumentation APK on a disposable emulator. No production installation or signing.
set -euo pipefail
api=${1:?19/21/28}; debug=${2:?Debug APK}; tests=${3:?instrumentation APK}
mode=${4:?au/core}
shard=$mode
case "$api/$mode" in 19/au|19/core|21/au|21/core|28/au|28/core) ;;*) echo 'unexpected API/shard'; exit 2;;esac
script="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
# Both hosted guests spend the same clock, including setup and the first guest.
if [[ ${GITHUB_ACTIONS:-} == true && ${BASH_SOURCE[0]} == "$0" ]]; then
    exec python3 -B "$script/device_budget.py" "$0" "$@"
fi
source "$script/queue-first-black.sh"
case "$(adb shell getprop ro.kernel.qemu | tr -d '\r')" in 1) ;;*) echo 'A disposable emulator is required'; exit 2;;esac
test "$(adb shell getprop ro.build.version.sdk | tr -d '\r')" = "$api"
aapt="${AAPT:-$(find "${ANDROID_SDK_ROOT:-${ANDROID_HOME:?}}/build-tools" -name aapt | sort -V | tail -1)}"
pkg(){ "$aapt" dump badging "$1" | sed -n "s/^package: name='\([^']*\)'.*/\1/p"; }
dp=$(pkg "$debug"); tp=$(pkg "$tests")
test "$dp" = "com.RobinNotBad.BiliClient.re.test"; test "$tp" = "$dp.test"
out="${DASH_REWRITE_OUTPUT:-dash-core-qa-device}"
out="$out/$shard"
test ! -e "$out"; mkdir -p "$out"; priv=$(mktemp -d);server=''
cleanup() {
    local rc=$?
    trap - EXIT
    if [[ -n "$server" ]] && ! python3 -B "$script/origin_guard.py" stop "$server" "$priv" "$out"; then
        if (( rc == 0 )); then rc=2; fi
    fi
    rm -rf "$priv" || { if (( rc == 0 )); then rc=2; fi; }
    exit "$rc"
}
trap cleanup EXIT
if [[ "$api" == 19 ]]; then
    # Never accept a previous shard, an override, or an unknown guest. Fence already verified by workflow.
    python3 "$script/kitkat-au-guest.py" "$mode-boot" "$out"
else
    # Native 5/9 guests have distinct names/serials and no wm overrides. Check
    # geometry before installing either APK and again after actual acceptance.
    native_geometry() {
        local phase=$1 serial=emulator-5556
        if [[ "$shard" == au ]]; then serial=emulator-5554; fi
        test "$(adb get-serialno | tr -d '\r')" = "$serial"
        test "$(adb emu avd name | tr -d '\r')" = "$(printf 'dash_%s%s\nOK' "$shard" "$api")"
        {
            adb shell wm size
            adb shell wm density
        } | tr -d '\r' > "$out/native-geometry-$phase.txt"
        if [[ "$shard" == au ]]; then
            printf 'Physical size: 240x240\nPhysical density: 160\n' | diff - "$out/native-geometry-$phase.txt"
        else
            # Do not force a resolution on the stock core guest.
            test "$(wc -l < "$out/native-geometry-$phase.txt")" -eq 2
            grep -Ex 'Physical size: [1-9][0-9]*x[1-9][0-9]*' "$out/native-geometry-$phase.txt"
            grep -Ex 'Physical density: [1-9][0-9]*' "$out/native-geometry-$phase.txt"
            if [[ "$phase" == end ]]; then cmp "$out/native-geometry-boot.txt" "$out/native-geometry-end.txt"; fi
        fi
    }
    native_geometry boot
    adb shell svc power stayon true
    adb shell settings put system screen_off_timeout 1800000
    if ((api>=26)); then adb shell wm dismiss-keyguard; fi
fi
sha256sum "$debug" "$tests" | cut -d' ' -f1 > "$out/apk-sha256.txt"
bash "$script/fixture.sh" "$priv/media" > "$out/fixture.json"
if [[ $mode == core ]]; then
    bash "$script/fixture.sh" "$priv/media/supply" supply > "$out/supply-fixture.json"
    python3 -B "$script/short_reference_fixture.py" create "$priv/media/short-reference" > "$out/short-reference-fixture.json"
fi
openssl req -new -newkey rsa:2048 -x509 -sha256 -nodes -days 2 -subj /CN=QA-DASH-Ephemeral-CA -addext basicConstraints=critical,CA:TRUE -addext keyUsage=critical,keyCertSign,cRLSign -keyout "$priv/ca.key" -out "$priv/ca.crt" 2>/dev/null
openssl req -new -newkey rsa:2048 -nodes -subj /CN=10.0.2.2 -keyout "$priv/s.key" -out "$priv/s.csr" 2>/dev/null
printf 'subjectAltName=IP:10.0.2.2,IP:127.0.0.1\nkeyUsage=digitalSignature,keyEncipherment\nextendedKeyUsage=serverAuth\nbasicConstraints=critical,CA:FALSE\n' > "$priv/ext"
openssl x509 -req -sha256 -days 2 -in "$priv/s.csr" -CA "$priv/ca.crt" -CAkey "$priv/ca.key" -CAcreateserial -extfile "$priv/ext" -out "$priv/s.crt" 2>/dev/null
ca=$(openssl x509 -in "$priv/ca.crt" -outform der | base64 -w0) # public cert only
python3 "$script/fixture.py" serve "$priv/media" --port 18726 --trace "$out/origin.jsonl" --cert "$priv/s.crt" --key "$priv/s.key" &
server=$!
python3 -B "$script/origin_guard.py" readiness "$server" "$priv" "$out"
# Mark consumption of the pre-APK boundary even if the first install fails.
# The retry wrapper must never replay this shard after this point.
printf 'APK_INSTALL_STARTED\n' > "$out/apk-install-started.txt"
adb install -r "$debug" | tr -d '\r' | grep -Fx Success
adb install -r -t "$tests" | tr -d '\r' | grep -Fx Success
adb shell pm list instrumentation | tr -d '\r' | grep -Fx "instrumentation:$tp/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest (target=$dp)"
# Fresh debug guest only: set a test decision BEFORE the first Application.onCreate.
# The verified dual-stack fence was installed before either APK; prefs are defense in depth.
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
readarray -t spec < <(python3 - "$out/fixture.json" <<'PY'
import json,sys
x=json.load(open(sys.argv[1]))
for t in ('video','audio'):
 for k in ('initialization','indexRange'):
  print(x[t][k])
PY
)
instrument_args=(-w)
if [[ "$api" != 19 ]]; then instrument_args+=(-r); fi
run_au() {
# Same offline AU link -> Activity -> IJK pipeline on API 19/21/28, no external accounts or APIs.
# Use an ordinary seekable AAC/M4A (AU CDN shape), not the fragmented/indexed DASH fixture.
ffmpeg -nostdin -loglevel error -i "$priv/media/audio.mp4" -map 0:a:0 \
    -c copy -movflags +faststart "$priv/au.m4a"
adb push "$priv/au.m4a" /data/local/tmp/rebili-au-qa.m4a >/dev/null
adb shell "run-as $dp sh -c 'mkdir -p files && cat /data/local/tmp/rebili-au-qa.m4a > files/au-qa.m4a'"
au_bytes=$(wc -c < "$priv/au.m4a")
# The AU guest was born at the native watch viewport; no size/density overrides.
adb shell wm size | tee "$out/au-screen.txt" | grep -F 240x240
adb shell wm density | tee -a "$out/au-screen.txt" | grep -E ': 160'
au_failed=0
for shape in square round; do
    if [[ "$api" == 19 ]]; then python3 "$script/kitkat-au-guest.py" "pre-$shape" "$out"; fi
    adb logcat -c
    if ! adb shell am instrument "${instrument_args[@]}" -e musicFixture "$shape" -e expectedSdk "$api" -e fixtureBytes "$au_bytes" \
        "$tp/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest" | tee "$out/au-$shape.txt"; then
        echo "instrumentation command failed ($shape)"
        au_failed=1
    fi
    # Print only scoped logs from this offline session before the emulator is destroyed.
    adb logcat -d -v brief -s 'AU-QA:D' 'ijk-proxy:D' 'IJKMEDIA:V' 'AndroidRuntime:E' \
        > "$out/au-$shape-logcat.txt"
    if [[ "$shape" == round ]]; then
        # Only the cover motion fixture: same synthetic AAC stream-copy, with
        # actual duration/size verified above the 38 min instrumentation cap + reserve.
        python3 -B "$script/cover_fixture.py" create "$priv/au.m4a" "$priv/au-cover-motion.m4a" > "$out/au-cover-fixture.json"
        cover_timeout=$(python3 -B "$script/cover_fixture.py" timeout-seconds)
        adb push "$priv/au-cover-motion.m4a" /data/local/tmp/rebili-au-cover-motion.m4a >/dev/null
        adb shell "run-as $dp sh -c 'cat /data/local/tmp/rebili-au-cover-motion.m4a > files/au-cover-motion.m4a'"
        # Exercise the deliberately skipped motion branch separately; preserve the ordinary zero-scale suite.
        if [[ -n ${DASH_STATE:-} ]]; then touch "$DASH_STATE/restore"; fi
        adb shell settings put global animator_duration_scale 1.0
        adb shell settings get global animator_duration_scale | tr -d '\r' | grep -E '^1(\.0)?$'
        adb logcat -c
        if [[ -n ${DASH_STATE:-} ]]; then touch "$DASH_STATE/animation"; fi
        echo "AU_HOST animation enter api=$api mono_ns=$(python3 -c 'import time; print(time.monotonic_ns())')" | tee "$out/animation-host.txt" || echo "AU_HOST enter diagnostic unavailable"
        # API28 only: retain the existing fixed CoverTrace samples before logcat
        # rotates. This disposable read-only observer has no part in the verdict.
        cover_trace_fd=''
        if [[ "$api" == 28 ]]; then
            exec {cover_trace_fd}> >(python3 -B "$script/live_cover_trace.py" "$out/cover-launch-live.txt" 2>/dev/null) || cover_trace_fd=''
        fi
        # Keep the timer, adb and both pipe readers in the supervisor's group.
        # Flush complete status lines even if the last writer never closes.
        if timeout --foreground -k 5s "${cover_timeout}s" adb shell am instrument -w -r -e musicFixture round -e musicAnimations 1 -e expectedSdk "$api" -e fixtureBytes "$au_bytes" \
            "$tp/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest" | stdbuf -oL tr -d '\r' | tee "$out/au-round-animation.txt"; then
            animation_rc=("${PIPESTATUS[@]}")
        else
            animation_rc=("${PIPESTATUS[@]}")
            au_failed=1
        fi
        if [[ -n "$cover_trace_fd" ]]; then exec {cover_trace_fd}>&- || :; fi
        echo "AU_HOST animation returned api=$api mono_ns=$(python3 -c 'import time; print(time.monotonic_ns())') pipe=${animation_rc[*]}" | tee -a "$out/animation-host.txt" || echo "AU_HOST return diagnostic unavailable"
        adb shell settings put global animator_duration_scale 0.0
        if [[ -n ${DASH_STATE:-} ]]; then rm "$DASH_STATE/restore"; fi
        adb logcat -d -v brief -s 'AU-QA:D' 'ijk-proxy:D' 'AndroidRuntime:E' > "$out/au-round-animation-logcat.txt"
        # Supplement the same original raw artifact with only allowlisted numeric
        # lifecycle categories from the isolated cover fixture. Never publish raw
        # audio-diag (it can include paths, URLs or titles).
        cover_receipt_failed=0
        if ! adb logcat -d -v threadtime -s 'AU-QA:D' 'audio-diag:E' \
            | python3 "$script/cover-lifecycle-evidence.py" >> "$out/au-round-animation-logcat.txt"; then
            echo "cover lifecycle receipt incomplete"
            au_failed=1
            cover_receipt_failed=1
        fi
        # The receipt must prove a single native lease without actual completion
        # or reprepare throughout cover motion. A short track used to loop the
        # same singleton and replace IJK before the square-owner assertion.
        if ! python3 -B "$script/cover_fixture.py" lifecycle "$out/au-round-animation-logcat.txt" > "$out/au-cover-lifecycle.json"; then
            au_failed=1
            cover_receipt_failed=1
        fi
        marker="PASS AU-ANIMATION api=$api shape=round viewport=240x240 density=288 horizontal+vertical-lock=true transition=true fastSwipe=true staleTapRejected=true gain=41:42"
        more_receipts=$(grep -E '^PLAYER_MORE_(QA|STALE_SEEK) ' "$out/au-round-animation.txt" || true)
        expected_more=$'PLAYER_MORE_QA music holdEarly=true holdOnce=true cancelled=true pageOwner=true focusOwner=true realSort=true applied=true refocus=true seekCancel=true\nPLAYER_MORE_QA queue holdEarly=true holdOnce=true cancelled=true pageOwner=true focusOwner=true realSort=true applied=true refocus=true seekCancel=true\nPLAYER_MORE_STALE_SEEK queue nativeReplacement=true deferredDown=true lateUp=true rejected=true'
        if [[ "$more_receipts" != "$expected_more" ]] \
            || [[ "$cover_receipt_failed" != 0 ]] \
            || [[ $(grep -c '^LYRIC_BOUNDARY_QA ' "$out/au-round-animation.txt") != 1 ]] \
            || [[ $(grep -c '^LYRIC_WRAPPED_QA ' "$out/au-round-animation.txt") != 2 ]] \
            || [[ $(grep -c '^LYRIC_WRAPPED_FRAME ' "$out/au-round-animation.txt") != 6 ]] \
            || [[ $(grep -Fxc "$marker" "$out/au-round-animation.txt") != 1 ]] \
            || grep -E 'INSTRUMENTATION_(FAILED|ABORTED)|^INSTRUMENTATION_STATUS_CODE: -|^INSTRUMENTATION_(STATUS|RESULT): (stack|Error|error|shortMsg)=|^FAIL |^java\..*(Exception|Error)' "$out/au-round-animation.txt" \
            || [[ $(grep -c '^INSTRUMENTATION_CODE:' "$out/au-round-animation.txt") != 1 ]] \
            || [[ $(grep -c '^INSTRUMENTATION_CODE: -1$' "$out/au-round-animation.txt") != 1 ]] \
            || [[ $(grep -v '^$' "$out/au-round-animation.txt" | tail -n1) != 'INSTRUMENTATION_CODE: -1' ]]; then
            au_failed=1
            # The exact failed control's own diagnostic, if actually witnessed.
            # Unlike normal animation frames this is failure-only, never required.
            if python3 -B scripts/ui/focus_failure_evidence.py check au "$out/au-round-animation.txt"; then
                adb shell run-as "$dp" cat files/au-animation-music-focus-timeout-failure.b64 </dev/null |
                    tr -d '\r\n' | python3 -B scripts/ui/focus_failure_evidence.py copy au \
                      "$out/au-round-animation.txt" "$out/au-animation-music-focus-timeout-failure.png" ||
                    echo 'owned focus diagnostic transport unavailable'
            fi
            # Preserve the last actual app-focused frame, even if black. Do not try to hide a
            # failed rendering verdict or accept an image of another window.
            for surface in music queue; do
                views=(lyrics more lyrics-seek lyrics-manual lyrics-follow sort-before sort-after more-order sort-readiness control)
                if [[ "$surface" == queue ]]; then views+=(stale-seek cover-a cover-b cover-pause-target cover-resume-target lyrics-wrap lyrics-wrap-first lyrics-wrap-static lyrics-wrap-static-first lyrics-wrap-boundary lyrics-wrap-boundary-first); fi
                for view in "${views[@]}"; do
                    for suffix in "" "-failure"; do
                        shot="au-animation-$surface-$view$suffix"
                        destination="$shot"
                        if [[ -z "$suffix" ]]; then destination="$shot-partial"; fi
                        present=$(adb shell "run-as $dp sh -c 'if [ -f files/$shot.b64 ]; then echo AU_EVIDENCE_PRESENT; fi'" </dev/null | tr -d '\r')
                        if [[ "$present" == AU_EVIDENCE_PRESENT ]]; then
                            adb shell run-as "$dp" cat "files/$shot.b64" </dev/null | tr -d '\r\n' | python3 -c 'import base64,pathlib,sys; d=base64.b64decode(sys.stdin.buffer.read(),validate=True); assert d.startswith(b"\x89PNG\r\n\x1a\n"); pathlib.Path(sys.argv[1]).write_bytes(d)' "$out/$destination.png" || echo 'failure screenshot transport unavailable'
                        fi
                    done
                done
            done
        else
            # Read only these known synthetic app-owned frames. Base64 avoids old ADB shell
            # CR/LF translation corrupting PNG bytes; no filesystem/user screenshot access.
            for surface in music queue; do
                views=(lyrics more lyrics-seek lyrics-manual lyrics-follow sort-before sort-after more-order)
                if [[ "$surface" == queue ]]; then views+=(stale-seek cover-a cover-b cover-pause-target cover-resume-target lyrics-wrap lyrics-wrap-first lyrics-wrap-static lyrics-wrap-static-first lyrics-wrap-boundary lyrics-wrap-boundary-first); fi
                for view in "${views[@]}"; do
                    shot="au-animation-$surface-$view"
                    if ! adb shell run-as "$dp" cat "files/$shot.b64" | tr -d '\r\n' | python3 -c '
import base64, pathlib, sys
b=base64.b64decode(sys.stdin.buffer.read(),validate=True)
assert b.startswith(b"\x89PNG\r\n\x1a\n\0\0\0\rIHDR") and b.endswith(b"\0\0\0\0IEND\xaeB`\x82"), "invalid PNG"
assert (int.from_bytes(b[16:20],"big"),int.from_bytes(b[20:24],"big"))==(240,240), "wrong screenshot dimensions"
pathlib.Path(sys.argv[1]).write_bytes(b)' "$out/$shot.png"; then
                        au_failed=1
                    fi
                done
            done
        fi
    fi
    # Exercise the actual deep-link + card routes backed by the new standalone service.
    # Keep raw receipts even if the instrument exits zero after a Java assertion failure.
    adb logcat -c
    queue_failed=0
    if ! adb shell am instrument -w -r -e auQueueFixture "$shape" -e expectedSdk "$api" -e fixtureBytes "$au_bytes" \
        "$tp/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest" | tr -d '\r' | tee "$out/au-queue-$shape.txt"; then
        queue_failed=1
    fi
    adb logcat -d -v brief -s 'AU-QA:D' 'ijk-proxy:D' 'AndroidRuntime:E' > "$out/au-queue-$shape-logcat.txt"
    if [[ "$shape" == square ]] && ! grep -F "PASS AUDIO-CACHE-OWNERSHIP api=$api nativeClock=true idlePin=true disablePassthrough=true releasePair=true staleSource=true prefetchLease=true noDiskPurge=true diskReleasePurge=true privateRoot=true nonregularFallback=true danglingLink=true" "$out/au-queue-$shape-logcat.txt"; then
        echo 'audio cache ownership device receipt missing'
        queue_failed=1
    fi
    budget_scale=100
    [[ "$shape" == round ]] && budget_scale=180
    if ! grep -F "PASS AUDIO-CACHE-BUDGET-UI api=$api shape=$shape scale=$budget_scale defaultAbsent=true explicit80=true stored16=true canceled=true disk=true back=true isolated=true" "$out/au-queue-$shape-logcat.txt"; then
        echo 'audio cache budget actual setting receipt missing'
        queue_failed=1
    fi
    if [[ "$shape" == square ]] && ! grep -F "PASS AUDIO-CACHE-BUDGET api=$api default80=true noImmediate=true selected16=true inactiveEvicted=true idlePin=true rangeLease=true prefetchLease=true overBudgetPin=true unknownUntouched=true replayOrigin=true nativeClock=true credentials=0" "$out/au-queue-$shape-logcat.txt"; then
        echo 'audio cache budget actual maintenance receipt missing'
        queue_failed=1
    fi
    # Keep all real compact setting frames, even on failure. A successful receipt
    # also requires each actual screenshot, not a fabricated View.draw image.
    for stage in initial 80 16 selected cancel; do
        shot="audio-budget-$shape-$stage"
        if [[ "$queue_failed" == 0 ]] || adb shell run-as "$dp" ls "files/$shot.b64" >/dev/null 2>&1; then
            if ! adb shell run-as "$dp" cat "files/$shot.b64" | tr -d '\r\n' | python3 -c '
import base64,pathlib,sys
b=base64.b64decode(sys.stdin.buffer.read(),validate=True)
assert b.startswith(b"\x89PNG\r\n\x1a\n\0\0\0\rIHDR") and b.endswith(b"\0\0\0\0IEND\xaeB`\x82")
assert (int.from_bytes(b[16:20],"big"),int.from_bytes(b[20:24],"big"))==(240,240)
pathlib.Path(sys.argv[1]).write_bytes(b)' "$out/$shot.png"; then
                queue_failed=1
            fi
        fi
    done
    marker="PASS AU-QUEUE api=$api shape=$shape deepLink=true card=true stalePageRejected=true pauseResume=true background=true completion=true credentials=0 gainBeforeStart=0:1 nativeSame=true oldSuccessRejected=true oldFailureRejected=true stalePartsRejected=true explicitRepeat=true independentModes=true coldStart=true"
    if [[ $(grep -Fxc "$marker" "$out/au-queue-$shape.txt") != 1 ]] \
        || grep -E 'INSTRUMENTATION_(FAILED|ABORTED)|^INSTRUMENTATION_STATUS_CODE: -|^INSTRUMENTATION_(STATUS|RESULT): (stack|Error|error|shortMsg)=|^FAIL |^java\..*(Exception|Error)' "$out/au-queue-$shape.txt" \
        || [[ $(grep -c '^INSTRUMENTATION_CODE:' "$out/au-queue-$shape.txt") != 1 ]] \
        || [[ $(grep -c '^INSTRUMENTATION_CODE: -1$' "$out/au-queue-$shape.txt") != 1 ]] \
        || [[ $(grep -v '^$' "$out/au-queue-$shape.txt" | tail -n1) != 'INSTRUMENTATION_CODE: -1' ]]; then
        queue_failed=1
    fi
    # Preserve actual focused frames for native input evidence, and failed target
    # screenshot(s) even when no marker was emitted. No View.draw or fabricated frame.
    for stage in pause resume repeat once; do
        shot="au-queue-$shape-$stage"
        if [[ "$queue_failed" == 0 ]] || adb shell run-as "$dp" ls "files/$shot.b64" >/dev/null 2>&1; then
            if ! adb shell run-as "$dp" cat "files/$shot.b64" | tr -d '\r\n' | python3 -c '
import base64,pathlib,sys
b=base64.b64decode(sys.stdin.buffer.read(),validate=True)
assert b.startswith(b"\x89PNG\r\n\x1a\n\0\0\0\rIHDR") and b.endswith(b"\0\0\0\0IEND\xaeB`\x82")
assert (int.from_bytes(b[16:20],"big"),int.from_bytes(b[20:24],"big"))==(240,240)
pathlib.Path(sys.argv[1]).write_bytes(b)' "$out/$shot.png"; then
                queue_failed=1
            fi
        fi
        # Optional diagnostic is the first actual all-black frame from the same fixture
        # owner, whether or not the ordinary strict two-frame gate later recovers.
        shot="au-queue-$shape-$stage-first-black"
        if queue_first_black_presence "$dp" "$shape" "$stage" "$out/au-queue-$shape-logcat.txt"; then
            if ! adb shell run-as "$dp" cat "files/$shot.b64" | tr -d '\r\n' | python3 -c '
import base64,pathlib,sys
b=base64.b64decode(sys.stdin.buffer.read(),validate=True)
assert b.startswith(b"\x89PNG\r\n\x1a\n\0\0\0\rIHDR") and b.endswith(b"\0\0\0\0IEND\xaeB`\x82")
assert (int.from_bytes(b[16:20],"big"),int.from_bytes(b[20:24],"big"))==(240,240)
pathlib.Path(sys.argv[1]).write_bytes(b)' "$out/$shot.png"; then queue_failed=1; fi
        elif [[ $? != 1 ]]; then
            echo "unverified first-black frame presence ($shape/$stage)"
            queue_failed=1
        fi
        shot="au-queue-$shape-$stage-failure"
        if [[ "$queue_failed" == 1 ]] && adb shell run-as "$dp" ls "files/$shot.b64" >/dev/null 2>&1; then
            adb shell run-as "$dp" cat "files/$shot.b64" | tr -d '\r\n' | python3 -c 'import base64,pathlib,sys; d=base64.b64decode(sys.stdin.buffer.read(),validate=True); assert d.startswith(b"\x89PNG\r\n\x1a\n"); pathlib.Path(sys.argv[1]).write_bytes(d)' "$out/$shot.png" || echo 'failure screenshot transport unavailable'
        fi
    done
    if [[ "$queue_failed" == 1 ]]; then au_failed=1; fi
    if [[ "$api" == 19 ]]; then python3 "$script/kitkat-au-guest.py" "post-$shape" "$out"; fi
    if ! grep -F "PASS AU api=$api shape=$shape " "$out/au-$shape.txt"; then
        tail -100 "$out/au-$shape-logcat.txt"
        adb pull "/data/data/$dp/files/gain-failure-$shape.png" "$out/" || true
        au_failed=1
    fi
done
test "$au_failed" -eq 0
}
if [[ "$mode" != core ]]; then run_au; fi
if [[ "$mode" == au ]]; then
    if [[ "$api" == 19 ]]; then python3 "$script/kitkat-au-guest.py" au-end "$out"; else native_geometry end; fi
    exit 0  # Terminal only for this AU guest; same workflow separately requires stock core.
fi
# Real ordinary-UGC PlayerActivity on the pre-Marshmallow native single-file path.
if [[ "$api" == 19 || "$api" == 21 ]]; then
    ffmpeg -nostdin -loglevel error -i "$priv/media/video.mp4" -i "$priv/media/audio.mp4" -map 0:v -map 1:a \
        -c copy -movflags +faststart "$priv/ugc-preview.mp4"
    # API19/21 adbd cannot allocate a raw (-T) shell; send bytes via the sync
    # protocol, not a pseudo-terminal that could translate binary payloads.
    adb push "$priv/ugc-preview.mp4" /data/local/tmp/rebili-ugc-preview-qa.mp4 >/dev/null
    adb shell "run-as $dp sh -c 'mkdir -p files && cat /data/local/tmp/rebili-ugc-preview-qa.mp4 > files/ugc-preview.mp4'"
    expected_bytes=$(wc -c < "$priv/ugc-preview.mp4")
    adb shell am instrument "${instrument_args[@]}" -e ugcMirrorFixture 1 -e expectedSdk "$api" -e fixtureBytes "$expected_bytes" \
        "$tp/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest" | tee "$out/ugc-mirror.txt"
    grep -F "PASS UGC-MIRROR api=$api " "$out/ugc-mirror.txt"
    for mode in proxy proxy-fails; do
        adb shell am instrument "${instrument_args[@]}" -e ugcMirrorFixture "$mode" -e expectedSdk "$api" -e fixtureBytes "$expected_bytes" \
            "$tp/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest" | tee "$out/native-single-file-$mode.txt"
        marker=NATIVE-PROXY
        if [[ "$mode" == proxy-fails ]]; then marker=NATIVE-PROXY-STOP; fi
        grep -F "PASS $marker api=$api " "$out/native-single-file-$mode.txt"
    done
fi
# Diagnostic separate route, not mixed into paired direct measurements. No preexisting account needed.
short_spec=("${spec[@]}")
lanes=(default old indexed indexed302 p2)
if [[ "$api" != 19 ]]; then
    # Two independent repetitions: source and IJK are recreated; the fixture requires
    # actual pixels after the last rapid-seek target, not just a native acknowledgement.
    lanes+=(p2rapid p2rapid)
fi
lanes+=(supply)
run=0
for lane in "${lanes[@]}"; do
    run=$((run + 1))
    evidence="$out/$lane.txt"
    if [[ "$lane" == p2rapid ]]; then evidence="$out/$lane-$run.txt"; fi
    # This exact file belongs only to the disposable SettingsEntryCheck fixture.
    # Never confuse a previous lane's compositor evidence with the first failure.
    adb shell "run-as $dp sh -c 'rm -f files/dash-settings-failure.png.b64; test ! -e files/dash-settings-failure.png.b64 && echo DASH_FAILURE_FRAME_RESET'" \
        | tr -d '\r' | grep -Fx DASH_FAILURE_FRAME_RESET
    if [[ $lane == supply ]]; then
        readarray -t spec < <(python3 -c 'import json,sys
x=json.load(open(sys.argv[1]))
for track in ("video","audio"):
    print(x[track]["initialization"]);print(x[track]["indexRange"])' "$out/supply-fixture.json")
    fi
    lane_failed=0
    launcher_ack=()
    if [[ "$api/$lane" == 19/default && "${CI_KITKAT_LAUNCHER_ACK:-}" == verified-fenced-core19 ]]; then
        # Only the original actual fresh/fenced default core guest. Never
        # allow the second indexed SETTINGS lane, other APIs or physical devices.
        [[ "${GITHUB_ACTIONS:-}" == true && "${RUNNER_ENVIRONMENT:-}" == github-hosted &&
           "${ANDROID_SERIAL:-}" == emulator-5556 && "${CI_EXPECTED_API:-}" == 19 ]]
        test "$(adb get-serialno | tr -d '\r')" = emulator-5556
        test "$(adb emu avd name | tr -d '\r')" = "$(printf 'dash_core19\nOK')"
        adb shell "run-as $dp sh -c 'test ! -e files/dash-settings-launcher-before.png.b64 && echo DASH_LAUNCHER_FRAME_FRESH'" |
            tr -d '\r' | grep -Fx DASH_LAUNCHER_FRAME_FRESH
        # The separate Email evidence belongs to the same one-shot guard.
        adb shell "run-as $dp sh -c 'test ! -e files/dash-settings-email-before.png.b64 && echo DASH_EMAIL_FRAME_FRESH'" |
            tr -d '\r' | grep -Fx DASH_EMAIL_FRAME_FRESH
        launcher_ack=(-e kitkatLauncherAcknowledgement hosted-fenced-core19-default)
    fi
    if ! adb shell am instrument "${instrument_args[@]}" -e indexedFixture 1 -e expectedSdk "$api" -e coreLane "$lane" -e fixtureCa "$ca" \
        -e vi "${spec[0]}" -e vx "${spec[1]}" -e ai "${spec[2]}" -e ax "${spec[3]}" "${launcher_ack[@]}" \
        "$tp/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest" | tee "$evidence"; then lane_failed=1; fi
    # Retain exact before-frame evidence on actual acknowledgement or partial
    # failure. Any missing/malformed receipt is red; no second invocation.
    if [[ "$api/$lane" == 19/default && ${#launcher_ack[@]} != 0 ]]; then
        launcher_frame="$out/default-launcher-before.png"
        if grep -Fq 'DASH_KITKAT_LAUNCHER' "$evidence"; then
            if ! timeout --foreground -k 2 10 adb shell run-as "$dp" cat files/dash-settings-launcher-before.png.b64 </dev/null |
                    tr -d '\r\n' | python3 -B "$script/kitkat_launcher_ack.py" png "$launcher_frame"; then
                lane_failed=1
            fi
        fi
        python3 -B "$script/kitkat_launcher_ack.py" verify "$evidence" "$launcher_frame" || lane_failed=1
        email_frame="$out/default-email-before.png"
        if grep -Fq 'DASH_KITKAT_EMAIL' "$evidence"; then
            if ! timeout --foreground -k 2 10 adb shell run-as "$dp" cat files/dash-settings-email-before.png.b64 </dev/null |
                    tr -d '\r\n' | python3 -B "$script/kitkat_launcher_ack.py" png "$email_frame"; then
                lane_failed=1
            fi
        fi
        python3 -B "$script/kitkat_email_ack.py" "$evidence" "$email_frame" || lane_failed=1
    elif grep -Eq 'DASH_KITKAT_(LAUNCHER|EMAIL)' "$evidence"; then
        lane_failed=1
    fi
    if ! grep -F "PASS DASH-PIXELS lane=$lane api=$api " "$evidence"; then lane_failed=1; fi
    if grep -Eq '^FAIL:|INSTRUMENTATION_(FAILED|ABORTED)|^INSTRUMENTATION_STATUS_CODE: -' "$evidence"; then lane_failed=1; fi
    if [[ $lane == supply ]]; then
        python3 "$script/supply.py" "$out" || lane_failed=1
    fi
    if [[ "$lane_failed" != 0 ]]; then
        # The original failing assertion is already retained. This raw PNG was
        # captured before the Activity finished, never generated by the host.
        if [[ $(grep -Fc 'DASH_SETTINGS_FAILURE_FRAME saved=true ' "$evidence" || true) == 1 ]]; then
            if ! adb shell run-as "$dp" cat files/dash-settings-failure.png.b64 </dev/null | tr -d '\r\n' | python3 -B -c '
import base64,pathlib,struct,sys,zlib
b=base64.b64decode(sys.stdin.buffer.read(),validate=True)
assert b.startswith(b"\x89PNG\r\n\x1a\n\0\0\0\rIHDR") and b.endswith(b"\0\0\0\0IEND\xaeB`\x82"), "invalid failure PNG"
w,h=struct.unpack(">II",b[16:24]);assert w>0 and h>0
if sys.argv[2]=="19": assert (w,h)==(320,640),"wrong KitKat core failure viewport"
else:
    import re
    m=re.search(r"^Physical size: ([0-9]+)x([0-9]+)$",pathlib.Path(sys.argv[3]).read_text(),re.M)
    assert m and (w,h)==(int(m[1]),int(m[2])),"wrong native core failure viewport"
# Verify every transported chunk CRC and required image data before writing.
offset=8;image=False;ended=False
while offset<len(b):
    assert offset+12<=len(b),"truncated PNG chunk"
    size=struct.unpack(">I",b[offset:offset+4])[0];tag=b[offset+4:offset+8];end=offset+8+size
    assert end+4<=len(b) and zlib.crc32(b[offset+4:end])==struct.unpack(">I",b[end:end+4])[0],"corrupt PNG chunk"
    if offset==8: assert tag==b"IHDR" and size==13
    elif tag==b"IHDR": raise ValueError("repeated PNG header")
    elif tag==b"IDAT": image|=size>0
    elif tag==b"IEND":
        assert size==0 and end+4==len(b);ended=True
    offset=end+4
assert image and ended,"missing PNG image data/end"
pathlib.Path(sys.argv[1]).write_bytes(b)' "$out/$lane-settings-failure.png" "$api" "$out/native-geometry-boot.txt"; then
                printf '%s\n' 'DASH settings failure screenshot export unavailable' >&2
            fi
        fi
        if [[ "$api" == 19 ]]; then
            # Scope is identical to existing KitKat acore checks; after instrumentation exit.
            # This is NOT a core-end proof and never turns any failed lane green.
            python3 "$script/kitkat-au-guest.py" core-failure "$out" || printf '%s\n' 'Scoped KitKat failure observation unavailable' >&2
        fi
        exit 1
    fi
done

# Reuse the already-running isolated AVD on each SDK rather than starting three more.
ffmpeg -nostdin -loglevel error -f lavfi -i testsrc2=size=240x180:rate=12 -f lavfi -i sine=frequency=440 \
    -t 10 -c:v libx264 -preset ultrafast -crf 31 -pix_fmt yuv420p -c:a aac -b:a 32k -movflags +faststart "$priv/short.mp4"
adb push "$priv/short.mp4" /data/local/tmp/short-offline-clip.mp4 >/dev/null
adb shell "run-as $dp sh -c 'mkdir -p files && cat /data/local/tmp/short-offline-clip.mp4 > files/player-battery-audio-fixture.mp4'"
modes=(relay-refresh)
if [[ "$api" == 19 || "$api" == 21 ]]; then modes=(transport native-soft); fi
for mode in "${modes[@]}"; do
    timeout --foreground 100 adb shell am instrument "${instrument_args[@]}" -e shortTransport "$mode" -e expectedSdk "$api" \
        "$tp/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest" | tee "$out/short-$mode.txt"
    grep -F "PASS SHORT-TRANSPORT api=$api pixels+clock credentials=0 mode=$mode" "$out/short-$mode.txt"
done
midplay_failed=0
midplay_lanes=(midplay midplay-indexed)
if [[ "$api" != 19 ]]; then midplay_lanes+=(midplay-tail-off midplay-tail-on); fi
for lane in "${midplay_lanes[@]}"; do
    evidence="$out/$lane.txt"
    if ! timeout --foreground 75 adb shell am instrument "${instrument_args[@]}" -e indexedFixture 1 -e expectedSdk "$api" -e coreLane "$lane" -e fixtureCa "$ca" \
        -e vi "${short_spec[0]}" -e vx "${short_spec[1]}" -e ai "${short_spec[2]}" -e ax "${short_spec[3]}" \
        "$tp/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest" | tee "$evidence"; then midplay_failed=1; fi
    if ! grep -F "PASS DASH-MIDPLAY api=$api " "$evidence"; then midplay_failed=1; fi
    case "$lane" in
        midplay-tail-off) grep -F "PASS DASH-MIDPLAY api=$api tail=off replay=true crossed=" "$evidence" || midplay_failed=1 ;;
        midplay-tail-on) grep -E "PASS DASH-MIDPLAY api=$api indexed=true replay=true samePlayer=true sameProxy=true .* tail=on prefix=1024 served=3" "$evidence" || midplay_failed=1 ;;
    esac
    if grep -Eq '^FAIL:|INSTRUMENTATION_(FAILED|ABORTED)|^INSTRUMENTATION_STATUS_CODE: -' "$evidence"; then midplay_failed=1; fi
done
test "$midplay_failed" = 0
# One startup seek before the internal short reference, natural playback across
# it, then an explicit second seek and native completion at the true end.
# Separate lanes so the parallel path is witnessed before the interactive seek.
readarray -t short_ref_spec < <(python3 -c 'import json,sys
x=json.load(open(sys.argv[1]))
for track in ("video","audio"):
    print(x[track]["initialization"]);print(x[track]["indexRange"])' "$out/short-reference-fixture.json")
short_ref_lanes=(short-ref-off)
if [[ "$api" != 19 ]]; then short_ref_lanes+=(short-ref-on); fi
for lane in "${short_ref_lanes[@]}"; do
    evidence="$out/$lane.txt"
    timeout --foreground -k 5s 100s adb shell am instrument "${instrument_args[@]}" -e indexedFixture 1 -e expectedSdk "$api" -e coreLane "$lane" -e fixtureCa "$ca" \
        -e vi "${short_ref_spec[0]}" -e vx "${short_ref_spec[1]}" -e ai "${short_ref_spec[2]}" -e ax "${short_ref_spec[3]}" \
        "$tp/com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest" | tee "$evidence"
    python3 -B "$script/short_reference_fixture.py" verify "$out" "$api" "$lane" > "$out/$lane-origin.json"
done
if [[ "$api" == 19 ]]; then python3 "$script/kitkat-au-guest.py" core-end "$out"; else native_geometry end; fi
