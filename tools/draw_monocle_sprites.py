#!/usr/bin/env python3
"""Monocle + Polished Monocle: programmatic circle geometry.

Both sprites share one silhouette (lens circle center (7,8), outer ring
radius 5, glass radius 3) so they read as a pair; only palette + glints
differ. Chain = 3 single-pixel diagonal links up-right. Slots 24/25 of
items.png, guarded by an alpha scan.
"""
import math
import sys

from PIL import Image

ATLAS = "RemixedDungeon/src/main/assets/items.png"

im = Image.open(ATLAS).convert("RGBA")

FORCE = "--force" in sys.argv


def free(slot):
    x, y = (slot % 16) * 16, (slot // 16) * 16
    return im.crop((x, y, x + 16, y + 16)).getextrema()[3][1] == 0


if not FORCE:
    assert free(24) and free(25), "slots 24/25 not free"
else:
    for slot in (24, 25):
        x, y = (slot % 16) * 16, (slot // 16) * 16
        for yy in range(16):
            for xx in range(16):
                im.putpixel((x + xx, y + yy), (0, 0, 0, 0))

CX, CY = 7.0, 8.0          # lens center
R_OUT = 5.0                # outer ring edge
R_GLASS = 3.2              # glass radius
CHAIN = [(10, 4), (11, 3), (12, 2)]  # diagonal links, first sits in the rim band


def lens_pixels():
    """Classify each pixel in the 16x16 grid: outline / rim / glass / rim-in."""
    for y in range(16):
        for x in range(16):
            d = math.hypot(x + 0.5 - CX, y + 0.5 - CY)
            if d <= R_OUT + 0.15:
                if d > R_OUT - 1.0:
                    yield x, y, "rim"
                else:
                    yield x, y, "glass"


def draw(slot, rim_hi, rim_lo, glass, glass_hi, glint_pos, sparkle_pos):
    x0, y0 = (slot % 16) * 16, (slot // 16) * 16
    art = {}
    for x, y, kind in lens_pixels():
        art[(x, y)] = kind
    # outline: rim pixels adjacent to empty space stay dark rim (reads as outline)
    for (x, y), kind in list(art.items()):
        if kind == "rim":
            edge = any((x + dx, y + dy) not in art for dx in (-1, 0, 1) for dy in (-1, 0, 1))
            art[(x, y)] = "rim_out" if edge else "rim_in"
    for x, y in CHAIN:
        art[(x, y)] = "chain"
    # glint: white streak in the glass upper-left; sparkle adds a second
    # glint row (inside the glass - nothing outside the silhouette)
    gx, gy = glint_pos
    art[(gx, gy)] = "white"
    art[(gx + 1, gy)] = "glass_hi"
    art[(gx - 1, gy)] = "glass_hi"
    if sparkle_pos:
        sx, sy = sparkle_pos
        art[(sx, sy)] = "white"
        art[(sx, sy - 1)] = "glass_hi"

    pal = {
        "rim_out": (30, 28, 34, 255),
        "rim_in": rim_hi,
        "rim_dark": rim_lo,
        "glass": glass,
        "glass_hi": glass_hi,
        "chain": (176, 176, 186, 255),
        "white": (255, 255, 255, 255),
        "empty": (0, 0, 0, 0),
    }
    for (x, y), kind in art.items():
        if kind in ("rim_in",):
            # lower-right half of the ring reads darker (metal shading)
            kind = "rim_dark" if (x + 0.5 - CX) + (y + 0.5 - CY) > 1.2 else "rim_in"
        if kind == "glass" and (x + 0.5 - CX) + (y + 0.5 - CY) > 1.6:
            kind = "glass"  # keep glass flat, hi handled by glint only
        im.putpixel((x0 + x, y0 + y), pal[kind])


draw(24,
     rim_hi=(198, 148, 62, 255), rim_lo=(138, 96, 40, 255),
     glass=(88, 122, 140, 255), glass_hi=(148, 184, 198, 255),
     glint_pos=(5, 6), sparkle_pos=None)

draw(25,
     rim_hi=(232, 186, 96, 255), rim_lo=(168, 118, 48, 255),
     glass=(140, 210, 224, 255), glass_hi=(206, 240, 248, 255),
     glint_pos=(5, 6), sparkle_pos=(8, 6))

im.save(ATLAS)
print("drawn slots 24 (Monocle) 25 (PolishedMonocle)")
