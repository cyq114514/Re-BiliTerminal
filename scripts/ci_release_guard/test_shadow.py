"""Entirely invented, offline receipts; no Android packages, environment variables or network."""
import ast
import copy
from pathlib import Path
import unittest

from shadow import (
    compare, approval_binding, ENV, MAIN, OFFICIAL_SIGNER_SHA256,
    PACKAGE, PERMISSIONS, REPO, REQUIRED_RC_GATES, SITE, WORKFLOW,
)

SHA, TREE, OTHER, MAIN_TREE = "a" * 40, "b" * 40, "c" * 40, "d" * 40
SIGNER = OFFICIAL_SIGNER_SHA256
ROGUE_SIGNER = "1" * 64
CONFIG, UNSIGNED, GATE = (c * 64 for c in "234")
SIGNED, UPDATES, CIPHER, MANIFEST, ENCRYPTION_RECEIPT, SITE_ID, ARCHIVE = (c * 64 for c in "56789ab")
NOW, TAG, CODE = 10000, "v1.6.1", 20261221
WF_IDS = {"qa": 101, "new": 102, "repair": 103, "pages": 104, "netlify": 105}
RC_WF_ID = 99


def sample(mode, site_manual=False):
    manual = mode in ("qa", "repair") or site_manual
    auto_site = mode in SITE and not site_manual
    event = "workflow_run" if auto_site else "workflow_dispatch"
    tag_transition = "none" if manual else "created"
    gates = {name: "PASS" for name in REQUIRED_RC_GATES}
    rc = dict(state="FULL_RC_PASS", sha=SHA, tree=TREE, workflow_id=RC_WF_ID,
              run_id=17, attempt=1, completed_at=NOW-50, gate_digest=GATE,
              build_config=CONFIG, build_manifest=MANIFEST, artifact_digest=ARCHIVE,
              unsigned_apk=UNSIGNED, gates=gates, latest_for_candidate=True)
    flags = dict(raw_uploaded=False, signing_credentials_used=mode not in SITE,
                 site_credentials_used=mode in SITE, release_write_granted=mode in ("new", "repair"))
    perms = dict(PERMISSIONS[mode])
    old = dict(tag=TAG, sha=SHA, code=CODE, id=61, release_workflow_id=WF_IDS["new"],
               release_run_id=31, release_attempt=1, apk=SIGNED, update_json=UPDATES, rc_digest=GATE)
    o = dict(mode=mode, repository=REPO, event=event,
             ref=MAIN, tag_transition=tag_transition,
             event_sha=SHA, workflow_id=WF_IDS[mode], workflow_sha=SHA, checkout_sha=SHA, checkout_tree=TREE,
             workflow_path=WORKFLOW[mode], run_id=42, attempt=1, permissions=copy.deepcopy(perms),
             rc=copy.deepcopy(rc), package=PACKAGE, signer=SIGNER, version_name="1.6.1", version_code=CODE,
             environment=ENV[mode], delivery={"new": "official-release", "repair": "official-release",
             "qa": "encrypted-recipient-only"}.get(mode, "website-only"), **flags)
    a = dict(target=SHA, current_main=SHA, tree=TREE, workflow_id=WF_IDS[mode], workflow_sha=SHA,
             canonical_repo=REPO, workflow_path=WORKFLOW[mode], run_id=42, attempt=1,
             permissions=copy.deepcopy(perms), protected_source=True, target_in_main=True, rc=rc,
             collected_at=NOW-1, max_age_seconds=7200, grant_unused=True, grant_issued_at=NOW-10,
             grant_expires_at=NOW+60, protected_environment=ENV[mode], reviewed=True, tag=TAG,
             version_name="1.6.1", version_code=CODE, signer=SIGNER, current_main_tree=TREE, **flags)
    if mode == "qa":
        receipt = dict(signed_digest=SIGNED, ciphertext_digest=CIPHER,
                       encryption_status="verified-recipient-encryption",
                       recipient_status="verified-owner-only", receipt_digest=ENCRYPTION_RECEIPT)
        a.update(installed=(PACKAGE, SIGNER, "1.6.1", CODE), qa_artifact=(SHA, UNSIGNED, SIGNED),
                 private_delivery=receipt)
        o.update(install_over_with_data=True, signed_digest=SIGNED, ciphertext_digest=CIPHER,
                 private_delivery=copy.deepcopy(receipt))
    elif mode == "new":
        a.update(peeled_tag_sha=SHA, previous=CODE-1, release_lookup="verified_absent",
                 publish_mode="atomic_draft", new_assets=(SHA, UNSIGNED, SIGNED, UPDATES))
        o.update(signed_digest=SIGNED, update_digest=UPDATES, publish_mode="atomic_draft")
    else:
        a.update(release_lookup="verified_present", peeled_tag_sha=SHA, published=old,
                 approved_historical_tag=None)
        o.update(published=copy.deepcopy(old))
        if mode == "repair":
            a.update(repair_artifact=(old["id"], SIGNED, UPDATES, UNSIGNED, SIGNED, UPDATES))
            o.update(signed_digest=SIGNED, update_digest=UPDATES)
        else:
            upstream = None if site_manual else dict(
                workflow_id=WF_IDS["new"], workflow_path=WORKFLOW["new"], run_id=31, attempt=1,
                conclusion="success", target_sha=SHA, target_tree=TREE, tag=TAG,
            )
            a.update(site_source=(SHA, TREE), latest_release_id=61, site_identifier=SITE[mode],
                     provider_site_digest=SITE_ID, upstream_release_run=upstream)
            o.update(site_sha=SHA, site_identifier=SITE[mode], provider_site_digest=SITE_ID,
                     upstream_release_run=copy.deepcopy(upstream))
            if mode == "netlify":
                a.update(pending_since_recorder=4, recorder_status="verified")
    bind(a, o)
    return a, o


def bind(a, o):
    # Synthetic independent issuer only; production MUST NOT regenerate approval out of new observations.
    a["grant"] = approval_binding(a, o)


class Boundary(unittest.TestCase):
    def held(self, a, o, expect=None):
        result = compare(a, o, NOW)
        self.assertTrue(result.observation.startswith("HOLD_"), result)
        self.assertFalse(result.authorizes_any_action)
        self.assertTrue(result.shadow_only)
        if expect:
            self.assertEqual(result.observation, expect)
        return result

    def test_modes_are_observations_only(self):
        for mode in ENV:
            a, o = sample(mode)
            result = compare(a, o, NOW)
            self.assertEqual(result.observation, "MATCH_" + mode.upper())
            self.assertFalse(result.authorizes_any_action)
            self.assertTrue(result.shadow_only)

    def test_shadow_module_has_no_side_effect_imports_and_frozen_result(self):
        src = (Path(__file__).resolve().parent / "shadow.py").read_text(encoding="utf-8")
        tree = ast.parse(src)
        forbidden = {"os", "sys", "subprocess", "urllib", "http", "socket", "pathlib", "shutil", "tempfile"}
        imported = set()
        for node in ast.walk(tree):
            if isinstance(node, ast.Import):
                imported.update(alias.name.split(".")[0] for alias in node.names)
            elif isinstance(node, ast.ImportFrom) and node.module:
                imported.add(node.module.split(".")[0])
        self.assertTrue(imported.isdisjoint(forbidden), imported & forbidden)
        a, o = sample("new")
        res = compare(a, o, NOW)
        with self.assertRaises(Exception):
            res.observation = "AUTHORIZE"
        with self.assertRaises(Exception):
            res.authorizes_any_action = True

    def test_pr_tag_dispatch_and_other_repo(self):
        for mode in ENV:
            for delta in ({"event": "pull_request"}, {"event": "pull_request_target"},
                          {"ref": "refs/heads/feature"}, {"repository": "fork/Re-BiliTerminal"}):
                with self.subTest(mode=mode, delta=delta):
                    a, o = sample(mode); o.update(delta)
                    bind(a, o)  # Even matching synthetic intent cannot rescue the wrong event boundary.
                    self.held(a, o)
        for mode in ("new", "qa", "repair"):
            a, o = sample(mode)
            o.update(event="workflow_dispatch", ref="refs/tags/"+TAG)
            bind(a, o)
            self.held(a, o)

    def test_provenance_rc_identifier_and_gate(self):
        for delta in ({"checkout_sha": OTHER}, {"checkout_tree": OTHER}, {"workflow_sha": OTHER},
                      {"workflow_id": 999}, {"workflow_path": WORKFLOW["new"]}, {"attempt": 2},
                      {"run_id": 7}, {"environment": "other"}):
            a, o = sample("qa"); o.update(delta); self.held(a, o)
        for delta in ({"state": "PASS"}, {"state": "SKIPPED"}, {"sha": OTHER}, {"tree": OTHER},
                      {"workflow_id": 0}, {"workflow_id": True}, {"completed_at": NOW-7201},
                      {"completed_at": NOW+1}, {"attempt": 0}, {"unsigned_apk": "0"*64},
                      {"artifact_digest": "0"*64}, {"build_config": "?"}, {"build_manifest": ""},
                      {"run_id": True}, {"run_id": 42}, {"latest_for_candidate": False},
                      {"latest_for_candidate": 1}):
            with self.subTest(rc_delta=delta):
                a, o = sample("qa"); a["rc"].update(delta); o["rc"] = copy.deepcopy(a["rc"]); bind(a, o)
                self.held(a, o, "HOLD_RC")
        for change in ({"attempt": True}, {"run_id": 18}, {"gate_digest": SIGNED},
                       {"artifact_digest": SIGNED}, {"workflow_id": 100}):
            a, o = sample("qa"); o["rc"].update(change)
            self.held(a, o, "HOLD_RC")
        for delta in ({"protected_source": False}, {"target_in_main": None}, {"workflow_path": WORKFLOW["pages"]},
                      {"workflow_id": 0}, {"workflow_id": True}, {"run_id": 0}, {"attempt": 0},
                      {"reviewed": "true"}, {"grant_unused": False}, {"protected_environment": None},
                      {"grant_expires_at": NOW}, {"grant_issued_at": NOW+3}, {"collected_at": 0},
                      {"max_age_seconds": False}):
            a, o = sample("qa"); a.update(delta); self.held(a, o)
        for mode in ("qa", "new"):
            a, o = sample(mode)
            a.update(current_main=OTHER, current_main_tree=MAIN_TREE, workflow_sha=OTHER)
            o.update(event_sha=OTHER, workflow_sha=OTHER, checkout_sha=OTHER, checkout_tree=MAIN_TREE)
            bind(a, o)
            self.held(a, o, "HOLD_OLD_CANDIDATE")

    def test_qa_encryption_installover_and_package(self):
        for delta in ({"raw_uploaded": True}, {"raw_uploaded": 0}, {"delivery": "public-artifact"},
                      {"signed_digest": "abc"}, {"ciphertext_digest": SIGNED}, {"install_over_with_data": False},
                      {"package": PACKAGE+".test"}, {"version_name": "1.7.0"}, {"version_code": CODE-1},
                      {"signer": CONFIG}):
            a, o = sample("qa"); o.update(delta); self.held(a, o)
        a, o = sample("qa"); a["installed"] = (PACKAGE, SIGNER, "1.6.1", CODE-1); bind(a, o)
        self.held(a, o, "HOLD_QA_COMPATIBILITY")
        a, o = sample("qa"); del a["private_delivery"]
        self.held(a, o, "HOLD_MALFORMED")

    def test_new_vs_same_tag_and_outage(self):
        for delta in ({"release_lookup": "verified_present"}, {"release_lookup": "draft_exists"},
                      {"release_lookup": "http_403"}, {"release_lookup": "http_429"},
                      {"release_lookup": "http_500"}, {"release_lookup": "redirect"},
                      {"release_lookup": "timeout"}, {"release_lookup": "truncated"},
                      {"release_lookup": "unknown"}, {"previous": None},
                      {"previous": CODE}, {"previous": 0}, {"previous": True}, {"peeled_tag_sha": OTHER}):
            with self.subTest(delta=delta):
                a, o = sample("new"); a.update(delta); bind(a, o); self.held(a, o)
        for bad_publish in ("direct_public", "clobber", "overwrite", "", None):
            with self.subTest(publish_mode=bad_publish):
                a, o = sample("new"); a["publish_mode"] = bad_publish; o["publish_mode"] = bad_publish
                bind(a, o); self.held(a, o, "HOLD_NEW_RELEASE")
        a, o = sample("new"); o["tag_transition"] = "forced"; bind(a, o)
        self.held(a, o, "HOLD_NEW_RELEASE")
        a, o = sample("repair"); a["repair_artifact"] = (61, SIGNED, UPDATES, UNSIGNED, CONFIG, UPDATES)
        bind(a, o); self.held(a, o, "HOLD_REPAIR_ARTIFACT")
        for delta in ({"sha": OTHER}, {"code": CODE+1}, {"id": 62}, {"update_json": SIGNED},
                      {"release_run_id": 99}, {"release_attempt": 2}):
            with self.subTest(obs_published_delta=delta):
                a, o = sample("repair"); o["published"].update(delta)
                self.held(a, o, "HOLD_PUBLISHED_IDENTITY")
        for delta in ({"release_run_id": 17}, {"release_run_id": 0}, {"release_attempt": 0}):
            with self.subTest(auth_published_delta=delta):
                a, o = sample("repair"); a["published"].update(delta); o["published"].update(delta)
                bind(a, o); self.held(a, o, "HOLD_PUBLISHED_IDENTITY")

    def test_recorder_cadence_and_force_is_site_only(self):
        for p, result in [(0, "NOT_DUE_NETLIFY"), (3, "NOT_DUE_NETLIFY"), (4, "MATCH_NETLIFY"),
                          (7, "MATCH_NETLIFY"), (None, "HOLD_NETLIFY_RECORDER"), (True, "HOLD_NETLIFY_RECORDER")]:
            a, o = sample("netlify"); a["pending_since_recorder"] = p; bind(a, o)
            self.assertEqual(compare(a, o, NOW).observation, result)
        a, o = sample("netlify"); a["recorder_status"] = "unreachable"; bind(a, o)
        self.held(a, o, "HOLD_NETLIFY_RECORDER")
        for mode in SITE:
            a, o = sample(mode, True)
            if mode == "netlify": a["pending_since_recorder"] = 0
            bind(a, o); self.assertEqual(compare(a, o, NOW).observation, "MATCH_"+mode.upper())
            a["latest_release_id"] = 70; bind(a, o)
            self.held(a, o, "HOLD_SITE_IDENTITY")
            a["latest_release_id"] = 61; o["site_sha"] = OTHER; bind(a, o)
            self.held(a, o, "HOLD_SITE_IDENTITY")

    def test_manually_updated_site_copy_separates_release_and_source(self):
        # Older immutable published RC; newer trusted main with urgent site text changes.
        for mode in SITE:
            a, o = sample(mode, True)
            a.update(current_main=OTHER, current_main_tree="d"*40, workflow_sha=OTHER,
                     site_source=(OTHER, "d"*40))
            o.update(event_sha=OTHER, workflow_sha=OTHER, checkout_sha=OTHER,
                     checkout_tree="d"*40, site_sha=OTHER)
            a["rc"]["completed_at"] = 1; o["rc"]["completed_at"] = 1; bind(a, o)
            self.assertEqual(compare(a, o, NOW).observation, "MATCH_"+mode.upper())
            a["site_source"] = ("e"*40, TREE); o.update(checkout_sha="e"*40, checkout_tree=TREE, site_sha="e"*40)
            bind(a, o); self.held(a, o, "HOLD_PROVENANCE")
            o.update(checkout_sha=OTHER, checkout_tree="d"*40)
            bind(a, o); self.held(a, o, "HOLD_SITE_IDENTITY")
            # Malformed site_source tuple arity must fail closed cleanly.
            a, o = sample(mode, True); a["site_source"] = (SHA,); bind(a, o)
            self.held(a, o, "HOLD_GIT_IDENTITY")

    def test_new_binds_signed_and_update_before_publish(self):
        a, o = sample("new"); o["signed_digest"] = CONFIG
        self.held(a, o, "HOLD_NEW_ASSETS")
        a, o = sample("new"); o["update_digest"] = CONFIG
        self.held(a, o, "HOLD_NEW_ASSETS")

    def test_exact_historical_tag_only_for_existing_release(self):
        for mode in ("repair", "new"):
            a, o = sample(mode); t = TAG+"-fix1"
            a["tag"] = t
            if mode == "repair":
                a["approved_historical_tag"] = t
                a["published"]["tag"] = t; o["published"]["tag"] = t
            else:
                o["ref"] = "refs/tags/"+t
            bind(a, o)
            self.assertEqual(compare(a, o, NOW).observation, "MATCH_REPAIR" if mode == "repair" else "HOLD_TAG")
            if mode == "repair":
                a["approved_historical_tag"] = None; bind(a, o); self.held(a, o, "HOLD_TAG")

    def test_malformed_snapshot_never_authorizes(self):
        for a, o, t in (({}, {}, NOW), (None, None, NOW), ({}, {"mode": []}, NOW), ({}, {}, True)):
            self.assertTrue(compare(a, o, t).observation.startswith("HOLD_"))
            self.assertFalse(compare(a, o, t).authorizes_any_action)
        for mode in ENV:
            a, o = sample(mode); o["unknown"] = False
            self.held(a, o, "HOLD_MALFORMED")
            a, o = sample(mode); a["unknown"] = False
            self.held(a, o, "HOLD_MALFORMED")
            a, o = sample(mode); a["rc"]["unknown"] = False; o["rc"]["unknown"] = False; bind(a, o)
            self.held(a, o, "HOLD_RC")

    # Eleven reproduced false positives from the R1 independent review.
    def test_r2_plaintext_digest_cannot_be_delivered_as_ciphertext(self):
        a, o = sample("qa")
        o["ciphertext_digest"] = SIGNED
        a["private_delivery"]["ciphertext_digest"] = SIGNED
        o["private_delivery"]["ciphertext_digest"] = SIGNED
        bind(a, o)
        self.held(a, o, "HOLD_QA_DELIVERY")
        a, o = sample("qa")
        a["private_delivery"]["encryption_status"] = "unknown"
        o["private_delivery"]["encryption_status"] = "unknown"
        bind(a, o)
        self.held(a, o, "HOLD_QA_DELIVERY")

    def test_r2_site_cannot_inherit_signing_or_expose_apk(self):
        for mode in SITE:
            for delta in ({"raw_uploaded": True, "signing_credentials_used": True},
                          {"signing_credentials_used": True}, {"release_write_granted": True},
                          {"site_credentials_used": 1}):
                a, o = sample(mode); a.update(delta); o.update(delta); bind(a, o)
                self.held(a, o, "HOLD_CREDENTIAL_BOUNDARY")
            a, o = sample(mode); o["signed_digest"] = SIGNED
            self.held(a, o, "HOLD_MALFORMED")

    def test_r2_snapshot_must_not_predate_evidence_or_grant(self):
        a, o = sample("new"); a["rc"]["completed_at"] = NOW; o["rc"]["completed_at"] = NOW; bind(a, o)
        self.held(a, o, "HOLD_RC")
        a, o = sample("new"); a["grant_issued_at"] = NOW; bind(a, o); self.held(a, o, "HOLD_GRANT")
        a, o = sample("new"); a["grant_issued_at"] = NOW-51; bind(a, o); self.held(a, o, "HOLD_GRANT")
        a, o = sample("new"); a["grant_expires_at"] = NOW+7201; bind(a, o); self.held(a, o, "HOLD_GRANT")
        a, o = sample("new"); a["collected_at"] = NOW; a["grant_issued_at"] = NOW
        a["rc"]["completed_at"] = NOW; o["rc"]["completed_at"] = NOW; bind(a, o)
        self.assertEqual(compare(a, o, NOW).observation, "MATCH_NEW")

    def test_r2_full_rc_receipt_is_part_of_immutable_grant(self):
        for delta in ({"run_id": 18, "attempt": 2}, {"build_manifest": CONFIG}, {"build_config": MANIFEST},
                      {"completed_at": NOW-49}, {"artifact_digest": "d"*64}):
            a, o = sample("qa")
            a["rc"].update(delta); o["rc"].update(delta)
            self.held(a, o, "HOLD_GRANT")
            bind(a, o)
            self.assertEqual(compare(a, o, NOW).observation, "MATCH_QA")

    def test_r2_forced_manual_tag_transition_rejected_even_with_bound_grant(self):
        for mode in ("qa", "repair", "pages", "netlify"):
            for transition in ("forced", "created", "deleted", "unknown"):
                a, o = sample(mode, mode in SITE); o["tag_transition"] = transition; bind(a, o)
                self.held(a, o)
        a, o = sample("repair")
        self.assertEqual(compare(a, o, NOW).observation, "MATCH_REPAIR")

    def test_r2_release_id_replacement_needs_new_repair_grant(self):
        a, o = sample("repair")
        a["published"]["id"] = 62; o["published"]["id"] = 62
        a["repair_artifact"] = (62, SIGNED, UPDATES, UNSIGNED, SIGNED, UPDATES)
        self.held(a, o, "HOLD_GRANT")
        bind(a, o)
        self.assertEqual(compare(a, o, NOW).observation, "MATCH_REPAIR")

    def test_r2_update_json_replacement_needs_new_release_grant(self):
        a, o = sample("new"); o["update_digest"] = CONFIG
        a["new_assets"] = (SHA, UNSIGNED, SIGNED, CONFIG)
        self.held(a, o, "HOLD_GRANT")
        bind(a, o)
        self.assertEqual(compare(a, o, NOW).observation, "MATCH_NEW")

    def test_r2_qa_apk_replacement_needs_new_grant(self):
        a, o = sample("qa")
        o["signed_digest"] = CONFIG
        a["qa_artifact"] = (SHA, UNSIGNED, CONFIG)
        a["private_delivery"]["signed_digest"] = CONFIG; o["private_delivery"]["signed_digest"] = CONFIG
        self.held(a, o, "HOLD_GRANT")
        bind(a, o)
        self.assertEqual(compare(a, o, NOW).observation, "MATCH_QA")

    def test_r2_one_commit_cannot_have_two_trees(self):
        a, o = sample("qa"); a["current_main_tree"] = OTHER; bind(a, o)
        self.held(a, o, "HOLD_GIT_IDENTITY")
        a, o = sample("qa")
        self.assertEqual(compare(a, o, NOW).observation, "MATCH_QA")

    def test_r2_explicit_site_identity_binds_destination(self):
        a, o = sample("netlify")
        a["site_identifier"] = "wrong-site"; o["site_identifier"] = "wrong-site"; bind(a, o)
        self.held(a, o, "HOLD_SITE_IDENTITY")
        a, o = sample("netlify")
        a["provider_site_digest"] = CONFIG; o["provider_site_digest"] = CONFIG
        self.held(a, o, "HOLD_GRANT")
        a, o = sample("netlify")
        self.assertEqual(compare(a, o, NOW).observation, "MATCH_NETLIFY")

    def test_r2_manual_override_has_explicit_recorder_absence(self):
        a, o = sample("netlify", True)
        a.update(recorder_status="not_required_manual", pending_since_recorder=None); bind(a, o)
        self.assertEqual(compare(a, o, NOW).observation, "MATCH_NETLIFY")
        a, o = sample("netlify")
        a.update(recorder_status="not_required_manual", pending_since_recorder=None); bind(a, o)
        self.held(a, o, "HOLD_NETLIFY_RECORDER")
        for status, pending in (("unknown", None), ("verified", False), ("not_required_manual", 4)):
            a, o = sample("netlify", True)
            a.update(recorder_status=status, pending_since_recorder=pending); bind(a, o)
            self.held(a, o, "HOLD_NETLIFY_RECORDER")

    def test_r2_revision_bound_package_policy_and_expiring_grant(self):
        a, o = sample("new")
        a["signer"] = CONFIG; o["signer"] = CONFIG
        self.held(a, o, "HOLD_PACKAGE_POLICY")
        a, o = sample("new")
        a["version_code"] = CODE+1; o["version_code"] = CODE+1
        self.held(a, o, "HOLD_GRANT")
        a, o = sample("qa"); a["grant_expires_at"] += 30
        self.held(a, o, "HOLD_GRANT")
        a, o = sample("qa"); a["private_delivery"]["recipient_status"] = "unverified"
        o["private_delivery"]["recipient_status"] = "unverified"; bind(a, o)
        self.held(a, o, "HOLD_QA_DELIVERY")

    def test_r3_qa_unsigned_signed_and_ciphertext_roles_distinct(self):
        for signed, cipher in ((UNSIGNED, CIPHER), (SIGNED, UNSIGNED), (ARCHIVE, CIPHER), (GATE, CIPHER)):
            with self.subTest(signed=signed, cipher=cipher):
                a, o = sample("qa")
                o.update(signed_digest=signed, ciphertext_digest=cipher)
                a["qa_artifact"] = (SHA, UNSIGNED, signed)
                a["private_delivery"].update(signed_digest=signed, ciphertext_digest=cipher)
                o["private_delivery"].update(signed_digest=signed, ciphertext_digest=cipher)
                bind(a, o)
                self.held(a, o, "HOLD_ARTIFACT_ROLES")

    def test_r3_new_unsigned_signed_and_update_roles_distinct(self):
        for signed, update in ((UNSIGNED, UPDATES), (SIGNED, SIGNED), (SIGNED, UNSIGNED),
                               (ARCHIVE, UPDATES), (SIGNED, GATE)):
            with self.subTest(signed=signed, update=update):
                a, o = sample("new")
                o.update(signed_digest=signed, update_digest=update)
                a["new_assets"] = (SHA, UNSIGNED, signed, update)
                bind(a, o)
                self.held(a, o, "HOLD_ARTIFACT_ROLES")

    def test_r3_repair_roles_distinct_across_generations(self):
        for old_apk, old_update, signed, update in (
                (UNSIGNED, UPDATES, SIGNED, UPDATES), (SIGNED, UPDATES, UNSIGNED, UPDATES),
                (SIGNED, UPDATES, SIGNED, SIGNED), (SIGNED, SIGNED, SIGNED, UPDATES),
                (CONFIG, UPDATES, SIGNED, CONFIG), (SIGNED, CONFIG, CONFIG, UPDATES),
                (SIGNED, UNSIGNED, SIGNED, UPDATES), (SIGNED, UPDATES, SIGNED, UNSIGNED),
                (ARCHIVE, UPDATES, SIGNED, UPDATES), (SIGNED, UPDATES, SIGNED, GATE)):
            with self.subTest(old_apk=old_apk, old_update=old_update, signed=signed, update=update):
                a, o = sample("repair")
                a["published"].update(apk=old_apk, update_json=old_update)
                o["published"].update(apk=old_apk, update_json=old_update)
                o.update(signed_digest=signed, update_digest=update)
                a["repair_artifact"] = (61, old_apk, old_update, UNSIGNED, signed, update)
                bind(a, o)
                self.held(a, o, "HOLD_ARTIFACT_ROLES")

    def test_r3_published_roles_distinct_for_each_site(self):
        for mode in SITE:
            for apk, update in ((UNSIGNED, UPDATES), (SIGNED, SIGNED), (SIGNED, UNSIGNED),
                                (ARCHIVE, UPDATES), (SIGNED, GATE)):
                with self.subTest(mode=mode, apk=apk, update=update):
                    a, o = sample(mode)
                    a["published"].update(apk=apk, update_json=update)
                    o["published"].update(apk=apk, update_json=update)
                    bind(a, o)
                    self.held(a, o, "HOLD_ARTIFACT_ROLES")

    def test_r3_legitimate_repair_can_reupload_identical_role_bytes(self):
        for signed, update in ((SIGNED, UPDATES), (SIGNED, CIPHER), (CONFIG, UPDATES), (CONFIG, CIPHER)):
            with self.subTest(signed=signed, update=update):
                a, o = sample("repair")
                o.update(signed_digest=signed, update_digest=update)
                a["repair_artifact"] = (61, SIGNED, UPDATES, UNSIGNED, signed, update)
                bind(a, o)
                result = compare(a, o, NOW)
                self.assertEqual(result.observation, "MATCH_REPAIR")
                self.assertFalse(result.authorizes_any_action)

    # R4 (#355/#363 alignment): forged, expired, missing, cross-commit, and wrong-identity/permission negatives.
    def test_r4_official_signer_pin_rejects_forged_certificate_even_with_bound_grant(self):
        for mode in ENV:
            with self.subTest(mode=mode):
                a, o = sample(mode)
                a["signer"] = ROGUE_SIGNER
                o["signer"] = ROGUE_SIGNER
                if mode == "qa":
                    a["installed"] = (PACKAGE, ROGUE_SIGNER, "1.6.1", CODE)
                bind(a, o)
                self.held(a, o, "HOLD_PACKAGE_POLICY")

    def test_r4_permission_matrix_rejects_escalation_and_cross_mode_scopes(self):
        escalations = {
            "qa": [{"contents": "write"}, {"contents": "read", "pages": "write"}, "write-all", {}],
            "new": [{"contents": "read"}, {"contents": "write", "pages": "write"},
                    {"contents": "write", "id-token": "write"}, "write-all"],
            "repair": [{"contents": "read"}, {"contents": "write", "pages": "write"}, "write-all"],
            "netlify": [{"contents": "write"}, {"contents": "read", "pages": "write", "id-token": "write"},
                        {"contents": "read", "id-token": "write"}, "write-all"],
            "pages": [{"contents": "write", "pages": "write", "id-token": "write"},
                      {"contents": "read", "pages": "write"}, {"contents": "read"}, "write-all"],
        }
        for mode, bad_list in escalations.items():
            for bad_perms in bad_list:
                with self.subTest(mode=mode, perms=bad_perms):
                    a, o = sample(mode)
                    a["permissions"] = copy.deepcopy(bad_perms)
                    o["permissions"] = copy.deepcopy(bad_perms)
                    bind(a, o)
                    self.held(a, o, "HOLD_CREDENTIAL_BOUNDARY")
            # Authority vs observation permission mismatch without matching grant.
            a, o = sample(mode)
            o["permissions"] = {"contents": "write", "extra": "write"}
            self.held(a, o, "HOLD_CREDENTIAL_BOUNDARY")

    def test_r4_rc_completeness_rejects_missing_skipped_or_superseded_gates(self):
        for gate_name in sorted(REQUIRED_RC_GATES):
            with self.subTest(missing_gate=gate_name):
                a, o = sample("new")
                del a["rc"]["gates"][gate_name]
                o["rc"] = copy.deepcopy(a["rc"])
                bind(a, o)
                self.held(a, o, "HOLD_RC")
            for bad_status in ("SKIPPED", "UNKNOWN", "FAIL", "CANCELLED", True, None, ""):
                with self.subTest(gate=gate_name, status=bad_status):
                    a, o = sample("new")
                    a["rc"]["gates"][gate_name] = bad_status
                    o["rc"] = copy.deepcopy(a["rc"])
                    bind(a, o)
                    self.held(a, o, "HOLD_RC")
        # Historical green RC superseded by a newer failed/pending run must fail closed.
        for mode in ENV:
            with self.subTest(superseded_mode=mode):
                a, o = sample(mode)
                a["rc"]["latest_for_candidate"] = False
                o["rc"]["latest_for_candidate"] = False
                bind(a, o)
                self.held(a, o, "HOLD_RC")

    def test_r4_expired_snapshots_and_grants_fail_closed(self):
        for mode in ENV:
            with self.subTest(stale_snapshot=mode):
                a, o = sample(mode)
                a["collected_at"] = NOW - a["max_age_seconds"] - 1
                bind(a, o)
                self.held(a, o, "HOLD_STALE_SNAPSHOT")
            with self.subTest(expired_grant=mode):
                a, o = sample(mode)
                a["grant_expires_at"] = NOW - 1
                bind(a, o)
                self.held(a, o, "HOLD_GRANT")
            with self.subTest(consumed_grant=mode):
                a, o = sample(mode)
                a["grant_unused"] = False
                bind(a, o)
                self.held(a, o, "HOLD_GRANT")

    def test_r4_missing_required_fields_fail_closed(self):
        for field in ("workflow_id", "run_id", "attempt", "permissions", "rc", "signer", "grant"):
            with self.subTest(missing_auth=field):
                a, o = sample("new")
                del a[field]
                self.held(a, o, "HOLD_MALFORMED")
        for field in ("workflow_id", "run_id", "attempt", "permissions", "publish_mode", "signed_digest"):
            with self.subTest(missing_obs=field):
                a, o = sample("new")
                del o[field]
                self.held(a, o, "HOLD_MALFORMED")
        for field in ("workflow_id", "artifact_digest", "gates", "latest_for_candidate"):
            with self.subTest(missing_rc=field):
                a, o = sample("new")
                del a["rc"][field]
                o["rc"] = copy.deepcopy(a["rc"])
                bind(a, o)
                self.held(a, o, "HOLD_RC")

    def test_r4_cross_commit_and_wrong_identity_fail_closed(self):
        # 1. Cross-commit RC: RC ran on OTHER commit/tree while candidate is SHA/TREE.
        for rc_delta in ({"sha": OTHER}, {"tree": OTHER}):
            a, o = sample("new")
            a["rc"].update(rc_delta); o["rc"].update(rc_delta); bind(a, o)
            self.held(a, o, "HOLD_RC")
        # 2. Cross-commit release: grant bound to SHA/TREE replayed on OTHER commit.
        a, o = sample("new")
        a.update(target=OTHER, current_main=OTHER, peeled_tag_sha=OTHER, workflow_sha=OTHER)
        a["rc"]["sha"] = OTHER
        a["new_assets"] = (OTHER, UNSIGNED, SIGNED, UPDATES)
        o.update(event_sha=OTHER, workflow_sha=OTHER, checkout_sha=OTHER)
        o["rc"]["sha"] = OTHER
        self.held(a, o, "HOLD_GRANT")
        # 3. Wrong workflow/run/attempt identity between authority and observation.
        for field, bad in (("workflow_id", 777), ("run_id", 99), ("attempt", 2)):
            with self.subTest(identity_mismatch=field):
                a, o = sample("new")
                o[field] = bad
                self.held(a, o, "HOLD_PROVENANCE")
        # 4. Same run_id shared between unprivileged RC and privileged release/deploy run.
        for mode in ENV:
            with self.subTest(shared_run_mode=mode):
                a, o = sample(mode)
                a["run_id"] = a["rc"]["run_id"]
                o["run_id"] = a["rc"]["run_id"]
                bind(a, o)
                self.held(a, o, "HOLD_RC")
        # 5. Published release provenance shares run_id with unprivileged RC run.
        for mode in ("repair", "pages", "netlify"):
            with self.subTest(published_rc_collision=mode):
                a, o = sample(mode)
                a["published"]["release_run_id"] = a["rc"]["run_id"]
                o["published"]["release_run_id"] = a["rc"]["run_id"]
                bind(a, o)
                self.held(a, o, "HOLD_PUBLISHED_IDENTITY")
        # 6. Cross-commit published release on site deploy (tag points to SHA, published claims OTHER).
        for mode in SITE:
            with self.subTest(cross_commit_site=mode):
                a, o = sample(mode)
                a["published"]["sha"] = OTHER
                o["published"]["sha"] = OTHER
                bind(a, o)
                self.held(a, o, "HOLD_PUBLISHED_IDENTITY")

    # R5 (review fixes): strict int workflow_id & trusted-main-only controller scripts across all modes.
    def test_r5_workflow_id_rejects_float_bool_and_wrong_id(self):
        for mode in ENV:
            for bad_obs in (1.0, True, False, 2, 0, -1, "1", None):
                with self.subTest(mode=mode, bad_obs_workflow_id=bad_obs):
                    a, o = sample(mode)
                    a["workflow_id"] = 1
                    o["workflow_id"] = 1
                    bind(a, o)
                    self.assertEqual(compare(a, o, NOW).observation, "MATCH_" + mode.upper())
                    o["workflow_id"] = bad_obs
                    self.held(a, o, "HOLD_PROVENANCE")
            for bad_auth in (1.0, True, False, 0, -1, "1", None):
                with self.subTest(mode=mode, bad_auth_workflow_id=bad_auth):
                    a, o = sample(mode)
                    a["workflow_id"] = bad_auth
                    o["workflow_id"] = 1
                    self.held(a, o, "HOLD_PROVENANCE")

    def test_r5_trusted_main_controller_rejects_tag_and_non_main_checkouts(self):
        # 1. Tag-push workflow execution is rejected for new, pages, and netlify even when sha == main.
        for mode, expect in (("new", "HOLD_NEW_RELEASE"), ("pages", "HOLD_DEPLOY_EVENT"),
                             ("netlify", "HOLD_DEPLOY_EVENT")):
            with self.subTest(tag_push_rejected=mode):
                a, o = sample(mode)
                o.update(event="push", ref="refs/tags/" + TAG)
                bind(a, o)
                self.held(a, o, expect)
        # 2. Historical repair runs trusted-main controller (OTHER, MAIN_TREE) while target/tag/RC/assets stay (SHA, TREE).
        a, o = sample("repair")
        a.update(current_main=OTHER, current_main_tree=MAIN_TREE, workflow_sha=OTHER)
        o.update(event_sha=OTHER, workflow_sha=OTHER, checkout_sha=OTHER, checkout_tree=MAIN_TREE)
        bind(a, o)
        res = compare(a, o, NOW)
        self.assertEqual(res.observation, "MATCH_REPAIR")
        self.assertFalse(res.authorizes_any_action)
        for bad_repair in (
                ({"checkout_sha": SHA, "checkout_tree": TREE}, {}),
                ({"workflow_sha": SHA}, {"workflow_sha": SHA}),
                ({"checkout_sha": SHA}, {}),
                ({"checkout_tree": TREE}, {})):
            with self.subTest(bad_repair=bad_repair):
                a2, o2 = copy.deepcopy(a), copy.deepcopy(o)
                o2.update(bad_repair[0]); a2.update(bad_repair[1]); bind(a2, o2)
                self.held(a2, o2, "HOLD_PROVENANCE")
        # 3. Auto and manual site deploys must run trusted-main controller & site_source (OTHER, MAIN_TREE),
        #    while release target/tag/RC/published remain bound to (SHA, TREE); cadence stays intact.
        for mode in SITE:
            for site_manual in (False, True):
                a, o = sample(mode, site_manual=site_manual)
                a.update(current_main=OTHER, current_main_tree=MAIN_TREE, workflow_sha=OTHER,
                         site_source=(OTHER, MAIN_TREE))
                o.update(event_sha=OTHER, workflow_sha=OTHER, checkout_sha=OTHER,
                         checkout_tree=MAIN_TREE, site_sha=OTHER)
                a["rc"]["completed_at"] = 1; o["rc"]["completed_at"] = 1
                bind(a, o)
                res = compare(a, o, NOW)
                self.assertEqual(res.observation, "MATCH_" + mode.upper())
                self.assertFalse(res.authorizes_any_action)
                if mode == "netlify" and not site_manual:
                    a_due, o_due = copy.deepcopy(a), copy.deepcopy(o)
                    a_due["pending_since_recorder"] = 3; bind(a_due, o_due)
                    self.assertEqual(compare(a_due, o_due, NOW).observation, "NOT_DUE_NETLIFY")
                # Reject checking out the old release tag (SHA, TREE) as controller or site_source.
                a_tag, o_tag = copy.deepcopy(a), copy.deepcopy(o)
                a_tag["site_source"] = (SHA, TREE)
                o_tag.update(checkout_sha=SHA, checkout_tree=TREE, site_sha=SHA)
                bind(a_tag, o_tag)
                self.held(a_tag, o_tag, "HOLD_PROVENANCE")
                # Reject keeping controller on main but pointing site_source/site_sha to old tag (SHA, TREE).
                a_src, o_src = copy.deepcopy(a), copy.deepcopy(o)
                a_src["site_source"] = (SHA, TREE); o_src["site_sha"] = SHA
                bind(a_src, o_src)
                self.held(a_src, o_src, "HOLD_SITE_IDENTITY")
                # Reject running controller workflow_sha from the old tag.
                a_wf, o_wf = copy.deepcopy(a), copy.deepcopy(o)
                a_wf["workflow_sha"] = SHA; o_wf["workflow_sha"] = SHA
                bind(a_wf, o_wf)
                self.held(a_wf, o_wf, "HOLD_PROVENANCE")

    # R6 (review fix): upstream Release workflow_run provenance for auto site deploy; manual needs no fake event.
    def test_r6_auto_deploy_requires_exact_upstream_release_run_and_manual_rejects_fabricated_event(self):
        for mode in SITE:
            # 1. Replacing published.release_run_id (even with rebound grant) without matching upstream fails closed.
            with self.subTest(mode=mode, case="rebound_published_release_run_id"):
                a, o = sample(mode)
                a["published"]["release_run_id"] = 999
                o["published"]["release_run_id"] = 999
                bind(a, o)
                self.held(a, o, "HOLD_UPSTREAM_RELEASE")
            # 2. Missing upstream evidence (None or missing required key) fails closed.
            with self.subTest(mode=mode, case="missing_upstream_none"):
                a, o = sample(mode)
                a["upstream_release_run"] = None
                o["upstream_release_run"] = None
                bind(a, o)
                self.held(a, o, "HOLD_UPSTREAM_RELEASE")
            for missing_key in ("workflow_id", "workflow_path", "run_id", "attempt",
                                "conclusion", "target_sha", "target_tree", "tag"):
                with self.subTest(mode=mode, missing_key=missing_key):
                    a, o = sample(mode)
                    del a["upstream_release_run"][missing_key]
                    o["upstream_release_run"] = copy.deepcopy(a["upstream_release_run"])
                    bind(a, o)
                    self.held(a, o, "HOLD_UPSTREAM_RELEASE")
            # 3. Wrong run, wrong attempt, wrong workflow/path, failure/cancelled, cross SHA/tree/tag, float/bool.
            bad_deltas = [
                {"run_id": 32}, {"attempt": 2}, {"workflow_id": 999},
                {"workflow_id": WF_IDS[mode]}, {"workflow_id": RC_WF_ID},
                {"workflow_path": WORKFLOW["qa"]}, {"workflow_path": WORKFLOW[mode]},
                {"run_id": 42}, {"run_id": 17},
                {"conclusion": "failure"}, {"conclusion": "cancelled"},
                {"conclusion": "skipped"}, {"conclusion": "in_progress"}, {"conclusion": True},
                {"target_sha": OTHER}, {"target_tree": MAIN_TREE}, {"tag": "v1.6.2"},
                {"attempt": True}, {"workflow_id": True},
            ]
            for delta in bad_deltas:
                with self.subTest(mode=mode, bad_upstream=delta):
                    a, o = sample(mode)
                    a["upstream_release_run"].update(delta)
                    o["upstream_release_run"] = copy.deepcopy(a["upstream_release_run"])
                    bind(a, o)
                    self.held(a, o, "HOLD_UPSTREAM_RELEASE")
            # Float in authority upstream_release_run is rejected at freeze/compare without authorizing.
            with self.subTest(mode=mode, bad_upstream_float=31.0):
                a, o = sample(mode)
                a["upstream_release_run"]["run_id"] = 31.0
                o["upstream_release_run"]["run_id"] = 31.0
                self.held(a, o, "HOLD_MALFORMED")
            # 4. Observation disagrees with authority on upstream_release_run (including float/bool).
            for obs_delta in ({"run_id": 32}, {"attempt": 2}, {"attempt": True}, {"run_id": 31.0}):
                with self.subTest(mode=mode, obs_upstream_mismatch=obs_delta):
                    a, o = sample(mode)
                    o["upstream_release_run"].update(obs_delta)
                    self.held(a, o, "HOLD_UPSTREAM_RELEASE")
            # 5. Manual refresh works cleanly with upstream_release_run=None and rejects fabricated upstream events.
            a_m, o_m = sample(mode, site_manual=True)
            self.assertIsNone(a_m["upstream_release_run"])
            self.assertIsNone(o_m["upstream_release_run"])
            res_m = compare(a_m, o_m, NOW)
            self.assertEqual(res_m.observation, "MATCH_" + mode.upper())
            self.assertFalse(res_m.authorizes_any_action)
            fake_upstream = dict(workflow_id=WF_IDS["new"], workflow_path=WORKFLOW["new"], run_id=31,
                                 attempt=1, conclusion="success", target_sha=SHA, target_tree=TREE, tag=TAG)
            a_m["upstream_release_run"] = copy.deepcopy(fake_upstream)
            o_m["upstream_release_run"] = copy.deepcopy(fake_upstream)
            bind(a_m, o_m)
            self.held(a_m, o_m, "HOLD_UPSTREAM_RELEASE")


if __name__ == "__main__":
    unittest.main()
