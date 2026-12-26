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
    check("over the measured budget -> refused", rep.verdict == "refused", rep.to_json())
    check("origin in the finding", "measured" in rep.findings[-1]["message"], rep.findings[-1])

    # a db without the tables answers "nothing measured" instead of raising
    bare = sqlite3.connect(":memory:")
    check("no tables -> no measured chars", text_metrics.has_measured_chars(bare) is False)
    check("no tables -> no budget", text_metrics.measured_budget(bare, "Btn_Yes") is None)

    print(f"\n{len(FAILURES)} failure(s)" if FAILURES else "\nall ok")
    return 1 if FAILURES else 0


if __name__ == "__main__":
    sys.exit(main())
