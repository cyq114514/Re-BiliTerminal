# Phase 2 — ten-round pilot admission census (offline, shadow only)

Base reviewed: main `713324eae537ac704057b6567da3394e0c0db433`, tree
`8fab52976cb3d943e180f07c0be328d3dabcc647`. This is an additive, local
feasibility experiment. **No workflow is installed; no CI was dispatched; no
real Android rounds were run.** It does not authenticate a caller, publish a
check, authorize execution, change the Standard device matrix, or replace any
R7/M6 gate. Source/host green is not real device green.

## Required pilot and current blockers

The intended round-watch pilot uses one original Standard Debug build archive
and ten consecutive first-attempt consumer workflow runs. Each consumes the
same unmodified app and androidTest APK bytes identified by producer merge SHA,
tree, two ordered parents, run/job/attempt, archive ID, archive SHA-256,
separate APK role SHA-256, and recipe digest. A new archive ID or producer/job
with the same bytes is a different input; no re-upload or rebuild substitutes
for the original. No cherry-picking passing runs: ten independent reservations,
one monolithic lane plus the **three** R7 required shards (40 distinct lane
executions, unique disposable host sessions and guest boots), every lane
uninterrupted first pass. A first red cannot be erased by a retry. Preserve the
full current monolithic methods, required methods, allowed skips and gates;
validate their partition with `build_shard_plan(..., include_monolithic=True)`.
The ordinary Standard matrix and API19/21/28 specialist paths remain required
elsewhere. This pilot does not establish the full project ten-round acceptance;
it covers a round-watch subset and is not a measured speedup.

Current source blockers, verified by reading R7 and existing workflows:

* `ui_shards/cli.py` instantiates `AdbShardBackend(serial=...)` without the
  trusted guest/host provisioner and emulator PID required by the real runner.
  Do not bypass either. The executor's optional `apk_dir=None` path yields no
  verified files and skips install; it must not be used for a real pilot.
* Caller-supplied context is copied into process `GITHUB_SHA`/`GITHUB_RUN_ID`
  etc. Those values do not authenticate a workflow, runner, or installation.
* R7 v1 artifact/collector binds producer run to consumer run. It cannot
  describe one original producer and ten distinct consumer runs; no rewriting
  the producer identity to pass the old contract. The producer subject in
  Standard is PR-only, with no equivalent main-dispatch subject today.
  Main SHA and a synthetic PR merge SHA can differ although the trees match.
  The census therefore binds the two commits separately, insists on identical
  tree, and does not claim this satisfies the existing runner contract.
* R7 external witness JSON is untrusted and the independent witness authority
  is unwired. M6/Required Verdict remains a separate evidence protocol, not an
  authentication source for these hypothetical guests or a replacement lane.
* Hosted runner label, job ID, status, artifact metadata, logs and time windows
  are platform observations, not independent proof of a guest's lifecycle,
  Android execution or actual installed APK hashes. No proof of privileged
  controller isolation has been established. Current main has no enforceable
  gate assumed; even a `protected=true` result is insufficient.

## Local admission/reservation and read-only census

The new module `ui_shards.pilot_admission` accepts an injected, existing
`ReadOnlyGitHubClient` (GET-only allowlisted GitHub API, existing safe archive
storage redirect with no Authorization forwarding). No network call is made
merely by importing it. No CLI dispatch or automatic polling is present.
Test code constructs an in-memory transport only. The required future
controller path `.github/workflows/ci21-ui-shard-pilot.yml` does **not** exist
on this candidate; the real check is intentionally blocked until a separately
audited controller exists.

A canonical externally pinned plan (SHA-256 over existing `shadow.sha`
canonical JSON, not a cryptographic proof of who created it) has these exact
fields:

| Field | Meaning |
| --- | --- |
| schema | integer 1 |
| producer | exact existing `cohort_inputs.FIELDS` pin; attempt 1; producer must be finished before declaration |
| pr | positive PR number, matched with original server run's unique PR and ordered base/head |
| controller | repository_id, separate main sha, same tree, different workflow_id, workflow_blob |
| standard_workflow_blob | exact Standard workflow blob on both producer merge and main controller |
| topology | `3shard` only; no replacement with 4-shard topology |
| policy_sha256 | existing R7 policy built using local source inventory and original producer subject |
| declared_at / deadline | strict UTC seconds; active window at most 7 days; strictly within producer retention |
| slots | precisely 10 ordered numbers (1–10), unique nonzero 64-hex nonce each |

The supplied source tree is used only as an offline schema/inventory input,
not independently attested to be the pinned commit. Plan must be frozen before
dispatch in a future trusted controller. A second canonical reservation pin
has schema 1, plan_sha256, bound_at, and slots with number, nonce, unique run,
registered_at, and exactly four job bindings (lane -> job + registered_at).
Each platform run must have the fixed registered run title containing plan
digest, ordinal and nonce, exact controller workflow ID/path/name, same
repository and main SHA/ref, workflow_dispatch event, attempt 1 and consecutive
run numbers. Each exact job ID belongs to its reserved run/attempt, fixed lane,
workflow and hosted runner label. Terminal statuses remain raw counters:
**no status is translated into a product/infra verdict**. All slot bindings
must have been sealed before any job started by a strictly ordered second.
Equal-second ordering is ambiguous and rejected. The two SHA pins and their
declared timestamps are consistency checks only: a caller can fabricate them,
so they cannot prove real preregistration. An independent trusted reservation
log is required.

The census independently checks exact producer archive bytes and the existing
strict upload log and subject contract; checks source and workflow blobs,
platform branch/run/job IDs, titles, first attempts and time windows; then
optionally checks the existing offline ledger and 40 artifact metadata records
against those job reservations. GET requests are bounded by the existing
80-request ceiling. Check-specific failures stop admission; no token, raw log,
response text or raw artifact is included in the report. The public census boundary publishes only a fixed reason-code vocabulary, including for malformed fixture transport exceptions or local ledger validation errors; unknown errors fall back to `platform-or-evidence-unavailable`. Consumer artifact
metadata, even with exact name, digest, run and temporal ordering, is **not**
proof that the named job uploaded it. No consumer archives or boot receipts
are downloaded/replayed as execution evidence. Metadata is observational and
not an atomic GitHub snapshot, and prior observations cannot rule out a later
rerun. Final main pin is rechecked; it doesn't authenticate a controller.

Even a complete synthetic positive census returns
`real_rounds_verified=0`, `consumer_raw_evidence_verified=false`,
`trusted_observer_verified=false`, `installer_verified=false`,
`provisioner_verified=false`, `real_android_verified=false`,
`ready_for_maintainer_review=false`, `merge_authorized=false`,
`device_execution_authorized=false`, `dispatch_authorized=false`,
`release_authorized=false`, and `replace_existing_gate=false`.

Example local verification (synthetic ZIP and synthetic API metadata only):

```sh
python3 -B -m unittest discover -s scripts/ui_shards -p test_pilot_admission.py -v
```

## Feasibility path, not an executed workflow

1. Confirm trusted-main governance and independently audited controller.
   Do not count workflow `if` or a shell check of environment variables as
   access control. A trusted controller must not run arbitrary PR code with
   write credentials. Future pilot workflow should have only job-specific
   `actions: read` and `contents: read`, no repository/business/signing
   secrets, no release/site path, immutable checkout and no persisted git
   credentials. Existing ordinary workflows remain unchanged.
2. Wire real isolated AVD provisioning, exact runner/emulator process and
   guest boot/session identity, APK file verification before install and
   actual installed package/certificate/hash read-back after install.
   Preserve standard preflight, exercise all original gates, and no
   unverified fallback to a preinstalled app. Build once; consume by exact
   original artifact ID, raw archive digest and both APK role digests. Verify
   recipe/toolchain/dependencies using independent provenance.
3. Introduce cross-run producer/consumer receipt protocol with separate,
   immutable identity domains. Never substitute the original run ID, SHA,
   merge parents or artifact ID with consumer identity. Full consumer archive
   plus actual upload/job binding and independently authenticated guest/runner
   evidence remain necessary; existing M6/R7 authority restrictions remain.
4. Implement producer manifest and independent preregistration authority with
   an audited staging barrier: freeze the full ten slots before dispatch;
   bind all observed immutable run/job IDs before any test/guest start. If
   platform assigns job IDs only after scheduling or lacks an independently
   enforced barrier, redesign the reservation protocol; do not fake an earlier
   timestamp. A dispatch response/run ID itself is not a trusted reservation
   or permission. This source does not implement the controller or barrier.
5. Only after these conditions are met, independently review the actual
   shadow-only workflow and then run the real pilot with bounded runner use
   (40 distinct round-watch lane jobs, plus remaining Standard coverage as
   separately required). Keep real first failures and incomplete runs; do not
   use repeated reruns to chase 10 green ones. Validate actual raw archives
   and witnesses with future protocol. Any timing or reliability improvement
   requires measured comparable before/after samples; no measurements yet.

Official references (accessed during feasibility review):
[workflow dispatch event](https://docs.github.com/en/actions/reference/workflows-and-actions/events-that-trigger-workflows)
requires workflow definition on the default branch but allows dispatch against
other refs, so default presence is not a ref security boundary;
[manual run](https://docs.github.com/en/actions/how-tos/manage-workflow-runs/manually-run-a-workflow)
has selectable branch;
[REST workflows](https://docs.github.com/en/rest/actions/workflows) current
versioned dispatch responses can return an ID, but the deployed API version and
controller integration must be verified before relying on it;
[REST jobs](https://docs.github.com/en/rest/actions/workflow-jobs) exposes
platform job and runner metadata, not guest attestations;
[cross-run artifact retrieval](https://docs.github.com/en/actions/tutorials/store-and-share-data)
requires specifying the run/repository and read credentials. These are platform
capabilities, not evidence that the proposed pilot currently runs.

No actual workflow dispatch, emulator, Android build, signing, protected
environment, admin setting, permission modification, release or deployment
was performed in this source-only candidate.
