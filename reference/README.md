# 参考 Agent 示例

> **这是最小示例，不是生产 Agent**。它只实现 S2 的“能发现、能连接、能控制、能回状态”骨架，
> 用 `SimAdapter` 模拟机器人；真实机器人适配请按 [08 机器人抽象](../docs/08-robot-abstraction.md) 实现 `IRobotAdapter`。

## 构建

```bash
cmake -S agent -B agent/build -DURC_BUILD_APPS=ON -DURC_ENABLE_TEST_HOOKS=ON
cmake --build agent/build -j
```

## 生成 secret（32 字节，权限 600）

```bash
cd reference
mkdir -p ../artifacts
python -c "import os; open('urc.secret','wb').write(os.urandom(32))"
chmod 600 urc.secret
```

## 校验配置 / 启动

```bash
./agent/build/urc-reference-agent --config reference/agent.json --check-config
./agent/build/urc-reference-agent --config reference/agent.json
```

默认 `camera=false`，capability 为 `capability.reference_agent.json`（`streams: []`，无视频源）；
需要视频测试图时：

```bash
./agent/build/urc-reference-agent --config reference/agent.json --camera
```

## CTS

```bash
URC_CTS_SERVER_BIN=$PWD/agent/build/urc-reference-agent \
URC_CTS_TARGET_KIND=reference-agent \
URC_CTS_REQUIRE_EXTERNAL=1 \
URC_CTS_REPORT=conformance/cts-agent-report.json \
python -m pytest conformance -m dynamic -q

python tools/check_cts_report.py --suite dynamic \
  --dynamic conformance/cts-agent-report.json --expect-target reference-agent
```

## 目录

- `agent.json`：示例配置（相对路径按本目录解析；`urc.secret` 不提交）。
- `urc.secret`：本地生成，已在 `.gitignore` 忽略。
- `../protocol/examples/capability.reference_agent.json`：control-only capability。
