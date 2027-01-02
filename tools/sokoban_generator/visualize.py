#!/usr/bin/env python3
"""Render PNG visualizations and an interactive HTML player for Sokoban samples.

Reads puzzle JSON files produced by ``generator.py --json`` and writes:
  * <name>-puzzle.png    - large initial puzzle board with legend and stats
  * <name>-solution.png  - storyboard with the initial board and every push
  * sokoban-solutions.html - self-contained interactive move-by-move player
"""

from __future__ import annotations

import argparse
import json
import math
import sys
from pathlib import Path
from typing import Dict, List, Optional, Sequence, Tuple

from PIL import Image, ImageDraw, ImageFont

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import generator as g  # noqa: E402

# Palette
BG = (15, 20, 31)
PANEL_BG = (24, 33, 49)
PANEL_EDGE = (55, 70, 95)
TEXT = (238, 244, 255)
MUTED = (148, 163, 184)
FLOOR_A = (222, 229, 238)
FLOOR_B = (210, 219, 231)
FLOOR_LINE = (190, 202, 216)
WALL = (52, 64, 84)
WALL_EDGE = (78, 94, 118)
WALL_HIGHLIGHT = (95, 114, 142)
PIT = (4, 8, 17)
PIT_RIM = (71, 85, 105)
GOAL_BLUE = (37, 99, 235)
GOAL_LIGHT = (147, 197, 253)
CRATE = (180, 83, 9)
CRATE_DARK = (120, 53, 15)
CRATE_LIGHT = (217, 119, 6)
CRATE_ON_GOAL = (180, 83, 9)
GOLD = (251, 191, 36)
GOLD_DARK = (161, 98, 7)
PLAYER_BLUE = (14, 165, 233)
PLAYER_DARK = (3, 105, 161)
PLAYER_LIGHT = (224, 242, 254)
SOLVED_GREEN = (74, 222, 128)
ARROWS = {"U": "↑", "R": "→", "D": "↓", "L": "←"}

_FONT_CACHE: Dict[Tuple[int, bool], ImageFont.FreeTypeFont] = {}
_FONT_PATHS = {
    False: [
        "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
        "/usr/share/fonts/truetype/dejavu/DejaVuSansCondensed.ttf",
    ],
    True: [
        "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
        "/usr/share/fonts/truetype/dejavu/DejaVuSansCondensed-Bold.ttf",
    ],
}


def font(size: int, bold: bool = False) -> ImageFont.FreeTypeFont:
    key = (size, bold)
    if key in _FONT_CACHE:
        return _FONT_CACHE[key]
    f: Optional[ImageFont.FreeTypeFont] = None
    for path in _FONT_PATHS[bold]:
        if Path(path).exists():
            try:
                f = ImageFont.truetype(path, size)
                break
            except OSError:
                pass
    if f is None:
        f = ImageFont.load_default()
    _FONT_CACHE[key] = f  # type: ignore[assignment]
    return f  # type: ignore[return-value]


def text_size(draw: ImageDraw.ImageDraw, text: str, fnt) -> Tuple[int, int]:
    box = draw.textbbox((0, 0), text, font=fnt)
    return box[2] - box[0], box[3] - box[1]


SHAPE_LABELS = {
    "rect": "",
    "l": " · L-shape",
    "t": " · T-shape",
    "plus": " · plus-shape",
    "octagon": " · octagon",
}


def board_title(data: dict) -> str:
    shape = data.get("shape", "rect")
    return f"{data['width']}×{data['height']}{SHAPE_LABELS.get(shape, ' · ' + shape)}"


def draw_centered(
    draw: ImageDraw.ImageDraw, cx: float, cy: float, text: str, fnt, fill
) -> None:
    tw, th = text_size(draw, text, fnt)
    draw.text((cx - tw / 2, cy - th / 2), text, font=fnt, fill=fill)


def draw_board(
    draw: ImageDraw.ImageDraw,
    ox: int,
    oy: int,
    tile: int,
    board: g.Board,
    crates_mask: int,
    player: int,
    highlight: Optional[int] = None,
    solved: bool = False,
) -> None:
    gw, gh = board.grid_width, board.grid_height
    for y in range(gh):
        for x in range(gw):
            pos = y * gw + x
            bit = 1 << pos
            left = ox + x * tile
            top = oy + y * tile
            right = left + tile
            bottom = top + tile

            is_wall = bool(board.walls_mask & bit)
            is_pit = bool(board.pits_mask & bit)
            is_goal = bool(board.goals_mask & bit)

            if is_wall:
                draw.rectangle([left, top, right - 1, bottom - 1], fill=WALL)
                if tile >= 10:
                    draw.rectangle(
                        [left + 1, top + 1, right - 2, bottom - 2],
                        outline=WALL_EDGE,
                    )
                    # brick-like detail
                    if tile >= 14:
                        mid_y = top + tile // 2
                        draw.line([left + 2, mid_y, right - 3, mid_y], fill=WALL_EDGE)
                        off = tile // 3
                        draw.line(
                            [left + off, top + 2, left + off, mid_y], fill=WALL_EDGE
                        )
                        draw.line(
                            [left + tile - off, mid_y, left + tile - off, bottom - 2],
                            fill=WALL_EDGE,
                        )
                continue

            # floor cell
            base = FLOOR_A if (x + y) % 2 == 0 else FLOOR_B
            draw.rectangle([left, top, right - 1, bottom - 1], fill=base)
            if tile >= 12:
                draw.rectangle(
                    [left, top, right - 1, bottom - 1], outline=FLOOR_LINE, width=1
                )

            if is_pit:
                cx = left + tile / 2
                cy = top + tile / 2
                r = tile * 0.34
                draw.ellipse(
                    [cx - r, cy - r, cx + r, cy + r],
                    fill=PIT,
                    outline=PIT_RIM,
                    width=max(1, tile // 14),
                )
                if tile >= 16:
                    r2 = tile * 0.2
                    draw.arc(
                        [cx - r2, cy - r2, cx + r2, cy + r2],
                        200,
                        320,
                        fill=(100, 116, 139),
                        width=1,
                    )
                continue

            if is_goal:
                cx = left + tile / 2
                cy = top + tile / 2
                r1 = tile * 0.30
                r2 = tile * 0.16
                draw.ellipse(
                    [cx - r1, cy - r1, cx + r1, cy + r1],
                    outline=GOAL_BLUE,
                    width=max(1, tile // 10),
                )
                draw.ellipse(
                    [cx - r2, cy - r2, cx + r2, cy + r2], fill=GOAL_LIGHT
                )

            if crates_mask & bit:
                draw_crate(draw, left, top, tile, is_goal, highlight == pos)
            elif pos == player:
                draw_player(draw, left, top, tile, highlight == pos)

    if highlight is not None:
        hx = highlight % gw
        hy = highlight // gw
        left = ox + hx * tile
        top = oy + hy * tile
        pad = max(1, tile // 15)
        draw.rectangle(
            [left + pad, top + pad, left + tile - pad - 1, top + tile - pad - 1],
            outline=GOLD,
            width=max(2, tile // 12),
        )
    if solved:
        draw.rectangle(
            [ox - 1, oy - 1, ox + gw * tile, oy + gh * tile],
            outline=SOLVED_GREEN,
            width=max(2, tile // 12),
        )


def draw_crate(
    draw: ImageDraw.ImageDraw,
    left: int,
    top: int,
    tile: int,
    on_goal: bool,
    highlighted: bool = False,
) -> None:
    pad = max(1, tile // 8)
    x0, y0, x1, y1 = left + pad, top + pad, left + tile - pad, top + tile - pad
    body = CRATE_ON_GOAL if on_goal else CRATE
    edge = GOLD if on_goal else CRATE_DARK
    draw.rounded_rectangle(
        [x0, y0, x1, y1], radius=max(1, tile // 9), fill=body, outline=edge,
        width=max(1, tile // 12),
    )
    inner_pad = max(1, tile // 5)
    ix0, iy0, ix1, iy1 = x0 + inner_pad, y0 + inner_pad, x1 - inner_pad, y1 - inner_pad
    if ix1 > ix0 and iy1 > iy0:
        draw.rectangle([ix0, iy0, ix1, iy1], outline=CRATE_DARK, width=max(1, tile // 18))
        if tile >= 14:
            draw.line([ix0, iy0, ix1, iy1], fill=CRATE_DARK)
            draw.line([ix1, iy0, ix0, iy1], fill=CRATE_DARK)
            # highlight slat
            draw.line([x0 + pad, y0 + 2, x1 - pad, y0 + 2], fill=CRATE_LIGHT)
    if highlighted:
        draw.rectangle(
            [left + 1, top + 1, left + tile - 2, top + tile - 2],
            outline=GOLD,
            width=max(1, tile // 10),
        )


def draw_player(
    draw: ImageDraw.ImageDraw,
    left: int,
    top: int,
    tile: int,
    highlighted: bool = False,
) -> None:
    cx = left + tile / 2
    if tile >= 18:
        # stylized little explorer: round head + body
        body_r = tile * 0.28
        draw.ellipse(
            [cx - body_r, top + tile * 0.38, cx + body_r, top + tile * 0.86],
            fill=PLAYER_BLUE,
            outline=PLAYER_DARK,
            width=max(1, tile // 16),
        )
        head_r = tile * 0.17
        draw.ellipse(
            [cx - head_r, top + tile * 0.16, cx + head_r, top + tile * 0.16 + 2 * head_r],
            fill=PLAYER_LIGHT,
            outline=PLAYER_DARK,
            width=max(1, tile // 18),
        )
        # small feet
        draw.rectangle(
            [left + tile * 0.34, top + tile * 0.82, left + tile * 0.47, top + tile * 0.92],
            fill=PLAYER_DARK,
        )
        draw.rectangle(
            [left + tile * 0.53, top + tile * 0.82, left + tile * 0.66, top + tile * 0.92],
            fill=PLAYER_DARK,
        )
    else:
        r = tile * 0.29
        cy = top + tile / 2
        draw.ellipse(
            [cx - r, cy - r, cx + r, cy + r],
            fill=PLAYER_BLUE,
            outline=PLAYER_DARK,
            width=max(1, tile // 10),
        )
        r2 = tile * 0.11
        draw.ellipse(
            [cx - r2, cy - r2, cx + r2, cy + r2], fill=PLAYER_LIGHT
        )
    if highlighted:
        draw.rectangle(
            [left + 1, top + 1, left + tile - 2, top + tile - 2],
            outline=GOLD,
            width=max(1, tile // 10),
        )


def collect_push_states(
    board: g.Board, solution: str
) -> List[dict]:
    states = [
        {
            "crates": board.crates_mask,
            "player": board.player,
            "push_no": 0,
            "move_no": 0,
            "dir": None,
            "moved_to": None,
        }
    ]
    crates = board.crates_mask
    player = board.player
    pushes = 0
    for move_no, ch in enumerate(solution, start=1):
        d = g.MOVE_CHARS.index(ch)
        nxt = board.neighbors[player][d]
        if nxt < 0:
            raise ValueError(f"solution walks through wall at move {move_no}")
        if crates & (1 << nxt):
            dest = board.neighbors[nxt][d]
            if dest < 0 or (crates & (1 << dest)):
                raise ValueError(f"invalid push at move {move_no}")
            crates = (crates & ~(1 << nxt)) | (1 << dest)
            pushes += 1
            states.append(
                {
                    "crates": crates,
                    "player": nxt,
                    "push_no": pushes,
                    "move_no": move_no,
                    "dir": ch,
                    "moved_to": dest,
                }
            )
            player = nxt
        else:
            player = nxt
    if crates != board.goals_mask:
        raise ValueError("solution does not finish on the goals")
    return states


def render_puzzle_png(
    data: dict, board: g.Board, out_path: Path
) -> None:
    gw, gh = board.grid_width, board.grid_height
    tile = max(24, min(42, 620 // max(gw, gh)))
    board_w, board_h = gw * tile, gh * tile
    margin = 34
    title_h = 78
    legend_h = 58
    width = board_w + margin * 2
    height = title_h + board_h + legend_h + margin

    img = Image.new("RGB", (width, height), BG)
    draw = ImageDraw.Draw(img)

    title = f"Sokoban {board_title(data)}  ·  seed {data['seed']}"
    draw.text((margin, 20), title, font=font(25, True), fill=TEXT)
    min_pushes = data.get("min_pushes")
    moves_opt = data.get("moves_optimal", False)
    push_note = f"{data['pushes']} pushes"
    if min_pushes is not None and min_pushes != data["pushes"]:
        push_note += f" (min {min_pushes})"
    subtitle = (
        f"{data['crates']} crates  ·  {data['obstacles']['walls']} walls  ·  "
        f"{data['obstacles']['pits']} pits  ·  {push_note}  ·  "
        f"{data['solution_moves']} moves"
        + (" (optimal)" if moves_opt else " in stored solution")
    )
    draw.text((margin, 51), subtitle, font=font(13), fill=MUTED)

    # panel frame
    draw.rounded_rectangle(
        [margin - 8, title_h - 8, margin + board_w + 8, title_h + board_h + 8],
        radius=8,
        fill=PANEL_BG,
        outline=PANEL_EDGE,
        width=2,
    )
    draw_board(
        draw,
        margin,
        title_h,
        tile,
        board,
        board.crates_mask,
        board.player,
    )

    # legend
    ly = title_h + board_h + 22
    items = [
        ("wall", "wall", WALL),
        ("pit", "pit", PIT),
        ("goal", "goal", GOAL_BLUE),
        ("crate", "crate", CRATE),
        ("player", "player", PLAYER_BLUE),
    ]
    lx = margin
    box = 22
    for kind, label, color in items:
        draw.rounded_rectangle([lx, ly, lx + box, ly + box], radius=4, fill=PANEL_BG, outline=PANEL_EDGE)
        if kind == "wall":
            draw.rectangle([lx + 3, ly + 3, lx + box - 4, ly + box - 4], fill=WALL, outline=WALL_EDGE)
        elif kind == "pit":
            draw.ellipse([lx + 4, ly + 4, lx + box - 5, ly + box - 5], fill=PIT, outline=PIT_RIM)
        elif kind == "goal":
            draw.ellipse([lx + 4, ly + 4, lx + box - 5, ly + box - 5], outline=GOAL_BLUE, width=2)
            draw.ellipse([lx + 8, ly + 8, lx + box - 9, ly + box - 9], fill=GOAL_LIGHT)
        elif kind == "crate":
            draw.rounded_rectangle([lx + 3, ly + 3, lx + box - 4, ly + box - 4], radius=3, fill=CRATE, outline=CRATE_DARK)
            draw.line([lx + 6, ly + 6, lx + box - 7, ly + box - 7], fill=CRATE_DARK)
            draw.line([lx + box - 7, ly + 6, lx + 6, ly + box - 7], fill=CRATE_DARK)
        else:
            draw.ellipse([lx + 4, ly + 4, lx + box - 5, ly + box - 5], fill=PLAYER_BLUE, outline=PLAYER_DARK)
            draw.ellipse([lx + 8, ly + 8, lx + box - 9, ly + box - 9], fill=PLAYER_LIGHT)
        draw.text((lx + box + 7, ly + 3), label, font=font(12), fill=TEXT)
        lx += box + 7 + text_size(draw, label, font(12))[0] + 20

    img.save(out_path)


def render_solution_png(
    data: dict, board: g.Board, states: List[dict], out_path: Path
) -> None:
    gw, gh = board.grid_width, board.grid_height
    tile = 13 if gw <= 14 else 10
    panel = gw * tile
    header_h = 20
    gap = 15
    margin = 30
    title_h = 62
    footer_h = 32
    count = len(states)
    cols = 6 if count <= 48 else 7
    rows = math.ceil(count / cols)
    width = margin * 2 + cols * panel + (cols - 1) * gap
    height = title_h + rows * (header_h + panel + gap) + footer_h

    img = Image.new("RGB", (width, height), BG)
    draw = ImageDraw.Draw(img)
    title = f"Solution storyboard  ·  Sokoban {board_title(data)} seed {data['seed']}"
    draw.text((margin, 14), title, font=font(23, True), fill=TEXT)
    moves_opt = data.get("moves_optimal", False)
    subtitle = (
        f"Initial board + every push ({data['pushes']} pushes, {data['solution_moves']} moves"
        + (" optimal" if moves_opt else "")
        + " total). Gold outline = crate just moved; full walking path is in the interactive HTML."
    )
    draw.text((margin, 43), subtitle, font=font(11), fill=MUTED)

    for i, st in enumerate(states):
        col = i % cols
        row = i // cols
        x0 = margin + col * (panel + gap)
        y0 = title_h + row * (header_h + panel + gap)
        solved = st["crates"] == board.goals_mask
        if i == 0:
            header = "Start"
            color = MUTED
        else:
            arrow = ARROWS[st["dir"]]
            header = f"Push {st['push_no']:02d} {arrow} move {st['move_no']}"
            color = SOLVED_GREEN if solved else GOLD
            if solved:
                header += " · solved"
        draw.text((x0, y0 + 3), header, font=font(11, True), fill=color)

        draw.rounded_rectangle(
            [x0 - 3, y0 + header_h - 2, x0 + panel + 3, y0 + header_h + panel + 3],
            radius=5,
            fill=PANEL_BG,
            outline=SOLVED_GREEN if solved else PANEL_EDGE,
            width=2 if solved else 1,
        )
        draw_board(
            draw,
            x0,
            y0 + header_h,
            tile,
            board,
            st["crates"],
            st["player"],
            highlight=st["moved_to"],
            solved=solved and i == len(states) - 1,
        )

    foot = (
        f"Generated from {board_title(data).lstrip(' · ')} seed {data['seed']} · score {data['score']} · "
        f"moves_optimal={moves_opt} push_minimal={data['push_minimal']}"
        + (f" · detour={data['detour']}" if 'detour' in data else "")
    )
    draw.text((margin, height - footer_h + 6), foot, font=font(11), fill=MUTED)
    img.save(out_path)


def build_html(samples: List[dict]) -> str:
    payload = []
    for data in samples:
        payload.append(
            {
                "id": data.get("id", f"{data['width']}x{data['height']}-seed{data['seed']}"),
                "width": data["width"],
                "height": data["height"],
                "shape": data.get("shape", "rect"),
                "seed": data["seed"],
                "crates": data["crates"],
                "obstacles": data["obstacles"],
                "pushes": data["pushes"],
                "min_pushes": data.get("min_pushes"),
                "solution_moves": data["solution_moves"],
                "moves_optimal": data.get("moves_optimal", False),
                "push_minimal": data["push_minimal"],
                "detour": data.get("detour"),
                "score": data["score"],
                "rows": data["ascii"],
                "solution": data["solution"],
            }
        )
    data_json = json.dumps(payload, ensure_ascii=False)
    return f"""<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Sokoban generator — puzzle &amp; solution visualizations</title>
<style>
  :root {{
    --bg: #0f141f;
    --card: #172131;
    --edge: #334155;
    --text: #eef4ff;
    --muted: #94a3b8;
    --gold: #fbbf24;
    --gold-dark: #a16207;
    --blue: #38bdf8;
    --green: #4ade80;
    --crate: #b45309;
    --crate-dark: #78350f;
    --wall: #344054;
    --wall-edge: #4e5e76;
    --floor-a: #dee5ee;
    --floor-b: #d2dbe7;
  }}
  * {{ box-sizing: border-box; }}
  body {{
    margin: 0; padding: 28px;
    background: radial-gradient(circle at 15% 0%, #1e293b 0, var(--bg) 50%);
    color: var(--text);
    font-family: "DejaVu Sans", system-ui, -apple-system, Segoe UI, sans-serif;
  }}
  h1 {{ margin: 0 0 6px; font-size: 26px; letter-spacing: -0.4px; }}
  .page-sub {{ color: var(--muted); margin: 0 0 22px; font-size: 14px; }}
  .cards {{ display: grid; grid-template-columns: repeat(auto-fit, minmax(430px, 1fr)); gap: 22px; align-items: start; }}
  .card {{ background: linear-gradient(180deg, #1a2537, var(--card)); border: 1px solid var(--edge); border-radius: 14px; padding: 18px; box-shadow: 0 16px 44px rgba(0,0,0,0.35); }}
  .card h2 {{ margin: 0 0 4px; font-size: 19px; }}
  .meta {{ color: var(--muted); font-size: 13px; margin-bottom: 12px; line-height: 1.45; }}
  .canvas-wrap {{ display: flex; justify-content: center; background: #0b1019; border: 1px solid #263246; border-radius: 10px; padding: 10px; }}
  canvas {{ display: block; max-width: 100%; height: auto; border-radius: 6px; }}
  .status {{ display: flex; flex-wrap: wrap; gap: 8px 14px; align-items: center; margin: 12px 2px 8px; font-size: 13px; color: var(--muted); min-height: 24px; }}
  .pill {{ border: 1px solid var(--edge); background: #0f1724; border-radius: 999px; padding: 3px 10px; color: var(--text); font-size: 12px; }}
  .pill.gold {{ border-color: var(--gold-dark); color: var(--gold); }}
  .pill.green {{ border-color: #166534; color: var(--green); background: #052e1a; }}
  .scrub {{ width: 100%; accent-color: var(--gold); margin: 4px 0 10px; }}
  .controls {{ display: flex; flex-wrap: wrap; gap: 8px; align-items: center; }}
  button, select {{
    background: #0f1724; color: var(--text); border: 1px solid var(--edge);
    border-radius: 8px; padding: 7px 11px; font-size: 13px; cursor: pointer;
  }}
  button:hover, select:hover {{ border-color: var(--gold-dark); }}
  button.primary {{ background: #1d4ed8; border-color: #2563eb; }}
  button.primary:hover {{ background: #2563eb; }}
  .speed {{ margin-left: auto; color: var(--muted); font-size: 12px; display: flex; align-items: center; gap: 6px; }}
  .legend {{ display: flex; flex-wrap: wrap; gap: 10px 16px; margin-top: 12px; color: var(--muted); font-size: 12px; }}
  .lg {{ display: inline-flex; align-items: center; gap: 6px; }}
  .swatch {{ width: 15px; height: 15px; border-radius: 3px; display: inline-block; border: 1px solid #475569; }}
  .sw-wall {{ background: var(--wall); }}
  .sw-pit {{ background: #020617; border-radius: 50%; }}
  .sw-goal {{ background: transparent; border: 2px solid #2563eb; border-radius: 50%; }}
  .sw-crate {{ background: var(--crate); border-color: var(--crate-dark); }}
  .sw-player {{ background: var(--blue); border-color: #0369a1; border-radius: 50%; }}
  .footnote {{ color: var(--muted); font-size: 12px; margin-top: 22px; }}
</style>
</head>
<body>
<h1>Sokoban generator — puzzle &amp; solution visualizations</h1>
<p class="page-sub">Standalone generator samples · step through every move, watch pushes, or scrub to any point in the solution.</p>
<div class="cards" id="cards"></div>
<div class="legend" style="margin-top:18px">
  <span class="lg"><span class="swatch sw-wall"></span>wall</span>
  <span class="lg"><span class="swatch sw-pit"></span>pit / hole</span>
  <span class="lg"><span class="swatch sw-goal"></span>goal</span>
  <span class="lg"><span class="swatch sw-crate"></span>crate</span>
  <span class="lg"><span class="swatch sw-player"></span>player</span>
  <span class="lg">gold outline = crate just moved</span>
</div>
<p class="footnote">Generated from <code>tools/sokoban_generator/visualize.py</code>. Full move strings replay verified by the generator tests.</p>
<script>
const PUZZLES = {data_json};
const COLORS = {{
  bg: '#0b1019', panel: '#172131', wall: '#344054', wallEdge: '#4e5e76',
  floorA: '#dee5ee', floorB: '#d2dbe7', floorLine: '#c2ccd8',
  pit: '#040811', pitRim: '#475569', goal: '#2563eb', goalLight: '#93c5fd',
  crate: '#b45309', crateDark: '#78350f', crateLight: '#d97706',
  gold: '#fbbf24', goldDark: '#a16207', blue: '#0ea5e9', blueDark: '#0369a1',
  blueLight: '#e0f2fe', green: '#4ade80', muted: '#94a3b8', text: '#eef4ff'
}};
const DIRS = {{
  U: [0, -1], R: [1, 0], D: [0, 1], L: [-1, 0]
}};
const SHAPE_LABELS_JS = {{
  rect: '', l: ' · L-shape', t: ' · T-shape', plus: ' · plus-shape', octagon: ' · octagon'
}};

function parseBoard(rows) {{
  const H = rows.length, W = rows[0].length;
  const walls = new Set(), pits = new Set(), goals = new Set(), crates = new Set();
  let player = null;
  for (let y = 0; y < H; y++) {{
    for (let x = 0; x < W; x++) {{
      const ch = rows[y][x];
      const k = y * W + x;
      if (ch === '#') walls.add(k);
      else if (ch === 'x' || ch === 'X') pits.add(k);
      if (ch === '.' || ch === '+' || ch === '*') goals.add(k);
      if (ch === '$' || ch === '*') crates.add(k);
      if (ch === '@' || ch === '+') player = k;
    }}
  }}
  return {{ W, H, walls, pits, goals, crates, player }};
}}

function buildFrames(puzzle) {{
  const init = parseBoard(puzzle.rows);
  const frames = [{{ crates: Array.from(init.crates), player: init.player, moveNo: 0, pushNo: 0, push: false, dir: null, movedFrom: null, movedTo: null }}];
  let crates = new Set(init.crates);
  let player = init.player;
  let pushNo = 0;
  for (let i = 0; i < puzzle.solution.length; i++) {{
    const ch = puzzle.solution[i];
    const [dx, dy] = DIRS[ch];
    const W = init.W;
    const px = player % W, py = Math.floor(player / W);
    const nx = px + dx, ny = py + dy;
    const nk = ny * W + nx;
    let pushed = false, movedFrom = null, movedTo = null;
    if (crates.has(nk)) {{
      const bx = nx + dx, by = ny + dy;
      const bk = by * W + bx;
      crates.delete(nk);
      crates.add(bk);
      pushNo += 1;
      pushed = true;
      movedFrom = nk;
      movedTo = bk;
    }}
    player = nk;
    frames.push({{ crates: Array.from(crates), player, moveNo: i + 1, pushNo, push: pushed, dir: ch, movedFrom, movedTo }});
  }}
  return {{ init, frames }};
}}

function roundRect(ctx, x, y, w, h, r) {{
  r = Math.min(r, w / 2, h / 2);
  ctx.beginPath();
  ctx.moveTo(x + r, y);
  ctx.arcTo(x + w, y, x + w, y + h, r);
  ctx.arcTo(x + w, y + h, x, y + h, r);
  ctx.arcTo(x, y + h, x, y, r);
  ctx.arcTo(x, y, x + w, y, r);
  ctx.closePath();
}}

function drawBoard(ctx, init, frame, tile) {{
  const W = init.W, H = init.H;
  const crates = new Set(frame.crates);
  ctx.clearRect(0, 0, W * tile, H * tile);
  for (let y = 0; y < H; y++) {{
    for (let x = 0; x < W; x++) {{
      const k = y * W + x;
      const left = x * tile, top = y * tile;
      if (init.walls.has(k)) {{
        ctx.fillStyle = COLORS.wall;
        ctx.fillRect(left, top, tile, tile);
        if (tile >= 12) {{
          ctx.strokeStyle = COLORS.wallEdge;
          ctx.lineWidth = 1;
          ctx.strokeRect(left + 1.5, top + 1.5, tile - 3, tile - 3);
          if (tile >= 20) {{
            ctx.beginPath();
            ctx.moveTo(left + 3, top + tile / 2);
            ctx.lineTo(left + tile - 3, top + tile / 2);
            ctx.stroke();
            ctx.beginPath();
            ctx.moveTo(left + tile / 3, top + 3);
            ctx.lineTo(left + tile / 3, top + tile / 2);
            ctx.stroke();
          }}
        }}
        continue;
      }}
      ctx.fillStyle = ((x + y) % 2 === 0) ? COLORS.floorA : COLORS.floorB;
      ctx.fillRect(left, top, tile, tile);
      ctx.strokeStyle = COLORS.floorLine;
      ctx.lineWidth = 1;
      ctx.strokeRect(left + 0.5, top + 0.5, tile - 1, tile - 1);
      if (init.pits.has(k)) {{
        const cx = left + tile / 2, cy = top + tile / 2, r = tile * 0.34;
        ctx.fillStyle = COLORS.pit;
        ctx.beginPath();
        ctx.arc(cx, cy, r, 0, Math.PI * 2);
        ctx.fill();
        ctx.strokeStyle = COLORS.pitRim;
        ctx.lineWidth = Math.max(1, tile / 20);
        ctx.stroke();
        continue;
      }}
      if (init.goals.has(k)) {{
        const cx = left + tile / 2, cy = top + tile / 2;
        ctx.strokeStyle = COLORS.goal;
        ctx.lineWidth = Math.max(1.5, tile / 14);
        ctx.beginPath();
        ctx.arc(cx, cy, tile * 0.30, 0, Math.PI * 2);
        ctx.stroke();
        ctx.fillStyle = COLORS.goalLight;
        ctx.beginPath();
        ctx.arc(cx, cy, tile * 0.14, 0, Math.PI * 2);
        ctx.fill();
      }}
      if (crates.has(k)) {{
        const onGoal = init.goals.has(k);
        const pad = Math.max(1.5, tile * 0.13);
        ctx.fillStyle = COLORS.crate;
        ctx.strokeStyle = onGoal ? COLORS.gold : COLORS.crateDark;
        ctx.lineWidth = Math.max(1.5, tile / 16);
        roundRect(ctx, left + pad, top + pad, tile - 2 * pad, tile - 2 * pad, Math.max(2, tile * 0.11));
        ctx.fill();
        ctx.stroke();
        if (tile >= 13) {{
          const p2 = pad + tile * 0.17;
          ctx.strokeStyle = COLORS.crateDark;
          ctx.lineWidth = Math.max(1, tile / 28);
          ctx.beginPath();
          ctx.moveTo(left + p2, top + p2);
          ctx.lineTo(left + tile - p2, top + tile - p2);
          ctx.moveTo(left + tile - p2, top + p2);
          ctx.lineTo(left + p2, top + tile - p2);
          ctx.stroke();
          ctx.strokeStyle = COLORS.crateLight;
          ctx.beginPath();
          ctx.moveTo(left + pad + 2, top + pad + 2);
          ctx.lineTo(left + tile - pad - 2, top + pad + 2);
          ctx.stroke();
        }}
      }} else if (k === frame.player) {{
        const cx = left + tile / 2;
        if (tile >= 20) {{
          ctx.fillStyle = COLORS.blue;
          ctx.strokeStyle = COLORS.blueDark;
          ctx.lineWidth = Math.max(1, tile / 20);
          ctx.beginPath();
          ctx.ellipse(cx, top + tile * 0.63, tile * 0.27, tile * 0.23, 0, 0, Math.PI * 2);
          ctx.fill(); ctx.stroke();
          ctx.fillStyle = COLORS.blueLight;
          ctx.beginPath();
          ctx.arc(cx, top + tile * 0.31, tile * 0.16, 0, Math.PI * 2);
          ctx.fill(); ctx.stroke();
        }} else {{
          ctx.fillStyle = COLORS.blue;
          ctx.strokeStyle = COLORS.blueDark;
          ctx.lineWidth = Math.max(1, tile / 14);
          ctx.beginPath();
          ctx.arc(cx, top + tile / 2, tile * 0.29, 0, Math.PI * 2);
          ctx.fill(); ctx.stroke();
          ctx.fillStyle = COLORS.blueLight;
          ctx.beginPath();
          ctx.arc(cx, top + tile / 2, tile * 0.10, 0, Math.PI * 2);
          ctx.fill();
        }}
      }}
      if (frame.movedTo === k) {{
        ctx.strokeStyle = COLORS.gold;
        ctx.lineWidth = Math.max(2, tile / 11);
        ctx.strokeRect(left + 1.5, top + 1.5, tile - 3, tile - 3);
      }}
    }}
  }}
}}

function setupCard(puzzle) {{
  const {{ init, frames }} = buildFrames(puzzle);
  const card = document.createElement('section');
  card.className = 'card';
  const maxIndex = frames.length - 1;
  const tile = Math.floor(430 / init.W);
  const canvasSize = tile * init.W;
  card.innerHTML = `
    <h2>Sokoban ${{puzzle.width}}×${{puzzle.height}}${{SHAPE_LABELS_JS[puzzle.shape] || ''}} · seed ${{puzzle.seed}}</h2>
    <div class="meta">${{puzzle.crates}} crates · ${{puzzle.obstacles.walls}} walls · ${{puzzle.obstacles.pits}} pits ·
      ${{puzzle.pushes}} pushes${{puzzle.min_pushes != null && puzzle.min_pushes != puzzle.pushes ? ' (min ' + puzzle.min_pushes + ')' : ''}} ·
      ${{puzzle.solution_moves}} moves${{puzzle.moves_optimal ? ' optimal' : ''}} · score ${{puzzle.score}}
      ${{puzzle.detour != null ? ' · detour ' + puzzle.detour : ''}}
      ${{puzzle.moves_optimal || puzzle.push_minimal ? '' : ' · verified proof solution'}}</div>
    <div class="canvas-wrap"><canvas width="${{canvasSize}}" height="${{canvasSize}}"></canvas></div>
    <div class="status">
      <span class="pill" data-role="step">Step 0 / ${{maxIndex}}</span>
      <span class="pill" data-role="move">Move —</span>
      <span class="pill" data-role="push">Pushes 0 / ${{puzzle.pushes}}</span>
      <span class="pill green" data-role="solved" style="display:none">Solved!</span>
    </div>
    <input class="scrub" type="range" min="0" max="${{maxIndex}}" value="0" step="1">
    <div class="controls">
      <button data-act="play" class="primary">▶ Play</button>
      <button data-act="prev">◀ Step</button>
      <button data-act="next">Step ▶</button>
      <button data-act="reset">⟲ Reset</button>
      <label class="speed">Speed
        <select data-role="speed">
          <option value="140">0.5×</option>
          <option value="80" selected>1×</option>
          <option value="45">2×</option>
          <option value="20">4×</option>
        </select>
      </label>
    </div>`;
  const canvas = card.querySelector('canvas');
  const ctx = canvas.getContext('2d');
  const scrub = card.querySelector('.scrub');
  const stepPill = card.querySelector('[data-role="step"]');
  const movePill = card.querySelector('[data-role="move"]');
  const pushPill = card.querySelector('[data-role="push"]');
  const solvedPill = card.querySelector('[data-role="solved"]');
  const playBtn = card.querySelector('[data-act="play"]');
  const speedSel = card.querySelector('[data-role="speed"]');
  let index = 0;
  let timer = null;

  function render() {{
    const frame = frames[index];
    drawBoard(ctx, init, frame, tile);
    scrub.value = String(index);
    stepPill.textContent = `Step ${{index}} / ${{maxIndex}}`;
    movePill.textContent = frame.dir ? `Move ${{frame.dir}} ${{frame.dir === 'U' ? '↑' : frame.dir === 'R' ? '→' : frame.dir === 'D' ? '↓' : '←'}}` : 'Move —';
    pushPill.textContent = `Pushes ${{frame.pushNo}} / ${{puzzle.pushes}}`;
    pushPill.className = frame.push ? 'pill gold' : 'pill';
    const solved = frame.pushNo === puzzle.pushes && index === maxIndex;
    solvedPill.style.display = solved ? '' : 'none';
  }}
  function stopPlay() {{
    if (timer !== null) {{ clearTimeout(timer); timer = null; }}
    playBtn.textContent = '▶ Play';
  }}
  function tick() {{
    if (index >= maxIndex) {{ stopPlay(); return; }}
    index += 1;
    render();
    if (index < maxIndex) {{
      timer = setTimeout(tick, Number(speedSel.value));
    }} else {{
      stopPlay();
    }}
  }}
  playBtn.addEventListener('click', () => {{
    if (timer !== null) {{ stopPlay(); return; }}
    if (index >= maxIndex) index = 0;
    playBtn.textContent = '⏸ Pause';
    render();
    timer = setTimeout(tick, Number(speedSel.value));
  }});
  card.querySelector('[data-act="prev"]').addEventListener('click', () => {{ stopPlay(); index = Math.max(0, index - 1); render(); }});
  card.querySelector('[data-act="next"]').addEventListener('click', () => {{ stopPlay(); index = Math.min(maxIndex, index + 1); render(); }});
  card.querySelector('[data-act="reset"]').addEventListener('click', () => {{ stopPlay(); index = 0; render(); }});
  scrub.addEventListener('input', () => {{ stopPlay(); index = Number(scrub.value); render(); }});
  speedSel.addEventListener('change', () => {{ /* applies on next tick */ }});
  render();
  return card;
}}

const container = document.getElementById('cards');
for (const puzzle of PUZZLES) container.appendChild(setupCard(puzzle));
</script>
</body>
</html>
"""


def main(argv: Optional[Sequence[str]] = None) -> int:
    ap = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    ap.add_argument(
        "inputs",
        nargs="*",
        help="puzzle JSON files (default: all samples/*.json next to this script)",
    )
    ap.add_argument(
        "--out-dir",
        default=str(HERE / "visualizations"),
        help="output directory (default: tools/sokoban_generator/visualizations)",
    )
    args = ap.parse_args(argv)

    if args.inputs:
        input_paths = [Path(p) for p in args.inputs]
    else:
        input_paths = sorted((HERE / "samples").glob("*.json"))
    if not input_paths:
        print("no puzzle JSON inputs found", file=sys.stderr)
        return 1

    out_dir = Path(args.out_dir)
    out_dir.mkdir(parents=True, exist_ok=True)
    samples: List[dict] = []
    for path in input_paths:
        data = json.loads(path.read_text(encoding="utf-8"))
        data["id"] = path.stem
        board = g.parse_board("\n".join(data["ascii"]))
        if not board.verify_moves(data["solution"]):
            raise ValueError(f"{path}: stored solution does not solve the board")
        states = collect_push_states(board, data["solution"])
        sample_out = data["id"]
        render_puzzle_png(data, board, out_dir / f"{sample_out}-puzzle.png")
        render_solution_png(data, board, states, out_dir / f"{sample_out}-solution.png")
        samples.append(data)
        print(
            f"{path.name}: wrote {sample_out}-puzzle.png, {sample_out}-solution.png "
            f"({len(states)} panels)"
        )

    html_path = out_dir / "sokoban-solutions.html"
    html_path.write_text(build_html(samples), encoding="utf-8")
    print(f"wrote {html_path}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
