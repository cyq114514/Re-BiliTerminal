"""Offline adversarial controls for the public CLI and actual Actions plan entry point."""
from copy import deepcopy
from io import BytesIO,StringIO
import json
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch
from zipfile import ZipFile

import candidate_audit as gate
import risk
ROOT=gate.ROOT
SUB={"pr":8,"base":"1"*40,"head":"2"*40,"merge":"3"*40,"tree":"4"*40,"repository":gate.REPO}
R={"id":92,"run_attempt":1,"run_number":7,"created_at":"2026-12-22T12:00:07Z","event":"pull_request",
   "path":".github/workflows/ci.yml","head_sha":SUB["head"],"repository":{"full_name":gate.REPO},
   "pull_requests":[{"number":8}],"status":"completed","conclusion":"success"}
STAMP=("2026-12-22T12:00:00Z",False)


def archive(entries):
    b=BytesIO()
    with ZipFile(b,"w") as z:
        for k,v in entries.items():
            z.writestr(k,v if isinstance(v,bytes) else json.dumps(v))
    return ZipFile(BytesIO(b.getvalue()))


def jobspec(name,steps):
    return {"name":name,"run_id":92,"status":"completed","conclusion":"success","steps":[
        {"name":s,"status":"completed","conclusion":"success"} for s in steps]}


def xml(ids):
    text="<testsuite>"
    for key in ids:
        c,m=key.split("#")
        text+=f'<testcase classname="{c}" name="{m}" />'
    return (text+"</testsuite>").encode()


def real_contract(lane="small-phone"):
    return json.loads((ROOT/"scripts/ui/contracts"/f"{lane}-api{gate.UI[lane][1]}.json").read_text())


def ui_fixture(lane):
    names=real_contract(lane)["required_methods"]
    sdk,target,arch,profile,rd,wear=gate.standard.LANES[lane]
    return {"status.json":{"api":sdk,"commit":SUB["merge"],"device_id":lane,
            "run_url":f"https://github.com/{gate.REPO}/actions/runs/92","result":"PASS","counts_known":True,
            "evidence_valid":True,"strict_skip_contract":True,"instrumentation_exit":0,"failures":0,"errors":0,
            "tests":len(names),"executed":len(names),"skipped":0,"device":{"sdk":sdk,"api":sdk,
            "device_id":lane,"target":target,"arch":arch,"profile":profile,"round":rd,"characteristics":"watch" if wear else "phone"}},
            "method-contract.json":real_contract(lane),"TEST-ui-smoke.xml":xml(names)}


def event_fixture():
    return {"number":8,"action":"synchronize","repository":{"full_name":gate.REPO},"pull_request":{
        "number":8,"state":"open","draft":False,"commits":1,"changed_files":1,
        "base":{"sha":SUB["base"],"ref":"main","repo":{"full_name":gate.REPO}},
        "head":{"sha":SUB["head"],"ref":"topic","repo":{"full_name":gate.REPO}}}}


class Source:
    def __init__(self,rows):
        self.rows=rows
    def get(self,path):
        return {"total_count":len(self.rows),"workflow_runs":self.rows}


class RiskTests(unittest.TestCase):
    def test_closed_scope(self):
        for paths in ([],["gradle.properties"],["settings.gradle.kts"],["app/proguard-rules.pro"],
                      ["app/src/debug/AndroidManifest.xml"],["app/src/androidTest/AndroidManifest.xml"],
                      ["future/module.rb"],["docs/note.md","scripts/new.py"],
                      ["docs/ci-visual-contract.md"],["docs/CI-VISUAL-CONTRACT.MD"],
                      ["docs/AGENTS.md"],["docs/ops/AGENTS.md"],["docs/agents.md"],
                      ["site/AGENTS.md"],["netlify/AGENTS.md"],["docs/CONTRIBUTING.md"],
                      ["docs/development/ci.md"],["docs/development/testing.md"],
                      ["docs/../AGENTS.md"],["docs/./ci-visual-contract.md"],["docs/a\x00b.md"],
                      ["docs\\..\\AGENTS.md"],["DESIGN.md"],["CODENAMES.md"],["app/AGENTS.md"],
                      ["scripts/ci_scope/risk.py"],["scripts/ci_scope/plan.py"],
                      [risk.plan.APP+"service/AudioPlayerService.java"],
                      [risk.plan.APP+"util/IjkBackend.java"],
                      [risk.plan.APP+"service/DownloadService.java"],
                      [risk.plan.ACTIVITY+"DownloadActivity.java"],
                      [risk.plan.APP+"util/AudioCacheWriteBoundary.java"],
                      [risk.plan.APP+"BiliTerminal.java"],
                      [".github/workflows/x.yml"]):
            with self.subTest(paths=paths):
                d=risk.policy(paths,True,True)
                self.assertEqual((d["risk"],len(d["standard_profiles"])),("FULL",4))
                self.assertEqual(d["preflight"],"CANDIDATE")
                self.assertEqual(set(d["l1_every_pr"]),risk.plan.L1)
                self.assertIn("settings-acceptance",d["specialized_workflows"])
                self.assertEqual(set(d["scope"]),set(risk.plan.ALL))
                self.assertEqual(set(d["required_evidence"]),set(risk.plan.ALL))
                self.assertEqual(set(d["advisory_domain_evidence"]),set(d["advisory_domain_scope"]))
                self.assertTrue(all(v["execution_status"]=="NOT_RUN" for v in d["required_evidence"].values()))
                self.assertTrue(all(v["execution_status"]=="NOT_RUN" for v in d["advisory_domain_evidence"].values()))
                self.assertFalse(d["suppress_jobs"] or d["merge_authorized"])
                self.assertEqual((d["max_preflight_candidates"],d["max_final_merges"]),(3,1))

    def test_full_policy_always_requires_complete_18_evidence_distinct_from_advisory_domain(self):
        # Partial domain scopes (SearchMovieFragment 9/18, AudioPlayerService 13/18,
        # external fork docs 4/18) that escalate to FULL must still require all 18/18
        # final required_evidence while preserving narrower advisory_domain_evidence.
        cases = (
            ([risk.plan.ACTIVITY+"search/SearchMovieFragment.java"], True, 9),
            ([risk.plan.ACTIVITY+"search/SearchVideoFragment.java"], True, 9),
            ([risk.plan.ACTIVITY+"reply/ReplyActivity.java"], True, 10),
            ([risk.plan.APP+"service/AudioPlayerService.java"], True, 13),
            ([risk.plan.APP+"util/IjkBackend.java"], True, 13),
            (["docs/usage.md"], False, 4),
            ([risk.plan.ACTIVITY+"search/SearchUserFragment.java"], False, 9),
        )
        for paths, internal, expected_domain_count in cases:
            with self.subTest(paths=paths, internal=internal):
                d = risk.policy(paths, internal, True)
                self.assertEqual(d["risk"], "FULL")
                self.assertEqual(len(d["standard_profiles"]), 4)
                self.assertEqual(len(d["specialized_workflows"]), len(risk.SPECIAL))
                self.assertEqual(len(d["advisory_domain_scope"]), expected_domain_count)
                self.assertEqual(len(d["advisory_domain_evidence"]), expected_domain_count)
                self.assertEqual(set(d["advisory_domain_evidence"]), set(d["advisory_domain_scope"]))
                self.assertEqual(set(d["scope"]), set(risk.plan.ALL))
                self.assertEqual(set(d["required_evidence"]), set(risk.plan.ALL))
                self.assertEqual(len(d["required_evidence"]), 18)
                self.assertTrue(all(v["execution_status"] == "NOT_RUN" for v in d["required_evidence"].values()))
        # Non-FULL policies match their domain scope exactly.
        light = risk.policy(["docs/usage.md"], True, True)
        self.assertEqual(light["risk"], "LIGHT")
        self.assertEqual(set(light["required_evidence"]), set(risk.plan.L1))
        self.assertEqual(light["required_evidence"], light["advisory_domain_evidence"])
        targeted = risk.policy([risk.plan.ACTIVITY+"search/SearchUserFragment.java"], True, True)
        self.assertEqual(targeted["risk"], "TARGETED")
        self.assertEqual(len(targeted["required_evidence"]), 9)
        self.assertEqual(targeted["required_evidence"], targeted["advisory_domain_evidence"])

    def test_all_plan_never_narrows_and_real_git_from_event_governance_and_modes(self):
        # Invariant: no ALL plan from plan.scope() may ever output LIGHT or TARGETED.
        for sample in (["docs/AGENTS.md"],["docs/ops/AGENTS.md"],["docs/agents.md"],
                       ["site/AGENTS.md"],["docs/ci-visual-contract.md"],["docs/development/ci.md"],
                       ["site/index.html"],["docs/note.md","docs/AGENTS.md"],
                       [risk.plan.ACTIVITY+"reply/ReplyFragment.java"]):
            _, suites = risk.plan.scope(sample)
            pol = risk.policy(sample, True, True)
            if set(suites) == risk.plan.ALL:
                self.assertEqual(pol["risk"], "FULL", sample)
                self.assertEqual(len(pol["standard_profiles"]), 4, sample)
        # Real depth-2 Git tree from_event() negative cases (no mocks).
        with TemporaryDirectory() as td:
            root = Path(td)
            def make_case(name, setup_fn):
                src, dest = root / (name + "_src"), root / (name + "_dst")
                src.mkdir()
                def git(at, *args):
                    return subprocess.check_output(["git", "-C", str(at), *args], stderr=subprocess.PIPE, text=True).strip()
                git(src, "init", "-q", "-b", "main")
                git(src, "config", "user.name", "Test")
                git(src, "config", "user.email", "test@invalid.local")
                git(src, "config", "commit.gpgsign", "false")
                (src / ".github/workflows").mkdir(parents=True)
                (src / ".github/workflows/settings-acceptance.yml").write_text(
                    "on:\n  pull_request:\n    paths: ['scripts/ui/settings-acceptance.sh']\njobs: {}\n")
                (src / "docs").mkdir(parents=True)
                (src / "docs/existing.md").write_text("base doc\n")
                leaf = src / (risk.plan.ACTIVITY + "search/SearchArticleFragment.java")
                leaf.parent.mkdir(parents=True)
                leaf.write_text("class SearchArticleFragment {}\n")
                git(src, "add", "-A"); git(src, "commit", "-qm", "base")
                base = git(src, "rev-parse", "HEAD")
                git(src, "switch", "-qc", "topic")
                setup_fn(src)
                git(src, "add", "-A"); git(src, "commit", "-qm", "topic change")
                head = git(src, "rev-parse", "HEAD")
                git(src, "switch", "-q", "main")
                git(src, "merge", "-q", "--no-ff", "topic", "-m", "merge " + name)
                merge = git(src, "rev-parse", "HEAD")
                git(root, "clone", "--depth=2", "-qb", "main", src.as_uri(), str(dest))
                ev = event_fixture()
                ev["pull_request"]["base"]["sha"] = base
                ev["pull_request"]["head"]["sha"] = head
                ev["pull_request"]["draft"] = True
                cwd = os.getcwd()
                try:
                    os.chdir(dest)
                    return risk.from_event(ev, merge, gate.REPO)
                finally:
                    os.chdir(cwd)
            for idx, rel in enumerate(("docs/AGENTS.md", "docs/ops/AGENTS.md", "docs/agents.md",
                                       "site/AGENTS.md", "docs/development/ci.md")):
                def write_gov(s, r=rel):
                    p = s / r; p.parent.mkdir(parents=True, exist_ok=True); p.write_text("rule\n")
                d = make_case(f"gov_{idx}", write_gov)
                self.assertEqual(d["risk"], "FULL", rel)
                self.assertEqual(d["reasons"], ["ci-or-governance"], rel)
                self.assertEqual(len(d["standard_profiles"]), 4, rel)
                self.assertIn("settings-acceptance.yml", d["specialized_workflows"])
                self.assertTrue(d["cache_pilot_required"])
            d_del = make_case("doc_del", lambda s: (s / "docs/existing.md").unlink())
            self.assertEqual(d_del["risk"], "FULL")
            self.assertIn("deleted-or-non-regular-doc", d_del["reasons"])
            self.assertEqual(set(d_del["required_evidence"]), set(risk.plan.ALL))
            self.assertEqual(set(d_del["advisory_domain_evidence"]), set(risk.plan.L1))
            d_sym = make_case("doc_sym", lambda s: (s / "docs/link.md").symlink_to("existing.md"))
            self.assertEqual(d_sym["risk"], "FULL")
            self.assertIn("deleted-or-non-regular-doc", d_sym["reasons"])
            self.assertEqual(set(d_sym["required_evidence"]), set(risk.plan.ALL))
            def replace_leaf_symlink(s):
                p = s / (risk.plan.ACTIVITY + "search/SearchArticleFragment.java")
                p.unlink(); p.symlink_to("other.java")
            d_lsym = make_case("leaf_sym", replace_leaf_symlink)
            self.assertEqual(d_lsym["risk"], "FULL")
            self.assertIn("non-regular-file-mode", d_lsym["reasons"])
            self.assertEqual(set(d_lsym["required_evidence"]), set(risk.plan.ALL))
            self.assertEqual(len(d_lsym["advisory_domain_evidence"]), 9)
            d_ok = make_case("doc_ok", lambda s: (s / "docs/existing.md").write_text("updated\n"))
            self.assertEqual(d_ok["risk"], "LIGHT")
            self.assertEqual(d_ok["standard_profiles"], [])
            self.assertEqual(d_ok["specialized_workflows"], [])
            self.assertFalse(d_ok["cache_pilot_required"])
            self.assertFalse(d_ok["suppress_jobs"] or d_ok["merge_authorized"])

    def test_single_commit_changed_files_rename_and_strict_ls_tree(self):
        oid = "a" * 40
        valid_rec = f"100644 blob {oid}\tdocs/a.md\x00".encode()
        # Strict ls-tree parser must fail closed with the exact rejection reason on
        # missing trailing NUL, empty records, bad mode/type, non-SHA/uppercase/zero OID,
        # duplicate paths, unexpected paths, or malformed metadata.
        bad_ls_tree_outputs = (
            (b"docs/a.md\x00", "malformed ls-tree entry"),
            (b"100644 blob\tdocs/a.md\x00", "malformed ls-tree metadata"),
            (f"100644 blob {oid}\tdocs/a.md".encode(), "missing trailing NUL"),
            (b"\x00" + valid_rec, "empty ls-tree record"),
            (valid_rec + b"\x00", "empty ls-tree record"),
            (f"100644 blob not-a-sha\tdocs/a.md\x00".encode(), "invalid ls-tree object id"),
            (f"100644 blob {'A'*40}\tdocs/a.md\x00".encode(), "invalid ls-tree object id"),
            (f"100644 blob {'a'*39}\tdocs/a.md\x00".encode(), "invalid ls-tree object id"),
            (f"100644 blob {'0'*40}\tdocs/a.md\x00".encode(), "invalid ls-tree object id"),
            (f"100648 blob {oid}\tdocs/a.md\x00".encode(), "invalid ls-tree mode"),
            (f"644 blob {oid}\tdocs/a.md\x00".encode(), "invalid ls-tree mode"),
            (f"100644 tag {oid}\tdocs/a.md\x00".encode(), "invalid ls-tree object type"),
            (valid_rec + valid_rec, "duplicate ls-tree path"),
            (f"100644 blob {oid}\tdocs/other.md\x00".encode(), "unexpected ls-tree path"),
            (f"100644 blob {oid}\tdocs/a.md\textra\x00".encode(), "unexpected ls-tree path"),
            (f"100644  blob {oid}\tdocs/a.md\x00".encode(), "malformed ls-tree metadata"),
        )
        for bad_raw, expected_msg in bad_ls_tree_outputs:
            with self.subTest(bad_ls_tree=bad_raw, expected_msg=expected_msg), \
                    patch.object(risk.plan,"git",return_value=bad_raw):
                with self.assertRaisesRegex(ValueError, expected_msg):
                    risk.tree_entries(SUB["merge"],["docs/a.md"])
        for bad_rev in ("", "HEAD", "0"*40, "z"*40):
            with self.subTest(bad_rev=bad_rev):
                with self.assertRaises(ValueError):
                    risk.tree_entries(bad_rev, ["docs/a.md"])
        # Malformed diff name-status records must also fail closed.
        for bad_diff in (b"M\0docs/a.md", b"X\0docs/a.md\0", b"R100\0docs/a.md\0",
                         b"M\0\0", b"R100\0docs/a.md\0\0"):
            with self.subTest(bad_diff=bad_diff), patch.object(risk.plan,"git",return_value=bad_diff):
                with self.assertRaises(ValueError):
                    risk.rename_or_typechange_reasons(SUB["base"],SUB["merge"])
        with TemporaryDirectory() as td:
            root=Path(td);src=root/"source";src.mkdir()
            def git(at,*args):
                return subprocess.check_output(["git","-C",str(at),*args],stderr=subprocess.PIPE,text=True).strip()
            git(src,"init","-q","-b","main");git(src,"config","user.name","Test")
            git(src,"config","user.email","test@invalid.local");git(src,"config","commit.gpgsign","false")
            (src/"docs").mkdir();(src/"docs/a.md").write_text("hello world line\n"*5)
            leaf=src/(risk.plan.ACTIVITY+"search/SearchArticleFragment.java");leaf.parent.mkdir(parents=True)
            leaf.write_text("class SearchArticleFragment {}\n")
            git(src,"add","-A");git(src,"commit","-qm","base");base=git(src,"rev-parse","HEAD")

            # Real git positive check for tree_entries() on an existing file and a missing file.
            cwd0 = os.getcwd()
            try:
                os.chdir(src)
                real_entries = risk.tree_entries(base, ["docs/a.md", "docs/missing.md"])
            finally:
                os.chdir(cwd0)
            self.assertEqual(real_entries, {b"docs/a.md": (b"100644", b"blob")})

            def eval_branch(branch_name, mutate_fn, commits=1, changed_files=1):
                git(src,"switch","-q","main")
                git(src,"switch","-qc",branch_name)
                mutate_fn()
                head=git(src,"rev-parse","HEAD")
                git(src,"switch","-q","main")
                git(src,"merge","-q","--no-ff",branch_name,"-m","merge "+branch_name)
                merge=git(src,"rev-parse","HEAD")
                ev=event_fixture();pr=ev["pull_request"]
                pr["base"]["sha"]=base;pr["head"]["sha"]=head;pr["draft"]=True
                if commits == "__OMIT__":
                    pr.pop("commits",None)
                else:
                    pr["commits"]=commits
                if changed_files == "__OMIT__":
                    pr.pop("changed_files",None)
                else:
                    pr["changed_files"]=changed_files
                cwd=os.getcwd()
                try:
                    os.chdir(src)
                    res=risk.from_event(ev,merge,gate.REPO)
                finally:
                    os.chdir(cwd)
                git(src,"reset","-q","--hard",base)
                return res

            def edit_doc():
                (src/"docs/a.md").write_text("hello world updated\n"*5)
                git(src,"add","-A");git(src,"commit","-qm","doc edit")

            clean=eval_branch("clean-doc",edit_doc,commits=1,changed_files=1)
            self.assertEqual(clean["risk"],"LIGHT")
            self.assertEqual(set(clean["required_evidence"]),set(risk.plan.L1))
            self.assertEqual(clean["required_evidence"],clean["advisory_domain_evidence"])
            self.assertFalse(clean["suppress_jobs"] or clean["merge_authorized"])

            for bad_c,bad_n,expect_reason in (
                (2, 1, "multi-commit-pr"),
                (True, 1, "multi-commit-pr"),
                (1.0, 1, "multi-commit-pr"),
                ("__OMIT__", 1, "unverified-commit-count"),
                (None, 1, "unverified-commit-count"),
                (1, "__OMIT__", "unverified-changed-files-count"),
                (1, None, "unverified-changed-files-count"),
                (1, 2, "changed-files-count-mismatch"),
                (1, True, "changed-files-count-mismatch"),
                (1, 1.0, "changed-files-count-mismatch"),
                (1, "1", "changed-files-count-mismatch"),
            ):
                with self.subTest(commits=bad_c,changed_files=bad_n):
                    res=eval_branch(f"meta-{bad_c}-{bad_n}",edit_doc,commits=bad_c,changed_files=bad_n)
                    self.assertEqual(res["risk"],"FULL")
                    self.assertIn(expect_reason,res["reasons"])
                    self.assertEqual(len(res["standard_profiles"]),4)
                    self.assertEqual(set(res["required_evidence"]),set(risk.plan.ALL))
                    self.assertEqual(set(res["advisory_domain_evidence"]),set(risk.plan.L1))

            def rename_doc():
                git(src,"mv","docs/a.md","docs/b.md")
                git(src,"commit","-qm","rename doc")
            renamed=eval_branch("rename-doc",rename_doc,commits=1,changed_files=2)
            self.assertEqual(renamed["risk"],"FULL")
            self.assertIn("renamed-or-copied-path",renamed["reasons"])
            self.assertEqual(set(renamed["required_evidence"]),set(risk.plan.ALL))

            def edit_leaf():
                leaf.write_text("class SearchArticleFragment { int x = 1; }\n")
                git(src,"add","-A");git(src,"commit","-qm","edit leaf")
            clean_leaf=eval_branch("clean-leaf",edit_leaf,commits=1,changed_files=1)
            self.assertEqual(clean_leaf["risk"],"TARGETED")
            self.assertEqual(len(clean_leaf["required_evidence"]),9)
            self.assertEqual(clean_leaf["required_evidence"],clean_leaf["advisory_domain_evidence"])

            missing_cf_leaf=eval_branch("missing-cf-leaf",edit_leaf,commits=1,changed_files="__OMIT__")
            self.assertEqual(missing_cf_leaf["risk"],"FULL")
            self.assertIn("unverified-changed-files-count",missing_cf_leaf["reasons"])
            self.assertEqual(set(missing_cf_leaf["required_evidence"]),set(risk.plan.ALL))
            self.assertEqual(len(missing_cf_leaf["advisory_domain_evidence"]),9)

            multi_leaf=eval_branch("multi-leaf",edit_leaf,commits=3,changed_files=1)
            self.assertEqual(multi_leaf["risk"],"FULL")
            self.assertIn("multi-commit-pr",multi_leaf["reasons"])
            self.assertEqual(set(multi_leaf["required_evidence"]),set(risk.plan.ALL))
            self.assertEqual(len(multi_leaf["advisory_domain_evidence"]),9)

    def test_trusted_docs_and_targeted(self):
        self.assertEqual(risk.policy(["docs/开发.md"],True,True)["risk"],"LIGHT")
        self.assertEqual(risk.policy([risk.plan.ACTIVITY+"search/SearchArticleFragment.java"],True,False)["standard_profiles"],
                         ["round-watch","small-phone"])
        self.assertEqual(risk.policy(["docs/开发.md"],False,True)["risk"],"FULL")
        self.assertEqual(risk.policy(["docs/开发.md"],False,True)["preflight"],"CANDIDATE")
        self.assertEqual(risk.policy(["docs/开发.md"],True,False)["preflight"],"CANDIDATE")

    def test_workflow_transition_wires_and_unchanged_heavy_default(self):
        wf=risk.yaml.load((ROOT/".github/workflows/ci-scope-advisory.yml").read_text(),Loader=risk.yaml.BaseLoader)
        self.assertEqual(set(wf["on"]["pull_request"]["types"]),risk.ACTIONS)
        self.assertEqual(wf["permissions"],{"contents":"read"})
        self.assertEqual(wf["jobs"]["scope"]["if"],"needs.identity.outputs.status == 'MATCH'")
        self.assertEqual(sum("scripts/ci_scope/risk.py" in t.get("run","") for t in wf["jobs"]["scope"]["steps"]),1)
        for f in ("ci","legacy-resource-compat","indexed-dash-compat","short-video-legacy"):
            self.assertNotIn("ci_scope/risk.py",(ROOT/f".github/workflows/{f}.yml").read_text())

    def test_exact_depth_two_public_plan_and_lifecycle(self):
        with TemporaryDirectory() as td:
            root=Path(td);src=root/"source";dest=root/"candidate";src.mkdir()
            def git(at,*args):
                return subprocess.check_output(["git","-C",str(at),*args],stderr=subprocess.PIPE,text=True).strip()
            git(src,"init","-q","-b","main");git(src,"config","user.name","Test")
            git(src,"config","user.email","test@invalid.local");git(src,"config","commit.gpgsign","false")
            (src/".github/workflows").mkdir(parents=True)
            (src/".github/workflows/new-flow.yaml").write_text("on:\n  pull_request:\n    paths: ['**/SearchArticleFragment.java']\njobs: {}\n")
            f=src/(risk.plan.ACTIVITY+"search/SearchArticleFragment.java");f.parent.mkdir(parents=True);f.touch()
            git(src,"add","-A");git(src,"commit","-qm","base");base=git(src,"rev-parse","HEAD")
            git(src,"switch","-qc","topic");f.write_text("new")
            git(src,"add","-A");git(src,"commit","-qm","fix [watch-regression]");head=git(src,"rev-parse","HEAD")
            git(src,"switch","main");git(src,"merge","-q","--no-ff","topic","-m","test merge");merge=git(src,"rev-parse","HEAD")
            git(root,"clone","--depth=2","-qb","main",src.as_uri(),str(dest))
            self.assertEqual(git(dest,"rev-parse","--is-shallow-repository"),"true")
            event=event_fixture();pr=event["pull_request"];pr["base"]["sha"]=base;pr["head"]["sha"]=head
            env=dict(os.environ,GITHUB_EVENT_PATH=str(root/"event"),GITHUB_REPOSITORY=gate.REPO,
                     GITHUB_SHA=merge,GITHUB_STEP_SUMMARY=str(root/"summary"),RISK_OUTPUT=str(root/"plan"))
            def run(action,draft,ok=True):
                event["action"]=action;pr["draft"]=draft;(root/"event").write_text(json.dumps(event))
                r=subprocess.run([sys.executable,"-B",str(ROOT/"scripts/ci_scope/risk.py")],cwd=dest,env=env,capture_output=True)
                self.assertEqual(r.returncode==0,ok,r.stderr.decode()[-260:])
                if ok:
                    return json.loads((root/"plan").read_text())
            for action,draft in (("opened",True),("ready_for_review",False),("converted_to_draft",True),
                                 ("synchronize",True),("reopened",False)):
                d=run(action,draft)
                self.assertEqual(d["phase"],"DEVELOPMENT" if draft else "FROZEN_REVIEW")
                self.assertEqual(d["risk"],"TARGETED")
                self.assertEqual(d["candidate"]["tree"],git(dest,"rev-parse","HEAD^{tree}"))
                self.assertIn("new-flow.yaml",d["specialized_workflows"])
                self.assertIn("square-watch",d["standard_profiles"])
                self.assertFalse(d["merge_authorized"]);self.assertEqual(d["product_evidence"],"NOT_RUN")
            run("ready_for_review",True,False);run("converted_to_draft",False,False)
            pr["head"]["repo"]["full_name"]="other/fork"
            self.assertEqual(run("opened",False)["risk"],"FULL")
            pr["base"]["sha"],pr["head"]["sha"]=head,base;run("synchronize",False,False)
            pr["base"]["sha"]="a"*40;pr["head"]["sha"]=head;run("synchronize",False,False)
            pr["base"]["sha"]=base;env["GITHUB_SHA"]=base;run("synchronize",False,False)

    def test_removed_or_disabled_new_lane_stays_in_shadow(self):
        names=[".github/workflows/deleted-feature.yml",".github/workflows/retargeted-feature.yml"]
        active=b"on:\n  pull_request:\n    branches: [main]\n"
        def git(*args):
            if args[0]=="ls-tree":
                paths=names if SUB["base"] in args else names[1:]
                return b"".join(p.encode()+b"\0" for p in paths)
            if args[0]=="rev-parse":return SUB["tree"].encode()
            if args[0]=="show" and args[1]=="-s":return b"ordinary commit"
            return active if args[-1].startswith(SUB["base"]+":") else b"on:\n  workflow_dispatch:\n"
        with patch.object(risk.plan,"git",side_effect=git),patch.object(risk.plan,"candidate",return_value=names):
            d=risk.from_event(event_fixture(),SUB["merge"],gate.REPO)
        self.assertEqual(d["retired_workflows_review_required"],["deleted-feature.yml"])
        self.assertTrue({"deleted-feature.yml","retargeted-feature.yml"}<=set(d["specialized_workflows"]))
        self.assertFalse(d["suppress_jobs"] or d["merge_authorized"])

    def test_cross_domain_nonleaf_unknown_and_new_structural_are_full(self):
        leaf=risk.plan.ACTIVITY+"search/SearchArticleFragment.java"
        for paths in ([risk.plan.ACTIVITY+"search/SearchFragment.java"],
                      [risk.plan.ACTIVITY+"search/SearchMovieFragment.java"],
                      [risk.plan.ACTIVITY+"search/SearchVideoFragment.java"],
                      [risk.plan.ACTIVITY+"reply/ReplyFragment.java"],
                      [risk.plan.ACTIVITY+"reply/ReplyInfoActivity.java"],
                      [risk.plan.ACTIVITY+"reply/WriteReplyActivity.java"],
                      [leaf,risk.plan.ACTIVITY+"reply/ReplyFragment.java"],
                      [risk.plan.ACTIVITY+"search/nested/Indirect.kt"],
                      [risk.plan.ACTIVITY+"search/Other.java"],[leaf,"docs/note.md"],
                      [risk.plan.ACTIVITY+"search/SearchActivity.java"]):
            with self.subTest(paths=paths):
                self.assertEqual(risk.policy(paths,True,True)["risk"],"FULL")
        for present in (SUB["base"],SUB["merge"]):
            def git(*args):
                if args[0]=="rev-parse":return SUB["tree"].encode()
                if args[0]=="--literal-pathspecs":
                    return f"100644 blob {'a'*40}\t{leaf}\0".encode() if present in args else b""
                return b""
            with patch.object(risk.plan,"candidate",return_value=[leaf]),patch.object(risk.plan,"git",side_effect=git):
                d=risk.from_event(event_fixture(),SUB["merge"],gate.REPO)
            self.assertEqual(d["risk"],"FULL");self.assertIn("added-or-deleted-code",d["reasons"])
            self.assertTrue({w+".yml" for w in risk.SPECIAL}<=set(d["specialized_workflows"]))
        # Symlink or executable mode on an allowlisted leaf or doc expands to FULL.
        for path,bad_mode,expected_tag in ((leaf,"120000","non-regular-file-mode"),
                                           (leaf,"100755","non-regular-file-mode"),
                                           ("docs/note.md","120000","deleted-or-non-regular-doc")):
            def git_mode(*args):
                if args[0]=="rev-parse":return SUB["tree"].encode()
                if args[0]=="--literal-pathspecs":
                    mode="100644" if SUB["base"] in args else bad_mode
                    return f"{mode} blob {'a'*40}\t{path}\0".encode()
                return b""
            with self.subTest(path=path,mode=bad_mode),patch.object(risk.plan,"candidate",return_value=[path]),\
                    patch.object(risk.plan,"git",side_effect=git_mode):
                d=risk.from_event(event_fixture(),SUB["merge"],gate.REPO)
            self.assertEqual(d["risk"],"FULL");self.assertIn(expected_tag,d["reasons"])
        # Deleted doc file expands to FULL instead of LIGHT.
        def git_del(*args):
            if args[0]=="rev-parse":return SUB["tree"].encode()
            if args[0]=="--literal-pathspecs":
                return f"100644 blob {'a'*40}\tdocs/note.md\0".encode() if SUB["base"] in args else b""
            return b""
        with patch.object(risk.plan,"candidate",return_value=["docs/note.md"]),patch.object(risk.plan,"git",side_effect=git_del):
            d=risk.from_event(event_fixture(),SUB["merge"],gate.REPO)
        self.assertEqual(d["risk"],"FULL");self.assertIn("deleted-or-non-regular-doc",d["reasons"])

    def test_pull_request_target_paths_ignore_malformed_glob_and_deleted_fork(self):
        leaf=risk.plan.ACTIVITY+"search/SearchArticleFragment.java"
        wf_map={
            ".github/workflows/prt.yml": b"on:\n  pull_request_target:\n    branches: [main]\n",
            ".github/workflows/ign.yml": b"on:\n  pull_request:\n    paths-ignore: ['docs/**']\n",
            ".github/workflows/badglob.yml": b"on:\n  pull_request:\n    paths: ['../escape.java']\n",
            ".github/workflows/unmatched.yml": b"on:\n  pull_request:\n    paths: ['app/src/main/cpp/**']\n",
        }
        def git(*args):
            if args[0]=="rev-parse":return SUB["tree"].encode()
            if args[0]=="diff":return f"M\0{leaf}\0".encode()
            if args[0]=="--literal-pathspecs":return f"100644 blob {'a'*40}\t{leaf}\0".encode()
            if args[0]=="ls-tree":return b"".join(k.encode()+b"\0" for k in wf_map)
            if args[0]=="show" and args[1]=="-s":return b"ordinary"
            return wf_map[args[-1].split(":",1)[1]]
        with patch.object(risk.plan,"candidate",return_value=[leaf]),patch.object(risk.plan,"git",side_effect=git):
            d=risk.from_event(event_fixture(),SUB["merge"],gate.REPO)
        self.assertEqual(d["risk"],"TARGETED")
        self.assertTrue({"prt.yml","ign.yml","badglob.yml"}<=set(d["specialized_workflows"]))
        self.assertNotIn("unmatched.yml",d["specialized_workflows"])
        deleted_fork=event_fixture();deleted_fork["pull_request"]["head"]["repo"]=None
        with self.assertRaises(ValueError):
            risk.from_event(deleted_fork,SUB["merge"],gate.REPO)

    def test_latest_refuses_newer_red_or_missing_identity(self):
        older=dict(R,id=90);new=dict(R,id=93,conclusion="failure")
        chosen=gate.latest(Source([new,older]),"ci.yml",SUB,STAMP)
        self.assertEqual((chosen["id"],chosen["conclusion"]),(93,"failure"))
        for key,bad in (("head_sha","9"*40),("event","push"),("pull_requests",[]),("path",".github/workflows/local.yml")):
            with self.subTest(key=key),self.assertRaises(gate.Blocked):
                gate.latest(Source([dict(R,**{key:bad})]),"ci.yml",SUB,STAMP)
        self.assertIsNone(gate.latest(Source([dict(R,pull_requests=[{"number":99}])]),"ci.yml",SUB,STAMP))
        for cutoff in [(R["created_at"],True),("2026-12-22T12:01:00Z",True)]:
            with self.assertRaises(gate.Blocked):gate.latest(Source([R]),"ci.yml",SUB,cutoff)
        self.assertEqual(gate.latest(Source([R]),"ci.yml",SUB,(R["created_at"],False)),R)

    def test_draft_stale_and_truncated_remote_history(self):
        class Remote:
            def __init__(self,draft=False,main=SUB["base"],huge=False):self.draft,self.main,self.huge=draft,main,huge
            def get(self,path):
                if path=="pulls/8":
                    pr=event_fixture()["pull_request"]
                    return dict(pr,draft=self.draft,merge_commit_sha=SUB["merge"],created_at=STAMP[0])
                if path=="git/ref/heads/main":return {"object":{"sha":self.main}}
                if self.huge:return [{"event":"other"}]*100
                return [{"event":"ready_for_review","created_at":R["created_at"]}]
        with patch.object(risk,"from_event",return_value={"candidate":SUB}):
            self.assertEqual(gate.snapshot(Remote(),8)[1],(R["created_at"],True))
            for gh in (Remote(draft=True),Remote(main="7"*40),Remote(huge=True)):
                with self.assertRaises(gate.Blocked):gate.snapshot(gh,8)

    def test_failed_skipped_missing_job_step_and_retry(self):
        j=jobspec("example",["exercise","record"]);gate.steps([j],"example",["exercise","record"])
        for jobs in ([],[j,j],[dict(j,status="in_progress")],[dict(j,conclusion="cancelled")],
                     [dict(j,conclusion="failure")],[dict(j,conclusion="skipped")],
                     [dict(j,steps=[])],[dict(j,steps=[dict(j["steps"][0],conclusion="skipped")])]):
            with self.assertRaises(gate.Blocked):gate.steps(jobs,"example",["exercise"])
        class Historic(Source):
            def get(self,path):
                if "/jobs?" in path:
                    return {"total_count":1,"jobs":[dict(j,conclusion="failure" if "/1/" in path else "success")]}
                return super().get(path)
        with patch.object(risk.plan,"git",side_effect=lambda *args:(ROOT/args[-1].split(":")[-1]).read_bytes()):
            for conclusion in ("cancelled","failure","skipped"):
                _,e=gate.observed(Historic([dict(R,conclusion=conclusion)]),{"candidate":SUB},STAMP)
                self.assertEqual(e["standard"]["latest_conclusion"],conclusion)
            _,e=gate.observed(Historic([dict(R,run_attempt=2)]),{"candidate":SUB},STAMP)
            self.assertEqual(e["standard"]["status"],"RETRY_REQUIRES_ORIGINAL_ATTEMPT_REVIEW")
            self.assertEqual([x["unattested_job_states"] for x in e["standard"]["attempts"]],[{"failure":1},{"success":1}])

    def test_build_rehash_and_exact_tree(self):
        items={n:n.encode() for n in gate.APKS}
        receipt={"schema":1,"sha":SUB["merge"],"tree":SUB["tree"],"run_id":str(R["id"]),
                 "attempt":"1","sha256":{n:gate.hashlib.sha256(b).hexdigest() for n,b in items.items()}}
        with archive(dict(items,**{"ci-debug-subject.json":receipt})) as z:gate.build(z,SUB,R)
        for bad in (dict(receipt,tree=SUB["head"]),dict(receipt,attempt="2"),dict(receipt,schema=True),
                    dict(receipt,run_id="97"),dict(receipt,sha256={}),dict(receipt,sha=SUB["base"])):
            with archive(dict(items,**{"ci-debug-subject.json":bad})) as z,self.assertRaises(gate.Blocked):gate.build(z,SUB,R)
        with archive(dict(items,**{gate.APKS[0]:b"another","ci-debug-subject.json":receipt})) as z,self.assertRaises(gate.Blocked):
            gate.build(z,SUB,R)

    def test_raw_junit_and_real_method_contract_not_green_badge(self):
        items=ui_fixture("small-phone")
        with archive(items) as z:self.assertGreater(gate.ui(z,"small-phone",SUB,R)["PASS"],0)
        for key,val in (("commit",SUB["head"]),("evidence_valid",False),("failures",True),("instrumentation_exit",1),
                        ("strict_skip_contract",False),("executed",False),("run_url","an artifact link")):
            bad=deepcopy(items);bad["status.json"][key]=val
            with archive(bad) as z,self.assertRaises(ValueError):gate.ui(z,"small-phone",SUB,R)
        for raw in (b"<testsuite/>",xml(["wrong#green"]),xml(real_contract()["required_methods"][:-1]),
                    b'<testsuite><testcase classname="A" name="a"><skipped/></testcase></testsuite>',
                    b'<!DOCTYPE xml><testsuite/>'):
            with archive(dict(items,**{"TEST-ui-smoke.xml":raw})) as z,self.assertRaises(ValueError):gate.ui(z,"small-phone",SUB,R)

    def test_square_legal_opt_in_only_at_exact_head_and_no_extra_skip(self):
        items=ui_fixture("square-watch");policy=items["method-contract.json"]
        method="com.RobinNotBad.BiliClient.ui.PlayerResumeDeviceTest#roundLiveClockStaysAboveBottomControlsAfterTheyHide"
        cls,m=method.split("#")
        policy["allowed_skips"][method]="Opt-in square Wear visual run selects PlayerResumeDeviceTest; the round-clock assertion requires shape=round."
        raw=items["TEST-ui-smoke.xml"].replace(b"</testsuite>",f'<testcase classname="{cls}" name="{m}"><skipped/></testcase></testsuite>'.encode())
        items["TEST-ui-smoke.xml"]=raw;items["status.json"]["tests"]+=1;items["status.json"]["skipped"]+=1
        with patch.object(risk.plan,"git",return_value=b"note [watch-regression]") as command:
            with archive(items) as z:self.assertEqual(gate.ui(z,"square-watch",SUB,R)["SKIP"],1)
            command.assert_called_once_with("show","-s","--format=%B",SUB["head"])
            for mutation in ("allow-extra","delete-required"):
                bad=deepcopy(items)
                if mutation=="allow-extra":bad["method-contract.json"]["allowed_skips"]["A#bad"]="not reviewed"
                else:bad["method-contract.json"]["required_methods"].pop()
                with archive(bad) as z,self.assertRaisesRegex(gate.Blocked,"METHOD_CONTRACT"):gate.ui(z,"square-watch",SUB,R)
            bad=dict(items,**{"TEST-ui-smoke.xml":raw.replace(m.encode(),b"notThisRoundClock")})
            with archive(bad) as z,self.assertRaises(ValueError):gate.ui(z,"square-watch",SUB,R)
            bad=dict(items);bad.pop("method-contract.json")
            with archive(bad) as z,self.assertRaises(ValueError):gate.ui(z,"square-watch",SUB,R)
        for marker in (b"ordinary commit",b"note-[watch-regression]",b"[watch-regression]-part"):
            with patch.object(risk.plan,"git",return_value=marker),archive(items) as z,self.assertRaisesRegex(gate.Blocked,"METHOD_CONTRACT"):
                gate.ui(z,"square-watch",SUB,R)
        replay=deepcopy(items);replay["status.json"]["commit"]=SUB["head"]
        with patch.object(risk.plan,"git",return_value=b"[watch-regression]"),archive(replay) as z,self.assertRaisesRegex(gate.Blocked,"SUBJECT"):
            gate.ui(z,"square-watch",SUB,R)

    def test_collector_joins_build_job_and_artifacts_not_names(self):
        lane="small-phone";raw={n:n.encode() for n in gate.APKS}
        debug={"schema":1,"sha":SUB["merge"],"tree":SUB["tree"],"run_id":"92","attempt":"1",
               "sha256":{k:gate.hashlib.sha256(v).hexdigest() for k,v in raw.items()}}
        class API(Source):
            def get(self,path):
                if "/jobs?" in path:
                    jobs=[jobspec("规范与环境检查",["环境与仓库自检（6 个只读脚本）"]),
                          jobspec("JVM 单元测试",["执行 JVM 单元测试（含 API19 兼容性守卫）","汇总测试结果（日志 + GitHub Step Summary）"]),
                          jobspec("编译自检（Debug）",["编译 Debug 包 + UI 测试 APK","Record unsigned APK hashes and tested subject (PR only)"]),
                          jobspec("UI 冒烟（小屏手机）",["下载已构建 APK（app + androidTest）","启动 AVD 并执行 UI 冒烟"])]
                    return {"jobs":jobs,"total_count":len(jobs)}
                if "ci.yml/runs" in path:return super().get(path)
                return {"workflow_runs":[],"total_count":0}
            def artifact(self,run,name):
                if name=="Re-BiliTerminal-debug":return archive(dict(raw,**{"ci-debug-subject.json":debug}))
                if name=="unit-test-results":return archive({"test-results/testDebugUnitTest/TEST-Test.xml":xml(["A#x"])})
                if name=="ui-report-small-phone-api26-7":return archive(ui_fixture(lane))
                raise gate.Blocked("MISSING_OR_AMBIGUOUS_ARTIFACT")
        frozen={"candidate":SUB,"standard_profiles":[lane,"square-watch"],"specialized_workflows":["new.yaml"],"cache_pilot_required":True}
        with patch.object(risk.plan,"git",side_effect=lambda *args:(ROOT/args[-1].split(":")[-1]).read_bytes()), \
                patch.object(gate,"snapshot",return_value=(frozen,STAMP)):
            d=gate.audit(API([R]),8);self.assertEqual(d["final_gate"],"INCOMPLETE")
            self.assertFalse(d["merge_authorized"])
            self.assertEqual([d["evidence"][k]["status"] for k in
                 ("debug-build","jvm","small-phone","square-watch","new.yaml","cache-pilot","android-lint-api")],
                 ["APK_HASH_RECEIPT_MATCH_ONLY","JVM_RECEIPTS_ONLY","METHOD_RECEIPTS_VERIFIED_ONLY","MISSING_OR_AMBIGUOUS_JOB",
                  "NOT_RUN","MISSING_OR_AMBIGUOUS_JOB","NOT_ATTESTED"])
            self.assertEqual(d["evidence"]["jvm"]["data"]["coverage"],"PARTIAL_NO_EXPECTED_METHOD_MANIFEST_OR_BUILD_LINK")
            self.assertEqual(d["evidence"]["jvm"]["data"]["observed_terminal_counts"],{"PASS":1})
            self.assertEqual(d["evidence"]["provenance-review"]["status"],"INDEPENDENT_TRANSITIVE_REVIEW_REQUIRED")
            debug["tree"]=SUB["base"]
            with self.assertRaisesRegex(gate.Blocked,"BUILD_SUBJECT_MISMATCH"):gate.audit(API([R]),8)

    def test_legacy_wrong_pair_and_missing_terminal(self):
        subject={"repo":gate.REPO,"base":SUB["base"],"head":SUB["head"],"merge":SUB["merge"],"tree":SUB["tree"],
                 "run":"92","pr":8,"attempt":"1","apks":{"app-debug.apk":"a"*64,"app-debug-androidTest.apk":"b"*64}}
        pair=type("Pair",(),{"source_id":"555","archive_sha256":"c"*64})()
        hand={k:v for k,v in subject.items() if k!="attempt"}
        hand.update(artifact_id="555",artifact_digest="c"*64,artifact_name="legacy-resources-pair-1",
                    producer_attempt="1",device_attempt="1",subject_sha256=gate.hashlib.sha256(gate.legacy.canonical_subject(subject)).hexdigest())
        for cases,why in [({"subject.json":dict(subject,tree="f"*40)},"DIFFERENT_PAIR"),
                          ({"subject.json":subject,"handoff.json":dict(hand,artifact_id="554")},"DIFFERENT_HANDOFF"),
                          ({"subject.json":subject,"handoff.json":hand},"MISSING_OR_AMBIGUOUS_MEMBER")]:
            with archive(cases) as z,self.assertRaisesRegex(gate.Blocked,why):gate.legacy_lane(z,"19",subject,pair)

    def test_legacy_subset_matches_literal_calls_without_visual_claim(self):
        self.assertEqual(set(gate.legacy_inventory()),set(gate.LEGACY_TERMINALS))
        script=(ROOT/"scripts/legacy-resources/device.sh").read_text()
        new=set(gate.legacy_inventory(script+"\nrun_suite additional-suite 100\n"))
        self.assertEqual(new-set(gate.LEGACY_TERMINALS),{("additional-suite","100")})

    def test_cli_never_authorizes_even_after_positive_sample_or_changed_base(self):
        out=StringIO();frozen={"candidate":SUB}
        with patch.object(gate,"snapshot",side_effect=[(frozen,STAMP),({"candidate":dict(SUB,tree="f"*40)},STAMP)]),\
                patch.object(gate,"observed",return_value=(92,{"jvm":{"status":"JVM_RECEIPTS_ONLY"}})),\
                patch.object(sys,"argv",["candidate_audit.py","--pr","8"]),patch("sys.stdout",out):
            self.assertEqual(gate.main(),2)
            self.assertEqual(json.loads(out.getvalue()),{"final_gate":"BLOCKED","reason":"SUBJECT_MOVED_DURING_AUDIT","merge_authorized":False})
        with patch.object(gate,"snapshot",return_value=(frozen,STAMP)),patch.object(gate,"observed",return_value=(92,{})):
            self.assertEqual(gate.audit(None,8)["final_gate"],"INCOMPLETE")


if __name__=="__main__":
    unittest.main()
