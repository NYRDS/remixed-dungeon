#!/usr/bin/env python3
"""Remixed Dungeon: Boosty subscriber entitlement service.

Rides the same nginx layout as rpd_vkplay_service.py (proxied at /rpd/boosty/
on nyrds.net and ru.nyrds.net, secrets from the environment, see
rpd-boosty.service):

  GET  /rpd/boosty/ping      -> liveness probe for host selection
  POST /rpd/boosty/redeem    {code, device} -> entitlement token for an
                               active subscriber (device cap per code)
  POST /rpd/boosty/verify    {token} -> re-validation used at game startup
                               (signature + expiry + subscription still
                               active; catches lapse)

Codes are derived, not stored: code = base32(HMAC(CODE_SECRET, sub_id))[:10],
so a code is valid exactly while its subscriber is in the local snapshot.
The snapshot comes from a poller (~6h) reading the owner-only
GET /v1/blog/nyrds/subscribers with the creator Bearer token.

Boosty sessions die silently: access tokens live ~1 month and the refresh
token ROTATES on every refresh, so the current pair is persisted to a state
file after each refresh (the env pair is only the bootstrap).
"""

import base64
import hashlib
import hmac
import json
import os
import sys
import threading
import time
import urllib.parse
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

PORT = int(os.environ.get("RPD_BOOSTY_PORT", "8022"))
TOKEN_SECRET = os.environ.get("RPD_BOOSTY_TOKEN_SECRET", "")
CODE_SECRET = os.environ.get("RPD_BOOSTY_CODE_SECRET", "")
DB_PATH = os.environ.get("RPD_BOOSTY_DB", "/opt/rpd-boosty/boosty.db")
STATE_PATH = os.environ.get("RPD_BOOSTY_STATE", "/opt/rpd-boosty/state.json")

# bootstrap pair; the live pair lives in the state file once refreshed
BOOSTY_ACCESS = os.environ.get("BOOSTY_ACCESS_TOKEN", "")
BOOSTY_REFRESH = os.environ.get("BOOSTY_REFRESH_TOKEN", "")

BLOG = "nyrds"
POLL_INTERVAL_S = 6 * 3600

# primary/peer model: exactly ONE host (the primary) holds the Boosty tokens
# and polls api.boosty.to - the refresh token rotates on every refresh, so two
# independent pollers would race and kill each other's session. The peer has
# no tokens and pulls the HMAC-signed snapshot from the primary instead
# (RPD_BOOSTY_PEERS, comma-separated base urls).
PEERS = [p.rstrip("/") for p in os.environ.get("RPD_BOOSTY_PEERS", "").split(",") if p.strip()]

# Boosty subscription level id -> in-game donation level (WndDonate ladder)
LEVEL_MAP = {
    4185194: 1,  # Silver
    4185195: 2,  # Gold
    4185196: 3,  # Ruby
    4185197: 4,  # Royal
}

DEVICE_CAP = 3

if not TOKEN_SECRET or not CODE_SECRET:
    sys.stderr.write(
        "rpd-boosty: missing RPD_BOOSTY_TOKEN_SECRET / RPD_BOOSTY_CODE_SECRET\n"
    )
    sys.exit(1)

_state_lock = threading.Lock()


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
        "rpd-boosty: no BOOSTY_ACCESS_TOKEN/BOOSTY_REFRESH_TOKEN and no "
        "state file - poller disabled, redeem will find no subscribers\n"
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
                          "User-Agent": "rpd-boosty/1.0"}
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
                 "User-Agent": "rpd-boosty/1.0"},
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


# --- snapshot ---------------------------------------------------------------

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
    with _subs_lock:
        _subs.clear()
        _subs.update(fresh)
    sys.stderr.write("poller: snapshot updated, %d subscriber(s)\n" % len(fresh))
    return len(fresh)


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


def snap_sig(ts: int) -> str:
    return base64.urlsafe_b64encode(
        hmac.new(TOKEN_SECRET.encode("utf-8"), f"snap|{ts}".encode("utf-8"), hashlib.sha256).digest()
    ).rstrip(b"=").decode("ascii")


def http_get(url: str, timeout: float = 15.0):
    req = urllib.request.Request(url, headers={"User-Agent": "rpd-boosty/1.0"})
    with urllib.request.urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


def snapshot_dict():
    with _subs_lock:
        return dict(_subs)


def pull_peer_snapshot():
    for peer in PEERS:
        try:
            ts = int(time.time())
            data = http_get(f"{peer}/rpd/boosty/snapshot?ts={ts}&sig={urllib.parse.quote(snap_sig(ts))}")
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
            sys.stderr.write("poller: snapshot pulled from %s (%d subscriber(s))\n" % (peer, len(fresh)))
            return True
        except Exception as exc:
            sys.stderr.write("poller: peer %s failed: %r\n" % (peer, exc))
    return False


def poller():
    while True:
        if _tokens["access"] or _tokens["refresh"]:
            try:
                snapshot_update()
            except Exception as exc:
                sys.stderr.write("poller: failed: %r\n" % (exc,))
        elif PEERS:
            pull_peer_snapshot()
        time.sleep(POLL_INTERVAL_S)


# --- codes and tokens -------------------------------------------------------

def code_for(sub_id: str) -> str:
    digest = hmac.new(CODE_SECRET.encode("utf-8"), sub_id.encode("utf-8"), hashlib.sha256).digest()
    return base64.b32encode(digest).decode("ascii")[:10]


def mint_token(sub_id: str, exp: int) -> str:
    payload = f"v1.b{sub_id}|{exp}"
    sig = base64.urlsafe_b64encode(
        hmac.new(TOKEN_SECRET.encode("utf-8"), payload.encode("utf-8"), hashlib.sha256).digest()
    ).rstrip(b"=").decode("ascii")
    return f"v1.b{sub_id}.{exp}.{sig}"


def check_token(token: str):
    """Returns (sub_id, exp, level_from_snapshot) or None. parts[1] keeps the
    b-prefix so a VK Play token can never pass this check (and vice versa:
    their parser requires an all-digit id)."""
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
    payload = f"v1.b{sub_id}|{exp}"
    expect = base64.urlsafe_b64encode(
        hmac.new(TOKEN_SECRET.encode("utf-8"), payload.encode("utf-8"), hashlib.sha256).digest()
    ).rstrip(b"=").decode("ascii")
    if not hmac.compare_digest(sig, expect):
        return None
    with _subs_lock:
        entry = _subs.get(sub_id)
    if entry is None or entry["status"] != "active":
        return None
    return sub_id, exp, entry["level"]


def find_by_code(code: str):
    code_n = code.strip().upper()
    with _subs_lock:
        items = list(_subs.items())
    for sub_id, entry in items:
        if entry["status"] != "active":
            continue
        if hmac.compare_digest(code_for(sub_id), code_n):
            return sub_id, entry
    return None, None


# --- db (device cap) --------------------------------------------------------

import sqlite3

_db = None


def db():
    global _db
    if _db is None:
        _db = sqlite3.connect(DB_PATH)
        _db.execute(
            "CREATE TABLE IF NOT EXISTS devices ("
            "sub_id TEXT NOT NULL, device TEXT NOT NULL, added_at INTEGER NOT NULL,"
            "PRIMARY KEY (sub_id, device))"
        )
        _db.commit()
    return _db


def device_allowed(sub_id: str, device: str) -> bool:
    row = db().execute(
        "SELECT COUNT(*) FROM devices WHERE sub_id = ?", (sub_id,)
    ).fetchone()
    if row[0] >= DEVICE_CAP:
        return bool(db().execute(
            "SELECT 1 FROM devices WHERE sub_id = ? AND device = ?",
            (sub_id, device),
        ).fetchone())
    db().execute(
        "INSERT OR IGNORE INTO devices (sub_id, device, added_at) VALUES (?, ?, ?)",
        (sub_id, device, int(time.time())),
    )
    db().commit()
    return True


class Handler(BaseHTTPRequestHandler):
    server_version = "rpd-boosty/1.0"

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
        if path == "/rpd/boosty/ping":
            with _subs_lock:
                count = len(_subs)
            self._json(200, {"ok": True, "subscribers": count})
            return
        if path == "/rpd/boosty/snapshot":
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
            self._json(200, {"ok": True, "ts": int(time.time()), "subs": snapshot_dict()})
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
        if path == "/rpd/boosty/redeem":
            self._handle_redeem(str(req.get("code", "")), str(req.get("device", "")))
            return
        if path == "/rpd/boosty/verify":
            self._handle_verify(str(req.get("token", "")))
            return
        self._json(404, {"ok": False, "error": "not_found"})

    def _handle_redeem(self, code: str, device: str):
        if not code or not device or len(device) > 128:
            self._json(400, {"ok": False, "error": "bad_params"})
            return
        sub_id, entry = find_by_code(code)
        if sub_id is None:
            self._json(403, {"ok": False, "error": "bad_code"})
            return
        if not device_allowed(sub_id, device):
            self._json(403, {"ok": False, "error": "device_cap"})
            return
        exp = entry["next_pay"]
        if exp <= int(time.time()):
            # active flag and charge date disagree - do not mint a past token
            self._json(403, {"ok": False, "error": "not_active"})
            return
        self._json(200, {
            "ok": True,
            "token": mint_token(sub_id, exp),
            "level": entry["level"],
            "exp": exp,
        })

    def _handle_verify(self, token: str):
        if not token:
            self._json(400, {"ok": False, "error": "missing_token"})
            return
        checked = check_token(token)
        if checked is None:
            self._json(403, {"ok": False, "error": "bad_token"})
            return
        sub_id, exp, level = checked
        self._json(200, {"ok": True, "sub": sub_id, "exp": exp, "level": level})


def main():
    threading.Thread(target=poller, daemon=True).start()
    server = ThreadingHTTPServer(("127.0.0.1", PORT), Handler)
    sys.stderr.write("rpd-boosty: listening on 127.0.0.1:%d\n" % PORT)
    server.serve_forever()


if __name__ == "__main__":
    main()
