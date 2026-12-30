"""Dedicated branch-creation experiment. Never a PR/Standard acceptance identity."""
import json
import os
from pathlib import Path
import re
import subprocess

REPO = "cyq114514/Re-BiliTerminal"
BRANCH = "diag/hiwear-round-20261230-ad9135cd"
REF = "refs/heads/" + BRANCH
FILE = ".github/workflows/hiwear-round-once.yml"
TITLE = "HiWear round diagnostic (not merge evidence)"
WF = REPO + "/" + FILE + "@" + REF
BASE = "ad9135cdc268ef9076a02f9c1d3dba865d05713c"
PROBE = "276df45123d3b69b40bc2702866c9b747319ff65"
PROBE_TREE = "ceaf17f6813117262343ca48fe154cdd9628ce15"
CLEANUP = "fac26b30eb794bc467cb45459e531ac70ec98ddd"
CLEANUP_TREE = "fc489b59748f82cce46f09c95d61fa6198e55bfa"
IDENTITY_FILES = sorted(("scripts/ui/contracts/standard.py", "scripts/ui/contracts/hiwear_round_diagnostic.py",
                         "scripts/ui/hiwear_fixture_ime_host.py", "scripts/ui/test_hiwear_round_diagnostic.py"))
DEVICE = {"UI_DEVICE_ID":"round-watch", "UI_API":"30", "UI_TARGET":"android-wear", "UI_ARCH":"x86",
          "UI_PROFILE":"wearos_small_round", "UI_AVD":"round-watch", "UI_ROUND":"1", "UI_SHAPE":"round",
          "CI_EXPECTED_API":"30", "CI_EXPECTED_SERIAL":"emulator-5554"}
ENV = {"GITHUB_ACTIONS":"true","RUNNER_ENVIRONMENT":"github-hosted","GITHUB_REPOSITORY":REPO,
       "GITHUB_WORKFLOW_REF":WF,"GITHUB_WORKFLOW":TITLE,"GITHUB_REF":REF,"GITHUB_REF_NAME":BRANCH,
       "GITHUB_REF_TYPE":"branch","GITHUB_EVENT_NAME":"push","GITHUB_RUN_ATTEMPT":"1"}

def git(*args):
    return subprocess.check_output(["git", *args], cwd=Path(__file__).resolve().parents[3],
                                   stderr=subprocess.DEVNULL, text=True, timeout=4).strip()

def subject(env, *, guest=True):
    if any(env.get(k)!=v for k,v in ENV.items()): return False
    if guest and (any(env.get(k)!=v for k,v in DEVICE.items())
                  or env.get("ANDROID_SERIAL")!="emulator-5554" or env.get("UI_ACCEPTANCE_RUN","false")!="false"):
        return False
    sha, source = env.get("GITHUB_SHA",""), env.get("HIWEAR_DIAG_SOURCE","")
    if (not all(re.fullmatch(r"(?!0{40}$)[0-9a-f]{40}", s) for s in (sha,source))
            or env.get("GITHUB_WORKFLOW_SHA")!=sha or not re.fullmatch(r"[1-9][0-9]{0,19}",env.get("GITHUB_RUN_ID",""))):
        return False
    try:
        event=json.loads(Path(env["GITHUB_EVENT_PATH"]).read_text(encoding="utf-8"))
        if (event["created"] is not True or event["deleted"] is not False or event["forced"] is not False
                or event["repository"]["full_name"]!=REPO or event["before"]!="0"*40 or event["after"]!=sha
                or event["ref"]!=REF or event["head_commit"]["id"]!=sha):
            return False
        # The tested tip adds just this workflow to the exact, independently reviewed source.
        # GitHub supplies GITHUB_SHA/WORKFLOW_SHA and the event file; never override them.
        return (git("rev-parse","HEAD")==sha
                and git("show","-s","--format=%P","HEAD")==source
                and git("show","-s","--format=%P","HEAD^")==CLEANUP
                and git("show","-s","--format=%P %T",CLEANUP)==PROBE+" "+CLEANUP_TREE
                and git("show","-s","--format=%P %T",PROBE)==BASE+" "+PROBE_TREE
                and git("diff","--name-only","HEAD^","HEAD")==FILE
                and sorted(git("diff","--name-only",CLEANUP,source).splitlines())==IDENTITY_FILES)
    except (ValueError, KeyError, TypeError, OSError, subprocess.SubprocessError):
        return False

if __name__=="__main__":
    raise SystemExit(0 if subject(os.environ, guest=False) else "not the reviewed one-off diagnostic subject")
