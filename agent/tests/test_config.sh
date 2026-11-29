#!/usr/bin/env bash
# Copyright (c) 2026-2027 zbc
# 内容：参考 Agent 配置校验负例（未知字段/缺 secret/坏 capability）。
# 用法：tests/test_config.sh <urc-reference-agent> <repo-root>
set -euo pipefail

bin="${1:?binary required}"
root="${2:?repo root required}"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
secret="$tmp/urc.secret"
head -c 32 /dev/urandom >"$secret"
cap="$root/protocol/examples/capability.reference_agent.json"
stats="$tmp/stats.json"
cfg="$tmp/agent.json"

cat >"$cfg" <<EOF
{"capability":"$cap","secret_file":"$secret","stats_file":"$stats","adapter":"sim","camera":false}
EOF
"$bin" --config "$cfg" --check-config >/dev/null

cat >"$tmp/bad.json" <<EOF
{"capability":"$cap","secret_file":"$secret","stats_file":"$stats","adapter":"sim","camera":false,"unknown_field":1}
EOF
if "$bin" --config "$tmp/bad.json" --check-config >/dev/null 2>&1; then
  echo "unknown config field was accepted" >&2
  exit 1
fi

rm -f "$secret"
if "$bin" --config "$cfg" --check-config >/dev/null; then
  echo "missing secret was accepted" >&2
  exit 1
fi

head -c 32 /dev/urandom >"$secret"

python3 - "$cfg" "$bin" <<'PY'
import socket
import subprocess
import sys

cfg, binary = sys.argv[1], sys.argv[2]
sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
sock.bind(("127.0.0.1", 47800))
try:
    rc = subprocess.run([binary, "--config", cfg, "--check-config"],
                        stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode
finally:
    sock.close()
if rc == 0:
    print("occupied ctrl port was accepted", file=sys.stderr)
    sys.exit(1)
PY

echo "config tests ok"
