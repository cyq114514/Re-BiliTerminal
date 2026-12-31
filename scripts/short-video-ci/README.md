# Short-video same-run APK pair pilot

This is a CI-only build transfer pilot. The job names `first-frame (19)`,
`first-frame (21)`, and `first-frame (28)`, the three emulator lanes,
the anonymous per-device media/fixture generation, the two distinct Android 5
guests, all original instrumentation, offline network fences, and all screenshot,
physical geometry, log/privacy and terminal checks remain in place. Only the
duplicated build moves to the `pair` job. The Gradle init script reads the
resolved DSL/toolchain and does not add or change tasks.

The producer assembles the same independent test Debug package and its KitKat
Watch instrumentation (the disposable Android debug certificate, never a
release signer). The producer creates a fresh private Android preferences
directory, checks the actual Gradle-selected debug configuration before build,
and exports only its generated public certificate for comparison to both APKs.
This directory and local selection receipt are not uploaded. Without `local.properties`, it binds the exact PR merge commit,
tree and ordered base/head parents, run and producing attempt, checked-out
recipe files, actual Gradle/JDK/AGP and selected SDK/NDK/CMake receipts,
packaged resources/manifest/assets, dex and native members, and both APK hashes.
It validates the package, runner, API19 signing and primary dex against the
actual APKs. Each device revalidates these independently.

Only the device jobs have the additional read-only Actions permission, used in
the archive-download step. The download selects the immutable artifact ID and
actual successful producer attempt from the current run, checks the service
metadata and raw archive SHA256/size before opening the ZIP, and checks every
member and canonical subject locally. No token is forwarded to the temporary
storage URL and no signed URL or credential is logged. A failed producer, absent
metadata, denied read, stale artifact, wrong variant/hash/identity, or incomplete
evidence is a failure, not a skipped device pass. There is no cross-run/cache
fallback. A failed-device-only retry may use the exact previously successful
producer attempt in that same run, verified through the explicit attempt/job
and immutable artifact outputs, not guessed names.

`SHORT_PAIR_VERIFIED` and `short-result-pair-binding.json` report only artifact
provenance/transfer. The existing actual Android tests must still pass.
The provenance is not an attestation against arbitrary unreviewed changes to
the PR itself, and the pre-install hash plus real package/runner check does not
claim a separate installed-APK byte extraction or physical device proof.

For comparison, the baseline run #52917482041 (attempt 1, exact merge
`40a250f9d8a2273f47983cddab5ba5957d26f690`) had three independent SDK+Gradle
build steps of 87, 119, and 127 seconds (333 cumulative runner-step seconds).
The pilot reduces the number of build invocations from three to one. Record the
new producer build/upload, each consumer validation/download, all three device
results, and workflow wall/cumulative job time before claiming any net savings;
the baseline is not billed minutes or a prediction of the critical path.

Run the host controls via:

```
python3 -B -m unittest discover -s scripts/short-video-ci -p 'test_*.py' -v
```

These tests include real host Git/ZIP/member bytes and synthetic service/SDK
receipts. They do not replace the actual Actions artifact round trip or Android
19/21/28 execution. If the API/SDK cannot prove the expected identity, keep
that lane failed and diagnose the mismatch; do not switch to a name-based
download or hide missing evidence.
