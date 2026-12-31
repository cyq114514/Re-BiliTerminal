"""Negative controls for the offline CI 2.1 shadow protocol (no Android/network)."""
import copy
import json
import os
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

import shadow as v


class Example:
    def __init__(self):
        c = dict(repository="cyq114514/Re-BiliTerminal", pr=999, base="a"*40, head="b"*40,
                 merge="c"*40, tree="d"*40, parents=["a"*40, "b"*40])
        spec = dict(profile="api19-square", api=19, required=True, reason=None,
                    methods=["Core#click"], allowed_skips={"Core#optional": "unsupported-as-declared"},
                    gates=["ime", "screenshots"], pair_variant="kitkat-debug",
                    recipe_sha256="f"*64, retry="kitkat-acore-pre-apk")
        self.policy = dict(version=1, candidate=c, lanes={"ui": spec})
        self.ledger = dict(version=1, candidate=copy.deepcopy(c), policy=v.sha(self.policy),
                           lanes={"ui": {"job_conclusion": "success", "attempts": []}})
        self.bundle = dict(version=1, entries={})
        self.c, self.spec = c, spec
        self.refs = self.ledger["lanes"]["ui"]["attempts"]

    def add(self, kind="terminal", guest=None, **options):
        n = len(self.refs) + 1
        b = dict(run=21, run_attempt=1, job=305, runner="gh-linux", guest=guest or str(n)*64,
                 execution=n)
        b.update(options)
        pair = dict(subject=v.sha(self.c), variant=self.spec["pair_variant"],
                    recipe_sha256=self.spec["recipe_sha256"], producer_run=b["run"],
                    producer_attempt=1, producer_job=302, artifact_id=56,
                    archive_sha256="3"*64, app_sha256="4"*64, test_sha256="5"*64)
        terminal = kind == "terminal"
        conclusion = {"terminal":"success", "cancelled":"cancelled", "not-run":"skipped",
                      "timeout":"timed_out"}.get(kind, "failure")
        methods = {"Core#click":"PASS", "Core#optional":"SKIP"} if terminal else {}
        if kind == "product":
            methods["Core#click"] = "FAIL"
        raw = dict(candidate=copy.deepcopy(self.c), policy=v.sha(self.policy), lane="ui",
                   profile=self.spec["profile"], binding=copy.deepcopy(b),
                   pair=pair if terminal or kind == "kitkat-acore-pre-apk" else None, methods=methods,
                   gates={"ime":"PASS", "screenshots":"PASS"} if terminal else {},
                   counts={k:sum(s == k.upper() for s in methods.values())
                           for k in ("pass", "fail", "error", "skip")}, terminal=terminal)
        self.refs.append(dict(binding=b, kind=kind, conclusion=conclusion,
                              proof={k:v.sha(k) for k in v.PROOFS[kind]},
                              receipt_sha256=v.sha(raw), pair=copy.deepcopy(raw["pair"])))
        self.bundle["entries"][v.sha(raw)] = raw
        self.ledger["lanes"]["ui"]["job_conclusion"] = conclusion
        return raw, self.refs[-1]

    def repin(self, ref, raw):
        self.bundle["entries"].pop(ref["receipt_sha256"], None)
        ref["receipt_sha256"] = v.sha(raw)
        self.bundle["entries"][v.sha(raw)] = raw

    def go(self):
        return v.evaluate(self.policy, self.ledger, self.bundle,
                          v.sha(self.policy), v.sha(self.ledger))

    def state(self):
        return self.go()["lanes"]["ui"]["status"]


class ShadowTest(unittest.TestCase):
    def test_complete(self):
        e=Example(); e.add(); out=e.go()
        self.assertTrue(out["evidence_complete_and_green"])
        self.assertTrue(out["shadow_only"])
        self.assertFalse(out["merge_authorized"])
        self.assertEqual("PASS",e.state())

    def test_valid_blocking_classes(self):
        for kind, outcome in v.RED.items():
            with self.subTest(kind=kind):
                e=Example(); e.add(kind)
                self.assertEqual(outcome,e.state()); self.assertFalse(e.go()["evidence_complete_and_green"])

    def test_infra_recovery_retains_first(self):
        e=Example(); _,first=e.add("kitkat-acore-pre-apk"); e.add()
        self.assertEqual("PASS",e.state())
        self.assertEqual(e.go()["lanes"]["ui"]["attempts"][0],
                         {"status":"INFRA_FAIL","receipt_sha256":first["receipt_sha256"]})

    def test_nonretriable_failures_cannot_be_laundered(self):
        for kind in ("product","fixture","timeout","unknown","cancelled","not-run","terminal"):
            with self.subTest(kind=kind):
                e=Example(); e.add(kind); e.add()
                self.assertEqual("FLAKY" if kind=="product" else "UNKNOWN",e.state())
                self.assertFalse(e.go()["evidence_complete_and_green"])

    def test_retry_on_same_guest_or_different_job_is_not_valid(self):
        for options in (dict(guest="1"*64), dict(job=306),dict(run=22,job=306),
                        dict(run_attempt=2,job=306)):
            with self.subTest(options=options):
                e=Example(); e.add("kitkat-acore-pre-apk"); e.add(**options)
                self.assertEqual("UNKNOWN",e.state())

    def test_same_pair_required_for_retry(self):
        for modification in ("missing", "different"):
            with self.subTest(modification=modification):
                e = Example()
                raw, first = e.add("kitkat-acore-pre-apk")
                e.add()
                if modification == "missing":
                    raw["pair"] = first["pair"] = None
                else:
                    raw["pair"]["archive_sha256"] = "a"*64
                    first["pair"] = copy.deepcopy(raw["pair"])
                e.repin(first, raw)
                self.assertEqual("UNKNOWN", e.state())

    def test_latest_platform_attempt_is_not_a_complete_history(self):
        e = Example()
        e.add(run_attempt=2)
        with self.assertRaises(v.Invalid): e.go()

    def test_existing_junit_reader_does_not_certify_postgates(self):
        sys.path.insert(0, str(Path(v.__file__).resolve().parents[1]))
        try:
            from junit_evidence import read_reports, EvidenceError
        finally:
            sys.path.pop(0)
        with tempfile.TemporaryDirectory() as tmp:
            report = Path(tmp, "results.xml")
            report.write_text('<testsuite tests="2" skipped="1"><testcase classname="Core" name="click"/>'
                              '<testcase classname="Core" name="optional"><skipped/></testcase></testsuite>')
            cases, _ = read_reports([report])
            e = Example()
            raw, ref = e.add()
            raw["methods"] = {i: c.status for i, c in cases.items()}
            e.repin(ref, raw)
            self.assertEqual("PASS", e.state())
            raw["gates"].pop("ime")
            e.repin(ref, raw)
            with self.assertRaises(v.Invalid): e.go()
            report.write_text('<testsuite tests="2"/>')
            with self.assertRaises(EvidenceError): read_reports([report])

    def test_retry_needs_all_proofs_and_budget(self):
        e=Example(); _,first=e.add("kitkat-acore-pre-apk"); e.add()
        first["proof"].pop("no-app-installed")
        with self.assertRaises(v.Invalid): e.go()
        e=Example(); e.add("kitkat-acore-pre-apk"); e.add("kitkat-acore-pre-apk"); e.add()
        with self.assertRaises(v.Invalid): e.go()

    def test_root_cause_must_have_validated_observations(self):
        e=Example(); _,ref=e.add("product"); ref["proof"].pop("product-behavior")
        with self.assertRaises(v.Invalid): e.go()
        e=Example(); raw,ref=e.add("kitkat-acore-pre-apk")
        raw["methods"]={"Core#click":"FAIL"};raw["counts"]["fail"]=1;e.repin(ref,raw)
        with self.assertRaises(v.Invalid): e.go()

    def test_wrong_candidate_profile_attempt_policy(self):
        edits = [lambda x:x["candidate"].update(head="8"*40),lambda x:x.update(policy="1"*64),
                 lambda x:x.update(profile="other"),lambda x:x.update(lane="other"),
                 lambda x:x["binding"].update(run=200),lambda x:x["binding"].update(guest="9"*64)]
        for edit in edits:
            e=Example(); raw,ref=e.add(); edit(raw); e.repin(ref,raw)
            with self.assertRaises(v.Invalid): e.go()
        e=Example(); e.c["parents"].reverse(); e.ledger["candidate"]=copy.deepcopy(e.c)
        e.ledger["policy"]=v.sha(e.policy);e.add()
        with self.assertRaises(v.Invalid): e.go()

    def test_terminal_stdout_before_postgate_is_not_enough(self):
        edits = [lambda x:x.update(terminal=False),lambda x:x["gates"].pop("screenshots"),
                 lambda x:x["gates"].update(ime="FAIL"),lambda x:x["counts"].update(fail=1),
                 lambda x:x["methods"].pop("Core#optional"),
                 lambda x:x["methods"].update({"Other#test":"PASS"}),
                 lambda x:x["methods"].update({"Core#click":"SKIP"})]
        for edit in edits:
            e=Example(); raw,ref=e.add(); edit(raw);e.repin(ref,raw)
            with self.assertRaises(v.Invalid): e.go()
        e=Example();e.add(); e.ledger["lanes"]["ui"]["job_conclusion"]="failure"
        self.assertEqual("UNKNOWN",e.state())

    def test_missing_duplicate_extra_receipts(self):
        e=Example();e.add(); e.bundle["entries"].clear()
        with self.assertRaises(v.Invalid): e.go()
        e=Example();e.add();e.refs.append(copy.deepcopy(e.refs[0]))
        with self.assertRaises(v.Invalid): e.go()
        e=Example();e.add();e.bundle["entries"]["9"*64]={}
        with self.assertRaises(v.Invalid): e.go()
        e=Example();e.add();e.ledger["lanes"].clear()
        with self.assertRaises(v.Invalid): e.go()
        e=Example();self.assertEqual("UNKNOWN",e.state())

    def test_scope_exclusion_is_not_successful_execution(self):
        e=Example(); opt=copy.deepcopy(e.spec);opt.update(required=False,reason="unchanged-policy")
        e.policy["lanes"]["optional"]=opt;e.ledger["policy"]=v.sha(e.policy)
        e.ledger["lanes"]["optional"]={"job_conclusion":"skipped","attempts":[]}; e.add()
        self.assertEqual(e.go()["lanes"]["optional"],{"status":"NOT_REQUIRED","attempts":[]})
        e.ledger["lanes"]["optional"]["job_conclusion"]="success"
        with self.assertRaises(v.Invalid): e.go()

    def test_changed_pair_stale_artifact_and_recipe(self):
        for key,value in (("producer_run",20),("producer_attempt",2),("producer_job",305),
                          ("artifact_id",0),("subject","9"*64),("variant","unsigned-release"),
                          ("recipe_sha256","0"*64),("app_sha256","5"*64)):
            with self.subTest(key=key):
                e=Example();raw,ref=e.add();raw["pair"][key]=value;ref["pair"][key]=value
                e.repin(ref,raw)
                with self.assertRaises(v.Invalid): e.go()
        # Same valid-looking archive name / APK SHA cannot substitute for independently observed identity.
        e=Example();raw,ref=e.add();raw["pair"]["archive_sha256"]="a"*64;e.repin(ref,raw)
        with self.assertRaises(v.Invalid): e.go()

    def test_session_start_requires_current_independent_pins(self):
        e=Example();e.add()
        with self.assertRaises(v.Invalid): v.evaluate(e.policy,e.ledger,e.bundle,"0"*64,v.sha(e.ledger))
        with self.assertRaises(v.Invalid): v.evaluate(e.policy,e.ledger,e.bundle,v.sha(e.policy),"0"*64)

    def test_actual_cli_unknown_safely_redacts_and_refuses_duplicate_keys(self):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp); e=Example();e.add()
            args=[sys.executable,"-B",str(Path(v.__file__).absolute())]
            for name,obj in (("policy",e.policy),("inventory",e.ledger),("receipts",e.bundle)):
                path=root/name; path.write_text(json.dumps(obj)); args.extend(["--"+name,str(path)])
            args.extend(["--policy-sha256",v.sha(e.policy),"--inventory-sha256",v.sha(e.ledger)])
            def run():
                p=subprocess.run(args,text=True,capture_output=True,timeout=5)
                self.assertNotIn(str(root),p.stdout+p.stderr)
                return p.returncode,json.loads(p.stdout)
            self.assertEqual(run()[0],0)
            (root/"receipts").write_text('{"version":1,"version":1,"secret-field":"not-for-log"}')
            rc,out=run();self.assertEqual(rc,1);self.assertEqual(out["reason"],"duplicate-key")
            (root/"receipts").write_text("[not-for-log]")
            self.assertNotIn("not-for-log",json.dumps(run()[1]))
            (root/"receipts").unlink();os.mkfifo(root/"receipts")
            self.assertEqual(run()[0],1)


class SharedIdentityCliTest(unittest.TestCase):
    """Two separately pinned, valid receipts must agree on shared immutable IDs."""

    def two_lanes(self):
        e = Example()
        other = copy.deepcopy(e.spec)
        other["profile"] = "api19-round"
        e.policy["lanes"]["round"] = other
        e.ledger["policy"] = v.sha(e.policy)
        raw, ref = e.add()
        second = copy.deepcopy(raw)
        second["lane"] = "round"
        second["profile"] = other["profile"]
        second["binding"].update(job=306, guest="2"*64)
        second_ref = copy.deepcopy(ref)
        second_ref["binding"] = copy.deepcopy(second["binding"])
        second_ref["receipt_sha256"] = v.sha(second)
        e.bundle["entries"][v.sha(second)] = second
        e.ledger["lanes"]["round"] = dict(job_conclusion="success", attempts=[second_ref])
        return e, second, second_ref

    def cli(self, e):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            args = [sys.executable, "-B", str(Path(v.__file__).absolute())]
            for name, obj in (("policy", e.policy), ("inventory", e.ledger),
                              ("receipts", e.bundle)):
                path = root / name
                path.write_text(json.dumps(obj))
                args.extend(["--" + name, str(path)])
            args.extend(["--policy-sha256", v.sha(e.policy), "--inventory-sha256", v.sha(e.ledger)])
            p = subprocess.run(args, text=True, capture_output=True, timeout=5)
            self.assertNotIn(str(root), p.stdout + p.stderr)
            self.assertEqual("", p.stderr)
            out = json.loads(p.stdout)
            self.assertTrue(out["shadow_only"])
            self.assertFalse(out["merge_authorized"])
            return p.returncode, out

    def check_green(self, e):
        rc, out = self.cli(e)
        self.assertEqual(0, rc)
        self.assertTrue(out["evidence_complete_and_green"])
        self.assertEqual({"PASS"}, {v["status"] for v in out["lanes"].values()})

    def check_conflict(self, e):
        rc, out = self.cli(e)
        self.assertEqual(1, rc)
        self.assertFalse(out["evidence_complete_and_green"])
        for lane in out["lanes"].values():
            self.assertEqual("UNKNOWN", lane["status"])
            self.assertEqual("shared-identity-conflict", lane["reason"])
            # Preserve observations for audit, even though they contradict one another.
            self.assertEqual("PASS", lane["attempts"][0]["status"])

    def conflicting_pair(self, field):
        e, raw, ref = self.two_lanes()
        raw["pair"][field] = "a"*64
        ref["pair"][field] = "a"*64
        e.repin(ref, raw)
        self.check_conflict(e)

    def test_identical_shared_pair(self):
        e, _, _ = self.two_lanes()
        self.check_green(e)

    def test_same_artifact_conflicting_archive_sha256(self):
        self.conflicting_pair("archive_sha256")

    def test_same_artifact_conflicting_app_sha256(self):
        self.conflicting_pair("app_sha256")

    def test_same_artifact_conflicting_test_sha256(self):
        self.conflicting_pair("test_sha256")

    def test_distinct_artifact_ids_may_hold_different_pairs(self):
        e, raw, ref = self.two_lanes()
        raw["pair"].update(artifact_id=57, archive_sha256="a"*64)
        ref["pair"] = copy.deepcopy(raw["pair"])
        e.repin(ref, raw)
        self.check_green(e)

    def test_same_producer_job_cannot_belong_to_two_runs(self):
        e, raw, ref = self.two_lanes()
        raw["binding"]["run"] = 22
        raw["pair"].update(producer_run=22, artifact_id=57)
        ref["binding"] = copy.deepcopy(raw["binding"])
        ref["pair"] = copy.deepcopy(raw["pair"])
        e.repin(ref, raw)
        self.check_conflict(e)

    def test_producer_job_may_also_have_matching_host_evidence(self):
        e, raw, ref = self.two_lanes()
        # The other lane's producer may be a separate host verification job,
        # as long as the job's run/attempt agrees with the artifact claim.
        raw["binding"]["job"] = 302
        ref["binding"] = copy.deepcopy(raw["binding"])
        e.policy["lanes"]["round"].update(api=None, pair_variant=None,
                                          recipe_sha256=None, retry=None)
        raw["pair"] = ref["pair"] = None
        pin = e.ledger["policy"] = v.sha(e.policy)
        raw["policy"] = pin
        e.repin(ref, raw)
        first_ref = e.refs[0]
        first = e.bundle["entries"][first_ref["receipt_sha256"]]
        first["policy"] = pin
        e.repin(first_ref, first)
        self.check_green(e)


if __name__ == "__main__":
    unittest.main()
