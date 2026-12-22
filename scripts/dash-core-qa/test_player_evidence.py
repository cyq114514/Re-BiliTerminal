"""python3 scripts/dash-core-qa/test_player_evidence.py (Python stdlib and ffmpeg)."""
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
    def extract(self):
        return metrics.extract(self.root, 21)

    def test_missing_duplicate_mislabeled_and_missing_counter_fail(self):
        p=self.root/"old.txt";s=p.read_text()
        for broken in ("",s+s,s.replace("lane=old","lane=p2"),s.replace("procCpuMs=","absent=")):
            p.write_text(broken)
            with self.assertRaises((ValueError,KeyError)): self.extract()
    def test_observations_only_no_shas_conclusions_or_comparisons(self):
        report = self.extract()
        self.assertEqual(report["provenance"], "local_files_unattested")
        self.assertEqual(report["job_conclusion"], "not_verified")
        self.assertFalse(report["comparison_eligible"])
        self.assertNotIn("sha", report)
        samples = report["samples"]
        self.assertEqual([s["lane"] for s in samples].count("p2rapid"), 2)
        for s in samples:
            self.assertIsNone(s["values"]["rssBeforeKiB"])
            self.assertEqual(s["values"]["clockAdvanceMs"], 320)


if __name__=="__main__": unittest.main()
