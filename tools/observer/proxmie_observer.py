#!/usr/bin/env python3
"""Proxmie observer — continuous backup-task watching with user-owned delivery.

Runs on any host that can reach your Proxmox API and is *not* the machine you
want to detect going down. It polls read-only backup task evidence, dedupes by
task id, forwards start/finish events to your own delivery endpoint (ntfy or
Gotify — no hosted Proxmie account, no relay), and answers a small /status
JSON with its heartbeat and coverage so the app can show what it last saw.

Design constraints, deliberate and enforced here:
  * Read-only. Only GET requests go to Proxmox; a least-privilege token with
    Sys.Audit plus VM.Audit (or PVEAuditor) is enough.
  * User-owned delivery. The only outbound calls are to the configured
    Proxmox host and the configured delivery endpoint.
  * Bounded memory. Seen task ids cap at SEEN_LIMIT; the event log caps at
    EVENT_LIMIT; failed deliveries stay queued for a bounded number of retries.
  * Honest coverage. A node whose task list could not be read is reported as
    uncovered rather than treated as quiet; "no events" is never phrased as
    "everything is fine".
  * No secrets in logs. Tokens are never printed, and the status endpoint
    requires its own bearer token.

Config (JSON, see --config):
{
  "proxmox": {
    "url": "https://pve.example:8006",
    "token_id": "proxmie-observer@pve!readonly",
    "token_secret": "…",
    "verify_tls": true,
    "ca_cert": null
  },
  "delivery": {
    "kind": "ntfy",                      // "ntfy" or "gotify"
    "url": "https://ntfy.sh/your-topic", // gotify: your server URL
    "token": null                        // gotify requires its app token
  },
  "poll_seconds": 60,
  "state_file": "observer-state.json",
  "status": {"bind": "127.0.0.1", "port": 8791, "token": "…"} // token required
}

Run:  python3 proxmie_observer.py --config observer-config.json
"""

from __future__ import annotations

import argparse
import json
import os
import ssl
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

VERSION = "1.0.0"
SEEN_LIMIT = 500
EVENT_LIMIT = 50
PENDING_LIMIT = 20
DELIVERY_ATTEMPTS = 3
HTTP_TIMEOUT = 20


class ConfigError(Exception):
    """Raised when the configuration cannot be used as written."""


def load_config(path):
    with open(path, "r", encoding="utf-8") as handle:
        raw = json.load(handle)
    proxmox = raw.get("proxmox") or {}
    for key in ("url", "token_id", "token_secret"):
        value = proxmox.get(key)
        if not isinstance(value, str) or not value.strip():
            raise ConfigError("proxmox.%s must be a non-empty string" % key)
    delivery = raw.get("delivery") or {}
    kind = delivery.get("kind")
    if kind not in ("ntfy", "gotify"):
        raise ConfigError("delivery.kind must be 'ntfy' or 'gotify'")
    url = delivery.get("url")
    if not isinstance(url, str) or not url.startswith(("http://", "https://")):
        raise ConfigError("delivery.url must be an http(s) URL")
    token = delivery.get("token")
    if kind == "gotify" and not isinstance(token, str):
        raise ConfigError("gotify delivery requires delivery.token")
    poll = raw.get("poll_seconds", 60)
    if not isinstance(poll, int) or poll < 10:
        raise ConfigError("poll_seconds must be an integer of at least 10")
    status = raw.get("status") or {}
    status_token = status.get("token")
    if not isinstance(status_token, str) or len(status_token) < 16:
        raise ConfigError("status.token must be at least 16 characters")
    return {
        "proxmox": {
            "url": proxmox["url"].rstrip("/"),
            "token_id": proxmox["token_id"].strip(),
            "token_secret": proxmox["token_secret"],
            "verify_tls": proxmox.get("verify_tls", True),
            "ca_cert": proxmox.get("ca_cert"),
        },
        "delivery": {"kind": kind, "url": url, "token": token},
        "poll_seconds": poll,
        "state_file": raw.get("state_file", "observer-state.json"),
        "status": {
            "bind": status.get("bind", "127.0.0.1"),
            "port": int(status.get("port", 8791)),
            "token": status_token,
        },
    }


class PveClient:
    """Minimal read-only Proxmox API client (GET only)."""

    def __init__(self, proxmox):
        self._base = proxmox["url"]
        self._auth = "PVEAPIToken=%s=%s" % (
            proxmox["token_id"],
            proxmox["token_secret"],
        )
        if proxmox.get("verify_tls", True):
            self._context = (
                ssl.create_default_context(cafile=proxmox.get("ca_cert"))
                if proxmox.get("ca_cert")
                else ssl.create_default_context()
            )
        else:
            # Explicitly opted out in config; the user owns this risk.
            self._context = ssl._create_unverified_context()  # noqa: SLF001

    def get(self, path):
        url = "%s/api2/json/%s" % (self._base, path)
        request = urllib.request.Request(url, method="GET")
        request.add_header("Authorization", self._auth)
        request.add_header("Accept", "application/json")
        with urllib.request.urlopen(
            request, timeout=HTTP_TIMEOUT, context=self._context
        ) as response:
            payload = json.loads(response.read().decode("utf-8"))
        if not isinstance(payload, dict) or "data" not in payload:
            raise ValueError("unexpected reply shape")
        return payload["data"]

    def nodes(self):
        data = self.get("nodes")
        return [entry for entry in data or [] if isinstance(entry, dict)]

    def backup_tasks(self, node, limit=25):
        path = "nodes/%s/tasks?%s" % (
            urllib.parse.quote(node, safe=""),
            urllib.parse.urlencode(
                {"typefilter": "vzdump", "source": "all", "limit": limit}
            ),
        )
        data = self.get(path)
        return [entry for entry in data or [] if isinstance(entry, dict)]

    def task_status(self, node, upid):
        return self.get(
            "nodes/%s/tasks/%s/status"
            % (urllib.parse.quote(node, safe=""), urllib.parse.quote(upid, safe=""))
        )


def classify(status):
    """Mirror of the app's task parser: running, OK, WARNINGS:n, or failed."""
    state = status.get("status")
    exitstatus = status.get("exitstatus")
    if state == "running" and exitstatus is None:
        return "running"
    if state != "stopped":
        return None
    if exitstatus == "OK":
        return "succeeded"
    if not isinstance(exitstatus, str) or not exitstatus:
        return None
    if exitstatus.startswith("WARNINGS:") and exitstatus[9:].strip().isdigit():
        return "warning"
    return "failed"


def describe(upid, result, exitstatus=None):
    """One human line. Guest and node come from the UPID's own fields."""
    parts = upid.split(":")
    kind = parts[5] if len(parts) > 5 else "task"
    guest = parts[6] if len(parts) > 6 else "?"
    labels = {
        "running": "Backup started",
        "succeeded": "Backup finished OK",
        "warning": "Backup finished with warnings",
        "failed": "Backup failed",
    }
    line = "%s · %s %s" % (labels.get(result, "Backup outcome unknown"), kind, guest)
    if result in ("failed", "warning") and exitstatus:
        line += " · %s" % exitstatus[:120]
    return line


def deliver(config, message, title="Proxmie"):
    """Sends one message to the user's own endpoint. Returns True on success."""
    delivery = config["delivery"]
    if delivery["kind"] == "ntfy":
        request = urllib.request.Request(
            delivery["url"], data=message.encode("utf-8"), method="POST"
        )
        request.add_header("Title", title)
        if delivery.get("token"):
            request.add_header("Authorization", "Bearer %s" % delivery["token"])
    else:  # gotify
        url = delivery["url"].rstrip("/") + "/message"
        body = json.dumps(
            {"title": title, "message": message, "priority": 5}
        ).encode("utf-8")
        request = urllib.request.Request(url, data=body, method="POST")
        request.add_header("Content-Type", "application/json")
        request.add_header("X-Gotify-Key", delivery["token"])
    with urllib.request.urlopen(request, timeout=HTTP_TIMEOUT) as response:
        return 200 <= response.status < 300


class Observer:
    """Poll → dedupe → deliver, with bounded state and honest coverage."""

    def __init__(self, config, client, log=print):
        self._config = config
        self._client = client
        self._log = log
        self._lock = threading.Lock()
        self.state = self._load_state()
        self._stop = threading.Event()

    # ---- state -----------------------------------------------------------
    def _load_state(self):
        defaults = {
            "seen": {},
            "events": [],
            "pending": [],
            "last_poll_at": None,
            "last_success_at": None,
            "last_error": None,
            "consecutive_failures": 0,
            "nodes": [],
            "uncovered_nodes": [],
        }
        try:
            with open(self._config["state_file"], "r", encoding="utf-8") as fh:
                stored = json.load(fh)
        except (OSError, ValueError):
            return defaults
        if not isinstance(stored, dict):
            return defaults
        for key, value in defaults.items():
            stored.setdefault(key, value)
        return stored

    def _save_state(self):
        state = dict(self.state)
        state["seen"] = dict(list(state["seen"].items())[-SEEN_LIMIT:])
        state["events"] = state["events"][-EVENT_LIMIT:]
        state["pending"] = state["pending"][-PENDING_LIMIT:]
        path = self._config["state_file"]
        temporary = path + ".tmp"
        with open(temporary, "w", encoding="utf-8") as fh:
            json.dump(state, fh, indent=1)
        os.replace(temporary, path)

    # ---- one poll --------------------------------------------------------
    def poll_once(self):
        """Returns (new_events, uncovered_nodes). Never raises for a single
        node's failure; a full upstream failure is recorded and raised."""
        self._flush_pending()
        events = []
        uncovered = []
        node_names = []
        try:
            nodes = self._client.nodes()
        except Exception as error:  # upstream entirely unreachable
            with self._lock:
                self.state["last_poll_at"] = _stamp()
                self.state["last_error"] = _error_text(error)
                self.state["consecutive_failures"] += 1
                self._save_state()
            raise
        for node in nodes:
            name = node.get("node")
            if not isinstance(name, str) or not name:
                continue
            node_names.append(name)
            try:
                tasks = self._client.backup_tasks(name, limit=25)
            except Exception as error:
                uncovered.append({"node": name, "error": _error_text(error)})
                continue
            for task in tasks:
                upid = task.get("id")
                if not isinstance(upid, str) or not upid:
                    continue
                events.extend(self._consider(name, upid))
        now = _stamp()
        with self._lock:
            self.state["last_poll_at"] = now
            self.state["last_success_at"] = now
            self.state["last_error"] = None
            self.state["consecutive_failures"] = 0
            self.state["nodes"] = node_names
            self.state["uncovered_nodes"] = uncovered
            self.state["events"].extend(events)
            self.state["events"] = self.state["events"][-EVENT_LIMIT:]
            self._save_state()
        return events, uncovered

    def _consider(self, node, upid):
        seen = self.state["seen"]
        known = seen.get(upid)
        if known == "done":
            return []
        try:
            status = self._client.task_status(node, upid)
        except Exception:
            return []  # unreadable status: stay unknown, retry next poll
        result = classify(status)
        if result is None:
            return []
        if result == "running" and known is None:
            seen[upid] = "running"
            return self._emit(upid, "running")
        if result != "running":
            seen[upid] = "done"
            if known == "running" or known is None:
                return self._emit(upid, result, status.get("exitstatus"))
        return []

    def _emit(self, upid, result, exitstatus=None):
        event = {
            "at": _stamp(),
            "upid": upid,
            "result": result,
            "message": describe(upid, result, exitstatus),
        }
        self._deliver_or_queue(event)
        return [event]

    def _deliver_or_queue(self, event):
        try:
            deliver(self._config, event["message"])
            event["delivered"] = True
        except Exception as error:
            event["delivered"] = False
            event["delivery_error"] = _error_text(error)
            self.state["pending"].append(event)

    def _flush_pending(self):
        pending = self.state["pending"]
        if not pending:
            return
        remaining = []
        for event in pending:
            try:
                deliver(self._config, event["message"])
                event["delivered"] = True
                event.pop("delivery_error", None)
                self.state["events"].append(event)
            except Exception:
                remaining.append(event)
                if len(remaining) >= PENDING_LIMIT:
                    break
        self.state["pending"] = remaining

    # ---- loop ------------------------------------------------------------
    def run_forever(self):
        self._log("proxmie observer %s watching %s" % (VERSION, self._config["proxmox"]["url"]))
        while not self._stop.is_set():
            try:
                events, uncovered = self.poll_once()
                for event in events:
                    self._log(event["message"])
                for miss in uncovered:
                    self._log("node %s not covered: %s" % (miss["node"], miss["error"]))
            except Exception as error:
                self._log("poll failed: %s" % _error_text(error))
            self._stop.wait(self._config["poll_seconds"])

    def status(self):
        with self._lock:
            state = self.state
            return {
                "version": VERSION,
                "healthy": state["consecutive_failures"] == 0,
                "last_poll_at": state["last_poll_at"],
                "last_success_at": state["last_success_at"],
                "last_error": state["last_error"],
                "consecutive_failures": state["consecutive_failures"],
                "nodes": list(state["nodes"]),
                "uncovered_nodes": list(state["uncovered_nodes"]),
                "pending_deliveries": len(state["pending"]),
                "recent_events": list(state["events"][-20:]),
            }


def _stamp():
    return time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())


def _error_text(error):
    text = str(error) or error.__class__.__name__
    return text[:200]


def serve_status(observer, status_config, log=print):
    """A tiny HTTP endpoint the app can read. Everything except /status is
    404; everything without the bearer token is 401."""
    expected = "Bearer %s" % status_config["token"]

    class Handler(BaseHTTPRequestHandler):
        def do_GET(self):  # noqa: N802 (http.server API)
            if self.path.split("?", 1)[0] != "/status":
                self.send_error(404)
                return
            if self.headers.get("Authorization") != expected:
                self.send_error(401)
                return
            body = json.dumps(observer.status()).encode("utf-8")
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def log_message(self, fmt, *args):  # keep the console quiet
            return

    server = ThreadingHTTPServer(
        (status_config["bind"], status_config["port"]), Handler
    )
    log(
        "status endpoint on http://%s:%d/status"
        % (status_config["bind"], status_config["port"])
    )
    thread = threading.Thread(target=server.serve_forever, daemon=True)
    thread.start()
    return server


def main(argv=None):
    parser = argparse.ArgumentParser(description="Proxmie self-hosted observer")
    parser.add_argument("--config", required=True, help="path to the JSON config")
    parser.add_argument(
        "--once",
        action="store_true",
        help="run one poll, print what happened, and exit",
    )
    arguments = parser.parse_args(argv)
    try:
        config = load_config(arguments.config)
    except (OSError, ValueError, ConfigError) as error:
        print("config error: %s" % _error_text(error), file=sys.stderr)
        return 2
    observer = Observer(config, PveClient(config["proxmox"]))
    if arguments.once:
        events, uncovered = observer.poll_once()
        for event in events:
            print(event["message"])
        for miss in uncovered:
            print("node %s not covered: %s" % (miss["node"], miss["error"]))
        return 0
    serve_status(observer, config["status"])
    try:
        observer.run_forever()
    except KeyboardInterrupt:
        print("stopped")
    return 0


if __name__ == "__main__":
    sys.exit(main())
