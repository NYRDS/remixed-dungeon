#!/usr/bin/env python3
"""Re-import the current git accepted state into an existing l10n site DB.

Unlike build_db.py, this keeps every existing identity, vote, comment, event,
API proposal, screenshot index and other site-owned row.  It refreshes the
accepted translations from the repo at its current HEAD, applies
checks.normalize_import_text (qa D4/D5), re-runs the submit-tier validator and
stores findings on the accepted variants (qa D1/D2/D8), clears stale accepted
texts for keys a locale no longer carries, and updates the FTS index.

Usage:
    python3 reimport_locales.py <repo> <db> [--langs ru,de] [--dry-run]
"""
import argparse
import json
import os
import sqlite3
import sys
import time

HERE = os.path.dirname(os.path.abspath(__file__))
TOOLS = os.path.dirname(HERE)
sys.path.insert(0, HERE)
sys.path.insert(0, TOOLS)

import checks      # noqa: E402
import build_db    # noqa: E402
import nlg_keys    # noqa: E402
import text_metrics  # noqa: E402
import key_class   # noqa: E402


def declared_budget_of(entry):
    if entry is None:
        return None
    if isinstance(entry, dict):
        return (entry.get("surface"), entry.get("limit"),
                bool(entry.get("hard")))
    return tuple(entry)


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("repo")
    ap.add_argument("db")
    ap.add_argument("--langs", default="",
                    help="comma list; default all locales in the DB and repo")
    ap.add_argument("--dry-run", action="store_true",
                    help="report what would change, then roll back")
    args = ap.parse_args()

    repo = os.path.abspath(args.repo)
    commit = build_db.subprocess.run(
        ["git", "-C", repo, "rev-parse", "HEAD"],
        capture_output=True, text=True).stdout.strip()
    declared = {}
    budgets_path = os.path.join(HERE, "budgets.json")
    if os.path.exists(budgets_path):
        with open(budgets_path, encoding="utf-8") as f:
            declared = json.load(f).get("budgets", {})

    # read + normalize every repo locale snapshot
    repo_values = {}
    for lang, d in build_db.locale_dirs(repo):
        raw = build_db.parse_strings_xml(
            os.path.join(repo, build_db.RES, d, "strings_all.xml"))
        repo_values[lang] = {
            k: checks.normalize_import_text(v) for k, v in raw.items()}

    conn = sqlite3.connect(args.db, timeout=60)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA busy_timeout=60000")
    conn.execute("BEGIN IMMEDIATE")
    try:
        locales = [r["code"] for r in conn.execute(
            "SELECT code FROM locales ORDER BY code")]
        targets = [x.strip() for x in args.langs.split(",") if x.strip()] \
            or locales
        targets = [l for l in targets if l in locales]
        missing_repo = [l for l in targets if l not in repo_values]
        if missing_repo:
            raise SystemExit(
                "repo has no locale file for: " + ", ".join(missing_repo))
        en_values = repo_values.get("en")
        if not en_values:
            raise SystemExit("repo has no values/strings_all.xml")
        all_repo_keys = set()
        for vals in repo_values.values():
            all_repo_keys.update(vals)

        keys_rows = conn.execute(
            "SELECT id, family, base FROM keys ORDER BY id").fetchall()
        fam_of = {r["id"]: r["family"] for r in keys_rows}
        base_of = {r["id"]: r["base"] for r in keys_rows if r["base"]}
        live_keys = set(fam_of)
        # Locales also carry stored forms / agreement variants the EN file
        # does not list; units exist for them without a keys row.  Refresh
        # them too, or the exporter would keep resending or dropping them.
        unit_keys = {r["key"] for r in conn.execute(
            "SELECT DISTINCT key FROM units")}
        all_keys = live_keys | unit_keys
        unknown = sorted(set(en_values) - live_keys)
        for k in unknown:
            print(f"warning: EN key not in site DB: {k}", file=sys.stderr)

        def family_of(key):
            fam = fam_of.get(key)
            if fam:
                return fam
            if key.endswith("_Gender"):
                return "gender_token"
            if key.endswith(("_0", "_1", "_2")):
                return "legacy_array"
            if nlg_keys.STORED_FORM.match(key):
                return "stored_form"
            try:
                return nlg_keys.classify(key, en_values)
            except Exception:  # noqa: BLE001
                return "plain"

        width_fn = text_metrics.make_db_width_fn(conn)
        class_counts = key_class.apply(conn, budgets_path)

        now = int(time.time())
        n_text_changed = n_report = n_units = n_demoted = 0
        n_preserved = 0
        n_absent = 0
        reports_cache = {}

        def extra_absences(conn, key):
            # keys absent from EN but still carried by some locale are valid
            # tracked NLG families (gender tokens, stored forms); keys absent
            # from every repo locale are dead and must not be exported.
            return key not in all_repo_keys

        for lang in targets:
            values = repo_values.get(lang, {})
            for key in sorted(all_keys):
                fam = family_of(key)
                text = values.get(key, "")
                cur = conn.execute(
                    "SELECT u.accepted, u.status, u.stale_since,"
                    " v.hash, v.author, v.ts, v.source, v.report, t.body"
                    " FROM units u LEFT JOIN variants v ON v.hash=u.accepted"
                    " LEFT JOIN texts t ON t.hash=v.text_hash"
                    " WHERE u.key=? AND u.lang=?", (key, lang)).fetchone()
                if (cur and cur["accepted"] and cur["source"] not in ("git", "import")
                        and cur["body"] != text):
                    n_preserved += 1
                    continue

                if lang == "en":
                    if key not in en_values:
                        status = "absent"
                    else:
                        status = "accepted" if text else "missing"
                elif extra_absences(conn, key):
                    status = "absent"
                elif fam in ("gender_token", "legacy_array", "plural_family"):
                    status = "generated"
                elif not text and fam == "agreement_variant" \
                        and not nlg_keys.applicable(lang, key):
                    status = "covered"
                elif not text and fam == "stored_form" \
                        and not nlg_keys.carries_role(lang, key):
                    status = "covered"
                else:
                    status = "accepted" if text else "missing"

                # keep a stale/contested marker on an accepted unit: the
                # source-sync job owns those flags, not this refresh
                stale_since = None
                if text and cur and cur["status"] in ("stale", "contested"):
                    status = cur["status"]
                    stale_since = cur["stale_since"]

                if fam == "agreement_variant":
                    src_key = base_of.get(key) or nlg_keys.agreement_base(key)
                else:
                    src_key = key
                src_text = en_values.get(src_key)
                en_source = (build_db.vid("en", src_key, src_text)
                             if src_text else None)
                if text:
                    h = build_db.vid(lang, key, text)
                    conn.execute("INSERT OR IGNORE INTO texts VALUES(?,?)",
                                 (build_db.sha(text), text))
                    report_json = None
                    if key in en_values and fam not in (
                            "alias", "plural_family", "legacy_array") \
                            and not (lang != "en" and fam == "gender_token"):
                        cache_key = (lang, key, text)
                        if cache_key in reports_cache:
                            report_json = reports_cache[cache_key]
                        else:
                            mode = ("stored_form" if fam == "stored_form" else
                                    "agreement" if fam == "agreement_variant"
                                    else None)
                            budget_decl = declared_budget_of(declared.get(key))
                            if budget_decl is None:
                                budget_decl = key_class.stored_budget(conn, key)
                            try:
                                rep = checks.check_candidate(
                                    lang, key, text, en_values, values,
                                    width_fn=width_fn,
                                    declared_budget=budget_decl,
                                    mode=mode)
                                if rep.errors or rep.warnings:
                                    report_json = json.dumps(
                                        rep.to_json(), ensure_ascii=False)
                            except Exception as e:  # noqa: BLE001
                                print(f"warning: validator failed on "
                                      f"{lang}/{key}: {e}", file=sys.stderr)
                            reports_cache[cache_key] = report_json
                    else:
                        # no EN source to validate against
                        report_json = None

                    old = conn.execute(
                        "SELECT hash FROM variants WHERE lang=? AND key=?"
                        " AND status='accepted'", (lang, key)).fetchone()
                    if old and old["hash"] != h:
                        conn.execute(
                            "UPDATE variants SET status='proposed'"
                            " WHERE hash=?", (old["hash"],))
                        n_demoted += 1
                        if old["hash"] != (cur["accepted"] if cur else None):
                            n_demoted += 0
                    vr = conn.execute(
                        "SELECT report, status FROM variants WHERE hash=?",
                        (h,)).fetchone()
                    if vr is None:
                        author = cur["author"] if cur and cur["author"] else \
                            "(reimport)"
                        ts = cur["ts"] if cur and cur["ts"] else now
                        source = (cur["source"] if cur and cur["source"]
                                  in ("git", "import") else "git")
                        conn.execute(
                            "INSERT OR REPLACE INTO variants VALUES"
                            "(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                            (h, lang, key, author, ts, None, None,
                             report_json, source, commit, 0, "accepted",
                             build_db.sha(text)))
                        n_text_changed += 1
                    else:
                        if vr["status"] != "accepted":
                            conn.execute(
                                "UPDATE variants SET status='accepted'"
                                " WHERE hash=?", (h,))
                        conn.execute(
                            "UPDATE variants SET report=? WHERE hash=?",
                            (report_json, h))
                    if report_json:
                        n_report += 1
                    accepted = h
                else:
                    # no current translation: retire the old accepted row
                    if cur and cur["accepted"]:
                        conn.execute(
                            "UPDATE variants SET status='proposed'"
                            " WHERE hash=?", (cur["accepted"],))
                        n_demoted += 1
                    accepted = None

                conn.execute(
                    "INSERT INTO units(key,lang,accepted,status,stale_since,"
                    "en_source,state_ts) VALUES(?,?,?,?,?,?,?) "
                    "ON CONFLICT(key,lang) DO UPDATE SET "
                    "accepted=excluded.accepted, status=excluded.status,"
                    "stale_since=excluded.stale_since,"
                    "en_source=excluded.en_source, state_ts=excluded.state_ts",
                    (key, lang, accepted, status, stale_since, en_source, now))
                n_units += 1
                if status == "absent":
                    n_absent += 1

        # rebuild the derived FTS index for accepted + pending API proposals
        conn.execute("DELETE FROM search")
        conn.execute("""
            INSERT INTO search(unit, lang, txt, en, status, author)
            SELECT u.key, u.lang,
                   COALESCE(tl.body, ''),
                   COALESCE(te.body, ''),
                   'accepted',
                   NULL
            FROM units u
            LEFT JOIN variants vl ON vl.hash=u.accepted
            LEFT JOIN texts tl ON tl.hash=vl.text_hash
            LEFT JOIN variants ve ON ve.hash=(SELECT x.accepted FROM units x
                                              WHERE x.key=u.key AND x.lang='en')
            LEFT JOIN texts te ON te.hash=ve.text_hash
            WHERE u.lang='en' OR u.accepted IS NOT NULL""")
        conn.execute("""
            INSERT INTO search(unit, lang, txt, en, status, author)
            SELECT v.key, v.lang, COALESCE(t.body, ''),
                   COALESCE((SELECT te.body FROM variants ve
                             JOIN texts te ON te.hash=ve.text_hash
                             WHERE ve.hash=(SELECT x.accepted FROM units x
                                            WHERE x.key=v.key AND x.lang='en')), ''),
                   'pending', v.author
            FROM variants v JOIN texts t ON t.hash=v.text_hash
            WHERE v.status='proposed' AND v.source='api'""")
        conn.executemany(
            "INSERT INTO meta(key,value) VALUES(?,?) "
            "ON CONFLICT(key) DO UPDATE SET value=excluded.value",
            [("pinned_commit", commit), ("imported_at", str(now)),
             ("locale_count", str(len(locales))),
             ("key_count", str(len(en_values)))])
        if args.dry_run:
            conn.rollback()
            print("dry run complete - rolled back")
        else:
            conn.commit()
        print(f"locales: {len(targets)}, units refreshed: {n_units}, "
              f"text changes: {n_text_changed}, demoted: {n_demoted}, "
              f"absent: {n_absent}, reports: {n_report}, "
              f"preserved site-accepted: {n_preserved}"
              + (" (dry run)" if args.dry_run else ""))
    except BaseException:
        conn.rollback()
        conn.close()
        raise
    conn.close()


if __name__ == "__main__":
    main()
