#!/usr/bin/env python3
"""Local TLS/media origin. Logs orthogonal type/config/status only; never request URL or headers."""
import argparse
import http.server
import json
import pathlib
import re
import ssl


def serve(args):
    files = {
        "/live.flv": ("video/x-flv", (args.media / "live.flv").read_bytes()),
        "/index.m3u8": ("application/vnd.apple.mpegurl", b"#EXTM3U\n#EXT-X-VERSION:3\n#EXT-X-TARGETDURATION:6\n#EXT-X-MEDIA-SEQUENCE:0\n#EXTINF:6.0,\n/live.ts\n#EXT-X-ENDLIST\n"),
        "/live.ts": ("video/mp2t", (args.media / "live.ts").read_bytes()),
    }

    class Handler(http.server.BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def log_message(self, *_):
            pass

        def do_GET(self):
            item = files.get(self.path)
            if item is None:
                self.send_error(404)
                return
            kind, data = item
            if self.headers.get("Referer") != "https://www.bilibili.com/" or self.headers.get("User-Agent") != "FixtureProbe":
                self.send_error(403)
                return
            code, begin = 200, 0
            raw_range = self.headers.get("Range")
            if raw_range:
                match = re.fullmatch(r"bytes=(\d+)-", raw_range)
                if not match or int(match.group(1)) >= len(data):
                    self.send_error(416)
                    return
                code, begin = 206, int(match.group(1))
            self.send_response(code)
            self.send_header("Content-Type", kind)
            self.send_header("Content-Length", str(len(data) - begin))
            self.send_header("Connection", "close")
            if code == 206:
                self.send_header("Content-Range", f"bytes {begin}-{len(data) - 1}/{len(data)}")
            try:
                self.end_headers()
                self.wfile.write(data[begin:])
            except (BrokenPipeError, ConnectionResetError, ssl.SSLError):
                pass
            print(json.dumps(dict(lane=args.lane, kind=kind, status=code, range=raw_range is not None, tls=self.connection.version(),
                                  ua_expected=self.headers.get("User-Agent") == "FixtureProbe",
                                  referer_expected=self.headers.get("Referer") == "https://www.bilibili.com/",
                                  cookie_present="Cookie" in self.headers)), flush=True)

    host = http.server.ThreadingHTTPServer(("127.0.0.1", args.port), Handler)
    ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    ctx.minimum_version = ctx.maximum_version = ssl.TLSVersion.TLSv1_2
    ctx.load_cert_chain(args.cert, args.key)
    host.socket = ctx.wrap_socket(host.socket, server_side=True)
    host.serve_forever()


if __name__ == "__main__":
    p = argparse.ArgumentParser(description=__doc__)
    p.add_argument("--media", type=pathlib.Path, required=True)
    p.add_argument("--cert", required=True)
    p.add_argument("--key", required=True)
    p.add_argument("--port", type=int, required=True)
    p.add_argument("--lane", choices=("rsa", "p521"), required=True)
    serve(p.parse_args())
