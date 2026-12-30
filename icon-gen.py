#!/usr/bin/env python3
"""Tela icon/banner generator (v0.1.3): full-bleed globe + compass needle.

Reads instantly as a browser (globe/compass language), fills the whole
canvas, no play triangle. Renders:
  ~/workspace/your_files/tela-icon.png    (1024 preview)
  ~/workspace/your_files/tela-banner.png  (640x360 preview)
  app/src/main/res/drawable/banner.png    (640x360 leanback banner)
  app/src/main/res/mipmap-*/ic_launcher*.png (legacy sizes)
The adaptive-icon vectors in res/drawable/ic_launcher_*.xml mirror this
design; keep them in sync if this changes.
"""
import math
import os

from PIL import Image, ImageDraw, ImageFont

ROOT = os.path.dirname(os.path.abspath(__file__))
YOUR = os.path.expanduser("~/workspace/your_files")

INK = (7, 9, 15)
VIOLET = (139, 124, 255)
BLUE = (56, 189, 248)
IVORY = (242, 244, 248)


def lerp(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))


def gradient(size, stops):
    """Diagonal gradient. stops: [(pos, rgb), ...]"""
    w, h = size
    small = (min(w, 96), min(h, 96))
    img = Image.new("RGB", small)
    px = img.load()
    for y in range(small[1]):
        for x in range(small[0]):
            t = (x / max(small[0] - 1, 1) * 0.65 + y / max(small[1] - 1, 1) * 0.35)
            for (p0, c0), (p1, c1) in zip(stops, stops[1:]):
                if p0 <= t <= p1:
                    px[x, y] = lerp(c0, c1, (t - p0) / max(p1 - p0, 1e-6))
                    break
            else:
                px[x, y] = stops[-1][1]
    return img.resize(size, Image.BILINEAR)


def draw_globe(img, cx, cy, r, tick_ring=True):
    """Globe with lat/long grid + compass needle, centred cx,cy radius r."""
    d = ImageDraw.Draw(img, "RGBA")
    # Globe body: violet (top-left) to blue (bottom-right).
    body = gradient((int(r * 2), int(r * 2)),
                    [(0.0, (109, 88, 246)), (0.55, (79, 110, 247)),
                     (1.0, (28, 143, 220))])
    mask = Image.new("L", body.size, 0)
    ImageDraw.Draw(mask).ellipse([0, 0, body.width - 1, body.height - 1],
                                 fill=255)
    img.paste(body, (int(cx - r), int(cy - r)), mask)
    d = ImageDraw.Draw(img, "RGBA")

    # Grid, clipped to the globe.
    grid = Image.new("RGBA", img.size, (0, 0, 0, 0))
    g = ImageDraw.Draw(grid)
    lw = max(2, int(r * 0.028))
    line = IVORY + (215,)
    # Meridians (vertical ellipses).
    for frac in (0.0, 0.45, 0.82):
        rx = r * frac
        g.ellipse([cx - rx, cy - r, cx + rx, cy + r], outline=line, width=lw)
    # Parallels (horizontal ellipses) + equator.
    for off, ry_frac in ((0.0, 0.30), (-0.52, 0.20), (0.52, 0.20)):
        oy = cy + off * r
        rx = r * math.sqrt(max(0.0, 1 - off * off))
        ry = r * ry_frac
        g.ellipse([cx - rx, oy - ry, cx + rx, oy + ry], outline=line,
                  width=lw)
    # Rim.
    g.ellipse([cx - r, cy - r, cx + r, cy + r], outline=IVORY + (255,),
              width=max(3, int(r * 0.04)))
    clip = Image.new("L", img.size, 0)
    ImageDraw.Draw(clip).ellipse([cx - r, cy - r, cx + r, cy + r], fill=255)
    img.paste(Image.alpha_composite(img.convert("RGBA"), grid).convert("RGB"),
              (0, 0), clip)
    d = ImageDraw.Draw(img, "RGBA")

    # Compass tick ring just outside the globe.
    if tick_ring:
        for i in range(36):
            ang = math.radians(i * 10)
            major = i % 9 == 0
            r0 = r * 1.07
            r1 = r * (1.17 if major else 1.12)
            d.line([cx + r0 * math.cos(ang), cy + r0 * math.sin(ang),
                    cx + r1 * math.cos(ang), cy + r1 * math.sin(ang)],
                   fill=IVORY + (235 if major else 150,),
                   width=max(2, int(r * (0.035 if major else 0.02))))

    # Compass needle: long ivory/violet point NE, shorter blue point SW.
    def needle(angle_deg, length, half_width, fill, edge):
        a = math.radians(angle_deg)
        tip = (cx + length * math.cos(a), cy + length * math.sin(a))
        perp = a + math.pi / 2
        p1 = (cx + half_width * math.cos(perp),
              cy + half_width * math.sin(perp))
        p2 = (cx - half_width * math.cos(perp),
              cy - half_width * math.sin(perp))
        d.polygon([tip, p1, p2], fill=fill, outline=edge)
    needle(135, r * 0.55, r * 0.125, (30, 90, 180, 255), IVORY + (255,))
    needle(-45, r * 0.74, r * 0.145, IVORY + (255,), (91, 70, 220, 255))
    # Hub.
    hr = r * 0.13
    d.ellipse([cx - hr, cy - hr, cx + hr, cy + hr], fill=INK + (255,),
              outline=IVORY + (255,), width=max(3, int(r * 0.035)))
    hr2 = r * 0.045
    d.ellipse([cx - hr2, cy - hr2, cx + hr2, cy + hr2], fill=IVORY + (255,))
    return img


def icon(size):
    img = gradient((size, size),
                   [(0.0, (20, 27, 56)), (0.55, (11, 15, 34)),
                    (1.0, INK)])
    # Globe fills ~80% of the canvas: full-size, not a floating glyph.
    return draw_globe(img, size / 2, size / 2, size * 0.40)


def banner():
    w, h = 640, 360
    img = gradient((w, h),
                   [(0.0, (20, 27, 56)), (0.55, (11, 15, 34)),
                    (1.0, INK)])
    img = draw_globe(img, 168, h / 2, 128)
    d = ImageDraw.Draw(img)
    font_path = os.path.join(ROOT, "app/src/main/res/font/inter_bold.ttf")
    med_path = os.path.join(ROOT, "app/src/main/res/font/inter_medium.ttf")
    title = ImageFont.truetype(font_path, 92)
    sub = ImageFont.truetype(med_path, 27)
    d.text((332, 118), "Tela", font=title, fill=IVORY)
    d.text((336, 228), "A quiet browser\nfor Android TV", font=sub,
           fill=(148, 163, 184), spacing=6)
    return img


def main():
    os.makedirs(YOUR, exist_ok=True)
    icon(1024).save(os.path.join(YOUR, "tela-icon.png"))
    b = banner()
    b.save(os.path.join(YOUR, "tela-banner.png"))
    b.save(os.path.join(ROOT, "app/src/main/res/drawable/banner.png"))
    for dpi, size in (("mdpi", 48), ("hdpi", 72), ("xhdpi", 96),
                      ("xxhdpi", 144), ("xxxhdpi", 192)):
        folder = os.path.join(ROOT, f"app/src/main/res/mipmap-{dpi}")
        os.makedirs(folder, exist_ok=True)
        sq = icon(size * 4).resize((size, size), Image.LANCZOS)
        sq.save(os.path.join(folder, "ic_launcher.png"))
        # Round variant: circular mask, transparent corners.
        rnd = sq.convert("RGBA")
        mask = Image.new("L", (size * 4, size * 4), 0)
        ImageDraw.Draw(mask).ellipse([0, 0, size * 4 - 1, size * 4 - 1],
                                     fill=255)
        big = icon(size * 4).convert("RGBA")
        big.putalpha(mask)
        big.resize((size, size), Image.LANCZOS).save(
            os.path.join(folder, "ic_launcher_round.png"))
    print("icon/banner written")


if __name__ == "__main__":
    main()
