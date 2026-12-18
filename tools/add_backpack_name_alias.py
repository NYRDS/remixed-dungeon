#!/usr/bin/env python3
"""Add Backpack_Name mirroring each locale's Belongings_Name.

The hero's backpack becomes the data bag kind "Backpack" (Bag("Backpack"));
kind names resolve via <Kind>_Name string resources. Existing approved
translations are aliased verbatim - no new user-facing text is authored.
"""
import re
import sys
from pathlib import Path

res = Path("RemixedDungeon/src/main/res")
changed = 0
for f in sorted(res.glob("values*/strings_all.xml")):
    text = f.read_text(encoding="utf-8")
    if "Backpack_Name" in text:
        continue
    m = re.search(r'^\s*<string name="Belongings_Name">(.*?)</string>\s*$', text, re.M)
    if not m:
        print(f"no Belongings_Name in {f}", file=sys.stderr)
        continue
    line = m.group(0)
    alias = line.replace('name="Belongings_Name"', 'name="Backpack_Name"')
    text = text.replace(line, line + "\n" + alias, 1)
    f.write_text(text, encoding="utf-8")
    changed += 1
    print(f"{f.relative_to(res)}: {m.group(1)}")
print(f"{changed} locales updated")
