#!/usr/bin/env bash
set -euo pipefail
[[ $# == 3 ]] || { echo "Usage: $0 <downloads> <output> <expected-patch>" >&2; exit 2; }
src=$1 out=$2 patch=$3
test -f "$patch"
mkdir -p "$out/provenance"
: > "$out/SHA256SUMS"
for abi in armeabi-v7a arm64-v8a x86; do
  d="$src/ClassicLab-Ijk-SourceBuild-$abi"
  cmp "$d/IJK-DIAGNOSTICS.patch" "$patch"
  (cd "$d"; sha256sum -c SHA256SUMS)
  mkdir -p "$out/$abi"
  for lib in libijkffmpeg.so libijkplayer.so libijksdl.so; do
    test -s "$d/$abi/$lib"
    install -m 0644 "$d/$abi/$lib" "$out/$abi/$lib"
  done
  install -m 0644 "$d/provenance/$abi.json" "$out/provenance/$abi.json"
  (cd "$out"; sha256sum "$abi"/libijk{ffmpeg,player,sdl}.so) >> "$out/SHA256SUMS"
done
test "$(wc -l < "$out/SHA256SUMS")" -eq 9
