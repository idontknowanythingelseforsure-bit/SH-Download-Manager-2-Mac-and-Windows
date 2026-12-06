"""Draws the app's artwork: art/shdm2.png (1024 px), the source for tools/icon/build_icon.py.

A rounded square, blue to teal, with a white download arrow over a tray. Drawn rather than
painted, at 8x and reduced, so the 16 px icon keeps clean edges.

Run from the repository root: python -I tools/icon/draw_icon.py
"""

import os

from PIL import Image, ImageDraw

S = 8  # supersampling factor
MASTER = 1024

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
OUT = os.path.join(ROOT, "art", "shdm2.png")

TOP = (31, 79, 216)  # #1F4FD8
BOTTOM = (18, 168, 184)  # #12A8B8


def gradient(size):
    """A vertical TOP -> BOTTOM gradient, eased so the middle stays lively."""
    img = Image.new("RGB", (1, size))
    px = img.load()
    for y in range(size):
        t = y / max(size - 1, 1)
        t = t * t * (3 - 2 * t)
        px[0, y] = tuple(round(TOP[i] + (BOTTOM[i] - TOP[i]) * t) for i in range(3))
    return img.resize((size, size), Image.NEAREST)


def rounded_mask(size, radius_ratio=0.225):
    """The tile's rounded-square mask."""
    mask = Image.new("L", (size, size), 0)
    d = ImageDraw.Draw(mask)
    d.rounded_rectangle((0, 0, size - 1, size - 1), radius=round(size * radius_ratio), fill=255)
    return mask


def draw(size):
    n = size * S
    tile = gradient(n).convert("RGBA")
    tile.putalpha(rounded_mask(n))

    # A soft light sheen across the top third: the tile reads as a button, not a flat block.
    sheen = Image.new("L", (n, n), 0)
    sd = ImageDraw.Draw(sheen)
    for i in range(round(n * 0.34)):
        sd.rectangle((0, i, n, i), fill=round(26 * (1 - i / (n * 0.34))))
    sheen = Image.composite(sheen, Image.new("L", (n, n), 0), rounded_mask(n))
    tile = Image.composite(Image.new("RGBA", (n, n), (255, 255, 255, 255)), tile, sheen)

    d = ImageDraw.Draw(tile)
    cx = n / 2

    # The arrow: a stem, then a head as wide as 2.5 stems, its point at 64.5% height.
    stem_w = n * 0.145
    d.rounded_rectangle(
        (cx - stem_w / 2, n * 0.205, cx + stem_w / 2, n * 0.465),
        radius=stem_w * 0.18, fill=(255, 255, 255, 255))
    head_half = n * 0.185
    d.polygon(
        ((cx - head_half, n * 0.425), (cx + head_half, n * 0.425), (cx, n * 0.645)),
        fill=(255, 255, 255, 255))

    # The tray: one stroke, two arms and a base, its top edge at 70.5% height.
    t = n * 0.085
    y = n * 0.705
    arm = n * 0.085
    left, right = n * 0.215, n * 0.785
    d.rounded_rectangle((left, y, left + t, y + arm), radius=t * 0.35, fill=(255, 255, 255, 255))
    d.rounded_rectangle((right - t, y, right, y + arm), radius=t * 0.35, fill=(255, 255, 255, 255))
    d.rounded_rectangle((left, y + arm - t, right, y + arm), radius=t * 0.35, fill=(255, 255, 255, 255))

    return tile.resize((size, size), Image.LANCZOS)


def main():
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    draw(MASTER).save(OUT, "PNG", optimize=True)
    print("wrote", OUT)


if __name__ == "__main__":
    main()
