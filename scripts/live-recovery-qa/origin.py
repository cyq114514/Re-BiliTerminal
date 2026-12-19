#!/usr/bin/env python3
"""Synthetic TLS FLV/HLS origin. Emits only request classes and validated booleans."""
import argparse
import http.server
import json
import pathlib
import re
import ssl
import threading
import time
from urllib.parse import urlsplit

HOST = "relay-fixture.bilivideo.com"
PLAYLIST = "application/vnd.apple.mpegurl"
SLOT = 2


def serve(args):
    flv = (args.media / "live.flv").read_bytes()
    segments = [(args.media / f"part{i}.ts").read_bytes() for i in range(8)]
    lock = threading.Lock()
    reloads = 0

    def row(kind, code, **other):
        with lock:
            print(json.dumps(dict(kind=kind, status=code, **other)), flush=True)

    class Handler(http.server.BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, *_):
            pass

        def respond(self, code, payload=b"", mime="text/plain", extra=(), chunked=False, keepalive=False):
            self.send_response(code)
            self.send_header("Content-Type", mime)
            self.send_header("Connection", "keep-alive" if keepalive else "close")
            if chunked:
                self.send_header("Transfer-Encoding", "chunked")
            else:
                self.send_header("Content-Length", str(len(payload)))
            for name, value in extra:
                self.send_header(name, value)
            self.end_headers()
            try:
                if chunked:
                    for pos in range(0, len(payload), 4096):
                        data = payload[pos:pos + 4096]
                        self.wfile.write(f"{len(data):x}\r\n".encode() + data + b"\r\n")
                        self.wfile.flush()
                        time.sleep(0.02)
                    self.wfile.write(b"0\r\n\r\n")
                elif payload:
                    self.wfile.write(payload)
                self.wfile.flush()
            except (BrokenPipeError, ConnectionResetError, ssl.SSLError):
                pass
            self.close_connection = not keepalive

        def do_GET(self):
            nonlocal reloads
            p = urlsplit(self.path)
            if p.path == "/ready" and p.query == "":
                self.respond(200, b"ready")
                return
            safe_headers = (self.headers.get("Host") == f"{HOST}:{args.port}"
                            and bool(self.headers.get("User-Agent"))
                            and self.headers.get("Origin") == "https://www.bilibili.com"
                            and self.headers.get("Referer") == "https://www.bilibili.com/"
                            and self.headers.get("Accept-Encoding") == "identity"
                            and "Cookie" not in self.headers and "Authorization" not in self.headers)
            if not safe_headers:
                row("header_rejected", 403)
                self.respond(403)
                return
            if p.path == "/entry/live.flv" and p.query == "sig=qa%2Broot":
                row("flv", 200, streaming=True)
                self.respond(200, flv, "video/x-flv", chunked=True)
                return
            if p.path == "/entry/master.m3u8" and p.query == "sig=qa%2Broot":
                row("master_redirect", 302)
                self.respond(302, extra=(("Location", "/nested/master.m3u8?sig=qa%2Bredirect"),))
                return
            if p.path == "/nested/master.m3u8" and p.query == "sig=qa%2Bredirect":
                row("master", 200)
                self.respond(200, b"#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=128000,CODECS=\"avc1.42e01e,mp4a.40.2\"\n"
                                  b"leaf/playlist.m3u8?sig=qa%2Bchild\n", PLAYLIST, keepalive=True)
                return
            if p.path == "/nested/leaf/playlist.m3u8" and p.query == "sig=qa%2Bchild":
                with lock:
                    seq = min(reloads, len(segments) - 2)
                    reloads += 1
                parts = ("#EXTM3U\n#EXT-X-VERSION:3\n"
                         f"#EXT-X-TARGETDURATION:{SLOT}\n#EXT-X-MEDIA-SEQUENCE:{seq}\n")
                for i in range(seq, seq + 2):
                    parts += f"#EXTINF:{SLOT}.0,\n../parts/part{i}.ts?sig=qa%2Bpart{i}\n"
                if seq == len(segments) - 2:
                    parts += "#EXT-X-ENDLIST\n"
                row("window", 200, sequence=seq)
                self.respond(200, parts.encode(), PLAYLIST)
                return
            part = re.fullmatch(r"/nested/parts/part([0-7])\.ts", p.path)
            if part and p.query == f"sig=qa%2Bpart{part[1]}":
                i = int(part[1])
                payload = segments[i]
                requested = self.headers.get("Range")
                if requested is not None:
                    m = re.fullmatch(r"bytes=(\d+)-(\d*)", requested)
                    if not m:
                        self.respond(416)
                        return
                    start = int(m[1])
                    end = min(int(m[2]), len(payload) - 1) if m[2] else len(payload) - 1
                    if start > end:
                        self.respond(416)
                        return
                    row("segment", 206, index=i)
                    self.respond(206, payload[start:end + 1], "video/mp2t",
                                 (("Content-Range", f"bytes {start}-{end}/{len(payload)}"),))
                else:
                    row("segment", 200, index=i)
                    self.respond(200, payload, "video/mp2t")
                return
            row("path_or_fixture_query_rejected", 404)
            self.respond(404)

    server = http.server.ThreadingHTTPServer(("127.0.0.1", args.port), Handler)
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.minimum_version = ssl.TLSVersion.TLSv1_2
    ctx.load_cert_chain(args.cert, args.key)
    server.socket = ctx.wrap_socket(server.socket, server_side=True)
    server.serve_forever()


if __name__ == "__main__":
    p = argparse.ArgumentParser()
    p.add_argument("--media", type=pathlib.Path, required=True)
    p.add_argument("--port", type=int, default=18753)
    p.add_argument("--cert", required=True)
    p.add_argument("--key", required=True)
    serve(p.parse_args())
