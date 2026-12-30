#!/usr/bin/env python3
"""Render Tela UI mockups (1920x1080) matching the v0.1.2 layout code.
Mockups, not screenshots: same palette, Inter type, spacing and content as
MainActivity/PlayerController, drawn with PIL. Favicons in /tmp/tela-assets
(s2-*.png) are used when present, letter wells otherwise.
"""
from PIL import Image, ImageDraw, ImageFont, ImageFilter
import pathlib

HOME = pathlib.Path.home()
FD = HOME / "workspace/tv-browser/app/src/main/res/font"
OUT = HOME / "workspace/your_files"
W, H = 1920, 1080
INK1, INK2 = (14, 20, 48), (5, 7, 13)
IVORY, MUTED, SLATE = (242, 244, 248), (148, 163, 184), (100, 116, 139)
VIOLET, BLUE, GREEN = (139, 124, 255), (56, 189, 248), (126, 226, 160)
CARD, CARD_F, LINE = (18, 24, 38), (27, 35, 64), (35, 44, 71)

def F(name, size): return ImageFont.truetype(str(FD / name), size)
def lerp(a, b, t): return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))

def bg():
    img = Image.new("RGB", (W, H))
    px = img.load()
    for y in range(H):
        for x in range(0, W, 4):
            c = lerp(INK1, INK2, (x / W + y / H) / 2)
            for dx in range(4): px[x + dx, y] = c
    img = img.convert("RGBA")
    glow = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    gd.ellipse([W - 700, -420, W + 300, 480], fill=(139, 124, 255, 42))
    gd.ellipse([-420, H - 380, 520, H + 420], fill=(56, 189, 248, 30))
    return Image.alpha_composite(img, glow.filter(ImageFilter.GaussianBlur(140)))

def rr(d, box, r, fill, outline=None, width=1):
    d.rounded_rectangle(box, radius=r, fill=fill, outline=outline, width=width)

def pill(d, x, y, text, fill, color, font_size=25):
    f = F("inter_medium.ttf", font_size)
    w = d.textlength(text, font=f) + 44
    rr(d, [x, y, x + w, y + 46], 23, fill)
    d.text((x + 22, y + 8), text, font=f, fill=color)
    return w

def key_chip(d, x, y, key, action):
    f, fa = F("inter_medium.ttf", 23), F("inter_regular.ttf", 24)
    w = d.textlength(key, font=f) + 36
    rr(d, [x, y, x + w, y + 42], 12, (27, 35, 64), LINE, 2)
    d.text((x + 18, y + 7), key, font=f, fill=IVORY)
    d.text((x + w + 16, y + 7), action, font=fa, fill=MUTED)
    return w + 16 + d.textlength(action, font=fa) + 44

BOOKMARKS = [
    ("YouTube", "youtube.com", (59, 46, 122), (36, 27, 77)),
    ("Google", "google.com", (20, 69, 107), (12, 42, 68)),
    ("Twitch", "twitch.tv", (15, 81, 50), (9, 51, 31)),
    ("Wikipedia", "en.wikipedia.org", (91, 33, 182), (59, 20, 120)),
    ("BBC", "bbc.com", (131, 24, 67), (80, 15, 42)),
    ("GitHub", "github.com", (17, 94, 89), (10, 58, 55)),
]

def card(img, x, y, w, h, title, domain, c1, c2, focused=False, add=False):
    d = ImageDraw.Draw(img)
    rr(d, [x, y, x + w, y + h], 36, CARD_F if focused else CARD,
       VIOLET if focused else LINE, 4 if focused else 2)
    well = 108
    wx, wy = x + 34, y + (h - well) // 2
    grad = Image.new("RGB", (well, well))
    gp = grad.load()
    for yy in range(well):
        for xx in range(well): gp[xx, yy] = lerp(c1, c2, (xx + yy) / (2 * well))
    mask = Image.new("L", (well, well), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, well, well], radius=28, fill=255)
    img.paste(grad, (wx, wy), mask)
    fav = pathlib.Path(f"/tmp/tela-assets/s2-{domain}.png")
    if fav.exists() and not add:
        icon = Image.open(fav).convert("RGBA").resize((76, 76), Image.LANCZOS)
        img.paste(icon, (wx + 16, wy + 16), icon)
    else:
        letter = "+" if add else title[0]
        f = F("inter_semibold.ttf", 52)
        tw = d.textlength(letter, font=f)
        d.text((wx + (well - tw) / 2, wy + 24), letter, font=f, fill=IVORY)
    d.text((wx + well + 32, y + h / 2 - 46), title,
           font=F("inter_medium.ttf", 34), fill=IVORY)
    d.text((wx + well + 32, y + h / 2 + 4), domain,
           font=F("inter_regular.ttf", 25), fill=MUTED)

def home():
    img = bg(); d = ImageDraw.Draw(img)
    d.text((128, 62), "Tela", font=F("inter_bold.ttf", 58), fill=IVORY)
    tw = d.textlength("Tela", font=F("inter_bold.ttf", 58))
    d.text((128 + tw + 2, 62), ".", font=F("inter_bold.ttf", 58), fill=BLUE)
    clock = "Tue 29 Dec  ·  11:42 PM"
    cw = d.textlength(clock, font=F("inter_medium.ttf", 29))
    pill(d, W - 128 - cw - 300, 72, "Shield on", (20, 48, 31), GREEN, 25)
    d.text((W - 128 - cw, 80), clock, font=F("inter_medium.ttf", 29), fill=MUTED)
    head = "What do you want to watch?"
    f = F("inter_semibold.ttf", 66)
    d.text(((W - d.textlength(head, font=f)) / 2, 196), head, font=f, fill=IVORY)
    # search pill, focused
    sx, sy, sw, sh = 348, 316, W - 696, 104
    rr(d, [sx, sy, sx + sw, sy + sh], 52, CARD_F, VIOLET, 4)
    d.ellipse([sx + 44, sy + 30, sx + 88, sy + 74], outline=MUTED, width=5)
    d.line([sx + 82, sy + 68, sx + 102, sy + 88], fill=MUTED, width=6)
    d.text((sx + 128, sy + 30), "Search Google or type an address",
           font=F("inter_regular.ttf", 36), fill=MUTED)
    d.text((128, 492), "B O O K M A R K S", font=F("inter_medium.ttf", 24), fill=MUTED)
    hint = "Long-press a card to remove"
    d.text((W - 128 - d.textlength(hint, font=F("inter_regular.ttf", 24)), 492),
           hint, font=F("inter_regular.ttf", 24), fill=SLATE)
    cw2, ch, gap, x0, y0 = 392, 188, 32, 128, 548
    for i, (t, dom, c1, c2) in enumerate(BOOKMARKS):
        card(img, x0 + (i % 4) * (cw2 + gap), y0 + (i // 4) * (ch + gap),
             cw2, ch, t, dom, c1, c2, focused=(i == 0))
    card(img, x0 + 2 * (cw2 + gap), y0 + ch + gap, cw2, ch,
         "Add", "new bookmark", (35, 44, 71), (27, 35, 64), add=True)
    x = 560
    for k, a in [("OK hold", "menu"), ("D-pad", "cursor"), ("Back", "go back")]:
        x += key_chip(d, x, 1012, k, a)
    img.convert("RGB").save(OUT / "tela-ui-home.png")

def browsing():
    img = Image.new("RGB", (W, H), (16, 20, 28)).convert("RGBA")
    d = ImageDraw.Draw(img)
    # stand-in web page
    rr(d, [220, 240, 1700, 760], 24, (8, 10, 16))
    d.polygon([(900, 420), (900, 580), (1040, 500)], fill=(60, 70, 95))
    d.text((220, 800), "Some video page on the open web",
           font=F("inter_medium.ttf", 40), fill=(190, 200, 215))
    # floating pill bar
    rr(d, [56, 40, W - 56, 140], 40, (18, 24, 38, 235), LINE, 2)
    x = 84
    for label in ["‹ Back"]:
        w = pill(d, x, 67, label, CARD, IVORY, 27); x += w + 18
    rr(d, [x, 62, x + 980, 118], 28, CARD, LINE, 2)
    d.text((x + 34, 74), "youtube.com/watch?v=…",
           font=F("inter_regular.ttf", 28), fill=(203, 213, 225))
    x += 1000
    w = pill(d, x, 67, "Shield on", (20, 48, 31), GREEN, 26); x += w + 18
    w = pill(d, x, 67, "Tabs (1)", CARD, IVORY, 26); x += w + 18
    pill(d, x, 67, "☰ Menu", CARD, IVORY, 26)
    # progress line
    d.rectangle([0, 0, 1250, 5], fill=VIOLET)
    # stream chip, gradient
    chip_w, chip_h, cx, cy = 470, 84, (W - 470) // 2, H - 150
    grad = Image.new("RGB", (chip_w, chip_h))
    gp = grad.load()
    for yy in range(chip_h):
        for xx in range(chip_w): gp[xx, yy] = lerp(VIOLET, BLUE, xx / chip_w)
    mask = Image.new("L", (chip_w, chip_h), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, chip_w, chip_h], radius=42, fill=255)
    img.paste(grad, (cx, cy), mask)
    d = ImageDraw.Draw(img)
    d.rounded_rectangle([cx, cy, cx + chip_w, cy + chip_h], radius=42, outline=IVORY, width=3)
    label = "▶  Play in player · HLS"
    f = F("inter_semibold.ttf", 32)
    d.text((cx + (chip_w - d.textlength(label, font=f)) / 2, cy + 22),
           label, font=f, fill=(255, 255, 255))
    img.convert("RGB").save(OUT / "tela-ui-browsing.png")

def player():
    img = gradient_scene(); d = ImageDraw.Draw(img)
    # scrim
    scrim = Image.new("RGBA", (W, 460), (0, 0, 0, 0))
    sp = scrim.load()
    for y in range(460):
        a = int(235 * (y / 460) ** 1.4)
        for x in range(0, W, 4):
            for dx in range(4): sp[x + dx, y] = (3, 4, 8, a)
    img.paste(scrim, (0, H - 460), scrim)
    d = ImageDraw.Draw(img)
    d.text((96, H - 300), "A very watchable video",
           font=F("inter_semibold.ttf", 54), fill=IVORY)
    tw = d.textlength("A very watchable video", font=F("inter_semibold.ttf", 54))
    pill(d, 96 + tw + 36, H - 288, "1080p", VIOLET, (255, 255, 255), 25)
    # seek bar
    bx, bw, by = 96, W - 192, H - 196
    rr(d, [bx, by, bx + bw, by + 12], 6, (255, 255, 255, 70))
    rr(d, [bx, by, bx + bw * 0.42, by + 12], 6, VIOLET)
    kx = bx + bw * 0.42
    d.ellipse([kx - 16, by - 10, kx + 16, by + 22], fill=IVORY)
    d.text((bx, by + 34), "12:34", font=F("inter_medium.ttf", 27), fill=IVORY)
    right = "29:58  ·  -17:24"
    d.text((bx + bw - d.textlength(right, font=F("inter_medium.ttf", 27)), by + 34),
           right, font=F("inter_medium.ttf", 27), fill=MUTED)
    x = 96
    for k, a in [("OK", "play / pause"), ("◀ ▶", "seek 10s"), ("▲", "quality · audio · subtitles"), ("Back", "web page")]:
        x += key_chip(d, x, H - 96, k, a)
    img.convert("RGB").save(OUT / "tela-ui-player.png")

def gradient_scene():
    img = Image.new("RGB", (W, H))
    px = img.load()
    for y in range(H):
        for x in range(0, W, 4):
            c = lerp((24, 32, 64), (6, 8, 18), y / H)
            for dx in range(4): px[x + dx, y] = c
    img = img.convert("RGBA")
    glow = Image.new("RGBA", (W, H), (0, 0, 0, 0))
    ImageDraw.Draw(glow).ellipse([W // 2 - 520, 60, W // 2 + 520, 700],
                                 fill=(139, 124, 255, 46))
    return Image.alpha_composite(img, glow.filter(ImageFilter.GaussianBlur(120)))

def panel():
    img = browsing_base(); d = ImageDraw.Draw(img)
    d.rectangle([0, 0, W, H], fill=(0, 0, 0, 150))
    px0 = W - 880
    rr(d, [px0, 0, W + 60, H], 44, (13, 18, 32), LINE, 2)
    d.text((px0 + 64, 64), "Settings", font=F("inter_semibold.ttf", 50), fill=IVORY)
    d.text((px0 + 64, 136), "81,046 filter rules · bundled lists",
           font=F("inter_regular.ttf", 27), fill=MUTED)
    rows = [
        ("Ad blocking (shield)", "On", GREEN, (20, 48, 31), True),
        ("Search engine", "Google", MUTED, CARD, False),
        ("Desktop sites by default", "On", GREEN, (20, 48, 31), False),
        ("Video quality cap", "1080p", MUTED, CARD, False),
        ("Player diagnostics overlay", "Off", (242, 139, 130), (51, 26, 26), False),
        ("Filter lists", "Update", MUTED, CARD, False),
        ("Clear browsing data", None, MUTED, CARD, False),
        ("About Tela", "0.1.2", MUTED, CARD, False),
    ]
    y = 216
    for label, value, vc, vf, focused in rows:
        rr(d, [px0 + 52, y, W - 52, y + 88], 26,
           (35, 46, 82) if focused else (20, 27, 46),
           VIOLET if focused else None, 4 if focused else 1)
        d.text((px0 + 92, y + 24), label, font=F("inter_medium.ttf", 32), fill=IVORY)
        if value:
            f = F("inter_medium.ttf", 25)
            w = d.textlength(value, font=f) + 44
            pill(d, W - 52 - w - 28, y + 21, value, vf, vc, 25)
        y += 108
    key_chip(d, px0 + 64, H - 84, "Back", "close")
    img.convert("RGB").save(OUT / "tela-ui-panel.png")

def browsing_base():
    img = Image.new("RGB", (W, H), (16, 20, 28)).convert("RGBA")
    d = ImageDraw.Draw(img)
    rr(d, [220, 240, 1300, 760], 24, (8, 10, 16))
    d.text((220, 800), "Some video page on the open web",
           font=F("inter_medium.ttf", 40), fill=(190, 200, 215))
    return img



# ---- Phone mockups (v0.2.0, 1080x2400) ------------------------------------
PW, PH = 1080, 2400

def phone_bg():
    img = Image.new("RGB", (PW, PH))
    px = img.load()
    for y in range(PH):
        for x in range(0, PW, 4):
            c = lerp(INK1, INK2, (x / PW + y / PH) / 2)
            for dx in range(4): px[x + dx, y] = c
    img = img.convert("RGBA")
    glow = Image.new("RGBA", (PW, PH), (0, 0, 0, 0))
    gd = ImageDraw.Draw(glow)
    gd.ellipse([PW - 500, -350, PW + 250, 450], fill=(139, 124, 255, 42))
    gd.ellipse([-350, PH - 500, 450, PH + 300], fill=(56, 189, 248, 30))
    return Image.alpha_composite(img, glow.filter(ImageFilter.GaussianBlur(120)))

def phone_home():
    img = phone_bg(); d = ImageDraw.Draw(img)
    d.text((56, 70), "Tela", font=F("inter_regular.ttf", 72), fill=IVORY)
    d.text((56 + d.textlength("Tela", font=F("inter_regular.ttf", 72)), 70),
           ".", font=F("inter_regular.ttf", 72), fill=BLUE)
    pill(d, PW - 470, 84, "Shield on", (20, 48, 31), GREEN, 34)
    d.text((PW - 110, 78), "☰", font=F("inter_medium.ttf", 56), fill=IVORY)
    head = "What do you want\nto browse?"
    d.multiline_text((PW // 2, 330), head, font=F("inter_regular.ttf", 74),
                     fill=(255, 255, 255), anchor="ma", align="center", spacing=12)
    rr(d, [56, 620, PW - 56, 760], 70, CARD, LINE, 2)
    d.text((110, 662), "Search Google or type an address",
           font=F("inter_regular.ttf", 42), fill=MUTED)
    d.text((56, 850), "BOOKMARKS", font=F("inter_medium.ttf", 34), fill=MUTED)
    tiles = BOOKMARKS + [("Add", "", (35, 44, 71), (27, 35, 64))]
    tw = (PW - 112 - 3 * 24) // 4
    for i, (title, domain, c1, c2) in enumerate(tiles):
        x = 56 + (i % 4) * (tw + 24); y = 930 + (i // 4) * 330
        rr(d, [x, y, x + tw, y + 300], 40, CARD, LINE, 2)
        well = 130; wx, wy = x + (tw - well) // 2, y + 42
        grad = Image.new("RGB", (well, well)); gp = grad.load()
        for yy in range(well):
            for xx in range(well): gp[xx, yy] = lerp(c1, c2, (xx + yy) / (2 * well))
        mask = Image.new("L", (well, well), 0)
        ImageDraw.Draw(mask).rounded_rectangle([0, 0, well, well], radius=36, fill=255)
        img.paste(grad, (wx, wy), mask)
        d = ImageDraw.Draw(img)
        letter = "+" if title == "Add" else title[0]
        d.text((wx + well // 2, wy + well // 2), letter,
               font=F("inter_medium.ttf", 62), fill=(255, 255, 255), anchor="mm")
        d.text((x + tw // 2, y + 235), title, font=F("inter_medium.ttf", 38),
               fill=IVORY, anchor="ma")
    img.convert("RGB").save(OUT / "tela-phone-home.png")

def phone_browser():
    img = Image.new("RGB", (PW, PH), (13, 17, 26)).convert("RGBA")
    d = ImageDraw.Draw(img)
    # address bar
    d.rectangle([0, 0, PW, 170], fill=(18, 24, 38))
    d.text((44, 58), "🔒", font=F("inter_regular.ttf", 44), fill=IVORY)
    rr(d, [130, 34, PW - 150, 136], 51, CARD_F, LINE, 2)
    d.text((176, 60), "en.wikipedia.org", font=F("inter_regular.ttf", 44), fill=(203, 213, 225))
    d.text((PW - 104, 52), "⟳", font=F("inter_medium.ttf", 56), fill=IVORY)
    # page
    rr(d, [56, 250, PW - 56, 1050], 28, (8, 10, 16))
    d.text((PW // 2, 600), "▶", font=F("inter_medium.ttf", 130), fill=VIOLET, anchor="mm")
    d.text((56, 1120), "A video page on the open web",
           font=F("inter_medium.ttf", 52), fill=(220, 228, 240))
    for i, w in enumerate([900, 840, 880, 620]):
        rr(d, [56, 1240 + i * 84, 56 + w, 1276 + i * 84], 18, (35, 44, 71))
    pill(d, PW // 2 - 300, PH - 430, "▶  Play in player · HLS", VIOLET, (255, 255, 255), 40)
    # bottom toolbar
    d.rectangle([0, PH - 190, PW, PH], fill=(18, 24, 38))
    labels = ["‹", "›", "▦ 3", "🛡", "☰"]
    for i, label in enumerate(labels):
        cx = PW * (i + 0.5) / 5
        col = GREEN if label == "🛡" else IVORY
        d.text((cx, PH - 128), label, font=F("inter_medium.ttf", 58),
               fill=col, anchor="ma")
    img.convert("RGB").save(OUT / "tela-phone-browser.png")

def phone_menu():
    img = phone_browser_base(); d = ImageDraw.Draw(img)
    d.rectangle([0, 0, PW, PH], fill=(0, 0, 0, 150))
    top = 620
    rr(d, [0, top, PW, PH + 60], 56, (13, 18, 32), (38, 49, 87), 2)
    d.text((64, top + 56), "Example Domain", font=F("inter_regular.ttf", 58), fill=(255, 255, 255))
    d.text((64, top + 140), "example.com · 12 blocked · 3 popups blocked",
           font=F("inter_regular.ttf", 36), fill=MUTED)
    rows = [("Shield for example.com", "On"), ("Desktop site", "Off"),
            ("Bookmark this page", None), ("+ New private tab", None),
            ("History", None), ("Downloads", None), ("Find in page", None),
            ("Share…", None), ("Tabs", "3"), ("VPN (WireGuard)", "Off"),
            ("Settings", None)]
    y = top + 240
    for label, value in rows:
        rr(d, [48, y, PW - 48, y + 128], 32, (20, 27, 46))
        d.text((92, y + 38), label, font=F("inter_regular.ttf", 46), fill=IVORY)
        if value:
            vf, vc = ((20, 48, 31), GREEN) if value == "On" else ((27, 35, 64), (203, 213, 225))
            f = F("inter_medium.ttf", 38)
            w = d.textlength(value, font=f) + 52
            pill(d, PW - 48 - w - 30, y + 36, value, vf, vc, 38)
        y += 152
    img.convert("RGB").save(OUT / "tela-phone-menu.png")

def phone_browser_base():
    img = Image.new("RGB", (PW, PH), (13, 17, 26)).convert("RGBA")
    d = ImageDraw.Draw(img)
    d.rectangle([0, 0, PW, 170], fill=(18, 24, 38))
    rr(d, [56, 250, PW - 56, 1050], 28, (8, 10, 16))
    d.rectangle([0, PH - 190, PW, PH], fill=(18, 24, 38))
    return img

if __name__ == "__main__":
    home(); browsing(); player(); panel()
    phone_home(); phone_browser(); phone_menu()
    print("mockups written to", OUT)
