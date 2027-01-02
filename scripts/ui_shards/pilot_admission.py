"""CI 2.1 ten-round pilot preregistration and read-only *census*.

No workflow runner, dispatch, installation, credentials or verdict. An external
pin is a consistency input, not an authenticated timestamp/approval. The current
R7 consumer protocol cannot consume one original producer across ten runs.
"""
import hashlib
from datetime import timedelta
from pathlib import Path

from ui_shards import cohort_inputs as c
from ui_shards.plan import build_shard_plan
import shadow as v

REPO = c.REPO
BASE = f"/repos/{REPO}"
WORKFLOW_PATH = ".github/workflows/ci21-ui-shard-pilot.yml"  # deliberately NOT installed
STANDARD_PATH = ".github/workflows/ci.yml"
WORKFLOW_NAME = "CI21 UI shard pilot (shadow only)"
LANES = (c.MONOLITHIC_LANE_ID, *c.TOPOLOGIES["3shard"])
LANE_COUNT = len(LANES) * c.MIN_REAL_ACCEPTANCE_ROUNDS
# These are true independently of caller-provided booleans / platform metadata.
BLOCKERS = (
    "trusted-main-controller-and-preregistration-authority-not-wired",
    "real-installer-and-host-provisioner-not-wired",
    "independent-guest-and-runner-session-observer-not-wired",
    "producer-recipe-toolchain-and-build-authority-not-proven",
    "cross-run-producer-consumer-verdict-protocol-not-wired",
)
RUN_STATES = {"queued", "requested", "waiting", "pending", "in_progress", "completed"}
JOB_STATES = {"queued", "waiting", "pending", "in_progress", "completed"}
TERMINALS = {"success", "failure", "cancelled", "timed_out", "skipped",
             "neutral", "action_required", "stale", "startup_failure"}
ROOT = Path(__file__).resolve().parents[2]

# Fixed diagnostics are safe to serialize; never forward arbitrary exception
# text from an injected fixture transport or caller object. Shared cohort
# validation has a fixed vocabulary too, but unknown future codes fail closed.
_FIXED_REASON_CODES = frozenset((
    'artifact-expired-or-outside-window',
    'artifact-producer-mismatch',
    'attempt-not-first',
    'bad-archive-size',
    'bad-controller',
    'bad-controller-pin',
    'bad-job-reservation',
    'bad-pilot-plan',
    'bad-pilot-schema',
    'bad-producer-pr',
    'bad-reservation',
    'bad-row',
    'bad-run-reservation',
    'bad-slot',
    'consumer-artifact-clock-mismatch',
    'consumer-artifact-metadata-mismatch',
    'consumer-artifact-run-mismatch',
    'consumer-policy-mismatch',
    'controller-identity-mismatch',
    'controller-main-changed-during-census',
    'controller-producer-source-tree-mismatch',
    'controller-tree-mismatch',
    'controller-workflow-blob-mismatch',
    'controller-workflow-not-registered',
    'different-frozen-build',
    'duplicate-or-malformed-platform-job',
    'duplicate-slot',
    'expired-or-missing-evidence',
    'foreign-run-or-nonfirst-attempt',
    'four-required-lanes',
    'frozen-apk-mismatch',
    'guest-identity',
    'incomplete-lanes',
    'invalid-candidate',
    'invalid-consumer-policy',
    'invalid-frozen-build',
    'invalid-frozen-digest',
    'invalid-frozen-id',
    'invalid-inventory',
    'invalid-merge-parents',
    'invalid-round-reservation',
    'invalid-same-repository-pin',
    'invalid-terminal-job-window',
    'invalid-time',
    'invalid-topology',
    'job-conclusion-invalid',
    'job-identity-or-runner-label-mismatch',
    'job-registration-clock-invalid',
    'job-replayed-or-unregistered',
    'job-status-invalid',
    'late-or-invalid-run-reservation',
    'late-slot-reservation',
    'ledger-job-not-exact-platform-success',
    'main-drift-or-malformed',
    'missing-first-execution',
    'missing-platform-runner',
    'missing-started-job',
    'nonconsecutive-workflow-runs',
    'nonterminal-job-has-completion',
    'not-uninterrupted-first-pass',
    'orphan-consumer-evidence',
    'pilot-window-expired-or-invalid',
    'plan-pin-mismatch',
    'platform-four-lane-mismatch',
    'producer-archive-not-observed',
    'producer-artifact-mismatch',
    'producer-artifact-run-changed',
    'producer-job-mismatch',
    'producer-job-time-mismatch',
    'producer-not-finished-before-plan',
    'producer-not-original-first-attempt',
    'producer-pr-parent-mismatch',
    'producer-pr-unbound',
    'producer-repository-mismatch',
    'producer-retention-or-preregistration-window-insufficient',
    'producer-run-changed',
    'producer-run-mismatch',
    'producer-workflow-blob-mismatch',
    'producer-workflow-mismatch',
    'r7-policy-or-source-mismatch',
    'replayed-job-or-evidence',
    'required-three-shards',
    'reservation-clock-invalid',
    'reservation-pin-mismatch',
    'reservation-plan-mismatch',
    'reused-lane-archive-bytes',
    'round-device-mismatch',
    'run-conclusion-invalid',
    'run-job-terminal-mismatch',
    'run-registration-clock-invalid',
    'run-replayed-or-unreserved',
    'run-status-invalid',
    'runner-session-replayed',
    'slot-replayed-or-out-of-order',
    'ten-reservations-required',
    'ten-slots-required',
    'tested-merge-mismatch',
    'unapproved-transport',
    'unbound-or-extra-platform-jobs',
    'unreserved-lane',
))
_UNAVAILABLE = "platform-or-evidence-unavailable"


def safe_reason(exc):
    # Exact type and plain string only; do not invoke an arbitrary __str__.
    if type(exc) is c.Invalid and len(exc.args) == 1:
        reason = exc.args[0]
        if type(reason) is str and reason in _FIXED_REASON_CODES:
            return reason
    return _UNAVAILABLE



def require(ok, reason):
    c.need(ok, reason)


def exact(x, fields, reason):
    require(type(x) is dict and set(x) == set(fields.split()), reason)


def integer(value):
    return type(value) is int and 1 <= value <= 2**53 - 1


def pin_ok(obj, digest, reason):
    require(c.hexstr(digest, 64), reason)
    try:
        require(v.sha(obj) == digest, reason)
    except (ValueError, TypeError, OverflowError, RecursionError):
        raise c.Invalid(reason) from None


def ids_match(value, expected):
    return integer(value) and value == expected


def candidate(plan):
    p = plan["producer"]
    return {"repository": REPO, "pr": plan["pr"], "base": p["base_sha"],
            "head": p["head_sha"], "merge": p["sha"], "tree": p["tree"],
            "parents": [p["base_sha"], p["head_sha"]]}


def validate_plan(plan, plan_sha256, *, now, repo_root=ROOT):
    exact(plan, "schema controller producer pr standard_workflow_blob policy_sha256 "
                "topology declared_at deadline slots", "bad-pilot-plan")
    pin_ok(plan, plan_sha256, "plan-pin-mismatch")
    require(type(plan["schema"]) is int and plan["schema"] == 1, "bad-pilot-schema")
    require(plan["topology"] == "3shard", "required-three-shards")
    require(integer(plan["pr"]), "bad-producer-pr")
    p, ctl = plan["producer"], plan["controller"]
    c.check_pin(p)
    require(all(integer(p[k]) for k in c.INTS) and p["attempt"] == 1, "producer-not-original-first-attempt")
    exact(ctl, "repository_id sha tree workflow_id workflow_blob", "bad-controller")
    require(ids_match(ctl["repository_id"], p["repository_id"]) and integer(ctl["workflow_id"])
            and ctl["workflow_id"] != p["workflow"], "controller-identity-mismatch")
    require(all(c.hexstr(ctl[k], 40) for k in ("sha", "tree", "workflow_blob"))
            and c.hexstr(plan["standard_workflow_blob"], 40), "bad-controller-pin")
    # These are separate commit identities. Only an exact identical source *tree*
    # is permitted; never rewrite the synthetic PR merge in the producer receipt.
    require(ctl["tree"] == p["tree"], "controller-producer-source-tree-mismatch")
    declared, end, observed = c.instant(plan["declared_at"]), c.instant(plan["deadline"]), c.instant(now)
    require(declared <= observed < end and end - declared <= timedelta(days=7), "pilot-window-expired-or-invalid")
    slots = plan["slots"]
    require(type(slots) is list and len(slots) == c.MIN_REAL_ACCEPTANCE_ROUNDS, "ten-slots-required")
    seen = set()
    for number, slot in enumerate(slots, 1):
        exact(slot, "number nonce", "bad-slot")
        require(ids_match(slot["number"], number) and c.hexstr(slot["nonce"], 64)
                and slot["nonce"] not in seen, "slot-replayed-or-out-of-order")
        seen.add(slot["nonce"])
    # Reuse R7 source/contract validation, including the full unsharded baseline.
    # Its hash references the existing R7 policy; it is not a new workflow policy.
    _, _, expected = build_shard_plan(candidate(plan), p["recipe_sha256"],
                                      topology="3shard", repo_root=repo_root, include_monolithic=True)
    require(c.hexstr(plan["policy_sha256"], 64) and plan["policy_sha256"] == expected,
            "r7-policy-or-source-mismatch")
    return declared, end, observed


def validate_reservations(plan, plan_sha256, reservation, reservation_sha256, *, now):
    exact(reservation, "schema plan_sha256 bound_at slots", "bad-reservation")
    pin_ok(reservation, reservation_sha256, "reservation-pin-mismatch")
    require(type(reservation["schema"]) is int and reservation["schema"] == 1
            and reservation["plan_sha256"] == plan_sha256, "reservation-plan-mismatch")
    bound, declared, observed = c.instant(reservation["bound_at"]), c.instant(plan["declared_at"]), c.instant(now)
    require(declared < bound <= observed, "reservation-clock-invalid")
    items = reservation["slots"]
    require(type(items) is list and len(items) == c.MIN_REAL_ACCEPTANCE_ROUNDS, "ten-reservations-required")
    runs, jobs = {plan["producer"]["run"]}, {plan["producer"]["job"]}
    for planned, item in zip(plan["slots"], items):
        exact(item, "number nonce run registered_at jobs", "bad-run-reservation")
        require(ids_match(item["number"], planned["number"]) and item["nonce"] == planned["nonce"]
                and integer(item["run"]) and item["run"] not in runs, "run-replayed-or-unreserved")
        runs.add(item["run"])
        reg = c.instant(item["registered_at"])
        require(declared < reg <= bound, "run-registration-clock-invalid")
        require(type(item["jobs"]) is dict and set(item["jobs"]) == set(LANES), "four-required-lanes")
        for binding in item["jobs"].values():
            exact(binding, "job registered_at", "bad-job-reservation")
            require(integer(binding["job"]) and binding["job"] not in jobs
                    and reg <= c.instant(binding["registered_at"]) <= bound, "job-replayed-or-unregistered")
            jobs.add(binding["job"])
    return bound


def run_title(plan_sha256, number, nonce):
    # Future fixed run-name, never treated as authority or a caller-selectable path.
    return f"CI21-PILOT {plan_sha256} {number:02d} {nonce}"


def artifact_name(nonce, lane):
    return f"ci21-pilot-{nonce}-{lane}-attempt1"


def git_blob(client, path, ref):
    raw = c.sc._fetch_trusted_file(client, REPO, path, ref, {})
    return hashlib.sha1(b"blob %d\0" % len(raw) + raw).hexdigest()


def branch(client, plan):
    obj = client.get_json(f"{BASE}/branches/main")
    require(type(obj) is dict and obj.get("name") == "main" and type(obj.get("commit")) is dict
            and obj["commit"].get("sha") == plan["controller"]["sha"]
            and type(obj.get("protected")) is bool, "main-drift-or-malformed")
    return obj["protected"]


def verify_controller(client, plan):
    protected = branch(client, plan)
    ctl = plan["controller"]
    data = client.get_json(f"{BASE}/git/commits/{ctl['sha']}")
    require(type(data) is dict and data.get("sha") == ctl["sha"] and type(data.get("tree")) is dict
            and data["tree"].get("sha") == ctl["tree"], "controller-tree-mismatch")
    workflow = client.get_json(f"{BASE}/actions/workflows/{ctl['workflow_id']}")
    require(type(workflow) is dict and ids_match(workflow.get("id"), ctl["workflow_id"])
            and workflow.get("path") == WORKFLOW_PATH and workflow.get("name") == WORKFLOW_NAME
            and workflow.get("state") == "active", "controller-workflow-not-registered")
    require(git_blob(client, WORKFLOW_PATH, ctl["sha"]) == ctl["workflow_blob"], "controller-workflow-blob-mismatch")
    require(git_blob(client, STANDARD_PATH, ctl["sha"]) == plan["standard_workflow_blob"]
            and git_blob(client, STANDARD_PATH, plan["producer"]["sha"]) == plan["standard_workflow_blob"],
            "producer-workflow-blob-mismatch")
    return protected


def verify_archive(client, plan, now, declared, end):
    p = plan["producer"]
    observation = c.observe_archive(p, client, now=now)
    require(observation["archive_bytes_matched"] is True and observation["authority_verified"] is False,
            "producer-archive-not-observed")
    # Bind the PR number as well. A stale webhook parent is not silently rewritten.
    run = client.get_json(f"{BASE}/actions/runs/{p['run']}/attempts/1")
    require(type(run) is dict and ids_match(run.get("id"), p["run"])
            and ids_match(run.get("run_attempt"), 1) and ids_match(run.get("workflow_id"), p["workflow"])
            and run.get("head_sha") == p["head_sha"] and run.get("event") == "pull_request"
            and run.get("path") == STANDARD_PATH and same_repo(run, "repository", p["repository_id"])
            and same_repo(run, "head_repository", p["head_repository_id"]), "producer-run-changed")
    prs = run.get("pull_requests")
    require(type(prs) is list and len(prs) == 1 and type(prs[0]) is dict
            and ids_match(prs[0].get("number"), plan["pr"]), "producer-pr-unbound")
    for key, sha_key, id_key in (("head", "head_sha", "head_repository_id"), ("base", "base_sha", "repository_id")):
        obj = prs[0].get(key)
        require(type(obj) is dict and obj.get("sha") == p[sha_key] and type(obj.get("repo")) is dict
                and ids_match(obj["repo"].get("id"), p[id_key]), "producer-pr-parent-mismatch")
    job = client.get_json(f"{BASE}/actions/jobs/{p['job']}")
    require(type(job) is dict and ids_match(job.get("id"), p["job"])
            and ids_match(job.get("run_id"), p["run"]) and ids_match(job.get("run_attempt"), 1)
            and job.get("status") == "completed" and job.get("conclusion") == "success"
            and job.get("head_sha") == p["head_sha"] and job.get("name") == "编译自检（Debug）"
            and c.instant(job.get("completed_at")) < declared, "producer-not-finished-before-plan")
    meta = client.get_json(f"{BASE}/actions/artifacts/{p['artifact_id']}")
    require(type(meta) is dict and ids_match(meta.get("id"), p["artifact_id"])
            and meta.get("name") == c.ARTIFACT and meta.get("digest") == "sha256:" + p["archive_sha256"]
            and meta.get("expired") is False
            and c.instant(meta.get("updated_at")) < declared < end < c.instant(meta.get("expires_at")),
            "producer-retention-or-preregistration-window-insufficient")
    linked = meta.get("workflow_run")
    require(type(linked) is dict and ids_match(linked.get("id"), p["run"])
            and ids_match(linked.get("repository_id"), p["repository_id"])
            and ids_match(linked.get("head_repository_id"), p["head_repository_id"])
            and linked.get("head_sha") == p["head_sha"], "producer-artifact-run-changed")


def same_repo(run, key, repo_id):
    record = run.get(key)
    return (type(record) is dict and ids_match(record.get("id"), repo_id)
            and record.get("full_name") == REPO)


def state(obj, allowed, label):
    status, conclusion = obj.get("status"), obj.get("conclusion")
    require(type(status) is str and status in allowed, f"{label}-status-invalid")
    require((status == "completed" and type(conclusion) is str and conclusion in TERMINALS)
            or (status != "completed" and conclusion is None), f"{label}-conclusion-invalid")
    return status, conclusion


def verify_run(client, plan, plan_sha, item, bound, now, declared, end, previous_number):
    ctl, run_id = plan["controller"], item["run"]
    data = client.get_json(f"{BASE}/actions/runs/{run_id}")
    require(type(data) is dict and ids_match(data.get("id"), run_id)
            and ids_match(data.get("run_attempt"), 1) and ids_match(data.get("workflow_id"), ctl["workflow_id"])
            and data.get("event") == "workflow_dispatch" and data.get("head_branch") == "main"
            and data.get("head_sha") == ctl["sha"] and data.get("path") == WORKFLOW_PATH
            and data.get("name") == WORKFLOW_NAME
            and data.get("display_title") == run_title(plan_sha, item["number"], item["nonce"])
            and same_repo(data, "repository", ctl["repository_id"]) and same_repo(data, "head_repository", ctl["repository_id"]),
            "foreign-run-or-nonfirst-attempt")
    number = data.get("run_number")
    require(integer(number) and (previous_number is None or number == previous_number + 1),
            "nonconsecutive-workflow-runs")
    created, registered, updated = c.instant(data.get("created_at")), c.instant(item["registered_at"]), c.instant(data.get("updated_at"))
    require(declared < created <= registered <= bound <= now < end and created <= updated <= now,
            "late-or-invalid-run-reservation")
    run_state, run_result = state(data, RUN_STATES, "run")
    page = client.get_json(f"{BASE}/actions/runs/{run_id}/attempts/1/jobs?per_page=100")
    require(type(page) is dict and ids_match(page.get("total_count"), len(LANES))
            and type(page.get("jobs")) is list and len(page["jobs"]) == len(LANES),
            "unbound-or-extra-platform-jobs")
    by_name = {}
    for job in page["jobs"]:
        require(type(job) is dict and type(job.get("name")) is str and job["name"] not in by_name,
                "duplicate-or-malformed-platform-job")
        by_name[job["name"]] = job
    require(set(by_name) == {"Pilot / " + lane for lane in LANES}, "platform-four-lane-mismatch")
    jobs = []
    for lane in LANES:
        j, res = by_name["Pilot / " + lane], item["jobs"][lane]
        require(ids_match(j.get("id"), res["job"]) and ids_match(j.get("run_id"), run_id)
                and ids_match(j.get("run_attempt"), 1) and j.get("head_sha") == ctl["sha"]
                and j.get("head_branch") == "main" and j.get("workflow_name") == WORKFLOW_NAME
                and j.get("labels") == ["ubuntu-latest"], "job-identity-or-runner-label-mismatch")
        status, conclusion = state(j, JOB_STATES, "job")
        jreg = c.instant(res["registered_at"])
        require(created <= registered <= jreg <= bound, "job-registration-clock-invalid")
        started, finished = j.get("started_at"), j.get("completed_at")
        # All reservations sealed before any actual job start. Equal-second
        # timestamps cannot establish this ordering. This is a consistency check,
        # not authentication of the caller-provided registration clock.
        if started is not None:
            st = c.instant(started)
            require(bound < st <= now, "late-slot-reservation")
            require(integer(j.get("runner_id")) and type(j.get("runner_name")) is str
                    and 0 < len(j["runner_name"].strip()) <= 256, "missing-platform-runner")
        else:
            require(status in ("queued", "waiting", "pending") and finished is None, "missing-started-job")
        if status == "completed":
            require(started is not None and c.instant(started) <= c.instant(finished) <= now,
                    "invalid-terminal-job-window")
        else:
            require(finished is None, "nonterminal-job-has-completion")
        jobs.append({"lane": lane, "job": res["job"], "status": status, "conclusion": conclusion,
                     "started_at": started, "completed_at": finished})
    require(run_state != "completed" or all(j["status"] == "completed" for j in jobs), "run-job-terminal-mismatch")
    return {"round": item["number"], "run": run_id, "run_number": number, "status": run_state,
            "conclusion": run_result, "jobs": jobs}


def verify_consumer_metadata(client, plan, reservation, slots, rows, now):
    runs = [x["run"] for x in reservation["slots"]]
    ledger = c.inspect_ledger(plan["producer"], runs, "3shard", rows,
                              consumer_workflow_id=plan["controller"]["workflow_id"],
                              policy_sha256=plan["policy_sha256"], now=now)
    # The shared offline checker also reports reason strings. Do not publish
    # anything outside its reviewed fixed vocabulary, even if a non-JSON local
    # fixture object raised a crafted Invalid during a comparison.
    require(type(ledger["issues"]) is list and all(type(reason) is str and reason in _FIXED_REASON_CODES
            for reason in ledger["issues"]), _UNAVAILABLE)
    result = {"offline_ledger": ledger, "consumer_artifact_metadata_matches": 0}
    if not ledger["inventory_consistent"]:
        return result
    by_run = {x["run"]: x for x in reservation["slots"]}
    platform = {(x["run"], j["lane"]): j for x in slots for j in x["jobs"]}
    ctl = plan["controller"]
    for row in rows:
        run = row["run"]
        j = platform[(run, row["lane"])]
        require(j["job"] == row["job"] and j["status"] == "completed" and j["conclusion"] == "success",
                "ledger-job-not-exact-platform-success")
        meta = client.get_json(f"{BASE}/actions/artifacts/{row['evidence_id']}")
        require(type(meta) is dict and ids_match(meta.get("id"), row["evidence_id"])
                and meta.get("name") == artifact_name(by_run[run]["nonce"], row["lane"])
                and meta.get("digest") == "sha256:" + row["raw_sha256"] and meta.get("expired") is False
                and meta.get("expires_at") == row["expires_at"] and integer(meta.get("size_in_bytes"))
                and meta["size_in_bytes"] <= c.sc.MAX_ARTIFACT_SIZE, "consumer-artifact-metadata-mismatch")
        linked = meta.get("workflow_run")
        require(type(linked) is dict and ids_match(linked.get("id"), run)
                and ids_match(linked.get("repository_id"), ctl["repository_id"])
                and ids_match(linked.get("head_repository_id"), ctl["repository_id"])
                and linked.get("head_sha") == ctl["sha"], "consumer-artifact-run-mismatch")
        require(c.instant(j["started_at"]) <= c.instant(meta.get("created_at"))
                <= c.instant(meta.get("updated_at")) <= c.instant(j["completed_at"])
                <= c.instant(now) < c.instant(row["expires_at"]), "consumer-artifact-clock-mismatch")
        result["consumer_artifact_metadata_matches"] += 1
    # Metadata/window/name is not job upload proof or the raw guest receipt.
    return result


def inspect(plan, plan_sha256, client, *, now, reservation=None, reservation_sha256=None, rows=None, repo_root=ROOT):
    """Bounded GET-only census. Positive relationships are diagnostic, never permission."""
    report = {"scope": "shadow-pilot-admission-census-only", "shadow_only": True,
              "dispatch_authorized": False, "device_execution_authorized": False,
              "merge_authorized": False, "replace_existing_gate": False, "release_authorized": False,
              "trusted_observer_verified": False, "real_android_verified": False, "real_rounds_verified": 0,
              "ready_for_maintainer_review": False, "installer_verified": False, "provisioner_verified": False,
              "plan_structure_matches": False, "controller_metadata_matched": False,
              "producer_archive_bytes_matched": False, "reservation_structure_matches": False,
              "platform_census_complete": False, "consumer_artifact_metadata_matches": 0,
              "consumer_raw_evidence_verified": False, "offline_ledger": None, "slots": [],
              "blocking_reasons": list(BLOCKERS)}
    try:
        require(type(client) is c.sc.ReadOnlyGitHubClient, "unapproved-transport")
        declared, end, observed = validate_plan(plan, plan_sha256, now=now, repo_root=repo_root)
        report["plan_structure_matches"] = True
        if reservation is None:
            require(reservation_sha256 is None and rows is None, "orphan-consumer-evidence")
            bound = None
        else:
            bound = validate_reservations(plan, plan_sha256, reservation, reservation_sha256, now=now)
            report["reservation_structure_matches"] = True
        # Verify immutable producer bytes before any future controller census.
        verify_archive(client, plan, now, declared, end)
        report["producer_archive_bytes_matched"] = True
        protected = verify_controller(client, plan)
        if not protected:
            report["blocking_reasons"].append("controller-main-not-protected")
        report["controller_metadata_matched"] = True
        if bound is None:
            report["blocking_reasons"].append("missing-preregistered-consumers")
            return report
        previous = None
        for item in reservation["slots"]:
            slot = verify_run(client, plan, plan_sha256, item, bound, observed, declared, end, previous)
            report["slots"].append(slot)
            previous = slot["run_number"]
        if rows is None:
            report["blocking_reasons"].append("missing-consumer-ledger")
        else:
            report.update(verify_consumer_metadata(client, plan, reservation, report["slots"], rows, now))
            if not report["offline_ledger"]["inventory_consistent"]:
                report["blocking_reasons"].append("consumer-identity-or-first-pass-ledger-incomplete")
        if any(x["conclusion"] != "success" or any(j["conclusion"] != "success" for j in x["jobs"])
               for x in report["slots"]):
            report["blocking_reasons"].append("platform-first-attempt-not-all-success")
        require(branch(client, plan) == protected, "controller-main-changed-during-census")
        report["platform_census_complete"] = True
    except Exception as exc:
        # API/client errors and injected fixture exceptions share one safe
        # public boundary. Keep fixed validation codes, never arbitrary text.
        report["blocking_reasons"].append(safe_reason(exc))
    return report
