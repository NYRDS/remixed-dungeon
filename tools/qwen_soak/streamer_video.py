#!/usr/bin/env python3
"""Streamer-mode video renderer for qwen_soak sessions.

Turns a recorded session (frames/step_NNNN.png + trace.jsonl, written by
qwen_soak.py --streamer) into an mp4 that looks like a streamer's capture:
the game frame, the player's spoken commentary as a subtitle band (only on
the turns the player had something to say), and a side panel with the HUD,
the game's own narration, QA notes and the action log.

Re-render any recorded session:
  python3 tools/qwen_soak/streamer_video.py /tmp/qwen_soak/<session> [-o out.mp4]
Requires ffmpeg on PATH.
"""

import argparse
import bisect
import hashlib
import io
import json
import os
import subprocess

from PIL import Image, ImageDraw, ImageFont

W, H, FPS = 1920, 808, 10
GAME_W, GAME_H = 800, 480
GAME_SCALE = 1.6            # game px -> 1280x768
GAME_SW, GAME_SH = int(GAME_W * GAME_SCALE), int(GAME_H * GAME_SCALE)
GAME_TOP = 20
PANEL_X = GAME_SW + 40      # side panel left edge

BG = (16, 17, 21)
PANEL = (27, 28, 34)
TEXT = (236, 236, 240)
DIM = (150, 152, 162)
ACCENT = (255, 200, 60)    # player commentary
EVENT = (130, 220, 140)    # game narration
NOTE = (255, 140, 90)      # QA notes
SYS = (110, 180, 255)      # harness events

FONT_CANDIDATES = (
    "/usr/share/fonts/truetype/dejavu/DejaVuSans.ttf",
    "/usr/share/fonts/truetype/liberation/LiberationSans-Regular.ttf",
)
BOLD_CANDIDATES = (
    "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
    "/usr/share/fonts/truetype/liberation/LiberationSans-Bold.ttf",
)


def _pick(candidates):
    for p in candidates:
        if os.path.exists(p):
            return p
    return None


def _font(size, bold=False):
    path = _pick(BOLD_CANDIDATES if bold else FONT_CANDIDATES)
    if not path:
        return ImageFont.load_default()
    return ImageFont.truetype(path, size)


class Type:
    def __init__(self):
        self.h2 = _font(22, True)
        self.small = _font(19)
        self.big = _font(52, True)
        self.say = _font(34)


def wrap(draw, text, font, max_w, max_lines=None):
    """Greedy word wrap to a pixel width. -> [lines]; the last line gets an
    ellipsis when max_lines cuts it."""
    words, lines, cur = text.split(), [], ""
    for w in words:
        trial = (cur + " " + w).strip()
        if cur and draw.textlength(trial, font=font) > max_w:
            lines.append(cur)
            cur = w
        else:
            cur = trial
    if cur:
        lines.append(cur)
    if max_lines and len(lines) > max_lines:
        lines = lines[:max_lines]
        last = lines[-1]
        while last and draw.textlength(last + " ...", font=font) > max_w:
            last = last[:-1]
        lines[-1] = last.rstrip() + " ..."
    return lines


def load_session(session_dir):
    """-> (title, [step rows], {step: [event lines]}). Step rows are the
    per-turn rows of trace.jsonl; event rows (glog, restarts) are folded into
    the step they happened at."""
    steps, events = [], {}
    title = os.path.basename(os.path.normpath(session_dir))
    sp = os.path.join(session_dir, "summary.json")
    if os.path.exists(sp):
        with open(sp) as f:
            s = json.load(f)
        title = f"{s.get('session', title)}  ({s.get('hero', '?')}, seed {s.get('seed')})"
    with open(os.path.join(session_dir, "trace.jsonl")) as f:
        for line in f:
            line = line.strip()
            if not line:
                continue
            try:
                row = json.loads(line)
            except ValueError:
                continue
            if "world_time" in row:
                steps.append(row)
                continue
            ev = row.get("event")
            if ev == "glog":
                events.setdefault(row.get("step"), []).extend(
                    g.replace("**", "").replace("\n", " ") for g in row.get("lines") or [])
            elif ev:
                events.setdefault(row.get("step"), []).append(
                    f"[{ev.replace('_', ' ')}" + (f" {row['n']}" if "n" in row else "") + "]")
    return title, steps, events


def frame_path(session_dir, step):
    return os.path.join(session_dir, "frames", f"step_{step:04d}.png")


def draw_block(d, x, y, w, label, color, lines, ty, max_lines=2):
    """Labeled text block in the side panel. -> y below it (unchanged when
    there are no lines)."""
    if not lines:
        return y
    d.text((x, y), label, font=ty.small, fill=color)
    y += 24
    for text in lines[-3:]:
        for ln in wrap(d, text, ty.small, w, max_lines=max_lines):
            d.text((x, y), ln, font=ty.small, fill=color)
            y += 23
    return y + 10


def compose(canvas, png_bytes, say, row, ev_lines, notes, log_tail, title, ty):
    """Paint one video frame onto the canvas (RGBA, W x H). `say` is the
    comment on screen (a fresh one or one lingering from an earlier turn)."""
    canvas.paste(BG, (0, 0, W, H))
    game = png_bytes if isinstance(png_bytes, Image.Image) else Image.open(io.BytesIO(png_bytes))
    game = game.convert("RGB")
    if game.size != (GAME_W, GAME_H):
        game = game.resize((GAME_W, GAME_H), Image.LANCZOS)
    game = game.resize((GAME_SW, GAME_SH), Image.LANCZOS)
    canvas.paste(game, (0, GAME_TOP))
    d = ImageDraw.Draw(canvas, "RGBA")

    # --- subtitle band over the lower game area, only while the player speaks ---
    if say:
        band_h = 170
        band_y = GAME_TOP + GAME_SH - band_h
        d.rectangle([0, band_y, GAME_SW, GAME_TOP + GAME_SH], fill=(0, 0, 0, 165))
        d.rectangle([0, band_y, 6, GAME_TOP + GAME_SH], fill=ACCENT)
        d.text((28, band_y + 16), "PLAYER", font=ty.h2, fill=ACCENT)
        y = band_y + 50
        for ln in wrap(d, say, ty.say, GAME_SW - 60, max_lines=2):
            d.text((28, y), ln, font=ty.say, fill=TEXT)
            y += 42

    # --- side panel ---
    d.rounded_rectangle([PANEL_X, 20, W - 20, H - 20], radius=14, fill=PANEL)
    px = PANEL_X + 28
    pw = W - 20 - px - 28
    y = 40
    for ln in wrap(d, title, ty.h2, pw, max_lines=2):
        d.text((px, y), ln, font=ty.h2, fill=TEXT)
        y += 30
    y += 16

    turn = row.get("world_time")
    turn = str(int(turn)) if isinstance(turn, float) else str(turn)
    tile = row.get("hero_tile") or {}
    stats = [("DEPTH", str(row.get("depth", "?"))), ("HP", str(row.get("hp"))),
             ("TURN", turn), ("GOLD", str(row.get("gold", "?")))]
    for i, (label, val) in enumerate(stats):  # 2x2 grid
        x = px + (i % 2) * (pw // 2)
        if i and i % 2 == 0:
            y += 86
        d.text((x, y), label, font=ty.small, fill=DIM)
        d.text((x, y + 24), val, font=ty.big, fill=TEXT)
    y += 86 + 60
    d.text((px, y), f"tile ({tile.get('x')},{tile.get('y')})", font=ty.small, fill=DIM)
    y += 36

    y = draw_block(d, px, y, pw, "ACTION", SYS,
                   [row.get("applied") or row.get("error") or "no action"], ty)
    y = draw_block(d, px, y, pw, "HARNESS", SYS,
                   [e for e in ev_lines if e.startswith("[")], ty)
    y = draw_block(d, px, y, pw, "GAME", EVENT,
                   [e for e in ev_lines if not e.startswith("[")], ty)
    y = draw_block(d, px, y, pw, "QA NOTE", NOTE, notes, ty)

    d.line([(px, y), (W - 48, y)], fill=(60, 62, 72), width=1)
    y += 14
    d.text((px, y), "LOG", font=ty.small, fill=DIM)
    y += 28
    for ln in log_tail[-6:]:
        d.text((px, y), ln, font=ty.small, fill=DIM)
        y += 23

    d.text((px, H - 48), f"step {row.get('step')}   {row.get('t', '')[11:19]}",
           font=ty.small, fill=DIM)
    return canvas


def render_realtime(session_dir, out=None, speed=1.0, fps=FPS, comment_s=25):
    """Overlay video from the game's own real-time capture (rt.json points at
    the mp4 the GL thread streamed into ffmpeg via /debug/record):
    <session_dir>/streamer_realtime.mp4. Playback follows wall-clock time
    (divided by `speed`); a comment appears the moment the player said it
    (the turn's reply time) and stays until the next one or `comment_s`
    seconds. -> output path or None (no capture)."""
    meta_path = os.path.join(session_dir, "rt.json")
    if not os.path.exists(meta_path):
        return None
    with open(meta_path) as f:
        meta = json.load(f)
    clean = os.path.join(session_dir, meta["file"])
    if not os.path.exists(clean):
        return None
    out = out or os.path.join(session_dir, "streamer_realtime.mp4")
    title, steps, events = load_session(session_dir)
    ty = Type()
    t_start = meta["t_start_ms"] / 1000.0
    rows = [r for r in steps if "t0" in r]
    t_step = [r["t0"] for r in rows]
    says = [(r["t_end"], r["say"]) for r in steps if r.get("say") and "t_end" in r]
    t_says = [t for t, _ in says]
    log_tail, last_row = [], None
    canvas = Image.new("RGBA", (W, H), BG)
    sample_fps = fps * speed
    frame_bytes = GAME_W * GAME_H * 3

    dec = subprocess.Popen(
        ["ffmpeg", "-loglevel", "error", "-i", clean, "-r", str(sample_fps),
         "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{GAME_W}x{GAME_H}", "-"],
        stdout=subprocess.PIPE)
    ff = subprocess.Popen(
        ["ffmpeg", "-y", "-loglevel", "error", "-f", "rawvideo",
         "-pix_fmt", "rgb24", "-s", f"{W}x{H}", "-r", str(fps), "-i", "-",
         "-c:v", "libx264", "-preset", "veryfast", "-crf", "20",
         "-pix_fmt", "yuv420p", "-movflags", "+faststart", out],
        stdin=subprocess.PIPE)
    n_frames = 0
    try:
        while True:
            buf = dec.stdout.read(frame_bytes)
            if len(buf) < frame_bytes:
                break
            T = t_start + n_frames / sample_fps
            img = Image.frombytes("RGB", (GAME_W, GAME_H), buf)
            i = bisect.bisect_right(t_step, T) - 1
            row = rows[i] if i >= 0 else {"step": 0}
            if row is not last_row:
                last_row = row
                act = (row.get("applied") or row.get("error") or "-")[:40]
                log_tail.append(f"{row.get('step', 0):>4}  {act}")
            j = bisect.bisect_right(t_says, T) - 1
            said = says[j][1] if j >= 0 and T - says[j][0] <= comment_s else ""
            compose(canvas, img, said, row, events.get(row.get("step"), []),
                    row.get("notes_list") or [], log_tail, title, ty)
            ff.stdin.write(canvas.convert("RGB").tobytes())
            n_frames += 1
    finally:
        dec.stdout.close()
        ff.stdin.close()
        dec.wait()
        rc = ff.wait()
    if rc != 0:
        raise SystemExit(f"ffmpeg failed ({rc})")
    print(f"realtime video: {out}  ({n_frames / fps:.0f}s at {speed}x from "
          f"{meta.get('frames', '?')} captured frames)")
    return out


def render_video(session_dir, out=None, clip_s=4.0, quiet_s=1.3, still_s=0.8,
                 linger=4, fps=FPS, max_steps=None):
    """Compose the session into <out> (default <session_dir>/streamer.mp4).
    A turn with a fresh comment is held clip_s seconds and the comment stays
    on screen for `linger` further turns; silent turns get quiet_s (still_s
    when the frame is identical to the previous turn's). -> output path."""
    ty = Type()
    title, steps, events = load_session(session_dir)
    if not steps:
        raise SystemExit(f"no step rows in {session_dir}/trace.jsonl")
    out = out or os.path.join(session_dir, "streamer.mp4")
    canvas = Image.new("RGBA", (W, H), BG)
    log_tail, seen_steps = [], 0
    prev_md5 = None
    shown, left = "", 0  # comment on screen, turns it may linger

    ff = subprocess.Popen(
        ["ffmpeg", "-y", "-loglevel", "error", "-f", "rawvideo",
         "-pix_fmt", "rgb24", "-s", f"{W}x{H}", "-r", str(fps), "-i", "-",
         "-c:v", "libx264", "-preset", "veryfast", "-crf", "20",
         "-pix_fmt", "yuv420p", "-movflags", "+faststart", out],
        stdin=subprocess.PIPE)
    try:
        for row in steps:
            fp = frame_path(session_dir, row["step"])
            if not os.path.exists(fp):
                continue  # restart/reboot turns save no frame
            with open(fp, "rb") as f:
                png = f.read()
            if row.get("say"):
                shown, left = row["say"], linger
                dur = clip_s
            else:
                dur = still_s if row.get("frame_md5") == prev_md5 else quiet_s
                if left <= 0:
                    shown = ""
                left -= 1
            prev_md5 = row["frame_md5"]
            compose(canvas, png, shown, row, events.get(row["step"], []),
                    row.get("notes_list") or [], log_tail, title, ty)
            data = canvas.convert("RGB").tobytes()
            for _ in range(max(1, int(dur * fps))):
                ff.stdin.write(data)
            act = (row.get("applied") or row.get("error") or "-")[:40]
            log_tail.append(f"{row['step']:>4}  {act}")
            seen_steps += 1
            if max_steps and seen_steps >= max_steps:
                break
    finally:
        ff.stdin.close()
        rc = ff.wait()
    if rc != 0:
        raise SystemExit(f"ffmpeg failed ({rc})")
    print(f"video: {out}  ({seen_steps} turns)")
    return out


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("session_dir")
    ap.add_argument("-o", "--out")
    ap.add_argument("--clip-seconds", type=float, default=4.0,
                    help="hold for a turn with a fresh comment")
    ap.add_argument("--quiet-seconds", type=float, default=1.3,
                    help="hold for a silent turn")
    ap.add_argument("--still-seconds", type=float, default=0.8,
                    help="hold for a turn whose frame did not change")
    ap.add_argument("--linger", type=int, default=4,
                    help="silent turns a comment stays on screen")
    ap.add_argument("--fps", type=int, default=FPS)
    ap.add_argument("--realtime", action="store_true",
                    help="render the real-time capture instead")
    ap.add_argument("--speed", type=float, default=1.0,
                    help="realtime playback speed (2 = twice as fast)")
    a = ap.parse_args()
    if a.realtime:
        if not render_realtime(a.session_dir, a.out, a.speed, a.fps):
            raise SystemExit("no rt/timeline.jsonl - session was not recorded")
    else:
        render_video(a.session_dir, a.out, a.clip_seconds, a.quiet_seconds,
                     a.still_seconds, a.linger, a.fps)
