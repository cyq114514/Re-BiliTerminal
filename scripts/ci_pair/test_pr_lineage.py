"""Real shallow merge objects and bounded trusted-history proof controls.

The public fetch itself is mocked; hosted GitHub evidence remains NOT_RUN.
"""
import copy
import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest import mock

import pr_lineage as lining
import apk_pair as pair


class VerifiedStaleTests(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.repo = Path(self.tmp.name) / "source"
        self.repo.mkdir()
        self.run_git(self.repo, "init", "-q")
        self.run_git(self.repo, "config", "user.name", "CI fixture")
        self.run_git(self.repo, "config", "user.email", "ci@invalid.test")
        self.run_git(self.repo, "commit", "--allow-empty", "-qm", "event base")
        self.old = self.run_git(self.repo, "rev-parse", "HEAD")
        self.tree = self.run_git(self.repo, "rev-parse", "HEAD^{tree}")
        self.head = self.run_git(self.repo, "commit-tree", self.tree, "-p", self.old, "-m", "event PR head")
        self.actual = self.run_git(self.repo, "commit-tree", self.tree, "-p", self.old, "-m", "advanced actual base")
        self.merge = self.run_git(self.repo, "commit-tree", self.tree, "-p", self.actual, "-p", self.head, "-m", "synthetic merge")
        self.run_git(self.repo, "update-ref", "refs/heads/fixture", self.merge)
        self.root = Path(self.tmp.name) / "shallow"
        self.run_git(Path(self.tmp.name), "clone", "-q", "--depth=1", "--branch", "fixture",
                     self.repo.as_uri(), str(self.root))
        self.run_git(self.root, "remote", "set-url", "origin", "https://github.com/" + lining.REPO)
        self.assertEqual(self.run_git(self.root, "rev-parse", "--is-shallow-repository"), "true")
        self.assertEqual(self.run_git(self.root, "show", "-s", "--format=%P", "HEAD"), "")
        self.parents = [self.actual, self.head]
        repo = {"full_name": lining.REPO, "id": lining.REPO_ID}
        self.event = {"action": "synchronize", "number": 377, "repository": repo,
                      "pull_request": {"number": 377, "base": {"sha": self.old, "ref": "main", "repo": repo},
                                       "head": {"sha": self.head, "repo": {"id": 999}}}}
        self.env = {"GITHUB_ACTIONS": "true", "RUNNER_ENVIRONMENT": "github-hosted",
                    "GITHUB_EVENT_NAME": "pull_request", "GITHUB_SERVER_URL": "https://github.com",
                    "GITHUB_REPOSITORY": lining.REPO, "GITHUB_REPOSITORY_ID": str(lining.REPO_ID),
                    "GITHUB_REF": "refs/pull/377/merge", "GITHUB_SHA": self.merge,
                    "GITHUB_RUN_ID": "1001"}
        self.expected = {"identity": "VERIFIED_STALE_BASE", "event_base": self.old,
                         "actual_base": self.actual, "event_head": self.head, "tested_merge": self.merge,
                         "merge_authorized": False}

    @staticmethod
    def run_git(root, *args):
        return subprocess.check_output(["git", *args], cwd=root, stderr=subprocess.DEVNULL,
                                       timeout=10).decode("ascii").strip()

    def proof(self, **changes):
        inputs = {"root": self.root, "env": self.env, "event": self.event,
                  "merge": self.merge, "tree": self.tree, "parents": self.parents}
        return lining.verified_stale(**dict(inputs, **changes))

    def test_actual_raw_merge_proof_and_independent_later_main(self):
        self.assertEqual(lining.raw_identity(self.root), (self.merge, self.tree, self.parents))
        # Producer and consumer may observe a newer real main independently.
        with mock.patch.object(lining, "main_history", side_effect=[
                [self.actual, self.old], ["f" * 40, self.actual, self.old]]) as proof:
            self.assertEqual(self.proof(), self.expected)
            self.assertEqual(self.proof(), self.expected)
            self.assertEqual(proof.call_count, 2)
        # Fresh event receipts take the pre-existing exact path; stale proof
        # cannot be used to reinterpret an exact event.
        event = copy.deepcopy(self.event)
        event["pull_request"]["base"]["sha"] = self.actual
        with self.assertRaises(ValueError):
            self.proof(event=event)

    def test_unknown_stale_or_wrong_base_and_parent_order_fail_closed(self):
        for history in ([], [self.old], [self.actual], [self.old, self.actual],
                        [self.actual, self.old, self.old], ["x" * 40, self.actual, self.old],
                        ["0" * 40, self.actual, self.old],
                        [f"{n+1:040x}" for n in range(63)] + [self.actual, self.old]):
            with self.subTest(history=history), mock.patch.object(lining, "main_history", return_value=history):
                with self.assertRaises(ValueError):
                    self.proof()
        for parents in ([self.head, self.actual], [self.old, self.head],
                        [self.actual, self.old], [self.actual, self.head, self.old],
                        [self.head, self.head], [self.actual, self.head.upper()]):
            with self.subTest(parents=parents), self.assertRaises(ValueError):
                self.proof(parents=parents)
        for kw in ({"merge": self.old}, {"tree": "a" * 40}):
            with self.subTest(kw=kw), self.assertRaises(ValueError):
                self.proof(**kw)
        # Actual checkout no longer the tested merge.
        other = self.run_git(self.repo, "commit-tree", self.tree, "-p", self.actual, "-p", self.head, "-m", "other merge")
        self.run_git(self.repo, "update-ref", "refs/heads/other", other)
        self.run_git(self.root, "fetch", "-q", "--depth=1", self.repo.as_uri(), "refs/heads/other")
        self.run_git(self.root, "checkout", "-q", "--detach", "FETCH_HEAD")
        with mock.patch.object(lining, "main_history", return_value=[self.actual, self.old]), self.assertRaises(ValueError):
            self.proof()

    def test_wrong_environment_payload_origin_and_fetch_failure(self):
        for field, wrong in (("GITHUB_ACTIONS", "false"), ("RUNNER_ENVIRONMENT", "self-hosted"),
                             ("GITHUB_EVENT_NAME", "pull_request_target"), ("GITHUB_SERVER_URL", "https://other.invalid"),
                             ("GITHUB_REPOSITORY", "other/repo"), ("GITHUB_REPOSITORY_ID", "99"),
                             ("GITHUB_REF", "refs/pull/378/merge"), ("GITHUB_SHA", self.actual)):
            with self.subTest(field=field), self.assertRaises(ValueError):
                self.proof(env=dict(self.env, **{field: wrong}))
        for path, wrong in ((("action",), "closed"), (("number",), True),
                            (("pull_request", "number"), 378),
                            (("repository", "id"), "1367321164"),
                            (("pull_request", "base", "repo", "full_name"), "other/repo"),
                            (("pull_request", "base", "ref"), "dev"),
                            (("pull_request", "base", "sha"), self.head),
                            (("pull_request", "head", "sha"), self.actual),
                            (("pull_request", "head", "repo", "id"), True)):
            event = copy.deepcopy(self.event)
            p = event
            for key in path[:-1]:
                p = p[key]
            p[path[-1]] = wrong
            with self.subTest(path=path), self.assertRaises(ValueError):
                self.proof(event=event)
        for error in (subprocess.TimeoutExpired("fetch", 20),
                      subprocess.CalledProcessError(128, "fetch", output=b"must not leak"),
                      OSError("must not leak")):
            with mock.patch.object(lining, "main_history", side_effect=error), self.assertRaisesRegex(
                    ValueError, "^unverified stale PR merge identity$"):
                self.proof()
        self.run_git(self.root, "remote", "set-url", "origin", self.repo.as_uri())
        with mock.patch.object(lining, "main_history", return_value=[self.actual, self.old]) as p:
            with self.assertRaises(ValueError):
                self.proof()
            p.assert_not_called()

    def test_checkout_drift_during_proof_and_bounded_fetch(self):
        with mock.patch.object(lining, "raw_identity", side_effect=[
                (self.merge, self.tree, self.parents), (self.old, self.tree, self.parents)]), \
                mock.patch.object(lining, "main_history", return_value=[self.actual, self.old]), self.assertRaises(ValueError):
            self.proof()
        with mock.patch.object(lining.subprocess, "run") as run, mock.patch.object(
                lining, "git", return_value=f"{self.actual}\n{self.old}") as history:
            self.assertEqual(lining.main_history(self.root), [self.actual, self.old])
            run.assert_called_once()
            args, kwargs = run.call_args
            self.assertEqual(args[0], ["git", "fetch", "--quiet", "--no-tags", "--no-recurse-submodules",
                                      "--depth=64", "origin", "refs/heads/main"])
            self.assertEqual((kwargs["timeout"], kwargs["check"], kwargs["cwd"], kwargs["env"]["GIT_TERMINAL_PROMPT"]),
                             (20, True, self.root, "0"))
            history.assert_called_once_with(self.root, "rev-list", "--first-parent", "--max-count=64", "FETCH_HEAD")

    def test_bounded_fetch_reads_real_local_history_without_changing_checkout(self):
        # Test the exact fetch/rev-list command against an actual shallow clone.
        # This local file origin cannot satisfy the hosted trusted-origin gate.
        self.run_git(self.repo, "update-ref", "refs/heads/main", self.actual)
        self.run_git(self.root, "remote", "set-url", "origin", self.repo.as_uri())
        self.assertEqual(lining.main_history(self.root), [self.actual, self.old])
        self.assertEqual(lining.raw_identity(self.root), (self.merge, self.tree, self.parents))
        self.assertEqual(self.run_git(self.root, "status", "--porcelain", "--untracked-files=no"), "")
        with self.assertRaises(ValueError):
            self.proof()

    def test_pair_source_recomputes_stale_proof_keeps_pinned_settings_baseline(self):
        eventfile = Path(self.tmp.name) / "event.json"
        eventfile.write_text(json.dumps(self.event))
        for workflow in (".github/workflows/settings-acceptance.yml", ".github/workflows/recommend-card-layout.yml"):
            env = dict(self.env, GITHUB_EVENT_PATH=str(eventfile),
                       GITHUB_WORKFLOW_REF=lining.REPO + "/" + workflow + "@" + self.env["GITHUB_REF"])
            profile = pair.PROFILES[workflow]
            with mock.patch.object(lining, "main_history", side_effect=[
                    [self.actual, self.old], ["f" * 40, self.actual, self.old]]) as p:
                producer = pair.source(self.root, env, profile)
                consumer = pair.source(self.root, env, profile)
                self.assertEqual(producer, consumer)
                self.assertEqual((producer["parents"], producer["lineage"]), (self.parents, self.expected))
                self.assertEqual(p.call_count, 2)
            with mock.patch.object(lining, "main_history", return_value=[self.actual]), self.assertRaises(ValueError):
                pair.source(self.root, env, profile)
        self.assertEqual(pair.PROFILES[".github/workflows/settings-acceptance.yml"]["baseline"]["commit"],
                         "96639cf3d23511f7e0d00e52bd915c3e72e4b0ad")
