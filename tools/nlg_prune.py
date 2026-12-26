#!/usr/bin/env python3
"""Prune the language-aware data a locale does not use (bd x2qj, Mike ruling
2026-12-26: a language bears only the forms it actually uses - no dups).

  <Kind>_Gender      stays only in GENDER_LANGUAGES; en resolves a missing
                     token to neuter and its articles never read the gender
  <Kind>_Name_<Role> stays only where the language stores that role
                     (nlg_keys.ROLE_PROFILE) and the form differs from the
                     nominative - a copy is what Nlg inflects anyway

Usage:
    python3 tools/nlg_prune.py            report what would go
    python3 tools/nlg_prune.py --apply    delete it from the locale XML
    python3 tools/nlg_prune.py --check    non-zero if anything is left (CI)
"""

import glob
import os
import re
import sys
import xml.etree.ElementTree as ET

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import nlg_keys  # noqa: E402

REPO = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..")
RES = os.path.join(REPO, "RemixedDungeon", "src", "main", "res")
STRING = re.compile(r'[ \t]*<string name="([^"]+)">(.*?)</string>[ \t]*\n?', re.S)


def locale_dirs():
    return [d for d in sorted(glob.glob(os.path.join(RES, "values*")))
            if os.path.isdir(d)]


def strings_of(path):
    return {m.group(1): m.group(2) for m in STRING.finditer(open(path, encoding="utf-8").read())}


def victims(locale_dir):
    """{(path, key): value} of the redundant strings of one locale."""
    lang = nlg_keys.lang_of(os.path.basename(locale_dir))
    files = sorted(glob.glob(os.path.join(locale_dir, "strings*.xml")))
    values = {}
    for p in files:
        values.update(strings_of(p))
    out = {}
    for p in files:
        for key, value in strings_of(p).items():
            m = nlg_keys.STORED_FORM.match(key)
            name = values.get(m.group("kind") + "_Name") if m else None
            if nlg_keys.redundant_nlg(lang, key, value, name):
                out[(p, key)] = value
    return lang, values, out


def main(argv):
    apply = "--apply" in argv
    check = "--check" in argv
    total = 0
    for d in locale_dirs():
        lang, values, out = victims(d)
        if not out:
            continue
        tokens = [k for (_, k) in out if k.endswith("_Gender")]
        forms = {}
        lost = 0   # stored forms that were not copies - text the player saw
        for (_, k), v in out.items():
            if k.endswith("_Gender"):
                continue
            role = nlg_keys.STORED_FORM.match(k).group("role")
            forms[role] = forms.get(role, 0) + 1
            kind = nlg_keys.STORED_FORM.match(k).group("kind")
            if lang != "en" and v.strip() != (values.get(kind + "_Name") or "").strip():
                lost += 1
        total += len(out)
        print("%-7s %3d gender tokens, %s stored forms%s" % (
            lang, len(tokens), forms,
            " (%d were not copies - the nominative replaces them)" % lost if lost else ""))
        if apply:
            for p in sorted({p for (p, _) in out}):
                text = open(p, encoding="utf-8").read()
                text = STRING.sub(
                    lambda m: "" if (p, m.group(1)) in out else m.group(0), text)
                open(p, "w", encoding="utf-8").write(text)
    print("%s: %d redundant strings" % ("deleted" if apply else "would delete", total))
    if check and total:
        print("FAIL: run python3 tools/nlg_prune.py --apply")
        return 1
    if apply:
        ET.parse(os.path.join(RES, "values", "strings_all.xml"))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
