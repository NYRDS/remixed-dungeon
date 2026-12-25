#!/usr/bin/env python3
"""The LanguageTool spell-check worker for the l10n site.

The site host (.35) cannot reach the local LanguageTool (it lives on the
tun1/vtrm5 side); this worker runs on a host that can, pulls pending variants
from the site's spell queue, checks them against LanguageTool (picky level)
and posts the findings back. Submit-tier findings: a LanguageTool hit is a
`warning` - stored, blocks acceptance until a maintainer overrides (or a
better variant wins).

Map the locale to LanguageTool's language ids; unknown locales are skipped
(info finding). Run it from cron every few minutes:
    python3 spellcheck_worker.py --site https://l10n.nyrds.net --token T
"""

import argparse
import json
import sys
import time
import urllib.parse
import urllib.request

LT_LANG = {
    "en": "en-US", "ru": "ru-RU", "de": "de-DE", "el": "el-GR", "es": "es-ES",
    "fr": "fr-FR", "hu": "hu-HU", "it": "it-IT", "nl": "nl-NL", "pl": "pl-PL",
    "pt-rBR": "pt-BR", "tr": "tr-TR", "uk": "uk-UA", "vi": "vi-VN",
    "ar": "ar", "he": "he-IL", "ja": "ja-JP", "ko": "ko-KR",
    "zh-rCN": "zh-CN", "zh-rTW": "zh-TW",
    # ja/ko/zh LanguageTool support is thin; it still runs rule-based checks
    "in": "id-ID", "ms": "ms-MY",
}


def http_json(url, params=None, data=None, timeout=60):
    if params:
        url = url + ("&" if "?" in url else "?") + urllib.parse.urlencode(params)
    body = None
    headers = {"Accept": "application/json"}
    if data is not None:
        body = urllib.parse.urlencode(data).encode()
        headers["Content-Type"] = "application/x-www-form-urlencoded"
    req = urllib.request.Request(url, data=body, headers=headers)
    with urllib.request.urlopen(req, timeout=timeout) as r:
        return json.loads(r.read().decode("utf-8"))


def lt_check(endpoint, lang_lt, text):
    """LanguageTool /v2/check, picky level -> findings."""
    data = {
        "text": text,
        "language": lang_lt,
        "level": "picky",
        "enabledOnly": "false",
    }
    r = http_json(endpoint, data=data)
    out = []
    for m in r.get("matches", []):
        rule = m.get("rule", {})
        out.append({
            "check": "spell",
            "severity": "warning",
            "message": f"{rule.get('id', '?')}: {m.get('message', '')[:200]}",
            "offset": m.get("offset"),
            "context": (m.get("context") or {}).get("text", "")[:80],
        })
    return out


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--site", default="https://l10n.nyrds.net")
    ap.add_argument("--token", required=True, help="a maintainer identity token")
    ap.add_argument("--lt", default="http://10.10.10.43:8010",
                    help="the local LanguageTool base url")
    ap.add_argument("--limit", type=int, default=20)
    ap.add_argument("--loop", type=int, default=0,
                    help="keep running, sleep N seconds between rounds")
    args = ap.parse_args()

    while True:
        try:
            q = http_json(args.site.rstrip("/") + "/api/spell_queue",
                          {"limit": args.limit, "token": args.token})
            items = q.get("queue", [])
        except Exception as e:  # noqa: BLE001
            print(f"queue pull failed: {e}", file=sys.stderr)
            items = []
        for it in items:
            lang, key, body, variant = it["lang"], it["key"], it["body"], it["hash"]
            lang_lt = LT_LANG.get(lang)
            if lang_lt is None:
                findings = [{"check": "spell", "severity": "info",
                             "message": f"no LanguageTool mapping for {lang}"}]
            else:
                try:
                    # markup the checker cannot parse: slots, printf, html tags
                    import re
                    plain = re.sub(r"\{[^}]*\}|%[\w$.\d]*|<[^>]+>", " x ", body)
                    findings = lt_check(args.lt.rstrip("/") + "/v2/check",
                                        lang_lt, plain)
                except Exception as e:  # noqa: BLE001
                    findings = [{"check": "spell", "severity": "info",
                                 "message": f"LanguageTool unreachable: {e}"}]
            try:
                http_json(args.site.rstrip("/") + "/api/spell_report",
                          {"variant": variant, "token": args.token,
                           "findings": json.dumps(findings, ensure_ascii=False)})
                print(f"{lang}/{key} {variant[:10]}: {len(findings)} findings")
            except Exception as e:  # noqa: BLE001
                print(f"report post failed: {e}", file=sys.stderr)
        if not args.loop or not items:
            if not args.loop:
                break
        time.sleep(args.loop if args.loop else 0)
    return 0


if __name__ == "__main__":
    sys.exit(main())
