#!/usr/bin/env bash
# GitHub-hosted, fresh x86 AVD only; never run against a maintainer's watch or phone.
set -Eeuo pipefail
[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted ]]
case ${API:?} in
  19) image=default; profile='Nexus One'; ram=512 ;;
  21) image=default; profile='Nexus One'; ram=768 ;;
  28) image=android-wear; profile=wearos_square; ram=1536 ;;
  *) exit 2 ;;
esac
mkdir legacy-evidence
trap 'printf "Failed at line %s (API %s)\n" "$LINENO" "$API" >legacy-evidence/failure.txt' ERR
python3 -B scripts/legacy-resources/evidence.py verify pair
cp pair/subject.json legacy-evidence/
export PATH="$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
export ANDROID_AVD_HOME="$RUNNER_TEMP/legacy-resource-avd"
mkdir "$ANDROID_AVD_HOME"
# No global policy changes: udev grants this disposable hosted runner KVM access.
echo 'KERNEL=="kvm", GROUP="kvm", MODE="0666", OPTIONS+="static_node=kvm"' | sudo tee /etc/udev/rules.d/99-legacy-resource-kvm.rules
sudo udevadm control --reload-rules
sudo udevadm trigger --name-match=kvm
pkg="system-images;android-$API;$image;x86"
sdkmanager --install emulator "$pkg"
avdmanager create avd -n legacy-resources -k "$pkg" -d "$profile" <<<no
args=()
if [[ $API == 19 ]]; then
    config="$ANDROID_AVD_HOME/legacy-resources.avd/config.ini"
    sed -Ei '/^(hw\.lcd\.(width|height|density)|skin\.(name|path))[[:space:]]*=/d' "$config"
    printf '%s\n' 'hw.lcd.width=240' 'hw.lcd.height=240' 'hw.lcd.density=160' 'skin.name=240x240' 'skin.path=_no_skin' >>"$config"
    args=(-skin 240x240 -dpi-device 160)
fi
export ANDROID_SERIAL=emulator-5554
adb start-server
emulator -avd legacy-resources -port 5554 -memory "$ram" -cores 2 -no-window -noaudio -no-boot-anim \
    -no-snapshot -gpu swiftshader_indirect -camera-back none -camera-front none "${args[@]}" >"$RUNNER_TEMP/legacy-emulator.log" 2>&1 &
pid=$!
# Base64 keeps the old ADB shell's CR/LF conversion away from the PNG bytes.
# Use the debuggable synthetic APK's own storage, not an external volume.
copy_menu_shot() {
    local shot=$1 directory=${2:-menu-glyphs}
    timeout 12 adb shell run-as "$app" cat "files/$directory/$shot.b64" \
        | tr -d '\r\n' | python3 -B scripts/legacy-resources/evidence.py screenshot "legacy-evidence/$shot"
}
cleanup() {
    rc=$?
    trap - EXIT
    # Optional diagnostic only: the test writes this on a clean emulator only when
    # the active window belongs to the synthetic app. Never hide the original exit.
    if (( rc != 0 )) && [[ -n ${app:-} ]]; then
        local shot="menu-media-readiness-failure.png"
        if timeout 5 adb shell run-as "$app" ls "files/menu-glyphs/$shot.b64" >/dev/null 2>&1; then
            if ! copy_menu_shot "$shot"; then
                printf 'Readiness screenshot could not be copied.\n' >&2
            fi
        fi
    fi
    if (( rc != 0 )) && [[ -n ${app:-} ]]; then
        for phase in 100 180; do
            local diagnostic="codename-$phase-readiness-failure.png"
            if timeout 5 adb shell run-as "$app" ls "files/settings-acceptance/$diagnostic.b64" >/dev/null 2>&1; then
                timeout 10 adb shell run-as "$app" cat "files/settings-acceptance/$diagnostic.b64" \
                    | tr -d '\r\n' | python3 -B scripts/legacy-resources/evidence.py screenshot "legacy-evidence/$diagnostic" || :
            fi
        done
    fi
    kill -TERM "$pid" 2>/dev/null || :
    for _ in {1..10}; do kill -0 "$pid" 2>/dev/null || break; sleep 0.2; done
    kill -KILL "$pid" 2>/dev/null || :
    wait "$pid" 2>/dev/null || :
    exit "$rc"
}
trap cleanup EXIT
start=$SECONDS
until timeout 8 adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' | grep -Fxq 1; do
    kill -0 "$pid"; (( SECONDS - start < 540 )); sleep 3
done
[[ $(adb get-serialno) == "$ANDROID_SERIAL" && $(adb shell getprop ro.build.version.sdk | tr -d '\r') == "$API" ]]
# Fails closed before either APK is installed; checks QEMU, empty target and both IP families.
bash scripts/ci-isolate-emulator.sh | tee legacy-evidence/isolation.txt
grep -Fx "Verified clean offline emulator ($ANDROID_SERIAL); loopback fixture port: 0" legacy-evidence/isolation.txt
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
for apk in app-debug.apk app-debug-androidTest.apk; do adb install -t "pair/$apk" | tr -d '\r' | grep -Fx Success; done
adb shell pm list instrumentation | tr -d '\r' | grep -Fx "instrumentation:$runner (target=$app)"
run_suite() {
    local suite=$1 scale=$2 out="legacy-evidence/$1-$2.txt"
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
    timeout -k 5 130 adb shell am instrument -w -r -e suite "$suite" -e scale "$scale" "$runner" | tr -d '\r' >"$out"
    python3 -B scripts/legacy-resources/evidence.py result "$out" "$API" "$suite" "$scale"
}
run_suite legacy-resources 100
for scale in 100 180; do
    run_suite codename "$scale"
    for page in about page page-bottom; do
        copy_menu_shot "codename-$scale-$page.png" settings-acceptance
    done
done
# All original lanes and screenshots are now sealed. Only the new 1.8x menu
# fixture starts with clean data to avoid leaking UI scale or account state.
adb shell pm clear "$app" | tr -d '\r' | grep -Fx Success
run_suite menu-glyphs 180
for shape in square round; do
    for variant in "" "-2col-short_video" "-2col-follow_videos" "-2col-movie"; do
        file="menu-media-${shape}${variant}-180.png"
        copy_menu_shot "$file"
        test -s "legacy-evidence/$file"
    done
done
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
printf 'API %s: Search resources, unread bubble and palette; About → Vinland → back at 1.0× and 1.8×; distinct menu glyphs; active OS notification records across opt-in/session/DND/ABA/renewal/logout. Debug emulator, not physical or Release.\n' "$API" >>"$GITHUB_STEP_SUMMARY"
