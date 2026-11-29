# Uni-RoboController Android MVP

横屏 Compose 驾驶页 MVP，**假数据、不连接机器人**，用于先确认交互和视觉。

## 当前内容

- 横屏沉浸式驾驶页（`MainActivity` 锁定 landscape）
- 顶部：连接状态 / URDF 同步 / 驾驶·模型·地图 / 链路 / 电量 / ARMED / REC
- 左侧：URDF 风格机器人 Canvas（关节随假数据与物理摇杆动画）
- 右侧：相机占位、实时关节、手柄状态
- 底部：物理手柄键位提示（L/R/RT/LT/A/B/X/Y）
- 物理手柄输入：`GamepadState` 读取左右摇杆与按键；未连接时显示“演示数据”

## 构建

```bash
cd android
./gradlew :app:assembleDebug
```

APK：`app/build/outputs/apk/debug/app-debug.apk`

要求：JDK 17、Android SDK 35。CI 的 `android-build` job 会构建 debug APK。

已验证：本地 Gradle 8.10.2 + JDK 17 + SDK 35 构建成功；CI run
[46260129128](https://github.com/track-tech/Uni-RoboController/actions/runs/46260129128) 的 `android-build` success。
安装：`adb install -r app/build/outputs/apk/debug/app-debug.apk`（需开启 USB 调试）。

## 当前限制

- 只有驾驶页；连接页/模型页尚未实现。
- 没有网络协议/视频解码，所有数据为 `FakeRobot.kt` 假数据。
- 物理手柄只影响假数据动画，尚未映射到 CTRL 帧。

## 目录

```
app/src/main/java/com/urc/controller/
├── MainActivity.kt          # 横屏/沉浸式/手柄事件
├── input/GamepadState.kt    # 物理手柄状态
├── data/FakeRobot.kt        # 假遥测/关节数据
└── ui/                      # Compose 页面、URDF Canvas、主题
```

## 说明

- 这是 **MVP 骨架**，URDF 为 Canvas 示意图，不是 Filament 真 3D；视频为本地占位图。
- 下一步接 mock/参考 Agent 后，用 `core:protocol` 替换 `FakeRobot`，视频换 `SurfaceView`。
- 视觉依据：`docs/design/app-mockup-v3-landscape.png` 与 `ui-spec-landscape.md`。
