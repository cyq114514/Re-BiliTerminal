#!/usr/bin/env bash
# Offline mock of the legacy shell's merged chatter + PTY CRLF.
set -euo pipefail
here="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
tmp="$(mktemp -d)"; trap 'rm -rf -- "$tmp"' EXIT
export TEST_HOME="$tmp" ANDROID_SERIAL=emulator-5556 TEST_PACKAGE=com.RobinNotBad.BiliClient.re.test
export PATH="$tmp:$PATH"
python3 - "$tmp/test.apk" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1], 'w') as z:
    z.writestr('lib/x86/libtest.so', b'fake-native')
PY
printf 'synthetic test data\n' >"$tmp/fixture.mp4"
cat >"$tmp/adb" <<'ADB'
#!/usr/bin/env bash
set -eu
[[ "$1 $2" == '-s emulator-5556' ]]; shift 2
case "$1:${2:-}:${3:-}" in
    shell:getprop:ro.kernel.qemu) echo 1 ;;
    shell:getprop:ro.build.version.sdk) echo 19 ;;
    shell:getprop:ro.product.cpu.abilist) : ;;
    shell:getprop:ro.product.cpu.abi) echo x86 ;;
    shell:getprop:ro.product.cpu.abi2) : ;;
    shell:pm:path) printf 'legacy note\r\npackage:/data/app/%s-1.apk\r\n' "$TEST_PACKAGE" ;;
    shell:*AB19_STORAGE*:*)
        case "${CASE:-}" in
            bad-storage) echo 'AB19_STORAGE=/etc' ;;
            duplicate) printf 'AB19_STORAGE=/sdcard\nAB19_STORAGE=/storage/emulated/0\n' ;;
            fallback) printf 'note\r\nAB19_STORAGE=/sdcard\r\n' ;;
            *) printf 'note\r\nAB19_STORAGE=/storage/emulated/legacy\r\n' ;;
        esac ;;
    shell:*AB19_RESERVED*:*)
        printf 'shell note\r\n'
        if [[ "${CASE:-}" == occupied ]]; then echo AB19_RESERVED=no
        else echo AB19_RESERVED=yes; fi ;;
    shell:svc:*) : ;;
    push:*) printf '%s\n' "$3" >"$TEST_HOME/push" ;;
    pull:/data/app/*apk:*)
        if [[ "${CASE:-}" == mismatched-apk ]]; then echo bad >"$3"
        else cp "$TEST_HOME/test.apk" "$3"; fi ;;
    pull:*/video.mp4:*) cp "$TEST_HOME/fixture.mp4" "$3" ;;
    *) printf 'Unexpected mock command\n' >&2; exit 9 ;;
esac
ADB
chmod +x "$tmp/adb"
call() { bash "$here/fixture.sh" seed "$tmp/test.apk" "$TEST_PACKAGE" "$tmp/fixture.mp4"; }
call >"$tmp/result"
grep -Fx "/storage/emulated/legacy/Android/media/$TEST_PACKAGE/AB19-FIXTURE/video.mp4" "$tmp/push"
CASE=fallback call >"$tmp/result"
grep -Fx "/sdcard/Android/media/$TEST_PACKAGE/AB19-FIXTURE/video.mp4" "$tmp/push"
for case in bad-storage duplicate occupied mismatched-apk; do
    rm "$tmp/push" 2>/dev/null || true
    if CASE="$case" call >"$tmp/result" 2>&1; then echo "Should have refused $case"; exit 1; fi
    [[ ! -e "$tmp/push" ]]
    grep -q '^AB19:' "$tmp/result"
done
echo '6 fixture marker scenarios passed'
