#!/usr/bin/env python3
"""Convert gender indexed combat messages to slot templates, locale by locale.

A slot template addresses its arguments as {0}, {1}, ... and may name a
grammatical role: {1:obj} renders the second argument in the object role
(Nlg.nameForm / Nlg.inflect).  Until a locale is converted its message keeps
the printf form, which only knows plain names, so the conversion is what
makes a locale language aware.

The transforms keep each translation and only replace the printf specifiers:
  %1$s -> {0}      the actor, nominative
  %2$s -> {1:obj}  the target / the item, object role
  %3$s -> {2:gen}  the victim, "from/of" role (languages that need it)
  %s   -> {0}
Language specific overrides replace a whole message when its shape has to
change (Hungarian -t glued to the name, Korean 이/가, Turkish ablative...).

Usage: nlg_migrate_templates.py [--check] [repo_root]
  --check  exit 1 when anything still needs converting (CI gate)
"""
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

LOCALES = ["values", "values-ar", "values-de", "values-el", "values-es", "values-fr",
           "values-he", "values-hu", "values-in", "values-it", "values-ja", "values-ko",
           "values-ms", "values-nl", "values-pl", "values-pt-rBR", "values-ru", "values-tr",
           "values-uk", "values-vi", "values-zh-rCN", "values-zh-rTW"]

# key -> role of each positional argument
ROLES = {
    "Char_Hit": ["", "obj"],
    "Char_Defeat": ["", "obj"],
    "Char_Kill": [""],
    "Char_Stole": ["", "obj", None],          # third: per language
    "WandOfTeleportation_Info1": ["", "obj"],
    "Mob_Attacking": ["obj"],
    "ScrollOfTeleportation_NoTeleport2": ["obj"],
    "ScrollOfTeleportation_Teleport2": ["obj"],
}
ARRAYS = {"Char_Hit", "Char_Defeat", "Char_Kill", "Char_Stole"}

# third argument of Char_Stole ("stole an item from <victim>")
STOLE_VICTIM = {
    "values": "", "values-ar": "", "values-es": "", "values-fr": "", "values-in": "",
    "values-it": "", "values-ms": "", "values-nl": "", "values-pt-rBR": "",
    "values-el": "", "values-vi": "", "values-zh-rCN": "", "values-zh-rTW": "",
    "values-ja": "", "values-ko": "", "values-he": "",
    "values-ru": "gen", "values-uk": "gen", "values-pl": "gen",
    "values-de": "dat", "values-tr": "abl", "values-hu": "abl",
}

# (locale, key) -> full replacement, applied instead of the generic transform
OVERRIDES = {
    ("values-de", "Char_Stole_0"): "{0} hat {1:obj} von {2:dat} gestohlen!",
    ("values-de", "Char_Stole_1"): "{0} hat {1:obj} von {2:dat} gestohlen!",
    ("values-de", "Char_Stole_2"): "{0} hat {1:obj} von {2:dat} gestohlen!",
    ("values-tr", "Char_Stole_0"): "{0} {2:abl} {1:obj} çaldı!",
    ("values-tr", "Char_Stole_1"): "{0} {2:abl} {1:obj} çaldı!",
    ("values-tr", "Char_Stole_2"): "{0} {2:abl} {1:obj} çaldı!",
    # Polish has a feminine and a neuter past tense that the file never carried
    ("values-pl", "Char_Hit_0"): " {0} uderzyło {1:obj}",
    ("values-pl", "Char_Hit_2"): " {0} uderzyła {1:obj}",
    ("values-pl", "Char_Defeat_0"): "{0} pokonało {1:obj}",
    ("values-pl", "Char_Defeat_2"): "{0} pokonała {1:obj}",
    ("values-pl", "Char_Kill_0"): "{0} zabiło Cię...",
    ("values-pl", "Char_Kill_2"): "{0} zabiła Cię...",
    ("values-pl", "Char_Stole_0"): "{0} ukradło {1:obj} od {2:gen}",
    ("values-pl", "Char_Stole_1"): "{0} ukradł {1:obj} od {2:gen}",
    ("values-pl", "Char_Stole_2"): "{0} ukradła {1:obj} od {2:gen}",
    # Spanish: the personal "a" belongs to the object form ("al héroe"), not to the sentence
    ("values-es", "Char_Hit_0"): "{0} golpea {1:obj}", ("values-es", "Char_Hit_1"): "{0} golpea {1:obj}",
    ("values-es", "Char_Hit_2"): "{0} golpea {1:obj}",
    ("values-es", "Char_Defeat_0"): "{0} derrotó {1:obj}", ("values-es", "Char_Defeat_1"): "{0} derrotó {1:obj}",
    ("values-es", "Char_Defeat_2"): "{0} derrotó {1:obj}",
    ("values-es", "Char_Stole_0"): "{0} robó {1:obj} de {2}!", ("values-es", "Char_Stole_1"): "{0} robó {1:obj} de {2}!",
    ("values-es", "Char_Stole_2"): "{0} robó {1:obj} de {2}!",
    ("values-hu", "Char_Stole_0"): "{0} ellopta: {1:obj} innen: {2:abl}!",
    ("values-hu", "Char_Stole_1"): "{0} ellopta: {1:obj} innen: {2:abl}!",
    ("values-hu", "Char_Stole_2"): "{0} ellopta: {1:obj} innen: {2:abl}!",
}

# variants a locale is missing altogether: value taken from the masculine form
# unless an explicit text is given (key -> text), feminine / neuter by language
NEW_VARIANTS = {
    "values-ar": {
        "Char_Hit_0": "%1$s ضرب %2$s",
        "Char_Defeat_1": "هزم %1$s الـ%2$s", "Char_Defeat_2": "هزم %1$s الـ%2$s",
        "Char_Kill_0": "%s قتلك...", "Char_Kill_2": "%s قتلتك...",
        "Char_Stole_0": "%1$s سرق %2$s من %3$s!",
        "Char_StaDodged_0": "تجنبت",
    },
    "values-he": {
        "Char_Hit_0": "%1$s הכה את %2$s", "Char_Hit_1": "%1$s הכה את %2$s",
        "Char_Hit_2": "%1$s הכתה את %2$s",
        "Char_Defeat_0": "%1$s הביס את %2$s", "Char_Defeat_1": "%1$s הביס את %2$s",
        "Char_Defeat_2": "%1$s הביסה את %2$s",
        "Char_Kill_0": "%s הרג אותך...",
        "Char_Stole_0": "%1$s גנב את %2$s של %3$s!", "Char_Stole_1": "%1$s גנב את %2$s של %3$s!",
        "Char_Stole_2": "%1$s גנבה את %2$s של %3$s!",
        "Char_StaDodged_0": "התחמק", "Char_StaDodged_2": "התחמקה",
    },
}

# Korean resolves its particles through roles
KO = [
    (re.compile(r"%1\$s ?이/가"), "{0:subj}"), (re.compile(r"%1\$s이\(가\)"), "{0:subj}"),
    (re.compile(r"%s ?이/가"), "{0:subj}"), (re.compile(r"%s\(이\)가"), "{0:subj}"),
    (re.compile(r"%2\$s ?을/를"), "{1:obj}"), (re.compile(r"%2\$s을\(를\)"), "{1:obj}"),
    (re.compile(r"%2\$s를"), "{1:obj}"), (re.compile(r"%2\$s을"), "{1:obj}"),
    (re.compile(r"%1\$s가"), "{0:subj}"), (re.compile(r"%s를"), "{0:obj}"), (re.compile(r"%s을"), "{0:obj}"),
]


def convert(locale, key, text):
    if (locale, key) in OVERRIDES:
        return OVERRIDES[(locale, key)]
    base = re.sub(r"_\d$", "", key)
    roles = list(ROLES[base])
    if base == "Char_Stole":
        roles[2] = STOLE_VICTIM[locale]
    if locale == "values-ko":
        for pat, rep in KO:
            text = pat.sub(rep, text)

    def slot(arg, role):
        return "{%d%s}" % (arg, ":" + role if role else "")

    # positional specifiers first, then the bare %s (the only argument)
    for pos in range(min(3, len(roles))):
        spec = "%" + str(pos + 1) + "$s"
        text = text.replace(spec, slot(pos, roles[pos]))
    text = text.replace("%s", slot(0, roles[0]))
    if locale == "values-hu":
        # the accusative -t now comes from the name form itself
        text = re.sub(r"\s*-t\b", "", text)
    return text


def needs_work(locale, key, text):
    return "%" in text or re.search(r"[{}]", text) is None and key in ROLES


def migrate_file(path, locale):
    raw = path.read_text(encoding="utf-8")
    changed = 0
    added = 0
    for key, value in NEW_VARIANTS.get(locale, {}).items():
        if 'name="%s"' % key not in raw:
            anchor = re.search(r'[ \t]*<string name="%s_\d+">.*?</string>\n' % re.sub(r"_\d$", "", key), raw)
            line = '    <string name="%s">%s</string>\n' % (key, value)
            if anchor:
                raw = raw[:anchor.end()] + line + raw[anchor.end():]
            else:
                raw = raw.replace("</resources>", line + "</resources>")
            added += 1
    pattern = re.compile(r'(<string name=")((?:Char_Hit|Char_Defeat|Char_Kill|Char_Stole)_\d|'
                         r'WandOfTeleportation_Info1|Mob_Attacking|'
                         r'ScrollOfTeleportation_NoTeleport2|ScrollOfTeleportation_Teleport2)'
                         r'(")(>)([^<]*)(</string>)')
    counters = [0]

    def sub(m):
        new = convert(locale, m.group(2), m.group(5))
        if new != m.group(5):
            counters[0] += 1
            return m.group(1) + m.group(2) + m.group(3) + m.group(4) + new + m.group(6)
        return m.group(0)

    raw = pattern.sub(sub, raw)
    changed = counters[0]
    if changed or added:
        ET.fromstring(raw)   # must stay well formed
        path.write_text(raw, encoding="utf-8")
    return changed, added


def main():
    check = "--check" in sys.argv
    root = Path(sys.argv[-1]) if not sys.argv[-1].startswith("-") else Path(".")
    res = root / "RemixedDungeon/src/main/res"
    pending = []
    for locale in LOCALES:
        path = res / locale / "strings_all.xml"
        if not path.exists():
            continue
        if check:
            for key, text in re.findall(r'<string name="([^"]+)">([^<]*)</string>',
                                        path.read_text(encoding="utf-8")):
                base = re.sub(r"_\d$", "", key)
                if base in ROLES and ("%" in text or ("{" in text and "}" not in text)):
                    pending.append((locale, key, text))
            continue
        changed, added = migrate_file(path, locale)
        print("%-14s converted %2d, added %d" % (locale, changed, added))
    if check:
        for row in pending:
            print("NOT CONVERTED", *row)
        print("nlg templates: %d left unconverted" % len(pending))
        return 1 if pending else 0
    return 0


if __name__ == "__main__":
    sys.exit(main())
