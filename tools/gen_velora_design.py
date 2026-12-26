#!/usr/bin/env python3
"""Generates VELORA's visual identity: launcher icons and the recoloured built-in themes.

Run from the repository root:  python3 tools/gen_velora_design.py
Requires Pillow and numpy. Outputs are committed, so CI does not need to run this.
"""
import colorsys
import pathlib
import re
import numpy as np
from PIL import Image, ImageDraw, ImageFilter

ROOT = pathlib.Path(__file__).resolve().parent.parent
RES = ROOT / "TMessagesProj/src/main/res"
ASSETS = ROOT / "TMessagesProj/src/main/assets"

BLUE = (0x2F, 0x6B, 0xFF)      # brand blue
VIOLET = (0x8B, 0x5C, 0xF6)    # brand violet

# ------------------------------------------------------------------ icons

def gradient(n):
    ys, xs = np.mgrid[0:n, 0:n].astype(np.float32)
    t = (xs + ys) / (2.0 * (n - 1))
    img = np.zeros((n, n, 4), np.float32)
    for c in range(3):
        img[..., c] = BLUE[c] * (1 - t) + VIOLET[c] * t
    # soft highlight in the top-left corner
    d = np.sqrt((xs - n * 0.25) ** 2 + (ys - n * 0.2) ** 2) / (n * 0.75)
    glow = np.clip(1.0 - d, 0, 1) ** 2 * 0.28
    for c in range(3):
        img[..., c] = img[..., c] * (1 - glow) + 255 * glow
    img[..., 3] = 255
    return Image.fromarray(np.clip(img, 0, 255).astype(np.uint8), "RGBA")

def draw_v(n, half_w, top, bottom, stroke, glow=True):
    """White 'V' with round caps on a transparent n x n canvas (supersampled)."""
    ss = 4
    N = n * ss
    layer = Image.new("RGBA", (N, N), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    cx = N / 2
    pts = [(cx - half_w * N, top * N), (cx, bottom * N), (cx + half_w * N, top * N)]
    w = int(stroke * N)
    d.line(pts, fill=(255, 255, 255, 255), width=w, joint="curve")
    r = w / 2
    for (x, y) in (pts[0], pts[2]):
        d.ellipse((x - r, y - r, x + r, y + r), fill=(255, 255, 255, 255))
    layer = layer.resize((n, n), Image.LANCZOS)
    if not glow:
        return layer
    halo = layer.filter(ImageFilter.GaussianBlur(n * 0.025))
    halo = Image.merge("RGBA", (halo.split()[0].point(lambda v: 190), halo.split()[1].point(lambda v: 225),
                                halo.split()[2].point(lambda v: 255), halo.split()[3].point(lambda v: int(v * 0.55))))
    out = Image.new("RGBA", (n, n), (0, 0, 0, 0))
    out.alpha_composite(halo)
    out.alpha_composite(layer)
    return out

def legacy_icon(n, round_shape):
    bg = gradient(n)
    mask = Image.new("L", (n, n), 0)
    md = ImageDraw.Draw(mask)
    if round_shape:
        md.ellipse((0, 0, n - 1, n - 1), fill=255)
    else:
        md.rounded_rectangle((0, 0, n - 1, n - 1), radius=int(n * 0.22), fill=255)
    bg.putalpha(mask)
    bg.alpha_composite(draw_v(n, 0.24, 0.30, 0.71, 0.115))
    return bg

def make_icons():
    # adaptive foreground layers (108dp canvas)
    for folder, px in (("mdpi", 108), ("hdpi", 162), ("xhdpi", 216), ("xxhdpi", 324), ("xxxhdpi", 432)):
        fg = draw_v(px, 0.185, 0.335, 0.665, 0.088)
        for name in ("icon_foreground.png", "icon_foreground_round.png"):
            fg.save(RES / f"mipmap-{folder}" / name)
    # legacy launcher icons + account icon
    for folder, px in (("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)):
        legacy_icon(px, False).save(RES / f"mipmap-{folder}" / "ic_launcher.png")
        legacy_icon(px, True).save(RES / f"mipmap-{folder}" / "ic_launcher_round.png")
        legacy_icon(px, False).save(RES / f"drawable-{folder}" / "ic_launcher_dr.webp", "WEBP", lossless=True)
    grad = ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">\n'
            '    <gradient android:angle="315" android:startColor="#FF2F6BFF" android:endColor="#FF8B5CF6" />\n'
            '</shape>\n')
    (RES / "drawable" / "icon_background.xml").write_text(grad)
    (RES / "drawable" / "icon_background_round.xml").write_text(grad)
    mono = ('<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
            '    android:width="90dp"\n    android:height="90dp"\n    android:viewportWidth="90"\n    android:viewportHeight="90">\n'
            '  <path\n      android:pathData="M30,32 L45,60 L60,32"\n      android:strokeWidth="9"\n'
            '      android:strokeLineCap="round"\n      android:strokeLineJoin="round"\n'
            '      android:strokeColor="#FFFFFFFF"\n      android:fillColor="#00000000"/>\n</vector>\n')
    (RES / "drawable" / "icon_plane.xml").write_text(mono)


# ---- night icon (dark base, neon V) ----
NIGHT_A = (0x0A, 0x10, 0x22)
NIGHT_B = (0x1A, 0x10, 0x40)
NEON = [(0x22, 0xD3, 0xEE), (0x3B, 0x82, 0xFF), (0x8B, 0x5C, 0xF6)]   # cyan -> blue -> violet

def gradient_night(n):
    ys, xs = np.mgrid[0:n, 0:n].astype(np.float32)
    t = (xs + ys) / (2.0 * (n - 1))
    img = np.zeros((n, n, 4), np.float32)
    for c in range(3):
        img[..., c] = NIGHT_A[c] * (1 - t) + NIGHT_B[c] * t
    d = np.sqrt((xs - n * 0.5) ** 2 + (ys - n * 0.5) ** 2) / (n * 0.55)
    glow = np.clip(1.0 - d, 0, 1) ** 2 * 0.22
    for c, tint in enumerate((59, 130, 255)):
        img[..., c] = img[..., c] * (1 - glow) + tint * glow
    img[..., 3] = 255
    return Image.fromarray(np.clip(img, 0, 255).astype(np.uint8), "RGBA")

def neon_v(n, half_w, top, bottom, stroke):
    mask = draw_v(n, half_w, top, bottom, stroke, glow=False).split()[3]
    ys, xs = np.mgrid[0:n, 0:n].astype(np.float32)
    t = np.clip((ys / (n - 1) - top) / max(bottom - top, 1e-3), 0, 1)
    col = np.zeros((n, n, 4), np.float32)
    for c in range(3):
        a = np.where(t < 0.5, NEON[0][c] * (1 - t * 2) + NEON[1][c] * (t * 2), NEON[1][c] * (1 - (t - 0.5) * 2) + NEON[2][c] * ((t - 0.5) * 2))
        col[..., c] = a
    col[..., 3] = 255
    fill = Image.fromarray(np.clip(col, 0, 255).astype(np.uint8), "RGBA")
    fill.putalpha(mask)
    halo = fill.filter(ImageFilter.GaussianBlur(n * 0.04))
    halo.putalpha(halo.split()[3].point(lambda v: int(v * 0.85)))
    out = Image.new("RGBA", (n, n), (0, 0, 0, 0))
    out.alpha_composite(halo)
    out.alpha_composite(fill)
    return out

def night_legacy(n, round_shape):
    bg = gradient_night(n)
    mask = Image.new("L", (n, n), 0)
    md = ImageDraw.Draw(mask)
    if round_shape:
        md.ellipse((0, 0, n - 1, n - 1), fill=255)
    else:
        md.rounded_rectangle((0, 0, n - 1, n - 1), radius=int(n * 0.22), fill=255)
    bg.putalpha(mask)
    bg.alpha_composite(neon_v(n, 0.24, 0.30, 0.71, 0.115))
    return bg

def make_night_icons():
    for folder, px in (("mdpi", 108), ("hdpi", 162), ("xhdpi", 216), ("xxhdpi", 324), ("xxxhdpi", 432)):
        neon_v(px, 0.185, 0.335, 0.665, 0.088).save(RES / f"mipmap-{folder}" / "icon_night_foreground.png")
    for folder, px in (("mdpi", 48), ("hdpi", 72), ("xhdpi", 96), ("xxhdpi", 144), ("xxxhdpi", 192)):
        night_legacy(px, False).save(RES / f"mipmap-{folder}" / "icon_night_launcher.png")
        night_legacy(px, True).save(RES / f"mipmap-{folder}" / "icon_night_launcher_round.png")
    (RES / "drawable" / "icon_night_background.xml").write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">\n'
        '    <gradient android:angle="315" android:startColor="#FF0A1022" android:endColor="#FF1A1040" />\n'
        '</shape>\n')
    adaptive = ('<?xml version="1.0" encoding="utf-8"?>\n'
                '<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">\n'
                '    <background android:drawable="@drawable/icon_night_background" />\n'
                '    <foreground android:drawable="@mipmap/icon_night_foreground" />\n'
                '    <monochrome android:drawable="@drawable/icon_plane" />\n'
                '</adaptive-icon>\n')
    for name in ("icon_night_launcher.xml", "icon_night_launcher_round.xml"):
        (RES / "mipmap-anydpi-v26" / name).write_text(adaptive)
    # previews used by the icon picker for the default (day) icon
    grad = ('<?xml version="1.0" encoding="utf-8"?>\n'
            '<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">\n'
            '    <gradient android:angle="315" android:startColor="#FF2F6BFF" android:endColor="#FF8B5CF6" />\n'
            '</shape>\n')
    (RES / "drawable" / "icon_background_sa.xml").write_text(grad)
    for folder, px in (("mdpi", 108), ("hdpi", 162), ("xhdpi", 216), ("xxhdpi", 324), ("xxxhdpi", 432)):
        draw_v(px, 0.185, 0.335, 0.665, 0.088).save(RES / f"mipmap-{folder}" / "icon_foreground_sa.png")

# ------------------------------------------------------------------ themes

def to_rgba(v):
    u = v & 0xFFFFFFFF
    return (u >> 24) & 255, (u >> 16) & 255, (u >> 8) & 255, u & 255

def to_int(a, r, g, b):
    u = (a << 24) | (r << 16) | (g << 8) | b
    return u - (1 << 32) if u & 0x80000000 else u

def argb(hexstr, alpha=255):
    h = hexstr.lstrip("#")
    return to_int(alpha, int(h[0:2], 16), int(h[2:4], 16), int(h[4:6], 16))

def recolor_dark(v):
    a, r, g, b = to_rgba(v)
    h, l, s = colorsys.rgb_to_hls(r / 255, g / 255, b / 255)
    h *= 360
    if 195 <= h <= 255 and s > 0.05:
        if l < 0.32:                         # navy surfaces -> deeper navy
            h, s, l = 227, min(1.0, max(s, 0.38) * 1.1), l * 0.72
        elif s >= 0.35 and l < 0.78:         # accent blues -> neon blue
            h, s, l = 215, max(s, 0.92), min(max(l, 0.57), 0.68)
        elif l >= 0.32:                      # bluish greys / text -> cool tint
            h, s = 226, min(0.45, s * 1.1)
    else:
        return v
    r2, g2, b2 = [int(round(x * 255)) for x in colorsys.hls_to_rgb(h / 360, l, s)]
    return to_int(a, r2, g2, b2)

def recolor_light(v):
    a, r, g, b = to_rgba(v)
    h, l, s = colorsys.rgb_to_hls(r / 255, g / 255, b / 255)
    h *= 360
    if 190 <= h <= 255 and s >= 0.35:
        if l < 0.72:                         # accent blues -> brand blue
            h, s, l = 222, max(s, 0.95), min(max(l, 0.48), 0.58)
        elif l < 0.90:                       # soft blues -> soft periwinkle
            h = 222
        else:
            return v
    else:
        return v
    r2, g2, b2 = [int(round(x * 255)) for x in colorsys.hls_to_rgb(h / 360, l, s)]
    return to_int(a, r2, g2, b2)

def process_theme(src, dst, fn, overrides):
    lines = (ROOT / "tools/design/base" / src).read_text().splitlines()
    out, seen, changed = [], set(), 0
    for line in lines:
        m = re.match(r"^([A-Za-z0-9_]+)=(-?\d+)$", line)
        if not m:
            out.append(line)
            continue
        key, val = m.group(1), int(m.group(2))
        if key in overrides:
            out.append(f"{key}={overrides[key]}")
            seen.add(key)
            changed += 1
            continue
        nv = fn(val)
        changed += nv != val
        out.append(f"{key}={nv}")
    for key, val in overrides.items():
        if key not in seen:
            out.append(f"{key}={val}")
    (ASSETS / dst).write_text("\n".join(out) + "\n")
    print(f"{src} -> {dst}: recoloured {changed} entries, {len(overrides)} explicit")

DARK_OVERRIDES = {
    "windowBackgroundWhite": argb("101A33"),
    "windowBackgroundGray": argb("0A1022"),
    "actionBarDefault": argb("0F1A38"),
    "chat_messagePanelBackground": argb("101A33"),
    "chat_inBubble": argb("18233F"),
    "chat_outBubble": argb("2F7BFF"),
    "chat_outBubbleGradient": argb("7C5CFF"),
    "chat_outBubbleGradientAnimated": 0,
    "chat_wallpaper": argb("0A1022"),
    "chat_wallpaper_gradient_to": argb("1A1040"),
    "chat_wallpaper_gradient_rotation": 45,
    "chats_actionBackground": argb("3B82FF"),
    "chats_unreadCounter": argb("3B82FF"),
    # voice messages / files / time on the blue-violet outgoing bubble: white elements, brand-blue play icon
    "chat_outLoader": argb("FFFFFF"),
    "chat_outLoaderSelected": argb("E8EEFF"),
    "chat_outMediaIcon": argb("2F6BFF"),
    "chat_outMediaIconSelected": argb("2F6BFF"),
    "chat_outVoiceSeekbar": argb("FFFFFF", 0x66),
    "chat_outVoiceSeekbarFill": argb("FFFFFF"),
    "chat_outVoiceSeekbarSelected": argb("FFFFFF", 0xB3),
    "chat_outAudioDurationText": argb("FFFFFF", 0xE6),
    "chat_outAudioDurationSelectedText": argb("FFFFFF"),
    "chat_outTimeText": argb("FFFFFF", 0xCC),
    "chat_outViews": argb("FFFFFF", 0xCC),
    "chat_outFileInfoText": argb("FFFFFF", 0xE6),
    "chat_outSentCheck": argb("FFFFFF", 0xE6),
    "chat_outSentCheckRead": argb("FFFFFF"),
    "chat_outSentCheckReadSelected": argb("FFFFFF"),
}
LIGHT_OVERRIDES = {
    "chat_outBubble": argb("D4E6FF"),
    "chat_outBubbleGradient": argb("E6DCFF"),
    "chat_wallpaper": argb("EAF1FF"),
    "chat_wallpaper_gradient_to": argb("F1E9FF"),
    "chat_wallpaper_gradient_rotation": 45,
    "chats_actionBackground": argb("2F6BFF"),
    "chats_unreadCounter": argb("2F6BFF"),
}

def make_themes():
    process_theme("darkblue.attheme", "darkblue.attheme", recolor_dark, DARK_OVERRIDES)
    process_theme("bluebubbles.attheme", "bluebubbles.attheme", recolor_light, LIGHT_OVERRIDES)


# ---- standalone brand themes (selectable in Settings > Appearance) ----
THEME_COLORS = ROOT / "TMessagesProj/src/main/java/org/telegram/ui/ActionBar/ThemeColors.java"

def parse_theme_file(path):
    out = {}
    for line in path.read_text().splitlines():
        m = re.match(r"^([A-Za-z0-9_]+)=(-?\d+)$", line)
        if m:
            out[m.group(1)] = int(m.group(2))
            continue
        m = re.match(r"^([A-Za-z0-9_]+)=#([0-9a-fA-F]{8})$", line)
        if m:
            out[m.group(1)] = to_int(*[int(m.group(2)[i:i + 2], 16) for i in (0, 2, 4, 6)])
    return out

def default_colors():
    tc = THEME_COLORS.read_text()
    names = dict(re.findall(r'put\(key_(\w+),\s*"(\w+)"\)', tc))
    out = {}
    for const, val in re.findall(r"defaultColors\[key_(\w+)\]\s*=\s*(0x[0-9a-fA-F]+);", tc):
        v = int(val, 16)
        a = (v >> 24) & 255 or 255
        out[names.get(const, const)] = to_int(a, (v >> 16) & 255, (v >> 8) & 255, v & 255)
    return out

def write_theme(path, colors, header):
    lines = [f"{k}={v}" for k, v in sorted(colors.items())]  # no comment lines: the loader reads key=value only
    path.write_text("\n".join(lines) + "\n")

def make_brand_themes():
    # dark: the recoloured Dark Blue file, kept as a theme of its own
    dark = parse_theme_file(ASSETS / "darkblue.attheme")
    write_theme(ASSETS / "velora_aurora.attheme", dark, "# VELORA Aurora (generated by tools/gen_velora_design.py)")
    # light: full default table + Blue overrides, recoloured, so no stock Telegram blue leaks in
    colors = default_colors()
    colors.update(parse_theme_file(ROOT / "tools/design/base/bluebubbles.attheme"))
    colors = {k: recolor_light(v) for k, v in colors.items()}
    colors.update(LIGHT_OVERRIDES)
    write_theme(ASSETS / "velora_day.attheme", colors, "# VELORA Day (generated by tools/gen_velora_design.py)")
    print(f"brand themes: dark {len(dark)} keys, light {len(colors)} keys")

if __name__ == "__main__":
    make_icons()
    make_night_icons()
    make_themes()
    make_brand_themes()
