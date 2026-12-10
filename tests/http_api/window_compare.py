#!/usr/bin/env python3
"""Live test for the lua window bridge (choose-way dialog).

Drives the running desktop game over /debug: opens both dialog shapes,
screenshots them (OUT dir), checks the sizes against the java baseline
recorded before WndChooseWay was removed, then presses every button.
"""
import json
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

BASE = "http://127.0.0.1:8080"
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))
OUT = sys.argv[1] if len(sys.argv) > 1 else "/tmp/wndcmp"


def get(path, timeout=30):
    try:
        with OPENER.open(BASE + path, timeout=timeout) as r:
            return r.read()
    except urllib.error.HTTPError as e:
        return e.read()


def api(path):
    return json.loads(get(path).decode())


def lua(code):
    return get("/debug/lua_eval?code=" + urllib.parse.quote(code)).decode()[:300]


def shot(name):
    data = get("/debug/screenshot")
    path = f"{OUT}/{name}.png"
    with open(path, "wb") as f:
        f.write(data)
    return path


PAIRS = sys.argv[2].split(',') if len(sys.argv) > 2 else []

HEAP_KINDS = ('local RPD = require "scripts/lib/commonClasses" local h = RPD.Dungeon.hero '
              'local heap = RPD.Dungeon.level:getHeap(h.pos) if not heap then return "no heap" end '
              'local t = {} for i = 0, heap.items:size() - 1 do t[#t+1] = heap.items:get(i):getEntityKind() end '
              'return table.concat(t, ",")')


def sub_class():
    return lua('local RPD = require "scripts/lib/commonClasses" return RPD.Dungeon.hero:getSubClass():name()')


def main():
    results = {}
    # the recorded sizes are the ENGLISH wraps - pin the language, a CJK
    # session wraps the descriptions shorter (r7d session lesson)
    api("/debug/set_lang?lang=en")
    time.sleep(3)
    api("/debug/start_game")
    time.sleep(2)
    # sizes of the java originals, recorded before they were removed;
    # r5 deviations on purpose (Mike ruling): tileskind buttons stacked
    # vertically (the java side-by-side autos overlapped in RU) and the
    # window widened 100 -> 120 (the stack at 100 was 165 tall - past the
    # 160-UI landscape canvas), resurrect narrowed from fullscreen 252 to 160.
    # r6a: chooseway/tileskind heights rebased 109/139/155 -> 104/134/145 -
    # the Guillotine packer pad-2 font fix (9b2325654) tightened the glyph
    # metrics after r5 recorded the old wrap, the same text now wraps one
    # line less; flows are unaffected (verified below)
    expected = {"chooseway_lua": "160x104", "chooseway_lua_lich": "160x134",
                "tileskind_lua": "120x145", "balance_lua": "120x96",
                "stepontrap_lua": "160x58", "chasmjump_lua": "160x58",
                # r4: resurrect/portal heights are deterministic in the lua
                # build (the java twins drifted +-8px on wrapped text); trade
                # heights depend on the rolled price label wrap -> width only
                "resurrect_lua": "160x74", "resurrect_lua_necro": "160x74",
                "portal_lua": "100x85", "portal_lua_return": "100x75"}
    for wnd, size in expected.items():
        r = api(f"/debug/open_window?wnd={wnd}")
        time.sleep(1.5)
        shot(wnd)
        results[wnd] = r
        print(wnd, r.get("size"), "expected", size, "OK" if r.get("size") == size else "MISMATCH")

    # java-vs-lua pairs for the windows still having a java twin
    from PIL import Image, ImageChops
    for name in PAIRS:
        shots = {}
        for variant in ("java", "lua"):
            r = api(f"/debug/open_window?wnd={name}_{variant}")
            time.sleep(1.5)
            shots[variant] = shot(f"{name}_{variant}")
            results[f"{name}_{variant}"] = r
        a = Image.open(shots["java"]).convert("RGB")
        b = Image.open(shots["lua"]).convert("RGB")
        diff = ImageChops.difference(a, b)
        px = sum(1 for p in diff.getdata() if p != (0, 0, 0))
        print(f"visual {name}: java {results[name + '_java'].get('size')} vs lua "
              f"{results[name + '_lua'].get('size')}, differing px = {px}")

    # behaviour: the lua window must complete the mastery on button press
    before = sub_class()
    api("/debug/open_window?wnd=chooseway_lua")
    time.sleep(1.0)
    click1 = api("/debug/window_click?index=1")
    after = sub_class()
    print("subclass before/after click:", before, "->", after, click1)

    print("collect tome:", lua('local RPD = require "scripts/lib/commonClasses" return tostring(RPD.item("BlackSkullOfMastery"):collect(RPD.Dungeon.hero:getBelongings().backpack))'))
    api("/debug/open_window?wnd=chooseway_lua_lich")
    time.sleep(1.0)
    tome_before = lua('local RPD = require "scripts/lib/commonClasses" return tostring(RPD.Dungeon.hero:getBelongings():getItem("BlackSkullOfMastery") ~= nil)')
    click2 = api("/debug/window_click?index=2")
    time.sleep(0.3)
    tome_after = lua('local RPD = require "scripts/lib/commonClasses" return tostring(RPD.Dungeon.hero:getBelongings():getItem("BlackSkullOfMastery") ~= nil)')
    # doDrop puts the skull on the floor at the hero's cell (same as the java original)
    floor = lua(HEAP_KINDS)
    print("remain-necromancer: tome held", tome_before, "->", tome_after, "| floor heap", floor, click2)

    # cancel button hides without choosing
    api("/debug/open_window?wnd=chooseway_lua")
    time.sleep(1.0)
    click3 = api("/debug/window_click?index=3")
    print("cancel:", click3, "subclass still", sub_class())
    print("click with no window:", get("/debug/window_click?index=1").decode())

    LUA = 'local RPD = require "scripts/lib/commonClasses" %s'

    # weightstone balance on the hero's own items: applies speed, consumes the stone
    print(lua(LUA % 'local b = RPD.Dungeon.hero:getBelongings() '
                    'local w = RPD.item("Sword") w:collect(b.backpack) local st = RPD.item("Weightstone") st:collect(b.backpack) '
                    'require "scripts/windows/weightBalance".show(w, st) return "shown"'))
    time.sleep(1.0)
    print("balance buttons:", get("/debug/window_click?index=1").decode())
    print(lua(LUA % 'local b = RPD.Dungeon.hero:getBelongings() '
                    'return "imbue=" .. tostring(b:getItem("Sword").imbue:name()) .. " stones left=" .. tostring(b:getItem("Weightstone"))'))

    # tiles-kind: new look written, question marked as asked
    print("tiles asked before:", lua(LUA % 'return tostring(RPD.Dungeon:tilesQuestionAsked())'))
    api("/debug/open_window?wnd=tileskind_lua")
    time.sleep(1.0)
    print("tiles click:", get("/debug/window_click?index=2").decode())
    print("tiles asked after:", lua(LUA % 'return tostring(RPD.Dungeon:tilesQuestionAsked())'))

    # step-on-trap: the real java trigger -> lua dialog; Yes confirms the step,
    # No leaves the flag down (the hero stays interrupted, like the java original)
    # the confirm answer is per-hero game state now (bd w78k), not a java static
    print("trap Yes:", lua(LUA % 'RPD.TrapHelper:heroTriggerTrap(RPD.Dungeon.hero) return "triggered"'))
    time.sleep(1.0)
    print("  click:", get("/debug/window_click?index=1").decode(),
          "flag:", lua(LUA % 'return tostring(RPD.Dungeon.hero:isStepConfirmed())'))
    print("  reset:", lua(LUA % 'RPD.TrapHelper:heroPressed(RPD.Dungeon.hero) return tostring(RPD.Dungeon.hero:isStepConfirmed())'))
    print("trap No:", lua(LUA % 'RPD.TrapHelper:heroTriggerTrap(RPD.Dungeon.hero) return "triggered"'))
    time.sleep(1.0)
    print("  click:", get("/debug/window_click?index=2").decode(),
          "flag:", lua(LUA % 'return tostring(RPD.Dungeon.hero:isStepConfirmed())'))

    # chasm jump: same shape on the hero's jumpConfirmed
    print("chasm Yes:", lua(LUA % 'RPD.Chasm:heroJump(RPD.Dungeon.hero) return "triggered"'))
    time.sleep(1.0)
    print("  click:", get("/debug/window_click?index=1").decode(),
          "flag:", lua(LUA % 'return tostring(RPD.Dungeon.hero:isJumpConfirmed())'))
    print("  reset:", lua(LUA % 'RPD.Dungeon.hero:setJumpConfirmed(false) return "reset"'))
    print("chasm No:", lua(LUA % 'RPD.Chasm:heroJump(RPD.Dungeon.hero) return "triggered"'))
    time.sleep(1.0)
    print("  click:", get("/debug/window_click?index=2").decode(),
          "flag:", lua(LUA % 'return tostring(RPD.Dungeon.hero:isJumpConfirmed())'))

    # ---- r4: trade (scripts/windows/tradeItem.lua + TradeHelper) ----
    # shown-window probe: ScriptedWindow.lastShown() - none once closed
    shown = lambda: lua('local SW = luajava.bindClass("com.nyrds.pixeldungeon.windows.ScriptedWindow") '
                        'local w = SW:lastShown() if w == nil then return "none" end '
                        'return w:debugLabels()')

    print(lua(LUA % 'local g = luajava.newInstance("com.watabou.pixeldungeon.items.Gold", 5000) '
                    'g:collect(RPD.Dungeon.hero:getBelongings().backpack) return "funded " .. tostring(RPD.Dungeon.hero:gold())'))
    print("trade setup:", lua(LUA % '_G.rat = RPD.MobFactory:mobByName("Rat") '
                                    '_G.stock = RPD.ItemFactory:itemByName("Torch") _G.stock:quantity(5) '
                                    '_G.rat:collect(_G.stock) return "ok"'))
    print("buy show:", lua(LUA % '_G.lastWnd = require "scripts/windows/tradeItem".show(_G.stock, _G.rat, true) return "ok"'))
    print("  size (width must be 120):", shown())
    print("  labels:", shown())
    gold_before = lua(LUA % 'return tostring(RPD.Dungeon.hero:gold())')
    print("  click Buy1:", get("/debug/window_click?index=1").decode())
    gold_after = lua(LUA % 'return tostring(RPD.Dungeon.hero:gold())')
    bag = lua(LUA % 'local t = RPD.Dungeon.hero:getBelongings():getItem("Torch") return "torch=" .. tostring(t and t:quantity() or 0)')
    stock = lua(LUA % 'local t = _G.rat:getBelongings():getItem("Torch") return "stock=" .. tostring(t and t:quantity() or 0)')
    print(f"  gold {gold_before} -> {gold_after}, {bag}, {stock}, re-shown:", shown())
    print("  click Cancel:", get("/debug/window_click?index=3").decode())
    print("  after cancel:", shown())

    print("sell setup:", lua(LUA % '_G.goods = RPD.ItemFactory:itemByName("Sword") '
                                   'RPD.Dungeon.hero:collect(_G.goods) return "ok"'))
    print("sell show:", lua(LUA % '_G.lastWnd = require "scripts/windows/tradeItem".show(_G.goods, _G.rat, false) return "ok"'))
    print("  labels:", shown())
    gold_before = lua(LUA % 'return tostring(RPD.Dungeon.hero:gold())')
    print("  click Sell1:", get("/debug/window_click?index=1").decode())
    gold_after = lua(LUA % 'return tostring(RPD.Dungeon.hero:gold())')
    bag = lua(LUA % 'local s = RPD.Dungeon.hero:getBelongings():getItem("Sword") return "sword=" .. tostring(s and s:quantity() or 0)')
    print(f"  gold {gold_before} -> {gold_after}, {bag}, window after whole-stack sell:", shown())

    # ---- r4: resurrect (scripts/windows/resurrect.lua + ResurrectHelper) ----
    # real java trigger via the endpoint; Yes counts the ankh and resurrects
    print("resurrect endpoint:", get("/debug/open_window?wnd=resurrect_lua").decode())
    ankhs = lua(LUA % 'local S = luajava.bindClass("com.watabou.pixeldungeon.Statistics") return tostring(S.ankhsUsed)')
    print("  click Yes:", get("/debug/window_click?index=1").decode())
    time.sleep(4)  # InterlevelScene RESURRECT transition
    ankhs2 = lua(LUA % 'local S = luajava.bindClass("com.watabou.pixeldungeon.Statistics") return tostring(S.ankhsUsed)')
    print(f"  ankhsUsed {ankhs} -> {ankhs2}, state:", get("/debug/get_game_state").decode()[:80])

    # No at difficulty 0 = deleteGame + reallyDie -> the java Another-Try dialog
    print("resurrect No:", get("/debug/open_window?wnd=resurrect_lua").decode())
    print("  click No:", get("/debug/window_click?index=2").decode())
    time.sleep(2)
    print("  alive (d0 reallyDie = another-try dialog):",
          lua(LUA % 'return tostring(RPD.Dungeon.hero ~= nil and RPD.Dungeon.hero:isAlive())'))


    # ---- r2 s1: alchemy cluster (scripts/windows/{wndItemAlchemy,wndAlchemy,
    # wndRecipeChecker}.lua + scripts/lib/alchemy.lua) - the java windows and
    # the AlchemyRecipes model are gone; /debug/alchemy probes route through
    # lua, the /debug/open_window cases give sample ingredients first
    print("wndItemAlchemy:", get("/debug/open_window?wnd=wnditemalchemy_lua").decode()[:90])
    print("  labels:", shown())
    print("  click Transmute (selected RatArmor):", get("/debug/window_click?index=1").decode())
    time.sleep(1)
    print("  heap at hero:", lua(LUA % 'local h = RPD.Dungeon.level:getHeap(RPD.Dungeon.hero:getPos()) '
                                      'return h and "size=" .. h:size() .. " top=" .. h:peek():getEntityKind() or "none"'))
    print("  carcass/essence left:", lua(LUA % 'local b = RPD.Dungeon.hero:getBelongings() '
                                         'return "C=" .. tostring(b:getItem("Carcass of Rat"):quantity()) '
                                         '.. " V=" .. tostring(b:getItem("VileEssence"):quantity())'))
    print("  still open (brewable left):", shown())

    print("wndAlchemy:", get("/debug/open_window?wnd=wndalchemy_lua").decode()[:90])
    print("  labels:", shown())
    print("  close:", get("/debug/window_click?index=3").decode())

    print("wndRecipeChecker:", get("/debug/open_window?wnd=wndrecipechecker_lua").decode()[:90])
    print("  close:", get("/debug/window_click?index=1").decode())
    print("  after:", shown())

    # ---- r4: portal (scripts/objects/portal_gate.lua + PortalHelper) ----
    # layout + close only: Yes would run the real RETURN travel
    for case in ("portal_lua", "portal_lua_return"):
        print(case, ":", get(f"/debug/open_window?wnd={case}").decode()[:80])
        print("  shown:", shown())
        print("  click No:", get("/debug/window_click?index=2").decode())
        print("  after:", shown())


if __name__ == "__main__":
    main()
