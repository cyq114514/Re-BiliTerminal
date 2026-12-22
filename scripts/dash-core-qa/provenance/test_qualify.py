"""Synthetic transport/fixture receipts only; no service or production attestation."""
from dataclasses import replace
from hashlib import sha256
from io import BytesIO
import json
import unittest
from zipfile import ZipFile
from qualify import CORE, PROFILE, PlatformReceipt, REPO, WORKFLOW, describe, receipt_and_manifest


def data(run=1,sha="b"*40,api=21,mutate=None,profile=None,attempt=1):
    profile = profile or {k:"pinned-"+k+"-v7" for k in PROFILE}
    fixture={"audio":"a"*64,"video":"c"*64}
    m=dict(schema=1,repo_id=101,workflow_id=22,run=run,attempt=attempt,job=run*10, sdk=api,
           head_sha=sha,tested_sha=sha,tested_base="a"*40,protocol="f"*64,profile=profile,fixture=fixture)
    def line(lane):
        return f"PASS DASH-PIXELS lane={lane} api={api} decoder=software observation=surface-pixel fixture=320x180 p2WarmFixture=false clockAdvanceMs=300 prepareMs=4 startPixelMs=8 seekPixelMs=13\n"
    files={k+".txt":line(k) for k in CORE}
    if api>19:files.update({"p2rapid-6.txt":line("p2rapid"),"p2rapid-7.txt":line("p2rapid")})
    files["fixture.json"]=json.dumps({k:{"sha256":v} for k,v in fixture.items()})
    files["platform-manifest-v1.json"]=json.dumps(m)
    if mutate:mutate(files)
    b=BytesIO()
    with ZipFile(b,"w") as z:
        for k,v in files.items():z.writestr(k,v)
    raw=b.getvalue()
    r=PlatformReceipt(REPO,101,WORKFLOW,22,run,attempt,run*10,512,api,"success",sha,sha,"a"*40,
                      profile,"f"*64,fixture,f"dash-core-api-{api}-r{run}-a{attempt}",
                      "sha256:"+sha256(raw).hexdigest(),True,True)
    return r,raw


class PrototypeTests(unittest.TestCase):
    def test_join_and_independent_sample_unit(self):
        r,b=data()
        self.assertEqual(len(receipt_and_manifest(r,b)),6)
        l=[data(i) for i in range(1,6)]
        other=[data(i,sha="7"*40) for i in range(6,11)]
        hits=describe(l,other)
        self.assertTrue(all(h["baseline_n"]==5 and h["candidate_n"]==5 and h["status"]=="descriptive_only" for h in hits))
        self.assertEqual(len([h for h in hits if h["lane"]=="p2rapid"]),1)

    def test_digest_tamper_checked_before_unzipping(self):
        r,b=data()
        with self.assertRaisesRegex(ValueError,"digest"):receipt_and_manifest(r,b+b"changed")

    def test_historical_or_wrong_job_checkout_scope_and_terminal_fail_closed(self):
        r,b=data()
        for field,value in {"artifact_name":"dash-core-api-21","head_sha":"d"*40,
                "tested_sha":"3"*40,"tested_base":"0"*40,"attempt":5,"job":92,
                "workflow_id":23,"repo":"wrong","conclusion":"cancelled","merge_verified":False,
                "job_owns_artifact":False}.items():
            with self.subTest(field=field),self.assertRaises(ValueError):
                receipt_and_manifest(replace(r,**{field:value}),b)

    def test_missing_duplicate_wrong_lane_or_fixture(self):
        for change in [lambda f:f.pop("p2rapid-7.txt"),lambda f:f.update({"old.txt":f["old.txt"]*2}),
                       lambda f:f.update({"old.txt":f["default.txt"]}),
                       lambda f:f.update({"fixture.json":json.dumps({"audio":{"sha256":"b"*64},"video":{"sha256":"c"*64}})}),
                       lambda f:f.pop("platform-manifest-v1.json")]:
            with self.subTest(case=change),self.assertRaises(ValueError):
                receipt_and_manifest(*data(mutate=change))

    def test_same_run_reattempt_cannot_add_a_sample(self):
        with self.assertRaisesRegex(ValueError,"retry"):
            describe([data(1)], [data(1,attempt=2)])

    def test_profile_or_population_mismatch_not_compared(self):
        a=data();profile=dict(a[0].image_profile,renderer="different-renderer")
        rows=describe([a],[data(2,profile=profile)])
        self.assertTrue(all("metrics" not in h and h["status"]=="insufficient_matched_runs" for h in rows))
        with self.assertRaises(ValueError):describe([data(1),data(2,sha="1"*40)],[data(3)])
        with self.assertRaises(ValueError):receipt_and_manifest(*data(profile=dict(profile,renderer="unknown")))


if __name__=="__main__": unittest.main()
