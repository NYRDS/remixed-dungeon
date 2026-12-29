#!/usr/bin/env python3
"""Evidence-based classification of l10n string keys.

The old surface classifier looked only at the key name. This module builds a
classification record from the best evidence available:

  1. a maintainer override (`budgets.json`, or a `declared` row in the DB);
  2. runtime measurements (measured_budgets / control_metrics from the game
     window sweep - the control that actually hosted the text);
  3. call-site evidence (usage index: a key passed as a WndBag/selectItem
     title, a Toast, a log line, a tab, a button, ...);
  4. the name heuristic in checks.surface_of as the fallback.

The result is written into the keys table: surface, budget_limit,
budget_hard, budget_origin ('classified'), plus layout, surface_source,
surface_confidence and a JSON classification evidence blob.

`layout` is one of: clip, wrap, scroll, auto_size, none, unknown.
"""
import json
import os
import re
import sqlite3

import checks
import nlg_keys

HERE = os.path.dirname(os.path.abspath(__file__))
BUDGETS_FILE = os.path.join(HERE, "budgets.json")

# surfaces added by the evidence classifier (checks.SURFACE_LIMITS keeps the
# six name-derived surfaces). limit None means a ratio budget.
SURFACE_LIMITS = dict(checks.SURFACE_LIMITS)
SURFACE_LIMITS.update({
    "window_title": (150.0, False),
    "toast": (None, False),
    "dialog_body": (None, False),
    "list_item": (130.0, True),
    "badge": (112.0, True),
    "item_slot": (28.0, True),
    "icontext": (None, False),
    "generated": (None, False),
    "alias": (None, False),
})
ALL_SURFACES = sorted(SURFACE_LIMITS)

# control classes from the game UI audit -> surface
CONTROL_SURFACE = [
    (re.compile(r"STab|^Tab$|RankedTab", re.I), "tab"),
    (re.compile(r"TitleBar|IconTitle", re.I), "title"),
    (re.compile(r"Badge", re.I), "badge"),
    (re.compile(r"ItemSlot", re.I), "item_slot"),
    (re.compile(r"Toast", re.I), "toast"),
    (re.compile(r"QuickSlot", re.I), "quickslot"),
    (re.compile(r"(RedButton|TextButton|SimpleButton|Button)$", re.I), "button"),
    (re.compile(r"CheckBox", re.I), "label"),
]

# call-site patterns that identify a surface reliably
USAGE_SURFACE = [
    # Item.moisten etc: the string is the WndBag / selectItem window title;
    # the title row wraps at the window width (WindowTitleRow).
    (re.compile(r"\b(?:selectItem|selectItemFromBag|selectLastBag|WndBag\.select)\s*\("),
     "window_title", "Any WndBag/selectItem title is a wrapped window title row"),
    (re.compile(r"new\s+CellSelectorToast\b|\bCellSelectorToast\b|\bnew\s+Toast\b|\bToast\s*\("),
     "toast", "Toast text (auto-sized, single-line)"),
    (re.compile(r"\bWndMessage\b|\bWndTitledMessage\b|\bWndStory\b|\bScriptedWindow\.show\s*\("),
     "dialog_body", "window body text (wrapped)"),
    (re.compile(r"\b(?:GameLog|GLog|TLog)\b"),
     "log", "game log line (wrapped/scrolling)"),
    (re.compile(r"\b(?:new\s+RedButton|new\s+TextButton|new\s+SimpleButton|STab\s*\()"),
     "button", "button/tab label built in code"),
]


def load_declared(path=BUDGETS_FILE):
    try:
        with open(path, encoding="utf-8") as f:
            return json.load(f).get("budgets", {}) or {}
    except (OSError, ValueError):
        return {}


def _declared_tuple(entry):
    if entry is None:
        return None
    if isinstance(entry, dict):
        return (entry.get("surface"), entry.get("limit"), bool(entry.get("hard")),
                entry.get("layout"))
    if len(entry) >= 3:
        return (entry[0], entry[1], bool(entry[2]), None)
    return (None, entry[0], bool(entry[1]), None)


def _layout_for(surface, hard, limit, explicit=None):
    if explicit:
        return explicit
    if surface in ("generated", "alias", "token"):
        return "none"
    if surface == "toast":
        return "auto_size"
    if surface in ("window_title", "description", "log", "dialog_body",
                   "icontext", "multiline"):
        return "wrap"
    if hard:
        return "clip"
    if limit is None:
        return "scroll"
    return "wrap"


def _surface_from_name(key, en_value):
    return checks.surface_of(key, en_value)


def _surface_from_controls(key, control_rows):
    """control_rows: [(wnd, wnd_class, control, max_width, lines, scale, orient)]"""
    if not control_rows:
        return None
    counts = {}
    for row in control_rows:
        control = row[2] or ""
        for rx, surface in CONTROL_SURFACE:
            if rx.search(control):
                counts[surface] = counts.get(surface, 0) + 1
                break
        else:
            if row[3] is not None and row[3] < 1000 and row[4] and row[4] > 1:
                counts["description"] = counts.get("description", 0) + 1
            else:
                counts["label"] = counts.get("label", 0) + 1
    if not counts:
        return None
    return sorted(counts.items(), key=lambda kv: (-kv[1], kv[0]))[0][0]


def classify_key(key, family, en_value, usage_rows=None, control_rows=None,
                 measured=None, declared_entry=None):
    """Return the full classification record for one key.

    usage_rows: tuples (file, line, snippet, kind, ctx)
    control_rows: tuples (wnd, wnd_class, control, max_width, lines, scale, orient)
    measured: (limit, hard, orient) from measured_budgets or None
    declared_entry: entry from budgets.json or a dict from the DB keys row
    """
    usage_rows = usage_rows or []
    control_rows = control_rows or []
    notes = []
    evidence = []

    if declared_entry is not None:
        surface, limit, hard, layout = _declared_tuple(declared_entry)
        if surface is None:
            surface = _surface_from_name(key, en_value)
        if limit is None and not hard and surface in SURFACE_LIMITS:
            limit, hard = SURFACE_LIMITS[surface]
        return {
            "surface": surface or "label",
            "limit": limit,
            "hard": bool(hard),
            "layout": _layout_for(surface, hard, limit, layout),
            "source": "declared",
            "confidence": 1.0,
            "notes": "maintainer declared override",
            "evidence": [{"kind": "declared", "detail": str(declared_entry)[:200]}],
        }

    if family in ("gender_token",):
        return {"surface": "token", "limit": None, "hard": False,
                "layout": "none", "source": "family", "confidence": 1.0,
                "notes": "gender token is never drawn as player-visible text",
                "evidence": [{"kind": "family", "detail": family}]}
    if family in ("plural_family", "legacy_array"):
        return {"surface": "generated", "limit": None, "hard": False,
                "layout": "none", "source": "family", "confidence": 1.0,
                "notes": f"generated/structural family: {family}",
                "evidence": [{"kind": "family", "detail": family}]}
    if family == "alias":
        return {"surface": "alias", "limit": None, "hard": False,
                "layout": "none", "source": "family", "confidence": 1.0,
                "notes": "whole-value @string alias, resolved before display",
                "evidence": [{"kind": "family", "detail": family}]}

    # 2. runtime control measurements are the strongest non-manual evidence
    if measured is not None:
        m_limit, m_hard, orient = measured
        surface = _surface_from_controls(key, control_rows)
        if surface is None:
            surface = _surface_from_name(key, en_value)
        limit, hard = m_limit, bool(m_hard)
        layout = _layout_for(surface, hard, limit)
        return {
            "surface": surface,
            "limit": limit,
            "hard": hard,
            "layout": layout,
            "source": "control_metrics",
            "confidence": 0.95,
            "notes": f"measured control ({orient}); "
                     f"{'hard clip/squeeze' if hard else 'wraps/scrolls'}",
            "evidence": [{"kind": "measured_budget",
                          "detail": f"limit={m_limit}px hard={bool(m_hard)} orient={orient}"}]
                        + [{"kind": "control", "detail": f"{r[1] or ''}/{r[2] or ''} "
                            f"maxWidth={r[3]} lines={r[4]} scale={r[5]} ({r[6]})"}
                           for r in control_rows[:3]],
        }

    # explicit line breaks: rendered multiline, no single-line width budget
    if checks.is_multiline(en_value):
        return {"surface": "multiline", "limit": None, "hard": False,
                "layout": "wrap", "source": "heuristic", "confidence": 0.8,
                "notes": "multiline text (contains a line break) - not limited",
                "evidence": [{"kind": "multiline",
                              "detail": "value contains a line break"}]}

    # 3. call-site evidence
    for rx, surface, why in USAGE_SURFACE:
        for row in usage_rows:
            snippet = row[2] or ""
            if rx.search(snippet):
                limit, hard = SURFACE_LIMITS.get(surface, (None, False))
                layout = _layout_for(surface, hard, limit)
                conf = 0.9 if row[3] in ("java", "lua") else 0.8
                return {
                    "surface": surface,
                    "limit": limit,
                    "hard": hard,
                    "layout": layout,
                    "source": "usage",
                    "confidence": conf,
                    "notes": why,
                    "evidence": [{"kind": "usage", "file": row[0],
                                  "line": row[1], "snippet": snippet[:180]}]
                                + [{"kind": "usage", "file": r[0], "line": r[1],
                                    "snippet": (r[2] or "")[:140]}
                                   for r in usage_rows[:2] if r is not row],
                }

    # 4. name heuristic fallback
    surface = _surface_from_name(key, en_value)
    limit, hard = SURFACE_LIMITS.get(surface, (None, False))
    layout = _layout_for(surface, hard, limit)
    if usage_rows:
        conf = 0.6
        notes = "name heuristic (call sites exist, no specific surface found)"
        evidence = [{"kind": "usage", "file": r[0], "line": r[1],
                     "snippet": (r[2] or "")[:140]} for r in usage_rows[:2]]
    else:
        conf = 0.4
        notes = "name heuristic; no call site in the usage index"
        evidence = [{"kind": "heuristic", "detail": f"name -> {surface}"}]
    return {"surface": surface, "limit": limit, "hard": bool(hard),
            "layout": layout, "source": "heuristic", "confidence": conf,
            "notes": notes, "evidence": evidence}


def ensure_columns(conn):
    """Add the classification columns to an existing keys table (idempotent)."""
    have = {r[1] for r in conn.execute("PRAGMA table_info(keys)").fetchall()}
    added = []
    for col, typ in (("layout", "TEXT"), ("surface_source", "TEXT"),
                     ("surface_confidence", "REAL"), ("classification", "TEXT")):
        if col not in have:
            conn.execute(f"ALTER TABLE keys ADD COLUMN {col} {typ}")
            added.append(col)
    return added


def apply(conn, budgets_path=BUDGETS_FILE, preserve_declared=True):
    """Classify every key in the DB and write the record into keys."""
    conn.row_factory = sqlite3.Row
    ensure_columns(conn)
    declared = load_declared(budgets_path)
    keys = conn.execute(
        "SELECT k.id, k.family, k.surface, k.budget_limit, k.budget_hard,"
        " k.budget_origin, u.body AS en FROM keys k"
        " LEFT JOIN units un ON un.key=k.id AND un.lang='en'"
        " LEFT JOIN variants v ON v.hash=un.accepted"
        " LEFT JOIN texts u ON u.hash=v.text_hash").fetchall()
    usage = {}
    try:
        for r in conn.execute(
                "SELECT key, file, line, snippet, kind, ctx FROM usage"):
            usage.setdefault(r[0], []).append(
                (r[1], r[2], r[3], r[4], r[5]))
    except sqlite3.OperationalError:
        pass
    controls = {}
    try:
        for r in conn.execute(
                "SELECT key, wnd, wnd_class, control, max_width, lines, scale, orient"
                " FROM control_metrics WHERE key IS NOT NULL"):
            controls.setdefault(r[0], []).append(
                (r[1], r[2], r[3], r[4], r[5], r[6], r[7]))
    except sqlite3.OperationalError:
        pass
    measured = {}
    try:
        for r in conn.execute(
                "SELECT key, orient, max_width, hard FROM measured_budgets"
                " WHERE platform='desktop' ORDER BY CASE orient WHEN 'portrait'"
                " THEN 0 ELSE 1 END"):
            measured.setdefault(r[0], (r[2], bool(r[3]), r[1]))
    except sqlite3.OperationalError:
        pass

    counts = {}
    for k in keys:
        key = k["id"]
        fam = k["family"] or nlg_keys.classify(key, {})
        # an existing DB-declared override persists even if the file does not
        # list it (a maintainer may have used /api/budget)
        decl = declared.get(key)
        if decl is None and preserve_declared and k["budget_origin"] == "declared":
            decl = {"surface": k["surface"], "limit": k["budget_limit"],
                    "hard": bool(k["budget_hard"])}
            decl_src = "declared-db"
        else:
            decl_src = "declared"
        rec = classify_key(key, fam, k["en"] or "", usage.get(key),
                           controls.get(key), measured.get(key), decl)
        if decl is not None and decl_src == "declared-db":
            rec["notes"] = "maintainer declared override (stored in DB)"
        evidence = rec.pop("evidence", [])
        rec["evidence"] = evidence[:5]
        rec["notes"] = rec.get("notes") or ""
        conn.execute(
            "UPDATE keys SET surface=?, budget_limit=?, budget_hard=?,"
            " budget_origin=?, layout=?, surface_source=?, surface_confidence=?,"
            " classification=? WHERE id=?",
            (rec["surface"], rec["limit"], 1 if rec["hard"] else 0,
             ("declared" if rec["source"] == "declared" else
              "measured" if rec["source"] == "control_metrics" else
              "classified"),
             rec["layout"], rec["source"], rec["confidence"],
             json.dumps(rec, ensure_ascii=False), key))
        counts[rec["source"]] = counts.get(rec["source"], 0) + 1
        counts["layout:" + rec["layout"]] = counts.get(
            "layout:" + rec["layout"], 0) + 1
        counts["surface:" + rec["surface"]] = counts.get(
            "surface:" + rec["surface"], 0) + 1
    return counts


def stored_budget(conn, key):
    """(surface, limit, hard, origin) for a DB row whose origin is declared or
    classified, else None. Used by the site and importers as the effective
    budget source when a classification exists."""
    try:
        r = conn.execute(
            "SELECT surface, budget_limit, budget_hard, budget_origin FROM keys"
            " WHERE id=?", (key,)).fetchone()
    except sqlite3.OperationalError:
        return None
    if not r:
        return None
    origin = r[3]
    if origin in ("declared", "classified"):
        return (r[0], r[1], bool(r[2]),
                "declared" if origin == "declared" else "classified")
    return None


def main():
    import argparse
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--db", required=True)
    ap.add_argument("--budgets", default=BUDGETS_FILE)
    args = ap.parse_args()
    conn = sqlite3.connect(args.db)
    conn.row_factory = sqlite3.Row
    conn.execute("BEGIN IMMEDIATE")
    counts = apply(conn, args.budgets)
    conn.commit()
    print(json.dumps(counts, indent=2, sort_keys=True))


if __name__ == "__main__":
    main()
