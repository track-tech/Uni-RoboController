#!/usr/bin/env python3
"""短时多 viewer soak：1 controller + N viewer，持续 PING/FEEDBACK/TELEM。"""

from __future__ import annotations

import argparse
import os
import socket
import subprocess
import sys
import tempfile
import threading
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools" / "codec_ref"))
sys.path.insert(0, str(ROOT / "conformance"))

from cts.client import UrcClient  # noqa: E402


def free_port() -> int:
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.bind(("127.0.0.1", 0))
    port = sock.getsockname()[1]
    sock.close()
    return port


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--bin", default=str(ROOT / "agent/build/mock_robot"))
    parser.add_argument("--ref-server", action="store_true")
    parser.add_argument("--duration", type=float, default=30.0)
    parser.add_argument("--viewers", type=int, default=4)
    parser.add_argument("--capability", default=str(ROOT / "protocol/examples/capability.mock_quadruped.json"))
    args = parser.parse_args()

    with tempfile.TemporaryDirectory(prefix="urc-soak-") as tmp:
        tmp_path = Path(tmp)
        secret = os.urandom(32)
        secret_file = tmp_path / "secret.bin"
        secret_file.write_bytes(secret)
        stats_file = tmp_path / "stats.json"
        ctrl, disc = free_port(), free_port()
        if args.ref_server:
            command = [sys.executable, str(ROOT / "tools/codec_ref/ref_server.py")]
        else:
            command = [args.bin]
        command += [
            "--bind", "127.0.0.1", "--ctrl-port", str(ctrl), "--discovery-port", str(disc),
            "--capability", args.capability, "--secret-file", str(secret_file),
            "--stats-file", str(stats_file), "--no-camera",
            "--watchdog-ms", "1000", "--session-timeout-ms", "5000",
        ]
        if not args.ref_server:
            command += ["--test-hooks"]
        proc = subprocess.Popen(command, stdout=subprocess.DEVNULL, stderr=subprocess.STDOUT)
        stop = threading.Event()
        errors: list[str] = []
        clients: list[UrcClient] = []
        try:
            time.sleep(0.5)
            controller = UrcClient(secret, ("127.0.0.1", ctrl))
            controller.connect(arm=True)
            clients.append(controller)
            channels = len(controller.caps["control"]["modes"][0].get("channels", []))
            viewers: list[UrcClient] = []
            for _ in range(args.viewers):
                viewer = UrcClient(secret, ("127.0.0.1", ctrl))
                viewer.hello(role=1)
                viewer.auth()
                viewer.request_viewer()
                viewers.append(viewer)
                clients.append(viewer)

            def controller_loop() -> None:
                try:
                    while not stop.is_set():
                        controller.send_ctrl([0] * channels)
                        end = time.monotonic() + 0.02
                        while time.monotonic() < end:
                            controller.recv(0.002)
                except Exception as exc:  # noqa: BLE001
                    errors.append(f"controller: {exc}")

            def viewer_loop(viewer: UrcClient) -> None:
                try:
                    while not stop.is_set():
                        viewer.send_ping()
                        viewer.send_feedback()
                        end = time.monotonic() + 0.25
                        while time.monotonic() < end:
                            viewer.recv(0.01)
                except Exception as exc:  # noqa: BLE001
                    errors.append(f"viewer: {exc}")

            threads = [threading.Thread(target=controller_loop, daemon=True)]
            threads += [threading.Thread(target=viewer_loop, args=(v,), daemon=True) for v in viewers]
            for thread in threads:
                thread.start()
            time.sleep(args.duration)
            stop.set()
            for thread in threads:
                thread.join(timeout=2)
            for client in clients:
                client.close()
        finally:
            proc.terminate()
            try:
                proc.wait(timeout=5)
            except subprocess.TimeoutExpired:
                proc.kill()
                proc.wait(timeout=5)

        if errors:
            print("[FAIL] " + "; ".join(errors[:5]))
            return 1
        if proc.returncode not in (0, -15):
            print(f"[FAIL] server exit {proc.returncode}")
            return 1
        print(f"[OK] {args.duration:.0f}s, controller + {args.viewers} viewers")
        return 0


if __name__ == "__main__":
    raise SystemExit(main())
