#!/usr/bin/env python3
"""The Remixed Dungeon l10n collaboration site (bd 3w6j).

One Python file in the flatboard lineage: stdlib only, SQLite (WAL, one
connection per thread), no client JS - server-rendered HTML that is complete
without scripts. The site is the source of truth for the accepted
translations of RemixedDungeon/src/main/res/values-*/strings_all.xml; git
receives the accepted state through the exporter (exporter.py), the l10n
loops write through the GET-friendly API with request_id idempotency.

Design: docs/l10n-site-design.md (Mike's decisions of 2026-12-25). The rules
the site enforces live in tools/l10n_site/checks.py; the runtime NLG data
model in docs/nlg-language-aware-text.md.

Run:
    python3 site.py --host 127.0.0.1 --port 8585 --db /var/lib/l10n/l10n.db
                    [--trust-proxy] [--path-prefix /l10n] [--dev]

Agent contract: /llms.txt, /AGENTS.md, /openapi.json, /agent-card.json;
the one POST door is /mcp (JSON-RPC).
"""

import argparse
import base64
import gzip
import hashlib
import html
import json
import math
import os
import re
import sqlite3
import sys
import threading
import time
import traceback
import unicodedata
import urllib.parse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

# the pinned tools snapshot sits beside this file: <dir>/tools/nlg_keys.py
# and <dir>/tools/l10n_site/checks.py (a repo checkout has the same shape
# with <repo>/tools/ in place of <dir>/tools/)
_HERE = os.path.dirname(os.path.abspath(__file__))
_TOOLS = os.path.join(_HERE, "tools")
if not os.path.isdir(_TOOLS):  # running inside a repo checkout
    _TOOLS = os.path.dirname(_HERE)
sys.path.insert(0, _HERE)
sys.path.insert(0, _TOOLS)
sys.path.insert(0, os.path.join(_TOOLS, "l10n_site"))

import nlg_keys  # noqa: E402
import checks    # noqa: E402
import text_metrics  # noqa: E402
import key_class  # noqa: E402

VERSION = "0.2.5"
PAGE_SIZE = 50
# mobile quick-translate queue: short plain strings only, no slots/placeholders
QUICK_MAX_EN = 80
DB_TIMEOUT = 30.0

# the acceptance numbers (docs/l10n-site-design.md, Open points: first
# guesses, to be tuned on real traffic)
CHALLENGE_THRESHOLD = 2        # score needed, from >= 2 distinct identities
CHALLENGE_QUIET_H = 48         # hours without a downvote before it lands
DISPUTE_DAYS = 7               # contested -> accepted again after this
KARMA_GAIN = {"plain": 1, "printf": 2, "template": 2, "stored_form": 3,
              "agreement_variant": 3, "plural_family": 0, "legacy_array": 0,
              "gender_token": 0}
EN_SUGGESTION_GAIN = 1
VANDALISM_COST = 10

RATE_LIMITS = {          # per identity (or ip), per hour
    "propose": 30, "propose_dry": 300, "vote": 120, "comment": 30,
    "lang_request": 5,
    "identity": 5, "recover": 20, "source_sync": 6, "usage_sync": 6,
    "shots_sync": 60, "review": 600, "moderate": 120,
    "spell": 600,
}
MAINTAINER_MULTIPLIER = 10

# the guided-editor help text (from insert_translated_string.py, site-owned copy)
ROLE_HELP = {
    "Objective": "the direct object ('hit the rat') - ru/uk/pl store it where it differs from the name",
    "Gen": "the 'of/from' genitive ('corpse of the rat', 'у крысы')",
    "Dat": "the dative ('to/for the rat', 'von einem Skorpion' in de)",
    "Abl": "the ablative ('from the rat' in tr/hu)",
    "Ins": "the instrumental (pl 'władać bronią')",
    "Loc": "the locative",
    "Indef": "the noun phrase with its indefinite article ('a rat', 'un rat')",
    "Def": "the noun phrase with its definite article ('the rat', 'le rat')",
    "Plural": "the plural of the name ('the rats')",
    "Pron": "the pronoun standing for the being ('it', 'он')",
    "Poss": "the possessive ('its', 'его')",
    "Refl": "the reflexive ('itself', 'себя')",
}
SUFFIX_HELP = {
    "p2": "second person: the HERO is the subject ('vous frappez', 'sen vurdun')",
    "pl": "a plural subject",
    "m": "a masculine subject (the verb agrees)",
    "f": "a feminine subject (the verb agrees)",
    "n": "a neuter subject (the verb agrees)",
}

UNIT_STATUSES = ("missing", "proposed", "accepted", "stale", "contested",
                 "generated", "absent", "covered")
FAMILIES = ("plain", "printf", "template", "plural_family", "agreement_variant",
            "stored_form", "gender_token", "legacy_array", "alias",
            "not_translated")


class ApiError(Exception):
    def __init__(self, status, code, message, **extra):
        super().__init__(message)
        self.status, self.code, self.message = status, code, message
        self.extra = extra

    def payload(self):
        d = {"error": self.code, "message": self.message}
        d.update(self.extra)
        return d


def now():
    return int(time.time())


def esc(s):
    return html.escape(str(s if s is not None else ""), quote=True)


def esc_ml(s):
    """HTML-escape text, showing Android \\n escapes as line breaks."""
    return esc(s).replace("\\n", "<br>")


def esc_textarea(s):
    """Escape a textarea value, showing Android \\n escapes as real lines."""
    return esc(s).replace("\\n", "\n")


def hash_token(token):
    return hashlib.sha256(token.encode("utf-8")).hexdigest()


def htmlescape_attr(s):
    return esc(s)


# ---------------------------------------------------------------- rate limits
class RateLimiter:
    """In-memory sliding windows, flatboard's shape. Rejected requests do
    not count (they are checked before the window is recorded)."""

    def __init__(self):
        self.lock = threading.Lock()
        self.events = {}

    def hit(self, kind, who, limit):
        if who is None:
            return True
        key = (kind, who)
        edge = now() - 3600
        with self.lock:
            lst = [t for t in self.events.get(key, ()) if t > edge]
            if len(lst) >= limit:
                self.events[key] = lst
                return False
            lst.append(now())
            self.events[key] = lst
            return True

    def peek(self, kind, who, limit):
        """(remaining, retry_after_seconds) without consuming - the rate
        visibility the contract promises (bd walh.6)."""
        if who is None:
            return limit, 0
        key = (kind, who)
        edge = now() - 3600
        with self.lock:
            lst = [t for t in self.events.get(key, ()) if t > edge]
            if len(lst) >= limit:
                return 0, max(1, min(lst) + 3600 - now())
            return limit - len(lst), 0


RATE = RateLimiter()


# ---------------------------------------------------------------- store
class Store:
    """SQLite, WAL, one connection per thread (the manifold burst lesson)."""

    def __init__(self, path):
        self.path = path
        self.local = threading.local()
        self._write_lock = threading.Lock()

    def conn(self):
        c = getattr(self.local, "conn", None)
        if c is None:
            c = sqlite3.connect(self.path, timeout=DB_TIMEOUT)
            c.row_factory = sqlite3.Row
            c.execute("PRAGMA journal_mode=WAL")
            c.execute("PRAGMA busy_timeout=15000")
            c.execute("PRAGMA foreign_keys=ON")
            self.local.conn = c
        return c

    def q(self, sql, *args):
        return self.conn().execute(sql, args).fetchall()

    def q1(self, sql, *args):
        return self.conn().execute(sql, args).fetchone()

    def write(self):
        """A write transaction context; serialized (few writes, small site)."""
        return _WriteTx(self)


class _WriteTx:
    def __init__(self, store):
        self.store = store

    def __enter__(self):
        # a bounded wait: a wedged writer must not freeze every later write
        # forever (the first diff-sync held the lock for minutes)
        if not self.store._write_lock.acquire(timeout=60):
            raise ApiError(503, "busy",
                           "another write is in progress - retry shortly "
                           "(request_id makes the retry free)")
        self.conn = self.store.conn()
        try:
            self.conn.execute("BEGIN IMMEDIATE")
        except BaseException:
            self.store._write_lock.release()
            raise
        return self.conn

    def __exit__(self, et, ev, tb):
        try:
            if et is None:
                self.conn.commit()
            else:
                self.conn.rollback()
        finally:
            self.store._write_lock.release()
        return False


# ---------------------------------------------------------------- identity
def get_identity(store, params, headers):
    """The identity of the request: ?token=, then Authorization: Bearer,
    then X-L10n-Token, then the human session cookie (bd wmw3 - a browser
    should not carry the token in every URL). Matched against the hashed
    token. Returns (row, name) or (None, None)."""
    token = params.get("token") or ""
    if not token:
        auth = (headers.get("Authorization") or "").strip()
        if auth.lower().startswith("bearer "):
            token = auth[7:].strip()
    if not token:
        token = headers.get("X-L10n-Token") or ""
    if not token:
        m = re.search(r"(?:^|;\s*)l10n_session=([A-Za-z0-9_-]{8,})",
                      headers.get("Cookie") or "")
        if m:
            token = m.group(1)
    if not token:
        return None, None
    th = hash_token(token.strip())
    row = store.q1("SELECT * FROM identities WHERE token=?", th)
    return row, (row["name"] if row else None)


def session_cookie(token, headers):
    """The Set-Cookie value of the human session (bd wmw3 decision:
    HttpOnly; SameSite=Lax; Secure - Secure dropped on plain-http localhost
    so a local server still accepts its own cookie)."""
    host = (headers.get("Host") or "").split(":")[0]
    secure = "" if host in ("localhost", "127.0.0.1") else "; Secure"
    return f"l10n_session={token}; HttpOnly; SameSite=Lax; Path=/{secure}"


def session_clear_cookie():
    """The Set-Cookie value that ends the human session."""
    return "l10n_session=; Max-Age=0; HttpOnly; SameSite=Lax; Path=/"


# the identity of the request being served, for the nav chip (qa round 14:
# the session was invisible - a signed-in human saw no "you are" anywhere)
SESSION = threading.local()


def session_chip():
    s = getattr(SESSION, "info", None)
    if not s:
        return "<a href=/identity>sign in</a>"
    name, standing = s
    return (f'<span class=who><span>you are <b>{esc(name)}</b> '
            f'<span class=rt>{esc(standing)}</span></span>'
            f'<a href=/my>my work</a><a href=/identity?signout=1>sign out</a></span>')


def require_identity(store, params, headers):
    row, name = get_identity(store, params, headers)
    if row is None:
        raise ApiError(401, "no_identity",
                       "no valid identity token - pass ?token=..., the "
                       "X-L10n-Token header, or a /identity session cookie "
                       "(claim one: /api/identity?name=...)")
    if row["standing"] == "flagged":
        raise ApiError(403, "flagged",
                       "this identity is flagged - its writes wait in the "
                       "moderation queue (see /review)")
    store.q1  # touch
    return row


def is_maintainer(store, ident):
    if ident is None:
        return False
    m = store.q1("SELECT value FROM meta WHERE key='maintainers'")
    if not m:
        return False
    names = [s.strip() for s in m["value"].split(",") if s.strip()]
    return ident["name"] in names and ident["standing"] != "flagged"


def request_rate(kind, ident, ip, dry=False):
    limit = RATE_LIMITS[kind]
    who = ident["name"] if ident else ip
    if ident and is_maintainer_from_row(ident):
        limit *= MAINTAINER_MULTIPLIER
    if dry:
        # a dry run answers validation only and does not consume the propose
        # budget (bd walh.6, Mike ruling 2026-12-26: the documented dry-then-
        # real loop must not halve throughput) - it has its own generous
        # window so the free door still cannot be hammered
        kind = kind + "_dry"
    if not RATE.hit(kind, who, limit):
        remaining, retry = RATE.peek(kind, who, limit)
        raise ApiError(429, "rate_limited",
                       f"more than {limit} {kind}/h - retry in {retry}s "
                       f"(request_id makes retries free)",
                       retry_after=retry, limit=limit, remaining=remaining)


def rate_info(kind, ident):
    """The remaining budget of a rate window, for the response body
    (bd walh.6: no more blind 429s)."""
    limit = RATE_LIMITS.get(kind, 0)
    who = ident["name"] if ident else ""
    if ident and is_maintainer_from_row(ident):
        limit *= MAINTAINER_MULTIPLIER
    remaining, retry = RATE.peek(kind, who, limit)
    return {"limit": limit, "remaining": remaining,
            "retry_after": retry}


def is_maintainer_from_row(ident):
    # the maintainers check needs the store; the rate limiter only needs a
    # cheap approximation: vetted identities that seeded as maintainers carry
    # the note. The authoritative check is is_maintainer().
    return "maintainer" in (ident["note"] or "")


# ---------------------------------------------------------------- units
def get_key_row(store, key):
    return store.q1("SELECT * FROM keys WHERE id=?", key)


def get_unit(store, key, lang):
    return store.q1("SELECT * FROM units WHERE key=? AND lang=?", key, lang)


def get_en_unit(store, key):
    return get_unit(store, key, "en")


def source_key_of(store, key):
    """The key whose English text is the source of this unit. An agreement
    variant (Char_Hit_f, Char_Hit_m, ...) has no English sibling by design:
    English marks no gender/person there and the base sentence serves every
    subject, so the base key is its source."""
    k = get_key_row(store, key)
    if k and k["family"] == "agreement_variant":
        return k["base"] or nlg_keys.agreement_base(key)
    return key


def unit_en_text(store, key, _depth=0):
    """The resolved EN text of a key: a whole-value alias (@string/Base) is
    the mechanism for agreement variants, not a sentence - it resolves to the
    base's EN text so structure and budget checks, the work queue and the
    unit pages all show the real sentence (bd njhw). An agreement variant
    takes its reference from the base key even when English has no row for
    the variant itself."""
    sk = source_key_of(store, key)
    if sk != key and _depth < 4:
        base_text = unit_en_text(store, sk, _depth + 1)
        if base_text is not None:
            return base_text
    u = get_en_unit(store, key)
    raw = text_of(store, u["accepted"]) if u and u["accepted"] else None
    return resolve_en_alias(store, raw, _depth)


def agreement_source_blocked(store, key):
    """Whether an agreement variant lacks a usable source. Its source is the
    base key's English sentence, never the variant key's own EN row (which
    English does not carry)."""
    sk = source_key_of(store, key)
    su = get_en_unit(store, sk)
    if su is None or su["accepted"] is None or su["status"] == "absent":
        return True
    return not (unit_en_text(store, key) or "").strip()


def source_en_variant_hash(conn, key):
    """The accepted EN variant hash this unit's source currently points at:
    for an agreement variant the base key's EN revision, otherwise its own
    EN revision. None when the source is absent or empty."""
    r = conn.execute("SELECT family, base FROM keys WHERE id=?", (key,)).fetchone()
    src = key
    if r is not None and r["family"] == "agreement_variant":
        src = r["base"] or nlg_keys.agreement_base(key)
    en = conn.execute("SELECT accepted, status FROM units WHERE key=? AND lang='en'",
                      (src,)).fetchone()
    if en is not None and en["accepted"] and en["status"] != "absent":
        return en["accepted"]
    return None


GENDER_SUBJECT_WORD = {"m": "masculine", "f": "feminine", "n": "neuter"}


def agreement_role_phrase(key):
    suffixes = nlg_keys.agreement_suffix(key)
    parts = []
    if "p2" in suffixes:
        parts.append("a second-person subject (the hero)")
    if "pl" in suffixes:
        parts.append("a plural subject")
    genders = [GENDER_SUBJECT_WORD[s] for s in suffixes if s in GENDER_SUBJECT_WORD]
    if genders:
        parts.append("a " + "/".join(genders) + " subject")
    return " and ".join(parts) or "the subject"


def locale_display_name(store, lang):
    r = store.q1("SELECT name FROM locales WHERE code=?", lang)
    return r["name"] if r and r["name"] else lang


def agreement_source_note(store, lang, key):
    """Why the base English sentence is the reference for an agreement
    variant and why this locale needs its additional form."""
    suffixes = nlg_keys.agreement_suffix(key)
    role = agreement_role_phrase(key)
    lname = locale_display_name(store, lang) if lang else ""
    if any(s in GENDER_SUBJECT_WORD for s in suffixes):
        if lang == "en":
            return ("English marks no gender on the past-tense subject, so "
                    "one base sentence serves every subject; languages whose "
                    "grammar agrees the verb add gender forms of their own.")
        return (f"English marks no gender on the past-tense subject, so the "
                f"base sentence is the reference for every subject. {lname} "
                f"needs this separate form because the verb agrees with {role}.")
    if "p2" in suffixes:
        if lang == "en":
            return ("English does not change this sentence for a second-person "
                    "subject, so the base sentence serves every subject.")
        return (f"English does not change this sentence for a second-person "
                f"subject, so the base sentence is the reference. {lname} "
                f"needs this separate form because it conjugates the verb for "
                f"{role}.")
    if lang == "en":
        return ("English has no separate form here; the base sentence serves "
                "every subject.")
    return (f"English marks no such agreement and uses the base sentence for "
            f"every subject; {lname} needs this separate form for {role}.")


def resolve_en_alias(store, raw, _depth=0):
    target = checks.alias_target(raw) if raw else None
    if target is not None and _depth < 3:
        t = get_en_unit(store, target)
        resolved = text_of(store, t["accepted"]) if t and t["accepted"] else None
        if resolved is not None:
            return resolve_en_alias(store, resolved, _depth + 1)
    return raw


def en_text_raw(store, key):
    """The EN entry as stored (the alias itself, when the key carries one)."""
    u = get_en_unit(store, key)
    if u and u["accepted"]:
        return text_of(store, u["accepted"])
    return None


def alias_en_map(store):
    """{alias_key: resolved_text} for the keys whose EN entry is an alias -
    one lookup for the work queue instead of per-row queries."""
    cached = getattr(store.local, "alias_map", None)
    if cached is not None and cached[0] == now() // 300:
        return cached[1]
    out = {}
    for r in store.q(
            "SELECT u.key AS k, t.body AS raw FROM units u"
            " JOIN variants v ON v.hash=u.accepted"
            " JOIN texts t ON t.hash=v.text_hash"
            " WHERE u.lang='en' AND (t.body LIKE '%@string/%')"):
        out[r["k"]] = resolve_en_alias(store, r["raw"])
    store.local.alias_map = (now() // 300, out)
    return out


def text_of(store, variant_hash):
    """The body of a variant: variants carry text_hash -> texts (content
    addressed by body hash)."""
    v = store.q1("SELECT t.body FROM variants v JOIN texts t ON "
                 "t.hash=v.text_hash WHERE v.hash=?", variant_hash)
    if v:
        return v["body"]
    return None


def family_of(store, key, en_values=None):
    k = get_key_row(store, key)
    return k["family"] if k else "plain"


def locale_list(store):
    return [r["code"] for r in store.q("SELECT code FROM locales ORDER BY code")]


# Closely related locales, closest first. References from a related
# language are usually more useful than an arbitrary one; English is the
# source and is shown separately.
CLOSE_LOCALES = {
    "ru": ("uk", "be", "pl", "cs", "sr"),
    "uk": ("ru", "be", "pl"),
    "be": ("ru", "uk", "pl"),
    "pl": ("cs", "uk", "ru", "be", "sr"),
    "cs": ("pl", "sr", "uk", "ru"),
    "sr": ("cs", "pl", "ru", "uk", "be"),
    "es": ("es-rMX", "pt-rBR", "pt-rPT", "it", "fr", "ro"),
    "es-rMX": ("es", "pt-rBR", "pt-rPT", "it", "fr", "ro"),
    "pt-rBR": ("pt-rPT", "es", "es-rMX", "it", "fr", "ro"),
    "pt-rPT": ("pt-rBR", "es", "es-rMX", "it", "fr", "ro"),
    "it": ("es", "fr", "pt-rBR", "pt-rPT", "ro", "es-rMX"),
    "fr": ("it", "es", "pt-rBR", "pt-rPT", "ro", "es-rMX"),
    "ro": ("it", "es", "fr", "pt-rBR", "pt-rPT", "es-rMX"),
    "de": ("nl", "nb"),
    "nl": ("de", "nb"),
    "nb": ("nl", "de"),
    "in": ("ms",),
    "ms": ("in",),
    "tr": ("az", "ba"),
    "az": ("tr", "ba"),
    "ba": ("tr", "az"),
    "ar": ("he",),
    "he": ("ar",),
    "hu": ("et",),
    "et": ("hu",),
    "la": ("it", "es", "fr", "ro"),
    "zh-rCN": ("zh-rTW",),
    "zh-rTW": ("zh-rCN",),
}


def close_locales(store, lang):
    """Related locales for `lang` that exist on this store, closest first."""
    have = set(locale_list(store))
    return [c for c in CLOSE_LOCALES.get(lang, ()) if c in have and c != lang]


def default_ref(store, lang, key=None):
    """The reference locale suggested when the request names none: the
    closest related locale that has a translation for `key` (when given), else
    the first close locale, else ru (de for ru)."""
    close = close_locales(store, lang)
    if key:
        for c in close:
            if locale_text(store, c, key):
                return c
    if close:
        return close[0]
    have = set(locale_list(store))
    for cand in (("ru" if lang != "ru" else "de"), "ru", "en"):
        if cand in have and cand != lang:
            return cand
    return ""


def close_ref_rows(store, lang, key=None):
    """Close-language references for a unit: lang, text and unit status."""
    rows = []
    for rl in close_locales(store, lang):
        txt = locale_text(store, rl, key) if key else None
        u = get_unit(store, key, rl) if key else None
        st = (u["status"] if u else "missing") if key else None
        rows.append({"lang": rl, "text": txt, "status": st})
    return rows


def locale_cats(store, lang):
    r = store.q1("SELECT plural_categories FROM locales WHERE code=?", lang)
    return set(json.loads(r["plural_categories"])) if r else set(nlg_keys.DEFAULT_CATEGORIES)


def width_fn_for(store):
    """width_fn(text, lang=None) -> px at the title size. The game's own
    measurement replaces the ttf estimates when the text-metrics data is
    loaded (text_metrics.py); lang given = a measured string is looked up
    as a whole and a new text gets the language's calibration."""
    c = getattr(store.local, "width_fn", None)
    if c is not None:
        return c
    fn = text_metrics.make_db_width_fn(store.conn())
    store.local.width_fn = fn
    return fn


def declared_budget(store, key):
    """The maintainer-set budget override of a key: (surface, limit, hard)
    or None. A surface override (bd rfm2) reclasses a misinferred key, e.g.
    a 'Title' key that is really a scene description; limit None keeps the
    ratio budget of a free-flowing surface."""
    k = get_key_row(store, key)
    if k and k["budget_origin"] == "declared":
        return (k["surface"], k["budget_limit"], bool(k["budget_hard"]))
    return None


def budget_override(store, key):
    """The budget that replaces the derived one: a maintainer-declared or
    evidence-classified budget from the keys row, else the measured one
    (text_metrics.py: the tightest wrap limit a real control granted this
    key's text, portrait first)."""
    stored = key_class.stored_budget(store.conn(), key)
    if stored is not None:
        return stored
    measured = text_metrics.measured_budget(store.conn(), key)
    if measured is None:
        return None
    limit, hard, orient = measured
    k = get_key_row(store, key)
    surface = k["surface"] if k else "window"
    return (f"{surface} ({orient})", limit, hard, "measured")


def do_budget_set(store, params, ident):
    """GET /api/budget?key&[surface&limit&hard] (maintainer) - a per-key
    surface/budget override (bd rfm2). Written to the keys row with
    budget_origin=declared; recorded as an event."""
    if not is_maintainer(store, ident):
        raise ApiError(403, "not_maintainer", "budget override is a maintainer action")
    key = params.get("key", "").strip()
    k = get_key_row(store, key)
    if k is None:
        raise ApiError(404, "no_key", f"unknown key {key}")
    surface = params.get("surface", "").strip() or None
    limit = params.get("limit", "").strip()
    hard = params.get("hard", "").strip()
    if surface is not None and surface not in key_class.ALL_SURFACES + ["window"]:
        raise ApiError(400, "bad_surface",
                       "surface is one of: " + ", ".join(
                           sorted(set(key_class.ALL_SURFACES) | {"window"})))
    limit_v = float(limit) if limit else None
    hard_v = (1 if hard in ("1", "true", "yes") else
              0 if hard in ("0", "false", "no") else None)
    new_surface = surface or k["surface"]
    new_limit = limit_v if limit_v is not None else k["budget_limit"]
    new_hard = bool(hard_v) if hard_v is not None else bool(k["budget_hard"])
    new_layout = key_class._layout_for(new_surface, new_hard, new_limit)
    with store.write() as conn:
        conn.execute(
            "UPDATE keys SET surface=COALESCE(?,surface),"
            " budget_limit=COALESCE(?,budget_limit),"
            " budget_hard=COALESCE(?,budget_hard), layout=?,"
            " budget_origin='declared', surface_source='declared',"
            " surface_confidence=1.0 WHERE id=?",
            (surface, limit_v, hard_v, new_layout, key))
        record_event(conn, "budget", key, None, ident["name"],
                     {"surface": surface, "limit": limit_v, "hard": hard_v})
    k2 = get_key_row(store, key)
    return {"key": key, "surface": k2["surface"], "limit": k2["budget_limit"],
            "hard": bool(k2["budget_hard"]), "origin": "declared"}


def variant_score(store, variant_hash):
    """(score, up, down) over all votes on the variant."""
    r = store.q1(
        "SELECT COALESCE(SUM(dir),0) AS s,"
        " COALESCE(SUM(dir=1),0) AS up, COALESCE(SUM(dir=-1),0) AS down"
        " FROM votes WHERE variant=?", variant_hash)
    return (r["s"], r["up"], r["down"]) if r else (0, 0, 0)


def has_vetted_upvoter(store, variant_hash):
    """Whether at least one vetted identity upvotes the variant: all votes
    count in the score, but replacing an accepted text needs this anchor
    against two freshly minted pending names (qa round 20)."""
    return store.q1(
        "SELECT 1 FROM votes v JOIN identities i ON i.name=v.identity"
        " WHERE v.variant=? AND v.dir=1 AND i.standing='vetted' LIMIT 1",
        variant_hash) is not None


def variants_of(store, key, lang, include_withdrawn=True):
    rows = store.q(
        "SELECT * FROM variants WHERE key=? AND lang=? ORDER BY ts DESC",
        key, lang)
    out = []
    for v in rows:
        if v["status"] == "withdrawn" and not include_withdrawn:
            continue
        d = dict(v)
        d["body"] = text_of(store, v["hash"])
        if not (d["body"] or "").strip():
            continue  # an empty git-import ghost is noise (bd bw0k/U10)
        s, up, down = variant_score(store, v["hash"])
        d["score"], d["up"], d["down"] = s, up, down
        out.append(d)
    return out


def record_event(conn, kind, key, lang, actor, data, addressee=None):
    """addressee: the identity the event is about (the author of an
    accepted, rejected, withdrawn or stale-marked variant) - what /my
    reads to show a contributor what happened to their work."""
    if addressee is None and isinstance(data, dict) and data.get("variant"):
        addressee = variant_author(conn, data["variant"])
    conn.execute("INSERT INTO events(ts,kind,key,lang,actor,data,addressee) "
                 "VALUES(?,?,?,?,?,?,?)",
                 (now(), kind, key, lang, actor, json.dumps(data, ensure_ascii=False),
                  addressee))


def variant_author(conn, variant_hash):
    r = conn.execute("SELECT author FROM variants WHERE hash=?",
                     (variant_hash,)).fetchone()
    return r["author"] if r else None


def karma(conn, identity, delta, cause, variant=None, key=None, lang=None):
    conn.execute(
        "INSERT INTO karma_ledger(ts,identity,delta,cause,variant,key,lang) "
        "VALUES(?,?,?,?,?,?,?)",
        (now(), identity, delta, cause, variant, key, lang))


def karma_of(store, identity):
    r = store.q1("SELECT COALESCE(SUM(delta),0) AS k FROM karma_ledger WHERE identity=?",
                 identity)
    return r["k"]


def accept_variant(conn, store, key, lang, variant_hash, rule, actor):
    """The one acceptance entry point: an acceptance event, the previous
    accepted text stays in the history as the parent, karma to the author
    and to the upvoters."""
    prev = store.q1("SELECT accepted FROM units WHERE key=? AND lang=?", key, lang)
    v = store.q1("SELECT * FROM variants WHERE hash=?", variant_hash)
    if v is None:
        raise ApiError(404, "no_variant", "no such variant")
    if lang != "en":
        conn.execute(
            "UPDATE units SET accepted=?, status='accepted', stale_since=NULL,"
            " state_ts=?, en_source=? WHERE key=? AND lang=?",
            (variant_hash, now(), source_en_variant_hash(conn, key), key, lang))
    else:
        conn.execute("UPDATE units SET accepted=?, status='accepted', stale_since=NULL,"
                     " state_ts=? WHERE key=? AND lang=?",
                     (variant_hash, now(), key, lang))
    record_event(conn, "acceptance", key, lang, actor,
                 {"variant": variant_hash, "rule": rule,
                  "author": v["author"], "prev": prev["accepted"] if prev else None})
    # keep the search index current (accepted row + pending rows, bd walh.3)
    search_unit_sync(conn, key, lang)
    # karma: the author earns by family; EN suggestions earn a flat +1
    fam = family_of(store, key)
    if lang == "en":
        gain = EN_SUGGESTION_GAIN
    else:
        gain = KARMA_GAIN.get(fam, 1)
    if gain and v["source"] != "import":
        karma(conn, v["author"], gain, "variant_accepted", variant_hash, key, lang)
    # upvoters on the winning side
    for r in store.q("SELECT identity FROM votes WHERE variant=? AND dir=1", variant_hash):
        karma(conn, r["identity"], 1, "voted_accepted", variant_hash, key, lang)


def demote_variant(conn, store, key, lang, variant_hash, reason, actor):
    conn.execute("UPDATE variants SET status='demoted' WHERE hash=?", (variant_hash,))
    u = get_unit(store, key, lang)
    if u and u["accepted"] == variant_hash:
        conn.execute("UPDATE units SET accepted=NULL, status='missing', state_ts=? "
                     "WHERE key=? AND lang=?", (now(), key, lang))
    record_event(conn, "demotion", key, lang, actor,
                 {"variant": variant_hash, "reason": reason})
    search_unit_sync(conn, key, lang)


# ---------------------------------------------------------------- propose
def do_propose(store, params, ident, ip):
    """GET /api/propose?key&lang&text&[parent&note&ref_lang&mode&kind&request_id&dry_run]"""
    key = params.get("key", "").strip()
    lang = params.get("lang", "").strip()
    text = unicodedata.normalize("NFC", params.get("text", "").strip())
    dry_run = params.get("dry_run") in ("1", "true", "yes")
    if not key or not lang or not text:
        raise ApiError(400, "missing_params", "key, lang and text are required")
    if lang != "en" and lang not in locale_list(store):
        raise ApiError(404, "no_locale", f"unknown locale {lang}")
    k = get_key_row(store, key)
    if k is None:
        hint = ""
        if re.match(r"^Nlg_[A-Za-z0-9]+_", key):
            hint = (" - Nlg_* plural families are generated and read-only; "
                    "the real keys are Nlg_<Family>_<category> (see "
                    "/api/keys?q=Nlg_)")
        raise ApiError(404, "no_key", f"unknown key {key}{hint}")
    fam = k["family"]
    if lang != "en" and fam == "alias":
        raise ApiError(403, "read_only", "aliases are read-only")
    en_u_row = get_en_unit(store, key)
    en_raw = en_text_raw(store, key)
    # EN entries that are build-time aliases (the agreement-variant
    # mechanism) are read-only (bd njhw)
    if lang == "en" and en_raw and checks.alias_target(en_raw) is not None:
        raise ApiError(403, "read_only",
                       "this key's EN entry is an alias (@string/...) - it "
                       "resolves at build time and is read-only")
    # an empty EN source blocks the unit (bd bw0k): nothing to translate from.
    # An agreement variant's source is the base sentence - English has no
    # gender/person variant row of its own to wait for.
    if lang != "en":
        if fam == "agreement_variant":
            blocked_src = agreement_source_blocked(store, key)
        elif fam == "stored_form":
            # the EN value is never the source of a stored form: the guided
            # editor inflects the localized <Kind>_Name
            blocked_src = False
        else:
            blocked_src = (en_u_row is None or en_u_row["accepted"] is None or
                           not (en_text_raw(store, key) or "").strip())
        if blocked_src:
            raise ApiError(409, "blocked_by_source",
                           "the English source of this key is empty - the unit "
                           "is out of every queue until the source exists")
    mode = params.get("mode") or None
    if mode not in (None, "stored_form", "agreement"):
        raise ApiError(400, "bad_mode", "mode is stored_form|agreement")
    if mode == "stored_form" and fam != "stored_form":
        raise ApiError(400, "bad_mode", "mode=stored_form needs a stored-form key")
    if mode == "agreement" and fam != "agreement_variant":
        raise ApiError(400, "bad_mode", "mode=agreement needs an agreement-variant key")

    request_rate("propose", ident, ip, dry=dry_run)

    # EN snapshot for the checks: the accepted EN variant per key; an
    # agreement variant's variant row resolves to its base sentence even
    # when English carries no row for the variant itself
    en_values = en_snapshot(store)
    texts = {}
    for r in store.q("SELECT u.key AS k, t.body AS b FROM units u"
                     " JOIN variants v ON v.hash=u.accepted"
                     " JOIN texts t ON t.hash=v.text_hash"
                     " WHERE u.lang=? AND u.accepted IS NOT NULL", lang):
        texts[r["k"]] = r["b"]
    width_fn = width_fn_for(store)
    accepted = texts.get(key)
    rep = checks.check_candidate(lang, key, text, en_values, texts,
                                 width_fn=width_fn,
                                 declared_budget=budget_override(store, key),
                                 mode=mode, accepted_value=accepted)
    text = rep.normalized_value
    # a correction names the variant it improves on: the parent must be a
    # variant of THIS unit (qa round 14, F6 - a dangling parent stored
    # unchecked and broke the correction chain)
    parent = params.get("parent") or None
    if parent:
        pr = store.q1("SELECT hash FROM variants WHERE hash=? AND key=? AND lang=?",
                      parent, key, lang)
        if pr is None:
            msg = (f"unknown parent {parent[:16]} - a correction's parent is "
                   f"an existing variant of this unit (see the variants list)")
            if not dry_run:
                raise ApiError(400, "unknown_parent", msg)
            rep.error("parent", msg)
    if rep.errors:
        return {"verdict": "refused", "report": rep.to_json(),
                "stored": False, "dry_run": dry_run}
    # the collapse mechanism (bd walh.4, qa T1): a guided agreement proposal
    # whose text equals the base stores as `covered` - the unit leaves the
    # queues without manufacturing wording drift
    covered = any(f["check"] == "covered_by_base" for f in rep.findings)
    # a no-op proposal (identical to the accepted text) is refused on a real
    # submit (bd bw0k); the dry_run already carries the warning
    noop = any(f["check"] == "no_op" for f in rep.findings)
    if noop and not dry_run:
        return {"verdict": "refused", "report": rep.to_json(),
                "stored": False, "dry_run": False,
                "reason": "no_op: identical to the accepted text - nothing "
                          "to store (vote on the accepted variant or propose "
                          "a real change)"}
    if dry_run:
        # the same text already stored (content-addressed) - a real submit
        # would return it with existing:true; say so here (qa round 14: an
        # identical pending challenger looked clean at preview)
        ex = store.q1("SELECT hash, status, author FROM variants WHERE hash=?",
                      vid(lang, key, text))
        dup = {}
        if ex:
            dup = {"duplicate_of": ex["hash"], "existing_author": ex["author"],
                   "existing_status": ex["status"]}
            if ex["status"] != "withdrawn":
                rep.info("duplicate", f"identical to a {ex['status']} "
                         f"proposal by {ex['author']} - a submit returns it, "
                         f"stores nothing; vote on it instead")
        return {"verdict": rep.verdict, "report": rep.to_json(),
                "stored": False, "dry_run": True, "covered": covered,
                "rate": rate_info("propose", ident),
                "render": render_preview(store, key, lang, text), **dup}

    if ident is None:
        raise ApiError(401, "no_identity",
                       "propose needs an identity token (claim: /api/identity?name=...)")
    standing = ident["standing"]
    kind = params.get("kind") or "suggestion"
    if kind not in ("edit", "suggestion"):
        raise ApiError(400, "bad_kind", "kind is edit|suggestion")
    if kind == "edit" and lang == "en":
        raise ApiError(403, "en_no_edit",
                       "English takes suggestions only (Mike's ruling 2026-12-25)")
    if kind == "edit" and standing != "vetted":
        # a pending identity's edit waits in the moderation queue like any
        # proposal - it is not refused, only not applied directly
        kind = "suggestion"

    vh = vid(lang, key, text)
    with store.write() as conn:
        dup = conn.execute("SELECT hash,status,author FROM variants WHERE hash=?",
                           (vh,)).fetchone()
        if dup:
            if dup["status"] == "proposed" and kind == "edit":
                # an edit adopting an existing suggestion word for word:
                # accept it, crediting the suggestion's author
                accept_variant(conn, store, key, lang, vh, "vetted_edit_adopted",
                               ident["name"])
                return {"verdict": rep.verdict, "report": rep.to_json(),
                        "stored": True, "variant": vh, "adopted": True,
                        "author": dup["author"], "status": "accepted"}
            return {"verdict": rep.verdict, "report": rep.to_json(),
                    "stored": True, "variant": vh, "existing": True,
                    "status": dup["status"]}
        conn.execute("INSERT OR IGNORE INTO texts VALUES(?,?)", (sha16(text), text))
        conn.execute(
            "INSERT INTO variants(hash,lang,key,author,ts,parent,ref_lang,report,"
            "source,git_commit,git_seq,status,text_hash) "
            "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
            (vh, lang, key, ident["name"], now(), parent,
             params.get("ref_lang") or None,
             json.dumps(rep.to_json(), ensure_ascii=False),
             "api", None, None, "covered" if covered else "proposed",
             sha16(text)))
        # every locale gains a proposed unit when its first variant arrives
        conn.execute("INSERT OR IGNORE INTO units(key,lang,accepted,status,"
                     "stale_since,en_source,state_ts) VALUES(?,?,NULL,'missing',"
                     "NULL,?,?)", (key, lang,
                                  source_en_variant_hash(conn, key), now()))
        conn.execute("INSERT OR IGNORE INTO spell_queue(variant,state,ts) "
                     "VALUES(?,'pending',?)", (vh, now()))
        if covered:
            # the unit is not work in this locale - the base covers it
            conn.execute("UPDATE units SET status='covered', state_ts=? "
                         "WHERE key=? AND lang=? AND status IN "
                         "('missing','covered','stale')",
                         (now(), key, lang))
            record_event(conn, "covered", key, lang, ident["name"],
                         {"variant": vh,
                          "reason": "the natural form equals the base"})
        # the activity feed must show pending work (bd walh.5/T9)
        record_event(conn, "proposal", key, lang, ident["name"],
                     {"author": ident["name"], "verdict": rep.verdict,
                      "variant": vh, "covered": covered})
        search_unit_sync(conn, key, lang)
        # an edit by a vetted identity with a clean report is accepted at
        # once; everything else stays proposed (moderation queue, warnings,
        # suggestions, EN). A covered variant is never accepted by its own
        # submit - it marks the unit covered, nothing more.
        if kind == "edit" and not rep.warnings and not covered:
            accept_variant(conn, store, key, lang, vh, "vetted_edit", ident["name"])
    out = {"verdict": rep.verdict, "report": rep.to_json(), "stored": True,
           "variant": vh, "covered": covered,
           "unit": f"/unit?key={quote(key)}&lang={quote(lang)}"}
    u = get_unit(store, key, lang)
    out["status"] = u["status"] if u else "missing"
    out["render"] = render_preview(store, key, lang, text)
    if standing == "pending":
        out["note"] = ("your submissions wait in the moderation queue until "
                       "your first review (/review)")
    out["rate"] = rate_info("propose", ident)
    return out


def store_conn(conn):
    return conn  # the connection IS the store's query surface inside a tx


def en_variant_hash(conn, key):
    r = conn.execute("SELECT accepted FROM units WHERE key=? AND lang='en'",
                     (key,)).fetchone()
    return r["accepted"] if r else None


def vid(lang, key, text):
    return hashlib.sha256(
        (lang + "\x00" + key + "\x00" + text).encode("utf-8")).hexdigest()[:20]


def quote(s):
    return urllib.parse.quote_plus(s)


# ---------------------------------------------------------------- vote
def do_vote(store, params, ident, ip):
    """GET /api/vote?key&lang&variant&dir=up|down&request_id"""
    key, lang = params.get("key", ""), params.get("lang", "")
    variant, dir_s = params.get("variant", ""), params.get("dir", "")
    if dir_s not in ("up", "down"):
        raise ApiError(400, "bad_dir", "dir is up|down")
    if not (key and lang and variant):
        raise ApiError(400, "missing_params", "key, lang, variant, dir are required")
    if ident is None:
        raise ApiError(401, "no_identity", "voting needs an identity token")
    request_rate("vote", ident, ip)
    v = store.q1("SELECT * FROM variants WHERE hash=? AND key=? AND lang=?",
                 variant, key, lang)
    if v is None:
        raise ApiError(404, "no_variant", "no such variant")
    if v["author"] == ident["name"]:
        raise ApiError(403, "self_vote", "voting on your own variant does not count")
    dirn = 1 if dir_s == "up" else -1
    u = get_unit(store, key, lang)
    was_accepted = u and u["accepted"] == variant
    counted = True
    with store.write() as conn:
        conn.execute(
            "INSERT INTO votes(unit_key,unit_lang,variant,identity,dir,ts) "
            "VALUES(?,?,?,?,?,?) ON CONFLICT(identity,variant) DO UPDATE "
            "SET dir=excluded.dir, ts=excluded.ts",
            (key, lang, variant, ident["name"], dirn, now()))
    out = {"voted": dir_s, "variant": variant, "counted": counted,
           "score": variant_score(store, variant)[0]}
    resolution = resolve_challenges(store, key, lang)
    if resolution:
        out.update(resolution)
    u2 = get_unit(store, key, lang)
    if u2 and u2["status"] == "contested":
        out["contested"] = True
        lead = leading_challenger(store, key, lang)
        if lead:
            out["challenger"] = {"variant": lead["hash"], "text": lead["body"],
                                 "score": lead["score"]}
    return out


def accepted_variants_of(store, key, lang):
    return store.q("SELECT hash FROM variants WHERE key=? AND lang=? AND status IN "
                   "('accepted','proposed')", key, lang)


def leading_challenger(store, key, lang):
    u = get_unit(store, key, lang)
    acc = u["accepted"] if u else None
    best = None
    for v in store.q("SELECT hash, ts FROM variants WHERE key=? AND lang=? AND "
                     "status='proposed' AND hash!=?", key, lang, acc or ""):
        vrow = store.q1("SELECT * FROM variants WHERE hash=?", v["hash"])
        if vrow["author"].startswith("("):  # imported history rows do not challenge
            continue
        s, up, down = variant_score(store, v["hash"])
        if best is None or s > best["score"]:
            d = dict(vrow)
            d["body"] = text_of(store, v["hash"])
            d["score"] = s
            best = d
    return best


def resolve_challenges(store, key, lang):
    """The challenger rules: a downvote makes the unit contested; a
    challenger with score >= threshold from two identities, at least one of
    them vetted, and no downvote in the quiet window replaces the accepted
    text; a contested unit with no winner after DISPUTE_DAYS returns to
    accepted."""
    u = get_unit(store, key, lang)
    if u is None or u["status"] in ("generated",):
        return None
    # a unit without an accepted text accepts its winning challenger outright
    if not u["accepted"]:
        lead = leading_challenger(store, key, lang)
        if lead:
            s_, up, down = variant_score(store, lead["hash"])
            distinct = store.q1(
                "SELECT count(DISTINCT identity) AS n FROM votes WHERE variant=? "
                "AND dir=1", lead["hash"])["n"]
            quiet = now() - CHALLENGE_QUIET_H * 3600
            recent_down = store.q1(
                "SELECT 1 FROM votes WHERE variant=? AND dir=-1 AND ts>?", lead["hash"], quiet)
            if s_ >= CHALLENGE_THRESHOLD and distinct >= 2 and not recent_down \
                    and has_vetted_upvoter(store, lead["hash"]):
                with store.write() as conn:
                    accept_variant(conn, store, key, lang, lead["hash"],
                                   "challenge_won", lead["author"])
                return {"resolved": "challenge_won", "variant": lead["hash"]}
        return None
    acc_score, acc_up, acc_down = variant_score(store, u["accepted"])
    quiet_edge = now() - CHALLENGE_QUIET_H * 3600
    acc_downed_recent = store.q1(
        "SELECT 1 FROM votes WHERE variant=? AND dir=-1 AND ts>?",
        u["accepted"], quiet_edge)
    winner = None
    lead = leading_challenger(store, key, lang)
    if lead:
        s, up, down = variant_score(store, lead["hash"])
        distinct = store.q1(
            "SELECT count(DISTINCT identity) AS n FROM votes WHERE variant=? "
            "AND dir=1", lead["hash"])["n"]
        recent_down = store.q1(
            "SELECT 1 FROM votes WHERE variant=? AND dir=-1 AND ts>?", lead["hash"], quiet_edge)
        if s >= CHALLENGE_THRESHOLD and distinct >= 2 and not recent_down \
                and has_vetted_upvoter(store, lead["hash"]):
            winner = lead
    status_now = u["status"]
    with store.write() as conn:
        if winner:
            accept_variant(conn, store, key, lang, winner["hash"], "challenge_won",
                           winner["author"])
            return {"resolved": "challenge_won", "variant": winner["hash"]}
        acc_down_any = store.q1(
            "SELECT 1 FROM votes WHERE variant=? AND dir=-1",
            u["accepted"])
        if (acc_down_any or (lead and lead["score"] >= CHALLENGE_THRESHOLD)) \
                and status_now != "contested":
            record_event(conn, "contested", key, lang, "vote",
                         {"accepted": u["accepted"],
                          "challenger": lead["hash"], "acc_score": acc_score})
            conn.execute("UPDATE units SET status='contested', state_ts=? "
                         "WHERE key=? AND lang=?", (now(), key, lang))
            return {"contested": True, "challenger": lead["hash"]}
        if status_now == "contested":
            if acc_score >= 0 and (lead is None or lead["score"] < CHALLENGE_THRESHOLD):
                pass  # stays contested until the window passes or a winner lands
            if u["state_ts"] and now() - u["state_ts"] > DISPUTE_DAYS * 86400:
                record_event(conn, "dispute_closed", key, lang, "timeout",
                             {"accepted": u["accepted"]})
                conn.execute("UPDATE units SET status='accepted', state_ts=? "
                             "WHERE key=? AND lang=?", (now(), key, lang))
                return {"resolved": "dispute_closed"}
    return None


# ---------------------------------------------------------------- withdraw
def do_withdraw(store, params, ident, ip=""):
    """GET /api/withdraw?key&lang&variant&request_id - the author withdraws
    their own pending proposal (bd walh.7/N6): the variant stays in the
    history, marked withdrawn; only `proposed` variants can be withdrawn."""
    key, lang = params.get("key", ""), params.get("lang", "")
    variant = params.get("variant", "")
    if not (key and lang and variant):
        raise ApiError(400, "missing_params", "key, lang, variant are required")
    if ident is None:
        raise ApiError(401, "no_identity",
                       "withdrawing needs an identity token (?token=, "
                       "X-L10n-Token, or a /identity session cookie)")
    v = store.q1("SELECT * FROM variants WHERE hash=? AND key=? AND lang=?",
                 variant, key, lang)
    if v is None:
        raise ApiError(404, "no_variant", "no such variant")
    if v["author"] != ident["name"] and not is_maintainer(store, ident):
        raise ApiError(403, "not_author",
                       "only the author (or a maintainer) withdraws a proposal")
    if v["status"] != "proposed":
        raise ApiError(409, "bad_status",
                       f"a {v['status']} variant cannot be withdrawn")
    with store.write() as conn:
        conn.execute("UPDATE variants SET status='withdrawn' WHERE hash=?",
                     (variant,))
        record_event(conn, "moderation", key, lang, ident["name"],
                     {"action": "withdraw", "variant": variant,
                      "reason": params.get("reason", "").strip()})
        search_unit_sync(conn, key, lang)
    return {"withdrawn": variant, "status": "withdrawn"}


# ---------------------------------------------------------------- comment
def do_comment(store, params, ident, ip):
    key, lang = params.get("key", ""), params.get("lang", "")
    body = params.get("text", "").strip()
    if not (key and lang and body):
        raise ApiError(400, "missing_params", "key, lang and text are required")
    if len(body) > 2000:
        raise ApiError(400, "too_long", "2000 chars max")
    if ident is None:
        raise ApiError(401, "no_identity", "commenting needs an identity token")
    request_rate("comment", ident, ip)
    with store.write() as conn:
        conn.execute("INSERT INTO comments(ts,key,lang,author,body) VALUES(?,?,?,?,?)",
                     (now(), key, lang, ident["name"], body))
    return {"commented": True}


def do_comment_delete(store, params, ident, ip):
    """GET /api/comment_delete?id=&request_id - the author (or a maintainer)
    tombstones a comment (qa rounds 11-14, F1: a typo was permanent). The
    row stays, its text is gone from every reader."""
    if ident is None:
        raise ApiError(401, "no_identity", "deleting a comment needs an identity token")
    cid = str(params.get("id", "") or "").strip()
    if not cid.isdigit():
        raise ApiError(400, "missing_params", "id (the comment id) is required")
    c = store.q1("SELECT * FROM comments WHERE id=?", int(cid))
    if c is None:
        raise ApiError(404, "no_comment", "no such comment")
    if c["author"] != ident["name"] and not is_maintainer(store, ident):
        raise ApiError(403, "not_author",
                       "only the author (or a maintainer) deletes a comment")
    if c["deleted_ts"] is not None:
        return {"deleted": int(cid), "already": True}
    with store.write() as conn:
        conn.execute("UPDATE comments SET deleted_ts=?, deleted_by=? WHERE id=?",
                     (now(), ident["name"], int(cid)))
        record_event(conn, "moderation", c["key"], c["lang"], ident["name"],
                     {"action": "comment_delete", "comment": int(cid),
                      "reason": params.get("reason", "").strip()},
                     addressee=c["author"])
    return {"deleted": int(cid)}


# ---------------------------------------------------------------- identities
def do_identity_claim(store, params, ip):
    # identity names are lowercase slugs; a display name like
    # "ChatGPT Russian QA" normalises to chatgpt-russian-qa
    name = re.sub(r"\s+", "-", params.get("name", "").strip().lower())
    if not re.fullmatch(r"[a-z0-9_-]{1,32}", name):
        raise ApiError(400, "bad_name",
                       "1-32 chars of a-z 0-9 _ - (lowercased on input; "
                       "spaces become -)")
    request_rate("identity", None, ip)
    token = hashlib.sha256(os.urandom(24)).hexdigest()
    recovery = hashlib.sha256(os.urandom(24)).hexdigest()
    th = hash_token(token)
    rh = hash_token(recovery)
    with store.write() as conn:
        row = conn.execute("SELECT standing, token FROM identities WHERE name=?",
                           (name,)).fetchone()
        if row is not None:
            raise ApiError(409, "name_taken",
                           f"'{name}' is claimed - supply its token to act",
                           reclaimable=False)
        conn.execute("INSERT INTO identities(name,token,standing,created,last_seen,note,"
                     "recovery_hash) VALUES(?,?,?,?,?,?,?)",
                     (name, th, "pending", now(), now(), "", rh))
    return {"identity": name, "token": token, "recovery_token": recovery,
            "standing": "pending",
            "note": "the token and recovery token are shown once - store them. "
                    "Pending identities propose freely and vote; their proposals "
                    "wait in the moderation queue and they become vetted at the "
                    "first review."}


def do_identity_recover(store, params, ip):
    """Recover a lost token with the one-time recovery token shown at claim.
    Rotates both the access token and the recovery token."""
    name = params.get("name", "").strip().lower()
    rec = params.get("recovery_token") or params.get("recovery") or ""
    if not name or not rec:
        raise ApiError(400, "missing_params", "name and recovery_token are required")
    request_rate("recover", None, ip)
    row = store.q1("SELECT token, standing, recovery_hash FROM identities WHERE name=?",
                   name)
    if row is None or not row["recovery_hash"] or \
            hash_token(rec.strip()) != row["recovery_hash"]:
        raise ApiError(403, "invalid_recovery",
                       "the recovery token does not match this identity")
    token = hashlib.sha256(os.urandom(24)).hexdigest()
    recovery = hashlib.sha256(os.urandom(24)).hexdigest()
    with store.write() as conn:
        conn.execute("UPDATE identities SET token=?, recovery_hash=?, last_seen=? "
                     "WHERE name=?",
                     (hash_token(token), hash_token(recovery), now(), name))
    return {"identity": name, "token": token, "recovery_token": recovery,
            "standing": row["standing"],
            "note": "a new token and recovery token were issued; the old "
                    "token no longer works."}


# ---------------------------------------------------------------- moderation
def do_moderate(store, params, ident, ip=""):
    """GET /api/moderate?action=&variant=&key=&lang=&identity=&reason=&request_id
    Maintainer-only: accept/reject a variant, mark incompetent/vandalism,
    set standing, accept-with-override (warnings)."""
    if not is_maintainer(store, ident):
        raise ApiError(403, "not_maintainer", "maintainer action")
    action = params.get("action", "")
    variant = params.get("variant", "")
    key, lang = params.get("key", ""), params.get("lang", "")
    reason = params.get("reason", "").strip()
    target_identity = params.get("identity", "")
    request_rate("moderate", ident, ip)
    ok = False
    with store.write() as conn:
        if action in ("accept", "accept_override"):
            if not (variant and key and lang):
                raise ApiError(400, "missing_params", "variant, key, lang required")
            # NOTE: q1 takes *args - pass the value, not a tuple (bd 2128:
            # the maintainer accept path was never exercised before and hid
            # a nested-tuple binding error here)
            rep = store.q1("SELECT report FROM variants WHERE hash=?", variant)
            if rep and rep["report"]:
                r = json.loads(rep["report"])
                if r.get("warnings") and action != "accept_override":
                    raise ApiError(409, "needs_override",
                                   "the report carries warnings - accept_override "
                                   "records the maintainer's decision")
            accept_variant(conn, store, key, lang, variant, "maintainer" if action == "accept" else
                           "maintainer_override", ident["name"])
            record_event(conn, "moderation", key, lang, ident["name"],
                         {"action": action, "variant": variant, "reason": reason})
            ok = True
        elif action == "reject":
            conn.execute("UPDATE variants SET status='withdrawn' WHERE hash=?", (variant,))
            record_event(conn, "moderation", key, lang, ident["name"],
                         {"action": "reject", "variant": variant, "reason": reason},
                         addressee=variant_author(conn, variant))
            if key and lang:
                search_unit_sync(conn, key, lang)
            ok = True
        elif action in ("incompetent", "vandalism"):
            if not variant:
                raise ApiError(400, "missing_params", "variant required")
            v = store.q1("SELECT * FROM variants WHERE hash=?", (variant,))
            if v is None:
                raise ApiError(404, "no_variant", "no such variant")
            conn.execute("UPDATE variants SET status='withdrawn' WHERE hash=?", (variant,))
            u = get_unit(store, v["key"], v["lang"])
            if u and u["accepted"] == variant:
                conn.execute("UPDATE units SET accepted=NULL, status='missing', state_ts=? "
                             "WHERE key=? AND lang=?", (now(), v["key"], v["lang"]))
            search_unit_sync(conn, v["key"], v["lang"])
            if action == "vandalism":
                karma(conn, v["author"], -VANDALISM_COST, "vandalism", variant, v["key"], v["lang"])
            else:
                fam = family_of(store, v["key"])
                gain = EN_SUGGESTION_GAIN if v["lang"] == "en" else KARMA_GAIN.get(fam, 1)
                karma(conn, v["author"], -gain, "incompetent", variant, v["key"], v["lang"])
            record_event(conn, "moderation", v["key"], v["lang"], ident["name"],
                         {"action": action, "variant": variant, "reason": reason},
                         addressee=v["author"])
            ok = True
        elif action in ("vet", "flag", "unflag"):
            if not target_identity:
                raise ApiError(400, "missing_params", "identity required")
            standing = {"vet": "vetted", "flag": "flagged", "unflag": "pending"}[action]
            row = conn.execute("SELECT standing FROM identities WHERE name=?",
                               (target_identity,)).fetchone()
            if row is None:
                raise ApiError(404, "no_identity", "no such identity")
            conn.execute("UPDATE identities SET standing=? WHERE name=?",
                         (standing, target_identity))
            record_event(conn, "review", None, None, ident["name"],
                         {"action": action, "identity": target_identity, "reason": reason})
            ok = True
        else:
            raise ApiError(400, "bad_action",
                           "accept|accept_override|reject|incompetent|vandalism|vet|flag|unflag")
    return {"moderated": action, "ok": ok}


# ---------------------------------------------------------------- review view
def pending_proposals(store, limit=50, offset=0):
    """Variants waiting (status=proposed), newest first, with the author's
    standing - the review's proposal queue (bd wmw3)."""
    rows = store.q(
        "SELECT v.hash, v.key, v.lang, v.author, v.ts, v.report,"
        " i.standing AS author_standing"
        " FROM variants v LEFT JOIN identities i ON i.name=v.author"
        " WHERE v.status='proposed' AND v.source='api'"
        " ORDER BY v.ts DESC LIMIT ? OFFSET ?", limit, offset)
    wf = width_fn_for(store)
    out = []
    for r in rows:
        d = dict(r)
        d["text"] = text_of(store, r["hash"])
        try:
            rep = json.loads(r["report"]) if r["report"] else {}
            d["verdict"] = rep.get("verdict", "")
            d["warnings"] = rep.get("warnings", 0)
        except Exception:
            d["verdict"], d["warnings"] = "", 0
        del d["report"]
        out.append(d)
    return out


def review_queue(store, since_ts):
    """Identities with activity since the last review, with their record."""
    rows = store.q(
        "SELECT identity, count(*) AS n, min(ts) AS first, max(ts) AS last "
        "FROM (SELECT author AS identity, ts FROM variants WHERE source='api' "
        "      UNION ALL SELECT identity, ts FROM votes) "
        "WHERE ts>? GROUP BY identity ORDER BY n DESC", since_ts or 0)
    out = []
    for r in rows:
        name = r["identity"]
        i = store.q1("SELECT standing, created, note FROM identities WHERE name=?", name)
        vk = store.q1("SELECT count(*) AS n FROM variants WHERE author=? AND source='api'", name)
        acc = store.q1("SELECT count(*) AS n FROM units u JOIN variants v ON v.hash=u.accepted "
                       "WHERE v.author=? AND v.source='api'", name)
        mark = store.q1("SELECT count(*) AS n FROM karma_ledger WHERE identity=? "
                        "AND cause IN ('incompetent','vandalism')", name)
        out.append({"identity": name, "standing": i["standing"] if i else "(git/import)",
                    "submissions": vk["n"], "accepted": acc["n"],
                    "marks": mark["n"], "last_activity": r["last"],
                    "note": i["note"] if i else ""})
    return out


# ---------------------------------------------------------------- search
def do_search(store, params):
    """GET /api/search?q=<text>&[lang&limit] - SQLite FTS over keys, EN text
    and the locale's own text (bd l131: translators think in text, not keys).
    Pending proposals are indexed too (bd walh.3/T5); a row carries its
    status and, for a pending proposal, the author. The substring fallback
    runs over the FTS table itself - no joins - and LIKE metacharacters are
    escaped, so `q=%` matches a literal percent, not everything."""
    qstr = (params.get("q") or "").strip()
    lang = params.get("lang", "")
    limit = min(int(params.get("limit", 50) or 50), 200)
    try:
        offset = max(int(params.get("offset", 0) or 0), 0)
    except ValueError:
        raise ApiError(400, "bad_params", "offset is an integer")
    if not qstr:
        return {"q": qstr, "lang": lang or None, "results": [], "count": 0,
                "total": 0, "limit": limit, "offset": offset}
    if lang and lang not in locale_list(store):
        raise ApiError(404, "no_locale", f"unknown locale {lang}")
    # an FTS MATCH query; fall back to LIKE for query syntax that FTS rejects.
    # A punctuation-only token ("%", "-") tokenizes away in FTS5 and matches
    # nothing there - the escaped-LIKE fallback below answers literal
    # searches (q=% finds the printf strings), and matches nothing for
    # strings that carry no such character (qa round 7's broad-match bug)
    fts_q = " ".join('"%s"' % t.replace('"', "") for t in qstr.split())
    rows = []
    total = 0
    fts_ok = False
    try:
        where = "WHERE search MATCH ?"
        args = [fts_q]
        if lang:
            where += " AND lang=?"
            args.append(lang)
        total = store.q1("SELECT count(*) AS n FROM search " + where,
                         *args)["n"]
        sql = ("SELECT unit, lang, txt, en, status, author FROM search "
               + where + " LIMIT ? OFFSET ?")
        rows = store.q(sql, *args, limit, offset)
        fts_ok = True
    except Exception:
        rows = []
        total = 0
    if not fts_ok or (total == 0 and offset == 0):
        # substring fallback over the materialized FTS rows - the old
        # units/variants/texts join with per-row subselects took 9-18s on a
        # zero-match query (bd walh.3/N2)
        esc_q = (qstr.replace("\\", "\\\\")
                 .replace("%", "\\%").replace("_", "\\_"))
        like = f"%{esc_q}%"
        where = ("WHERE (unit LIKE ? ESCAPE '\\' OR txt LIKE ? ESCAPE '\\'"
                 " OR en LIKE ? ESCAPE '\\')")
        args = [like, like, like]
        if lang:
            where += " AND lang=?"
            args.append(lang)
        total = store.q1("SELECT count(*) AS n FROM search " + where,
                         *args)["n"]
        rows = store.q("SELECT unit, lang, txt, en, status, author FROM search "
                       + where + " LIMIT ? OFFSET ?", *args, limit, offset)
    out = []
    for r in rows:
        if r["lang"] == "en" and lang and r["unit"] in \
                {x["key"] for x in out}:
            continue
        out.append({"key": r["unit"], "lang": r["lang"],
                    "text": r["txt"] or r["en"],
                    "status": r["status"] or "accepted",
                    "author": r["author"] or None})
    # de-dup: EN-only rows collapse when the unit already appears with text
    return {"q": qstr, "lang": lang or None, "count": len(out),
            "total": total, "limit": limit, "offset": offset,
            "results": out[:limit]}


def do_tm(store, params):
    """GET /api/tm?q=&[lang&limit&fuzzy=1] - translation-memory substring
    search over accepted texts and API proposals (never old git-history rows),
    matching both the target text and the English source. fuzzy=1 accepts
    one-character typos per word (insert/delete/substitute)."""
    qstr = (params.get("q") or "").strip()
    lang = params.get("lang", "")
    limit = max(1, min(int(params.get("limit", 20) or 20), 100))
    fuzzy = str(params.get("fuzzy", "")).lower() in ("1", "true", "yes")
    if not qstr:
        raise ApiError(400, "missing_params", "q is required")
    if lang and lang not in locale_list(store):
        raise ApiError(404, "no_locale", f"unknown locale {lang}")

    def esc_like(part):
        return (part.replace("\\", "\\\\")
                .replace("%", "\\%").replace("_", "\\_"))

    def patterns(tok):
        e = esc_like(tok)
        out = [f"%{e}%"]
        if fuzzy and len(tok) >= 4:
            for i in range(len(tok)):
                # one substituted, inserted or dropped character
                out.append("%" + esc_like(tok[:i]) + "_" +
                           esc_like(tok[i + 1:]) + "%")
                out.append("%" + esc_like(tok[:i]) + "_" +
                           esc_like(tok[i:]) + "%")
                out.append("%" + esc_like(tok[:i] + tok[i + 1:]) + "%")
        return list(dict.fromkeys(out))

    sql = ("SELECT v.key, v.lang, t.body AS text, v.status, v.author, v.hash,"
           " (SELECT te.body FROM units ue JOIN variants ve ON ve.hash=ue.accepted"
           "  JOIN texts te ON te.hash=ve.text_hash"
           "  WHERE ue.key=v.key AND ue.lang='en') AS en"
           " FROM variants v JOIN texts t ON t.hash=v.text_hash"
           " WHERE (v.status='accepted' OR (v.status='proposed' AND v.source='api'))")
    args = []
    for tok in (qstr.split() if fuzzy else [qstr]):
        pats = patterns(tok)
        conds = []
        for pat in pats:
            conds.append("t.body LIKE ? ESCAPE '\\'")
            args.append(pat)
        for pat in pats:
            conds.append(
                "EXISTS (SELECT 1 FROM units ue JOIN variants ve"
                " ON ve.hash=ue.accepted JOIN texts te ON te.hash=ve.text_hash"
                " WHERE ue.key=v.key AND ue.lang='en'"
                " AND te.body LIKE ? ESCAPE '\\')")
            args.append(pat)
        sql += " AND (" + " OR ".join(conds) + ")"
    if lang:
        sql += " AND v.lang=?"
        args.append(lang)
    sql += " ORDER BY (v.status='accepted') DESC, v.ts DESC LIMIT ?"
    args.append(limit)
    rows = store.q(sql, *args)
    return {"q": qstr, "lang": lang or None, "fuzzy": fuzzy,
            "count": len(rows),
            "matches": [{"key": r["key"], "lang": r["lang"],
                         "text": r["text"], "status": r["status"],
                         "author": r["author"], "en": r["en"],
                         "variant": r["hash"]} for r in rows]}


def do_suggest(store, params):
    """GET /api/suggest?key=&lang= - grounded translation-memory hints: the
    same key in other locales, other keys sharing the English source text,
    pending proposals and matching glossary terms. Unknown keys are 404."""
    key = params.get("key", "").strip()
    lang = params.get("lang", "").strip()
    if not key or not lang:
        raise ApiError(400, "missing_params", "key and lang are required")
    if lang not in locale_list(store):
        raise ApiError(404, "no_locale", f"unknown locale {lang}")
    if store.q1("SELECT 1 FROM keys WHERE id=?", key) is None:
        raise ApiError(404, "no_key", f"unknown key {key}")
    close = close_locales(store, lang)
    rank = {c: i for i, c in enumerate(close)}
    refs = store.q(
        "SELECT u.lang, t.body AS text, v.status FROM units u"
        " JOIN variants v ON v.hash=u.accepted"
        " JOIN texts t ON t.hash=v.text_hash"
        " WHERE u.key=? AND u.lang!=? AND u.accepted IS NOT NULL"
        " ORDER BY CASE u.lang WHEN 'ru' THEN 0 WHEN 'en' THEN 1 ELSE 2 END,"
        " u.lang", key, lang)
    refs = sorted(refs, key=lambda r: (
        0 if r["lang"] in rank else 1,
        rank.get(r["lang"], 0),
        0 if r["lang"] == "ru" else 1 if r["lang"] == "en" else 2,
        r["lang"]))
    en_row = store.q1(
        "SELECT t.body AS text FROM units u"
        " JOIN variants v ON v.hash=u.accepted"
        " JOIN texts t ON t.hash=v.text_hash"
        " WHERE u.key=? AND u.lang='en'", key)
    same = []
    if en_row and en_row["text"]:
        same = store.q(
            "SELECT u.key, u.lang, t.body AS text FROM units u"
            " JOIN variants v ON v.hash=u.accepted"
            " JOIN texts t ON t.hash=v.text_hash"
            " WHERE u.lang=? AND u.key!=? AND u.accepted IS NOT NULL"
            " AND EXISTS (SELECT 1 FROM units ue"
            "  JOIN variants ve ON ve.hash=ue.accepted"
            "  JOIN texts te ON te.hash=ve.text_hash"
            "  WHERE ue.key=u.key AND ue.lang='en' AND te.body=?)"
            " LIMIT 10", lang, key, en_row["text"])
    pending = store.q(
        "SELECT v.hash, v.author, v.ts, t.body AS text FROM variants v"
        " JOIN texts t ON t.hash=v.text_hash"
        " WHERE v.key=? AND v.lang=? AND v.status='proposed'"
        " AND v.source='api' ORDER BY v.ts DESC LIMIT 10", key, lang)
    glossary = []
    if en_row and en_row["text"]:
        low = en_row["text"].lower()
        for t in store.q("SELECT term, lang, definition FROM glossary LIMIT 200"):
            if len(t["term"]) >= 3 and t["term"].lower() in low:
                glossary.append(dict(t))
    return {"key": key, "lang": lang,
            "references": [dict(r) for r in refs],
            "close_languages": close,
            "close_references": [dict(r) for r in refs if r["lang"] in rank],
            "same_source": [dict(r) for r in same],
            "pending": [dict(r) for r in pending],
            "glossary": glossary[:10]}


def page_search(store, params):
    """The search page (bd l131): FTS over keys, EN text and the locale's own
    text; every hit lands on a unit page."""
    qstr = (params.get("q") or "").strip()
    lang = params.get("lang", "") or ""
    try:
        limit = max(1, min(int(params.get("limit", 20) or 20), 200))
        offset = max(int(params.get("offset", 0) or 0), 0)
    except ValueError:
        raise ApiError(400, "bad_params", "limit and offset are integers")
    res = (do_search(store, dict(params, limit=limit, offset=offset))
           if qstr else {"results": [], "count": 0, "total": 0,
                         "limit": limit, "offset": offset})
    rows = ""
    for r in res["results"]:
        pend = ""
        if r.get("status") == "pending":
            pend = (f" <span class=warn title='a pending proposal - not the "
                    f"accepted text yet'>pending"
                    f"{': ' + esc(r['author']) if r.get('author') else ''}"
                    f"</span>")
        rlang = r["lang"]
        rtl_cls = " class=loc-text" if rlang in RTL_LOCALES else ""
        rows += (f"<tr><td><a href='/unit?key={quote(r['key'])}&lang={esc(r['lang'] if r['lang'] != 'en' else (lang or 'en'))}'>"
                 f"<code>{esc(r['key'])}</code></a></td>"
                 f"<td class=rt>{esc(r['lang'])}</td>"
                  f"<td{rtl_cls}{lang_attr(rlang)}>{esc_ml((r['text'] or '')[:160])}{pend}</td></tr>")
    empty = ('<p class=dim>nothing found - try the <a href=/work?lang=%s&status=missing>'
             'work queue</a> or a different word.</p>' % esc(lang or "ru")) \
        if qstr and not res["results"] else ""
    page_nav = pagination(params, res.get("offset", 0),
                          res.get("limit", limit), res.get("total", 0))
    body = (f"<form method=get action=/search>"
            f"<label>search <input name=q value=\"{esc(qstr)}\" size=30 enterkeyhint=search></label>"
            f" <label>lang <input name=lang size=4 value={esc(lang)} placeholder=all></label>"
            f" <input type=submit value=go></form>"
            f"<p class=dim>keys, English text and the locale's own text (quoted words "
            f"for a phrase; results open on the unit page).</p>"
            f"{page_nav}<table><tr><th>key</th><th>lang</th><th>text</th></tr>{rows}</table>"
            f"{empty}{page_nav}")
    return page("Search", body, lang=lang or "en", hide_search=True)


def ensure_search_index(store):
    """Boot migration for the FTS index: create it when missing, rebuild when
    the table predates the status/author columns (pending proposals are
    indexed since bd walh.3 - a rebuild is safe, the table is derived data)."""
    conn = store.conn()
    try:
        conn.execute(
            "CREATE VIRTUAL TABLE IF NOT EXISTS search USING fts5("
            "unit, lang UNINDEXED, txt, en, status UNINDEXED, author UNINDEXED)")
        try:
            conn.execute("SELECT status, author FROM search LIMIT 1").fetchone()
        except Exception:
            sys.stderr.write("search index: rebuilding with status columns\n")
            conn.execute("DROP TABLE search")
            conn.execute(
                "CREATE VIRTUAL TABLE IF NOT EXISTS search USING fts5("
                "unit, lang UNINDEXED, txt, en, status UNINDEXED, author UNINDEXED)")
        n = store.q1("SELECT count(*) AS n FROM search")["n"]
        if n:
            conn.commit()
            return
        rebuild_search_index(conn)
        # commit NOW: an open transaction on the boot connection holds a
        # RESERVED lock and every later write waits out its busy_timeout
        conn.commit()
    except Exception as e:  # noqa: BLE001 - an FTS-less sqlite must not kill the boot
        conn.rollback()
        sys.stderr.write(f"search index unavailable: {e}\n")


def rebuild_search_index(conn):
    """Fill the FTS table from scratch: the accepted state of every unit,
    plus one row per pending proposal (bd walh.3/T5)."""
    conn.execute("DELETE FROM search")
    conn.execute("""
        INSERT INTO search(unit, lang, txt, en, status, author)
        SELECT u.key, u.lang, COALESCE(tl.body, ''), COALESCE(te.body, ''),
               'accepted', NULL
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


def search_unit_sync(conn, key, lang):
    """Rewrite every FTS row of one unit: the accepted row and one row per
    pending proposal (bd walh.3/T5). An EN change refreshes the en column of
    every locale's row. A DB without the FTS table serves without search."""
    try:
        langs = [lang]
        if lang == "en":
            langs = [r["lang"] for r in conn.execute(
                "SELECT DISTINCT lang FROM units WHERE key=?", (key,)).fetchall()]
        for lg in langs:
            conn.execute("DELETE FROM search WHERE unit=? AND lang=?", (key, lg))
        en = ""
        erow = conn.execute(
            "SELECT t.body AS b FROM units u JOIN variants v ON v.hash=u.accepted"
            " JOIN texts t ON t.hash=v.text_hash WHERE u.key=? AND u.lang='en'",
            (key,)).fetchone()
        en = erow["b"] if erow and erow["b"] else ""
        for lg in langs:
            u = conn.execute("SELECT accepted FROM units WHERE key=? AND lang=?",
                             (key, lg)).fetchone()
            if u and u["accepted"]:
                vrow = conn.execute("SELECT text_hash FROM variants WHERE hash=?",
                                    (u["accepted"],)).fetchone()
                body = ""
                if vrow:
                    trow = conn.execute("SELECT body FROM texts WHERE hash=?",
                                        (vrow["text_hash"],)).fetchone()
                    body = trow["body"] if trow and trow["body"] else ""
                conn.execute("INSERT INTO search(unit, lang, txt, en, status) "
                             "VALUES(?,?,?,?,'accepted')", (key, lg, body, en))
            pend = conn.execute(
                "SELECT v.author AS author, t.body AS body FROM variants v"
                " JOIN texts t ON t.hash=v.text_hash"
                " WHERE v.key=? AND v.lang=? AND v.status='proposed'",
                (key, lg)).fetchall()
            for p in pend:
                conn.execute("INSERT INTO search(unit, lang, txt, en, status,"
                             " author) VALUES(?,?,?,?,'pending',?)",
                             (key, lg, p["body"] or "", en, p["author"]))
    except Exception:
        pass  # a DB without the FTS table serves without search


# ---------------------------------------------------------------- source sync
def do_source_sync(store, params, ident):
    """GET /api/source_sync?payload=<gz json>&request_id  (maintainer or
    the sync token) - the git->site snapshot: values-*/strings_all.xml of
    all locales. Diffs: new keys, changed EN (marks translations stale with
    the diff shown), removed keys (archived with history)."""
    if ident is not None and not is_maintainer(store, ident):
        raise ApiError(403, "not_maintainer", "source sync is a maintainer action")
    raw = params.get("payload", "")
    enc = params.get("encoding", "base64_gzip")
    if not raw:
        raise ApiError(400, "missing_params", "payload required")
    request_rate("source_sync", ident, params.get("_ip", ""))
    import base64
    try:
        blob = base64.b64decode(raw)
        if enc == "base64_gzip":
            blob = gzip.decompress(blob)
        snapshot = json.loads(blob.decode("utf-8"))
    except Exception as e:
        raise ApiError(400, "bad_payload", f"cannot decode payload: {e}")
    commit = snapshot.get("commit", "")
    files = snapshot.get("locales", {})   # {lang: {key: text}}
    # a DIFF payload (the sync job's cache-based snapshot) cannot declare a
    # removal: keys absent from the diff are simply unchanged - only a full
    # snapshot may archive (bd bw0k: the first diff sync wrongly marked every
    # EN unit absent)
    full_snapshot = bool(snapshot.get("full"))
    t = now()
    changed_en, new_keys, removed = [], [], []
    stale_marked = 0
    with store.write() as conn:
        old_en = {r["k"]: r["b"] for r in conn.execute(
            "SELECT u.key AS k, t.body AS b FROM units u"
            " JOIN variants v2 ON v2.hash=u.accepted"
            " JOIN texts t ON t.hash=v2.text_hash WHERE u.lang='en'").fetchall()}
        new_en = files.get("en", {})
        for key, text in new_en.items():
            fam_row = conn.execute("SELECT family FROM keys WHERE id=?", (key,)).fetchone()
            fam = fam_row["family"] if fam_row is not None else classify_fresh(key, text)
            if fam_row is None:
                # a brand-new key: missing units in all other locales
                conn.execute(
                    "INSERT INTO keys(id,family,surface,budget_limit,budget_hard,"
                    "budget_origin,base,notes) VALUES(?,?,?,?,?,?,?,?)",
                    (key, fam, checks.surface_of(key, text), None, 0,
                     "derived", None, nlg_keys.FAMILY_HELP.get(fam, "")))
                new_keys.append(key)
                search_unit_sync(conn, key, "en")
                for lang in locale_list(store):
                    if lang == "en":
                        continue
                    conn.execute("INSERT OR IGNORE INTO units VALUES(?,?,NULL,'missing',NULL,NULL,?)",
                                 (key, lang, t))
            if old_en.get(key) != text:
                h = vid("en", key, text)
                conn.execute("INSERT OR IGNORE INTO texts VALUES(?,?)",
                             (sha16(text), text))
                # a brand-new key (or an older one whose en unit row is
                # missing) needs its en unit row before the UPDATE below
                conn.execute(
                    "INSERT OR IGNORE INTO units(key,lang,accepted,status,"
                    "stale_since,en_source,state_ts) VALUES(?, 'en', NULL, "
                    "'missing', NULL, NULL, ?)", (key, t))
                prev = conn.execute("SELECT accepted FROM units WHERE key=? AND lang='en'",
                                    (key,)).fetchone()
                conn.execute(
                    "INSERT OR REPLACE INTO variants(hash,lang,key,author,ts,parent,"
                    "ref_lang,report,source,git_commit,git_seq,status,text_hash) "
                    "VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?)",
                    (h, "en", key, "(git)", t, prev["accepted"] if prev else None,
                     None, None, "git", commit, 0, "accepted", sha16(text)))
                conn.execute("UPDATE units SET accepted=?, state_ts=? WHERE key=? AND lang='en'",
                             (h, t, key))
                search_unit_sync(conn, key, "en")
                if key in old_en:
                    changed_en.append(key)
                    # Its translations become stale (bd 3w6j.3). A change to
                    # an agreement-variant EN row (alias spelling, or its
                    # removal) is not a source change: English never needs
                    # that row, the base sentence is the variant's source.
                    # A change to the base sentence stales its own units AND
                    # every agreement variant derived from it.
                    if fam != "agreement_variant":
                        target_keys = [key] + [
                            r["id"] for r in conn.execute(
                                "SELECT id FROM keys WHERE family='agreement_variant'"
                                " AND base=?", (key,)).fetchall()]
                        for tk in target_keys:
                            rows = conn.execute(
                                "SELECT lang, accepted FROM units WHERE key=?"
                                " AND lang!='en' AND status='accepted'"
                                " AND accepted IS NOT NULL", (tk,)).fetchall()
                            if not rows:
                                continue
                            conn.execute(
                                "UPDATE units SET status='stale', stale_since=? "
                                "WHERE key=? AND lang!='en' AND status='accepted'"
                                " AND accepted IS NOT NULL", (t, tk))
                            stale_marked += len(rows)
                            # the authors of the stale translations hear about it
                            for sr in rows:
                                record_event(conn, "moderation", tk, sr["lang"], "sync",
                                             {"action": "stale",
                                              "variant": sr["accepted"],
                                              "reason": "the English source changed"},
                                             addressee=variant_author(
                                                 conn, sr["accepted"]))
        if full_snapshot:
            for key in old_en:
                if key not in new_en:
                    removed.append(key)
                    # (the missing binding here hid until the first EN key
                    # removal ever hit - bd bw0k's DevourBuff_* deletion was
                    # the first)
                    conn.execute("UPDATE units SET status='absent' WHERE key=? AND lang='en'",
                                 (key,))
                    try:
                        conn.execute("DELETE FROM search WHERE unit=?", (key,))
                    except Exception:
                        pass
        # non-EN locales in the payload: the bots still commit to git during
        # the staged switch - record where git and the site diverge (the
        # exporter dry run reads this), never overwrite site-accepted state
        diverged = 0
        diverged_keys = []
        for lang, values in files.items():
            if lang == "en" or lang not in locale_list(store) or not isinstance(values, dict):
                continue
            for key, text in values.items():
                git_h = vid(lang, key, text)
                r = conn.execute("SELECT accepted FROM units WHERE key=? AND lang=?",
                                 (key, lang)).fetchone()
                if r and r["accepted"] and r["accepted"] != git_h:
                    diverged += 1
                    if len(diverged_keys) < 100:
                        diverged_keys.append(f"{lang}/{key}")
        if diverged:
            record_event(conn, "git_diverge", None, None,
                         ident["name"] if ident else "sync",
                         {"diverged_units": diverged, "commit": commit,
                          "diverged_keys": diverged_keys,
                          "diverged_keys_truncated": diverged > len(diverged_keys)})
        # self-healing: a stale unit whose recorded source revision matches
        # the current effective source again (an English change reverted, or
        # an agreement variant whose base never actually changed) is accepted
        # again. The source of an agreement variant is its base, not any
        # English row named after the variant.
        stale_cleared = 0
        for r in conn.execute(
                "SELECT key, lang, en_source FROM units WHERE lang!='en'"
                " AND status='stale' AND accepted IS NOT NULL").fetchall():
            cur_src = source_en_variant_hash(conn, r["key"])
            if cur_src and r["en_source"] and cur_src == r["en_source"]:
                conn.execute(
                    "UPDATE units SET status='accepted', stale_since=NULL,"
                    " state_ts=? WHERE key=? AND lang=?",
                    (t, r["key"], r["lang"]))
                stale_cleared += 1
                record_event(conn, "moderation", r["key"], r["lang"], "sync",
                             {"action": "unstale",
                              "reason": "the English source matches the "
                                        "accepted revision again"})
        conn.execute("INSERT INTO meta(key,value) VALUES('pinned_commit',?) "
                     "ON CONFLICT(key) DO UPDATE SET value=excluded.value", (commit,))
        record_event(conn, "source_sync", None, None, ident["name"] if ident else "sync",
                     {"commit": commit, "changed_en": len(changed_en),
                      "new": len(new_keys), "removed": len(removed),
                      "stale_marked": stale_marked,
                      "stale_cleared": stale_cleared})
    return {"synced": True, "commit": commit, "changed_en": len(changed_en),
            "new_keys": len(new_keys), "removed": len(removed),
            "stale_marked": stale_marked, "stale_cleared": stale_cleared,
            "git_diverged_units": diverged,
            "git_diverged_keys": diverged_keys}


def sha16(text):
    return hashlib.sha256(text.encode("utf-8")).hexdigest()[:16]


def classify_fresh(key, text):
    if key.endswith("_Gender"):
        return "gender_token"
    if key.endswith(("_0", "_1", "_2")):
        return "legacy_array"
    if nlg_keys.STORED_FORM.match(key):
        return "stored_form"
    if re.match(r"^Nlg_[A-Za-z0-9]+_[a-z]+$", key):
        return "plural_family"
    if nlg_keys.is_template(text):
        return "template"
    return "plain"


# ---------------------------------------------------------------- render
# the layer-2 preview: sample sentences built from the imported data. The
# honest runtime render (the headless jar sweep, bd 3w6j.9) supersedes this
# python approximation; until then the site labels it a preview.
STANDIN_KINDS = ["Rat", "Skeleton", "Gnoll", "Crab"]
STANDIN_COUNTS = [1, 2, 5, 21]
HERO = "the hero"


def standins(store, lang):
    """(name, gender, {role: text}) per stand-in kind, in the working locale
    when the locale stores the form, else EN."""
    out = []
    for kind in STANDIN_KINDS:
        name = locale_text(store, lang, kind + "_Name") or \
               locale_text(store, "en", kind + "_Name") or kind
        gender = locale_text(store, lang, kind + "_Gender") or ""
        forms = {"Objective": name, "Gen": name, "Dat": name, "Indef": name}
        for role in forms:
            f = locale_text(store, lang, f"{kind}_Name_{role}")
            if f and f != name:
                forms[role] = f
        out.append({"kind": kind, "name": name, "gender": gender, "forms": forms})
    return out


def locale_text(store, lang, key):
    u = store.q1("SELECT accepted FROM units WHERE key=? AND lang=?", key, lang)
    if u and u["accepted"]:
        return text_of(store, u["accepted"])
    return None


def plural_text(store, lang, family, count):
    cat = plural_category(lang, count)
    v = locale_text(store, lang, f"{family}_{cat}") or \
        locale_text(store, "en", f"{family}_{cat}")
    return v


def plural_category(lang, count):
    n = abs(count)
    if lang == "ar":
        if n == 0: return "zero"
        if n == 1: return "one"
        if n == 2: return "two"
        if 3 <= n % 100 <= 10: return "few"
        if 11 <= n % 100 <= 99: return "many"
        return "other"
    if lang in ("ru", "uk"):
        if n % 10 == 1 and n % 100 != 11: return "one"
        if 2 <= n % 10 <= 4 and not 12 <= n % 100 <= 14: return "few"
        return "many"
    if lang == "pl":
        if n == 1: return "one"
        if 2 <= n % 10 <= 4 and not 12 <= n % 100 <= 14: return "few"
        return "many" if (2 <= n % 10 <= 4 or n % 10 == 0) or \
                         (12 <= n % 100 <= 14) else "other"
    if lang == "he":
        if n == 1: return "one"
        if n == 2: return "two"
        return "other"
    if lang in ("fr", "pt-rBR"):
        return "one" if n in (0, 1) else "other"
    if lang in ("ja", "ko", "zh-rCN", "zh-rTW", "vi", "in", "ms", "tr", "el"):
        return "other"
    return "one" if n == 1 else "other"


SLOT_RE = re.compile(r"\{(\d+)(?::(#?[A-Za-z_0-9]+))?\}")
PRINTF_RE = re.compile(r"%(\d+)\$([@sdf])")


def render_preview(store, key, lang, text=None):
    """[{sample: sentence, args: ..., finding: ...}] for a candidate or the
    accepted text; None for keys without sample data (plain strings render
    as themselves)."""
    src = text if text is not None else locale_text(store, lang, key)
    if src is None:
        return None
    k = get_key_row(store, key)
    fam = k["family"] if k else "plain"
    kinds = standins(store, lang)
    samples = []
    findings = set()
    if fam in ("plain", "stored_form", "gender_token", "legacy_array", "alias"):
        return [{"sample": src, "args": "-", "finding": ""}]
    if fam == "template":
        has_count = any(m.group(2) and m.group(2).startswith("#")
                        for m in SLOT_RE.finditer(src))
        role_form = {"gen": "Gen", "obj": "Objective",
                     "dat": "Dat", "indef": "Indef"}

        def make_sample(st, count):
            args = {}
            local_findings = set()

            def repl(m):
                idx, role = int(m.group(1)), m.group(2) or ""
                if role.startswith("#"):
                    fam_name = role[1:]
                    text = plural_text(store, lang, fam_name, count)
                    if text is None:
                        local_findings.add(
                            f"missing_{fam_name}_{plural_category(lang, count)}")
                        return f"{{{idx}}}"
                    # a plural family is itself a {0} template ("{0} points"):
                    # substitute the sample count so the preview shows a real
                    # phrase, not a leftover slot (qa render-sample noise)
                    text = SLOT_RE.sub(
                        lambda sm: str(count)
                        if sm.group(1) == "0" and not sm.group(2) else sm.group(0),
                        text)
                    args[idx] = text
                    return text
                form = role_form.get(role)
                if form:
                    val = st["forms"].get(form) or st["name"]
                    args[idx] = f"{val} ({role})"
                    return val
                if idx == 0:
                    if key.startswith("Armor_"):
                        val = locale_text(store, lang, "Armor_Name") or "armor"
                    elif key.startswith("WndMovieTheatre"):
                        val = str(count)
                    else:
                        val = HERO
                else:
                    val = st["name"]
                args[idx] = val
                return val

            sentence = SLOT_RE.sub(repl, src)
            if SLOT_RE.search(sentence):
                local_findings.add("unfilled_slot")
            arg_s = ", ".join(f"{k}={v}" for k, v in sorted(args.items())) or "-"
            return sentence, arg_s, local_findings

        for st in kinds:
            sentence, arg_s, ff = make_sample(st, STANDIN_COUNTS[0])
            findings |= ff
            samples.append({"sample": sentence,
                            "args": f"{arg_s} ({st['name']}, {st['gender'] or '?'})",
                            "finding": ""})
        if has_count:
            for n in STANDIN_COUNTS:
                st = kinds[n % len(kinds)]
                sentence, arg_s, ff = make_sample(st, n)
                findings |= ff
                samples.append({"sample": sentence, "args": arg_s,
                                "finding": ""})
        return [{"sample": s["sample"], "args": s["args"],
                 "finding": ", ".join(sorted(findings))} if s["finding"] == "" else s
                for s in samples]
    if fam == "printf":
        typed = {"s": "the rat", "d": "3", "f": "1.5", "@": "the rat"}
        args = []
        def repl(m):
            idx, typ = int(m.group(1)), m.group(2)
            val = typed.get(typ, "?")
            args.append(f"%{idx}$={val}")
            return val
        sentence = PRINTF_RE.sub(repl, src)
        return [{"sample": sentence, "args": " ".join(args) or "-", "finding": ""}]
    if fam == "agreement_variant":
        return [{"sample": src, "args": "agreement sample",
                 "finding": "preview - the runtime renders agreement by the "
                            "subject's gender/person"}]
    return [{"sample": src, "args": "-", "finding": ""}]


SOURCE_REPO = "https://github.com/NYRDS/remixed-dungeon"
USAGE_KIND_LABEL = {
    "convention": "every entity of this family gets this string the same way",
    "definition": "the entity this string belongs to is defined in",
    "array": "the game reads these as one array",
}


def usage_commit(store):
    """The commit the usage index was taken at - what source links point to."""
    r = store.q1("SELECT value FROM meta WHERE key='usage_commit'")
    return r["value"] if r else None


def do_usage_sync(store, params, ident):
    """GET /api/usage_sync?payload=<gz json>&request_id  (maintainer) -
    all or a slice of the call-site index built from a checkout
    (build_db.py --usage-only --sync-site). The live DB is never rebuilt,
    so this is the only way usage follows the code (snap-843).

    One request line carries ~50 KB, so the index travels in slices, by
    key: {"commit", "stats", "rows", "sprites", "full", "last"}. A slice
    replaces every row of each key it carries and upserts its sprites;
    "full" (the first slice) wipes the index first; "last" writes the
    event. An interrupted sync leaves a partial index until it is rerun."""
    if ident is None or not is_maintainer(store, ident):
        raise ApiError(403, "not_maintainer", "usage sync is a maintainer action")
    raw = params.get("payload", "")
    if not raw:
        raise ApiError(400, "missing_params", "payload required")
    request_rate("usage_sync", ident, params.get("_ip", ""))
    import base64
    try:
        blob = base64.b64decode(raw)
        if params.get("encoding", "base64_gzip") == "base64_gzip":
            blob = gzip.decompress(blob)
        snapshot = json.loads(blob.decode("utf-8"))
        rows = [(r[0][:100], (r[1] or "")[:200], int(r[2] or 0), (r[3] or "")[:200],
                 (r[4] or "java")[:16],
                 r[5] if isinstance(r[5], str) else (json.dumps(r[5]) if r[5] else None))
                for r in snapshot.get("rows") or []]
        sprites = []
        for kind, png in (snapshot.get("sprites") or {}).items():
            if 0 < len(png) < 400_000:
                raw_png = base64.b64decode(png, validate=True)
                if raw_png[:4] == b"\x89PNG":
                    sprites.append((kind[:64], sqlite3.Binary(raw_png)))
    except Exception as e:
        raise ApiError(400, "bad_payload", f"cannot decode payload: {e}")
    commit = str(snapshot.get("commit", ""))[:40]
    full, last = bool(snapshot.get("full")), bool(snapshot.get("last"))
    with store.write() as conn:
        migrate_usage_ctx(store, conn)
        conn.execute("CREATE TABLE IF NOT EXISTS sprites(kind TEXT PRIMARY KEY, png BLOB)")
        if full:
            conn.execute("DELETE FROM usage")
            conn.execute("DELETE FROM sprites")
        for key in sorted({r[0] for r in rows}):
            conn.execute("DELETE FROM usage WHERE key=?", (key,))
        conn.executemany("INSERT OR REPLACE INTO usage VALUES(?,?,?,?,?,?)", rows)
        conn.executemany("INSERT OR REPLACE INTO sprites VALUES(?,?)", sprites)
        conn.execute("INSERT INTO meta(key,value) VALUES('usage_commit',?) "
                     "ON CONFLICT(key) DO UPDATE SET value=excluded.value", (commit,))
        if last:
            n_rows = conn.execute("SELECT count(*) FROM usage").fetchone()[0]
            record_event(conn, "usage_sync", None, None, ident["name"],
                         {"commit": commit, "rows": n_rows,
                          "sprites": conn.execute("SELECT count(*) FROM sprites").fetchone()[0],
                          "stats": snapshot.get("stats")})
    return {"synced": True, "commit": commit, "rows": len(rows),
            "sprites": len(sprites), "full": full, "last": last}


def migrate_usage_ctx(store, conn=None):
    """Databases built before the context column (snap-843) get it here.
    Idempotent; pass a write transaction to run inside one."""
    if conn is not None:
        have = {r["name"] for r in conn.execute("PRAGMA table_info(usage)").fetchall()}
        if "ctx" not in have:
            conn.execute("ALTER TABLE usage ADD COLUMN ctx TEXT")
        return
    with store.write() as c:
        migrate_usage_ctx(store, c)


def source_link(store, rel, line):
    """file:line as a link into the game repo at the indexed commit; the
    visible label stays short on phones, the full path is in the title."""
    full = f"{rel}:{line}"
    short = f"{os.path.basename(rel)}:{line}"
    sha = usage_commit(store)
    if not sha or rel.startswith("/") or ".." in rel:
        return f'<code title="{esc(full)}">{esc(short)}</code>'
    return (f'<a href="{SOURCE_REPO}/blob/{esc(sha)}/{esc(rel)}#L{int(line)}" '
            f'target=_blank rel=noopener title="{esc(full)}">'
            f'<code>{esc(short)}</code></a>')


ENTITY_SUFFIX = re.compile(r"_(Name_Objective|Name_Gen|Name|Desc|Info\d*|Gender|Txt)$")


def entity_picture(store, key):
    """<img> for the entity the key belongs to (snap-3xa): the kind its
    definition/descriptor row names, else the key's own <Kind> head, when
    the sync carried a picture for it."""
    stems = [os.path.basename(r["file"]).rsplit(".", 1)[0]
             for r in store.q("SELECT file FROM usage WHERE key=? AND kind IN "
                              "('definition', 'json') ORDER BY file LIMIT 6", key)]
    m = ENTITY_SUFFIX.search(key)
    if m and m.group(0) != key:
        stems.append(key[:-len(m.group(0))])
    for stem in dict.fromkeys(stems):
        row = store.q1("SELECT png FROM sprites WHERE kind=?", stem)
        if row and row["png"]:
            return (f'<a href="/sprite?kind={quote(stem)}" class=ent title="the entity '
                    f'{esc(stem)} in the game"><img src="/sprite?kind={quote(stem)}" '
                    f'alt="picture of {esc(stem)} in the game"></a>')
    return ""


def serve_sprite(store, params):
    """GET /sprite?kind= - the entity picture; an index is one commit."""
    row = store.q1("SELECT png FROM sprites WHERE kind=?", (params.get("kind", "") or "")[:64])
    if not row or not row["png"]:
        raise ApiError(404, "no_sprite", "no picture for this entity")
    return row["png"], "image/png"


def usage_base_key(store, key):
    """The base key whose call sites stand for a key the game derives at
    runtime: an agreement variant uses its base sentence; a stored form uses
    the base entity's <Kind>_Name."""
    k = get_key_row(store, key)
    if k is None:
        return None
    fam = k["family"]
    if fam == "agreement_variant":
        return source_key_of(store, key)
    if fam == "stored_form":
        m = nlg_keys.STORED_FORM.match(key)
        kind = m.group("kind") if m else (k["base"] or "")
        return f"{kind}_Name" if kind else None
    return None


def usage_rows_for_unit(store, key, limit=200):
    """Usage rows for a unit: its own call sites, or for a derived key
    (agreement variant, stored form) its base key's call sites. Returns
    (rows, inherited_from)."""
    rows = store.q("SELECT * FROM usage WHERE key=? ORDER BY file, line LIMIT ?",
                   key, limit)
    inherited_from = None
    if not rows:
        sk = usage_base_key(store, key)
        if sk and sk != key:
            rows = store.q("SELECT * FROM usage WHERE key=? ORDER BY file, line LIMIT ?",
                           sk, limit)
            if rows:
                inherited_from = sk
    return rows, inherited_from


def usage_fallback(store, key, lang=None):
    """Explicit layer-1 fallback for a derived key the code never looks up
    directly (gender token, stored form): name the entity and its
    <Kind>_Name and explain how the game computes the value from that name.
    Returns a dict, or None for families without such a fallback."""
    k = get_key_row(store, key)
    if k is None:
        return None
    fam = k["family"]
    role = None
    if fam == "gender_token":
        m = re.match(r"^(.+)_Gender$", key)
        if not m:
            return None
        kind = m.group(1)
        explanation = (
            f"{key} is the grammatical gender token of the entity {kind}: "
            f"it is computed from the localized name {kind}_Name (the name's "
            f"gender in this locale) and drives the name's declension and "
            f"agreement. The game never shows this token and has no direct "
            f"call site for it.")
    elif fam == "stored_form":
        m = nlg_keys.STORED_FORM.match(key)
        kind = (m.group("kind") if m else
                (k["base"] or key.split("_Name_", 1)[0]))
        role = m.group("role") if m else None
        if not kind:
            return None
        role_txt = f" for the {role} role" if role else ""
        explanation = (
            f"{key} is a stored grammatical form of the entity {kind}: the "
            f"game inflects the localized name {kind}_Name{role_txt} at "
            f"runtime and uses that form where the name is needed. It has no "
            f"direct call site of its own: the code uses the base name's call "
            f"sites (shown here when present).")
    else:
        return None
    name_key = f"{kind}_Name"
    return {
        "kind": fam,
        "entity": kind,
        "role": role,
        "name_key": name_key,
        "name_en": unit_en_text(store, name_key),
        "name_lang": locale_text(store, lang, name_key) if lang else None,
        "explanation": explanation,
    }


def usage_fallback_html(fb, lang=None):
    """The visible layer-1 explanation for a derived key."""
    name_link = (f'<a href=/unit?key={quote(fb["name_key"])}'
                 f'&lang={quote(lang or "en")}><code>{esc(fb["name_key"])}</code></a>')
    entity_link = f'<a href=/keys?q={quote(fb["entity"] + "_")}><b>{esc(fb["entity"])}</b></a>'
    names = []
    if fb.get("name_lang"):
        names.append(f'<span{lang_attr(lang) if lang else ""}>{esc_ml(fb["name_lang"])}</span>')
    if fb.get("name_en") and fb.get("name_en") != fb.get("name_lang"):
        names.append(f'<span class=en>{esc_ml(fb["name_en"])}</span>')
    name_txt = (" (" + " / ".join(names) + ")") if names else ""
    role = f' role: <code>{esc(fb["role"])}</code>' if fb.get("role") else ""
    return (f'<li><span class=badge>derived from name</span> '
            f'{entity_link} · {name_link}{name_txt}{role}<br>'
            f'{esc(fb["explanation"])}</li>')


def usage_block(store, key, lang=None):
    """The "usage in the game" list of the unit page: every call site with
    its surrounding lines, the entity conventions behind keys no text scan
    sees, an explicit derived-layer fallback for gender tokens/stored forms,
    and an honest line for a key nothing references."""
    rows, inherited_from = usage_rows_for_unit(store, key, 200)
    fb = usage_fallback(store, key, lang)
    fb_html = usage_fallback_html(fb, lang) if fb else ""
    if not rows:
        if fb:
            return fb_html, 1
        return ('<li class=dim>no reference found in the game\'s code - unused, '
                'or assembled at runtime in a way the index does not know</li>'), 0
    inherited_note = ""
    if inherited_from:
        k_row = get_key_row(store, key)
        if k_row and k_row["family"] == "stored_form":
            inherited_note = (
                f'<li class=dim>this stored form is derived at runtime from '
                f'the base name <a href=/unit?key={quote(inherited_from)}'
                f'&lang={quote(lang or "en")}><code>{esc(inherited_from)}</code>'
                f'</a> - the call sites below are the base name\'s.</li>')
        else:
            inherited_note = (
                f'<li class=dim>this key is assembled at runtime from the base '
                f'<a href=/unit?key={quote(inherited_from)}><code>{esc(inherited_from)}</code></a> '
                f'(chosen by the subject\'s grammar) - the call sites below are '
                f'the base key\'s.</li>')
    order = {"java": 0, "lua": 0, "res": 0, "json": 0, "array": 1, "convention": 2,
             "definition": 3}
    rows = sorted(rows, key=lambda r: (order.get(r["kind"], 9), r["file"], r["line"]))
    total, shown, files_seen, out = len(rows), 0, set(), []
    for r in rows:
        if shown >= 25:
            break
        kind = r["kind"] or "java"
        link = source_link(store, r["file"], r["line"])
        snippet = esc(r["snippet"] or "")
        if kind in ("java", "lua", "res", "json"):
            # an action id: the game shows the VALUE as the button's label
            # (item windows look each action up as a string) - the call
            # site reads like a constant and hides that
            ctx = ""
            note = ""
            if key.startswith("AC_"):
                note = ('<br><span class=dim>this names an action; its text is the '
                        'label of that action\'s button</span>')
            try:
                c = json.loads(r["ctx"]) if r["ctx"] else None
            except ValueError:
                c = None
            if c and (c.get("b") or c.get("a")):
                lines = ([f'<span class=dim>{esc(ln) or "&nbsp;"}</span>' for ln in c.get("b", [])]
                         + [f"<mark>{snippet or '&nbsp;'}</mark>"]
                         + [f'<span class=dim>{esc(ln) or "&nbsp;"}</span>' for ln in c.get("a", [])])
                ctx = ("<details class=ctx><summary>context</summary><pre>"
                       + "\n".join(lines) + "</pre></details>")
            out.append(f"<li>{link}<br><code>{snippet}</code>{note}{ctx}</li>")
        elif kind == "definition":
            stem = os.path.basename(r["file"]).rsplit(".", 1)[0]
            out.append(f'<li class=dim>{USAGE_KIND_LABEL[kind]} {link} '
                       f'(<code>{esc(stem)}</code>)</li>')
        else:
            # one row per site: the index already keeps one site per file
            if (kind, r["file"]) in files_seen:
                continue
            files_seen.add((kind, r["file"]))
            out.append(f'<li class=dim>{USAGE_KIND_LABEL[kind]}: {link}<br>'
                       f'<code>{snippet}</code></li>')
        shown += 1
    if total > shown:
        out.append(f'<li class=dim>+{total - shown} more sites in the index</li>')
    return inherited_note + fb_html + "".join(out), total + (1 if fb else 0)


# ------------------------------------------------------- in-game pictures (snap-4bq)
# the captured windows (capture_shots.py) are static files next to the
# code; only the index key -> picture + rect lives in the DB
SHOTS_DIR = os.path.join(_HERE, "shots")
SHOTS_SHOWN = 3    # pictures per unit page
SHOT_FILE = re.compile(r"^shots/([a-z]{2,3}(?:-r[A-Z]{2})?)/(landscape|portrait)/([A-Za-z0-9_]+)\.png$")


def do_shots_sync(store, params, ident):
    """GET /api/shots_sync?payload=<gz json>&request_id  (maintainer) - the
    screenshot index of one language+orientation from capture_shots.py:
    {commit, lang, orient, shots:[{wnd, w, h, overflow, keys:[{key, text,
    x, y, w, h, scrolled}]}]}. Replaces that language+orientation whole."""
    if ident is None or not is_maintainer(store, ident):
        raise ApiError(403, "not_maintainer", "shots sync is a maintainer action")
    raw = params.get("payload", "")
    if not raw:
        raise ApiError(400, "missing_params", "payload required")
    request_rate("shots_sync", ident, params.get("_ip", ""))
    import base64
    try:
        blob = base64.b64decode(raw)
        if params.get("encoding", "base64_gzip") == "base64_gzip":
            blob = gzip.decompress(blob)
        snap = json.loads(blob.decode("utf-8"))
        lang, orient, commit = str(snap["lang"]), str(snap["orient"]), str(snap.get("commit", ""))
        shots_in = snap.get("shots") or []
        if not re.fullmatch(r"[a-z]{2,3}(?:-r[A-Z]{2})?", lang) or \
                orient not in ("landscape", "portrait"):
            raise ValueError("bad lang/orient")
        if len(shots_in) > 3000:
            raise ValueError("too many shots")
    except Exception as e:
        raise ApiError(400, "bad_payload", f"cannot decode payload: {e}")
    n_keys = 0
    with store.write() as conn:
        create_shots_tables(conn)
        conn.execute("DELETE FROM shot_keys WHERE shot_id IN "
                     "(SELECT id FROM shots WHERE lang=? AND orient=?)", (lang, orient))
        conn.execute("DELETE FROM shots WHERE lang=? AND orient=?", (lang, orient))
        for sh in shots_in:
            wnd = re.sub(r"[^A-Za-z0-9_]", "", str(sh.get("wnd", "")))[:64]
            if not wnd:
                continue
            # the file path is derived, never taken from the payload
            cur = conn.execute(
                "INSERT INTO shots(lang, orient, wnd, file, w, h, overflow, git_commit) "
                "VALUES(?,?,?,?,?,?,?,?)",
                (lang, orient, wnd, f"shots/{lang}/{orient}/{wnd}.png",
                 int(sh.get("w") or 0), int(sh.get("h") or 0),
                 (sh.get("overflow") or "")[:300], commit[:40]))
            sid = cur.lastrowid
            for k in sh.get("keys") or []:
                key = str(k.get("key") or "")[:100]
                if not key:
                    continue
                conn.execute(
                    "INSERT INTO shot_keys(shot_id, key, x, y, w, h, text, scrolled,"
                    " max_width, natural_width, lines, scale)"
                    " VALUES(?,?,?,?,?,?,?,?,?,?,?,?)",
                    (sid, key, int(k.get("x") or 0), int(k.get("y") or 0),
                     int(k.get("w") or 0), int(k.get("h") or 0),
                     (k.get("text") or "")[:160], 1 if k.get("scrolled") else 0,
                     k.get("maxWidth"), k.get("natural_width"),
                     k.get("lines"), k.get("scale")))
                n_keys += 1
        record_event(conn, "shots_sync", None, None, ident["name"],
                     {"lang": lang, "orient": orient, "shots": len(shots_in),
                      "keys": n_keys, "commit": commit})
    return {"synced": True, "lang": lang, "orient": orient,
            "shots": len(shots_in), "texts": n_keys, "commit": commit}


def create_shots_tables(conn):
    conn.execute("CREATE TABLE IF NOT EXISTS shots(id INTEGER PRIMARY KEY, lang TEXT, "
                 "orient TEXT, wnd TEXT, file TEXT, w INT, h INT, overflow TEXT, git_commit TEXT)")
    conn.execute("CREATE TABLE IF NOT EXISTS shot_keys(shot_id INT, key TEXT, "
                 "x INT, y INT, w INT, h INT, text TEXT, scrolled INT,"
                 " max_width REAL, natural_width REAL, lines INT, scale REAL)")
    have = {r[1] for r in conn.execute("PRAGMA table_info(shot_keys)").fetchall()}
    for col, typ in (("max_width", "REAL"), ("natural_width", "REAL"),
                     ("lines", "INT"), ("scale", "REAL")):
        if col not in have:
            conn.execute(f"ALTER TABLE shot_keys ADD COLUMN {col} {typ}")
    conn.execute("CREATE INDEX IF NOT EXISTS shot_keys_key ON shot_keys(key, shot_id)")
    conn.execute("CREATE INDEX IF NOT EXISTS shots_lang ON shots(lang, orient)")


def serve_shot(store, path):
    """GET /shots/<lang>/<orient>/<wnd>.png - a captured window."""
    m = SHOT_FILE.match(path.lstrip("/"))
    if not m:
        raise ApiError(404, "no_shot", "no such picture")
    full = os.path.join(SHOTS_DIR, *m.groups()[0:1], m.group(2), m.group(3) + ".png")
    if not os.path.isfile(full):
        raise ApiError(404, "no_shot", "picture not deployed")
    with open(full, "rb") as f:
        return f.read(), "image/png"


def shots_block(store, key, lang):
    """The captured windows that render this key in the working locale (an
    English picture when that locale has none), the key's own text
    outlined. Returns (html, n)."""
    out, n = "", 0
    langs = [lang] if lang == "en" else [lang, "en"]
    for lg in langs:
        if n >= SHOTS_SHOWN:
            break
        # the window where the text is largest first: the most readable one
        rows = store.q(
            "SELECT s.id, s.file, s.w, s.h, s.wnd, s.orient, s.overflow, "
            "k.x AS kx, k.y AS ky, k.w AS kw, k.h AS kh FROM shot_keys k "
            "JOIN shots s ON s.id=k.shot_id "
            "WHERE k.key=? AND s.lang=? ORDER BY k.w * k.h DESC, s.orient LIMIT ?",
            key, lg, 3 * SHOTS_SHOWN)
        if not rows:
            continue
        by_shot = {}
        for r in rows:
            by_shot.setdefault(r["id"], []).append(r)
        for sid, occ in by_shot.items():
            r0 = occ[0]
            if not os.path.isfile(os.path.join(SHOTS_DIR, *r0["file"].split("/")[1:])):
                continue
            boxes = "".join(
                f'<span class=hl style="left:{x / r0["w"] * 100:.2f}%;'
                f'top:{y / r0["h"] * 100:.2f}%;width:{w / r0["w"] * 100:.2f}%;'
                f'height:{h / r0["h"] * 100:.2f}%"></span>'
                for x, y, w, h in ((o["kx"], o["ky"], o["kw"], o["kh"]) for o in occ)
                if r0["w"] and r0["h"])
            note = f' <span class=warn>{esc(r0["overflow"])[:120]}</span>' if r0["overflow"] else ""
            where = "English picture - this language has no capture yet" \
                if lg != lang else ""
            # the boxes are percentages of the PICTURE: they and the img sit
            # in one relative wrapper, not the figure (whose caption would
            # stretch every top/height)
            out += (f'<figure class=shot><span class=pic><img src="/{esc(r0["file"])}" width="{r0["w"]}" '
                    f'height="{r0["h"]}" alt="the {esc(r0["wnd"])} window in the game" '
                    f'loading=lazy>{boxes}</span>'
                    f'<figcaption>{esc(r0["wnd"])} ({esc(lg)}, {esc(r0["orient"])})'
                    f'{(" - " + where) if where else ""}{note}</figcaption></figure>')
            n += 1
            if n >= SHOTS_SHOWN:
                break
    return out, n


def do_render(store, params):
    """GET /api/render?key&lang[&ref][&text] - the preview sentences of the
    accepted text, a candidate text, and every challenger."""
    key, lang = params.get("key", ""), params.get("lang", "")
    if not (key and lang):
        raise ApiError(400, "missing_params", "key and lang required")
    out = {"key": key, "lang": lang, "preview": True}
    cand = params.get("text")
    if cand:
        out["candidate"] = render_preview(store, key, lang, cand.strip())
    out["accepted"] = render_preview(store, key, lang)
    vars_ = []
    for v in variants_of(store, key, lang):
        if v["status"] != "proposed":
            continue
        vars_.append({"variant": v["hash"], "author": v["author"], "score": v["score"],
                      "samples": render_preview(store, key, lang, v["body"])})
    out["variants"] = vars_
    return out


# ---------------------------------------------------------------- work queue
def do_work(store, params):
    """GET /api/work?lang&[status&family&surface&over_budget&ref&limit&offset&key]
    The work queue: missing / stale / contested / over-budget units, ordered
    by visibility (button labels before long descriptions). ref=<locale>
    selects by the pivot: present in <ref>, missing in lang. limit caps at
    200; the response carries `total` (the whole queue) and `has_more`
    (bd qpju: the queue depth must be knowable)."""
    lang = params.get("lang", "")
    if not lang or lang not in locale_list(store):
        raise ApiError(400, "bad_lang", "lang=<locale> is required")
    status = params.get("status", "missing")
    family = params.get("family", "")
    surface = params.get("surface", "")
    over_budget = params.get("over_budget") in ("1", "true")
    ref = params.get("ref", "")
    key_filter = params.get("key", "").strip()
    limit = min(int(params.get("limit", PAGE_SIZE)), 200)
    offset = max(int(params.get("offset", 0)), 0)
    refq = ref or default_ref(store, lang) or "ru"
    close = close_locales(store, lang)
    # EN is also over its surface limit -> not work (bd rfm2): the finding is
    # a warning and the queue splits it out (see work_over_budget)
    if over_budget:
        return work_over_budget(store, lang, limit, offset,
                                refq if ref else None,
                                include=params.get("include", ""))
    where = ["k.id NOT IN (SELECT id FROM keys WHERE family IN "
             "('gender_token','legacy_array','plural_family'))"]
    # Agreement variants take their English source from the base sentence,
    # not from an English row named like the variant. Blocked units (an
    # empty or removed EN source) stay out of every queue (bd bw0k); an
    # agreement variant whose base is present is not blocked.
    src_key_sql = ("CASE WHEN k.family='agreement_variant' "
                   "THEN COALESCE(k.base, u.key) ELSE u.key END")
    blocked_sql = (
        "(CASE WHEN k.family='agreement_variant' THEN NOT EXISTS ("
        "SELECT 1 FROM units su JOIN variants sv ON sv.hash=su.accepted"
        " JOIN texts st ON st.hash=sv.text_hash"
        " WHERE su.lang='en' AND su.status!='absent'"
        " AND su.key=COALESCE(k.base, u.key)"
        " AND trim(COALESCE(st.body,''))!='') ELSE EXISTS ("
        "SELECT 1 FROM units eu2"
        " LEFT JOIN variants ev2 ON ev2.hash=eu2.accepted"
        " LEFT JOIN texts et2 ON et2.hash=ev2.text_hash"
        " WHERE eu2.lang='en' AND eu2.key=u.key"
        " AND (eu2.accepted IS NULL OR eu2.status='absent'"
        " OR trim(COALESCE(et2.body,''))='')) END)")
    # stored forms have no EN source by design (English carries no stored
    # forms) - they stay in the queues when the locale carries the role
    where.append("(k.family='stored_form' OR NOT " + blocked_sql + ")")
    args = []
    if ref:
        where.append("u.lang=?")
        args.append(lang)
        where.append("(SELECT accepted FROM units r WHERE r.key=u.key AND r.lang=?) IS NOT NULL")
        args.append(ref)
        where.append("u.accepted IS NULL")
    else:
        where.append("u.lang=?")
        args.append(lang)
    if status:
        where.append("u.status=?")
        args.append(status)
    if family:
        where.append("k.family=?")
        args.append(family)
    if surface:
        where.append("k.surface=?")
        args.append(surface)
    if params.get("native") in ("1", "true"):
        # grammar forms a non-speaker should not guess (bd rwsc)
        where.append("k.family IN ('agreement_variant','stored_form')")
    pending_filter = params.get("pending") in ("1", "true")
    if pending_filter:
        # only units that already have a pending proposal (bd walh.5/T8:
        # agents must not duplicate work another proposal covers)
        where.append("EXISTS(SELECT 1 FROM variants pv WHERE pv.key=u.key"
                     " AND pv.lang=u.lang AND pv.status='proposed')")
    if key_filter:
        where.append(
            "(u.key LIKE ? OR EXISTS(SELECT 1 FROM variants kv"
            " JOIN texts kt ON kt.hash=kv.text_hash"
            " WHERE kv.hash=(SELECT x.accepted FROM units x"
            "  WHERE x.lang='en' AND x.key=" + src_key_sql + ")"
            " AND kt.body LIKE ?))")
        args.extend([f"%{key_filter}%", f"%{key_filter}%"])
    order = ("CASE k.surface WHEN 'button' THEN 0 WHEN 'tab' THEN 1 "
             "WHEN 'title' THEN 2 WHEN 'label' THEN 3 WHEN 'log' THEN 4 "
             "ELSE 5 END, k.id")
    sql = ("SELECT u.key, u.status, k.family, k.surface, k.budget_limit,"
           " k.base AS base, ve.text_hash AS en_th, vr.text_hash AS ref_th"
           " FROM units u JOIN keys k ON k.id=u.key"
           " LEFT JOIN units eu ON eu.lang='en' AND eu.key=" + src_key_sql +
           " LEFT JOIN variants ve ON ve.hash=eu.accepted"
           " LEFT JOIN variants vr ON vr.hash=(SELECT r.accepted FROM units r"
           "   WHERE r.key=u.key AND r.lang=?)"
           f" WHERE {' AND '.join(where)} ORDER BY {order} LIMIT ? OFFSET ?")
    rows = store.q(sql, refq, *args, limit, offset)
    total_row = store.q1(
        "SELECT count(*) AS n FROM units u JOIN keys k ON k.id=u.key"
        f" WHERE {' AND '.join(where)}", *args)
    total = total_row["n"] if total_row else 0
    # pending proposals per queued unit + the queue-wide count (bd walh.5/T8)
    pend_rows = store.q(
        "SELECT key, count(*) AS n FROM variants WHERE lang=? AND "
        "status='proposed' GROUP BY key", lang)
    pend_map = {r["key"]: r["n"] for r in pend_rows}
    with_pending_row = store.q1(
        "SELECT count(*) AS n FROM units u JOIN keys k ON k.id=u.key"
        f" WHERE {' AND '.join(where)} AND EXISTS(SELECT 1 FROM variants pv"
        " WHERE pv.key=u.key AND pv.lang=u.lang AND pv.status='proposed')",
        *args)
    wf = width_fn_for(store)
    texts_cache = {}
    amap = alias_en_map(store)

    def body_of(th):
        if th is None:
            return None
        if th not in texts_cache:
            row = store.q1("SELECT body FROM texts WHERE hash=?", th)
            texts_cache[th] = row["body"] if row else None
        return texts_cache[th]

    out = []
    for r in rows:
        en = body_of(r["en_th"])
        if r["key"] in amap:
            en = amap[r["key"]]
        reft = body_of(r["ref_th"])
        item = {"key": r["key"], "status": r["status"], "family": r["family"],
                "surface": r["surface"], "en": en,
                "en_width": wf(en or "", "en"),
                "pending": pend_map.get(r["key"], 0),
                "ref": {refq: reft} if reft else {}}
        if r["family"] == "agreement_variant":
            item["en_source_key"] = (r["base"] or
                                     nlg_keys.agreement_base(r["key"]))
            item["en_explanation"] = agreement_source_note(store, lang, r["key"])
        out.append(item)
    close_refs = {it["key"]: {} for it in out}
    if close and out:
        keys = [it["key"] for it in out]
        qmarks = ",".join("?" for _ in keys)
        lmarks = ",".join("?" for _ in close)
        ref_rows = store.q(
            "SELECT u.key AS key, u.lang AS lang, t.body AS text"
            " FROM units u JOIN variants v ON v.hash=u.accepted"
            " JOIN texts t ON t.hash=v.text_hash"
            f" WHERE u.key IN ({qmarks}) AND u.lang IN ({lmarks})",
            *keys, *close)
        for rr in ref_rows:
            close_refs.setdefault(rr["key"], {})[rr["lang"]] = rr["text"]
    for it in out:
        it["close_refs"] = close_refs.get(it["key"], {})
    return {"lang": lang, "status": status, "ref": ref or None,
            "suggested_ref": refq,
            "close_languages": close,
            "count": len(out), "total": total,
            "with_pending": with_pending_row["n"] if with_pending_row else 0,
            "pending_only": pending_filter,
            "limit": limit, "offset": offset,
            "has_more": offset + len(out) < total,
            "units": out}


def work_over_budget(store, lang, limit, offset, ref=None, include=None):
    """Over budget = the accepted text overruns its surface limit. Split
    (bd rfm2): units whose English source is itself over the limit are not
    work - they come back in `en_also_over` (with include=en_also_over they
    are the main list instead); `units` carries the genuine overflow."""
    wf = width_fn_for(store)
    amap = alias_en_map(store)
    order = ("CASE k.surface WHEN 'button' THEN 0 WHEN 'tab' THEN 1 "
             "WHEN 'title' THEN 2 WHEN 'label' THEN 3 WHEN 'log' THEN 4 "
             "ELSE 5 END, k.id")
    refq = ref or default_ref(store, lang) or "ru"
    ob, en_over = [], []
    for r2 in store.q(
            "SELECT u.key, u.status, k.family, k.surface, k.budget_limit,"
            " k.budget_hard, k.layout,"
            " k.base AS base, t.body AS cur, te.body AS en_raw"
            " FROM units u JOIN keys k ON k.id=u.key"
            " LEFT JOIN variants v2 ON v2.hash=u.accepted"
            " LEFT JOIN texts t ON t.hash=v2.text_hash"
            " LEFT JOIN units eu ON eu.lang='en' AND eu.key="
            "  CASE WHEN k.family='agreement_variant'"
            "   THEN COALESCE(k.base, u.key) ELSE u.key END"
            " LEFT JOIN variants ve ON ve.hash=eu.accepted"
            " LEFT JOIN texts te ON te.hash=ve.text_hash"
            " WHERE u.lang=? AND u.accepted IS NOT NULL AND k.budget_limit IS NOT NULL"
            " ORDER BY " + order, lang):
        cur = r2["cur"]
        en_disp = amap.get(r2["key"], r2["en_raw"])
        lim = r2["budget_limit"] or 0
        layout = r2["layout"] or ""
        wf_target = lambda t: wf(t, lang)  # noqa: E731
        wf_en = lambda t: wf(t, "en")  # noqa: E731
        w = wf_target(cur)
        en_w = wf_en(en_disp or "")
        if not checks.budget_overflows(
                cur, en_disp or "", lim, bool(r2["budget_hard"]),
                layout, wf_target, wf_en):
            continue
        item = {"key": r2["key"], "status": r2["status"],
                "family": r2["family"], "surface": r2["surface"],
                "layout": layout, "width": w, "limit": r2["budget_limit"],
                "text": cur, "en": en_disp or "", "en_width": en_w}
        reft = locale_text(store, refq, r2["key"])
        item["ref"] = {refq: reft} if reft else {}
        if layout == "wrap" and lim:
            item["lines"] = checks.wrap_lines(cur, wf_target, lim)
            item["en_lines"] = (checks.wrap_lines(en_disp, wf_en, lim)
                                if en_disp else 1)
        # a wrap surface has no natural-width limit: its overflow is lines
        # against the source, so the English cannot be "also over" that way
        if layout != "wrap" and en_w > lim:
            item["en_over"] = True
            en_over.append(item)
        else:
            ob.append(item)
    ob.sort(key=lambda d: -(d["width"] - d["limit"]))
    en_over.sort(key=lambda d: -(d["width"] - d["limit"]))
    if include == "en_also_over":
        main, other = en_over, ob
    else:
        main, other = ob, en_over
    page = main[offset:offset + limit]
    return {"lang": lang, "status": "over_budget", "ref": ref or None,
            "suggested_ref": refq,
            "count": len(page), "total": len(main),
            "limit": limit, "offset": offset,
            "has_more": offset + len(page) < len(main),
            "en_also_over_count": len(en_over),
            "units": page,
            "other_units_count": len(other)}


FORM_FAMILIES = {"agreement_variant", "stored_form", "plural_family",
                 "gender_token", "legacy_array"}
WORK_STATUSES = ("accepted", "missing", "stale", "contested", "proposed")


def _orphan_family(key, known_keys):
    """The key family of a unit whose key has no row in `keys` - locale-only
    stored forms, plural-family categories and agreement variants can predate
    the keys row. Mirrors build_db/nlg_keys classification."""
    if key.endswith("_Gender"):
        return "gender_token"
    if key.endswith(("_0", "_1", "_2")):
        return "legacy_array"
    if nlg_keys.STORED_FORM.match(key):
        return "stored_form"
    if re.match(r"^Nlg_[A-Za-z0-9]+_(?:zero|one|two|few|many|other)$", key):
        return "plural_family"
    if nlg_keys.agreement_suffix(key) and nlg_keys.agreement_base(key) in known_keys:
        return "agreement_variant"
    return "plain"


def _status_counts(store, lang=None):
    """{lang: {status: count}} in one grouped pass (or one locale only)."""
    sql = "SELECT lang, status, count(*) AS n FROM units"
    args = []
    if lang is not None:
        sql += " WHERE lang=?"
        args.append(lang)
    sql += " GROUP BY lang, status"
    out = {}
    for row in store.q(sql, *args):
        out.setdefault(row["lang"], {})[row["status"]] = row["n"]
    return out


def _work_form_counts(store, lang=None):
    """Work units in FORM_FAMILIES per locale (the `form` side of
    base/form). migrate_locale_only_keys gives every non-plain orphan key a
    `keys` row at startup, so remaining orphans are plain and never form."""
    fam_ph = ",".join("?" * len(FORM_FAMILIES))
    work_ph = ",".join("?" * len(WORK_STATUSES))
    sql = ("SELECT u.lang AS lang, count(*) AS n FROM units u"
           " WHERE u.status IN (%s)"
           " AND u.key IN (SELECT id FROM keys WHERE family IN (%s))"
           % (work_ph, fam_ph))
    args = list(WORK_STATUSES) + sorted(FORM_FAMILIES)
    if lang is not None:
        sql += " AND u.lang=?"
        args.append(lang)
    sql += " GROUP BY u.lang"
    return {r["lang"]: r["n"] for r in store.q(sql, *args)}


def _missing_family_counts(store, lang=None, langs=None):
    """Missing units per locale by family (the dashboard's table). One
    indexed query per locale keeps it off the full-table join."""
    out = {}
    targets = [lang] if lang is not None else (langs or locale_list(store))
    for one in targets:
        rows = store.q(
            "SELECT k.family AS f, count(*) AS n FROM units u"
            " JOIN keys k ON k.id=u.key WHERE u.lang=? AND u.status='missing'"
            " GROUP BY k.family", one)
        if rows:
            out[one] = {r["f"]: r["n"] for r in rows}
    return out


def _stats_row(lang, counts, form_n, missing_fam):
    """One locale's stats row from its status, form and family counts."""
    total = sum(counts.values())
    absent = counts.get("absent", 0)
    generated = counts.get("generated", 0)
    covered = counts.get("covered", 0)
    # A unit that is absent (key not in the EN source), generated (a form
    # produced automatically) or covered (the base serves for this locale)
    # is not translation work. Keep it in `total`, but leave it out of the
    # work units and the done denominator: otherwise English (the source
    # language) reports 75% instead of 100%.
    work = max(total - absent - generated - covered, 0)
    accepted = counts.get("accepted", 0)
    done = int(100 * accepted / work) if work else 0
    # Per-language work units split into base strings and grammatical forms
    # (stored forms, agreement variants, generated families).
    form = min(form_n, work)
    base = work - form
    return {"locale": lang, "total": total, "accepted": accepted,
            "missing": counts.get("missing", 0),
            "stale": counts.get("stale", 0),
            "contested": counts.get("contested", 0),
            "covered": covered, "absent": absent,
            "generated": generated, "work": work, "base": base,
            "form": form, "done": done,
            "missing_by_family": dict(missing_fam)}


def stats_for_locale(store, lang):
    """One locale's stats row without scanning all other languages."""
    counts = _status_counts(store, lang).get(lang, {})
    form = _work_form_counts(store, lang).get(lang, 0)
    missing_fam = _missing_family_counts(store, lang=lang).get(lang, {})
    return _stats_row(lang, counts, form, missing_fam)


def do_stats(store, params):
    """GET /api/stats - per-locale progress by family and status."""
    langs = locale_list(store)
    counts = _status_counts(store)
    form_by_lang = _work_form_counts(store)
    missing_by_lang = _missing_family_counts(store, langs=langs)
    return {"locales": [
        _stats_row(lang, counts.get(lang, {}), form_by_lang.get(lang, 0),
                   missing_by_lang.get(lang, {}))
        for lang in langs]}


def do_history(store, params):
    key, lang = params.get("key", ""), params.get("lang", "")
    if not (key and lang):
        raise ApiError(400, "missing_params", "key and lang required")
    variants = variants_of(store, key, lang)
    events = store.q("SELECT * FROM events WHERE key=? AND lang=? ORDER BY id DESC LIMIT 100",
                     key, lang)
    return {"key": key, "lang": lang,
            "variants": [{"hash": v["hash"], "author": v["author"], "ts": v["ts"],
                          "status": v["status"], "score": v["score"],
                          "parent": v["parent"], "ref_lang": v["ref_lang"],
                          "source": v["source"], "git_commit": v["git_commit"],
                          "text": v["body"]} for v in variants],
            "events": [dict(e) for e in events]}


def do_activity(store, params):
    since = int(params.get("since", 0) or 0)
    limit = min(int(params.get("limit", 100) or 100), 500)
    try:
        offset = max(int(params.get("offset", 0) or 0), 0)
    except ValueError:
        raise ApiError(400, "bad_params", "offset is an integer")
    total = store.q1("SELECT count(*) AS n FROM events WHERE id>?", since)["n"]
    rows = store.q("SELECT * FROM events WHERE id>? ORDER BY id DESC "
                   "LIMIT ? OFFSET ?", since, limit, offset)
    return {"events": [dict(r) for r in rows], "count": len(rows),
            "total": total, "limit": limit, "offset": offset,
            "has_more": offset + len(rows) < total}


def do_export_state(store, params, ident):
    """GET /api/export_state?token= (the exporter) - accepted state that
    changed since the last export, as android-xml-shaped data."""
    if ident is None:
        ident = require_identity(store, params, {})
    if not is_maintainer(store, ident):
        raise ApiError(403, "not_maintainer", "exporter action")
    langs = params.get("langs", "")
    langs = langs.split(",") if langs else locale_list(store)
    out, omit = {}, {}
    for lang in langs:
        if lang not in locale_list(store):
            continue
        rows = store.q(
            "SELECT u.key, v.hash, t.body FROM units u"
            " JOIN variants v ON v.hash=u.accepted"
            " JOIN variants v2 ON v2.hash=u.accepted JOIN texts t ON t.hash=v2.text_hash"
            " WHERE u.lang=? AND u.accepted IS NOT NULL AND u.status!='absent'"
            " ORDER BY u.key", lang)
        out[lang] = {r["key"]: r["body"] for r in rows}
        # D6: a unit with no accepted variant is a MISSING key, not an empty
        # translation. An empty <string> is a valid Android value and
        # suppresses the English fallback, so the exporter must remove the
        # entry from git (only where EN is non-empty - an empty EN source
        # blocks the unit instead).
        if lang != "en":
            miss = store.q(
                "SELECT u.key FROM units u"
                " JOIN units eu ON eu.key=u.key AND eu.lang='en'"
                " JOIN variants ev ON ev.hash=eu.accepted"
                " JOIN texts et ON et.hash=ev.text_hash"
                " WHERE u.lang=? AND u.accepted IS NULL AND u.status='missing'"
                " AND eu.accepted IS NOT NULL AND trim(et.body)!=''"
                " ORDER BY u.key", lang)
            omit[lang] = [r["key"] for r in miss]
    return {"export": out, "omit": omit}


# ---------------------------------------------------------------- html shell
RTL_LOCALES = ("he", "ar")
FAVICON_SVG = (
    '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64">'
    '<rect width="64" height="64" rx="12" fill="#3366bb"/>'
    '<path d="M18 46V18h14c8 0 13 4 13 11 0 5-3 8-7 10l8 7H36l-7-6h-3v6zm8-13h5'
    'c4 0 6-1 6-4s-2-4-6-4h-5z" fill="#fff"/></svg>')
MANIFEST_JSON = {
    "name": "Remixed Dungeon l10n", "short_name": "RPD l10n",
    "start_url": "/", "display": "standalone",
    "background_color": "#f7f4ee", "theme_color": "#f7f4ee",
    "icons": [{"src": "/favicon.svg", "sizes": "any",
               "type": "image/svg+xml"}],
}


def stack_tables(body):
    """Give every table a `stack` class and every cell the label of its
    column (taken from the header row), so that on a phone the rows fold into
    labelled blocks instead of scrolling sideways (Mike 2026-12-26: the site
    has to be usable on mobiles). The site's tables are never nested."""
    def one(m):
        tbl = m.group(0)
        if "class=" in tbl[:tbl.index(">")]:
            return tbl
        head = re.search(r"<tr[^>]*>(.*?)</tr>", tbl, re.S)
        labels = [html.unescape(re.sub(r"<[^>]+>", "", x)).strip()
                  for x in re.findall(r"<th[^>]*>(.*?)</th>", head.group(1), re.S)] \
            if head else []
        rows_seen = [0]

        def row(rm):
            rows_seen[0] += 1
            if rows_seen[0] == 1 and labels:
                return rm.group(0)
            n = [0]

            def cell(cm):
                lab = labels[n[0]] if n[0] < len(labels) else ""
                n[0] += 1
                lab_span = (f'<span class=cell-label>{esc(lab)}: </span>'
                            if lab else "")
                return (f'<td data-label="{htmlescape_attr(lab)}"' + cm.group(1)
                        + ">" + lab_span)
            return re.sub(r"<td([^>]*)>", cell, rm.group(0))
        out = re.sub(r"<tr[^>]*>.*?</tr>", row, tbl, flags=re.S)
        # the locales table (qa round 14b): its rows fold tighter on a phone
        loc = " loc" if labels[:2] == ["locale", "units"] else ""
        return out.replace("<table", '<table class="stack loc"' if loc else
                           "<table class=stack", 1)
    return re.sub(r"<table[^>]*>.*?</table>", one, body, flags=re.S)


SORTABLE_TABLES_JS = """
<script>
(function () {
  function textOf(row, idx) {
    var cell = row.cells[idx];
    if (!cell) return "";
    var v = cell.getAttribute("data-sort");
    if (v === null) v = cell.textContent || "";
    return v.replace(/\\s+/g, " ").trim();
  }
  function numeric(s) {
    if (!s || !/[0-9]/.test(s)) return null;
    var t = s.replace(/\\u00a0/g, " ").replace(/[^0-9.,-]+/g, "");
    if (!t || !/[0-9]/.test(t)) return null;
    var n = Number(t.replace(/,/g, ""));
    return isFinite(n) ? n : null;
  }
  function sortTable(table) {
    var rows = Array.prototype.slice.call(table.rows);
    var head = null, body = [];
    for (var i = 0; i < rows.length; i++) {
      var r = rows[i];
      if (r.querySelector("th")) {
        if (!head) head = r;
        continue;
      }
      if (head && r.cells.length) body.push(r);
    }
    if (!head || body.length < 2) return;
    table.classList.add("sortable");
    var collator = null;
    try {
      collator = new Intl.Collator(undefined,
        {numeric: true, sensitivity: "base"});
    } catch (e) {}
    function clearSort() {
      Array.prototype.forEach.call(head.cells, function (c) {
        c.removeAttribute("aria-sort");
        c.removeAttribute("data-sortdir");
      });
    }
    var cols = [], updateSortBar = null;
    Array.prototype.forEach.call(head.cells, function (th, idx) {
      if (th.tagName !== "TH" || !th.textContent.trim()) return;
      th.tabIndex = 0;
      th.setAttribute("role", "button");
      th.title = "sort by this column";
      function sortBy() {
        var dir = th.getAttribute("aria-sort") === "ascending" ? -1 : 1;
        clearSort();
        th.setAttribute("aria-sort",
          dir === 1 ? "ascending" : "descending");
        th.setAttribute("data-sortdir", dir === 1 ? "asc" : "desc");
        body.sort(function (a, b) {
          var x = textOf(a, idx), y = textOf(b, idx);
          var nx = numeric(x), ny = numeric(y);
          var cmp;
          if (nx !== null && ny !== null && nx !== ny) cmp = nx - ny;
          else if (collator) cmp = collator.compare(x, y);
          else cmp = x.localeCompare(y);
          return cmp * dir;
        });
        var parent = body[0].parentNode;
        for (var j = 0; j < body.length; j++) parent.appendChild(body[j]);
        if (updateSortBar) updateSortBar();
      }
      th.addEventListener("click", sortBy);
      th.addEventListener("keydown", function (e) {
        if (e.key === "Enter" || e.key === " ") {
          e.preventDefault();
          sortBy();
        }
      });
      cols.push({th: th, sortBy: sortBy});
    });
    if (table.classList.contains("stack") && cols.length) {
      var bar = document.createElement("div");
      bar.className = "sortbar";
      var lab = document.createElement("label");
      lab.appendChild(document.createTextNode("sort by "));
      var sel = document.createElement("select");
      sel.setAttribute("aria-label", "sort by column");
      cols.forEach(function (c, i) {
        var o = document.createElement("option");
        o.value = String(i);
        o.textContent = c.th.textContent.trim();
        sel.appendChild(o);
      });
      var dirBtn = document.createElement("button");
      dirBtn.type = "button";
      dirBtn.className = "sortdir";
      dirBtn.setAttribute("aria-label", "toggle sort direction");
      lab.appendChild(sel);
      bar.appendChild(lab);
      bar.appendChild(dirBtn);
      updateSortBar = function () {
        var current = 0;
        cols.forEach(function (c, i) {
          if (c.th.hasAttribute("aria-sort")) current = i;
        });
        sel.value = String(current);
        var a = cols[current].th.getAttribute("aria-sort");
        dirBtn.textContent = a === "descending" ? "Z→A" : "A→Z";
        dirBtn.title = a === "descending"
          ? "sorted descending - click for ascending"
          : "sorted ascending - click for descending";
      };
      sel.addEventListener("change", function () {
        var c = cols[parseInt(sel.value, 10)];
        if (c) c.sortBy();
      });
      dirBtn.addEventListener("click", function () {
        var c = cols[parseInt(sel.value, 10)] || cols[0];
        if (c) c.sortBy();
      });
      updateSortBar();
      table.parentNode.insertBefore(bar, table);
    }
  }
  var tables = document.querySelectorAll("table");
  for (var i = 0; i < tables.length; i++) sortTable(tables[i]);
  var topBtn = document.getElementById("toTop");
  if (topBtn) {
    var updateTop = function () {
      if (window.scrollY > 500) topBtn.classList.add("show");
      else topBtn.classList.remove("show");
    };
    window.addEventListener("scroll", updateTop, {passive: true});
    updateTop();
  }
})();
</script>"""
_SCRIPT_BODY = SORTABLE_TABLES_JS.split("<script>", 1)[1].rsplit("</script>", 1)[0]
SCRIPT_HASH = base64.b64encode(
    hashlib.sha256(_SCRIPT_BODY.encode("utf-8")).digest()).decode("ascii")


def _nav_link(href, label):
    """A nav link, marked when it is the current section (aria-current)."""
    cur = getattr(SESSION, "path", "") or ""
    active = (cur == href or (href == "/help" and cur == "/guide")
              or (href == "/" and cur.startswith("/lang/"))
              or (href == "/keys" and cur in ("/keys", "/unit")))
    attr = " aria-current=page" if active else ""
    return f"<a href={href}{attr}>{label}</a>"


def lang_attr(lang):
    """Attributes for a block of text in a locale: the UI shell stays
    lang=en dir=ltr; translated content carries its own language."""
    lang = lang or "en"
    return (f' lang="{esc(lang)}" dir="'
            f'{"rtl" if lang in RTL_LOCALES else "ltr"}"')


def page(title, body, subtitle="", lang="en", hide_search=False):
    sub = f"<p class=dim>{esc(subtitle)}</p>" if subtitle else ""
    search_html = "" if hide_search else (
        '<form method=get action=/search>'
        '<label class=sr-only for=site-search>search keys and text</label>'
        '<input id=site-search name=q placeholder=search size=12 '
        'enterkeyhint=search><button type=submit>go</button></form>')
    nav_html = (
        "<nav>" + _nav_link("/", "locales") + _nav_link("/keys", "keys")
        + _nav_link("/my", "my work") + search_html + session_chip()
        + '<details class=more><summary>more</summary>'
        + _nav_link("/activity", "activity")
        + _nav_link("/leaderboard", "leaderboard")
        + _nav_link("/glossary", "glossary")
        + _nav_link("/languages", "languages")
        + _nav_link("/review", "review")
        + _nav_link("/identity", "identity")
        + _nav_link("/help", "guide")
        + _nav_link("/about", "about")
        + "</details></nav>")
    return f"""<!doctype html>
<html lang=en dir=ltr><head><meta charset=utf-8>
<meta name=viewport content="width=device-width,initial-scale=1">
<title>{esc(title)} - RPD l10n</title>
<link rel=icon type=image/svg+xml href=/favicon.svg>
<link rel=manifest href=/manifest.webmanifest>
<meta name=theme-color content="#f7f4ee" media="(prefers-color-scheme: light)">
<meta name=theme-color content="#181a1b" media="(prefers-color-scheme: dark)">
<meta name=description content="Remixed Dungeon translation workspace: propose, review, vote and accept game string translations.">
<meta property=og:title content="{esc(title)} - RPD l10n">
<meta property=og:description content="Remixed Dungeon translation workspace">
<meta property=og:type content=website>
<style>
body{{font-family:serif;margin:0 auto;max-width:72em;padding:1em;background:#f7f4ee;color:#222}}
a{{color:#36b}}a:visited{{color:#548}}
h1{{font-size:1.4em}}h2{{font-size:1.15em;margin-top:1.4em}}
table{{border-collapse:collapse;margin:.6em 0}}
td,th{{border:1px solid #ccc8;padding:.2em .5em;font-size:.92em;text-align:left;vertical-align:top}}
code,.mono{{font-family:monospace;font-size:.9em}}
.dim{{color:#5f6670}}.ok{{color:#1b6b1b}}.warn{{color:#8a4c00}}.err{{color:#c33}}
.variant{{border:1px solid #ccc8;padding:.5em .7em;margin:.4em 0;background:#fff}}
.accepted{{border-color:#282;background:#f0f7f0}}
.en{{color:#555;font-style:italic}}
.meter{{background:#ddd8;display:inline-block;width:140px;height:.8em;vertical-align:middle}}
.meter i{{display:block;height:100%;background:#282}}
.meter i.over{{background:#c33}}
form.tx textarea{{width:100%;field-sizing:content;min-height:4em}}
.badge{{display:inline-block;border:1px solid #6b7480;padding:0 .4em;border-radius:6px;font-size:.9em}}
.rt{{font-size:.9em;color:#667}}
.rt .rt,.rt .badge{{font-size:1em}}
nav a{{margin-right:.9em}}
nav a[aria-current=page]{{font-weight:700;text-decoration:none}}
/* the session chip wraps by gap, not by dot characters (a dot dangling
   at a line end reads as a broken link on a phone) */
nav .who{{display:inline-flex;flex-wrap:wrap;align-items:baseline;gap:.15em .9em;margin-left:.9em}}
nav form{{display:inline-flex;align-items:center;gap:.3em}}
form.vote{{display:inline;margin:0}}
form.vote button{{font-size:.8em;padding:0 .4em;margin:0 .2em 0 0}}
button{{cursor:pointer}}
dl.terms{{margin:.4em 0}}dl.terms dt{{font-weight:bold;margin-top:.6em}}
dl.terms dd{{margin:0 0 0 1em}}
.cards{{display:grid;grid-template-columns:repeat(auto-fit,minmax(19em,1fr));gap:.6em;margin:.6em 0}}
.card{{border:1px solid #ccc8;padding:.5em .8em;background:#fff;min-width:0}}
.card h3{{margin:.1em 0 .3em}}
a.badge{{text-decoration:none;color:#222}}
table.sortable th{{cursor:pointer;user-select:none}}
table.sortable th:hover{{background:#8881}}
table.sortable th[data-sortdir=asc]::after{{content:" \\25B2";font-size:.75em}}
table.sortable th[data-sortdir=desc]::after{{content:" \\25BC";font-size:.75em}}
.loc-text{{direction:rtl;text-align:right}}
  ul.usage li{{margin:.35em 0}}
  ul.usage details.ctx summary{{cursor:pointer;font-size:.9em;color:#586273}}
  ul.usage details.ctx pre{{margin:.25em 0 0;font-size:.9em}}
  ul.usage mark{{background:color-mix(in srgb,#6cb2ee 22%,transparent);color:inherit}}
  figure.shot{{display:inline-block;margin:.3em .6em .3em 0;max-width:100%;vertical-align:top}}
  figure.shot .pic{{position:relative;display:inline-block;max-width:100%;line-height:0}}
  /* the img's width is definite (22em, capped by the container): a bare
     percentage max-width lets a shrink-to-fit wrapper grow to the picture's
     INTRINSIC width and every box is then placed against the wrong width */
  figure.shot img{{display:block;width:22em;max-width:100%;height:auto;image-rendering:pixelated;
  border:1px solid #272e39;border-radius:6px;background:#0b0e13}}
  figure.shot .hl{{position:absolute;border:2px solid #6cb2ee;border-radius:2px;
  box-shadow:0 0 0 1px #000;pointer-events:none}}
  figure.shot figcaption{{font-size:.9em;color:#586273}}
  ol.langreq li{{display:flex;flex-wrap:wrap;gap:.6em;align-items:center;
  margin:.6em 0}}
  ol.langreq li>div{{flex:1 1 14em}}
  ol.langreq form{{display:flex;gap:.4em;flex-wrap:wrap;margin:0}}
  ol.langreq form button,ol.langreq a.langvote{{min-width:72px;min-height:44px;
  display:inline-block;text-align:center;line-height:44px;padding:0 12px}}
  form.langform{{display:grid;grid-template-columns:max-content minmax(8em,24em);
  gap:.5em .6em;align-items:center;max-width:100%}}
  form.langform input:not([type=hidden]){{width:100%;min-width:0;box-sizing:border-box}}
  form.langform [type=submit]{{grid-column:2;justify-self:start;width:auto}}
  form.langform [type=hidden]{{display:none}}
  ul.langship{{display:grid;grid-template-columns:repeat(auto-fill,minmax(13em,1fr));
  padding-left:1.4em}}
  a.ent{{float:right;margin:.2em 0 .4em .8em;line-height:0}}
  a.ent img{{width:64px;height:64px;image-rendering:pixelated;background:#0b0e13;
  border:1px solid #272e39;border-radius:6px;padding:6px}}
details.more{{display:inline-block;margin-right:.9em}}
details.more summary{{display:inline;cursor:pointer;color:#36b}}
details.more[open] summary{{margin-right:.9em}}
details.more a{{margin-right:.9em}}
details.mygroup summary{{cursor:pointer;color:#36b}}
table:not(.stack){{scrollbar-width:thin;scrollbar-color:#aaa8 transparent}}
.sr-only{{position:absolute;width:1px;height:1px;padding:0;margin:-1px;overflow:hidden;clip:rect(0,0,0,0);white-space:nowrap;border:0}}
.skip-link{{position:absolute;left:-999px;top:0;z-index:100;display:inline-flex;align-items:center;min-height:44px;padding:0 1em;background:#fff;color:#222;border:1px solid #222;text-decoration:none}}
.skip-link:focus{{left:.5em;top:.5em}}
.pager{{display:flex;flex-wrap:wrap;gap:.3em .7em;align-items:center;margin:.6em 0}}
.pager a{{display:inline-flex;align-items:center;min-height:36px;padding:0 .35em}}
.sortbar{{display:none}}
.cell-label{{display:none}}
.to-top{{position:fixed;right:.8em;bottom:.8em;z-index:50;display:none;align-items:center;justify-content:center;min-height:44px;min-width:44px;padding:0 .9em;background:#f7f4ee;color:#222;border:1px solid #6b7480;border-radius:1.5em;text-decoration:none;box-shadow:0 1px 6px rgba(0,0,0,.2)}}
.to-top.show{{display:inline-flex}}
a:focus-visible,button:focus-visible,input:focus-visible,select:focus-visible,textarea:focus-visible,summary:focus-visible{{outline:3px solid #2a5db0;outline-offset:2px}}
@media (max-width: 640px) {{
  body{{padding:.5em .6em;font-size:16px}}
  h1{{font-size:1.25em}}h2{{margin-top:1.1em}}
  input:not([type=checkbox]):not([type=radio]), select, textarea{{font-size:16px;min-height:44px;box-sizing:border-box}}
  select,input[type=text],input[type=password],input[type=number],input[name=q]{{padding:.35em .5em}}
  textarea{{padding:.45em .5em}}
  input[type=checkbox]{{width:20px;height:20px}}
  button, input[type=submit]{{min-height:44px;min-width:44px;font-size:16px;padding:.4em .9em}}
  form.vote button{{font-size:15px;padding:.35em .8em;margin:.1em .4em .1em 0}}
  dl.terms dd{{margin-left:.6em}}
  .cards{{grid-template-columns:1fr}}
  nav{{display:flex;flex-wrap:wrap;align-items:center;gap:.1em .25em}}
  nav a{{display:inline-flex;align-items:center;justify-content:center;min-height:44px;min-width:44px;margin:.1em .35em .1em 0;padding:0 .15em}}
  nav form{{order:10;display:flex;flex:1 1 100%;margin:.2em 0 .1em}}
  nav form input[name=q]{{width:100%;min-width:0;flex:1}}
  nav .who{{margin-left:0}}
  details.more{{display:block;order:0;margin:.1em 0}}
  details.more[open]{{flex:1 1 100%;order:11}}
  details.more summary{{display:inline-flex;align-items:center;justify-content:flex-start;min-height:44px;min-width:44px;padding:0 .2em}}
  details.more a{{display:inline-flex;align-items:center;justify-content:center;min-height:44px;min-width:44px;margin:.1em .8em .1em 0;padding:0 .15em}}
  ul.queue a{{display:inline-flex;align-items:center;min-height:44px;padding:0 .15em}}
  table.stack td > a{{display:inline-flex;align-items:center;justify-content:center;min-height:44px;min-width:44px;padding:0 .1em}}
  details.ctx summary{{display:flex;align-items:center;min-height:44px;padding:.2em 0}}
  form.filters label{{display:block;margin:.35em 0 0}}
  form.filters label.check{{display:inline-flex;align-items:center;gap:.45em;min-height:44px;padding:.3em 0;margin:.3em 0}}
  form.filters input:not([type=checkbox]):not([type=submit]), form.filters select{{display:block;
    width:100%;box-sizing:border-box;margin:.15em 0 .3em}}
  form.filters input[type=submit]{{margin-top:.4em}}
  form.tx input[size]{{max-width:100%;box-sizing:border-box}}
  textarea{{width:100%;box-sizing:border-box}}
  input{{max-width:100%}}
  li{{overflow-wrap:anywhere}}
  code{{word-break:break-all}}
  pre{{overflow-x:auto}}
  table.stack, table.stack tbody{{display:block;width:100%}}
  table.stack tr{{display:block;border-bottom:1px solid #ccc8;padding:.35em 0}}
  table.stack tr:first-child{{display:none}}
  table.stack td{{display:block;border:0;padding:.1em 0;font-size:1em}}
  table.stack td .cell-label{{display:inline;color:#586273;font-size:.9em}}
  /* the locale table is for scanning, not reading: the name on its own
     line, the numbers inline (three lines per locale, not six) */
  table.stack.loc tr{{padding:.3em 0}}
  table.stack.loc td{{display:inline-block;border:0;padding:0 .9em 0 0;font-size:.95em;white-space:nowrap;vertical-align:top}}
  table.stack.loc td:first-child{{display:block}}
  table.stack.loc td:first-child .cell-label{{display:none}}
  table.stack.loc td:first-child a{{display:flex;align-items:center;gap:.35em;min-height:44px;justify-content:flex-start;padding:.25em 0}}
  table:not(.stack){{display:block;overflow-x:auto;max-width:100%}}
  table.src, table.src tbody, table.src tr, table.src th, table.src td{{display:block;width:auto}}
  table.src tr{{padding:.35em 0;border-bottom:1px solid #ccc8}}
  table.src th, table.src td{{border:0;padding:.1em 0;white-space:normal;font-size:1em}}
  table.sortable th{{min-height:44px;padding:.55em .6em}}
  .pager a{{display:inline-flex;align-items:center;justify-content:center;min-height:44px;min-width:44px;padding:0 .45em}}
  .foot a{{display:inline-flex;align-items:center;min-height:44px;padding:0 .2em}}
  .help-toc a,ul.langship a{{display:inline-flex;align-items:center;min-height:44px;padding:0 .15em}}
  main p a, main li a, main dl a, main td a, main th a{{display:inline-flex;align-items:center;min-height:44px;max-width:100%}}
  .foot{{padding-bottom:3.2em}}
  .sortbar{{display:flex;flex-wrap:nowrap;gap:.4em;align-items:center;margin:.5em 0}}
  .sortbar label{{display:flex;align-items:center;gap:.4em;flex:1 1 auto;min-width:0;width:auto}}
  .sortbar select{{flex:1;min-width:0;min-height:44px;font-size:16px}}
  .sortbar button{{flex:0 0 auto;min-height:44px}}
  table:not(.stack){{background-image:linear-gradient(to left, rgba(0,0,0,.10), transparent);
    background-repeat:no-repeat;background-position:right center;background-size:1.2em 100%;
    scrollbar-color:#aaa8 transparent}}
}}
@media (prefers-color-scheme: dark) {{
  body{{background:#181a1b;color:#e8e2d6}}
  a{{color:#8cc4ff}}a:visited{{color:#c3a6ff}}
  td,th{{border-color:#3a3f45}}
  .variant,.card{{background:#22262a;border-color:#3a3f45}}
  .accepted{{background:#1e2a20;border-color:#3f7a4b}}
  .dim,.rt,.en{{color:#a7afb8}}
  code{{background:#22262a}}
  .meter{{background:#333a40}}
  .err{{color:#ff8080}}.warn{{color:#ffbe6b}}.ok{{color:#84d892}}
  input,textarea,select,button{{background:#22262a;color:#e8e2d6;border:1px solid #707b86}}
  table.stack td .cell-label{{color:#a7afb8}}
  ul.usage details.ctx summary,figure.shot figcaption{{color:#9aa6b5}}
  .skip-link,.to-top{{background:#22262a;color:#e8e2d6;border-color:#707b86}}
  a:focus-visible,button:focus-visible,input:focus-visible,select:focus-visible,textarea:focus-visible,summary:focus-visible{{outline-color:#8cc4ff}}
  table:not(.stack){{background-image:linear-gradient(to left, rgba(255,255,255,.12), transparent)}}
}}
</style></head><body id=top>
<a class=skip-link href=#main>skip to content</a>
{nav_html}
<main id=main>
<h1>{esc(title)}</h1>{sub}
{stack_tables(body)}
</main>
<hr><p class="rt foot">Remixed Dungeon l10n site v{VERSION} - the source of truth for
game strings (<a href=/AGENTS.md>agent contract</a> · <a href=/llms.txt>llms.txt</a>).
English takes suggestions only; every other language takes edits and suggestions.</p>
<a class=to-top id=toTop href=#top aria-label="Back to top">↑ top</a>{SORTABLE_TABLES_JS}</body></html>"""


def error_page(status, code, message):
    """An HTML error for a browser (bd l131): a way back, the nav and the
    search box; the same URL with Accept: application/json answers JSON."""
    if status == 404:
        title = "Page not found"
        detail = "No page exists at that address."
    elif status >= 500:
        title = "Server error"
        detail = "Something went wrong on our side. Please try again."
    else:
        title = f"Error {status}"
        detail = message
    return page(title, f"""
<p class=err><b>{esc(title)}</b> - {esc(detail)}</p>
<p>Check the address, or:
<ul>
<li>search the string keys and texts: <a href=/search>search</a></li>
<li>take work from a <a href=/work?lang=ru&status=missing>work queue</a></li>
<li>the contract for agents: <a href=/llms.txt>llms.txt</a>, <a href=/AGENTS.md>AGENTS.md</a></li>
</ul></p>""")


def family_link(fam):
    """A family name that leads to its explanation in the guide (bd opn7)."""
    f = GUIDE_FAMILIES.get(fam)
    title = (f"{f['title'].split(' (')[0]} - explained in the guide"
             if f else f"the {fam} family - explained in the guide")
    return (f'<a class=badge href=/help#family-{esc(fam)} title="{esc(title)}">'
            f'{esc(fam)}</a>')


def fmt_px(w, limit):
    if limit is None:
        return esc(w)
    pct = min(int(100 * w / limit), 100)
    over = " class=over" if w > limit else ""
    color = "" if w <= limit else " class=err"
    return (f"<span class=meter><i{over} style=\"width:{pct}%\"></i></span> "
            f"<span{color}>{w}px / limit {limit}px</span>")


# ---------------------------------------------------------------- pages
def page_index(store, params):
    rows = do_stats(store, params)["locales"]
    names = {r["code"]: r["name"] for r in store.q("SELECT code, name FROM locales")}
    tr = ""
    for r in rows:
        pct = r["done"]
        tr += (f"<tr><td><a href=/lang/{r['locale']}><code>{r['locale']}</code> "
               f"<span class=dim>{esc(names.get(r['locale'], ''))}</span></a></td>"
               f"<td>{r['work']}</td><td>{r['base']}</td><td>{r['form']}</td>"
               f"<td class=ok>{r['accepted']}</td>"
               f"<td class=err>{r['missing']}</td>"
               f"<td class=warn>{r['stale']}</td><td>{r['contested']}</td>"
               f"<td>{pct}%</td></tr>")
    nkeys = store.q1("SELECT COUNT(*) AS n FROM keys")["n"]
    body = (f"<p>The translation workspace of the game strings "
            f"({nkeys} keys, {len(rows)} locales). The site is the source of "
            f"truth; git receives the accepted state through the exporter.</p>"
            f"<table><tr><th>locale</th><th>units</th><th>base</th><th>form</th>"
            f"<th>accepted</th><th>missing</th><th>stale</th><th>contested</th>"
            f"<th>done</th></tr>{tr}</table>"
            f"<p class=dim>units = work units for this locale (accepted + missing + "
            f"stale + contested + proposed; absent, generated and covered units are "
            f"not work); base = plain/template strings, form = grammatical forms "
            f"(stored forms, agreement variants, generated families); "
            f"done = accepted / units.</p>"
            f"<p class=dim>Start at your language's dashboard - every "
            f"dashboard opens its own work queues.</p>")
    return page("Locales", body)


def page_lang(store, lang, params):
    if lang not in locale_list(store):
        raise ApiError(404, "no_locale", f"unknown locale {lang}")
    r = stats_for_locale(store, lang)
    cats = store.q1("SELECT name, plural_categories FROM locales WHERE code=?", lang)
    recent = store.q("SELECT * FROM events WHERE lang=? ORDER BY id DESC LIMIT 15", lang)
    acts = ""
    for e in recent:
        acts += (f"<li><span class=dim>{esc(time.strftime('%Y-%m-%d %H:%M', time.gmtime(e['ts'])))}"
                 f"</span> {esc(e['kind'])} <a href=/unit?key={quote(e['key'] or '')}&lang={lang}>"
                 f"{esc(e['key'] or '')}</a> <span class=dim>{esc(e['actor'])}</span></li>")
    fam_rows = "".join(
        f"<tr><td>{family_link(f)}</td><td><a href=/work?lang={lang}&status=missing&family={quote(f)}>{n} missing</a></td></tr>"
        for f, n in sorted(r["missing_by_family"].items(), key=lambda kv: -kv[1]))
    activity_html = (f"<h2>recent activity</h2><ul>{acts}</ul>"
                     if acts.strip() else "")
    # top contributors (the design promises them on the dashboard, bd rwsc)
    tops = do_leaderboard(store, {})["leaderboard"][:5]
    tops_html = ""
    if tops:
        rows_ = "".join(f"<li><a href=/ledger?identity={quote(t['identity'])}>{esc(t['identity'])}</a>"
                        f" <span class=rt>{t['accepted']} accepted, {t['karma']:+d} karma</span></li>"
                        for t in tops)
        tops_html = f"<h2>top contributors</h2><ul>{rows_}</ul>"
    native_html = ('<li><a href=/work?lang=%s&status=missing&native=1>needs a '
                   'native speaker</a> <span class=dim>(grammar forms a '
                   'non-speaker should not guess: agreement variants, stored '
                   'forms)</span></li>' % lang)
    desktop_code = desktop_locale_code(lang)
    export_html = (
        '<h2 id=export>export this locale</h2>'
        f'<p class=dim>Download the accepted <code>{esc(lang)}</code> strings. '
        f'To try the desktop file in the game, put '
        f'<code>strings_{esc(desktop_code)}.json</code> into '
        '<code>RemixedDungeonDesktop/src/desktop/l10ns/</code> (or the game\'s '
        '<code>l10ns/</code> / <code>mods/Remixed/</code> folder next to the '
        'jar), start the game and select this language. For Android use the '
        f'XML as <code>values-{esc(lang)}/strings_all.xml</code>.</p>'
        '<ul>'
        f'<li><a href="/api/export?lang={quote(lang)}&format=jsonl" '
        f'download="strings_{esc(desktop_code)}.json">desktop game: '
        f'strings_{esc(desktop_code)}.json</a> '
        '<span class=dim>(JSONL pairs the desktop game loads; try it in the '
        'game)</span></li>'
        f'<li><a href="/api/export?lang={quote(lang)}&format=android-xml" '
        'download="strings_all.xml">Android: strings_all.xml</a></li>'
        f'<li><a href="/api/export?lang={quote(lang)}&format=json">'
        'JSON</a></li>'
        '</ul>')
    body = f"""
<p>{esc(cats['name'])} - units {r['work']} (base {r['base']}, form {r['form']}),
<span class=ok>accepted {r['accepted']}</span>,
<span class=err>missing {r['missing']}</span>, <span class=warn>stale {r['stale']}</span>,
contested {r['contested']}, <span class=dim>covered {r.get('covered') or 0}</span>,
done {r['done']}%.</p>
<ul class=queue>
<li><a href=/work?lang={lang}&status=missing>work queue: missing</a></li>
<li><a href=/work?lang={lang}&status=missing&quick=1>quick translate: short plain strings</a>
 <span class=dim>(one at a time, phone-friendly)</span></li>
<li><a href=/work?lang={lang}&status=stale>stale (the English source changed)</a></li>
<li><a href=/work?lang={lang}&status=contested>contested</a></li>
<li><a href=/work?lang={lang}&status=accepted&over_budget=1>over budget</a>
 <span class=dim>(width overrun - old translations to fix)</span></li>
{native_html}
</ul>
{export_html}
<h2>missing by family</h2><p class=dim>The <a href=/help#families>family</a> is
the kind of string - plain text, a sentence with slots, a grammatical form.</p>
<table><tr><th>family</th><th>work</th></tr>{fam_rows}</table>
{activity_html}{tops_html}
<p class=dim>plural categories of this locale:
{esc(' '.join(sorted(json.loads(cats['plural_categories']))))}</p>"""
    return page(f"{lang} - {cats['name']}", body, lang=lang)


def work_quick_filters(params):
    """Filters the quick translator carries between cards and forms."""
    return {k: params[k] for k in ("lang", "status", "ref", "key", "family")
            if params.get(k)}


def quick_skip_list(params):
    return [x.strip() for x in (params.get("skip") or "").split(",")
            if x.strip()][:100]


def quick_ref(store, lang, params):
    """The reference locale for quick mode (not the working locale);
    without an explicit ref, the closest related language is suggested."""
    ref = (params.get("ref") or "").split(",")[0].strip()
    have = locale_list(store)
    if not ref:
        ref = default_ref(store, lang) or ("ru" if lang != "ru" else "de")
    if ref == lang or ref not in have:
        ref = default_ref(store, lang) or ("ru" if lang != "ru" else "de")
    return ref if ref != lang and ref in have else ""


def quick_queue(store, params):
    """The next short plain string for quick mode: (total, row, ref).
    Only plain strings <= QUICK_MAX_EN chars with no slots/printf/newlines
    and no pending proposal; the same filters as the work queue apply."""
    lang = params.get("lang") or "ru"
    if lang not in locale_list(store):
        raise ApiError(404, "no_locale", f"unknown locale {lang}")
    ref = quick_ref(store, lang, params)
    status = params.get("status", "missing")
    family = (params.get("family") or "").strip()
    if family and family != "plain":
        return 0, None, ref
    where = [
        "u.lang=?", "k.family='plain'", "eu.lang='en'",
        "eu.status!='absent'", "ve.hash IS NOT NULL", "et.hash IS NOT NULL",
        "trim(COALESCE(et.body,''))!=''", "length(et.body)<=?",
        "instr(et.body,'{')=0", "instr(et.body,'}')=0",
        "instr(et.body,'%')=0", "instr(et.body,char(10))=0",
        "instr(et.body,char(13))=0",
        "NOT EXISTS (SELECT 1 FROM variants pv WHERE pv.key=u.key"
        " AND pv.lang=u.lang AND pv.status='proposed')",
    ]
    args = [lang, QUICK_MAX_EN]
    if status:
        where.append("u.status=?")
        args.append(status)
    kf = (params.get("key") or "").strip()
    if kf:
        where.append("(u.key LIKE ? OR et.body LIKE ?)")
        args.extend([f"%{kf}%", f"%{kf}%"])
    skip = quick_skip_list(params)
    if skip:
        where.append("u.key NOT IN (" + ",".join("?" for _ in skip) + ")")
        args.extend(skip)
    from_sql = (" FROM units u JOIN keys k ON k.id=u.key"
                " JOIN units eu ON eu.lang='en' AND eu.key=u.key"
                " JOIN variants ve ON ve.hash=eu.accepted"
                " JOIN texts et ON et.hash=ve.text_hash")
    w = " WHERE " + " AND ".join(where)
    total = store.q1("SELECT count(*) AS n" + from_sql + w, *args)["n"]
    row = None
    if total:
        row = store.q1(
            "SELECT u.key, u.status, k.surface, et.body AS en"
            + from_sql + w +
            " ORDER BY CASE k.surface WHEN 'button' THEN 0 WHEN 'tab' THEN 1"
            " WHEN 'title' THEN 2 WHEN 'label' THEN 3 WHEN 'log' THEN 4"
            " ELSE 5 END, k.id LIMIT 1", *args)
    return total, row, ref


def quick_unit_info(store, key, lang, ref):
    """One quick-translate card's data for a specific plain key."""
    k = get_key_row(store, key)
    if k is None or k["family"] != "plain":
        return None
    en = unit_en_text(store, key)
    if en is None:
        return None
    u = get_unit(store, key, lang)
    wf = width_fn_for(store)
    surface, limit, hard, origin = checks.budget_for(
        key, en, budget_override(store, key))
    no_budget = origin == "not_rendered"
    ref_text = locale_text(store, ref, key) if ref else None
    return {"key": key, "status": u["status"] if u else "missing",
            "family": k["family"], "surface": surface,
            "limit": None if no_budget else limit, "origin": origin,
            "en": en, "en_width": wf(en, "en"),
            "ref": ref_text, "ref_lang": ref}


def page_work_quick(store, params, ident=None):
    """One short plain string at a time: EN + reference, budget, a mobile-sized
    textarea, the same validation preview as the unit page and a POST submit.
    Complete without JavaScript; ordinary session cookie/token rules apply."""
    lang = params.get("lang") or "ru"
    if lang not in locale_list(store):
        raise ApiError(404, "no_locale", f"unknown locale {lang}")
    explicit_ref = (params.get("ref") or "").split(",")[0].strip()
    ref = quick_ref(store, lang, params)
    filters = work_quick_filters(params)
    filters["lang"] = lang
    filters.setdefault("status", "missing")
    if explicit_ref and ref:
        filters["ref"] = ref
    total, row, _ = quick_queue(store, params)
    unit_key = (params.get("unit") or "").strip()
    if not explicit_ref:
        kk = unit_key or (row["key"] if row is not None else None)
        if kk:
            ref = default_ref(store, lang, kk) or ref
    info = quick_unit_info(store, unit_key, lang, ref) if unit_key else None
    if info is None and row is not None:
        info = quick_unit_info(store, row["key"], lang, ref)
        if info is not None:
            info["en"] = row["en"]
            info["status"] = row["status"]
            info["surface"] = row["surface"]
    full_q = "/work?" + urllib.parse.urlencode(
        {k: v for k, v in filters.items() if v})
    skip_list = quick_skip_list(params)
    skip_url = ""
    if info:
        sk = skip_list + ([info["key"]] if info["key"] not in skip_list else [])
        p = dict(filters, quick="1", skip=",".join(sk[:100]))
        skip_url = "/work?" + urllib.parse.urlencode(p)
    clear_skip_url = "/work?" + urllib.parse.urlencode(
        dict(filters, quick="1"))
    loc_attrs = lang_attr(lang)
    loc_rtl = lang in RTL_LOCALES
    cand = unicodedata.normalize("NFC", params.get("preview", "")) \
        if params.get("preview") is not None else ""
    notes = ""
    if params.get("saved"):
        notes += (f'<p class=ok>stored <code>{esc(params["saved"])}</code>'
                  f' - next one below.</p>')
    if params.get("submit_refused"):
        notes += ('<p class=err>the submission was refused - fix the errors '
                  'and submit again.</p>')
    if params.get("err"):
        notes += f'<p class=err>{esc(params["err"])}</p>'
    if info is None:
        body = notes + (
            f'<p>No short plain strings left in this queue. Quick mode handles '
            f'plain strings up to {QUICK_MAX_EN} characters without slots or '
            f'placeholders - use the <a href="{full_q}">full work queue</a> '
            f'for the rest.</p>')
        if skip_list:
            body += (f'<p><a href="{clear_skip_url}">show the skipped strings '
                     f'again</a></p>')
        return page("Quick translate", body,
                    subtitle=f"{lang} - short plain strings, one at a time",
                    lang=lang)

    def hidden_fields():
        fields = dict(filters)
        if params.get("skip"):
            fields["skip"] = params["skip"]
        fields["unit"] = info["key"]
        if params.get("token"):
            fields["token"] = params["token"]
        return "".join(f'<input type=hidden name={name} value="{esc(val)}">'
                       for name, val in fields.items())

    def token_fields():
        # hidden_fields() already carries ?token= when it was in the request
        if ident is not None:
            return ""
        return (f'<label>token <input name=token size=24 type=password '
                f'value="{esc(params.get("token", ""))}"></label>')

    preview_html = ""
    if params.get("preview") is not None:
        key = info["key"]
        acc_text = locale_text(store, lang, key)
        wf = width_fn_for(store)
        rep = checks.check_candidate(
            lang, key, cand, en_snapshot(store), locale_snapshot(store, lang),
            width_fn=wf, declared_budget=budget_override(store, key),
            mode=None, accepted_value=acc_text)
        cand = rep.normalized_value
        findings = "".join(
            f"<div class={'err' if f_['severity']=='error' else 'warn' if f_['severity']=='warning' else 'rt'}>"
            f"{esc(f_['check'])}: {esc(f_['message'])}</div>"
            for f_ in rep.findings)
        renders = render_preview(store, key, lang, cand) or []
        ren = "".join(
            f"<div class=rt{(' loc-text' if loc_rtl else '')}{loc_attrs}>"
            f"«{esc_ml(r['sample'])}»</div>" for r in renders[:6])
        is_noop = any(f_["check"] == "no_op" for f_ in rep.findings)
        verdict_line = "REFUSED - fix the errors" if rep.errors else \
            ("identical to the accepted text - a no-op; submitting is refused"
             if is_noop else
             f"passes{' with warnings (stored, but a maintainer override is needed to accept)' if rep.warnings else ' clean'} - submit below")
        cand_width = ""
        if info.get("limit") is not None:
            cand_width = (f"<p class=dim>width: "
                          f"{fmt_px(wf(cand, lang), info['limit'])}</p>")
        elif info.get("origin") == "not_rendered":
            cand_width = ("<p class=dim>not rendered in the game - no width "
                          "budget</p>")
        elif info.get("origin") == "not_limited":
            cand_width = "<p class=dim>not limited - multiline text</p>"
        preview_html = f"""<div class=variant><h3>preview</h3>
<div{(' class=loc-text' if loc_rtl else '')}{loc_attrs}>{esc_ml(cand)}</div>
{ren}{findings}{cand_width}
<p class=dim>{verdict_line}</p></div>"""

    budget_html = ""
    if info.get("limit") is not None:
        budget_html = (f'<span class=rt>EN {info["en_width"]}px / limit '
                       f'{info["limit"]}px</span>')
    elif info.get("origin") == "not_rendered":
        budget_html = '<span class=rt>not rendered - no width budget</span>'
    elif info.get("origin") == "not_limited":
        budget_html = '<span class=rt>not limited - multiline text</span>'
    else:
        budget_html = f'<span class=rt>EN {info["en_width"]}px</span>'
    ref_row = ""
    if ref:
        if info.get("ref"):
            rtl_cls = " class=loc-text" if ref in RTL_LOCALES else ""
            ref_row = (f"<tr><th>reference: {esc(ref)}</th>"
                       f"<td{rtl_cls}><span{lang_attr(ref)}>"
                       f"{esc_ml(info['ref'])}</span></td></tr>")
        else:
            ref_row = (f"<tr><th>reference: {esc(ref)}</th>"
                       f"<td><span class=dim>(missing in {esc(ref)})</span></td></tr>")
    close_rows = close_ref_rows(store, lang, info["key"])
    close_note = ""
    if close_rows:
        links = []
        for cr in close_rows:
            st = cr["status"] or "missing"
            note = "" if st == "accepted" else f' <span class=dim>[{esc(st)}]</span>'
            links.append(
                f"<a href='/unit?key={quote(info['key'])}&lang={quote(lang)}"
                f"&ref={quote(cr['lang'])}'>{esc(cr['lang'])}</a>{note}")
        close_note = ("<p class=dim>close languages: " + " · ".join(links) + "</p>")
    unit_q = f"key={quote(info['key'])}&lang={quote(lang)}"
    if ref:
        unit_q += f"&ref={quote(ref)}"
    unit_url = "/unit?" + unit_q
    skip_link = (f' · <a href="{skip_url}">skip this one</a>'
                 if skip_url else "")
    body = f"""
<p class=dim><a href="{full_q}">← full work queue</a> · quick mode: short
plain strings (up to {QUICK_MAX_EN} chars, no slots) · {total} left in this
queue.</p>
{notes}
<div class=variant>
<p><code>{esc(info['key'])}</code> <span class=badge>{esc(info['status'])}</span>
<span class=badge>{esc(info['surface'])}</span> {budget_html}</p>
<table class=src>
<tr><th>en (source)</th><td><span class=en lang=en dir=ltr>{esc_ml(info['en'])}</span></td></tr>
{ref_row}
</table>
{close_note}
<p class=dim><a href="{unit_url}">full unit page</a> (usage, pictures,
history){skip_link}</p>
{preview_html}
<form class=tx method=post action=/work>
{hidden_fields()}
{f'<input type=hidden name=ref_lang value="{esc(ref)}">' if ref else ''}
<label for=quick-translation>translation in {esc(lang)}</label>
<textarea id=quick-translation name=preview rows=2
placeholder="translation in {esc(lang)}" enterkeyhint=done{loc_attrs}>{esc_textarea(cand)}</textarea>
{token_fields()}
<button type=submit name=action value=quick_propose>Submit</button>
<button type=submit name=action value=quick_check>Check</button>
</form>
<p class=dim>Submit validates and stores in one step; Check previews the
validation without storing. <a href="{unit_url}">Open the full unit
page</a> for usage, rendered samples, history and the budget line.</p>
</div>"""
    return page("Quick translate", body,
                subtitle=f"{lang} - short plain strings, one at a time",
                lang=lang)


def page_work(store, params, ident=None):
    lang = params.get("lang", "ru")
    if params.get("quick") in ("1", "true"):
        return page_work_quick(store, params, ident)
    data = do_work(store, dict(params, lang=lang))
    ref = data.get("ref") or data.get("suggested_ref") or \
        params.get("ref") or default_ref(store, lang) or "ru"
    over_budget = params.get("over_budget") in ("1", "true")
    rows = ""
    ref_attr = ((" class=loc-text" if ref in RTL_LOCALES else "")
                + lang_attr(ref))
    for u in data["units"]:
        en = esc(u.get("en") or u.get("text") or "")
        rf = esc((u.get("ref") or {}).get(ref) or "")
        if u.get("lines") is not None:
            width = (f"<span class=rt>{u['lines']} lines / source "
                     f"{u.get('en_lines', 1)}</span>")
        elif "width" in u:
            width = (f"<span class=rt>{u.get('width')}px / "
                     f"{u.get('limit')}px</span>")
        else:
            width = f"<span class=rt>{u.get('en_width', 0)}px</span>"
        en_over = ' <span class=warn title="the English source is over the limit too">' \
            "EN over too</span>" if u.get("en_over") else ""
        pend = ""
        if u.get("pending"):
            pend = (f" <span class=warn title='a proposal waits in the "
                    f"moderation queue - check it before doing the same "
                    f"work'>{u['pending']} pending</span>")
        en_cell = f"<span class=en>{en}</span>"
        if u.get("en_explanation"):
            en_cell += (f"<br><span class=dim>{esc(u['en_explanation'])}</span>")
        rows += (f"<tr><td><a href=/unit?key={quote(u['key'])}&lang={lang}&ref={ref}>"
                 f"<code>{esc(u['key'])}</code></a><br><span class=rt>{esc(u['surface'])} "
                 f"{family_link(u['family'])} {width}{en_over}{pend}</span></td>"
                 f"<td>{en_cell}</td>"
                 f"<td{ref_attr}>{rf}</td>"
                 f"<td><span class=rt>{esc(u['status'])}</span></td></tr>")
    filters = (f"<form class=filters method=get action=/work>"
               f"<label>lang <input name=lang size=4 value={esc(lang)}></label> "
               f"<label>status <select name=status>")
    for s in ("missing", "stale", "contested", "accepted", ""):
        sel = " selected" if params.get("status", "missing") == s else ""
        filters += f"<option value='{s}'{sel}>{s or 'any'}</option>"
    filters += ("</select></label> "
                "<label>ref <input name=ref size=4 value=" + esc(ref) + "></label> "
                "<label>family <input name=family size=8 value=" + esc(params.get("family", "")) + "></label> "
                "<label>key/text <input name=key size=12 value=" + esc(params.get("key", "")) + "></label> "
                "<label class=check><input type=checkbox name=over_budget value=1> over budget</label> "
                "<input type=submit value=filter></form>")
    total = data.get("total", data["count"])
    shown = f"{data['count']} of {total}"
    include_note = ""
    if over_budget and data.get("en_also_over_count"):
        other = data["en_also_over_count"]
        if params.get("include") == "en_also_over":
            main_q = _qminus(params, "include")
            include_note = (f" <a class=dim href={main_q}>show only genuine overflow</a>"
                            f" - the {other} EN-also-over units need a surface "
                            f"override, not a shorter translation")
        else:
            main_q = _qplus(params, {"include": "en_also_over"})
            include_note = (f" · <a href={main_q}>{other} more where the English "
                            f"source itself is over the limit</a> (not work - a "
                            f"surface budget override is the maintainer's fix)")
    page_nav = pagination(params, data.get("offset", 0), data.get("limit", PAGE_SIZE),
                          total)
    quick_link = ""
    if not over_budget and (params.get("family") or "") in ("", "plain"):
        qp = {"lang": lang, "status": params.get("status", "missing")}
        if ref:
            qp["ref"] = ref
        for k_ in ("key", "family"):
            if params.get(k_):
                qp[k_] = params[k_]
        qp["quick"] = "1"
        quick_link = (f'<p class=dim><a href="/work?{urllib.parse.urlencode(qp)}">'
                      f'quick translate short plain strings</a> - one at a time '
                      f'on a phone</p>')
    pending_note = ""
    if data.get("with_pending") and not params.get("pending"):
        pnq = _qplus(params, {"pending": "1"})
        pending_note = (f" <a class=dim href={pnq}>{data['with_pending']} of "
                        f"them already have a pending proposal</a> - check it "
                        f"before doing the same work")
    close_note = ""
    close = data.get("close_languages") or []
    if close and not params.get("ref"):
        parts = []
        for cl in close:
            qp = dict(params, ref=cl)
            qp.pop("offset", None)
            parts.append(f"<a href='/work?{urllib.parse.urlencode(qp)}'>"
                         f"{esc(cl)}</a>")
        close_note = "<p class=dim>close languages: " + " · ".join(parts) + "</p>"
    return page("Work queue", filters + quick_link + include_note + close_note +
                page_nav +
                f"<table><tr><th>key</th><th>English</th><th>{esc(ref)}</th><th>state</th></tr>{rows}</table>"
                f"<p class=dim>{shown} units{(' - page ' + str(data.get('offset', 0) // max(data.get('limit', 1), 1) + 1)) if total > data['count'] else ''} - take them one by one through the unit page.{pending_note}</p>"
                + page_nav, lang=lang)


def pagination(params, offset, limit, total, offset_name="offset"):
    """prev/next/first/last links with the total (bd l131)."""
    if total <= limit:
        return ""
    def qpage(n):
        p = {k: v for k, v in params.items() if k != offset_name}
        p[offset_name] = n
        return "?" + urllib.parse.urlencode(p)
    last = max(0, ((total - 1) // limit) * limit)
    out = ["<p class=pager>pages: "]
    if offset > 0:
        out.append(f"<a href={qpage(0)}>first</a> "
                   f"<a href={qpage(max(0, offset - limit))}>prev</a> ")
    out.append(f"<span class=dim>offset {offset}, {total} total</span> ")
    if offset + limit < total:
        out.append(f"<a href={qpage(offset + limit)}>next</a> "
                   f"<a href={qpage(last)}>last</a>")
    out.append("</p>")
    return "".join(out)


def _qminus(params, *drop):
    p = {k: v for k, v in params.items() if k not in drop}
    return "?" + urllib.parse.urlencode(p) if p else "?"


def _qplus(params, add):
    p = dict(params)
    p.update(add)
    return "?" + urllib.parse.urlencode(p)


# ---------------------------------------------------------------- keys index
def do_keys(store, params):
    """GET /api/keys?q=&family=&surface=&lang=&limit=&offset= - the whole key
    inventory, paginated and searchable (bd walh.8): the work queues show
    only work, this shows every key - accepted, missing, generated and
    read-only families alike - with the game context of its shape."""
    q = (params.get("q") or "").strip()
    family = (params.get("family") or "").strip()
    surface = (params.get("surface") or "").strip()
    layout = (params.get("layout") or "").strip()
    source = (params.get("source") or "").strip()
    lang = (params.get("lang") or "").strip()
    status = (params.get("status") or "").strip()
    try:
        limit = min(int(params.get("limit", PAGE_SIZE) or PAGE_SIZE), 200)
        offset = max(int(params.get("offset", 0) or 0), 0)
    except ValueError:
        raise ApiError(400, "bad_params", "limit and offset are integers")
    if lang and lang not in locale_list(store):
        raise ApiError(404, "no_locale", f"unknown locale {lang}")
    where, args = ["1=1"], []
    if q:
        where.append("k.id LIKE ?")
        args.append(f"%{q}%")
    if family == "generated":
        # the generated families together, the unit status' name (bd 5lcl)
        where.append("k.family IN ('plural_family','gender_token','legacy_array')")
    elif family:
        where.append("k.family=?")
        args.append(family)
    if surface:
        where.append("k.surface=?")
        args.append(surface)
    if layout:
        where.append("k.layout=?")
        args.append(layout)
    if source:
        where.append("k.surface_source=?")
        args.append(source)
    if status and lang:
        where.append("COALESCE(u.status, 'missing')=?")
        args.append(status)
    w = " AND ".join(where)
    if lang:
        total = store.q1(
            f"SELECT count(*) AS n FROM keys k LEFT JOIN units u"
            f" ON u.key=k.id AND u.lang=? WHERE {w}", lang, *args)["n"]
        rows = store.q(
            f"SELECT k.id, k.family, k.surface, k.budget_limit, k.base,"
            f" k.layout, k.surface_source, k.surface_confidence,"
            f" k.classification, COALESCE(u.status, 'missing') AS status"
            f" FROM keys k LEFT JOIN units u ON u.key=k.id AND u.lang=?"
            f" WHERE {w} ORDER BY k.id LIMIT ? OFFSET ?",
            lang, *args, limit, offset)
    else:
        total = store.q1(f"SELECT count(*) AS n FROM keys k WHERE {w}", *args)["n"]
        rows = store.q(
            f"SELECT k.id, k.family, k.surface, k.budget_limit, k.base,"
            f" k.layout, k.surface_source, k.surface_confidence,"
            f" k.classification, NULL AS status"
            f" FROM keys k WHERE {w} ORDER BY k.id LIMIT ? OFFSET ?",
            *args, limit, offset)
    out = []
    wf = width_fn_for(store)
    en_map = {}
    if not lang:
        # the EN text comes along for discovery when no locale is selected
        for r in rows:
            en_map[r["id"]] = unit_en_text(store, r["id"])
    for r in rows:
        ctx = key_context(r["id"], r["family"], r["surface"])
        rendered = not checks.not_rendered(r["id"])
        try:
            classification = json.loads(r["classification"]) if r["classification"] else None
        except (TypeError, ValueError):
            classification = None
        item = {"key": r["id"], "family": r["family"],
                "surface": r["surface"] if rendered else "token",
                "budget_limit": r["budget_limit"] if rendered else None,
                "layout": r["layout"] or "unknown",
                "surface_source": r["surface_source"] or "heuristic",
                "surface_confidence": r["surface_confidence"],
                "classification": classification,
                "base": r["base"], "context": ctx}
        if lang:
            item["status"] = r["status"] or "missing"
        else:
            item["en"] = en_map.get(r["id"])
            item["en_width"] = wf(en_map.get(r["id"]) or "", "en")
        out.append(item)
    resp = {"q": q, "family": family or None, "surface": surface or None,
            "layout": layout or None, "source": source or None,
            "lang": lang or None, "status": status or None,
            "count": len(out), "total": total,
            "limit": limit, "offset": offset,
            "has_more": offset + len(out) < total,
            "keys": out}
    return resp


def page_keys(store, params):
    """The keys index (bd walh.8): every key, paginated, searchable by key,
    with family, surface and the locale's state - the way in when the
    queues do not show what you are looking for."""
    lang = (params.get("lang") or "en").strip()
    if lang not in locale_list(store):
        lang = "en"
    data = do_keys(store, dict(params, lang=lang))
    rows = ""
    for k_ in data["keys"]:
        ctx = k_["context"]
        hint = ""
        if ctx["kind"]:
            hint = (f"<br><span class=dim>(<a href={ctx['kind_link']}>all "
                    f"{esc(ctx['kind'])} keys</a>)</span>")
        elif ctx["summary"]:
            hint = f"<br><span class=dim>{esc(ctx['summary'][0])}</span>"
        if lang:
            st = k_.get("status") or ""
            stc = {"accepted": "ok", "missing": "err", "stale": "warn",
                   "covered": "dim", "generated": "dim"}.get(st, "")
            state = f"<td class={stc}>{esc(st)}</td>"
            unit_link = (f"<a href=/unit?key={quote(k_['key'])}&lang={lang}>"
                         f"<code>{esc(k_['key'])}</code></a>")
        else:
            state = "<td></td>"
            en = k_.get("en") or ""
            unit_link = (f"<a href=/unit?key={quote(k_['key'])}&lang=en>"
                         f"<code>{esc(k_['key'])}</code></a>"
                          f"<br><span class=en>{esc_ml(en[:80])}</span>")
        rows += (f"<tr><td>{unit_link}{hint}</td>"
                 f"<td>{family_link(k_['family'])}</td><td>{esc(k_['surface'])}"
                 f"<br><span class=dim>{esc(k_.get('layout') or 'unknown')} · "
                 f"{esc(k_.get('surface_source') or 'heuristic')}</span></td>"
                 f"<td class=rt>{format(k_['budget_limit'], '.0f') if k_.get('budget_limit') else '-'}</td>{state}</tr>")
    filters = (f"<form class=filters method=get action=/keys>"
               f"<label>search key <input name=q size=20 "
               f"value=\"{esc(params.get('q') or '')}\"></label> "
               f"<label>lang <input name=lang size=4 value={esc(lang)}></label> "
               f"<label>family <select name=family><option value=''>any</option>")
    for f in ("plain", "template", "printf", "agreement_variant",
              "stored_form", "generated", "plural_family", "gender_token",
              "legacy_array", "alias"):
        sel = " selected" if (params.get("family") or "") == f else ""
        filters += f"<option value='{f}'{sel}>{f}</option>"
    filters += ("</select></label> <input type=submit value=filter></form>"
                f"<p class=dim>every key of the game - the queues show only "
                f"work; this is the whole inventory ({data['total']} keys "
                f"match). A row opens on the unit page of the chosen locale."
                f"</p>")
    page_nav = pagination(params, data.get("offset", 0), data.get("limit", PAGE_SIZE),
                          data["total"])
    head = f"<tr><th>key</th><th>family</th><th>surface</th><th>limit px</th><th>{esc(lang)}</th></tr>"
    return page("Keys", filters + page_nav +
                f"<table>{head}{rows}</table>"
                f"<p class=dim>{data['count']} shown.</p>" + page_nav, lang=lang)


def page_unit(store, params, ident):
    key = params.get("key", "")
    lang = params.get("lang", "en")
    ref = params.get("ref") or ""
    if key not in {r["id"] for r in store.q("SELECT id FROM keys WHERE id=?", key)} \
            and get_key_row(store, key) is None:
        raise ApiError(404, "no_key", f"unknown key {key}")
    if lang not in locale_list(store):
        lang = "en"
    k = get_key_row(store, key)
    u = get_unit(store, key, lang)
    en_text = unit_en_text(store, key)
    en_raw = en_text_raw(store, key)
    en_u = get_en_unit(store, key)
    wf = width_fn_for(store)
    budget = checks.budget_for(key, en_text or "", budget_override(store, key))
    surface, limit, hard, origin = budget
    # a key the game never renders has no width budget (bd 1cr9);
    # multiline strings are wrapped by the game - not limited
    no_budget = origin == "not_rendered"
    not_limited = origin == "not_limited"
    acc_text = locale_text(store, lang, key)
    loc_attrs = lang_attr(lang)
    loc_rtl = lang in RTL_LOCALES
    # the EN entry may be the @string/Base alias of an agreement variant
    # (bd njhw): show the resolved sentence, keep the mechanism visible
    alias_note = ""
    if en_raw and en_text and en_raw != en_text:
        alias_note = (f" <span class=rt>(the EN entry is the alias "
                      f"<code>{esc(en_raw)}</code> - it renders as the base's "
                      f"text below)</span>")

    # reference language block (any locale; several at once: ref=ru,de);
    # without an explicit ref, the closest related language is suggested
    ref = ref or default_ref(store, lang, key)
    refs = [r for r in (ref or "ru").split(",") if r]
    ref_blocks = ""
    for rl in refs:
        if rl == lang or rl not in locale_list(store):
            continue
        rt = locale_text(store, rl, key)
        ru_ = get_unit(store, key, rl)
        state = ru_["status"] if ru_ else "missing"
        warn = ""
        if state in ("stale", "contested", "missing"):
            warn = f' <span class="warn">[{state}]</span>'
        rtl_cls = " class=loc-text" if rl in RTL_LOCALES else ""
        shown = (f'<span{lang_attr(rl)}>{esc_ml(rt)}</span>' if rt else '(missing)')
        ref_blocks += (f"<tr><td><a href='?key={quote(key)}&lang={lang}&ref={rl}'>{rl}</a>"
                       f"{warn}</td><td{rtl_cls}>{shown}</td></tr>")
    close_rows = close_ref_rows(store, lang, key)
    close_suggest = ""
    if close_rows:
        links = []
        for cr in close_rows:
            st = cr["status"] or "missing"
            note = "" if st == "accepted" else f' <span class=dim>[{esc(st)}]</span>'
            links.append(
                f"<a href='?key={quote(key)}&lang={quote(lang)}&ref={quote(cr['lang'])}'>"
                f"{esc(cr['lang'])}</a>{note}")
        close_suggest = ("<p class=dim>close languages: " + " · ".join(links) + "</p>")

    # layer 1: usage (sites, context, the conventions behind dynamic keys)
    usage_html, usage_n = usage_block(store, key, lang)
    # layer 3: the real window, the key's text outlined (snap-4bq)
    shots_html, shots_n = shots_block(store, key, lang)
    if shots_html:
        shots_html = (f"<h2>in the game ({shots_n})</h2>"
                      f"<p class=dim>captured from the running game; the outlined text "
                      f"is this string.</p>{shots_html}")
    # glossary hits: shared terminology appearing in this string
    # (bd rwsc: the glossary must be reachable where translators work)
    gloss_hits = ""
    if en_text:
        low = en_text.lower()
        seen, hits = set(), []
        for t in store.q("SELECT term, lang, definition FROM glossary"):
            tl = t["term"].lower()
            if len(tl) >= 3 and tl in low and t["term"] not in seen:
                seen.add(t["term"])
                hits.append(t)
        if hits:
            gloss_hits = "<h2>glossary</h2><ul>" + "".join(
                f"<li><b>{esc(t['term'])}</b> ({esc(t['lang'])}) - "
                f"{esc(t['definition'])}</li>" for t in hits[:6]) +                 f'<li class=rt><a href=/glossary>the full glossary</a></li></ul>' 

    # family help + guided context
    fam = k["family"]
    help_html = f"<p class=dim>{esc(k['notes'])}</p>" if k["notes"] else ""
    guided = ""
    # a role the language does not store distinctly is not exposed (Mike
    # 2026-12-26): no form, the note says why
    not_carried = fam == "stored_form" and lang != "en" \
        and not nlg_keys.carries_role(lang, key)
    if not_carried:
        role_ = nlg_keys.STORED_FORM.match(key).group("role")
        guided = (f"<p>{esc(lang)} does not change a name in the {esc(role_)} "
                  f"role, so this form does not exist in the language: the "
                  f"name itself is what the game uses. The unit is covered "
                  f"and is not translation work.</p>")
    if fam == "stored_form" and lang != "en" and guided == "":
        m = nlg_keys.STORED_FORM.match(key)
        kind, role = m.group("kind"), m.group("role")
        name = locale_text(store, lang, kind + "_Name") or en_text or ""
        gender = locale_text(store, lang, kind + "_Gender") or "unknown"
        examples = []
        for ek, ev in [(r["k"], r["b"]) for r in store.q(
                "SELECT u.key AS k, t.body AS b FROM units u"
                " JOIN variants v2 ON v2.hash=u.accepted"
                " JOIN texts t ON t.hash=v2.text_hash WHERE u.lang=?", lang)]:
            em = nlg_keys.STORED_FORM.match(ek)
            if em and em.group("role") == role and ev and ev != locale_text(store, lang, em.group("kind") + "_Name"):
                examples.append((em.group("kind"), ev))
        ex_html = "".join(f"<li><code>{esc(a)}</code>: {esc(b)}</li>" for a, b in examples[:5])
        guided = f"""<h3>stored form ({esc(role)})</h3>
<p>kind <code>{esc(kind)}</code>, name <b>{esc(name)}</b> (gender token: {esc(gender)}).<br>
Role - {esc(ROLE_HELP.get(role, '?'))}</p>
<ul class=dim>{ex_html or '<li>no same-locale examples of this role yet</li>'}</ul>"""
    gender_pick = None
    if fam == "gender_token" and lang != "en":
        kind = key[:-len("_Gender")]
        local_name = locale_text(store, lang, kind + "_Name")
        en_name = locale_text(store, "en", kind + "_Name") or ""
        seed = acc_text or ""
        forms = "".join(
            f"<li><code>{esc(role)}</code> {esc(form)}</li>"
            for role, form in (
                (ek[len(kind) + 6:], locale_text(store, lang, ek))
                for ek in (kind + "_Name_Objective", kind + "_Name_Gen"))
            if form)
        name_line = (f"<b>{esc(local_name)}</b>" if local_name else "<i>not translated yet</i>")
        untranslated = local_name and local_name == en_name
        if lang in {"ru", "uk", "pl"}:
            how = "a dictionary seeds it"
        elif lang in {"fr", "it", "es", "pt-rBR", "de"}:
            how = "the article table seeds it"
        else:
            how = "it is set by hand - this language has no dictionary for it"
        forms_note = (f"<p class=dim>The stored forms of this name are "
                      f"re-inflected automatically when this gender changes."
                      f"</p>" if forms else "")
        guided = f"""<h3>gender of <code>{esc(kind)}_Name</code></h3>
<p>name in {esc(lang)}: {name_line}{' <span class=warn>(still the English name)</span>' if untranslated else ''}<br>
This language reads the gender of its names; {how}.
{'Current token: <code>%s</code>.' % esc(seed) if seed else 'No token yet - the name reports neuter until one is set.'}</p>
<p>Pick the gender of the name <b>in {esc(lang)}</b> - the word above.
It drives the name's stored forms and the verbs around it; the player never sees the token.
English carries no gender tokens: its grammar does not read them.</p>
<ul class=dim>{forms or ''}</ul>{forms_note}"""
        gender_pick = params.get("preview") or acc_text or ""
    if fam == "agreement_variant" and lang != "en":
        base = k["base"] or nlg_keys.agreement_base(key)
        base_text = locale_text(store, lang, base) or ""
        suffixes = nlg_keys.agreement_suffix(key)
        sh = "; ".join(f"<b>{esc(s)}</b> {esc(SUFFIX_HELP.get(s, '?'))}" for s in suffixes)
        appl = "this locale carries the shape" if nlg_keys.applicable(lang, key) \
               else ("<span class=err>this locale's grammar does NOT mark this "
                     "shape - the base covers the unit (it is covered and out "
                     "of the queues)</span>")
        guided = f"""<h3>agreement variant of <code>{esc(base)}</code></h3>
<p>base: <i>{esc(base_text)}</i><br>{sh}<br>{appl}</p>"""
    if fam == "template":
        slots = nlg_keys.slot_signature(en_text or "")
        ref_html = ", ".join(f"{{{i}{':' + r if r else ''}}}" for i, r in slots)
        guided += (f"<p class=dim>slots: <code>{esc(ref_html)}</code> - same indices "
                   f"required, order free, roles are grammar.</p>")

    # the game meaning of the key's shape (bd walh.9, from TRANSLATION_TASK.md)
    ctx = key_context(key, fam, surface)
    ctx_items = "".join(f"<li>{esc(m)}</li>" for m in ctx["summary"])
    kind_line = ""
    if ctx["kind"]:
        kind_line = (f"<p class=dim><a href={ctx['kind_link']}>all keys of "
                     f"<code>{esc(ctx['kind'])}</code></a> - "
                     f"{esc(ctx['kind_hint'] or '')}</p>")
    ctx_html = (f"<h2>game context</h2><ul>{ctx_items}</ul>{kind_line}"
                if ctx_items or kind_line else "")

    # variants
    acc_hash = u["accepted"] if u else None
    var_html = ""
    for v in variants_of(store, key, lang):
        cls = "accepted" if v["hash"] == acc_hash else "variant"
        rep = json.loads(v["report"]) if v["report"] else {}
        warn_n = rep.get("warnings", 0) if isinstance(rep, dict) else 0
        rep_line = ""
        if isinstance(rep, dict):
            for f_ in rep.get("findings", []):
                sev = f_["severity"]
                rep_line += f"<div class={'err' if sev=='error' else 'warn' if sev=='warning' else 'rt'}>{esc(f_['check'])}: {esc(f_['message'])}</div>"
        renders = render_preview(store, key, lang, v["body"]) or []
        ren_html = "".join(
            f"<div class=rt{(' loc-text' if loc_rtl else '')}{loc_attrs}>"
            f"«{esc_ml(r['sample'])}» <span class=dim>({esc(r['args'])})</span></div>"
            for r in renders[:6])
        votes = ""
        if ident:
            tok_f = f"<input type=hidden name=token value=\"{esc(params.get('token',''))}\">" \
                if params.get("token") else ""
            votes = (f" <form method=post action=/unit class=vote>"
                     f"<input type=hidden name=action value=vote>"
                     f"<input type=hidden name=key value=\"{esc(key)}\">"
                     f"<input type=hidden name=lang value=\"{esc(lang)}\">"
                     f"<input type=hidden name=variant value=\"{esc(v['hash'])}\">"
                     f"{tok_f}"
                     f"<button name=dir value=up title=up>+1</button>"
                     f"<button name=dir value=down title=down>-1</button></form>")
            if v["author"] == ident["name"] and v["status"] == "proposed":
                votes += (f" <form method=post action=/unit class=vote>"
                          f"<input type=hidden name=action value=withdraw>"
                          f"<input type=hidden name=key value=\"{esc(key)}\">"
                          f"<input type=hidden name=lang value=\"{esc(lang)}\">"
                          f"<input type=hidden name=variant value=\"{esc(v['hash'])}\">"
                          f"{tok_f}<button title='withdraw this proposal'>"
                          f"withdraw</button></form>")
        maint = ""
        if is_maintainer(store, ident) and v["hash"] != acc_hash:
            action = "accept_override" if warn_n else "accept"
            maint = (f" <form method=post action=/unit class=vote>"
                     f"<input type=hidden name=action value=moderate>"
                     f"<input type=hidden name=maction value={action}>"
                     f"<input type=hidden name=key value=\"{esc(key)}\">"
                     f"<input type=hidden name=lang value=\"{esc(lang)}\">"
                     f"<input type=hidden name=variant value=\"{esc(v['hash'])}\">"
                     f"<input type=hidden name=token value=\"{esc(params.get('token',''))}\">"
                     f"<button>accept{'+override' if warn_n else ''}</button></form>")
        if no_budget:
            width_html = ""
        elif not_limited:
            width_html = f"{wf(v['body'])}px (not limited)"
        elif limit is not None:
            width_html = fmt_px(wf(v["body"]), limit)
        else:
            width_html = f"{wf(v['body'])}px"
        var_html += f"""<div class={cls}>
<div{(' class=loc-text' if loc_rtl else '')}{loc_attrs}><b>{esc_ml(v['body'])}</b></div>
<div class=rt>by {esc(v['author'])}, {esc(time.strftime('%Y-%m-%d', time.gmtime(v['ts'])))},
score <b>{v['score']}</b> ({v['up']}↑/{v['down']}↓){votes}{maint}
{('· ' + esc(v['status'])) if v['status'] not in ('proposed','accepted') else ''}
{('· from ' + esc(v['ref_lang'])) if v['ref_lang'] else ''}
{('· git ' + esc((v['git_commit'] or '')[:8])) if v['git_commit'] else ''}</div>
{ren_html}
{f'<div class=rt>width: {width_html} on {esc(surface)}</div>' if width_html else ''}
{rep_line}
</div>"""

    # proposal form (GET, no-JS; dry_run previews server-side)
    preview_html = ""
    if params.get("preview") is not None:
        cand = unicodedata.normalize("NFC", params.get("preview", ""))
        rep = checks.check_candidate(lang, key, cand, en_snapshot(store), locale_snapshot(store, lang),
                                     width_fn=wf, declared_budget=budget_override(store, key),
                                     mode=params.get("mode") or None,
                                     accepted_value=acc_text)
        cand = rep.normalized_value
        findings = "".join(
            f"<div class={'err' if f_['severity']=='error' else 'warn' if f_['severity']=='warning' else 'rt'}>"
            f"{esc(f_['check'])}: {esc(f_['message'])}</div>" for f_ in rep.findings)
        renders = render_preview(store, key, lang, cand) or []
        ren = "".join(
            f"<div class=rt{(' loc-text' if loc_rtl else '')}{loc_attrs}>"
            f"«{esc_ml(r['sample'])}»</div>" for r in renders[:6])
        is_noop = any(f_["check"] == "no_op" for f_ in rep.findings)
        verdict_line = "REFUSED - fix the errors" if rep.errors else \
            ("identical to the accepted text - a no-op; submitting is refused"
             if is_noop else
             f"passes{' with warnings (stored, but a maintainer override is needed to accept)' if rep.warnings else ' clean'} - submit below")
        preview_html = f"""<div class=variant><h3>preview</h3>
<div{(' class=loc-text' if loc_rtl else '')}{loc_attrs}>{esc_ml(cand)}</div>{ren}{findings}
<p class=dim>{verdict_line}</p></div>"""

    mode_field = ""
    if fam in ("stored_form", "agreement_variant") and lang != "en":
        mode_field = (f"<input type=hidden name=mode value={fam.replace('_variant','')}>")

    comments = store.q("SELECT * FROM comments WHERE key=? AND lang=? ORDER BY id DESC LIMIT 20",
                       key, lang)
    can_del = (lambda a: bool(ident) and (ident["name"] == a or is_maintainer(store, ident)))
    # (the session cookie carries the identity; the URL token, when given,
    # must travel with the form)
    tok_cf = (f"<input type=hidden name=token value=\"{esc(params.get('token',''))}\">"
              if ident and params.get("token") else "")

    def com_item(c):
        if c["deleted_ts"] is not None:
            return (f"<li><span class=dim>[removed] {esc(c['author'])} "
                    f"<span class=rt>{esc(time.strftime('%Y-%m-%d', time.gmtime(c['ts'])))}</span></span></li>")
        btn = ""
        if can_del(c["author"]):
            btn = (f" <form method=post action=/unit class=vote>"
                   f"{tok_cf}<input type=hidden name=action value=delete_comment>"
                   f"<input type=hidden name=key value=\"{esc(key)}\">"
                   f"<input type=hidden name=lang value=\"{esc(lang)}\">"
                   f"<input type=hidden name=comment_id value=\"{c['id']}\">"
                   f"<button title='remove this comment'>delete</button></form>")
        return (f"<li>{esc(c['author'])}: {esc(c['body'])} "
                f"<span class=rt>{esc(time.strftime('%Y-%m-%d', time.gmtime(c['ts'])))}</span>{btn}</li>")
    com_html = "".join(com_item(c) for c in comments)
    token_q = f"&token={quote(params.get('token',''))}" if params.get("token") else ""

    def token_input(size):
        # a signed-in human should not retype the token on every form
        if ident is not None:
            t = params.get("token", "")
            return (f'<input type=hidden name=token value="{esc(t)}">'
                    if t else "")
        return (f'<label>token <input name=token size={size} type=password '
                f'value="{esc(params.get("token", ""))}"></label>')

    # bd imwq: EN takes suggestions only - the wording says so
    form_head = "suggest a variant (EN takes suggestions only - a maintainer accepts)" \
        if lang == "en" else "propose a variant"
    # a gender token is picked from the three tokens, everything else is text
    value_input = (f'<label class=sr-only for=translation-input>the translation</label>'
                   f'<textarea id=translation-input name=preview rows=3 '
                   f'placeholder="the translation" enterkeyhint=done{loc_attrs}>'
                   f'{esc_textarea(params.get("preview", ""))}</textarea>')
    if gender_pick is not None:
        value_input = ('<label class=sr-only>the translation '
                       '<select name=preview>' + (
            "" if gender_pick else "<option value='' selected>- pick -</option>") + "".join(
            f'<option value="{g}"{" selected" if g == gender_pick else ""}>{g}</option>'
            for g in ("feminine", "masculine", "neuter")) + "</select></label>")
    form = f"""<h2>{form_head}</h2>
{guided}
<form class=tx method=post action=/unit#propose>
<input type=hidden name=key value="{esc(key)}">
<input type=hidden name=lang value="{esc(lang)}">
<input type=hidden name=ref value="{esc(ref)}">
{mode_field}
{value_input}
<br><label>note <input name=note size=40 value="{esc(params.get('note',''))}"></label>
<label>from <input name=ref_lang size=4 placeholder=ru value="{esc(params.get('ref_lang',''))}"></label>
{token_input(24)}
<br><button type=submit name=action value=propose>Submit</button>
<button type=submit name=action value=check>Check</button>
</form>
<p class=dim>Submit validates and stores in one step; Check previews the
validation without storing.
{('To save a proposal, enter your identity token or <a href=/identity>sign in</a>.' if not ident else '')}</p>"""
    if not_carried:
        # the API refuses these keys - say why instead of offering the box
        why = "There is nothing to propose here - the game uses the name. "
        form = (f"<h2>nothing to propose</h2>{guided}<p>{why}"
                f'<a href=/help#family-{esc(fam)}>What is a {esc(fam)}?</a></p>')
        preview_html = ""

    hist = do_history(store, {"key": key, "lang": lang})
    ev_html = "".join(
        f"<li><span class=rt>{esc(time.strftime('%Y-%m-%d %H:%M', time.gmtime(e['ts'])))}</span> "
        f"{esc(event_words(e['kind'], e['data'], key))} "
        f"<span class=dim>{esc(e['actor'])}</span></li>"
        for e in reversed(hist["events"]))

    status_badge = f"<span class=badge>{esc(u['status'] if u else 'missing')}</span>"
    stale_note = ""
    if u and u["status"] == "stale" and u["stale_since"]:
        stale_note = f"<p class=warn>stale since {esc(time.strftime('%Y-%m-%d', time.gmtime(u['stale_since'])))} - the English source changed after this translation was accepted; it still ships.</p>"
    if fam == "agreement_variant":
        blocked_by_source = agreement_source_blocked(store, key)
    elif fam == "stored_form":
        blocked_by_source = False
    else:
        blocked_by_source = bool(
            en_u and (en_u["accepted"] is None or en_u["status"] == "absent")) \
            or (en_text is not None and en_text.strip() == "")
    blocked_note = ""
    if blocked_by_source:
        blocked_note = ('<p class=warn>the English source of this key is empty '
                        '- the unit is blocked_by_source and out of every '
                        'queue until the source exists.</p>')
    agreement_html = ""
    if fam == "agreement_variant":
        agreement_html = ("<br><span class=dim>" +
                          esc(agreement_source_note(store, lang, key)) + "</span>")
    covered_note = ""
    if u and u["status"] == "covered":
        why = ""
        ev = store.q1("SELECT data FROM events WHERE kind='covered' AND key=? "
                      "AND lang=? ORDER BY id DESC LIMIT 1", key, lang)
        if ev and ev["data"]:
            try:
                why = json.loads(ev["data"]).get("reason", "")
            except Exception:
                why = ""
        base_serves = why or ("the locale's grammar does not carry this "
                              "shape - the base sentence serves for every "
                              "subject")
        covered_note = ("<p class=dim><b>covered by the base</b> - this unit "
                        f"is not work in {esc(lang)}: {esc(base_serves)}. "
                        "The runtime falls back to the base; a proposal that "
                        "differs genuinely may still replace it.</p>")
    # the accepted-width line only when there is something to measure
    # (bd rwsc: no stray "width: (derived)" on an empty unit)
    acc_w = wf(acc_text or "")
    width_line = (f"width: {fmt_px(acc_w, limit) if limit is not None else str(acc_w) + 'px'}"
                  f" ({esc(origin)})") if (acc_text or limit is not None) else \
                 f"<span class=dim>no accepted text yet</span>"
    if no_budget:
        width_line = "<span class=dim>not rendered in the game - no width budget</span>"
    elif not_limited:
        width_line = ("<span class=dim>not limited - multiline text "
                      "(no width budget)</span>")
    elif limit is not None and not acc_text:
        width_line = (f"limit {limit}px ({esc(origin)}) - "
                      "<span class=dim>no accepted text yet</span>")

    notes = ""
    if params.get("submitted"):
        notes = ('<p class=ok>the proposal was stored - it appears in the '
                 'variants below.</p>')
    elif params.get("submit_refused"):
        notes = ('<p class=err>the submission was refused - the preview shows '
                 'the verdict; fix the errors and submit again.</p>')
    if params.get("err"):
        notes += f'<p class=err>{esc(params["err"])}</p>'

    body = f"""
<p><code>{esc(key)}</code> {status_badge}
{family_link(fam)} <span class=badge>{esc('not rendered' if no_budget else surface)}</span>
{width_line}</p>
{notes}{help_html}{stale_note}{blocked_note}{covered_note}
<h2>source and reference</h2>
<table class=src>
<tr><th>en (source)</th><td><span class=en lang=en dir=ltr>{esc_ml(en_text or ('no such data in English - the language does not read gender' if fam == 'gender_token' else ('no English source - stored form of the localized name' if fam == 'stored_form' else '(empty in git - blocked_by_source)')))}</span>{alias_note}{agreement_html}</td></tr>
{ref_blocks}
</table>
{close_suggest}
<h2>usage in the game{f' ({usage_n})' if usage_n else ''}</h2>
{entity_picture(store, key)}<ul class=usage>{usage_html}</ul>
{shots_html}
{ctx_html}
{gloss_hits}
<h2>variants ({len(variants_of(store, key, lang))})</h2>
{var_html or '<p class=dim>no variants yet</p>'}
<div id=propose>
{preview_html}
{form}
</div>
<h2>discussion</h2>
<ul>{com_html or '<li class=dim>no comments</li>'}</ul>
<form method=post action=/unit>
<input type=hidden name=key value="{esc(key)}"><input type=hidden name=lang value="{esc(lang)}">
<input type=hidden name=action value=comment>
<label class=sr-only for=ctext>discuss this string</label>
<input id=ctext name=ctext size=60 placeholder="discuss this string">
{token_input(24)}
<input type=submit value=comment></form>
<h2>history</h2>
<ul>{ev_html or '<li class=dim>no events</li>'}</ul>
"""
    return page(key, body, subtitle=f"{lang} - {fam}", lang=lang)


# ---------------------------------------------------------------- snapshots
def en_snapshot(store):
    out = {r["k"]: r["b"] for r in store.q(
        "SELECT u.key AS k, t.body AS b FROM units u"
        " JOIN variants v2 ON v2.hash=u.accepted JOIN texts t ON t.hash=v2.text_hash"
        " WHERE u.lang='en' AND u.accepted IS NOT NULL")}
    # English does not carry an agreement variant row (the base serves every
    # subject): expose the derived base sentence to the validator under the
    # variant key so its slots and width are checked against the reference
    for r in store.q("SELECT id FROM keys WHERE family='agreement_variant'"):
        if r["id"] not in out:
            t = unit_en_text(store, r["id"])
            if t is not None:
                out[r["id"]] = t
    return out


def locale_snapshot(store, lang):
    return {r["k"]: r["b"] for r in store.q(
        "SELECT u.key AS k, t.body AS b FROM units u"
        " JOIN variants v2 ON v2.hash=u.accepted JOIN texts t ON t.hash=v2.text_hash"
        " WHERE u.lang=? AND u.accepted IS NOT NULL", lang)}


# ---------------------------------------------------------------- more pages
def do_identity_view(store, params, ident):
    """GET /api/identity_view - who am I (by token/cookie) + recent identities."""
    out = {"identity": None}
    if ident:
        out["identity"] = {"name": ident["name"], "standing": ident["standing"],
                           "karma": karma_of(store, ident["name"])}
    rows = store.q("SELECT name, standing, created FROM identities "
                   "ORDER BY created DESC LIMIT 20")
    out["recent"] = [{"name": r["name"], "standing": r["standing"],
                      "created": r["created"]} for r in rows]
    return out


FATE_KINDS = ("acceptance", "demotion", "moderation", "contested", "dispute_closed")


def do_my(store, ident, params):
    """GET /api/my[&since=<event id>] - my work: every variant I proposed
    with its fate (a maintainer reject stores `withdrawn` like an author
    withdraw - the event tells them apart), and the events addressed to me
    since the cursor (qa round 13: the review was a black box)."""
    name = ident["name"]
    since = int(params.get("since", 0) or 0)
    fate = {}
    latest = {}
    events = store.q("SELECT * FROM events WHERE addressee=? OR actor=? "
                     "ORDER BY id DESC LIMIT 1000", name, name)
    for e in events:
        try:
            d = json.loads(e["data"]) if e["data"] else {}
        except ValueError:
            d = {}
        vh = d.get("variant") if isinstance(d, dict) else None
        if not vh or e["kind"] not in FATE_KINDS or e["id"] <= latest.get(vh, 0):
            continue
        if e["kind"] == "moderation" and d.get("action") == "stale":
            continue   # the unit's state, reported through unit_status
        latest[vh] = e["id"]
        act = d.get("action")
        if e["kind"] == "acceptance" or act in ("accept", "accept_override"):
            f = "accepted"
        elif act == "reject" or act in ("incompetent", "vandalism"):
            f = "rejected"
        elif act == "withdraw":
            f = "withdrawn"
        elif e["kind"] == "demotion":
            f = "demoted"
        elif e["kind"] == "contested":
            f = "contested"
        else:
            f = "dispute_closed"
        fate[vh] = {"fate": f, "reason": d.get("reason") or "", "by": e["actor"],
                    "event": e["id"], "ts": e["ts"]}
    rows = store.q(
        "SELECT v.hash, v.key, v.lang, v.ts, v.status, v.source, t.body AS text, "
        "u.status AS unit_status, (u.accepted=v.hash) AS is_accepted "
        "FROM variants v JOIN texts t ON t.hash=v.text_hash "
        "LEFT JOIN units u ON u.key=v.key AND u.lang=v.lang "
        "WHERE v.author=? AND v.source!='import' ORDER BY v.ts DESC", name)
    counts = {}
    proposals = []
    for r in rows:
        f = dict(fate.get(r["hash"], {"fate": None, "reason": "", "by": None,
                                      "event": None, "ts": None}))
        if f["fate"] is None:
            f["fate"] = ("accepted" if r["is_accepted"] else
                         "withdrawn" if r["status"] == "withdrawn" else
                         "covered" if r["status"] == "covered" else "waiting")
        counts[f["fate"]] = counts.get(f["fate"], 0) + 1
        proposals.append({"hash": r["hash"], "key": r["key"], "lang": r["lang"],
                          "ts": r["ts"], "status": r["status"], "text": r["text"],
                          "unit_status": r["unit_status"], **f})
    new = [dict(e) for e in reversed(events) if e["id"] > since][:200]
    return {"identity": {"name": name, "standing": ident["standing"],
                         "karma": karma_of(store, name)},
            "counts": counts, "proposals": proposals, "events": new,
            "since": max([e["id"] for e in new] + [since])}


def page_my(store, params, ident):
    if ident is None:
        return page("My work", '<p class=warn>sign in to see your work.</p>'
                    '<p><a href=/identity>identity page</a> - enter your token or '
                    'claim a name; the session cookie keeps you signed in.</p>')
    d = do_my(store, ident, params)
    c = d["counts"]
    order = [("waiting", "waiting for review"), ("accepted", "accepted"),
             ("rejected", "turned down"), ("withdrawn", "withdrawn"),
             ("covered", "covered by the base form"), ("contested", "disputed"),
             ("demoted", "demoted")]
    body = (f"<p>you are <b>{esc(ident['name'])}</b>, standing "
            f"<b>{esc(ident['standing'])}</b>, karma <b>{d['identity']['karma']}</b>"
            f" (<a href=/ledger?identity={quote(ident['name'])}>ledger</a>).</p>"
            "<p>" + " · ".join(f"{esc(label)}: <b>{c.get(k, 0)}</b>" for k, label in order)
            + "</p>")
    def my_item(p, k):
        when = time.strftime('%Y-%m-%d', time.gmtime(p["ts"]))
        note = ""
        if k == "rejected":
            note = f" <span class=err>- {esc(p['reason'] or 'no reason given')} (by {esc(p['by'] or '?')})</span>"
        elif k == "accepted" and p.get("by") and p["by"] != ident["name"]:
            note = f" <span class=ok>- accepted by {esc(p['by'])}</span>"
        elif k == "contested":
            note = ' <span class=warn>- a downvote disputes it</span>'
        stale = ' <span class=warn>(the English source changed since)</span>' \
            if p.get("unit_status") == "stale" and k == "accepted" else ""
        return (f"<li><a href=/unit?key={quote(p['key'])}&lang={quote(p['lang'] or 'en')}>"
                f"{esc(p['key'])}</a> <span class=rt>[{esc(p['lang'] or '')}] {when}</span>"
                f"<br><span class=en{lang_attr(p['lang'] or 'en')}>{esc_ml(p['text'])}</span>{note}{stale}</li>")

    for k, label in order:
        rows = [p for p in d["proposals"] if p["fate"] == k]
        if not rows:
            continue
        if len(rows) > 6:
            # long lists: collapse by language so a phone is not one wall
            by_lang = {}
            for p in rows:
                by_lang.setdefault(p["lang"] or "en", []).append(p)
            items = ""
            for lang_code in sorted(by_lang):
                sub = "".join(my_item(p, k) for p in by_lang[lang_code])
                items += (f"<details class=mygroup><summary>{esc(lang_code)} "
                          f"({len(by_lang[lang_code])})</summary>"
                          f"<ul>{sub}</ul></details>")
            body += f"<h2>{esc(label)}</h2>{items}"
        else:
            items = "".join(my_item(p, k) for p in rows)
            body += f"<h2>{esc(label)}</h2><ul>{items}</ul>"
    if d["events"]:
        ev = "".join(f"<li><span class=rt>{esc(time.strftime('%Y-%m-%d %H:%M', time.gmtime(e['ts'])))}</span> "
                     f"{esc(event_words(e['kind'], e['data'], e['key']))} "
                     f"<span class=dim>{esc(e['actor'])}</span></li>"
                     for e in reversed(d["events"]))
        body += f"<h2>what happened</h2><ul>{ev}</ul>"
    return page("My work", body)


def page_identity(store, params, headers=None):
    """Returns (html, cookie_token) - the cookie is set on a claim or on a
    valid token entry (bd wmw3: the human session)."""
    headers = headers or {}
    token = params.get("token", "")
    claim_name = params.get("claim", "")
    recover_name = params.get("recover_name", "")
    recover_token = params.get("recover_token", "")
    claim_out = ""
    ident_row, _ = get_identity(store, params, {})
    cookie_token = token if ident_row else None
    if token and ident_row is None and not claim_name and not recover_name:
        # bd walh.7 (qa round 7): a wrong token silently re-rendered the form
        claim_out = ("<div class=err><b>invalid token</b> - no identity "
                     "matches it. Tokens are shown once at claim; use the "
                     "recovery token below or claim a new identity if the "
                     "token is lost.</div>")
    if claim_name and not cookie_token:
        try:
            r = do_identity_claim(store, {"name": claim_name}, params.get("_ip", ""))
            claim_out = (f"<div class=variant><b>identity {esc(r['identity'])} claimed.</b><br>"
                         f"token: <code>{esc(r['token'])}</code> - shown ONCE, store it.<br>"
                         f"recovery token: <code>{esc(r['recovery_token'])}</code> - "
                         f"shown ONCE, store it in a safe place (it can issue a new token).<br>"
                         f"<span class=rt>{esc(r['note'])}</span></div>")
            cookie_token = r["token"]
        except ApiError as e:
            claim_out = f"<div class=err>{esc(e.message)}</div>"
    if recover_name and recover_token and not cookie_token:
        try:
            r = do_identity_recover(store, {"name": recover_name,
                                            "recovery_token": recover_token},
                                    params.get("_ip", ""))
            claim_out = (f"<div class=variant><b>identity {esc(r['identity'])} "
                         f"recovered.</b><br>new token: <code>{esc(r['token'])}</code> "
                         f"- shown ONCE, store it.<br>new recovery token: "
                         f"<code>{esc(r['recovery_token'])}</code> - shown ONCE.<br>"
                         f"<span class=rt>{esc(r['note'])}</span></div>")
            cookie_token = r["token"]
        except ApiError as e:
            claim_out = f"<div class=err>{esc(e.message)}</div>"
    ident, name = get_identity(store, params, headers)
    mine = ""
    if ident:
        k = karma_of(store, name)
        mine = (f"<p>you are <b>{esc(name)}</b>, standing <b>{esc(ident['standing'])}</b>, "
                f"karma <b>{k}</b> (<a href=/ledger?identity={quote(name)}>ledger</a>, "
                f"<a href=/my>my work</a>).</p>")
    recent = store.q("SELECT name, standing, created FROM identities ORDER BY created DESC LIMIT 20")
    rows = "".join(f"<tr><td><a href=/ledger?identity={quote(r['name'])}>{esc(r['name'])}</a></td>"
                   f"<td>{esc(r['standing'])}</td>"
                   f"<td class=rt>{esc(time.strftime('%Y-%m-%d', time.gmtime(r['created'])))}</td></tr>"
                   for r in recent)
    body = f"""{claim_out}{mine}
<h2 id=claim>claim an identity</h2>
<form method=get action=/identity><label>name <input name=claim size=20 pattern="[A-Za-z0-9_-]{{1,32}}" autocomplete=username autocapitalize=off autocorrect=off spellcheck=false enterkeyhint=go></label>
<input type=submit value=claim></form>
<p class=dim>Name rules: 1-32 letters, digits, _ or -. Self-declared, on the meritocracy path: propose and vote
immediately; edits from the first review on. Vandalism or incompetency costs
karma (ledger is public); standing is set by the periodic review.</p>
<h2>recent identities</h2>
<table><tr><th>name</th><th>standing</th><th>created</th></tr>{rows}</table>
<p class=dim>Names are self-declared; QA probe identities may appear on this public list.</p>
{('<p class=rt>your token works in the URL (?token=...), the X-L10n-Token '
              'header, or as a session cookie - entering it here (or claiming) '
              'sets one, so the URL stays clean.</p>' if ident else '<p class=rt>keep the token secret: it is your identity. '
              'Claiming an identity or entering your token below sets a session cookie.</p>')}
<h2 id=token>enter your token</h2>
<form method=get action=/identity><label>token <input name=token size=40 type=password autocomplete=off autocapitalize=off autocorrect=off spellcheck=false></label>
<input type=submit value="sign in"></form>
<h2 id=recover>recover an identity</h2>
<p class=dim>Lost the token? Paste the recovery token you stored at claim.</p>
<form method=get action=/identity><label>name <input name=recover_name size=20
pattern="[A-Za-z0-9_-]{{1,32}}" autocapitalize=off autocorrect=off spellcheck=false></label>
<label>recovery token <input name=recover_token size=40 type=password
autocomplete=off autocapitalize=off autocorrect=off spellcheck=false></label>
<input type=submit value=recover></form>"""
    return page("Identity", body), cookie_token


def page_ledger(store, params):
    name = params.get("identity", "")
    if not name:
        raise ApiError(400, "missing_params", "identity required")
    i = store.q1("SELECT * FROM identities WHERE name=?", name)
    k = karma_of(store, name)
    rows = store.q("SELECT * FROM karma_ledger WHERE identity=? ORDER BY id DESC LIMIT 100", name)
    led = "".join(f"<tr><td class=rt>{esc(time.strftime('%Y-%m-%d %H:%M', time.gmtime(r['ts'])))}</td>"
                  f"<td class={'ok' if r['delta'] > 0 else 'err'}>{r['delta']:+d}</td>"
                  f"<td>{esc(r['cause'])}</td>"
                  f"<td><a href='/unit?key={quote(r['key'] or '')}&lang={r['lang'] or 'en'}'>{esc(r['key'] or '')}</a></td></tr>"
                  for r in rows)
    subs = store.q("SELECT key, lang, ts, status, hash FROM variants WHERE author=? "
                   "ORDER BY ts DESC LIMIT 50", name)
    subs_html = "".join(
        f"<tr><td class=rt>{esc(time.strftime('%Y-%m-%d', time.gmtime(r['ts'])))}</td>"
        f"<td><a href='/unit?key={quote(r['key'])}&lang={r['lang']}'>{esc(r['key'])}</a></td>"
        f"<td>{esc(r['lang'])}</td><td>{esc(r['status'])}</td></tr>" for r in subs)
    body = (f"<p><b>{esc(name)}</b> - standing <b>{esc(i['standing'] if i else '?')}</b>, "
            f"karma <b>{k}</b>. The ledger is append-only and public.</p>"
            f"<h2>karma ledger</h2><table><tr><th>when</th><th>delta</th><th>cause</th>"
            f"<th>key</th></tr>{led}</table>"
            f"<h2>submissions</h2><table><tr><th>when</th><th>key</th><th>lang</th>"
            f"<th>status</th></tr>{subs_html}</table>")
    return page(f"{name} - identity", body)


QUALITY_WARNING_CHECKS = {"script_test", "format_signature",
                          "escape_literal", "quote_leak"}


def quality_findings(store, params=None):
    """Accepted variants whose stored validation report carries a data-quality
    finding (import-time validator, qa D1-D5). Info/noise findings stay out of
    the queue; the full report remains on the variant."""
    params = params or {}
    limit = max(1, min(int(params.get("limit", 50) or 50), 500))
    offset = max(0, int(params.get("offset", 0) or 0))
    lang = params.get("lang") or None
    only_check = params.get("check") or None
    sql = ("SELECT v.hash, v.lang, v.key, v.report, t.body FROM variants v"
           " JOIN texts t ON t.hash=v.text_hash"
           " JOIN units u ON u.accepted=v.hash AND u.key=v.key AND u.lang=v.lang"
           " WHERE v.report IS NOT NULL")
    args = []
    if lang:
        sql += " AND v.lang=?"
        args.append(lang)
    sql += " ORDER BY v.lang, v.key"
    out = []
    for r in store.q(sql, *args):
        try:
            rep = json.loads(r["report"])
        except (TypeError, ValueError):
            continue
        hits = []
        for f in rep.get("findings", []):
            c = f.get("check")
            if f.get("severity") == "error" or c in QUALITY_WARNING_CHECKS:
                if only_check and c != only_check:
                    continue
                hits.append(f)
        if hits:
            out.append({
                "key": r["key"], "lang": r["lang"], "variant": r["hash"],
                "text": r["body"], "findings": hits,
                "errors": sum(1 for f in hits if f.get("severity") == "error"),
                "warnings": sum(1 for f in hits if f.get("severity") == "warning"),
            })
    return {"total": len(out), "limit": limit, "offset": offset,
            "findings": out[offset:offset + limit]}


def page_review(store, params, ident):
    since = params.get("since", "")
    if since:
        since_ts = int(since)
    else:
        r = store.q1("SELECT ts FROM events WHERE kind='review_sweep' ORDER BY id DESC LIMIT 1")
        since_ts = (r["ts"] if r else 0)
    maint = is_maintainer(store, ident)
    t = params.get("token", "")
    tok_f = f'<input type=hidden name=token value="{esc(t)}">' if t else ""
    q = review_queue(store, since_ts)
    rows = ""
    for r in q:
        mark = f" <span class=err>{r['marks']} marks</span>" if r["marks"] else ""
        act = ""
        if maint:
            act = (f"<form method=post action=/review class=vote>"
                   f"<input type=hidden name=action value=moderate>"
                   f"<input type=hidden name=maction value=vet>"
                   f"<input type=hidden name=identity value=\"{esc(r['identity'])}\">"
                   f"{tok_f}<button>vet</button></form>"
                   f"<form method=post action=/review class=vote>"
                   f"<input type=hidden name=action value=moderate>"
                   f"<input type=hidden name=maction value=flag>"
                   f"<input type=hidden name=identity value=\"{esc(r['identity'])}\">"
                   f"{tok_f}<button>flag</button></form>")
        rows += (f"<tr><td><a href=/ledger?identity={quote(r['identity'])}>{esc(r['identity'])}</a></td>"
                 f"<td>{esc(r['standing'])}</td><td>{r['submissions']}</td>"
                 f"<td class=ok>{r['accepted']}</td><td>{mark}{act}</td></tr>")
    sweep = ""
    if maint:
        sweep = ("<form method=get action=/review><input type=hidden name=token "
                 f"value=\"{esc(params.get('token', ''))}\">"
                 "<input type=submit name=sweep value=\"mark reviewed\"></form>")
    if params.get("sweep") and maint:
        with store.write() as conn:
            record_event(conn, "review_sweep", None, None, ident["name"], {})
    # pending proposals (bd wmw3): the proposal queue with accept/reject
    def pend_form(maction, p):
        if not maint:
            return ""
        return (f"<form method=post action=/review class=vote>"
                f"<input type=hidden name=action value=moderate>"
                f"<input type=hidden name=maction value={maction}>"
                f"<input type=hidden name=variant value=\"{esc(p['hash'])}\">"
                f"<input type=hidden name=key value=\"{esc(p['key'])}\">"
                f"<input type=hidden name=lang value=\"{esc(p['lang'])}\">"
                f"{tok_f}<button>{maction}</button></form>")
    try:
        poffset = max(int(params.get("poffset", 0) or 0), 0)
        qoffset = max(int(params.get("qoffset", 0) or 0), 0)
    except ValueError:
        raise ApiError(400, "bad_params", "offsets are integers")
    pend_limit = 20
    pend_total = store.q1(
        "SELECT count(*) AS n FROM variants WHERE status='proposed' "
        "AND source='api'")["n"]
    pend_rows = ""
    for p in pending_proposals(store, pend_limit, poffset):
        warn = f" <span class=warn>{p['warnings']} warn</span>" if p["warnings"] else ""
        pend_rows += (f"<tr><td><a href='/unit?key={quote(p['key'])}&lang={p['lang']}'>"
                      f"<code>{esc(p['key'])}</code></a> <span class=rt>{esc(p['lang'])}</span></td>"
                      f"<td{lang_attr(p['lang'])}>{esc_ml((p['text'] or '')[:120])}</td>"
                      f"<td>{esc(p['author'])} <span class=rt>({esc(p['author_standing'] or '?')})</span></td>"
                      f"<td class=rt>{esc(time.strftime('%m-%d', time.gmtime(p['ts'])))}{warn}</td>"
                      f"<td>{pend_form('accept', p)}{pend_form('reject', p)}</td></tr>")
    p_nav = pagination(params, poffset, pend_limit, pend_total,
                       offset_name="poffset")
    if pend_rows:
        pend_section = (f"<h2>pending proposals ({pend_total})</h2>{p_nav}"
                        "<table><tr><th>unit</th><th>text</th><th>author</th>"
                        "<th>when</th><th>actions</th></tr>" + pend_rows
                        + "</table>" + p_nav)
    elif pend_total:
        pend_section = (f"<h2>pending proposals ({pend_total})</h2>{p_nav}"
                        "<p class=dim>no proposals on this page.</p>" + p_nav)
    else:
        pend_section = ("<h2>pending proposals</h2><p class=dim>none - every "
                        "proposal is accepted or withdrawn.</p>")
    # data-quality queue: accepted imported strings that the validator
    # refuses/warns about (qa report D1-D5; runs at build_db import)
    qf = quality_findings(store, {"limit": 20, "offset": qoffset})
    qrows = ""
    for item in qf["findings"]:
        checks_txt = ", ".join(sorted({f.get("check", "?")
                                       for f in item["findings"]}))
        sev_cls = "err" if item["errors"] else "warn"
        qrows += (f"<tr><td><a href='/unit?key={quote(item['key'])}&lang={quote(item['lang'])}'>"
                  f"<code>{esc(item['key'])}</code></a></td>"
                  f"<td>{esc(item['lang'])}</td>"
                  f"<td class={sev_cls}>{item['errors']} err / {item['warnings']} warn</td>"
                  f"<td>{esc(checks_txt)}</td>"
                  f"<td{lang_attr(item['lang'])}>{esc_ml(item['text'][:80])}</td></tr>")
    q_nav = pagination(params, qoffset, 20, qf["total"], offset_name="qoffset")
    q_section = (f"<h2>data quality ({qf['total']})</h2>" + q_nav
                 + (f"<table><tr><th>unit</th><th>lang</th><th>findings</th>"
                    f"<th>checks</th><th>text</th></tr>{qrows}</table>" + q_nav
                    if qrows else "<p class=dim>no imported validation findings.</p>"))
    hint = "" if maint else (
        '<p class=dim>Review actions (vet, flag, accept, reject) are for '
        'maintainers - <a href=/identity>sign in</a> with your identity '
        'token to act.</p>')
    body = (f"<p>Identities with activity since the last review. The review "
            f"reads what each proposed, how its proposals resolved, and its "
            f"karma ledger. Vandalism found here costs its author.</p>{hint}"
            f"<table><tr><th>identity</th><th>standing</th><th>submissions</th>"
            f"<th>accepted</th><th>marks</th></tr>{rows}</table>{sweep}"
            f"{pend_section}{q_section}")
    return page("Review", body)


def event_words(kind, data_json, key=None):
    """An event's raw JSON payload as a human phrase (bd imwq)."""
    try:
        d = json.loads(data_json) if data_json else {}
    except Exception:
        return (data_json or "")[:150]
    if not isinstance(d, dict):
        return str(d)[:150]
    if kind == "acceptance":
        prev = f" (was {str(d.get('prev'))[:10]})" if d.get("prev") else ""
        return f"accepted {str(d.get('variant', ''))[:10]} by {d.get('rule', '?')}, author {d.get('author', '?')}{prev}"
    if kind == "proposal":
        cov = " (covered by base)" if d.get("covered") else ""
        return (f"proposed {str(d.get('variant', ''))[:10]} "
                f"({d.get('verdict', '?')}){cov}")
    if kind == "covered":
        return f"covered: {d.get('reason', 'the base serves for this locale')}"
    if kind == "demotion":
        return f"demoted {str(d.get('variant', ''))[:10]}: {d.get('reason', '')}"
    if kind == "contested":
        return f"challenger {str(d.get('challenger', ''))[:10]} against {str(d.get('accepted', ''))[:10]}"
    if kind == "dispute_closed":
        return "the dispute timed out - accepted text stays"
    if kind == "moderation" and d.get("action") == "comment_delete":
        return f"comment {d.get('comment')} removed{': ' + d.get('reason') if d.get('reason') else ''}"
    if kind == "moderation":
        return f"{d.get('action', '?')} {str(d.get('variant', ''))[:10]}{': ' + d.get('reason') if d.get('reason') else ''}"
    if kind == "review":
        return f"{d.get('action', '?')} identity {d.get('identity', '?')}{': ' + d.get('reason') if d.get('reason') else ''}"
    if kind == "source_sync":
        return (f"git {str(d.get('commit', ''))[:10]}: {d.get('changed_en', 0)} EN changed,"
                f" {d.get('new', 0)} new, {d.get('removed', 0)} removed,"
                f" {d.get('stale_marked', 0)} marked stale")
    if kind == "lang_request":
        return f"asked for language {d.get('code')} ({d.get('name')})"
    if kind == "lang_request_vote":
        return f"voted for language {d.get('code')} ({d.get('name')})"
    if kind == "lang_request_status":
        return f"language {d.get('code')} is {d.get('status')}"
    if kind == "shots_sync":
        return (f"screenshot index {d.get('lang')}/{d.get('orient')}: "
                f"{d.get('shots', 0)} windows, {d.get('texts', 0)} text elements")
    if kind == "usage_sync":
        st = d.get("stats") or {}
        return (f"call-site index at {str(d.get('commit', ''))[:10]}: {d.get('rows', 0)} rows"
                f" ({st.get('direct', 0)} keys with direct sites,"
                f" {st.get('resolved', 0)} resolved by convention,"
                f" {st.get('unresolved', 0)} unreferenced)")
    if kind == "git_diverge":
        keys = d.get("diverged_keys") or []
        n = d.get("diverged_units", len(keys))
        head = ", ".join(keys[:4])
        more = f" (+{n - len(keys)} more)" if n > len(keys) and keys else ""
        return f"{n} unit(s) differ from git: {head}{more}"
    if kind == "budget":
        return (f"surface override: surface={d.get('surface')}, "
                f"limit={d.get('limit')}px, hard={d.get('hard')}")
    if kind == "review_sweep":
        return "review marked done"
    parts = ", ".join(f"{k}: {str(v)[:40]}" for k, v in list(d.items())[:4])
    return parts[:150]


def do_leaderboard(store, params):
    """GET /api/leaderboard - by karma (accepted work earns, vandalism costs)."""
    rows = store.q(
        "SELECT l.identity AS name, SUM(l.delta) AS karma FROM karma_ledger l "
        "GROUP BY l.identity ORDER BY karma DESC LIMIT 50")
    acc = store.q(
        "SELECT v.author AS name, count(*) AS n FROM units u JOIN variants v "
        "ON v.hash=u.accepted WHERE v.source='api' GROUP BY v.author "
        "ORDER BY n DESC LIMIT 50")
    by_name = {r["name"]: r["n"] for r in acc}
    return {"leaderboard": [{"identity": r["name"], "karma": r["karma"],
                             "accepted": by_name.get(r["name"], 0)} for r in rows]}


def page_leaderboard(store, params):
    data = do_leaderboard(store, params)
    tr = ""
    for r in data["leaderboard"]:
        tr += (f"<tr><td><a href=/ledger?identity={quote(r['identity'])}>{esc(r['identity'])}</a></td>"
               f"<td>{r['karma']:+d}</td><td class=ok>{r['accepted']}</td></tr>")
    body = (f"<p>By karma (accepted work earns, vandalism and incompetency "
            f"cost; being turned down is free).</p>"
            f"<table><tr><th>identity</th><th>karma</th><th>accepted</th></tr>{tr}</table>")
    return page("Leaderboard", body)


def page_activity(store, params, fmt):
    if fmt == "rss":
        rows = do_activity(store, params)["events"]
        items = ""
        for e in rows[:50]:
            items += (f"<item><title>{esc(e['kind'])} {esc(e['key'] or '')} [{esc(e['lang'] or '')}]</title>"
                      f"<description>{esc(e['actor'])} - {esc(event_words(e['kind'], e['data'], e['key']))}</description>"
                      f"<guid>{e['id']}</guid>"
                      f"<pubDate>{time.strftime('%a, %d %b %Y %H:%M:%S GMT', time.gmtime(e['ts']))}</pubDate>"
                      f"</item>")
        return ("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
                "<rss version=\"2.0\"><channel><title>RPD l10n activity</title>"
                f"<link>https://l10n.nyrds.net/</link><description>what changed</description>"
                f"{items}</channel></rss>")
    try:
        limit = max(1, min(int(params.get("limit", 25) or 25), 100))
        offset = max(int(params.get("offset", 0) or 0), 0)
    except ValueError:
        raise ApiError(400, "bad_params", "limit and offset are integers")
    data = do_activity(store, dict(params, limit=limit, offset=offset))
    rows = data["events"]
    tr = ""
    for e in rows:
        key_link = (f"<a href=/unit?key={quote(e['key'])}&lang={e['lang'] or 'en'}>"
                    f"{esc(e['key'])}</a>") if e["key"] else ""
        tr += (f"<tr><td class=rt>{esc(time.strftime('%m-%d %H:%M', time.gmtime(e['ts'])))}</td>"
               f"<td>{esc(e['kind'])}</td>"
               f"<td>{key_link}</td>"
               f"<td>{esc(e['lang'] or '')}</td><td>{esc(e['actor'])}</td>"
               f"<td class=rt>{esc(event_words(e['kind'], e['data'], e['key']))}</td></tr>")
    since = rows[-1]["id"] if rows else 0
    page_nav = pagination(params, offset, limit, data["total"])
    if rows:
        table_html = (f"<table><tr><th>when</th><th>what</th><th>key</th><th>lang</th>"
                      f"<th>who</th><th>data</th></tr>{tr}</table>")
    else:
        table_html = "<p class=dim>no activity yet.</p>"
    body = (page_nav + table_html + page_nav +
            f"<p><a href=/activity?since={since}>older</a> · "
            f"<a href=/activity?format=rss>RSS</a></p>")
    return page("Activity", body)


# ------------------------------------------------------- language requests
# a language the game does not ship yet: anyone with an identity asks for
# it, everyone with an identity gets one vote on it, a maintainer moves it
# along open -> planned -> shipped (or declined)
LANG_CODE = re.compile(r"^[a-z]{2,3}(-[A-Za-z0-9]{2,8})?$")
LANG_REQUEST_STATES = ("open", "planned", "shipped", "declined")


def norm_lang_code(raw):
    """PT_RBR / pt-br -> pt-rBR: the site's spelling of an Android locale
    (lowercase language, r + uppercase region)."""
    parts = re.split(r"[-_]", (raw or "").strip())
    code = parts[0].lower()
    if len(parts) > 1 and parts[1]:
        region = parts[1]
        code += "-r" + (region.upper() if region.isalpha() else region)
    return code


def create_lang_request_tables(conn):
    conn.execute("CREATE TABLE IF NOT EXISTS lang_requests("
                 "code TEXT PRIMARY KEY, name TEXT, note TEXT, author TEXT, "
                 "ts INT, status TEXT)")
    conn.execute("CREATE TABLE IF NOT EXISTS lang_request_votes("
                 "code TEXT, identity TEXT, ts INT, PRIMARY KEY(code, identity))")


def lang_request_rows(store, ident):
    """Every request with its vote counts; `mine` for the caller."""
    rows = store.q(
        "SELECT r.*, (SELECT count(*) FROM lang_request_votes v WHERE v.code=r.code) AS votes, "
        "(SELECT count(*) FROM lang_request_votes v JOIN identities i ON i.name=v.identity "
        " WHERE v.code=r.code AND i.standing='vetted') AS vetted "
        "FROM lang_requests r ORDER BY votes DESC, r.ts LIMIT 200")
    mine = set()
    if ident:
        mine = {r["code"] for r in store.q(
            "SELECT code FROM lang_request_votes WHERE identity=?", ident["name"])}
    out = []
    for r in rows:
        d = dict(code=r["code"], name=r["name"] or r["code"], note=r["note"] or "",
                 author=r["author"], ts=r["ts"], status=r["status"] or "open",
                 votes=r["votes"], vetted=r["vetted"], mine=r["code"] in mine)
        out.append(d)
    return out


def do_lang_requests(store, params, ident):
    """GET /api/lang_requests - the requested languages and the shipped ones."""
    return {"requests": lang_request_rows(store, ident),
            "locales": [dict(r) for r in store.q(
                "SELECT code, name FROM locales ORDER BY name")]}


def do_lang_request(store, params, ident, ip):
    """GET /api/lang_request?code=sv&name=Svenska&note=...&token  (identity) -
    ask for a language the game does not ship. The asker's vote is the
    first one."""
    if ident is None:
        raise ApiError(401, "no_identity", "requesting a language needs an identity token")
    code = norm_lang_code(params.get("code", ""))
    name = (params.get("name", "") or "").strip()[:40]
    note = (params.get("note", "") or "").strip()[:300]
    if not LANG_CODE.match(code):
        raise ApiError(400, "bad_code",
                       "a language code is 2-3 letters, optionally a region: sv, pt-rPT")
    request_rate("lang_request", ident, ip)
    if store.q1("SELECT 1 FROM locales WHERE code=?", code):
        raise ApiError(400, "locale_exists", f"{code} is already in the game")
    existing = store.q1("SELECT * FROM lang_requests WHERE code=?", code)
    if existing:
        out = {"requested": False, "exists": True}
        rows = [r for r in lang_request_rows(store, ident) if r["code"] == code]
        out["request"] = rows[0] if rows else None
        return out
    with store.write() as conn:
        create_lang_request_tables(conn)
        conn.execute("INSERT INTO lang_requests VALUES(?,?,?,?,?,?)",
                     (code, name or code, note, ident["name"], now(), "open"))
        conn.execute("INSERT OR IGNORE INTO lang_request_votes VALUES(?,?,?)",
                     (code, ident["name"], now()))
        record_event(conn, "lang_request", None, code, ident["name"],
                     {"code": code, "name": name or code, "note": note})
    rows = [r for r in lang_request_rows(store, ident) if r["code"] == code]
    return {"requested": True, "exists": False, "request": rows[0] if rows else None}


def do_lang_request_vote(store, params, ident, ip):
    """GET /api/lang_request_vote?code=sv&token  (identity) - vote for a
    requested language; a second call takes the vote back."""
    if ident is None:
        raise ApiError(401, "no_identity", "voting needs an identity token")
    code = norm_lang_code(params.get("code", ""))
    request_rate("vote", ident, ip)
    r = store.q1("SELECT * FROM lang_requests WHERE code=?", code)
    if r is None:
        raise ApiError(404, "no_request", f"nobody asked for {code} yet")
    with store.write() as conn:
        have = conn.execute("SELECT 1 FROM lang_request_votes WHERE code=? AND identity=?",
                            (code, ident["name"])).fetchone()
        if have:
            conn.execute("DELETE FROM lang_request_votes WHERE code=? AND identity=?",
                         (code, ident["name"]))
            voted = False
        else:
            conn.execute("INSERT INTO lang_request_votes VALUES(?,?,?)",
                         (code, ident["name"], now()))
            voted = True
        if voted:
            record_event(conn, "lang_request_vote", None, code, ident["name"],
                         {"code": code, "name": r["name"]}, addressee=r["author"])
    rows = [x for x in lang_request_rows(store, ident) if x["code"] == code]
    return {"voted": voted, "request": rows[0] if rows else None}


def do_lang_request_status(store, params, ident):
    """GET /api/lang_request_status?code=sv&status=planned&token  (maintainer)."""
    if ident is None or not is_maintainer(store, ident):
        raise ApiError(403, "not_maintainer", "a language request's state is a maintainer decision")
    code = norm_lang_code(params.get("code", ""))
    status = (params.get("status", "") or "").strip().lower()
    if status not in LANG_REQUEST_STATES:
        raise ApiError(400, "bad_status", "status is " + "|".join(LANG_REQUEST_STATES))
    with store.write() as conn:
        author = conn.execute("SELECT author FROM lang_requests WHERE code=?",
                              (code,)).fetchone()
        if author is None:
            raise ApiError(404, "no_request", f"nobody asked for {code}")
        conn.execute("UPDATE lang_requests SET status=? WHERE code=?", (status, code))
        record_event(conn, "lang_request_status", None, code, ident["name"],
                     {"code": code, "status": status}, addressee=author[0])
    rows = [x for x in lang_request_rows(store, ident) if x["code"] == code]
    return {"request": rows[0] if rows else None}


def page_languages(store, params, ident):
    """The request-a-language form, the requests by votes, the shipped ones.
    Signed out, the vote buttons lead to /identity instead of carrying a
    token box in every row."""
    data = do_lang_requests(store, params, ident)
    err = f'<p class=err>{esc(params["err"])}</p>' if params.get("err") else ""
    ok = (f'<p class=ok>requested <code>{esc(params["requested"])}</code> - '
          f'your vote counts first.</p>' if params.get("requested") else "")
    tok_f = ""
    tok_f = ""
    if not ident:
        tok_f = ('<label for=lrtok>token</label><input id=lrtok name=token type=password '
                 'autocomplete=off placeholder="from the identity page">')
        if params.get("token"):
            tok_f = tok_f.replace('<input id=lrtok',
                                  f'<input id=lrtok value="{esc(params["token"])}"')
    li = ""
    for r in data["requests"]:
        state = "" if r["status"] == "open" else f' <span class=badge>{esc(r["status"])}</span>'
        vetted = f", {r['vetted']} from vetted" if r["vetted"] else ""
        note = f"<br><span class=dim>{esc(r['note'])}</span>" if r["note"] else ""
        if ident:
            vote = (f'<form method=post action=/languages class=langvote>'
                    f'<input type=hidden name=action value=vote>'
                    f'<input type=hidden name=code value="{esc(r["code"])}">'
                    f'<button title="{"take your vote back" if r["mine"] else "vote for it"}">'
                    f'{"▼" if r["mine"] else "▲"} {r["votes"]}</button></form>')
        else:
            vote = (f'<a class="btn langvote" href="/identity" title="sign in to vote">'
                    f'▲ {r["votes"]}</a>')
        maint = ""
        if ident and is_maintainer(store, ident) and r["status"] != "shipped":
            maint = "".join(
                f'<form method=post action=/languages class=langvote>'
                f'<input type=hidden name=action value=status>'
                f'<input type=hidden name=status value={st}>'
                f'<input type=hidden name=code value="{esc(r["code"])}">'
                f'<button>{st}</button></form>'
                for st in ("planned", "shipped", "declined") if st != r["status"])
        li += (f'<li><div><b>{esc(r["name"])}</b> <code>{esc(r["code"])}</code>{state}'
               f'<br><span class=dim>asked by {esc(r["author"])} on '
               f'{esc(time.strftime("%Y-%m-%d", time.gmtime(r["ts"])))}{vetted}</span>{note}</div>'
               f'{vote}{maint}</li>')
    if not li:
        li = "<li class=dim>no language requested yet - be the first</li>"
    loc = "".join(
        f'<li><a href=/?lang={quote(l["code"])}>{esc(l["name"])}</a> '
        f'<code>{esc(l["code"])}</code></li>' for l in data["locales"])
    body = f"""
<p>The game ships {len(data["locales"])} languages. Yours is not among them?
Ask for it here - every identity gets one vote per language, and the most
voted ones are translated first. Asking and voting need a
<a href=/identity>token</a>; a vote is yours to take back until it counts.</p>
{err}{ok}
<h2>requested languages</h2>
<ol class=langreq>{li}</ol>
<h2>request a language</h2>
<form method=post action=/languages class=langform>
<input type=hidden name=action value=request>
<label for=lrcode>code</label><input id=lrcode name=code size=8 maxlength=16 required placeholder=sv
 pattern="[a-zA-Z]{{2,3}}([-_][a-zA-Z0-9]{{2,8}})?" title="2-3 letters, optionally a region: sv, pt-rPT">
<label for=lrname>name</label><input id=lrname name=name size=20 maxlength=40 placeholder=Svenska
 title="the language calls itself">
<label for=lrnote>why</label><input id=lrnote name=note size=40 maxlength=300 placeholder="who would play in it">
{tok_f}<input type=submit value=request></form>
<h2>languages in the game</h2>
<ul class=langship>{loc}</ul>"""
    return page("Languages", body)


def page_glossary(store, params):
    rows = store.q("SELECT * FROM glossary ORDER BY term LIMIT 500")
    tr = "".join(f"<tr><td><b>{esc(r['term'])}</b></td><td>{esc(r['lang'])}</td>"
                 f"<td{lang_attr(r['lang'])}>{esc(r['definition'])}</td></tr>"
                 for r in rows)
    if not rows:
        tr = '<tr><td colspan=3 class=dim>the glossary is empty yet - add the first term below</td></tr>'
    err = f'<p class=err>{esc(params["err"])}</p>' if params.get("err") else ""
    ident_, _ = get_identity(store, params, {})
    tok_f = f'<label>token <input name=token size=24 type=password value="{esc(params.get("token",""))}"></label>' \
        if params.get("token") else \
        '<label>token <input name=token size=24 type=password></label>'
    form = (f"<h2>add a term</h2>"
            f"<p class=dim>maintainers curate the glossary; translators meet "
            f"the terms on the unit pages and in the work queues.</p>"
            f"<form method=post action=/glossary>"
            f"<label>term <input name=term size=20></label> "
            f"<label>lang <input name=lang size=4 placeholder=en></label> "
            f"<label>definition <input name=definition size=50></label> "
            f"{tok_f} <input type=submit value=save></form>")
    body = (f"<p>The shared terminology: how the game's recurring words are "
            f"rendered in each language (bless, wand, dungeon levels...). "
            f"Maintainers fill it; translators check it on the unit page.</p>"
            f"{err}"
            f"<table><tr><th>term</th><th>lang</th><th>definition</th></tr>{tr}</table>"
            f"{form}")
    return page("Glossary", body)


ABOUT_TEXT = """The translation workspace of Remixed Dungeon
(https://github.com/NYRDS/remixed-dungeon). The community proposes, discusses
and chooses between variants of every game string; the accepted state is
exported to the game's git, and the l10n bots write here instead of committing
directly.

- Every string is a unit (key x locale); a proposal is an immutable variant;
  corrections are new variants with a parent - nothing is ever overwritten
  or deleted.
- English takes suggestions only; every other language takes wiki-style edits
  (vetted identities) and suggestions. Everyone votes; acceptance rules and
  karma are documented in the design.
- Validation runs on every submission: the same checks the repo tools enforce
  (slot templates, positional printf, plural categories, stored forms, script
  test, character budget in the game font). A refused proposal stores nothing.
- Agents: read /llms.txt and /AGENTS.md; the same answers as JSON via
  ?format=json; POST /mcp is the MCP door (JSON-RPC).

Identity is self-declared (meritocracy, no external sign-in yet): propose and
vote freely, edits from the first review on. Karma is earned by
accepted work and lost only for vandalism or incompetency."""


def page_about(store, params):
    paras, bullets = [], []
    for ln in ABOUT_TEXT.split("\n\n"):
        pre, cur = [], None
        for line in ln.split("\n"):
            if line.startswith("- "):
                if cur is not None:
                    bullets.append(cur)
                cur = line[2:].strip()
            elif cur is not None:
                cur += " " + line.strip()
            else:
                pre.append(line.strip())
        if cur is not None:
            bullets.append(cur)
        if pre:
            paras.append(" ".join(p for p in pre if p))
    html_out = "".join(f"<p>{esc(p)}</p>" for p in paras)
    if bullets:
        html_out += "<ul>" + "".join(f"<li>{esc(b)}</li>" for b in bullets) + "</ul>"
    html_out = html_out.replace("(https://github.com/NYRDS/remixed-dungeon)",
                                '(<a href="https://github.com/NYRDS/remixed-dungeon" '
                                'target=_blank rel=noopener>the game</a>)')
    html_out = ('<p>New here? Read the <a href=/help>guide</a> - what a family '
                'is, how a string reaches the game, what the width line '
                'means.</p>' + html_out)
    return page("About", html_out)


# ---------------------------------------------------------------- guide
# The plain-language guide for humans (bd opn7, Mike 2026-12-26): what a
# family is, how a string travels to the game, what the width line means.
# The terms follow docs/l10n-site-design.md; the examples link live units.

GUIDE_FAMILY_ORDER = ("plain", "template", "agreement_variant", "stored_form",
                      "plural_family", "gender_token", "legacy_array")

GUIDE_FAMILIES = {
    "plain": dict(
        title="Plain text",
        looks="Wnd_Button_Close, Rat_Info, WndJournal_Levels",
        what="An ordinary string: a button label, a window title, a line of text. "
             "What you write is what the player reads.",
        do="Translate it freely. Keep game markup as it is: <code>_underscores_</code> "
           "make italic text, <code>[color:text]</code> colors a word, <code>%</code> "
           "is a literal percent sign.",
        example=("Wnd_Button_Close", "ru")),
    "template": dict(
        title="Sentence with slots",
        looks="Char_Hit, Accuracy_Decreased",
        what="A sentence with numbered holes. <code>{0}</code> and <code>{1}</code> are "
             "filled in by the game: <code>{0} hit {1:obj}</code> becomes "
             "<i>you hit the rat</i>. A slot may carry a role after a colon "
             "(<code>{1:obj}</code> = the one being hit) or a counter "
             "(<code>{0:#Nlg_Points}</code> = a number with the right plural form).",
        do="Translate the sentence and move the slots wherever your grammar needs "
           "them, but keep every slot with its own number and role. Never add a slot, "
           "drop one, or rewrite the part after the colon - the game fills it with "
           "a grammatical form, not with your words. The <b>check</b> shows sample "
           "sentences with the slots filled in.",
        example=("Char_Hit", "ru")),
    "agreement_variant": dict(
        title="Agreement variant (verb forms)",
        looks="Char_Hit_m, Char_Hit_f, Char_Hit_p2",
        what="A second version of a sentence for a different subject. In Russian the "
             "hero <i>hit</i> (masculine) or <i>hit</i> (feminine) differently, so "
             "<code>Char_Hit_m</code> and <code>Char_Hit_f</code> exist next to "
             "<code>Char_Hit</code>. Endings: <code>_m</code> masculine, <code>_f</code> "
             "feminine, <code>_n</code> neuter, <code>_pl</code> plural, "
             "<code>_p2</code> when the hero is addressed as <i>you</i>.",
        do="Write the sentence so that it agrees with that subject - a real change, "
           "not a copy of the base sentence. Only languages whose grammar marks the "
           "difference have these; elsewhere the unit says <b>covered by the base</b> "
           "and there is nothing to do.",
        example=("Char_Hit_m", "ru")),
    "stored_form": dict(
        title="Stored form (a name in a grammatical case)",
        looks="Rat_Name_Objective, Skeleton_Name_Objective",
        what="One grammatical form of a creature's name: <code>Rat_Name</code> is "
             "<i>rat</i>, <code>Rat_Name_Objective</code> is the form used when "
             "something is done to the rat - <i>hit the rat</i>. The game picks "
             "the form a sentence needs, so <code>{0} hit {1:obj}</code> comes "
             "out right in every language.",
        do="Start from the name <b>in your language</b>, not from the English "
           "word: in Russian <i>крыса</i> becomes <i>крысу</i> in this case. The "
           "page shows the name, its gender and what the case means. A "
           "language that does not change the name in a role has no such "
           "unit at all - the site offers the form only where the language "
           "really stores one. This is work for a native speaker.",
        example=("Rat_Name_Objective", "ru")),
    "plural_family": dict(
        title="Plural family (generated)",
        looks="Nlg_Points_one, Nlg_Points_other (Russian adds _few and _many)",
        what="The plural forms of a counted word, one key per plural category of the "
             "language (English has <i>one</i> and <i>other</i>, Russian has four). "
             "They are produced by a tool from the main sentence and are shown here "
             "so that the picture is complete.",
        do="Nothing here - they are generated. If a plural form is wrong, fix the "
           "counted word in the sentence it comes from; the generator rebuilds the "
           "family.",
        example=("Nlg_Points_one", "ru")),
    "gender_token": dict(
        title="Gender token (never shown)",
        looks="Rat_Gender, Albino_Gender",
        what="One English word - <code>masculine</code>, <code>feminine</code> or "
             "<code>neuter</code> - that tells the grammar engine how to decline this "
             "creature's name. The player never sees it. Every language has its own "
             "token - the gender of the name <i>in that language</i>: it is stored in "
             "the name's forms and the verbs around the name follow the local gender. Only "
             "the languages whose grammar reads a gender carry tokens at all "
             "(Russian, Ukrainian, Polish, Arabic, Hebrew, French, Italian, "
             "Spanish, Portuguese, German, Dutch) - English has none.",
        do="Check it against the name <b>in your language</b>. A tool seeds the "
           "token from a dictionary in Russian, Ukrainian, Polish and from the "
           "article table in the article languages; in Arabic, Hebrew and "
           "Dutch it is set by hand. Pick the "
           "right token on the unit page - the stored forms of the name are "
           "re-inflected when it changes. Never shown, no width limit.",
        example=("Rat_Gender", "ru")),
    "legacy_array": dict(
        title="Legacy array (generated)",
        looks="BlackCat_Phrases_0, BardSong_1",
        what="Old-style numbered strings: a set of variants the game picks from by "
             "number. They exist for the default English strings and for older mods, "
             "which call them by name.",
        do="Nothing here in the other languages - modern languages use agreement "
           "variants for gender and plain keys for everything else.",
        example=("BlackCat_Phrases_0", "ru")),
}

GUIDE_SECTIONS = [
    ("start", "What this site is", [
        "<p>Every sentence you see in <a href=\"https://github.com/NYRDS/remixed-dungeon\">Remixed Dungeon</a> "
        "- a button label, a monster's description, a line in the log - is a <b>string</b>. "
        "This site holds {key_count} keys across {locale_count} locales. This is where "
        "those strings are translated: people and translation bots propose texts, discuss "
        "them, vote, and the accepted text is what the next version of the game ships.</p>",
        "<p>You do not need an account to read everything. To propose a translation you "
        "claim a name on the <a href=/identity>identity</a> page - no sign-in, no e-mail.</p>"]),
    ("flow", "How a string gets translated", [
        "<ol>",
        "<li><b>Take work.</b> Open your language on the <a href=/>front page</a> and pick a "
        "queue - <b>missing</b> (not translated yet), <b>stale</b> (the English text changed "
        "since the translation was made), <b>contested</b> (people disagree), or "
        "<b>over budget</b> (a translation is too long for its button or title).</li>",
        "<li><b>Read the unit.</b> A <b>unit</b> is one string in one language. Its page shows "
        "the English source, the current translation, other languages you choose as a "
        "<b>reference</b>, where the game uses the string, and every earlier version.</li>",
        "<li><b>Write and check.</b> Type your text, press <b>check</b>. The site runs the "
        "same checks the game's own tools run - slots kept, no wrong-language text, fits the "
        "space - and shows the result with sample sentences.</li>",
        "<li><b>Submit.</b> When the check passes, a <b>Submit</b> button appears. Your text "
        "is stored as a <b>variant</b>: a new version next to the old ones. Nothing is ever "
        "overwritten or lost.</li>",
        "<li><b>It becomes the accepted text.</b> A newcomer's proposal waits in the "
        "moderation queue until a maintainer looks at it. An established member's edit is "
        "accepted at once. A suggestion anyone made is accepted when it wins a vote.</li>",
        "<li><b>It ships.</b> Periodically the accepted texts of every language are written "
        "into the game's source as one commit per language.</li>",
        "</ol>"]),
    ("words", "Words you will meet", [
        "<dl class=terms>",
        "<dt>string, key</dt><dd>The name of a string in the game's files, e.g. "
        "<code>Wnd_Button_Close</code>. Keys are English and never change; what changes is "
        "the text behind them.</dd>",
        "<dt>unit</dt><dd>One key in one language: <code>Wnd_Button_Close</code> in Russian "
        "is a unit. The site has one unit per key and language - {unit_count} in all.</dd>",
        "<dt>source</dt><dd>The English text. It is the starting point for every translation, "
        "and English itself only takes suggestions, which a maintainer accepts.</dd>",
        "<dt>reference</dt><dd>Any other language you like to work from - Russian, Ukrainian, "
        "German... - shown next to the English on the unit page. Choose it in the "
        "<code>ref</code> field of the address or the <b>from</b> field of the form.</dd>",
        "<dt>variant</dt><dd>One proposed text of a unit, with its author, date and check "
        "result. A unit keeps all its variants; one of them is <b>accepted</b>.</dd>",
        "<dt>identity</dt><dd>Your name on the site and the secret token that goes with it. "
        "Keep the token: it is your signature.</dd>",
        "<dt>maintainer</dt><dd>The people who run the site. They review newcomers, accept "
        "or reject proposals with a reason, and fix limits that are set wrong.</dd>",
        "<dt>karma</dt><dd>Points earned when your text is accepted (1 to 3 depending on how "
        "hard the string was). Lost only when a maintainer marks a text as vandalism or "
        "clearly wrong. A proposal that is simply not chosen costs nothing.</dd>",
        "<dt>standing</dt><dd>How far your account has got: <b>pending</b> (new - proposals "
        "wait for review, votes count), <b>vetted</b> (edits apply at "
        "once, votes count), <b>flagged</b> (proposals stay in the queue). You become vetted "
        "at your first review.</dd>",
        "</dl>"]),
    ("families", "What is a family?",
        ["<p>A <b>family</b> is the <i>kind</i> of string - what part it plays in the game. "
         "Most strings are plain text, but the game also builds sentences on the fly, and "
         "for that it needs pieces that are not texts in the usual sense: slots, verb forms "
         "for different subjects, a name in a grammatical case, a plural form, a gender "
         "marker. Each kind has its own rules, so the site checks and guides each one "
         "differently.</p>",
         "<p>The family is written on every unit page as a small label next to the key, and "
         "the <b>missing by family</b> table on your language's page says how much work of "
         "each kind is left. If a string puzzles you, look at its family first.</p>"]),
    ("states", "The state of a unit", [
        "<dl class=terms>",
        "<dt>missing</dt><dd>No translation yet - this is the main work queue.</dd>",
        "<dt>accepted</dt><dd>The text the game ships.</dd>",
        "<dt>stale</dt><dd>The English source changed after the translation was accepted. "
        "The old text still ships; check whether it needs an update.</dd>",
        "<dt>contested</dt><dd>Someone downvoted the accepted text. The unit page shows the "
        "accepted text and the leading alternative side by side until the vote settles.</dd>",
        "<dt>covered</dt><dd>Nothing to translate here: the base sentence already covers this "
        "unit in your language. Not counted as work.</dd>",
        "<dt>generated</dt><dd>Made by a tool, never typed by hand - plural families, "
        "legacy arrays. Gender tokens are seeded by a tool too, but a translator may "
        "override one on its page.</dd>",
        "<dt>blocked by source</dt><dd>The English text is empty or missing, so the unit "
        "waits until the source exists. It stays out of every queue.</dd>",
        "</dl>",
        "<p>A <b>variant</b> has its own state: <b>proposed</b> (waiting), <b>accepted</b>, "
        "or <b>withdrawn</b> (taken back by its author, kept in the history).</p>"]),
    ("width", "The width line: width 84.2px / limit 110px",
        ["<p>The game draws text with a small bitmap font inside controls of a fixed size. "
         "A label that is too long is <i>cut off</i>; the site therefore measures every "
         "text in that font and compares it with the space the string has to fit in. The "
         "unit page shows the measurement of the accepted text and of each variant as a "
         "small bar.</p>",
         "<dl class=terms>",
         "<dt>the number of pixels</dt><dd>How wide the text is when drawn, at the game's "
         "base font size. It depends on the language: the same sentence is wider in German "
         "than in English, and Chinese glyphs are twice as wide as Latin letters.</dd>",
         "<dt>the limit</dt><dd>The space available. Where it comes from is written in "
         "brackets after it:</dd>",
         "<dt>measured</dt><dd>The game itself reported how much room this exact string's "
         "control gives it. The most reliable kind. When the control wraps text onto a new "
         "line, the limit is a line count instead: your text may use as many lines as the "
         "English one.</dd>",
         "<dt>declared</dt><dd>A maintainer set it by hand, usually after a wrong automatic "
         "guess was reported.</dd>",
         "<dt>derived</dt><dd><b>A guess from the key's name</b>: a key ending in "
         "<code>_Title</code> is taken for a window title (150 px), <code>Wnd_Button_*</code> "
         "for a button (110 px), <code>_Desc</code> or <code>_Info</code> for a description "
         "that may wrap (no fixed limit, at most 1.6 times the English width), anything else "
         "for a short label (130 px). The guess is wrong now and then - a sentence like "
         "<code>Char_Hit</code> is not a label. If the English source itself is over the "
         "limit, that is a sign the limit is wrong: your text is then accepted with a "
         "warning, and a maintainer fixes the limit rather than you shortening the text.</dd>",
         "<dt>no budget</dt><dd>Keys the game never shows - gender tokens - have no width "
          "limit at all. A free-flowing description has no fixed limit either, only the "
          "1.6-times rule. Multiline text (with line breaks) is <b>not limited</b>: the "
          "game wraps it. Real line breaks are accepted: the site stores them as Android "
          "\\n escapes and displays them as line breaks.</dd>",
         "</dl>",
         "<p>What happens when a text is over the limit: every over-budget text is "
         "<b>accepted with a warning</b> - it is never refused for its width. On a button, "
         "tab, title or label the game would cut it off, so a maintainer reviews the "
         "warning; on a description or a log line the game wraps it. The <b>over budget</b> "
         "queue lists accepted translations that are too long.</p>"]),
    ("votes", "Votes, edits and suggestions", [
        "<ul>",
        "<li>Everyone may <b>propose</b>. A proposal by a new (<b>pending</b>) account waits "
        "for review; by a <b>vetted</b> account it is accepted at once as an edit, unless "
        "the check reported a warning - then it waits like the others.</li>",
        "<li>Anyone may <b>vote</b> on a variant with the +1 / -1 buttons next to it. Every "
        "vote counts, whatever the account's standing.</li>",
        "<li>A variant with <b>+2 from two different people</b> (at least one of them a "
        "vetted identity) and no downvote in the last 48 hours becomes the accepted "
        "text.</li>",
        "<li>A <b>downvote on the accepted text</b> marks the unit contested: people see the "
        "arguments and the alternatives. If no alternative wins within 7 days, the unit "
        "returns to accepted, and the dispute stays in the history.</li>",
        "<li>You may <b>withdraw</b> your own proposal at any time.</li>",
        "<li>English is special: everyone, maintainers included through the site, only "
        "<b>suggests</b>; a maintainer accepts. English is the source every other language "
        "translates from, so it changes carefully.</li>",
        "</ul>"]),
    ("tips", "Short checklist before you submit", [
        "<ul>",
        "<li>Keep every <code>{0}</code>, <code>{1}</code> slot with its own number; keep "
        "what follows the colon unchanged.</li>",
        "<li>Keep markup: <code>_italic_</code>, <code>[color:text]</code>, a double "
        "<code>%</code> for a percent sign.</li>",
        "<li>Use the <b>reference</b> column and the <b>usage</b> list: the same word should "
        "mean the same thing everywhere. The <a href=/glossary>glossary</a> collects the "
        "terms that are decided.</li>",
        "<li>Line breaks are allowed: write a real line break and the site stores it as an "
        "Android \\n escape and shows it as a new line (multiline text, not one-line labels).</li>",
        "<li>Write Chinese in the variant of your locale: Simplified for zh-rCN, "
        "Traditional for zh-rTW. The check names characters of the other variant "
        "with their correct spelling.</li>",
        "<li>Press <b>check</b> and read the sample sentences under your text - they show "
        "the sentence as the player will see it, with real names and numbers.</li>",
        "<li>Leave a note when your choice needs an explanation, and discuss on the unit "
        "page rather than over-voting.</li>",
        "<li>Grammar forms (agreement variants, stored forms) are for native speakers. If "
        "you are not sure, skip them - someone else will do them.</li>",
        "</ul>",
        "<p>Translation bots and other programs use the same site through an API; their "
        "instructions are in <a href=/llms.txt>llms.txt</a> and <a href=/AGENTS.md>AGENTS.md</a>.</p>"]),
]


def family_card(fam):
    f = GUIDE_FAMILIES[fam]
    key, lang = f["example"]
    return f"""<div class=card id=family-{fam}>
<h3>{f['title']} <span class=badge>{fam}</span></h3>
<p class=rt>looks like <code>{f['looks']}</code></p>
<p>{f['what']}</p>
<p><b>What you do:</b> {f['do']}</p>
<p class=rt><a href=/unit?key={key}&lang={lang}>Open the example {key}</a></p>
</div>"""


def page_help(store, params):
    """GET /help - the guide for humans (bd opn7). Plain language, the
    families with live examples, what the width line means; the anchor of a
    section is its id, so a unit page can link to its own family."""
    fams = set(r["family"] for r in store.q("SELECT DISTINCT family FROM keys"))
    nk = store.q1("SELECT COUNT(*) AS n FROM keys")["n"]
    nl = store.q1("SELECT COUNT(*) AS n FROM locales")["n"]
    try:
        units = store.q1("SELECT COUNT(*) AS n FROM units")["n"]
    except Exception:
        units = nk * max(nl, 1)
    counts = {"{key_count}": f"{nk:,}", "{locale_count}": f"{nl:,}",
              "{unit_count}": f"{units:,}"}
    toc = "".join(f'<li><a href=#{i}>{esc(t)}</a></li>' for i, t, _ in GUIDE_SECTIONS)
    out = [f"<p class=\"dim help-toc\">On this page: <a href=#words>words</a>, "
           f"<a href=#families>what is a family</a>, "
           f"<a href=#states>unit states</a>, "
           f"<a href=#width>the width line</a>, "
           f"<a href=#votes>votes</a>, <a href=#tips>checklist</a> - "
           f"or read it from the top.</p>"]
    for sid, title, paras in GUIDE_SECTIONS:
        section = "".join(paras)
        for key_, val_ in counts.items():
            section = section.replace(key_, val_)
        out.append(f'<h2 id={sid}>{esc(title)}</h2>' + section)
        if sid == "families":
            out.append('<div class=cards>')
            for fam in GUIDE_FAMILY_ORDER:
                if fam in fams:
                    out.append(family_card(fam))
            out.append("</div>")
    return page("Guide", "".join(out), subtitle="how this site works, in plain words")


def page_api_docs(store, params):
    return page("API", """<pre>GET /api/work?lang=ru&status=missing[&ref=de&family=plain&surface=button&limit=50]
GET /api/unit?key=Char_Hit&lang=de[&ref=ru]
GET /api/propose?key=..&lang=..&text=..[&parent&note&ref_lang&mode&kind&request_id][&dry_run=1]
GET /api/vote?key=..&lang=..&variant=..&dir=up|down&request_id
GET /api/comment?key=..&lang=..&text=..&request_id
GET /api/history?key=..&lang=..
GET /api/render?key=..&lang=..[&variant&text]
GET /api/terminology?lang=de
GET /api/export?lang=de&format=android-xml|json|jsonl   (jsonl = desktop strings_XX.json)
GET /api/activity?since=<id>
GET /api/stats
GET /api/tm?q=..[&lang=..&limit=..&fuzzy=1]
GET /api/suggest?key=..&lang=..
GET /api/identity?name=<name>            (claim - shows the token once)</pre>
<p>All endpoints answer html (pages) or <code>?format=json</code>. Writes
carry <code>request_id</code> for idempotent retries and the identity token.
See <a href=/AGENTS.md>/AGENTS.md</a> for the full contract.</p>""")


# ---------------------------------------------------------------- docs
LLMS_TXT = """# Remixed Dungeon l10n collaboration site

The source of truth for the game's translated strings
(RemixedDungeon/src/main/res/values-*/strings_all.xml, one directory per locale).
Propose, compare, vote; the accepted state is exported to the game repo.

## The model

- Unit = (key, locale). EN revisions come from git (Source rows). Unit
  states: missing, proposed, accepted, stale, contested, generated, absent,
  **covered** - an agreement variant the locale's grammar cannot carry: the
  base sentence covers it, it is not work, and a proposal equal to the base
  stores as a covered variant (never accepted by votes, never exported).
- A proposal is an immutable **variant**; corrections are new variants with
  a `parent` (an existing variant of the same unit - anything else is
  `400 unknown_parent`); nothing is ever edited. A pending proposal can be
  withdrawn by its author: GET /api/withdraw?key=&lang=&variant=. A comment
  can be tombstoned by its author or a maintainer: GET
  /api/comment_delete?id=&request_id= (the row stays, the text is gone).
- English takes **suggestions only** (a maintainer accepts). Every other
  language takes wiki-style **edits** (a vetted identity's clean edit is
  accepted on save) and **suggestions** (accepted by vote or adopted).
- Real line breaks are accepted in values: the site normalizes them on submit
  to Android \\n escapes and displays them as line breaks (multiline text, not
  one-line labels). Never paste literal carriage returns.
- Votes: one per identity per variant, changeable. A challenger replaces the
  accepted text at score >= +2 from two distinct identities (at least one
  vetted) with no downvote
  in 48h; a downvote makes the unit `contested`; a dispute older than 7 days
  closes back to `accepted`.
- Karma: accepted work earns (+1 plain, +2 printf/template, +3 stored form or
  agreement variant, +1 EN suggestion, +1 to upvoters of a winner); lost only
  for maintainer-marked vandalism (-10) or incompetency (-gain). A rejected
  suggestion costs nothing.
- Standing: `pending` identities propose and vote freely (proposals go to
  the moderation queue) and become `vetted` at their first review; `flagged`
  waits.
  Claim: GET /api/identity?name=<name> - the token is shown once.

## Agent loop (the 10-minute version)

1. GET /api/work?lang=<your locale>&status=missing&limit=50 (the reference
   defaults to the closest related language; add `ref=ru` for the pivot
   "present in Russian, missing here"; `close_languages`/`close_refs`
   suggest related references). Each unit carries
   `pending`: how many proposals already wait for it - do not duplicate that
   work (or filter with `pending=1` to review what waits).
2. GET /api/unit?key=<key>&lang=<locale> - source text, reference language,
   usage sites (`kind: "derived"` is the explicit fallback for a gender token
   or stored form; a stored form inherits its base `<Kind>_Name` call sites
   with `via_key`), the game context of the key's shape, rendered samples,
   budget, existing variants.
3. GET /api/propose?key=..&lang=..&text=..&dry_run=1 - the validation report
   without storing. A dry run is free (it does not consume the propose
   budget and does NOT consume the request_id - reuse the same id for the
   real submit). Iterate until clean, then propose without dry_run. A
   retried request returns the original answer with `replay:true`. A dry
   run whose text is already stored carries `duplicate_of` (and the
   existing author/status): a submit would return that variant, not add one.
4. Never re-propose an existing variant text: propose a new variant with
   `parent` or vote on the existing one instead.
5. GET /api/activity?since=<last id> - what changed since your last run
   (proposal events included - new pending work is visible there).

Every read endpoint answers `?format=json` (also `Accept: application/json`) -
including the HTML pages (/work, /unit, /keys, /lang/<x>, /activity, /review,
/leaderboard, /glossary, /identity, /search, /help) and the errors.
/help is the plain-language guide for humans (what the key families are, unit
states, votes, what the width budget means); ?format=json returns its
sections. Writes are GETs
with `request_id` (a retry returns the original answer and does not spend the
rate limit). POST /mcp is a real MCP endpoint (Streamable HTTP, stateless;
protocol versions 2025-06-18 / 2025-03-26 / 2024-11-05 negotiated;
initialize, ping, tools/list, tools/call; the bare method names still work
as an alias; notifications answer 202; GET /mcp is 405). ChatGPT/Claude web
custom connectors can use https://l10n.nyrds.net/mcp: reading needs no
authentication; writes take an identity token from /api/identity (or the
identity tool) in arguments.token or Authorization: Bearer <token>. Setup
details: /mcp-doc.
Generated families (plural families, legacy arrays) are
read-only (`family=generated` on /api/keys selects them together with the
gender tokens). Gender tokens (`<Kind>_Gender`) are never shown by the game,
so they carry no width budget (surface "token", budget.limit null, origin
"not_rendered"); their value is one of feminine/masculine/neuter - the gender
of <Kind>_Name in that locale, seeded from a dictionary and proposable like
any string (an override; the ru/uk/pl stored forms of the name are
re-inflected at export). Stored forms and agreement variants go through the guided
mode (`mode=stored_form|agreement`). Agreement variants exist only where the
locale's grammar marks the shape (_m/_f/_n in ru/uk/pl, _f in ar/he, _p2 in
the person-conjugating languages) - the rest are covered.

## More endpoints

- GET /api/keys?q=&lang=&family=&surface=&layout=&source=&limit=&offset= -
  the whole key inventory, paginated and searchable: every key (work,
  accepted, generated, read-only) with family, evidence-based surface,
  layout (clip/wrap/scroll/auto_size/none), surface_source (declared,
  control_metrics, usage, heuristic, family), surface_confidence, the
  classification evidence, the game context of its shape and, with lang=,
  that locale's unit status. family= a family name or `generated`
  (= plural_family + gender_token + legacy_array); budget_limit is null for
  keys without a fixed limit and for never-rendered keys.
- GET /api/search?q=<text>&lang=<locale> - FTS over keys, EN text, the
  locale text AND pending proposals (rows carry status/author).
- GET /api/tm?q=&[lang&limit&fuzzy=1] - translation-memory search over
  accepted texts and API proposals in both the locale text and the English
  source; fuzzy=1 tolerates one-character typos per word.
- GET /api/suggest?key=&lang= - grounded translation-memory hints for one
  unit: sibling-locale references (close languages first, then ru and en;
  `close_languages` / `close_references` name the related ones), same-source
  keys, pending proposals and glossary matches; an unknown key returns 404
  no_key.
- GET /api/leaderboard - identities by karma. GET /api/identity_view - who
  am I + recent identities. GET /api/my[&since=<event id>] - my work: every
  variant I proposed with its fate (waiting / accepted / rejected + reason /
  withdrawn / covered / contested) and the events addressed to me since the
  cursor; the page is /my.
- GET /api/review (maintainer) - identities to review + pending proposals;
  GET /api/moderate?action=accept|reject|... (maintainer) - act on them.
- GET /api/budget?key=...&surface=&limit=&hard= (maintainer) - a per-key
  surface/budget override.
- GET /api/glossary?term=&lang=&definition= (maintainer) - fill the glossary;
  GET /api/terminology?lang= reads it.
- GET /api/export_state (maintainer) - the accepted state for the exporter.
- GET /api/export?lang=<code>&format=android-xml|json|jsonl (anyone) - the
  accepted strings of one locale; `jsonl` is the desktop game's
  strings_<lang>.json format (put it into l10ns/ and select the language).
- GET /api/shots_sync (maintainer) - the screenshot index of one
  language+orientation; the pictures are files under shots/.
- GET /api/lang_requests, /api/lang_request (code, name?, note?; identity),
  /api/lang_request_vote (code; identity, toggling), /api/lang_request_status
  (maintainer) - ask for a language the game does not ship, vote for it.
- GET /api/usage_sync (maintainer) - replace the call-site index (a
  build_db.py --usage-only payload); source links and the usage list follow it.
- /api/work responses carry `total` and `has_more`; `limit` caps at 200
  per page (paginate with `offset`).
- A no-op proposal (identical to the accepted text) is refused on a real
  submit and carries a warning at dry_run - submit only real changes.
- A text carrying an HTML-like tag (`<b>...</b>`) stores with a `markup`
  warning: the game renders no html, the tag prints as plain characters.
- Rate limits are per identity per hour (propose 30 real submits, vote 120,
  comment 30; dry runs have their own generous window). A 429 carries a
  `Retry-After` header and `retry_after`/`limit`/`remaining` fields; propose
  answers carry `rate.remaining`.
"""

AGENTS_MD = """# l10n.nyrds.net - agent instructions

You are working on the translations of Remixed Dungeon. This site is the
source of truth; do not commit string changes to the game repo directly.

## Rules

1. Write through the API with your identity token; carry `request_id` on
   every write. A dry_run=1 call does not consume the request_id - reuse the
   same id for the real submit; a retried request answers with `replay:true`.
2. `dry_run=1` first: submit only what passes clean. `error` findings mean
   the variant is refused; `warning` findings store but block acceptance
   (a maintainer override is needed) - fix them when possible. Dry runs are
   free (they do not spend the propose budget).
3. One accepted variant per unit. To change it: propose a challenger variant
   (with `parent` set to the variant it improves on) and/or vote. Withdraw
   your own pending proposal with GET /api/withdraw?key=&lang=&variant=.
   `parent` must be an existing variant of the same unit (else 400
   unknown_parent). GET /api/my shows what happened to your proposals.
4. Do not translate generated keys (plural families `Nlg_*_*`, legacy arrays
   `*_0/_1/_2`) - the API refuses them. A gender token `*_Gender` is the
   exception: it is the gender of `<Kind>_Name` in that locale (one of
   feminine/masculine/neuter), seeded from a dictionary - propose a different
   one only when the name's gender in your language really differs. A language
   whose grammar does not read gender (English included) carries no tokens.
5. Stored forms (`*_Name_<Role>`) and agreement variants (`*_p2/_m/_f/_n`)
   need `mode=stored_form` / `mode=agreement`; read the guided context on the
   unit page first. A stored form equal to the nominative is refused, and a
   role the language does not store distinctly is not exposed at all
   (`stored_form_not_carried`; today: `_Name_Objective` is work only in
   ru/uk/pl/tr/hu/ko/ar, everywhere else the units are `covered`).
   zh-rCN / zh-rTW: a
   value written in the other Chinese variant is refused (two or more
   other-variant characters) or warned (one, or a mixed text) - finding
   `zh_variant`. An
   agreement variant exists only where the locale's grammar marks the shape
   (_m/_f/_n in ru/uk/pl, _f in ar/he, _p2 in the person-conjugating
   languages); elsewhere the base covers the unit (status `covered`) and a
   proposal equal to the base stores as covered - no wording drift needed.
6. Keep the EN value authoritative for meaning; translate from any reference
   language you actually know (`ref_lang` records it), but check the EN text
   on the unit page before proposing.
7. Budget: the site reports the rendered width of your text against the
   surface limit; overflow is always a warning (never a refusal). A hard
   surface (button/tab/title/label) clips its text, so shorten the text when
   you can and let the maintainer review the warning.
8. Rate limits are per identity per hour (propose 30 real submits, vote 120,
   comment 30). Retries with the same request_id are free. A 429 carries a
   `Retry-After` header and `retry_after`/`limit`/`remaining` fields; propose
   answers carry `rate.remaining`. New pending work is visible in
   /api/activity (proposal events) and as the `pending` field in /api/work.
9. Line breaks: a value written with a real line break is accepted; the site
   stores it as an Android \\n escape and displays it as a line break. Do not
   join a multiline text onto one line to fit a budget.

## MCP / web chat connectors

POST https://l10n.nyrds.net/mcp is an MCP Streamable HTTP endpoint
(stateless; protocol versions 2025-06-18, 2025-03-26 and 2024-11-05;
JSON responses or SSE; GET/DELETE answer 405). ChatGPT and Claude web
custom connectors can add it as a remote MCP server: reading tools (work,
unit, suggest, tm, search, stats...) need no authentication; writes need an
identity token in arguments.token or Authorization: Bearer <token> (claim
one at /api/identity or the `identity` tool). The full setup is at /mcp-doc.

## Endpoints

/work /keys /unit /lang/<x> /activity /search (pages), /api/* (JSON; the
pages answer ?format=json too), POST /mcp (real MCP: initialize, tools/list,
tools/call - or the bare method names as an alias).
/api/keys is the whole key inventory (paginated, searchable by key, with the
game context of each key's shape) - the queues show only work, the keys
index shows everything.
Assist doors: GET /api/tm?q=&[lang&limit&fuzzy=1] searches accepted and
API-proposed target texts AND the English source (fuzzy=1 tolerates one
character per word); GET /api/suggest?key=&lang= returns sibling references,
same-source keys, pending proposals and glossary hints (404 no_key).
Maintainer doors: /api/review, /api/moderate, /api/glossary, /api/budget,
/api/usage_sync, /api/shots_sync, /api/export_state. The full loop is documented in /llms.txt.
"""

OPENAPI = {
    "openapi": "3.1.0",
    "info": {"title": "RPD l10n collaboration site", "version": VERSION,
             "description": "The source of truth for Remixed Dungeon game strings."},
    "servers": [{"url": "https://l10n.nyrds.net"}],
    "paths": {
        "/api/work": {"get": {"summary": "The work queue",
                              "parameters": [
                                  {"name": "lang", "in": "query", "required": True,
                                   "schema": {"type": "string"}},
                                  {"name": "status", "in": "query",
                                   "schema": {"type": "string",
                                              "enum": ["missing", "stale", "contested",
                                                       "accepted", "covered",
                                                       "over_budget"]}},
                                  {"name": "ref", "in": "query", "schema": {"type": "string"}},
                                  {"name": "family", "in": "query", "schema": {"type": "string"}},
                                  {"name": "pending", "in": "query",
                                   "schema": {"type": "string", "enum": ["1"]}},
                                  {"name": "limit", "in": "query", "schema": {"type": "integer"}}],
                              "responses": {"200": {"description": "units"}}}},
        "/help": {"get": {"summary": "The plain-language guide for humans: what the key families are, unit states, votes, the width budget",
                           "responses": {"200": {"description": "HTML guide; its sections as JSON with format=json"}}}},
        "/api/keys": {"get": {"summary": "The whole key inventory, paginated and searchable",
                              "parameters": [
                                  {"name": "q", "in": "query", "schema": {"type": "string"}},
                                  {"name": "lang", "in": "query", "schema": {"type": "string"}},
                                  {"name": "family", "in": "query",
                                   "description": "a family name, or generated = plural_family + gender_token + legacy_array",
                                   "schema": {"type": "string"}},
                                  {"name": "surface", "in": "query", "schema": {"type": "string"}},
                                  {"name": "status", "in": "query", "schema": {"type": "string"}},
                                  {"name": "limit", "in": "query", "schema": {"type": "integer"}},
                                  {"name": "offset", "in": "query", "schema": {"type": "integer"}}],
                              "responses": {"200": {"description": "keys"}}}},
        "/api/unit": {"get": {"summary": "One unit: source, variants, budget, usage",
                              "parameters": [
                                  {"name": "key", "in": "query", "required": True,
                                   "schema": {"type": "string"}},
                                  {"name": "lang", "in": "query", "required": True,
                                   "schema": {"type": "string"}}],
                              "responses": {"200": {"description": "unit"}}}},
        "/api/propose": {"get": {"summary": "Propose a variant (or dry_run the report)",
                                 "parameters": [
                                     {"name": "key", "in": "query", "required": True, "schema": {"type": "string"}},
                                     {"name": "lang", "in": "query", "required": True, "schema": {"type": "string"}},
                                     {"name": "text", "in": "query", "required": True, "schema": {"type": "string"}},
                                     {"name": "dry_run", "in": "query", "schema": {"type": "string", "enum": ["1"]}},
                                     {"name": "mode", "in": "query",
                                      "schema": {"type": "string", "enum": ["stored_form", "agreement"]}},
                                     {"name": "kind", "in": "query",
                                      "schema": {"type": "string", "enum": ["edit", "suggestion"]}},
                                     {"name": "parent", "in": "query", "schema": {"type": "string"}},
                                     {"name": "note", "in": "query", "schema": {"type": "string"}},
                                     {"name": "ref_lang", "in": "query", "schema": {"type": "string"}},
                                     {"name": "request_id", "in": "query", "schema": {"type": "string"}}],
                                 "responses": {"200": {"description": "report + stored flag"},
                                               "400": {"description": "refused or bad params"}}}},
        "/api/withdraw": {"get": {"summary": "Withdraw your own pending proposal",
                                  "parameters": [
                                      {"name": "key", "in": "query", "required": True, "schema": {"type": "string"}},
                                      {"name": "lang", "in": "query", "required": True, "schema": {"type": "string"}},
                                      {"name": "variant", "in": "query", "required": True, "schema": {"type": "string"}},
                                      {"name": "reason", "in": "query", "schema": {"type": "string"}},
                                      {"name": "request_id", "in": "query", "schema": {"type": "string"}}],
                                  "responses": {"200": {"description": "withdrawn"}}}},
        "/api/comment_delete": {"get": {"summary": "Tombstone a comment (its author or a maintainer)",
                                        "parameters": [
                                            {"name": "id", "in": "query", "required": True,
                                             "schema": {"type": "integer"}},
                                            {"name": "reason", "in": "query", "schema": {"type": "string"}},
                                            {"name": "request_id", "in": "query", "schema": {"type": "string"}}],
                                        "responses": {"200": {"description": "deleted"},
                                                      "403": {"description": "not the author"}}}},
        "/api/my": {"get": {"summary": "My work: my proposals with their fate + the events addressed to me",
                            "parameters": [{"name": "since", "in": "query",
                                            "schema": {"type": "integer"}}],
                            "responses": {"200": {"description": "identity, counts, proposals, events, since"},
                                          "401": {"description": "no identity"}}}},
        "/api/vote": {"get": {"summary": "Vote up/down on a variant",
                              "parameters": [
                                  {"name": "key", "in": "query", "required": True, "schema": {"type": "string"}},
                                  {"name": "lang", "in": "query", "required": True, "schema": {"type": "string"}},
                                  {"name": "variant", "in": "query", "required": True, "schema": {"type": "string"}},
                                  {"name": "dir", "in": "query", "required": True,
                                   "schema": {"type": "string", "enum": ["up", "down"]}}],
                              "responses": {"200": {"description": "vote recorded"}}}},
        "/api/render": {"get": {"summary": "Preview sentences of the accepted text and variants",
                                "parameters": [
                                    {"name": "key", "in": "query", "required": True, "schema": {"type": "string"}},
                                    {"name": "lang", "in": "query", "required": True, "schema": {"type": "string"}}],
                                "responses": {"200": {"description": "samples"}}}},
        "/api/stats": {"get": {"summary": "Per-locale progress", "responses": {"200": {"description": "stats"}}}},
        "/api/activity": {"get": {"summary": "What changed", "responses": {"200": {"description": "events"}}}},
        "/api/search": {"get": {"summary": "FTS over keys, EN text and locale text",
                                "parameters": [{"name": "q", "in": "query", "required": True,
                                                "schema": {"type": "string"}},
                                               {"name": "lang", "in": "query", "schema": {"type": "string"}}],
                                "responses": {"200": {"description": "results"}}}},
        "/api/tm": {"get": {"summary": "Translation-memory search over target text and English source",
                            "parameters": [{"name": "q", "in": "query", "required": True,
                                            "schema": {"type": "string"}},
                                           {"name": "lang", "in": "query", "schema": {"type": "string"}},
                                           {"name": "limit", "in": "query", "schema": {"type": "integer"}},
                                           {"name": "fuzzy", "in": "query",
                                            "schema": {"type": "string", "enum": ["1"]}}],
                            "responses": {"200": {"description": "matches"}}}},
        "/api/suggest": {"get": {"summary": "Grounded TM hints for one unit",
                                 "parameters": [{"name": "key", "in": "query", "required": True,
                                                 "schema": {"type": "string"}},
                                                {"name": "lang", "in": "query", "required": True,
                                                 "schema": {"type": "string"}}],
                                 "responses": {"200": {"description": "hints"},
                                               "404": {"description": "unknown key or locale"}}}},
        "/api/leaderboard": {"get": {"summary": "Identities by karma",
                                     "responses": {"200": {"description": "leaderboard"}}}},
        "/api/identity_view": {"get": {"summary": "Who am I + recent identities",
                                       "responses": {"200": {"description": "identity"}}}},
        "/api/review": {"get": {"summary": "Maintainer: review queue + pending proposals",
                                "responses": {"200": {"description": "queue"},
                                              "403": {"description": "maintainer only"}}}},
        "/api/moderate": {"get": {"summary": "Maintainer: accept/reject/vet/flag",
                                  "parameters": [{"name": "action", "in": "query", "required": True,
                                                  "schema": {"type": "string",
                                                             "enum": ["accept", "accept_override", "reject",
                                                                      "incompetent", "vandalism", "vet",
                                                                      "flag", "unflag"]}},
                                                 {"name": "variant", "in": "query", "schema": {"type": "string"}},
                                                 {"name": "identity", "in": "query", "schema": {"type": "string"}}],
                                  "responses": {"200": {"description": "moderated"}}}},
        "/api/glossary": {"get": {"summary": "Maintainer: set a glossary term",
                                  "parameters": [{"name": "term", "in": "query", "required": True,
                                                  "schema": {"type": "string"}},
                                                 {"name": "lang", "in": "query", "required": True,
                                                  "schema": {"type": "string"}},
                                                 {"name": "definition", "in": "query", "required": True,
                                                  "schema": {"type": "string"}}],
                                  "responses": {"200": {"description": "ok"}}}},
        "/api/budget": {"get": {"summary": "Maintainer: per-key surface/budget override",
                                "parameters": [{"name": "key", "in": "query", "required": True,
                                                "schema": {"type": "string"}},
                                               {"name": "surface", "in": "query", "schema": {"type": "string"}},
                                               {"name": "limit", "in": "query", "schema": {"type": "number"}}],
                                "responses": {"200": {"description": "budget set"}}}},
        "/api/export_state": {"get": {"summary": "Maintainer/exporter: accepted state",
                                      "responses": {"200": {"description": "export"}}}},
        "/api/history": {"get": {"summary": "Variants and events of one unit",
                                 "parameters": [{"name": "key", "in": "query", "required": True,
                                                 "schema": {"type": "string"}},
                                                {"name": "lang", "in": "query", "required": True,
                                                 "schema": {"type": "string"}}],
                                 "responses": {"200": {"description": "history"}}}},
        "/api/render": {"get": {"summary": "Preview sentences (see also /api/render twin)",
                                "parameters": [{"name": "key", "in": "query", "required": True,
                                                "schema": {"type": "string"}},
                                               {"name": "lang", "in": "query", "required": True,
                                                "schema": {"type": "string"}}],
                                "responses": {"200": {"description": "samples"}}}},
        "/api/comment": {"get": {"summary": "Post a comment on a unit",
                                 "parameters": [{"name": "key", "in": "query", "required": True,
                                                 "schema": {"type": "string"}},
                                                {"name": "lang", "in": "query", "required": True,
                                                 "schema": {"type": "string"}},
                                                {"name": "text", "in": "query", "required": True,
                                                 "schema": {"type": "string"}}],
                                 "responses": {"200": {"description": "commented"}}}},
        "/api/terminology": {"get": {"summary": "The glossary of a locale",
                                     "parameters": [{"name": "lang", "in": "query", "schema": {"type": "string"}}],
                                     "responses": {"200": {"description": "terms"}}}},
        "/api/export": {"get": {"summary": "Accepted state of one locale",
                                "parameters": [{"name": "lang", "in": "query", "required": True,
                                                "schema": {"type": "string"}},
                                               {"name": "format", "in": "query",
                                                "schema": {"type": "string", "enum": ["json", "jsonl", "android-xml"]}}],
                                "responses": {"200": {"description": "strings"}}}},
        "/api/identity": {"get": {"summary": "Claim an identity (token shown once)",
                                  "parameters": [{"name": "name", "in": "query", "required": True,
                                                  "schema": {"type": "string"}}],
                                  "responses": {"200": {"description": "token"}}}},
    },
}

AGENT_CARD = {
    "name": "rpd-l10n-site",
    "version": VERSION,
    "description": "Translation collaboration for Remixed Dungeon: propose "
                   "variants of game strings, compare rendered samples, vote; "
                   "accepted state exports to the game repo.",
    "provider": {"organization": "NYRDS", "url": "https://nyrds.net"},
    "urls": {"site": "https://l10n.nyrds.net/", "llms": "https://l10n.nyrds.net/llms.txt",
             "agents_md": "https://l10n.nyrds.net/AGENTS.md",
             "openapi": "https://l10n.nyrds.net/openapi.json",
             "mcp": "https://l10n.nyrds.net/mcp",
             "mcp_doc": "https://l10n.nyrds.net/mcp-doc"},
    "auth": {"kind": "self_declared_token",
             "claim": "GET /api/identity?name=<name>",
             "usage": "?token=... or Authorization: Bearer <token> or "
                      "X-L10n-Token header; reads need no token"},
    "capabilities": ["mcp_streamable_http", "work_queue", "propose_variants",
                     "dry_run_reports", "vote", "comment", "render_preview",
                     "terminology", "activity_feed"],
    "writes": "GET-with-request_id idempotent writes; POST only on /mcp",
}


# ---------------------------------------------------------------- glossary api
def do_terminology(store, params):
    lang = params.get("lang", "")
    if lang:
        rows = store.q("SELECT * FROM glossary WHERE lang=? OR lang='en' ORDER BY term", lang)
    else:
        rows = store.q("SELECT * FROM glossary ORDER BY term")
    return {"terms": [dict(r) for r in rows]}


def do_glossary_set(store, params, ident):
    if not is_maintainer(store, ident):
        raise ApiError(403, "not_maintainer", "glossary is maintainer-curated")
    term = params.get("term", "").strip()
    lang = params.get("lang", "").strip()
    definition = params.get("definition", "").strip()
    if not (term and lang and definition):
        raise ApiError(400, "missing_params", "term, lang, definition required")
    request_rate("review", ident, "")
    with store.write() as conn:
        conn.execute("INSERT OR REPLACE INTO glossary VALUES(?,?,?)",
                     (term, lang, definition))
    return {"glossary": term, "ok": True}


DESKTOP_LOCALE_CODES = {"pt-rBR": "pt_BR", "zh-rCN": "zh_CN",
                        "zh-rTW": "zh_TW"}


def desktop_locale_code(lang):
    """The locale code the desktop game uses in strings_<code>.json."""
    return DESKTOP_LOCALE_CODES.get(lang, lang)


def _desktop_unescape(s):
    """make_json.py's Android-escape -> JSON-escape bridge."""
    return (s.replace("\\\\", "\\").replace("\\\\", "\\")
            .replace("&gt;", ">").replace("&lt;", "<"))


def desktop_export_value(body):
    """One site string value as the desktop game's JSON string value."""
    s = _desktop_unescape(body or "")
    s = (s.replace(r"\'", "'").replace(r"\’", "’")
          .replace(r"\?", "?").replace(r"\ n", "\n")
          .replace(r"\%", "%").replace(r"\ ", " "))
    if s == '""':
        s = ""
    return s


def desktop_jsonl_line(key, value):
    return _desktop_unescape(json.dumps([key, value], ensure_ascii=False))


def do_export(store, params):
    """GET /api/export?lang=de&format=android-xml|json|jsonl - the accepted
    state of one locale (readable by anyone; the exporter is the writer).
    `jsonl` is the desktop game's strings_<lang>.json format (one
    ["key", "value"] JSON array per line)."""
    lang = params.get("lang", "")
    fmt = params.get("format", "json")
    if lang not in locale_list(store):
        raise ApiError(404, "no_locale", f"unknown locale {lang}")
    rows = store.q(
        "SELECT u.key, t.body FROM units u"
        " JOIN variants v2 ON v2.hash=u.accepted JOIN texts t ON t.hash=v2.text_hash"
        " WHERE u.lang=? AND u.accepted IS NOT NULL AND u.status!='absent'"
        " ORDER BY u.key", lang)
    if fmt in ("jsonl", "desktop", "desktop-json"):
        en_rows = store.q(
            "SELECT u.key, t.body FROM units u"
            " JOIN variants v2 ON v2.hash=u.accepted JOIN texts t ON t.hash=v2.text_hash"
            " WHERE u.lang='en' AND u.accepted IS NOT NULL AND u.status!='absent'"
            " ORDER BY u.key")
        en_map = {r["key"]: r["body"] for r in en_rows}
        raw = {r["key"]: (r["body"] or "") for r in rows}

        def resolve_alias(val, depth=0):
            if depth < 4 and val.startswith("@string/"):
                tgt = val[len("@string/"):]
                nxt = raw.get(tgt)
                if nxt is None:
                    nxt = en_map.get(tgt)
                if nxt is not None:
                    return resolve_alias(nxt, depth + 1)
            return val

        lines = [desktop_jsonl_line(
                    r["key"],
                    desktop_export_value(resolve_alias(r["body"] or "")))
                 for r in rows]
        return ("\n".join(lines) + ("\n" if lines else ""),
                "application/x-ndjson; charset=utf-8")
    if fmt == "android-xml":
        lines = ['<?xml version="1.0" encoding="utf-8"?>', "<resources>"]
        for r in rows:
            body_ = (r["body"] or "").replace("&", "&amp;").replace("<", "&lt;")
            lines.append(f'    <string name="{r["key"]}">{body_}</string>')
        lines.append("</resources>")
        return "\n".join(lines), "application/xml; charset=utf-8"
    return {"lang": lang, "strings": {r["key"]: r["body"] for r in rows}}, None


# ---------------------------------------------------------------- api unit
def do_unit_api(store, params):
    """GET /api/unit?key&lang[&ref] - source, accepted, variants, budget,
    usage, renders, comments, history."""
    key, lang = params.get("key", ""), params.get("lang", "")
    if not (key and lang):
        raise ApiError(400, "missing_params", "key and lang required")
    k = get_key_row(store, key)
    if k is None:
        raise ApiError(404, "no_key", f"unknown key {key}")
    if lang not in locale_list(store):
        raise ApiError(404, "no_locale", f"unknown locale {lang}")
    u = get_unit(store, key, lang)
    en_u = get_en_unit(store, key)
    ref_param = params.get("ref") or default_ref(store, lang, key) or "ru"
    wf = width_fn_for(store)
    en_text = unit_en_text(store, key)
    en_raw = en_text_raw(store, key)
    budget = checks.budget_for(key, en_text or "", budget_override(store, key))
    # the base/role of a family variant (bd njhw): the JSON unit exposes what
    # the HTML guided form shows - the base key, its resolved EN text and the
    # grammatical role this variant carries. A stored form's base is the
    # kind's <Kind>_Name (qa round 7: the JSON must surface the localized
    # nominative, the DB row alone says just the kind)
    base = k["base"]
    if k["family"] == "stored_form":
        m_ = nlg_keys.STORED_FORM.match(key)
        if m_:
            base = m_.group("kind") + "_Name"
    base_text = unit_en_text(store, base) if base else None
    base_text_lang = locale_text(store, lang, base) if base else None
    role = None
    if k["family"] == "agreement_variant":
        role = "_".join(nlg_keys.agreement_suffix(key))
    elif k["family"] == "stored_form":
        m_ = nlg_keys.STORED_FORM.match(key)
        role = m_.group("role") if m_ else None
    # whether this locale's grammar carries the variant shape at all
    # (bd walh.4: a covered unit is not work - the base serves)
    carried = (nlg_keys.applicable(lang, key)
               if k["family"] == "agreement_variant" else None)
    # an empty or removed EN source blocks the unit (bd bw0k): out of every
    # queue; a removed key keeps its last accepted variant but is 'absent'.
    # Agreement variants derive their source from the base English sentence.
    src_key = source_key_of(store, key)
    src_u = get_en_unit(store, src_key)
    source_explanation = None
    if k["family"] == "agreement_variant":
        blocked_by_source = agreement_source_blocked(store, key)
        source_explanation = agreement_source_note(store, lang, key)
    elif k["family"] == "stored_form":
        blocked_by_source = False
    else:
        blocked_by_source = bool(en_u and (en_u["accepted"] is None or
                                           en_u["status"] == "absent")) or \
            (en_text is not None and en_text.strip() == "")
    usage_src_rows, usage_inherited = usage_rows_for_unit(store, key, 50)
    usage = []
    for r in usage_src_rows:
        urow = dict(file=r["file"], line=r["line"], snippet=r["snippet"],
                    kind=r["kind"] or "java",
                    ctx=json.loads(r["ctx"]) if r["ctx"] else None,
                    url=(f"{SOURCE_REPO}/blob/{usage_commit(store)}/{r['file']}#L{r['line']}"
                         if usage_commit(store) else None))
        if usage_inherited:
            urow["via_key"] = usage_inherited
        usage.append(urow)
    fb = usage_fallback(store, key, lang)
    if fb:
        usage.append({
            "file": None, "line": None,
            "snippet": fb["explanation"],
            "kind": "derived",
            "ctx": fb,
            "url": f"/unit?key={quote(fb['name_key'])}&lang={quote(lang)}",
            "derived": True,
        })
    variants = []
    for v in variants_of(store, key, lang):
        variants.append({"hash": v["hash"], "text": v["body"], "author": v["author"],
                         "ts": v["ts"], "status": v["status"], "score": v["score"],
                         "parent": v["parent"], "ref_lang": v["ref_lang"],
                         "source": v["source"], "git_commit": v["git_commit"],
                         "report": json.loads(v["report"]) if v["report"] else None,
                         "render": render_preview(store, key, lang, v["body"])})
    shots = [dict(file=r["file"], lang=r["lang"], orient=r["orient"], wnd=r["wnd"],
                  w=r["w"], h=r["h"], rect=[r["kx"], r["ky"], r["kw"], r["kh"]],
                  overflow=r["overflow"], max_width=r["max_width"],
                  natural_width=r["natural_width"], lines=r["lines"],
                  scale=r["scale"])
             for r in store.q(
                 "SELECT s.file, s.lang, s.orient, s.wnd, s.w, s.h, s.overflow, "
                 "k.x AS kx, k.y AS ky, k.w AS kw, k.h AS kh,"
                 " k.max_width, k.natural_width, k.lines, k.scale"
                 " FROM shot_keys k "
                 "JOIN shots s ON s.id=k.shot_id "
                 "WHERE k.key=? AND s.lang IN (?, 'en') "
                 "ORDER BY (s.lang != ?), s.orient, s.id LIMIT 12", key, lang, lang)]
    comments = store.q("SELECT id, author, body, ts, deleted_ts, deleted_by FROM comments "
                       "WHERE key=? AND lang=? "
                       "ORDER BY id DESC LIMIT 50", key, lang)
    # a tombstoned comment keeps its place, not its text
    comments = [dict(c, body="[removed]") if c["deleted_ts"] is not None else dict(c)
                for c in comments]
    hist = do_history(store, {"key": key, "lang": lang})
    return {
        "key": key, "lang": lang,
        "family": k["family"], "notes": k["notes"],
        "surface": budget[0],
        "layout": k["layout"] if k["layout"] else "unknown",
        "surface_source": k["surface_source"] or "heuristic",
        "surface_confidence": k["surface_confidence"],
        "classification": (json.loads(k["classification"])
                           if k["classification"] else None),
        "budget": {"metric": "width_px", "limit": budget[1], "hard": budget[2],
                   "origin": budget[3],
                   "en_width": wf(en_text or "", "en"),
                   "accepted_width": wf(locale_text(store, lang, key) or "", lang),
                   # the game's own measurement of the accepted texts
                   # (text_metrics.py): unwrapped width at the title / regular
                   # size, lines inside a portrait / landscape std window
                   "measured": {l: dict(zip(
                       ("w_title", "w_regular", "l_title_p", "l_title_l", "l_reg_p", "l_reg_l"),
                       text_metrics.measured_string(store.conn(), l, key) or ()))
                       for l in ("en", lang)}},
        "base": base, "role": role,
        "base_text": base_text, "base_text_lang": base_text_lang,
        "carried": carried,
        "context": key_context(key, k["family"], budget[0]),
        "blocked_by_source": blocked_by_source,
        "usage_inherited_from": usage_inherited,
        "status": u["status"] if u else "missing",
        "stale_since": u["stale_since"] if u else None,
        "en": {"text": en_text, "raw": en_raw,
               "status": ((src_u["status"] if src_u else None)
                          if src_key != key else
                          (en_u["status"] if en_u else None)),
               "own_status": en_u["status"] if en_u else None,
               "source_key": src_key,
               "source_status": src_u["status"] if src_u else None,
               "derived": src_key != key,
               "explanation": source_explanation,
               "history": len(store.q("SELECT hash FROM variants WHERE key=? AND lang='en'", key))},
        "ref": {rl: {"text": locale_text(store, rl, key),
                     "status": (get_unit(store, key, rl) or {"status": "missing"})["status"]}
                for rl in ref_param.split(",") if rl in locale_list(store)},
        "close_languages": close_locales(store, lang),
        "close_refs": close_ref_rows(store, lang, key),
        "accepted": {"hash": u["accepted"], "text": locale_text(store, lang, key)} if u else None,
        "variants": variants,
        "usage": [dict(x) for x in usage],
        "shots": shots,
        "comments": [dict(x) for x in comments],
        "history": {"variants": len(hist["variants"]), "events": hist["events"][:20]},
    }


# ---------------------------------------------------------------- key context
# What the key's shape means in the game, for the translator (bd walh.9;
# ported from docs/TRANSLATION_TASK.md, "Common String Patterns" and
# "Common String ID Suffixes" - only patterns that actually occur).
KEY_SHAPE_CONTEXT = [
    (re.compile(r"^Nlg_[A-Za-z0-9]+_"),
     "a generated plural family member (Nlg_<Family>_<category>): the runtime "
     "picks the category by this locale's CLDR rules; never hand-translated"),
    (re.compile(r"_Gender$"),
     "the grammatical gender token of <Kind> (feminine/masculine/neuter): the "
     "gender of the name in this locale, it drives the name's declension and "
     "agreement; each language has its own - seeded from a dictionary, a "
     "translator may override it (text = one of the three tokens); only the "
     "languages whose grammar reads a gender carry it"),
    (re.compile(r"_Name_(Objective|Gen|Dat|Abl|Ins|Loc|Indef|Def|Plural|Pron|"
                r"Poss|Refl)$"),
     "a stored grammatical form of <Kind>_Name - the localized name inflected "
     "for the role the suffix names (Gen = 'of the ...', Objective = the "
     "direct object); the runtime uses it when a template addresses <Kind>"),
    (re.compile(r"_Name_[012]$"),
     "a legacy alternate-name array member of <Kind> (ships in English only)"),
    (re.compile(r"_Name$"),
     "the nominative name of an entity/item/window - what lists and target "
     "plates show; other keys inflect it"),
    (re.compile(r"_(Info|Info\d|Desc|Desc\d|About|Help|Description)$"),
     "a description paragraph on the item/mob/window info panel - "
     "free-flowing text, wraps"),
    (re.compile(r"_Title$|_title$"),
     "the title of a window or section - short, clipped when too long"),
    (re.compile(r"_(Txt|Text)$"), "free text shown inside a window or panel"),
    (re.compile(r"_(Msg|Message\d?)$"),
     "a message line (game log or dialog)"),
    (re.compile(r"_(Killed|Death)$"), "the line shown when the entity dies"),
    (re.compile(r"_LastHit$"), "the 'killed by' log line"),
    (re.compile(r"_(Yes|No|Ok|Cancel|Apply|Use|Select|Spare)$"),
     "a dialog button - short, clipped when too long"),
    (re.compile(r"_Prompt$"), "an input prompt"),
    (re.compile(r"_AC[A-Z]\w*$|_ACSpecial$"),
     "an entity's action button (the AC* actions of a mob) - short, clipped "
     "when too long"),
    (re.compile(r"_Quest_(End|Reminder)$"), "quest completion/reminder text"),
    (re.compile(r"_Taste$"), "the alchemy potion-taste line"),
    (re.compile(r"_Defense$"), "the defense line of an entity"),
    (re.compile(r"_(TileWater|TileGrass|TileHighGrass|TileDesc\w*)$"),
     "tile description text (what the hero sees examining a tile)"),
    (re.compile(r"_InvTitle$"), "an inventory title"),
    (re.compile(r"_LooksBetter$"), "the upgrade line when an item improves"),
]
KEY_PREFIX_CONTEXT = [
    (re.compile(r"^Wnd"), "window UI text (a Wnd* window class)"),
    (re.compile(r"^(Btn|Button)_"), "a button label - short, clipped when too long"),
    (re.compile(r"^AC_"), "an entity action button"),
    (re.compile(r"^TXT_"), "a static label"),
    (re.compile(r"^Scene_"), "a full-screen scene (title screen, endings)"),
    (re.compile(r"^(Log|M\.)"), "a game-log line"),
    (re.compile(r"^(Welcome|AboutScene)_"), "the welcome/about scene"),
]
NON_ENTITY_PREFIXES = {"Wnd", "Txt", "TXT", "Nlg", "Log", "Btn", "Button",
                       "M", "AC", "Scene", "Welcome", "AboutScene", "String",
                       "Arrays", "Ui", "UI", "Gdx"}


def key_context(key, family=None, surface=None):
    """The game meaning of the key's shape (bd walh.9): the matched
    prefix/suffix patterns, the entity kind when the key hangs off one, and
    a link to that kind's other keys."""
    summary = []
    for rx, meaning in KEY_SHAPE_CONTEXT:
        if rx.search(key) and meaning not in summary:
            summary.append(meaning)
    for rx, meaning in KEY_PREFIX_CONTEXT:
        if rx.match(key) and meaning not in summary:
            summary.append(meaning)
    ctx = {"summary": summary, "kind": None, "kind_link": None,
           "kind_hint": None}
    m = re.match(r"^([A-Z][A-Za-z0-9]{1,40})_", key)
    if m and m.group(1) not in NON_ENTITY_PREFIXES:
        kind = m.group(1)
        ctx["kind"] = kind
        ctx["kind_link"] = f"/keys?q={quote(kind + '_')}"
        ctx["kind_hint"] = (f"{kind} is a game entity/class - {kind}_Name is "
                            f"its nominative, {kind}_Gender its gender, "
                            f"{kind}_Info its description; see all its keys")
    if not summary and family:
        ctx["summary"] = [nlg_keys.FAMILY_HELP.get(family) or
                          f"a {family} key"]
    return ctx


# ---------------------------------------------------------------- router
def page_json(store, path, params, ident):
    """The JSON twin of the HTML pages (bd ggrp): the same data the /api/*
    door returns, so ?format=json or Accept: application/json answers JSON
    everywhere the contract promises it."""
    if path == "/":
        return do_stats(store, params)
    if path == "/work":
        return do_work(store, params)
    if path == "/keys":
        return do_keys(store, params)
    if path == "/unit":
        return do_unit_api(store, params)
    if path == "/activity":
        return do_activity(store, params)
    if path == "/glossary" or path == "/terminology":
        return do_terminology(store, params)
    if path == "/leaderboard":
        return do_leaderboard(store, params)
    if path == "/identity":
        return do_identity_view(store, params, ident)
    if path == "/my":
        if ident is None:
            raise ApiError(401, "no_identity", "/my needs a signed-in identity")
        return do_my(store, ident, params)
    if path == "/review":
        if not is_maintainer(store, ident):
            raise ApiError(403, "not_maintainer", "review is a maintainer view")
        return {"queue": review_queue(store, int(params.get("since", 0) or 0)),
                "pending": pending_proposals(store)}
    if path == "/search":
        return do_search(store, params)
    m = re.fullmatch(r"/lang/([a-zA-Z-]+)", path)
    if m:
        lang = m.group(1)
        if lang not in locale_list(store):
            raise ApiError(404, "no_locale", f"unknown locale {lang}")
        r = stats_for_locale(store, lang)
        recent = store.q("SELECT * FROM events WHERE lang=? ORDER BY id DESC LIMIT 15", lang)
        return {"locale": r, "recent_activity": [dict(e) for e in recent]}
    if path == "/about":
        return {"about": ABOUT_TEXT.strip()}
    if path == "/help":
        # the guide as data: section ids/titles + the text without markup
        return {"guide": [{"id": i, "title": esc(t), "html": "".join(p)}
                          for i, t, p in GUIDE_SECTIONS],
                "families": {f: {"title": GUIDE_FAMILIES[f]["title"],
                                 "looks_like": GUIDE_FAMILIES[f]["looks"],
                                 "example_key": GUIDE_FAMILIES[f]["example"][0]}
                             for f in GUIDE_FAMILY_ORDER}}
    if path == "/ledger":
        name = params.get("identity", "")
        if not name:
            raise ApiError(400, "missing_params", "identity required")
        rows = store.q("SELECT ts, delta, cause, variant, key, lang FROM karma_ledger "
                       "WHERE identity=? ORDER BY id DESC LIMIT 100", name)
        return {"identity": name, "standing": (store.q1(
                    "SELECT standing FROM identities WHERE name=?", name)
                or {"standing": "?"})["standing"],
                "karma": karma_of(store, name),
                "ledger": [dict(r) for r in rows]}
    raise ApiError(404, "no_page", f"no page at {path}")


def negotiate(params, handler):
    fmt = params.get("format", "")
    if fmt:
        return fmt
    accept = handler.headers.get("Accept", "") or ""
    if "application/json" in accept:
        return "json"
    if "text/xml" in accept or "application/xml" in accept:
        return "xml"
    if "text/plain" in accept and "html" not in accept:
        return "text"
    return "html"


def sitemap_xml(store):
    base = "https://l10n.nyrds.net"
    paths = ["/", "/keys", "/help", "/about", "/languages", "/glossary",
             "/leaderboard", "/activity"]
    try:
        paths += [f"/lang/{urllib.parse.quote(code)}"
                  for code in locale_list(store)]
    except Exception:
        pass
    urls = "".join(f"<url><loc>{html.escape(base + p)}</loc></url>"
                   for p in paths)
    return ('<?xml version="1.0" encoding="UTF-8"?>\n'
            '<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9">'
            + urls + "</urlset>\n")


def route(store, path, params, handler, ip):
    SESSION.path = path
    fmt = negotiate(params, handler)
    ident, ident_name = get_identity(store, params, handler.headers)
    SESSION.info = ((ident["name"], ident["standing"]) if ident else None)

    def j(obj, status=200):
        return status, "application/json; charset=utf-8", json.dumps(
            obj, ensure_ascii=False, indent=1)

    def h(text, status=200):
        return status, "text/html; charset=utf-8", text

    def t(text, status=200):
        return status, "text/plain; charset=utf-8", text

    if path in ("/favicon.svg", "/favicon.ico"):
        return (200, "image/svg+xml; charset=utf-8", FAVICON_SVG,
                {"Cache-Control": "public, max-age=604800"})
    if path == "/manifest.webmanifest":
        return (200, "application/manifest+json; charset=utf-8",
                json.dumps(MANIFEST_JSON, indent=1),
                {"Cache-Control": "public, max-age=604800"})
    if path == "/sitemap.xml":
        return (200, "application/xml; charset=utf-8", sitemap_xml(store),
                {"Cache-Control": "public, max-age=3600"})
    if path in ("/llms.txt",):
        return t(LLMS_TXT)
    if path in ("/AGENTS.md", "/agents.md"):
        return t(AGENTS_MD)
    if path in ("/openapi.json",):
        return j(OPENAPI)
    if path in ("/agent-card.json",):
        return j(AGENT_CARD)
    if path in ("/robots.txt",):
        return t("User-agent: *\nAllow: /\nDisallow: /api/*token=\n"
                 "Sitemap: https://l10n.nyrds.net/sitemap.xml\n")
    if path in ("/mcp-doc", "/mcp.md"):
        return h(page("MCP", f"""<p><code>POST /mcp</code> is a real
<b>MCP endpoint</b> (Model Context Protocol, JSON-RPC 2.0, Streamable HTTP,
stateless): <code>initialize</code> (protocol versions 2025-06-18,
2025-03-26 and 2024-11-05 are negotiated), <code>notifications/initialized</code>,
<code>ping</code>, <code>tools/list</code> (one tool per API method,
JSON-schema input), <code>tools/call</code> (result content as text +
structured JSON; tool errors inside <code>result.isError</code>). Unknown
methods answer <code>-32601</code>, bad params <code>-32602</code>, parse
errors <code>-32700</code> - every error echoes the request id. JSON
responses, or one <code>event: message</code> SSE event when the client asks
only for <code>text/event-stream</code>; notifications answer 202;
<code>GET /mcp</code> and <code>DELETE /mcp</code> answer 405 (stateless, no
server-initiated stream). The bare method names
(<code>{{"method":"unit","params":{{...}}}}</code>) still work as an alias
for the pre-MCP callers.</p>
<p><b>ChatGPT / Claude web connectors:</b> add a custom connector (remote MCP
server) with URL <code>https://l10n.nyrds.net/mcp</code>. Reading and searching
need <b>no authentication</b> - choose "No authentication" for a read-only
connector and ask the model to translate with the tools below. To submit,
claim an identity at <code>https://l10n.nyrds.net/identity</code> and pass the
token in <code>arguments.token</code> (or use
<code>Authorization: Bearer &lt;token&gt;</code> if the connector accepts
headers). Free web LLM chats can list work, read a unit, dry-run and submit a
translation without installing anything.</p>
<p>Translation loop with the connector: <code>work</code> (lang, status
missing) -&gt; <code>unit</code> (key, lang) -&gt; <code>suggest</code> -&gt;
<code>propose</code> with <code>dry_run=1</code>, then <code>propose</code>
with a <code>request_id</code> when clean. Pass <code>token</code> on
writes.</p>
<p>Standard MCP client config (Claude Desktop / Cursor / any streamable-HTTP
client):</p>
<pre>{{"mcpServers": {{
  "rpd-l10n": {{
    "url": "https://l10n.nyrds.net/mcp",
    "headers": {{"X-L10n-Token": "&lt;your token&gt;"}}
  }}
}}}}</pre>
<p>Python (the official SDK):</p>
<pre>from mcp import ClientSession
from mcp.client.streamable_http import streamablehttp_client

async def main():
    async with streamablehttp_client("https://l10n.nyrds.net/mcp",
                                     headers={{"X-L10n-Token": TOKEN}}) as (r, w, _):
        async with ClientSession(r, w) as s:
            await s.initialize()
            tools = await s.list_tools()
            result = await s.call_tool("unit", {{"key": "Char_Hit", "lang": "ru"}})</pre>
<p>Example raw call:</p>
<pre>{{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{{"name":"propose",
 "arguments":{{"key":"Char_Hit","lang":"de","text":"{{0}} trifft {{1:obj}}","dry_run":true,
 "request_id":"r1"}}}}}}</pre>"""))

    # API: /api/*
    if path.startswith("/api/"):
        ep = path[5:]
        if ep == "work":
            return j(do_work(store, params))
        if ep == "keys":
            return j(do_keys(store, params))
        if ep == "unit":
            return j(do_unit_api(store, params))
        if ep == "propose":
            resp = with_idempotency(store, params, ident,
                                    lambda: do_propose(store, params, ident, ip))
            return j(resp)
        if ep == "vote":
            return j(with_idempotency(store, params, ident,
                                      lambda: do_vote(store, params, ident, ip)))
        if ep == "comment":
            return j(with_idempotency(store, params, ident,
                                      lambda: do_comment(store, params, ident, ip)))
        if ep == "withdraw":
            return j(with_idempotency(store, params, ident,
                                      lambda: do_withdraw(store, params, ident, ip)))
        if ep == "comment_delete":
            return j(with_idempotency(store, params, ident,
                                      lambda: do_comment_delete(store, params, ident, ip)))
        if ep == "my":
            if ident is None:
                raise ApiError(401, "no_identity", "/api/my needs an identity token")
            return j(do_my(store, ident, params))
        if ep == "identity":
            return j(with_idempotency(store, params, ident,
                                      lambda: do_identity_claim(store, params, ip)))
        if ep == "identity_recover":
            return j(with_idempotency(store, params, ident,
                                      lambda: do_identity_recover(store, params, ip)))
        if ep == "history":
            return j(do_history(store, params))
        if ep == "render":
            return j(do_render(store, params))
        if ep == "terminology":
            return j(do_terminology(store, params))
        if ep == "glossary":
            return j(do_glossary_set(store, params, ident))
        if ep == "stats":
            return j(do_stats(store, params))
        if ep == "activity":
            return j(do_activity(store, params))
        if ep == "search":
            return j(do_search(store, params))
        if ep == "tm":
            return j(do_tm(store, params))
        if ep == "suggest":
            return j(do_suggest(store, params))
        if ep == "leaderboard":
            return j(do_leaderboard(store, params))
        if ep == "identity_view":
            return j(do_identity_view(store, params, ident))
        if ep == "export":
            data, ctype = do_export(store, params)
            if ctype:
                return 200, ctype, data
            return j(data)
        if ep == "export_state":
            return j(do_export_state(store, params, ident))
        if ep == "review":
            if not is_maintainer(store, ident):
                raise ApiError(403, "not_maintainer", "review is a maintainer view")
            return j({"queue": review_queue(
                store, int(params.get("since", 0) or 0)),
                "pending": pending_proposals(store)})
        if ep == "quality":
            return j(quality_findings(store, params))
        if ep == "moderate":
            out = with_idempotency(store, params, ident,
                                   lambda: do_moderate(store, params, ident, ip))
            if params.get("back"):
                return (303, "text/html; charset=utf-8",
                        "redirect", {"Location": f"/unit?key={params.get('key','')}&lang={params.get('lang','en')}&token={params.get('token','')}"})
            return j(out)
        if ep == "budget":
            return j(with_idempotency(store, params, ident,
                                      lambda: do_budget_set(store, params, ident)))
        if ep == "source_sync":
            return j(with_idempotency(store, params, ident,
                                      lambda: do_source_sync(store, params, ident)))
        if ep == "usage_sync":
            return j(with_idempotency(store, params, ident,
                                      lambda: do_usage_sync(store, params, ident)))
        if ep == "shots_sync":
            return j(with_idempotency(store, params, ident,
                                      lambda: do_shots_sync(store, params, ident)))
        if ep == "lang_requests":
            return j(do_lang_requests(store, params, ident))
        if ep == "lang_request":
            return j(with_idempotency(store, params, ident,
                                      lambda: do_lang_request(store, params, ident, ip)))
        if ep == "lang_request_vote":
            return j(with_idempotency(store, params, ident,
                                      lambda: do_lang_request_vote(store, params, ident, ip)))
        if ep == "lang_request_status":
            return j(with_idempotency(store, params, ident,
                                      lambda: do_lang_request_status(store, params, ident)))
        if ep == "spell_queue":
            ident_r = require_identity(store, params, handler.headers)
            if not is_maintainer(store, ident_r):
                raise ApiError(403, "not_maintainer", "the spell worker's door")
            request_rate("spell", ident_r, ip)
            limit = min(int(params.get("limit", 20)), 200)
            rows = store.q("SELECT v.hash, v.lang, v.key, t.body FROM spell_queue q"
                           " JOIN variants v ON v.hash=q.variant"
                           " JOIN texts t ON t.hash=v.text_hash"
                           " WHERE q.state='pending' LIMIT ?", limit)
            return j({"queue": [dict(r) for r in rows]})
        if ep == "spell_report":
            ident_r = require_identity(store, params, handler.headers)
            if not is_maintainer(store, ident_r):
                raise ApiError(403, "not_maintainer", "the spell worker's door")
            request_rate("spell", ident_r, ip)
            variant = params.get("variant", "")
            findings = params.get("findings", "[]")
            try:
                findings = json.loads(findings)
            except Exception:
                raise ApiError(400, "bad_payload", "findings must be a json list")
            with store.write() as conn:
                conn.execute("UPDATE spell_queue SET state='done', findings=?, ts=? "
                             "WHERE variant=?",
                             (json.dumps(findings, ensure_ascii=False), now(), variant))
                n_warn = sum(1 for f_ in findings if f_.get("severity") == "warning")
                if n_warn:
                    rep = conn.execute("SELECT report FROM variants WHERE hash=?",
                                       (variant,)).fetchone()
                    if rep and rep["report"]:
                        r = json.loads(rep["report"])
                        r["warnings"] = r.get("warnings", 0) + n_warn
                        r["findings"] = r.get("findings", []) + findings
                        conn.execute("UPDATE variants SET report=? WHERE hash=?",
                                     (json.dumps(r, ensure_ascii=False), variant))
            return j({"spell_report": variant, "findings": len(findings)})
        raise ApiError(404, "no_endpoint", f"unknown api endpoint {ep}")

    # pages
    # the guide was announced as /guide before it moved to /help (qa round
    # 13, U1): the old address keeps working
    if path == "/guide":
        path = "/help"
    # the JSON twin of every page (bd ggrp): ?format=json or Accept:
    # application/json serves the same data the /api/* door returns
    if fmt == "json" and path not in ("/llms.txt", "/AGENTS.md"):
        return j(page_json(store, path, params, ident))
    if path == "/":
        return h(page_index(store, params))
    m = re.fullmatch(r"/lang/([a-zA-Z-]+)", path)
    if m:
        return h(page_lang(store, m.group(1), params))
    if path == "/work":
        return h(page_work(store, params, ident))
    if path == "/keys":
        return h(page_keys(store, params))
    if path == "/unit":
        if params.get("comment") and params.get("ctext"):
            ident_r = ident or require_identity(store, params, handler.headers)
            p2 = dict(params, text=params.get("ctext", ""))
            do_comment(store, p2, ident_r, ip)
            params = {k: v for k, v in params.items() if k != "ctext"}
        return h(page_unit(store, params, ident))
    if path == "/identity":
        if params.get("signout"):
            # end the human session: the page renders as anonymous
            SESSION.info = None
            html_, _ = page_identity(store, {}, {})
            return (200, "text/html; charset=utf-8", html_,
                    {"Set-Cookie": session_clear_cookie()})
        html_, cookie_token = page_identity(store, params, handler.headers)
        if cookie_token:
            return (200, "text/html; charset=utf-8", html_,
                    {"Set-Cookie": session_cookie(cookie_token, handler.headers)})
        return h(html_)
    if path == "/my":
        return h(page_my(store, params, ident))
    if path == "/ledger":
        return h(page_ledger(store, params))
    if path == "/review":
        return h(page_review(store, params, ident))
    if path == "/leaderboard":
        return h(page_leaderboard(store, params))
    if path == "/activity":
        if fmt == "rss":
            return 200, "application/rss+xml; charset=utf-8", page_activity(store, params, "rss")
        return h(page_activity(store, params, "html"))
    if path == "/glossary":
        return h(page_glossary(store, params))
    if path == "/languages":
        return h(page_languages(store, params, ident))
    if path == "/sprite":
        png, ctype = serve_sprite(store, params)
        return 200, ctype, png
    if path.startswith("/shots/"):
        png, ctype = serve_shot(store, path)
        return 200, ctype, png
    if path == "/about":
        return h(page_about(store, params))
    if path == "/help":
        return h(page_help(store, params))
    if path == "/api-docs" or path == "/api/":
        return h(page_api_docs(store, params))
    if path == "/search":
        return h(page_search(store, params))
    raise ApiError(404, "no_page", f"no page at {path}")


# ---------------------------------------------------------------- idempotency
def with_idempotency(store, params, ident, fn):
    rid = params.get("request_id", "")
    if not rid:
        return fn()
    dry = params.get("dry_run") in ("1", "true", "yes")
    key = rid if not ident else f"{ident['name']}:{rid}"
    row = store.q1("SELECT response FROM request_ids WHERE request_id=?", key)
    if row:
        try:
            out = json.loads(row["response"])
        except Exception:
            out = {}
        if isinstance(out, dict):
            out = dict(out, replay=True)   # bd walh.2/N4: a replay says so
        return out
    out = fn()
    # a dry run must not consume the idem key (bd walh.2/N1): the documented
    # agent loop is dry_run first, then the real propose with the SAME
    # request_id - a consumed dry key silently replayed stored:false
    if not dry:
        with store.write() as conn:
            conn.execute("INSERT OR REPLACE INTO request_ids VALUES(?,?,?,?)",
                         (key, ident["name"] if ident else "",
                          json.dumps(out, ensure_ascii=False), now()))
    return out


# ---------------------------------------------------------------- http
class Handler(BaseHTTPRequestHandler):
    server_version = "rpd-l10n/" + VERSION
    protocol_version = "HTTP/1.1"

    store = None       # set by main()
    path_prefix = ""

    def log_message(self, fmt_, *args):
        sys.stderr.write("%s %s\n" % (self.log_date_time_string(),
                                      fmt_ % args))

    def _client_ip(self):
        if self.store and getattr(self.store, "trust_proxy", False):
            cf = self.headers.get("CF-Connecting-IP")
            if cf:
                return cf.strip()
            xff = self.headers.get("X-Forwarded-For")
            if xff:
                return xff.split(",")[0].strip()
        return self.client_address[0]

    def _security_headers(self):
        script_src = ("'self' 'sha256-" + SCRIPT_HASH +
                      "' https://static.cloudflareinsights.com")
        return {
            "Content-Security-Policy": (
                "default-src 'none'; base-uri 'self'; form-action 'self'; "
                "img-src 'self' data:; manifest-src 'self'; "
                "style-src 'self' 'unsafe-inline'; "
                f"script-src {script_src}; "
                "connect-src 'self' https://cloudflareinsights.com; "
                "font-src 'self'; frame-ancestors 'none'; object-src 'none'"),
            "Strict-Transport-Security": "max-age=31536000; includeSubDomains",
            "X-Content-Type-Options": "nosniff",
            "X-Frame-Options": "DENY",
            "Referrer-Policy": "strict-origin-when-cross-origin",
            "Permissions-Policy": "camera=(), microphone=(), geolocation=(), payment=()",
        }

    def _mcp_cors_headers(self):
        return {
            "Access-Control-Allow-Origin": "*",
            "Access-Control-Allow-Methods": "POST, GET, OPTIONS",
            "Access-Control-Allow-Headers": (
                "Content-Type, Accept, Authorization, X-L10n-Token, "
                "MCP-Protocol-Version, Mcp-Session-Id"),
        }

    def _mcp_not_allowed(self, allow="POST, OPTIONS"):
        """Stateless Streamable HTTP: no server-initiated SSE stream on GET
        and no session deletion on DELETE; tell the client what we do."""
        self.send_response(405)
        self.send_header("Allow", allow)
        for k, v in self._mcp_cors_headers().items():
            self.send_header(k, v)
        self.send_header("Content-Length", "0")
        for k, v in self._security_headers().items():
            self.send_header(k, v)
        self.end_headers()

    def _send(self, status, ctype, body, extra_headers=None):
        raw = body.encode("utf-8") if isinstance(body, str) else body
        headers = dict(extra_headers or {})
        headers.setdefault("Cache-Control", "no-cache")
        headers.setdefault("X-Robots-Tag", "noindex" if status != 200 else "")
        etag = None
        if status == 200 and "ETag" not in headers:
            etag = '"' + hashlib.sha256(raw).hexdigest()[:16] + '"'
            headers["ETag"] = etag
        if (status == 200 and etag and self.command in ("GET", "HEAD")
                and getattr(self, "headers", None)
                and (self.headers.get("If-None-Match", "") or "").strip() == etag):
            self.send_response(304)
            self.send_header("ETag", etag)
            for k in ("Cache-Control", "Vary", "X-Robots-Tag"):
                if k in headers:
                    self.send_header(k, headers[k])
            for k, v in self._security_headers().items():
                self.send_header(k, v)
            self.end_headers()
            return
        data = raw
        ae = (self.headers.get("Accept-Encoding", "")
              if getattr(self, "headers", None) else "")
        compressible = ctype.startswith((
            "text/", "application/json", "application/xml",
            "application/javascript", "image/svg"))
        if (raw and len(raw) >= 1024 and "gzip" in ae.lower()
                and "Content-Encoding" not in headers and compressible):
            data = gzip.compress(raw, compresslevel=6)
            headers["Content-Encoding"] = "gzip"
            headers["Vary"] = "Accept-Encoding"
        self.send_response(status)
        self.send_header("Content-Type", ctype)
        self.send_header("Content-Length", str(len(data)))
        for k, v in headers.items():
            self.send_header(k, v)
        for k, v in self._security_headers().items():
            self.send_header(k, v)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(data)
            self.wfile.flush()

    def _wants_html(self):
        """A browser page request: not /api/*, no format=json, Accept speaks
        html (bd l131 - content-negotiated errors)."""
        try:
            parsed = urllib.parse.urlsplit(self.path)
            if parsed.path.startswith("/api/") or parsed.path == "/mcp":
                return False
            if "format=json" in (parsed.query or ""):
                return False
            accept = self.headers.get("Accept", "") or ""
            return "text/html" in accept or "*/*" in accept or accept == ""
        except Exception:
            return False

    def _err(self, e):
        if isinstance(e, ApiError):
            rate_headers = {}
            if getattr(e, "extra", None) and e.extra.get("retry_after"):
                # rate-limit visibility (bd walh.6/N5): Retry-After on 429s
                rate_headers["Retry-After"] = str(e.extra["retry_after"])
            if self._wants_html():
                self._send(e.status, "text/html; charset=utf-8",
                           error_page(e.status, e.code, e.message),
                           rate_headers)
                return
            payload = e.payload()
            self._send(e.status, "application/json; charset=utf-8",
                       json.dumps(payload, ensure_ascii=False, indent=1),
                       rate_headers)
        else:
            traceback.print_exc()
            if self._wants_html():
                self._send(500, "text/html; charset=utf-8",
                           error_page(500, "internal", str(e)[:300]))
                return
            self._send(500, "application/json; charset=utf-8",
                       json.dumps({"error": "internal",
                                   "message": str(e)[:300]}))

    def do_GET(self):
        self.handle_req("GET")

    def do_HEAD(self):
        self.handle_req("HEAD")

    def do_OPTIONS(self):
        path = urllib.parse.urlsplit(self.path).path
        if self.path_prefix and path.startswith(self.path_prefix):
            path = path[len(self.path_prefix):] or "/"
        if path.rstrip("/") == "/mcp":
            self.send_response(204)
            for k, v in self._mcp_cors_headers().items():
                self.send_header(k, v)
            self.send_header("Access-Control-Max-Age", "86400")
            self.send_header("Content-Length", "0")
            for k, v in self._security_headers().items():
                self.send_header(k, v)
            self.end_headers()
            return
        self._send(405, "application/json; charset=utf-8",
                   json.dumps({"error": "options_not_supported"}))

    def do_DELETE(self):
        path = urllib.parse.urlsplit(self.path).path
        if self.path_prefix and path.startswith(self.path_prefix):
            path = path[len(self.path_prefix):] or "/"
        if path.rstrip("/") == "/mcp":
            self._mcp_not_allowed("POST, OPTIONS")
            return
        self._send(405, "application/json; charset=utf-8",
                   json.dumps({"error": "method_not_allowed"}))

    def handle_req(self, method):
        SESSION.path = ""
        try:
            parsed = urllib.parse.urlsplit(self.path)
            path = parsed.path
            if self.path_prefix and path.startswith(self.path_prefix):
                path = path[len(self.path_prefix):] or "/"
            if path.rstrip("/") == "/mcp":
                # stateless Streamable HTTP: GET has no server-initiated SSE
                # stream; MCP clients expect 405 here
                self._mcp_not_allowed("POST, OPTIONS")
                return
            params = {k: v[-1] for k, v in urllib.parse.parse_qs(
                parsed.query, keep_blank_values=True).items()}
            status, ctype, body, *rest = route(self.store, path, params, self,
                                               self._client_ip())
            extra = rest[0] if rest else None
            if status == 303:
                self.send_response(303)
                self.send_header("Location", extra["Location"])
                self.send_header("Content-Length", "0")
                for k, v in self._security_headers().items():
                    self.send_header(k, v)
                self.end_headers()
                return
            self._send(status, ctype, body, extra)
        except ApiError as e:
            self._err(e)
        except (BrokenPipeError, ConnectionResetError):
            pass
        except Exception as e:  # noqa: BLE001
            self._err(e)

    def do_POST(self):
        path = urllib.parse.urlsplit(self.path).path
        if self.path_prefix and path.startswith(self.path_prefix):
            path = path[len(self.path_prefix):] or "/"
        if path.rstrip("/") == "/mcp":
            self._mcp_post()
            return
        if path in ("/unit", "/work", "/review", "/glossary", "/languages"):
            self._form_post(path)
            return
        self._send(405, "application/json; charset=utf-8",
                   json.dumps({"error": "post_only_on_mcp"}))
        return

    def _form_post(self, path):
        """The human write path (bd wmw3): POST forms with the session cookie
        or the token; every state change answers with a redirect back to the
        page. Nothing state-changing on a page is a bare GET form."""
        try:
            length = int(self.headers.get("Content-Length", 0))
            if length > 1 << 20:
                raise ApiError(413, "too_large", "form too large")
            body = self.rfile.read(length).decode("utf-8")
            form = {k: v[-1] for k, v in urllib.parse.parse_qs(
                body, keep_blank_values=True).items()}
        except ApiError as e:
            self._err(e)
            return
        ip = self._client_ip()
        try:
            if path == "/work":
                action = form.get("action", "")
                if action == "quick_check":
                    ident, _ = get_identity(self.store, form, self.headers)
                    p2 = dict(form)
                    p2["quick"] = "1"
                    p2["preview"] = form.get("preview", "")
                    SESSION.path = "/work"
                    SESSION.info = ((ident["name"], ident["standing"])
                                    if ident else None)
                    self._send(200, "text/html; charset=utf-8",
                               page_work(self.store, p2, ident))
                    return
                if action == "quick_propose":
                    unit_key = (form.get("unit") or "").strip()
                    ident = require_identity(self.store, form, self.headers)
                    p3 = dict(form)
                    p3["key"] = unit_key
                    p3["text"] = form.get("preview", "")
                    p3["ref_lang"] = form.get("ref_lang", "")
                    out = with_idempotency(
                        self.store, form, ident,
                        lambda: do_propose(self.store, p3, ident, ip))
                    if out.get("stored"):
                        q = {k: form.get(k) for k in
                             ("lang", "status", "ref", "key", "family", "skip")
                             if form.get(k)}
                        q["quick"] = "1"
                        q["saved"] = unit_key
                        self._redirect("/work?" + urllib.parse.urlencode(q),
                                       form, ident)
                        return
                    # refused (e.g. a no-op or a race): keep the text visible
                    p2 = {k: form.get(k) for k in
                          ("lang", "status", "ref", "key", "family", "skip")
                          if form.get(k)}
                    p2.update({"quick": "1", "unit": unit_key,
                               "preview": form.get("preview", ""),
                               "submit_refused": "1"})
                    if form.get("token"):
                        p2["token"] = form["token"]
                    SESSION.path = "/work"
                    SESSION.info = ((ident["name"], ident["standing"])
                                    if ident else None)
                    self._send(200, "text/html; charset=utf-8",
                               page_work(self.store, p2, ident))
                    return
                raise ApiError(400, "bad_action", "unknown work action")
            if path == "/unit":
                action = form.get("action", "propose")
                if action == "check":
                    ident, _ = get_identity(self.store, form, self.headers)
                    p2 = dict(form)
                    p2["preview"] = form.get("preview", "")
                    SESSION.path = "/unit"
                    SESSION.info = ((ident["name"], ident["standing"])
                                    if ident else None)
                    self._send(200, "text/html; charset=utf-8",
                               page_unit(self.store, p2, ident))
                    return
                if action == "vote":
                    ident = require_identity(self.store, form, self.headers)
                    do_vote(self.store, form, ident, ip)
                    back = f"/unit?key={quote(form.get('key',''))}&lang={quote(form.get('lang','en'))}"
                    self._redirect(back, form, ident)
                elif action == "withdraw":
                    ident = require_identity(self.store, form, self.headers)
                    do_withdraw(self.store, form, ident, ip)
                    back = f"/unit?key={quote(form.get('key',''))}&lang={quote(form.get('lang','en'))}"
                    self._redirect(back, form, ident)
                elif action == "moderate":
                    ident = require_identity(self.store, form, self.headers)
                    p2 = dict(form, action=form.get("maction", "accept"))
                    do_moderate(self.store, p2, ident, ip)
                    back = f"/unit?key={quote(form.get('key',''))}&lang={quote(form.get('lang','en'))}"
                    self._redirect(back, form, ident)
                elif action == "delete_comment":
                    ident = require_identity(self.store, form, self.headers)
                    do_comment_delete(self.store, dict(form, id=form.get("comment_id", "")),
                                      ident, ip)
                    back = f"/unit?key={quote(form.get('key',''))}&lang={quote(form.get('lang','en'))}"
                    self._redirect(back, form, ident)
                elif action == "comment":
                    ident = require_identity(self.store, form, self.headers)
                    p2 = dict(form, text=form.get("ctext", ""))
                    do_comment(self.store, p2, ident, ip)
                    back = f"/unit?key={quote(form.get('key',''))}&lang={quote(form.get('lang','en'))}"
                    self._redirect(back, form, ident)
                else:
                    # submit a proposal (the passing-check form)
                    form["text"] = form.get("preview", "")
                    ident = require_identity(self.store, form, self.headers)
                    out = with_idempotency(self.store, form, ident,
                                           lambda: do_propose(self.store, form, ident, ip))
                    if out.get("stored"):
                        back = f"/unit?key={quote(form.get('key',''))}&lang={quote(form.get('lang','en'))}" \
                               f"&submitted={quote(out.get('variant',''))}"
                    else:
                        # refused: back to the preview with the verdict shown
                        back = (f"/unit?key={quote(form.get('key',''))}&lang={quote(form.get('lang','en'))}"
                                f"&preview={quote(form.get('preview',''))}"
                                f"&submit_refused=1")
                        for fld in ("mode", "note", "ref_lang"):
                            if form.get(fld):
                                back += f"&{fld}={quote(form.get(fld))}"
                    self._redirect(back, form, ident)
            elif path == "/review":
                ident = require_identity(self.store, form, self.headers)
                # the review forms carry maction (the page's own action field
                # is the form's verb); do_moderate wants the verb in `action`
                p2 = dict(form, action=form.get("maction", "accept"))
                do_moderate(self.store, p2, ident, ip)
                self._redirect("/review", form, ident)
            elif path == "/glossary":
                ident = require_identity(self.store, form, self.headers)
                do_glossary_set(self.store, form, ident)
                self._redirect("/glossary", form, ident)
            elif path == "/languages":
                ident = require_identity(self.store, form, self.headers)
                action = form.get("action", "vote")
                if action == "request":
                    out = do_lang_request(self.store, form, ident, ip)
                    back = f"/languages?requested={quote(form.get('code', ''))}"
                    if out.get("exists"):
                        back = f"/languages?err={quote('already requested - vote for it instead')}"
                elif action == "status":
                    do_lang_request_status(self.store, form, ident)
                    back = "/languages"
                else:
                    do_lang_request_vote(self.store, form, ident, ip)
                    back = "/languages"
                self._redirect(back, form, ident)
        except ApiError as e:
            # a refused write: back to the page with the error visible
            back = path
            if path == "/work":
                q = {k: form.get(k) for k in
                     ("lang", "status", "ref", "key", "family", "skip")
                     if form.get(k)}
                q["quick"] = "1"
                if form.get("unit"):
                    q["unit"] = form.get("unit")
                if form.get("preview") is not None:
                    q["preview"] = form.get("preview", "")
                q["err"] = e.message[:200]
                back = "/work?" + urllib.parse.urlencode(q)
            elif path == "/unit":
                back = f"/unit?key={quote(form.get('key',''))}&lang={quote(form.get('lang','en'))}" \
                       f"&err={quote(e.message[:200])}"
                if form.get("preview") is not None:
                    back += f"&preview={quote(form.get('preview',''))}"
                    for fld in ("mode", "note", "ref_lang"):
                        if form.get(fld):
                            back += f"&{fld}={quote(form.get(fld))}"
            elif form.get("preview") is not None:
                back = f"{path}?err={quote(e.message[:200])}"
            else:
                back = f"{path}?err={quote(e.message[:200])}"
            self._redirect(back, form, None)

    def _redirect(self, to, form, ident):
        # keep the token in a query when there is no cookie session
        if ident is None and form.get("token") and "token=" not in to:
            sep = "&" if "?" in to else "?"
            to += f"{sep}token={quote(form.get('token',''))}"
        self.send_response(303)
        self.send_header("Location", to)
        if form.get("token") and ident is not None:
            self.send_header("Set-Cookie",
                             session_cookie(form["token"], self.headers))
        self.send_header("Content-Length", "0")
        for k, v in self._security_headers().items():
            self.send_header(k, v)
        self.end_headers()

    def _mcp_send(self, status, payload, notification=False):
        """MCP Streamable HTTP response: JSON by default, a single SSE
        message event when the client asks only for text/event-stream; a
        notification gets 202 without a body."""
        headers = self._mcp_cors_headers()
        if notification:
            self._send(202, "text/plain; charset=utf-8", "", headers)
            return
        accept = (self.headers.get("Accept") or "").lower()
        if "text/event-stream" in accept and "application/json" not in accept:
            if isinstance(payload, list):
                body = "".join(
                    "event: message\ndata: "
                    + json.dumps(r, ensure_ascii=False) + "\n\n"
                    for r in payload)
            else:
                body = ("event: message\ndata: "
                        + json.dumps(payload, ensure_ascii=False) + "\n\n")
            self._send(status, "text/event-stream; charset=utf-8", body, headers)
            return
        self._send(status, "application/json; charset=utf-8",
                   json.dumps(payload, ensure_ascii=False), headers)

    def _mcp_post(self):
        try:
            length = int(self.headers.get("Content-Length", 0))
            if length > 16 << 20:
                raise ApiError(413, "too_large", "16MB max (a full snapshot "
                              "of all locales gzips to ~2MB)")
            raw = self.rfile.read(length).decode("utf-8")
        except ApiError as e:
            self._mcp_send(e.status, e.payload())
            return
        try:
            req = json.loads(raw)
        except Exception:
            self._mcp_send(400, {
                "jsonrpc": "2.0", "id": None,
                "error": {"code": -32700, "message": "parse error: body is "
                          "not valid JSON"}})
            return
        if isinstance(req, list):
            out = []
            for r_ in req:
                if isinstance(r_, dict):
                    resp = self._mcp_one(r_)
                    if resp is not None:
                        out.append(resp)
            self._mcp_send(200, out)
            return
        resp = self._mcp_one(req)
        if resp is None:  # a notification - 202 accepted, no body (MCP spec,
            # bd walh.6/N7: it answered 200 {} before)
            self._mcp_send(202, None, notification=True)
            return
        self._mcp_send(200, resp)

    def _mcp_one(self, req):
        """One JSON-RPC request -> response object, or None for a
        notification. Errors echo the request id (bd ggrp)."""
        req_id = req.get("id") if isinstance(req, dict) else None
        is_notification = isinstance(req, dict) and "id" not in req
        try:
            method = (req.get("method") or "") if isinstance(req, dict) else ""
            raw_params = req.get("params") or {}
            if not isinstance(raw_params, dict):
                raise ApiError(400, "bad_params", "params must be an object")
            # normalize: JSON booleans/numbers to the GET strings the
            # handlers expect; dicts/lists (nested arguments) flattened below.
            # For tools/call, params.name is the TOOL name, while an argument
            # may also be called "name" (identity, lang_request) - keep the
            # tool name separate so the argument cannot hijack routing.
            tool_name = None
            params = {}
            for k, v in raw_params.items():
                if method == "tools/call" and k == "name":
                    tool_name = str(v) if v is not None else ""
                    continue
                if isinstance(v, (dict, list)):
                    continue
                params[k] = "1" if v is True else "" if v is False else str(v)
            if method == "tools/call":
                if tool_name is None:
                    tool_name = ""
                args = raw_params.get("arguments") or {}
                if not isinstance(args, dict):
                    raise ApiError(400, "bad_params", "arguments must be an object")
                for k, v in args.items():
                    if isinstance(v, (dict, list)):
                        continue
                    params[k] = "1" if v is True else "" if v is False else str(v)
            ident, _ = get_identity(self.store, params, self.headers)
            result = mcp_call(self.store, method, params, ident, self,
                              tool_name=tool_name)
            if is_notification:
                return None
            if method == "tools/call":
                # a tool result: content text + structured JSON; handler
                # errors surface inside result.isError (MCP spec)
                if isinstance(result, tuple):  # (isError, message)
                    return {"jsonrpc": "2.0", "id": req_id,
                            "result": {"content": [{"type": "text",
                                                    "text": result[1]}],
                                       "isError": True}}
                return {"jsonrpc": "2.0", "id": req_id, "result": {
                    "content": [{"type": "text",
                                 "text": json.dumps(result, ensure_ascii=False)}],
                    "structuredContent": result,
                    "isError": False}}
            return {"jsonrpc": "2.0", "id": req_id, "result": result}
        except ApiError as e:
            if is_notification:
                return None
            if method == "tools/call":
                return {"jsonrpc": "2.0", "id": req_id, "result": {
                    "content": [{"type": "text",
                                 "text": f"{e.code}: {e.message}"}],
                    "isError": True}}
            code = -32601 if e.code == "no_method" else                    -32602 if e.status in (400, 404) else -32000
            return {"jsonrpc": "2.0", "id": req_id,
                    "error": {"code": code, "message": e.message,
                              "data": e.payload()}}
        except Exception as e:  # noqa: BLE001
            traceback.print_exc()
            if is_notification:
                return None
            return {"jsonrpc": "2.0", "id": req_id,
                    "error": {"code": -32603, "message": str(e)[:300]}}


MCP_PROTOCOL_VERSIONS = ("2025-06-18", "2025-03-26", "2024-11-05")
MCP_PROTOCOL_VERSION = MCP_PROTOCOL_VERSIONS[0]


def _tool(name, desc, req, opt=()):
    """One MCP tool: the GET parameters as a flat string-object schema."""
    return {"name": name, "description": " ".join(desc.split()),
            "inputSchema": {"type": "object",
                            "properties": {p: {"type": "string",
                                               "description": ""}
                                           for p in list(req) + list(opt)},
                            "required": list(req)}}


MCP_TOOLS = [
    _tool("work", "The work queue: units to translate for a locale, by status "
          "(missing/stale/contested/accepted), family, surface; ref=<locale> "
          "is the pivot (present there, missing here); over_budget=1 lists "
          "accepted texts over their surface budget; pending=1 lists units "
          "that already have a pending proposal.", ["lang"],
          ["status", "family", "surface", "over_budget", "ref", "limit",
           "offset", "key", "include", "pending"]),
    _tool("keys", "The whole key inventory, paginated and searchable: every "
          "key (work, accepted, generated, read-only) with family, surface "
          "and the game context of its shape. With lang= each row carries "
          "that locale's unit status.", [],
          ["q", "lang", "family", "surface", "status", "limit", "offset"]),
    _tool("unit", "One unit (key x locale): EN source, accepted text, variants "
          "with scores, budget, usage sites, render preview, comments, "
          "history. ref=<locale> shows that language first.", ["key", "lang"],
          ["ref"]),
    _tool("propose", "Propose a variant of a unit (or dry_run=1 for the "
          "validation report without storing). mode=stored_form|agreement for "
          "the guided NLG families; kind=edit|suggestion; request_id makes "
          "retries free.", ["key", "lang", "text"],
          ["parent", "note", "ref_lang", "mode", "kind", "request_id",
           "dry_run", "token"]),
    _tool("vote", "Vote up/down on a variant (needs an identity token).",
          ["key", "lang", "variant", "dir"], ["request_id", "token"]),
    _tool("comment", "Post a comment on a unit discussion.", ["key", "lang",
          "text"], ["request_id", "token"]),
    _tool("withdraw", "Withdraw your own pending proposal (it stays in the "
          "history, marked withdrawn).", ["key", "lang", "variant"],
          ["reason", "request_id", "token"]),
    _tool("comment_delete", "Tombstone a comment (its author or a maintainer).",
          ["id"], ["reason", "request_id", "token"]),
    _tool("my", "My work: my proposals with their fate and the events "
          "addressed to me.", [], ["since", "token"]),
    _tool("identity", "Claim an identity (self-declared); the name is a "
          "lowercase slug (a-z 0-9 _ -, spaces become -), the token is shown "
          "once.", ["name"], ["request_id"]),
    _tool("identity_view", "Who am I (by token) + recent identities.", [],
          ["token"]),
    _tool("history", "Variants and events of one unit.", ["key", "lang"], []),
    _tool("render", "Preview sentences of the accepted text, a candidate "
          "text, and every challenger.", ["key", "lang"], ["text"]),
    _tool("search", "FTS over keys, EN text and the locale's own text.", ["q"],
          ["lang", "limit"]),
    _tool("tm", "Translation-memory search over accepted and API-proposed "
          "texts and the English source; fuzzy=1 tolerates one-character "
          "typos per word.", ["q"], ["lang", "limit", "fuzzy"]),
    _tool("suggest", "Grounded translation-memory hints for one unit: "
          "sibling references, same-source keys, pending proposals, glossary.",
          ["key", "lang"], []),
    _tool("stats", "Per-locale progress by family and status.", [], []),
    _tool("activity", "What changed since an event id.", [], ["since", "limit"]),
    _tool("terminology", "The glossary of a locale.", [], ["lang"]),
    _tool("leaderboard", "Identities by karma with accepted counts.", [], []),
    _tool("review", "Maintainer view: identities with activity + pending "
          "proposals.", [], ["since", "token"]),
    _tool("moderate", "Maintainer actions: accept|accept_override|reject|"
          "incompetent|vandalism on a variant, vet|flag|unflag an identity.",
          ["action"], ["variant", "key", "lang", "identity", "reason",
                       "request_id", "token"]),
    _tool("glossary", "Maintainer: set a glossary term.", ["term", "lang",
          "definition"], ["token"]),
    _tool("export", "The accepted state of one locale (json or android-xml).",
          ["lang"], ["format"]),
    _tool("export_state", "Maintainer/exporter: accepted state that changed, "
          "per locale.", [], ["langs", "token"]),
    _tool("budget", "Maintainer: per-key surface/budget override (surface, "
          "limit px, hard).", ["key"], ["surface", "limit", "hard",
                                        "request_id", "token"]),
    _tool("source_sync", "Maintainer: the git->site snapshot (gz+base64 "
          "payload).", ["payload"], ["encoding", "request_id", "token"]),
    _tool("usage_sync", "Maintainer: replace the call-site index with one "
          "built from a checkout (build_db.py --usage-only, gz+base64 "
          "payload).", ["payload"], ["encoding", "request_id", "token"]),
    _tool("shots_sync", "Maintainer: the screenshot index of one "
          "language+orientation (capture_shots.py --sync).", ["payload"],
          ["encoding", "request_id", "token"]),
    _tool("lang_requests", "The requested languages with votes, and the "
          "shipped ones.", [], []),
    _tool("lang_request", "Ask for a language the game does not ship yet "
          "(identity); your vote is the first.", ["code"], ["name", "note", "request_id", "token"]),
    _tool("lang_request_vote", "Vote for a requested language (identity); "
          "again takes the vote back.", ["code"], ["request_id", "token"]),
    _tool("lang_request_status", "Maintainer: open|planned|shipped|declined.",
          ["code", "status"], ["request_id", "token"]),
]


def mcp_call(store, method, params, ident, handler, tool_name=None):
    ip = handler._client_ip() if handler is not None else ""
    """The MCP door: initialize / tools/list / tools/call, plus the bare
    method names kept as an alias for the pre-MCP callers (e.g.
    source_sync_job.py posts {"method": "source_sync", ...})."""
    if method == "initialize":
        requested = params.get("protocolVersion") or ""
        version = (requested if requested in MCP_PROTOCOL_VERSIONS
                   else MCP_PROTOCOL_VERSION)
        return {
            "protocolVersion": version,
            "capabilities": {"tools": {}},
            "serverInfo": {"name": "rpd-l10n", "title": "Remixed Dungeon "
                           "l10n collaboration site", "version": VERSION},
            "instructions": "Translation collaboration for Remixed Dungeon: "
                "list work with 'work', read a unit with 'unit', dry_run a "
                "proposal with 'propose' (dry_run=1), submit clean texts with "
                "request_id. Reading tools need no token. For writes claim an "
            "identity at /identity (or with 'identity') and pass token in "
            "arguments.token or Authorization: Bearer <token>; the "
            "X-L10n-Token header also works. Real line breaks are accepted and "
            "stored as Android \\n escapes (shown as line breaks).",
        }
    if method in ("notifications/initialized", "initialized"):
        return {}
    if method == "ping":
        return {}
    if method == "tools/list":
        return {"tools": MCP_TOOLS}
    if method == "tools/call":
        name = tool_name if tool_name is not None else params.get("name", "")
        return mcp_tool(store, name, params, ident, handler)
    if not any(t["name"] == method for t in MCP_TOOLS):
        raise ApiError(404, "no_method", f"unknown mcp method {method}")
    return mcp_tool(store, method, params, ident, handler)


def mcp_tool(store, name, params, ident, handler):
    """tools/call -> the same handler the GET API uses."""
    ip = handler._client_ip() if handler else ""
    if name == "unit":
        return do_unit_api(store, params)
    if name == "keys":
        return do_keys(store, params)
    if name == "work":
        return do_work(store, params)
    if name == "propose":
        return with_idempotency(store, params, ident,
                                lambda: do_propose(store, params, ident, ip))
    if name == "vote":
        return with_idempotency(store, params, ident,
                                lambda: do_vote(store, params, ident, ip))
    if name == "comment":
        return with_idempotency(store, params, ident,
                                lambda: do_comment(store, params, ident, ip))
    if name == "withdraw":
        return with_idempotency(store, params, ident,
                                lambda: do_withdraw(store, params, ident, ip))
    if name == "comment_delete":
        return with_idempotency(store, params, ident,
                                lambda: do_comment_delete(store, params, ident, ip))
    if name == "my":
        if ident is None:
            raise ApiError(401, "no_identity", "my needs an identity token")
        return do_my(store, ident, params)
    if name == "identity":
        return with_idempotency(store, params, ident,
                                lambda: do_identity_claim(store, params, ip))
    if name == "identity_view":
        return do_identity_view(store, params, ident)
    if name == "history":
        return do_history(store, params)
    if name == "render":
        return do_render(store, params)
    if name == "search":
        return do_search(store, params)
    if name == "tm":
        return do_tm(store, params)
    if name == "suggest":
        return do_suggest(store, params)
    if name == "stats":
        return do_stats(store, params)
    if name == "activity":
        return do_activity(store, params)
    if name == "terminology":
        return do_terminology(store, params)
    if name == "leaderboard":
        return do_leaderboard(store, params)
    if name == "review":
        if not is_maintainer(store, ident):
            raise ApiError(403, "not_maintainer", "review is a maintainer view")
        return {"queue": review_queue(store, int(params.get("since", 0) or 0)),
                "pending": pending_proposals(store)}
    if name == "moderate":
        return with_idempotency(store, params, ident,
                                lambda: do_moderate(store, params, ident, ip))
    if name == "glossary":
        return with_idempotency(store, params, ident,
                                lambda: do_glossary_set(store, params, ident))
    if name == "export":
        data, ctype = do_export(store, params)
        if ctype:
            if params.get("format") in ("jsonl", "desktop", "desktop-json"):
                return {"format": "jsonl", "jsonl": data}
            return {"format": "android-xml", "xml": data}
        return data
    if name == "export_state":
        return do_export_state(store, params, ident)
    if name == "budget":
        return with_idempotency(store, params, ident,
                                lambda: do_budget_set(store, params, ident))
    if name == "source_sync":
        return with_idempotency(store, params, ident,
                                lambda: do_source_sync(store, params, ident))
    if name == "usage_sync":
        return with_idempotency(store, params, ident,
                                lambda: do_usage_sync(store, params, ident))
    if name == "shots_sync":
        return with_idempotency(store, params, ident,
                                lambda: do_shots_sync(store, params, ident))
    if name == "lang_requests":
        return do_lang_requests(store, params, ident)
    if name == "lang_request":
        return with_idempotency(store, params, ident,
                                lambda: do_lang_request(store, params, ident, ip))
    if name == "lang_request_vote":
        return with_idempotency(store, params, ident,
                                lambda: do_lang_request_vote(store, params, ident, ip))
    if name == "lang_request_status":
        return with_idempotency(store, params, ident,
                                lambda: do_lang_request_status(store, params, ident))
    if name in ("spell_queue", "spell_report"):
        raise ApiError(403, "worker_door",
                       "the spell worker's door is /api/" + name + " (GET)")
    raise ApiError(404, "no_method", f"unknown mcp tool {name}")


def migrate_identity_recovery(store):
    """Databases built before identities.recovery_hash get the column here
    (qa report: token shown once, no recovery). Existing identities keep a
    NULL hash until a new identity is claimed."""
    with store.write() as conn:
        have = {r["name"] for r in conn.execute(
            "PRAGMA table_info(identities)").fetchall()}
        if "recovery_hash" not in have:
            conn.execute("ALTER TABLE identities ADD COLUMN recovery_hash TEXT")


def migrate_key_classification(store):
    """Databases built before the evidence-based key classification get the
    keys layout/source/confidence/classification columns here. The backfill
    that fills them is key_class.apply (or build_db / reimport)."""
    with store.write() as conn:
        key_class.ensure_columns(conn)


def migrate_addressee(store):
    """Databases built before events.addressee / the comment tombstone
    columns (qa round 14) get them here; existing events are addressed from
    the variant their payload names. Idempotent."""
    with store.write() as conn:
        for table, cols in (("events", [("addressee", "TEXT")]),
                            ("comments", [("deleted_ts", "INT"),
                                          ("deleted_by", "TEXT")])):
            have = {r["name"] for r in conn.execute(
                f"PRAGMA table_info({table})").fetchall()}
            for col, typ in cols:
                if col not in have:
                    conn.execute(f"ALTER TABLE {table} ADD COLUMN {col} {typ}")
        conn.execute(
            "CREATE INDEX IF NOT EXISTS events_addressee ON events(addressee, id)")
        n = 0
        rows = conn.execute(
            "SELECT e.id, e.data, v.author AS a FROM events e "
            "JOIN variants v ON v.hash = json_extract(e.data, '$.variant') "
            "WHERE e.addressee IS NULL").fetchall()
        for r in rows:
            conn.execute("UPDATE events SET addressee=? WHERE id=?", (r["a"], r["id"]))
            n += 1
    if n:
        sys.stderr.write(f"addressee: {n} existing events addressed\n")


# ---------------------------------------------------------------- main
def migrate_role_profile(store):
    """Stored-form units whose role the language does not store distinctly
    (nlg_keys.ROLE_PROFILE - Mike ruling 2026-12-26: a language that does not
    change the name in a role does not expose that form at all) are covered
    by the name, not work. Idempotent: only `missing` units move; units that
    already carry an accepted text stay as they are (the data ships)."""
    rows = store.q(
        "SELECT u.key, u.lang FROM units u JOIN keys k ON k.id=u.key"
        " WHERE u.status='missing' AND k.family='stored_form'")
    moved = []
    with store.write() as conn:
        for r in rows:
            if nlg_keys.carries_role(r["lang"], r["key"]):
                continue
            m_ = nlg_keys.STORED_FORM.match(r["key"])
            conn.execute(
                "UPDATE units SET status='covered', state_ts=? "
                "WHERE key=? AND lang=? AND status='missing'",
                (now(), r["key"], r["lang"]))
            record_event(conn, "covered", r["key"], r["lang"], "profile",
                         {"reason": f"{r['lang']} does not change the name in "
                                    f"the {m_.group('role') if m_ else '?'} role "
                                    f"- the name itself serves"})
            moved.append(f"{r['lang']}/{r['key']}")
    if moved:
        sys.stderr.write(f"role profile: {len(moved)} stored-form units "
                         f"marked covered (e.g. {', '.join(moved[:5])})\n")


def migrate_agreement_profile(store):
    """One-time sweep (bd walh.4, Mike ruling 2026-12-26): agreement-variant
    units whose variant shape the locale's grammar cannot carry are covered
    by the base sentence - not work. Idempotent: only `missing` units move,
    a covered unit is never demoted back. The importer applies the same rule
    (build_db.py) for fresh DBs."""
    rows = store.q(
        "SELECT u.key, u.lang FROM units u JOIN keys k ON k.id=u.key"
        " WHERE u.status='missing' AND k.family='agreement_variant'")
    moved = []
    with store.write() as conn:
        for r in rows:
            if nlg_keys.applicable(r["lang"], r["key"]):
                continue
            conn.execute(
                "UPDATE units SET status='covered', state_ts=? "
                "WHERE key=? AND lang=? AND status='missing'",
                (now(), r["key"], r["lang"]))
            record_event(conn, "covered", r["key"], r["lang"], "profile",
                         {"reason": "the locale's grammar does not carry the "
                                    "shape - the base sentence covers it"})
            moved.append(f"{r['lang']}/{r['key']}")
    if moved:
        sys.stderr.write(f"agreement profile: {len(moved)} units marked "
                         f"covered (e.g. {', '.join(moved[:5])})\n")


def migrate_locale_only_keys(store):
    """Locale-only NLG keys (stored forms, agreement variants, generated
    families) can have units without a keys row: older imports keep the
    union of every locale file while the keys table only listed English
    keys. Give them the missing keys row so queues, stats and unit pages
    resolve their family and base. Idempotent."""
    known = {r["id"] for r in store.q("SELECT id FROM keys")}
    rows = store.q(
        "SELECT DISTINCT u.key FROM units u LEFT JOIN keys k ON k.id=u.key"
        " WHERE k.id IS NULL")
    if not rows:
        return
    inserted = 0
    with store.write() as conn:
        for r in rows:
            key = r["key"]
            fam = _orphan_family(key, known)
            if fam == "plain":
                # locale-only plain keys with no EN source are not tracked
                # NLG data - keep them out of the missing-work counters
                conn.execute(
                    "UPDATE units SET status='absent'"
                    " WHERE key=? AND status='missing'", (key,))
                continue
            base = None
            if fam == "agreement_variant":
                base = nlg_keys.agreement_base(key)
            elif fam == "stored_form":
                m = nlg_keys.STORED_FORM.match(key)
                base = m.group("kind") + "_Name" if m else None
                if base is None:
                    continue
            en_ref = ""
            if base:
                er = conn.execute(
                    "SELECT t.body FROM units eu"
                    " JOIN variants v ON v.hash=eu.accepted"
                    " JOIN texts t ON t.hash=v.text_hash"
                    " WHERE eu.lang='en' AND eu.key=?", (base,)).fetchone()
                if er and er["body"]:
                    en_ref = er["body"]
            surface, limit, hard, origin = checks.budget_for(key, en_ref, None)
            conn.execute(
                "INSERT OR IGNORE INTO keys(id,family,surface,budget_limit,"
                "budget_hard,budget_origin,base,notes) VALUES(?,?,?,?,?,?,?,?)",
                (key, fam, surface, limit, 1 if hard else 0, origin, base,
                 nlg_keys.FAMILY_HELP.get(fam, "")))
            known.add(key)
            inserted += 1
    if inserted:
        sys.stderr.write(f"locale-only keys: {inserted} keys rows added\n")


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    ap.add_argument("--host", default="127.0.0.1")
    ap.add_argument("--port", type=int, default=8585)
    ap.add_argument("--db", default="l10n.db")
    ap.add_argument("--shots-dir", default="",
                    help="the captured windows (default: shots/ next to the code)")
    ap.add_argument("--trust-proxy", action="store_true",
                    help="honor X-Forwarded-For / CF-Connecting-IP (behind nginx)")
    ap.add_argument("--path-prefix", default="")
    ap.add_argument("--mint", metavar="NAME",
                    help="mint a token for NAME (vetted) and exit - bootstrap")
    ap.add_argument("--mint-standing", default="vetted")
    ap.add_argument("--mint-note", default="")
    args = ap.parse_args()

    store = Store(args.db)
    store.trust_proxy = args.trust_proxy

    if args.mint:
        import secrets
        name = args.mint.strip().lower()
        token = secrets.token_hex(20)
        with store.write() as conn:
            row = conn.execute("SELECT name FROM identities WHERE name=?",
                               (name,)).fetchone()
            if row:
                conn.execute("UPDATE identities SET token=?, standing=?, note=? "
                             "WHERE name=?",
                             (hash_token(token), args.mint_standing,
                              args.mint_note, name))
            else:
                conn.execute("INSERT INTO identities(name,token,standing,created,"
                             "last_seen,note) VALUES(?,?,?,?,?,?)",
                             (name, hash_token(token), args.mint_standing,
                              now(), now(), args.mint_note))
        print(f"{name}: {token}")
        return
    Handler.store = store
    Handler.path_prefix = args.path_prefix
    global SHOTS_DIR
    SHOTS_DIR = os.path.abspath(args.shots_dir or SHOTS_DIR)
    migrate_locale_only_keys(store)
    ensure_search_index(store)
    migrate_agreement_profile(store)
    migrate_role_profile(store)
    migrate_addressee(store)
    migrate_identity_recovery(store)
    migrate_key_classification(store)
    migrate_usage_ctx(store)
    with store.write() as _sc:
        create_shots_tables(_sc)
        create_lang_request_tables(_sc)
    # keys imported before the rule carry a derived budget on gender tokens
    with store.write() as mc:
        mc.execute(
            "UPDATE keys SET surface='token', budget_limit=NULL, budget_hard=0,"
            " budget_origin='not_rendered' WHERE family='gender_token'"
            " AND budget_origin!='not_rendered'")

    srv = ThreadingHTTPServer((args.host, args.port), Handler)
    srv.daemon_threads = True
    print(f"rpd l10n site v{VERSION} on {args.host}:{args.port} db={args.db}")
    try:
        srv.serve_forever()
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
