#!/usr/bin/env python3
"""Shadow-only monolithic vs sharded A/B comparator and raw-reverified cohort aggregator.

Security & trust-boundary invariants (R5 + R6):
- NEVER trusts caller-supplied summary booleans, conclusions, origins, guest IDs, or timings.
- `aggregate_shadow_rounds()` ALWAYS re-computes every round from raw confined artifacts on
  disk against a pinned `policy`, `policy_sha256`, and `now_utc`.
- **Separates local structural verification from real-device verification**:
  - `structural_evidence_valid` / `structural_cohort_valid` checks format, authoritative
    repo validators, `#371` v2 protocol parity, checkpoints, timing, and cross-round uniqueness.
    Format-complete local or simulated-cloned artifacts NEVER self-certify as real Android.
  - `trusted_witness_verified`, `real_android_verified`, and `ready_for_maintainer_review`
    are ALWAYS `False` unless an independent out-of-band `trusted_witness` (trusted CI
    producer + server-side run/attempt/job/artifact digests + APK pair + host-OS AVD process
    identity) independently matches every observed lane and attempt.
- **Immutable 10-round floor (`MIN_REAL_ACCEPTANCE_ROUNDS = 10`)**:
  - Fewer than 10 rounds or `required_rounds < 10` can ONLY emit diagnostics
    (`diagnostic_only=True`, `ready_for_maintainer_review=False`).
- Never modifies production workflows, never authorizes merge, never replaces existing gates.
"""
import copy
import json
import math
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[2]
for extra in (ROOT / "scripts", ROOT / "scripts/ci_verdict"):
    if str(extra) not in sys.path:
        sys.path.insert(0, str(extra))

import shadow as verdict_v1
from ui_shards.collector import (
    INDEPENDENT_WITNESS_AUTHORITY_WIRED,
    UNVERIFIED_WITNESS_AUTHORITY_REASON,
    collect_and_evaluate,
)
from ui_shards.executor import (
    ORIGIN_REAL_AVD,
    ORIGIN_SIMULATED,
    REQUIRED_TERMINAL_CHECKPOINTS,
    VALID_ORIGINS,
    is_valid_real_host_process_id,
    parse_utc_timestamp,
)
from ui_shards.plan import MONOLITHIC_LANE_ID, SHARD_GROUP_ID

SCHEMA_VERSION = 3
MIN_REAL_ACCEPTANCE_ROUNDS = 10
DEFAULT_REQUIRED_ROUNDS = MIN_REAL_ACCEPTANCE_ROUNDS
COMPARISON_KEYS = (
    "EQUIVALENT_PASS",
    "EQUIVALENT_BLOCKING",
    "DIVERGENT_VERDICT",
    "INCOMPLETE_EVIDENCE",
)


def _percentile(values, pct: float):
    """Deterministic nearest-rank percentile on sorted finite numeric values."""
    if not values:
        return None
    ordered = sorted(float(v) for v in values)
    idx = max(0, min(len(ordered) - 1, math.ceil((pct / 100.0) * len(ordered)) - 1))
    return round(ordered[idx], 3)


def _is_valid_candidate(cand) -> bool:
    try:
        verdict_v1.candidate(cand)
        return True
    except (verdict_v1.Invalid, TypeError, KeyError, AttributeError):
        return False


def _extract_lane_receipt(lane_id: str, inventory: dict, receipts: dict):
    lane_inv = inventory.get("lanes", {}).get(lane_id)
    if not isinstance(lane_inv, dict):
        return None
    attempts = lane_inv.get("attempts") or []
    if not attempts:
        return None
    chosen = None
    for ref in attempts:
        raw = receipts.get("entries", {}).get(ref.get("receipt_sha256"))
        if raw is not None and raw.get("terminal"):
            chosen = raw
    if chosen is None:
        last_sha = attempts[-1].get("receipt_sha256")
        chosen = receipts.get("entries", {}).get(last_sha)
    return chosen


def _aggregate_sharded_receipts(policy: dict, shard_group: str, inventory: dict, receipts: dict):
    grp = policy.get("shard_groups", {}).get(shard_group, {})
    shard_lanes = sorted(grp.get("shards", []))
    methods = {}
    skip_details = {}
    gates = {}
    duplicate_methods = []
    missing_shards = []
    gate_conflicts = {}

    for lid in shard_lanes:
        raw = _extract_lane_receipt(lid, inventory, receipts)
        if raw is None:
            missing_shards.append(lid)
            continue
        for mid, st in sorted(raw.get("methods", {}).items()):
            if mid in methods:
                duplicate_methods.append(mid)
            methods[mid] = st
        for mid, detail in sorted(raw.get("skip_details", {}).items()):
            skip_details[mid] = detail
        for gname, gst in sorted(raw.get("gates", {}).items()):
            if gname in gates and gates[gname] != gst:
                if gates[gname] == "PASS":
                    gates[gname] = gst
                gate_conflicts[gname] = sorted({gates[gname], gst})
            else:
                gates[gname] = gst

    return {
        "shard_lanes": shard_lanes,
        "methods": methods,
        "skip_details": skip_details,
        "gates": gates,
        "duplicate_methods": sorted(set(duplicate_methods)),
        "missing_shards": missing_shards,
        "gate_conflicts": gate_conflicts,
    }


def _compute_ab_diffs(policy: dict, monolithic_lane: str, shard_group: str, inventory: dict, receipts: dict):
    mono_raw = _extract_lane_receipt(monolithic_lane, inventory, receipts)
    mono_methods = dict(mono_raw.get("methods", {})) if mono_raw else {}
    mono_skips = dict(mono_raw.get("skip_details", {})) if mono_raw else {}
    mono_gates = dict(mono_raw.get("gates", {})) if mono_raw else {}

    sharded = _aggregate_sharded_receipts(policy, shard_group, inventory, receipts)
    sh_methods = sharded["methods"]
    sh_skips = sharded["skip_details"]
    sh_gates = sharded["gates"]

    mono_keys = set(mono_methods)
    sh_keys = set(sh_methods)
    only_mono = sorted(mono_keys - sh_keys)
    only_sh = sorted(sh_keys - mono_keys)

    status_diffs = {}
    for mid in sorted(mono_keys & sh_keys):
        if mono_methods[mid] != sh_methods[mid]:
            status_diffs[mid] = {"monolithic": mono_methods[mid], "sharded": sh_methods[mid]}

    skip_reason_diffs = {}
    for mid in sorted(set(mono_skips) | set(sh_skips)):
        m_reason = (mono_skips.get(mid) or {}).get("reason")
        s_reason = (sh_skips.get(mid) or {}).get("reason")
        if m_reason != s_reason:
            skip_reason_diffs[mid] = {"monolithic": m_reason, "sharded": s_reason}

    expected_gates = set(policy.get("shard_groups", {}).get(shard_group, {}).get("expected_gates", []))
    all_gates = sorted(expected_gates | set(mono_gates) | set(sh_gates))
    gate_status_diffs = {}
    missing_in_mono = []
    missing_in_sh = []
    for g in all_gates:
        ms = mono_gates.get(g)
        ss = sh_gates.get(g)
        if ms is None:
            missing_in_mono.append(g)
        if ss is None:
            missing_in_sh.append(g)
        if ms != ss:
            gate_status_diffs[g] = {"monolithic": ms, "sharded": ss}

    expected_methods = len(policy.get("lanes", {}).get(monolithic_lane, {}).get("expected_methods", []))
    method_diff = {
        "expected_method_count": expected_methods,
        "monolithic_method_count": len(mono_methods),
        "sharded_method_count": len(sh_methods),
        "only_in_monolithic": only_mono,
        "only_in_sharded": only_sh,
        "duplicate_in_sharded": sharded["duplicate_methods"],
        "status_diffs": status_diffs,
        "skip_reason_diffs": skip_reason_diffs,
        "exact_match": (
            mono_raw is not None
            and not sharded["missing_shards"]
            and not only_mono
            and not only_sh
            and not sharded["duplicate_methods"]
            and not status_diffs
            and not skip_reason_diffs
            and len(mono_methods) == expected_methods
        ),
    }
    gate_diff = {
        "expected_gate_count": len(expected_gates),
        "monolithic_gates": mono_gates,
        "sharded_gates": sh_gates,
        "missing_in_monolithic": missing_in_mono,
        "missing_in_sharded": missing_in_sh,
        "gate_status_diffs": gate_status_diffs,
        "exact_match": (
            mono_raw is not None
            and not sharded["missing_shards"]
            and not missing_in_mono
            and not missing_in_sh
            and not gate_status_diffs
        ),
    }
    return method_diff, gate_diff


def _round_checkpoints_complete(verified_checkpoints: dict, required_lanes) -> bool:
    expected_set = set(REQUIRED_TERMINAL_CHECKPOINTS)
    for lid in required_lanes:
        per_exec = verified_checkpoints.get(lid) or {}
        if not any(set(cps) == expected_set for cps in per_exec.values()):
            return False
    return True


def compare_shadow_round(
    policy: dict,
    policy_sha256: str,
    artifacts_root: Path,
    now_utc: str,
    *,
    monolithic_lane: str = MONOLITHIC_LANE_ID,
    shard_group: str = SHARD_GROUP_ID,
    allow_simulated: bool = False,
    round_id: str = None,
    trusted_witness: dict = None,
) -> dict:
    """Evaluate one monolithic + sharded shadow round from raw confined artifacts via #371.

    Clearly separates structural verification (`structural_evidence_valid`) from independent
    real-device verification (`trusted_witness_verified` / `real_android_verified`).
    """
    verdict_v1.check(verdict_v1.sha(policy) == policy_sha256, "policy-pin-mismatch")
    verdict_v1.candidate(policy.get("candidate"))
    verdict_v1.check(parse_utc_timestamp(now_utc) is not None, "invalid-now-utc")
    if monolithic_lane not in policy.get("lanes", {}):
        raise ValueError(f"monolithic lane missing from policy: {monolithic_lane}")
    if shard_group not in policy.get("shard_groups", {}):
        raise ValueError(f"shard group missing from policy: {shard_group}")

    raw_root = Path(artifacts_root)
    canonical_root = str(raw_root.resolve()) if raw_root.exists() and not raw_root.is_symlink() else None

    res = collect_and_evaluate(
        policy,
        policy_sha256,
        raw_root,
        now_utc,
        compare_monolithic=monolithic_lane,
        compare_shard_group=shard_group,
        allow_simulated=allow_simulated,
        trusted_witness=trusted_witness,
    )
    verdict = res["verdict"]
    cmp_raw = verdict.get("monolithic_vs_sharded") or {}
    comparison = cmp_raw.get("comparison", "INCOMPLETE_EVIDENCE")
    reasons = list(cmp_raw.get("reasons", []))

    method_diff, gate_diff = _compute_ab_diffs(
        policy, monolithic_lane, shard_group, res["inventory"], res["receipts"]
    )

    if comparison == "EQUIVALENT_PASS" and (not method_diff["exact_match"] or not gate_diff["exact_match"]):
        comparison = "DIVERGENT_VERDICT"
        reasons = sorted(set(reasons) | {"ab-method-or-gate-diff"})

    origin = res["evidence_origin"]
    if not allow_simulated and origin != ORIGIN_REAL_AVD:
        comparison = "INCOMPLETE_EVIDENCE"
        reasons = sorted(set(reasons) | {"simulated-evidence-rejected-in-real-mode"})

    shard_lanes = sorted(policy["shard_groups"][shard_group]["shards"])
    required_lanes = [monolithic_lane] + shard_lanes
    expected_min_guests = len(required_lanes)

    observed_pairs = list(res.get("observed_pairs", []))
    observed_pair_details = res.get("observed_pair_details", {})
    observed_pair_sha = observed_pairs[0] if len(observed_pairs) == 1 else None
    observed_pair_content_sha = None
    if observed_pair_sha is not None and observed_pair_sha in observed_pair_details:
        p_obj = observed_pair_details[observed_pair_sha]
        if all(k in p_obj for k in ("subject", "variant", "recipe_sha256", "app_sha256", "test_sha256")):
            observed_pair_content_sha = verdict_v1.sha({
                "subject": p_obj["subject"],
                "variant": p_obj["variant"],
                "recipe_sha256": p_obj["recipe_sha256"],
                "app_sha256": p_obj["app_sha256"],
                "test_sha256": p_obj["test_sha256"],
            })

    observed_runs = list(res.get("observed_runs", []))
    observed_jobs = list(res.get("observed_jobs", []))
    observed_boot_ids = list(res.get("observed_boot_ids", []))
    observed_host_procs = list(res.get("observed_host_procs", []))
    verified_cps = res.get("verified_checkpoints", {})
    checkpoints_complete = _round_checkpoints_complete(verified_cps, required_lanes)

    lane_timing = res.get("lane_timing", {})
    timing_complete = True
    sharded_wall_by_lane = {}
    mono_entry = lane_timing.get(monolithic_lane)
    if (
        isinstance(mono_entry, dict)
        and mono_entry.get("valid") is True
        and isinstance(mono_entry.get("duration_seconds"), (int, float))
        and mono_entry["duration_seconds"] > 0
    ):
        mono_wall = round(float(mono_entry["duration_seconds"]), 3)
    else:
        mono_wall = None
        timing_complete = False

    for lid in shard_lanes:
        entry = lane_timing.get(lid)
        if (
            isinstance(entry, dict)
            and entry.get("valid") is True
            and isinstance(entry.get("duration_seconds"), (int, float))
            and entry["duration_seconds"] > 0
        ):
            sharded_wall_by_lane[lid] = round(float(entry["duration_seconds"]), 3)
        else:
            sharded_wall_by_lane[lid] = None
            timing_complete = False

    if timing_complete and sharded_wall_by_lane:
        sharded_max_wall = round(max(sharded_wall_by_lane.values()), 3)
        sharded_total_runner = round(sum(sharded_wall_by_lane.values()), 3)
        wall_delta = round(sharded_max_wall - mono_wall, 3)
    else:
        sharded_max_wall = None
        sharded_total_runner = None
        wall_delta = None

    if comparison == "EQUIVALENT_PASS":
        completeness_errors = []
        if observed_pair_sha is None or cmp_raw.get("distinct_apk_pairs") != 1:
            completeness_errors.append("missing-or-ambiguous-apk-pair")
        if not observed_runs or len(observed_jobs) < expected_min_guests:
            completeness_errors.append("missing-or-invalid-run-attempt-binding")
        if not checkpoints_complete:
            completeness_errors.append("incomplete-round-guest-checkpoints")
        if len(observed_boot_ids) < expected_min_guests:
            completeness_errors.append("missing-boot-id-evidence")
        if len(observed_host_procs) < expected_min_guests:
            completeness_errors.append("missing-host-process-identity")
        elif origin == ORIGIN_REAL_AVD and not all(is_valid_real_host_process_id(hp) for hp in observed_host_procs):
            completeness_errors.append("simulated-host-process-in-real-mode")
        if not timing_complete:
            completeness_errors.append("missing-or-invalid-timing-evidence")
        if completeness_errors:
            comparison = "INCOMPLETE_EVIDENCE"
            reasons = sorted(set(reasons) | set(completeness_errors))

    structural_valid = (
        comparison == "EQUIVALENT_PASS"
        and bool(res.get("structural_evidence_valid"))
        and checkpoints_complete
        and timing_complete
        and observed_pair_sha is not None
        and len(observed_boot_ids) >= expected_min_guests
        and len(observed_host_procs) >= expected_min_guests
    )
    witness_matched = bool(res.get("witness_structure_matched"))
    witness_ok = bool(res.get("trusted_witness_verified")) and INDEPENDENT_WITNESS_AUTHORITY_WIRED
    witness_issues = list(res.get("trusted_witness_issues", []))
    witness_meta = dict(res.get("trusted_witness_meta", {}))

    # Offline candidate invariant (R7): real Android verification is ALWAYS False until an
    # independent cryptographic verifier or trusted read-only server collector is wired up!
    real_verified = (
        INDEPENDENT_WITNESS_AUTHORITY_WIRED
        and origin == ORIGIN_REAL_AVD
        and structural_valid
        and witness_ok
        and bool(res.get("real_android_verified"))
        and all(is_valid_real_host_process_id(hp) for hp in observed_host_procs)
    )

    return {
        "schema": SCHEMA_VERSION,
        "kind": "shadow-round-comparison",
        "reverified_from_raw_artifacts": True,
        "shadow_only": True,
        "merge_authorized": False,
        "replace_existing_gate": False,
        "round_id": round_id or raw_root.name,
        "artifacts_root": str(raw_root),
        "canonical_artifacts_root": canonical_root,
        "evaluated_at": now_utc,
        "candidate": copy.deepcopy(policy["candidate"]),
        "policy_sha256": policy_sha256,
        "inventory_sha256": res["inventory_sha256"],
        "observed_pair_sha256": observed_pair_sha,
        "observed_pair_content_sha256": observed_pair_content_sha,
        "observed_runs": observed_runs,
        "observed_jobs": observed_jobs,
        "monolithic_lane": monolithic_lane,
        "shard_group": shard_group,
        "evidence_origin": origin,
        "simulated_evidence_only": origin == ORIGIN_SIMULATED,
        "structural_evidence_valid": structural_valid,
        "witness_structure_matched": witness_matched,
        "trusted_witness_verified": witness_ok,
        "trusted_witness_issues": witness_issues,
        "trusted_witness_meta": witness_meta,
        "real_android_verified": real_verified,
        "comparison": comparison,
        "monolithic_status": cmp_raw.get("monolithic_status", "UNKNOWN"),
        "sharded_status": cmp_raw.get("sharded_status", "UNKNOWN"),
        "distinct_apk_pairs": cmp_raw.get("distinct_apk_pairs", 0),
        "monolithic_guests": cmp_raw.get("monolithic_guests", 0),
        "sharded_guests": cmp_raw.get("sharded_guests", 0),
        "reasons": sorted(set(reasons)),
        "observed_boot_ids": observed_boot_ids,
        "observed_host_procs": observed_host_procs,
        "verified_checkpoints": verified_cps,
        "checkpoints_complete": checkpoints_complete,
        "timing_complete": timing_complete,
        "method_diff": method_diff,
        "gate_diff": gate_diff,
        "timing": {
            "monolithic_wall_seconds": mono_wall,
            "sharded_wall_by_lane": sharded_wall_by_lane,
            "sharded_max_wall_seconds": sharded_max_wall,
            "sharded_total_runner_seconds": sharded_total_runner,
            "wall_time_delta_seconds": wall_delta,
            "lane_timing": lane_timing,
        },
        "diagnostics": res["diagnostics"],
        "verdict": verdict,
    }


def _diagnose_untrusted_summary_dict(item: dict) -> list:
    """Inspect an unverified caller-supplied summary dict strictly to surface missing-evidence reasons."""
    found = []
    if not _is_valid_candidate(item.get("candidate")):
        found.append("missing-or-invalid-candidate")
    if not item.get("observed_boot_ids"):
        found.append("missing-boot-id-evidence")
    if not item.get("observed_host_procs"):
        found.append("missing-host-process-identity")
    timing = item.get("timing")
    if (
        not isinstance(timing, dict)
        or not isinstance(timing.get("monolithic_wall_seconds"), (int, float))
        or isinstance(timing.get("monolithic_wall_seconds"), bool)
        or timing.get("monolithic_wall_seconds", 0) <= 0
        or not isinstance(timing.get("sharded_max_wall_seconds"), (int, float))
        or isinstance(timing.get("sharded_max_wall_seconds"), bool)
        or timing.get("sharded_max_wall_seconds", 0) <= 0
    ):
        found.append("missing-or-invalid-timing-evidence")
    if not item.get("observed_runs"):
        found.append("missing-or-invalid-run-attempt-binding")
    if not item.get("observed_pair_sha256"):
        found.append("missing-verified-apk-pair")
    return found


def aggregate_shadow_rounds(
    round_sources,
    *,
    policy: dict = None,
    policy_sha256: str = None,
    now_utc: str = None,
    monolithic_lane: str = MONOLITHIC_LANE_ID,
    shard_group: str = SHARD_GROUP_ID,
    required_rounds: int = DEFAULT_REQUIRED_ROUNDS,
    allow_simulated: bool = False,
    trusted_witness: dict = None,
) -> dict:
    """Re-verify every round from raw confined disk artifacts and evaluate structural vs real readiness.

    Key R6 invariants:
    - Local structural validation (`structural_cohort_valid`) is strictly separated from
      real-device verification (`trusted_witness_verified` / `real_android_verified`) and
      formal acceptance readiness (`ready_for_maintainer_review`).
    - Without an independent out-of-band `trusted_witness` (trusted CI producer + server
      run/attempt/job/artifact digests + APK pair + host AVD process identity),
      `trusted_witness_verified`, `real_android_verified`, and `ready_for_maintainer_review`
      are ALWAYS `False`.
    - Formal real-acceptance floor is IMMUTABLY `MIN_REAL_ACCEPTANCE_ROUNDS = 10`: passing
      `required_rounds < 10` or fewer than 10 rounds produces diagnostics ONLY
      (`diagnostic_only=True`, `ready_for_maintainer_review=False`).
    - `shadow_only` is ALWAYS True; `merge_authorized` and `replace_existing_gate` are ALWAYS False.
    """
    sources = list(round_sources or [])
    counts = {k: 0 for k in COMPARISON_KEYS}
    structural_blocking = []
    acceptance_blocking = []
    cohort_witness_issues = []

    req_valid = isinstance(required_rounds, int) and not isinstance(required_rounds, bool) and required_rounds >= 1
    if not req_valid:
        requested_rounds = 0
        effective_required_rounds = MIN_REAL_ACCEPTANCE_ROUNDS
        structural_blocking.append("invalid-required-rounds")
        acceptance_blocking.append("invalid-required-rounds")
    else:
        requested_rounds = required_rounds
        effective_required_rounds = max(MIN_REAL_ACCEPTANCE_ROUNDS, required_rounds)
        if required_rounds < MIN_REAL_ACCEPTANCE_ROUNDS:
            acceptance_blocking.append(
                f"below-minimum-real-acceptance-rounds:{required_rounds}<{MIN_REAL_ACCEPTANCE_ROUNDS}"
            )

    diagnostic_only = (
        not req_valid
        or requested_rounds < MIN_REAL_ACCEPTANCE_ROUNDS
        or len(sources) < MIN_REAL_ACCEPTANCE_ROUNDS
    )

    if not sources:
        structural_blocking.append("no-shadow-rounds")
        if trusted_witness is None:
            cohort_witness_issues.append("missing-independent-trusted-witness")
        all_blocking = sorted(set(structural_blocking + acceptance_blocking + cohort_witness_issues))
        return {
            "schema": SCHEMA_VERSION,
            "kind": "shadow-cohort-summary",
            "reverified_from_raw_artifacts": False,
            "shadow_only": True,
            "merge_authorized": False,
            "replace_existing_gate": False,
            "minimum_real_acceptance_rounds": MIN_REAL_ACCEPTANCE_ROUNDS,
            "requested_rounds": requested_rounds,
            "required_rounds": effective_required_rounds,
            "diagnostic_only": True,
            "total_rounds": 0,
            "reverified_rounds": 0,
            "evidence_origin": "mixed-or-unknown",
            "simulated_evidence_only": False,
            "structural_cohort_valid": False,
            "structural_blocking_reasons": sorted(set(structural_blocking)),
            "witness_structure_matched": False,
            "trusted_witness_verified": False,
            "trusted_witness_issues": sorted(set(cohort_witness_issues)),
            "real_android_verified": False,
            "ready_for_maintainer_review": False,
            "counts": counts,
            "blocking_reasons": all_blocking,
            "cross_round_boot_id_collisions": [],
            "cross_round_host_proc_collisions": [],
            "timing_summary": {},
            "rounds": [],
        }

    # Validate out-of-band cohort witness container (never read from artifacts_root).
    witness_rounds_map = None
    if trusted_witness is None:
        cohort_witness_issues.append("missing-independent-trusted-witness")
    elif (
        isinstance(trusted_witness, dict)
        and trusted_witness.get("schema") == 1
        and trusted_witness.get("kind") == "ci-trusted-real-avd-cohort-witness"
        and isinstance(trusted_witness.get("rounds"), dict)
    ):
        witness_rounds_map = trusted_witness["rounds"]
    else:
        cohort_witness_issues.append("invalid-cohort-trusted-witness-schema")

    # Validate pinned policy + candidate + timestamp context required for raw re-evaluation.
    context_ok = True
    if not isinstance(policy, dict) or not isinstance(policy_sha256, str):
        context_ok = False
        structural_blocking.append("missing-pinned-policy-for-reverification")
    else:
        try:
            verdict_v1.check(verdict_v1.sha(policy) == policy_sha256, "policy-pin-mismatch")
            verdict_v1.candidate(policy.get("candidate"))
            if monolithic_lane not in policy.get("lanes", {}) or shard_group not in policy.get("shard_groups", {}):
                context_ok = False
                structural_blocking.append("policy-missing-monolithic-or-shard-group")
        except (verdict_v1.Invalid, TypeError, KeyError):
            context_ok = False
            structural_blocking.append("invalid-pinned-policy-or-candidate")
    if parse_utc_timestamp(now_utc) is None:
        context_ok = False
        structural_blocking.append("missing-or-invalid-now-utc")

    expected_shard_lanes = (
        sorted(policy["shard_groups"][shard_group]["shards"])
        if context_ok
        else []
    )
    expected_min_guests = 1 + len(expected_shard_lanes) if context_ok else 1

    seen_round_ids = set()
    seen_canonical_roots = set()
    seen_inventories = set()
    seen_runs = {}  # (run, run_attempt) -> list[round_id]
    seen_jobs = {}  # (run, run_attempt, job) -> list[round_id]
    seen_witness_artifact_ids = {}  # server artifact_id -> list[round_id]
    candidates = set()
    policy_pins = set()
    pair_shas = set()
    origins = set()
    boot_id_rounds = {}
    host_proc_rounds = {}
    mono_walls = []
    sharded_max_walls = []
    sharded_total_runners = []
    wall_deltas = []
    round_briefs = []
    reverified_count = 0
    witness_matched_rounds = 0
    witness_verified_rounds = 0

    for idx, src in enumerate(sources, 1):
        raw_dir = None
        rid = None
        untrusted_dict = None

        if isinstance(src, (Path, str)):
            raw_dir = Path(src)
            rid = raw_dir.name or f"round-{idx}"
        elif isinstance(src, dict):
            untrusted_dict = src
            raw_val = src.get("artifacts_root")
            if isinstance(raw_val, (Path, str)) and str(raw_val).strip():
                raw_dir = Path(raw_val)
            rid = src.get("round_id") if isinstance(src.get("round_id"), str) and src.get("round_id").strip() else (
                raw_dir.name if raw_dir is not None else f"round-{idx}"
            )
        else:
            rid = f"round-{idx}"
            structural_blocking.append(f"invalid-round-source:{rid}")
            counts["INCOMPLETE_EVIDENCE"] += 1
            round_briefs.append({
                "round_id": rid,
                "reverified_from_raw_artifacts": False,
                "evidence_origin": "mixed-or-unknown",
                "comparison": "INCOMPLETE_EVIDENCE",
                "monolithic_status": "UNKNOWN",
                "sharded_status": "UNKNOWN",
                "structural_evidence_valid": False,
                "witness_structure_matched": False,
                "trusted_witness_verified": False,
                "real_android_verified": False,
                "reasons": ["invalid-round-source"],
            })
            continue

        if rid in seen_round_ids:
            structural_blocking.append("duplicate-round-id")
        seen_round_ids.add(rid)

        if not context_ok or raw_dir is None or raw_dir.is_symlink() or not raw_dir.is_dir():
            local_reasons = []
            if raw_dir is not None and raw_dir.is_symlink():
                local_reasons.append(f"symlink-round-artifacts-root:{rid}")
                structural_blocking.append("symlink-round-artifacts-root")
            else:
                local_reasons.append(f"unverified-summary-only-round:{rid}")
                structural_blocking.append("unverified-summary-only-round")
            if untrusted_dict is not None:
                diag_issues = _diagnose_untrusted_summary_dict(untrusted_dict)
                local_reasons.extend(diag_issues)
                structural_blocking.extend(diag_issues)
            counts["INCOMPLETE_EVIDENCE"] += 1
            origins.add("mixed-or-unknown")
            round_briefs.append({
                "round_id": rid,
                "reverified_from_raw_artifacts": False,
                "evidence_origin": "mixed-or-unknown",
                "comparison": "INCOMPLETE_EVIDENCE",
                "monolithic_status": "UNKNOWN",
                "sharded_status": "UNKNOWN",
                "structural_evidence_valid": False,
                "witness_structure_matched": False,
                "trusted_witness_verified": False,
                "real_android_verified": False,
                "monolithic_wall_seconds": None,
                "sharded_max_wall_seconds": None,
                "sharded_total_runner_seconds": None,
                "reasons": sorted(set(local_reasons)),
            })
            continue

        canon_dir = str(raw_dir.resolve())
        if canon_dir in seen_canonical_roots:
            structural_blocking.append("duplicate-round-artifacts-root")
        seen_canonical_roots.add(canon_dir)

        round_witness = witness_rounds_map.get(rid) if witness_rounds_map is not None else None
        rec = compare_shadow_round(
            policy,
            policy_sha256,
            raw_dir,
            now_utc,
            monolithic_lane=monolithic_lane,
            shard_group=shard_group,
            allow_simulated=allow_simulated,
            round_id=rid,
            trusted_witness=round_witness,
        )
        reverified_count += 1

        candidates.add(verdict_v1.sha(rec["candidate"]))
        policy_pins.add(rec["policy_sha256"])

        inv_sha = rec.get("inventory_sha256")
        if not inv_sha or inv_sha in seen_inventories:
            structural_blocking.append("duplicate-round-inventory")
        if inv_sha:
            seen_inventories.add(inv_sha)

        pair_content_sha = rec.get("observed_pair_content_sha256")
        if pair_content_sha:
            pair_shas.add(pair_content_sha)
        else:
            structural_blocking.append("missing-verified-apk-pair")

        run_pairs = rec.get("observed_runs", [])
        if not run_pairs:
            structural_blocking.append("missing-or-invalid-run-attempt-binding")
        for r_item in run_pairs:
            seen_runs.setdefault(tuple(r_item), []).append(rid)
        job_tuples = rec.get("observed_jobs", [])
        if len(job_tuples) < expected_min_guests:
            structural_blocking.append("missing-or-invalid-run-attempt-binding")
        for j_item in job_tuples:
            seen_jobs.setdefault(tuple(j_item), []).append(rid)

        origin = rec.get("evidence_origin", "mixed-or-unknown")
        origins.add(origin)

        cmp_val = rec.get("comparison", "INCOMPLETE_EVIDENCE")
        if cmp_val in counts:
            counts[cmp_val] += 1
        else:
            counts["INCOMPLETE_EVIDENCE"] += 1
            structural_blocking.append(f"unknown-comparison:{rid}:{cmp_val}")
        if cmp_val != "EQUIVALENT_PASS":
            structural_blocking.append(f"round-not-equivalent-pass:{rid}:{cmp_val}")

        if not rec.get("checkpoints_complete"):
            structural_blocking.append("incomplete-round-guest-checkpoints")

        boot_ids = rec.get("observed_boot_ids", [])
        if len(boot_ids) < expected_min_guests:
            structural_blocking.append("missing-boot-id-evidence")
        for bid in boot_ids:
            boot_id_rounds.setdefault(bid, []).append(rid)

        host_procs = rec.get("observed_host_procs", [])
        if len(host_procs) < expected_min_guests:
            structural_blocking.append("missing-host-process-identity")
        elif origin == ORIGIN_REAL_AVD and not all(is_valid_real_host_process_id(hp) for hp in host_procs):
            structural_blocking.append("simulated-host-process-in-real-mode")
        for hp in host_procs:
            host_proc_rounds.setdefault(hp, []).append(rid)

        timing = rec.get("timing") or {}
        if rec.get("timing_complete") is True:
            mono_walls.append(timing["monolithic_wall_seconds"])
            sharded_max_walls.append(timing["sharded_max_wall_seconds"])
            sharded_total_runners.append(timing["sharded_total_runner_seconds"])
            wall_deltas.append(timing["wall_time_delta_seconds"])
        else:
            structural_blocking.append("missing-or-invalid-timing-evidence")

        if rec.get("witness_structure_matched"):
            witness_matched_rounds += 1
            wmeta = rec.get("trusted_witness_meta") or {}
            if wmeta.get("apk_artifact_id") is not None:
                seen_witness_artifact_ids.setdefault(wmeta["apk_artifact_id"], []).append(rid)
            for aid in wmeta.get("lane_artifact_ids", []):
                seen_witness_artifact_ids.setdefault(aid, []).append(rid)
        if rec.get("trusted_witness_verified"):
            witness_verified_rounds += 1
        else:
            for wi in rec.get("trusted_witness_issues", []):
                if wi in ("missing-independent-trusted-witness", UNVERIFIED_WITNESS_AUTHORITY_REASON):
                    cohort_witness_issues.append(wi)
                else:
                    cohort_witness_issues.append(f"{rid}:{wi}")

        round_briefs.append({
            "round_id": rid,
            "reverified_from_raw_artifacts": True,
            "evidence_origin": origin,
            "comparison": cmp_val,
            "monolithic_status": rec.get("monolithic_status"),
            "sharded_status": rec.get("sharded_status"),
            "structural_evidence_valid": bool(rec.get("structural_evidence_valid")),
            "witness_structure_matched": bool(rec.get("witness_structure_matched")),
            "trusted_witness_verified": bool(rec.get("trusted_witness_verified")),
            "real_android_verified": bool(rec.get("real_android_verified")),
            "observed_pair_sha256": rec.get("observed_pair_sha256"),
            "observed_pair_content_sha256": pair_content_sha,
            "observed_runs": run_pairs,
            "boot_id_count": len(boot_ids),
            "host_proc_count": len(host_procs),
            "checkpoints_complete": bool(rec.get("checkpoints_complete")),
            "timing_complete": bool(rec.get("timing_complete")),
            "monolithic_wall_seconds": timing.get("monolithic_wall_seconds"),
            "sharded_max_wall_seconds": timing.get("sharded_max_wall_seconds"),
            "sharded_total_runner_seconds": timing.get("sharded_total_runner_seconds"),
            "reasons": rec.get("reasons", []),
            "trusted_witness_issues": rec.get("trusted_witness_issues", []),
        })

    if len(candidates) > 1:
        structural_blocking.append("cross-round-candidate-mismatch")
    if len(policy_pins) > 1:
        structural_blocking.append("cross-round-policy-pin-mismatch")
    if len(pair_shas) > 1:
        structural_blocking.append("cross-round-apk-pair-mismatch")

    if any(len(rids) > 1 for rids in seen_runs.values()):
        structural_blocking.append("duplicate-run-attempt-across-rounds")
    if any(len(rids) > 1 for rids in seen_jobs.values()):
        structural_blocking.append("duplicate-job-across-rounds")
    if any(len(rids) > 1 for rids in seen_witness_artifact_ids.values()):
        cohort_witness_issues.append("duplicate-witness-artifact-id-across-rounds")

    if len(origins) == 1:
        resolved_origin = next(iter(origins))
        if resolved_origin not in VALID_ORIGINS:
            resolved_origin = "mixed-or-unknown"
            structural_blocking.append("unknown-evidence-origin")
    else:
        resolved_origin = "mixed-or-unknown"
        structural_blocking.append("mixed-real-and-simulated-rounds")

    if resolved_origin == ORIGIN_SIMULATED:
        acceptance_blocking.append("simulated-evidence-not-eligible-for-gate-review")

    boot_collisions = sorted(bid for bid, rids in boot_id_rounds.items() if len(rids) > 1)
    proc_collisions = sorted(hp for hp, rids in host_proc_rounds.items() if len(rids) > 1)
    if boot_collisions:
        structural_blocking.append("cross-round-shared-boot-id")
    if proc_collisions:
        structural_blocking.append("cross-round-shared-host-process")

    if req_valid and len(sources) < requested_rounds:
        structural_blocking.append(f"insufficient-rounds:{len(sources)}/{requested_rounds}")
    if len(sources) < effective_required_rounds:
        acceptance_blocking.append(f"insufficient-rounds:{len(sources)}/{effective_required_rounds}")

    timing_summary = {
        "monolithic_wall_p50_seconds": _percentile(mono_walls, 50),
        "monolithic_wall_p90_seconds": _percentile(mono_walls, 90),
        "sharded_max_wall_p50_seconds": _percentile(sharded_max_walls, 50),
        "sharded_max_wall_p90_seconds": _percentile(sharded_max_walls, 90),
        "sharded_total_runner_p50_seconds": _percentile(sharded_total_runners, 50),
        "sharded_total_runner_p90_seconds": _percentile(sharded_total_runners, 90),
        "wall_time_delta_p50_seconds": _percentile(wall_deltas, 50),
        "wall_time_delta_p90_seconds": _percentile(wall_deltas, 90),
    }
    timing_summary_complete = (
        len(mono_walls) == len(sources)
        and all(v is not None for v in timing_summary.values())
    )

    structural_blocking = sorted(set(structural_blocking))
    cohort_witness_issues = sorted(set(cohort_witness_issues))
    all_blocking = sorted(set(structural_blocking + acceptance_blocking + cohort_witness_issues))

    all_reverified = context_ok and reverified_count == len(sources) and len(sources) > 0
    structural_cohort_valid = (
        all_reverified
        and resolved_origin in VALID_ORIGINS
        and counts["EQUIVALENT_PASS"] == len(sources)
        and all(r.get("structural_evidence_valid") for r in round_briefs)
        and len(candidates) == 1
        and len(policy_pins) == 1
        and len(pair_shas) == 1
        and timing_summary_complete
        and not structural_blocking
    )
    non_authority_witness_issues = [
        wi for wi in cohort_witness_issues if wi != UNVERIFIED_WITNESS_AUTHORITY_REASON
    ]
    witness_structure_matched = (
        all_reverified
        and trusted_witness is not None
        and witness_matched_rounds == len(sources)
        and not non_authority_witness_issues
    )
    # R7 offline candidate invariant: without an independent signature verifier or trusted
    # read-only server collector wired up, trusted_witness_verified, real_android_verified,
    # and ready_for_maintainer_review are ALWAYS False!
    trusted_witness_verified = (
        INDEPENDENT_WITNESS_AUTHORITY_WIRED
        and witness_structure_matched
        and witness_verified_rounds == len(sources)
        and not cohort_witness_issues
    )
    real_verified = (
        INDEPENDENT_WITNESS_AUTHORITY_WIRED
        and structural_cohort_valid
        and resolved_origin == ORIGIN_REAL_AVD
        and trusted_witness_verified
        and all(r.get("real_android_verified") for r in round_briefs)
    )
    ready = (
        INDEPENDENT_WITNESS_AUTHORITY_WIRED
        and not diagnostic_only
        and real_verified
        and len(sources) >= MIN_REAL_ACCEPTANCE_ROUNDS
        and requested_rounds >= MIN_REAL_ACCEPTANCE_ROUNDS
        and len(sources) >= effective_required_rounds
        and not all_blocking
    )

    return {
        "schema": SCHEMA_VERSION,
        "kind": "shadow-cohort-summary",
        "reverified_from_raw_artifacts": all_reverified,
        "shadow_only": True,
        "merge_authorized": False,
        "replace_existing_gate": False,
        "minimum_real_acceptance_rounds": MIN_REAL_ACCEPTANCE_ROUNDS,
        "requested_rounds": requested_rounds,
        "required_rounds": effective_required_rounds,
        "diagnostic_only": diagnostic_only,
        "total_rounds": len(sources),
        "reverified_rounds": reverified_count,
        "evidence_origin": resolved_origin,
        "simulated_evidence_only": resolved_origin == ORIGIN_SIMULATED,
        "structural_cohort_valid": structural_cohort_valid,
        "structural_blocking_reasons": structural_blocking,
        "witness_structure_matched": witness_structure_matched,
        "trusted_witness_verified": trusted_witness_verified,
        "trusted_witness_issues": cohort_witness_issues,
        "real_android_verified": real_verified,
        "ready_for_maintainer_review": ready,
        "counts": counts,
        "blocking_reasons": all_blocking,
        "cross_round_boot_id_collisions": boot_collisions,
        "cross_round_host_proc_collisions": proc_collisions,
        "timing_summary": timing_summary,
        "rounds": round_briefs,
    }


def render_shadow_comparison_markdown(payload: dict) -> str:
    """Render either a single shadow round or a multi-round cohort summary to Markdown."""
    origin = payload.get("evidence_origin", "mixed-or-unknown")
    witness_ok = bool(payload.get("trusted_witness_verified", False))
    witness_matched = bool(payload.get("witness_structure_matched", False))
    origin_banner = (
        "真实 AVD 证据（`evidence_origin=real-avd`，已通过独立可信见证）"
        if (origin == ORIGIN_REAL_AVD and witness_ok)
        else "⚠️ 离线结构匹配证据（`evidence_origin=real-avd`，外部 JSON 结构已匹配，**未接通独立验签/只读采集器，非真实设备验收**）"
        if (origin == ORIGIN_REAL_AVD and witness_matched)
        else "⚠️ 本地结构兼容证据（`evidence_origin=real-avd`，**缺少独立可信见证，非真实设备验收**）"
        if origin == ORIGIN_REAL_AVD
        else "⚠️ 模拟证据（`evidence_origin=simulated-local`，**非真实 Android 设备证据**）"
        if origin == ORIGIN_SIMULATED
        else "⚠️ 证据来源不明或混用（`mixed-or-unknown`）"
    )
    if payload.get("kind") == "shadow-cohort-summary":
        ts = payload.get("timing_summary") or {}
        reasons = ", ".join(payload.get("blocking_reasons") or []) or "-"
        lines = [
            "## Phase 2 分片影子对照多轮汇总（Shadow Only）",
            "",
            f"- 证据来源：{origin_banner}",
            f"- 原始证据重算：`{payload.get('reverified_rounds', 0)}/{payload['total_rounds']}`（`reverified_from_raw_artifacts={str(payload.get('reverified_from_raw_artifacts', False)).lower()}`）",
            f"- 轮次进度：`{payload['total_rounds']}/{payload['required_rounds']}`（真实验收硬下限 `{payload.get('minimum_real_acceptance_rounds', MIN_REAL_ACCEPTANCE_ROUNDS)}` 轮，`diagnostic_only={str(payload.get('diagnostic_only', True)).lower()}`）",
            f"- 本地结构校验：**{'PASS' if payload.get('structural_cohort_valid') else 'FAIL'}**（`structural_cohort_valid={str(payload.get('structural_cohort_valid', False)).lower()}`，`witness_structure_matched={str(witness_matched).lower()}`）",
            f"- 真实设备独立见证：**{'VERIFIED' if witness_ok else 'UNVERIFIED'}**（`real_android_verified={str(payload['real_android_verified']).lower()}`）",
            f"- 正式验收复核就绪：**{'YES' if payload['ready_for_maintainer_review'] else 'NO'}**（`merge_authorized=false`, `replace_existing_gate=false`）",
            f"- 阻塞原因：`{reasons}`",
            "",
            "### 判定统计",
            "",
            "| 分类 | 轮次 |",
            "| --- | ---: |",
        ]
        for k in COMPARISON_KEYS:
            lines.append(f"| `{k}` | {payload['counts'].get(k, 0)} |")
        lines.extend([
            "",
            "### 耗时统计（秒）",
            "",
            f"- 整套墙钟 P50 / P90：`{ts.get('monolithic_wall_p50_seconds')}` / `{ts.get('monolithic_wall_p90_seconds')}`",
            f"- 分片关键路径墙钟 P50 / P90：`{ts.get('sharded_max_wall_p50_seconds')}` / `{ts.get('sharded_max_wall_p90_seconds')}`",
            f"- 分片总 Runner 耗时 P50 / P90：`{ts.get('sharded_total_runner_p50_seconds')}` / `{ts.get('sharded_total_runner_p90_seconds')}`",
            f"- 墙钟差值（分片 - 整套）P50 / P90：`{ts.get('wall_time_delta_p50_seconds')}` / `{ts.get('wall_time_delta_p90_seconds')}`",
        ])
        if payload.get("rounds"):
            lines.extend(["", "### 逐轮明细", "", "| Round | 原始重算 | 结构 | 独立见证 | 来源 | 对照结论 | 整套(s) | 分片关键路径(s) | 原因 |", "| --- | --- | --- | --- | --- | --- | ---: | ---: | --- |"])
            for r in payload["rounds"]:
                r_reasons = ", ".join((r.get("reasons") or []) + (r.get("trusted_witness_issues") or [])) or "-"
                lines.append(
                    f"| `{r['round_id']}` | `{str(r.get('reverified_from_raw_artifacts', False)).lower()}` | "
                    f"`{str(r.get('structural_evidence_valid', False)).lower()}` | "
                    f"`{str(r.get('trusted_witness_verified', False)).lower()}` | "
                    f"`{r['evidence_origin']}` | **{r['comparison']}** | "
                    f"{r.get('monolithic_wall_seconds')} | {r.get('sharded_max_wall_seconds')} | {r_reasons} |"
                )
        return "\n".join(lines) + "\n"

    md = payload.get("method_diff") or {}
    gd = payload.get("gate_diff") or {}
    tm = payload.get("timing") or {}
    reasons = ", ".join(payload.get("reasons") or []) or "-"
    w_issues = ", ".join(payload.get("trusted_witness_issues") or []) or "-"
    lines = [
        f"## Phase 2 单轮分片影子对照（`{payload.get('round_id')}` / Shadow Only）",
        "",
        f"- 证据来源：{origin_banner}",
        f"- 对照结论：**{payload.get('comparison')}**（整套 `{payload.get('monolithic_status')}` vs 分片组 `{payload.get('sharded_status')}`）",
        f"- 本地结构校验：`structural_evidence_valid={str(payload.get('structural_evidence_valid', False)).lower()}`",
        f"- 真实设备独立见证：`trusted_witness_verified={str(witness_ok).lower()}`，`real_android_verified={str(payload.get('real_android_verified', False)).lower()}`（见证诊断：`{w_issues}`）",
        f"- 治理标识：`reverified_from_raw_artifacts={str(payload.get('reverified_from_raw_artifacts', False)).lower()}`, `shadow_only=true`, `merge_authorized=false`, `replace_existing_gate=false`",
        f"- 差异原因：`{reasons}`",
        f"- 方法对齐：整套 `{md.get('monolithic_method_count')}` / 分片 `{md.get('sharded_method_count')}` / 期望 `{md.get('expected_method_count')}`（完全一致：`{md.get('exact_match')}`）",
        f"- 门禁对齐：期望 `{gd.get('expected_gate_count')}`（完全一致：`{gd.get('exact_match')}`）",
        f"- 耗时（秒）：整套 `{tm.get('monolithic_wall_seconds')}` vs 分片关键路径 `{tm.get('sharded_max_wall_seconds')}`（总 Runner `{tm.get('sharded_total_runner_seconds')}`，差值 `{tm.get('wall_time_delta_seconds')}`）",
    ]
    return "\n".join(lines) + "\n"


def write_shadow_comparison_outputs(out_dir: Path, payload: dict) -> Path:
    out = Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)
    (out / "shadow-comparison.json").write_text(
        json.dumps(payload, sort_keys=True, indent=2, ensure_ascii=False) + "\n",
        encoding="utf-8",
    )
    (out / "shadow-comparison.md").write_text(
        render_shadow_comparison_markdown(payload),
        encoding="utf-8",
    )
    return out
