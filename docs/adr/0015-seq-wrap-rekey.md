# 0015 seq 回绕前强制 rekey

## 状态

Accepted（v1 安全边界）

## 背景

URC v1 每方向/会话使用 u32 `seq`，AES-256-GCM 的 nonce 为
`dir(1B) || 0x00×3 || seq(u64 LE)`。由于线上只传输 u32，**同一密钥下 seq 每 2^32 帧必然重复**，
nonce 复用会破坏 GCM 的机密性与完整性。

按 100 Hz 控制/50 Hz 遥测估算，2^32 帧约数百天；但这是协议级安全边界，不能依赖“跑不到”。

## 决定

- 定义 `REKEY_THRESHOLD = 0xF0000000`（留约 2^28 帧收尾余量）。
- Agent 在发送侧达到阈值时：
  1. 发送 EVENT `0x0004`（session_expired），消息 `seq rekey required`；
  2. 立即 `reset_session`：清密钥、会话 ID、replay 窗口、`tx_seq=0`；
  3. 客户端重新 HELLO/AUTH，HKDF 派生新密钥。
- App 在发送侧达到阈值时拒绝再发任何帧（`SeqPolicy.ensureSendable`），
  抛出 `0x0102` 并提示重连；绝不允许 `seq` 回绕后继续使用旧密钥。
- viewer 会话的 `tx_seq` 独立；达到阈值直接驱逐，由 viewer 重连。
- 硬上限 `0xFFFFFFFF`：`send`/`send_viewer` 直接拒绝，作为最后一道保险。

## 理由

- 不改动线上帧格式，v1 可立即实现；
- 阈值远离回绕点，事件帧本身仍有唯一 nonce；
- 会话重建本来就有完整握手/认证/claim 流程，复用现有状态机；
- 客户端与 Agent 两侧都设防，避免单侧实现遗漏。

## 后果

- 长期运行会经历一次短暂断流 + 重连（数百天一次）；
- `tx_seq` 在会话重置时归零，接收端 replay 窗口必须同步重建（已实现）；
- 监控应记录 `seq_rekey` 统计；若频繁触发，说明阈值配置或流量异常；
- 未来 v2 可评估 u64 seq 或带内 rekey，彻底消除该边界。

## 备选

- 仅依赖“跑不到 2^32 帧”：不可接受；
- 带内 HKDF rekey 帧：需要新消息类型与跨端状态机，v1 不做；
- 直接改 u64 seq：破坏 v1 帧头兼容性，留待 v2。

## 验证

- Kotlin `SeqPolicyTest`：阈值下可发、阈值处/之上拒绝；
- mock/ref `--seq-limit N` 测试钩子；
- CTS `test_seq_threshold_forces_rekey`：低阈值触发后旧会话结束、新 HELLO 可连接。
