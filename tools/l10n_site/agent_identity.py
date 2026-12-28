#!/usr/bin/env python3
"""Ensure this agent has a usable l10n.nyrds.net identity token.

Resolution order:
  1. L10N_TOKEN environment variable (when non-empty)
  2. ~/.config/l10n/token (or L10N_TOKEN_FILE / L10N_CONFIG_DIR overrides)
  3. claim a new identity via GET /api/identity?name=<name>, then save the
     token and recovery token under ~/.config/l10n/ with mode 600

Prints only the identity name and standing (never a token). Exit 0 when a
usable token is available.

Usage:
    python3 tools/l10n_site/agent_identity.py [--site URL] [--name NAME]
"""

import argparse
import json
import os
import re
import socket
import sys
import urllib.error
import urllib.parse
import urllib.request


DEFAULT_SITE = os.environ.get("L10N_SITE", "https://l10n.nyrds.net")
CONFIG_DIR = (os.environ.get("L10N_CONFIG_DIR")
              or os.path.join(os.path.expanduser("~"), ".config", "l10n"))
TOKEN_FILE = os.environ.get("L10N_TOKEN_FILE") or os.path.join(CONFIG_DIR, "token")
RECOVERY_FILE = (os.environ.get("L10N_RECOVERY_FILE")
                 or os.path.join(CONFIG_DIR, "recovery_token"))


def read_secret(path):
    try:
        with open(path, encoding="utf-8") as f:
            return f.read().strip()
    except OSError:
        return ""


def write_secret(path, value):
    directory = os.path.dirname(os.path.abspath(path))
    os.makedirs(directory, mode=0o700, exist_ok=True)
    try:
        os.chmod(directory, 0o700)
    except OSError:
        pass
    fd = os.open(path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as f:
            f.write(value.strip() + "\n")
        os.chmod(path, 0o600)
    except Exception:
        try:
            os.close(fd)
        except OSError:
            pass
        raise


def request_json(site, path, params=None, token=None, timeout=30):
    url = site.rstrip("/") + path
    if params:
        url += "?" + urllib.parse.urlencode(params)
    headers = {"Accept": "application/json"}
    if token:
        headers["X-L10n-Token"] = token
    req = urllib.request.Request(url, headers=headers)
    try:
        with urllib.request.urlopen(req, timeout=timeout) as r:
            return json.loads(r.read().decode("utf-8"))
    except urllib.error.HTTPError as e:
        body = e.read().decode("utf-8", "replace")
        detail = body
        try:
            payload = json.loads(body)
            detail = payload.get("message") or payload.get("error") or body
        except Exception:
            pass
        raise RuntimeError(f"HTTP {e.code}: {detail[:300]}") from None
    except Exception as e:
        raise RuntimeError(str(e)) from None


def identity_for(site, token):
    data = request_json(site, "/api/identity_view", token=token)
    ident = data.get("identity")
    if isinstance(ident, dict) and ident.get("name"):
        return ident
    return None


def default_name():
    host = re.sub(r"[^a-z0-9_-]+", "-", socket.gethostname().lower()).strip("-")
    host = host[:16] or "agent"
    return f"agent-{host}-{os.urandom(4).hex()}"[:32]


def claim(site, name):
    name = name.strip().lower()
    if not re.fullmatch(r"[a-z0-9_-]{1,32}", name):
        raise RuntimeError("identity name must be 1-32 chars of a-z 0-9 _ -")
    return request_json(site, "/api/identity", {
        "name": name,
        "request_id": f"agent-claim-{name}",
    })


def main():
    ap = argparse.ArgumentParser(
        description="Resolve or self-register an l10n.nyrds.net agent identity.")
    ap.add_argument("--site", default=DEFAULT_SITE)
    ap.add_argument("--name", default=os.environ.get("L10N_AGENT_NAME", ""))
    args = ap.parse_args()

    env_token = os.environ.get("L10N_TOKEN", "").strip()
    if env_token:
        try:
            ident = identity_for(args.site, env_token)
        except RuntimeError as e:
            print(f"l10n identity: could not validate L10N_TOKEN: {e}", file=sys.stderr)
            return 1
        if ident:
            print(f"identity: {ident['name']} ({ident.get('standing', '?')}); "
                  "token from L10N_TOKEN")
            return 0
        print("l10n identity: L10N_TOKEN was rejected by the site; fix or unset it",
              file=sys.stderr)
        return 1

    stored_token = read_secret(TOKEN_FILE)
    if stored_token:
        try:
            ident = identity_for(args.site, stored_token)
        except RuntimeError as e:
            print(f"l10n identity: could not validate stored token: {e}", file=sys.stderr)
            return 1
        if ident:
            print(f"identity: {ident['name']} ({ident.get('standing', '?')}); "
                  f"token from {TOKEN_FILE}")
            return 0
        print(f"l10n identity: stored token {TOKEN_FILE} was rejected; "
              "remove it to claim a new identity", file=sys.stderr)
        return 1

    out = None
    if args.name:
        try:
            out = claim(args.site, args.name)
        except RuntimeError as e:
            print(f"l10n identity: registration failed: {e}", file=sys.stderr)
            return 1
    else:
        last_error = None
        for _ in range(3):
            try:
                out = claim(args.site, default_name())
                break
            except RuntimeError as e:
                last_error = e
                if "HTTP 409" not in str(e) and "name_taken" not in str(e):
                    break
        if out is None:
            print(f"l10n identity: registration failed: {last_error}", file=sys.stderr)
            return 1

    token = (out.get("token") or "").strip()
    recovery = (out.get("recovery_token") or "").strip()
    if not token:
        print("l10n identity: claim response carried no token", file=sys.stderr)
        return 1
    try:
        write_secret(TOKEN_FILE, token)
        if recovery:
            write_secret(RECOVERY_FILE, recovery)
    except OSError as e:
        print(f"l10n identity: could not save token: {e}", file=sys.stderr)
        return 1
    print(f"identity: {out.get('identity', '?')} "
          f"({out.get('standing', 'pending')}); new token stored in {TOKEN_FILE}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
