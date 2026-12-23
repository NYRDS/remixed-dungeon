#!/usr/bin/env python3
"""Battery for rpd_playerid_service.py: token shapes, bindings, and the
paid-months tenure rule that turns a supporter tier permanent.

Runs the service as a module against a scratch db (no network, no pollers):
    python3 tools/server/test_playerid_service.py
"""

import importlib.util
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

_spec = importlib.util.spec_from_file_location(
    "rpd_playerid_service", os.path.join(os.path.dirname(os.path.abspath(__file__)), "rpd_playerid_service.py"))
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

# --- one paid month, still subscribed: time-boxed ---------------------------

reset()
observe(T0, {SUB: sub(3, "active", T0 + MONTH)})
expect(tenure()["paid"] == 0 and tenure()["next_pay"] == T0 + MONTH, "first sight: nothing banked yet")
observe(T0 + MONTH, {SUB: sub(3, "active", T0 + 2 * MONTH)})
expect(tenure()["paid"] == 1 and not tenure()["permanent"], "second charge banks month 1")
expect(entitlement() == (3, False, T0 + 2 * MONTH), "still time-boxed until the next charge")

# --- month 2 runs out, subscription simply ends: permanent ------------------

observe(T0 + 2 * MONTH + 3600, {})  # gone from the list after the period ended
row = tenure()
expect(row["paid"] == 2 and row["permanent"] == 1, "lapse after a completed period banks month 2 -> permanent")
expect(entitlement() == (3, True, 0), "permanent tier survives the subscription ending")
expect(svc.check_token("v1.b" + SUB + ".1800000000.x") is None, "garbage still refused")
perm_token = svc.mint_token(SUB, int(time.time()) + svc.PERMANENT_TOKEN_S, True)
checked = svc.check_token(perm_token)
expect(checked is not None and checked[2:] == (3, True), "permanent token verifies with the stored level")

# --- refund / early pull: the open period never counts ----------------------

reset()
observe(T0, {SUB: sub(2, "active", T0 + MONTH)})
observe(T0 + MONTH, {SUB: sub(2, "active", T0 + 2 * MONTH)})
observe(T0 + MONTH + DAY, {})  # pulls the money back on day 31, long before day 60
for later in (T0 + MONTH + 10 * DAY, T0 + 2 * MONTH + 3600, T0 + 6 * MONTH):
    observe(later, {})
row = tenure()
expect(row["paid"] == 1 and not row["permanent"] and row["left_at"] == T0 + MONTH + DAY,
       "leaving before the paid period ends never banks it, however long we wait")
expect(entitlement() is None, "no entitlement without an active subscription")

# --- a returning subscriber does not get the gap for free -------------------

observe(T0 + 6 * MONTH, {SUB: sub(2, "active", T0 + 7 * MONTH)})
expect(tenure()["paid"] == 1 and tenure()["left_at"] == 0, "returning after a gap: gap months not counted")
observe(T0 + 7 * MONTH, {SUB: sub(2, "active", T0 + 8 * MONTH)})
row = tenure()
expect(row["paid"] == 2 and row["permanent"] == 1, "one more completed month after the return -> permanent")

# --- jump of several months in one observation ------------------------------

reset()
observe(T0, {SUB: sub(1, "active", T0 + MONTH)})
observe(T0 + 3 * MONTH, {SUB: sub(1, "active", T0 + 4 * MONTH)})
expect(tenure()["paid"] == 3 and tenure()["permanent"], "a 3-month nextPayTime jump banks 3 months")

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

print("\n%d checks passed" % _checks)
