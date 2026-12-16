# Separate-UID granted MP4 emulator gate (draft #74)

This **opt-in host-side fixture** is not included in the production APK, has no internet permission, and makes only a synthetic local video. It does not change CI defaults or production checks. Use a clean, disposable Android emulator with the exact candidate's debug APK already installed; never run on an actual device or an emulator containing personal data. The script checks serial, emulator property, SDK and a debuggable target, refuses fixture replacement, and only uninstalls its own fixture APK.

## Run on a GitHub-hosted emulator

Use the project's emulator start pattern, install the exact candidate Debug build, and run:

```bash
ANDROID_SERIAL=emulator-5554 EXPECTED_API=19 OUT_DIR=./artifacts \
  bash scripts/ui/external-mp4-fixture/run.sh
```

Repeat with a modern emulator (e.g. API 30 or 33) setting EXPECTED_API accordingly. Set APP_ID only when you have an explicitly different debug variant; default is com.RobinNotBad.BiliClient.re.test. The host needs JDK 17+, Android SDK build tools (aapt2/d8/zipalign/apksigner), ffmpeg with libx264, Python 3, adb, zip and Android platforms. The script generates a 16-second magenta-baseline H.264 file and signs a bespoke minSdk19 fixture with a throwaway local key. No network, existing files or credentials are used during the device test.

The app with the provider is a separate installed package (UIDs checked on device); the provider is not exported and has no path mapping to any application storage outside its synthetic cache file. The positive case originates from that package, supplies ACTION_VIEW plus a content URI and the real read grant, requires the provider Binder call to identify the target UID, requires the actual player activity to be foreground, and requires a decoded magenta frame instead of merely a route or toast. The negative run withholds the grant. The revoked run explicitly takes a temporary grant away then launches without a grant flag. Both assert the provider was never opened and private playback was not launched.

## Limits / follow-up

- The denied/revoked cases exercise real external dispatch, but a reattached read flag would **grant access anew** for the provider owner. These cases do not fake the impossible condition of a provider-owner conveying a read flag while not granting. Android's grant enforcement and native playback are only proven by actually running this test on the relevant system.
- The test does not attest native protocol whitelists or active-file cleanup. Keep the separate device gates for native IJK restricted demux/protocol behavior, an interrupted/in-flight revoke consistency check, screen/lifecycle cleanup, and any license requirements. Do not claim API19 support from successful build/syntax alone.
- Expected outputs are only a generated frame image and fixture-only log lines, not user data.

## Existing CI wiring

- The normal PR round-watch job (Wear OS API 30 x86) runs this probe **after** its unmodified UI suite succeeds. Its native fixture exit is required for this job; failures are not suppressed. Other matrix combinations and events retain the existing suite only.
