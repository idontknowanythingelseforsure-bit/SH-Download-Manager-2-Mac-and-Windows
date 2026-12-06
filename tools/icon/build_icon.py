"""Builds every app icon size from art/shdm2.png (drawn by tools/icon/draw_icon.py).

The artwork is a flat, high-contrast tile, so one crop serves every size: the whole square,
made opaque (the taskbar must never show through) and squared off.

Writes crates/app/assets/icons/app/shdm2-<size>.png, shdm2.ico (all sizes) and the browser
extension's icons. Run from the repository root: python -I tools/icon/build_icon.py
"""

from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
SRC = ROOT / "art" / "shdm2.png"
APP = ROOT / "crates" / "app" / "assets" / "icons" / "app"
EXT = ROOT / "extension" / "icons"
SIZES = [16, 20, 24, 32, 48, 64, 128, 256]


def opaque(im: Image.Image) -> Image.Image:
    r, g, b, a = im.split()
    return Image.merge("RGBA", (r, g, b, a.point(lambda v: 255 if v >= 240 else v)))


def square(im: Image.Image, box, pad: float) -> Image.Image:
    c = im.crop(box)
    w, h = c.size
    s = int(max(w, h) * (1 + 2 * pad))
    out = Image.new("RGBA", (s, s), (0, 0, 0, 0))
    out.paste(c, ((s - w) // 2, (s - h) // 2), c)
    return out


def main() -> None:
    src = opaque(Image.open(SRC).convert("RGBA"))
    bbox = src.split()[3].point(lambda v: 255 if v > 16 else 0).getbbox()
    full = square(src, bbox, 0.02)
    icons = {}
    for size in SIZES:
        icons[size] = full.resize((size, size), Image.LANCZOS)
        icons[size].save(APP / f"shdm2-{size}.png")
    icons[256].save(
        APP / "shdm2.ico",
        sizes=[(s, s) for s in SIZES],
        append_images=[icons[s] for s in SIZES if s != 256],
    )
    for size in (16, 32, 48, 128):
        icons[size].save(EXT / f"icon-{size}.png")
    print("wrote", ", ".join(str(s) for s in SIZES), "+ shdm2.ico + extension icons")


if __name__ == "__main__":
    main()
