"""One same-run, read-only APK pair for the three Short-video device lanes.

The archive is downloaded by its exact immutable ID, checked against the
producer's SHA-256 and GitHub metadata *before* opening it, then the candidate,
recipe, actual member bytes, debug signer and instrumentation are checked again.
Nothing here attests a device test result, changes a fixture, or caches APKs.
Other same-run transfers (scripts/ci_pair/) reuse the shared checks through
keyword arguments that default to the Short-video names.
"""
import datetime
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import stat
import subprocess
import sys
import tempfile
import time
from urllib import error, parse, request
import xml.etree.ElementTree as ET
import zipfile

ROOT = Path(__file__).resolve().parents[2]
REPO = "cyq114514/Re-BiliTerminal"
REPO_ID = 1367321164
WORKFLOW = ".github/workflows/short-video-legacy.yml"
WORKFLOW_NAME = "KitKat short-video playback"
PRODUCER = "pair"
UPLOAD_STEP = "Upload immutable short-video APK pair"
APP = "com.RobinNotBad.BiliClient.re.test"
RUNNER = "com.RobinNotBad.BiliClient.ui.KitkatWatchUiDeviceTest"
ABIS = {"armeabi-v7a", "x86"}
APKS = {
    "app-debug.apk": "app/build/outputs/apk/debug/app-debug.apk",
    "app-debug-androidTest.apk": "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk",
}
MEMBERS = set(APKS) | {"subject.json"}
ARCHIVE_LIMIT = 128 * 1024 * 1024
MANIFEST_LIMIT = 256 * 1024
ENTRY_LIMIT = 96 * 1024 * 1024
APK_UNPACKED_LIMIT = 512 * 1024 * 1024
API_LIMIT = 2 * 1024 * 1024
A = "{http://schemas.android.com/apk/res/android}"
RECIPE = {
    "variant": "debug-kitkat-watch-ui",
    "tasks": [":app:assembleDebug", ":app:assembleDebugAndroidTest"],
    "properties": ["kitkatWatchUiTest"],
    "observer": "scripts/short-video-ci/record-toolchain.gradle",
    "jdk": "temurin-17",
    "package": APP,
    "test_package": APP + ".test",
    "runner": RUNNER,
    "abis": sorted(ABIS),
    "signer": "ephemeral-android-debug-certificate",
    "debug_home": "fresh-producer-runner-temp-android-user-home",
    "fixture": "per-device-after-pair-verification",
}
RECIPE_PATHS = (
    WORKFLOW, "scripts/short-video-ci/pair.py",
    "scripts/short-video-ci/record-toolchain.gradle", "scripts/short-video-ci/test_pair.py",
    "scripts/ci-prepare-sdk.sh", "gradlew", "gradle/wrapper/gradle-wrapper.jar",
    "gradle/wrapper/gradle-wrapper.properties", "gradle.properties", "settings.gradle",
    "build.gradle", "app/build.gradle", "app/src/androidTest/hiwear-main-dex.pro",
    "scripts/legacy-resources/hiwear_primary_dex.py", "scripts/ijk-api19/verify-ijk-package.py",
    "scripts/ijk-api19/prebuilt/armeabi-v7a/SHA256SUMS", "scripts/ijk-api19/prebuilt/x86/SHA256SUMS",
)

class PairError(ValueError):
    """Fixed, non-secret validation category."""

def require(ok, message):
    if not ok:
        raise PairError(message)

def exact_keys(obj, keys, label):
    require(isinstance(obj, dict) and set(obj) == set(keys), "invalid " + label + " schema")

def positive(value, label, digits=20):
    require(isinstance(value, str) and re.fullmatch(r"[1-9][0-9]{0,%d}" % (digits - 1), value),
            "missing/invalid " + label)
    return value

def digest(value, label="SHA256"):
    require(isinstance(value, str) and re.fullmatch(r"[0-9a-f]{64}", value), "invalid " + label)
    return value

def sha1(value):
    require(isinstance(value, str) and re.fullmatch(r"[0-9a-f]{40}", value), "invalid Git object")
    return value

def bytes_hash(raw):
    return hashlib.sha256(raw).hexdigest()

def file_hash(path, limit=ENTRY_LIMIT):
    path = Path(path)
    require(path.is_file() and not path.is_symlink() and 0 < path.stat().st_size <= limit,
            "missing/empty/oversize file")
    with path.open("rb") as stream:
        h = hashlib.sha256()
        for data in iter(lambda: stream.read(1024 * 1024), b""):
            h.update(data)
        return h.hexdigest()

def canonical(value):
    return json.dumps(value, sort_keys=True, separators=(",", ":"), ensure_ascii=True).encode("ascii")

def no_duplicates(pairs):
    value = {}
    for k, v in pairs:
        require(k not in value, "duplicate JSON field")
        value[k] = v
    return value

def read_json(raw, limit=MANIFEST_LIMIT):
    require(0 < len(raw) <= limit, "JSON size")
    return json.loads(raw, object_pairs_hook=no_duplicates,
                      parse_constant=lambda _: (_ for _ in ()).throw(ValueError("invalid JSON constant")))

def bounded_read(path, limit):
    require(path.is_file() and not path.is_symlink() and 0 < path.stat().st_size <= limit, "invalid receipt file")
    return path.read_bytes()

def run(args, root=ROOT, timeout=90):
    # In particular, do not hand the Actions artifact token to subprocesses.
    env = dict(os.environ)
    env.pop("GH_TOKEN", None)
    result = subprocess.run(args, cwd=root, env=env, stdout=subprocess.PIPE,
                            stderr=subprocess.PIPE, timeout=timeout, check=False)
    require(result.returncode == 0 and len(result.stdout) <= API_LIMIT, "local inspection failed")
    return result.stdout

def source_identity(env, event, actual):
    require(env.get("GITHUB_ACTIONS") == "true" and env.get("GITHUB_EVENT_NAME") == "pull_request",
            "not a pull_request Actions run")
    require(env.get("GITHUB_REPOSITORY") == REPO and env.get("GITHUB_REPOSITORY_ID") == str(REPO_ID),
            "wrong base repository")
    pr = event["pull_request"]
    number = event["number"]
    require(type(number) is int and number > 0 and pr["number"] == number
            and env.get("GITHUB_REF") == "refs/pull/%d/merge" % number, "wrong PR merge ref")
    for repo in (event["repository"], pr["base"]["repo"]):
        require(repo["full_name"] == REPO and type(repo["id"]) is int and repo["id"] == REPO_ID,
                "event/base repository mismatch")
    head_id = pr["head"]["repo"]["id"]
    require(type(head_id) is int and head_id > 0 and pr["base"]["ref"] == "main",
            "wrong PR base or head repository")
    require(len(actual) == 3, "invalid checkout record")
    merge, tree, parents = actual
    parents = parents.split()
    ordered = [pr[k]["sha"] for k in ("base", "head")]
    require(env.get("GITHUB_SHA") == merge and parents == ordered,
            "checkout is not the exact ordered PR merge")
    for obj in (merge, tree, *parents):
        sha1(obj)
    return {"repo": REPO, "repo_id": REPO_ID, "head_repo_id": head_id, "pr": number,
            "run": positive(env.get("GITHUB_RUN_ID"), "workflow run"),
            "merge": merge, "tree": tree, "base": parents[0], "head": parents[1],
            "parents": parents}

def identity(root, env):
    require(not os.path.lexists(root / "local.properties"), "local.properties prohibited")
    require(run(["git", "status", "--porcelain", "--untracked-files=no"], root) == b"",
            "checkout has tracked modifications")
    event = read_json(bounded_read(Path(env["GITHUB_EVENT_PATH"]), API_LIMIT), API_LIMIT)
    # checkout@v4 is depth=1. Pretty %P obeys Git's shallow graft and may
    # hide both parents; inspect the immutable commit object's actual headers.
    sha = run(["git", "rev-parse", "HEAD"], root).decode("ascii").strip()
    raw = run(["git", "cat-file", "commit", "HEAD"], root).split(b"\n\n", 1)[0].splitlines()
    trees = [line[5:].decode("ascii") for line in raw if line.startswith(b"tree ")]
    parents = [line[7:].decode("ascii") for line in raw if line.startswith(b"parent ")]
    require(len(trees) == 1, "invalid raw commit tree header")
    return source_identity(env, event, [sha, trees[0], " ".join(parents)])

def recipe(root):
    return {**RECIPE, "inputs": {name: file_hash(root / name) for name in RECIPE_PATHS}}

def producer_attempt(env):
    require(env.get("GITHUB_JOB") == PRODUCER, "wrong producing job")
    return positive(env.get("GITHUB_RUN_ATTEMPT"), "producer attempt", 9)

def binding(env):
    require(env.get("GITHUB_JOB") == "first-frame" and env.get("PAIR_RESULT") == "success",
            "unsuccessful or wrong pair producer")
    api = env.get("TEST_API")
    require(api in {"19", "21", "28"} and env.get("CI_EXPECTED_API") == api, "wrong device lane")
    attempt = positive(env.get("PAIR_PRODUCER_ATTEMPT"), "producer attempt", 9)
    device = positive(env.get("GITHUB_RUN_ATTEMPT"), "device attempt", 9)
    require(int(attempt) <= int(device), "producer belongs to a future attempt")
    aid = positive(env.get("PAIR_ARTIFACT_ID"), "artifact ID")
    require(int(aid) <= 2**53 - 1, "artifact ID outside exact integer range")
    return {"run": positive(env.get("GITHUB_RUN_ID"), "workflow run"),
            "producer_attempt": attempt, "device_attempt": device, "api": api,
            "artifact_id": aid, "artifact_name": "short-video-pair-" + attempt,
            "artifact_digest": digest(env.get("PAIR_ARTIFACT_DIGEST"), "archive digest"),
            "subject_sha256": digest(env.get("PAIR_SUBJECT_SHA256"), "subject digest")}

def timestamp(value):
    require(isinstance(value, str) and re.fullmatch(r"\d{4}-\d\d-\d\dT\d\d:\d\d:\d\dZ", value),
            "invalid service timestamp")
    return datetime.datetime.strptime(value, "%Y-%m-%dT%H:%M:%SZ")

def service_binding(s, b, artifact, workflow, jobs, workflow_path=WORKFLOW,
                    workflow_name=WORKFLOW_NAME, producer=PRODUCER,
                    upload_step=UPLOAD_STEP, event="pull_request"):
    """Independently match the exact GitHub run, producer attempt/job and artifact."""
    rid, aid, attempt = int(s["run"]), int(b["artifact_id"]), int(b["producer_attempt"])
    require(b["run"] == s["run"]
            and workflow["id"] == rid and workflow["path"] == workflow_path
            and workflow["name"] == workflow_name and workflow["event"] == event
            and workflow["run_attempt"] == int(b["device_attempt"])
            and workflow["head_sha"] == s["head"]
            and workflow["repository"]["id"] == s["repo_id"]
            and workflow["head_repository"]["id"] == s["head_repo_id"],
            "wrong service workflow/run/checkout")
    entries = jobs["jobs"]
    require(type(jobs["total_count"]) is int and jobs["total_count"] == len(entries) <= 100,
            "incomplete producer attempt job list")
    producers = [j for j in entries if j["name"] == producer]
    require(len(producers) == 1, "missing or ambiguous producer job")
    j = producers[0]
    require(j["run_id"] == rid and j["run_attempt"] == attempt
            and j["workflow_name"] == workflow_name and j["head_sha"] == s["head"]
            and j["status"] == "completed" and j["conclusion"] == "success"
            and type(j["id"]) is int and j["id"] > 0, "wrong or unsuccessful producer job")
    upload = [step for step in j["steps"] if step["name"] == upload_step]
    require(len(upload) == 1 and upload[0]["status"] == "completed" and upload[0]["conclusion"] == "success",
            "missing or unsuccessful producer upload")
    size = artifact["size_in_bytes"]
    wr = artifact["workflow_run"]
    require(type(artifact["id"]) is int and artifact["id"] == aid
            and artifact["name"] == b["artifact_name"] and artifact["expired"] is False
            and type(size) is int and 0 < size <= ARCHIVE_LIMIT
            and artifact["digest"] == "sha256:" + b["artifact_digest"]
            and wr["id"] == rid and wr["repository_id"] == s["repo_id"]
            and wr["head_repository_id"] == s["head_repo_id"] and wr["head_sha"] == s["head"],
            "wrong/expired/missing artifact metadata or digest")
    require(timestamp(j["started_at"]) <= timestamp(upload[0]["started_at"])
            <= timestamp(artifact["created_at"]) <= timestamp(upload[0]["completed_at"])
            <= timestamp(j["completed_at"]), "artifact not created by exact producer upload")
    return {"producer_job_id": j["id"], "archive_size": size, **b}

class NoRedirect(request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None

def api_headers(token):
    require(isinstance(token, str) and re.fullmatch(r"[!-~]{1,1024}", token),
            "missing Actions read token")
    return {"Authorization": "Bearer " + token, "User-Agent": "ReBili-short-pair",
            "Accept": "application/vnd.github+json", "X-GitHub-Api-Version": "2022-11-28"}

def storage_url(location):
    # urlsplit silently discards some controls, and HTTPConnection can include
    # the raw signed path/query in InvalidURL. Reject non-visible ASCII before
    # parsing. A signed storage URL is already percent-encoded.
    require(isinstance(location, str) and re.fullmatch(r"[!-~]+", location)
            and "#" not in location and "\\" not in location,
            "invalid artifact storage redirect")
    u = parse.urlsplit(location)
    host = u.hostname or ""
    require(u.scheme == "https" and u.username is None and u.password is None and not u.fragment
            and u.port in (None, 443) and bool(u.path)
            and re.fullmatch(r"(?:[a-z0-9-]+[.])+(?:blob[.]core[.]windows[.]net|actions[.]githubusercontent[.]com)", host),
            "unapproved artifact storage redirect")
    return location

class GitHub:
    def __init__(self, token):
        self.headers = api_headers(token)
        self.opener = request.build_opener(request.ProxyHandler({}), NoRedirect())
        self.base = "https://api.github.com/repos/" + REPO

    def json(self, suffix):
        with self.opener.open(request.Request(self.base + suffix, headers=self.headers), timeout=25) as response:
            require(response.status == 200, "artifact metadata unavailable")
            body = bytearray()
            deadline = time.monotonic() + 60
            while True:
                require(time.monotonic() < deadline, "artifact metadata deadline")
                chunk = response.read1(64 * 1024)
                if not chunk:
                    break
                body.extend(chunk)
                require(len(body) <= API_LIMIT, "artifact metadata too large")
            return read_json(bytes(body), API_LIMIT)

    def download(self, aid, target, expected_size, expected_digest):
        # The API redirects to a short-lived signed URL. Never forward the
        # Actions token (or API headers) to the storage host, never print its URL.
        try:
            with self.opener.open(request.Request(
                    self.base + "/actions/artifacts/" + aid + "/zip", headers=self.headers), timeout=25):
                raise ValueError("missing artifact redirect")
        except error.HTTPError as exc:
            try:
                require(exc.code == 302, "artifact download unavailable")
                location = storage_url(exc.headers.get("Location"))
            finally:
                exc.close()
        h, count, deadline = hashlib.sha256(), 0, time.monotonic() + 180
        with self.opener.open(request.Request(location, headers={"User-Agent": "ReBili-short-pair"}),
                              timeout=25) as response, target.open("xb") as out:
            require(response.status == 200, "archive storage response")
            while True:
                require(time.monotonic() < deadline, "archive download deadline")
                chunk = response.read1(1024 * 1024)
                if not chunk:
                    break
                count += len(chunk)
                require(count <= expected_size <= ARCHIVE_LIMIT, "archive size exceeds service receipt")
                h.update(chunk)
                out.write(chunk)
        require(count == expected_size and h.hexdigest() == expected_digest, "archive size/digest mismatch")

def archive_members(archive, folder, expected_size, expected_digest, members=None):
    members = MEMBERS if members is None else members
    require(archive.stat().st_size == expected_size
            and file_hash(archive, ARCHIVE_LIMIT) == expected_digest, "unverified raw archive")
    with zipfile.ZipFile(archive) as z:
        entries = z.infolist()
        require(len(entries) == len(members) and {entry.filename for entry in entries} == members,
                "missing/duplicate/unexpected archive members")
        for entry in entries:
            # ZIP files created by upload-artifact may not supply Unix mode.
            kind = stat.S_IFMT(entry.external_attr >> 16)
            limit = MANIFEST_LIMIT if entry.filename == "subject.json" else ENTRY_LIMIT
            require(entry.orig_filename == entry.filename
                    and kind in (0, stat.S_IFREG) and not entry.is_dir()
                    and not (entry.external_attr & 0x10)
                    and not (entry.flag_bits & 1) and 0 < entry.file_size <= limit,
                    "invalid archive member")
        require(not os.path.lexists(folder), "unexpected existing extracted pair")
        folder.mkdir()
        for entry in entries:
            with z.open(entry) as source, (folder / entry.filename).open("xb") as out:
                shutil.copyfileobj(source, out, 1024 * 1024)
            require((folder / entry.filename).stat().st_size == entry.file_size, "incomplete member extraction")

def sdk_root():
    path = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    require(path is not None and Path(path).is_dir(), "missing Android SDK")
    return Path(path).resolve()

def sdk_package(sdk, kind, version):
    props = (sdk / kind / version / "source.properties").read_text()
    revisions = re.findall(r"(?m)^Pkg[.]Revision\s*=\s*([0-9]+(?:[.][0-9]+){0,3})\s*$", props)
    require(len(revisions) == 1, "unknown toolchain package revision")
    if kind != "platforms":
        require(revisions[0] == version, "wrong Android SDK package revision")
    return {"revision": revisions[0], "properties_sha256": file_hash(sdk / kind / version / "source.properties")}

def observed_toolchain(root, receipt, sdk):
    tc = read_json(bounded_read(receipt, MANIFEST_LIMIT))
    exact_keys(tc, {"agp", "gradle", "java_vendor", "java_version", "java_runtime",
                    "compile_sdk", "build_tools"}, "Gradle toolchain")
    require(isinstance(tc["build_tools"], str) and re.fullmatch(r"[0-9]+[.][0-9]+[.][0-9]+", tc["build_tools"]),
            "invalid selected build-tools version")
    # Gradle's actual selected CMake cache, not only SDKs installed on the image.
    ndks, cmakes, seen = set(), set(), set()
    for cache in (root / "app/.cxx").glob("Debug/*/*/CMakeCache.txt"):
        abi = cache.parent.name
        require(abi in ABIS and abi not in seen, "unknown/duplicate native build ABI")
        seen.add(abi)
        data = bounded_read(cache, API_LIMIT).decode("utf-8")
        ndk_paths = set(re.findall(r"(?m)^(?:CMAKE_ANDROID_NDK|ANDROID_NDK):[^=\r\n]+=([^\r\n]+)$", data))
        commands = re.findall(r"(?m)^CMAKE_COMMAND:[^=\r\n]+=([^\r\n]+)$", data)
        require(ndk_paths and len(commands) == 1, "missing actual native compiler selection")
        for path in ndk_paths:
            relative = Path(path).resolve().relative_to(sdk / "ndk")
            require(len(relative.parts) == 1, "unexpected NDK path")
            ndks.add(relative.name)
        relative = Path(commands[0]).resolve().relative_to(sdk / "cmake")
        require(len(relative.parts) == 3 and relative.parts[1:] == ("bin", "cmake"), "unexpected CMake path")
        cmakes.add(relative.parts[0])
    require(seen == ABIS and len(ndks) == len(cmakes) == 1, "missing or divergent native build selections")
    ndk, cmake = next(iter(ndks)), next(iter(cmakes))
    tc["packages"] = {
        "platform": sdk_package(sdk, "platforms", "android-33"),
        "build_tools": sdk_package(sdk, "build-tools", tc["build_tools"]),
        "ndk": sdk_package(sdk, "ndk", ndk), "cmake": sdk_package(sdk, "cmake", cmake),
    }
    validate_toolchain(tc)
    return tc

def validate_toolchain(tc):
    exact_keys(tc, {"agp", "gradle", "java_vendor", "java_version", "java_runtime",
                    "compile_sdk", "build_tools", "packages"}, "toolchain")
    require(tc["agp"] == "8.10.0" and tc["gradle"] == "8.14.3"
            and tc["compile_sdk"] == 33 and tc["java_vendor"] == "Eclipse Adoptium"
            and re.fullmatch(r"17(?:[.][0-9]+){1,3}", tc["java_version"])
            and re.fullmatch(r"17(?:[.][0-9]+){1,3}[+][0-9]+(?:[-.][a-zA-Z0-9]+)*", tc["java_runtime"])
            and re.fullmatch(r"[0-9]+[.][0-9]+[.][0-9]+", tc["build_tools"]),
            "unexpected actual Gradle/SDK/JDK recipe")
    packages = tc["packages"]
    exact_keys(packages, {"platform", "build_tools", "ndk", "cmake"}, "SDK packages")
    for k, v in packages.items():
        exact_keys(v, {"revision", "properties_sha256"}, "SDK package")
        require(isinstance(v["revision"], str) and re.fullmatch(r"[0-9]+(?:[.][0-9]+){0,3}", v["revision"]),
                "invalid SDK package revision")
        digest(v["properties_sha256"])
    require(packages["build_tools"]["revision"] == tc["build_tools"]
            and packages["ndk"]["revision"] == "27.0.12077973"
            and packages["cmake"]["revision"] == "3.22.1", "unexpected selected native/toolchain version")

def inspector_tools(sdk, tc):
    # Consumers don't compile. Use the already-installed Build Tools revision
    # that the producer actually selected, not a possibly different latest tool.
    validate_toolchain(tc)
    analyzer = sdk / "cmdline-tools/latest/bin/apkanalyzer"
    require(analyzer.is_file() and os.access(analyzer, os.X_OK), "missing APK manifest inspector")
    revision = tc["build_tools"]
    require(sdk_package(sdk, "build-tools", revision) == tc["packages"]["build_tools"],
            "consumer Build Tools does not match producer selection")
    path = sdk / "build-tools" / revision / "apksigner"
    require(path.is_file() and os.access(path, os.X_OK), "missing APK signature inspector")
    return analyzer, path

def apk_manifest(raw, is_test):
    require(len(raw) <= API_LIMIT and b"<!DOCTYPE" not in raw and b"<!ENTITY" not in raw, "invalid APK manifest")
    m = ET.fromstring(raw)
    require(m.tag == "manifest" and m.get("package") == APP + (".test" if is_test else ""),
            "wrong APK package/variant")
    sdk = m.findall("uses-sdk")
    require(len(sdk) == 1 and sdk[0].get(A + "minSdkVersion") == "19", "wrong APK minimum SDK")
    app = m.findall("application")
    require(len(app) == 1, "missing APK application")
    if not is_test:
        require(app[0].get(A + "debuggable") == "true" and sdk[0].get(A + "targetSdkVersion") == "26",
                "not the independent Debug app")
    instrumentation = m.findall("instrumentation")
    if is_test:
        require(len(instrumentation) == 1 and instrumentation[0].get(A + "name") == RUNNER
                and instrumentation[0].get(A + "targetPackage") == APP,
                "wrong instrumentation variant/target")
    else:
        require(not instrumentation, "unexpected app instrumentation")

def signing_receipt(raw):
    data = raw.decode("utf-8")
    certs = re.findall(r"(?m)^Signer #[0-9]+ certificate SHA-256 digest: ([0-9a-f]{64})$", data)
    require(len(certs) == 1
            and re.findall(r"(?m)^Number of signers: (\d+)$", data) == ["1"]
            and re.findall(r"(?m)^Verified using v1 scheme \(JAR signing\): (true|false)$", data) == ["true"],
            "APK signer is ambiguous or lacks KitKat v1 signature")
    return certs[0]

def package_members(path, is_test):
    """Actual packaged generated resources/manifest, dex and native entries."""
    info = {"resources": {}, "native": {}, "dex": {}}
    with zipfile.ZipFile(path) as apk:
        entries = apk.infolist()
        require(0 < len(entries) <= 20000 and len({e.filename for e in entries}) == len(entries)
                and sum(e.file_size for e in entries) <= APK_UNPACKED_LIMIT,
                "invalid APK ZIP inventory")
        for e in entries:
            name = e.filename
            require(e.orig_filename == name and not name.startswith("/") and "\\" not in name
                    and ".." not in name.split("/")
                    and stat.S_IFMT(e.external_attr >> 16) in (0, stat.S_IFREG, stat.S_IFDIR)
                    and not (e.flag_bits & 1), "unsafe APK member")
            group = ("resources" if name in {"AndroidManifest.xml", "resources.arsc"}
                     or name.startswith(("res/", "assets/")) else
                     "native" if re.fullmatch(r"lib/[^/]+/[^/]+[.]so", name) else
                     "dex" if re.fullmatch(r"classes(?:[2-9]|[1-9][0-9]+)?[.]dex", name) else None)
            if group and not e.is_dir():
                require(0 <= e.file_size <= ENTRY_LIMIT, "oversize APK member")
                with apk.open(e) as stream:
                    h = hashlib.sha256()
                    for chunk in iter(lambda: stream.read(1024 * 1024), b""):
                        h.update(chunk)
                info[group][name] = [e.file_size, h.hexdigest()]
    require("AndroidManifest.xml" in info["resources"] and "classes.dex" in info["dex"],
            "missing packaged manifest or primary DEX")
    if not is_test:
        require("resources.arsc" in info["resources"]
                and {p.split("/")[1] for p in info["native"]} == ABIS, "wrong APK resources or native ABI")
        required = {"lib/%s/libijk%s.so" % (abi, lib) for abi in ABIS for lib in ("ffmpeg", "sdl", "player")}
        require(required <= set(info["native"]), "missing packaged IJK library")
    return {k: {"count": len(v), "sha256": bytes_hash(canonical(v))} for k, v in info.items()}

def inspect_apks(folder, root, sdk, tc):
    analyzer, signer = inspector_tools(sdk, tc)
    result = {}
    for name in APKS:
        path = folder / name
        is_test = name.endswith("-androidTest.apk")
        sha = file_hash(path)
        apk_manifest(run([str(analyzer), "manifest", "print", str(path)], root), is_test)
        cert = signing_receipt(run([str(signer), "verify", "--verbose", "--print-certs",
                                    "--min-sdk-version", "19", str(path)], root))
        result[name] = {"sha256": sha, "size": path.stat().st_size,
                        "certificate_sha256": cert, "packaged": package_members(path, is_test)}
    require(len({v["certificate_sha256"] for v in result.values()}) == 1, "app/test debug signer mismatch")
    run([sys.executable, "-B", str(root / "scripts/ijk-api19/verify-ijk-package.py"),
         str(folder / "app-debug.apk"), *sorted(ABIS)], root)
    run([sys.executable, "-B", str(root / "scripts/legacy-resources/hiwear_primary_dex.py"),
         str(folder / "app-debug-androidTest.apk")], root)
    return result

def files_in_pair(folder):
    require(folder.is_dir() and not folder.is_symlink()
            and {p.name for p in folder.iterdir()} == MEMBERS
            and all((folder / n).is_file() and not (folder / n).is_symlink() for n in MEMBERS),
            "missing/extra pair members")

def verify_subject(folder, s, r, b):
    files_in_pair(folder)
    raw = bounded_read(folder / "subject.json", MANIFEST_LIMIT)
    require(bytes_hash(raw) == b["subject_sha256"], "wrong producer subject SHA256")
    value = read_json(raw)
    exact_keys(value, {"schema", "source", "recipe", "producer_attempt", "toolchain", "apks"},
               "subject")
    require(raw == canonical(value) and type(value["schema"]) is int and value["schema"] == 1
            and canonical(value["source"]) == canonical(s) and canonical(value["recipe"]) == canonical(r)
            and b["run"] == s["run"]
            and value["producer_attempt"] == b["producer_attempt"], "wrong subject candidate/recipe/attempt")
    validate_toolchain(value["toolchain"])
    exact_keys(value["apks"], APKS, "APK inventory")
    for name, rec in value["apks"].items():
        exact_keys(rec, {"sha256", "size", "certificate_sha256", "packaged"}, "APK member")
        require(type(rec["size"]) is int and rec["size"] == (folder / name).stat().st_size
                and file_hash(folder / name) == digest(rec["sha256"]), "wrong APK member bytes")
        digest(rec["certificate_sha256"])
        exact_keys(rec["packaged"], {"resources", "native", "dex"}, "packaged members")
        for cat in rec["packaged"].values():
            exact_keys(cat, {"count", "sha256"}, "packaged category")
            require(type(cat["count"]) is int and 0 <= cat["count"] <= 20000, "invalid member count")
            digest(cat["sha256"])
    return value

def debug_home_path(root, env, home_name="short-video-debug-home"):
    temp = Path(env["RUNNER_TEMP"])
    require(temp.is_absolute() and temp.is_dir() and not temp.is_symlink()
            and temp.resolve() == temp and temp.stat().st_uid == os.getuid(),
            "unexpected producer temp directory")
    checkout = root.resolve()
    require(temp != checkout and checkout not in temp.parents, "debug home inside repository")
    home = temp / home_name
    require(env.get("ANDROID_USER_HOME") == str(home), "wrong disposable Android preferences location")
    return home

def private_debug_home(root, env, home_name="short-video-debug-home"):
    home = debug_home_path(root, env, home_name)
    require(home.is_dir() and not home.is_symlink() and home.resolve() == home, "missing disposable debug home")
    st = home.lstat()
    require(stat.S_ISDIR(st.st_mode) and st.st_uid == os.getuid()
            and stat.S_IMODE(st.st_mode) == 0o700, "debug home not private and owned")
    return home

def prepare_debug_home(root, env, home_name="short-video-debug-home"):
    home = debug_home_path(root, env, home_name)
    require(not os.path.lexists(home), "disposable debug home already exists")
    home.mkdir(mode=0o700)
    require(private_debug_home(root, env, home_name) == home and not any(home.iterdir()),
            "disposable debug home not newly empty")

def owned_debug_file(path):
    require(path.is_file() and not path.is_symlink() and path.resolve() == path,
            "missing or unsafe selected debug file")
    st = path.lstat()
    require(stat.S_ISREG(st.st_mode) and st.st_uid == os.getuid() and st.st_nlink == 1
            and not (stat.S_IMODE(st.st_mode) & 0o022) and st.st_size > 0,
            "selected debug file not owned regular")
    return st

def selected_debug_certificate(root, env):
    """Read only the selected, freshly created disposable key's public cert."""
    home = private_debug_home(root, env)
    keyfile, receipt = home / "debug.keystore", home / "selected-debug-signer.json"
    receipt_stat = owned_debug_file(receipt)
    require(stat.S_IMODE(receipt_stat.st_mode) == 0o600, "debug selection receipt not private")
    selection = read_json(bounded_read(receipt, MANIFEST_LIMIT))
    exact_keys(selection, {"schema", "build_type", "config", "alias", "store_file", "key_absent_before_build"},
               "debug signing selection")
    require(type(selection["schema"]) is int and selection["schema"] == 1
            and selection["build_type"] == selection["config"] == "debug"
            and isinstance(selection["alias"], str) and re.fullmatch(r"[A-Za-z]+", selection["alias"])
            and selection["alias"].lower() == "androiddebugkey"
            and selection["store_file"] == str(keyfile) and selection["key_absent_before_build"] is True,
            "unexpected Gradle-selected debug signing configuration")
    before = owned_debug_file(keyfile)
    try:
        public = run(["keytool", "-exportcert", "-alias", "androiddebugkey", "-storepass", "android",
                      "-keystore", str(keyfile)], root)
    except Exception:
        raise PairError("selected disposable debug public certificate export failed") from None
    after = owned_debug_file(keyfile)
    require(private_debug_home(root, env) == home
            and (before.st_dev, before.st_ino, before.st_size, before.st_mtime_ns)
                == (after.st_dev, after.st_ino, after.st_size, after.st_mtime_ns)
            and 0 < len(public) <= 65536, "selected debug certificate unavailable or source changed")
    return bytes_hash(public)

def verify_selected_debug_signer(root, env, apks):
    exact_keys(apks, APKS, "APK signer inventory")
    expected = selected_debug_certificate(root, env)
    require(all(apks[n]["certificate_sha256"] == expected for n in APKS),
            "APK signer differs from selected disposable debug certificate")
    print("SHORT_PAIR_DEBUG_CERT source=selected_disposable_debug public=verified", flush=True)

def do_build(root, env, s, r, folder):
    attempt = producer_attempt(env)
    require(not os.path.lexists(folder), "unexpected existing producer pair")
    folder.mkdir()
    for name, relative in APKS.items():
        src = root / relative
        file_hash(src)
        shutil.copyfile(src, folder / name)
    sdk = sdk_root()
    tc = observed_toolchain(root, Path(env["SHORT_PAIR_TOOLCHAIN"]), sdk)
    apks = inspect_apks(folder, root, sdk, tc)
    # Use the actual build-selected disposable debug source, never a guessed
    # home, alternate/release keystore, or private key extraction.
    verify_selected_debug_signer(root, env, apks)
    data = {"schema": 1, "source": s, "recipe": r, "producer_attempt": attempt,
            "toolchain": tc, "apks": apks}
    raw = canonical(data)
    require(len(raw) <= MANIFEST_LIMIT and identity(root, env) == s and recipe(root) == r,
            "producer source drift")
    (folder / "subject.json").write_bytes(raw)
    files_in_pair(folder)
    with open(env["GITHUB_OUTPUT"], "a") as out:
        out.write("producer_attempt=%s\nsubject_sha256=%s\n" % (attempt, bytes_hash(raw)))

def do_download(root, env, s, r, folder):
    b = binding(env)
    require(not os.path.lexists(folder), "unexpected existing consumer pair")
    gh = GitHub(env.get("GH_TOKEN"))
    artifact = gh.json("/actions/artifacts/" + b["artifact_id"])
    workflow = gh.json("/actions/runs/" + s["run"])
    jobs = gh.json("/actions/runs/" + s["run"] + "/attempts/" + b["producer_attempt"] + "/jobs?per_page=100")
    service = service_binding(s, b, artifact, workflow, jobs)
    with tempfile.TemporaryDirectory(prefix="short-pair-", dir=folder.parent) as tmp:
        archive = Path(tmp) / "archive.zip"
        gh.download(b["artifact_id"], archive, service["archive_size"], b["artifact_digest"])
        archive_members(archive, folder, service["archive_size"], b["artifact_digest"])
    verify_subject(folder, s, r, b)
    service_file = folder.parent / "short-video-pair-service.json"
    with service_file.open("xb") as out:
        out.write(canonical(service))

def do_stage(root, env, s, r, folder):
    b = binding(env)
    data = verify_subject(folder, s, r, b)
    service = read_json(bounded_read(folder.parent / "short-video-pair-service.json", MANIFEST_LIMIT))
    exact_keys(service, set(b) | {"producer_job_id", "archive_size"}, "archive receipt")
    require(all(service[k] == v for k, v in b.items())
            and type(service["producer_job_id"]) is int and service["producer_job_id"] > 0
            and type(service["archive_size"]) is int and 0 < service["archive_size"] <= ARCHIVE_LIMIT,
            "missing/mismatched verified raw archive receipt")
    require(inspect_apks(folder, root, sdk_root(), data["toolchain"]) == data["apks"], "actual APK package/member/signer mismatch")
    expected_hashes = []
    for name, relative in APKS.items():
        target = root / relative
        require(not os.path.lexists(target), "unexpected existing install APK")
        target.parent.mkdir(parents=True, exist_ok=True)
        with (folder / name).open("rb") as src, target.open("xb") as dst:
            shutil.copyfileobj(src, dst)
        sha = data["apks"][name]["sha256"]
        require(file_hash(target) == sha, "staged APK readback differs")
        expected_hashes.append("%s  %s\n" % (sha, relative))
    require(identity(root, env) == s and recipe(root) == r, "consumer source drift")
    with (folder.parent / "short-result-pair-apk-sha256.txt").open("x") as out:
        out.writelines(expected_hashes)
    with (folder.parent / "short-result-pair-binding.json").open("xb") as out:
        out.write(canonical({"subject": data, "archive": service}) + b"\n")
    print("SHORT_PAIR_VERIFIED api=%s producer_attempt=%s archive=verified members=verified" %
          (b["api"], b["producer_attempt"]), flush=True)

def main():
    require(len(sys.argv) == 2, "expected pair command")
    command, env = sys.argv[1], os.environ
    s, r = identity(ROOT, env), recipe(ROOT)
    if command == "preflight":
        producer_attempt(env)
    elif command == "prepare-debug-home":
        producer_attempt(env)
        prepare_debug_home(ROOT, env)
    elif command == "preflight-consumer":
        binding(env)
    elif command in {"build", "download", "stage"}:
        folder = Path(env["RUNNER_TEMP"]) / "short-video-pair"
        {"build": do_build, "download": do_download, "stage": do_stage}[command](ROOT, env, s, r, folder)
    else:
        raise ValueError("unknown pair command")

if __name__ == "__main__":
    try:
        main()
    except error.HTTPError as exc:
        # No storage redirect URL, raw service body, token, or subprocess log.
        code = exc.code
        if type(code) is int and 100 <= code <= 599:
            sys.exit("Short-video APK pair verification failed: HTTP %d" % code)
        sys.exit("Short-video APK pair verification failed: invalid HTTP response")
    except (error.URLError, OSError, subprocess.SubprocessError, zipfile.BadZipFile,
            KeyError, TypeError, UnicodeError, ET.ParseError):
        sys.exit("Short-video APK pair verification failed: incomplete or invalid evidence")
    except PairError as exc:
        sys.exit("Short-video APK pair verification failed: " + str(exc))
    except ValueError:
        # Parser exceptions may include untrusted contents.
        sys.exit("Short-video APK pair verification failed: invalid or mismatched evidence")
    except Exception:
        # A transport/SDK/ZIP exception can carry a signed URL, request body
        # or other untrusted content, even outside the usual exception family.
        # Fail closed without its message or traceback.
        sys.exit("Short-video APK pair verification failed: unavailable or invalid evidence")
