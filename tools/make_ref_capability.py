# Copyright (c) 2026-2027 zbc
"""
内容：
    生成 S2 参考 Agent 的 control-only capability 示例（streams=[]，无 HTTP/地图/媒体声明）。

用法：
    python tools/make_ref_capability.py
"""
import json
import pathlib

root = pathlib.Path(__file__).resolve().parents[1]
src = json.loads((root / "protocol/examples/capability.mock_quadruped.json").read_text(encoding="utf-8"))
src["robot_id"] = "l4w4-reference"
src["name"] = "L4W4 Reference (no media)"
src["streams"] = []
src["description"] = "S2 参考 Agent 默认能力：仅控制/遥测/模型状态，不声明视频流"
src.get("transport", {}).pop("web_port", None)
src["map"] = {"capable": False}
src.setdefault("plugins", {})["adapter"] = "sim"
for key in ("url", "bundle_hash", "format"):
    src.get("model", {}).pop(key, None)
(root / "protocol/examples/capability.reference_agent.json").write_text(
    json.dumps(src, ensure_ascii=False, indent=2) + "\n", encoding="utf-8"
)
print("reference capability written")
