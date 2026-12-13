#!/usr/bin/env python3
"""Render LevelBench text dumps (--bench-dump) into PNG contact sheets.

usage: render.py DUMP_DIR OUT_DIR
One sheet per (level kind, seed): the sizes of that run side by side.
"""
import sys
from pathlib import Path
from PIL import Image, ImageDraw

# terrain value -> (fill colour, outline) ; dark = solid, blue = water, brown = floor
C = {
    0: (20, 16, 24), 46: (20, 40, 60),      # chasm
    4: (52, 44, 48), 12: (66, 56, 60), 45: (40, 34, 44),   # wall, deco wall, chasm wall
    1: (150, 128, 100), 9: (120, 96, 84), 14: (140, 118, 96), 24: (150, 128, 100), 3: (150, 128, 100),
    2: (96, 140, 70), 15: (56, 110, 48),
    63: (50, 96, 190), 43: (70, 60, 80), 44: (70, 60, 80),
    5: (190, 150, 70), 6: (190, 150, 70), 16: (150, 120, 90), 10: (200, 90, 70),
    7: (250, 250, 250), 8: (250, 80, 80), 25: (250, 80, 80), 26: (250, 80, 80),
    29: (230, 220, 90), 34: (90, 160, 240), 35: (170, 170, 180), 36: (170, 170, 180),
    41: (120, 70, 40), 42: (200, 120, 200), 11: (200, 120, 200), 13: (110, 80, 50),
}
TRAPS = set(range(17, 24)) | {27, 28, 30, 31, 32, 33, 37, 38, 39, 40}
DEFAULT = (255, 0, 255)

def colour(t, flags):
    if t in C:
        return C[t]
    if t in TRAPS:
        return (230, 60, 230)
    if 48 <= t < 63:
        return C[63]
    f = flags.get(t, 0)
    # unknown values are mod terrains: classify by flags
    if f & 0x200 or f & 0x08 and f & 0x100:
        return (230, 60, 230)
    if f & 0x40:
        return (50, 96, 190)
    if f & 0x10:
        return (52, 44, 48)
    if f & 0x80:
        return (20, 16, 24)
    if f & 0x01:
        return (190, 160, 120)
    return DEFAULT

def load(path):
    lines = path.read_text().split("\n")
    w, h, ent, ext = map(int, lines[0].split())
    grid = [list(map(int, l.split())) for l in lines[1:1 + h]]
    flags = {}
    for l in lines[2 + h:]:
        if ":" in l:
            v, f = l.split(":")
            flags[int(v)] = int(f)
    return w, h, ent, ext, grid, flags

def render(w, h, ent, ext, grid, flags, scale):
    img = Image.new("RGB", (w * scale, h * scale))
    px = img.load()
    for y in range(h):
        for x in range(w):
            c = colour(grid[y][x], flags)
            for dy in range(scale):
                for dx in range(scale):
                    px[x * scale + dx, y * scale + dy] = c
    d = ImageDraw.Draw(img)
    for cell, col in ((ent, (255, 255, 255)), (ext, (255, 0, 0))):
        if 0 <= cell < w * h:
            x, y = (cell % w) * scale, (cell // w) * scale
            d.rectangle([x, y, x + scale - 1, y + scale - 1], outline=col, width=2)
    return img

def main():
    dump, out = Path(sys.argv[1]), Path(sys.argv[2])
    out.mkdir(parents=True, exist_ok=True)
    sheets = {}
    for f in sorted(dump.glob("*.txt")):
        kind, sid, seed, side = f.stem.split("_"); seed = seed.lstrip("s")
        w, h, ent, ext, grid, flags = load(f)
        scale = max(1, 560 // max(w, h))
        sheets.setdefault((kind, sid, seed), []).append((int(side), f.stem, render(w, h, ent, ext, grid, flags, scale)))
    for (kind, sid, seed), tiles in sheets.items():
        tiles.sort()
        pad, top = 12, 28
        W = sum(t.width for _, _, t in tiles) + pad * (len(tiles) + 1)
        H = max(t.height for _, _, t in tiles) + top + pad
        sheet = Image.new("RGB", (W, H), (238, 238, 238))
        d = ImageDraw.Draw(sheet)
        x = pad
        for _, name, t in tiles:
            d.text((x, 6), name, fill=(20, 20, 20))
            sheet.paste(t, (x, top))
            x += t.width + pad
        d.text((pad, H - 14), "white box = entrance, red box = exit, purple = trap, magenta = unknown terrain", fill=(90, 90, 90))
        sheet.save(out / f"{kind}_{sid}_s{seed}.png")
        print(out / f"{kind}_{sid}_s{seed}.png")

main()
