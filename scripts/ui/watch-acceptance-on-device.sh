#!/usr/bin/env bash
# Only for a disposable Actions emulator; no account credentials or API mutations.
set -Eeuo pipefail
: "${UI_API:?}" "${UI_SHAPE:?}" "${UI_LABEL:?}" "${UI_APK_DIR:?}" "${UI_REPORT_DIR:?}"
[[ "${GITHUB_ACTIONS:-}" == true && "${UI_ACCEPTANCE_RUN:-}" == true ]] || exit 2
export ANDROID_SERIAL="${ANDROID_SERIAL:-emulator-5554}"
[[ "$ANDROID_SERIAL" =~ ^emulator-[0-9]+$ ]] || exit 2
# The first-launch onboarding baseline must remain unseeded; fence its guest
# first, including before the clean-install check (which can uninstall a package).
CI_EXPECTED_API="$UI_API" CI_PREFLIGHT_DIR="$UI_REPORT_DIR" bash scripts/ci-isolate-emulator.sh
PKG=com.RobinNotBad.BiliClient.re.test
LAUNCH="$PKG/com.RobinNotBad.BiliClient.LauncherDefault"
REPORT="$UI_REPORT_DIR"
mkdir -p "$REPORT"/{install,logcat}
out="$REPORT/acceptance-phase.tsv"
result() { printf '%s\t%s\t%s\n' "$1" "$2" "$3" | tee -a "$out"; }
trap 'result execution BLOCKED "Unexpected setup/runner error at line $LINENO."' ERR
: > "$out"
a() { timeout 45 adb -s "$ANDROID_SERIAL" "$@"; }
prop() { a shell getprop "$1" | tr -d '\r'; }
dump_activity() { a shell dumpsys activity activities | tr -d '\r'; }
capture() {
    local name="$1" path=/data/local/tmp/watch-acceptance-capture.png
    a shell screencap -p "$path" && a pull "$path" "$REPORT/install/$name.png"
}
if [[ "$(prop ro.kernel.qemu)" != 1 && "$(prop ro.boot.qemu)" != 1 ]]; then
    result emulator_boot BLOCKED "Not an emulator; refusing to touch app data."
    exit 2
fi
if [[ "$(prop sys.boot_completed)" != 1 || "$(prop ro.build.version.sdk)" != "$UI_API" ]]; then
    result emulator_boot BLOCKED "Guest did not boot or API did not match the matrix."
    exit 2
fi
{
    echo "api=$(prop ro.build.version.sdk)"
    echo "release=$(prop ro.build.version.release)"
    echo "fingerprint=$(prop ro.build.fingerprint)"
    a shell wm size
    a shell wm density
    a shell am get-config || true
} > "$REPORT/install/guest.txt"
if [[ "$UI_SHAPE" != legacy-phone ]]; then
    shape_pattern='(^|[-[:space:]])round([-[:space:]]|$)'
    if [[ "$UI_SHAPE" == square ]]; then shape_pattern='(^|[-[:space:]])notround([-[:space:]]|$)'; fi
    if ! grep -Eqi "$shape_pattern" "$REPORT/install/guest.txt"; then
        result shape BLOCKED "Runtime's round qualifier does not match the matrix; no mislabeled coverage."
        exit 2
    fi
fi
result emulator_boot PASS "Actual emulator, expected API and (for Wear) shape."
app=$(find "$UI_APK_DIR" -type f -name app-debug.apk -print -quit)
test_apk=$(find "$UI_APK_DIR" -type f -name app-debug-androidTest.apk -print -quit)
cp "$UI_APK_DIR/acceptance-build.txt" "$REPORT/install/"
[[ -n "$app" && -n "$test_apk" ]] || { result apk BLOCKED "Missing APK artifact."; exit 2; }
sha256sum "$app" "$test_apk" | sed -E 's@  .*/@  @' > "$REPORT/install/acceptance.sha256"
if ! cmp -s "$UI_APK_DIR/acceptance.sha256" "$REPORT/install/acceptance.sha256"; then
    # Sorting permits artifact download's directory layout to differ.
    if ! diff -u <(sort "$UI_APK_DIR/acceptance.sha256") <(sort "$REPORT/install/acceptance.sha256"); then
        result apk BLOCKED "The APK or test APK digest differs from the single build."
        exit 2
    fi
fi
result apk PASS "Same verified Debug and test APK digests in every lane."
a shell svc wifi disable
a shell svc data disable
a shell input keyevent 82 || true
a shell svc power stayon true || true
fresh_exit=0
over_exit=0
smoke_exit=0
external_exit=0
a logcat -c || true
if a uninstall "$PKG" > "$REPORT/install/uninstall.txt" 2>&1; then :; fi
if a shell pm path "$PKG" | grep -q '^package:'; then
    result fresh_install BLOCKED "Could not verify package absent before fresh install."
    exit 2
fi
if a install -t "$app" > "$REPORT/install/fresh-install.txt" 2>&1 &&
   grep -q Success "$REPORT/install/fresh-install.txt"; then
    result fresh_install PASS "Fresh package install, no preference preload."
else
    result fresh_install FAIL "adb install failed; see fresh-install.txt."
    exit 1
fi
if a shell am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -n "$LAUNCH" > "$REPORT/install/fresh-launch.txt" 2>&1; then
    for _ in $(seq 1 10); do
        dump_activity > "$REPORT/install/fresh-activity.txt"
        if grep -E '(mResumedActivity|topResumedActivity).*SetupUIActivity' "$REPORT/install/fresh-activity.txt" >/dev/null; then break; fi
        sleep 2
    done
fi
capture first-launch > "$REPORT/install/first-capture.txt" 2>&1 || true
a logcat -d -v threadtime > "$REPORT/logcat/clean-first-launch.txt" || true
if grep -Eq '(mResumedActivity|topResumedActivity).*SetupUIActivity' "$REPORT/install/fresh-activity.txt" && [[ -s "$REPORT/install/first-launch.png" ]]; then
    result first_onboarding PASS "Real launcher reached the untouched onboarding activity; screenshot recorded."
else
    result first_onboarding FAIL "Onboarding was not confirmed; see activity/logcat."
    fresh_exit=1
fi
a shell am force-stop "$PKG"
marker=watch-acceptance-reinstall-v1
if a shell "run-as $PKG sh -c 'echo $marker > acceptance-install.marker'" &&
   a install -r -t "$app" > "$REPORT/install/reinstall.txt" 2>&1 &&
   grep -q Success "$REPORT/install/reinstall.txt" &&
   [[ "$(a shell run-as "$PKG" cat acceptance-install.marker | tr -d '\r')" == "$marker" ]]; then
    result reinstall_data PASS "Same-build install -r retained a package-private marker; not a cross-version migration test."
else
    result reinstall_data FAIL "Same-build replacement or read-back failed."
    over_exit=1
fi
if [[ "$UI_SHAPE" == legacy-phone ]]; then
    OUT_DIR="$REPORT/external-mp4" EXPECTED_API="$UI_API" APP_ID="$PKG"         bash scripts/ui/external-mp4-fixture/run.sh > "$REPORT/install/external-mp4.txt" 2>&1 || external_exit=$?
    if (( external_exit == 0 )); then
        result offline_mp4 PASS "API 19 separate-UID URI grant/revoke/real decoded frame fixture."
    else
        result offline_mp4 FAIL "API 19 local playback fixture not completed; see external-mp4 evidence."
    fi
    result api19_shape_matrix NOT_TESTED "API 19 is a generic x86 device, not a Wear shape or ARM physical unit."
else
    bash scripts/ui/run-on-device.sh || smoke_exit=$?
    case "$smoke_exit" in
        0) result offline_watch_suite PASS "See JUnit for case-level pass/skip and captured routes." ;;
        1) result offline_watch_suite FAIL "Instrumented test reported a failure; inspect JUnit and logs." ;;
        *) result offline_watch_suite BLOCKED "Suite did not complete (exit $smoke_exit); inspect logs." ;;
    esac
    result picker_api28 NOT_TESTED "Existing full picker instrumentation is gated to API >= 29."
fi
result cross_version_upgrade NOT_TESTED "Only a same-APK replacement was tested; no old signed data imported."
result online_dash_live BLOCKED "Network disabled for this lane; no online DASH or 10-minute livestream evidence."
result account_social BLOCKED "No test account; no login, account mutations or protected content tested."
result screenshot_aesthetics REVIEW_REQUIRED "Captures require human/agent visual inspection; PNG existence is not an aesthetics pass."
trap - ERR
(( fresh_exit == 0 && over_exit == 0 && smoke_exit == 0 && external_exit == 0 ))
