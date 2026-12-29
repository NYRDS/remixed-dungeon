#!/usr/bin/env python3
"""The per-language table of the NLG layer: which forms each language needs.

Generates docs/nlg-language-matrix.md from the tables that decide at run time
and at tooling time, so the document cannot drift from them:

  Nlg.java              ruled/derives/storesForms - the case rules, the roles
                        derived from the gender, the languages that must store
  tools/nlg_forms.py    COMPLETE, INDEF_COMPLETE, NOMINATIVE_OK - what the
                        static check demands
  tools/nlg_keys.py     the agreement inventory and the plural categories
  values*/strings_all.xml  what every locale actually ships today (counts)

The plural categories are recomputed here by a port of Nlg.pluralCategory and
compared with nlg_keys.LOCALE_CATEGORIES: a change to one side without the
other fails --check.

  nlg_lang_matrix.py             write the document
  nlg_lang_matrix.py --check     fail when the document is stale (CI)
"""

import re
import sys
from pathlib import Path
import xml.etree.ElementTree as ET

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "tools"))

import nlg_keys      # noqa: E402
import nlg_forms     # noqa: E402

RES = ROOT / "RemixedDungeon/src/main/res"
DOC = ROOT / "docs/nlg-language-matrix.md"
NLG_JAVA = ROOT / "RemixedDungeon/src/main/java/com/watabou/pixeldungeon/utils/Nlg.java"

# hand-maintained: what the tables above cannot state
NOTES = {
    "en": "The source locale. Kills descriptions and `{1:indef}` derive a/an; item "
          "indef forms are not generated, so a kind of unknown gender gets the bare name.",
    "ru": "Item accusatives are stored only where they differ from the nominative.",
    "uk": "Item accusatives are stored only where they differ from the nominative.",
    "pl": "`ins` is stored-only and no kind stores it yet (the Encumbrance lines stay "
          "bare slots). The enchantment names carry three identical forms: no `_n/_f`.",
    "ko": "Particles are glued to the name; a name not ending in a Hangul syllable "
          "(generated names) shows the batchim form.",
    "tr": "Vowel harmony and final-consonant softening in `Nlg.tr`; no stored forms.",
    "hu": "The definite/indefinite conjugation is fixed per template (always a definite object).",
    "el": "No `def` derivation: the article attaches to the governed noun with its own "
          "case grid, the templates carry their articles.",
    "de": "Names are used without an article, so the nominative serves in every role.",
    "ar": "`Poison_Name` was never translated and falls back to en.",
    "he": "`Slow_Name` was never translated and falls back to en.",
}

SUFFIX_TO_ROLE = {v: k for k, v in nlg_forms.ROLE_SUFFIX.items()}
ROLE_ORDER = ["obj", "gen", "dat", "abl", "ins", "loc", "subj", "topic",
              "indef", "def", "pron", "poss", "refl", "pl"]


def java_set(function, pattern):
    """The string literals of a simple predicate body in Nlg.java."""
    raw = NLG_JAVA.read_text(encoding="utf-8")
    body = raw[raw.index(function):]
    body = body[:body.index("\n    }")]
    return set(re.findall(pattern, body))


def read_tables():
    raw = NLG_JAVA.read_text(encoding="utf-8")
    body = raw[raw.index("private static boolean derives("):]
    body = body[:body.index("\n    }")]
    derived = {}
    for m in re.finditer(r'((?:case\s+"\w+"\s*:\s*)+)return\s+([^;]+);', body):
        langs = set(re.findall(r'base\.equals\("(\w+)"\)', m.group(2)))
        for role in re.findall(r'case\s+"(\w+)"', m.group(1)):
            derived[role] = langs
    return {
        "rules": nlg_forms.RULES,
        "derived": derived,
        "derived_roles": [r for r in ROLE_ORDER if r in derived],
        "stores": java_set("public static boolean storesForms(", r'"(\w+)"\.equals\(base\)'),
        "complete": nlg_forms.COMPLETE,
        "indef_complete": nlg_forms.INDEF_COMPLETE,
        "nominative_ok": nlg_forms.NOMINATIVE_OK,
        "gendered": nlg_keys.GENDERED_LANGUAGES,
        "p2": nlg_keys.P2_LANGUAGES,
    }


def plural_categories(lang):
    """Port of Nlg.pluralCategory (integers): the categories n = 0..100000 hit."""
    cats = set()
    for n in list(range(0, 2001)) + list(range(100000, 100202)):
        cats.add(plural_category(lang, n))
    return cats


def plural_category(lang, n):
    full = lang.replace("_", "-").lower()
    l = full.split("-")[0]
    m10, m100 = n % 10, n % 100
    if l.startswith("zh") or l in ("ja", "ko", "vi", "in", "id", "ms"):
        return "other"
    if l == "ar":
        if n == 0:
            return "zero"
        if n == 1:
            return "one"
        if n == 2:
            return "two"
        if 3 <= m100 <= 10:
            return "few"
        if 11 <= m100 <= 99:
            return "many"
        return "other"
    if l in ("ru", "uk", "be"):
        if m10 == 1 and m100 != 11:
            return "one"
        if 2 <= m10 <= 4 and (m100 < 12 or m100 > 14):
            return "few"
        return "many"
    if l == "pl":
        if n == 1:
            return "one"
        if 2 <= m10 <= 4 and (m100 < 12 or m100 > 14):
            return "few"
        return "many"
    if l == "sr":
        if m10 == 1 and m100 != 11:
            return "one"
        if 2 <= m10 <= 4 and (m100 < 12 or m100 > 14):
            return "few"
        return "other"
    if l == "cs":
        if n == 1:
            return "one"
        if 2 <= n <= 4:
            return "few"
        return "other"
    if l == "ro":
        if n == 1:
            return "one"
        if n == 0 or 1 <= m100 <= 19:
            return "few"
        return "other"
    if l == "he":
        return "one" if n == 1 else "two" if n == 2 else "other"
    if l == "fil":
        return "other" if m10 in (4, 6, 9) else "one"
    if l == "hy":
        return "one" if n in (0, 1) else "other"
    if full in ("pt-rpt", "pt-pt"):
        return "one" if n == 1 else "other"
    if l == "fr" or l == "pt":
        return "one" if n in (0, 1) else "other"
    return "one" if n == 1 else "other"


CAT_ORDER = ["zero", "one", "two", "few", "many", "other"]


def locales():
    out = [("en", "values")]
    for d in sorted(RES.iterdir()):
        if d.is_dir() and d.name.startswith("values-"):
            out.append((d.name[len("values-"):], d.name))
    return out


def strings(dirname):
    path = RES / dirname / "strings_all.xml"
    if not path.exists():
        return {}
    return {e.get("name"): e.text or "" for e in ET.parse(path).getroot()}


def shipped(values, en_values):
    """What a locale carries today: stored forms by role, agreement variants,
    gender tokens, plural families."""
    forms, variants, genders, families = {}, {}, 0, set()
    for key in values:
        m = nlg_keys.STORED_FORM.match(key)
        if m:
            role = SUFFIX_TO_ROLE[m.group("role")]
            forms[role] = forms.get(role, 0) + 1
            continue
        if key.endswith("_Gender"):
            genders += 1
            continue
        m = re.match(r"^Nlg_[A-Za-z0-9]+_(?P<cat>[a-z]+)$", key)
        if m and m.group("cat") in nlg_keys.CATEGORIES:
            families.add(key.rsplit("_", 1)[0])
            continue
        if nlg_keys.classify(key, en_values) == "agreement_variant":
            suffix = "_".join(nlg_keys.agreement_suffix(key))
            variants[suffix] = variants.get(suffix, 0) + 1
    return forms, variants, genders, len(families)


def lst(items, order=None, fmt=str):
    items = [i for i in (order or sorted(items)) if i in items] if order else sorted(items)
    return ", ".join(fmt(i) for i in items) or "—"


def role_list(roles):
    return ", ".join(r for r in ROLE_ORDER if r in roles) or "—"


def generate():
    t = read_tables()
    drift = []
    en_values = strings("values")
    rows = []
    for lang, dirname in locales():
        cats = plural_categories(lang)
        table = nlg_keys.LOCALE_CATEGORIES.get(lang, nlg_keys.DEFAULT_CATEGORIES)
        if lang != "en" and cats != set(table):
            drift.append("%s: Nlg.pluralCategory %s vs nlg_keys %s" % (lang, sorted(cats), sorted(table)))
        rows.append((lang, cats, shipped(strings(dirname), en_values)))

    declared = []
    for role in t["derived_roles"]:
        declared.append((role, t["derived"][role]))

    out = []
    w = out.append
    w("# NLG language matrix")
    w("")
    w("Which forms the %d shipped locales need, in one table. It is the per-language "
      "view of [nlg-language-aware-text.md](nlg-language-aware-text.md), which explains the mechanisms." % len(rows))
    w("")
    w("Generated by `python3 tools/nlg_lang_matrix.py` from the code tables that decide at "
      "run time and at tooling time; `--check` fails when this file is stale (CI, "
      "`python-tests.yml`). Edit the tables, not this file - only the notes column is hand-written, "
      "in the generator's `NOTES`.")
    w("")
    w("## What each language needs")
    w("")
    w("A language needs a form when its grammar breaks without it. Every need is opt-in: "
      "a language not listed for a role keeps the nominative, a message without a suffix "
      "variant falls through to its base.")
    w("")
    w("| Language | Case roles by rule | Roles derived from gender | Stored forms required | "
      "Agreement suffixes | Plural categories |")
    w("|---|---|---|---|---|---|")
    for lang, cats, _ in rows:
        rules = set(t["rules"].get(lang, ()))
        base = lang.split("-")[0]
        derived = {r for r, langs in declared if base in langs}
        if lang in t["stores"]:
            stored = "every role a template asks (hard check)"
        elif lang in t["indef_complete"]:
            stored = "`indef` for every being (hard check)"
        elif lang in t["nominative_ok"]:
            stored = "none - the nominative serves"
        else:
            stored = "none required"
        suffixes = []
        if lang in t["gendered"]:
            suffixes.append(", ".join("`_%s`" % g for g in sorted(t["gendered"][lang])))
        if lang in t["p2"]:
            suffixes.append("`_p2`")
        w("| %s | %s | %s | %s | %s | %s |" % (
            lang, role_list(rules), role_list(derived), stored,
            ", ".join(suffixes) or "none",
            ", ".join(c for c in CAT_ORDER if c in cats)))
    w("")
    w("`_pl` (number) is in the lookup chain for every language; no template names several "
      "beings, so no locale carries the variants.")
    w("")
    w("## Which roles are derived, and where")
    w("")
    w("| Role | Meaning | Languages that derive it from the kind's gender |")
    w("|---|---|---|")
    meanings = {
        "indef": "noun phrase with the indefinite article",
        "def": "noun phrase with the definite article",
        "pron": "the pronoun standing for the entity",
        "poss": "the possessive",
        "refl": "the reflexive",
        "pl": "the regular plural of the name",
    }
    for role, langs in declared:
        w("| `%s` | %s | %s |" % (role, meanings.get(role, ""), lst(langs)))
    w("")
    w("A derivation reads the kind's `<Kind>_Gender`, and only the languages whose grammar reads a "
      "gender carry the token (the table's gender column; the others ship none - a missing token is neuter).")
    w("")
    w("## What each locale ships today")
    w("")
    w("Counts from `values*/strings_all.xml` at generation time. They are a snapshot, not "
      "a promise: the static gates (`nlg_forms.py --check`, `nlg_migrate_templates.py --check`) "
      "are what fails when a required form is missing.")
    w("")
    w("| Language | Stored forms by role | Agreement variants by suffix | Gender tokens | Plural families |")
    w("|---|---|---|---|---|")
    for lang, _, (forms, variants, genders, families) in rows:
        w("| %s | %s | %s | %d | %d |" % (
            lang,
            ", ".join("`%s` %d" % (role, forms[role]) for role in ROLE_ORDER
                      if role in forms) or "—",
            ", ".join("`_%s` %d" % (s, n) for s, n in sorted(variants.items(), key=lambda kv: (-len(kv[0]), kv[0]))) or "—",
            genders, families))
    w("")
    w("The role names are the string-id suffixes in lower case: `obj` is "
      "`<Kind>_Name_Objective`, `gen` `<Kind>_Name_Gen`, `indef` `<Kind>_Name_Indef`.")
    w("")
    w("## Notes per language")
    w("")
    w("Hand-written (the generator's `NOTES`): what the tables cannot state.")
    w("")
    for lang, _, _ in rows:
        if lang in NOTES:
            w("- **%s** - %s" % (lang, NOTES[lang]))
    w("")
    return "\n".join(out) + "\n", drift


def main():
    text, drift = generate()
    if "--check" in sys.argv:
        for line in drift:
            print("PLURAL TABLE DRIFT", line)
        if DOC.read_text(encoding="utf-8") != text:
            print("STALE", DOC.relative_to(ROOT), "- run: python3 tools/nlg_lang_matrix.py")
            drift.append("stale")
        return 1 if drift else 0
    DOC.write_text(text, encoding="utf-8")
    for line in drift:
        print("PLURAL TABLE DRIFT", line)
    print("wrote", DOC.relative_to(ROOT))
    return 1 if drift else 0


if __name__ == "__main__":
    sys.exit(main())
