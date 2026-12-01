#!/usr/bin/env python3
"""测试用模型包 HTTP 服务（仅用于 mock/CTS 的 App 联调）。"""

from __future__ import annotations

import argparse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
DEFAULT_FILE = ROOT / "dist/m20_piper.zip"
ROUTE = "/api/v1/model/m20_piper.zip"


class Handler(BaseHTTPRequestHandler):
    file: Path

    def do_GET(self) -> None:  # noqa: N802
        if self.path != ROUTE:
            self.send_error(404)
            return
        if not self.file.is_file():
            self.send_error(404, "build it with tools/model_bundle.py --zip dist/m20_piper.zip")
            return
        data = self.file.read_bytes()
        self.send_response(200)
        self.send_header("Content-Type", "application/zip")
        self.send_header("Content-Length", str(len(data)))
        self.send_header("Cache-Control", "no-store")
        self.end_headers()
        self.wfile.write(data)
        print(f"[model-http] GET {self.path} -> {len(data)} B", flush=True)

    def log_message(self, *_args) -> None:
        return


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--bind", default="0.0.0.0")
    parser.add_argument("--port", type=int, default=47880)
    parser.add_argument("--file", default=str(DEFAULT_FILE))
    args = parser.parse_args()
    Handler.file = Path(args.file)
    server = ThreadingHTTPServer((args.bind, args.port), Handler)
    print(f"[model-http] {args.bind}:{args.port} serving {Handler.file} at {ROUTE}", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
