import math, subprocess, pathlib
ROOT = pathlib.Path(__file__).parent
tpl = (ROOT / "drive.html").read_text(encoding="utf-8")

# ---- isometric grid floor + stylized quadruped+arm robot (SVG) ----
def viewport_svg():
    W, H = 1080, 700
    cx, cy = 540, 470
    def iso(x, y, z):
        return (cx + (x - y) * 0.86, cy + (x + y) * 0.42 - z)
    parts = [f'<svg width="100%" height="100%" viewBox="0 0 {W} {H}" preserveAspectRatio="xMidYMid meet">']
    # floor grid
    parts.append('<g stroke="var(--grid)" stroke-width="1">')
    for i in range(-8, 9):
        a = iso(i*70, -560, 0); b = iso(i*70, 560, 0)
        parts.append(f'<line x1="{a[0]:.0f}" y1="{a[1]:.0f}" x2="{b[0]:.0f}" y2="{b[1]:.0f}"/>')
        a = iso(-560, i*70, 0); b = iso(560, i*70, 0)
        parts.append(f'<line x1="{a[0]:.0f}" y1="{a[1]:.0f}" x2="{b[0]:.0f}" y2="{b[1]:.0f}"/>')
    parts.append('</g>')
    # soft glow under robot
    parts.append(f'<ellipse cx="{cx}" cy="{cy+40}" rx="200" ry="70" fill="var(--accent)" opacity="0.06"/>')

    body = "#7C8AA0"   # body grey-blue
    body2 = "#5E6B82"
    leg = "#9AA7BC"
    arm = "#8FB4E8"
    grip = "#E8A64C"
    dark = "#3A4354"

    def poly(pts, fill, stroke="rgba(0,0,0,.25)", sw=1.2):
        p = " ".join(f"{x:.0f},{y:.0f}" for x, y in pts)
        return f'<polygon points="{p}" fill="{fill}" stroke="{stroke}" stroke-width="{sw}"/>'
    def box(x,y,z,w,d,h,c1,c2):
        # top, left, right faces
        t=[iso(x,y,z+h),iso(x+w,y,z+h),iso(x+w,y+d,z+h),iso(x,y+d,z+h)]
        l=[iso(x,y+d,z),iso(x+w,y+d,z),iso(x+w,y+d,z+h),iso(x,y+d,z+h)]
        r=[iso(x+w,y,z),iso(x+w,y+d,z),iso(x+w,y+d,z+h),iso(x+w,y,z+h)]
        return poly(t,c1)+poly(l,c2)+poly(r,c2)

    # legs (4) - simple 2-segment
    for (lx,ly) in [(-150,-90),(150,-90),(-150,90),(150,90)]:
        hip=iso(lx,ly,150); knee=iso(lx*1.15,ly*1.25,70); foot=iso(lx*1.2,ly*1.35,0)
        parts.append(f'<line x1="{hip[0]:.0f}" y1="{hip[1]:.0f}" x2="{knee[0]:.0f}" y2="{knee[1]:.0f}" stroke="{leg}" stroke-width="16" stroke-linecap="round"/>')
        parts.append(f'<line x1="{knee[0]:.0f}" y1="{knee[1]:.0f}" x2="{foot[0]:.0f}" y2="{foot[1]:.0f}" stroke="{leg}" stroke-width="13" stroke-linecap="round"/>')
        parts.append(f'<circle cx="{foot[0]:.0f}" cy="{foot[1]:.0f}" r="17" fill="{dark}"/>')
        parts.append(f'<circle cx="{foot[0]:.0f}" cy="{foot[1]:.0f}" r="17" fill="none" stroke="{leg}" stroke-width="2"/>')
        parts.append(f'<circle cx="{hip[0]:.0f}" cy="{hip[1]:.0f}" r="12" fill="{body2}"/>')
        parts.append(f'<circle cx="{knee[0]:.0f}" cy="{knee[1]:.0f}" r="10" fill="{body2}"/>')
    # body
    parts.append(box(-180,-95,140,360,190,85,body,body2))
    # top deck detail
    parts.append(box(-120,-60,225,240,120,14,body2,dark))
    # arm base on body
    parts.append(box(-40,-40,239,80,80,40,body,dark))
    # arm segments (3) going up-forward
    a0=iso(0,0,279); a1=iso(60,-10,400); a2=iso(190,-20,430); a3=iso(300,-25,470)
    for (p,q,w) in [(a0,a1,26),(a1,a2,20),(a2,a3,15)]:
        parts.append(f'<line x1="{p[0]:.0f}" y1="{p[1]:.0f}" x2="{q[0]:.0f}" y2="{q[1]:.0f}" stroke="{arm}" stroke-width="{w}" stroke-linecap="round"/>')
    for p in (a0,a1,a2):
        parts.append(f'<circle cx="{p[0]:.0f}" cy="{p[1]:.0f}" r="13" fill="{body2}"/>')
        parts.append(f'<circle cx="{p[0]:.0f}" cy="{p[1]:.0f}" r="13" fill="none" stroke="{arm}" stroke-width="2"/>')
    # gripper
    parts.append(f'<circle cx="{a3[0]:.0f}" cy="{a3[1]:.0f}" r="15" fill="{grip}"/>')
    parts.append(f'<line x1="{a3[0]:.0f}" y1="{a3[1]:.0f}" x2="{a3[0]+26:.0f}" y2="{a3[1]-8:.0f}" stroke="{grip}" stroke-width="6" stroke-linecap="round"/>')
    parts.append(f'<line x1="{a3[0]:.0f}" y1="{a3[1]:.0f}" x2="{a3[0]+22:.0f}" y2="{a3[1]+12:.0f}" stroke="{grip}" stroke-width="6" stroke-linecap="round"/>')
    # accent light strip on body
    tp=[iso(-150,-96,180),iso(150,-96,180)]
    parts.append(f'<line x1="{tp[0][0]:.0f}" y1="{tp[0][1]:.0f}" x2="{tp[1][0]:.0f}" y2="{tp[1][1]:.0f}" stroke="var(--accent)" stroke-width="3" opacity="0.8"/>')
    parts.append('</svg>')
    return "".join(parts)

def joint_rows():
    data = [("fl_hipx",0.32,70),("fl_hipy",-0.85,38),("fl_knee",1.42,82),
            ("fr_hipx",0.30,68),("fr_hipy",-0.88,36),("fr_knee",1.45,84),
            ("joint1",0.05,52),("joint2",-0.42,30),("joint3",0.91,66),
            ("joint4",0.18,48),("joint5",-0.66,34),("joint6",0.0,50)]
    out=[]
    for name,val,pct in data:
        left = max(0,min(100,pct))
        out.append(f'<div class="joint"><div class="jn">{name}</div>'
                   f'<div class="bar"><i style="left:{left/2:.0f}%;width:{abs(val)*18:.0f}%"></i></div>'
                   f'<div class="jv">{val:+.2f}</div></div>')
    return "".join(out)

def render(theme, icon, out):
    html = (tpl.replace("THEME_CLASS", theme)
               .replace("THEME_ICON", icon)
               .replace("VIEWPORT_SVG", viewport_svg())
               .replace("JOINT_ROWS", joint_rows()))
    f = ROOT / f"_drive_{theme}.html"
    f.write_text(html, encoding="utf-8")
    subprocess.run(["google-chrome","--headless","--disable-gpu","--no-sandbox",
                    "--hide-scrollbars","--force-device-scale-factor=1",
                    f"--window-size=1920,880", f"--screenshot={ROOT/out}",
                    f"file://{f}"], check=True,
                   stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    print("rendered", out)

render("dark", "☀", "drive-dark.png")
render("light", "☾", "drive-light.png")
