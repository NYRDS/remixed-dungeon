#!/usr/bin/env python3
"""Remixed Dungeon: supporter entitlement service.

One process, two grant sources, so the game asks one place at startup
(POST /rpd/entitlements/revalidate answers both):

  /rpd/playerid/*       supporter tiers from a paid subscription, bound to a
                        device code the player sends in a DM
  /rpd/vkplay/*         ad-free for owners of the PC edition (VK Play)
  /rpd/entitlements/*   the combined startup call

Each grant source keeps its own secret, token namespace and pollers; a
source that is unreachable degrades to "no answer" for its own grants only.
The process listens on BOTH legacy loopback ports (8022 and 8021), so the
nginx locations of the two services it replaces stay as they are.

Player ID part (boosty.to/nyrds backend).

Neutral wire naming on purpose: the APK talks to /rpd/playerid/ and must not
contain any platform brand (store-review safety, bd remixed-dungeon-c90q).
Rides the same nginx layout as rpd_vkplay_service.py (proxied at
/rpd/playerid/ on nyrds.net and ru.nyrds.net, secrets from the environment,
see rpd-playerid.service):

  GET  /rpd/playerid/ping      -> liveness probe for host selection
  POST /rpd/playerid/check     {id} -> entitlement token for a device code
                                  that an active subscriber sent to us in a
                                  DM ("binding")
  POST /rpd/playerid/verify    {token} -> re-validation used at game startup
                                  (signature + expiry + subscription still
                                  active; catches lapse)
  POST /rpd/playerid/grant    bearer RPD_PLAYERID_ADMIN_TOKEN, {code, level,
                                  days|permanent} -> a tier handed out by
                                  hand (a free follower, a tester); same
                                  slot as a coin payment, rides the snapshot
  POST /rpd/playerid/revoke   ...and its undo (manual grants only)

Flipped flow (vs the old derived-code design): the PLAYER sends THEIR device
code (RPD-XXXXX-XXXXX, shown in-game) to the blog DM. A poller reads the
inbox, and when a message carrying a code comes from an ACTIVE subscriber,
the code is bound to that subscriber (max 3 bindings per subscriber). The
code alone grants nothing - the binding requires an inbound message from the
paying account.

The snapshot comes from a poller (~6h) reading the owner-only
GET /v1/blog/nyrds/subscribers with the creator Bearer token; the inbox
poller runs every ~30min over GET /v1/dialog/ (owner token too; only the
last message of each dialog is scanned - if a code got buried under replies,
the player re-sends it as a fresh message).

Permanent tier (Mike ruling 2026-12-29): two payments make the supporter
tier permanent. Boosty exposes no payment history, so the primary counts
payments off the subscriber snapshot (table `tenure`): the first sighting of
an active subscriber is their first payment, every later observed charge
(nextPayTime moved forward) is another one, including the payment a
returning subscriber makes after a gap. A subscriber seen with only one
payment who then disappears has one payment, however long we wait. The count
travels to the peer inside the signed snapshot, and a permanent token
carries a `|p` marker in its signed payload, so it survives the
subscription going away.

Crypto (Mike 2026-12-29): a tier can also be bought with TON or Bitcoin to
the project's own address and claimed with a Player ID code - the service
verifies the transaction on a public chain API (see the crypto section).
/rpd/entitlements/crypto (page), /crypto/offer, /crypto/claim.

The subscriber read side is shape-tolerant and was only ever probed with an
empty list: the first real entry is logged once so the field names and the
status vocabulary can be checked against this code.
"""

import base64
import hashlib
import html
import hmac
import json
import os
import re
import sqlite3
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PORT = int(os.environ.get("RPD_PLAYERID_PORT", "8022"))
TOKEN_SECRET = os.environ.get("RPD_PLAYERID_TOKEN_SECRET", "")
DB_PATH = os.environ.get("RPD_PLAYERID_DB", "/opt/rpd-playerid/playerid.db")
STATE_PATH = os.environ.get("RPD_PLAYERID_STATE", "/opt/rpd-playerid/state.json")

# bootstrap pair; the live pair lives in the state file once refreshed
BOOSTY_ACCESS = os.environ.get("BOOSTY_ACCESS_TOKEN", "")
BOOSTY_REFRESH = os.environ.get("BOOSTY_REFRESH_TOKEN", "")

BLOG = "nyrds"
SNAPSHOT_POLL_INTERVAL_S = 6 * 3600
INBOX_POLL_INTERVAL_S = 30 * 60

# primary/peer model: exactly ONE host (the primary) holds the Boosty tokens
# and polls api.boosty.to - the refresh token rotates on every refresh, so two
# independent pollers would race and kill each other's session. The peer has
# no tokens and pulls the HMAC-signed snapshot (subscribers AND bindings)
# from the primary instead (RPD_PLAYERID_PEERS, comma-separated base urls).
PEERS = [p.rstrip("/") for p in os.environ.get("RPD_PLAYERID_PEERS", "").split(",") if p.strip()]

# Boosty subscription level id -> in-game donation level (WndDonate ladder)
LEVEL_MAP = {
    4185194: 1,  # Silver
    4185195: 2,  # Gold
    4185196: 3,  # Ruby
    4185197: 4,  # Royal
}

BIND_CAP = 3

# two payments -> the level is permanent
PAYMENTS_FOR_PERMANENT = 2
MONTH_S = 30 * 24 * 3600  # only to split a nextPayTime jump into payments
PERMANENT_TOKEN_S = 10 * 365 * 24 * 3600
# Non-active statuses that still describe a paid, not yet ended period (the
# subscriber switched off renewal but keeps access until nextPayTime). The
# real vocabulary is unverified - leave empty until the first logged entry
# shows what Boosty answers for that case; an unknown status is treated as
# "left now", which never banks an unfinished period.
PAID_THROUGH_STATUSES = set()

CODE_RE = re.compile(r"RPD[ -]?([A-Z0-9]{5})[ -]?([A-Z0-9]{5})")
# id of a crypto grant inside the token namespace
CRYPTO_PREFIX = "c"
SUB_ID_RE = re.compile(r"^" + CRYPTO_PREFIX + r"[0-9a-f]{24}$")
# the blog owner's Boosty user id: a dialog's last message may be OUR reply
# (authorId == this) - never parsed as a player's message
BLOG_OWNER_ID = 42180781
# manual grants API (POST /rpd/playerid/grant); unset = endpoint disabled
ADMIN_TOKEN = os.environ.get("RPD_PLAYERID_ADMIN_TOKEN", "")

if not TOKEN_SECRET:
    sys.stderr.write("rpd-entitlements: missing RPD_PLAYERID_TOKEN_SECRET\n")
    sys.exit(1)

_state_lock = threading.Lock()


def normalize_code(raw: str) -> str:
    return re.sub(r"[^A-Z0-9]", "", raw.strip().upper())


def load_state():
    try:
        with open(STATE_PATH, "r", encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return {}


def save_state(state):
    tmp = STATE_PATH + ".tmp"
    with open(tmp, "w", encoding="utf-8") as f:
        json.dump(state, f)
    os.replace(tmp, STATE_PATH)


_tokens = {"access": BOOSTY_ACCESS, "refresh": BOOSTY_REFRESH}
_boot = load_state()
if _boot.get("access"):
    _tokens = {"access": _boot["access"], "refresh": _boot.get("refresh", "")}

if not _tokens["access"] and not _tokens["refresh"]:
    sys.stderr.write(
        "rpd-entitlements: no BOOSTY_ACCESS_TOKEN/BOOSTY_REFRESH_TOKEN and no "
        "state file - pollers disabled, check will find no bindings\n"
    )


class BoostyAuthError(Exception):
    pass


def boosty_api(path, params=None):
    """GET https://api.boosty.to{path} with the current Bearer; on 401
    refresh once (persisting the rotated pair) and retry."""
    url = "https://api.boosty.to" + path
    if params:
        url += "?" + urllib.parse.urlencode(params)

    def fetch(token):
        req = urllib.request.Request(
            url, headers={"Authorization": "Bearer " + token,
                          "User-Agent": "rpd-playerid/1.0"}
        )
        with urllib.request.urlopen(req, timeout=20) as resp:
            return json.loads(resp.read().decode("utf-8"))

    try:
        return fetch(_tokens["access"])
    except urllib.error.HTTPError as exc:
        if exc.code != 401:
            raise
    refresh_session()
    return fetch(_tokens["access"])


def refresh_session():
    """Rotate the token pair; the new refresh token replaces the old one -
    persist it or the session dies with the next restart."""
    if not _tokens["refresh"]:
        raise BoostyAuthError("no refresh token")
    body = urllib.parse.urlencode({"refresh_token": _tokens["refresh"]}).encode()
    req = urllib.request.Request(
        "https://api.boosty.to/oauth/token/",
        data=body,
        headers={"Content-Type": "application/x-www-form-urlencoded",
                 "User-Agent": "rpd-playerid/1.0"},
    )
    with urllib.request.urlopen(req, timeout=20) as resp:
        data = json.loads(resp.read().decode("utf-8"))
    access = data.get("access_token")
    refresh = data.get("refresh_token")
    if not access or not refresh:
        raise BoostyAuthError("refresh response missing tokens")
    with _state_lock:
        _tokens["access"] = access
        _tokens["refresh"] = refresh
        save_state({"access": access, "refresh": refresh})
    sys.stderr.write("poller: session refreshed\n")


# --- subscriber snapshot -----------------------------------------------------

_subs = {}  # sub_id(str) -> {level:int, status:str, next_pay:int|0}
_subs_lock = threading.Lock()


def fetch_subscribers():
    subs = []
    offset = 0
    while True:
        data = boosty_api(
            f"/v1/blog/{BLOG}/subscribers",
            {"limit": 100, "offset": offset},
        )
        batch = data.get("data") or data.get("subscribers") or []
        subs.extend(batch)
        if len(batch) < 100:
            break
        offset += len(batch)
    return subs


def snapshot_update():
    subs = fetch_subscribers()
    fresh = {}
    for entry in subs:
        sub_id = str((entry.get("user") or {}).get("id") or entry.get("id") or "")
        if not sub_id:
            continue
        level = LEVEL_MAP.get(entry.get("levelId") or (entry.get("level") or {}).get("id"))
        if level is None:
            continue  # unknown tier: not part of the in-game ladder
        fresh[sub_id] = {
            "level": level,
            "status": entry.get("status") or "",
            "next_pay": _parse_time(entry.get("nextPayTime")),
        }
    if subs and not _sub_shape_logged[0]:
        _sub_shape_logged[0] = True
        sys.stderr.write("poller: subscriber shape, sample: %s\n"
                         % json.dumps(subs[0], default=str)[:800])
    with _subs_lock:
        _subs.clear()
        _subs.update(fresh)
    update_tenure(fresh, int(time.time()))
    refresh_crypto_subs()
    sys.stderr.write("poller: snapshot updated, %d subscriber(s)\n" % len(fresh))
    return len(fresh)


# --- subscription tenure (payments -> permanent tier) --------------------------

_sub_shape_logged = [False]
TENURE_COLUMNS = "sub_id, level, paid, next_pay, left_at, permanent"


def update_tenure(fresh, now):
    """Primary only: fold one snapshot into the `tenure` table. Every sub
    ever seen is re-evaluated, including ones that dropped out of the list -
    leaving never changes the payment count."""
    with _db_lock:
        rows = tenure_rows()
        for sub_id in set(rows) | set(fresh):
            entry = fresh.get(sub_id)
            listed = entry is not None
            active = listed and entry["status"] == "active"
            row = rows.get(sub_id)
            if row is None:
                if not listed:
                    continue
                # the first sighting of an active subscriber is a payment
                first = 1 if active and entry["next_pay"] else 0
                row = {"level": entry["level"], "paid": first,
                       "next_pay": entry["next_pay"] if first else 0,
                       "left_at": 0, "permanent": 0}
            paid = row["paid"]
            next_pay = row["next_pay"]
            left_at = row["left_at"]
            level = entry["level"] if listed else row["level"]

            if active:
                charge = entry["next_pay"]
                if charge and charge > next_pay:
                    if next_pay and not left_at:
                        # a renewal: one payment per month the charge covers
                        paid += max(1, int(round((charge - next_pay) / float(MONTH_S))))
                    else:
                        # first charge seen for this subscriber, or the payment
                        # a returning subscriber made after a gap
                        paid += 1
                left_at = 0
                if charge:
                    next_pay = charge
            elif listed and entry["status"] in PAID_THROUGH_STATUSES and next_pay and now < next_pay:
                pass  # switched off renewal, access runs to next_pay: wait
            else:
                if not left_at:
                    left_at = now  # first time seen away from the subscription

            permanent = 1 if row["permanent"] or paid >= PAYMENTS_FOR_PERMANENT else 0
            if permanent and not row["permanent"]:
                sys.stderr.write("tenure: sub %s earned a permanent tier "
                                 "(%d payment(s), level %d)\n" % (sub_id, paid, level))
            db().execute(
                "INSERT OR REPLACE INTO tenure (%s) VALUES (?, ?, ?, ?, ?, ?)"
                % TENURE_COLUMNS,
                (sub_id, level, paid, next_pay, left_at, permanent),
            )
        db().commit()


def tenure_rows():
    """{sub_id: row} under the db lock - caller must hold it."""
    cur = db().execute("SELECT %s FROM tenure" % TENURE_COLUMNS)
    cur.row_factory = sqlite3.Row
    return {row["sub_id"]: dict(row) for row in cur.fetchall()}


def permanent_levels():
    """{sub_id: level} of every permanent tier - rides the snapshot to the
    peer, which has no Boosty tokens and so never runs update_tenure."""
    with _db_lock:
        rows = db().execute(
            "SELECT sub_id, level FROM tenure WHERE permanent = 1"
        ).fetchall()
    return {sub_id: level for sub_id, level in rows}


def refresh_crypto_subs():
    """Fold the crypto grants into the subscriber snapshot: a grant is a
    subscriber that no Boosty poll knows about, so it is re-added after every
    snapshot update and after every claim. Travels to the peer inside it."""
    now = int(time.time())
    with _db_lock:
        rows = db().execute(
            "SELECT sub_id, level, next_pay, permanent FROM crypto_grants"
        ).fetchall()
    with _subs_lock:
        for sub_id in [k for k in _subs if k.startswith(CRYPTO_PREFIX)]:
            del _subs[sub_id]
        for sub_id, level, next_pay, permanent in rows:
            if permanent:
                _subs[sub_id] = {"level": level, "status": "active", "next_pay": next_pay}
            elif next_pay > now:
                _subs[sub_id] = {"level": level, "status": "active", "next_pay": next_pay}
            else:
                _subs[sub_id] = {"level": level, "status": "gone", "next_pay": next_pay}


def entitlement_for(sub_id):
    """(level, permanent, exp) for a subscriber, or None when nothing is
    owed: an active subscription always owes its level until its next
    charge; a permanent tier is owed whatever the subscription does."""
    with _subs_lock:
        entry = _subs.get(sub_id)
    active = entry is not None and entry["status"] == "active"
    with _db_lock:
        row = db().execute(
            "SELECT level, permanent FROM tenure WHERE sub_id = ?", (sub_id,)
        ).fetchone()
    if row is not None and row[1]:
        if active:
            return entry["level"], True, entry["next_pay"]
        return row[0], True, 0
    if not active:
        return None
    return entry["level"], False, entry["next_pay"]


def _parse_time(value):
    """Boosty mixes unix ts and ISO strings across endpoints - accept both."""
    if value is None:
        return 0
    if isinstance(value, (int, float)):
        return int(value)
    s = str(value)
    if s.isdigit():
        return int(s)
    try:
        import datetime
        return int(datetime.datetime.fromisoformat(s.replace("Z", "+00:00")).timestamp())
    except Exception:
        return 0


# --- inbox (DM-inbound code bindings) ---------------------------------------

_db = None
_db_lock = threading.Lock()
_shape_logged = [False]


def db():
    global _db
    if _db is None:
        _db = sqlite3.connect(DB_PATH, check_same_thread=False)
        _db.execute(
            "CREATE TABLE IF NOT EXISTS bindings ("
            "sub_id TEXT NOT NULL, code TEXT NOT NULL, added_at INTEGER NOT NULL,"
            "PRIMARY KEY (code))"
        )
        _db.execute(
            "CREATE TABLE IF NOT EXISTS cap_rejected ("
            "code TEXT NOT NULL, sub_id TEXT NOT NULL, added_at INTEGER NOT NULL,"
            "PRIMARY KEY (code))"
        )
        _db.execute(
            "CREATE TABLE IF NOT EXISTS handled_messages ("
            "dkey TEXT PRIMARY KEY, handled_at INTEGER NOT NULL)"
        )
        _db.execute(
            "CREATE TABLE IF NOT EXISTS tenure ("
            "sub_id TEXT PRIMARY KEY, level INTEGER NOT NULL, paid INTEGER NOT NULL,"
            "next_pay INTEGER NOT NULL, left_at INTEGER NOT NULL,"
            "permanent INTEGER NOT NULL DEFAULT 0)"
        )
        # Direct coin payments: one row per verified transaction, one
        # entitlement per Player ID code that paid (see the crypto section)
        _db.execute(
            "CREATE TABLE IF NOT EXISTS crypto_payments ("
            "txid TEXT PRIMARY KEY, sub_id TEXT NOT NULL, code TEXT NOT NULL,"
            "coin TEXT NOT NULL, level INTEGER NOT NULL, amount TEXT NOT NULL,"
            "paid_at INTEGER NOT NULL)"
        )
        _db.execute(
            "CREATE TABLE IF NOT EXISTS crypto_grants ("
            "sub_id TEXT PRIMARY KEY, code TEXT NOT NULL, level INTEGER NOT NULL,"
            "payments INTEGER NOT NULL, next_pay INTEGER NOT NULL,"
            "permanent INTEGER NOT NULL DEFAULT 0, manual INTEGER NOT NULL DEFAULT 0)"
        )
        cols = [row[1] for row in _db.execute("PRAGMA table_info(crypto_grants)")]
        if "manual" not in cols:
            _db.execute("ALTER TABLE crypto_grants ADD COLUMN manual INTEGER NOT NULL DEFAULT 0")
        # VK ID page -> GameCenter uid proven by GAS at bind time (vkplay)
        _db.execute(
            "CREATE TABLE IF NOT EXISTS vk_bindings ("
            "page_id TEXT PRIMARY KEY, gc_uid TEXT NOT NULL, bound_at INTEGER NOT NULL)"
        )
        _db.commit()
    return _db


def active_sub(sub_id: str):
    with _subs_lock:
        entry = _subs.get(sub_id)
    if entry is None or entry["status"] != "active":
        return None
    return entry


def bind_code(sub_id: str, code: str):
    """Bind a normalized code to a subscriber; returns 'bound', 'cap' or 'dup'."""
    code = normalize_code(code)
    if not code.startswith("RPD") or len(code) != 13:
        return "dup"  # not our shape - nothing to bind, nothing to report
    with _db_lock:
        row = db().execute("SELECT sub_id FROM bindings WHERE code = ?", (code,)).fetchone()
        if row is not None:
            return "dup"
        count = db().execute(
            "SELECT COUNT(*) FROM bindings WHERE sub_id = ?", (sub_id,)
        ).fetchone()[0]
        if count >= BIND_CAP:
            db().execute(
                "INSERT OR REPLACE INTO cap_rejected (code, sub_id, added_at) VALUES (?, ?, ?)",
                (code, sub_id, int(time.time())),
            )
            db().commit()
            return "cap"
        db().execute(
            "INSERT OR REPLACE INTO bindings (sub_id, code, added_at) VALUES (?, ?, ?)",
            (sub_id, code, int(time.time())),
        )
        db().commit()
    sys.stderr.write("inbox: bound %s -> sub %s\n" % (code, sub_id))
    return "bound"


def drop_binding(sub_id: str, code: str = None):
    """Remove a binding owned by sub_id: the specific code, or the oldest
    one when code is None (the DM 'unbind' command). Returns the dropped
    code or None when there was nothing to drop."""
    with _db_lock:
        if code is not None:
            code = normalize_code(code)
            row = db().execute(
                "SELECT code FROM bindings WHERE code = ? AND sub_id = ?",
                (code, sub_id),
            ).fetchone()
            if row is None:
                return None
            db().execute("DELETE FROM bindings WHERE code = ?", (row[0],))
            db().execute("DELETE FROM cap_rejected WHERE code = ?", (row[0],))
            db().commit()
            sys.stderr.write("inbox: unbound %s (sub %s)\n" % (row[0], sub_id))
            return row[0]
        row = db().execute(
            "SELECT code FROM bindings WHERE sub_id = ? ORDER BY added_at ASC LIMIT 1",
            (sub_id,),
        ).fetchone()
        if row is None:
            return None
        db().execute("DELETE FROM bindings WHERE code = ?", (row[0],))
        db().execute("DELETE FROM cap_rejected WHERE code = ?", (row[0],))
        db().commit()
    sys.stderr.write("inbox: unbound oldest %s (sub %s)\n" % (row[0], sub_id))
    return row[0]


def reply_dialog(reply_target: str, text: str):
    """Best-effort DM back to the sender. The write shape is the one the
    Boosty web client sends (live-captured 2027-01-01): form-encoded
    data=[{type:text, content:"[\"text\", \"unstyled\", []]"}, {BLOCK_END}]
    (content is the JSON-encoded DraftJS fragment, a string) plus
    teaser_data=[]; a plain text field, or content as an array, is a 400.
    Refreshes the session once on 401 like the GET path."""
    body = urllib.parse.urlencode({
        "data": json.dumps([
            {"type": "text", "content": json.dumps([text, "unstyled", []]), "modificator": ""},
            {"type": "text", "content": "", "modificator": "BLOCK_END"},
        ]),
        "teaser_data": "[]",
    }).encode()
    for attempt in (0, 1):
        req = urllib.request.Request(
            f"https://api.boosty.to/v1/dialog/{reply_target}/message",
            data=body,
            headers={"Authorization": "Bearer " + _tokens["access"],
                     "Content-Type": "application/x-www-form-urlencoded",
                     "User-Agent": "rpd-playerid/1.0"},
        )
        try:
            with urllib.request.urlopen(req, timeout=20) as resp:
                if resp.status < 300:
                    return True
        except urllib.error.HTTPError as exc:
            if exc.code != 401 or attempt == 1:
                sys.stderr.write("inbox: reply to %s failed: HTTP %d\n" % (reply_target, exc.code))
                return False
        except Exception as exc:
            sys.stderr.write("inbox: reply to %s failed: %r\n" % (reply_target, exc))
            return False
        try:
            refresh_session()
        except Exception as exc:
            sys.stderr.write("inbox: reply refresh failed: %r\n" % (exc,))
            return False
    return False


UNBIND_RE = re.compile(r"\bunbind\b", re.IGNORECASE)


def handle_dialog_text(sub_id: str, text: str, reply, mark_handled):
    """Act on one DM from an active subscriber. Codes bind silently; the
    explicit 'unbind' command drops the named code (or the oldest binding);
    a bare code NEVER unbinds (a confused re-send must not unlink a working
    device). Anything that replied is deduped via mark_handled so the 30-min
    re-scan never double-acts."""
    codes = [m.group(0) for m in CODE_RE.finditer(text.upper())]

    if UNBIND_RE.search(text):
        if codes:
            code = normalize_code(codes[0])
            dropped = drop_binding(sub_id, code)
            if dropped is not None:
                with _db_lock:
                    left = db().execute(
                        "SELECT COUNT(*) FROM bindings WHERE sub_id = ?", (sub_id,)
                    ).fetchone()[0]
                reply("Unlinked %s. Linked devices now: %d of %d. "
                      "To link it again, send its code in a new message."
                      % (fmt_code(dropped), left, BIND_CAP))
                mark_handled()
                return
            # a code that was just cap-rejected: "unbind THIS" means make room
            # for it - drop the oldest and bind it on the spot
            with _db_lock:
                rej = db().execute(
                    "SELECT 1 FROM cap_rejected WHERE code = ? AND sub_id = ?",
                    (code, sub_id),
                ).fetchone()
            if rej:
                dropped = drop_binding(sub_id)
                result = bind_code(sub_id, code)
                if dropped is not None and result == "bound":
                    reply("Unlinked the oldest device and linked %s instead. "
                          "In the game, tap Check." % fmt_code(code))
                elif result == "bound":
                    reply("Linked %s. In the game, tap Check." % fmt_code(code))
                else:
                    reply("Could not link %s - send just the code in a new "
                          "message and try Check in the game." % fmt_code(code))
                mark_handled()
                return
            reply("That code is not among your linked devices. "
                  "Send just 'unbind' to unlink the oldest one.")
            mark_handled()
            return

        dropped = drop_binding(sub_id)
        if dropped is None:
            reply("No linked devices found for your subscription.")
        else:
            with _db_lock:
                left = db().execute(
                    "SELECT COUNT(*) FROM bindings WHERE sub_id = ?", (sub_id,)
                ).fetchone()[0]
            reply("Unlinked the oldest device (%s). Linked devices now: %d of %d."
                  % (fmt_code(dropped), left, BIND_CAP))
        mark_handled()
        return

    for code in codes:
        result = bind_code(sub_id, code)
        if result == "cap":
            reply("Three devices are already linked to your subscription. "
                  "Send the word 'unbind' to unlink the oldest one, then "
                  "resend this code in a new message.")
            mark_handled()
            return


def fmt_code(normalized: str) -> str:
    """RPDABCDEFGHJK -> RPD-ABCDE-FGHJK for the reply text."""
    return "%s-%s-%s" % (normalized[0:3], normalized[3:8], normalized[8:13])


def dialog_text(last: dict) -> str:
    """The text of a dialog's last message. Live shape (2027-01-01): the API
    has no top-level text field - the message body is lastMessage.data, a
    list of blocks whose text blocks carry content as a JSON-encoded
    DraftJS raw fragment ["<text>", "unstyled", []]."""
    blocks = last.get("data")
    if isinstance(blocks, list):
        parts = []
        for block in blocks:
            if not isinstance(block, dict) or block.get("type") != "text":
                continue
            content = block.get("content")
            try:
                content = json.loads(content)[0]
            except Exception:
                pass
            if isinstance(content, str) and content:
                parts.append(content)
        return " ".join(parts)
    for key in ("content", "text", "message", "body"):
        value = last.get(key)
        if isinstance(value, str) and value:
            return value
    return ""


def msg_key(sub_id: str, last: dict, text: str) -> str:
    """Dedup key for a handled message: falls back to the text hash when the
    record carries no id/timestamp (same text from one sub then stays handled;
    the deploy-time probe can upgrade this to real message ids)."""
    uid = last.get("id") or last.get("createdAt") or last.get("created_at") or ""
    raw = f"{sub_id}|{uid}|{text}"
    return hashlib.sha256(raw.encode("utf-8")).hexdigest()


def scan_dialogs():
    """Read the inbox; act on last messages of active subscribers (bind codes,
    'unbind' command). Shape-tolerant: the dialog API read side was never
    live-verified - log one raw sample if nothing matches the expected
    fields, fix at deploy time."""
    dialogs = []
    offset = 0
    while True:
        data = boosty_api("/v1/dialog/", {"limit": 50, "offset": offset})
        batch = data.get("data") or data.get("dialogs") or []
        dialogs.extend(batch)
        if len(batch) < 50:
            break
        offset += len(batch)

    saw_message_field = False
    for d in dialogs:
        text = dialog_text(d.get("lastMessage") or d.get("last_message") or {})
        saw_message_field = saw_message_field or bool(text)
        sender = d.get("chatmate") or d.get("user") or {}
        sub_id = str(sender.get("id") or "")
        reply_target = str(d.get("id") or "")
        last = d.get("lastMessage") or d.get("last_message") or {}
        if not text:
            continue
        if str(last.get("authorId") or "") == str(BLOG_OWNER_ID):
            continue  # our own reply is the last message - nothing to parse
        if not sub_id or not reply_target:
            continue
        if active_sub(sub_id) is None:
            continue  # only active subscribers may bind or unbind
        key = msg_key(sub_id, last, text)
        with _db_lock:
            seen = db().execute(
                "SELECT 1 FROM handled_messages WHERE dkey = ?", (key,)
            ).fetchone()
        if seen:
            continue
        handled = [False]

        def mark_handled():
            handled[0] = True

        def reply(message):
            if reply_dialog(reply_target, message):
                handled[0] = True

        handle_dialog_text(sub_id, text, reply, mark_handled)
        if handled[0]:
            with _db_lock:
                db().execute(
                    "INSERT OR REPLACE INTO handled_messages (dkey, handled_at) VALUES (?, ?)",
                    (key, int(time.time())),
                )
                db().commit()

    if not saw_message_field and dialogs and not _shape_logged[0]:
        _shape_logged[0] = True
        sample = json.dumps(dialogs[0])[:600]
        sys.stderr.write("inbox: unexpected dialog shape, sample: %s\n" % sample)


def inbox_poller():
    while True:
        if _tokens["access"] or _tokens["refresh"]:
            try:
                scan_dialogs()
            except Exception as exc:
                sys.stderr.write("inbox: failed: %r\n" % (exc,))
        time.sleep(INBOX_POLL_INTERVAL_S)


# --- codes and tokens --------------------------------------------------------

def mint_token(sub_id: str, exp: int, permanent: bool = False) -> str:
    # the permanent marker is INSIDE the signed payload: a time-boxed token
    # can never be upgraded into a permanent one
    payload = f"v1.b{sub_id}|{exp}" + ("|p" if permanent else "")
    sig = base64.urlsafe_b64encode(
        hmac.new(TOKEN_SECRET.encode("utf-8"), payload.encode("utf-8"), hashlib.sha256).digest()
    ).rstrip(b"=").decode("ascii")
    return f"v1.b{sub_id}.{exp}.{sig}"


def check_token(token: str):
    """Returns (sub_id, exp, level, permanent) or None. parts[1] keeps the
    b-prefix so a VK Play token can never pass this check (and vice versa:
    their parser requires an all-digit id); a crypto grant id carries a
    leading "c", which is not all-digit either. A permanent token is honoured
    only while the subscription is still entitled to a permanent tier."""
    parts = token.split(".")
    if len(parts) != 4 or parts[0] != "v1":
        return None
    sub = parts[1]
    exp_s = parts[2]
    sig = parts[3]
    # "b" + Boosty subscriber id (digits), or "b" + a crypto grant id
    # ("c" + 24 hex) - anything else, a VK Play token included, is refused
    if not sub.startswith("b") or not (sub[1:].isdigit() or SUB_ID_RE.match(sub[1:])):
        return None
    if not exp_s.isdigit():
        return None
    exp = int(exp_s)
    if exp < int(time.time()):
        return None
    sub_id = sub[1:]
    for permanent in (False, True):
        payload = f"v1.b{sub_id}|{exp}" + ("|p" if permanent else "")
        expect = base64.urlsafe_b64encode(
            hmac.new(TOKEN_SECRET.encode("utf-8"), payload.encode("utf-8"), hashlib.sha256).digest()
        ).rstrip(b"=").decode("ascii")
        if hmac.compare_digest(sig, expect):
            break
    else:
        return None
    entitled = entitlement_for(sub_id)
    if entitled is None or entitled[1] != permanent:
        return None
    return sub_id, exp, entitled[0], permanent


def binding_for(code: str):
    """(sub_id, level, permanent, exp) for a bound code whose subscriber is
    still owed a tier, or ('cap', None, False, 0) if the code was seen but
    rejected by the binding cap."""
    code = normalize_code(code)
    with _db_lock:
        row = db().execute("SELECT sub_id FROM bindings WHERE code = ?", (code,)).fetchone()
    if row is not None:
        entitled = entitlement_for(row[0])
        if entitled is not None:
            level, permanent, exp = entitled
            return row[0], level, permanent, exp
    with _db_lock:
        row = db().execute("SELECT sub_id FROM cap_rejected WHERE code = ?", (code,)).fetchone()
    if row is not None:
        return "cap", None, False, 0
    return None, None, False, 0


# --- peer snapshot propagation ----------------------------------------------

def snap_sig(ts: int) -> str:
    return base64.urlsafe_b64encode(
        hmac.new(TOKEN_SECRET.encode("utf-8"), f"snap|{ts}".encode("utf-8"), hashlib.sha256).digest()
    ).rstrip(b"=").decode("ascii")


def http_get(url: str, timeout: float = 15.0):
    req = urllib.request.Request(url, headers={"User-Agent": "rpd-playerid/1.0"})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


def snapshot_dict():
    with _subs_lock:
        return dict(_subs)


def bindings_dict():
    with _db_lock:
        rows = db().execute("SELECT code, sub_id FROM bindings").fetchall()
    return {code: sub_id for code, sub_id in rows}


def crypto_grants_dict():
    with _db_lock:
        rows = db().execute(
            "SELECT sub_id, level, next_pay, permanent, manual FROM crypto_grants").fetchall()
    return {sid: [level, next_pay, permanent, manual] for sid, level, next_pay, permanent, manual in rows}


def sync_crypto_grants(rows: dict):
    """Peer side: make the local crypto_grants table the primary's. The
    snapshot's c-prefixed subscribers are dropped by refresh_crypto_subs()
    unless the local table knows them, and the peer never writes grants
    itself. Caller holds the db lock and commits."""
    db().execute("DELETE FROM crypto_grants")
    for sub_id, (level, next_pay, permanent, manual) in rows.items():
        db().execute(
            "INSERT OR REPLACE INTO crypto_grants (sub_id, code, level, payments, next_pay, permanent, manual) "
            "VALUES (?, ?, ?, 1, ?, ?, ?)",
            (str(sub_id), "", int(level), int(next_pay), int(permanent), int(manual)))


def pull_peer_snapshot():
    for peer in PEERS:
        try:
            ts = int(time.time())
            data = http_get(f"{peer}/rpd/playerid/snapshot?ts={ts}&sig={urllib.parse.quote(snap_sig(ts))}")
            if not data.get("ok") or not isinstance(data.get("subs"), dict):
                continue
            if abs(int(data.get("ts", 0)) - int(time.time())) > 600:
                continue
            fresh = {}
            for sub_id, entry in data["subs"].items():
                fresh[str(sub_id)] = {
                    "level": int(entry["level"]),
                    "status": str(entry["status"]),
                    "next_pay": int(entry["next_pay"]),
                }
            # grants first, then fold: refresh_crypto_subs rebuilds the
            # c-prefixed entries from the local table
            with _db_lock, _subs_lock:
                _subs.clear()
                _subs.update(fresh)
                if isinstance(data.get("crypto"), dict):
                    sync_crypto_grants(data["crypto"])
                db().commit()
            refresh_crypto_subs()
            with _db_lock:
                for code, sub_id in (data.get("binds") or {}).items():
                    db().execute(
                        "INSERT OR IGNORE INTO bindings (sub_id, code, added_at) VALUES (?, ?, ?)",
                        (str(sub_id), str(code), int(time.time())),
                    )
                # the primary's lists are the whole truth: a revoked manual
                # grant took its binding with it and must not stay permanent
                # here through the row an earlier pull planted
                if isinstance(data.get("binds"), dict):
                    bind_codes = list(data["binds"])
                    db().execute("DELETE FROM bindings" + (
                        " WHERE code NOT IN (%s)" % ",".join("?" * len(bind_codes)) if bind_codes else ""),
                        bind_codes)
                perm = data.get("perm") or {}
                apply_peer_permanence(perm)
                perm_ids = list(perm)
                db().execute("DELETE FROM tenure WHERE sub_id LIKE ?" + (
                    " AND sub_id NOT IN (%s)" % ",".join("?" * len(perm_ids)) if perm_ids else ""),
                    [CRYPTO_PREFIX + "%"] + perm_ids)
                db().commit()
            sys.stderr.write("poller: snapshot pulled from %s (%d subscriber(s))\n" % (peer, len(fresh)))
            return True
        except Exception as exc:
            sys.stderr.write("poller: peer %s failed: %r\n" % (peer, exc))
    return False


def apply_peer_permanence(perm):
    """Peer side of permanent_levels(): the primary's verdicts are the only
    tenure the peer keeps. Caller holds the db lock and commits."""
    for sub_id, level in perm.items():
        db().execute(
            "INSERT OR REPLACE INTO tenure (sub_id, level, paid, next_pay, left_at, permanent) "
            "VALUES (?, ?, ?, 0, 0, 1)",
            (str(sub_id), int(level), PAYMENTS_FOR_PERMANENT),
        )


def poller():
    while True:
        if _tokens["access"] or _tokens["refresh"]:
            try:
                snapshot_update()
            except Exception as exc:
                sys.stderr.write("poller: failed: %r\n" % (exc,))
        elif PEERS:
            pull_peer_snapshot()
        time.sleep(SNAPSHOT_POLL_INTERVAL_S)


# ==================== VK Play PC owners: ad-free entitlement =================
# (formerly rpd_vkplay_service.py, same endpoints under /rpd/vkplay/)

VK_PORT = int(os.environ.get("RPD_VKPLAY_PORT", "8021"))
CLIENT_ID = os.environ.get("VKID_CLIENT_ID", "")
CLIENT_SECRET = os.environ.get("VKID_CLIENT_SECRET", "")
VKPLAY_GMRID = os.environ.get("VKPLAY_GMRID", "42406")
VKPLAY_API_SECRET = os.environ.get("VKPLAY_API_SECRET", "")
VK_TOKEN_SECRET = os.environ.get("RPD_VKPLAY_TOKEN_SECRET", "")
TOKEN_TTL_DAYS = int(os.environ.get("RPD_VKPLAY_TOKEN_TTL_DAYS", "36500"))
GAME_PLATFORM_APPID = 2038660  # VK Play platform app id of Remixed Pixel Dungeon

REDIRECT_PATH = "/rpd/vkplay/cb"

# nonce -> (token, expiry); in-memory, single-use, short-lived. The game polls
# /rpd/vkplay/poll with its nonce right after completing the OAuth consent.
# Losing these on restart only means the player taps the button again.
PENDING_GRANTS = {}
PENDING_TTL = 900

def bind_page(page_id: str, gc_uid: str):
    db().execute(
        "INSERT INTO vk_bindings (page_id, gc_uid, bound_at) VALUES (?, ?, ?) "
        "ON CONFLICT(page_id) DO UPDATE SET gc_uid=excluded.gc_uid, bound_at=excluded.bound_at",
        (page_id, gc_uid, int(time.time())),
    )
    db().commit()


def get_binding(page_id: str):
    row = db().execute(
        "SELECT gc_uid FROM vk_bindings WHERE page_id = ?", (page_id,)
    ).fetchone()
    return row[0] if row else None


# nonce -> (gc_uid, expiry); created by /rpd/vkplay/desktop_link after the GAS
# ticket check succeeds, consumed by the OAuth callback.
PENDING_LINKS = {}


def gas_validate(gc_uid: str, otp: str, ip: str):
    """Validate a GameCenter auth ticket (auth forwarding argv) via GAS.

    Returns (ok, errcode_name). status ok == the user is registered AND, for
    P2P games, has paid (gas_no_payment otherwise).
    """
    params = {
        "uid": gc_uid,
        "hash": otp,
        "ip": ip,
        "appid": VKPLAY_GMRID,
    }
    sign_src = "".join(f"{k}={params[k]}" for k in sorted(params)) + VKPLAY_API_SECRET
    sign = hashlib.md5(sign_src.encode("utf-8")).hexdigest()
    url = (
        f"https://vkplay.ru/app/{VKPLAY_GMRID}/gas?"
        + urllib.parse.urlencode({"uid": gc_uid, "hash": otp, "ip": ip, "sign": sign})
    )
    data = http_get(url)
    if data.get("status") == "ok":
        return True, None
    return False, data.get("errmsg", "unknown")


def store_grant(nonce: bytes, token: str):
    PENDING_GRANTS[nonce] = (token, int(time.time()) + PENDING_TTL)


def take_grant(nonce: bytes):
    entry = PENDING_GRANTS.pop(nonce, None)
    if entry is None:
        return None
    token, expiry = entry
    if expiry < int(time.time()):
        return None
    return token

def b64url(data: bytes) -> str:
    return base64.urlsafe_b64encode(data).rstrip(b"=").decode("ascii")


def b64url_decode(text: str) -> bytes:
    pad = "=" * (-len(text) % 4)
    return base64.urlsafe_b64decode(text + pad)




def http_post_form(url: str, fields: dict, timeout: float = 15.0):
    body = urllib.parse.urlencode(fields).encode("utf-8")
    req = urllib.request.Request(
        url,
        data=body,
        headers={
            "Content-Type": "application/x-www-form-urlencoded",
            "User-Agent": "rpd-vkplay/1.0",
        },
    )
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


def ownership_key() -> str:
    digest = hashlib.sha256(VKPLAY_API_SECRET.encode("utf-8")).hexdigest()
    return f"{VKPLAY_GMRID}:{digest}"


def owns_game(vk_id: str) -> bool:
    url = (
        "https://api.vkplay.ru/steam/ISteamUser/GetPublisherAppOwnership/v3/"
        + "?key="
        + urllib.parse.quote(ownership_key())
        + "&steamid="
        + urllib.parse.quote(vk_id)
    )
    data = http_get(url)
    apps = (data.get("appownership") or {}).get("apps") or []
    return any(
        app.get("appid") == GAME_PLATFORM_APPID and app.get("ownsapp") for app in apps
    )


def vk_mint_token(vk_id: str, exp: int) -> str:
    payload = f"v1|{vk_id}|{exp}"
    sig = b64url(hmac.new(VK_TOKEN_SECRET.encode("utf-8"), payload.encode("utf-8"), hashlib.sha256).digest())
    return f"v1.{vk_id}.{exp}.{sig}"


def vk_check_token(token: str):
    """Returns vk_id or None."""
    parts = token.split(".")
    if len(parts) != 4 or parts[0] != "v1":
        return None
    _, vk_id, exp_s, sig = parts
    if not vk_id.isdigit() or not exp_s.isdigit():
        return None
    exp = int(exp_s)
    if exp < int(time.time()):
        return None
    payload = f"v1|{vk_id}|{exp}"
    expect = b64url(
        hmac.new(VK_TOKEN_SECRET.encode("utf-8"), payload.encode("utf-8"), hashlib.sha256).digest()
    )
    if not hmac.compare_digest(sig, expect):
        return None
    return vk_id


def exchange_code(code: str, verifier: str, redirect_uri: str):
    """Returns the VK ID user id from the token exchange response."""
    data = http_post_form(
        "https://id.vk.ru/oauth2/auth",
        {
            "grant_type": "authorization_code",
            "code": code,
            "client_id": CLIENT_ID,
            "client_secret": CLIENT_SECRET,
            "code_verifier": verifier,
            "redirect_uri": redirect_uri,
        },
    )
    sys.stderr.write(
        "cb: exchange keys=%s id_token_claims=%s\n"
        % (
            sorted(data.keys()),
            sorted(json.loads(b64url_decode(data["id_token"].split(".")[1])).keys())
            if data.get("id_token", "").count(".") == 2
            else "no id_token",
        )
    )
    if data.get("user_id"):
        return str(data["user_id"])
    id_token = data.get("id_token", "")
    if id_token.count(".") == 2:
        payload = json.loads(b64url_decode(id_token.split(".")[1]))
        sub = payload.get("sub")
        if sub:
            return str(sub)
    raise ValueError("no user id in VK ID token response")


PAGE = """<!DOCTYPE html>
<html lang="ru"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Remixed Dungeon</title>
<style>
body {{ font-family: sans-serif; background: #1d1d21; color: #ddd; text-align: center; padding: 2em; }}
.hidden {{ display: none; }}
</style></head><body>
<h3>{title}</h3>
<p>{status}</p>
<div class="{token_hidden}">
  <p>{hint}</p>
</div>
</body></html>"""


def render_page(lang_ok: bool, title: str, status: str, granted: bool = False):
    # The token never travels through this page: the game polls for it.
    # No rpd:// handler exists on any platform, so the page must not offer
    # a deep link or a code to copy.
    ru = lang_ok
    ctx = {
        "title": title,
        "status": status,
        "token_hidden": "" if granted else "hidden",
        "hint": (
            "Можно закрыть эту вкладку и вернуться в окно игры."
            if ru
            else "You can close this tab and return to the game window."
        ),
    }
    return PAGE.format(**ctx).encode("utf-8")


# ==================== Crypto: a tier bought with coins =======================
# A player who cannot subscribe pays a tier price in TON or Bitcoin to the
# project's own address and claims the transaction with their Player ID code.
# The chain itself is the proof: the service looks the transaction up on a
# public API and checks destination, amount and (Bitcoin) confirmations.
# A verified payment buys CRYPTO_DAYS of the tier; the second payment from
# the same code makes the tier permanent, like two Boosty payments.
# Claims are served by the primary; the peer forwards to it.

# same ladder as RuStore and Boosty (rubles)
TIER_RUB = {1: 99, 2: 249, 3: 499, 4: 4999}
CRYPTO_DAYS = 30 * 24 * 3600
# the donation addresses the game already shows (WndCryptoDonate); override
# with RPD_CRYPTO_ADDRESSES='{"ton":"UQ...","btc":"bc1..."}'
CRYPTO_ADDRESSES = {"ton": "UQC_1_qbAvjUBXJtlvkkuXYpzlSE1qNrgSr3P_PTNl--hYss",
                    "btc": "bc1qzhg2x9fx79tgtryd4x6wk0fdurfkqgdjrlxal7"}
try:
    CRYPTO_ADDRESSES.update(json.loads(os.environ.get("RPD_CRYPTO_ADDRESSES", "{}") or "{}"))
except ValueError:
    sys.stderr.write("rpd-entitlements: bad RPD_CRYPTO_ADDRESSES json, using defaults\n")
# a payment counts when it reaches this share of the current conversion - the
# player paid at the rate shown minutes ago, not at the rate of this second
CRYPTO_RATE_TOLERANCE = 0.9
# smallest units: TON is nanoton, Bitcoin is satoshi
COIN_UNITS = {"ton": 10 ** 9, "btc": 10 ** 8}
COIN_TXID_RE = {"ton": re.compile(r"^[0-9a-fA-F]{64}$"), "btc": re.compile(r"^[0-9a-fA-F]{64}$")}
BTC_CONFIRMATIONS = 1

_fx_cache = {"at": 0.0, "rates": {}}
_ton_raw_cache = {}


def crypto_get(url: str, timeout: float = 15.0):
    """Chain/explorer read; raises for a non-2xx like urllib does."""
    req = urllib.request.Request(url, headers={"User-Agent": "rpd-entitlements/1.0"})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


def fx_rates():
    """{"rub_per_ton": x, "rub_per_btc": y}, refreshed every 10 minutes. RUB
    comes from tonapi's own quote, Bitcoin is priced in USD by mempool.space
    and converted through the same quote."""
    now = time.time()
    if _fx_cache["rates"] and now - _fx_cache["at"] < 600:
        return _fx_cache["rates"]
    ton = crypto_get("https://tonapi.io/v2/rates?tokens=ton&currencies=usd,rub")
    prices = ton["rates"]["TON"]["prices"]
    rub_per_usd = float(prices["RUB"]) / float(prices["USD"])
    btc_usd = float(crypto_get("https://mempool.space/api/v1/prices")["USD"])
    rates = {"rub_per_ton": float(prices["RUB"]), "rub_per_btc": btc_usd * rub_per_usd}
    _fx_cache.update({"at": now, "rates": rates})
    return rates


def coin_amount(coin: str, level: int):
    """(float amount, smallest-unit amount) for a tier in a coin."""
    rates = fx_rates()
    unit = COIN_UNITS[coin]
    amount = TIER_RUB[level] / rates["rub_per_" + coin]
    units = int(amount * unit) + 1  # round up to the next smallest unit
    return units / float(unit), units


def crypto_sub_id(code: str):
    return CRYPTO_PREFIX + hashlib.sha256(normalize_code(code).encode("utf-8")).hexdigest()[:24]


def ton_raw_address(address: str):
    """tonapi reports message destinations in the raw 0:<hex> form; our
    address is the user-friendly one. The mapping is cached for an hour."""
    now = time.time()
    hit = _ton_raw_cache.get(address)
    if hit and now - hit[0] < 3600:
        return hit[1]
    raw = crypto_get("https://tonapi.io/v2/accounts/" + urllib.parse.quote(address, safe=""))["address"]
    _ton_raw_cache[address] = (now, raw)
    return raw


_crypto_shape_logged = [False]


def _log_tx_shape(coin: str, tx: dict):
    if not _crypto_shape_logged[0]:
        _crypto_shape_logged[0] = True
        sys.stderr.write("crypto: first %s transaction shape, sample: %s\n"
                         % (coin, json.dumps(tx, default=str)[:800]))


def verify_ton(txid: str, min_units: int):
    """('granted', units, time) | ('pending', 0, 0) | reason. A wallet shows
    the sender-side transaction, so the payment is accepted on either side of
    the same message: out_msgs of the sender's record or in_msgs of ours."""
    try:
        tx = crypto_get("https://tonapi.io/v2/blockchain/transactions/" + txid.lower())
    except urllib.error.HTTPError as exc:
        if exc.code == 404:
            return "not_found", 0, 0
        raise
    _log_tx_shape("ton", tx)
    if tx.get("in_progress"):
        return "pending", 0, 0
    dest = ton_raw_address(CRYPTO_ADDRESSES["ton"])
    paid = 0
    for msg in (tx.get("out_msgs") or []) + (tx.get("in_msgs") or []):
        to = (msg.get("destination") or {}).get("address") or ""
        if to != dest:
            continue
        paid += int(((msg.get("value") or {}).get("value")) or 0)
    if paid < min_units:
        return "underpaid" if paid else "bad_destination", paid, int(tx.get("utime") or 0)
    return "granted", paid, int(tx.get("utime") or 0)


def verify_btc(txid: str, min_units: int):
    """('granted', sats, time) | ('pending', 0, 0) | reason. Needs
    BTC_CONFIRMATIONS blocks on top of the transaction."""
    try:
        tx = crypto_get("https://mempool.space/api/tx/" + txid.lower())
    except urllib.error.HTTPError as exc:
        if exc.code == 404:
            return "not_found", 0, 0
        raise
    _log_tx_shape("btc", tx)
    status = tx.get("status") or {}
    if not status.get("confirmed"):
        return "pending", 0, 0
    height = int(status.get("block_height") or 0)
    tip = int(crypto_get("https://mempool.space/api/blocks/tip/height"))
    if tip - height + 1 < BTC_CONFIRMATIONS:
        return "pending", 0, 0
    dest = CRYPTO_ADDRESSES["btc"]
    paid = sum(int(v.get("value") or 0) for v in (tx.get("vout") or [])
               if v.get("scriptpubkey_address") == dest)
    if paid < min_units:
        return "underpaid" if paid else "bad_destination", paid, int(status.get("block_time") or 0)
    return "granted", paid, int(status.get("block_time") or 0)


def is_primary():
    """The primary holds the Boosty tokens and has no peer; a host with
    PEERS configured is the peer."""
    return not PEERS


def forward_to_primary(path: str, body: dict, headers: dict = None):
    data = json.dumps(body).encode("utf-8")
    hdrs = {"Content-Type": "application/json",
            "User-Agent": "rpd-entitlements/1.0"}
    hdrs.update(headers or {})
    req = urllib.request.Request(PEERS[0] + path, data=data, headers=hdrs)
    try:
        resp = urllib.request.urlopen(req, timeout=30)
    except urllib.error.HTTPError as err:
        # the primary's own verdict (409 not_found, 400 bad_params...) is the
        # answer, not a failure to reach it
        resp = err
    with resp:
        return resp.status, json.loads(resp.read().decode("utf-8"))


def crypto_offer(code_raw: str, coin: str, level: int):
    code = normalize_code(code_raw)
    if not code.startswith("RPD") or len(code) != 13 or coin not in CRYPTO_ADDRESSES or level not in TIER_RUB:
        return 400, {"ok": False, "error": "bad_params"}
    amount, units = coin_amount(coin, level)
    return 200, {"ok": True, "code": code, "coin": coin, "level": level,
                 "address": CRYPTO_ADDRESSES[coin], "amount": amount, "units": units,
                 "min_units": int(units * CRYPTO_RATE_TOLERANCE),
                 "tier_rub": TIER_RUB[level], "days": CRYPTO_DAYS // 24 // 3600}


def crypto_claim(code_raw: str, coin: str, txid: str, level: int):
    """Verify one claimed transaction and extend (or start) the grant of the
    claiming code. A transaction is used once; re-claiming it with the same
    code just reports the current state."""
    code = normalize_code(code_raw)
    txid = (txid or "").strip()
    if (not code.startswith("RPD") or len(code) != 13 or coin not in CRYPTO_ADDRESSES
            or level not in TIER_RUB or not COIN_TXID_RE[coin].match(txid)):
        return 400, {"ok": False, "error": "bad_params"}
    sub_id = crypto_sub_id(code)
    with _db_lock:
        row = db().execute(
            "SELECT code, coin, level FROM crypto_payments WHERE txid = ?", (txid.lower(),)
        ).fetchone()
    if row is not None:
        if row[0] == code:
            return 200, crypto_state(code, sub_id)
        return 409, {"ok": False, "error": "already_used"}

    _, units = coin_amount(coin, level)
    min_units = int(units * CRYPTO_RATE_TOLERANCE)
    status, paid, tx_time = {"ton": verify_ton, "btc": verify_btc}[coin](txid, min_units)
    result = {"ok": status == "granted", "status": status, "coin": coin, "level": level}
    if status != "granted":
        if status in ("underpaid", "bad_destination"):
            result["paid_units"] = paid
            result["min_units"] = min_units
        return 200 if status == "pending" else 409, result

    now = int(time.time())
    paid_at = max(tx_time, 0) or now
    with _db_lock:
        grant = db().execute(
            "SELECT level, payments, next_pay, permanent FROM crypto_grants WHERE sub_id = ?",
            (sub_id,)).fetchone()
        if grant is None:
            level_, payments, next_pay, permanent = level, 1, now + CRYPTO_DAYS, 0
        else:
            payments = int(grant[1]) + 1
            level_ = level
            # a renewal extends the running term, a late payment starts a new one
            start = max(now, int(grant[2]))
            next_pay = start + CRYPTO_DAYS
            permanent = 1 if grant[3] or payments >= PAYMENTS_FOR_PERMANENT else 0
        db().execute(
            "INSERT INTO crypto_payments (txid, sub_id, code, coin, level, amount, paid_at) "
            "VALUES (?, ?, ?, ?, ?, ?, ?)",
            (txid.lower(), sub_id, code, coin, level, str(paid), paid_at))
        db().execute(
            "INSERT OR REPLACE INTO crypto_grants (sub_id, code, level, payments, next_pay, permanent) "
            "VALUES (?, ?, ?, ?, ?, ?)",
            (sub_id, code, level_, payments, next_pay, permanent))
        if permanent:
            # same verdict the Boosty tenure table holds, so the peer and the
            # token marker work unchanged
            db().execute(
                "INSERT OR REPLACE INTO tenure (sub_id, level, paid, next_pay, left_at, permanent) "
                "VALUES (?, ?, ?, 0, 0, 1)", (sub_id, level_, PAYMENTS_FOR_PERMANENT))
            db().execute(
                "UPDATE crypto_grants SET next_pay = ? WHERE sub_id = ?",
                (now + PERMANENT_TOKEN_S, sub_id))
        db().commit()
    bind_code(sub_id, code)
    refresh_crypto_subs()
    sys.stderr.write("crypto: %s %s level %d for %s (%d payment(s)%s)\n"
                     % (coin, txid[:12], level, code, payments, ", permanent" if permanent else ""))
    return 200, crypto_state(code, sub_id)


def crypto_grant(sub_id: str):
    with _db_lock:
        row = db().execute(
            "SELECT level, payments, next_pay, permanent FROM crypto_grants WHERE sub_id = ?",
            (sub_id,)).fetchone()
    return {"level": row[0], "payments": row[1], "next_pay": row[2], "permanent": bool(row[3])} if row else None


def crypto_state(code: str, sub_id: str):
    """The claim answer: the grant plus a token minted exactly like /check."""
    grant = crypto_grant(sub_id)
    if grant is None:
        return {"ok": False, "status": "no_grant"}
    out = {"ok": True, "status": "granted", "code": code, "level": grant["level"],
           "payments": grant["payments"], "exp": grant["next_pay"],
           "permanent": grant["permanent"]}
    if grant["permanent"] or grant["next_pay"] > int(time.time()):
        out["token"] = mint_token(sub_id, grant["next_pay"], grant["permanent"])
    else:
        out["ok"] = False
        out["status"] = "expired"
    return out


# --- manual grants (supporter status handed out by hand) ---------------------
# The same slot a coin payment fills: a subscriber no Boosty poll knows about.
# Primary only; the grant rides the peer snapshot.

def manual_grant(code_raw: str, level: int, days: int, permanent: bool):
    """(status, body). Grant a tier to a Player ID code for `days` days, or
    forever; an existing grant of that code is replaced, never stacked."""
    code = normalize_code(code_raw)
    if not code.startswith("RPD") or len(code) != 13:
        return 400, {"ok": False, "error": "bad_code"}
    if level not in TIER_RUB:
        return 400, {"ok": False, "error": "bad_level"}
    if not permanent and not 1 <= days <= 3650:
        return 400, {"ok": False, "error": "bad_days"}
    sub_id = crypto_sub_id(code)
    with _db_lock:
        holder = db().execute("SELECT sub_id FROM bindings WHERE code = ?", (code,)).fetchone()
        if holder is not None and holder[0] != sub_id:
            return 409, {"ok": False, "error": "bound_elsewhere", "sub_id": holder[0]}
        paid = db().execute("SELECT manual FROM crypto_grants WHERE sub_id = ?", (sub_id,)).fetchone()
        if paid is not None and not paid[0]:
            return 409, {"ok": False, "error": "paid_grant"}  # bought with a coin: not ours to edit
        now = int(time.time())
        next_pay = now + PERMANENT_TOKEN_S if permanent else now + days * 24 * 3600
        db().execute(
            "INSERT OR REPLACE INTO crypto_grants (sub_id, code, level, payments, next_pay, permanent, manual) "
            "VALUES (?, ?, ?, 1, ?, ?, 1)", (sub_id, code, level, next_pay, permanent))
        if permanent:
            db().execute(
                "INSERT OR REPLACE INTO tenure (sub_id, level, paid, next_pay, left_at, permanent) "
                "VALUES (?, ?, ?, 0, 0, 1)", (sub_id, level, PAYMENTS_FOR_PERMANENT))
        else:
            db().execute("DELETE FROM tenure WHERE sub_id = ?", (sub_id,))
        db().execute(
            "INSERT OR REPLACE INTO bindings (sub_id, code, added_at) VALUES (?, ?, ?)",
            (sub_id, code, now))
        db().commit()
    refresh_crypto_subs()
    sys.stderr.write("grant: level %d for %s (%s)\n"
                     % (level, fmt_code(code), "permanent" if permanent else "%d day(s)" % days))
    return 200, {"ok": True, "code": fmt_code(code), "level": level, "permanent": permanent,
                 "exp": next_pay}


def manual_revoke(code_raw: str):
    """(status, body). Drop a MANUAL grant of that code; a grant that was
    paid for (Boosty, TON, BTC) is never touched from here."""
    code = normalize_code(code_raw)
    if not code.startswith("RPD") or len(code) != 13:
        return 400, {"ok": False, "error": "bad_code"}
    sub_id = crypto_sub_id(code)
    with _db_lock:
        row = db().execute(
            "SELECT manual FROM crypto_grants WHERE sub_id = ?", (sub_id,)).fetchone()
        if row is None or not row[0]:
            return 404, {"ok": False, "error": "no_manual_grant"}
        db().execute("DELETE FROM crypto_grants WHERE sub_id = ?", (sub_id,))
        db().execute("DELETE FROM bindings WHERE sub_id = ? AND code = ?", (sub_id, code))
        db().execute("DELETE FROM tenure WHERE sub_id = ?", (sub_id,))
        db().commit()
    refresh_crypto_subs()
    sys.stderr.write("grant: revoked %s\n" % fmt_code(code))
    return 200, {"ok": True, "code": fmt_code(code)}


CRYPTO_PAGE = r"""<!doctype html>
<html lang="en"><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width, initial-scale=1">
<title>Remixed Dungeon - support with crypto</title>
<style>
body{font:16px/1.45 system-ui,sans-serif;max-width:560px;margin:24px auto;padding:0 16px;color:#222}
label{display:block;margin:14px 0 4px;font-weight:600}
input,select{font:inherit;padding:8px;width:100%;box-sizing:border-box}
button{font:inherit;padding:10px 16px;margin-top:14px;cursor:pointer}
.box{margin-top:16px;padding:12px;border:1px solid #bbb;border-radius:6px;word-break:break-all}
.mono{font-family:ui-monospace,monospace}
.ok{border-color:#3a3;background:#f3faf3}.bad{border-color:#c33;background:#fdf3f3}
small{color:#555}
</style></head><body>
<h1>Support Remixed Dungeon with crypto</h1>
<p>The game is free and open source. A payment buys the same supporter tier as a Boosty
subscription for 30 days. A second payment from the same Player ID makes the tier permanent.</p>
<label for="code">Player ID (shown in the game's settings)</label>
<input id="code" class="mono" placeholder="RPD-XXXXX-XXXXX" autocapitalize="characters">
<label for="level">Tier</label>
<select id="level">
<option value="1">Silver - 99 RUB</option>
<option value="2">Gold - 249 RUB</option>
<option value="3">Ruby - 499 RUB</option>
<option value="4">Royal - 4999 RUB</option>
</select>
<label for="coin">Coin</label>
<select id="coin"><option value="ton">TON</option><option value="btc">Bitcoin</option></select>
<button id="offer">Show address and amount</button>
<div id="pay" class="box" hidden>
Send exactly <b id="amount"></b> <span id="coinname"></span> or more to
<div id="address" class="mono"></div>
<label for="txid">Then paste the transaction ID</label>
<input id="txid" class="mono" placeholder="transaction hash">
<button id="claim">Claim</button>
</div>
<div id="result" class="box" hidden></div>
<small>Bitcoin payments count after 1 confirmation. The transaction is checked on a public
block explorer; nothing is stored except its ID.</small>
<script>
const $=id=>document.getElementById(id);
function show(node,text,ok){node.textContent=text;node.hidden=false;node.className="box "+(ok?"ok":"bad")}
$("offer").onclick=async()=>{
  const q=new URLSearchParams({code:$("code").value,coin:$("coin").value,level:$("level").value});
  const r=await fetch("/rpd/entitlements/crypto/offer?"+q);const j=await r.json();
  if(!j.ok){show($("result"),"Check the Player ID: it looks like RPD-XXXXX-XXXXX.",false);return}
  $("amount").textContent=j.amount;$("coinname").textContent=j.coin.toUpperCase();
  $("address").textContent=j.address;$("pay").hidden=false;$("result").hidden=true};
$("claim").onclick=async()=>{
  const b={code:$("code").value,coin:$("coin").value,level:$("level").value,txid:$("txid").value};
  const r=await fetch("/rpd/entitlements/crypto/claim",{method:"POST",headers:{"Content-Type":"application/json"},body:JSON.stringify(b)});
  const j=await r.json();
  const msg={granted:"Done - your supporter tier is active. Open the game and press Check in the Player ID window.",
    pending:"Not confirmed yet - try again in a few minutes.",
    not_found:"Transaction not found. Check the ID, or wait a minute if you just sent it.",
    underpaid:"This transaction carries less than the tier price.",
    bad_destination:"This transaction did not go to the project's address.",
    already_used:"This transaction was already used for another Player ID.",
    expired:"Your term has ended.",bad_params:"Check the Player ID and the transaction ID."};
  show($("result"),(j.permanent?"Permanent tier. ":"")+(msg[j.status]||j.status||"Error"),j.ok)};
</script></body></html>
"""

class Handler(BaseHTTPRequestHandler):
    server_version = "rpd-entitlements/1.0"

    def _reply(self, code: int, body: bytes, ctype: str = "text/html; charset=utf-8"):
        self.send_response(code)
        self.send_header("Content-Type", ctype)
        self.send_header("Cache-Control", "no-store, max-age=0")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    def _redirect(self, location: str):
        self.send_response(302)
        self.send_header("Location", location)
        self.send_header("Cache-Control", "no-store, max-age=0")
        self.send_header("Content-Length", "0")
        self.end_headers()

    def _vk_get(self, path, query):

        if path == "/rpd/vkplay/ping":
            self._json(200, {"ok": True, "host": self.headers.get("Host", "")})
            return

        if path == "/rpd/vkplay/cb":
            self._handle_cb(query)
            return

        if path == "/rpd/vkplay/poll":
            nonce = query.get("nonce", [""])[0]
            try:
                token = take_grant(b64url_decode(nonce)) if nonce else None
            except Exception:
                token = None
            if token:
                self._json(200, {"ok": True, "token": token})
            else:
                self._json(200, {"ok": False})
            return

        if path == "/rpd/vkplay/verify":
            self._handle_vk_verify(query.get("token", [""])[0])
            return

        self._json(404, {"ok": False, "error": "not_found"})

    def _client_ip(self):
        # CF edge sits in front of nyrds.net; ru.nyrds.net is direct.
        cip = self.headers.get("CF-Connecting-IP")
        if cip:
            return cip.strip()
        xri = self.headers.get("X-Real-IP")
        if xri:
            return xri.strip()
        return self.client_address[0]

    def _vk_post(self, parsed, raw):
        token = ""

        if parsed.path.rstrip("/") == "/rpd/vkplay/desktop_link":
            try:
                req = json.loads(raw)
            except ValueError:
                self._json(400, {"ok": False, "error": "bad_json"})
                return
            uid = str(req.get("uid", ""))
            otp = str(req.get("otp", ""))
            nonce = str(req.get("nonce", ""))
            if not uid.isdigit() or not otp or not nonce:
                self._json(400, {"ok": False, "error": "bad_params"})
                return
            try:
                ok, errmsg = gas_validate(uid, otp, self._client_ip())
            except Exception as exc:
                sys.stderr.write("desktop_link: GAS unreachable: %r\n" % (exc,))
                self._json(503, {"ok": False, "error": "gas_unreachable"})
                return
            if not ok:
                sys.stderr.write("desktop_link: GAS rejected uid=%s: %s\n" % (uid, errmsg))
                self._json(403, {"ok": False, "error": errmsg})
                return
            try:
                nonce_bytes = b64url_decode(nonce)
            except Exception:
                self._json(400, {"ok": False, "error": "bad_nonce"})
                return
            PENDING_LINKS[nonce_bytes] = (uid, int(time.time()) + PENDING_TTL)
            sys.stderr.write("desktop_link: GAS ok uid=%s nonce stored\n" % uid)
            self._json(200, {"ok": True})
            return

        if parsed.path.rstrip("/") == "/rpd/vkplay/verify":
            ctype = (self.headers.get("Content-Type") or "").lower()
            if "json" in ctype:
                try:
                    token = json.loads(raw).get("token", "")
                except ValueError:
                    token = ""
            else:
                token = urllib.parse.parse_qs(raw).get("token", [""])[0]
            self._handle_vk_verify(token)
            return

        self._json(404, {"ok": False, "error": "not_found"})

    def _handle_cb(self, query):
        host = (self.headers.get("Host") or "").split(",")[0].strip()
        redirect_uri = f"https://{host}{REDIRECT_PATH}"
        lang_ok = "ru" in (self.headers.get("Accept-Language") or "").lower()

        code = query.get("code", [""])[0]
        state = query.get("state", [""])[0]

        def fail(msg_ru: str, msg_en: str):
            self._reply(
                200,
                render_page(lang_ok, "Remixed Dungeon", msg_ru + " / " + msg_en),
            )

        if not code or not state:
            fail("Не хватает данных авторизации.", "Missing authorization data.")
            return

        try:
            # state = b64url(nonce | pkce_verifier); both generated by the game.
            raw_state = b64url_decode(state)
            verifier = raw_state[12:].decode("ascii")
            if len(verifier) < 43:
                raise ValueError("bad verifier length")
        except Exception:
            fail("Повреждённый параметр состояния.", "Corrupted state parameter.")
            return

        try:
            vk_id = exchange_code(code, verifier, redirect_uri)
        except Exception as exc:
            sys.stderr.write("cb: exchange failed: %r\n" % (exc,))
            fail("Не удалось подтвердить вход через VK ID.", "VK ID sign-in failed.")
            return
        sys.stderr.write("cb: vk_id=%s\n" % vk_id)

        # The OAuth user id lives in the vk.com id space; the VK Play
        # ownership API only knows GameCenter uids, so ownership is never
        # checked against vk_id here: the desktop flow proves it with the
        # GAS-validated gc_uid below, the mobile flow relies on the binding.
        exp = int(time.time()) + TOKEN_TTL_DAYS * 86400
        token = vk_mint_token(vk_id, exp)

        pending = PENDING_LINKS.pop(raw_state[:12], None)
        if pending is not None:
            gc_uid, link_expiry = pending
            if link_expiry < int(time.time()):
                fail("Сессия связывания истекла, начните заново.", "Linking session expired, start again.")
                return
            try:
                owned = owns_game(gc_uid)
            except Exception as exc:
                sys.stderr.write("cb: ownership re-check failed: %r\n" % (exc,))
                fail("Сервис VK Play недоступен, попробуйте позже.", "VK Play service unreachable, try later.")
                return
            if not owned:
                fail("Покупка не найдена для аккаунта VK Play.", "Purchase not found for the VK Play account.")
                return
            bind_page(vk_id, gc_uid)
            sys.stderr.write("cb: bound page_id=%s to gc_uid=%s\n" % (vk_id, gc_uid))
            store_grant(raw_state[:12], token)
            self._reply(
                200,
                render_page(
                    lang_ok,
                    "Remixed Dungeon",
                    "Готово! Аккаунт привязан — реклама в мобильной версии отключена."
                    if lang_ok
                    else "Done! Account linked - mobile ads are disabled.",
                    True,
                ),
            )
            return

        if get_binding(vk_id) is None:
            fail(
                "Аккаунт не привязан: войдите так же в ПК-версии игры (через VK Play).",
                "Account not linked: sign in the same way in the PC version of the game (via VK Play).",
            )
            return

        store_grant(raw_state[:12], token)
        self._reply(
            200,
            render_page(
                lang_ok,
                "Remixed Dungeon",
                "Готово! Реклама в мобильной версии отключена."
                if lang_ok
                else "Done! Mobile ads are disabled.",
                True,
            ),
        )

    def _handle_vk_verify(self, token: str):
        if not token:
            self._json(400, {"ok": False, "error": "missing_token"})
            return
        vk_id = vk_check_token(token)
        if vk_id is None:
            self._json(403, {"ok": False, "error": "bad_token"})
            return
        gc_uid = get_binding(vk_id)
        if gc_uid is None:
            self._json(403, {"ok": False, "error": "not_linked"})
            return
        try:
            # refund re-check: the GC uid was proven by GAS at bind time
            owned = owns_game(gc_uid)
        except Exception as exc:
            sys.stderr.write("verify: ownership check failed: %r\n" % (exc,))
            self._json(503, {"ok": False, "error": "vkplay_unreachable"})
            return
        if not owned:
            self._json(403, {"ok": False, "error": "not_owned"})
            return
        exp = int(token.split(".")[2])
        self._json(200, {"ok": True, "vk_id": vk_id, "exp": exp})


    def log_message(self, fmt, *args):
        sys.stderr.write("%s - %s\n" % (self.address_string(), fmt % args))

    def _json(self, code: int, obj):
        body = json.dumps(obj).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Cache-Control", "no-store, max-age=0")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)

    # ---- dispatch: /rpd/vkplay/* -> the vkplay handlers, the rest is here ----

    def do_GET(self):
        parsed = urllib.parse.urlparse(self.path)
        query = urllib.parse.parse_qs(parsed.query)
        path = parsed.path.rstrip("/")
        if path.startswith("/rpd/vkplay"):
            self._vk_get(path, query)
            return
        if path == "/rpd/playerid/ping":
            with _subs_lock:
                count = len(_subs)
            with _db_lock:
                binds = db().execute("SELECT COUNT(*) FROM bindings").fetchone()[0]
                vk_binds = db().execute("SELECT COUNT(*) FROM vk_bindings").fetchone()[0]
            self._json(200, {"ok": True, "subscribers": count, "bindings": binds,
                             "vk_bindings": vk_binds})
            return
        if path == "/rpd/entitlements/ping":
            self._json(200, {"ok": True, "vk_configured": bool(VK_TOKEN_SECRET),
                             "crypto": sorted(CRYPTO_ADDRESSES)})
            return
        if path == "/rpd/entitlements/crypto":
            self._reply(200, CRYPTO_PAGE.encode("utf-8"))
            return
        if path == "/rpd/entitlements/crypto/offer":
            try:
                level = int(query.get("level", ["0"])[0])
            except ValueError:
                level = 0
            try:
                code, body = crypto_offer(query.get("code", [""])[0], query.get("coin", [""])[0], level)
            except urllib.error.URLError as exc:
                sys.stderr.write("crypto: rate read failed: %r\n" % (exc,))
                self._json(502, {"ok": False, "error": "chain_unreachable"})
                return
            self._json(code, body)
            return
        if path == "/rpd/playerid/snapshot":
            query = urllib.parse.parse_qs(parsed.query)
            try:
                ts = int(query.get("ts", ["0"])[0])
                sig = query.get("sig", [""])[0]
            except ValueError:
                self._json(403, {"ok": False, "error": "bad_sig"})
                return
            if abs(ts - int(time.time())) > 600 or not hmac.compare_digest(sig, snap_sig(ts)):
                self._json(403, {"ok": False, "error": "bad_sig"})
                return
            self._json(200, {"ok": True, "ts": int(time.time()),
                             "subs": snapshot_dict(), "binds": bindings_dict(),
                             "crypto": crypto_grants_dict(),
                             "perm": permanent_levels()})
            return
        self._json(404, {"ok": False, "error": "not_found"})

    def do_POST(self):
        parsed = urllib.parse.urlparse(self.path)
        length = int(self.headers.get("Content-Length", "0") or 0)
        raw = self.rfile.read(min(length, 65536)).decode("utf-8", "replace") if length else ""
        path = parsed.path.rstrip("/")
        if path.startswith("/rpd/vkplay"):
            self._vk_post(parsed, raw)
            return
        try:
            req = json.loads(raw) if raw else {}
        except ValueError:
            self._json(400, {"ok": False, "error": "bad_json"})
            return
        if path == "/rpd/playerid/check":
            self._handle_check(str(req.get("id", "")))
            return
        if path == "/rpd/playerid/verify":
            self._handle_verify(str(req.get("token", "")))
            return
        if path in ("/rpd/playerid/grant", "/rpd/playerid/revoke"):
            self._handle_manual(path.rsplit("/", 1)[1], req, self.headers.get("Authorization", ""))
            return
        if path == "/rpd/entitlements/revalidate":
            self._handle_revalidate(req)
            return
        if path == "/rpd/entitlements/crypto/claim":
            if not is_primary():
                # only the primary writes grants
                try:
                    status, body = forward_to_primary("/rpd/entitlements/crypto/claim", req)
                    self._json(status, body)
                except Exception as exc:
                    sys.stderr.write("crypto: forward to primary failed: %r\n" % (exc,))
                    self._json(502, {"ok": False, "error": "primary_unreachable"})
                return
            try:
                status, body = crypto_claim(str(req.get("code", "")), str(req.get("coin", "")),
                                            str(req.get("txid", "")), int(req.get("level", 0) or 0))
            except urllib.error.URLError as exc:
                sys.stderr.write("crypto: chain read failed: %r\n" % (exc,))
                self._json(502, {"ok": False, "error": "chain_unreachable"})
                return
            self._json(status, body)
            return
        self._json(404, {"ok": False, "error": "not_found"})

    def _handle_manual(self, action: str, req: dict, auth: str):
        """grant/revoke by hand: bearer RPD_PLAYERID_ADMIN_TOKEN, unset = no
        such endpoint. The peer relays the call (and its auth) to the primary
        and re-pulls the snapshot, so the grant shows on both hosts at once."""
        if not ADMIN_TOKEN and is_primary():
            self._json(404, {"ok": False, "error": "not_found"})
            return
        if not is_primary():
            try:
                status, body = forward_to_primary("/rpd/playerid/" + action, req,
                                                  {"Authorization": auth})
                if status == 200:
                    pull_peer_snapshot()
            except Exception as exc:
                sys.stderr.write("grant: forward to primary failed: %r\n" % (exc,))
                self._json(502, {"ok": False, "error": "primary_unreachable"})
                return
            self._json(status, body)
            return
        if not hmac.compare_digest(auth, "Bearer " + ADMIN_TOKEN):
            self._json(403, {"ok": False, "error": "forbidden"})
            return
        code = str(req.get("code", ""))
        if action == "revoke":
            status, body = manual_revoke(code)
        else:
            try:
                level = int(req.get("level", 0))
                days = int(req.get("days", 30))
            except (TypeError, ValueError):
                self._json(400, {"ok": False, "error": "bad_params"})
                return
            status, body = manual_grant(code, level, days, bool(req.get("permanent")))
        self._json(status, body)

    def _handle_revalidate(self, req: dict):
        """The one startup call: both grants in one answer. A key is
        {"ok": False} when nothing is owed; "error": "vkplay_unreachable"
        means the game must keep whatever it had (no false punishment)."""
        self._json(200, {
            "ok": True,
            "playerid": playerid_revalidate(str(req.get("code", "")), str(req.get("playerid", ""))),
            "vkplay": vkplay_revalidate(str(req.get("vkplay", ""))),
        })

    def _handle_check(self, raw_code: str):
        code = normalize_code(raw_code)
        if not code.startswith("RPD") or len(code) != 13:
            self._json(400, {"ok": False, "error": "bad_params"})
            return
        sub_id, level, permanent, exp = binding_for(code)
        if sub_id == "cap":
            self._json(403, {"ok": False, "error": "bind_cap"})
            return
        if sub_id is None:
            self._json(403, {"ok": False, "error": "no_binding"})
            return
        if permanent:
            exp = int(time.time()) + PERMANENT_TOKEN_S
        elif exp <= int(time.time()):
            # active flag and charge date disagree - do not mint a past token
            self._json(403, {"ok": False, "error": "not_active"})
            return
        self._json(200, {
            "ok": True,
            "token": mint_token(sub_id, exp, permanent),
            "level": level,
            "exp": exp,
            "permanent": permanent,
        })

    def _handle_verify(self, token: str):
        if not token:
            self._json(400, {"ok": False, "error": "missing_token"})
            return
        checked = check_token(token)
        if checked is None:
            self._json(403, {"ok": False, "error": "bad_token"})
            return
        sub_id, exp, level, permanent = checked
        self._json(200, {"ok": True, "sub": sub_id, "exp": exp, "level": level,
                         "permanent": permanent})

# --- combined startup answer ------------------------------------------------

def playerid_revalidate(code_raw: str, token: str):
    """Player ID half of /rpd/entitlements/revalidate: a valid token keeps
    its level; otherwise a binding that landed since last time mints a new
    token (the old silentCheck). Same rules as /verify + /check."""
    checked = check_token(token) if token else None
    if checked is not None:
        return {"ok": True, "level": checked[2], "permanent": checked[3], "exp": checked[1]}
    code = normalize_code(code_raw)
    if not code.startswith("RPD") or len(code) != 13:
        return {"ok": False}
    sub_id, level, permanent, exp = binding_for(code)
    if sub_id is None or sub_id == "cap":
        return {"ok": False}
    if permanent:
        exp = int(time.time()) + PERMANENT_TOKEN_S
    elif exp <= int(time.time()):
        return {"ok": False}
    return {"ok": True, "token": mint_token(sub_id, exp, permanent),
            "level": level, "permanent": permanent, "exp": exp}


def vkplay_revalidate(token: str):
    """VK Play half: same checks as /rpd/vkplay/verify."""
    if not token:
        return {"ok": False, "error": "missing_token"}
    vk_id = vk_check_token(token)
    if vk_id is None:
        return {"ok": False, "error": "bad_token"}
    gc_uid = get_binding(vk_id)
    if gc_uid is None:
        return {"ok": False, "error": "not_linked"}
    try:
        # refund re-check: the gc uid was proven by GAS at bind time
        owned = owns_game(gc_uid)
    except Exception as exc:
        sys.stderr.write("revalidate: ownership check failed: %r\n" % (exc,))
        return {"ok": False, "error": "vkplay_unreachable"}
    if not owned:
        return {"ok": False, "error": "not_owned"}
    return {"ok": True, "exp": int(token.split(".")[2])}


def main():
    threading.Thread(target=poller, daemon=True).start()
    threading.Thread(target=inbox_poller, daemon=True).start()
    # both legacy loopback ports: nginx keeps proxying /rpd/playerid/ to
    # 8022 and /rpd/vkplay/ to 8021, one process answers on each
    threading.Thread(target=ThreadingHTTPServer(("127.0.0.1", VK_PORT), Handler).serve_forever,
                     daemon=True).start()
    sys.stderr.write("rpd-entitlements: listening on 127.0.0.1:%d and :%d\n" % (VK_PORT, PORT))
    ThreadingHTTPServer(("127.0.0.1", PORT), Handler).serve_forever()


if __name__ == "__main__":
    main()
