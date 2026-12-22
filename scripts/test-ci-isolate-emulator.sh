#!/usr/bin/env bash
# Offline shell-v1 regression: run the actual guest payload under sh with pure local
# stand-ins for both firewall commands. No adb, root, network or system rules used.
set -euo pipefail
cd "$(dirname "$0")"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
export TEST_TMP=$tmp
[[ -d /proc/sys/net/ipv6 ]] || { echo 'Needs Linux with an IPv6 stack to exercise both families.' >&2; exit 1; }
cat >"$tmp/run" <<'MOCK'
set -eu
iptables() { mock iptables "$@"; }
ip6tables() { mock ip6tables "$@"; }
sleep() { :; }
# Android 4.4 toolbox does not provide printf. Flag accidental use by the guest.
printf() { : >"$TEST_TMP/printf-used"; return 127; }
mock() {
    key="$*"
    echo "$key" >>"$TEST_TMP/calls"
    if [ "$key" = "ip6tables -I OUTPUT 1 -j REBILI_QA_OUT" ]; then
        case "$CASE" in
            once) if [ ! -e "$TEST_TMP/locked" ]; then
                      : >"$TEST_TMP/locked"; echo "Another app is currently holding the xtables lock" >&2; return 4
                  fi ;;
            forever) echo "Another app is currently holding the xtables lock" >&2; return 4 ;;
            other4) echo "unrelated resource error" >&2; return 4 ;;
            wrongcode) echo "Another app is currently holding the xtables lock" >&2; return 2 ;;
        esac
    fi
    case "$2:$3" in
        -S:OUTPUT)
            if [ "$CASE:$1" = "badorder:ip6tables" ]; then echo '-A OUTPUT -j ACCEPT'; fi
            echo '-A OUTPUT -j REBILI_QA_OUT' ;;
        -S:REBILI_QA_OUT)
            if [ "$CASE:$1" = "badtail:ip6tables" ]; then echo '-A REBILI_QA_OUT -j ACCEPT'
            else echo '-A REBILI_QA_OUT -j DROP'; fi ;;
    esac
    return 0
}
MOCK
sed -n "/<<'GUEST'/,/^GUEST$/{ /<<'GUEST'/d; /^GUEST$/d; p; }" ci-isolate-emulator.sh >>"$tmp/run"
marker=REBILI_OFFLINE_GUARD_OK
for CASE in once forever other4 wrongcode badorder badtail; do
    export CASE
    : >"$tmp/calls"
    if sh "$tmp/run" 18726 >"$tmp/out" 2>&1; then
        [[ $CASE == once ]]; grep -Fxq "$marker" "$tmp/out"
    else
        [[ $CASE != once ]]; ! grep -Fxq "$marker" "$tmp/out" || exit 1
    fi
    case $CASE in once) n=2;; forever) n=6;; *) n=1;; esac
    [[ $(grep -Fxc 'ip6tables -I OUTPUT 1 -j REBILI_QA_OUT' "$tmp/calls") == "$n" ]]
    [[ ! -e "$tmp/printf-used" ]]
    for family in iptables ip6tables; do
        [[ $(grep -Fxc "$family -N REBILI_QA_OUT" "$tmp/calls") == 1 ]]
    done
done
echo 'PASS: transient lock retry, bounded exhaustion, hard failures, no duplicate chain and dual-stack rule verification'
