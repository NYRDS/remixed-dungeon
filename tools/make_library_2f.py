#!/usr/bin/env python3
"""Generate the library upper floor (levelsDesc/Library_2F.json, bd klsx)
from the ground floor (Library_2021_03.json): same building shell and
tileset, one open reading room inside, no town door - the floor is reached
through the quest-gated portal and left through its receiver portal.

Visual layers are carried over per cell class (wall/floor) from the ground
floor palette so the custom town tileset still matches the terrain.
"""
import json
from collections import Counter

SRC = "RemixedDungeon/src/main/assets/levelsDesc/Library_2021_03.json"
DST = "RemixedDungeon/src/main/assets/levelsDesc/Library_2F.json"

W, H = 20, 18
DOOR = (4, 16)

# interior shelf partitions: (row, col_from, col_to)
SHELVES = [(6, 5, 7), (6, 12, 14), (10, 5, 7), (10, 12, 14)]

src = json.load(open(SRC))
m = src["map"][:]

layer_keys = ["baseTileVar", "decoTileVar", "deco2TileVar", "roofBaseTileVar"]
layers = {k: src[k][:] for k in layer_keys}

# per-terrain palettes from the source (mode of each layer value per terrain)
palette = {t: {} for t in set(m)}
for k in layer_keys:
    for i, t in enumerate(m):
        palette[t].setdefault(k, Counter())[layers[k][i]] += 1
common = {t: {k: c.most_common(1)[0][0] for k, c in pal.items()}
          for t, pal in palette.items()}

wall_palette = common[4]
floor_palette = common[1]

changes = 0


def set_cell(x, y, terrain):
    global changes
    i = x + y * W
    old = m[i]
    if old == terrain:
        return
    m[i] = terrain
    changes += 1
    pal = wall_palette if terrain == 4 else floor_palette
    for k in layer_keys:
        layers[k][i] = pal[k]


# open the interior (rows 3..12, cols 2..17) - one reading room
for y in range(3, 13):
    for x in range(2, 18):
        set_cell(x, y, 1)

# shelf partitions back in
for r, c0, c1 in SHELVES:
    for x in range(c0, c1 + 1):
        set_cell(x, r, 4)

# seal the town door: the upper floor is portal-only
set_cell(DOOR[0], DOOR[1], 4)

out = dict(src)
out["map"] = m
out.update(layers)
out["entrance"] = [16, 16]
out["mobs"] = []
out["objects"] = [
    {"kind": "PortalGateReceiver", "x": 17, "y": 16},
    {"kind": "LibraryBook", "x": 3, "y": 3},
    {"kind": "LibraryBook", "x": 16, "y": 3},
    {"kind": "LibraryBook", "x": 9, "y": 8},
]

json.dump(out, open(DST, "w"))

# sanity render
chars = {0: "#", 1: ".", 4: "+", 7: "+"}
for y in range(H):
    print("".join(chars.get(m[x + y * W], "?") for x in range(W)))
print("cells changed:", changes)
