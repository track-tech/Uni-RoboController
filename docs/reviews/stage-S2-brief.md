# Stage S2 Brief — 最小参考 Agent（`urc-reference-agent`）Rev.3.1

| 项 | 值 |
|---|---|
| 阶段 | S2 |
| 状态 | **Final（Round 3 终审 delta 已修：SIGTERM/soak/capability/文档/CI）** |
| 日期 | 2026-11-29 |
| 依赖 | S1 已完成并通过审计；协议/安全/CTS 语义冻结 |
| 交付 | `IRobotAdapter` 抽象 + 共享 `UrcServer` + `urc-reference-agent` + CTS 双目标证据 |

> Rev.2 覆盖并优先于 Rev.1；实现拆为 **S2a（纯抽取，零行为变化）** 与 **S2b（参考 Agent/配置/CTS 双目标）**，
> 两个子阶段同一 Gate，S2a 回归必须全绿后才进入 S2b。

## 1. 目标与成功标准

1. 抽出与 [08-robot-abstraction.md](../08-robot-abstraction.md) §5 对齐的 **`IRobotAdapter`**：
   协议/会话/安全/传输由 `UrcServer` 单点负责；适配器只做机器人侧。
2. 新增 `urc-reference-agent`：配置驱动、单形态、默认无相机；可被 App/CTS 发现、配对、claim+arm、
   控制、TELEM、MODEL_STATE。
3. `mock_robot` 改为 `UrcServer + SimAdapter + 测试注入`，S1 的 CTS P0/向量/安全行为不退化。
4. 同一套 CTS P0 对 **mock 与 reference-agent 各跑一次**，报告 target 可验证、skipped/xfail=0。
5. CI：新增 `reference-agent` job；S2a 回归（mock CTS + soak 快跑）不得回退。
6. 不实现真实 SDK/ROS 2/rl_sar/相机编码；S2 只证明骨架与接口可用。

## 2. S2a / S2b 范围

### S2a（纯抽取，先做）

- `agent/include/urc/robot_adapter.h` + `src/robot_adapter.cpp`：`IRobotAdapter`、`Command`、`Telemetry`、
  `ModelState`、`ModelMeta`、`SafeAction`、`Health`、`AdapterConfig`（JSON）。
- `server_core.h/.cpp`：由 `mock_server.cpp` 拆出协议/会话/安全/定时器/统计/注入；
  新增 **AdapterRuntime**（独立控制线程 + 最新命令信箱 + 状态快照 + 心跳）。
- `mock_robot`：`UrcServer` + `SimAdapter`；注入参数保持 CLI 不变。
- 回归：S1 C++ 向量 167、mock CTS 17 dynamic、ASAN/CTest、30 min soak（可先 5 min 快跑，Gate 前补 30 min）。

### S2b（参考 Agent）

- `agent/apps/urc-reference-agent.cpp` + `reference/agent.json`；
- `--config`/CLI/环境变量优先级；配置校验、`--check-config`、`--help`；
- `urc-reference-agent` 使用同一 `SimAdapter` + `UrcServer`，**默认无注入、默认无相机**；
- CTS `URC_CTS_SERVER_BIN` + `--expect-target` 校验；CI `reference-agent` job；
- 文档 07/08/16/18 同步。

## 3. 适配器接口（与 08 §5 对齐，冻结）

```cpp
enum class SafeAction { kZero, kDamping, kGetDown, kEstop };

struct AdapterCommand {          // 已由 UrcServer 完成 range/mode/JTTL 校验
    uint32_t mode;
    std::vector<float> axes;     // 物理值，按 capability order
    uint16_t buttons;
};

struct TelemetryView {           // 适配器只填机器人侧
    uint8_t battery_pct;
    float x, y, yaw;
    std::vector<float> joint_q, joint_dq, joint_tau;
    std::string policy_name;
    uint32_t inference_us, episode_len;
};
struct ModelStateView {
    std::array<float,3> root_pos;
    std::array<float,4> root_quat;
    std::vector<float> joint_pos, joint_vel;
    uint8_t frame_id, flags;      // flags bit2=root valid；无 target pose 时 bit0/1=0
};
struct ModelMeta {
    std::string uri;              // 文件路径/内嵌资源
    std::array<uint8_t,32> sha256;
    std::vector<std::string> joint_order;
};
struct Health { bool ok; std::string detail; };

class IRobotAdapter {
public:
    virtual ~IRobotAdapter() = default;
    virtual AdapterConfig schema() const = 0;                 // 配置字段/默认值（JSON schema 子集）
    virtual bool init(const AdapterConfig& cfg, std::string& err) = 0;
    virtual const Capability& capability() const = 0;         // canonical JSON + caps_hash + joint_order_hash
    virtual void on_enter_armed() = 0;
    virtual void on_disarm() = 0;
    virtual void apply_command(const AdapterCommand& cmd) = 0; // 控制线程 100 Hz；不得阻塞 >1 ms
    virtual void safe_action(SafeAction action) = 0;           // zero/damping/get_down/estop
    virtual void on_mode_change(uint32_t mode) = 0;
    virtual TelemetryView telemetry() const = 0;
    virtual ModelStateView model_state() const = 0;
    virtual ModelMeta model_meta() const = 0;
    virtual std::optional<VideoFrame> next_video() = 0;        // RGB888；可选
    virtual Health health() const = 0;
};
```

### 3.1 权威边界（冻结）

| 数据/动作 | 权威方 | 规则 |
|---|---|---|
| fsm_state / fault_flags / state_age_ms | **UrcServer** | 由会话/arm/看门狗/estop 合成，adapter 不得覆盖 |
| claim/arm/estop/watchdog/TTL/重放/限速 | **UrcServer** | adapter 不接触网络/会话 |
| 关节顺序/数量 | `capability.joint_order` | server 校验 `model_state.joint_pos.size()` 相等，
  且启动时 `model_meta.joint_order` 必须与 capability `joint_order` 完全一致（含顺序）；不一致拒绝启动/置 fault |
| 关节值/根位姿 | adapter | 顺序必须等于 capability；NaN/Inf → server fault |
| 安全动作 | server 调 `safe_action` | 看门狗/会话超时/disarm → zero/damping；ESTOP → estop；
        adapter 不支持的动作 → server fault 并记录 |
| 视频 | adapter | RGB888 长度 = w*h*3；分辨率/fps 必须与 CAPS streams 一致，否则丢帧+fault |

### 3.2 适配器隔离（AdapterRuntime）

- `UrcServer` 网络/安全循环**不直接调用** adapters；由独立 **adapter 控制线程**执行：
  - 命令信箱：只保留最新 `Command`（100 Hz 消费）；
  - 状态快照：mutex/atomic 发布 `TelemetryView`/`ModelStateView`；
  - `safe_action` 通过高优先级原子标志传递；
  - 心跳：adapter 线程每周期 +1；server 每 10 ms 检查，>50 ms 无心跳 → `fault_flags.bit4`
    （adapter_fault/stall）、disarm、记录 `adapter_stall`，网络/ESTOP 处理不受阻塞。
- 局限：线程隔离不能抢占厂商 SDK 的阻塞调用；S2 明确“adapter 必须非阻塞”，
  实机最终安全仍由机器人固件看门狗兜底（09 文档）。该限制写入 08/07。
- **安全动作与命令时序（Rev.3 冻结）**：
  - `AdapterRuntime` 维护 `generation`；`safe_action` 入队时 generation++、清空命令信箱；
    命令携带 generation，过期命令直接丢弃；恢复后必须显式 arm 才接受新命令。
  - adapter 线程优先执行 `safe_action`，再消费命令；`safe_action_pending` 期间 server 拒绝
    `apply_command`（保持零速），避免“恢复瞬间执行陈旧运动命令”。
  - `apply_command` 硬预算 1 ms；>2 ms 记 warning，>50 ms 触发 stall（fault bit4、disarm）。
  - `safe_action` 在 100 ms 内未完成 → 发 `EVENT 0x0006 safe_action_timeout`、置 fault bit4/5；
    `estop_acked` 仅表示“server 已锁存 + 安全动作已入队”，不代表物理已停，App 必须同时显示 pending/超时。
  - 以上要求列入 `test_adapter`（fake BlockingAdapter）与 CTest，不只纸面。
- 适配器崩溃：进程级不隔离（S2）；`health()`/心跳异常 → server fault；S2.1 再评估独立进程。

## 4. 配置与启动（S2b）

`reference/agent.json`：

```json
{
  "bind": "0.0.0.0",
  "ctrl_port": 47800,
  "discovery_port": 47810,
  "web_port": 0,
  "capability": "../protocol/examples/capability.reference_agent.json",
  "secret_file": "urc.secret",
  "adapter": "sim",
  "camera": false,
  "stats_file": "../artifacts/reference-stats.json",
  "session_timeout_ms": 5000,
  "watchdog_ms": 300,
  "ctrl_ttl_ms": 200
}
```

- 路径解析：相对路径按 **配置文件所在目录**；`capability` 示例指向 `../protocol/...`。
- `adapter` 白名单：S2 仅 `sim`；未知值非零退出。
- `web_port: 0` 关闭 HTTP（S2 无 HTTP，不广播不可用端口）。
- 优先级：默认 < 配置文件 < CLI；未知字段拒绝；`--check-config` 只校验不启动。
- `secret_file` **必填**（不自动生成）；文件不存在/非 32 B → 退出码 2，不打印秘密；
  权限建议 0600，日志只打印 hash 前 4 字节；runbook 提供生成命令。
- 控制-only 默认：`capability.reference_agent.json` 的 `streams: []`（schema 已允许），
  `--camera` 时切换到 `capability.mock_quadruped.json`（含 rgb 流）；两者声明与实发一致。
- `bind` 默认 `127.0.0.1`（参考 Agent 示例为 `0.0.0.0` 需显式）；`--check-config` 校验端口冲突。
- 启动顺序：解析配置 → adapter.init → 加载 capability（schema/joint_order/safety.actions）
  → 绑定 socket → 打印监听信息；任一失败非零退出、不半启动。
- SIGTERM/SIGINT：停止网络循环 → `safe_action(kZero)` → 刷新 stats → 退出 0；超时 2 s 强制退出 1。

## 5. CTS 双目标（关闭 P0-02）

### 5.1 通用启动约定（mock / reference-agent 一致）

`conformance/conftest.py` 启动参数固定为：

```
--bind 127.0.0.1 --ctrl-port P --discovery-port D --capability C --secret-file S
--stats-file T [--no-camera|--camera] --session-timeout-ms ... --watchdog-ms ... --ctrl-ttl-ms ...
[--test-hooks]
```

- `URC_CTS_SERVER_BIN`：通用被测二进制；`URC_CTS_MOCK_BIN` 保留兼容（等价，优先级低于 SERVER_BIN）。
- `URC_CTS_TARGET_KIND=mock|reference-agent|external`：SERVER_BIN 模式**必填**；缺失/非法即失败，
  conftest 以此写报告 `target`，不按二进制名猜测；`--expect-target` 校验。
- **capability 选择矩阵（conftest 按 target/camera 明确选，不靠服务端猜）**：

| target | 用例需要视频 | capability 参数 | 服务端附加 |
|---|---|---|---|
| mock | 否 | `capability.mock_quadruped.json` | `--no-camera`（mock 测试开关） |
| mock | 是 | `capability.mock_quadruped.json` | `--camera` |
| reference-agent | 否 | `capability.reference_agent.json`（streams=[]） | `--no-camera` |
| reference-agent | 是 | `capability.mock_quadruped.json`（含 rgb 流） | `--camera` |
| external | — | `URC_CTS_CAPABILITY` 必填 | 不启动进程 |

- 参考 Agent 启动校验：`camera=false` 且 capability 含 streams → 退出码 2；
  `camera=true` 且 capability 无 streams → 退出码 2；不做静默剥离/补流，避免 CAPS 与实发不一致。

- `URC_CTS_REQUIRE_EXTERNAL=1`：无 SERVER_BIN/TARGET → 失败，禁止回退 Python ref。
- 报告 `target` 必须为 `mock` / `reference-agent` / `external`，由 conftest 显式标记；
  `tools/check_cts_report.py --expect-target` 校验。
- 负例：SERVER_BIN 指向不存在文件 → 启动失败；target 不符 → checker 失败；`REQUIRE_EXTERNAL` 无 target → 失败。

### 5.2 测试钩子（test-only）

- `--test-hooks` 允许：`--hold-next-ms`、`--stale-state`、`--drop`、`--corrupt-aead`；仅用于 CTS/开发，
  生产配置不传；编译期 `URC_ENABLE_TEST_HOOKS`（Debug/CI 默认 ON，Release 打包 OFF）拒绝这些参数。
- **S2a 兼容**：拆分期 mock 仍接受旧 CLI（无需 `--test-hooks`）；S2b 起统一要求 `--test-hooks`。
- CI 中 mock-integration / mock-asan / mock-soak / reference-agent 全部显式
  `-DURC_ENABLE_TEST_HOOKS=ON`；Release 构建新增负例：`--test-hooks` 必须非零退出。
- `video_server` fixture 传 `--camera`；其余 `--no-camera`。两者必须支持。
- 所有 P0 用例无 `mock_only` 条件跳过；skipped/xfail 必须 0。

### 5.3 报告校验

`check_cts_report.py` 新增：
- `--expect-target mock|reference-agent`；
- P0 ID 双向相等（11 dynamic + K-01 arch 分报告）；
- 全部 passed、skipped=0、xfail=0、`duration_ms>0`；
- CI 必须先 `test -x $SERVER_BIN`，失败上传报告。

## 6. CMake / CI

### 6.1 target 表

| target | 源 | 平台 | 依赖 |
|---|---|---|---|
| `urc_protocol` | 现有 | 全平台 | OpenSSL |
| `urc_adapter` | `robot_adapter.cpp` | 全平台 | nlohmann(SYSTEM)、urc_protocol |
| `urc_server` | `server_core.cpp`、`net.cpp` | POSIX | urc_protocol、urc_adapter |
| `mock_robot` | `apps/mock_robot.cpp` | POSIX | urc_server |
| `urc-reference-agent` | `apps/urc-reference-agent.cpp` | POSIX | urc_server |
| `urc_vectors` | 现有 | 全平台 | urc_protocol |
| `urc_adapter_tests` | `tests/test_adapter.cpp` | 全平台 | urc_adapter |
| `urc_runtime_tests` | `tests/test_runtime.cpp` | 全平台 | urc_adapter、AdapterRuntime、fake BlockingAdapter |
| `urc_config_tests` | `tests/test_config.cpp` | 全平台 | 配置解析/adapter 注册/校验 |

- `URC_BUILD_APPS=ON` 才构建 mock/reference；`urc_adapter_tests`/`urc_runtime_tests`/`urc_config_tests` 无论 APPS 都进 CTest。
- 第三方头 `SYSTEM` include；`URC_WERROR` 覆盖全部项目源。

### 6.2 CI job

```yaml
reference-agent:
  runs-on: ubuntu-latest
  timeout-minutes: 20
  steps:
    - checkout
    - setup-python 3.12
    - pip install pytest jsonschema zstandard cryptography
    - apt-get install cmake g++ libssl-dev
    - cmake -S agent -B agent/build -DURC_BUILD_APPS=ON -DURC_WERROR=ON -DURC_ENABLE_TEST_HOOKS=ON
    - cmake --build agent/build -j
    - ctest --test-dir agent/build --output-on-failure
    - mkdir -p artifacts
    - cd reference && python -c "import os; open('urc.secret','wb').write(os.urandom(32))" \
        && chmod 600 urc.secret && cd ..
    - test -x agent/build/urc-reference-agent
    - ./agent/build/urc-reference-agent --help
    - ./agent/build/urc-reference-agent --config reference/agent.json --check-config
    - bash tools/check_sigterm.sh agent/build/urc-reference-agent reference/agent.json artifacts/reference-stats.json
    - URC_CTS_SERVER_BIN=$PWD/agent/build/urc-reference-agent \
      URC_CTS_TARGET_KIND=reference-agent URC_CTS_REQUIRE_EXTERNAL=1 \
      URC_CTS_REPORT=conformance/cts-agent-report.json \
      python -m pytest conformance -m dynamic -q
    - python tools/check_cts_report.py --suite dynamic --dynamic conformance/cts-agent-report.json \
        --expect-target reference-agent
    - python tools/soak.py --bin agent/build/urc-reference-agent --config reference/agent.json \
        --no-inject --duration 300 --rate 100 --report artifacts/soak-agent.json
    - if: always() upload cts-agent-report.json + soak + logs
```

- mock-integration job同步改为 `URC_CTS_SERVER_BIN` + `URC_CTS_TARGET_KIND=mock` + `--expect-target mock`（或保留 MOCK_BIN 兼容）。
- aarch64 增加 `urc-reference-agent --help`。
- mock-soak 允许 `--server-bin`/`--no-inject` 启动 agent（无注入时 `--no-inject`）。

## 7. 测试与验收

1. `ctest`：
   - `urc_adapter_tests`：S1 向量 167 + SimAdapter 正/负例（NaN、joint 长度/顺序、限位、帧尺寸、
     safe_action、健康、时钟注入下的积分）；
   - `urc_runtime_tests`：fake BlockingAdapter 500 ms → stall 置 fault/disarm、命令信箱清空、
     generation 丢弃陈旧命令、`safe_action` 先于 apply_command、ESTOP 锁存/ACK 时序（ESTOP≤300 ms
     指 server 锁存/ACK/TELEM 路径；物理 safe_action 完成时间另记）；
2. mock CTS：P0 全绿、target=mock、skipped/xfail=0；
3. reference-agent CTS：P0 全绿、target=reference-agent、skipped/xfail=0；
4. 配置测试 `urc_config_tests`：未知字段/缺 secret/坏 capability/端口占用/adapter 白名单/web_port=0/
   `stats_file` 不可写 → 非零退出；`--check-config` 0/2；默认<文件<CLI 优先级；`--help`；
5. SIGTERM：`tools/check_sigterm.sh` 断言退出 0、stats 落盘、无半启动；
6. S2a 回归：mock CTS + 5 min soak 不退化；Gate 前补 30 min soak（判据写入报告）；
7. ASAN/UBSAN：mock/agent `--help`、短 CTS、config 负例；CI mock-asan job step。

### 7.1 预登记 mutant（审计）

1. 跳过 `safe_action` 回调 → `urc_runtime_tests`/CTS-S-03 失败；
2. 关闭 joint 长度/顺序校验 → CTS-M-01/负例失败；
3. 关闭 `--expect-target` 校验 → checker 负例失败；
4. BlockingAdapter 500 ms → stall 测试失败（信箱/generation/safe_action 断言）；
5. 关闭 `safe_action_timeout` → ESTOP ACK 测试失败（0x0006/fault bit4/5）。

## 8. 文档与回滚

- 回写：`docs/07`（JSON/配置/secret/生命周期）、`docs/08`（interface 与 JSON AdapterConfig、
  adapter 线程隔离/安全动作/视频校验）、`docs/16`（runbook/S2 验收）、`docs/18`（CTS env/target/test-hooks）。
- 回滚：S2 仅新增 adapter/server_core/reference 文件与 CTS 扩展；失败时恢复 `mock_server.cpp` 旧 target，
  S1 mock/CTS 不变。

## 9. Gate 证据（Rev.3 补执行载体）

- 4 份 Round 2 复审 + Round 3 窄审：P0=0，P1 关闭/接受；
- Brief Rev.3 + docs 03/07/08/16/18 diff + `capability.reference_agent.json`/schema 变更；
- `stage-S2-gate.md` PASS；
- 实现拆 S2a/S2b 两次提交，S2a 回归证据在前；
- **执行证据**（Gate 文档附 URL/命令输出，绑定 commit SHA）：
  - CI run：vectors / mock-integration / mock-asan / reference-agent / aarch64；
  - 两份 cts 报告（mock + reference-agent）+ `--expect-target` 输出；
  - 30 min soak 报告（mock）与 5 min soak 报告（reference-agent）；
  - `urc_adapter_tests`/`urc_runtime_tests`/`urc_config_tests`/SIGTERM 输出；
  - `task-35` Gate 通过后 `task-36` 实现、`task-37` 独立审计。

## 10. Rev.3 关闭项（对应 Round 2 P1）

| 来源 | 问题 | Rev.3 处理 |
|---|---|---|
| safety-1 | safe_action 与陈旧命令时序 | §3.2 generation/信箱清空/safe_action 优先/`safe_action_timeout` |
| safety-2 | stall 测试无载体 | §7 `urc_runtime_tests` + BlockingAdapter + mutant4 |
| safety-3 | fault bit 冲突 | 03 bit4=adapter_fault、bit5=safe_action_pending；§3.1 同步 |
| safety-4 | ESTOP ACK 与安全动作解耦 | 03 新增 `EVENT 0x0006`；ACK 语义=已入队；§7.1 mutant5 |
| build-1 | hooks 与 Release CI 冲突 | §5.2 所有注入 job 显式 `-DURC_ENABLE_TEST_HOOKS=ON`；S2a 旧 CLI 兼容 |
| build-2 | 配置路径/secret 矛盾 | §4 capability `../protocol/...`、secret 相对 config、runbook 生成 secret |
| build-3 | 配置/SIGTERM/soak 无载体 | §6.2 job + `urc_config_tests`/`check_sigterm.sh`/soak step；`reference/README.md` 交付 |
| protocol-1 | 默认 CAPS 声明视频但无相机 | schema `streams` 允许空；新增 control-only capability；`--camera` 切换带流 capability |
| protocol-2 | `Command` 重名 | 08 线协议保留 `Command`，适配器改 `AdapterCommand` |
| protocol-3 | target 无载体 | `URC_CTS_TARGET_KIND` 必填，报告/checker 三处校验 |
| protocol-4 | 关节顺序仅校验长度 | 启动时 `model_meta.joint_order` 与 capability hash 比对，负例 |
| tests-U1..U4 | target/hooks/测试/Gate 证据 | §5/§7/§9 上述条目 |
| 计数 | mock CTS 16→17 dynamic | Gate 证据使用 S1 实测 17 |
| 终审-构建 | SIGTERM 参数/secret/artifacts/soak 不可执行 | §6.2 加 secret/artifacts 步骤；`check_sigterm.sh <bin> <config> <stats>`；soak 扩 `--config/--no-inject/--server-args` |
| 终审-协议 | CTS 的 capability 选择未定义 | §5.1 增 target×camera 选择矩阵；参考 Agent 启动严格校验 streams |
| 终审-测试 | capability 假声明/文档漂移 | 清理 reference capability（web_port/map/plugins/model.url）；docs 07/08/09/16 同步 |

## 11. 待确认（Gate 前）

1. `--camera` 的参考 capability 是否复用 `capability.mock_quadruped.json`（S2 采用复用）。
2. Release 打包是否关闭 test hooks（S2 CI 之外不做打包验证，Gate 记录限制）。
3. 30 min soak 是否阻塞 Gate（Rev.3：阻塞；可并行跑）。


