#!/usr/bin/env python3
"""Offline CI 2.1 shadow evaluator. No network, reruns, or merge authorization."""
import argparse
import hashlib
import json
import os
import re
import stat
from pathlib import Path

H40, H64 = r"[0-9a-f]{40}", r"[0-9a-f]{64}"
ID = r"[A-Za-z0-9_][A-Za-z0-9_.-]{0,127}"
METHOD = r"[A-Za-z0-9_.$]+#[A-Za-z0-9_.$-]+"
CAP = 4 * 1024 * 1024
RANGE = 10000


class Invalid(ValueError):
    pass


def check(ok, reason):
    if not ok:
        raise Invalid(reason)


def exact(x, keys):
    check(type(x) is dict and set(x) == set(keys.split()), "unexpected-schema")


def token(x, pattern=ID):
    check(type(x) is str and len(x) <= 512 and re.fullmatch(pattern, x), "invalid-token")


def integer(x, minimum=1):
    check(type(x) is int and minimum <= x <= 2**53 - 1, "invalid-integer")


def index(x):
    check(type(x) is dict and len(x) <= RANGE, "invalid-map")


def names(xs, pattern=ID, nonempty=True):
    check(type(xs) is list and len(xs) <= RANGE and (xs or not nonempty), "invalid-list")
    for x in xs:
        token(x, pattern)
    check(len(set(xs)) == len(xs), "duplicate-id")
    return set(xs)


def sha(value):
    return hashlib.sha256(json.dumps(value, sort_keys=True, separators=(",", ":"),
                                     ensure_ascii=True, allow_nan=False).encode("ascii")).hexdigest()


def pairs(seq):
    obj = {}
    for key, val in seq:
        check(key not in obj, "duplicate-key")
        obj[key] = val
    return obj


def read(path):
    fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_NONBLOCK)
    with os.fdopen(fd, "rb") as f:
        info = os.fstat(f.fileno())
        check(stat.S_ISREG(info.st_mode) and 0 < info.st_size <= CAP, "invalid-input-file")
        data = f.read(CAP + 1)
        check(len(data) == info.st_size, "incomplete-or-oversize-input")
    return json.loads(data.decode("utf-8", "strict"), object_pairs_hook=pairs,
                      parse_constant=lambda _: invalid_number())


def invalid_number():
    raise Invalid("invalid-number")


def candidate(c):
    exact(c, "repository pr base head merge tree parents")
    token(c["repository"], r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")
    integer(c["pr"])
    for k in ("base", "head", "merge", "tree"):
        token(c[k], H40)
    check(len({c[k] for k in ("base", "head", "merge")}) == 3 and
          c["parents"] == [c["base"], c["head"]], "invalid-merge-parents")


def policy_lane(x):
    exact(x, "profile api required reason methods allowed_skips gates pair_variant recipe_sha256 retry")
    token(x["profile"])
    if x["api"] is not None:
        integer(x["api"])
    check(type(x["required"]) is bool, "invalid-scope")
    if not x["required"]:
        token(x["reason"])
    else:
        check(x["reason"] is None, "unexpected-scope-reason")
    required = names(x["methods"], METHOD)
    index(x["allowed_skips"])
    allowed = names(list(x["allowed_skips"]), METHOD, False)
    for reason in x["allowed_skips"].values():
        token(reason)
    check(not required & allowed, "overlapping-method-contract")
    names(x["gates"])
    if x["pair_variant"] is not None:
        token(x["pair_variant"])
        token(x["recipe_sha256"], H64)
    else:
        check(x["recipe_sha256"] is None, "unexpected-recipe")
    check(x["retry"] is None or (x["retry"] == "kitkat-acore-pre-apk" and x["api"] == 19),
          "unknown-retry-policy")


def binding(b):
    exact(b, "run run_attempt job runner guest execution")
    for k in ("run", "run_attempt", "job", "execution"):
        integer(b[k])
    token(b["runner"])
    if b["guest"] is not None:
        token(b["guest"], H64)  # trusted digest of one actual guest instance, not just a serial


def artifact(a, c, b, variant):
    if variant is None:
        check(a is None, "unexpected-apk-pair")
        return
    exact(a, "subject variant recipe_sha256 producer_run producer_attempt producer_job artifact_id archive_sha256 app_sha256 test_sha256")
    check(a["subject"] == sha(c) and a["variant"] == variant, "apk-subject-or-variant")
    for k in ("subject", "recipe_sha256", "archive_sha256", "app_sha256", "test_sha256"):
        token(a[k], H64)
    for k in ("producer_run", "producer_attempt", "producer_job", "artifact_id"):
        integer(a[k])
    check(a["app_sha256"] != a["test_sha256"] and a["producer_run"] == b["run"] and
          a["producer_attempt"] <= b["run_attempt"] and a["producer_job"] != b["job"],
          "apk-identity")


# Facts are emitted by a trusted collector AFTER validating source evidence.
# A raw JUnit failure alone does not prove PRODUCT_FAIL. Existing validators
# remain the only parsers of JUnit, legacy APK pairs, and device witnesses.
PROOFS = {
    "terminal": {"runner-terminal", "method-contract", "postgate-closure"},
    "product": {"first-failure", "product-behavior"},
    "fixture": {"first-failure", "fixture-isolation"},
    "kitkat-acore-pre-apk": {"first-failure", "core-boot-acore", "no-app-installed",
                             "no-product-execution", "retained-first-attempt"},
    "timeout": {"deadline", "unfinished-terminal"},
    "cancelled": {"platform-cancelled"},
    "not-run": {"platform-not-started"},
    "unknown": set(),
}
RED = {"product": "PRODUCT_FAIL", "fixture": "FIXTURE_FAIL",
       "kitkat-acore-pre-apk": "INFRA_FAIL", "timeout": "TIMEOUT",
       "cancelled": "CANCELLED", "not-run": "NOT_RUN", "unknown": "UNKNOWN"}


def attempt(ref, raw, lane_id, spec, c, pin):
    exact(ref, "binding conclusion kind proof pair receipt_sha256")
    b = ref["binding"]
    binding(b)
    kind = ref["kind"]
    check(type(kind) is str and kind in PROOFS, "unknown-observation-kind")
    check(type(ref["proof"]) is dict and set(ref["proof"]) == PROOFS[kind], "missing-source-proof")
    for digest in ref["proof"].values():
        token(digest, H64)
    token(ref["receipt_sha256"], H64)
    check(sha(raw) == ref["receipt_sha256"], "unbound-receipt")
    exact(raw, "candidate policy lane profile binding pair methods gates counts terminal")
    check(sha(raw["candidate"]) == sha(c) and raw["policy"] == pin and raw["lane"] == lane_id and
          raw["profile"] == spec["profile"] and sha(raw["binding"]) == sha(b),
          "receipt-identity")
    check(sha(raw["pair"]) == sha(ref["pair"]), "wrong-observed-pair")
    # A pre-install failure or an unstarted lane may lack an APK pair.
    if ref["pair"] is not None or kind == "terminal":
        artifact(ref["pair"], c, b, spec["pair_variant"])
        if ref["pair"] is not None:
            check(ref["pair"]["recipe_sha256"] == spec["recipe_sha256"], "wrong-build-recipe")
    rows, gates = raw["methods"], raw["gates"]
    index(rows)
    index(gates)
    required, optional = set(spec["methods"]), set(spec["allowed_skips"])
    check(set(rows) <= required | optional and set(gates) <= set(spec["gates"]),
          "unexpected-method-or-gate")
    check(all(v in ("PASS", "FAIL", "ERROR", "SKIP") for v in rows.values()),
          "invalid-method-status")
    check(all(v in ("PASS", "FAIL", "NOT_RUN") for v in gates.values()), "invalid-gate")
    counts = raw["counts"]
    exact(counts, "pass fail error skip")
    for k, n in counts.items():
        integer(n, 0)
        check(n == sum(v == k.upper() for v in rows.values()), "inconsistent-count")
    check(type(raw["terminal"]) is bool and ref["conclusion"] in
          ("success", "failure", "cancelled", "timed_out", "skipped"), "invalid-terminal")
    if kind == "terminal":
        check(ref["conclusion"] == "success" and raw["terminal"] and
              (b["guest"] is not None or spec["api"] is None) and
              (required | optional) == set(rows) and all(rows[k] == "PASS" for k in required) and
              all(v in ("PASS", "SKIP") for v in rows.values()) and
              set(gates) == set(spec["gates"]) and all(v == "PASS" for v in gates.values()),
              "incomplete-terminal")
        return "PASS"
    if kind == "kitkat-acore-pre-apk":
        check(spec["api"] == 19 and not rows and not gates and not raw["terminal"] and b["guest"] is not None,
              "conflicting-pre-product-proof")
    if kind == "not-run":
        check(not rows and not gates and not raw["terminal"], "not-run-with-execution")
    if kind in ("cancelled", "timeout"):
        check(not raw["terminal"], "conflicting-stop-terminal")
    accepted = {"cancelled": {"cancelled"}, "timeout": {"timed_out", "failure"},
                "not-run": {"skipped"}, "unknown": {"success", "failure", "timed_out",
                                                      "cancelled", "skipped"}}
    check(ref["conclusion"] in accepted.get(kind, {"failure"}), "conflicting-platform-result")
    return RED[kind]


def observe_identity(registry, key, fingerprint, lane_id, conflicts):
    """Collect *all* owners of an immutable identity, including late arrivals."""
    values, lanes = registry.setdefault(key, (set(), set()))
    values.add(fingerprint)
    lanes.add(lane_id)
    if len(values) > 1:
        conflicts.update(lanes)


def evaluate(policy, inventory, receipts, policy_pin, inventory_pin):
    for obj, pin in ((policy, policy_pin), (inventory, inventory_pin)):
        token(pin, H64)
        check(sha(obj) == pin, "untrusted-input-digest")
    exact(policy, "version candidate lanes")
    exact(inventory, "version candidate policy lanes")
    exact(receipts, "version entries")
    for obj in (policy, inventory, receipts):
        check(type(obj["version"]) is int and obj["version"] == 1, "unsupported-version")
    c = policy["candidate"]
    candidate(c)
    check(sha(inventory["candidate"]) == sha(c) and inventory["policy"] == policy_pin,
          "ledger-candidate-policy")
    specs, ledger, raw = policy["lanes"], inventory["lanes"], receipts["entries"]
    for obj in (specs, ledger, raw):
        index(obj)
    check(bool(specs) and set(ledger) == set(specs), "incomplete-lane-inventory")
    used, owners, verdicts = set(), {}, {}
    # One exact repository and candidate have already been pinned above.
    # IDs are repository-global, not scoped to lane, producer, or run.
    artifact_ids, job_ids, conflicts = {}, {}, set()
    some_required = False
    for lane_id, spec in sorted(specs.items()):
        token(lane_id)
        policy_lane(spec)
        observation = ledger[lane_id]
        exact(observation, "job_conclusion attempts")
        terminal = observation["job_conclusion"]
        check(terminal in ("success", "failure", "cancelled", "timed_out", "skipped", "unknown"),
              "invalid-job-conclusion")
        refs = observation["attempts"]
        check(type(refs) is list and len(refs) <= 2, "attempt-budget")
        if not spec["required"]:
            check(not refs and terminal == "skipped", "unexpected-out-of-scope-execution")
            verdicts[lane_id] = {"status": "NOT_REQUIRED", "attempts": []}
            continue
        some_required = True
        history = []
        for n, ref in enumerate(refs, 1):
            check(type(ref) is dict, "invalid-ledger-entry")
            d = ref.get("receipt_sha256")
            token(d, H64)
            check(d in raw and d not in used, "missing-or-reused-receipt")
            result = attempt(ref, raw[d], lane_id, spec, c, policy_pin)
            b = ref["binding"]
            check(b["execution"] == n and (n != 1 or b["run_attempt"] == 1),
                  "missing-or-non-contiguous-history")
            owner = (lane_id, b["run"], b["run_attempt"], b["runner"])
            check(owners.setdefault(b["job"], owner) == owner, "reused-platform-job")
            observe_identity(job_ids, b["job"], (b["run"], b["run_attempt"]), lane_id, conflicts)
            pair = ref["pair"]
            if pair is not None:
                # artifact() validated the *complete* normalized tuple before
                # this point. Archive bytes, both APK digests, variant,
                # recipe, producer and candidate must all agree for one ID.
                observe_identity(artifact_ids, pair["artifact_id"], sha(pair), lane_id, conflicts)
                observe_identity(job_ids, pair["producer_job"],
                                 (pair["producer_run"], pair["producer_attempt"]), lane_id, conflicts)
            used.add(d)
            history.append(result)
        # An omitted job is not proven NOT_RUN. An explicit platform-not-started
        # observation may say NOT_RUN, but absence of evidence remains UNKNOWN.
        status = history[-1] if history else "UNKNOWN"
        if len(history) == 2:
            first, last = refs
            b, z = first["binding"], last["binding"]
            fresh = b["guest"] is not None and z["guest"] is not None and b["guest"] != z["guest"]
            # V1 permits only an in-job fresh AVD retry, not cross-run replay.
            same_job = all(b[k] == z[k] for k in ("run", "run_attempt", "job", "runner"))
            same_pair = (spec["pair_variant"] is None or
                         (first["pair"] is not None and sha(first["pair"]) == sha(last["pair"])))
            allowed = (spec["retry"] == "kitkat-acore-pre-apk" and
                       first["kind"] == "kitkat-acore-pre-apk" and fresh and same_job and same_pair)
            if not allowed:
                status = "FLAKY" if history[0] == "PRODUCT_FAIL" and status == "PASS" else "UNKNOWN"
        if refs and terminal != refs[-1]["conclusion"]:
            status = "UNKNOWN"  # source terminal before a failed post-step is never sufficient
        verdicts[lane_id] = {"status": status, "attempts": [
            {"status": v, "receipt_sha256": ref["receipt_sha256"]} for v, ref in zip(history, refs)
        ]}
    check(some_required and set(raw) == used, "empty-scope-or-extra-receipt")
    # Contradictions are blocking regardless of the order in which their
    # lanes were visited. Keep per-attempt observations and any FLAKY red,
    # without certifying mutually inconsistent identity claims as green.
    for lane_id in conflicts:
        if verdicts[lane_id]["status"] != "FLAKY":
            verdicts[lane_id]["status"] = "UNKNOWN"
        verdicts[lane_id]["reason"] = "shared-identity-conflict"
    ready = all(v["status"] in ("PASS", "NOT_REQUIRED") for v in verdicts.values())
    return {"version": 1, "shadow_only": True, "merge_authorized": False,
            "evidence_complete_and_green": ready, "lanes": verdicts}


def main(argv=None):
    p = argparse.ArgumentParser(description=__doc__)
    for name in ("policy", "inventory", "receipts"):
        p.add_argument("--" + name, type=Path, required=True)
    for name in ("policy", "inventory"):
        p.add_argument("--" + name + "-sha256", required=True)
    a = p.parse_args(argv)
    try:
        out = evaluate(read(a.policy), read(a.inventory), read(a.receipts),
                       a.policy_sha256, a.inventory_sha256)
    except (ValueError, OSError, TypeError, RecursionError) as exc:
        # Never echo input paths, raw evidence, job logs, or credential-like data.
        reason = str(exc) if isinstance(exc, Invalid) else "invalid-input"
        out = {"version": 1, "shadow_only": True, "merge_authorized": False,
               "evidence_complete_and_green": False, "status": "UNKNOWN", "reason": reason}
    print(json.dumps(out, sort_keys=True, separators=(",", ":")))
    return 0 if out["evidence_complete_and_green"] else 1


if __name__ == "__main__":
    raise SystemExit(main())
