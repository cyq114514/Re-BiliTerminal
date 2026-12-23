#!/usr/bin/env bash
set -Eeuo pipefail
test "$GITHUB_ACTIONS" = true && test "$RUNNER_ENVIRONMENT" = github-hosted
cd "$GITHUB_WORKSPACE"
mkdir metrics
python3 -B scripts/mcu-size/measure_guard.py local
bash source/scripts/ci-prepare-sdk.sh
tmp=$(mktemp -d "$RUNNER_TEMP/pinned-mcu-lint.XXXXXXXX")
export GRADLE_USER_HOME="$tmp/gradle" ANDROID_USER_HOME="$tmp/android-home"
mkdir -p "$GRADLE_USER_HOME" "$ANDROID_USER_HOME"
flags=(--no-daemon --no-build-cache --no-configuration-cache --console=plain)
for side in warm base candidate; do
    pin=$EXPECT_BASE; args=()
    if [[ "$side" != warm ]]; then args=(--offline); fi
    if [[ "$side" == candidate ]]; then pin=$EXPECT_MERGE; fi
    git -C source worktree add --detach "$tmp/code" "$pin"
    (
        cd "$tmp/code"
        [[ $(git rev-parse HEAD) == "$pin" && $(git rev-parse --show-toplevel) == "$tmp/code" && $(pwd -P) == "$tmp/code" ]]
        [[ ! -f local.properties && ! -e app/build/reports/lint-results-debug.xml ]]
        git rev-parse --show-toplevel > "$tmp/$side.root"
        rc=0
        ./gradlew "${flags[@]}" "${args[@]}" :app:lintDebug > "$tmp/$side.gradle.log" 2>&1 || rc=$?
        xml=app/build/reports/lint-results-debug.xml
        test -s "$xml"
        cp "$xml" "$tmp/$side.xml"
        echo "$rc" > "$tmp/$side.exit"
        git diff --exit-code --quiet HEAD --
        echo "Completed $side lint, exit=$rc ($(wc -c < "$xml") bytes; no source or raw log uploaded)."
    )
    git -C source worktree move "$tmp/code" "$tmp/done-$side"
    if [[ "$side" == warm ]]; then
        # Both observed arms start with the same immutable-by-convention warm inputs.
        # No user-level directory is touched. Keep original untouched during arm 1.
        for dir in gradle android-home; do
            mv "$tmp/$dir" "$tmp/initial-$dir"
            cp -a --reflink=auto "$tmp/initial-$dir" "$tmp/$dir"
        done
    elif [[ "$side" == base ]]; then
        for dir in gradle android-home; do
            mv "$tmp/$dir" "$tmp/done-base-$dir"
            mv "$tmp/initial-$dir" "$tmp/$dir"
        done
    fi
done
python3 -B scripts/mcu-size/safe_lint_delta.py "$tmp" metrics/lint-delta.json
# Same strict rule as first qualification; do not allowlist a warning to get green.
python3 -B scripts/mcu-size/compare_lint.py "$tmp" metrics/lint.json
