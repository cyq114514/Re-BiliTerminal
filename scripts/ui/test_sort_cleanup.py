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
        self.assertEqual(job["if"].strip(), "github.event_name == 'pull_request' && github.repository == 'cyq114514/Re-BiliTerminal' && github.event.pull_request.head.repo.full_name == github.repository && github.head_ref == 'ci/round-sort-repro-r3-20270102' && github.base_ref == 'main'")
        self.assertFalse("continue-on-error" in job)
        self.assertEqual(job["steps"][0]["with"], {"persist-credentials": "false"})
        self.assertTrue(all("continue-on-error" not in s for s in job["steps"]))
        scripts = "\n".join(s.get("run", "") for s in job["steps"])
        self.assertIn("cache_pilot.py write-subject app/build/outputs/apk", scripts)
        self.assertEqual(scripts.count("run-sort-repro.sh"), 1)
        self.assertNotIn("secrets.", str(config))
        provision = next(s["run"] for s in job["steps"] if s.get("name") == "Provision one Wear OS guest")
        self.assertEqual(provision.count("--install "), 1)
        self.assertIn('timeout -k 5 300 "$manager" --sdk_root="$ANDROID_HOME" --channel=0 --install emulator platform-tools \'system-images;android-30;android-wear;x86\'', provision)
        self.assertIn('phase=emulator_executable\ntest -x "$ANDROID_HOME/emulator/emulator"', provision)
        self.assertIn('phase=adb_executable\ntest -x "$ANDROID_HOME/platform-tools/adb"', provision)
        self.assertIn('phase=avdmanager_executable\ntest -x "$sdk_bin/avdmanager"', provision)
        runner = (root / "scripts/ui/run-sort-repro.sh").read_text()
        self.assertIn('sdk_bin=${SORT_SDK_CMDLINE_BIN:?}', runner)
        for expected in ('bind_tool adb "$ANDROID_HOME/platform-tools/adb"',
                         'bind_tool emulator "$ANDROID_HOME/emulator/emulator"',
                         'bind_tool avdmanager "$sdk_bin/avdmanager"'):
            self.assertIn(expected, runner)
        self.assertIn('observed=$(realpath -e -- "$observed") || return 1', runner)
        self.assertIn('expected=$(realpath -e -- "$expected") || return 1', runner)
        self.assertEqual(job["steps"][-1]["if"], "always()")
        self.assertEqual(job["steps"][-1]["with"]["if-no-files-found"], "error")
