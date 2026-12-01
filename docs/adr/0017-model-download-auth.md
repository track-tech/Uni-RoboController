# ADR 0017：模型下载 Bearer token

## 状态

已接受（2026-12-01）。

## 背景

模型 zip 通过独立 HTTP(S) 服务分发，不经过 URC 加密通道。仅靠网络位置（局域网）
不能限制谁可以下载模型；模型可能包含厂商资产。

## 决策

- capability `model.token` 为可选字符串；空字符串表示不启用鉴权（兼容旧 Agent）；
- 非空时，App 下载请求带 `Authorization: Bearer <token>`；
- Agent/mock 的模型 HTTP(S) 服务按同一 token 校验，缺失/错误返回 401；
- token 通过 CAPS（URC 加密通道）下发；模型服务应使用 HTTPS，避免 token 在链路上明文；
- `--model-token` 为静态 token；`--model-token-auto` 在启动时生成 16 字节随机 token，
  注入 CAPS 的 `model.token`，并可用 `--model-token-ttl` 设置有效期；
- 自动 token 在 Agent 重启后变化，CAPS hash 随之变化；
- token 可按下载次数限制（含单次票据语义），但仍不按 viewer/controller 会话区分。

## 后果

- 旧 capability 不受影响；
- token 会出现在 App 内存与 HTTP 请求头，不应写入日志；
- 模型下载禁用自动重定向，避免 Authorization 被转发到其他源；
- 生产需要 HTTPS + 受系统信任证书；debug 的测试证书机制不适用于生产；
- 后续可扩展为单次下载票据/按会话签发，而不改变传输方式。
