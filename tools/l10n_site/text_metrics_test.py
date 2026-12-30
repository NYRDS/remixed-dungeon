#!/usr/bin/env python3
"""Unit tests of the measured text metrics (text_metrics.py) - the import of
the text-metrics special mode's data and how the checks consume it. No game,
no server: a scratch data dir, an in-memory db. Wired into python-tests.yml.

    python3 tools/l10n_site/text_metrics_test.py
"""
import json
import os
import sqlite3
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

import checks        # noqa: E402
import text_metrics  # noqa: E402

FAILURES = []


def check(name, cond, detail=""):
    print(("ok   " if cond else "FAIL ") + name + ("" if cond else " " + str(detail)))
    if not cond:
        FAILURES.append(name)


def write_data(root, platform="desktop"):
    os.makedirs(os.path.join(root, platform, "strings"))
    os.makedirs(os.path.join(root, platform, "controls", "portrait"))
    os.makedirs(os.path.join(root, platform, "controls", "landscape"))
    strings = {"lang": "en", "line_probes": ["9@112", "9@152", "7@112", "7@152"],
               "strings": {"Btn_Yes": [22.5, 17.5, 1, 1, 1, 1],
                           "Long_Desc": [300.0, 233.0, 3, 3, 3, 2]},
               "chars": {"59": 8.0, "20": 3.0, "65": 6.5}}
    with open(os.path.join(root, platform, "strings", "en.json"), "w") as f:
        json.dump(strings, f)
    rows_p = [
        # the same key in two windows: the tighter control wins
        {"wnd": "a", "cls": "WndA", "key": "Btn_Yes", "control": "RedButton",
         "max_width": 100, "natural_width": 22.5, "lines": 1, "scale": None, "w": 22, "h": 9},
        {"wnd": "b", "cls": "WndB", "key": "Btn_Yes", "control": "Tab",
         "max_width": 60, "natural_width": 22.5, "lines": 1, "scale": None, "w": 22, "h": 9},
        # a squeezed label (scale < 1) on a wrapping control is still a hard finding
        {"wnd": "b", "cls": "WndB", "key": "Squeezed", "control": "TextButton",
         "max_width": 40, "natural_width": 80.0, "lines": 1, "scale": 0.6, "w": 40, "h": 9},
        # a free text: no wrap limit was granted -> no budget row
        {"wnd": "b", "cls": "WndB", "key": "Free", "control": "BasicBox",
         "max_width": 2147483647, "natural_width": 80.0, "lines": 1, "scale": None, "w": 80, "h": 9},
    ]
    rows_l = [{"wnd": "a", "cls": "WndA", "key": "Btn_Yes", "control": "RedButton",
               "max_width": 140, "natural_width": 22.5, "lines": 1, "scale": None, "w": 22, "h": 9}]
    for orient, rows in (("portrait", rows_p), ("landscape", rows_l)):
        with open(os.path.join(root, platform, "controls", orient, "en.json"), "w") as f:
            json.dump({"orient": orient, "lang": "en", "platform": platform, "rows": rows}, f)


def main():
    tmp = tempfile.mkdtemp(prefix="tm_test_")
    write_data(tmp)
    conn = sqlite3.connect(":memory:")
    counts = text_metrics.import_into(conn, tmp)
    check("import counts", counts["strings"] == 2 and counts["chars"] == 3
          and counts["controls"] == 5 and counts["budgets"] == 3, counts)

    # the portrait budget is the tighter control's, landscape the other one's
    b = text_metrics.measured_budget(conn, "Btn_Yes")
    check("portrait budget = tightest control", b == (60, True, "portrait"), b)
    rows = conn.execute("SELECT orient, max_width, hard, control FROM measured_budgets"
                        " WHERE key='Btn_Yes' ORDER BY orient").fetchall()
    check("landscape budget", rows[0] == ("landscape", 140, 0, "RedButton"), rows)
    check("free text has no budget", text_metrics.measured_budget(conn, "Free") is None)
    check("squeezed label is hard",
          text_metrics.measured_budget(conn, "Squeezed") == (40, True, "portrait"))
    check("unknown key", text_metrics.measured_budget(conn, "Nope") is None)

    # measured chars replace the estimates, merged over languages
    cw = text_metrics.measured_char_widths(conn)
    check("measured char widths", cw == {0x59: 8.0, 0x20: 3.0, 0x65: 6.5}, cw)
    check("string metrics", text_metrics.measured_string(conn, "en", "Btn_Yes")
          == (22.5, 17.5, 1, 1, 1, 1))

    # the checks take the measured quadruple and keep its origin
    surface, limit, hard, origin = checks.budget_for("Btn_Yes", "Yes", ("button (portrait)", 60, True, "measured"))
    check("budget_for measured quadruple", (surface, limit, hard, origin)
          == ("button (portrait)", 60, True, "measured"), (surface, limit, hard, origin))

    rep = checks.Report()
    widths = text_metrics.measured_char_widths(conn)
    wf = lambda t: round(sum(widths.get(ord(c), 0) for c in t), 1)  # noqa: E731
    checks.budget_check(rep, "Btn_Yes", "YES", "Yes", wf, ("button (portrait)", 60, True, "measured"))
    check("fits the measured budget -> clean", rep.verdict == "clean", rep.to_json())
    checks.budget_check(rep, "Btn_Yes", "Y" * 20, "Yes", wf, ("button (portrait)", 60, True, "measured"))
    # over-budget is a stored-with-warning proposal since the budget-warnings
    # change (a maintainer decides), never a refusal
    check("over the measured budget -> proposed_with_warnings",
          rep.verdict == "proposed_with_warnings" and len(rep.warnings) == 1,
          rep.to_json())
    check("origin in the finding", "measured" in rep.findings[-1]["message"], rep.findings[-1])

    # an unmeasured CJK glyph is never 0px: it takes the median of its
    # script times the scale of the language measured in it (qa round 9 N10)
    conn.executemany("INSERT INTO char_widths_measured VALUES (?,?,?,?)",
                     [(0x8F49, "ja", "desktop", 7.3), (0x8A33, "ja", "desktop", 7.5),
                      (0xD558, "ko", "desktop", 6.8), (0x41, "en", "desktop", 6.0)])
    conn.execute("INSERT OR REPLACE INTO text_metrics_scale VALUES ('ja','desktop',1.75,10)")
    conn.execute("INSERT OR REPLACE INTO text_metrics_scale VALUES ('ko','desktop',2.0,10)")
    mfn = text_metrics.make_width_fn(conn, lambda t: 5.0 * len(t))
    # a narrow measured Han glyph (another fallback font) does not make
    # that glyph narrower: the median of {7.3, 7.5, 5.5} is 7.3, x1.75 = 12.8
    conn.execute("INSERT INTO char_widths_measured VALUES (?,?,?,?)",
                 (0x4E00, "ja", "desktop", 5.5))
    mfn2 = text_metrics.make_width_fn(conn, lambda t: 5.0 * len(t))
    check("a narrow measured Han glyph takes the script median too",
          mfn2("一", "zh-rCN") == 12.8 and mfn2("踹", "zh-rCN") == 12.8,
          (mfn2("一", "zh-rCN"), mfn2("踹", "zh-rCN")))
    conn.execute("DELETE FROM char_widths_measured WHERE cp=?", (0x4E00,))
    # the Han+kana median of the measured set is 7.5, x1.75 = 13.1 per glyph
    check("zh: unmeasured Han glyph is full-width, not 0px",
          mfn("踹", "zh-rCN") == 13.1, mfn("踹", "zh-rCN"))
    check("zh: mixed measured/unmeasured Han is consistent",
          mfn("踹译踹", "zh-rCN") == 39.4, mfn("踹译踹", "zh-rCN"))
    check("ja: Han+kana text", mfn("翻訳", "ja") == 26.2, mfn("翻訳", "ja"))
    check("ko: unmeasured Hangul takes the script median",
          mfn("번역", "ko") == 27.2, mfn("번역", "ko"))
    check("unknown non-CJK glyph falls back to the estimate",
          mfn("Z", "en") == round(5.0 * text_metrics.scale_of(conn, "en"), 1), mfn("Z", "en"))
    check("measured non-CJK glyph keeps its width",
          mfn("A", "en") == round(6.0 * text_metrics.scale_of(conn, "en"), 1), mfn("A", "en"))

    # a db without the tables answers "nothing measured" instead of raising
    bare = sqlite3.connect(":memory:")
    check("no tables -> no measured chars", text_metrics.has_measured_chars(bare) is False)
    check("no tables -> no budget", text_metrics.measured_budget(bare, "Btn_Yes") is None)

    # the shared canonical width function prefers measured chars over the
    # ttf estimate (site + importer + re-import use one model)
    dbw = sqlite3.connect(":memory:")
    dbw.execute("CREATE TABLE char_widths(cp INTEGER PRIMARY KEY, px REAL)")
    dbw.executemany("INSERT INTO char_widths VALUES(?,?)",
                    [(ord("a"), 10.0), (ord("b"), 20.0)])
    est_fn = text_metrics.make_db_width_fn(dbw)
    check("db width fn falls back to char_widths without measured data",
          est_fn("ab") == 30.0, est_fn("ab"))
    dbw.executescript(text_metrics.SCHEMA)
    dbw.execute("INSERT INTO char_widths_measured VALUES(?,?,?,?)",
                (ord("a"), "en", "desktop", 7.0))
    dbw.execute("INSERT INTO text_metrics_scale VALUES('en','desktop',1.0,1)")
    meas_fn = text_metrics.make_db_width_fn(dbw)
    check("db width fn uses measured chars when present",
          meas_fn("a", "en") == 7.0 and meas_fn("b", "en") == 20.0,
          (meas_fn("a", "en"), meas_fn("b", "en")))

    # a locale measurement equal to EN's width for a different text is a
    # stale EN fallback row - _index_by_text must not trust it (qa round 21)
    conn.executescript("""
        CREATE TABLE IF NOT EXISTS texts(hash TEXT PRIMARY KEY, body TEXT);
        CREATE TABLE IF NOT EXISTS variants(hash TEXT PRIMARY KEY, key TEXT,
            lang TEXT, text_hash TEXT);
        CREATE TABLE IF NOT EXISTS units(key TEXT, lang TEXT, accepted TEXT);
    """)
    en_txt, es_txt = "Select item to moist", "Selecciona el objeto que quieras impregnar."
    for h, body in (("h_en", en_txt), ("h_es", es_txt)):
        conn.execute("INSERT INTO texts VALUES(?,?)", (h, body))
    for h, lang, th in (("v_en", "en", "h_en"), ("v_es", "es", "h_es")):
        conn.execute("INSERT INTO variants VALUES(?,?,?,?)",
                     (h, "Potion_SelectForMoisten", lang, th))
    conn.execute("INSERT INTO units VALUES(?,?,?)",
                 ("Potion_SelectForMoisten", "en", "v_en"))
    conn.execute("INSERT INTO units VALUES(?,?,?)",
                 ("Potion_SelectForMoisten", "es", "v_es"))
    conn.execute("INSERT OR REPLACE INTO text_metrics VALUES"
                 " ('en','Potion_SelectForMoisten','desktop',66.5,53.3,1,1,1,1)")
    conn.execute("INSERT OR REPLACE INTO text_metrics VALUES"
                 " ('es','Potion_SelectForMoisten','desktop',66.5,53.3,1,1,1,1)")
    text_metrics._index_by_text(conn, "desktop", None)
    n_es = conn.execute(
        "SELECT count(*) FROM text_metrics_by_text WHERE lang='es' AND platform='desktop'"
        " AND text_hash=?", (text_metrics.text_hash(es_txt),)).fetchone()[0]
    check("copied EN measurement is not trusted for a different locale text",
          n_es == 0, n_es)

    print(f"\n{len(FAILURES)} failure(s)" if FAILURES else "\nall ok")
    return 1 if FAILURES else 0


if __name__ == "__main__":
    sys.exit(main())
