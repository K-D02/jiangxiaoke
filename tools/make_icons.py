"""Generate 江小科 launcher icons (legacy + adaptive)."""
import os
from PIL import Image, ImageDraw, ImageFont

OUT = r"D:\k\xiazai\2026-12-08-08-51-52\jiangxiaoke\app\src\main\res"
FONT_BOLD = r"C:\Windows\Fonts\msyhbd.ttc"

TOP = (41, 118, 204)      # #2976CC
BOTTOM = (18, 66, 140)    # #12428C

SIZES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
ADAPTIVE = {"mdpi": 108, "hdpi": 162, "xhdpi": 216, "xxhdpi": 324, "xxxhdpi": 432}


def gradient(size):
    img = Image.new("RGB", (size, size))
    d = ImageDraw.Draw(img)
    for y in range(size):
        t = y / max(1, size - 1)
        c = tuple(int(TOP[i] + (BOTTOM[i] - TOP[i]) * t) for i in range(3))
        d.line([(0, y), (size, y)], fill=c)
    return img


def rounded_mask(size, radius_ratio=0.235):
    mask = Image.new("L", (size * 4, size * 4), 0)
    d = ImageDraw.Draw(mask)
    s = size * 4
    d.rounded_rectangle([0, 0, s - 1, s - 1], radius=int(s * radius_ratio), fill=255)
    return mask.resize((size, size), Image.LANCZOS)


def circle_mask(size):
    mask = Image.new("L", (size * 4, size * 4), 0)
    d = ImageDraw.Draw(mask)
    s = size * 4
    d.ellipse([0, 0, s - 1, s - 1], fill=255)
    return mask.resize((size, size), Image.LANCZOS)


def draw_glyph(img, canvas, ratio=0.60):
    """Draw white 江 centred on a canvas-sized transparent layer."""
    layer = Image.new("RGBA", (canvas, canvas), (0, 0, 0, 0))
    d = ImageDraw.Draw(layer)
    font_size = int(canvas * ratio)
    font = ImageFont.truetype(FONT_BOLD, font_size, index=0)
    text = "江"
    bbox = d.textbbox((0, 0), text, font=font)
    w, h = bbox[2] - bbox[0], bbox[3] - bbox[1]
    x = (canvas - w) / 2 - bbox[0]
    y = (canvas - h) / 2 - bbox[1]
    # soft shadow for depth
    d.text((x, y + canvas * 0.012), text, font=font, fill=(6, 30, 62, 70))
    d.text((x, y), text, font=font, fill=(255, 255, 255, 255))
    img.alpha_composite(layer)


def build():
    for dpi, size in SIZES.items():
        folder = os.path.join(OUT, "mipmap-" + dpi)
        os.makedirs(folder, exist_ok=True)

        # legacy rounded square
        base = gradient(size).convert("RGBA")
        draw_glyph(base, size)
        base.putalpha(rounded_mask(size))
        base.save(os.path.join(folder, "ic_launcher.png"))

        # legacy round
        rnd = gradient(size).convert("RGBA")
        draw_glyph(rnd, size)
        rnd.putalpha(circle_mask(size))
        rnd.save(os.path.join(folder, "ic_launcher_round.png"))

    for dpi, size in ADAPTIVE.items():
        folder = os.path.join(OUT, "mipmap-" + dpi)
        os.makedirs(folder, exist_ok=True)
        bg = gradient(size).convert("RGBA")
        bg.save(os.path.join(folder, "ic_launcher_bg.png"))
        fg = Image.new("RGBA", (size, size), (0, 0, 0, 0))
        draw_glyph(fg, size, ratio=0.44)   # stays inside 66% safe zone
        fg.save(os.path.join(folder, "ic_launcher_fg.png"))

    print("icons generated")


if __name__ == "__main__":
    build()
