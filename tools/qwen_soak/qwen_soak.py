#!/usr/bin/env python3
"""Qwen-flash (vtrm5) playtest harness - Lumine2 harness brain-swap.

Same loop as tools/lumine_soak/lumine_soak.py (boot -> /debug/start_game ->
frame -> action -> /debug/inject; watchdog: world_time-freeze restarts, stall
nudges, reboot-on-death, crash bundles) but the brain is the general VLM
qwen-flash on vtrm5 instead of the Lumine2 action-grammar agent, whose
image->action path collapses inside llama.cpp regardless of quant (see
tools/lumine_soak/REPORT-2026-12-16.md).

Deltas vs the Lumine brain:
- plain-text action protocol (ACTION: KEY/CLICK/LONGCLICK/WAIT), last line of
  the reply wins; no special-token grammar to serve
- --effort low for reasoning models whose thinking cannot be switched off
  (the qwen-flash alias on the fleet box has been a Muse-Glimmer 30B since
  2026-12-25; action lines are parsed from the visible answer)
- ruler overlay (yellow ticks every 80 px, labels every 160) + last-click
  crosshair: pixel grounding is a general VLM's weak spot, so the frame
  carries coordinate crutches the trained agent never needed
- click coords are given ABSOLUTE in 1280x720 view space (no cursor
  integration); clamped and scaled back to 800x480 game pixels

Usage:
  python3 tools/qwen_soak/qwen_soak.py --session qw1 --seed 424242 \
      --hero WARRIOR --ticks 60 --port 8125
--streamer records the run as a "streamer mode" video: every frame is kept
and the model speaks up (SAY: line) only on noteworthy turns; at session end
tools/qwen_soak/streamer_video.py composes frames + commentary overlay +
HUD/events panel into <session>/streamer.mp4 (re-render any recorded session
with: python3 tools/qwen_soak/streamer_video.py <session_dir>).

Requires: game desktop jar (booted fresh per session), vtrm5 qwen-flash up.
"""

import argparse
import base64
import hashlib
import io
import json
import os
import re
import signal
import subprocess
import sys
import time
from datetime import datetime

import requests
from PIL import Image, ImageChops, ImageDraw

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)),
                                "..", "lumine_soak"))
from lumine_soak import (Game, boot_game, wait_ready, bundle, KEYMAP,
                         VIEW_W, VIEW_H, SCALE, img_to_data_url)
from streamer_video import render_realtime, render_video
from self_hints import MIN_TURNS, HintStore, context_keys, hints_text, key_label, learn

DEFAULT_LLM = "http://10.10.10.43:8080"

SYSTEM_PROMPT = """You are the player-agent of the turn-based pixel roguelike Remixed Dungeon. The game is TURN-BASED: each of your actions advances the world by one step.
You get TWO images per turn: image 1 is the full game view (1280x720) and image 2 is a 2x ZOOM of the center region around your hero (your hero is near the zoom's center). Both images have yellow ruler ticks labeled with the SAME full-view pixel coordinates - read positions off either ruler, they agree. The full view additionally has a faint dashed grid every 80 px with the coordinate written on all four sides: to aim at something, find the nearest grid line, read its label, add the offset.
Each turn's user message also contains a GROUND-TRUTH STATE line - the authoritative hero readout (class, level, hp, gold, turn, depth, tile, direction to the dungeon entrance, active buffs). Trust it over any numbers you think you see in pixels; use the tile coordinates and the entrance direction to plan your walking.
Controls:
- WASD keys move the hero one step (W up, A left, S down, D right).
- CLICK x y left-clicks pixel (x,y) in FULL-VIEW coordinates: click ground to walk there, an adjacent enemy to attack, doors/items/stairs to use them, UI buttons to press them.
- ZCLICK x y left-clicks pixel (x,y) measured in the ZOOM IMAGE's own pixels (the zoom is 1280x768; use its raw pixel grid, ignore ruler labels). Use ZCLICK for anything you identified in the zoom image - it is the more precise option.
- LONGCLICK / ZLONGCLICK x y - the same in zoom/full-view coordinates but a long-press (inspect).
- KEY <k> presses one key: I inventory, Z search, C cast/read, Space wait one turn, Esc close window/back, Enter confirm.
Identify features (stairways, doors, items, enemies, gold) in the ZOOM image and ZCLICK them; use full-view CLICK only for UI and far-offscreen targets.
Think briefly (at most 3 short sentences) about the screen, then END your reply with EXACTLY ONE action line, one of:
ACTION: KEY W
ACTION: CLICK 640 300
ACTION: LONGCLICK 400 200
ACTION: WAIT
QA reporting: if you notice anything off - a visual glitch, odd or buggy behavior, broken text, something that should not be possible, a crash symptom - add one or more lines BEFORE the action line, each starting with:
NOTE: <what you noticed, concretely>
Memory: you have a persistent MEMORY PAD (shown in each turn's message). Write to it with lines starting with:
MEMO: <durable fact worth remembering: locations, NPC/shop positions, paths that did not work, threats>
Use MEMO for important discoveries (e.g. "shop door at tile (12,14)", "entrance not at (20,8), it is decoy"). The pad also gets auto-summarized from your older turns; keep memos short.
Known-NORMAL, never report these: the black area beyond the level boundary (edge of the map); the town being level 0; the day/night clock; intentional flavor messages ("One does not simply leave Remixed Dungeon"); the hero portrait.
TOWN INTERIORS: depth 0 covers the town AND the buildings inside it (library, shop, inn...). When the STATE line says INSIDE A BUILDING you are NOT in the town: the dungeon gate is not in this room and nothing here leads down. Leave through the door you came in by (the STATE gives its tile as "door back to town"), then follow the compass_target again. Ladders, fireplaces and shelves drawn inside buildings are usually decoration: if stepping onto something or clicking it three times does nothing, it is not a way onward - write a MEMO that it is decoration and move on instead of trying it again.
Notes must be NEW - the user message lists everything you already reported; rewording an old note still counts as a repeat and is forbidden. If nothing new is off, no NOTE lines.
Strategy: the red bar top-left is health - when low, retreat or heal (KEY I, then CLICK the potion). TRAVEL: do NOT key-walk long distances - keys stop at every tree or wall. Instead CLICK the farthest walkable tile you can see in the direction of the compass_target; the hero auto-walks around obstacles; when it arrives, CLICK farther again, and repeat until close. You MUST have a weapon equipped to enter the dungeon gate (the STATE line shows weapon=...). If weapon=none: open the inventory (KEY I), CLICK your weapon item to equip it (huntress: the boomerang counts). If you have no weapon at all, the compass will lead you to the shop - enter it and buy one (you start with gold). When the STATE line says the compass target is at or next to your tile, find the dark stairway tile in the ZOOM image and ZCLICK it to enter the dungeon. In the dungeon: CLICK stairways (dark step tiles) to descend, walk into weak monsters to fight them, pick up gold and better equipment; the "Recent game events" line tells you what just happened (pickups, dialogs, damage). STAIRS: you always ARRIVE on a dungeon level standing on the STAIRS UP - that tile leads back to town. Never click the tile you are standing on, and never click a stair tile right next to your arrival spot. Walk away from it and explore for the stairs down. A stair/gate only triggers when you STEP ONTO it: if you are standing on the target tile and nothing happens, press ONE key to step off it, then CLICK that tile again.
The user message may list YOUR OWN HINTS for the current level or open window - lessons you wrote for yourself after earlier sessions there. Apply them instead of repeating old mistakes; when you figure out how something works, also write a MEMO about it so it becomes a hint.
Each turn may also include image 3: the screen BEFORE your last action, with a blue crosshair where you tapped - compare it with image 1 to see what the tap did (or did not do).
ACTION RESULTS: each turn's message tells you what your PREVIOUS action did. "had NO effect" means the game ignored that click - the spot is a wall or unreachable: never click it again, choose a visibly different floor tile.
If a menu/window is open, close it with ACTION: KEY Esc - NEVER click the menu's "Main menu" or "Exit" buttons (they end the play session); never navigate away from the game. Your reply must always end with an action line - never omit it."""

# streamer mode: the model narrates the run for an audience
SAY_MIN_GAP_TURNS = 4   # streamer mode: min turns between two comments
STUCK_WARN = 30         # turns inside a 3-tile radius before the STUCK text
STUCK_LEAVE = 60        # ... before the harness walks the hero out of a building
MAX_UNSTICK = 3         # harness-led exits per session

TITLE_PROMPT = "STARTING LIKE A REAL PLAYER: this session begins on the game's TITLE screen. Click the button that starts a new game (e.g. Play), in the class selection click the class named {hero}, then confirm with the create/start button, accepting any difficulty or intro prompt that follows. Menus are operated by CLICKING their buttons (identify them in the zoom image, ZCLICK). Only once the hero stands in the town are you in the game."


def frame_change(a_png, b_png):
    """Fraction of pixels that differ noticeably between two frames
    (0..1). Ambient animation (torch flicker, sparkles, water) stays far
    below a window opening or a scene change."""
    if not a_png or not b_png:
        return 1.0
    a = Image.open(io.BytesIO(a_png)).convert("L")
    b = Image.open(io.BytesIO(b_png)).convert("L").resize(a.size)
    hist = ImageChops.difference(a, b).point(lambda v: 255 if v > 24 else 0).histogram()
    return hist[255] / float(a.size[0] * a.size[1])


# taps below this fraction of changed pixels did nothing (animation only)
NOOP_CHANGE = 0.015


def outcome_of(prev, vs, changed):
    """What the previous action did, from state before/after: the game
    silently ignores a tap on a wall or an unreachable tile, which the agent
    cannot tell from a mis-aimed one unless told. -> (kind, sentence) or
    (None, "")."""
    if not prev or not prev["applied"] or prev["applied"].startswith("nudge"):
        return None, ""
    if prev["applied"].startswith("blocked"):
        return None, (f"your {prev['action'].get('key')} key was NOT sent: on a menu screen it "
                      "quits or leaves the game - use the on-screen buttons instead")
    if not prev.get("action"):
        return None, ""
    a, before = prev["action"], prev["st"]
    what = prev["applied"].split("<")[0]
    is_tap = a.get("kind") in ("CLICK", "LONGCLICK")
    tap = f"tap at ({a['x']},{a['y']})" if is_tap else what
    pos = vs["pos"] or {}
    # menu screens (title, class select) have no hero: scene / window / frame
    if before["ok"] and vs["ok"] and vs["depth"] != before["depth"]:
        return "level", f"your {tap} worked: you entered depth {vs['depth']}"
    if vs["window"] != before["window"]:
        if vs["window"]:
            return "window", f"your {tap} worked: a window opened ({vs['window']})"
        return "window", f"your {tap} worked: the window closed"
    if vs["scene"] != before["scene"]:
        return "scene", f"your {tap} worked: the screen changed to {vs['scene']}"
    if (vs["pos"] or {}) != before["pos"] and pos.get("x", -1) >= 0:
        return "moved", (f"your {tap} worked: the hero is now on tile "
                         f"({pos.get('x')},{pos.get('y')})")
    if vs["ok"] and before["ok"] and vs["wt"] != before["wt"] >= 0:
        return "turn", f"your {tap} had an effect (a game turn passed: move, attack or pickup)"
    if a.get("kind") == "KEY":
        return "noop", (f"your key {a.get('key')} had no visible effect - if it was a move the "
                        "hero may have swallowed it mid-step (press once more); if a window is "
                        "open it ate the key (click its buttons or press Esc)")
    if not vs["ok"]:
        # menus pan and flicker, so pixels say nothing there: no new window
        # and no scene change = the tap hit no button
        return "noop", (f"your {tap} had NO effect: nothing opened and the screen did not "
                        "change - "
                        "that pixel is not a button (tooltip, text or empty background). Find "
                        "the button in the zoom image and ZCLICK the middle of its label")
    if changed >= NOOP_CHANGE:
        return "ui", (f"your {tap} changed the screen a little (animation, scroll or text) "
                      "but nothing opened and nobody moved - it was not a button or a step")
    return "noop", (f"your {tap} had NO effect: nothing moved, opened or changed. That spot "
                    "is a wall or unreachable - do NOT click it again, pick a different tile")

SAY_RE = re.compile(r"^\s*SAY:\s*(.+?)\s*$", re.I | re.M)
STREAMER_PROMPT = """STREAMER MODE: you are live-streaming this run to an audience, but you speak ONLY when there is something worth saying - a new level or area, an enemy, an item, stairs, an NPC, damage taken, a fight, a pickup, a door or gate that will not open, a surprise, a real decision, something that looks wrong. Most turns are SILENT: plain walking, re-clicking the same spot, retrying the same move - NO SAY line, say nothing. Aim for at most one comment per 5-6 turns. Never repeat or reword a comment you already made (your recent on-air comments are listed for you) - silence beats repetition.
When you do speak, add ONE line
SAY: <one or two short lively sentences, as spoken to viewers: what you see and how you react or what you decide>
Never mention pixel coordinates or tiles in SAY. The SAY line goes BEFORE the action line; the action line is still mandatory and still ends the reply."""


def say_of(text):
    """The spoken commentary of a reply (streamer mode); "" if none."""
    matches = list(ACTION_RE.finditer(text))
    pre = text[:matches[-1].start()] if matches else text
    return " ".join(s.strip() for s in SAY_RE.findall(pre))


ACTION_RE = re.compile(r"ACTION:\s*(ZLONGCLICK|ZCLICK|KEY|CLICK|LONGCLICK|WAIT)\b\s*(.*)", re.I)

SUMMARIZER_PROMPT = """You maintain the memory pad of a game-playing agent in Remixed Dungeon (turn-based roguelike). Every so often you receive the current pad plus the agent's recent turns (thoughts, actions, hero tile/hp at the time) and must produce an UPDATED pad.
Keep only durable, decision-relevant facts: level layout knowledge, where the dungeon entrance / NPCs / shops are, paths that did NOT work, threats spotted, the current goal and progress. Merge duplicates; drop anything stale or trivial (single-key movement noise). Max 12 lines, one fact per line, each starting with "- ". Output ONLY the pad lines."""
NOTE_RE = re.compile(r"^\s*NOTE:\s*(.+?)\s*$", re.I | re.M)
MEMO_RE = re.compile(r"MEMO:\s*(.+?)\s*$", re.I | re.M)  # mid-line allowed
KEY_ALIAS = {"SPACE": "Space", "ESC": "Esc", "ESCAPE": "Esc", "ENTER": "Enter",
             "UP": "Up", "DOWN": "Down", "LEFT": "Left", "RIGHT": "Right"}


class QwenPlayer:
    def __init__(self, base=DEFAULT_LLM, model="qwen-flash", thinking=False,
                 effort=None):
        self.base = base.rstrip("/")
        self.model = model
        # reasoning effort passed through the chat template. "off" asks a
        # hybrid-thinking model to disable thinking (plain qwen); a model whose
        # reasoning cannot be switched off (Muse) ignores/accepts the rest
        self.effort = effort or ("medium" if thinking else "off")
        self.proxies = {"http": None, "https": None}

    def raw(self, messages, max_tokens=1200, temperature=0.5,
            content_only=False):
        """Plain completion, no action parsing - used by the summarizer."""
        payload = {"model": self.model, "messages": messages,
                   "max_tokens": max_tokens, "temperature": temperature}
        if self.effort == "off":
            payload["chat_template_kwargs"] = {"enable_thinking": False}
        else:
            payload["chat_template_kwargs"] = {"reasoning_effort": self.effort}
        r = requests.post(self.base + "/v1/chat/completions", json=payload,
                          timeout=300, proxies=self.proxies)
        r.raise_for_status()
        m = r.json()["choices"][0]["message"]
        content = m.get("content") or ""
        if content_only:
            return content
        return content + "\n" + (m.get("reasoning_content") or "")

    def ask(self, messages, max_tokens=1200, temperature=0.5, samples=3):
        """One action per step; retry only on transport/parse failure (the
        Lumine null-collapse retry-sampling has no counterpart here)."""
        last_exc = None
        for i in range(samples):
            try:
                text = self.raw(messages, max_tokens, temperature)
                thought, notes, memos, action = parse_reply(text)
                if action is not None:
                    return text, thought, notes, memos, action, i + 1
                last_exc = None
            except Exception as e:
                last_exc = e
        if last_exc is not None:
            raise last_exc
        return "", "", [], [], None, samples


def parse_reply(text):
    """-> (thought, [notes], [memos], {kind, ...} | None). The LAST ACTION:
    line wins; NOTE: lines are QA observations; MEMO: lines are entries the
    agent writes to its own persistent memory pad."""
    matches = list(ACTION_RE.finditer(text))
    memos = [m.strip() for m in MEMO_RE.findall(text)]
    if not matches:
        return "", [n.strip() for n in NOTE_RE.findall(text)], memos, None
    m = matches[-1]
    pre = text[:m.start()]
    thought = pre.strip().replace("\n", " ")[-300:]
    notes = [n.strip() for n in NOTE_RE.findall(pre)]
    kind, arg = m.group(1).upper(), m.group(2).strip()
    if kind in ("CLICK", "LONGCLICK", "ZCLICK", "ZLONGCLICK"):
        cm = re.match(r"(-?\d+)[\s,;]+(-?\d+)", arg)
        if not cm:
            return thought, notes, memos, None
        x = max(0, min(VIEW_W - 1, int(cm.group(1))))
        y = max(0, min(VIEW_H - 1, int(cm.group(2))))
        return thought, notes, memos, {"kind": kind, "x": x, "y": y}
    if kind == "KEY":
        tok = arg.split()[0].strip(",.;:").upper() if arg else ""
        tok = KEY_ALIAS.get(tok, tok)
        if tok in KEYMAP:
            return thought, notes, memos, {"kind": "KEY", "key": tok}
        return thought, notes, memos, None
    return thought, notes, memos, {"kind": "WAIT"}


def _dashed_v(d, x, y0, y1):
    y = y0
    while y < y1:  # alternate bright / dark dashes: visible on any background
        d.line([(x, y), (x, min(y + 5, y1))], fill=(255, 220, 0), width=1)
        d.line([(x, y + 6), (x, min(y + 11, y1))], fill=(30, 30, 30), width=1)
        y += 12


def _dashed_h(d, y, x0, x1):
    x = x0
    while x < x1:
        d.line([(x, y), (min(x + 5, x1), y)], fill=(255, 220, 0), width=1)
        d.line([(x + 6, y), (min(x + 11, x1), y)], fill=(30, 30, 30), width=1)
        x += 12


def draw_ruler(img, origin=(0, 0), scale=1.0, grid=False):
    """Yellow ticks labeled in FULL-VIEW coordinates. On the zoom image the
    same 80-px full-view grid is drawn (scale/origin transform it), so rulers
    on both images agree by construction. grid=True (full view): faint dashed
    lines across the whole image labeled on ALL four edges - targets far from
    the edges (bottom-row buttons) were mis-aimed with edge ticks only."""
    d = ImageDraw.Draw(img)
    ox, oy = origin
    if grid:
        for x in range(80, VIEW_W, 80):
            _dashed_v(d, x, 0, img.height)
            d.text((x + 2, 10), str(x), fill=(255, 220, 0))
            d.text((x + 2, img.height - 12), str(x), fill=(255, 220, 0))
        for y in range(80, VIEW_H, 80):
            _dashed_h(d, y, 0, img.width)
            d.text((10, y + 1), str(y), fill=(255, 220, 0))
            d.text((img.width - 34, y + 1), str(y), fill=(255, 220, 0))
        return
    for x in range(80, VIEW_W, 80):
        zx = int((x - ox) * scale)
        if 0 <= zx < img.width:
            d.line([(zx, 0), (zx, 7)], fill=(255, 220, 0), width=1)
            if x % 160 == 0:
                d.text((zx + 2, 2), str(x), fill=(255, 220, 0))
    for y in range(80, VIEW_H, 80):
        zy = int((y - oy) * scale)
        if 0 <= zy < img.height:
            d.line([(0, zy), (7, zy)], fill=(255, 220, 0), width=1)
            if y % 160 == 0:
                d.text((9, zy + 1), str(y), fill=(255, 220, 0))


ZOOM_W, ZOOM_H = 640, 384  # center crop in full-view px, upscaled 2x


def zoom_crop(view):
    """2x center crop with full-view-coordinate rulers. Camera keeps the hero
    near screen center, so the crop covers the hero's surroundings."""
    cx, cy = VIEW_W // 2, VIEW_H // 2
    left = max(0, min(VIEW_W - ZOOM_W, cx - ZOOM_W // 2))
    top = max(0, min(VIEW_H - ZOOM_H, cy - ZOOM_H // 2))
    crop = view.crop((left, top, left + ZOOM_W, top + ZOOM_H))
    crop = crop.resize((ZOOM_W * 2, ZOOM_H * 2), Image.LANCZOS)
    draw_ruler(crop, origin=(left, top), scale=2.0)
    return crop, (left, top, left + ZOOM_W, top + ZOOM_H)


def note_is_repeat(note, past):
    """Near-duplicate detection: >50% token overlap with any earlier note or
    vice versa = a reworded repeat (the model fixates: qw3 reported the same
    level-edge blackness 14 times in reworded forms)."""
    toks = set(re.findall(r"[a-z0-9]+", note.lower()))
    if not toks:
        return None
    for p_step, p_toks in past:
        inter = len(toks & p_toks)
        if inter * 2 > min(len(toks), len(p_toks)):
            return p_step
    return None


def wait_world_live(game, timeout_s=25):
    """After /debug/start_game there is a dead-input window: world_time stays
    0 and injected keys are dropped for the first ~4-5 steps (night1c: five
    wasted W presses). Block until the world ticks or timeout."""
    t0 = time.time()
    while time.time() - t0 < timeout_s:
        st = game.state()
        if not st.get("error") and st.get("hero", {}).get("world_time", 0) > 0:
            return True
        time.sleep(1.5)
    return False


_ARRIVAL = {"key": None, "pos": None}
_SPAWN_LEVEL = [None]  # level the run started on (the town)


def reset_arrival(reset_spawn=True):
    """Forget the arrival tile (after a harness-led level switch); a fresh
    run also forgets which level is the town."""
    _ARRIVAL.update(key=None, pos=None)
    if reset_spawn:
        _SPAWN_LEVEL[0] = None


def level_key(st):
    return st.get("level_id") or f"depth:{st.get('depth')}"


def _track_arrival(st):
    """Remember the tile the hero appeared on when the LEVEL last changed -
    in the dungeon that is the STAIRS UP back to the previous level, in a
    town building the door back to the town. Keyed on the level id, not the
    depth: town interiors (library, shop, inn) share the town's depth 0."""
    h = st.get("hero", {}) or {}
    pos = h.get("pos") or {}
    key = level_key(st)
    if key != _ARRIVAL["key"]:
        _ARRIVAL.update(key=key, pos=(pos.get("x"), pos.get("y")))
    if _SPAWN_LEVEL[0] is None and st.get("level_id"):
        # world_time may still read 0 on the tile the run started on
        _SPAWN_LEVEL[0] = st["level_id"]
    return _ARRIVAL["pos"]


def is_interior(st):
    """A depth-0 level that is not the one the run started on = inside a
    town building. long2 lesson: depth 0 reads as "town" to the model, so
    it hunted the dungeon gate between the library bookshelves for 950
    turns."""
    if not st.get("level_id") or st.get("depth") != 0:
        return False
    _track_arrival(st)
    return _SPAWN_LEVEL[0] is not None and st["level_id"] != _SPAWN_LEVEL[0]


def on_stairs_up(st):
    depth = st.get("depth", 0)
    pos = (st.get("hero", {}) or {}).get("pos") or {}
    return (isinstance(depth, int) and depth > 0
            and (pos.get("x"), pos.get("y")) == _track_arrival(st))


def guidance_target(st):
    """(x, y, label) the agent is pointed at, or None. In the town only the
    game's compass counts (gate / shop) - getExit(0) there is an arbitrary
    building door (night1g camped it for 21 steps). In the dungeon every exit
    of the level graph leads DOWN: exit index 0 is the stairs down (depth 1
    has a single edge), the way up is the entrance and is not an exit."""
    lv = st.get("level") or {}
    depth = st.get("depth", -1)
    if is_interior(st):
        ax, ay = _track_arrival(st)
        return (ax, ay, "door back to town") if ax is not None else None
    if isinstance(depth, int) and depth > 0:
        for e in sorted(lv.get("exits") or [], key=lambda e: e.get("index", 0)):
            if e.get("x", -1) >= 0:
                return e["x"], e["y"], "stairs down"
        e = lv.get("exit") or {}
        return (e["x"], e["y"], "stairs down") if e.get("x", -1) >= 0 else None
    c = lv.get("compass") or {}
    if c.get("x", -1) >= 0:
        return c["x"], c["y"], "compass_target"
    return None


def state_line(st):
    """Ground-truth hero/level line for the user message (Mike: hint the
    model with its hero's coords and state each turn)."""
    h = st.get("hero", {})
    lv = st.get("level", {})
    depth = st.get("depth", 0)
    if not h or st.get("error"):
        return ""
    parts = [f"hero={h.get('class', '?')}", f"lvl={h.get('level')}",
             f"hp={h.get('hp')}/{h.get('max_hp')}", f"gold={h.get('gold', '?')}",
             f"turn={h.get('world_time')}", f"depth={st.get('depth')}",
             f"weapon={h.get('weapon', '?')}"]
    pos = h.get("pos") or {}
    if pos.get("x", -1) >= 0:
        parts.append(f"tile=({pos['x']},{pos['y']})")
    # compass = the game's OWN guidance (town Compass script: dungeon gate
    # when armed, shop when not); getExit(0) is just an arbitrary door, NOT
    # the gate - pointing agents at it wasted whole sessions (night1g camped
    # 21 steps on the locked door (8,9))
    # arrival spot = stairs up (back to town): the most-clicked trap
    if on_stairs_up(st):
        parts.append("you are standing on the STAIRS UP (they lead back to "
                     "town) - walk off them, do NOT click here")
    if is_interior(st):
        parts.append(f"you are INSIDE A BUILDING (level {st.get('level_id')}), "
                     f"NOT in the town - depth is 0 in every town interior. "
                     f"The dungeon gate is not here: leave through the door "
                     f"you came in by (see door back to town)")
    tgt = guidance_target(st)
    if tgt and pos.get("x", -1) >= 0:
        tx, ty, label = tgt
        dx, dy = tx - pos["x"], ty - pos["y"]
        dist = abs(dx) + abs(dy)
        comp = []
        if dist == 0:
            comp.append("UNDER your feet - if the level did not change you "
                        "are standing on it: step off with one key, then "
                        "CLICK this tile to step onto it")
        elif dist <= 8:
            # night3f lesson: keys cannot path around fences; the game's
            # click-to-walk auto-pathfinds - so CLOSE range = click, don't walk
            comp.append(f"only {dist} tiles away ({abs(dx)} east, {abs(dy)} south "
                        f"of you) - CLICK or ZCLICK its tile directly and the "
                        f"hero auto-walks there")
        else:
            keys = ""
            if dx:
                comp.append(f"{abs(dx)} {'east' if dx > 0 else 'west'}")
                keys += "D" if dx > 0 else "A"
            if dy:
                comp.append(f"{abs(dy)} {'south' if dy > 0 else 'north'}")
                keys += "S" if dy > 0 else "W"
            # night1h lesson: keys stop at every obstacle (no pathfinding);
            # click-to-walk auto-pathfinds around trees/buildings
            comp.append(f"long travel: CLICK the farthest walkable tile you can "
                        f"see in this direction (hero auto-walks around "
                        f"obstacles), then repeat after each arrival; keys "
                        f"{keys or 'W'} are for single-step fixes only")
        if label == "door back to town":
            what = ("step onto it to return to the town; if nothing happens, "
                    "step off with one key and step on again")
        else:
            what = "stairs down / way onward"
        parts.append(f"{label} ({what}) ~{', '.join(comp)} of you ({dist} tiles)")
    buffs = h.get("buffs") or []
    if buffs:
        parts.append("buffs=" + ",".join(str(b) for b in buffs))
    return ("GROUND-TRUTH STATE (authoritative - trust these numbers over "
            "tiny pixels): " + " ".join(str(p) for p in parts))


def draw_entrance_arrow(img, st):
    """Edge arrow pointing toward the dungeon entrance (level-space direction
    from the STATE cells; hero is near screen center so screen direction
    approximates level direction). Only when hero and exit cells are known."""
    import math
    pos = (st.get("hero", {}) or {}).get("pos") or {}
    tgt = guidance_target(st)
    if not tgt or pos.get("x", -1) < 0:
        return
    dx, dy = tgt[0] - pos["x"], tgt[1] - pos["y"]
    if dx == 0 and dy == 0:
        return
    ang = math.atan2(dy, dx)  # screen: +x right, +y down = level orientation
    cx, cy = VIEW_W // 2, VIEW_H // 2
    r = min(cx, cy) - 60
    tx, ty = int(cx + r * math.cos(ang)), int(cy + r * math.sin(ang))
    d = ImageDraw.Draw(img)
    # draw only the outer 35% of the pointing line so it guides without
    # crossing the hero/play area
    sx, sy = int(cx + (tx - cx) * 0.65), int(cy + (ty - cy) * 0.65)
    d.line([(sx, sy), (tx, ty)], fill=(60, 180, 255), width=3)
    d.ellipse([tx - 6, ty - 6, tx + 6, ty + 6], fill=(60, 180, 255))
    d.text((min(max(tx + 8, 4), VIEW_W - 90), min(max(ty - 6, 4), VIEW_H - 16)),
           "GOAL", fill=(60, 180, 255))


def draw_last_click(img, x, y):
    d = ImageDraw.Draw(img)
    d.line([(x - 8, y), (x - 3, y)], fill=(70, 140, 255), width=2)
    d.line([(x + 3, y), (x + 8, y)], fill=(70, 140, 255), width=2)
    d.line([(x, y - 8), (x, y - 3)], fill=(70, 140, 255), width=2)
    d.line([(x, y + 3), (x, y + 8)], fill=(70, 140, 255), width=2)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--session", default=datetime.now().strftime("qw%H%M%S"))
    ap.add_argument("--seed", type=int, default=0)
    ap.add_argument("--hero", default="WARRIOR")
    ap.add_argument("--ticks", type=int, default=200)
    ap.add_argument("--port", type=int, default=8125)
    ap.add_argument("--llama", default=DEFAULT_LLM,
                    help="OpenAI-style base URL of the VLM server")
    ap.add_argument("--model", default="qwen-flash")
    ap.add_argument("--thinking", action="store_true",
                    help="reasoning effort medium instead of off (slower)")
    ap.add_argument("--effort", choices=["off", "low", "medium"],
                    help="reasoning effort (default off; required for models "
                         "whose thinking cannot be disabled, e.g. low)")
    ap.add_argument("--start-in-level", default="",
                    help="debug: as soon as the run is in the game, move the "
                         "hero to this level id once (test a building/dungeon "
                         "floor without waiting for the agent to find it)")
    ap.add_argument("--hint-exit", action="store_true",
                    help="guided descend: tell the model the primary exit cell "
                         "direction from game state (QA mode - drops pixels-only)")
    ap.add_argument("--settle", type=float, default=0.5)
    ap.add_argument("--history", type=int, default=6,
                    help="episode-log tail turns visible to the agent")
    ap.add_argument("--summary-every", type=int, default=20,
                    help="summarization phase interval (0 = off)")
    ap.add_argument("--stall-frames", type=int, default=15)
    ap.add_argument("--work", default="/tmp/qwen_soak")
    ap.add_argument("--streamer", action="store_true",
                    help="streamer mode: keep every frame, ask the model for "
                         "a spoken SAY line per turn, render streamer.mp4")
    ap.add_argument("--rt-fps", type=int, default=30,
                    help="streamer mode: fps of the game-side real-time capture")
    ap.add_argument("--rt-speed", type=float, default=1.0,
                    help="streamer mode: realtime video playback speed")
    ap.add_argument("--no-hints", action="store_true",
                    help="disable the per-level / per-scene self-hint loop")
    ap.add_argument("--hints-file", default=None,
                    help="shared hint store (default <work>/self_hints.json)")
    ap.add_argument("--mine-hints", nargs="*", metavar="SESSION_DIR",
                    help="no play: analyze the given past sessions' traces "
                         "(default: every session under --work) into the hint "
                         "store, then exit")
    ap.add_argument("--from-title", action="store_true",
                    help="start on the title screen and let the agent click "
                         "Play / class / Create like a real player (no "
                         "/debug/start_game); per-screen hints apply")
    ap.add_argument("--no-prev-frame", action="store_true",
                    help="do not send the previous frame as a third image")
    ap.add_argument("--no-boot", action="store_true")
    args = ap.parse_args()

    session_dir = os.path.join(args.work, args.session)
    os.makedirs(session_dir, exist_ok=True)
    frames_dir = os.path.join(session_dir, "frames")
    os.makedirs(frames_dir, exist_ok=True)
    jsonl_path = os.path.join(session_dir, "trace.jsonl")
    trace = open(jsonl_path, "a")
    replies_log = open(os.path.join(session_dir, "replies.jsonl"), "a")
    memory_log = open(os.path.join(session_dir, "memory_pad.jsonl"), "a")

    def log_memory(source, lines):
        memory_log.write(json.dumps(
            {"t": datetime.now().isoformat(timespec="seconds"), "source": source,
             "pad": list(memory_pad)}, ensure_ascii=False) + "\n")
        memory_log.flush()
    notes_log = open(os.path.join(session_dir, "qa_notes.jsonl"), "a")

    def jlog(row):
        row["t"] = datetime.now().isoformat(timespec="seconds")
        trace.write(json.dumps(row, ensure_ascii=False) + "\n")
        trace.flush()

    if args.mine_hints is not None:
        # lessons from past sessions: replay their traces per level
        dirs = args.mine_hints or sorted(
            os.path.join(args.work, d) for d in os.listdir(args.work)
            if os.path.exists(os.path.join(args.work, d, "trace.jsonl")))
        store = HintStore(args.hints_file or os.path.join(args.work, "self_hints.json"))
        miner = QwenPlayer(args.llama, args.model, args.thinking, args.effort)
        for d in dirs:
            by_level = {}
            with open(os.path.join(d, "trace.jsonl")) as f:
                for line in f:
                    try:
                        r = json.loads(line)
                    except ValueError:
                        continue
                    if "world_time" not in r or not r.get("applied"):
                        continue
                    key = r.get("level_key") or f"level:depth{r.get('depth')}"
                    by_level.setdefault(key, []).append(
                        f"step{r['step']} tile({(r.get('hero_tile') or {}).get('x')},"
                        f"{(r.get('hero_tile') or {}).get('y')}) hp{r.get('hp')} "
                        f'\"{(r.get("thought") or "")[:110]}\" -> {r["applied"]}')
            for key, turns in by_level.items():
                try:
                    lines = learn(miner, store, key, turns, os.path.basename(d))
                except Exception as e:
                    print(f"{d} {key}: failed: {e}")
                    continue
                print(f"{os.path.basename(d)} {key} ({len(turns)} turns): "
                      + ("-" + "\n-".join(lines) if lines else "nothing new"))
        print(f"hint store: {store.path} ({len(store.data)} contexts)")
        return

    if args.no_boot:
        game = Game(args.port)
        ok, why = True, "reused"
    else:
        game, out, err = boot_game(args, session_dir)
        ok, why = wait_ready(game)
    if not ok:
        print(f"GAME BOOT FAILED: {why}", file=sys.stderr)
        bundle(session_dir, game, "boot_fail", frames_dir, jsonl_path, why)
        sys.exit(2)
    print(f"game ready on :{args.port} ({why})")

    def fresh_run(reason):
        """New run through the debug shortcut (or nothing in --from-title
        mode, where the game is already back on the title screen and the
        agent restarts through the menus itself)."""
        if args.from_title:
            print(f"[{reason}] from-title mode: leaving the restart to the agent")
            return
        game._get(f"/debug/start_game?class={args.hero}"
                  + (f"&seed={args.seed}" if args.seed else ""), timeout=60)
        reset_arrival()
        area.update(key=None, pos=None, turns=0, warned=0)
        time.sleep(6)
        wait_world_live(game)

    if not args.from_title:
        r = game._get(f"/debug/start_game?class={args.hero}"
                      + (f"&seed={args.seed}" if args.seed else ""), timeout=60)
        print("start_game:", r.text[:200])
        jlog({"step": -1, "event": "start_game", "response": r.text[:400]})
        time.sleep(3)
        wait_world_live(game)
    else:
        time.sleep(4)  # let the title scene finish loading
        jlog({"step": -1, "event": "start_on_title"})

    # real-time capture: the game's GL thread streams every frame into
    # ffmpeg itself (/debug/record) - no per-frame HTTP traffic. rt.json
    # keeps the wall-clock origin of video 0:00 for the timed overlays. A
    # game reboot kills the recorder with the process, so each boot starts a
    # new segment (rt_clean.mp4, rt_clean_2.mp4, ...), all listed in rt.json.
    rt_meta = None
    segments = []

    def save_rt():
        with open(os.path.join(session_dir, "rt.json"), "w") as f:
            json.dump(dict(segments[0] if segments else rt_meta or {},
                           segments=segments), f)

    def start_recording():
        """Start a capture segment on the running game."""
        nonlocal rt_meta
        if not args.streamer:
            return
        name = "rt_clean.mp4" if not segments else f"rt_clean_{len(segments) + 1}.mp4"
        rt_file = os.path.abspath(os.path.join(session_dir, name))
        try:
            m = game._get(f"/debug/record?action=start&file={rt_file}"
                          f"&fps={args.rt_fps}", timeout=30).json()
        except Exception as e:
            m = {"success": False, "error": str(e)}
        if m.get("success"):
            m["file"] = name
            segments.append(m)
            rt_meta = m
            save_rt()
            print(f"realtime recording started ({name}, pid {m.get('pid')})")
        else:
            print(f"realtime recording unavailable: {m.get('error')}")

    def stop_recording():
        """Finalize the current segment (EOF -> ffmpeg closes the file)."""
        nonlocal rt_meta
        if not rt_meta:
            return
        try:
            r = game._get("/debug/record?action=stop", timeout=30).json()
            if r.get("warning"):
                print(f"realtime recording warning: {r['warning']}")
            rt_meta.update({k: r[k] for k in ("frames", "seconds") if k in r})
        except Exception as e:
            print(f"realtime recording stop failed: {e}")
        rt_meta = None
        save_rt()

    start_recording()

    player = QwenPlayer(args.llama, args.model, args.thinking, args.effort)
    t_model = 0.0

    # --- self-hints: lessons the agent writes for itself per level / window ---
    hints = None if args.no_hints else HintStore(
        args.hints_file or os.path.join(args.work, "self_hints.json"))
    seg = {}          # context key -> the agent's turn lines there
    analyzed = set()  # keys already handed to the model this session
    cur_keys = None
    hints_learned = 0
    hints_log = open(os.path.join(session_dir, "self_hints.jsonl"), "a")

    def learn_key(key):
        """Left a context: analyze the agent's own turns there (once per key
        per session) and merge the lessons into the shared store."""
        nonlocal hints_learned
        if key in tainted:
            return  # a visit spent stuck teaches nothing but the fixation
        # short visits (a dialog open for 2 turns) are not worth a call on
        # their own: their turns stay in the segment and the next closing of
        # the same window (or the end of the session) analyzes the whole
        turns = seg.get(key, [])
        if hints is None or key in analyzed or len(turns) < MIN_TURNS:
            return
        analyzed.add(key)
        try:
            lines = learn(player, hints, key, turns, args.session)
        except Exception as e:
            print(f"  [HINT] {key}: analysis failed: {e}")
            return
        if lines:
            hints_learned += 1
            hints_log.write(json.dumps(
                {"t": datetime.now().isoformat(timespec="seconds"), "key": key,
                 "turns": len(turns), "lines": lines}, ensure_ascii=False) + "\n")
            hints_log.flush()
            print(f"  [HINT] {key} ({len(turns)} turns):")
            for ln in lines:
                print(f"         - {ln}")

    def on_menu():
        """True on a start-menu screen with no window open (from-title mode):
        Esc there is never injected - not by the model, not by the watchdog."""
        if not args.from_title:
            return False
        try:
            st0 = game.state()
        except Exception:
            return False
        if not st0.get("error"):
            return False
        return not ui_state().get("window")

    def safe_esc():
        if not on_menu():
            game.key(KEYMAP["Esc"])

    def ui_state():
        """Scene + open window when no game is running (title / menus)."""
        try:
            return game._get("/debug/dump_init_state", timeout=8).json()
        except Exception:
            return {}

    # long2 lesson: 950 turns camped on one bookshelf ladder. Count the
    # turns spent inside a 3-tile radius of one spot; past STUCK_WARN the
    # model is told outright that the spot is a dead end, and inside a
    # town building the harness finally walks the hero out itself.
    area = {"key": None, "pos": None, "turns": 0, "warned": 0}
    unsticks = 0
    tainted = set()  # context keys whose visit was a stuck one

    def stuck_turn(st):
        """-> STUCK text for the user message, or ''."""
        nonlocal unsticks
        if st.get("error"):
            return ""
        hpos0 = (st.get("hero", {}) or {}).get("pos") or {}
        if hpos0.get("x", -1) < 0 or world_time <= 0:
            return ""
        here = (hpos0["x"], hpos0["y"])
        key = level_key(st)
        if (key != area["key"] or area["pos"] is None
                or max(abs(here[0] - area["pos"][0]),
                       abs(here[1] - area["pos"][1])) > 3):
            area.update(key=key, pos=here, turns=0, warned=0)
            return ""
        area["turns"] += 1
        if area["turns"] not in (STUCK_WARN, STUCK_LEAVE) and \
                area["turns"] % STUCK_LEAVE:
            return ""
        tainted.add(key)
        area["warned"] += 1
        jlog({"step": step, "event": "stuck", "level": key, "tile": list(here),
              "turns": area["turns"]})
        print(f"[{step:4d}] STUCK {area['turns']} turns around {here} in {key}")
        where = f"in level {key}"
        if is_interior(st):
            where = (f"inside the building {key} - the dungeon gate is "
                     f"outside, in the town")
        txt = (f"STUCK: your last {area['turns']} turns all happened within 3 "
               f"tiles of tile ({here[0]},{here[1]}) {where}. Whatever you keep "
               f"tapping here is decoration or unreachable - it will NEVER "
               f"work, stop trying. Look at the GROUND-TRUTH STATE line and "
               f"go where it points instead; do not write MEMOs about this spot.")
        if is_interior(st) and area["turns"] >= STUCK_LEAVE:
            if leave_building("stuck"):
                unsticks += 1
                txt += (" The harness has just moved your hero back to the "
                        "town: you are outside now.")
            area["turns"] = STUCK_WARN
        return txt

    def leave_building(reason):
        """Town interior -> the town through /debug/go_to_level (RETURN
        transition; descend_to refuses - a building has no exits in the
        level graph). False when not inside a building or out of budget."""
        try:
            st0 = game.state()
        except Exception:
            return False
        if not is_interior(st0) or unsticks >= MAX_UNSTICK:
            return False
        r = game._get(f"/debug/go_to_level?id={_SPAWN_LEVEL[0]}", timeout=60)
        ok = '"success":true' in r.text
        jlog({"step": step, "event": "unstick_travel", "reason": reason,
              "from": st0.get("level_id"), "response": r.text[:200]})
        print(f"[{step:4d}] leaving {st0.get('level_id')} ({reason}): {r.text[:80]}")
        reset_arrival(reset_spawn=False)
        time.sleep(3)
        wait_world_live(game)
        return ok

    def track_context(st):
        """-> the 'YOUR OWN HINTS' block for the current level + window."""
        nonlocal cur_keys
        if hints is None:
            return ""
        if st.get("error"):
            # not in a game: the menu screen itself is the context
            u = ui_state() if args.from_title else {}
            keys = ((None, f"scene:{u.get('scene', '?')}:{u.get('window') or '-'}")
                    if u else ())
        else:
            keys = context_keys(st)
        if keys != cur_keys:
            if cur_keys:
                if keys and keys[1] != cur_keys[1] and cur_keys[1]:
                    learn_key(cur_keys[1])
                if keys and keys[0] != cur_keys[0]:
                    learn_key(cur_keys[0])
                elif not keys:
                    pass  # state error (menu/transition): keep the segments
            cur_keys = keys or cur_keys
        return hints_text(hints, cur_keys) if cur_keys else ""

    prev_act = None   # {action, applied, st: before, md5, where}
    prev_png = None   # last frame, sent to the model as "before" image
    dead_taps = []    # ((x, y), where) taps the game ignored, per screen
    no_op_streak = 0
    last_depth = [0]  # last in-game depth (for the death record)
    last_click = [VIEW_W // 2, VIEW_H // 2]
    last_frame_md5 = None
    unique_md5s = set()
    unique_count_at_freeze = 0
    identical = 0
    stalls_nudged = 0
    stats = {"steps": 0, "taps": 0, "longtaps": 0, "keys": 0, "waits": 0,
             "zclicks": 0, "no_action": 0, "parse_fail": 0, "errors": 0,
             "max_depth": 0, "min_hp": 10**9, "deaths": 0, "process_deaths": 0,
             "notes": 0, "repeat_notes": 0, "frozen_nudges": 0,
             "menu_restarts": 0, "memos": 0}
    summary_calls = 0
    past_notes = []  # (step, token set) of distinct notes, for repeat-marking
    action_notes = []
    said_toks, said_texts = [], []  # streamer mode: comments shown on air
    last_say_step, last_say_depth = [-10**9], [None]
    qa_notes_recent = []
    memory_pad = []   # agent-managed: MEMO: lines + summarizer output
    turn_log = []     # recent turns, raw (episode log tail)
    turns_since_summary = 0
    glog_digest = []  # rolling game-event narration, echoed to the model
    no_action_run = 0
    repeat_action_count = 0
    prev_applied = None
    in_game = False
    left_game = 0
    last_world_time = -1
    frozen_steps = 0
    restarts = 0

    for step in range(args.ticks):
        if not game.alive():
            stats["errors"] += 1
            b = bundle(session_dir, game, "process_dead", frames_dir,
                       jsonl_path, f"step {step}")
            stats["process_deaths"] += 1
            print(f"GAME PROCESS DEAD at step {step} -> {b}")
            if stats["process_deaths"] <= 2:
                try:
                    game, out, err = boot_game(args, session_dir)
                    ok, why = wait_ready(game)
                    if not ok:
                        print(f"reboot failed: {why}")
                        break
                    time.sleep(4)
                    fresh_run("game rebooted")
                    start_recording()  # the old recorder died with the process
                    last_world_time, frozen_steps = -1, 0
                    jlog({"step": step, "event": "game_rebooted"})
                    continue
                except Exception as e:
                    print(f"reboot failed: {e}")
                    break
            break

        t_step0 = time.time()
        # --- capture + watchdog ground truth ---
        try:
            png = game.screenshot()
        except Exception as e:
            stats["errors"] += 1
            print(f"screenshot failed at step {step}: {e}")
            time.sleep(2)
            fail_bundle = bundle(session_dir, game, "screenshot_fail",
                                 frames_dir, jsonl_path, str(e))
            if stats["errors"] >= 5:
                print(f"too many errors -> {fail_bundle}")
                break
            continue
        stats["errors"] = max(0, stats["errors"] - 1)

        md5 = hashlib.md5(png).hexdigest()
        unique_md5s.add(md5)
        st = game.state()
        if st.get("error"):
            if in_game:
                left_game += 1
                # from-title sessions end when the hero dies: no game state
                # while a non-play scene is up (rankings / game over)
                death_scene = (ui_state().get("scene") if args.from_title else "")
                if death_scene and death_scene not in ("GameScene", "InterlevelScene"):
                    print(f"hero is gone (scene {death_scene}) - ending session")
                    jlog({"step": step, "event": "hero_dead", "scene": death_scene,
                          "depth": last_depth[0]})
                    bundle(session_dir, game, "hero_dead", frames_dir, jsonl_path,
                           f"depth {last_depth[0]}, scene {death_scene}")
                    break
                if left_game >= 3:
                    # menu-escape, not a crash: the agents open the pause menu
                    # and click Main menu/Exit (wndInGameMenu.lua rows) ->
                    # save + TitleScene / Game:shutdown. Recover with a fresh
                    # run instead of ending the session.
                    stats["menu_restarts"] = stats.get("menu_restarts", 0) + 1
                    jlog({"step": step, "event": "menu_restart",
                          "n": stats["menu_restarts"]})
                    print(f"[{step:4d}] game scene left (menu-escape) -> fresh run #{stats['menu_restarts']}")
                    if stats["menu_restarts"] > 4:
                        bundle(session_dir, game, "left_game", frames_dir,
                               jsonl_path, "5 menu-restarts spent")
                        break
                    fresh_run("menu-escape")
                    last_world_time, frozen_steps = -1, 0
                    left_game = 0
                    if args.from_title:
                        in_game = False
                    continue
        else:
            in_game = True
            left_game = 0
        hp = st.get("hero", {}).get("hp", -1)
        depth = st.get("depth", st.get("level", {}).get("depth", -1))
        world_time = st.get("hero", {}).get("world_time", -1)

        if world_time != last_world_time:
            last_world_time = world_time
            frozen_steps = 0
            unique_count_at_freeze = len(unique_md5s)
        elif world_time >= 0:
            frozen_steps += 1
            #overnight-v3 lesson: short world_time stalls are NORMAL (injected
            # keys dropped while the hero is mid-step); the old Esc-poke every
            # 4 steps fired into that healthy state, opened the pause menu and
            # the agents Exit-clicked. Pokes are now ONE-shot and only on a
            # TRUE stall: world_time frozen AND no new unique frame for 12
            # steps (flicker-immune). The URGENT text (frozen>=8) asks the
            # MODEL to press Esc itself - that works (qw5b step 13).
            no_new_frame = len(unique_md5s) == unique_count_at_freeze
            if (frozen_steps >= 12 and frozen_steps % 12 == 0
                    and no_new_frame and world_time > 0):
                safe_esc()
                jlog({"step": step, "event": "frozen_nudge", "world_time": world_time})
                stats["frozen_nudges"] = stats.get("frozen_nudges", 0) + 1
                print(f"[{step:4d}] TRUE stall (wt={world_time}, frames static) -> Esc poke #{stats['frozen_nudges']}")
                time.sleep(1.0)
            if frozen_steps >= 25:
                if args.from_title:
                    # fresh_run is a no-op in from-title mode (long2: five
                    # "restarts" changed nothing and still ended the session)
                    jlog({"step": step, "event": "world_frozen",
                          "world_time": world_time, "level": st.get("level_id")})
                    print(f"[{step:4d}] world_time frozen at {world_time} "
                          f"({st.get('level_id')}) - from-title mode, no restart")
                    leave_building("world frozen")
                    frozen_steps = 0
                    continue
                restarts += 1
                jlog({"step": step, "event": "world_frozen_restart",
                      "world_time": world_time, "restarts": restarts})
                print(f"world_time frozen at {world_time} for 20 steps -> restart #{restarts}")
                if restarts > 4:
                    bundle(session_dir, game, "world_frozen", frames_dir,
                           jsonl_path, "5 restarts spent")
                    break
                fresh_run("world frozen")
                frozen_steps = 0
                continue
        # --- what did the previous action do? (walls swallow taps silently) ---
        # menu screens have no game state: their scene / window come from
        # the UI probe, so taps are judged there too
        ui_now = ui_state() if (st.get("error") and args.from_title) else {}
        hpos = st.get("hero", {}).get("pos") or {}
        vs = {"scene": st.get("scene") or ui_now.get("scene") or "",
              "window": st.get("window") or ui_now.get("window") or "",
              "depth": depth if not st.get("error") else None,
              "pos": hpos if not st.get("error") else {},
              "wt": world_time, "ok": not st.get("error")}
        changed = frame_change(prev_png, png) if prev_act else 1.0
        kind, outcome_txt = outcome_of(prev_act, vs, changed)
        if kind and prev_act and prev_act.get("applied") and not prev_act["applied"].startswith("nudge"):
            jlog({"step": prev_act["step"], "event": "outcome", "outcome": kind,
                  "action": prev_act["applied"]})
        if kind == "noop":
            stats["noops"] = stats.get("noops", 0) + 1
            no_op_streak += 1
            a = prev_act["action"]
            if a.get("kind") in ("CLICK", "LONGCLICK"):
                dead_taps.append(((a["x"], a["y"]), prev_act["where"]))
        elif kind:
            no_op_streak = 0

        if args.start_in_level and world_time > 0:
            lvl = args.start_in_level
            args.start_in_level = ""
            if st.get("level_id") != lvl:
                r = game._get(f"/debug/descend_to?id={lvl}", timeout=60)
                if '"success"' not in r.text:  # not an exit: force the switch
                    r = game._get(f"/debug/go_to_level?id={lvl}", timeout=60)
                jlog({"step": step, "event": "start_in_level", "response": r.text[:200]})
                print(f"start in {lvl}: {r.text[:120]}")
                reset_arrival(reset_spawn=False)
                time.sleep(3)
                wait_world_live(game)
                continue

        stats["max_depth"] = max(stats["max_depth"], depth if isinstance(depth, int) else 0)
        if isinstance(depth, int) and depth >= 0:
            last_depth[0] = depth
        if isinstance(hp, int) and hp >= 0:
            stats["min_hp"] = min(stats["min_hp"], hp)
            if hp <= 0:
                stats["deaths"] += 1

        glogs = game.logs().get("logs") or []
        if glogs:
            jlog({"step": step, "event": "glog", "lines": glogs})
            glog_digest.extend(g for g in glogs if "isolated rooms" not in g)

        rolling = os.path.join(frames_dir, "frame_last.png")
        with open(rolling, "wb") as f:
            f.write(png)
        if step % 25 == 0:
            with open(os.path.join(frames_dir, f"frame_{step:04d}.png"), "wb") as f:
                f.write(png)
        if args.streamer:
            # clean frame (no ruler/arrow overlays) for the video
            with open(os.path.join(frames_dir, f"step_{step:04d}.png"), "wb") as f:
                f.write(png)

        stalled = (md5 == last_frame_md5)
        identical = identical + 1 if stalled else 0
        last_frame_md5 = md5

        # --- model turn ---
        view = img_to_data_url(png)
        draw_ruler(view, grid=True)
        draw_entrance_arrow(view, st)
        draw_last_click(view, last_click[0], last_click[1])
        zoom, (zx0, zy0, zx1, zy1) = zoom_crop(view)
        enc = []
        for im in (view, zoom):
            b = io.BytesIO()
            im.save(b, format="PNG")
            enc.append(base64.b64encode(b.getvalue()).decode())

        hint_txt = track_context(st)

        # image 3: the frame before the last action, tap location marked
        parts = [view, zoom]
        if not args.no_prev_frame and prev_png is not None:
            pv = img_to_data_url(prev_png)
            draw_ruler(pv, grid=True)
            pa = (prev_act or {}).get("action") or {}
            if pa.get("kind") in ("CLICK", "LONGCLICK"):
                draw_last_click(pv, pa["x"], pa["y"])
            parts.append(pv)
        for im in parts[2:]:
            b = io.BytesIO()
            im.save(b, format="PNG")
            enc.append(base64.b64encode(b.getvalue()).decode())

        def img_part(i):
            return {"type": "image_url", "image_url":
                    {"url": f"data:image/png;base64,{enc[i]}"}}

        hpos = st.get("hero", {}).get("pos") or {}
        state_txt = state_line(st)
        _track_arrival(st)
        stuck_txt = stuck_turn(st)
        if stuck_txt and state_txt:
            state_txt += " " + stuck_txt
        if state_txt:
            lw = st.get("level", {})
            state_txt += (f" Level size {lw.get('width')}x{lw.get('height')}.")
        exit_txt = ""
        if args.hint_exit:
            tgt = guidance_target(st)
            if tgt and hpos.get("x", -1) >= 0:
                dx, dy = tgt[0] - hpos["x"], tgt[1] - hpos["y"]
                if abs(dx) + abs(dy) <= 1:
                    exit_txt = (f" The way onward ({tgt[2]}) is at/next to your hero's tile."
                                + (" You are standing on it - step off with one key, then CLICK it again."
                                   if dx == 0 and dy == 0 else
                                   " Identify it in the zoom and ZCLICK it."))
                else:
                    comp = []
                    if dx:
                        comp.append(f"{abs(dx)} tile(s) {'east' if dx > 0 else 'west'}")
                    if dy:
                        comp.append(f"{abs(dy)} tile(s) {'south' if dy > 0 else 'north'}")
                    exit_txt = (f" The way onward ({tgt[2]}) is about {', '.join(comp)} "
                                f"of your hero. Travel toward it until you see it in "
                                f"the zoom, then ZCLICK it.")
        user_content = [
            img_part(0),
            {"type": "text", "text": "Image 1: full game view, AFTER your last action."},
            *([img_part(2),
               {"type": "text", "text":
                "Image 3: the screen BEFORE your last action; the blue "
                "crosshair marks where you tapped - compare with image 1."}]
              if len(enc) > 2 else []),
            img_part(1),
            {"type": "text", "text":
                f"Image 2: 2x zoom of the center region around your hero, "
                f"covering full-view x {zx0}-{zx1}, y {zy0}-{zy1}. "
                + (state_txt + " " if state_txt else "") + exit_txt},
            {"type": "text", "text":
                ("URGENT: your last "
                 f"{frozen_steps} actions changed NOTHING on screen (and any open "
                 "window/dialog is eating movement keys) - stop repeating the same "
                 "key. First press ACTION: KEY Esc to close whatever is open, then "
                 "look again." if (frozen_steps >= 8 and world_time > 0)
                 else ("URGENT: your last "
                       f"{no_op_streak} actions in a row did NOTHING - every click "
                       "landed on a wall or an unreachable tile. Stop clicking near the "
                       "hero's current spot: click a clearly different, open floor tile "
                       "further away, or press a movement key." if no_op_streak >= 4
                 else ("REPEAT WARNING: you have emitted the same action "
                       f"{repeat_action_count} times in a row and it barely moves "
                       "you. Think about WHY (wall in the way? wrong direction?), "
                       "then vary your actions using the GROUND-TRUTH STATE "
                       "entrance direction." if repeat_action_count >= 6
                       else "Decide the next action.")))}]
        if hint_txt:
            user_content.insert(1, {"type": "text", "text": hint_txt})
        # menu screens: no hero state, say where the player is
        if st.get("error") and args.from_title:
            if ui_now.get("scene"):
                user_content.insert(1, {"type": "text", "text":
                    f"MENU (no game running): scene {ui_now.get('scene')}"
                    + (f", window {ui_now.get('window')} open" if ui_now.get("window") else "")
                    + ". You are navigating the start menus like a player."})
        if outcome_txt:
            here = ((hpos.get("x"), hpos.get("y")) if hpos.get("x", -1) >= 0
                    else ("menu", vs["scene"]))
            dead_here = [xy for xy, w in dead_taps if w == here][-8:]
            dead_txt = (" Clicks that had NO effect from this position (do not repeat): "
                        + ", ".join(f"({x},{y})" for x, y in dead_here) + "."
                        if len(dead_here) >= 2 else "")
            user_content.insert(1, {"type": "text", "text":
                                    "RESULT OF YOUR PREVIOUS ACTION: " + outcome_txt + dead_txt})
        if args.streamer and said_toks:
            user_content.insert(1, {"type": "text", "text":
                "Your recent on-air comments (do NOT repeat them; stay silent "
                "unless something NEW happened): " + " | ".join(said_texts[-4:])})
        if turn_log:
            episode = " | ".join(t for t in turn_log[-args.history:])
            user_content.insert(1, {"type": "text", "text":
                "EPISODE LOG (your recent turns, oldest first): " + episode})
        if memory_pad:
            user_content.insert(1, {"type": "text", "text":
                "YOUR MEMORY PAD (durable knowledge you wrote/summarized "
                "earlier this run):\n- " + "\n- ".join(memory_pad)})
        if glog_digest:
            user_content.insert(1, {"type": "text", "text":
                "Recent game events (the game's own narration, ground truth): "
                + " | ".join(g.replace("**", "").replace("\n", " ")[:90]
                             for g in list(glog_digest)[-6:])})
        if qa_notes_recent:
            user_content.insert(1, {"type": "text", "text":
                "Everything you already reported (NEVER report these again, "
                "rewording still counts as a repeat): "
                + " | ".join(list(qa_notes_recent)[-12:])})
        sys_prompt = SYSTEM_PROMPT + ("\n\n" + STREAMER_PROMPT if args.streamer else "")
        if args.from_title:
            sys_prompt += "\n\n" + TITLE_PROMPT.replace("{hero}", args.hero.title())
        messages = [{"role": "system", "content": sys_prompt},
                    {"role": "user", "content": user_content}]

        # --- summarization phase: compress turns older than the episode-log
        # tail into the memory pad, agent-driven (Mike directive) ---
        turns_since_summary += 1
        if (args.summary_every and turns_since_summary >= args.summary_every
                and len(turn_log) > args.history):
            turns_since_summary = 0
            old_tail = turn_log[:-args.history]
            try:
                sum_msgs = [
                    {"role": "system", "content": SUMMARIZER_PROMPT},
                    {"role": "user", "content":
                        "CURRENT MEMORY PAD:\n"
                        + ("- " + "\n- ".join(memory_pad) if memory_pad else "(empty)")
                        + "\n\nTURNS TO DIGEST:\n" + "\n".join(old_tail)}]
                sum_text = player.raw(sum_msgs, max_tokens=600, temperature=0.3,
                                      content_only=True)
                lines = [ln.strip()[1:].strip() for ln in sum_text.splitlines()
                         if ln.strip().startswith("-")][:14]
                lines = [ln for ln in lines if ln]
                if lines:
                    memory_pad[:] = lines[:14]
                    summary_calls += 1
                    log_memory("summary", None)
                    print(f"  [MEM] summarizer updated pad ({len(memory_pad)} lines)")
            except Exception as e:
                print(f"  [MEM] summarizer failed, pad kept: {e}")

        thought, notes, memos, action, err, samples_used = "", [], [], None, None, 0
        t0 = time.time()
        try:
            text, thought, notes, memos, action, samples_used = player.ask(messages)
        except Exception as e:
            err = f"llm: {e}"
        llm_step_s = time.time() - t0
        t_model += llm_step_s
        if text:
            replies_log.write(json.dumps(
                {"step": step, "t": datetime.now().isoformat(timespec="seconds"),
                 "samples": samples_used, "text": text}, ensure_ascii=False) + "\n")
            replies_log.flush()

        # QA observations -> qa_notes.jsonl + a frame evidence copy per noted step
        for n in notes:
            rep = note_is_repeat(n, past_notes)
            toks = set(re.findall(r"[a-z0-9]+", n.lower()))
            if rep is None and toks:
                past_notes.append((step, toks))
                qa_notes_recent.append(n)
                stats["notes"] += 1
            else:
                stats["repeat_notes"] = stats.get("repeat_notes", 0) + 1
            ev = ""
            if not st.get("error"):
                try:
                    ev_path = os.path.join(frames_dir, f"qa_step_{step:04d}.png")
                    with open(ev_path, "wb") as f:
                        f.write(png)
                    ev = os.path.basename(ev_path)
                except OSError:
                    pass
            row_n = {"step": step, "t": datetime.now().isoformat(timespec="seconds"),
                     "depth": depth, "hp": hp, "note": n, "frame": ev,
                     "repeat_of": rep}
            notes_log.write(json.dumps(row_n, ensure_ascii=False) + "\n")
            notes_log.flush()
            print(f"  [NOTE{'=rep' + str(rep) if rep is not None else ''}] {n[:150]}")

        applied = None
        t_act = None
        if err:
            stats["parse_fail"] += 1
        elif action is None:
            stats["no_action"] += 1
            no_action_run += 1
            if no_action_run == 4:
                safe_esc()
                applied = "nudge:esc"
        else:
            no_action_run = 0
            if action["kind"].startswith("Z"):  # zoom-image px -> full-view px
                fx = zx0 + action["x"] / 2.0
                fy = zy0 + action["y"] / 2.0
                action = dict(action, kind=action["kind"][1:],  # ZCLICK->CLICK
                              x=int(max(0, min(VIEW_W - 1, fx))),
                              y=int(max(0, min(VIEW_H - 1, fy))),
                              zraw=f"{action['x']},{action['y']}")
                stats["zclicks"] = stats.get("zclicks", 0) + 1
            if action["kind"] in ("CLICK", "LONGCLICK"):
                gx, gy = int(action["x"] / SCALE), int(action["y"] / SCALE)
                last_click = [action["x"], action["y"]]
                if action["kind"] == "LONGCLICK":
                    game.long_tap(gx, gy)
                    stats["longtaps"] += 1
                    applied = f"longTap({gx},{gy})"
                else:
                    game.tap(gx, gy)
                    stats["taps"] += 1
                    applied = f"tap({gx},{gy})"
                    if "zraw" in action:
                        applied += f"<z{action['zraw']}"
            elif action["kind"] == "KEY":
                if action["key"] == "Esc" and on_menu():
                    # TitleScene back = the app exits (a clean, silent death
                    # of the game process - long1 step 47); StartScene back
                    # drops back to the title. No window to close there.
                    applied = "blocked:Esc on a menu screen (it would quit the game)"
                else:
                    game.key(KEYMAP[action["key"]])
                    stats["keys"] += 1
                    applied = f"key:{action['key']}"
            else:  # WAIT
                game.key(KEYMAP["Space"])
                stats["waits"] += 1
                applied = "WAIT"
            t_act = time.time()
            action_notes.append(applied)
            # episode-log tail: what the model sees of its own past turns
            th = f' "{thought[:80]}"' if thought else ""
            turn_log.append(f"step{step}[{str(hpos.get('x'))},{hpos.get('y')}"
                            f" hp{hp}]{th} {applied}")
            turn_log[:] = turn_log[-(args.history + args.summary_every):]
            # agent-written memory (MEMO verb) -> pad
            for m in memos:
                if m and m not in memory_pad:
                    memory_pad.append(m[:160])
                    memory_pad[:] = memory_pad[-14:]
                    log_memory("memo", None)
                    stats["memos"] = stats.get("memos", 0) + 1
                    print(f"  [MEMO] {m[:120]}")
            # parrot-crawl counter (val1: 97 key presses -> 17 turns because
            # the model spammed one key into walls); feeds the REPEAT WARNING
            if applied == prev_applied:
                repeat_action_count += 1
            else:
                repeat_action_count = 0
            prev_applied = applied

        if hints is not None and applied and cur_keys:
            # this turn (action + what the game said before it) is experience
            # for the context it was decided in
            line = (f"step{step} tile({hpos.get('x')},{hpos.get('y')}) hp{hp} "
                    f'\"{thought[:110]}\" -> {applied}'
                    + (" | game said: " + " / ".join(g[:70] for g in glogs[:3])
                       if glogs else ""))
            for k in cur_keys:
                if k:
                    seg.setdefault(k, []).append(line)

        prev_act = {"step": step, "action": action, "applied": applied,
                    "st": vs,
                    "md5": md5,
                    "where": (hpos.get("x"), hpos.get("y")) if hpos.get("x", -1) >= 0
                    else ("menu", vs["scene"])}
        prev_png = png
        # --- trace row ---
        row = {"step": step, "depth": depth, "hp": hp, "world_time": world_time,
               "hero_tile": hpos or None, "gold": st.get("hero", {}).get("gold"),
               "buffs": st.get("hero", {}).get("buffs") or [],
               "frame_md5": md5,
               "identical_run": identical, "applied": applied,
               "samples": samples_used, "notes": len(notes),
               "llm_s": round(llm_step_s, 1),
               # UI context (self-hints are keyed on these)
               "scene": st.get("scene"), "window": st.get("window"),
               "level_key": cur_keys[0] if cur_keys else None,
               "level_id": st.get("level_id")}
        if thought:
            row["thought"] = thought[:300]
        if args.streamer:
            # wall-clock span of the turn: frame shown -> reply logged (the
            # realtime video times comments and HUD to these)
            row["t0"], row["t_end"] = round(t_step0, 3), round(time.time(), 3)
            row["t_act"] = round(t_act, 3) if t_act else None
            # spoken line (falls back to the thought when the model omitted SAY)
            row["say"] = say_of(text) if text else ""
            # anti-chatter: a reworded repeat of a recent comment is dropped,
            # and comments are rate-limited (the model rewords "one more try"
            # endlessly at a wedge) - except on a depth change
            too_soon = (step - last_say_step[0] < SAY_MIN_GAP_TURNS
                        and depth == last_say_depth[0])
            if row["say"] and too_soon:
                row["say_repeat_of"], row["say"] = "rate-limit", ""
            if row["say"] and note_is_repeat(row["say"], said_toks) is None:
                said_toks.append((step, set(re.findall(r"[a-z0-9]+", row["say"].lower()))))
                said_texts.append(row["say"])
                last_say_step[0], last_say_depth[0] = step, depth
            else:
                row["say_repeat_of"] = note_is_repeat(row["say"], said_toks) if row["say"] else None
                row["say"] = ""
            if notes:
                row["notes_list"] = notes
        if action:
            row["action"] = action
        if err:
            row["error"] = err
        jlog(row)

        if step % 5 == 0:
            hp_s = hp if isinstance(hp, int) else "?"
            print(f"[{step:4d}] depth={depth} hp={hp_s} "
                  f"{applied or err or 'no_action'}")

        # --- stall nudge ---
        if identical >= args.stall_frames and (st.get("error") is None):
            safe_esc()
            stalls_nudged += 1
            identical = 0
            jlog({"step": step, "event": "stall_nudge", "n": stalls_nudged})
            if stalls_nudged >= 4:
                b = bundle(session_dir, game, "stall", frames_dir,
                           jsonl_path, f"4 nudges spent at step {step}")
                print(f"STALL BUNDLE -> {b}")
                stalls_nudged = 0
                break

        if stats["deaths"] >= 3:
            print("hero died (3 hp<=0 readings) - ending session")
            jlog({"step": step, "event": "hero_dead"})
            bundle(session_dir, game, "hero_dead", frames_dir, jsonl_path,
                   f"depth {depth}")
            break

        time.sleep(args.settle)

    # --- summary ---
    for k in list(seg) + list(cur_keys or ()):  # every context seen
        learn_key(k)
    hints_log.close()

    stop_recording()  # EOF -> ffmpeg finalizes the file; must precede the game shutdown

    summary = dict(stats)
    summary["session"] = args.session
    summary["seed"] = args.seed
    summary["hero"] = args.hero
    summary["hint_exit"] = args.hint_exit
    summary["memos"] = stats.get("memos", 0)
    summary["summary_calls"] = summary_calls
    summary["memory_pad_final"] = memory_pad
    summary["model_llm_s"] = round(t_model, 1)
    summary["finished"] = datetime.now().isoformat(timespec="seconds")
    summary["contexts_learned"] = hints_learned
    summary["realtime_frames"] = sum(m.get("frames", 0) for m in segments)
    with open(os.path.join(session_dir, "summary.json"), "w") as f:
        json.dump(summary, f, indent=2)
    print(json.dumps(summary, indent=2))

    if args.streamer:
        try:
            render_video(session_dir)
            render_realtime(session_dir, speed=args.rt_speed)
        except Exception as e:
            print(f"streamer video FAILED: {e}", file=sys.stderr)

    if not args.no_boot and game.proc and game.proc.poll() is None:
        os.killpg(os.getpgid(game.proc.pid), signal.SIGTERM)
        try:
            game.proc.wait(15)
        except subprocess.TimeoutExpired:
            os.killpg(os.getpgid(game.proc.pid), signal.SIGKILL)


if __name__ == "__main__":
    main()
