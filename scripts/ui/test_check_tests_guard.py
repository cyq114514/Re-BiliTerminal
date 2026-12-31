import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[2]


class CheckTestsGuard(unittest.TestCase):
    def make_repo(self):
        tmp = tempfile.TemporaryDirectory()
        repo = Path(tmp.name)
        subprocess.run(["git", "init", "-q", str(repo)], check=True)
        (repo / "scripts").mkdir()
        shutil.copy(ROOT / "scripts" / "check-tests.sh", repo / "scripts" / "check-tests.sh")
        tests = repo / "app/src/test/java/com/RobinNotBad/BiliClient"
        tests.mkdir(parents=True)
        for i in range(10):
            (tests / ("Dummy%02dTest.java" % i)).write_text("class Dummy%02dTest {}\n" % i)
        (tests / "compat").mkdir()
        (tests / "compat/LegacyApiGuardTest.java").write_text("class LegacyApiGuardTest {}\n")
        (tests / "compat/LegacyApiGuardSelfTest.java").write_text("class LegacyApiGuardSelfTest {}\n")
        main = repo / "app/src/main/java/com/RobinNotBad/BiliClient"
        (main / "service").mkdir(parents=True)
        (main / "service/AudioPlayerService.java").write_text("class AudioPlayerService {}\n")
        (main / "activity/player").mkdir(parents=True)
        (main / "activity/player/PlayerActivity.java").write_text(
            "class PlayerActivity { void f(){ PlayerBottomTextPolicy.stickAnchor(); PlayerBottomTextPolicy.stickDelta(); } }\n")
        (main / "activity/player/PlayerBottomTextPolicy.java").write_text("class PlayerBottomTextPolicy {}\n")
        (repo / "app/build.gradle").write_text(
            "android {\n  defaultConfig {\n    minSdk 19\n  }\n}\n"
            "dependencies {\n"
            "  testImplementation 'junit:junit:4.13.2'\n"
            "  testImplementation 'org.robolectric:robolectric:4.11.1'\n"
            "}\n")
        (repo / "app/src/androidTest/java/com/RobinNotBad/BiliClient").mkdir(parents=True)
        (repo / "app/src/androidTest/java/com/RobinNotBad/BiliClient/SampleDeviceTest.java").write_text(
            "class SampleDeviceTest {}\n")
        wf = repo / ".github/workflows"
        wf.mkdir(parents=True)
        (wf / "ci.yml").write_text("jobs:\n  unit-test:\n    steps:\n      - run: ./gradlew :app:testDebugUnitTest\n")
        return tmp, repo

    def run_guard(self, repo):
        return subprocess.run(["bash", str(repo / "scripts/check-tests.sh")],
                              cwd=repo, capture_output=True, text=True)

    def test_baseline_passes(self):
        tmp, repo = self.make_repo()
        try:
            proc = self.run_guard(repo)
            self.assertEqual(0, proc.returncode, proc.stdout + proc.stderr)
            self.assertIn("JVM 与 androidTest 均没有 @Ignore 跳过用例", proc.stdout)
            self.assertIn("全部 workflow 未使用 continue-on-error 隐藏失败", proc.stdout)
        finally:
            tmp.cleanup()

    def test_continue_on_error_in_other_workflow_fails(self):
        tmp, repo = self.make_repo()
        try:
            (repo / ".github/workflows/other.yml").write_text(
                "jobs:\n  x:\n    steps:\n      - run: echo hi\n        continue-on-error: true\n")
            proc = self.run_guard(repo)
            self.assertEqual(1, proc.returncode, proc.stdout + proc.stderr)
            self.assertIn("存在 workflow 使用 continue-on-error: true", proc.stdout)
            self.assertIn("other.yml", proc.stdout)
        finally:
            tmp.cleanup()

    def test_ignore_in_android_test_is_reported(self):
        tmp, repo = self.make_repo()
        try:
            target = repo / "app/src/androidTest/java/com/RobinNotBad/BiliClient/SampleDeviceTest.java"
            target.write_text("class SampleDeviceTest { @Ignore void skipped() {} }\n")
            proc = self.run_guard(repo)
            self.assertEqual(0, proc.returncode, proc.stdout + proc.stderr)
            self.assertIn("JVM 与 androidTest 均检查", proc.stdout)
            self.assertIn("SampleDeviceTest.java", proc.stdout)
        finally:
            tmp.cleanup()


if __name__ == "__main__":
    unittest.main()
