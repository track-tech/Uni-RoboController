# ADR-0018：模型下载 token 按 URC 会话隔离

- 状态：Accepted
- 日期：2026-12-02
- 关联：ADR-0017（模型下载鉴权）、CTS-M-02..05

## 背景

`--model-token-auto` 原先在 Agent 启动时生成一个全局 token，注入所有 CAPS。
所有 controller/viewer 共享同一 token，任何一个会话泄露 token 都可被其他会话
（甚至未建立 URC 会话的客户端）复用；`--model-token-ttl/uses` 只能缩小窗口。

## 决定

启用 `--model-token-auto` 时：

1. 每次 controller HELLO 生成独立 16 字节随机 token，写入该 controller 的 CAPS；
2. 每个 viewer HELLO 生成独立 token，写入该 viewer 的 CAPS；
3. CAPS hash 按会话计算，HELLO_ACK/CAPS 与该会话一致；
4. 模型 HTTP(S) 服务维护 token 注册表，支持多个 token 同时有效；
5. token 随会话结束（超时/重连/被替换）注销，模型服务不再接受；
6. auto 模式下模型服务在注册首个 token 前拒绝匿名下载（401），避免启动窗口；
7. `--model-token-ttl` / `--model-token-uses` 按每个会话 token 独立生效。

静态 `--model-token` 保持原有语义（单 token、启动时注册），兼容旧 capability。
App 不需要改动：它只读取自己 CAPS 里的 `model.token` 并带 Bearer 下载。

## 理由

- token 与 URC 认证会话一一对应，泄露一个 viewer token 不影响 controller/其他 viewer；
- 会话结束时能主动注销，优于仅靠 TTL；
- 多会话仍需同时可用，不能把模型服务限制为单 token；
- CAPS 是加密通道下发，token 不暴露在明文发现广播中。

## 后果

- 正面：消除共享 token 的横向复用；auto 模式无匿名下载窗口；
- 负面：CAPS 内容/hash 每会话不同，缓存 CAPS hash 的客户端需按会话更新；
- 兼容：静态 token 与旧 capability 不变；外部 target 若不支持模型 HTTP 会跳过相关 CTS；
- 残余：静态 `--model-token` 仍是共享 token，生产应优先用 auto + TTL/uses。

## 备选

- 全局轮换 token：不能解决并发会话的隔离；
- 在 HTTP 头夹带 URC session_id：模型服务需理解 URC 会话生命周期，耦合更高；
- 仅依赖 TTL/uses：不能阻止会话结束后的 token 复用。
