#!/usr/bin/env python3
"""URDF+STL 模型包 hash 工具。

格式 urdf+stl/v1：
    sha256( b"urdf+stl/v1\n" +
            concat(sorted( f"{sha256(file)} {rel_path}\n" )) )

`bundle_hash` 不包含 bundle.json / LICENSE / SOURCE，只覆盖运行时模型文件
（URDF + 其引用的全部 mesh）。
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import zipfile
from pathlib import Path

FORMAT = "urdf+stl/v1"
ROOT = Path(__file__).resolve().parents[1]
MESH_RE = re.compile(r'filename="([^"]+)"')


def normalize(raw: str) -> str:
    clean = raw.replace("\\", "/")
    while clean.startswith("./"):
        clean = clean[2:]
    if clean.startswith("/") or any(part == ".." for part in clean.split("/")):
        raise SystemExit(f"非法模型文件路径: {raw}")
    return clean


def collect_files(bundle_dir: Path, urdf: str) -> list[str]:
    urdf_path = bundle_dir / urdf
    if not urdf_path.is_file():
        raise SystemExit(f"URDF 不存在: {urdf_path}")
    text = urdf_path.read_text(encoding="utf-8")
    files = {normalize(urdf)}
    for raw in MESH_RE.findall(text):
        files.add(normalize(raw))
    for rel in sorted(files):
        path = bundle_dir / rel
        if not path.is_file():
            raise SystemExit(f"引用的模型文件不存在: {path}")
    return sorted(files)


def file_sha256(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(1024 * 1024), b""):
            digest.update(chunk)
    return digest.hexdigest()


def bundle_hash(bundle_dir: Path, files: list[str]) -> str:
    digest = hashlib.sha256()
    digest.update((FORMAT + "\n").encode("utf-8"))
    for rel in sorted(files):
        line = f"{file_sha256(bundle_dir / rel)} {rel}\n"
        digest.update(line.encode("utf-8"))
    return digest.hexdigest()


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--dir", default=str(ROOT / "android/app/src/bundled/assets/m20_piper"))
    parser.add_argument("--urdf", default="M20_Piper.urdf")
    parser.add_argument("--capability", default=str(ROOT / "protocol/examples/capability.m20_piper.json"))
    parser.add_argument("--write-manifest", action="store_true")
    parser.add_argument("--update-capability", action="store_true")
    parser.add_argument("--zip", default=None)
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()

    bundle_dir = Path(args.dir)
    files = collect_files(bundle_dir, args.urdf)
    value = bundle_hash(bundle_dir, files)
    cap_path = Path(args.capability)
    cap = json.loads(cap_path.read_text(encoding="utf-8"))
    expected = f"sha256:{value}"
    manifest = {
        "format": FORMAT,
        "urdf": args.urdf,
        "files": files,
        "sha256": value,
    }

    print(f"format: {FORMAT}")
    print(f"files:  {len(files)}")
    print(f"hash:   {value}")

    if args.write_manifest:
        (bundle_dir / "bundle.json").write_text(
            json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        print(f"wrote {bundle_dir / 'bundle.json'}")

    if args.zip:
        zip_path = Path(args.zip)
        zip_path.parent.mkdir(parents=True, exist_ok=True)
        manifest_path = bundle_dir / "bundle.json"
        if not manifest_path.is_file():
            manifest_path.write_text(
                json.dumps(manifest, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
        with zipfile.ZipFile(zip_path, "w", compression=zipfile.ZIP_DEFLATED) as zf:
            for rel in files + ["bundle.json"]:
                zf.write(bundle_dir / rel, arcname=rel)
        print(f"wrote {zip_path} ({zip_path.stat().st_size} B)")

    if args.update_capability:
        text = cap_path.read_text(encoding="utf-8")
        text = re.sub(r'("bundle_hash"\s*:\s*")[^"]*(")', rf'\g<1>{expected}\g<2>', text, count=1)
        text = re.sub(r'("format"\s*:\s*")[^"]*(")', rf'\g<1>{FORMAT}\g<2>', text, count=1)
        cap_path.write_text(text, encoding="utf-8")
        print(f"updated {cap_path}")

    if args.check:
        problems = []
        model = cap.get("model") or {}
        if model.get("format") != FORMAT:
            problems.append(f"capability format={model.get('format')} != {FORMAT}")
        if model.get("bundle_hash") != expected:
            problems.append(f"capability bundle_hash={model.get('bundle_hash')} != {expected}")
        manifest_path = bundle_dir / "bundle.json"
        if not manifest_path.is_file():
            problems.append(f"缺少 {manifest_path}")
        else:
            saved = json.loads(manifest_path.read_text(encoding="utf-8"))
            if saved.get("sha256") != value:
                problems.append(f"bundle.json sha256={saved.get('sha256')} != {value}")
            if saved.get("files") != files:
                problems.append("bundle.json files 列表与当前模型不一致")
            if saved.get("format") != FORMAT:
                problems.append("bundle.json format 不一致")
        if problems:
            for problem in problems:
                print(f"[FAIL] {problem}")
            return 1
        print("[OK] capability / bundle.json / 文件内容一致")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
