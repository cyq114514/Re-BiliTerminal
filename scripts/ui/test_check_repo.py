"""The credential scanner must hard-fail without publishing matched source.

All fixtures live in disposable, local Git repositories. Never scan this
checkout for this test and never include captured diagnostics in assertions.
"""
import os
from pathlib import Path
import shlex
import shutil
import subprocess
import tempfile
import unittest


SOURCE = Path(__file__).resolve().parents[1] / "check-repo.sh"
# Split both known detector patterns so the test's own source is benign.
# These are invalid synthetic markers, not credentials or key material.
MARKERS = (
    "bili" + "terminal" + "123",
    "-----BEGIN " + "PRIVATE KEY-----",
)


class CheckRepo(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        self.git = shutil.which("git")
        self.assertIsNotNone(self.git)
        # Even an invoking shell's GIT_DIR/worktree/index or hooks must not
        # redirect these synthetic tests into any real repository.
        self.env = {k: v for k, v in os.environ.items() if not k.startswith("GIT_")}
        self.env.update(GIT_CONFIG_GLOBAL=os.devnull, GIT_CONFIG_SYSTEM=os.devnull,
                        GIT_TERMINAL_PROMPT="0")
        self.git_run("init", "-q", "--template=")
        self.git_run("config", "user.name", "Synthetic CI fixture")
        self.git_run("config", "user.email", "fixture@example.invalid")
        self.git_run("config", "commit.gpgsign", "false")
        (self.root / "scripts").mkdir()
        self.target = self.root / "scripts/check-repo.sh"
        shutil.copyfile(SOURCE, self.target)
        self.sample = self.root / "synthetic-match-not-for-log.txt"
        self.sample.write_text("benign tracked text\n", encoding="utf-8")
        self.commit_fixture()

    def git_run(self, *args):
        subprocess.run(
            [self.git, *args], cwd=self.root, env=self.env, check=True,
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, timeout=10,
        )

    def commit_fixture(self):
        self.git_run("add", "-A")
        self.git_run("commit", "-q", "-m", "synthetic fixture only")

    def run_check(self, env=None):
        return subprocess.run(
            ["bash", str(self.target)], cwd=self.root, env=self.env if env is None else env,
            text=True, capture_output=True, timeout=10,
        )

    def assert_hidden(self, value, output):
        self.assertTrue(value not in output, "synthetic diagnostic was not redacted")

    def test_benign_and_untracked_and_tracked_binary_are_not_matches(self):
        good = self.run_check()
        self.assertEqual(0, good.returncode)
        self.assert_hidden("CREDENTIAL_PATTERN_MATCH", good.stdout + good.stderr)
        both = "\n".join(MARKERS)
        (self.root / "ignored-binary.bin").write_bytes(b"\0" + both.encode("utf-8"))
        self.commit_fixture()
        (self.root / "untracked-fixture.txt").write_text(both, encoding="utf-8")
        scoped = self.run_check()
        self.assertEqual(0, scoped.returncode)
        self.assert_hidden("CREDENTIAL_PATTERN_MATCH", scoped.stdout + scoped.stderr)
        for marker in MARKERS:
            self.assert_hidden(marker, scoped.stdout + scoped.stderr)

    def test_each_clean_tracked_text_pattern_fails_without_source_or_filename(self):
        for marker in MARKERS:
            # A clean commit prevents the separate workspace-status diagnostic
            # from listing this file. The credential check itself must not.
            self.sample.write_text(marker + " synthetic fixture, no key material\n", encoding="utf-8")
            self.commit_fixture()
            denied = self.run_check()
            output = denied.stdout + denied.stderr
            self.assertEqual(1, denied.returncode)
            self.assert_hidden(marker, output)
            self.assert_hidden("synthetic fixture, no key material", output)
            self.assert_hidden(self.sample.name, output)
            self.assertTrue("CREDENTIAL_PATTERN_MATCH" in output, "missing fixed match diagnostic")

    def test_uncommitted_tracked_text_still_fails_without_source(self):
        # git grep must retain its current-working-tree, tracked-file scope;
        # the separate workspace-status warning can still show a changed path.
        self.sample.write_text(MARKERS[1] + "\n", encoding="utf-8")
        denied = self.run_check()
        output = denied.stdout + denied.stderr
        self.assertEqual(1, denied.returncode)
        self.assertTrue("CREDENTIAL_PATTERN_MATCH" in output, "missing fixed match diagnostic")
        self.assert_hidden(MARKERS[1], output)

    def test_scan_error_fails_without_stdout_or_stderr_diagnostics(self):
        bin_dir = self.root / "bin"
        bin_dir.mkdir()
        wrapper = bin_dir / "git"
        for status in (2, 128):
            # Delegate all other Git commands normally. Fake only the scanner's
            # failure; neither error diagnostic is trusted for logging.
            wrapper.write_text(
                "#!/bin/sh\n"
                'if [ "$1" = grep ]; then\n'
                "  printf '%s\\n' untrusted-stdout\n"
                "  printf '%s\\n' untrusted-stderr >&2\n"
                f"  exit {status}\nfi\n"
                f'exec {shlex.quote(self.git)} "$@"\n',
                encoding="utf-8",
            )
            wrapper.chmod(0o700)
            failed = self.run_check(dict(self.env, PATH=str(bin_dir) + os.pathsep + self.env["PATH"]))
            output = failed.stdout + failed.stderr
            self.assertEqual(1, failed.returncode)
            self.assertTrue("CREDENTIAL_SCAN_UNAVAILABLE" in output, "missing fixed scan-error diagnostic")
            self.assert_hidden("untrusted-stdout", output)
            self.assert_hidden("untrusted-stderr", output)


if __name__ == "__main__":
    unittest.main()
