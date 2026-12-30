"""Finite synthetic FLV, delivered by tag decode time including a single starvation."""
import http.server
import pathlib
import subprocess
import sys
import time


def encode(path, offset):
    # Vertical binary stripes carry the actual frame number, independent of player PTS.
    # Control offsets move the flash and the stripes together relative to audio.
    cmd = ['ffmpeg', '-v', 'error', '-y', '-f', 'rawvideo', '-pix_fmt', 'gray',
           '-s', '160x96', '-r', '25', '-i', '-', '-f', 'lavfi', '-i',
           r'aevalsrc=if(between(mod(t\,1)\,0.4\,0.6)\,0.7*sin(2*PI*(500+80*floor(t))*t)\,0):s=48000:d=24',
           '-c:a', 'aac', '-c:v', 'libx264', '-profile:v', 'baseline', '-pix_fmt',
           'yuv420p', '-g', '25', '-sc_threshold', '0', str(path)]
    with subprocess.Popen(cmd, stdin=subprocess.PIPE) as proc:
        for index in range(600):
            frame = max(0, index - offset)
            row = b''.join(bytes([255 if frame & (1 << bit) else 0])*16 for bit in range(10))
            flash = 255 if 10 <= frame % 25 < 15 else 0
            proc.stdin.write(row*48 + bytes([flash])*(160*48))
    if proc.returncode:
        raise RuntimeError('fixture encoding failed')


def tags(data):
    pos = 13
    while pos < len(data):
        end = pos + 15 + int.from_bytes(data[pos+1:pos+4], 'big')
        assert end <= len(data) and data[pos+7] == 0
        yield int.from_bytes(data[pos+4:pos+7], 'big'), data[pos:end]
        pos = end


class Origin(http.server.BaseHTTPRequestHandler):
    def log_message(self, *args):
        pass

    def do_GET(self):
        if self.path == '/clock':
            self.send_response(200)
            self.end_headers()
            self.wfile.write(('%d\n' % (time.monotonic_ns() // 1000000)).encode())
            return
        if self.path not in streams:
            self.send_error(404)
            return
        data = streams[self.path]
        self.send_response(200)
        self.send_header('Content-Type', 'video/x-flv')
        self.end_headers()
        self.wfile.write(data[:13])
        start = time.monotonic()
        paused = False
        try:
            for ms, tag in tags(data):
                if ms >= 11000 and not paused:
                    paused = True
                    print(self.path, 'pause', ms, flush=True)
                due = start + max(0, ms/1000 - 1) + (4 if paused else 0)
                time.sleep(max(0, due - time.monotonic()))
                self.wfile.write(tag)
            print(self.path, 'complete', flush=True)
        except (ConnectionResetError, BrokenPipeError):
            print(self.path, 'closed', ms, flush=True)


if __name__ == '__main__':
    streams = {}
    for name, offset in [('base', 0), ('early', -8), ('late', 8)]:
        path = pathlib.Path(sys.argv[1]) / (name + '.flv')
        encode(path, offset)
        streams['/' + path.name] = path.read_bytes()
        assert max(ms for ms, _ in tags(streams['/' + path.name])) >= 23960
    with http.server.ThreadingHTTPServer(('127.0.0.1', 18726), Origin) as server:
        print('ready', flush=True)
        server.serve_forever()
