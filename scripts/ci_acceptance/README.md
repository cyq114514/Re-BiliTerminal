# CI 2.1 Final Acceptance Matrix & Verification Harness (Offline Specification)

Machine-readable specification and offline validator for the CI 2.1 final acceptance plan
prior to `v1.7.0 Clannad` release.

- Purely offline & read-only: triggers no GitHub Actions, touches no signing/release/deployment
  credentials, and never reports target KPIs as achieved measurements.
- A structurally valid synthetic ten-round bundle returns `STRUCTURAL_MATCH`, not acceptance.
  Real online retrieval and device checks remain `NOT_RUN`; readiness, merge, release and gate
  authority are always false. Reported offline-bundle metrics are not actual measured KPI values.
- The mandatory evidence policy and required matrix floor cannot be replaced by caller input.
- Validates static coverage completeness across execution order (Stages A–E), 10-round identical-APK
  stability protocol, device/API/shape/scale/feature regression matrix, 8 fault-injection suites,
  Scope Planner shadow zero-miss comparison, signing/release permission audit, and Phase 0
  baseline comparison criteria.

Run offline consistency checks:

```bash
python3 -B -m unittest discover -s scripts/ci_acceptance -p 'test_*.py' -v
```
