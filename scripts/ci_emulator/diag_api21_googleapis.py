#!/usr/bin/env python3
"""One-shot comparison of the frozen #318 Legacy API21 APK pair, never acceptance."""
import datetime
import hashlib
import io
import json
import os
from pathlib import Path
import re
import stat
import subprocess
import sys
from urllib.error import HTTPError, URLError
from urllib.parse import urlsplit
from urllib.request import HTTPRedirectHandler, Request, build_opener
import xml.etree.ElementTree as ET
import zipfile

REPO = "cyq114514/Re-BiliTerminal"
REPO_ID = 1367321164
BRANCH = "diag/api21-google-apis-r32-318-68884b84-props-v3"
REF = "refs/heads/" + BRANCH
SYNTH = "8f700136df18b1b0e9ba86fe063494b182a92978"
TREE = "5f2214d2b1a4b8f93cb4af3a17a25976ab3fbe34"
BASE = "488902a275db121a003b234205ff419ec3b3746a"
HEAD = "68884b8423fcedd034b05c7ce95d8994edec36ec"
RUN = 52767139008
ARTIFACT = 18247394670
SIZE = 18542393
ARCHIVE = "181ce0c47a1bfc00afc12c3e850058e512c23ba4400b25baa6509e0767bc90ad"
SUBJECT = "f31dfc39aaed2c935446c41305bd61c65cbc45325b292aa43078243625f03c64"
DEVICE_BLOB = "bd88a0a097eec7fbdd027ab4c7d51a7aafd12d5b"
PACKAGE = "system-images;android-21;google_apis;x86"
IMAGE_PATH = "system-images/android-21/google_apis/x86"
CATALOG = "https://dl.google.com/android/repository/sys-img/google_apis/sys-img2-1.xml"
CATALOG_ARCHIVE = "x86-21_r32.zip"
# Bytes of x86/source.properties from the official 319430034-byte x86-21_r32.zip.
# Whole archive SHA-256: 7093d592cc9c6f9fac5e435df031342dae3c9d9a0eb6843d573253ca47bdc866.
IMAGE_PROPERTIES_SIZE = 227
IMAGE_PROPERTIES_SHA256 = "c1861d497902bd0fbcc2cba9cfd13fe24451949f0db1ac9a1174b4ef6a95e151"
CATALOG_SIZE = 319430034
CATALOG_SHA1 = "c6c1d774cec79e6e71c2a24c96d0c45c043d752c"
API = "https://api.github.com/repos/" + REPO
APK_NAMES = ("app-debug.apk", "app-debug-androidTest.apk")
PAIR_NAMES = {"subject.json", *APK_NAMES}
FILES = {
    ".github/workflows/diag-api21-googleapis-r32-318.yml",
    "scripts/ci_emulator/diag_api21_googleapis.py",
    "scripts/ci_emulator/test_diag_api21_googleapis.py",
}
# Only these two complete lines may differ. All original device behavior,
# including the exact assertions, deadlines, cleanup and negative checks, remains.
OLD_IMAGE = b"  21) image=default; profile='Nexus One'; ram=1536 ;;\n"
NEW_IMAGE = b"  21) image=google_apis; profile='Nexus One'; ram=1536 ;;\n"
OLD_IDENTITY = b"python3 -B scripts/legacy-resources/evidence.py verify pair legacy-evidence/handoff.json\n"
NEW_IDENTITY = b'python3 -B "$DIAG_VERIFIER" verify-extracted "$DIAG_ROOT"\n'


def check(ok, message):
    if not ok:
        raise ValueError(message)


def sha(data):
    return hashlib.sha256(data).hexdigest()


def regular(path):
    return path.is_file() and not path.is_symlink()


def file_sha(path):
    check(regular(path) and path.stat().st_size > 0, "missing regular file")
    with path.open("rb") as fp:
        return hashlib.file_digest(fp, "sha256").hexdigest()


def canonical(data):
    return json.dumps(data, sort_keys=True).encode("utf-8")


def write_json(path, data):
    with path.open("x", encoding="utf-8") as fp:
        fp.write(json.dumps(data, sort_keys=True, indent=2) + "\n")


def git(folder, *args):
    return subprocess.check_output(["git", "-C", str(folder), *args],
                                   text=True, stderr=subprocess.DEVNULL).strip()


def object_identity(folder, commit):
    raw = git(folder, "cat-file", "-p", commit).split("\n\n", 1)[0].splitlines()
    trees = [x[5:] for x in raw if x.startswith("tree ")]
    parents = [x[7:] for x in raw if x.startswith("parent ")]
    check(len(trees) == 1, "invalid commit tree")
    return trees[0], parents


def trigger(env, event):
    check(all(env.get(k) == v for k, v in {
        "GITHUB_ACTIONS": "true", "RUNNER_ENVIRONMENT": "github-hosted",
        "GITHUB_REPOSITORY": REPO, "GITHUB_EVENT_NAME": "push",
        "GITHUB_REF": REF, "GITHUB_RUN_ATTEMPT": "1",
    }.items()), "not the one-shot diagnostic trigger")
    head = env.get("GITHUB_SHA", "")
    check(re.fullmatch("[0-9a-f]{40}", head)
          and re.fullmatch("[1-9][0-9]{0,19}", env.get("GITHUB_RUN_ID", "")),
          "missing diagnostic identity")
    repo = event.get("repository", {})
    check(repo.get("full_name") == REPO and repo.get("id") == REPO_ID
          and event.get("ref") == REF
          and event.get("created") is True and event.get("forced") is False
          and event.get("deleted") is False and event.get("before") == "0"*40
          and event.get("after") == head, "not the initial diagnostic branch creation")
    return head


def exact_source(folder):
    check(git(folder, "rev-parse", "HEAD") == SYNTH
          and object_identity(folder, SYNTH) == (TREE, [BASE, HEAD])
          and not git(folder, "status", "--porcelain", "--untracked-files=no"),
          "original production/test source changed")


def exact_checkout(folder, head):
    check(git(folder, "rev-parse", "HEAD") == head
          and object_identity(folder, head)[1] == [SYNTH]
          and object_identity(folder, SYNTH) == (TREE, [BASE, HEAD])
          and not git(folder, "status", "--porcelain", "--untracked-files=no"),
          "diagnostic checkout not based on the frozen source")
    changes = git(folder, "diff-tree", "--no-commit-id", "--name-status", "-r", SYNTH, head)
    check(set(changes.splitlines()) == {"A\t" + name for name in FILES}
          and len(changes.splitlines()) == len(FILES), "unexpected diagnostic source changes")


def check_metadata(meta, run):
    expected = {
        "id": ARTIFACT, "name": "legacy-resources-pair-1", "size_in_bytes": SIZE,
        "expired": False, "digest": "sha256:" + ARCHIVE,
        "url": f"{API}/actions/artifacts/{ARTIFACT}",
        "archive_download_url": f"{API}/actions/artifacts/{ARTIFACT}/zip",
        "workflow_run": {"id": RUN, "repository_id": REPO_ID, "head_repository_id": REPO_ID,
                         "head_branch": "feat/image-picker-source", "head_sha": HEAD},
    }
    check(all(meta.get(k) == v for k, v in expected.items())
          and meta["expired"] is False, "original producer artifact metadata mismatch")
    expires = datetime.datetime.fromisoformat(meta["expires_at"].replace("Z", "+00:00"))
    check(expires > datetime.datetime.now(datetime.timezone.utc), "original pair expired")
    check(all(run.get(k) == v for k, v in {
        "id": RUN, "run_attempt": 1, "event": "pull_request", "head_sha": HEAD,
        "head_branch": "feat/image-picker-source", "status": "completed", "conclusion": "failure",
        "path": ".github/workflows/legacy-resource-compat.yml",
    }.items()) and type(run.get("run_attempt")) is int and run.get("repository", {}).get("id") == REPO_ID
          and run.get("head_repository", {}).get("id") == REPO_ID,
          "original failed workflow identity mismatch")


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def fetch(url, limit, token=None, redirect=False):
    headers = {"User-Agent": "rebili-api21-diagnostic"}
    if token is not None:
        check(url in {f"{API}/actions/artifacts/{ARTIFACT}", f"{API}/actions/runs/{RUN}",
                      f"{API}/actions/artifacts/{ARTIFACT}/zip"}, "refusing unpinned token destination")
        headers.update({"Authorization": "Bearer " + token, "Accept": "application/vnd.github+json",
                        "X-GitHub-Api-Version": "2022-11-28"})
    opener = build_opener(NoRedirect)
    try:
        with opener.open(Request(url, headers=headers), timeout=45) as response:
            check(response.status == 200 and not redirect, "unexpected response")
            data = response.read(limit + 1)
            check(0 < len(data) <= limit, "response outside bound")
            return data
    except HTTPError as error:
        if not redirect or error.code != 302 or token is None:
            raise ValueError(f"authorized fetch rejected (HTTP {error.code})") from None
        target = error.headers.get("Location", "")
        error.close()
        u = urlsplit(target)
        check(u.scheme == "https" and not u.username and not u.password
              and not u.fragment and u.port is None
              and bool(u.hostname and u.hostname.endswith(
                  (".blob.core.windows.net", ".actions.githubusercontent.com", ".githubusercontent.com"))),
              "unexpected signed archive destination")
        # Signed storage URL is never logged, and never receives the GitHub token.
        return fetch(target, limit)
    except (URLError, TimeoutError):
        raise ValueError("bounded authorized fetch failed") from None


def expected_subject(folder):
    return {"repo": REPO, "run": str(RUN), "attempt": "1", "pr": 318,
            "merge": SYNTH, "tree": TREE, "base": BASE, "head": HEAD,
            "apks": {name: file_sha(folder/name) for name in APK_NAMES}}


def verify_pair(folder, subject_sha=SUBJECT):
    check(folder.is_dir() and not folder.is_symlink()
          and {p.name for p in folder.iterdir()} == PAIR_NAMES
          and all(regular(folder/name) for name in PAIR_NAMES), "not the exact three regular pair files")
    record = folder/"subject.json"
    check(0 < record.stat().st_size <= 4096, "invalid subject size")
    data = expected_subject(folder)
    raw = record.read_bytes()
    check(sha(raw) == subject_sha and raw == canonical(data), "original subject/APK hashes mismatch")
    return data


def unpack_pair(data, folder, archive_sha=ARCHIVE, archive_size=SIZE, subject_sha=SUBJECT):
    check(len(data) == archive_size and sha(data) == archive_sha, "original archive digest/size mismatch")
    with zipfile.ZipFile(io.BytesIO(data)) as archive:
        entries = archive.infolist()
        check(len(entries) == 3 and {i.filename for i in entries} == PAIR_NAMES,
              "unexpected or duplicate archive members")
        for entry in entries:
            mode = stat.S_IFMT(entry.external_attr >> 16)
            check(not entry.is_dir() and mode in (0, stat.S_IFREG)
                  and not (entry.flag_bits & 1) and not (entry.external_attr & 0x10)
                  and 0 < entry.file_size <= (4096 if entry.filename == "subject.json" else 64*1024*1024),
                  "archive member not bounded regular file")
        folder.mkdir()
        for entry in entries:
            with archive.open(entry) as src, (folder/entry.filename).open("xb") as dst:
                data = src.read(entry.file_size + 1)
                check(len(data) == entry.file_size, "unexpected expanded member size")
                dst.write(data)
    return verify_pair(folder, subject_sha)


def git_blob(raw):
    return hashlib.sha1(b"blob " + str(len(raw)).encode() + b"\0" + raw).hexdigest()


def derivative(raw, expected_blob=DEVICE_BLOB):
    check(git_blob(raw) == expected_blob, "original device runner blob mismatch")
    check(raw.count(OLD_IMAGE) == raw.count(OLD_IDENTITY) == 1
          and NEW_IMAGE not in raw and NEW_IDENTITY not in raw, "device runner anchors not unique")
    new = raw.replace(OLD_IMAGE, NEW_IMAGE).replace(OLD_IDENTITY, NEW_IDENTITY)
    check(new.count(NEW_IMAGE) == new.count(NEW_IDENTITY) == 1
          and new.replace(NEW_IMAGE, OLD_IMAGE).replace(NEW_IDENTITY, OLD_IDENTITY) == raw,
          "device derivative is not exactly two substitutions")
    return new


def local_tag(element):
    return element.tag.split("}")[-1]


def children(element, name):
    return [node for node in element if local_tag(node) == name]


def child(element, name):
    found = children(element, name)
    check(len(found) == 1, "missing or ambiguous XML element " + name)
    return found[0]


def content(element, name):
    return child(element, name).text


def catalog_identity(raw):
    root = ET.fromstring(raw)
    found = [e for e in root.iter() if local_tag(e) == "remotePackage" and e.get("path") == PACKAGE]
    check(len(found) == 1, "official API21 Google image absent or ambiguous")
    package = found[0]
    check(content(child(package, "revision"), "major") == "32", "official image revision changed")
    details = child(package, "type-details")
    check(content(details, "api-level") == "21" and content(details, "abi") == "x86"
          and content(child(details, "tag"), "id") == "google_apis", "official image identity mismatch")
    archives = children(child(package, "archives"), "archive")
    matches = [child(a, "complete") for a in archives
               if content(child(a, "complete"), "url") == CATALOG_ARCHIVE]
    check(len(matches) == 1 and content(matches[0], "size") == str(CATALOG_SIZE)
          and content(matches[0], "checksum") == CATALOG_SHA1, "official image archive pin mismatch")
    return {"package": PACKAGE, "revision": 32, "archive": CATALOG_ARCHIVE,
            "archive_sha1_from_official_catalog": CATALOG_SHA1, "archive_bytes": CATALOG_SIZE,
            "catalog_sha256": sha(raw)}


def properties(path):
    check(regular(path), "missing properties file")
    result = {}
    for line in path.read_text(encoding="utf-8").splitlines():
        line = line.strip()
        if not line or line.startswith(("#", "!")):
            continue
        key, sep, value = line.partition("=")
        key = key.strip()
        check(sep and key and key not in result, "ambiguous properties file")
        result[key] = value.strip()
    return result


class ImageProofFailure(ValueError):
    """Only these fixed categories may appear in a diagnostic failure message."""
    CODES = frozenset({"SOURCE_PROPERTIES", "PACKAGE_XML", "SYSTEM_IMAGE", "EMULATOR_PROPERTIES"})

    def __init__(self, code):
        super().__init__(code if code in self.CODES else "UNKNOWN")


def installed_image(sdk):
    folder = sdk/IMAGE_PATH
    phase = "SOURCE_PROPERTIES"
    try:
        # r32 records the vendor in Addon.VendorId, not SystemImage.VendorId.
        # Match exact archived bytes before interpreting vendor and other fields;
        # do not silently accept missing keys, aliases or rewritten metadata.
        source = folder/"source.properties"
        check(regular(source) and source.stat().st_size == IMAGE_PROPERTIES_SIZE,
              "wrong official properties file")
        digest = file_sha(source)
        check(digest == IMAGE_PROPERTIES_SHA256, "official properties digest mismatch")
        props = properties(source)
        check(all(props.get(k) == v for k, v in {
            "Pkg.Revision": "32", "AndroidVersion.ApiLevel": "21", "SystemImage.Abi": "x86",
            "SystemImage.TagId": "google_apis", "Addon.VendorId": "google",
        }.items()), "installed system image package metadata mismatch")
        phase = "PACKAGE_XML"
        xml = folder/"package.xml"
        check(regular(xml), "installed package XML missing")
        local = [e for e in ET.parse(xml).getroot().iter() if local_tag(e) == "localPackage"]
        check(len(local) == 1 and local[0].get("path") == PACKAGE
              and content(child(local[0], "revision"), "major") == "32", "installed package XML mismatch")
        details = child(local[0], "type-details")
        check(content(details, "api-level") == "21" and content(details, "abi") == "x86"
              and content(child(details, "tag"), "id") == "google_apis",
              "installed package XML ABI/API/tag mismatch")
        xml_digest = file_sha(xml)
        phase = "SYSTEM_IMAGE"
        system_digest = file_sha(folder/"system.img")
        phase = "EMULATOR_PROPERTIES"
        emulator_digest = file_sha(sdk/"emulator/source.properties")
        return {"package": PACKAGE, "revision": 32, "source_properties_sha256": digest,
                "package_xml_sha256": xml_digest, "system_img_sha256": system_digest,
                "emulator_source_properties_sha256": emulator_digest}
    except (OSError, ValueError, KeyError, TypeError, ET.ParseError):
        # Never interpolate an input value, path, URL, authorization string or exception.
        raise ImageProofFailure(phase) from None


def avd_identity(path):
    config = properties(path)
    check(config.get("image.sysdir.1", "").rstrip("/") == IMAGE_PATH
          and config.get("tag.id") == "google_apis" and config.get("abi.type") == "x86"
          and config.get("hw.cpu.arch", "x86") == "x86", "actual AVD image path/tag/ABI mismatch")
    return {"image": IMAGE_PATH, "tag": "google_apis", "abi": "x86"}


def preflight_identity(data, env):
    expected = {"schema": 1, "preflight_only": True, "device_checks": "NOT_RUN",
                "merge_authorized": False, "serial": "emulator-5554",
                "preflight_attempt": "1", "preflight": "READY_FOR_FENCE", "phase": "complete",
                "category": "NONE", "rc": 0, "expected_api": "21", "observed_api": "21",
                "expected_abi": "x86", "observed_abi": "x86",
                "sha": env.get("GITHUB_SHA"), "run": env.get("GITHUB_RUN_ID"), "run_attempt": "1"}
    check(all(data.get(k) == v for k, v in expected.items())
          and type(data.get("schema")) is int and type(data.get("rc")) is int
          and data.get("merge_authorized") is False and data.get("preflight_only") is True,
          "actual root/API/ABI preflight not proven")
    check(data.get("retries") == [], "transport retry makes image comparison invalid")
    # READY_FOR_FENCE in the frozen preflight is reached only after uid=0,
    # before/after API+ABI, clean package inventory and exact guest checks.
    return {"api": "21", "abi": "x86", "root_uid0_via_original_preflight": True, "transport_retries": 0}


def finish_status(rc, before, after, avd, preflight, isolation, env):
    check(before == after, "installed image changed during original runner")
    preflight_result = preflight_identity(preflight, env)
    check(isolation == "Verified clean offline emulator (emulator-5554); loopback fixture port: 0\n",
          "original dual-stack isolation gate not proven")
    check(avd == {"image": IMAGE_PATH, "tag": "google_apis", "abi": "x86"},
          "actual AVD image not proven")
    check(rc == 0, "original suite failed; diagnosis remains red")
    return {"status": "PASS_DIAGNOSTIC_ONLY", "merge_authorized": False,
            "aosp_r5_original_gate": "FAIL_UNCHANGED", "observed": preflight_result,
            "installed_image": after, "avd": avd}


def prepare(root):
    env = os.environ
    # Only the fixed REST requests below receive this short-lived read token;
    # never pass it implicitly to Git, APK verification or SDK subprocesses.
    token = env.pop("GITHUB_TOKEN", None)
    check(token, "scoped read-only artifact token missing")
    folder = Path.cwd()
    head = trigger(env, json.loads(Path(env["GITHUB_EVENT_PATH"]).read_text()))
    exact_checkout(folder, head)
    root.mkdir()
    (root/"diagnostic").mkdir()
    source = root/"source"
    subprocess.run(["git", "-C", str(folder), "worktree", "add", "--detach", str(source), SYNTH],
                   check=True, stdout=subprocess.DEVNULL)
    exact_source(source)
    meta = json.loads(fetch(f"{API}/actions/artifacts/{ARTIFACT}", 1024*1024, token))
    run = json.loads(fetch(f"{API}/actions/runs/{RUN}", 2*1024*1024, token))
    check_metadata(meta, run)
    pair = fetch(f"{API}/actions/artifacts/{ARTIFACT}/zip", SIZE, token, redirect=True)
    data = unpack_pair(pair, source/"pair")
    # Actual APK native entry set and pinned native source inputs are checked;
    # no claim about physical OEM hardware or an app process's selected ABI.
    subprocess.run(["python3", "-B", "scripts/ijk-api19/verify-ijk-package.py",
                    "pair/app-debug.apk", "armeabi-v7a", "x86"], cwd=source, check=True)
    runner = derivative((source/"scripts/legacy-resources/device.sh").read_bytes())
    (root/"device-diag.sh").write_bytes(runner)
    subprocess.run(["bash", "-n", str(root/"device-diag.sh")], check=True)
    del token
    catalog = catalog_identity(fetch(CATALOG, 20*1024*1024))
    write_json(root/"diagnostic/producer.json", {
        "merge_authorized": False, "original_run": RUN, "original_artifact": ARTIFACT,
        "archive_sha256": ARCHIVE, "subject_sha256": SUBJECT, "source": data,
        "diagnostic_head": head, "original_device_blob": DEVICE_BLOB,
        "derivative_sha256": sha(runner), "official_catalog": catalog,
    })


def verify_extracted(root):
    source = root/"source"
    check(Path.cwd().resolve() == source.resolve(), "not in frozen source worktree")
    exact_source(source)
    data = verify_pair(source/"pair")
    check((root/"device-diag.sh").read_bytes() == derivative(
        (source/"scripts/legacy-resources/device.sh").read_bytes()), "derived runner changed")
    write_json(source/"legacy-evidence/diagnostic-handoff.json", {
        "merge_authorized": False, "original_run": RUN, "artifact_id": ARTIFACT,
        "archive_sha256": ARCHIVE, "subject_sha256": SUBJECT, "source": data,
    })


def finish(root, rc):
    evidence = root/"diagnostic"
    source = root/"source"
    stage = "original-source-and-pair"
    observed_phase = "UNKNOWN"
    try:
        phase_file = evidence/"phase"
        if regular(phase_file) and phase_file.stat().st_size <= 64:
            recorded = phase_file.read_text().strip()
            if recorded in {"pair-identity", "host-setup", "sdk-image", "avd-setup", "boot",
                            "isolation", "guest-setup", "apk-install", "device-exercise"}:
                observed_phase = recorded
        exact_source(source)
        verify_pair(source/"pair")
        check((root/"device-diag.sh").read_bytes() == derivative(
            (source/"scripts/legacy-resources/device.sh").read_bytes()), "derived runner changed")
        stage = "installed-image-identity"
        before = json.loads((evidence/"image-before.json").read_text())
        after = installed_image(Path(os.environ["ANDROID_HOME"]))
        write_json(evidence/"image-after.json", after)
        stage = "avd-identity"
        avd = avd_identity(Path(os.environ["RUNNER_TEMP"])/"legacy-resource-avd/legacy-resources.avd/config.ini")
        stage = "preflight-receipt"
        paths = list((evidence/"preflight").glob("*.json"))
        check(len(paths) == 1 and paths[0].name == "emulator-preflight-emulator-5554-attempt1.json",
              "missing or multiple preflight receipts")
        preflight = json.loads(paths[0].read_text())
        if preflight.get("retries") != []:
            stage = "transport-retry-or-invalid-receipt"
        preflight_identity(preflight, os.environ)
        stage = "offline-fence"
        isolation = (source/"legacy-evidence/isolation.txt").read_text()
        stage = "original-suite-or-final-proof"
        result = finish_status(rc, before, after, avd, preflight, isolation, os.environ)
    except (OSError, ValueError, KeyError, TypeError, subprocess.SubprocessError, ET.ParseError):
        # Fixed reasons only from validation; never emit third-party URLs or credentials.
        write_json(evidence/"result.json", {"status": "FAIL_OR_INVALID_DIAGNOSTIC", "merge_authorized": False,
                   "aosp_r5_original_gate": "FAIL_UNCHANGED", "original_exit_code": rc,
                   "failure_stage": stage, "original_phase": observed_phase,
                   "device_checks": ("NOT_RUN" if observed_phase in {
                       "pair-identity", "host-setup", "sdk-image", "avd-setup", "boot", "isolation",
                       "guest-setup", "apk-install"} else "NOT_PROVEN_COMPLETE")})
        print("::error::diagnostic proof incomplete or original test failed; stage=" + stage)
        raise ValueError("diagnostic proof incomplete or original test failed") from None
    write_json(evidence/"result.json", result)
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
        summary.write("\n## Alternate image diagnostic only\n"
                      "Frozen #318 original APK pair; API21 Google APIs x86 r32. "
                      "The original AOSP x86 r5 required gate remains FAILED; no merge authority. "
                      "All original offline Legacy checks ran successfully on this alternate image. "
                      "Google system-service/boot differences (including possible system network activity before "
                      "the fence) are not isolated from ART differences. No test APK is installed before the "
                      "original dual-stack fence; no account credentials, real login or business-network tests. "
                      "No physical watch, signed Release or live service coverage.\n")


def main():
    command = sys.argv[1]
    root = Path(sys.argv[2]).absolute()
    check(root == Path(os.environ["RUNNER_TEMP"])/"diag-api21-googleapis-r32",
          "unexpected diagnostic root")
    if command == "prepare" and len(sys.argv) == 3:
        prepare(root)
    elif command == "verify-extracted" and len(sys.argv) == 3:
        verify_extracted(root)
    elif command == "image-before" and len(sys.argv) == 3:
        write_json(root/"diagnostic/image-before.json", installed_image(Path(os.environ["ANDROID_HOME"])))
    elif command == "finish" and len(sys.argv) == 4:
        finish(root, int(sys.argv[3]))
    else:
        raise ValueError("unknown diagnostic command")


if __name__ == "__main__":
    try:
        main()
    except ImageProofFailure as error:
        sys.exit("diagnostic image verification failed: " + str(error) + "; no merge authority")
    except (OSError, ValueError, KeyError, IndexError, TypeError, subprocess.SubprocessError,
            ET.ParseError, zipfile.BadZipFile):
        # No raw exception/output could include a signed URL or token.
        sys.exit("diagnostic validation failed; no merge authority")
