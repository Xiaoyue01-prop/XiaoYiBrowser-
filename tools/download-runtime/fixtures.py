#!/usr/bin/env python3
"""Disposable download fixtures. Serve with TLS, or behind a trusted HTTPS reverse proxy."""
import argparse
import base64
import hashlib
import html
import io
import re
import ssl
import time
import zipfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PNG = base64.b64decode(
    "iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAIAAACQd1PeAAAADElEQVR4nGNIbvoPAAMwAeXv8WT5AAAAAElFTkSuQmCC"
)


def make_pdf():
    objects = [
        b"<< /Type /Catalog /Pages 2 0 R >>",
        b"<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
        b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 200 200] >>",
    ]
    output = bytearray(b"%PDF-1.4\n")
    offsets = [0]
    for number, entry in enumerate(objects, 1):
        offsets.append(len(output))
        output.extend(f"{number} 0 obj\n".encode() + entry + b"\nendobj\n")
    xref = len(output)
    output.extend(f"xref\n0 {len(offsets)}\n0000000000 65535 f \n".encode())
    for offset in offsets[1:]:
        output.extend(f"{offset:010d} 00000 n \n".encode())
    output.extend(f"trailer\n<< /Size {len(offsets)} /Root 1 0 R >>\nstartxref\n{xref}\n%%EOF\n".encode())
    return bytes(output)


archive = io.BytesIO()
with zipfile.ZipFile(archive, "w") as zf:
    zf.writestr(zipfile.ZipInfo("fixture.txt"), b"Summit download fixture\n")

FIXTURES = {
    "image": ("image/png", "summit-image.png", PNG),
    "pdf": ("application/pdf", "summit-document.pdf", make_pdf()),
    "zip": ("application/zip", "summit-archive.zip", archive.getvalue()),
    "large": ("application/octet-stream", "summit-large.bin", bytes(range(256)) * (64 * 1024)),
    "cookie": ("application/zip", "summit-cookie.zip", archive.getvalue()),
}
HASHES = {key: hashlib.sha256(fixture[2]).hexdigest() for key, fixture in FIXTURES.items()}


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *_args):
        pass

    def do_GET(self):
        if self.path == "/":
            links = "".join(
                f'<li><a href="/download/{key}">{html.escape(key)}</a> — {digest}</li>'
                for key, digest in HASHES.items()
            )
            page = (
                '<!doctype html><meta charset="utf-8"><title>Summit download fixtures</title>'
                '<img src="/pixel.png" alt="Fixture image" width="72" height="72">'
                f'<ul>{links}<li><a href="/redirect">Same-origin HTTPS redirect to ZIP</a></li>'
                '<li><a href="/missing">HTTP 404</a></li></ul>'
            ).encode()
            self.send_response(200)
            self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Set-Cookie", "summit_fixture=ok; Path=/; Secure; HttpOnly; SameSite=Lax")
            self.send_header("Content-Length", str(len(page)))
            self.end_headers()
            self.wfile.write(page)
            return
        if self.path == "/pixel.png":
            self.send_response(200)
            self.send_header("Content-Type", "image/png")
            self.send_header("Content-Length", str(len(PNG)))
            self.end_headers()
            self.wfile.write(PNG)
            return
        if self.path == "/redirect":
            self.send_response(302)
            self.send_header("Location", "/download/zip")
            self.end_headers()
            return
        key = self.path.removeprefix("/download/") if self.path.startswith("/download/") else ""
        if key not in FIXTURES:
            self.send_error(404)
            return
        if key == "cookie" and "summit_fixture=ok" not in self.headers.get("Cookie", "").split("; "):
            self.send_error(403)
            return

        mime, name, payload = FIXTURES[key]
        etag = f'"{HASHES[key]}"'
        offset = 0
        range_header = self.headers.get("Range")
        partial = bool(range_header and self.headers.get("If-Match", etag) == etag)
        if partial:
            match = re.fullmatch(r"bytes=([0-9]{1,12})-", range_header)
            if match is None or int(match[1]) >= len(payload):
                self.send_response(416)
                self.send_header("Content-Range", f"bytes */{len(payload)}")
                self.end_headers()
                return
            offset = int(match[1])

        self.send_response(206 if partial else 200)
        if partial:
            self.send_header("Content-Range", f"bytes {offset}-{len(payload) - 1}/{len(payload)}")
        self.send_header("Content-Type", mime)
        self.send_header("Content-Disposition", f'attachment; filename="{name}"')
        self.send_header("Content-Length", str(len(payload) - offset))
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("ETag", etag)
        self.end_headers()
        try:
            for start in range(offset, len(payload), 65536):
                self.wfile.write(payload[start:start + 65536])
                if key == "large":
                    time.sleep(0.12)
        except (BrokenPipeError, ConnectionResetError):
            pass


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--bind", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--cert", help="PEM certificate and chain trusted by the Android device")
    parser.add_argument("--key", help="PEM private key")
    args = parser.parse_args()
    if bool(args.cert) != bool(args.key):
        parser.error("--cert and --key must be supplied together")
    with ThreadingHTTPServer((args.bind, args.port), Handler) as server:
        if args.cert:
            tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
            tls.load_cert_chain(args.cert, args.key)
            server.socket = tls.wrap_socket(server.socket, server_side=True)
        print(f"Fixture server on port {server.server_port}", flush=True)
        server.serve_forever()


if __name__ == "__main__":
    main()
