# Android v1 视觉稿

本目录存放 App 视觉概念稿，**不是已实现 UI**；用于在产品实现（S3/S4）前对齐布局、信息层级与安全交互。

| 文件 | 说明 |
|---|---|
| `app-mockup-v2.html` / `app-mockup-v2.png` | 视觉方向 02：参考妙动 Mondo / Beni App 的浅色相机语言（竖屏） |
| `app-mockup-v3-landscape.html` / `app-mockup-v3-landscape.png` | **视觉方向 03（已确认）**：横屏 + 夹持手柄 + URDF 实时同步 |
| `app-mockup-v3-screen.png` | 横屏页面屏幕细节放大图（便于评审 UI 细节） |
| `ui-spec-landscape.md` | 横屏模式的实现规格：布局、组件、数据绑定、状态与验收 |
| `app-mockup.html` / `app-mockup.png` | 旧版（视觉方向 01，深色工业风），保留对比 |
| `video-field.jpg` | v2/v3 视频画面占位照片，来自 Unsplash（免费使用） |

## v2 设计要点

参考 [Mondo Robotics / Beni App](https://www.mondorobotics.com/zh-cn/pages/app) 的消费级相机交互：

1. **相机优先**：实时图传占据视觉中心，控制浮层贴在边缘，不做重面板。
2. **一指操控**：大圆盘 + 速度环 + 红色 STOP，驾驶逻辑接近游戏手柄。
3. **轻量温暖**：暖白底、黑色大标题、橙色点缀；白色细线图标。
4. **安全藏在底层**：急停常驻、看门狗/锁存/死手不抢主界面；危险动作才二次确认。
5. **信息层级**：连接页只保留机器人、连接、附近设备；模型页把 URDF、关节、遥测分层。

## 画面内容（v2）

1. **连接**（左）：机器人主视觉、连接解锁、扫码/手动 IP、附近设备、最近连接。
2. **驾驶**（中）：视频、跟踪框、录制、驾驶/模型切换、速度环、大圆盘、STOP、看门狗提示。
3. **模型**（右）：URDF 视图、关节状态/限位、遥测、模型包校验。

## 画面内容（v3 横屏手柄模式）

1. **硬件形态**：手机横向夹入拉伸手柄，左右手柄提供物理摇杆/扳机/按键。
2. **URDF 实时同步**：左侧大视窗显示 URDF 模型与关节骨架；`MODEL_STATE` 30 Hz 驱动，状态年龄/延迟可见。
3. **右侧信息**：相机 PiP、实时关节列表、手柄连接状态。
4. **底部键位**：L/R 摇杆、LT/RT、A/B/X/Y 的映射直接显示；Y 长按急停。
5. **同步链路**：被控端 Agent → MODEL_STATE → joint_order_hash → App URDF 插值。

## 设计约束

- 依据 [06-android-app.md](../06-android-app.md) 与 [00-scope.md](../00-scope.md) 的 v1 基础档；
  深度/点云/地图/关节命令属 v1.1 增强档，未在本稿展示。
- App 不是安全边界：急停、看门狗、限位、仲裁由机器人端执行；界面只负责输入与状态呈现。
- v2 的浅色相机语言只借鉴公开 App 的交互与视觉方向，不复制其品牌资产。

## 重新生成

```powershell
$edge = 'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe'
& $edge --headless=new --disable-gpu --hide-scrollbars --force-device-scale-factor=1 `
  --window-size=2560,1440 --screenshot=docs/design/app-mockup-v2.png `
  'file:///F:/DSH_WS/Uni-RoboController/docs/design/app-mockup-v2.html'
```
