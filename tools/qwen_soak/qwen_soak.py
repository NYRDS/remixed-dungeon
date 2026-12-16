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
- ruler overlay (yellow ticks every 80 px, labels every 160) + last-click
  crosshair: pixel grounding is a general VLM's weak spot, so the frame
  carries coordinate crutches the trained agent never needed
- click coords are given ABSOLUTE in 1280x720 view space (no cursor
  integration); clamped and scaled back to 800x480 game pixels

Usage:
  python3 tools/qwen_soak/qwen_soak.py --session qw1 --seed 424242 \
      --hero WARRIOR --ticks 60 --port 8125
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
from PIL import Image, ImageDraw

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)),
                                "..", "lumine_soak"))
from lumine_soak import (Game, boot_game, wait_ready, bundle, KEYMAP,
                         VIEW_W, VIEW_H, SCALE, img_to_data_url)

DEFAULT_LLM = "http://10.10.10.43:8080"

SYSTEM_PROMPT = """You are the player-agent of the turn-based pixel roguelike Remixed Dungeon, shown in the screenshot (1280x720; yellow ruler ticks every 80 px along the top and left edges are labeled with their pixel coordinate). The game is TURN-BASED: each of your actions advances the world by one step.
Controls:
- WASD keys move the hero one step (W up, A left, S down, D right).
- CLICK x y left-clicks pixel (x,y): click ground to walk there, an adjacent enemy to attack, doors/items/stairs to use them, UI buttons to press them.
- LONGCLICK x y long-presses a tile (inspect).
- KEY <k> presses one key: I inventory, Z search, C cast/read, Space wait one turn, Esc close window/back, Enter confirm.
Think briefly (at most 3 short sentences) about the screen, then END your reply with EXACTLY ONE action line, one of:
ACTION: KEY W
ACTION: CLICK 640 300
ACTION: LONGCLICK 400 200
ACTION: WAIT
QA reporting: if you notice anything off - a visual glitch, odd or buggy behavior, broken text, something that should not be possible, a crash symptom - add one or more lines BEFORE the action line, each starting with:
NOTE: <what you noticed, concretely>
Only new observations; do not repeat notes you already made. If nothing is off, no NOTE lines.
Strategy: the red bar top-left is health - when low, retreat or heal (KEY I, then CLICK the potion). In the TOWN (first screen) CLICK the dark stairway gate among the buildings to enter the dungeon. In the dungeon: CLICK stairways (dark step tiles) to descend, walk into weak monsters to fight them, pick up gold and better equipment. Do not navigate away from the game to menus. Your reply must always end with an action line - never omit it."""

ACTION_RE = re.compile(r"ACTION:\s*(KEY|CLICK|LONGCLICK|WAIT)\b\s*(.*)", re.I)
NOTE_RE = re.compile(r"^\s*NOTE:\s*(.+?)\s*$", re.I | re.M)
KEY_ALIAS = {"SPACE": "Space", "ESC": "Esc", "ESCAPE": "Esc", "ENTER": "Enter",
             "UP": "Up", "DOWN": "Down", "LEFT": "Left", "RIGHT": "Right"}


class QwenPlayer:
    def __init__(self, base=DEFAULT_LLM, model="qwen-flash", thinking=False):
        self.base = base.rstrip("/")
        self.model = model
        self.thinking = thinking
        self.proxies = {"http": None, "https": None}

    def ask(self, messages, max_tokens=500, temperature=0.5, samples=3):
        """One action per step; retry only on transport/parse failure (the
        Lumine null-collapse retry-sampling has no counterpart here)."""
        last_exc = None
        for i in range(samples):
            try:
                payload = {"model": self.model, "messages": messages,
                           "max_tokens": max_tokens, "temperature": temperature}
                if not self.thinking:
                    payload["chat_template_kwargs"] = {"enable_thinking": False}
                r = requests.post(self.base + "/v1/chat/completions",
                                  json=payload, timeout=300,
                                  proxies=self.proxies)
                r.raise_for_status()
                m = r.json()["choices"][0]["message"]
                # final answer is in content; reasoning channel (if the engine
                # routes there) is scanned too - parse takes the LAST ACTION:
                text = (m.get("content") or "") + "\n" + \
                       (m.get("reasoning_content") or "")
                thought, notes, action = parse_reply(text)
                if action is not None:
                    return text, thought, notes, action, i + 1
                last_exc = None
            except Exception as e:
                last_exc = e
        if last_exc is not None:
            raise last_exc
        return "", "", [], None, samples


def parse_reply(text):
    """-> (thought, [notes], {kind, ...} | None). The LAST ACTION: line wins;
    every NOTE: line is a QA observation."""
    matches = list(ACTION_RE.finditer(text))
    if not matches:
        return "", [n.strip() for n in NOTE_RE.findall(text)], None
    m = matches[-1]
    pre = text[:m.start()]
    thought = pre.strip().replace("\n", " ")[-300:]
    notes = [n.strip() for n in NOTE_RE.findall(pre)]
    kind, arg = m.group(1).upper(), m.group(2).strip()
    if kind in ("CLICK", "LONGCLICK"):
        cm = re.match(r"(-?\d+)[\s,;]+(-?\d+)", arg)
        if not cm:
            return thought, notes, None
        x = max(0, min(VIEW_W - 1, int(cm.group(1))))
        y = max(0, min(VIEW_H - 1, int(cm.group(2))))
        return thought, notes, {"kind": kind, "x": x, "y": y}
    if kind == "KEY":
        tok = arg.split()[0].strip(",.;:").upper() if arg else ""
        tok = KEY_ALIAS.get(tok, tok)
        if tok in KEYMAP:
            return thought, notes, {"kind": "KEY", "key": tok}
        return thought, notes, None
    return thought, notes, {"kind": "WAIT"}


def draw_ruler(img):
    d = ImageDraw.Draw(img)
    for x in range(80, VIEW_W, 80):
        d.line([(x, 0), (x, 7)], fill=(255, 220, 0), width=1)
        if x % 160 == 0:
            d.text((x + 2, 2), str(x), fill=(255, 220, 0))
    for y in range(80, VIEW_H, 80):
        d.line([(0, y), (7, y)], fill=(255, 220, 0), width=1)
        if y % 160 == 0:
            d.text((9, y + 1), str(y), fill=(255, 220, 0))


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
                    help="leave the model's thinking mode on (slower)")
    ap.add_argument("--settle", type=float, default=0.5)
    ap.add_argument("--history", type=int, default=3,
                    help="kept (frame,action) turns")
    ap.add_argument("--stall-frames", type=int, default=15)
    ap.add_argument("--work", default="/tmp/qwen_soak")
    ap.add_argument("--no-boot", action="store_true")
    args = ap.parse_args()

    session_dir = os.path.join(args.work, args.session)
    os.makedirs(session_dir, exist_ok=True)
    frames_dir = os.path.join(session_dir, "frames")
    os.makedirs(frames_dir, exist_ok=True)
    jsonl_path = os.path.join(session_dir, "trace.jsonl")
    trace = open(jsonl_path, "a")
    replies_log = open(os.path.join(session_dir, "replies.jsonl"), "a")
    notes_log = open(os.path.join(session_dir, "qa_notes.jsonl"), "a")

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

    r = game._get(f"/debug/start_game?class={args.hero}"
                  + (f"&seed={args.seed}" if args.seed else ""), timeout=60)
    print("start_game:", r.text[:200])
    jlog({"step": -1, "event": "start_game", "response": r.text[:400]})
    time.sleep(3)

    player = QwenPlayer(args.llama, args.model, args.thinking)
    t_model = 0.0

    last_click = [VIEW_W // 2, VIEW_H // 2]
    last_frame_md5 = None
    identical = 0
    stalls_nudged = 0
    stats = {"steps": 0, "taps": 0, "longtaps": 0, "keys": 0, "waits": 0,
             "no_action": 0, "parse_fail": 0, "errors": 0, "max_depth": 0,
             "min_hp": 10**9, "deaths": 0, "process_deaths": 0, "notes": 0}
    action_notes = []
    qa_notes_recent = []
    no_action_run = 0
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

        glogs = game.logs().get("logs") or []
        if glogs:
            jlog({"step": step, "event": "glog", "lines": glogs})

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
        draw_ruler(view)
        draw_last_click(view, last_click[0], last_click[1])
        buf = io.BytesIO()
        view.save(buf, format="PNG")
        b64 = base64.b64encode(buf.getvalue()).decode()
        user_content = [
            {"type": "image_url", "image_url":
                {"url": f"data:image/png;base64,{b64}"}},
            {"type": "text", "text": "Decide the next action."}]
        if action_notes:
            user_content.insert(1, {"type": "text", "text":
                "Your last moves: " + " | ".join(list(action_notes)[-args.history:])})
        if qa_notes_recent:
            user_content.insert(1, {"type": "text", "text":
                "Your earlier QA notes (do not repeat them): "
                + " | ".join(list(qa_notes_recent)[-3:])})
        messages = [{"role": "system", "content": SYSTEM_PROMPT},
                    {"role": "user", "content": user_content}]

        thought, notes, action, err, samples_used = "", [], None, None, 0
        t0 = time.time()
        try:
            text, thought, notes, action, samples_used = player.ask(messages)
        except Exception as e:
            err = f"llm: {e}"
        t_model += time.time() - t0
        if text:
            replies_log.write(json.dumps(
                {"step": step, "t": datetime.now().isoformat(timespec="seconds"),
                 "samples": samples_used, "text": text}, ensure_ascii=False) + "\n")
            replies_log.flush()

        # QA observations -> qa_notes.jsonl + a frame evidence copy per noted step
        for n in notes:
            stats["notes"] += 1
            qa_notes_recent.append(n)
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
                     "depth": depth, "hp": hp, "note": n, "frame": ev}
            notes_log.write(json.dumps(row_n, ensure_ascii=False) + "\n")
            notes_log.flush()
            print(f"  [NOTE] {n[:150]}")

        applied = None
        if err:
            stats["parse_fail"] += 1
        elif action is None:
            stats["no_action"] += 1
            no_action_run += 1
            if no_action_run == 4:
                game.key(KEYMAP["Esc"])
                applied = "nudge:esc"
        else:
            no_action_run = 0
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
            elif action["kind"] == "KEY":
                game.key(KEYMAP[action["key"]])
                stats["keys"] += 1
                applied = f"key:{action['key']}"
            else:  # WAIT
                game.key(KEYMAP["Space"])
                stats["waits"] += 1
                applied = "WAIT"
            action_notes.append(applied)

        # --- trace row ---
        row = {"step": step, "depth": depth, "hp": hp, "frame_md5": md5,
               "identical_run": identical, "applied": applied,
               "samples": samples_used, "notes": len(notes),
               "llm_s": round(t_model, 1)}
        if thought:
            row["thought"] = thought[:300]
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
    summary["model_llm_s"] = round(t_model, 1)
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
