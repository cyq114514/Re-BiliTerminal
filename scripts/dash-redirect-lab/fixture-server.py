"""Co-located emulator fixture, supports exactly one byte range and never accepts upstream URLs."""
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path
import re
import sys

root = Path(sys.argv[1])
files = {"/video.mp4": (root / "video.mp4", "video/mp4"), "/audio.m4a": (root / "audio.m4a", "audio/mp4")}

class Handler(BaseHTTPRequestHandler):
    def log_message(self, *_):
        pass

    def do_GET(self):
        item = files.get(self.path)
        if not item:
            self.send_error(404)
            return
        path, mime = item
        body = path.read_bytes()
        size = len(body)
        value = self.headers.get("Range")
        start, end = 0, size - 1
        if value:
            m = re.fullmatch(r"bytes=(\d+)-(\d*)", value)
            if not m:
                self.send_error(416)
                return
            start = int(m[1])
            end = min(end, int(m[2])) if m[2] else end
            if start > end:
                self.send_response(416)
                self.send_header("Content-Range", f"bytes */{size}")
                self.end_headers()
                return
        self.send_response(206 if value else 200)
        self.send_header("Content-Type", mime)
        self.send_header("Content-Length", str(end - start + 1))
        self.send_header("Accept-Ranges", "bytes")
        if value:
            self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        self.end_headers()
        try:
            self.wfile.write(body[start:end+1])
        except (BrokenPipeError, ConnectionResetError):
            pass

ThreadingHTTPServer(("127.0.0.1", 18726), Handler).serve_forever()
