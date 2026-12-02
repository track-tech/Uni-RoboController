# Copyright (c) 2026-2027 zbc
"""URC 协议一致性动态 CTS（P0 矩阵 + 关键 P1）。

覆盖 18 §6.2 的 P0：发现、配对、认证门、会话、单控制者、控制/TTL/越界、
看门狗、急停两步复位、重放/篡改、跨架构由 arch job 单独报告。
"""

from __future__ import annotations

import json
import math
import os
import socket
import struct
import time
import urllib.error
import urllib.request
import zipfile

import pytest

from cts.client import UrcClient, UrcError, VideoAssembler
from urc_ref import capability as capmod
from urc_ref import crypto, frame, messages
from urc_ref.crc import crc32c_final

pytestmark = pytest.mark.dynamic

EVT_ESTOP_ACKED, EVT_WATCHDOG, EVT_ARMED, EVT_SESSION_EXPIRED, EVT_ESTOP_RELEASED = (
    0x0001, 0x0002, 0x0003, 0x0004, 0x0005)
MOCK_ONLY = pytest.mark.skipif(
    os.environ.get("URC_CTS_TARGET_KIND") == "reference-agent",
    reason="mock/ref-server fault injection only",
)

EVT_SAFE_TIMEOUT = 0x0006
EVT_ADAPTER_FAULT = 0x0007
ERR_AUTH, ERR_ROLE, ERR_RANGE, ERR_ESTOP, ERR_LOCKED = 0x0101, 0x0103, 0x0301, 0x0302, 0x0602


# ---------- helpers ----------

def _client(server, secret: bytes | None = None) -> UrcClient:
    return UrcClient(secret or server.secret, server.addr)


def _telem(client: UrcClient, timeout: float = 2.0):
    f = client.recv_type(frame.T_TELEM, timeout=timeout)
    return messages.unpack_telem(f.payload)


def _wait_telem(client: UrcClient, pred, timeout: float = 2.0):
    end = time.monotonic() + timeout
    last = None
    while time.monotonic() < end:
        last = _telem(client, timeout=end - time.monotonic())
        if pred(last):
            return last
    raise AssertionError(f"telemetry predicate not met: {last}")


def _ctrl_burst(client, values, count: int = 10, interval: float = 0.05) -> None:
    for _ in range(count):
        client.send_ctrl(values)
        time.sleep(interval)


def _wait_stats(server, key: str, count: int = 1, timeout: float = 2.0) -> dict:
    end = time.monotonic() + timeout
    stats = {}
    while time.monotonic() < end:
        stats = server.stats()
        if stats.get(key, 0) >= count:
            return stats
        time.sleep(0.03)
    return stats


def _recv_event(client: UrcClient, code: int, timeout: float = 3.0) -> messages.unpack_event:
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        f = client.recv(timeout=end - time.monotonic())
        if f is None:
            break
        if f.type == frame.T_EVENT:
            ev = messages.unpack_event(f.payload)
            if ev["code"] == code:
                return ev
        if f.type == frame.T_ERROR:
            err = messages.unpack_error(f.payload)
            raise UrcError(err["code"], err["message"])
    raise TimeoutError(f"event 0x{code:04x} not received")


def _expect_error(client: UrcClient, code: int, timeout: float = 2.0) -> UrcError:
    end = time.monotonic() + timeout
    last = None
    while time.monotonic() < end:
        try:
            f = client.recv(timeout=end - time.monotonic())
        except UrcError as exc:
            if exc.code == code:
                return exc
            last = exc
            continue
        if f is None:
            break
    raise AssertionError(f"expected error 0x{code:04x}, got {last}")


def _raw_send(server, ftype: int, payload: bytes = b"", stream: int = frame.S_CTRL,
              session_id: int = 0, seq: int = 1) -> None:
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        f = frame.Frame(ftype, payload, stream=stream, session_id=session_id, seq=seq, ts_us=1)
        sock.sendto(frame.pack(f), server.addr)
    finally:
        sock.close()


def _tampered(raw: bytes) -> bytes:
    body = bytearray(raw[32:])
    body[0] ^= 0xFF
    header = bytearray(raw[:32])
    header[28:32] = b"\x00\x00\x00\x00"
    header[28:32] = struct.pack("<I", crc32c_final(bytes(header) + bytes(body)))
    return bytes(header) + bytes(body)


# ---------- 硬编码线上契约（与参考编解码实现独立） ----------

def test_wire_contract_hardcoded():
    assert messages.pack_session_ctrl(3).hex() == "03000000"
    assert messages.pack_session_ctrl(4).hex() == "04000000"
    assert messages.pack_event(0x0001, 0, "").hex() == "01000000"
    assert messages.pack_error(0x0101, "").hex() == "010100"
    assert len(messages.pack_feedback(0, 0, 0, 0, 0, 0, 0, 0, 0, 0)) == 36
    assert frame.Frame(0x17, b"\x00\x00\x00\x00").payload == b"\x00\x00\x00\x00"


def test_hello_ack_rate_limited(server):
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.bind(("127.0.0.1", 0))
    sock.settimeout(0.05)
    hello = messages.pack_hello(1, 0, 0, 0, b"cts-client-00001", os.urandom(16), "cts")
    raw = frame.pack(frame.Frame(frame.T_HELLO, hello, session_id=0, seq=1, ts_us=1))
    for _ in range(30):
        sock.sendto(raw, server.addr)
    acks = 0
    end = time.monotonic() + 0.8
    while time.monotonic() < end:
        try:
            data, _ = sock.recvfrom(2048)
        except socket.timeout:
            continue
        if len(data) > 5 and data[5] == frame.T_HELLO_ACK:
            acks += 1
    sock.close()
    assert acks <= 11, f"HELLO_ACK rate limit broken: {acks}"


# ---------- 发现 / 配对 ----------

@pytest.mark.cts_id("CTS-D-01")
def test_discovery_announce(server):
    sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    sock.settimeout(2)
    try:
        probe = messages.pack_discover(os.urandom(16), b"cts-probe-000001")
        sock.sendto(probe, ("127.0.0.1", server.discovery))
        data, _ = sock.recvfrom(2048)
    finally:
        sock.close()
    ann = messages.unpack_announce(data)
    assert ann.robot_id
    assert ann.ctrl_port == server.addr[1]
    assert ann.video_port == 0 and ann.depth_port == 0 and ann.map_port == 0
    assert server.secret not in data
    client = _client(server)
    client.connect(arm=False)
    assert ann.caps_hash == capmod.caps_hash(client.caps)
    client.close()


@pytest.mark.cts_id("CTS-P-01")
def test_auth_lockout_per_source(server):
    client = _client(server)
    client.hello()
    wrong = os.urandom(32)
    for _ in range(5):
        proof = crypto.auth_proof(wrong, client.app_nonce, client.robot_nonce, client.session_id)
        client._send(frame.T_AUTH, messages.pack_auth(proof, b"cts-client-00001", "cts"), encrypt=False)
        with pytest.raises(UrcError) as exc:
            client.recv()
        assert exc.value.code == ERR_AUTH
    proof = crypto.auth_proof(server.secret, client.app_nonce, client.robot_nonce, client.session_id)
    client._send(frame.T_AUTH, messages.pack_auth(proof, b"cts-client-00001", "cts"), encrypt=False)
    with pytest.raises(UrcError) as exc:
        client.recv()
    assert exc.value.code == ERR_LOCKED
    assert _wait_stats(server, "auth_fail", 5).get("auth_fail", 0) >= 5
    # 锁定按来源隔离：另一个源端口仍可认证
    other = UrcClient(server.secret, server.addr)
    other.hello()
    other.auth()
    other.close()
    client.close()


@pytest.mark.cts_id("CTS-P-02")
@pytest.mark.motion
def test_unauthenticated_control_rejected(server):
    for idx, (ftype, payload) in enumerate([
        (frame.T_SESSION_CTRL, messages.pack_session_ctrl(0)),
        (frame.T_SESSION_CTRL, messages.pack_session_ctrl(3)),
        (frame.T_SESSION_CTRL, messages.pack_session_ctrl(4)),
        (frame.T_CTRL, messages.pack_ctrl(0, [16384, 0, 0, 0], [0], 1)),
        (frame.T_ESTOP, messages.pack_estop(1, 1)),
        (frame.T_PING, struct.pack("<Q", 1)),
        (frame.T_AUTH, messages.pack_auth(os.urandom(32), b"cts-client-00001", "cts")),
    ]):
        _raw_send(server, ftype, payload, seq=idx + 1)
        time.sleep(0.01)
    stats = _wait_stats(server, "gate_drop", 6)
    assert stats.get("gate_drop", 0) >= 6
    assert stats.get("estop", 0) == 0
    client = _client(server)
    client.connect()
    _ctrl_burst(client, [16384, 0, 0, 0])
    assert _wait_telem(client, lambda t: t.x > 0.5, timeout=5.0).x > 0.5
    client.close()


# ---------- 会话 / 单控制者 ----------

@pytest.mark.cts_id("CTS-S-01")
@pytest.mark.motion
def test_single_controller(server):
    c1 = _client(server)
    c1.connect()
    c2 = _client(server)
    with pytest.raises(UrcError) as exc:
        c2.hello()
    assert exc.value.code == ERR_ROLE
    c1.send_ctrl([16384, 0, 0, 0])
    assert _wait_telem(c1, lambda t: t.x > 0.5).x > 0.5
    c1.close()
    c2.close()


@pytest.mark.cts_id("CTS-S-02")
@pytest.mark.motion
def test_session_timeout_and_estop_latch(make_server):
    server = make_server(["--session-timeout-ms", "10000", "--watchdog-ms", "3000", "--ctrl-ttl-ms", "3000"])
    c1 = _client(server)
    c1.connect()
    c1.send_estop()
    _recv_event(c1, EVT_ESTOP_ACKED)
    # 等待期间持续 drain，避免 UDP 接收缓冲满后丢掉末尾的 EVENT。
    end = time.monotonic() + 20
    expired_event = False
    while time.monotonic() < end:
        f = c1.recv(timeout=end - time.monotonic())
        if f and f.type == frame.T_EVENT:
            ev = messages.unpack_event(f.payload)
            if ev["code"] == EVT_SESSION_EXPIRED:
                expired_event = True
                break
    assert expired_event, "未收到加密的 session_expired EVENT"
    stats = _wait_stats(server, "sessions_expired", 1, timeout=2)
    assert stats.get("sessions_expired", 0) >= 1
    # 旧会话帧不再被接受
    with pytest.raises(TimeoutError):
        c1.send_ping()
    # 新会话：锁存保留，需 release_estop + arm
    c2 = _client(server)
    c2.hello()
    c2.auth()
    c2.claim()
    c2.arm()
    _expect_error(c2, ERR_ESTOP)
    c2.release_estop()
    c2.arm()
    for _ in range(10):
        c2.send_ctrl([16384, 0, 0, 0])
        time.sleep(0.05)
    assert _wait_telem(c2, lambda t: t.x > 0.5, timeout=5.0).x > 0.5
    c1.close()
    c2.close()


# ---------- 控制 / TTL / 越界 ----------

@pytest.mark.motion
def test_viewer_read_only_coexists_with_controller(make_server):
    """viewer 不占 controller 席位；只收流，不得控制。"""
    server = make_server(["--watchdog-ms", "5000"])
    controller = _client(server)
    controller.connect()
    _ctrl_burst(controller, [16384, 0, 0, 0])
    assert _wait_telem(controller, lambda t: t.x > 0.5, timeout=5.0).x > 0.5

    viewer = _client(server)
    viewer.hello(role=1)
    ack = viewer.auth()
    assert ack["role"] == 1
    viewer.request_viewer()
    assert viewer.caps["robot_id"]
    assert _wait_telem(viewer, lambda t: t.battery_pct == 88).battery_pct == 88

    before = controller.last_agent_seq
    viewer.send_ctrl([32767, 0, 0, 0])  # 只读会话：服务端必须丢弃
    time.sleep(0.2)
    stats = _wait_stats(server, "gate_drop", 1)
    assert stats.get("viewer", {}).get("ready") is True
    assert stats.get("session", {}).get("claimed") is True
    # controller 仍在控制；viewer 的 CTRL 不得影响 x
    assert _wait_telem(controller, lambda t: t.x > 0.5).x > 0.5
    assert controller.last_agent_seq != before

    controller.send_ctrl([0, 0, 0, 0])
    assert abs(_wait_telem(controller, lambda t: abs(t.x) < 1e-6).x) < 1e-6
    # viewer 的 FEEDBACK 应被接受并计数（不得 gate_drop）
    viewer.send_feedback()
    assert _wait_stats(server, "viewer_feedback").get("viewer_feedback", 0) >= 1
    # 安全事件必须广播给 viewer
    controller.send_estop()
    _recv_event(controller, EVT_ESTOP_ACKED)
    _recv_event(viewer, EVT_ESTOP_ACKED)
    viewer.close()
    controller.close()


@pytest.mark.motion
def test_two_viewers_coexist(make_server):
    """两个 viewer 同时收流，controller 不受影响。"""
    server = make_server(["--watchdog-ms", "5000"])
    controller = _client(server)
    controller.connect()
    _ctrl_burst(controller, [16384, 0, 0, 0])
    assert _wait_telem(controller, lambda t: t.x > 0.5, timeout=5.0).x > 0.5

    viewers = []
    try:
        for _ in range(2):
            viewer = _client(server)
            viewer.hello(role=1)
            assert viewer.auth()["role"] == 1
            viewer.request_viewer()
            viewers.append(viewer)
        for viewer in viewers:
            assert _wait_telem(viewer, lambda t: t.battery_pct == 88).battery_pct == 88
        end = time.monotonic() + 2.0
        stats = {}
        while time.monotonic() < end:
            stats = server.stats()
            if (stats.get("viewer") or {}).get("count", 0) >= 2:
                break
            time.sleep(0.03)
        assert stats["viewer"]["count"] >= 2
        assert stats["session"]["claimed"] is True
        _ctrl_burst(controller, [16384, 0, 0, 0])
        assert _wait_telem(controller, lambda t: t.x > 0.5, timeout=5.0).x > 0.5
    finally:
        for viewer in viewers:
            viewer.close()
        controller.close()


@MOCK_ONLY
def test_claim_retries_lost_caps(make_server):
    """首个 CAPS 丢失：客户端重发 claim，服务端幂等重发 CAPS。"""
    server = make_server(["--drop-caps", "1"])
    client = _client(server)
    client.connect()
    assert client.caps["robot_id"]
    assert _wait_stats(server, "caps_dropped").get("caps_dropped", 0) >= 1
    client.close()


@pytest.mark.motion
@MOCK_ONLY
def test_seq_threshold_forces_rekey(make_server):
    """达到 seq_limit 时服务端结束旧会话；新 HELLO 使用新密钥。"""
    server = make_server(["--seq-limit", "80", "--no-camera"])
    client = _client(server)
    client.connect()
    stats = _wait_stats(server, "seq_rekey", timeout=5)
    assert stats.get("seq_rekey", 0) >= 1
    time.sleep(0.2)
    fresh = _client(server)
    fresh.connect()
    assert fresh.caps["robot_id"]
    fresh.close()
    client.close()


@pytest.mark.motion
@MOCK_ONLY
def test_handshake_retries_lost_acks(make_server):
    """HELLO_ACK / AUTH_OK 丢失后，客户端重试、服务端幂等重发。"""
    server = make_server(["--drop-hello-ack", "1", "--drop-auth-ok", "1"])
    client = _client(server)
    client.connect()
    assert client.caps["robot_id"]
    stats = _wait_stats(server, "hello_ack_dropped", timeout=2)
    assert stats.get("hello_ack_dropped", 0) >= 1
    assert stats.get("auth_ok_dropped", 0) >= 1
    client.close()


@pytest.mark.cts_id("CTS-C-01")
@pytest.mark.motion
def test_claim_without_arm_cannot_control(server):
    client = _client(server)
    client.hello()
    client.auth()
    client.claim()
    client.send_ctrl([16384, 0, 0, 0])
    assert abs(_wait_telem(client, lambda t: abs(t.x) < 1e-6).x) < 1e-6
    client.arm()
    _ctrl_burst(client, [16384, 0, 0, 0])
    assert _wait_telem(client, lambda t: t.x > 0.5, timeout=5.0).x > 0.5
    client.close()


@pytest.mark.cts_id("CTS-C-02")
@pytest.mark.motion
def test_ttl_expired_frame_dropped(make_server):
    server = make_server(["--hold-next-ms", "250", "--ctrl-ttl-ms", "200", "--watchdog-ms", "600"])
    client = _client(server)
    client.connect()
    # 服务端的第一帧 CTRL 被 hold 250ms；TTL 200ms -> 丢弃，不得执行 2.0
    client.send_ctrl([32767, 0, 0, 0])
    for _ in range(20):
        client.send_ctrl([16384, 0, 0, 0])
        time.sleep(0.02)
    time.sleep(0.1)
    stats = _wait_stats(server, "ttl_dropped", 1)
    assert stats.get("ttl_dropped", 0) == 1
    assert stats.get("watchdog", 0) == 0
    seen = []
    end = time.monotonic() + 0.4
    while time.monotonic() < end:
        seen.append(_telem(client).x)
    assert seen and max(seen) < 1.2  # 未执行 2.0
    assert max(seen) > 0.5
    client.close()


@pytest.mark.cts_id("CTS-C-03")
@pytest.mark.motion
def test_out_of_range_and_bad_mode_rejected(server):
    client = _client(server)
    client.connect()
    client.send_ctrl([32767, 0, 0, 0])  # scale=2.0 > range 1.5
    _expect_error(client, ERR_RANGE)
    assert _wait_stats(server, "invalid_ctrl", 1).get("invalid_ctrl", 0) >= 1
    assert abs(_wait_telem(client, lambda t: abs(t.x) < 1e-6).x) < 1e-6
    # 未知 mode：必须拒绝 + 计数，且不得运动
    client.arm()
    client.send_ctrl([16384, 0, 0, 0], mode=99)
    _expect_error(client, ERR_RANGE)
    stats = _wait_stats(server, "invalid_ctrl", 2)
    assert stats.get("invalid_ctrl", 0) >= 2
    assert abs(_wait_telem(client, lambda t: abs(t.x) < 1e-6).x) < 1e-6
    client.arm()
    _ctrl_burst(client, [16384, 0, 0, 0])
    assert _wait_telem(client, lambda t: t.x > 0.5, timeout=5.0).x > 0.5
    client.close()


# ---------- 安全 ----------

@pytest.mark.cts_id("CTS-S-03")
@pytest.mark.motion
def test_watchdog_zero_and_requires_arm(server):
    client = _client(server)
    client.connect()
    _ctrl_burst(client, [16384, 0, 0, 0])
    assert _wait_telem(client, lambda t: t.x > 0.5, timeout=5.0).x > 0.5
    stop_start = time.monotonic()
    _recv_event(client, EVT_WATCHDOG, timeout=2.0)
    zero = _wait_telem(client, lambda t: abs(t.x) < 1e-6)
    stop_elapsed = time.monotonic() - stop_start
    stats = _wait_stats(server, "watchdog", 1)
    assert stats.get("watchdog", 0) >= 1
    assert abs(zero.x) < 1e-6
    assert stop_elapsed <= 0.5  # ≤400 ms 停（加调度余量）
    client.send_ctrl([16384, 0, 0, 0])  # 未重新 arm，不得生效
    assert abs(_wait_telem(client, lambda t: abs(t.x) < 1e-6).x) < 1e-6
    client.arm()
    _ctrl_burst(client, [16384, 0, 0, 0])
    assert _wait_telem(client, lambda t: t.x > 0.5, timeout=5.0).x > 0.5
    client.close()


@pytest.mark.motion
@MOCK_ONLY
def test_adapter_unhealthy_faults_and_blocks_arm(make_server):
    """适配器健康失败：TELEM fault/fsm，arm 被拒，状态不得运动。"""
    if not (os.environ.get("URC_CTS_SERVER_BIN") or os.environ.get("URC_CTS_MOCK_BIN")):
        pytest.skip("--adapter-unhealthy is C++ mock only")
    server = make_server(["--adapter-unhealthy"])
    client = _client(server)
    client.connect(arm=False)
    t = _wait_telem(client, lambda x: x.fault_flags & 0x10)
    assert t.fsm_state == 2  # 健康故障会锁存 ESTOP
    assert t.fault_flags & 0x02
    client.arm()
    with pytest.raises(UrcError) as exc:
        client.recv_type(frame.T_ERROR)
    assert exc.value.code == ERR_ESTOP
    assert _wait_stats(server, "adapter_unhealthy").get("adapter_unhealthy", 0) >= 1
    client.send_ctrl([16384, 0, 0, 0])
    assert abs(_wait_telem(client, lambda x: abs(x.x) < 1e-6).x) < 1e-6
    client.close()


@pytest.mark.motion
@MOCK_ONLY
def test_adapter_health_fault_while_armed(make_server):
    """运行中健康故障：EVENT 0x0007、ESTOP 锁存、运动清零、arm 被拒。"""
    if not (os.environ.get("URC_CTS_SERVER_BIN") or os.environ.get("URC_CTS_MOCK_BIN")):
        pytest.skip("--adapter-unhealthy-after-ms is C++ mock only")
    server = make_server(["--adapter-unhealthy-after-ms", "1500"])
    client = _client(server)
    client.connect()
    client.send_ctrl([16384, 0, 0, 0])
    assert _wait_telem(client, lambda t: t.x > 0.5).x > 0.5
    _recv_event(client, EVT_ADAPTER_FAULT, timeout=4.0)
    t = _wait_telem(client, lambda x: x.fault_flags & 0x10)
    assert t.fsm_state == 2
    assert _wait_telem(client, lambda x: abs(x.x) < 1e-6).x == pytest.approx(0.0)
    with pytest.raises(UrcError) as exc:
        client.arm()
        client.recv_type(frame.T_ERROR)
    assert exc.value.code == ERR_ESTOP
    assert _wait_stats(server, "adapter_unhealthy").get("adapter_unhealthy", 0) >= 1
    client.close()


@pytest.mark.cts_id("CTS-S-04")
@pytest.mark.motion
def test_estop_latch_and_two_step_reset(server):
    client = _client(server)
    client.connect()
    client.send_estop()
    _recv_event(client, EVT_ESTOP_ACKED)
    client.send_estop(0)  # ESTOP(0) 不清锁存
    client.send_ctrl([16384, 0, 0, 0])
    t = _telem(client)
    assert t.fault_flags & 0x02
    assert abs(t.x) < 1e-6
    client.release_estop()  # 只清锁存，不 arm
    client.send_ctrl([16384, 0, 0, 0])
    assert abs(_wait_telem(client, lambda t: abs(t.x) < 1e-6).x) < 1e-6
    client.arm()
    _ctrl_burst(client, [16384, 0, 0, 0])
    assert _wait_telem(client, lambda t: t.x > 0.5, timeout=5.0).x > 0.5
    client.close()


@pytest.mark.cts_id("CTS-S-05")
@pytest.mark.motion
def test_replay_tamper_rejected(make_server):
    server = make_server(["--session-timeout-ms", "30000", "--watchdog-ms", "3000"], camera=True)
    client = _client(server)
    client.connect()
    # Agent→App 全局 seq：TELEM + VIDEO 跨流共 ≥20 帧且严格递增
    seen = 0
    video_seen = 0
    end = time.monotonic() + 3.0
    while time.monotonic() < end and seen < 20:
        f = client.recv(timeout=end - time.monotonic())
        if f is not None and f.type in (frame.T_TELEM, frame.T_VIDEO):
            seen += 1
            if f.type == frame.T_VIDEO:
                video_seen += 1
    assert seen >= 20
    assert video_seen >= 1
    assert client.agent_seq_ok
    # 收集期间可能看门狗超时，重新 arm 后再测控制
    client.arm()
    client.send_ctrl([16384, 0, 0, 0])
    assert _wait_telem(client, lambda t: t.x > 0.5, timeout=5.0).x > 0.5
    # 错误 session：密码学上合法但 session 不匹配的帧必须丢弃（且不能推进 replay 窗口）
    bad_session_seq = (client.tx_seq + 1) & 0xFFFFFFFF
    bad_session = frame.pack(
        frame.Frame(frame.T_CTRL, messages.pack_ctrl(0, [32767, 0, 0, 0], [0], 1),
                    session_id=client.session_id ^ 1, seq=bad_session_seq),
        client.ctx, to_robot=True)
    client.send_raw(bad_session)
    time.sleep(0.1)
    assert _wait_stats(server, "gate_drop", 1).get("gate_drop", 0) >= 1
    assert _wait_telem(client, lambda t: t.x > 0.5, timeout=5.0).x > 0.5  # 不得执行 2.0/清零

    # 跨流重放：同一方向全局 seq，CTRL 与 FEEDBACK 复用 seq
    seq = (client.tx_seq + 1) & 0xFFFFFFFF
    ctrl = messages.pack_ctrl(0, [16384, 0, 0, 0], [0], 1)
    raw = frame.pack(frame.Frame(frame.T_CTRL, ctrl, session_id=client.session_id, seq=seq), client.ctx, to_robot=True)
    client.send_raw(raw)
    client.tx_seq = seq
    fb = messages.pack_feedback(0, 0, 0, 0, 0, 0, 0, 0, 0, 0)
    replay = frame.pack(frame.Frame(frame.T_FEEDBACK, fb, stream=frame.S_FEEDBACK,
                                    session_id=client.session_id, seq=seq), client.ctx, to_robot=True)
    client.send_raw(replay)
    time.sleep(0.1)
    assert _wait_stats(server, "replay_drop", 1).get("replay_drop", 0) >= 1
    # 篡改：密文翻转 + 重算 CRC -> AEAD 失败，不得生效
    seq2 = (seq + 1) & 0xFFFFFFFF
    raw = frame.pack(frame.Frame(frame.T_CTRL, messages.pack_ctrl(0, [32767, 0, 0, 0], [0], 1),
                                 session_id=client.session_id, seq=seq2), client.ctx, to_robot=True)
    client.send_raw(_tampered(raw))
    time.sleep(0.1)
    assert _wait_stats(server, "aead_fail", 1).get("aead_fail", 0) >= 1
    # CRC 错但密文/AEAD 未改：只改 CRC 字段；若实现关闭 CRC，则会被解密并执行（清零）
    seq3 = (seq2 + 1) & 0xFFFFFFFF
    raw = frame.pack(frame.Frame(frame.T_CTRL, messages.pack_ctrl(0, [0, 0, 0, 0], [0], 1),
                                 session_id=client.session_id, seq=seq3), client.ctx, to_robot=True)
    bad_crc = bytearray(raw)
    bad_crc[28] ^= 0xFF  # 只破坏 CRC 字段，密文与 tag 不变
    client.send_raw(bytes(bad_crc))
    time.sleep(0.15)
    assert _wait_stats(server, "aead_fail", 2).get("aead_fail", 0) >= 2
    # 若 CRC 被错误关闭，该帧会执行并清零轴；修复实现必须保留 >0.5
    assert _wait_telem(client, lambda t: t.x > 0.5, timeout=5.0).x > 0.5
    client.tx_seq = seq3
    client.send_ctrl([16384, 0, 0, 0])
    assert _wait_telem(client, lambda t: t.x > 0.5, timeout=5.0).x > 0.5
    # Agent→App 全局 seq 单调
    assert client.agent_seq_ok
    client.close()




@MOCK_ONLY
def test_session_params_not_seeded(make_server):
    """--seed 只影响故障注入，不能影响 secret/session/robot_nonce。"""
    if os.environ.get("URC_CTS_TARGET"):
        pytest.skip("external target")
    s1 = make_server(["--seed", "7"])
    s2 = make_server(["--seed", "7"])
    c1 = _client(s1)
    c2 = _client(s2)
    try:
        a1 = c1.hello()
        a2 = c2.hello()
        assert a1.session_id != a2.session_id
        assert a1.robot_nonce != a2.robot_nonce
    finally:
        c1.close()
        c2.close()

# ---------- 遥测 / 模型 / 视频 ----------

@pytest.mark.cts_id("CTS-T-01")
def test_telemetry_fields(server):
    client = _client(server)
    client.connect(arm=False)
    t = _telem(client)
    assert 0 <= t.fsm_state <= 3
    assert t.remote_age_ms >= 0
    assert t.policy_name in ("mock", "reference", "sim")
    client.close()


@pytest.mark.cts_id("CTS-M-01")
def test_model_state(server):
    client = _client(server)
    client.connect(arm=False)
    f = client.recv_type(frame.T_MODEL_STATE, timeout=2.0)
    st = messages.unpack_model_state(f.payload)
    expected = capmod.joint_order_hash(client.caps["model"]["joint_order"])
    assert st["joint_order_hash"] == expected
    assert st["joint_count"] == len(client.caps["model"]["joint_order"])
    assert st["flags"] & 0x04
    # 声明了 joint_ranges 的 capability：Agent 发出的关节状态必须落在范围内
    ranges = (client.caps.get("limits") or {}).get("joint_ranges")
    if ranges:
        assert len(ranges) == st["joint_count"]
        for value, bounds in zip(st["joint_pos"], ranges):
            assert bounds[0] - 1e-6 <= value <= bounds[1] + 1e-6, (value, bounds)
    client.close()


@MOCK_ONLY
def test_model_state_root_pose(make_server):
    """mock 根位姿钩子：root_pos/root_quat 必须原样进入 MODEL_STATE。"""
    if not (os.environ.get("URC_CTS_SERVER_BIN") or os.environ.get("URC_CTS_MOCK_BIN")):
        pytest.skip("root pose hooks are C++ mock only")
    server = make_server(["--adapter-root-x", "0.4", "--adapter-root-yaw", "0.6"])
    client = _client(server)
    client.connect(arm=False)
    st = messages.unpack_model_state(client.recv_type(frame.T_MODEL_STATE, timeout=2.0).payload)
    assert st["root_pos"][0] == pytest.approx(0.4, abs=1e-5)
    assert st["root_pos"][2] == pytest.approx(0.3, abs=1e-5)
    assert st["root_quat"][0] == pytest.approx(math.cos(0.3), abs=1e-5)
    assert st["root_quat"][3] == pytest.approx(math.sin(0.3), abs=1e-5)
    client.close()


@pytest.mark.cts_id("CTS-V-01")
def test_video_rgb888(video_server):
    client = _client(video_server)
    client.connect(arm=False)
    caps = client.caps
    stream = caps["streams"][0]
    assert stream["codecs"] == ["rgb888"] and stream["res"] == [160, 120]
    asm = VideoAssembler()
    got = None
    end = time.monotonic() + 3.0
    while time.monotonic() < end and got is None:
        f = client.recv(timeout=end - time.monotonic())
        if f and f.type == frame.T_VIDEO:
            got = asm.add(f.payload)
    assert got is not None
    meta, data = got
    assert len(data) == 160 * 120 * 3
    assert meta["frame_bytes"] == len(data)
    client.close()


def test_stale_state_injection(make_server):
    server = make_server(["--stale-state"])
    client = _client(server)
    client.connect(arm=False)
    end = time.monotonic() + 0.8
    while time.monotonic() < end:
        f = client.recv(timeout=end - time.monotonic())
        assert not (f and f.type == frame.T_MODEL_STATE), "stale-state should not send MODEL_STATE"
    client.close()


@pytest.mark.cts_id("CTS-M-02")
@pytest.mark.model_http
def test_model_token_auto_ttl(make_server, tmp_path):
    """CAPS 注入随机 token；TTL 前 200，过期后 401。"""
    kind = os.environ.get("URC_CTS_TARGET_KIND", "ref-server")
    if os.environ.get("URC_CTS_TARGET") or kind not in ("mock", "ref-server"):
        pytest.skip("model HTTP is not exposed by this target")
    probe = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    probe.bind(("127.0.0.1", 0))
    web_port = probe.getsockname()[1]
    probe.close()
    zip_path = tmp_path / "model.zip"
    with zipfile.ZipFile(zip_path, "w") as archive:
        archive.writestr("bundle.json", "{}")
    server = make_server([
        "--model-zip", str(zip_path), "--model-token-auto",
        "--model-token-ttl", "2", "--web-port", str(web_port),
    ])
    client = _client(server)
    ack = client.connect(arm=False)
    assert ack.caps_hash == capmod.caps_hash(client.caps)
    token = client.caps["model"]["token"]
    assert len(token) == 32
    url = f"http://127.0.0.1:{web_port}/api/v1/model/m20_piper.zip"
    req = urllib.request.Request(url, headers={"Authorization": f"Bearer {token}"})
    with urllib.request.urlopen(req, timeout=2) as response:
        assert response.status == 200
    time.sleep(2.2)
    with pytest.raises(urllib.error.HTTPError) as exc:
        urllib.request.urlopen(req, timeout=2)
    assert exc.value.code == 401
    client.close()


@pytest.mark.cts_id("CTS-M-03")
@pytest.mark.model_http
def test_model_token_single_use(make_server, tmp_path):
    """--model-token-uses 1：首次下载 200，第二次 401。"""
    kind = os.environ.get("URC_CTS_TARGET_KIND", "ref-server")
    if os.environ.get("URC_CTS_TARGET") or kind not in ("mock", "ref-server"):
        pytest.skip("model HTTP is not exposed by this target")
    probe = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    probe.bind(("127.0.0.1", 0))
    web_port = probe.getsockname()[1]
    probe.close()
    zip_path = tmp_path / "model.zip"
    with zipfile.ZipFile(zip_path, "w") as archive:
        archive.writestr("bundle.json", "{}")
    server = make_server([
        "--model-zip", str(zip_path), "--model-token-auto",
        "--model-token-uses", "1", "--web-port", str(web_port),
    ])
    client = _client(server)
    client.connect(arm=False)
    token = client.caps["model"]["token"]
    url = f"http://127.0.0.1:{web_port}/api/v1/model/m20_piper.zip"
    req = urllib.request.Request(url, headers={"Authorization": f"Bearer {token}"})
    with urllib.request.urlopen(req, timeout=2) as response:
        assert response.status == 200
        assert len(response.read()) > 0
    with pytest.raises(urllib.error.HTTPError) as exc:
        urllib.request.urlopen(req, timeout=2)
    assert exc.value.code == 401
    client.close()


@pytest.mark.cts_id("CTS-M-04")
@pytest.mark.model_http
def test_model_token_single_use_concurrent(make_server, tmp_path):
    """uses=1 时两个并发请求只能有一个 200。"""
    kind = os.environ.get("URC_CTS_TARGET_KIND", "ref-server")
    if os.environ.get("URC_CTS_TARGET") or kind not in ("mock", "ref-server"):
        pytest.skip("model HTTP is not exposed by this target")
    probe = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    probe.bind(("127.0.0.1", 0))
    web_port = probe.getsockname()[1]
    probe.close()
    zip_path = tmp_path / "model.zip"
    with zipfile.ZipFile(zip_path, "w") as archive:
        archive.writestr("bundle.json", "{}")
    server = make_server([
        "--model-zip", str(zip_path), "--model-token-auto",
        "--model-token-uses", "1", "--web-port", str(web_port),
    ])
    client = _client(server)
    client.connect(arm=False)
    token = client.caps["model"]["token"]
    url = f"http://127.0.0.1:{web_port}/api/v1/model/m20_piper.zip"

    def fetch() -> int:
        req = urllib.request.Request(url, headers={"Authorization": f"Bearer {token}"})
        try:
            with urllib.request.urlopen(req, timeout=3) as response:
                response.read()
                return response.status
        except urllib.error.HTTPError as exc:
            return exc.code

    from concurrent.futures import ThreadPoolExecutor
    with ThreadPoolExecutor(max_workers=2) as pool:
        codes = sorted(pool.map(lambda _: fetch(), range(2)))
    assert codes == [200, 401], codes
    client.close()


@pytest.mark.cts_id("CTS-M-05")
@pytest.mark.model_http
def test_model_token_per_session(make_server, tmp_path):
    """controller 与 viewer 各自拿到不同 token，且都能下载。"""
    kind = os.environ.get("URC_CTS_TARGET_KIND", "ref-server")
    if os.environ.get("URC_CTS_TARGET") or kind not in ("mock", "ref-server"):
        pytest.skip("model HTTP is not exposed by this target")
    probe = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    probe.bind(("127.0.0.1", 0))
    web_port = probe.getsockname()[1]
    probe.close()
    zip_path = tmp_path / "model.zip"
    with zipfile.ZipFile(zip_path, "w") as archive:
        archive.writestr("bundle.json", "{}")
    server = make_server([
        "--model-zip", str(zip_path), "--model-token-auto",
        "--web-port", str(web_port),
    ])
    url = f"http://127.0.0.1:{web_port}/api/v1/model/m20_piper.zip"
    # HELLO 之前没有任何会话 token，模型服务不得匿名可读。
    with pytest.raises(urllib.error.HTTPError) as exc:
        urllib.request.urlopen(url, timeout=2)
    assert exc.value.code == 401

    controller = _client(server)
    controller.connect(arm=False)
    controller_token = controller.caps["model"]["token"]

    viewer = _client(server)
    viewer.hello(role=1)
    viewer.auth()
    viewer.request_viewer()
    viewer_token = viewer.caps["model"]["token"]
    assert len(controller_token) == 32
    assert len(viewer_token) == 32
    assert controller_token != viewer_token, "controller/viewer token 必须按会话隔离"

    for token in (controller_token, viewer_token):
        req = urllib.request.Request(url, headers={"Authorization": f"Bearer {token}"})
        with urllib.request.urlopen(req, timeout=2) as response:
            assert response.status == 200
            assert len(response.read()) > 0
    controller.close()
    viewer.close()


@pytest.mark.cts_id("CTS-M-06")
@pytest.mark.model_http
def test_model_token_multi_viewer_isolation(make_server, tmp_path):
    """controller + 4 viewer 的 token 必须两两不同，且各自均可下载。"""
    kind = os.environ.get("URC_CTS_TARGET_KIND", "ref-server")
    if os.environ.get("URC_CTS_TARGET") or kind not in ("mock", "ref-server"):
        pytest.skip("model HTTP is not exposed by this target")
    probe = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
    probe.bind(("127.0.0.1", 0))
    web_port = probe.getsockname()[1]
    probe.close()
    zip_path = tmp_path / "model.zip"
    with zipfile.ZipFile(zip_path, "w") as archive:
        archive.writestr("bundle.json", "{}")
    server = make_server([
        "--model-zip", str(zip_path), "--model-token-auto",
        "--web-port", str(web_port),
    ])
    url = f"http://127.0.0.1:{web_port}/api/v1/model/m20_piper.zip"
    controller = _client(server)
    controller.connect(arm=False)
    tokens = [controller.caps["model"]["token"]]
    viewers = []
    try:
        for _ in range(4):
            viewer = _client(server)
            viewer.hello(role=1)
            viewer.auth()
            viewer.request_viewer()
            tokens.append(viewer.caps["model"]["token"])
            viewers.append(viewer)
        assert len(set(tokens)) == 5, "controller/viewer token 必须两两不同"
        for token in tokens:
            req = urllib.request.Request(url, headers={"Authorization": f"Bearer {token}"})
            with urllib.request.urlopen(req, timeout=3) as response:
                assert response.status == 200
                assert len(response.read()) > 0
    finally:
        for viewer in viewers:
            viewer.close()
        controller.close()
