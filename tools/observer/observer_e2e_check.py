#!/usr/bin/env python3
"""Local end-to-end check for proxmie_observer.py (no real server involved).

Starts a mock Proxmox API and a mock ntfy receiver on loopback, then drives
the real observer through: first poll (start event), second poll (finish
event), third poll (no duplicate), and a live /status request with and
without the bearer token.

Run:  python3 tools/observer/observer_e2e_check.py
"""

from __future__ import annotations

import json
import os
import subprocess
import sys
import tempfile
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HERE = os.path.dirname(os.path.abspath(__file__))
OBSERVER = os.path.join(HERE, "proxmie_observer.py")
UPID = "UPID:pve1:0001:0002:0003:vzdump:100:root@pam:"
STATUS_TOKEN = "e2e-status-token-0123456789"

received: list[dict] = []
task_state = {"status": "running", "exitstatus": None}


class MockProxmox(BaseHTTPRequestHandler):
    def do_GET(self):  # noqa: N802
        if self.headers.get("Authorization") != "PVEAPIToken=token@pve!obs=secret":
            self.send_error(401)
            return
        # The observer percent-encodes the UPID like the app does.
        path = urllib.parse.unquote(self.path.split("?")[0])
        if path == "/api2/json/nodes":
            data = [{"node": "pve1", "status": "online"}]
        elif path == "/api2/json/nodes/pve1/tasks":
            data = [
                {
                    "id": UPID,
                    "node": "pve1",
                    "type": "vzdump",
                    "status": task_state["status"],
                }
            ]
        elif path == "/api2/json/nodes/pve1/tasks/%s/status" % UPID:
            data = dict(task_state)
            data["upid"] = UPID
        else:
            self.send_error(404)
            return
        body = json.dumps({"data": data}).encode("utf-8")
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def log_message(self, fmt, *args):
        return


class MockNtfy(BaseHTTPRequestHandler):
    def do_POST(self):  # noqa: N802
        length = int(self.headers.get("Content-Length", "0"))
        received.append(
            {
                "body": self.rfile.read(length).decode("utf-8"),
                "title": self.headers.get("Title"),
            }
        )
        self.send_response(200)
        self.send_header("Content-Length", "2")
        self.end_headers()
        self.wfile.write(b"ok")

    def log_message(self, fmt, *args):
        return


def start(handler, port):
    server = ThreadingHTTPServer(("127.0.0.1", port), handler)
    threading.Thread(target=server.serve_forever, daemon=True).start()
    return server


def run_observer(config_path, once=True):
    command = [sys.executable, OBSERVER, "--config", config_path]
    if once:
        command.append("--once")
    return subprocess.run(command, capture_output=True, text=True, timeout=60)


def main():
    proxmox = start(MockProxmox, 18711)
    ntfy = start(MockNtfy, 18712)
    with tempfile.TemporaryDirectory() as directory:
        config_path = os.path.join(directory, "config.json")
        state_path = os.path.join(directory, "state.json")
        with open(config_path, "w", encoding="utf-8") as fh:
            json.dump(
                {
                    "proxmox": {
                        "url": "http://127.0.0.1:18711",
                        "token_id": "token@pve!obs",
                        "token_secret": "secret",
                        "verify_tls": True,
                    },
                    "delivery": {
                        "kind": "ntfy",
                        "url": "http://127.0.0.1:18712/topic",
                    },
                    "poll_seconds": 10,
                    "state_file": state_path,
                    "status": {
                        "bind": "127.0.0.1",
                        "port": 18719,
                        "token": STATUS_TOKEN,
                    },
                },
                fh,
            )

        first = run_observer(config_path)
        assert first.returncode == 0, first.stderr
        assert len(received) == 1, received
        assert received[0]["body"] == "Backup started · vzdump 100", received[0]
        assert received[0]["title"] == "Proxmie"

        # Second poll with the task still running: nothing new, nothing resent.
        run_observer(config_path)
        assert len(received) == 1, "a running task must not re-notify"

        # Task finishes OK: exactly one finish event.
        task_state["status"] = "stopped"
        task_state["exitstatus"] = "OK"
        third = run_observer(config_path)
        assert third.returncode == 0, third.stderr
        assert len(received) == 2, received
        assert received[1]["body"] == "Backup finished OK · vzdump 100", received[1]

        # Fourth poll: the finished task is deduped and never re-sent.
        run_observer(config_path)
        assert len(received) == 2, "a finished task must never re-notify"

        # Live service: /status requires the token and reports coverage.
        service = subprocess.Popen(
            [sys.executable, OBSERVER, "--config", config_path],
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            text=True,
        )
        try:
            time.sleep(1.5)
            unauthorized = False
            try:
                urllib.request.urlopen(
                    "http://127.0.0.1:18719/status", timeout=5
                )
            except urllib.error.HTTPError as error:
                unauthorized = error.code == 401
            assert unauthorized, "/status must refuse a missing token"

            request = urllib.request.Request(
                "http://127.0.0.1:18719/status",
                headers={"Authorization": "Bearer %s" % STATUS_TOKEN},
            )
            with urllib.request.urlopen(request, timeout=10) as response:
                status = json.loads(response.read().decode("utf-8"))
            assert status["version"] == "1.0.0"
            assert status["nodes"] == ["pve1"], status["nodes"]
            assert status["uncovered_nodes"] == []
            assert status["healthy"] is True
            assert any(
                event["message"] == "Backup finished OK · vzdump 100"
                for event in status["recent_events"]
            ), status["recent_events"]
        finally:
            service.terminate()
            service.wait(timeout=10)

    proxmox.shutdown()
    ntfy.shutdown()
    print("observer e2e: all checks passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
