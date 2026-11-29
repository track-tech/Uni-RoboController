# Stage S2 Gate — 最小参考 Agent 方案

| 项 | 值 |
|---|---|
| Gate | S2（方案阶段） |
| 结论 | **PASS（设计门禁通过，可进入实现）** |
| 评审 | 4 名独立评审 × 3 轮（Round 1/2/3）+ 最终窄审确认 |
| Brief | [stage-S2-brief.md](stage-S2-brief.md) Rev.3.1（commit `fdc3ebb`） |
| 日期 | 2026-11-29 |

## 1. 范围冻结

- 交付 `IRobotAdapter`（与 [08](../08-robot-abstraction.md) §5 对齐）+ 共享 `UrcServer` +
  `urc-reference-agent` + CTS 双目标（mock / reference-agent）。
- 拆 **S2a**（纯抽取 `robot_adapter`/`server_core`/`AdapterRuntime`，S1 行为零变化）与
  **S2b**（参考 Agent、配置、`URC_CTS_SERVER_BIN`/`TARGET_KIND`、CI job、文档回写）。
- 不做：真实 SDK/ROS 2/rl_sar、GStreamer/H.264、深度/地图、生产级配置热更新。
- 安全权威：claim/arm/ESTOP/看门狗/TTL/重放由 `UrcServer` 单点负责；adapter 只接收已校验命令，
  安全动作由 server 驱动；App/Agent 不是最终安全边界。

## 2. 评审结论汇总

| 评审 | Round 1 | Round 2 | Round 3/最终 | 结论 |
|---|---|---|---|---|
| 协议/互操作 | FAIL（2 P0） | P0 关闭，1 P1 | PASS | P0=0/P1=0（P2 记录） |
| 安全/失效 | FAIL（2 P0） | P0 关闭，4 P1 | PASS（可 Gate） | P0=0/P1=0（P2 记录） |
| 构建/平台 | FAIL（2 P0） | P0 关闭，3 P1 | PASS（可 Gate） | P0=0/P1=0（P2 记录） |
| 测试/范围 | FAIL（2 P0） | P0 关闭，4 P1 | PASS（可 Gate） | P0=0/P1=0（P2 记录） |

### 关键关闭项

1. **适配器契约**：`safe_action/zero/damping/get_down/estop`、generation/命令信箱清空、
   `safe_action` 优先、100 ms 超时 `EVENT 0x0006`、fault bit4/5；AdapterRuntime 独立线程 + 心跳。
2. **CTS 双目标**：`URC_CTS_SERVER_BIN` + 必填 `URC_CTS_TARGET_KIND`、`--expect-target`、
   `--camera/--no-camera` 与 capability 选择矩阵、`--test-hooks` 编译/运行门、skipped=0。
3. **控制-only CAPS**：schema `streams` 允许空；`capability.reference_agent.json` 与实际一致；
   `--camera` 切换含流 capability；启动严格校验。
4. **执行载体**：CMake target 表、CI secret/artifacts/sigterm/soak、`urc_runtime_tests`/
   `urc_config_tests`、mock 回归与 S2a 证据。
5. **文档**：03/07/08/09/16/18 已同步；reference README/agent.json 已提交。

## 3. Gate 条件与实现要求

- 实现顺序：**S2a 先合入并通过 S1 mock CTS + 30 min soak + ASAN**，再 S2b。
- S2a 不改变 S1 协议/安全行为；S1 CTS 报告 target=mock 仍全绿。
- S2b 必须产出两份 CTS 报告（mock / reference-agent）与 `--expect-target` 输出。
- 实现完成后由独立审计（task-37）复核 P0 证据与 mutant，再关闭 S2。
- P2 需在实现中顺手处理或记录：
  - `AdapterRuntime` 平台归属（Windows 默认构建）；
  - CTS-T-01 `policy_name` 对 reference-agent 的断言；
   - `--camera`/`--capability` 优先级；
   - `model.present` 与无 bundle 的 M0 例外；
   - docs/18 `URC_CTS_CAPABILITY`；
   - `tools/make_ref_capability.py` 纳入 lint 或删除；
   - `--server-bin` 笔误、target 枚举补 `ref-server`。

## 4. 证据

- Brief Rev.3.1 + docs 03/07/08/09/16/18 diff：commit `fdc3ebb`。
- 4 份 Round 1/2/3 评审记录（本目录 `stage-S2-brief.md` 修订历史 + 任务板 task-21..34）。
- 评审一致结论：P0=0、P1 关闭；最终安全/构建/测试/协议均“可 Gate”。
- 实现与审计任务：task-36（实现，S2a/S2b）、task-37（独立审计）、task-38（整改复审）。
- 实现提交：`8397837`（S2）+ `fedf716`（审计整改）；审计见 [stage-S2-audit.md](stage-S2-audit.md) 与 [stage-S2-audit-response.md](stage-S2-audit-response.md)。
- **执行偏差（已书面接受）**：S2a/S2b 未拆两次提交，合并为 `8397837`；等效证据为 S1 mock CTS/向量/30 min soak 基线 + 本次全量 CI/soak。后续阶段恢复分段提交要求。
- CI 证据：
  - run [46242342040](https://github.com/track-tech/Uni-RoboController/actions/runs/46242342040)：lint / vectors / cts / mock-integration / mock-asan / agent-x86_64 / reference-agent / agent-aarch64 全 success；reference-agent 含双目标 CTS、SIGTERM、Release hooks 负例、safe_action_timeout agent-only、5 min soak。
  - run [46238015434](https://github.com/track-tech/Uni-RoboController/actions/runs/46238015434)：9/9 job success，含 30 min mock-soak。
- 静态检查：`check_links`、`check_caps`（6/6）、`pytest -m static` 通过。
