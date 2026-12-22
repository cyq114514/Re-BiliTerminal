#!/usr/bin/env python3
"""Compare a small, explicitly approved UI screenshot set. Never updates goldens."""
import argparse
import hashlib
import io
import json
import re
import sys
import struct
from pathlib import Path
from xml.etree import ElementTree as ET

SHA = r"[0-9a-f]{40}"
DIGEST = r"[0-9a-f]{64}"
ID = r"[a-z0-9][a-z0-9-]{0,63}"
DEVICE_KEYS = {"profile", "api", "abi", "shape", "width", "height", "dpi",
               "ui_scale", "font_scale", "locale", "system_image", "fixture"}
MAX_IMAGE = 8 * 1024 * 1024


class Issue(Exception):
    def __init__(self, status, reason):
        super().__init__(reason)
        self.status = status


def check(ok, reason, status="INVALID_EVIDENCE"):
    if not ok:
        raise Issue(status, reason)


def unique(pairs):
    result = {}
    for key, value in pairs:
        check(key not in result, "duplicate JSON key")
        result[key] = value
    return result


def read_bytes(path, limit):
    check(".." not in path.parts and not any(p.is_symlink() for p in (path, *path.absolute().parents)),
          "symlink or traversal in evidence path")
    check(path.is_file(), "missing/unsafe file: " + path.name)
    with path.open("rb") as f:
        data = f.read(limit + 1)
    check(0 < len(data) <= limit, "empty/oversized file: " + path.name)
    return data


def read_json(path, digest=None):
    data = read_bytes(path, 256 * 1024)
    if digest is not None:
        check(hashlib.sha256(data).hexdigest() == digest, "receipt differs from trusted digest")
    return json.loads(data, object_pairs_hook=unique)


def integer(x, lo, hi):
    return type(x) is int and lo <= x <= hi


def matches(pattern, value):
    return isinstance(value, str) and re.fullmatch(pattern, value) is not None


def device(d):
    check(isinstance(d, dict) and set(d) == DEVICE_KEYS, "incomplete device identity")
    for k in ("profile", "abi", "locale", "system_image", "fixture"):
        check(isinstance(d[k], str) and 0 < len(d[k].strip()) <= 256, "invalid device " + k)
    check(d["shape"] in ("square", "native-round", "forced-round", "phone"), "invalid shape")
    for k, lo, hi in (("api",19,99), ("width",1,4096), ("height",1,4096),
                      ("dpi",1,2000), ("ui_scale",1,500), ("font_scale",1,500)):
        check(integer(d[k], lo, hi), "invalid device " + k)
    check(d["width"] * d["height"] <= 4_000_000, "frame too large")
    return d


def rect(value, w, h):
    check(isinstance(value, list) and len(value) == 4 and all(type(n) is int for n in value),
          "invalid rectangle")
    x, y, right, bottom = value
    check(0 <= x < right <= w and 0 <= y < bottom <= h, "rectangle out of bounds")
    return tuple(value)


def intersects(a, b):
    return a[0] < b[2] and b[0] < a[2] and a[1] < b[3] and b[1] < a[3]


def provenance(p):
    check(isinstance(p, dict) and matches(SHA, p["sha"]) and matches(r"[1-9][0-9]*", p["run"])
          and integer(p["attempt"], 1, 100000) and matches(r"[1-9][0-9]*", p["job"])
          and matches(ID, p["sample"]) and matches(DIGEST, p["receipt_sha256"]),
          "invalid pinned run/attempt/job/sample/receipt identity")
    return p


def contract_at(path):
    c = read_json(path)
    check(c["schema"] == 1 and type(c["schema"]) is int, "unsupported contract")
    unapproved = c["baseline"] is None
    if not unapproved:
        provenance(c["baseline"])
    d = device(c["device"])
    pages = c["pages"]
    check(isinstance(pages, dict) and 1 <= len(pages) <= 32, "empty/oversized page list")
    for name, spec in pages.items():
        check(matches(ID, name), "invalid capture ID")
        check((spec["sha256"] is None if unapproved else matches(DIGEST, spec["sha256"])) and matches(r"[\w.$]+\#[\w$-]+", spec["test"]),
              "invalid approved digest/test")
        check(integer(spec["tolerance"],0,254) and isinstance(spec["masks"], list)
              and len(spec["masks"]) <= 8, "invalid tolerance/masks")
        controls = spec["controls"]
        check(isinstance(controls, dict) and 1 <= len(controls) <= 16, "missing/excess control ROIs")
        regions = []
        for key, rule in controls.items():
            check(matches(ID, key), "invalid control ID")
            box = rect(rule["rect"], d["width"], d["height"])
            area = (box[2]-box[0]) * (box[3]-box[1])
            check(integer(rule["max_changed"],0,area-1), "invalid control pixel budget")
            regions.append(box)
        area_budget = d["width"] * d["height"]
        masked = 0
        for m in spec["masks"]:
            box = rect(m["rect"], d["width"], d["height"])
            check(isinstance(m["reason"], str) and m["reason"].strip(), "unexplained mask")
            check(not any(intersects(box, r) for r in regions), "mask overlaps protected control")
            masked += (box[2]-box[0]) * (box[3]-box[1])
        check(masked <= area_budget // 10, "masks exceed 10% of frame")
        check(integer(spec["max_changed"], 0, area_budget-masked-1), "invalid frame pixel budget")
    return c


def cases(path, digest):
    data = read_bytes(path, 2 * 1024 * 1024)
    check(matches(DIGEST, digest) and hashlib.sha256(data).hexdigest() == digest,
          "JUnit bytes do not match capture receipt")
    data = data.decode("utf-8-sig")
    check("\x00" not in data and "<!DOCTYPE" not in data and "<!ENTITY" not in data,
          "expected plain UTF-8 JUnit XML")
    root = ET.fromstring(data)
    suite = root
    if root.tag == "testsuites":
        check(len(root) == 1, "require one complete device suite")
        suite = root[0]
    check(suite.tag == "testsuite", "not device JUnit XML")
    results = {}
    counts = {"tests":0, "errors":0, "failures":0, "skipped":0}
    for test in suite:
        if test.tag == "properties":
            check(all(p.tag == "property" and not len(p) for p in test), "unexpected suite properties")
            continue
        if test.tag in ("system-out","system-err"):
            check(not len(test), "unexpected contents in suite diagnostics")
            continue
        check(test.tag == "testcase", "unexpected suite result/setup failure: " + test.tag)
        check(not (set(test.attrib) - {"classname","name","time","status"}), "unsupported testcase attributes")
        classname, name = test.get("classname",""), test.get("name","")
        check(classname and name and "#" not in classname and "#" not in name, "missing/invalid testcase ID")
        key = classname + "#" + name
        check(key not in results, "duplicate testcase: " + key)
        counts["tests"] += 1
        states = []
        for child in test:
            if child.tag in ("error","failure","skipped"):
                states.append(child.tag)
            else:
                check(child.tag in ("system-out","system-err") and not len(child), "unsupported testcase outcome")
        check(len(states) <= 1, "conflicting testcase outcomes")
        state = (test.get("status") or "").lower()
        if state not in ("","passed","success"):
            if state in ("failed","failure","error"):
                raise Issue("TEST_FAILED", key + ": " + state)
            raise Issue("SKIPPED" if state in ("notrun","notexecuted","disabled","skipped")
                        else "NOT_EXECUTED", key + ": non-pass status")
        if states:
            check(not state, "explicit pass conflicts with result")
            counts[{"failure":"failures","error":"errors","skipped":"skipped"}[states[0]]] += 1
        results[key] = ("PASSED" if not states else "SKIPPED" if states[0] == "skipped" else "FAILED")
    check(bool(results), "no testcases", "NOT_EXECUTED")
    for node in ((root, suite) if root is not suite else (suite,)):
        check((node.get("status") or "").lower() in ("","passed","success")
              and not (set(node.attrib) - {"name","time","timestamp","hostname","id","package",
                                            "status","tests","failures","errors","skipped"}),
              "unsupported suite outcome/attributes")
        for key, value in counts.items():
            # Aggregate wrapper counts may be omitted; concrete suite counters are mandatory.
            if node is suite or key in node.attrib:
                check(node.get(key) == str(value), "invalid/inconsistent JUnit " + key)
    check(not counts["errors"] and not counts["failures"], "device suite failed", "TEST_FAILED")
    return results


def evidence(directory, contract, origin, baseline):
    from PIL import Image
    check(directory.is_dir(), "evidence directory absent")
    e = read_json(directory / "evidence.json", origin["receipt_sha256"])
    check(type(e["schema"]) is int and e["schema"] == 1, "unsupported evidence schema")
    check(all(e[k] == origin[k] and type(e[k]) is type(origin[k])
              for k in ("sha","run","attempt","job","sample")),
          "SHA/run/attempt/job/sample mismatch", "INCOMPARABLE")
    check(device(e["device"]) == contract["device"], "device/fixture mismatch", "INCOMPARABLE")
    tests = cases(directory / "results.xml", e["junit_sha256"])
    captures = e["captures"]
    check(isinstance(captures, dict) and set(captures) == set(contract["pages"]),
          "capture list differs from required pages")
    seen = set()
    records = {}
    total_bytes = 0
    for name, spec in contract["pages"].items():
        result = tests.get(spec["test"])
        check(result == "PASSED", name + ": " + str(result or "missing testcase"),
              "TEST_FAILED" if result == "FAILED" else "SKIPPED" if result == "SKIPPED" else "NOT_EXECUTED")
        expected = captures[name]
        check(matches(DIGEST, expected), "invalid capture hash")
        path = directory / (name + ".png")
        data = read_bytes(path, MAX_IMAGE)
        total_bytes += len(data)
        check(total_bytes <= 32 * 1024 * 1024, "capture set exceeds size budget")
        # Bound dimensions before Pillow allocates a decoder for untrusted artifacts.
        check(data[:16] == b"\x89PNG\r\n\x1a\n\x00\x00\x00\rIHDR", name + ": not a PNG")
        check((int.from_bytes(data[16:20], "big"), int.from_bytes(data[20:24], "big")) ==
              (e["device"]["width"], e["device"]["height"]), name + ": dimensions differ", "INCOMPARABLE")
        actual = hashlib.sha256(data).hexdigest()
        check(expected == actual and (not baseline or actual == spec["sha256"]),
              name + ": hash mismatch")
        with Image.open(io.BytesIO(data)) as img:
            check(img.format == "PNG" and img.n_frames == 1 and img.mode in ("RGB","RGBA"),
                  name + ": require RGB/A single-frame PNG")
            check(img.size == (e["device"]["width"], e["device"]["height"]),
                  name + ": dimensions differ", "INCOMPARABLE")
            img.verify()
        # verify() checks chunk CRCs; load() on a freshly opened stream verifies pixel decoding.
        with Image.open(io.BytesIO(data)) as img:
            img.load()
            check(img.mode == "RGB" or img.getchannel("A").getextrema() == (255,255),
                  name + ": transparent pixels not accepted")
            fingerprint = hashlib.sha256(img.convert("RGB").tobytes()).digest()
        check(fingerprint not in seen, name + ": duplicate frame under different page IDs")
        seen.add(fingerprint)
        records[name] = data
    return records


def compare(contract, baseline, candidate):
    from PIL import Image, ImageChops, ImageDraw
    pages = {}
    for name, spec in contract["pages"].items():
        with Image.open(io.BytesIO(baseline[name])) as a, Image.open(io.BytesIO(candidate[name])) as b:
            channels = ImageChops.difference(a.convert("RGB"), b.convert("RGB")).split()
            delta = ImageChops.lighter(ImageChops.lighter(channels[0], channels[1]), channels[2])
        mask = delta.point(lambda v: 255 if v > spec["tolerance"] else 0)
        for m in spec["masks"]:
            x,y,r,b = m["rect"]
            ImageDraw.Draw(mask).rectangle((x,y,r-1,b-1), fill=0)
        changed = mask.histogram()[255]
        counts = {key: mask.crop(rule["rect"]).histogram()[255] for key, rule in spec["controls"].items()}
        pages[name] = {"changed":changed, "controls":counts, "match":changed <= spec["max_changed"]
                       and all(n <= spec["controls"][key]["max_changed"] for key,n in counts.items())}
    return pages


def run(args):
    try:
        c = contract_at(args.contract)
        current_origin = provenance(dict(sha=args.head, run=args.run, attempt=args.attempt, job=args.job,
                                         sample=args.sample, receipt_sha256=args.receipt_sha256))
        current = evidence(args.candidate, c, current_origin, False)
        if c["baseline"] is None or args.baseline is None or not args.baseline.exists():
            raise Issue("NO_BASELINE", "reviewed baseline evidence absent")
        check(args.baseline.resolve() != args.candidate.resolve(), "cannot compare a directory to itself")
        check(args.run != c["baseline"]["run"], "candidate reuses the baseline run", "INCOMPARABLE")
        old = evidence(args.baseline, c, c["baseline"], True)
        pages = compare(c, old, current)
        status = "MATCH" if all(p["match"] for p in pages.values()) else "DIFFERENT"
        report = {"status":status, "pages":pages}
    except Issue as e:
        report = {"status":e.status, "reason":str(e)}
    except ImportError:
        report = {"status":"NOT_EXECUTED", "reason":"Pillow unavailable"}
    except (OSError, ValueError, TypeError, KeyError, ET.ParseError, SyntaxError, struct.error) as e:
        report = {"status":"INVALID_EVIDENCE", "reason":type(e).__name__ + ": " + str(e)[:160]}
    report.update({"mode":args.mode,"head":args.head,"run":args.run,"attempt":args.attempt,
                   "job":args.job,"sample":args.sample,"receipt_sha256":args.receipt_sha256})
    # Evidence-only is a reporting job, never a positive gate, even when images match.
    report["gate"] = ("NOT_REQUIRED" if args.mode == "report" else
                      "PASS" if report["status"] == "MATCH" else "FAIL")
    return report


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--contract", type=Path, required=True)
    p.add_argument("--baseline", type=Path)
    p.add_argument("--candidate", type=Path, required=True)
    p.add_argument("--head", required=True)
    p.add_argument("--run", required=True, help="independently obtained candidate Actions run ID")
    p.add_argument("--attempt", type=int, required=True)
    p.add_argument("--job", required=True, help="numeric Actions job ID")
    p.add_argument("--sample", required=True, help="expected capture group ID")
    p.add_argument("--receipt-sha256", required=True, help="pinned by a trusted collector, not the input bundle")
    p.add_argument("--mode", choices=("report", "required"), default="report")
    report = run(p.parse_args())
    print(json.dumps(report, ensure_ascii=False, sort_keys=True))
    sys.exit(int(report["gate"] == "FAIL"))
