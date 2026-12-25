#!/usr/bin/env bash
# Own the AVD process and its stderr instead of waiting on a third-party teardown hook.
set -Eeuo pipefail
: "${UI_API:?}" "${UI_TARGET:?}" "${UI_ARCH:?}" "${UI_PROFILE:?}" "${UI_DEVICE_ID:?}" "${UI_REPORT_DIR:?}"
: "${GITHUB_RUN_ID:?}" "${GITHUB_RUN_ATTEMPT:?}" "${RUNNER_TEMP:?}"
[[ "${GITHUB_ACTIONS:-}" == true && "${UI_ACCEPTANCE_RUN:-}" == true ]] || exit 2
[[ "$RUNNER_TEMP" = /* && "$UI_DEVICE_ID" =~ ^[a-z-]+$ &&
   "$GITHUB_RUN_ID" =~ ^[0-9]+$ && "$GITHUB_RUN_ATTEMPT" =~ ^[0-9]+$ ]] || exit 2
sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:-}}"
[[ -d "$sdk" ]] || exit 2
export ANDROID_HOME="$sdk" ANDROID_SDK_ROOT="$sdk"
export PATH="$sdk/platform-tools:$sdk/emulator:$sdk/cmdline-tools/latest/bin:$PATH"
work=$(mktemp -d "$RUNNER_TEMP/watch-acceptance.XXXXXX")
export ANDROID_USER_HOME="$work/user" ANDROID_EMULATOR_HOME="$work/user" ANDROID_AVD_HOME="$work/avd"
mkdir -p "$ANDROID_USER_HOME" "$ANDROID_AVD_HOME" "$UI_REPORT_DIR"
dest="$UI_REPORT_DIR/acceptance-phase.tsv"
avd="acceptance-${UI_DEVICE_ID}-${GITHUB_RUN_ID}-${GITHUB_RUN_ATTEMPT}"
export ANDROID_SERIAL=emulator-5590
image="system-images;android-$UI_API;$UI_TARGET;$UI_ARCH"
emu_pid=
say() { printf '%s\t%s\t%s\n' "$1" "$2" "$3" | tee -a "$dest"; }
adb_call() { timeout --kill-after=2s 8s adb -s "$ANDROID_SERIAL" "$@"; }
owned_group() {
    local pgid
    [[ -n "$emu_pid" && -r "/proc/$emu_pid/environ" ]] || return 1
    pgid=$(ps -o pgid= -p "$emu_pid" | tr -d '[:space:]')
    [[ "$pgid" == "$emu_pid" ]] &&
        grep -zFxq "WATCH_ACCEPTANCE_OWNER=$work" "/proc/$emu_pid/environ"
}
running() {
    local state
    [[ -n "$emu_pid" ]] || return 1
    state=$(ps -o stat= -p "$emu_pid")
    [[ -n "$state" && "$state" != Z* ]]
}
cleanup() {
    local status=$? observed= cleanup_state=PASS original_status
    original_status=$status
    trap - EXIT
    set +e
    # A guard miss at boot can still leave the OS crash visible after a failed
    # suite. Mark it before stopping the owned guest so the outer wrapper can
    # archive this report and rerun the host script once on a fresh AVD.
    if (( status != 0 )) && [[ "$UI_API" == 19 ]] && [[ ! -e "$UI_REPORT_DIR/kitkat-os-failed.txt" ]]; then
        python3 -B scripts/dash-core-qa/kitkat-acore-guard.py "$UI_REPORT_DIR" || :
    fi
    if running; then
        observed=$(adb_call emu avd name | tr -d '\r' | head -1)
        if [[ "$observed" == "$avd" ]]; then
            adb_call emu kill > "$UI_REPORT_DIR/emulator-shutdown.log" 2>&1
            for _ in {1..8}; do running || break; sleep 1; done
        fi
        if running && owned_group; then
            kill -TERM -- "-$emu_pid"
            for _ in {1..5}; do running || break; sleep 1; done
        fi
        if running && owned_group; then
            kill -KILL -- "-$emu_pid"
            for _ in {1..3}; do running || break; sleep 1; done
        fi
        if running; then
            cleanup_state=BLOCKED
            printf '%s\n' "No verified owned process group could be stopped; never signal an unknown process." >&2
            (( status != 0 )) || status=2
        else
            wait "$emu_pid" 2>/dev/null
        fi
    fi
    if [[ -n "$emu_pid" ]]; then
        say emulator_teardown "$cleanup_state" "Only the workflow-owned AVD may be stopped. Device test/host exit before cleanup: $original_status."
    fi
    if [[ ! -e "$dest" ]]; then
        say emulator_boot BLOCKED "AVD setup did not reach the guest-side acceptance script."
    fi
    if [[ ! -e "$UI_REPORT_DIR/watch-acceptance-exit.txt" ]]; then
        say guest_suite BLOCKED "No guest-side exit recorded; inspect emulator logs."
    fi
    exit "$status"
}
trap cleanup EXIT
trap 'exit 130' INT
trap 'exit 143' TERM

if adb devices | awk '$1 == "emulator-5590" {f=1} END {exit !f}'; then
    say emulator_boot BLOCKED "Chosen serial is already in use; will not touch another emulator."
    exit 2
fi
packages=()
# Hosted runners can have the CLI tools without an installed emulator package.
if [[ ! -x "$sdk/emulator/emulator" || ! -s "$sdk/emulator/package.xml" ]]; then
    packages+=(emulator)
fi
if [[ ! -d "$sdk/system-images/android-$UI_API/$UI_TARGET/$UI_ARCH" ]]; then
    packages+=("$image")
fi
if (( ${#packages[@]} )); then
    timeout --kill-after=10s 6m sdkmanager --install "${packages[@]}"
fi
if [[ ! -x "$sdk/emulator/emulator" ]]; then
    say emulator_boot BLOCKED "SDK provisioning did not install the emulator executable."
    exit 2
fi
export UI_AVD="$avd"
printf 'no\n' | timeout --kill-after=5s 90s avdmanager create avd --force --name "$avd" \
    --package "$image" --device "$UI_PROFILE"
# Each AVD lives in a new runner job. Its inherited ownership marker and a session
# leader allow bounded cleanup without pkill, killall, or terminating a shared adb server.
WATCH_ACCEPTANCE_OWNER="$work" setsid "$sdk/emulator/emulator" -avd "$avd" -port 5590 \
    -no-window -gpu swiftshader_indirect -noaudio -no-boot-anim -no-snapshot \
    -camera-back none -camera-front none \
    </dev/null > "$UI_REPORT_DIR/emulator-host.log" 2>&1 &
emu_pid=$!
boot_deadline=$((SECONDS + 600))
while (( SECONDS < boot_deadline )); do
    if ! running; then
        say emulator_boot BLOCKED "Emulator process exited before boot; see emulator-host.log."
        exit 2
    fi
    if [[ "$(adb_call shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" == 1 ]]; then
        if [[ "$(adb_call emu avd name | tr -d '\r' | head -1)" != "$avd" ]]; then
            say emulator_boot BLOCKED "Console did not identify our AVD; no test ran."
            exit 2
        fi
        # API19 can hit the AOSP ContactsProvider photo-dir boot race before the
        # acceptance script installs anything. Write the exact marker so the outer
        # wrapper can rerun this whole host script once on a fresh owned AVD.
        if [[ "$UI_API" == 19 ]]; then
            guard_rc=0
            python3 -B scripts/dash-core-qa/kitkat-acore-guard.py "$UI_REPORT_DIR" || guard_rc=$?
            if [[ $guard_rc == 1 ]]; then
                printf 'OS_INFRA_FAILURE: android.process.acore (KitKat boot guard)\n' >&2
                exit 1
            elif [[ $guard_rc != 0 ]]; then
                printf 'KitKat acore guard unavailable (rc=%s); continuing without retry eligibility.\n' "$guard_rc" >&2
            fi
        fi
        status=0
        timeout --kill-after=10s 22m bash scripts/ui/watch-acceptance-on-device.sh || status=$?
        printf '%s\n' "$status" > "$UI_REPORT_DIR/watch-acceptance-exit.txt"
        if (( status == 124 || status == 137 )); then
            say guest_suite BLOCKED "Guest-side timeout; partial reports remain available."
        fi
        exit "$status"
    fi
    sleep 4
done
say emulator_boot BLOCKED "Android did not finish booting in ten minutes; see emulator-host.log."
exit 2
