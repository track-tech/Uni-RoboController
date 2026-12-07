# Changelog

## Unreleased — 2026-12-02（M20 viewer 基线）

首个可运行的 M20_Piper viewer + 协议内核 + 模型分发基线。**v0.1.0-m20 RC 冻结；已推送 main，GitHub Actions 全绿。**

### Added

- 任意机器人：按 CAPS hash 缓存/下载任意 `urdf+stl/v1` 模型；手柄全部标准按键映射到 URC buttons[2]，Agent 64 位透传。详见 [记录](docs/reports/2026-12-08-arbitrary-robot.md)。

- UI v2：连接/驾驶/模型/3D 查看四页统一明暗双主题；真实 controller 链路、触控/手柄、ARM/急停；连接页支持 LAN 发现与 `URCPAIR:` 配对码（keystore 加密记忆、自动重连）；详见 [UI v2 记录](docs/reports/2026-12-03-ui-v2.md)。

- `:core:protocol` Kotlin 协议内核与 UrcClient：HELLO/AUTH/CAPS、TELEM/MODEL/VIDEO、viewer 角色、多 viewer、PING、fail-closed。
- M20_Piper URDF+STL viewer：27 links / 26 joints / 24 DOF / 422,384 面；MODEL_STATE 实时同步、根位姿、STALE/INVALID。
- 模型包 `urdf+stl/v1`：`bundle.json`、bundle hash、capability 绑定。
- 模型分发：HTTP(S) 下载、Bearer token（静态/自动、按会话隔离、TTL、次数）、zip 安全限制、缓存/淘汰/进度/取消/重试。
- Agent/mock：session 精确校验、CSPRNG、health、CTRL TTL、seq rekey、内置模型 HTTP(S)。
- CTS：viewer/多 viewer、弱网重试、health、root pose、token TTL/单次、模型 HTTP 健壮性。
- `tools/soak_viewers.py`：1 controller + 4 viewer soak。
- 资产构建开关：debug 默认内置、release 默认不含；`-PexcludeM20Assets` / `-PincludeM20Assets` 显式覆盖。

### Changed

- M20 资产移至 `android/app/src/bundled/assets`，`.gitattributes` 固定 `-text` 保护 bundle hash。
- release 相对模型 URL 默认 HTTPS；debug 允许 `10.0.2.2` HTTP 并只信任测试证书。
- Capability 新增可选 `model.token`。

### Security

- zip-slip/条目/解压总量限制；下载 ≤64 MB。
- token 常数时间比较、无重定向、TTL/次数限制；auto token 按 controller/viewer 会话隔离并随会话注销。
- 模型服务 HTTPS（测试证书仅 debug）；release 无 cleartext/测试证书。
- 详见 [安全审计](docs/reports/2026-12-01-security-audit.md)。

### Fixed

- CRLF 归一化导致 bundle hash 不一致。
- 缓存/初始 assets 加载竞态。
- TLS POST 未 drain body 导致 RST。
- 无资产安装时错误浮层覆盖已加载缓存；缓存成功后初始 assets 失败不再回写错误。
- session timeout 用例在并行负载下的抖动。

### Verification

- C++ ctest 5/5；CTS mock 31 / ref 28+3；ASAN/UBSAN 31；120 s ASAN viewer soak；Werror。
- Kotlin 16 / App 25 tests；lint 0；debug/release 构建成功。
- release 默认不内置模型资产（约 6.6 MB），debug 仍内置；CI 覆盖有/无资产两种 release。
- 干净 checkout：bundle hash、static 8、C++ ctest、fresh clone Gradle 构建通过；
- 本地 test keystore 签名的 release APK 安装并运行 M20 viewer。
- `tools/release_check.sh` 一键复现构建/CTS/模型分发检查。
- `tools/build_release.sh` 生成 APK/model zip/capability/SHA256 的本地 release 目录。
- `tools/sign_release.sh` 用环境变量 keystore 签名并校验 release APK；apksigner 优先取 `ANDROID_HOME`。
- Python ref 的 token 次数改为原子扣减，新增并发单次 token CTS；模型 HTTP 用例仅对 mock/ref-server 运行。
- reference-agent 跳过 mock-only 故障注入；会话超时 P0 用例改为等待服务端统计。
- 已知限制：静态 `--model-token` 仍为共享 token；GLB 现有导出是静态烘焙。

远端 CI：run 47255132530 全部 job 通过。

完整阶段记录：[2026-12-01-stage-log.md](docs/reports/2026-12-01-stage-log.md)。
