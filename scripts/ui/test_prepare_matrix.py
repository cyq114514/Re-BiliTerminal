"""Exercise the actual GitHub output and verify ordinary lane selection is preserved."""
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

SCRIPT = Path(__file__).with_name("prepare-matrix.py")
COMMIT = "1" * 40
NORMAL = ["standard-phone", "square-watch"]
WATCHES = ["round-watch", "square-watch"]
PR = ["round-watch", "small-phone"]
ALL = ["round-watch", "small-phone", "standard-phone", "square-watch"]


def push_payload(message="test: exercise both watches\n\n[watch-regression]", **edits):
    return {
        "ref": "refs/heads/main",
        "after": COMMIT,
        "created": False,
        "deleted": False,
        "forced": False,
        "head_commit": {"id": COMMIT, "message": message},
        **edits,
    }


class PrepareMatrixTest(unittest.TestCase):
    def run_matrix(self, event="push", ref="main", payload=None, inputs="", sha=COMMIT, cwd=None, scope=None):
        with tempfile.TemporaryDirectory() as temporary:
            event_file = Path(temporary) / "event.json"
            output_file = Path(temporary) / "output"
            if payload is not None:
                event_file.write_text(payload if isinstance(payload, str) else json.dumps(payload),
                                      encoding="utf-8")
            env = dict(os.environ, EVENT_NAME=event, REF_NAME=ref, UI_DEVICES=inputs,
                       GITHUB_SHA=sha, GITHUB_REF=ref, GITHUB_REPOSITORY="owner/repo", GITHUB_EVENT_PATH=str(event_file), GITHUB_OUTPUT=str(output_file))
            args = []
            if scope is not None:
                args.append("--candidate-scope")
                env.update(BASE_SHA=scope[0], HEAD_SHA=scope[1])
            subprocess.run([sys.executable, str(SCRIPT), *args], check=True, env=env, cwd=cwd, capture_output=True, text=True)
            output = dict(line.split("=", 1) for line in output_file.read_text(encoding="utf-8").splitlines())
        devices = [item["id"] for item in json.loads(output["matrix"])["include"]]
        self.assertEqual("true" if devices else "false", output["has_ui"])
        return devices

    def test_device_gate_shares_logic_and_does_not_write_job_output(self):
        with tempfile.TemporaryDirectory() as temporary:
            event_file = Path(temporary) / "event.json"
            output_file = Path(temporary) / "output"
            event_file.write_text(json.dumps(push_payload()), encoding="utf-8")
            env = dict(os.environ, GITHUB_EVENT_NAME="push", GITHUB_REF="refs/heads/main",
                       GITHUB_SHA=COMMIT, GITHUB_EVENT_PATH=str(event_file), GITHUB_OUTPUT=str(output_file))
            command = [sys.executable, str(SCRIPT), "--check-watch-regression"]
            active = subprocess.run(command, env=env, capture_output=True, text=True)
            self.assertEqual(0, active.returncode)
            self.assertEqual("", active.stdout)
            self.assertFalse(output_file.exists())
            env["GITHUB_REF"] = "refs/heads/other"
            inactive = subprocess.run(command, env=env, capture_output=True, text=True)
            self.assertEqual(1, inactive.returncode)

    def test_normal_main_push_uses_existing_default(self):
        self.assertEqual(NORMAL, self.run_matrix(payload=push_payload("ordinary commit")))
        self.assertEqual(NORMAL, self.run_matrix(payload=push_payload("普通提交"), inputs="round-watch"))

    def test_exact_head_token_runs_both_watch_shapes(self):
        self.assertEqual(WATCHES, self.run_matrix(payload=push_payload()))
        self.assertEqual(WATCHES, self.run_matrix(ref="refs/heads/main", payload=push_payload()))

    def test_only_standalone_case_sensitive_token_counts(self):
        for text in ("x[watch-regression]", "[watch-regression]-candidate", "[WATCH-REGRESSION]",
                     "[watch-regression-extra]", "［watch-regression］"):
            with self.subTest(text=text):
                self.assertEqual(NORMAL, self.run_matrix(payload=push_payload(text)))

    def test_message_on_other_commit_does_not_select_watches(self):
        payload = push_payload("HEAD without token", commits=[
            {"id": "2" * 40, "message": "[watch-regression]"},
            {"id": COMMIT, "message": "HEAD without token"},
        ])
        self.assertEqual(NORMAL, self.run_matrix(payload=payload))

    def test_payload_must_match_ref_and_checkout_sha(self):
        for payload in (push_payload(ref="refs/heads/other"), push_payload(after="2" * 40),
                        push_payload(head_commit={"id": "2" * 40, "message": "[watch-regression]"})):
            self.assertEqual(NORMAL, self.run_matrix(payload=payload))
        self.assertEqual(NORMAL, self.run_matrix(ref="other", payload=push_payload()))
        self.assertEqual(NORMAL, self.run_matrix(sha="", payload=push_payload()))

    def test_branch_creation_force_push_deletion_do_not_activate(self):
        for flag in ("created", "deleted", "forced"):
            with self.subTest(flag=flag):
                self.assertEqual(NORMAL, self.run_matrix(payload=push_payload(**{flag: True})))

    def test_malformed_or_missing_event_data_uses_default(self):
        for payload in (None, "{", "[]", push_payload(head_commit=None), push_payload(["[watch-regression]"])):
            self.assertEqual(NORMAL, self.run_matrix(payload=payload))

    def test_pr_watch_opt_in_is_exact_and_keeps_default_lanes(self):
        with tempfile.TemporaryDirectory() as repo:
            def git(*args):
                return subprocess.run(["git", *args], cwd=repo, check=True, text=True,
                                      capture_output=True).stdout.strip()
            git("init", "-q", "-b", "main")
            git("config", "user.email", "test@example.invalid")
            git("config", "user.name", "Test")
            git("commit", "--allow-empty", "-qm", "main [watch-regression]")
            git("checkout", "-qb", "topic")
            git("commit", "--allow-empty", "-qm", "topic [watch-regression]")
            git_head = git("rev-parse", "HEAD")
            git("checkout", "-q", "main")
            git("merge", "--no-ff", "-qm", "merge", "topic")
            checked_out = git("rev-parse", "HEAD")
            def matrix(ref="42/merge", sha=checked_out):
                return self.run_matrix(event="pull_request", ref=ref, sha=sha, cwd=repo)
            self.assertEqual(PR + ["square-watch"], matrix())
            self.assertEqual(PR + ["square-watch"], matrix(ref="refs/pull/42/merge"))
            self.assertEqual(PR, matrix(ref="42/head"))
            self.assertEqual(PR, matrix(sha=COMMIT))
            git("checkout", "--detach", "-q", git_head)
            self.assertEqual(PR, matrix(sha=git_head))
            git("commit", "--allow-empty", "-qm", "ordinary [watch-regression]-no")
            git("checkout", "-q", "main")
            git("merge", "--no-ff", "-qm", "merge [watch-regression]", "-")
            self.assertEqual(PR, matrix(sha=git("rev-parse", "HEAD")))

    def test_production_matrix_step_routes_exact_event_ids(self):
        import yaml  # same dependency as the repository workflow validator
        workflow = SCRIPT.parents[2] / ".github/workflows/ci.yml"
        with workflow.open() as stream:
            job = yaml.load(stream, Loader=yaml.BaseLoader)["jobs"]["ui-prepare"]
        [step] = [s for s in job["steps"] if s.get("id") == "matrix"]
        self.assertEqual("python3 scripts/ui/prepare-matrix.py --candidate-scope", step["run"])
        self.assertEqual("${{ github.event.pull_request.base.sha }}", step["env"]["BASE_SHA"])
        self.assertEqual("${{ github.event.pull_request.head.sha }}", step["env"]["HEAD_SHA"])

    def test_standard_job_pins_same_abi_as_actual_matrix_and_action(self):
        import yaml
        workflow = SCRIPT.parents[2] / ".github/workflows/ci.yml"
        with workflow.open() as stream:
            jobs = yaml.load(stream, Loader=yaml.BaseLoader)["jobs"]
        job=jobs["ui-smoke"]
        self.assertIn("CI_EXPECTED_ABI",job["env"])
        self.assertEqual(job["env"]["CI_EXPECTED_ABI"],"${{ matrix.arch }}")
        self.assertEqual(job["env"]["UI_ARCH"],"${{ matrix.arch }}")
        [emulator]=[step for step in job["steps"] if step.get("id")=="emulator"]
        self.assertEqual(emulator["with"]["arch"],"${{ matrix.arch }}")
        with tempfile.TemporaryDirectory() as temporary:
            output=Path(temporary)/"output"
            env=dict(os.environ,EVENT_NAME="workflow_dispatch",REF_NAME="main",
                     UI_DEVICES="all",GITHUB_OUTPUT=str(output))
            subprocess.run([sys.executable,str(SCRIPT)],env=env,check=True,capture_output=True,text=True)
            matrix=json.loads(dict(line.split("=",1) for line in output.read_text().splitlines())["matrix"])
        self.assertEqual([item["id"] for item in matrix["include"]],ALL)
        self.assertEqual([item["arch"] for item in matrix["include"]],["x86"]*len(ALL))
        [pilot]=[step for step in jobs["cache-pilot"]["steps"] if step.get("id")=="emulator"]
        self.assertIn("CI_EXPECTED_ABI=x86",pilot["with"]["script"])

    def test_exact_evidence_change_routes_all_profiles_once(self):
        # Real git trees, including a move *out* of the contract directory.
        for path, renamed, message, expected in [
            ("app/src/main/example.txt", False, "ordinary", PR),
            ("unrelated/test.txt", False, "[watch-regression]", PR + ["square-watch"]),
            ("scripts/ui/contracts/lane.json", True, "[watch-regression]", ALL),
            (".github/workflows/ci.yml", False, "workflow", ALL),
            ("scripts/ui/run-on-device.sh", False, "common runner", ALL),
            ("scripts/ui/prepare-media-tools.sh", False, "media prerequisite for all hosted watch/small lanes", ALL),
            ("scripts/ui/make-report.py", False, "reporter", ALL),
            ("scripts/junit_evidence.py", False, "parser", ALL),
            ("scripts/ci_emulator/preflight.py", False, "preflight", ALL),
            ("scripts/ui/contracts-lookalike.json", False, "unrelated", PR),
        ]:
            with self.subTest(path=path), tempfile.TemporaryDirectory() as repo:
                root = Path(repo)
                def git(*args):
                    return subprocess.check_output(["git", *args], cwd=root, text=True).strip()
                git("init", "-q", "-b", "main")
                git("config", "user.email", "test@example.invalid")
                git("config", "user.name", "Test")
                file = root / path
                file.parent.mkdir(parents=True, exist_ok=True)
                file.write_text("before\n")
                git("add", ".")
                git("commit", "-qm", "base")
                base = git("rev-parse", "HEAD")
                git("checkout", "-qb", "topic")
                if renamed:
                    file.rename(root / "ordinary.txt")
                else:
                    file.write_text("after\n")
                git("add", "-A")
                git("commit", "-qm", message)
                head = git("rev-parse", "HEAD")
                git("checkout", "-q", "main")
                git("merge", "-q", "--no-ff", "-m", "merge", "topic")
                merge = git("rev-parse", "HEAD")
                def matrix(b=base, h=head, m=merge):
                    return self.run_matrix(event="pull_request", ref="42/merge", sha=m,
                                           cwd=root, scope=(b, h))
                self.assertEqual(expected, matrix())
                if expected == PR:
                    self.assertEqual(ALL, matrix(b=head, h=base))  # swapped parents
                    self.assertEqual(ALL, matrix(m=COMMIT))  # wrong checkout
                self.assertEqual(NORMAL, self.run_matrix(payload=push_payload("ordinary"),
                                                         cwd=root, scope=(base, head)))

    def test_pr_tag_schedule_and_dispatch_are_unchanged(self):
        event_data = push_payload()
        self.assertEqual([], self.run_matrix(ref="refs/tags/v1.5.2", payload=event_data))
        self.assertEqual(PR, self.run_matrix(event="pull_request", payload=event_data))
        self.assertEqual(ALL, self.run_matrix(event="schedule", payload=event_data))
        self.assertEqual(ALL, self.run_matrix(event="workflow_dispatch", inputs="all", payload=event_data))
        self.assertEqual(["square-watch"], self.run_matrix(event="workflow_dispatch", inputs="square-watch",
                                                         payload=event_data))
        self.assertEqual([], self.run_matrix(event="unknown", payload=event_data))


if __name__ == "__main__":
    unittest.main()
