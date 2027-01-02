"""Host controls for the actual APK-set provenance functions (no Android/REST).

Synthetic service receipts, real host Git/ZIP/member bytes and a disposable
keytool key. They do not replace the actual Actions artifact round trip or the
Android 19/21/28/30 device lanes.
"""
import copy
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import time
import unittest
from unittest import mock
import zipfile

import apk_pair as pair

D = "a" * 64
E = "9" * 64
B = "b" * 40
H = "c" * 40
M = "d" * 40
T = "e" * 40
PIN = "96639cf3d23511f7e0d00e52bd915c3e72e4b0ad"
WF = ".github/workflows/settings-acceptance.yml"
REF = pair.core.REPO + "/" + WF
PROFILE = pair.PROFILES[WF]
BASE = {"commit": PIN, "tree": "f" * 40, "checkout": "settings-baseline"}
SCRATCH = None
COUNTER = iter(range(1, 10 ** 6))


def setUpModule():
    global SCRATCH
    # Resolve like the runners' RUNNER_TEMP: identity checks compare real paths.
    SCRATCH = Path(tempfile.mkdtemp()).resolve()


def tearDownModule():
    for entry in SCRATCH.iterdir():
        subprocess.run(["chmod", "-R", "u+w", str(entry)], capture_output=True)
    subprocess.run(["rm", "-rf", str(SCRATCH)], capture_output=True)


def mutate(value, *changes):
    value = copy.deepcopy(value)
    for path, data in changes:
        target = value
        for part in path[:-1]:
            target = target[part]
        target[path[-1]] = data
    return value


def environment(event="pull_request", profile=PROFILE):
    api, shape = sorted(profile["lanes"])[0]
    env = {"GITHUB_ACTIONS": "true", "GITHUB_REPOSITORY": pair.core.REPO,
           "GITHUB_REPOSITORY_ID": str(pair.core.REPO_ID), "GITHUB_RUN_ID": "1001",
           "GITHUB_JOB": profile["consumer"], "PAIR_RESULT": "success", "PAIR_PRODUCER_ATTEMPT": "1",
           "PAIR_ARTIFACT_ID": "2001", "PAIR_ARTIFACT_DIGEST": D, "PAIR_SUBJECT_SHA256": D,
           "PAIR_API": api, "PAIR_SHAPE": shape, "GITHUB_RUN_ATTEMPT": "2",
           "GITHUB_SHA": M}
    refs = {"pull_request": ("refs/pull/335/merge",) * 2,
            "push": ("refs/heads/feature/settings-reglass",) * 2,
            "workflow_dispatch": ("refs/heads/main",) * 2}
    env["GITHUB_EVENT_NAME"] = event
    env["GITHUB_REF"] = refs[event][0]
    env["GITHUB_WORKFLOW_REF"] = pair.core.REPO + "/" + profile["workflow"] + "@" + refs[event][1]
    return env


def event(name="pull_request"):
    repo = {"id": pair.core.REPO_ID, "full_name": pair.core.REPO}
    if name == "pull_request":
        return {"number": 335, "repository": repo,
                "pull_request": {"number": 335,
                                 "base": {"ref": "main", "sha": B, "repo": repo},
                                 "head": {"sha": H, "repo": {"id": 999, "full_name": "fork/test"}}}}
    if name == "push":
        return {"repository": repo, "ref": "refs/heads/feature/settings-reglass", "after": M}
    return {"repository": repo, "ref": "main"}


def event_env(ev, env=None):
    path = SCRATCH / ("event-%d.json" % next(COUNTER))
    path.write_text(json.dumps(ev))
    return dict(env or environment(), GITHUB_EVENT_PATH=str(path))


def source(ev=None, env=None, actual=None):
    checkout = actual or {"commit": M, "tree": T, "parents": [B, H]}
    with mock.patch.object(pair, "commit", return_value=checkout) as commit:
        value = pair.source(SCRATCH, event_env(ev or event(), env), PROFILE)
    return value, commit


def producer_env(root, **changes):
    # RUNNER_TEMP is a sibling of the checkout, as on a hosted runner.
    temp = root.parent / (root.name + "-runner-temp")
    temp.mkdir()
    env = dict(environment("pull_request"), GITHUB_JOB="pair", GITHUB_RUN_ATTEMPT="1",
               RUNNER_TEMP=str(temp), GITHUB_OUTPUT=str(temp / "step-output"),
               ANDROID_USER_HOME=str(temp / pair.HOME),
               CI_PAIR_TOOLCHAIN_DIR=str(temp / "toolchain"))
    env.update(changes)
    return temp, env


def synthetic_repo(root):
    """Both source trees with exactly the files whose hashes the recipes bind."""
    for name in pair.CANDIDATE_INPUTS + tuple(pair.PROFILES):
        path = root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text("synthetic candidate input " + name + "\n")
    for name in pair.BASELINE_INPUTS:
        path = root / BASE["checkout"] / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text("synthetic baseline input " + name + "\n")


def toolchain():
    def pkg(rev):
        return {"revision": rev, "properties_sha256": D}
    return {"agp": "8.10.0", "gradle": "8.14.3", "java_vendor": "Eclipse Adoptium",
            "java_version": "17.0.21", "java_runtime": "17.0.21+2", "compile_sdk": 33,
            "build_tools": "35.0.0",
            "packages": {"platform": pkg("3"), "build_tools": pkg("35.0.0"),
                         "ndk": pkg("27.0.12077973"), "cmake": pkg("3.22.1")}}


def apk_record(name, content):
    role = name.split("-", 1)[0]
    test = name.endswith("-androidTest.apk")
    return {"role": role, "sha256": pair.core.bytes_hash(content), "size": len(content),
            "certificate_sha256": D,
            "version_code": None if test else ("20261214" if role == "baseline" else "20261221"),
            "version_name": None if test else ("1.5.2" if role == "baseline" else "1.6.1"),
            "packaged": {k: {"count": 1, "sha256": D} for k in ("resources", "native", "dex")}}


def subject(s, r, base, apks, attempt="1", profile=PROFILE):
    return {"schema": 1, "mechanism": pair.MECHANISM, "profile": profile["key"],
            "source": s, "baseline": base, "recipe": r, "producer_attempt": attempt,
            "toolchain": {role: toolchain() for role in profile["roles"]},
            "signer": {"certificate_sha256": D}, "apks": apks}


def create_set(folder, s=None, r=None, base=None):
    """Real member bytes plus a subject consistent with the given identities."""
    repo = folder.parent / "repo"
    if not repo.exists():
        repo.mkdir()
        synthetic_repo(repo)
    s = s or source()[0]
    r = r or pair.recipes(repo, PROFILE)
    apks = {}
    folder.mkdir()
    for role in PROFILE["roles"]:
        for name in PROFILE["apks"][role]:
            content = ("synthetic apk " + name).encode()
            (folder / name).write_bytes(content)
            apks[name] = apk_record(name, content)
    data = subject(s, r, BASE if base is None else base, apks)
    raw = pair.core.canonical(data)
    (folder / "subject.json").write_bytes(raw)
    return s, r, data, apks, dict(environment(), PAIR_SUBJECT_SHA256=pair.core.bytes_hash(raw))


def archive_of(folder, target, names=None):
    with zipfile.ZipFile(target, "w", zipfile.ZIP_DEFLATED) as archive:
        for name in (sorted(pair.members(PROFILE)) if names is None else names):
            archive.write(folder / name, name)
    return target.read_bytes()


class ProfileTests(unittest.TestCase):
    def test_profile_is_selected_by_the_running_workflow_file(self):
        for suffix in ("@refs/pull/335/merge", "@refs/heads/main", "@refs/tags/v1.6.1"):
            self.assertIs(pair.select(environment()), PROFILE)
            self.assertIs(pair.select(dict(environment(), GITHUB_WORKFLOW_REF=REF + "@" + suffix.split("@")[1])),
                          PROFILE)
        for ref in ("", "fork/repo/" + WF + "@refs/heads/main", REF + "x@refs/heads/main",
                    pair.core.REPO + "/.github/workflows/ci.yml@refs/heads/main", REF):
            with self.subTest(ref=ref), self.assertRaises(ValueError):
                pair.select(dict(environment(), GITHUB_WORKFLOW_REF=ref))

    def test_members_and_staging_are_role_prefixed_and_complete(self):
        self.assertEqual(pair.members(PROFILE), {
            "subject.json", "baseline-app-debug.apk", "candidate-app-debug.apk",
            "candidate-app-debug-androidTest.apk"})
        self.assertEqual(set(PROFILE["staging"]), pair.members(PROFILE) - {"subject.json"})
        for role, apks in PROFILE["apks"].items():
            for name in apks:
                self.assertEqual(name.split("-", 1)[0], role)
        self.assertEqual(PROFILE["staging"]["baseline-app-debug.apk"],
                         "settings-baseline/" + pair.APP_APK)
        self.assertEqual(PROFILE["baseline"]["commit"], PIN)
        self.assertEqual(PROFILE["roles"], ("baseline", "candidate"))

    def test_recipes_hash_their_own_tree_and_declare_the_exact_build(self):
        repo = SCRATCH / "recipe-repo"
        repo.mkdir()
        synthetic_repo(repo)
        r = pair.recipes(repo, PROFILE)
        self.assertEqual(set(r), {"baseline", "candidate"})
        self.assertEqual(r["baseline"]["tasks"], [":app:assembleDebug"])
        self.assertEqual(r["baseline"]["properties"], [])
        self.assertEqual(r["candidate"]["tasks"], [":app:assembleDebug", ":app:assembleDebugAndroidTest"])
        self.assertEqual(r["candidate"]["properties"], ["kitkatWatchUiTest"])
        self.assertEqual(r["candidate"]["runner"], pair.core.RUNNER)
        self.assertEqual(r["candidate"]["test_package"], pair.core.APP + ".test")
        self.assertNotIn("runner", r["baseline"])
        self.assertIn(pair.CORE, r["candidate"]["inputs"])
        self.assertIn(WF, r["candidate"]["inputs"])
        self.assertNotIn("scripts/legacy-resources/hiwear_primary_dex.py", r["baseline"]["inputs"])
        before = copy.deepcopy(r)
        (repo / "settings-baseline" / "app" / "build.gradle").write_text("changed baseline\n")
        after = pair.recipes(repo, PROFILE)
        self.assertNotEqual(after["baseline"]["inputs"], before["baseline"]["inputs"])
        self.assertEqual(after["candidate"], before["candidate"])
        (repo / "app" / "build.gradle").write_text("changed candidate\n")
        changed = pair.recipes(repo, PROFILE)
        self.assertNotEqual(changed["candidate"]["inputs"], before["candidate"]["inputs"])
        self.assertEqual(changed["baseline"], after["baseline"])
        (repo / "gradlew").unlink()
        with self.assertRaises(ValueError):
            pair.recipes(repo, PROFILE)


class CommitTests(unittest.TestCase):
    def test_real_git_checkout_headers_and_cleanliness(self):
        with tempfile.TemporaryDirectory() as d:
            root = Path(d).resolve()
            def git(*args):
                return subprocess.check_output(["git", "-C", str(root), *args],
                                               stderr=subprocess.PIPE).decode().strip()
            git("init", "-q")
            git("config", "user.name", "Synthetic")
            git("config", "user.email", "synthetic@example.invalid")
            (root / "f").write_text("base")
            git("add", "f")
            git("commit", "-qm", "base")
            base = git("rev-parse", "HEAD")
            git("checkout", "-qb", "other")
            (root / "g").write_text("head")
            git("add", "g")
            git("commit", "-qm", "head")
            head = git("rev-parse", "HEAD")
            tree = git("rev-parse", "HEAD^{tree}")
            merge = git("commit-tree", tree, "-p", base, "-p", head, "-m", "synthetic merge")
            git("checkout", "-q", "--detach", merge)
            actual = pair.commit(root)
            self.assertEqual(actual, {"commit": merge, "tree": tree, "parents": [base, head]})
            git("branch", "merge-checkout", merge)
            with tempfile.TemporaryDirectory() as shallow_dir:
                shallow = Path(shallow_dir).resolve()
                subprocess.check_call(["git", "clone", "-q", "--depth=1", "--branch", "merge-checkout",
                                       root.as_uri(), str(shallow)], stderr=subprocess.PIPE)
                # checkout@v4 is depth=1; the raw commit still lists both parents.
                self.assertEqual(pair.commit(shallow)["parents"], [base, head])
            (root / "f").write_text("dirty")
            with self.assertRaises(ValueError):
                pair.commit(root)
            git("checkout", "--", "f")
            (root / "local.properties").symlink_to(root / "nonexistent")
            with self.assertRaises(ValueError):
                pair.commit(root)


class IdentityTests(unittest.TestCase):
    def test_pull_request_is_the_exact_ordered_merge(self):
        s, commit = source(actual={"commit": M, "tree": T, "parents": [B, H]})
        self.assertEqual(s, {"event": "pull_request", "repo": pair.core.REPO,
                             "repo_id": pair.core.REPO_ID, "run": "1001", "pr": 335,
                             "head_repo_id": 999, "ref": "refs/pull/335/merge", "head": H,
                             "commit": M, "tree": T, "parents": [B, H]})
        commit.assert_called_once_with(SCRATCH)

    def test_environment_and_payload_mismatch(self):
        for field, value in (("GITHUB_EVENT_NAME", "pull_request_target"), ("GITHUB_REPOSITORY", "fork/test"),
                             ("GITHUB_REPOSITORY_ID", "5"), ("GITHUB_REF", "refs/heads/main"),
                             ("GITHUB_SHA", H), ("GITHUB_RUN_ID", ""), ("GITHUB_ACTIONS", "false"),
                             ("GITHUB_RUN_ID", "01"), ("GITHUB_REPOSITORY_ID", 1367321164)):
            with self.subTest(field=field, value=value), self.assertRaises(ValueError):
                source(env=dict(environment(), **{field: value}))
        for path, value in ((("pull_request", "number"), 336), (("pull_request", "base", "sha"), H),
                            (("pull_request", "head", "sha"), B), (("pull_request", "base", "ref"), "dev"),
                            (("pull_request", "base", "repo", "full_name"), "fork/test"),
                            (("pull_request", "base", "repo", "id"), 99),
                            (("pull_request", "head", "repo", "id"), 0),
                            (("pull_request", "head", "repo", "id"), True),
                            (("repository", "id"), 99), (("repository", "full_name"), "fork/test")):
            with self.subTest(path=path), self.assertRaises(ValueError):
                source(ev=mutate(event(), (path, value)))
        for actual in ({"commit": M, "tree": T, "parents": [H, B]},
                       {"commit": M, "tree": T, "parents": [B]},
                       {"commit": M, "tree": T, "parents": [B, H, M]},
                       {"commit": M, "tree": "x" * 40, "parents": [B, H]},
                       {"commit": M, "tree": T, "parents": [B + " ", H]}):
            with self.subTest(actual=actual), self.assertRaises(ValueError):
                source(actual=actual)

    def test_push_and_dispatch_are_the_triggered_ref_tip(self):
        for name in ("push", "workflow_dispatch"):
            s = source(event(name), environment(name))[0]
            self.assertEqual((s["event"], s["head"], s["commit"], s["tree"]), (name, M, M, T))
            self.assertEqual(s["parents"], [B, H])
            self.assertEqual(s["head_repo_id"], pair.core.REPO_ID)
            self.assertNotIn("pr", s)
        self.assertEqual(source(event("push"), environment("push"))[0]["ref"],
                         "refs/heads/feature/settings-reglass")
        tag = dict(environment("workflow_dispatch"), GITHUB_REF="refs/tags/v1.6.1",
                   GITHUB_WORKFLOW_REF=REF + "@refs/tags/v1.6.1")
        self.assertEqual(source({"repository": event()["repository"], "ref": "v1.6.1"}, tag)[0]["ref"],
                         "refs/tags/v1.6.1")
        controls = [("push", event("push"), dict(environment("push"), GITHUB_REF="refs/tags/v1.6.1")),
                    ("push", event("push"), dict(environment("push"), GITHUB_WORKFLOW_REF=REF + "@refs/heads/other")),
                    ("push", mutate(event("push"), (("after",), H)), environment("push")),
                    ("push", mutate(event("push"), (("ref",), "other")), environment("push")),
                    ("push", mutate(event("push"), (("ref",), "feature/settings-reglass")), environment("push")),
                    ("push", mutate(event("push"), (("ref",), "refs/tags/v1.6.1")),
                     dict(environment("push"), GITHUB_REF="refs/tags/v1.6.1",
                          GITHUB_WORKFLOW_REF=REF + "@refs/tags/v1.6.1")),
                    ("push", mutate(event("push"), (("after",), None)), environment("push")),
                    ("workflow_dispatch", mutate(event(), (("ref",), "dev")), environment("workflow_dispatch")),
                    ("workflow_dispatch", mutate(event(), (("repository", "id"), 99)), environment("workflow_dispatch")),
                    ("workflow_dispatch", event(), dict(environment("workflow_dispatch"), GITHUB_REF="refs/pull/335/merge")),
                    ("workflow_dispatch", event(), dict(environment("workflow_dispatch"), GITHUB_REF="refs/heads/a b"))]
        for name, ev, env in controls:
            with self.subTest(name=name, ev=ev, ref=env["GITHUB_REF"]), self.assertRaises(ValueError):
                source(ev, env)
        # The Settings profile accepts these events; a profile may narrow them.
        narrow = dict(PROFILE, events=("pull_request",))
        with mock.patch.object(pair, "commit", return_value={"commit": M, "tree": T, "parents": [B, H]}), \
                self.assertRaises(ValueError):
            pair.source(SCRATCH, event_env(event("push"), environment("push")), narrow)

    def test_baseline_is_the_pinned_clean_checkout(self):
        with mock.patch.object(pair, "commit", return_value={"commit": PIN, "tree": BASE["tree"], "parents": []}) as c:
            self.assertEqual(pair.baseline(SCRATCH, PROFILE), BASE)
            c.assert_called_once_with(SCRATCH / "settings-baseline")
        # A commit determines its tree; only the pinned commit itself is compared.
        for actual in ({"commit": H, "tree": BASE["tree"], "parents": []},
                       {"commit": "0" * 40, "tree": BASE["tree"], "parents": []}):
            with self.subTest(actual=actual), mock.patch.object(pair, "commit", return_value=actual), \
                    self.assertRaises(ValueError):
                pair.baseline(SCRATCH, PROFILE)
        single = dict(PROFILE, baseline=None)
        self.assertIsNone(pair.baseline(SCRATCH, single))


class BindingTests(unittest.TestCase):
    def test_every_lane_binds_the_same_producer_attempt_and_artifact(self):
        for api, shape in sorted(PROFILE["lanes"]):
            b = pair.binding(dict(environment(), PAIR_API=api, PAIR_SHAPE=shape), PROFILE)
            self.assertEqual((b["producer_attempt"], b["device_attempt"], b["artifact_name"]),
                             ("1", "2", "settings-debug-apks-1"))
            self.assertEqual((b["api"], b["shape"]), (api, shape))
            self.assertEqual(b["artifact_id"], "2001")

    def test_producer_failure_wrong_lane_and_future_attempt_are_rejected(self):
        controls = [
            ("PAIR_RESULT", "skipped"), ("PAIR_RESULT", "failure"), ("PAIR_RESULT", ""),
            ("PAIR_ARTIFACT_ID", ""), ("PAIR_ARTIFACT_ID", "1,2"), ("PAIR_ARTIFACT_ID", "02001"),
            ("PAIR_ARTIFACT_ID", str(2 ** 53)), ("PAIR_ARTIFACT_DIGEST", "sha256:" + D),
            ("PAIR_SUBJECT_SHA256", ""), ("PAIR_PRODUCER_ATTEMPT", "3"),
            ("GITHUB_RUN_ATTEMPT", "0"), ("GITHUB_JOB", "pair"), ("GITHUB_RUN_ID", "0"),
            ("PAIR_API", "30"), ("PAIR_SHAPE", "round"), ("PAIR_API", "28"), ("PAIR_SHAPE", "square"),
            ("PAIR_API", 19), ("PAIR_SHAPE", None),
        ]
        for field, value in controls:
            with self.subTest(field=field, value=value), self.assertRaises(ValueError):
                pair.binding(dict(environment(), **{field: value}), PROFILE)
        for api, shape in (("30", "round"), ("28", "square"), ("19", "square"), ("21", "legacy-square")):
            with self.subTest(lane=(api, shape)), self.assertRaises(ValueError):
                pair.binding(dict(environment(), PAIR_API=api, PAIR_SHAPE=shape), PROFILE)


def service_metadata(s, b, profile):
    time = lambda sec: "2026-12-31T01:01:%02dZ" % sec
    rid = int(s["run"])
    artifact = {"id": int(b["artifact_id"]), "name": b["artifact_name"], "digest": "sha256:" + D,
                "expired": False, "size_in_bytes": 5000, "created_at": time(30),
                "workflow_run": {"id": rid, "repository_id": pair.core.REPO_ID,
                                 "head_repository_id": s["head_repo_id"], "head_sha": s["head"]}}
    workflow = {"id": rid, "path": profile["workflow"], "name": profile["workflow_name"],
                "event": s["event"], "run_attempt": int(b["device_attempt"]), "head_sha": s["head"],
                "repository": {"id": pair.core.REPO_ID}, "head_repository": {"id": s["head_repo_id"]}}
    jobs = {"total_count": 2, "jobs": [
        {"id": 3002, "name": profile["consumer"], "run_id": rid, "run_attempt": 1},
        {"id": 3001, "name": profile["producer"], "run_id": rid,
         "run_attempt": int(b["producer_attempt"]),
         "workflow_name": profile["workflow_name"], "head_sha": s["head"], "status": "completed",
         "conclusion": "success", "started_at": time(10), "completed_at": time(40),
         "steps": [{"name": "Build", "status": "completed", "conclusion": "failure", "started_at": time(11),
                    "completed_at": time(12)},
                   {"name": profile["upload_step"], "status": "completed", "conclusion": "success",
                    "started_at": time(20), "completed_at": time(31)}]}]}
    return s, b, artifact, workflow, jobs


def metadata(s=None, b=None):
    return service_metadata(s or source()[0], b or pair.binding(environment(), PROFILE), PROFILE)


class ServiceTests(unittest.TestCase):
    def test_exact_producer_attempt_job_and_artifact_of_this_run(self):
        s, b, art, w, jobs = metadata()
        r = pair.service_binding(s, b, PROFILE, art, w, jobs)
        self.assertEqual((r["producer_job_id"], r["archive_size"]), (3001, 5000))
        self.assertEqual((r["artifact_name"], r["api"]), ("settings-debug-apks-1", "19"))

    def test_stale_wrong_or_foreign_service_metadata_is_rejected(self):
        controls = {
            2: [("id", 99), ("expired", True), ("digest", "sha256:" + "b" * 64), ("size_in_bytes", 0),
                ("name", "settings-debug-apks-2"), ("name", "short-video-pair-1"), ("created_at", "2026-12-31T01:01:15Z"),
                ("created_at", "2026-12-31T01:01:35Z")],
            3: [("id", 99), ("name", "KitKat short-video playback"), ("event", "workflow_run"),
                ("event", "push"), ("head_sha", B), ("run_attempt", 1), ("path", ".github/workflows/ci.yml"),
                (("head_repository", "id"), 1), (("repository", "id"), 1)],
            4: [("total_count", 1), ("total_count", 3), ("jobs", [])],
        }
        for idx, values in controls.items():
            for path, value in values:
                if isinstance(path, tuple):
                    continue
                with self.subTest(index=idx, field=path, value=value), self.assertRaises(ValueError):
                    args = list(metadata())
                    args[idx][path] = value
                    pair.service_binding(*args[:2], PROFILE, *args[2:])
        for idx, path, value in ((2, ("workflow_run", "id"), 99), (2, ("workflow_run", "head_repository_id"), 1),
                                 (2, ("workflow_run", "head_sha"), B), (2, ("workflow_run", "repository_id"), 1),
                                 (3, ("repository", "id"), 1), (3, ("head_repository", "id"), 1),
                                 (4, ("jobs", 1, "run_id"), 99), (4, ("jobs", 1, "run_attempt"), 2),
                                 (4, ("jobs", 1, "workflow_name"), "Other"), (4, ("jobs", 1, "head_sha"), B),
                                 (4, ("jobs", 1, "status"), "in_progress"), (4, ("jobs", 1, "conclusion"), "failure"),
                                 (4, ("jobs", 1, "id"), 0), (4, ("jobs", 1, "name"), "settings"),
                                 (4, ("jobs", 1, "steps", 1, "conclusion"), "failure"),
                                 (4, ("jobs", 1, "steps", 1, "name"), "Other"),
                                 (4, ("jobs", 1, "steps", 1, "started_at"), "2026-12-31T01:01:09Z"),
                                 (4, ("jobs", 1, "steps", 1, "completed_at"), "2026-12-31T01:01:41Z")):
            args = list(metadata())
            target = args[idx]
            for part in path[:-1]:
                target = target[part]
            target[path[-1]] = value
            with self.subTest(index=idx, path=path, value=value), self.assertRaises(ValueError):
                pair.service_binding(args[0], args[1], PROFILE, *args[2:])
        args = list(metadata())
        args[4]["jobs"].append(dict(args[4]["jobs"][1], id=3003))
        args[4]["total_count"] = 3
        with self.assertRaises(ValueError):  # two producers: ambiguous
            pair.service_binding(args[0], args[1], PROFILE, *args[2:])
        args = list(metadata())
        args[4]["jobs"][1]["steps"].pop()
        with self.assertRaises(ValueError):  # build without upload
            pair.service_binding(args[0], args[1], PROFILE, *args[2:])
        # A failed earlier build step does not matter once the upload succeeded.
        s, b, art, w, jobs = metadata()
        self.assertEqual(pair.service_binding(s, b, PROFILE, art, w, jobs)["producer_job_id"], 3001)

    def test_binding_follows_the_event_of_the_run(self):
        for name in ("push", "workflow_dispatch"):
            s = source(event(name), environment(name))[0]
            b = pair.binding(environment(name), PROFILE)
            args = metadata(s, b)
            args[3]["event"] = name
            self.assertEqual(pair.service_binding(*args[:2], PROFILE, *args[2:])["artifact_id"], "2001")
            args[3]["event"] = "pull_request"
            with self.subTest(name=name), self.assertRaises(ValueError):
                pair.service_binding(*args[:2], PROFILE, *args[2:])


class ArchiveTests(unittest.TestCase):
    def setUp(self):
        self.root = SCRATCH / ("archive-%d" % next(COUNTER))
        self.root.mkdir()

    def test_exact_archive_members_and_subject(self):
        s, r, data, apks, env = create_set(self.root / "set")
        z = self.root / "a.zip"
        raw = archive_of(self.root / "set", z)
        b = pair.binding(env, PROFILE)
        out = self.root / "extracted"
        pair.core.archive_members(z, out, len(raw), pair.core.bytes_hash(raw), pair.members(PROFILE))
        self.assertEqual(pair.verify_subject(out, s, r, BASE, b, PROFILE), data)
        receipt = dict(b, artifact_digest=pair.core.bytes_hash(raw))
        self.assertEqual(pair.verify_subject(out, s, r, BASE, receipt, PROFILE), data)

    def test_stale_lineage_subject_rejects_relabeling_and_missing_proof(self):
        actual_base = "f" * 40
        checkout = {"commit": M, "tree": T, "parents": [actual_base, H]}
        lineage = {"identity": "VERIFIED_STALE_BASE", "event_base": B,
                   "actual_base": actual_base, "event_head": H, "tested_merge": M,
                   "merge_authorized": False}
        with mock.patch.object(pair, "verified_stale", return_value=lineage) as proof:
            producer = source(actual=checkout)[0]
            consumer = source(actual=checkout)[0]
            self.assertEqual(proof.call_count, 2)
        self.assertEqual(producer, consumer)
        self.assertEqual((producer["lineage"], producer["parents"]), (lineage, [actual_base, H]))
        self.assertNotIn("lineage", source()[0])
        with mock.patch.object(pair, "verified_stale", side_effect=ValueError("proof missing")):
            with self.assertRaises(ValueError):
                source(actual=checkout)
        folder = self.root / "stale-set"
        s, r, data, _, env = create_set(folder, s=producer)
        self.assertEqual(pair.verify_subject(folder, consumer, r, BASE, pair.binding(env, PROFILE), PROFILE), data)
        self.assertEqual(data["baseline"], BASE)
        bads = [
            mutate(data, (("source", "lineage", "event_base"), actual_base)),
            mutate(data, (("source", "lineage", "actual_base"), B)),
            mutate(data, (("source", "lineage", "merge_authorized"), True)),
            mutate(data, (("source", "lineage", "tested_merge"), H)),
            mutate(data, (("source", "parents"), [B, H])),
            mutate(data, (("baseline", "commit"), actual_base)),
            mutate(data, (("source",), source()[0])),
        ]
        missing = copy.deepcopy(data)
        del missing["source"]["lineage"]
        bads.append(missing)
        for bad in bads:
            raw = pair.core.canonical(bad)
            (folder / "subject.json").write_bytes(raw)
            binding = pair.binding(dict(env, PAIR_SUBJECT_SHA256=pair.core.bytes_hash(raw)), PROFILE)
            with self.subTest(source=bad["source"]), self.assertRaises(ValueError):
                pair.verify_subject(folder, consumer, r, BASE, binding, PROFILE)

    def test_missing_duplicate_extra_unsafe_or_tampered_members(self):
        s, r, data, apks, env = create_set(self.root / "set")
        folder = self.root / "set"
        variants = {}
        for label, names in (("missing test APK", ["subject.json", "baseline-app-debug.apk", "candidate-app-debug.apk"]),
                             ("missing subject", ["baseline-app-debug.apk", "candidate-app-debug.apk", "candidate-app-debug-androidTest.apk"]),
                             ("missing baseline", ["subject.json", "candidate-app-debug.apk", "candidate-app-debug-androidTest.apk"]),
                             ("duplicate baseline", sorted(pair.members(PROFILE)) + ["baseline-app-debug.apk"])):
            variants[label] = names
        index = 0
        for label, names in variants.items():
            index += 1
            z = self.root / ("v%d.zip" % index)
            archive_of(folder, z, names)
            with self.subTest(label=label), self.assertRaises(ValueError):
                pair.core.archive_members(z, self.root / ("v%d" % index), z.stat().st_size,
                                          pair.core.file_hash(z), pair.members(PROFILE))
            self.assertFalse((self.root / ("v%d" % index)).exists())
        for label, name in (("traversal", "../escape.apk"), ("nested", "sub/subject.json"),
                            ("nested-settings-artifact-dir", "settings-debug-apks-1/subject.json"),
                            ("nested-recommend-artifact-dir", "recommend-debug-apks-1/subject.json"),
                            ("short-video member", "app-debug.apk"), ("extra", "extra.txt")):
            index += 1
            z = self.root / ("v%d.zip" % index)
            with zipfile.ZipFile(z, "w") as archive:
                for member in sorted(pair.members(PROFILE) - {"subject.json"}) if label != "extra" else sorted(pair.members(PROFILE)):
                    archive.write(folder / member, member)
                archive.writestr(name, b"synthetic")
            with self.subTest(label=label), self.assertRaises(ValueError):
                pair.core.archive_members(z, self.root / ("v%d" % index), z.stat().st_size,
                                          pair.core.file_hash(z), pair.members(PROFILE))
            self.assertFalse((self.root / ("v%d" % index)).exists())
        # All members wrapped in an artifact-named subdirectory (as download-artifact
        # with merge-multiple: false produces) must fail closed before extraction.
        for label, prefix, prof in (
                ("all-nested-settings", "settings-debug-apks-1/", PROFILE),
                ("all-nested-recommend", "recommend-debug-apks-1/", RECOMMEND)):
            index += 1
            z = self.root / ("v%d.zip" % index)
            with zipfile.ZipFile(z, "w") as archive:
                for member in sorted(pair.members(prof)):
                    archive.write(folder / member, prefix + member)
            with self.subTest(label=label), self.assertRaises(ValueError):
                pair.core.archive_members(z, self.root / ("v%d" % index), z.stat().st_size,
                                          pair.core.file_hash(z), pair.members(prof))
            self.assertFalse((self.root / ("v%d" % index)).exists())
        z = self.root / "tampered.zip"
        raw = bytearray(archive_of(folder, z))
        raw[-1] ^= 1
        z.write_bytes(raw)
        with self.assertRaises(ValueError):  # digest no longer matches the service receipt
            pair.core.archive_members(z, self.root / "tampered", len(raw), pair.core.bytes_hash(raw[:-1] + bytes([raw[-1] ^ 1])),
                                      pair.members(PROFILE))
        self.assertFalse((self.root / "tampered").exists())

    def test_wrong_or_forged_subject_is_rejected_even_with_a_new_subject_hash(self):
        folder = self.root / "set"
        s, r, data, apks, env = create_set(folder)
        good = pair.binding(env, PROFILE)
        controls = [
            (("source", "commit"), H), (("source", "tree"), B), (("source", "parents"), [H, B]),
            (("source", "head_repo_id"), 88), (("source", "run"), "1002"), (("source", "pr"), 336),
            (("source", "event"), "push"), (("source", "head"), B),
            (("baseline", "commit"), H), (("baseline", "tree"), T), (("baseline", "checkout"), "other"),
            (("baseline",), None),
            (("recipe", "baseline", "variant"), "release"), (("recipe", "candidate", "tasks"), [":app:assembleRelease"]),
            (("recipe", "candidate", "properties"), []), (("recipe", "candidate", "properties"), ["kitkatWatchUiTest", "emuArm64"]),
            (("recipe", "baseline", "inputs", "app/build.gradle"), E),
            (("recipe", "candidate", "inputs", pair.CORE), E), (("recipe", "candidate", "observer"), "other.gradle"),
            (("recipe", "candidate", "abis"), ["arm64-v8a"]), (("recipe", "candidate", "runner"), "other.Runner"),
            (("recipe", "candidate", "package"), "com.RobinNotBad.BiliClient.re"),
            (("producer_attempt",), "2"), (("profile",), "recommend"), (("mechanism",), "short-video-pair"),
            (("schema",), True), (("schema",), 2),
            (("toolchain", "candidate", "agp"), "8.11.0"), (("toolchain", "baseline", "gradle"), "8.14.4"),
            (("toolchain", "candidate", "packages", "ndk", "revision"), "28.0.0"),
            (("toolchain", "candidate", "packages", "cmake", "revision"), "3.31.6"),
            (("toolchain", "baseline", "packages"), {"platform": toolchain()["packages"]["platform"]}),
            (("toolchain",), {"candidate": toolchain()}),
            (("signer", "certificate_sha256"), E), (("signer",), {"certificate_sha256": D, "alias": "x"}),
            (("apks", "baseline-app-debug.apk", "role"), "candidate"),
            (("apks", "candidate-app-debug.apk", "role"), "baseline"),
            (("apks", "candidate-app-debug-androidTest.apk", "certificate_sha256"), E),
            (("apks", "baseline-app-debug.apk", "size"), 1),
            (("apks", "baseline-app-debug.apk", "sha256"), E),
            (("apks", "baseline-app-debug.apk", "version_code"), None),
            (("apks", "baseline-app-debug.apk", "version_name"), None),
            (("apks", "candidate-app-debug.apk", "version_code"), "0"),
            (("apks", "candidate-app-debug.apk", "version_code"), 20261221),
            (("apks", "candidate-app-debug-androidTest.apk", "version_code"), "20261221"),
            (("apks", "candidate-app-debug-androidTest.apk", "version_name"), "1.6.1\n"),
            (("apks", "baseline-app-debug.apk", "packaged", "native", "count"), -1),
            (("apks", "baseline-app-debug.apk", "packaged", "native", "sha256"), "short"),
            (("apks", "baseline-app-debug.apk", "packaged"), {"resources": {"count": 1, "sha256": D}}),
            (("apks",), {k: v for k, v in data["apks"].items() if k != "baseline-app-debug.apk"}),
        ]
        for path, value in controls:
            new = pair.core.canonical(mutate(data, (path, value)))
            (folder / "subject.json").write_bytes(new)
            forged = dict(env, PAIR_SUBJECT_SHA256=pair.core.bytes_hash(new))
            with self.subTest(path=path), self.assertRaises(ValueError):
                pair.verify_subject(folder, s, r, BASE, pair.binding(forged, PROFILE), PROFILE)
        # Same producer hash claimed for different bytes, and tampered member bytes.
        (folder / "subject.json").write_bytes(pair.core.canonical(data))
        with self.assertRaises(ValueError):
            pair.verify_subject(folder, s, r, BASE, pair.binding(dict(env, PAIR_SUBJECT_SHA256=E), PROFILE), PROFILE)
        saved = (folder / "candidate-app-debug.apk").read_bytes()
        (folder / "candidate-app-debug.apk").write_bytes(saved + b"\x00")
        with self.assertRaises(ValueError):
            pair.verify_subject(folder, s, r, BASE, good, PROFILE)
        (folder / "candidate-app-debug.apk").write_bytes(saved)
        # Swapping the two app APK files on disk cannot match the subject's per-role hashes.
        (folder / "candidate-app-debug.apk").write_bytes((folder / "baseline-app-debug.apk").read_bytes())
        with self.assertRaises(ValueError):
            pair.verify_subject(folder, s, r, BASE, good, PROFILE)
        (folder / "candidate-app-debug.apk").write_bytes(saved)
        for label, action, repair in (
                ("extra member", lambda: (folder / "extra").write_bytes(b"x"), "extra"),
                ("member symlink", lambda: (folder / "extra").symlink_to(folder / "subject.json"), "extra"),
                ("missing subject", lambda: (folder / "subject.json").unlink(), "subject.json")):
            action()
            with self.subTest(label=label), self.assertRaises(ValueError):
                pair.verify_subject(folder, s, r, BASE, good, PROFILE)
            if repair == "extra":
                (folder / "extra").unlink()
            else:
                (folder / "subject.json").write_bytes(pair.core.canonical(data))
        self.assertEqual(pair.verify_subject(folder, s, r, BASE, good, PROFILE), data)

    def test_comparison_must_not_be_the_same_build(self):
        self.assertIsNone(pair.distinct(source()[0], BASE, apk_records()))
        for label, s, base, apks in (
                ("same commit", source()[0], dict(BASE, commit=M), apk_records()),
                ("same tree", source()[0], dict(BASE, tree=T), apk_records()),
                ("same app bytes", source()[0], BASE, dict(apk_records(), **{
                    "candidate-app-debug.apk": dict(apk_records()["candidate-app-debug.apk"],
                                                    sha256=apk_records()["baseline-app-debug.apk"]["sha256"])}))):
            with self.subTest(label=label), self.assertRaisesRegex(ValueError, "same build"):
                pair.distinct(s, base, apks)
        # A single-source profile has no comparison to protect.
        self.assertIsNone(pair.distinct(source()[0], None, {"candidate-app-debug.apk": apk_records()["candidate-app-debug.apk"]}))


def apk_records():
    return {name: apk_record(name, ("synthetic apk " + name).encode())
            for role in PROFILE["apks"] for name in PROFILE["apks"][role]}


SIGNER_OUTPUT = (b"Verifies\nVerified using v1 scheme (JAR signing): true\n"
                 b"Verified using v2 scheme (APK Signature Scheme v2): true\n"
                 b"Number of signers: 1\nSigner #1 certificate SHA-256 digest: " + D.encode() + b"\n")
INSTRUMENTATION = ('<instrumentation android:name="%s" android:targetPackage="%s"/>'
                   % (pair.core.RUNNER, pair.core.APP))


def manifest_xml(is_test=False, code="20261214", name="1.5.2", instrument=True, package=None,
                 min_sdk="19", target_sdk="26", debuggable="true"):
    """Decoded manifest text as `apkanalyzer manifest print` emits it."""
    text = ('<manifest xmlns:android="http://schemas.android.com/apk/res/android"\n    package="%s%s"\n'
            % (package or pair.core.APP, ".test" if is_test else ""))
    if code is not None:
        text += '    android:versionCode="%s"\n    android:versionName="%s"\n' % (code, name)
    return (text + '>\n    <uses-sdk android:minSdkVersion="%s" android:targetSdkVersion="%s" />\n'
            '    <application android:debuggable="%s" />%s</manifest>\n'
            % (min_sdk, target_sdk, debuggable, INSTRUMENTATION if is_test and instrument else "")).encode()


def synthetic_apk(path, is_test=False):
    path.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(path, "w") as apk:
        apk.writestr("AndroidManifest.xml", manifest_xml(is_test))
        apk.writestr("resources.arsc", b"resources")
        apk.writestr("classes.dex", b"primary dex")
        apk.writestr("classes2.dex", b"secondary dex")
        for abi in sorted(pair.core.ABIS):
            for lib in ("ffmpeg", "sdl", "player"):
                apk.writestr("lib/%s/libijk%s.so" % (abi, lib), b"native " + abi.encode() + lib.encode())


def tool_runs(manifest, signer=SIGNER_OUTPUT):
    def run(args, root, timeout=90):
        if args[1:3] == ["manifest", "print"]:
            return manifest(args[3]) if callable(manifest) else manifest
        if args[1:3] == ["verify", "--verbose"]:
            return signer
        raise AssertionError("unexpected inspection command " + repr(args))
    return run


class ApkControls(unittest.TestCase):
    def setUp(self):
        self.root = SCRATCH / ("apk-%d" % next(COUNTER))
        self.root.mkdir()

    def test_actual_manifest_signer_version_and_members(self):
        app, test = self.root / "baseline-app-debug.apk", self.root / "candidate-app-debug-androidTest.apk"
        synthetic_apk(app)
        synthetic_apk(test, is_test=True)
        with mock.patch.object(pair.core, "run", side_effect=tool_runs(manifest_xml())):
            rec = pair.inspect_apk(app, "baseline", self.root, "apkanalyzer", "apksigner")
        self.assertEqual((rec["role"], rec["size"], rec["certificate_sha256"]), ("baseline", app.stat().st_size, D))
        self.assertEqual((rec["version_code"], rec["version_name"]), ("20261214", "1.5.2"))
        self.assertEqual(rec["sha256"], pair.core.file_hash(app))
        self.assertEqual({k: v["count"] for k, v in rec["packaged"].items()},
                         {"resources": 2, "native": 6, "dex": 2})
        with mock.patch.object(pair.core, "run", side_effect=tool_runs(manifest_xml(is_test=True, code=None))):
            test_rec = pair.inspect_apk(test, "candidate", self.root, "apkanalyzer", "apksigner")
        self.assertEqual((test_rec["version_code"], test_rec["version_name"]), (None, None))
        self.assertTrue(pair.version_ok(None, None, True))
        self.assertTrue(pair.version_ok("20261221", "1.6.1", True))
        self.assertFalse(pair.version_ok(None, None, False))
        self.assertFalse(pair.version_ok("0", "1.6.1", False))
        self.assertFalse(pair.version_ok("20261221", None, True))
        self.assertFalse(pair.version_ok("20261221", "1.6.1\n", True))
        self.assertFalse(pair.version_ok(20261221, "1.6.1", False))

    def test_wrong_version_role_or_signer_is_rejected(self):
        app, test = self.root / "candidate-app-debug.apk", self.root / "candidate-app-debug-androidTest.apk"
        synthetic_apk(app)
        synthetic_apk(test, is_test=True)
        bad_manifests = {
            "no version": manifest_xml(code=None), "zero code": manifest_xml(code="0"),
            "leading zero": manifest_xml(code="020261214"), "empty name": manifest_xml(name=""),
            "newline name": manifest_xml(name="1.5.2\n"),
            "release package": manifest_xml(package="com.RobinNotBad.BiliClient.re"),
            "not debuggable": manifest_xml(debuggable="false"), "other target": manifest_xml(target_sdk="33"),
            "other minimum": manifest_xml(min_sdk="21"),
            "test manifest": manifest_xml(is_test=True, code="20261214"),
        }
        for label, manifest in bad_manifests.items():
            with self.subTest(label=label), mock.patch.object(pair.core, "run", side_effect=tool_runs(manifest)), \
                    self.assertRaises((ValueError, TypeError)):
                pair.inspect_apk(app, "candidate", self.root, "apkanalyzer", "apksigner")
        with mock.patch.object(pair.core, "run", side_effect=tool_runs(manifest_xml(is_test=True, code="20261221", name="1.6.1"))):
            # An instrumentation APK may carry a version; it must then be a valid one.
            test_rec = pair.inspect_apk(test, "candidate", self.root, "apkanalyzer", "apksigner")
        self.assertEqual((test_rec["version_code"], test_rec["version_name"]), ("20261221", "1.6.1"))
        for label, manifest in (("without instrumentation", manifest_xml(is_test=True, instrument=False)),
                                ("app manifest", manifest_xml(code="20261214"))):
            with mock.patch.object(pair.core, "run", side_effect=tool_runs(manifest)), self.assertRaises(ValueError):
                pair.inspect_apk(test, "candidate", self.root, "apkanalyzer", "apksigner")
        for signer in (SIGNER_OUTPUT.replace(b"Number of signers: 1", b"Number of signers: 2"),
                       SIGNER_OUTPUT.replace(b"(JAR signing): true", b"(JAR signing): false"),
                       SIGNER_OUTPUT + b"Signer #2 certificate SHA-256 digest: " + E.encode() + b"\n",
                       b"Verifies\n"):
            with mock.patch.object(pair.core, "run", side_effect=tool_runs(manifest_xml(), signer)), \
                    self.assertRaises(ValueError):
                pair.inspect_apk(app, "baseline", self.root, "apkanalyzer", "apksigner")
        with zipfile.ZipFile(app, "a") as apk:
            apk.writestr("lib/arm64-v8a/libijkffmpeg.so", b"extra abi")
        with mock.patch.object(pair.core, "run", side_effect=tool_runs(manifest_xml())), \
                self.assertRaises(ValueError):
            pair.inspect_apk(app, "baseline", self.root, "apkanalyzer", "apksigner")

    def test_each_role_is_inspected_with_its_own_selected_build_tools(self):
        sdk = self.root / "sdk"
        for revision in ("35.0.0", "34.0.0"):
            props = sdk / "build-tools" / revision / "source.properties"
            props.parent.mkdir(parents=True)
            props.write_text("Pkg.Revision = " + revision + "\n")
            (sdk / "build-tools" / revision / "apksigner").write_text("synthetic")
            (sdk / "build-tools" / revision / "apksigner").chmod(0o755)
        analyzer = sdk / "cmdline-tools/latest/bin/apkanalyzer"
        analyzer.parent.mkdir(parents=True)
        analyzer.write_text("synthetic")
        analyzer.chmod(0o755)
        for name in pair.members(PROFILE) - {"subject.json"}:
            synthetic_apk(self.root / "set" / name, is_test=name.endswith("-androidTest.apk"))
        chains = {"baseline": toolchain(),
                  "candidate": dict(toolchain(), build_tools="34.0.0")}
        for role, chain in chains.items():
            chain["packages"] = dict(chain["packages"],
                                     build_tools=pair.core.sdk_package(sdk, "build-tools", chain["build_tools"]))
        seen = []
        def run(args, root, timeout=90):
            seen.append(args[0])
            return tool_runs(manifest_xml(args[3].endswith("-androidTest.apk")))(args, root)
        with mock.patch.object(pair.core, "run", side_effect=run):
            result = pair.inspect_set(self.root / "set", self.root, sdk, chains, PROFILE)
        self.assertEqual(set(result), pair.members(PROFILE) - {"subject.json"})
        self.assertEqual(seen.count(str(sdk / "build-tools/35.0.0/apksigner")), 1)
        self.assertEqual(seen.count(str(sdk / "build-tools/34.0.0/apksigner")), 2)
        self.assertEqual({r["role"] for r in result.values()}, set(PROFILE["roles"]))
        missing = dict(chains, baseline=dict(chains["baseline"], build_tools="33.0.3"))
        with mock.patch.object(pair.core, "run"), self.assertRaises(ValueError):
            pair.inspect_set(self.root / "set", self.root, sdk, missing, PROFILE)


def write_receipt(home, name, **changes):
    selection = {"schema": 1, "role": name, "build_type": "debug", "config": "debug",
                 "alias": "AndroidDebugKey", "store_file": str(home / pair.KEY),
                 "key_absent_before_build": True, "key_size": None, "key_mtime_ms": None}
    selection.update(changes)
    path = home / (name + "-debug-signer.json")
    path.write_bytes(pair.core.canonical(selection))
    path.chmod(0o600)
    return path


def synthetic_debug_public_key(home):
    """Generate only a disposable test key; export only its public certificate."""
    key = home / pair.KEY
    result = subprocess.run(["keytool", "-genkeypair", "-alias", "androiddebugkey", "-keystore", str(key),
                             "-storetype", "PKCS12", "-storepass", "android", "-keypass", "android",
                             "-dname", "CN=Android Debug,O=Android,C=US", "-keyalg", "RSA", "-keysize", "2048",
                             "-validity", "1", "-noprompt"], capture_output=True, timeout=60)
    if result.returncode != 0:
        raise AssertionError("synthetic debug key generation failed")
    result = subprocess.run(["keytool", "-exportcert", "-alias", "androiddebugkey", "-keystore", str(key),
                             "-storepass", "android"], capture_output=True, timeout=30)
    if result.returncode != 0 or not result.stdout:
        raise AssertionError("synthetic public certificate export failed")
    return pair.core.bytes_hash(result.stdout)


def key_state(home):
    st = (home / pair.KEY).stat()
    return {"key_size": st.st_size, "key_mtime_ms": st.st_mtime_ns // 1000000}


def signer_setup(self):
    root = SCRATCH / ("signer-%d" % next(COUNTER))
    root.mkdir()
    temp, env = producer_env(root)
    pair.core.prepare_debug_home(root, env, pair.HOME)
    return root, temp, env, Path(env["ANDROID_USER_HOME"])


class SignerControls(unittest.TestCase):
    def test_fresh_private_home_and_both_roles_share_one_disposable_key(self):
        root, temp, env, home = signer_setup(self)
        self.assertEqual(home.stat().st_mode & 0o777, 0o700)
        self.assertFalse((home / pair.KEY).exists())
        with self.assertRaises(ValueError):
            pair.core.prepare_debug_home(root, env, pair.HOME)
        with mock.patch.object(pair, "producer_attempt") as attempt:
            write_receipt(home, "baseline")
            expected = synthetic_debug_public_key(home)
            with mock.patch("builtins.print") as printed:
                pair.do_signer(root, env, PROFILE, "baseline")
            printed.assert_called_once_with("CI_PAIR_DEBUG_CERT role=baseline source=selected_disposable_debug public=verified", flush=True)
            state = pair.read_signer(root, env)
            self.assertEqual(state, dict(certificate_sha256=expected, **key_state(home)))
            self.assertEqual((temp / pair.SIGNER_STATE).stat().st_mode & 0o777, 0o600)
            attempt.assert_called_with(env, PROFILE)
            with self.assertRaises(ValueError):  # the first role cannot run twice
                pair.do_signer(root, env, PROFILE, "baseline")
            write_receipt(home, "candidate", key_absent_before_build=False, **key_state(home))
            pair.do_signer(root, env, PROFILE, "candidate")
            self.assertEqual(pair.read_signer(root, env), state)
            # The debug home and key never leave the producer: not in the state file.
            raw = (temp / pair.SIGNER_STATE).read_bytes()
            for forbidden in (str(home).encode(), b"debug.keystore", b"AndroidDebugKey", b"android"):
                self.assertNotIn(forbidden, raw)

    def test_wrong_receipt_is_rejected_before_any_public_key_export(self):
        root, temp, env, home = signer_setup(self)
        synthetic_debug_public_key(home)
        with mock.patch.object(pair.core, "run") as run:
            for role, changes in (("baseline", {"key_absent_before_build": False, **key_state(home)}),
                                  ("candidate", {}), ("candidate", {"key_absent_before_build": True}),
                                  ("baseline", {"schema": True}), ("baseline", {"role": "candidate"}),
                                  ("baseline", {"config": "release"}), ("baseline", {"build_type": "release"}),
                                  ("baseline", {"alias": "release"}), ("baseline", {"alias": "AndroidDebug\u212aey"}),
                                  ("baseline", {"store_file": str(root / "other" / pair.KEY)}),
                                  ("baseline", {"extra": "not allowed"}), ("baseline", {"key_size": 1}),
                                  ("candidate", dict(key_state(home), key_size=key_state(home)["key_size"] + 1)),
                                  ("candidate", dict(key_state(home), key_mtime_ms=1))):
                path = write_receipt(home, role, **changes)
                with self.subTest(role=role, changes=changes), self.assertRaises(ValueError):
                    pair.do_signer(root, env, PROFILE, role)
                path.unlink()
            run.assert_not_called()
        self.assertFalse((temp / pair.SIGNER_STATE).exists())

    def test_replaced_key_between_builds_is_rejected(self):
        root, temp, env, home = signer_setup(self)
        write_receipt(home, "baseline")
        first = synthetic_debug_public_key(home)
        pair.do_signer(root, env, PROFILE, "baseline")
        first_state = pair.read_signer(root, env)
        (home / pair.KEY).unlink()
        time.sleep(0.01)
        self.assertNotEqual(first, synthetic_debug_public_key(home))
        # An honest observer receipt shows the replacement: it is not the first build's key.
        write_receipt(home, "candidate", key_absent_before_build=False, **key_state(home))
        with self.assertRaisesRegex(ValueError, "debug key changed before this build"):
            pair.do_signer(root, env, PROFILE, "candidate")
        # A stale receipt naming the first key is caught by the post-build export.
        (home / "candidate-debug-signer.json").unlink()
        write_receipt(home, "candidate", key_absent_before_build=False,
                      key_size=first_state["key_size"], key_mtime_ms=first_state["key_mtime_ms"])
        with self.assertRaisesRegex(ValueError, "debug key changed during this build"):
            pair.do_signer(root, env, PROFILE, "candidate")
        self.assertEqual(pair.read_signer(root, env), first_state)

    def test_state_and_key_files_must_be_private_owned_regular_files(self):
        root, temp, env, home = signer_setup(self)
        with self.assertRaises(ValueError):
            pair.do_signer(root, env, PROFILE, "unknown")
        with self.assertRaises(ValueError):
            pair.do_signer(root, env, PROFILE, "settings")
        write_receipt(home, "baseline")
        synthetic_debug_public_key(home)
        state = temp / pair.SIGNER_STATE
        pair.do_signer(root, env, PROFILE, "baseline")
        saved = state.read_bytes()
        state.chmod(0o644)
        with self.assertRaises(ValueError):
            pair.read_signer(root, env)
        state.chmod(0o600)
        state.write_bytes(pair.core.canonical(dict(pair.read_signer(root, env), certificate_sha256="short")))
        with self.assertRaises(ValueError):
            pair.read_signer(root, env)
        state.write_bytes(saved)
        outside = root / "outside"
        outside.write_bytes(b"synthetic placeholder")
        key = home / pair.KEY
        original = key.read_bytes()
        with mock.patch.object(pair.core, "run") as run:
            for label, arrange in (("symlink", lambda: key.symlink_to(outside)),
                                  ("hardlink", lambda: os.link(outside, key)),
                                  ("directory", lambda: key.mkdir()),
                                  ("world writable", lambda: (key.write_bytes(original), key.chmod(0o666)))):
                if key.is_symlink() or key.exists():
                    key.rmdir() if key.is_dir() and not key.is_symlink() else key.unlink()
                arrange()
                with self.subTest(label=label), self.assertRaises(ValueError):
                    pair.selected_certificate(root, env, "baseline", None)
            run.assert_not_called()
        key.unlink()
        key.write_bytes(original)
        key.chmod(0o600)
        (home / "baseline-debug-signer.json").chmod(0o644)
        with self.assertRaises(ValueError):
            pair.selected_certificate(root, env, "baseline", None)

    def test_export_failure_or_key_change_during_export_is_a_fixed_red(self):
        root, temp, env, home = signer_setup(self)
        write_receipt(home, "baseline")
        synthetic_debug_public_key(home)
        with mock.patch.object(pair.core, "run", side_effect=RuntimeError("SYNTHETIC_PRIVATE_DETAIL")), \
                self.assertRaisesRegex(pair.PairError, "public certificate export failed") as caught:
            pair.selected_certificate(root, env, "baseline", None)
        self.assertNotIn("SYNTHETIC_PRIVATE_DETAIL", str(caught.exception))
        key = home / pair.KEY
        original = key.read_bytes()
        def change(*args, **kwargs):
            key.write_bytes(original + b"changed")
            return b"synthetic public bytes"
        with mock.patch.object(pair.core, "run", side_effect=change), \
                self.assertRaisesRegex(pair.PairError, "source changed"):
            pair.selected_certificate(root, env, "baseline", None)
        key.write_bytes(original)
        with mock.patch.object(pair.core, "run", return_value=b""), self.assertRaisesRegex(pair.PairError, "source changed"):
            pair.selected_certificate(root, env, "baseline", None)


def producer_outputs(repo):
    """Synthetic Gradle outputs at the exact relative paths of every role."""
    for relative in ("settings-baseline/" + pair.APP_APK, pair.APP_APK, pair.TEST_APK):
        path = repo / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(b"synthetic built " + relative.encode())


class FlowTests(unittest.TestCase):
    def setUp(self):
        self.root = SCRATCH / ("flow-%d" % next(COUNTER))
        self.root.mkdir()
        self.s, self.r, self.data, self.apks, self.env = create_set(self.root / "set")
        self.raw = archive_of(self.root / "set", self.root / "a.zip")
        self.env.update(PAIR_ARTIFACT_DIGEST=pair.core.bytes_hash(self.raw), GH_TOKEN="synthetic-test-token")
        self.b = pair.binding(self.env, PROFILE)
        _, _, self.art, self.w, self.jobs = metadata(self.s, self.b)
        self.art.update(digest="sha256:" + self.b["artifact_digest"], size_in_bytes=len(self.raw))

    def service(self):
        b, calls, (art, w, jobs, raw) = self.b, [], (self.art, self.w, self.jobs, self.raw)
        class MockService:
            def __init__(self, token):
                self.token = token
            def json(self, suffix):
                calls.append(suffix)
                if suffix.startswith("/actions/artifacts/"):
                    return art
                return {"/actions/runs/1001": w,
                        "/actions/runs/1001/attempts/1/jobs?per_page=100": jobs}[suffix]
            def download(self, aid, target, size, digest):
                calls.append("download:" + aid)
                if self.token != "synthetic-test-token" or (aid, size, digest) != (
                        b["artifact_id"], len(raw), b["artifact_digest"]):
                    raise ValueError("unexpected download binding")
                target.write_bytes(raw)
        return MockService, calls

    def test_download_verifies_service_archive_and_subject(self):
        MockService, calls = self.service()
        with mock.patch.object(pair.core, "GitHub", MockService):
            pair.do_download(self.root, self.env, PROFILE, self.s, self.r, BASE, self.root / "pair")
        self.assertEqual(calls, ["/actions/artifacts/2001", "/actions/runs/1001",
                                 "/actions/runs/1001/attempts/1/jobs?per_page=100", "download:2001"])
        self.assertEqual(sorted(p.name for p in (self.root / "pair").iterdir()), sorted(pair.members(PROFILE)))
        self.assertEqual(sorted(p.name for p in self.root.iterdir() if p.name.startswith("ci-pair-")), [])
        service = json.loads((self.root / "settings-pair-service.json").read_text())
        self.assertEqual((service["archive_size"], service["artifact_digest"], service["producer_job_id"]),
                         (len(self.raw), self.b["artifact_digest"], 3001))
        with self.assertRaises(ValueError):  # never onto an extracted set or an existing receipt
            with mock.patch.object(pair.core, "GitHub", MockService):
                pair.do_download(self.root, self.env, PROFILE, self.s, self.r, BASE, self.root / "pair")

    def test_download_rejects_stale_or_foreign_artifacts_before_any_download(self):
        faults = (("expired", 0, ("expired",), True), ("other id", 0, ("id",), 99),
                  ("other run", 1, ("id",), 99), ("other event", 1, ("event",), "push"),
                  ("other head", 1, ("head_sha",), B), ("producer failed", 2, ("jobs", 1, "conclusion"), "failure"),
                  ("upload failed", 2, ("jobs", 1, "steps", 1, "conclusion"), "failure"),
                  ("digest differs", 0, ("digest",), "sha256:" + E))
        for label, idx, path, value in faults:
            args = [self.art, self.w, self.jobs]
            target = args[idx]
            for part in path[:-1]:
                target = target[part]
            saved, target[path[-1]] = target[path[-1]], value
            MockService, calls = self.service()
            with self.subTest(label=label), mock.patch.object(pair.core, "GitHub", MockService), \
                    self.assertRaises(ValueError):
                pair.do_download(self.root, self.env, PROFILE, self.s, self.r, BASE, self.root / ("dl-" + label))
            self.assertNotIn("download:2001", calls)
            self.assertFalse((self.root / ("dl-" + label)).exists())
            target[path[-1]] = saved
        # The consumer's own binding decides which artifact ID is fetched.
        MockService, calls = self.service()
        with mock.patch.object(pair.core, "GitHub", MockService), self.assertRaises(ValueError):
            pair.do_download(self.root, dict(self.env, PAIR_ARTIFACT_ID="2002", PAIR_ARTIFACT_DIGEST=E),
                             PROFILE, self.s, self.r, BASE, self.root / "dl-other-binding")
        self.assertEqual(calls[0], "/actions/artifacts/2002")
        self.assertFalse([c for c in calls if c.startswith("download:")])

    def producer(self, name):
        repo = self.root / name
        repo.mkdir()
        synthetic_repo(repo)
        temp, env = producer_env(repo)
        pair.core.prepare_debug_home(repo, env, pair.HOME)
        home = Path(env["ANDROID_USER_HOME"])
        write_receipt(home, "baseline")
        cert = synthetic_debug_public_key(home)
        pair.do_signer(repo, env, PROFILE, "baseline")
        producer_outputs(repo)
        return repo, temp, env, cert

    def build(self, repo, env, cert, apks, source=None, folder=None):
        folder = folder or Path(env["RUNNER_TEMP"]) / pair.PAIR_DIR
        with mock.patch.object(pair.core, "sdk_root"), \
                mock.patch.object(pair.core, "observed_toolchain", return_value=toolchain()) as observed, \
                mock.patch.object(pair, "inspect_set", return_value=apks) as inspect, \
                mock.patch.object(pair, "check_native") as native, \
                mock.patch.object(pair, "source", return_value=source or self.s), \
                mock.patch.object(pair, "recipes", return_value=self.r), \
                mock.patch.object(pair, "baseline", return_value=BASE):
            pair.do_build(repo, env, PROFILE, self.s, self.r, BASE, folder)
        self.assertEqual([call.args[0] for call in observed.call_args_list],
                         [repo / "settings-baseline", repo])
        self.assertEqual([call.args[0] for call in inspect.call_args_list], [folder])
        native.assert_called_once_with(repo, folder, PROFILE)
        return folder

    def test_build_writes_one_bound_subject_and_outputs(self):
        repo, temp, env, cert = self.producer("producer-repo")
        records = {name: dict(rec, certificate_sha256=cert) for name, rec in self.apks.items()}
        folder = self.build(repo, env, cert, records)
        raw = (folder / "subject.json").read_bytes()
        data = pair.core.read_json(raw)
        self.assertEqual(sorted(p.name for p in folder.iterdir()), sorted(pair.members(PROFILE)))
        self.assertEqual((data["apks"], data["signer"]), (records, {"certificate_sha256": cert}))
        self.assertEqual(data["toolchain"], {role: toolchain() for role in PROFILE["roles"]})
        self.assertEqual((data["source"], data["baseline"], data["recipe"], data["producer_attempt"]),
                         (self.s, BASE, self.r, "1"))
        for forbidden in (str(Path(env["ANDROID_USER_HOME"])).encode(), b"AndroidDebugKey", b"debug.keystore",
                          b"-debug-signer.json", b"synthetic-test-token"):
            self.assertNotIn(forbidden, raw)
        self.assertEqual(Path(env["GITHUB_OUTPUT"]).read_text(),
                         "producer_attempt=1\nsubject_sha256=%s\n" % pair.core.bytes_hash(raw))
        with self.assertRaises(ValueError):  # never rebuild into an existing set
            self.build(repo, env, cert, records)

    def test_build_refuses_other_signers_drift_and_missing_inputs(self):
        repo, temp, env, cert = self.producer("producer-faults")
        folder = Path(env["RUNNER_TEMP"]) / pair.PAIR_DIR
        good = {name: dict(rec, certificate_sha256=cert) for name, rec in self.apks.items()}
        faults = [("baseline APK signed by another key", dict(good, **{
                    "baseline-app-debug.apk": dict(good["baseline-app-debug.apk"], certificate_sha256=E)}),
                   "differs from the selected disposable debug certificate"),
                  ("instrumentation signed by another key", dict(good, **{
                    "candidate-app-debug-androidTest.apk": dict(good["candidate-app-debug-androidTest.apk"],
                                                                 certificate_sha256=E)}),
                   "differs from the selected disposable debug certificate"),
                  ("source drifted during the build", good, "producer source drift")]
        for label, apks, message in faults:
            with self.subTest(label=label), self.assertRaisesRegex(ValueError, message):
                self.build(repo, env, cert, apks, source=mutate(self.s, (("commit",), H)) if "drift" in label else None)
            shutil.rmtree(folder)
        (repo / pair.TEST_APK).unlink()
        with self.assertRaises(ValueError):
            self.build(repo, env, cert, good)
        shutil.rmtree(folder)
        (repo / pair.TEST_APK).write_bytes(b"synthetic built " + pair.TEST_APK.encode())
        (temp / pair.SIGNER_STATE).unlink()
        with self.assertRaises(ValueError):  # no signer state: nothing is written
            self.build(repo, env, cert, good)
        self.assertFalse(folder.exists())

    def test_stage_requires_receipt_reinspection_and_unchanged_source(self):
        repo = self.root / "consumer-repo"
        repo.mkdir()
        synthetic_repo(repo)
        folder = self.root / "set"
        with self.assertRaises(ValueError):  # no verified-archive receipt
            pair.do_stage(repo, self.env, PROFILE, self.s, self.r, BASE, folder)
        receipt = self.root / "settings-pair-service.json"
        receipt.write_bytes(pair.core.canonical(dict(self.b, producer_job_id=3001, archive_size=len(self.raw))))
        def stage(apks, source=None, env=None):
            with mock.patch.object(pair.core, "sdk_root"), \
                    mock.patch.object(pair, "inspect_set", return_value=apks), \
                    mock.patch.object(pair, "check_native") as native, \
                    mock.patch.object(pair, "source", return_value=source or self.s), \
                    mock.patch.object(pair, "recipes", return_value=self.r), \
                    mock.patch.object(pair, "baseline", return_value=BASE):
                pair.do_stage(repo, env or self.env, PROFILE, self.s, self.r, BASE, folder)
            native.assert_called_once_with(repo, folder, PROFILE)
        with self.assertRaisesRegex(ValueError, "actual APK package/member/signer mismatch"):
            stage({})
        self.assertFalse((repo / pair.APP_APK).exists())
        self.assertFalse((repo / "settings-baseline" / pair.APP_APK).exists())
        with self.assertRaises(ValueError):  # receipt of another artifact
            stage(self.data["apks"], env=dict(self.env, PAIR_ARTIFACT_ID="2002"))
        self.assertFalse((repo / pair.APP_APK).exists())
        with mock.patch("builtins.print") as printed:
            stage(self.data["apks"])
        printed.assert_called_once_with(
            "CI_PAIR_VERIFIED profile=settings lane=19/legacy-square producer_attempt=1 archive=verified members=verified",
            flush=True)
        lines = (self.root / "settings-pair-apk-sha256.txt").read_text().splitlines()
        self.assertEqual(lines, ["%s  %s" % (self.data["apks"][name]["sha256"], rel)
                                 for name, rel in sorted(PROFILE["staging"].items())])
        for name, rel in PROFILE["staging"].items():
            self.assertEqual(pair.core.file_hash(repo / rel), self.data["apks"][name]["sha256"])
        binding = json.loads((self.root / "settings-pair-binding.json").read_text())
        self.assertEqual((binding["subject"], binding["archive"]["artifact_id"]), (self.data, "2001"))
        with self.assertRaises(ValueError):  # an install path is never overwritten
            stage(self.data["apks"])
        for rel in PROFILE["staging"].values():
            (repo / rel).unlink()
        with self.assertRaisesRegex(ValueError, "consumer source drift"):
            stage(self.data["apks"], source=mutate(self.s, (("tree",), B)))


WRAPPER = r'''
import http.client, importlib.util, io, json, sys
from pathlib import Path
from urllib import error, request
script,responses,mode,touched,pinned=sys.argv[1:]
fixtures=json.loads(Path(responses).read_text())
base="https://api.github.com/repos/cyq114514/Re-BiliTerminal"
raw_bad="/archive file.zip?sig=SYNTHETIC_NOT_A_CREDENTIAL"
location="https://fixture.blob.core.windows.net"+(
    raw_bad if mode=="malformed" else "/archive.zip?sig=SYNTHETIC_NOT_A_CREDENTIAL")
archive=Path(responses).parent/"archive.zip"
archive_bytes=archive.read_bytes()
if mode=="tampered":
    archive_bytes=archive_bytes[:-1]+bytes([archive_bytes[-1]^1])
class Response(io.BytesIO):
    status=200
class FakeOpener:
    def open(self, req, timeout):
        url=req.full_url
        if url.startswith(base):
            suffix=url[len(base):]
            if suffix=="/actions/artifacts/2001/zip":
                assert req.get_header("Authorization"), "metadata requests are authenticated"
                raise error.HTTPError(url,302,"redirect",{"Location":location},None)
            return Response(json.dumps(fixtures[suffix]).encode())
        Path(touched).write_text("synthetic storage request")
        assert req.get_header("Authorization") is None
        if mode=="malformed":
            # Exercise the real urllib/http.client exception (no socket/HTTP).
            http.client.HTTPConnection("fixture.blob.core.windows.net")._validate_path(req.selector)
            raise AssertionError("synthetic invalid URL should fail")
        return Response(archive_bytes)
request.build_opener=lambda *args:FakeOpener()
spec=importlib.util.spec_from_file_location("apk_pair_cli",script)
module=importlib.util.module_from_spec(spec)
spec.loader.exec_module(module)
for profile in module.PROFILES.values():
    if profile["baseline"] is not None:
        profile["baseline"]["commit"]=pinned
sys.argv=[script,"download"]
module.main()
print("CLI_DOWNLOAD_OK")
'''


def cli_control(mode, profile=PROFILE):
    """The actual module entry (`main` → download) against real Git and a synthetic service.

    Only the pinned baseline commit constant is replaced by the synthetic
    baseline repository's HEAD; identity, recipes, service binding, archive,
    subject and receipt code are the real ones.
    """
    root = SCRATCH / ("cli-%d" % next(COUNTER))
    repo = root / "repo"
    repo.mkdir(parents=True)
    def git(where, *args):
        return subprocess.check_output(["git", "-C", str(where), *args], stderr=subprocess.PIPE).decode().strip()
    git(repo, "init", "-q")
    synthetic_repo(repo)
    (repo / ".gitignore").write_text(BASE["checkout"] + "/\n")
    for where in (repo,):
        git(where, "config", "user.name", "Synthetic")
        git(where, "config", "user.email", "synthetic@example.invalid")
    pinned = ""
    if profile["baseline"] is not None:
        nested = repo / profile["baseline"]["checkout"]
        git(nested, "init", "-q")
        git(nested, "config", "user.name", "Synthetic")
        git(nested, "config", "user.email", "synthetic@example.invalid")
        git(nested, "add", "-A")
        git(nested, "commit", "-qm", "baseline")
        pinned = git(nested, "rev-parse", "HEAD")
    script = repo / "scripts/ci_pair/apk_pair.py"
    script.write_bytes(Path(pair.__file__).resolve().read_bytes())
    script.with_name("pr_lineage.py").write_bytes(Path(pair.__file__).resolve().with_name("pr_lineage.py").read_bytes())
    (repo / pair.CORE).write_bytes(Path(pair.core.__file__).resolve().read_bytes())
    git(repo, "add", "-A")
    git(repo, "commit", "-qm", "base")
    base = git(repo, "rev-parse", "HEAD")
    git(repo, "checkout", "-qb", "head")
    (repo / "synthetic-head").write_text("head")
    git(repo, "add", "synthetic-head")
    git(repo, "commit", "-qm", "head")
    head = git(repo, "rev-parse", "HEAD")
    merge = git(repo, "commit-tree", "HEAD^{tree}", "-p", base, "-p", head, "-m", "synthetic merge")
    git(repo, "checkout", "-q", "--detach", merge)
    (root / "event.json").write_text(json.dumps(mutate(event(), (("pull_request", "base", "sha"), base),
                                                          (("pull_request", "head", "sha"), head))))
    temp = root / "runner-temp"
    temp.mkdir()
    env = dict(environment("pull_request", profile), GITHUB_SHA=merge,
               GITHUB_EVENT_PATH=str(root / "event.json"), RUNNER_TEMP=str(temp), GH_TOKEN="SYNTHETIC_TEST_TOKEN")
    patched = mock.patch.dict(profile["baseline"], commit=pinned) if profile["baseline"] is not None else         mock.patch.object(pair, "PROFILES", {profile["workflow"]: profile})
    with patched:
        s, r, base_id = (pair.source(repo, env, profile), pair.recipes(repo, profile),
                         pair.baseline(repo, profile))
    source_set = root / "source-set"
    source_set.mkdir()
    apks = {}
    for role in profile["apks"]:
        for name in profile["apks"][role]:
            content = ("synthetic apk " + name).encode()
            (source_set / name).write_bytes(content)
            apks[name] = apk_record(name, content)
    raw = pair.core.canonical(subject(s, r, base_id, apks, profile=profile))
    (source_set / "subject.json").write_bytes(raw)
    env["PAIR_SUBJECT_SHA256"] = pair.core.bytes_hash(raw)
    archive = archive_of(source_set, root / "archive.zip", sorted(pair.members(profile)))
    env["PAIR_ARTIFACT_DIGEST"] = pair.core.bytes_hash(archive)
    b = pair.binding(env, profile)
    _, _, art, w, jobs = service_metadata(s, b, profile)
    art.update(digest="sha256:" + b["artifact_digest"], size_in_bytes=len(archive))
    responses = root / "responses.json"
    responses.write_text(json.dumps({"/actions/artifacts/2001": art, "/actions/runs/1001": w,
                                     "/actions/runs/1001/attempts/1/jobs?per_page=100": jobs}))
    result = subprocess.run([sys.executable, "-B", "-c", WRAPPER, str(script), str(responses), mode,
                             str(root / "storage-touched"), pinned], cwd=repo,
                            env=dict(os.environ, **env), capture_output=True, timeout=60)
    out = (result.stdout + result.stderr).decode()
    return result.returncode, out, temp, root


class CliControl(unittest.TestCase):
    def test_real_download_entry_extracts_a_verified_set(self):
        code, out, temp, root = cli_control("ok")
        self.assertEqual(code, 0, out)
        self.assertIn("CLI_DOWNLOAD_OK", out)
        self.assertEqual(sorted(p.name for p in (temp / pair.PAIR_DIR).iterdir()), sorted(pair.members(PROFILE)))
        service = json.loads((temp / "settings-pair-service.json").read_text())
        self.assertEqual((service["artifact_name"], service["producer_job_id"]), ("settings-debug-apks-1", 3001))
        self.assertTrue((root / "storage-touched").exists())
        for secret in ("SYNTHETIC_TEST_TOKEN", "sig="):
            self.assertNotIn(secret, out)

    def test_real_download_entry_for_the_single_source_profile(self):
        code, out, temp, root = cli_control("ok", RECOMMEND)
        self.assertEqual(code, 0, out)
        self.assertIn("CLI_DOWNLOAD_OK", out)
        self.assertEqual(sorted(p.name for p in (temp / pair.PAIR_DIR).iterdir()),
                         sorted(pair.members(RECOMMEND)))
        service = json.loads((temp / "recommend-cards-pair-service.json").read_text())
        self.assertEqual((service["artifact_name"], service["producer_job_id"]),
                         ("recommend-debug-apks-1", 3001))

    def test_tampered_or_malformed_storage_answers_are_red_without_secrets(self):
        for mode in ("tampered", "malformed"):
            with self.subTest(mode=mode):
                code, out, temp, root = cli_control(mode)
                self.assertNotEqual(code, 0)
                self.assertNotIn("CLI_DOWNLOAD_OK", out)
                self.assertFalse((temp / pair.PAIR_DIR).exists())
                self.assertFalse((temp / "settings-pair-service.json").exists())
                # Tampered bytes reach storage and fail the digest; a malformed
                # redirect is refused before any storage request is made.
                self.assertEqual((root / "storage-touched").exists(), mode == "tampered")
                for secret in ("SYNTHETIC_TEST_TOKEN", "sig=", "SYNTHETIC_NOT_A_CREDENTIAL"):
                    self.assertNotIn(secret, out)

    def test_real_entry_red_is_a_single_line_without_traceback(self):
        # Outside Actions the real script must refuse before touching anything.
        script = Path(pair.__file__).resolve()
        repo = SCRATCH / ("cli-entry-%d" % next(COUNTER))
        repo.mkdir()
        env = {k: v for k, v in os.environ.items() if not k.startswith(("GITHUB_", "PAIR_", "RUNNER_", "GH_"))}
        for argv, message in (([], "expected one APK set command"), (["stage"], "missing running workflow ref"),
                              (["download"], "missing running workflow ref")):
            result = subprocess.run([sys.executable, "-B", str(script), *argv], cwd=repo, env=env,
                                    capture_output=True, timeout=60)
            err = result.stderr.decode()
            with self.subTest(argv=argv):
                self.assertEqual(result.returncode, 1)
                self.assertEqual(err.count("\n"), 1)
                self.assertTrue(err.startswith("CI APK set verification failed: " + message), err)
                self.assertEqual(result.stdout, b"")



RECOMMEND = pair.PROFILES[".github/workflows/recommend-card-layout.yml"]
HOST_CONTROLS = "          python3 -B -m unittest discover -s scripts/ci_pair -p 'test_*.py'\n"
PREFLIGHT = "          python3 -B scripts/ci_pair/apk_pair.py preflight\n"
PREPARE_SDK = "          bash scripts/ci-prepare-sdk.sh\n"
PREPARE_HOME = "          python3 -B scripts/ci_pair/apk_pair.py prepare-debug-home\n"
SUBJECT_BUILD = "          python3 -B scripts/ci_pair/apk_pair.py build\n"
SIGNER = "          python3 -B scripts/ci_pair/apk_pair.py signer %s\n"
# Each profile's Gradle builds and signer steps, in producer order.
SETTINGS_BUILDS = (
    '          (cd settings-baseline && CI_PAIR_ROLE=baseline ./gradlew -I "$observer" :app:assembleDebug)\n',
    SIGNER % "baseline",
    '          CI_PAIR_ROLE=candidate ./gradlew -I "$observer" -PkitkatWatchUiTest '
    ":app:assembleDebug :app:assembleDebugAndroidTest\n",
    SIGNER % "candidate",
)
RECOMMEND_BUILDS = (
    "          CI_PAIR_ROLE=candidate ./gradlew -I "
    '"$GITHUB_WORKSPACE/scripts/ci_pair/observe-recipe.gradle" -PkitkatWatchUiTest '
    ":app:assembleDebug :app:assembleDebugAndroidTest\n",
    SIGNER % "candidate",
)
# `device_sha256` pins the device-side lines exactly as they are on main
# 970cfea11202c7262b4a63624ab09cc4a5665085: Settings keeps KVM, the bounded
# API 28 AVD, emulator-runner and the screenshot compare (81 lines);
# Recommendation keeps hosted KVM and emulator-runner (16 lines).
SPECS = {
    "settings": {
        "profile": PROFILE, "pinned": PIN, "flow": SETTINGS_BUILDS,
        "lane": {"timeout": "timeout-minutes: 48",
                 "name": "name: Settings API ${{ matrix.api }} ${{ matrix.shape }}"},
        "device": "      - name: Enable KVM\n",
        "evidence": "      - name: Collect only offline settings screens and stage results\n",
        "device_sha256": "09b9d64b69bdd26ed08888d532766b65e7b693034a4526e764afd144a9b5e1bb",
        "evidence_paths": [
            "settings-evidence/*.png", "settings-evidence/results.txt",
            "settings-evidence/emulator-preflight-*.json", "settings-evidence/diff/",
            "${{ runner.temp }}/settings-pair-binding.json",
            "${{ runner.temp }}/settings-pair-apk-sha256.txt"],
    },
    "recommend": {
        "profile": RECOMMEND, "pinned": None, "flow": RECOMMEND_BUILDS,
        "lane": {"timeout": "timeout-minutes: 42", "name": None},
        "device": "      - name: Enable hosted KVM\n",
        "evidence": "      - uses: actions/upload-artifact@v4\n",
        "device_sha256": "0c7146296cf1ad6ae0e43876e509b344612f71e98296bf5393b2fa221287170b",
        "evidence_paths": [
            "recommend-evidence/", "${{ runner.temp }}/recommend-cards-pair-binding.json",
            "${{ runner.temp }}/recommend-cards-pair-apk-sha256.txt"],
    },
}


def contract_problems(text, observer, spec):
    problems = []
    def need(ok, message):
        if not ok:
            problems.append(message)
    profile, pinned, flow = spec["profile"], spec["pinned"], list(spec["flow"])
    consumer_name = profile["consumer"]
    marker = "\n  " + consumer_name + ":\n"
    if text.count(marker) != 1:
        return [consumer_name + " job missing or ambiguous"]
    producer, consumer = text.split(marker)
    need(re.findall(r"(?m)^  ([a-z][a-z-]*):\n", text.split("\njobs:\n", 1)[1])
         == [profile["producer"], consumer_name], "jobs")
    # The service binding finds the producer by the Jobs API `name`, which is the
    # display name: it must stay the job id that GITHUB_JOB also reports.
    job_head = text.split("\n  " + profile["producer"] + ":\n", 1)[1].split("    runs-on:", 1)[0] \
        if "\n  " + profile["producer"] + ":\n" in text else "name:"
    need("name:" not in job_head, "producer job must keep its id as display name")
    need(all(producer.count(line) == 1 for line in flow)
         and producer.count("./gradlew") == len([line for line in flow if "./gradlew" in line]),
         "exactly the declared builds and signer steps")
    need(producer.count("cache: gradle") == 1, "producer Gradle cache")
    order = [HOST_CONTROLS, PREFLIGHT, PREPARE_SDK, PREPARE_HOME] + flow + [
        SUBJECT_BUILD, "- name: " + profile["upload_step"] + "\n"]
    positions = [producer.find(part) for part in order]
    need(all(p >= 0 for p in positions) and positions == sorted(positions), "producer step order")
    need(producer.count('export ANDROID_USER_HOME="$RUNNER_TEMP/%s"\n' % pair.HOME) == 1
         and "CI_PAIR_TOOLCHAIN_DIR" in producer, "producer disposable debug home")
    if pinned is None:
        need("ref:" not in producer and "ref:" not in consumer,
             "a single-source profile must not check out another ref")
    else:
        need(producer.count("ref: " + pinned + "\n") == 1 and consumer.count("ref: " + pinned + "\n") == 1,
             "both checkouts pin the baseline commit")
    need("actions: read" not in producer and "GH_TOKEN" not in producer,
         "producer stays read-only without token use")
    need("timeout-minutes: 30" in producer, "producer timeout")
    upload = producer[producer.find("- name: " + profile["upload_step"]):] \
        if profile["upload_step"] in producer else ""
    for needle in ("name: " + profile["artifact"] + "${{ steps.build_pair.outputs.producer_attempt }}",
                   "path: ${{ runner.temp }}/" + pair.PAIR_DIR + "/", "overwrite: false",
                   "if-no-files-found: error", "retention-days: 3", "id: upload_pair"):
        need(needle in upload, "upload " + needle)
    for output in ("producer_attempt: ${{ steps.build_pair.outputs.producer_attempt }}",
                   "subject_sha256: ${{ steps.build_pair.outputs.subject_sha256 }}",
                   "artifact_id: ${{ steps.upload_pair.outputs.artifact-id }}",
                   "artifact_digest: ${{ steps.upload_pair.outputs.artifact-digest }}"):
        need(producer.count(output + "\n") == 1, "output " + output)
    need("    needs: pair\n" in consumer and "    if: ${{ !cancelled() }}\n" in consumer,
         "consumer must run (and fail) unless cancelled")
    need("    permissions:\n      contents: read\n      actions: read\n" in consumer,
         "consumer read permissions")
    for line in ("PAIR_RESULT: ${{ needs.pair.result }}",
                 "PAIR_PRODUCER_ATTEMPT: ${{ needs.pair.outputs.producer_attempt }}",
                 "PAIR_SUBJECT_SHA256: ${{ needs.pair.outputs.subject_sha256 }}",
                 "PAIR_ARTIFACT_ID: ${{ needs.pair.outputs.artifact_id }}",
                 "PAIR_ARTIFACT_DIGEST: ${{ needs.pair.outputs.artifact_digest }}",
                 "PAIR_API: ${{ matrix.api }}", "PAIR_SHAPE: ${{ matrix.shape }}"):
        need(consumer.count("      " + line + "\n") == 1, "binding " + line)
    need("    steps:\n      - name: Require successful pair producer\n"
         '        run: test "$PAIR_RESULT" = success\n' in consumer,
         "consumer must require a successful producer first")
    steps = ['run: test "$PAIR_RESULT" = success', "uses: actions/checkout@v4",
             "run: python3 -B scripts/ci_pair/apk_pair.py preflight-consumer",
             "GH_TOKEN: ${{ github.token }}\n        run: python3 -B scripts/ci_pair/apk_pair.py download",
             "run: python3 -B scripts/ci_pair/apk_pair.py stage", spec["device"]]
    positions = [consumer.find(part) for part in steps]
    need(all(p >= 0 for p in positions) and positions == sorted(positions), "consumer step order")
    for forbidden in ("./gradlew", "cache: gradle", "ANDROID_USER_HOME", "CI_PAIR_ROLE", "continue-on-error",
                      "download-artifact@", "ci-prepare-sdk"):
        need(forbidden not in consumer, "consumer must not " + forbidden)
    lanes = set(re.findall(r"- \{api: (\d+), target: [^,]+, profile: '?[^,']+'?, shape: ([a-z-]+)(?:, ram: \d+M)?\}",
                           consumer))
    need(lanes == set(profile["lanes"])
         and len(re.findall(r"- \{api: \d+,", consumer)) == len(profile["lanes"]), "lanes")
    need("fail-fast: false" in consumer and spec["lane"]["timeout"] in consumer
         and (spec["lane"]["name"] is None or spec["lane"]["name"] in consumer), "lane settings")
    tail = consumer[consumer.find(spec["device"]):consumer.find(spec["evidence"])] \
        if spec["device"] in consumer and spec["evidence"] in consumer else ""
    need(pair.core.bytes_hash(tail.encode()) == spec["device_sha256"],
         "device steps differ from the pinned original")
    evidence = consumer[consumer.find(spec["evidence"]):]
    paths = re.search(r"          path: \|\n((?:            .*\n)+)", evidence)
    need(paths is not None and paths[1].splitlines() == ["            " + p for p in spec["evidence_paths"]],
         "evidence upload paths")
    need("if-no-files-found: warn" in evidence and "retention-days: 7" in evidence, "evidence retention")
    need(text.count("GH_TOKEN:") == 1, "token use")
    need(re.search(r"(?m)^name: " + re.escape(profile["workflow_name"]) + "$", text) is not None, "workflow name")
    triggers = text.split("\njobs:\n")[0]
    for name in profile["events"]:
        need(re.search(r"(?m)^  " + name + r":", triggers) is not None, "trigger " + name)
    for path_filter in ("      - 'scripts/ci_pair/**'\n", "      - 'scripts/short-video-ci/pair.py'\n"):
        need(path_filter in triggers, "pull_request path filter " + path_filter.strip())
    if observer is not None:
        for needle in ("android.buildTypes.getByName('debug').signingConfig",
                       "selected.storeFile?.absoluteFile != expected.absoluteFile",
                       "Files.exists(key, LinkOption.NOFOLLOW_LINKS)",
                       "key_absent_before_build: !presentBefore",
                       "key_size: presentBefore ? Files.size(key) : null",
                       "key_mtime_ms: presentBefore ? Files.getLastModifiedTime(key).toMillis() : null",
                       "role + '-debug-signer.json'", "role + '.json'"):
            need(needle in observer, "observer " + needle)
        need("storePassword" not in observer and "keyPassword" not in observer,
             "observer never reads passwords")
    return problems


def settings_mutations(text):
    def drop(needle):
        assert needle in text, needle
        return text.replace(needle, "", 1)
    def swap(old, new):
        assert old in text, old
        return text.replace(old, new, 1)
    def in_consumer(old, new):
        producer, consumer = text.split("\n  settings:\n")
        assert old in consumer, old
        return producer + "\n  settings:\n" + consumer.replace(old, new, 1)
    return [
        ("consumer rebuilds", lambda: swap("      - name: Enable KVM\n",
                                           "      - run: ./gradlew :app:assembleDebug\n      - name: Enable KVM\n")),
        ("consumer caches Gradle", lambda: swap(
            "      - name: Validate successful same-run artifact binding\n",
            "      - uses: actions/setup-java@v4\n        with:\n          cache: gradle\n"
            "      - name: Validate successful same-run artifact binding\n")),
        ("producer display name hides its id", lambda: swap(
            "  pair:\n    runs-on: ubuntu-latest\n", "  pair:\n    name: Build pair\n    runs-on: ubuntu-latest\n")),
        ("no producer dependency", lambda: drop("    needs: pair\n")),
        ("skipped lanes turn green", lambda: drop("    if: ${{ !cancelled() }}\n")),
        ("no producer result gate", lambda: drop(
            '      - name: Require successful pair producer\n        run: test "$PAIR_RESULT" = success\n')),
        ("dropped API30 lane", lambda: drop(
            "          - {api: 30, target: android-wear, profile: wearos_square, shape: square, ram: 1536M}\n")),
        ("lane shape changed", lambda: swap("shape: square, ram: 1536M}", "shape: round, ram: 1536M}")),
        ("lane shape bound to a literal", lambda: swap("PAIR_SHAPE: ${{ matrix.shape }}", "PAIR_SHAPE: legacy-square")),
        ("lane bound to another API", lambda: swap("PAIR_API: ${{ matrix.api }}", "PAIR_API: 28")),
        ("name-based artifact download", lambda: swap(
            "        run: python3 -B scripts/ci_pair/apk_pair.py download", "        run: echo skip")),
        ("consumer cannot read the artifact", lambda: swap("      actions: read\n    runs-on", "    runs-on")),
        ("producer gets read scope", lambda: swap(
            "    outputs:\n      producer_attempt",
            "    permissions:\n      actions: read\n    outputs:\n      producer_attempt")),
        ("baseline moved in the consumer", lambda: in_consumer("ref: " + PIN + "\n", "ref: " + H + "\n")),
        ("upload step renamed", lambda: swap("- name: " + PROFILE["upload_step"], "- name: Upload pair")),
        ("upload overwrites", lambda: swap("overwrite: false", "overwrite: true")),
        ("candidate signer step dropped", lambda: drop(SIGNER % "candidate")),
        ("baseline built after the candidate", lambda: drop(SETTINGS_BUILDS[0] + SIGNER % "baseline")),
        ("token used in the producer", lambda: swap(
            '          observer="$GITHUB_WORKSPACE/scripts/ci_pair/observe-recipe.gradle"\n',
            '          observer="$GITHUB_WORKSPACE/scripts/ci_pair/observe-recipe.gradle"\n          echo "$GH_TOKEN"\n')),
        ("host controls skipped", lambda: drop(HOST_CONTROLS)),
        ("continue-on-error", lambda: swap(
            "        run: python3 -B scripts/ci_pair/apk_pair.py stage\n",
            "        continue-on-error: true\n        run: python3 -B scripts/ci_pair/apk_pair.py stage\n")),
        ("device step edited", lambda: swap("-no-snapshot -camera-back none", "-snapshot -camera-back none")),
        ("producer baseline checkout dropped", lambda: drop("          ref: " + PIN + "\n")),
        ("evidence path dropped", lambda: drop("            settings-evidence/diff/\n")),
        ("push trigger removed", lambda: drop("  push:\n    branches: [feature/settings-reglass]\n")),
        ("ci_pair trigger path dropped", lambda: drop("      - 'scripts/ci_pair/**'\n")),
        ("shared core trigger path dropped", lambda: drop("      - 'scripts/short-video-ci/pair.py'\n")),
    ]


def recommend_mutations(text):
    def drop(needle):
        assert needle in text, needle
        return text.replace(needle, "", 1)
    def swap(old, new):
        assert old in text, old
        return text.replace(old, new, 1)
    return [
        ("consumer rebuilds", lambda: swap(
            "      - name: Enable hosted KVM\n",
            "      - run: ./gradlew :app:assembleDebug\n      - name: Enable hosted KVM\n")),
        ("producer display name hides its id", lambda: swap(
            "  pair:\n    runs-on: ubuntu-latest\n", "  pair:\n    name: Build pair\n    runs-on: ubuntu-latest\n")),
        ("no producer dependency", lambda: drop("    needs: pair\n")),
        ("skipped lanes turn green", lambda: drop("    if: ${{ !cancelled() }}\n")),
        ("no producer result gate", lambda: drop(
            '      - name: Require successful pair producer\n        run: test "$PAIR_RESULT" = success\n')),
        ("dropped API30 lane", lambda: drop(
            "          - {api: 30, target: android-wear, profile: wearos_small_round, shape: round}\n")),
        ("lane shape changed", lambda: swap("shape: square}", "shape: round}")),
        ("lane bound to a literal", lambda: swap("PAIR_API: ${{ matrix.api }}", "PAIR_API: 19")),
        ("name-based artifact download", lambda: swap(
            "        run: python3 -B scripts/ci_pair/apk_pair.py download", "        run: echo skip")),
        ("consumer cannot read the artifact", lambda: swap("      actions: read\n    runs-on", "    runs-on")),
        ("producer gets read scope", lambda: swap(
            "    outputs:\n      producer_attempt",
            "    permissions:\n      actions: read\n    outputs:\n      producer_attempt")),
        ("upload step renamed", lambda: swap("- name: " + RECOMMEND["upload_step"], "- name: Upload pair")),
        ("upload overwrites", lambda: swap("overwrite: false", "overwrite: true")),
        ("signer step dropped", lambda: drop(SIGNER % "candidate")),
        ("second ref smuggled into the producer", lambda: swap(
            "      - uses: actions/setup-java@v4\n",
            "      - uses: actions/checkout@v4\n        with:\n          ref: " + PIN
            + "\n          path: other\n      - uses: actions/setup-java@v4\n")),
        ("host controls skipped", lambda: drop(HOST_CONTROLS)),
        ("continue-on-error", lambda: swap(
            "        run: python3 -B scripts/ci_pair/apk_pair.py stage\n",
            "        continue-on-error: true\n        run: python3 -B scripts/ci_pair/apk_pair.py stage\n")),
        ("device step edited", lambda: swap("-no-snapshot -camera-back none", "-snapshot -camera-back none")),
        ("emulator script pinned to one lane", lambda: swap(
            "bash scripts/ui/recommend-cards.sh ${{ matrix.api }} ${{ matrix.shape }}",
            "bash scripts/ui/recommend-cards.sh 19 square")),
        ("evidence path dropped", lambda: drop("            ${{ runner.temp }}/recommend-cards-pair-binding.json\n")),
        ("dispatch trigger removed", lambda: drop("  workflow_dispatch:\n")),
        ("ci_pair trigger path dropped", lambda: drop("      - 'scripts/ci_pair/**'\n")),
        ("shared core trigger path dropped", lambda: drop("      - 'scripts/short-video-ci/pair.py'\n")),
    ]


class ContractChecks:
    """Collected through each concrete workflow class below, never on its own."""
    SPEC = None

    def setUp(self):
        self.text = (pair.ROOT / self.spec["profile"]["workflow"]).read_text()
        self.observer = (pair.ROOT / pair.OBSERVER).read_text()

    @property
    def spec(self):
        return SPECS[self.SPEC]

    def check(self, text=None, observer=None):
        return contract_problems(text or self.text, self.observer if observer is None else observer, self.spec)

    def test_producer_and_independent_device_lanes(self):
        self.assertEqual(self.check(), [])

    def test_observer_must_verify_the_selected_disposable_signer(self):
        for old, new in (("selected.storeFile?.absoluteFile != expected.absoluteFile", "false"),
                         ("def alias = selected?.keyAlias", "def p = selected?.storePassword"),
                         ("key_absent_before_build: !presentBefore", "key_absent_before_build: true"),
                         ("role + '-debug-signer.json'", "'debug-signer.json'"),
                         ("role + '.json'", "'toolchain.json'")):
            with self.subTest(old=old):
                self.assertNotEqual(self.check(observer=self.observer.replace(old, new, 1)), [])
        self.assertEqual(self.check(), [])


class SettingsContract(ContractChecks, unittest.TestCase):
    SPEC = "settings"

    def test_negative_controls(self):
        for label, mutate_text in settings_mutations(self.text):
            with self.subTest(label=label):
                mutated = mutate_text()
                self.assertNotEqual(mutated, self.text)
                self.assertNotEqual(self.check(mutated), [])
        self.assertEqual(self.check(), [])

    def test_profile_matches_the_workflow_and_the_untouched_harness(self):
        text = self.text
        self.assertEqual(text.count("- name: " + PROFILE["upload_step"] + "\n"), 1)
        self.assertIn("name: " + PROFILE["artifact"] + "${{ steps.build_pair.outputs.producer_attempt }}", text)
        self.assertIn(pair.OBSERVER + '"', text)
        for path in pair.CANDIDATE_INPUTS + (WF,):
            self.assertTrue((pair.ROOT / path).is_file(), path)
        self.assertEqual(PROFILE["staging"]["baseline-app-debug.apk"], "settings-baseline/" + pair.APP_APK)
        harness = (pair.ROOT / "scripts/ui/settings-acceptance.sh").read_text()
        # The untouched device harness installs from these exact paths.
        self.assertIn("apk=app/build/outputs/apk\n", harness)
        self.assertIn('install_apk "settings-baseline/$apk/debug/app-debug.apk"\n', harness)
        self.assertIn('install_apk "$apk/androidTest/debug/app-debug-androidTest.apk"\n', harness)
        self.assertIn('install_apk -r "$apk/debug/app-debug.apk"\n', harness)
        self.assertIn("git -C settings-baseline rev-parse HEAD", harness)


class RecommendContract(ContractChecks, unittest.TestCase):
    SPEC = "recommend"

    def test_negative_controls(self):
        for label, mutate_text in recommend_mutations(self.text):
            with self.subTest(label=label):
                mutated = mutate_text()
                self.assertNotEqual(mutated, self.text)
                self.assertNotEqual(self.check(mutated), [])
        self.assertEqual(self.check(), [])

    def test_profile_matches_the_workflow_and_the_untouched_harness(self):
        text = self.text
        self.assertEqual(text.count("- name: " + RECOMMEND["upload_step"] + "\n"), 1)
        self.assertIn("name: " + RECOMMEND["artifact"] + "${{ steps.build_pair.outputs.producer_attempt }}", text)
        self.assertNotIn("settings-baseline", text)
        for path in pair.CANDIDATE_INPUTS + (RECOMMEND["workflow"],):
            self.assertTrue((pair.ROOT / path).is_file(), path)
        harness = (pair.ROOT / "scripts/ui/recommend-cards.sh").read_text()
        self.assertIn("a install -t app/build/outputs/apk/debug/app-debug.apk | grep -F Success\n", harness)
        self.assertIn("a install -t app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk | grep -F Success\n",
                      harness)


def recommend_identity(event_name="pull_request"):
    env = environment(event_name, RECOMMEND)
    with mock.patch.object(pair, "commit", return_value={"commit": M, "tree": T, "parents": [B, H]}):
        s = pair.source(SCRATCH, event_env(event(event_name), env), RECOMMEND)
    return s, env


class RecommendProfileTests(unittest.TestCase):
    def test_single_source_profile_members_lanes_and_events(self):
        self.assertIs(pair.select(environment("pull_request", RECOMMEND)), RECOMMEND)
        self.assertIs(pair.select(environment("workflow_dispatch", RECOMMEND)), RECOMMEND)
        self.assertEqual(pair.members(RECOMMEND),
                         {"subject.json", "candidate-app-debug.apk", "candidate-app-debug-androidTest.apk"})
        self.assertEqual((RECOMMEND["roles"], RECOMMEND["baseline"]), (("candidate",), None))
        self.assertIsNone(pair.baseline(SCRATCH, RECOMMEND))
        with self.assertRaises(ValueError):  # push is not a trigger of this workflow
            recommend_identity("push")
        s, _ = recommend_identity("workflow_dispatch")
        self.assertEqual((s["event"], s["head"], s["commit"]), ("workflow_dispatch", M, M))
        # A profile cannot be driven from another workflow's run.
        with mock.patch.object(pair, "commit", return_value={"commit": M, "tree": T, "parents": [B, H]}), \
                self.assertRaises(ValueError):
            pair.source(SCRATCH, event_env(event(), environment("pull_request")), RECOMMEND)

    def test_binding_follows_the_lanes_and_artifact_of_this_workflow(self):
        for api, shape in sorted(RECOMMEND["lanes"]):
            b = pair.binding(dict(environment("pull_request", RECOMMEND), PAIR_API=api, PAIR_SHAPE=shape), RECOMMEND)
            self.assertEqual((b["artifact_name"], b["api"], b["shape"]), ("recommend-debug-apks-1", api, shape))
        for api, shape in (("30", "square"), ("19", "round"), ("28", "round"), ("19", "legacy-square")):
            with self.subTest(lane=(api, shape)), self.assertRaises(ValueError):
                pair.binding(dict(environment("pull_request", RECOMMEND), PAIR_API=api, PAIR_SHAPE=shape), RECOMMEND)
        with self.assertRaises(ValueError):  # the Settings consumer is not this profile's consumer
            pair.binding(dict(environment("pull_request", RECOMMEND), GITHUB_JOB="settings"), RECOMMEND)
        with self.assertRaises(ValueError):  # and a Recommendation lane is not a Settings lane
            pair.binding(dict(environment(), PAIR_API="19", PAIR_SHAPE="square"), PROFILE)

    def test_single_source_subject_and_service_binding(self):
        root = SCRATCH / ("recommend-%d" % next(COUNTER))
        repo = root / "repo"
        repo.mkdir(parents=True)
        synthetic_repo(repo)
        s, env = recommend_identity()
        r = pair.recipes(repo, RECOMMEND)
        self.assertEqual(set(r), {"candidate"})
        folder = root / "set"
        folder.mkdir()
        apks = {}
        for name in pair.members(RECOMMEND) - {"subject.json"}:
            content = ("synthetic recommend " + name).encode()
            (folder / name).write_bytes(content)
            apks[name] = apk_record(name, content)
        data = subject(s, r, None, apks, profile=RECOMMEND)
        raw = pair.core.canonical(data)
        (folder / "subject.json").write_bytes(raw)
        bound = lambda: pair.binding(dict(env, PAIR_SUBJECT_SHA256=pair.core.bytes_hash(
            (folder / "subject.json").read_bytes())), RECOMMEND)
        self.assertIsNone(data["baseline"])
        self.assertEqual(pair.verify_subject(folder, s, r, None, bound(), RECOMMEND), data)
        args = service_metadata(s, bound(), RECOMMEND)
        service = pair.service_binding(*args[:2], RECOMMEND, *args[2:])
        self.assertEqual((service["producer_job_id"], service["artifact_name"]), (3001, "recommend-debug-apks-1"))
        other = service_metadata(source()[0], pair.binding(environment(), PROFILE), PROFILE)
        with self.assertRaises(ValueError):  # Settings metadata cannot stand in for it
            pair.service_binding(s, bound(), RECOMMEND, *other[2:])
        for label, changes in (
                ("baseline tree", (("baseline",), BASE)),
                ("baseline recipe", (("recipe",), dict(r, baseline={"variant": "debug"}))),
                ("baseline toolchain", (("toolchain",), {"candidate": toolchain(), "baseline": toolchain()})),
                ("baseline record", (("apks",), dict(apks, **{"baseline-app-debug.apk": apks["candidate-app-debug.apk"]}))),
                ("settings profile", (("profile",), "settings")),
                ("candidate under the baseline role", (("apks", "candidate-app-debug.apk", "role"), "baseline"))):
            (folder / "subject.json").write_bytes(pair.core.canonical(mutate(data, changes)))
            with self.subTest(label=label), self.assertRaises(ValueError):
                pair.verify_subject(folder, s, r, None, bound(), RECOMMEND)
        (folder / "subject.json").write_bytes(raw)
        # The candidate identity is workflow-independent; the profile key above
        # is what keeps a set from serving another workflow.
        self.assertEqual(s, source()[0])
        with self.assertRaises(ValueError):
            pair.verify_subject(folder, mutate(s, (("commit",), H)), r, None, bound(), RECOMMEND)
        self.assertEqual(pair.verify_subject(folder, s, r, None, bound(), RECOMMEND), data)

    def test_stage_places_both_apks_at_the_original_install_paths(self):
        repo = SCRATCH / ("recommend-stage-%d" % next(COUNTER))
        repo.mkdir()
        synthetic_repo(repo)
        s, env = recommend_identity()
        r = pair.recipes(repo, RECOMMEND)
        folder = repo.parent / "set"
        folder.mkdir()
        apks = {}
        for name in pair.members(RECOMMEND) - {"subject.json"}:
            content = ("synthetic recommend " + name).encode()
            (folder / name).write_bytes(content)
            apks[name] = apk_record(name, content)
        raw = pair.core.canonical(subject(s, r, None, apks, profile=RECOMMEND))
        (folder / "subject.json").write_bytes(raw)
        env.update(PAIR_SUBJECT_SHA256=pair.core.bytes_hash(raw), PAIR_API="30", PAIR_SHAPE="round")
        b = pair.binding(env, RECOMMEND)
        (repo.parent / "recommend-cards-pair-service.json").write_bytes(
            pair.core.canonical(dict(b, producer_job_id=3001, archive_size=5000)))
        with mock.patch.object(pair.core, "sdk_root"), \
                mock.patch.object(pair, "inspect_set", return_value=apks), mock.patch.object(pair, "check_native"), \
                mock.patch.object(pair, "source", return_value=s), mock.patch.object(pair, "recipes", return_value=r), \
                mock.patch.object(pair, "baseline", return_value=None), mock.patch("builtins.print") as printed:
            pair.do_stage(repo, env, RECOMMEND, s, r, None, folder)
        printed.assert_called_once_with(
            "CI_PAIR_VERIFIED profile=recommend lane=30/round producer_attempt=1 archive=verified members=verified",
            flush=True)
        self.assertEqual((repo.parent / "recommend-cards-pair-apk-sha256.txt").read_text().splitlines(), [
            "%s  %s" % (apks["candidate-app-debug-androidTest.apk"]["sha256"], pair.TEST_APK),
            "%s  %s" % (apks["candidate-app-debug.apk"]["sha256"], pair.APP_APK)])
        # Both APKs are staged with the bytes the subject recorded.
        self.assertEqual(pair.core.file_hash(repo / pair.APP_APK),
                         apks["candidate-app-debug.apk"]["sha256"])
        self.assertEqual(pair.core.file_hash(repo / pair.TEST_APK),
                         apks["candidate-app-debug-androidTest.apk"]["sha256"])


if __name__ == "__main__":
    unittest.main()
