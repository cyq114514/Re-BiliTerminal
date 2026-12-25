"""Offline contracts for the shared KitKat acore guard and retry wrappers."""

import importlib.util
from pathlib import Path
import sys
import tempfile
import unittest
from unittest import mock


BASE = Path(__file__).parent
REPO = BASE.parent.parent


def _load(name, filename):
    spec = importlib.util.spec_from_file_location(name, BASE / filename)
    module = importlib.util.module_from_spec(spec)
    sys.modules[name] = module
    spec.loader.exec_module(module)
    return module


acore = _load("kitkat_acore", "kitkat_acore.py")
retry = _load("kitkat_acore_retry", "kitkat-acore-retry.py")
selfboot = _load("kitkat_acore_retry_selfboot", "kitkat-acore-retry-selfboot.py")


class GuardTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)

    def test_exact_marker_is_required(self):
        good = self.root / "good"
        good.write_bytes(acore.MARKER)
        self.assertTrue(acore.marker_is_acore(good))
        for index, marker in enumerate(
            (
                b"OS_INFRA_FAILURE: android.process.acore",
                b"OS_INFRA_FAILURE: android.process.acore\r\n",
                b" OS_INFRA_FAILURE: android.process.acore\n",
                b"OS_INFRA_FAILURE: android.process.acore\nFAIL\n",
                b"",
            )
        ):
            path = self.root / ("bad-%d" % index)
            path.write_bytes(marker)
            self.assertFalse(acore.marker_is_acore(path))
        self.assertFalse(acore.marker_is_acore(self.root / "missing"))

    def test_guard_writes_marker_only_for_api19_acore_evidence(self):
        out = self.root / "out"
        evidence = {
            "os_dialog": False,
            "acore_crash": True,
            "acore_frames": ["java.lang.IllegalArgumentException"],
        }
        with mock.patch.object(acore, "device_sdk", return_value="19"), mock.patch.object(
            acore, "detect", return_value=evidence
        ) as detect:
            code = acore.guard(out, serial="emulator-5554")
        self.assertEqual(code, 1)
        self.assertEqual((out / "kitkat-os-failed.txt").read_bytes(), acore.MARKER)
        self.assertEqual(detect.call_count, 1)

        clean = self.root / "clean"
        with mock.patch.object(acore, "device_sdk", return_value="19"), mock.patch.object(
            acore, "detect", return_value={"os_dialog": False, "acore_crash": False, "acore_frames": []}
        ):
            self.assertEqual(acore.guard(clean, serial="emulator-5554"), 0)
        self.assertFalse((clean / "kitkat-os-failed.txt").exists())

        later = self.root / "later"
        with mock.patch.object(acore, "device_sdk", return_value="28"), mock.patch.object(
            acore, "detect"
        ) as detect:
            self.assertEqual(acore.guard(later, serial="emulator-5554"), 0)
        detect.assert_not_called()

    def test_guard_observation_error_is_not_a_retry_marker(self):
        out = self.root / "out"
        with mock.patch.object(acore, "device_sdk", return_value="19"), mock.patch.object(
            acore, "detect", side_effect=RuntimeError("adb failed")
        ):
            self.assertEqual(acore.guard(out, serial="emulator-5554"), 2)
        self.assertFalse((out / "kitkat-os-failed.txt").exists())


class RunnerRetryTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)

    def _guard(self, results):
        def guard(attempt_dir, env=None):
            attempt_dir = Path(attempt_dir)
            result = results.pop(0)
            if result == 1:
                attempt_dir.mkdir(parents=True, exist_ok=True)
                (attempt_dir / "kitkat-os-failed.txt").write_bytes(acore.MARKER)
            return result

        return guard

    def test_no_marker_keeps_original_failure_without_restart(self):
        commands = []
        restarts = []
        code = retry.retry_step(
            ["cmd"],
            {},
            self.root,
            "step",
            guard=self._guard([0, 0]),
            run=lambda command, env: commands.append(command) or 3,
            restart=lambda env, evidence, label: restarts.append(label),
        )
        self.assertEqual((code, commands, restarts), (3, [["cmd"]], []))

    def test_preflight_acore_skips_command_and_retries_once(self):
        commands = []
        restarts = []
        code = retry.retry_step(
            ["cmd"],
            {},
            self.root,
            "step",
            guard=self._guard([1, 0, 0]),
            run=lambda command, env: commands.append(command) or 0,
            restart=lambda env, evidence, label: restarts.append(label),
        )
        self.assertEqual(code, 0)
        self.assertEqual(commands, [["cmd"]])
        self.assertEqual(restarts, ["step"])
        archived = self.root / "kitkat-acore-retry" / "step-attempt1"
        self.assertEqual(
            (archived / "kitkat-os-failed.txt").read_bytes(), acore.MARKER
        )

    def test_post_failure_acore_detection_retries_once(self):
        commands = []
        results = iter([1, 0])

        def run(command, env):
            commands.append(command)
            return next(results)

        restarts = []
        code = retry.retry_step(
            ["cmd"],
            {},
            self.root,
            "step",
            guard=self._guard([0, 1, 0, 0]),
            run=run,
            restart=lambda env, evidence, label: restarts.append(label),
        )
        self.assertEqual(code, 0)
        self.assertEqual(commands, [["cmd"], ["cmd"]])
        self.assertEqual(restarts, ["step"])

    def test_second_acore_is_terminal_and_never_retried_again(self):
        commands = []
        restarts = []
        code = retry.retry_step(
            ["cmd"],
            {},
            self.root,
            "step",
            guard=self._guard([1, 1]),
            run=lambda command, env: commands.append(command) or 0,
            restart=lambda env, evidence, label: restarts.append(label),
        )
        self.assertEqual((code, commands, restarts), (1, [], ["step"]))

    def test_guard_claim_without_exact_marker_is_not_retried(self):
        restarts = []

        def guard(attempt_dir, env=None):
            attempt_dir = Path(attempt_dir)
            attempt_dir.mkdir(parents=True, exist_ok=True)
            (attempt_dir / "kitkat-os-failed.txt").write_bytes(b"not exact\n")
            return 1

        code = retry.retry_step(
            ["cmd"],
            {},
            self.root,
            "step",
            guard=guard,
            run=lambda command, env: 3,
            restart=lambda env, evidence, label: restarts.append(label),
        )
        self.assertEqual((code, restarts), (2, []))

    def test_restart_failure_never_runs_a_second_command(self):
        commands = []

        def restart(env, evidence, label):
            raise RuntimeError("no fresh guest")

        code = retry.retry_step(
            ["cmd"],
            {},
            self.root,
            "step",
            guard=self._guard([1]),
            run=lambda command, env: commands.append(command) or 0,
            restart=restart,
        )
        self.assertEqual((code, commands), (1, []))

    def test_fresh_guest_reuses_serial_port_avd_and_wipe_data(self):
        sdk = self.root / "sdk"
        (sdk / "emulator").mkdir(parents=True)
        emulator = sdk / "emulator" / "emulator"
        emulator.write_text("")
        env = {
            "ANDROID_SERIAL": "emulator-5554",
            "ANDROID_HOME": str(sdk),
            "ANDROID_AVD_HOME": str(self.root / "avd"),
            "KITKAT_RETRY_EMULATOR_OPTIONS": (
                "-no-window -gpu swiftshader_indirect -noaudio -no-snapshot"
            ),
        }
        calls = []
        launches = []

        class Result:
            def __init__(self, code, out=""):
                self.returncode = code
                self.stdout = out

        def run(command, **kwargs):
            calls.append(command)
            if command[-2:] == ["emu", "kill"]:
                return Result(0)
            if command[-1] == "get-state":
                return Result(1)
            if command[-2:] == ["getprop", "sys.boot_completed"]:
                return Result(0, "1\n")
            return Result(0)

        class Process:
            def poll(self):
                return None

        def popen(command, **kwargs):
            launches.append((command, kwargs))
            return Process()

        def adb(serial, *args):
            self.assertEqual(serial, "emulator-5554")
            if args == ("emu", "avd", "name"):
                return "acceptance-avd\nOK\n"
            raise AssertionError(args)

        retry.restart_emulator(
            env,
            self.root,
            "step",
            run=run,
            popen=popen,
            sleep=lambda seconds: None,
            monotonic=lambda: 0,
            adb=adb,
        )
        self.assertEqual(
            launches[0][0],
            [
                str(emulator),
                "-port",
                "5554",
                "-avd",
                "acceptance-avd",
                "-no-window",
                "-gpu",
                "swiftshader_indirect",
                "-noaudio",
                "-no-snapshot",
                "-wipe-data",
            ],
        )
        self.assertTrue(launches[0][1]["start_new_session"])
        self.assertEqual(launches[0][1]["env"], env)
        self.assertIn(
            ["adb", "-s", "emulator-5554", "shell", "input", "keyevent", "82"],
            calls,
        )
        for setting in (
            "window_animation_scale",
            "transition_animation_scale",
            "animator_duration_scale",
        ):
            self.assertIn(
                [
                    "adb",
                    "-s",
                    "emulator-5554",
                    "shell",
                    "settings",
                    "put",
                    "global",
                    setting,
                    "0.0",
                ],
                calls,
            )


class SelfbootRetryTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)

    def test_no_marker_does_not_rerun(self):
        evidence = self.root / "evidence"
        evidence.mkdir()
        calls = []

        def run(command, env):
            calls.append(command)
            return 4

        code = selfboot.retry_selfboot(
            ["cmd"],
            {},
            evidence,
            "legacy",
            archive_root=self.root / "archive",
            run=run,
        )
        self.assertEqual((code, calls), (4, [["cmd"]]))
        self.assertFalse((self.root / "archive").exists())

    def test_exact_marker_archives_evidence_cleans_avd_and_reruns_once(self):
        evidence = self.root / "evidence"
        evidence.mkdir()
        (evidence / "kitkat-os-failed.txt").write_bytes(acore.MARKER)
        (evidence / "partial.png").write_text("attempt one")
        avd = self.root / "avd"
        avd.mkdir()
        (avd / "keep-me.test").write_text("old AVD state")
        calls = []
        results = iter([5, 0])

        def run(command, env):
            calls.append(command)
            if len(calls) == 2:
                evidence.mkdir()
                (evidence / "fresh.txt").write_text("attempt two")
            return next(results)

        code = selfboot.retry_selfboot(
            ["cmd"],
            {},
            evidence,
            "legacy",
            archive_root=self.root / "archive",
            clean_paths=[avd],
            wait_before_retry=0,
            run=run,
        )
        self.assertEqual((code, calls), (0, [["cmd"], ["cmd"]]))
        archived = (
            self.root / "archive" / "kitkat-acore-retry" / "legacy-attempt1"
        )
        self.assertEqual(
            (archived / "kitkat-os-failed.txt").read_bytes(), acore.MARKER
        )
        self.assertEqual((archived / "partial.png").read_text(), "attempt one")
        self.assertFalse(avd.exists())
        self.assertEqual((evidence / "fresh.txt").read_text(), "attempt two")

    def test_existing_archive_refuses_another_retry(self):
        evidence = self.root / "evidence"
        evidence.mkdir()
        (evidence / "kitkat-os-failed.txt").write_bytes(acore.MARKER)
        archive = (
            self.root / "archive" / "kitkat-acore-retry" / "legacy-attempt1"
        )
        archive.mkdir(parents=True)
        calls = []
        code = selfboot.retry_selfboot(
            ["cmd"],
            {},
            evidence,
            "legacy",
            archive_root=self.root / "archive",
            run=lambda command, env: calls.append(command) or 7,
        )
        self.assertEqual((code, calls), (7, [["cmd"]]))

    def test_relative_clean_path_is_rejected(self):
        with self.assertRaises(RuntimeError):
            selfboot._remove_ci_path("relative/avd")


class WorkflowCoverageTest(unittest.TestCase):
    API19 = (
        r"(?m)(?:api-level:\s*19\b|api:\s*19\b|\{api:\s*19\b|"
        r"api:\s*\[[^\]]*\b19\b)"
    )

    def test_every_api19_workflow_has_a_retry_path(self):
        import re

        workflows = sorted((REPO / ".github/workflows").glob("*.yml"))
        matched = []
        for path in workflows:
            text = path.read_text()
            if re.search(self.API19, text):
                matched.append(path.name)
                self.assertTrue(
                    "kitkat-acore-retry" in text or "kitkat-os-retry" in text,
                    path.name,
                )
        self.assertIn("legacy-resource-compat.yml", matched)
        self.assertIn("watch-acceptance.yml", matched)
        self.assertIn("indexed-dash-compat.yml", matched)
        self.assertIn("short-video-legacy.yml", matched)

    def test_runner_wrapper_workflows_declare_the_guest_options(self):
        import re

        for path in sorted((REPO / ".github/workflows").glob("*.yml")):
            text = path.read_text()
            if "kitkat-acore-retry.py" in text:
                self.assertIn("KITKAT_RETRY_EMULATOR_OPTIONS:", text, path.name)

    def test_selfboot_scripts_run_the_shared_guard_before_tests(self):
        device = (REPO / "scripts/legacy-resources/device.sh").read_text()
        self.assertIn("kitkat-acore-guard.py legacy-evidence", device)
        watch = (REPO / "scripts/ui/watch-acceptance-host.sh").read_text()
        self.assertIn('kitkat-acore-guard.py "$UI_REPORT_DIR"', watch)

    def test_retry_workflows_only_use_continue_on_error_for_unrelated_steps(self):
        import re

        for path in sorted((REPO / ".github/workflows").glob("*.yml")):
            text = path.read_text()
            if "kitkat-acore-retry" not in text and "kitkat-os-retry" not in text:
                continue
            for line in text.splitlines():
                if "continue-on-error" in line:
                    self.assertNotIn("kitkat", line.lower(), path.name)


if __name__ == "__main__":
    unittest.main()
