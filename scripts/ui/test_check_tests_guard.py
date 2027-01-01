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

    def test_valid_cross_workflow_failure_is_never_a_shadow_warning(self):
        # Match the normal hosted check-tests.sh invocation (no extra flags).
        # Both a real failing job and a real failing step must be rejected.
        header = "name: Policy fixture\non: push\njobs:\n  probe:\n    runs-on: ubuntu-latest\n"
        step = "    steps:\n      - run: exit 1\n"
        for value, expected in (("true", 1), ("false", 0)):
            for name, body in (
                ("job", "    continue-on-error: " + value + "\n" + step),
                ("step", step + "        continue-on-error: " + value + "\n"),
            ):
                with self.subTest(value=value, location=name):
                    tmp, repo = self.make_repo()
                    try:
                        (repo / ".github/workflows/other.yml").write_text(header + body)
                        proc = self.run_guard(repo)
                        self.assertEqual(expected, proc.returncode, proc.stdout + proc.stderr)
                        if expected:
                            self.assertIn("[FAIL] workflow 失败门禁配置不合规或无法验证", proc.stdout)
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

    def workflow_control(self, content, suffix=".yml"):
        tmp, repo = self.make_repo()
        try:
            path = repo / (".github/workflows/probe" + suffix)
            path.write_text(content, encoding="utf-8")
            return self.run_guard(repo)
        finally:
            tmp.cleanup()

    def test_actual_job_and_step_nonfalse_policy(self):
        header = "jobs:\n  x:\n    runs-on: ubuntu-latest\n"
        step = "    steps:\n      - run: echo hi\n"
        cases = {
            "job-literal-yaml": (header + "    continue-on-error: true\n" + step, ".yaml"),
            "step-expression": (header + step + "        continue-on-error: ${{ true }}\n", ".yml"),
            "job-expression": (header + "    continue-on-error: ${{ matrix.experimental }}\n" + step, ".yml"),
            "false-expression-still-unknown": (header + step + "        continue-on-error: ${{ false }}\n", ".yml"),
            "double-quoted-key": (header + step + '        "continue-on-error": true\n', ".yml"),
            "single-quoted-key": (header + step + "        'continue-on-error': true\n", ".yml"),
            "case-variant-key": (header + step + "        Continue-On-Error: true\n", ".yaml"),
            "newline": (header + step + "        continue-on-error:\n          true\n", ".yaml"),
            "titlecase": (header + step + "        continue-on-error: True\n", ".yml"),
            "uppercase": (header + step + "        continue-on-error: TRUE\n", ".yml"),
            "quoted-expression": (header + step + "        continue-on-error: '${{ true }}'\n", ".yml"),
            "folded-expression": (header + step + "        continue-on-error: >-\n          ${{ true }}\n", ".yml"),
            "flow-map": (header + "    steps:\n      - {run: echo hi, continue-on-error: true}\n", ".yml"),
            "unknown-string": (header + step + '        continue-on-error: "false"\n', ".yml"),
            "unknown-null": (header + step + "        continue-on-error: null\n", ".yaml"),
            "ambiguous-yaml11": (header + step + "        continue-on-error: off\n", ".yml"),
            "parallel-child": (header + "    steps:\n      - parallel:\n          - run: echo hi\n            continue-on-error: ${{ true }}\n", ".yaml"),
            "aliased-policy": (header + "    env:\n      FLAG: &choice true\n" + step + "        continue-on-error: *choice\n", ".yml"),
        }
        for name, (content, suffix) in cases.items():
            with self.subTest(name=name):
                proc = self.workflow_control(content, suffix)
                self.assertEqual(1, proc.returncode, proc.stdout + proc.stderr)
                self.assertIn("非字面量 false", proc.stdout)

    def test_literal_false_and_text_examples_do_not_fail(self):
        header = "jobs:\n  x:\n    runs-on: ubuntu-latest\n"
        step = "    steps:\n      - run: echo hi\n"
        cases = {
            "job-false": header + "    continue-on-error: false\n" + step,
            "step-false": header + step + "        continue-on-error: false\n",
            "quoted-key-false": header + step + '        "continue-on-error": false\n',
            "comment": header + "    # Do not use continue-on-error: true\n" + step,
            "run-example": header + "    steps:\n      - run: |\n          echo 'continue-on-error: true'\n",
            "step-name": header + "    steps:\n      - name: 'Example continue-on-error: true (not used)'\n        run: echo hi\n",
            "non-policy-map": header + step + "        env:\n          EXAMPLE: 'continue-on-error: true'\n",
            "classified-diagnostic": header + step + "      - if: always()\n        name: Preserve failure evidence\n        run: echo report\n",
            "reusable-job": "jobs:\n  x:\n    uses: owner/repo/.github/workflows/ci.yml@main\n",
            "parallel-false": header + "    steps:\n      - parallel:\n          - run: echo hi\n            continue-on-error: false\n",
        }
        for name, content in cases.items():
            with self.subTest(name=name):
                proc = self.workflow_control(content, ".yaml")
                self.assertEqual(0, proc.returncode, proc.stdout + proc.stderr)
                self.assertIn("全部 workflow 未使用 continue-on-error 隐藏失败", proc.stdout)

    def test_unverified_yaml_fails_closed(self):
        header = "jobs:\n  x:\n    runs-on: ubuntu-latest\n"
        step = "    steps:\n      - run: echo hi\n"
        cases = {
            "malformed": header + "    steps: [\n      MALFORMED_TEST_CONTENT\n",
            "duplicate-policy": header + step + "        continue-on-error: false\n        continue-on-error: true\n",
            "duplicate-casefold": header + step + "        continue-on-error: false\n        Continue-On-Error: false\n",
            "merge-key": header + step + "        <<: {continue-on-error: true}\n",
            "invalid-steps": header + "    steps: ${{ fromJSON(inputs.steps) }}\n",
            "invalid-jobs": "jobs: []\n",
            "parallel-cycle": header + "    steps: &items\n      - parallel: *items\n",
            "multi-document": header + step + "---\n" + header + step,
        }
        for name, content in cases.items():
            with self.subTest(name=name):
                proc = self.workflow_control(content)
                self.assertEqual(1, proc.returncode, proc.stdout + proc.stderr)
                self.assertIn("无法验证", proc.stdout)
                self.assertNotIn("MALFORMED_TEST_CONTENT", proc.stdout + proc.stderr)

    def test_workflow_read_decode_and_dependency_failures(self):
        for name in ("invalid-utf8", "dangling-workflow", "missing-pyyaml"):
            with self.subTest(name=name):
                tmp, repo = self.make_repo()
                try:
                    if name == "invalid-utf8":
                        (repo / ".github/workflows/probe.yaml").write_bytes(b"\xff")
                    elif name == "dangling-workflow":
                        (repo / ".github/workflows/probe.yaml").symlink_to("absent.yml")
                    else:
                        # Python stdin execution resolves this isolated module before site-packages.
                        (repo / "yaml.py").write_text("raise ImportError('host control')\n")
                    proc = self.run_guard(repo)
                    self.assertEqual(1, proc.returncode, proc.stdout + proc.stderr)
                    self.assertIn("无法验证", proc.stdout)
                finally:
                    tmp.cleanup()

    def test_ignore_java_and_kotlin_lexical_warnings(self):
        controls = {
            "app/src/test/java/Direct.java": "class X { @Ignore void x(){} }",
            "app/src/test/java/Qualified.java": "class X { @org.junit.Ignore void x(){} }",
            "app/src/androidTest/java/Qualified.java": "class X { @org.junit.Ignore void x(){} }",
            "app/src/test/kotlin/Direct.kt": "class X { @Ignore fun x(){} }",
            "app/src/androidTest/kotlin/Qualified.kt": "class X { @kotlin.test.Ignore fun x(){} }",
            "app/src/androidTest/java/Mixed.kt": "class X { @Ignore fun x(){} }",
            "app/src/test/kotlin/Alias.kt": "import org.junit.Ignore as SkipTest\n@SkipTest fun x(){}",
        }
        for path, content in controls.items():
            with self.subTest(path=path):
                tmp, repo = self.make_repo()
                try:
                    target = repo / path
                    target.parent.mkdir(parents=True, exist_ok=True)
                    target.write_text(content)
                    proc = self.run_guard(repo)
                    self.assertEqual(0, proc.returncode, proc.stdout + proc.stderr)
                    self.assertIn("[WARN] 存在 @Ignore", proc.stdout)
                    self.assertIn(Path(path).name, proc.stdout)
                finally:
                    tmp.cleanup()

    def test_ignore_heuristic_is_not_a_semantic_compiler(self):
        tmp, repo = self.make_repo()
        try:
            target = repo / "app/src/androidTest/java/Names.java"
            target.write_text("class X { @IgnoreOther void x(){} @Ignore_more void y(){} }")
            proc = self.run_guard(repo)
            self.assertEqual(0, proc.returncode, proc.stdout + proc.stderr)
            self.assertNotIn("[WARN] 存在 @Ignore", proc.stdout)
            # Comments/strings can be textual hints; WARN is not a failing gate.
            target.write_text('// Example @Ignore; comment/string ambiguity is documented.\n')
            proc = self.run_guard(repo)
            self.assertEqual(0, proc.returncode, proc.stdout + proc.stderr)
            self.assertIn("[WARN] 存在 @Ignore", proc.stdout)
        finally:
            tmp.cleanup()


if __name__ == "__main__":
    unittest.main()
