#!/usr/bin/env python3
"""Static pack server for Orbit's emulator tests, with a request log.

    python3 -I apps/android/tools/e2e/e2e_server.py --root e2e-pack --port 8000 --log out/server-requests.jsonl

Serves the files in --root under /packs/ (packs.json and the pack files) with
HTTP Range support, which the app uses to resume downloads. The emulator
reaches the host as 10.0.2.2, so the app's pack URL is
http://10.0.2.2:<port>/packs/. Every request is appended to --log as one JSON
line (time, method, path, range, status, bytes), so CI can list exactly what
the app asked for. Standard library only; binds to 127.0.0.1 unless --bind is
given (the emulator's 10.0.2.2 is the host's loopback).
"""
import argparse
import json
import os
import posixpath
import re
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import unquote, urlsplit

CHUNK = 256 * 1024
TYPES = {".json": "application/json", ".pmtiles": "application/octet-stream", ".tar": "application/x-tar"}


class Handler(BaseHTTPRequestHandler):
    server_version = "orbit-e2e"
    protocol_version = "HTTP/1.1"

    def log_message(self, fmt, *args):  # the JSON log replaces the default stderr log
        pass

    def record(self, status, sent, **extra):
        entry = {"t": round(time.time(), 3), "client": self.client_address[0], "method": self.command,
                 "path": self.path, "status": status, "bytes": sent, **extra}
        with self.server.log_lock:
            if self.server.log_path:
                with open(self.server.log_path, "a", encoding="utf-8") as f:
                    f.write(json.dumps(entry) + "\n")

    def resolve(self):
        path = unquote(urlsplit(self.path).path)
        if not path.startswith("/packs/"):
            return None
        name = posixpath.basename(path)
        if not name or name != path[len("/packs/"):] or name.startswith("."):
            return None
        full = os.path.join(self.server.root, name)
        return full if os.path.isfile(full) else None

    def do_HEAD(self):
        self.do_GET(head=True)

    def do_GET(self, head=False):
        full = self.resolve()
        if full is None:
            self.send_error(404)
            self.record(404, 0)
            return
        size = os.path.getsize(full)
        start, end, status = 0, size - 1, 200
        rng = self.headers.get("Range")
        if rng:
            m = re.fullmatch(r"bytes=(\d*)-(\d*)", rng.strip())
            if not m or (not m.group(1) and not m.group(2)):
                self.send_error(416)
                self.record(416, 0, range=rng)
                return
            if m.group(1):
                start = int(m.group(1))
                end = int(m.group(2)) if m.group(2) else size - 1
            else:  # suffix range: last N bytes
                start = max(0, size - int(m.group(2)))
            end = min(end, size - 1)
            if start > end:
                self.send_response(416)
                self.send_header("Content-Range", f"bytes */{size}")
                self.send_header("Content-Length", "0")
                self.end_headers()
                self.record(416, 0, range=rng)
                return
            status = 206
        length = end - start + 1
        self.send_response(status)
        self.send_header("Content-Type", TYPES.get(os.path.splitext(full)[1], "application/octet-stream"))
        self.send_header("Content-Length", str(length))
        self.send_header("Accept-Ranges", "bytes")
        if status == 206:
            self.send_header("Content-Range", f"bytes {start}-{end}/{size}")
        self.end_headers()
        sent = 0
        if not head:
            with open(full, "rb") as f:
                f.seek(start)
                while sent < length:
                    buf = f.read(min(CHUNK, length - sent))
                    if not buf:
                        break
                    try:
                        self.wfile.write(buf)
                    except (BrokenPipeError, ConnectionResetError):
                        break
                    sent += len(buf)
        self.record(status, sent, **({"range": rng} if rng else {}))

    def do_POST(self):
        # Nothing here takes uploads: log the attempt (it would be a finding).
        n = int(self.headers.get("Content-Length") or 0)
        if n:
            self.rfile.read(min(n, 1 << 20))
        self.send_error(405)
        self.record(405, 0, body_bytes=n)


def main():
    ap = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    ap.add_argument("--root", required=True, help="directory with packs.json and the pack files")
    ap.add_argument("--port", type=int, default=8000)
    ap.add_argument("--bind", default="127.0.0.1")
    ap.add_argument("--log", help="append one JSON line per request to this file")
    a = ap.parse_args()
    if not os.path.isfile(os.path.join(a.root, "packs.json")):
        raise SystemExit(f"no packs.json in {a.root}")
    if a.log:
        os.makedirs(os.path.dirname(os.path.abspath(a.log)), exist_ok=True)
    httpd = ThreadingHTTPServer((a.bind, a.port), Handler)
    httpd.root = os.path.abspath(a.root)
    httpd.log_path = a.log
    httpd.log_lock = threading.Lock()
    httpd.daemon_threads = True
    print(f"serving {httpd.root} at http://{a.bind}:{a.port}/packs/", flush=True)
    httpd.serve_forever()


if __name__ == "__main__":
    main()
