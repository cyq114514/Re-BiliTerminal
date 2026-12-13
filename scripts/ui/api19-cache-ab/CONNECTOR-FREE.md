# Connector-free hosted handoff (no workflow changes)

Wait for #92, #93 and #94 to merge and pin the final main SHA and all three actual landed commits (not their synthetic PR check hashes). Using ordinary read-only HTTPS Git on an isolated checker, fetch official `v1.5.2` and the precise remote-tracking `origin/main`. No connector, token, deploy/release workflow, or credentialed test build is required.

```bash
AB_GATE_ONLY=1 ./prepare-merged.sh /isolated/checkout "$FINAL_MAIN" "$LANDED_92" "$LANDED_93" "$LANDED_94" /new/ab19-build
./prepare-merged.sh /isolated/checkout "$FINAL_MAIN" "$LANDED_92" "$LANDED_93" "$LANDED_94" /new/ab19-build
```

This refuses stale main, an altered release tag, or a fixed revision missing any supplied landed commit. It does not independently attribute Git object IDs to numbered PRs; the maintainer must use genuinely landed merge metadata. Full local objects and the existing no-secret hosted SDK setup are required. It does not fetch or write Git refs.

Reuse the #74 official API19 secondary AVD lifecycle when validated. In the dedicated no-secret hosted allocation, invoke the arm helper from a callback at the verified API19 post-boot point **before any candidate app is installed**, replacing the feature-specific install + external MP4 probe in that copy of the launcher. Do not change its primary runner or duplicate emulator lifecycle code:

```bash
ANDROID_SERIAL="$verified_secondary_serial" bash /test-kit/run-arm.sh \
  baseline /new/ab19-build /new/ab19-build/ab19.mp4 /new/ab19-evidence/baseline
```

Clean up only the runner's own temporary secondary AVD through its existing lifecycle, then run the same hook with the fixed arm, using the same runner, stock image revision and viewport but a fresh disposable secondary device. Point the evidence output to a different directory. The arm helper refuses any preinstalled app/test packages, and never clears them. Don't add two Gradle builds and two KitKat launches to #74's 40-minute shared PR smoke job: use a dedicated disposable host with sufficient time/SDK space. Runtime evidence is required before calling any case passed. Both Debug builds are stock x86 **source** comparisons, not signed v1.5.2 ARMv7 comparisons; no ARM runtime/online playback result may be inferred.
