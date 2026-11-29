#!/usr/bin/env bash
# Copyright (c) 2026-2027 zbc
# 内容：运行 CTest；失败时把关键错误行输出为 GitHub Actions 注解，便于定位。
# 用法：tools/run_ctest.sh <build-dir>
set -uo pipefail

build="${1:?usage: run_ctest.sh <build-dir>}"
log="$(mktemp)"
trap 'rm -f "$log"' EXIT

ctest --test-dir "$build" --output-on-failure -V 2>&1 | tee "$log"
rc=${PIPESTATUS[0]}
if [ "$rc" -ne 0 ]; then
  echo "--- ctest failure summary ---"
  grep -E 'Test +#|Failed|FAILED|error:|Assertion|assert' "$log" | head -60 || true
  awk '/The following tests FAILED/{flag=1} flag{print}' "$log" | head -20 | while IFS= read -r line; do
    echo "::error::ctest: ${line}"
  done
  grep -E 'Failed|FAILED|error:|Assertion|assert' "$log" | head -20 | while IFS= read -r line; do
    echo "::error::ctest: ${line}"
  done
fi
exit "$rc"
