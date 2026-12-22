"""Synthetic GitHub-shaped responses, no GitHub write/read, network or Android."""
import copy
import hashlib
import io
import json
import unittest
import zipfile
from pathlib import Path
from unittest.mock import patch

import check_readiness as gate


def h(n):
    return f"{n:040x}"


class Scenario:
    def __init__(self, pr=2, base=10, head=20, merge=30, tree=40, rid=123, attempt=1, job=456):
        self.s = dict(repo=gate.REPO, pr=pr, base=h(base), head=h(head), merge=h(merge), tree=h(tree))
        path = ".github/workflows/fixture.yml"
        self.rule = dict(workflow_id=101, path=path, workflow_blob=h(99), kind="product",
                         jobs=[dict(name="Behavior", steps=["Run fixture"], artifact_prefix="qa",
                                    cases=["comment.reply", "volume.gain"])])
        self.policy = dict(schema=1, scope="product", subject=self.s.copy(), lanes=[self.rule])
        self.sel = {"lanes": [dict(workflow_id=101, run_id=rid, attempt=attempt)]}
        success = dict(status="completed", conclusion="success")
        self.workflow = dict(id=101, path=path, state="active")
        self.run = dict(id=rid, workflow_id=101, run_attempt=attempt, path=path, event="pull_request",
                        repository=dict(full_name=gate.REPO), head_sha=h(head), pull_requests=[], **success)
        self.job = dict(id=job, name="Behavior", run_id=rid, run_attempt=attempt, head_sha=h(head),
                        steps=[dict(name="Run fixture", **success)], **success)
        self.art = dict(id=789, name=f"qa-{rid}-{attempt}-{job}", expired=False,
                        workflow_run=dict(id=rid, head_sha=h(head)))
        self.e = dict(schema="test-evidence-v1", workflow_id=101, run_id=rid, attempt=attempt,
                      job_id=job, subject=self.s.copy(), cases=dict.fromkeys(self.rule["jobs"][0]["cases"], "PASSED"))
        self.routes = {
            f"pulls/{pr}": dict(number=pr, state="open", draft=False, mergeable=True, merge_commit_sha=h(merge),
                                head=dict(sha=h(head)), base=dict(ref="main", repo=dict(full_name=gate.REPO), sha=h(base))),
            "git/ref/heads/main": {"object": {"sha": h(base)}},
            f"git/commits/{h(merge)}": dict(sha=h(merge), tree=dict(sha=h(tree)), parents=[dict(sha=h(base)), dict(sha=h(head))]),
            "actions/workflows/101": self.workflow,
            f"actions/runs/{rid}": self.run,
            f"actions/workflows/101/runs?event=pull_request&head_sha={h(head)}&per_page=1":
                {"workflow_runs": [dict(id=rid, run_attempt=attempt)]},
            f"actions/runs/{rid}/attempts/{attempt}/jobs?per_page=100": dict(total_count=1, jobs=[self.job]),
            f"actions/runs/{rid}/artifacts?per_page=100": dict(total_count=1, artifacts=[self.art])
        }
        for ref in [h(base), h(merge)]:
            self.routes[f"contents/{path}?ref={ref}"] = dict(path=path, type="file", sha=h(99))

    def zip(self):
        b = io.BytesIO()
        with zipfile.ZipFile(b, "w") as z:
            z.writestr("evidence.json", json.dumps(self.e))
        data = b.getvalue()
        self.art.update(size_in_bytes=len(data), digest="sha256:" + hashlib.sha256(data).hexdigest())
        return data

    def evaluate(self, extra=b""):
        # Keep the offline fixture entirely in memory, including the raw ZIP.
        archive = self.zip() + extra
        where = Path("fixture") / "789.zip"
        with patch.object(Path, "is_file", autospec=True, side_effect=lambda p: p == where), \
                patch.object(gate, "read_file", side_effect=lambda p: {where: archive}[p]):
            return gate.check(self.routes.__getitem__, self.policy, self.sel, where.parent)


class TestReadiness(unittest.TestCase):
    def bad(self, case, status, extra=b""):
        with self.assertRaises(gate.Verdict) as err:
            case.evaluate(extra)
        self.assertEqual(err.exception.state, status, err.exception.reason)

    def test_parallel_green_then_serialized_recombination(self):
        a, b = Scenario(pr=1, head=21, merge=31, tree=41, rid=122, job=454), Scenario()
        for p in [a, b]:
            self.assertEqual(p.evaluate()["status"], "READY")
        b.routes["git/ref/heads/main"]["object"]["sha"] = h(11)  # squash A on main
        self.bad(b, "STALE")
        b2 = Scenario(base=11, head=20, merge=60, tree=50, rid=124, job=458)
        b2.e["subject"] = b.s  # transplant old successful B evidence into the new candidate
        self.bad(b2, "UNVERIFIABLE")
        b2.e["subject"] = b2.s
        self.assertEqual(b2.evaluate()["status"], "READY")

    def test_wrong_workflow_path_and_trusted_blob(self):
        p = Scenario(); p.run.update(workflow_id=999, name="Same visible name")
        self.bad(p, "UNVERIFIABLE")
        p = Scenario(); p.run["path"] = ".github/workflows/other.yml"
        self.bad(p, "UNVERIFIABLE")
        p = Scenario(); p.routes[f"contents/{p.rule['path']}?ref={p.s['merge']}"]["sha"] = h(81)
        self.bad(p, "UNVERIFIABLE")

    def test_green_totals_missing_or_skipped_assertions(self):
        p = Scenario(); p.job["name"] = "irrelevant but passed"
        self.bad(p, "UNVERIFIABLE")
        for target in ["job", "step"]:
            p = Scenario()
            (p.job if target == "job" else p.job["steps"][0]).update(conclusion="skipped")
            self.bad(p, "NOT_READY")
        for state in ["NOT_RUN", "SKIPPED", "FAILED", "UNVERIFIABLE", None]:
            p = Scenario(); p.e["cases"]["volume.gain"] = state
            self.bad(p, "NOT_READY")
        p = Scenario(); del p.e["cases"]["volume.gain"]
        self.bad(p, "NOT_READY")

    def test_reversed_parents_new_head_ambiguous_attempt(self):
        p = Scenario(); p.routes["git/commits/" + p.s["merge"]]["parents"].reverse()
        self.bad(p, "STALE")
        p = Scenario(); p.routes["pulls/2"]["head"]["sha"] = h(81)
        self.bad(p, "STALE")
        p = Scenario(); p.sel["lanes"].append(copy.copy(p.sel["lanes"][0]))
        self.bad(p, "UNVERIFIABLE")
        p = Scenario(); p.run["run_attempt"] = 2
        self.bad(p, "STALE")
        p = Scenario(); p.job["run_attempt"] = 2  # reusable job from an earlier/later attempt
        self.bad(p, "UNVERIFIABLE")
        p = Scenario()
        p.routes[next(k for k in p.routes if "?event=" in k)]["workflow_runs"][0]["id"] += 1
        self.bad(p, "STALE")

    def test_same_head_different_pr_gets_no_credit(self):
        p = Scenario()
        p.run['pull_requests'] = [dict(number=3, head=dict(sha=p.s['head']), base=dict(ref='main'))]
        self.bad(p, 'UNVERIFIABLE')

    def test_wrong_report_subject_attempt_archive(self):
        for field in ["base", "head", "merge", "tree"]:
            p = Scenario(); p.e["subject"][field] = h(82)
            self.bad(p, "UNVERIFIABLE")
        for field in ["run_id", "attempt", "job_id", "workflow_id"]:
            p = Scenario(); p.e[field] += 1
            self.bad(p, "UNVERIFIABLE")
        p = Scenario(); self.bad(p, "UNVERIFIABLE", extra=b"tamper")

    def test_wont_convert_plan_or_host_into_product_evidence(self):
        p = Scenario(); p.rule["path"] = gate.ADVISORY
        self.bad(p, "UNVERIFIABLE")
        p = Scenario(); p.rule["kind"] = "host"
        self.bad(p, "UNVERIFIABLE")
        p = Scenario(); p.rule["jobs"][0].pop("artifact_prefix")
        self.bad(p, "UNVERIFIABLE")

    def test_host_only_still_needs_real_checkout_and_assertion(self):
        p = Scenario(); p.rule["kind"] = "host"; p.policy["scope"] = "host-only"
        p.rule["jobs"] = [dict(name="Behavior", steps=["Run fixture"])]
        p.run["pull_requests"] = [dict(number=2, head=dict(sha=p.s["head"]), base=dict(ref="main"))]
        self.bad(p, "UNVERIFIABLE")
        p.job["steps"].append(dict(name="Verified checkout: " + p.s["merge"], status="completed", conclusion="success"))
        self.assertEqual(p.evaluate()["reviewed_scope"], "host-only")

    def test_unknown_state_duplicate_artifact_incomplete_job_pages(self):
        p = Scenario(); p.routes["pulls/2"]["mergeable"] = None
        self.bad(p, "UNVERIFIABLE")
        p = Scenario(); artifacts = p.routes["actions/runs/123/artifacts?per_page=100"]
        artifacts["total_count"] = 2; artifacts["artifacts"].append(p.art)
        self.bad(p, "UNVERIFIABLE")
        p = Scenario(); p.routes["actions/runs/123/attempts/1/jobs?per_page=100"]["total_count"] = 101
        self.bad(p, "UNVERIFIABLE")

    def test_recheck_rejects_main_change_during_read(self):
        p = Scenario(); previous = gate.current
        i = []
        def changing(api, pr):
            i.append(pr)
            if len(i) == 2:
                p.routes["git/ref/heads/main"]["object"]["sha"] = h(11)
            return previous(api, pr)
        with patch.object(gate, "current", changing):
            self.bad(p, "STALE")


if __name__ == "__main__":
    unittest.main()
