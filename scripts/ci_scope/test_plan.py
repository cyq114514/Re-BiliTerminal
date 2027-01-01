import json
import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest
from unittest.mock import patch

import plan


class ScopeTests(unittest.TestCase):
    def test_small_paths(self):
        self.assertEqual(set(plan.scope(["docs/usage.md"])[1]), plan.L1)
        self.assertEqual(set(plan.scope(["site/assets/app.js"])[1]), plan.L1 | {"site-checks"})
        self.assertIn("social-reply", plan.scope([plan.ACTIVITY + "reply/ReplyActivity.java"])[1])
        self.assertNotIn("player-media", plan.scope([plan.ACTIVITY + "reply/ReplyActivity.java"])[1])

    def test_expand_for_indirect_or_unknown_changes(self):
        for f in (".github/workflows/ci.yml", "AGENTS.md", "app/AGENTS.md",
                  "docs/AGENTS.md", "docs/ops/AGENTS.md", "docs/agents.md",
                  "site/AGENTS.md", "netlify/AGENTS.md", "docs/CONTRIBUTING.md",
                  "DESIGN.md", "CODENAMES.md", "docs/ci-visual-contract.md",
                  "docs/CI-VISUAL-CONTRACT.MD",
                  "docs/development/ci.md", "docs/development/testing.md", "docs/DEVELOPMENT/workflow.md",
                  "UNKNOWN.md", "app/build.gradle", "settings.gradle.kts", "app/proguard-rules.pro",
                  "app/src/debug/AndroidManifest.xml", "app/src/androidTest/AndroidManifest.xml",
                  "scripts/ci_scope/risk.py", "scripts/ci_verdict/verdict.py",
                  plan.ACTIVITY + "reply/ReplyFragment.java",
                  plan.APP + "BiliTerminal.java", plan.APP + "util/Configuration.java",
                  plan.APP + "service/DownloadService.java", plan.ACTIVITY + "DownloadActivity.java",
                  plan.APP + "util/AudioCacheWriteBoundary.java", plan.APP + "util/GlideImageCacheCleaner.java",
                  "future/new-module.py"):
            with self.subTest(f=f):
                reasons, suites = plan.scope([f])
                self.assertEqual(set(suites), plan.ALL)
                if f in ("docs/AGENTS.md", "docs/ops/AGENTS.md", "docs/agents.md",
                         "site/AGENTS.md", "netlify/AGENTS.md", "docs/CONTRIBUTING.md",
                         "docs/ci-visual-contract.md", "docs/CI-VISUAL-CONTRACT.MD",
                         "docs/development/ci.md", "docs/development/testing.md", "docs/DEVELOPMENT/workflow.md",
                         "scripts/ci_scope/risk.py", "scripts/ci_verdict/verdict.py"):
                    self.assertEqual(reasons, ["ci-or-governance"])
        self.assertEqual(set(plan.scope([])[1]), plan.ALL)
        for name in (plan.APP + "service/DashPlaybackProxy.java", "ijkplayer-java/changed.cc",
                     plan.APP + "service/AudioPlayerService.java", plan.APP + "util/IjkBackend.java",
                     plan.ACTIVITY + "video/local/LocalPlaybackPosition.java"):
            with self.subTest(media=name):
                self.assertEqual(plan.path_scope(name)[0], "media")
                self.assertTrue(plan.MEDIA.issubset(plan.scope([name])[1]))
        self.assertEqual(plan.path_scope(plan.APP + "service/DownloadService.java")[0], "cache-download")
        self.assertEqual(plan.path_scope("docs/development/ci.md")[0], "ci-or-governance")
        self.assertEqual(plan.path_scope("docs/AGENTS.md")[0], "ci-or-governance")

    def test_scope_evidence_map_is_complete_planning_only_and_honest(self):
        self.assertEqual(set(plan.SCOPE_EVIDENCE), set(plan.ALL))
        valid_status = {"PLANNED_AUTOMATED_PARTIAL", "PLANNED_METADATA_ONLY", "UNAUTOMATED_MANUAL_REQUIRED"}
        for name, spec in plan.SCOPE_EVIDENCE.items():
            with self.subTest(scope=name):
                self.assertEqual(set(spec), {"execution_status", "automation_status",
                                             "workflows", "lanes", "required_receipts"})
                self.assertEqual(spec["execution_status"], "NOT_RUN")
                self.assertIn(spec["automation_status"], valid_status)
                self.assertTrue(spec["workflows"] and spec["lanes"] and spec["required_receipts"])
        for manual_scope in ("android-lint-api", "live-routes", "player-performance", "unsigned-release"):
            self.assertEqual(plan.SCOPE_EVIDENCE[manual_scope]["automation_status"],
                             "UNAUTOMATED_MANUAL_REQUIRED")

    def test_ambiguous_or_traversal_paths_fail_closed(self):
        for bad in ("", "/docs/usage.md", "docs/", "docs//usage.md", "docs/./usage.md",
                    "docs/../AGENTS.md", "docs/sub/../ci-visual-contract.md",
                    "site/../app/build.gradle",
                    plan.ACTIVITY + "search/../../util/NetWorkUtil.java",
                    "docs\\..\\AGENTS.md", "docs/a\nb.md", "docs/a\x00b.md", "docs/a\x7fb.md"):
            with self.subTest(bad=bad):
                reasons, suites = plan.scope([bad])
                self.assertEqual(reasons, ["ambiguous-path"])
                self.assertEqual(set(suites), plan.ALL)

    def test_never_reports_untested_suites_as_passing(self):
        for paths in ([], ["site/index.html"], ["docs/使用.md", "new/test"]):
            result = plan.manifest("a"*40, "b"*40, "c"*40, paths)
            self.assertEqual(result["changed_paths_count"], len(paths))
            self.assertEqual(result["mode"], "advisory")
            self.assertEqual({s["status"] for s in result["planned_suites"]}, {"NOT_RUN"})
            self.assertEqual(len(result["planned_suites"]), len(plan.scope(paths)[1]))
            self.assertEqual(set(result["advisory_domain_evidence"]), set(plan.scope(paths)[1]))
            self.assertTrue(all(v["execution_status"] == "NOT_RUN"
                                for v in result["advisory_domain_evidence"].values()))
            self.assertNotIn("required_evidence", result)
        with self.assertRaises(ValueError):
            plan.candidate("", "b"*40, "c"*40)

    def test_shallow_stale_event_stops_before_diff_with_identity_report(self):
        with TemporaryDirectory() as d:
            root, remote, clone = Path(d), Path(d) / "repo", Path(d) / "pr"
            remote.mkdir()
            def git(at, *args):
                return subprocess.check_output(["git", "-C", str(at), *args], stderr=subprocess.PIPE).decode().strip()
            git(remote, "init", "-q", "-b", "main")
            git(remote, "config", "user.name", "CI")
            git(remote, "config", "user.email", "ci@invalid.example")
            git(remote, "config", "commit.gpgsign", "false")
            git(remote, "commit", "--allow-empty", "-qm", "old base")
            old = git(remote, "rev-parse", "HEAD")
            git(remote, "switch", "-qc", "topic")
            (remote / "topic").touch()
            git(remote, "add", "topic"); git(remote, "commit", "-qm", "topic")
            head = git(remote, "rev-parse", "HEAD")
            git(remote, "switch", "-q", "main")
            (remote / "base-only").touch()
            git(remote, "add", "base-only"); git(remote, "commit", "-qm", "new base")
            base = git(remote, "rev-parse", "HEAD")
            git(remote, "switch", "-qc", "candidate")
            git(remote, "merge", "--no-ff", "-qm", "merge", "topic")
            merge = git(remote, "rev-parse", "HEAD")
            git(root, "clone", "--depth=2", "-b", "candidate", remote.as_uri(), str(clone))
            self.assertNotEqual(subprocess.run(["git", "-C", str(clone), "cat-file", "-e", old],
                                               capture_output=True).returncode, 0)
            def preflight(event_base, event_head=head, event_merge=merge):
                output = root / "outputs"
                output.write_text("")
                env = dict(os.environ, BASE_SHA=event_base, HEAD_SHA=event_head, GITHUB_SHA=event_merge,
                           GITHUB_OUTPUT=str(output), SUBJECT_OUTPUT=str(root / "subject.json"),
                           GITHUB_STEP_SUMMARY=str(root / "summary"))
                run = subprocess.run([sys.executable, "-B", str(Path(plan.__file__).resolve()), "--check-subject"],
                                     cwd=clone, env=env, capture_output=True)
                data = json.loads((root / "subject.json").read_text())
                self.assertEqual(output.read_text(), "status=" + data["status"] + "\n")
                self.assertIs(data["merge_authorized"], False)
                self.assertEqual(data["checks"], "NOT_RUN")
                return run.returncode, data
            rc, result = preflight(old)
            self.assertEqual(rc, 0)
            self.assertEqual((result["status"], result["event_base"], result["actual_base"], result["observed_main"]),
                             ("SUPERSEDED", old, base, base))
            self.assertIn("NOT_RUN", (root / "summary").read_text())
            self.assertEqual(preflight(base)[1]["status"], "MATCH")
            git(remote, "switch", "-q", "main")
            git(remote, "commit", "--allow-empty", "-qm", "advance main again")
            # Frozen event exactly matches, regardless of when the runner picked it up.
            self.assertEqual(preflight(base)[1]["status"], "MATCH")
            # Wrong checkout, head, unrelated (but real) object, or malformed pair is NEVER stale.
            for triple in [(base, head, "1"*40), (base, old, merge), (head, base, merge),
                           (base, base, merge), ("1"*40, head, merge), ("bad", head, merge)]:
                with self.subTest(triple=triple):
                    rc, result = preflight(*triple)
                    self.assertNotEqual(rc, 0)
                    self.assertEqual(result["status"], "UNVERIFIABLE")
            git(clone, "remote", "remove", "origin")
            self.assertEqual(preflight(base)[1]["status"], "MATCH")
            rc, result = preflight(old)
            self.assertNotEqual(rc, 0)
            self.assertEqual(result["status"], "UNVERIFIABLE")

    def test_merge_candidate_rename_deletion_and_unusual_filenames(self):
        with TemporaryDirectory() as tmp:
            # Divergent parents and a real two-parent merge, no remote or production I/O.
            def git(*args):
                return subprocess.check_output(["git", "-C", tmp, *args], stderr=subprocess.PIPE).strip().decode()
            git("init", "-q", "-b", "base")
            git("config", "user.name", "CI fixture")
            git("config", "user.email", "ci@invalid.example")
            git("config", "commit.gpgsign", "false")
            root = Path(tmp)
            player = plan.APP + "service/DashPlaybackProxy.java"
            (root / player).parent.mkdir(parents=True)
            (root / player).write_text("fixture")
            (root / "removed.file").touch()
            git("add", "-A"); git("commit", "-qm", "initial")
            git("switch", "-qc", "topic")
            new = "docs/文档\n换行.md"
            (root / new).parent.mkdir()
            (root / player).rename(root / new)
            (root / "removed.file").unlink()
            git("add", "-A"); git("commit", "-qm", "rename and delete")
            head_sha = git("rev-parse", "HEAD")
            git("switch", "-q", "base")
            (root / "base-only.txt").touch()
            git("add", "-A"); git("commit", "-qm", "concurrent base")
            base_sha = git("rev-parse", "HEAD")
            git("merge", "--no-ff", "-qm", "candidate", "topic")
            merge_sha = git("rev-parse", "HEAD")
            cwd = os.getcwd()
            try:
                os.chdir(tmp)
                self.assertCountEqual(plan.candidate(base_sha, head_sha, merge_sha), [player, new, "removed.file"])
                for triple in ((head_sha, base_sha, merge_sha), (base_sha, head_sha, head_sha)):
                    with self.assertRaises(ValueError):
                        plan.candidate(*triple)
                env = {"BASE_SHA": base_sha, "HEAD_SHA": head_sha, "GITHUB_SHA": merge_sha,
                       "WHITESPACE_OUTCOME": "success", "LINKS_OUTCOME": "skipped", "SELFTEST_OUTCOME": "failure",
                       "GITHUB_STEP_SUMMARY": str(root / "summary"), "SCOPE_OUTPUT": str(root / "scope.json")}
                with patch.dict(os.environ, env):
                    plan.main()
                data = json.loads((root / "scope.json").read_text())
                self.assertEqual(data["subject"], {"base_sha":base_sha, "head_sha":head_sha, "merge_sha":merge_sha})
                self.assertEqual(data["observed_host_checks"], {"diff-whitespace": "PASS",
                                 "markdown-relative-links": "NOT_VERIFIED", "classifier-and-policy-selftests": "NOT_VERIFIED"})
                self.assertNotIn(new, (root / "summary").read_text())
            finally:
                os.chdir(cwd)


if __name__ == "__main__":
    unittest.main()
