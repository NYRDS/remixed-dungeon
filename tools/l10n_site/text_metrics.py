#!/usr/bin/env python3
"""Measured text metrics for the site (bd 2026-12-26).

The data comes from the game's text-metrics special mode
(collect_text_metrics.py), one directory per platform under
text_metrics_data/<platform>/ (desktop = the lwjgl build, android = a real
device): the platform SystemText measured every string key
per UI language, and the window sweep recorded the wrap limit every real
control granted its label. Three tables:

  text_metrics          per (lang, key): unwrapped width at the title and the
                        regular size, line counts inside a portrait and a
                        landscape std window
  char_widths_measured  per codepoint: the real advance at the title size
                        (the pixel font or the fallback font - whichever the
                        game picked for that glyph)
  control_metrics       per live text: the window, the hosting control, the
                        maxWidth it granted, the natural width, lines, scale
  measured_budgets      folded from control_metrics: the tightest maxWidth a
                        key's control granted, per orientation

The site's width_fn prefers char_widths_measured over the estimated
char_widths table; a key's budget is its declared override, else its
measured one, else the derived name-based limit.
"""
import json
import os
import sqlite3

HERE = os.path.dirname(os.path.abspath(__file__))
DATA_DIR = os.path.join(HERE, "text_metrics_data")

# controls whose label does not wrap: an overlong text is squeezed or
# clipped there (hard). Every button in the game is a RedButton descendant
# and wraps its label first (the text-metrics sweep saw multi-line labels on
# SButton), so buttons are hard only when a sweep saw the label squeezed
# (scale < 1) - that is data, not this list
HARD_CONTROLS = {"Tab", "STab", "RankedTab", "TitleBar", "SCheckBox", "ItemSlot",
                 "Toast", "QuickSlot", "QuickSlotBtn", "ClassShield", "Badge"}
NO_LIMIT = 1 << 30   # Text.maxWidth() default (Integer.MAX_VALUE)


def load_data(data_dir=DATA_DIR, platform="desktop"):
    """(strings{lang: json}, controls{orient: {lang: json}}) of one platform -
    the layout collect_text_metrics.py writes under DATA_DIR/<platform>/."""
    strings, controls = {}, {}
    root = os.path.join(data_dir, platform)
    sdir = os.path.join(root, "strings")
    if os.path.isdir(sdir):
        for fn in sorted(os.listdir(sdir)):
            if fn.endswith(".json"):
                strings[fn[:-5]] = json.load(open(os.path.join(sdir, fn), encoding="utf-8"))
    cdir = os.path.join(root, "controls")
    if os.path.isdir(cdir):
        for orient in sorted(os.listdir(cdir)):
            for fn in sorted(os.listdir(os.path.join(cdir, orient))):
                if fn.endswith(".json"):
                    controls.setdefault(orient, {})[fn[:-5]] = json.load(
                        open(os.path.join(cdir, orient, fn), encoding="utf-8"))
    return strings, controls


SCHEMA = """
CREATE TABLE IF NOT EXISTS text_metrics (
    lang TEXT NOT NULL, key TEXT NOT NULL, platform TEXT NOT NULL,
    w_title REAL, w_regular REAL,
    l_title_p INTEGER, l_title_l INTEGER, l_reg_p INTEGER, l_reg_l INTEGER,
    PRIMARY KEY (lang, key, platform));
CREATE TABLE IF NOT EXISTS char_widths_measured (
    cp INTEGER NOT NULL, lang TEXT NOT NULL, platform TEXT NOT NULL,
    px REAL NOT NULL, PRIMARY KEY (cp, lang, platform));
CREATE TABLE IF NOT EXISTS control_metrics (
    orient TEXT NOT NULL, lang TEXT NOT NULL, platform TEXT NOT NULL,
    wnd TEXT NOT NULL, wnd_class TEXT, key TEXT, control TEXT,
    max_width REAL, natural_width REAL, lines INTEGER, scale REAL,
    w REAL, h REAL);
CREATE INDEX IF NOT EXISTS control_metrics_key ON control_metrics (key);
CREATE TABLE IF NOT EXISTS text_metrics_by_text (
    lang TEXT NOT NULL, platform TEXT NOT NULL, text_hash TEXT NOT NULL,
    w_title REAL NOT NULL, PRIMARY KEY (lang, platform, text_hash));
CREATE TABLE IF NOT EXISTS text_metrics_scale (
    lang TEXT NOT NULL, platform TEXT NOT NULL,
    scale REAL NOT NULL, n INTEGER NOT NULL, PRIMARY KEY (lang, platform));
CREATE TABLE IF NOT EXISTS measured_budgets (
    key TEXT NOT NULL, orient TEXT NOT NULL, platform TEXT NOT NULL,
    max_width REAL NOT NULL, hard INTEGER NOT NULL, control TEXT, wnd TEXT,
    samples INTEGER NOT NULL, PRIMARY KEY (key, orient, platform));
"""


def import_into(conn, data_dir=DATA_DIR, platform="desktop", langs=None):
    """(Re)load the collected data of `platform` into the site db. Only the
    rows of the given platform are replaced; the tables are created on
    demand, so a live site takes the data without a rebuild."""
    strings, controls = load_data(data_dir, platform)
    conn.executescript(SCHEMA)
    langs = set(langs) if langs else None

    conn.execute("DELETE FROM text_metrics WHERE platform=?", (platform,))
    conn.execute("DELETE FROM char_widths_measured WHERE platform=?", (platform,))
    n_s = n_c = 0
    for lang, res in strings.items():
        if langs and lang not in langs:
            continue
        for key, rec in res["strings"].items():
            conn.execute("INSERT OR REPLACE INTO text_metrics VALUES (?,?,?,?,?,?,?,?,?)",
                         (res.get("lang", lang), key, platform)
                         + tuple(round(v, 2) if isinstance(v, float) else v for v in rec))
            n_s += 1
        for cp_hex, px in res.get("chars", {}).items():
            conn.execute("INSERT OR REPLACE INTO char_widths_measured VALUES (?,?,?,?)",
                         (int(cp_hex, 16), res.get("lang", lang), platform, px))
            n_c += 1

    conn.execute("DELETE FROM control_metrics WHERE platform=?", (platform,))
    conn.execute("DELETE FROM measured_budgets WHERE platform=?", (platform,))
    n_ctl = 0
    budgets = {}   # (key, orient) -> [limit, hard, control, wnd, samples]
    for orient, by_lang in controls.items():
        for lang, data in by_lang.items():
            if langs and lang not in langs:
                continue
            for r in data["rows"]:
                conn.execute(
                    "INSERT INTO control_metrics VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    (orient, lang, platform, r["wnd"], r.get("cls"), r.get("key"),
                     r.get("control"), r.get("max_width"),
                     round(r["natural_width"], 2) if r.get("natural_width") is not None else None,
                     r.get("lines"), r.get("scale"), r.get("w"), r.get("h")))
                n_ctl += 1
                limit = r.get("max_width")
                if limit is None or limit >= NO_LIMIT:
                    continue   # a free text: no wrap limit was granted
                hard = 1 if (r.get("control") in HARD_CONTROLS or
                             (r.get("scale") is not None and r["scale"] < 1)) else 0
                slot = budgets.setdefault((r["key"], orient), [limit, hard, r.get("control"), r["wnd"], 0])
                slot[0] = min(slot[0], limit)   # the tightest control wins
                slot[1] = max(slot[1], hard)
                slot[4] += 1
    for (key, orient), (limit, hard, control, wnd, samples) in budgets.items():
        conn.execute("INSERT OR REPLACE INTO measured_budgets VALUES (?,?,?,?,?,?,?,?)",
                     (key, orient, platform, limit, hard, control, wnd, samples))
    n_t = _index_by_text(conn, platform, langs)
    return {"strings": n_s, "chars": n_c, "controls": n_ctl, "budgets": len(budgets),
            "by_text": n_t[0], "scales": n_t[1]}


def _index_by_text(conn, platform, langs):
    """Two derivatives over the accepted texts of the site db (when the
    tables exist): text_metrics_by_text (a text -> its measured width, for
    the width function) and text_metrics_scale (natural width / char-sum per
    language: the per-glyph table sums ~14% wide on desktop - spaces are not
    in the measured set - and far wider where glyphs are missing)."""
    import checks
    try:
        rows = conn.execute(
            "SELECT tm.lang, tm.key, tm.w_title, t.body FROM text_metrics tm"
            " JOIN units u ON u.key=tm.key AND u.lang=tm.lang"
            " JOIN variants v ON v.hash=u.accepted JOIN texts t ON t.hash=v.text_hash"
            " WHERE tm.platform=?", (platform,)).fetchall()
    except sqlite3.OperationalError:
        return 0, 0
    conn.execute("DELETE FROM text_metrics_by_text WHERE platform=?", (platform,))
    conn.execute("DELETE FROM text_metrics_scale WHERE platform=?", (platform,))
    chars = measured_char_widths(conn) if platform == "desktop" else _char_widths(conn, platform)
    # A sweep row is keyed by (lang, key), not by the text it measured: if a
    # locale's accepted text differs from EN but its measured width is
    # byte-identical to EN's, the sweep measured EN (stale render / fallback)
    # rather than the locale text (qa round 21: Potion_SelectForMoisten es).
    # Trusting it would make the live width and quality report hide a real
    # difference, so drop that measurement and let the calibrated glyph
    # estimate answer instead.
    by_lk = {}
    for lang, key, w_title, body in rows:
        by_lk[(lang, key)] = (w_title, checks.plain_for_width(body or "").replace("\"", ""))
    en_keys = {key for lang, key in by_lk if lang == "en"}
    ratios = {}
    for lang, key, w_title, body in rows:
        plain = checks.plain_for_width(body or "").replace("\"", "")
        if not plain:
            continue
        if lang != "en" and key in en_keys:
            en_w, en_plain = by_lk[("en", key)]
            if plain != en_plain and w_title == en_w:
                continue
        conn.execute("INSERT OR REPLACE INTO text_metrics_by_text VALUES (?,?,?,?)",
                     (lang, platform, text_hash(plain), w_title))
        total = sum(chars.get(ord(c), 0.0) for c in plain)
        if w_title and w_title > 30 and total > 0:
            ratios.setdefault(lang, []).append(w_title / total)
    scales = {}
    for lang, rs in ratios.items():
        rs.sort()
        scales[lang] = rs[len(rs) // 2]
        conn.execute("INSERT OR REPLACE INTO text_metrics_scale VALUES (?,?,?,?)",
                     (lang, platform, scales[lang], len(rs)))
    return len(rows), len(scales)


def text_hash(text):
    import hashlib
    return hashlib.sha1(text.encode("utf-8")).hexdigest()


def _char_widths(conn, platform):
    try:
        rows = conn.execute("SELECT cp, AVG(px) FROM char_widths_measured WHERE platform=? GROUP BY cp",
                            (platform,)).fetchall()
    except sqlite3.OperationalError:
        return {}
    return {r[0]: r[1] for r in rows}


# ---------------------------------------------------------------- queries

def has_measured_chars(conn):
    try:
        return conn.execute("SELECT 1 FROM char_widths_measured LIMIT 1").fetchone() is not None
    except sqlite3.OperationalError:
        return False   # a db built without the measured data


def measured_char_widths(conn, platform="desktop"):
    """{cp: px} - every measured codepoint of every language of the platform
    (the font picks a glyph by codepoint, not by language)."""
    try:
        rows = conn.execute("SELECT cp, AVG(px) AS px FROM char_widths_measured"
                            " WHERE platform=? GROUP BY cp", (platform,))
    except sqlite3.OperationalError:
        return {}
    return {r[0]: round(r[1], 2) for r in rows}


def scale_of(conn, lang, platform="desktop"):
    """The natural-width / char-sum ratio of a language (median), 1.0 when
    unknown."""
    for l in (lang, None):
        try:
            row = conn.execute("SELECT AVG(scale) FROM text_metrics_scale WHERE platform=?"
                               + (" AND lang=?" if l else ""), (platform, l) if l else (platform,)).fetchone()
        except sqlite3.OperationalError:
            return 1.0
        if row and row[0]:
            return row[0]
    return 1.0


def is_han(cp):
    return 0x3400 <= cp <= 0x9FFF or 0xF900 <= cp <= 0xFAFF or 0x20000 <= cp <= 0x3134F


def is_kana(cp):
    return 0x3040 <= cp <= 0x30FF


def is_hangul(cp):
    return 0xAC00 <= cp <= 0xD7AF or 0x1100 <= cp <= 0x11FF


def script_profile(conn, measured, platform="desktop"):
    """(width, scale) per CJK script for the glyph sum: the median measured
    width of the script's glyphs and the scale of the language that was
    measured in it (ja for Han and kana, ko for Hangul). Han is shared by
    ja, zh-rCN and zh-rTW, but only about a third of the glyphs the locales
    use are in the measured set and the zh locales were never measured on
    the desktop platform at all - an unmeasured Han glyph used to count as
    0px, which made every zh budget meaningless (qa round 9, N10, bd opfb).
    Every glyph of the script takes that median, measured or not: CJK
    glyphs are one em wide in any CJK font, and the few narrow measured ones
    (5.5px) are a different fallback font answering, not a real width."""
    def med(pred):
        v = sorted(px for cp, px in measured.items() if pred(cp))
        return v[len(v) // 2] if v else 0.0
    return {"ja": (med(lambda cp: is_han(cp) or is_kana(cp)),
                   scale_of(conn, "ja", platform)),
            "ko": (med(is_hangul), scale_of(conn, "ko", platform))}


def make_db_width_fn(conn, platform="desktop"):
    """The site's canonical width_fn for a DB connection: the measured
    platform chars when present, else the ttf-derived char_widths estimate.
    Shared by the site, the importer and the re-import so validation reports
    and /api/quality use one width model."""
    try:
        rows = conn.execute("SELECT cp, px FROM char_widths").fetchall()
    except sqlite3.OperationalError:
        rows = []
    widths = {r[0]: r[1] for r in rows}

    def estimate(text):
        return round(sum(widths.get(ord(ch), 0) for ch in (text or "")), 1)

    if has_measured_chars(conn):
        return make_width_fn(conn, estimate, platform)

    def fn(text, lang=None):
        return estimate(text)

    return fn


def make_width_fn(conn, estimate, platform="desktop"):
    """fn(text, lang=None) -> px at the title size: the game's own measurement
    of a text it has seen (the accepted strings), else the per-glyph sum of
    the platform times the language's calibration, else the estimate
    (the ttf-derived char_widths table). No glyph is ever 0px wide just
    because it was not measured: a missing one takes its script's median
    (CJK) or the estimated width."""
    measured = measured_char_widths(conn, platform)
    prof = script_profile(conn, measured, platform) if measured else {}
    est = {}

    def est_char(c):
        if c not in est:
            est[c] = estimate(c)
        return est[c]

    def fn(text, lang=None):
        plain = checks_plain(text)
        if lang and plain:
            try:
                row = conn.execute("SELECT w_title FROM text_metrics_by_text WHERE lang=? AND platform=?"
                                   " AND text_hash=?", (lang, platform, text_hash(plain))).fetchone()
                if row:
                    return row[0]
            except sqlite3.OperationalError:
                pass
        if not measured:
            return estimate(text)
        total = 0.0          # already in real px: CJK glyphs carry their script's scale
        other = 0.0          # the rest, calibrated by the language
        for c in plain:
            cp = ord(c)
            w = measured.get(cp)
            script = ("ja" if is_han(cp) or is_kana(cp)
                      else "ko" if is_hangul(cp) else None)
            if script:
                med_w, scale = prof[script]
                total += med_w * (scale or 1.0)
            elif w is not None:
                other += w
            else:
                other += est_char(c)
        return round(total + other * scale_of(conn, lang, platform), 1)

    return fn


def checks_plain(text):
    import checks
    return checks.plain_for_width(text or "").replace("\"", "")


def measured_budget(conn, key, platform="desktop"):
    """(limit, hard, orient) - the portrait budget when there is one (the
    tighter of the two orientations), else the landscape one; None when no
    live control of this key was recorded."""
    try:
        rows = conn.execute(
            "SELECT max_width, hard, orient FROM measured_budgets WHERE key=? AND platform=?",
            (key, platform)).fetchall()
    except sqlite3.OperationalError:
        return None
    if not rows:
        return None
    rows.sort(key=lambda r: 0 if r[2] == "portrait" else 1)
    return rows[0][0], bool(rows[0][1]), rows[0][2]


def measured_string(conn, lang, key, platform="desktop"):
    """(w_title, w_regular, l_title_p, l_title_l, l_reg_p, l_reg_l) or None."""
    try:
        return conn.execute(
            "SELECT w_title, w_regular, l_title_p, l_title_l, l_reg_p, l_reg_l"
            " FROM text_metrics WHERE lang=? AND key=? AND platform=?",
            (lang, key, platform)).fetchone()
    except sqlite3.OperationalError:
        return None


def main():
    import argparse
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--db", required=True)
    ap.add_argument("--data", default=DATA_DIR)
    ap.add_argument("--platform", default="desktop")
    args = ap.parse_args()
    conn = sqlite3.connect(args.db)
    print(json.dumps(import_into(conn, args.data, args.platform)))
    conn.commit()


if __name__ == "__main__":
    main()
