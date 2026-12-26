"""Сборка ролика: подписи шагов и отметки нажатий. python compose.py <папка с raw.mp4> <итог.mp4>"""
import json, subprocess, sys
from PIL import Image, ImageDraw, ImageFont
D, OUT = sys.argv[1], sys.argv[2]
ev = json.load(open(D + "/events.json", encoding="utf8")); end = ev[-1]["t"]
W, H, PH = 1080, 1920, 1600; PW = round(PH * 1080 / 2424 / 2) * 2; X, Y = (W - PW) // 2, 240; K = PH / 2424
font = lambda n, s: ImageFont.truetype(f"C:/Windows/Fonts/{n}.ttf", s)
# рамка поверх экрана: скруглённые углы и подпись внизу
f = Image.new("RGBA", (W * 2, H * 2), "#0F2A4A"); m = Image.new("L", f.size, 255)
ImageDraw.Draw(m).rounded_rectangle((X * 2, Y * 2, (X + PW) * 2 - 1, (Y + PH) * 2 - 1), 72, fill=0); f.putalpha(m); f = f.resize((W, H), Image.LANCZOS)
ImageDraw.Draw(f).text((W / 2, 1880), "Учебный пример, данные вымышленные", font=font("segoeui", 28), fill="#9FB0C6", anchor="mm"); f.save(D + "/frame.png")
steps = [e for e in ev if e["kind"] == "step"]; taps = [e for e in ev if e["kind"] == "tap"]
r = Image.new("RGBA", (320, 320)); d = ImageDraw.Draw(r); d.ellipse((12, 12, 308, 308), fill=(240, 115, 26, 110), outline=(240, 115, 26, 255), width=14); r.resize((80, 80), Image.LANCZOS).save(D + "/tap.png")
inp, flt = ["-i", D + "/raw.mp4", "-i", D + "/frame.png", "-i", D + "/tap.png"], [f"[0:v]fps=30,scale={PW}:{PH}:flags=lanczos,tpad=stop_mode=clone:stop_duration=15,pad={W}:{H}:{X}:{Y}:color=0x0F2A4A[a]", f"[2:v]split={len(taps)}" + "".join(f"[c{i}]" for i in range(len(taps)))]
cur = "a"
for i, e in enumerate(taps):
    flt.append(f"[{cur}][c{i}]overlay={X + e['x'] * K - 40:.0f}:{Y + e['y'] * K - 40:.0f}:enable='between(t,{e['t'] - .25:.2f},{e['t'] + .35:.2f})'[t{i}]"); cur = f"t{i}"
flt.append(f"[{cur}][1:v]overlay[f]"); cur = "f"
for i, e in enumerate(steps):
    c = Image.new("RGBA", (W, 200)); d = ImageDraw.Draw(c); lines, line = [], ""; F = font("segoeuib", 50)
    for w in e["text"].split():
        if d.textlength(line + " " + w, F) > W - 100: lines.append(line); line = w
        else: line = (line + " " + w).strip()
    lines.append(line)
    d.multiline_text((W / 2, 110), "\n".join(lines), font=F, fill="white", anchor="mm", align="center", spacing=8); c.save(f"{D}/s{i}.png"); inp += ["-i", f"{D}/s{i}.png"]
    a, b = 0 if i == 0 else e["t"], steps[i + 1]["t"] if i + 1 < len(steps) else 999
    flt.append(f"[{cur}][{3 + i}:v]overlay=0:20:enable='gte(t,{a})*lt(t,{b})'[s{i}]"); cur = f"s{i}"
subprocess.run(["ffmpeg", "-v", "error", "-y", *inp, "-filter_complex", ";".join(flt), "-map", f"[{cur}]", "-t", str(end), "-c:v", "libx264", "-crf", "20", "-preset", "medium", "-pix_fmt", "yuv420p", "-movflags", "+faststart", OUT], check=True)
