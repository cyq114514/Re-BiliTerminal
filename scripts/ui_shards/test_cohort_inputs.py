"""Local-only frozen-build/independent-consumer protocol examples. No remote CI."""
import copy
import hashlib
import io
import json
import stat
import warnings
import zipfile
from pathlib import Path
import sys
import unittest
from uuid import UUID

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from ui_shards import cohort_inputs as c
# Reuse real-format, synthetic Phase 4 fixtures rather than inventing another zip format.
import test_server_collect as f


def sha(b):
    return hashlib.sha256(b).hexdigest()


def fixture():
    routes = f.default_routes()
    api = f"/repos/{c.REPO}/actions"
    job, aid = 7001, 808
    run = next(val["workflow_runs"][0] for val in routes.values()
               if isinstance(val, dict) and "workflow_runs" in val)
    routes[f"{api}/runs/{f.RUN_ID}/attempts/1"] = run
    raw = f.debug_pair_zip()
    f.add_artifact_routes(routes, c.ARTIFACT, aid, raw)
    routes[f"{api}/artifacts/{aid}"] = routes[f"{api}/runs/{f.RUN_ID}/artifacts?per_page=100"]["artifacts"][0]
    step = "上传 Debug 包与 UI 测试 APK"
    f.add_upload_step(routes, 0, step, f.CREATED, f.COMPLETED)
    row = routes[f"{api}/runs/{f.RUN_ID}/attempts/1/jobs?per_page=100"]["jobs"][0]
    row["name"] = "编译自检（Debug）"
    routes[f"{api}/jobs/{job}"] = row
    f.attach_job_log(routes, job, upload_step=step, artifact_name=c.ARTIFACT, artifact_id=aid, raw=raw)
    pin = dict(run=f.RUN_ID, attempt=1, job=job, workflow=f.WF_ID, repository_id=f.REPO_ID,
               head_repository_id=f.REPO_ID, artifact_id=aid, sha=f.MERGE, tree=f.TREE,
               head_sha=f.HEAD, base_sha=f.BASE, recipe_sha256="5"*64, archive_sha256=sha(raw),
               app_sha256=sha(b"app-debug-bytes"), test_sha256=sha(b"androidTest-bytes"))
    return routes, pin


class ArchiveProbe(unittest.TestCase):
    def run_probe(self, routes, pin):
        client = c.sc.ReadOnlyGitHubClient(transport=f.FakeTransport(routes))
        return c.observe_archive(pin, client, now=f.NOW), client

    def test_fake_transport_valid_archive_is_not_execution_attestation(self):
        routes, pin = fixture()
        res, client = self.run_probe(routes, pin)
        self.assertEqual(res, dict(archive_bytes_matched=True, authority_verified=False, real_android_verified=False))
        self.assertEqual([x["method"] for x in client.calls], ["GET"] * 6)

    def test_expiry_drift_and_foreign_producer(self):
        for field, new, reason in (("expired", True, "expired"), ("expires_at", f.NOW, "expired"),
                                   ("id", True, "artifact-mismatch"), ("digest", "sha256:"+"0"*64, "artifact-mismatch")):
            routes, pin = fixture()
            routes[f"/repos/{c.REPO}/actions/artifacts/{pin['artifact_id']}"][field] = new
            with self.subTest(field=field), self.assertRaisesRegex(c.Invalid, reason):
                self.run_probe(routes, pin)
        for key, new in (("run", 52), ("attempt", 2), ("job", 199), ("workflow", 175),
                         ("repository_id", True), ("head_repository_id", 23), ("tree","a"*40),
                         ("sha","b"*40), ("head_sha","c"*40), ("base_sha","e"*40), ("app_sha256","a"*64),
                         ("test_sha256","a"*64), ("artifact_id", 51)):
            routes, pin = fixture()
            pin[key] = new
            with self.subTest(key=key), self.assertRaises(ValueError):
                self.run_probe(routes, pin)

    def test_bytes_and_upload_step_must_match(self):
        for which in ("bytes", "log", "step"):
            routes, pin = fixture()
            if which == "bytes":
                routes[f"/repos/{c.REPO}/actions/artifacts/{pin['artifact_id']}/zip"] = (200, b"unrelated")
            elif which == "log":
                f.attach_job_log(routes, pin["job"])
            else:
                routes[f"/repos/{c.REPO}/actions/jobs/{pin['job']}"]["steps"][0]["conclusion"] = "failure"
            with self.subTest(which=which), self.assertRaises(ValueError):
                self.run_probe(routes, pin)


    def test_pin_and_service_lineage_cannot_be_only_shape_matches(self):
        for field in ("sha", "tree", "recipe_sha256", "archive_sha256", "app_sha256", "test_sha256"):
            _, pin = fixture()
            pin[field] = "0" * len(pin[field])
            with self.subTest(field=field), self.assertRaises(c.Invalid):
                c.check_pin(pin)
        for field, new in (("attempt", 3), ("attempt", True), ("head_repository_id", 55)):
            _, pin = fixture()
            pin[field] = new
            with self.subTest(field=field), self.assertRaises(c.Invalid):
                c.check_pin(pin)
        routes, pin = fixture()
        pin["archive_sha256"] = pin["app_sha256"]
        with self.assertRaisesRegex(c.Invalid, "invalid-frozen-digest"):
            c.check_pin(pin)
        for field, val in (("created_at", "2027-01-01T11:41:00Z"), ("name", "different CI"),
                           ("head_branch", None)):
            routes, pin = fixture()
            run = routes[f"/repos/{c.REPO}/actions/runs/{pin['run']}/attempts/1"]
            run[field] = val
            if field == "head_branch":
                # Even mutually matching absent head refs are not valid.
                routes[f"/repos/{c.REPO}/actions/artifacts/{pin['artifact_id']}"]["workflow_run"]["head_branch"] = val
            with self.subTest(field=field), self.assertRaises(c.Invalid):
                self.run_probe(routes, pin)

    def test_byte_matched_zip_still_requires_strict_members_and_subject(self):
        def repin(raw):
            routes, pin = fixture()
            pin["archive_sha256"] = sha(raw)
            f.add_artifact_routes(routes, c.ARTIFACT, pin["artifact_id"], raw)
            api = f"/repos/{c.REPO}/actions"
            routes[f"{api}/artifacts/{pin['artifact_id']}"] = routes[f"{api}/runs/{pin['run']}/artifacts?per_page=100"]["artifacts"][0]
            f.attach_job_log(routes, pin["job"], upload_step="上传 Debug 包与 UI 测试 APK",
                             artifact_name=c.ARTIFACT, artifact_id=pin["artifact_id"], raw=raw)
            return routes, pin
        original = f.debug_pair_zip()
        for mode in ("traversal", "symlink", "duplicate", "extra-member", "duplicate-json", "wrong-subject",
                     "truncated"):
            raw = original[:20] if mode == "truncated" else None
            if raw is None:
                with zipfile.ZipFile(io.BytesIO(original)) as z:
                    entries = {name: z.read(name) for name in z.namelist()}
                if mode == "duplicate-json":
                    entries["ci-debug-subject.json"] = b'{"schema":1,' + entries["ci-debug-subject.json"][1:]
                if mode == "wrong-subject":
                    entries["ci-debug-subject.json"] = entries["ci-debug-subject.json"].replace(
                        json.dumps(f.MERGE).encode(), json.dumps("a" * 40).encode())
                stream = io.BytesIO()
                with zipfile.ZipFile(stream, "w") as out:
                    for name, data in entries.items():
                        if mode == "symlink" and name == "debug/app-debug.apk":
                            info = zipfile.ZipInfo(name)
                            info.create_system = 3
                            info.external_attr = (stat.S_IFLNK | 0o777) << 16
                            out.writestr(info, data)
                        else:
                            out.writestr(name, data)
                    if mode == "traversal":
                        out.writestr("../outside", b"forbidden")
                    elif mode == "extra-member":
                        out.writestr("extra.json", b"unlisted")
                    elif mode == "duplicate":
                        with warnings.catch_warnings():
                            warnings.simplefilter("ignore", UserWarning)
                            out.writestr("debug/app-debug.apk", entries["debug/app-debug.apk"])
                raw = stream.getvalue()
            routes, pin = repin(raw)
            with self.subTest(mode=mode), self.assertRaises(ValueError):
                self.run_probe(routes, pin)

    def test_contradictory_recipe_claim_is_not_authority(self):
        # A structurally perfect fabricated transport/subject cannot prove recipe.
        routes, pin = fixture()
        pin["recipe_sha256"] = "e" * 64
        result, _ = self.run_probe(routes, pin)
        self.assertTrue(result["archive_bytes_matched"])
        self.assertIs(result["authority_verified"], False)
        self.assertIs(result["real_android_verified"], False)


class ConsumerLedger(unittest.TestCase):
    def setUp(self):
        _, self.pin = fixture()
        self.runs = list(range(12000,12010))
        self.kw = dict(consumer_workflow_id=83, policy_sha256="1"*64, now=f.NOW)
        self.rows = []
        for run in self.runs:
            for lane in (c.MONOLITHIC_LANE_ID, *c.TOPOLOGIES["3shard"]):
                n = 1 + len(self.rows)
                self.rows.append(dict(run=run, attempt=1, job=40000+n, evidence_id=48000+n, lane=lane,
                                      build=dict(self.pin), boot_id=str(UUID(int=n)), history=["PASS"],
                                      raw_sha256=sha(f"raw:{n}".encode()), expires_at="2027-01-02T12:00:00Z",
                                      runner_session_sha256=sha(f"session:{n}".encode()),
                                      workflow=83, policy_sha256="1"*64, device_id=c.DEVICE_ID,
                                      profile=c.PROFILE, api=c.API, abi=c.ABI))

    def review(self, rows):
        return c.inspect_ledger(self.pin, self.runs, "3shard", rows, **self.kw)

    def test_ten_consumers_share_one_exact_original_no_acceptance(self):
        res = self.review(list(reversed(self.rows)))
        self.assertEqual((res["inventory_consistent"], res["first_pass_rows"], res["expected_lane_count"]),
                         (True, 40, 40))
        self.assertFalse(res["real_android_verified"])
        self.assertFalse(res["trusted_witness_verified"])
        self.assertFalse(res["ready_for_maintainer_review"])
        self.assertFalse(res["merge_authorized"])
        self.assertEqual(res["real_rounds_verified"], 0)

    def test_reupload_substitution_and_subject_drift(self):
        for key in self.pin:
            rows = copy.deepcopy(self.rows)
            val = self.pin[key]
            rows[-1]["build"][key] = val+1 if type(val) is int else ("c" if val[0] != "c" else "d") * len(val)
            with self.subTest(key=key):
                expected = ("invalid-same-repository-pin" if key in {"repository_id", "head_repository_id"}
                            else "different-frozen-build")
                self.assertIn(expected, self.review(rows)["issues"])

    def test_duplicate_lane_device_and_expiry(self):
        for key, val, issue in (("job", self.rows[0]["job"], "replayed-job-or-evidence"),
                                ("evidence_id", self.rows[0]["evidence_id"], "replayed-job-or-evidence"),
                                ("raw_sha256", self.rows[0]["raw_sha256"], "reused-lane-archive-bytes"),
                                ("boot_id", self.rows[0]["boot_id"], "guest-identity"),
                                ("runner_session_sha256", self.rows[0]["runner_session_sha256"], "runner-session-replayed"),
                                ("attempt", 2, "attempt-not-first"), ("workflow", 84, "consumer-policy-mismatch"),
                                ("api", 26, "round-device-mismatch"), ("abi", "arm64-v8a", "round-device-mismatch"),
                                ("expires_at", f.NOW, "expired-or-missing-evidence")):
            rows = copy.deepcopy(self.rows)
            rows[-1][key] = val
            with self.subTest(key=key):
                self.assertIn(issue, self.review(rows)["issues"])
        res = self.review(self.rows[:-1] + [self.rows[0]])
        self.assertEqual(set(res["issues"]), {"incomplete-lanes","duplicate-slot"})

    def test_first_red_and_fewer_than_ten(self):
        for first in ("INFRA_FAIL","PRODUCT_FAIL","CANCELLED","TIMEOUT","FLAKY","FIXTURE_FAIL","NOT_RUN","UNKNOWN"):
            self.rows[0]["history"] = [first, "PASS"]
            res = self.review(self.rows)
            self.assertEqual(res["reported_first_nonpass"], [{"run": self.runs[0], "lane": c.MONOLITHIC_LANE_ID, "first": first}])
            self.assertIn("not-uninterrupted-first-pass", res["issues"])
            self.assertEqual(res["first_pass_rows"], 39)
        self.assertIn("incomplete-lanes", self.review(self.rows[:-4])["issues"])
        self.runs.pop()
        with self.assertRaisesRegex(c.Invalid, "invalid-round-reservation"):
            self.review(self.rows)


    def test_exact_device_profile_zeros_and_raw_apk_role_collision(self):
        for key, val, issue in (
                ("device_id", "wearos_small_round", "round-device-mismatch"),
                ("profile", "round-watch", "round-device-mismatch"),
                ("runner_session_sha256", "0"*64, "runner-session-replayed"),
                ("raw_sha256", "0"*64, "expired-or-missing-evidence"),
                ("raw_sha256", self.pin["app_sha256"], "reused-lane-archive-bytes"),
                ("raw_sha256", self.pin["test_sha256"], "reused-lane-archive-bytes")):
            rows = copy.deepcopy(self.rows)
            rows[-1][key] = val
            with self.subTest(key=key, val=val):
                out = self.review(rows)
                self.assertIn(issue, out["issues"])
                self.assertIs(out["inventory_consistent"], False)
                self.assertEqual(out["real_rounds_verified"], 0)
                self.assertIs(out["merge_authorized"], False)
        self.kw["policy_sha256"] = "0" * 64
        with self.assertRaisesRegex(c.Invalid, "invalid-consumer-policy"):
            self.review(self.rows)
