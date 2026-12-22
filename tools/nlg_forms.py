#!/usr/bin/env python3
"""Name forms for the language aware combat messages (see Nlg.java).

Which forms a language needs comes from its templates: a slot such as
{2:gen} asks every entity that can stand there for <Kind>_Name_Gen.  A
language without regular rules (ru, uk, pl, de) has to store the form.

  nlg_forms.py --lang ru            generate missing Russian forms (pymorphy3)
  nlg_forms.py --check              CI gate: every stored form is complete
                                    for the roles the templates use
  nlg_forms.py --report             list what is missing, per language
"""
import re
import sys
import xml.etree.ElementTree as ET
from pathlib import Path

RES = Path("RemixedDungeon/src/main/res")
# roles produced by a regular rule in Nlg.inflect(), per language
RULES = {"tr": {"obj", "dat", "abl", "gen", "loc"}, "hu": {"obj", "dat", "abl"},
         "ko": {"obj", "subj", "topic", "dat"}}
ROLE_SUFFIX = {"obj": "Objective", "gen": "Gen", "dat": "Dat", "abl": "Abl",
               "ins": "Ins", "loc": "Loc"}

# languages that already carry every stored role the templates ask for; the
# check fails only for these, the rest is reported so the gap stays visible
COMPLETE = {"ru"}

# names a dictionary cannot derive: kind -> genitive, by hand
RU_MANUAL = {
    "AirElemental": "воздушного элементаля", "EarthElemental": "земляного элементаля",
    "FireElemental": "огненного элементаля", "IceElemental": "ледяного элементаля",
    "WaterElemental": "водного элементаля", "Golem": "голема", "ScarecrowNPC": "пугала",
    "HealerNPC": "городского священника", "Undead": "дворфа-нежити",
    "WarHammer": "боевого молота", "GoldenSword": "золотого меча",
    "GnollTamahawk": "гнолльского томагавка", "Tengu": "тенгу", "Yog": "Йога-Джевы",
    "YogsTeeth": "пасти Йога", "King": "Царя Дворфов", "PseudoRat": "Псевдокрысы",
    "Kusarigama": "кусаригама", "Zombie": "зомби", "DM300": "ДМ-300",
    "CurareDart": "дротика с кураре", "Glaive": "глефы", "Lich": "лича",
    "Mimic": "мимика", "MimicAmulet": "мимика", "MimicPie": "мимика", "YogsEye": "глаза Йога",
}


def strings(locale):
    path = RES / locale / "strings_all.xml"
    return {e.get("name"): "".join(e.itertext())
            for e in ET.parse(path).getroot() if e.get("name")}


def locales():
    return ["values"] + sorted(d.name for d in RES.iterdir() if d.name.startswith("values-"))


def code(locale):
    return "en" if locale == "values" else locale[len("values-"):]


def roles_in_templates(texts):
    return {m.group(2) for value in texts.values() for m in re.finditer(r"\{(\d+):([a-z]+)\}", value)}


def kinds_with_gender(texts):
    return sorted(k[:-len("_Gender")] for k in texts if k.endswith("_Gender"))


def missing(locale):
    """(kind, role) pairs a template may ask for that have no stored form."""
    texts = strings(locale)
    lang = code(locale)
    out = []
    for role in sorted(roles_in_templates(texts)):
        if role == "obj":
            continue   # obj falls back to the legacy <Kind>_Name_Objective
        if role in RULES.get(lang, ()):
            continue   # a regular rule of this language covers it
        for kind in kinds_with_gender(texts):
            if not texts.get("%s_Name_%s" % (kind, ROLE_SUFFIX[role])):
                out.append((kind, role))
    return out


# ---- Russian generation ----

def _parse(morph, word, prefer=None):
    parses = morph.parse(word)
    if prefer:
        for p in parses:
            if prefer in p.tag:
                return p
    return parses[0]


def ru_genitive(morph, name):
    """Genitive of a name group.  The head noun is inflected first and the
    adjectives before it agree with it.  When the last word is already in the
    genitive (меч хаоса), the head is the first noun of the group instead.
    Returns None when the dictionary has no answer."""
    parts = name.split()
    lower = [w.lower() for w in parts]
    head = len(parts) - 1
    if "gent" in _parse(morph, lower[-1], "NOUN").tag and len(parts) > 1:
        head = 0
    hf = _parse(morph, lower[head], "NOUN").inflect({"gent"})
    if not hf or hf.word == lower[head]:
        return None
    grams = {"gent"} | {g for g in ("masc", "femn", "neut", "plur", "sing") if g in hf.tag}
    out = []
    for i, (w, lw) in enumerate(zip(parts, lower)):
        if i == head:
            out.append(hf.word)
        elif i < head:
            parsed = _parse(morph, lw, "ADJF")
            if "ADJF" in parsed.tag or "PRTF" in parsed.tag:
                f = parsed.inflect(grams)
                w = f.word if f else w
            out.append(w)
        else:
            out.append(w)   # after the head: untouched
    for i, (o, w) in enumerate(zip(out, parts)):   # keep the capitals of the name
        if w[0].isupper():
            out[i] = o[0].upper() + o[1:]
    return " ".join(out)


def generate_ru():
    try:
        import pymorphy3
    except ImportError:
        sys.exit("pymorphy3 is not installed: pip install pymorphy3")
    morph = pymorphy3.MorphAnalyzer()
    locale = "values-ru"
    path = RES / locale / "strings_all.xml"
    raw = path.read_text(encoding="utf-8")
    texts = strings(locale)
    made = skipped = 0
    # everything that already carries an objective form takes a genitive too (the hero has no gender key)
    kinds = sorted(set(kinds_with_gender(texts)) | {k[:-len("_Name_Objective")] for k in texts if k.endswith("_Name_Objective")})
    for kind in kinds:
        key = kind + "_Name_Gen"
        if texts.get(key):
            continue
        name = texts.get(kind + "_Name")
        if not name or "%" in name:
            continue
        form = RU_MANUAL.get(kind) or ru_genitive(morph, name)
        if not form:
            skipped += 1
            print("  no genitive for", kind, repr(name))
            continue
        m = re.search(r'[ \t]*<string name="%s_Name">[^\n]*\n' % re.escape(kind), raw)
        line = '    <string name="%s">%s</string>\n' % (key, form)
        raw = raw[:m.end()] + line + raw[m.end():] if m else raw.replace("</resources>", line + "</resources>")
        made += 1
    ET.fromstring(raw)
    path.write_text(raw, encoding="utf-8")
    print("ru: generated %d genitive forms, skipped %d" % (made, skipped))


def main():
    argv = sys.argv[1:]
    if "--lang" in argv and argv[argv.index("--lang") + 1] == "ru":
        generate_ru()
    bad = 0
    failing = 0
    for locale in locales():
        miss = missing(locale)
        if not miss:
            continue
        print("%-6s %3d forms missing%s" % (code(locale), len(miss),
                                           "" if code(locale) in COMPLETE else "  (not yet complete)"))
        bad += len(miss)
        if code(locale) in COMPLETE:
            failing += len(miss)
        if "--report" in argv:
            for kind, role in miss:
                print("   ", kind, role)
    print("nlg forms: %d missing, %d in complete languages" % (bad, failing))
    return 1 if failing and "--check" in argv else 0


if __name__ == "__main__":
    sys.exit(main())
