"""Entirely invented, offline receipts; no Android packages, environment variables or network."""
import copy
import unittest

from shadow import compare, approval_binding, ENV, MAIN, PACKAGE, REPO, SITE, WORKFLOW

SHA, TREE, OTHER = "a" * 40, "b" * 40, "c" * 40
SIGNER, CONFIG, UNSIGNED, GATE = (c * 64 for c in "1234")
SIGNED, UPDATES, CIPHER, MANIFEST, ENCRYPTION_RECEIPT, SITE_ID = (c * 64 for c in "56789a")
NOW, TAG, CODE = 10000, "v1.6.1", 20261221


def sample(mode, site_manual=False):
    manual = mode in ("qa", "repair") or site_manual
    rc = dict(state="FULL_RC_PASS", sha=SHA, tree=TREE, run_id=17, attempt=1,
              completed_at=NOW-50, gate_digest=GATE, build_config=CONFIG,
              build_manifest=MANIFEST, unsigned_apk=UNSIGNED)
    flags = dict(raw_uploaded=False, signing_credentials_used=mode not in SITE,
                 site_credentials_used=mode in SITE, release_write_granted=mode in ("new", "repair"))
    old = dict(tag=TAG, sha=SHA, code=CODE, id=61, apk=SIGNED, update_json=UPDATES, rc_digest=GATE)
    o = dict(mode=mode, repository=REPO, event="workflow_dispatch" if manual else "push",
             ref=MAIN if manual else "refs/tags/" + TAG, tag_transition="none" if manual else "created",
             event_sha=SHA, workflow_sha=SHA, checkout_sha=SHA, checkout_tree=TREE,
             workflow_path=WORKFLOW[mode], run_id=42, attempt=1, rc=copy.deepcopy(rc),
             package=PACKAGE, signer=SIGNER, version_name="1.6.1", version_code=CODE,
             environment=ENV[mode], delivery={"new": "official-release", "repair": "official-release",
             "qa": "encrypted-recipient-only"}.get(mode, "website-only"), **flags)
    a = dict(target=SHA, current_main=SHA, tree=TREE, workflow_sha=SHA, canonical_repo=REPO,
             workflow_path=WORKFLOW[mode], protected_source=True, target_in_main=True, rc=rc, collected_at=NOW-1,
             max_age_seconds=7200, grant_unused=True, grant_issued_at=NOW-10, grant_expires_at=NOW+60,
             protected_environment=ENV[mode], reviewed=True, tag=TAG,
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
                 new_assets=(SHA, UNSIGNED, SIGNED, UPDATES))
        o.update(signed_digest=SIGNED, update_digest=UPDATES)
    else:
        a.update(release_lookup="verified_present", peeled_tag_sha=SHA, published=old,
                 approved_historical_tag=None)
        o.update(published=copy.deepcopy(old))
        if mode == "repair":
            a.update(repair_artifact=(old["id"], SIGNED, UPDATES, UNSIGNED, SIGNED, UPDATES))
            o.update(signed_digest=SIGNED, update_digest=UPDATES)
        else:
            a.update(site_source=(SHA, TREE), latest_release_id=61, site_identifier=SITE[mode],
                     provider_site_digest=SITE_ID)
            o.update(site_sha=SHA, site_identifier=SITE[mode], provider_site_digest=SITE_ID)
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
        if expect:
            self.assertEqual(result.observation, expect)
        return result

    def test_modes_are_observations_only(self):
        for mode in ENV:
            a, o = sample(mode)
            result = compare(a, o, NOW)
            self.assertEqual(result.observation, "MATCH_" + mode.upper())
            self.assertFalse(result.authorizes_any_action)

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
                      {"workflow_path": WORKFLOW["new"]}, {"attempt": 2}, {"run_id": 7}, {"environment": "other"}):
            a, o = sample("qa"); o.update(delta); self.held(a, o)
        for delta in ({"state": "PASS"}, {"state": "SKIPPED"}, {"sha": OTHER}, {"tree": OTHER},
                      {"completed_at": NOW-7201}, {"completed_at": NOW+1}, {"attempt": 0},
                      {"unsigned_apk": "0"*64}, {"build_config": "?"}, {"build_manifest": ""},
                      {"run_id": True}):
            a, o = sample("qa"); a["rc"].update(delta); o["rc"] = dict(a["rc"]); bind(a, o)
            self.held(a, o, "HOLD_RC")
        for change in ({"attempt": True}, {"run_id": 18}, {"gate_digest": SIGNED}):
            a, o = sample("qa"); o["rc"].update(change)
            self.held(a, o, "HOLD_RC")
        for delta in ({"protected_source": False}, {"target_in_main": None}, {"workflow_path": WORKFLOW["pages"]},
                      {"reviewed": "true"}, {"grant_unused": False}, {"protected_environment": None},
                      {"grant_expires_at": NOW}, {"grant_issued_at": NOW+3}, {"collected_at": 0},
                      {"max_age_seconds": False}):
            a, o = sample("qa"); a.update(delta); self.held(a, o)
        for mode in ("qa", "new"):
            a, o = sample(mode); a["current_main"] = OTHER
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
        for delta in ({"release_lookup": "verified_present"}, {"release_lookup": "unknown"}, {"previous": None},
                      {"previous": CODE}, {"previous": 0}, {"previous": True}, {"peeled_tag_sha": OTHER}):
            a, o = sample("new"); a.update(delta); bind(a, o); self.held(a, o)
        a, o = sample("new"); o["tag_transition"] = "forced"; bind(a, o)
        self.held(a, o, "HOLD_NEW_RELEASE")
        a, o = sample("repair"); a["repair_artifact"] = (61, SIGNED, UPDATES, UNSIGNED, CONFIG, UPDATES)
        bind(a, o); self.held(a, o, "HOLD_REPAIR_ARTIFACT")
        for delta in ({"sha": OTHER}, {"code": CODE+1}, {"id": 62}, {"update_json": SIGNED}):
            a, o = sample("repair"); o["published"].update(delta)
            self.held(a, o, "HOLD_PUBLISHED_IDENTITY")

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
            bind(a, o); self.held(a, o, "HOLD_SITE_IDENTITY")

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

    # Eleven reproduced false positives from the R1 independent review. Use valid R2
    # shapes and matching receipts; for replay variants deliberately keep the issued grant.
    def test_r2_plaintext_digest_cannot_be_delivered_as_ciphertext(self):
        a, o = sample("qa")
        o["ciphertext_digest"] = SIGNED
        a["private_delivery"]["ciphertext_digest"] = SIGNED
        o["private_delivery"]["ciphertext_digest"] = SIGNED
        bind(a, o)
        self.held(a, o, "HOLD_QA_DELIVERY")
        # A distinct hash alone is insufficient: wrong normalized encryption status.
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
        # Equal timestamp boundary is valid; one second past remains invalid.
        a, o = sample("new"); a["collected_at"] = NOW; a["grant_issued_at"] = NOW
        a["rc"]["completed_at"] = NOW; o["rc"]["completed_at"] = NOW; bind(a, o)
        self.assertEqual(compare(a, o, NOW).observation, "MATCH_NEW")

    def test_r2_full_rc_receipt_is_part_of_immutable_grant(self):
        for delta in ({"run_id": 18, "attempt": 2}, {"build_manifest": CONFIG}, {"build_config": MANIFEST},
                      {"completed_at": NOW-49}):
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
        self.held(a, o, "HOLD_GRANT")
        a, o = sample("new")
        a["version_code"] = CODE+1; o["version_code"] = CODE+1
        self.held(a, o, "HOLD_GRANT")
        a, o = sample("qa"); a["grant_expires_at"] += 30
        self.held(a, o, "HOLD_GRANT")
        a, o = sample("qa"); a["private_delivery"]["recipient_status"] = "unverified"
        o["private_delivery"]["recipient_status"] = "unverified"; bind(a, o)
        self.held(a, o, "HOLD_QA_DELIVERY")


    def test_r3_qa_unsigned_signed_and_ciphertext_roles_distinct(self):
        for signed, cipher in ((UNSIGNED, CIPHER), (SIGNED, UNSIGNED)):
            with self.subTest(signed=signed, cipher=cipher):
                a, o = sample("qa")
                o.update(signed_digest=signed, ciphertext_digest=cipher)
                a["qa_artifact"] = (SHA, UNSIGNED, signed)
                a["private_delivery"].update(signed_digest=signed, ciphertext_digest=cipher)
                o["private_delivery"].update(signed_digest=signed, ciphertext_digest=cipher)
                bind(a, o)
                self.held(a, o, "HOLD_ARTIFACT_ROLES")

    def test_r3_new_unsigned_signed_and_update_roles_distinct(self):
        for signed, update in ((UNSIGNED, UPDATES), (SIGNED, SIGNED), (SIGNED, UNSIGNED)):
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
                (SIGNED, UNSIGNED, SIGNED, UPDATES), (SIGNED, UPDATES, SIGNED, UNSIGNED)):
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
            for apk, update in ((UNSIGNED, UPDATES), (SIGNED, SIGNED), (SIGNED, UNSIGNED)):
                with self.subTest(mode=mode, apk=apk, update=update):
                    a, o = sample(mode)
                    a["published"].update(apk=apk, update_json=update)
                    o["published"].update(apk=apk, update_json=update)
                    bind(a, o)
                    self.held(a, o, "HOLD_ARTIFACT_ROLES")

    def test_r3_legitimate_repair_can_reupload_identical_role_bytes(self):
        # Same signed APK and same metadata are valid; different replacements in their
        # own roles may also be approved. Cross-role equality remains forbidden.
        for signed, update in ((SIGNED, UPDATES), (SIGNED, CIPHER), (CONFIG, UPDATES), (CONFIG, CIPHER)):
            with self.subTest(signed=signed, update=update):
                a, o = sample("repair")
                o.update(signed_digest=signed, update_digest=update)
                a["repair_artifact"] = (61, SIGNED, UPDATES, UNSIGNED, signed, update)
                bind(a, o)
                result = compare(a, o, NOW)
                self.assertEqual(result.observation, "MATCH_REPAIR")
                self.assertFalse(result.authorizes_any_action)
