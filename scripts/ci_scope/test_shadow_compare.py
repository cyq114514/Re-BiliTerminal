"""Pure census checks: no GitHub access, no device execution."""
import copy
import json
from pathlib import Path
import sys
import unittest

import plan
import risk
from shadow_compare import compare

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "scripts/ui"))
import cache_pilot

CENSUS = ROOT / "docs/audit/ci-2.1-scope-census-20261231.json"
COHORT = ROOT / "docs/audit/ci-2.1-scope-cohort-20270101.json"


class Comparison(unittest.TestCase):
    def setUp(self):
        self.c = {"repository": "cyq114514/Re-BiliTerminal", "pr": 5,
                  "base": "a"*40, "head": "b"*40, "merge": "c"*40, "tree": "d"*40}
        self.p = dict(candidate=self.c.copy(), schema=1, mode="SHADOW", risk="LIGHT",
                      suppress_jobs=False, merge_authorized=False, product_evidence="NOT_RUN",
                      standard_profiles=["round-watch"], specialized_workflows=["test.yml"])
        self.job = dict(id=1, name="UI 冒烟（圆屏手表）", conclusion="success", ui_step=["success"])
        self.run = dict(id=2, repo=self.c["repository"], workflow="ci.yml", event="pull_request",
                        head=self.c["head"], attempt=1, checkout=self.c["merge"], checkout_job=1,
                        conclusion="success", total_jobs=1, jobs=[self.job])
        self.i = dict(candidate=self.c.copy(), parents=["a"*40, "b"*40],
                      total_runs=1, runs=[self.run])

    def result(self):
        r = compare(self.p, self.i)
        self.assertIs(r["merge_authorized"], False)
        self.assertIs(r["suppress_jobs"], False)
        self.assertEqual(r["product_evidence"], "NOT_RUN")
        return r

    def test_scope_does_not_prove_execution(self):
        r = self.result()
        self.assertEqual(r["standard"]["round-watch"]["state"], "STEP_SUCCESS_ONLY")
        self.assertEqual(r["specialist"]["test.yml"], {"state":"NOT_RUN"})

    def test_empty_standard(self):
        self.i.update(total_runs=0, runs=[])
        self.assertEqual(self.result()["standard"]["round-watch"]["state"], "NOT_RUN")

    def test_conflicting_full_plan_is_not_shadow_coverage(self):
        self.p["risk"]="FULL"
        self.assertEqual(self.result()["status"], "UNKNOWN")

    def test_success_without_step_and_skipped(self):
        self.job["ui_step"] = []
        self.assertEqual(self.result()["standard"]["round-watch"]["state"], "JOB_WITHOUT_TEST_STEP")
        self.job["ui_step"] = ["skipped"]
        self.assertEqual(self.result()["standard"]["round-watch"]["state"], "STEP_SKIPPED")

    def test_red_and_cancelled_are_retained(self):
        self.run.update(workflow="test.yml", conclusion="cancelled")
        self.job.update(conclusion="cancelled")
        s = self.result()["specialist"]["test.yml"]
        self.assertEqual((s["conclusion"], list(s["jobs"].values())), ("cancelled", ["cancelled"]))

    def test_mixed_success_and_skips_in_specialist(self):
        self.run.update(workflow="test.yml", total_jobs=2)
        self.run["jobs"].append(dict(id=3,name="device 19",conclusion="skipped"))
        self.assertEqual(self.result()["specialist"]["test.yml"]["jobs"]["device 19"], "skipped")

    def test_parent_order_and_wrong_tree(self):
        self.i["parents"].reverse()
        self.assertEqual(self.result()["status"], "UNKNOWN")
        self.i["parents"].reverse()
        self.i["candidate"]["tree"]="e"*40
        self.assertEqual(self.result()["status"], "UNKNOWN")

    def test_stale_run_or_partial_inventory(self):
        for k,v in (("checkout","a"*40),("head","c"*40),("repo","fork/app"),("attempt",2),
                    ("checkout_job",7),("total_jobs",0),("event","push")):
            with self.subTest(key=k):
                old=self.run[k]; self.run[k]=v
                self.assertEqual(self.result()["status"], "UNKNOWN")
                self.run[k]=old
        self.i["total_runs"]=4
        self.assertEqual(self.result()["status"], "UNKNOWN")

    def test_green_masks_failure(self):
        self.job["conclusion"]="failure"
        self.assertEqual(self.result()["status"], "UNKNOWN")

    def test_green_job_with_failed_test_step(self):
        self.job["ui_step"]=["failure"]
        self.assertEqual(self.result()["status"], "UNKNOWN")

    def test_ambiguous_repeated_run_or_step(self):
        self.i["total_runs"]=2
        dupe=copy.deepcopy(self.run); dupe.update(id=12)
        self.i["runs"].append(dupe)
        self.assertEqual(self.result()["status"], "UNKNOWN")
        self.i.update(total_runs=1, runs=[self.run])
        self.job.update(ui_step=["success","success"])
        self.assertEqual(self.result()["status"], "UNKNOWN")

    def test_unrecognized_profile_or_status(self):
        self.job.update(name="UI 冒烟（different）")
        self.assertEqual(self.result()["status"], "UNKNOWN")
        self.job.update(name="UI 冒烟（圆屏手表）",conclusion="in_progress")
        self.assertEqual(self.result()["status"], "UNKNOWN")

    def test_skipped_extra_not_counted(self):
        self.run.update(workflow="watch-acceptance.yml",conclusion="skipped",checkout=None)
        r = self.result()
        self.assertEqual(r["other_workflow_rows"][0]["conclusion"], "skipped")
        self.assertEqual(r["standard"]["round-watch"]["state"], "NOT_RUN")
        self.assertFalse(r["coverage_audit"]["has_under_selection_signal"])
        self.assertEqual(r["coverage_audit"]["unplanned_head_only_non_skipped_specialists"], [])
        self.assertEqual(r["coverage_audit"]["unplanned_head_only_skipped_rows"], ["watch-acceptance.yml"])

    def test_skipped_standard_job_is_not_under_selection_and_head_only_is_not_coverage(self):
        # 1) Unsuggested Standard job whose conclusion or ui_step is skipped must be
        #    classified SELECTED_BUT_SKIPPED, never under_selected_standard_candidate_bound.
        checkout_job = dict(id=99, name="规范与环境检查", conclusion="success")
        self.run.update(checkout_job=99, total_jobs=2, jobs=[checkout_job, self.job])
        self.p["standard_profiles"] = []
        self.p["specialized_workflows"] = []
        for job_patch in (dict(conclusion="skipped", ui_step=[]),
                          dict(conclusion="success", ui_step=["skipped"])):
            with self.subTest(job_patch=job_patch):
                self.job.update(job_patch)
                r = self.result()
                self.assertEqual(r["status"], "COMPARED_METADATA_ONLY")
                audit = r["coverage_audit"]
                self.assertEqual(audit["standard_classification"]["round-watch"], "SELECTED_BUT_SKIPPED")
                self.assertEqual(audit["skipped_standard"], ["round-watch"])
                self.assertEqual(audit["under_selected_standard_candidate_bound"], [])
                self.assertFalse(audit["has_under_selection_signal"])
        # 2) Suggested Standard job that was skipped is NOT counted as executed coverage.
        self.p["standard_profiles"] = ["round-watch"]
        self.job.update(conclusion="skipped", ui_step=[])
        r = self.result()
        self.assertEqual(r["status"], "COMPARED_METADATA_ONLY")
        self.assertEqual(r["coverage_audit"]["over_selected_standard_skipped"], ["round-watch"])
        # 3) Unplanned HEAD_ONLY specialist is flagged as an audit signal only,
        #    never promoted to candidate-bound coverage; skipped HEAD_ONLY is ignored.
        self.p["standard_profiles"] = []
        self.job.update(conclusion="success", ui_step=["success"])
        spec_run = dict(id=9, repo=self.c["repository"], workflow="indexed-dash-compat.yml",
                        event="pull_request", head=self.c["head"], attempt=1,
                        checkout=None, checkout_job=None, conclusion="success",
                        total_jobs=1, jobs=[dict(id=10, name="device (19)", conclusion="success")])
        skipped_extra = dict(id=11, repo=self.c["repository"], workflow="myspace-kitkat.yml",
                             event="pull_request", head=self.c["head"], attempt=1,
                             checkout=None, checkout_job=None, conclusion="skipped",
                             total_jobs=1, jobs=[dict(id=12, name="square", conclusion="skipped")])
        self.i.update(total_runs=3, runs=[self.run, spec_run, skipped_extra])
        r = self.result()
        audit = r["coverage_audit"]
        self.assertFalse(audit["candidate_coverage_attested"])
        self.assertTrue(audit["has_under_selection_signal"])
        self.assertEqual(audit["under_selected_standard_candidate_bound"], ["round-watch"])
        self.assertEqual(audit["unplanned_head_only_non_skipped_specialists"], ["indexed-dash-compat.yml"])
        self.assertEqual(audit["unplanned_head_only_skipped_rows"], ["myspace-kitkat.yml"])
        self.assertEqual(audit["planned_specialist_candidate_bound_metadata"], [])
        # 4) Planned specialist whose run conclusion is skipped (non-skipped checkout gate)
        #    is SELECTED_BUT_SKIPPED; a non-skipped run is CANDIDATE_BOUND_METADATA_ONLY.
        self.p["standard_profiles"] = ["round-watch"]
        self.p["specialized_workflows"] = ["test.yml"]
        planned_all_skip = dict(id=16, repo=self.c["repository"], workflow="test.yml",
                                event="pull_request", head=self.c["head"], attempt=1,
                                checkout=self.c["merge"], checkout_job=17, conclusion="skipped",
                                total_jobs=1, jobs=[dict(id=17, name="gate", conclusion="neutral")])
        planned_exec = dict(id=13, repo=self.c["repository"], workflow="test.yml",
                            event="pull_request", head=self.c["head"], attempt=1,
                            checkout=self.c["merge"], checkout_job=14, conclusion="success",
                            total_jobs=2, jobs=[dict(id=14, name="gate", conclusion="neutral"),
                                                dict(id=15, name="dev", conclusion="skipped")])
        self.i.update(total_runs=2, runs=[self.run, planned_all_skip])
        r_skip = self.result()
        self.assertEqual(r_skip["coverage_audit"]["specialist_classification"]["test.yml"], "SELECTED_BUT_SKIPPED")
        self.assertEqual(r_skip["coverage_audit"]["planned_specialist_selected_but_skipped"], ["test.yml"])
        self.assertEqual(r_skip["coverage_audit"]["planned_specialist_candidate_bound_metadata"], [])
        self.i.update(total_runs=2, runs=[self.run, planned_exec])
        r_meta = self.result()
        self.assertEqual(r_meta["coverage_audit"]["specialist_classification"]["test.yml"], "CANDIDATE_BOUND_METADATA_ONLY")

    def test_full_plan_missing_settings_acceptance_is_rejected(self):
        self.p["risk"] = "FULL"
        self.p["standard_profiles"] = list(risk.DEVICES)
        self.p["specialized_workflows"] = [w + ".yml" for w in risk.SPECIAL if w != "settings-acceptance"]
        self.assertEqual(self.result()["status"], "UNKNOWN")

    def test_checkout_verified_archived_census_shadow_compare(self):
        # Exercises real shadow_compare.compare() against checkout-bound archived census (#341/#342).
        census = json.loads(CENSUS.read_text(encoding="utf-8"))
        for pr_key, expected_run_std, expected_run_spec in (
            ("341", {"round-watch", "small-phone"}, {"short-video-legacy.yml"}),
            ("342", set(risk.DEVICES), {w + ".yml" for w in risk.SPECIAL} - {"settings-acceptance.yml", "visual-contract-selftest.yml"}),
        ):
            with self.subTest(pr=pr_key):
                row = census[pr_key]
                pol = risk.policy([".github/workflows/ci.yml"], internal=True, draft=False)
                frozen = dict(
                    candidate=row["candidate"], schema=1, mode="SHADOW", risk=pol["risk"],
                    suppress_jobs=pol["suppress_jobs"], merge_authorized=pol["merge_authorized"],
                    product_evidence="NOT_RUN", standard_profiles=pol["standard_profiles"],
                    specialized_workflows=[w + ".yml" for w in pol["specialized_workflows"]],
                )
                r = compare(frozen, row)
                self.assertEqual(r["status"], "COMPARED_METADATA_ONLY")
                audit = r["coverage_audit"]
                self.assertFalse(audit["candidate_coverage_attested"])
                self.assertFalse(audit["has_under_selection_signal"])
                self.assertEqual(audit["under_selected_standard_candidate_bound"], [])
                self.assertEqual(audit["unplanned_head_only_non_skipped_specialists"], [])
                ran_std = {p for p, cls in audit["standard_classification"].items()
                           if cls == "CANDIDATE_BOUND_METADATA_ONLY"}
                self.assertEqual(ran_std, expected_run_std)
                self.assertEqual(set(audit["planned_specialist_candidate_bound_metadata"]), expected_run_spec)

    def test_static_21_case_policy_benchmark_matches_plan_risk_and_cache_lower_bounds(self):
        # Static policy benchmark only (plan.scope + risk.policy + cache_pilot.select).
        # Does NOT substitute for checkout-bound from_event() + shadow_compare.compare().
        data = json.loads(COHORT.read_text(encoding="utf-8"))
        self.assertEqual(data["mode"], "STATIC_POLICY_BENCHMARK_ONLY")
        self.assertIs(data["suppress_jobs"], False)
        self.assertIs(data["merge_authorized"], False)
        self.assertEqual(data["total_cases"], len(data["cases"]))
        self.assertGreaterEqual(len(data["cases"]), 20)
        for case in data["cases"]:
            with self.subTest(case=case["id"], domain=case["domain"]):
                reasons, suites = plan.scope(case["files"])
                pol = risk.policy(case["files"], internal=case["internal"], draft=False)
                cp_select = cache_pilot.select(case["files"])
                cp_required = pol["risk"] == "FULL" or cp_select == "SELECTED"
                spec_ymls = {w + ".yml" for w in pol["specialized_workflows"]}
                self.assertIs(pol["suppress_jobs"], False)
                self.assertIs(pol["merge_authorized"], False)
                self.assertTrue(plan.L1 <= set(suites))
                self.assertEqual(set(pol["l1_every_pr"]), plan.L1)
                if set(suites) == plan.ALL:
                    self.assertEqual(pol["risk"], "FULL")
                self.assertEqual(pol["risk"], case["expected"]["risk"])
                self.assertEqual(cp_select, case["predicted"]["cache_pilot"])
                self.assertEqual(cp_required, case["expected"]["cache_pilot_required"])
                if case["observed"]["cache_pilot"]:
                    self.assertTrue(cp_required)
                self.assertTrue(set(case["observed"]["standard_profiles"]) <= set(pol["standard_profiles"]))
                self.assertTrue(set(case["expected"]["min_standard_profiles"]) <= set(pol["standard_profiles"]))
                self.assertTrue(set(case["observed"]["specialists"]) <= spec_ymls)
                self.assertTrue(set(case["expected"]["min_specialists"]) <= spec_ymls)
                self.assertEqual(set(pol["advisory_domain_evidence"]), set(suites))
                expected_req = set(plan.ALL) if pol["risk"] == "FULL" else set(suites)
                self.assertEqual(set(pol["required_evidence"]), expected_req)
                self.assertTrue(all(v["execution_status"] == "NOT_RUN" for v in pol["required_evidence"].values()))
                self.assertTrue(all(v["execution_status"] == "NOT_RUN" for v in pol["advisory_domain_evidence"].values()))
                self.assertEqual(reasons, case["predicted"]["plan_reasons"])
