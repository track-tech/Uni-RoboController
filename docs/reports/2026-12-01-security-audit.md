# 模型分发/鉴权安全审计（2026-12-01）

范围：模型 zip 下载、ETag/hash 校验、Bearer token、TLS、Android 网络配置、缓存。
基线：`7e5cefc`（会话 token；已推送，GitHub Actions 全绿）。
不改协议/代码，只记录当前证据与残余风险。

## 1. 结论

当前实现没有发现高危漏洞。模型分发的关键边界（zip 路径、大小、hash、token、
TLS 信任范围、缓存目录）都有明确限制，并有单测/CTS/模拟器证据。

主要残余风险是**部署与策略**，不是代码缺陷：

1. 模型 token 仍非单次票据；生成新 token 需要 Agent 重启或启用 `--model-token-auto`；
2. release 默认仍打包 21 MB M20 资产（可用 `-PexcludeM20Assets=true` 去除）；
3. 仓库包含 **仅测试用**的自签名私钥 `tools/model_tls/server.key`；
4. token 为空时模型服务不鉴权（兼容旧 Agent 的默认行为）。

## 2. 证据

### 2.1 zip / 缓存

- `ModelZip` 拒绝 `../`、绝对路径、越界路径；条目 ≤512，解压 ≤256 MB；
- 下载 ≤64 MB（Content-Length + 流式计数）；
- 解压到 `tmp-*` staging，校验 `bundle_hash` 后才原子移动到
  `cacheDir/models/<sha256>/`；
- 缓存命中仍重算 hash；坏 hash 不落缓存；
- `ModelInstallerTest` 覆盖正常、zip-slip、条目过多、解压炸弹、坏 hash、token、
  重定向、缓存淘汰；
- App 单测 25（含下载重试/取消）。

### 2.2 token

- capability `model.token` 可选；空值不鉴权；
- 静态 token 或 `--model-token-auto` 启动注入随机 32 hex token；
- `--model-token-ttl` 到期后 401；
- 缺失/错误 `Authorization` → 401；
- token 比较：C++ `CRYPTO_memcmp`、Python `hmac.compare_digest`；
- 下载禁用自动重定向，避免 token 被转发；
- CTS `CTS-M-02` 验证 TTL 200→401 与 `caps_hash` 一致；`CTS-M-04` 验证并发单次 token 只成功一次。

### 2.3 TLS / Android 网络

- C++/Python 模型服务支持 `--tls-cert/--tls-key`；最低 TLS 1.2，禁用压缩/重协商；
- debug `network_security_config` 仅对 `10.0.2.2` 信任测试证书，同域允许 HTTP；
- release APK 检查：
  - 无 `usesCleartextTraffic`；
  - 无 `networkSecurityConfig`；
  - 不含 `model_test_cert` / `model_tls` 资源（`unzip` 计数 0）；
- 模型服务默认只读固定路由，不支持上传/目录遍历；
- 冒烟覆盖 POST 405、畸形请求后仍可服务、4 路并发；TLS 会 drain 请求体避免 RST。

### 2.4 缓存/构建

- 缓存目录位于 App 私有 `cacheDir`；
- 最多保留 2 个 bundle，清理 `tmp-*`；
- 默认 debug/release 均含 31 个资产文件；无资产包为 0；
- release 相对模型 URL 默认 HTTPS；
- 无内置资产 APK 实测可下载并加载。

## 3. 残余风险与建议

| 风险 | 级别 | 建议 |
|---|---|---|
| 静态 token 可跨会话复用 | 中 | 生产用 `--model-token-auto` + 短 TTL/uses；auto token 按会话隔离并随会话注销 |
| 测试私钥入库 | 低（仅 debug） | 生产证书独立签发；不要把 test key 打进 release |
| release 默认内置资产 | 中 | 发布用 `-PexcludeM20Assets=true` + HTTPS 模型服务 |
| token 为空即无鉴权 | 中 | 生产 capability 必须设置 token；CI 检查非空 |
| 模型服务无速率限制 | 低 | 局域网/HTTPS 前提下可接受；公网需网关 |
| debug 允许 10.0.2.2 HTTP | 低 | 仅 debug；release 无该配置 |

## 4. 复现

```bash
# zip/token/redirect 单测
cd android && ./gradlew :app:testDebugUnitTest

# 模型 HTTP/HTTPS + token
python tools/test_model_http.py --token test-token
python tools/test_model_http.py --tls-cert tools/model_tls/server.crt \
  --tls-key tools/model_tls/server.key --token test-token

# release 不应包含 debug 证书/cleartext
unzip -l android/app/build/outputs/apk/release/app-release-unsigned.apk | \
  grep -c 'model_test_cert\|network_security'   # 0

# 动态 token/TTL + caps_hash
URC_CTS_SERVER_BIN=agent/build/mock_robot URC_CTS_TARGET_KIND=mock \
URC_CTS_REQUIRE_EXTERNAL=1 python -m pytest \
  conformance/test_protocol.py::test_model_token_auto_ttl -q
```
