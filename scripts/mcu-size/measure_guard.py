"""Validate the precise PR subject; check unsigned, comparable APK payloads. Stdlib only."""
import hashlib
import json
import os
import re
import subprocess
import sys
import zipfile
from pathlib import Path

TOOL = Path(__file__).resolve().parent
REPO = "cyq114514/Re-BiliTerminal"


def require(ok, why):
    if not ok:
        raise ValueError(why)


def out(*args):
    return subprocess.check_output(args, text=True).strip()


def pins():
    ids = [os.environ["EXPECT_" + x] for x in ("BASE", "HEAD", "MERGE")]
    require(all(re.fullmatch(r"[a-f0-9]{40}", x) for x in ids), "set three reviewed, complete SHAs after #211")
    return ids


def remote():
    base, head, merge = pins()
    def api(path):
        return json.loads(out("gh", "api", "repos/" + REPO + "/" + path))
    prior = api("pulls/211")
    pr = api("pulls/222")
    require(os.environ["GITHUB_REPOSITORY"] == REPO, "repository mismatch")
    require(prior["merged"] and prior["base"]["ref"] == "main", "#211 not landed")
    require(api("compare/" + prior["merge_commit_sha"] + "..." + base)["status"] in ("identical", "ahead"),
            "#211 landing not in baseline")
    require(pr["state"] == "open" and pr["base"]["ref"] == "main" and pr["head"]["repo"]["full_name"] == REPO,
            "PR #222 must be open, same repo and retargeted to main")
    require(api("git/ref/heads/main")["object"]["sha"] == base and pr["base"]["sha"] == base and
            pr["head"]["sha"] == head and pr["merge_commit_sha"] == merge, "stale PR or main")
    print("Pinned current #222", base, head, merge)


def local():
    base, head, merge = pins()
    def git(*args):
        return out("git", "-C", "source", *args)
    require(git("rev-parse", "HEAD") == merge and git("show", "-s", "--format=%P", merge).split() == [base, head],
            "checkout not the exact ordered merge candidate")
    reviewed = json.loads((TOOL / "reviewed-blobs.json").read_text())
    changed = set(git("diff", "--no-renames", "--name-only", base, merge).splitlines())
    require(len(reviewed) == 22 and changed == set(reviewed), "A/B source diff is no longer the reviewed change")
    for name, pair in reviewed.items():
        for ref, expected in zip((base, merge), pair):
            row = git("ls-tree", ref, "--", name)
            expected_row = f"100644 blob {expected}\t{name}" if expected else ""
            require(row == expected_row, "updated source or file mode: " + name)
    subject = dict(base=base, head=head, merge=merge, tree=git("rev-parse", merge + "^{tree}"),
                   base_tree=git("rev-parse", base + "^{tree}"), run=os.environ["GITHUB_RUN_ID"],
                   attempt=os.environ["GITHUB_RUN_ATTEMPT"], run_job=os.environ["GITHUB_JOB"],
                   harness=os.environ["GITHUB_SHA"], image=os.environ.get("ImageVersion"), scope=REPO)
    Path("metrics/subject.json").write_text(json.dumps(subject, indent=2) + "\n")


def apk_aux(path):
    with zipfile.ZipFile(path) as z, open(path, "rb") as src:
        require(z.testzip() is None, "corrupt APK ZIP")
        require(len(set(z.namelist())) == len(z.infolist()) and "AndroidManifest.xml" in z.namelist(), "invalid APK")
        require(not any(re.fullmatch(r"META-INF/(?:[^/]+\.(?:SF|RSA|DSA|EC)|SIG-[^/]+)", n, re.I)
                        for n in z.namelist()), "JAR signer entries in APK")
        require(z.start_dir >= 24, "missing ZIP directory")
        src.seek(z.start_dir - 16)
        require(src.read(16) != b"APK Sig Block 42", "APK signing block present")
        return {n: hashlib.sha256(z.read(n)).hexdigest() for n in z.namelist()
                if n.startswith("lib/") and n.endswith(".so")}


def compare(baseapk, mergeapk):
    from measure_mcu_apks import compare as delta, metrics
    a, b = apk_aux(baseapk), apk_aux(mergeapk)
    require(a and a == b, "native code differs: cannot isolate MCU change")
    a, b = metrics(baseapk), metrics(mergeapk)
    require(a["license_bytes"] == 0, "baseline already contains this MCU license")
    result = delta(a, b)
    result["scope"] += " One same-run A/B sample, not an install, boot, RAM, CPU or device-latency test."
    Path("metrics/size.json").write_text(json.dumps(result, indent=2) + "\n")


if __name__ == "__main__":
    mode, *args = sys.argv[1:]
    {"remote": remote, "local": local, "compare": compare}[mode](*args)
