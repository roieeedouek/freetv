#!/usr/bin/env python3
"""Draws the launcher banner and icons, and assets/icon.svg (needs Pillow).

The mark is described once, on a 512 by 512 square, and written out as
pictures, as an Android vector and as SVG.
"""
import math
import pathlib
from PIL import Image, ImageChops, ImageDraw, ImageFont

ROOT = pathlib.Path(__file__).resolve().parent.parent
RES = ROOT / "app/src/main/res"
TOP, BOTTOM = (255, 146, 72), (222, 38, 98)  # the sky at sunset
WHITE, SCREEN = "#FFFFFF", "#1B1020"
PLAY_TOP, PLAY_BOTTOM = (255, 160, 80), (255, 76, 108)

# left, top, right, bottom, radius
BODY = (84, 152, 428, 384, 46)
GLASS = (110, 178, 402, 358, 22)
AERIAL = [((256, 152), (188, 80)), ((256, 152), (324, 80))]
AERIAL_WIDTH, TIP = 17, 17
FEET = [((176, 392), (156, 420)), ((336, 392), (356, 420))]
FEET_WIDTH = 20
TRIANGLE = [(222, 216), (222, 320), (312, 268)]
ROUND = 14  # of the triangle's corners


def hexed(color):
    return "#%02X%02X%02X" % color


def gradient(size, top, bottom, angle=20):
    """From the upper left to the lower right, leaning by [angle] degrees."""
    width, height = size
    small = Image.new("RGB", (64, 64))
    dx, dy = math.sin(math.radians(angle)), math.cos(math.radians(angle))
    for y in range(64):
        for x in range(64):
            t = (x / 63 * dx + y / 63 * dy) / (dx + dy)
            small.putpixel((x, y), tuple(round(a + (b - a) * t) for a, b in zip(top, bottom)))
    return small.resize((width, height), Image.BICUBIC)


def mark(size):
    """The television, on nothing, [size] pixels wide and high."""
    scale = size * 4 / 512
    image = Image.new("RGBA", (size * 4, size * 4), (255, 255, 255, 0))
    draw = ImageDraw.Draw(image)

    def at(point):
        return tuple(value * scale for value in point)

    def stick(points, width, color):
        draw.line([at(p) for p in points], fill=color, width=round(width * scale))
        for x, y in points:
            r = width / 2
            draw.ellipse([(x - r) * scale, (y - r) * scale, (x + r) * scale, (y + r) * scale], fill=color)

    for line in FEET:
        stick(line, FEET_WIDTH, WHITE)
    for line in AERIAL:
        stick(line, AERIAL_WIDTH, WHITE)
        x, y = line[1]
        draw.ellipse([*at((x - TIP, y - TIP)), *at((x + TIP, y + TIP))], fill=WHITE)
    draw.rounded_rectangle([*at(BODY[:2]), *at(BODY[2:4])], BODY[4] * scale, fill=WHITE)
    draw.rounded_rectangle([*at(GLASS[:2]), *at(GLASS[2:4])], GLASS[4] * scale, fill=SCREEN)

    shape = Image.new("L", image.size, 0)
    pen = ImageDraw.Draw(shape)
    pen.polygon([at(p) for p in TRIANGLE], fill=255)
    for a, b in zip(TRIANGLE, TRIANGLE[1:] + TRIANGLE[:1]):
        pen.line([at(a), at(b)], fill=255, width=round(ROUND * scale))
        r = ROUND / 2
        pen.ellipse([*at((a[0] - r, a[1] - r)), *at((a[0] + r, a[1] + r))], fill=255)
    box = shape.getbbox()
    color = Image.new("RGB", image.size)
    color.paste(gradient((box[2] - box[0], box[3] - box[1]), PLAY_TOP, PLAY_BOTTOM), box[:2])
    image.paste(color, mask=shape)
    return image.resize((size, size), Image.LANCZOS)


def save(image, path):
    (RES / path).parent.mkdir(parents=True, exist_ok=True)
    image.save(RES / path, optimize=True)


def font(size, weight=800):
    face = ImageFont.truetype(str(RES / "font/figtree.ttf"), size)
    face.set_variation_by_axes([weight])
    return face


def banner(width, height):
    image = gradient((width, height), TOP, BOTTOM, 35).convert("RGBA")
    face = font(round(height * .285))
    draw = ImageDraw.Draw(image)
    text = draw.textlength("FreeTV", face)
    size = round(height * .7)
    gap = height * .015
    left = (width - size * .86 - gap - text) / 2 - size * .07
    image.alpha_composite(mark(size), (round(left), round(height * .5 - size * .49)))
    draw.text((left + size * .93 + gap, height * .515), "FreeTV", WHITE, face, anchor="lm")
    return image.convert("RGB")


def squircle(size):
    image = gradient((size, size), TOP, BOTTOM).convert("RGBA")
    image.alpha_composite(mark(size))
    mask = Image.new("L", (size * 4, size * 4), 0)
    ImageDraw.Draw(mask).rounded_rectangle([0, 0, size * 4 - 1, size * 4 - 1], size * .9, fill=255)
    image.putalpha(ImageChops.multiply(image.getchannel("A"), mask.resize((size, size), Image.LANCZOS)))
    return image


def rounded(left, top, right, bottom, r):
    return (f"M{left + r},{top}H{right - r}A{r},{r} 0 0 1 {right},{top + r}V{bottom - r}A{r},{r} 0 0 1 {right - r},{bottom}"
            f"H{left + r}A{r},{r} 0 0 1 {left},{bottom - r}V{top + r}A{r},{r} 0 0 1 {left + r},{top}Z")


def line(points):
    return "M" + "L".join(f"{x},{y}" for x, y in points)


def disc(x, y, r):
    return f"M{x - r},{y}a{r},{r} 0 1 0 {2 * r},0a{r},{r} 0 1 0 {-2 * r},0Z"


def android_vector():
    # An adaptive icon shows at least the middle 66 of its 108 dp.
    scale = 72 / 512
    parts = [f'<path android:strokeColor="{WHITE}" android:strokeWidth="{FEET_WIDTH}" android:strokeLineCap="round" android:pathData="{line(p)}" />' for p in FEET]
    parts += [f'<path android:strokeColor="{WHITE}" android:strokeWidth="{AERIAL_WIDTH}" android:strokeLineCap="round" android:pathData="{line(p)}" />' for p in AERIAL]
    parts += [f'<path android:fillColor="{WHITE}" android:pathData="{disc(*p[1], TIP)}" />' for p in AERIAL]
    parts.append(f'<path android:fillColor="{WHITE}" android:pathData="{rounded(*BODY)}" />')
    parts.append(f'<path android:fillColor="{SCREEN}" android:pathData="{rounded(*GLASS)}" />')
    play = hexed(tuple((a + b) // 2 for a, b in zip(PLAY_TOP, PLAY_BOTTOM)))
    parts.append(f'<path android:fillColor="{play}" android:strokeColor="{play}" android:strokeWidth="{ROUND}" android:strokeLineJoin="round" android:pathData="{line(TRIANGLE)}Z" />')
    body = "\n        ".join(parts)
    return f'''<?xml version="1.0" encoding="utf-8"?>
<!-- Written by tools/draw_icons.py -->
<vector xmlns:android="http://schemas.android.com/apk/res/android"
    android:width="108dp" android:height="108dp" android:viewportWidth="108" android:viewportHeight="108">
    <group android:scaleX="{scale}" android:scaleY="{scale}" android:translateX="18" android:translateY="18">
        {body}
    </group>
</vector>
'''


def svg():
    parts = [f'<path d="{line(p)}" stroke="{WHITE}" stroke-width="{FEET_WIDTH}" stroke-linecap="round"/>' for p in FEET]
    parts += [f'<path d="{line(p)}" stroke="{WHITE}" stroke-width="{AERIAL_WIDTH}" stroke-linecap="round"/>' for p in AERIAL]
    parts += [f'<circle cx="{p[1][0]}" cy="{p[1][1]}" r="{TIP}" fill="{WHITE}"/>' for p in AERIAL]
    parts.append(f'<path d="{rounded(*BODY)}" fill="{WHITE}"/>')
    parts.append(f'<path d="{rounded(*GLASS)}" fill="{SCREEN}"/>')
    parts.append(f'<path d="{line(TRIANGLE)}Z" fill="url(#play)" stroke="url(#play)" stroke-width="{ROUND}" stroke-linejoin="round"/>')
    body = "\n  ".join(parts)
    return f'''<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512">
  <defs>
    <linearGradient id="sky" x1="0.2" y1="0" x2="0.8" y2="1"><stop stop-color="{hexed(TOP)}"/><stop offset="1" stop-color="{hexed(BOTTOM)}"/></linearGradient>
    <linearGradient id="play" x1="0.2" y1="0" x2="0.8" y2="1"><stop stop-color="{hexed(PLAY_TOP)}"/><stop offset="1" stop-color="{hexed(PLAY_BOTTOM)}"/></linearGradient>
  </defs>
  <rect width="512" height="512" rx="115" fill="url(#sky)"/>
  {body}
</svg>
'''


save(banner(640, 360), "drawable-xhdpi/tv_banner.png")
(RES / "drawable").mkdir(exist_ok=True)
(RES / "drawable/ic_foreground.xml").write_text(android_vector())
(RES / "drawable/ic_background.xml").write_text(f'''<?xml version="1.0" encoding="utf-8"?>
<!-- Written by tools/draw_icons.py -->
<shape xmlns:android="http://schemas.android.com/apk/res/android">
    <gradient android:angle="315" android:startColor="{hexed(TOP)}" android:endColor="{hexed(BOTTOM)}" />
</shape>
''')
(ROOT / "assets/icon.svg").write_text(svg())
(ROOT / "docs").mkdir(exist_ok=True)
squircle(256).save(ROOT / "docs/icon.png", optimize=True)
