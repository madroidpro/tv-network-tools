#!/usr/bin/env python3
"""Generates the launcher icon and TV banner PNGs.

    python3 tools/make_icons.py --font /path/to/Roboto.ttf

The font is only used for the banner lettering. Roboto (OFL) is available at
https://github.com/google/fonts/tree/main/ofl/roboto
Requires Pillow (pip install pillow).
"""
import argparse
import math
import os

from PIL import Image, ImageDraw, ImageFilter, ImageFont

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(ROOT, "app", "src", "main", "res")

SS = 4  # supersampling factor for smooth edges

BG_TOP = (79, 140, 255)      # #4F8CFF
BG_BOTTOM = (30, 64, 175)    # #1E40AF
WIFI = (37, 84, 214)         # glyph colour on the white shield
WHITE = (255, 255, 255)

DENSITIES = {"mdpi": 1, "hdpi": 1.5, "xhdpi": 2, "xxhdpi": 3, "xxxhdpi": 4}


def gradient(w, h):
    img = Image.new("RGB", (w, h))
    px = img.load()
    for y in range(h):
        for x in range(w):
            t = x / w * 0.35 + y / h * 0.65
            px[x, y] = tuple(int(a + (b - a) * t) for a, b in zip(BG_TOP, BG_BOTTOM))
    return img


def fast_gradient(w, h):
    small = gradient(64, max(1, int(64 * h / w)))
    return small.resize((w, h), Image.BICUBIC)


def bezier(p0, p1, p2, p3, n=40):
    pts = []
    for i in range(n + 1):
        t = i / n
        u = 1 - t
        pts.append((u ** 3 * p0[0] + 3 * u * u * t * p1[0] + 3 * u * t * t * p2[0] + t ** 3 * p3[0],
                    u ** 3 * p0[1] + 3 * u * u * t * p1[1] + 3 * u * t * t * p2[1] + t ** 3 * p3[1]))
    return pts


def shield_points(cx, top, w, h):
    l, r = cx - w / 2, cx + w / 2
    b = top + h
    pts = []
    pts += bezier((cx, top), (cx - w * 0.18, top + h * 0.07), (l + w * 0.12, top + h * 0.10), (l, top + h * 0.12))
    pts += bezier((l, top + h * 0.12), (l, top + h * 0.62), (cx - w * 0.22, b - h * 0.10), (cx, b))
    pts += bezier((cx, b), (cx + w * 0.22, b - h * 0.10), (r, top + h * 0.62), (r, top + h * 0.12))
    pts += bezier((r, top + h * 0.12), (r - w * 0.12, top + h * 0.10), (cx + w * 0.18, top + h * 0.07), (cx, top))
    return pts


def rounded_arc(d, cx, cy, radius, width, start, end, fill):
    box = [cx - radius, cy - radius, cx + radius, cy + radius]
    d.arc(box, start, end, fill=fill, width=int(width))
    rm = radius - width / 2
    for a in (start, end):
        ax = cx + rm * math.cos(math.radians(a))
        ay = cy + rm * math.sin(math.radians(a))
        d.ellipse([ax - width / 2, ay - width / 2, ax + width / 2, ay + width / 2], fill=fill)


def draw_glyph(img, cx, cy, size):
    """White shield with a Wi-Fi mark, centred at (cx, cy), `size` tall."""
    w, h = size * 0.82, size
    top = cy - h / 2
    shadow = Image.new("L", img.size, 0)
    ImageDraw.Draw(shadow).polygon(shield_points(cx, top + size * 0.03, w, h), fill=90)
    shadow = shadow.filter(ImageFilter.GaussianBlur(size * 0.04))
    img.paste((10, 25, 80), (0, 0), shadow)

    d = ImageDraw.Draw(img)
    d.polygon(shield_points(cx, top, w, h), fill=WHITE)

    wx, wy = cx, top + h * 0.66
    t = size * 0.085
    rounded_arc(d, wx, wy, size * 0.36, t, 225, 315, WIFI)
    rounded_arc(d, wx, wy, size * 0.22, t, 225, 315, WIFI)
    r = size * 0.055
    d.ellipse([wx - r, wy - r, wx + r, wy + r], fill=WIFI)


def make_icon(px):
    """Legacy (pre-Android 8) launcher icon: rounded square."""
    s = px * SS
    img = fast_gradient(s, s).convert("RGBA")
    draw_glyph(img, s / 2, s / 2, s * 0.60)
    mask = Image.new("L", (s, s), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, s - 1, s - 1], radius=s * 0.22, fill=255)
    img.putalpha(mask)
    return img.resize((px, px), Image.LANCZOS)


def make_adaptive(px):
    """Adaptive-icon layers (108dp canvas, glyph inside the 66dp safe zone)."""
    s = px * SS
    bg = fast_gradient(s, s)
    fg = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    draw_glyph(fg, s / 2, s / 2, s * 0.40)
    return bg.resize((px, px), Image.LANCZOS), fg.resize((px, px), Image.LANCZOS)


def make_banner(w, h, font_path):
    W, H = w * SS, h * SS
    img = fast_gradient(W, H).convert("RGBA")
    glow = Image.new("L", (W, H), 0)
    ImageDraw.Draw(glow).ellipse([-W * 0.3, -H * 0.9, W * 0.6, H * 0.7], fill=60)
    glow = glow.filter(ImageFilter.GaussianBlur(H * 0.25))
    img.paste((255, 255, 255), (0, 0), glow)

    draw_glyph(img, W * 0.17, H / 2, H * 0.52)

    d = ImageDraw.Draw(img)
    tx = W * 0.32
    avail = W * 0.94 - tx

    def fit(text, style, size):
        while True:
            f = ImageFont.truetype(font_path, int(size))
            f.set_variation_by_name(style)
            if d.textlength(text, font=f) <= avail:
                return f
            size *= 0.95

    title = fit("TV Network", "Bold", H * 0.19)
    sub = fit("Wi-Fi watchdog · Ad-block DNS", "Medium", H * 0.085)
    d.text((tx, H * 0.25), "TV Network", font=title, fill=WHITE)
    d.text((tx, H * 0.45), "Tools", font=title, fill=WHITE)
    d.text((tx, H * 0.70), "Wi-Fi watchdog · Ad-block DNS", font=sub, fill=(214, 226, 255))
    return img.resize((w, h), Image.LANCZOS)


def save(img, path):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    img.save(path, optimize=True)
    print("wrote", os.path.relpath(path, ROOT), img.size)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--font", required=True, help="TTF for the banner text (e.g. Roboto)")
    args = ap.parse_args()

    for name, k in DENSITIES.items():
        d = os.path.join(RES, "mipmap-" + name)
        save(make_icon(int(48 * k)), os.path.join(d, "ic_launcher.png"))
        bg, fg = make_adaptive(int(108 * k))
        save(bg, os.path.join(d, "ic_launcher_background.png"))
        save(fg, os.path.join(d, "ic_launcher_foreground.png"))

    # TV banner is 160x90dp.
    save(make_banner(320, 180, args.font), os.path.join(RES, "drawable-xhdpi", "banner.png"))
    save(make_banner(480, 270, args.font), os.path.join(RES, "drawable-xxhdpi", "banner.png"))

    save(make_icon(512), os.path.join(ROOT, "docs", "icon-512.png"))
    save(make_banner(960, 540, args.font), os.path.join(ROOT, "docs", "banner.png"))


if __name__ == "__main__":
    main()
