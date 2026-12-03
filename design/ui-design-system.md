# Uni-RoboController UI 设计规范（v1 草案）

> 状态：**已落地 v1**（2026-12-03）。设计稿见 `design/mockups/`，真机截图见 `design/screens/`，
> 实现记录见 [2026-12-03-ui-v2.md](../docs/reports/2026-12-03-ui-v2.md)。
> 目标：统一连接 / 驾驶 / 模型 / 3D 查看四页的视觉语言，支持**明暗双主题切换**，
> 以**驾驶控制**为主工作流。

## 1. 设计原则

1. **一个设计系统**：四页共用同一套令牌（颜色/字体/间距/组件），只是布局密度不同。
2. **操作优先**：顶栏常驻「连接状态 + 链路延迟 + 急停」；急停是全局最高对比元素。
3. **语义色固定**：LIVE 绿 / STALE 琥珀 / 故障红 / 急停大红块，与品牌橙严格区分。
4. **数据等宽**：所有数值（关节角、延迟、频率、轴值、hash）用等宽字体，便于扫读对齐。
5. **模型为视觉中心**：3D 视口占主区 ~60%，数据退为侧栏/浮层。

## 2. 主题令牌

| 令牌 | 深色（操控台） | 浅色（暖纸） |
|---|---|---|
| 背景 bg | `#0B0E13` | `#F2F1ED` |
| 卡片 surface | `#12161D` | `#FBFAF7` |
| 次层 surface2 | `#171C25` | `#FFFFFF` |
| 分隔线 line | `#232B38` | `#E4E2DC` |
| 主文字 ink | `#E9EDF4` | `#16150F` |
| 次文字 muted | `#8A94A6` | `#8C8B86` |
| 品牌橙 accent | `#FF5A1F` | `#FF5A1F` |
| LIVE 绿 | `#25B36B` / 文 `#3FD68A` | `#1C9A5B` / 文 `#1C7B4B` |
| STALE 琥珀 | `#FFA53D` | `#B46A14` |
| 故障/急停红 | `#FF5A4D` | `#D63A2C` |
| 数据等宽 ink | `#C7D2E2` | `#2E2D2A` |

字体：标题粗体无衬线；数据 `SF Mono / JetBrains Mono / Consolas`。
圆角：卡片 13px、视口 16px、药丸 14px、按钮 9–13px。

## 3. 共享组件

- **Pill**：状态/标签，语义色可选 `green/amber/mono/dark-solid`。
- **TopBar**：返回 + 机器人名 + LIVE + URDF 同步 + 驾驶/模型 Tab ‖ 延迟/频率 + **主题切换(☀/☾)** + 急停。
- **Viewport**：3D 视口 + 角落浮层 chip（LIVE / links / DOF / 面数 / 帧号）。
- **Metric 四宫格**：电量 / 状态机 / 延迟 / 电压。
- **JointRow**：关节名 + 偏移条 + 等宽角度值。
- **SafetyChip**：ARM / 急停 / 看门狗。
- **GamepadBar**：双摇杆 + 扳机 + 按键 + 实时轴值 + 控制模式。
- **StatGrid**：LINKS / JOINTS / DOF / 三角面 / 资产。
- **KV**：模型包键值（格式 / hash / 文件 / 来源 / root）。

## 4. 页面结构

### 4.1 连接 Connect
品牌顶栏（Uni-RoboController + 主题切换 + 版本）。
左：主视觉卡（机器人渲染 + 已配对/LAN/固件 + 名称 + **连接并解锁**主按钮 + 扫码/手动 IP）。
右：附近设备列表（状态：已配对/未配对/离线）+ 最近连接。

### 4.2 驾驶 Drive（主）
TopBar（急停常驻）。主区：左 3D 视口（~60%），右三卡片（遥测 / 关节角度 / 安全状态）。
底部 GamepadBar。

### 4.3 模型 Model（管理）
TopBar（“模型查看”Tab 激活 + “打开 3D 模型 ›”）。
左 URDF 预览视口，右：StatGrid + 关节限位（双列 24 DOF）+ 模型包 KV。

### 4.4 3D 查看 Viewer（沉浸）
模型铺满，极简 TopBar（返回 + 标题 + LIVE 只读 + 断开 + 统计 + 主题切换）。
左侧信息卡（内容自适应高）：来源 / bundle hash / StatGrid / LIVE 遥测 / 警告条。

## 5. 主题切换

- 顶栏 ☀/☾ 按钮切换；选择持久化（后续实现用 DataStore/SharedPreferences）。
- 默认跟随系统，可手动覆盖。
- 查看器在浅色下用浅底 + 白色浮层，不再是“永远深色”，与全局一致。

## 6. 落地状态

- `UrcPalette` / `UrcTheme` 双主题 + `LocalToggleTheme`，SharedPreferences 持久化。
- 四页按本规范重构；驾驶页已接真实 `RobotLink`（controller）。
- 设计稿 HTML/渲染脚本与真机截图保留在 `design/`。
