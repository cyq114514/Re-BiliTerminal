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
