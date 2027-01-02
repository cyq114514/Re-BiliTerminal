# CI 2.1 Final Acceptance Matrix & Verification Harness (Offline Specification)

Machine-readable specification and offline validator for the CI 2.1 final acceptance plan
prior to `v1.7.0 Clannad` release.

- Purely offline & read-only: triggers no GitHub Actions, touches no signing/release/deployment
  credentials, and never reports target KPIs as achieved measurements.
- A structurally valid synthetic ten-round bundle returns `STRUCTURAL_MATCH`, not acceptance.
  Real online retrieval and device checks remain `NOT_RUN`; readiness, merge, release and gate
  authority are always false. Reported offline-bundle metrics are not actual measured KPI values.
- The mandatory evidence policy and all 37 required matrix combinations cannot be replaced by caller input.
- Across the ten rounds, run IDs, jobs and guests must be distinct. One immutable artifact ID
  may have multiple distinct entries for the same producer, never a second producer or repeated
  entry; the frozen APK-pair artifact ID and digests are not lane evidence.
- `offline_bundle_uninterrupted_first_pass_rounds` separates first-pass claims from structurally
  valid pre-APK INFRA retries; `reported_first_failures` records claims (not trusted execution).
  A STRUCTURAL_MATCH after a retry is not ten uninterrupted first passes. The Phase 2 pilot
  has a separate first-attempt policy; do not substitute M6's structural output for its witness.
- Validates static coverage completeness across execution order (Stages A–E), 10-round identical-APK
  stability protocol, device/API/shape/scale/feature regression matrix, 8 fault-injection suites,
  Scope Planner shadow zero-miss comparison, signing/release permission audit, and Phase 0
  baseline comparison criteria.

Run offline consistency checks:

```bash
python3 -B -m unittest discover -s scripts/ci_acceptance -p 'test_*.py' -v
```
