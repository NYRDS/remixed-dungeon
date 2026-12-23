#!/usr/bin/env python3
"""
Randomly select a string id that is present in English but missing in one of
the other languages - one the locale's grammar can actually carry (bd eotv).

Never selected: generated keys (plural families, legacy gender arrays, gender
tokens) and NLG keys whose shape the locale's grammar never carries - adding
them would be dead data. Selected with the instruction for their family:
plain/template strings get the normal translation flow, stored forms and
agreement variants get their guided write path.
"""

import os
import random
import sys
from xml.etree import ElementTree as ET

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import nlg_keys

SELECTABLE_FAMILIES = ("plain", "template", "stored_form", "agreement_variant")


def extract_strings_from_xml(file_path):
    try:
        tree = ET.parse(file_path)
        root = tree.getroot()

        strings = set()
        values = {}
        for string_elem in root.findall('string'):
            name = string_elem.get('name')
            if name:
                strings.add(name)
                values[name] = string_elem.text or ""
        return strings, values
    except ET.ParseError as e:
        print(f"Error parsing XML file {file_path}: {e}")
        return set(), {}


def find_localization_files(base_path):
    localization_files = {}
    res_dir = os.path.join(base_path, "RemixedDungeon", "src", "main", "res")
    for dir_name in os.listdir(res_dir):
        if dir_name.startswith("values-") and os.path.isdir(os.path.join(res_dir, dir_name)):
            strings_file = os.path.join(res_dir, dir_name, "strings_all.xml")
            if os.path.exists(strings_file):
                localization_files[dir_name.replace("values-", "")] = strings_file
    return localization_files


def main():
    if len(sys.argv) < 2:
        print("Usage: python select_random_missing_string.py <project_base_path> [language_code]")
        sys.exit(1)

    base_path = sys.argv[1]
    target_language = sys.argv[2] if len(sys.argv) > 2 else None

    english_file = os.path.join(base_path, "RemixedDungeon", "src", "main", "res",
                                "values", "strings_all.xml")
    if not os.path.exists(english_file):
        print(f"English strings file not found: {english_file}")
        sys.exit(1)

    print("Extracting strings from English file...")
    english_strings, en_values = extract_strings_from_xml(english_file)
    print(f"Found {len(english_strings)} strings in English file")

    localization_files = find_localization_files(base_path)
    print(f"Found {len(localization_files)} localization files")

    if target_language:
        if target_language not in localization_files:
            print(f"Language '{target_language}' not found in localizations.")
            print(f"Available: {', '.join(sorted(localization_files))}")
            sys.exit(1)
        localization_files = {target_language: localization_files[target_language]}

    all_missing = []   # (string_id, lang, family)
    skipped = 0
    for lang_code, file_path in sorted(localization_files.items()):
        print(f"\nChecking {lang_code}...")
        localized_strings, _ = extract_strings_from_xml(file_path)
        missing = english_strings - localized_strings
        work = []
        for name in sorted(missing):
            family = nlg_keys.classify(name, en_values)
            if family not in SELECTABLE_FAMILIES:
                skipped += 1
                continue
            if not nlg_keys.applicable(lang_code, name):
                skipped += 1
                continue
            work.append((name, lang_code, family))
        print(f"Found {len(work)} selectable missing strings in {lang_code} "
              f"({len(missing) - len(work)} generated/guided/inapplicable NLG keys skipped)")

        all_missing.extend(work)

    if not all_missing:
        print("\nNo missing translatable strings found in any language!")
        return

    selected, language, family = random.choice(all_missing)
    english_value = en_values.get(selected)

    print(f"\n--- Randomly Selected Missing String ---")
    print(f"String ID: {selected}")
    print(f"Family:    {family}")
    print(f"Missing in language: {language}")
    print(f"English value: {english_value if english_value else 'NOT FOUND'}")
    help_text = nlg_keys.FAMILY_HELP.get(family)
    if help_text:
        print(f"How to do it: {help_text}")

    print(f"\nTo check usage of this string in code:")
    print(f"python3 tools/find_string_usage.py {selected} {base_path}")


if __name__ == "__main__":
    main()
