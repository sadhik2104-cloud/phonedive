#!/usr/bin/env python3
"""HTTPS receiver for SADHIK JARVIS encrypted LAN memory snapshots.

Run on a trusted LAN host:
  JARVIS_BACKUP_TOKEN='use-a-long-random-token' python3 jarvis_lan_backup_receiver.py \
      --cert /path/to/fullchain.pem --key /path/to/privkey.pem --out ./jarvis-backups

Set JARVIS Settings > Integrations URL to:
  https://HOST:8765/jarvis/backup

The app appends /latest for restore. The encrypted memory blob is bound to the
Android Keystore key on the phone that created it; it is not a portable migration file.
"""
from __future__ import annotations

import argparse
import datetime as dt
import json
import os
import secrets
import ssl
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

MAX_BODY = 2 * 1024 * 1024


def make_handler(out_dir: Path, bearer: str):
    class Handler(BaseHTTPRequestHandler):
        def _authorized(self) -> bool:
            supplied = self.headers.get("Authorization", "").removeprefix("Bearer ").strip()
            return bool(bearer) and secrets.compare_digest(supplied, bearer)

        def _json(self, code: int, value: dict) -> None:
            body = json.dumps(value, separators=(",", ":")).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(body)))
            self.end_headers()
            self.wfile.write(body)

        def do_POST(self) -> None:
            if self.path != "/jarvis/backup":
                self.send_error(404)
                return
            if not self._authorized():
                self.send_error(401)
                return
            try:
                length = int(self.headers.get("Content-Length", "0"))
                if length <= 0 or length > MAX_BODY:
                    self.send_error(413)
                    return
                payload = json.loads(self.rfile.read(length))
                if not isinstance(payload, dict) or payload.get("schema_version") != 1:
                    self.send_error(400, "Invalid backup payload")
                    return
                if not payload.get("encrypted_memory_blob"):
                    self.send_error(400, "Missing encrypted memory blob")
                    return
                if payload.get("included_api_keys") or payload.get("included_raw_voice_transcripts"):
                    self.send_error(400, "Unexpected sensitive data in backup")
                    return
                stamp = dt.datetime.now(dt.timezone.utc).strftime("%Y%m%dT%H%M%S%fZ")
                target = out_dir / ("jarvis-memory-" + stamp + ".json")
                target.write_text(json.dumps(payload, separators=(",", ":")), encoding="utf-8")
                self._json(201, {"saved": True})
            except (ValueError, TypeError, json.JSONDecodeError):
                self.send_error(400, "Invalid JSON")

        def do_GET(self) -> None:
            if self.path != "/jarvis/backup/latest":
                self.send_error(404)
                return
            if not self._authorized():
                self.send_error(401)
                return
            backups = sorted(out_dir.glob("jarvis-memory-*.json"), reverse=True)
            if not backups:
                self.send_error(404, "No backup available")
                return
            try:
                self._json(200, json.loads(backups[0].read_text(encoding="utf-8")))
            except (OSError, ValueError, json.JSONDecodeError):
                self.send_error(500, "Could not read latest backup")

        def log_message(self, fmt: str, *args) -> None:
            # Never log Authorization headers, credentials or request payload contents.
            print("%s - %s" % (self.address_string(), fmt % args))

    return Handler


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--host", default="0.0.0.0")
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--cert", required=True)
    parser.add_argument("--key", required=True)
    parser.add_argument("--out", default="./jarvis-backups")
    args = parser.parse_args()

    bearer = os.environ.get("JARVIS_BACKUP_TOKEN", "")
    if len(bearer) < 24:
        raise SystemExit("Set JARVIS_BACKUP_TOKEN to a random secret of at least 24 characters.")

    out_dir = Path(args.out).expanduser().resolve()
    out_dir.mkdir(parents=True, exist_ok=True)
    server = ThreadingHTTPServer((args.host, args.port), make_handler(out_dir, bearer))
    tls = ssl.SSLContext(ssl.PROTOCOL_TLS_SERVER)
    tls.minimum_version = ssl.TLSVersion.TLSv1_2
    tls.load_cert_chain(args.cert, args.key)
    server.socket = tls.wrap_socket(server.socket, server_side=True)
    print("SADHIK JARVIS HTTPS backup receiver listening on %s:%s" % (args.host, args.port))
    server.serve_forever()


if __name__ == "__main__":
    main()
