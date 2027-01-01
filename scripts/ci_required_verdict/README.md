# CI 2.1 P4: Unified Required Verdict Simulator (Shadow Only)

Offline, credential-free shadow evaluator for the proposed `CI / Required Verdict` merge gate.

- Reuses primitive validators from [`scripts/ci_verdict/shadow.py`](../ci_verdict/shadow.py) without modifying v1/v2 evaluators or any production workflow.
- Complements [`scripts/ci_release_guard/shadow.py`](../ci_release_guard/shadow.py) (`#350`), which governs downstream privileged `qa`/`new`/`repair`/`pages`/`netlify` boundaries.
- Every output strictly carries `shadow_only=True`, `merge_authorized=False`, and `replace_existing_checks=False`.
- No network access, no GitHub token, no branch protection edits, no secrets, and no side effects.

Run offline tests:

```bash
python3 -B -m unittest discover -s scripts/ci_required_verdict -p 'test_*.py' -v
```
