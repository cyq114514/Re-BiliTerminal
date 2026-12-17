"""Run on a fixture-only on-device ZIP before uploading it to CI artifacts."""
import csv
import io
import json
from pathlib import PurePosixPath
import re
import sys
from collections import defaultdict
from zipfile import ZipFile

REQUIRED = {
    "device_info.json", "api_requests.jsonl", "dash_streams.json", "player.log",
    "native.log", "performance.csv", "av_sync.csv", "crash.log",
    "timeline.jsonl", "summary.json",
}
SENSITIVE = re.compile(
    r"(?i)SESSDATA\s*[=:]|bili_jct\s*[=:]|(?:access_token|refresh_token)"
    r"[\x22']?\s*[:=]\s*[\x22']?[A-Za-z0-9_%-]{8,}|Bearer\s+[A-Za-z0-9_.%-]{8,}"
    r"|(?:[?&])(?:w_rid|upsig|token|sessdata)=|fixture-secret|DO_NOT_EXPORT_TEST_SENTINEL_C941B"
)
session_files = defaultdict(set)
events = 0
with ZipFile(sys.argv[1]) as archive:
    infos = [i for i in archive.infolist() if not i.is_dir()]
    assert 0 < len(infos) < 5000 and sum(i.file_size for i in infos) <= 64 * 1024 * 1024
    filenames = set()
    for i in infos:
        path = PurePosixPath(i.filename)
        assert not path.is_absolute() and ".." not in path.parts and "\\" not in i.filename
        assert i.filename not in filenames
        filenames.add(i.filename)
        if path.suffix == ".prev":
            path = path.with_suffix("")
        assert path.suffix in (".json", ".jsonl", ".log", ".csv", ".txt")
        data = archive.read(i).decode("utf-8")
        assert not SENSITIVE.search(data), f"unsafe value in {path.name}"
        session_files[path.parent].add(path.name)
        if path.suffix == ".json":
            json.loads(data)
        elif path.suffix == ".jsonl":
            objs = [json.loads(line) for line in data.splitlines() if line.strip()]
            assert all(isinstance(obj, dict) for obj in objs)
            if path.name == "timeline.jsonl":
                events += len(objs)
        elif path.suffix == ".csv":
            assert any(csv.reader(io.StringIO(data))), f"missing CSV header: {path.name}"
assert any(REQUIRED.issubset(files) for files in session_files.values()), "no complete diagnostics session"
assert events > 0, "no timeline events"
print(f"On-device archive is readable: {len(infos)} files, {events} timeline events.")
