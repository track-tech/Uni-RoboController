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

APKSIGNER="${APKSIGNER:-$(ls /home/tracker/android-sdk/build-tools/*/apksigner 2>/dev/null | tail -1)}"
[[ -n "$APKSIGNER" && -x "$APKSIGNER" ]] || { echo "apksigner not found"; exit 1; }

"$APKSIGNER" sign --ks "$URC_KEYSTORE" --ks-key-alias "$URC_KEY_ALIAS" \
  --ks-pass "pass:$URC_STORE_PASS" --key-pass "pass:$URC_KEY_PASS" \
  --out "$OUT" "$APK"
"$APKSIGNER" verify --print-certs "$OUT" | head -5
echo "[OK] signed: $OUT"
