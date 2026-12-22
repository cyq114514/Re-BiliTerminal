"""Advisory pre-merge test-evidence check. Never changes GitHub or local files."""
import argparse
import hashlib
import io
import json
import re
import subprocess
import sys
import zipfile
from pathlib import Path

REPO = "cyq114514/Re-BiliTerminal"
LIMIT = 1 << 20
SHA = re.compile(r"[0-9a-f]{40}")
WORKFLOW = re.compile(r"\.github/workflows/[A-Za-z0-9_.-]+\.ya?ml")
ADVISORY = ".github/workflows/ci-scope-advisory.yml"


class Verdict(Exception):
    def __init__(self, state, reason):
        self.state, self.reason = state, reason


def require(condition, reason, state="UNVERIFIABLE"):
    if not condition:
        raise Verdict(state, reason)


def unique_pairs(pairs):
    result = {}
    for k, v in pairs:
        require(k not in result, "duplicate JSON key")
        result[k] = v
    return result


def decode(data):
    return json.loads(data, object_pairs_hook=unique_pairs)


def read_file(path):
    with Path(path).open("rb") as f:
        data = f.read(LIMIT + 1)
    require(len(data) <= LIMIT, "local input exceeds 1 MiB")
    return data


def gh(path):
    # Fixed repository and hostname; no shell, no token lookup, no gh stderr in reports.
    p = subprocess.run(["gh", "api", "--hostname", "github.com", "--method", "GET",
                        f"repos/{REPO}/{path}"], capture_output=True, timeout=25)
    require(not p.returncode, "GitHub GET failed: " + path.split("?")[0])
    return decode(p.stdout)


def number(value):
    return type(value) is int and value > 0


def nonempty_strings(items):
    return (type(items) is list and bool(items) and
            all(type(x) is str and x.strip() for x in items) and len(set(items)) == len(items))


def current(api, number_):
    p = api(f"pulls/{number_}")
    require(p["number"] == number_ and p["base"]["repo"]["full_name"] == REPO and
            p["base"]["ref"] == "main", "unexpected PR target")
    require(p["state"] == "open" and p["draft"] is False, "PR is closed or draft", "NOT_READY")
    require(p["mergeable"] is not None, "GitHub has not calculated mergeability")
    require(p["mergeable"] is True, "PR conflicts", "NOT_READY")
    base = api("git/ref/heads/main")["object"]["sha"]
    head, merge = p["head"]["sha"], p["merge_commit_sha"]
    require(all(type(x) is str and SHA.fullmatch(x) for x in (base, head, merge)), "missing Git SHA")
    c = api("git/commits/" + merge)
    require(c["sha"] == merge and SHA.fullmatch(c["tree"]["sha"]), "missing candidate tree")
    require(p["base"]["sha"] == base and [x["sha"] for x in c["parents"]] == [base, head],
            "candidate is not latest main + actual PR head", "STALE")
    return dict(repo=REPO, pr=number_, base=base, head=head, merge=merge, tree=c["tree"]["sha"])


def rows(api, path, key):
    # Single bounded read; don't silently ignore a second page.
    r = api(path + ("&" if "?" in path else "?") + "per_page=100")
    require(type(r[key]) is list and type(r["total_count"]) is int and
            len(r[key]) == r["total_count"], "incomplete GitHub collection: " + key)
    return r[key]


def successful(obj, label):
    require(obj["status"] == "completed" and obj["conclusion"] == "success",
            label + " not successfully completed", "NOT_READY")


def run_snapshot(api, rule, entry, sub):
    wid, rid, attempt = rule["workflow_id"], entry["run_id"], entry["attempt"]
    require(all(number(i) for i in (wid, rid, attempt)), "invalid workflow/run/attempt ID")
    w = api(f"actions/workflows/{wid}")
    path = rule["path"]
    require(WORKFLOW.fullmatch(path) and path != ADVISORY and SHA.fullmatch(rule["workflow_blob"]),
            "invalid workflow trust policy or planning-only advisory")
    require((w["id"], w["path"], w["state"]) == (wid, path, "active"), "unexpected workflow identity")
    for ref in (sub["base"], sub["merge"]):
        f = api(f"contents/{path}?ref={ref}")
        require(f["type"] == "file" and f["path"] == path and f["sha"] == rule["workflow_blob"],
                "workflow blob is not the independently pinned definition")
    r = api(f"actions/runs/{rid}")
    require((r["id"], r["workflow_id"], r["path"], r["event"], r["repository"]["full_name"]) ==
            (rid, wid, path, "pull_request", REPO), "unexpected run identity or event")
    require(r["head_sha"] == sub["head"] and r["run_attempt"] == attempt, "head/attempt changed", "STALE")
    # Never infer explicit PR association from a workflow name or shared head.
    pulls = r["pull_requests"]
    require(type(pulls) is list, "run lacks GitHub PR association data")
    if pulls:
        require(any(p["number"] == sub["pr"] and p["head"]["sha"] == sub["head"]
                    and p["base"]["ref"] == "main" for p in pulls),
                "run is linked to another PR")
    else:
        # GitHub legitimately returns [] for some PR runs. Only a trusted
        # producer's PR-specific subject in every job artifact can disambiguate.
        require(all("artifact_prefix" in j for j in rule["jobs"]),
                "empty PR association; host-only checkout step cannot bind the PR number")
    latest = api(f"actions/workflows/{wid}/runs?event=pull_request&head_sha={sub['head']}&per_page=1")
    rs = latest["workflow_runs"]
    require(len(rs) == 1 and rs[0]["id"] == rid and rs[0]["run_attempt"] == attempt,
            "selected run is not the latest run/attempt on this workflow + head", "STALE")
    successful(r, "workflow")
    return wid, rid, attempt


def report(api, sub, run, job, wanted, local):
    wid, rid, attempt = run
    prefix = wanted["artifact_prefix"]
    require(re.fullmatch(r"[A-Za-z0-9_-]{1,64}", prefix), "invalid artifact prefix")
    name = f"{prefix}-{rid}-{attempt}-{job['id']}"
    found = [a for a in rows(api, f"actions/runs/{rid}/artifacts", "artifacts") if a["name"] == name]
    require(len(found) == 1, "missing or ambiguous artifact: " + name)
    a = found[0]
    require(a["expired"] is False and number(a["id"]) and a["workflow_run"]["id"] == rid and
            a["workflow_run"]["head_sha"] == sub["head"], "expired or mismatched artifact metadata")
    digest = a["digest"]
    require(isinstance(digest, str) and re.fullmatch(r"sha256:[0-9a-f]{64}", digest), "no GitHub archive digest")
    archive = local / (str(a["id"]) + ".zip")
    require(archive.is_file(), f"missing GitHub archive: {a['id']}.zip")
    blob = read_file(archive)
    require(len(blob) == a["size_in_bytes"] and "sha256:" + hashlib.sha256(blob).hexdigest() == digest,
            "artifact archive differs from GitHub metadata")
    with zipfile.ZipFile(io.BytesIO(blob)) as z:
        infos = z.infolist()
        require(len(infos) == 1 and infos[0].filename == "evidence.json" and infos[0].file_size <= LIMIT,
                "expected one bounded evidence.json")
        e = decode(z.read(infos[0]))
    require(e["schema"] == "test-evidence-v1" and e["subject"] == sub, "wrong artifact subject")
    require((e["workflow_id"], e["run_id"], e["attempt"], e["job_id"]) == (wid, rid, attempt, job["id"]),
            "artifact belongs to another workflow, run, attempt or job")
    cases = e["cases"]
    require(type(cases) is dict and nonempty_strings(wanted["cases"]), "invalid behavior case policy")
    missing = [c for c in wanted["cases"] if cases.get(c) != "PASSED"]
    require(not missing, "missing/nonpassing required cases: " + ", ".join(missing), "NOT_READY")
    require(all(v == "PASSED" for v in cases.values()), "artifact contains nonpassing cases", "NOT_READY")
    return a["id"]


def check(api, policy, selection, local):
    require(policy["schema"] == 1 and policy["subject"]["repo"] == REPO and number(policy["subject"]["pr"]),
            "invalid independent review policy")
    pr = policy["subject"]["pr"]
    sub = current(api, pr)
    require(policy["subject"] == sub, "reviewed base/head/merge/tree is stale", "STALE")
    requirements, runs = policy["lanes"], selection["lanes"]
    require(type(requirements) is list and requirements and type(runs) is list,
            "no independently selected test lanes")
    required_ids = [r["workflow_id"] for r in requirements]
    chosen_ids = [r["workflow_id"] for r in runs]
    require(len(set(required_ids)) == len(required_ids) and sorted(required_ids) == sorted(chosen_ids),
            "missing, duplicate or extra workflow/attempt selection")
    scope = policy["scope"]
    require(scope in ("host-only", "product") and all(r["kind"] in ("host", "product") for r in requirements),
            "missing trusted coverage classification")
    require((scope == "product") == any(r["kind"] == "product" for r in requirements),
            "product scope requires actual product lanes; host-only is not product evidence")
    completed = []
    for rule in requirements:
        entry = next(r for r in runs if r["workflow_id"] == rule["workflow_id"])
        run = run_snapshot(api, rule, entry, sub)
        wid, rid, attempt = run
        jobs = rows(api, f"actions/runs/{rid}/attempts/{attempt}/jobs", "jobs")
        require(type(rule["jobs"]) is list and nonempty_strings([r["name"] for r in rule["jobs"]]),
                "missing or duplicate required job names")
        for wanted in rule["jobs"]:
            matching = [j for j in jobs if j["name"] == wanted["name"]]
            require(len(matching) == 1, "missing or ambiguous required job: " + wanted["name"])
            j = matching[0]
            require(number(j["id"]) and (j["run_id"], j["run_attempt"], j["head_sha"]) ==
                    (rid, attempt, sub["head"]), "job belongs to another run/attempt/head")
            successful(j, j["name"])
            steps = j["steps"]
            require(nonempty_strings(wanted["steps"]), "no independently selected assertion steps")
            for step in wanted["steps"]:
                matches = [s for s in steps if s["name"] == step]
                require(len(matches) == 1, "missing/ambiguous assertion step: " + step)
                successful(matches[0], step)
            artifact = None
            require(rule["kind"] != "product" or "artifact_prefix" in wanted,
                    "product job requires an independent exact-case evidence artifact")
            if "artifact_prefix" in wanted:
                artifact = report(api, sub, run, j, wanted, local)
            else:
                # For no-artifact host lanes, the trusted workflow must have
                # both this runtime checkout assertion AND the real steps above.
                bind = f"Verified checkout: {sub['merge']}"
                matches = [s for s in steps if s["name"] == bind]
                require(len(matches) == 1, "no exact candidate checkout attestation")
                successful(matches[0], "candidate checkout attestation")
                require("cases" not in wanted, "case policy without verified artifact")
            completed.append(dict(workflow_id=wid, run_id=rid, attempt=attempt, job_id=j["id"],
                                  steps=wanted["steps"], cases=wanted.get("cases", []), artifact_id=artifact))
    # Serial coordinator still owns merge; any ref movement invalidates this result.
    for rule in requirements:
        entry = next(r for r in runs if r["workflow_id"] == rule["workflow_id"])
        run_snapshot(api, rule, entry, sub)
    require(current(api, pr) == sub, "base/head/merge changed while checking", "STALE")
    return {"status": "READY", "subject": sub, "reviewed_scope": scope, "lanes": completed}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("policy", help="independently approved subject and required lanes, not PR input")
    parser.add_argument("selection", help="run IDs and exact attempts, not a list of passing states")
    parser.add_argument("--archives", type=Path, default=Path("."), help="unmodified <artifact-id>.zip files")
    args = parser.parse_args()
    try:
        result = check(gh, decode(read_file(args.policy)), decode(read_file(args.selection)), args.archives)
    except Verdict as e:
        result = {"status": e.state, "reason": e.reason}
    except (ValueError, TypeError, KeyError, OSError, RuntimeError, subprocess.SubprocessError, zipfile.BadZipFile):
        result = {"status": "UNVERIFIABLE", "reason": "missing/invalid input, archive or service response"}
    result["scope"] = "selected-test-evidence-only"
    result["merge_authorized"] = False
    print(json.dumps(result, separators=(",", ":")))
    return 0 if result["status"] == "READY" else 1


if __name__ == "__main__":
    sys.exit(main())
