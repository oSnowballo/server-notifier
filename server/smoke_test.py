#!/usr/bin/env python3
"""End-to-end smoke test for server.py (requires websockets>=15)."""

from __future__ import annotations

import json
import socket
import subprocess
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

from websockets.exceptions import InvalidStatus
from websockets.sync.client import connect

SERVER_DIR = Path(__file__).resolve().parent
TOKEN = "smoke-test-token"


def free_port() -> int:
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


def request(method, url, body=None, headers=None):
    req = urllib.request.Request(url, data=body, method=method, headers=headers or {})
    try:
        with urllib.request.urlopen(req, timeout=10) as resp:
            return resp.status, json.loads(resp.read().decode("utf-8"))
    except urllib.error.HTTPError as exc:
        return exc.code, None


def wait_for(predicate, what, timeout=8.0):
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        value = predicate()
        if value:
            return value
        time.sleep(0.1)
    raise AssertionError(f"timed out waiting for {what}")


def main() -> int:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
    ws_port, http_port = free_port(), free_port()
    base = f"http://127.0.0.1:{http_port}"
    proc = subprocess.Popen(
        [
            sys.executable,
            str(SERVER_DIR / "server.py"),
            "--port",
            str(ws_port),
            "--http-port",
            str(http_port),
            "--token",
            TOKEN,
        ],
        stdout=subprocess.PIPE,
        stderr=subprocess.STDOUT,
        text=True,
        encoding="utf-8",
        errors="replace",
    )
    clients = []
    try:
        wait_for(
            lambda: request("GET", base + "/health")[0] == 200
            if _server_alive(proc)
            else _fail_if_dead(proc),
            "server /health",
        )
        auth = {"Authorization": "Bearer " + TOKEN}
        ws_url = f"ws://127.0.0.1:{ws_port}/ws"

        # Rejected handshake for a missing token.
        try:
            connect(ws_url, additional_headers={"Authorization": "Bearer wrong"}, open_timeout=5)
        except InvalidStatus as exc:
            assert exc.response.status_code == 401, exc.response.status_code
        else:
            raise AssertionError("websocket without valid token should be rejected")

        first = connect(ws_url, additional_headers=auth, open_timeout=5)
        clients.append(first)
        second = connect(ws_url, additional_headers=auth, open_timeout=5)
        clients.append(second)
        health = wait_for(
            lambda: (r := request("GET", base + "/health"))[0] == 200
            and r[1]
            and r[1].get("clients") == 2
            and r[1],
            "two connected clients",
        )
        assert health["ok"] is True

        body = json.dumps(
            {"title": "构建通知", "body": "第一条消息 🎉"}, ensure_ascii=False
        ).encode("utf-8")
        status, result = request(
            "POST",
            base + "/send",
            body,
            {**auth, "Content-Type": "application/json; charset=utf-8"},
        )
        assert status == 200 and result == {"ok": True, "delivered": 2}, (status, result)
        for client in clients:
            assert json.loads(client.recv(timeout=5)) == {
                "title": "构建通知",
                "body": "第一条消息 🎉",
            }

        # Plain-text body with the default title.
        status, result = request(
            "POST",
            base + "/send",
            "纯文本消息".encode("utf-8"),
            {**auth, "Content-Type": "text/plain"},
        )
        assert status == 200 and result == {"ok": True, "delivered": 2}, (status, result)
        for client in clients:
            assert json.loads(client.recv(timeout=5)) == {
                "title": "服务器消息",
                "body": "纯文本消息",
            }

        # Error handling.
        assert request("POST", base + "/send", body, {"Content-Type": "application/json"})[0] == 401
        assert request(
            "POST",
            base + "/send",
            b"{not json",
            {**auth, "Content-Type": "application/json"},
        )[0] == 400
        assert request(
            "POST",
            base + "/send",
            b'{"title":"x"}',
            {**auth, "Content-Type": "application/json"},
        )[0] == 400
        assert request("POST", base + "/send", b"", {**auth, "Content-Type": "text/plain"})[0] == 400

        second.close()
        wait_for(
            lambda: (r := request("GET", base + "/health"))[0] == 200
            and r[1]
            and r[1].get("clients") == 1,
            "client disconnect",
        )
        status, result = request(
            "POST",
            base + "/send",
            body,
            {**auth, "Content-Type": "application/json"},
        )
        assert status == 200 and result == {"ok": True, "delivered": 1}, (status, result)
        assert json.loads(first.recv(timeout=5))["title"] == "构建通知"
        print("SMOKE TEST PASSED: auth, broadcast, plain text, errors, disconnect")
        return 0
    finally:
        for client in clients:
            try:
                client.close()
            except Exception:
                pass
        proc.terminate()
        try:
            output, _ = proc.communicate(timeout=8)
        except subprocess.TimeoutExpired:
            proc.kill()
            output, _ = proc.communicate()
        if proc.returncode not in (0, 1):
            print(f"server exit code: {proc.returncode}")
        if "--verbose" in sys.argv and output:
            print(output)


def _server_alive(proc: subprocess.Popen) -> bool:
    return proc.poll() is None


def _fail_if_dead(proc: subprocess.Popen) -> bool:
    output = proc.stdout.read() if proc.stdout else ""
    raise AssertionError(f"server exited early ({proc.returncode}): {output}")


if __name__ == "__main__":
    raise SystemExit(main())
