from pathlib import Path
import os
import select
import signal
import subprocess
import sys
import time
import unittest
import yaml
from sort_cleanup import identity, stop, supported


class SortCleanupTests(unittest.TestCase):
    def setUp(self):
        supported()

    def test_owned_exit_and_foreign_identity(self):
        proc = subprocess.Popen([sys.executable, "-c", "import time; time.sleep(60)"])
        try:
            birth = identity(proc.pid, os.getpid())
            with self.assertRaises(ValueError):
                stop(proc.pid, os.getpid(), str(int(birth) + 1))
            with self.assertRaises(ValueError):
                stop(proc.pid, os.getppid(), birth)
            self.assertIsNone(proc.poll())
            self.assertEqual(stop(proc.pid, os.getpid(), birth), "TERM_EXIT")
            self.assertEqual(proc.wait(timeout=1), -signal.SIGTERM)
            self.assertEqual(stop(proc.pid, os.getpid(), birth), "ALREADY_EXITED")
        finally:
            if proc.poll() is None:
                proc.kill()
                proc.wait(timeout=1)

    def test_stubborn_child_is_killed_within_bound(self):
        code = "import signal,time; signal.signal(signal.SIGTERM,signal.SIG_IGN); print('READY',flush=True); time.sleep(60)"
        proc = subprocess.Popen([sys.executable, "-c", code], stdout=subprocess.PIPE, text=True)
        try:
            self.assertTrue(select.select([proc.stdout], [], [], 3)[0], "child startup timeout")
            self.assertEqual(proc.stdout.readline().strip(), "READY")
            start = time.monotonic()
            birth = identity(proc.pid, os.getpid())
            self.assertEqual(stop(proc.pid, os.getpid(), birth), "KILL_EXIT")
            self.assertLess(time.monotonic() - start, 13)
            self.assertEqual(proc.wait(timeout=1), -signal.SIGKILL)
        finally:
            if proc.poll() is None:
                proc.kill()
                proc.wait(timeout=1)
            proc.stdout.close()

    def test_missing_birth_does_not_signal_running_child(self):
        proc = subprocess.Popen([sys.executable, "-c", "import time; time.sleep(60)"])
        try:
            with self.assertRaises(ValueError):
                stop(proc.pid, os.getpid(), "")
            self.assertIsNone(proc.poll())
        finally:
            proc.kill()
            proc.wait(timeout=1)

    def test_workflow_is_dedicated_and_unprivileged(self):
        root = Path(__file__).resolve().parents[2]
        config = yaml.load((root / ".github/workflows/round-sort-repro.yml").read_text(), Loader=yaml.BaseLoader)
        self.assertEqual(config["on"], {"pull_request": {"branches": ["main"], "paths": [".github/workflows/round-sort-repro.yml"]}})
        self.assertEqual(config["permissions"], {"contents": "read"})
        self.assertEqual(config["concurrency"], {"group": "round-sort-repro-${{ github.event.pull_request.number }}", "cancel-in-progress": "false"})
        self.assertEqual(list(config["jobs"]), ["sort-repro"])
        job = config["jobs"]["sort-repro"]
        self.assertEqual(job["if"].strip(), "github.event_name == 'pull_request' && github.repository == 'cyq114514/Re-BiliTerminal' && github.event.pull_request.head.repo.full_name == github.repository && github.head_ref == 'ci/round-sort-repro-r4-20270102' && github.base_ref == 'main'")
        self.assertFalse("continue-on-error" in job)
        self.assertEqual(job["steps"][0]["with"], {"persist-credentials": "false"})
        self.assertTrue(all("continue-on-error" not in s for s in job["steps"]))
        scripts = "\n".join(s.get("run", "") for s in job["steps"])
        self.assertIn("cache_pilot.py write-subject app/build/outputs/apk", scripts)
        self.assertEqual(scripts.count("prepare-media-tools.sh provision"), 1)
        self.assertNotIn("secrets.", str(config))
        action = next(s for s in job["steps"] if s.get("id") == "sort_avd")
        self.assertEqual(action["uses"], "reactivecircus/android-emulator-runner@a421e43855164a8197daf9d8d40fe71c6996bb0d")
        self.assertEqual(action["with"], {
            "api-level": "30", "target": "android-wear", "arch": "x86",
            "profile": "wearos_small_round", "avd-name": "round-watch", "emulator-port": "5554",
            "force-avd-creation": "true", "emulator-boot-timeout": "900", "disable-animations": "true",
            "emulator-options": "-no-window -gpu swiftshader_indirect -noaudio -no-boot-anim -no-snapshot -camera-back none -camera-front none",
            "script": "export ANDROID_SERIAL=emulator-5554 && bash scripts/ui/run-sort-repro.sh app/build/outputs/apk sort-repro-evidence",
        })
        self.assertNotIn("sdkmanager", scripts)
        runner = (root / "scripts/ui/run-sort-repro.sh").read_text()
        self.assertIn("python3 -B scripts/ui/sort_repro_subject.py", runner)
        self.assertIn("bash scripts/ci-isolate-emulator.sh", runner)
        self.assertIn("bash scripts/ui/prepare-media-tools.sh verify", runner)
        self.assertLess(runner.index("ci-isolate-emulator.sh"), runner.index("adb install"))
        self.assertLess(runner.index("prepare-media-tools.sh verify"), runner.index("adb install"))
        self.assertIn('method=playerMoreSortViaActualSettingsAndDrag', runner)
        self.assertEqual(runner.count("adb shell am instrument"), 1)
        self.assertIn("-e sortRepro round-v1", runner)
        self.assertIn('if (( rc != 0 )); then exit "$rc"; fi', runner)
        for forbidden in ("avdmanager create", "emu kill", "sort_cleanup.py", "ANDROID_AVD_HOME",
                          "emulator/emulator", "kill \"$pid\""):
            self.assertNotIn(forbidden, runner)
        self.assertEqual(job["steps"][-1]["if"], "always()")
        self.assertEqual(job["steps"][-1]["with"]["if-no-files-found"], "error")
