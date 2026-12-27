#!/usr/bin/env bash
# Host-only guard for a fresh, already-isolated API19/21 test AVD.
set -Eeuo pipefail
[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted &&
   ${ANDROID_SERIAL:-} == emulator-5554 && ( ${API:-} == 19 || ${API:-} == 21 ) ]]
script_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
out=legacy-evidence/disposable-sdcard.txt
: >"$out"
echo "LEGACY_SD_DIAGNOSTIC schema=1 api=$API" >>"$out"
safe_emulator_diagnostics(){
    python3 -B "$script_dir/disposable_sd_diag.py" emulator "${RUNNER_TEMP:?}/legacy-emulator.log" >>"$out" || :
    python3 -B "$script_dir/disposable_sd_diag.py" config "${ANDROID_AVD_HOME:?}/legacy-resources.avd/hardware-qemu.ini" \
        "$ANDROID_AVD_HOME/legacy-fixture-sdcard.img" >>"$out" || :
}
fail(){
    echo "host-stage=$1" >>"$out"
    if [[ ${finish_armed:-0} != 1 ]]; then
        safe_emulator_diagnostics
    fi
    exit 1
}
grep -Fxq 'Verified clean offline emulator (emulator-5554); loopback fixture port: 0' legacy-evidence/isolation.txt ||
    fail fence-missing
card="${ANDROID_AVD_HOME:?}/legacy-fixture-sdcard.img"
config="$ANDROID_AVD_HOME/legacy-resources.avd/config.ini"
[[ -f $card && -s $card && $(grep -Fxc 'hw.sdCard=yes' "$config") == 1 ]] || fail host-card-missing
echo "host-card bytes=$(stat -c %s "$card") enabled=1" >>"$out"
adb_device=(adb -s "$ANDROID_SERIAL")
prop(){ timeout 8 "${adb_device[@]}" shell getprop "$1" 2>/dev/null | tr -d '\r'; }
[[ $(timeout 8 "${adb_device[@]}" get-serialno | tr -d '\r') == "$ANDROID_SERIAL" &&
   $(prop ro.build.version.sdk) == "$API" ]] || fail serial-sdk-mismatch
kernel=0; boot=0
[[ $(prop ro.kernel.qemu) != 1 ]] || kernel=1
[[ $(prop ro.boot.qemu) != 1 ]] || boot=1
echo "host-qemu kernel=$kernel boot=$boot" >>"$out"
(( kernel || boot )) || fail qemu-mismatch
apps=$(timeout 10 "${adb_device[@]}" shell pm list packages | tr -d '\r') || fail inventory-unavailable
grep -Fxq package:android <<<"$apps" || fail inventory-unavailable
if grep -Eq '^package:com\.RobinNotBad\.BiliClient(\.|$)' <<<"$apps"; then fail guest-not-clean; fi
work=$(mktemp -d -t rebili-sd.XXXXXXXX)
suffix="${work##*.}"
guest_dir="/data/local/tmp/${work##*/}"
guest_created=0
finish(){
    local rc=$? cleanup_status=0
    trap - EXIT
    if (( guest_created )); then
        local cleanup_output
        cleanup_output=$(timeout 8 "${adb_device[@]}" shell "rm '$guest_dir/preflight.sh'; rmdir '$guest_dir' && echo SD_GUEST_DIR_REMOVED" 2>/dev/null | tr -d '\r') || cleanup_status=1
        [[ $cleanup_output == SD_GUEST_DIR_REMOVED ]] || cleanup_status=1
        echo "guest-dir-cleanup=$cleanup_status" >>"$out"
    fi
    if (( rc || cleanup_status )); then
        safe_emulator_diagnostics
        (( rc != 0 )) || rc=1
    fi
    rm -rf -- "$work"
    exit "$rc"
}
trap finish EXIT
finish_armed=1
if ! reply=$(timeout 10 "${adb_device[@]}" shell "umask 077; mkdir '$guest_dir' && echo SD_GUEST_DIR_READY" 2>/dev/null|tr -d '\r'); then fail guest-dir; fi
[[ $reply == SD_GUEST_DIR_READY ]] || fail guest-dir
guest_created=1
timeout 10 "${adb_device[@]}" push "$script_dir/disposable_sd_guest.sh" "$guest_dir/preflight.sh" >/dev/null 2>&1 || fail guest-push
deadline=$((SECONDS+90)); attempt=0
while :; do
    attempt=$((attempt+1)); adb_rc=0
    timeout 12 "${adb_device[@]}" shell "/system/bin/sh '$guest_dir/preflight.sh' $API ${suffix}${attempt}; echo SD_GUEST_EXIT=\$?" \
        >"$work/guest.out" 2>&1 || adb_rc=$?
    echo "attempt=$attempt adb=$adb_rc" >>"$out"
    parser_rc=0
    python3 -B "$script_dir/disposable_sd_diag.py" guest "$work/guest.out" "$API" >>"$out" || parser_rc=$?
    if (( parser_rc == 0 && adb_rc == 0 )); then
        echo "host-stage=guest-storage-ready; target-app mounted/read/write/delete proof still required" >>"$out"
        exit 0
    fi
    # Only a fully observed pre-write mount wait can be retried. A lost
    # transport, malformed receipt, write/read/cleanup failure or potential
    # residual probe is a terminal diagnostic in this disposable guest.
    (( parser_rc == 1 && adb_rc == 0 )) || fail guest-proof-failed
    (( SECONDS < deadline )) || fail guest-storage-timeout
    sleep 2
done
