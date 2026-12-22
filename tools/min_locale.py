#!/usr/bin/env python3
"""Minimal shipped localization (bd wjs7).

"en" and "ru" ship fully localized. Every other locale keeps only the keys
below - the basic title menu, settings, the language picker, the mod stack
window and the translation-pack loader. Everything else falls back to
English until the player loads a translation pack at run-time (the pack is
an ordinary mod layer providing strings_XX.json).

Used from two places:
  CLI: python3 tools/min_locale.py <res-root>
       filters <res-root>/values-*/strings_all.xml in place (the android
       build runs it over a generated COPY of res/, never the source tree)
  lib: from min_locale import keep_key, FULL_LOCALES
       RemixedDungeonDesktop/make_json.py + the html twin filter their
       strings_XX.json output with keep_key()

The source values-*/ trees stay complete: the translation-maintenance
pipeline (tools/validate_translations.py et al) and wiki jobs keep working
on the full files, only the shipped artifacts get slimmed.
"""

import os
import sys

FULL_LOCALES = ("en", "ru")

# key prefixes considered part of the "minimal" surface: reach the game,
# open settings, pick a language, load a translation, manage mods
MINIMAL_PREFIXES = (
    "TitleScene_",
    "WndSettings_",
    "WndSelectLanguage_",
    "Wnd_Button_",
    "WndModsDisclaimer_",
    "WndTranslationLoad_",
    "WndModStack_",
    "WndModSelect_",
    "ModsButton_",
    "Mods_",
    "Mod_",
)

# exact keys outside those prefixes
MINIMAL_EXACT = (
    "app_name",
    "Misc_Info",
    "Misc_Warning",
    "Wnd_Message_ClientVersion",
    "Wnd_Message_LocaleNotSupported",
)


def locale_of_values_dir(dirname):
    """values -> 'en'; values-pt-rBR -> 'pt-rBR'; non-values dirs -> None."""
    if dirname == "values":
        return "en"
    if dirname.startswith("values-"):
        return dirname[len("values-"):]
    return None


def is_minimal_locale(locale_code):
    if os.environ.get("RPD_FULL_LOCALES"):
        return False   # tests and audits: every locale in full (tests/http_api/test_nlg.py)
    return locale_code is not None and locale_code not in FULL_LOCALES


def keep_key(name):
    return (
        name.startswith(MINIMAL_PREFIXES)
        or name in MINIMAL_EXACT
    )


def filter_xml_file(path):
    """Strip non-minimal <string> entries from one strings_all.xml.

    Returns (kept, dropped). Only <string> elements are filtered;
    string-arrays are en-only in this repo and never appear in locale dirs.
    """
    from lxml import etree

    parser = etree.XMLParser(strip_cdata=False, remove_blank_text=False)
    tree = etree.parse(path, parser)
    root = tree.getroot()

    kept = dropped = 0
    for entry in list(root):
        if entry.tag != "string":
            continue
        name = entry.get("name")
        if keep_key(name):
            kept += 1
        else:
            root.remove(entry)
            dropped += 1

    if dropped:
        tree.write(path, encoding="utf-8", xml_declaration=True)
    return kept, dropped


def filter_res_tree(res_root):
    """CLI entry: filter every minimal locale dir under a res/ root."""
    changed = []
    for entry in sorted(os.listdir(res_root)):
        locale_code = locale_of_values_dir(entry)
        if not is_minimal_locale(locale_code):
            continue
        path = os.path.join(res_root, entry, "strings_all.xml")
        if not os.path.exists(path):
            continue
        kept, dropped = filter_xml_file(path)
        changed.append((entry, kept, dropped))
    for entry, kept, dropped in changed:
        print("min_locale: %s kept %d, dropped %d" % (entry, kept, dropped))
    if not changed:
        print("min_locale: nothing to filter under %s" % res_root)


def main():
    if len(sys.argv) != 2:
        print(__doc__)
        sys.exit(2)
    filter_res_tree(sys.argv[1])


if __name__ == "__main__":
    main()
