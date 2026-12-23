#!/usr/bin/env bash
set -Eeuo pipefail
[[ ${GITHUB_ACTIONS:-} == true && ${RUNNER_ENVIRONMENT:-} == github-hosted ]]
cd "$GITHUB_WORKSPACE"
mkdir metrics
python3 -B scripts/mcu-size/measure_guard.py local
bash source/scripts/ci-prepare-sdk.sh
java -version 2>metrics/jdk.txt
grep -Eq 'version "17\.' metrics/jdk.txt
tools=$(find "$ANDROID_HOME/build-tools" -maxdepth 1 -mindepth 1 -type d | sort -V | tail -1)
test -x "$tools/aapt" && test -x "$tools/apksigner"
"$tools/apksigner" version >metrics/apksigner-version.txt
sdk="platforms/android-33/android.jar"
sha256sum "$ANDROID_HOME/$sdk" "$tools/aapt" "$tools/lib/apksigner.jar" >metrics/sdk-tools.txt
tmp=$(mktemp -d "$RUNNER_TEMP/mcu-ab.XXXXXXXX")
for side in base candidate; do
    pin=$EXPECT_BASE; args=()
    if [[ $side == candidate ]]; then pin=$EXPECT_MERGE; args=(--offline); fi
    # Fresh files and build state on both arms, with the SAME absolute source/build path.
    git -C source worktree add --detach "$tmp/code" "$pin"
    (
        cd "$tmp/code"
        [[ $(git rev-parse HEAD) == "$pin" ]]
        [[ $(git rev-parse --show-toplevel) == "$tmp/code" && $(pwd -P) == "$tmp/code" ]]
        git rev-parse --show-toplevel > "$tmp/$side.root"
        test ! -e local.properties
        ./gradlew --version | grep -E '^(Gradle |Kotlin:|Groovy:|Ant:|Launcher JVM:|Daemon JVM:|JVM:|OS:)' >"$GITHUB_WORKSPACE/metrics/$side-gradle.txt"
        grep -Fx 'Gradle 8.14.3' "$GITHUB_WORKSPACE/metrics/$side-gradle.txt"
        lint=app/build/reports/lint-results-debug.xml
        [[ ! -e "$lint" ]]
        lint_rc=0
        ./gradlew --console=plain --no-build-cache --no-configuration-cache --no-daemon "${args[@]}" :app:lintDebug >"$tmp/lint-$side.log" 2>&1 || lint_rc=$?
        [[ -s "$lint" ]]
        cp "$lint" "$tmp/$side.xml"
        printf '%s\n' "$lint_rc" >"$tmp/$side.exit"
        ./gradlew --console=plain --no-build-cache --no-configuration-cache --no-daemon "${args[@]}" :app:assembleRelease >"$tmp/$side.log" 2>&1 || {
            echo "::error::Unsigned $side assembleRelease failed; no APK or raw build log published"; exit 1;
        }
        # Not cached, skipped, or merely present in Gradle task graph.
        grep -Fx '> Task :app:minifyReleaseWithR8' "$tmp/$side.log"
        map=app/build/outputs/mapping/release/mapping.txt
        grep -Fx '# compiler: R8' "$map"
        grep -E '^# compiler_version: [0-9]+\.[0-9]+' "$map" >"$GITHUB_WORKSPACE/metrics/$side-r8.txt"
        grep -E '^# min_api: 19$' "$map" >>"$GITHUB_WORKSPACE/metrics/$side-r8.txt"
        mapfile -t apks < <(find app/build/outputs/apk/release -name '*.apk' -type f)
        [[ ${#apks[@]} == 1 && ${apks[0]} == *-unsigned.apk ]]
        cp "${apks[0]}" "$tmp/$side.apk"
        "$tools/aapt" dump badging "$tmp/$side.apk" >"$tmp/$side.badging"
        grep -F "package: name='com.RobinNotBad.BiliClient.re' " "$tmp/$side.badging"
        grep -Fx "sdkVersion:'19'" "$tmp/$side.badging"
        grep -Fx "targetSdkVersion:'26'" "$tmp/$side.badging"
        grep -E '^(package:|sdkVersion:|targetSdkVersion:|native-code:)' "$tmp/$side.badging" >"$GITHUB_WORKSPACE/metrics/$side-package.txt"
        rc=0; "$tools/apksigner" verify --verbose "$tmp/$side.apk" >"$tmp/$side.signature" 2>&1 || rc=$?
        [[ $rc == 1 ]] && grep -Fxq 'DOES NOT VERIFY' "$tmp/$side.signature" || exit 1
        git diff --exit-code --quiet HEAD --
    )
    # No cleanup against any pre-existing path. Keep the first checkout outside the next build.
    git -C source worktree move "$tmp/code" "$tmp/completed-$side"
done
cmp metrics/base-r8.txt metrics/candidate-r8.txt
cmp metrics/base-gradle.txt metrics/candidate-gradle.txt
cmp metrics/base-package.txt metrics/candidate-package.txt
python3 -B scripts/mcu-size/measure_guard.py compare "$tmp/base.apk" "$tmp/candidate.apk"
# Preserve factual APK metrics independently if full lint later fails.
python3 -B scripts/mcu-size/compare_lint.py "$tmp" metrics/lint.json
python3 - <<'PY' >>"$GITHUB_STEP_SUMMARY"
import json
from pathlib import Path
d=json.loads(Path("metrics/size.json").read_text()); print("### MCU: unsigned minified Release, same-run comparison")
for k in ["apk_bytes","dex_bytes","dex_compressed_bytes","method_refs","license_bytes","license_compressed_bytes"]:
    print(f"- {k}: {d['baseline'][k]} → {d['candidate'][k]} ({d['delta'][k]:+d})")
print("Verified full bundled MCU license. No APK/signing material, actual device or runtime claim.")
PY
