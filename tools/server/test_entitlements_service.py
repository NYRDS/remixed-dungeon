#!/usr/bin/env python3
"""Battery for rpd_entitlements_service.py: token shapes, bindings, the
paid-months tenure rule that turns a supporter tier permanent, the VK Play
half, and the combined startup call over real HTTP.

Runs the service as a module against a scratch db (no network, no pollers;
the VK Play ownership check is stubbed):
    python3 tools/server/test_entitlements_service.py
"""

import importlib.util
import io
import json
import urllib.parse
import urllib.request
from http.server import ThreadingHTTPServer
import os
import tempfile
import time

DAY = 24 * 3600
MONTH = 30 * DAY
SUB = "424242"
CODE = "RPDABCDEFGHJK"  # normalized shape: RPD + 10

_tmp = tempfile.mkdtemp(prefix="rpd-playerid-test-")
os.environ["RPD_PLAYERID_TOKEN_SECRET"] = "test-secret"
os.environ["RPD_PLAYERID_DB"] = os.path.join(_tmp, "test.db")
os.environ["RPD_PLAYERID_STATE"] = os.path.join(_tmp, "state.json")
os.environ["RPD_VKPLAY_TOKEN_SECRET"] = "vk-test-secret"

_spec = importlib.util.spec_from_file_location(
    "rpd_entitlements_service", os.path.join(os.path.dirname(os.path.abspath(__file__)), "rpd_entitlements_service.py"))
svc = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(svc)

_checks = 0


def expect(cond, what):
    global _checks
    _checks += 1
    if not cond:
        raise AssertionError("FAIL: " + what)
    print("ok   " + what)


def sub(level, status, next_pay):
    return {"level": level, "status": status, "next_pay": next_pay}


def observe(now, subs):
    """One primary snapshot: install the subscriber list and fold it into
    the tenure table exactly like snapshot_update() does."""
    with svc._subs_lock:
        svc._subs.clear()
        svc._subs.update(subs)
    svc.update_tenure(subs, now)


def tenure():
    row = svc.db().execute(
        "SELECT level, paid, next_pay, left_at, permanent FROM tenure WHERE sub_id = ?", (SUB,)
    ).fetchone()
    return dict(zip(("level", "paid", "next_pay", "left_at", "permanent"), row)) if row else None


def entitlement():
    return svc.entitlement_for(SUB)


def reset():
    svc.db().execute("DELETE FROM tenure")
    svc.db().execute("DELETE FROM bindings")
    svc.db().execute("DELETE FROM cap_rejected")
    svc.db().execute("DELETE FROM vk_bindings")
    svc.db().commit()
    with svc._subs_lock:
        svc._subs.clear()


T0 = 1_800_000_000  # fixed "day 0"

# --- tokens -----------------------------------------------------------------

reset()
expect(svc.mint_token(SUB, T0 + MONTH).split(".")[:3] == ["v1", "b" + SUB, str(T0 + MONTH)],
       "token keeps the v1.b{sub}.{exp}.{sig} shape")
expect(svc.check_token(svc.mint_token(SUB, T0 + MONTH, True)) is None,
       "a permanent token is refused while nothing is permanent")
expect(svc.check_token("v1.b424242.1800259200.deadbeef") is None, "bad signature refused")
expect(svc.check_token("v1.424242.4102444800.x") is None, "a VK-shaped token is refused")
expect(svc.check_token("v1.b424242.1." + svc.mint_token(SUB, 1).split(".")[3]) is None,
       "an expired token is refused")

# --- one payment, still subscribed: time-boxed --------------------------------

reset()
observe(T0, {SUB: sub(3, "active", T0 + MONTH)})
expect(tenure()["paid"] == 1 and tenure()["next_pay"] == T0 + MONTH, "first sight: the first payment is counted")
expect(entitlement() == (3, False, T0 + MONTH), "one payment: still time-boxed")

# --- the second payment makes the whole tier permanent ------------------------
observe(T0 + MONTH, {SUB: sub(3, "active", T0 + 2 * MONTH)})
row = tenure()
expect(row["paid"] == 2 and row["permanent"] == 1, "second charge -> permanent")
expect(entitlement() == (3, True, T0 + 2 * MONTH), "permanent while still subscribed keeps its level")
observe(T0 + 2 * MONTH + 3600, {})  # gone from the list later
expect(entitlement() == (3, True, 0), "permanent tier survives the subscription ending")
expect(svc.check_token("v1.b" + SUB + ".1800000000.x") is None, "garbage still refused")
perm_token = svc.mint_token(SUB, int(time.time()) + svc.PERMANENT_TOKEN_S, True)
checked = svc.check_token(perm_token)
expect(checked is not None and checked[2:] == (3, True), "permanent token verifies with the stored level")

# --- one payment, then gone: never permanent ----------------------------------

reset()
observe(T0, {SUB: sub(2, "active", T0 + MONTH)})
observe(T0 + 10 * DAY, {})  # a refund or an early pull, long before the next charge
for later in (T0 + 2 * DAY, T0 + 2 * MONTH, T0 + 6 * MONTH):
    observe(T0 + 10 * DAY + later, {})
row = tenure()
expect(row["paid"] == 1 and not row["permanent"], "one payment and gone: one payment, however long we wait")
expect(entitlement() is None, "no entitlement without an active subscription")

# --- a returning subscriber's new payment counts, the gap does not -----------

observe(T0 + 6 * MONTH, {SUB: sub(2, "active", T0 + 7 * MONTH)})
row = tenure()
expect(row["paid"] == 2 and row["permanent"] == 1 and row["left_at"] == 0,
       "the payment made after the gap is the second one -> permanent")

# --- jump of several months in one observation ------------------------------

reset()
observe(T0, {SUB: sub(1, "active", T0 + MONTH)})
observe(T0 + 3 * MONTH, {SUB: sub(1, "active", T0 + 4 * MONTH)})
expect(tenure()["paid"] == 4, "first payment + a 3-month nextPayTime jump = 4 payments")

# --- bindings: check + verify ------------------------------------------------

reset()
observe(T0, {SUB: sub(4, "active", T0 + MONTH)})
expect(svc.bind_code(SUB, CODE) == "bound", "code binds to an active subscriber")
expect(svc.binding_for(CODE) == (SUB, 4, False, T0 + MONTH), "binding resolves to a time-boxed entitlement")

observe(T0 + MONTH, {SUB: sub(4, "active", T0 + 2 * MONTH)})
observe(T0 + 2 * MONTH + 3600, {})
expect(svc.binding_for(CODE) == (SUB, 4, True, 0), "binding of a lapsed permanent subscriber still resolves")

expect(svc.bind_code(SUB, "RPD-ZZZZZ-ZZZZZ") == "bound", "second device binds")
expect(svc.bind_code(SUB, "RPD-YYYYY-YYYYY") == "bound", "third device binds")
expect(svc.bind_code(SUB, "RPD-XXXXX-XXXXX") == "cap", "fourth device hits the cap")
expect(svc.binding_for("RPDXXXXXXXXXX") == ("cap", None, False, 0), "cap-rejected code reports bind_cap")

# --- peer snapshot: permanence travels -------------------------------------

perm = svc.permanent_levels()
expect(perm.get(SUB) == 4, "snapshot carries the permanent level")

reset()
svc._tokens.update({"access": "", "refresh": ""})  # peer side: never runs update_tenure
svc.apply_peer_permanence({"777": 2})
with svc._subs_lock:
    svc._subs.clear()
expect(svc.entitlement_for("777") == (2, True, 0), "peer honours a permanent level pulled from the primary")

# --- VK Play half: tokens, binding, refund re-check -------------------------

reset()
VK = "1234567890"
vtoken = svc.vk_mint_token(VK, T0 + 3650 * DAY)
expect(vtoken.split(".")[:3] == ["v1", VK, str(T0 + 3650 * DAY)], "vk token keeps the v1.{vk_id}.{exp}.{sig} shape")
expect(svc.vk_check_token(vtoken) == VK, "vk token verifies")
expect(svc.vk_check_token("v1.1234567890." + str(T0 + 3650 * DAY) + ".x") is None, "vk bad signature refused")
expect(svc.vk_check_token(perm_token) is None, "a Player ID token never passes the vk check")
expect(svc.check_token(vtoken) is None, "a vk token never passes the Player ID check")

_owned = [True]
def stub_owns(gc_uid):
    return _owned[0] and gc_uid == "777"
svc.owns_game = stub_owns

expect(svc.vkplay_revalidate(vtoken) == {"ok": False, "error": "not_linked"}, "vk: no binding -> not_linked")
svc.bind_page(VK, "777")
expect(svc.vkplay_revalidate(vtoken) == {"ok": True, "exp": T0 + 3650 * DAY}, "vk: bound + owned -> ok")
_owned[0] = False
expect(svc.vkplay_revalidate(vtoken) == {"ok": False, "error": "not_owned"}, "vk: refund -> not_owned")
def unreachable(gc_uid):
    raise OSError("down")
svc.owns_game = unreachable
expect(svc.vkplay_revalidate(vtoken) == {"ok": False, "error": "vkplay_unreachable"},
       "vk: VK Play down -> unreachable (the game must keep its state)")
svc.owns_game = stub_owns
expect(svc.get_binding(VK) == "777", "vk binding persisted in the shared db")

# --- combined startup answer -----------------------------------------------

reset()
_owned[0] = True
svc.bind_page(VK, "777")  # reset() wiped the vk binding the answer below relies on
observe(T0, {SUB: sub(2, "active", T0 + MONTH)})
expect(svc.playerid_revalidate("", "") == {"ok": False}, "combined: no token, no binding -> nothing")
svc.bind_code(SUB, CODE)
fresh = svc.playerid_revalidate(CODE, "")
expect(fresh["ok"] and fresh["level"] == 2 and not fresh["permanent"] and fresh["token"].startswith("v1.b" + SUB),
       "combined: a binding that landed mints a token (old silentCheck)")
kept = svc.playerid_revalidate(CODE, fresh["token"])
expect(kept == {"ok": True, "level": 2, "permanent": False, "exp": T0 + MONTH}, "combined: valid token keeps its level")
observe(T0 + MONTH, {SUB: sub(2, "active", T0 + 2 * MONTH)})
observe(T0 + 2 * MONTH + 3600, {})
perm = svc.playerid_revalidate(CODE, fresh["token"])
expect(perm["ok"] and perm["permanent"] and "token" in perm, "combined: lapsed token upgrades to a permanent one")
svc.bind_code(SUB, "RPD-ZZZZZ-ZZZZZ"); svc.bind_code(SUB, "RPD-YYYYY-YYYYY")
expect(svc.playerid_revalidate("RPD-XXXXX-XXXXX", "") == {"ok": False}, "combined: cap-rejected code -> nothing")

# --- over real HTTP: both legacy endpoint families from one handler -------

srv = ThreadingHTTPServer(("127.0.0.1", 0), svc.Handler)
import threading
threading.Thread(target=srv.serve_forever, daemon=True).start()
base = "http://127.0.0.1:%d" % srv.server_address[1]
def call(path, body=None):
    if body is None:
        req = base + path
    else:
        req = urllib.request.Request(base + path, data=json.dumps(body).encode("utf-8"),
                                     headers={"Content-Type": "application/json"})
    try:
        with urllib.request.urlopen(req, timeout=5) as r:
            body = r.read().decode("utf-8")
            return r.status, (json.loads(body) if r.headers.get_content_type() == "application/json" else body)
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read().decode("utf-8"))

expect(call("/rpd/playerid/ping")[1]["ok"], "http: /rpd/playerid/ping")
expect(call("/rpd/vkplay/ping")[1]["ok"], "http: /rpd/vkplay/ping answered by the merged process")
expect(call("/rpd/entitlements/ping")[1] == {"ok": True, "vk_configured": True, "crypto": ["btc", "ton"]},
       "http: /rpd/entitlements/ping lists the configured coins")
st, r = call("/rpd/entitlements/revalidate", {"code": CODE, "playerid": perm["token"], "vkplay": vtoken})
expect(st == 200 and r["playerid"]["permanent"] and r["vkplay"]["ok"], "http: one call answers both grants")
expect(call("/rpd/vkplay/verify?token=" + vtoken)[1]["ok"], "http: legacy GET /rpd/vkplay/verify still works")
expect(call("/rpd/playerid/verify", {"token": perm["token"]})[1]["permanent"], "http: legacy POST /rpd/playerid/verify still works")
expect(call("/rpd/vkplay/poll?nonce=AAAA")[1] == {"ok": False}, "http: /rpd/vkplay/poll without a grant")
expect(call("/rpd/nowhere")[0] == 404, "http: unknown path -> 404")
# --- crypto: a tier bought with TON or Bitcoin ------------------------------

CCODE = "RPDZZZZZZZZZZ"  # the paying player's code
OCODE = "RPDYYYYYYYYYY"  # someone else's
TON_RAW = "0:" + "ab" * 32
real_crypto_get = svc.crypto_get
chain = {"ton": {}, "btc": {}, "tip": 800000}


class ChainDown(urllib.error.HTTPError):
    def __init__(self, code):
        urllib.error.HTTPError.__init__(self, "https://chain", code, "chain", {}, None)


def fake_crypto_get(url, timeout=15.0):
    if "rates?tokens=ton" in url:
        return {"rates": {"TON": {"prices": {"USD": 2.0, "RUB": 200.0}}}}
    if "mempool.space/api/v1/prices" in url:
        return {"USD": 100000}
    if "mempool.space/api/blocks/tip/height" in url:
        return chain["tip"]
    if "/v2/accounts/" in url:
        return {"address": TON_RAW}
    if "mempool.space/api/tx/" in url:
        txid = url.rsplit("/", 1)[1]
        if txid not in chain["btc"]:
            raise ChainDown(404)
        return chain["btc"][txid]
    if "/v2/blockchain/transactions/" in url:
        txid = url.rsplit("/", 1)[1]
        if txid not in chain["ton"]:
            raise ChainDown(404)
        return chain["ton"][txid]
    raise AssertionError("unexpected url " + url)


def ton_msg(units, dest=TON_RAW):
    return {"destination": {"address": dest}, "value": {"value": str(units)}}


def ton_tx(txid, msgs, field="out_msgs", utime=1_800_000_100, in_progress=False):
    chain["ton"][txid] = {field: msgs, "utime": utime, "in_progress": in_progress}


def btc_tx(txid, sats, confirmed=True, height=799999):
    chain["btc"][txid] = {
        "status": {"confirmed": confirmed, "block_height": height, "block_time": 1_800_000_100},
        "vout": [{"value": sats, "scriptpubkey_address": svc.CRYPTO_ADDRESSES["btc"]}]}


def claim(code, coin, txid, level):
    return call("/rpd/entitlements/crypto/claim", {"code": code, "coin": coin, "txid": txid, "level": level})


svc.crypto_get = fake_crypto_get
reset()
with svc._db_lock:
    svc.db().execute("DELETE FROM crypto_payments")
    svc.db().execute("DELETE FROM crypto_grants")
    svc.db().commit()

# rub: ton = 200, btc = 100000 x (200 / 2) = 10 000 000
st, off = call("/rpd/entitlements/crypto/offer?code=%s&coin=ton&level=1" % CCODE)
expect(st == 200 and off["ok"] and off["address"] == svc.CRYPTO_ADDRESSES["ton"]
       and off["units"] == 99 / 200.0 * 1e9 // 1 + 1 and off["min_units"] == int(off["units"] * 0.9),
       "offer: TON amount for the Silver price, rounded up, with the rate tolerance")
st, off = call("/rpd/entitlements/crypto/offer?code=%s&coin=btc&level=2" % CCODE)
expect(st == 200 and off["units"] == 249 / 1e7 * 1e8 // 1 + 1, "offer: Bitcoin amount for the Gold price")
st, off = call("/rpd/entitlements/crypto/offer?code=%s&coin=doge&level=1" % CCODE)
expect(st == 400 and off["error"] == "bad_params", "offer: unknown coin refused")
st, raw = call("/rpd/entitlements/crypto")
expect(st == 200 and "Player ID" in raw and "/rpd/entitlements/crypto/claim" in raw,
       "page: the claim form is served")

units = int(call("/rpd/entitlements/crypto/offer?code=%s&coin=ton&level=1" % CCODE)[1]["units"])
# --- first payment ------------------------------------------------------------
TX1 = "11" * 32
ton_tx(TX1, [ton_msg(units)])
st, r = claim(CCODE, "ton", TX1, 1)
expect(st == 200 and r["ok"] and r["status"] == "granted" and r["level"] == 1 and r["payments"] == 1
       and not r["permanent"] and r["exp"] > int(time.time()) + 29 * DAY,
       "claim: a TON payment to our address buys 30 days of the tier")
expect(svc.binding_for(CCODE)[0] == svc.crypto_sub_id(CCODE) and svc.binding_for(CCODE)[1] == 1,
       "claim: the paying code is bound to the crypto grant")
st, chk = call("/rpd/playerid/check", {"id": CCODE})
expect(st == 200 and chk["ok"] and chk["level"] == 1 and chk["token"].startswith("v1.bc"),
       "claim: the ordinary Player ID check mints a token for the crypto grant")
st, chk = call("/rpd/playerid/check", {"id": OCODE})
expect(st == 403, "claim: a code that did not pay gets nothing")

# --- idempotence / reuse ------------------------------------------------------
st, r2 = claim(CCODE, "ton", TX1, 1)
expect(st == 200 and r2["ok"] and r2["payments"] == 1, "claim: the same transaction re-claimed by the same code changes nothing")
st, r3 = claim(OCODE, "ton", TX1, 1)
expect(st == 409 and r3["error"] == "already_used", "claim: the same transaction cannot be used by another code")

# --- refusals -----------------------------------------------------------------
ton_tx("22" * 32, [ton_msg(int(units * 0.5))])
st, r = claim(CCODE, "ton", "22" * 32, 1)
expect(st == 409 and r["status"] == "underpaid", "claim: half the price is refused")
ton_tx("33" * 32, [ton_msg(units, dest="0:" + "cd" * 32)])
st, r = claim(CCODE, "ton", "33" * 32, 1)
expect(st == 409 and r["status"] == "bad_destination", "claim: a payment to another address is refused")
ton_tx("44" * 32, [ton_msg(units)], in_progress=True)
st, r = claim(CCODE, "ton", "44" * 32, 1)
expect(st == 200 and r["status"] == "pending", "claim: an unfinished TON transaction is pending")
st, r = claim(CCODE, "ton", "55" * 32, 1)
expect(st == 409 and r["status"] == "not_found", "claim: an unknown transaction is not found")
ton_tx("66" * 32, [ton_msg(units)], field="in_msgs")
st, r = claim(CCODE, "ton", "66" * 32, 1)
expect(st == 200 and r["ok"] and r["payments"] == 2 and r["permanent"],
       "claim: our side of the same message counts too, and the second payment is permanent")
st, chk = call("/rpd/playerid/check", {"id": CCODE})
expect(chk["permanent"] and chk["exp"] > int(time.time()) + 9 * 365 * DAY
       and svc.check_token(chk["token"])[3] is True,
       "claim: the permanent grant mints a token carrying the permanent marker")
expect(svc.permanent_levels().get(svc.crypto_sub_id(CCODE)) == 1, "claim: the permanent verdict rides the snapshot")
st, r = claim(CCODE, "ton", "not-a-hash", 1)
expect(st == 400 and r["error"] == "bad_params", "claim: a malformed transaction id is refused")
st, r = claim(CCODE, "ton", "77" * 32, 9)
expect(st == 400 and r["error"] == "bad_params", "claim: an unknown tier is refused")

# --- bitcoin: needs a confirmation --------------------------------------------
reset()
with svc._db_lock:
    svc.db().execute("DELETE FROM crypto_payments")
    svc.db().execute("DELETE FROM crypto_grants")
    svc.db().commit()
btc_units = call("/rpd/entitlements/crypto/offer?code=%s&coin=btc&level=1" % CCODE)[1]["units"]
chain["tip"] = 800000
btc_tx("aa" * 32, btc_units, confirmed=False, height=0)
st, r = claim(CCODE, "btc", "aa" * 32, 1)
expect(st == 200 and r["status"] == "pending", "btc: an unconfirmed transaction is pending")
btc_tx("aa" * 32, btc_units, confirmed=True, height=800000)  # in the tip block = 1 confirmation
st, r = claim(CCODE, "btc", "aa" * 32, 1)
expect(st == 200 and r["ok"] and r["payments"] == 1, "btc: a transaction in a block grants the tier")
btc_tx("bb" * 32, btc_units, confirmed=True, height=799990)
chain["tip"] = 800000
btc_tx("bb" * 32, btc_units, confirmed=True, height=799990)
btc_tx("bb" * 32, btc_units, confirmed=True, height=799990)
st, r = claim(CCODE, "btc", "bb" * 32, 1)
expect(st == 200 and r["ok"] and r["permanent"], "btc: second payment from the same code is permanent")
st, chk = call("/rpd/entitlements/revalidate", {"code": CCODE})
expect(chk["playerid"]["ok"] and chk["playerid"]["permanent"], "btc: the combined startup call honours the crypto grant")

# --- the grant travels like a subscriber --------------------------------------
snap = svc.snapshot_dict()
expect(snap.get(svc.crypto_sub_id(CCODE), {}).get("status") == "active"
       and snap[svc.crypto_sub_id(CCODE)]["level"] == 1,
       "snapshot: a crypto grant is part of the subscriber list the peer pulls")
svc.update_tenure({}, int(time.time()))
svc.refresh_crypto_subs()
expect(svc.entitlement_for(svc.crypto_sub_id(CCODE))[1] is True,
       "tenure: a Boosty snapshot update never drops a crypto permanent")

# --- the peer relays the primary's verdict, including non-2xx ones ------------
class FakeResp:
    def __init__(self, status, body):
        self.status, self._body = status, json.dumps(body).encode("utf-8")

    def read(self):
        return self._body

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False


def fake_urlopen(req, timeout=30):
    if b'"txid"' in (req.data or b"") and b"abab" in req.data:
        raise urllib.error.HTTPError(req.full_url, 409, "Conflict", {},
                                     io.BytesIO(json.dumps({"ok": False, "status": "not_found"}).encode()))
    return FakeResp(200, {"ok": True, "status": "granted"})


real_urlopen, real_peers = svc.urllib.request.urlopen, list(svc.PEERS)
svc.urllib.request.urlopen, svc.PEERS = fake_urlopen, ["https://primary.invalid"]
try:
    expect(svc.is_primary() is False, "peer: a host with PEERS configured is not the primary")
    st, body = svc.forward_to_primary("/rpd/entitlements/crypto/claim", {"txid": "abab"})
    expect(st == 409 and body["status"] == "not_found", "peer: the primary's 409 verdict is relayed as such")
    st, body = call("/rpd/entitlements/crypto/claim", {"code": CCODE, "coin": "ton", "txid": "ab" * 32, "level": 1})
    expect(st == 409 and body["status"] == "not_found", "peer: the claim route forwards and returns the primary's answer")
finally:
    svc.urllib.request.urlopen, svc.PEERS = real_urlopen, real_peers

svc.crypto_get = real_crypto_get


# --- inbox: the live dialog shape binds codes, our own replies are ignored ----
def last_msg(text, author=int(SUB)):
    return {"id": 58138376, "authorId": author, "dialogId": 7414682,
            "data": [{"type": "text", "modificator": "",
                      "content": json.dumps([text, "unstyled", []])},
                     {"type": "text", "modificator": "BLOCK_END", "content": ""}]}

def dialog(text, author=int(SUB)):
    return {"id": 7414682, "unreadMsgCount": 1, "lastMessage": last_msg(text, author),
            "chatmate": {"id": author, "name": "x"}}

expect(svc.dialog_text(last_msg("RPD-AAAAA-BBBBB")) == "RPD-AAAAA-BBBBB", "inbox: dialog text decoded from lastMessage.data")
expect(svc.dialog_text({"content": "plain"}) == "plain", "inbox: a flat text field still reads")
expect(svc.dialog_text({}) == "", "inbox: no message -> no text")

inbox, sent = [], []
real_boosty_api, real_reply = svc.boosty_api, svc.reply_dialog
svc.boosty_api = lambda path, params=None: {"data": inbox} if path == "/v1/dialog/" else real_boosty_api(path, params)
svc.reply_dialog = lambda target, text: sent.append((target, text)) or True
try:
    reset()
    observe(T0, {SUB: sub(2, "active", T0 + MONTH)})
    inbox[:] = [dialog("RPD-QQQQQ-WWWWW")]
    svc.scan_dialogs()
    expect(svc.binding_for("RPDQQQQQWWWWW")[0] == SUB, "inbox: an active subscriber's code gets bound from the live dialog shape")
    expect(sent == [], "inbox: a plain code binds silently")

    inbox[:] = [dialog("please unbind", author=svc.BLOG_OWNER_ID)]
    svc.scan_dialogs()
    expect(sent == [] and svc.binding_for("RPDQQQQQWWWWW")[0] == SUB, "inbox: our own reply as the last message is never parsed")

    inbox[:] = [dialog("unbind")]
    svc.scan_dialogs()
    expect(len(sent) == 1 and sent[0][0] == "7414682" and "Unlinked" in sent[0][1], "inbox: 'unbind' from the subscriber drops the binding and answers in that dialog")
    svc.scan_dialogs()
    expect(len(sent) == 1, "inbox: a handled message is not answered twice")

    inbox[:] = [dialog("anything")]
    for i in range(3):
        svc.bind_code(SUB, "RPD%05d00000" % i)
    inbox[0] = dialog("RPD-EEEEE-FFFFF")
    sent.clear()
    svc.scan_dialogs()
    expect(len(sent) == 1 and "Three devices" in sent[0][1], "inbox: the fourth code hits the cap and is told so")
finally:
    svc.boosty_api, svc.reply_dialog = real_boosty_api, real_reply

# the reply write: the shape the Boosty web client sends (a plain text field is a 400)
seen_reqs = []
class _R:
    status = 200
    def __enter__(self): return self
    def __exit__(self, *exc): return False
    def read(self): return b"{}"
def reply_urlopen(req, timeout=30):
    seen_reqs.append((req.full_url, req.get_header("Content-type"), req.data))
    return _R()
svc._tokens.update(access="tok", refresh="")
svc.urllib.request.urlopen, svc.PEERS = reply_urlopen, []
try:
    expect(svc.reply_dialog("7414682", "Linked RPD-AAAAA-BBBBB. In the game, tap Check.") is True, "reply: sent")
    url, ctype, data = seen_reqs[-1]
    form = dict(urllib.parse.parse_qsl(data.decode("utf-8")))
    expect(url.endswith("/v1/dialog/7414682/message") and ctype == "application/x-www-form-urlencoded", "reply: form POST to the dialog")
    expect(form["teaser_data"] == "[]" and json.loads(form["data"]) == [
        {"type": "text", "content": json.dumps(["Linked RPD-AAAAA-BBBBB. In the game, tap Check.", "unstyled", []]), "modificator": ""},
        {"type": "text", "content": "", "modificator": "BLOCK_END"}], "reply: data blocks exactly as the web client sends them")
finally:
    svc.urllib.request.urlopen, svc.PEERS = real_urlopen, real_peers

# --- manual grants over HTTP -------------------------------------------------
reset()
GC = "RPD-GGGGG-HHHHH"
os.environ["RPD_PLAYERID_ADMIN_TOKEN"] = "admin-test"
svc.ADMIN_TOKEN = "admin-test"
auth = {"Authorization": "Bearer admin-test"}
def admin(path, body, headers=auth):
    req = urllib.request.Request(base + path, data=json.dumps(body).encode("utf-8"), headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=5) as r:
            return r.status, json.loads(r.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        return e.code, json.loads(e.read().decode("utf-8"))

before = call("/rpd/playerid/ping")[1]["subscribers"]
st, r = admin("/rpd/playerid/grant", {"code": GC, "level": 2, "days": 365})
exp = int(time.time()) + 365 * DAY
expect(st == 200 and r["ok"] and r["level"] == 2 and abs(r["exp"] - exp) < 5, "grant: a year of Gold by Player ID")
chk = call("/rpd/playerid/check", {"id": GC})[1]
expect(chk["ok"] and chk["level"] == 2 and not chk["permanent"], "grant: /check answers the granted level at once (no restart)")
expect(admin("/rpd/playerid/grant", {"code": GC, "level": 2, "days": 365}, {"Authorization": "Bearer nope"})[0] == 403,
       "grant: wrong admin token -> 403")
expect(admin("/rpd/playerid/grant", {"code": GC, "level": 9, "days": 30})[0] == 400, "grant: unknown level -> 400")
expect(admin("/rpd/playerid/grant", {"code": GC, "level": 2, "days": 0})[0] == 400, "grant: non-positive term -> 400")
expect(admin("/rpd/playerid/grant", {"code": "nope", "level": 2, "days": 30})[0] == 400, "grant: not a code -> 400")
expect(call("/rpd/playerid/ping")[1]["subscribers"] > before, "grant: counts as a subscriber")
st, r = admin("/rpd/playerid/grant", {"code": GC, "level": 3, "permanent": True})
expect(st == 200 and call("/rpd/playerid/check", {"id": GC})[1]["permanent"], "grant: re-grant replaces the term (permanent Ruby)")
observe(T0, {})  # a Boosty snapshot refresh must not drop it
svc.refresh_crypto_subs()
expect(svc.entitlement_for(svc.crypto_sub_id(GC))[0] == 3, "grant: survives a Boosty snapshot refresh")
observe(T0, {SUB: sub(2, "active", T0 + MONTH)})
svc.bind_code(SUB, CODE)
expect(admin("/rpd/playerid/grant", {"code": CODE, "level": 2, "days": 30})[0] == 409, "grant: a code bound to a real subscriber -> 409")
expect(admin("/rpd/playerid/revoke", {"code": GC})[0] == 200 and call("/rpd/playerid/check", {"id": GC})[1] == {"ok": False, "error": "no_binding"},
       "revoke: drops the manual grant")
expect(admin("/rpd/playerid/revoke", {"code": GC})[0] == 404, "revoke: nothing left -> 404")
expect(admin("/rpd/playerid/revoke", {"code": CODE})[0] == 404, "revoke: never touches a subscriber's binding")
svc.ADMIN_TOKEN = ""
expect(call("/rpd/playerid/grant", {"code": GC, "level": 1, "days": 30})[0] == 404, "grant: no admin token configured -> no endpoint")
svc.ADMIN_TOKEN = "admin-test"

# --- the peer carries the primary's grants -------------------------------------
real_urlopen, real_peers = svc.urllib.request.urlopen, list(svc.PEERS)
admin("/rpd/playerid/grant", {"code": GC, "level": 2, "days": 30})
snapshot = {"ok": True, "ts": int(time.time()), "subs": svc.snapshot_dict(), "binds": svc.bindings_dict(),
            "crypto": svc.crypto_grants_dict(), "perm": svc.permanent_levels()}
def fake_urlopen(req, timeout=30, data=snapshot):
    if req.full_url.startswith(base):  # the test's own call goes to the real server
        return real_urlopen(req, timeout=timeout)
    if req.full_url.endswith("/rpd/playerid/grant"):
        return FakeResp(200, {"ok": True, "relayed": True})
    return FakeResp(200, data)
try:
    svc.urllib.request.urlopen, svc.PEERS = fake_urlopen, ["https://primary.invalid"]
    svc.db().execute("DELETE FROM crypto_grants"); svc.db().commit()  # a peer never writes grants
    svc.refresh_crypto_subs()   # the peer's own table is empty: this is what wiped pulled grants
    expect(svc.entitlement_for(svc.crypto_sub_id(GC)) is None, "peer: no local grant row -> nothing before the pull")
    expect(svc.pull_peer_snapshot() is True, "peer: snapshot pulled")
    expect(svc.entitlement_for(svc.crypto_sub_id(GC)) == (2, False, snapshot["crypto"][svc.crypto_sub_id(GC)][1]),
           "peer: the primary's grant survives the pull (was wiped by refresh_crypto_subs)")
    gone = dict(snapshot, crypto={k: v for k, v in snapshot["crypto"].items() if k != svc.crypto_sub_id(GC)})
    fake_urlopen.__defaults__ = (30, gone)
    svc.pull_peer_snapshot()
    expect(svc.entitlement_for(svc.crypto_sub_id(GC)) is None, "peer: a revoked grant leaves with the next pull")
    svc.refresh_crypto_subs()
    expect(svc.entitlement_for(svc.crypto_sub_id(GC)) is None, "peer: the revoked grant stays gone")
    fake_urlopen.__defaults__ = (30, snapshot)  # the primary's view after it granted again
    st, r = admin("/rpd/playerid/grant", {"code": GC, "level": 2, "days": 30})
    expect(st == 200 and r.get("relayed") and svc.entitlement_for(svc.crypto_sub_id(GC)) is not None,
           "peer: grant calls relay to the primary and re-pull so the grant is live on the peer at once")
    st, r = admin("/rpd/playerid/grant", {"code": GC, "level": 2, "days": 30}, {"Authorization": "Bearer nope"})
    expect(st == 200, "peer: the admin token is not checked on the peer, the primary's verdict is relayed")
finally:
    svc.urllib.request.urlopen, svc.PEERS = real_urlopen, real_peers

# ...including its tenure row: a permanent grant that is revoked later must not
# stay permanent on the peer through the row an earlier pull planted
admin("/rpd/playerid/grant", {"code": GC, "level": 4, "permanent": True})
perm_snapshot = {"ok": True, "ts": int(time.time()), "subs": svc.snapshot_dict(), "binds": svc.bindings_dict(),
                 "crypto": svc.crypto_grants_dict(), "perm": svc.permanent_levels()}
svc.urllib.request.urlopen, svc.PEERS = fake_urlopen, ["https://primary.invalid"]
try:
    fake_urlopen.__defaults__ = (30, perm_snapshot)
    svc.pull_peer_snapshot()
    expect(svc.entitlement_for(svc.crypto_sub_id(GC))[1] is True, "peer: a permanent grant arrives with its tenure row")
    fake_urlopen.__defaults__ = (30, dict(perm_snapshot, crypto={}, perm={}, binds={}))  # revoked on the primary
    svc.pull_peer_snapshot()
    expect(svc.entitlement_for(svc.crypto_sub_id(GC)) is None, "peer: a revoked permanent grant does not stay permanent via a stale tenure row")
    expect(svc.db().execute("SELECT 1 FROM bindings WHERE code = ?", ("RPDGGGGGHHHHH",)).fetchone() is None,
           "peer: the revoked grant's binding row leaves with it")
finally:
    fake_urlopen.__defaults__ = (30, snapshot)
    svc.urllib.request.urlopen, svc.PEERS = real_urlopen, real_peers

srv.shutdown()

print("\n%d checks passed" % _checks)
