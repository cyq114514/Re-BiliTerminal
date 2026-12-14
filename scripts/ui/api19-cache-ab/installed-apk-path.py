"""Read bounded pm-path output for a newly installed, single debug APK."""
import re
import sys

LIMIT = 4096


def select(package, raw):
    if not re.fullmatch(r'[A-Za-z][A-Za-z0-9_.]+', package):
        raise ValueError('invalid package')
    if len(raw) > LIMIT:
        raise ValueError(f'pm path stdout exceeds {LIMIT} bytes')
    # Do not interpret non-ASCII control sequences as line boundaries.
    lines = [line.strip(b' \t\r') for line in raw.split(b'\n')]
    paths = [line[len(b'package:'):].strip(b' \t') for line in lines
             if line.startswith(b'package:')]
    # Modern randomized install directory names are URL-safe base64-like.
    token = rb'[A-Za-z0-9_=-]+'
    name = re.escape(package.encode('ascii'))
    legacy = rb'/data/app/' + name + rb'-[0-9]+\.apk'
    modern = rb'/data/app/(?:~~' + token + rb'/)?' + name + rb'-' + token + rb'/base\.apk'
    if len(paths) == 1 and re.fullmatch(rb'(?:' + legacy + rb'|' + modern + rb')', paths[0]):
        return paths[0].decode('ascii')
    # Show bounded structure of raw output, not arbitrary device messages/paths.
    labels = []
    for line in lines[:8]:
        if not line:
            labels.append('blank')
        elif line.startswith(b'package:'):
            path = line[len(b'package:'):].strip(b' \t')
            form = 'data-app' if path.startswith(b'/data/app/') else 'other-root'
            kind = 'base' if path.endswith(b'/base.apk') else ('apk' if path.endswith(b'.apk') else 'other')
            labels.append(f'package:<{form},{kind},{len(path)}B>')
        else:
            labels.append(f'<non-package:{len(line)}B>')
    raise ValueError(f'expected one package-bound base APK; pm path bytes={len(raw)}, '
                     f'package-lines={len(paths)}, raw-shape={labels}')


if __name__ == '__main__':
    try:
        print(select(sys.argv[1], sys.stdin.buffer.read(LIMIT + 1)))
    except ValueError as error:
        sys.exit(f'AB19: {error}')
