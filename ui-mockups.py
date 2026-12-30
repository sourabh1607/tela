#!/usr/bin/env python3
"""Faithful UI mockups rendered from Tela's actual layout code (colors, dp
sizes, text) — v0.1.1 redesign. Not device screenshots — no TV/emulator
available here. Scale: 1920x1080, density 2.0 (typical 1080p Android TV),
so 1dp = 2px."""
from PIL import Image, ImageDraw, ImageFont, ImageFilter

W, H = 1920, 1080
BG = (11, 15, 20)
ACCENT = (255, 122, 69)
GREEN = (126, 226, 160)
MUTED = (138, 151, 165)
CARD = (20, 29, 39)
CARD_FOCUS = (29, 42, 56)
BORDER = (34, 48, 63)
LABEL = (199, 208, 217)
TEXT = (230, 236, 242)
GRADIENTS = [((255, 138, 92), (228, 87, 46)), ((76, 201, 240), (46, 134, 171)),
             ((126, 226, 160), (63, 164, 106)), ((183, 156, 237), (124, 92, 191)),
             ((242, 139, 180), (201, 79, 124)), ((94, 212, 197), (42, 157, 143))]
REG = "/usr/share/fonts/truetype/noto/NotoSans-Regular.ttf"
LIGHT = "/usr/share/fonts/truetype/noto/NotoSans-Light.ttf"
MED = "/usr/share/fonts/truetype/noto/NotoSans-Medium.ttf"
DEJA = "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf"

def font(size, style="reg"):
    return ImageFont.truetype({"reg": REG, "light": LIGHT, "med": MED}[style], size)

def rr(d, box, radius, fill, outline=None, width=1):
    d.rounded_rectangle(box, radius=radius, fill=fill, outline=outline, width=width)

def text(d, xy, s, size, color, style="reg", anchor="la"):
    if any(c in s for c in "☰▶◀▲‹"):
        d.text(xy, s, font=ImageFont.truetype(DEJA, size), fill=color, anchor=anchor)
    else:
        d.text(xy, s, font=font(size, style), fill=color, anchor=anchor)

def pill(d, cx, cy, label, fill, color, size=26, pad=28):
    w = d.textlength(label, font=font(size, "med")) + pad * 2
    h = size + 24
    rr(d, (cx - w / 2, cy - h / 2, cx + w / 2, cy + h / 2), h // 2, fill)
    text(d, (cx, cy), label, size, color, "med", "mm")
    return w

def key_chip(d, x, cy, key, action):
    kw = d.textlength(key, font=font(24, "med")) + 40
    rr(d, (x, cy - 24, x + kw, cy + 24), 16, CARD_FOCUS, (51, 70, 92), 2)
    text(d, (x + kw / 2, cy), key, 24, TEXT, "med", "mm")
    text(d, (x + kw + 16, cy), action, 26, MUTED, anchor="lm")
    return x + kw + 16 + d.textlength(action, font=font(26)) + 40

def home_bg():
    img = Image.new("RGB", (W, H), BG)
    # diagonal base gradient + radial glows (drawn, like GlowView)
    glow = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    for i in range(60, 0, -1):
        r = i * 26
        gd.ellipse((1570 - r, -270 - r, 1570 + r, -270 + r),
                   fill=(255, 122, 69, int(30 * (1 - i / 60))))
        gd.ellipse((150 - r, 1240 - r, 150 + r, 1240 + r),
                   fill=(46, 134, 171, int(24 * (1 - i / 60))))
    glow = glow.filter(ImageFilter.GaussianBlur(90))
    img.paste(Image.alpha_composite(img.convert("RGBA"), glow).convert("RGB"), (0, 0))
    return img

# ---------- 1. Homepage ----------
img = home_bg()
d = ImageDraw.Draw(img)
x = 128
text(d, (x, 72), "Tela", 60, (255, 255, 255), "light")
text(d, (x + d.textlength("Tela", font=font(60, "light")), 72), ".", 60, ACCENT, "light")
pill(d, W - 128 - 250, 104, "Shield on", (20, 48, 31), GREEN)
text(d, (W - 128, 104), "10:42 PM", 32, MUTED, anchor="rm")
text(d, (W // 2, 226), "What do you want to watch?", 72, (255, 255, 255), "light", "ma")
sy = 346
rr(d, (348, sy, W - 348, sy + 124), 62, CARD_FOCUS, ACCENT, 4)   # focused search pill
d.ellipse((404, sy + 38, 452, sy + 86), outline=MUTED, width=5)
d.line((446, sy + 80, 466, sy + 100), fill=MUTED, width=6)
text(d, (500, sy + 62), "Search Google or type an address", 40, MUTED, anchor="lm")
by = sy + 124 + 60
text(d, (x, by), "B O O K M A R K S", 26, MUTED, "med")
text(d, (W - 128, by), "Long-press a card to remove", 26, (94, 107, 120), anchor="ra")
bookmarks = [("YouTube", "youtube.com"), ("Google", "google.com"),
             ("Twitch", "twitch.tv"), ("Wikipedia", "en.wikipedia.org"),
             ("BBC", "bbc.com"), ("GitHub", "github.com")]
tile_w, tile_h, ty = 252, 272, by + 62
for i, (name, domain) in enumerate(bookmarks):
    tx = x + 12 + i * (tile_w + 24)
    rr(d, (tx, ty, tx + tile_w, ty + tile_h), 36, CARD, BORDER, 2)
    cx, cy = tx + tile_w // 2, ty + 40 + 58
    for yy in range(cy - 58, cy + 58):
        t = (yy - (cy - 58)) / 116
        col = tuple(int(GRADIENTS[i][0][k] + (GRADIENTS[i][1][k] - GRADIENTS[i][0][k]) * t)
                    for k in range(3))
        half = int((58 ** 2 - (yy - cy) ** 2) ** 0.5)
        d.line((cx - half, yy, cx + half, yy), fill=col)
    text(d, (cx, cy), name[0], 52, (255, 255, 255), "med", "mm")
    text(d, (cx, ty + 40 + 116 + 24), name, 32, TEXT, anchor="ma")
    text(d, (cx, ty + 40 + 116 + 70), domain, 24, MUTED, anchor="ma")
ay = ty + tile_h + 24
rr(d, (x + 12, ay, x + 12 + tile_w, ay + tile_h), 36, (16, 24, 33))
for i in range(0, tile_w, 22):  # dashed border
    d.line((x + 12 + i, ay, min(x + 24 + i, x + 12 + tile_w), ay), fill=(51, 70, 92), width=2)
    d.line((x + 12 + i, ay + tile_h, min(x + 24 + i, x + 12 + tile_w), ay + tile_h),
           fill=(51, 70, 92), width=2)
cx, cy = x + 12 + tile_w // 2, ay + 40 + 58
d.ellipse((cx - 58, cy - 58, cx + 58, cy + 58), fill=CARD_FOCUS)
text(d, (cx, cy), "+", 60, MUTED, anchor="mm")
text(d, (cx, ay + 40 + 116 + 24), "Add", 32, MUTED, anchor="ma")
text(d, (cx, ay + 40 + 116 + 70), "new bookmark", 24, (94, 107, 120), anchor="ma")
# hint chips, centred
chips = [("Menu", "browser menu"), ("OK hold", "cursor mode"), ("Back", "go back")]
total = sum(d.textlength(k, font=font(24, "med")) + 40 + 16 +
            d.textlength(a, font=font(26)) + 40 for k, a in chips) - 40
hx = (W - total) / 2
for k, a in chips:
    hx = key_chip(d, hx, H - 56, k, a)
img.save("/home/hatch/workspace/your_files/tela-ui-home.png")

# ---------- 2. Browsing (floating bar + play chip over a web page) ----------
img = Image.new("RGB", (W, H), (245, 246, 248))
d = ImageDraw.Draw(img)
rr(d, (240, 260, 1680, 780), 16, (30, 34, 44))
d.polygon([(900, 450), (900, 590), (1020, 520)], fill=(255, 255, 255))
text(d, (240, 820), "Some video page on the open web", 44, (25, 28, 34))
text(d, (240, 888), "The page owns the full screen. Tela's bar floats and auto-hides; "
                    "the chip appears when a stream is detected.", 30, (95, 102, 112))
# floating pill bar
bar = Image.new("RGBA", (W - 112, 104), (0, 0, 0, 0))
bd = ImageDraw.Draw(bar)
bd.rounded_rectangle((0, 0, W - 112, 104), radius=44, fill=(20, 29, 39, 230),
                    outline=(42, 58, 77, 255), width=2)
img.paste(bar, (56, 40), bar)
d = ImageDraw.Draw(img)
def bar_btn(bx, label, w, fill=CARD, color=TEXT, outline=BORDER):
    rr(d, (bx, 56, bx + w, 128), 36, fill, outline, 2)
    text(d, (bx + w // 2, 92), label, 30, color, anchor="mm")
    return bx + w + 16
bx = bar_btn(76, "‹ Back", 180)
rr(d, (bx, 56, 1120, 128), 36, CARD, BORDER, 2)
text(d, (bx + 36, 92), "https://example.com/watch?v=…", 30, LABEL, anchor="lm")
bx = bar_btn(1136, "Shield on", 230, (20, 48, 31), GREEN, (20, 48, 31))
bx = bar_btn(bx, "Tabs (2)", 190)
bar_btn(bx, "☰ Menu", 200)
# stream chip with shadow
chip_w, chip_h = 440, 92
cx0, cy0 = (W - chip_w) // 2, H - 80 - chip_h
rr(d, (cx0, cy0 + 8, cx0 + chip_w, cy0 + chip_h + 8), 46, (0, 0, 0))
rr(d, (cx0, cy0, cx0 + chip_w, cy0 + chip_h), 46, ACCENT)
text(d, (W // 2, cy0 + chip_h // 2), "▶  Play in player · HLS", 32, (26, 14, 6), "med", "mm")
# cursor ring
d.ellipse((1462, 302, 1526, 366), fill=(0, 0, 0))
d.ellipse((1460, 300, 1524, 364), outline=ACCENT, width=6)
d.ellipse((1468, 308, 1516, 356), outline=(255, 255, 255), width=2)
d.ellipse((1486, 326, 1498, 338), fill=(255, 255, 255))
img.save("/home/hatch/workspace/your_files/tela-ui-browsing.png")

# ---------- 3. Native player overlay ----------
img = Image.new("RGB", (W, H), (8, 10, 16))
d = ImageDraw.Draw(img)
for i in range(H):
    t = i / H
    d.line([(0, i), (W, i)], fill=(int(18 + 40 * t), int(26 + 30 * t), int(48 + 20 * t)))
d.ellipse((1380, 140, 1560, 320), fill=(233, 196, 106))
scrim = Image.new("RGBA", (W, 430), (0, 0, 0, 0))
sd = ImageDraw.Draw(scrim)
for i in range(430):
    sd.line([(0, i), (W, i)], fill=(0, 0, 0, int(235 * (i / 430) ** 1.4)))
img.paste(scrim, (0, H - 430), scrim)
d = ImageDraw.Draw(img)
text(d, (96, H - 300), "The stream you were watching", 48, (255, 255, 255), "light")
pill(d, W - 96 - 70, H - 272, "1080p", ACCENT, (26, 14, 6))
rr(d, (96, H - 196, W - 96, H - 184), 6, (255, 255, 255))
# translucent track: redraw dimmer
rr(d, (96, H - 196, W - 96, H - 184), 6, (110, 112, 118))
prog_x = 96 + int((W - 192) * 0.42)
rr(d, (96, H - 196, prog_x, H - 184), 6, ACCENT)
d.ellipse((prog_x - 16, H - 206, prog_x + 16, H - 174), fill=ACCENT,
          outline=(255, 255, 255), width=4)
text(d, (96, H - 148), "42:17  /  1:40:05   ·   57:48 left", 30, LABEL)
hx = 96
for k, a in [("OK", "play / pause"), ("◀ ▶", "seek 10s"),
             ("▲", "quality · audio · subtitles"), ("Back", "exit")]:
    hx = key_chip(d, hx, H - 70, k, a)
img.save("/home/hatch/workspace/your_files/tela-ui-player.png")

# ---------- 4. Settings side panel over browsing ----------
img = Image.new("RGB", (W, H), (245, 246, 248))
d = ImageDraw.Draw(img)
rr(d, (240, 260, 1400, 780), 16, (30, 34, 44))
text(d, (240, 820), "Some video page on the open web", 44, (25, 28, 34))
dim = Image.new("RGBA", (W, H), (0, 0, 0, 153))
img.paste(dim, (0, 0), dim)
d = ImageDraw.Draw(img)
px = W - 880
d.rounded_rectangle((px, 0, W + 48, H), radius=48, fill=(16, 24, 34),
                    outline=(38, 54, 74), width=2)
text(d, (px + 60, 64), "Settings", 48, (255, 255, 255), "light")
text(d, (px + 60, 132), "81,046 filter rules · bundled lists", 28, MUTED)
rows = [("Ad blocking (shield)", "On"), ("Search engine", "Google"),
        ("Desktop sites by default", "On"), ("Video quality cap", "1080p"),
        ("Player diagnostics overlay", "Off"), ("Filter lists", "Update"),
        ("Clear browsing data", None), ("About Tela", "0.1.1")]
ry = 196
for i, (label, value) in enumerate(rows):
    focused = i == 0
    rr(d, (px + 60, ry, W - 60, ry + 88), 28,
       (36, 52, 74) if focused else (22, 32, 44),
       ACCENT if focused else None, 4 if focused else 1)
    text(d, (px + 96, ry + 44), label, 32, TEXT, anchor="lm")
    if value:
        fill, color = ((20, 48, 31), GREEN) if value == "On" else \
            ((51, 26, 26), (242, 139, 130)) if value == "Off" else \
            (CARD_FOCUS, LABEL)
        w = d.textlength(value, font=font(26, "med")) + 56
        pill(d, W - 60 - 28 - w / 2, ry + 44, value, fill, color)
    ry += 104
key_chip(d, px + 60, H - 56, "Back", "close")
img.save("/home/hatch/workspace/your_files/tela-ui-panel.png")
print("done")
