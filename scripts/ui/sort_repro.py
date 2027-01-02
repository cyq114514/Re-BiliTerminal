"""Local-only evidence checks for a single isolated invocation. Never a Standard verdict."""
from pathlib import Path
import re
import sys
import struct
import zlib

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from junit_evidence import read_reports

CLASS = 'com.RobinNotBad.BiliClient.ui.UiSmokeTest'
METHOD = 'playerMoreSortViaActualSettingsAndDrag'


def prefs(version):
    # Treat the reviewed Standard heredoc as data. Never execute an extracted shell fragment.
    text = Path(__file__).with_name('run-on-device.sh').read_text()
    marker = 'cat > "$REPORT/prefs.xml" <<XML\n'
    if text.count(marker) != 1 or not re.fullmatch(r'[A-Za-z0-9._+-]+', version):
        raise ValueError('unexpected seed or app version')
    seed, end, _ = text.split(marker)[1].partition('\nXML\n')
    if not end or seed.count('$ROUND_BOOL') != 1 or seed.count('$APP_VERSION') != 1:
        raise ValueError('unexpected Standard seed')
    seed = seed.replace('$ROUND_BOOL', 'true').replace('$APP_VERSION', version)
    if '$' in seed or '`' in seed:
        raise ValueError('unresolved Standard substitution')
    return seed


def check_shot(data):
    header = b'\x89PNG\r\n\x1a\n' + struct.pack('>I4sII', 13, b'IHDR', 384, 384)
    if not data.startswith(header) or not data.endswith(b'IEND\xaeB\x60\x82'):
        raise ValueError('missing or wrong-sized PNG evidence')
    offset, pixels = 8, False
    while offset < len(data):
        n = int.from_bytes(data[offset:offset+4], 'big')
        chunk = data[offset+4:offset+8+n]
        offset += n+12
        if offset > len(data) or zlib.crc32(chunk) != int.from_bytes(data[offset-4:offset], 'big'):
            raise ValueError('corrupt shot')
        pixels |= chunk.startswith(b'IDAT') and n > 0
    if not pixels:
        raise ValueError('no image payload')


def verify(out):
    cases, _ = read_reports([out / 'case.xml'])
    if list(cases) != [CLASS+'#'+METHOD] or next(iter(cases.values())).status != 'PASS':
        raise ValueError('see original JUnit failure or unexpected method')
    lines = (out / 'instrumentation.txt').read_text().splitlines()
    codes = [x for x in lines if x.startswith('INSTRUMENTATION_CODE:')]
    statuses = [x for x in lines if x.startswith('INSTRUMENTATION_STATUS_CODE:')]
    middle = statuses[1:-1]
    seq = [int(x.split('diagSeq=')[1].split()[0]) for x in lines
           if re.match(r'^PLAYER_MORE_\w+ diagSeq=\d+ ', x)]
    # runSettings resets the sequence once per scale.
    split = seq.index(1, 1) if seq.count(1) == 2 else 0
    if ((out / 'exit.txt').read_text().strip() != '0' or codes != ['INSTRUMENTATION_CODE: -1']
            or [x for x in lines if x.strip()][-1:] != codes or lines.count('OK (1 test)') != 1
            or statuses[:1] != ['INSTRUMENTATION_STATUS_CODE: 1']
            or statuses[-1:] != ['INSTRUMENTATION_STATUS_CODE: 0']
            or not middle or middle != ['INSTRUMENTATION_STATUS_CODE: 2'] * len(seq)
            or not split or seq != list(range(1, split+1)) + list(range(1, len(seq)-split+1))
            or sum(x.startswith('PLAYER_MORE_DENSITY_PROBE diagSeq=1 before ') for x in lines) != 2
            or sum(bool(re.match(r'^PLAYER_MORE_DENSITY_PROBE diagSeq=\d+ ordinary-after-restore ', x))
                   for x in lines) != 2
            or any(x.startswith(('INSTRUMENTATION_FAILED', 'INSTRUMENTATION_ABORTED',
                                 'INSTRUMENTATION_RESULT: shortMsg=', 'FAILURES!!!',
                                 'INSTRUMENTATION_STATUS: stack=')) for x in lines)):
        raise ValueError('missing or contradictory instrumentation evidence')
    for key, value in [('class', CLASS), ('test', METHOD), ('numtests', '1')]:
        prefix = 'INSTRUMENTATION_STATUS: '+key+'='
        if [x for x in lines if x.startswith(prefix)] != [prefix+value]*2:
            raise ValueError('wrong instrumentation subject')
    for target in ('audio', 'music'):
        for scale in ('100', '180'):
            for stage in ('entry', 'before', 'after', 'recreated'):
                shot = out / 'shots' / f'player-more-{target}-{scale}-{stage}.png'
                check_shot(shot.read_bytes())


if __name__ == '__main__':
    if sys.argv[1] == 'prefs':
        print(prefs(sys.argv[2]))
    elif sys.argv[1] == 'check-shot':
        check_shot(Path(sys.argv[2]).read_bytes())
    elif sys.argv[1] == 'verify':
        verify(Path(sys.argv[2]))
        print('NOT_REPRODUCED in one isolated invocation only. Full Standard still required.')
    else:
        raise SystemExit(2)
