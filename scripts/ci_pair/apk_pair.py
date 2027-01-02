"""One same-run, read-only Debug APK set for the Settings and Recommendation lanes.

The transfer protocol is the Short-video pilot's (scripts/short-video-ci/pair.py,
PR #341): the archive is downloaded by its exact immutable ID, checked against
the producer's SHA-256 and GitHub metadata *before* opening it, then every
member, role, recipe, toolchain, signer and version is checked again before
staging. What differs from the Short-video pair is explicit in PROFILES:

  * the profile is selected by the running workflow file (GITHUB_WORKFLOW_REF),
    and pull_request, push and workflow_dispatch runs are all accepted;
  * the Settings profile carries two source trees: a pinned baseline (app APK)
    and the candidate (app + instrumentation APK). The device harness runs the
    candidate instrumentation against the baseline and then replaces it, so
    all three APKs must share one disposable Debug certificate, and the two app
    APKs must not be the same build. The Recommendation profile is the
    single-source shape: one candidate tree, two APKs.
Nothing here attests a device test result, changes a fixture, or caches APKs.
"""
import importlib.util
import os
from pathlib import Path
import re
import shutil
import stat
import subprocess
import sys
import tempfile
from urllib import error
import xml.etree.ElementTree as ET
import zipfile

# Also support the exact-file import used by the host CLI entry tests.
sys.path.insert(0, str(Path(__file__).resolve().parent))
from pr_lineage import clean_graph, verified_stale

ROOT = Path(__file__).resolve().parents[2]
CORE = "scripts/short-video-ci/pair.py"
OBSERVER = "scripts/ci_pair/observe-recipe.gradle"
MECHANISM = "ci-pair"
HOME = "ci-pair-debug-home"
KEY = "debug.keystore"
PAIR_DIR = "ci-pair"
SIGNER_STATE = "ci-pair-signer.json"
APP_APK = "app/build/outputs/apk/debug/app-debug.apk"
TEST_APK = "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"
ROLES = {
    "baseline": {"variant": "debug", "tasks": [":app:assembleDebug"], "properties": []},
    "candidate": {"variant": "debug-kitkat-watch-ui",
                  "tasks": [":app:assembleDebug", ":app:assembleDebugAndroidTest"],
                  "properties": ["kitkatWatchUiTest"]},
}
# Candidate checkout: the Gradle wrapper/build files, the scripts that check the
# packaged content, the transfer's own verifier and the workflow that runs it.
CANDIDATE_INPUTS = (
    "gradlew", "gradle/wrapper/gradle-wrapper.jar", "gradle/wrapper/gradle-wrapper.properties",
    "gradle.properties", "settings.gradle", "build.gradle", "app/build.gradle",
    "app/src/androidTest/hiwear-main-dex.pro", "scripts/legacy-resources/hiwear_primary_dex.py",
    "scripts/ijk-api19/verify-ijk-package.py", "scripts/ijk-api19/prebuilt/armeabi-v7a/SHA256SUMS",
    "scripts/ijk-api19/prebuilt/x86/SHA256SUMS", "scripts/ci-prepare-sdk.sh",
    "scripts/ci_pair/apk_pair.py", "scripts/ci_pair/observe-recipe.gradle",
    "scripts/ci_pair/test_apk_pair.py", "scripts/ci_pair/pr_lineage.py",
    "scripts/ci_pair/test_pr_lineage.py", CORE,
)
# The pinned baseline tree brings its own Gradle files. Its APK is still
# checked by the candidate checkout's scripts, which the candidate recipe binds.
BASELINE_INPUTS = (
    "gradlew", "gradle/wrapper/gradle-wrapper.jar", "gradle/wrapper/gradle-wrapper.properties",
    "gradle.properties", "settings.gradle", "build.gradle", "app/build.gradle",
)
PROFILES = {
    ".github/workflows/settings-acceptance.yml": {
        "workflow": ".github/workflows/settings-acceptance.yml",
        "key": "settings",
        "workflow_name": "Settings upgrade and watch UI",
        "events": ("pull_request", "push", "workflow_dispatch"),
        "producer": "pair",
        "upload_step": "Upload immutable settings Debug APK set",
        "consumer": "settings",
        "lanes": {("19", "legacy-square"), ("21", "phone"), ("28", "round"), ("30", "square")},
        "artifact": "settings-debug-apks-",
        "evidence": "settings-pair",
        "roles": ("baseline", "candidate"),
        "baseline": {"commit": "96639cf3d23511f7e0d00e52bd915c3e72e4b0ad",
                     "checkout": "settings-baseline"},
        "apks": {
            "baseline": {"baseline-app-debug.apk": APP_APK},
            "candidate": {"candidate-app-debug.apk": APP_APK,
                          "candidate-app-debug-androidTest.apk": TEST_APK},
        },
        "staging": {
            "baseline-app-debug.apk": "settings-baseline/" + APP_APK,
            "candidate-app-debug.apk": APP_APK,
            "candidate-app-debug-androidTest.apk": TEST_APK,
        },
    },
    ".github/workflows/recommend-card-layout.yml": {
        "workflow": ".github/workflows/recommend-card-layout.yml",
        "key": "recommend",
        "workflow_name": "Recommendation card layout on small screens",
        "events": ("pull_request", "workflow_dispatch"),
        "producer": "pair",
        "upload_step": "Upload immutable recommendation Debug APK set",
        "consumer": "layout",
        "lanes": {("19", "square"), ("30", "round")},
        "artifact": "recommend-debug-apks-",
        "evidence": "recommend-cards-pair",
        "roles": ("candidate",),
        "baseline": None,
        "apks": {"candidate": {"candidate-app-debug.apk": APP_APK,
                               "candidate-app-debug-androidTest.apk": TEST_APK}},
        "staging": {"candidate-app-debug.apk": APP_APK,
                    "candidate-app-debug-androidTest.apk": TEST_APK},
    },
}


def _load_core():
    # The Short-video verifier stays the single implementation of the shared
    # checks. Load it by path and never write bytecode into either checkout.
    sys.dont_write_bytecode = True
    spec = importlib.util.spec_from_file_location("rebili_short_video_pair", ROOT / CORE)
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


core = _load_core()
require, PairError = core.require, core.PairError


def select(env):
    prefix = core.REPO + "/.github/workflows/"
    ref = env.get("GITHUB_WORKFLOW_REF") or ""
    require(ref.startswith(prefix) and "@" in ref, "missing running workflow ref")
    profile = PROFILES.get(".github/workflows/" + ref[len(prefix):].split("@", 1)[0])
    require(profile is not None, "workflow has no APK set profile")
    return profile


def members(profile):
    return {"subject.json"} | {name for apks in profile["apks"].values() for name in apks}


def role_root(root, profile, role):
    return root if role == "candidate" else root / profile["baseline"]["checkout"]


def recipe(root, profile, role):
    names = CANDIDATE_INPUTS + (profile["workflow"],) if role == "candidate" else BASELINE_INPUTS
    value = dict(ROLES[role], role=role, observer=OBSERVER, jdk="temurin-17",
                 package=core.APP, abis=sorted(core.ABIS),
                 signer="ephemeral-android-debug-certificate",
                 debug_home="fresh-producer-runner-temp-android-user-home",
                 inputs={name: core.file_hash(role_root(root, profile, role) / name)
                         for name in names})
    if role == "candidate":
        value.update(test_package=core.APP + ".test", runner=core.RUNNER)
    return value


def recipes(root, profile):
    return {role: recipe(root, profile, role) for role in profile["roles"]}


def commit(root):
    """Exact HEAD commit, tree header and ordered parent headers of a clean checkout."""
    clean_graph(root)
    require(not os.path.lexists(root / "local.properties"), "local.properties prohibited")
    require(core.run(["git", "--no-replace-objects", "status", "--porcelain", "--untracked-files=no"], root) == b"",
            "checkout has tracked modifications")
    sha = core.run(["git", "--no-replace-objects", "rev-parse", "HEAD"], root).decode("ascii").strip()
    raw = core.run(["git", "--no-replace-objects", "cat-file", "commit", "HEAD"], root).split(b"\n\n", 1)[0].splitlines()
    trees = [line[5:].decode("ascii") for line in raw if line.startswith(b"tree ")]
    parents = [line[7:].decode("ascii") for line in raw if line.startswith(b"parent ")]
    require(len(trees) == 1, "invalid raw commit tree header")
    for obj in (sha, trees[0], *parents):
        core.sha1(obj)
    clean_graph(root)
    return {"commit": sha, "tree": trees[0], "parents": parents}


def repository(repo):
    require(isinstance(repo, dict) and repo.get("full_name") == core.REPO
            and type(repo.get("id")) is int and repo["id"] == core.REPO_ID,
            "wrong base repository")
    return repo["id"]


def source(root, env, profile):
    """Identity of the candidate checkout for each accepted event."""
    name = env.get("GITHUB_EVENT_NAME")
    require(select(env) is profile
            and env.get("GITHUB_WORKFLOW_REF") == core.REPO + "/" + profile["workflow"] + "@" + (env.get("GITHUB_REF") or ""),
            "wrong running workflow or ref for this profile")
    require(env.get("GITHUB_ACTIONS") == "true" and name in profile["events"],
            "not an expected Actions event")
    require(env.get("GITHUB_REPOSITORY") == core.REPO
            and env.get("GITHUB_REPOSITORY_ID") == str(core.REPO_ID), "wrong base repository")
    event = core.read_json(core.bounded_read(Path(env["GITHUB_EVENT_PATH"]), core.API_LIMIT),
                           core.API_LIMIT)
    repository(event["repository"])
    actual = commit(root)
    s = {"event": name, "repo": core.REPO, "repo_id": core.REPO_ID,
         "run": core.positive(env.get("GITHUB_RUN_ID"), "workflow run")}
    if name == "pull_request":
        pr, number = event["pull_request"], event["number"]
        require(type(number) is int and number > 0 and pr["number"] == number
                and env.get("GITHUB_REF") == "refs/pull/%d/merge" % number,
                "wrong PR merge ref")
        repository(pr["base"]["repo"])
        head_id = pr["head"]["repo"]["id"]
        require(type(head_id) is int and head_id > 0 and pr["base"]["ref"] == "main",
                "wrong PR base or head repository")
        ordered = [pr["base"]["sha"], pr["head"]["sha"]]
        # checkout@v4 is depth=1. Pretty %P obeys Git's shallow graft and may
        # hide both parents; inspect the immutable commit object's headers.
        require(env.get("GITHUB_SHA") == actual["commit"] and len(actual["parents"]) == 2
                and actual["parents"][1] == ordered[1] and len(set(actual["parents"])) == 2,
                "checkout is not the exact ordered PR merge")
        for obj in (*ordered, *actual["parents"]):
            core.sha1(obj)
        if actual["parents"][0] != ordered[0]:
            # A verified stale event can test this exact actual merge, but
            # cannot impersonate its original event base or authorize merging.
            try:
                s["lineage"] = verified_stale(root, env, event, actual["commit"], actual["tree"], actual["parents"])
            except ValueError:
                raise PairError("unverified stale PR merge identity") from None
        s.update(pr=number, head_repo_id=head_id, ref=env["GITHUB_REF"], head=ordered[1])
    else:
        ref = env.get("GITHUB_REF") or ""
        require(re.fullmatch(r"refs/(?:heads|tags)/[A-Za-z0-9._/-]+", ref)
                and env.get("GITHUB_SHA") == actual["commit"],
                "checkout is not the triggered ref tip")
        # push carries the full branch ref; workflow_dispatch carries the short name.
        if name == "push":
            require(ref.startswith("refs/heads/"), "push must target a branch")
        expected = ref if name == "push" else ref.split("/", 2)[2]
        require(event.get("ref") == expected
                and (name != "push" or event.get("after") == actual["commit"]),
                "event payload does not match the checkout")
        s.update(head_repo_id=core.REPO_ID, ref=ref, head=actual["commit"])
    for obj in (actual["commit"], actual["tree"]):
        core.sha1(obj)
    s.update(commit=actual["commit"], tree=actual["tree"], parents=actual["parents"])
    return s


def baseline(root, profile):
    """The pinned baseline checkout, or None for a single-source profile."""
    if profile["baseline"] is None:
        return None
    pinned = profile["baseline"]
    actual = commit(root / pinned["checkout"])
    require(actual["commit"] == pinned["commit"], "baseline checkout is not the pinned commit")
    return {"commit": actual["commit"], "tree": actual["tree"], "checkout": pinned["checkout"]}


def producer_attempt(env, profile):
    require(env.get("GITHUB_JOB") == profile["producer"], "wrong producing job")
    return core.positive(env.get("GITHUB_RUN_ATTEMPT"), "producer attempt", 9)


def binding(env, profile):
    require(env.get("GITHUB_JOB") == profile["consumer"] and env.get("PAIR_RESULT") == "success",
            "unsuccessful or wrong pair producer")
    lane = (env.get("PAIR_API"), env.get("PAIR_SHAPE"))
    require(lane in profile["lanes"], "wrong device lane")
    attempt = core.positive(env.get("PAIR_PRODUCER_ATTEMPT"), "producer attempt", 9)
    device = core.positive(env.get("GITHUB_RUN_ATTEMPT"), "device attempt", 9)
    require(int(attempt) <= int(device), "producer belongs to a future attempt")
    aid = core.positive(env.get("PAIR_ARTIFACT_ID"), "artifact ID")
    require(int(aid) <= 2**53 - 1, "artifact ID outside exact integer range")
    return {"run": core.positive(env.get("GITHUB_RUN_ID"), "workflow run"),
            "producer_attempt": attempt, "device_attempt": device,
            "api": lane[0], "shape": lane[1],
            "artifact_id": aid, "artifact_name": profile["artifact"] + attempt,
            "artifact_digest": core.digest(env.get("PAIR_ARTIFACT_DIGEST"), "archive digest"),
            "subject_sha256": core.digest(env.get("PAIR_SUBJECT_SHA256"), "subject digest")}


def service_binding(s, b, profile, artifact, workflow, jobs):
    return core.service_binding(
        s, b, artifact, workflow, jobs, workflow_path=profile["workflow"],
        workflow_name=profile["workflow_name"], producer=profile["producer"],
        upload_step=profile["upload_step"], event=s["event"])


def version_ok(code, name, is_test):
    """An app APK carries its version; the instrumentation APK carries none."""
    return ((is_test and code is None and name is None)
            or (isinstance(code, str) and re.fullmatch(r"[1-9][0-9]{0,9}", code) is not None
                and isinstance(name, str) and re.fullmatch(r"[!-~]{1,64}", name) is not None))


def is_test_apk(name):
    return name.endswith("-androidTest.apk")


def inspect_apk(path, role, root, analyzer, signer):
    """Actual manifest, signer, version and packaged members of one APK."""
    is_test = is_test_apk(path.name)
    raw = core.run([str(analyzer), "manifest", "print", str(path)], root)
    core.apk_manifest(raw, is_test)
    m = ET.fromstring(raw)
    code, name = m.get(core.A + "versionCode"), m.get(core.A + "versionName")
    require(version_ok(code, name, is_test), "missing/invalid APK version")
    return {"role": role, "sha256": core.file_hash(path), "size": path.stat().st_size,
            "certificate_sha256": core.signing_receipt(core.run(
                [str(signer), "verify", "--verbose", "--print-certs",
                 "--min-sdk-version", "19", str(path)], root)),
            "version_code": code, "version_name": name,
            "packaged": core.package_members(path, is_test)}


def inspect_set(folder, root, sdk, toolchain, profile):
    """Every APK with the Build Tools revision its own build actually selected."""
    result = {}
    for role in profile["roles"]:
        analyzer, signer = core.inspector_tools(sdk, toolchain[role])
        for name in profile["apks"][role]:
            result[name] = inspect_apk(folder / name, role, root, analyzer, signer)
    return result


def check_native(root, folder, profile):
    """Packaged IJK libraries for each app APK, primary dex for the instrumentation."""
    for role in profile["roles"]:
        for name in profile["apks"][role]:
            if is_test_apk(name):
                core.run([sys.executable, "-B",
                          str(root / "scripts/legacy-resources/hiwear_primary_dex.py"),
                          str(folder / name)], root)
            else:
                core.run([sys.executable, "-B", str(root / "scripts/ijk-api19/verify-ijk-package.py"),
                          str(folder / name), *sorted(core.ABIS)], root)


def app_apks(apks):
    return [name for name in apks if not is_test_apk(name)]


def distinct(s, base, apks):
    """The comparison must not be one build compared with itself."""
    apps = [apks[name]["sha256"] for name in app_apks(apks)]
    require(base is None or (base["commit"] != s["commit"] and base["tree"] != s["tree"]
                             and len(set(apps)) == len(apps)),
            "baseline and candidate are the same build")


def files_in_set(folder, profile):
    names = members(profile)
    require(folder.is_dir() and not folder.is_symlink()
            and {p.name for p in folder.iterdir()} == names
            and all((folder / n).is_file() and not (folder / n).is_symlink() for n in names),
            "missing/extra APK set members")


def verify_subject(folder, s, r, base, b, profile):
    files_in_set(folder, profile)
    raw = core.bounded_read(folder / "subject.json", core.MANIFEST_LIMIT)
    require(core.bytes_hash(raw) == b["subject_sha256"], "wrong producer subject SHA256")
    value = core.read_json(raw)
    core.exact_keys(value, {"schema", "mechanism", "profile", "source", "baseline", "recipe",
                            "producer_attempt", "toolchain", "signer", "apks"}, "subject")
    require(raw == core.canonical(value) and type(value["schema"]) is int and value["schema"] == 1
            and value["mechanism"] == MECHANISM and value["profile"] == profile["key"]
            and core.canonical(value["source"]) == core.canonical(s)
            and core.canonical(value["baseline"]) == core.canonical(base)
            and core.canonical(value["recipe"]) == core.canonical(r)
            and b["run"] == s["run"] and value["producer_attempt"] == b["producer_attempt"],
            "wrong subject source/baseline/recipe/attempt")
    core.exact_keys(value["toolchain"], profile["roles"], "toolchain roles")
    for tc in value["toolchain"].values():
        core.validate_toolchain(tc)
    core.exact_keys(value["signer"], {"certificate_sha256"}, "debug signer")
    certificate = core.digest(value["signer"]["certificate_sha256"])
    core.exact_keys(value["apks"], members(profile) - {"subject.json"}, "APK inventory")
    for name, rec in value["apks"].items():
        core.exact_keys(rec, {"role", "sha256", "size", "certificate_sha256", "version_code",
                              "version_name", "packaged"}, "APK member")
        role = name.split("-", 1)[0]
        require(isinstance(rec["role"], str) and rec["role"] == role and role in profile["apks"]
                and name in profile["apks"][role]
                and rec["certificate_sha256"] == certificate
                and type(rec["size"]) is int and rec["size"] == (folder / name).stat().st_size
                and core.file_hash(folder / name) == core.digest(rec["sha256"]),
                "wrong APK member role/bytes/signer")
        require(version_ok(rec["version_code"], rec["version_name"], is_test_apk(name)),
                "invalid recorded APK version")
        core.exact_keys(rec["packaged"], {"resources", "native", "dex"}, "packaged members")
        for cat in rec["packaged"].values():
            core.exact_keys(cat, {"count", "sha256"}, "packaged category")
            require(type(cat["count"]) is int and 0 <= cat["count"] <= 20000,
                    "invalid member count")
            core.digest(cat["sha256"])
    distinct(s, base, value["apks"])
    return value


def signer_file(root, env):
    return Path(env["RUNNER_TEMP"]) / SIGNER_STATE


def read_signer(root, env):
    path = signer_file(root, env)
    st = core.owned_debug_file(path)
    require(stat.S_IMODE(st.st_mode) == 0o600, "debug signer state not private")
    value = core.read_json(core.bounded_read(path, core.MANIFEST_LIMIT))
    core.exact_keys(value, {"certificate_sha256", "key_size", "key_mtime_ms"}, "debug signer state")
    require(core.digest(value["certificate_sha256"])
            and type(value["key_size"]) is int and value["key_size"] > 0
            and type(value["key_mtime_ms"]) is int and value["key_mtime_ms"] > 0,
            "invalid debug signer state")
    return value


def write_signer(root, env, value):
    raw = core.canonical(value)
    fd = os.open(signer_file(root, env), os.O_WRONLY | os.O_CREAT | os.O_EXCL, 0o600)
    with os.fdopen(fd, "wb") as out:
        out.write(raw)
    require(read_signer(root, env) == value, "debug signer state readback differs")


def selected_certificate(root, env, role, expected):
    """Read only the public certificate of the disposable key selected for `role`.

    `expected` is None before the first build of this producer (the key must
    then be created by that build), or the state observed after the previous
    build; the key must be the very same file before and after this build.
    """
    home = core.private_debug_home(root, env, HOME)
    keyfile, receipt = home / KEY, home / (role + "-debug-signer.json")
    st = core.owned_debug_file(receipt)
    require(stat.S_IMODE(st.st_mode) == 0o600, "debug selection receipt not private")
    selection = core.read_json(core.bounded_read(receipt, core.MANIFEST_LIMIT))
    core.exact_keys(selection, {"schema", "role", "build_type", "config", "alias", "store_file",
                                "key_absent_before_build", "key_size", "key_mtime_ms"},
                    "debug signing selection")
    require(type(selection["schema"]) is int and selection["schema"] == 1
            and selection["role"] == role
            and selection["build_type"] == selection["config"] == "debug"
            and isinstance(selection["alias"], str)
            and re.fullmatch(r"[A-Za-z]+", selection["alias"]) is not None
            and selection["alias"].lower() == "androiddebugkey"
            and selection["store_file"] == str(keyfile),
            "unexpected Gradle-selected debug signing configuration")
    absent = selection["key_absent_before_build"]
    if expected is None:
        require(absent is True and selection["key_size"] is None
                and selection["key_mtime_ms"] is None,
                "debug key must be created by the first build")
    else:
        require(absent is False and selection["key_size"] == expected["key_size"]
                and selection["key_mtime_ms"] == expected["key_mtime_ms"],
                "debug key changed before this build")
    before = core.owned_debug_file(keyfile)
    try:
        public = core.run(["keytool", "-exportcert", "-alias", "androiddebugkey", "-storepass",
                           "android", "-keystore", str(keyfile)], root)
    except Exception:
        raise PairError("selected disposable debug public certificate export failed") from None
    after = core.owned_debug_file(keyfile)
    value = {"certificate_sha256": core.bytes_hash(public), "key_size": after.st_size,
             "key_mtime_ms": after.st_mtime_ns // 1000000}
    require(core.private_debug_home(root, env, HOME) == home
            and (before.st_dev, before.st_ino, before.st_size, before.st_mtime_ns) ==
            (after.st_dev, after.st_ino, after.st_size, after.st_mtime_ns)
            and 0 < len(public) <= 65536,
            "selected debug certificate unavailable or source changed")
    if expected is not None:
        require(value["key_size"] == expected["key_size"]
                and value["key_mtime_ms"] == expected["key_mtime_ms"],
                "debug key changed during this build")
    return value


def do_signer(root, env, profile, role):
    """After one build: export the selected public certificate and bind the key file."""
    producer_attempt(env, profile)
    require(isinstance(role, str) and role in profile["roles"], "unknown APK set role")
    state = signer_file(root, env)
    if role == profile["roles"][0]:
        require(not os.path.lexists(state), "debug signer state already exists")
        value = selected_certificate(root, env, role, None)
        write_signer(root, env, value)
    else:
        expected = read_signer(root, env)
        require(selected_certificate(root, env, role, expected) == expected,
                "debug signer changed between builds")
    print("CI_PAIR_DEBUG_CERT role=%s source=selected_disposable_debug public=verified" % role,
          flush=True)


def do_build(root, env, profile, s, r, base, folder):
    attempt = producer_attempt(env, profile)
    require(not os.path.lexists(folder), "unexpected existing producer APK set")
    signer = read_signer(root, env)
    sdk = core.sdk_root()
    receipts = Path(env["CI_PAIR_TOOLCHAIN_DIR"])
    toolchain = {role: core.observed_toolchain(role_root(root, profile, role),
                                               receipts / (role + ".json"), sdk)
                 for role in profile["roles"]}
    folder.mkdir()
    for role in profile["roles"]:
        for name, relative in profile["apks"][role].items():
            src = role_root(root, profile, role) / relative
            core.file_hash(src)
            shutil.copyfile(src, folder / name)
    apks = inspect_set(folder, root, sdk, toolchain, profile)
    # Use the actual build-selected disposable debug source, never a guessed
    # home, alternate/release keystore, or private key extraction.
    require(all(a["certificate_sha256"] == signer["certificate_sha256"] for a in apks.values()),
            "APK signer differs from the selected disposable debug certificate")
    check_native(root, folder, profile)
    distinct(s, base, apks)
    data = {"schema": 1, "mechanism": MECHANISM, "profile": profile["key"], "source": s,
            "baseline": base, "recipe": r, "producer_attempt": attempt,
            "toolchain": toolchain,
            "signer": {"certificate_sha256": signer["certificate_sha256"]}, "apks": apks}
    raw = core.canonical(data)
    require(len(raw) <= core.MANIFEST_LIMIT and source(root, env, profile) == s
            and recipes(root, profile) == r and baseline(root, profile) == base,
            "producer source drift")
    (folder / "subject.json").write_bytes(raw)
    files_in_set(folder, profile)
    with open(env["GITHUB_OUTPUT"], "a") as out:
        out.write("producer_attempt=%s\nsubject_sha256=%s\n" % (attempt, core.bytes_hash(raw)))


def do_download(root, env, profile, s, r, base, folder):
    b = binding(env, profile)
    require(not os.path.lexists(folder), "unexpected existing consumer APK set")
    gh = core.GitHub(env.get("GH_TOKEN"))
    artifact = gh.json("/actions/artifacts/" + b["artifact_id"])
    workflow = gh.json("/actions/runs/" + s["run"])
    jobs = gh.json("/actions/runs/" + s["run"] + "/attempts/" + b["producer_attempt"]
                   + "/jobs?per_page=100")
    service = service_binding(s, b, profile, artifact, workflow, jobs)
    with tempfile.TemporaryDirectory(prefix="ci-pair-", dir=folder.parent) as tmp:
        archive = Path(tmp) / "archive.zip"
        gh.download(b["artifact_id"], archive, service["archive_size"], b["artifact_digest"])
        core.archive_members(archive, folder, service["archive_size"], b["artifact_digest"],
                             members(profile))
    verify_subject(folder, s, r, base, b, profile)
    with (folder.parent / (profile["evidence"] + "-service.json")).open("xb") as out:
        out.write(core.canonical(service))


def do_stage(root, env, profile, s, r, base, folder):
    b = binding(env, profile)
    data = verify_subject(folder, s, r, base, b, profile)
    service = core.read_json(core.bounded_read(folder.parent / (profile["evidence"] + "-service.json"),
                                               core.MANIFEST_LIMIT))
    core.exact_keys(service, set(b) | {"producer_job_id", "archive_size"}, "archive receipt")
    require(all(service[k] == v for k, v in b.items())
            and type(service["producer_job_id"]) is int and service["producer_job_id"] > 0
            and type(service["archive_size"]) is int
            and 0 < service["archive_size"] <= core.ARCHIVE_LIMIT,
            "missing/mismatched verified raw archive receipt")
    require(inspect_set(folder, root, core.sdk_root(), data["toolchain"], profile) == data["apks"],
            "actual APK package/member/signer mismatch")
    check_native(root, folder, profile)
    expected = []
    for name in sorted(profile["staging"]):
        target = root / profile["staging"][name]
        require(not os.path.lexists(target), "unexpected existing install APK")
        target.parent.mkdir(parents=True, exist_ok=True)
        with (folder / name).open("rb") as src, target.open("xb") as dst:
            shutil.copyfileobj(src, dst)
        sha = data["apks"][name]["sha256"]
        require(core.file_hash(target) == sha, "staged APK readback differs")
        expected.append("%s  %s\n" % (sha, profile["staging"][name]))
    require(source(root, env, profile) == s and recipes(root, profile) == r
            and baseline(root, profile) == base, "consumer source drift")
    with (folder.parent / (profile["evidence"] + "-apk-sha256.txt")).open("x") as out:
        out.writelines(expected)
    with (folder.parent / (profile["evidence"] + "-binding.json")).open("xb") as out:
        out.write(core.canonical({"subject": data, "archive": service}) + b"\n")
    print("CI_PAIR_VERIFIED profile=%s lane=%s/%s producer_attempt=%s archive=verified members=verified" %
          (profile["key"], b["api"], b["shape"], b["producer_attempt"]), flush=True)


def main():
    require(len(sys.argv) in (2, 3), "expected one APK set command")
    command, env = sys.argv[1], os.environ
    profile = select(env)
    s, r, base = source(ROOT, env, profile), recipes(ROOT, profile), baseline(ROOT, profile)
    if command == "preflight":
        producer_attempt(env, profile)
    elif command == "prepare-debug-home":
        producer_attempt(env, profile)
        core.prepare_debug_home(ROOT, env, HOME)
    elif command == "signer":
        require(len(sys.argv) == 3, "signer needs exactly one role")
        do_signer(ROOT, env, profile, sys.argv[2])
    elif command == "preflight-consumer":
        binding(env, profile)
    elif command in {"build", "download", "stage"}:
        folder = Path(env["RUNNER_TEMP"]) / PAIR_DIR
        {"build": do_build, "download": do_download, "stage": do_stage}[command](
            ROOT, env, profile, s, r, base, folder)
    else:
        raise PairError("unknown APK set command")


if __name__ == "__main__":
    try:
        main()
    except error.HTTPError as exc:
        # No storage redirect URL, raw service body, token, or subprocess log.
        code = exc.code
        if type(code) is int and 100 <= code <= 599:
            sys.exit("CI APK set verification failed: HTTP %d" % code)
        sys.exit("CI APK set verification failed: invalid HTTP response")
    except (error.URLError, OSError, subprocess.SubprocessError, zipfile.BadZipFile,
            KeyError, TypeError, UnicodeError, ET.ParseError):
        sys.exit("CI APK set verification failed: incomplete or invalid evidence")
    except PairError as exc:
        sys.exit("CI APK set verification failed: " + str(exc))
    except ValueError:
        # Parser exceptions may include untrusted contents.
        sys.exit("CI APK set verification failed: invalid or mismatched evidence")
    except Exception:
        # A transport/SDK/ZIP exception can carry a signed URL, request body
        # or other untrusted content, even outside the usual exception family.
        # Fail closed without its message or traceback.
        sys.exit("CI APK set verification failed: unavailable or invalid evidence")
