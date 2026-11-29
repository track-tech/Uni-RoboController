# Linux 开发环境与迁移指南

> 适用：Ubuntu 22.04/24.04、Debian 12、WSL2（USB 手柄与真机调试另见 §6）。
> 本项目的 CI 全部运行在 Ubuntu 上；Linux 是首选开发/验证平台。

## 1. 一条命令

```bash
bash tools/setup_dev_linux.sh
```

脚本会：安装 JDK 17 / CMake / g++ / OpenSSL / Python 依赖；安装 Android SDK
（platform 35、build-tools 35.0.0、platform-tools）；生成 `android/local.properties`；
构建 C++ Agent 与 Android Debug APK；跑 CTest 与静态 CTS。

可拆分执行：

```bash
bash tools/setup_dev_linux.sh --check          # 只检查依赖
bash tools/setup_dev_linux.sh --android        # 只准备 Android + 构建 APK
bash tools/setup_dev_linux.sh --agent          # 只准备 C++ + 构建/测试
```

## 2. 手动步骤（等价）

```bash
sudo apt update
sudo apt install -y openjdk-17-jdk cmake g++ libssl-dev python3 python3-venv \
  python3-pip curl unzip git

python3 -m venv .venv
. .venv/bin/activate
pip install pytest jsonschema zstandard cryptography

# Android SDK
export ANDROID_HOME="$HOME/android-sdk"
# 下载 commandlinetools 并解压到 $ANDROID_HOME/cmdline-tools/latest
yes | "$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" --licenses
"$ANDROID_HOME/cmdline-tools/latest/bin/sdkmanager" \
  "platforms;android-35" "build-tools;35.0.0" "platform-tools"

echo "sdk.dir=$ANDROID_HOME" > android/local.properties
chmod +x android/gradlew tools/*.sh
```

构建：

```bash
# Android
cd android && ./gradlew :app:assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk

# C++ Agent / mock / 参考 Agent
cd agent
cmake -S . -B build -DURC_BUILD_APPS=ON -DURC_WERROR=ON -DURC_ENABLE_TEST_HOOKS=ON
cmake --build build -j
ctest --test-dir build --output-on-failure

# Python 静态 CTS
python -m pytest conformance -m static -q
```

## 3. 从 Windows 迁移的检查清单

1. **换行**：仓库已是 `* text=auto eol=lf`；不要用 CRLF 提交 `.sh`/`gradlew`。
2. **执行权限**：`chmod +x android/gradlew tools/*.sh`；Git 索引已标记可执行位。
3. **清理旧产物**：删除 `android/build`、`android/app/build`、`android/.gradle`、
   `android/local.properties`、`agent/build*`（不入库）。
4. **SDK 路径**：Linux 下 `local.properties` 写 `sdk.dir=/home/<user>/android-sdk`；
   不要提交该文件。
5. **JDK**：必须 17；`java -version` 确认。
6. **C++**：Windows 原生不编译 POSIX server；Linux 下直接 CMake 构建。
7. **Android Studio**：Linux 版直接打开 `android/`，选 JDK 17 与 SDK 35。
8. **手柄**：USB/蓝牙手柄在 Linux 下通常免驱；`getevent -l` 或 `jstest` 验证。
9. **真机 adb**：见 §6。
10. **CI**：GitHub Actions 已是 Ubuntu；迁移后本地命令与 CI 一致。

## 4. 目录与命令对照

| 目标 | 命令 |
|---|---|
| 构建 APK | `cd android && ./gradlew :app:assembleDebug` |
| 安装 APK | `adb install -r app/build/outputs/apk/debug/app-debug.apk` |
| C++ 构建 | `cmake -S agent -B agent/build -DURC_BUILD_APPS=ON` |
| C++ 测试 | `ctest --test-dir agent/build --output-on-failure` |
| 静态 CTS | `python -m pytest conformance -m static -q` |
| 动态 CTS（mock） | `URC_CTS_SERVER_BIN=agent/build/mock_robot URC_CTS_TARGET_KIND=mock ...` |
| 参考 Agent | `./agent/build/urc-reference-agent --config reference/agent.json --check-config` |

完整 CTS/Agent 命令见 [16-m0-plan.md](16-m0-plan.md) §9 与 [18-protocol-implementation-guide.md](18-protocol-implementation-guide.md) §6.3。

## 5. 常见问题

- **Gradle 下载慢**：`android/settings.gradle.kts` 已配置阿里云 Maven 镜像；Gradle
  发行版可用镜像预置或 `GRADLE_USER_HOME` 缓存。
- **`sdkmanager` 找不到包**：确认 `ANDROID_HOME` 与 `cmdline-tools/latest` 路径；
  公司网络需配置代理。
- **`gradlew: Permission denied`**：`chmod +x android/gradlew`。
- **`local.properties` 缺失**：`echo "sdk.dir=$ANDROID_HOME" > android/local.properties`。
- **`libssl` 找不到**：安装 `libssl-dev`，重新 `cmake -S agent -B agent/build`。
- **ADB 无权限**：见 §6 udev 规则。

## 6. 真机与手柄（Linux）

```bash
# udev 规则（Ubuntu/Debian）
echo 'SUBSYSTEM=="usb", ATTR{idVendor}=="<VID>", MODE="0666", GROUP="plugdev"' \
  | sudo tee /etc/udev/rules.d/51-android.rules
sudo udevadm control --reload-rules && sudo udevadm trigger
adb devices
```

- 蓝牙手柄：`bluetoothctl` 配对；Xbox/PS 手柄通常被识别为 `SOURCE_GAMEPAD`。
- WSL2：USB 直通需 usbipd-win；更建议在原生 Linux 或 Windows 上调试真机。
- 模拟器：`sdkmanager "system-images;android-35;google_apis;x86_64"`，需要 KVM
  （`ls /dev/kvm`）；无 KVM 时用真机。

## 7. 当前验证基线

- **已在 Ubuntu 26.04 服务器（8C/14G，JDK 17，SDK 35，CMake 4.2/GCC 15）上完成迁移验证**：
  - `bash tools/setup_dev_linux.sh --all` rc=0
  - C++：`ctest` 5/5 passed
  - Android：`app-debug.apk` 构建成功（约 9.7 MB）
  - 静态 CTS：8 passed
  - 动态 CTS：mock 17/17、reference-agent 17/17，两份 `--expect-target` 校验通过
- Android Debug APK：本地 JDK 17 + SDK 35 + Gradle 8.10.2 构建成功；CI `android-build` success。
- C++：Ubuntu CI 的 vectors / mock-integration / mock-asan / reference-agent / aarch64 均 success。
- 视觉稿与 UI 规格：`docs/design/`。

> 注：首次安装 Gradle 发行版可能较慢；可在目标机预置 `~/.gradle/wrapper/dists`，
> 或使用镜像下载后解压（`gradle-8.10.2-bin.zip`）。Android SDK 的 `sdkmanager` 也需要稳定外网。
