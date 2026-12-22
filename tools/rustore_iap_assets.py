#!/usr/bin/env python3
"""Generate RuStore in-app product assets (icons + description manifest) from game resources.

Console constraints (verified 2026-12-22):
- description: ONE string per product (the ru/en/zh tabs in the edit form are cosmetic -
  the backend stores a single description, Accept-Language is ignored). Max 200 chars,
  NO newlines (multiline silently breaks Save). Set the RU text with the ru tab active;
- icon: PNG/JPG, max 1 MB, 256x256 px, shown in the RuStore Pay payment sheet;
- name: single field (max 55).

Sources: hat names/descriptions = <Kind>_Name / <Kind>_Info strings (values-ru + values/),
hat icons = frame 0 of hero_modern/accessories/<Kind>.png (1024x32 strip, 32x32 RGBA frames),
supporter level icons = chest frames in ui/icons.png (the game's own donation-level icons),
supporter descriptions = WndDonate_<metal>DonateText strings.

Usage: python3 tools/rustore_iap_assets.py /tmp/rustore_products
Writes <out>/manifest.json and <out>/<sku>.png for all 21 hats + 4 supporter levels.
"""
import html
import json
import os
import re
import sys

from PIL import Image

REPO = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
RES = os.path.join(REPO, 'RemixedDungeon', 'src', 'main', 'res')
ASSETS = os.path.join(REPO, 'RemixedDungeon', 'src', 'main', 'assets')

# sellable kinds = KIND_NAMES minus nonIap (PlagueDoctorMask, PlagueDoctorMaskHood, MedicineMask)
HATS = ['Fez', 'Pumpkin', 'Capotain', 'Bowknot', 'Nightcap', 'RabbitEars', 'WizardHat',
        'Shades', 'NekoEars', 'PirateSet', 'ZombieMask', 'VampireSkull', 'Ushanka',
        'SantaHat', 'Rudolph', 'GnollCostume', 'ChaosHelmet', 'DogeMask', 'FilteredMask',
        'FullFaceMask', 'KrampusHead']
CHEST_FRAMES = {  # uvRect in ui/icons.png
    'supporter_level_1': (63, 46, 77, 59),
    'supporter_level_2': (79, 46, 93, 59),
    'supporter_level_3': (95, 46, 109, 59),
    'supporter_level_4': (95, 61, 109, 74),
}
SUPPORTER_NAMES = {
    'supporter_level_1': ('Серебряный Пиксель', 'Silver Pixel'),
    'supporter_level_2': ('Золотой Пиксель', 'Gold Pixel'),
    'supporter_level_3': ('Рубиновый Пиксель', 'Ruby Pixel'),
    'supporter_level_4': ('Царский Пиксель', 'Royal Pixel'),
}
SUPPORTER_METAL = {'supporter_level_1': 'silver', 'supporter_level_2': 'gold',
                   'supporter_level_3': 'ruby', 'supporter_level_4': 'royal'}


def load_strings(path):
    data = open(path, encoding='utf-8').read()

    def get(sid):
        m = re.search(r'<string name="%s">(.*?)</string>' % sid, data, re.S)
        return m.group(1) if m else None
    return get


def clean(s, limit=195):
    """Unescape Android string resources, flatten newlines, cap at the console limit."""
    if not s:
        return s
    s = html.unescape(s)
    s = s.replace('\\n', ' ').replace("\\'", "'").replace('\\"', '"')
    s = re.sub(r'\s+', ' ', s).strip()
    if len(s) > limit:
        s = s[:limit].rsplit(' ', 1)[0].rstrip(',.;:!?') + '…'
    return s


def main(out_dir):
    os.makedirs(out_dir, exist_ok=True)
    ru = load_strings(os.path.join(RES, 'values-ru', 'strings_all.xml'))
    en = load_strings(os.path.join(RES, 'values', 'strings_all.xml'))
    manifest = {}

    for kind in HATS:
        code = kind.lower()
        strip = Image.open(os.path.join(ASSETS, 'hero_modern', 'accessories', '%s.png' % kind)).convert('RGBA')
        frame = strip.crop((0, 0, 32, 32)).crop(strip.crop((0, 0, 32, 32)).getbbox())
        scale = max(1, min(192 // frame.width, 192 // frame.height))
        frame = frame.resize((frame.width * scale, frame.height * scale), Image.NEAREST)
        canvas = Image.new('RGBA', (256, 256), (0, 0, 0, 0))
        canvas.paste(frame, ((256 - frame.width) // 2, (256 - frame.height) // 2), frame)
        canvas.save(os.path.join(out_dir, code + '.png'))
        manifest[code] = {
            'name_ru': clean(ru(kind + '_Name'), 55), 'name_en': clean(en(kind + '_Name'), 55),
            'desc_ru': clean(ru(kind + '_Info')), 'desc_en': clean(en(kind + '_Info')),
            'icon': os.path.join(out_dir, code + '.png')}

    icons = Image.open(os.path.join(ASSETS, 'ui', 'icons.png')).convert('RGBA')
    for code, (l, t, r, b) in CHEST_FRAMES.items():
        frame = icons.crop((l, t, r, b))
        frame = frame.resize((frame.width * 16, frame.height * 16), Image.NEAREST)
        canvas = Image.new('RGBA', (256, 256), (0, 0, 0, 0))
        canvas.paste(frame, ((256 - frame.width) // 2, (256 - frame.height) // 2), frame)
        canvas.save(os.path.join(out_dir, code + '.png'))
        metal = SUPPORTER_METAL[code]
        manifest[code] = {
            'name_ru': SUPPORTER_NAMES[code][0], 'name_en': SUPPORTER_NAMES[code][1],
            'desc_ru': clean(ru('WndDonate_%sDonateText' % metal)),
            'desc_en': clean(en('WndDonate_%sDonateText' % metal)),
            'icon': os.path.join(out_dir, code + '.png')}

    json.dump(manifest, open(os.path.join(out_dir, 'manifest.json'), 'w', encoding='utf-8'),
              ensure_ascii=False, indent=1)
    print('wrote %d products to %s' % (len(manifest), out_dir))


if __name__ == '__main__':
    main(sys.argv[1] if len(sys.argv) > 1 else '/tmp/rustore_products')
