"""python3 scripts/dash-core-qa/test_player_evidence.py (Python stdlib and ffmpeg)."""
import copy
import importlib.util
import json
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

HERE = Path(__file__).resolve().parent
def mod(name, path):
    spec = importlib.util.spec_from_file_location(name,path)
    obj = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(obj)
    return obj

marker = mod("markers",HERE/"check-markers.py")
metrics = mod("metrics",HERE/"player-metrics.py")
cache = mod("cache",HERE.parent/"ui/cache-verdict.py")


class DecodedFixture(unittest.TestCase):
    def test_candidate_decodes_and_two_colour_media_is_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp)
            out = subprocess.check_output(["bash",str(HERE/"fixture.sh"),str(path/"candidate")])
            self.assertTrue(re.fullmatch(r"[0-9a-f]{64}",json.loads(out)["video"]["sha256"]))
            # Historical red/green palette with no early/late discriminator, not an edited metadata file.
            old = path/"old.mp4"
            subprocess.run(["ffmpeg","-nostdin","-loglevel","error","-f","lavfi","-i",
                "color=red:s=320x180:r=12:d=12","-vf","drawbox=w=iw:h=ih:color=lime:t=fill:enable='gte(t,4)'",
                "-c:v","libx264","-threads","1","-g","12","-pix_fmt","yuv420p",str(old)],check=True)
            with self.assertRaisesRegex(ValueError,"expected blue"):
                marker.check(old)


def instrument(sdk=28):
    meta = "".join(f"INSTRUMENTATION_STATUS: {k}={v}\n" for k,v in [
        ("class", cache.CLASS), ("test",cache.METHOD), ("numtests","1"), ("current","1")])
    rows = {k:"COMPLETE_HASH" for k in cache.COMPLETE}
    rows.update({"long-270MiB":"PREFIX_ONLY","offline-long":"PIXELS_CLOCK",
                 "dash-cache":"MUX_PIXELS_CLOCK" if sdk>=25 else "NOT_RUN_API_LT25"})
    return meta+f"INSTRUMENTATION_STATUS_CODE: 1\nINSTRUMENTATION_STATUS: cacheRun=candidate:{sdk}\nINSTRUMENTATION_STATUS_CODE: 2\n"+"".join(
        f"INSTRUMENTATION_STATUS: cacheCase={k}:{v}\nINSTRUMENTATION_STATUS_CODE: 2\n"
        for k,v in rows.items())+meta+"INSTRUMENTATION_STATUS_CODE: 0\nINSTRUMENTATION_RESULT: stream=\nOK (1 test)\nINSTRUMENTATION_CODE: -1\n"


class CacheVerdict(unittest.TestCase):
    def test_api19_api21_explicitly_uncovered_and_28_required(self):
        for sdk in (19,21,28):
            row=cache.verdict(instrument(sdk),sdk,"candidate")
            self.assertEqual(row["scenarios"]["long-270MiB"],"PREFIX_ONLY")
            self.assertEqual(row["scenarios"]["dash-cache"],"MUX_PIXELS_CLOCK" if sdk==28 else "NOT_RUN_API_LT25")
        with self.assertRaises(ValueError): cache.verdict(instrument(19),28,"candidate")

    def test_fail_closed(self):
        raw=instrument()
        for old,new in [("cacheRun=candidate:28","cacheRun=baseline:28"),("CODE: 1\n","CODE: -3\n"),("CODE: 0\n","CODE: -2\n"),
                     ("numtests=1","numtests=2"),("CODE: -1\n","CODE: 0\n"),("OK (1 test)","OK (0 tests)"),
                     (cache.METHOD,"anotherMethod"),("long-default:","short-default:"),
                     ("PREFIX_ONLY","COMPLETE_HASH"),("short-default:COMPLETE_HASH","short-default:SKIP")]:
            with self.subTest(old=old,new=new),self.assertRaises(ValueError):
                cache.verdict(raw.replace(old,new,1),28,"candidate")
        with self.assertRaises(ValueError): cache.verdict(raw[:30],28,"candidate")
        with self.assertRaises(ValueError): cache.verdict(raw+raw,28,"candidate")


class MetricReport(unittest.TestCase):
    def setUp(self):
        self.tmp=tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root=Path(self.tmp.name)
        (self.root/"fixture.json").write_text(json.dumps({k:{"sha256":"a"*64} for k in ("video","audio")}))
        for name in ("old","indexed","indexed302","p2","default","p2rapid-6","p2rapid-7"):
            lane=name.split("-")[0]
            (self.root/(name+".txt")).write_text(
                f"PASS DASH-PIXELS lane={lane} api=21 observation=surface-pixel decoder=software fixture=320x180 "
                f"p2WarmFixture={'true' if lane.startswith('p2') else 'false'} "+" ".join(
                f"{k}={320 if k=='clockAdvanceMs' else (-1 if k=='rssBeforeKiB' else 100)}" for k in metrics.KEYS)+"\n")
        self.meta={k:"example" for k in metrics.ENV_KEYS}
    def extract(self,i=1):
        return metrics.extract(self.root,21,"a"*40,f"{i}-1",self.meta)
    def test_missing_duplicate_mislabeled_and_missing_counter_fail(self):
        p=self.root/"old.txt";s=p.read_text()
        for broken in ("",s+s,s.replace("lane=old","lane=p2"),s.replace("procCpuMs=","absent=")):
            p.write_text(broken)
            with self.assertRaises((ValueError,KeyError)): self.extract()
    def test_matched_vs_unknown_profiles(self):
        a=self.extract();b=self.extract(2)
        for field in ("sdk","environment","fixtureSha256"):
            changed=copy.deepcopy(b)
            if field=="sdk": changed[field]=19
            elif field=="environment": changed[field]["renderer"]="another"
            else: changed[field]["video"]="b"*64
            self.assertTrue(all(not c["metrics"] for c in metrics.compare([a],[changed])["comparisons"]))
        b["environment"]=None
        with self.assertRaises(ValueError): metrics.compare([a],[b])
        with self.assertRaises(ValueError): metrics.compare([a],[a])
    def test_repeated_lane_is_one_run_and_missing_rss_is_not_zero(self):
        a,b=([self.extract(i) for i in grp] for grp in (range(1,6),range(6,11)))
        out=metrics.compare(a,b)["comparisons"]
        self.assertEqual(len(out),6)
        for c in out:
            self.assertEqual(c["baselineRuns"],5)
            self.assertEqual(c["metrics"]["startPixelMs"]["delta"],0)
            self.assertNotIn("rssBeforeKiB",c["metrics"])
        self.assertTrue(all(c["status"]=="insufficient_matched_samples" for c in metrics.compare(a[:4],b)["comparisons"]))


if __name__=="__main__": unittest.main()
