"""Shared local JUnit evidence reader. No network, Android dependencies, or fixture content in IDs."""
import json
import math
from collections import Counter
from dataclasses import dataclass
from pathlib import Path
from xml.etree import ElementTree as ET


class EvidenceError(ValueError):
    """Missing, inconsistent or untrustworthy execution evidence."""


@dataclass(frozen=True)
class Case:
    classname: str
    name: str
    status: str
    time: float
    message: str

    @property
    def id(self):
        return self.classname + "#" + self.name


def _seconds(node):
    value = float(node.get("time") or 0)
    if not math.isfinite(value) or value < 0:
        raise EvidenceError("invalid duration")
    return value


# Our producers normally omit @status. If another writer supplies it, an explicit
# verdict must agree with the standard JUnit outcome element, never replace it.
_STATUS_KIND = {
    "pass": "PASS", "passed": "PASS", "success": "PASS",
    "fail": "FAIL", "failed": "FAIL", "failure": "FAIL",
    "error": "ERROR",
    "skip": "SKIP", "skipped": "SKIP", "ignored": "SKIP", "disabled": "SKIP",
    "notrun": "SKIP", "notexecuted": "SKIP",
}


def _case(node):
    classname, name = node.get("classname", "").strip(), node.get("name", "").strip()
    if not classname or not name or any(ord(ch) < 32 for ch in classname + name):
        raise EvidenceError("testcase missing/invalid classname or method")
    outcomes = [el for el in node if el.tag in {"failure", "error", "skipped"}]
    if len(outcomes) > 1:
        raise EvidenceError(f"conflicting outcomes: {classname}#{name}")
    # Gradle and the on-device UiReportListener use these exact JUnit elements.
    if any(el.tag not in {"failure", "error", "skipped", "properties", "system-out", "system-err"} for el in node):
        raise EvidenceError(f"unrecognized testcase child: {classname}#{name}")
    kind, message = "PASS", ""
    if outcomes:
        el = outcomes[0]
        kind = {"failure": "FAIL", "error": "ERROR", "skipped": "SKIP"}[el.tag]
        message = (el.get("message") or (el.text or "").strip()).splitlines()
        message = message[0][:500] if message else ""
    if "status" in node.attrib:
        declared = _STATUS_KIND.get(node.get("status").strip().lower())
        if declared is None:
            raise EvidenceError(f"unknown testcase status: {classname}#{name}")
        if declared != kind:
            raise EvidenceError(f"testcase status disagrees with outcome: {classname}#{name}")
    return Case(classname, name, kind, _seconds(node), message)


def _suite(node):
    if node.tag not in {"testsuites", "testsuite"}:
        raise EvidenceError("expected testsuites/testsuite")
    rows = []
    duration = 0.0
    for child in node:
        if child.tag in {"testsuites", "testsuite"}:
            nested, seconds = _suite(child)
            rows.extend(nested)
            duration += seconds
        elif child.tag == "testcase" and node.tag == "testsuite":
            row = _case(child)
            rows.append(row)
            duration += row.time
        elif child.tag not in {"properties", "system-out", "system-err"}:
            raise EvidenceError(f"unexpected <{child.tag}> under <{node.tag}>")
    if not rows:
        raise EvidenceError("empty suite: " + (node.get("name") or node.tag))
    counts = Counter(r.status for r in rows)
    for attribute, actual in (("tests", len(rows)), ("failures", counts["FAIL"]),
                              ("errors", counts["ERROR"]), ("skipped", counts["SKIP"])):
        if attribute in node.attrib and int(node.get(attribute)) != actual:
            raise EvidenceError(f"{node.get('name', node.tag)}: {attribute}={node.get(attribute)} but found {actual}")
    return rows, _seconds(node) if node.get("time") else duration


def read_reports(files):
    """Reject a missing file, a truncated or inconsistent suite, or duplicate method evidence."""
    if not files:
        raise EvidenceError("no JUnit XML files")
    cases = {}
    elapsed = 0.0
    for path in sorted(files):
        try:
            rows, seconds = _suite(ET.parse(path).getroot())
            for row in rows:
                if row.id in cases:
                    raise EvidenceError("duplicate testcase: " + row.id)
                cases[row.id] = row
            elapsed += seconds
        except (OSError, ValueError, ET.ParseError, RecursionError) as exc:
            raise EvidenceError(f"{Path(path).name}: {exc}") from exc
    return cases, elapsed


def add_contract_options(parser):
    parser.add_argument("--expect-method", action="append", default=[], metavar="CLASS#METHOD",
                        help="Require exact named methods to execute; repeated option")
    parser.add_argument("--required", action="store_true",
                        help="Make this a required lane; each skipped ID needs an exact allowance")
    parser.add_argument("--contract", type=Path, metavar="LANE.json",
                        help="Required lane: version 1 manifest with required_methods and allowed_skips")


def _unique_keys(items):
    data = {}
    for key, value in items:
        if key in data:
            raise EvidenceError("duplicate manifest key: " + key)
        data[key] = value
    return data


def _valid_id(value):
    if not isinstance(value, str) or value != value.strip():
        return False
    cls, sep, method = value.partition("#")
    return bool(cls.strip() and sep and method.strip() and "\n" not in value and "\r" not in value)


def check_contract(cases, args, classes=()):
    # With only legacy --expect-class a class still must run at least one case;
    # this does NOT turn any platform-dependent skip into a required-lane pass.
    methods = list(args.expect_method)
    allowed = {}
    if args.contract is not None:
        try:
            data = json.loads(args.contract.read_text(encoding="utf-8"), object_pairs_hook=_unique_keys)
        except (OSError, ValueError) as exc:
            raise EvidenceError(f"invalid evidence manifest: {exc}") from exc
        if (not isinstance(data, dict) or type(data.get("version")) is not int or data["version"] != 1
                or set(data) != {"version", "required_methods", "allowed_skips"}
                or not isinstance(data["required_methods"], list) or not isinstance(data["allowed_skips"], dict)):
            raise EvidenceError("expected version 1 manifest: required_methods list, allowed_skips object")
        methods.extend(data["required_methods"])
        allowed = data["allowed_skips"]
    if (not all(_valid_id(i) for i in methods) or len(methods) != len(set(methods))
            or not all(_valid_id(i) and isinstance(reason, str) and reason.strip() for i, reason in allowed.items())):
        raise EvidenceError("invalid/duplicate method ID or empty skip rationale")
    if set(methods) & allowed.keys():
        raise EvidenceError("required methods cannot also allow skipping")
    ran = {c.id for c in cases.values() if c.status != "SKIP"}
    skipped = set(cases) - ran
    missing_classes = set(classes) - {c.classname for c in cases.values() if c.status != "SKIP"}
    issues = []
    if not ran:
        issues.append("no executed testcases (all skipped)")
    if missing_classes:
        issues.append("classes not executed: " + ", ".join(sorted(missing_classes)))
    if set(methods) - ran:
        issues.append("methods not executed: " + ", ".join(sorted(set(methods) - ran)))
    if (args.required or args.contract is not None) and skipped - allowed.keys():
        issues.append("unapproved skips: " + ", ".join(sorted(skipped - allowed.keys())))
    if issues:
        raise EvidenceError("; ".join(issues))
