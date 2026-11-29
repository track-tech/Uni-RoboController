#!/usr/bin/env bash
# Copyright (c) 2026-2027 zbc
# 内容：启动参考 Agent/服务端，发送 SIGTERM，断言退出码为 0 且 stats 文件已落盘。
# 用法：tools/check_sigterm.sh <binary> <config> [stats_file]
set -euo pipefail

bin="${1:?usage: check_sigterm.sh <binary> <config> [stats_file]}"
cfg="${2:?usage: check_sigterm.sh <binary> <config> [stats_file]}"
stats="${3:-}"

log="$(mktemp)"
"$bin" --config "$cfg" >"$log" 2>&1 &
pid=$!

cleanup() { kill -KILL "$pid" 2>/dev/null || true; rm -f "$log"; }
trap cleanup EXIT

sleep 2
if ! kill -0 "$pid" 2>/dev/null; then
  echo "server exited before SIGTERM:" >&2
  cat "$log" >&2
  exit 1
fi

kill -TERM "$pid"
set +e
wait "$pid"
rc=$?
set -e
if [ "$rc" -ne 0 ]; then
  echo "SIGTERM exit code $rc (expected 0):" >&2
  cat "$log" >&2
  exit 1
fi

if [ -n "$stats" ] && [ ! -s "$stats" ]; then
  echo "stats file not written: $stats" >&2
  exit 1
fi

echo "sigterm ok: rc=0 stats=${stats:-n/a}"
