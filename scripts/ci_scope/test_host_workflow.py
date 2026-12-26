import os
from pathlib import Path
import shutil
import subprocess
from tempfile import TemporaryDirectory
import unittest

REPO = Path(__file__).resolve().parents[2]
WORKFLOW = ".github/workflows/ci-scope-advisory.yml"


class ValidatorTests(unittest.TestCase):
    def validate(self, name, contents):
        # Exercise the real wrapper as well as the host policy. No Android toolchain.
        with TemporaryDirectory() as d:
            repo = Path(d)
            subprocess.run(["git", "init", "-q", d], check=True)
            dst = repo / name
            dst.parent.mkdir(parents=True)
            dst.write_text(contents)
            for rel in ("scripts/validate-ci.sh", "scripts/ci_scope/host_policy.py"):
                (repo / rel).parent.mkdir(parents=True, exist_ok=True)
                shutil.copy(REPO / rel, repo / rel)
            proc = subprocess.run(["bash", str(repo / "scripts/validate-ci.sh")],
                                  capture_output=True, env=dict(os.environ, PYTHONDONTWRITEBYTECODE="1"))
            return proc.returncode

    def test_advisory_only_at_exact_path(self):
        src = (REPO / WORKFLOW).read_text()
        self.assertEqual(self.validate(WORKFLOW, src), 0)
        self.assertNotEqual(self.validate(".github/workflows/ordinary.yml", src), 0)

    def test_plan_only_runs_for_verified_event(self):
        import yaml
        spec = yaml.load((REPO / WORKFLOW).read_text(), Loader=yaml.BaseLoader)
        identity, job = (spec["jobs"][k] for k in ("identity", "scope"))
        self.assertEqual(identity["outputs"]["status"], "${{ steps.subject.outputs.status }}")
        self.assertEqual(job["needs"], "identity")
        self.assertEqual(job["if"], "needs.identity.outputs.status == 'MATCH'")
        for j in (identity, job):
            self.assertEqual(j["steps"][0]["with"]["ref"], "${{ github.sha }}")
            self.assertNotIn("continue-on-error", j)
            self.assertTrue(all("continue-on-error" not in step for step in j["steps"]))
        self.assertNotIn("status == 'SUPERSEDED'", job["if"])

    def test_watch_preflight_concurrency_is_per_actual_ref(self):
        import yaml
        lane = yaml.load((REPO / ".github/workflows/watch-acceptance.yml").read_text(), Loader=yaml.BaseLoader)
        group = lane["concurrency"]["group"]
        self.assertEqual(group, "watch-acceptance-${{ github.ref }}")
        # Same textual branch name across two repositories or a PR/push pair no
        # longer conflicts; repeated synchronize of the very same PR still does.
        refs = ["refs/pull/10/merge", "refs/pull/20/merge", "refs/heads/audit/watch-acceptance-e95b651"]
        self.assertEqual(len({group.replace("${{ github.ref }}", ref) for ref in refs}), 3)
        self.assertEqual(lane["concurrency"]["cancel-in-progress"], "true")
        self.assertIn("github.event.pull_request.head.repo.full_name == github.repository", lane["jobs"]["build"]["if"])
        self.assertEqual(lane["jobs"]["device"]["needs"], "build")

    def test_reject_mislabeled_host_workflow(self):
        src = (REPO / WORKFLOW).read_text()
        for old, new in (("contents: read", "contents: write"),
                         ("timeout-minutes: 4", "timeout-minutes: 90"),
                         ("python3 -B scripts/ci_scope/plan.py", "./gradlew assembleDebug"),
                         ("persist-credentials: false", "persist-credentials: true"),
                         ("retention-days: 7", "retention-days: 90"),
                         ("contents: read", "contents: read\n  id-token: write"),
                         ("SCOPE_OUTPUT: ", "UNEXPECTED: ${{ secrets.MYTEST }}\n          SCOPE_OUTPUT: ")):
            with self.subTest(new=new):
                self.assertIn(old, src)
                self.assertNotEqual(self.validate(WORKFLOW, src.replace(old, new)), 0)


if __name__ == "__main__":
    unittest.main()
