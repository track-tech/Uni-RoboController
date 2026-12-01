#!/usr/bin/env python3
"""冒烟测试：模型 HTTP(S) 服务（下载/404/405/畸形/并发/token）。"""

from __future__ import annotations

import argparse
import os
import socket
import ssl
import subprocess
import sys
import tempfile
import threading
import time
from concurrent.futures import ThreadPoolExecutor
import urllib.error
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]


def free_port() -> int:
    with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--bin", default=str(ROOT / "agent/build/mock_robot"))
    parser.add_argument("--capability", default=str(ROOT / "protocol/examples/capability.m20_piper.json"))
    parser.add_argument("--timeout", type=float, default=5.0)
    parser.add_argument("--tls-cert", default=None)
    parser.add_argument("--tls-key", default=None)
    parser.add_argument("--token", default="")
    args = parser.parse_args()
    binary = Path(args.bin)
    if not binary.is_file():
        print(f"[FAIL] missing binary: {binary}")
        return 1

    with tempfile.TemporaryDirectory(prefix="urc-model-http-") as tmp:
        tmp_path = Path(tmp)
        zip_path = tmp_path / "m20_piper.zip"
        subprocess.run(
            [sys.executable, str(ROOT / "tools/model_bundle.py"), "--zip", str(zip_path)],
            check=True, stdout=subprocess.DEVNULL,
        )
        secret = tmp_path / "secret.bin"
        secret.write_bytes(os.urandom(32))
        if bool(args.tls_cert) != bool(args.tls_key):
            print("[FAIL] TLS requires both --tls-cert and --tls-key")
            return 1
        tls = bool(args.tls_cert)
        scheme = "https" if tls else "http"
        host = "localhost" if tls else "127.0.0.1"
        context = ssl.create_default_context(cafile=args.tls_cert) if tls else None
        ctrl, disc, web = free_port(), free_port(), free_port()
        command = [str(binary), "--bind", "127.0.0.1",
                   "--ctrl-port", str(ctrl), "--discovery-port", str(disc), "--web-port", str(web),
                   "--model-zip", str(zip_path), "--capability", args.capability,
                   "--secret-file", str(secret)]
        if tls:
            command += ["--tls-cert", args.tls_cert, "--tls-key", args.tls_key]
        if args.token:
            command += ["--model-token", args.token]
        proc = subprocess.Popen(
            command,
            stdout=subprocess.DEVNULL, stderr=subprocess.PIPE,
        )
        try:
            url = f"{scheme}://{host}:{web}/api/v1/model/m20_piper.zip"
            headers = {"Authorization": f"Bearer {args.token}"} if args.token else {}
            request = urllib.request.Request(url, headers=headers)
            deadline = time.monotonic() + args.timeout
            data = None
            while time.monotonic() < deadline:
                if proc.poll() is not None:
                    err = proc.stderr.read().decode("utf-8", "replace") if proc.stderr else ""
                    print(f"[FAIL] mock exited early: {err}")
                    return 1
                try:
                    with urllib.request.urlopen(request, timeout=0.5, context=context) as response:
                        data = response.read()
                        break
                except (urllib.error.URLError, TimeoutError, ConnectionError):
                    time.sleep(0.05)
            if data is None:
                print("[FAIL] model HTTP did not become ready")
                return 1
            expected = zip_path.stat().st_size
            if len(data) != expected:
                print(f"[FAIL] size {len(data)} != {expected}")
                return 1
            if args.token:
                try:
                    urllib.request.urlopen(url, timeout=1, context=context)
                    print("[FAIL] expected 401 without token")
                    return 1
                except urllib.error.HTTPError as exc:
                    if exc.code != 401:
                        print(f"[FAIL] expected 401, got {exc.code}")
                        return 1
            post = urllib.request.Request(url, data=b"x", method="POST", headers=headers)
            try:
                urllib.request.urlopen(post, timeout=2, context=context)
                print("[FAIL] expected 405 for POST")
                return 1
            except urllib.error.HTTPError as exc:
                if exc.code != 405:
                    print(f"[FAIL] expected 405, got {exc.code}")
                    return 1
            # 畸形请求后服务必须仍可用
            raw = socket.create_connection((host, web), timeout=2)
            try:
                if context is not None:
                    raw = context.wrap_socket(raw, server_hostname=host)
                raw.sendall(b"BROKEN\r\n\r\n")
            finally:
                raw.close()
            time.sleep(0.05)
            with urllib.request.urlopen(request, timeout=3, context=context) as response:
                if len(response.read()) != len(data):
                    print("[FAIL] malformed request broke the server")
                    return 1
            # 4 个并发下载
            def fetch() -> int:
                with urllib.request.urlopen(request, timeout=10, context=context) as response:
                    return len(response.read())
            with ThreadPoolExecutor(max_workers=4) as pool:
                sizes = list(pool.map(lambda _: fetch(), range(4)))
            if any(size != len(data) for size in sizes):
                print(f"[FAIL] concurrent sizes {sizes}")
                return 1
            try:
                not_found = urllib.request.Request(f"{scheme}://{host}:{web}/nope", headers=headers)
                urllib.request.urlopen(not_found, timeout=1, context=context)
                print("[FAIL] expected 404")
                return 1
            except urllib.error.HTTPError as exc:
                if exc.code != 404:
                    print(f"[FAIL] unexpected status {exc.code}")
                    return 1
            auth = ", token enforced" if args.token else ""
            print(f"[OK] model {scheme.upper()} {len(data)} B, 404 handled{auth}")
            return 0
        finally:
            proc.terminate()
            try:
                proc.wait(timeout=2)
            except subprocess.TimeoutExpired:
                proc.kill()


if __name__ == "__main__":
    raise SystemExit(main())
