#!/usr/bin/env python3
"""Fail closed on the exact synthetic feed's live log window; never echo matching paths."""
import json
import re
import sys
from pathlib import Path

BEGIN = "RB_OFFLINE_PROOF_BEGIN"
END = "RB_OFFLINE_PROOF_END"
PRIVATE_PREFIX = "offline-feed-private-path-"


def audit(lines):
    starts = [i for i, line in enumerate(lines) if BEGIN in line]
    ends = [i for i, line in enumerate(lines) if END in line]
    if len(starts) != 1 or len(ends) != 1 or starts[0] >= ends[0]:
        raise ValueError("missing, repeated or out-of-order live offline feed log markers")
    window = lines[starts[0]:ends[0] + 1]
    path_count = sum(PRIVATE_PREFIX in line for line in window)
    source_records = [line for line in window if re.search(r"set[_ ]?data[_ ]?source|setDataSource", line, re.I)]
    basename_count = sum(bool(re.search(r"video\.mp4", line, re.I)) for line in window)
    result = {"complete_window": True, "captured_lines": len(window), "private_path_matches": path_count,
              "native_source_log_records": len(source_records), "source_basename_matches": basename_count,
              "result": "PASS" if path_count == basename_count == 0 else "FAIL"}
    return result


if __name__ == "__main__":
    try:
        result = audit(Path(sys.argv[1]).read_text(errors="replace").splitlines())
        print(json.dumps(result, sort_keys=True))
        sys.exit(0 if result["result"] == "PASS" else 1)
    except (OSError, ValueError) as error:
        print(json.dumps({"result": "FAIL", "reason": type(error).__name__ +
                          ": missing or incomplete live log evidence"}))
        sys.exit(1)
