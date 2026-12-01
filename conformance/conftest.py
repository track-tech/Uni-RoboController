# Copyright (c) 2026-2027 zbc
"""CTS 测试夹具与报告。

内容：
    启动 Python 参考服务端或 C++ mock（每用例独立进程/随机端口），
    支持外部 target 环境变量、统计文件、pytest cts_id marker 与 cts-report.json。
"""

from __future__ import annotations

import json
import os
import socket
import subprocess
import sys
import time
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools" / "codec_ref"))
sys.path.insert(0, str(ROOT / "conformance"))

from urc_ref import messages  # noqa: E402

REPORT: dict[str, dict] = {}
ITEMS: dict[str, str] = {}
CFG: dict[str, object] = {}

def free_port() -> int:
    s = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    s.bind(("127.0.0.1", 0))
    port = s.getsockname()[1]
    s.close()
    return port


def _wait_discovery(port: int, timeout: float = 5.0) -> bool:
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.settimeout(0.2)
    probe = messages.pack_discover(os.urandom(16), b"cts-probe-000001")
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        try:
            sock.sendto(probe, ("127.0.0.1", port))
            sock.recvfrom(2048)
            sock.close()
            return True
        except (socket.timeout, ConnectionResetError, OSError):
            continue
    sock.close()
    return False


class ServerHandle:
    def __init__(self, proc: subprocess.Popen | None, secret: bytes, addr, discovery: int,
                 stats_file: str | None = None):
        self.proc = proc
        self.secret = secret
        self.addr = addr
        self.discovery = discovery
        self.stats_file = stats_file

    def stop(self) -> None:
        if not self.proc:
            return
        self.proc.terminate()
        try:
            self.proc.wait(timeout=5)
        except subprocess.TimeoutExpired:
            self.proc.kill()
            self.proc.wait(timeout=5)
        if self.stats_file:
            Path(self.stats_file).unlink(missing_ok=True)

    def stats(self) -> dict:
        if not self.stats_file or not Path(self.stats_file).exists():
            return {}
        for _ in range(20):
            try:
                return json.loads(Path(self.stats_file).read_text(encoding="utf-8"))
            except (json.JSONDecodeError, OSError):
                time.sleep(0.02)
        return {}


def _secret(tmp_path: Path) -> tuple[bytes, Path]:
    secret = os.urandom(32)
    path = tmp_path / "urc.secret"
    path.write_bytes(secret)
    try:
        os.chmod(path, 0o600)
    except OSError:
        pass
    return secret, path


def _server_bin() -> str | None:
    return os.environ.get("URC_CTS_SERVER_BIN") or os.environ.get("URC_CTS_MOCK_BIN")


def _target_kind() -> str:
    kind = os.environ.get("URC_CTS_TARGET_KIND")
    if _server_bin() and not kind:
        pytest.fail("URC_CTS_SERVER_BIN requires URC_CTS_TARGET_KIND=mock|reference-agent")
    if kind and kind not in ("mock", "reference-agent"):
        pytest.fail(f"bad URC_CTS_TARGET_KIND: {kind}")
    if _server_bin():
        return kind or "mock"
    return "ref-server"


def _capability_for(kind: str, camera: bool) -> Path:
    env = os.environ.get("URC_CTS_CAPABILITY")
    if env:
        return Path(env)
    if kind == "reference-agent":
        name = "capability.mock_quadruped.json" if camera else "capability.reference_agent.json"
    elif kind in ("mock", "ref-server"):
        name = "capability.mock_quadruped.json"
    else:
        env = os.environ.get("URC_CTS_CAPABILITY")
        if not env:
            pytest.fail("external target requires URC_CTS_CAPABILITY")
        return Path(env)
    return ROOT / "protocol" / "examples" / name


def _start(tmp_path: Path, extra_args: list[str] | None = None, camera: bool = False) -> ServerHandle:
    extra = list(extra_args or [])
    secret, secret_file = _secret(tmp_path)
    ctrl, disc = free_port(), free_port()
    stats_file = str(tmp_path / "stats.json")
    kind = _target_kind()
    capability = str(_capability_for(kind, camera))
    server_bin = _server_bin()

    if server_bin:
        mock_stats = stats_file
        if os.name == "nt":
            # MSYS/C++ mock 写绝对 Windows 路径会失败；改用仓库内相对路径
            local = ROOT / ".cts-tmp"
            local.mkdir(exist_ok=True)
            stats_file = str(local / f"{os.getpid()}-{time.time_ns()}.json")
            mock_stats = os.path.relpath(stats_file, ROOT)
        cmd = [server_bin, "--bind", "127.0.0.1",
               "--ctrl-port", str(ctrl), "--discovery-port", str(disc),
               "--capability", capability, "--secret-file", str(secret_file),
               "--stats-file", mock_stats, "--test-hooks"]
        cmd.append("--camera" if camera else "--no-camera")
        cmd += extra
    else:
        cmd = [sys.executable, str(ROOT / "tools/codec_ref/ref_server.py"),
               "--bind", "127.0.0.1", "--ctrl-port", str(ctrl), "--discovery-port", str(disc),
               "--capability", capability, "--secret-file", str(secret_file),
               "--stats-file", stats_file]
        if not camera:
            cmd.append("--no-camera")
        cmd += extra
    proc = subprocess.Popen(cmd, stdout=None if os.environ.get("URC_CTS_DEBUG") else subprocess.DEVNULL,
                            stderr=None if os.environ.get("URC_CTS_DEBUG") else subprocess.STDOUT)
    if not _wait_discovery(disc):
        proc.kill()
        raise RuntimeError(f"server did not start: {' '.join(cmd)}")
    return ServerHandle(proc, secret, ("127.0.0.1", ctrl), disc, stats_file)


def _external() -> ServerHandle:
    target = os.environ.get("URC_CTS_TARGET")
    with open(os.environ["URC_CTS_SECRET_FILE"], "rb") as f:
        secret = f.read()
    host, port = target.rsplit(":", 1)
    disc = int(os.environ.get("URC_CTS_DISCOVERY", "0"))
    return ServerHandle(None, secret, (host, int(port)), disc,
                        os.environ.get("URC_CTS_STATS_FILE"))


@pytest.fixture
def make_server(tmp_path):
    handles: list[ServerHandle] = []

    def start(extra: list[str] | None = None, camera: bool = False) -> ServerHandle:
        if os.environ.get("URC_CTS_REQUIRE_EXTERNAL") == "1" and not (
                _server_bin() or os.environ.get("URC_CTS_TARGET")):
            pytest.fail("URC_CTS_REQUIRE_EXTERNAL=1 but neither SERVER_BIN nor TARGET is set")
        if os.environ.get("URC_CTS_TARGET"):
            handle = _external()
        else:
            handle = _start(tmp_path, extra, camera)
        handles.append(handle)
        return handle

    yield start
    for handle in handles:
        handle.stop()


@pytest.fixture
def server(make_server):
    return make_server()


@pytest.fixture
def video_server(make_server):
    return make_server(camera=True)


# ---------- report ----------

def pytest_addoption(parser):
    parser.addoption("--allow-motion", action="store_true", default=False,
                     help="allow tests that may move a real robot (mock/rig only)")


def pytest_configure(config):
    config.addinivalue_line("markers", "dynamic: 需要运行服务端的动态 CTS")
    config.addinivalue_line("markers", "static: 静态校验，不启动服务端")
    config.addinivalue_line("markers", "cts_id(id): CTS 用例 ID（写入报告）")
    config.addinivalue_line("markers", "mock_only: 仅对 mock 运行（需要注入参数）")
    config.addinivalue_line("markers", "agent_only: 仅对 C++ server 目标运行（agent hooks）")
    config.addinivalue_line("markers", "motion: 会 claim/arm 或发送 CTRL/ESTOP 的破坏性用例")
    CFG["allow_motion"] = config.getoption("--allow-motion")


def pytest_collection_modifyitems(config, items):
    for item in items:
        marker = item.get_closest_marker("cts_id")
        if marker:
            ITEMS[item.nodeid] = marker.args[0]

    # 外部真实 target：未显式 --allow-motion 时跳过运动/急停用例。
    # mock / ref-server 仍全跑（CI 与本地回归不受影响）。
    external = bool(os.environ.get("URC_CTS_TARGET"))
    allow_motion = bool(CFG.get("allow_motion"))
    if external and not allow_motion:
        skipped = 0
        for item in items:
            if item.get_closest_marker("motion"):
                item.add_marker(pytest.mark.skip(
                    reason="外部 target 未授权运动：需要显式 --allow-motion"))
                skipped += 1
        if skipped:
            print(f"WARNING: 外部 target 未传 --allow-motion，已跳过 {skipped} 个运动/急停用例；"
                  "该报告不是完整 P0")


def pytest_runtest_logreport(report):
    if not report.when == "call" and not (report.when == "setup" and report.skipped):
        return
    entry = REPORT.setdefault(report.nodeid, {"status": "passed", "detail": "", "duration_ms": 0})
    entry["duration_ms"] = int(report.duration * 1000)
    if report.failed:
        entry["status"] = "failed"
        entry["detail"] = str(report.longrepr)[-500:]
    elif report.skipped:
        if hasattr(report, "wasxfail"):
            entry["status"] = "xfail"
        else:
            entry["status"] = "skipped"


def pytest_sessionfinish(session, exitstatus):
    cases = []
    for nodeid, cts_id in sorted(ITEMS.items(), key=lambda kv: kv[1]):
        result = REPORT.get(nodeid)
        if result is None:
            # 被 -m/-k 反选、实际未执行的用例不写入报告。
            continue
        cases.append({"id": cts_id, "status": result["status"],
                      "duration_ms": result.get("duration_ms", 0),
                      "detail": result.get("detail", "")})
    summary = {k: sum(1 for c in cases if c["status"] == k)
               for k in ("passed", "failed", "skipped", "xfail")}
    target = os.environ.get("URC_CTS_TARGET") or _target_kind()
    payload = {"schema": "urc-cts-report/v1", "suite": "dynamic",
               "target": target,
               "started_at": str(session.startpath), "cases": cases, "summary": summary}
    out = os.environ.get("URC_CTS_REPORT")
    if out:
        Path(out).parent.mkdir(parents=True, exist_ok=True)
        Path(out).write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
