#!/usr/bin/env python3
# Inspect only the active system record list, never archives or notification content.
import re
import sys

APP = "com.RobinNotBad.BiliClient.re.test"
FEED, PRIVATE = 1380339032, 1380339024
STAGES = {
    "default-off": set(), "baseline": set(), "decrease": set(), "growth": {FEED, PRIVATE},
    "invalid-preserves": {FEED, PRIVATE}, "invalid-recovery-no-repeat": set(),
    "explicit-zero": set(), "explicit-growth": {FEED, PRIVATE},
    "optional-first": {FEED}, "optional-omitted": {FEED}, "optional-restored": {FEED},
    "optional-zero": {FEED}, "optional-growth": {FEED, PRIVATE},
    "optional-visible-omission": {FEED, PRIVATE},
    "dnd": {FEED}, "late-switch": set(), "new-baseline": set(), "new-growth": {FEED, PRIVATE},
    "renewal-preserves": {FEED, PRIVATE}, "same-relogin": set(), "relogin-baseline": set(),
    "relogin-growth": {FEED, PRIVATE}, "private-aba": set(), "aba-recovered-growth": {FEED, PRIVATE},
    "disabled": set(), "reenabled": set(), "recovered-growth": {FEED, PRIVATE}, "logout": set(),
}


def active_ids(dump):
    # AOSP omits the list entirely when empty and prints records at the SAME
    # indent as its heading. API19 record IDs are hex; the later parenthesized
    # records are decimal. Require the actual system dump and completion marker.
    lines = dump.splitlines()
    if not any(line.strip() == "Current Notification Manager state:" for line in lines):
        raise ValueError("not an unfiltered system notification dump")
    ready = [i for i, line in enumerate(lines) if line.strip() == "mSystemReady=true"]
    headers = [i for i, line in enumerate(lines) if line.strip() == "Notification List:"]
    if len(ready) != 1 or len(headers) > 1:
        raise ValueError("incomplete/ambiguous active notification list")
    if not headers:
        return set()
    start = headers[0]
    if start >= ready[0]:
        raise ValueError("out-of-order active list")
    result = set()
    ended = False
    for line in lines[start + 1:ready[0]]:
        stripped = line.strip()
        if not stripped:
            ended = True
            break
        if not stripped.startswith(("NotificationRecord{", "NotificationRecord(")):
            continue
        if not re.search(r"\bpkg=" + re.escape(APP) + r"(?:\s|[,}])", stripped):
            continue
        old = stripped.startswith("NotificationRecord{")
        entry = re.search(r"\bid=([0-9a-fA-F]+)\b" if old else r"\bid=(\d+)\b", stripped)
        if entry is None:
            raise ValueError("unparseable app notification record")
        result.add(int(entry.group(1), 16 if old else 10))
    if not ended:
        raise ValueError("missing active list terminator")
    return result & {FEED, PRIVATE}


if __name__ == "__main__":
    stage = sys.argv[1]
    actual = active_ids(sys.stdin.read())
    if actual != STAGES[stage]:
        sys.exit(1)
    print("OS notification active IDs:", stage, ",".join(map(str, sorted(actual))) or "none")
