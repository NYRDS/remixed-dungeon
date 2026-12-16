#!/usr/bin/env python3
"""Lumine2 playtest harness for Remixed Dungeon (bd aj7y harness MVP / d3f9 soak).

Turn-based adaptation of the Lumine2 real-time loop (12-08 greenlight design):
1 frame -> 1 action -> settle -> repeat, ctx kept ~6-8K (sidesteps the GDN
long-context collapse, llama.cpp #27623). The model sees ONLY pixels - the
debug webserver is used for run setup (start_game) and the independent
watchdog (ground truth + stall detector + crash bundles), never to play.

Input mapping (native Lumine2 action grammar -> RPD):
  "dx dy wheel<|action_sep|> six 33ms key chunks" per 200ms step
  - dx/dy    -> virtual cursor (drawn on the frame as a red crosshair, like a
                real player's cursor), integrated in 720p space, clamped
  - LB       -> /debug/inject tap at the cursor (scaled back to 800x480)
  - RB       -> /debug/inject longTap (RPD long-press = inspect)
  - wheel    -> logged, not mapped (RPD has no scroll binding)
  - keys     -> each chunk TRANSITION press (newly-held key = one key press;
                in a turn-based game a held key is one move regardless of
                how many 33ms chunks it spans)

Usage:
  python3 lumine_soak.py --session s1 --seed 424242 --hero WARRIOR \
      --ticks 200 --port 8123 --llama http://127.0.0.1:8091
Requires: the game desktop jar, a llama-server with Lumine2-AD-Q6_K + mmproj
(see README), python3 requests + Pillow.
"""

import argparse
import base64
import hashlib
import io
import json
import os
import re
import shutil
import signal
import subprocess
import sys
import time
from datetime import datetime

import requests
from PIL import Image, ImageDraw

REPO = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
JAR = os.path.join(REPO, "RemixedDungeonDesktop", "build", "libs", "RemixedDungeon.jar")

GAME_W, GAME_H = 800, 480
VIEW_W, VIEW_H = 1280, 720  # Lumine2's native 720p regime
SCALE = VIEW_W / GAME_W

# Lumine2 key name -> libGDX Input.Keys code (desktop injects libGDX codes;
# GameScene matches them against the desktop KeyEvent wrapper's constants).
KEYMAP = {}
for i, ch in enumerate("ABCDEFGHIJKLMNOPQRSTUVWXYZ"):
    KEYMAP[ch] = 29 + i
for i in range(10):
    KEYMAP[f"{'Zero One Two Three Four Five Six Seven Eight Nine'.split()[i]}"] = 7 + i
for i in range(12):
    KEYMAP[f"F{i + 1}"] = 131 + i
KEYMAP.update({
    "Shift": 59, "RShift": 60, "Ctrl": 113, "RCtrl": 114, "Alt": 57, "RAlt": 58,
    "Enter": 66, "Esc": 111, "Tab": 61, "Space": 62, "Backspace": 67,
    "Up": 19, "Down": 20, "Left": 21, "Right": 22,
    "Home": 122, "End": 123, "PageUp": 92, "PageDown": 93, "Insert": 124,
    "Minus": 69, "Equal": 70, "BracketLeft": 71, "BracketRight": 72,
    "Backslash": 73, "Semicolon": 74, "Apostrophe": 75, "Slash": 76,
    "Comma": 55, "Period": 56, "Backquote": 68, "CapsLock": 115,
})

SYSTEM_PROMPT = """You are the player-agent of the turn-based pixel roguelike Remixed Dungeon shown in the screenshot (1280x720). The game is TURN-BASED: each of your actions advances the world by one step. Your cursor is the red crosshair on the screenshot.
Reply with optional one-sentence thought, then EXACTLY ONE action in your trained format: <|action_start|>dx dy wheel<|action_sep|> chunk1<|action_sep|>...six chunks<|action_end|>.
dx dy move the cursor in pixels; LB in a chunk = left click at the cursor; RB = right click (long-press, inspect). Keys: W A S D I E Z C Space Esc Enter Up Down Left Right F1.
WASD moves the hero one step per press. LB clicks ground to walk, clicks adjacent enemies to attack, clicks doors and items, clicks UI buttons. I opens the inventory (then click an item to use/equip). Space waits one turn. Esc closes windows. Z searches for secrets. The red bar top-left is health - when low, retreat or heal from the inventory. In the TOWN (first screen), walk to the dark stairway gate among the buildings and click it to enter the dungeon. Deeper floors: descend stairways (dark step tiles), fight weak monsters by walking into them, pick up gold and better equipment. NEVER omit the action.
To MOVE the hero one step, hold a direction key in all six chunks: <|action_start|>0 0 0<|action_sep|> W<|action_sep|> W<|action_sep|> W<|action_sep|> W<|action_sep|> W<|action_sep|> W<|action_end|>
To CLICK somewhere, first move the cursor with dx dy then hold LB: <|action_start|>150 100 0<|action_sep|> LB<|action_sep|> LB<|action_sep|><|action_sep|><|action_sep|><|action_end|>
Acting (clicking/moving) is always better than waiting."""

# non-greedy DOTALL: the model (esp. with image input) can emit several
# partial action attempts interleaved with thought fragments before a final
# well-formed one - take the LAST complete block whose head parses
ACTIONS_RE = re.compile(r"<\|action_start\|>(.*?)<\|action_end\|>", re.S)
THOUGHT_RE = re.compile(r"<\|thought_start\|>(.*?)<\|thought_end\|>", re.S)
SEP = "<|action_sep|>"


class Game:
    def __init__(self, port, proc=None, rundir=None, log=None):
        self.port = port
        self.proc = proc
        self.rundir = rundir
        self.log = log
        self.base = f"http://127.0.0.1:{port}"

    def _get(self, path, timeout=15):
        return requests.get(self.base + path, timeout=timeout,
                            proxies={"http": None, "https": None})

    def ready(self):
        try:
            return self._get("/ready", timeout=3).json().get("ready", False)
        except Exception:
            return False

    def alive(self):
        return self.proc is None or self.proc.poll() is None

    def screenshot(self):
        r = self._get("/debug/screenshot", timeout=15)
        r.raise_for_status()
        return r.content

    def state(self):
        try:
            return self._get("/debug/get_game_state", timeout=8).json()
        except Exception as e:
            return {"error": str(e)}

    def inject(self, **params):
        q = "&".join(f"{k}={v}" for k, v in params.items())
        try:
            return self._get(f"/debug/inject?{q}", timeout=15).json()
        except Exception as e:
            return {"error": str(e)}

    def tap(self, x, y, hold=80):
        return self.inject(action="tap", x=int(x), y=int(y), hold_ms=hold)

    def key(self, code, hold=60):
        return self.inject(action="key", key=int(code), hold_ms=hold)

    def long_tap(self, x, y, hold=600):
        return self.inject(action="longTap", x=int(x), y=int(y), hold_ms=hold)

    def logs(self):
        try:
            return self._get("/debug/get_recent_logs", timeout=8).json()
        except Exception:
            return {}


def boot_game(args, session_dir):
    """Fresh rundir, minimized window, debug webserver. cwd=rundir is the
    desktop storage recipe (memory: desktop launch needs cwd=rundir)."""
    rundir = os.path.join(session_dir, "rundir")
    mod_dir = os.path.join(rundir, "mods", "Remixed")
    # exist_ok: reboot-on-death reuses the session's rundir (qw5b: first live
    # reboot died on [Errno 17] File exists)
    os.makedirs(mod_dir, exist_ok=True)
    # canonical desktop layout = the dist-zip merge: main assets + the three
    # desktop overlays all inside mods/Remixed (a bare src/main/assets symlink
    # misses fonts/ and strings_en.json -> fatal boot crash)
    for layer in ("RemixedDungeon/src/main/assets",
                  "RemixedDungeonDesktop/src/desktop/assets",
                  "RemixedDungeonDesktop/src/desktop/d_assets",
                  "RemixedDungeonDesktop/src/desktop/l10ns"):
        # exclude scripts: assets carries a dangling scripts symlink that
        # cannot replace the materialized scripts dir on reboot (rsync 23)
        subprocess.run(["rsync", "-a", "--exclude", "scripts",
                        os.path.join(REPO, layer) + "/",
                        mod_dir + "/"], check=True)
    # assets/scripts is a dangling symlink to the repo-root scripts/ tree
    # (snap packaging dereferences it the same way) - a merged dir needs the
    # real files or boot dies on scripts/lib/StackTracePlus.lua
    scripts_in_mod = os.path.join(mod_dir, "scripts")
    if os.path.islink(scripts_in_mod):
        os.remove(scripts_in_mod)  # dangling copy from the assets layer
    subprocess.run(["rsync", "-a", "--delete", "-L",
                    os.path.join(REPO, "scripts") + "/",
                    scripts_in_mod + "/"], check=True)
    soak_guard = os.path.join(os.path.dirname(os.path.abspath(__file__)),
                              "..", "qwen_soak", "soak_guard.lua.patch")
    if os.path.exists(soak_guard):
        # qwen soak safety net: neuter the pause-menu rows that end the
        # process (agents keep Exit-clicking; see REPORT section 7)
        menu = scripts_in_mod + "/windows/wndInGameMenu.lua"
        if os.path.exists(menu):
            src = open(menu, encoding="utf-8").read()
            # "do end" = valid empty statement; replacing with bare `return`
            # leaves illegal double-returns (LuaJ reports that as a nonsense
            # "unexpected symbol 274" - offline-repro'd 12-16)
            open(menu, "w", encoding="utf-8").write(
                src.replace("Game:shutdown()",
                            "do end -- soak guard: process exit disabled")
                   .replace("GameLoop:switchScene(TitleScene)",
                            "do end -- soak guard: title switch disabled"))

    cmd = ["java", "--add-opens", "java.base/java.util=ALL-UNNAMED",
           "-jar", JAR, f"--webserver={args.port}", "--minimized",
           "--mod=Remixed", "--fps=60"]
    out = open(os.path.join(session_dir, "game.stdout.log"), "w")
    err = open(os.path.join(session_dir, "game.stderr.log"), "w")
    proc = subprocess.Popen(cmd, cwd=rundir, stdout=out, stderr=err,
                            preexec_fn=os.setsid)
    return Game(args.port, proc=proc, rundir=rundir), out, err


def wait_ready(game, timeout_s=180):
    t0 = time.time()
    while time.time() - t0 < timeout_s:
        if not game.alive():
            return False, "process died during boot"
        if game.ready():
            return True, "ok"
        time.sleep(2)
    return False, "boot timeout"


class Lumine:
    def __init__(self, base_url, model):
        self.base = base_url.rstrip("/")
        self.model = model
        self.proxies = {"http": None, "https": None}

    def ask_once(self, messages, max_tokens=600, temperature=0.9):
        payload = {
            "model": self.model,
            "messages": messages,
            "max_tokens": max_tokens,
            "temperature": temperature,
        }
        r = requests.post(self.base + "/v1/chat/completions", json=payload,
                          timeout=240, proxies=self.proxies)
        r.raise_for_status()
        msg = r.json()["choices"][0]["message"]
        # llama.cpp may route the stream into reasoning_content depending on
        # template handling - the action is in one of the two channels
        return (msg.get("content") or "") + "\n" + (msg.get("reasoning_content") or "")

    def ask(self, messages, max_tokens=600, temperature=0.9, samples=4):
        """Retry-sampling: on image input the AD quant collapses to the null
        action (dx=dy=0, empty chunks) most of the time; the null is a legal
        WAIT action but should not end every step - resample until a real
        action or the sample budget is spent."""
        for i in range(samples):
            # escalate temperature on retries - the null mode is sharp at low
            # temp; diversity is what escapes it
            text = self.ask_once(messages, max_tokens,
                                 min(temperature + 0.15 * i, 1.2))
            thought, action = parse_action(text)
            if action is not None and not is_null_action(action):
                return text, thought, action, i + 1
            last = (text, thought, action, i + 1)
        return last


def parse_action(text):
    """-> (thought, {kind, dx, dy, wheel, chunks, raw}) | (thought, None)"""
    thought_m = THOUGHT_RE.search(text)
    thought = thought_m.group(1).strip() if thought_m else ""

    # the model (esp. with image input) can emit several partial action
    # attempts interleaved with thought fragments before a final well-formed
    # one - take the LAST complete block whose head parses as 3 ints
    body = None
    for cand in reversed(ACTIONS_RE.findall(text)):
        head = cand.split(SEP)[0].split()
        if len(head) >= 3:
            try:
                int(head[0]), int(head[1]), int(head[2])
                body = cand
                break
            except ValueError:
                continue

    if body is None:
        # no special-token markers: look for a bare "dx dy wheel" head line
        for line in reversed(text.strip().splitlines()):
            if re.match(r"^\s*-?\d+\s+-?\d+\s+-?\d+\s*$", line):
                body = line.strip()
                break
    if body is None:
        return thought, None

    parts = body.split(SEP)
    head = parts[0].split()
    dx, dy, wheel = int(head[0]), int(head[1]), int(head[2])
    chunks = [c.strip() for c in parts[1:7]]
    return thought, {"dx": dx, "dy": dy, "wheel": wheel,
                     "chunks": chunks, "raw": body.strip()}


def is_null_action(action):
    """The AD-quant image-mode collapse: an all-empty action or a small
    cursor wiggle with no keys/buttons. A legal wait should be explicit
    (Space) or zero; anything else with no effect is a retry trigger.
    Deliberate aiming (|dx|+|dy| > 40) is NOT a wiggle."""
    if " ".join(action["chunks"]).strip():
        return False
    if abs(action["dx"]) + abs(action["dy"]) > 40:
        return False
    return True


MOUSE_KEYS = {"LB", "RB", "MB"}


def chunk_key_presses(chunks):
    """Six 33ms chunks -> ordered list of distinct key-press events: a key
    counts once per contiguous hold (down-transition), turn-based semantics."""
    presses = []
    prev = set()
    for chunk in chunks:
        keys = set(chunk.split()) - MOUSE_KEYS  # LB/RB/MB are click actions
        for k in sorted(keys - prev):
            presses.append(k)
        prev = keys
    return presses


def draw_cursor(img, x, y):
    d = ImageDraw.Draw(img)
    d.line([(x - 9, y), (x - 3, y)], fill=(255, 40, 40), width=2)
    d.line([(x + 3, y), (x + 9, y)], fill=(255, 40, 40), width=2)
    d.line([(x, y - 9), (x, y - 3)], fill=(255, 40, 40), width=2)
    d.line([(x, y + 3), (x, y + 9)], fill=(255, 40, 40), width=2)
    d.ellipse([x - 1, y - 1, x + 1, y + 1], fill=(255, 40, 40))


def img_to_data_url(png_bytes):
    img = Image.open(io.BytesIO(png_bytes)).convert("RGB")
    img = img.resize((VIEW_W, VIEW_H), Image.LANCZOS)
    return img


def bundle(session_dir, game, kind, frames_dir, jsonl_path, note=""):
    """Crash/stall bundle: last frame + trace + logs + save snapshot."""
    ts = datetime.now().strftime("%H%M%S")
    bdir = os.path.join(session_dir, "bundles", f"{ts}_{kind}")
    os.makedirs(bdir, exist_ok=True)
    if frames_dir:
        for f in sorted(os.listdir(frames_dir))[-3:]:
            shutil.copy(os.path.join(frames_dir, f), bdir)
    if jsonl_path and os.path.exists(jsonl_path):
        shutil.copy(jsonl_path, bdir)
    if game and game.rundir:
        saves = os.path.join(game.rundir, "saves")
        if os.path.isdir(saves):
            shutil.make_archive(os.path.join(bdir, "saves"), "tar", saves)
        for name in ("game.stderr.log", "game.stdout.log"):
            src = os.path.join(session_dir, name)
            if os.path.exists(src):
                tail = open(src, errors="replace").read()[-20000:]
                open(os.path.join(bdir, name), "w").write(tail)
    open(os.path.join(bdir, "note.txt"), "w").write(
        f"{kind} at {datetime.now().isoformat()} step-note: {note}\n")
    return bdir


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--session", default=datetime.now().strftime("s%H%M%S"))
    ap.add_argument("--seed", type=int, default=0)
    ap.add_argument("--hero", default="WARRIOR")
    ap.add_argument("--ticks", type=int, default=200)
    ap.add_argument("--port", type=int, default=8123)
    ap.add_argument("--llama", default="http://127.0.0.1:8091")
    ap.add_argument("--model", default="lumine2")
    ap.add_argument("--settle", type=float, default=1.0,
                    help="seconds to wait after an action")
    ap.add_argument("--history", type=int, default=3,
                    help="kept (frame,action) turns")
    ap.add_argument("--stall-frames", type=int, default=15)
    ap.add_argument("--work", default="/tmp/lumine_soak")
    ap.add_argument("--no-boot", action="store_true",
                    help="reuse an already-running game on --port")
    args = ap.parse_args()

    session_dir = os.path.join(args.work, args.session)
    os.makedirs(session_dir, exist_ok=True)
    frames_dir = os.path.join(session_dir, "frames")
    os.makedirs(frames_dir, exist_ok=True)
    jsonl_path = os.path.join(session_dir, "trace.jsonl")
    trace = open(jsonl_path, "a")

    def jlog(row):
        row["t"] = datetime.now().isoformat(timespec="seconds")
        trace.write(json.dumps(row, ensure_ascii=False) + "\n")
        trace.flush()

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

    # pre-started run: skip menus/char creation entirely (wedge-risk zone is
    # gameplay UI, and fresh heroes die in the town menu loop without this)
    r = game._get(f"/debug/start_game?class={args.hero}"
                  + (f"&seed={args.seed}" if args.seed else ""), timeout=60)
    print("start_game:", r.text[:200])
    jlog({"step": -1, "event": "start_game", "response": r.text[:400]})
    time.sleep(3)

    lumine = Lumine(args.llama, args.model)
    messages = [{"role": "system", "content": SYSTEM_PROMPT}]

    cursor = [VIEW_W // 2, VIEW_H // 2]
    last_frame_md5 = None
    identical = 0
    stalls_nudged = 0
    stats = {"steps": 0, "taps": 0, "longtaps": 0, "keys": 0, "no_action": 0,
             "parse_fail": 0, "errors": 0, "max_depth": 0, "min_hp": 10**9,
             "deaths": 0}
    action_log = []
    action_notes = []
    no_action_run = 0
    idle_run = 0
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
            stats["process_deaths"] = stats.get("process_deaths", 0) + 1
            print(f"GAME PROCESS DEAD at step {step} -> {b}")
            # soak resilience: reboot the game and continue the budget
            # (s2 died silently mid-run 12-16, no hs_err, no exception)
            if stats["process_deaths"] <= 2:
                try:
                    game, out, err = boot_game(args, session_dir)
                    ok, why = wait_ready(game)
                    if not ok:
                        print(f"reboot failed: {why}")
                        break
                    game._get(f"/debug/start_game?class={args.hero}"
                              + (f"&seed={args.seed}" if args.seed else ""),
                              timeout=60)
                    time.sleep(4)
                    last_world_time, frozen_steps = -1, 0
                    jlog({"step": step, "event": "game_rebooted"})
                    continue
                except Exception as e:
                    print(f"reboot failed: {e}")
                    break
            break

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
        st = game.state()
        if st.get("error"):
            # was in a game, now stateless: death/quit moved the scene away
            if in_game:
                left_game += 1
                if left_game >= 3:
                    print(f"game scene left (death/quit?) at step {step}")
                    jlog({"step": step, "event": "left_game"})
                    bundle(session_dir, game, "left_game", frames_dir,
                           jsonl_path, "get_game_state errors after in-game")
                    break
        else:
            in_game = True
            left_game = 0
        hp = st.get("hero", {}).get("hp", -1)
        depth = st.get("depth", st.get("level", {}).get("depth", -1))
        world_time = st.get("hero", {}).get("world_time", -1)

        # menus leave Dungeon statics readable (get_game_state keeps working
        # on the title screen!) - a world_time frozen at one value for many
        # steps means no live simulation is running: recover with a fresh run
        if world_time != last_world_time:
            last_world_time = world_time
            frozen_steps = 0
        elif world_time >= 0:
            frozen_steps += 1
            if frozen_steps >= 20:
                restarts += 1
                jlog({"step": step, "event": "world_frozen_restart",
                      "world_time": world_time, "restarts": restarts})
                print(f"world_time frozen at {world_time} for 20 steps -> restart #{restarts}")
                if restarts > 4:
                    bundle(session_dir, game, "world_frozen", frames_dir,
                           jsonl_path, "5 restarts spent")
                    break
                game._get(f"/debug/start_game?class={args.hero}"
                          + (f"&seed={args.seed}" if args.seed else ""),
                          timeout=60)
                time.sleep(6)
                frozen_steps = 0
                continue
        stats["max_depth"] = max(stats["max_depth"], depth if isinstance(depth, int) else 0)
        if isinstance(hp, int) and hp >= 0:
            stats["min_hp"] = min(stats["min_hp"], hp)
            if hp <= 0:
                stats["deaths"] += 1

        # GLog drains per call - park new lines in the trace for the report
        glogs = game.logs().get("logs") or []
        if glogs:
            jlog({"step": step, "event": "glog", "lines": glogs})

        # rolling frame for bundles + a periodic keeper
        rolling = os.path.join(frames_dir, "frame_last.png")
        with open(rolling, "wb") as f:
            f.write(png)
        if step % 25 == 0:
            with open(os.path.join(frames_dir, f"frame_{step:04d}.png"), "wb") as f:
                f.write(png)

        stalled = (md5 == last_frame_md5)
        identical = identical + 1 if stalled else 0
        last_frame_md5 = md5

        # --- model turn ---
        view = img_to_data_url(png)
        draw_cursor(view, cursor[0], cursor[1])
        buf = io.BytesIO()
        view.save(buf, format="PNG")
        b64 = base64.b64encode(buf.getvalue()).decode()
        # single-turn: fresh image each step + compact semantic notes of the
        # last actions as USER-side text. Feeding raw assistant action text
        # back makes the model imitate its own degenerate no-op actions
        # (probe-verified); semantic notes keep continuity without that.
        user_content = [
            {"type": "image_url", "image_url":
                {"url": f"data:image/png;base64,{b64}"}},
            {"type": "text", "text": "Act now. Emit exactly one action."}]
        if action_notes:
            user_content.insert(1, {"type": "text", "text":
                "Your last moves: " + " | ".join(list(action_notes)[-args.history:])})
        messages = [{"role": "system", "content": SYSTEM_PROMPT},
                    {"role": "user", "content": user_content}]

        thought, action, err, samples_used = "", None, None, 0
        try:
            text, thought, action, samples_used = lumine.ask(messages)
        except Exception as e:
            err = f"llm: {e}"

        applied = None
        if err:
            stats["parse_fail"] += 1
        elif action is None:
            stats["no_action"] += 1
            no_action_run += 1
            if no_action_run == 4:
                # stuck model: close whatever it is staring at, like a poke
                game.key(KEYMAP["Esc"])
                applied = "nudge:esc"
        else:
            no_action_run = 0
            cursor[0] = max(0, min(VIEW_W - 1, cursor[0] + action["dx"]))
            cursor[1] = max(0, min(VIEW_H - 1, cursor[1] + action["dy"]))
            gx, gy = int(cursor[0] / SCALE), int(cursor[1] / SCALE)

            presses = chunk_key_presses(action["chunks"])
            click = "LB" in set(" ".join(action["chunks"]).split())
            rclick = "RB" in set(" ".join(action["chunks"]).split())

            applied = []
            if rclick:
                game.long_tap(gx, gy)
                stats["longtaps"] += 1
                applied.append(f"longTap({gx},{gy})")
            if click:
                game.tap(gx, gy)
                stats["taps"] += 1
                applied.append(f"tap({gx},{gy})")
            for k in presses:
                code = KEYMAP.get(k)
                if code is not None:
                    game.key(code)
                    stats["keys"] += 1
                    applied.append(f"key:{k}")
                elif k and k[0].isdigit():
                    pass  # chunk junk ("0 0 0" fragments), silently ignored
                else:
                    applied.append(f"unmapped:{k}")
            applied = ",".join(applied) if applied else "cursor-only"
            action_log.append(action["raw"])
            # semantic note for the next step's user-side context
            if applied == "cursor-only":
                action_notes.append(f"moved cursor by ({action['dx']},{action['dy']})")
                idle_run += 1
            else:
                action_notes.append(applied)
                idle_run = 0
            if idle_run >= 8:
                # 8 steps of pure cursor-wiggling: poke it out of the loop
                game.key(KEYMAP["Esc"])
                idle_run = 0
                jlog({"step": step, "event": "idle_nudge"})
                stats["idle_nudges"] = stats.get("idle_nudges", 0) + 1

        # --- trace row ---
        row = {"step": step, "depth": depth, "hp": hp, "frame_md5": md5,
               "identical_run": identical, "cursor": list(cursor),
               "applied": applied, "samples": samples_used,
               "stats_lens": len(action_log)}
        if thought:
            row["thought"] = thought[:300]
        if action:
            row["action"] = action["raw"]
        if err:
            row["error"] = err
        jlog(row)

        if step % 5 == 0:
            hp_s = hp if isinstance(hp, int) else "?"
            print(f"[{step:4d}] depth={depth} hp={hp_s} "
                  f"cursor=({cursor[0]},{cursor[1]}) {applied or err or 'no_action'}")

        # --- stall nudge ---
        if identical >= args.stall_frames and (st.get("error") is None):
            game.key(KEYMAP["Esc"])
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
    summary = dict(stats)
    summary["session"] = args.session
    summary["seed"] = args.seed
    summary["hero"] = args.hero
    summary["finished"] = datetime.now().isoformat(timespec="seconds")
    with open(os.path.join(session_dir, "summary.json"), "w") as f:
        json.dump(summary, f, indent=2)
    print(json.dumps(summary, indent=2))

    if not args.no_boot and game.proc and game.proc.poll() is None:
        os.killpg(os.getpgid(game.proc.pid), signal.SIGTERM)
        try:
            game.proc.wait(15)
        except subprocess.TimeoutExpired:
            os.killpg(os.getpgid(game.proc.pid), signal.SIGKILL)


if __name__ == "__main__":
    main()
