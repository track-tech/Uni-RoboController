# Uni-RoboController Android MVP

横屏 Compose 三页 MVP：**连接 / 驾驶 / 模型**，默认假数据；新增 **M20_Piper 真实模型加载**
与 **mock Agent 只读联调**（MODEL_STATE / TELEM）。地图页为 v1.1 占位。

## 当前内容

- **连接页** `ConnectScreen`
  - 机器人主视觉（复用 URDF Canvas 机器人）、已配对/固件状态
  - “连接并解锁”按钮，点击进入驾驶页
  - 附近设备卡片（Mock Quad / B1 机械臂）、最近连接
  - 扫码配对、手动 IP 为占位按钮，不发起网络请求
- **驾驶页** `DriveScreen`
  - 顶部：返回连接页 / 机器人名+连接状态 / URDF 同步 / 驾驶·模型·地图 / 链路 / 电量 / ARMED / REC
  - 左侧：URDF 风格机器人 Canvas（关节随假数据与物理摇杆动画）
  - 右侧：相机占位、实时关节、手柄状态
  - 底部：物理手柄键位提示（L/R/RT/LT/A/B/X/Y）
  - 顶部“模型”Tab 进入模型页；返回按钮回到连接页
- **模型页** `ModelScreen`
  - 大 URDF 视窗（复用 `UrdfPanel`），关节/限位/状态年龄浮层
  - JOINTS / STATE AGE / ORDER 概览
  - 关节状态与限位（含 `FR_calf` 接近限位提示）
  - 遥测卡片：FSM、链路、电量、策略；URDF bundle 缓存状态
  - 返回按钮或“驾驶”Tab 回到驾驶页
- **导航**：`UrcApp` 用 `rememberSaveable` 保存页面状态，不引入 Navigation 库；
  系统返回键在模型页→驾驶页、驾驶页→连接页生效。
- 横屏沉浸式、中文 UI、浅色主题；`minSdk 26`、`targetSdk 35`。
- 物理手柄输入：`GamepadState` 读取左右摇杆与按键；未连接时显示“演示数据”。
- **3D 模型查看器**：运行时从 assets 加载真实 `M20_Piper.urdf` + 27 个 STL 并渲染。

## M20_Piper 3D 模型查看（新增）

为验证“App 内能否真正加载 URDF”，新增全屏查看器：

- 源码资产在 `android/app/src/bundled/assets/m20_piper/`，打包后为 `assets/m20_piper/`；
  运行时读取 `M20_Piper.urdf` 与 27 个二进制 STL（21.1 MB），
  解析 link / joint / origin / axis / limit / mesh 引用；
- 自写 GLES2 渲染：每帧 24 个关节正运动学、27 个网格 draw call、4x MSAA（不支持时自动回退）、
  主光 + 补光 + 半球光、地面接触阴影；
- 页面叠加：27 links / 26 joints / 24 DOF / 422,384 三角面 / 解析耗时 / 全角字符告警；
- 单指拖动旋转、双指缩放；关节带轻微呼吸动画（演示姿态，非 MODEL_STATE）；
- 入口：模型页顶部「打开 3D 模型 ›」；调试直达：
  `adb shell am start -n com.urc.controller/.MainActivity --es screen viewer`。

实测（android-35 x86_64 模拟器，SwiftShader 软渲染）：

- 冷启动解析约 2.1–2.4 s，二次进入约 0.8 s；`TOTAL PSS` 约 175 MB；
- 软件渲染约 13 FPS；真机 GPU 预计可达 60 FPS；
- 模型来源、许可与已知上游问题见 `src/bundled/assets/m20_piper/SOURCE.md`（BSD-3-Clause）。

## 只读联调（mock Agent）

`core:protocol`（纯 JVM，无 Android 依赖）实现协议内核：

- 32 B 帧头 / CRC-32C / AES-256-GCM（AAD 为 crc 置 0 的帧头）；
- HKDF-SHA256 方向子密钥、AUTH 证明、重放窗口；
- HELLO / AUTH / claim / CAPS 分片重组；
- TELEM 最小 protobuf 解码、MODEL_STATE 解码；
- 1 s PING 保活（否则 mock 5 s 会话超时）。

App 侧 `RobotLink` 维护连接与状态，查看器：

- 用 CAPS 的 `joint_order` 建立 关节名 → URDF joint 映射；
- 校验 `joint_order_hash`（CAPS 与 MODEL_STATE 双重校验）；
- 用 `MODEL_STATE.joint_pos` 驱动 24 个关节，30 Hz 数据插值到渲染帧；
- 越界关节保留原值并显示告警（不静默 clamp）；mock 已按 `limits.joint_ranges` 收敛；
- MODEL_STATE 的 `root_pos/root_quat` 应用到 URDF 根 link，相机与阴影跟随；
- 断流/错误冻结最后姿态、压暗模型并显示 STALE/INVALID，不回退演示动画；
- 只发 HELLO/AUTH/claim/PING，**不发 CTRL、不 arm**；显示 `TELEM DISARMED` 与 `remote —`。

调试入口（模拟器访问宿主机用 `10.0.2.2`）：

```bash
adb shell am start -n com.urc.controller/.MainActivity \
  --es screen viewer --es host 10.0.2.2 --ei port 47800 --es secret "URCPAIR:<base64>"
```

联调结果见 [docs/reports/m20-live-link.md](../docs/reports/m20-live-link.md)。

也可在查看器右上角「连接 mock」手动输入 IP / 端口 / secret。secret 只存在内存，
不写日志；这是联调用法，正式配对应走 QR/PIN + Keystore。

## 模型包 hash

M20 资产是 `urdf+stl/v1` bundle，hash 定义见 ADR 0016。修改 URDF/mesh 后：

```bash
python tools/model_bundle.py --write-manifest --update-capability
python tools/model_bundle.py --check
python tools/model_bundle.py --zip dist/m20_piper.zip
python tools/test_model_http.py              # 内置模型 HTTP(S) 冒烟测试
python tools/soak_viewers.py --duration 30   # 1 controller + 4 viewer soak
python tools/test_model_http.py --tls-cert tools/model_tls/server.crt \
  --tls-key tools/model_tls/server.key --token test-token   # HTTPS + token
python tools/model_http_server.py --port 47880   # 可选：独立测试服务
# 或直接让 mock/ref 内置服务：
# agent/build/mock_robot ... --model-zip dist/m20_piper.zip
```

App 使用 HELLO_ACK 的 `web_port` + capability `model.url` 下载 zip（≤64 MB），
校验 `bundle_hash` 后缓存到 `cacheDir/models/<sha256>/`；解压限制 512 条目 / 256 MB；release 下本地 assets 已匹配时跳过下载，
debug 始终走一次 HTTP 链路便于联调。仅 debug manifest 允许 cleartext；
debug 的 network security config 只对 `10.0.2.2` 信任 `tools/model_tls` 测试证书，
release 不含该配置，生产必须换系统信任证书。

模型服务可用 `--model-token TOKEN` 要求 `Authorization: Bearer`；capability `model.token`
为空表示不鉴权。`--model-token-auto --model-token-ttl 300 --model-token-uses 1` 可在启动时生成随机 token
并注入 CAPS，过期或次数用尽后 401。token 通过 CAPS 加密通道下发，不应写入日志。

构建无内置模型的包（必须有可用模型服务）：

```bash
./gradlew :app:assembleRelease -PexcludeM20Assets=true
```

默认构建仍打包 `assets/m20_piper`；该开关通过 source set 排除 `src/bundled/assets`，
用于验证/发布纯下载模式。

App 会把本地 `bundle.json`/文件算出的 hash 与 CAPS `model.bundle_hash` 比较，不一致显示 INVALID。

> 联调 M20 viewer 时 mock 必须使用 `protocol/examples/capability.m20_piper.json`；
> 默认 `mock_quadruped` 的 hash/格式与本地 M20 不匹配，会按设计显示 INVALID。

## 构建与测试

跨端向量（需要先构建 C++ 的 `urc_vectors`）：

```bash
python tools/codec_ref/difftest.py --all
```


```bash
cd android
./gradlew :core:protocol:test   # 消费 protocol/vectors 全部 83 个用例
./gradlew :app:testDebugUnitTest # MODEL_STATE/模型包映射/校验单测
./gradlew :app:lintDebug         # Android lint
./gradlew :app:assembleDebug
```

APK：`app/build/outputs/apk/debug/app-debug.apk`（含模型资产约 18 MB）

要求：JDK 17、Android SDK 35。CI 的 `android-build` job 会构建 debug APK。

本次改动已在服务器上验证 `./gradlew :app:assembleDebug` **BUILD SUCCESSFUL**；
服务器无 adb/模拟器，未做真机安装与截图。安装：`adb install -r app/build/outputs/apk/debug/app-debug.apk`（需开启 USB 调试）。

## 当前限制

- 三页均为**假数据**：连接页点击连接直接进入驾驶页，没有发现/配对/鉴权。
- 地图 Tab 未实现，仅置灰占位。
- 没有网络协议/视频解码，所有数据为 `data/FakeRobot.kt` 假数据。
- URDF 是 Canvas 2D 示意图，不是 Filament 真 3D；视频为本地占位图。
- 物理手柄只影响假数据动画，尚未映射到 CTRL 帧。
- 只读联调依赖手动 IP + hex secret；**没有 mDNS/UDP 广播发现**，也没有重连窗口管理。
- App 使用 viewer 角色（HELLO role=1 + `request_viewer`），**不占 controller 席位**；
  退出 App 后依赖 5 s viewer 会话超时释放。
- 会话保持依赖 1 s PING；App 切后台/进程被杀后需重新连接。
- mock 的 SimAdapter 读取 capability 的 `limits.joint_ranges` 并 clamp 到范围内；
  未声明范围的 capability 仍使用 ±0.2 正弦。查看器对越界值保留原值并告警。
- 模型资产直接放在 `assets/`（21.1 MB），正式方案应改为 HTTP 模型包 + SHA-256 校验 + 缓存。
- 平面着色、未减面/LOD；422k 三角面在低端机上需要降级。仅模拟器验证，未做真机测试。

## 目录

```
app/src/main/java/com/urc/controller/
├── MainActivity.kt          # 横屏/沉浸式/手柄事件
├── input/GamepadState.kt    # 物理手柄状态
├── data/FakeRobot.kt        # 假设备/最近连接/遥测/关节限位
├── robot/RobotLink.kt       # 连接状态、CAPS 解析、secret 校验
├── model/UrdfModel.kt       # URDF 解析（link/joint/visual/limit，严格数字）
├── model/UrdfScene.kt       # 场景装配、正运动学、包围盒、配色
├── model/StlMesh.kt         # 二进制 STL 读取
├── render/UrdfRenderer.kt   # GLES2 渲染器 + 轨道相机 + MSAA
└── ui/
    ├── UrcApp.kt            # 连接 → 驾驶 ⇄ 模型 轻量导航
    ├── ConnectScreen.kt     # 连接页
    ├── DriveScreen.kt       # 驾驶页
    ├── ModelScreen.kt       # 模型页
    ├── ModelViewerScreen.kt # M20_Piper 3D 查看器（真实 URDF + 只读联调）
    ├── UrdfPanel.kt         # URDF Canvas 机器人（三页复用）
    ├── Components.kt        # Pill/Tab/返回按钮/假数据时钟
    ├── Color.kt
    └── Theme.kt
```

## 协议模块

```
core/protocol/src/main/kotlin/com/urc/protocol/
├── Crc32c.kt      # CRC-32/ISCSI
├── Frame.kt       # 32 B 帧头 / 加密帧 / CRC
├── Crypto.kt      # HKDF / HMAC / AES-GCM / 重放窗口
├── Messages.kt    # HELLO/AUTH/CAPS/TELEM/MODEL_STATE 载荷
└── UrcClient.kt   # 握手、claim、接收线程、PING 保活
```

## 说明

- 这是 **MVP 骨架**，优先可运行、可看效果，不是最终架构。
- 下一步接 mock/参考 Agent 后，用 `core:protocol` 的发现/连接、`TELEM`、`MODEL_STATE`
  替换 `FakeRobot`，视频换 `SurfaceView`。
- 3D 查看器已接 `MODEL_STATE`；下一步把模型包改为 HTTP 下载 + SHA-256 校验，并支持断线重连。
- 视觉依据：`docs/design/app-mockup-v2.png`、`app-mockup-v3-landscape.png` 与 `ui-spec-landscape.md`。
