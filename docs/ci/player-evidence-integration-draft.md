# Player evidence: integration proposal (local prototype, no deployed gate)

**Audit baseline** `ad87bd2b9304c05ccea51b5eb7cfb100ddea78c0`; #219 candidate
`276a395676bcb073ecf915eb5f70844183379b30`; #221 candidate
`6992f4d44082196ac89c51c09e27f876079da1da`. This prototype changes no workflow, product code,
permissions or device scheduling. #214's product fix has independent ownership.

## What actually verifies what

| Historical behavior | Existing test / executed evidence | Not established |
|---|---|---|
| Ordinary MP4 and old-device start failures, -10000 | `activity/player/UgcMirrorDeviceAcceptance` (UGC-MIRROR: primary 503 → playable mirror; NATIVE-PROXY: 403 → same-address controlled proxy with pixels/clock; NATIVE-PROXY-STOP: one retry). `NativeSingleFileFallbackTest.onlyActualDirectSingleFileFailureBeforePrepareCanClaim`. #219 Indexed API19/21; short transport/native-soft fixtures. | Not all -10000 codes, original user's video, phone, decoder or network. No paywall/entitlement assertion. |
| Android 5 black screen with software window; API19 progress | `LegacyStartupSurfacePolicyTest.android5AttachedSoftwareWindowWithNoTextureFallsBack` covers strategy only; actual API21 startup pixels/clock in the UGC and default DASH lanes. `PlayerResumeDeviceTest.playingSurfaceRestoresLostNativeBindingOnFirstReturnWithoutSurfaceCallback` is separate UI coverage. | Indexed lanes do not prove the original unaccelerated-window reproduction or physical API19 seekbar text/gesture accuracy. Keep explicit UI path reproduction (hardware off, texture absent) separate. |
| MP4 vs indexed DASH, initialization, SIDx, ranged transport, HTTP 302 | `service/dashqa/FixtureDecoder` default/old/indexed/indexed302/p2 actual rendered pixels + audio rendering callback + clock; `service/dash/IndexedTransportTest` verifies bounds, identity continuity, invalid partials and leaked calls. Local fixture records route/status/Range/byte count. | Fixture issues controlled 302s; not a guarantee no redundant request in live traffic. Origin.ndjson [origin.jsonl on disk] includes a health probe and multiple lanes, so do not assign whole-job totals to one playback. |
| Seek, A/V and queue | `IndexedDashSeekQueueTest.firstIsImmediateAndOnlyLatestPendingIsSubmittedAfterAck`, `PlaybackSeekGuardTest`, API21/28 p2rapid (2 repetitions/job), real IJK, red start + green near final 6s + 300ms advancing clock. #219 always decodes 8 ffmpeg centre samples, rejects historical red-only 3.25s point on the old fixture, keeps legitimate 2.2s intermediate. | EGL pixels and an audio callback do not measure speaker/display synchronization in milliseconds. API19 does not run p2rapid. No x86 => ARM hardware decoder conclusion. |
| Buffering, weak network, lifecycle | `MidstreamPlaybackWatchdogTest.sustainedFreezeReloadsOnceEvenWithANewPlayer`/slow advancing/pause-seek exclusions; `LegacyProxyExitCheck` finish/replace/error and P2 double-close; foreground/background `PlayerResumeDeviceTest` and deterministic 403/503/retry cases. | Buffered-duration getters measure inventory, not time to initial buffer. No sustained jitter/loss/restore or accurate rebuffer-pause duration metric. CPU ms/RSS are observational; no % utilization/energy claims. `PlayerResourceGrowthDeviceTest.repeatedPlayerOpenCloseResourceGrowth` can continue after prepare timeout: diagnostic, not leak-free proof. |
| Long offline caching >30m, Range resume/hash, filters | #221 `DownloadCacheAcceptanceDeviceTest.realServicePersistsValidatedRangesAndRendersLongOfflineFile`; original/fresh encoding and file hash, wrong 206, changed ETag, real local play. 31:10 controlled media generated and 5 hashes verified on host; 4 suite host tests (incl. direct Java range classifier) passed at this candidate. | Device execution for #221 **pending**. 270MiB is announced length, only interrupted payload-prefix/resume/restart is asserted. For API<25 DASH cache stays NOT_RUN; modern API26+ ordinary JUnit needed, not Indexed custom runner. |
| P2 parallel prefetch and timing | `FixtureDecoder` verifies two tracks/consumed hits/owned close; move fMP4+AAC off the public CDN. API19 remains fallback when P2 unsupported. | P2 waits for indexed prefetch hits before prepare; not cold start and never directly compare to non-warmed candidates. No authenticated Premium test evidence here. |

The [real #219 candidate Indexed run](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/51071336394)
produced 5+7+7 observations on API19/21/28. Device artifacts 17553645567 / 17551483802 /
17553103406 were read directly. Default lane start/seek/clock ms: 234/123/330, 201/130/350,
323/121/356, respectively. They are single observations, **not a speed comparison**.
All three workflow job results were green; that statement came from GitHub's jobs API,
not an inference from reading a marker. #219's raw reader deliberately refuses comparisons.

## Smallest safe integration (no new emulators)
1. Keep #219 raw observational reader. Ask architecture owner to add **one bounded trusted
   capture step** to the existing three device jobs after #214 lands. No network access from
   the guest, no secrets/production URLs; no new matrix or expensive PR replay.
2. At the point where the APK and fixture are actually used, capture fixture video/audio
   SHA256 (hash bytes, not a user label), decoder build/version, protocol source policy,
   cold vs explicitly warmed lane and API/ABI. Host facts include exact runner image version
   and CPU, emulator/system-image revision, guest build fingerprint and renderer. Avoid host
   identifiers, full environment, command lines, account names and logs. Record tested
   checkout (`git rev-parse HEAD`), event head+base SHAs, absolute GitHub run ID/attempt
   and job identity. Source and synthetic merge SHA differ for PRs. Include each unique
   artifact name `dash-core-api-{sdk}-r{run_id}-a{run_attempt}` and immutable upload-artifact
   ID. Do not embed the ZIP's own digest in that ZIP.
3. A separate **read-only verifier on trusted default-branch code**, not arbitrary PR code
   and not a privileged PR workflow, resolves run/attempt/jobs+artifact from GitHub.
   Validate fixed repo/workflow IDs, allowlisted workflow/probe/fixture **source** at the *tested*
   checkout, parent/base/head relation for event, run success, device job/attempt success and
   real job→artifact upload linkage. Observe the actual run output of approved upload step
   (or a runner-side job result in trusted coordinator); the name alone is insufficient.
   Bind artifact bytes to the REST digest `sha256:...` before bounded ZIP/member reading.
   Receipt fields used for matching may not be supplied by the PR, CLI, or archived manifest.
   If the public API cannot verify a job/artifact/attempt/merge relationship, emit
   `unverified`: no guessed inputs, permission escalation, new signing key, or request of a token.
4. The code here is just the pure bounded matching/statistics core with **synthetic** tests;
   there is intentionally no production receipt adapter, gate or command to label local
   files trusted. Independent collector implementation/review is required before activation.
   A GitHub run binding proves *which job emitted bytes*, not truth of arbitrary test code
   controlled by a hostile contributor. Use allowlisted read-only producer/protocol and
   deterministic assertions, separate reviewer, and leave otherwise descriptive data untrusted.
5. On matched repo/workflow/protocol hash + SDK/ABI + exact execution image/CPU/renderer +
   fixture hashes + identical lane/warm state, collect independent run IDs. Reduce the two
   p2rapid observations within a job to one. Reattempts of one run, mixed commits, missing
   metadata, failed/canceled/skipped jobs or stale merge proofs cannot increase sample size.
   After ≥5 matched independent runs in **both** groups, report median/MAD/delta as
   descriptive, no pass/fail threshold; fewer stays `insufficient_matched_runs`. Do not
   schedule five extra runs just to get a graph. A cold-vs-warm or image change is a new cohort.
6. Optional second phase: **bounded** per-lane origin trace window for request/redirect counts
   and transferred bytes; tag host-side case before/after each run and exclude health probes.
   Don't subtract host/guest monotonic clocks. Later add controlled, clocked read stalls and
   resume with catch-up assertions, then threshold proposals reviewed with the maintainer.

#221 is independent: fresh API26/28 emulator, ordinary Debug+AndroidJUnitRunner APK; exact
installer + egress fence before launch; save sanitized protocol + verdict only. The cache
witness cannot be inferred from the regular Indexed workflow or inflated by an unrelated AVD.
No shared runner YAML or `run-device.sh` edits until the architecture owner receives latest-base
approval. Rebase serially after #214/#216. Real ARM watch, account entitlement, long-content
physical performance and perception remain explicitly outside isolated emulator coverage.

### Integration acceptance
- Old #219 archive rejected as legacy/missing provenance even when run succeeded.
- Wrong repo/workflow, unrelated job/attempt/upload, tampered bytes, duplicate/missing cases,
  mutated source SHA, merge-parent mismatch, absent fixture digest, failed job → no eligible data.
- Store a known-good trusted receipt for **one staged real CI job** and demonstrate replay of
  the corresponding artifact against wrong commit/attempt fails. Repeat identical run attempt
  cannot add a sample. No arbitrary public stats, hashes or external credentials.
- Verify raw vs trusted report divergence, CPU/RSS/cache meanings. Confirm no extra AVD jobs/
  signing and report before/after *host* seconds using actual GitHub job records, not billing guesses.
