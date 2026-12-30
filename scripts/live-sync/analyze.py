"""Wall time of visible TextureView flash minus host sink tone. No IJK position input."""
from pathlib import Path
from statistics import median
import sys


def align(points):
    rtt, offset = min((end-start, host-(start+end)/2) for start,host,end in points)
    if not 0 <= rtt <= 30:
        raise ValueError('uncertain clock alignment')
    return offset, rtt


def measure(root, lane):
    events = [line.split() for line in (root / (lane+'.tones')).read_text().splitlines()]
    refs = [int(t) for kind,t in events if kind == 'reference']
    tones = [(int(t), int(h)) for t,h in events if t != 'reference']
    calibration = [min((t-start for t,h in tones if abs(h-3500)<=20 and 0<=t-start<1500),
                       default=None) for start in refs]
    rows = [line.split() for line in (root / (lane+'.txt')).read_text().splitlines()]
    clocks = [list(map(int,r[1:])) for r in rows if r[0]=='clock']
    print(lane, 'tone blocks', len(tones), 'host reference ms', calibration,
          'clock samples', len(clocks), 'metadata', [r for r in rows if r[0] in ('session','min')])
    if len(clocks)!=16 or len(refs)!=2 or None in calibration:
        raise ValueError('missing calibration')
    off, rtt = align(clocks[:8])
    end, end_rtt = align(clocks[8:])
    print(lane, 'host minus guest', off, end, 'rtt', rtt, end_rtt)
    if abs(off-end)>25:
        raise ValueError('unstable guest clock')
    start = int(next(r[1] for r in rows if r[0]=='start'))
    samples = [list(map(int,r)) for r in rows if r[0].isdigit() and int(r[3])>=0]
    if any(r[7]!=1 for r in samples if r[3]>=50):
        raise ValueError('software decoder expected')
    offsets = {}
    for sec in range(1,22):
        # Unique frequency per second avoids aliasing an offset to the next pulse.
        hits = [t for t,h in tones if abs(h-(500+80*sec))<=20]
        frames = [r for r in samples if r[3]//25==sec and r[4]==1 and r[9]<=70]
        if not frames or len(hits)<6:
            continue
        onset = next((a for a,b in zip(hits,hits[4:]) if b-a<=85),None)
        if onset is None:
            continue
        first = frames[0]
        if first[3]%25 not in (10,11,12):
            continue
        offsets[sec] = round(start+(off+end)/2+first[0]+first[9]/2-onset)
    print(lane, 'guest flash minus monitor tone ms', offsets)
    windows = []
    for a,b in [(2,9),(14,21)]:
        values = [v for k,v in offsets.items() if a<=k<=b]
        if len(values)<5:
            raise ValueError('insufficient paired output markers')
        windows.append(median(values))
    print(lane, 'output medians ms', windows, 'growth', windows[1]-windows[0])
    return windows


if __name__ == '__main__':
    results = {}
    for lane in ['base','early','late','opensles']:
        try:
            results[lane] = measure(Path(sys.argv[1]),lane)
        except (ValueError,OSError,StopIteration,IndexError) as e:
            print('FAIL',lane,e)
    assert len(results)==4, 'incomplete output evidence'
    for i in range(2):
        base = results['base'][i]
        assert 190 <= base-results['early'][i] <= 450, 'early control'
        assert 190 <= results['late'][i]-base <= 450, 'late control'
        print('OpenSL requested minus AudioTrack ms', i, results['opensles'][i]-base)
    for lane in ('base','opensles'):
        a,b = results[lane]
        assert max(abs(a),abs(b),abs(b-a))<250, lane+' large output difference'
