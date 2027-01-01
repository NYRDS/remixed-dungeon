#!/usr/bin/env python3
"""Hand out (or take back) a supporter tier for a Player ID code.

    tools/server/grant_tier.py RPD-XXXXX-XXXXX --level 2            # 30 days of Gold
    tools/server/grant_tier.py RPD-XXXXX-XXXXX --level 3 --days 365
    tools/server/grant_tier.py RPD-XXXXX-XXXXX --level 4 --permanent
    tools/server/grant_tier.py RPD-XXXXX-XXXXX --revoke             # manual grants only

Talks to POST /rpd/playerid/grant. Asked through the peer host first: it
relays to the primary and re-pulls at once, so the grant is live on both
hosts; the primary answers directly when the peer is down. The admin token
comes from RPD_PLAYERID_ADMIN_TOKEN
or ~/.config/rpd/entitlements_admin_token (the value in the primary's
/etc/default/rpd-playerid).
"""

import argparse
import json
import os
import sys
import urllib.error
import urllib.request

LEVELS = {1: "Silver", 2: "Gold", 3: "Ruby", 4: "Royal"}
HOSTS = ["https://ru.nyrds.net", "https://nyrds.net"]


def admin_token():
    token = os.environ.get("RPD_PLAYERID_ADMIN_TOKEN", "").strip()
    if not token:
        path = os.path.expanduser("~/.config/rpd/entitlements_admin_token")
        with open(path, encoding="utf-8") as f:
            token = f.read().strip()
    return token


def main():
    ap = argparse.ArgumentParser(description="grant a supporter tier to a Player ID")
    ap.add_argument("code", help="RPD-XXXXX-XXXXX")
    ap.add_argument("--level", type=int, choices=sorted(LEVELS), default=2)
    ap.add_argument("--days", type=int, default=30)
    ap.add_argument("--permanent", action="store_true")
    ap.add_argument("--revoke", action="store_true")
    ap.add_argument("--host", action="append", help="try this host (default: peer, then primary)")
    args = ap.parse_args()

    action = "revoke" if args.revoke else "grant"
    body = {"code": args.code}
    if action == "grant":
        body.update(level=args.level, days=args.days, permanent=args.permanent)
    token = admin_token()
    status, answer = 0, {}
    for host in args.host or HOSTS:
        req = urllib.request.Request(
            "%s/rpd/playerid/%s" % (host.rstrip("/"), action),
            data=json.dumps(body).encode("utf-8"),
            headers={"Content-Type": "application/json",
                     "Authorization": "Bearer " + token})
        try:
            with urllib.request.urlopen(req, timeout=30) as resp:
                status, answer = resp.status, json.loads(resp.read().decode("utf-8"))
        except urllib.error.HTTPError as err:
            status, answer = err.code, json.loads(err.read().decode("utf-8"))
        except OSError as exc:  # host unreachable - the next one may relay the same way
            sys.stderr.write("%s: %r\n" % (host, exc))
            continue
        break  # an answer is the primary's verdict, reach it through whichever host
    if status != 200:
        sys.stderr.write("%s failed: HTTP %d %s\n" % (action, status, json.dumps(answer)))
        return 1
    if action == "revoke":
        print("revoked %s" % answer["code"])
    else:
        term = "permanent" if answer["permanent"] else "%d day(s)" % args.days
        print("granted %s %s to %s" % (LEVELS[args.level], term, answer["code"]))
    return 0


if __name__ == "__main__":
    sys.exit(main())
