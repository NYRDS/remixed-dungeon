#!/usr/bin/env python3
import json
import os
import re
import sys
from lxml import etree as ElementTree

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), '..', 'tools'))
import min_locale

xml_ext = '.xml'
values_dir = '../RemixedDungeon/src/main/res/'

escape_apostrophe = re.compile(r"(?<!\\)'")

r_strings = set()
r_arrays = set()

d_strings = {}
d_arrays = {}

locales = []

strings_files = ['RemixedDungeon/src/main/res/values/strings_not_translate.xml',
                 'RemixedDungeon/src/main/res/values/strings_api_signature.xml',
                 'RemixedDungeon/src/main/res/values/string_arrays.xml',
                 'RemixedDungeon/src/main/res/values/strings_all.xml']

for file in strings_files:
    pfile = ElementTree.parse('../' + file).getroot()

    for entry in pfile:
        if entry.tag not in ["string", "string-array"]:
            continue

        entry_name = entry.get("name")
        if entry.tag == 'string':
            r_strings.add(entry_name)

        if entry.tag == 'string-array':
            d_arrays[entry_name] = []
            for e in entry:
                d_arrays[entry_name].append(e.text.replace("@string/", ""))

            r_arrays.add(entry_name)

def unescape(arg):
    return arg.replace("\\\\", "\\")\
        .replace("\\\\", "\\")\
        .replace("&gt;", ">")\
        .replace("&lt;", "<")

def process_xml(in_file_name:str, jsonData):
    xml_data = ElementTree.parse(in_file_name).getroot()

    for entry in xml_data:

        if entry.tag not in ["string", "string-array"]:
            continue

        entry_name = entry.get("name")

        if entry.tag == "string" and entry_name is not None:
            jsonStr = (unescape(entry.text or '').replace(r"\'", "'")
                       .replace(r"\’", "’")
                       .replace(r"\?", "?")
                       .replace(r"\ n","\n")
                       .replace(r"\%", "%")
                       .replace(r"\ "," "))
            if jsonStr == '""':
                jsonStr = ""

            d_strings[locale_code][entry.get("name")] = jsonStr
        
            jsonData.write(json.dumps([entry_name, jsonStr], ensure_ascii=False))
            jsonData.write("\n")

# where the strings_<lang>.json files go (default: the desktop game's l10ns)
L10N_DIR = os.environ.get("RPD_L10N_DIR", "src/desktop/l10ns")
os.makedirs(L10N_DIR, exist_ok=True)

locale_remap = { 'pt-rBR': 'pt_BR', 'zh-rCN':'zh_CN', 'zh-rTW':'zh_TW'}
for root, dirs, files in os.walk(values_dir):
    if 'values' not in root:
        continue

    locale_code = 'en'
    parts = root.split("values-")
    if len(parts) == 2:
        locale_code = parts[1]

    if locale_code in locale_remap:
        locale_code = locale_remap[locale_code]

    locales.append(locale_code)
    d_strings[locale_code] = {}

    jsonData = open(f"{L10N_DIR}/strings_{locale_code}.json", "w", encoding='utf8')
    for file in files:

        if file.endswith(xml_ext):
            #print(root, file, locale_code)
            process_xml(root + "/" + file, jsonData)

    jsonData.close()


REF_PREFIX = "@string/"

def resolve_ref(locale_code, value):
    """An alias entry (@string/X) is resolved to the referenced string of this
    locale (en fallback) - statically what Android resolves at runtime in the
    caller's configuration (device-verified 2026-12-22, bd y0gd)."""
    if value.startswith(REF_PREFIX):
        ref = value[len(REF_PREFIX):]
        return d_strings[locale_code].get(ref) or d_strings["en"].get(ref) or value
    return value


for locale in locales:
    # a locale that carries no variant of its own inherits the alias of the
    # default strings, resolved against its own referenced string
    for key, value in d_strings["en"].items():
        if value.startswith(REF_PREFIX) and key not in d_strings[locale]:
            d_strings[locale][key] = resolve_ref(locale, value)

    jsonData = open(f"{L10N_DIR}/strings_{locale}.json", "w", encoding='utf8')

    for key, jsonStr in d_strings[locale].items():
        # bd wjs7: non-en/ru locales ship only the minimal menu + loader keys;
        # the rest arrives via loadable translation packs
        if min_locale.is_minimal_locale(locale) and not min_locale.keep_key(key):
            continue
        jsonData.write(unescape(json.dumps([key, resolve_ref(locale, jsonStr)], ensure_ascii=False)))
        jsonData.write("\n")

    for key, array in d_arrays.items():
        localizedArray = [key]
        for s_key in array:
            value = d_strings["en"][s_key]
            if s_key in d_strings[locale]:
                value = d_strings[locale][s_key]

            localizedArray.append(value)

        jsonData.write(unescape(json.dumps(localizedArray, ensure_ascii=False)))
        jsonData.write("\n")

    jsonData.close()
