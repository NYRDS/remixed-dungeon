#!/usr/bin/env python3
"""Add one or more new locale directories to an existing l10n site DB.

Unlike build_db.py, this keeps every existing identity, vote, comment and
event. It imports `values-<lang>/strings_all.xml` as the accepted state of
the new locale(s), with the same unit statuses and import validation reports
as a fresh build.

Usage:
    python3 add_locales.py <repo> <db> <lang> [<lang> ...]
"""
import json
import os
import sqlite3
import sys
import time
import xml.etree.ElementTree as ET
from pathlib import Path

HERE = os.path.dirname(os.path.abspath(__file__))
TOOLS = os.path.dirname(HERE)
sys.path.insert(0, HERE)
sys.path.insert(0, TOOLS)

import checks      # noqa: E402
import build_db    # noqa: E402
import nlg_keys    # noqa: E402

RES = "RemixedDungeon/src/main/res"


def sha(text):
    return build_db.sha(text)


def vid(lang, key, text):
    return build_db.vid(lang, key, text)


def load_values(repo, lang):
    p = Path(repo) / RES / f"values-{lang}" / "strings_all.xml"
    if not p.is_file():
        raise SystemExit(f"missing {p}")
    root = ET.parse(p).getroot()
    out = {}
    for e in root.findall("string"):
        name = e.get("name")
        if name:
            out[name] = e.text or ""
    return out


def main():
    if len(sys.argv) < 4:
        raise SystemExit(__doc__)
    repo, db = sys.argv[1], sys.argv[2]
    langs = sys.argv[3:]
    declared = {}
    budgets_path = os.path.join(HERE, "budgets.json")
    if os.path.exists(budgets_path):
        with open(budgets_path, encoding="utf-8") as f:
            declared = json.load(f).get("budgets", {})

    def declared_budget_of(entry):
        if entry is None:
            return None
        if isinstance(entry, dict):
            return (entry.get("surface"), entry.get("limit"),
                    bool(entry.get("hard")))
        return tuple(entry)

    conn = sqlite3.connect(db, timeout=30)
    conn.row_factory = sqlite3.Row
    conn.execute("BEGIN IMMEDIATE")
    try:
        existing = {r["code"] for r in conn.execute("SELECT code FROM locales")}
        for lang in langs:
            if lang in existing:
                raise SystemExit(f"locale {lang} already exists in DB")
        keys_rows = conn.execute("SELECT id, family FROM keys").fetchall()
        fam_of = {r["id"]: r["family"] for r in keys_rows}
        en_values = {}
        en_hashes = {}
        for r in conn.execute(
                "SELECT u.key AS key, u.accepted AS h, t.body AS b"
                " FROM units u JOIN variants v ON v.hash=u.accepted"
                " JOIN texts t ON t.hash=v.text_hash"
                " WHERE u.lang='en' AND u.accepted IS NOT NULL"):
            en_values[r["key"]] = r["b"]
            en_hashes[r["key"]] = r["h"]
        widths = {r["cp"]: r["px"] for r in conn.execute(
            "SELECT cp, px FROM char_widths")}

        def width_fn(text):
            return round(sum(widths.get(ord(c), 0) for c in (text or "")), 1)

        now = int(time.time())
        for lang in langs:
            values = load_values(repo, lang)
            unknown = sorted(k for k in values if k not in fam_of)
            if unknown:
                print(f"warning: {lang}: {len(unknown)} keys not in site DB: "
                      f"{unknown[:5]}", file=sys.stderr)
            cats = sorted(nlg_keys.locale_categories(lang))
            conn.execute(
                "INSERT INTO locales(code,dir,name,plural_categories) "
                "VALUES(?,?,?,?)",
                (lang, f"values-{lang}", build_db.LOCALE_NAMES.get(lang, lang),
                 json.dumps(cats)))
            n_accepted = n_findings = 0
            for key, fam in fam_of.items():
                text = values.get(key, "")
                if fam in ("gender_token", "legacy_array", "plural_family"):
                    status = "generated"
                elif not text and fam == "agreement_variant" \
                        and not nlg_keys.applicable(lang, key):
                    status = "covered"
                elif not text and fam == "stored_form" \
                        and not nlg_keys.carries_role(lang, key):
                    status = "covered"
                else:
                    status = "accepted" if text else "missing"
                h = vid(lang, key, text) if text else None
                if text:
                    conn.execute("INSERT OR IGNORE INTO texts VALUES(?,?)",
                                 (sha(text), text))
                    report_json = None
                    if fam not in ("alias", "plural_family", "legacy_array") \
                            and not (lang != "en" and fam == "gender_token"):
                        mode = ("stored_form" if fam == "stored_form" else
                                "agreement" if fam == "agreement_variant" else None)
                        rep = checks.check_candidate(
                            lang, key, text, en_values, values,
                            width_fn=width_fn,
                            declared_budget=declared_budget_of(declared.get(key)),
                            mode=mode)
                        if rep.errors or rep.warnings:
                            report_json = json.dumps(rep.to_json(),
                                                     ensure_ascii=False)
                            n_findings += 1
                    conn.execute(
                        "INSERT OR REPLACE INTO variants VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                        (h, lang, key, "(transifex import)", now, None, None,
                         report_json, "import", None, 0, "accepted", sha(text)))
                    n_accepted += 1
                conn.execute(
                    "INSERT OR REPLACE INTO units VALUES(?,?,?,?,?,?,?)",
                    (key, lang, h if text else None, status, None,
                     en_hashes.get(key), now))
            # FTS rows for accepted strings of the new locale
            for key, fam in fam_of.items():
                text = values.get(key, "")
                if not text:
                    continue
                h = vid(lang, key, text)
                conn.execute(
                    "INSERT INTO search(unit,lang,txt,en,status) "
                    "VALUES(?,?,?,?,'accepted')",
                    (key, lang, text, en_values.get(key, "")))
            print(f"{lang}: {n_accepted} accepted, {n_findings} with findings")
        conn.execute(
            "INSERT INTO meta(key,value) VALUES('locale_count',?) "
            "ON CONFLICT(key) DO UPDATE SET value=excluded.value",
            (str(conn.execute("SELECT count(*) FROM locales").fetchone()[0]),))
        conn.commit()
    except BaseException:
        conn.rollback()
        conn.close()
        raise
    conn.close()


if __name__ == "__main__":
    main()
