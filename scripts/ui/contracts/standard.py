"""Select the exact standard Actions lane; do not misapply API30 policy to legacy API28."""
import json
import os
from pathlib import Path
import sys


# Tuple: sdk, target, ABI, emulated profile, configured round flag, actual Wear characteristic.
LANES = {
    "round-watch": ("30", "android-wear", "x86", "wearos_small_round", "1", True),
    "square-watch": ("30", "android-wear", "x86", "wearos_square", "0", True),
    "small-phone": ("26", "default", "x86", "Nexus One", "0", False),
    "standard-phone": ("29", "default", "x86", "pixel_2", "0", False),
}


def select(device, env):
    if env.get("GITHUB_ACTIONS") != "true":
        return None  # local/manual diagnostics keep their existing report semantics
    workflow, sep, ref = env.get("GITHUB_WORKFLOW_REF", "").partition("@")
    repository = env.get("GITHUB_REPOSITORY", "")
    if not repository or not sep or not ref:
        raise ValueError("missing hosted workflow identity")
    if workflow == repository + "/.github/workflows/watch-acceptance.yml" and env.get("UI_ACCEPTANCE_RUN") == "true":
        return None  # separate measured profiles; never relabel them as standard lanes
    diagnostic=workflow==repository+"/.github/workflows/diag-hiwear-isolation-main.yml"
    if diagnostic:
        sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
        from hiwear_isolation_diag import round_context
        round_context(env)
        if (device["device_id"]!="round-watch" or device.get("wm_size")!="Physical size: 384x384" or
                device.get("wm_density")!="Physical density: 320"):
            raise ValueError("nonmatching physical HiWear isolation diagnostic profile")
    elif workflow != repository + "/.github/workflows/ci.yml":
        raise ValueError("unclassified hosted workflow; register a lane explicitly")
    lane = device["device_id"]
    actual = (device["sdk"], device["target"], device["arch"], device["profile"], device["round"],
              "watch" in device["characteristics"].split(","))
    if device["api"] != device["sdk"] or LANES.get(lane) != actual:
        raise ValueError("standard UI lane does not match its recorded device identity")
    contract = Path(__file__).resolve().parent / (lane + "-api" + device["sdk"] + ".json")
    if not contract.is_file():
        raise ValueError("missing required UI method contract")
    return contract


def materialize(device, env, watch_visual_audit, dest):
    selected = select(device, env)
    if selected is None:
        return None
    policy = json.loads(selected.read_text(encoding="utf-8"))
    if watch_visual_audit and "/.github/workflows/diag-hiwear-isolation-main.yml@" in env.get("GITHUB_WORKFLOW_REF",""):
        raise ValueError("isolation diagnostic admits only the original ordinary round suite")
    if watch_visual_audit and device["device_id"] == "square-watch":
        # The tagged visual lane includes PlayerResumeDeviceTest. Only its
        # round-only clock method assumes shape=round; never classify it as PASS.
        policy["allowed_skips"]["com.RobinNotBad.BiliClient.ui.PlayerResumeDeviceTest#roundLiveClockStaysAboveBottomControlsAfterTheyHide"] = (
            "Opt-in square Wear visual run selects PlayerResumeDeviceTest; the round-clock assertion requires shape=round.")
    dest.write_text(json.dumps(policy, indent=2) + "\n", encoding="utf-8")
    return dest


if __name__ == "__main__":
    if len(sys.argv) != 4 or sys.argv[2] not in ("true", "false"):
        raise SystemExit("expected device metadata, visual-audit flag and contract destination")
    with open(sys.argv[1], encoding="utf-8") as fp:
        cfg = materialize(json.load(fp), os.environ, sys.argv[2] == "true", Path(sys.argv[3]))
    if cfg is not None:
        print(cfg)
