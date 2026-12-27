"""Exercise the same isolated HTTP handler and overlap accounting as the device lane."""
from pathlib import Path
import sys
import tempfile
import threading
import unittest
import json
import struct
from urllib.request import Request, urlopen
sys.path.insert(0,str(Path(__file__).parent))
import fixture
import supply


class SupplyTest(unittest.TestCase):
    def test_body_extents_include_repeated_and_partial_sends(self):
        def row(start,size):
            return dict(route="supply",track="video",part=22,status=206,lo=start,hi=start+99,body_bytes=size)
        rows=[row(20,100),row(40,80),row(115,10),row(170,0),row(400,32)]
        self.assertEqual(supply.measure(rows,"video"),(5,222,85))
        self.assertEqual(supply.measure(rows,"audio"),(0,0,0))
        with self.assertRaises(ValueError):supply.measure([row(0,101)],"video")

    def test_local_range_and_single_gap(self):
        with tempfile.TemporaryDirectory() as td:
            d=Path(td)
            (d/"supply").mkdir()
            data=b"".join(struct.pack(">I4sI",12,b"moof",i) for i in range(96))
            for f in fixture.FILES.values():
                (d/f).write_bytes(data)
                (d/"supply"/f).write_bytes(data)
            trace=d/"trace"
            server=fixture.server(d,0,trace)
            thread=threading.Thread(target=server.serve_forever)
            thread.start()
            try:
                for _ in range(2):
                    req=Request(f"http://127.0.0.1:{server.server_port}/supply/video.mp4",
                                headers={"Range":"bytes=420-455","X-Fixture-Gap":"1"})
                    with urlopen(req,timeout=8) as response:
                        self.assertEqual(response.status,206)
                        self.assertEqual(response.read(),data[420:456])
            finally:
                server.shutdown();server.server_close();thread.join(5)
            rows=[json.loads(row) for row in trace.read_text().splitlines()]
            self.assertEqual([r["gap_ms"] for r in rows],[1400,0])
            self.assertEqual(supply.measure(rows,"video"),(2,72,36))

    def test_bounded_overlap(self):
        supply.check_overlap(5,100,20)
        for args in [(0,0,0),(5,100,21),(5,100,-1)]:
            with self.assertRaises(ValueError):supply.check_overlap(*args)

    def test_sustained_budget_requires_consistent_closed_intervals(self):
        report=("PASS DASH-PIXELS lane=supply api=21 markers=7 audioPeriods=3 "
                "measureStartMs=1000 measureEndMs=43000 supplyStart=8000 supplyEnd=38000 "
                "wallMs=42000 surfaceFrames=100 bufferStarts=1 bufferMs=9000 "
                "openBuffer=false pauseResume=true\nBUFFER 2000 701\nBUFFER 11000 702\n")
        supply.check_playback(report)
        for a,b in [("false","true"),("11000","11001"),("701","702"),("markers=7","markers=3"),
                    ("audioPeriods=3","audioPeriods=1"),("9000","8999"),("1000 ","999 ")]:
            with self.assertRaises(ValueError):supply.check_playback(report.replace(a,b))
        for bad in [report*2,report.replace("43000","43001").replace("42000","42001"),
                    report.replace("9000","9001").replace("11000","11001"),
                    report.replace("Starts=1","Starts=7")+"BUFFER 12000 701\nBUFFER 12000 702\n"*6]:
            with self.assertRaises(ValueError):supply.check_playback(bad)
