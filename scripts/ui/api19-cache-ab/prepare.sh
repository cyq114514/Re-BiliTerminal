#!/usr/bin/env bash
# Read-only to source repository; adds a platform test overlay only to fresh archives.
set -euo pipefail
[[ "$#" == 3 && "$2" =~ ^[0-9a-f]{40}$ ]] || { echo "usage: prepare.sh <git-directory> <exact-fixed-main-sha> <absent-output-dir>"; exit 2; }
HERE="$(cd "$(dirname "$0")" && pwd)"
SOURCE="$(cd "$1" && pwd)"
FIXED="$2"
OUT="$3"
BASE=ba77eb54444fb091867f97407bf2d82975184a04
[[ "$BASE" != "$FIXED" && ! -e "$OUT" ]] || { echo "Distinct refs and new output directory required"; exit 2; }
git -C "$SOURCE" cat-file -e "$BASE^{commit}"
git -C "$SOURCE" cat-file -e "$FIXED^{commit}"
mkdir -p "$OUT"
OUT="$(cd "$OUT" && pwd)"
BUILD="$(mktemp -d "${RUNNER_TEMP:-/tmp}/rebili-ab19-build.XXXXXX")"
trap 'rm -rf -- "$BUILD"' EXIT
"$HERE/fixture.sh" fixture "$OUT/ab19.mp4"
sha256sum "$OUT/ab19.mp4" >"$OUT/fixture-sha256.txt"
for arm in baseline fixed; do
  ref="$BASE"; [[ "$arm" == baseline ]] || ref="$FIXED"
  src="$BUILD/$arm"
  dst="$OUT/$arm"
  mkdir -p "$src" "$dst"
  git -C "$SOURCE" archive "$ref" | tar -x -C "$src"
  printf '%s\n' "$ref" >"$dst/source-sha.txt"
  runner=app/src/androidTest/java/com/RobinNotBad/BiliClient/service/LegacyIjkPlaybackTest.java
  [[ -f "$src/$runner" ]]
  grep -q 'kitkatIjkTest' "$src/app/build.gradle"
  grep -q 'com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest' "$src/app/build.gradle"
  cp "$HERE/LegacyIjkPlaybackTest.java" "$src/$runner"
  mkdir -p "$src/app/src/androidTest/assets"
  asset="$src/app/src/androidTest/assets/ab19-reference.mp4"
  [[ ! -e "$asset" ]]
  cp "$OUT/ab19.mp4" "$asset"
  (cd "$src"; ./gradlew --no-daemon :app:assembleDebug :app:assembleDebugAndroidTest -PkitkatIjkTest) \
      2>&1 | tee "$dst/build.txt"
  cp "$src/app/build/outputs/apk/debug/app-debug.apk" "$dst/app.apk"
  cp "$src/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk" "$dst/test.apk"
  "$HERE/fixture.sh" apk "$dst/app.apk" | tee "$dst/app-inspect.txt"
  grep -Eq 'AP[Kk] packaged ABIs:.*(^| )x86( |$)' "$dst/app-inspect.txt" || { echo "$arm is missing x86"; exit 2; }
  sha256sum "$dst/test.apk" >"$dst/test-sha256.txt"
done
