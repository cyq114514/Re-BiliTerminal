#!/usr/bin/env bash
# Verify exact APKs selected for the BiliClassic experiment. No account or signing keys needed.
set -euo pipefail
v1_cert_fingerprint() {
    local cert
    cert="$(keytool -J-Duser.language=en -J-Duser.country=US -printcert -jarfile "$1"         | awk '$1 == "SHA256:" {gsub(/:/, "", $2); print tolower($2)}')"
    [[ $cert =~ ^[0-9a-f]{64}$ ]] || { echo "Expected one v1 signer certificate fingerprint" >&2; return 1; }
    printf '%s\n' "$cert"
}
if [[ ${1:-} == --v1-cert && $# -eq 2 ]]; then
    v1_cert_fingerprint "$2"
    exit
fi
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
    local file=$1 pkg=$2 kind=$3 data sha manifest
    fail() { echo "$kind APK: $1" >&2; exit 1; }
    data=$("$tools/aapt" dump badging "$file")
    grep -Fq "package: name='$pkg' " <<<"$data" || fail "unexpected applicationId (expected $pkg)"
    grep -xq "sdkVersion:'19'" <<<"$data" || fail "expected minSdk 19"
    # aapt badging does not list this project's activity-alias as launchable.
    # Check the exported/enabled default launcher alias and its real filter.
    manifest=$("$tools/aapt" dump xmltree "$file" AndroidManifest.xml)
    python3 -c '
from sys import stdin
import re
tree = stdin.read()
for alias in re.findall(r"(?m)^      E: activity-alias [^\n]*\n(?:^ {8,}[^\n]*\n?)*", tree):
    if all(re.search(pattern, alias) for pattern in (
        r"android:name\([^)]*\)=\"com\.RobinNotBad\.BiliClient\.LauncherDefault\"",
        r"android:enabled\([^)]*\)=\(type 0x12\)0xffffffff",
        r"android:exported\([^)]*\)=\(type 0x12\)0xffffffff",
        r"android:targetActivity\([^)]*\)=\"com\.RobinNotBad\.BiliClient\.activity\.SplashActivity\"",
        r"android.intent.action.MAIN", r"android.intent.category.LAUNCHER"
    )):
        break
else:
    raise SystemExit("default launcher alias missing, disabled or redirected")
' <<<"$manifest" || fail "invalid Android launcher"
    grep -Eq "^native-code: .*'armeabi-v7a'" <<<"$data" || fail "ARMv7 JNI missing"
    if [[ $kind == release ]]; then if grep -q "^application-debuggable$" <<<"$data"; then echo "Release is debuggable" >&2; exit 1; fi; else grep -q "^application-debuggable$" <<<"$data" || fail "expected debuggable APK"; fi
    data=$("$tools/apksigner" verify --verbose --min-sdk-version 19 "$file")
    grep -Fq "Verified using v1 scheme (JAR signing): true" <<<"$data" || fail "APK lacks verified v1 signing for KitKat"
    sha="$(v1_cert_fingerprint "$file")" || fail "could not read one verified v1 signer"
    [[ $sha =~ ^[0-9a-f]{64}$ && $sha != "$prod_sha" ]] || fail "missing unique lab certificate or encountered production signer"
    # Preserve reproducibility evidence without inspecting app-private data.
    echo "$kind $pkg cert-sha256=$sha"
    sha256sum "$file"
}
verify "$release" "$expected" release
verify "$debug" "$expected.test" debug
