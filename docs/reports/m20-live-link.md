# M20_Piper 只读联调报告（mock Agent）

> 日期：2026-12-01　状态：**通过（只读链路）**　范围：发现以外的手动连接 → AUTH → claim → CAPS → TELEM / MODEL_STATE。

## 1. 目标与边界

- 目标：验证 App 能在运行时**真实连接 Agent**，并用 `MODEL_STATE` 驱动 M20_Piper 的 24 个关节；
- 明确不做：CTRL、arm、急停、视频、mDNS/UDP 自动发现、重连窗口；
- 对端：仓库自带 `agent/build/mock_robot`，capability 使用新增的
  [`protocol/examples/capability.m20_piper.json`](../../protocol/examples/capability.m20_piper.json)（24 关节、`mobile_manipulator`）。

## 2. 实现

- 新增 `android/core/protocol`（纯 JVM，`check_kmp_ready.py` 通过）：
  - CRC-32/ISCSI、32 B 帧头、AES-256-GCM（AAD=帧头且 crc 置 0）；
  - HKDF-SHA256 方向子密钥、AUTH 证明、2048 重放窗口；
  - HELLO/AUTH/claim、CAPS 分片重组、TELEM（最小 protobuf）、MODEL_STATE；
  - 1 s PING 保活（服务端 5 s 无帧会 `session expired`）。
- App：`robot/RobotLink` 管理连接与状态；查看器按 CAPS `joint_order` 建立
  关节名 → URDF joint 映射，校验两次 `joint_order_hash`，并用 30 Hz `joint_pos` 驱动 `UrdfPose`。
- 越界关节按 URDF 限位截断并显示告警（mock 的 SimAdapter 对 prismatic 夹爪也发 ±0.2，
  超出 ±0.035 m 行程）。
- 连接入口：查看器「连接 mock」对话框；调试可用 intent extra
  （`host/port/secret`，secret 为 64 位 hex，仅联调用）。

## 3. 验证

### 3.1 协议单测

```bash
cd android && ./gradlew :core:protocol:test
```

12 个测试全绿（含直接消费 `protocol/vectors` 的 83 个用例）：帧/加密帧、CRC、HKDF、AUTH、
AEAD/错误 AAD、CAPS/TELEM/MODEL_STATE、分片、重放窗口（含 u32 回绕）。

### 3.2 与 mock 的端到端

```bash
agent/build/mock_robot --bind 0.0.0.0 --ctrl-port 47800 --discovery-port 47810 \
  --capability protocol/examples/capability.m20_piper.json \
  --secret-file <32B secret> --stats-file artifacts/mock-stats.json
```

模拟器（android-35 x86_64，SwiftShader）连接 `10.0.2.2:47800`：

- mock stats：`authenticated=true, claimed=true, armed=false`，`sessions_expired` 在
  保活后不再增长；`rx_frames` 仅含 HELLO/AUTH/claim/PING（未发 CTRL）；
- App 画面：`LIVE 只读`、`MODEL #7406 · 24 关节`、`TELEM DISARMED · 88% · remote —`；
- `MODEL_STATE` 序号持续增长（#3779 → #4930 → #7261 → #7406），姿态随数据变化；
- `TOTAL PSS` 约 150 MB；无崩溃/ANR；
- 软件渲染 11–17 Hz；真机 GPU 预计 30 Hz 数据 / 60 FPS。

截图：`artifacts/viewer-live.png`（LIVE），`artifacts/viewer-demo.png`（未连接演示姿态）。

## 4. 已知问题

| 问题 | 说明 / 下一步 |
|---|---|
| mock 关节数据不区分关节类型 | 夹爪 prismatic 被发 ±0.2；App 截断并告警。mock 侧应改为按 capability 限位生成 |
| `remote —` | 只读不发送 CTRL，`remote_age_ms=9999` 属预期 |
| 5 s 会话超时 | 依赖 1 s PING；切后台/进程被杀后需重新连接 |
| claim 单控制者 | mock 未实现 viewer 角色；调试时其它客户端会被 0x0103 拒绝 |
| 无自动发现 | 手动 IP/端口；mDNS/UDP 广播与 QR 配对后置 |
| secret 通过 intent 传入 | 仅调试；正式方案走 QR/PIN + Keystore，禁止日志落盘 |
| 冷启动解析 5–7 s | 连接同时解析 21 MB 网格；可先加载低模或移到模型包缓存后加载 |

## 5. 结论

“手动连接 → 加密会话 → CAPS → MODEL_STATE 驱动真实 URDF”链路已打通，
可继续在此基础上做自动发现、重连与模型包 HTTP 化。
