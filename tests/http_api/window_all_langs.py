#!/usr/bin/env python3
"""All-languages autotest for the lua window bridge (migration r1..r4 windows).

For every UI language enabled in WndSettings.langNames: switches the live
game's language (GamePreferences:uiLanguage - it resets the scene), opens
every migrated window, requires the ScriptedWindow "overflow" dump to be
empty (widgets sticking out of the window / overlapping siblings - see
ScriptedWindow.overflowDump), and with --shots saves /debug/screenshot_window
PNGs to OUT/<lang>/<wnd>.png for eyeballing.

Overflow checks work on any platform (headless included); PNGs need the
windowed desktop build (headless has no GL).
"""
import json
import os
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

BASE = os.environ.get("RPD_BASE", "http://127.0.0.1:8080")
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))
OUT = sys.argv[1] if len(sys.argv) > 1 else "/tmp/wnd_langs"
SHOTS = "--shots" in sys.argv
ONLY = None
for a in sys.argv[2:]:
    if a.startswith("--langs="):
        ONLY = a.split("=", 1)[1].split(",")

# WndSettings.lang lang codes, same order as the 18 enabled langNames
LANGS = ONLY or ["en", "ru", "fr", "pl", "es", "ko", "pt_BR", "it", "de",
                 "zh_CN", "zh_TW", "tr", "uk", "ms", "hu", "in", "el", "ja"]

WINDOWS = ["chooseway_lua", "chooseway_lua_lich", "tileskind_lua", "balance_lua",
           "stepontrap_lua", "chasmjump_lua", "resurrect_lua", "resurrect_lua_necro",
           "portal_lua", "portal_lua_return", "trade_buy", "trade_sell",
           # r6a spec demos: tabs + scroll (scripts/windows/specDemo.lua)
           "tabs_lua", "scroll_lua",
           # r6b: item/heap info popup (scripts/windows/infoItem.lua)
           "infoitem_lua", "infoitem_up_lua", "infoitem_heap_lua",
           # r6c: cell-examine popup (scripts/windows/infoCell.lua)
           "infocell_lua",
           # r6d: badge popup (scripts/windows/badge.lua)
           "badge_lua",
           # r7b: class popup (scripts/windows/classWnd.lua; _mastery = 2 tabs)
           "classwnd_lua", "classwnd_mastery_lua",
           # r7c: char window (scripts/windows/charWnd.lua; hero + mob shapes)
           "charwnd_lua", "charwnd_mob_lua",
           # r7d: the catalog (scripts/windows/catalogus.lua)
           "catalogus_lua",
           # s2: pet family (scripts/windows/wndPet*.lua; needs a spawned pet)
           "petbag_lua", "petoptions_lua", "petselect_lua",
           # s3: leaf info windows (scripts/windows/wnd*.lua)
           "wndjournal_lua", "wndbuffinfo_lua", "wndherospells_lua",
           "wndspellinfo_lua", "wndlibrarycatalogue_lua",
           # s4: the bag keystone + item popup
           "wndbag_lua", "wnditem_lua"]

LUA = 'local RPD = require "scripts/lib/commonClasses" %s'
PROBE = LUA % 'return RPD.textById("Chasm_No")'
TRADE_SETUP = ('local g = luajava.newInstance("com.watabou.pixeldungeon.items.Gold", 5000) '
               'g:collect(RPD.Dungeon.hero:getBelongings().backpack) '
               '_G.rat = RPD.MobFactory:mobByName("Rat") '
               '_G.stock = RPD.ItemFactory:itemByName("Torch") _G.stock:quantity(5) '
               '_G.rat:collect(_G.stock) '
               '_G.goods = RPD.ItemFactory:itemByName("Sword") RPD.Dungeon.hero:collect(_G.goods) '
               'return "ok"')
TRADE_BUY = '_G.lastWnd = require "scripts/windows/tradeItem".show(_G.stock, _G.rat, true) return "ok"'
TRADE_SELL = '_G.lastWnd = require "scripts/windows/tradeItem".show(_G.goods, _G.rat, false) return "ok"'
# the pet windows need a living humanoid pet (and items to show in the grid);
# _G.petZombie survives between cases, respawned when the level changed
PET_SETUP = ('local SW = luajava.bindClass("com.nyrds.pixeldungeon.windows.ScriptedWindow") '
             'local w = SW:lastShown() if w ~= nil then w:hide() end '
             'local RPD = require "scripts/lib/commonClasses" '
             'local found = nil '
             'local mobs = RPD.Dungeon.level.mobs local mt = mobs:toArray() '
             'for i = 1, mobs:size() do local m = mt[i] '
             '  if m:isPet() and m:isAlive() and m:getEntityKind() == "Zombie" then found = m end end '
             'if found == nil then '
             '  found = RPD.MobFactory:mobByName("Zombie") '
             '  local L = RPD.Dungeon.level local cell = RPD.Dungeon.hero:getPos() '
             '  for dy=-1,1 do for dx=-1,1 do local c = RPD.Dungeon.hero:getPos() + dx + dy*L:getWidth() '
             '  if c > 0 and c < L:getLength() and L.passable[c] then cell = c end end end '
             '  found:setPos(cell) '
             '  RPD.Dungeon.level:spawnMob(found, 0) '
             '  found:makePet(RPD.Dungeon.hero) '
             '  local sword = RPD.ItemFactory:itemByName("Sword") '
             '  sword:collect(found:getBelongings().backpack) '
             '  local torches = RPD.ItemFactory:itemByName("Torch") torches:quantity(10) '
             '  torches:collect(found:getBelongings().backpack) '
             'end '
             '_G.petZombie = found return "ok"')
PET_BAG = '_G.lastWnd = require "scripts/windows/wndPetBag".show(RPD.Dungeon.hero, _G.petZombie) return "ok"'
PET_OPTIONS = '_G.lastWnd = require "scripts/windows/wndPetInventoryOptions".show(RPD.Dungeon.hero, _G.petZombie) return "ok"'
PET_SELECT = '_G.lastWnd = require "scripts/windows/wndPetSelect".show(RPD.Dungeon.hero) return "ok"'
# s3 leaf windows: the buff one needs a buff applied first; the spell info
# one needs the hero's first castable spell
S3_JOURNAL = '_G.lastWnd = require "scripts/windows/wndJournal".show() return "ok"'
S3_BUFF_SETUP = 'local RPD = require "scripts/lib/commonClasses" _G.buffInfoBuff = RPD.Buffs.Buff:affect(RPD.Dungeon.hero, "MindVision") if _G.buffInfoBuff == nil then return "no buff" end return "ok"'
S3_BUFF = '_G.lastWnd = require "scripts/windows/wndBuffInfo".show(_G.buffInfoBuff) return "ok"'
S3_HEROSPELLS = '_G.lastWnd = require "scripts/windows/wndHeroSpells".show(RPD.Dungeon.hero, nil) return "ok"'
S3_SPELL_SETUP = ('local RPD = require "scripts/lib/commonClasses" '
                  'local hero = RPD.Dungeon.hero '
                  'local names = RPD.SpellFactory:getSpellsByAffinity(hero:getHeroClass():getMagicAffinity()) '
                  '_G.spellInfoSpell = nil '
                  'for i = 0, names:size() - 1 do local s = RPD.SpellFactory:getSpellByName(names:get(i)) '
                  'if s:level() <= hero:skillLevel() then _G.spellInfoSpell = s break end end '
                  'if _G.spellInfoSpell == nil then return "no spell" end return "ok"')
S3_SPELL = '_G.lastWnd = require "scripts/windows/wndSpellInfo".show(_G.spellInfoSpell, RPD.Dungeon.hero) return "ok"'
S3_LIBRARY = '_G.lastWnd = require "scripts/windows/wndLibraryCatalogue".show("item", "Items") return "ok"'
# s4: the bag (needs a stocked backpack so the grid has content) + the item
# popup over it
S4_BAG_SETUP = ('local RPD = require "scripts/lib/commonClasses" '
                'local SW = luajava.bindClass("com.nyrds.pixeldungeon.windows.ScriptedWindow") '
                'local w = SW:lastShown() if w ~= nil then w:hide() end '
                'local hero = RPD.Dungeon.hero '
                'local sword = RPD.ItemFactory:itemByName("Sword") sword:collect(hero:getBelongings().backpack) '
                'local torches = RPD.ItemFactory:itemByName("Torch") torches:quantity(10) '
                'torches:collect(hero:getBelongings().backpack) '
                'RPD.WndBag:select(hero, nil, nil, RPD.BackpackMode.ALL, nil, nil) return "ok"')
S4_BAG = 'local RPD = require "scripts/lib/commonClasses" _G.lastWnd = _G.ScriptedWindows.wndBag return "ok"'
S4_ITEM = 'local RPD = require "scripts/lib/commonClasses" _G.lastWnd = require "scripts/windows/wndItem".show(_G.s4Item, RPD.Dungeon.hero, true) return "ok"'
S4_ITEM_SETUP = ('local RPD = require "scripts/lib/commonClasses" '
                 'local SW = luajava.bindClass("com.nyrds.pixeldungeon.windows.ScriptedWindow") '
                 'local w = SW:lastShown() if w ~= nil then w:hide() end '
                 '_G.s4Item = RPD.ItemFactory:itemByName("Sword") '
                 '_G.s4Item:collect(RPD.Dungeon.hero:getBelongings().backpack) return "ok"')
HIDE_PREV = ('local SW = luajava.bindClass("com.nyrds.pixeldungeon.windows.ScriptedWindow") '
             'local w = SW:lastShown() if w ~= nil then w:hide() end return "ok"')
OVERFLOW = ('local SW = luajava.bindClass("com.nyrds.pixeldungeon.windows.ScriptedWindow") '
            'local w = SW:lastShown() if w == nil then return "NO-WINDOW" end return w:overflowDump()')
# trade windows are shown via lua_eval, so their fits comes from this probe:
# inner window rect vs the visible UI canvas (chrome shadow spill is cosmetic)
FITS = ('local SW = luajava.bindClass("com.nyrds.pixeldungeon.windows.ScriptedWindow") '
        'local PS = luajava.bindClass("com.watabou.pixeldungeon.scenes.PixelScene") '
        'local w = SW:lastShown() if w == nil then return "NO-WINDOW" end '
        'local ui = PS.uiCamera '
        'if ui == nil then return "?" end '
        'if w:getWidth() <= ui.width + 0.5 and w:getHeight() <= ui.height + 0.5 then return "yes" end '
        'return "no"')


def get(path, timeout=40):
    try:
        with OPENER.open(BASE + path, timeout=timeout) as r:
            return r.read()
    except urllib.error.HTTPError as e:
        return e.read()


def api(path):
    return json.loads(get(path).decode())


def lua(code):
    return get("/debug/lua_eval?code=" + urllib.parse.quote(code)).decode()


def wait_ready(deadline_s=60):
    t0 = time.time()
    while time.time() - t0 < deadline_s:
        try:
            st = api("/debug/get_game_state")
            if "hero" in st:
                return True
        except Exception:
            pass
        time.sleep(1.5)
    return False


def open_window(wnd):
    """Returns (size, overflow, fits, ok)."""
    if wnd == "trade_buy" or wnd == "trade_sell" or wnd.startswith("pet") or wnd.startswith("wnd"):
        if wnd == "trade_buy" or wnd == "trade_sell":
            if api("/debug/lua_eval?code=" + urllib.parse.quote(
                    LUA % TRADE_SETUP)).get("result") != "ok":
                return "?", "TRADE-SETUP-FAILED", None, False
            code = LUA % (TRADE_BUY if wnd == "trade_buy" else TRADE_SELL)
        else:
            if api("/debug/lua_eval?code=" + urllib.parse.quote(PET_SETUP)).get("result") != "ok":
                return "?", "PET-SETUP-FAILED", None, False
            # the buff/spell-info windows need a fixture set up first
            setups = {"wndbuffinfo_lua": S3_BUFF_SETUP, "wndspellinfo_lua": S3_SPELL_SETUP,
                      "wndbag_lua": S4_BAG_SETUP, "wnditem_lua": S4_ITEM_SETUP}
            shows = {"petbag_lua": PET_BAG, "petoptions_lua": PET_OPTIONS,
                     "petselect_lua": PET_SELECT,
                     "wndjournal_lua": S3_JOURNAL,
                     "wndherospells_lua": S3_HEROSPELLS,
                     "wndlibrarycatalogue_lua": S3_LIBRARY,
                     "wndbuffinfo_lua": S3_BUFF, "wndspellinfo_lua": S3_SPELL,
                     "wndbag_lua": S4_BAG, "wnditem_lua": S4_ITEM}
            setup = setups.get(wnd)
            if setup is not None:
                if api("/debug/lua_eval?code=" + urllib.parse.quote(setup)).get("result") != "ok":
                    return "?", "S3-SETUP-FAILED", None, False
            code = LUA % shows[wnd]
        r = api("/debug/lua_eval?code=" + urllib.parse.quote(code))
        if r.get("result") != "ok":
            return "?", "SHOW-FAILED: %s" % str(r.get("error", "?"))[:90], None, False
        time.sleep(0.8)
        of = api("/debug/lua_eval?code=" + urllib.parse.quote(OVERFLOW)).get("result", "?")
        ft = api("/debug/lua_eval?code=" + urllib.parse.quote(FITS)).get("result", "?")
        return "?", ("" if of in ("", None) else str(of)), (ft == "yes"), True
    r = api(f"/debug/open_window?wnd={wnd}")
    if not r.get("success"):
        return "?", f"OPEN-FAILED: {r.get('error', '?')[:80]}", None, False
    time.sleep(0.7)
    return r.get("size", "?"), r.get("overflow", ""), r.get("fits"), True


def main():
    os.makedirs(OUT, exist_ok=True)
    state = api("/debug/get_game_state")
    if "hero" not in state:
        print("start a game first (/debug/start_game)")
        return 2
    orig = api("/debug/set_lang").get("lang", "en")
    # en reference for the localization probe: if a switched lang still shows
    # the en string, the switch did not take (the GamePreferences-not-in-lua
    # trap this test hit first)
    api("/debug/set_lang?lang=en")
    wait_ready()
    en_ref = api("/debug/lua_eval?code=" + urllib.parse.quote(PROBE)).get("result", "?")

    # landscape on desktop is the window aspect (landscape() = width > height,
    # eb539e12): /debug/window_size flips the real orientation, scene restarts
    orients = [("landscape", 800, 480), ("portrait", 480, 800)]

    failures = {}
    for orient, w, h in orients:
        api(f"/debug/window_size?w={w}&h={h}")
        if not wait_ready():
            print(f"{orient}: window never settled after resize")
            return 2
        for lang in LANGS:
            r = api(f"/debug/set_lang?lang={lang}")
            if not r.get("success") or r.get("lang") != lang:
                failures.setdefault(f"{lang}/{orient}", []).append(
                    f"switch failed: {json.dumps(r)[:100]}")
                continue
            if not wait_ready():
                failures.setdefault(f"{lang}/{orient}", []).append(
                    "scene never settled after switch")
                continue
            probe = api("/debug/lua_eval?code=" + urllib.parse.quote(PROBE)).get("result", "?")
            if lang != "en" and probe == en_ref:
                failures.setdefault(f"{lang}/{orient}", []).append(
                    f"probe string still en after switch ({en_ref!r})")
                continue
            os.makedirs(f"{OUT}/{orient}/{lang}", exist_ok=True)
            bad = []
            for wnd in WINDOWS:
                api("/debug/lua_eval?code=" + urllib.parse.quote(LUA % HIDE_PREV))
                time.sleep(0.3)
                size, overflow, fits, ok = open_window(wnd)
                if SHOTS and ok:
                    png = get("/debug/screenshot_window?pad=3", timeout=20)
                    if png[:4] == b"\x89PNG":
                        with open(f"{OUT}/{orient}/{lang}/{wnd}.png", "wb") as f:
                            f.write(png)
                if not ok:
                    bad.append(f"{wnd}: {overflow}")
                elif overflow:
                    bad.append(f"{wnd} [{size}]: overflow {overflow}")
                elif fits is False:
                    bad.append(f"{wnd} [{size}]: does not fit the screen")
            key = f"{lang}/{orient}"
            if bad:
                failures[key] = bad
            print(f"{key}: {'FAIL' if bad else 'clean'} ({len(WINDOWS) - len(bad)}/{len(WINDOWS)})", flush=True)

    # put the player's language and the landscape window back
    api("/debug/window_size?w=800&h=480")
    api(f"/debug/set_lang?lang={orig}")
    wait_ready()

    total = len(LANGS) * len(orients)
    print("\n=== summary ===")
    for key, msgs in sorted(failures.items()):
        for m in msgs:
            print(f"  {key}: {m}")
    if not failures:
        print(f"  all {total} lang x orientation combos x {len(WINDOWS)} windows clean")
        return 0
    return 1


if __name__ == "__main__":
    sys.exit(main())
