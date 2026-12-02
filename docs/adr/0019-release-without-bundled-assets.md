# ADR-0019：release 默认不内置 M20 资产

- 状态：Accepted
- 日期：2026-12-02
- 关联：ADR-0016（模型包 hash）、ADR-0017/0018（模型下载鉴权）

## 背景

M20 URDF+STL 资产约 21 MB，打进 APK 后 release 体积约 15 MB。
资产只用于 viewer；release 也可以从 Agent 的 HTTPS 模型服务下载并用
`bundle_hash` 校验，但此前默认仍内置，导致每次发布重复携带。

## 决定

- **debug** 默认内置 `src/bundled/assets`，保证离线联调；
- **release** 默认不内置；首次进入 viewer 从 CAPS `model.url` 下载并缓存；
- debug 可用 `-PexcludeM20Assets=true` 去掉资产，验证下载路径；
- release 可用 `-PincludeM20Assets=true` 显式打回内置资产（离线/演示包）；
- `tools/build_release.sh` 默认无资产，`--with-assets` 打回；
- CI 同时验证 debug/release 的有资产/无资产两种路径。

## 理由

- release 体积从约 15 MB 降到约 6.6 MB；
- 模型与代码可独立升级，不必重新发 APK；
- debug 保留内置资产，避免开发时依赖模型服务；
- 下载/缓存/hash 校验/token 已有完整实现与 CTS。

## 后果

- 正面：发布包更小，模型更新不需要重新打包 APK；
- 负面：release 首次使用必须能访问 HTTPS 模型服务；离线场景需 `--with-assets`；
- release 不信任 debug 测试证书，生产必须使用系统信任证书；
- 模型下载失败时 viewer 显示错误浮层，可重试。

## 备选

- 始终内置：包体大、模型升级需重发；
- 始终不内置：开发联调必须起模型服务；
- 拆分 APK/Asset Delivery：当前单机工具链过重。
