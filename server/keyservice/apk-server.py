#!/usr/bin/env python3
"""Static apk dir server + /keyapi/ proxy to keyservice (127.0.0.1:8787).
Replaces plain `python -m http.server` for apk-download.service,
keeping identical static behavior for latest.json/APKs/site."""
import http.server, urllib.request, urllib.error, os
ROOT = "/var/www/apk"
class H(http.server.SimpleHTTPRequestHandler):
    def __init__(self, *a, **kw):
        super().__init__(*a, directory=ROOT, **kw)
    def _proxy(self):
        length = int(self.headers.get("Content-Length") or 0)
        body = self.rfile.read(length) if length else None
        req = urllib.request.Request(
            "http://127.0.0.1:8787" + self.path, data=body, method=self.command)
        for k in ("Content-Type", "Authorization", "CF-Connecting-IP"):
            if self.headers.get(k):
                req.add_header(k, self.headers[k])
        try:
            with urllib.request.urlopen(req, timeout=20) as r:
                data, code = r.read(), r.status
        except urllib.error.HTTPError as e:
            data, code = e.read(), e.code
        except Exception:
            data, code = b'{"error":"key service unavailable"}', 502
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Cache-Control", "no-store")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)
    def do_GET(self):
        self._proxy() if self.path.startswith("/keyapi/") else super().do_GET()
    def do_POST(self):
        self._proxy() if self.path.startswith("/keyapi/") else self.send_error(405)
    def log_message(self, fmt, *args):
        pass
if __name__ == "__main__":
    http.server.ThreadingHTTPServer(("0.0.0.0", 80), H).serve_forever()
