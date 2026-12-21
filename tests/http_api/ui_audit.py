#!/usr/bin/env python3
"""Comprehensive Wnd* layout audit over every UI language x portrait/landscape.

For every window in the open_window registry (all java Wnd* and all scripted
lua windows), for each language, for each orientation: opens the window via
/debug/open_window and judges the generic UiAudit dump ("audit" field):
    - "violations"   widgets sticking out of the window frame, text out of
                     its host widget, sibling overlaps, texts that measure
                     empty (multiline without maxWidth renders nothing)
    - "fits"         the window itself vs the UI canvas (screen borders)
plus a full-screen screenshot for the vision languages and for every
geometry failure. Screenshots go through qwen-flash on vtrm5 (Mike's vision
tier) which reports visual defects the geometry cannot see (clipped glyphs,
tofu, truncation).

Output: REPORT_DIR/report.json + report.md, screenshots under
REPORT_DIR/shots/<orient>/<lang>/<wnd>.png.

Usage (game running on PORT):
    python3 tests/http_api/ui_audit.py --port 11001
    python3 tests/http_api/ui_audit.py --port 11001 --boot          # launch the game itself
    python3 tests/http_api/ui_audit.py --port 11001 --windows error_wnd,keys_wnd --langs=en,ru
    python3 tests/http_api/ui_audit.py --port 11001 --no-vision --no-shots   # geometry only

Requires the windowed desktop build (screenshots + window_size are
desktop-only endpoints). Ports follow Mike's rule: 11xxx for RPD debug
servers. The harness flips the game language/size through the same prefs the
player uses - snapshot ~/.local/share/remixed-dungeon/preferences.hjson if
you care about it (the audit restores its own changes at the end).
"""
import argparse
import base64
import json
import os
import signal
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from concurrent.futures import ThreadPoolExecutor

REPO = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

# the 18 picker-enabled languages (wndSettings.lua lang/langNames) plus the
# four shipped-but-unreachable locales (ar/he/nl/vi) - ar/he exercise RTL
LANGS_DEFAULT = ["en", "ru", "fr", "pl", "es", "ko", "pt_BR", "it", "de",
                 "zh_CN", "zh_TW", "tr", "uk", "ms", "hu", "in", "el", "ja",
                 "ar", "he", "nl", "vi"]
# vision spot-check languages: latin, cyrillic, CJK x2, RTL x2
VISION_LANGS = ["en", "ru", "zh_CN", "ja", "ar", "he"]

ORIENTS = [("landscape", 800, 480), ("portrait", 480, 800)]

# every /debug/open_window registry name. Windows deliberately NOT swept
# (unreachable by design, listed in the report): WndMovieTheatre
# (reward-video ads), WndPlayGames (GPGS platform), WndModsDisclaimer +
# WndLocalModInstall (system permission/file-picker flow), WndVkPlayLink
# (orphan + network), WndModInstall (orphan), WndRanking (network
# loadGlobal; wndrankingloading covers its loading window), WndOptionsLua +
# StartScene inner WndOptions subclasses (shape covered by optionstest).
WINDOWS = [
    # --- scripted lua windows (migration r1..r7 + s2..s6) ---
    "chooseway_lua", "chooseway_lua_lich", "tileskind_lua", "balance_lua",
    "stepontrap_lua", "chasmjump_lua", "resurrect_lua", "resurrect_lua_necro",
    "portal_lua", "portal_lua_return", "trade_buy_lua", "trade_sell_lua",
    "tabs_lua", "scroll_lua",
    "infoitem_lua", "infoitem_up_lua", "infoitem_heap_lua", "infocell_lua",
    "badge_lua", "classwnd_lua", "classwnd_mastery_lua",
    "charwnd_lua", "charwnd_mob_lua", "catalogus_lua",
    "petbag", "petoptions", "petselect", "wndpetitem_lua", "wndpetquantity_lua",
    "herobag", "wnditem_lua", "wndjournal_lua", "wndbuffinfo_lua",
    "wndherospells_lua", "wndspellinfo_lua", "wndlibrarycatalogue_lua",
    "wnditemalchemy_lua", "wndalchemy_lua", "wndrecipechecker_lua",
    "wndselectlanguage_lua", "wndingamemenu_lua", "wndsettingsingame_lua",
    "wndinuigsettings_lua", "wnduigsettings_lua", "wndgameplaysettings_lua",
    "wndgameplaycustomization_lua", "wnddifficultyoptions_lua",
    "wndshopoptions_lua", "wndsaveslotselect_lua", "wndrankingloading_lua",
    "settings",
    # --- remaining java windows (stays-java set) ---
    "optionstest", "msgtest", "msgplain", "infotest",
    "error_wnd", "story_wnd", "keys_wnd", "quest_wnd", "library_wnd",
    "hats_wnd", "hatinfo_wnd", "premiumsettings_wnd", "donate_wnd",
    "cryptodonate_wnd", "dontlikeads_wnd", "modselect_wnd", "modinfo_wnd",
    "installingmod_wnd",
]

SKIPPED = {
    "WndMovieTheatre": "reward-video ads machinery (Ads.isRewardVideoReady)",
    "WndPlayGames": "Google Play Games platform adapter",
    "WndModsDisclaimer": "first-run permissions flow (ModsButton state)",
    "WndLocalModInstall": "system file picker",
    "WndVkPlayLink": "orphan + VK Play entitlements network",
    "WndModInstall": "orphan (needs ModDesc + install callback)",
    "WndRanking": "Badges.loadGlobal network on show; loading window swept",
    "WndOptionsLua": "orphan (lua callback arg); WndOptions shape covered",
    "StartScene$WndReallyStartNewGame": "inner WndOptions subclass",
    "StartScene$LoadGameOptions": "inner WndOptions subclass",
}

# the pet windows need a living pet with items - set up once per session
PET_SETUP = ('local RPD = require "scripts/lib/commonClasses" '
             'local found = nil '
             'local mobs = RPD.Dungeon.level.mobs local mt = mobs:toArray() '
             'for i = 1, mobs:size() do local m = mt[i] '
             '  if m:isPet() and m:isAlive() and m:getEntityKind() == "Zombie" then found = m end end '
             'if found == nil then '
             '  found = RPD.MobFactory:mobByName("Zombie") '
             '  local L = RPD.Dungeon.level local cell = RPD.Dungeon.hero:getPos() '
             '  for dy=-1,1 do for dx=-1,1 do local c = RPD.Dungeon.hero:getPos() + dx + dy*L:getWidth() '
             '  if c > 0 and c < L:getLength() and L.passable[c] then cell = c end end end '
             '  found:setPos(cell) '
             '  RPD.Dungeon.level:spawnMob(found, 0) '
             '  found:makePet(RPD.Dungeon.hero) '
             '  local sword = RPD.ItemFactory:itemByName("Sword") '
             '  sword:collect(found:getBelongings().backpack) '
             '  local torches = RPD.ItemFactory:itemByName("Torch") torches:quantity(10) '
             '  torches:collect(found:getBelongings().backpack) '
             'end '
             '_G.petZombie = found return "ok"')

# stock the hero backpack once so bag grids have real content
BACKPACK_SETUP = ('local RPD = require "scripts/lib/commonClasses" '
                  'local hero = RPD.Dungeon.hero '
                  'local torches = RPD.ItemFactory:itemByName("Torch") torches:quantity(10) '
                  'torches:collect(hero:getBelongings().backpack) '
                  'local potions = RPD.ItemFactory:itemByName("PotionOfHealing") potions:quantity(3) '
                  'potions:collect(hero:getBelongings().backpack) '
                  'return "ok"')


class Server:
    """Desktop game server lifecycle (Mike's direct-launch recipe)."""

    def __init__(self, port):
        self.port = port
        self.proc = None

    def find_pid(self):
        for pid in os.listdir("/proc"):
            if not pid.isdigit():
                continue
            try:
                with open(f"/proc/{pid}/cmdline", "rb") as f:
                    cmd = f.read().decode(errors="replace").replace("\0", " ")
            except OSError:
                continue
            if f"--webserver={self.port}" in cmd and "DesktopLauncher" in cmd:
                return int(pid)
        return None

    def kill(self):
        pid = self.find_pid()
        if pid:
            try:
                os.killpg(os.getpgid(pid), signal.SIGTERM)
            except (ProcessLookupError, PermissionError):
                try:
                    os.kill(pid, signal.SIGTERM)
                except OSError:
                    pass
            time.sleep(3)
            return True
        return False

    def boot(self, width=800, height=480):
        """Launch via the throwaway size recipe (portrait needs a
        portrait-aspect window from the start for stable layout math)."""
        cp = "/tmp/rpd-desktop-cp.txt"
        if not os.path.exists(cp):
            sys.exit("missing classpath dump /tmp/rpd-desktop-cp.txt "
                     "(gradle init script: sourceSets.main.runtimeClasspath)")
        self.kill()
        time.sleep(2)
        rundir = os.path.join(REPO, "rundir")
        assets = os.path.join(REPO, "RemixedDungeon", "src", "main", "assets")
        cmd = ["java", "--add-opens", "java.base/java.util=ALL-UNNAMED",
               "-cp", f"{assets}:{open(cp).read().strip()}",
               "com.nyrds.pixeldungeon.desktop.DesktopLauncher",
               f"--webserver={self.port}", "--windowed", "--nosound"]
        log = open("/tmp/ui_audit_game.log", "w")
        self.proc = subprocess.Popen(cmd, cwd=rundir, stdout=log,
                                     stderr=subprocess.STDOUT,
                                     start_new_session=True)
        if not self.wait_http(60):
            sys.exit("game did not come up on port %d" % self.port)

    def wait_http(self, timeout_s):
        t0 = time.time()
        while time.time() - t0 < timeout_s:
            try:
                with self.opener().open(self.base() + "/ready", timeout=2) as r:
                    if b"true" in r.read():
                        return True
            except Exception:
                time.sleep(2)
        return False

    def base(self):
        return f"http://127.0.0.1:{self.port}"

    @staticmethod
    def opener():
        return urllib.request.build_opener(urllib.request.ProxyHandler({}))


OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))
BASE = "http://127.0.0.1:11001"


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


def lua(code, timeout=60):
    return api("/debug/lua_eval?code=" + urllib.parse.quote(code))


def qwen_vision(png_bytes, wnd, lang, orient, timeout_s=90):
    """Ask qwen-flash on vtrm5 to inspect the shot. Returns 'PASS' or notes."""
    url = os.environ.get("RPD_VISION_URL", "http://10.10.10.43:8080") + "/v1/chat/completions"
    b64 = base64.b64encode(png_bytes).decode()
    prompt = (
        "This is a screenshot of a roguelike game. A MODAL DIALOG WINDOW is "
        f"open over the game world (window id: {wnd}, language: {lang}, "
        f"orientation: {orient}). "
        "Inspect ONLY the dialog window (its title bar, text lines, buttons, "
        "item grids, icons). Completely IGNORE everything outside it: the "
        "game world, the health/mana bars, the toolbar and quickslot bar, "
        "buff icons, the bottom-left log line, the minimap - these sit at "
        "screen edges BY DESIGN. "
        "Report only defects visible inside the dialog window: "
        "1) text overflowing or clipped by the window frame, "
        "2) text or buttons overlapping each other, "
        "3) truncated labels or numbers, "
        "4) missing glyphs (empty boxes / tofu) or garbled characters. "
        "Answer exactly 'PASS' if there are no defects, otherwise answer with "
        "a short numbered list of the defects you see.")
    body = {
        "model": "qwen-flash",
        "max_tokens": 400,
        "chat_template_kwargs": {"enable_thinking": False},
        "messages": [
            {"role": "user", "content": [
                {"type": "image_url",
                 "image_url": {"url": "data:image/png;base64," + b64}},
                {"type": "text", "text": prompt},
            ]},
        ],
    }
    req = urllib.request.Request(
        url, data=json.dumps(body).encode(),
        headers={"Content-Type": "application/json"})
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    try:
        with opener.open(req, timeout=timeout_s) as r:
            data = json.loads(r.read().decode())
        return data["choices"][0]["message"]["content"].strip()
    except Exception as e:
        return f"VISION-ERROR: {str(e)[:120]}"


# open_window answers before the first layout pass and /debug/screenshot can
# hand back a half-rendered frame (dim layer + empty window body): this much
# idle time lets the layout, the scroll zones and the frame settle (bd k4ps)
SETTLE_S = 0.45


SETTLED_GAME = {}


def settled_view(resp):
    """The opened window's geometry read back AFTER the layout settled.

    The open_window audit is computed at construction time: a flexible scroll
    zone or a tab strip resizes the window afterwards, so a 120x20 "fits"
    verdict could hide a window drawn past the screen edges. Returns the
    ui_tree entry of the opened window (topmost match on its class), or None.
    """
    try:
        tree = api("/debug/ui_tree")
    except Exception:
        return None
    wins = (tree or {}).get("windows") or []
    if not wins:
        return None
    SETTLED_GAME.clear()
    SETTLED_GAME.update(zip(("w", "h"), (tree.get("game") or "0x0").split("x")))
    cls = (resp.get("audit") or {}).get("class")
    top = None
    for w in wins:
        if not cls or w.get("class") == cls:
            top = w  # the last match is the topmost one
    return top or wins[-1]


def merge_settled(resp, view):
    """Fold the settled geometry into the open_window response for classify().
    Returns a note when the drawn size differs from the reported one."""
    if not view:
        return ""
    a = resp.setdefault("audit", {})
    if view.get("violations"):
        a["violations"] = (a.get("violations") or "") + ("; " if a.get("violations") else "") + view["violations"]
    if view.get("fits") is not None:
        resp["fits"] = view["fits"]
    a["width"], a["height"] = view.get("width"), view.get("height")
    drawn = "%sx%s" % (view.get("width"), view.get("height"))
    rec = {"settled_size": drawn, "screen_rect": view.get("screenRect"), "overflow": view.get("overflow", "")}
    resp["_settled"] = rec
    if str(resp.get("size")) not in (drawn, "None"):
        return "resized after open: %s -> %s" % (resp.get("size"), drawn)
    return ""


def classify(resp):
    """Geometry verdict from the open_window response. Returns (status, notes)."""
    if not resp.get("success"):
        return "open_failed", resp.get("error", "?")
    if resp.get("window") is None or not resp.get("size") or "null" in str(resp.get("size")):
        # the open ui task died mid-way (constructor exception) - the endpoint
        # still answers 200 with window:null
        return "open_failed", "endpoint returned no window (ui task crashed, check game log)"
    notes = []
    a = resp.get("audit") or {}
    viol = (a.get("violations") or "").strip()
    if viol:
        notes.append("violations: " + viol)
    if resp.get("fits") is False:
        notes.append("does not fit the screen (%s vs %s)" % (a.get("width"), a.get("height")))
    if a.get("width") is not None and a.get("height") is not None:
        if a["width"] <= 1 or a["height"] <= 1:
            notes.append("degenerate window size %sx%s" % (a["width"], a["height"]))
    # the tab strip hangs below the box, the chrome around it: a window whose
    # chrome rect leaves the canvas is drawn cut even when "fits" says yes
    # screenRect and the game size share the framebuffer pixel units (the
    # "ui" field is ui-camera units, a different scale)
    rect = (resp.get("_settled") or {}).get("screen_rect")
    if rect and SETTLED_GAME.get("w", "").isdigit():
        gw, gh = int(SETTLED_GAME["w"]), int(SETTLED_GAME["h"])
        if rect["x"] < 0 or rect["y"] < 0 or rect["x"] + rect["w"] > gw or rect["y"] + rect["h"] > gh:
            notes.append("chrome outside the canvas: rect %s vs game %dx%d" % (rect, gw, gh))
    resized = (resp.get("_settled") or {}).get("resized_note")
    if resized:
        notes.append(resized)
    return ("fail" if notes else "pass"), "; ".join(notes)


def fetch_registry():
    """The server's open_window registry (/debug/window_list). Returns
    (names, drift_note): the endpoint is the single source of truth, the
    hardcoded WINDOWS list only covers builds too old to have it - a drift
    between the two means a case was added to the switch without the
    registry (or vice versa)."""
    try:
        r = api("/debug/window_list")
        if r.get("success"):
            server_list = list(r.get("windows", []))
            note = ""
            local = set(WINDOWS)
            remote = set(server_list)
            if local != remote:
                only_local = sorted(local - remote)
                only_remote = sorted(remote - local)
                parts = []
                if only_local:
                    parts.append("local-only (stale harness list): " + ",".join(only_local))
                if only_remote:
                    parts.append("server-only (missing from harness): " + ",".join(only_remote))
                note = "; ".join(parts)
            return server_list, note
    except Exception:
        pass
    return None, "no /debug/window_list on this build - using the hardcoded list"


def wedge_heal():
    """The desktop loop pauses on window focus loss (a resize can steal it)
    and a paused old build never drains uiTasks: open_window answers
    success with no window. Resume the game and give the scene a frame."""
    api("/debug/resume_game")
    time.sleep(SETTLE_S)


def wait_ready(deadline_s=90, want_size=None):
    """Playable hero AND, when want_size is given, a scene actually rebuilt
    for that canvas. Resume first: since GameLoop drains ui tasks while
    paused, the endpoints answer even on a frozen scene - and a scene that
    never rebuilds after a window_size flip lays every window out on the
    OLD budget (stale landscape cameras in a portrait pass, bd hpa1).
    The game field flips synchronously with the resize, so the ui canvas
    orientation (rebuilt with the scene) is the real proof."""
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
            uiw, uih = int(ui[0]), int(ui[1])
            gw, gh = want_size
            if (uiw >= uih) != (gw >= gh):
                continue  # the scene still carries the other orientation
            return True
        except Exception:
            pass
        time.sleep(1.5)
    return False


def main():
    global BASE
    ap = argparse.ArgumentParser()
    ap.add_argument("--port", type=int, default=11001)
    ap.add_argument("--boot", action="store_true", help="launch the game server")
    ap.add_argument("--out", default="/tmp/ui_audit/run")
    ap.add_argument("--langs", default=None, help="comma list, default: all 22")
    ap.add_argument("--windows", default=None, help="comma list of registry names")
    ap.add_argument("--no-shots", action="store_true")
    ap.add_argument("--no-vision", action="store_true")
    ap.add_argument("--vision-workers", type=int, default=6)
    args = ap.parse_args()
    BASE = f"http://127.0.0.1:{args.port}"

    langs = args.langs.split(",") if args.langs else LANGS_DEFAULT
    windows = args.windows.split(",") if args.windows else WINDOWS
    do_shots = not args.no_shots
    do_vision = do_shots and not args.no_vision

    shots_dir = os.path.join(args.out, "shots")
    os.makedirs(shots_dir, exist_ok=True)

    server = Server(args.port)
    if args.boot:
        server.boot()
        api("/debug/start_game?class=WARRIOR")
        if not wait_ready(120):
            sys.exit("game never reached playable state")

    if "hero" not in api("/debug/get_game_state"):
        sys.exit("start a game first (/debug/start_game) or pass --boot")

    server_windows, registry_note = fetch_registry()
    if server_windows and not args.windows:
        windows = server_windows
        print(f"registry from the server: {len(windows)} windows", flush=True)
        if registry_note:
            print(f"REGISTRY DRIFT: {registry_note}", flush=True)

    # session fixtures: pet with items + stocked backpack (persist across
    # scene resets - only need one pass)
    if api("/debug/lua_eval?code=" + urllib.parse.quote(PET_SETUP)).get("result") != "ok":
        print("WARN: pet fixture failed - pet windows will fail open")
    api("/debug/lua_eval?code=" + urllib.parse.quote(BACKPACK_SETUP))

    orig = api("/debug/set_lang").get("lang", "en")

    vision_jobs = []   # (orient, lang, wnd, png_path)
    results = {}       # results[orient][lang][wnd] = {...}
    for orient, w, h in ORIENTS:
        api(f"/debug/window_size?w={w}&h={h}")
        if not wait_ready(want_size=(w, h)):
            print(f"{orient}: scene never settled after resize", flush=True)
            return 2
        for lang in langs:
            r = api(f"/debug/set_lang?lang={lang}")
            if not r.get("success") or r.get("lang") != lang:
                results.setdefault(orient, {}).setdefault(lang, {"__lang__": {
                    "status": "fail", "notes": f"switch failed: {json.dumps(r)[:120]}"}})
                continue
            if not wait_ready(want_size=(w, h)):
                results.setdefault(orient, {}).setdefault(lang, {"__lang__": {
                    "status": "fail", "notes": "scene never settled after switch"}})
                continue
            print(f"== {orient}/{lang}", flush=True)
            healed = False
            for wnd in windows:
                resp = api(f"/debug/open_window?wnd={wnd}")
                if "not initialized" in str(resp.get("error", "")):
                    # boot race: get_game_state says hero but Dungeon.level
                    # lands a frame later - wait and retry once
                    time.sleep(2)
                    resp = api(f"/debug/open_window?wnd={wnd}")
                if resp.get("success") and resp.get("window") is None and not healed:
                    # no-window = the paused-loop signature (focus loss wedges
                    # ui tasks on builds without the drain fix): resume and
                    # retry once before calling it a failure
                    healed = True
                    wedge_heal()
                    resp = api(f"/debug/open_window?wnd={wnd}")
                if do_shots:
                    # throwaway capture flushes a full frame, the second one is kept
                    get("/debug/screenshot", timeout=20)
                time.sleep(SETTLE_S)
                view = settled_view(resp)
                resized_note = merge_settled(resp, view)
                if view is not None:
                    resp["_settled"]["resized_note"] = resized_note
                status, notes = classify(resp)
                rec = {"status": status, "notes": notes,
                       "size": resp.get("size"),
                       "settled": resp.get("_settled"),
                       "window_class": (resp.get("audit") or {}).get("class"),
                       "texts": len((resp.get("audit") or {}).get("texts", []))}
                if status == "fail":
                    # keep the full element-rect map of a failing window in the
                    # report: the geometry evidence replaces the eyeball/vision
                    # pass for triage (which widget, where, how big)
                    try:
                        tree = api("/debug/ui_tree")
                        cls = rec["window_class"]
                        for win in (tree or {}).get("windows", []):
                            if win.get("class") == cls or cls is None:
                                rec["elementRects"] = win.get("elementRects", [])
                                rec["textDetails"] = win.get("texts", [])
                                break
                    except Exception:
                        pass
                shot_path = os.path.join(shots_dir, orient, lang, wnd + ".png")
                if do_shots and (status == "fail" or lang in VISION_LANGS):
                    png = get("/debug/screenshot", timeout=20)
                    if png[:4] == b"\x89PNG":
                        os.makedirs(os.path.dirname(shot_path), exist_ok=True)
                        with open(shot_path, "wb") as f:
                            f.write(png)
                        rec["shot"] = os.path.relpath(shot_path, args.out)
                        if do_vision and (status == "fail" or lang in VISION_LANGS):
                            vision_jobs.append((orient, lang, wnd, shot_path))
                    else:
                        rec["shot_error"] = png.decode(errors="replace")[:120]
                results.setdefault(orient, {}).setdefault(lang, {})[wnd] = rec
                if status == "fail":
                    print(f"   {wnd}: {notes[:180]}", flush=True)

    # vision pass (threaded - llama.cpp queues concurrent requests)
    if do_vision and vision_jobs:
        print(f"\nvision pass: {len(vision_jobs)} shots via qwen-flash on vtrm5", flush=True)

        def run_vision(job):
            orient, lang, wnd, path = job
            with open(path, "rb") as f:
                png = f.read()
            verdict = qwen_vision(png, wnd, lang, orient)
            results[orient][lang][wnd]["vision"] = verdict
            bad = verdict != "PASS" and not verdict.startswith("PASS")
            print(f"   vision {orient}/{lang}/{wnd}: {'FINDINGS' if bad else 'ok'}", flush=True)
            return bad

        with ThreadPoolExecutor(max_workers=args.vision_workers) as pool:
            list(pool.map(run_vision, vision_jobs))

    # restore the player's language and window size
    api("/debug/window_size?w=800&h=480")
    api(f"/debug/set_lang?lang={orig}")
    wait_ready()

    # ---------- report ----------
    by_window = {}
    by_lang = {}
    vision_findings = []
    combos_failed = 0
    combos_run = 0
    for orient, langmap in results.items():
        for lang, wndmap in langmap.items():
            for wnd, rec in wndmap.items():
                if wnd == "__lang__":
                    continue
                combos_run += 1
                if rec["status"] != "pass":
                    combos_failed += 1
                    by_window.setdefault(wnd, []).append(f"{lang}/{orient}: {rec['notes']}")
                    by_lang.setdefault(lang, []).append(f"{wnd}/{orient}: {rec['notes']}")
                v = rec.get("vision", "")
                if v and v != "PASS" and not v.startswith("PASS") and not v.startswith("VISION-ERROR"):
                    vision_findings.append(f"{wnd} {lang}/{orient}: {v}")
                    by_window.setdefault(wnd, []).append(f"{lang}/{orient}: VISION: {v[:200]}")
                    by_lang.setdefault(lang, []).append(f"{wnd}/{orient}: VISION: {v[:200]}")

    meta = {"date": time.strftime("%Y-%m-%d %H:%M"), "langs": langs,
            "orients": [o[0] for o in ORIENTS], "windows": windows,
            "combos_run": combos_run, "combos_failed": combos_failed,
            "registry_note": registry_note,
            "vision_shots": len(vision_jobs), "skipped": SKIPPED}
    report = {"meta": meta, "results": results,
              "by_window": by_window, "by_lang": by_lang,
              "vision_findings": vision_findings}
    with open(os.path.join(args.out, "report.json"), "w") as f:
        json.dump(report, f, indent=1, ensure_ascii=False)

    md = [f"# UI audit report — {meta['date']}", "",
          f"- combos: {combos_run} ({combos_failed} failing), "
          f"langs: {len(langs)}, orientations: {len(ORIENTS)}, windows: {len(windows)}, "
          f"vision shots: {len(vision_jobs)}",
          "", "## Windows with findings", ""]
    if by_window:
        for wnd in sorted(by_window):
            md.append(f"### {wnd}")
            for line in by_window[wnd]:
                md.append(f"- {line}")
            md.append("")
    else:
        md.append("(none — all clean)")
        md.append("")
    md += ["## Per-language rollup", ""]
    if by_lang:
        for lang in sorted(by_lang):
            md.append(f"- **{lang}**: {len(by_lang[lang])} finding(s)")
    else:
        md.append("(none — all clean)")
    md += ["", "## Not swept (unreachable by design)", ""]
    for k, why in SKIPPED.items():
        md.append(f"- {k}: {why}")
    md += ["", "## Vision findings (qwen-flash)", ""]
    if vision_findings:
        for line in vision_findings:
            md.append(f"- {line}")
    else:
        md.append("(none)")
    with open(os.path.join(args.out, "report.md"), "w") as f:
        f.write("\n".join(md) + "\n")

    print(f"\n=== report: {args.out}/report.md ===")
    print(f"combos {combos_run}, failing {combos_failed}, "
          f"windows-with-findings {len(by_window)}, vision findings {len(vision_findings)}")
    return 1 if (combos_failed or vision_findings) else 0


if __name__ == "__main__":
    sys.exit(main())
