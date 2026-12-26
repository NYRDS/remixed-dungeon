#!/usr/bin/env python3
"""Per-level / per-scene hints the playtest agent writes for itself.

The agent keeps a hint store shared by all sessions (one JSON file). Whenever
it leaves a context - a level (level id) or a UI situation (scene + the open
window) - its turns there are handed to the model with the question "what
should you remember for next time", and the answer becomes the hints for
that context. On the next visit (same or any later session) they are shown
to the agent every turn.

Keys: "level:<level id>" and "scene:<Scene>:<Window or '-'>".
"""

import json
import os
import re
import time

MAX_HINTS = 8          # lines kept per context
MIN_TURNS = 4          # shorter visits are not worth an analysis call
MAX_LOG_TURNS = 60     # turns handed to the model per analysis

HINT_PROMPT = """You are the player-agent of the turn-based pixel roguelike Remixed Dungeon. Below is the log of what YOU did in one context of the game (each line: step, hero tile and hp, your thought, your action, game events).
Analyze YOUR OWN experience there and write HINTS FOR YOURSELF for the next time you are in this exact context: what works and what does not (how to use this window or level feature, which clicks/keys are ignored there, what a click really does, where things are relative to where you arrive, how enemies, doors, stairs behave), the mistakes you kept repeating and the correct move instead.
GROUND TRUTH about the controls (never contradict these): a CLICK on a walkable tile makes the hero auto-walk there along a path, however far; WASD keys move exactly one tile; clicking a wall, a tree or a closed door does nothing; Esc during play opens the in-game menu, which must be closed with its Return button; you arrive on a dungeon level standing on the stairs up.
Rules: max 8 lines, each ONE short imperative sentence starting with "- ". Only durable, specific facts you can back with the log - no narration, no guesses, no pixel coordinates. The town keeps its layout between runs, but dungeon levels are generated anew every run: for dungeon levels note only layout-independent lessons (where you arrive, how doors/stairs/enemies behave), never positions. Output ONLY the hint lines.
If existing hints are listed below, they are from earlier sessions: output the full UPDATED list - keep those still true, rewrite those this session contradicted or improved, drop those proved wrong."""


def _toks(s):
    return set(re.findall(r"[a-z0-9]+", s.lower()))


def is_repeat(line, others):
    """True when `line` is a near-duplicate (>50% token overlap) of one of
    `others` (same test as the QA-note repeat filter)."""
    t = _toks(line)
    if not t:
        return True
    return any(len(t & o) * 2 > min(len(t), len(o)) for o in map(_toks, others))


class HintStore:
    def __init__(self, path):
        self.path = path
        self.data = {}
        if os.path.exists(path):
            try:
                with open(path) as f:
                    self.data = json.load(f)
            except ValueError:
                self.data = {}

    def get(self, key):
        return list(self.data.get(key, {}).get("lines", []))

    def put(self, key, lines, session):
        """Replace the hints of `key`. -> the stored lines ([] = unchanged)."""
        lines = [ln.strip()[:220] for ln in lines if ln and ln.strip()][:MAX_HINTS]
        if not lines:
            return []
        entry = self.data.setdefault(key, {"lines": [], "sessions": []})
        entry.update(lines=lines, updated=time.strftime("%Y-%m-%d %H:%M"))
        if session not in entry["sessions"]:
            entry["sessions"].append(session)
        tmp = self.path + ".tmp"
        os.makedirs(os.path.dirname(self.path) or ".", exist_ok=True)
        with open(tmp, "w") as f:
            json.dump(self.data, f, indent=1, ensure_ascii=False)
        os.replace(tmp, self.path)
        return lines


def context_keys(st):
    """-> (level key, scene key or None) of a get_game_state reply. The
    scene key exists only while a window is open: with no window the level
    key already describes the situation (a scene key there just duplicates
    the level's hints)."""
    scene = st.get("scene") or "?"
    win = st.get("window") or ""
    level_id = st.get("level_id") or f"depth{st.get('depth')}"
    return f"level:{level_id}", (f"scene:{scene}:{win}" if win else None)


def key_label(key):
    kind, _, rest = key.partition(":")
    if kind == "level":
        return f"the level '{rest}'"
    scene, _, win = rest.rpartition(":")
    if win == "-":
        return f"the menu screen '{scene}' (no window open)"
    return f"the '{win}' window opened over '{scene}'"


def learn(player, store, key, turns, session):
    """One analysis call over the agent's own turns in `key`. -> the stored
    lines (None = nothing to learn / model returned no lines)."""
    turns = turns or []
    if len(turns) < MIN_TURNS:
        return None
    existing = store.get(key)
    user = (f"CONTEXT: {key_label(key)}\n\nLOG OF YOUR OWN TURNS:\n"
            + "\n".join(t[:240] for t in turns[-MAX_LOG_TURNS:]))
    if existing:
        user += ("\n\nEXISTING HINTS FOR THIS CONTEXT:\n- " + "\n- ".join(existing))
    text = player.raw([{"role": "system", "content": HINT_PROMPT},
                       {"role": "user", "content": user}],
                      max_tokens=900, temperature=0.2, content_only=True)
    lines = [ln.strip()[1:].strip() for ln in text.splitlines()
             if ln.strip().startswith("-")]
    if not lines:
        return None
    # no earlier hints: merge order-preserving, drop near-duplicates
    if not existing:
        merged = []
        for ln in lines:
            if not is_repeat(ln, merged):
                merged.append(ln)
        lines = merged
    return store.put(key, lines, session)


def hints_text(store, keys):
    """The 'YOUR OWN HINTS' message block for the current context, or ''."""
    parts = []
    for key in keys:
        if not key:
            continue
        lines = store.get(key)
        if lines:
            parts.append(f"For {key_label(key)}:\n- " + "\n- ".join(lines))
    if not parts:
        return ""
    return ("YOUR OWN HINTS (lessons you wrote after earlier visits of this "
            "level / window - trust them, they replace trial and error):\n"
            + "\n".join(parts))
