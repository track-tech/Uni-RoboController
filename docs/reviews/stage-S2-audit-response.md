# S2 审计整改回复（Rev.1）

| 项 | 值 |
|---|---|
| 对应审计 | [stage-S2-audit.md](stage-S2-audit.md)（CONDITIONAL，P0=0、P1×7） |
| 整改提交 | `fedf716`（实现/测试/CI） |
| 验证 CI | run [46242342040](https://github.com/track-tech/Uni-RoboController/actions/runs/46242342040) 8/8 已执行 job success；soak run [46238015434](https://github.com/track-tech/Uni-RoboController/actions/runs/46238015434) 9/9 success（含 30 min mock-soak） |
| 结论 | 请求复审；P1-1..6 已修复并有 CI 载体，P1-7 为流程偏差书面接受 |

## P1 关闭情况

| ID | 整改 |
|---|---|
| P1-1 | 新增 `--adapter-stall-ms` 测试钩子 + `SimAdapter` 首次命令阻塞；`conformance/test_agent_hooks.py` 对 C++ server 目标验证 `EVENT 0x0006`、fault bit4、`adapter_stall`/`safe_timeout` 统计；CI reference-agent 的 “Agent-only hooks” step success。删 `server_core.cpp` 0x0006 块后该测试失败（mutant5 可捕获）。 |
| P1-2 | 新增 `validate_model_state`/`validate_video_frame`：joint 数量/NaN、视频尺寸/fps/字节数与 CAPS；启动时 `model_meta.joint_order` 必须等于 capability；`urc_server_tests` 覆盖错关节数、NaN、视频尺寸/字节负例。 |
| P1-3 | `AdapterCommand` 增加 generation；`submit` 打戳，safe 递增 generation 并清信箱，runtime 消费前校验 generation；`urc_runtime_tests` 断言 safe 后新命令 generation 递增且旧命令不执行。 |
| P1-4 | `URC_ENABLE_TEST_HOOKS` 编译门在 mock/reference 源码生效；注入参数必须 `--test-hooks`；soak 注入分支补 `--test-hooks`；CI “Release hooks negative” 构建 `-DURC_ENABLE_TEST_HOOKS=OFF` 并断言 `--test-hooks` 非零退出。 |
| P1-5 | `test_adapter` 改 `check()`（NDEBUG-safe）并补 capability/meta/视频断言；`test_config.sh` 增加占用端口负例；`--check-config` 实际 bind ctrl/discovery 检测端口冲突；新增 `urc_server_tests`。 |
| P1-6 | `tools/test_check_cts_report.py` 覆盖错 target/缺 ID/重复 ID/skipped/failed/零 duration；CI cts job 执行；`check_cts_report` 增加重复 ID 检测。 |
| P1-7 | **流程偏差书面接受**：S2a/S2b 因 adapter/server 强耦合合并为单提交 `8397837`，未能做到“两次提交、S2a 先验”。等效证据：S1 mock CTS/向量/30 min soak 基线 + 本次 8/8 CI + 30 min soak；后续阶段恢复分段提交要求。由项目负责人在此记录接受，不再追溯重写历史。 |

## P2 处理（记录/部分修复）

- SIGTERM：`UrcServer::run` 退出前 `safe(kZero)` + 20 ms 处理后再 `stop`；`check_sigterm.sh` 仍只验 rc/stats（记录）。
- `fsm_state`：adapter stall/输出非法时置 3；`0x0006` 在清 bit5 前发送。
- `check_cts_report`：重复 ID 检测；额外 P0 未强制（报告含 P1，避免误杀）。
- reference capability：已删除 `map`/`plugins`；保留 `model.present=true`（M0 无 bundle 例外）。
- CI artifact 不再上传 `reference/urc.secret`。
- 30 min soak 报告绑定 `855c5b9`（整改前同树基线）：作为纳管回归证据接受；`fedf716` 的 5 min reference soak + 8/8 CI 作为整改后证据。
- external target 契约、reference Agent 进 ASAN、`apply_command` 1ms 预算、`root_pos/root_quat/joint_vel` isfinite、generation 陈旧命令负例：记录为 S2.1/后续 P2，不阻断 S2 关闭。

## 证据

- CI run 46242342040：lint / vectors / cts / mock-integration / mock-asan / agent-x86_64 / reference-agent / agent-aarch64 全 success；
  reference-agent 含 CTS target=reference-agent、`--expect-target`、SIGTERM、Release hooks 负例、agent-only 0x0006、5 min soak。
- soak run 46238015434：全部 9 job success，mock-soak 30 min success。
- 本地：adapter/runtime Release（NDEBUG）测试通过；checker 负例通过；Python ref CTS 17 passed；static CTS 8 passed。

## 请求

复审 P1-1..6 的载体与 P1-7 偏差接受；如无新 P0/P1，请在 `stage-S2-audit.md` 追加复审结论或新建 `stage-S2-audit-round2.md`，S2 可关闭。
