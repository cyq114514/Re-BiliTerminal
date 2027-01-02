#!/usr/bin/env python3
"""Fail-closed Phase 2 UI shard evidence collector & PR #371 (v2) verdict adapter.

Hardened invariants:
- All disk reads traverse strictly inside a pinned `ConfinedRoot` using per-segment
  `openat` + `O_NOFOLLOW | O_DIRECTORY | O_CLOEXEC`, rejecting symlink ancestors,
  symlink leaves, path traversal, hardlinks (`st_nlink != 1`), non-regular files,
  oversize files, and concurrent write races.
- Every gate reuses the repository's existing authoritative validators directly on
  sealed in-memory snapshots (`scripts/junit_evidence.py`, `scripts/ci_emulator/preflight.py`,
  `scripts/ui/verify-watch-later-standard.py`, `scripts/legacy-resources/evidence.py`,
  `hiwear_fixture_ime_host.py` schema v2, real Clannad ISO BMFF MP4 + optional `ffprobe`,
  real Menu Glyphs XML + 4 PNGs, real OfflineFeed audit + fixture sha256, real External MP4
  run log + rendered PNG). ZERO stub/shortcut passes.
- Never trusts `status.json` or runner claims; cross-attempt / cross-run / cross-SHA
  mismatches fail closed.
"""
import base64
import copy
import importlib.util
import json
import math
from pathlib import Path
import re
import shutil
import subprocess
import sys

ROOT = Path(__file__).resolve().parents[2]
for extra in (
    ROOT / "scripts",
    ROOT / "scripts/ci_verdict",
    ROOT / "scripts/ci_emulator",
    ROOT / "scripts/legacy-resources",
    ROOT / "scripts/ui",
):
    if str(extra) not in sys.path:
        sys.path.insert(0, str(extra))

import evidence as legacy_evidence
import junit_evidence
import preflight as emu_preflight
import shadow as verdict_v1
import sharded_verdict as verdict_v2
from ui_shards.executor import (
    HOST_PROC_RE,
    ORIGIN_REAL_AVD,
    ORIGIN_SIMULATED,
    REQUIRED_TERMINAL_CHECKPOINTS,
    VALID_ORIGINS,
    checkpoints_agree,
    derive_guest_identity,
    derive_preboot_guest_identity,
    is_valid_real_host_process_id,
    parse_guest_witness_lines,
    parse_utc_timestamp,
)
from ui_shards.safe_io import (
    MAX_MP4_BYTES,
    ConfinedRoot,
    SafeIOError,
    compute_confined_tree_digest,
    inspect_mp4_container,
    write_sealed_snapshot,
)

_WL_SPEC = importlib.util.spec_from_file_location(
    "collector_verify_watch_later",
    ROOT / "scripts/ui/verify-watch-later-standard.py",
)
VERIFY_WATCH_LATER = importlib.util.module_from_spec(_WL_SPEC)
_WL_SPEC.loader.exec_module(VERIFY_WATCH_LATER)

VALID_CONCLUSIONS = frozenset({"success", "failure", "cancelled", "timed_out", "skipped"})
TRUSTED_WITNESS_ISSUERS = frozenset({
    "github-actions-oidc",
    "github-actions-server-api",
    "https://token.actions.githubusercontent.com",
})
H64_RE = re.compile(r"^[0-9a-f]{64}$")
# Offline candidate invariant (R7): neither cryptographic signature verification nor a trusted
# read-only CI server collector is wired up in this offline layer, so caller-supplied JSON
# witnesses can ONLY prove structural match (`witness_structure_matched`), NEVER real device
# verification (`real_android_verified` / `ready_for_maintainer_review` are ALWAYS False).
INDEPENDENT_WITNESS_AUTHORITY_WIRED = False
UNVERIFIED_WITNESS_AUTHORITY_REASON = "unverified-witness-authority:offline-json-cannot-prove-real-device"
HIWEAR_MANUAL_STAGES = ("entry", "before", "loaded", "bottom")
HIWEAR_ACCOUNT_STAGES = (
    "remember", "trust", "remember-on", "provider",
    "challenge", "trust-on", "history-file", "history",
)
MENU_GLYPH_VARIANTS = ("", "-2col-short_video", "-2col-follow_videos", "-2col-movie")
OFFLINE_SHA_LINE_RE = re.compile(r"^([0-9a-f]{64})  (offline-cache-fixture\.(?:mp4|ts))$")


class CollectorError(ValueError):
    """Unrecoverable raw file or trust-boundary violation."""


def _verify_preflight_file(attempt_view: ConfinedRoot, spec: dict, candidate: dict, meta: dict):
    """Verify unique preflight receipt in attempt_view; returns (state, digest, issue)."""
    serial = meta.get("serial")
    execution = meta.get("execution")
    if not isinstance(serial, str) or not emu_preflight.SERIAL.fullmatch(serial):
        return "INVALID", None, "invalid-serial"
    if execution not in (1, 2):
        return "INVALID", None, "invalid-execution-index"

    try:
        entries = attempt_view.list_dir()
    except SafeIOError as exc:
        return "INVALID", None, str(exc)

    pf_names = [n for n in entries if re.fullmatch(r"emulator-preflight-.*-attempt.*\.json", n)]
    expected_name = f"emulator-preflight-{serial}-attempt{execution}.json"
    if pf_names != [expected_name]:
        return "MISSING", None, "missing-or-ambiguous-preflight-receipt"

    try:
        raw_bytes, digest = attempt_view.read_bytes(expected_name, max_bytes=16384)
        obj, _ = attempt_view.read_json(expected_name, max_bytes=16384)
    except SafeIOError as exc:
        return "INVALID", None, str(exc)

    if not isinstance(obj, dict):
        return "INVALID", digest, "preflight-not-object"

    common_ok = (
        obj.get("schema") == 1
        and obj.get("preflight_only") is True
        and obj.get("merge_authorized") is False
        and obj.get("device_checks") == "NOT_RUN"
        and obj.get("sha") == candidate["merge"]
        and obj.get("run") == str(meta.get("run"))
        and obj.get("run_attempt") == str(meta.get("run_attempt"))
        and obj.get("serial") == serial
        and obj.get("expected_api") == str(spec["api"])
        and obj.get("expected_abi") == str(spec["abi"])
        and obj.get("preflight_attempt") == str(execution)
    )
    if not common_ok:
        return "INVALID", digest, "preflight-identity-mismatch"

    if obj.get("preflight") == "READY_FOR_FENCE":
        if (
            obj.get("observed_api") == str(spec["api"])
            and obj.get("observed_abi") == str(spec["abi"])
            and obj.get("category") == "NONE"
            and obj.get("phase") == "complete"
            and obj.get("rc") == 0
        ):
            return "READY", digest, None
        return "INVALID", digest, "preflight-ready-fields-mismatch"

    if obj.get("preflight") == "FAILURE":
        if execution == 1:
            tmp, sealed = write_sealed_snapshot({expected_name: raw_bytes})
            try:
                proof = emu_preflight.failure_receipt(
                    sealed,
                    sha=candidate["merge"],
                    run=str(meta.get("run")),
                    run_attempt=str(meta.get("run_attempt")),
                    serial=serial,
                    api=str(spec["api"]),
                    expected_abi=str(spec["abi"]),
                )
            finally:
                tmp.cleanup()
            if proof is not None:
                return "FAILURE", digest, None
        else:
            if (
                isinstance(obj.get("category"), str)
                and isinstance(obj.get("phase"), str)
                and obj["phase"] in emu_preflight.PHASES_FOR_CATEGORY.get(obj["category"], set())
                and emu_preflight.valid_failure(obj, str(spec["api"]), str(spec["abi"]))
            ):
                return "FAILURE", digest, None
        return "INVALID", digest, "preflight-failure-schema-invalid"

    return "INVALID", digest, "preflight-unknown-state"


def _verify_device_info(attempt_view: ConfinedRoot, spec: dict):
    """Verify device-info.json matches exact expected device/API/ABI/profile/watch/geometry."""
    try:
        if not attempt_view.exists_or_link("device-info.json"):
            return False, None, None, False, "missing-device-info"
        info, digest = attempt_view.read_json("device-info.json", max_bytes=65536)
    except SafeIOError as exc:
        return False, None, None, False, str(exc)
    if not isinstance(info, dict):
        return False, None, digest, False, "device-info-not-object"
    chars = str(info.get("characteristics", "")).split(",")
    is_watch = "watch" in chars
    wm_size_ok = bool(re.search(r"(?:Physical|Override) size: [1-9][0-9]*x[1-9][0-9]*", str(info.get("wm_size", ""))))
    wm_dens_ok = bool(re.search(r"(?:Physical|Override) density: [1-9][0-9]*", str(info.get("wm_density", ""))))
    ok = (
        info.get("device_id") == spec["device_id"]
        and str(info.get("api")) == str(spec["api"])
        and str(info.get("sdk")) == str(spec["api"])
        and info.get("arch") == spec["abi"]
        and info.get("profile") == spec["profile"]
        and str(info.get("round")) == "1"
        and is_watch
        and wm_size_ok
        and wm_dens_ok
    )
    return ok, info, digest, is_watch, None if ok else "device-info-identity-mismatch"


def _verify_cold_start(attempt_view: ConfinedRoot):
    try:
        if not attempt_view.exists_or_link("cold-start.txt"):
            return "NOT_RUN", None, "missing-cold-start-log"
        text, digest = attempt_view.read_text("cold-start.txt", max_bytes=256 * 1024)
    except SafeIOError as exc:
        return "INVALID", None, str(exc)
    ok = any(line.strip().startswith("Status: ok") for line in text.splitlines())
    return ("PASS" if ok else "FAIL"), digest, (None if ok else "cold-start-not-ok")


def _verify_junit(attempt_view: ConfinedRoot, spec: dict, is_watch: bool):
    """Parse TEST-ui-smoke.xml ONLY via scripts/junit_evidence.py on a sealed snapshot."""
    try:
        if not attempt_view.exists_or_link("TEST-ui-smoke.xml"):
            return None, None, None, None, "missing-junit-xml"
        raw_bytes, digest = attempt_view.read_bytes("TEST-ui-smoke.xml")
    except SafeIOError as exc:
        return None, None, None, None, str(exc)

    tmp, sealed = write_sealed_snapshot({"TEST-ui-smoke.xml": raw_bytes})
    try:
        cases, _ = junit_evidence.read_reports([sealed / "TEST-ui-smoke.xml"])
    except junit_evidence.EvidenceError as exc:
        return None, None, digest, False, f"invalid-junit-xml:{exc}"
    finally:
        tmp.cleanup()

    expected_set = set(spec["expected_methods"])
    methods = {}
    unexpected = []
    for cid, row in sorted(cases.items()):
        if cid not in expected_set:
            unexpected.append(cid)
            continue
        methods[cid] = row.status
    if unexpected:
        return None, None, digest, False, f"unexpected-junit-methods:{unexpected[0]}"

    skip_details = {}
    for cid, st in methods.items():
        if st != "SKIP":
            continue
        row = cases[cid]
        if row.message and row.message.strip():
            reason = row.message.strip()[:256]
        elif cid in spec["allowed_skips"] and is_watch:
            reason = spec["allowed_skips"][cid]
        else:
            reason = "unapproved-empty-skip"
        skip_details[cid] = {
            "reason": reason,
            "evidence_key": "junit_xml",
            "evidence_sha256": digest,
        }

    contract_ok = (
        set(methods) == expected_set
        and all(methods[m] == "PASS" for m in spec["methods"])
        and all(st in ("PASS", "SKIP") for st in methods.values())
        and all(
            m in spec["allowed_skips"] and skip_details[m]["reason"] == spec["allowed_skips"][m]
            for m, st in methods.items()
            if st == "SKIP"
        )
    )
    return methods, skip_details, digest, contract_ok, None


def _verify_png_bytes(raw: bytes):
    """Run scripts/legacy-resources/evidence.py full PNG CRC/chunk transport validation."""
    encoded = base64.b64encode(raw)
    if legacy_evidence.screenshot(encoded) != raw:
        raise ValueError("png-screenshot-mismatch")


def _verify_watch_later_gate(attempt_view: ConfinedRoot, dev_info: dict):
    """Authoritative Watch Later gate: re-run verify-watch-later-standard.py on confined raw PNGs + transcript."""
    try:
        if not attempt_view.exists_or_link("watch-later-evidence.json"):
            return "NOT_RUN", "watch_later_receipt", None, "missing-watch-later-receipt"
        receipt_obj, receipt_sha = attempt_view.read_json("watch-later-evidence.json", max_bytes=256 * 1024)
        if not attempt_view.exists_or_link("instrumentation.txt"):
            return "FAIL", "watch_later_receipt", receipt_sha, "watch-later-missing-instrumentation"
        inst_bytes, inst_sha = attempt_view.read_bytes("instrumentation.txt")
        if not attempt_view.exists_or_link("screenshots"):
            return "FAIL", "watch_later_receipt", receipt_sha, "watch-later-missing-screenshots-dir"
        shot_names = attempt_view.list_dir("screenshots")
        wl_png_names = [n for n in shot_names if n.startswith("watch-later-") and n.endswith(".png")]
        if not wl_png_names:
            return "FAIL", "watch_later_receipt", receipt_sha, "watch-later-zero-pngs"
        sealed_files = {}
        png_digests = {}
        for name in wl_png_names:
            raw, d = attempt_view.read_bytes(f"screenshots/{name}")
            sealed_files[f"screenshots/{name}"] = raw
            png_digests[name] = d
    except SafeIOError as exc:
        return "INVALID", "watch_later_receipt", None, str(exc)

    combined_sha = verdict_v1.sha({
        "receipt_sha256": receipt_sha,
        "instrumentation_sha256": inst_sha,
        "pngs": png_digests,
    })
    if dev_info is None:
        return "FAIL", "watch_later_receipt", combined_sha, "watch-later-missing-device-info"

    tmp, sealed = write_sealed_snapshot(sealed_files)
    try:
        recomputed = VERIFY_WATCH_LATER.verify_standard(
            dev_info,
            inst_bytes.decode("utf-8", "replace"),
            sealed / "screenshots",
            fetch=None,
        )
    except (ValueError, OSError) as exc:
        return "FAIL", "watch_later_receipt", combined_sha, f"watch-later-authoritative-fail:{exc}"
    finally:
        tmp.cleanup()

    if (
        not isinstance(receipt_obj, dict)
        or receipt_obj.get("status") != "PASS"
        or receipt_obj.get("png_count") != recomputed["png_count"]
        or receipt_obj.get("device") != recomputed["device"]
        or receipt_obj.get("shape") != recomputed["shape"]
        or receipt_obj.get("width") != recomputed["width"]
        or receipt_obj.get("height") != recomputed["height"]
        or receipt_obj.get("groups") != recomputed["groups"]
    ):
        return "FAIL", "watch_later_receipt", combined_sha, "watch-later-receipt-disagrees-with-raw-evidence"

    return "PASS", "watch_later_receipt", combined_sha, None


def _verify_clannad_gate(attempt_view: ConfinedRoot):
    """Authoritative Clannad gate: verify BOTH real MP4 binary containers + ffprobe JSON (+ live ffprobe if present) + status.txt."""
    try:
        if not attempt_view.exists_or_link("clannad-recordings"):
            return "NOT_RUN", "clannad_status", None, "missing-clannad-recordings-dir"
        if not attempt_view.exists_or_link("clannad-recordings/status.txt"):
            return "NOT_RUN", "clannad_status", None, "missing-clannad-status"
        status_text, status_sha = attempt_view.read_text("clannad-recordings/status.txt", max_bytes=65536)
    except SafeIOError as exc:
        return "INVALID", "clannad_status", None, str(exc)

    status_ok = (
        "rebili-clannad-day-180.mp4 verified original video container" in status_text
        and "rebili-clannad-night-180.mp4 verified original video container" in status_text
        and "NOT VERIFIED" not in status_text
    )

    mp4_digests = {}
    json_digests = {}
    sealed_mp4s = {}
    parsed_meta = {}
    for theme in ("day", "night"):
        mp4_name = f"rebili-clannad-{theme}-180.mp4"
        json_name = f"{mp4_name}.json"
        rel_mp4 = f"clannad-recordings/{mp4_name}"
        rel_json = f"clannad-recordings/{json_name}"
        try:
            if not attempt_view.exists_or_link(rel_mp4):
                return "FAIL", "clannad_status", status_sha, f"clannad-missing-mp4:{mp4_name}"
            mp4_bytes, m_sha = attempt_view.read_bytes(rel_mp4, max_bytes=MAX_MP4_BYTES)
            mp4_digests[mp4_name] = m_sha
            w, h, dur = inspect_mp4_container(mp4_bytes)
            if not (1.0 <= dur <= 15.0):
                return "FAIL", "clannad_status", status_sha, f"clannad-mp4-duration-out-of-range:{mp4_name}"
            parsed_meta[mp4_name] = (w, h, dur)
            sealed_mp4s[mp4_name] = mp4_bytes

            if not attempt_view.exists_or_link(rel_json):
                return "FAIL", "clannad_status", status_sha, f"clannad-missing-ffprobe-json:{json_name}"
            probe_obj, j_sha = attempt_view.read_json(rel_json, max_bytes=65536)
            json_digests[json_name] = j_sha
        except SafeIOError as exc:
            # Distinguish symlink/confinement error vs invalid MP4 format
            msg = str(exc)
            if msg.startswith(("confined-dir-open-failed", "unreadable-or-symlink", "concurrent-write-race", "path-traversal")):
                return "INVALID", "clannad_status", None, msg
            return "FAIL", "clannad_status", status_sha, f"clannad-invalid-mp4:{msg}"

        try:
            streams = probe_obj["streams"]
            jw, jh = int(streams[0]["width"]), int(streams[0]["height"])
            jdur = float(probe_obj["format"]["duration"])
            if len(streams) != 1 or (jw, jh) != (w, h) or not (1.0 <= jdur <= 15.0) or abs(jdur - dur) > 0.25:
                return "FAIL", "clannad_status", status_sha, f"clannad-ffprobe-json-mismatch:{mp4_name}"
        except (KeyError, IndexError, TypeError, ValueError):
            return "FAIL", "clannad_status", status_sha, f"clannad-ffprobe-json-invalid:{json_name}"

    combined_sha = verdict_v1.sha({
        "status_sha256": status_sha,
        "mp4s": mp4_digests,
        "probe_jsons": json_digests,
    })
    if not status_ok:
        return "FAIL", "clannad_status", combined_sha, "clannad-status-not-verified"

    # When ffprobe is installed on the host (e.g. GitHub Actions Linux runner), also re-probe actual sealed MP4s.
    ffprobe_bin = shutil.which("ffprobe")
    if ffprobe_bin:
        tmp, sealed = write_sealed_snapshot(sealed_mp4s)
        try:
            for mp4_name, (w, h, _) in parsed_meta.items():
                proc = subprocess.run(
                    [ffprobe_bin, "-v", "error", "-select_streams", "v:0",
                     "-show_entries", "stream=width,height:format=duration", "-of", "json", str(sealed / mp4_name)],
                    capture_output=True, text=True, timeout=20, check=False,
                )
                if proc.returncode != 0:
                    return "FAIL", "clannad_status", combined_sha, f"clannad-live-ffprobe-failed:{mp4_name}"
                live = json.loads(proc.stdout)
                ls = live["streams"]
                if len(ls) != 1 or (int(ls[0]["width"]), int(ls[0]["height"])) != (w, h) or not (1.0 <= float(live["format"]["duration"]) <= 15.0):
                    return "FAIL", "clannad_status", combined_sha, f"clannad-live-ffprobe-mismatch:{mp4_name}"
        except (OSError, ValueError, KeyError, IndexError, subprocess.SubprocessError):
            return "FAIL", "clannad_status", combined_sha, "clannad-live-ffprobe-error"
        finally:
            tmp.cleanup()

    return "PASS", "clannad_status", combined_sha, None


def _verify_hiwear_manual_gate(attempt_view: ConfinedRoot):
    """Authoritative HiWear manual gate: run evidence.verify_hiwear_files() on all 16 original PNGs + receipts."""
    try:
        if not attempt_view.exists_or_link("hiwear-manual"):
            return "NOT_RUN", "hiwear_manual_receipt", None, "missing-hiwear-manual-dir"
        if not attempt_view.exists_or_link("screenshots"):
            return "FAIL", "hiwear_manual_receipt", None, "hiwear-manual-missing-screenshots-dir"
        sealed_files = {}
        receipt_digests = {}
        png_digests = {}
        for shape, scale in (("square", "100"), ("round", "180")):
            rec_rel = f"hiwear-manual/hiwear-{shape}-{scale}.txt"
            if not attempt_view.exists_or_link(rec_rel):
                return "NOT_RUN", "hiwear_manual_receipt", None, f"missing-hiwear-manual-receipt:{shape}-{scale}"
            rec_bytes, r_sha = attempt_view.read_bytes(rec_rel, max_bytes=128 * 1024)
            sealed_files[rec_rel] = rec_bytes
            receipt_digests[rec_rel] = r_sha
            for stage in HIWEAR_MANUAL_STAGES:
                for suffix in ("-first", ""):
                    png_name = f"hiwear-{shape}-{scale}-{stage}{suffix}.png"
                    png_rel = f"screenshots/{png_name}"
                    if not attempt_view.exists_or_link(png_rel):
                        return "FAIL", "hiwear_manual_receipt", r_sha, f"missing-hiwear-manual-png:{png_name}"
                    p_bytes, p_sha = attempt_view.read_bytes(png_rel)
                    sealed_files[png_rel] = p_bytes
                    png_digests[png_name] = p_sha
    except SafeIOError as exc:
        return "INVALID", "hiwear_manual_receipt", None, str(exc)

    combined_sha = verdict_v1.sha({"receipts": receipt_digests, "pngs": png_digests})
    tmp, sealed = write_sealed_snapshot(sealed_files)
    try:
        for shape, scale in (("square", "100"), ("round", "180")):
            legacy_evidence.verify_hiwear_files(
                sealed / "screenshots",
                sealed / "hiwear-manual" / f"hiwear-{shape}-{scale}.txt",
                shape,
                scale,
            )
    except (ValueError, OSError) as exc:
        return "FAIL", "hiwear_manual_receipt", combined_sha, f"hiwear-manual-authoritative-fail:{exc}"
    finally:
        tmp.cleanup()

    return "PASS", "hiwear_manual_receipt", combined_sha, None


def _verify_hiwear_account_gate(attempt_view: ConfinedRoot):
    """Authoritative HiWear account gate: run evidence.verify_account_files() (incl. decoded_account_ink) on all 32 PNGs."""
    try:
        if not attempt_view.exists_or_link("hiwear-manual"):
            return "NOT_RUN", "hiwear_account_receipt", None, "missing-hiwear-manual-dir"
        if not attempt_view.exists_or_link("screenshots"):
            return "FAIL", "hiwear_account_receipt", None, "hiwear-account-missing-screenshots-dir"
        if not attempt_view.exists_or_link("instrumentation.txt"):
            return "FAIL", "hiwear_account_receipt", None, "hiwear-account-missing-instrumentation"
        inst_bytes, inst_sha = attempt_view.read_bytes("instrumentation.txt")
        sealed_files = {"instrumentation.txt": inst_bytes}
        receipt_digests = {}
        png_digests = {}
        for shape, scale in (("square", "100"), ("round", "180")):
            rec_rel = f"hiwear-manual/hiwear-account-{shape}-{scale}.txt"
            if not attempt_view.exists_or_link(rec_rel):
                return "NOT_RUN", "hiwear_account_receipt", None, f"missing-hiwear-account-receipt:{shape}-{scale}"
            rec_bytes, r_sha = attempt_view.read_bytes(rec_rel, max_bytes=128 * 1024)
            sealed_files[rec_rel] = rec_bytes
            receipt_digests[rec_rel] = r_sha
            for stage in HIWEAR_ACCOUNT_STAGES:
                for suffix in ("-first", ""):
                    png_name = f"hiwear-account-{shape}-{scale}-{stage}{suffix}.png"
                    png_rel = f"screenshots/{png_name}"
                    if not attempt_view.exists_or_link(png_rel):
                        return "FAIL", "hiwear_account_receipt", r_sha, f"missing-hiwear-account-png:{png_name}"
                    p_bytes, p_sha = attempt_view.read_bytes(png_rel)
                    sealed_files[png_rel] = p_bytes
                    png_digests[png_name] = p_sha
    except SafeIOError as exc:
        return "INVALID", "hiwear_account_receipt", None, str(exc)

    combined_sha = verdict_v1.sha({
        "receipts": receipt_digests,
        "instrumentation_sha256": inst_sha,
        "pngs": png_digests,
    })
    tmp, sealed = write_sealed_snapshot(sealed_files)
    try:
        for shape, scale in (("square", "100"), ("round", "180")):
            legacy_evidence.verify_account_files(
                sealed / "screenshots",
                sealed / "hiwear-manual" / f"hiwear-account-{shape}-{scale}.txt",
                sealed / "instrumentation.txt",
                shape,
                scale,
                "standard",
                "1",
                expected_ime=True,
            )
    except (ValueError, OSError) as exc:
        return "FAIL", "hiwear_account_receipt", combined_sha, f"hiwear-account-authoritative-fail:{exc}"
    finally:
        tmp.cleanup()

    return "PASS", "hiwear_account_receipt", combined_sha, None


def _verify_hiwear_ime_gate(attempt_view: ConfinedRoot, spec: dict, candidate: dict, meta: dict):
    """Authoritative HiWear IME gate: enforce exact scripts/ui/hiwear_fixture_ime_host.py schema v2 + run/SHA/serial binding."""
    try:
        if not attempt_view.exists_or_link("hiwear-ime-host.json"):
            return "NOT_RUN", "hiwear_ime_receipt", None, "missing-hiwear-ime-receipt"
        obj, digest = attempt_view.read_json("hiwear-ime-host.json", max_bytes=65536)
    except SafeIOError as exc:
        return "INVALID", "hiwear_ime_receipt", None, str(exc)

    if not isinstance(obj, dict):
        return "FAIL", "hiwear_ime_receipt", digest, "hiwear-ime-not-object"
    binding = obj.get("binding")
    if not isinstance(binding, dict):
        return "FAIL", "hiwear_ime_receipt", digest, "hiwear-ime-missing-binding"

    wf_prefix = f"{candidate['repository']}/{spec['workflow']}@"
    binding_ok = (
        binding.get("serial") == meta.get("serial")
        and binding.get("api") == str(spec["api"])
        and binding.get("profile") == spec["device_id"]
        and binding.get("avd") == spec["profile"]
        and binding.get("deviceProfile") == spec["profile"]
        and binding.get("nativeRound") == "1"
        and isinstance(binding.get("workflow"), str)
        and binding["workflow"].startswith(wf_prefix)
        and bool(binding["workflow"].partition("@")[2])
        and binding.get("sha") == candidate["merge"]
        and binding.get("run") == str(meta.get("run"))
        and binding.get("attempt") == str(meta.get("run_attempt"))
    )
    ok = (
        obj.get("schema") == 2
        and obj.get("route") == "hosted-wear-30"
        and obj.get("state") == "verified"
        and binding_ok
        and obj.get("originalHidden") is True
        and obj.get("observedHidden") is True
        and obj.get("restoredHidden") is True
        and isinstance(obj.get("original"), dict)
        and bool(obj["original"])
        and obj.get("observed") == obj["original"]
        and obj.get("restored") == obj["original"]
        and obj.get("instrumentationExit") == 0
    )
    return ("PASS" if ok else "FAIL"), "hiwear_ime_receipt", digest, (None if ok else "hiwear-ime-host-verification-failed")


def _verify_menu_glyphs_gate(attempt_view: ConfinedRoot):
    """Authoritative Menu Glyphs gate: XML + instrumentation.txt + all 4 verified PNGs."""
    try:
        if not attempt_view.exists_or_link("menu-glyphs"):
            return "NOT_RUN", "menu_glyphs_xml", None, "missing-menu-glyphs-dir"
        if not attempt_view.exists_or_link("menu-glyphs/TEST-menu-glyphs.xml"):
            return "NOT_RUN", "menu_glyphs_xml", None, "missing-menu-glyphs-xml"
        xml_bytes, xml_sha = attempt_view.read_bytes("menu-glyphs/TEST-menu-glyphs.xml")
        if not attempt_view.exists_or_link("menu-glyphs/instrumentation.txt"):
            return "FAIL", "menu_glyphs_xml", xml_sha, "missing-menu-glyphs-instrumentation"
        inst_text, inst_sha = attempt_view.read_text("menu-glyphs/instrumentation.txt", max_bytes=256 * 1024)
        png_digests = {}
        png_raws = {}
        for variant in MENU_GLYPH_VARIANTS:
            fname = f"menu-media-round{variant}-180.png"
            rel = f"menu-glyphs/{fname}"
            if not attempt_view.exists_or_link(rel):
                return "FAIL", "menu_glyphs_xml", xml_sha, f"missing-menu-glyphs-png:{fname}"
            p_bytes, p_sha = attempt_view.read_bytes(rel)
            png_digests[fname] = p_sha
            png_raws[fname] = p_bytes
    except SafeIOError as exc:
        return "INVALID", "menu_glyphs_xml", None, str(exc)

    combined_sha = verdict_v1.sha({"xml_sha256": xml_sha, "inst_sha256": inst_sha, "pngs": png_digests})

    # Verify XML via scripts/junit_evidence.py on sealed snapshot.
    tmp, sealed = write_sealed_snapshot({"TEST-menu-glyphs.xml": xml_bytes})
    try:
        cases, _ = junit_evidence.read_reports([sealed / "TEST-menu-glyphs.xml"])
    except junit_evidence.EvidenceError as exc:
        return "FAIL", "menu_glyphs_xml", combined_sha, f"menu-glyphs-xml-invalid:{exc}"
    finally:
        tmp.cleanup()

    target = "com.RobinNotBad.BiliClient.ui.MenuMediaGlyphDeviceTest#menuMediaGlyphsAreDistinctAndNavigate"
    if list(cases) != [target] or cases[target].status != "PASS" or cases[target].time <= 0:
        return "FAIL", "menu_glyphs_xml", combined_sha, "menu-glyphs-junit-failed"

    # Verify instrumentation.txt terminal matching run-menu-glyph-fixture.sh.
    end = [line.strip() for line in inst_text.splitlines() if line.strip()]
    status_codes = [line for line in end if line.startswith("INSTRUMENTATION_STATUS_CODE:")]
    if end[-1:] != ["INSTRUMENTATION_CODE: -1"] or end.count("OK (1 test)") != 1 or status_codes != [
        "INSTRUMENTATION_STATUS_CODE: 1", "INSTRUMENTATION_STATUS_CODE: 0"
    ]:
        return "FAIL", "menu_glyphs_xml", combined_sha, "menu-glyphs-instrumentation-terminal-invalid"

    # Verify full PNG transport integrity on all 4 menu glyph PNGs.
    try:
        for fname, raw in png_raws.items():
            _verify_png_bytes(raw)
    except ValueError as exc:
        return "FAIL", "menu_glyphs_xml", combined_sha, f"menu-glyphs-png-corrupt:{exc}"

    return "PASS", "menu_glyphs_xml", combined_sha, None


def _verify_offline_feed_gate(attempt_view: ConfinedRoot):
    """Authoritative OfflineFeed gate: check_offline_feed_log.py JSON schema + offline-cache-fixture.sha256."""
    try:
        if not attempt_view.exists_or_link("offline-feed-path-audit.json"):
            return "NOT_RUN", "offline_feed_audit", None, "missing-offline-feed-audit"
        obj, audit_sha = attempt_view.read_json("offline-feed-path-audit.json", max_bytes=65536)
        if not attempt_view.exists_or_link("offline-cache-fixture.sha256"):
            return "FAIL", "offline_feed_audit", audit_sha, "missing-offline-cache-fixture-sha256"
        sha_text, fix_sha = attempt_view.read_text("offline-cache-fixture.sha256", max_bytes=16384)
    except SafeIOError as exc:
        return "INVALID", "offline_feed_audit", None, str(exc)

    combined_sha = verdict_v1.sha({"audit_sha256": audit_sha, "fixture_sha256": fix_sha})
    if not isinstance(obj, dict):
        return "FAIL", "offline_feed_audit", combined_sha, "offline-feed-audit-not-object"

    audit_ok = (
        obj.get("complete_window") is True
        and obj.get("marker_counts") == {"ready": 1, "begin": 1, "end": 1, "drain": 1}
        and obj.get("markers_ordered") is True
        and obj.get("capture_status") == "ok"
        and obj.get("harness_sentinels_match") is True
        and obj.get("private_path_matches") == 0
        and obj.get("source_basename_matches") == 0
        and type(obj.get("native_source_log_records")) is int
        and obj["native_source_log_records"] > 0
        and type(obj.get("captured_lines")) is int
        and obj["captured_lines"] > 0
        and type(obj.get("raw_line_count")) is int
        and obj["raw_line_count"] >= obj["captured_lines"]
        and obj.get("result") == "PASS"
    )
    if not audit_ok:
        return "FAIL", "offline_feed_audit", combined_sha, "offline-feed-audit-failed"

    parsed_fix = {}
    for line in [l.strip() for l in sha_text.splitlines() if l.strip()]:
        m = OFFLINE_SHA_LINE_RE.fullmatch(line)
        if not m or m.group(2) in parsed_fix:
            return "FAIL", "offline_feed_audit", combined_sha, "offline-cache-fixture-sha256-invalid"
        parsed_fix[m.group(2)] = m.group(1)
    if set(parsed_fix) != {"offline-cache-fixture.mp4", "offline-cache-fixture.ts"} or len(set(parsed_fix.values())) != 2:
        return "FAIL", "offline_feed_audit", combined_sha, "offline-cache-fixture-sha256-incomplete"

    return "PASS", "offline_feed_audit", combined_sha, None


def _verify_external_mp4_gate(attempt_view: ConfinedRoot, spec: dict):
    """Authoritative External MP4 gate: run.txt + rendered PNG + zero failure diagnostic files."""
    api = spec["api"]
    png_name = f"external-mp4-api{api}.png"
    try:
        if not attempt_view.exists_or_link("external-mp4"):
            return "NOT_RUN", "external_mp4_receipt", None, "missing-external-mp4-dir"
        ext_entries = attempt_view.list_dir("external-mp4")
        if not attempt_view.exists_or_link("external-mp4/run.txt"):
            return "NOT_RUN", "external_mp4_receipt", None, "missing-external-mp4-receipt"
        run_text, run_sha = attempt_view.read_text("external-mp4/run.txt", max_bytes=256 * 1024)
        if any(name.endswith("-diagnostics.txt") for name in ext_entries):
            return "FAIL", "external_mp4_receipt", run_sha, "external-mp4-failure-diagnostics-present"
        if not attempt_view.exists_or_link(f"external-mp4/{png_name}"):
            return "FAIL", "external_mp4_receipt", run_sha, f"missing-external-mp4-png:{png_name}"
        png_bytes, png_sha = attempt_view.read_bytes(f"external-mp4/{png_name}")
    except SafeIOError as exc:
        return "INVALID", "external_mp4_receipt", None, str(exc)

    combined_sha = verdict_v1.sha({"run_sha256": run_sha, "png_sha256": png_sha})
    uid_m = re.search(rf"API {api}, player uid=([0-9]+), provider uid=([0-9]+)", run_text)
    uid_ok = uid_m is not None and uid_m.group(1) != uid_m.group(2)
    run_ok = (
        uid_ok
        and "Rejected denied without opening the provider or resuming PlayerActivity" in run_text
        and "Rejected revoked without opening the provider or resuming PlayerActivity" in run_text
        and "Different-UID granted MP4 rendered; denied and revoked cases did not open the provider." in run_text
    )
    if not run_ok:
        return "FAIL", "external_mp4_receipt", combined_sha, "external-mp4-run-log-failed"
    try:
        _verify_png_bytes(png_bytes)
    except ValueError as exc:
        return "FAIL", "external_mp4_receipt", combined_sha, f"external-mp4-png-corrupt:{exc}"
    return "PASS", "external_mp4_receipt", combined_sha, None


def _verify_post_gate(attempt_view: ConfinedRoot, gate: str, spec: dict, candidate: dict, meta: dict, dev_info: dict):
    if gate == "watch-later-evidence":
        return _verify_watch_later_gate(attempt_view, dev_info)
    if gate == "clannad-recordings":
        return _verify_clannad_gate(attempt_view)
    if gate == "menu-glyphs":
        return _verify_menu_glyphs_gate(attempt_view)
    if gate == "hiwear-ime-host":
        return _verify_hiwear_ime_gate(attempt_view, spec, candidate, meta)
    if gate == "hiwear-manual-frames":
        return _verify_hiwear_manual_gate(attempt_view)
    if gate == "hiwear-account-frames":
        return _verify_hiwear_account_gate(attempt_view)
    if gate == "offline-feed-path-audit":
        return _verify_offline_feed_gate(attempt_view)
    if gate == "external-mp4":
        return _verify_external_mp4_gate(attempt_view, spec)
    return "INVALID", gate, None, f"unknown-post-gate:{gate}"


def _validate_avd_checkpoint(cp, spec: dict, expected_serial: str, expected_host_proc, *, origin: str):
    """Validate one AVD lifecycle checkpoint dict (serial, avd_name, sdk, abi, qemu, host_process_id, boot_id + witness)."""
    if not isinstance(cp, dict):
        return False, "checkpoint-not-object"
    if origin == ORIGIN_REAL_AVD and not is_valid_real_host_process_id(expected_host_proc):
        return False, "checkpoint-missing-or-invalid-real-host-process"
    if (
        cp.get("serial") != expected_serial
        or cp.get("avd_name") != spec["profile"]
        or str(cp.get("sdk")) != str(spec["api"])
        or cp.get("abi") != spec["abi"]
        or cp.get("qemu") is not True
        or cp.get("host_process_id") != expected_host_proc
    ):
        return False, "checkpoint-device-fields-mismatch"
    b_id = cp.get("boot_id")
    if derive_guest_identity(b_id) is None:
        return False, "checkpoint-invalid-boot-id"
    lines = parse_guest_witness_lines(cp.get("boot_id_witness"))
    if lines is None or len(lines) != 1 or lines[0].strip().lower() != b_id.strip().lower():
        return False, "checkpoint-invalid-boot-id-witness"
    return True, None


def _verify_attempt_timing(meta: dict):
    """Verify complete positive attempt timing evidence (duration_seconds + started_at + finished_at).

    Returns (ok, duration_seconds_or_None, started_at, finished_at, issue).
    """
    raw_dur = meta.get("duration_seconds")
    if (
        not isinstance(raw_dur, (int, float))
        or isinstance(raw_dur, bool)
        or not math.isfinite(raw_dur)
        or raw_dur <= 0
        or raw_dur > 86400
    ):
        return False, None, None, None, "missing-or-invalid-timing-duration"

    started_at = meta.get("started_at")
    finished_at = meta.get("finished_at")
    start_dt = parse_utc_timestamp(started_at)
    fin_dt = parse_utc_timestamp(finished_at)
    if start_dt is None or fin_dt is None:
        return False, None, started_at if isinstance(started_at, str) else None, finished_at if isinstance(finished_at, str) else None, "missing-or-invalid-timing-timestamps"

    elapsed = (fin_dt - start_dt).total_seconds()
    if elapsed < 0 or abs(elapsed - float(raw_dur)) > 5.0:
        return False, None, started_at, finished_at, "timing-duration-timestamp-contradiction"

    exp_dt = parse_utc_timestamp(meta.get("expires_at"))
    if exp_dt is not None and fin_dt > exp_dt:
        return False, None, started_at, finished_at, "timing-finished-after-expiry"

    return True, round(float(raw_dur), 3), started_at, finished_at, None


def _verify_guest_identity(
    attempt_view: ConfinedRoot,
    spec: dict,
    meta: dict,
    *,
    allow_preboot: bool,
    require_terminal_checkpoints: bool,
    allow_simulated: bool,
):
    """Independently verify raw guest-identity.json (schema v2), lifecycle checkpoints, and evidence origin.

    NEVER trusts self-reported meta['guest'] without matching raw boot/process witness.
    For `real-avd` evidence, requires a valid non-simulated `host_process_id`.
    Rejects simulated evidence unless `allow_simulated=True` is explicitly opted in.
    Returns (ok, recomputed_guest, raw_boot_id, raw_host_process_id, origin, digest, verified_checkpoints, issue).
    """
    try:
        if not attempt_view.exists_or_link("guest-identity.json"):
            return False, None, None, None, None, None, [], "missing-guest-identity-evidence"
        obj, digest = attempt_view.read_json("guest-identity.json", max_bytes=32768)
    except SafeIOError as exc:
        return False, None, None, None, None, None, [], str(exc)

    if not isinstance(obj, dict) or obj.get("schema") != 2:
        return False, None, None, None, None, digest, [], "invalid-guest-identity-schema"
    origin = obj.get("evidence_origin")
    if origin not in VALID_ORIGINS:
        return False, None, None, None, None, digest, [], "invalid-evidence-origin"
    if meta.get("evidence_origin") != origin:
        return False, None, None, None, origin, digest, [], "evidence-origin-contradiction"
    if not allow_simulated and origin != ORIGIN_REAL_AVD:
        return False, None, None, None, origin, digest, [], "simulated-evidence-rejected-in-real-mode"
    if obj.get("serial") != meta.get("serial"):
        return False, None, None, None, origin, digest, [], "guest-identity-serial-mismatch"

    host_proc = obj.get("host_process_id")
    if host_proc is not None:
        if not isinstance(host_proc, str) or not HOST_PROC_RE.fullmatch(host_proc):
            return False, None, None, None, origin, digest, [], "invalid-host-process-id"
    if origin == ORIGIN_REAL_AVD:
        if host_proc is None:
            return False, None, None, None, origin, digest, [], "missing-real-host-process-id"
        if not is_valid_real_host_process_id(host_proc):
            return False, None, None, host_proc, origin, digest, [], "simulated-host-process-in-real-mode"

    mode = obj.get("mode")
    source = obj.get("source")
    if mode == "boot-id":
        expected_source = "adb-kernel-boot-id" if origin == ORIGIN_REAL_AVD else "simulated-kernel-boot-id"
        if source != expected_source:
            return False, None, None, host_proc, origin, digest, [], "evidence-origin-contradiction"
        boot_id = obj.get("boot_id")
        witness = obj.get("boot_id_witness")
        recomputed = derive_guest_identity(boot_id)
        if recomputed is None:
            return False, None, None, host_proc, origin, digest, [], "invalid-raw-boot-id"
        lines = parse_guest_witness_lines(witness)
        if lines is None or len(lines) != 1 or lines[0].strip().lower() != boot_id.strip().lower():
            return False, None, None, host_proc, origin, digest, [], "invalid-boot-id-witness"
        if meta.get("guest") != recomputed:
            return False, recomputed, boot_id.strip().lower(), host_proc, origin, digest, [], "guest-digest-mismatch"

        # Validate pre-to-post AVD identity checkpoints.
        checkpoints = obj.get("checkpoints")
        if not isinstance(checkpoints, dict):
            return False, recomputed, boot_id.strip().lower(), host_proc, origin, digest, [], "missing-avd-checkpoints"
        unknown_cp = set(checkpoints) - set(REQUIRED_TERMINAL_CHECKPOINTS)
        if unknown_cp:
            return False, recomputed, boot_id.strip().lower(), host_proc, origin, digest, [], "unknown-avd-checkpoint"

        if require_terminal_checkpoints:
            if set(checkpoints) != set(REQUIRED_TERMINAL_CHECKPOINTS):
                return False, recomputed, boot_id.strip().lower(), host_proc, origin, digest, sorted(checkpoints), "incomplete-avd-identity-checkpoints"
        elif not allow_preboot and "pre_install" not in checkpoints:
            return False, recomputed, boot_id.strip().lower(), host_proc, origin, digest, sorted(checkpoints), "missing-pre-install-checkpoint"

        norm_boot = boot_id.strip().lower()
        pre_cp = checkpoints.get("pre_install")
        for cp_name, cp in checkpoints.items():
            cp_ok, cp_err = _validate_avd_checkpoint(cp, spec, meta.get("serial"), host_proc, origin=origin)
            if not cp_ok:
                return False, recomputed, norm_boot, host_proc, origin, digest, [], f"invalid-avd-checkpoint:{cp_name}:{cp_err}"
            if cp["boot_id"].strip().lower() != norm_boot:
                return False, recomputed, norm_boot, host_proc, origin, digest, [], f"avd-pre-post-identity-mismatch:{cp_name}"
            if pre_cp is not None and not checkpoints_agree(pre_cp, cp):
                return False, recomputed, norm_boot, host_proc, origin, digest, [], f"avd-pre-post-identity-mismatch:{cp_name}"

        return True, recomputed, norm_boot, host_proc, origin, digest, sorted(checkpoints), None

    if mode == "preboot-host-process" and allow_preboot:
        expected_source = "host-provisioner-process" if origin == ORIGIN_REAL_AVD else "simulated-host-provisioner-process"
        if obj.get("boot_id") is not None or obj.get("boot_id_witness") is not None:
            return False, None, None, host_proc, origin, digest, [], "preboot-mode-with-unexpected-boot-id"
        if source != expected_source or host_proc is None:
            return False, None, None, host_proc, origin, digest, [], "invalid-preboot-host-process-evidence"
        recomputed = derive_preboot_guest_identity(host_proc)
        if recomputed is None or meta.get("guest") != recomputed:
            return False, recomputed, None, host_proc, origin, digest, [], "preboot-guest-digest-mismatch"
        return True, recomputed, None, host_proc, origin, digest, [], None

    return False, None, None, host_proc, origin, digest, [], f"disallowed-guest-identity-mode:{mode}"


def collect_attempt(
    attempt_view: ConfinedRoot,
    lane_id: str,
    spec: dict,
    candidate: dict,
    policy_sha256: str,
    execution: int,
    *,
    allow_simulated: bool = False,
):
    """Collect and independently verify one confined attempt directory into a #371 v2 (ref, raw, issues, guest_obs) tuple."""
    issues = []
    try:
        meta, meta_sha = attempt_view.read_json("shard-execution-meta.json", max_bytes=256 * 1024)
    except SafeIOError as exc:
        raise CollectorError(str(exc)) from exc
    if not isinstance(meta, dict):
        raise CollectorError("shard-execution-meta-not-object")

    conclusion = meta.get("conclusion")
    if conclusion not in VALID_CONCLUSIONS:
        conclusion = "failure"
        issues.append("invalid-meta-conclusion")

    meta_origin = meta.get("evidence_origin")
    if meta_origin not in VALID_ORIGINS:
        issues.append("invalid-meta-evidence-origin")
    elif not allow_simulated and meta_origin != ORIGIN_REAL_AVD:
        issues.append("simulated-evidence-rejected-in-real-mode")

    timing_ok, verified_dur, started_at, finished_at, timing_issue = _verify_attempt_timing(meta)
    if timing_issue and conclusion == "success":
        issues.append(timing_issue)

    # Cross-attempt / cross-lane identity consistency check on execution metadata.
    meta_identity_ok = (
        meta.get("lane_id") == lane_id
        and meta.get("execution") == execution
        and meta.get("workflow") == spec["workflow"]
        and meta.get("device_id") == spec["device_id"]
        and meta.get("api") == spec["api"]
        and meta.get("abi") == spec["abi"]
        and meta.get("shard") == spec["shard"]
    )
    if not meta_identity_ok:
        issues.append("cross-attempt-or-lane-meta-mismatch")

    binding = {
        "workflow": meta.get("workflow", spec["workflow"]),
        "run": meta["run"],
        "run_attempt": meta["run_attempt"],
        "job": meta["job"],
        "runner": meta["runner"],
        "device_id": meta.get("device_id", spec["device_id"]),
        "api": meta.get("api", spec["api"]),
        "abi": meta.get("abi", spec["abi"]),
        "shard": meta.get("shard", spec["shard"]),
        "guest": None,  # Populated ONLY from independently verified raw guest-identity.json!
        "execution": execution,
    }
    pair = copy.deepcopy(meta.get("pair"))
    digests = {}
    methods = {}
    skip_details = {}
    gates = {}
    guest_obs = {
        "boot_id": None,
        "host_process_id": None,
        "serial": meta.get("serial"),
        "evidence_origin": meta_origin if meta_origin in VALID_ORIGINS else None,
        "duration_seconds": verified_dur,
        "started_at": started_at,
        "finished_at": finished_at,
        "timing_valid": timing_ok,
        "checkpoints": [],
        "run": binding["run"],
        "run_attempt": binding["run_attempt"],
        "job": binding["job"],
        "runner": binding["runner"],
        "pair": copy.deepcopy(pair) if isinstance(pair, dict) else None,
    }

    # Case 1: Explicit platform-not-started observation.
    try:
        has_not_started = attempt_view.exists_or_link("platform-not-started.json")
    except SafeIOError as exc:
        raise CollectorError(str(exc)) from exc
    if meta.get("platform_not_started") is True and has_not_started:
        try:
            ns_obj, ns_sha = attempt_view.read_json("platform-not-started.json", max_bytes=16384)
        except SafeIOError as exc:
            raise CollectorError(str(exc)) from exc
        if (
            isinstance(ns_obj, dict)
            and ns_obj.get("platform_not_started") is True
            and ns_obj.get("lane") == lane_id
            and conclusion == "skipped"
            and meta_identity_ok
            and (allow_simulated or meta_origin == ORIGIN_REAL_AVD)
        ):
            digests["platform_not_started"] = ns_sha
            raw = _build_raw(candidate, policy_sha256, lane_id, spec, binding, None, {}, {}, {}, meta, digests, False)
            ref = {
                "binding": binding,
                "conclusion": "skipped",
                "kind": "not-run",
                "proof": {"platform-not-started": ns_sha},
                "pair": None,
                "receipt_sha256": verdict_v1.sha(raw),
            }
            return ref, raw, issues, guest_obs

    # Case 2: Inspect preflight receipt & raw guest-identity.json independently.
    pf_state, pf_sha, pf_issue = _verify_preflight_file(attempt_view, spec, candidate, meta)
    if pf_sha:
        digests["preflight_receipt"] = pf_sha
    if pf_issue:
        issues.append(pf_issue)

    (
        guest_ok,
        verified_guest,
        raw_boot_id,
        raw_host_proc,
        verified_origin,
        guest_ev_sha,
        verified_cps,
        guest_issue,
    ) = _verify_guest_identity(
        attempt_view,
        spec,
        meta,
        allow_preboot=(pf_state == "FAILURE"),
        require_terminal_checkpoints=(conclusion == "success"),
        allow_simulated=allow_simulated,
    )
    if guest_ev_sha:
        digests["guest_identity"] = guest_ev_sha
    if guest_issue:
        issues.append(guest_issue)
    guest_obs = {
        "boot_id": raw_boot_id,
        "host_process_id": raw_host_proc,
        "serial": meta.get("serial"),
        "evidence_origin": verified_origin or (meta_origin if meta_origin in VALID_ORIGINS else None),
        "duration_seconds": verified_dur,
        "started_at": started_at,
        "finished_at": finished_at,
        "timing_valid": timing_ok,
        "checkpoints": verified_cps,
        "run": binding["run"],
        "run_attempt": binding["run_attempt"],
        "job": binding["job"],
        "runner": binding["runner"],
        "pair": copy.deepcopy(pair) if isinstance(pair, dict) else None,
    }
    if guest_ok and verified_guest is not None:
        binding["guest"] = verified_guest

    if pf_state == "FAILURE":
        expected_pf = f"emulator-preflight-{meta.get('serial')}-attempt{execution}.json"
        dir_names = set(attempt_view.list_dir())
        clean_pre_apk = (
            meta_identity_ok
            and guest_ok
            and not meta.get("apk_installed")
            and not meta.get("instrumentation_started")
            and dir_names <= {expected_pf, "guest-identity.json", "infra-failure.txt", "shard-execution-meta.json"}
            and binding["guest"] is not None
            and conclusion == "failure"
        )
        if clean_pre_apk:
            raw = _build_raw(candidate, policy_sha256, lane_id, spec, binding, pair, {}, {}, {}, meta, digests, False)
            ref = {
                "binding": binding,
                "conclusion": "failure",
                "kind": "pre-apk-emulator-infra",
                "proof": {
                    "first-failure": pf_sha,
                    "pre-apk-infra-receipt": pf_sha,
                    "no-app-installed": verdict_v1.sha({"dir_entries": sorted(dir_names), "apk_installed": False}),
                    "no-product-execution": verdict_v1.sha({"methods": 0, "gates": 0}),
                    "retained-first-attempt": meta_sha,
                },
                "pair": copy.deepcopy(pair),
                "receipt_sha256": verdict_v1.sha(raw),
            }
            return ref, raw, issues, guest_obs
        issues.append("preflight-failure-with-post-install-artifacts-or-missing-guest")

    # Case 3: Verify device_info, status_json, cold-start, JUnit XML, and all authoritative post-gates.
    dev_ok, dev_info, dev_sha, is_watch, dev_issue = _verify_device_info(attempt_view, spec)
    if dev_sha:
        digests["device_info"] = dev_sha
    if dev_issue:
        issues.append(dev_issue)

    status_commit_ok = True
    try:
        if attempt_view.exists_or_link("status.json"):
            status_obj, status_sha = attempt_view.read_json("status.json", max_bytes=256 * 1024)
            digests["status_json"] = status_sha
            if not isinstance(status_obj, dict) or status_obj.get("commit") != candidate["merge"]:
                status_commit_ok = False
                issues.append("status-json-commit-mismatch")
    except SafeIOError as exc:
        status_commit_ok = False
        issues.append(str(exc))

    cs_status, cs_sha, cs_issue = _verify_cold_start(attempt_view)
    if cs_sha:
        digests["cold_start_log"] = cs_sha
    if cs_issue:
        issues.append(cs_issue)
    if cs_status in ("PASS", "FAIL"):
        gates["cold-start"] = cs_status

    parsed_methods, parsed_skips, junit_sha, contract_ok, junit_issue = _verify_junit(attempt_view, spec, is_watch)
    if junit_sha:
        digests["junit_xml"] = junit_sha
    if junit_issue:
        issues.append(junit_issue)
    if parsed_methods is not None:
        methods = parsed_methods
        skip_details = parsed_skips
        gates["junit-contract"] = "PASS" if contract_ok else "FAIL"

    post_gate_failures = []
    integrity_violations = []
    if not meta_identity_ok:
        integrity_violations.append("cross-attempt-or-lane-meta-mismatch")
    if conclusion == "success" and not timing_ok:
        integrity_violations.append(timing_issue or "missing-or-invalid-timing-evidence")
    if not guest_ok or binding["guest"] is None:
        integrity_violations.append(guest_issue or "missing-real-guest-identity")
    if pf_state != "READY":
        integrity_violations.append(pf_issue or "preflight-not-ready")
    if not dev_ok:
        integrity_violations.append(dev_issue or "device-info-invalid")
    if not status_commit_ok:
        integrity_violations.append("status-json-invalid-or-cross-commit")
    if cs_status == "INVALID":
        integrity_violations.append(cs_issue or "cold-start-invalid")
    if junit_issue and junit_issue.startswith((
        "unreadable-or-symlink", "confined-dir-open-failed", "concurrent-write-race",
        "invalid-regular-file", "invalid-junit-xml", "unexpected-junit-methods",
    )):
        integrity_violations.append(junit_issue)

    gate_exits_meta = meta.get("gate_exits") if isinstance(meta.get("gate_exits"), dict) else {}
    for g in spec["gates"]:
        if g in ("cold-start", "junit-contract"):
            continue
        g_status, ev_role, g_sha, g_issue = _verify_post_gate(attempt_view, g, spec, candidate, meta, dev_info)
        if g_sha:
            digests[ev_role] = g_sha
        if g_issue:
            issues.append(g_issue)
        recorded_rc = gate_exits_meta.get(g)
        if g_status == "PASS" and recorded_rc is not None and recorded_rc != 0:
            g_status = "FAIL"
            issues.append(f"gate-nonzero-exit:{g}:{recorded_rc}")
        if g_status == "INVALID":
            integrity_violations.append(g_issue or f"invalid-gate-evidence:{g}")
        elif g_status in ("PASS", "FAIL", "NOT_RUN"):
            gates[g] = g_status
            if g_status == "FAIL":
                post_gate_failures.append(g)

    missing_req_ev = set(spec["required_evidence"]) - set(digests)
    if missing_req_ev:
        issues.append("missing-required-evidence:" + ",".join(sorted(missing_req_ev)))

    if not digests:
        digests["execution_meta"] = meta_sha

    has_product_failure = any(st in ("FAIL", "ERROR") for st in methods.values()) or cs_status == "FAIL"
    inst_exit = meta.get("instrumentation_exit", 0)
    ime_exit = meta.get("hiwear_ime_host_exit", 0)

    if "simulated-evidence-rejected-in-real-mode" in issues:
        kind = "unknown"
        terminal = False
        proof = {}
    elif conclusion == "cancelled":
        kind = "cancelled"
        terminal = False
        proof = {"platform-cancelled": meta_sha}
    elif conclusion == "timed_out" or inst_exit == 124:
        kind = "timeout"
        terminal = False
        try:
            inst_sha = attempt_view.read_bytes("instrumentation.txt")[1] if attempt_view.exists_or_link("instrumentation.txt") else meta_sha
        except SafeIOError:
            inst_sha = meta_sha
        proof = {"deadline": meta_sha, "unfinished-terminal": inst_sha}
        if conclusion not in ("timed_out", "failure"):
            kind = "unknown"
            proof = {}
            issues.append("timeout-with-success-conclusion")
    elif (
        conclusion == "success"
        and not integrity_violations
        and not missing_req_ev
        and inst_exit == 0
        and ime_exit == 0
        and cs_status == "PASS"
        and contract_ok is True
        and set(gates) == set(spec["gates"])
        and all(val == "PASS" for val in gates.values())
        and binding["guest"] is not None
        and pair is not None
    ):
        kind = "terminal"
        terminal = True
        proof = {
            "runner-terminal": digests["junit_xml"],
            "method-contract": verdict_v1.sha({"methods": methods, "skip_details": skip_details}),
            "postgate-closure": verdict_v1.sha({"gates": gates, "required_evidence": sorted(spec["required_evidence"])}),
        }
    elif conclusion == "failure" and not integrity_violations and has_product_failure:
        kind = "product"
        terminal = False
        first_fail_sha = digests.get("junit_xml") or digests.get("cold_start_log") or meta_sha
        proof = {
            "first-failure": first_fail_sha,
            "product-behavior": verdict_v1.sha({
                "failed_methods": sorted(m for m, st in methods.items() if st in ("FAIL", "ERROR")),
                "cold_start": cs_status,
            }),
        }
    elif conclusion == "failure" and not integrity_violations and contract_ok is True and cs_status == "PASS" and (post_gate_failures or ime_exit != 0):
        kind = "fixture"
        terminal = False
        proof = {
            "first-failure": meta_sha,
            "fixture-isolation": verdict_v1.sha({"failed_gates": sorted(post_gate_failures), "ime_exit": ime_exit}),
        }
    else:
        kind = "unknown"
        terminal = False
        proof = {}
        if conclusion == "success":
            issues.append("claimed-success-failed-independent-verification")

    raw = _build_raw(candidate, policy_sha256, lane_id, spec, binding, pair, methods, skip_details, gates, meta, digests, terminal)
    ref = {
        "binding": binding,
        "conclusion": conclusion,
        "kind": kind,
        "proof": proof,
        "pair": copy.deepcopy(pair),
        "receipt_sha256": verdict_v1.sha(raw),
    }
    return ref, raw, issues, guest_obs


def _build_raw(candidate, policy_sha256, lane_id, spec, binding, pair, methods, skip_details, gates, meta, digests, terminal):
    return {
        "candidate": copy.deepcopy(candidate),
        "policy": policy_sha256,
        "lane": lane_id,
        "profile": spec["profile"],
        "binding": copy.deepcopy(binding),
        "pair": copy.deepcopy(pair),
        "methods": methods,
        "skip_details": skip_details,
        "gates": gates,
        "counts": {
            "pass": sum(st == "PASS" for st in methods.values()),
            "fail": sum(st == "FAIL" for st in methods.values()),
            "error": sum(st == "ERROR" for st in methods.values()),
            "skip": sum(st == "SKIP" for st in methods.values()),
        },
        "evidence": {
            "observed_at": meta["observed_at"],
            "expires_at": meta["expires_at"],
            "expired": bool(meta.get("expired", False)),
            "digests": digests,
        },
        "terminal": terminal,
    }


def _is_pos_int(val) -> bool:
    return isinstance(val, int) and not isinstance(val, bool) and val >= 1


def verify_trusted_round_witness(
    witness,
    *,
    policy: dict,
    policy_sha256: str,
    required_lanes,
    observed_runs: list,
    observed_pair_details: dict,
    lane_artifact_digests: dict,
    lane_attempt_obs: dict,
):
    """Verify an out-of-band trusted provenance witness against independently collected raw evidence.

    NEVER reads witness data from inside `artifacts_root`.
    Requires ALL of:
      1. Trusted CI producer identity (`github-actions`, `server-api`, trusted issuer, pinned repo/workflow);
      2. Pinned candidate & `policy_sha256`;
      3. Server-side `(run, run_attempt)` matching every lane;
      4. Server-side APK pair artifact ID & digests matching the observed APK pair;
      5. Server-side per-lane `job`, non-local `runner`, unique `artifact_id`, exact confined tree
         `artifact_sha256`, and independent host-OS AVD process witness (`qemu_pid`, `process_start_ticks`,
         `host_process_id`, `serial`, `avd_name`, `boot_id`) for every attempt.

    Returns `(verified: bool, issues: list[str], witness_meta: dict)`.
    """
    if witness is None:
        return False, ["missing-independent-trusted-witness"], {}
    if (
        not isinstance(witness, dict)
        or witness.get("schema") != 1
        or witness.get("kind") != "ci-trusted-real-avd-round-witness"
    ):
        return False, ["invalid-trusted-witness-schema"], {}

    issues = []
    candidate = policy["candidate"]
    repo = candidate["repository"]
    req_lanes = sorted(required_lanes)

    # 1. Trusted producer identity
    prod = witness.get("producer")
    expected_workflows = {policy["lanes"][lid]["workflow"] for lid in req_lanes if lid in policy["lanes"]}
    if not isinstance(prod, dict):
        issues.append("witness-missing-producer")
    else:
        if prod.get("platform") != "github-actions":
            issues.append("witness-untrusted-producer-platform")
        if prod.get("trust_source") != "server-api":
            issues.append("witness-untrusted-source")
        if prod.get("issuer") not in TRUSTED_WITNESS_ISSUERS:
            issues.append("witness-untrusted-issuer")
        if prod.get("repository") != repo:
            issues.append("witness-producer-repository-mismatch")
        if prod.get("workflow") not in expected_workflows:
            issues.append("witness-producer-workflow-mismatch")
        wref = prod.get("workflow_ref")
        if not isinstance(wref, str) or not wref.startswith(f"{repo}/") or "@" not in wref:
            issues.append("witness-invalid-workflow-ref")

    # 2. Candidate & policy pin
    try:
        verdict_v1.candidate(witness.get("candidate"))
        if verdict_v1.sha(witness.get("candidate")) != verdict_v1.sha(candidate):
            issues.append("witness-candidate-mismatch")
    except (verdict_v1.Invalid, TypeError, KeyError):
        issues.append("witness-invalid-candidate")
    if witness.get("policy_sha256") != policy_sha256:
        issues.append("witness-policy-sha-mismatch")

    # 3. Server-side run / run_attempt
    w_run = witness.get("run")
    w_attempt = witness.get("run_attempt")
    if not _is_pos_int(w_run) or not _is_pos_int(w_attempt):
        issues.append("witness-invalid-run-attempt")
    elif observed_runs != [[w_run, w_attempt]]:
        issues.append("witness-run-attempt-mismatch")

    # 4. Server-side APK pair artifact witness
    w_apk = witness.get("apk_pair_artifact")
    obs_pairs = list(observed_pair_details.values())
    apk_artifact_id = None
    if not isinstance(w_apk, dict) or len(obs_pairs) != 1:
        issues.append("witness-missing-or-ambiguous-apk-pair")
    else:
        obs_pair = obs_pairs[0]
        apk_ok = (
            _is_pos_int(w_apk.get("artifact_id"))
            and _is_pos_int(w_apk.get("producer_run"))
            and _is_pos_int(w_apk.get("producer_attempt"))
            and _is_pos_int(w_apk.get("producer_job"))
            and w_apk.get("producer_run") == w_run
            and w_apk.get("producer_attempt") <= (w_attempt or 0)
            and w_apk.get("artifact_id") == obs_pair.get("artifact_id")
            and w_apk.get("producer_run") == obs_pair.get("producer_run")
            and w_apk.get("producer_attempt") == obs_pair.get("producer_attempt")
            and w_apk.get("producer_job") == obs_pair.get("producer_job")
            and w_apk.get("archive_sha256") == obs_pair.get("archive_sha256")
            and w_apk.get("app_sha256") == obs_pair.get("app_sha256")
            and w_apk.get("test_sha256") == obs_pair.get("test_sha256")
            and w_apk.get("recipe_sha256") == obs_pair.get("recipe_sha256")
            and H64_RE.fullmatch(str(w_apk.get("archive_sha256", ""))) is not None
            and H64_RE.fullmatch(str(w_apk.get("app_sha256", ""))) is not None
            and H64_RE.fullmatch(str(w_apk.get("test_sha256", ""))) is not None
        )
        if apk_ok:
            apk_artifact_id = w_apk["artifact_id"]
        else:
            issues.append("witness-apk-pair-mismatch")

    # 5. Server-side per-lane job, runner, artifact digest & independent host AVD process witness
    w_lanes = witness.get("lanes")
    lane_artifact_ids = []
    witnessed_host_procs = []
    if not isinstance(w_lanes, dict) or not (set(req_lanes) <= set(w_lanes)):
        issues.append("witness-missing-required-lanes")
    else:
        seen_art_ids = {apk_artifact_id} if apk_artifact_id is not None else set()
        for lid in req_lanes:
            lw = w_lanes.get(lid)
            att_map = lane_attempt_obs.get(lid) or {}
            if not isinstance(lw, dict) or not att_map:
                issues.append(f"witness-lane-incomplete:{lid}")
                continue
            l_job = lw.get("job")
            l_runner = lw.get("runner")
            l_art_id = lw.get("artifact_id")
            l_art_sha = lw.get("artifact_sha256")
            if not _is_pos_int(l_job):
                issues.append(f"witness-invalid-job:{lid}")
            if (
                not isinstance(l_runner, str)
                or not l_runner.strip()
                or l_runner.strip().lower().startswith(("local", "sim", "mock", "fake"))
            ):
                issues.append(f"witness-untrusted-runner:{lid}")
            if not _is_pos_int(l_art_id) or l_art_id in seen_art_ids:
                issues.append(f"witness-invalid-or-duplicate-artifact-id:{lid}")
            else:
                seen_art_ids.add(l_art_id)
                lane_artifact_ids.append(l_art_id)
            expected_tree_sha = lane_artifact_digests.get(lid)
            if not isinstance(l_art_sha, str) or not H64_RE.fullmatch(l_art_sha) or l_art_sha != expected_tree_sha:
                issues.append(f"witness-artifact-digest-mismatch:{lid}")

            avd_map = lw.get("avd_host_process")
            if not isinstance(avd_map, dict):
                issues.append(f"witness-missing-avd-host-process:{lid}")
                continue

            expected_profile = policy["lanes"][lid]["profile"]
            for idx, obs in sorted(att_map.items()):
                if obs.get("job") != l_job:
                    issues.append(f"witness-job-mismatch:{lid}:attempt-{idx}")
                if obs.get("runner") != l_runner:
                    issues.append(f"witness-runner-mismatch:{lid}:attempt-{idx}")
                aw = avd_map.get(f"attempt-{idx}")
                if not isinstance(aw, dict):
                    issues.append(f"witness-missing-attempt-host-process:{lid}:attempt-{idx}")
                    continue
                q_pid = aw.get("qemu_pid")
                q_ticks = aw.get("process_start_ticks")
                hp_id = aw.get("host_process_id")
                expected_hp = f"qemu-pid:{q_pid}:start:{q_ticks}" if (_is_pos_int(q_pid) and _is_pos_int(q_ticks)) else None
                if (
                    expected_hp is None
                    or hp_id != expected_hp
                    or not is_valid_real_host_process_id(hp_id)
                    or obs.get("host_process_id") != hp_id
                ):
                    issues.append(f"witness-host-process-mismatch:{lid}:attempt-{idx}")
                else:
                    witnessed_host_procs.append(hp_id)
                if aw.get("serial") != obs.get("serial") or aw.get("avd_name") != expected_profile:
                    issues.append(f"witness-avd-device-mismatch:{lid}:attempt-{idx}")
                if obs.get("boot_id") is not None and aw.get("boot_id") != obs.get("boot_id"):
                    issues.append(f"witness-boot-id-mismatch:{lid}:attempt-{idx}")

    issues = sorted(set(issues))
    structure_matched = len(issues) == 0
    meta = {
        "run": w_run if _is_pos_int(w_run) else None,
        "run_attempt": w_attempt if _is_pos_int(w_attempt) else None,
        "apk_artifact_id": apk_artifact_id,
        "lane_artifact_ids": sorted(lane_artifact_ids),
        "host_process_ids": sorted(witnessed_host_procs),
    }
    return structure_matched, issues, meta


def collect_and_evaluate(
    policy: dict,
    policy_sha256: str,
    artifacts_root: Path,
    now_utc: str,
    *,
    compare_monolithic: str = None,
    compare_shard_group: str = None,
    allow_simulated: bool = False,
    trusted_witness: dict = None,
):
    """Collect raw shard directories under confined artifacts_root and evaluate via PR #371.

    Separates structural protocol verification (`structural_evidence_valid`) from independent
    real-device provenance verification (`trusted_witness_verified` / `real_android_verified`):
    - By default `allow_simulated=False` rejects simulated artifacts structurally;
    - Without an out-of-band `trusted_witness` proving trusted CI producer, server-side
      run/attempt/job/artifact digests, and host-OS AVD process identity, `real_android_verified`
      is ALWAYS `False` (format-complete local files NEVER self-certify as real Android!).
    """
    verdict_v1.check(verdict_v1.sha(policy) == policy_sha256, "policy-pin-mismatch")
    candidate = policy.get("candidate")
    verdict_v1.candidate(candidate)

    inventory = {
        "version": 2,
        "candidate": copy.deepcopy(candidate),
        "policy": policy_sha256,
        "lanes": {},
    }
    receipts = {"version": 2, "entries": {}}
    diagnostics = {}
    observed_boot_ids = {}  # boot_id -> list[(lane_id, execution)]
    observed_host_procs = {}  # host_process_id -> list[(lane_id, execution)]
    observed_origins = set()
    observed_pairs = {}  # pair_sha256 -> pair
    observed_runs = set()  # (run, run_attempt)
    observed_jobs = set()  # (run, run_attempt, job)
    verified_checkpoints = {}  # lane_id -> {execution: sorted checkpoint names}
    lane_timing = {}  # lane_id -> {duration_seconds, started_at, finished_at, valid}
    lane_durations = {}
    lane_artifact_digests = {}  # lane_id -> confined tree sha256
    lane_attempt_obs = {}  # lane_id -> {execution: guest_obs}

    try:
        root_ctx = ConfinedRoot(Path(artifacts_root))
    except SafeIOError as exc:
        verdict = {
            "version": 2,
            "shadow_only": True,
            "merge_authorized": False,
            "replace_existing_gate": False,
            "evidence_complete_and_green": False,
            "status": "UNKNOWN",
            "reason": str(exc),
        }
        return {
            "inventory": inventory,
            "inventory_sha256": verdict_v1.sha(inventory),
            "receipts": receipts,
            "verdict": verdict,
            "diagnostics": {"_root": [str(exc)]},
            "evidence_origin": "mixed-or-unknown",
            "simulated_evidence_only": False,
            "structural_evidence_valid": False,
            "witness_structure_matched": False,
            "trusted_witness_verified": False,
            "trusted_witness_issues": ["missing-independent-trusted-witness"] if trusted_witness is None else [str(exc)],
            "trusted_witness_meta": {},
            "real_android_verified": False,
            "lane_durations": {},
            "lane_timing": {},
            "lane_artifact_digests": {},
            "observed_boot_ids": [],
            "observed_host_procs": [],
            "observed_pairs": [],
            "observed_pair_details": {},
            "observed_runs": [],
            "observed_jobs": [],
            "verified_checkpoints": {},
        }

    with root_ctx as root_view:
        for lane_id, spec in sorted(policy["lanes"].items()):
            if not spec["required"]:
                inventory["lanes"][lane_id] = {"job_conclusion": "skipped", "attempts": []}
                diagnostics[lane_id] = []
                continue

            try:
                has_lane = root_view.exists_or_link(lane_id)
            except SafeIOError as exc:
                inventory["lanes"][lane_id] = {"job_conclusion": "unknown", "attempts": []}
                diagnostics[lane_id] = [str(exc)]
                continue

            if not has_lane:
                inventory["lanes"][lane_id] = {"job_conclusion": "unknown", "attempts": []}
                diagnostics[lane_id] = ["missing-lane-artifact-dir"]
                continue

            try:
                lane_view = root_view.open_subroot(lane_id)
            except SafeIOError as exc:
                inventory["lanes"][lane_id] = {"job_conclusion": "unknown", "attempts": []}
                diagnostics[lane_id] = [str(exc)]
                continue

            with lane_view:
                lane_issues = []
                attempt_names = []
                job_conclusion = "unknown"
                tree_digest_ok = True
                if trusted_witness is not None:
                    try:
                        lane_artifact_digests[lane_id] = compute_confined_tree_digest(lane_view)
                    except SafeIOError as exc:
                        lane_issues.append(str(exc))
                        tree_digest_ok = False

                try:
                    has_summary = lane_view.exists_or_link("lane-execution.json")
                except SafeIOError as exc:
                    has_summary = False
                    lane_issues.append(str(exc))

                if has_summary:
                    try:
                        summary, _ = lane_view.read_json("lane-execution.json", max_bytes=65536)
                        if isinstance(summary, dict):
                            job_conclusion = summary.get("job_conclusion", "unknown")
                            if job_conclusion not in VALID_CONCLUSIONS | {"unknown"}:
                                job_conclusion = "unknown"
                                lane_issues.append("invalid-lane-job-conclusion")
                            declared_names = []
                            for idx, item in enumerate(summary.get("attempts", []), 1):
                                sub = item.get("dir") if isinstance(item, dict) else None
                                expected_name = f"attempt-{idx}"
                                if sub != expected_name:
                                    lane_issues.append(f"tampered-attempt-dir-name:{sub}")
                                    job_conclusion = "unknown"
                                    continue
                                declared_names.append(expected_name)
                                attempt_names.append((idx, expected_name))
                            on_disk_attempts = sorted(
                                name for name in lane_view.list_dir()
                                if re.fullmatch(r"attempt-[1-9][0-9]*", name)
                            )
                            if on_disk_attempts != sorted(declared_names):
                                lane_issues.append("attempt-directory-history-mismatch")
                                job_conclusion = "unknown"
                        else:
                            lane_issues.append("lane-execution-not-object")
                    except SafeIOError as exc:
                        lane_issues.append(str(exc))
                        job_conclusion = "unknown"
                else:
                    for idx in (1, 2):
                        aname = f"attempt-{idx}"
                        if lane_view.exists_or_link(aname):
                            attempt_names.append((idx, aname))

                refs = []
                for idx, aname in attempt_names:
                    try:
                        attempt_view = lane_view.open_subroot(aname)
                    except SafeIOError as exc:
                        lane_issues.append(f"attempt-{idx}:{exc}")
                        job_conclusion = "unknown"
                        continue
                    with attempt_view:
                        try:
                            ref, raw, a_issues, guest_obs = collect_attempt(
                                attempt_view, lane_id, spec, candidate, policy_sha256, idx,
                                allow_simulated=allow_simulated,
                            )
                            refs.append(ref)
                            receipts["entries"][ref["receipt_sha256"]] = raw
                            lane_attempt_obs.setdefault(lane_id, {})[idx] = guest_obs
                            if guest_obs.get("boot_id") is not None:
                                observed_boot_ids.setdefault(guest_obs["boot_id"], []).append((lane_id, idx))
                            if guest_obs.get("host_process_id") is not None:
                                observed_host_procs.setdefault(guest_obs["host_process_id"], []).append((lane_id, idx))
                            if guest_obs.get("evidence_origin") is not None:
                                observed_origins.add(guest_obs["evidence_origin"])
                            if guest_obs.get("checkpoints"):
                                verified_checkpoints.setdefault(lane_id, {})[idx] = list(guest_obs["checkpoints"])
                            if isinstance(guest_obs.get("run"), int) and isinstance(guest_obs.get("run_attempt"), int):
                                observed_runs.add((guest_obs["run"], guest_obs["run_attempt"]))
                                if isinstance(guest_obs.get("job"), int):
                                    observed_jobs.add((guest_obs["run"], guest_obs["run_attempt"], guest_obs["job"]))
                            if isinstance(guest_obs.get("pair"), dict):
                                p_sha = verdict_v1.sha(guest_obs["pair"])
                                observed_pairs[p_sha] = copy.deepcopy(guest_obs["pair"])
                            if guest_obs.get("timing_valid") and guest_obs.get("duration_seconds") is not None:
                                prev_t = lane_timing.get(lane_id)
                                total_d = round(
                                    (prev_t["duration_seconds"] if prev_t and prev_t.get("duration_seconds") is not None else 0.0)
                                    + float(guest_obs["duration_seconds"]),
                                    3,
                                )
                                lane_timing[lane_id] = {
                                    "duration_seconds": total_d,
                                    "started_at": prev_t["started_at"] if prev_t and prev_t.get("started_at") else guest_obs.get("started_at"),
                                    "finished_at": guest_obs.get("finished_at"),
                                    "valid": (prev_t["valid"] if prev_t is not None else True),
                                }
                                lane_durations[lane_id] = total_d
                            else:
                                lane_timing[lane_id] = {
                                    "duration_seconds": None,
                                    "started_at": guest_obs.get("started_at"),
                                    "finished_at": guest_obs.get("finished_at"),
                                    "valid": False,
                                }
                                lane_durations.pop(lane_id, None)
                            for msg in a_issues:
                                lane_issues.append(f"attempt-{idx}:{msg}")
                        except CollectorError as exc:
                            lane_issues.append(f"attempt-{idx}:{exc}")
                            job_conclusion = "unknown"

                if not tree_digest_ok:
                    job_conclusion = "unknown"
                elif refs and job_conclusion == "unknown" and not has_summary:
                    job_conclusion = refs[-1]["conclusion"]

                inventory["lanes"][lane_id] = {
                    "job_conclusion": job_conclusion,
                    "attempts": refs,
                }
                diagnostics[lane_id] = lane_issues

    inventory_sha256 = verdict_v1.sha(inventory)
    try:
        verdict = verdict_v2.evaluate_v2(
            policy,
            inventory,
            receipts,
            policy_sha256,
            inventory_sha256,
            now_utc,
        )
        if compare_monolithic and compare_shard_group:
            cmp_out = verdict_v2.compare_monolithic_and_sharded(
                verdict, policy, inventory, receipts, compare_monolithic, compare_shard_group
            )
            verdict["monolithic_vs_sharded"] = cmp_out
            if cmp_out["comparison"] != "EQUIVALENT_PASS":
                verdict["evidence_complete_and_green"] = False
    except (ValueError, OSError, TypeError, RecursionError) as exc:
        reason = str(exc) if isinstance(exc, verdict_v1.Invalid) else "invalid-collected-evidence"
        verdict = {
            "version": 2,
            "shadow_only": True,
            "merge_authorized": False,
            "replace_existing_gate": False,
            "evidence_complete_and_green": False,
            "status": "UNKNOWN",
            "reason": reason,
        }

    # Independent cross-attempt / cross-shard raw guest identity collision guard:
    # Even if two attempts reported different boot_ids (or one was preboot-host-process and one
    # was boot-id), sharing the SAME host_process_id OR same raw boot_id MUST fail closed!
    colliding_lanes = set()
    for boot_id, owners in observed_boot_ids.items():
        if len(owners) > 1:
            for lid, _ in owners:
                colliding_lanes.add(lid)
                diagnostics.setdefault(lid, []).append("shared-raw-boot-id")
    for proc_id, owners in observed_host_procs.items():
        if len(owners) > 1:
            for lid, _ in owners:
                colliding_lanes.add(lid)
                diagnostics.setdefault(lid, []).append("shared-host-process-identity")

    if colliding_lanes and "lanes" in verdict:
        verdict["evidence_complete_and_green"] = False
        for lid in colliding_lanes:
            if lid in verdict["lanes"]:
                verdict["lanes"][lid]["status"] = "UNKNOWN"
                verdict["lanes"][lid]["reason"] = "shared-raw-guest-identity"
        for gid, grp in verdict.get("shard_groups", {}).items():
            if set(grp.get("shards", {})) & colliding_lanes:
                grp["status"] = "UNKNOWN"
                reasons = set(grp.get("reasons", []))
                reasons.add("cross-shard-shared-guest")
                grp["reasons"] = sorted(reasons)
        if "monolithic_vs_sharded" in verdict:
            cmp_out = verdict["monolithic_vs_sharded"]
            cmp_out["comparison"] = "INCOMPLETE_EVIDENCE"
            reasons = set(cmp_out.get("reasons", []))
            reasons.add("shared-raw-guest-identity")
            cmp_out["reasons"] = sorted(reasons)

    # Reject mixed real + simulated evidence across lanes/attempts (even when allow_simulated=True).
    if len(observed_origins) > 1:
        verdict["evidence_complete_and_green"] = False
        diagnostics.setdefault("_origin", []).append("mixed-real-and-simulated-evidence")
        for lid in verdict.get("lanes", {}):
            verdict["lanes"][lid]["status"] = "UNKNOWN"
            verdict["lanes"][lid]["reason"] = "mixed-real-and-simulated-evidence"
        for gid, grp in verdict.get("shard_groups", {}).items():
            grp["status"] = "UNKNOWN"
            grp["reasons"] = sorted(set(grp.get("reasons", [])) | {"mixed-real-and-simulated-evidence"})
        if "monolithic_vs_sharded" in verdict:
            verdict["monolithic_vs_sharded"]["comparison"] = "INCOMPLETE_EVIDENCE"
            verdict["monolithic_vs_sharded"]["reasons"] = sorted(
                set(verdict["monolithic_vs_sharded"].get("reasons", [])) | {"mixed-real-and-simulated-evidence"}
            )
        resolved_origin = "mixed-or-unknown"
    elif len(observed_origins) == 1:
        resolved_origin = next(iter(observed_origins))
        if not allow_simulated and resolved_origin != ORIGIN_REAL_AVD:
            verdict["evidence_complete_and_green"] = False
    else:
        resolved_origin = "mixed-or-unknown"

    simulated_only = resolved_origin == ORIGIN_SIMULATED
    structural_valid = bool(verdict.get("evidence_complete_and_green"))
    required_lane_ids = [lid for lid, sp in sorted(policy["lanes"].items()) if sp["required"]]
    obs_runs_list = [list(item) for item in sorted(observed_runs)]
    witness_matched, witness_issues, witness_meta = verify_trusted_round_witness(
        trusted_witness,
        policy=policy,
        policy_sha256=policy_sha256,
        required_lanes=required_lane_ids,
        observed_runs=obs_runs_list,
        observed_pair_details=observed_pairs,
        lane_artifact_digests=lane_artifact_digests,
        lane_attempt_obs=lane_attempt_obs,
    )
    # R7 closing invariant: until an independent cryptographic verifier or trusted read-only
    # server collector is wired up, an external JSON witness can ONLY prove structural match,
    # NEVER trusted authority or real Android execution!
    if witness_matched and not INDEPENDENT_WITNESS_AUTHORITY_WIRED:
        witness_issues = sorted(set(witness_issues) | {UNVERIFIED_WITNESS_AUTHORITY_REASON})
    if witness_issues:
        diagnostics["_witness"] = list(witness_issues)

    trusted_witness_verified = bool(witness_matched and INDEPENDENT_WITNESS_AUTHORITY_WIRED)
    real_verified = (
        resolved_origin == ORIGIN_REAL_AVD
        and structural_valid
        and trusted_witness_verified
    )

    return {
        "inventory": inventory,
        "inventory_sha256": inventory_sha256,
        "receipts": receipts,
        "verdict": verdict,
        "diagnostics": diagnostics,
        "evidence_origin": resolved_origin,
        "simulated_evidence_only": simulated_only,
        "structural_evidence_valid": structural_valid,
        "witness_structure_matched": witness_matched,
        "trusted_witness_verified": trusted_witness_verified,
        "trusted_witness_issues": witness_issues,
        "trusted_witness_meta": witness_meta,
        "real_android_verified": real_verified,
        "lane_durations": lane_durations,
        "lane_timing": lane_timing,
        "lane_artifact_digests": lane_artifact_digests,
        "observed_boot_ids": sorted(observed_boot_ids),
        "observed_host_procs": sorted(observed_host_procs),
        "observed_pairs": sorted(observed_pairs),
        "observed_pair_details": observed_pairs,
        "observed_runs": obs_runs_list,
        "observed_jobs": [list(item) for item in sorted(observed_jobs)],
        "verified_checkpoints": verified_checkpoints,
    }


def render_markdown_summary(result: dict) -> str:
    """Render a concise human-readable Markdown summary for local or CI Job Summary review."""
    verdict = result["verdict"]
    diagnostics = result.get("diagnostics", {})
    green = verdict.get("evidence_complete_and_green", False)
    origin = result.get("evidence_origin", "mixed-or-unknown")
    witness_ok = bool(result.get("trusted_witness_verified", False))
    witness_matched = bool(result.get("witness_structure_matched", False))
    origin_banner = (
        "真实 AVD 证据（`evidence_origin=real-avd`，已通过独立可信见证）"
        if (origin == ORIGIN_REAL_AVD and witness_ok)
        else "⚠️ 离线结构匹配证据（`evidence_origin=real-avd`，外部 JSON 结构已匹配，**未接通独立验签/只读采集器，非真实设备验收**）"
        if (origin == ORIGIN_REAL_AVD and witness_matched)
        else "⚠️ 本地结构兼容证据（`evidence_origin=real-avd`，**缺少独立可信见证，非真实设备验收**）"
        if origin == ORIGIN_REAL_AVD
        else "⚠️ 模拟证据（`evidence_origin=simulated-local`，**非真实 Android 设备证据**）"
        if origin == ORIGIN_SIMULATED
        else "⚠️ 证据来源不明或混用（`mixed-or-unknown`）"
    )
    lines = [
        "## Phase 2 UI 分片执行与证据汇集报告（Shadow Only）",
        "",
        f"- 证据来源：{origin_banner}",
        f"- 本地结构验证：**{'PASS' if green else 'BLOCKED'}**（`structural_evidence_valid={str(bool(result.get('structural_evidence_valid', green))).lower()}`，`witness_structure_matched={str(witness_matched).lower()}`）",
        f"- 真实设备独立见证：**{'VERIFIED' if witness_ok else 'UNVERIFIED'}**（`real_android_verified={str(result.get('real_android_verified', False)).lower()}`, `shadow_only=true`, `merge_authorized=false`, `replace_existing_gate=false`）",
    ]
    if "reason" in verdict and verdict.get("status") == "UNKNOWN":
        lines.append(f"- 协议拒绝原因：`{verdict['reason']}`")

    groups = verdict.get("shard_groups", {})
    if groups:
        lines.extend(["", "### 分片组聚合结果", "", "| 分片组 | 状态 | 方法覆盖 | 独立 Guest | APK 对数 | 阻塞原因 |", "| --- | --- | ---: | ---: | ---: | --- |"])
        for gid, grp in sorted(groups.items()):
            reasons = ", ".join(grp.get("reasons", [])) or "-"
            lines.append(
                f"| `{gid}` | **{grp['status']}** | {grp['observed_total_methods']}/{grp['expected_total_methods']} | "
                f"{grp['distinct_guests']} | {grp['distinct_apk_pairs']} | {reasons} |"
            )

    lanes = verdict.get("lanes", {})
    if lanes:
        lines.extend(["", "### 各分片明细", "", "| Lane | 分片 | 状态 | Attempts | 采集诊断 |", "| --- | --- | --- | --- | --- |"])
        for lid, lv in sorted(lanes.items()):
            att = " -> ".join(a["status"] for a in lv.get("attempts", [])) or "NONE"
            diag = "; ".join(diagnostics.get(lid, [])) or "-"
            lines.append(f"| `{lid}` | `{lv.get('shard') or 'monolithic'}` | **{lv['status']}** | `{att}` | {diag} |")

    cmp_out = verdict.get("monolithic_vs_sharded")
    if cmp_out:
        reasons = ", ".join(cmp_out.get("reasons", [])) or "-"
        lines.extend([
            "",
            "### 整套 vs 分片等价对照",
            "",
            f"- 对照结论：**{cmp_out['comparison']}**（整套 `{cmp_out['monolithic_status']}` vs 分片组 `{cmp_out['sharded_status']}`）",
            f"- APK 对数：`{cmp_out['distinct_apk_pairs']}`；整套 Guest：`{cmp_out['monolithic_guests']}`；分片 Guest：`{cmp_out['sharded_guests']}`；差异原因：`{reasons}`",
        ])

    return "\n".join(lines) + "\n"


def write_collection_outputs(out_dir: Path, policy: dict, policy_sha256: str, result: dict):
    """Persist #371 v2 protocol files (policy/inventory/receipts/verdict) and Markdown summary."""
    out = Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)
    (out / "policy.json").write_text(json.dumps(policy, sort_keys=True, indent=2) + "\n", encoding="utf-8")
    (out / "policy.sha256").write_text(policy_sha256 + "\n", encoding="utf-8")
    (out / "inventory.json").write_text(json.dumps(result["inventory"], sort_keys=True, indent=2) + "\n", encoding="utf-8")
    (out / "inventory.sha256").write_text(result["inventory_sha256"] + "\n", encoding="utf-8")
    (out / "receipts.json").write_text(json.dumps(result["receipts"], sort_keys=True, indent=2) + "\n", encoding="utf-8")
    (out / "verdict.json").write_text(json.dumps(result["verdict"], sort_keys=True, indent=2) + "\n", encoding="utf-8")
    (out / "diagnostics.json").write_text(json.dumps(result["diagnostics"], sort_keys=True, indent=2) + "\n", encoding="utf-8")
    (out / "summary.md").write_text(render_markdown_summary(result), encoding="utf-8")
    return out
