#!/usr/bin/env python3
"""The git -> site source sync job (docs/l10n-site-design.md, Living with git).

Runs on a host with a clone of the game repo (mike-ai), after a pull: packs
the current values-*/strings_all.xml of all locales into a gzipped snapshot
and POSTs it to /api/source_sync. The site diffs: new keys, changed EN
(marks translations stale with the diff shown), removed keys, and - during
the staged switch - how much the bots' direct commits diverge from the
site's accepted state.

The same payload is what the GitHub Action (l10n-source-sync.yml) sends;
this job is the cron path that does not need repo secrets.

Usage:
    python3 source_sync_job.py --repo ~/StudioProjects/remixed-dungeon \
        --site https://l10n.nyrds.net --token T [--skip-if-unchanged]
"""

import argparse
import base64
import gzip
import hashlib
import json
import os
import subprocess
import sys
import urllib.parse
import urllib.request

RES = "RemixedDungeon/src/main/res"


def locale_dirs(repo):
    res = os.path.join(repo, RES)
    out = []
    for d in sorted(os.listdir(res)):
        if d == "values":
            out.append(("en", d))
        elif d.startswith("values-") and os.path.isfile(
                os.path.join(res, d, "strings_all.xml")):
            out.append((d.replace("values-", ""), d))
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--repo", default=".")
    ap.add_argument("--site", default="https://l10n.nyrds.net")
    ap.add_argument("--token", required=True)
    ap.add_argument("--cache", default="",
                    help="a json cache of the last synced full state; the "
                         "diff baseline (first run sends everything)")
    ap.add_argument("--state", default="",
                    help="a state file; with --skip-if-unchanged, skip when "
                         "the snapshot hash did not change")
    ap.add_argument("--skip-if-unchanged", action="store_true")
    args = ap.parse_args()

    repo = os.path.abspath(args.repo)
    subprocess.run(["git", "-C", repo, "pull", "--rebase", "--quiet"],
                   capture_output=True, text=True)
    commit = subprocess.run(["git", "-C", repo, "rev-parse", "HEAD"],
                            capture_output=True, text=True).stdout.strip()

    locales = {}
    h = hashlib.sha256()
    for lang, d in locale_dirs(repo):
        with open(os.path.join(repo, RES, d, "strings_all.xml"), "rb") as f:
            raw = f.read()
        h.update(raw)
        import xml.etree.ElementTree as ET
        values = {}
        for e in ET.parse(os.path.join(repo, RES, d, "strings_all.xml")).getroot() \
                .findall("string"):
            if e.get("name"):
                values[e.get("name")] = e.text or ""
        locales[lang] = values

    # diff against the CACHE of what the site already received (the site's
    # accepted state plus what the sync sent so far) - no multi-MB pull over
    # the wire; a cache miss means the full snapshot goes through POST /mcp
    cache_path = args.cache
    current = {}
    if cache_path and os.path.exists(cache_path):
        with open(cache_path, encoding="utf-8") as f:
            current = json.load(f)
    diff = {}
    for lang, values in locales.items():
        cur = current.get(lang, {})
        d_ = {k: v for k, v in values.items() if cur.get(k) != v}
        if d_:
            diff[lang] = d_
    n_changed = sum(len(v) for v in diff.values())
    if n_changed == 0:
        print(f"in sync with the site at {commit[:10]}")
        if args.state:
            os.makedirs(os.path.dirname(args.state) or ".", exist_ok=True)
            with open(args.state, "w") as f:
                f.write(digest)
        return 0
    snapshot = {"commit": commit, "locales": diff,
                # a diff cannot declare removals - only a full snapshot may
                "full": not cache_path or not os.path.exists(cache_path)}
    print(f"diff vs cache: {n_changed} changed strings across "
          f"{len(diff)} locales")

    payload = base64.b64encode(gzip.compress(
        json.dumps(snapshot, ensure_ascii=False).encode("utf-8"))).decode()
    url = args.site.rstrip("/") + "/api/source_sync?" + urllib.parse.urlencode(
        {"token": args.token, "request_id": f"sync-{commit[:12]}",
         "payload": payload})
    if len(url) > 60000:
        # a big payload (a fresh site, or a wholesale file change): through
        # the one POST door, as an MCP call
        body = json.dumps({"jsonrpc": "2.0", "id": 1, "method": "source_sync",
                           "params": {"token": args.token,
                                      "request_id": f"sync-{commit[:12]}",
                                      "payload": payload}}).encode("utf-8")
        req = urllib.request.Request(
            args.site.rstrip("/") + "/mcp", data=body,
            headers={"Content-Type": "application/json"})
        with urllib.request.urlopen(req, timeout=600) as r:
            resp = json.loads(r.read().decode("utf-8"))
            if resp.get("error"):
                raise RuntimeError(f"site refused the sync: {resp['error']}")
            out = resp.get("result", {})
    else:
        req = urllib.request.Request(url)
        with urllib.request.urlopen(req, timeout=300) as r:
            out = json.loads(r.read().decode("utf-8"))
    if cache_path:
        # remember what the site has now received: the next run's diff baseline
        os.makedirs(os.path.dirname(os.path.abspath(cache_path)), exist_ok=True)
        merged = {lang: dict(values) for lang, values in current.items()}
        for lang, values in diff.items():
            merged.setdefault(lang, {}).update(values)
        with open(cache_path, "w", encoding="utf-8") as f:
            json.dump(merged, f, ensure_ascii=False)
    print(f"synced at {commit[:10]}: {json.dumps(out, ensure_ascii=False)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
