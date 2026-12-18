#!/usr/bin/env bash
# Release output alone is the deliverable. The runner may independently select a debug
# key for its own test companion; explicitly sign the companion, never use the production key.
set -euo pipefail
key=${1:?temporary lab key}; out=parallel-apks; alias=dash-parallel-lab
test ! -e local.properties
test ! -e "$out";mkdir "$out"
sdk="${ANDROID_SDK_ROOT:-${ANDROID_HOME:?}}"; sign=$(find "$sdk/build-tools" -name apksigner | sort -V | tail -1)
aapt="${sign%/*}/aapt";test -x "$sign";test -x "$aapt"
release=app/build/outputs/apk/release/app-release.apk
shopt -s nullglob
tests=(app/build/outputs/apk/androidTest/release/*-androidTest.apk)
if [[ ! -f $release || ${#tests[@]} -ne 1 ]];then echo "::error::release or unique instrumentation input missing";exit 1;fi
# Intentionally normalize only the companion's signer; the Release is verified exactly as Gradle produced it.
cp "$release" "$out/Re-DASH-parallel-release.apk"
echo 'Signing the test-only companion with the isolated build key'
"$sign" sign --ks "$key" --ks-key-alias "$alias" --ks-pass pass:temporary-dash-parallel --key-pass pass:temporary-dash-parallel \
    --min-sdk-version 19 --v1-signing-enabled true --v2-signing-enabled true --v3-signing-enabled false --v4-signing-enabled false \
    --out "$out/instrumentation.apk" "${tests[0]}"
keytool -exportcert -alias "$alias" -keystore "$key" -storepass temporary-dash-parallel -file "$RUNNER_TEMP/lab-public.der"
expect=$(sha256sum "$RUNNER_TEMP/lab-public.der" | cut -d' ' -f1)
test ${#expect} -eq 64
for name in Re-DASH-parallel-release instrumentation;do
  apk="$out/$name.apk"; report="$RUNNER_TEMP/verify-$name"
  for scheme in 1 2;do
    case "$scheme" in 1) min=19;max=23;;2) min=24;max=27;;esac
    echo "$name: verifying V$scheme at Android API $min–$max"
    "$sign" verify --min-sdk-version "$min" --max-sdk-version "$max" --verbose --print-certs "$apk" >"$report"
    # Only expose the public algorithm and fingerprint. The full report can contain manifest warnings, not needed here.
    grep -Ei 'Verified using v[12] scheme|certificate SHA-256 digest:' "$report" || :
    if ! grep -Eiq "^Verified using v${scheme} scheme .*: true[[:space:]]*$" "$report";then echo "::error::$name did not verify V$scheme";exit 1;fi
    mapfile -t certs < <(sed -nE 's/^.*certificate SHA-256 digest:[[:space:]]*([0-9a-fA-F:]{64,95})[[:space:]]*$/\1/p' "$report" | tr -d ':' | tr '[:upper:]' '[:lower:]' | sort -u)
    if [[ ${#certs[@]} -ne 1 || "${certs[0]:-}" != "$expect" ]];then
      printf '::error::%s V%s signer fingerprint did not match isolated key; expected %s\n' "$name" "$scheme" "$expect";exit 1
    fi
  done
  echo "$name: package and SDK"
  "$aapt" dump badging "$apk" >"$RUNNER_TEMP/$name.badging"
  grep -E '^(package:|sdkVersion:)' "$RUNNER_TEMP/$name.badging"
done
pkg=com.RobinNotBad.BiliClient.re.dashparallel
grep -Fq "package: name='$pkg'" "$RUNNER_TEMP/Re-DASH-parallel-release.badging"
grep -Fq "sdkVersion:'19'" "$RUNNER_TEMP/Re-DASH-parallel-release.badging"
grep -Fq "package: name='$pkg.test'" "$RUNNER_TEMP/instrumentation.badging"
"$aapt" dump xmltree "$out/instrumentation.apk" AndroidManifest.xml >"$RUNNER_TEMP/lab-instrumentation-manifest"
grep -F 'android:targetPackage' "$RUNNER_TEMP/lab-instrumentation-manifest" | grep -F "\"$pkg\"" >/dev/null || { echo '::error::incorrect instrumentation target';exit 1; }
echo 'Verifying Release IJK architectures'
python3 scripts/ijk-api19/verify-ijk-package.py "$out/Re-DASH-parallel-release.apk" armeabi-v7a x86
printf '%s\n' "$GITHUB_SHA" >"$out/SOURCE";printf '%s\n' "$expect" >"$out/SIGNER-SHA256"
(cd "$out";sha256sum ./*.apk >SHA256SUMS)
