"""Offline negative controls for the one-shot image comparison; no network/device."""
import datetime
import io
import os
import subprocess
from pathlib import Path
import stat
import tempfile
import unittest
from unittest.mock import patch
from urllib.error import HTTPError
import zipfile

import diag_api21_googleapis as d


# Literal bytes from the official x86-21_r32.zip, including the final blank line.
REAL_R32_PROPERTIES = (
    b"Pkg.Desc=System Image x86 with Google APIs.\nPkg.Revision=32\nAndroidVersion.ApiLevel=21\n"
    b"SystemImage.Abi=x86\nSystemImage.TagId=google_apis\nSystemImage.TagDisplay=Google APIs\n"
    b"Addon.VendorId=google\nAddon.VendorDisplay=Google Inc.\n\n"
)


def write(path, text):
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(text, encoding="utf-8")


def zip_data(entries):
    buf = io.BytesIO()
    with zipfile.ZipFile(buf, "w") as output:
        for name, raw, mode in entries:
            info = zipfile.ZipInfo(name)
            info.create_system = 3
            info.external_attr = mode << 16
            output.writestr(info, raw)
    return buf.getvalue()


class DiagnosticContract(unittest.TestCase):
    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.root = Path(self.folder.name)
        self.addCleanup(self.folder.cleanup)
        self.env = {
            "GITHUB_ACTIONS": "true", "RUNNER_ENVIRONMENT": "github-hosted",
            "GITHUB_REPOSITORY": d.REPO, "GITHUB_EVENT_NAME": "push",
            "GITHUB_REF": d.REF, "GITHUB_RUN_ATTEMPT": "1", "GITHUB_SHA": "a"*40,
            "GITHUB_RUN_ID": "12345",
        }
        self.event = {"repository": {"id": d.REPO_ID, "full_name": d.REPO},
                      "created": True, "forced": False, "deleted": False,
                      "ref": d.REF, "before": "0"*40, "after": "a"*40}
        self.pair = {"app-debug.apk": b"fake synthetic APK one",
                     "app-debug-androidTest.apk": b"fake synthetic APK two"}
        self.subject = {"repo": d.REPO, "run": str(d.RUN), "attempt": "1", "pr": 318,
                        "merge": d.SYNTH, "tree": d.TREE, "base": d.BASE, "head": d.HEAD,
                        "apks": {name: d.sha(value) for name,value in self.pair.items()}}
        self.meta = {"id": d.ARTIFACT, "name": "legacy-resources-pair-1",
                     "size_in_bytes": d.SIZE, "expired": False, "digest": "sha256:"+d.ARCHIVE,
                     "url": f"{d.API}/actions/artifacts/{d.ARTIFACT}",
                     "archive_download_url": f"{d.API}/actions/artifacts/{d.ARTIFACT}/zip",
                     "expires_at": (datetime.datetime.now(datetime.timezone.utc)
                                    + datetime.timedelta(days=1)).isoformat(),
                     "workflow_run": {"id": d.RUN, "repository_id": d.REPO_ID,
                                      "head_repository_id": d.REPO_ID,
                                      "head_branch": "feat/image-picker-source", "head_sha": d.HEAD}}
        self.run = {"id": d.RUN, "run_attempt": 1, "event": "pull_request",
                    "head_sha": d.HEAD, "head_branch": "feat/image-picker-source",
                    "status": "completed", "conclusion": "failure",
                    "path": ".github/workflows/legacy-resource-compat.yml",
                    "repository": {"id": d.REPO_ID}, "head_repository": {"id": d.REPO_ID}}
        self.preflight = {"schema": 1, "preflight_only": True, "device_checks": "NOT_RUN",
                         "merge_authorized": False, "serial": "emulator-5554",
                         "preflight_attempt": "1", "preflight": "READY_FOR_FENCE",
                         "phase": "complete", "category": "NONE", "rc": 0,
                         "expected_api": "21", "observed_api": "21", "expected_abi": "x86",
                         "observed_abi": "x86", "sha": "a"*40,
                         "run": "12345", "run_attempt": "1", "retries": []}

    def entries(self, subject=None):
        return [(name, raw, stat.S_IFREG | 0o600) for name, raw in {
            **self.pair, "subject.json": d.canonical(self.subject if subject is None else subject)}.items()]

    def unpack(self, entries, subject=None, digest=None, size=None, where="pair"):
        data = zip_data(entries)
        return d.unpack_pair(data, self.root/where, digest or d.sha(data),
                             len(data) if size is None else size,
                             d.sha(d.canonical(self.subject if subject is None else subject)))

    def test_exact_trigger(self):
        self.assertEqual(d.trigger(self.env, self.event), "a"*40)

    def test_forbid_other_event_attempt_repository_and_ref(self):
        for key, value in [("GITHUB_EVENT_NAME", "pull_request"), ("GITHUB_EVENT_NAME", "workflow_dispatch"),
                           ("GITHUB_RUN_ATTEMPT", "2"), ("GITHUB_REPOSITORY", "someone/Re-BiliTerminal"),
                           ("GITHUB_REF", "refs/heads/main"), ("GITHUB_REF", "refs/heads/diag/api21-google-apis-r32-318-68884b84"),
                           ("GITHUB_REF", "refs/heads/diag/api21-google-apis-r32-318-68884b84-context-v2"),
                           ("RUNNER_ENVIRONMENT", "self-hosted")]:
            with self.subTest(key=key, value=value), self.assertRaises(ValueError):
                d.trigger({**self.env, key: value}, self.event)

    def test_forbid_updates_force_delete_wrong_after(self):
        for key, value in [("created", False), ("forced", True), ("deleted", True),
                           ("before", "b"*40), ("after", "b"*40), ("ref", "refs/tags/v1.7.0"),
                           ("repository", {"id": 1, "full_name": d.REPO})]:
            with self.subTest(key=key), self.assertRaises(ValueError):
                d.trigger(self.env, {**self.event, key: value})

    def test_exact_commit_and_additive_scope(self):
        changes = "\n".join("A\t"+name for name in sorted(d.FILES))
        def fake_git(folder,*args):
            if args == ("rev-parse","HEAD"): return "a"*40
            if args[:1] == ("status",): return ""
            if args[:1] == ("diff-tree",): return changes
            raise AssertionError(args)
        with patch.object(d,"git",side_effect=fake_git), patch.object(
                d,"object_identity",side_effect=[("b"*40,[d.SYNTH]),(d.TREE,[d.BASE,d.HEAD])]):
            d.exact_checkout(self.root,"a"*40)
        for parent,tree,source_parents in [
            ("x"*40,d.TREE,[d.BASE,d.HEAD]),
            (d.SYNTH,"x"*40,[d.BASE,d.HEAD]),
            (d.SYNTH,d.TREE,[d.HEAD,d.BASE]),
        ]:
            with patch.object(d,"git",side_effect=fake_git), patch.object(
                    d,"object_identity",side_effect=[("b"*40,[parent]),(tree,source_parents)]):
                with self.assertRaises(ValueError):
                    d.exact_checkout(self.root,"a"*40)
        for wrong in (changes+"\nM\tapp/build.gradle", changes.replace("A\t","M\t",1)):
            def wrong_git(folder,*args):
                return wrong if args[:1] == ("diff-tree",) else fake_git(folder,*args)
            with patch.object(d,"git",side_effect=wrong_git), patch.object(
                    d,"object_identity",side_effect=[("b"*40,[d.SYNTH]),(d.TREE,[d.BASE,d.HEAD])]):
                with self.assertRaises(ValueError):
                    d.exact_checkout(self.root,"a"*40)

    def test_token_only_for_exact_api_initial_hop(self):
        class Response(io.BytesIO):
            status=200
        class SyntheticOpener:
            def __init__(self,target):
                self.target=target
                self.requests=[]
            def open(self,request,timeout):
                self.requests.append(request)
                if len(self.requests)==1:
                    raise HTTPError(request.full_url,302,"redirect",{"Location":self.target},None)
                return Response(b"pair")
        signed="https://synthetic.blob.core.windows.net/archive?signature=fake"
        op=SyntheticOpener(signed)
        with patch.object(d,"build_opener",return_value=op):
            self.assertEqual(d.fetch(f"{d.API}/actions/artifacts/{d.ARTIFACT}/zip",10,"fake",redirect=True),b"pair")
        self.assertEqual(op.requests[0].get_header("Authorization"),"Bearer fake")
        self.assertIsNone(op.requests[1].get_header("Authorization"))
        self.assertEqual(op.requests[1].full_url,signed)
        for unsafe in ("http://synthetic.blob.core.windows.net/archive","https://example.com/archive",
                       "https://user@synthetic.blob.core.windows.net/archive",
                       "https://synthetic.blob.core.windows.net:8443/archive"):
            op=SyntheticOpener(unsafe)
            with patch.object(d,"build_opener",return_value=op), self.assertRaises(ValueError):
                d.fetch(f"{d.API}/actions/artifacts/{d.ARTIFACT}/zip",10,"fake",redirect=True)
            self.assertEqual(len(op.requests),1)
        for unpinned in ("https://example.com/actions/artifacts/1/zip", d.API+"/actions/artifacts/1/zip"):
            with self.assertRaises(ValueError):
                d.fetch(unpinned,10,"fake")

    def test_exact_metadata(self):
        d.check_metadata(self.meta, self.run)

    def test_reject_changed_artifact_metadata(self):
        for key, value in [("id", d.ARTIFACT+1), ("name", "legacy-resources-pair-2"),
                           ("digest", "sha256:"+"0"*64), ("size_in_bytes", 1),
                           ("expired", True), ("expires_at", "2000-01-01T00:00:00Z"),
                           ("archive_download_url", "https://example.com/zip"),
                           ("workflow_run", {**self.meta["workflow_run"], "head_sha": "0"*40})]:
            with self.subTest(key=key), self.assertRaises(ValueError):
                d.check_metadata({**self.meta, key: value}, self.run)

    def test_reject_wrong_producing_run(self):
        for key, value in [("id", d.RUN+1), ("run_attempt", 2), ("run_attempt", True), ("event", "push"),
                           ("head_sha", "0"*40), ("head_branch", "main"),
                           ("conclusion", "success"), ("path", ".github/workflows/ci.yml")]:
            with self.subTest(key=key), self.assertRaises(ValueError):
                d.check_metadata(self.meta, {**self.run, key: value})

    def test_exact_archive_and_pair(self):
        self.assertEqual(self.unpack(self.entries()), self.subject)
        self.assertEqual(d.verify_pair(self.root/"pair", d.sha(d.canonical(self.subject))), self.subject)

    def test_reject_archive_digest_and_size(self):
        for args in ({"digest": "0"*64}, {"size": 1}):
            with self.subTest(args=args), self.assertRaises(ValueError):
                self.unpack(self.entries(), **args)
        self.assertFalse((self.root/"pair").exists())

    def test_reject_extra_traversal_symlink_duplicate_missing(self):
        extra = self.entries() + [("extra", b"x", stat.S_IFREG)]
        traversal = [(("../"+name) if name == "subject.json" else name, raw, mode)
                     for name,raw,mode in self.entries()]
        symlink = [(name, raw, stat.S_IFLNK if name == "subject.json" else mode)
                   for name,raw,mode in self.entries()]
        duplicate = self.entries()[:2] + self.entries()[:1]
        for entries in (extra,traversal,symlink,duplicate,self.entries()[:2]):
            with self.subTest(entries=len(entries)), self.assertRaises(ValueError):
                self.unpack(entries)
            self.assertFalse((self.root/"pair").exists())

    def test_reject_other_subject_even_with_its_valid_digest(self):
        for index,(key,value) in enumerate([("pr", 319), ("repo", "other/repo"), ("run", "42"),
                            ("attempt", "2"), ("merge", "0"*40), ("tree", "0"*40),
                            ("base", "0"*40), ("head", "0"*40), ("apks", {})]):
            wrong = {**self.subject, key:value}
            with self.subTest(key=key), self.assertRaises(ValueError):
                self.unpack(self.entries(wrong), wrong, where=f"pair{index}")

    def test_reject_changed_apk_and_noncanonical_subject(self):
        entries = [(name, b"altered" if name == "app-debug.apk" else raw, mode)
                   for name,raw,mode in self.entries()]
        with self.assertRaises(ValueError):
            self.unpack(entries)
        entries = [(name, (raw+b"\n") if name == "subject.json" else raw, mode)
                   for name,raw,mode in self.entries()]
        with self.assertRaises(ValueError):
            self.unpack(entries, where="noncanonical")

    def test_reject_replaced_file_after_materialization(self):
        self.unpack(self.entries())
        (self.root/"pair/app-debug.apk").write_bytes(b"changed after prepare")
        with self.assertRaises(ValueError):
            d.verify_pair(self.root/"pair", d.sha(d.canonical(self.subject)))

    def test_real_frozen_runner_exact_two_reversible_substitutions(self):
        original = (Path(__file__).resolve().parents[1]/"legacy-resources/device.sh").read_bytes()
        changed = d.derivative(original)
        self.assertEqual(changed.replace(d.NEW_IMAGE,d.OLD_IMAGE).replace(d.NEW_IDENTITY,d.OLD_IDENTITY), original)
        self.assertEqual(d.git_blob(original), d.DEVICE_BLOB)
        self.assertEqual(changed.count(d.NEW_IMAGE), 1)
        self.assertEqual(changed.count(d.NEW_IDENTITY), 1)

    def test_reject_drift_missing_or_duplicate_runner_anchor(self):
        original = d.OLD_IMAGE+d.OLD_IDENTITY+b"rest"
        for bad in (original+b"changed", d.OLD_IMAGE+original, original.replace(d.OLD_IDENTITY,b"other")):
            with self.assertRaises(ValueError):
                d.derivative(bad, d.git_blob(original))
        for bad in (d.OLD_IMAGE+original, original.replace(d.OLD_IDENTITY,b"other")):
            with self.assertRaises(ValueError):
                d.derivative(bad, d.git_blob(bad))

    def catalog(self, package=d.PACKAGE, revision="32", api="21", abi="x86", tag="google_apis",
                archive=d.CATALOG_ARCHIVE, checksum=d.CATALOG_SHA1, size=d.CATALOG_SIZE):
        return (f'<root><remotePackage path="{package}"><type-details><api-level>{api}</api-level>'
                f'<tag><id>{tag}</id></tag><abi>{abi}</abi></type-details>'
                f'<revision><major>{revision}</major></revision><archives><archive><complete>'
                f'<size>{size}</size><checksum>{checksum}</checksum><url>{archive}</url>'
                '</complete></archive></archives></remotePackage></root>').encode()

    def test_official_catalog_pin(self):
        self.assertEqual(d.catalog_identity(self.catalog())["revision"],32)
        for key,value in [("revision","33"),("api","22"),("abi","x86_64"),("tag","default"),
                          ("archive","r33.zip"),("checksum","0"*40),("size",1),("package","other")]:
            with self.subTest(key=key), self.assertRaises(ValueError):
                d.catalog_identity(self.catalog(**{key:value}))

    def install_image(self, revision="32", abi="x86", tag="google_apis", api="21"):
        folder=self.root/d.IMAGE_PATH
        folder.mkdir(parents=True, exist_ok=True)
        (folder/"source.properties").write_bytes(REAL_R32_PROPERTIES)
        write(folder/"package.xml",
              f'<root><localPackage path="{d.PACKAGE}"><revision><major>{revision}</major></revision>'
              f'<type-details><api-level>{api}</api-level><abi>{abi}</abi><tag><id>{tag}</id></tag>'
              '</type-details></localPackage></root>')
        write(folder/"system.img","synthetic image hash witness")
        write(self.root/"emulator/source.properties","Pkg.Revision=35\n")

    def test_image_and_avd_identity(self):
        self.install_image()
        image=d.installed_image(self.root)
        self.assertEqual(image["system_img_sha256"],d.sha(b"synthetic image hash witness"))
        config=self.root/"config.ini"
        write(config,f"image.sysdir.1={d.IMAGE_PATH}/\ntag.id=google_apis\nabi.type=x86\nhw.cpu.arch=x86\n")
        self.assertEqual(d.avd_identity(config),{"image":d.IMAGE_PATH,"tag":"google_apis","abi":"x86"})

    def test_reject_wrong_installed_image_metadata(self):
        for key,value in [("revision","5"),("abi","x86_64"),("tag","default"),("api","22")]:
            self.install_image(**{key:value})
            with self.subTest(key=key),self.assertRaises(ValueError):
                d.installed_image(self.root)
        self.install_image()
        (self.root/d.IMAGE_PATH/"package.xml").unlink()
        with self.assertRaises(ValueError):
            d.installed_image(self.root)

    def test_reject_modified_official_properties(self):
        self.install_image()
        path=self.root/d.IMAGE_PATH/"source.properties"
        self.assertEqual(len(REAL_R32_PROPERTIES),227)
        self.assertEqual(d.sha(REAL_R32_PROPERTIES),d.IMAGE_PROPERTIES_SHA256)
        for old,new in [
                (b"Addon.VendorId=google\n", b""),
                (b"Addon.VendorId=google", b"Addon.VendorId=others"),
                (b"Addon.VendorId", b"SystemImage.VendorId"),
                (b"Addon.VendorId=google", b"Addon.VendorId=google\nSystemImage.VendorId=google"),
                (b"Addon.VendorId=google", b"Addon.VendorId=google\nAddon.VendorId=google"),
                (b"Pkg.Revision=32", b"Pkg.Revision=33"),
                (b"AndroidVersion.ApiLevel=21", b"AndroidVersion.ApiLevel=22"),
                (b"SystemImage.Abi=x86", b"SystemImage.Abi=arm"),
                (b"SystemImage.TagId=google_apis", b"SystemImage.TagId=default"),
                (b"\n\n",b"\n")]:
            with self.subTest(old=old,new=new):
                self.assertIn(old,REAL_R32_PROPERTIES)
                path.write_bytes(REAL_R32_PROPERTIES.replace(old,new))
                with self.assertRaisesRegex(d.ImageProofFailure,"^SOURCE_PROPERTIES$"):
                    d.installed_image(self.root)

    def test_missing_or_damaged_proof_logs_only_fixed_category(self):
        for name,stage in [(d.IMAGE_PATH+"/source.properties","SOURCE_PROPERTIES"),
                           (d.IMAGE_PATH+"/package.xml","PACKAGE_XML"),
                           (d.IMAGE_PATH+"/system.img","SYSTEM_IMAGE"),
                           ("emulator/source.properties","EMULATOR_PROPERTIES")]:
            with self.subTest(name=name):
                self.install_image()
                (self.root/name).unlink()
                with self.assertRaisesRegex(d.ImageProofFailure,"^"+stage+"$"):
                    d.installed_image(self.root)
        self.install_image()
        (self.root/d.IMAGE_PATH/"package.xml").write_text("<some-input><unclosed>")
        with self.assertRaisesRegex(d.ImageProofFailure,"^PACKAGE_XML$"):
            d.installed_image(self.root)
        self.assertEqual(str(d.ImageProofFailure("some-input")),"UNKNOWN")

    def test_reject_wrong_avd_path(self):
        config=self.root/"config.ini"
        for path,tag,abi in [("system-images/android-21/default/x86","default","x86"),
                             (d.IMAGE_PATH,"google_apis","x86_64")]:
            write(config,f"image.sysdir.1={path}/\ntag.id={tag}\nabi.type={abi}\n")
            with self.assertRaises(ValueError):
                d.avd_identity(config)

    def test_preflight_preserves_actual_root_api_and_abi(self):
        self.assertTrue(d.preflight_identity(self.preflight,self.env)["root_uid0_via_original_preflight"])

    def test_reject_actual_preflight_retries_or_missing_identity(self):
        for key,value in [("retries",[{"phase":"root"}]),("preflight","FAILURE"),
                          ("observed_api","28"),("observed_abi","arm64-v8a"),
                          ("preflight_attempt","2"),("run_attempt","2"),("sha","b"*40),
                          ("merge_authorized",True),("rc",1),("rc",False),("schema",True)]:
            with self.subTest(key=key),self.assertRaises(ValueError):
                d.preflight_identity({**self.preflight,key:value},self.env)

    def test_final_pass_is_only_diagnostic(self):
        image={"system_img_sha256":"abc"}
        avd={"image":d.IMAGE_PATH,"tag":"google_apis","abi":"x86"}
        fence="Verified clean offline emulator (emulator-5554); loopback fixture port: 0\n"
        result=d.finish_status(0,image,image,avd,self.preflight,fence,self.env)
        self.assertEqual(result["status"],"PASS_DIAGNOSTIC_ONLY")
        self.assertFalse(result["merge_authorized"])
        self.assertEqual(result["aosp_r5_original_gate"],"FAIL_UNCHANGED")
        for rc,after,actual_avd,probe,isolation in [
            (1,image,avd,self.preflight,fence),
            (0,{"system_img_sha256":"changed"},avd,self.preflight,fence),
            (0,image,{},self.preflight,fence),
            (0,image,avd,{**self.preflight,"retries":[{}]},fence),
            (0,image,avd,self.preflight,""),
        ]:
            with self.assertRaises(ValueError):
                d.finish_status(rc,image,after,actual_avd,probe,isolation,self.env)

    def test_runner_context_never_in_job_env_and_exact_step_paths(self):
        root=Path(__file__).resolve().parents[2]
        workflow=(root/".github/workflows/diag-api21-googleapis-r32-318.yml").read_text()
        job_env=workflow.split("\n    env:\n",1)[1].split("\n    steps:\n",1)[0]
        # GitHub context-availability excludes runner from jobs.<id>.env.
        def valid_job_env(block):
            return "${{ runner." not in block
        self.assertTrue(valid_job_env(job_env))
        for key in ("DIAG_ROOT","CI_PHASE_FILE","CI_PREFLIGHT_DIR"):
            self.assertFalse(valid_job_env(job_env+"\n      "+key+": ${{ runner.temp }}/fixture"))
        path="${{ runner.temp }}/diag-api21-googleapis-r32"
        steps=workflow.split("\n    steps:\n",1)[1]
        self.assertEqual(steps.count("${{ runner.temp }}"),2)
        self.assertIn("            "+path+"/diagnostic/",steps)
        self.assertIn("            "+path+"/source/legacy-evidence/",steps)
        self.assertNotIn("${{ env.DIAG_ROOT }}",workflow)

    def test_actual_runner_path_initializer_and_missing_input_controls(self):
        root=Path(__file__).resolve().parents[2]
        workflow=(root/".github/workflows/diag-api21-googleapis-r32-318.yml").read_text()
        initializer=workflow.split("      - name: Resolve diagnostic paths on the assigned runner\n",1)[1]
        body=initializer.split("        run: |\n",1)[1].split("      - name: Host negative controls only\n",1)[0]
        script="\n".join(line[10:] for line in body.splitlines())+"\n"
        env_file=self.root/"github-env"
        fake_runner=self.root/"runner temp"
        workspace=self.root/"workspace path"
        env={"PATH":os.environ.get("PATH","/usr/bin:/bin"),"RUNNER_TEMP":str(fake_runner),
             "GITHUB_WORKSPACE":str(workspace),"GITHUB_ENV":str(env_file)}
        result=subprocess.run(["bash","-c",script],env=env,capture_output=True)
        self.assertEqual(result.returncode,0,result.stderr)
        target=fake_runner/"diag-api21-googleapis-r32"
        self.assertEqual(dict(line.split("=",1) for line in env_file.read_text().splitlines()),{
            "DIAG_ROOT":str(target),
            "DIAG_VERIFIER":str(workspace/"scripts/ci_emulator/diag_api21_googleapis.py"),
            "CI_PHASE_FILE":str(target/"diagnostic/phase"),
            "CI_PREFLIGHT_DIR":str(target/"diagnostic/preflight")})
        for missing in ("RUNNER_TEMP","GITHUB_WORKSPACE","GITHUB_ENV"):
            bad={k:v for k,v in env.items() if k!=missing}
            with self.subTest(missing=missing):
                self.assertNotEqual(subprocess.run(["bash","-c",script],env=bad,capture_output=True).returncode,0)
        for bad in ({**env,"RUNNER_TEMP":"relative"},
                    {**env,"GITHUB_WORKSPACE":str(workspace)+"\nBAD=unexpected"}):
            self.assertNotEqual(subprocess.run(["bash","-c",script],env=bad,capture_output=True).returncode,0)

    def test_workflow_only_initial_push_no_secrets_deployment_or_retry(self):
        root=Path(__file__).resolve().parents[2]
        workflow=(root/".github/workflows/diag-api21-googleapis-r32-318.yml").read_text()
        self.assertIn("branches: ["+d.BRANCH+"]",workflow)
        self.assertIn("github.run_attempt == '1'",workflow)
        self.assertIn("contents: read\n  actions: read",workflow)
        self.assertNotIn("workflow_dispatch:",workflow)
        self.assertNotIn("pull_request:",workflow)
        self.assertNotIn("secrets.",workflow)
        self.assertNotIn("continue-on-error:",workflow)
        self.assertEqual(workflow.count('bash "$DIAG_ROOT/device-diag.sh"'),1)
        self.assertEqual(workflow.count("GITHUB_TOKEN: "),1)
        self.assertIn("unset GITHUB_TOKEN GH_TOKEN",workflow)
        self.assertIn('if (( rc != 0 )); then exit "$rc"; fi',workflow)
        self.assertIn('if (( proof != 0 )); then exit "$proof"; fi',workflow)
        self.assertNotIn("/source/pair/",workflow)


if __name__ == "__main__":
    unittest.main()
