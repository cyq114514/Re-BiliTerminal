#!/usr/bin/env python3
"""Fail closed on the synthetic feed's single live log window; never echo matched paths."""
import json
import re
import sys
from pathlib import Path

READY = "RB_OFFLINE_CAPTURE_READY"
BEGIN = "RB_OFFLINE_PROOF_BEGIN"
END = "RB_OFFLINE_PROOF_END"
DRAIN = "RB_OFFLINE_CAPTURE_DRAIN"
MARKERS = {"ready": READY, "begin": BEGIN, "end": END, "drain": DRAIN}
CAPTURE_STATUSES = {"ok", "clear", "ready", "end", "drain", "reader"}
PRIVATE_PREFIX = "offline-feed-private-path-"


def audit(lines, capture_status, capture_id):
    # Include safe counts even on failures, with no log message, path, or raw data.
    positions = {key: [i for i, line in enumerate(lines) for _ in range(line.count(marker))]
                 for key, marker in MARKERS.items()}
    counts = {key: len(indices) for key, indices in positions.items()}
    ordered = (all(count == 1 for count in counts.values()) and
               all(a[0] < b[0] for a, b in zip(positions.values(), list(positions.values())[1:])))
    # Only the harness sentinels are tied to this fresh capture. Never filter
    # app markers by session: an old or duplicated actual BEGIN/END is a failure.
    sentinel_match = bool(re.fullmatch(r"[A-Za-z0-9]{6}", capture_id)) and all(
        len(positions[key]) == 1 and re.search(
            re.escape(MARKERS[key] + ":" + capture_id) + r"(?:\s|$)", lines[positions[key][0]])
        is not None for key in ("ready", "drain"))
    complete = ordered and sentinel_match and capture_status == "ok"
    result = {"complete_window": complete, "marker_counts": counts, "markers_ordered": ordered,
              "capture_status": capture_status if capture_status in CAPTURE_STATUSES else "invalid",
              "harness_sentinels_match": sentinel_match,
              "raw_line_count": len(lines), "result": "FAIL"}
    if not complete:
        result["reason"] = "missing, repeated or out-of-order marker or incomplete live capture"
        return result
    window = lines[positions["begin"][0]:positions["end"][0] + 1]
    path_count = sum(PRIVATE_PREFIX in line for line in window)
    source_records = sum(bool(re.search(r"set[_ ]?data[_ ]?source|setDataSource", line, re.I)) for line in window)
    basename_count = sum(bool(re.search(r"video\.mp4", line, re.I)) for line in window)
    result.update({"captured_lines": len(window), "private_path_matches": path_count,
                   "native_source_log_records": source_records, "source_basename_matches": basename_count,
                   "result": "PASS" if source_records > 0 and path_count == basename_count == 0 else "FAIL"})
    if not source_records:
        result["reason"] = "no native source record in completed privacy window"
    return result


if __name__ == "__main__":
    try:
        result = audit(Path(sys.argv[1]).read_text(errors="replace").splitlines(), sys.argv[2], sys.argv[3])
        print(json.dumps(result, sort_keys=True))
        sys.exit(0 if result["result"] == "PASS" else 1)
    except (OSError, IndexError):
        print(json.dumps({"result": "FAIL", "complete_window": False,
                          "reason": "missing or unreadable live log evidence"}))
        sys.exit(1)
