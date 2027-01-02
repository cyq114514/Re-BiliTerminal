"""Host controls for the actual Short-video provenance functions (no Android/REST)."""
import copy
import io
import json
import os
from pathlib import Path
import subprocess
import struct
import tempfile
import unittest
from unittest import mock
from urllib import error
import warnings
import zipfile

import pair

D = "a" * 64
B = "b" * 40
H = "c" * 40
M = "d" * 40
T = "e" * 40

def mutate(value, *changes):
    value = copy.deepcopy(value)
    for path, data in changes:
        target = value
        for part in path[:-1]:
            target = target[part]
        target[path[-1]] = data
    return value

def environment():
    return {"GITHUB_ACTIONS": "true", "GITHUB_EVENT_NAME": "pull_request",
            "GITHUB_REPOSITORY": pair.REPO, "GITHUB_REPOSITORY_ID": str(pair.REPO_ID),
            "GITHUB_REF": "refs/pull/335/merge", "GITHUB_SHA": M, "GITHUB_RUN_ID": "1001",
            "GITHUB_RUN_ATTEMPT": "2", "GITHUB_JOB": "first-frame", "PAIR_RESULT": "success",
            "PAIR_PRODUCER_ATTEMPT": "1", "PAIR_ARTIFACT_ID": "2001",
            "PAIR_ARTIFACT_DIGEST": D, "PAIR_SUBJECT_SHA256": D,
            "TEST_API": "19", "CI_EXPECTED_API": "19"}

def event():
    repo = {"id": pair.REPO_ID, "full_name": pair.REPO}
    return {"number": 335, "repository": repo,
            "pull_request": {"number": 335, "base": {"ref": "main", "sha": B, "repo": repo},
                             "head": {"sha": H, "repo": {"id": 999, "full_name": "fork/test"}}}}

def source():
    return pair.source_identity(environment(), event(), [M, T, B + " " + H])

def metadata():
    s, b = source(), pair.binding(environment())
    time = lambda sec: "2026-12-31T01:01:%02dZ" % sec
    artifact = {"id": 2001, "name": b["artifact_name"], "digest": "sha256:" + D,
                "expired": False, "size_in_bytes": 5000, "created_at": time(30),
                "workflow_run": {"id": 1001, "repository_id": pair.REPO_ID,
                                 "head_repository_id": 999, "head_sha": H}}
    workflow = {"id": 1001, "path": pair.WORKFLOW, "name": pair.WORKFLOW_NAME,
                "event": "pull_request", "run_attempt": 2, "head_sha": H,
                "repository": {"id": pair.REPO_ID}, "head_repository": {"id": 999}}
    jobs = {"total_count": 1, "jobs": [{"id": 3001, "name": pair.PRODUCER, "run_id": 1001,
                                       "run_attempt": 1, "workflow_name": pair.WORKFLOW_NAME,
                                       "head_sha": H, "status": "completed", "conclusion": "success",
                                       "started_at": time(10), "completed_at": time(40),
                                       "steps": [{"name": pair.UPLOAD_STEP, "status": "completed",
                                                  "conclusion": "success", "started_at": time(20),
                                                  "completed_at": time(31)}]}]}
    return s, b, artifact, workflow, jobs

def toolchain():
    def pkg(rev):
        return {"revision": rev, "properties_sha256": D}
    return {"agp": "8.10.0", "gradle": "8.14.3", "java_vendor": "Eclipse Adoptium",
            "java_version": "17.0.21", "java_runtime": "17.0.21+2", "compile_sdk": 33,
            "build_tools": "35.0.0",
            "packages": {"platform": pkg("3"), "build_tools": pkg("35.0.0"),
                         "ndk": pkg("27.0.12077973"), "cmake": pkg("3.22.1")}}


def redirect_cli_control(helper_source, mode):
    """Actual frozen `pair.py download` entry, with synthetic service/opener."""
    with tempfile.TemporaryDirectory() as d:
        root=Path(d)
        repo=root/"repo"
        repo.mkdir()
        def git(*args):
            return subprocess.check_output(["git","-C",str(repo),*args],stderr=subprocess.PIPE).decode().strip()
        git("init","-q")
        git("config","user.name","Synthetic")
        git("config","user.email","synthetic@example.invalid")
        for name in pair.RECIPE_PATHS:
            path=repo/name
            path.parent.mkdir(parents=True,exist_ok=True)
            path.write_text("synthetic input "+name+"\n")
        script=repo/"scripts/short-video-ci/pair.py"
        script.write_bytes(Path(helper_source).read_bytes())
        git("add",".")
        git("commit","-qm","base")
        base=git("rev-parse","HEAD")
        git("checkout","-qb","head")
        (repo/"synthetic-head").write_text("head")
        git("add","synthetic-head")
        git("commit","-qm","head")
        head=git("rev-parse","HEAD")
        tree=git("rev-parse","HEAD^{tree}")
        merge=git("commit-tree",tree,"-p",base,"-p",head,"-m","synthetic merge")
        git("checkout","-q","--detach",merge)
        ev=root/"event.json"
        ev.write_text(json.dumps(mutate(event(),(("pull_request","base","sha"),base),
                                       (("pull_request","head","sha"),head))))
        _,_,art,w,jobs=metadata()
        art["workflow_run"]["head_sha"]=head
        w["head_sha"]=head
        jobs["jobs"][0]["head_sha"]=head
        responses=root/"responses.json"
        responses.write_text(json.dumps({
            "/actions/artifacts/2001":art, "/actions/runs/1001":w,
            "/actions/runs/1001/attempts/1/jobs?per_page=100":jobs,
        }))
        touched=root/"storage-touched"
        wrapper=r'''
from pathlib import Path
import http.client, io, json, runpy, sys
from urllib import error,request
script,responses,mode,touched=sys.argv[1:]
fixtures=json.loads(Path(responses).read_text())
base="https://api.github.com/repos/cyq114514/Re-BiliTerminal"
raw_bad="/archive file.zip?sig=SYNTHETIC_NOT_A_CREDENTIAL"
location="https://fixture.blob.core.windows.net"+(
    raw_bad if mode=="malformed" else "/archive.zip?sig=SYNTHETIC_NOT_A_CREDENTIAL")
class Response(io.BytesIO):
    status=200
class FakeOpener:
    def open(self, req, timeout):
        url=req.full_url
        if url.startswith(base):
            suffix=url[len(base):]
            if suffix=="/actions/artifacts/2001/zip":
                raise error.HTTPError(url,302,"redirect",{"Location":location},None)
            return Response(json.dumps(fixtures[suffix]).encode())
        Path(touched).write_text("synthetic storage request")
        assert req.get_header("Authorization") is None
        # Exercise the real urllib/http.client exception (no socket/HTTP).
        selector=req.selector if mode=="malformed" else raw_bad
        http.client.HTTPConnection("fixture.blob.core.windows.net")._validate_path(selector)
        raise AssertionError("synthetic invalid URL should fail")
request.build_opener=lambda *args:FakeOpener()
sys.argv=[script,"download"]
runpy.run_path(script,run_name="__main__")
'''
        env=dict(os.environ,**environment())
        env.update(GITHUB_SHA=merge,GITHUB_EVENT_PATH=str(ev),RUNNER_TEMP=d,
                   GH_TOKEN="SYNTHETIC_TEST_TOKEN")
        result=subprocess.run([os.sys.executable,"-B","-c",wrapper,str(script),
                               str(responses),mode,str(touched)],cwd=repo,env=env,
                              capture_output=True,timeout=15)
        return result.returncode,result.stdout,result.stderr,touched.exists()

class IdentityTests(unittest.TestCase):
    def test_exact_ordered_identity_and_fork_id(self):
        s = source()
        self.assertEqual(s["parents"], [B, H])
        self.assertEqual(s["head_repo_id"], 999)
        self.assertEqual(s["tree"], T)

    def test_environment_mismatch(self):
        for field, val in (("GITHUB_EVENT_NAME", "pull_request_target"), ("GITHUB_REPOSITORY", "fork/test"),
                           ("GITHUB_REPOSITORY_ID", "5"), ("GITHUB_REF", "refs/heads/main"),
                           ("GITHUB_SHA", H), ("GITHUB_RUN_ID", ""), ("GITHUB_ACTIONS", "false")):
            with self.subTest(field=field), self.assertRaises(ValueError):
                pair.source_identity(dict(environment(), **{field: val}), event(), [M, T, B + " " + H])

    def test_base_head_and_tree_mismatch(self):
        for actual in ([M, T, H + " " + B], [M, T, B], [M, T, B + " " + H + " " + M], [M, "x"*40, B + " " + H]):
            with self.subTest(actual=actual), self.assertRaises(ValueError):
                pair.source_identity(environment(), event(), actual)
        for path, val in ((("pull_request", "base", "ref"), "dev"), (("repository","id"), 99),
                          (("pull_request", "base", "repo", "full_name"), "fork/test"),
                          (("pull_request", "head", "repo", "id"), 0)):
            with self.subTest(path=path), self.assertRaises(ValueError):
                pair.source_identity(environment(), mutate(event(), (path, val)), [M, T, B + " " + H])

    def test_real_git_checkout_and_dirty_tree(self):
        # Actual git checkout/readback using disposable host commits.
        with tempfile.TemporaryDirectory() as d:
            root = Path(d)
            def git(*args):
                return subprocess.check_output(["git", "-C", d, *args], stderr=subprocess.PIPE).decode().strip()
            git("init", "-q")
            git("config", "user.name", "Synthetic")
            git("config", "user.email", "synthetic@example.invalid")
            (root / "f").write_text("base")
            git("add", "f")
            git("commit", "-qm", "base")
            base = git("rev-parse", "HEAD")
            git("checkout", "-qb", "other")
            (root / "g").write_text("head")
            git("add", "g")
            git("commit", "-qm", "head")
            head = git("rev-parse", "HEAD")
            tree = git("rev-parse", "HEAD^{tree}")
            merge = git("commit-tree", tree, "-p", base, "-p", head, "-m", "synthetic merge")
            git("checkout", "-q", "--detach", merge)
            e = mutate(event(), (("pull_request","base","sha"), base), (("pull_request","head","sha"), head))
            ev = root / "event.json"
            ev.write_text(json.dumps(e))
            env = dict(environment(), GITHUB_SHA=merge, GITHUB_EVENT_PATH=str(ev))
            self.assertEqual(pair.identity(root, env)["parents"], [base, head])
            # actions/checkout defaults depth=1. The object still contains
            # both parent headers even though pretty %P loses them.
            git("branch", "merge-checkout", merge)
            with tempfile.TemporaryDirectory() as shallow_dir:
                subprocess.check_call(["git","clone","-q","--depth=1","--branch","merge-checkout",
                                       root.as_uri(),shallow_dir],stderr=subprocess.PIPE)
                shallow=Path(shallow_dir)
                pretty=subprocess.check_output(["git","-C",shallow_dir,"show","-s","--format=%P","HEAD"]).strip()
                self.assertEqual(pretty,b"")
                self.assertEqual(pair.identity(shallow,env)["parents"],[base,head])
            (root / "f").write_text("dirty")
            with self.assertRaises(ValueError):
                pair.identity(root, env)
            git("checkout", "--", "f")
            (root / "local.properties").symlink_to(root / "nonexistent")
            with self.assertRaises(ValueError):
                pair.identity(root, env)

    def test_binding_attempt_id_and_success(self):
        for api in ("19", "21", "28"):
            b = pair.binding(dict(environment(), TEST_API=api, CI_EXPECTED_API=api))
            self.assertEqual((b["producer_attempt"], b["device_attempt"], b["artifact_name"]), ("1","2","short-video-pair-1"))
        for field, value in (("PAIR_RESULT", "skipped"), ("PAIR_RESULT","failure"), ("PAIR_RESULT",""),
                             ("PAIR_ARTIFACT_ID",""), ("PAIR_ARTIFACT_ID","1,2"), ("PAIR_ARTIFACT_ID","02001"),
                             ("PAIR_ARTIFACT_ID",str(2**53)), ("PAIR_ARTIFACT_DIGEST","sha256:"+D),
                             ("PAIR_SUBJECT_SHA256",""), ("PAIR_PRODUCER_ATTEMPT","3"),
                             ("GITHUB_RUN_ATTEMPT","0"), ("CI_EXPECTED_API","21"), ("TEST_API","30"),
                             ("GITHUB_JOB","pair")):
            with self.subTest(field=field,value=value), self.assertRaises(ValueError):
                pair.binding(dict(environment(), **{field: value}))

class ServiceTests(unittest.TestCase):
    def test_exact_previous_attempt_in_same_run(self):
        r = pair.service_binding(*metadata())
        self.assertEqual((r["producer_job_id"],r["archive_size"]), (3001,5000))

    def test_missing_stale_wrong_metadata(self):
        controls = {
            2: [("id", 99), ("expired",True), ("digest", "sha256:"+"b"*64), ("size_in_bytes", 0),
                ("name","short-video-pair-2"), ("created_at","2026-12-31T01:01:15Z")],
            3: [("id",99), ("name","wrong"), ("event","workflow_run"), ("head_sha",B),
                ("run_attempt",1), ("path",".github/workflows/ci.yml")],
            4: [("total_count",2), ("jobs",[])],
        }
        for idx, values in controls.items():
            for field,value in values:
                with self.subTest(index=idx,field=field), self.assertRaises(ValueError):
                    args = list(metadata())
                    args[idx][field] = value
                    pair.service_binding(*args)
        for idx, path, value in (
                (2,("workflow_run","id"),99), (2,("workflow_run","head_repository_id"),1),
                (2,("workflow_run","head_sha"),B), (2,("workflow_run","repository_id"),1),
                (3,("repository","id"),1), (3,("head_repository","id"),1),
                (4,("jobs",0,"conclusion"),"failure"), (4,("jobs",0,"run_attempt"),2),
                (4,("jobs",0,"head_sha"),B), (4,("jobs",0,"status"),"in_progress"),
                (4,("jobs",0,"steps",0,"conclusion"),"skipped"),
                (4,("jobs",0,"steps",0,"name"),"wrong upload"),
                (4,("jobs",0,"name"),"first-frame (19)"),
                (4,("jobs",0,"run_id"),99)):
            with self.subTest(path=path), self.assertRaises(ValueError):
                args = list(metadata())
                args[idx] = mutate(args[idx], (path,value))
                pair.service_binding(*args)
        args = list(metadata())
        args[4]["jobs"] *= 2
        args[4]["total_count"] = 2
        with self.assertRaises(ValueError):
            pair.service_binding(*args)

    def test_raw_download_does_not_forward_token_and_rejects_wrong_bytes(self):
        raw = b"synthetic archive data"
        location = "https://teststorage.blob.core.windows.net/signed?sample=opaque"
        class Response(io.BytesIO):
            status = 200
        class FakeOpener:
            def __init__(self, data):
                self.data = data
                self.calls = []
            def open(self, req, timeout):
                self.calls.append(req)
                if len(self.calls) == 1:
                    raise error.HTTPError(req.full_url, 302, "redirect", {"Location":location}, None)
                return Response(self.data)
        for data, good in ((raw,True), (raw+b"x",False), (raw[:-1],False), (raw.replace(b"data",b"xxxx"),False)):
            with self.subTest(data=data), tempfile.TemporaryDirectory() as d:
                api=pair.GitHub("synthetic-test-token")
                api.opener=FakeOpener(data)
                path=Path(d)/"archive.zip"
                if good:
                    api.download("2001",path,len(raw),pair.bytes_hash(raw))
                    self.assertEqual(path.read_bytes(),raw)
                else:
                    with self.assertRaises(ValueError):
                        api.download("2001",path,len(raw),pair.bytes_hash(raw))
                self.assertEqual(api.opener.calls[0].get_header("Authorization"),"Bearer synthetic-test-token")
                self.assertIsNone(api.opener.calls[1].get_header("Authorization"))
                self.assertEqual(api.opener.calls[1].full_url,location)

    def test_storage_and_json_bounds(self):
        for path in ("https://host.blob.core.windows.net/a?key=opaque",
                     "https://results-receiver.actions.githubusercontent.com/zip"):
            self.assertEqual(pair.storage_url(path),path)
        for path in ("http://host.blob.core.windows.net/a", "https://host.blob.core.windows.net.evil.invalid/a",
                     "https://other.invalid/a", "https://name:pw@host.blob.core.windows.net/a",
                     "https://@host.blob.core.windows.net/a",
                     "https://127.0.0.1/a","https://host.blob.core.windows.net:444/a",
                     " https://host.blob.core.windows.net/a","https://host.blob.core.windows.net/a b",
                     "https://host.blob.core.windows.net/a\tq","https://host.blob.core.windows.net/a\nq",
                     "https://host.blob.core.windows.net/a\x00q","https://host.blob.core.windows.net/a\x7fq",
                     "https://host.blob.core.windows.net/a#","https://host.blob.core.windows.net/a\\q"):
            with self.subTest(path=path), self.assertRaises(ValueError):
                pair.storage_url(path)
        for raw in (b'{"a":1,"a":2}',b'{"a":NaN}',b''):
            with self.assertRaises(ValueError):
                pair.read_json(raw)
        self.assertEqual(pair.api_headers("synthetic-test-token")["Authorization"],
                         "Bearer synthetic-test-token")
        for token in ("", "a b", "a\r\nb", "a\x7fb", "aé", "x"*1025):
            with self.subTest(token=token), self.assertRaises(ValueError):
                pair.api_headers(token)

    def test_unapproved_redirect_is_never_followed(self):
        class FakeOpener:
            def __init__(self): self.calls=[]
            def open(self, req, timeout):
                self.calls.append(req)
                raise error.HTTPError(req.full_url,302,"redirect",{"Location":"https://evil.invalid/signed"},None)
        api=pair.GitHub("synthetic-test-token")
        api.opener=FakeOpener()
        with tempfile.TemporaryDirectory() as d, self.assertRaises(ValueError):
            api.download("2001",Path(d)/"archive.zip",3,D)
        self.assertEqual(len(api.opener.calls),1)
        self.assertEqual(api.opener.calls[0].full_url,
                         "https://api.github.com/repos/"+pair.REPO+"/actions/artifacts/2001/zip")

    def test_cli_signed_redirect_error_is_red_without_url_or_token(self):
        for mode in ("malformed","transport"):
            with self.subTest(mode=mode):
                code,stdout,stderr,touched=redirect_cli_control(pair.__file__,mode)
                self.assertNotEqual(code,0)
                self.assertEqual(touched,mode=="transport")
                self.assertEqual(stdout,b"")
                self.assertTrue(stderr.startswith(b"Short-video APK pair verification failed: "))
                for raw in (b"SYNTHETIC_NOT_A_CREDENTIAL",b"SYNTHETIC_TEST_TOKEN",b"Traceback",
                            b"https://fixture.blob.core.windows.net",b"/archive file.zip"):
                    self.assertNotIn(raw,stderr+stdout)

class ArchiveTests(unittest.TestCase):
    def create_pair(self, folder):
        folder.mkdir()
        r, s, env = {"variant":"test-only recipe fixture"}, source(), environment()
        data = {"schema":1,"source":s,"recipe":r,"producer_attempt":"1","toolchain":toolchain(),"apks":{}}
        for name in pair.APKS:
            value = ("test bytes " + name).encode()
            (folder/name).write_bytes(value)
            data["apks"][name]={"sha256":pair.bytes_hash(value),"size":len(value),"certificate_sha256":D,
                                "packaged":{k:{"count":1,"sha256":D} for k in ("resources","native","dex")}}
        raw = pair.canonical(data)
        (folder/"subject.json").write_bytes(raw)
        env["PAIR_SUBJECT_SHA256"] = pair.bytes_hash(raw)
        return s, r, env, data

    def test_exact_raw_zip_and_pair(self):
        with tempfile.TemporaryDirectory() as d:
            root=Path(d)
            s,r,env,data=self.create_pair(root/"pair")
            z=root/"archive.zip"
            with zipfile.ZipFile(z,"w",zipfile.ZIP_DEFLATED) as archive:
                for name in pair.MEMBERS:
                    archive.write(root/"pair"/name,name)
            pair.archive_members(z,root/"fresh",z.stat().st_size,pair.file_hash(z))
            self.assertEqual(pair.verify_subject(root/"fresh",s,r,pair.binding(env)),data)
            with self.assertRaises(ValueError):
                pair.archive_members(z,root/"bad",z.stat().st_size,"f"*64)
            self.assertFalse((root/"bad").exists())

    def test_archive_traversal_duplicates_symlink_missing_extra(self):
        with tempfile.TemporaryDirectory() as d:
            root=Path(d)
            for index, names in enumerate((["subject.json","app-debug.apk"],
                                           ["subject.json","app-debug.apk","app-debug.apk"],
                                           ["subject.json","app-debug.apk","../app-debug-androidTest.apk"],
                                           ["subject.json","app-debug.apk","app-debug-androidTest.apk","extra"])):
                z=root/("bad%d.zip"%index)
                with warnings.catch_warnings(), zipfile.ZipFile(z,"w") as archive:
                    warnings.simplefilter("ignore")
                    for name in names:
                        archive.writestr(name,b"x")
                with self.subTest(names=names), self.assertRaises(ValueError):
                    pair.archive_members(z,root/("unzip%d"%index),z.stat().st_size,pair.file_hash(z))
            z=root/"symlink.zip"
            with zipfile.ZipFile(z,"w") as archive:
                for name in pair.MEMBERS:
                    info=zipfile.ZipInfo(name)
                    info.create_system=3
                    if name == "subject.json": info.external_attr = 0o120777 << 16
                    archive.writestr(info,b"x")
            with self.assertRaises(ValueError):
                pair.archive_members(z,root/"symlink",z.stat().st_size,pair.file_hash(z))

    def test_raw_nul_member_and_dos_directory_flag_rejected(self):
        with tempfile.TemporaryDirectory() as d:
            root=Path(d)
            z=root/"raw-nul.zip"
            with zipfile.ZipFile(z,"w") as archive:
                for name in pair.MEMBERS:
                    archive.writestr("subject.jsonX" if name=="subject.json" else name,b"x")
            raw=z.read_bytes()
            self.assertEqual(raw.count(b"subject.jsonX"),2)
            z.write_bytes(raw.replace(b"subject.jsonX",b"subject.json\x00"))
            with zipfile.ZipFile(z) as archive:
                entry=archive.getinfo("subject.json")
                self.assertEqual(entry.orig_filename,"subject.json\x00")
                self.assertEqual(archive.read(entry),b"x")
            with self.assertRaises(ValueError):
                pair.archive_members(z,root/"nul",z.stat().st_size,pair.file_hash(z))
            self.assertFalse((root/"nul").exists())

            z=root/"dos-directory.zip"
            with zipfile.ZipFile(z,"w") as archive:
                for name in pair.MEMBERS:
                    info=zipfile.ZipInfo(name)
                    info.create_system=0
                    if name=="subject.json": info.external_attr=0x10
                    archive.writestr(info,b"x")
            with zipfile.ZipFile(z) as archive:
                entry=archive.getinfo("subject.json")
                self.assertFalse(entry.is_dir())
                self.assertEqual(entry.external_attr&0x10,0x10)
            with self.assertRaises(ValueError):
                pair.archive_members(z,root/"dos",z.stat().st_size,pair.file_hash(z))
            self.assertFalse((root/"dos").exists())

    def test_archive_oversize_and_claimed_zip_bomb(self):
        with tempfile.TemporaryDirectory() as d:
            root=Path(d)
            z=root/"oversize.zip"
            with zipfile.ZipFile(z,"w",zipfile.ZIP_DEFLATED) as archive:
                for name in pair.MEMBERS:
                    payload = b"x"*(pair.MANIFEST_LIMIT+1) if name=="subject.json" else b"x"
                    archive.writestr(name,payload)
            self.assertLess(z.stat().st_size,pair.MANIFEST_LIMIT)
            with self.assertRaises(ValueError):
                pair.archive_members(z,root/"oversize",z.stat().st_size,pair.file_hash(z))
            # Alter the central-directory size to model a huge inflated APK.
            z=root/"claimed.zip"
            with zipfile.ZipFile(z,"w",zipfile.ZIP_DEFLATED) as archive:
                for name in pair.MEMBERS:
                    archive.writestr(name,b"x")
            raw=bytearray(z.read_bytes())
            off=raw.find(b"PK\x01\x02")
            while off>=0:
                n=struct.unpack_from("<H",raw,off+28)[0]
                if bytes(raw[off+46:off+46+n])==b"app-debug.apk":
                    struct.pack_into("<I",raw,off+24,pair.ENTRY_LIMIT+1)
                    break
                off=raw.find(b"PK\x01\x02",off+4)
            self.assertGreaterEqual(off,0)
            z.write_bytes(raw)
            with self.assertRaises(ValueError):
                pair.archive_members(z,root/"claim",z.stat().st_size,pair.file_hash(z))
            self.assertFalse((root/"claim").exists())

    def test_download_orchestration_exact_service_and_local_archive(self):
        with tempfile.TemporaryDirectory() as d:
            root=Path(d)
            s,r,env,data=self.create_pair(root/"source-pair")
            z=root/"archive.zip"
            with zipfile.ZipFile(z,"w",zipfile.ZIP_DEFLATED) as archive:
                for name in pair.MEMBERS:
                    archive.write(root/"source-pair"/name,name)
            raw=z.read_bytes()
            env.update(PAIR_ARTIFACT_DIGEST=pair.bytes_hash(raw),GH_TOKEN="synthetic-test-token")
            b=pair.binding(env)
            _,_,art,w,jobs=metadata()
            art["digest"]="sha256:"+b["artifact_digest"]
            art["size_in_bytes"]=len(raw)
            calls=[]
            class MockService:
                def __init__(self,token): self.token=token
                def json(self,suffix):
                    calls.append(suffix)
                    return {"/actions/artifacts/2001":art,"/actions/runs/1001":w,
                            "/actions/runs/1001/attempts/1/jobs?per_page=100":jobs}[suffix]
                def download(self,aid,target,size,digest):
                    calls.append("download:"+aid)
                    if self.token!="synthetic-test-token": raise ValueError("unexpected test token")
                    target.write_bytes(raw)
            with mock.patch.object(pair,"GitHub",MockService):
                pair.do_download(root,env,s,r,root/"pair")
            self.assertEqual(calls,["/actions/artifacts/2001","/actions/runs/1001",
                                    "/actions/runs/1001/attempts/1/jobs?per_page=100","download:2001"])
            self.assertEqual(pair.verify_subject(root/"pair",s,r,b),data)
            service=json.loads((root/"short-video-pair-service.json").read_text())
            self.assertEqual(service["archive_size"],len(raw))
            self.assertEqual(service["artifact_digest"],pair.bytes_hash(raw))

    def test_wrong_manifest_identity_and_variant_even_with_new_subject_hash(self):
        with tempfile.TemporaryDirectory() as d:
            folder=Path(d)/"pair"
            s,r,env,data=self.create_pair(folder)
            for path, val in ((("source","merge"),H),(("source","tree"),B),(("source","run"),"1002"),
                              (("source","base"),H),(("source","head_repo_id"),88),
                              (("producer_attempt",),"2"),(("recipe","variant"),"release"),
                              (("toolchain","agp"),"other"),(("toolchain","packages","ndk","revision"),"28.0.0"),
                              (("apks","app-debug.apk","sha256"),"b"*64)):
                new=pair.canonical(mutate(data,(path,val)))
                (folder/"subject.json").write_bytes(new)
                with self.subTest(path=path), self.assertRaises(ValueError):
                    pair.verify_subject(folder,s,r,pair.binding(dict(env,PAIR_SUBJECT_SHA256=pair.bytes_hash(new))))
            (folder/"subject.json").write_bytes(pair.canonical(data))
            (folder/"app-debug.apk").write_bytes(b"corrupt")
            with self.assertRaises(ValueError):
                pair.verify_subject(folder,s,r,pair.binding(env))

    def test_stage_requires_receipt_and_actual_package_inspection(self):
        with tempfile.TemporaryDirectory() as d:
            root=Path(d)
            folder=root/"pair"
            s,r,env,data=self.create_pair(folder)
            with self.assertRaises(ValueError):
                pair.do_stage(root,env,s,r,folder)
            service = {**pair.binding(env),"producer_job_id":3001,"archive_size":5000}
            (root/"short-video-pair-service.json").write_bytes(pair.canonical(service))
            # Host fixture is not an Android APK. Only the external Android SDK
            # tooling/actual checkout functions are substituted here; stage
            # still verifies subject/member files and performs real staging.
            with mock.patch.object(pair,"sdk_root"), mock.patch.object(pair,"inspect_apks",return_value={}), \
                 self.assertRaises(ValueError):
                pair.do_stage(root,env,s,r,folder)
            self.assertFalse((root/pair.APKS["app-debug.apk"]).exists())
            with mock.patch.object(pair,"sdk_root"), mock.patch.object(pair,"inspect_apks",return_value=data["apks"]), \
                 mock.patch.object(pair,"identity",return_value=s), mock.patch.object(pair,"recipe",return_value=r):
                pair.do_stage(root,env,s,r,folder)
            receipt=root/"short-result-pair-apk-sha256.txt"
            self.assertEqual(receipt.read_text().splitlines(),
                             ["%s  %s"%(data["apks"][name]["sha256"],rel) for name,rel in pair.APKS.items()])
            for name,rel in pair.APKS.items():
                self.assertEqual(pair.file_hash(root/rel),data["apks"][name]["sha256"])

class ApkControls(unittest.TestCase):
    def xml(self,is_test):
        suffix=".test" if is_test else ""
        instrument=('<instrumentation android:name="%s" android:targetPackage="%s"/>'%(pair.RUNNER,pair.APP)) if is_test else ""
        return ('<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="%s%s">'
                '<uses-sdk android:minSdkVersion="19" android:targetSdkVersion="26"/>'
                '<application android:debuggable="true"/>%s</manifest>'%(pair.APP,suffix,instrument)).encode()

    def test_manifest_and_signer_strict(self):
        pair.apk_manifest(self.xml(False),False)
        pair.apk_manifest(self.xml(True),True)
        for src, old, new, test in (
                (self.xml(False),b'debuggable="true"',b'debuggable="false"',False),
                (self.xml(False),b'minSdkVersion="19"',b'minSdkVersion="21"',False),
                (self.xml(True),pair.RUNNER.encode(),b'androidx.test.runner.AndroidJUnitRunner',True),
                (self.xml(True),b'targetPackage="'+pair.APP.encode()+b'"',b'targetPackage="wrong"',True)):
            with self.subTest(old=old), self.assertRaises(ValueError):
                pair.apk_manifest(src.replace(old,new),test)
        sig=("Verifies\nVerified using v1 scheme (JAR signing): true\nNumber of signers: 1\n"
             "Signer #1 certificate SHA-256 digest: "+D+"\n").encode()
        self.assertEqual(pair.signing_receipt(sig),D)
        for broken in (sig.replace(b"true",b"false"),sig.replace(b"signers: 1",b"signers: 2"),
                       sig+("Signer #2 certificate SHA-256 digest: "+D+"\n").encode()):
            with self.assertRaises(ValueError):
                pair.signing_receipt(broken)

    def test_packaged_actual_member_hashes(self):
        with tempfile.TemporaryDirectory() as d:
            def make(name, resource, drop=False, extra=False):
                path=Path(d)/name
                with zipfile.ZipFile(path,"w") as z:
                    for n,v in (("AndroidManifest.xml",b"manifest"),("classes.dex",b"dex"),
                                ("resources.arsc",resource),("assets/generated.txt",b"generated")):
                        z.writestr(n,v)
                    for abi in pair.ABIS:
                        for lib in ("ffmpeg","sdl","player"):
                            if drop and abi=="x86" and lib=="player": continue
                            z.writestr("lib/%s/libijk%s.so"%(abi,lib),b"binary fixture")
                    if extra: z.writestr("lib/arm64-v8a/libx.so",b"x")
                return path
            a=pair.package_members(make("a.apk",b"resource1"),False)
            b=pair.package_members(make("b.apk",b"resource2"),False)
            self.assertNotEqual(a["resources"]["sha256"],b["resources"]["sha256"])
            self.assertEqual(a["native"],b["native"])
            for kwargs in ({"drop":True},{"extra":True}):
                with self.assertRaises(ValueError):
                    pair.package_members(make("bad.apk",b"res",**kwargs),False)

    def test_raw_nul_apk_member_rejected(self):
        with tempfile.TemporaryDirectory() as d:
            z=Path(d)/"synthetic.apk"
            with zipfile.ZipFile(z,"w") as archive:
                archive.writestr("AndroidManifest.xmlX",b"manifest")
                archive.writestr("classes.dex",b"dex")
            raw=z.read_bytes()
            self.assertEqual(raw.count(b"AndroidManifest.xmlX"),2)
            z.write_bytes(raw.replace(b"AndroidManifest.xmlX",b"AndroidManifest.xml\x00"))
            with zipfile.ZipFile(z) as archive:
                entry=archive.getinfo("AndroidManifest.xml")
                self.assertEqual(entry.orig_filename,"AndroidManifest.xml\x00")
                self.assertEqual(archive.read(entry),b"manifest")
            with self.assertRaises(ValueError):
                pair.package_members(z,True)

    def test_selected_toolchain_and_native_cache(self):
        with tempfile.TemporaryDirectory() as d:
            root=Path(d)
            sdk=root/"sdk"
            tc=toolchain()
            raw={k:v for k,v in tc.items() if k!="packages"}
            receipt=root/"gradle.json"
            receipt.write_text(json.dumps(raw))
            for kind,version,rev in (("platforms","android-33","3"),("build-tools","35.0.0","35.0.0"),
                                     ("ndk","27.0.12077973","27.0.12077973"),
                                     ("cmake","3.22.1","3.22.1")):
                p=sdk/kind/version/"source.properties"
                p.parent.mkdir(parents=True)
                p.write_text("Pkg.Revision = "+rev+"\n")
            for abi in pair.ABIS:
                cache=root/"app/.cxx/Debug/123"/abi/"CMakeCache.txt"
                cache.parent.mkdir(parents=True)
                cache.write_text("ANDROID_NDK:UNINITIALIZED=%s\nCMAKE_COMMAND:INTERNAL=%s\n"%
                                 (sdk/"ndk/27.0.12077973",sdk/"cmake/3.22.1/bin/cmake"))
            result=pair.observed_toolchain(root,receipt,sdk)
            self.assertEqual(result["packages"]["ndk"]["revision"],"27.0.12077973")
            # Actual expected inspector directory and executable presence;
            # a different installed Build Tools revision may not substitute.
            analyzer=sdk/"cmdline-tools/latest/bin/apkanalyzer"
            analyzer.parent.mkdir(parents=True)
            analyzer.write_text("synthetic")
            analyzer.chmod(0o755)
            signer=sdk/"build-tools/35.0.0/apksigner"
            signer.write_text("synthetic")
            signer.chmod(0o755)
            self.assertEqual(pair.inspector_tools(sdk,result),(analyzer,signer))
            (sdk/"build-tools/35.0.0/source.properties").write_text("Pkg.Revision = 35.0.1\n")
            with self.assertRaises(ValueError):
                pair.inspector_tools(sdk,result)
            (root/"app/.cxx/Debug/123/x86/CMakeCache.txt").unlink()
            with self.assertRaises(ValueError):
                pair.observed_toolchain(root,receipt,sdk)


def disposable_signer_env(root):
    repo, temp = root / "repo", root / "runner-temp"
    repo.mkdir()
    temp.mkdir()
    env = dict(environment(), GITHUB_JOB="pair", RUNNER_TEMP=str(temp),
               ANDROID_USER_HOME=str(temp/"short-video-debug-home"),
               GITHUB_OUTPUT=str(temp/"step-output"))
    return repo,temp,env

def write_selected_debug_receipt(home, **changes):
    selection = {"schema":1,"build_type":"debug","config":"debug","alias":"AndroidDebugKey",
                 "store_file":str(home/"debug.keystore"),"key_absent_before_build":True}
    selection.update(changes)
    path=home/"selected-debug-signer.json"
    path.write_bytes(pair.canonical(selection))
    path.chmod(0o600)
    return path

def synthetic_debug_public_key(home):
    """Generate only a disposable test key; export only its public certificate."""
    key=home/"debug.keystore"
    result=subprocess.run(["keytool","-genkeypair","-alias","androiddebugkey","-keystore",str(key),
                           "-storetype","PKCS12","-storepass","android","-keypass","android",
                           "-dname","CN=Android Debug,O=Android,C=US","-keyalg","RSA","-keysize","2048",
                           "-validity","1","-noprompt"],capture_output=True,timeout=60)
    if result.returncode != 0:
        raise AssertionError("synthetic debug key generation failed")
    result=subprocess.run(["keytool","-exportcert","-alias","androiddebugkey","-keystore",str(key),
                           "-storepass","android"],capture_output=True,timeout=30)
    if result.returncode != 0 or not result.stdout:
        raise AssertionError("synthetic public certificate export failed")
    return pair.bytes_hash(result.stdout)

class DebugSignerControls(unittest.TestCase):
    def test_fresh_private_debug_home_and_reject_existing_or_outside(self):
        with tempfile.TemporaryDirectory() as d:
            root=Path(d).resolve()
            repo,temp,env=disposable_signer_env(root)
            pair.prepare_debug_home(repo,env)
            home=Path(env["ANDROID_USER_HOME"])
            self.assertEqual(home.stat().st_mode&0o777,0o700)
            self.assertFalse((home/"debug.keystore").exists())
            with self.assertRaises(ValueError):
                pair.prepare_debug_home(repo,env)
            home.rmdir()
            destination=root/"outside"
            destination.mkdir()
            home.symlink_to(destination,target_is_directory=True)
            with self.assertRaises(ValueError):
                pair.prepare_debug_home(repo,env)
            home.unlink()
            with self.assertRaises(ValueError):
                pair.prepare_debug_home(repo,dict(env,ANDROID_USER_HOME=str(destination)))
            alias=root/"temp-alias"
            alias.symlink_to(temp,target_is_directory=True)
            with self.assertRaises(ValueError):
                pair.prepare_debug_home(repo,dict(env,RUNNER_TEMP=str(alias),
                    ANDROID_USER_HOME=str(alias/"short-video-debug-home")))
            repo_temp=repo/"temp"
            repo_temp.mkdir()
            with self.assertRaises(ValueError):
                pair.prepare_debug_home(repo,dict(env,RUNNER_TEMP=str(repo_temp),
                    ANDROID_USER_HOME=str(repo_temp/"short-video-debug-home")))
            home.write_text("preexisting")
            with self.assertRaises(ValueError):
                pair.prepare_debug_home(repo,env)

    def test_selected_actual_public_cert_and_build_subject_only(self):
        with tempfile.TemporaryDirectory() as d:
            root=Path(d).resolve()
            repo,temp,env=disposable_signer_env(root)
            pair.prepare_debug_home(repo,env)
            home=Path(env["ANDROID_USER_HOME"])
            self.assertFalse((home/"debug.keystore").exists())
            receipt=write_selected_debug_receipt(home)
            expected=synthetic_debug_public_key(home)
            self.assertEqual(pair.selected_debug_certificate(repo,env),expected)
            # Host fixtures are NOT Android APKs. Only actual APK inspectors
            # and checkout/toolchain are mocked; genuine public-key export,
            # source selection, both hashes, subject files and outputs execute.
            apks={}
            for name,relative in pair.APKS.items():
                apk=repo/relative
                apk.parent.mkdir(parents=True)
                apk.write_bytes(("synthetic apk "+name).encode())
                apks[name]={"sha256":pair.file_hash(apk),"size":apk.stat().st_size,
                            "certificate_sha256":expected,
                            "packaged":{k:{"count":1,"sha256":D} for k in ("resources","native","dex")}}
            with mock.patch.object(pair,"sdk_root"), mock.patch.object(pair,"observed_toolchain",return_value=toolchain()), \
                 mock.patch.object(pair,"inspect_apks",return_value=apks), \
                 mock.patch.object(pair,"identity",return_value=source()), \
                 mock.patch.object(pair,"recipe",return_value=pair.RECIPE):
                env["SHORT_PAIR_TOOLCHAIN"]=str(temp/"synthetic-toolchain")
                pair.do_build(repo,env,source(),pair.RECIPE,temp/"short-video-pair")
            folder=temp/"short-video-pair"
            data=pair.read_json((folder/"subject.json").read_bytes())
            self.assertEqual(set(p.name for p in folder.iterdir()),pair.MEMBERS)
            self.assertEqual(data["apks"],apks)
            raw=(folder/"subject.json").read_bytes()
            for forbidden in (str(home).encode(),b"AndroidDebugKey",b"selected-debug-signer.json",b"debug.keystore"):
                self.assertNotIn(forbidden,raw)
            self.assertTrue(receipt.exists())
            self.assertEqual(data["recipe"]["debug_home"],"fresh-producer-runner-temp-android-user-home")
            self.assertIn("subject_sha256="+pair.bytes_hash(raw),Path(env["GITHUB_OUTPUT"]).read_text())
            for name in pair.APKS:
                wrong=mutate(apks,((name,"certificate_sha256"),"f"*64))
                with self.subTest(name=name),self.assertRaises(ValueError):
                    pair.verify_selected_debug_signer(repo,env,wrong)

    def test_wrong_selection_rejected_before_public_key_export(self):
        with tempfile.TemporaryDirectory() as d:
            root=Path(d).resolve()
            repo,temp,env=disposable_signer_env(root)
            pair.prepare_debug_home(repo,env)
            home=Path(env["ANDROID_USER_HOME"])
            (home/"debug.keystore").write_bytes(b"synthetic non-key placeholder")
            with mock.patch.object(pair,"run") as call:
                with self.assertRaises(ValueError):
                    pair.selected_debug_certificate(repo,env)
                for changes in ({"schema":True},{"config":"release"},{"build_type":"release"},
                                {"alias":"release"},{"alias":"AndroidDebugKey"},
                                {"store_file":str(root/"other"/"debug.keystore")},
                                {"key_absent_before_build":False},{"extra":"not allowed"}):
                    write_selected_debug_receipt(home,**changes)
                    with self.subTest(changes=changes),self.assertRaises(ValueError):
                        pair.selected_debug_certificate(repo,env)
                call.assert_not_called()

    def test_public_export_error_or_source_change_is_fixed_red(self):
        with tempfile.TemporaryDirectory() as d:
            root=Path(d).resolve()
            repo,temp,env=disposable_signer_env(root)
            pair.prepare_debug_home(repo,env)
            home=Path(env["ANDROID_USER_HOME"])
            write_selected_debug_receipt(home)
            key=home/"debug.keystore"
            key.write_bytes(b"synthetic placeholder")
            with mock.patch.object(pair,"run",side_effect=RuntimeError("SYNTHETIC_PRIVATE_DETAIL")):
                with self.assertRaisesRegex(pair.PairError,"public certificate export failed") as caught:
                    pair.selected_debug_certificate(repo,env)
                self.assertNotIn("SYNTHETIC_PRIVATE_DETAIL",str(caught.exception))
            def change(*args,**kwargs):
                key.write_bytes(b"changed synthetic placeholder")
                return b"synthetic public bytes"
            with mock.patch.object(pair,"run",side_effect=change):
                with self.assertRaisesRegex(pair.PairError,"source changed"):
                    pair.selected_debug_certificate(repo,env)

    def test_nonregular_or_linked_debug_files_never_export(self):
        with tempfile.TemporaryDirectory() as d:
            root=Path(d).resolve()
            repo,temp,env=disposable_signer_env(root)
            pair.prepare_debug_home(repo,env)
            home=Path(env["ANDROID_USER_HOME"])
            receipt=write_selected_debug_receipt(home)
            key=home/"debug.keystore"
            outside=root/"outside"
            outside.write_bytes(b"synthetic placeholder")
            with mock.patch.object(pair,"run") as call:
                with self.assertRaises(ValueError):
                    pair.selected_debug_certificate(repo,env)
                key.symlink_to(outside)
                with self.assertRaises(ValueError):
                    pair.selected_debug_certificate(repo,env)
                key.unlink()
                os.link(outside,key)
                with self.assertRaises(ValueError):
                    pair.selected_debug_certificate(repo,env)
                key.unlink()
                key.mkdir()
                with self.assertRaises(ValueError):
                    pair.selected_debug_certificate(repo,env)
                key.rmdir()
                key.write_bytes(b"synthetic placeholder")
                key.chmod(0o666)
                with self.assertRaises(ValueError):
                    pair.selected_debug_certificate(repo,env)
                key.chmod(0o600)
                receipt.chmod(0o644)
                with self.assertRaises(ValueError):
                    pair.selected_debug_certificate(repo,env)
                receipt.unlink()
                receipt.symlink_to(outside)
                with self.assertRaises(ValueError):
                    pair.selected_debug_certificate(repo,env)
                call.assert_not_called()

class WorkflowContract(unittest.TestCase):
    def assert_exact_device_tail(self, tail):
        # Independently lock the complete new tail, the single approved API19
        # acknowledgement extension, and the reconstructed pre-extension
        # device gate. Changing the complete fingerprint alone must not
        # silently accept a removed or weakened pre-existing proof.
        line = '          cmp "$RUNNER_TEMP/short-result-pair-apk-sha256.txt" "$prefix-apk-sha256.txt"\n'
        self.assertEqual(tail.count(line),1)
        normalized = tail.replace(line,"",1)
        self.assertEqual(pair.bytes_hash(normalized.encode()),
                         "3dfeb179b2aa694660fbe712bd8d0503ba0c545ff8ab53a0375d6b2f3393e8c9")
        self.assert_original_device_tail(normalized)

    def assert_original_device_tail(self, normalized):
        setup = ('            acore_args=()\n'
                 '            if [[ "$TEST_API" == 19 ]]; then acore_args=(-e offline-acore-ack fenced-api19-entry); fi\n')
        arg = ' "${acore_args[@]}"'
        begin = '            # Separate first observed foreign crash frame, never a replacement\n'
        end = '            # Both shape jobs and the final API21 aggregation use the same strict\n'
        self.assertEqual(normalized.count(setup),1)
        self.assertEqual(normalized.count(arg),1)
        self.assertEqual(normalized.count(begin),1)
        self.assertEqual(normalized.count(end),1)
        first,last=normalized.index(begin),normalized.index(end)
        self.assertLess(first,last)
        extension=normalized[first:last]
        self.assertEqual(pair.bytes_hash(extension.encode()),
                         "dcab5bbab4ff67104e70272e9eb94d5a183de77c575fd4ffced0dbe87f6df08d")
        # Remove only the independently fingerprinted extension and the
        # literal scoped argument/setup. The original fixture, terminal,
        # privacy, hidden/cover proof, API21 aggregation and three guest
        # commands must still match their original full-byte contract.
        old=normalized.replace(extension,"",1).replace(setup,"",1).replace(arg,"",1)
        self.assertEqual(pair.bytes_hash(old.encode()),
                         "e5700964fcdfacec076f206afac8f112598d80819c1119688dac8d8463172c1f")

    def test_exact_old_device_gate_and_three_independent_lanes(self):
        text=(pair.ROOT/pair.WORKFLOW).read_text()
        producer, consumer = text.split("\n  first-frame:\n")
        self.assertEqual(text.count(":app:assembleDebug :app:assembleDebugAndroidTest"),1)
        self.assertEqual(producer.count("cache: gradle"),1)
        self.assertIn("matrix:\n        api: [19, 21, 28]",consumer)
        self.assertIn("fail-fast: false",consumer)
        self.assertIn("timeout-minutes: 40",consumer)
        self.assertIn("needs: pair",consumer)
        self.assertIn("if: ${{ !cancelled() }}",consumer)
        self.assertIn('run: test "$PAIR_RESULT" = success',consumer)
        self.assertNotIn(":app:assembleDebug",consumer)
        self.assertIn("actions: read",consumer)
        self.assertNotIn("actions: read",producer)
        self.assertEqual(text.count("GH_TOKEN:"),1)
        self.assertIn("overwrite: false",producer)
        self.assertIn("if-no-files-found: error",producer)
        self.assertIn('export ANDROID_USER_HOME="$RUNNER_TEMP/short-video-debug-home"',producer)
        self.assertLess(producer.index("bash scripts/ci-prepare-sdk.sh"),producer.index("prepare-debug-home"))
        self.assertLess(producer.index("prepare-debug-home"),producer.index("./gradlew"))
        self.assertNotIn("ANDROID_USER_HOME",consumer)
        self.assertIn("short-video-pair/",producer)
        observer=(pair.ROOT/"scripts/short-video-ci/record-toolchain.gradle").read_text()
        self.assertIn("android.buildTypes.getByName('debug').signingConfig",observer)
        self.assertIn("selected.storeFile?.absoluteFile != expected.absoluteFile",observer)
        self.assertIn("Files.exists(expected.toPath(), LinkOption.NOFOLLOW_LINKS)",observer)
        self.assertNotIn("storePassword",observer)
        self.assertNotIn("keyPassword",observer)
        tail=consumer[consumer.index("      - name: Prepare anonymous local fixture\n"):]
        self.assert_exact_device_tail(tail)
        # Exact old inventory snippet from 02c3ae43: one build step expanded
        # once per old matrix row. The original complete tail is pinned above.
        import re
        old_inventory = ("    strategy:\n      fail-fast: false\n      matrix:\n"
                         "        api: [19, 21, 28]\n"
                         "      - name: Assemble unsigned Debug and legacy instrumentation\n"
                         "        run: bash scripts/ci-prepare-sdk.sh && ./gradlew -PkitkatWatchUiTest "
                         ":app:assembleDebug :app:assembleDebugAndroidTest\n")
        rows = re.search(r"api: \[([0-9, ]+)\]",old_inventory)[1].split(",")
        count = old_inventory.count(":app:assembleDebug :app:assembleDebugAndroidTest")
        self.assertEqual(len(rows)*count,3)
        self.assertEqual(producer.count(":app:assembleDebug :app:assembleDebugAndroidTest"),1)

    def test_device_tail_rejects_old_gate_or_acore_scope_drift(self):
        text=(pair.ROOT/pair.WORKFLOW).read_text()
        tail=text[text.index("      - name: Prepare anonymous local fixture\n"):]
        mutations=(
            ('acore_args=(-e offline-acore-ack fenced-api19-entry)',
             'acore_args=(-e offline-acore-ack any-guest)'),
            ('if [[ "$TEST_API" == 19 ]]; then acore_args=', 'if [[ "$TEST_API" != 19 ]]; then acore_args='),
            (' "${acore_args[@]}"', ''),
            ('verify_offline_acore_receipt.py "$out" "$TEST_API" "$terminal_pass" "$acore_png"; then failed=1',
             'verify_offline_acore_receipt.py "$out" "$TEST_API" "$terminal_pass" "$acore_png"; then failed=0'),
            ('elif [[ "$presence" != RB_ACORE_FILE=0 ]]; then failed=1',
             'elif [[ "$presence" != RB_ACORE_FILE=0 ]]; then failed=0'),
            ('verify_short_hidden_receipts.py "$out"; then failed=1',
             'verify_short_hidden_receipts.py "$out"; then failed=0'),
            ('offline_log_finish "$RUNNER_TEMP/short-result-offline-$shape-path-audit.json" || audit=$?',
             'offline_log_finish "$RUNNER_TEMP/short-result-offline-$shape-path-audit.json" || audit=0'),
            ('timeout 180 adb shell am instrument -w -r -e suite offline-cache-feed',
             'timeout 181 adb shell am instrument -w -r -e suite offline-cache-feed'),
            ('test "$failed" = 0', 'true'),
            ('cmp "$RUNNER_TEMP/short-result-pair-apk-sha256.txt" "$prefix-apk-sha256.txt"',
             'echo "$RUNNER_TEMP/short-result-pair-apk-sha256.txt" "$prefix-apk-sha256.txt"'),
        )
        pair_binding='          cmp "$RUNNER_TEMP/short-result-pair-apk-sha256.txt" "$prefix-apk-sha256.txt"\n'
        for old,new in mutations:
            with self.subTest(old=old):
                self.assertIn(old,tail)
                changed=tail.replace(old,new,1)
                with self.assertRaises(AssertionError):
                    self.assert_exact_device_tail(changed)
                # Re-check the original gate independently even if someone
                # re-pins the complete-new-tail hash without auditing the old.
                if pair_binding in changed:
                    with self.assertRaises(AssertionError):
                        self.assert_original_device_tail(changed.replace(pair_binding,"",1))

if __name__ == "__main__":
    unittest.main()
