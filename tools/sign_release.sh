#!/usr/bin/env bash
# 用环境变量指定的 keystore 签名 unsigned release APK。
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

APK=""
OUT=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    --apk) APK="$2"; shift 2 ;;
    --out) OUT="$2"; shift 2 ;;
    *) echo "unknown arg: $1"; exit 2 ;;
  esac
done
[[ -n "$APK" && -f "$APK" ]] || { echo "missing --apk"; exit 2; }
: "${URC_KEYSTORE:?set URC_KEYSTORE}"
: "${URC_KEY_ALIAS:?set URC_KEY_ALIAS}"
: "${URC_STORE_PASS:?set URC_STORE_PASS}"
: "${URC_KEY_PASS:?set URC_KEY_PASS}"
OUT="${OUT:-${APK%.apk}-signed.apk}"

if [[ -z "${APKSIGNER:-}" ]]; then
  SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-}}"
  if [[ -n "$SDK" && -d "$SDK/build-tools" ]]; then
    APKSIGNER="$(find "$SDK/build-tools" -type f -name apksigner | sort -V | tail -1)"
  fi
fi
if [[ -z "${APKSIGNER:-}" ]]; then
  APKSIGNER="$(command -v apksigner || true)"
fi
[[ -n "$APKSIGNER" && -x "$APKSIGNER" ]] || { echo "apksigner not found (set APKSIGNER or ANDROID_HOME)"; exit 1; }

"$APKSIGNER" sign --ks "$URC_KEYSTORE" --ks-key-alias "$URC_KEY_ALIAS" \
  --ks-pass "pass:$URC_STORE_PASS" --key-pass "pass:$URC_KEY_PASS" \
  --out "$OUT" "$APK"
"$APKSIGNER" verify --print-certs "$OUT" | head -5
echo "[OK] signed: $OUT"
