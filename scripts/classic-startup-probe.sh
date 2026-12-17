#!/usr/bin/env bash
# Run the same signed APK and harness on a fresh hosted, anonymous emulator.
set -euo pipefail
mkdir -p probe-evidence
(
  cd experiment-input
  sha256sum -c SHA256SUMS.txt
  test "$(cat SOURCE-COMMIT.txt)" = 12b79a664f8366b512df2f07b98c313f6b5f2404
)
app=com.RobinNotBad.BiliClient.re.classiclab
testpkg="$app.test/androidx.test.runner.AndroidJUnitRunner"
candidate_cert="$(bash scripts/verify-classic-lab-release.sh --v1-cert experiment-input/Re-BiliClassic-Lab-Release.apk)"
harness_cert="$(bash scripts/verify-classic-lab-release.sh --v1-cert experiment-harness/ClassicLab-Release-AndroidTest.apk)"
test "$candidate_cert" = "$harness_cert"
adb install -r experiment-input/Re-BiliClassic-Lab-Release.apk
adb install -r experiment-harness/ClassicLab-Release-AndroidTest.apk
capture() {
  # Never persist raw logcat or free-text exception messages.
  local name="$1"
  adb logcat -b main -b system -b crash -d -v brief 2>/dev/null \
    | python3 -c '
import re,sys
prefix = re.compile(r"^\s*(?:[A-Z]/[^\s(]+\(\s*\d+\):\s*)?")
frame = re.compile(r"^\s*at\s+([A-Za-z_$][\w.$]*\.[\w$<>]+)\(([A-Za-z0-9_]+\.java(?::\d+)?|Native Method|Unknown Source)\)")
error = re.compile(r"^(?:Caused by:\s*)?([A-Za-z_$][\w.$]+(?:Exception|Error))(?=\s|:|$)")
missing = re.compile(r"(?:Failed resolution of: |Didnt find class \\?\")([A-Za-z0-9_$./;]+)")
for line in sys.stdin:
    line = prefix.sub("",line.rstrip())
    if "FATAL EXCEPTION" in line:
        print("FATAL EXCEPTION (type/stack only)")
    f=frame.match(line)
    if f: print("  at "+f.group(1)+"("+f.group(2)+")")
    t=error.match(line.strip())
    if t:
        print(t.group(1))
        x=missing.search(line)
        if x: print("  missing class "+x.group(1))
' > "probe-evidence/${name}-crash-types.txt" || true
}
adb logcat -c || true
set +e
adb shell am instrument -w -r -e class com.RobinNotBad.BiliClient.classic.diag.ClassicInterruptedDeviceTest#seed "$testpkg" | tee probe-evidence/seed.txt
seed_rc=${PIPESTATUS[0]}
set -e
capture instrumentation
adb logcat -c || true
adb shell am force-stop "$app"
adb shell am start -W -n "$app/com.RobinNotBad.BiliClient.LauncherDefault" | tee probe-evidence/launch.txt || true
sleep 4
capture launcher
test "$seed_rc" -eq 0
grep -Eq '^OK \(1 test\)' probe-evidence/seed.txt
