#!/usr/bin/env python3
"""In-game screenshots per string key for the l10n site (design doc layer 3).

Drives a windowed desktop build through the debug endpoints: for every
sweepable window, in a language and orientation, it opens the window, reads
the layout back (/debug/ui_tree - UiAudit tags every text element with the
string key it renders and its window-local rect) and keeps a screenshot
cropped to the window. The result is an index key -> picture + rect, so the
unit page can show the real window with the key's own text outlined - what
a player sees, in the working locale.

Output under --out:
    shots/<lang>/<orient>/<wnd>.png   the cropped windows
    index.json                        {commit, langs, orients, shots}
The index is uploaded per language+orientation with --sync (each chunk is
one /api/shots_sync payload); the pictures are static files the site serves
from its shots dir (rsync them next to the code, see docs/l10n-site-design.md).

Usage (a desktop game with --webserver=PORT running, or --boot to launch it):
    python3 tools/l10n_site/capture_shots.py --port 11001 --boot --langs=en
    python3 tools/l10n_site/capture_shots.py --port 11001 --langs=ru --orients=portrait
    python3 tools/l10n_site/capture_shots.py --out /tmp/l10n_shots --sync \
        --site https://l10n.nyrds.net --token T      # upload an existing index

Ports follow Mike's rule: 11xxx for RPD debug servers.
"""

import argparse
import base64
import gzip
import io
import json
import os
import re
import signal
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
sys.path.insert(0, os.path.join(REPO, "tests", "http_api"))

ORIENTS = [("landscape", 800, 480), ("portrait", 480, 800)]
# the 18 picker-enabled languages plus the four shipped-but-unreachable ones
LANGS_DEFAULT = ["en", "ru", "fr", "pl", "es", "ko", "pt_BR", "it", "de",
                 "zh_CN", "zh_TW", "tr", "uk", "ms", "hu", "in", "el", "ja",
                 "ar", "he", "nl", "vi"]

OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))
WANT_SIZE = None   # the canvas the capture loop has settled on
BASE = "http://127.0.0.1:11001"
RUNDIRS = [os.path.join(REPO, "rundir"),
           os.path.join(REPO, "RemixedDungeonDesktop", "src", "desktop", "rundir")]


def get(path, timeout=60):
    try:
        with OPENER.open(BASE + path, timeout=timeout) as r:
            return r.read()
    except urllib.error.HTTPError as e:
        return e.read()
    except Exception as e:
        return json.dumps({"error": str(e)}).encode()


def api(path):
    return json.loads(get(path).decode())


def site_lang(game_lang):
    """pt_BR -> pt-rBR: the game's language code as the site spells it."""
    return re.sub(r"^([a-z]{2,3})_([A-Z]{2})$", r"\1-r\2", game_lang)


def game_lang(site_code):
    return re.sub(r"-r([A-Z]{2})$", r"_\1", site_code)


# ---------------------------------------------------------------- lifecycle
def find_pid(port):
    for pid in os.listdir("/proc"):
        if not pid.isdigit():
            continue
        try:
            with open(f"/proc/{pid}/cmdline", "rb") as f:
                cmd = f.read().decode(errors="replace").replace("\0", " ")
        except OSError:
            continue
        if f"--webserver={port}" in cmd and "DesktopLauncher" in cmd:
            return int(pid)
    return None


def boot(port):
    """Launch the desktop build with a debug webserver (ui_audit.py's
    recipe). Needs /tmp/rpd-desktop-cp.txt (gradle init script:
    sourceSets.main.runtimeClasspath)."""
    cp = "/tmp/rpd-desktop-cp.txt"
    if not os.path.exists(cp):
        sys.exit("missing classpath dump /tmp/rpd-desktop-cp.txt "
                 "(gradle init script: sourceSets.main.runtimeClasspath)")
    old = find_pid(port)
    if old:
        os.killpg(os.getpgid(old), signal.SIGTERM)
        time.sleep(2)
    rundir = next((d for d in RUNDIRS if os.path.isdir(d)), None)
    if not rundir:
        sys.exit("no rundir to launch from (tried %s)" % RUNDIRS)
    assets = os.path.join(REPO, "RemixedDungeon", "src", "main", "assets")
    cmd = ["java", "--add-opens", "java.base/java.util=ALL-UNNAMED",
           "-cp", f"{assets}:{open(cp).read().strip()}",
           "com.nyrds.pixeldungeon.desktop.DesktopLauncher",
           f"--webserver={port}", "--windowed", "--nosound"]
    log = open("/tmp/l10n_capture_game.log", "w")
    subprocess.Popen(cmd, cwd=rundir, stdout=log, stderr=subprocess.STDOUT,
                     start_new_session=True)
    if not wait_http(port, 60):
        sys.exit("game did not come up on port %d (log /tmp/l10n_capture_game.log)" % port)


def wait_http(port, timeout_s):
    t0 = time.time()
    while time.time() - t0 < timeout_s:
        try:
            with OPENER.open(f"http://127.0.0.1:{port}/ready", timeout=2) as r:
                if b"true" in r.read():
                    return True
        except Exception:
            time.sleep(2)
    return False


def wait_ready(deadline_s=90, want_size=None):
    """A playable hero AND, with want_size, a scene rebuilt for that canvas
    (ui_audit.py's rule: a frozen scene lays every window out on the OLD
    budget)."""
    t0 = time.time()
    while time.time() - t0 < deadline_s:
        api("/debug/resume_game")
        try:
            if "hero" not in api("/debug/get_game_state"):
                continue
            if want_size is None:
                return True
            tree = api("/debug/ui_tree")
            if (tree or {}).get("game") != "%dx%d" % want_size:
                continue
            ui = (tree.get("ui") or "0x0").split("x")
            if len(ui) != 2 or not all(v.isdigit() for v in ui):
                continue
            if (int(ui[0]) >= int(ui[1])) != (want_size[0] >= want_size[1]):
                continue  # the scene still carries the other orientation
            return True
        except Exception:
            pass
        time.sleep(1.5)
    return False


# ---------------------------------------------------------------- capture
def top_window(tree, resp):
    """The ui_tree entry of the window just opened: by its scripted id, else
    its class, else the topmost window (a lua window whose class the audit
    reports differently)."""
    audit = resp.get("audit") or {}
    wins = (tree or {}).get("windows") or []
    if not wins:
        return None
    if audit.get("id"):
        same = [w for w in wins if w.get("id") == audit["id"]]
        if same:
            return same[-1]
    cls = audit.get("class")
    same = [w for w in wins if cls and w.get("class") == cls]
    return same[-1] if same else wins[-1]


def capture_window(wnd, lang, orient, out_dir):
    """Open one window and return its index entry, or None (with the reason
    on stderr). Same retries as ui_audit.py: a boot race leaves the dungeon
    uninitialised for a moment, and a paused loop answers success with no
    window."""
    resp = api(f"/debug/open_window?wnd={wnd}")
    if "not initialized" in str(resp.get("error", "")):
        time.sleep(2)
        resp = api(f"/debug/open_window?wnd={wnd}")
    if not resp.get("success"):
        print(f"   {wnd}: {str(resp.get('error'))[:120]}", flush=True)
        return None
    if resp.get("window") is None:
        api("/debug/resume_game")
        time.sleep(1)
        resp = api(f"/debug/open_window?wnd={wnd}")
        if resp.get("window") is None:
            print(f"   {wnd}: no window (ui task crashed?)", flush=True)
            return None
    # A scripted window re-lays itself out after it opens (its rect, even
    # its size): a layout read before that no longer matches the picture,
    # and the boxes land beside the text. Wait for the window to hold
    # still, shoot, then read the layout the picture was taken with.
    def settled():
        last = None
        for _ in range(12):
            get("/debug/screenshot", timeout=20)  # flushes a full frame
            time.sleep(0.3)
            tree = api("/debug/ui_tree")
            view = top_window(tree, resp)
            if view is None:
                # the desktop loop pauses on focus loss and then answers
                # "success" with no window at all (ui_audit.py's wedge):
                # resume and reopen once
                if not healed[0]:
                    healed[0] = True
                    api("/debug/resume_game")
                    time.sleep(1.5)
                    if wait_ready(want_size=WANT_SIZE):
                        api(f"/debug/open_window?wnd={wnd}")
                        continue
                return None, None
            rect = (view.get("screenRect") or {}, view.get("width"), view.get("height"))
            if rect == last:
                return tree, view
            last = rect
        return tree, view

    healed = [False]
    tree, view = settled()
    if not view:
        print(f"   {wnd}: not in the layout map", flush=True)
        return None
    png = get("/debug/screenshot", timeout=20)
    if png[:4] != b"\x89PNG":
        return None
    tree2 = api("/debug/ui_tree")
    view2 = top_window(tree2, resp)
    if view2 and ((view2.get("screenRect"), view2.get("width")) !=
                  (view.get("screenRect"), view.get("width"))):
        # it moved under the shot: one more round
        png = get("/debug/screenshot", timeout=20)
        tree, view = tree2, view2
    shot = build_shot(png, tree, view, wnd, lang, orient, out_dir)
    return shot


def build_shot(png, tree, view, wnd, lang, orient, out_dir):
    from PIL import Image
    img = Image.open(io.BytesIO(png))
    gw, gh = (int(v) for v in (tree.get("game") or "0x0").split("x"))
    if not gw or not gh:
        return None
    k = img.width / gw          # framebuffer pixel -> screenshot pixel
    rect = view.get("screenRect") or {}
    # window-local units -> framebuffer pixels: the camera (screenRect) is
    # the chrome, the content origin sits originX/originY units inside it,
    # and one unit is zoom framebuffer pixels (Window.contentOffsetX)
    zoom = view.get("zoom")
    if zoom is None:
        zoom = (rect.get("w", 0) / (view.get("width") or 1)) or 1.0
    ox, oy = (rect.get("x", 0) + view.get("originX", 0) * zoom) * k, \
        (rect.get("y", 0) + view.get("originY", 0) * zoom) * k
    x0, y0 = rect.get("x", 0) * k, rect.get("y", 0) * k
    x1, y1 = x0 + rect.get("w", img.width) * k, y0 + rect.get("h", img.height) * k
    margin = 4
    box = (max(0, int(x0) - margin), max(0, int(y0) - margin),
           min(img.width, int(x1) + margin), min(img.height, int(y1) + margin))
    if box[2] - box[0] < 8 or box[3] - box[1] < 8:
        return None
    crop = img.convert("RGB").crop(box)
    name = f"{wnd}.png"
    os.makedirs(out_dir, exist_ok=True)
    # the UI is pixel art: a 256-colour palette keeps a shot ~10 KB
    crop.quantize(colors=256, method=Image.Quantize.MEDIANCUT if hasattr(Image, "Quantize") else 0) \
        .save(os.path.join(out_dir, name), optimize=True)
    keys = []
    for t in view.get("texts") or []:
        key = t.get("key")
        if not key or not t.get("text"):
            continue
        kx, ky = ox + t["x"] * zoom * k - box[0], oy + t["y"] * zoom * k - box[1]
        kw, kh = t["w"] * zoom * k, t["h"] * zoom * k
        if kx + kw <= 0 or ky + kh <= 0 or kx >= crop.width or ky >= crop.height:
            continue  # scrolled out of the picture
        entry = {"key": key, "text": t["text"],
                 "x": round(kx), "y": round(ky), "w": round(kw), "h": round(kh),
                 "scrolled": bool(t.get("scrolled"))}
        # the runtime evidence the classifier/budget checks care about:
        # unwrapped width vs the control's maxWidth, line count and squeeze
        for src, dst in (("maxWidth", "maxWidth"), ("nat", "natural_width"),
                         ("lines", "lines"), ("sc", "scale")):
            if t.get(src) is not None:
                entry[dst] = t[src]
        keys.append(entry)
    return {"wnd": wnd, "file": f"shots/{lang}/{orient}/{name}",
            "w": crop.width, "h": crop.height,
            "overflow": view.get("overflow") or "", "keys": keys}


def run(args):
    global BASE
    BASE = f"http://127.0.0.1:{args.port}"
    langs = args.langs.split(",") if args.langs else LANGS_DEFAULT
    orients = [o for o in ORIENTS if not args.orients or o[0] in args.orients.split(",")]
    if args.boot:
        boot(args.port)
        api("/debug/start_game?class=WARRIOR")
        if not wait_ready(120):
            sys.exit("game never reached playable state")
    if "hero" not in api("/debug/get_game_state"):
        sys.exit("start a game first (/debug/start_game) or pass --boot")

    import ui_audit  # the fixtures + the registry fetch of the layout audit
    ui_audit.BASE = BASE
    windows, note = ui_audit.fetch_registry()
    windows = windows or ui_audit.WINDOWS
    if args.windows:
        windows = args.windows.split(",")
    if api("/debug/lua_eval?code=" + urllib.parse.quote(ui_audit.PET_SETUP)).get("result") != "ok":
        print("WARN: pet fixture failed - pet windows may fail to open", flush=True)
    api("/debug/lua_eval?code=" + urllib.parse.quote(ui_audit.BACKPACK_SETUP))
    orig = api("/debug/set_lang").get("lang", "en")

    out = args.out
    os.makedirs(out, exist_ok=True)
    index_path = os.path.join(out, "index.json")
    index = {"shots": {}}
    if os.path.exists(index_path) and not args.fresh:
        with open(index_path, encoding="utf-8") as f:
            index = json.load(f)
    index.setdefault("shots", {})
    commit = subprocess.run(["git", "-C", REPO, "rev-parse", "HEAD"],
                            capture_output=True, text=True).stdout.strip()
    index["commit"] = commit

    global WANT_SIZE
    for orient, w, h in orients:
        WANT_SIZE = (w, h)
        api(f"/debug/window_size?w={w}&h={h}")
        for lang in langs:
            if not wait_ready(want_size=(w, h)):
                print(f"{orient}/{lang}: scene never settled after resize", flush=True)
                continue
            r = api(f"/debug/set_lang?lang={lang}")
            if not r.get("success") or r.get("lang") != lang:
                print(f"{orient}/{lang}: language switch failed: {json.dumps(r)[:120]}", flush=True)
                continue
            if not wait_ready(want_size=(w, h)):
                print(f"{orient}/{lang}: scene never settled after the switch", flush=True)
                continue
            code = site_lang(lang)
            got = 0
            for wnd in windows:
                try:
                    shot = capture_window(wnd, code, orient, os.path.join(out, "shots", code, orient))
                except Exception as e:
                    print(f"   {wnd}: {e}", flush=True)
                    continue
                if shot:
                    index["shots"][f"{code}/{orient}/{wnd}"] = shot
                    got += 1
            print(f"== {orient}/{lang}: {got}/{len(windows)} windows", flush=True)
            with open(index_path, "w", encoding="utf-8") as f:
                json.dump(index, f, ensure_ascii=False)

    # restore the player's language and window size
    api("/debug/window_size?w=800&h=480")
    api(f"/debug/set_lang?lang={orig}")
    wait_ready()
    if args.boot:
        pid = find_pid(args.port)
        if pid:
            os.killpg(os.getpgid(pid), signal.SIGTERM)
    print(f"index: {index_path} ({len(index['shots'])} shots)", flush=True)


# ---------------------------------------------------------------- upload
def sync(args):
    """POST the index to the site, one language+orientation per request
    (each /api/shots_sync payload stays well under a request-line)."""
    with open(os.path.join(args.out, "index.json"), encoding="utf-8") as f:
        index = json.load(f)
    groups = {}
    for name, shot in index["shots"].items():
        lang, orient, _ = name.split("/", 2)
        groups.setdefault((lang, orient), []).append(shot)
    token = args.token or ""
    for (lang, orient), shots in sorted(groups.items()):
        if args.langs and lang not in args.langs.split(","):
            continue
        payload = base64.b64encode(gzip.compress(json.dumps({
            "commit": index.get("commit", ""), "lang": lang, "orient": orient,
            "shots": shots}).encode("utf-8"))).decode()
        url = f"{args.site}/api/shots_sync?payload={urllib.parse.quote(payload, safe='')}"
        if token:
            url += f"&token={urllib.parse.quote(token)}"
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        try:
            with opener.open(url, timeout=120) as r:
                print(f"{lang}/{orient}: {r.read().decode()[:160]}")
        except urllib.error.HTTPError as e:
            print(f"{lang}/{orient}: HTTP {e.code} {e.read().decode()[:200]}")


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=11001)
    ap.add_argument("--boot", action="store_true", help="launch the desktop game")
    ap.add_argument("--out", default="/tmp/l10n_shots")
    ap.add_argument("--langs", default=None, help="game language codes, comma list (default: all 22)")
    ap.add_argument("--orients", default=None, help="landscape,portrait (default: both)")
    ap.add_argument("--windows", default=None, help="comma list of registry names")
    ap.add_argument("--fresh", action="store_true", help="ignore an existing index")
    ap.add_argument("--sync", action="store_true", help="upload the index instead of capturing")
    ap.add_argument("--site", default="https://l10n.nyrds.net")
    ap.add_argument("--token", default="", help="a maintainer token for --sync")
    args = ap.parse_args()
    sync(args) if args.sync else run(args)
    return 0


if __name__ == "__main__":
    sys.exit(main())
