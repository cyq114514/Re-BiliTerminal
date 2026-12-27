#!/usr/bin/env bash
# GitHub-hosted, fresh x86 AVD only; never run against a maintainer's watch or phone.
set -Eeuo pipefail
[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted ]]
[[ ${API:?} == 21 && $(git -C subject rev-parse HEAD) == "$SUBJECT" ]]
sha256sum -c <(tail -n 2 comparison.txt)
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
# Fixed phase identifiers only; record before the command and leave normal failures intact.
phase() { legacy_phase=$1; if [[ -n ${CI_PHASE_FILE:-} ]]; then printf '%s\n' "$1" >"$CI_PHASE_FILE"; fi; }
phase pair-identity
trap 'printf "Failed at line %s (API %s)\n" "$LINENO" "$API" >legacy-evidence/failure.txt' ERR
python3 -B scripts/legacy-resources/hiwear_primary_dex.py pair/app-debug-androidTest.apk |
    tee legacy-evidence/hiwear-primary-dex.json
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
    timeout 12 adb shell run-as "$app" cat "files/$directory/$shot.b64" </dev/null \
        | tr -d '\r\n' | python3 -B scripts/legacy-resources/evidence.py screenshot "legacy-evidence/$shot"
}
trap 'kill -TERM "$pid" 2>/dev/null || :' EXIT
sha256sum "$ANDROID_HOME/system-images/android-21/default/x86/system.img" | tee -a comparison.txt
start=$SECONDS
until timeout 8 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' | grep -Fxq 1; do
    kill -0 "$pid"; (( SECONDS - start < 540 )); sleep 3
done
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
    if [[ $suite == hiwear-auto-square || $suite == hiwear-auto-round ]]; then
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
    fi
    if (( proof_rc != 0 )) && [[ $suite != hiwear-auto-square && $suite != hiwear-auto-round ]]; then
        # Print only fixed test filenames and numeric locations, never guest
        # payloads or exception text. These are hints, not runner evidence.
        # The automatic suite already uses an envelope-bound red-only
        # diagnostic in evidence.py; never fall back to substring matching.
        grep -Eo '(WatchLaterMenuContract|QookieGeometryEvidence|HiwearManualAnnouncementContract)\.java:[0-9]{1,6}\)' "$out" | sort -u | head -20 || :
    fi
    if (( proof_rc != 0 )); then return "$proof_rc"; fi
    last_suite=$current_suite
    current_suite=between-suites
    printf 'LEGACY_SUITE_VERIFIED %s\n' "$last_suite"
}
phase device-exercise
run_suite legacy-resources 100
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
