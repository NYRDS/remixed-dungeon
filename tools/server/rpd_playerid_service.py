#!/usr/bin/env python3
"""Remixed Dungeon: Player ID entitlement service (boosty.to/nyrds backend).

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

Permanent tier (Mike ruling 2026-12-23): two full months of subscription
without a refund make the supporter level permanent. Boosty exposes no
payment history, so the primary counts COMPLETED paid periods off the
subscriber snapshot (table `tenure`): a period is banked when the next
charge goes through (the sub is still active and nextPayTime moved past it)
or when the sub is first seen inactive at or after the end of the period it
paid for. A sub that disappears BEFORE that end (refund or mid-period pull)
never gets that period. Banked months travel to the peer inside the signed
snapshot, and a permanent token carries a `|p` marker in its signed payload,
so it survives the subscription going away.

The subscriber read side is shape-tolerant and was only ever probed with an
empty list: the first real entry is logged once so the field names and the
status vocabulary can be checked against this code.
"""

import base64
import hashlib
import hmac
import json
import os
import re
import sqlite3
import sys
import threading
import time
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

# two completed, non-refunded monthly periods -> the level is permanent
FULL_MONTHS_FOR_PERMANENT = 2
MONTH_S = 30 * 24 * 3600  # only to split a nextPayTime jump into months
PERMANENT_TOKEN_S = 10 * 365 * 24 * 3600
# Non-active statuses that still describe a paid, not yet ended period (the
# subscriber switched off renewal but keeps access until nextPayTime). The
# real vocabulary is unverified - leave empty until the first logged entry
# shows what Boosty answers for that case; an unknown status is treated as
# "left now", which never banks an unfinished period.
PAID_THROUGH_STATUSES = set()

CODE_RE = re.compile(r"RPD[ -]?([A-Z0-9]{5})[ -]?([A-Z0-9]{5})")

if not TOKEN_SECRET:
    sys.stderr.write("rpd-playerid: missing RPD_PLAYERID_TOKEN_SECRET\n")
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
        "rpd-playerid: no BOOSTY_ACCESS_TOKEN/BOOSTY_REFRESH_TOKEN and no "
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
    sys.stderr.write("poller: snapshot updated, %d subscriber(s)\n" % len(fresh))
    return len(fresh)


# --- subscription tenure (completed paid months -> permanent tier) ----------

_sub_shape_logged = [False]
TENURE_COLUMNS = "sub_id, level, paid, next_pay, left_at, permanent"


def update_tenure(fresh, now):
    """Primary only: fold one snapshot into the `tenure` table. Every sub
    ever seen is re-evaluated, including ones that dropped out of the list -
    their last open period counts once it is observed over."""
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
                row = {"level": entry["level"], "paid": 0, "next_pay": 0,
                       "left_at": 0, "permanent": 0}
            paid = row["paid"]
            next_pay = row["next_pay"]
            left_at = row["left_at"]
            level = entry["level"] if listed else row["level"]

            if active:
                charge = entry["next_pay"]
                if next_pay and not left_at and charge > next_pay:
                    # the next charge went through: the period(s) it closed
                    # are paid and were not refunded (a returning subscriber
                    # starts a fresh count - the gap was not paid)
                    months = max(1, int(round((charge - next_pay) / float(MONTH_S))))
                    paid += months
                left_at = 0
                if charge:
                    next_pay = charge
            elif listed and entry["status"] in PAID_THROUGH_STATUSES and next_pay and now < next_pay:
                pass  # switched off renewal, access runs to next_pay: wait
            else:
                if next_pay and not left_at:
                    left_at = now  # first time seen away from the subscription
                if next_pay and left_at >= next_pay:
                    # the period it paid for ran its full course
                    paid += 1
                    next_pay = 0

            permanent = 1 if row["permanent"] or paid >= FULL_MONTHS_FOR_PERMANENT else 0
            if permanent and not row["permanent"]:
                sys.stderr.write("tenure: sub %s earned a permanent tier "
                                 "(%d paid month(s), level %d)\n" % (sub_id, paid, level))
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
    """Best-effort DM confirmation back to the sender. The write-side shape
    (POST /v1/dialog/{id}/message) was live-verified on 2026-11-22; the exact
    body field is unconfirmed - try the likely ones, log on total failure.
    Refreshes the session once on 401 like the GET path."""
    for attempt in (0, 1):
        saw_401 = False
        for field in ("text", "message", "content"):
            body = urllib.parse.urlencode({field: text}).encode()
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
                if exc.code == 401:
                    saw_401 = True
                    break
                sys.stderr.write("inbox: reply via %s failed: %r\n" % (field, exc))
            except Exception as exc:
                sys.stderr.write("inbox: reply via %s failed: %r\n" % (field, exc))
        if attempt == 0 and saw_401:
            try:
                refresh_session()
            except Exception as exc:
                sys.stderr.write("inbox: reply refresh failed: %r\n" % (exc,))
                return False
        else:
            break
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
        sender = d.get("user") or {}
        sub_id = str(sender.get("id") or d.get("id") or "")
        reply_target = str(d.get("id") or sender.get("id") or "")
        last = d.get("lastMessage") or d.get("last_message") or {}
        text = ""
        for key in ("content", "text", "message", "body"):
            value = last.get(key)
            if isinstance(value, str) and value:
                text = value
                saw_message_field = True
                break
        if not sub_id or not text:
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
    their parser requires an all-digit id). A permanent token is honoured
    only while the subscription is still entitled to a permanent tier."""
    parts = token.split(".")
    if len(parts) != 4 or parts[0] != "v1":
        return None
    sub = parts[1]
    exp_s = parts[2]
    sig = parts[3]
    if not sub.startswith("b") or sub[1:].isdigit() is False:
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
            with _subs_lock:
                _subs.clear()
                _subs.update(fresh)
            with _db_lock:
                for code, sub_id in (data.get("binds") or {}).items():
                    db().execute(
                        "INSERT OR IGNORE INTO bindings (sub_id, code, added_at) VALUES (?, ?, ?)",
                        (str(sub_id), str(code), int(time.time())),
                    )
                apply_peer_permanence(data.get("perm") or {})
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
            (str(sub_id), int(level), FULL_MONTHS_FOR_PERMANENT),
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


class Handler(BaseHTTPRequestHandler):
    server_version = "rpd-playerid/1.0"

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

    def do_GET(self):
        parsed = urllib.parse.urlparse(self.path)
        path = parsed.path.rstrip("/")
        if path == "/rpd/playerid/ping":
            with _subs_lock:
                count = len(_subs)
            with _db_lock:
                binds = db().execute("SELECT COUNT(*) FROM bindings").fetchone()[0]
            self._json(200, {"ok": True, "subscribers": count, "bindings": binds})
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
                             "perm": permanent_levels()})
            return
        self._json(404, {"ok": False, "error": "not_found"})

    def do_POST(self):
        parsed = urllib.parse.urlparse(self.path)
        length = int(self.headers.get("Content-Length", "0") or 0)
        raw = self.rfile.read(min(length, 65536)).decode("utf-8", "replace") if length else ""
        try:
            req = json.loads(raw) if raw else {}
        except ValueError:
            self._json(400, {"ok": False, "error": "bad_json"})
            return

        path = parsed.path.rstrip("/")
        if path == "/rpd/playerid/check":
            self._handle_check(str(req.get("id", "")))
            return
        if path == "/rpd/playerid/verify":
            self._handle_verify(str(req.get("token", "")))
            return
        self._json(404, {"ok": False, "error": "not_found"})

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


def main():
    threading.Thread(target=poller, daemon=True).start()
    threading.Thread(target=inbox_poller, daemon=True).start()
    server = ThreadingHTTPServer(("127.0.0.1", PORT), Handler)
    sys.stderr.write("rpd-playerid: listening on 127.0.0.1:%d\n" % PORT)
    server.serve_forever()


if __name__ == "__main__":
    main()
