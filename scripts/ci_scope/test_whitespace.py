import os
from pathlib import Path
import subprocess
import sys
from tempfile import TemporaryDirectory
import unittest

import whitespace as w


class WhitespaceTests(unittest.TestCase):
    def test_synthetic_sanitization_and_caps(self):
        known = b"app/src/main/java/example/Old.java"
        secret = b"SECRET_VALUE"
        lines = [known + b":" + str(i).encode() + b": trailing whitespace.\n+" + secret + b" \r\n"
                 for i in range(1, 23)]
        for other in (b"scripts/new.sh", b"scripts/../x.py", b"scripts/a\x1b[1m.py",
                      b"scripts/::add-mask::.py", b"scripts/" + secret + b".env"):
            lines.append(other + b":4: trailing whitespace.\n+\n")
        lines.append(b"+scripts/fake.py:99: trailing whitespace.\n+::error::" + secret + b"\r\n")
        actual = w.summary(b"".join(lines), True, {known, b"scripts/fake.py", b"scripts/../x.py"})
        self.assertIn("locations: 27; withheld: 5", actual)
        self.assertIn("diagnostics=22 | CRLF-added=22 | lines=1,2,3,4,5,6,7,8", actual)
        self.assertIn("capture: partial", actual)
        for token in ("9,10", "SECRET", "fake.py", "new.sh", "error::", "../", "\x1b"):
            self.assertNotIn(token, actual)

    def test_real_git_exit_and_private_source_never_printed(self):
        script = Path(w.__file__).resolve()
        with TemporaryDirectory() as d:
            root = Path(d)
            def git(*args):
                return subprocess.check_output(["git", *args], cwd=d, stderr=subprocess.PIPE).strip().decode()
            def commit():
                git("add", "-A")
                git("-c", "user.name=fixture", "-c", "user.email=fixture@invalid.example",
                    "-c", "commit.gpgsign=false", "commit", "-qm", "fixture")
                return git("rev-parse", "HEAD")
            def run(base, candidate):
                return subprocess.run([sys.executable, "-B", str(script)], cwd=d, capture_output=True,
                                      env=dict(os.environ, BASE_SHA=base, GITHUB_SHA=candidate))
            git("init", "-q"); git("config", "core.autocrlf", "false")
            p = root / "app/src/main/java/demo/File.java"; p.parent.mkdir(parents=True); p.write_bytes(b"ok\n")
            base = commit(); self.assertEqual(run(base, base).returncode, 0)
            p.write_bytes(b"ok\nprivate-one \r\nprivate-two \n")
            bad = root / "scripts" / "new\n::error::.sh"; bad.parent.mkdir(); bad.write_bytes(b"new-secret \n")
            head = commit(); r = run(base, head)
            self.assertEqual(r.returncode, subprocess.run(["git", "diff", "--check", base, head],
                                                         cwd=d, capture_output=True).returncode)
            self.assertEqual(r.returncode, 2)
            self.assertIn(b"diagnostics=2 | CRLF-added=1 | lines=2,3", r.stdout)
            self.assertIn(b"withheld: 1", r.stdout)
            for item in (b"private-", b"new-secret", b"::error::", b"trailing whitespace"):
                self.assertNotIn(item, r.stdout + r.stderr)
            self.assertNotEqual(run("f"*40, head).returncode, 0)
            self.assertNotEqual(run("--exit-code", head).returncode, 0)
