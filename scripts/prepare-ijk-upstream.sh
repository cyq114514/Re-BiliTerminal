#!/usr/bin/env bash
# Rebuild the optional DASH libraries, never the legacy libraries under app/libs.
set -euo pipefail
cd "$(dirname "$0")/.."
project=$PWD
sdk=${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}
ndk=${IJK_ANDROID_NDK:-${sdk:+$sdk/ndk/27.0.12077973}}
: "${ndk:?Point ANDROID_HOME to the SDK or IJK_ANDROID_NDK to Android NDK 27.0.12077973}"
ndk=$(cd "$ndk" && pwd)
grep -qx 'Pkg.Revision = 27.0.12077973' "$ndk/source.properties" || {
    echo 'Expected Android NDK 27.0.12077973' >&2; exit 2;
}
abi=${1:-}
case "$abi" in
    armv7a) android_abi=armeabi-v7a;;
    arm64) android_abi=arm64-v8a;;
    x86) android_abi=x86;;
    *) echo "Usage: $0 {armv7a|arm64|x86}" >&2; exit 2;;
esac

ijk_rev=0ed5e6a44b32a706afc14764e3c28b23192f606a
wolf_rev=3c5eead44904df64e6a5a1f4ebdce377d35a849a
work=$(mktemp -d "${TMPDIR:-/tmp}/rebili-ijk.XXXXXX")
trap 'rm -rf -- "$work"' EXIT
fetch() {
    git init -q "$1"
    git -C "$1" fetch -q --depth=1 "$2" "$3"
    # Some of the IJK fork's makefiles are wrongly marked as Git symlinks.
    git -C "$1" -c core.symlinks=false checkout --quiet --detach "$3"
}
fetch "$work/ijk" https://github.com/AktuelleKamera/ijkplayer.git "$ijk_rev"
version_dir="$work/ijk/ijkmedia/ijkplayer"
sh "$version_dir/version.sh" "$version_dir" ijkversion.h
fetch "$work/wolfssl" https://github.com/wolfSSL/wolfssl.git "$wolf_rev"
export ANDROID_NDK="$ndk" IJK_WOLFSSL_ROOT="$work/wolfssl" IJK_MAKE_FLAG=-j4
unset IJK_NDK_R30_API3_ARMEABI IJK_NDK_R30_API8 IJK_NDK_R30_TRIM_FILTER_BSF \
    IJK_NDK_R30_LTO IJK_NDK_R30_COLD_THUMB IJK_NDK_R30_LOCAL_CALLS
root="$work/ijk/android/contrib"
out="$work/native"
mkdir -p "$out"
(
    cd "$root"
    chmod +x tools/arm-linux-androideabi-pkg-config tools/pkg-config
    chmod +x ffmpeg-4.4.8/ffbuild/{libversion,version,pkgconfig_generate}.sh
    # Restore VP9 software decoding and the common VP9+Opus WebM container.
    cat >> ../../config/module-lite.sh <<'FLAGS'

export COMMON_FF_CFG_FLAGS="$COMMON_FF_CFG_FLAGS --enable-decoder=vp9,opus"
export COMMON_FF_CFG_FLAGS="$COMMON_FF_CFG_FLAGS --enable-parser=vp9,opus"
export COMMON_FF_CFG_FLAGS="$COMMON_FF_CFG_FLAGS --enable-demuxer=matroska"
FLAGS
    # Avoid Bash 3.2 nounset on empty arrays (macOS). Keep errexit and pipefail.
    # The non-legacy API 21 mode also builds with the project's existing r27 compiler.
    sed -e 's/^set -euo pipefail$/set -eo pipefail/' -e 's/-lt 30/-lt 27/' \
        tools/ffmpeg/build-clang.sh > "$work/build-clang.sh"
    # These sidecars are only selected on Android 6+, so use the normal
    # API 21 sysroot for all three ABIs rather than the upstream API 8 experiment.
    bash "$work/build-clang.sh" "$abi" "$out"
    for feature in VP9_DECODER VP9_PARSER OPUS_DECODER MATROSKA_DEMUXER HTTPS_PROTOCOL; do
        grep -qx "#define CONFIG_${feature} 1" "$out/ff448/config.h"
    done
)
ff="$out/output"
cat > "$out/Android.mk" <<MAKE
LOCAL_PATH := \$(call my-dir)
include \$(CLEAR_VARS)
LOCAL_MODULE := ijkffmpeg
LOCAL_SRC_FILES := $ff/libijkffmpeg.so
include \$(PREBUILT_SHARED_LIBRARY)
MY_APP_FFMPEG_INCLUDE_PATH := $ff/include
include $work/ijk/ijkprof/android-ndk-profiler-dummy/jni/Android.mk
include $work/ijk/ijkmedia/Android.mk
MAKE
"$ndk/ndk-build" -j4 NDK_PROJECT_PATH=null APP_BUILD_SCRIPT="$out/Android.mk" \
    APP_ABI="$android_abi" APP_PLATFORM=android-21 APP_STL=c++_static \
    NDK_OUT="$out/obj" NDK_LIBS_OUT="$out/libs" APP_SHORT_COMMANDS=true

# Publish a manifest last so an interrupted build cannot be mistaken for a valid set.
dest="$project/app/build/ijk-dash-source/$android_abi"
mkdir -p "$dest"
python3 - "$out/libs/$android_abi" "$dest" "$ijk_rev" "$wolf_rev" <<'PY'
import hashlib
import json
import sys
from pathlib import Path

source, dest = (Path(p) for p in sys.argv[1:3])
hashes = {}
for name in ("libijkffmpeg.so", "libijksdl.so", "libijkplayer.so"):
    blob = (source / name).read_bytes()
    temp = dest / (name + ".tmp")
    temp.write_bytes(blob)
    temp.replace(dest / name)
    hashes[name] = hashlib.sha256(blob).hexdigest()
temp = dest / "source.json.tmp"
temp.write_text(json.dumps({"ijk": sys.argv[3], "wolfssl": sys.argv[4],
                           "ndk": "27.0.12077973", "profile": "vp9-webm-v1", "sha256": hashes}, indent=2) + "\n")
temp.replace(dest / "source.json")
PY
