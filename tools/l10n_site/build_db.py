#!/usr/bin/env python3
"""The l10n site importer + DB builder (bd 3w6j.6, parts of 3w6j.1/.3/.9).

Builds the SQLite database the site serves:

  state      every values-*/strings_all.xml entry of the 22 locales, as the
             initial accepted variant of its unit
  history    per-key revisions rebuilt from `git log -p` of the strings files
             (author, date, commit kept; bd 3w6j.6)
  families   nlg_keys.classify per key + the derived budget of its surface
             (bd 3w6j.1 v1: derived limits; declared overrides in budgets.json)
  usage      the layer-1 call-site index (bd 3w6j.9): one pass over java/lua
  widths     the font-metrics table (bd 3w6j.1 v1: pixel_font.ttf at size 9)

Run it on a full repo checkout (a git clone); the resulting DB is what gets
shipped to the site host - the host itself never needs the repo. Re-run with
--append for an incremental source sync (state diff only, no history).

Usage:
  python3 tools/l10n_site/build_db.py <repo> <db> [--history N] [--quiet]
"""

import argparse
import hashlib
import json
import os
import re
import subprocess
import sys
import time
import xml.etree.ElementTree as ET

HERE = os.path.dirname(os.path.abspath(__file__))
TOOLS = os.path.dirname(HERE)
sys.path.insert(0, TOOLS)
sys.path.insert(0, HERE)

import nlg_keys          # noqa: E402
import checks            # noqa: E402
import font_widths       # noqa: E402
import text_metrics     # noqa: E402

RES = "RemixedDungeon/src/main/res"
LOCALE_NAMES = {
    "en": "English", "ru": "Russian", "de": "German", "el": "Greek", "es": "Spanish",
    "fr": "French", "he": "Hebrew", "hu": "Hungarian", "in": "Indonesian",
    "it": "Italian", "ja": "Japanese", "ko": "Korean", "ms": "Malay", "nl": "Dutch",
    "pl": "Polish", "pt-rBR": "Portuguese (Brazil)", "tr": "Turkish", "uk": "Ukrainian",
    "vi": "Vietnamese", "zh-rCN": "Chinese (Simplified)", "zh-rTW": "Chinese (Traditional)",
    "ar": "Arabic",
}

SCHEMA = """
PRAGMA journal_mode=WAL;
CREATE TABLE IF NOT EXISTS meta(key TEXT PRIMARY KEY, value TEXT);
CREATE TABLE IF NOT EXISTS locales(
  code TEXT PRIMARY KEY, dir TEXT, name TEXT, plural_categories TEXT);
CREATE TABLE IF NOT EXISTS keys(
  id TEXT PRIMARY KEY, family TEXT, surface TEXT,
  budget_limit REAL, budget_hard INT, budget_origin TEXT,
  base TEXT, notes TEXT);
CREATE TABLE IF NOT EXISTS texts(hash TEXT PRIMARY KEY, body TEXT);
CREATE TABLE IF NOT EXISTS variants(
  hash TEXT PRIMARY KEY, lang TEXT, key TEXT,
  author TEXT, ts INT, parent TEXT, ref_lang TEXT,
  report TEXT, source TEXT, git_commit TEXT, git_seq INT, status TEXT,
  text_hash TEXT);
CREATE INDEX IF NOT EXISTS variants_unit ON variants(lang, key, ts);
CREATE INDEX IF NOT EXISTS variants_key ON variants(key);
CREATE UNIQUE INDEX IF NOT EXISTS variants_accepted ON variants(lang, key) WHERE status='accepted';
CREATE TABLE IF NOT EXISTS units(
  key TEXT, lang TEXT, accepted TEXT, status TEXT,
  stale_since INT, en_source TEXT, state_ts INT, PRIMARY KEY(key, lang));
CREATE INDEX IF NOT EXISTS units_status ON units(lang, status);
CREATE INDEX IF NOT EXISTS units_accepted ON units(accepted);
CREATE TABLE IF NOT EXISTS votes(
  unit_key TEXT, unit_lang TEXT, variant TEXT, identity TEXT, dir INT, ts INT,
  PRIMARY KEY(identity, variant));
CREATE INDEX IF NOT EXISTS votes_variant ON votes(variant);
CREATE TABLE IF NOT EXISTS events(
  id INTEGER PRIMARY KEY AUTOINCREMENT, ts INT, kind TEXT,
  key TEXT, lang TEXT, actor TEXT, data TEXT, addressee TEXT);
CREATE INDEX IF NOT EXISTS events_addressee ON events(addressee, id);
CREATE TABLE IF NOT EXISTS karma_ledger(
  id INTEGER PRIMARY KEY AUTOINCREMENT, ts INT, identity TEXT, delta INT,
  cause TEXT, variant TEXT, key TEXT, lang TEXT);
CREATE TABLE IF NOT EXISTS identities(
  name TEXT PRIMARY KEY, token TEXT, standing TEXT,
  created INT, last_seen INT, note TEXT);
CREATE TABLE IF NOT EXISTS comments(
  id INTEGER PRIMARY KEY AUTOINCREMENT, ts INT, key TEXT, lang TEXT,
  author TEXT, body TEXT, deleted_ts INT, deleted_by TEXT);
CREATE TABLE IF NOT EXISTS usage(
  key TEXT, file TEXT, line INT, snippet TEXT, kind TEXT,
  PRIMARY KEY(key, file, line)) WITHOUT ROWID;
CREATE TABLE IF NOT EXISTS char_widths(cp INTEGER PRIMARY KEY, px REAL);
CREATE TABLE IF NOT EXISTS request_ids(
  request_id TEXT PRIMARY KEY, identity TEXT, response TEXT, ts INT);
CREATE TABLE IF NOT EXISTS spell_queue(
  variant TEXT PRIMARY KEY, state TEXT, findings TEXT, ts INT);
CREATE TABLE IF NOT EXISTS glossary(
  term TEXT, lang TEXT, definition TEXT, PRIMARY KEY(term, lang));
CREATE VIRTUAL TABLE IF NOT EXISTS search USING fts5(
  unit, lang UNINDEXED, txt, en, status UNINDEXED, author UNINDEXED);
"""

DECLARED_BUDGETS = os.path.join(HERE, "budgets.json")
SEED_IDENTITIES = os.path.join(HERE, "seeds.json")


def sha(text):
    return hashlib.sha256(text.encode("utf-8")).hexdigest()[:16]


def vid(lang, key, text):
    """A variant id - content AND unit addressed (the same text of a
    different unit is a different variant)."""
    return hashlib.sha256(
        (lang + "\x00" + key + "\x00" + text).encode("utf-8")).hexdigest()[:20]


def now():
    return int(time.time())


def parse_strings_xml(path):
    """{name: value} of one strings_all.xml; None entries kept as ''."""
    root = ET.parse(path).getroot()
    out = {}
    for e in root.findall("string"):
        name = e.get("name")
        if name:
            out[name] = e.text or ""
    return out


def locale_dirs(repo):
    res = os.path.join(repo, RES)
    dirs = []
    for d in sorted(os.listdir(res)):
        if d == "values":
            dirs.append(("en", d))
        elif d.startswith("values-") and os.path.isfile(
                os.path.join(res, d, "strings_all.xml")):
            dirs.append((nlg_keys.lang_of(d), d))
    return dirs


# ---------------------------------------------------------------- git history
GIT_LINE_RE = re.compile(r"^@@ -\d+(?:,\d+)? \+(?:\d+)(?:,\d+)? @@")
ENTRY_RE = re.compile(r'^\+(?:\s*)<string name="([^"]+)">(.*?)</string>\s*$', re.S)
OLD_RE = re.compile(r'^-(?:\s*)<string name="([^"]+)">(.*?)</string>\s*$', re.S)


def git_history(repo, rel_path, max_depth):
    """[(commit, ts, author, {key: (old, new)})...] oldest first, streaming."""
    proc = subprocess.Popen(
        ["git", "-C", repo, "log", "--reverse", "-p",
         "--format=\x01%H\x02%at\x03%an", "--", rel_path],
        stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True,
        encoding="utf-8", errors="replace", bufsize=1 << 20)
    commits = []
    cur = None
    for line in proc.stdout:
        if line.startswith("\x01"):
            if cur and cur["entries"]:
                commits.append(cur)
            m = re.match(r"\x01([0-9a-f]+)\x02(\d+)\x03(.*)", line.strip())
            cur = {"commit": m.group(1), "ts": int(m.group(2)),
                   "author": m.group(3).strip(), "entries": {}}
        elif cur is None:
            continue
        elif line.startswith("+") and "<string" in line:
            m = ENTRY_RE.match(line.rstrip("\n"))
            if m:
                prev = cur["entries"].get(m.group(1), (None, None))[1]
                cur["entries"][m.group(1)] = (prev, m.group(2))
        elif line.startswith("-") and "<string" in line:
            m = OLD_RE.match(line.rstrip("\n"))
            if m and m.group(1) not in cur["entries"]:
                cur["entries"][m.group(1)] = (m.group(2), None)
    if cur and cur["entries"]:
        commits.append(cur)
    proc.stdout.close()
    proc.wait()
    return commits


# ---------------------------------------------------------------- usage index
def build_usage(conn, repo, all_keys):
    """One pass over java/lua sources: key -> call sites (bd 3w6j.9 layer 1)."""
    roots = [os.path.join(repo, "RemixedDungeon", "src"),
             os.path.join(repo, "scripts")]  # assets/scripts is a symlink here
    files = []
    for root in roots:
        if not os.path.isdir(root):
            continue
        for dirpath, _, names in os.walk(root):
            for n in names:
                if n.endswith((".java", ".lua")):
                    files.append(os.path.join(dirpath, n))
    # the exact-match alternation: longest keys first so Rat_Name_Gen wins
    # over Rat_Name; word boundary on both sides
    ordered = sorted(all_keys, key=len, reverse=True)
    pattern = re.compile(
        "(?<![A-Za-z0-9_])(?:" + "|".join(re.escape(k) for k in ordered) +
        ")(?![A-Za-z0-9_])")
    hit_count = 0
    for path in files:
        try:
            with open(path, encoding="utf-8", errors="replace") as f:
                content = f.read()
        except OSError:
            continue
        rel = os.path.relpath(path, repo)
        if len(content) > 2_000_000:
            continue
        for m in pattern.finditer(content):
            key = m.group(0)
            line = content.count("\n", 0, m.start()) + 1
            ls = content.rfind("\n", 0, m.start()) + 1
            le = content.find("\n", m.end())
            snippet = content[ls:le if le != -1 else len(content)].strip()[:200]
            kind = "lua" if path.endswith(".lua") else "java"
            conn.execute("INSERT OR REPLACE INTO usage VALUES(?,?,?,?,?)",
                         (key, rel, line, snippet, kind))
            hit_count += 1
    return hit_count, len(files)


# ---------------------------------------------------------------- main build
def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("repo")
    ap.add_argument("db")
    ap.add_argument("--history", type=int, default=20,
                    help="max revisions kept per unit from git history")
    ap.add_argument("--no-usage", action="store_true")
    ap.add_argument("--no-metrics", action="store_true",
                    help="skip the measured text metrics (text_metrics_data/)")
    ap.add_argument("--seeds", default=SEED_IDENTITIES,
                    help="identities seeds json (name -> standing/token_hash/note)")
    ap.add_argument("--quiet", action="store_true")
    args = ap.parse_args()

    import sqlite3
    if os.path.exists(args.db):
        os.remove(args.db)
    conn = sqlite3.connect(args.db)
    conn.executescript(SCHEMA)
    conn.execute("PRAGMA synchronous=OFF")

    q = (lambda *a, **k: None) if args.quiet else print

    dirs = locale_dirs(args.repo)
    q(f"locales: {len(dirs)}")

    values = {lang: parse_strings_xml(os.path.join(args.repo, RES, d, "strings_all.xml"))
              for lang, d in dirs}
    en_values = values["en"]

    commit = subprocess.run(["git", "-C", args.repo, "rev-parse", "HEAD"],
                            capture_output=True, text=True).stdout.strip()

    declared = {}
    if os.path.exists(DECLARED_BUDGETS):
        with open(DECLARED_BUDGETS, encoding="utf-8") as f:
            declared = json.load(f).get("budgets", {})

    def declared_budget_of(entry):
        """[limit, hard] (the original shape) or {surface, limit, hard}
        (bd rfm2: a surface override) -> the triple budget_for accepts."""
        if entry is None:
            return None
        if isinstance(entry, dict):
            return (entry.get("surface"), entry.get("limit"),
                    bool(entry.get("hard")))
        return tuple(entry)

    # ---- locales ----
    for lang, d in dirs:
        cats = sorted(nlg_keys.locale_categories(lang))
        conn.execute("INSERT INTO locales VALUES(?,?,?,?)",
                     (lang, d, LOCALE_NAMES.get(lang, lang), json.dumps(cats)))

    # ---- keys + families + budgets ----
    for key in en_values:
        family = nlg_keys.classify(key, en_values)
        surface, limit, hard, origin = checks.budget_for(
            key, en_values[key], declared_budget_of(declared.get(key)))
        base = None
        if family == "agreement_variant":
            base = nlg_keys.agreement_base(key)
        elif family == "stored_form":
            # the base of a stored form is the kind's nominative key, not the
            # bare kind (bd walh.7: /api/unit resolves base_text through it)
            base = nlg_keys.STORED_FORM.match(key).group("kind") + "_Name"
        conn.execute("INSERT INTO keys VALUES(?,?,?,?,?,?,?,?)",
                     (key, family, surface, limit, 1 if hard else 0, origin,
                      base, nlg_keys.FAMILY_HELP.get(family, "")))
    q(f"keys: {len(en_values)}")

    # ---- char widths ----
    widths = font_widths.build_font_widths(args.repo)
    conn.executemany("INSERT INTO char_widths VALUES(?,?)", sorted(widths.items()))
    q(f"char widths: {len(widths)}")

    def width_fn(text):
        return round(sum(widths.get(ord(c), 0) for c in (text or "")), 1)

    # ---- state -> variants + units ----
    # git history first (old -> new), so the current state lands last and
    # becomes the accepted variant; import history only for locales whose
    # file carries it (en included)
    hist_counts = {}
    for lang, d in dirs:
        rel = f"{RES}/{d}/strings_all.xml"
        commits = git_history(args.repo, rel, args.history)
        # per unit: the last `--history` revisions
        per_unit = {}
        for seq, c in enumerate(commits):
            for key, (old, new) in c["entries"].items():
                if key not in en_values and lang == "en":
                    pass
                lst = per_unit.setdefault(key, [])
                lst.append((c["commit"], c["ts"], c["author"], new))
        for key, revs in per_unit.items():
            revs = revs[-args.history:]
            prev_hash = None
            for gc, gts, author, text in revs:
                if text is None:
                    continue  # a deletion line without its insertion partner
                h = vid(lang, key, text)
                conn.execute("INSERT OR IGNORE INTO texts VALUES(?,?)",
                             (sha(text), text))
                # one variant per distinct text: skip repeats of the same body
                already = conn.execute(
                    "SELECT 1 FROM variants WHERE hash=?", (h,)).fetchone()
                if already:
                    prev_hash = h
                    continue
                conn.execute(
                    "INSERT INTO variants VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    (h, lang, key, author, gts, prev_hash, None, None,
                     "git", gc, 0, "proposed", sha(text)))
                prev_hash = h
            hist_counts[lang] = hist_counts.get(lang, 0) + 1
        q(f"  {lang}: {len(commits)} commits, {len(per_unit)} keys with history")

    # current state: the accepted variant of every unit
    t = now()
    for lang, d in dirs:
        cats = set(json.loads(conn.execute(
            "SELECT plural_categories FROM locales WHERE code=?",
            (lang,)).fetchone()[0]))
        for key, text in values[lang].items():
            fam = nlg_keys.classify(key, en_values)
            if lang != "en" and fam in ("gender_token", "legacy_array", "plural_family"):
                status = "generated"
            elif lang != "en" and not text and fam == "agreement_variant" \
                    and not nlg_keys.applicable(lang, key):
                # the locale's grammar cannot carry the variant shape - the
                # base covers it; not work (bd walh.4, Mike ruling 2026-12-26)
                status = "covered"
            elif lang != "en" and not text and fam == "stored_form" \
                    and not nlg_keys.carries_role(lang, key):
                # the language does not change the name in this role
                # (nlg_keys.ROLE_PROFILE) - the name covers it; not work
                status = "covered"
            else:
                status = "accepted" if text else "missing"
            h = vid(lang, key, text) if text else None
            if text:
                conn.execute("INSERT OR IGNORE INTO texts VALUES(?,?)",
                             (sha(text), text))
                cur = conn.execute(
                    "SELECT author, ts, git_commit FROM variants WHERE hash=? "
                    "AND lang=? AND key=?", (h, lang, key)).fetchone()
                if cur:
                    author, gts, gc = cur
                else:
                    author, gts, gc = "(initial import)", t, commit
                conn.execute(
                    "INSERT OR REPLACE INTO variants VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    (h, lang, key, author, gts or t, None, None, None,
                     "git" if cur else "import", gc, 0, "accepted", sha(text)))
            en_source = sha(en_values.get(key, ""))
            conn.execute(
                "INSERT OR REPLACE INTO units VALUES(?,?,?,?,?,?,?)",
                (key, lang, h if text else None, status, None,
                 en_source if text else None, t))
    # units for keys a locale does not carry at all
    for lang, d in dirs:
        if lang == "en":
            continue
        have = set(values[lang])
        for key in en_values:
            if key not in have:
                fam = nlg_keys.classify(key, en_values)
                if fam in ("gender_token", "legacy_array", "plural_family"):
                    status = "generated"
                elif fam == "agreement_variant" \
                        and not nlg_keys.applicable(lang, key):
                    status = "covered"   # bd walh.4: the base covers it
                elif fam == "stored_form" \
                        and not nlg_keys.carries_role(lang, key):
                    status = "covered"   # the role profile: the name covers it
                else:
                    status = "missing"
                conn.execute(
                    "INSERT OR REPLACE INTO units VALUES(?,?,?,?,?,?,?)",
                    (key, lang, None, status, None,
                     vid("en", key, en_values[key]), t))

    # every unit's source is the EN accepted variant hash it translates.
    # Nothing is stale at import (the state was consistent at the pinned
    # commit); a later source sync that changes EN marks its translations
    # stale (see site.py source_sync, bd 3w6j.3).
    conn.execute(
        "UPDATE units SET en_source=(SELECT u2.accepted FROM units u2 "
        "WHERE u2.key=units.key AND u2.lang='en') WHERE lang!='en'")

    # ---- usage index ----
    if not args.no_usage:
        hits, nfiles = build_usage(conn, args.repo, list(en_values))
        q(f"usage: {hits} call sites in {nfiles} files")

    # ---- identities: seeds (maintainers + agents) are vetted ----
    if os.path.exists(args.seeds):
        with open(args.seeds, encoding="utf-8") as f:
            seeds = json.load(f)
        for name, s in seeds.get("identities", {}).items():
            conn.execute("INSERT OR REPLACE INTO identities VALUES(?,?,?,?,?,?)",
                         (name, s.get("token_hash", ""), s.get("standing", "pending"),
                          t, t, s.get("note", "")))
        q(f"seed identities: {len(seeds.get('identities', {}))}")
        maintainers = seeds.get("maintainers",
                                [n for n, s_ in seeds.get("identities", {}).items()
                                 if "maintainer" in s_.get("note", "")])
        conn.execute("INSERT INTO meta VALUES('maintainers', ?)",
                     (",".join(maintainers),))

    # ---- search index (SQLite FTS over keys, EN text, locale text and the
    # pending proposals - bd walh.3/T5: fresh work must be findable) ----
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
        WHERE v.status='proposed'""")
    q(f"search rows: {conn.execute('SELECT count(*) FROM search').fetchone()[0]}")

    # ---- measured text metrics (text_metrics.py): the game's own widths and
    # the live-control budgets collected by collect_text_metrics.py. The raw
    # data is committed next to the code, so a rebuild keeps it; a rebuild
    # without the data dir simply leaves the tables out
    if not args.no_metrics and os.path.isdir(text_metrics.DATA_DIR):
        conn.commit()
        counts = text_metrics.import_into(conn)
        q(f"measured: {counts}")

    # ---- meta ----
    conn.executemany("INSERT INTO meta VALUES(?,?)", [
        ("schema", "1"), ("pinned_commit", commit),
        ("imported_at", str(t)), ("locale_count", str(len(dirs))),
        ("key_count", str(len(en_values))),
    ])
    conn.commit()

    n_units = conn.execute("SELECT count(*) FROM units").fetchone()[0]
    n_var = conn.execute("SELECT count(*) FROM variants").fetchone()[0]
    size = os.path.getsize(args.db) / 1e6
    q(f"units: {n_units}, variants: {n_var}, db {size:.1f} MB")
    conn.close()


if __name__ == "__main__":
    main()
