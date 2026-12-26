"""Project a failing offline fixture's numeric diagnostics; never print untrusted text."""
from pathlib import Path
import re
import sys

PREFIX = b'INSTRUMENTATION_STATUS: hiwear_boundary=v1 '
PHASES = {b'before-back'} | {
    attempt + b'-' + which
    for attempt in (b'held', b'second')
    for which in (b'before-single-system-back', b'system-back-returned', b'await-original-about', b'original-about-witnessed')
} | {b'held-idle'}
PATTERN = re.compile(rb'(square|round)-(100|180) ([a-z-]{4,30}) ([0-9]{1,4}) ([0-9]{1,4}) (-1|[0-9]{1,2}) (-1|[0-9]{1,2}) (-1|[0-9]{1,2})')


def project(lines):
    records = {}
    for line in lines:
        if len(line) > 160 or not line.startswith(PREFIX):
            continue
        m = PATTERN.fullmatch(line[len(PREFIX):].rstrip(b'\r\n'))
        if not m:
            continue
        shape, scale, phase, *values = m.groups()
        nums = tuple(map(int, values))
        if phase not in PHASES or max(nums[:2]) > 4096 or max(nums[2:]) > 63:
            continue
        # Reject ambiguity rather than picking the first of repeated profiles.
        key = (shape.decode('ascii'), int(scale))
        records[key] = None if key in records else (phase.decode('ascii'), *nums)
    for (shape, scale), observation in sorted(records.items()):
        if observation is None:
            continue
        phase, line, caller, before, after, failure = observation
        yield (f'HIWEAR_FAILURE_OBSERVATION shape={shape} scale={scale} phase={phase} '
               f'line={line} caller={caller} owner_bits_before={before} after={after} failure={failure}')


if __name__ == '__main__':
    path = Path(sys.argv[1])
    if path.is_file() and path.stat().st_size <= 16 * 1024 * 1024:
        with path.open('rb') as src:
            for row in project(src):
                print(row)
