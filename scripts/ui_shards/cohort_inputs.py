"""Phase 2 shadow input inventory. This is NOT a witness issuer or a verdict.

Two distinct identity domains: one producer artifact, many fresh consumer executions.
The read-only probe compares the pinned archive's metadata and exact bytes, not its
producer's authority or installation. The offline ledger checks relations only.
Neither function is connected to R7 or any workflow.
"""
import re
from datetime import datetime, timezone
from pathlib import Path
import sys

ROOT = Path(__file__).resolve().parents[2]
for directory in (ROOT / "scripts", ROOT / "scripts/ci_required_verdict"):
    if str(directory) not in sys.path:
        sys.path.insert(0, str(directory))

import server_collect as sc
import evidence_adapters as ea
from ui_shards.plan import ABI, API, DEVICE_ID, MONOLITHIC_LANE_ID, PROFILE, TOPOLOGIES
from ui_shards.shadow_compare import MIN_REAL_ACCEPTANCE_ROUNDS

REPO = "cyq114514/Re-BiliTerminal"
ARTIFACT = "Re-BiliTerminal-debug"
# Kept separate: the pair workflow variant used by the legacy player matrix cannot
# be relabelled as the standard Debug pair. Scope of this module is standard only.
FIELDS = frozenset(("run", "attempt", "job", "workflow", "repository_id", "head_repository_id",
                    "artifact_id", "sha", "tree", "base_sha", "head_sha", "recipe_sha256",
                    "archive_sha256", "app_sha256", "test_sha256"))
INTS = ("run", "attempt", "job", "workflow", "repository_id", "head_repository_id", "artifact_id")
DIGESTS = ("recipe_sha256", "archive_sha256", "app_sha256", "test_sha256")
TERMINALS = {"PASS", "PRODUCT_FAIL", "INFRA_FAIL", "FIXTURE_FAIL", "TIMEOUT", "FLAKY",
             "NOT_RUN", "NOT_REQUIRED", "CANCELLED", "UNKNOWN"}


class Invalid(ValueError):
    pass


def need(condition, reason):
    if not condition:
        raise Invalid(reason)


def positive(value):
    return type(value) is int and value > 0


def hexstr(value, length):
    return (type(value) is str and re.fullmatch("[0-9a-f]{%d}" % length, value) is not None
            and value != "0" * length)


def instant(value):
    need(type(value) is str, "invalid-time")
    try:
        dt = datetime.strptime(value, "%Y-%m-%dT%H:%M:%SZ").replace(tzinfo=timezone.utc)
        need(dt.strftime("%Y-%m-%dT%H:%M:%SZ") == value, "invalid-time")
        return dt
    except (ValueError, OverflowError):
        raise Invalid("invalid-time") from None


def check_pin(pin):
    need(type(pin) is dict and set(pin) == FIELDS, "invalid-frozen-build")
    need(all(positive(pin[k]) for k in INTS) and pin["attempt"] in (1, 2), "invalid-frozen-id")
    need(pin["repository_id"] == pin["head_repository_id"], "invalid-same-repository-pin")
    need(all(hexstr(pin[k], 40) for k in ("sha", "tree", "head_sha", "base_sha")), "invalid-candidate")
    need(len({pin["sha"], pin["base_sha"], pin["head_sha"]}) == 3, "invalid-merge-parents")
    need(all(hexstr(pin[k], 64) for k in DIGESTS) and
         len({pin["archive_sha256"], pin["app_sha256"], pin["test_sha256"]}) == 3, "invalid-frozen-digest")


def observe_archive(pin, client, *, now):
    """One GET-only diagnostic against an out-of-band frozen producer manifest.

    Public archive subject verifies merge/tree, run/attempt and both APK byte
    digests. The upload log corroborates job mapping. Recipe, workflow provenance, and
    execution authentication need an independent source.
    No token input, dispatch, CLI, or caller-selectable repository/URL here.
    """
    check_pin(pin)
    now = instant(now)
    base = f"/repos/{REPO}"
    obj = client.get_json(f"{base}/git/commits/{pin['sha']}")
    need(type(obj) is dict and obj.get("sha") == pin["sha"] and type(obj.get("tree")) is dict
         and obj["tree"].get("sha") == pin["tree"] and type(obj.get("parents")) is list
         and len(obj["parents"]) == 2 and all(type(parent) is dict for parent in obj["parents"])
         and [parent.get("sha") for parent in obj["parents"]] == [pin["base_sha"], pin["head_sha"]],
         "tested-merge-mismatch")
    service_run = client.get_json(f"{base}/actions/runs/{pin['run']}/attempts/{pin['attempt']}")
    need(type(service_run) is dict and all(type(service_run.get(k)) is int and
         service_run[k] == pin[p] for k, p in (("id", "run"), ("run_attempt", "attempt"),
         ("workflow_id", "workflow"))) and service_run.get("head_sha") == pin["head_sha"],
         "producer-run-mismatch")
    need(service_run.get("event") == "pull_request" and service_run.get("path") == ".github/workflows/ci.yml"
         and positive(service_run.get("run_number")) and type(service_run.get("name")) is str
         and bool(service_run["name"].strip()) and type(service_run.get("head_branch")) is str
         and bool(service_run["head_branch"].strip()), "producer-workflow-mismatch")
    for field, idfield in (("repository", "repository_id"), ("head_repository", "head_repository_id")):
        repo = service_run.get(field)
        need(type(repo) is dict and type(repo.get("id")) is int and repo["id"] == pin[idfield]
             and repo.get("full_name") == REPO, "producer-repository-mismatch")
    job = client.get_json(f"{base}/actions/jobs/{pin['job']}")
    need(type(job) is dict and all(type(job.get(k)) is int and job[k] == pin[p] for k, p in
         (("id", "job"), ("run_id", "run"), ("run_attempt", "attempt"))) and
         job.get("head_sha") == pin["head_sha"] and job.get("status") == "completed" and
         job.get("conclusion") == "success" and job.get("name") == "编译自检（Debug）" and
         job.get("workflow_name") == service_run["name"], "producer-job-mismatch")
    need(instant(service_run.get("created_at")) <= instant(job.get("started_at"))
         <= instant(job.get("completed_at")) <= now, "producer-job-time-mismatch")
    meta = client.get_json(f"{base}/actions/artifacts/{pin['artifact_id']}")
    need(type(meta) is dict and type(meta.get("id")) is int and meta["id"] == pin["artifact_id"]
         and meta.get("name") == ARTIFACT and meta.get("digest") == "sha256:" + pin["archive_sha256"],
         "producer-artifact-mismatch")
    wr = meta.get("workflow_run")
    need(type(wr) is dict and all(type(wr.get(k)) is int and wr[k] == pin[p] for k, p in
         (("id", "run"), ("repository_id", "repository_id"), ("head_repository_id", "head_repository_id")))
         and wr.get("head_sha") == pin["head_sha"], "artifact-producer-mismatch")
    need(meta.get("expired") is False and instant(meta.get("created_at")) <= instant(meta.get("updated_at"))
         <= now < instant(meta.get("expires_at")), "artifact-expired-or-outside-window")
    size = meta.get("size_in_bytes")
    need(positive(size) and size <= sc.MAX_ARTIFACT_SIZE, "bad-archive-size")
    cfg = {"adapter": "debug_pair", "artifact_name": ARTIFACT, "role": "apk_pair",
           "upload_step": "上传 Debug 包与 UI 测试 APK"}
    # Use the already maintained step-window and upload-log contracts, not name-only attribution.
    sc._verify_artifact_meta(meta, cfg, job, service_run, pin["head_sha"], REPO, now)
    log = client.download_job_log_raw(f"{base}/actions/jobs/{pin['job']}/logs")
    ea.verify_upload_log(log, meta, ARTIFACT, job, cfg["upload_step"])
    raw = client.download_artifact_raw(f"{base}/actions/artifacts/{pin['artifact_id']}/zip",
                                       size, pin["archive_sha256"])
    entries = ea.parse_zip_archive(raw, size, pin["archive_sha256"])
    result = ea.run_adapter(cfg, entries,
                            {"candidate": {"merge": pin["sha"], "tree": pin["tree"]}, "run_id": pin["run"],
                             "run_attempt": pin["attempt"], "job_id": pin["job"], "run_number": service_run["run_number"],
                             "check_id": "build", "artifact_id": pin["artifact_id"], "artifact_name": ARTIFACT})
    hashes = result["summary"]["apk_sha256"]
    need(hashes["debug/app-debug.apk"] == pin["app_sha256"] and
         hashes["androidTest/debug/app-debug-androidTest.apk"] == pin["test_sha256"], "frozen-apk-mismatch")
    return {"archive_bytes_matched": True, "authority_verified": False, "real_android_verified": False}


def inspect_ledger(pin, reserved_runs, topology, rows, *, consumer_workflow_id, policy_sha256, now):
    """Offline *consistency* of a preregistered pilot. Zero authority, even when consistent.

    One consumer workflow run per registered round, first GitHub attempt only.
    `history` includes all in-job executions, starting with execution 1. A later
    passing retry never erases the first result or counts as an uninterrupted round.
    Disposable runner session receipts and server job IDs must both be unique;
    bare hostnames/PIDs can legitimately repeat on separate machines. Nothing here upgrades R7 host/boot provenance.
    """
    check_pin(pin)
    t = instant(now)
    need(type(reserved_runs) is list and len(reserved_runs) == MIN_REAL_ACCEPTANCE_ROUNDS
         and all(positive(r) for r in reserved_runs) and len(set(reserved_runs)) == len(reserved_runs)
         and pin["run"] not in reserved_runs, "invalid-round-reservation")
    need(type(topology) is str and topology in TOPOLOGIES, "invalid-topology")
    need(positive(consumer_workflow_id) and hexstr(policy_sha256, 64), "invalid-consumer-policy")
    lanes = {MONOLITHIC_LANE_ID, *TOPOLOGIES[topology]}
    need(type(rows) is list and len(rows) <= 2 * len(reserved_runs) * len(lanes), "invalid-inventory")
    covered, jobs, aids, boots = set(), {pin["job"]}, {pin["artifact_id"]}, set()
    raw_digests = {pin["archive_sha256"], pin["app_sha256"], pin["test_sha256"]}
    runner_sessions = set()
    clean = set()
    reasons, first_red = set(), []
    fields = {"run", "attempt", "job", "lane", "evidence_id", "raw_sha256", "expires_at",
              "build", "boot_id", "history", "workflow", "policy_sha256", "device_id", "profile", "api", "abi", "runner_session_sha256"}
    for item in rows:
        try:
            need(type(item) is dict and set(item) == fields, "bad-row")
            run, aid, job, lane = (item[k] for k in ("run", "evidence_id", "job", "lane"))
            need(positive(run) and run in reserved_runs and type(lane) is str and lane in lanes, "unreserved-lane")
            hist = item["history"]
            need(type(hist) is list and 1 <= len(hist) <= 2 and all(type(s) is str and s in TERMINALS for s in hist),
                 "missing-first-execution")
            if hist[0] != "PASS":
                first_red.append({"run": run, "lane": lane, "first": hist[0]})
            need(positive(item["workflow"]) and item["workflow"] == consumer_workflow_id
                 and item["policy_sha256"] == policy_sha256, "consumer-policy-mismatch")
            need(item["device_id"] == DEVICE_ID and item["profile"] == PROFILE
                 and type(item["api"]) is int and item["api"] == API
                 and item["abi"] == ABI, "round-device-mismatch")
            need(positive(item["attempt"]) and item["attempt"] == 1, "attempt-not-first")
            need((run, lane) not in covered, "duplicate-slot")
            covered.add((run, lane))
            need(positive(job) and job not in jobs and positive(aid) and aid not in aids, "replayed-job-or-evidence")
            jobs.add(job)
            aids.add(aid)
            session = item["runner_session_sha256"]
            need(hexstr(session, 64) and session not in runner_sessions, "runner-session-replayed")
            runner_sessions.add(session)
            boot = item["boot_id"]
            need(type(boot) is str and re.fullmatch(r"[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}", boot)
                 and boot != "00000000-0000-0000-0000-000000000000" and boot not in boots, "guest-identity")
            boots.add(boot)
            check_pin(item["build"])
            need(item["build"] == pin, "different-frozen-build")
            need(hexstr(item["raw_sha256"], 64) and t < instant(item["expires_at"]), "expired-or-missing-evidence")
            need(item["raw_sha256"] not in raw_digests, "reused-lane-archive-bytes")
            raw_digests.add(item["raw_sha256"])
            need(hist == ["PASS"], "not-uninterrupted-first-pass")
            clean.add((run, lane))
        except Invalid as exc:
            reasons.add(str(exc))
    expected = {(run, lane) for run in reserved_runs for lane in lanes}
    if covered != expected:
        reasons.add("incomplete-lanes")
    return {"scope": "offline-referential-consistency-only", "expected_lane_count": len(expected),
            "first_pass_rows": len(clean), "reported_first_nonpass": first_red,
            "issues": sorted(reasons), "inventory_consistent": not reasons and clean == expected,
            "real_rounds_verified": 0, "trusted_witness_verified": False, "real_android_verified": False,
            "ready_for_maintainer_review": False, "merge_authorized": False}
