#!/usr/bin/env bash
# Adapted from the #74 secondary AVD lifecycle; the primary device remains action-owned.
set -Eeuo pipefail
[[ "${GITHUB_ACTIONS:-}" == true && "${GITHUB_EVENT_NAME:-}" == pull_request &&
   "${GITHUB_HEAD_REF:-}" == test/api19-cache-ab ]] || exit 2
: "${RUNNER_TEMP:?}"
: "${ANDROID_HOME:=${ANDROID_SDK_ROOT:-}}"
: "${ANDROID_HOME:?}"
role="$1"; primary_api="$2"; build="$3"; fixture="$4"; report="$5"
mkdir -p "$report"
report="$(cd "$report" && pwd)"

image='system-images;android-19;default;x86'
serial=emulator-5556
primary="${ANDROID_SERIAL:-emulator-5554}"
# The fixture's caller receives only a scoped serial; never use the runner's default adb target.
[[ "$primary" != "$serial" && "$primary" =~ ^emulator-[0-9]+$ ]]
[[ "$(adb -s "$primary" shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
[[ "$(adb -s "$primary" shell getprop ro.build.version.sdk | tr -d '\r')" == "$primary_api" ]]
command -v ss >/dev/null
if adb devices | grep -Eq "^$serial[[:space:]]" ||
   ss -H -ltn '( sport = :5556 or sport = :5557 )' | grep -q .; then
    echo "Secondary AVD ports are already occupied"; exit 2
fi
[[ -c /dev/kvm && -r /dev/kvm && -w /dev/kvm ]] || { echo "KVM unavailable"; exit 2; }
available="$(awk '/^MemAvailable:/ {print $2}' /proc/meminfo)"
free_disk="$(df -Pm "$ANDROID_HOME" | awk 'NR==2 {print $4}')"
[[ "${available:-0}" -ge 2621440 && "${free_disk:-0}" -ge 4096 ]] ||
    { echo "Not enough free RAM or SDK disk for a second AVD"; exit 2; }

sdkmanager="$(command -v sdkmanager)"
avdmanager="$(command -v avdmanager)"
emulator="$ANDROID_HOME/emulator/emulator"
[[ -x "$emulator" ]] || { echo "Existing official emulator missing"; exit 2; }
if [[ ! -s "$ANDROID_HOME/system-images/android-19/default/x86/system.img" ]]; then
    # Only add this official image to the disposable hosted SDK; leave emulator/platform versions alone.
    timeout --kill-after=10s 180s "$sdkmanager" --sdk_root="$ANDROID_HOME" --install "$image" </dev/null
fi
[[ -s "$ANDROID_HOME/system-images/android-19/default/x86/system.img" ]] ||
    { echo "Official KitKat image was not installed"; exit 2; }

work="$(mktemp -d "$RUNNER_TEMP/cache-ab-api19.XXXXXX")"
avd="cache-ab-api19-${work##*.}"
export ANDROID_AVD_HOME="$work"
pid=
cleanup() {
    set +e
    if [[ -n "$pid" ]]; then
        if kill -0 "$pid" 2>/dev/null; then
            timeout 6s adb -s "$serial" emu kill >/dev/null 2>&1
            kill "$pid" 2>/dev/null
            for ((i=0; i<4; i++)); do
                kill -0 "$pid" 2>/dev/null || break
                sleep 1
            done
            kill -KILL "$pid" 2>/dev/null
        fi
        wait "$pid" 2>/dev/null
    fi
    rm -rf -- "$work"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM
prepare_sdcard() {
    local tool="$1" target="$2"
    [[ -x "$tool" && ! -e "$target" && ! -L "$target" ]] ||
        { echo "Official mksdcard missing or scratch image already exists"; return 2; }
    timeout --kill-after=3s 20s "$tool" -l REBILIAB19 128M "$target" || return 2
    [[ -f "$target" && -s "$target" ]] ||
        { echo "Official mksdcard did not create a nonempty image"; return 2; }
}
sdcard="$work/cache-ab-api19-sd.img"
prepare_sdcard "$ANDROID_HOME/emulator/mksdcard" "$sdcard"
echo "Prepared a fresh 128 MiB test SD card for the secondary API19 AVD"
printf 'no\n' | timeout --kill-after=5s 45s "$avdmanager" create avd --name "$avd" --package "$image" --path "$work/$avd.avd"
"$emulator" -avd "$avd" -port 5556 -no-window -noaudio -no-boot-anim -no-snapshot \
    -gpu swiftshader_indirect -accel on -memory 1024 -cores 1 -sdcard "$sdcard" \
    >"$report/emulator.txt" 2>&1 &
pid=$!
ready=0
for ((attempt=0; attempt<55; attempt++)); do
    kill -0 "$pid" 2>/dev/null || break
    if [[ "$(timeout 2s adb -s "$serial" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r' || true)" == 1 ]]; then
        ready=1; break
    fi
    sleep 4
done
[[ "$ready" == 1 ]] || { echo "Official API19 emulator did not boot; see emulator.txt"; exit 2; }
[[ "$(timeout 5s adb -s "$serial" shell getprop ro.build.version.sdk | tr -d '\r')" == 19 ]]
[[ "$(timeout 5s adb -s "$serial" shell getprop ro.kernel.qemu | tr -d '\r')" == 1 ]]
sha256sum "$ANDROID_HOME/system-images/android-19/default/x86/system.img" > "$report/system-image-sha.txt"
timeout 8s adb -s "$serial" shell wm size 240x240
timeout 8s adb -s "$serial" shell wm density 160
ANDROID_SERIAL="$serial" timeout --kill-after=10s 415s bash "$(dirname "$0")/run-arm.sh" "$role" "$build" "$fixture" "$report/device"
