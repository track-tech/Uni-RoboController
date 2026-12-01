#!/usr/bin/env bash
# 一键 release gate：从当前工作区构建并跑协议/App/Agent/CTS/模型分发检查。
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

step() { printf '\n=== %s ===\n' "$1"; }

if ! python3 -c "import pytest" >/dev/null 2>&1; then
  echo "[FAIL] 需要可用的 python 环境（pytest）"
  exit 1
fi

step "C++ build + ctest"
cmake -S agent -B agent/build -DCMAKE_BUILD_TYPE=Release \
  -DURC_BUILD_APPS=ON -DURC_ENABLE_TEST_HOOKS=ON -DURC_WERROR=ON >/dev/null
cmake --build agent/build -j >/dev/null
ctest --test-dir agent/build --output-on-failure

step "Android tests / lint / APKs"
(
  cd android
  ./gradlew :core:protocol:test :app:testDebugUnitTest :app:lintDebug \
    :app:assembleDebug :app:assembleRelease
)
python3 tools/check_apk_assets.py \
  --apk android/app/build/outputs/apk/debug/app-debug.apk --expect present

step "Vectors / model bundle"
python3 tools/codec_ref/difftest.py --all
python3 tools/model_bundle.py --check

step "Model HTTP(S) + token"
python3 tools/test_model_http.py
python3 tools/test_model_http.py \
  --tls-cert tools/model_tls/server.crt \
  --tls-key tools/model_tls/server.key --token test-token

step "CTS static"
python3 -m pytest conformance -m static -q

step "CTS dynamic (mock)"
URC_CTS_SERVER_BIN="$ROOT/agent/build/mock_robot" \
URC_CTS_TARGET_KIND=mock URC_CTS_REQUIRE_EXTERNAL=1 \
python3 -m pytest conformance -m dynamic -q

step "Docs / whitespace"
python3 tools/check_links.py
git diff --check

printf '\n[OK] release gate passed\n'
