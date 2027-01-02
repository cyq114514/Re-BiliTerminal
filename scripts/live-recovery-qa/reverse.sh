#!/usr/bin/env bash
# Source this helper in the disposable AVD test runner. No iptables changes.
# The endpoint stays fixed; never infer a port from untrusted media or arguments.
LIVE_QA_REVERSE_PORT=tcp:18753
LIVE_QA_REVERSE_OWNER=
LIVE_QA_REVERSE_OWNED=0

live_reverse_error() { printf '%s\n' "live fixture reverse: $*" >&2; return 1; }

live_qa_guest() {
    local serial=$1 state qemu boot
    [[ "$serial" =~ ^emulator-[0-9]{4,5}$ ]] || { live_reverse_error 'not a disposable emulator serial'; return 1; }
    state=$(timeout -k 2 8 adb -s "$serial" get-state) || return 1
    [[ "$state" == device ]] || { live_reverse_error 'emulator not in device state'; return 1; }
    qemu=$(timeout -k 2 8 adb -s "$serial" shell getprop ro.kernel.qemu | tr -d '\r') || return 1
    boot=$(timeout -k 2 8 adb -s "$serial" shell getprop ro.boot.qemu | tr -d '\r') || return 1
    [[ "$qemu" == 1 || "$boot" == 1 ]] || { live_reverse_error 'missing QEMU witness'; return 1; }
}

live_qa_select_guest() {
    local serial
    serial=$(timeout -k 2 8 adb get-serialno | tr -d '\r') || return 1
    if [[ -n "${ANDROID_SERIAL:-}" && "$ANDROID_SERIAL" != "$serial" ]]; then
        live_reverse_error 'selected emulator changed'; return 1
    fi
    live_qa_guest "$serial" || return 1
    LIVE_QA_REVERSE_OWNER=$serial
    # All existing test commands now use this same one AVD; never select a USB guest.
    export ANDROID_SERIAL=$serial
}

# Some adb versions can list TCP host-qualified or zero-padded endpoints.
# Treat any same-port TCP alias as a conflict; only the exact expected literal
# is sufficient for ownership and removal.
live_qa_hits_port() {
    [[ "$1" == tcp:* && "${1##*:}" =~ ^0*18753$ ]]
}

# Scoped adb output has three fields: transport, guest endpoint, host endpoint.
# Treat the transport label as opaque because adb versions differ; --serial
# selects the actual device. Reject malformed, duplicated, or mixed mappings.
live_qa_reverse_matches() {
    local listing=$1 mode=$2 matches=0 line transport remote local_endpoint extra
    while IFS= read -r line; do
        line=${line%$'\r'}
        [[ -n "$line" ]] || continue
        read -r transport remote local_endpoint extra <<< "$line"
        [[ -n "$transport" && -n "$remote" && -n "$local_endpoint" && -z "$extra" ]] \
            || { live_reverse_error 'unrecognized reverse listing'; return 1; }
        if live_qa_hits_port "$remote" || live_qa_hits_port "$local_endpoint"; then
            [[ "$mode" == present && "$remote" == "$LIVE_QA_REVERSE_PORT" &&
                "$local_endpoint" == "$LIVE_QA_REVERSE_PORT" ]] \
                || { live_reverse_error 'fixture port already mapped or ownership changed'; return 1; }
            matches=$((matches+1))
        fi
    done <<< "$listing"
    if [[ "$mode" == present ]]; then
        [[ "$matches" == 1 ]] || { live_reverse_error 'missing or ambiguous exact mapping witness'; return 1; }
    elif [[ "$mode" != absent ]]; then
        live_reverse_error 'unknown witness mode'; return 1
    fi
}

live_qa_reverse_list() {
    timeout -k 2 8 adb -s "$LIVE_QA_REVERSE_OWNER" reverse --list
}

live_qa_install_reverse() {
    local before after
    [[ "$LIVE_QA_REVERSE_OWNED" == 0 && -n "$LIVE_QA_REVERSE_OWNER" ]] || return 1
    live_qa_guest "$LIVE_QA_REVERSE_OWNER" || return 1
    before=$(live_qa_reverse_list) || return 1
    live_qa_reverse_matches "$before" absent || return 1
    # --no-rebind rejects an intervening install without overwriting its owner.
    timeout -k 2 8 adb -s "$LIVE_QA_REVERSE_OWNER" reverse --no-rebind \
        "$LIVE_QA_REVERSE_PORT" "$LIVE_QA_REVERSE_PORT" || return 1
    LIVE_QA_REVERSE_OWNED=1
    after=$(live_qa_reverse_list) || return 1
    live_qa_reverse_matches "$after" present || return 1
    printf '%s\n' 'LIVE_QA_REVERSE_READY guest=127.0.0.1:18753 host=127.0.0.1:18753'
}

live_qa_remove_reverse() {
    local before after
    [[ "$LIVE_QA_REVERSE_OWNED" == 1 ]] || return 0
    # Never remove another mapping, or a mapping on a different guest. An
    # unexpected loss of the ownership witness fails the run rather than using
    # --remove-all or deleting an unknown endpoint. The AVD is disposable.
    live_qa_guest "$LIVE_QA_REVERSE_OWNER" || return 1
    before=$(live_qa_reverse_list) || return 1
    live_qa_reverse_matches "$before" present || return 1
    timeout -k 2 8 adb -s "$LIVE_QA_REVERSE_OWNER" reverse --remove "$LIVE_QA_REVERSE_PORT" || return 1
    after=$(live_qa_reverse_list) || return 1
    live_qa_reverse_matches "$after" absent || return 1
    LIVE_QA_REVERSE_OWNED=0
    printf '%s\n' 'LIVE_QA_REVERSE_REMOVED exact_guest_port=18753'
}
