#!/usr/bin/env python3
"""End-to-end test (W14): a booking made through the gateway must produce one audit record and one
live WebSocket alert, and so must its cancellation. Needs only Python 3.9+ (no packages).

Usage (from the repository root, with the stack running):
    python scripts/e2e-test.py

Options (environment variables): HOST (default localhost), GATEWAY_PORT (default: read from
docker compose, else 8080), OWNER_ID and PET_ID (default 6 and 7).
Exits 0 only when every step passes.
"""

import base64
import json
import os
import socket
import struct
import subprocess
import sys
import time
import urllib.error
import urllib.request

HOST = os.environ.get("HOST", "localhost")
OWNER_ID = int(os.environ.get("OWNER_ID", "6"))
PET_ID = int(os.environ.get("PET_ID", "7"))
TIMEOUT = 20


def gateway_port():
    if os.environ.get("GATEWAY_PORT"):
        return int(os.environ["GATEWAY_PORT"])
    try:
        out = subprocess.run(["docker", "compose", "port", "api-gateway", "8080"],
                             capture_output=True, text=True, timeout=30).stdout.strip()
        return int(out.rsplit(":", 1)[1]) if out else 8080
    except (OSError, ValueError, subprocess.SubprocessError):
        return 8080


PORT = gateway_port()
BASE = f"http://{HOST}:{PORT}"


class StompOverWebSocket:
    """The smallest WebSocket and STOMP client that can subscribe and read messages."""

    def __init__(self, host, port, path):
        self.sock = socket.create_connection((host, port), timeout=TIMEOUT)
        key = base64.b64encode(os.urandom(16)).decode()
        self.sock.sendall((f"GET {path} HTTP/1.1\r\nHost: {host}:{port}\r\nUpgrade: websocket\r\n"
                           f"Connection: Upgrade\r\nSec-WebSocket-Key: {key}\r\n"
                           "Sec-WebSocket-Version: 13\r\nSec-WebSocket-Protocol: v12.stomp\r\n\r\n").encode())
        head = b""
        while b"\r\n\r\n" not in head:
            chunk = self.sock.recv(1)
            if not chunk:
                raise ConnectionError("connection closed during the WebSocket handshake")
            head += chunk
        status = head.split(b"\r\n", 1)[0].decode()
        if " 101 " not in status:
            raise ConnectionError(f"WebSocket upgrade refused: {status}")
        self.pending = ""

    def _send_text(self, text):
        payload = text.encode()
        mask = os.urandom(4)
        header = bytes([0x81])
        if len(payload) < 126:
            header += bytes([0x80 | len(payload)])
        else:
            header += bytes([0x80 | 126]) + struct.pack(">H", len(payload))
        self.sock.sendall(header + mask + bytes(b ^ mask[i % 4] for i, b in enumerate(payload)))

    def _recv_exact(self, n):
        data = b""
        while len(data) < n:
            chunk = self.sock.recv(n - len(data))
            if not chunk:
                raise ConnectionError("WebSocket closed")
            data += chunk
        return data

    def _recv_text(self):
        while True:
            first, second = self._recv_exact(2)
            length = second & 0x7F
            if length == 126:
                length = struct.unpack(">H", self._recv_exact(2))[0]
            elif length == 127:
                length = struct.unpack(">Q", self._recv_exact(8))[0]
            payload = self._recv_exact(length)
            opcode = first & 0x0F
            if opcode == 0x8:
                raise ConnectionError("WebSocket closed by the server")
            if opcode in (0x1, 0x0):
                return payload.decode()

    def send_frame(self, command, headers):
        lines = [command] + [f"{k}:{v}" for k, v in headers.items()]
        self._send_text("\n".join(lines) + "\n\n\x00")

    def next_frame(self, deadline):
        """Returns (command, body) of the next STOMP frame, or None at the deadline."""
        while "\x00" not in self.pending:
            remaining = deadline - time.monotonic()
            if remaining <= 0:
                return None
            self.sock.settimeout(remaining)
            try:
                self.pending += self._recv_text()
            except socket.timeout:
                return None
        frame, self.pending = self.pending.split("\x00", 1)
        frame = frame.lstrip("\r\n")
        head, _, body = frame.partition("\n\n")
        return head.split("\n", 1)[0], body

    def close(self):
        try:
            self.sock.close()
        except OSError:
            pass


def http(method, path, body=None):
    data = json.dumps(body).encode() if body is not None else None
    request = urllib.request.Request(BASE + path, data=data, method=method,
                                     headers={"Content-Type": "application/json"} if data else {})
    try:
        with urllib.request.urlopen(request, timeout=TIMEOUT) as response:
            return response.status, json.loads(response.read() or b"null")
    except urllib.error.HTTPError as error:
        return error.code, None


passed = 0
failed = 0


def check(name, ok, detail):
    global passed, failed
    if ok:
        passed += 1
    else:
        failed += 1
    print(f"[{'PASS' if ok else 'FAIL'}] {name:<44} {detail}")
    return ok


def await_alert(client, description, event_type, seconds=20):
    deadline = time.monotonic() + seconds
    while True:
        frame = client.next_frame(deadline)
        if frame is None:
            return None
        command, body = frame
        if command != "MESSAGE":
            continue
        alert = json.loads(body)
        if alert.get("description") == description and alert.get("eventType") == event_type:
            return alert


def audit_rows(description):
    status, rows = http("GET", f"/api/alert/audit?petId={PET_ID}&limit=500")
    return [r for r in (rows or []) if r.get("description") == description] if status == 200 else None


def await_rows(description, count, seconds=20):
    deadline = time.monotonic() + seconds
    rows = []
    while time.monotonic() < deadline:
        rows = audit_rows(description) or []
        if len(rows) >= count:
            break
        time.sleep(1)
    time.sleep(2)  # a duplicate arriving just after would still be seen
    return audit_rows(description) or []


print(f"End-to-end test against {BASE}")
description = f"e2e-{int(time.time())}-{os.getpid()}"

client = StompOverWebSocket(HOST, PORT, "/ws")
client.send_frame("CONNECT", {"accept-version": "1.2", "host": HOST, "heart-beat": "0,0"})
connected = client.next_frame(time.monotonic() + TIMEOUT)
if not check("WebSocket and STOMP connection", connected is not None and connected[0] == "CONNECTED",
             "through the gateway's /ws route"):
    sys.exit(1)
client.send_frame("SUBSCRIBE", {"id": "e2e", "destination": "/topic/notifications"})
time.sleep(1)  # a subscription has no acknowledgement

status, visit = http("POST", f"/api/visit/owners/{OWNER_ID}/pets/{PET_ID}/visits",
                     {"date": "2026-12-24", "description": description, "visitType": "EMERGENCY"})
check("book an EMERGENCY visit", status == 201, f"HTTP {status}")
visit_id = (visit or {}).get("id")

alert = await_alert(client, description, "VISIT_SCHEDULED")
check("live alert for the booking", alert is not None and alert.get("severity") == "EMERGENCY",
      f"severity {alert.get('severity') if alert else 'none'}")
rows = await_rows(description, 1)
check("exactly one audit record for the booking", len(rows) == 1 and rows[0]["eventType"] == "VISIT_SCHEDULED",
      f"{len(rows)} record(s)")

status, _ = http("PUT", f"/api/visit/owners/{OWNER_ID}/pets/{PET_ID}/visits/{visit_id}/cancel")
check("cancel the visit", status == 200, f"HTTP {status}")
alert = await_alert(client, description, "VISIT_CANCELLED")
check("live alert for the cancellation", alert is not None, "VISIT_CANCELLED" if alert else "none")
rows = await_rows(description, 2)
check("exactly one audit record for the cancellation",
      len([r for r in rows if r["eventType"] == "VISIT_CANCELLED"]) == 1, f"{len(rows)} record(s) in total")

client.close()
print()
print(f"RESULT: {passed}/{passed + failed} {'PASS' if failed == 0 else 'passed, ' + str(failed) + ' FAILED'}")
sys.exit(0 if failed == 0 else 1)
