#!/usr/bin/env python3
"""
Identify missing strings in localizations by comparing them against the English
strings_all.xml file.

String ids are grouped by NLG key family (tools/nlg_keys.py, bd eotv):

  translatable   plain text and slot templates - the real translation work
  generated      plural families, legacy gender arrays, gender tokens -
                 generated keys, never hand-translated, never selected as work
  guided         stored forms and agreement variants - written through the
                 guided insert paths of insert_translated_string.py; keys
                 whose shape the locale's grammar cannot carry are reported
                 as inapplicable dead data, never as work
"""

import os
import sys
from xml.etree import ElementTree as ET

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import nlg_keys


def extract_strings_from_xml(file_path):
    """(names set, name->value dict) of one strings file."""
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

    for dir_name in sorted(os.listdir(res_dir)):
        if dir_name.startswith("values-") and os.path.isdir(os.path.join(res_dir, dir_name)):
            strings_file = os.path.join(res_dir, dir_name, "strings_all.xml")
            if os.path.exists(strings_file):
                localization_files[dir_name.replace("values-", "")] = strings_file

    return localization_files


def main():
    if len(sys.argv) < 2:
        print("Usage: python check_missing_strings.py <project_base_path>")
        sys.exit(1)

    base_path = sys.argv[1]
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

    for lang_code, file_path in sorted(localization_files.items()):
        print(f"\n--- Checking {lang_code} ---")
        localized_strings, _ = extract_strings_from_xml(file_path)
        missing = english_strings - localized_strings

        if not missing:
            print(f"All strings present in {lang_code} (no missing strings)")
            continue

        work, generated, guided, inapplicable = [], [], [], []
        for name in sorted(missing):
            family = nlg_keys.classify(name, en_values)
            if family in ("plain", "template"):
                work.append(name)
            elif family in ("plural_family", "legacy_array", "gender_token"):
                generated.append(name)
            elif nlg_keys.applicable(lang_code, name):
                guided.append(name)
            else:
                inapplicable.append(name)

        if work:
            print(f"Missing {len(work)} translatable strings in {lang_code}:")
            for name in work:
                tag = "   [slot template]" if nlg_keys.is_template(en_values.get(name)) else ""
                print(f"  - {name}{tag}")
        else:
            print(f"No plain/template strings missing in {lang_code}")
        if guided:
            print(f"  {len(guided)} NLG keys with a guided write path "
                  f"(stored forms / agreement variants - see TRANSLATION_TASK.md, "
                  f"not machine-translated):")
            for name in guided[:10]:
                print(f"    - {name}")
            if len(guided) > 10:
                print(f"      ... and {len(guided) - 10} more")
        if generated:
            print(f"  {len(generated)} generated keys (plural families / gender "
                  f"tokens / legacy arrays) - DO NOT hand-translate "
                  f"(nlg_migrate_templates.py generates them)")
        if inapplicable:
            print(f"  {len(inapplicable)} inapplicable NLG keys (a grammar shape "
                  f"this locale never carries) - dead data, never add")

    print(f"\n--- Summary ---")
    print(f"Total English strings: {len(english_strings)}")
    for lang_code, file_path in sorted(localization_files.items()):
        localized_strings, _ = extract_strings_from_xml(file_path)
        missing = english_strings - localized_strings
        work = sum(1 for m in missing
                   if nlg_keys.classify(m, en_values) in ("plain", "template"))
        print(f"{lang_code}: {work} translatable missing "
              f"({len(missing) - work} generated/guided/inapplicable NLG keys)")


if __name__ == "__main__":
    main()
