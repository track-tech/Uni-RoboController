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
if "$bin" --config "$cfg" --check-config >/dev/null 2>&1; then
  echo "missing secret was accepted" >&2
  exit 1
fi

echo "config tests ok"
