"""Compile and run the exact pure Java test-APK loopback proof on the host."""
from pathlib import Path
import os
import shutil
import subprocess
import tempfile
import unittest

SCRIPTS = Path(__file__).resolve().parent
HELPER = (SCRIPTS.parents[1] / "app/src/androidTest/java/com/RobinNotBad/BiliClient/"
          "service/dashqa/LoopbackClosureCheck.java")
HARNESS = SCRIPTS / "LoopbackClosureHostTest.java"
MAIN = "com.RobinNotBad.BiliClient.service.dashqa.LoopbackClosureHostTest"


class LoopbackClosure(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.directory = tempfile.TemporaryDirectory()
        cls.addClassCleanup(cls.directory.cleanup)
        compiler = shutil.which("javac")
        command = [compiler] if compiler else ["java", "-m", "jdk.compiler/com.sun.tools.javac.Main"]
        # Synthetic exception class names model the AOSP direct cause; they are
        # compiled into this host-only temporary tree, never into an Android APK.
        stubs = []
        for package in ("libcore.io", "android.system"):
            source = Path(cls.directory.name) / package.replace(".", "/") / "ErrnoException.java"
            source.parent.mkdir(parents=True)
            source.write_text(f"package {package}; public final class ErrnoException extends Exception {{ "
                              "public ErrnoException(String message) { super(message); } }",
                              encoding="utf-8")
            stubs.append(str(source))
        subprocess.run(command + ["-encoding", "UTF-8", "-source", "8", "-target", "8", "-d", cls.directory.name,
                                  str(HELPER), str(HARNESS)] + stubs, check=True, timeout=60)

    def run_case(self, scenario):
        # The separate actual Linux/JVM socket control uses a C-locale host
        # ConnectException; Android acceptance never consults this prose.
        subprocess.run(["java", "-cp", self.directory.name, MAIN, scenario],
                       env=dict(os.environ, LC_ALL="C", LANG="C"), check=True, timeout=10)

    def test_original_timeout_red_only_real_refusal_can_pass(self):
        self.run_case("timeout-then-refusal")

    def test_open_and_all_timeout_fail(self):
        self.run_case("no-proof")

    def test_original_shared_deadline_includes_open_and_close(self):
        self.run_case("deadline")

    def test_unrelated_socket_errors_fail_closed(self):
        self.run_case("errors")

    def test_interrupt_is_preserved(self):
        self.run_case("interrupt")

    def test_real_localhost_open_then_closed(self):
        self.run_case("real-sockets")

    def test_android_exact_refusal_errno_and_cause(self):
        self.run_case("android-errno")
