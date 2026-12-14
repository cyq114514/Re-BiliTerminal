#!/usr/bin/env bash
# Offline A/B evidence helper for clean stock API19 emulators only.
set -euo pipefail
die() { echo "AB19: $*" >&2; exit 2; }
fixture() {
    local target="$1"
    [[ ! -e "$target" ]] || die "Refusing to overwrite fixture"
    ffmpeg -nostdin -hide_banner -loglevel error \
      -f lavfi -i 'color=magenta:s=160x120:r=10:d=2' \
      -f lavfi -i 'color=cyan:s=160x120:r=10:d=2' \
      -f lavfi -i 'sine=frequency=587:sample_rate=44100:duration=24' \
      -filter_complex '[0:v][1:v]concat=n=2:v=1:a=0,loop=loop=5:size=40:start=0,setpts=N/(10*TB)[v]' -map '[v]' -map 2:a \
      -c:v libx264 -profile:v baseline -level:v 3.0 -pix_fmt yuv420p -c:a aac \
      -ar 44100 -ac 1 -movflags +faststart "$target"
}
apk_abis() {
    python3 - "$1" <<'PY'
import sys, zipfile
with zipfile.ZipFile(sys.argv[1]) as z:
    libs = sorted({name.split('/')[1] for name in z.namelist()
                   if name.startswith('lib/') and name.endswith('.so')})
    if not libs:
        raise SystemExit("No packaged native ABI; not a valid comparison APK")
    print(" ".join(libs))
PY
}
serial() {
    : "${ANDROID_SERIAL:?Set a disposable emulator-NNNN}"
    [[ "$ANDROID_SERIAL" =~ ^emulator-[0-9]+$ ]] || die "Refusing non-emulator serial"
    ADB=(adb -s "$ANDROID_SERIAL")
    [[ "$(prop ro.kernel.qemu)" == 1 ]] || die "Target isn't a virtual emulator"
    [[ "$(prop ro.build.version.sdk)" == 19 ]] || die "Expected stock Android API 19"
}
prop() { timeout 5s "${ADB[@]}" shell getprop "$1" | tr -d '\r'; }
pkg_check() { [[ "$1" =~ ^[A-Za-z][A-Za-z0-9_.]+$ ]] || die "Invalid package"; }
# Legacy adb shell shares the PTY for diagnostics and stdout. Match only our
# bounded marker line; never infer a path from arbitrary output.
device_marker() {
    local key="$1" body="$2"
    timeout --kill-after=1s 5s "${ADB[@]}" shell "$body" 2>/dev/null |
        python3 -c '
import re, sys
key = sys.argv[1].encode("ascii") + b"="
raw = sys.stdin.buffer.read(4097)
lines = [line.strip(b" \r\t") for line in raw.split(b"\n")]
matches = [line[len(key):] for line in lines if line.startswith(key)]
if len(raw) > 4096 or len(matches) != 1 or not re.fullmatch(rb"[/A-Za-z0-9_,-]+", matches[0]):
    sys.exit(f"AB19: {sys.argv[1]} invalid marker (bytes={len(raw)}, matches={len(matches)})")
print(matches[0].decode("ascii"))
' "$key"
}
root_dir() {
    local storage
    # Android 4.4 images may not expose a standalone printf executable.
    storage="$(device_marker AB19_STORAGE 'if [ -n "$EXTERNAL_STORAGE" ]; then s="$EXTERNAL_STORAGE"; elif [ -d /sdcard ]; then s=/sdcard; else s=UNAVAILABLE; fi; if [ -d "$s" ] && [ -w "$s" ]; then echo "AB19_STORAGE=$s"; else echo AB19_STORAGE=UNAVAILABLE; fi')" ||
        die "External storage marker not received"
    case "$storage" in
        /sdcard|/mnt/sdcard|/storage/sdcard0|/storage/emulated/legacy|/storage/emulated/0|/mnt/shell/emulated/0) ;;
        *) die "Expected a writable stock primary external-storage alias" ;;
    esac
    printf '%s/Android/media/%s/AB19-FIXTURE' "$storage" "$1"
}
verify_installed() (
    local artifact="$1" pkg="$2" require_abi="$3" tmp
    serial
    pkg_check "$pkg"
    if [[ "$require_abi" == app ]]; then
        device_abis="$(prop ro.product.cpu.abilist)"
        if [[ -z "$device_abis" ]]; then device_abis="$(prop ro.product.cpu.abi),$(prop ro.product.cpu.abi2)"; fi
        apk="$(apk_abis "$artifact")"
        match=0; for abi in $apk; do [[ ",$device_abis," != *",$abi,"* ]] || match=1; done
        printf 'Device ABI: %s; APK ABI: %s\n' "$device_abis" "$apk"
        (( match )) || die "ABI mismatch; not a valid comparison and no seed written"
    fi
    tmp="$(mktemp -d)"; trap 'rm -rf -- "$tmp"' EXIT
        here="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")" && pwd)"
        if ! installed="$(timeout --kill-after=1s 5s "${ADB[@]}" shell pm path "$pkg" 2>/dev/null \
                | python3 "$here/installed-apk-path.py" "$pkg")"; then
            die "Installed APK path not identified"
        fi
        timeout 30s "${ADB[@]}" pull "$installed" "$tmp/installed.apk" >/dev/null
        cmp -s "$artifact" "$tmp/installed.apk" || die "Installed APK does not match the selected artifact"
    printf 'Verified installed APK bytes: '; sha256sum "$artifact"
)
case "${1:-}" in
    fixture) [[ "$#" == 2 ]] || die "fixture <absent-output.mp4>"; fixture "$2" ;;
    apk)
        [[ "$#" == 2 && -f "$2" ]] || die "apk <apk-file>"
        printf 'APK SHA256: '; sha256sum "$2"
        printf 'APK packaged ABIs: %s\n' "$(apk_abis "$2")"
        if command -v aapt >/dev/null; then aapt dump badging "$2" | grep -E "^(package:|sdkVersion:|native-code:)"; fi
        ;;
    verify-installed)
        [[ "$#" == 4 && -f "$2" && ( "$4" == app || "$4" == test ) ]] || die "verify-installed <apk> <installed-package> <app|test>"
        verify_installed "$2" "$3" "$4"
        ;;
    seed)
        [[ "$#" == 4 && -f "$2" && -f "$4" ]] || die "seed <apk-file> <installed-package> <fixture.mp4>"
        serial
        pkg="$3"; pkg_check "$pkg"
        verify_installed "$2" "$pkg" app
        tmp="$(mktemp -d)"; trap 'rm -rf -- "$tmp"' EXIT
        dest="$(root_dir "$pkg")"
        # Atomic leaf reservation; never upload into an existing fixture.
        reserved="$(device_marker AB19_RESERVED "if mkdir -p '${dest%/*}' && mkdir '$dest'; then echo AB19_RESERVED=yes; else echo AB19_RESERVED=no; fi")" ||
            die "Fixture reservation did not return its marker"
        [[ "$reserved" == yes ]] || die "Fixture already exists or is not writable; use a clean device"
        timeout 5s "${ADB[@]}" shell svc wifi disable
        timeout 5s "${ADB[@]}" shell svc data disable
        timeout 20s "${ADB[@]}" push "$4" "$dest/video.mp4"
        timeout 15s "${ADB[@]}" pull "$dest/video.mp4" "$tmp/seeded.mp4" >/dev/null
        cmp -s "$4" "$tmp/seeded.mp4" || die "Fixture transfer mismatch"
        sha256sum "$2" "$4"
        printf 'Seeded byte-identical local clip at %s/video.mp4\n' "$dest"
        ;;
    snapshot)
        [[ "$#" == 4 ]] || die "snapshot <package> <output-directory> <label>"
        serial
        pkg="$2"; pkg_check "$pkg"
        [[ "$4" =~ ^[a-zA-Z0-9_-]+$ ]] || die "Invalid snapshot label"
        path="$(root_dir "$pkg")"
        present="$(device_marker AB19_PRESENT "if [ -f '$path/video.mp4' ]; then echo AB19_PRESENT=yes; else echo AB19_PRESENT=no; fi")" ||
            die "Fixture presence marker not received"
        [[ "$present" == yes ]] || die "Expected a seeded emulator"
        mkdir -p "$3"
        [[ ! -e "$3/$4.png" && ! -e "$3/$4.xml" ]] || die "Refusing to overwrite evidence"
        timeout 5s "${ADB[@]}" exec-out screencap -p >"$3/$4.png"
        timeout 10s "${ADB[@]}" shell uiautomator dump "$path/ui-$4.xml"
        timeout 8s "${ADB[@]}" pull "$path/ui-$4.xml" "$3/$4.xml" >/dev/null
        ;;
    frame)
        [[ "$#" == 3 && -f "$2" && "$3" =~ ^[0-9]+:[0-9]+:[0-9]+:[0-9]+$ ]] || die "frame <screenshot.png> <width:height:x:y>"
        ffmpeg -nostdin -hide_banner -loglevel error -i "$2" -vf "crop=$3,scale=64:64" -f rawvideo -pix_fmt rgb24 - |
            python3 -c 'import sys; a=sys.stdin.buffer.read(); assert len(a)==64*64*3; rgb=list(zip(a[::3],a[1::3],a[2::3])); m=sum(r>165 and g<90 and b>165 for r,g,b in rgb); c=sum(r<90 and g>165 and b>165 for r,g,b in rgb); print(f"magenta={m}/4096 cyan={c}/4096"); sys.exit(0 if max(m,c)>=3072 else 1)'
        ;;
    *) die "Commands: fixture, apk, verify-installed, seed, snapshot, frame" ;;
esac
