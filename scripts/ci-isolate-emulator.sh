#!/usr/bin/env bash
# Read-only-source CI: fence the disposable AVD before installing any app.
# A radio toggle or a post-launch preference cannot isolate the first Application.onCreate.
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted ]]
(( $# == 0 )) || [[ $# == 1 && $1 == dash-fixture ]]
serial=$(adb get-serialno)
[[ $serial =~ ^emulator-[0-9]+$ ]]
device=(adb -s "$serial")
prop() { "${device[@]}" shell getprop "$1" | tr -d '\r'; }
[[ $(prop ro.kernel.qemu) == 1 || $(prop ro.boot.qemu) == 1 ]]
apps=$("${device[@]}" shell pm list packages | tr -d '\r')
grep -Fxq package:android <<<"$apps"
if grep -Eq '^package:com\.RobinNotBad\.BiliClient(\.|$)' <<<"$apps"; then
  echo "::error::QA image is not clean; refusing to start the application" >&2
  exit 1
fi

# Permission is used ONLY to add an egress fence in a fresh emulator. Never flush netd
# chains, disable SELinux, change TLS trust or touch the host/physical device firewall.
# A newly booted adbd can close the root transport. Retry only this error,
# once on the pinned serial, before creating any firewall state.
if ! root_msg=$(timeout 15 "${device[@]}" root 2>&1); then
    if [[ $root_msg != 'adb: unable to connect for root: closed' ]]; then
        echo "::error::adb root failed; refusing to install/launch" >&2
        exit 1
    fi
    # Preserve a sanitized first-attempt reason even if the one retry succeeds.
    echo "::notice::ADB_ROOT_TRANSPORT_CLOSED attempt=1 max_attempts=2; no application installed or tested" >&2
    sleep 1
    timeout 30 "${device[@]}" wait-for-device
    if ! timeout 15 "${device[@]}" root >/dev/null 2>&1; then
        echo "::error::ADB_ROOT_RETRY_FAILED attempt=2 max_attempts=2; refusing to install/launch" >&2
        exit 1
    fi
fi
timeout 30 "${device[@]}" wait-for-device
"${device[@]}" shell id | grep -q 'uid=0('
fixture_port=0
[[ ${1:-} != dash-fixture ]] || fixture_port=18726
# shell-v1 on API19 does not reliably propagate the remote exit code. Require a marker.
# Isolate ALL app UIDs (incl. test processes), IPv4 and IPv6. Keep 10.0.2.2 TCP to the
# one fixture port only in the DASH lane; emulator DNS and public routes remain blocked.
# shell-v1 does not carry stdin/exit status like a local process. Deliver the
# entire guard first, then run it with the guest shell without an interactive stream.
work=$(mktemp -d -t rebili-fence.XXXXXXXX)
guest_dir="/data/local/tmp/${work##*/}"
guest_ready=false
cleanup() {
    if [[ $guest_ready == true ]]; then
        timeout 5 "${device[@]}" shell "rm -f '$guest_dir/fence.sh'; rmdir '$guest_dir'" >/dev/null 2>&1 || :
    fi
    rm -rf "$work"
}
trap cleanup EXIT
cat >"$work/fence.sh" <<'GUEST'
set -e
# KitKat cannot rely on iptables -w. Android netd also configures the fresh
# guest: retry only a reported xtables lock, and only the individual operation.
xt() {
    xt_tries=0
    while :; do
        if xt_msg=$("$@" 2>&1); then
            # KitKat toolbox/mksh may have no printf. Nonempty stdout here
            # is iptables -S output (-P/-N/-A rules), never an echo option.
            [ -z "$xt_msg" ] || echo "$xt_msg"
            return 0
        else
            xt_rc=$?
        fi
        xt_tries=$((xt_tries + 1))
        case "$xt_rc:$xt_msg" in
            4:*"holding the xtables lock"*|4:*"xtables lock"*"Resource temporarily unavailable"*)
                if [ "$xt_tries" -lt 6 ]; then sleep 1 || return 1; continue; fi ;;
        esac
        echo "REBILI_XT_RC=$xt_rc" >&2
        return "$xt_rc"
    done
}
chain=REBILI_QA_OUT
for family in iptables ip6tables; do
    # If the kernel has no IPv6 stack at all there is no IPv6 path to isolate.
    if [ "$family" = ip6tables ] && [ ! -d /proc/sys/net/ipv6 ]; then continue; fi
    echo "REBILI_PHASE=${family}:create"
    xt "$family" -N "$chain"
    echo "REBILI_PHASE=${family}:rules"
    xt "$family" -A "$chain" -o lo -j ACCEPT
    if [ "$family" = iptables ] && [ "$1" = 18726 ]; then
        xt "$family" -A "$chain" -p tcp -d 10.0.2.2 --dport 18726 -j ACCEPT
    fi
    xt "$family" -A "$chain" -j DROP
    xt "$family" -I OUTPUT 1 -j "$chain"
    # The jump must precede system allow rules; -S works on KitKat's iptables.
    # Only shell built-ins in the guest: old toolbox may not ship grep/head.
    echo "REBILI_PHASE=${family}:verify"
    output=$(xt "$family" -S OUTPUT)
    first=
    while IFS= read -r rule; do
        case "$rule" in "-A OUTPUT "*) first=$rule; break ;; esac
    done <<EOF
$output
EOF
    [ "$first" = "-A OUTPUT -j $chain" ]
    rules=$(xt "$family" -S "$chain")
    # The terminal DROP alone is not proof: verify the complete allowlist as read
    # back, including order and absence of an unexpected earlier ACCEPT. Old and
    # new xtables may spell a single address with /32 and/or the implicit tcp module.
    step=0
    while IFS= read -r rule; do
        case "$step:$rule" in
            "0:-N $chain") step=1 ;;
            "0:-A $chain -o lo -j ACCEPT"|"1:-A $chain -o lo -j ACCEPT")
                if [ "$family:$1" = iptables:18726 ]; then step=2; else step=3; fi ;;
            "2:-A $chain -d 10.0.2.2/32 -p tcp -m tcp --dport 18726 -j ACCEPT"|\
            "2:-A $chain -d 10.0.2.2 -p tcp -m tcp --dport 18726 -j ACCEPT"|\
            "2:-A $chain -d 10.0.2.2/32 -p tcp --dport 18726 -j ACCEPT"|\
            "2:-A $chain -d 10.0.2.2 -p tcp --dport 18726 -j ACCEPT") step=3 ;;
            "3:-A $chain -j DROP") step=4 ;;
            *) exit 1 ;;
        esac
    done <<EOF
$rules
EOF
    [ "$step" = 4 ]
done
echo REBILI_OFFLINE_GUARD_OK
exit 0
GUEST
if ! timeout 10 "${device[@]}" shell "umask 077; mkdir '$guest_dir' && echo REBILI_PRIVATE_DIR_OK" |
        tr -d '\r' | grep -Fxq REBILI_PRIVATE_DIR_OK; then
    echo "::error::Could not create the private guard directory; refusing to install/launch" >&2; exit 1
fi
guest_ready=true
timeout 10 "${device[@]}" push "$work/fence.sh" "$guest_dir/fence.sh" >/dev/null
adb_rc=0
timeout 50 "${device[@]}" shell "/system/bin/sh '$guest_dir/fence.sh' $fixture_port; echo REBILI_GUEST_EXIT=\$?" \
    >"$work/guest.out" 2>&1 || adb_rc=$?
tr -d '\r' <"$work/guest.out" >"$work/result"
if [[ $adb_rc != 0 ]] || ! grep -Fxq REBILI_OFFLINE_GUARD_OK "$work/result" ||
        ! grep -Fxq REBILI_GUEST_EXIT=0 "$work/result"; then
    # Emit only fixed stage identifiers and numeric exit codes, never raw guest output.
    grep -E '^REBILI_(PHASE=(ip6tables|iptables):(create|rules|verify)|(GUEST_EXIT|XT_RC)=[0-9]{1,3})$' "$work/result" >&2 || :
    echo "::error::AVD egress fence not verified (adb=$adb_rc); refusing to install/launch" >&2
    exit 1
fi
echo "Verified clean offline emulator ($serial); loopback fixture port: $fixture_port"
