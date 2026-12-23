"""Offline host parser tests; device acceptance still requires the matching JUnit APK."""
import importlib.util
from pathlib import Path
import unittest
import subprocess
import tempfile
HERE = Path(__file__).resolve().parent
spec = importlib.util.spec_from_file_location("cache", HERE/"cache-verdict.py")
cache = importlib.util.module_from_spec(spec)
spec.loader.exec_module(cache)


def instrument(sdk=28,suite="candidate"):
    meta = "".join(f"INSTRUMENTATION_STATUS: {k}={v}\n" for k,v in [
        ("class", cache.CLASS), ("test",cache.METHOD), ("numtests","1"), ("current","1")])
    rows = {k:"COMPLETE_HASH" for k in cache.COMPLETE}
    rows.update({"long-270MiB":"PREFIX_ONLY","offline-long":"PIXELS_CLOCK",
                 "dash-cache":"MUX_PIXELS_CLOCK" if sdk>=25 else "NOT_RUN_API_LT25"})
    return meta+f"INSTRUMENTATION_STATUS_CODE: 1\nINSTRUMENTATION_STATUS: cacheRun={suite}:{sdk}\nINSTRUMENTATION_STATUS_CODE: 2\n"+"".join(
        (f"INSTRUMENTATION_STATUS: cacheResume={k}\nINSTRUMENTATION_STATUS_CODE: 2\n"
         if k in cache.NORMAL_RESUME[suite] else "") +
        f"INSTRUMENTATION_STATUS: cacheCase={k}:{v}\nINSTRUMENTATION_STATUS_CODE: 2\n"
        for k,v in rows.items())+meta+"INSTRUMENTATION_STATUS_CODE: 0\nINSTRUMENTATION_RESULT: stream=\nOK (1 test)\nINSTRUMENTATION_CODE: -1\n"


class CacheVerdict(unittest.TestCase):
    def test_real_java_payload_classifier_rejects_false_resume(self):
        src = HERE.parents[1]/"app/src/androidTest/java/com/RobinNotBad/BiliClient/service/CacheRangeEvidence.java"
        cases = [(None,None,"ZERO"),("bytes=0-",None,"ZERO"),("bytes=0-0",None,"PROBE"),
                 ("bytes=17-17",'"orig"',"PROBE"),("bytes=17-",'"orig"',"RESUME"),
                 ("bytes=128-255",'"orig"',"RESUME"),("bytes=17-",None,"INVALID"),
                 ("bytes=17-",'"wrong"',"INVALID"),("bytes=129-",'"orig"',"INVALID"),
                 ("bytes=150-100",'"orig"',"INVALID"),("bytes=0-99999",None,"INVALID"),
                 ("bytes=wrong-",None,"INVALID")]
        import json
        lines = [f'check(CacheRangeEvidence.kind({json.dumps(r)}, {json.dumps(v)}, 128, 500) == Kind.{kind});'
                 for r,v,kind in cases]
        for kind in ["ZERO","PROBE","INVALID","RESUME"]:
            for resume in [True,False]:
                for n in [0,1,2]:
                    want = n>1 and kind==("RESUME" if resume else "ZERO")
                    lines.append(f'check(CacheRangeEvidence.payloadWitness(Kind.{kind}, {str(resume).lower()}, {n}) == {str(want).lower()});')
        # On an ordinary uninterrupted retry the missing suffix must be supplied by actual range
        # bodies. This intentionally does not apply to legitimately discarded bad 206 / changed ETag.
        starts = 'CacheRangeEvidence.NormalResume w = new CacheRangeEvidence.NormalResume(128,500);'
        probes = ('bytes=0-0',None,1)
        good = ('bytes=128-','"orig"',372)
        for rows,want in [([good],True),([probes,good,probes],True),
                ([('bytes=120-299','"orig"',180),('bytes=300-','"orig"',200)],True),
                ([],False),([probes],False),([('bytes=128-','"orig"',0),good],False),
                ([('bytes=128-','"orig"',1),good],False),([('bytes=128-','"orig"',371)],False),
                ([('bytes=128-299','"orig"',180)],False),
                ([('bytes=128-299','"orig"',172),('bytes=301-','"orig"',199)],False),
                ([('bytes=128-','"wrong"',372)],False),([good,(None,None,500)],False),
                ([('bytes=128-','"orig"',16),('bytes=0-',None,500)],False),
                ([('bytes=128-','"orig"',16),('bytes=0-0',None,500),good],False)]:
            lines.append("{"+starts+"".join(
                f'w.record({json.dumps(r)}, {json.dumps(v)}, {n});' for r,v,n in rows)
                +f'check(w.finished() == {str(want).lower()});'+"}")
        with tempfile.TemporaryDirectory() as temp:
            main = Path(temp)/"CacheEvidenceCheck.java"
            main.write_text("package com.RobinNotBad.BiliClient.service;\nimport com.RobinNotBad.BiliClient.service.CacheRangeEvidence.Kind;\n"
                            +"class CacheEvidenceCheck { static void check(boolean b){if(!b) throw new AssertionError();} public static void main(String[] args){\n"
                            +"\n".join(lines)+"\n}}\n")
            subprocess.run(["java","--module","jdk.compiler/com.sun.tools.javac.Main","-d",temp,str(src),str(main)],check=True)
            subprocess.run(["java","-cp",temp,"com.RobinNotBad.BiliClient.service.CacheEvidenceCheck"],check=True)

    def test_api19_api21_explicitly_uncovered_and_28_required(self):
        for sdk in (19,21,28):
            row=cache.verdict(instrument(sdk),sdk,"candidate")
            self.assertEqual(row["scenarios"]["long-270MiB"],"PREFIX_ONLY")
            self.assertEqual(row["scenarios"]["dash-cache"],"MUX_PIXELS_CLOCK" if sdk==28 else "NOT_RUN_API_LT25")
        with self.assertRaises(ValueError): cache.verdict(instrument(19),28,"candidate")

    def test_resume_is_a_separate_witness_only_for_ordinary_unchanged_cases(self):
        for s,names in (("baseline",["long-explicit-on"]),
                        ("candidate",["long-default","long-explicit-on","short-default"])):
            raw = instrument(26,s)
            self.assertEqual(cache.verdict(raw,26,s)["verified_normal_resume"],names)
            needle = f"INSTRUMENTATION_STATUS: cacheResume={names[0]}\nINSTRUMENTATION_STATUS_CODE: 2\n"
            for broken in (raw.replace(needle,""),raw.replace(needle,needle*2),
                           raw.replace(needle,needle.replace(names[0],"long-wrong206"))):
                with self.assertRaises(ValueError): cache.verdict(broken,26,s)

    def test_failure_field_overrides_otherwise_perfect_success_envelope(self):
        raw = instrument()
        for phase in (0,1):
            end = f"INSTRUMENTATION_STATUS_CODE: {phase}\n"
            for field in ("stack","Error","failure","shortMsg","longMsg"):
                item = f"INSTRUMENTATION_STATUS: {field}=synthetic-secret-must-never-appear\n"
                broken = raw.replace(end,item+end,1)
                with self.subTest(phase=phase,field=field):
                    with self.assertRaisesRegex(ValueError,"failure field"): cache.verdict(broken,28,"candidate")
                    self.assertTrue(any("failure-detail-redacted" in l for l in cache.diagnostic(broken)))
                    self.assertFalse(any("synthetic-secret" in l for l in cache.diagnostic(broken)))

    def test_diagnostic_does_not_retain_arbitrary_log_text(self):
        raw = instrument() + "INSTRUMENTATION_STATUS: stack=redact-this-value\nINSTRUMENTATION_STATUS: cacheCase=redact-this-value:bad\n"
        trace = "\n".join(cache.diagnostic(raw))
        self.assertIn("case long-270MiB PREFIX_ONLY",trace)
        self.assertNotIn("redact-this-value",trace)

    def test_fail_closed(self):
        raw=instrument()
        for old,new in [("cacheRun=candidate:28","cacheRun=baseline:28"),("CODE: 1\n","CODE: -3\n"),("CODE: 0\n","CODE: -2\n"),
                     ("numtests=1","numtests=2"),("CODE: -1\n","CODE: 0\n"),("OK (1 test)","OK (0 tests)"),
                     (cache.METHOD,"anotherMethod"),("long-default:","short-default:"),
                     ("PREFIX_ONLY","COMPLETE_HASH"),("short-default:COMPLETE_HASH","short-default:SKIP")]:
            with self.subTest(old=old,new=new),self.assertRaises(ValueError):
                cache.verdict(raw.replace(old,new,1),28,"candidate")
        for broken in ("OK (1 test)\n"+raw.replace("OK (1 test)\n",""),
                       raw.replace("OK (1 test)\n","")+"OK (1 test)\n",
                       raw.replace("INSTRUMENTATION_RESULT: stream=\n",""),
                       raw+"INSTRUMENTATION_STATUS: cacheRun=candidate:28\n"):
            with self.assertRaises(ValueError): cache.verdict(broken,28,"candidate")
        with self.assertRaises(ValueError): cache.verdict(raw[:30],28,"candidate")
        with self.assertRaises(ValueError): cache.verdict(raw+raw,28,"candidate")


if __name__=="__main__": unittest.main()
