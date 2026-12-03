import subprocess, pathlib, sys
sys.path.insert(0, str(pathlib.Path(__file__).parent))
from svg_robot import robot_svg, joint_rows, joint_rows_2col

ROOT = pathlib.Path(__file__).parent
CSS = (ROOT / "theme.css").read_text(encoding="utf-8")

def topbar(active="drive", estop=True, theme_icon="☀", extra=""):
    tabs = ('<div class="tab active">驾驶控制</div><div class="tab">模型查看</div>' if active=="drive"
            else '<div class="tab">驾驶控制</div><div class="tab active">模型查看</div>')
    estop_html = '<div class="estop"><span class="sq"></span>急停</div>' if estop else ''
    return f'''<div class="topbar">
      <div class="back">‹</div>
      <div><div class="robot-name">M20_Piper</div><div class="robot-sub">DeepRoboticsLab · 四足 + 机械臂</div></div>
      <div class="live-dot"></div><div class="pill green">LIVE 已连接</div>
      <div class="pill">◉ URDF 同步</div>
      <div class="tabs">{tabs}</div>{extra}
      <div class="spacer"></div>
      <div class="pill mono">◷ 12 ms</div><div class="pill mono">30 Hz</div>
      <div class="icon-btn">{theme_icon}</div>{estop_html}
    </div>'''

def viewport(chips_tl="", chips_tr="", meta=True):
    meta_html = ('<div class="vp-meta">MODEL #524 · 24 关节 · 4 ms<br>root odom → base_link · yaw 0.00 rad</div>' if meta else '')
    return f'''<div class="viewport">{robot_svg()}
      <div class="vp-overlay-tl">{chips_tl}</div>
      <div class="vp-overlay-tr">{chips_tr}</div>
      <div class="vp-foot">{meta_html}<div class="vp-hint">拖动旋转 · 双指缩放</div></div>
    </div>'''

# ---------------- DRIVE ----------------
def page_drive():
    side = f'''<div class="side">
      <div class="card"><div class="card-h"><div class="card-t">遥测</div><div class="card-tag">TELEM</div></div>
        <div class="telemetry">
          <div class="metric"><div class="v good">88%</div><div class="k">电量</div></div>
          <div class="metric"><div class="v">ARMED</div><div class="k">状态机</div></div>
          <div class="metric"><div class="v good">4<span style="font-size:11px">ms</span></div><div class="k">控制延迟</div></div>
          <div class="metric"><div class="v">25.6<span style="font-size:11px">V</span></div><div class="k">电压</div></div>
        </div></div>
      <div class="card" style="flex:1"><div class="card-h"><div class="card-t">关节角度</div><div class="card-tag">24 DOF · rad</div></div>
        <div class="joints">{joint_rows()}</div></div>
      <div class="card"><div class="card-h"><div class="card-t">安全状态</div><div class="card-tag">SAFETY</div></div>
        <div class="safety"><div class="safe-chip armed">✓ 已 ARM</div><div class="safe-chip">急停未触发</div><div class="safe-chip wd">✓ 看门狗正常</div></div></div>
    </div>'''
    vp = viewport('<div class="vp-chip live">● LIVE 遥测</div><div class="vp-chip">m20-piper</div>',
                  '<div class="vp-chip">27 links</div><div class="vp-chip">24 DOF</div><div class="vp-chip">422,384 面</div>')
    bottom = '''<div class="bottombar">
      <div class="map-group"><div class="map-label">左摇杆<br>移动</div><div class="stick"><div class="dot" style="left:20px;top:9px"></div></div><div class="axes">x +0.62<br>y -0.18</div></div>
      <div class="map-group"><div class="map-label">右摇杆<br>转向</div><div class="stick"><div class="dot" style="left:6px;top:16px"></div></div><div class="axes">x -0.34<br>y +0.05</div></div>
      <div class="map-group"><div class="map-label">扳机<br>速度</div><div class="trigger"><i style="height:62%"></i>LT</div><div class="trigger"><i style="height:20%"></i>RT</div></div>
      <div class="map-group"><div class="map-label">按键<br>功能</div><div class="btn-cluster"><div class="gbtn on">A</div><div class="gbtn">B</div><div class="gbtn">X</div><div class="gbtn on">Y</div></div></div>
      <div class="mode-tag"><div class="mode-pill">● 速度模式 · velocity</div><div class="pill mono">CTRL 50 Hz</div></div>
    </div>'''
    return topbar("drive") + f'<div class="main" style="flex:1;display:flex;gap:12px;padding:12px 14px;min-height:0"><div style="flex:1.42;display:flex">{vp}</div>{side}</div>'.replace('class="viewport"','class="viewport" style="flex:1"') + bottom

# ---------------- CONNECT ----------------
def page_connect():
    hero = f'''<div style="flex:.92;display:flex;flex-direction:column;background:var(--surface);border:1px solid var(--line);border-radius:22px;padding:18px;box-shadow:var(--shadow)">
      <div style="display:flex;align-items:flex-start;justify-content:space-between">
        <div><div style="color:var(--accent);font-size:9px;font-weight:800;letter-spacing:2px">UNI-ROBOCONTROLLER</div>
          <div style="font-size:26px;font-weight:800;margin-top:4px">连接机器人</div></div>
        <div class="pill">● 演示数据</div>
      </div>
      <div style="position:relative;flex:1;margin:14px 0;border-radius:16px;overflow:hidden;background:linear-gradient(160deg,var(--hero1),var(--hero2));border:1px solid var(--line)">
        {robot_svg(1080,620,540,430,0.92)}
        <div style="position:absolute;top:12px;left:12px" class="pill green">● 已配对</div>
        <div style="position:absolute;top:12px;right:12px" class="pill">LAN</div>
        <div style="position:absolute;bottom:12px;left:12px" class="pill mono">固件 v2.4.1</div>
      </div>
      <div style="display:flex;align-items:flex-end;justify-content:space-between;margin-bottom:14px">
        <div><div style="font-size:22px;font-weight:800">M20_Piper</div>
          <div style="color:var(--muted);font-size:11px;margin-top:3px">四足 + 机械臂 · 固件 v2.4.1 · 已配对</div></div>
        <div style="text-align:right"><div style="display:flex;align-items:center;gap:5px;justify-content:flex-end"><div class="live-dot"></div><span style="color:var(--green-ink);font-size:11px;font-weight:700">已就绪</span></div>
          <div style="color:var(--muted);font-size:10px">等待连接</div></div>
      </div>
      <div style="height:48px;border-radius:13px;background:var(--accent);display:flex;align-items:center;justify-content:center;gap:10px;color:#fff;font-size:15px;font-weight:800;box-shadow:0 6px 18px var(--red-bg)">
        连接并解锁 <span style="background:rgba(255,255,255,.25);border-radius:50%;width:24px;height:24px;display:flex;align-items:center;justify-content:center">→</span></div>
      <div style="display:flex;gap:10px;margin-top:10px">
        <div style="flex:1;height:36px;border-radius:10px;background:var(--surface2);border:1px solid var(--line);display:flex;align-items:center;justify-content:center;gap:7px;font-size:12px;font-weight:600;color:var(--ink)">⌗ 扫码配对</div>
        <div style="flex:1;height:36px;border-radius:10px;background:var(--surface2);border:1px solid var(--line);display:flex;align-items:center;justify-content:center;gap:7px;font-size:12px;font-weight:600;color:var(--ink)">⌁ 手动 IP</div>
      </div>
    </div>'''
    def device(name,note,signal,status,cls):
        return f'''<div style="display:flex;align-items:center;gap:12px;background:var(--surface);border:1px solid var(--line);border-radius:14px;padding:12px 14px">
          <div style="width:40px;height:40px;border-radius:12px;background:var(--surface2);display:flex;align-items:center;justify-content:center;font-size:18px;color:var(--accent)">◈</div>
          <div style="flex:1"><div style="display:flex;align-items:center;gap:8px"><span style="font-size:14px;font-weight:700">{name}</span><span class="pill {cls}" style="height:20px;font-size:10px">{status}</span></div>
            <div style="color:var(--muted);font-size:10.5px;margin-top:3px">{note}</div>
            <div style="color:var(--faint);font-size:9.5px">{signal}</div></div>
          <div class="icon-btn" style="border-radius:50%">›</div></div>'''
    def recent(name,meta):
        return f'''<div style="display:flex;align-items:center;gap:10px;background:var(--surface);border:1px solid var(--line);border-radius:11px;padding:10px 14px">
          <div class="live-dot"></div><div style="flex:1"><div style="font-size:12px;font-weight:700">{name}</div>
          <div style="color:var(--muted);font-size:10px">{meta}</div></div><span style="color:var(--faint)">›</span></div>'''
    lib = f'''<div style="flex:1.08;display:flex;flex-direction:column;gap:10px">
      <div style="display:flex;align-items:center;gap:8px"><span style="font-size:14px;font-weight:800">附近设备</span><span style="color:var(--muted);font-size:11px">3 台</span><div class="spacer"></div><span class="pill green">● 局域网</span></div>
      {device("M20_Piper","四足 + 机械臂 · 已配对","10.0.2.2 · 信号强 · 12 ms","已配对","green")}
      {device("M20_Lab-02","四足 · 待配对","10.0.2.15 · 信号中 · 38 ms","未配对","amber")}
      {device("Go2_Field","四足 · 离线","最后在线 2 小时前","离线","")}
      <div style="display:flex;align-items:center;gap:8px;margin-top:6px"><span style="font-size:14px;font-weight:800">最近连接</span><span style="color:var(--muted);font-size:11px">仅本机</span></div>
      {recent("M20_Piper","今天 21:36 · 时长 12 分钟")}
      {recent("M20_Lab-02","昨天 18:02 · 时长 3 分钟")}
    </div>'''
    top = '''<div style="height:54px;display:flex;align-items:center;gap:12px;padding:0 20px;border-bottom:1px solid var(--line);background:var(--surface)">
      <span style="font-size:15px;font-weight:800;letter-spacing:.5px">Uni-RoboController</span>
      <span class="pill">遥控 · 模型 · 协议</span><div class="spacer"></div>
      <span class="pill mono">v0.1.0-m20</span><div class="icon-btn">THEME_ICON</div></div>'''
    return top + f'<div style="flex:1;display:flex;gap:16px;padding:16px 18px;min-height:0">{hero}{lib}</div>'

# ---------------- MODEL (管理) ----------------
def page_model():
    stats = '''<div class="card"><div class="statgrid">
      <div class="s"><div class="v">27</div><div class="k">LINKS</div></div>
      <div class="s"><div class="v">26</div><div class="k">JOINTS</div></div>
      <div class="s"><div class="v">24</div><div class="k">DOF</div></div>
      <div class="s"><div class="v">422k</div><div class="k">三角面</div></div>
      <div class="s"><div class="v">21.1<span style="font-size:11px">M</span></div><div class="k">资产</div></div>
    </div></div>'''
    limits = f'''<div class="card" style="flex:1"><div class="card-h"><div class="card-t">关节限位</div><div class="card-tag">JOINT LIMITS</div></div>
      <div class="joints">{joint_rows_2col()}</div></div>'''
    bundle = '''<div class="card"><div class="card-h"><div class="card-t">模型包</div><div class="card-tag">BUNDLE</div></div>
      <div class="kv"><span class="k">格式</span><span class="v">urdf+stl/v1</span></div>
      <div class="kv"><span class="k">bundle hash</span><span class="v">06b8aa63…8898</span></div>
      <div class="kv"><span class="k">文件</span><span class="v">28 files</span></div>
      <div class="kv"><span class="k">来源</span><span class="v">内置 assets</span></div>
      <div class="kv"><span class="k">root</span><span class="v">odom → base_link</span></div></div>'''
    vp = viewport('<div class="vp-chip live">● LIVE</div><div class="vp-chip">URDF 预览</div>',
                  '<div class="vp-chip">拖动旋转</div>')
    side = f'<div class="side" style="flex:.92;display:flex;flex-direction:column;gap:10px;overflow:hidden">{stats}{limits}{bundle}</div>'
    open3d = '<div class="pill dark-solid" style="height:30px">打开 3D 模型 ›</div>'
    return topbar("model", extra=open3d) + f'<div style="flex:1;display:flex;gap:12px;padding:12px 14px;min-height:0"><div style="flex:1.5;display:flex">{vp}</div>{side}</div>'.replace('class="viewport"','class="viewport" style="flex:1"')

# ---------------- VIEWER (3D 查看) ----------------
def page_viewer():
    info = '''<div style="width:430px;display:flex;flex-direction:column;gap:12px;background:var(--chip-bg);border:1px solid var(--chip-line);border-radius:16px;padding:18px;backdrop-filter:blur(10px)">
      <div style="display:flex;align-items:center;gap:8px"><div class="live-dot"></div><span style="color:var(--green-ink);font-size:14px;font-weight:700">已从缓存加载</span><span style="color:var(--faint);font-family:var(--mono);font-size:11px;margin-left:auto">1971 ms</span></div>
      <div style="font-family:var(--mono);font-size:11px;color:var(--muted)">cache/06b8aa63ed56/M20_Piper.urdf</div>
      <div style="font-family:var(--mono);font-size:10.5px;color:var(--faint)">bundle 06b8aa63ed56…8898</div>
      <div class="statgrid" style="margin-top:6px">
        <div class="s"><div class="v">27</div><div class="k">LINKS</div></div>
        <div class="s"><div class="v">26</div><div class="k">JOINTS</div></div>
        <div class="s"><div class="v">24</div><div class="k">DOF</div></div>
        <div class="s"><div class="v">422k</div><div class="k">三角面</div></div>
        <div class="s"><div class="v">21.1<span style="font-size:11px">M</span></div><div class="k">资产</div></div>
      </div>
      <div style="height:1px;background:var(--chip-line);margin:4px 0"></div>
      <div style="display:flex;align-items:center;gap:8px"><div class="live-dot"></div><span style="font-size:13px;font-weight:700">LIVE · m20-piper</span><span style="margin-left:auto;color:var(--green-ink);font-family:var(--mono);font-size:12px">30 Hz</span></div>
      <div style="font-family:var(--mono);font-size:11px;color:var(--muted)">MODEL #9231 · 24 关节 · 1 ms</div>
      <div style="font-family:var(--mono);font-size:11px;color:var(--muted)">TELEM DISARMED · 88% · remote —</div>
      <div class="warnbar">⚠ 源文件含 1 处全角句号，已按小数点修正</div>
    </div>'''
    top = '''<div style="position:absolute;top:0;left:0;right:0;height:64px;display:flex;align-items:center;gap:14px;padding:0 20px;background:linear-gradient(180deg,var(--surface),transparent);z-index:5">
      <div class="back">‹</div>
      <div><div class="robot-name">M20_Piper</div><div class="robot-sub">DeepRoboticsLab · URDF 实机模型</div></div>
      <div class="spacer"></div>
      <div class="pill green">● LIVE 只读</div><div class="pill">断开</div>
      <div class="pill mono">27 links</div><div class="pill mono">24 DOF</div><div class="pill mono">422,384 面</div>
      <div class="icon-btn">THEME_ICON</div>
    </div>'''
    return f'''<div style="position:relative;flex:1;background:var(--viewport)">
      {robot_svg(1920,880,1080,520,1.15)}
      {top}
      <div style="position:absolute;left:20px;top:90px;display:flex">{info}</div>
      <div style="position:absolute;right:24px;bottom:20px" class="vp-hint">拖动旋转 · 双指缩放</div>
    </div>'''

PAGES = {"drive":page_drive, "connect":page_connect, "model":page_model, "viewer":page_viewer}

def render(page, theme, icon):
    body = PAGES[page]().replace("THEME_ICON", icon)
    html = f'<!DOCTYPE html><html lang="zh"><head><meta charset="utf-8"><style>{CSS}</style></head><body><div class="app {theme}">{body}</div></body></html>'
    f = ROOT / f"_{page}_{theme}.html"
    f.write_text(html, encoding="utf-8")
    out = f"{page}-{theme}.png"
    subprocess.run(["google-chrome","--headless","--disable-gpu","--no-sandbox","--hide-scrollbars",
                    "--force-device-scale-factor=1","--window-size=1920,880",
                    f"--screenshot={ROOT/out}", f"file://{f}"], check=True,
                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    print("rendered", out)

for page in PAGES:
    render(page, "dark", "☀")
    render(page, "light", "☾")
