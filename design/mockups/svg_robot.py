def robot_svg(view_w=1080, view_h=700, cx=540, cy=470, scale=1.0):
    def iso(x, y, z):
        return (cx + (x - y) * 0.86 * scale, cy + (x + y) * 0.42 * scale - z * scale)
    P = [f'<svg width="100%" height="100%" viewBox="0 0 {view_w} {view_h}" preserveAspectRatio="xMidYMid meet">']
    P.append('<g stroke="var(--grid)" stroke-width="1">')
    for i in range(-8, 9):
        a = iso(i*70, -560, 0); b = iso(i*70, 560, 0)
        P.append(f'<line x1="{a[0]:.0f}" y1="{a[1]:.0f}" x2="{b[0]:.0f}" y2="{b[1]:.0f}"/>')
        a = iso(-560, i*70, 0); b = iso(560, i*70, 0)
        P.append(f'<line x1="{a[0]:.0f}" y1="{a[1]:.0f}" x2="{b[0]:.0f}" y2="{b[1]:.0f}"/>')
    P.append('</g>')
    P.append(f'<ellipse cx="{cx}" cy="{cy+40*scale}" rx="{200*scale}" ry="{70*scale}" fill="var(--accent)" opacity="0.06"/>')
    body, body2, leg, arm, grip, dark = "#7C8AA0", "#5E6B82", "#9AA7BC", "#8FB4E8", "#E8A64C", "#3A4354"
    def poly(pts, fill, stroke="rgba(0,0,0,.25)", sw=1.2):
        p = " ".join(f"{x:.0f},{y:.0f}" for x, y in pts)
        return f'<polygon points="{p}" fill="{fill}" stroke="{stroke}" stroke-width="{sw}"/>'
    def box(x,y,z,w,d,h,c1,c2):
        t=[iso(x,y,z+h),iso(x+w,y,z+h),iso(x+w,y+d,z+h),iso(x,y+d,z+h)]
        l=[iso(x,y+d,z),iso(x+w,y+d,z),iso(x+w,y+d,z+h),iso(x,y+d,z+h)]
        r=[iso(x+w,y,z),iso(x+w,y+d,z),iso(x+w,y+d,z+h),iso(x+w,y,z+h)]
        return poly(t,c1)+poly(l,c2)+poly(r,c2)
    for (lx,ly) in [(-150,-90),(150,-90),(-150,90),(150,90)]:
        hip=iso(lx,ly,150); knee=iso(lx*1.15,ly*1.25,70); foot=iso(lx*1.2,ly*1.35,0)
        P.append(f'<line x1="{hip[0]:.0f}" y1="{hip[1]:.0f}" x2="{knee[0]:.0f}" y2="{knee[1]:.0f}" stroke="{leg}" stroke-width="{16*scale}" stroke-linecap="round"/>')
        P.append(f'<line x1="{knee[0]:.0f}" y1="{knee[1]:.0f}" x2="{foot[0]:.0f}" y2="{foot[1]:.0f}" stroke="{leg}" stroke-width="{13*scale}" stroke-linecap="round"/>')
        P.append(f'<circle cx="{foot[0]:.0f}" cy="{foot[1]:.0f}" r="{17*scale}" fill="{dark}"/>')
        P.append(f'<circle cx="{foot[0]:.0f}" cy="{foot[1]:.0f}" r="{17*scale}" fill="none" stroke="{leg}" stroke-width="2"/>')
        P.append(f'<circle cx="{hip[0]:.0f}" cy="{hip[1]:.0f}" r="{12*scale}" fill="{body2}"/>')
        P.append(f'<circle cx="{knee[0]:.0f}" cy="{knee[1]:.0f}" r="{10*scale}" fill="{body2}"/>')
    P.append(box(-180,-95,140,360,190,85,body,body2))
    P.append(box(-120,-60,225,240,120,14,body2,dark))
    P.append(box(-40,-40,239,80,80,40,body,dark))
    a0=iso(0,0,279); a1=iso(60,-10,400); a2=iso(190,-20,430); a3=iso(300,-25,470)
    for (p,q,w) in [(a0,a1,26),(a1,a2,20),(a2,a3,15)]:
        P.append(f'<line x1="{p[0]:.0f}" y1="{p[1]:.0f}" x2="{q[0]:.0f}" y2="{q[1]:.0f}" stroke="{arm}" stroke-width="{w*scale}" stroke-linecap="round"/>')
    for p in (a0,a1,a2):
        P.append(f'<circle cx="{p[0]:.0f}" cy="{p[1]:.0f}" r="{13*scale}" fill="{body2}"/>')
        P.append(f'<circle cx="{p[0]:.0f}" cy="{p[1]:.0f}" r="{13*scale}" fill="none" stroke="{arm}" stroke-width="2"/>')
    P.append(f'<circle cx="{a3[0]:.0f}" cy="{a3[1]:.0f}" r="{15*scale}" fill="{grip}"/>')
    P.append(f'<line x1="{a3[0]:.0f}" y1="{a3[1]:.0f}" x2="{a3[0]+26*scale:.0f}" y2="{a3[1]-8*scale:.0f}" stroke="{grip}" stroke-width="{6*scale}" stroke-linecap="round"/>')
    P.append(f'<line x1="{a3[0]:.0f}" y1="{a3[1]:.0f}" x2="{a3[0]+22*scale:.0f}" y2="{a3[1]+12*scale:.0f}" stroke="{grip}" stroke-width="{6*scale}" stroke-linecap="round"/>')
    tp=[iso(-150,-96,180),iso(150,-96,180)]
    P.append(f'<line x1="{tp[0][0]:.0f}" y1="{tp[0][1]:.0f}" x2="{tp[1][0]:.0f}" y2="{tp[1][1]:.0f}" stroke="var(--accent)" stroke-width="3" opacity="0.8"/>')
    P.append('</svg>')
    return "".join(P)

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


def joint_rows_2col():
    data = [("fl_hipx",0.32,70),("fl_hipy",-0.85,38),("fl_knee",1.42,82),("fl_wheel",0.12,55),
            ("fr_hipx",0.30,68),("fr_hipy",-0.88,36),("fr_knee",1.45,84),("fr_wheel",-0.08,48),
            ("hl_hipx",0.28,66),("hl_hipy",-0.80,40),("hl_knee",1.38,80),("hl_wheel",0.05,52),
            ("hr_hipx",0.31,69),("hr_hipy",-0.83,39),("hr_knee",1.40,81),("hr_wheel",0.02,50),
            ("joint1",0.05,52),("joint2",-0.42,30),("joint3",0.91,66),("joint4",0.18,48),
            ("joint5",-0.66,34),("joint6",0.0,50),("joint7",0.22,58),("joint8",-0.15,44)]
    def cell(name,val,pct):
        left = max(0,min(100,pct))
        return (f'<div class="joint"><div class="jn">{name}</div>'
                f'<div class="bar"><i style="left:{left/2:.0f}%;width:{abs(val)*16:.0f}%"></i></div>'
                f'<div class="jv">{val:+.2f}</div></div>')
    left = "".join(cell(*d) for d in data[:12])
    right = "".join(cell(*d) for d in data[12:])
    return (f'<div style="display:grid;grid-template-columns:1fr 1fr;gap:7px 18px">{left}{right}</div>')
