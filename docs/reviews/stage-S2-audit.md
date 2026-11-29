# Stage S2 独立审计 — 最小参考 Agent（`urc-reference-agent`）

| 项 | 值 |
|---|---|
| 结论 | **CONDITIONAL（P0=0；P1×7；30 min soak 未完成）→ S2 暂不可关闭** |
| 审计对象 | HEAD `855c5b9`（与实现证据提交 `f4af33e` 同树，tree `6147c00`）；实现 `8397837` + 修复 `61bd2d6`/`a6ec1f7`/`7fc9e50` |
| 依据 | [stage-S2-brief.md](stage-S2-brief.md) Rev.3.1、[stage-S2-gate.md](stage-S2-gate.md)、S1 冻结协议/安全/CTS |
| 日期 | 2026-11-29 |
| 方法 | 只读通读 + 旧 `mock_server.cpp` 对照 + 本地复建（MSYS2 g++，Windows 无 cmake/bash，仓内未改实现）+ 预登记 mutant 复现 + GitHub Actions API 核对 |
| CI 证据 | run [#25 46237356176](https://github.com/track-tech/Uni-RoboController/actions/runs/46237356176)（success）；run [#26 46238015434](https://github.com/track-tech/Uni-RoboController/actions/runs/46238015434)（同树，审计截止 07:56Z 时 mock-soak 已运行约 29 min，仍 in_progress） |

## 1. 已确认正向项

1. **安全权威单点成立**：claim/arm/ESTOP/watchdog/TTL/重放/限速全部在 `UrcServer`
   （`server_core.cpp:280-325` 接收门、`436-495` 会话、`497-543` 控制校验、`545-561` ESTOP、
   `601-661` 定时器）；适配器不持有 socket/会话，server 校验 range/mode 后才 `submit`
   （`server_core.cpp:497-543`）。`fault_flags` bit0=watchdog、bit1=estop、bit4=adapter_stall、
   bit5=safe_pending（`server_core.cpp:592-599`）与 `docs/03-protocol.md:86` 一致。
2. **S1 回归未退化**：对照 `8397837^:agent/src/mock_server.cpp` 与 `server_core.cpp`，无安全语义回退；
   变化为 adapter 抽取后的异步 apply（≤10 ms）、新增 fault bit4/5、允许 control-only capability，均属 S2 设计内。
   本地复建：`urc_vectors` 167 checks/0 failures；`urc_adapter_tests`、`urc_runtime_tests` 通过；
   mock CTS 17/17、reference-agent CTS 17/17，`check_cts_report --expect-target` 两份均 OK；
   `check_links`/`check_caps`(6/6)/`gen_vectors --check`/`pytest -m static` 通过。
3. **CTS 双目标机制真实**：`conftest.py:103-124` 按 SERVER_BIN/TARGET_KIND 显式选 capability 并写报告 target；
   本地两份报告 target 分别为 `mock`/`reference-agent`；CI 两个 job 的 checker 步骤 success，非按二进制名猜测。
4. **参考配置自洽**：`reference/agent.json` 相对路径按配置目录解析；`--check-config` rc=0；
   缺 secret/坏 capability/adapter 白名单/camera↔streams 不匹配均 rc=2；`streams: []` 与 `camera:false` 一致；
   SIGTERM rc=0 且 stats 落盘（`tools/check_sigterm.sh` 通过）。
5. **CI 证据链**：run #25（head `f4af33e`）8 job success（lint/vectors/cts/mock-integration/mock-asan/
   agent-x86_64/reference-agent/agent-aarch64），mock-soak skipped（非 [soak] 提交）。
   run #26（head `855c5b9`，与 f4af33e 同树）除 mock-soak 外全 green；reference-agent job 含 config/help/SIGTERM/
   CTS/5 min soak 全 success，aarch64 含 `urc-reference-agent --help`。

## 2. P0

无。未发现绕开 `UrcServer` 的认证/arm/看门狗/急停/TTL/重放路径，未发现 CTS 双目标假执行。

## 3. P1（关闭或书面接受前不得关闭 S2）

| ID | 断言 | 证据 | 复现 | 建议 |
|---|---|---|---|---|
| P1-1 | 预登记 **mutant5（关闭 safe_action_timeout）不可捕获**；`EVENT 0x0006` 无任何测试/运行配置可触发 | `server_core.cpp:614-635`：仅 `adapter_stalled_` 才发 0x0006；`SimAdapter` 不阻塞（`robot_adapter.cpp:61-73`），无失败注入钩子可制造 stall+ESTOP；`git grep 0x0006/safe_timeout` 在 `conformance/`、`tools/` 零命中 | 删除 `server_core.cpp:628-634` 整块后重建 mock，跑全套 dynamic CTS → **仍全绿、checker OK**（本地已复现） | 增加可注入阻塞 adapter（server 级 test hook 或 runtime 单测直接驱动 UrcServer），断言 0x0006+bit4/5+stats；把 mutant5 纳入回归 |
| P1-2 | Gate 宣称关闭的**适配器输出契约校验未实现**：启动 joint_order 一致性、NaN/Inf fault、视频尺寸/fps 与 CAPS 一致均无代码；mutant2 不可捕获 | `server_core.cpp:207-221` 仅长度不等静默丢帧、无 NaN/isfinite、无启动 `model_meta()` 校验（`git grep model_meta` 只有 AdapterRuntime 自用）；`robot_adapter.cpp:179` 直接令 `meta_.joint_order = cap_.joint_order`（自证）；`send_video` 只按帧自带 w/h 算长度（`server_core.cpp:223-245`）。与 `docs/08:200-205`、brief §3.1 冲突 | 删除 `server_core.cpp:210` 长度守卫重建，跑 CTS → **全绿**（本地已复现）；换用错关节数/NaN 的 adapter 无负例可跑 | server 启动时比对 `runtime_->model_meta().joint_order` 与 capability 并拒绝；`model_state`/`telemetry` 做 isfinite 与长度校验置 fault；补 CTS/单测负例 |
| P1-3 | **generation/命令信箱清空/陈旧命令丢弃未按 brief §3.2 实现**：`AdapterCommand` 无 generation 字段，`submit()` 不比较；mutant4 的“信箱/generation”断言缺失 | `robot_adapter.h:29-33`、`robot_adapter.cpp:227-246`（safe 只清 `command_pending_` 并 ++generation，命令不带 generation）；`test_runtime.cpp:86-118` 只测 safe 优先/心跳/stall | 删除 `robot_adapter.cpp:240` 的 `command_pending_ = false;` 重建 `urc_runtime_tests` → **仍通过**（本地已复现） | 命令携带 generation、消费端丢弃过期；补“submit 后立刻 safe，陈旧命令不得 apply”断言及 ESTOP 后必须重新 arm 的 server 级用例 |
| P1-4 | **test-hooks 编译期门缺失**：`URC_ENABLE_TEST_HOOKS` 仅定义不使用；mock 无需 `--test-hooks` 即接受注入；Release 负例不存在 | `agent/CMakeLists.txt:30-53` 定义宏；`git grep URC_ENABLE_TEST_HOOKS -- agent app` 仅 CMake；`mock_robot.cpp:59-69` 无运行期门。与 `docs/07:246`、`docs/18:180`、brief §5.2 冲突 | `mock_robot ... --hold-next-ms 100`（无 `--test-hooks`）实测正常启动（rc=124=started） | 源码加 `#ifdef URC_ENABLE_TEST_HOOKS` 守卫并在运行期强制 `--test-hooks`；CI 增加 Release（OFF）下 `--test-hooks` 必须非零退出的负例 |
| P1-5 | **验收测试覆盖远低于 brief §7.1/§7.4，且存在 Release 假绿**：`test_adapter` 仅 2 例、全 `assert`（NDEBUG 下断言消失）；`urc_config_tests` 仅 3 例；`--check-config` 不校验端口冲突 | `test_adapter.cpp:15-65`（`assert` 无 NDEBUG 保护）；`test_config.sh:17-34`（仅有效/未知字段/缺 secret）；`urc-reference-agent.cpp:219-232` 不 bind 端口。`urc_runtime_tests` 已用 `check()`，NDEBUG-safe | `assert` 版单测在 `-DNDEBUG` 下恒过（CI 的 mock-integration/agent-x86_64/aarch64 均为 Release）；占用 47900/47901 后 `--check-config` 仍 rc=0（本地已复现） | 单测改 `check()`/gtest 风格；补齐 NaN/关节顺序/限位/帧尺寸/端口冲突/优先级/`--help`/stats 不可写负例；`--check-config` 增加 bind 探测 |
| P1-6 | 预登记 **mutant3（关闭 --expect-target 校验）不可捕获**：checker 无任何负例测试/CI 步骤 | `check_cts_report.py:34-57`；`git grep check_cts_report` 仅 CI 正向调用；`test_protocol.py`/`test_static.py` 无 checker 测试 | 临时把 `check_cts_report.py:36` 的 target 比较改为 `if False:`，对 `target=reference-agent` 报告执行 `--expect-target mock` → **返回 0**（本地已复现）；原版返回 1 | 增加 `tools` 单测或 CI 负例：错 target 必须 rc=1；P0 缺失/额外/重复 ID、skipped=1 亦应失败 |
| P1-7 | Gate §3 要求“S2a 先合入并通过 S1 mock CTS+30 min soak+ASAN，再 S2b”“拆两次提交”，实际为单提交 `8397837`（S2a+S2b 同提交），S2a 先验证据无法绑定 | `git show --stat 8397837`；Gate §3/§9；run #20（8397837）当时**failure**，首个全绿 run 已是修复后 `f4af33e` | `git log --oneline -6`；`git show --stat 8397837` | 在 Gate/进度记录中显式接受该偏差并记录等效证据（S2a 行为回归由 S1 CTS+向量覆盖），或将后续阶段强制执行两段提交 |

## 4. P2（记录/随手修复）

| ID | 问题 | 证据 |
|---|---|---|
| P2-1 | SIGTERM 未执行 brief §4 的 `safe_action(kZero)`，也无 2 s 强制退出 1；`check_sigterm.sh` 只验 rc/stats | `urc-reference-agent.cpp:253-262`、`server_core.cpp:77-82`、`robot_adapter.cpp:216-225`、`tools/check_sigterm.sh:36-41` |
| P2-2 | CTS external 契约未实现：`URC_CTS_TARGET_KIND=external` 被拒，报告 target 写成 `host:port` 而非 `external` | `conftest.py:103-111,166-173,252-255`，对照 `docs/18:177-186`、brief §5.1 |
| P2-3 | `check_cts_report` 的“P0 ID 双向相等”只有“缺失”方向，不拒绝额外/重复 ID | `check_cts_report.py:40-42` |
| P2-4 | `fsm_state` 从不发 3=fault（`docs/03:85`）；0x0006 发送前已清 bit5，与“伴随 bit4/5”不完全一致 | `server_core.cpp:196,628-634` |
| P2-5 | reference capability 仍含 `map`/`plugins`/`model.present`（brief §10 “清理”未全落）；CI 把 `reference/urc.secret` 作 artifact 上传 | `capability.reference_agent.json`、`ci.yml:130-139` |
| P2-6 | config 测试仅在 `URC_BUILD_APPS`+bash 下注册（brief §6.1 称“全平台/无论 APPS 进 CTest”）；reference-agent 未进 ASAN 构建执行 | `CMakeLists.txt:70-72`、`ci.yml:140-172` |
| P2-7 | brief §3.2 的 `apply_command` 1 ms 预算/>2 ms warning 未实现（run 循环无计时） | `robot_adapter.cpp:297-353` |

## 5. 预登记 mutant 复现矩阵（brief §7.1）

| # | mutant | 期望捕获 | 实测 | 结论 |
|---|---|---|---|---|
| 1 | 跳过 `safe_action` 回调 | runtime/CTS-S-03 | `urc_runtime_tests` 失败（`safe_seen`） | ✔ 可捕获 |
| 2 | 关闭 joint 长度/顺序校验 | CTS-M-01/负例 | 删除 `server_core.cpp:210` 后全套 CTS 全绿 | ✘ 不可捕获（无负例） |
| 3 | 关闭 `--expect-target` | checker 负例 | 无 checker 负例；改造 checker 后错 target 仍 rc=0 | ✘ 不可捕获 |
| 4 | BlockingAdapter 500 ms | 信箱/generation/safe 断言 | `stalled` 部分可捕获；删信箱清空后测试仍通过，无 generation 断言 | △ 部分 |
| 5 | 关闭 `safe_action_timeout` | 0x0006/fault bit4/5 | 删除整块后全套 CTS 全绿 | ✘ 不可捕获 |

复现环境（Windows 无 cmake，本审计用 MSYS2 g++ 手工复建；CI 环境用 CMake）：
`cmake -S agent -B /tmp/b -DCMAKE_BUILD_TYPE=Debug -DURC_BUILD_APPS=ON -DURC_ENABLE_TEST_HOOKS=ON && cmake --build /tmp/b -j`；
mutant 补丁在仓库副本上做（`server_core.cpp:210`、`628-634`、`robot_adapter.cpp:240`、`check_cts_report.py:36`），
不改本仓文件；命令见上表“复现”列。

## 6. 未完成事项

1. **30 min mock soak 未完成**：run #26 `mock-soak` job 于 07:27Z 启动，审计截止（07:56Z）仍 in_progress；
   Gate §3/§9 要求其 success 才可关闭 S2。完成后需核对 `artifacts/soak-report.json`（RSS/fd/exit_code=0）。
2. P1-1..P1-7 修复或由用户书面接受，并补 mutant 1–5 的捕获载体。
3. P2 逐条处理或记录接受；`docs/07/08/16/18` 中与实现不符的“编译期 hooks 拒绝/启动 joint_order 校验/generation”措辞需回写。
4. Gate 证据需绑定 run #25（或 #26 全绿）SHA 与两份 `cts-*.json`、soak 报告，替换当前“待复跑”表述。

## 7. 结论

架构与安全权威边界（UrcServer 单点、adapter 隔离）成立，S1 回归与 CTS 双目标执行证据真实，
无 P0。但 brief §3.1/§3.2 多项冻结项（adapter 输出校验、generation、safe_action_timeout）未实现或不可验证，
5 个预登记 mutant 中 3 个不可捕获、1 个部分，且 30 min soak 仍在进行 → **S2 不能关闭**。
整改 P1 并补齐 soak 与负例/CI 注入载体后可复审为 PASS。
