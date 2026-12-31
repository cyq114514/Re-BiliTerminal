# CI 2.1 · Frozen shadow scheduling comparison (2026-12-31 UTC)

This is a **historical comparison of scheduling, not a verdict**. No workflow,
dispatch, artifact, retry, permission, required check or signed build has been
changed. No runner minutes saved; no test result is upgraded.

| Exact candidate (base `acf7fc66`) | Suggested by frozen risk.py | Observed Standard UI steps | Observed dedicated workflow rows | Standard elapsed* |
| --- | --- | --- | --- | --- |
| [#341](https://github.com/cyq114514/Re-BiliTerminal/pull/341) head `4b1ccf71`, merge `0dd3fc1e`, tree `43385822` | FULL: four profiles, ten workflows, cache | [round + small](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52938806651), both job/step success; no square or standard-phone job | [short-video](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52938807620) only (1/10; 3 API jobs + producer) | 33m02s |
| [#342](https://github.com/cyq114514/Re-BiliTerminal/pull/342) head `6abec868`, merge `bd31f9ac`, tree `82f6571a` | FULL: same | [all four](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52938170137), job/step success | 8/10 scheduled; 7 workflow successes, [Indexed DASH](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52938170079/job/163900261979) API28 cancelled (19/21 successful); settings and visual-contract did not run | 31m50s |

\*Elapsed from GitHub's `updated_at − run_started_at` for the terminal run, not
billed runner minutes, device-test duration, or a causal efficiency comparison.
The FULL shadow includes indirect/unknown inputs; the GitHub path filters don't
implement this recommendation. The 9 and 2 absent specialist workflows are
**observed not run for these heads, not 11 proven product bugs**. L1 debug build,
JVM and repo checks have platform job receipts in both Standard runs. No complete
lintDebug/L1 attestation. Cache pilot job success observed for both. Advisory
success is not product coverage. Both branch-conditioned Watch runs were skipped,
not passed. #341's additional ready-for-review host run is not another device
run. The tested #341 tree equals [the landed tree](https://github.com/cyq114514/Re-BiliTerminal/commit/6c61f9afb813ffd0a563f809a9f360031fc4dfc9);
#342 is a historical candidate, not evidence for its current head.

## Collection and replay

`ci-2.1-scope-census-20261231.json` is a normalized two-sample capture, not a
trusted attestation. For each candidate, Git's actual tested synthetic commit
and ordered base/head were inspected; checkout logs of the [#341](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52938807299/job/163899652731)
and [#342](https://github.com/cyq114514/Re-BiliTerminal/actions/runs/52938170051/job/163897625391)
advisory jobs confirm these candidates. For each relevant workflow, first-attempt
checkout job output of `git log -1 --format=%H` matched the same merge, not merely
the PR head. `GET actions/runs?head_sha=<head>&event=pull_request&per_page=100`
returned 5 and 11 terminal rows respectively. `GET actions/runs/<run>/attempts/1/jobs?per_page=100` returned complete job inventories. Each job's
run, head and terminal status were checked. CI workflow elapsed, run conclusion,
job conclusion and exact Standard UI test step conclusion have separate meanings.
Only job/step names and terminal statuses, IDs and public SHAs retained.
Checkout in **one** job per run does not prove all devices installed those bytes.
GitHub's merged-PR run record can have an empty `pull_requests` array, hence do
not use the head alone. Existing `candidate_audit.py` intentionally has stronger
requirements, including current PR state and receipt checks. Do not weaken it to
replay archived samples.

Use trusted tooling whose planner and workflow definitions match the archived revision and check out the **archived merge SHA** (depth >=2)
in an isolated directory. Build a historical event using that PR's original
base, head, repo, head ref and draft state, and run existing
`risk.from_event(event, merge, repo)` from the merge checkout.
`shadow_compare.compare(plan, census[str(pr)])` joins the result to this capture.
The function never authenticates caller data. A trusted collector must recheck
inventory completeness and Git identities; do not trust PR-authored fixtures,
rerun results mixed across attempts, job-name-only matches, or a self-declared
count as evidence. Missing expected rows on a complete inventory become NOT_RUN;
unbound, partial or inconsistent relevant inputs become UNKNOWN; successful
workflow conclusions do not attest skipped or untested work, and cancellations remain cancellations, so all job results
remain visible and product evidence is always NOT_RUN. This comparer only
contrasts Standard UI and specialist scheduling. It does not attest JUnit,
in-guest terminal gates, L1/cache receipts, PNGs, APKs or Release coverage.
The pre-existing operator audit remains responsible for stronger partial receipts.
A skipped specialist with no checkout cannot be bound by head alone: UNKNOWN,
never a green result. Head-only extras are explicitly not candidate evidence.

## Before actual routing

1. Shadow a consecutive cohort, including eligible docs/search/reply changes,
   mixed/unknown/build/CI changes, deletions, renames, forks and base/head drift.
   These two FULL examples alone do **not** validate reducing any jobs.
2. Track both under-selection (a running lane would have been dropped) and
   over-selection (e.g. FULL proposals not executed by path filters), counts of
   unknown/unverified evidence, actual guest-start seconds and complete L1
   on every PR. Missing lint proof and absent workflow dispatch are blockers,
   not optimization victories. No extrapolated savings.
3. Earliest safe pilot is **additive only**: the trusted scheduler can later
   request one missing low-cost host lane on internal candidates without disabling
   any existing checks. Require current-candidate evidence and trusted base-side
   policy first. Keep draft transitions, specialists, signed/Release separation,
   full nightly, newer main, unknown paths and external PRs conservative.
   Never enable production suppression simply because this report has no errors.
