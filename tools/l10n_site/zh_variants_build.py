#!/usr/bin/env python3
"""Builds zh_variants.json - the Simplified/Traditional character sets the
site's zh script check needs (qa round 9, bd wrgv).

The site host is stdlib-only and vendor-clean, so the tables are vendored
here as data instead of depending on OpenCC at run time. Source: OpenCC's
character dictionaries (Apache-2.0, https://github.com/BYVoid/OpenCC),
fetched once by this script:

    python3 tools/l10n_site/zh_variants_build.py

simplified_only / traditional_only are the characters that exist in one
script only; everything else is shared and proves nothing. to_traditional /
to_simplified carry the other script's spelling of each, for the check's
message.
"""
import json
import os
import sys
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
BASE = "https://raw.githubusercontent.com/BYVoid/OpenCC/master/data/dictionary/"


def _fetch(name):
    req = urllib.request.Request(BASE + name + ".txt",
                                 headers={"User-Agent": "rpd-l10n-site"})
    with urllib.request.urlopen(req, timeout=60) as r:
        return r.read().decode("utf-8")


def build(fetch=_fetch):
    def table(name):
        out = {}
        for ln in fetch(name).splitlines():
            if not ln or ln.startswith("#"):
                continue
            parts = ln.split("\t")
            if len(parts) < 2:
                continue
            out[parts[0].strip()] = parts[1].split()[0].strip()
        return out
    s2t, t2s = table("STCharacters"), table("TSCharacters")
    # OpenCC's tables are many-to-many (合 -> 合/閤, 了 -> 了/瞭), so the raw
    # keys prove nothing. A character is of one script only when it converts
    # to the other script, converts back to itself and is no conversion
    # source itself ...
    simp = {c: t for c, t in s2t.items() if c != t and t2s.get(t) == c and c not in t2s}
    trad = {c: s for c, s in t2s.items() if c != s and s2t.get(s) == c and c not in s2t}
    # ... and a simplified character stays shared when the traditional
    # spelling OpenCC picks is itself listed as a non-standard variant in
    # Taiwan/Hong Kong (TWVariants: 牀 -> 床, 喫 -> 吃, 祕 -> 秘): 床, 吃, 秘
    # are ordinary Taiwan usage
    tw_hk = set(table("TWVariants")) | set(table("HKVariants"))
    simp = {c: t for c, t in simp.items() if t not in tw_hk}
    return {"source": "OpenCC data/dictionary: STCharacters, TSCharacters, TWVariants, "
                      "HKVariants (strict one-script characters)",
            "license": "Apache-2.0",
            "simplified_only": "".join(sorted(simp)),
            "traditional_only": "".join(sorted(trad)),
            "to_traditional": simp, "to_simplified": trad}


def main():
    data = build()
    path = os.path.join(HERE, "zh_variants.json")
    with open(path, "w", encoding="utf-8") as f:
        json.dump(data, f, ensure_ascii=False, indent=0, sort_keys=True)
    print(f"{len(data['simplified_only'])} simplified-only, "
          f"{len(data['traditional_only'])} traditional-only -> {path}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
