"""Host contract-selection tests; does not run an Android test."""
import json
import os
from pathlib import Path
import runpy
import sys
import unittest
from unittest import mock
from contextlib import redirect_stdout
from io import StringIO

UI = Path(__file__).resolve().parent
sys.path.insert(0, str(UI / "contracts"))
from standard import LANES, select

REPO = "owner/example"
ENV = {"GITHUB_ACTIONS": "true", "GITHUB_REPOSITORY": REPO,
       "GITHUB_WORKFLOW_REF": REPO + "/.github/workflows/ci.yml@refs/pull/1/merge"}
PKG = "com.RobinNotBad.BiliClient.ui."


def device(name):
    sdk, target, arch, profile, shape, watch = LANES[name]
    return dict(device_id=name, api=sdk, sdk=sdk, target=target, arch=arch,
                profile=profile, round=shape, characteristics="emulator,nosdcard,watch" if watch else "emulator")


class StandardContracts(unittest.TestCase):
    def test_matrix_and_contracts_cover_each_other(self):
        with mock.patch.dict(os.environ, {"EVENT_NAME": "schedule"}, clear=True), \
                mock.patch.object(sys, "argv", ["prepare-matrix.py"]), redirect_stdout(StringIO()):
            matrix = runpy.run_path(str(UI / "prepare-matrix.py"))["DEVICES"]
        self.assertEqual(set(matrix), set(LANES))
        contracts = set()
        for name, row in matrix.items():
            with self.subTest(name=name):
                meta = device(name)
                meta.update({key: row[key] for key in ("api", "target", "arch", "profile", "round")})
                path = select(meta, ENV)
                contracts.add(path.name)
                policy = json.loads(path.read_text(encoding="utf-8"))
                self.assertEqual(1, policy["version"])
                self.assertIn(PKG + "P2LifecycleDeviceTest#movieSearchTabFollowsBangumiAndOpensMovieResults",
                              policy["required_methods"])
                rotation = PKG + "UiSmokeTest#rotationSmoke"
                self.assertIn(rotation, policy["allowed_skips"] if "watch" in name else policy["required_methods"])
                self.assertNotIn(rotation, policy["required_methods"] if "watch" in name else policy["allowed_skips"])
                self.assertFalse(set(policy["required_methods"]) & set(policy["allowed_skips"]))
        self.assertEqual(contracts, {p.name for p in (UI / "contracts").glob("*.json")})

    def test_wrong_or_unclassified_identity_is_not_a_local_fallback(self):
        for key, bad in [("device_id", "other"), ("sdk", "19"), ("api", "19"), ("profile", "pixel_2"),
                         ("target", "default"), ("arch", "arm64-v8a"), ("round", "0"),
                         ("characteristics", "emulator")]:
            with self.subTest(key=key), self.assertRaises(ValueError):
                select(dict(device("round-watch"), **{key: bad}), ENV)
        for change in ({"GITHUB_WORKFLOW_REF": ""}, {"GITHUB_REPOSITORY": ""},
                       {"GITHUB_WORKFLOW_REF": REPO + "/.github/workflows/other.yml@refs/heads/main"},
                       {"GITHUB_WORKFLOW_REF": "other/repo/.github/workflows/ci.yml@refs/heads/main"}):
            with self.subTest(change=change), self.assertRaises(ValueError):
                select(device("small-phone"), dict(ENV, **change))

    def test_local_and_explicit_legacy_run_keep_their_separate_contract(self):
        self.assertIsNone(select({}, {}))
        legacy = dict(ENV, GITHUB_WORKFLOW_REF=REPO + "/.github/workflows/watch-acceptance.yml@refs/heads/main")
        with self.assertRaises(ValueError):
            select({}, legacy)
        self.assertIsNone(select({}, dict(legacy, UI_ACCEPTANCE_RUN="true")))
        with self.assertRaises(ValueError):
            select(dict(device("small-phone"), device_id="wrong"), dict(ENV, UI_ACCEPTANCE_RUN="true"))


if __name__ == "__main__":
    unittest.main()
