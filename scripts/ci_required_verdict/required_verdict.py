#!/usr/bin/env python3
"""Offline CI 2.1 P4 unified Required Verdict gate simulator (shadow only, credential-free).

Evaluates independently collected, digest-pinned PR check observations, trusted evidence
manifests, raw verified evidence contents, and immutable raw receipts for one exact
candidate (repository, pr, base, head, merge, tree, ordered parents).

Hardened R4 invariants:
- Trusted policy binds expected_workflow_sha (40-hex) for every required check;
- Strict run_attempt budget (1 or 2 only) tied to attempts and first-attempt provenance;
- Evidence manifest entries bind exact logical GitHub Actions locator fields
  (repository, run_id, run_attempt, producer_job_id, artifact_id, safe artifact_entry_path)
  and canonical logical source_uri (NOTE: offline logical locator format check only,
  NOT proof of live server fetch; online verification stays NOT_RUN);
- INFRA retry requires a real, verified first-attempt raw failure receipt whose
  pre_apk_infra_failure payload is parsed AND every one of its 5 pre_apk_proofs digests
  is verified through the exact same verify_evidence_items() byte-hash + manifest check
  (distinct non-zero digests bound to real raw bytes; duplicate or unlisted digests fail);
- Strict monotonic clock chain: first_observed_at < observed_at <= collected_at <= now < expires_at;
- Every cited evidence SHA-256 MUST exist in snapshot.evidence_manifest AND match
  hashlib.sha256(raw_bytes) + byte_size in receipts.evidence_contents.

Always emits shadow_only=True, merge_authorized=False, and replace_existing_checks=False.
No network, no credentials, no workflow/branch-protection edits.
"""
import argparse
from datetime import datetime, timezone
import hashlib
import importlib.util
import json
from pathlib import Path
import re

ROOT = Path(__file__).resolve().parents[2]


def _load_verdict_primitives():
    path = ROOT / "scripts/ci_verdict/shadow.py"
    spec = importlib.util.spec_from_file_location("rebili_ci_verdict_shadow", path)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


v = _load_verdict_primitives()

WORKFLOW = r"\.github/workflows/[A-Za-z0-9_-]+\.ya?ml"
ENTRY_PATH = re.compile(r"[A-Za-z0-9_][A-Za-z0-9_.-]*(?:/[A-Za-z0-9_][A-Za-z0-9_.-]*)*\Z")
TIMESTAMP = re.compile(r"[0-9]{4}-[0-9]{2}-[0-9]{2}T[0-9]{2}:[0-9]{2}:[0-9]{2}Z\Z")
TRUSTED_APPS = frozenset({"github-actions"})
ALLOWED_PR_EVENTS = frozenset({"pull_request"})
PRE_APK_INFRA_ROLE = "pre_apk_infra_failure"
PRE_APK_INFRA_SCHEMA = "ci21-pre-apk-infra-evidence-v1"
PRE_APK_INFRA_PROOFS = {
    "kitkat-acore-pre-apk": v.PROOFS["kitkat-acore-pre-apk"],
    "pre-apk-emulator-infra": frozenset({
        "first-failure",
        "pre-apk-infra-receipt",
        "no-app-installed",
        "no-product-execution",
        "retained-first-attempt",
    }),
}
CHECK_STATUSES = frozenset({
    "PASS",
    "PRODUCT_FAIL",
    "INFRA_FAIL",
    "FIXTURE_FAIL",
    "TIMEOUT",
    "FLAKY",
    "NOT_RUN",
    "NOT_REQUIRED",
    "CANCELLED",
    "IN_PROGRESS",
    "SKIPPED",
    "UNKNOWN",
})
LEGACY_GREEN = frozenset({"success"})
LEGACY_BLOCKING = frozenset({
    "failure", "cancelled", "timed_out", "skipped", "pending",
    "missing", "neutral", "action_required",
})


def parse_utc(value):
    v.check(type(value) is str and TIMESTAMP.fullmatch(value), "invalid-timestamp")
    try:
        return datetime.strptime(value, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc)
    except ValueError:
        raise v.Invalid("invalid-timestamp") from None


def check_name_token(value):
    v.check(
        type(value) is str
        and 1 <= len(value) <= 200
        and value == value.strip()
        and not any(ord(c) < 32 or ord(c) == 127 for c in value),
        "invalid-check-name",
    )


def nonzero_h64(value):
    v.token(value, v.H64)
    v.check(value != "0" * 64, "zero-sha256-digest")


def canonical_service_uri(repository, run_id, run_attempt, job_id, artifact_id, entry_path):
    return (
        f"https://api.github.com/repos/{repository}/actions/runs/{run_id}"
        f"/attempts/{run_attempt}/jobs/{job_id}/artifacts/{artifact_id}/{entry_path}"
    )


def canonical_job_log_uri(repository, run_id, run_attempt, job_id):
    return (
        f"https://api.github.com/repos/{repository}/actions/runs/{run_id}"
        f"/attempts/{run_attempt}/jobs/{job_id}/logs"
    )


JOB_LOG_MANIFEST_KEYS = (
    "role check_id repository run_id run_attempt producer_job_id source_kind "
    "artifact_entry_path content_type byte_size sha256 source_uri"
)


def validate_safe_entry_path(value):
    v.check(
        type(value) is str
        and 1 <= len(value) <= 256
        and ENTRY_PATH.fullmatch(value) is not None
        and ".." not in value.split("/"),
        "invalid-artifact-entry-path",
    )


def validate_policy_check(spec):
    v.exact(
        spec,
        "check_name workflow_id workflow_path expected_workflow_sha trusted_app_slug "
        "allowed_events required_evidence max_age_seconds allow_infra_retry",
    )
    check_name_token(spec["check_name"])
    v.integer(spec["workflow_id"])
    v.token(spec["workflow_path"], WORKFLOW)
    v.token(spec["expected_workflow_sha"], v.H40)
    v.check(spec["trusted_app_slug"] in TRUSTED_APPS, "untrusted-policy-app-slug")
    v.check(
        type(spec["allowed_events"]) is list
        and bool(spec["allowed_events"])
        and set(spec["allowed_events"]) <= ALLOWED_PR_EVENTS
        and len(set(spec["allowed_events"])) == len(spec["allowed_events"]),
        "invalid-allowed-events",
    )
    v.names(spec["required_evidence"])
    v.integer(spec["max_age_seconds"])
    v.check(type(spec["allow_infra_retry"]) is bool, "invalid-retry-flag")


def validate_producer(prod):
    v.exact(prod, "app_slug workflow_id workflow_path workflow_sha run_id run_attempt job_id event ref")
    v.token(prod["app_slug"])
    v.integer(prod["workflow_id"])
    v.token(prod["workflow_path"], WORKFLOW)
    v.token(prod["workflow_sha"], v.H40)
    v.integer(prod["run_id"])
    v.integer(prod["run_attempt"])
    v.integer(prod["job_id"])
    v.token(prod["event"])
    v.check(type(prod["ref"]) is str and 1 <= len(prod["ref"]) <= 256, "invalid-ref")


def validate_evidence_digests(digests):
    v.index(digests)
    for key, val in digests.items():
        v.token(key)
        nonzero_h64(val)


def validate_manifest_entry(key_sha, entry):
    nonzero_h64(key_sha)
    job_log = (
        type(entry) is dict
        and set(entry) == set(JOB_LOG_MANIFEST_KEYS.split())
        and entry.get("source_kind") == "job_log"
    )
    if job_log:
        v.exact(entry, JOB_LOG_MANIFEST_KEYS)
        v.check(entry["source_kind"] == "job_log", "untrusted-source-kind")
        v.check(entry["artifact_entry_path"] == "job-log.txt", "invalid-job-log-entry-path")
        v.check(entry["content_type"] == "text/plain", "invalid-content-type")
    else:
        v.exact(
            entry,
            "role check_id repository run_id run_attempt producer_job_id "
            "artifact_id artifact_entry_path content_type byte_size sha256 source_uri",
        )
        v.integer(entry["artifact_id"])
        validate_safe_entry_path(entry["artifact_entry_path"])
        v.check(type(entry["content_type"]) is str and 1 <= len(entry["content_type"]) <= 128, "invalid-content-type")
    v.token(entry["role"])
    v.token(entry["check_id"])
    v.token(entry["repository"], r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")
    v.integer(entry["run_id"])
    v.integer(entry["run_attempt"])
    v.integer(entry["producer_job_id"])
    v.integer(entry["byte_size"])
    nonzero_h64(entry["sha256"])
    v.check(entry["sha256"] == key_sha, "manifest-sha-key-mismatch")
    v.check(type(entry["source_uri"]) is str and 1 <= len(entry["source_uri"]) <= 512, "invalid-source-uri")


def validate_observation_schema(obs):
    v.exact(
        obs,
        "check_id check_name producer candidate status latest_for_candidate "
        "attempts first_attempt_status first_attempt_receipt_sha256 "
        "observed_at expires_at expired evidence_digests receipt_sha256",
    )
    v.token(obs["check_id"])
    check_name_token(obs["check_name"])
    validate_producer(obs["producer"])
    v.candidate(obs["candidate"])
    v.check(obs["status"] in CHECK_STATUSES, "invalid-check-status")
    v.check(type(obs["latest_for_candidate"]) is bool, "invalid-latest-flag")
    v.check(type(obs["attempts"]) is int and obs["attempts"] in (1, 2), "invalid-attempt-count")
    if obs["attempts"] == 1:
        v.check(obs["first_attempt_status"] is None, "unexpected-first-attempt-status")
        v.check(obs["first_attempt_receipt_sha256"] is None, "unexpected-first-attempt-receipt")
    else:
        v.check(obs["first_attempt_status"] in CHECK_STATUSES, "invalid-first-attempt-status")
        if obs["first_attempt_receipt_sha256"] is not None:
            nonzero_h64(obs["first_attempt_receipt_sha256"])
    parse_utc(obs["observed_at"])
    parse_utc(obs["expires_at"])
    v.check(type(obs["expired"]) is bool, "invalid-expired-flag")
    validate_evidence_digests(obs["evidence_digests"])
    nonzero_h64(obs["receipt_sha256"])


def validate_raw_receipt_schema(raw):
    v.exact(
        raw,
        "candidate check_id check_name producer status evidence_digests observed_at expires_at",
    )
    v.candidate(raw["candidate"])
    v.token(raw["check_id"])
    check_name_token(raw["check_name"])
    validate_producer(raw["producer"])
    v.check(raw["status"] in CHECK_STATUSES, "invalid-raw-status")
    validate_evidence_digests(raw["evidence_digests"])
    parse_utc(raw["observed_at"])
    parse_utc(raw["expires_at"])


def validate_raw_receipt_matches_obs(raw, obs):
    validate_raw_receipt_schema(raw)
    v.check(
        v.sha(raw["candidate"]) == v.sha(obs["candidate"])
        and raw["check_id"] == obs["check_id"]
        and raw["check_name"] == obs["check_name"]
        and v.sha(raw["producer"]) == v.sha(obs["producer"])
        and raw["status"] == obs["status"]
        and v.sha(raw["evidence_digests"]) == v.sha(obs["evidence_digests"])
        and raw["observed_at"] == obs["observed_at"]
        and raw["expires_at"] == obs["expires_at"],
        "receipt-observation-mismatch",
    )


def verify_evidence_items(digests, cid, repository, prod, manifest, contents, used_evidence):
    """Verify every cited evidence SHA-256 against trusted service URI, manifest, and raw bytes."""
    problems = []
    for role, ev_sha in digests.items():
        entry = manifest.get(ev_sha)
        if entry is None:
            problems.append(f"unlisted-evidence-digest:{role}")
            continue
        if (
            entry["role"] != role
            or entry["check_id"] != cid
            or entry["repository"] != repository
            or entry["run_id"] != prod["run_id"]
            or entry["run_attempt"] != prod["run_attempt"]
            or entry["producer_job_id"] != prod["job_id"]
        ):
            problems.append(f"evidence-manifest-binding-mismatch:{role}")
            continue
        if entry.get("source_kind") == "job_log":
            expected_uri = canonical_job_log_uri(
                repository, prod["run_id"], prod["run_attempt"], prod["job_id"]
            )
        else:
            expected_uri = canonical_service_uri(
                repository,
                prod["run_id"],
                prod["run_attempt"],
                prod["job_id"],
                entry["artifact_id"],
                entry["artifact_entry_path"],
            )
        if entry["source_uri"] != expected_uri:
            problems.append(f"untrusted-evidence-source-uri:{role}")
            continue
        payload = contents.get(ev_sha)
        if type(payload) is not str:
            problems.append(f"missing-evidence-payload:{role}")
            continue
        raw_bytes = payload.encode("utf-8")
        if len(raw_bytes) != entry["byte_size"] or hashlib.sha256(raw_bytes).hexdigest() != ev_sha:
            problems.append(f"forged-evidence-digest:{role}")
            continue
        used_evidence.add(ev_sha)
    return problems


def parse_and_verify_pre_apk_infra_evidence(
    raw_text, infra_sha, cand_sha, cid, repo, first_raw, manifest, contents, used_evidence
):
    """Parse pre-APK INFRA_FAIL content AND verify every proof digest via the shared evidence verifier."""
    try:
        doc = json.loads(raw_text, object_pairs_hook=v.pairs, parse_constant=lambda _: v.invalid_number())
        v.exact(
            doc,
            "schema classification failure_kind candidate run_id run_attempt job_id "
            "guest_sha256 pre_apk_proofs app_installed product_executed terminal_reached observed_at",
        )
        v.check(doc["schema"] == PRE_APK_INFRA_SCHEMA, "wrong-infra-evidence-schema")
        v.check(doc["classification"] == "INFRA_FAIL", "wrong-infra-classification")
        kind = doc["failure_kind"]
        v.check(type(kind) is str and kind in PRE_APK_INFRA_PROOFS, "unknown-pre-apk-failure-kind")
        v.candidate(doc["candidate"])
        v.check(v.sha(doc["candidate"]) == cand_sha, "infra-evidence-candidate-mismatch")
        fprod = first_raw["producer"]
        v.check(
            doc["run_id"] == fprod["run_id"]
            and doc["run_attempt"] == fprod["run_attempt"]
            and doc["job_id"] == fprod["job_id"],
            "infra-evidence-producer-mismatch",
        )
        nonzero_h64(doc["guest_sha256"])
        v.check(doc["app_installed"] is False, "app-already-installed")
        v.check(doc["product_executed"] is False, "product-already-executed")
        v.check(doc["terminal_reached"] is False, "terminal-already-reached")
        v.check(doc["observed_at"] == first_raw["observed_at"], "infra-evidence-timestamp-mismatch")
        proofs = doc["pre_apk_proofs"]
        v.check(type(proofs) is dict and set(proofs) == set(PRE_APK_INFRA_PROOFS[kind]), "missing-pre-apk-proof-keys")
        for digest in proofs.values():
            nonzero_h64(digest)
        v.check(len(set(proofs.values())) == len(proofs), "duplicate-pre-apk-proof-digest")
        v.check(infra_sha not in set(proofs.values()), "self-referential-pre-apk-proof-digest")
        # Verify every single proof digest through the shared manifest + raw-bytes verifier.
        proof_map = {f"pre_apk_proof_{k}": digest for k, digest in proofs.items()}
        proof_problems = verify_evidence_items(
            proof_map, cid, repo, fprod, manifest, contents, used_evidence
        )
        v.check(not proof_problems, ",".join(proof_problems))
        return True, doc["guest_sha256"], None
    except (ValueError, TypeError, KeyError, RecursionError) as exc:
        return False, None, str(exc) if isinstance(exc, v.Invalid) else "malformed-pre-apk-infra-evidence"


def evaluate_required_verdict(policy, snapshot, receipts, policy_pin, snapshot_pin, now_utc):
    """Evaluate shadow Required Verdict for one PR candidate (strictly fail-closed)."""
    now_dt = parse_utc(now_utc)
    for obj, pin in ((policy, policy_pin), (snapshot, snapshot_pin)):
        nonzero_h64(pin)
        v.check(v.sha(obj) == pin, "untrusted-input-digest")

    v.exact(policy, "version candidate required_checks")
    v.exact(snapshot, "version candidate policy_sha256 collected_at observations evidence_manifest")
    v.exact(receipts, "version entries evidence_contents")
    for obj in (policy, snapshot, receipts):
        v.check(type(obj["version"]) is int and obj["version"] == 1, "unsupported-version")

    cand = policy["candidate"]
    v.candidate(cand)
    cand_sha = v.sha(cand)
    repo = cand["repository"]
    v.check(v.sha(snapshot["candidate"]) == cand_sha, "snapshot-candidate-drift")
    v.check(snapshot["policy_sha256"] == policy_pin, "snapshot-policy-mismatch")

    collected_dt = parse_utc(snapshot["collected_at"])
    v.check(collected_dt <= now_dt, "future-collected-snapshot")

    manifest = snapshot["evidence_manifest"]
    v.index(manifest)
    for key_sha, entry in manifest.items():
        validate_manifest_entry(key_sha, entry)

    raw_entries = receipts["entries"]
    evidence_contents = receipts["evidence_contents"]
    v.index(raw_entries)
    v.index(evidence_contents)
    for key_sha, content in evidence_contents.items():
        nonzero_h64(key_sha)
        v.check(type(content) is str and len(content) <= v.CAP, "invalid-evidence-content")

    required_checks = policy["required_checks"]
    v.index(required_checks)
    v.check(bool(required_checks), "empty-required-checks")
    check_names_to_id = {}
    for cid, spec in sorted(required_checks.items()):
        v.token(cid)
        validate_policy_check(spec)
        v.check(spec["check_name"] not in check_names_to_id, "duplicate-policy-check-name")
        check_names_to_id[spec["check_name"]] = cid

    observations = snapshot["observations"]
    v.check(type(observations) is list and len(observations) <= v.RANGE, "invalid-observations-list")

    expected_pr_ref = f"refs/pull/{cand['pr']}/merge"

    by_id = {cid: [] for cid in required_checks}
    by_name = {spec["check_name"]: [] for spec in required_checks.values()}
    seen_receipts = {}
    seen_jobs = {}
    used_receipts = set()
    used_evidence = set()
    run_attempts_by_run = {}
    global_reasons = []

    for idx, obs in enumerate(observations):
        validate_observation_schema(obs)
        cid = obs["check_id"]
        cname = obs["check_name"]
        if cname in by_name:
            by_name[cname].append((idx, obs))
        if cid in by_id:
            by_id[cid].append((idx, obs))

        rdigest = obs["receipt_sha256"]
        used_receipts.add(rdigest)
        if rdigest not in raw_entries or v.sha(raw_entries[rdigest]) != rdigest:
            global_reasons.append(f"unbound-receipt:{cid}")
        else:
            try:
                validate_raw_receipt_matches_obs(raw_entries[rdigest], obs)
            except v.Invalid:
                global_reasons.append(f"receipt-mismatch:{cid}")

        if rdigest in seen_receipts:
            global_reasons.append(f"duplicate-receipt:{cid}")
        else:
            seen_receipts[rdigest] = cid

        job_id = obs["producer"]["job_id"]
        if job_id in seen_jobs and seen_jobs[job_id] != cid:
            global_reasons.append(f"shared-job-id:{job_id}")
        else:
            seen_jobs[job_id] = cid

    per_check = {}
    blocking_categories = set()

    for cid, spec in sorted(required_checks.items()):
        cname = spec["check_name"]
        combined_map = {idx: obs for idx, obs in by_id[cid]}
        for idx, obs in by_name[cname]:
            combined_map[idx] = obs
        combined = [combined_map[k] for k in sorted(combined_map)]

        reasons = []
        category = None

        if not combined:
            per_check[cid] = {
                "check_name": cname,
                "status": "MISSING",
                "verdict": "BLOCKED_MISSING",
                "reasons": ["missing-required-check"],
            }
            blocking_categories.add("BLOCKED_MISSING")
            continue

        if len(combined) > 1:
            reasons.append("conflicting-duplicate-check-observations")
            category = "BLOCKED_CONFLICT"

        obs = combined[-1]
        prod = obs["producer"]
        rdigest = obs["receipt_sha256"]

        # 1. Producer authenticity, workflow identity & pinned expected_workflow_sha
        if (
            obs["check_id"] != cid
            or obs["check_name"] != cname
            or prod["app_slug"] != spec["trusted_app_slug"]
            or prod["workflow_id"] != spec["workflow_id"]
            or prod["workflow_path"] != spec["workflow_path"]
            or prod["event"] not in spec["allowed_events"]
            or prod["ref"] != expected_pr_ref
        ):
            reasons.append("untrusted-producer-or-workflow")
            category = category or "BLOCKED_UNTRUSTED_PRODUCER"

        if prod["workflow_sha"] != spec["expected_workflow_sha"]:
            reasons.append("untrusted-workflow-sha")
            category = category or "BLOCKED_UNTRUSTED_PRODUCER"

        # 2. Candidate identity
        if v.sha(obs["candidate"]) != cand_sha:
            reasons.append("candidate-sha-or-tree-drift")
            category = category or "BLOCKED_STALE_OR_DRIFT"

        # 3. Receipt binding & trusted-URI + byte-verified evidence manifest checks
        if rdigest not in raw_entries or v.sha(raw_entries[rdigest]) != rdigest:
            reasons.append("missing-or-tampered-raw-receipt")
            category = category or "BLOCKED_INCOMPLETE_EVIDENCE"
        else:
            try:
                validate_raw_receipt_matches_obs(raw_entries[rdigest], obs)
            except v.Invalid:
                reasons.append("receipt-observation-mismatch")
                category = category or "BLOCKED_INCOMPLETE_EVIDENCE"

        if not set(spec["required_evidence"]) <= set(obs["evidence_digests"]):
            reasons.append("missing-required-evidence-digests")
            category = category or "BLOCKED_INCOMPLETE_EVIDENCE"

        ev_problems = verify_evidence_items(
            obs["evidence_digests"], cid, repo, prod, manifest, evidence_contents, used_evidence
        )
        if ev_problems:
            reasons.extend(ev_problems)
            category = category or (
                "BLOCKED_UNTRUSTED_PRODUCER"
                if any(p.startswith("untrusted-evidence-source-uri:") for p in ev_problems)
                else "BLOCKED_INCOMPLETE_EVIDENCE"
            )

        # 4. Strict monotonic clock & freshness: observed_at <= collected_at <= now < expires_at
        obs_dt = parse_utc(obs["observed_at"])
        exp_dt = parse_utc(obs["expires_at"])
        if exp_dt < obs_dt:
            reasons.append("invalid-evidence-window")
            category = category or "BLOCKED_INCOMPLETE_EVIDENCE"
        if obs_dt > collected_dt:
            reasons.append("observed-after-snapshot-collection")
            category = category or "BLOCKED_STALE_OR_DRIFT"
        if obs_dt > now_dt:
            reasons.append("future-observed-evidence")
            category = category or "BLOCKED_STALE_OR_DRIFT"
        if obs["expired"] or now_dt >= exp_dt or (now_dt - obs_dt).total_seconds() > spec["max_age_seconds"]:
            reasons.append("expired-or-stale-evidence")
            category = category or "BLOCKED_STALE_OR_DRIFT"
        if obs["latest_for_candidate"] is not True:
            reasons.append("stale-green-superseded-by-newer-run")
            category = category or "BLOCKED_STALE_OR_DRIFT"

        # 5. Strict run_attempt budget & real parsed first-attempt pre-APK INFRA evidence verification
        ra = prod["run_attempt"]
        if ra > 2:
            reasons.append("unauthorized-run-attempt-count")
            category = category or "BLOCKED_CONFLICT"
        elif obs["attempts"] == 1 and ra != 1:
            reasons.append("run-attempt-mismatch-for-single-attempt")
            category = category or "BLOCKED_CONFLICT"

        effective_status = obs["status"]
        first_receipt_verified_infra = False
        first_sha = obs["first_attempt_receipt_sha256"]
        if obs["attempts"] == 2:
            if first_sha is None:
                reasons.append("missing-first-attempt-raw-receipt")
                category = category or "BLOCKED_INCOMPLETE_EVIDENCE"
            elif first_sha == rdigest:
                reasons.append("first-and-final-receipt-identical")
                category = category or "BLOCKED_CONFLICT"
            else:
                used_receipts.add(first_sha)
                if first_sha in seen_receipts and seen_receipts[first_sha] != cid:
                    reasons.append("reused-first-attempt-receipt")
                    category = category or "BLOCKED_CONFLICT"
                else:
                    seen_receipts[first_sha] = cid

                first_raw = raw_entries.get(first_sha)
                if first_raw is None or v.sha(first_raw) != first_sha:
                    reasons.append("missing-or-tampered-first-attempt-raw-receipt")
                    category = category or "BLOCKED_INCOMPLETE_EVIDENCE"
                else:
                    try:
                        validate_raw_receipt_schema(first_raw)
                    except v.Invalid:
                        reasons.append("malformed-first-attempt-raw-receipt")
                        category = category or "BLOCKED_INCOMPLETE_EVIDENCE"
                    else:
                        fprod = first_raw["producer"]
                        fobs_dt = parse_utc(first_raw["observed_at"])
                        same_lineage = (
                            v.sha(first_raw["candidate"]) == cand_sha
                            and first_raw["check_id"] == cid
                            and first_raw["check_name"] == cname
                            and fprod["app_slug"] == spec["trusted_app_slug"]
                            and fprod["workflow_id"] == spec["workflow_id"]
                            and fprod["workflow_path"] == spec["workflow_path"]
                            and fprod["workflow_sha"] == spec["expected_workflow_sha"]
                            and fprod["run_id"] == prod["run_id"]
                            and fprod["event"] == prod["event"]
                            and fprod["ref"] == expected_pr_ref
                            and fprod["run_attempt"] == 1
                            and fprod["run_attempt"] <= ra
                            and ((ra == 1 and fprod["job_id"] == prod["job_id"])
                                 or (ra == 2 and fprod["job_id"] != prod["job_id"]))
                            and first_raw["status"] == obs["first_attempt_status"]
                        )
                        if not same_lineage:
                            reasons.append("first-attempt-lineage-mismatch")
                            category = category or "BLOCKED_CONFLICT"
                        if not (fobs_dt < obs_dt <= collected_dt):
                            reasons.append("first-attempt-timestamp-order-invalid")
                            category = category or "BLOCKED_STALE_OR_DRIFT"
                        if not first_raw["evidence_digests"]:
                            reasons.append("missing-first-attempt-evidence")
                            category = category or "BLOCKED_INCOMPLETE_EVIDENCE"
                        else:
                            fev_problems = verify_evidence_items(
                                first_raw["evidence_digests"],
                                cid,
                                repo,
                                fprod,
                                manifest,
                                evidence_contents,
                                used_evidence,
                            )
                            if fev_problems:
                                reasons.extend("first-attempt-" + p for p in fev_problems)
                                category = category or (
                                    "BLOCKED_UNTRUSTED_PRODUCER"
                                    if any(p.startswith("untrusted-evidence-source-uri:") for p in fev_problems)
                                    else "BLOCKED_INCOMPLETE_EVIDENCE"
                                )
                            elif (
                                same_lineage
                                and fobs_dt < obs_dt <= collected_dt
                                and first_raw["status"] == "INFRA_FAIL"
                                and PRE_APK_INFRA_ROLE in first_raw["evidence_digests"]
                            ):
                                infra_sha = first_raw["evidence_digests"][PRE_APK_INFRA_ROLE]
                                ok_infra, _first_guest, infra_err = parse_and_verify_pre_apk_infra_evidence(
                                    evidence_contents[infra_sha],
                                    infra_sha,
                                    cand_sha,
                                    cid,
                                    repo,
                                    first_raw,
                                    manifest,
                                    evidence_contents,
                                    used_evidence,
                                )
                                if ok_infra:
                                    first_receipt_verified_infra = True
                                else:
                                    reasons.append(f"invalid-pre-apk-infra-evidence:{infra_err}")
                                    category = category or "BLOCKED_INCOMPLETE_EVIDENCE"

            if obs["first_attempt_status"] == "PRODUCT_FAIL" and effective_status == "PASS":
                effective_status = "FLAKY"
                reasons.append("product-failure-retried-to-pass")
                category = category or "BLOCKED_FLAKY"
            elif not (spec["allow_infra_retry"] and obs["first_attempt_status"] == "INFRA_FAIL" and first_receipt_verified_infra):
                reasons.append("unverified-or-unauthorized-retry")
                category = category or "BLOCKED_INCOMPLETE_EVIDENCE"

        if effective_status != "PASS":
            reasons.append(f"non-passing-status:{effective_status}")
            if effective_status == "FLAKY":
                category = category or "BLOCKED_FLAKY"
            elif effective_status in ("SKIPPED", "NOT_RUN", "NOT_REQUIRED", "IN_PROGRESS", "UNKNOWN"):
                category = category or "BLOCKED_INCOMPLETE_EVIDENCE"
            else:
                category = category or "BLOCKED_FAILED"

        run_key = (prod["workflow_id"], prod["run_id"])
        run_attempts_by_run.setdefault(run_key, []).append(
            (cid, ra, prod["workflow_sha"], obs["attempts"], first_receipt_verified_infra, spec["allow_infra_retry"])
        )

        verdict_code = "PASS" if (not reasons and effective_status == "PASS") else (category or "BLOCKED_FAILED")
        if verdict_code != "PASS":
            blocking_categories.add(verdict_code)
        per_check[cid] = {
            "check_name": cname,
            "status": effective_status,
            "verdict": verdict_code,
            "workflow_id": prod["workflow_id"],
            "workflow_sha": prod["workflow_sha"],
            "run_id": prod["run_id"],
            "run_attempt": ra,
            "job_id": prod["job_id"],
            "attempts": obs["attempts"],
            "first_attempt_status": obs["first_attempt_status"],
            "first_attempt_receipt_sha256": first_sha,
            "receipt_sha256": rdigest,
            "reasons": sorted(set(reasons)),
        }

    # 6. Cross-attempt mixing check within the same (workflow_id, run_id).
    for run_key, entries in run_attempts_by_run.items():
        attempts_set = {e[1] for e in entries}
        wf_shas = {e[2] for e in entries}
        if len(wf_shas) > 1:
            for e in entries:
                cid = e[0]
                if per_check[cid]["verdict"] == "PASS":
                    per_check[cid]["verdict"] = "BLOCKED_CROSS_ATTEMPT_MIX"
                per_check[cid]["reasons"] = sorted(set(per_check[cid]["reasons"] + ["inconsistent-workflow-sha-in-run"]))
                blocking_categories.add("BLOCKED_CROSS_ATTEMPT_MIX")
        elif len(attempts_set) > 1:
            min_attempt = min(attempts_set)
            for cid, ra, _wfsha, att_cnt, first_verified, allow_infra in entries:
                if ra > min_attempt and not (allow_infra and att_cnt == 2 and first_verified):
                    if per_check[cid]["verdict"] == "PASS":
                        per_check[cid]["verdict"] = "BLOCKED_CROSS_ATTEMPT_MIX"
                    per_check[cid]["reasons"] = sorted(set(per_check[cid]["reasons"] + ["unauthorized-cross-attempt-mix"]))
                    blocking_categories.add("BLOCKED_CROSS_ATTEMPT_MIX")

    if global_reasons:
        blocking_categories.add("BLOCKED_CONFLICT")

    if set(raw_entries) != used_receipts:
        global_reasons.append("extra-unreferenced-receipts")
        blocking_categories.add("BLOCKED_INCOMPLETE_EVIDENCE")
    if set(evidence_contents) != used_evidence or set(manifest) != used_evidence:
        global_reasons.append("extra-unreferenced-evidence")
        blocking_categories.add("BLOCKED_INCOMPLETE_EVIDENCE")

    ready = (
        not global_reasons
        and not blocking_categories
        and all(item["verdict"] == "PASS" for item in per_check.values())
    )
    overall = "SHADOW_READY" if ready else sorted(blocking_categories)[0]

    payload = {
        "version": 1,
        "gate_name": "CI / Required Verdict",
        "shadow_only": True,
        "merge_authorized": False,
        "replace_existing_checks": False,
        "online_server_fetch": "NOT_RUN",
        "uri_check_scope": "offline-logical-locator-only",
        "candidate": cand,
        "policy_sha256": policy_pin,
        "snapshot_sha256": snapshot_pin,
        "verdict": overall,
        "evidence_complete_and_green": ready,
        "blocking_categories": sorted(blocking_categories),
        "global_reasons": sorted(set(global_reasons)),
        "checks": per_check,
    }
    payload["verdict_digest"] = v.sha(payload)
    return payload


def compare_with_legacy_checks(verdict_output, legacy_checks):
    """Stage-2 parallel shadow comparator against legacy branch-protection required checks."""
    v.index(legacy_checks)
    v.check(bool(legacy_checks), "empty-legacy-checks")
    legacy_blocking = []
    for name, conclusion in sorted(legacy_checks.items()):
        check_name_token(name)
        v.check(conclusion in LEGACY_GREEN | LEGACY_BLOCKING, "invalid-legacy-conclusion")
        if conclusion not in LEGACY_GREEN:
            legacy_blocking.append(f"{name}:{conclusion}")

    legacy_green = not legacy_blocking
    verdict_green = bool(verdict_output.get("evidence_complete_and_green"))

    if legacy_green and verdict_green:
        comparison = "CONCORDANT_PASS"
    elif (not legacy_green) and (not verdict_green):
        comparison = "CONCORDANT_BLOCK"
    elif legacy_green and (not verdict_green):
        comparison = "VERDICT_STRICTER_THAN_LEGACY"
    else:
        comparison = "VERDICT_MISSED_LEGACY_FAILURE"

    return {
        "shadow_only": True,
        "merge_authorized": False,
        "replace_existing_checks": False,
        "comparison": comparison,
        "cutover_blocker": comparison == "VERDICT_MISSED_LEGACY_FAILURE",
        "legacy_green": legacy_green,
        "verdict_green": verdict_green,
        "legacy_blocking": legacy_blocking,
        "verdict": verdict_output.get("verdict"),
    }


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__)
    for name in ("policy", "snapshot", "receipts"):
        p.add_argument("--" + name, type=Path, required=True)
    for name in ("policy", "snapshot"):
        p.add_argument("--" + name + "-sha256", required=True)
    p.add_argument("--now-utc", required=True)
    p.add_argument("--legacy-checks", type=Path)
    a = p.parse_args(argv)
    try:
        out = evaluate_required_verdict(
            v.read(a.policy),
            v.read(a.snapshot),
            v.read(a.receipts),
            a.policy_sha256,
            a.snapshot_sha256,
            a.now_utc,
        )
        if a.legacy_checks is not None:
            cmp_out = compare_with_legacy_checks(out, v.read(a.legacy_checks))
            out["parallel_comparison"] = cmp_out
            if cmp_out["cutover_blocker"]:
                out["evidence_complete_and_green"] = False
    except (ValueError, OSError, TypeError, RecursionError) as exc:
        reason = str(exc) if isinstance(exc, v.Invalid) else "invalid-input"
        out = {
            "version": 1,
            "gate_name": "CI / Required Verdict",
            "shadow_only": True,
            "merge_authorized": False,
            "replace_existing_checks": False,
            "verdict": "BLOCKED_INCOMPLETE_EVIDENCE",
            "evidence_complete_and_green": False,
            "reason": reason,
        }
    print(json.dumps(out, sort_keys=True, separators=(",", ":")))
    return 0 if out["evidence_complete_and_green"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
