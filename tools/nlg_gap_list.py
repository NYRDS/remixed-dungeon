#!/usr/bin/env python3
"""List the NLG data gaps the missing-string selector never offers.

`select_random_missing_string.py` works per string id translated from en; a kind
that lacks `<Kind>_Name_Indef` in fr or `<Kind>_Name_Gen` in pl is not a
missing translation (en carries no such key), so the periodic translation task
never reaches it.  This prints those gaps, per language, optionally as a random
working sample:

    python3 tools/nlg_gap_list.py                 # every gap, every language
    python3 tools/nlg_gap_list.py --sample 12     # 12 random gaps for one bot run
    python3 tools/nlg_gap_list.py --lang de --role Indef
"""

import argparse
import glob
import os
import random
import re
import sys

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(REPO, "RemixedDungeon/src/main/res")

# role -> languages that render it from a stored form or an article table
GAPS = {
    "Indef": ["de", "el", "es", "fr", "it", "nl", "pt-rBR"],
    "Gen": ["pl", "ru", "uk"],
    "Dat": ["de"],
}
# kinds whose article is a proper name or a title, never inflected
SKIP = {"Hero", "BellaNPC", "BlackSkull", "HeartOfDarkness"}

STRING = re.compile(r'<string name="([^"]+)"[^>]*>(.*?)</string>', re.S)


def strings(path):
    if not os.path.exists(path):
        return {}
    return {m.group(1): m.group(2)
            for m in re.finditer(r'<string name="([^"]+)"[^>]*>(.*?)</string>',
                                 open(path, encoding="utf-8").read(), re.S)}


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--lang", help="one locale folder suffix (values-<lang>)")
    ap.add_argument("--role", help="one stored-form role")
    ap.add_argument("--sample", type=int, default=0,
                    help="print a random sample of N gaps instead of the full list")
    ap.add_argument("--seed", help="random seed, for a reproducible sample")
    args = ap.parse_args()
    if args.seed:
        random.seed(args.seed)

    en = strings(os.path.join(RES, "values/strings_all.xml"))
    # the named beings: en carries no <Kind>_Gender (a genderless language),
    # the kinds are the mob descriptors (nlg_forms.being_kinds)
    kinds = sorted(os.path.splitext(os.path.basename(f))[0]
                   for f in glob.glob(os.path.join(RES, "../assets/mobsDesc/*.json")))

    rows = []
    for role, langs in GAPS.items():
        if args.role and args.role != args.role:
            continue
        for lang in langs:
            if args.lang and args.lang != args.lang:
                continue
            loc = strings(os.path.join(RES, "values-%s/strings_all.xml" % lang))
            for kind in kinds:
                if kind in SKIP:
                    continue
                have = loc.get("%s_Name_%s" % (kind, role))
                if have and have != loc.get("%s_Name" % kind, en.get("%s_Name" % kind)):
                    continue
                rows.append((lang, role, kind,
                             loc.get("%s_Name" % kind, "?"), en.get("%s_Name" % kind, "?"),
                             en.get("%s_Gender" % kind, "?")))
    if not rows:
        print("nlg gaps: none for this filter")
        return 0

    if args.sample and args.sample < len(rows):
        rows = random.sample(rows, args.sample)

    per = {}
    for lang, role, kind, _n, _e, _g in rows:
        per[(lang, role)] = per.get((lang, role), 0) + 1
    print("nlg gaps: %d (%s)" % (len(rows), ", ".join(
        "%s %s x%d" % (l, r, n) for (l, r), n in sorted(per.items()))))
    print("%-6s %-6s %-24s %-28s %-28s %s" % (
        "lang", "role", "kind", "name in locale", "name in en", "gender token"))
    for lang, role, kind, name, en_name, gender in sorted(rows):
        print("%-6s %-6s %-24s %-28s %-28s %s" % (lang, role, kind, name, en_name, gender))
    return 0


if __name__ == "__main__":
    try:
        sys.exit(main())
    except BrokenPipeError:
        sys.exit(0)
