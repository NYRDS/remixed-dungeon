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
             + the res xml, then a resolution pass for keys no text scan
             can see (entity conventions, string arrays; snap-843)
  widths     the font-metrics table (bd 3w6j.1 v1: pixel_font.ttf at size 9)

Run it on a full repo checkout (a git clone); the resulting DB is what gets
shipped to the site host - the host itself never needs the repo. Re-run with
--append for an incremental source sync (state diff only, no history).

Usage:
  python3 tools/l10n_site/build_db.py <repo> <db> [--history N] [--quiet]
  python3 tools/l10n_site/build_db.py <repo> --usage-only --out FILE.json.gz
      the usage index alone, gzipped, for /api/usage_sync (the live DB is
      never rebuilt - a rebuilt DB has no votes)
  python3 tools/l10n_site/build_db.py <repo> --usage-only \
      --sync-site https://l10n.nyrds.net --sync-token TOKEN
      build it and upload it in slices
"""

import argparse
import base64
import gzip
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
import font_widths      # noqa: E402
import text_metrics     # noqa: E402
import key_class        # noqa: E402

RES = "RemixedDungeon/src/main/res"
LOCALE_NAMES = {
    "en": "English", "ru": "Russian", "de": "German", "el": "Greek", "es": "Spanish",
    "fr": "French", "he": "Hebrew", "hu": "Hungarian", "in": "Indonesian",
    "it": "Italian", "ja": "Japanese", "ko": "Korean", "ms": "Malay", "nl": "Dutch",
    "pl": "Polish", "pt-rBR": "Portuguese (Brazil)", "tr": "Turkish", "uk": "Ukrainian",
    "vi": "Vietnamese", "zh-rCN": "Chinese (Simplified)", "zh-rTW": "Chinese (Traditional)",
    "ar": "Arabic",
    "az": "Azerbaijani", "ba": "Bashkir", "be": "Belarusian",
    "cs": "Czech", "es-rMX": "Spanish (Mexico)", "et": "Estonian",
    "fil": "Filipino", "hy": "Armenian", "la": "Latin",
    "nb": "Norwegian Bokmål", "pt-rPT": "Portuguese (Portugal)",
    "ro": "Romanian", "sr": "Serbian",
}

SCHEMA = """
PRAGMA journal_mode=WAL;
CREATE TABLE IF NOT EXISTS meta(key TEXT PRIMARY KEY, value TEXT);
CREATE TABLE IF NOT EXISTS locales(
  code TEXT PRIMARY KEY, dir TEXT, name TEXT, plural_categories TEXT);
CREATE TABLE IF NOT EXISTS keys(
  id TEXT PRIMARY KEY, family TEXT, surface TEXT,
  budget_limit REAL, budget_hard INT, budget_origin TEXT,
  base TEXT, notes TEXT, layout TEXT, surface_source TEXT,
  surface_confidence REAL, classification TEXT);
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
  created INT, last_seen INT, note TEXT, recovery_hash TEXT);
CREATE TABLE IF NOT EXISTS comments(
  id INTEGER PRIMARY KEY AUTOINCREMENT, ts INT, key TEXT, lang TEXT,
  author TEXT, body TEXT, deleted_ts INT, deleted_by TEXT);
CREATE TABLE IF NOT EXISTS usage(
  key TEXT, file TEXT, line INT, snippet TEXT, kind TEXT, ctx TEXT,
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
# How many lines either side of a call site the unit page shows (snap-843)
USAGE_CONTEXT = 2

USAGE_ROOTS = [("RemixedDungeon", "src", "main", "res"),
               ("RemixedDungeon", "src", "android", "res"),
               ("RemixedDungeon", "src")]

# a string literal that is CONCATENATED onto something: getEntityKind() +
# "_Name", kind .. "_Txt". The literal's suffix is the convention every
# entity of that family follows - the call site of keys the text scan
# cannot see (bd snap-843: 1293 of 2938 keys had no static call site)
CONCAT_LITERAL = re.compile(r"""(?:\+\s*|\.\.\s*)["']([A-Za-z_][A-Za-z0-9_]{2,})["']""")

# code that only READS strings to test them ranks below the game's own use
# of them: NlgSweep concatenates "_Name" four times, Char.name() once
NON_RUNTIME = re.compile(r"NlgSweep|/test/|Test[A-Z]|Sweep")


def _runtime_rank(rel):
    return (1 if NON_RUNTIME.search(rel) else 0, rel)



def _source_files(repo):
    """(rel path, lines) of every java/lua file plus the res xml OUTSIDE the
    values-* string tables - string_arrays.xml points at the indexed items
    (@string/Challenges_Names_0) and is the only place they are referenced."""
    out = []
    seen = set()
    for root in (os.path.join(repo, "RemixedDungeon", "src"),
                 os.path.join(repo, "scripts")):  # assets/scripts is a symlink here
        if not os.path.isdir(root):
            continue
        for dirpath, _, names in os.walk(root):
            for n in names:
                path = os.path.join(dirpath, n)
                if n.endswith(".json") and os.sep + "assets" + os.sep in path:
                    # the entity descriptors under the assets name strings
                    if os.path.getsize(path) > 200_000:
                        continue
                elif not n.endswith((".java", ".lua")):
                    if not (n.endswith(".xml") and os.sep + "res" + os.sep in path
                            and not os.path.basename(dirpath).startswith("values")):
                        continue
                real = os.path.realpath(path)
                if real in seen:
                    continue
                seen.add(real)
                try:
                    with open(path, encoding="utf-8", errors="replace") as f:
                        content = f.read()
                except OSError:
                    continue
                if len(content) > 2_000_000:
                    continue
                rel = os.path.relpath(path, repo)
                out.append((rel, content.split("\n")))
    return out


def _kind_sites(files, kind):
    """Where an entity kind is DEFINED or named: its own class/definition
    file, else the first lua/json files that name it as a quoted word. At
    most 4 (rel, line, snippet, kind) rows."""
    low = kind.lower()
    for rel, lines in files:
        if os.path.basename(rel).rsplit(".", 1)[0].lower() == low:
            return [(rel, 1, lines[0].strip()[:200] if lines else "", "definition")]
    return []


# a head is an entity kind, not a generic word: CharAction_Charm does not
# belong to Char - a kind name is a compound (CagedKobold, Bat is found by
# its own file in _kind_sites, never as a stripped head)
COMPOUND = re.compile(r"[a-z][A-Z]")
JSON_VALUE = re.compile(r""":\s*["']([A-Za-z][A-Za-z0-9_]*)["']""")


def resolve_unseen(keys, files):
    """Call sites of keys the exact-text scan cannot see (bd snap-843).

    Three conventions, tried per key:
      array       Key_N / Key_N_M: the game reads the array `Key`; every
                  reference to the base (R.array.Key, @string/Key_N in
                  string_arrays.xml) is a site of every item
      convention  <Kind><suffix> where something is concatenated with that
                  suffix literal (getEntityKind() + "_Name"): the concat
                  sites are the key's call sites, and the kind's definition
                  says WHICH entity this is
      definition  nothing above: the longest compound head of the key that
                  is a known kind names the owner; the row says so honestly
    Returns {key: [(rel, line, snippet, kind)]}.
    """
    wanted = set(keys)
    concat, json_sites = {}, {}
    for rel, lines in files:
        if rel.endswith(".xml"):
            continue
        for i, text in enumerate(lines, 1):
            for m in CONCAT_LITERAL.finditer(text):
                concat.setdefault(m.group(1), []).append((rel, i, text.strip()[:200]))
        if rel.endswith(".json"):
            # an entity descriptor that names this string: the mob/item
            # json under the assets (mobsDesc/X.json "name": "X_Name")
            for m in JSON_VALUE.finditer(text):
                if m.group(1) in wanted and m.group(1) not in json_sites:
                    json_sites[m.group(1)] = (rel, i, text.strip()[:200], "definition")
    # concat suffixes by length, longest first: _Name_Objective before _Name
    suffixes = sorted(concat, key=len, reverse=True)
    # runtime code first, and one site per file: two rows that say the
    # same thing are noise
    for suf in suffixes:
        seen_files, ranked = set(), []
        for site in sorted(concat[suf], key=lambda s: (_runtime_rank(s[0]), s[1])):
            if site[0] not in seen_files:
                seen_files.add(site[0])
                ranked.append(site)
        concat[suf] = ranked
    kind_cache = {}

    def sites_of(kind):
        if kind not in kind_cache:
            kind_cache[kind] = _kind_sites(files, kind)
        return kind_cache[kind]

    bases = {}
    for key in keys:
        m = re.match(r"^(.*)_(\d+(?:_\d+)*)$", key)
        if m:
            bases.setdefault(m.group(1), []).append(key)
    base_pattern = re.compile(
        "(?<![A-Za-z0-9_])(?:" + "|".join(re.escape(b) for b in sorted(bases, key=len, reverse=True)) +
        ")(?![A-Za-z0-9_])") if bases else None
    base_sites = {}
    if base_pattern:
        for rel, lines in files:
            for i, text in enumerate(lines, 1):
                for m in base_pattern.finditer(text):
                    base_sites.setdefault(m.group(0), []).append((rel, i, text.strip()[:200]))

    out = {}
    for key in keys:
        rows = []
        if key in json_sites:
            out[key] = [json_sites[key]]
            continue
        m = re.match(r"^(.*)_(\d+(?:_\d+)*)$", key)
        if m and m.group(1) in base_sites:
            for rel, i, snippet in base_sites[m.group(1)][:5]:
                rows.append((rel, i, snippet, "array"))
            out[key] = rows
            continue
        for suf in suffixes:
            if key.endswith(suf) and len(key) > len(suf):
                for rel, i, snippet in concat[suf][:2]:
                    rows.append((rel, i, snippet, "convention"))
                rows += sites_of(key[:-len(suf)])
                break
        if not rows:
            head = key
            while "_" in head:
                head = head[:head.rfind("_")]
                if not COMPOUND.search(head):
                    continue
                own = sites_of(head)
                if own:
                    rows = own
                    break
        if rows:
            out[key] = rows
    return out


def usage_rows(repo, all_keys):
    """The layer-1 call-site index (bd 3w6j.9) as rows
    (key, file, line, snippet, kind, ctx). ctx is JSON {b, a}: the lines
    either side of a direct site. Returns (rows, stats)."""
    files = _source_files(repo)
    ordered = sorted(all_keys, key=len, reverse=True)
    # longest keys first so Rat_Name_Gen wins over Rat_Name; word boundary
    # on both sides
    pattern = re.compile(
        "(?<![A-Za-z0-9_])(?:" + "|".join(re.escape(k) for k in ordered) +
        ")(?![A-Za-z0-9_])")
    found = set()
    rows = []
    for rel, lines in files:
        kind = ("lua" if rel.endswith(".lua") else "res" if rel.endswith(".xml")
                else "json" if rel.endswith(".json") else "java")
        is_json = rel.endswith(".json")
        for i, text in enumerate(lines, 1):
            long_line = len(text) > 4000
            if long_line and not is_json:
                continue
            seen_here = set()
            for m in pattern.finditer(text):
                key = m.group(0)
                if key in seen_here:
                    continue
                seen_here.add(key)
                found.add(key)
                if long_line:
                    # long one-line JSON (level descriptors): keep a snippet
                    # around the matched key instead of the line's first 200
                    # characters, and skip the surrounding-line context
                    snippet = text[max(0, m.start() - 80):m.end() + 80].strip()[:200]
                    ctx = None
                else:
                    b = [ln.strip()[:200] for ln in lines[max(0, i - 1 - USAGE_CONTEXT):i - 1]]
                    a = [ln.strip()[:200] for ln in lines[i:i + USAGE_CONTEXT]]
                    snippet = text.strip()[:200]
                    ctx = json.dumps({"b": b, "a": a})
                rows.append((key, rel, i, snippet, kind, ctx))
    unseen = [k for k in ordered if k not in found]
    resolved = resolve_unseen(unseen, files)
    for key in unseen:
        for rel, i, snippet, kind in resolved.get(key, []):
            rows.append((key, rel, i, snippet, kind, None))
    stats = {"direct": len(found), "resolved": len(resolved),
             "unresolved": len(unseen) - len(resolved)}
    return rows, stats


# ---------------------------------------------------------------- entity pictures
ASSETS = os.path.join("RemixedDungeon", "src", "main", "assets")
# lua item/spell defs give imageFile + a frame index into a 16x16 sheet
LUA_SHEET_CELL = 16
LUA_IMAGE = re.compile(r"""imageFile\s*=\s*["']([^"']+)["']""")
LUA_INDEX = re.compile(r"""\bimage\s*=\s*(\d+)""")


def _frame(sheet, fw, fh, index):
    """Frame `index` of a row-major grid, the way TextureFilm reads it."""
    cols = sheet.width // fw
    x, y = (index % cols) * fw, (index // cols) * fh
    return sheet.crop((x, y, x + fw, y + fh))


def _png_bytes(img):
    import io
    buf = io.BytesIO()
    img.save(buf, format="PNG")
    return base64.b64encode(buf.getvalue()).decode()


def entity_sprites(repo):
    """kind -> the picture a player sees for it (base64 PNG), where the
    assets state it outright (snap-3xa):
      spritesDesc/<Kind>.json  the idle frame of the sheet it names
      scripts/**/<Kind>.lua    imageFile + image (a 16x16 sheet cell)
    Java atlas items (image = ITEMS_SWORDS + an index) are not resolved
    here - they need a runtime render. Needs Pillow; without it: {}."""
    try:
        from PIL import Image
    except ImportError:
        return {}
    assets = os.path.join(repo, ASSETS)
    out = {}
    desc_dir = os.path.join(assets, "spritesDesc")
    for n in sorted(os.listdir(desc_dir)) if os.path.isdir(desc_dir) else []:
        if not n.endswith(".json"):
            continue
        try:
            with open(os.path.join(desc_dir, n), encoding="utf-8") as f:
                d = json.load(f)
            tex = os.path.join(assets, d["texture"])
            if not os.path.isfile(tex):
                continue
            with Image.open(tex) as sheet:
                sheet = sheet.convert("RGBA")
                frames = (d.get("idle") or {}).get("frames") or [0]
                out[n[:-5]] = _png_bytes(_frame(sheet, d["width"], d["height"], frames[0]))
        except Exception:
            continue
    for root in (os.path.join(repo, "scripts"),):
        for dirpath, _, names in os.walk(root):
            for n in names:
                if not n.endswith(".lua") or n[:-4] in out:
                    continue
                path = os.path.join(dirpath, n)
                try:
                    with open(path, encoding="utf-8", errors="replace") as f:
                        text = f.read()
                    m = LUA_IMAGE.search(text)
                    if not m:
                        continue
                    tex = os.path.join(assets, m.group(1))
                    if not os.path.isfile(tex):
                        continue
                    index = LUA_INDEX.search(text)
                    with Image.open(tex) as sheet:
                        sheet = sheet.convert("RGBA")
                        out[n[:-4]] = _png_bytes(_frame(
                            sheet, LUA_SHEET_CELL, LUA_SHEET_CELL,
                            int(index.group(1)) if index else 0))
                except Exception:
                    continue
    return out


def usage_payload(repo, all_keys=None):
    """The usage index of a checkout as the /api/usage_sync payload dict."""
    rows, stats = usage_rows(repo, all_keys or key_names(repo))
    return {"commit": published_commit(repo), "stats": stats, "rows": rows,
            "sprites": entity_sprites(repo)}


def published_commit(repo):
    """The commit source links point at - one that exists on the remote.
    A checkout ahead of its remote (or rebased since) has hashes GitHub
    does not know: every link would 404. Then the newest published
    ancestor is used, with a warning; the lines may lag the checkout."""
    def git(*a):
        return subprocess.run(["git", "-C", repo, *a], capture_output=True, text=True)
    head = git("rev-parse", "HEAD").stdout.strip()
    for ref in ("@{upstream}", "origin/master", "origin/main"):
        r = git("rev-parse", "--verify", "-q", ref)
        remote = r.stdout.strip()
        if remote and git("merge-base", "--is-ancestor", "HEAD", remote).returncode == 0:
            return head
        if remote and git("merge-base", "--is-ancestor", remote, "HEAD").returncode == 0:
            print(f"warning: HEAD {head[:10]} is not on {ref}; source links "
                  f"point at {remote[:10]} - push and resync", file=sys.stderr)
            return remote
    return head


# one request line carries ~50 KB: a slice stays under this gzipped
SYNC_SLICE_GZ = 40_000


def usage_slices(payload):
    """The payload as /api/usage_sync slices, split by key: rows of one key
    always travel together (a slice replaces each key it carries whole)."""
    by_key = {}
    for r in payload["rows"]:
        by_key.setdefault(r[0], []).append(r)

    slices = []
    keys = sorted(by_key)
    # a key's rows are ~4x their size once gzipped
    batches, cur, cur_size = [], [], 0
    for k in keys:
        n = len(json.dumps(by_key[k])) // 4
        if cur and cur_size + n > SYNC_SLICE_GZ:
            batches.append(cur)
            cur, cur_size = [], 0
        cur.append(k)
        cur_size += n
    if cur:
        batches.append(cur)
    for keys_ in batches:
        slices.append({"rows": [r for k in keys_ for r in by_key[k]], "sprites": {}})
    sprites = payload.get("sprites") or {}
    names = sorted(sprites)
    for i in range(0, len(names), 60):
        slices.append({"rows": [], "sprites": {k: sprites[k] for k in names[i:i + 60]}})
    for i, sl in enumerate(slices):
        sl.update({"commit": payload["commit"], "stats": payload["stats"],
                   "full": i == 0, "last": i == len(slices) - 1})
    return slices


def upload_usage(payload, site, token, timeout=120):
    """POST (as a GET, the site's write convention) the slices one by one.
    Returns (ok, lines)."""
    import base64
    import urllib.error
    import urllib.parse
    import urllib.request
    opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
    lines, ok = [], True
    for i, sl in enumerate(usage_slices(payload), 1):
        url = site.rstrip("/") + "/api/usage_sync?payload=" + urllib.parse.quote(
            base64.b64encode(gzip.compress(json.dumps(sl).encode("utf-8"))).decode(),
            safe="") + (f"&token={urllib.parse.quote(token)}" if token else "")
        try:
            with opener.open(url, timeout=timeout) as r:
                body = json.loads(r.read().decode("utf-8"))
                lines.append(f"slice {i}: {body.get('rows', 0)} rows, "
                             f"{body.get('sprites', 0)} sprites")
        except urllib.error.HTTPError as e:
            lines.append(f"slice {i}: HTTP {e.code} {e.read().decode('utf-8', 'replace')[:200]}")
            ok = False
            break
        except Exception as e:
            lines.append(f"slice {i}: {e}")
            ok = False
            break
    return ok, lines


def key_names(repo):
    """Every key of the checkout's default string table."""
    values = parse_strings_xml(os.path.join(repo, RES, "values", "strings_all.xml"))
    return list(values)


def build_usage(conn, repo, all_keys):
    """One pass over the sources: key -> call sites (bd 3w6j.9 layer 1)."""
    rows, stats = usage_rows(repo, all_keys)
    conn.executemany("INSERT OR REPLACE INTO usage VALUES(?,?,?,?,?,?)", rows)
    return len(rows), stats


# ---------------------------------------------------------------- main build
def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("repo")
    ap.add_argument("db", nargs="?", default="")
    ap.add_argument("--history", type=int, default=20,
                    help="max revisions kept per unit from git history")
    ap.add_argument("--no-usage", action="store_true")
    ap.add_argument("--no-metrics", action="store_true",
                    help="skip the measured text metrics (text_metrics_data/)")
    ap.add_argument("--seeds", default=SEED_IDENTITIES,
                    help="identities seeds json (name -> standing/token_hash/note)")
    ap.add_argument("--quiet", action="store_true")
    ap.add_argument("--usage-only", action="store_true",
                    help="no DB: write the usage index to --out instead "
                         "(the /api/usage_sync payload)")
    ap.add_argument("--out", default="", help="with --usage-only: the "
                    "gzipped json to write")
    ap.add_argument("--sync-site", default="", help="with --usage-only: also "
                    "upload the index to this site, in slices")
    ap.add_argument("--sync-token", default="", help="a maintainer token "
                    "for --sync-site")
    args = ap.parse_args()

    if args.usage_only:
        payload = usage_payload(args.repo)
        with gzip.open(args.out or "usage.json.gz", "wt", encoding="utf-8") as f:
            json.dump(payload, f)
        print("usage: %d rows, %d sprites, %s -> %s" % (
            len(payload["rows"]), len(payload.get("sprites") or {}),
            payload["stats"], args.out or "usage.json.gz"))
        if args.sync_site:
            ok, lines = upload_usage(payload, args.sync_site, args.sync_token)
            print("\n".join(lines))
            if not ok:
                sys.exit(1)
        return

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
    # D4/D5: git-imported JSON-escaped text and pasted string terminators
    # are normalized on import; the exporter writes the cleaned accepted
    # state back to git on the next export.
    for _lang in values:
        values[_lang] = {k: checks.normalize_import_text(v)
                         for k, v in values[_lang].items()}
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
        conn.execute(
            "INSERT INTO keys(id,family,surface,budget_limit,budget_hard,"
            "budget_origin,base,notes) VALUES(?,?,?,?,?,?,?,?)",
            (key, family, surface, limit, 1 if hard else 0, origin,
             base, nlg_keys.FAMILY_HELP.get(family, "")))
    # NLG keys some locales carry without English listing them: agreement
    # variants (the base sentence serves every subject) and stored forms
    # (English carries no stored forms; the localized <Kind>_Name is the
    # source). Give them a keys row so the site can resolve their base
    # source and show them in queues, stats and unit pages.
    seen_keys = set(en_values)
    for _lang, vals in values.items():
        if _lang == "en":
            continue
        for key in vals:
            if key in seen_keys:
                continue
            family = nlg_keys.classify(key, en_values)
            if family == "agreement_variant":
                base = nlg_keys.agreement_base(key)
                en_ref = en_values.get(base, "")
            elif family == "stored_form":
                m_sf = nlg_keys.STORED_FORM.match(key)
                base = m_sf.group("kind") + "_Name" if m_sf else None
                en_ref = en_values.get(base or "", "")
            else:
                continue
            surface, limit, hard, origin = checks.budget_for(
                key, en_ref, declared_budget_of(declared.get(key)))
            conn.execute(
                "INSERT OR IGNORE INTO keys(id,family,surface,budget_limit,"
                "budget_hard,budget_origin,base,notes) VALUES(?,?,?,?,?,?,?,?)",
                (key, family, surface, limit, 1 if hard else 0, origin, base,
                 nlg_keys.FAMILY_HELP.get(family, "")))
            seen_keys.add(key)
    q(f"keys: {len(seen_keys)}")

    # ---- char widths ----
    widths = font_widths.build_font_widths(args.repo)
    conn.executemany("INSERT INTO char_widths VALUES(?,?)", sorted(widths.items()))
    q(f"char widths: {len(widths)}")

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
    report_jobs = []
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
                # Run the submit-tier validator after the measured text
                # metrics are loaded (below): the width findings must use
                # the same canonical width model as the live site (qa
                # round 20: stale budget ghosts came from an estimate-only
                # report). Clean values keep report NULL to keep the DB
                # small; findings land on the accepted variant and feed
                # /api/quality + the maintainer review page.
                if fam not in ("alias", "plural_family", "legacy_array") \
                        and not (lang != "en" and fam == "gender_token"):
                    report_jobs.append((h, lang, key, text, fam))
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
        for key in seen_keys:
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

    # Every unit's source is the EN accepted variant hash it translates:
    # an agreement variant's source is its base key's EN revision (English
    # has no variant row of its own). Nothing is stale at import (the state
    # was consistent at the pinned commit); a later source sync that changes
    # EN marks its translations stale (see site.py source_sync, bd 3w6j.3).
    conn.execute(
        "UPDATE units SET en_source=("
        "SELECT u2.accepted FROM units u2 WHERE u2.lang='en' AND u2.key="
        " CASE WHEN EXISTS(SELECT 1 FROM keys k WHERE k.id=units.key"
        "                  AND k.family='agreement_variant')"
        " THEN COALESCE((SELECT k.base FROM keys k WHERE k.id=units.key),"
        "               units.key)"
        " ELSE units.key END) WHERE lang!='en'")

    # ---- usage index ----
    if not args.no_usage:
        hits, stats = build_usage(conn, args.repo, list(en_values))
        q(f"usage: {hits} call sites " + ", ".join(f"{v} {k}" for k, v in stats.items()))

    # ---- identities: seeds (maintainers + agents) are vetted ----
    if os.path.exists(args.seeds):
        with open(args.seeds, encoding="utf-8") as f:
            seeds = json.load(f)
        for name, s in seeds.get("identities", {}).items():
            conn.execute(
                "INSERT OR REPLACE INTO identities(name,token,standing,created,"
                "last_seen,note,recovery_hash) VALUES(?,?,?,?,?,?,?)",
                (name, s.get("token_hash", ""), s.get("standing", "pending"),
                 t, t, s.get("note", ""), s.get("recovery_hash", "")))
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

    # ---- evidence-based classification of every key ----
    class_counts = key_class.apply(conn, DECLARED_BUDGETS)
    q("classification: " + ", ".join(
        f"{k}={v}" for k, v in sorted(class_counts.items())
        if not k.startswith(("surface:", "layout:"))))

    # ---- validation reports (canonical width model) ----
    imp_width_fn = text_metrics.make_db_width_fn(conn)
    n_rep = 0
    for h, lang, key, text, fam in report_jobs:
        mode = ("stored_form" if fam == "stored_form" else
                "agreement" if fam == "agreement_variant" else None)
        budget_decl = declared_budget_of(declared.get(key))
        if budget_decl is None:
            budget_decl = key_class.stored_budget(conn, key)
        try:
            rep_imp = checks.check_candidate(
                lang, key, text, en_values, values[lang],
                width_fn=imp_width_fn,
                declared_budget=budget_decl,
                mode=mode)
        except Exception as e:  # noqa: BLE001
            print(f"warning: validator failed on {lang}/{key}: {e}",
                  file=sys.stderr)
            continue
        if rep_imp.errors or rep_imp.warnings:
            conn.execute(
                "UPDATE variants SET report=? WHERE hash=?",
                (json.dumps(rep_imp.to_json(), ensure_ascii=False), h))
            n_rep += 1
    q(f"validation reports: {n_rep}")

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
