"""Optional API21 red artifact only. Never read by a success verifier."""
from hashlib import sha256
from math import sqrt
from pathlib import Path
import re
import struct
import sys

from evidence import hiwear_auto_failure_diagnostic


def score(mask, pixels, w, h):
    # Same EntryTarget.score integer luma and nine alignments. No extra offsets.
    n = w*h
    a = sum(mask)
    va = sum(m*m for m in mask)-a*a/n
    strong = sum(m >= 160 for m in mask)
    clear = sum(m <= 8 for m in mask)
    if min(strong, clear) < 8 or va <= 0:
        raise ValueError
    best = contrast = -1
    for y in (15, 16, 17):
        for x in (15, 16, 17):
            b = bb = ab = ink = bg = 0
            for i, m in enumerate(mask):
                v = pixels[(y+i//w)*(w+32)+x+i%w]
                b += v
                bb += v*v
                ab += m*v
                if m >= 160:
                    ink += v
                elif m <= 8:
                    bg += v
            vb = bb-b*b/n
            if vb > 0:
                corr = abs((ab-a*b/n)/sqrt(va*vb))
                if corr > best:
                    best, contrast = corr, abs(ink/strong-bg/clear)
    return int(min(1,best)*1000), int(contrast)


def verify(data, raw, shape):
    if shape not in ('square','round') or not 156 < len(data) <= 116000:
        raise ValueError
    if sha256(data[:-32]).digest() != data[-32:]:
        raise ValueError
    magic, profile, sample, window, cov, delta, x, y, w, h = struct.unpack('>10i',data[:40])
    if (magic != 0x52454a31 or profile != int(shape=='round') or not 1 <= w <= 192
            or not 1 <= h <= 80 or not 16 <= x <= 464-w or not 16 <= y <= 784-h
            or len(data) != 156+w*h+4*(w+32)*(h+32)):
        raise ValueError
    diag = hiwear_auto_failure_diagnostic(raw,'hiwear-auto-'+shape,'21')
    match = re.search(r' HIWEAR_AUTO_TITLE '+shape+r' recommend physical=480,800 counts=([0-9,]+) '
                      r'window=(\d+) area=\d+ shown=[0-9,]+ scroll=[0-9,]+ score=(\d+),(\d+) late=0 ',diag)
    if (not match or not 1 <= sample <= int(match[1].split(',')[-1])
            or (window,cov,delta) != tuple(map(int,match.groups()[1:])) or (cov>=450 and delta>=20)):
        raise ValueError
    origin = re.search(r" originBracket=([1-9][0-9]{0,3}),([0-9]{1,10});",diag)
    if origin and tuple(map(int,origin.groups())) != (sample,window):
        raise ValueError
    geo = struct.unpack('>21i', data[40:124])
    if any(abs(v)>4096 for v in geo):
        raise ValueError
    top,bottom = geo[7:9]
    for left,t,right,b in (geo[13:17],geo[17:21]):
        if not (0<=left<=x<x+w<=right<=480 and 0<=t<=y<y+h<=b<=800):
            raise ValueError
    mask = data[124:124+w*h]
    ink = [(x+i%w,y+i//w) for i,v in enumerate(mask) if v>=96]
    if len(ink)<8 or not top<=y<y+h<=bottom:
        raise ValueError
    xs,ys=zip(*ink)
    if (min(xs),min(ys),max(xs)+1,max(ys)+1)!=geo[9:13]:
        raise ValueError
    pixels = [(r+2*g+b)//4 for _,r,g,b in struct.iter_unpack('>4B',data[124+w*h:-32])]
    if score(mask,pixels,w,h) != (cov,delta):
        raise ValueError
    return (sample,window,cov,delta,x,y,w,h)+geo


if __name__ == '__main__':
    try:
        folder = Path('legacy-evidence')
        shape = sys.argv[1]
        if shape not in ('round','square'):
            raise ValueError
        stem = folder / ('hiwear-auto-'+shape+'-180')
        data = sys.stdin.buffer.read(116001)
        pair = verify(data,stem.with_suffix('.txt').read_bytes(),shape)
        with (folder/(stem.name+'-rejected.bin')).open('xb') as out:
            out.write(data)
        print(('HIWEAR_REJECTED_TITLE_ONLY sample=%d window=%d score=%d,%d cropXYWH=%d,%d,%d,%d '
               'origin=%d,%d padding=%d,%d scroll=%d,%d,%d band=%d,%d ink=%d,%d,%d,%d '
               'shown=%d,%d,%d,%d viewport=%d,%d,%d,%d')%pair)
    except (ValueError,OSError,IndexError):
        sys.exit(1)
