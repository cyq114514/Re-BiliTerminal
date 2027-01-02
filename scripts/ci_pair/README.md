# Same-run Debug APK set

This is a CI-only build transfer for the workflows whose device lanes used to
build the same Debug APKs again. It is the Short-video pilot's protocol
([`scripts/short-video-ci/`](../short-video-ci/README.md), PR #341) applied
through `scripts/ci_pair/apk_pair.py`. The Short-video verifier stays the single
implementation of the shared checks (service binding, archive members, debug
home); `pair.py` only gained keyword arguments that default to its own names.

## Settings upgrade and watch UI

The four device lanes (`Settings API 19/21/28/30`) used to build the pinned
baseline and the candidate once each: eight app builds and four
instrumentation builds per run. Only that duplicated build moves to the `pair`
job. The matrix, the `KitkatWatchUiDeviceTest` instrumentation, the API 19
native-square AVD hook, the bounded API 28 Wear AVD, the UI-scale stages, the
screenshot comparison and the evidence upload are unchanged (the 81 device-side
lines are pinned by hash in the host controls).

The producer builds in one fresh `ANDROID_USER_HOME`, so all three APKs share
one disposable Debug certificate:

| role | source | Gradle | APK |
|---|---|---|---|
| `baseline` | `96639cf3d23511f7e0d00e52bd915c3e72e4b0ad` in `settings-baseline/` | `:app:assembleDebug` | `baseline-app-debug.apk` |
| `candidate` | the run's checkout | `-PkitkatWatchUiTest :app:assembleDebug :app:assembleDebugAndroidTest` | `candidate-app-debug.apk`, `candidate-app-debug-androidTest.apk` |

This matters because the untouched `scripts/ui/settings-acceptance.sh` runs the
*candidate* instrumentation against the *baseline* app and then replaces it
with `install -r`; Android requires one signature for both steps.

## Recommendation card layout on small screens

The two device lanes (API 19 `square`, API 30 `round`) used to build the same
`-PkitkatWatchUiTest` app and instrumentation APK each. This is the
single-source profile: the `pair` job builds the candidate once and both lanes
consume `candidate-app-debug.apk` and `candidate-app-debug-androidTest.apk`.
The matrix, the fresh `recommend-cards` AVD, the isolated-emulator preflight and
`scripts/ui/recommend-cards.sh` are unchanged (the 16 device-side lines are
pinned by hash in the host controls).

The `pair` job keeps its id as display name in both workflows: the service
binding finds the producer through the Jobs API `name`, which is the display
name. The first real run of PR #358 gave the job a display name and every lane
failed closed with "missing or ambiguous producer job".

## What is bound

`subject.json` is canonical JSON and binds:

- the candidate checkout: event, repository, run, ref, commit, tree and ordered
  parents (an exact ordered PR merge for `pull_request`; the triggered ref tip
  for `push` and `workflow_dispatch`). An event base that has fallen behind the
  actual first parent is accepted for **device evidence only** when both bases
  are independently proved in order in the bounded trusted main first-parent
  history. The stale-only `lineage` record distinctly binds the event base,
  actual tested base, head and tested merge and explicitly denies merge
  authorization. Unknown, reversed or unavailable lineage remains red. Reject
  local replacement refs, alternate replacement/graft namespaces and graft
  files before/after graph inspection and fetch; use Git without replacement
  objects for raw commit headers and first-parent traversal. The verifier
  does not remove or rewrite local graph overrides to obtain a clean result;
  the ordinary bounded fetch still updates its usual local metadata. Exact
  event receipts retain the original schema (the recipe now also hashes the
  new verifier and its host tests);
- the baseline checkout: the pinned commit, its tree and the directory name;
- one recipe per role: variant, tasks, Gradle properties, observer, package,
  runner, ABIs and the SHA-256 of every Gradle/build/verification input of that
  tree;
- the actual toolchain per role (AGP, Gradle, JDK, compile SDK, selected
  Build Tools, NDK and CMake from the Gradle receipt and CMake caches);
- the one selected disposable Debug certificate, matched against every APK;
- every APK: role, SHA-256, size, `versionCode`/`versionName`, signer and the
  hashes of its packaged resources, native libraries and dex.

The consumer downloads by immutable artifact ID, checks the GitHub run, the
successful producer attempt/job/upload step and the archive digest and size
before opening the ZIP, requires exactly the role-prefixed members, re-checks
the subject, then inspects each APK again with the Build Tools revision its own
build selected and stages it to the original install path with a readback hash.
A baseline and candidate that are the same commit, tree or APK bytes are
rejected: the comparison must not be one build compared with itself.

A failed producer, absent or stale metadata, a wrong variant, role, hash,
version, signer or identity, and missing or ambiguous evidence are failures,
never a skipped device pass. There is no cross-run or cache fallback. The
debug home and its selection receipts stay on the producer and are not
uploaded; no `local.properties`, release signer or business credential is read.

`CI_PAIR_VERIFIED` and `settings-pair-binding.json` report provenance and
transfer only. The existing Android tests must still pass.

## Cost

Baseline before the change, from real runs (GitHub `/actions/runs/{id}/jobs`):

| run | event | wall | job seconds | build step seconds | builds |
|---|---|---|---|---|---|
| 52856767493 | workflow_dispatch (main) | 431 s | 1492 | 145+155+145+143 = 588 | 4 x (baseline + candidate + test) |
| 52443890928 | pull_request | 408 s | 1330 | 117+101+151+119 = 488 | same |
| 52520123815 | workflow_dispatch (main) | 450 s | 1419 | 137+149+142+103 = 531 | same |

The Gradle cache hit on the primary key in all lanes (449 MB restored per lane);
the evidence artifacts total 8.2 MB per run.

Recommendation before the change:

| run | event | wall | job seconds | build step seconds | builds |
|---|---|---|---|---|---|
| 52951110994 | pull_request | 336 s | 613 | 134+111 = 245 | 2 x (app + test) |
| 52938170049 | pull_request | 312 s | 570 | 101+115 = 216 | same |

After the change the build runs once and every lane downloads the set and
inspects its APKs instead of spending 100-155 seconds on Gradle (Settings,
about 35 MB per lane). Expected from these numbers, **not measured**: about 20%
fewer job seconds for Settings, and a wall-clock cost of the serial producer
stage, as in the Short-video pilot (job seconds 850 -> 720-749, wall 5.8 -> 7.5
minutes). Record the real producer, lane and wall times from Actions before
claiming any saving.

## Host controls

```
python3 -B -m unittest discover -s scripts/ci_pair -p 'test_*.py' -v
```

They cover identity for all three events, bindings, service metadata, archive
members, forged subjects, manifest/version/signer inspection, the two-build
debug signer, the build/download/stage flows, the real `download` entry with a
synthetic service, the single-source profile, and the workflow/observer contract
of both workflows with negative controls. They do not replace the actual Actions
artifact round trip or the Android 19/21/28/30 lanes.
