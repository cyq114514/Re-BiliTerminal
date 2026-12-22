"""Small read-only loopback origin for the fixtures in docs/modules/player.md."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import re
class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        if self.path not in ('/v.mp4', '/a.mp4', '/vp9.webm'):
            self.send_error(404)
            return
        data = Path(self.path[1:]).read_bytes()
        total = len(data)
        header = self.headers.get('Range')
        start, end = 0, total-1
        if header:
            m = re.fullmatch(r'bytes=(\d+)-(\d*)', header)
            if not m or int(m[1]) >= total:
                self.send_error(416)
                return
            start = int(m[1])
            if m[2]:
                end = min(int(m[2]), end)
            if end < start:
                self.send_error(416)
                return
        self.send_response(206 if header else 200)
        self.send_header('Accept-Ranges','bytes')
        self.send_header('Content-Type', {'/v.mp4':'video/mp4','/a.mp4':'audio/mp4','/vp9.webm':'video/webm'}[self.path])
        self.send_header('Content-Length',str(end-start+1))
        if header:
            self.send_header('Content-Range',f'bytes {start}-{end}/{total}')
        self.end_headers()
        if self.command == 'GET':
            self.wfile.write(data[start:end+1])
    do_HEAD = do_GET
ThreadingHTTPServer(('127.0.0.1',18936),Handler).serve_forever()
