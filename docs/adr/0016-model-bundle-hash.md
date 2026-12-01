# 0016 URDF+STL 模型包 hash

## 状态

Accepted（v1）

## 背景

capability 的 `model.bundle_hash` 此前是占位值，格式写的是 `glb+json/v1`；
App 实际从 APK assets 加载 URDF+STL，没有把本地模型与 CAPS 绑定。
结果是：CAPS 可以指向任意模型，App 仍渲染本地 M20，属于“数据源不可信”。

## 决定

- v1 定义 `urdf+stl/v1`：bundle 根目录包含一个 URDF、其引用的全部 mesh，以及 `bundle.json`；
- `bundle_hash = sha256( b"urdf+stl/v1\n" + sorted("<sha256(file)> <relative_path>\n") )`；
  只覆盖运行时文件（URDF + mesh），不覆盖 `bundle.json`/LICENSE/SOURCE；
- 路径相对 bundle 根、统一 `/`、排序；App 与工具必须字节级一致；
- capability `model.format = "urdf+stl/v1"`，`model.bundle_hash = "sha256:<hex>"`；
- App 在 CAPS 到达后比较本地 hash 与 CAPS；不一致/缺失/格式不支持 → INVALID，不渲染运动；
- `tools/model_bundle.py --check` 在 CI 校验 capability / `bundle.json` / 文件内容一致。

## 理由

- 复用现有 URDF+STL 资产，不需要先转 GLB；
- 不需要把 21 MB 资产塞进 capability，hash 即可绑定；
- 未来 HTTP 下载可直接复用同一 hash；zip/GLB 可新增 format，不破坏 v1；
- 工具和 App 使用同一算法，CI 可发现“改了模型忘更新 hash”。

## 分发与缓存

- capability `model.url` 为相对 URL，App 使用 HELLO_ACK 的 `web_port` 拼接；
- `model_bundle.py --zip` 生成 zip；mock/ref 支持 `--model-zip` 内置 HTTP 服务，
  `tools/model_http_server.py` 作为独立测试服务；
- App 下载后解压到 staging，按 `bundle_hash` 校验，通过后原子移动到
  `cacheDir/models/<sha256>/`；缓存命中仍需重算 hash；
- 资产源码位于 `android/app/src/bundled/assets`；构建支持 `-PexcludeM20Assets=true`
  生成无内置资产的包（默认仍打包）；
- mock/ref 支持 `--tls-cert/--tls-key` 提供 HTTPS；
- 仅 debug manifest 允许 cleartext，并只对 `10.0.2.2` 信任测试证书；release 无该配置；
- 生产应使用系统信任证书 + HTTPS。

## 后果

- 任何 mesh/URDF 变更后必须运行：
  `python tools/model_bundle.py --write-manifest --update-capability`
  并提交 `bundle.json` 与 capability；
- App 加载时多一次 21 MB 流式 SHA-256（~百毫秒）；
- capability 的 `bundle_hash` 不再允许占位值；mock_quadruped 等无资产 capability 不能直接用于 M20 查看器。

## 备选

- 整个 zip 的 SHA-256：可行，但 APK 内仍是解压后的 assets，需要额外 zip；
- GLB+json：渲染更简单，但需要模型转换管线，v1 暂不做；
- 逐文件 hash 写进 capability：字段膨胀，且仍需要一个聚合根。

## 验证

- `ModelBundleTest`：确定性、顺序无关、内容变化；
- `ModelBundleRealTest`：真实 28 个文件与 `bundle.json`/capability 一致；
- `python tools/model_bundle.py --check`；
- 模拟器：CAPS 与本地 hash 匹配时 LIVE；不匹配时 INVALID（可用改 capability 复现）。
