#!/usr/bin/env python3
"""Source-bound API 30 round-watch whole-class shard planner & #371 v2 policy builder.

Key invariants:
1. Monolithic ground truth (classes, gates, required evidence, methods, required methods,
   allowed skips) is declared independently from shard definitions and cross-verified
   against actual app/src/androidTest Java sources and scripts/ui/contracts/round-watch-api30.json.
2. Whole-class partitioning only: no single test class is ever split across shards, and no
   @Test method, required method, post-gate, or raw evidence role is dropped.
3. Emits exact PR #371 (scripts/ci_verdict/sharded_verdict.py) v2 policy structures with
   unconditional require_same_pair=True and require_distinct_guests=True.
"""
import copy
import json
from pathlib import Path
import re
import sys

ROOT = Path(__file__).resolve().parents[2]
for extra in (ROOT / "scripts/ci_verdict", ROOT / "scripts/ui/contracts"):
    if str(extra) not in sys.path:
        sys.path.insert(0, str(extra))

import shadow as verdict_v1
import sharded_verdict as verdict_v2
import standard as standard_contracts

DEVICE_ID = "round-watch"
PROFILE = "wearos_small_round"
API = 30
TARGET = "android-wear"
ABI = "x86"
ROUND_FLAG = "1"
SHAPE = "round"
WORKFLOW = ".github/workflows/ci.yml"
PAIR_VARIANT = "standard-debug"
RETRY_POLICY = "pre-apk-emulator-infra"
SHARD_GROUP_ID = "round-watch-api30"
MONOLITHIC_LANE_ID = "round-watch-monolithic"

# Independent ground-truth monolithic specification for hosted PR API 30 round-watch
# (WATCH_VISUAL_AUDIT=false). NEVER derived from shard definitions.
MONOLITHIC_CLASSES = (
    "com.RobinNotBad.BiliClient.ui.UiSmokeTest",
    "com.RobinNotBad.BiliClient.ui.RoundLayoutDeviceTest",
    "com.RobinNotBad.BiliClient.ui.DanmakuRetirementDeviceTest",
    "com.RobinNotBad.BiliClient.ui.P2LifecycleDeviceTest",
    "com.RobinNotBad.BiliClient.ui.RotarySensitivityDeviceTest",
    "com.RobinNotBad.BiliClient.ui.VersionCodenameDeviceTest",
    "com.RobinNotBad.BiliClient.ui.HiwearAnnouncementDeviceTest",
    "com.RobinNotBad.BiliClient.ui.HiwearAccountDeviceTest",
    "com.RobinNotBad.BiliClient.ui.HiwearProfileLoginDeviceTest",
    "com.RobinNotBad.BiliClient.ui.BuiltinImagePickerDeviceTest",
    "com.RobinNotBad.BiliClient.ui.PlayerResumeDeviceTest",
    "com.RobinNotBad.BiliClient.ui.PlayerBatteryAudioDeviceTest",
    "com.RobinNotBad.BiliClient.ui.PlayerResourceGrowthDeviceTest",
    "com.RobinNotBad.BiliClient.ui.ShortVideoLoadDeviceTest",
    "com.RobinNotBad.BiliClient.ui.OfflineFeedPlaybackDeviceTest",
    "com.RobinNotBad.BiliClient.ui.WearEdgeMotionDeviceTest",
    "com.RobinNotBad.BiliClient.ui.UserInfoRotaryDeviceTest",
    "com.RobinNotBad.BiliClient.ui.RoundInsetLayoutLoopDeviceTest",
    "com.RobinNotBad.BiliClient.ui.PrivateNicknameDeviceTest",
    "com.RobinNotBad.BiliClient.service.DownloadDashMergeDeviceTest",
    "com.RobinNotBad.BiliClient.activity.message.PrivateMsgHistoryGestureDeviceTest",
)

# Independent ground-truth monolithic post-gates matching scripts/ui/run-on-device.sh
# for hosted PR round-watch API 30 (WATCH_VISUAL_AUDIT=false).
MONOLITHIC_GATES = (
    "cold-start",
    "junit-contract",
    "clannad-recordings",
    "watch-later-evidence",
    "menu-glyphs",
    "hiwear-ime-host",
    "hiwear-manual-frames",
    "hiwear-account-frames",
    "offline-feed-path-audit",
    "external-mp4",
)

# Independent ground-truth monolithic required raw evidence roles.
MONOLITHIC_REQUIRED_EVIDENCE = (
    "preflight_receipt",
    "guest_identity",
    "device_info",
    "junit_xml",
    "status_json",
    "cold_start_log",
    "watch_later_receipt",
    "clannad_status",
    "menu_glyphs_xml",
    "hiwear_ime_receipt",
    "hiwear_manual_receipt",
    "hiwear_account_receipt",
    "offline_feed_audit",
    "external_mp4_receipt",
)

BASE_FIXTURES = (
    "prefs-isolated",
    "cold-start",
    "offline-radio",
    "battery-unplug",
    "animator-scale-1",
)

BASE_GATES = ("cold-start", "junit-contract")
BASE_EVIDENCE = ("preflight_receipt", "guest_identity", "device_info", "junit_xml", "status_json", "cold_start_log")

# Built-in whole-class shard topologies for API 30 round-watch.
# - "3shard": aligns 1:1 with #371 R4 domain breakdown (core=64, hiwear=6, media=28; total 98).
# - "4shard": splits core along whole-class boundary (smoke=34, ui=30, hiwear=6, media=28; total 98)
#   to balance per-shard wall clock into the 10-15 min target window without splitting any class.
TOPOLOGIES = {
    "3shard": {
        "round-core": {
            "shard": "core",
            "timeout_seconds": 1050,
            "classes": (
                "com.RobinNotBad.BiliClient.ui.UiSmokeTest",
                "com.RobinNotBad.BiliClient.ui.RoundLayoutDeviceTest",
                "com.RobinNotBad.BiliClient.ui.P2LifecycleDeviceTest",
                "com.RobinNotBad.BiliClient.ui.RotarySensitivityDeviceTest",
                "com.RobinNotBad.BiliClient.ui.VersionCodenameDeviceTest",
                "com.RobinNotBad.BiliClient.ui.BuiltinImagePickerDeviceTest",
                "com.RobinNotBad.BiliClient.ui.WearEdgeMotionDeviceTest",
                "com.RobinNotBad.BiliClient.ui.UserInfoRotaryDeviceTest",
                "com.RobinNotBad.BiliClient.ui.RoundInsetLayoutLoopDeviceTest",
                "com.RobinNotBad.BiliClient.ui.PrivateNicknameDeviceTest",
                "com.RobinNotBad.BiliClient.activity.message.PrivateMsgHistoryGestureDeviceTest",
            ),
            "test_args": ("-e", "p2_fixture", "1", "-e", "shape", "round", "-e", "clannadRecord", "round-watch"),
            "fixtures": BASE_FIXTURES + ("clannad-ffprobe",),
            "gates": BASE_GATES + ("clannad-recordings", "watch-later-evidence", "menu-glyphs"),
            "required_evidence": BASE_EVIDENCE + ("watch_later_receipt", "clannad_status", "menu_glyphs_xml"),
        },
        "round-hiwear": {
            "shard": "hiwear",
            "timeout_seconds": 600,
            "classes": (
                "com.RobinNotBad.BiliClient.ui.HiwearAnnouncementDeviceTest",
                "com.RobinNotBad.BiliClient.ui.HiwearAccountDeviceTest",
                "com.RobinNotBad.BiliClient.ui.HiwearProfileLoginDeviceTest",
            ),
            "test_args": ("-e", "p2_fixture", "1", "-e", "shape", "round", "-e", "hiwearFixtureIme", "hosted-wear-30"),
            "fixtures": BASE_FIXTURES + ("hiwear-fixture-ime",),
            "gates": BASE_GATES + ("hiwear-ime-host", "hiwear-manual-frames", "hiwear-account-frames"),
            "required_evidence": BASE_EVIDENCE + (
                "hiwear_ime_receipt",
                "hiwear_manual_receipt",
                "hiwear_account_receipt",
            ),
        },
        "round-media": {
            "shard": "media",
            "timeout_seconds": 600,
            "classes": (
                "com.RobinNotBad.BiliClient.ui.DanmakuRetirementDeviceTest",
                "com.RobinNotBad.BiliClient.ui.PlayerResumeDeviceTest",
                "com.RobinNotBad.BiliClient.ui.PlayerBatteryAudioDeviceTest",
                "com.RobinNotBad.BiliClient.ui.PlayerResourceGrowthDeviceTest",
                "com.RobinNotBad.BiliClient.ui.ShortVideoLoadDeviceTest",
                "com.RobinNotBad.BiliClient.ui.OfflineFeedPlaybackDeviceTest",
                "com.RobinNotBad.BiliClient.service.DownloadDashMergeDeviceTest",
            ),
            "test_args": ("-e", "p2_fixture", "1", "-e", "shape", "round", "-e", "downloadDashFixture", "true"),
            "fixtures": BASE_FIXTURES + (
                "ffmpeg-player-fixtures",
                "ffmpeg-dash-cache-fixtures",
                "offline-feed-log-capture",
            ),
            "gates": BASE_GATES + ("offline-feed-path-audit", "external-mp4"),
            "required_evidence": BASE_EVIDENCE + ("offline_feed_audit", "external_mp4_receipt"),
        },
    },
    "4shard": {
        "round-smoke": {
            "shard": "smoke",
            "timeout_seconds": 720,
            "classes": (
                "com.RobinNotBad.BiliClient.ui.UiSmokeTest",
            ),
            "test_args": ("-e", "p2_fixture", "1", "-e", "shape", "round"),
            "fixtures": BASE_FIXTURES,
            "gates": BASE_GATES + ("watch-later-evidence", "menu-glyphs"),
            "required_evidence": BASE_EVIDENCE + ("watch_later_receipt", "menu_glyphs_xml"),
        },
        "round-ui": {
            "shard": "ui",
            "timeout_seconds": 660,
            "classes": (
                "com.RobinNotBad.BiliClient.ui.RoundLayoutDeviceTest",
                "com.RobinNotBad.BiliClient.ui.P2LifecycleDeviceTest",
                "com.RobinNotBad.BiliClient.ui.RotarySensitivityDeviceTest",
                "com.RobinNotBad.BiliClient.ui.VersionCodenameDeviceTest",
                "com.RobinNotBad.BiliClient.ui.BuiltinImagePickerDeviceTest",
                "com.RobinNotBad.BiliClient.ui.WearEdgeMotionDeviceTest",
                "com.RobinNotBad.BiliClient.ui.UserInfoRotaryDeviceTest",
                "com.RobinNotBad.BiliClient.ui.RoundInsetLayoutLoopDeviceTest",
                "com.RobinNotBad.BiliClient.ui.PrivateNicknameDeviceTest",
                "com.RobinNotBad.BiliClient.activity.message.PrivateMsgHistoryGestureDeviceTest",
            ),
            "test_args": ("-e", "p2_fixture", "1", "-e", "shape", "round", "-e", "clannadRecord", "round-watch"),
            "fixtures": BASE_FIXTURES + ("clannad-ffprobe",),
            "gates": BASE_GATES + ("clannad-recordings",),
            "required_evidence": BASE_EVIDENCE + ("clannad_status",),
        },
        "round-hiwear": {
            "shard": "hiwear",
            "timeout_seconds": 600,
            "classes": (
                "com.RobinNotBad.BiliClient.ui.HiwearAnnouncementDeviceTest",
                "com.RobinNotBad.BiliClient.ui.HiwearAccountDeviceTest",
                "com.RobinNotBad.BiliClient.ui.HiwearProfileLoginDeviceTest",
            ),
            "test_args": ("-e", "p2_fixture", "1", "-e", "shape", "round", "-e", "hiwearFixtureIme", "hosted-wear-30"),
            "fixtures": BASE_FIXTURES + ("hiwear-fixture-ime",),
            "gates": BASE_GATES + ("hiwear-ime-host", "hiwear-manual-frames", "hiwear-account-frames"),
            "required_evidence": BASE_EVIDENCE + (
                "hiwear_ime_receipt",
                "hiwear_manual_receipt",
                "hiwear_account_receipt",
            ),
        },
        "round-media": {
            "shard": "media",
            "timeout_seconds": 600,
            "classes": (
                "com.RobinNotBad.BiliClient.ui.DanmakuRetirementDeviceTest",
                "com.RobinNotBad.BiliClient.ui.PlayerResumeDeviceTest",
                "com.RobinNotBad.BiliClient.ui.PlayerBatteryAudioDeviceTest",
                "com.RobinNotBad.BiliClient.ui.PlayerResourceGrowthDeviceTest",
                "com.RobinNotBad.BiliClient.ui.ShortVideoLoadDeviceTest",
                "com.RobinNotBad.BiliClient.ui.OfflineFeedPlaybackDeviceTest",
                "com.RobinNotBad.BiliClient.service.DownloadDashMergeDeviceTest",
            ),
            "test_args": ("-e", "p2_fixture", "1", "-e", "shape", "round", "-e", "downloadDashFixture", "true"),
            "fixtures": BASE_FIXTURES + (
                "ffmpeg-player-fixtures",
                "ffmpeg-dash-cache-fixtures",
                "offline-feed-log-capture",
            ),
            "gates": BASE_GATES + ("offline-feed-path-audit", "external-mp4"),
            "required_evidence": BASE_EVIDENCE + ("offline_feed_audit", "external_mp4_receipt"),
        },
    },
}

MONOLITHIC_TEST_ARGS = (
    "-e", "p2_fixture", "1",
    "-e", "shape", "round",
    "-e", "clannadRecord", "round-watch",
    "-e", "hiwearFixtureIme", "hosted-wear-30",
    "-e", "downloadDashFixture", "true",
)
MONOLITHIC_FIXTURES = (
    "prefs-isolated",
    "cold-start",
    "offline-radio",
    "battery-unplug",
    "animator-scale-1",
    "clannad-ffprobe",
    "hiwear-fixture-ime",
    "ffmpeg-player-fixtures",
    "ffmpeg-dash-cache-fixtures",
    "offline-feed-log-capture",
)

COMMENT_OR_STRING_RE = re.compile(r'//[^\n]*|/\*.*?\*/|"(?:\\.|[^"\\])*"', re.S)
TEST_METHOD_RE = re.compile(
    r"@Test(?:\s*\([^)]*\))?(?:\s+@\w+(?:\([^)]*\))?)*\s+public\s+void\s+([A-Za-z_][A-Za-z0-9_]*)\s*\("
)


class PlanError(ValueError):
    """Fail-closed shard plan or source-binding error."""


def _check(ok, message):
    if not ok:
        raise PlanError(message)


def discover_class_methods(repo_root, class_name):
    """Discover exact @Test methods from a real androidTest Java source file."""
    rel = Path("app/src/androidTest/java") / (class_name.replace(".", "/") + ".java")
    src_path = Path(repo_root) / rel
    _check(src_path.is_file(), f"missing androidTest source: {class_name}")
    raw = src_path.read_text(encoding="utf-8")
    stripped = COMMENT_OR_STRING_RE.sub(
        lambda m: " " if m.group(0).startswith(("/", '"')) else m.group(0),
        raw,
    )
    methods = [f"{class_name}#{name}" for name in TEST_METHOD_RE.findall(stripped)]
    _check(bool(methods), f"no @Test methods found in {class_name}")
    _check(len(methods) == len(set(methods)), f"duplicate @Test method in {class_name}")
    return methods


def load_round_watch_contract(repo_root):
    """Load and validate scripts/ui/contracts/round-watch-api30.json."""
    contract_path = Path(repo_root) / "scripts/ui/contracts/round-watch-api30.json"
    _check(contract_path.is_file(), "missing round-watch-api30.json contract")
    data = json.loads(contract_path.read_text(encoding="utf-8"))
    _check(
        isinstance(data, dict)
        and data.get("version") == 1
        and set(data) == {"version", "required_methods", "allowed_skips"}
        and isinstance(data["required_methods"], list)
        and isinstance(data["allowed_skips"], dict),
        "invalid round-watch-api30.json schema",
    )
    req = list(data["required_methods"])
    skips = dict(data["allowed_skips"])
    _check(len(req) == len(set(req)), "duplicate required_methods in contract")
    _check(not (set(req) & set(skips)), "overlapping required_methods and allowed_skips")
    return req, skips


def discover_monolithic_inventory(repo_root=ROOT):
    """Build independent ground-truth monolithic inventory from actual repo sources."""
    lane_tuple = standard_contracts.LANES.get(DEVICE_ID)
    _check(
        lane_tuple == (str(API), TARGET, ABI, PROFILE, ROUND_FLAG, True),
        "standard contract LANES['round-watch'] drifted from expected API30 round-watch tuple",
    )
    class_methods = {}
    all_methods = []
    for cls in MONOLITHIC_CLASSES:
        ms = discover_class_methods(repo_root, cls)
        class_methods[cls] = ms
        all_methods.extend(ms)
    _check(len(all_methods) == len(set(all_methods)), "duplicate method across monolithic classes")
    required_methods, allowed_skips = load_round_watch_contract(repo_root)
    all_set = set(all_methods)
    missing_req = set(required_methods) - all_set
    missing_skips = set(allowed_skips) - all_set
    _check(not missing_req, f"contract required_methods missing from source: {sorted(missing_req)}")
    _check(not missing_skips, f"contract allowed_skips missing from source: {sorted(missing_skips)}")
    return {
        "device_id": DEVICE_ID,
        "profile": PROFILE,
        "api": API,
        "target": TARGET,
        "abi": ABI,
        "round": ROUND_FLAG,
        "shape": SHAPE,
        "workflow": WORKFLOW,
        "classes": list(MONOLITHIC_CLASSES),
        "class_methods": class_methods,
        "expected_methods": all_methods,
        "required_methods": required_methods,
        "allowed_skips": allowed_skips,
        "gates": list(MONOLITHIC_GATES),
        "required_evidence": list(MONOLITHIC_REQUIRED_EVIDENCE),
        "test_args": list(MONOLITHIC_TEST_ARGS),
        "fixtures": list(MONOLITHIC_FIXTURES),
        "timeout_seconds": 1650,
    }


def build_shard_plan(
    candidate,
    recipe_sha256,
    *,
    topology="3shard",
    repo_root=ROOT,
    include_monolithic=False,
    custom_shards=None,
    monolithic_override=None,
):
    """Build and strictly verify a source-bound round-watch shard plan + #371 v2 policy."""
    verdict_v1.candidate(candidate)
    verdict_v1.token(recipe_sha256, verdict_v1.H64)

    mono = copy.deepcopy(monolithic_override) if monolithic_override is not None else discover_monolithic_inventory(repo_root)
    if custom_shards is not None:
        raw_shards = copy.deepcopy(custom_shards)
    else:
        _check(topology in TOPOLOGIES, f"unknown shard topology: {topology}")
        raw_shards = copy.deepcopy(TOPOLOGIES[topology])

    _check(isinstance(raw_shards, dict) and len(raw_shards) >= 2, "shard plan requires at least 2 shards")

    mono_classes = set(mono["classes"])
    mono_class_methods = mono["class_methods"]
    mono_required = set(mono["required_methods"])
    mono_skips = dict(mono["allowed_skips"])
    mono_gates = set(mono["gates"])
    mono_evidence = set(mono["required_evidence"])

    seen_classes = set()
    seen_shard_ids = set()
    union_methods = []
    union_required = []
    union_skips = {}
    union_gates = set()
    union_evidence = set()

    shard_defs = {}
    policy_lanes = {}

    for lane_id, cfg in raw_shards.items():
        verdict_v1.token(lane_id)
        shard_id = cfg["shard"]
        verdict_v1.token(shard_id)
        _check(shard_id not in seen_shard_ids, f"duplicate shard id: {shard_id}")
        seen_shard_ids.add(shard_id)

        classes = list(cfg["classes"])
        _check(bool(classes) and len(classes) == len(set(classes)), f"invalid class list in {lane_id}")
        cls_set = set(classes)
        unknown_classes = cls_set - mono_classes
        _check(not unknown_classes, f"unknown class in {lane_id}: {sorted(unknown_classes)}")
        overlap = seen_classes & cls_set
        _check(not overlap, f"split/duplicated class across shards: {sorted(overlap)}")
        seen_classes.update(cls_set)

        expected_methods = []
        for cls in classes:
            expected_methods.extend(mono_class_methods[cls])
        shard_required = [m for m in mono["required_methods"] if m in set(expected_methods)]
        shard_skips = {m: reason for m, reason in mono_skips.items() if m in set(expected_methods)}
        _check(bool(shard_required), f"shard {lane_id} has zero required methods")

        gates = list(cfg["gates"])
        evidence = list(cfg["required_evidence"])
        _check(set(gates) <= mono_gates, f"unknown gates in {lane_id}: {sorted(set(gates) - mono_gates)}")
        _check(set(evidence) <= mono_evidence, f"unknown required_evidence in {lane_id}: {sorted(set(evidence) - mono_evidence)}")
        _check(set(BASE_GATES) <= set(gates), f"shard {lane_id} missing base gates")
        _check(set(BASE_EVIDENCE) <= set(evidence), f"shard {lane_id} missing base required evidence")

        timeout_s = cfg.get("timeout_seconds")
        _check(type(timeout_s) is int and 60 <= timeout_s < mono["timeout_seconds"], f"invalid shard timeout in {lane_id}")

        union_methods.extend(expected_methods)
        union_required.extend(shard_required)
        union_skips.update(shard_skips)
        union_gates.update(gates)
        union_evidence.update(evidence)

        shard_defs[lane_id] = {
            "lane_id": lane_id,
            "shard": shard_id,
            "workflow": mono["workflow"],
            "device_id": mono["device_id"],
            "profile": mono["profile"],
            "api": mono["api"],
            "target": mono["target"],
            "abi": mono["abi"],
            "round": mono["round"],
            "shape": mono["shape"],
            "timeout_seconds": timeout_s,
            "classes": classes,
            "test_csv": ",".join(classes),
            "test_args": list(cfg["test_args"]),
            "fixtures": list(cfg["fixtures"]),
            "expected_methods": expected_methods,
            "required_methods": shard_required,
            "allowed_skips": shard_skips,
            "gates": gates,
            "required_evidence": evidence,
            "pair_variant": PAIR_VARIANT,
            "recipe_sha256": recipe_sha256,
            "retry": RETRY_POLICY,
        }

        policy_lanes[lane_id] = {
            "workflow": mono["workflow"],
            "device_id": mono["device_id"],
            "profile": mono["profile"],
            "api": mono["api"],
            "abi": mono["abi"],
            "shard": shard_id,
            "required": True,
            "reason": None,
            "methods": shard_required,
            "expected_methods": expected_methods,
            "allowed_skips": shard_skips,
            "gates": gates,
            "required_evidence": evidence,
            "pair_variant": PAIR_VARIANT,
            "recipe_sha256": recipe_sha256,
            "retry": RETRY_POLICY,
        }

    # Verify exact 1:1 coverage against independent monolithic ground truth.
    _check(seen_classes == mono_classes, f"missing classes from shards: {sorted(mono_classes - seen_classes)}")
    _check(set(union_methods) == set(mono["expected_methods"]), "sharded expected_methods union mismatch")
    _check(set(union_required) == mono_required, "sharded required_methods union mismatch")
    _check(union_skips == mono_skips, "sharded allowed_skips union mismatch")
    _check(union_gates == mono_gates, f"sharded gates union mismatch: missing {sorted(mono_gates - union_gates)}")
    _check(
        union_evidence == mono_evidence,
        f"sharded required_evidence union mismatch: missing {sorted(mono_evidence - union_evidence)}",
    )

    if include_monolithic:
        policy_lanes[MONOLITHIC_LANE_ID] = {
            "workflow": mono["workflow"],
            "device_id": mono["device_id"],
            "profile": mono["profile"],
            "api": mono["api"],
            "abi": mono["abi"],
            "shard": None,
            "required": True,
            "reason": None,
            "methods": list(mono["required_methods"]),
            "expected_methods": list(mono["expected_methods"]),
            "allowed_skips": copy.deepcopy(mono["allowed_skips"]),
            "gates": list(mono["gates"]),
            "required_evidence": list(mono["required_evidence"]),
            "pair_variant": PAIR_VARIANT,
            "recipe_sha256": recipe_sha256,
            "retry": RETRY_POLICY,
        }

    policy = {
        "version": 2,
        "candidate": copy.deepcopy(candidate),
        "lanes": policy_lanes,
        "shard_groups": {
            SHARD_GROUP_ID: {
                "workflow": mono["workflow"],
                "device_id": mono["device_id"],
                "profile": mono["profile"],
                "api": mono["api"],
                "abi": mono["abi"],
                "shards": list(shard_defs.keys()),
                "expected_methods": list(mono["expected_methods"]),
                "expected_required_methods": list(mono["required_methods"]),
                "expected_allowed_skips": copy.deepcopy(mono["allowed_skips"]),
                "expected_gates": list(mono["gates"]),
                "expected_required_evidence": list(mono["required_evidence"]),
                "require_same_pair": True,
                "require_distinct_guests": True,
            }
        },
    }

    # Validate every generated lane spec directly against PR #371's strict v2 validator.
    for lane_spec in policy["lanes"].values():
        verdict_v2.policy_lane_v2(lane_spec)

    policy_sha256 = verdict_v1.sha(policy)
    plan = {
        "version": 1,
        "shadow_only": True,
        "merge_authorized": False,
        "replace_existing_gate": False,
        "topology": topology if custom_shards is None else "custom",
        "shard_group": SHARD_GROUP_ID,
        "monolithic_lane": MONOLITHIC_LANE_ID if include_monolithic else None,
        "candidate": copy.deepcopy(candidate),
        "recipe_sha256": recipe_sha256,
        "policy_sha256": policy_sha256,
        "monolithic": {
            "lane_id": MONOLITHIC_LANE_ID,
            "shard": None,
            "workflow": mono["workflow"],
            "device_id": mono["device_id"],
            "profile": mono["profile"],
            "api": mono["api"],
            "target": mono["target"],
            "abi": mono["abi"],
            "round": mono["round"],
            "shape": mono["shape"],
            "timeout_seconds": mono["timeout_seconds"],
            "classes": list(mono["classes"]),
            "test_csv": ",".join(mono["classes"]),
            "test_args": list(mono["test_args"]),
            "fixtures": list(mono["fixtures"]),
            "expected_methods": list(mono["expected_methods"]),
            "required_methods": list(mono["required_methods"]),
            "allowed_skips": copy.deepcopy(mono["allowed_skips"]),
            "gates": list(mono["gates"]),
            "required_evidence": list(mono["required_evidence"]),
            "pair_variant": PAIR_VARIANT,
            "recipe_sha256": recipe_sha256,
            "retry": RETRY_POLICY,
        },
        "shards": shard_defs,
    }
    return plan, policy, policy_sha256


def materialize_method_contract(lane_plan, dest_path):
    """Write a scripts/junit_evidence.py version-1 method contract for one shard or monolithic lane."""
    contract = {
        "version": 1,
        "required_methods": list(lane_plan["required_methods"]),
        "allowed_skips": dict(lane_plan["allowed_skips"]),
    }
    dest = Path(dest_path)
    dest.parent.mkdir(parents=True, exist_ok=True)
    dest.write_text(json.dumps(contract, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    return dest


def write_plan_bundle(out_dir, plan, policy):
    """Write shard-plan.json, policy.json, policy.sha256, and per-lane method contracts."""
    out = Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)
    (out / "shard-plan.json").write_text(
        json.dumps(plan, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
    )
    (out / "policy.json").write_text(
        json.dumps(policy, sort_keys=True, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
    )
    (out / "policy.sha256").write_text(plan["policy_sha256"] + "\n", encoding="utf-8")
    contracts_dir = out / "contracts"
    for lane_id, shard_def in plan["shards"].items():
        materialize_method_contract(shard_def, contracts_dir / f"{lane_id}-method-contract.json")
    if plan.get("monolithic_lane"):
        materialize_method_contract(
            plan["monolithic"],
            contracts_dir / f"{plan['monolithic_lane']}-method-contract.json",
        )
    return out
