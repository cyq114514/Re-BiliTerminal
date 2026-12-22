#!/usr/bin/env bash
# Read-only-source CI: fence the disposable AVD before installing any app.
# A radio toggle or a post-launch preference cannot isolate the first Application.onCreate.
set -euo pipefail
[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted ]]
[[ ${1:-} == '' || ${1:-} == dash-fixture ]]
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
"${device[@]}" root
timeout 30 "${device[@]}" wait-for-device
"${device[@]}" shell id | grep -q 'uid=0('
fixture_port=0
[[ ${1:-} != dash-fixture ]] || fixture_port=18726
# shell-v1 on API19 does not reliably propagate the remote exit code. Require a marker.
# Isolate ALL app UIDs (incl. test processes), IPv4 and IPv6. Keep 10.0.2.2 TCP to the
# one fixture port only in the DASH lane; emulator DNS and public routes remain blocked.
guard=$(timeout 50 "${device[@]}" shell "sh -s $fixture_port" <<'GUEST' | tr -d '\r'
set -e
chain=REBILI_QA_OUT
for family in iptables ip6tables; do
    # If the kernel has no IPv6 stack at all there is no IPv6 path to isolate.
    if [ "$family" = ip6tables ] && [ ! -d /proc/sys/net/ipv6 ]; then continue; fi
    "$family" -N "$chain"
    "$family" -A "$chain" -o lo -j ACCEPT
    if [ "$family" = iptables ] && [ "$1" = 18726 ]; then
        "$family" -A "$chain" -p tcp -d 10.0.2.2 --dport 18726 -j ACCEPT
    fi
    "$family" -A "$chain" -j DROP
    "$family" -I OUTPUT 1 -j "$chain"
    # The jump must precede system allow rules; -S works on KitKat's iptables.
    # Only shell built-ins in the guest: old toolbox may not ship grep/head.
    output=$("$family" -S OUTPUT)
    first=
    while IFS= read -r rule; do
        case "$rule" in "-A OUTPUT "*) first=$rule; break ;; esac
    done <<EOF
$output
EOF
    [ "$first" = "-A OUTPUT -j $chain" ]
    rules=$("$family" -S "$chain")
    last=
    while IFS= read -r rule; do last=$rule; done <<EOF
$rules
EOF
    [ "$last" = "-A $chain -j DROP" ]
done
echo REBILI_OFFLINE_GUARD_OK
exit 0
GUEST
)
grep -Fxq REBILI_OFFLINE_GUARD_OK <<<"$guard" || {
    echo "::error::Could not verify complete AVD egress isolation; refusing to install/launch" >&2
    exit 1
}
echo "Verified clean offline emulator ($serial); loopback fixture port: $fixture_port"
