"""Host contract-selection tests; does not run an Android test."""
import json
import os
from pathlib import Path
import runpy
import subprocess
import sys
import unittest
import xml.etree.ElementTree as ET
from unittest import mock
from contextlib import redirect_stdout
from io import StringIO

UI = Path(__file__).resolve().parent
sys.path.insert(0, str(UI / "contracts"))
from standard import LANES, materialize, select
from tempfile import TemporaryDirectory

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

    def test_recent_regressions_must_run_on_their_measured_lanes(self):
        for lane in LANES:
            with self.subTest(lane=lane):
                policy = json.loads(select(device(lane), ENV).read_text())
                required = set(policy["required_methods"])
                shared = {PKG + "UiSmokeTest#" + name for name in (
                    "replyComposerEntryByTouch", "honestCommentCountOnNormalPaging",
                    "commentReadDenialStopsAlternateRequests",
                    "commentPreferenceSwitchesAreRealAndIndependent",
                    "legacyCommentPagingUsesSelectedGenerationAndStopsOnDenial",
                    "favoriteSubscriptionCardScrollsAndOpens",
                    "watchLaterMenuOptionsAreReachable", "watchLaterMenuRetiresOnlyRemovedItem",
                    "crownPagingRespectsTheOwnedListAndInitialLoad",
                    "notificationSettingsOptInViaActualTouch", "settingsHomeLayoutUsesActualSearchAndTouch",
                    "playerMoreSortViaActualSettingsAndDrag",
                    "settingsCrownAdjustsOnlyFocusedSoftwareGain",
                    "switchingEpisodeNeverWritesToPreviousCommentTarget",
                    "defaultGridRefreshesAccountOwnedBadges", "legacyMenuRefreshesAccountOwnedBadges")}
                self.assertLessEqual(shared, required)
                self.assertLessEqual({PKG + "HiwearAnnouncementDeviceTest#manualReadOnlySquareAtNormalScale",
                                      PKG + "HiwearAnnouncementDeviceTest#manualReadOnlyRoundAtHighScale"}, required)
                self.assertLessEqual({PKG + "HiwearAccountDeviceTest#explicitAccountAttachmentSquareNormal",
                                      PKG + "HiwearAccountDeviceTest#explicitAccountAttachmentRoundHigh"}, required)
                self.assertEqual(PKG + "HiwearProfileLoginDeviceTest#profileModalLoginAndResumeThroughRealViews" in required,
                                 lane == "round-watch")
                self.assertLessEqual({PKG + "RotarySensitivityDeviceTest#" + method for method in (
                    "selectedDetailAndCommentTabsUseOwnSensitivityAndNeverScrollHiddenSibling",
                    "sensitivityFieldsAcceptRealTouchAndEditsAtNormalAndHighScale")}, required)
                self.assertEqual(PKG + "PlayerResumeDeviceTest#liveChatContinuesAcrossHeartbeatAndReconnect" in required,
                                 lane in ("round-watch", "small-phone"))
                self.assertEqual(PKG + "PrivateNicknameDeviceTest#longNicknameMovesWithoutEllipsisAndRebindResets" in required,
                                 lane == "round-watch")

    def test_home_editor_must_execute_in_every_standard_report(self):
        editor = PKG + "UiSmokeTest#settingsHomeLayoutUsesActualSearchAndTouch"
        for lane in LANES:
            with TemporaryDirectory() as tmp:
                report = Path(tmp)
                contract = materialize(device(lane), ENV, False, report / "policy.json")
                policy = json.loads(contract.read_text(encoding="utf-8"))
                self.assertIn(editor, policy["required_methods"])
                self.assertNotIn(editor, policy["allowed_skips"])
                for outcome in ("pass", "missing", "skipped"):
                    with self.subTest(lane=lane, outcome=outcome):
                        # Synthetic replay: satisfy every unrelated required method and include all
                        # pre-existing permitted skips. Change only the new editor method's evidence.
                        suite = ET.Element("testsuite")
                        skipped = 0
                        for method in policy["required_methods"] + list(policy["allowed_skips"]):
                            if method == editor and outcome == "missing":
                                continue
                            cls, name = method.split("#")
                            row = ET.SubElement(suite, "testcase", classname=cls, name=name, time="0.01")
                            if method in policy["allowed_skips"] or (method == editor and outcome == "skipped"):
                                ET.SubElement(row, "skipped")
                                skipped += 1
                        suite.set("tests", str(len(suite)))
                        suite.set("failures", "0")
                        suite.set("errors", "0")
                        suite.set("skipped", str(skipped))
                        ET.ElementTree(suite).write(report / "TEST-ui-smoke.xml", encoding="utf-8")
                        proc = subprocess.run([sys.executable, "-B", str(UI / "make-report.py"),
                                               "--report-dir", str(report), "--device-id", lane,
                                               "--contract", str(contract)],
                                              capture_output=True, text=True)
                        status = json.loads((report / "status.json").read_text(encoding="utf-8"))
                        self.assertTrue(status["counts_known"])
                        self.assertEqual(status["executed"], len(suite) - skipped)
                        if outcome == "pass":
                            self.assertEqual(proc.returncode, 0, proc.stdout + proc.stderr)
                            self.assertEqual(status["result"], "PASS")
                            self.assertTrue(status["evidence_valid"])
                        else:
                            self.assertEqual(proc.returncode, 2, proc.stdout + proc.stderr)
                            self.assertEqual(status["result"], "INFRA_FAILED")
                            self.assertFalse(status["evidence_valid"])
                            self.assertIn("methods not executed: " + editor, status["infra_reason"])
                            if outcome == "skipped":
                                self.assertIn("unapproved skips: " + editor, status["infra_reason"])
                                self.assertIn(editor, status["skipped_methods"])

    def test_dynamic_compose_picker_is_required_in_standard_round_wear_only(self):
        picker = {PKG + "BuiltinImagePickerDeviceTest#returnsLocalSingleAndMultipleImagesWithoutASystemPicker",
                  PKG + "BuiltinImagePickerDeviceTest#dynamicComposeKeepsRealPickedImagesAfterRecreation"}
        for lane in LANES:
            required = set(json.loads(select(device(lane), ENV).read_text())["required_methods"])
            self.assertEqual(required & picker, picker if lane == "round-watch" else set())
        # Execute just the existing selector block, not adb or a new emulator.
        source = (UI / "run-on-device.sh").read_text(encoding="utf-8")
        start = source.index('if [[ "$WATCH_VISUAL_AUDIT" == true ]]; then\n    TEST_CLASSES+=(WatchVisualAuditDeviceTest)')
        end = source.index("\n# 在同一轮模拟器", start)
        body = "set -eu; TEST_CLASSES=(); TEST_ARGS=();\n" + source[start:end] + '\nprintf "%s\\n" "${TEST_CLASSES[@]}"'
        cases = [
            ("false", "contract.json", "round-watch", "30", 1),
            ("false", "", "round-watch", "30", 0),
            ("false", "contract.json", "small-phone", "26", 0),
            ("false", "contract.json", "square-watch", "30", 0),
            ("true", "contract.json", "round-watch", "30", 1),
            ("true", "contract.json", "square-watch", "30", 1),
            ("true", "", "round-watch", "28", 0),
        ]
        for audit, contract, lane, api, expected in cases:
            with self.subTest(audit=audit, contract=contract, lane=lane, api=api):
                env = dict(os.environ, WATCH_VISUAL_AUDIT=audit, METHOD_CONTRACT=contract,
                           UI_DEVICE_ID=lane, UI_API=api, UI_SHAPE="round")
                selected = subprocess.check_output(["bash", "-c", body], env=env, text=True).splitlines()
                self.assertEqual(selected.count("BuiltinImagePickerDeviceTest"), expected)
                self.assertEqual(selected.count("WatchVisualAuditDeviceTest"), int(audit == "true"))

    def test_square_visual_clock_skip_only_on_opt_in_and_never_counts_as_required(self):
        clock = PKG + "PlayerResumeDeviceTest#roundLiveClockStaysAboveBottomControlsAfterTheyHide"
        with TemporaryDirectory() as tmp:
            dest = Path(tmp) / "policy.json"
            for lane in LANES:
                for visual in (False, True):
                    with self.subTest(lane=lane, visual=visual):
                        self.assertEqual(materialize(device(lane), ENV, visual, dest), dest)
                        policy = json.loads(dest.read_text())
                        self.assertEqual(clock in policy["allowed_skips"],
                                         lane == "small-phone" or (lane == "square-watch" and visual))
                        self.assertEqual(clock in policy["required_methods"], lane == "round-watch")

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
