"""Side-effect-free release-boundary comparison. NEVER a signature, gate, or grant."""
import re
from dataclasses import dataclass

REPO = "cyq114514/Re-BiliTerminal"
MAIN = "refs/heads/main"
PACKAGE = "com.RobinNotBad.BiliClient.re"
OFFICIAL_SIGNER_SHA256 = "8557d314271ee37733ea69000fd7136ec5e4470d1985e02ad454f05678ae9e75"
ENV = {"qa": "private-signed-qa", "new": "production-release",
       "repair": "production-release", "pages": "github-pages", "netlify": "netlify-production"}
SITE = {"pages": "https://cyq114514.github.io/Re-BiliTerminal/",
        "netlify": "https://re-biliterminal.netlify.app"}
# Aligned with #355/#363 least-privilege token scopes per purpose.
PERMISSIONS = {
    "qa": {"contents": "read"},
    "new": {"contents": "write"},
    "repair": {"contents": "write"},
    "netlify": {"contents": "read"},
    "pages": {"contents": "read", "pages": "write", "id-token": "write"},
}
REQUIRED_RC_GATES = frozenset((
    "checks", "build", "unit-test", "ui-smoke",
    "dash-compat", "legacy-compat", "release-resource-smoke",
))


@dataclass(frozen=True)
class Result:
    observation: str

    @property
    def authorizes_any_action(self):
        return False

    @property
    def shadow_only(self):
        return True


# Proposed paths only: none is a live workflow in this change.
WORKFLOW = {mode: ".github/workflows/ci21-" + name + ".yml" for mode, name in {
    "qa": "private-qa", "new": "publish", "repair": "repair-release",
    "pages": "deploy-pages", "netlify": "deploy-netlify"}.items()}

# Normalized schema deliberately rejects unrecognized/irrelevant mode claims.
FLAGS = frozenset(("raw_uploaded", "signing_credentials_used", "site_credentials_used",
                   "release_write_granted"))
AUTH_COMMON = frozenset(("canonical_repo", "target", "tree", "current_main", "current_main_tree",
                         "workflow_id", "workflow_path", "workflow_sha", "run_id", "attempt",
                         "permissions", "protected_source", "target_in_main",
                         "collected_at", "max_age_seconds", "rc", "tag", "version_name", "version_code",
                         "signer", "protected_environment", "reviewed", "grant", "grant_unused",
                         "grant_issued_at", "grant_expires_at")) | FLAGS
OBS_COMMON = frozenset(("mode", "repository", "event", "ref", "tag_transition", "event_sha",
                        "workflow_id", "workflow_path", "workflow_sha", "checkout_sha", "checkout_tree",
                        "run_id", "attempt", "permissions", "rc", "package", "signer", "version_name",
                        "version_code", "environment", "delivery")) | FLAGS
PUBLISHED_AUTH = frozenset(("release_lookup", "peeled_tag_sha", "published", "approved_historical_tag"))
SITE_AUTH = PUBLISHED_AUTH | frozenset(("site_source", "site_identifier", "provider_site_digest",
                                      "latest_release_id", "upstream_release_run"))
SITE_OBS = frozenset(("published", "site_sha", "site_identifier", "provider_site_digest",
                      "upstream_release_run"))
MODE_AUTH = {
    "qa": frozenset(("installed", "qa_artifact", "private_delivery")),
    "new": frozenset(("release_lookup", "peeled_tag_sha", "previous", "new_assets", "publish_mode")),
    "repair": PUBLISHED_AUTH | frozenset(("repair_artifact",)),
    "pages": SITE_AUTH,
    "netlify": SITE_AUTH | frozenset(("recorder_status", "pending_since_recorder")),
}
MODE_OBS = {
    "qa": frozenset(("install_over_with_data", "signed_digest", "ciphertext_digest", "private_delivery")),
    "new": frozenset(("signed_digest", "update_digest", "publish_mode")),
    "repair": frozenset(("published", "signed_digest", "update_digest")),
    "pages": SITE_OBS,
    "netlify": SITE_OBS,
}
RC_FIELDS = frozenset(("state", "sha", "tree", "workflow_id", "run_id", "attempt", "completed_at",
                       "gate_digest", "build_config", "build_manifest", "artifact_digest",
                       "unsigned_apk", "gates", "latest_for_candidate"))
PUBLISHED_FIELDS = frozenset(("tag", "sha", "code", "id", "release_workflow_id",
                              "release_run_id", "release_attempt", "apk", "update_json", "rc_digest"))
UPSTREAM_RELEASE_FIELDS = frozenset(("workflow_id", "workflow_path", "run_id", "attempt",
                                     "conclusion", "target_sha", "target_tree", "tag"))


def _hex(value, size):
    return type(value) is str and bool(re.fullmatch("[0-9a-f]{%d}" % size, value)) and value != "0" * size


def _distinct_artifact_roles(*roles):
    """Validated byte digests of different material roles cannot identify identical bytes.

    Within one role multiple generations MAY be identical (e.g. explicit same-tag repair).
    This only compares normalized metadata, not the actual contents or cryptography.
    """
    seen = set()
    for role in roles:
        digests = set(role)
        if not seen.isdisjoint(digests):
            return False
        seen.update(digests)
    return True


def _pos(value):
    return type(value) is int and value > 0


def _schema(actual, fields):
    return type(actual) is dict and actual.keys() == fields


def _exact(actual, expected):
    # Python normally treats True == 1, including inside receipt dictionaries/tuples.
    if type(actual) is not type(expected):
        return False
    if type(expected) is dict:
        return actual.keys() == expected.keys() and all(_exact(actual[k], v) for k, v in expected.items())
    if type(expected) is tuple:
        return len(actual) == len(expected) and all(_exact(x, y) for x, y in zip(actual, expected))
    return actual == expected


def _time_ok(t, now, max_age):
    return _pos(t) and t <= now and now - t <= max_age


def _freeze(value):
    # Approval binding must contain immutable copies, not references to mutable receipt dicts.
    if type(value) is dict:
        return tuple((k, _freeze(v)) for k, v in sorted(value.items()))
    if type(value) is tuple:
        return tuple(_freeze(v) for v in value)
    if type(value) not in (str, int, bool, type(None)):
        raise TypeError("non-normalized approval value")
    return value


def approval_binding(authority, observation):
    """Pure expected-intent encoding, NOT approval issuance; a trusted issuer must persist it."""
    a, o = authority, observation
    mode = o["mode"]
    fields = (
        mode, REPO, a["target"], a["tree"], a["current_main"], a["current_main_tree"],
        a["tag"], PACKAGE, a["version_name"], a["version_code"], a["signer"],
        a["protected_environment"], a["workflow_id"], a["workflow_path"], a["workflow_sha"],
        a["run_id"], a["attempt"], a["permissions"],
        o["event"], o["ref"], o["event_sha"], o["tag_transition"], o["workflow_id"], o["run_id"], o["attempt"],
        a["grant_issued_at"], a["grant_expires_at"], a["max_age_seconds"], a["rc"],
        # Mode-specific intent covers old and new release IDs/digests, package and recipient
        # receipt, immutable device/build receipts, and the exact site/source if applicable.
        {k: a[k] for k in MODE_AUTH[mode] | FLAGS},
    )
    return _freeze(fields)


def _credential_profile(mode):
    # raw_uploaded means plaintext APK exposed as an intermediate Actions artifact,
    # not the eventual explicitly authorized official GitHub Release asset.
    return dict(raw_uploaded=False, signing_credentials_used=mode not in SITE,
                site_credentials_used=mode in SITE, release_write_granted=mode in ("new", "repair"))


def _evaluate(a, o, now):
    """a: independently trusted snapshot; o: observations. Both contain metadata only."""
    mode = o["mode"]
    if mode not in ENV or not _pos(now):
        return "HOLD_CONTEXT"
    if not _schema(a, AUTH_COMMON | MODE_AUTH[mode]) or not _schema(o, OBS_COMMON | MODE_OBS[mode]):
        return "HOLD_MALFORMED"
    if not _pos(a["max_age_seconds"]):
        return "HOLD_CONTEXT"
    if not _time_ok(a["collected_at"], now, a["max_age_seconds"]):
        return "HOLD_STALE_SNAPSHOT"
    profile = _credential_profile(mode)
    if (any(not _exact(a[k], v) or not _exact(o[k], v) for k, v in profile.items()) or
            not _exact(a["permissions"], PERMISSIONS[mode]) or
            not _exact(o["permissions"], PERMISSIONS[mode])):
        return "HOLD_CREDENTIAL_BOUNDARY"

    sha, main, tree = a["target"], a["current_main"], a["tree"]
    main_tree = a["current_main_tree"]
    site_mode = mode in SITE
    if site_mode and (type(a["site_source"]) is not tuple or len(a["site_source"]) != 2):
        return "HOLD_GIT_IDENTITY"
    src, src_tree = a["site_source"] if site_mode else (main, main_tree)
    if (not all(_hex(v, 40) for v in (sha, main, tree, main_tree, src, src_tree, a["workflow_sha"])) or
            (sha == main and tree != main_tree)):
        return "HOLD_GIT_IDENTITY"
    # Trusted controllers must always execute pinned trusted main scripts/checkouts,
    # never a mutable tag or historical release checkout; release target/tag/artifacts stay bound to (sha, tree).
    if (a["canonical_repo"] != REPO or o["repository"] != REPO or
            a["protected_source"] is not True or a["target_in_main"] is not True or
            not _pos(a["workflow_id"]) or not _pos(o["workflow_id"]) or o["workflow_id"] != a["workflow_id"] or
            not _pos(a["run_id"]) or not _pos(a["attempt"]) or
            not _pos(o["run_id"]) or not _pos(o["attempt"]) or
            o["run_id"] != a["run_id"] or o["attempt"] != a["attempt"] or
            a["workflow_path"] != WORKFLOW[mode] or o["workflow_path"] != WORKFLOW[mode] or
            a["workflow_sha"] != main or o["workflow_sha"] != main or
            o["checkout_sha"] != main or o["checkout_tree"] != main_tree):
        return "HOLD_PROVENANCE"

    # The independent collector must verify all lanes before issuing the RC receipt.
    # Neither a literal FULL_RC_PASS nor hashes are independent proof by themselves.
    r = a["rc"]
    if (not _schema(r, RC_FIELDS) or r["state"] != "FULL_RC_PASS" or (r["sha"], r["tree"]) != (sha, tree) or
            not _pos(r["workflow_id"]) or not _pos(r["run_id"]) or not _pos(r["attempt"]) or
            r["run_id"] == o["run_id"] or r["latest_for_candidate"] is not True or
            not _schema(r["gates"], REQUIRED_RC_GATES) or
            any(not _exact(v, "PASS") for v in r["gates"].values()) or
            not _pos(r["completed_at"]) or r["completed_at"] > a["collected_at"] or
            (not site_mode and not _time_ok(r["completed_at"], now, a["max_age_seconds"])) or
            not all(_hex(r[k], 64) for k in ("gate_digest", "build_config", "build_manifest",
                                             "artifact_digest", "unsigned_apk")) or
            not _exact(o["rc"], r)):
        return "HOLD_RC"
    if mode in ("new", "qa") and sha != main:
        return "HOLD_OLD_CANDIDATE"

    tag, version, code, signer = a["tag"], a["version_name"], a["version_code"], a["signer"]
    if (type(version) is not str or not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version)
            or not _pos(code) or not _hex(signer, 64) or signer != OFFICIAL_SIGNER_SHA256):
        return "HOLD_PACKAGE_POLICY"
    normal_tag = "v" + version
    legacy = (mode in ("repair", "pages", "netlify") and type(tag) is str and
              re.fullmatch(re.escape(normal_tag) + r"-?fix[0-9]*", tag) and a["approved_historical_tag"] == tag)
    if tag != normal_tag and not legacy:
        return "HOLD_TAG"
    if tag == normal_tag and mode in ("repair", *SITE) and a["approved_historical_tag"] is not None:
        return "HOLD_TAG"
    if (o["package"], o["signer"], o["version_name"], o["version_code"]) != (
            PACKAGE, signer, version, code) or not _pos(o["version_code"]):
        return "HOLD_PACKAGE_IDENTITY"

    # Scope-bound short-lived approval metadata. Atomic grant use is NOT implemented here.
    # A real issuer must bind this exact immutable intent record, rather than copy new observations.
    env = ENV[mode]
    issued, expires = a["grant_issued_at"], a["grant_expires_at"]
    if (o["environment"] != env or
            a["protected_environment"] != env or a["reviewed"] is not True or a["grant_unused"] is not True or
            not _time_ok(issued, now, a["max_age_seconds"]) or not _pos(expires) or
            not r["completed_at"] <= issued <= a["collected_at"] <= now < expires or
            expires - issued > a["max_age_seconds"] or
            not _exact(a["grant"], approval_binding(a, o))):
        return "HOLD_GRANT"

    event, ref, evsha = o["event"], o["ref"], o["event_sha"]
    manual = (event == "workflow_dispatch" and ref == MAIN and evsha == main and
              o["tag_transition"] == "none")
    release_controller = (event == "workflow_dispatch" and ref == MAIN and evsha == main and
                          o["tag_transition"] == "created" and a.get("peeled_tag_sha") == sha)
    auto_deploy = (event == "workflow_run" and ref == MAIN and evsha == main and
                   o["tag_transition"] == "created" and a.get("peeled_tag_sha") == sha)
    if mode == "qa":
        if not manual or o["delivery"] != "encrypted-recipient-only":
            return "HOLD_QA_BOUNDARY"
        if (not _exact(a["installed"], (PACKAGE, signer, version, code)) or
                o["install_over_with_data"] is not True or not _hex(o["signed_digest"], 64) or
                not _exact(a["qa_artifact"], (sha, r["unsigned_apk"], o["signed_digest"]))):
            return "HOLD_QA_COMPATIBILITY"
        receipt = a["private_delivery"]
        # Matching normalized trusted receipt + distinct bytes is not cryptographic proof of
        # recipient encryption; the as-yet unimplemented collector must establish that.
        if (not _hex(o["ciphertext_digest"], 64) or o["ciphertext_digest"] == o["signed_digest"] or
                not _schema(receipt, {"signed_digest", "ciphertext_digest", "encryption_status",
                                      "recipient_status", "receipt_digest"}) or
                not _exact(receipt, dict(signed_digest=o["signed_digest"], ciphertext_digest=o["ciphertext_digest"],
                                         encryption_status="verified-recipient-encryption",
                                         recipient_status="verified-owner-only",
                                         receipt_digest=receipt["receipt_digest"])) or
                not _hex(receipt["receipt_digest"], 64) or not _exact(o["private_delivery"], receipt)):
            return "HOLD_QA_DELIVERY"
        if not _distinct_artifact_roles((r["gate_digest"],), (r["artifact_digest"],), (r["unsigned_apk"],),
                                        (o["signed_digest"],), (o["ciphertext_digest"],)):
            return "HOLD_ARTIFACT_ROLES"
        return "MATCH_QA"

    if mode == "new":
        if (not release_controller or a["release_lookup"] != "verified_absent" or
                a["publish_mode"] != "atomic_draft" or o["publish_mode"] != "atomic_draft" or
                o["delivery"] != "official-release"):
            return "HOLD_NEW_RELEASE"
        # This repository has published versions; lack of a previous release isn't evidence of genesis.
        previous = a["previous"]
        if not _pos(previous) or code <= previous:
            return "HOLD_PREVIOUS_RELEASE"
        if (not _hex(o["signed_digest"], 64) or not _hex(o["update_digest"], 64) or
                not _exact(a["new_assets"], (sha, r["unsigned_apk"], o["signed_digest"], o["update_digest"]))):
            return "HOLD_NEW_ASSETS"
        if not _distinct_artifact_roles((r["gate_digest"],), (r["artifact_digest"],), (r["unsigned_apk"],),
                                        (o["signed_digest"],), (o["update_digest"],)):
            return "HOLD_ARTIFACT_ROLES"
        return "MATCH_NEW"
    if mode == "repair":
        if not manual or o["delivery"] != "official-release":
            return "HOLD_REPAIR"
    elif not (manual or auto_deploy):
        return "HOLD_DEPLOY_EVENT"
    # Compare independently fetched published release identity and its assets.
    old = a["published"]
    if (a["release_lookup"] != "verified_present" or a["peeled_tag_sha"] != sha or
            not _schema(old, PUBLISHED_FIELDS) or old["tag"] != tag or old["sha"] != sha or
            not _pos(old["code"]) or old["code"] != code or not _pos(old["id"]) or
            not _pos(old["release_workflow_id"]) or not _pos(old["release_run_id"]) or
            not _pos(old["release_attempt"]) or
            old["release_workflow_id"] == r["workflow_id"] or
            old["release_run_id"] == r["run_id"] or old["release_run_id"] == o["run_id"] or
            not all(_hex(old[k], 64) for k in ("apk", "update_json")) or
            old["rc_digest"] != r["gate_digest"] or not _exact(o["published"], old)):
        return "HOLD_PUBLISHED_IDENTITY"
    if mode == "repair":
        if (not _hex(o["signed_digest"], 64) or not _hex(o["update_digest"], 64) or
                not _exact(a["repair_artifact"], (old["id"], old["apk"], old["update_json"], r["unsigned_apk"],
                                                   o["signed_digest"], o["update_digest"]))):
            return "HOLD_REPAIR_ARTIFACT"
        if not _distinct_artifact_roles((r["gate_digest"],), (r["artifact_digest"],), (r["unsigned_apk"],),
                                        (old["apk"], o["signed_digest"]),
                                        (old["update_json"], o["update_digest"])):
            return "HOLD_ARTIFACT_ROLES"
        return "MATCH_REPAIR"

    if not _distinct_artifact_roles((r["gate_digest"],), (r["artifact_digest"],), (r["unsigned_apk"],),
                                    (old["apk"],), (old["update_json"],)):
        return "HOLD_ARTIFACT_ROLES"
    upstream = a["upstream_release_run"]
    if auto_deploy:
        if (not _schema(upstream, UPSTREAM_RELEASE_FIELDS) or
                not _pos(upstream["workflow_id"]) or not _pos(upstream["run_id"]) or
                not _pos(upstream["attempt"]) or
                upstream["workflow_path"] != WORKFLOW["new"] or
                upstream["workflow_id"] != old["release_workflow_id"] or
                upstream["workflow_id"] in (o["workflow_id"], r["workflow_id"]) or
                upstream["run_id"] != old["release_run_id"] or
                upstream["run_id"] in (o["run_id"], r["run_id"]) or
                upstream["attempt"] != old["release_attempt"] or
                not _exact(upstream["conclusion"], "success") or
                upstream["target_sha"] != sha or upstream["target_tree"] != tree or
                upstream["tag"] != tag or
                not _exact(o["upstream_release_run"], upstream)):
            return "HOLD_UPSTREAM_RELEASE"
    elif upstream is not None or o["upstream_release_run"] is not None:
        return "HOLD_UPSTREAM_RELEASE"
    if (a["latest_release_id"] != old["id"] or not _pos(a["latest_release_id"]) or
            (src, src_tree) != (main, main_tree) or o["site_sha"] != main or
            o["delivery"] != "website-only" or
            a["site_identifier"] != SITE[mode] or o["site_identifier"] != a["site_identifier"] or
            not _hex(a["provider_site_digest"], 64) or o["provider_site_digest"] != a["provider_site_digest"]):
        return "HOLD_SITE_IDENTITY"
    if mode == "pages":
        return "MATCH_PAGES"
    # Collector counts net new published releases since the last successful recorder, NOT total % 4.
    pending, state = a["pending_since_recorder"], a["recorder_status"]
    counted = state == "verified" and type(pending) is int and pending >= 0
    if manual and (counted or (state == "not_required_manual" and pending is None)):
        # Preserve intentional site-only refresh even without the cadence counter.
        return "MATCH_NETLIFY"
    if not counted:
        return "HOLD_NETLIFY_RECORDER"
    return "MATCH_NETLIFY" if pending >= 4 else "NOT_DUE_NETLIFY"


def compare(authority, observation, now):
    """Trusted caller supplies evaluation time; absent/ill-typed inputs cannot return MATCH."""
    try:
        return Result(_evaluate(authority, observation, now))
    except (KeyError, TypeError, ValueError, AttributeError, IndexError, RecursionError):
        return Result("HOLD_MALFORMED")
