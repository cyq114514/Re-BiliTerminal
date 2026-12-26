"""Read a single immutable HiWear capture under device.sh's original deadline."""
import base64
import hashlib
import json
from pathlib import Path
import re
import struct
import subprocess
import sys

from evidence import CorruptChunk, check, hiwear_transcript, screenshot


def transfer(folder, app, api, shape, scale, frame):
    check(app == "com.RobinNotBad.BiliClient.re.test" and api in ("19", "21", "28")
          and scale in ("100", "180"), "unexpected HiWear source")
    receipt = folder / f"hiwear-manual-{scale}.txt"
    frames = hiwear_transcript(receipt.read_text(), api, scale)[shape]
    expected = {stage + suffix: (digest, width, height)
                for stage, first, second, width, height in frames
                for suffix, digest in (("-first", first), ("", second))}
    digest, width, height = expected[frame]
    target = folder / f"hiwear-{shape}-{scale}-{frame}.png"
    check(not target.exists(), "stale HiWear capture")
    # Old shell-v1 reports host success even when the guest cat failed. The
    # fixture writes NO_WRAP Base64, so only echo may add a line ending.
    command = ["adb", "shell", f"run-as {app} cat files/hiwear-manual/{target.name}.b64; echo :HIWEAR_EXIT=$?"]
    for attempt in (1, 2):
        raw = subprocess.check_output(command, stdin=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        result = re.fullmatch(rb"([A-Za-z0-9+/]+={0,2}):HIWEAR_EXIT=0\r{0,2}\n", raw)
        check(result is not None, "invalid HiWear payload or missing remote success")
        encoded = result[1]
        data = base64.b64decode(encoded, validate=True)
        check(base64.b64encode(data) == encoded, "noncanonical HiWear payload")
        actual = hashlib.sha256(data).hexdigest()
        try:
            screenshot(encoded)
        except CorruptChunk as error:
            # Never publish damaged bytes as screenshots or log arbitrary shell output.
            record = dict(file=target.name, read=attempt, expected=digest, received=actual,
                          size=len(data), reason=str(error))
            (folder / f"{target.name}.read-{attempt}.json").write_text(json.dumps(record) + "\n")
            print(json.dumps(record), flush=True)
            if (attempt != 1
                    or actual == digest
                    or data[16:24] != struct.pack(">II", width, height)):
                raise
            continue
        check(actual == digest, "HiWear screenshot digest mismatch")
        check(data[16:24] == struct.pack(">II", width, height), "HiWear screenshot dimensions mismatch")
        with target.open("xb") as output:
            output.write(data)
        if attempt == 2:
            print(f"Recovered original {target.name} sha256={actual}", flush=True)
        return


if __name__ == "__main__":
    transfer(Path("legacy-evidence"), *sys.argv[1:])
