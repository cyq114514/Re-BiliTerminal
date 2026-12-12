#!/usr/bin/env bash
# Build an isolated x86 or ARMv7 API 19 IJK candidate. Does not modify APK inputs.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
abi=${1:-}
case "$abi" in
    armv7a) apk_abi=armeabi-v7a;;
    x86) apk_abi=x86;;
    *) printf 'Usage: %s {armv7a|x86} <output-directory>\n' "$0" >&2; exit 2;;
esac
test "$#" = 2
[[ "$(uname -s)-$(uname -m)" = Linux-x86_64 ]] || {
    echo 'The archived r10e compiler requires Linux x86_64.' >&2; exit 2;
}
: "${ANDROID_NDK_R10E:?Set ANDROID_NDK_R10E to the unpacked official Android NDK r10e}"
ndk="$(cd "$ANDROID_NDK_R10E" && pwd)"
ndk_revision="$(cat "$ndk/RELEASE.TXT")"
[[ "$ndk_revision" = r10e* ]] || { echo 'Expected NDK r10e.' >&2; exit 2; }
[[ -x "$ndk/ndk-build" ]] || exit 2
dest="$2/$apk_abi"
mkdir -p "$dest"
dest="$(cd "$dest" && pwd)"
scratch="$(mktemp -d "${TMPDIR:-/tmp}/rebili-ijk-api19.XXXXXX")"
trap 'rm -rf -- "$scratch"' EXIT
ijk=0ed5e6a44b32a706afc14764e3c28b23192f606a
wolf=3c5eead44904df64e6a5a1f4ebdce377d35a849a
checkout() {
    git init -q "$1"
    git -C "$1" fetch --quiet --depth=1 "$2" "$3"
    # Some tracked symlinks in the fork contain makefiles instead of link paths.
    git -C "$1" -c core.symlinks=false checkout --quiet --detach "$3"
}
src="$scratch/ijk"
checkout "$src" https://github.com/AktuelleKamera/ijkplayer.git "$ijk"
checkout "$scratch/wolfssl" https://github.com/wolfSSL/wolfssl.git "$wolf"
git -C "$src" apply --unidiff-zero "$here/ijk-api19-parity.patch"
cd "$src"
chmod +x android/contrib/tools/{arm-linux-androideabi-pkg-config,pkg-config}
chmod +x android/contrib/ffmpeg-4.4.8/ffbuild/{libversion,version,pkgconfig_generate}.sh
version_dir="$src/ijkmedia/ijkplayer"
sh "$version_dir/version.sh" "$version_dir" ijkversion.h
export ANDROID_NDK="$ndk" IJK_WOLFSSL_ROOT="$scratch/wolfssl" IJK_MAKE_FLAG=-j3
cd android/contrib
bash compile-ffmpeg.sh --legacy "$abi"
ff="$PWD/build/ffmpeg-$abi/output"
jni="$scratch/jni"
mkdir -p "$jni"
cat > "$jni/Android.mk" <<MAKE
LOCAL_PATH := \$(call my-dir)
include \$(CLEAR_VARS)
LOCAL_MODULE := ijkffmpeg
LOCAL_SRC_FILES := $ff/libijkffmpeg.so
include \$(PREBUILT_SHARED_LIBRARY)
MY_APP_FFMPEG_INCLUDE_PATH := $ff/include
include $src/ijkprof/android-ndk-profiler-dummy/jni/Android.mk
include $src/ijkmedia/Android.mk
MAKE
"$ndk/ndk-build" -j3 NDK_PROJECT_PATH=null APP_BUILD_SCRIPT="$jni/Android.mk" APP_ABI="$apk_abi" \
    APP_PLATFORM=android-19 APP_STL=gnustl_static APP_CPPFLAGS=-std=gnu++11 \
    NDK_OUT="$jni/obj" NDK_LIBS_OUT="$jni/libs" APP_SHORT_COMMANDS=true
cp "$jni/libs/$apk_abi/"libijk{ffmpeg,player,sdl}.so "$dest/"
cp "$ff/include/libffmpeg/config.h" "$dest/ffmpeg-config.h"
(
    cd "$dest"
    sha256sum libijk{ffmpeg,player,sdl}.so ffmpeg-config.h > SHA256SUMS
    patch_hash=$(sha256sum "$here/ijk-api19-parity.patch" | cut -d ' ' -f 1)
    printf 'ijkplayer=%s\nwolfssl=%s\nndk=%s\napp_api=19\npatch_sha256=%s\n' \
        "$ijk" "$wolf" "$ndk_revision" "$patch_hash" > build-info.txt
)
