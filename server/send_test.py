#!/usr/bin/env python3
"""Send a test notification through the demo server's HTTP endpoint."""

from __future__ import annotations

import argparse
import json
import os
import sys
import urllib.error
import urllib.request


def main() -> int:
    if hasattr(sys.stdout, "reconfigure"):
        sys.stdout.reconfigure(encoding="utf-8", errors="replace")
        sys.stderr.reconfigure(encoding="utf-8", errors="replace")

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("message", help="notification body")
    parser.add_argument("--title", default="测试消息", help="notification title")
    parser.add_argument(
        "--url",
        default="http://127.0.0.1:8788/send",
        help="send endpoint (default: http://127.0.0.1:8788/send)",
    )
    parser.add_argument(
        "--token",
        default=os.environ.get("NOTIFIER_TOKEN", ""),
        help="shared secret; also read from NOTIFIER_TOKEN",
    )
    args = parser.parse_args()

    payload = json.dumps(
        {"title": args.title, "body": args.message}, ensure_ascii=False
    ).encode("utf-8")
    request = urllib.request.Request(
        args.url,
        data=payload,
        method="POST",
        headers={"Content-Type": "application/json; charset=utf-8"},
    )
    if args.token:
        request.add_header("Authorization", "Bearer " + args.token)

    try:
        with urllib.request.urlopen(request, timeout=10) as response:
            print(response.read().decode("utf-8"))
    except urllib.error.HTTPError as exc:
        print(f"HTTP {exc.code}: {exc.read().decode('utf-8', 'replace')}", file=sys.stderr)
        return 1
    except urllib.error.URLError as exc:
        print(f"Cannot reach the server: {exc.reason}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
