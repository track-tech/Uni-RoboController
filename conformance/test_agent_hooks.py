# Copyright (c) 2026-2027 zbc
"""Agent-only 动态测试：safe_action_timeout / 适配器 stall 事件（0x0006）。

仅对 SERVER_BIN 目标运行（需要 --adapter-stall-ms 测试钩子），不进入 Python ref 的
dynamic P0 报告；由 reference-agent / mock 的 agent 测试步骤执行。
"""
from __future__ import annotations

import time

import pytest

from cts.client import UrcClient
from urc_ref import frame, messages

pytestmark = [pytest.mark.agent_only]

EVT_ESTOP_ACKED = 0x0001
EVT_SAFE_TIMEOUT = 0x0006


def _client(server) -> UrcClient:
    return UrcClient(server.secret, server.addr)


def _recv_event(client: UrcClient, code: int, timeout: float = 3.0):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        f = client.recv(timeout=end - time.monotonic())
        if f is None:
            break
        if f.type == frame.T_EVENT:
            ev = messages.unpack_event(f.payload)
            if ev["code"] == code:
                return ev
    raise TimeoutError(f"event 0x{code:04x} not received")


def _wait_fault(server, client: UrcClient, mask: int, timeout: float = 3.0):
    end = time.monotonic() + timeout
    while time.monotonic() < end:
        f = client.recv_type(frame.T_TELEM, timeout=end - time.monotonic())
        t = messages.unpack_telem(f.payload)
        if t.fault_flags & mask:
            return t
    raise TimeoutError("fault flags not observed")


def _wait_stats(server, key: str, timeout: float = 3.0) -> dict:
    end = time.monotonic() + timeout
    stats = {}
    while time.monotonic() < end:
        stats = server.stats()
        if stats.get(key, 0) >= 1:
            return stats
        time.sleep(0.03)
    return stats


@pytest.mark.motion
def test_safe_action_timeout_reported(make_server):
    server = make_server(["--adapter-stall-ms", "400"])
    client = _client(server)
    client.connect()
    client.send_ctrl([16384, 0, 0, 0])  # 首个命令阻塞 adapter 400 ms
    time.sleep(0.03)
    client.send_estop()
    _recv_event(client, EVT_ESTOP_ACKED)
    _recv_event(client, EVT_SAFE_TIMEOUT, timeout=3.0)
    stats = _wait_stats(server, "safe_timeout")
    assert stats.get("adapter_stall", 0) >= 1
    assert stats.get("safe_timeout", 0) >= 1
    t = _wait_fault(server, client, 0x10)
    assert t.fault_flags & 0x10
    client.close()
