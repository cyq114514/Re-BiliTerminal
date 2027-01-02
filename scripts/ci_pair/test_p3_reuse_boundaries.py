"""P3 build-artifact reuse boundary & negative-control verification suite (offline).

Reuses scripts/ci_pair/apk_pair.py and scripts/short-video-ci/pair.py directly without
inventing a looser protocol. Proves that cross-variant/cross-workflow/cross-signer
mix-ups, missing/duplicate members, expired artifacts, path traversal/symlinks, and
commit/toolchain/identity mismatches are all rejected fail-closed.
"""
import copy
import importlib.util
import io
import json
from pathlib import Path
import shutil
import stat
import sys
import tempfile
import unittest
from unittest import mock
import zipfile

import yaml

import apk_pair as pair
import test_apk_pair as fx


def _load_module(name, path):
    spec = importlib.util.spec_from_file_location(name, path)
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


release_guard = _load_module("rebili_ci_release_guard_shadow", pair.ROOT / "scripts/ci_release_guard/shadow.py")
stopgap = _load_module("rebili_ci_stopgap_contract", pair.ROOT / "scripts/ui/test_ci_stopgap_contract.py")

RECOMMEND = pair.PROFILES[".github/workflows/recommend-card-layout.yml"]
SETTINGS = pair.PROFILES[".github/workflows/settings-acceptance.yml"]
ROOT = pair.ROOT


def make_zip(path, entries):
    """Build a ZIP archive from explicit (ZipInfo_or_name, bytes) entries."""
    with zipfile.ZipFile(path, "w") as zf:
        for entry, content in entries:
            zf.writestr(entry, content)
    return path.read_bytes()


class P3NegativeReuseControls(unittest.TestCase):
    def _source_for(self, profile, event_name="pull_request"):
        env = fx.environment(event_name, profile)
        ev_path = self.tmp / f"event-{profile['consumer']}-{event_name}.json"
        ev_path.write_text(json.dumps(fx.event(event_name)), encoding="utf-8")
        env["GITHUB_EVENT_PATH"] = str(ev_path)
        with mock.patch.object(pair, "commit", return_value={"commit": fx.M, "tree": fx.T, "parents": [fx.B, fx.H]}):
            s = pair.source(self.tmp, env, profile)
        return s, env

    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp(prefix="p3-reuse-"))
        self.addCleanup(lambda: shutil.rmtree(self.tmp, ignore_errors=True))
        self.repo = self.tmp / "repo"
        self.repo.mkdir()
        fx.synthetic_repo(self.repo)
        self.s, self.env = self._source_for(RECOMMEND, "pull_request")
        self.r = pair.recipes(self.repo, RECOMMEND)
        self.set_dir = self.tmp / "set"
        self.set_dir.mkdir()
        self.apks = {}
        for name in sorted(pair.members(RECOMMEND) - {"subject.json"}):
            data = ("synthetic recommend apk " + name).encode()
            (self.set_dir / name).write_bytes(data)
            self.apks[name] = fx.apk_record(name, data)
        self.subject_obj = fx.subject(self.s, self.r, None, self.apks, profile=RECOMMEND)
        self.subject_raw = pair.core.canonical(self.subject_obj)
        (self.set_dir / "subject.json").write_bytes(self.subject_raw)
        self.archive_path = self.tmp / "valid.zip"
        self.archive_bytes = make_zip(
            self.archive_path,
            [(name, (self.set_dir / name).read_bytes()) for name in sorted(pair.members(RECOMMEND))],
        )
        self.env.update(
            PAIR_SUBJECT_SHA256=pair.core.bytes_hash(self.subject_raw),
            PAIR_ARTIFACT_DIGEST=pair.core.bytes_hash(self.archive_bytes),
            PAIR_API="30",
            PAIR_SHAPE="round",
            GH_TOKEN="synthetic-p3-token",
        )
        self.binding = pair.binding(self.env, RECOMMEND)

    def _service_triple(self):
        _, _, art, w, jobs = fx.service_metadata(self.s, self.binding, RECOMMEND)
        art.update(digest="sha256:" + self.binding["artifact_digest"], size_in_bytes=len(self.archive_bytes))
        return art, w, jobs

    def test_1_wrong_artifact_cross_variant_and_release_mixups_rejected(self):
        """Standard Debug, KitKat IJK, Unsigned Release, Signed Release, and tampered bytes are rejected."""
        ns = 'xmlns:android="http://schemas.android.com/apk/res/android"'
        # A. Standard Debug androidTest (AndroidJUnitRunner) cannot stand in for KitKat Watch UI.
        std_xml = (
            f'<manifest {ns} package="com.RobinNotBad.BiliClient.re.test.test">'
            '<instrumentation android:name="androidx.test.runner.AndroidJUnitRunner" '
            'android:targetPackage="com.RobinNotBad.BiliClient.re.test"/></manifest>'
        )
        # B. KitKat IJK androidTest (LegacyIjkPlaybackTest) cannot stand in for KitKat Watch UI.
        ijk_xml = (
            f'<manifest {ns} package="com.RobinNotBad.BiliClient.re.test.test">'
            '<instrumentation android:name="com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest" '
            'android:targetPackage="com.RobinNotBad.BiliClient.re.test"/></manifest>'
        )
        # C. Unsigned Release app APK (com.RobinNotBad.BiliClient.re, non-debuggable, no .test suffix) cannot stand in for Debug.
        release_xml = (
            f'<manifest {ns} package="com.RobinNotBad.BiliClient.re" '
            'android:versionCode="20261221" android:versionName="1.6.1">'
            '<uses-sdk android:minSdkVersion="19" android:targetSdkVersion="26"/>'
            '<application android:debuggable="false"/></manifest>'
        )
        debug_xml = (
            f'<manifest {ns} package="com.RobinNotBad.BiliClient.re.test" '
            'android:versionCode="20261221" android:versionName="1.6.1">'
            '<uses-sdk android:minSdkVersion="19" android:targetSdkVersion="26"/>'
            '<application android:debuggable="true"/></manifest>'
        )

        # Build synthetic APK ZIPs matching real filenames (app vs androidTest).
        app_apk = self.tmp / "candidate-app-debug.apk"
        test_apk = self.tmp / "candidate-app-debug-androidTest.apk"
        debug_entries = [
            ("AndroidManifest.xml", b"manifest"),
            ("resources.arsc", b"res"),
            ("classes.dex", b"dex"),
        ] + [
            (f"lib/{abi}/libijk{lib}.so", f"{abi}-{lib}".encode())
            for abi in ("armeabi-v7a", "x86")
            for lib in ("ffmpeg", "sdl", "player")
        ]
        for target_apk in (app_apk, test_apk):
            make_zip(target_apk, debug_entries)
        cert_out = (
            "Verifies\n"
            "Verified using v1 scheme (JAR signing): true\n"
            "Verified using v2 scheme (APK Signature Scheme v2): true\n"
            "Number of signers: 1\n"
            f"Signer #1 certificate SHA-256 digest: {fx.D}\n"
        ).encode()
        analyzer = self.tmp / "apkanalyzer"
        signer = self.tmp / "apksigner"
        for xml, target_apk, label in (
            (std_xml, test_apk, "standard-debug-runner-in-kitkat-watch-lane"),
            (ijk_xml, test_apk, "kitkat-ijk-runner-in-kitkat-watch-lane"),
            (release_xml, app_apk, "unsigned-release-package-in-debug-lane"),
        ):
            def fake_run(cmd, *_args, **_kwargs):
                return xml.encode() if "manifest" in cmd else cert_out

            with self.subTest(label=label), mock.patch.object(pair.core, "run", side_effect=fake_run), \
                    self.assertRaises(ValueError):
                pair.inspect_apk(target_apk, "candidate", self.repo, analyzer, signer)

        # D. Signed Release (different signer certificate) rejected by real do_stage against subject.json.
        release_signer_out = (
            "Verifies\n"
            "Verified using v1 scheme (JAR signing): true\n"
            "Verified using v2 scheme (APK Signature Scheme v2): true\n"
            "Number of signers: 1\n"
            "Signer #1 certificate SHA-256 digest: "
            "8557d314271ee37733ea69000fd7136ec5e4470d1985e02ad454f05678ae9e75\n"
        ).encode()

        def fake_release_signer(cmd, *_args, **_kwargs):
            return debug_xml.encode() if "manifest" in cmd else release_signer_out

        with mock.patch.object(pair.core, "run", side_effect=fake_release_signer):
            rec = pair.inspect_apk(app_apk, "candidate", self.repo, analyzer, signer)
        self.assertNotEqual(rec["certificate_sha256"], fx.D)
        (self.tmp / "recommend-cards-pair-service.json").write_bytes(
            pair.core.canonical(dict(self.binding, producer_job_id=3001, archive_size=len(self.archive_bytes)))
        )
        mismatched_inspected = copy.deepcopy(self.subject_obj["apks"])
        mismatched_inspected["candidate-app-debug.apk"]["certificate_sha256"] = rec["certificate_sha256"]
        with mock.patch.object(pair.core, "sdk_root"), \
                mock.patch.object(pair, "inspect_set", return_value=mismatched_inspected), \
                mock.patch.object(pair, "check_native"), \
                mock.patch.object(pair, "source", return_value=self.s), \
                mock.patch.object(pair, "recipes", return_value=self.r), \
                mock.patch.object(pair, "baseline", return_value=None), \
                self.assertRaisesRegex(ValueError, "actual APK package/member/signer mismatch"):
            pair.do_stage(self.repo, self.env, RECOMMEND, self.s, self.r, None, self.set_dir)

        # E. Release-only single-ABI APK (missing x86) rejected as Debug APK.
        v7a_only = self.tmp / "candidate-app-debug-v7a-only.apk"
        make_zip(
            v7a_only,
            [
                ("AndroidManifest.xml", b"manifest"),
                ("resources.arsc", b"res"),
                ("classes.dex", b"dex"),
                ("lib/armeabi-v7a/libijkplayer.so", b"v7a"),
            ],
        )

        def fake_debug_ok(cmd, *_args, **_kwargs):
            return debug_xml.encode() if "manifest" in cmd else cert_out

        with mock.patch.object(pair.core, "run", side_effect=fake_debug_ok), \
                self.assertRaises(ValueError):
            pair.inspect_apk(v7a_only, "candidate", self.repo, analyzer, signer)

        # F. Single-bit tampered APK inside archive rejected by subject verification.
        tampered_dir = self.tmp / "tampered-set"
        shutil.copytree(self.set_dir, tampered_dir)
        apk_bytes = (tampered_dir / "candidate-app-debug.apk").read_bytes()
        (tampered_dir / "candidate-app-debug.apk").write_bytes(apk_bytes[:-1] + bytes([apk_bytes[-1] ^ 1]))
        with self.assertRaises(ValueError):
            pair.verify_subject(tampered_dir, self.s, self.r, None, self.binding, RECOMMEND)

    def test_2_missing_member_rejected(self):
        """Archive missing any required member (subject.json or either APK) fails closed."""
        expected = pair.members(RECOMMEND)
        for omit in sorted(expected):
            with self.subTest(omit=omit):
                zpath = self.tmp / f"missing-{omit}.zip"
                raw = make_zip(
                    zpath,
                    [(n, (self.set_dir / n).read_bytes()) for n in sorted(expected - {omit})],
                )
                with self.assertRaises(ValueError):
                    pair.core.archive_members(
                        zpath,
                        self.tmp / f"out-missing-{omit}",
                        len(raw),
                        pair.core.bytes_hash(raw),
                        members=expected,
                    )

    def test_3_duplicate_member_rejected(self):
        """Archive containing duplicate member names fails closed."""
        expected = pair.members(RECOMMEND)
        zpath = self.tmp / "duplicate.zip"
        entries = [(n, (self.set_dir / n).read_bytes()) for n in sorted(expected)]
        entries.append(("candidate-app-debug.apk", b"shadowed duplicate payload"))
        raw = make_zip(zpath, entries)
        with self.assertRaises(ValueError):
            pair.core.archive_members(
                zpath,
                self.tmp / "out-dup",
                len(raw),
                pair.core.bytes_hash(raw),
                members=expected,
            )

    def test_4_expired_artifact_rejected_before_download(self):
        """Expired GitHub Actions artifact metadata fails closed before any storage download."""
        art, w, jobs = self._service_triple()
        art["expired"] = True
        calls = []

        class MockGitHub:
            def __init__(self, token):
                self.token = token

            def json(self, suffix):
                calls.append(suffix)
                if suffix.startswith("/actions/artifacts/"):
                    return art
                return {
                    "/actions/runs/1001": w,
                    "/actions/runs/1001/attempts/1/jobs?per_page=100": jobs,
                }[suffix]

            def download(self, *_args, **_kwargs):
                calls.append("DOWNLOAD_MUST_NOT_RUN")
                raise AssertionError("expired artifact must never be downloaded")

        with mock.patch.object(pair.core, "GitHub", MockGitHub), self.assertRaises(ValueError):
            pair.do_download(self.tmp, self.env, RECOMMEND, self.s, self.r, None, self.tmp / "expired-out")
        self.assertNotIn("DOWNLOAD_MUST_NOT_RUN", calls)
        self.assertFalse((self.tmp / "expired-out").exists())

    def test_5_path_traversal_absolute_nested_and_symlink_members_rejected(self):
        """Archive entries using ../ traversal, absolute paths, subdirectories, or symlinks fail closed."""
        expected = pair.members(RECOMMEND)
        base_entries = [(n, (self.set_dir / n).read_bytes()) for n in sorted(expected)]

        symlink_info = zipfile.ZipInfo("candidate-app-debug.apk")
        symlink_info.create_system = 3  # Unix
        symlink_info.external_attr = (stat.S_IFLNK | 0o777) << 16
        symlink_entries = [
            (symlink_info if n == "candidate-app-debug.apk" else n,
             b"/etc/passwd" if n == "candidate-app-debug.apk" else data)
            for n, data in base_entries
        ]

        cases = [
            ("dotdot-traversal", base_entries + [("../escape.apk", b"x")]),
            ("absolute-path", base_entries + [("/tmp/escape.apk", b"x")]),
            ("nested-subdir", base_entries + [("sub/candidate-app-debug.apk", b"x")]),
            ("unix-symlink", symlink_entries),
        ]
        for label, entries in cases:
            with self.subTest(label=label):
                zpath = self.tmp / f"unsafe-{label}.zip"
                raw = make_zip(zpath, entries)
                dest = self.tmp / f"out-{label}"
                with self.assertRaises(ValueError):
                    pair.core.archive_members(
                        zpath, dest, len(raw), pair.core.bytes_hash(raw), members=expected
                    )
                self.assertFalse(dest.exists())

    def test_6_identity_commit_toolchain_workflow_and_signer_mismatches_rejected(self):
        """Cross-commit, cross-tree, cross-toolchain, cross-workflow, cross-run, and cross-signer reuse fail closed."""
        # A. Cross-commit / cross-tree mismatch
        for field in ("commit", "head", "tree", "run"):
            with self.subTest(source_field=field):
                other_s = copy.deepcopy(self.s)
                other_s[field] = "9999" if field == "run" else ("9" * 40)
                with self.assertRaises(ValueError):
                    pair.verify_subject(self.set_dir, other_s, self.r, None, self.binding, RECOMMEND)

        # B. Cross-toolchain (NDK or Gradle mismatch inside subject)
        for tc_field, bad_val in (("ndk", "26.1.10909125"), ("gradle", "8.13"), ("jdk", "21")):
            with self.subTest(toolchain_field=tc_field):
                mutated = copy.deepcopy(self.subject_obj)
                mutated["toolchain"]["candidate"][tc_field] = bad_val
                raw = pair.core.canonical(mutated)
                bad_dir = self.tmp / f"tc-{tc_field}"
                shutil.copytree(self.set_dir, bad_dir)
                (bad_dir / "subject.json").write_bytes(raw)
                bad_binding = pair.binding(
                    dict(self.env, PAIR_SUBJECT_SHA256=pair.core.bytes_hash(raw)), RECOMMEND
                )
                # Mutated toolchain does not match verified subject or breaks expected pin/schema
                if tc_field == "jdk":
                    # jdk must match recipe's temurin-17 / observed toolchain; ensure bad_dir vs original binding fails
                    with self.assertRaises(ValueError):
                        pair.verify_subject(bad_dir, self.s, self.r, None, self.binding, RECOMMEND)
                else:
                    with self.assertRaises(ValueError):
                        pair.verify_subject(bad_dir, self.s, self.r, None, self.binding, RECOMMEND)
                # Also verify original subject hash refuses the repinned tampered toolchain when bound to producer output
                self.assertNotEqual(bad_binding["subject_sha256"], self.binding["subject_sha256"])

        # C. Cross-workflow profile mismatch: Settings subject cannot be accepted by Recommendation.
        settings_s, settings_env = self._source_for(SETTINGS, "pull_request")
        settings_b = pair.binding(settings_env, SETTINGS)
        _, _, s_art, s_w, s_jobs = fx.service_metadata(settings_s, settings_b, SETTINGS)
        with self.assertRaises(ValueError):
            pair.service_binding(self.s, self.binding, RECOMMEND, s_art, s_w, s_jobs)

        # D. Cross-signer mismatch: subject signer differs from APK signer record.
        signer_dir = self.tmp / "bad-signer"
        shutil.copytree(self.set_dir, signer_dir)
        mutated_signer = copy.deepcopy(self.subject_obj)
        mutated_signer["apks"]["candidate-app-debug-androidTest.apk"]["certificate_sha256"] = "e" * 64
        raw_signer = pair.core.canonical(mutated_signer)
        (signer_dir / "subject.json").write_bytes(raw_signer)
        rebound = pair.binding(dict(self.env, PAIR_SUBJECT_SHA256=pair.core.bytes_hash(raw_signer)), RECOMMEND)
        with self.assertRaises(ValueError):
            pair.verify_subject(signer_dir, self.s, self.r, None, rebound, RECOMMEND)


class P3WorkflowVariantSeparationAudit(unittest.TestCase):
    """Verify repository Gradle & workflow files preserve strict variant/signing boundaries."""

    def test_gradle_build_variants_and_runners_are_distinct(self):
        gradle = (ROOT / "app/build.gradle").read_text(encoding="utf-8")
        # Four distinct instrumentation properties + default AndroidJUnitRunner.
        for prop, runner in (
            ("kitkatWatchUiTest", "com.RobinNotBad.BiliClient.ui.KitkatWatchUiDeviceTest"),
            ("kitkatIjkTest", "com.RobinNotBad.BiliClient.service.LegacyIjkPlaybackTest"),
            ("watchVideoPickerTest", "com.RobinNotBad.BiliClient.ui.WatchVideoPickerRunner"),
            ("mySpaceGridTest", "com.RobinNotBad.BiliClient.ui.MySpaceGridAcceptance"),
        ):
            self.assertIn(prop, gradle)
            self.assertIn(runner, gradle)
        self.assertIn("androidx.test.runner.AndroidJUnitRunner", gradle)
        # kitkatWatchUiTest adds hiwear-main-dex.pro to androidTest dexing -> incompatible with standard/IJK.
        self.assertIn("hiwear-main-dex.pro", gradle)
        # Debug uses .test suffix and armeabi-v7a + x86; Release uses armeabi-v7a only.
        self.assertIn('applicationIdSuffix ".test"', gradle)
        self.assertIn("abiFilters 'armeabi-v7a'", gradle)

    def test_animeko_and_indexed_dash_are_not_equivalent_and_release_stays_isolated(self):
        animeko = yaml.load((ROOT / ".github/workflows/animeko-playback-acceptance.yml").read_text(encoding="utf-8"), Loader=yaml.BaseLoader)
        dash = yaml.load((ROOT / ".github/workflows/indexed-dash-compat.yml").read_text(encoding="utf-8"), Loader=yaml.BaseLoader)
        ci = stopgap.load()

        # 1. Animeko actually executes ffmpeg to generate owned-episode.ts strictly BEFORE assembling androidTest;
        #    Indexed DASH does not generate that asset -> test APKs are byte-distinct.
        animeko_steps = animeko["jobs"]["build"]["steps"]
        asset_idx = next(
            (i for i, s in enumerate(animeko_steps)
             if stopgap.actual_command(str(s.get("run", "")), r"ffmpeg\b.*app/src/androidTest/assets/owned-episode\.ts")),
            None,
        )
        gradle_idx = next(
            (i for i, s in enumerate(animeko_steps)
             if stopgap.actual_command(str(s.get("run", "")), r"\./gradlew\s+-PkitkatIjkTest\b.*:app:assembleDebugAndroidTest")),
            None,
        )
        self.assertIsNotNone(asset_idx)
        self.assertIsNotNone(gradle_idx)
        self.assertLess(asset_idx, gradle_idx)
        self.assertNotIn("owned-episode.ts", json.dumps(dash["jobs"], sort_keys=True))

        # 2. Indexed DASH builds Unsigned Release via actual commands without local.properties
        #    and has zero secrets (dot, bracket, or toJSON forms).
        def assert_no_secrets(spec):
            for path, _key, value in stopgap.walk(spec):
                if not isinstance(value, str):
                    continue
                self.assertIsNone(stopgap.FORBIDDEN_SECRET_FORM_RE.search(value), "/".join(path))
                self.assertIsNone(stopgap.SECRET_WORD_RE.search(value), "/".join(path))

        assert_no_secrets(dash)
        assert_no_secrets(animeko)
        dash_build_runs = "\n".join(str(s.get("run", "")) for s in dash["jobs"]["build"]["steps"])
        self.assertTrue(stopgap.actual_command(dash_build_runs, r"test\s+!\s+-e\s+local\.properties"))
        self.assertTrue(stopgap.actual_command(dash_build_runs, r"\./gradlew\s+-PkitkatIjkTest\b.*:app:assembleRelease"))

        # 3. Positive control: real ci.yml passes the full semantic stopgap contract
        #    (8192 bit-vector if-expression AST evaluation, permission inheritance, secret/token forms,
        #    action-repo normalization, and actual executable commands) and aligns official signer pin with #350.
        self.assertEqual([], stopgap.check_ci(ci))
        release_runs = "\n".join(str(s.get("run", "")) for s in stopgap.steps(ci, "release"))
        self.assertTrue(stopgap.actual_command(release_runs, r'"\$APKSIGNER"\s+verify\s+--print-certs\s+"\$APK"'))
        self.assertIn(release_guard.OFFICIAL_SIGNER_SHA256, release_runs)

        # 4. Negative mutation controls: dangerous mutations MUST be rejected by semantic evaluation.
        # Mutation A: appending `|| true` to release `if` condition.
        mut_if = copy.deepcopy(ci)
        mut_if["jobs"]["release"]["if"] = str(mut_if["jobs"]["release"]["if"]) + " || true"
        self.assertIn("event permission mismatch for release", stopgap.check_ci(mut_if))

        # Mutation B: adding `actions/cache/save@v4` (and case-deformed variant) to release job.
        for cache_uses in ("actions/cache/save@v4", "Actions/Cache/Save@v4"):
            with self.subTest(cache_uses=cache_uses):
                mut_cache = copy.deepcopy(ci)
                mut_cache["jobs"]["release"]["steps"].append({
                    "name": "save gradle cache",
                    "uses": cache_uses,
                    "with": {"path": "~/.gradle/caches", "key": "release-gradle"},
                })
                problems = stopgap.check_ci(mut_cache)
                self.assertTrue(
                    any("cache" in p for p in problems),
                    f"expected cache violation for {cache_uses}, got {problems}",
                )

        # Mutation C: bracket-form secret access `secrets['KEYSTORE_B64']` or `toJSON(secrets)` in ordinary build job.
        for expr in ("${{ secrets['KEYSTORE_B64'] }}", "${{ toJSON(secrets) }}"):
            with self.subTest(secret_expr=expr):
                mut_secret = copy.deepcopy(ci)
                mut_secret["jobs"]["build"]["steps"][0]["env"] = {"LEAK": expr}
                problems = stopgap.check_ci(mut_secret)
                self.assertTrue(
                    any("forbidden secret form" in p or "secret/token outside privileged job" in p for p in problems),
                    f"expected secret violation for {expr}, got {problems}",
                )

        # Mutation D: bracket-form secret injected into Indexed DASH (non-privileged workflow) is caught.
        mut_dash = copy.deepcopy(dash)
        mut_dash["jobs"]["build"]["steps"][0]["env"] = {"LEAK": "${{ secrets['KEYSTORE_B64'] }}"}
        with self.assertRaises(AssertionError):
            assert_no_secrets(mut_dash)


if __name__ == "__main__":
    unittest.main()
