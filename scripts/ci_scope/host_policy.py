"""Check the two explicitly host-only workflows; heavy workflows retain their cache rules."""
import re
import sys
from pathlib import Path

import yaml  # Used by the existing CI validator on GitHub's Linux runner.

ACTIONS = re.compile(r"actions/(checkout|setup-python|upload-artifact)@[0-9a-f]{40}\Z")
ANDROID = re.compile(r"\b(gradle\w*|sdkmanager|avdmanager|emulator|adb|ci-prepare-sdk)\b", re.I)


def check(path):
    # BaseLoader preserves the Actions key 'on'. Inspect effective YAML, not comments.
    with Path(path).open(encoding="utf-8") as fp:
        spec = yaml.load(fp, Loader=yaml.BaseLoader)
    if spec.get("permissions") != {"contents": "read"} or set(spec["on"]) != {"pull_request"}:
        raise ValueError("expected read-only pull_request workflow")
    if spec["on"]["pull_request"].get("branches") != ["main"] or not spec.get("jobs"):
        raise ValueError("expected pull_request to main and nonempty jobs")
    for job in spec["jobs"].values():
        if job.get("runs-on") != "ubuntu-latest" or not 1 <= int(job["timeout-minutes"]) <= 10:
            raise ValueError("host job requires bounded Ubuntu runner")
        if {"uses", "permissions", "container", "services", "environment"} & job.keys():
            raise ValueError("host job must not override privileges or execution environment")
        for step in job["steps"]:
            ref = step.get("uses")
            if ref and not ACTIONS.fullmatch(ref):
                raise ValueError("unsupported host action or not pinned")
            opts = step.get("with", {})
            if ref and ref.startswith("actions/checkout@") and opts.get("persist-credentials") != "false":
                raise ValueError("checkout credentials must not be persisted")
            if ref and ref.startswith("actions/upload-artifact@") and not 1 <= int(opts.get("retention-days", 0)) <= 7:
                raise ValueError("host artifacts must expire in 1..7 days")
            if ANDROID.search(step.get("run", "")):
                raise ValueError("Android tooling not allowed in a host-only job")
    if re.search(r"\bsecrets\b|\bgithub\s*[.\[]\s*['\"]?token\b", str(spec), re.I):
        raise ValueError("host-only workflow must not reference secrets or tokens")


if __name__ == "__main__":
    check(sys.argv[1])
