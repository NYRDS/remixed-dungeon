#!/usr/bin/env python3
"""Collect measured text metrics from a running game (the text-metrics
special mode, bd 2026-12-26) and import them into the l10n site.

What it gets, per UI language:

  strings/<lang>.json    every string key measured through the platform
                         SystemText (/debug/text_metrics): unwrapped width at
                         the title and the regular size, line counts inside a
                         std window in portrait and in landscape, per-codepoint
                         widths. Orientation-independent, so one file per
                         language whatever orientation the game ran in.
  controls/<orient>/<lang>.json
                         every /debug/open_window sweepable window with the
                         live text records of its controls (/debug/ui_tree
                         audit texts: key, maxWidth the control granted,
                         natural width, lines, label scale) - the measured
                         width budget of a real control per usage site.

Usage:
    # desktop: boots the game itself, both orientations
    python3 tools/l10n_site/collect_text_metrics.py --boot
    # a game that already runs (device over `adb forward`, desktop...)
    python3 tools/l10n_site/collect_text_metrics.py --port 11011 --orients current
    # import what was collected
    python3 tools/l10n_site/collect_text_metrics.py --import --db /path/to/l10n.db

Desktop orientation is switched with /debug/window_size (landscape() = width >
height). On a device the game runs in whatever orientation it is in; pass
--orients current and rotate the device between runs.
"""
import argparse
import json
import os
import sys
import time
import urllib.parse

HERE = os.path.dirname(os.path.abspath(__file__))
REPO = os.path.dirname(os.path.dirname(HERE))
OUT_DEFAULT = os.path.join(HERE, "text_metrics_data")   # + /<platform>

sys.path.insert(0, os.path.join(REPO, "tests", "http_api"))


def load_audit_module():
    import ui_audit  # noqa: E402  (the shared server/api/wait helpers)
    return ui_audit


# ---------------------------------------------------------------- collect

def poll_text_metrics(U, base, chars):
    U.BASE = base
    r = U.api("/debug/text_metrics?start=1" + ("&chars=1" if chars else ""))
    if not r.get("running") and not r.get("finished"):
        raise SystemExit("text_metrics did not start: %s" % json.dumps(r)[:300])
    t0 = time.time()
    while not r.get("finished"):
        if time.time() - t0 > 900:
            raise SystemExit("text_metrics timed out at %s/%s" % (r.get("done"), r.get("total")))
        time.sleep(0.05)
        r = U.api("/debug/text_metrics")
    if r.get("error") or not r.get("result"):
        raise SystemExit("text_metrics failed: %s" % r.get("error"))
    return r["result"]


def control_of(rects, t):
    """The nearest host control of a text record: the narrowest element rect
    that contains the text rect (ui_tree carries no parent links, geometry is
    the only link)."""
    x, y, w, h = t["x"], t["y"], t["w"], t["h"]
    best, best_area = None, None
    for c in rects:
        if c.get("hidden") or c["w"] * c["h"] <= w * h:
            continue
        if c["x"] <= x and c["y"] <= y and c["x"] + c["w"] >= x + w and c["y"] + c["h"] >= y + h:
            area = c["w"] * c["h"]
            if best is None or area < best_area:
                best, best_area = c, area
    return best


def sweep_controls(U, base, windows, settle_s):
    """One row per keyed text of every window: the control that hosts it and
    the wrap limit (maxWidth) that control granted."""
    U.BASE = base
    rows = []
    for wnd in windows:
        resp = U.api(f"/debug/open_window?wnd={wnd}")
        if not resp.get("success"):
            continue
        time.sleep(settle_s)
        tree = U.api("/debug/ui_tree")
        cls = (resp.get("audit") or {}).get("class")
        audit = None
        for win in (tree or {}).get("windows", []):
            if win.get("class") == cls and cls is not None:
                audit = win
                break
        if audit is None:
            continue
        rects = audit.get("elementRects", [])
        for t in audit.get("texts", []):
            # the open_window response carries plain text snippets when the
            # ui_tree match missed - only full ui_tree records carry a key
            if not isinstance(t, dict) or not t.get("key"):
                continue
            host = control_of(rects, t)
            row = {"wnd": wnd, "cls": audit.get("class") or cls, "key": t["key"],
                   "control": host.get("c") if host else None,
                   "max_width": t.get("maxWidth"), "natural_width": t.get("nat"),
                   "lines": t.get("lines"), "scale": t.get("sc"),
                   "w": t.get("w"), "h": t.get("h")}
            if row not in rows:
                rows.append(row)
    return rows


def collect(args, U):
    out = args.out
    if out == OUT_DEFAULT:
        out = os.path.join(out, args.platform)
    os.makedirs(os.path.join(out, "strings"), exist_ok=True)
    base = f"http://127.0.0.1:{args.port}"
    U.BASE = base
    langs = args.langs.split(",")
    orients = args.orients.split(",")

    if args.device_serial:
        os.system(f"adb -s {args.device_serial} forward tcp:{args.port} tcp:{args.device_port}")

    server = None
    if args.boot:
        server = U.Server(args.port)
        server.boot()
        U.api("/debug/start_game?class=WARRIOR")
        if not U.wait_ready(120):
            raise SystemExit("game never reached playable state")

    if "hero" not in U.api("/debug/get_game_state"):
        U.api("/debug/start_game?class=WARRIOR")
        if not U.wait_ready(180):
            raise SystemExit("game never reached playable state")

    windows, note = U.fetch_registry()
    if not windows:
        windows = U.WINDOWS
    if note:
        print(f"REGISTRY DRIFT: {note}", flush=True)
    print(f"{len(windows)} windows in the registry", flush=True)

    U.api("/debug/lua_eval?code=" + urllib.parse.quote(U.PET_SETUP))
    U.api("/debug/lua_eval?code=" + urllib.parse.quote(U.BACKPACK_SETUP))

    orig = U.api("/debug/set_lang").get("lang", "en")

    for orient in orients:
        if orient in ("landscape", "portrait"):
            w, h = (800, 480) if orient == "landscape" else (480, 800)
            U.api(f"/debug/window_size?w={w}&h={h}")
            if not U.wait_ready(want_size=(w, h)):
                raise SystemExit(f"{orient}: scene never settled after resize")
        for lang in langs:
            r = U.api(f"/debug/set_lang?lang={lang}")
            if not r.get("success") or r.get("lang") != lang:
                print(f"== {orient}/{lang}: switch failed {json.dumps(r)[:120]}", flush=True)
                continue
            if not U.wait_ready():
                print(f"== {orient}/{lang}: scene never settled after switch", flush=True)
                continue
            t0 = time.time()
            res = poll_text_metrics(U, base, chars=True)
            path = os.path.join(out, "strings", f"{lang}.json")
            if not os.path.exists(path) or args.overwrite:
                with open(path, "w") as f:
                    json.dump(res, f, ensure_ascii=False)
            n_ctl = 0
            if not args.no_controls and (not args.control_langs or lang in args.control_langs.split(",")):
                rows = sweep_controls(U, base, windows, args.settle)
                cdir = os.path.join(out, "controls", orient if orient != "current" else
                                    ("landscape" if res.get("landscape") else "portrait"))
                os.makedirs(cdir, exist_ok=True)
                with open(os.path.join(cdir, f"{lang}.json"), "w") as f:
                    json.dump({"orient": orient, "lang": lang, "platform": args.platform,
                               "ui": res.get("ui"), "game": res.get("game"),
                               "rows": rows}, f, ensure_ascii=False)
                n_ctl = len(rows)
            print(f"== {orient}/{lang}: {res.get('n_strings')} strings, {len(res.get('chars', {}))} chars, "
                  f"{n_ctl} windows with text, {time.time() - t0:.0f}s "
                  f"(ui {res.get('ui')}, landscape={res.get('landscape')})", flush=True)

    U.api(f"/debug/set_lang?lang={orig}")
    if server:
        server.kill()


# ---------------------------------------------------------------- import

def do_import(args):
    # no game, no tests/ helpers: works on the site host, where only the
    # pinned tools snapshot exists
    import sqlite3
    sys.path.insert(0, HERE)
    import text_metrics
    conn = sqlite3.connect(args.db)
    data_dir = args.out.rstrip("/")
    if os.path.basename(data_dir) == args.platform:   # .../<platform> -> its parent
        data_dir = os.path.dirname(data_dir)
    counts = text_metrics.import_into(
        conn, data_dir=data_dir,
        platform=args.platform, langs=args.langs.split(",") if args.langs else None)
    conn.commit()
    print(json.dumps(counts))


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--port", type=int, default=11011)
    ap.add_argument("--boot", action="store_true", help="launch the desktop game")
    ap.add_argument("--out", default=OUT_DEFAULT)
    ap.add_argument("--langs", default=None)
    ap.add_argument("--orients", default="landscape,portrait")
    ap.add_argument("--control-langs", default=None, help="langs to sweep the windows for (default: all)")
    ap.add_argument("--no-controls", action="store_true")
    ap.add_argument("--settle", type=float, default=0.5)
    ap.add_argument("--platform", default="desktop", choices=["desktop", "android"])
    ap.add_argument("--device-serial", default=None)
    ap.add_argument("--device-port", type=int, default=8080)
    ap.add_argument("--overwrite", action="store_true")
    ap.add_argument("--import", dest="do_import", action="store_true")
    ap.add_argument("--db", default=None, help="site db for --import")
    args = ap.parse_args()

    if args.langs is None:
        # the 22 swept UI languages (same list as tests/http_api/ui_audit.py)
        args.langs = ",".join(["en", "ru", "fr", "pl", "es", "ko", "pt_BR", "it", "de",
                               "zh_CN", "zh_TW", "tr", "uk", "ms", "hu", "in", "el", "ja",
                               "ar", "he", "nl", "vi"])
    if args.do_import:
        if not args.db:
            raise SystemExit("--import needs --db")
        do_import(args)
    else:
        collect(args, load_audit_module())


if __name__ == "__main__":
    main()
