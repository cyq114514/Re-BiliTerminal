#!/usr/bin/env bash
set -Eeuo pipefail
[[ "${GITHUB_ACTIONS:-}" == true && "${GITHUB_EVENT_NAME:-}" == pull_request &&
   "${GITHUB_HEAD_REF:-}" == test/api19-cache-ab ]] || exit 2
here="$(cd "$(dirname "$0")" && pwd)"
report="$1"; mkdir -p "$report"; report="$(cd "$report" && pwd)"
selected="$(python3 "$here/check.py" "$here/pins.conf" "$GITHUB_EVENT_PATH" "$UI_DEVICE_ID")"
mapfile -t fields <<<"$selected"
[[ "${#fields[@]}" == 6 ]]
role="${fields[0]}"; api="${fields[1]}"; fixed="${fields[2]}"
ref="$fixed"; [[ "$role" == fixed ]] || ref=ba77eb54444fb091867f97407bf2d82975184a04
work="$(mktemp -d "${RUNNER_TEMP:?}/cache-ab-host.XXXXXX")"
trap 'rm -rf -- "$work"' EXIT
repo="$work/repo"; src="$work/src"; dst="$work/build/$role"
mkdir -p "$repo" "$src" "$dst"
printf 'role=%s\nprimary_api=%s\nref=%s\nfixed=%s\n' "$role" "$api" "$ref" "$fixed" > "$report/role.txt"
git -C "$repo" init -q
git -C "$repo" remote add origin https://github.com/cyq114514/Re-BiliTerminal.git
git -C "$repo" config remote.origin.promisor true
git -C "$repo" config remote.origin.partialclonefilter blob:none
timeout --kill-after=10s 120s git -C "$repo" -c credential.helper= -c http.extraHeader= fetch --quiet --filter=blob:none --no-tags origin \
    +refs/heads/main:refs/remotes/origin/main +refs/tags/v1.5.2:refs/tags/v1.5.2
AB_GATE_ONLY=1 bash "$here/prepare-merged.sh" "$repo" "$fixed" "${fields[3]}" "${fields[4]}" "${fields[5]}" "$work/no-build"
timeout --kill-after=8s 90s git -C "$repo" -c credential.helper= -c http.extraHeader= archive "$ref" | tar -x -C "$src"
runner=app/src/androidTest/java/com/RobinNotBad/BiliClient/service/LegacyIjkPlaybackTest.java
[[ -f "$src/$runner" ]]
grep -q 'kitkatIjkTest' "$src/app/build.gradle"
grep -q 'com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest' "$src/app/build.gradle"
cp "$here/LegacyIjkPlaybackTest.java" "$src/$runner"
(cd "$here"; sha256sum -c reference.sha256) | tee "$report/fixture-check.txt"
mkdir -p "$src/app/src/androidTest/assets"
asset="$src/app/src/androidTest/assets/ab19-reference.mp4"
[[ ! -e "$asset" ]]
cp "$here/reference.mp4" "$asset"
if [[ -n "${JAVA_HOME_17_X64:-}" && -x "$JAVA_HOME_17_X64/bin/java" ]]; then
  export JAVA_HOME="$JAVA_HOME_17_X64"; export PATH="$JAVA_HOME/bin:$PATH"
fi
(cd "$src"; timeout --kill-after=12s 620s ./gradlew --no-daemon :app:assembleDebug :app:assembleDebugAndroidTest -PkitkatIjkTest) 2>&1 | tee "$report/build.txt"
cp "$src/app/build/outputs/apk/debug/app-debug.apk" "$dst/app.apk"
cp "$src/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk" "$dst/test.apk"
printf '%s\n' "$ref" >"$dst/source-sha.txt"
bash "$here/fixture.sh" apk "$dst/app.apk" | tee "$report/app-inspect.txt"
grep -Eq '^APK packaged ABIs:.* x86( |$)' "$report/app-inspect.txt"
bash "$here/secondary.sh" "$role" "$api" "$work/build" "$here/reference.mp4" "$report"
