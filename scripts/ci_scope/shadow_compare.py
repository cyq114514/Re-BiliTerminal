"""Compare a frozen risk.from_event plan with offline scheduling observations.

Nothing here authenticates input, proves a product result, or changes dispatch. A
reviewer must collect the full PR-head run census and pin checkout/parent identities
independently. See the CI 2.1 shadow replay note for the observed sample and limits.
"""
import re

from risk import DEVICES, SPECIAL
from candidate_audit import UI

UI_STEP = "启动 AVD 并执行 UI 冒烟"
SHA = re.compile(r"[0-9a-f]{40}")
NAME = re.compile(r"[A-Za-z0-9_-]+\.ya?ml")
TERMINAL = {"success", "failure", "cancelled", "skipped", "timed_out", "neutral",
            "action_required", "stale", "startup_failure"}


def valid(ok):
    if not ok:
        raise ValueError("invalid or ambiguous snapshot")


def compare(frozen, census):
    """Inputs must be independent. Missing data never turns into a tested lane."""
    out = {"mode": "SHADOW", "product_evidence": "NOT_RUN", "merge_authorized": False,
           "suppress_jobs": False, "cost_saving_realized": 0, "status": "UNKNOWN"}
    try:
        sub = frozen["candidate"]
        valid(set(sub) == {"repository", "pr", "base", "head", "merge", "tree"}
              and sub["repository"] == "cyq114514/Re-BiliTerminal"
              and type(sub["pr"]) is int and sub["pr"] > 0)
        shas = [sub[k] for k in ("base", "head", "merge", "tree")]
        valid(all(isinstance(x, str) and SHA.fullmatch(x) and x != "0"*40 for x in shas)
              and len(set(shas[:3])) == 3)
        valid(frozen["mode"] == "SHADOW" and type(frozen["schema"]) is int and frozen["schema"] == 1
              and frozen["suppress_jobs"] is False and frozen["merge_authorized"] is False
              and frozen["product_evidence"] == "NOT_RUN"
              and frozen["risk"] in {"FULL", "TARGETED", "LIGHT"})
        profiles = frozen["standard_profiles"]
        wanted = frozen["specialized_workflows"]
        valid(isinstance(profiles, list) and len(set(profiles)) == len(profiles)
              and set(profiles) <= set(DEVICES))
        valid(isinstance(wanted, list) and len(set(wanted)) == len(wanted)
              and all(NAME.fullmatch(w) for w in wanted))
        if frozen["risk"] == "FULL":
            valid(set(profiles) == set(DEVICES) and {s + ".yml" for s in SPECIAL} <= set(wanted))
        valid(census["candidate"] == sub and census["parents"] == shas[:2]
              and type(census["candidate"]["pr"]) is int
              and type(census["total_runs"]) is int and isinstance(census["runs"], list)
              and 0 <= census["total_runs"] == len(census["runs"]) <= 100)
        by_name, ids, jobids, extras = {}, set(), set(), []
        for r in census["runs"]:
            w, i = r["workflow"], r["id"]
            valid(NAME.fullmatch(w) and type(i) is int and i > 0 and i not in ids
                  and r["head"] == sub["head"] and r["repo"] == sub["repository"]
                  and r["event"] == "pull_request" and type(r["attempt"]) is int
                  and r["attempt"] == 1 and r["conclusion"] in TERMINAL)
            ids.add(i)
            # Non-product Watch skips and advisory re-evaluations can recur on the
            # same head; do not count or require a checkout for these extra rows.
            if w not in wanted and w != "ci.yml":
                extras.append({"workflow": w, "run": i, "conclusion": r["conclusion"],
                               "binding": "HEAD_ONLY_NOT_COVERAGE"})
                continue
            valid(w not in by_name and isinstance(r["jobs"], list)
                  and type(r["total_jobs"]) is int and r["total_jobs"] == len(r["jobs"])
                  and 0 < len(r["jobs"]) <= 100)
            jobs = r["jobs"]
            names = set()
            for j in jobs:
                jid = j["id"]
                valid(type(jid) is int and jid > 0 and jid not in jobids
                      and isinstance(j["name"], str) and j["name"] and j["name"] not in names
                      and j["conclusion"] in TERMINAL)
                jobids.add(jid)
                names.add(j["name"])
            valid(r["checkout"] == sub["merge"] and r["checkout_job"] in {j["id"] for j in jobs}
                  and type(r["checkout_job"]) is int
                  and next(j["conclusion"] for j in jobs if j["id"] == r["checkout_job"]) != "skipped")
            if r["conclusion"] == "success":
                valid(all(j["conclusion"] in {"success", "skipped", "neutral"} for j in jobs))
            by_name[w] = r

        observed = {}
        for w in wanted:
            r = by_name.get(w)
            if not r:
                observed[w] = {"state": "NOT_RUN"}
            else:
                # Job selection and conclusion only, never equate with suite PASS.
                observed[w] = {"state": "RUN_METADATA_ONLY", "run": r["id"],
                               "conclusion": r["conclusion"],
                               "jobs": {j["name"]: j["conclusion"] for j in r["jobs"]}}
        standard = by_name.get("ci.yml")
        jobs = {j["name"]: j for j in standard["jobs"]} if standard else {}
        device = {}
        known_ui = {"UI 冒烟（" + UI[p][0] + "）" for p in DEVICES}
        unknown_ui = sorted(n for n in jobs if n.startswith("UI 冒烟") and n not in known_ui)
        valid(not unknown_ui)
        for p in DEVICES:
            j = jobs.get("UI 冒烟（" + UI[p][0] + "）")
            state = "NOT_RUN"
            if j:
                results = j["ui_step"]  # Exact-name matches from completed actual job steps.
                valid(isinstance(results, list) and len(results) <= 1 and set(results) <= TERMINAL)
                if j["conclusion"] == "success" and results:
                    valid(results[0] in {"success", "skipped", "neutral"})
                state = ("JOB_WITHOUT_TEST_STEP" if not results else
                         "STEP_SKIPPED" if results[0] == "skipped" else
                         "STEP_SUCCESS_ONLY" if results == ["success"] and j["conclusion"] == "success"
                         else "STEP_AND_JOB_METADATA_ONLY")
            device[p] = {"suggested": p in profiles, "state": state}
            if j:
                device[p].update(job=j["id"], conclusion=j["conclusion"], step=j["ui_step"])
        return dict(out, status="COMPARED_METADATA_ONLY", candidate=sub.copy(),
                    specialist=observed, standard=device, other_workflow_rows=extras)
    except (KeyError, ValueError, TypeError, AttributeError):
        return out
