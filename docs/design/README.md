# Android v1 视觉稿

本目录存放 App 视觉概念稿，**不是已实现 UI**；用于在产品实现（S3/S4）前对齐布局、信息层级与安全交互。

| 文件 | 说明 |
|---|---|
| `app-mockup.html` | 可编辑的 HTML/CSS 视觉稿源文件（2560×1440） |
| `app-mockup.png` | 渲染图（2560×1440），用于评审/分享 |

## 画面内容

1. **发现与配对**（左）：广播发现雷达、已配对/未配对机器人卡片、最近连接、安全边界提示。
2. **沉浸式控制**（中，横屏）：全屏视频、双摇杆、急停、动作按钮、FSM/看门狗/链路 HUD、遥测条。
3. **模型与状态**（右）：URDF 视图、关节状态/限位、遥测、模型包哈希与诊断。
4. **安全控制链路**：App 输入 → 加密 UDP → Agent 消费 → 看门狗/急停。

## 设计约束

- 依据 [06-android-app.md](../06-android-app.md) 与 [00-scope.md](../00-scope.md) 的 v1 基础档；
  深度/点云/地图/关节命令属 v1.1 增强档，未在本稿展示。
- App 不是安全边界：急停、看门狗、限位、仲裁由机器人端执行；界面只负责输入与状态呈现。
- 深色主题、横屏控制页、常驻急停；视频以 H.264 低延迟为主，测试图/示意画面为概念渲染。

## 重新生成

```powershell
$edge = 'C:\Program Files (x86)\Microsoft\Edge\Application\msedge.exe'
& $edge --headless=new --disable-gpu --hide-scrollbars --force-device-scale-factor=1 `
  --window-size=2560,1440 --screenshot=docs/design/app-mockup.png `
  'file:///F:/DSH_WS/Uni-RoboController/docs/design/app-mockup.html'
```
