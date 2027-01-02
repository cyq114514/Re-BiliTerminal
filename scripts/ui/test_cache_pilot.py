"""Offline pilot routing / evidence tests. None of these execute a device."""
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from unittest import mock

import cache_pilot as pilot


class CachePilotTests(unittest.TestCase):
    def test_routes_cache_and_shared_dependencies_not_every_unknown(self):
        for path in ("service/DownloadService.java", "helper/sql/DownloadSqlHelper.java", "util/Mp4Resume.java",
                     "source/play/HlsDownloader.java", "activity/video/local/LocalCachePlayback.java",
                     "api/PlayerApi.java", "model/DownloadSection.java"):
            self.assertEqual("SELECTED", pilot.select([pilot.APP + path]))
        for path in (".github/workflows/ci.yml", "scripts/ui/cache-verdict.py", "scripts/ci-isolate-emulator.sh", "scripts/ci_emulator/preflight.py",
                     "app/build.gradle", "app/src/main/AndroidManifest.xml", pilot.TEST + "service/DownloadCacheAcceptance.java",
                     pilot.TEST + "service/CacheRangeEvidence.java"):
            self.assertEqual("SELECTED", pilot.select([path]))
        for path in ("AGENTS.md", "docs/说明.md", "some/new/unknown", pilot.APP + "activity/search/SearchActivity.java",
                     pilot.TEST + "service/CacheRangeEvidenceNotes.java"):
            self.assertEqual("NOT_SELECTED", pilot.select([path]))

    def test_candidate_rename_release_and_stale_identity(self):
        # The old path alone matches; the new path includes Unicode and a newline.
        with tempfile.TemporaryDirectory() as tmp:
            def git(*args):
                return subprocess.check_output(["git", "-c", "user.name=Fixture", "-c",
                                                "user.email=fixture@invalid.test", *args], cwd=tmp,
                                               stderr=subprocess.DEVNULL, text=True).strip()
            git("init", "-q"); old = Path(tmp) / (pilot.APP + "service/DownloadService.java")
            old.parent.mkdir(parents=True); old.write_text("fixture", encoding="utf-8")
            git("add", "."); git("commit", "-qm", "base"); base = git("rev-parse", "HEAD")
            git("switch", "-qc", "feature")
            new = Path(tmp) / "未分类\nname"; old.rename(new)
            git("add", "-A"); git("commit", "-qm", "move"); head = git("rev-parse", "HEAD")
            git("switch", "--detach", base); git("merge", "--no-ff", "-m", "candidate", head)
            merge = git("rev-parse", "HEAD")
            env = dict(GITHUB_EVENT_NAME="pull_request", BASE_SHA=base, HEAD_SHA=head, GITHUB_SHA=merge)
            previous = Path.cwd()
            try:
                os.chdir(tmp)
                self.assertEqual("SELECTED", pilot.route(env))
                self.assertEqual(("SELECTED", base, "EXACT_EVENT"), pilot.verify_selection(dict(env,
                    DECISION="SELECTED", PLANNED_ACTUAL_BASE_SHA=base, PLANNED_IDENTITY="EXACT_EVENT")))
                self.assertEqual("UNVERIFIABLE", pilot.route(dict(env, BASE_SHA=head)))
                self.assertEqual("UNVERIFIABLE", pilot.route(dict(env, GITHUB_SHA="bad")))
                for event in ("push", "schedule", "workflow_dispatch", "pull_request_target"):
                    self.assertEqual("NOT_APPLICABLE", pilot.route(dict(env, GITHUB_EVENT_NAME=event)))
            finally:
                os.chdir(previous)

    def test_verified_stale_main_base_is_additive_and_consumer_revalidates(self):
        # Real synthetic git objects, including a topic based on the earlier main.
        # Only the remote fetch/first-parent evidence is substituted in host tests.
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            def git(*args):
                return subprocess.check_output(["git", "-c", "user.name=Fixture", "-c",
                                                "user.email=fixture@invalid.test", *args], cwd=root,
                                               stderr=subprocess.DEVNULL, text=True).strip()
            git("init", "-q", "-b", "main")
            (root / "README.md").write_text("base\n")
            git("add", "."); git("commit", "-qm", "base"); old = git("rev-parse", "HEAD")
            git("switch", "-qc", "topic")
            (root / "README.md").write_text("doc change\n")
            git("commit", "-qam", "head"); head = git("rev-parse", "HEAD")
            git("switch", "main")
            (root / "main-only").write_text("advance main\n")
            git("add", "."); git("commit", "-qm", "new main"); actual = git("rev-parse", "HEAD")
            git("merge", "--no-ff", "-m", "synthetic", head); merge = git("rev-parse", "HEAD")
            git("remote", "add", "origin", "https://github.com/fixture/repo")
            env = dict(GITHUB_EVENT_NAME="pull_request", BASE_SHA=old, HEAD_SHA=head, GITHUB_SHA=merge,
                       GITHUB_REF="refs/pull/42/merge", GITHUB_SERVER_URL="https://github.com",
                       GITHUB_REPOSITORY="fixture/repo")
            previous = Path.cwd()
            try:
                os.chdir(root)
                exact = dict(env, BASE_SHA=actual)
                with mock.patch.object(pilot, "main_history", side_effect=AssertionError("exact route fetched main")):
                    self.assertEqual(("NOT_SELECTED", actual, "EXACT_EVENT"), pilot.selection(exact))
                planned = dict(env, DECISION="SELECTED", PLANNED_ACTUAL_BASE_SHA=actual,
                               PLANNED_IDENTITY="VERIFIED_STALE_BASE")
                with mock.patch.object(pilot, "main_history", return_value=[actual, old]) as history:
                    self.assertEqual(("SELECTED", actual, "VERIFIED_STALE_BASE"), pilot.selection(env))
                    self.assertEqual(("SELECTED", actual, "VERIFIED_STALE_BASE"), pilot.verify_selection(planned))
                    self.assertEqual(2, history.call_count)
                    for bad in (dict(planned, PLANNED_ACTUAL_BASE_SHA=old), dict(planned, DECISION="NOT_SELECTED"),
                                dict(planned, PLANNED_IDENTITY="EXACT_EVENT")):
                        with self.assertRaises(ValueError):
                            pilot.verify_selection(bad)
                # Unproven/suspicious drift, reversed history, missing older base, failed fetch.
                for chain in ([], [actual], [old], [old, actual], [actual, old, actual]):
                    with mock.patch.object(pilot, "main_history", return_value=chain):
                        self.assertEqual("UNVERIFIABLE", pilot.route(env))
                with mock.patch.object(pilot, "main_history", side_effect=subprocess.TimeoutExpired("git", 20)):
                    self.assertEqual("UNVERIFIABLE", pilot.route(env))
                    with self.assertRaises(ValueError):
                        pilot.verify_selection(planned)
                with mock.patch.object(pilot, "main_history", return_value=[actual, old]):
                    for bad in (dict(env, BASE_SHA="b" * 40), dict(env, BASE_SHA=head),
                                dict(env, GITHUB_SHA=actual), dict(env, HEAD_SHA=actual),
                                dict(env, GITHUB_REF="refs/heads/main"), dict(env, GITHUB_REPOSITORY="other/repo")):
                        self.assertEqual("UNVERIFIABLE", pilot.route(bad))
                    git("remote", "set-url", "origin", "https://example.invalid/fixture/repo")
                    self.assertEqual("UNVERIFIABLE", pilot.route(env))
                    git("remote", "set-url", "origin", "https://github.com/fixture/repo")
                    # Actual ordered second parent must equal the event head, not merely contain it.
                    tree = git("rev-parse", "HEAD^{tree}")
                    reversed_merge = git("commit-tree", tree, "-p", head, "-p", actual, "-m", "bad order")
                    git("checkout", "--detach", reversed_merge)
                    self.assertEqual("UNVERIFIABLE", pilot.route(dict(env, GITHUB_SHA=reversed_merge)))
                    git("checkout", "--detach", merge)
                # Exact GitHub checkout depth 2 contains both direct parents
                # but not necessarily the earlier event base. It still needs
                # bounded first-parent proof; failing to fetch must stay red.
                with tempfile.TemporaryDirectory() as shallow:
                    subprocess.check_call(["git", "clone", "-q", "--depth=2", "--branch=main",
                                           root.as_uri(), shallow], stderr=subprocess.DEVNULL)
                    subprocess.check_call(["git", "remote", "set-url", "origin", "https://github.com/fixture/repo"],
                                          cwd=shallow, stderr=subprocess.DEVNULL)
                    os.chdir(shallow)
                    try:
                        self.assertEqual(actual, pilot.ordered_base(env))
                        missing = subprocess.run(["git", "cat-file", "-e", old + "^{commit}"],
                                                 stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
                        self.assertNotEqual(0, missing.returncode)
                        with mock.patch.object(pilot, "main_history", return_value=[actual, old]):
                            self.assertEqual(("SELECTED", actual, "VERIFIED_STALE_BASE"), pilot.verify_selection(planned))
                        with mock.patch.object(pilot, "main_history", return_value=[]):
                            self.assertEqual("UNVERIFIABLE", pilot.route(env))
                    finally:
                        os.chdir(root)
                receipt = dict(env, SELECTION_OUTCOME="success", SELECTION_ACTUAL_BASE_SHA=actual,
                               SELECTION_IDENTITY="VERIFIED_STALE_BASE")
                measured = pilot.verified_selection_subject(receipt)
                self.assertEqual(actual, measured["actual_base_sha"])
                self.assertEqual(old, measured["event_base_sha"])
                self.assertEqual(merge, measured["merge_sha"])
                self.assertFalse(measured["merge_authorized"])
                for bad in (dict(receipt, SELECTION_OUTCOME="failure"), dict(receipt, SELECTION_ACTUAL_BASE_SHA=old),
                            dict(receipt, GITHUB_EVENT_NAME="push"),
                            dict(receipt, SELECTION_IDENTITY="EXACT_EVENT"), dict(receipt, GITHUB_SHA=actual)):
                    with self.assertRaises(ValueError):
                        pilot.verified_selection_subject(bad)
            finally:
                os.chdir(previous)

    def test_provenance_changes_with_bytes_and_attempt(self):
        sha = subprocess.check_output(["git","rev-parse","HEAD"], text=True).strip()
        env = dict(GITHUB_SHA=sha, GITHUB_RUN_ID="101", GITHUB_RUN_ATTEMPT="1")
        with tempfile.TemporaryDirectory() as tmp:
            paths = [Path(tmp) / name for name in ("debug/app-debug.apk", "androidTest/debug/app-debug-androidTest.apk")]
            for apk in paths:
                apk.parent.mkdir(parents=True); apk.write_bytes(b"fake apk bytes")
            original = pilot.build_subject(env, tmp)
            self.assertEqual(sha, original["sha"])
            self.assertNotEqual(original, pilot.build_subject(dict(env, GITHUB_RUN_ATTEMPT="2"), tmp))
            paths[0].write_bytes(b"altered")
            self.assertNotEqual(original["sha256"], pilot.build_subject(env, tmp)["sha256"])
            with self.assertRaises(ValueError):
                pilot.build_subject(dict(env, GITHUB_SHA="0" * 40), tmp)

    def test_real_protocol_parser_output_is_accepted_only_for_candidate_witnesses(self):
        # Synthetic protocol tests the wiring, not a replacement for an emulator run.
        from test_cache_verdict import instrument
        parser = Path(__file__).with_name("cache-verdict.py")
        raw = instrument(26, "candidate")
        def parse(text, suite):
            return subprocess.run([sys.executable, "-B", str(parser), "26", suite],
                                  input=text, capture_output=True, text=True)
        success = parse(raw, "candidate")
        self.assertEqual(0, success.returncode)
        self.assertEqual((pilot.EXPECTED, list(pilot.NORMAL_RESUME)), pilot.verified(json.loads(success.stdout)))
        missing = raw.replace("INSTRUMENTATION_STATUS: cacheResume=long-default\nINSTRUMENTATION_STATUS_CODE: 2\n", "")
        self.assertNotEqual(0, parse(missing, "candidate").returncode)
        baseline = parse(instrument(26, "baseline"), "baseline")
        self.assertEqual(0, baseline.returncode)
        with self.assertRaises(ValueError):
            pilot.verified(json.loads(baseline.stdout))

    @mock.patch.object(pilot, "verified_selection_subject", return_value={"identity": "EXACT_EVENT"})
    def test_terminal_positive_and_fail_closed_output(self, _selection):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            env = {key:"2" * 40 for key in ("BASE_SHA","HEAD_SHA","GITHUB_SHA")}
            env.update(GITHUB_RUN_ID="101", GITHUB_RUN_ATTEMPT="1",
                       PILOT_TRACE=str(root/"trace"), PILOT_VERDICT=str(root/"verdict"),
                       GITHUB_STEP_SUMMARY=str(root/"summary"), EMULATOR_OUTCOME="success")
            env.update(GITHUB_SHA=subprocess.check_output(["git","rev-parse","HEAD"], text=True).strip(),
                       PROVENANCE_OUTCOME="success", PILOT_APK_DIR=tmp)
            for name in ("debug/app-debug.apk","androidTest/debug/app-debug-androidTest.apk"):
                path = root / name
                path.parent.mkdir(parents=True); path.write_bytes(b"fixture")
            measured = pilot.build_subject(env, root)
            receipt = root / "ci-debug-subject.json"
            receipt.write_text(json.dumps(measured))
            positive = dict(sdk=26, suite="candidate", executed_methods=1, scenarios=pilot.EXPECTED.copy(),
                            verified_normal_resume=list(reversed(pilot.NORMAL_RESUME)))
            trace = ["device-suite candidate:26","case offline-long PIXELS_CLOCK","resume long-default","INSTRUMENTATION_CODE: -1"]
            (root/"trace").write_text("UNFILTERED_DATA\n"+json.dumps({"cache_protocol":trace+["UNFILTERED_DATA", "resume long-wrong206", "resume UNFILTERED_DATA"]})+"\n")
            def evidence(rc):
                self.assertEqual(rc, pilot.report(env, root))
                artifact = (root/"evidence.json").read_text(encoding="utf-8")
                self.assertNotIn("UNFILTERED_DATA", artifact)
                return json.loads(artifact)
            (root/"verdict").write_text(json.dumps(positive))
            got=evidence(0)
            self.assertEqual(measured, got["verified_build"])
            self.assertEqual(trace, got["protocol_events"])
            self.assertEqual(list(pilot.NORMAL_RESUME),got["verified_normal_resume"])
            self.assertEqual([pilot.METHOD], got["executed_methods"])
            self.assertEqual("PREFIX_ONLY",got["scenarios"]["long-270MiB"])
            with mock.patch.object(pilot, "verified_selection_subject", side_effect=ValueError("unverified subject")):
                refused = evidence(1)
                self.assertNotIn("verified_selection", refused)
                self.assertNotIn("verified_build", refused)
                self.assertIsNone(refused["executed_methods"])
            for invalid in ({k:v for k,v in positive.items() if k!="verified_normal_resume"},
                            dict(positive, verified_normal_resume=["long-default","short-default"]),
                            dict(positive, verified_normal_resume=["long-default","short-default","short-default"]),
                            dict(positive, verified_normal_resume=["long-default","long-wrong206","short-default"]),
                            dict(positive, verified_normal_resume=["long-default",{},"short-default"]),
                            dict(positive, sdk=19), dict(positive, suite="baseline"),
                            dict(positive, executed_methods=True), dict(positive, scenarios={}),
                            dict(positive, scenarios=dict(pilot.EXPECTED, **{"long-270MiB":"COMPLETE_HASH"}))):
                (root/"verdict").write_text(json.dumps(invalid))
                rejected = evidence(1)
                self.assertIsNone(rejected["executed_methods"])
                self.assertNotIn("verified_normal_resume", rejected)
                self.assertFalse(any(evt.startswith("resume ") for evt in rejected["protocol_events"]))
            (root/"verdict").write_text(json.dumps(positive))
            for outcome in ("failure","cancelled","skipped"):
                env["EMULATOR_OUTCOME"]=outcome
                self.assertNotEqual("PASS",evidence(1)["status"])

    @mock.patch.object(pilot, "verified_selection_subject", return_value={"identity": "EXACT_EVENT"})
    def test_no_prevalidation_receipt_fields_reach_any_pilot_artifact(self, _selection):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            sha = subprocess.check_output(["git","rev-parse","HEAD"], text=True).strip()
            env = dict(BASE_SHA=sha, HEAD_SHA=sha, GITHUB_SHA=sha, GITHUB_RUN_ID="17", GITHUB_RUN_ATTEMPT="2",
                       PILOT_APK_DIR=tmp, PILOT_TRACE=str(root / "no-trace"), PILOT_VERDICT=str(root / "verdict"),
                       GITHUB_STEP_SUMMARY=str(root / "summary"), EMULATOR_OUTCOME="success",
                       PROVENANCE_OUTCOME="success")
            for name in ("debug/app-debug.apk", "androidTest/debug/app-debug-androidTest.apk"):
                p=root/name; p.parent.mkdir(parents=True); p.write_bytes(b"fixture")
            good = pilot.build_subject(env, tmp)
            (root/"verdict").write_text(json.dumps(dict(sdk=26,suite="candidate",executed_methods=1,scenarios=pilot.EXPECTED,
                                                       verified_normal_resume=list(pilot.NORMAL_RESUME))))
            receipt = root/"ci-debug-subject.json"
            for raw in (json.dumps(dict(good, extra_field="FORBIDDEN_MARKER")), "not-json FORBIDDEN_MARKER",
                        '{"tree":"FORBIDDEN_MARKER",'+json.dumps(good)[1:], json.dumps(dict(good, schema=True))):
                receipt.write_text(raw)
                out = root/"report"
                self.assertEqual(1, pilot.report(env, out))
                evidence = (out/"evidence.json").read_text()
                self.assertNotIn("FORBIDDEN_MARKER",evidence)
                self.assertNotIn("verified_build",json.loads(evidence))
                self.assertNotIn("FORBIDDEN_MARKER",(root/"summary").read_text())
                self.assertEqual(["evidence.json"], sorted(p.name for p in out.iterdir()))
            receipt.write_text(json.dumps(good))
            env["PROVENANCE_OUTCOME"]="failure"
            self.assertEqual(1, pilot.report(env, root/"report"))
            self.assertNotIn("verified_build",json.loads((root/"report/evidence.json").read_text()))

    @mock.patch.object(pilot, "verified_selection_subject", return_value={"identity": "EXACT_EVENT"})
    def test_preflight_cache_report_uses_only_exact_redacted_run_receipt(self, _selection):
        with tempfile.TemporaryDirectory() as tmp:
            root=Path(tmp);sha=subprocess.check_output(["git","rev-parse","HEAD"],text=True).strip()
            preflight=root/"preflight";preflight.mkdir()
            env=dict(BASE_SHA=sha,HEAD_SHA=sha,GITHUB_SHA=sha,GITHUB_RUN_ID="17",GITHUB_RUN_ATTEMPT="2",
                     PILOT_APK_DIR=tmp,PILOT_TRACE=str(root/"trace"),PILOT_VERDICT=str(root/"verdict"),
                     PILOT_PREFLIGHT_DIR=str(preflight),GITHUB_STEP_SUMMARY=str(root/"summary"),
                     EMULATOR_OUTCOME="failure",PROVENANCE_OUTCOME="success")
            for name in ("debug/app-debug.apk","androidTest/debug/app-debug-androidTest.apk"):
                p=root/name;p.parent.mkdir(parents=True);p.write_bytes(b"fixture")
            (root/"ci-debug-subject.json").write_text(json.dumps(pilot.build_subject(env,tmp)))
            current={"schema":1,"preflight_only":True,"preflight":"FAILURE","device_checks":"NOT_RUN",
                     "merge_authorized":False,"preflight_attempt":"1","sha":sha,"run":"17","run_attempt":"2",
                     "serial":"emulator-5554","expected_api":"26","expected_abi":"x86","phase":"abi",
                     "category":"DEVICE_IDENTITY","observed_api":"26","observed_abi":None,
                     "retries":[],"rc":None}
            receipt=preflight/"emulator-preflight-emulator-5554-attempt1.json"
            def report(data):
                receipt.write_text(json.dumps(data))
                out=root/"report"
                self.assertEqual(1,pilot.report(env,out))
                raw=(out/"evidence.json").read_text()
                self.assertNotIn("FORBIDDEN_MARKER",raw)
                self.assertEqual(["evidence.json"],sorted(p.name for p in out.iterdir()))
                return json.loads(raw)
            good=report(current)
            self.assertEqual(good["preflight_failure"],{"classification":"DEVICE_IDENTITY","phase":"abi",
                             "device_checks":"NOT_RUN","automatic_test_retry":False})
            self.assertIsNone(good["executed_methods"])
            for bad in (dict(current,untrusted="FORBIDDEN_MARKER"),dict(current,observed_abi="x86"),
                        dict(current,run="16"),dict(current,run_attempt="1"),
                        dict(current,serial="emulator-5556"),dict(current,phase="bogus"),
                        dict(current,preflight_attempt="2"),dict(current,expected_abi="arm64-v8a")):
                self.assertNotIn("preflight_failure",report(bad))
            (root/"verdict").write_text('{"nonempty":"device evidence"}')
            self.assertNotIn("preflight_failure",report(current))
            (root/"verdict").write_text("")
            (root/"trace").write_text(json.dumps({"cache_protocol":["device-suite candidate:26"]})+"\n")
            self.assertNotIn("preflight_failure",report(current))

    def test_upload_points_only_at_new_report_output(self):
        y = (Path(__file__).resolve().parents[2] / ".github/workflows/ci.yml").read_text()
        block = y.split("  cache-pilot:\n", 1)[1].split("\n  release:", 1)[0]
        upload = block.split("- name: Upload bounded cache evidence", 1)[1]
        self.assertIn("path: ${{ steps.report.outputs.artifact }}", upload)
        self.assertIn("mktemp -d", block)
        self.assertIn("fetch-depth: 2", block)
        self.assertIn("python3 -B scripts/ui/cache_pilot.py verify-selection", block)
        self.assertIn("SELECTION_OUTCOME: ${{ steps.verify-selection.outcome }}", block)
        self.assertIn("PLANNED_ACTUAL_BASE_SHA: ${{ needs.ui-prepare.outputs.cache_pilot_actual_base }}", block)
        self.assertNotIn("cache-apk/ci-debug-subject.json", upload)
        self.assertNotIn("cache-apk/", upload)
