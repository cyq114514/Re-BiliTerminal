"""Temporary androidTest-only numeric IME, on the fresh offline CI Wear API28 guest.
No stock handwriting claim, external keyboard, production or real-device changes.
"""
import json
import os
import re
import subprocess
import sys
from pathlib import Path

# Exactly the separately installed synthetic target/test APK pair and its only
# registered CI fixture service. Never enable a third-party/system alternative.
TARGET = "com.RobinNotBad.BiliClient.re.test"
FIXTURE_PACKAGE = TARGET + ".test"
FIXTURE = FIXTURE_PACKAGE + "/com.RobinNotBad.BiliClient.ui.RotaryFixtureImeService"
HANDWRITING = ("com.google.android.apps.handwriting.ime/"
               "com.google.android.wearable.input.handwriting.HandwriterInputMethodService")
PACKAGE = r"[A-Za-z][A-Za-z0-9_]*(?:\.[A-Za-z][A-Za-z0-9_]*)+"
COMPONENT = re.compile(PACKAGE + r"/(?:\.?[A-Za-z_$][A-Za-z0-9_$.]*)\Z")

def require(ok, message):
    if not ok:
        raise ValueError(message)

def package(component):
    require(isinstance(component, str) and COMPONENT.fullmatch(component), "invalid IME component")
    return component.split("/", 1)[0]

def fixture_component(component, window_package):
    require(component == FIXTURE and package(component) == window_package == FIXTURE_PACKAGE,
            "actual IME window is not the exact androidTest fixture service package")
    return component

def adb(*args):
    return subprocess.check_output(["adb", *args], text=True, timeout=12).replace("\r", "").strip()

def guest(call=adb):
    require(os.environ.get("GITHUB_ACTIONS") == "true" and os.environ.get("RUNNER_ENVIRONMENT") == "github-hosted"
            and os.environ.get("API") == "28" and os.environ.get("ANDROID_SERIAL") == "emulator-5554"
            and call("get-serialno") == "emulator-5554"
            and call("shell", "getprop", "ro.kernel.qemu") == "1"
            and call("shell", "getprop", "ro.build.version.sdk") == "28",
            "fixture IME selection is restricted to the disposable hosted API28 AVD")

def snapshot(call=adb, diagnostic=None):
    installed = call("shell", "ime", "list", "-a", "-s").splitlines()
    enabled = call("shell", "ime", "list", "-s").splitlines()
    default = call("shell", "settings", "get", "secure", "default_input_method")
    enabled_setting = call("shell", "settings", "get", "secure", "enabled_input_methods")
    subtype = call("shell", "settings", "get", "secure", "selected_input_method_subtype")
    # Retain only actual system packages corresponding to installed IME services.
    # Invalid/unexpected service inventory must still leave diagnostic evidence
    # BEFORE parsing; no global package or user data is persisted.
    if diagnostic is not None:
        route_write(diagnostic, {"installed": installed, "enabled": enabled, "default": default,
                                  "enabled_setting": enabled_setting, "subtype": subtype})
    system_packages = sorted(set(line[8:] for line in call("shell", "pm", "list", "packages", "-s").splitlines()
                                 if line.startswith("package:")) & {package(c) for c in installed})
    test_packages = sorted(set(line[8:] for line in call("shell", "pm", "list", "packages", "-3").splitlines()
                               if line.startswith("package:")) & {TARGET, FIXTURE_PACKAGE})
    data = {"installed": sorted(installed), "enabled": sorted(enabled), "default": default,
            "enabled_setting": enabled_setting, "subtype": subtype, "system_packages": system_packages,
            "test_packages": test_packages}
    validate_snapshot(data)
    return data

def validate_snapshot(s):
    require(isinstance(s, dict) and set(s) == {"installed", "enabled", "default", "enabled_setting", "subtype", "system_packages", "test_packages"},
            "missing or extra IME inventory field")
    for field in ("installed", "enabled", "system_packages", "test_packages"):
        seq = s[field]
        require(isinstance(seq, list) and all(isinstance(x, str) for x in seq)
                and seq == sorted(set(seq)), "malformed/repeated IME inventory")
    installed, enabled = s["installed"], s["enabled"]
    require(bool(installed) and all(package(c) for c in installed) and all(package(c) for c in enabled)
            and set(enabled) <= set(installed) and s["default"] in enabled,
            "selected/enabled IME absent from the actual installed service inventory")
    require(set(s["system_packages"]) <= {package(c) for c in installed},
            "system IME package is not installed")
    require(set(s["test_packages"]) <= {TARGET, FIXTURE_PACKAGE}, "unexpected synthetic test package inventory")
    entries = s["enabled_setting"].split(":")
    ids = []
    for entry in entries:
        fields = entry.split(";")
        ids.append(fields[0])
        require(package(fields[0]) and all(re.fullmatch(r"-?\d+", x) for x in fields[1:]),
                "malformed enabled IME setting")
    require(len(ids) == len(set(ids)) and set(ids) == set(enabled)
            and re.fullmatch(r"(?:null|-?\d+)", s["subtype"]),
            "enabled setting, service inventory or selected subtype disagree")

def choose(s):
    validate_snapshot(s)
    # M2 actual native Wear image had only this one stock handwriting service.
    # The only permitted difference here is the known disabled androidTest IME.
    if (s["installed"] == sorted([HANDWRITING, FIXTURE]) and s["enabled"] == [HANDWRITING]
            and s["default"] == HANDWRITING and s["system_packages"] == [package(HANDWRITING)]
            and s["test_packages"] == sorted([TARGET, FIXTURE_PACKAGE])):
        return [FIXTURE]
    return []

def route_write(path, data):
    tmp = path.with_suffix(".tmp")
    tmp.write_text(json.dumps(data, sort_keys=True, indent=2) + "\n")
    tmp.replace(path)

def prepare(path, call=adb):
    original = snapshot(call, path.with_name("wear-ime-inventory.json"))
    candidates = choose(original)
    data = {"schema": 2, "route": "android-test-inputmethodservice", "handwriting": "NOT_RUN",
            "original": original, "candidates": candidates, "selected": None, "prepared": None,
            "restored": None, "state": "unavailable"}
    # Inventory is durable even if the exact fixture and original stock service are absent. No mutation
    # precedes the record of exact original state and selected service.
    route_write(path, data)
    require(candidates == [FIXTURE], "exact disabled androidTest fixture or original stock handwriting/test pair unavailable; see actual inventory")
    selected = candidates[0]
    data.update(selected=selected, state="switching")
    route_write(path, data)
    if selected not in original["enabled"]:
        call("shell", "ime", "enable", selected)
    call("shell", "ime", "set", selected)
    prepared = snapshot(call)
    require(prepared["default"] == selected and prepared["installed"] == original["installed"]
            and prepared["system_packages"] == original["system_packages"]
            and prepared["test_packages"] == original["test_packages"]
            and set(prepared["enabled"]) == set(original["enabled"]) | {selected},
            "fixture IME selection changed or was not observed")
    data.update(prepared=prepared, state="prepared")
    route_write(path, data)
    print("Actual disposable androidTest fixture IME selected:", selected, "(stock handwriting NOT_RUN)")

def restore(path, call=adb):
    if not path.exists():
        # Before any mutation the initial inventory is written. A missing file
        # means prepare failed before mutation; the original failure remains red.
        return
    data = json.loads(path.read_text())
    original, selected = data["original"], data["selected"]
    validate_snapshot(original)
    if selected is not None:
        require(choose(original) == [selected] == [FIXTURE], "unsafe original fixture selection record")
        now = snapshot(call)
        require(now["installed"] == original["installed"] and now["system_packages"] == original["system_packages"]
                and now["test_packages"] == original["test_packages"]
                and set(now["enabled"]) <= set(original["enabled"]) | {selected}
                and set(original["enabled"]) <= set(now["enabled"]),
                "unexpected IME package/enable changes; refusing unrelated writes")
        if now["default"] != original["default"]:
            call("shell", "ime", "set", original["default"])
        if selected not in original["enabled"] and selected in now["enabled"]:
            call("shell", "ime", "disable", selected)
        after = snapshot(call)
        # Changing a real IME can change the selected subtype. Restore only that
        # exact pre-existing setting, never reset unrelated guest preferences.
        if after["subtype"] != original["subtype"]:
            args = ("delete", "secure", "selected_input_method_subtype") if original["subtype"] == "null" else (
                "put", "secure", "selected_input_method_subtype", original["subtype"])
            call("shell", "settings", *args)
    restored = snapshot(call)
    data["restored"] = restored
    data["state"] = "restored" if restored == original and data["prepared"] is not None else (
        "unavailable-restored" if restored == original else "restore-failed")
    route_write(path, data)
    require(restored == original, "actual default, enabled IMEs, or subtype not restored")
    print("Actual disposable IME inventory restored:", original["default"])

def verify_route(data, component, window_package):
    require(set(data) == {"schema", "route", "handwriting", "original", "candidates", "selected", "prepared", "restored", "state"}
            and data["schema"] == 2 and data["route"] == "android-test-inputmethodservice" and data["handwriting"] == "NOT_RUN"
            and data["state"] == "restored", "missing actual completed/restored androidTest fixture IME route")
    for name in ("original", "prepared", "restored"):
        validate_snapshot(data[name])
    original, prepared, restored = (data[k] for k in ("original", "prepared", "restored"))
    fixture_component(component, window_package)
    require(data["selected"] == component and data["candidates"] == choose(original) == [component]
            and prepared["default"] == component and prepared["installed"] == original["installed"]
            and prepared["system_packages"] == original["system_packages"]
            and prepared["test_packages"] == original["test_packages"]
            and set(prepared["enabled"]) == set(original["enabled"]) | {component}
            and restored == original, "actual IME owner, allowed route or restored state mismatch")

if __name__ == "__main__":
    require(len(sys.argv) == 3 and sys.argv[1] in ("prepare", "restore"), "expected prepare|restore EVIDENCE")
    guest()
    (prepare if sys.argv[1] == "prepare" else restore)(Path(sys.argv[2]))
