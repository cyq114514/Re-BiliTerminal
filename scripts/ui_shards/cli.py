#!/usr/bin/env python3
"""Unified CLI for Phase 2 UI shard planning, execution, evidence collection, and local fault injection."""
import argparse
import json
from pathlib import Path
import sys
import tempfile

ROOT = Path(__file__).resolve().parents[2]
for extra in (ROOT / "scripts", ROOT / "scripts/ci_verdict"):
    if str(extra) not in sys.path:
        sys.path.insert(0, str(extra))

import shadow as verdict_v1
from ui_shards.collector import (
    collect_and_evaluate,
    render_markdown_summary,
    write_collection_outputs,
)
from ui_shards.executor import (
    AdbShardBackend,
    FaultSpec,
    RunContext,
    ShardExecutor,
    SimulatedShardBackend,
    inject_simulated_illegal_replay,
)
from ui_shards.plan import (
    MONOLITHIC_LANE_ID,
    PAIR_VARIANT,
    SHARD_GROUP_ID,
    TOPOLOGIES,
    build_shard_plan,
    write_plan_bundle,
)
from ui_shards.shadow_compare import (
    DEFAULT_REQUIRED_ROUNDS,
    aggregate_shadow_rounds,
    compare_shadow_round,
    write_shadow_comparison_outputs,
)

DEFAULT_NOW = "2027-01-01T12:00:00Z"
DEFAULT_OBS = "2027-01-01T11:30:00Z"
DEFAULT_EXP = "2027-01-08T11:30:00Z"


def _default_candidate(args):
    return {
        "repository": args.repository,
        "pr": args.pr,
        "base": args.base_sha,
        "head": args.head_sha,
        "merge": args.merge_sha,
        "tree": args.tree_sha,
        "parents": [args.base_sha, args.head_sha],
    }


def _default_pair(candidate, recipe_sha256, *, artifact_id=8801, run=9001, producer_job=4001):
    return {
        "subject": verdict_v1.sha(candidate),
        "variant": PAIR_VARIANT,
        "recipe_sha256": recipe_sha256,
        "producer_run": run,
        "producer_attempt": 1,
        "producer_job": producer_job,
        "artifact_id": artifact_id,
        "archive_sha256": verdict_v1.sha(f"archive:{artifact_id}"),
        "app_sha256": verdict_v1.sha(f"app:{artifact_id}"),
        "test_sha256": verdict_v1.sha(f"test:{artifact_id}"),
    }


def cmd_plan(args):
    candidate = _default_candidate(args)
    plan, policy, policy_sha = build_shard_plan(
        candidate,
        args.recipe_sha256,
        topology=args.topology,
        repo_root=Path(args.repo_root),
        include_monolithic=args.include_monolithic,
    )
    if args.out_dir:
        write_plan_bundle(Path(args.out_dir), plan, policy)
    summary = {
        "shadow_only": True,
        "merge_authorized": False,
        "replace_existing_gate": False,
        "topology": plan["topology"],
        "policy_sha256": policy_sha,
        "monolithic_classes": len(plan["monolithic"]["classes"]),
        "monolithic_methods": len(plan["monolithic"]["expected_methods"]),
        "monolithic_required_methods": len(plan["monolithic"]["required_methods"]),
        "monolithic_allowed_skips": len(plan["monolithic"]["allowed_skips"]),
        "shards": {
            lid: {
                "shard": s["shard"],
                "classes": len(s["classes"]),
                "methods": len(s["expected_methods"]),
                "required_methods": len(s["required_methods"]),
                "allowed_skips": len(s["allowed_skips"]),
                "gates": s["gates"],
                "timeout_seconds": s["timeout_seconds"],
            }
            for lid, s in plan["shards"].items()
        },
    }
    print(json.dumps(summary, indent=2, ensure_ascii=False))
    return 0


def _load_external_trusted_witness(witness_path_str: str, forbidden_roots):
    """Load an external out-of-band trusted witness JSON, rejecting files inside artifact roots or symlinks."""
    if not witness_path_str:
        return None
    wp = Path(witness_path_str)
    if wp.is_symlink() or not wp.is_file():
        raise SystemExit(f"trusted witness must be an ordinary non-symlink file: {wp}")
    resolved_w = wp.resolve()
    for root in forbidden_roots:
        r_root = Path(root).resolve()
        if resolved_w == r_root or r_root in resolved_w.parents:
            raise SystemExit(f"trusted-witness-must-be-outside-artifacts-root: {wp}")
    return json.loads(wp.read_text(encoding="utf-8"))


def cmd_collect(args):
    policy = json.loads(Path(args.policy).read_text(encoding="utf-8"))
    policy_sha = args.policy_sha256 or verdict_v1.sha(policy)
    witness = _load_external_trusted_witness(args.trusted_witness, [args.artifacts_root])
    result = collect_and_evaluate(
        policy,
        policy_sha,
        Path(args.artifacts_root),
        args.now_utc,
        compare_monolithic=args.compare_monolithic,
        compare_shard_group=args.compare_shard_group,
        allow_simulated=args.allow_simulated,
        trusted_witness=witness,
    )
    if args.out_dir:
        write_collection_outputs(Path(args.out_dir), policy, policy_sha, result)
    out = dict(result["verdict"])
    out["evidence_origin"] = result["evidence_origin"]
    out["simulated_evidence_only"] = result["simulated_evidence_only"]
    out["structural_evidence_valid"] = result["structural_evidence_valid"]
    out["witness_structure_matched"] = result["witness_structure_matched"]
    out["trusted_witness_verified"] = result["trusted_witness_verified"]
    out["real_android_verified"] = result["real_android_verified"]
    print(json.dumps(out, sort_keys=True, indent=2))
    return 0 if result["verdict"].get("evidence_complete_and_green") else 1


def cmd_shadow_compare(args):
    policy = json.loads(Path(args.policy).read_text(encoding="utf-8"))
    policy_sha = args.policy_sha256 or verdict_v1.sha(policy)
    witness = _load_external_trusted_witness(args.trusted_witness, args.round_dir)
    if len(args.round_dir) == 1 and not args.cohort:
        payload = compare_shadow_round(
            policy,
            policy_sha,
            Path(args.round_dir[0]),
            args.now_utc,
            monolithic_lane=args.monolithic_lane,
            shard_group=args.shard_group,
            allow_simulated=args.allow_simulated,
            trusted_witness=witness,
        )
        ok = payload["comparison"] == "EQUIVALENT_PASS" and (
            payload["real_android_verified"] or args.allow_simulated
        )
    else:
        payload = aggregate_shadow_rounds(
            [Path(rdir) for rdir in args.round_dir],
            policy=policy,
            policy_sha256=policy_sha,
            now_utc=args.now_utc,
            monolithic_lane=args.monolithic_lane,
            shard_group=args.shard_group,
            required_rounds=args.required_rounds,
            allow_simulated=args.allow_simulated,
            trusted_witness=witness,
        )
        ok = bool(payload["ready_for_maintainer_review"])
    if args.out_dir:
        write_shadow_comparison_outputs(Path(args.out_dir), payload)
    print(json.dumps(payload, sort_keys=True, indent=2, ensure_ascii=False))
    return 0 if ok else 1


def cmd_run_shard(args):
    plan = json.loads(Path(args.plan).read_text(encoding="utf-8"))
    lane_id = args.lane
    if lane_id in plan["shards"]:
        lane_plan = plan["shards"][lane_id]
    elif lane_id == plan.get("monolithic_lane"):
        lane_plan = plan["monolithic"]
    else:
        raise SystemExit(f"unknown lane in plan: {lane_id}")
    pair = json.loads(Path(args.pair).read_text(encoding="utf-8"))
    ctx = RunContext(
        candidate=plan["candidate"],
        policy_sha256=plan["policy_sha256"],
        run=args.run_id,
        run_attempt=args.run_attempt,
        runner=args.runner,
        observed_at=args.observed_at,
        expires_at=args.expires_at,
        pair=pair,
        apk_dir=Path(args.apk_dir) if args.apk_dir else None,
        repo_root=Path(args.repo_root),
    )
    backend = (
        AdbShardBackend(serial=args.serial)
        if args.backend == "adb"
        else SimulatedShardBackend()
    )
    executor = ShardExecutor(backend)
    summary = executor.execute_lane(lane_plan, ctx, Path(args.out_dir) / lane_id, args.job_id)
    print(json.dumps(summary, indent=2, ensure_ascii=False))
    return 0 if summary["job_conclusion"] == "success" else 1


def run_fault_injection_matrix(topology="3shard", repo_root=ROOT):
    """Run deterministic local fault-injection & equivalence scenarios end-to-end through #371."""
    candidate = {
        "repository": "cyq114514/Re-BiliTerminal",
        "pr": 999,
        "base": "a" * 40,
        "head": "b" * 40,
        "merge": "c" * 40,
        "tree": "d" * 40,
        "parents": ["a" * 40, "b" * 40],
    }
    recipe = "f" * 64
    base_pair = _default_pair(candidate, recipe, artifact_id=8801)
    other_pair = _default_pair(candidate, recipe, artifact_id=8802)
    first_shard = next(iter(TOPOLOGIES[topology]))

    scenarios = [
        ("clean_sharded_pass", False, {}, (), (), True, "PASS", None),
        ("monolithic_vs_sharded_equivalent", True, {}, (), (), True, "PASS", "EQUIVALENT_PASS"),
        (
            "pre_apk_infra_single_fresh_retry_pass",
            False,
            {("round-hiwear", 1): FaultSpec(kind="pre-apk-infra"), ("round-hiwear", 2): FaultSpec(kind="pass")},
            (),
            (),
            True,
            "PASS",
            None,
        ),
        (
            "pre_apk_infra_retry_exhausted_blocks",
            False,
            {("round-hiwear", 1): FaultSpec(kind="pre-apk-infra"), ("round-hiwear", 2): FaultSpec(kind="pre-apk-infra")},
            (),
            (),
            False,
            "INFRA_FAIL",
            None,
        ),
        (
            "pre_apk_infra_retry_same_guest_blocks",
            False,
            {
                ("round-hiwear", 1): FaultSpec(kind="pre-apk-infra"),
                ("round-hiwear", 2): FaultSpec(kind="pass", force_retry_on_same_guest=True),
            },
            (),
            (),
            False,
            "UNKNOWN",
            None,
        ),
        (
            "product_failure_blocks_no_retry",
            False,
            {"round-hiwear": FaultSpec(kind="product-fail")},
            (),
            (),
            False,
            "PRODUCT_FAIL",
            None,
        ),
        (
            "product_failure_forced_replay_becomes_flaky",
            False,
            {("round-hiwear", 1): FaultSpec(kind="product-fail"), ("round-hiwear", 2): FaultSpec(kind="pass")},
            (),
            ("round-hiwear",),
            False,
            "FLAKY",
            None,
        ),
        (
            "fixture_postgate_failure_blocks",
            False,
            {"round-media": FaultSpec(kind="fixture-fail", target_gate="offline-feed-path-audit")},
            (),
            (),
            False,
            "FIXTURE_FAIL",
            None,
        ),
        (
            "instrumentation_timeout_blocks_no_retry",
            False,
            {first_shard: FaultSpec(kind="timeout")},
            (),
            (),
            False,
            "TIMEOUT",
            None,
        ),
        (
            "platform_cancelled_blocks",
            False,
            {"round-media": FaultSpec(kind="cancelled")},
            (),
            (),
            False,
            "CANCELLED",
            None,
        ),
        (
            "platform_not_run_blocks",
            False,
            {"round-media": FaultSpec(kind="not-run")},
            (),
            (),
            False,
            "NOT_RUN",
            None,
        ),
        (
            "missing_shard_execution_blocks",
            False,
            {},
            ("round-media",),
            (),
            False,
            "UNKNOWN",
            None,
        ),
        (
            "cross_shard_apk_pair_mismatch_blocks",
            False,
            {"round-hiwear": FaultSpec(kind="pass", override_pair=other_pair)},
            (),
            (),
            False,
            "UNKNOWN",
            None,
        ),
        (
            "cross_shard_shared_guest_blocks",
            False,
            {
                first_shard: FaultSpec(
                    kind="pass",
                    override_boot_id="99999999-aaaa-4bbb-8ccc-dddddddddddd",
                    override_host_process_id="qemu-pid:1001:start:100",
                ),
                "round-hiwear": FaultSpec(
                    kind="pass",
                    override_boot_id="99999999-aaaa-4bbb-8ccc-dddddddddddd",
                    override_host_process_id="qemu-pid:2002:start:200",
                ),
            },
            (),
            (),
            False,
            "UNKNOWN",
            None,
        ),
        (
            "missing_method_blocks",
            False,
            {"round-media": FaultSpec(kind="missing-method")},
            (),
            (),
            False,
            "UNKNOWN",
            None,
        ),
        (
            "unapproved_skip_blocks",
            False,
            {"round-hiwear": FaultSpec(kind="unapproved-skip")},
            (),
            (),
            False,
            "UNKNOWN",
            None,
        ),
        (
            "tampered_skip_reason_blocks",
            False,
            {first_shard: FaultSpec(kind="tampered-skip-reason")},
            (),
            (),
            False,
            "UNKNOWN",
            None,
        ),
        (
            "forged_status_pass_over_junit_fail_blocks",
            False,
            {"round-hiwear": FaultSpec(kind="forged-status-pass")},
            (),
            (),
            False,
            "UNKNOWN",
            None,
        ),
        (
            "symlink_evidence_smuggling_blocks",
            False,
            {"round-media": FaultSpec(kind="symlink-evidence")},
            (),
            (),
            False,
            "UNKNOWN",
            None,
        ),
        (
            "wrong_device_abi_blocks",
            False,
            {"round-hiwear": FaultSpec(kind="wrong-device-abi")},
            (),
            (),
            False,
            "UNKNOWN",
            None,
        ),
        (
            "expired_evidence_blocks",
            False,
            {"round-media": FaultSpec(kind="expired-evidence", override_expires_at="2027-01-01T11:59:59Z")},
            (),
            (),
            False,
            "UNKNOWN",
            None,
        ),
        (
            "monolithic_vs_sharded_divergence_blocks",
            True,
            {"round-hiwear": FaultSpec(kind="product-fail")},
            (),
            (),
            False,
            "PRODUCT_FAIL",
            "DIVERGENT_VERDICT",
        ),
        (
            "avd_identity_drift_post_instrument_blocks",
            False,
            {"round-hiwear": FaultSpec(kind="pass", drift_checkpoint="post_instrument")},
            (),
            (),
            False,
            "UNKNOWN",
            None,
        ),
        (
            "avd_identity_drift_post_gates_blocks",
            False,
            {"round-media": FaultSpec(kind="pass", drift_checkpoint="post_gates")},
            (),
            (),
            False,
            "UNKNOWN",
            None,
        ),
    ]

    report = []
    all_passed = True
    for name, include_mono, faults, omit_lanes, force_retry, exp_green, exp_group_status, exp_cmp in scenarios:
        plan, policy, policy_sha = build_shard_plan(
            candidate,
            recipe,
            topology=topology,
            repo_root=repo_root,
            include_monolithic=include_mono,
        )
        ctx = RunContext(
            candidate=candidate,
            policy_sha256=policy_sha,
            run=9001,
            run_attempt=1,
            runner="local-fault-inject",
            observed_at=DEFAULT_OBS,
            expires_at=DEFAULT_EXP,
            pair=base_pair,
            repo_root=repo_root,
        )
        with tempfile.TemporaryDirectory() as tmp:
            backend = SimulatedShardBackend(faults=faults)
            executor = ShardExecutor(backend)
            executor.execute_plan(plan, ctx, Path(tmp), omit_lanes=tuple(set(omit_lanes) | set(force_retry)))
            job_cursor = ctx.base_job_id + 100
            for lane_id in force_retry:
                job_cursor += 1
                lane_plan = plan["shards"][lane_id] if lane_id in plan["shards"] else plan["monolithic"]
                inject_simulated_illegal_replay(backend, lane_plan, ctx, Path(tmp) / lane_id, job_cursor)
            res = collect_and_evaluate(
                policy,
                policy_sha,
                Path(tmp),
                DEFAULT_NOW,
                compare_monolithic=MONOLITHIC_LANE_ID if include_mono else None,
                compare_shard_group=SHARD_GROUP_ID if include_mono else None,
                allow_simulated=True,
            )
            verdict = res["verdict"]
            got_green = verdict.get("evidence_complete_and_green")
            got_group = verdict.get("shard_groups", {}).get(SHARD_GROUP_ID, {}).get("status", verdict.get("status"))
            got_cmp = verdict.get("monolithic_vs_sharded", {}).get("comparison") if include_mono else None
            # Simulated fault-injection matrix MUST NEVER mark real_android_verified=True!
            origin_ok = (res["simulated_evidence_only"] is True) and (res["real_android_verified"] is False)
            ok = (got_green == exp_green) and (got_group == exp_group_status) and (got_cmp == exp_cmp) and origin_ok
            if not ok:
                all_passed = False
            report.append({
                "scenario": name,
                "ok": ok,
                "evidence_origin": res["evidence_origin"],
                "simulated_evidence_only": res["simulated_evidence_only"],
                "real_android_verified": res["real_android_verified"],
                "expected_green": exp_green,
                "actual_green": got_green,
                "expected_group_status": exp_group_status,
                "actual_group_status": got_group,
                "expected_comparison": exp_cmp,
                "actual_comparison": got_cmp,
            })
    return all_passed, report


def cmd_fault_inject(args):
    ok, report = run_fault_injection_matrix(topology=args.topology, repo_root=Path(args.repo_root))
    print(json.dumps({
        "shadow_only": True,
        "merge_authorized": False,
        "replace_existing_gate": False,
        "topology": args.topology,
        "total_scenarios": len(report),
        "passed_scenarios": sum(1 for r in report if r["ok"]),
        "all_passed": ok,
        "results": report,
    }, indent=2, ensure_ascii=False))
    return 0 if ok else 1


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__)
    sub = ap.add_subparsers(dest="command", required=True)

    p_plan = sub.add_parser("plan", help="Generate source-bound shard plan & #371 v2 policy")
    p_plan.add_argument("--topology", choices=sorted(TOPOLOGIES), default="3shard")
    p_plan.add_argument("--include-monolithic", action="store_true")
    p_plan.add_argument("--repository", default="cyq114514/Re-BiliTerminal")
    p_plan.add_argument("--pr", type=int, default=1)
    p_plan.add_argument("--base-sha", default="a" * 40)
    p_plan.add_argument("--head-sha", default="b" * 40)
    p_plan.add_argument("--merge-sha", default="c" * 40)
    p_plan.add_argument("--tree-sha", default="d" * 40)
    p_plan.add_argument("--recipe-sha256", default="f" * 64)
    p_plan.add_argument("--repo-root", default=str(ROOT))
    p_plan.add_argument("--out-dir", default="")
    p_plan.set_defaults(func=cmd_plan)

    p_col = sub.add_parser("collect", help="Collect shard raw artifacts & evaluate via #371")
    p_col.add_argument("--policy", required=True)
    p_col.add_argument("--policy-sha256", default="")
    p_col.add_argument("--artifacts-root", required=True)
    p_col.add_argument("--now-utc", default=DEFAULT_NOW)
    p_col.add_argument("--compare-monolithic", default=None)
    p_col.add_argument("--compare-shard-group", default=None)
    p_col.add_argument("--allow-simulated", action="store_true", help="Explicitly opt-in to simulated local evidence (NEVER real Android verification)")
    p_col.add_argument("--trusted-witness", default="", help="Optional external out-of-band server/host witness JSON (must be outside artifacts root)")
    p_col.add_argument("--out-dir", default="")
    p_col.set_defaults(func=cmd_collect)

    p_sc = sub.add_parser("shadow-compare", help="Run monolithic vs sharded A/B shadow comparison (single round or cohort)")
    p_sc.add_argument("--policy", required=True)
    p_sc.add_argument("--policy-sha256", default="")
    p_sc.add_argument("--round-dir", action="append", required=True, help="Path to one shadow round artifacts root (repeatable)")
    p_sc.add_argument("--now-utc", default=DEFAULT_NOW)
    p_sc.add_argument("--monolithic-lane", default=MONOLITHIC_LANE_ID)
    p_sc.add_argument("--shard-group", default=SHARD_GROUP_ID)
    p_sc.add_argument("--required-rounds", type=int, default=DEFAULT_REQUIRED_ROUNDS)
    p_sc.add_argument("--cohort", action="store_true", help="Always output multi-round cohort summary even for a single round")
    p_sc.add_argument("--allow-simulated", action="store_true", help="Explicitly opt-in to simulated local evidence (never eligible for maintainer gate review)")
    p_sc.add_argument("--trusted-witness", default="", help="Optional external out-of-band server/host witness JSON (must be outside round dirs)")
    p_sc.add_argument("--out-dir", default="")
    p_sc.set_defaults(func=cmd_shadow_compare)

    p_run = sub.add_parser("run-shard", help="Execute one shard into raw artifact directory")
    p_run.add_argument("--plan", required=True)
    p_run.add_argument("--lane", required=True)
    p_run.add_argument("--pair", required=True)
    p_run.add_argument("--out-dir", required=True)
    p_run.add_argument("--backend", choices=("sim", "adb"), default="sim")
    p_run.add_argument("--serial", default="emulator-5554")
    p_run.add_argument("--apk-dir", default="")
    p_run.add_argument("--run-id", type=int, default=9001)
    p_run.add_argument("--run-attempt", type=int, default=1)
    p_run.add_argument("--job-id", type=int, default=5001)
    p_run.add_argument("--runner", default="local-runner")
    p_run.add_argument("--observed-at", default=DEFAULT_OBS)
    p_run.add_argument("--expires-at", default=DEFAULT_EXP)
    p_run.add_argument("--repo-root", default=str(ROOT))
    p_run.set_defaults(func=cmd_run_shard)

    p_fi = sub.add_parser("fault-inject", help="Run full local fault-injection & equivalence suite")
    p_fi.add_argument("--topology", choices=sorted(TOPOLOGIES), default="3shard")
    p_fi.add_argument("--repo-root", default=str(ROOT))
    p_fi.set_defaults(func=cmd_fault_inject)

    args = ap.parse_args(argv)
    return args.func(args)


if __name__ == "__main__":
    raise SystemExit(main())
