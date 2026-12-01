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
    # sizes of the java originals, recorded before they were removed
    expected = {"chooseway_lua": "160x109", "chooseway_lua_lich": "160x139",
                "tileskind_lua": "100x138", "balance_lua": "120x96",
                "stepontrap_lua": "160x58", "chasmjump_lua": "160x58"}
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
    print("trap Yes:", lua(LUA % 'RPD.TrapHelper:heroTriggerTrap(RPD.Dungeon.hero) return "triggered"'))
    time.sleep(1.0)
    print("  click:", get("/debug/window_click?index=1").decode(),
          "flag:", lua(LUA % 'return tostring(RPD.TrapHelper.stepConfirmed)'))
    print("  reset:", lua(LUA % 'RPD.TrapHelper:heroPressed() return tostring(RPD.TrapHelper.stepConfirmed)'))
    print("trap No:", lua(LUA % 'RPD.TrapHelper:heroTriggerTrap(RPD.Dungeon.hero) return "triggered"'))
    time.sleep(1.0)
    print("  click:", get("/debug/window_click?index=2").decode(),
          "flag:", lua(LUA % 'return tostring(RPD.TrapHelper.stepConfirmed)'))

    # chasm jump: same shape on Chasm.jumpConfirmed
    print("chasm Yes:", lua(LUA % 'RPD.Chasm:heroJump(RPD.Dungeon.hero) return "triggered"'))
    time.sleep(1.0)
    print("  click:", get("/debug/window_click?index=1").decode(),
          "flag:", lua(LUA % 'return tostring(RPD.Chasm.jumpConfirmed)'))
    print("  reset:", lua(LUA % 'RPD.Chasm.jumpConfirmed = false return "reset"'))
    print("chasm No:", lua(LUA % 'RPD.Chasm:heroJump(RPD.Dungeon.hero) return "triggered"'))
    time.sleep(1.0)
    print("  click:", get("/debug/window_click?index=2").decode(),
          "flag:", lua(LUA % 'return tostring(RPD.Chasm.jumpConfirmed)'))


if __name__ == "__main__":
    main()
