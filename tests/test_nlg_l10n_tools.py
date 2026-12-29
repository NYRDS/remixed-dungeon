#!/usr/bin/env python3
"""Behaviour tests for the NLG-aware l10n tools (bd eotv).

On a scratch copy of a res tree, exercises the accept/refuse matrix of
insert_translated_string.py per key family (slot template, plural family,
stored form, agreement variant, gender token, plain) and the family-aware
reporting of check_missing_strings.py / select_random_missing_string.py /
validate_translations.py.

No game server needed - a plain python3 run, wired into python-tests.yml.
"""

import os
import re
import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
TOOLS = os.path.join(REPO, "tools")
sys.path.insert(0, TOOLS)
import nlg_keys   # noqa: E402
import nlg_forms  # noqa: E402
import nlg_lang_matrix  # noqa: E402

FAILURES = []


def check(name, cond, detail=""):
    if cond:
        print(f"ok   {name}")
    else:
        print(f"FAIL {name} {detail}")
        FAILURES.append(name)


def run(*args, cwd=None):
    proc = subprocess.run([sys.executable] + list(args), capture_output=True,
                          text=True, cwd=cwd or REPO)
    return proc.returncode, proc.stdout + proc.stderr


def scratch_repo(tmp):
    """A minimal project tree the tools accept as <project_base_path>."""
    res = os.path.join(tmp, "RemixedDungeon", "src", "main", "res")
    en = os.path.join(res, "values")
    os.makedirs(en)
    with open(os.path.join(en, "strings_all.xml"), "w", encoding="utf-8") as f:
        f.write("""<?xml version="1.0" encoding="utf-8"?>
<resources>
    <string name="Sample_Template">{0} hit {1:obj}</string>
    <string name="Sample_Count">{0:#Nlg_Points} points</string>
    <string name="Sample_Plain">A plain sentence %1$s.</string>
    <string name="Rat_Name">rat</string>
    <string name="Rat_Name_Gen">of the rat</string>
    <string name="Char_Hit">…hit</string>
    <string name="Nlg_Points_one">{0} point</string>
    <string name="Nlg_Points_other">{0} points</string>
    <string name="Rat_Gender">feminine</string>
</resources>
""")
    for lang, body in (
        ("ru", ('<string name="Sample_Plain">Обычное %1$s.</string>\n'
                '<string name="Rat_Name">крыса</string>\n')),
        ("de", ('<string name="Sample_Template">{0} trifft {1:obj}</string>\n'
                '<string name="Rat_Name">Ratte</string>\n')),
    ):
        d = os.path.join(res, "values-" + lang)
        os.makedirs(d)
        with open(os.path.join(d, "strings_all.xml"), "w", encoding="utf-8") as f:
            f.write('<?xml version="1.0" encoding="utf-8"?>\n<resources>\n' + body + "</resources>\n")
    return tmp


def insert(tmp, lang, key, value, *flags):
    return run(os.path.join(TOOLS, "insert_translated_string.py"),
               lang, key, value, tmp, "--no-sort", *flags)


def main():
    tmp = scratch_repo(tempfile.mkdtemp(prefix="nlg_l10n_tools_"))
    try:
        # ---- slot templates ----
        code, out = insert(tmp, "de", "Sample_Template", "%1$s trifft %2$s")
        check("template -> printf refused", code != 0 and "REFUSED" in out, out[-200:])
        code, out = insert(tmp, "de", "Sample_Template", "{1:obj} wird von {0} getroffen")
        check("template with free slot order accepted", code == 0, out[-200:])
        code, out = insert(tmp, "de", "Sample_Template", "{0} trifft {1:voc}")
        check("unknown role refused", code != 0, out[-200:])
        code, out = insert(tmp, "de", "Sample_Template", "{0} gibt {1:dat}")
        check("a role the locale's grammar chose is accepted (free per locale)",
              code == 0, out[-200:])
        code, out = insert(tmp, "de", "Sample_Template", "{1:obj} wird getroffen")
        check("dropping a slot refused", code != 0, out[-200:])
        code, out = insert(tmp, "de", "Sample_Count", "{0} trifft")
        check("count slot arity mismatch refused", code != 0, out[-200:])
        code, out = insert(tmp, "de", "Sample_Count", "…{0:#Nlg_StrPoints}")
        check("count family rename refused", code != 0, out[-200:])
        code, out = insert(tmp, "de", "Sample_Plain", "Ein einfacher Satz {0}.")
        check("plain -> template refused", code != 0, out[-200:])

        # ---- plural families ----
        code, out = insert(tmp, "ru", "Nlg_Points_other", "{0} пунктов")
        check("inapplicable category refused", code != 0 and "never" in out, out[-200:])
        code, out = insert(tmp, "ru", "Nlg_Points_few", "{0} пункта")
        check("generated family refused with the generator instruction",
              code != 0 and "nlg_migrate_templates" in out, out[-200:])

        # ---- gender tokens ----
        code, out = insert(tmp, "ru", "Rat_Gender", "FEMININE")
        check("uppercase gender refused", code != 0, out[-200:])

        # ---- stored forms ----
        code, out = insert(tmp, "ru", "Rat_Name_Gen", "крысы")
        check("stored form without --nlg-forms refused", code != 0, out[-200:])
        code, out = insert(tmp, "ru", "Rat_Name_Gen", "крысы", "--nlg-forms")
        check("stored form with --nlg-forms accepted", code == 0, out[-300:])
        code, out = insert(tmp, "ru", "Rat_Name_Gen", "крыса", "--nlg-forms")
        check("stored form equal to nominative refused", code != 0, out[-200:])

        # ---- agreement variants ----
        code, out = insert(tmp, "ru", "Char_Hit_p2", "ты ударил")
        check("inapplicable _p2 refused", code != 0 and "--nlg-agreement" in out, out[-200:])
        code, out = insert(tmp, "de", "Char_Hit_f", "…traf")
        check("agreement variant without flag refused", code != 0, out[-200:])
        code, out = insert(tmp, "de", "Char_Hit_f", "…hit", "--nlg-agreement")
        check("variant copy of base refused", code != 0, out[-200:])
        # de marks no gender on a past-tense subject (bd x2qj) - the real
        # variant is inserted where the grammar carries it
        code, out = insert(tmp, "ru", "Char_Hit_f", "…ударила {1:obj}", "--nlg-agreement")
        check("real variant accepted", code == 0, out[-200:])
        code, out = insert(tmp, "de", "Char_Hit_pl", "…trafen", "--nlg-agreement")
        check("_pl refused anywhere", code != 0, out[-200:])

        # ---- legacy arrays ----
        code, out = insert(tmp, "de", "Char_Hit_0", "…")
        check("legacy array member refused", code != 0, out[-200:])

        # ---- selector never offers generated / inapplicable keys ----
        sys.path.insert(0, TOOLS)
        en_file = os.path.join(tmp, "RemixedDungeon", "src", "main", "res", "values", "strings_all.xml")
        import xml.etree.ElementTree as ET
        en_values = {e.get('name'): (e.text or "") for e in ET.parse(en_file).getroot()}
        for key, lang, why in (
            ("Nlg_Points_other", "ru", "generated"),
            ("Nlg_Points_one", "ru", "generated"),
            ("Rat_Gender", "de", "generated"),
            ("Char_Hit_0", "de", "generated"),
            ("Char_Hit_p2", "ru", "inapplicable"),
            ("Char_Hit_pl", "de", "inapplicable"),
        ):
            family = nlg_keys.classify(key, en_values)
            selectable = family in ("plain", "template", "stored_form", "agreement_variant") \
                and nlg_keys.applicable(lang, key)
            check(f"selector skips {key} ({lang}, {why})", not selectable,
                  f"family={family} applicable={nlg_keys.applicable(lang, key)}")

        # ---- check_missing_strings family grouping ----
        code, out = run(os.path.join(TOOLS, "check_missing_strings.py"), tmp)
        check("check_missing runs", code == 0, out[-200:])
        check("generated keys reported separately", "generated keys" in out, out[-400:])
        check("translatable count separated", "translatable missing" in out, out[-300:])

        # ---- validator on the scratch tree ----
        code, out = run(os.path.join(TOOLS, "validate_translations.py"), tmp)
        check("scratch tree validates", code == 0, out[-300:])

        # a corrupted template translation must fail the validator
        ru_file = os.path.join(tmp, "RemixedDungeon", "src", "main", "res",
                               "values-ru", "strings_all.xml")
        with open(ru_file, encoding="utf-8") as f:
            body = f.read()
        with open(ru_file, "w", encoding="utf-8") as f:
            f.write(body.replace("</resources>",
                                 '    <string name="Sample_Template">{0} hit</string>\n</resources>'))
        code, out = run(os.path.join(TOOLS, "validate_translations.py"), tmp)
        check("arity mismatch fails the validator", code != 0 and "arity" in out, out[-300:])
        with open(ru_file, "w", encoding="utf-8") as f:
            f.write(body.replace("</resources>",
                                 '    <string name="Nlg_Points_zero">ноль</string>\n</resources>'))
        code, out = run(os.path.join(TOOLS, "validate_translations.py"), tmp)
        check("bogus plural category fails the validator",
              code != 0 and "never selects" in out, out[-300:])

        # ---- CLDR plural categories and regional locale traits ----
        check("Belarusian integer categories", nlg_keys.locale_categories("be") == {"one", "few", "many"})
        check("Czech integer categories", nlg_keys.locale_categories("cs") == {"one", "few", "other"})
        check("Romanian integer categories", nlg_keys.locale_categories("ro") == {"one", "few", "other"})
        check("Serbian integer categories", nlg_keys.locale_categories("sr") == {"one", "few", "other"})
        check("Filipino integer categories", nlg_keys.locale_categories("fil") == {"one", "other"})
        check("Armenian integer categories", nlg_keys.locale_categories("hy") == {"one", "other"})
        check("European Portuguese integer categories",
              nlg_keys.locale_categories("pt-rPT") == {"one", "other"})
        check("regional article languages use gender",
              nlg_keys.uses_gender("es-rMX") and nlg_keys.uses_gender("pt-rPT"))
        check("regional article languages carry _p2",
              nlg_keys.applicable("es-rMX", "Char_Hit_p2")
              and nlg_keys.applicable("pt-rPT", "Char_Hit_p2"))
        checks = [
            ("be", 1, "one"), ("be", 2, "few"), ("be", 5, "many"),
            ("cs", 1, "one"), ("cs", 2, "few"), ("cs", 22, "other"),
            ("ro", 0, "few"), ("ro", 1, "one"), ("ro", 20, "other"), ("ro", 101, "few"),
            ("sr", 1, "one"), ("sr", 21, "one"), ("sr", 12, "other"),
            ("ar", 101, "other"),
            ("fil", 0, "one"), ("fil", 4, "other"), ("fil", 10, "one"), ("fil", 14, "other"),
            ("hy", 0, "one"), ("hy", 1, "one"), ("hy", 2, "other"),
            ("pt-rPT", 0, "other"), ("pt-rPT", 1, "one"), ("pt-rPT", 2, "other"),
        ]
        for lang, n, expected in checks:
            got = nlg_lang_matrix.plural_category(lang, n)
            check(f"plural port {lang} n={n}", got == expected, f"got {got}, want {expected}")

        # ---- refresh_forms keeps hand-authored German dative forms ----
        refresh_tmp = tempfile.mkdtemp(prefix="nlg_refresh_")
        old = (nlg_forms.RES, nlg_forms.generate_slavic, nlg_forms.generate_item_objectives,
               nlg_forms.generate_pl, nlg_forms.generate_indef)
        try:
            nlg_forms.RES = Path(refresh_tmp)
            for locale in ("ru", "uk", "pl", "fr", "it", "es", "pt-rBR", "nl", "de"):
                d = Path(refresh_tmp) / ("values-" + locale)
                d.mkdir()
                body = (
                    '<string name="Rat_Name">Ratte</string>\n'
                    '<string name="Rat_Name_Dat">einer Ratte</string>\n'
                    '<string name="Rat_Name_Indef">eine Ratte</string>\n'
                ) if locale == "de" else ""
                (d / "strings_all.xml").write_text(
                    '<?xml version="1.0" encoding="utf-8"?>\n<resources>\n'
                    + body + "</resources>\n", encoding="utf-8")
            nlg_forms.generate_slavic = lambda *_: None
            nlg_forms.generate_item_objectives = lambda *_: None
            nlg_forms.generate_pl = lambda *_: None
            nlg_forms.generate_indef = lambda *_: None
            nlg_forms.refresh_forms(["Rat"])
            de_xml = (Path(refresh_tmp) / "values-de" / "strings_all.xml").read_text(encoding="utf-8")
            check("refresh keeps German Dat", 'name="Rat_Name_Dat"' in de_xml, de_xml)
            check("refresh drops generator-owned German Indef",
                  'name="Rat_Name_Indef"' not in de_xml, de_xml)
        finally:
            (nlg_forms.RES, nlg_forms.generate_slavic, nlg_forms.generate_item_objectives,
             nlg_forms.generate_pl, nlg_forms.generate_indef) = old
            shutil.rmtree(refresh_tmp, ignore_errors=True)
    finally:
        shutil.rmtree(tmp, ignore_errors=True)

    print()
    if FAILURES:
        print(f"{len(FAILURES)} FAILED: " + ", ".join(FAILURES))
        return 1
    print("all nlg l10n tool checks passed")
    return 0


if __name__ == "__main__":
    sys.exit(main())
