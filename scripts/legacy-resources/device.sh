#!/usr/bin/env bash
# GitHub-hosted, fresh x86 AVD only; never run against a maintainer's watch or phone.
set -Eeuo pipefail
[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted ]]
case ${API:?} in
  19) image=default; profile='Nexus One'; ram=512 ;;
  # API 21 stopped answering even run-as reads during the second account
  # profile at 768 MiB. Keep the same image, display, suites and deadlines.
  21) image=default; profile='Nexus One'; ram=1536 ;;
  28) image=android-wear; profile=wearos_square; ram=1536 ;;
  *) exit 2 ;;
esac
mkdir legacy-evidence
current_suite=none
last_suite=none
qookie_transfer_started=0
# Fixed phase identifiers only; record before the command and leave normal failures intact.
phase() { legacy_phase=$1; if [[ -n ${CI_PHASE_FILE:-} ]]; then printf '%s\n' "$1" >"$CI_PHASE_FILE"; fi; }
phase pair-identity
trap 'printf "Failed at line %s (API %s)\n" "$LINENO" "$API" >legacy-evidence/failure.txt' ERR
python3 -B scripts/legacy-resources/evidence.py verify pair legacy-evidence/handoff.json
# Rebind the exact validated producer APK to a real Dalvik primary class_def.
python3 -B scripts/legacy-resources/hiwear_primary_dex.py pair/app-debug-androidTest.apk |
    tee legacy-evidence/hiwear-primary-dex.json
cp pair/subject.json legacy-evidence/
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
phase host-setup
export ANDROID_AVD_HOME="$RUNNER_TEMP/legacy-resource-avd"
mkdir "$ANDROID_AVD_HOME"
# No global policy changes: udev grants this disposable hosted runner KVM access.
echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-legacy-resource-kvm.rules
sudo udevadm control --reload-rules
sudo udevadm trigger --name-match=kvm
pkg="system-images;android-$API;$image;x86"
phase sdk-image
sdkmanager --install emulator "$pkg"
phase avd-setup
avdmanager create avd -n legacy-resources -k "$pkg" -d "$profile" <<<no
args=()
if [[ $API == 19 ]]; then
    config="$ANDROID_AVD_HOME/legacy-resources.avd/config.ini"
    sed -Ei '/^(hw\.lcd\.(width|height|density)|skin\.(name|path))[[:space:]]*=/d' "$config"
    printf '%s\n' 'hw.lcd.width=240' 'hw.lcd.height=240' 'hw.lcd.density=160' 'skin.name=240x240' 'skin.path=_no_skin' >>"$config"
    args=(-skin 240x240 -dpi-device 160)
fi
# API19/21 default (Nexus One) images actually booted with Environment state
# removed even though both app permissions were granted. Provision only the
# fresh hosted AVD's disposable card, not the app's backup path or permissions.
if (( API == 19 || API == 21 )); then
    config="$ANDROID_AVD_HOME/legacy-resources.avd/config.ini"
    sed -Ei '/^hw\.sdCard[[:space:]]*=/d' "$config"
    printf '%s\n' 'hw.sdCard=yes' >>"$config"
    sd_image="$ANDROID_AVD_HOME/legacy-fixture-sdcard.img"
    [[ ! -e $sd_image ]]
    mksdcard 128M "$sd_image"
    [[ -s $sd_image ]]
    args+=(-sdcard "$sd_image")
fi
export ANDROID_SERIAL=emulator-5554
phase boot
adb start-server
emulator -avd legacy-resources -port 5554 -memory "$ram" -cores 2 -no-window -noaudio -no-boot-anim \
    -no-snapshot -gpu swiftshader_indirect -camera-back none -camera-front none "${args[@]}" >"$RUNNER_TEMP/legacy-emulator.log" 2>&1 &
pid=$!
# Base64 keeps the old ADB shell's CR/LF conversion away from the PNG bytes.
# Use the debuggable synthetic APK's own storage, not an external volume.
copy_menu_shot() {
    local shot=$1 directory=${2:-menu-glyphs}
    # Lollipop's old shell uses a PTY. Read the original menu payload via
    # the non-PTY exec service once. Never pad, retry or re-capture a frame.
    local transport=shell
    if [[ ${API:-} == 21 && $directory == menu-glyphs ]]; then transport=exec-out; fi
    timeout 12 adb "$transport" run-as "$app" cat "files/$directory/$shot.b64" </dev/null \
        | tr -d '\r\n' | python3 -B scripts/legacy-resources/evidence.py screenshot "legacy-evidence/$shot"
}
# Old ADB can return zero for a remote error. Only an explicit file-test witness
# from the same fixed, private fixture directory permits optional failure copying.
has_menu_shot() {
    local shot=$1 directory=$2 path listing
    path="files/$directory/$shot.b64"
    listing=$(timeout 5 adb shell "run-as '$app' sh -c 'if [ -f \"$path\" ]; then echo LEGACY_EVIDENCE_PRESENT; fi'" </dev/null 2>/dev/null | tr -d '\r') &&
        [[ "$listing" == LEGACY_EVIDENCE_PRESENT ]]
}
# On a failed Stage2 run preserve only the fixed synthetic fixture files that actually
# exist. This does not produce any success receipt or replace the original runner status.
copy_hiwear_failure() {
    mkdir -p legacy-evidence/hiwear-account-diagnostics
    local shape scale variant shot diag tmp suffix stem
    for scale in 100 180; do
        for shape in square round; do
            stem="hiwear-account-$shape-$scale"
            diag="$stem-diagnostics.txt"
            tmp="legacy-evidence/hiwear-account-diagnostics/$diag.tmp"
            if timeout 12 adb shell run-as "$app" cat "files/hiwear-account/$diag" </dev/null 2>/dev/null >"$tmp" &&
                python3 -B scripts/ui/hiwear_failure_summary.py account "$tmp" "$shape-$scale" >&2; then
                # The helper preserves only complete, uniquely tagged envelopes
                # and emits fixed phase/exception categories, never raw text.
                mv "$tmp" "legacy-evidence/hiwear-account-diagnostics/$diag"
            else
                rm -f "$tmp"
            fi
            for variant in first-failure remember trust remember-on provider challenge trust-on history-file history; do
                for suffix in -first ""; do
                    [[ $variant != first-failure || -z $suffix ]] || continue
                    shot="$stem-$variant$suffix.png"
                    if [[ ! -s "legacy-evidence/$shot" ]] && has_menu_shot "$shot" hiwear-account; then
                        copy_menu_shot "$shot" hiwear-account || printf 'HiWear partial diagnostic unavailable: %s\n' "$shot" >&2
                    fi
                done
            done
        done
    done
}
copy_hiwear_marker_failure() {
    local scale shape stage stem tmp
    for scale in 100 180; do
        for shape in square round; do
            stem="hiwear-$shape-$scale"
            tmp="legacy-evidence/$stem-back-diagnostics.txt.tmp"
            if timeout 12 adb shell run-as "$app" cat "files/hiwear-manual/$stem-back-diagnostics.txt" </dev/null 2>/dev/null | tr -d '\r' >"$tmp" &&
                grep -Fxq "HIWEAR_BACK_DIAGNOSTIC_ONLY schema=1 tag=$shape-$scale" "$tmp" &&
                [[ $(wc -c <"$tmp") -le 65536 ]]; then
                mv "$tmp" "legacy-evidence/$stem-back-diagnostics.txt"
            else
                rm -f "$tmp"
            fi
            for stage in loaded bottom; do
                stem="hiwear-$shape-$scale-$stage"
                tmp="legacy-evidence/$stem-marker-diagnostics.txt.tmp"
                if timeout 12 adb shell run-as "$app" cat "files/hiwear-manual/$stem-marker-diagnostics.txt" </dev/null 2>/dev/null | tr -d '\r' >"$tmp" &&
                    grep -Fxq "HIWEAR_MARKER_DIAGNOSTIC_ONLY schema=1 tag=$shape-$scale stage=$stage" "$tmp" &&
                    [[ $(wc -c <"$tmp") -le 16384 ]]; then
                    mv "$tmp" "legacy-evidence/$stem-marker-diagnostics.txt"
                    if has_menu_shot "$stem-first-failure.png" hiwear-manual; then
                        copy_menu_shot "$stem-first-failure.png" hiwear-manual ||
                            printf 'HiWear marker failure PNG unavailable: %s\n' "$stem" >&2
                    fi
                else
                    rm -f "$tmp"
                fi
            done
        done
    done
}
# Actual API28 test-only key refresh diagnostics use the same private test-app directory.
# Keep raw bytes as text; absence, remote stderr/false zero or unexpected content
# cannot be a successful diagnostic. Failure cleanup may copy a partial trace.
copy_ime_refresh_trace() {
    local tier=$1 mode=$2 file tmp
    [[ $API == 28 && $tier =~ ^(detail|comment|general)$ && $mode =~ ^(done|cancel)$ ]] || return 2
    [[ $mode == done || $tier == detail ]] || return 2
    file="rotary-legacy-$tier-ime-refresh-$mode.txt"
    tmp="legacy-evidence/$file.tmp"
    if ! timeout 12 adb shell run-as "$app" cat "files/rotary-sensitivity/$file" </dev/null 2>/dev/null | tr -d '\r' >"$tmp"; then
        rm -f "$tmp"; return 1
    fi
    if ! grep -Fxq "ROTARY_IME_REFRESH schema=1 fixture=$app.test tier=$tier mode=$mode" "$tmp" \
            || [[ $(wc -c < "$tmp") -gt 16384 ]]; then
        rm -f "$tmp"; return 1
    fi
    mv "$tmp" "legacy-evidence/$file"
}

# Names are fixed test-owned output paths. Keep the original status on failure.
qookie_shots() {
    for width in 240 320; do
        for dpi in 160 288; do
            stem="qookie-${width}x240-${dpi}"
            for suffix in hud-135 hud-148 hud-150 wheel-102-off wheel-102-on wheel-113-off wheel-113-on wheel-113-rotated-on fan-102-off fan-102-on fan-113-off fan-113-on fan-113-rotated-on; do
                printf '%s\n' "$stem-$suffix.png"
            done
        done
    done
    for radius in 135 148 150; do
        printf 'qookie-window-240x240-288-hud-%s.png\n' "$radius"
        for percent in 0 25 75 100; do
            printf 'qookie-window-240x240-288-hud-%s-seek-%s.png\n' "$radius" "$percent"
        done
    done
    for style in wheel fan; do printf 'qookie-240x240-288-%s-113-default-10-on.png\n' "$style"; done
}
cleanup() {
    rc=$?
    trap - EXIT
    # Before the first APK, no app-owned diagnostic is available. Preserve the
    # original failed boot probe and bounded, fixed host-log hints before kill.
    # Never upload the raw emulator log (paths/proxy text may be sensitive).
    if (( rc != 0 )) && [[ ${legacy_phase:-} == boot && -z ${app:-} ]]; then
        local boot_tmp=legacy-evidence/.boot-diagnostic.tmp
        if timeout --kill-after=1 5 python3 -B scripts/legacy-resources/boot_diag.py \
            "$RUNNER_TEMP/legacy-emulator.log" "${boot_reason:-UNVERIFIED}" \
            "$(( SECONDS - ${start:-SECONDS} ))" "${boot_probe_status[*]-}" \
            >"$boot_tmp" && mv -- "$boot_tmp" legacy-evidence/boot-diagnostic.json; then
            :
        else
            rm -f -- "$boot_tmp" || :
            printf '%s\n' 'LEGACY_BOOT_DIAGNOSTIC_UNAVAILABLE; original failure retained' >&2
        fi
    fi
    # Only optional diagnostics share this hard wall-clock budget; the actual
    # suites, their mandatory receipts and restoration stay in the parent.
    collect_optional() {
        # The outer timeout owns our process group. Inner timeouts must not
        # create separate groups that survive the common deadline.
        timeout() { command timeout --foreground "$@"; }
    # Only the failed new automatic profile's fixed private files, before
    # unrelated optional groups spend the common hard diagnostic budget.
    if (( rc != 0 )) && [[ -n ${app:-} && ${hiwear_auto_pending:-} =~ ^(square|round)$ ]]; then
        printf 'start %s\n' hiwear-auto >>legacy-evidence/optional-track.txt
        for stem in menu-title menu-touch-first menu-touch menu-after recommend-title recommend-touch-first recommend-touch recommend-after run-failure; do
            shot="hiwear-auto-$hiwear_auto_pending-180-$stem.png"
            if [[ ! -s "legacy-evidence/$shot" ]] && has_menu_shot "$shot" hiwear-auto; then
                copy_menu_shot "$shot" hiwear-auto || :
            fi
        done
        # Red-only, after the existing original screenshots. Never issue a second capture.
        if [[ ${API:-} == 21 ]]; then
            timeout 5 adb exec-out run-as "$app" cat "files/hiwear-auto/hiwear-auto-$hiwear_auto_pending-180-rejected.bin" </dev/null 2>/dev/null |
                python3 -B scripts/legacy-resources/rejected_title.py "$hiwear_auto_pending" || :
        fi
        printf 'end %s\n' hiwear-auto >>legacy-evidence/optional-track.txt
    fi
    if (( rc != 0 )) && [[ -n ${app:-} && ${hiwear_manual_started:-0} == 1 ]]; then
        printf 'start %s\n' hiwear-manual >>legacy-evidence/optional-track.txt
        copy_hiwear_marker_failure || printf 'HiWear marker diagnostics incomplete\\n' >&2
        printf 'end %s\n' hiwear-manual >>legacy-evidence/optional-track.txt
    fi
    if (( rc != 0 )) && [[ -n ${app:-} && ${hiwear_account_started:-0} == 1 ]]; then
        printf 'start %s\n' hiwear-account >>legacy-evidence/optional-track.txt
        copy_hiwear_failure || printf 'HiWear diagnostic copy incomplete\n' >&2
        # Existing exporter errors only; do not save raw log payload/paths. The
        # synthetic failure's rc and all required receipts remain unchanged.
        timeout 20 adb shell "logcat -d -v brief 'SettingsBackupUtil>exportToFile:E' 'System.out:I' '*:S'" |
            python3 -B scripts/legacy-resources/hiwear_backup_diag.py > legacy-evidence/hiwear-backup-error-category.txt || :
        timeout 20 adb shell "logcat -d -v brief 'HIWEAR-SINK:I' 'ActivityManager:E' '*:S'" |
            python3 -B scripts/legacy-resources/hiwear_sink_diag.py > legacy-evidence/hiwear-sink-diagnostics.txt || :
        printf 'end %s\n' hiwear-account >>legacy-evidence/optional-track.txt
    fi
    # Diagnostic only after the original API19 instrumented HUD failure, before
    # disposing this exact guest. No raw log/window output, replay, or result change.
    if (( rc != 0 )) && [[ $API == 19 && -n ${app:-} ]]; then
        printf 'start %s\n' qookie-focus >>legacy-evidence/optional-track.txt
        python3 -B scripts/legacy-resources/qookie-focus-diagnostic.py ||
            printf 'Qookie focus diagnostic unavailable.\n' >&2
        printf 'end %s\n' qookie-focus >>legacy-evidence/optional-track.txt
    fi
    if (( rc != 0 )) && [[ -n ${app:-} ]]; then
        printf 'start %s\n' qookie-frames >>legacy-evidence/optional-track.txt
        if [[ $API == 19 && ${qookie_transfer_started:-0} == 1 ]]; then
            # Preserve the original bounded transfer receipt/failed bytes. Never
            # replace an attempted mandatory API19 Qookie frame via the optional path.
            printf 'Qookie source-bound evidence preserved; no diagnostic re-copy\n' >&2
        else
            while IFS= read -r -u 3 shot; do
                if has_menu_shot "$shot" qookie-geometry; then
                    copy_menu_shot "$shot" qookie-geometry || printf 'Qookie diagnostic image could not be copied: %s\n' "$shot" >&2
                fi
            done 3< <(qookie_shots; printf 'qookie-attach-failure.png\n')
        fi
        printf 'end %s\n' qookie-frames >>legacy-evidence/optional-track.txt
    fi
    if (( rc != 0 )) && [[ -n ${app:-} ]]; then
        printf 'start %s\n' sort >>legacy-evidence/optional-track.txt
        for scale in 100 180; do
            for target in audio music; do
                for stage in entry before after recreated readiness-failure; do
                    local shot="player-more-${target}-${scale}-${stage}.png"
                    if has_menu_shot "$shot" player-more-sort && [[ ! -s "legacy-evidence/$shot" ]]; then
                        copy_menu_shot "$shot" player-more-sort || printf 'Sort diagnostic image could not be copied: %s\n' "$shot" >&2
                    fi
                done
            done
        done
        printf 'end %s\n' sort >>legacy-evidence/optional-track.txt
    fi
    # Optional diagnostic only: the test writes this on a clean emulator only when
    # the active window belongs to the synthetic app. Never hide the original exit.
    if (( rc != 0 )) && [[ -n ${app:-} ]]; then
        printf 'start %s\n' menu >>legacy-evidence/optional-track.txt
        local shot="menu-media-readiness-failure.png"
        if has_menu_shot "$shot" menu-glyphs; then
            if ! copy_menu_shot "$shot"; then
                printf 'Readiness screenshot could not be copied.\n' >&2
            fi
        fi
        printf 'end %s\n' menu >>legacy-evidence/optional-track.txt
    fi
    if (( rc != 0 )) && [[ -n ${app:-} ]]; then
        printf 'start %s\n' codename >>legacy-evidence/optional-track.txt
        for phase in 100 180; do
            local diagnostic="codename-$phase-readiness-failure.png"
            if has_menu_shot "$diagnostic" settings-acceptance; then
                copy_menu_shot "$diagnostic" settings-acceptance ||
                    printf 'Codename diagnostic image could not be copied: %s\n' "$diagnostic" >&2
            fi
        done
        printf 'end %s\n' codename >>legacy-evidence/optional-track.txt
    fi
    if (( rc != 0 )) && [[ -n ${app:-} && -n ${watch_prefix:-} ]]; then
        for stage in opened crown option0 option1 option2 option3 cancel confirm cancelled failed success malformed reread http-failed missing-failed null-failed deferred repeated failure; do
            for suffix in "-first" ""; do
                local shot="$watch_prefix-$stage$suffix.png"
                if [[ ! -s "legacy-evidence/$shot" ]] && has_menu_shot "$shot" watch-later-menu; then
                    copy_menu_shot "$shot" watch-later-menu ||
                        printf 'Watch Later diagnostic PNG could not be copied: %s\n' "$shot" >&2
                fi
            done
        done
    fi
    if (( rc != 0 )) && [[ -n ${app:-} ]]; then
        printf 'start %s\n' rotary >>legacy-evidence/optional-track.txt
        for tier in detail comment general; do
            for suffix in '' -label -reopened -unreachable -label-unreachable -reopened-unreachable -ime-done -ime-cancel -ime-unavailable -cancel-editor -cancel-editor-unreachable; do
                local rotary="rotary-legacy-$tier$suffix.png"
                if has_menu_shot "$rotary" rotary-sensitivity; then
                    copy_menu_shot "$rotary" rotary-sensitivity || printf 'Rotary diagnostic could not be copied: %s\n' "$rotary" >&2
                fi
            done
        done
        printf 'end %s\n' rotary >>legacy-evidence/optional-track.txt
    fi
    if (( rc != 0 )) && [[ $API == 28 && -n ${app:-} ]]; then
        printf 'start %s\n' ime-trace >>legacy-evidence/optional-track.txt
        local trace_spec
        for trace_spec in detail:cancel detail:done comment:done general:done; do
            local trace_tier=${trace_spec%:*} trace_mode=${trace_spec#*:}
            local trace_file="rotary-legacy-$trace_tier-ime-refresh-$trace_mode.txt"
            if [[ ! -s "legacy-evidence/$trace_file" ]]; then
                copy_ime_refresh_trace "$trace_tier" "$trace_mode" || :
            fi
        done
        printf 'end %s\n' ime-trace >>legacy-evidence/optional-track.txt
    fi
    }
    if (( rc != 0 )) && [[ -n ${app:-} ]]; then
        # Record evidence of the original failure *before* any optional ADB call.
        printf 'LEGACY_FIRST_FAILURE api=%s phase=%s current=%s last_verified=%s rc=%s\n' \
            "$API" "${legacy_phase:-unknown}" "${current_suite:-none}" "${last_suite:-none}" "$rc" \
            | tee legacy-evidence/first-failure-stage.txt >&2 || :
        if [[ ${current_suite:-} =~ ^hiwear-manual-(100|180)$ ]]; then
            python3 -B scripts/legacy-resources/hiwear_boundary.py "legacy-evidence/$current_suite.txt" || :
        fi
        : >legacy-evidence/optional-track.txt || :
        export API app rc hiwear_manual_started hiwear_account_started hiwear_auto_pending qookie_transfer_started
        export -f collect_optional has_menu_shot copy_menu_shot copy_hiwear_failure \
            copy_hiwear_marker_failure qookie_shots copy_ime_refresh_trace
        optional_rc=0
        timeout --kill-after=2 50 bash -c 'set -uo pipefail; collect_optional' || optional_rc=$?
        # Finish means the family's probes returned, not that every optional file existed.
        for family in hiwear-auto hiwear-manual hiwear-account qookie-focus qookie-frames sort menu codename rotary ime-trace; do
            case "$family" in
                hiwear-auto) [[ ${hiwear_auto_pending:-} =~ ^(square|round)$ ]] || continue ;;
                hiwear-manual) [[ ${hiwear_manual_started:-0} == 1 ]] || continue ;;
                hiwear-account) [[ ${hiwear_account_started:-0} == 1 ]] || continue ;;
                qookie-focus) [[ $API == 19 ]] || continue ;;
                ime-trace) [[ $API == 28 ]] || continue ;;
            esac
            if ! grep -Fxq "end $family" legacy-evidence/optional-track.txt; then
                printf 'OPTIONAL_NOT_COLLECTED_OR_INCOMPLETE family=%s collector_rc=%s\n' "$family" "$optional_rc" \
                    | tee -a legacy-evidence/optional-status.txt >&2 || :
            fi
        done
    fi

    if (( wear_ime_pending )); then
        # Keep the first suite failure even if restoring the disposable IME fails.
        if ! python3 -B scripts/legacy-resources/wear_ime.py restore legacy-evidence/wear-ime-route.json; then
            printf "Disposable IME restore failed\n" >&2
            (( rc != 0 )) || rc=1
        fi
    fi
    kill -TERM "$pid" 2>/dev/null || :
    for _ in {1..10}; do kill -0 "$pid" 2>/dev/null || break; sleep 0.2; done
    kill -KILL "$pid" 2>/dev/null || :
    wait "$pid" 2>/dev/null || :
    exit "$rc"
}
wear_ime_pending=0
trap cleanup EXIT
start=$SECONDS
boot_reason=UNVERIFIED
boot_probe_status=()
until timeout 8 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' | grep -Fxq 1; do
    # Capture the exact original probe statuses before evaluating either gate.
    boot_probe_status=("${PIPESTATUS[@]}")
    if ! kill -0 "$pid"; then
        boot_reason=PID_CHECK_FAILED
        false
    fi
    if (( SECONDS - start >= 540 )); then
        boot_reason=BOOT_DEADLINE
        false
    fi
    sleep 3
done
boot_probe_status=(0 0 0)
boot_reason=IDENTITY_UNVERIFIED
[[ $(adb get-serialno) == "$ANDROID_SERIAL" && $(adb shell getprop ro.build.version.sdk | tr -d '\r') == "$API" ]]
# Fails closed before either APK is installed; checks QEMU, empty target and both IP families.
phase isolation
bash scripts/ci-isolate-emulator.sh | tee legacy-evidence/isolation.txt
grep -Fx "Verified clean offline emulator ($ANDROID_SERIAL); loopback fixture port: 0" legacy-evidence/isolation.txt
phase guest-setup
# BEGIN HIWEAR DISPOSABLE STORAGE PREFLIGHT
if (( API == 19 || API == 21 )); then
    bash scripts/legacy-resources/disposable_sd.sh
fi
# END HIWEAR DISPOSABLE STORAGE PREFLIGHT
for key in window_animation_scale transition_animation_scale animator_duration_scale; do adb shell settings put global "$key" 0; done
adb shell svc power stayon true
adb shell settings put system screen_off_timeout 1800000
if (( API >= 21 )); then adb shell wm density 160; fi
if [[ $API == 28 ]]; then
    adb shell settings put secure doze_always_on 0
    adb shell settings put system ambient_enabled 0
    adb shell wm dismiss-keyguard
fi
adb shell input keyevent 82
app=com.RobinNotBad.BiliClient.re.test
runner="$app.test/com.RobinNotBad.BiliClient.ui.KitkatWatchUiDeviceTest"
phase apk-install
for apk in app-debug.apk app-debug-androidTest.apk; do adb install -t "pair/$apk" | tr -d '\r' | grep -Fx Success; done
adb shell pm list instrumentation | tr -d '\r' | grep -Fx "instrumentation:$runner (target=$app)"
run_suite() {
    local suite=$1 scale=$2 out="legacy-evidence/$1-$2.txt"
    # The suite and scale are fixed host inputs, not guest/exception text.
    printf "Legacy device API=%s suite=%s scale=%s\n" "$API" "$suite" "$scale"
    current_suite="$suite-$scale"
    printf 'LEGACY_SUITE_BEGIN %s\n' "$current_suite"
    if (( API == 28 )); then
        # Match the proven settings runner; never send MENU to the foreground Wear shell.
        adb shell input keyevent 224
        adb shell wm dismiss-keyguard
        adb shell am force-stop "$app"
    else
        adb shell am force-stop "$app"
        if (( API >= 21 )); then adb shell input keyevent 224; fi
        adb shell input keyevent 82
    fi
    local budget=${3:-130}
    if [[ $suite == hiwear-manual ]]; then budget=360; fi
    if [[ $suite == watch-later-* ]]; then budget=180; fi
    # The rotary suite now independently verifies nine genuine screenshot pairs
    # (label/editor per tier and three reopened values). Preserve all other budgets.
    if [[ $suite == rotary-sensitivity ]]; then budget=260; fi
    # Preserve the last observed phase even if the guest stops answering adb.
    # Only fixed test stage names may leave logcat. No raw account data.
    local observer=
    if [[ $API == 21 && $suite == hiwear-account ]]; then
        timeout -k 2 "$budget" bash -c '
            adb logcat -T 1 -v raw -s HiWearPhase:I "*:S" |
            tr -d "\r" | grep --line-buffered -Ex "phase=[a-z0-9-]{1,48}" |
            head -n 256' >"legacy-evidence/$suite-$scale-phases.txt" &
        observer=$!
    fi
    if [[ $suite == legacy-resources ]]; then
        # One actual runner execution feeds both required evidence gates.
        # API19 Qookie requires the original uploaded transcript verbatim;
        # API21/28 retain the existing normalized legacy result. The additional
        # unmodified copy is private to the storage verifier, not uploaded.
        if [[ $API == 19 ]]; then
            timeout -k 5 "$budget" adb shell am instrument -w -r -e suite "$suite" -e scale "$scale" "$runner" \
                | tee "$RUNNER_TEMP/legacy-storage-image-clear.raw" >"$out"
        else
            timeout -k 5 "$budget" adb shell am instrument -w -r -e suite "$suite" -e scale "$scale" "$runner" \
                | tee "$RUNNER_TEMP/legacy-storage-image-clear.raw" | tr -d '\r' >"$out"
        fi
    elif [[ $suite == hiwear-auto-square || $suite == hiwear-auto-round || $suite == image-budget-* || ( $API == 21 && $suite == menu-glyphs ) ]]; then
        # Preserve the new mandatory evidence verbatim: deleting embedded CR
        # could turn a malformed field into an apparently valid receipt.
        timeout -k 5 "$budget" adb shell am instrument -w -r -e suite "$suite" -e scale "$scale" "$runner" >"$out"
    else
        timeout -k 5 "$budget" adb shell am instrument -w -r -e suite "$suite" -e scale "$scale" "$runner" | tr -d '\r' >"$out"
    fi
    if [[ -n $observer ]]; then
        kill "$observer" 2>/dev/null || :
        wait "$observer" 2>/dev/null || :
    fi
    if [[ $API == 21 && $suite == hiwear-manual && $scale == 100 ]]; then
        # Numeric-only sidecar from this clean guest. Never interpreted as a test result.
        timeout 5 adb shell run-as "$app" cat files/hiwear-manual/bottom-square-100.txt </dev/null 2>/dev/null \
            | tr -d '\r' | grep -Ex 'child=[0-9]+,[0-9]+ range=[0-9]+ y=-?[0-9]+ forward=(true|false) identity=(true|false) viewport=(-?[0-9]+ ){4}ink=(-?[0-9]+ ){4}drags=(-?[0-9]+,-?[0-9]+;){1,97}' \
            | tee legacy-evidence/bottom-square-100.txt || printf 'Bottom geometry unavailable.\n'
    fi
    local proof_rc=0
    python3 -B scripts/legacy-resources/evidence.py result "$out" "$API" "$suite" "$scale" || proof_rc=$?
    # Only the synthetic API21 AVD, after the original evidence gate failed.
    # Filter in memory. Neither raw guest logs nor native addresses are exported.
    if (( proof_rc != 0 )) && [[ $API == 21 && $suite =~ ^hiwear-auto-(square|round)$ ]]; then
        python3 -B scripts/legacy-resources/hiwear_native.py "$out" "$suite" || :
        # Bare Process crashed has no native longMsg; retain only owned, bounded
        # phase/crash categories from the same original isolated guest.
        python3 -B scripts/legacy-resources/hiwear_process_crash.py "$out" "$suite" "$pid" || :
    fi
    if (( proof_rc != 0 )) && [[ $suite != hiwear-auto-square && $suite != hiwear-auto-round ]]; then
        # Print only fixed test filenames and numeric locations, never guest
        # payloads or exception text. These are hints, not runner evidence.
        # The automatic suite already uses an envelope-bound red-only
        # diagnostic in evidence.py; never fall back to substring matching.
        grep -Eo '(WatchLaterMenuContract|QookieGeometryEvidence|HiwearManualAnnouncementContract|LegacyImageCacheBudgetAcceptance)\.java:[0-9]{1,6}\)' "$out" | sort -u | head -20 || :
    fi
    if (( proof_rc != 0 )) && [[ $suite == legacy-resources ]]; then
        # Only exact fixed storage diagnostics from a primary failure; never
        # replace the original red or emit unknown window text.
        python3 -B scripts/legacy-resources/storage_image_clear_evidence.py diagnostic "$out" "$API" || :
    fi
    if (( proof_rc != 0 )); then return "$proof_rc"; fi
    last_suite=$current_suite
    current_suite=between-suites
    printf 'LEGACY_SUITE_VERIFIED %s\n' "$last_suite"
}
phase device-exercise
if [[ $API == 19 ]]; then
    # Actual API19 byte producer, separate from all original UI tests. Its
    # independent transfer-only app socket must acknowledge the original bytes
    # and produce its own real terminal receipt before the next suite.
    current_suite=qookie-transfer-preflight
    qookie_transfer_started=1
    timeout -k 5 90 adb shell am instrument -w -r -e suite qookie-transfer-preflight "$runner" \
        >legacy-evidence/qookie-transfer-preflight.txt
    python3 -B scripts/legacy-resources/qookie_transfer.py preflight legacy-evidence/qookie-transfer-preflight.txt legacy-evidence
    qookie_transfer_started=0
    current_suite=between-suites
fi
run_suite legacy-resources 100
# New independent storage evidence gate; original resource suite verifier above
# must already have succeeded. Four original owner-scoped compositor frames, no
# redraw, replacement, screenshot retry, or physical display reconfiguration.
current_suite=storage-image-clear-evidence
for stem in square-100 round-180; do
    for stage in confirm result; do
        copy_menu_shot "storage-image-clear-$stem-$stage.png" storage-image-clear
    done
done
python3 -B scripts/legacy-resources/storage_image_clear_evidence.py \
    "$RUNNER_TEMP/legacy-storage-image-clear.raw" "$API" legacy-evidence
rm -f "$RUNNER_TEMP/legacy-storage-image-clear.raw"
current_suite=between-suites
hiwear_manual_started=1
run_suite hiwear-manual 100
run_suite hiwear-manual 180
# Existing settings backup API needs the app's existing legacy storage permission only in
# this isolated test APK. Private download/SAF code requests no storage permission.
if (( API >= 23 )); then
    adb shell pm grant "$app" android.permission.READ_EXTERNAL_STORAGE
    adb shell pm grant "$app" android.permission.WRITE_EXTERNAL_STORAGE
fi
hiwear_account_started=1
run_suite hiwear-account 100 360
run_suite hiwear-account 180 360
for scale in 100 180; do
    for shape in square round; do
        for stage in remember trust remember-on provider challenge trust-on history-file history; do
            for suffix in -first ""; do
                current_suite="account-frame-$shape-$scale-$stage$suffix"
                copy_menu_shot "hiwear-account-$shape-$scale-$stage$suffix.png" hiwear-account
            done
        done
        current_suite="account-receipt-$shape-$scale"
        account_receipt="legacy-evidence/hiwear-account-$shape-$scale.txt"
        timeout 12 adb shell run-as "$app" cat "files/hiwear-account/hiwear-account-$shape-$scale.txt" </dev/null | tr -d '\r' > "$account_receipt"
        python3 -B scripts/legacy-resources/evidence.py hiwear-account-frames legacy-evidence "$account_receipt" "legacy-evidence/hiwear-account-$scale.txt" "$shape" "$scale" legacy 0
    done
done
for scale in 100 180; do
    for shape in square round; do
        for stage in entry before loaded bottom; do
            for suffix in -first ""; do
                current_suite="manual-frame-$shape-$scale-$stage$suffix"
                # One shared deadline per original file, including any second read.
                timeout 12 python3 -B scripts/legacy-resources/evidence_transfer.py "$app" "$API" "$shape" "$scale" \
                    "$stage$suffix" </dev/null
            done
        done
        current_suite="manual-receipt-$shape-$scale"
        python3 -B scripts/legacy-resources/evidence.py hiwear-frames legacy-evidence \
            "legacy-evidence/hiwear-manual-$scale.txt" "$shape" "$scale"
    done
done
# Reuse the existing three old-API AVDs, after the original manual/account
# portrait and PNG contracts. Each high-scale logical profile starts a fresh
# app process via run_suite; no new emulator or real network/account.
for shape in square round; do
    suite="hiwear-auto-$shape"
    hiwear_auto_pending="$shape"
    run_suite "$suite" 180 150
    for action in menu recommend; do
        for stage in title touch-first touch after; do
            current_suite="hiwear-auto-frame-$shape-$action-$stage"
            copy_menu_shot "hiwear-auto-$shape-180-$action-$stage.png" hiwear-auto
        done
    done
    current_suite="hiwear-auto-receipt-$shape"
    python3 -B scripts/legacy-resources/evidence.py hiwear-auto-images "legacy-evidence/$suite-180.txt" "$API" "$suite" 180 legacy-evidence
    hiwear_auto_pending=
done
printf 'API %s: actual automatic announcement Menu/Recommend, real touch and original PNG at 1.8×; non-round AVD, logical square/round (API19 physical 240×240); offline fixture. Not physical round hardware.\n' "$API" >> "$GITHUB_STEP_SUMMARY"
current_suite=qookie-frame-transfer
if [[ $API == 19 ]]; then
    qookie_transfer_started=1
    python3 -B scripts/legacy-resources/qookie_transfer.py capture legacy-evidence/legacy-resources-100.txt legacy-evidence
else
    # Real Android Canvas renders saved by the isolated fixture. Keep the same private
    # base64 transport and strict PNG decoder as the menu-glyph and Vinland suites.
    for width in 240 320; do
        for dpi in 160 288; do
            stem="qookie-${width}x240-${dpi}"
            for suffix in hud-135 hud-148 hud-150 wheel-102-off wheel-102-on wheel-113-off wheel-113-on wheel-113-rotated-on fan-102-off fan-102-on fan-113-off fan-113-on fan-113-rotated-on; do
                shot="$stem-$suffix.png"
                copy_menu_shot "$shot" qookie-geometry
                python3 -B -c 'from pathlib import Path; import struct,sys; b=Path(sys.argv[1]).read_bytes(); assert len(b)>500 and struct.unpack(">II",b[16:24])==(int(sys.argv[2]),240)' "legacy-evidence/$shot" "$width"
            done
        done
    done
    # These are original compositor frames at the actual physical display size,
    # not crops or screenshots re-rendered to the synthetic 240px viewport.
    for radius in 135 148 150; do
        shot="qookie-window-240x240-288-hud-$radius.png"
        copy_menu_shot "$shot" qookie-geometry
        test -s "legacy-evidence/$shot"
        for percent in 0 25 75 100; do
            shot="qookie-window-240x240-288-hud-$radius-seek-$percent.png"
            copy_menu_shot "$shot" qookie-geometry
            test -s "legacy-evidence/$shot"
        done
    done
    for style in wheel fan; do
        shot="qookie-240x240-288-$style-113-default-10-on.png"
        copy_menu_shot "$shot" qookie-geometry
        python3 -B -c 'from pathlib import Path; import struct,sys; b=Path(sys.argv[1]).read_bytes(); assert len(b)>500 and struct.unpack(">II",b[16:24])==(240,240)' "legacy-evidence/$shot"
    done
fi
for scale in 100 180; do
    run_suite codename "$scale"
    for page in about page page-bottom clannad-about clannad-family clannad-bottom; do
        copy_menu_shot "codename-$scale-$page.png" settings-acceptance
    done
done
# Separate disposable 1.8x rotary settings fixture on the existing AVD.
adb shell pm clear "$app" | tr -d '\r' | grep -Fx Success
if [[ $API == 28 ]]; then
    wear_ime_pending=1
    python3 -B scripts/legacy-resources/wear_ime.py prepare legacy-evidence/wear-ime-route.json
fi
run_suite rotary-sensitivity 180
if [[ $API == 28 ]]; then
    # Keep EXIT's one guarded restoration armed until the normal restoration
    # verifies the actual original IME inventory. A failed normal attempt stays red.
    python3 -B scripts/legacy-resources/wear_ime.py restore legacy-evidence/wear-ime-route.json
    wear_ime_pending=0
fi
for tier in detail comment general; do
    for suffix in '' -label -reopened; do
        copy_menu_shot "rotary-legacy-$tier$suffix.png" rotary-sensitivity
    done
    if [[ $API == 28 ]]; then
        copy_menu_shot "rotary-legacy-$tier-ime-done.png" rotary-sensitivity
        if [[ $tier == detail ]]; then
            copy_menu_shot "rotary-legacy-detail-ime-cancel.png" rotary-sensitivity
            copy_menu_shot "rotary-legacy-detail-cancel-editor.png" rotary-sensitivity
        fi
    fi
done
python3 -B scripts/legacy-resources/evidence.py rotary-screenshots legacy-evidence/rotary-sensitivity-180.txt "$API" legacy-evidence
if [[ $API == 28 ]]; then
    for trace_spec in detail:cancel detail:done comment:done general:done; do
        trace_tier=${trace_spec%:*}; trace_mode=${trace_spec#*:}
        copy_ime_refresh_trace "$trace_tier" "$trace_mode"
        python3 -B scripts/legacy-resources/wear_ime.py verify-refresh \
            "legacy-evidence/rotary-legacy-$trace_tier-ime-refresh-$trace_mode.txt"
    done
fi

printf 'API %s: three-tier rotary settings actual label/editor and reopened compositor glyph pairs; physical Back, lifecycle, preference and disk proof.\n' "$API" >>"$GITHUB_STEP_SUMMARY"
if [[ $API == 28 ]]; then
    printf 'API 28 rotary numeric proof used the real androidTest-only InputMethodService in the actual Wear emulator; stock handwriting route NOT_RUN and original handwriting inventory restored.\n' >>"$GITHUB_STEP_SUMMARY"
fi
# Preserve the original clean-data boundary for the menu/notification suites.
adb shell pm clear "$app" | tr -d '\r' | grep -Fx Success
run_suite menu-glyphs 180
for shape in square round; do
    for variant in "" "-2col-short_video" "-2col-follow_videos" "-2col-movie"; do
        file="menu-media-${shape}${variant}-180.png"
        copy_menu_shot "$file"
        test -s "legacy-evidence/$file"
    done
done
if [[ $API == 21 ]]; then
    python3 -B scripts/legacy-resources/evidence.py menu-images legacy-evidence
    echo 'MENU_PNG_VERIFIED api=21 frames=8 crc=ok sha256=ok'
fi
# The new sorting UI runs at both real settings scales on the same isolated device.
# Export each set of actual app frames before clearing app data and before notifications.
for scale in 100 180; do
    adb shell pm clear "$app" | tr -d '\r' | grep -Fx Success
    run_suite player-more-sort "$scale"
    for target in audio music; do
        for stage in entry before after recreated; do
            file="player-more-${target}-${scale}-${stage}.png"
            copy_menu_shot "$file" player-more-sort
            test -s "legacy-evidence/$file"
        done
    done
done
# Independent pairs on the existing offline AVD. run_suite force-stops the actual
# debug app before every phase. No pm clear between set/cold; the only carried
# state is the UI-chosen budget. Each pair restores that test key to absence.
for shape_scale in square:100 round:180; do
    shape=${shape_scale%:*}; scale=${shape_scale#*:}
    run_suite "image-budget-set-$shape" "$scale" 150
    for stage in before selected; do
        copy_menu_shot "image-budget-$shape-$scale-$stage.png" image-budget
    done
    run_suite "image-budget-cold-$shape" "$scale" 150
    copy_menu_shot "image-budget-$shape-$scale-reopened.png" image-budget
    python3 -B scripts/legacy-resources/evidence.py image-budget-pair "$API" "$shape" "$scale" legacy-evidence
done
printf 'API %s: real download/storage image budget UI square 1x and logical round 1.8x, separate force-stop process phases, default/current Glide factory, cancel and persistent selection; no cache eviction or physical round hardware claimed.\n' "$API" >>"$GITHUB_STEP_SUMMARY"
# API 19/21 lack getActiveNotifications(). Observe NotificationManagerService while
# the process is alive, and acknowledge each expected system state. No synthetic PASS.
# A clean, account-free test app follows the already recorded icon/codename
# screenshots; guest preinstall IPv4+IPv6 fence remains in effect.
adb shell pm clear "$app" | tr -d '\r' | grep -Fx Success
if (( API == 28 )); then
    adb shell input keyevent 224
    adb shell wm dismiss-keyguard
    adb shell am force-stop "$app"
else
    adb shell am force-stop "$app"
    if (( API >= 21 )); then adb shell input keyevent 224; fi
    adb shell input keyevent 82
fi
out=legacy-evidence/notifications-100.txt
timeout -k 5 240 adb shell am instrument -w -r -e suite notifications -e scale 100 "$runner" \
    | tr -d '\r' >"$out" &
probe=$!
for stage in default-off baseline decrease growth invalid-preserves invalid-recovery-no-repeat explicit-zero explicit-growth optional-first optional-omitted optional-restored optional-zero optional-growth optional-visible-omission dnd late-switch new-baseline new-growth renewal-preserves same-relogin relogin-baseline relogin-growth private-aba aba-recovered-growth disabled reenabled recovered-growth logout; do
    start=$SECONDS
    until grep -Fq "NOTIFY_STAGE $stage" "$out"; do
        kill -0 "$probe"
        (( SECONDS - start < 35 ))
        sleep 0.2
    done
    # Both positive and negative checks are against the live OS, not an app counter.
    sleep 0.6
    start=$SECONDS
    until receipt=$(timeout 10 adb shell dumpsys notification | tr -d '\r' | python3 -B scripts/legacy-resources/notification-evidence.py "$stage"); do
        (( SECONDS - start < 7 ))
        sleep 0.2
    done
    printf '%s\n' "$receipt" >>legacy-evidence/notification-os.txt
    adb shell "run-as $app sh -c 'touch files/notify-ack-$stage'"
done
wait "$probe"
python3 -B scripts/legacy-resources/evidence.py result "$out" "$API" notifications 100
# New independent guest read/parse suite; prior notification/visual receipts remain intact.
adb shell pm clear "$app" | tr -d '\r' | grep -Fx Success
run_suite comment-paging 100
# Exercise the actual long-press card and two real dialog layers at all scales.
# API19 uses the real 240px square AVD; round profiles here are explicit app
# round-layout previews on these older square AVDs, NOT physical Wear circles.
for shape in square round; do
    for scale in 180 150 100; do
        for mode in options removal; do
            adb shell pm clear "$app" | tr -d '\r' | grep -Fx Success
            suite="watch-later-$mode-$shape"
            watch_prefix="watch-later-$shape-$scale-$mode"
            run_suite "$suite" "$scale"
            out="legacy-evidence/$suite-$scale.txt"
            if [[ $mode == options ]]; then
                copy_menu_shot "$watch_prefix-last-card.png" watch-later-menu
                copy_menu_shot "$watch_prefix-first-card.png" watch-later-menu
                copy_menu_shot "$watch_prefix-opened.png" watch-later-menu
                if grep -Fq "WATCH_LATER_CROWN $watch_prefix overflow=1 " "$out"; then
                    copy_menu_shot "$watch_prefix-crown.png" watch-later-menu
                fi
                stages=(option0 option1 option2 option3 cancel)
            else
                stages=(confirm cancelled failed success malformed reread http-failed missing-failed null-failed deferred repeated)
            fi
            for stage in "${stages[@]}"; do
                copy_menu_shot "$watch_prefix-$stage-first.png" watch-later-menu
                copy_menu_shot "$watch_prefix-$stage.png" watch-later-menu
            done
            python3 -B scripts/legacy-resources/evidence.py watch-images "$out" "$API" "$suite" "$scale" legacy-evidence
            watch_prefix=
        done
    done
done
printf 'API %s: Watch Later real card/menu/confirm/cancel/failure/success/repeated with original PNG; square AVD + logical-round preview, 1.0/1.5/1.8x.\n' "$API" >> "$GITHUB_STEP_SUMMARY"
printf 'API %s: optional legacy comment pagination actual request/parse/refusal contract (offline synthetic).\n' "$API" >>"$GITHUB_STEP_SUMMARY"
printf 'API %s: Search resources, unread bubble and palette; Qookie HUD/thumb/actual seek and wheel/fan geometry; About → Vinland → back at 1.0× and 1.8×; distinct menu glyphs; active OS notification records across opt-in/session/DND/ABA/renewal/logout. Debug emulator, not physical or Release.\n' "$API" >>"$GITHUB_STEP_SUMMARY"
