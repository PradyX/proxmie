"""Loopback-only synthetic REST/WSS fixture for native connection validation.

Run this server, adb reverse tcp:18443 tcp:18443, then pass its public PIN as
--dart-define=VALIDATION_PIN=... to flutter run. No real server or secrets used.
"""
import hashlib
import base64
import json
import ssl
import subprocess
import shutil
import tempfile
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *_args):
        pass  # Never log request headers, bodies, or paths.

    def do_GET(self):
        if self.path == '/console-redirect':
            self.send_response(302)
            self.send_header('Location', 'https://localhost:18443/console')
            self.end_headers()
            return
        if self.path == '/console':
            key = self.headers.get('Sec-WebSocket-Key', '')
            accept = base64.b64encode(hashlib.sha1(
                (key + '258EAFA5-E914-47DA-95CA-C5AB0DC85B11').encode()
            ).digest()).decode()
            self.send_response(101)
            self.send_header('Upgrade', 'websocket')
            self.send_header('Connection', 'Upgrade')
            self.send_header('Sec-WebSocket-Accept', accept)
            self.send_header('Sec-WebSocket-Protocol', 'binary')
            self.end_headers()
            payload = b'synthetic-console'
            self.wfile.write(bytes([0x82, len(payload)]) + payload)
            self.wfile.flush()
            self.connection.settimeout(10)
            try:
                self.rfile.read(2)
                self.wfile.write(b'\x88\x00')
                self.wfile.flush()
            except (OSError, TimeoutError):
                pass
            self.close_connection = True
            return
        auth = self.headers.get("Authorization", "")
        if auth.endswith("=denied"):
            self.send_response(403)
            self.end_headers()
            return
        if auth.endswith("=redirect"):
            self.send_response(302)
            self.send_header("Location", "https://unverified.invalid")
            self.end_headers()
            return
        payload = {
            "/api2/json/access/permissions": {"/": {"Sys.Audit": 1, "VM.Audit": 1}},
            "/api2/json/version": {"version": "9.2.3", "release": "9.2"},
        }.get(self.path)
        self.send_response(200 if payload is not None else 404)
        self.send_header("Content-Type", "application/json")
        self.end_headers()
        self.wfile.write(json.dumps({"data": payload}).encode())


if __name__ == "__main__":
    with tempfile.TemporaryDirectory(prefix="proxmie-android-tls-") as temp:
        cert, key = Path(temp) / "cert.pem", Path(temp) / "key.pem"
        subprocess.run([
            shutil.which("openssl") or "openssl", "req", "-x509", "-newkey", "rsa:2048",
            "-sha256", "-nodes", "-keyout", str(key), "-out", str(cert),
            "-days", "1", "-subj", "/CN=synthetic-android-fixture",
        ], check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        der = ssl.PEM_cert_to_DER_cert(cert.read_text())
        print(f"VALIDATION_PIN={hashlib.sha256(der).hexdigest()}", flush=True)
        ctx = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
        ctx.load_cert_chain(cert, key)
        server = ThreadingHTTPServer(("127.0.0.1", 18443), Handler)
        server.socket = ctx.wrap_socket(server.socket, server_side=True)
        try:
            server.serve_forever()
        except KeyboardInterrupt:
            pass
        finally:
            server.server_close()
