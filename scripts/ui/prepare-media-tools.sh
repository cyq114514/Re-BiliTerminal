#!/usr/bin/env bash
# Hosted Standard media prerequisites only; never starts or touches a guest.
set -Eeuo pipefail
umask 077

if [[ "$#" != 1 || ( "$1" != provision && "$1" != verify ) ]]; then
    printf '%s\n' 'CI_MEDIA_TOOLS invalid invocation; instrumentation=NOT_RUN' >&2
    exit 2
fi
mode=$1
phase=BEFORE_APK
if [[ "$mode" == provision ]]; then phase=BEFORE_AVD; fi
# The receipt is independent of ui-report's strict pre-APK failure namespace.
# Never use a checkout-controlled path or reuse a previous attempt's report.
# Keep the original Standard caller separate. The diagnostic admission has
# its own exact repository, event/PR, job, branch and device contract.
standard_subject=false
sort_subject=false
if [[ "${GITHUB_JOB:-}" == ui-smoke && -n "${GITHUB_REPOSITORY:-}" &&
      "${GITHUB_WORKFLOW_REF:-}" == "$GITHUB_REPOSITORY/.github/workflows/ci.yml@"?* ]]; then
    standard_subject=true
elif [[ "${GITHUB_JOB:-}" == sort-repro ]] &&
     python3 -B "${BASH_SOURCE[0]%/*}/sort_repro_subject.py"; then
    sort_subject=true
fi
if [[ "${GITHUB_ACTIONS:-}" != true || "${RUNNER_ENVIRONMENT:-}" != github-hosted ||
      ( "$standard_subject" != true && "$sort_subject" != true ) ||
      "${RUNNER_TEMP:-}" != /* ||
      ! -d "$RUNNER_TEMP" || ! "${GITHUB_SHA:-}" =~ ^[0-9a-f]{40}$ || ! "${GITHUB_RUN_ID:-}" =~ ^[1-9][0-9]{0,19}$ ||
      ! "${GITHUB_RUN_ATTEMPT:-}" =~ ^[1-9][0-9]{0,9}$ ]]; then
    printf '%s\n' 'CI_MEDIA_TOOLS refused unbound Standard hosted invocation; instrumentation=NOT_RUN' >&2
    exit 2
fi
case "${UI_DEVICE_ID:-}" in
    small-phone) required=(ffmpeg) ;;
    round-watch) required=(ffmpeg ffprobe) ;;
    square-watch)
        # Reuse exactly the existing checkout-bound visual-audit predicate.
        # A definite no only needs ffprobe; an ambiguous failure is conservative.
        audit=0
        if [[ "${UI_ACCEPTANCE_RUN:-false}" != true ]]; then
            python3 -B "${BASH_SOURCE[0]%/*}/prepare-matrix.py" --check-watch-regression >/dev/null 2>&1 || audit=$?
        fi
        if [[ "$audit" == 1 ]]; then required=(ffprobe)
        else required=(ffmpeg ffprobe); fi
        ;;
    *) printf '%s\n' 'CI_MEDIA_TOOLS unknown or unnecessary media profile; instrumentation=NOT_RUN' >&2; exit 2 ;;
esac
report="$RUNNER_TEMP/rebili-ui-media-tools-$GITHUB_RUN_ID-$GITHUB_RUN_ATTEMPT-$UI_DEVICE_ID"
line() {
    printf 'CI_MEDIA_TOOLS run=%s attempt=%s sha=%s device=%s phase=%s stage=%s outcome=%s rc=%s instrumentation=NOT_RUN\n' \
        "$GITHUB_RUN_ID" "$GITHUB_RUN_ATTEMPT" "$GITHUB_SHA" "$UI_DEVICE_ID" "$1" "$2" "$3" "$4"
}
refuse() {
    # A stale/unowned directory must not be rewritten to appear fresh.
    line "$phase" "$1" FIXTURE_FAIL 2 >&2
    exit 2
}
expected() {
    line BEFORE_AVD START REQUIRED 0
    if [[ "$1" == installed ]]; then
        line BEFORE_AVD APT_UPDATE START 0
        line BEFORE_AVD APT_UPDATE COMPLETE 0
        line BEFORE_AVD APT_DOWNLOAD START 0
        line BEFORE_AVD APT_DOWNLOAD COMPLETE 0
        line BEFORE_AVD APT_INSTALL START 0
        line BEFORE_AVD APT_INSTALL COMPLETE 0
    fi
    local tool
    for tool in "${required[@]}"; do line BEFORE_AVD "VERIFY_${tool^^}" VERIFIED_BINARY 0; done
    line BEFORE_AVD END READY_FOR_NEXT_STAGE 0
}
if [[ "$mode" == provision ]]; then
    mkdir -m 700 -- "$report" 2>/dev/null || refuse FRESH_REPORT
    receipt="$report/before-avd.txt"
else
    [[ -d "$report" && ! -L "$report" && -O "$report" ]] || refuse HOST_RECEIPT
    shopt -s nullglob dotglob
    files=("$report"/*)
    previous="$report/before-avd.txt"
    [[ "${#files[@]}" == 1 && "${files[0]}" == "$previous" &&
       -f "$previous" && ! -L "$previous" && -O "$previous" ]] || refuse HOST_RECEIPT
    # Exact current subject, required-tool set, terminal and ordering. A
    # successful prior receipt never substitutes for the current binary checks.
    [[ "$(wc -c < "$previous")" -le 4096 ]] || refuse HOST_RECEIPT
    if ! cmp -s "$previous" <(expected installed) && ! cmp -s "$previous" <(expected present); then
        refuse HOST_RECEIPT
    fi
    receipt="$report/before-apk.txt"
fi
( set -o noclobber; : > "$receipt" ) 2>/dev/null || refuse FRESH_RECEIPT
emit() { line "$phase" "$@" | tee -a "$receipt"; }
fail() { emit "$1" FIXTURE_FAIL "$2"; exit 2; }
resolve() {
    local path
    path=$(type -P "$1") || return 1
    [[ "$path" = /* && -f "$path" && -x "$path" ]] || return 1
    printf '%s\n' "$path"
}
present() { resolve "$1" >/dev/null; }
check_tool() {
    local tool=$1 stage="VERIFY_${1^^}" path version rc
    if ! path=$(resolve "$tool"); then fail "$stage" 127; fi
    if version=$(timeout -k 2 10 "$path" -version 2>/dev/null); then
        [[ "${version%%$'\n'*}" == "$tool version "* ]] || fail "$stage" 2
    else
        rc=$?
        fail "$stage" "$rc"
    fi
    emit "$stage" VERIFIED_BINARY 0
}

# Do not echo raw APT text (mirror URLs may contain credentials). Capture at
# most the first/last 64 KiB in the classifier, and keep only fixed hints.
# A hint is not a root-cause classification or permission to retry a test.
apt_log=
cleanup_apt_log() { [[ -z "$apt_log" ]] || rm -f -- "$apt_log"; }
trap cleanup_apt_log EXIT
apt_hints() {
    python3 -B - "$apt_log" <<'PY'
import os
import re
import sys
with open(sys.argv[1], "rb") as fp:
    size = os.fstat(fp.fileno()).st_size
    raw = fp.read(65536)
    if size > 65536:
        fp.seek(max(65536, size - 65536))
        raw += b"\n" + fp.read(65536)
text = raw.decode("utf-8", "replace")
patterns = (
    ("FETCH", r"(?m)^(?:Get:|Fetched )"),
    ("UNPACK", r"(?m)^Unpacking "),
    ("CONFIGURE", r"(?m)^Setting up "),
    ("LOCK_HINT", r"(?im)^(?:E:.*(?:could not get lock|unable to acquire.*lock)|.*is held by process )"),
    ("TRANSPORT_HINT", r"(?im)^(?:Err:|E: Failed to fetch|.*Temporary failure resolving|.*Connection timed out)"),
    ("SIGNATURE_HINT", r"(?im)^(?:.*NO_PUBKEY|E:.*(?:not signed|unauthenticated)|.*Hash Sum mismatch)"),
    ("RESOLUTION_HINT", r"(?im)^E:.*(?:Unable to locate package|unmet dependencies|held broken packages)"),
    ("ARCHIVE_HINT", r"(?im)^E:.*(?:missing|Unable to fetch some archives)"),
    ("DPKG_HINT", r"(?im)^(?:dpkg: error|E: Sub-process /usr/bin/dpkg)"),
    ("DISK_HINT", r"(?im)^.*(?:No space left on device|not enough free space)"),
)
flags = [name for name, pattern in patterns if re.search(pattern, text)]
if not flags:
    flags = ["NO_OUTPUT"] if not text.strip() else ["OTHER_OUTPUT"]
if size > 131072:
    flags.append("PARTIAL_LOG")
print(",".join(flags))
PY
}
clock_seconds() {
    python3 -B -c 'import time; print(time.monotonic_ns() // 1_000_000_000)'
}
apt_stage() {
    local stage=$1 limit=$2 rc=0 hints
    shift 2
    emit "$stage" START 0
    local logfile="$report/.apt-output"
    ( set -o noclobber; : > "$logfile" ) 2>/dev/null || fail "$stage" 2
    apt_log="$logfile"
    # The privileged timeout still reaches APT and its package-manager children.
    # Same configured distro repositories and default authenticated packages,
    # no added provider or missing/unauthenticated archive allowance.
    # Keep the hosted runner's configured Acquire retries/transport timeouts:
    # overriding them can delay its mirror failover (each retry uses the same URI).
    # See actions/runner-images configure-apt.sh at ubuntu26/20261220.41.
    # Our independent stage and total package deadlines still apply unchanged.
    sudo -n timeout -k 5 "$limit" env LC_ALL=C DEBIAN_FRONTEND=noninteractive apt-get \
        -o DPkg::Lock::Timeout=20 -o Acquire::AllowInsecureRepositories=false \
        -o APT::Get::AllowUnauthenticated=false "$@" > "$apt_log" 2>&1 || rc=$?
    hints=$(apt_hints 2>/dev/null) || hints=UNAVAILABLE
    # Never print unrecognized or arbitrary diagnostic output.
    local flag="FETCH|UNPACK|CONFIGURE|LOCK_HINT|TRANSPORT_HINT|SIGNATURE_HINT|RESOLUTION_HINT|ARCHIVE_HINT|DPKG_HINT|DISK_HINT|NO_OUTPUT|OTHER_OUTPUT|PARTIAL_LOG|UNAVAILABLE"
    if [[ ! "$hints" =~ ^($flag)(,($flag))*$ ]]; then hints=UNAVAILABLE; fi
    if ! cleanup_apt_log; then fail APT_LOG_CLEANUP 2; fi
    apt_log=
    printf 'CI_MEDIA_APT_HINT phase=BEFORE_AVD stage=%s hints=%s cause=UNVERIFIED\n' "$stage" "$hints"
    if (( rc != 0 )); then
        # Persist only public fixed hints on red; successful readiness receipts
        # remain deterministic and the pre-APK verifier never accepts a red.
        printf 'CI_MEDIA_APT_HINT phase=BEFORE_AVD stage=%s hints=%s cause=UNVERIFIED\n' "$stage" "$hints" >> "$receipt"
        fail "$stage" "$rc"
    fi
    emit "$stage" COMPLETE 0
}
remaining_package_seconds() {
    local now
    now=$(clock_seconds) || return 2
    [[ "$now" =~ ^[0-9]{1,12}$ ]] || return 2
    # Floor the monotonic clock and leave one second for rounding.
    if (( now < package_start || now >= package_deadline - 1 )); then return 124; fi
    printf '%s\n' "$((package_deadline - now - 1))"
}

emit START REQUIRED 0
missing=false
for tool in "${required[@]}"; do present "$tool" || missing=true; done
if [[ "$mode" == provision && "$missing" == true ]]; then
    apt_stage APT_UPDATE 180 update -q
    # Preserve the original 180s total package-operation budget. Allow at
    # most 150s for downloading, reserving roughly 30s for local unpack/configure;
    # a fast transfer leaves the remaining budget available to installation.
    # No repeat of update/download/install or extra wall-clock allowance.
    package_start=$(clock_seconds) || fail APT_BUDGET 2
    [[ "$package_start" =~ ^[0-9]{1,12}$ ]] || fail APT_BUDGET 2
    package_deadline=$((package_start + 180))
    download_limit=$(remaining_package_seconds) || fail APT_BUDGET "$?"
    if (( download_limit > 150 )); then download_limit=150; fi
    apt_stage APT_DOWNLOAD "$download_limit" -q -y --no-install-recommends --no-remove --download-only install ffmpeg
    install_limit=$(remaining_package_seconds) || fail APT_BUDGET "$?"
    apt_stage APT_INSTALL "$install_limit" -q -y --no-install-recommends --no-remove --no-download install ffmpeg
fi
for tool in "${required[@]}"; do check_tool "$tool"; done
# Binary readiness is not playback, fixture content, or a device verdict.
emit END READY_FOR_NEXT_STAGE 0
