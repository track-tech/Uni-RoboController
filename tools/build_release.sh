#!/usr/bin/env bash
# 生成可交付的本地 release 目录（APK 为 unsigned）。
# 默认 release 不含内置模型资产；--with-assets 显式打回。
set -euo pipefail
ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT"

VERSION="0.1.0-m20"
NO_ASSETS=1
while [[ $# -gt 0 ]]; do
  case "$1" in
    --version) VERSION="$2"; shift 2 ;;
    --with-assets) NO_ASSETS=0; shift ;;
    --no-assets) NO_ASSETS=1; shift ;;
    *) echo "unknown arg: $1"; exit 2 ;;
  esac
done

DIST="$ROOT/dist/release-$VERSION"
rm -rf "$DIST"
mkdir -p "$DIST"

GRADLE_ARGS=(:app:assembleRelease)
if [[ "$NO_ASSETS" == "0" ]]; then
  GRADLE_ARGS+=(-PincludeM20Assets=true)
fi
(
  cd android
  ./gradlew "${GRADLE_ARGS[@]}"
)

cp android/app/build/outputs/apk/release/app-release-unsigned.apk "$DIST/"
python3 tools/model_bundle.py --zip "$DIST/m20_piper.zip" >/dev/null
cp "protocol/examples/capability.m20_piper.json" "$DIST/"
{
  echo "version: $VERSION"
  echo "commit: $(git rev-parse HEAD)"
  echo "dirty: $(git status --porcelain | wc -l)"
  echo "no_assets: $NO_ASSETS"
  echo "built_at_utc: $(date -u +%Y-%m-%dT%H:%M:%SZ)"
} > "$DIST/VERSION.txt"
(
  cd "$DIST"
  sha256sum app-release-unsigned.apk m20_piper.zip capability.m20_piper.json > SHA256SUMS
)

echo "[OK] release directory: $DIST"
ls -1 "$DIST"
