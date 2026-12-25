"""Supplemental clean-app receipt and scoped KitKat OS guard, only on synthetic Animeko CI."""
import hashlib
import importlib.util
import re
import struct
import subprocess
import sys
from pathlib import Path

LANES = {"manual", "auto", "refresh-manual", "refresh-auto", "web"}
STAGES = {"boot", "end", "failure"} | {
    f"{phase}-{lane}" for phase in ("pre", "post") for lane in LANES | {"catalog", "denied"}
}
LEGACY_PATH = Path(__file__).resolve().parent.parent / "dash-core-qa" / "kitkat-au-guest.py"
spec = importlib.util.spec_from_file_location("old_kitkat_guard", LEGACY_PATH)
legacy = importlib.util.module_from_spec(spec)
spec.loader.exec_module(legacy)

def require(ok, reason):
    if not ok:
        raise ValueError(reason)

def adb(*args):
    return subprocess.check_output(["adb", *args], timeout=15, stderr=subprocess.DEVNULL).decode("utf8", "replace")

def observe(stage, out, run=adb):
    require(stage in STAGES, "invalid Animeko KitKat observation")
    # Same disposable hosted guest identity; no shell commands against a real phone/watch.
    require(re.fullmatch(r"emulator-[0-9]+", run("get-serialno").strip())
            and run("shell", "getprop", "ro.kernel.qemu").strip() == "1"
            and run("shell", "getprop", "ro.build.version.sdk").strip() == "19",
            "not the disposable API19 fixture")
    # Reuse exactly the existing Indexed KitKat scoped focus/logcat matcher,
    # without that workflow's unrelated AVD name or physical dimension constraints.
    legacy.observe("episode-" + stage, out, run)
    require(not (out / "kitkat-os-failed.txt").exists(), "OS_INFRA_FAILURE: android.process.acore")

def verify_receipt(raw, lane, api, png):
    require(lane in LANES and api in ("19", "21", "28"), "invalid Animeko playback route")
    lines = raw.splitlines()
    selected = [line for line in lines if "PASS EPISODE-PIXELS" in line or "FAIL:" in line]
    require(len(selected) == 1 and not any("FAIL:" in line for line in lines),
            "missing/repeated or failed episode result")
    m = re.fullmatch(r"PASS EPISODE-PIXELS lane=(manual|auto|refresh-manual|refresh-auto|web) api=(19|21|28)"
                     r" tapToObservedMs=([0-9]+) stale=([0-9]+) pages=([0-9]+)"
                     r" manifestRequests=([0-9]+) segmentBytes=([0-9]+)"
                     r" optionalRangeRefusals=([0-9]+) plainSegmentRequests=([0-9]+)"
                     r" windowOwner=focused actionWindow=(?P<action>[0-9]+) actionDecor=(?P<action_decor>[0-9]+)"
                     r" frameWindow=(?P<frame>[0-9]+) frameDecor=(?P<frame_decor>[0-9]+)"
                     r" frameAfterWindow=(?P<after>[0-9]+) frameAfterDecor=(?P<after_decor>[0-9]+)"
                     r" rootRefresh=true framePhysical=(?P<width>[0-9]+)x(?P<height>[0-9]+)"
                     r" frameSha=(?P<sha>[0-9a-f]{64}) interactiveWindows=(?P<interactive>verified|unavailable|unsupported)", selected[0])
    require(m is not None and m[1] == lane and m[2] == api,
            "missing exact active app/frame receipt")
    require(m["action"] == m["action_decor"]
            and m["frame"] == m["frame_decor"] == m["after"] == m["after_decor"]
            and all(0 <= int(m[k]) < 2147483647 for k in ("action","frame"))
            and (m["interactive"] == "unsupported" if api == "19"
                 else m["interactive"] in ("verified", "unavailable")),
            "actual decor/root identity changed or incorrect window API capability")
    require(int(m[6])>0 and int(m[7])>0 and int(m[8])>0 and int(m[9])>0,
            "missing actual source/HTTP 416 evidence")
    if lane.startswith("refresh-"):
        require((m[4],m[5]) == ("1","1"), "missing actual stale refresh route")
    elif lane=="web":
        require((m[4],m[5]) == ("2","2"), "missing actual dynamic refresh route")
    with png.open("rb") as frame:
        header = frame.read(24)
        digest = hashlib.sha256(header)
        for data in iter(lambda: frame.read(65536), b""): digest.update(data)
    require(digest.hexdigest() == m["sha"], "actual compositor PNG differs from exact measured frame")
    require(len(header) == 24 and header[:16] == b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR"
            and struct.unpack(">II", header[16:24]) == (int(m["width"]), int(m["height"]))
            and 0 < int(m["width"]) <= 4096 and 0 < int(m["height"]) <= 4096,
            "actual frame size differs from owned compositor receipt")

if __name__ == "__main__":
    if len(sys.argv) == 4 and sys.argv[1] == "observe":
        observe(sys.argv[2], Path(sys.argv[3]))
    elif len(sys.argv) == 6 and sys.argv[1] == "receipt":
        verify_receipt(Path(sys.argv[2]).read_text(), sys.argv[3], sys.argv[4], Path(sys.argv[5]))
    else:
        raise ValueError("expected observe STAGE OUT or receipt RAW LANE API PNG")
