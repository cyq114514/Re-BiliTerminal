#!/usr/bin/env bash
# Verify exact APKs selected for the BiliClassic experiment. No account or signing keys needed.
set -euo pipefail
if (( $# != 4 )); then
    echo "Usage: $0 <build-tools-dir> <experimental-package> <release.apk> <debug.apk>" >&2
    exit 2
fi
tools=$1
expected=$2
release=$3
debug=$4
prod=com.RobinNotBad.BiliClient.re
prod_sha=8557d314271ee37733ea69000fd7136ec5e4470d1985e02ad454f05678ae9e75
[[ $expected == "$prod".* && $expected != "$prod.test" ]]
verify() {
    local file=$1 pkg=$2 kind=$3 data sha
    data=$("$tools/aapt" dump badging "$file")
    grep -Fq "package: name='$pkg' " <<<"$data"
    grep -xq "sdkVersion:'19'" <<<"$data"
    grep -Eq "^launchable-activity: " <<<"$data"
    grep -Eq "^native-code: .*'armeabi-v7a'" <<<"$data"
    if [[ $kind == release ]]; then if grep -q "^application-debuggable$" <<<"$data"; then echo "Release is debuggable" >&2; exit 1; fi; else grep -q "^application-debuggable$" <<<"$data"; fi
    data=$("$tools/apksigner" verify --verbose --print-certs --min-sdk-version 19 "$file")
    grep -Fq "Verified using v1 scheme (JAR signing): true" <<<"$data"
    sha=$(awk '/Signer #1 certificate SHA-256 digest:/ { print $NF }' <<<"$data")
    [[ $sha =~ ^[0-9a-f]{64}$ && $sha != "$prod_sha" ]]
    # Preserve reproducibility evidence without inspecting app-private data.
    echo "$kind $pkg cert-sha256=$sha"
    sha256sum "$file"
}
verify "$release" "$expected" release
verify "$debug" "$expected.test" debug
