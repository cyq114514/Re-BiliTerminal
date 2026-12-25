#!/usr/bin/env python3
"""Validate actual paired instrumentation receipts for the short-video hidden-control probe."""
import re
import sys
from pathlib import Path

SEEK = re.compile(r"OFFLINE_SEEK format=(MP4|TS) before=([0-9]{1,10}) requested=([0-9]{1,10}) landed=([0-9]{1,10}) clock=advanced")
ARM = re.compile(r"OFFLINE_HIDDEN_CONTROL_ARM seek=real nativeSame=true naturalHide=true elapsedMs=([0-9]{1,10}) earlyShownMs=([0-9]{1,10})")
HIDDEN = "OFFLINE_HIDDEN_CONTROL_TOUCH overlap=true realReveal=1 visiblePause=true visibleResume=true nativeSame=true clock=advanced"
NAMES = ("OFFLINE_SEEK", "OFFLINE_HIDDEN_CONTROL_ARM", "OFFLINE_HIDDEN_CONTROL_TOUCH")


def relevant(line):
    # Discover malformed/full/truncated markers too, rather than counting only matches
    # that happen to pass the exact regex. Other OFFLINE_* evidence remains independent.
    for token in re.findall(r"(?<![A-Za-z0-9_])OFFLINE_[A-Za-z0-9_]*", line, re.IGNORECASE):
        token = token.upper()
        if (token.startswith("OFFLINE_HIDDEN_CONTROL") or token.startswith("OFFLINE_SEEK")
                or any(name.startswith(token) for name in NAMES)):
            return True
    return False


def verify(text):
    lines = text.splitlines()
    mp4 = []
    ts = []
    arms = []
    hidden = []
    for i, line in enumerate(lines):
        if not relevant(line):
            continue
        # Actual sendStatus(2, stream= "\n" + marker + "\n") creates these four
        # exact lines. An orphan, inline extra text or result/error line is not proof.
        if (i < 1 or i + 2 >= len(lines)
                or lines[i - 1] != "INSTRUMENTATION_STATUS: stream="
                or lines[i + 1] != ""
                or lines[i + 2] != "INSTRUMENTATION_STATUS_CODE: 2"):
            raise ValueError("unpaired hidden-control instrumentation receipt")
        m = SEEK.fullmatch(line)
        arm = ARM.fullmatch(line)
        if m:
            before, requested, landed = map(int, m.groups()[1:])
            if (abs(requested - before) < 3500 or abs(landed - requested) > 1400
                    or (requested > before and landed - before < 3500)
                    or (requested < before and before - landed < 2100)):
                raise ValueError("invalid physical seek receipt")
            (mp4 if m[1] == "MP4" else ts).append(i)
        elif arm:
            elapsed, early = map(int, arm.groups())
            if not 0 <= early < 3500 <= elapsed or early >= elapsed:
                raise ValueError("hidden-control natural timer receipt out of range")
            arms.append(i)
        elif line == HIDDEN:
            hidden.append(i)
        else:
            raise ValueError("malformed hidden-control receipt")
    if len(mp4) != 1 or len(arms) != 1 or len(hidden) != 1:
        raise ValueError("missing or duplicate MP4, natural-hide or true-touch receipt")
    if not mp4[0] < arms[0] < hidden[0]:
        raise ValueError("hidden-control receipts out of order")
    # The ordinary fixture always seeks TS after returning from the repaired MP4.
    # If the initially selected item was the good TS, there is one earlier TS seek.
    if len(ts) not in (1, 2) or ts[-1] <= hidden[0] or (len(ts) == 2 and ts[0] >= mp4[0]):
        raise ValueError("invalid existing TS seek sequence")


if __name__ == "__main__":
    try:
        if len(sys.argv) != 2:
            raise ValueError("expected one instrumentation transcript")
        verify(Path(sys.argv[1]).read_text(encoding="utf-8"))
    except (OSError, UnicodeError, ValueError) as exc:
        # Do not emit raw app text or any source paths from the transcript.
        print("Hidden-control receipt verification failed:", type(exc).__name__, file=sys.stderr)
        sys.exit(1)
