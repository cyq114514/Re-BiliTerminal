"""Trusted artifact evidence adapters for CI 2.1 protocol v2 (read-only, no authorization).

Adapters turn a digest-verified GitHub Actions artifact archive into raw evidence
entries plus an optional merge-checkout binding. They never promote a check to PASS
by themselves; the caller must still verify job/check-run identity, artifact upload
step/time binding, all required evidence roles, and (for PASS) a verified binding.
No network, no writes.
"""
import hashlib
import io
import json
import re
import stat
import sys
import tempfile
import types
import zipfile
from datetime import datetime
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
for _p in (ROOT / "scripts",):
    if str(_p) not in sys.path:
        sys.path.insert(0, str(_p))

import junit_evidence as je

MAX_ARTIFACT_SIZE = 128 * 1024 * 1024
MAX_ENTRY_SIZE = 96 * 1024 * 1024
MAX_TOTAL_UNCOMPRESSED = 256 * 1024 * 1024
MAX_ENTRIES = 5000
MAX_XML_FILES = 4000
MAX_XML_FILE_BYTES = 8 * 1024 * 1024
MAX_XML_TOTAL_BYTES = 32 * 1024 * 1024
MAX_SUBJECT_BYTES = 4096
MAX_TRUSTED_FILE_BYTES = 512 * 1024
H40 = re.compile(r"[0-9a-f]{40}\Z")
H64 = re.compile(r"[0-9a-f]{64}\Z")
ROLE_RE = re.compile(r"[A-Za-z0-9_][A-Za-z0-9_.-]{0,99}\Z")
ARTIFACT_NAME_RE = re.compile(r"[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}\Z")
ARTIFACT_PREFIX_RE = re.compile(r"[A-Za-z0-9][A-Za-z0-9_.-]{0,150}-\Z")
ENTRY_PREFIX_RE = re.compile(r"[A-Za-z0-9_][A-Za-z0-9_.-]*(?:/[A-Za-z0-9_][A-Za-z0-9_.-]*)*/\Z")
ENTRY_NAME_RE = re.compile(r"[A-Za-z0-9_][A-Za-z0-9_.-]*(?:/[A-Za-z0-9_][A-Za-z0-9_.-]*)*\Z")
TRUSTED_PATH_RE = re.compile(r"[A-Za-z0-9_][A-Za-z0-9_.-]*(?:/[A-Za-z0-9_][A-Za-z0-9_.-]*){1,15}\Z")
DEVICE_ID_RE = re.compile(r"[a-z0-9][a-z0-9-]{0,63}\Z")
API_RE = re.compile(r"[0-9]{2,3}\Z")
UPLOAD_STEP_RE = re.compile(r"[^\x00-\x1f\x7f]{1,200}\Z")
JUNIT_FILE_RE = re.compile(r"TEST-[A-Za-z0-9_.$-]+\.xml\Z")
DEBUG_SUBJECT = "ci-debug-subject.json"
DEBUG_APKS = {
    "debug/app-debug.apk": "debug/app-debug.apk",
    "androidTest/debug/app-debug-androidTest.apk": "androidTest/debug/app-debug-androidTest.apk",
}
DEBUG_ENTRIES = frozenset(DEBUG_APKS) | {DEBUG_SUBJECT}
UI_XML = "TEST-ui-smoke.xml"
UI_CONTRACT = "method-contract.json"
UI_DEVICE_INFO = "device-info.json"
UI_STATUS = "status.json"
UI_PREFLIGHT_RE = re.compile(r"emulator-preflight-([A-Za-z0-9_.-]{1,100})-attempt1\.json\Z")
UI_PREFLIGHT_KEYS = frozenset((
    "schema", "preflight_only", "device_checks", "merge_authorized", "retries",
    "serial", "expected_api", "observed_api", "preflight_attempt", "sha", "run",
    "run_attempt", "expected_abi", "observed_abi", "preflight", "category",
    "phase", "rc",
))
UI_STATUS_KEYS = frozenset((
    "counts_known", "evidence_valid", "device_id", "label", "api", "result",
    "infra_reason", "failure_classification", "device_execution",
    "automatic_test_retry", "tests", "failures", "errors", "skipped",
    "duration_seconds", "executed", "skipped_methods", "strict_skip_contract",
    "instrumentation_exit", "hiwear_ime_host_exit",
    "device", "screenshots", "diff", "run_url", "commit", "generated_at",
))
# Trusted standard UI device matrix (mirrors scripts/ui/prepare-matrix.py DEVICES and
# scripts/ui/contracts/standard.py LANES; kept here so artifact reporting code cannot
# redefine its own device identity/ABI/shape expectations).
TRUSTED_DEVICES = {
    "round-watch": {
        "api": "30", "target": "android-wear", "arch": "x86", "abi": "x86",
        "profile": "wearos_small_round", "round": "1", "shape": "round",
        "avd": "round-watch", "label": "圆屏手表", "watch": True,
    },
    "square-watch": {
        "api": "30", "target": "android-wear", "arch": "x86", "abi": "x86",
        "profile": "wearos_square", "round": "0", "shape": "square",
        "avd": "square-watch", "label": "方屏手表", "watch": True,
    },
    "small-phone": {
        "api": "26", "target": "default", "arch": "x86", "abi": "x86",
        "profile": "Nexus One", "round": "0", "shape": "phone-small",
        "avd": "small-phone", "label": "小屏手机", "watch": False,
    },
    "standard-phone": {
        "api": "29", "target": "default", "arch": "x86", "abi": "x86",
        "profile": "pixel_2", "round": "0", "shape": "phone-standard",
        "avd": "standard-phone", "label": "标准手机", "watch": False,
    },
}
WM_SIZE_RE = re.compile(r"Physical size: ([1-9][0-9]*)x([1-9][0-9]*)\Z")
WM_DENSITY_RE = re.compile(r"Physical density: [1-9][0-9]*\Z")

CHECKOUT_STEP = "检出代码"
CHECK_ENV_MARKER = "环境可用。下一步：scripts/check-repo.sh 检查仓库规范。"
CHECK_SCRIPT_CONTRACT = (
    ("./scripts/check-env.sh", CHECK_ENV_MARKER),
    ("./scripts/check-repo.sh", "仓库规范检查通过。"),
    ("./scripts/check-links.sh", "相对链接检查通过。"),
    ("./scripts/validate-ci.sh", "CI 配置静态检查通过。"),
    ("./scripts/check-tests.sh", "测试体系不变量检查通过。"),
)
CHECKS_UNITTEST_CMD = "python3 -B -m unittest discover -s scripts/ui -p 'test_*.py'"
MAX_LOG_SIZE = 32 * 1024 * 1024
ANSI_ESCAPE_RE = re.compile(r"\x1b\[[0-9;?]*[A-Za-z]")
LOG_LINE_RE = re.compile(r"^(\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?Z) (.*)$")
ADAPTER_SPEC_KEYS = {
    "junit_xml": "adapter artifact_name role entry_prefix upload_step inventory_path",
    "debug_pair": "adapter artifact_name role upload_step",
    "device_report": (
        "adapter artifact_prefix device_id api contract_path upload_step "
        "preflight_role junit_role"
    ),
    "checks_job": "adapter role required_step",
}
ADAPTER_NAMES = tuple(sorted(ADAPTER_SPEC_KEYS))


class AdapterError(ValueError):
    """Fixed, non-secret reason for an invalid or untrusted artifact."""


def _require(ok, reason):
    if not ok:
        raise AdapterError(reason)


def _exact(obj, keys):
    _require(type(obj) is dict and set(obj) == set(keys.split()), "unexpected-schema")


def _safe_relative_path(value):
    return (
        type(value) is str
        and len(value) <= 200
        and TRUSTED_PATH_RE.fullmatch(value) is not None
        and ".." not in value.split("/")
        and "%" not in value
        and value.endswith(".json")
    )


def validate_adapter_config(cfg):
    _require(type(cfg) is dict and type(cfg.get("adapter")) is str, "invalid-adapter-config")
    kind = cfg["adapter"]
    _require(kind in ADAPTER_SPEC_KEYS, "unknown-adapter")
    _exact(cfg, ADAPTER_SPEC_KEYS[kind])
    if kind == "checks_job":
        _require(type(cfg["role"]) is str and ROLE_RE.fullmatch(cfg["role"]) is not None, "invalid-adapter-role")
        _require(
            type(cfg["required_step"]) is str
            and UPLOAD_STEP_RE.fullmatch(cfg["required_step"]) is not None
            and cfg["required_step"] == cfg["required_step"].strip(),
            "invalid-required-step",
        )
        return cfg
    _require(
        type(cfg["upload_step"]) is str
        and UPLOAD_STEP_RE.fullmatch(cfg["upload_step"]) is not None
        and cfg["upload_step"] == cfg["upload_step"].strip(),
        "invalid-upload-step",
    )
    if kind in ("junit_xml", "debug_pair"):
        _require(
            type(cfg["artifact_name"]) is str and ARTIFACT_NAME_RE.fullmatch(cfg["artifact_name"]) is not None,
            "invalid-artifact-name",
        )
        _require(type(cfg["role"]) is str and ROLE_RE.fullmatch(cfg["role"]) is not None, "invalid-adapter-role")
    if kind == "junit_xml":
        prefix = cfg["entry_prefix"]
        _require(
            type(prefix) is str
            and len(prefix) <= 256
            and ENTRY_PREFIX_RE.fullmatch(prefix) is not None
            and ".." not in prefix.split("/")
            and "%" not in prefix,
            "invalid-entry-prefix",
        )
        _require(_safe_relative_path(cfg["inventory_path"]), "invalid-inventory-path")
    if kind == "device_report":
        _require(
            type(cfg["artifact_prefix"]) is str
            and len(cfg["artifact_prefix"]) <= 150
            and ARTIFACT_PREFIX_RE.fullmatch(cfg["artifact_prefix"]) is not None,
            "invalid-artifact-prefix",
        )
        _require(
            type(cfg["device_id"]) is str and DEVICE_ID_RE.fullmatch(cfg["device_id"]) is not None,
            "invalid-device-id",
        )
        _require(type(cfg["api"]) is str and API_RE.fullmatch(cfg["api"]) is not None, "invalid-api")
        _require(_safe_relative_path(cfg["contract_path"]), "invalid-contract-path")
        for key in ("preflight_role", "junit_role"):
            _require(type(cfg[key]) is str and ROLE_RE.fullmatch(cfg[key]) is not None, "invalid-adapter-role")
        _require(cfg["preflight_role"] != cfg["junit_role"], "duplicate-adapter-role")
        matrix = TRUSTED_DEVICES.get(cfg["device_id"])
        _require(matrix is not None, "unknown-device-id")
        _require(cfg["api"] == matrix["api"], "device-api-matrix-mismatch")
        _require(cfg["artifact_prefix"] == f"ui-report-{cfg['device_id']}-api{cfg['api']}-",
                 "device-prefix-matrix-mismatch")
        _require(cfg["contract_path"] == f"scripts/ui/contracts/{cfg['device_id']}-api{cfg['api']}.json",
                 "device-contract-matrix-mismatch")
    return cfg


def adapter_roles(cfg):
    validate_adapter_config(cfg)
    if cfg["adapter"] == "device_report":
        return [cfg["preflight_role"], cfg["junit_role"]]
    return [cfg["role"]]


def adapter_artifact_name(cfg, ctx):
    validate_adapter_config(cfg)
    if cfg["adapter"] == "checks_job":
        return None
    if cfg["adapter"] == "device_report":
        return cfg["artifact_prefix"] + str(ctx["run_number"])
    return cfg["artifact_name"]


def adapter_trusted_path(cfg):
    validate_adapter_config(cfg)
    if cfg["adapter"] == "junit_xml":
        return cfg["inventory_path"]
    if cfg["adapter"] == "device_report":
        return cfg["contract_path"]
    return None


def parse_zip_archive(raw, expected_size, expected_sha256):
    """Verify archive bytes then read bounded regular members into memory."""
    _require(type(raw) is bytes and 0 < len(raw) <= MAX_ARTIFACT_SIZE, "invalid-artifact-archive-size")
    _require(len(raw) == expected_size, "artifact-archive-size-mismatch")
    _require(hashlib.sha256(raw).hexdigest() == expected_sha256, "artifact-archive-digest-mismatch")
    entries = {}
    try:
        with zipfile.ZipFile(io.BytesIO(raw)) as z:
            infos = z.infolist()
            _require(0 < len(infos) <= MAX_ENTRIES, "artifact-archive-entry-count")
            total = 0
            for info in infos:
                name = info.filename
                _require(
                    type(name) is str
                    and name == info.orig_filename
                    and 1 <= len(name) <= 300
                    and ENTRY_NAME_RE.fullmatch(name) is not None
                    and ".." not in name.split("/")
                    and not name.startswith("/"),
                    "unsafe-archive-entry-name",
                )
                _require(not info.is_dir() and name not in entries, "duplicate-or-directory-entry")
                mode = stat.S_IFMT(info.external_attr >> 16)
                _require(
                    mode in (0, stat.S_IFREG)
                    and not (info.external_attr & 0x10)
                    and not (info.flag_bits & 1),
                    "unsupported-archive-entry-type",
                )
                _require(0 <= info.file_size <= MAX_ENTRY_SIZE, "oversize-archive-entry")
                total += info.file_size
                _require(total <= MAX_TOTAL_UNCOMPRESSED, "oversize-archive-uncompressed")
                with z.open(info) as fp:
                    data = fp.read(info.file_size + 1)
                _require(len(data) == info.file_size, "truncated-archive-entry")
                entries[name] = data
    except zipfile.BadZipFile:
        raise AdapterError("invalid-zip-archive") from None
    except (OSError, ValueError, RuntimeError, EOFError):
        raise AdapterError("invalid-zip-archive") from None
    return entries


def _expect_artifact_context(ctx):
    _exact(ctx, "check_id artifact_name artifact_id run_id run_attempt job_id run_number candidate")


def _utf8_roundtrip(raw, reason):
    try:
        text = raw.decode("utf-8", "strict")
    except UnicodeDecodeError:
        raise AdapterError(reason) from None
    _require(text.encode("utf-8") == raw, reason)
    return text


def _strict_json(raw):
    def pairs(items):
        out = {}
        for key, value in items:
            _require(key not in out, "duplicate-json-key")
            out[key] = value
        return out

    def invalid_constant(_):
        raise AdapterError("invalid-json-number")

    try:
        return json.loads(raw.decode("utf-8", "strict"), object_pairs_hook=pairs, parse_constant=invalid_constant)
    except AdapterError:
        raise
    except (ValueError, UnicodeDecodeError, RecursionError):
        raise AdapterError("invalid-json") from None


def _trusted_bytes(trusted_files, path):
    _require(type(trusted_files) is dict and path in trusted_files, "missing-trusted-file")
    raw = trusted_files[path]
    _require(type(raw) is bytes and 0 < len(raw) <= MAX_TRUSTED_FILE_BYTES, "invalid-trusted-file")
    return raw


def _check_contract(cases, contract_bytes, failure_reason):
    with tempfile.TemporaryDirectory(prefix="ci21-contract-") as tmp:
        path = Path(tmp) / "contract.json"
        path.write_bytes(contract_bytes)
        args = types.SimpleNamespace(expect_method=[], contract=path, required=True)
        try:
            je.check_contract(cases, args)
        except je.EvidenceError:
            raise AdapterError(failure_reason) from None


def _contract_required_count(contract_bytes, failure_reason):
    doc = _strict_json(contract_bytes)
    _require(
        type(doc) is dict
        and set(doc) == {"version", "required_methods", "allowed_skips"}
        and doc["version"] == 1
        and type(doc["required_methods"]) is list,
        failure_reason,
    )
    return len(doc["required_methods"])


def _junit_result(entries, cfg, ctx, trusted_files):
    prefix = cfg["entry_prefix"]
    xml_names = []
    for name in sorted(entries):
        if name.startswith(prefix) and name.endswith(".xml"):
            rel = name[len(prefix):]
            _require(JUNIT_FILE_RE.fullmatch(rel) is not None, "unexpected-junit-entry")
            xml_names.append(name)
    _require(bool(xml_names), "no-junit-xml-entries")
    _require(len(xml_names) <= MAX_XML_FILES, "too-many-junit-xml-entries")
    total_bytes = 0
    texts = {}
    for name in xml_names:
        data = entries[name]
        _require(len(data) <= MAX_XML_FILE_BYTES, "oversize-junit-xml-entry")
        total_bytes += len(data)
        _require(total_bytes <= MAX_XML_TOTAL_BYTES, "oversize-junit-xml-total")
        upper = data[:4096].upper()
        _require(b"<!DOCTYPE" not in upper and b"<!ENTITY" not in upper, "doctype-forbidden")
        texts[name] = _utf8_roundtrip(data, "junit-xml-not-utf8")
    contract_bytes = _trusted_bytes(trusted_files, cfg["inventory_path"])
    required_count = _contract_required_count(contract_bytes, "invalid-junit-inventory")
    with tempfile.TemporaryDirectory(prefix="ci21-junit-") as tmp:
        paths = []
        for i, name in enumerate(xml_names):
            path = Path(tmp) / f"{i:04d}.xml"
            path.write_bytes(entries[name])
            paths.append(path)
        try:
            cases, elapsed = je.read_reports(paths)
        except je.EvidenceError:
            raise AdapterError("invalid-junit-evidence") from None
    _require(bool(cases), "empty-junit-evidence")
    counts = {"PASS": 0, "FAIL": 0, "ERROR": 0, "SKIP": 0}
    for case in cases.values():
        counts[case.status] = counts.get(case.status, 0) + 1
    _require(counts["PASS"] == len(cases), "junit-not-all-pass")
    _check_contract(cases, contract_bytes, "junit-contract-failed")
    evidence = []
    for i, name in enumerate(xml_names):
        role = cfg["role"] if i == 0 else f"{cfg['role']}__{i + 1:03d}"
        evidence.append({
            "role": role,
            "entry_path": name,
            "content_type": "application/xml",
            "content_text": texts[name],
        })
    summary = {
        "adapter": "junit_xml",
        "artifact_name": ctx["artifact_name"],
        "artifact_id": ctx["artifact_id"],
        "xml_files": len(xml_names),
        "cases": len(cases),
        "passed": counts["PASS"],
        "failed": counts["FAIL"] + counts["ERROR"],
        "skipped": counts["SKIP"],
        "required_methods": required_count,
        "elapsed_seconds": round(float(elapsed), 3),
    }
    return {"evidence": evidence, "binding": None, "summary": summary}


def _debug_pair_result(entries, cfg, ctx):
    _require(set(entries) == set(DEBUG_ENTRIES), "unexpected-debug-pair-entries")
    subject_raw = entries[DEBUG_SUBJECT]
    _require(0 < len(subject_raw) <= MAX_SUBJECT_BYTES, "invalid-subject-size")
    subject = _strict_json(subject_raw)
    _exact(subject, "schema sha tree run_id attempt sha256")
    _require(type(subject["schema"]) is int and subject["schema"] == 1, "unsupported-subject-schema")
    _require(type(subject["sha"]) is str and H40.fullmatch(subject["sha"]) is not None, "invalid-subject-sha")
    _require(type(subject["tree"]) is str and H40.fullmatch(subject["tree"]) is not None, "invalid-subject-tree")
    cand = ctx["candidate"]
    _require(
        subject["sha"] == cand["merge"] and subject["tree"] == cand["tree"],
        "subject-candidate-identity-mismatch",
    )
    _require(
        subject["run_id"] == str(ctx["run_id"]) and subject["attempt"] == str(ctx["run_attempt"]),
        "subject-run-identity-mismatch",
    )
    sha_map = subject["sha256"]
    _exact(sha_map, "debug/app-debug.apk androidTest/debug/app-debug-androidTest.apk")
    for name in sorted(DEBUG_APKS):
        declared = sha_map[name]
        _require(type(declared) is str and H64.fullmatch(declared) is not None, "invalid-subject-apk-digest")
        _require(hashlib.sha256(entries[name]).hexdigest() == declared, "subject-apk-digest-mismatch")
    _require(sha_map["debug/app-debug.apk"] != sha_map["androidTest/debug/app-debug-androidTest.apk"],
             "duplicate-subject-apk-digest")
    subject_text = _utf8_roundtrip(subject_raw, "subject-not-utf8")
    evidence = [{
        "role": cfg["role"],
        "entry_path": DEBUG_SUBJECT,
        "content_type": "application/json",
        "content_text": subject_text,
    }]
    binding = {
        "merge": cand["merge"],
        "tree": cand["tree"],
        "run_id": ctx["run_id"],
        "run_attempt": ctx["run_attempt"],
        "job_id": ctx["job_id"],
        "subject_entry": DEBUG_SUBJECT,
    }
    summary = {
        "adapter": "debug_pair",
        "artifact_name": ctx["artifact_name"],
        "artifact_id": ctx["artifact_id"],
        "subject_entry": DEBUG_SUBJECT,
        "apk_sha256": dict(sha_map),
        "limitation": "archive-membership-and-subject-apk-digest-only; no Android signer/ABI re-check",
    }
    return {"evidence": evidence, "binding": binding, "summary": summary}


def _iso_timestamp(value, reason):
    _require(type(value) is str and 1 <= len(value) <= 64, reason)
    try:
        parsed = datetime.fromisoformat(value.replace("Z", "+00:00"))
    except ValueError:
        raise AdapterError(reason) from None
    _require(parsed.tzinfo is not None, reason)
    return parsed


def _device_report_result(entries, cfg, ctx, trusted_files):
    for member in (UI_XML, UI_CONTRACT, UI_DEVICE_INFO, UI_STATUS):
        _require(member in entries, "missing-device-report-member")
    preflight_names = [n for n in sorted(entries) if n.startswith("emulator-preflight-")]
    _require(len(preflight_names) == 1, "missing-or-ambiguous-preflight")
    preflight_name = preflight_names[0]
    match = UI_PREFLIGHT_RE.fullmatch(preflight_name)
    _require(match is not None, "invalid-preflight-filename")
    serial = match.group(1)

    contract_bytes = _trusted_bytes(trusted_files, cfg["contract_path"])
    artifact_contract = _strict_json(entries[UI_CONTRACT])
    trusted_contract = _strict_json(contract_bytes)
    _require(
        json.dumps(artifact_contract, sort_keys=True, separators=(",", ":"), ensure_ascii=True)
        == json.dumps(trusted_contract, sort_keys=True, separators=(",", ":"), ensure_ascii=True),
        "device-contract-mismatch",
    )

    matrix = TRUSTED_DEVICES[cfg["device_id"]]
    device_info = _strict_json(entries[UI_DEVICE_INFO])
    _require(type(device_info) is dict, "invalid-device-info")
    _require(
        device_info.get("device_id") == cfg["device_id"]
        and device_info.get("label") == matrix["label"]
        and device_info.get("avd") == matrix["avd"]
        and device_info.get("api") == matrix["api"]
        and device_info.get("sdk") == matrix["api"]
        and device_info.get("target") == matrix["target"]
        and device_info.get("arch") == matrix["arch"]
        and device_info.get("profile") == matrix["profile"]
        and device_info.get("round") == matrix["round"],
        "device-info-matrix-mismatch",
    )
    characteristics = device_info.get("characteristics")
    _require(type(characteristics) is str, "device-info-matrix-mismatch")
    is_watch = "watch" in characteristics.split(",")
    _require(is_watch is matrix["watch"], "device-shape-matrix-mismatch")
    wm_match = WM_SIZE_RE.fullmatch(device_info.get("wm_size") or "") if type(device_info.get("wm_size")) is str else None
    _require(wm_match is not None, "device-shape-matrix-mismatch")
    width, height = int(wm_match.group(1)), int(wm_match.group(2))
    if matrix["shape"] in ("round", "square"):
        _require(width == height, "device-shape-matrix-mismatch")
    else:
        _require(width != height, "device-shape-matrix-mismatch")
    _require(
        type(device_info.get("wm_density")) is str
        and WM_DENSITY_RE.fullmatch(device_info["wm_density"]) is not None,
        "device-info-matrix-mismatch",
    )
    _require(device_info.get("user_rotation") in ("null", "0"), "device-shape-matrix-mismatch")

    preflight = _strict_json(entries[preflight_name])
    _require(type(preflight) is dict and set(preflight) == UI_PREFLIGHT_KEYS, "invalid-preflight-schema")
    cand = ctx["candidate"]
    _require(
        type(preflight["schema"]) is int and preflight["schema"] == 1
        and type(preflight["preflight_only"]) is bool
        and preflight["preflight_only"] is True
        and preflight["device_checks"] == "NOT_RUN"
        and preflight["merge_authorized"] is False
        and type(preflight["retries"]) is list and preflight["retries"] == []
        and preflight["serial"] == serial
        and preflight["preflight_attempt"] == "1"
        and type(preflight["sha"]) is str and preflight["sha"] == cand["merge"]
        and preflight["run"] == str(ctx["run_id"])
        and preflight["run_attempt"] == str(ctx["run_attempt"])
        and preflight["preflight"] == "READY_FOR_FENCE"
        and preflight["category"] == "NONE"
        and preflight["phase"] == "complete"
        and type(preflight["rc"]) is int and preflight["rc"] == 0,
        "preflight-receipt-mismatch",
    )
    _require(
        preflight["expected_api"] == matrix["api"] and preflight["observed_api"] == matrix["api"],
        "preflight-api-mismatch",
    )
    _require(
        type(preflight["expected_abi"]) is str
        and type(preflight["observed_abi"]) is str
        and preflight["expected_abi"] == matrix["abi"]
        and preflight["observed_abi"] == matrix["abi"],
        "preflight-abi-mismatch",
    )

    status = _strict_json(entries[UI_STATUS])
    _require(type(status) is dict and set(status) == UI_STATUS_KEYS, "invalid-status-schema")
    _require(
        status["counts_known"] is True
        and status["evidence_valid"] is True
        and status["result"] == "PASS"
        and status["failure_classification"] == "COMPLETE"
        and status["device_execution"] == "EXECUTED"
        and status["automatic_test_retry"] is False
        and status["device_id"] == cfg["device_id"]
        and status["api"] == cfg["api"]
        and status["commit"] == cand["merge"]
        and status["run_url"] == f"https://github.com/{cand['repository']}/actions/runs/{ctx['run_id']}"
        and status["failures"] == 0
        and status["errors"] == 0
        and status["strict_skip_contract"] is True
        and status["instrumentation_exit"] == 0
        and status["hiwear_ime_host_exit"] == 0
        and status["infra_reason"] == ""
        and status["device"] == device_info
        and type(status["tests"]) is int and status["tests"] > 0
        and type(status["skipped"]) is int and 0 <= status["skipped"] <= status["tests"]
        and type(status["executed"]) is int and status["executed"] == status["tests"] - status["skipped"]
        and type(status["skipped_methods"]) is list
        and type(status["duration_seconds"]) in (int, float)
        and not isinstance(status["duration_seconds"], bool) and status["duration_seconds"] >= 0
        and type(status["screenshots"]) is list and all(type(x) is str for x in status["screenshots"])
        and type(status["diff"]) is dict
        and type(status["label"]) is str,
        "status-report-not-complete-pass",
    )
    _iso_timestamp(status["generated_at"], "invalid-status-generated-at")

    xml_raw = entries[UI_XML]
    _require(0 < len(xml_raw) <= MAX_XML_FILE_BYTES, "oversize-ui-junit-xml")
    upper = xml_raw[:4096].upper()
    _require(b"<!DOCTYPE" not in upper and b"<!ENTITY" not in upper, "doctype-forbidden")
    xml_text = _utf8_roundtrip(xml_raw, "ui-junit-not-utf8")
    with tempfile.TemporaryDirectory(prefix="ci21-device-") as tmp:
        xml_path = Path(tmp) / UI_XML
        xml_path.write_bytes(xml_raw)
        try:
            cases, elapsed = je.read_reports([xml_path])
        except je.EvidenceError:
            raise AdapterError("invalid-ui-junit-evidence") from None
    _require(bool(cases), "empty-ui-junit-evidence")
    counts = {"PASS": 0, "FAIL": 0, "ERROR": 0, "SKIP": 0}
    for case in cases.values():
        counts[case.status] = counts.get(case.status, 0) + 1
    _require(counts["FAIL"] == 0 and counts["ERROR"] == 0, "ui-junit-has-failures")
    _check_contract(cases, contract_bytes, "ui-contract-failed")
    skipped_ids = sorted(c.id for c in cases.values() if c.status == "SKIP")
    _require(status["skipped_methods"] == skipped_ids, "skipped-methods-mismatch")
    _require(
        status["tests"] == len(cases)
        and status["skipped"] == counts["SKIP"]
        and status["executed"] == len(cases) - counts["SKIP"],
        "status-junit-count-mismatch",
    )
    preflight_text = _utf8_roundtrip(entries[preflight_name], "preflight-not-utf8")
    evidence = [
        {
            "role": cfg["preflight_role"],
            "entry_path": preflight_name,
            "content_type": "application/json",
            "content_text": preflight_text,
        },
        {
            "role": cfg["junit_role"],
            "entry_path": UI_XML,
            "content_type": "application/xml",
            "content_text": xml_text,
        },
    ]
    binding = {
        "merge": cand["merge"],
        "tree": cand["tree"],
        "run_id": ctx["run_id"],
        "run_attempt": ctx["run_attempt"],
        "job_id": ctx["job_id"],
        "subject_entry": UI_STATUS,
    }
    summary = {
        "adapter": "device_report",
        "artifact_name": ctx["artifact_name"],
        "artifact_id": ctx["artifact_id"],
        "device_id": cfg["device_id"],
        "api": cfg["api"],
        "preflight_file": preflight_name,
        "xml_tests": len(cases),
        "passed": counts["PASS"],
        "skipped": counts["SKIP"],
        "skipped_methods": skipped_ids,
        "elapsed_seconds": round(float(elapsed), 3),
        "contract_sha256": hashlib.sha256(contract_bytes).hexdigest(),
    }
    return {"evidence": evidence, "binding": binding, "summary": summary}


def decode_job_log(raw):
    _require(type(raw) is bytes and 0 < len(raw) <= MAX_LOG_SIZE, "invalid-job-log-size")
    try:
        text = raw.decode("utf-8", "strict")
    except UnicodeDecodeError:
        raise AdapterError("job-log-not-utf8") from None
    _require(text.encode("utf-8") == raw, "job-log-not-utf8")
    return text


def parse_job_log(raw):
    text = decode_job_log(raw)
    lines = []
    for raw_line in text.splitlines():
        line = ANSI_ESCAPE_RE.sub("", raw_line.rstrip("\r"))
        match = LOG_LINE_RE.match(line)
        if not match:
            continue
        try:
            ts = datetime.fromisoformat(match.group(1).replace("Z", "+00:00"))
        except ValueError:
            continue
        lines.append((ts.replace(microsecond=0), match.group(2)))
    _require(bool(lines), "job-log-has-no-timestamped-lines")
    return text, lines


def _parse_step_window(step, missing_reason, order_reason):
    _require(type(step) is dict, missing_reason)
    _require(
        step.get("status") == "completed" and step.get("conclusion") == "success",
        "step-not-successful",
    )
    start_s, end_s = step.get("started_at"), step.get("completed_at")
    _require(type(start_s) is str and type(end_s) is str, missing_reason)
    try:
        start = datetime.fromisoformat(start_s.replace("Z", "+00:00"))
        end = datetime.fromisoformat(end_s.replace("Z", "+00:00"))
    except ValueError:
        raise AdapterError(missing_reason) from None
    _require(start.tzinfo is not None and end.tzinfo is not None and start <= end, order_reason)
    return start, end


def _lines_between(lines, start, end):
    return [content for ts, content in lines if start <= ts <= end]


def verify_checkout_log(raw_log, job, candidate, run_id, run_attempt):
    """Require the exact job log's checkout step to prove the PR merge SHA was checked out."""
    _text, lines = parse_job_log(raw_log)
    steps = job.get("steps")
    _require(type(steps) is list and steps, "malformed-job-steps")
    checkouts = [st for st in steps if type(st) is dict and st.get("name") == CHECKOUT_STEP]
    _require(len(checkouts) == 1, "checkout-step-missing-or-ambiguous")
    step_start, step_end = _parse_step_window(
        checkouts[0], "malformed-checkout-step-time", "invalid-checkout-step-time-order"
    )
    inside = _lines_between(lines, step_start, step_end)
    _require(bool(inside), "checkout-step-log-empty")
    pr = candidate["pr"]
    merge = candidate["merge"]
    refs_query = f"refs/remotes/pull/{pr}/merge"
    refs_short = f"refs/pull/{pr}/merge"
    commands = [
        ln for ln in inside
        if "git checkout" in ln and (refs_query in ln or refs_short in ln)
    ]
    _require(bool(commands), "checkout-log-missing-command")
    shas = set()
    for ln in inside:
        for m in re.finditer(r"\+([0-9a-f]{40}):refs/remotes/pull/%d/merge\b" % pr, ln):
            shas.add(m.group(1))
        for m in re.finditer(r"\[new ref\]\s+([0-9a-f]{40}) -> pull/%d/merge\b" % pr, ln):
            shas.add(m.group(1))
    _require(bool(shas), "checkout-log-missing-merge-sha")
    _require(shas == {merge}, "checkout-log-wrong-merge-sha")
    heads = []
    for ln in inside:
        for m in re.finditer(r"HEAD is now at ([0-9a-f]{7,40})\b", ln):
            heads.append(m.group(1))
    _require(bool(heads) and all(merge.startswith(h) for h in heads), "checkout-log-head-mismatch")
    verify_log_end_identity(raw_log, candidate)
    return {
        "merge": merge,
        "tree": candidate["tree"],
        "run_id": run_id,
        "run_attempt": run_attempt,
        "job_id": job["id"],
        "subject_entry": "job-log:checkout",
    }


def verify_upload_log(raw_log, artifact, artifact_name, job, upload_step):
    """Bind artifact ID/digest/size to the exact job's upload-step log lines and time window."""
    _text, lines = parse_job_log(raw_log)
    steps = job.get("steps")
    _require(type(steps) is list and steps, "malformed-job-steps")
    matches = [st for st in steps if type(st) is dict and st.get("name") == upload_step]
    _require(len(matches) == 1, "missing-or-ambiguous-upload-step")
    step_start, step_end = _parse_step_window(
        matches[0], "malformed-upload-step-time", "invalid-upload-step-time-order"
    )
    inside = _lines_between(lines, step_start, step_end)
    aid = str(artifact["id"])
    digest = artifact["digest"].split(":")[1]
    size = artifact["size_in_bytes"]
    ids, digests, uploaded, finals = set(), set(), set(), set()
    pattern_id = re.compile(
        r"Artifact\s+" + re.escape(artifact_name) + r"(?:\.zip)?\b.*Artifact ID(?:\s+is)?\s+(\d+)"
    )
    for ln in inside:
        for m in pattern_id.finditer(ln):
            ids.add(m.group(1))
        for m in re.finditer(r"SHA256 digest of uploaded artifact zip is ([0-9a-f]{64})", ln):
            digests.add(m.group(1))
        for m in re.finditer(r"Uploaded bytes (\d+)", ln):
            uploaded.add(int(m.group(1)))
        for m in re.finditer(r"Final size is (\d+) bytes", ln):
            finals.add(int(m.group(1)))
    _require(ids == {aid}, "upload-log-artifact-id-mismatch")
    _require(digests == {digest}, "upload-log-digest-mismatch")
    # upload-artifact logs cumulative chunk progress ("Uploaded bytes N"); the final
    # cumulative value and the explicit final size must both equal the artifact size.
    _require(finals == {size}, "upload-log-size-mismatch")
    _require(bool(uploaded) and size in uploaded and all(v <= size for v in uploaded),
             "upload-log-size-mismatch")
    return True


def verify_log_end_identity(raw_log, candidate):
    """Reject any whole-log indication that the checkout ended on another ref/tree."""
    _text, lines = parse_job_log(raw_log)
    merge = candidate["merge"]
    pr = candidate["pr"]
    pull_ref = f"refs/remotes/pull/{pr}/merge"
    pull_ref_short = f"refs/pull/{pr}/merge"
    for _ts, content in lines:
        for m in re.finditer(r"HEAD is now at ([0-9a-f]{7,40})\b", content):
            _require(merge.startswith(m.group(1)), "log-head-changed-from-merge")
        _require(
            re.search(r"Switched to (?:a new )?branch|Previous HEAD position was", content) is None,
            "log-branch-change-observed",
        )
        if "[command]" in content and re.search(r"\bgit\s+(?:checkout|switch)\b", content) is not None:
            _require(
                pull_ref in content or pull_ref_short in content,
                "log-git-checkout-different-ref",
            )
        if "[command]" in content and re.search(r"\bgit\s+reset\s+--(?:hard|merge)\b", content):
            raise AdapterError("log-hard-reset-observed")
    return True


def _ordered_marker_lines(inside, required_pairs):
    """GitHub echoes the whole run block first, then outputs; require commands
    before their own completion markers and markers in script order."""
    positions = []
    prev_marker = -1
    for cmd, marker in required_pairs:
        cmd_idxs = [i for i, content in enumerate(inside) if content.strip() == cmd]
        _require(cmd_idxs, "check-script-command-missing")
        cmd_idx = cmd_idxs[0]
        marker_idxs = [
            i for i, content in enumerate(inside)
            if i > cmd_idx and i > prev_marker and content.strip() == marker
        ]
        _require(marker_idxs, "check-script-completion-missing")
        idx = marker_idxs[0]
        positions.append((cmd, idx))
        prev_marker = idx
    return positions


def checks_job_result(raw_log, cfg, ctx, job):
    validate_adapter_config(cfg)
    _require(cfg["adapter"] == "checks_job", "wrong-adapter-kind")
    text, lines = parse_job_log(raw_log)
    verify_log_end_identity(raw_log, ctx["candidate"])
    steps = job.get("steps")
    _require(type(steps) is list and steps, "malformed-job-steps")
    matches = [st for st in steps if type(st) is dict and st.get("name") == cfg["required_step"]]
    _require(len(matches) == 1, "missing-or-ambiguous-required-step")
    start, end = _parse_step_window(
        matches[0], "malformed-required-step-time", "invalid-required-step-time-order"
    )
    inside = _lines_between(lines, start, end)
    _require(bool(inside), "required-step-log-empty")
    _ordered_marker_lines(inside, CHECK_SCRIPT_CONTRACT)
    last_marker = max(
        i for i, content in enumerate(inside)
        if content.strip() == CHECK_SCRIPT_CONTRACT[-1][1]
    )
    unit_cmd_idx = None
    for i, content in enumerate(inside):
        if CHECKS_UNITTEST_CMD in content:
            unit_cmd_idx = i
            break
    _require(unit_cmd_idx is not None, "check-unittest-command-missing")
    ran = []
    for i, content in enumerate(inside):
        if i <= unit_cmd_idx or i <= last_marker:
            continue
        m = re.fullmatch(r"Ran (\d+) tests? in [0-9.]+s", content.strip())
        if m:
            ran.append((i, int(m.group(1))))
    _require(bool(ran) and ran[-1][1] > 0, "check-unittest-result-missing")
    ran_idx, ran_count = ran[-1]
    ok_idx = None
    for i, content in enumerate(inside):
        if i > ran_idx and content.strip() == "OK":
            ok_idx = i
            break
    _require(ok_idx is not None, "check-unittest-not-ok")
    evidence = [{
        "role": cfg["role"],
        "entry_path": "job-log.txt",
        "content_type": "text/plain",
        "content_text": text,
        "source_kind": "job_log",
    }]
    summary = {
        "adapter": "checks_job",
        "artifact_name": "job-log",
        "producer_job_id": ctx["job_id"],
        "required_step": cfg["required_step"],
        "required_step_lines": len(inside),
        "scripts_verified": len(CHECK_SCRIPT_CONTRACT) + 1,
        "ui_unit_tests_passed": ran_count,
    }
    return {"evidence": evidence, "binding": None, "summary": summary}


RUNNERS = {
    "junit_xml": _junit_result,
    "debug_pair": _debug_pair_result,
    "device_report": _device_report_result,
}


def run_adapter(cfg, entries, ctx, trusted_files=None):
    validate_adapter_config(cfg)
    _expect_artifact_context(ctx)
    _require(ctx["artifact_name"] == adapter_artifact_name(cfg, ctx), "artifact-name-binding-mismatch")
    fn = RUNNERS[cfg["adapter"]]
    if cfg["adapter"] in ("junit_xml", "device_report"):
        result = fn(entries, cfg, ctx, trusted_files)
    else:
        result = fn(entries, cfg, ctx)
    binding = result.get("binding")
    if binding is not None:
        _require(
            binding.get("merge") == ctx["candidate"]["merge"]
            and binding.get("tree") == ctx["candidate"]["tree"]
            and binding.get("run_id") == ctx["run_id"]
            and binding.get("run_attempt") == ctx["run_attempt"]
            and binding.get("job_id") == ctx["job_id"],
            "adapter-binding-mismatch",
        )
    roles = [e["role"] for e in result["evidence"]]
    _require(len(set(roles)) == len(roles), "duplicate-evidence-role")
    return result
