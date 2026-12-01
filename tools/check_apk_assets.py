#!/usr/bin/env python3
"""检查 APK 是否包含 m20_piper 资产。"""

from __future__ import annotations

import argparse
import sys
import zipfile
from pathlib import Path

PREFIX = "assets/m20_piper/"


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--apk", required=True)
    parser.add_argument("--expect", choices=["present", "absent"], default="present")
    args = parser.parse_args()
    path = Path(args.apk)
    if not path.is_file():
        print(f"[FAIL] missing APK: {path}")
        return 1
    with zipfile.ZipFile(path) as archive:
        entries = [name for name in archive.namelist() if name.startswith(PREFIX)]
    print(f"[INFO] {path}: {len(entries)} m20_piper assets")
    if args.expect == "present" and not entries:
        print("[FAIL] expected bundled m20_piper assets")
        return 1
    if args.expect == "absent" and entries:
        print("[FAIL] expected no bundled m20_piper assets")
        return 1
    print("[OK]")
    return 0


if __name__ == "__main__":
    sys.exit(main())
