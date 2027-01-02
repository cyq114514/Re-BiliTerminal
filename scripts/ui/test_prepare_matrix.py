"""Exercise the actual GitHub output and verify ordinary lane selection is preserved."""
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import unittest
from unittest.mock import patch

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
    def run_matrix(self, event="push", ref="main", payload=None, inputs="", sha=COMMIT, cwd=None, scope=None, return_scope=False):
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
        return (devices, output["ui_scope"]) if return_scope else devices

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
            ("app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/SettingsAcceptance.java", False, "settings evidence", ALL),
            ("app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/SettingsAcceptance.java", True, "moved evidence", ALL),
            ("app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/SettingsAcceptanceExtra.java", False, "lookalike", PR),
            ("app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/HiwearManualAnnouncementContract.java",
             False, "manual HiWear marker evidence", ALL),
            ("app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/HiwearManualAnnouncementContractOther.java",
             False, "unrelated lookalike", PR),
            ("app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/HiwearPaintTiming.java",
             False, "manual HiWear marker timing", ALL),
            ("app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/HiwearPaintTimingOther.java",
             False, "unrelated lookalike", PR),
            ("app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/OfflineFeedDeviceEvidence.java",
             False, "shared complete glyph and capture evidence", ALL),
            ("app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/OfflineFeedDeviceEvidenceOther.java",
             False, "unrelated lookalike", PR),

            ("app/src/main/java/com/RobinNotBad/BiliClient/ui/widget/AboutMarqueeScrollView.java",
             False, "About viewport", ALL),
            ("app/src/main/res/layout/activity_setting_about.xml", False, "About layout", ALL),
            ("app/src/main/java/com/RobinNotBad/BiliClient/ui/widget/AboutMarqueeScrollViewOther.java",
             False, "unrelated widget", PR),
            ("app/src/main/res/layout/activity_setting_about_other.xml", False, "unrelated layout", PR),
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


    def test_picker_settings_specialized_scope_is_additive_and_keeps_exact_devices(self):
        import yaml
        spec = yaml.load((SCRIPT.parents[2] / ".github/workflows/settings-acceptance.yml").read_text(),
                         Loader=yaml.BaseLoader)
        self.assertEqual({"workflow_dispatch", "push", "pull_request"}, set(spec["on"]))
        self.assertEqual({"branches": ["feature/settings-reglass"]}, spec["on"]["push"])
        pr = spec["on"]["pull_request"]
        self.assertEqual({"branches", "paths"}, set(pr))
        self.assertEqual(pr["branches"], ["main"])
        expected_old = {
            ".github/workflows/settings-acceptance.yml", "scripts/ui/settings-acceptance.sh",
            "scripts/ui/test_settings_native_square.py", "scripts/ci_pair/**", "scripts/short-video-ci/pair.py",
        }
        expected_picker = {
            "app/src/androidTest/java/com/RobinNotBad/BiliClient/ui/SettingsAcceptance.java",
            "app/src/main/java/com/RobinNotBad/BiliClient/activity/settings/SettingPrefActivity.java",
            "app/src/main/java/com/RobinNotBad/BiliClient/util/PickImageUtil.java",
            "app/src/main/java/com/RobinNotBad/BiliClient/util/SettingSchema.java",
            "app/src/main/java/com/RobinNotBad/BiliClient/util/SharedPreferencesUtil.java",
            "app/src/main/java/com/RobinNotBad/BiliClient/util/SettingsBackupUtil.java",
        }
        self.assertEqual(len(pr["paths"]), len(expected_old | expected_picker))
        self.assertEqual(set(pr["paths"]), expected_old | expected_picker)
        settings = spec["jobs"]["settings"]
        self.assertEqual(settings["needs"], "pair")
        self.assertEqual(settings["if"], "${{ !cancelled() }}")
        self.assertEqual(settings["strategy"]["fail-fast"], "false")
        self.assertEqual([(d["api"], d["shape"]) for d in settings["strategy"]["matrix"]["include"]],
                         [("19", "legacy-square"), ("21", "phone"), ("28", "round"), ("30", "square")])

    def test_l1_trigger_never_filters_pr_paths(self):
        import yaml
        document = SCRIPT.parents[2] / ".github/workflows/ci.yml"
        spec = yaml.load(document.read_text(), Loader=yaml.BaseLoader)
        self.assertEqual({"branches": ["main"]}, spec["on"]["pull_request"])
        for job in ("checks", "build", "unit-test"):
            self.assertNotIn("if", spec["jobs"][job])
        self.assertEqual("[build, ui-prepare]".strip("[]").split(", "),
                         spec["jobs"]["ui-smoke"]["needs"])

    def test_previously_excluded_plain_doc_must_have_exact_frozen_proof(self):
        # Tests operate on actual git objects and a depth-2 checkout, not a
        # mocked changed-files list, including old filter's 300 path boundary.
        for kind, expected in (
            ("plain", []),
            ("plain-unicode", []),
            ("mixed", PR),
            ("shared-resource", PR),
            ("governance", ALL),
            ("unknown-doc", ALL),
            ("unknown-leaf", ALL),
            ("site", ALL),
            ("rename", ALL),
            ("delete", ALL),
            ("symlink", ALL),
            ("executable", ALL),
            ("many", ALL),
            ("fork", ALL),
            ("event-missing", ALL),
            ("event-wrong-count", ALL),
            ("event-stale-head", ALL),
            ("multicommit", ALL),
            ("merge-tree-changed", ALL),
            ("watch-token", PR + ["square-watch"]),
            ("watch-token-show-failed", ALL),
            ("watch-token-show-empty", ALL),
            ("watch-token-show-wrong", ALL),
            ("plain-show-failed", ALL),
            ("plain-show-parents-failed", ALL),
            ("raw-truncated", ALL),
            ("raw-invalid-utf8", ALL),
            ("raw-invalid-utf8-show-wrong", ALL),
            ("raw-no-trailing-newline", []),
            ("raw-marker-no-trailing-newline", PR + ["square-watch"]),
            ("raw-marker-no-trailing-newline-show-failed", ALL),
            ("raw-marker-no-trailing-newline-show-wrong", ALL),
            ("raw-control-byte", ALL),
            ("raw-unknown-encoding", ALL),
            ("config", ALL),
        ):
            with self.subTest(kind=kind), tempfile.TemporaryDirectory() as repo, tempfile.TemporaryDirectory() as shallow:
                root = Path(repo)
                def git(*args, directory=root):
                    return subprocess.check_output(["git", *args], cwd=directory, text=True,
                                                   stderr=subprocess.DEVNULL).strip()
                def put(path, contents):
                    file = root / path
                    file.parent.mkdir(parents=True, exist_ok=True)
                    file.write_text(contents, encoding="utf-8")
                git("init", "-q", "-b", "main")
                git("config", "user.email", "test@example.invalid")
                git("config", "user.name", "Test")
                put("docs/README.md", "before\n")
                put("docs/modules/player.md", "before\n")
                put("app/src/main/example.txt", "before\n")
                git("add", ".")
                git("commit", "-qm", "base")
                base = git("rev-parse", "HEAD")
                git("checkout", "-qb", "topic")
                put("docs/README.md", "after\n")
                put("docs/audit/ci-2.1-baseline-20261231.md", "new report\n")
                if kind == "mixed":
                    put("app/src/main/example.txt", "changed\n")
                elif kind == "shared-resource":
                    put("app/src/main/res/values/colors.xml", "<resources/>\n")
                elif kind == "governance":
                    put("AGENTS.md", "review policy\n")
                elif kind == "unknown-doc":
                    put("docs/development/ci.md", "policy\n")
                elif kind == "unknown-leaf":
                    put("docs/modules/agent-policy.md", "unknown leaf\n")
                elif kind == "site":
                    put("site/main.js", "change\n")
                elif kind == "rename":
                    (root/"docs/modules/player.md").rename(root/"docs/modules/settings.md")
                elif kind == "delete":
                    (root/"docs/modules/player.md").unlink()
                elif kind == "symlink":
                    (root/"docs/modules/network.md").symlink_to("../../app/src/main/example.txt")
                elif kind == "executable":
                    (root/"docs/README.md").chmod(0o755)
                elif kind == "many":
                    for i in range(300):
                        put(f"docs/audit/ci-2.1-baseline-{20260101+i}.md", "report\n")
                elif kind == "config":
                    put(".github/workflows/ci.yml", "change\n")
                git("add", "-A")
                if kind.startswith("watch-token"):
                    git("commit", "-qm", "docs", "-m", "[watch-regression]")
                else:
                    git("commit", "-qm", "文档更新" if kind == "plain-unicode" else "docs")
                if kind.startswith("raw-") and kind != "raw-truncated":
                    # A real commit object with a valid hash but a malformed or
                    # non-standard message. Keep its direct parent and tree.
                    raw_commit = subprocess.check_output(["git", "cat-file", "commit", "HEAD"], cwd=root)
                    header, _, body = raw_commit.partition(b"\n\n")
                    if kind.startswith("raw-invalid-utf8"):
                        body = b"docs \xff\n"
                    elif kind == "raw-no-trailing-newline":
                        body = b"docs"
                    elif kind.startswith("raw-marker-no-trailing-newline"):
                        body = b"docs\n\n[watch-regression]"
                    elif kind == "raw-control-byte":
                        body = b"docs \x1b\n"
                    else:
                        header += b"\nencoding ISO-8859-1"
                    malformed = header + b"\n\n" + body
                    oid = subprocess.check_output(["git", "hash-object", "-t", "commit", "-w", "--stdin"],
                                                  cwd=root, input=malformed).decode("ascii").strip()
                    git("reset", "-q", "--hard", oid)
                if kind == "multicommit":
                    put("docs/modules/player.md", "second commit\n")
                    git("add", "-A")
                    git("commit", "-qm", "another")
                head = git("rev-parse", "HEAD")
                git("checkout", "-q", "main")
                git("merge", "-q", "--no-ff", "-m", "merge", "topic")
                if kind == "merge-tree-changed":
                    put("docs/modules/player.md", "merge-only change\n")
                    git("add", "-A")
                    git("commit", "--amend", "--no-edit", "-q")
                merge = git("rev-parse", "HEAD")
                count = len(git("diff", "--no-renames", "--name-only", base, merge).splitlines())
                identity = {"full_name": "owner/repo", "id": 42}
                payload = {
                    "action": "synchronize", "number": 42, "repository": identity,
                    "pull_request": {
                        "number": 42, "state": "open", "changed_files": count,
                        "base": {"ref": "main", "sha": base, "repo": identity},
                        "head": {"ref": "topic", "sha": head,
                                 "repo": {"full_name": "other/repo", "id": 43} if kind == "fork" else identity},
                    },
                }
                if kind == "event-missing":
                    payload = None
                elif kind == "event-wrong-count":
                    payload["pull_request"]["changed_files"] = count + 1
                elif kind == "event-stale-head":
                    payload["pull_request"]["head"]["sha"] = base
                shallow_root = Path(shallow) / "checkout"
                # file:// explicitly asks Git to respect the shallow boundary,
                # rather than treating this as a local full clone.
                subprocess.run(["git", "clone", "-q", "--depth=2", "--no-tags",
                                root.as_uri(), str(shallow_root)], check=True)
                self.assertEqual(merge, git("rev-parse", "HEAD", directory=shallow_root))
                # Use real git for every operation except the deliberately
                # injected read failure/incorrect output. In particular, the
                # raw marker tests use the authentic, unchanged commit object.
                test_path = os.environ["PATH"]
                if "-show-" in kind or kind == "raw-truncated":
                    real_git = shutil.which("git")
                    self.assertIsNotNone(real_git)
                    shim_dir = Path(shallow) / "git-shim"
                    shim_dir.mkdir()
                    shim = shim_dir / "git"
                    shim.write_text(f"""#!{sys.executable}
import os, subprocess, sys
mode = {kind!r}
real = {real_git!r}
args = sys.argv[1:]
if args[:3] == ["show", "-s", "--format=%B"]:
    if mode.endswith("show-failed"):
        sys.exit(73)
    if mode.endswith("show-empty"):
        sys.exit(0)
    if mode.endswith("show-wrong"):
        print("docs")
        sys.exit(0)
if args[:3] == ["show", "-s", "--format=%H %P"] and mode.endswith("show-parents-failed"):
    sys.exit(73)
if args[:2] == ["cat-file", "commit"] and mode == "raw-truncated":
    raw = subprocess.check_output([real, *args])
    sys.stdout.buffer.write(raw.split(b"\\n\\n", 1)[0])
    sys.exit(0)
os.execv(real, [real, *args])
""", encoding="utf-8")
                    shim.chmod(0o755)
                    test_path = str(shim_dir) + os.pathsep + os.environ["PATH"]
                with patch.dict(os.environ, {"PATH": test_path}):
                    actual, scope = self.run_matrix(event="pull_request", ref="42/merge",
                        payload=payload, sha=merge, cwd=shallow_root, scope=(base, head), return_scope=True)
                self.assertEqual(expected, actual)
                self.assertEqual("NOT_REQUIRED" if not expected else "SELECTED", scope)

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
