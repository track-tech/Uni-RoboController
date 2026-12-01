# 远端 DSH 交接说明（tracker-M9S）

> 本文件用于把当前开发上下文交接给服务器上的 DSH。**先读本文件，再读设计文档与代码。**
> 项目仓库：`/home/tracker/Uni-RoboController`（服务器），GitHub：`track-tech/Uni-RoboController`。
>
> **2026-12-01 更新**：M20 viewer、协议内核、viewer 多会话、模型包 hash/HTTP 已推进；
> 当前进度、验证矩阵与提交建议见 [reports/2026-12-01-stage-log.md](reports/2026-12-01-stage-log.md)。

## 1. 产品定义（一句话）

> **一个开源的、局域网内的、手柄优先的通用机器人遥控 App**：把视频、URDF 实时姿态和控制集中到夹在手柄里的手机上，像玩游戏一样操控不同形态的机器人。

v1 只做：

1. 发现/配对/连接机器人
2. 低延迟视频
3. URDF 模型跟随真机关节实时同步
4. 外接物理手柄（横屏、夹持、不堆虚拟摇杆）
5. 安全状态可见（ARMED / 看门狗 / 急停 / 链路）

**不是**机器人管理平台、不是云平台、不是机器人 OS；机器人端安全闭环不由 App 负责。
视觉方向：浅色、消费级相机风（参考妙动 Mondo / Beni App），见 `docs/design/`。

## 2. 当前进度

- **S1/S2 已完成**：协议/CTS/mock Agent/最小参考 Agent，C++/Python 测试与 Ubuntu CI 全绿；
  细节见 `docs/reviews/stage-S2-close.md`、`docs/reports/m0-progress.md`。
- **Android MVP 已完成并可构建**：横屏驾驶页（假数据）：
  - `android/app/src/main/java/com/urc/controller/`：`MainActivity`、`DriveScreen`、`UrdfPanel`、
    `GamepadState`、`FakeRobot`、主题。
  - 已实现：横屏沉浸式、顶部状态、URDF Canvas 机器人、相机占位、关节列表、物理手柄摇杆动画、键位条。
  - **限制**：纯假数据；URDF 是 Canvas 示意图不是 Filament 3D；视频是本地占位图；
    连接页/模型页未实现；无网络协议。
- Android APK：`/home/tracker/Uni-RoboController/android/app/build/outputs/apk/debug/app-debug.apk`
- 远端环境：Ubuntu 26.04、JDK17、Android SDK35、Gradle 缓存、CMake/GCC/OpenSSL、Python venv 已就绪。

## 3. 开发任务（按顺序）

### 任务 A：补连接页与模型页（优先）

用假数据完成三页导航，不接网络：

1. **连接页** `ConnectScreen`：
   - 参考 `docs/design/app-mockup-v2.png` 与 `app-mockup-v3-landscape.png` 的视觉语言；
   - 机器人主视觉、连接/配对按钮、附近设备卡片、最近连接；
   - 点击“连接”进入驾驶页；无需真实网络。
2. **模型页** `ModelScreen`：
   - URDF 视窗（可复用 `UrdfPanel` 的 Canvas 机器人）、关节状态/限位、遥测卡片；
   - 从驾驶页“模型”Tab 进入，返回驾驶页。
3. 导航：轻量状态（`remember`/`ViewModel` 均可），不引入 Navigation 库；先保持简单。
4. 假数据统一放在 `data/FakeRobot.kt`，便于后续替换为 `MODEL_STATE`。
5. 横屏、minSdk 26、中文 UI、浅色主题；不要改成深色或堆面板。

### 任务 B：构建验证

```bash
cd /home/tracker/Uni-RoboController/android
./gradlew :app:assembleDebug
```

- 需要 JDK17 与 Android SDK35；`local.properties` 已配好。
- 如有 Android 设备：`adb install -r app/build/outputs/apk/debug/app-debug.apk`。
- 没有设备就保证 APK 构建成功，并说明未做真机截图。

### 任务 C：提交与报告

- 遵循 Conventional Commits，例如 `feat(android): 增加连接页与模型页`。
- 更新 `android/README.md` 的“当前内容/限制”。
- 提交后 `git push`；不要提交 `local.properties`、`.venv`、`build/`、APK。
- 最终用中文报告：改了哪些文件、构建结果、未完成项、下一步。

### 后续（本轮可选，不要影响 A）

- 接 mock Agent：发现/连接/CTRL/TELEM，参考 `docs/18-protocol-implementation-guide.md`。
- 真正 URDF：接入 `protocol/examples/capability.*.json` 的 joint_order + Filament/SceneView（后置）。
- 视频：MediaCodec/SurfaceView（后置）。

## 4. 约束与偏好

- 用户希望 **App 简单、消费级、好看**；不要为了“平台化”过度设计。
- 局域网、无公网；App 不是安全边界；急停/看门狗最终由机器人端执行。
- 语言：文档/UI/注释中文，日志英文；Conventional Commits。
- 视觉稿与规格在 `docs/design/`：
  - `app-mockup-v2.png`（竖屏浅色）
  - `app-mockup-v3-landscape.png`、`app-mockup-v3-screen.png`（横屏+手柄，已确认）
  - `ui-spec-landscape.md`
- 当前 Android 代码是 MVP，不是最终架构；优先可运行、可看效果。

## 5. 服务器环境与命令

```bash
cd /home/tracker/Uni-RoboController
git pull --ff-only

# C++/CTS
cmake -S agent -B agent/build -DURC_BUILD_APPS=ON -DURC_ENABLE_TEST_HOOKS=ON
cmake --build agent/build -j
ctest --test-dir agent/build --output-on-failure
. .venv/bin/activate
python -m pytest conformance -m static -q

# Android
cd android && ./gradlew :app:assembleDebug
```

- Android SDK：`/home/tracker/android-sdk`
- Gradle 缓存：`/home/tracker/.gradle`
- 一键环境：`bash tools/setup_dev_linux.sh --all`
- 远端 DSH 当前通过 headless 执行；仓库通过 `--add-dir /home/tracker/Uni-RoboController` 授权写入。

## 6. 已知问题 / 不要重复踩坑

- **CTS 看门狗时序**：`test_watchdog_zero_and_requires_arm` 已修正为先测零速时间再等 stats；
  不要把它改回去（之前服务器上偶发 0.77 s 假失败）。
- Windows 本地 C++ 不能原生编译 POSIX server；Linux 是主平台。
- Gradle 首次发行版下载可能很慢；缓存已预置。
- 设计稿里的“3D URDF”目前用 Canvas 2D 占位，后续再上 Filament。
- 远端服务器 hostname 是 `tracker-M9S`，不是机器人型号。

## 7. 完成标准

- 连接页、驾驶页、模型页三页可导航，横屏正常；
- `./gradlew :app:assembleDebug` 成功；
- 改动已提交并推送；
- 报告说明假数据/真实联调的边界；
- 不破坏现有 C++/CTS（无需改动 agent/conformance）。

## 8. 交接执行结果（2026-11-30）

远端 DSH 已完成本轮任务 A/B/C：

- 新增 `UrcApp.kt`、`ConnectScreen.kt`、`ModelScreen.kt`、`Components.kt`；
  改造 `DriveScreen`/`UrdfPanel`/`FakeRobot`/`MainActivity`，实现连接/驾驶/模型三页与返回键。
- 服务器 `./gradlew :app:assembleDebug` 成功，APK 约 9.4 MB；无 adb/模拟器，未做真机截图。
- 远端无 GitHub 凭据，push 由本地主会话代推；提交已进入 `main`。
- 下一阶段：接 mock Agent（发现/连接/TELEM/MODEL_STATE），再替换假数据。

## 9. 远端工作区与推送（2026-11-30 补全）

- 远端 DSH 已注册持久工作区：
  - 路径：`/home/tracker/Uni-RoboController`
  - 标题：`Uni-RoboController`
  - 会话：`session-bd7d4e24-5582-41a4-8068-a8304ae442d9`（Web UI 可直接继续）
- GitHub 推送已配置：
  - 远端 `origin` 改为 `git@github.com:track-tech/Uni-RoboController.git`
  - 使用 `~/.ssh/urc_deploy` 部署密钥（只授权本仓库）
  - `git push --dry-run origin main` 验证通过
- DSH workspace-write 沙箱下 Gradle/Android 需要写用户目录，已将缓存迁入工作区：
  - `~/.gradle` → `Uni-RoboController/.gradle-home`（符号链接）
  - `~/.android` → `Uni-RoboController/.android-home`（符号链接）
  - 两目录已加入 `.gitignore`，不影响提交。
- 远端会话内 `./gradlew :app:assembleDebug` 已验证成功，APK 更新时间 08:54。
