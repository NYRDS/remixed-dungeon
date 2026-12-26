#!/usr/bin/env python3
"""Streamer-mode video renderer for qwen_soak sessions - the game, full frame,
with touch indicators.

Per-turn video (<session>/streamer.mp4, from the frames the model analysed):
one clip per turn, the tap/key of that turn marked on the picture, the
player's comment as a caption on the turns it spoke.

Real-time video (<session>/streamer_realtime.mp4, from the game's own capture
rt_clean.mp4 written by /debug/record): wall-clock playback, each tap shown
as a ripple at the moment it happened, each key as a badge, comments timed to
the moment the player said them.

Re-render any recorded session:
  python3 tools/qwen_soak/streamer_video.py /tmp/qwen_soak/<session> [--realtime]
Requires ffmpeg on PATH.
"""

import argparse
import bisect
import io
import json
import os
import subprocess

from PIL import Image, ImageDraw, ImageFont

FPS = 15
GAME_W, GAME_H = 800, 480
SCALE = 1                  # native game resolution, no upscale
W, H = GAME_W * SCALE, GAME_H * SCALE

TEXT = (245, 245, 248)
DIM = (200, 202, 210)
ACCENT = (255, 200, 60)   # caption bar / key badge
TOUCH = (255, 90, 70)     # tap indicator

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
        self.say = _font(20)
        self.badge = _font(13, True)
        self.tag = _font(10)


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
            if "applied" in row:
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


def marker_of(row):
    """What the player did this turn, in game pixels: {kind: tap|longTap|
    key|wait, x, y, key} or None. Coordinates in the trace are 1280x720 view
    px (1.6x of the 800x480 framebuffer)."""
    a = row.get("action")
    if a and a.get("kind") in ("CLICK", "LONGCLICK"):
        return {"kind": "tap" if a["kind"] == "CLICK" else "longTap",
                "x": a["x"] / 1.6, "y": a["y"] / 1.6}
    if a and a.get("kind") == "KEY":
        return {"kind": "key", "key": a["key"]}
    if a:
        return {"kind": "wait"}
    return None


def draw_touch(d, m, ty, age=None):
    """Touch indicator. age = seconds since the input for the animated
    ripple (real-time video); None = the static ring of the per-turn video."""
    if m["kind"] in ("key", "wait"):
        label = m["key"].upper() if m["kind"] == "key" else "WAIT"
        w = d.textlength(label, font=ty.badge) + 18
        x, y, h = (W - w) // 2, 12, 25  # top-center: clear of portrait and counters
        d.rounded_rectangle([x, y, x + w, y + h], radius=6, fill=(0, 0, 0, 150),
                            outline=ACCENT + (230,), width=2)
        d.text((x + 9, y + 4), label, font=ty.badge, fill=ACCENT)
        return
    cx, cy = m["x"] * SCALE, m["y"] * SCALE
    rings = [(17, 3)] if m["kind"] == "longTap" else [(13, 3)]
    if age is None:
        for r, wd in rings:
            d.ellipse([cx - r, cy - r, cx + r, cy + r], outline=TOUCH + (235,), width=wd)
        d.ellipse([cx - 4, cy - 4, cx + 4, cy + 4], fill=TOUCH + (235,))
        return
    # ripple: the ring grows and fades over ~0.7 s, the dot shows briefly
    t = age / 0.7
    if t >= 1:
        return
    alpha = int(235 * (1 - t))
    r = 7 + 35 * t
    d.ellipse([cx - r, cy - r, cx + r, cy + r], outline=TOUCH + (alpha,), width=3)
    if t < 0.3:
        d.ellipse([cx - 5, cy - 5, cx + 5, cy + 5], fill=TOUCH + (235,))


def compose(canvas, img, say, m, tag, ty, age=None):
    """Paint one video frame: game full-frame, touch indicator (m), caption
    while the player speaks (say), small step tag."""
    canvas.paste(img.convert("RGB").resize((W, H), Image.LANCZOS), (0, 0))
    d = ImageDraw.Draw(canvas, "RGBA")
    if m:
        draw_touch(d, m, ty, age)
    if say:
        band_h = 56
        d.rectangle([0, H - band_h, W, H], fill=(0, 0, 0, 170))
        d.rectangle([0, H - band_h, 4, H], fill=ACCENT)
        for i, ln in enumerate(wrap(d, say, ty.say, W - 40, max_lines=2)[:2]):
            d.text((18, H - band_h + 7 + i * 24), ln, font=ty.say, fill=TEXT)
    # step tag, bottom-left under the caption band (the game's own counters
    # and buttons live top-right)
    tw = d.textlength(tag, font=ty.tag)
    y = H - 18 - (56 if say else 0)
    d.rectangle([0, y, tw + 14, y + 18], fill=(0, 0, 0, 120))
    d.text((7, y + 3), tag, font=ty.tag, fill=DIM)
    return canvas


def step_tag(row):
    return f"step {row.get('step')}  depth {row.get('depth', '?')}  hp {row.get('hp', '?')}"


def start_encoder(out, fps):
    return subprocess.Popen(
        ["ffmpeg", "-y", "-loglevel", "error", "-f", "rawvideo",
         "-pix_fmt", "rgb24", "-s", f"{W}x{H}", "-r", str(fps), "-i", "-",
         "-c:v", "libx264", "-preset", "veryfast", "-crf", "20",
         "-pix_fmt", "yuv420p", "-movflags", "+faststart", out],
        stdin=subprocess.PIPE)


def finish_encoder(ff):
    ff.stdin.close()
    rc = ff.wait()
    if rc != 0:
        raise SystemExit(f"ffmpeg failed ({rc})")


def render_video(session_dir, out=None, clip_s=4.0, quiet_s=1.3, still_s=0.8,
                 linger=4, fps=FPS, max_steps=None):
    """Per-turn video -> <out> (default <session_dir>/streamer.mp4). A turn
    with a fresh comment is held clip_s seconds and the comment stays on
    screen for `linger` further turns; silent turns get quiet_s (still_s when
    the frame is identical to the previous turn's). -> output path."""
    ty = Type()
    title, steps, events = load_session(session_dir)
    if not steps:
        raise SystemExit(f"no step rows in {session_dir}/trace.jsonl")
    out = out or os.path.join(session_dir, "streamer.mp4")
    canvas = Image.new("RGBA", (W, H))
    seen_steps = 0
    prev_md5 = None
    shown, left = "", 0  # comment on screen, turns it may linger

    ff = start_encoder(out, fps)
    try:
        for row in steps:
            fp = frame_path(session_dir, row["step"])
            if not os.path.exists(fp):
                continue  # restart/reboot turns save no frame
            with open(fp, "rb") as f:
                img = Image.open(io.BytesIO(f.read()))
            if row.get("say"):
                shown, left = row["say"], linger
                dur = clip_s
            else:
                dur = still_s if row.get("frame_md5") == prev_md5 else quiet_s
                if left <= 0:
                    shown = ""
                left -= 1
            prev_md5 = row["frame_md5"]
            compose(canvas, img, shown, marker_of(row), step_tag(row), ty)
            data = canvas.convert("RGB").tobytes()
            for _ in range(max(1, int(dur * fps))):
                ff.stdin.write(data)
            seen_steps += 1
            if max_steps and seen_steps >= max_steps:
                break
    finally:
        finish_encoder(ff)
    print(f"video: {out}  ({seen_steps} turns)")
    return out


def render_realtime(session_dir, out=None, speed=1.0, fps=FPS, comment_s=25,
                    ripple_s=0.7):
    """Overlay video from the game's own real-time capture (rt.json points at
    the mp4 the GL thread streamed into ffmpeg via /debug/record):
    <session_dir>/streamer_realtime.mp4. Playback follows wall-clock time
    (divided by `speed`); each input shows as a ripple / key badge at the
    moment it happened, a comment appears when the player said it and stays
    until the next one or `comment_s` seconds. -> output path or None."""
    meta_path = os.path.join(session_dir, "rt.json")
    if not os.path.exists(meta_path):
        return None
    with open(meta_path) as f:
        meta = json.load(f)
    # a game reboot starts a new capture file: every segment carries the
    # wall-clock time of its own frame 0
    segs = [m for m in meta.get("segments") or [meta]
            if os.path.exists(os.path.join(session_dir, m["file"]))]
    if not segs:
        return None
    out = out or os.path.join(session_dir, "streamer_realtime.mp4")
    title, steps, events = load_session(session_dir)
    ty = Type()
    # input timeline: (time, marker); comments: (time, text)
    inputs = sorted((r["t_act"], m) for r in steps if "t_act" in r
                    for m in [marker_of(r)] if m)
    t_in = [t for t, _ in inputs]
    says = sorted((r["t_end"], r["say"]) for r in steps if r.get("say") and "t_end" in r)
    t_say = [t for t, _ in says]
    rows = [r for r in steps if "t0" in r]
    t_step = [r["t0"] for r in rows]
    canvas = Image.new("RGBA", (W, H))
    sample_fps = fps * speed
    frame_bytes = GAME_W * GAME_H * 3

    ff = start_encoder(out, fps)
    n_frames = 0
    for seg in segs:
        t_start = seg["t_start_ms"] / 1000.0
        dec = subprocess.Popen(
            ["ffmpeg", "-loglevel", "error", "-i", os.path.join(session_dir, seg["file"]),
             "-r", str(sample_fps), "-f", "rawvideo", "-pix_fmt", "rgb24",
             "-s", f"{GAME_W}x{GAME_H}", "-"],
            stdout=subprocess.PIPE)
        n_seg = 0
        while True:
            buf = dec.stdout.read(frame_bytes)
            if len(buf) < frame_bytes:
                break
            T = t_start + n_seg / sample_fps
            n_seg += 1
            img = Image.frombytes("RGB", (GAME_W, GAME_H), buf)
            i = bisect.bisect_right(t_step, T) - 1
            row = rows[i] if i >= 0 else {"step": 0}
            # the newest input, while its indicator lives
            m = age = None
            j = bisect.bisect_right(t_in, T) - 1
            if j >= 0:
                dt = (T - inputs[j][0]) * speed
                life = 0.9 if inputs[j][1]["kind"] in ("key", "wait") else ripple_s
                if 0 <= dt <= life:
                    m, age = inputs[j][1], dt
            k = bisect.bisect_right(t_say, T) - 1
            said = says[k][1] if k >= 0 and T - says[k][0] <= comment_s else ""
            compose(canvas, img, said, m, step_tag(row), ty, age)
            ff.stdin.write(canvas.convert("RGB").tobytes())
            n_frames += 1
        dec.stdout.close()
        dec.wait()
    captured = sum(m.get("frames", 0) for m in segs)
    print(f"realtime video: {out}  ({n_frames / fps:.0f}s at {speed}x from "
          f"{captured} captured frames, {len(segs)} segment(s))")
    return out


if __name__ == "__main__":
    ap = argparse.ArgumentParser()
    ap.add_argument("session_dir")
    ap.add_argument("-o", "--out")
    ap.add_argument("--realtime", action="store_true",
                    help="render the real-time capture instead")
    ap.add_argument("--speed", type=float, default=1.0,
                    help="realtime playback speed (2 = twice as fast)")
    ap.add_argument("--clip-seconds", type=float, default=4.0,
                    help="hold for a turn with a fresh comment")
    ap.add_argument("--quiet-seconds", type=float, default=1.3,
                    help="hold for a silent turn")
    ap.add_argument("--still-seconds", type=float, default=0.8,
                    help="hold for a turn whose frame did not change")
    ap.add_argument("--linger", type=int, default=4,
                    help="silent turns a comment stays on screen")
    ap.add_argument("--fps", type=int, default=FPS)
    a = ap.parse_args()
    if a.realtime:
        if not render_realtime(a.session_dir, a.out, a.speed, a.fps):
            raise SystemExit("no rt.json - session was not recorded")
    else:
        render_video(a.session_dir, a.out, a.clip_seconds, a.quiet_seconds,
                     a.still_seconds, a.linger, a.fps)
