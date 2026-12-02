# 验证闭环与安全门禁加固（2026-12-01）

> 状态：**通过**（三端向量 + CTS 门禁 + C++ 会话/CSPRNG/TTL/健康故障）
> 范围：只修“可验证性”和 fail-closed；不改变协议线上格式。

## 1. 背景

架构复审发现三类“看起来完成、实际未闭环”的问题：

1. `tools/codec_ref/difftest.py --all` 从仓库根调用 `android/gradlew`，必然失败；
2. Kotlin 只有 7 个手写测试，不消费 `protocol/vectors`；CI 也只 `assembleDebug`；
3. CTS 的 `--allow-motion` 只被保存、从未参与用例选择；C++ 服务端不校验加密帧 `session_id`，
   且 secret/session/robot_nonce 使用可预测 RNG。

本次逐项修复并给出可重复证据。

## 2. 修改

### 2.1 验证入口

- `tools/codec_ref/difftest.py`
  - Gradle 调用增加 `cwd=android/`；
  - `--all` 缺少 C++ 向量程序或 Android 工程时直接失败，不再静默 skip。
- `.github/workflows/ci.yml` 的 `android-build` job：
  - 构建 `urc_vectors`；
  - 执行 `python tools/codec_ref/difftest.py --all`；
  - 再构建 APK。
- `android/core/protocol` 测试：
  - 新增 `VectorTest` 与最小 JSON 解析器；
  - 直接读取 `protocol/vectors` 的 frames(26)、crypto(21)、frag(9)、session(22)、replay(5)，共 **83** 个用例；
  - 覆盖加密帧、错误 AAD、坏 CRC/长度、CAPS、TELEM、MODEL_STATE、发现/公告、反馈/视频头等。
- 新增 `MockIntegrationTest`：JVM 内启动 C++ `mock_robot`，用 Kotlin 客户端真实走 UDP 完成
  HELLO/AUTH/claim、CAPS、TELEM、MODEL_STATE 与 PING 保活（fail-closed 路径的端到端验证）。

### 2.2 协议 fail-closed

- `FrameCodec.pack`：请求加密但无会话密钥时抛错，禁止明文降级。
- `UrcClient` 接收路径：
  - 认证后只接受 `F_ENCRYPTED` 帧；
  - `session_id` 必须精确匹配；
  - replay 合法后才刷新会话活性时间；
  - 明文/错误 session/重放包不再计为有效帧。

### 2.3 CTS 实机运动门禁

- `UrcClient.connect(arm=True)` 新增 `arm` 参数；只读用例改为 `connect(arm=False)`。
- 给会 arm/发送 CTRL/ESTOP 的用例加 `motion` marker。
- `conftest.py`：
  - 外部 target 未传 `--allow-motion` 时，`motion` 用例被 skip，并打印警告；
  - mock / `ref-server` 仍跑完整 P0（CI 不受影响）；
  - 报告会保留 skipped，`check_cts_report.py` 因此失败——这是有意的 fail-closed。
- CTS-S-05 增加“加密但错误 session”的负例；新增 `test_session_params_not_seeded`
  验证 `--seed` 不影响 session/robot_nonce。

### 2.4 C++ 服务端

- 解密后校验 `frame.session_id == session_id_`，不匹配计入 `gate_drop`。
- secret、session_id、robot_nonce 改用 OpenSSL `RAND_bytes`；`--seed` 只保留给故障注入。
- 自动生成的 secret 文件 chmod `0600`。
- CTRL TTL 覆盖正常路径：每个数据报记录**读入**时间，`on_ctrl` 统一检查 `ctrl_ttl_ms`
  （不再只在 `--hold-next-ms` 注入时生效）。内核 socket 排队时间仍未覆盖，需 SO_TIMESTAMP，属后续项。

### 2.5 适配器健康故障

- C++ `SimAdapter` 支持 `--adapter-unhealthy` 测试钩子（`Health.ok=false`）；
- 服务端检测到健康失败：清 arm、锁存 E-stop、`kDamping`、TELEM `fault_flags` bit4，
  已 claim 时发 EVENT `0x0007`；健康故障期间 `arm` 返回 `0x0302`；
- `adapter_unhealthy` 计入 stats，CTS 用 `--adapter-unhealthy` 验证 fault/fsm/arm 被拒/状态不运动。

### 2.6 claim 冲突错误还原

- `UrcClient` 记录认证后的 ERROR；CAPS 超时时优先抛出真实错误码，避免把 `0x0103` 误报成“CAPS 超时”；
- App `RobotLink` 将 `0x0101/0x0102/0x0103` 映射为可读中文提示；
- JVM 集成测试增加第二控制端断言：必须收到 `0x0103`。

### 2.7 根位姿应用

- `MODEL_STATE.root_pos/root_quat` 进入 `UrdfPose.rootMatrix`，根 link 世界变换 = `T * R`；
- 相机目标与阴影跟随根位姿变换后的模型中心；demo/live 切换时 root 正确复位；
- mock 新增 `--adapter-root-x/z/yaw` 测试钩子；CTS 新增 `test_model_state_root_pose`
  断言 wire 上的 root_pos/root_quat；
- 模拟器 yaw=0 与 yaw=1.0 对比可见模型旋转且相机保持构图。

### 2.8 健康故障运行中切换

- mock 新增 `--adapter-unhealthy-after-ms`：适配器运行 N ms 后 `Health.ok=false`；
- CTS 新增 `test_adapter_health_fault_while_armed`：已 arm 并运动后触发故障，
  断言 EVENT `0x0007`、TELEM fsm=2、fault bit4、速度清零、`arm` 返回 `0x0302`、stats 计数；
- 这补上了此前只验证“启动即故障”的缺口。

### 2.9 viewer 只读角色

- 协议：HELLO `role=1` → AUTH_OK(role=1) → `SESSION_CTRL(request_viewer)` → CAPS；
  之后接收 TELEM/MODEL/VIDEO，**不 claim**，CTRL/ESTOP 一律 `gate_drop`；
- C++ mock、Python ref、Kotlin `UrcClient` / App 全部实现；
- CTS 新增 `test_viewer_read_only_coexists_with_controller` 与 `test_two_viewers_coexist`：
  controller 保持 claimed/armed 并继续运动，两个 viewer 同时收流，viewer 的 CTRL 不影响 controller；
- App 实连 mock：stats `session.claimed=false`、`viewer.ready=true`，30 Hz 收流。

### 2.10 CAPS 丢包重试

- C++ mock / Python ref：同一 controller 会话重复 claim、viewer 重复 request_viewer 时幂等重发 CAPS；
- Kotlin `UrcClient` / Python CTS client：CAPS 2 s 超时后重发一次 claim/viewer，再等 2 s；
- mock 新增 `--drop-caps N` 确定性丢包钩子，stats `caps_dropped`；
- CTS/Kotlin JVM 均覆盖“首个 CAPS 丢失后仍能连接”。

### 2.11 seq 回绕强制 rekey

- ADR 0015：`REKEY_THRESHOLD=0xF0000000`，到达阈值发 EVENT 0x0004 并重置会话；
- C++/Python：发送侧硬上限 `0xFFFFFFFF`，会话重置时 `tx_seq=0`；
- Kotlin：`SeqPolicy.ensureSendable` 在发送侧拒绝阈值及以上 seq；
- mock/ref 新增 `--seq-limit N`，CTS `test_seq_threshold_forces_rekey` 验证旧会话结束、新 HELLO 可用；
- stats 新增 `seq_rekey`。

### 2.12 HELLO/AUTH 丢包重传

- C++ mock / Python ref：同一来源、同一 `app_nonce` 的 pending HELLO 幂等重发 HELLO_ACK；
  已认证同会话的重复 AUTH 重新校验 proof 后重发 AUTH_OK；
- Kotlin `UrcClient` / Python CTS client：HELLO、AUTH 各 3 次、每次 2 s 重试；
- mock/ref 新增 `--drop-hello-ack/--drop-auth-ok` 确定性丢包钩子；
- CTS `test_handshake_retries_lost_acks` 与 Kotlin JVM 集成测试同时覆盖。

### 2.13 模型包 hash 与 CAPS 绑定

- 定义 `urdf+stl/v1` bundle hash（ADR 0016）：URDF + 引用 mesh 的排序 hash；
- `tools/model_bundle.py --write-manifest --update-capability` 生成 `bundle.json` 并同步 capability；
- App 加载后计算本地 hash，与 CAPS `model.bundle_hash`/`format` 比较；缺失/格式不符/不一致 → INVALID；
- CI 增加 `python tools/model_bundle.py --check`；
- `ModelBundleTest` + `ModelBundleRealTest`（真实 28 文件）验证算法与资产一致。

### 2.14 模型包 HTTP 下载与缓存

- `model_bundle.py --zip` 生成 8.2 MB zip；`tools/model_http_server.py` 提供测试服务；
- App 用 `web_port + model.url` 下载，校验 `bundle_hash` 后缓存到 `cacheDir/models/<sha256>/`；
- release 下本地已匹配时跳过下载；debug 强制走 HTTP 链路；
- 仅 debug manifest 允许 cleartext；
- 模拟器实测：HTTP GET 8,194,671 B、缓存目录 28 文件、从 `cache/06b8…/M20_Piper.urdf` 加载并 LIVE 30 Hz。

### 2.15 viewer EVENT 广播

- C++/Python 的 `send_event` 同时广播给所有 ready viewer；
- App `RobotLink` 已收集 EVENT，查看器卡片显示最新 `EVENT 0xXXXX`；
- CTS viewer 用例在 controller 触发 ESTOP 后断言 viewer 收到同一 `0x0001`；
- stats 增加 `viewer_broadcasts`。

### 2.16 viewer FEEDBACK 与 release 清单

- viewer 的 FEEDBACK 不再被丢弃，计入 `viewer_feedback`；CTS 断言计数增加；
- `:app:assembleRelease` 成功；debug APK 的 `usesCleartextTraffic=true`，release APK 无该属性
  （默认禁止 cleartext），HTTP 模型下载仅用于 debug 联调。

### 2.17 模型 zip 下载/解压加固

- `ModelZip`：zip-slip、条目数（≤512）、解压总量（≤256 MB）限制；
- `ModelCache`：下载上限 64 MB（Content-Length + 流式计数）；
- `ModelZipTest` 覆盖正常解压、`../` 越界、条目过多、解压炸弹；
- 解压逻辑从 `ModelCache` 抽成纯 JVM 类，避免只靠模拟器验证；
- `ModelCache.ensure` 串行化，两个并发 effect 只触发一次下载（实测 GET=1）。

### 2.18 质量门禁（ASAN/lint/Werror）

- ASAN+UBSAN 构建通过；`ctest` 5/5；全量 CTS 31 passed，`detect_leaks=1` 无泄漏/UB；
- C++ `-DURC_WERROR=ON` 全目标构建通过；
- Android `:app:lintDebug` 通过（仅既有 DefaultLocale/横屏/图标警告，新代码无新增）；
- CI android-build 增加 `:app:lintDebug` 与 `-DURC_WERROR=ON`。

### 2.19 Agent 内置模型 HTTP 服务

- C++ mock / Python ref 新增 `--model-zip`，在 `web_port` 提供
  `/api/v1/model/m20_piper.zip`（只读、固定路由、Content-Length）；
- App 只连 mock 即可完成模型下载/校验/缓存，不再依赖独立 Python 服务；
- 新增 `tools/test_model_http.py` 冒烟测试（200/长度/404），CI android-build 已接入；
- 实测 C++/Python 均返回 8,194,671 B；模拟器从 mock 下载后
  `cache/06b8…/M20_Piper.urdf` 加载并 LIVE 29 Hz。

### 2.20 模型下载器 JVM 测试

- 下载/校验/缓存逻辑从 Android `ModelCache` 抽成纯 JVM `ModelInstaller`；
- `ModelInstallerTest` 用本地 `ServerSocket` HTTP 服务验证：
  - 下载 → 校验 → 缓存；
  - 服务关闭后缓存命中（不再访问网络）；
  - 错误 hash 拒绝且不落缓存；
- bundle.json 解析改用纯 Kotlin `MiniJson`，避免 Android `org.json` 在 JVM 单测中是 stub。

### 2.21 模型缓存生命周期

- `ModelInstaller` 最多保留 **2** 个完整 bundle，按 mtime 淘汰旧版本；
- 自动清理崩溃遗留的 `tmp-*` staging 目录；
- `evictsOldBundlesAndTmpDirs` 覆盖淘汰与清理。

### 2.22 Android lint 清零

- 3 处 `String.format` 改用 `Locale.US`；
- 增加应用图标（矢量 `ic_urc`）；
- `UrdfGlView` 补 `performClick()` 并在点击时调用，修复无障碍告警；
- 横屏为产品约束，使用 `tools:ignore="DiscouragedApi"` 显式抑制；
- `:app:lintDebug` **0 warnings**。

### 2.23 模型 HTTPS 下载

- C++ mock / Python ref 支持 `--tls-cert/--tls-key`，模型服务可切 HTTPS；
- App debug 通过 `network_security_config` 仅对 `10.0.2.2` 信任
  `tools/model_tls` 测试证书，同时保留该域 HTTP 便于联调；release 不含该配置；
- mock 用绝对 `https://10.0.2.2:47880/...` capability，App 实测下载 8,194,671 B、
  缓存到 `cache/06b8…` 并 LIVE 30 Hz；
- `tools/test_model_http.py` 支持 `--tls-cert/--tls-key`，CI 增加 HTTPS 冒烟。

### 2.24 模型下载 Bearer token

- capability 增加可选 `model.token`；空值兼容旧 Agent；
- App 下载带 `Authorization: Bearer`；
- C++/Python ref 的模型 HTTP(S) 校验 token，缺失/错误返回 401；
- 实测：无 token 401、有 token 200（C++/Python/App）；
- ADR 0017 记录静态 token 的边界：无过期/无单次票据。

### 2.25 无内置资产构建

- 模型资产移至 `src/bundled/assets`，`-PexcludeM20Assets=true` 条件排除；
- debug 默认 31 个资产；release 默认 0；`-PincludeM20Assets=true` 可显式打回 release；
- debug 无资产包实测：local load 失败 → HTTP 下载 → hash 校验 → cache 加载 → LIVE 28 Hz；
- 修复缓存成功后初始 assets 错误浮层未清除的问题；release 相对 URL 默认走 HTTPS；
- 生产使用需 HTTPS/受信任证书。

### 2.26 短时模型 token

- C++/Python ref 新增 `--model-token-auto`：启动生成 16 B 随机 token 并注入 CAPS；
- `--model-token-ttl` 到期后模型服务返回 401；
- C++ mock / Python ref / App 三端实测：TTL 内 200，过期 401；
- CTS 新增 `CTS-M-02`，读取 CAPS token 后验证 TTL，并断言 HELLO_ACK caps_hash 与 canonical CAPS 一致；
- token 比较使用常数时间（C++ `CRYPTO_memcmp`、Python `hmac.compare_digest`）；
- 限制：token 仍非单次票据，重启才轮换；CAPS hash 会因注入而变化。

### 2.27 禁止模型下载重定向

- `ModelInstaller` 关闭 `instanceFollowRedirects`；
- 302/301 一律视为下载失败，避免 Bearer token 被转发到重定向目标；
- 单测 `rejectsRedirectToAvoidTokenForwarding` 覆盖。

### 2.28 模型 HTTP 健壮性

- 冒烟测试增加 POST 405、畸形请求后仍可服务、4 路并发下载；
- C++ TLS 服务端按 `Content-Length` drain 请求体，修复 HTTPS POST 时客户端收到 RST；
- HTTP/HTTPS + token 均通过上述测试。

### 2.29 多 viewer soak

- 新增 `tools/soak_viewers.py`：1 controller + 4 viewer，持续 CTRL/PING/FEEDBACK；
- ASAN/UBSAN 30 s：通过，无泄漏/UB；
- Python ref 15 s：通过；
- 覆盖多会话、viewer 超时/PING、事件广播与控制流并存。

### 2.30 token 下载次数限制

- `--model-token-uses N`：token 可下载次数，-1 不限；
- `N=1` 即单次票据语义；首次 200、第二次 401；
- C++/Python ref 均支持；`CTS-M-03` 覆盖串行，`CTS-M-04` 覆盖并发下只成功一次；
- `CTS-M-05` 覆盖 controller/viewer 各自独立 token，且 HELLO 前匿名请求 401；
- `CTS-M-06` 覆盖 controller + 4 viewer 的 5 个 token 两两不同且均可下载；
- auto token 随会话结束注销，见 ADR-0018；
- 无资产 APK 端到端：`--model-token-auto` 下 viewer 使用自己的 CAPS token 下载并缓存模型（`artifacts/viewer-session-token-download.png`）。

### 2.31 下载瞬时失败重试

- 模型 zip 下载遇到 5xx/IO 错误时重试一次（150 ms 间隔）；
- 每次重试前删除半成品，避免坏 zip；
- `retriesTransientServerError` 覆盖“首次 500、第二次 200”。

### 2.32 模型下载进度

- `ModelInstaller`/`ModelCache` 增加 `onProgress(read,total)`；
- 查看器下载期间显示“正在下载模型包… X%”，并暂时隐藏初始 assets 错误浮层；
- `ModelInstallerTest` 断言进度回调非空且最终字节数正确。

### 2.33 下载取消

- `ModelInstaller` 在流式循环检查 `shouldCancel`，抛 `CancellationException`；
- 查看器把 `!isActive` 传入，退出/切页时停止下载；
- `finally` 清理 staging/tmp，不留下半成品；
- `cancellationStopsDownloadAndLeavesNoCache` 覆盖。

### 2.34 App 状态可信性（部分）

- 断流/连接错误不再 `clearLivePose()` 回退演示：连接中/错误时冻结演示并保持最后姿态；
- `MODEL_STATE` 超过 500 ms 显示 **STALE** 并冻结；哈希/模型不匹配显示 **INVALID**；
- CAPS 的 `base_link` 必须与本地 URDF 根 link 一致；`joint_order` 必须完整映射，
  缺关节直接拒绝运动；
- 越界值不再 clamp：保留原值并告警；STALE/INVALID 时压暗模型；
- 新增纯 Kotlin `ModelStateMapper` 与 10 个单测（缺失关节/重复/哈希/NaN/四元数/越界）。

## 3. 验证

```bash
# 1) Kotlin：83 向量
cd android && ./gradlew :core:protocol:test        # 13 tests, 0 failed

# 2) C++：单测 + 向量
ctest --test-dir agent/build --output-on-failure   # 5/5 passed
# urc_vectors: checks=167 failures=0

# 3) App 映射单测
cd android && ./gradlew :app:testDebugUnitTest   # 25 tests, 0 failed

# 4) 三端差分
python tools/codec_ref/difftest.py --all           # exit 0

# 5) CTS（Python ref / C++ mock；mock 额外跑 M20 capability）
python -m pytest conformance -m dynamic -q         # 31 passed
URC_CTS_SERVER_BIN=agent/build/mock_robot \
URC_CTS_TARGET_KIND=mock URC_CTS_REQUIRE_EXTERNAL=1 \
python -m pytest conformance -m dynamic -q         # 31 passed（含 viewer/health/root pose/caps/seq/handshake），P0 11/11

# M20 capability + joint_ranges 交叉验证
URC_CTS_SERVER_BIN=agent/build/mock_robot URC_CTS_TARGET_KIND=mock \
URC_CTS_CAPABILITY=protocol/examples/capability.m20_piper.json \
python -m pytest conformance -m dynamic -q         # 31 passed，P0 14/14

# 6) 模拟器回归（android-35 x86_64 / SwiftShader）
# LIVE：MODEL #281 · 24 关节 · 20 Hz、无越界告警；
# 断开 mock 6 s 后：链路错误、姿态冻结、模型压暗、未回退演示
# 根位姿：yaw=0 vs yaw=1.0 可见旋转
# 截图：artifacts/viewer-live-final.png / artifacts/viewer-stale-final.png
#       artifacts/viewer-root-yaw0.png / artifacts/viewer-root-yaw1.png
# viewer：session.claimed=false、viewer.ready=true（artifacts/viewer-viewer-role.png）
# bundle：hash 匹配 LIVE / 错 hash INVALID
#       artifacts/viewer-bundle-match.png / artifacts/viewer-bundle-mismatch.png
# HTTP 缓存：artifacts/viewer-http-cache.png / viewer-http-cache-hit2.png
# zip 加固后：artifacts/viewer-http-zip-hardening2.png（单次 GET）
# Agent 内置 HTTP：artifacts/viewer-agent-model-http.png
# HTTPS：artifacts/viewer-https-model.png
# HTTPS+token：artifacts/viewer-https-token.png
# 无内置资产：artifacts/viewer-no-assets-final2.png
# 动态 token：artifacts/viewer-dynamic-token.png

# 7) 外部 target 门禁
URC_CTS_TARGET=127.0.0.1:9 URC_CTS_SECRET_FILE=/tmp/cts.secret \
python -m pytest conformance/test_protocol.py::test_ttl_expired_frame_dropped -q
# 输出：跳过 1 个 motion 用例；报告非完整 P0
```

## 4. 仍未完成（下一批）

- 0x0103 冲突会在首个 2 s 超时后还原，不再固定等 4 s。
- seq u32 回绕导致 GCM nonce 复用的协议级决策（需 ADR）。
- viewer 参考实现上限 4（`--max-viewers`）；viewer 不接收 EVENT/FEEDBACK。
- release 默认不含 M20 assets；生产 Agent 的 HTTPS 部署需使用系统信任证书（测试 server 已有）；
- GLB/二进制模型格式未做。

## 5. 结论

三端现在有同一条可执行的验证链路；外部实机默认不会因 CTS 而运动。
当前可安全宣称：**协议编码/加密/会话门禁已闭环**；
不能宣称：**App 状态展示可信性、实机接入、M1 完成**。
