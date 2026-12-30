"""Positive values mean that the displayed image trails the IJK playback position."""
import pathlib
import statistics
import sys


def summarize(path):
    rows = [list(map(int, line.split())) for line in path.read_text().splitlines()]
    frames = [r for r in rows if r[3] > 0 and r[9] <= 100]
    assert frames and max(r[1] for r in rows) >= 22700, 'incomplete clock or readback'
    assert max(r[5] for r in rows) > 0, 'no queued audio'
    assert any(r[4] for r in frames) and any(not r[4] for r in frames), 'missing flash'
    assert sum((10 <= r[3] % 25 < 15) != bool(r[4]) for r in frames) <= len(frames)*0.05, 'stripe mismatch'
    decoder = sorted(set(r[7] for r in frames if r[1] >= 2000))
    windows = []
    for begin, end in ((2000, 9500), (14000, 22000)):
        errors = [r[1] - r[3]*40 for r in frames if begin <= r[1] <= end]
        assert len(errors) >= 20, 'insufficient samples'
        windows.append(statistics.median(errors))
    print(path.stem, 'decoder', decoder, 'samples', len(frames), 'early/late ms', windows,
          'growth', windows[1]-windows[0], 'buffer samples', sum(r[8] for r in rows),
          'max sample gap ms', max(b[0]-a[0] for a,b in zip(rows,rows[1:])))
    if 'hardware' in path.stem and decoder != [2]:
        print('SKIP hardware comparison: MediaCodec not confirmed')
    elif 'hardware' not in path.stem:
        assert decoder == [1], 'software decoder not confirmed'
    return windows


if __name__ == '__main__':
    root = pathlib.Path(sys.argv[1])
    values = {}
    for name in ['A-base', 'A-early', 'A-late', 'A-hardware', 'B-base']:
        try:
            values[name] = summarize(root / (name + '.txt'))
        except (ValueError, OSError, AssertionError, IndexError) as exc:
            print('FAIL', name, exc)
    assert len(values) == 5, 'missing evidence'
    for i in range(2):
        base = values['A-base'][i]
        assert 200 <= base - values['A-early'][i] <= 440, 'early control'
        assert 200 <= values['A-late'][i] - base <= 440, 'late control'
        print('packet-buffering off minus on ms', i, values['B-base'][i]-base)
    for name in ('A-base', 'B-base'):
        early, late = values[name]
        assert max(abs(early), abs(late), abs(late-early)) < 250, name + ' large frame-clock offset'
