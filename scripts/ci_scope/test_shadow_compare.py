"""Pure census checks: no GitHub access, no device execution."""
import copy
import unittest

from shadow_compare import compare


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
        self.assertEqual(self.result()["other_workflow_rows"][0]["conclusion"], "skipped")
        self.assertEqual(self.result()["standard"]["round-watch"]["state"], "NOT_RUN")
