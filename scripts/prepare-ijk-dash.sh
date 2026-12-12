#!/usr/bin/env bash
# Extract only the pinned BiliClassic IJK binaries. Never replace app/libs.
set -euo pipefail
cd "$(dirname "$0")/.."
rev=480e3a95e84aad23737156babf6256a24a0a4f36
repo=${1:-"$PWD/app/build/ijk-upstream"}
if [[ ! -d "$repo/.git" ]]; then
    git init -q "$repo"
    git -C "$repo" fetch --depth=1 https://github.com/AktuelleKamera/BiliClassic.git "$rev"
fi
for abi in armeabi-v7a x86 arm64-v8a; do
    dest="app/build/ijk-dash/$abi"
    mkdir -p "$dest"
    for lib in libijkffmpeg.so libijksdl.so libijkplayer.so; do
        git -C "$repo" show "$rev:player/src/main/jniLibs/$abi/$lib" > "$dest/$lib.tmp"
        mv "$dest/$lib.tmp" "$dest/$lib"
    done
done
