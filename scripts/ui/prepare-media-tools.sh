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
if [[ "${GITHUB_ACTIONS:-}" != true || "${RUNNER_ENVIRONMENT:-}" != github-hosted ||
      "${GITHUB_JOB:-}" != ui-smoke || -z "${GITHUB_REPOSITORY:-}" ||
      "${GITHUB_WORKFLOW_REF:-}" != "$GITHUB_REPOSITORY/.github/workflows/ci.yml@"?* ||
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

emit START REQUIRED 0
missing=false
for tool in "${required[@]}"; do present "$tool" || missing=true; done
if [[ "$mode" == provision && "$missing" == true ]]; then
    # Same distro package as Indexed DASH/Watch. One bounded update and install;
    # the existing APT transport retry option is not a device/test retry.
    # Run timeout under sudo so termination reaches the privileged package job.
    emit APT_UPDATE START 0
    if sudo -n timeout -k 5 180 apt-get -o Acquire::Retries=3 update -qq; then
        emit APT_UPDATE COMPLETE 0
    else
        fail APT_UPDATE "$?"
    fi
    emit APT_INSTALL START 0
    if sudo -n timeout -k 5 180 apt-get -o Acquire::Retries=3 install -y -qq ffmpeg; then
        emit APT_INSTALL COMPLETE 0
    else
        fail APT_INSTALL "$?"
    fi
fi
for tool in "${required[@]}"; do check_tool "$tool"; done
# Binary readiness is not playback, fixture content, or a device verdict.
emit END READY_FOR_NEXT_STAGE 0
