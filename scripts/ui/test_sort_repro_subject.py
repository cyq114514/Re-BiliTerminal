import copy
import unittest
from sort_repro_subject import EXPECTED, HEAD, REPO, valid, unique


def subject():
    env = dict(EXPECTED, GITHUB_REF="refs/pull/42/merge",
               GITHUB_WORKFLOW_REF=REPO + "/.github/workflows/round-sort-repro.yml@refs/pull/42/merge")
    repo = {"id": 123, "full_name": REPO}
    event = {"action": "opened", "number": 42, "repository": repo,
             "pull_request": {"number": 42, "state": "open",
                              "head": {"ref": HEAD, "repo": repo},
                              "base": {"ref": "main", "repo": repo}}}
    return env, event


class SortReproSubjectTests(unittest.TestCase):
    def test_exact_subject_and_normal_pr_updates(self):
        env, event = subject()
        for action in ("opened", "reopened", "synchronize"):
            self.assertTrue(valid(env, dict(event, action=action)))

    def test_every_env_field_fixed(self):
        env, event = subject()
        for key in env:
            for value in ("", "wrong"):
                with self.subTest(key=key, value=value):
                    self.assertFalse(valid(dict(env, **{key: value}), event))
        self.assertFalse(valid(dict(env, GITHUB_HEAD_REF="ci/round-sort-repro-r3-20270102"), event))
        self.assertFalse(valid(dict(env, GITHUB_JOB="ui-smoke"), event))
        self.assertFalse(valid(dict(env, UI_API="26"), event))
        self.assertFalse(valid(dict(env, UI_ARCH="arm64-v8a"), event))
        self.assertFalse(valid(dict(env, UI_SHAPE="square"), event))

    def test_event_fork_mismatch_and_malformed(self):
        env, event = subject()
        for path, value in [
            (("action",), "closed"), (("number",), 43),
            (("pull_request", "number"), 43), (("pull_request", "state"), "closed"),
            (("pull_request", "head", "ref"), "other"),
            (("pull_request", "base", "ref"), "dev"),
            (("pull_request", "head", "repo"), {"id": 124, "full_name": "fork/repo"}),
            (("pull_request", "head", "repo"), {"id": 124, "full_name": REPO}),
            (("pull_request", "base", "repo"), None),
        ]:
            with self.subTest(path=path, value=value):
                changed = copy.deepcopy(event)
                node = changed
                for component in path[:-1]:
                    node = node[component]
                node[path[-1]] = value
                self.assertFalse(valid(env, changed))
        self.assertFalse(valid(env, {}))
        with self.assertRaises(ValueError):
            unique([("number", 42), ("number", 43)])
