# Uni-RoboController Android MVP

横屏 Compose 三页 MVP：**连接 / 驾驶 / 模型**，全部使用假数据，**不连接真实机器人**，
用于先确认交互与视觉。地图页为 v1.1 占位。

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

## 构建

```bash
cd android
./gradlew :app:assembleDebug
```

APK：`app/build/outputs/apk/debug/app-debug.apk`

要求：JDK 17、Android SDK 35。CI 的 `android-build` job 会构建 debug APK。

本次改动已在服务器上验证 `./gradlew :app:assembleDebug` **BUILD SUCCESSFUL**；
服务器无 adb/模拟器，未做真机安装与截图。安装：`adb install -r app/build/outputs/apk/debug/app-debug.apk`（需开启 USB 调试）。

## 当前限制

- 三页均为**假数据**：连接页点击连接直接进入驾驶页，没有发现/配对/鉴权。
- 地图 Tab 未实现，仅置灰占位。
- 没有网络协议/视频解码，所有数据为 `data/FakeRobot.kt` 假数据。
- URDF 是 Canvas 2D 示意图，不是 Filament 真 3D；视频为本地占位图。
- 物理手柄只影响假数据动画，尚未映射到 CTRL 帧。

## 目录

```
app/src/main/java/com/urc/controller/
├── MainActivity.kt          # 横屏/沉浸式/手柄事件
├── input/GamepadState.kt    # 物理手柄状态
├── data/FakeRobot.kt        # 假设备/最近连接/遥测/关节限位
└── ui/
    ├── UrcApp.kt            # 连接 → 驾驶 ⇄ 模型 轻量导航
    ├── ConnectScreen.kt     # 连接页
    ├── DriveScreen.kt       # 驾驶页
    ├── ModelScreen.kt       # 模型页
    ├── UrdfPanel.kt         # URDF Canvas 机器人（三页复用）
    ├── Components.kt        # Pill/Tab/返回按钮/假数据时钟
    ├── Color.kt
    └── Theme.kt
```

## 说明

- 这是 **MVP 骨架**，优先可运行、可看效果，不是最终架构。
- 下一步接 mock/参考 Agent 后，用 `core:protocol` 的发现/连接、`TELEM`、`MODEL_STATE`
  替换 `FakeRobot`，视频换 `SurfaceView`，URDF 再评估 Filament。
- 视觉依据：`docs/design/app-mockup-v2.png`、`app-mockup-v3-landscape.png` 与 `ui-spec-landscape.md`。
