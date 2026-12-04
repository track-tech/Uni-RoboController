#!/usr/bin/env python3
"""把 32 字节 secret 文件转成 App 可直接粘贴的 URCPAIR 配对码。

用法:
  python tools/pair_code.py /path/to/mock.secret
  # 输出: URCPAIR:QQ43...=
"""
import argparse
import base64
import sys
from pathlib import Path


def main() -> int:
    parser = argparse.ArgumentParser(description="生成 URCPAIR 配对码")
    parser.add_argument("secret_file", type=Path)
    args = parser.parse_args()
    try:
        secret = args.secret_file.read_bytes()
    except OSError as exc:
        print(f"读取失败: {exc}", file=sys.stderr)
        return 1
    if len(secret) != 32:
        print(f"secret 必须是 32 字节，实际 {len(secret)}", file=sys.stderr)
        return 1
    print("URCPAIR:" + base64.b64encode(secret).decode("ascii"))
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
