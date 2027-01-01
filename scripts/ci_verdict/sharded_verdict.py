#!/usr/bin/env python3
"""Offline CI 2.1 P1 unified failure classification & sharded verdict protocol (v2, shadow only).

Reuses scripts/ci_verdict/shadow.py primitives without altering v1 consumers, production
workflows, retries, or merge gates. Consumes external trusted shard/monolithic policies
(such as the source-bound R4 round-watch inventory and original monolithic gates) rather
than deriving monolithic gates from shard definitions. Always emits shadow_only=True,
merge_authorized=False, and replace_existing_gate=False.
"""
import argparse
from datetime import datetime, timezone
import json
from pathlib import Path
import re
import sys

HERE = Path(__file__).resolve().parent
if str(HERE) not in sys.path:
    sys.path.insert(0, str(HERE))

import shadow as v

WORKFLOW = r"\.github/workflows/[A-Za-z0-9_-]+\.ya?ml"
ABIS = frozenset({"x86", "x86_64", "armeabi-v7a", "arm64-v8a"})
TIMESTAMP = re.compile(r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z\Z")

PROOFS_V2 = {
    **v.PROOFS,
    "pre-apk-emulator-infra": {
        "first-failure",
        "pre-apk-infra-receipt",
        "no-app-installed",
        "no-product-execution",
        "retained-first-attempt",
    },
}
RED_V2 = {
    **v.RED,
    "pre-apk-emulator-infra": "INFRA_FAIL",
}
PRE_APK_RETRY_KINDS = frozenset({"kitkat-acore-pre-apk", "pre-apk-emulator-infra"})
# Deterministic blocking precedence for shard-group aggregation.
BLOCKING_PRECEDENCE = (
    "UNKNOWN",
    "FLAKY",
    "PRODUCT_FAIL",
    "FIXTURE_FAIL",
    "TIMEOUT",
    "CANCELLED",
    "INFRA_FAIL",
    "NOT_RUN",
)


def parse_utc(value):
    v.check(type(value) is str and TIMESTAMP.fullmatch(value), "invalid-timestamp")
    try:
        return datetime.strptime(value, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc)
    except ValueError:
        raise v.Invalid("invalid-timestamp") from None


def skip_reason(value):
    v.check(
        type(value) is str
        and 1 <= len(value) <= 256
        and value == value.strip()
        and not any(ord(c) < 32 or ord(c) == 127 for c in value),
        "invalid-skip-reason",
    )


def policy_lane_v2(spec):
    v.exact(
        spec,
        "workflow device_id profile api abi shard required reason "
        "methods expected_methods allowed_skips gates required_evidence "
        "pair_variant recipe_sha256 retry",
    )
    v.token(spec["workflow"], WORKFLOW)
    v.token(spec["profile"])
    if spec["api"] is not None:
        v.integer(spec["api"], 19)
        v.token(spec["device_id"])
        v.check(spec["abi"] in ABIS, "invalid-abi")
    else:
        v.check(spec["device_id"] is None and spec["abi"] is None, "unexpected-device-binding")
    if spec["shard"] is not None:
        v.token(spec["shard"])
    v.check(type(spec["required"]) is bool, "invalid-scope")
    if not spec["required"]:
        v.token(spec["reason"])
    else:
        v.check(spec["reason"] is None, "unexpected-scope-reason")
    required = v.names(spec["methods"], v.METHOD)
    expected_all = v.names(spec["expected_methods"], v.METHOD)
    v.index(spec["allowed_skips"])
    allowed = v.names(list(spec["allowed_skips"]), v.METHOD, False)
    for reason in spec["allowed_skips"].values():
        skip_reason(reason)
    v.check(not required & allowed, "overlapping-method-contract")
    v.check((required | allowed) <= expected_all, "contract-outside-expected-methods")
    v.names(spec["gates"])
    v.names(spec["required_evidence"])
    if spec["pair_variant"] is not None:
        v.token(spec["pair_variant"])
        v.token(spec["recipe_sha256"], v.H64)
    else:
        v.check(spec["recipe_sha256"] is None, "unexpected-recipe")
    retry = spec["retry"]
    v.check(
        retry is None
        or (retry == "kitkat-acore-pre-apk" and spec["api"] == 19)
        or (retry == "pre-apk-emulator-infra" and spec["api"] is not None),
        "unknown-retry-policy",
    )


def binding_v2(b, spec):
    v.exact(b, "workflow run run_attempt job runner device_id api abi shard guest execution")
    v.token(b["workflow"], WORKFLOW)
    for k in ("run", "run_attempt", "job", "execution"):
        v.integer(b[k])
    v.token(b["runner"])
    v.check(
        b["workflow"] == spec["workflow"]
        and b["device_id"] == spec["device_id"]
        and b["api"] == spec["api"]
        and b["abi"] == spec["abi"]
        and b["shard"] == spec["shard"],
        "binding-spec-mismatch",
    )
    if b["guest"] is not None:
        v.token(b["guest"], v.H64)


def raw_evidence_map(ev, spec, kind, now_dt):
    v.exact(ev, "observed_at expires_at expired digests")
    obs = parse_utc(ev["observed_at"])
    exp = parse_utc(ev["expires_at"])
    v.check(exp >= obs, "invalid-evidence-window")
    v.check(obs <= now_dt, "future-observed-evidence")
    v.check(type(ev["expired"]) is bool, "invalid-expiry-flag")
    v.index(ev["digests"])
    for key, digest in ev["digests"].items():
        v.token(key)
        v.token(digest, v.H64)
    is_expired = ev["expired"] or now_dt > exp
    if kind == "terminal":
        v.check(set(spec["required_evidence"]) <= set(ev["digests"]), "missing-required-evidence")
    elif kind in ("product", "fixture", "timeout") or kind in PRE_APK_RETRY_KINDS:
        v.check(bool(ev["digests"]), "missing-failure-raw-evidence")
    return is_expired


def validate_skip_details(skip_details, rows, evidence_digests, spec, kind):
    """Every observed SKIP must bind both its raw reason and a digest in raw evidence."""
    v.index(skip_details)
    skipped_methods = {m for m, st in rows.items() if st == "SKIP"}
    v.check(set(skip_details) == skipped_methods, "skip-details-mismatch")
    for m, detail in skip_details.items():
        v.exact(detail, "reason evidence_key evidence_sha256")
        skip_reason(detail["reason"])
        v.token(detail["evidence_key"])
        v.token(detail["evidence_sha256"], v.H64)
        v.check(
            detail["evidence_key"] in evidence_digests
            and evidence_digests[detail["evidence_key"]] == detail["evidence_sha256"],
            "unbound-skip-evidence",
        )
        if kind == "terminal":
            v.check(
                m in spec["allowed_skips"] and detail["reason"] == spec["allowed_skips"][m],
                "unapproved-skip-reason",
            )


def attempt_v2(ref, raw, lane_id, spec, c, pin, now_dt):
    v.exact(ref, "binding conclusion kind proof pair receipt_sha256")
    b = ref["binding"]
    binding_v2(b, spec)
    kind = ref["kind"]
    v.check(type(kind) is str and kind in PROOFS_V2, "unknown-observation-kind")
    v.check(type(ref["proof"]) is dict and set(ref["proof"]) == PROOFS_V2[kind], "missing-source-proof")
    for digest in ref["proof"].values():
        v.token(digest, v.H64)
    v.token(ref["receipt_sha256"], v.H64)
    v.check(v.sha(raw) == ref["receipt_sha256"], "unbound-receipt")
    v.exact(
        raw,
        "candidate policy lane profile binding pair methods skip_details gates counts evidence terminal",
    )
    v.check(
        v.sha(raw["candidate"]) == v.sha(c)
        and raw["policy"] == pin
        and raw["lane"] == lane_id
        and raw["profile"] == spec["profile"]
        and v.sha(raw["binding"]) == v.sha(b),
        "receipt-identity",
    )
    v.check(v.sha(raw["pair"]) == v.sha(ref["pair"]), "wrong-observed-pair")
    if ref["pair"] is not None or kind == "terminal":
        v.artifact(ref["pair"], c, b, spec["pair_variant"])
        if ref["pair"] is not None:
            v.check(ref["pair"]["recipe_sha256"] == spec["recipe_sha256"], "wrong-build-recipe")
    expired = raw_evidence_map(raw["evidence"], spec, kind, now_dt)
    rows, gates = raw["methods"], raw["gates"]
    v.index(rows)
    v.index(gates)
    required, expected_all, optional = set(spec["methods"]), set(spec["expected_methods"]), set(spec["allowed_skips"])
    for m, st in rows.items():
        v.token(m, v.METHOD)
        v.check(m in expected_all, "unexpected-method")
        v.check(st in ("PASS", "FAIL", "ERROR", "SKIP"), "invalid-method-status")
    validate_skip_details(raw["skip_details"], rows, raw["evidence"]["digests"], spec, kind)
    v.check(set(gates) <= set(spec["gates"]), "unexpected-gate")
    v.check(all(val in ("PASS", "FAIL", "NOT_RUN") for val in gates.values()), "invalid-gate")
    counts = raw["counts"]
    v.exact(counts, "pass fail error skip")
    for k, n in counts.items():
        v.integer(n, 0)
        v.check(n == sum(val == k.upper() for val in rows.values()), "inconsistent-count")
    v.check(
        type(raw["terminal"]) is bool
        and ref["conclusion"] in ("success", "failure", "cancelled", "timed_out", "skipped"),
        "invalid-terminal",
    )
    if kind == "terminal":
        # Exact full method inventory must be present; every required method must PASS;
        # every SKIP must match allowed_skips with bound raw reason and evidence digest;
        # every declared post-gate must PASS.
        v.check(
            ref["conclusion"] == "success"
            and raw["terminal"]
            and (b["guest"] is not None or spec["api"] is None)
            and set(rows) == expected_all
            and all(rows[k] == "PASS" for k in required)
            and all(val in ("PASS", "SKIP") for val in rows.values())
            and all(m in optional for m, val in rows.items() if val == "SKIP")
            and set(gates) == set(spec["gates"])
            and all(val == "PASS" for val in gates.values()),
            "incomplete-terminal",
        )
        return ("UNKNOWN" if expired else "PASS"), expired
    if kind in PRE_APK_RETRY_KINDS:
        v.check(
            (kind != "kitkat-acore-pre-apk" or spec["api"] == 19)
            and spec["api"] is not None
            and not rows
            and not gates
            and not raw["terminal"]
            and b["guest"] is not None,
            "conflicting-pre-product-proof",
        )
    if kind == "not-run":
        v.check(not rows and not gates and not raw["terminal"], "not-run-with-execution")
    if kind in ("cancelled", "timeout"):
        v.check(not raw["terminal"], "conflicting-stop-terminal")
    accepted = {
        "cancelled": {"cancelled"},
        "timeout": {"timed_out", "failure"},
        "not-run": {"skipped"},
        "unknown": {"success", "failure", "timed_out", "cancelled", "skipped"},
    }
    v.check(ref["conclusion"] in accepted.get(kind, {"failure"}), "conflicting-platform-result")
    return ("UNKNOWN" if expired else RED_V2[kind]), expired


def evaluate_shard_group(group_id, group_spec, specs, ledger, raw_entries, lane_verdicts, assigned_shard_lanes):
    v.exact(
        group_spec,
        "workflow device_id profile api abi shards expected_methods "
        "expected_required_methods expected_allowed_skips expected_gates "
        "expected_required_evidence require_same_pair require_distinct_guests",
    )
    v.token(group_spec["workflow"], WORKFLOW)
    v.token(group_spec["device_id"])
    v.token(group_spec["profile"])
    v.integer(group_spec["api"], 19)
    v.check(group_spec["abi"] in ABIS, "invalid-group-abi")
    shard_lanes = group_spec["shards"]
    v.check(type(shard_lanes) is list and len(shard_lanes) >= 2, "invalid-shard-list")
    v.names(shard_lanes)
    v.check(set(shard_lanes) <= set(specs), "missing-shard-lane-policy")
    # Both isolation constraints are unconditionally mandatory and cannot be disabled by policy.
    v.check(group_spec["require_same_pair"] is True, "same-pair-constraint-disabled")
    v.check(group_spec["require_distinct_guests"] is True, "distinct-guests-constraint-disabled")
    exp_all = v.names(group_spec["expected_methods"], v.METHOD)
    exp_req = v.names(group_spec["expected_required_methods"], v.METHOD)
    v.index(group_spec["expected_allowed_skips"])
    exp_skips = {k: val for k, val in group_spec["expected_allowed_skips"].items()}
    v.names(list(exp_skips), v.METHOD, False)
    for reason in exp_skips.values():
        skip_reason(reason)
    v.check(not exp_req & set(exp_skips), "overlapping-group-contract")
    v.check((exp_req | set(exp_skips)) <= exp_all, "group-contract-outside-expected-methods")
    exp_gates = v.names(group_spec["expected_gates"])
    exp_evidence = v.names(group_spec["expected_required_evidence"])

    # 1. Policy partition equivalence check (strict 1-to-1 shard ownership, disjoint union).
    seen_shard_ids = set()
    all_union = set()
    req_union = set()
    skip_union = {}
    gate_union = set()
    evidence_union = set()
    pair_contract = None
    for lid in shard_lanes:
        s = specs[lid]
        v.check(s["required"] is True, "optional-shard-forbidden")
        v.check(s["shard"] is not None, "non-shard-lane-in-group")
        v.check(s["shard"] not in seen_shard_ids, "duplicate-shard-id")
        v.check(lid not in assigned_shard_lanes, "duplicate-shard-group-membership")
        seen_shard_ids.add(s["shard"])
        assigned_shard_lanes.add(lid)
        v.check(
            s["workflow"] == group_spec["workflow"]
            and s["device_id"] == group_spec["device_id"]
            and s["profile"] == group_spec["profile"]
            and s["api"] == group_spec["api"]
            and s["abi"] == group_spec["abi"],
            "shard-device-mismatch",
        )
        v.check(s["pair_variant"] is not None and s["recipe_sha256"] is not None, "shard-missing-pair-contract")
        current_pair_contract = (s["pair_variant"], s["recipe_sha256"])
        if pair_contract is None:
            pair_contract = current_pair_contract
        else:
            v.check(current_pair_contract == pair_contract, "shard-pair-contract-mismatch")
        s_all = set(s["expected_methods"])
        v.check(not all_union & s_all, "overlapping-shard-expected-methods")
        all_union.update(s_all)
        s_req = set(s["methods"])
        v.check(not req_union & s_req, "overlapping-shard-required-methods")
        req_union.update(s_req)
        for m, reason in s["allowed_skips"].items():
            v.check(m not in skip_union, "overlapping-shard-allowed-skips")
            skip_union[m] = reason
        gate_union.update(s["gates"])
        evidence_union.update(s["required_evidence"])
    v.check(all_union == exp_all, "shard-expected-methods-mismatch")
    v.check(req_union == exp_req, "shard-required-methods-mismatch")
    v.check(skip_union == exp_skips, "shard-allowed-skips-mismatch")
    v.check(gate_union == exp_gates, "shard-gates-mismatch")
    v.check(evidence_union == exp_evidence, "shard-required-evidence-mismatch")

    # 2. Runtime cross-shard consistency: same APK pair, distinct fresh guests,
    #    disjoint executed method union == expected_methods, bound skip evidence,
    #    complete required raw evidence with shard provenance & digests, no blocking shard.
    reasons = []
    pair_digests = set()
    guests = set()
    guest_collision = False
    observed_methods = {}
    observed_skip_details = {}
    observed_evidence = {}
    method_overlap = set()
    shard_statuses = {}
    missing_member_execution = False
    missing_terminal_pair = False
    missing_member_evidence = False
    for lid in shard_lanes:
        shard_statuses[lid] = lane_verdicts[lid]["status"]
        refs = ledger[lid]["attempts"]
        if not refs:
            missing_member_execution = True
        for ref in refs:
            g = ref["binding"]["guest"]
            if g is not None:
                if g in guests:
                    guest_collision = True
                guests.add(g)
            if ref["pair"] is not None:
                pair_digests.add(v.sha(ref["pair"]))
        if refs and lane_verdicts[lid]["status"] == "PASS":
            final_ref = refs[-1]
            if final_ref["pair"] is None:
                missing_terminal_pair = True
            final_raw = raw_entries[final_ref["receipt_sha256"]]
            ev_digests = final_raw["evidence"]["digests"]
            if not set(specs[lid]["required_evidence"]) <= set(ev_digests):
                missing_member_evidence = True
            for ev_key in specs[lid]["required_evidence"]:
                if ev_key in ev_digests:
                    observed_evidence.setdefault(ev_key, []).append(
                        {"shard_lane": lid, "sha256": ev_digests[ev_key]}
                    )
            for m, st in final_raw["methods"].items():
                if m in observed_methods:
                    method_overlap.add(m)
                observed_methods[m] = st
            for m, detail in final_raw["skip_details"].items():
                observed_skip_details[m] = {
                    "reason": detail["reason"],
                    "evidence_key": detail["evidence_key"],
                    "evidence_sha256": detail["evidence_sha256"],
                    "shard_lane": lid,
                }

    if len(pair_digests) > 1:
        reasons.append("cross-shard-apk-pair-mismatch")
    if guest_collision:
        reasons.append("cross-shard-shared-guest")
    if method_overlap:
        reasons.append("cross-shard-duplicate-methods")
    if missing_member_execution:
        reasons.append("missing-shard-execution")

    status = "PASS"
    if reasons:
        status = "UNKNOWN"
    else:
        for blocking in BLOCKING_PRECEDENCE:
            if any(st == blocking for st in shard_statuses.values()):
                status = blocking
                break
        if status == "PASS":
            if missing_terminal_pair or len(pair_digests) != 1:
                status = "UNKNOWN"
                reasons.append("missing-shard-apk-pair")
            elif set(observed_methods) != exp_all:
                status = "UNKNOWN"
                reasons.append("incomplete-sharded-method-union")
            elif any(observed_methods[m] != "PASS" for m in exp_req):
                status = "UNKNOWN"
                reasons.append("required-method-not-passed")
            elif any(m not in exp_skips for m, st in observed_methods.items() if st == "SKIP"):
                status = "UNKNOWN"
                reasons.append("unapproved-sharded-skip")
            elif set(observed_skip_details) != {m for m, st in observed_methods.items() if st == "SKIP"} or any(
                observed_skip_details[m]["reason"] != exp_skips.get(m)
                for m in observed_skip_details
            ):
                status = "UNKNOWN"
                reasons.append("unbound-sharded-skip-evidence")
            elif missing_member_evidence or not exp_evidence <= set(observed_evidence):
                status = "UNKNOWN"
                reasons.append("missing-sharded-required-evidence")

    return {
        "group": group_id,
        "status": status,
        "reasons": sorted(set(reasons)),
        "shards": shard_statuses,
        "distinct_guests": len(guests),
        "distinct_apk_pairs": len(pair_digests),
        "observed_total_methods": len(observed_methods),
        "expected_total_methods": len(exp_all),
        "observed_skips": sorted(m for m, st in observed_methods.items() if st == "SKIP"),
        "observed_skip_details": observed_skip_details,
        "observed_required_evidence": {
            k: sorted(observed_evidence[k], key=lambda item: item["shard_lane"])
            for k in sorted(observed_evidence)
            if k in exp_evidence
        },
    }


def evaluate_v2(policy, inventory, receipts, policy_pin, inventory_pin, now_utc):
    now_dt = parse_utc(now_utc)
    for obj, pin in ((policy, policy_pin), (inventory, inventory_pin)):
        v.token(pin, v.H64)
        v.check(v.sha(obj) == pin, "untrusted-input-digest")
    v.exact(policy, "version candidate lanes shard_groups")
    v.exact(inventory, "version candidate policy lanes")
    v.exact(receipts, "version entries")
    for obj in (policy, inventory, receipts):
        v.check(type(obj["version"]) is int and obj["version"] == 2, "unsupported-version")
    c = policy["candidate"]
    v.candidate(c)
    v.check(
        v.sha(inventory["candidate"]) == v.sha(c) and inventory["policy"] == policy_pin,
        "ledger-candidate-policy",
    )
    specs, ledger, raw = policy["lanes"], inventory["lanes"], receipts["entries"]
    groups = policy["shard_groups"]
    for obj in (specs, ledger, raw, groups):
        v.index(obj)
    v.check(bool(specs) and set(ledger) == set(specs), "incomplete-lane-inventory")

    used, owners, verdicts = set(), {}, {}
    artifact_ids, job_ids, conflicts = {}, {}, set()
    some_required = False
    for lane_id, spec in sorted(specs.items()):
        v.token(lane_id)
        policy_lane_v2(spec)
        observation = ledger[lane_id]
        v.exact(observation, "job_conclusion attempts")
        terminal = observation["job_conclusion"]
        v.check(
            terminal in ("success", "failure", "cancelled", "timed_out", "skipped", "unknown"),
            "invalid-job-conclusion",
        )
        refs = observation["attempts"]
        v.check(type(refs) is list and len(refs) <= 2, "attempt-budget")
        if not spec["required"]:
            v.check(not refs and terminal == "skipped", "unexpected-out-of-scope-execution")
            verdicts[lane_id] = {"status": "NOT_REQUIRED", "attempts": []}
            continue
        some_required = True
        history = []
        any_expired = False
        for n, ref in enumerate(refs, 1):
            v.check(type(ref) is dict, "invalid-ledger-entry")
            d = ref.get("receipt_sha256")
            v.token(d, v.H64)
            v.check(d in raw and d not in used, "missing-or-reused-receipt")
            result, expired = attempt_v2(ref, raw[d], lane_id, spec, c, policy_pin, now_dt)
            if expired:
                any_expired = True
            b = ref["binding"]
            v.check(
                b["execution"] == n and (n != 1 or b["run_attempt"] == 1),
                "missing-or-non-contiguous-history",
            )
            owner = (lane_id, b["workflow"], b["run"], b["run_attempt"], b["runner"], b["shard"])
            v.check(owners.setdefault(b["job"], owner) == owner, "reused-platform-job")
            v.observe_identity(job_ids, b["job"], (b["workflow"], b["run"], b["run_attempt"]), lane_id, conflicts)
            pair = ref["pair"]
            if pair is not None:
                v.observe_identity(artifact_ids, pair["artifact_id"], v.sha(pair), lane_id, conflicts)
                v.observe_identity(
                    job_ids,
                    pair["producer_job"],
                    (b["workflow"], pair["producer_run"], pair["producer_attempt"]),
                    lane_id,
                    conflicts,
                )
            used.add(d)
            history.append(result)
        status = history[-1] if history else "UNKNOWN"
        reason = "expired-evidence" if any_expired else None
        if len(history) == 2:
            first, last = refs
            b, z = first["binding"], last["binding"]
            fresh = b["guest"] is not None and z["guest"] is not None and b["guest"] != z["guest"]
            same_job = all(
                b[k] == z[k] for k in ("workflow", "run", "run_attempt", "job", "runner", "abi", "shard")
            )
            same_pair = (
                spec["pair_variant"] is None
                or (first["pair"] is not None and v.sha(first["pair"]) == v.sha(last["pair"]))
            )
            allowed = (
                not any_expired
                and spec["retry"] in PRE_APK_RETRY_KINDS
                and first["kind"] == spec["retry"]
                and fresh
                and same_job
                and same_pair
            )
            if not allowed:
                status = "FLAKY" if history[0] == "PRODUCT_FAIL" and status == "PASS" else "UNKNOWN"
        if refs and terminal != refs[-1]["conclusion"]:
            status = "UNKNOWN"
        entry = {
            "status": status,
            "workflow": spec["workflow"],
            "device_id": spec["device_id"],
            "api": spec["api"],
            "abi": spec["abi"],
            "shard": spec["shard"],
            "attempts": [
                {"status": st, "receipt_sha256": ref["receipt_sha256"]}
                for st, ref in zip(history, refs)
            ],
        }
        if reason:
            entry["reason"] = reason
        verdicts[lane_id] = entry

    v.check(some_required and set(raw) == used, "empty-scope-or-extra-receipt")
    for lane_id in conflicts:
        if verdicts[lane_id]["status"] != "FLAKY":
            verdicts[lane_id]["status"] = "UNKNOWN"
        verdicts[lane_id]["reason"] = "shared-identity-conflict"

    group_verdicts = {}
    assigned_shard_lanes = set()
    for gid, gspec in sorted(groups.items()):
        v.token(gid)
        group_verdicts[gid] = evaluate_shard_group(
            gid, gspec, specs, ledger, raw, verdicts, assigned_shard_lanes
        )

    # Every shard lane declared in policy MUST belong to exactly one complete shard group.
    # Omitting shard_groups or leaving any shard lane ungrouped fails closed as UNKNOWN.
    all_shard_lanes = {lid for lid, s in specs.items() if s["shard"] is not None}
    v.check(assigned_shard_lanes == all_shard_lanes, "unassigned-shard-lanes")

    lanes_ready = all(val["status"] in ("PASS", "NOT_REQUIRED") for val in verdicts.values())
    groups_ready = all(val["status"] == "PASS" for val in group_verdicts.values())
    return {
        "version": 2,
        "shadow_only": True,
        "merge_authorized": False,
        "replace_existing_gate": False,
        "evidence_complete_and_green": lanes_ready and groups_ready,
        "lanes": verdicts,
        "shard_groups": group_verdicts,
    }


def compare_monolithic_and_sharded(verdict_output, policy, inventory, receipts, monolithic_lane, shard_group):
    """Compare an independently defined monolithic lane against an external trusted shard group.

    Never derives monolithic gates from shard definitions; verifies contract equality,
    shared APK pair identity, guest disjointness across monolithic + all shards, and
    exact method/skip-reason equivalence when both sides PASS.
    """
    lanes = policy.get("lanes", {})
    groups = policy.get("shard_groups", {})
    v.check(monolithic_lane in lanes, "missing-monolithic-lane")
    v.check(shard_group in groups, "missing-shard-group")

    mono_spec = lanes[monolithic_lane]
    grp_spec = groups[shard_group]
    v.check(mono_spec["shard"] is None and mono_spec["required"] is True, "invalid-monolithic-lane-spec")

    reasons = []
    # 1. Static contract equivalence between the external monolithic gate and the external shard group.
    if (
        mono_spec["workflow"] != grp_spec["workflow"]
        or mono_spec["device_id"] != grp_spec["device_id"]
        or mono_spec["profile"] != grp_spec["profile"]
        or mono_spec["api"] != grp_spec["api"]
        or mono_spec["abi"] != grp_spec["abi"]
    ):
        reasons.append("monolithic-and-sharded-device-mismatch")
    if set(mono_spec["expected_methods"]) != set(grp_spec["expected_methods"]):
        reasons.append("monolithic-and-sharded-expected-methods-mismatch")
    if set(mono_spec["methods"]) != set(grp_spec["expected_required_methods"]):
        reasons.append("monolithic-and-sharded-required-methods-mismatch")
    if mono_spec["allowed_skips"] != grp_spec["expected_allowed_skips"]:
        reasons.append("monolithic-and-sharded-allowed-skips-mismatch")
    if set(mono_spec["gates"]) != set(grp_spec["expected_gates"]):
        reasons.append("monolithic-and-sharded-gates-mismatch")
    if set(mono_spec["required_evidence"]) != set(grp_spec["expected_required_evidence"]):
        reasons.append("monolithic-and-sharded-required-evidence-mismatch")

    first_shard_spec = lanes[grp_spec["shards"][0]]
    if (
        mono_spec["pair_variant"] != first_shard_spec["pair_variant"]
        or mono_spec["recipe_sha256"] != first_shard_spec["recipe_sha256"]
    ):
        reasons.append("monolithic-and-sharded-recipe-mismatch")

    # 2. Runtime APK pair equivalence & cross-guest isolation across monolithic + all shards.
    ledger = inventory["lanes"]
    raw_entries = receipts["entries"]
    mono_refs = ledger[monolithic_lane]["attempts"]
    mono_guests = {r["binding"]["guest"] for r in mono_refs if r["binding"]["guest"] is not None}
    pair_digests = {v.sha(r["pair"]) for r in mono_refs if r["pair"] is not None}
    shard_guests = set()
    for lid in grp_spec["shards"]:
        for r in ledger[lid]["attempts"]:
            if r["binding"]["guest"] is not None:
                shard_guests.add(r["binding"]["guest"])
            if r["pair"] is not None:
                pair_digests.add(v.sha(r["pair"]))

    if len(pair_digests) > 1:
        reasons.append("monolithic-and-sharded-apk-pair-mismatch")
    if mono_guests & shard_guests:
        reasons.append("monolithic-and-sharded-shared-guest")

    mono_status = verdict_output["lanes"][monolithic_lane]["status"]
    grp_verdict = verdict_output["shard_groups"][shard_group]
    grp_status = grp_verdict["status"]

    # 3. Exact method-status, skip-reason, and required raw-evidence provenance equivalence when both sides PASS.
    mono_required_evidence = {}
    sharded_required_evidence = grp_verdict.get("observed_required_evidence", {})
    if mono_status == "PASS" and grp_status == "PASS":
        if len(pair_digests) != 1:
            reasons.append("monolithic-and-sharded-missing-apk-pair")
        mono_raw = raw_entries[mono_refs[-1]["receipt_sha256"]]
        mono_digests = mono_raw["evidence"]["digests"]
        mono_required_evidence = {
            k: mono_digests[k]
            for k in sorted(mono_spec["required_evidence"])
            if k in mono_digests
        }
        sharded_methods = {}
        sharded_skips = {}
        for lid in grp_spec["shards"]:
            s_raw = raw_entries[ledger[lid]["attempts"][-1]["receipt_sha256"]]
            sharded_methods.update(s_raw["methods"])
            for m, detail in s_raw["skip_details"].items():
                sharded_skips[m] = detail["reason"]
        mono_skips = {m: detail["reason"] for m, detail in mono_raw["skip_details"].items()}
        if mono_raw["methods"] != sharded_methods:
            reasons.append("monolithic-and-sharded-method-result-mismatch")
        if mono_skips != sharded_skips:
            reasons.append("monolithic-and-sharded-skip-reason-mismatch")
        mono_req_ev_set = set(mono_spec["required_evidence"])
        if set(mono_required_evidence) != mono_req_ev_set or not mono_req_ev_set <= set(sharded_required_evidence):
            reasons.append("monolithic-and-sharded-observed-evidence-mismatch")
        elif any(
            not sharded_required_evidence[k]
            or any(not isinstance(item.get("sha256"), str) or not item.get("shard_lane") for item in sharded_required_evidence[k])
            for k in mono_req_ev_set
        ):
            reasons.append("monolithic-and-sharded-observed-evidence-mismatch")

    if reasons or mono_status in ("UNKNOWN", "NOT_RUN") or grp_status in ("UNKNOWN", "NOT_RUN"):
        comparison = "INCOMPLETE_EVIDENCE"
    elif mono_status == "PASS" and grp_status == "PASS":
        comparison = "EQUIVALENT_PASS"
    elif mono_status != "PASS" and grp_status != "PASS":
        comparison = "EQUIVALENT_BLOCKING"
    else:
        comparison = "DIVERGENT_VERDICT"

    return {
        "shadow_only": True,
        "merge_authorized": False,
        "replace_existing_gate": False,
        "monolithic_lane": monolithic_lane,
        "shard_group": shard_group,
        "monolithic_status": mono_status,
        "sharded_status": grp_status,
        "comparison": comparison,
        "reasons": sorted(set(reasons)),
        "distinct_apk_pairs": len(pair_digests),
        "monolithic_guests": len(mono_guests),
        "sharded_guests": len(shard_guests),
        "monolithic_required_evidence": mono_required_evidence,
        "sharded_required_evidence": sharded_required_evidence,
    }


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__)
    for name in ("policy", "inventory", "receipts"):
        p.add_argument("--" + name, type=Path, required=True)
    for name in ("policy", "inventory"):
        p.add_argument("--" + name + "-sha256", required=True)
    p.add_argument("--now-utc", required=True)
    p.add_argument("--compare-monolithic")
    p.add_argument("--compare-shard-group")
    a = p.parse_args(argv)
    try:
        if bool(a.compare_monolithic) != bool(a.compare_shard_group):
            raise v.Invalid("incomplete-comparison-arguments")
        policy = v.read(a.policy)
        inventory = v.read(a.inventory)
        receipts = v.read(a.receipts)
        out = evaluate_v2(
            policy,
            inventory,
            receipts,
            a.policy_sha256,
            a.inventory_sha256,
            a.now_utc,
        )
        if a.compare_monolithic:
            cmp_out = compare_monolithic_and_sharded(
                out, policy, inventory, receipts, a.compare_monolithic, a.compare_shard_group
            )
            out["monolithic_vs_sharded"] = cmp_out
            if cmp_out["comparison"] != "EQUIVALENT_PASS":
                out["evidence_complete_and_green"] = False
    except (ValueError, OSError, TypeError, RecursionError) as exc:
        reason = str(exc) if isinstance(exc, v.Invalid) else "invalid-input"
        out = {
            "version": 2,
            "shadow_only": True,
            "merge_authorized": False,
            "replace_existing_gate": False,
            "evidence_complete_and_green": False,
            "status": "UNKNOWN",
            "reason": reason,
        }
    print(json.dumps(out, sort_keys=True, separators=(",", ":")))
    return 0 if out["evidence_complete_and_green"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
