#!/usr/bin/env python3
"""Tiny WebSocket fan-out server + HTTP send endpoint for ServerNotifier.

Run:
    python server.py --token change-me

Android connects to ws://<host>:8787/ws with "Authorization: Bearer <token>".
Send a message from another terminal:
    python send_test.py "测试消息"
or POST JSON to http://127.0.0.1:8788/send.
"""

from __future__ import annotations

import argparse
import asyncio
import hmac
import json
import os
import sys
import threading
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import urlparse

from websockets.asyncio.server import serve
from websockets.exceptions import ConnectionClosed

MAX_BODY_BYTES = 64 * 1024
DEFAULT_TITLE = "服务器消息"

TOKEN = ""
LOOP: asyncio.AbstractEventLoop | None = None
CLIENTS: set = set()


def _authorized(header: str | None) -> bool:
    if not TOKEN:
        return True
    return hmac.compare_digest(header or "", "Bearer " + TOKEN)


def _process_request(connection, request):
    path = request.path.split("?", 1)[0]
    if path != "/ws":
        return connection.respond(HTTPStatus.NOT_FOUND, "Not found\n")
    if not _authorized(request.headers.get("Authorization")):
        return connection.respond(HTTPStatus.UNAUTHORIZED, "Unauthorized\n")
    return None


async def _ws_handler(websocket):
    CLIENTS.add(websocket)
    peer = websocket.remote_address
    print(f"[ws] client connected: {peer} ({len(CLIENTS)} total)", flush=True)
    try:
        # The phone only receives; discard anything it might send.
        async for _ in websocket:
            pass
    except ConnectionClosed:
        pass
    finally:
        CLIENTS.discard(websocket)
        print(f"[ws] client disconnected: {peer} ({len(CLIENTS)} total)", flush=True)


async def _broadcast(payload: str) -> int:
    delivered = 0
    for websocket in list(CLIENTS):
        try:
            await websocket.send(payload)
            delivered += 1
        except ConnectionClosed:
            CLIENTS.discard(websocket)
    return delivered


class ControlHandler(BaseHTTPRequestHandler):
    server_version = "ServerNotifierDemo/1.0"

    def log_message(self, fmt, *args):
        # Keep the console readable; our own logs cover connections and sends.
        pass

    def _send_json(self, status: int, data: dict) -> None:
        body = json.dumps(data, ensure_ascii=False).encode("utf-8")
        self.send_response(status)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(body)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(body)

    def do_GET(self):
        if urlparse(self.path).path == "/health":
            self._send_json(HTTPStatus.OK, {"ok": True, "clients": len(CLIENTS)})
            return
        self._send_json(HTTPStatus.NOT_FOUND, {"ok": False, "error": "Not found"})

    def do_POST(self):
        if urlparse(self.path).path != "/send":
            self._send_json(HTTPStatus.NOT_FOUND, {"ok": False, "error": "Not found"})
            return
        if not _authorized(self.headers.get("Authorization")):
            self.send_response(HTTPStatus.UNAUTHORIZED)
            self.send_header("WWW-Authenticate", 'Bearer realm="ServerNotifier"')
            self.send_header("Content-Length", "0")
            self.end_headers()
            return

        try:
            length = int(self.headers.get("Content-Length", ""))
        except ValueError:
            length = -1
        if length <= 0:
            self._send_json(HTTPStatus.BAD_REQUEST, {"ok": False, "error": "Missing body"})
            return
        if length > MAX_BODY_BYTES:
            self._send_json(
                HTTPStatus.REQUEST_ENTITY_TOO_LARGE,
                {"ok": False, "error": "Body too large"},
            )
            return

        raw = self.rfile.read(length)
        content_type = self.headers.get("Content-Type", "").split(";", 1)[0].strip().lower()
        if content_type == "application/json":
            try:
                data = json.loads(raw.decode("utf-8"))
            except (UnicodeDecodeError, json.JSONDecodeError):
                self._send_json(HTTPStatus.BAD_REQUEST, {"ok": False, "error": "Invalid JSON"})
                return
            if not isinstance(data, dict):
                self._send_json(HTTPStatus.BAD_REQUEST, {"ok": False, "error": "JSON object required"})
                return
            title = data.get("title")
            if title is None or not str(title).strip():
                title = DEFAULT_TITLE
            else:
                title = str(title).strip()
            body = ""
            for key in ("body", "message", "content", "text"):
                value = data.get(key)
                if value is not None and str(value).strip():
                    body = str(value)
                    break
        else:
            title = DEFAULT_TITLE
            try:
                body = raw.decode("utf-8")
            except UnicodeDecodeError:
                self._send_json(HTTPStatus.BAD_REQUEST, {"ok": False, "error": "Body must be UTF-8"})
                return

        if not body.strip():
            self._send_json(HTTPStatus.BAD_REQUEST, {"ok": False, "error": "Message body is empty"})
            return

        payload = json.dumps({"title": title, "body": body}, ensure_ascii=False)
        try:
            delivered = asyncio.run_coroutine_threadsafe(_broadcast(payload), LOOP).result(timeout=5)
        except Exception as exc:  # keep the HTTP handler alive and report the problem
            self._send_json(HTTPStatus.INTERNAL_SERVER_ERROR, {"ok": False, "error": str(exc)})
            return

        print(f'[send] "{title}" -> {delivered} client(s)', flush=True)
        if delivered == 0:
            print("[send] no phone is connected yet", flush=True)
        self._send_json(HTTPStatus.OK, {"ok": True, "delivered": delivered})


class ControlServer(ThreadingHTTPServer):
    daemon_threads = True


async def _amain(args: argparse.Namespace) -> None:
    global LOOP, TOKEN
    TOKEN = args.token

    loop = asyncio.get_running_loop()
    LOOP = loop

    httpd = ControlServer((args.host, args.http_port), ControlHandler)
    thread = threading.Thread(target=httpd.serve_forever, name="control-http", daemon=True)
    thread.start()

    print(f"WebSocket:     ws://{args.host}:{args.port}/ws", flush=True)
    print(f"Send endpoint: http://{args.host}:{args.http_port}/send", flush=True)
    print("Token:         " + ("enabled" if TOKEN else "disabled (local demo only)"), flush=True)
    print("Press Ctrl+C to stop.\n", flush=True)

    try:
        async with serve(
            _ws_handler,
            args.host,
            args.port,
            process_request=_process_request,
            ping_interval=20,
            ping_timeout=20,
            server_header="ServerNotifierDemo/1.0",
        ):
            await loop.create_future()
    finally:
        httpd.shutdown()
        httpd.server_close()


def main() -> int:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
        sys.stderr.reconfigure(encoding="utf-8", errors="replace")

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--host", default="127.0.0.1", help="bind address (default: 127.0.0.1)")
    parser.add_argument("--port", type=int, default=8787, help="WebSocket port (default: 8787)")
    parser.add_argument("--http-port", type=int, default=8788, help="HTTP send port (default: 8788)")
    parser.add_argument(
        "--token",
        default=os.environ.get("NOTIFIER_TOKEN", ""),
        help="optional shared secret; also read from NOTIFIER_TOKEN",
    )
    args = parser.parse_args()

    if args.host not in ("127.0.0.1", "localhost", "::1") and not args.token:
        print(
            "Refusing to listen beyond localhost without --token. "
            "Use --token or bind 127.0.0.1 with adb reverse.",
            file=sys.stderr,
        )
        return 2

    try:
        asyncio.run(_amain(args))
    except KeyboardInterrupt:
        print("\nStopped.", flush=True)
    except OSError as exc:
        print(f"Could not start server: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
