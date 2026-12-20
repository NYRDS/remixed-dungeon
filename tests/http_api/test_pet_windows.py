#!/usr/bin/env python3
"""Live E2E for the lua pet windows (windows r2 s2, was the java WndPet* family).

Drives the running desktop game over /debug: spawns a humanoid pet, opens
every pet window (overflow/fits/labels), then walks the real flows -
give (quantity picker), equip/unequip (item popup), take - asserting game
state after each. Screenshots land in OUT for eyeballing.

Run: python3 tests/http_api/test_pet_windows.py [--port 8080] [OUT]
(desktop, a started game that owns a humanoid pet)
"""
import argparse
import json
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

_args = argparse.ArgumentParser(description="Pet windows E2E")
_args.add_argument("--host", default="127.0.0.1")
_args.add_argument("--port", type=int, default=8080)
_args.add_argument("out", nargs="?", default="/tmp/pet_wnd")
_args = _args.parse_args()
BASE = f"http://{_args.host}:{_args.port}"
OPENER = urllib.request.build_opener(urllib.request.ProxyHandler({}))
OUT = _args.out
PET_KIND = "Zombie"  # humanoid: has equipment slots, unlike the rat

FAILURES = []


def check(name, cond, detail=""):
    status = "PASS" if cond else "FAIL"
    print(f"[{status}] {name}" + (f" - {detail}" if detail and not cond else ""))
    if not cond:
        FAILURES.append(f"{name}: {detail}")


def get(path, timeout=30):
    try:
        with OPENER.open(BASE + path, timeout=timeout) as r:
            return r.read()
    except urllib.error.HTTPError as e:
        return e.read()


def api(path):
    return json.loads(get(path).decode())


def lua(code):
    body = get("/debug/lua_eval?code=" + urllib.parse.quote(code), timeout=60).decode()
    try:
        d = json.loads(body)
    except json.JSONDecodeError:
        return body[:300]
    return d.get("result", d.get("error", body[:100]))


def settle():
    time.sleep(1.3)  # scripted windows land via a queued ui task


def shot(name):
    data = get("/debug/screenshot_window?pad=3")
    with open(f"{OUT}/{name}.png", "wb") as f:
        f.write(data)
    return len(data)


def pet():
    return lua(f'''local RPD = require "scripts/lib/commonClasses"
local hero = RPD.Dungeon.hero
local pets = RPD.PetInventoryManager:getHeroPets(hero)
for i = 0, pets:size() - 1 do
  local p = pets:get(i)
  if p:getEntityKind() == "{PET_KIND}" then return "pet" end
end
return "none"''')


def stack_ids():
    return lua('''local RPD = require "scripts/lib/commonClasses"
local scene = RPD.RemixedDungeon:scene()
scene:enumerateWindows()
local out = {}
for i = 0, 7 do
  local w = scene:getWindow(i)
  if w ~= nil then
    local id = "-"
    pcall(function() id = w:getScriptedId() end)
    out[#out+1] = tostring(id)
  end
end
return table.concat(out, ",")''')


def close_all():
    lua('''local RPD = require "scripts/lib/commonClasses"
local scene = RPD.RemixedDungeon:scene()
scene:enumerateWindows()
for i = 0, 7 do
  local w = scene:getWindow(i)
  if w ~= nil then
    local id = "-"
    pcall(function() id = w:getScriptedId() end)
    if id == "wndPetBag" or id == "wndPetItem" or id == "wndPetQuantity" or id == "wndPetInventoryOptions" then
      pcall(function() w:hide() end)
    end
  end
end
return "closed"''')


def back_count(kind):
    return int(lua(f'''local RPD = require "scripts/lib/commonClasses"
local hero = RPD.Dungeon.hero
local pets = RPD.PetInventoryManager:getHeroPets(hero)
for i = 0, pets:size() - 1 do
  local p = pets:get(i)
  if p:getEntityKind() == "{PET_KIND}" then
    local items = p:getBelongings().backpack.items
    for j = 0, items:size() - 1 do
      if items:get(j):getEntityKind() == "{kind}" then return items:get(j):quantity() end
    end
    return "0"
  end
end
return "-1"'''))


def hero_count(kind):
    return int(lua(f'''local RPD = require "scripts/lib/commonClasses"
local hero = RPD.Dungeon.hero
local items = hero:getBelongings().backpack.items
for i = 0, items:size() - 1 do
  if items:get(i):getEntityKind() == "{kind}" then return items:get(i):quantity() end
end
return "0"'''))


def weapon():
    return lua(f'''local RPD = require "scripts/lib/commonClasses"
local hero = RPD.Dungeon.hero
local pets = RPD.PetInventoryManager:getHeroPets(hero)
for i = 0, pets:size() - 1 do
  local p = pets:get(i)
  if p:getEntityKind() == "{PET_KIND}" then return p:getBelongings().weapon:getEntityKind() end
end
return "nopet"''')


def window_probe(name, wnd, expect_id):
    r = api("/debug/open_window?wnd=" + wnd)
    settle()
    check(f"{name}: opens", r.get("success") is True, str(r)[:200])
    scripted = r.get("scriptedId", "")
    check(f"{name}: scripted id", scripted == expect_id, f"got {scripted!r}")
    check(f"{name}: overflow empty", r.get("overflow") == "", repr(r.get("overflow")))
    check(f"{name}: fits screen", r.get("fits") is True, str(r.get("fits")))
    return r


def click_button(button_index):
    return lua('''local RPD = require "scripts/lib/commonClasses"
local scene = RPD.RemixedDungeon:scene()
scene:enumerateWindows()
for i = 0, 7 do
  local w = scene:getWindow(i)
  if w ~= nil then
    local id = "-"
    pcall(function() id = w:getScriptedId() end)
    if id == "wndPetItem" or id == "wndPetQuantity" or id == "wndPetInventoryOptions" then
      w:debugClick(%d)
      return "clicked " .. id
    end
  end
end
return "no popup"''' % button_index)


def main():
    import os
    os.makedirs(OUT, exist_ok=True)

    api("/debug/set_lang?lang=en")
    settle()

    # -- fixture: humanoid pet + hero items (fresh sword, 10 torches)
    check("pet present", pet() == "pet", pet())
    lua('''local RPD = require "scripts/lib/commonClasses"
local hero = RPD.Dungeon.hero
local sword = RPD.ItemFactory:itemByName("Sword")
sword:collect(hero:getBelongings().backpack)
local torches = RPD.ItemFactory:itemByName("Torch")
torches:quantity(10)
torches:collect(hero:getBelongings().backpack)
return "fixture"''')
    close_all()

    # -- static probes
    r = window_probe("petbag", "petbag", "wndPetBag")
    check("petbag: 24 grid cells", lua('local RPD = require "scripts/lib/commonClasses" return _G.ScriptedWindows.wndPetBag:debugCellCount()') == "24")
    shot("petbag")
    close_all()

    window_probe("petoptions", "petoptions", "wndPetInventoryOptions")
    shot("petoptions")
    labels = lua('''local RPD = require "scripts/lib/commonClasses"
local scene = RPD.RemixedDungeon:scene()
scene:enumerateWindows()
for i = 0, 7 do
  local w = scene:getWindow(i)
  if w ~= nil then
    local id = "-"
    pcall(function() id = w:getScriptedId() end)
    if id == "wndPetInventoryOptions" then return w:debugLabels() end
  end
end
return "?"''')
    check("petoptions: menu buttons", "Give to Pet" in labels and "Take from Pet" in labels and "Manage" in labels, labels)
    close_all()

    window_probe("petselect", "petselect", "wndPetSelect")
    shot("petselect")
    close_all()

    # -- give flow: quantity picker, Give 5 torches
    torch = lua('''local RPD = require "scripts/lib/commonClasses"
local hero = RPD.Dungeon.hero
local pets = RPD.PetInventoryManager:getHeroPets(hero)
local target
for i = 0, pets:size() - 1 do
  local p = pets:get(i)
  if p:getEntityKind() == "ZOMBIE_KIND" then target = p end
end
if target == nil then return "no target" end
local items = hero:getBelongings().backpack.items
for i = 0, items:size() - 1 do
  if items:get(i):getEntityKind() == "Torch" then
    require "scripts.windows.wndPetQuantity".show(items:get(i), hero, target)
    return "shown"
  end
end
return "no torch"'''.replace("ZOMBIE_KIND", PET_KIND))
    settle()
    check("quantity: opens", torch == "shown", torch)
    labels = lua('''local RPD = require "scripts/lib/commonClasses"
local scene = RPD.RemixedDungeon:scene()
scene:enumerateWindows()
for i = 0, 7 do
  local w = scene:getWindow(i)
  if w ~= nil then
    local id = "-"
    pcall(function() id = w:getScriptedId() end)
    if id == "wndPetQuantity" then return w:debugLabels() end
  end
end
return "?"''')
    check("quantity: give labels", "Give 1" in labels and "Give 5" in labels and "Give all" in labels and "Never mind" in labels, labels)
    before_hero, before_pet = hero_count("Torch"), back_count("Torch")
    click_button(2)  # Give 5
    settle()
    check("give 5: hero torch -5", hero_count("Torch") == before_hero - 5, f"{before_hero}->{hero_count('Torch')}")
    check("give 5: pet torch +5", back_count("Torch") == before_pet + 5, f"{before_pet}->{back_count('Torch')}")
    check("give 5: stack clean, bag re-shown", "wndPetBag" in stack_ids() and "wndPetQuantity" not in stack_ids(), stack_ids())

    # -- give the sword (non-stackable, direct manager path)
    given = lua('''local RPD = require "scripts/lib/commonClasses"
local hero = RPD.Dungeon.hero
local pets = RPD.PetInventoryManager:getHeroPets(hero)
local target
for i = 0, pets:size() - 1 do
  local p = pets:get(i)
  if p:getEntityKind() == "ZOMBIE_KIND" then target = p end
end
if target == nil then return "no target" end
local items = hero:getBelongings().backpack.items
local sword
for i = 0, items:size() - 1 do
  if items:get(i):getEntityKind() == "Sword" then sword = items:get(i) end
end
if sword == nil then return "no sword on hero" end
return tostring(RPD.PetInventoryManager:giveItemToPet(hero, target, sword))'''.replace("ZOMBIE_KIND", PET_KIND))
    check("give sword: transfer ok", given == "true", given)

    # -- equip flow: sword -> item popup -> EQUIP
    sword = lua('''local RPD = require "scripts/lib/commonClasses"
local hero = RPD.Dungeon.hero
local pets = RPD.PetInventoryManager:getHeroPets(hero)
local target
for i = 0, pets:size() - 1 do
  local p = pets:get(i)
  if p:getEntityKind() == "ZOMBIE_KIND" then target = p end
end
if target == nil then return "no target" end
local sword
local items = target:getBelongings().backpack.items
for j = 0, items:size() - 1 do
  if items:get(j):getEntityKind() == "Sword" then sword = items:get(j) end
end
if sword == nil then return "no sword on pet" end
require "scripts.windows.wndPetItem".show(hero, target, sword)
return "shown"'''.replace("ZOMBIE_KIND", PET_KIND))
    settle()
    labels = lua('''local RPD = require "scripts/lib/commonClasses"
local scene = RPD.RemixedDungeon:scene()
scene:enumerateWindows()
for i = 0, 7 do
  local w = scene:getWindow(i)
  if w ~= nil then
    local id = "-"
    pcall(function() id = w:getScriptedId() end)
    if id == "wndPetItem" then return w:debugLabels() end
  end
end
return "?"''')
    check("item popup: equip offered", "EQUIP" in labels, labels)
    click_button(2)  # EQUIP (TAKE=1, EQUIP=2)
    settle()
    check("equip: weapon kind", weapon() == "Sword", weapon())
    shot("petbag_equipped")

    # -- unequip via the equipped-slot popup
    lua('''local RPD = require "scripts/lib/commonClasses"
local bag = _G.ScriptedWindows.wndPetBag
if bag == nil then return "no bag" end
bag:debugClickCell(1)
return "tapped"''')
    settle()
    labels = lua('''local RPD = require "scripts/lib/commonClasses"
local scene = RPD.RemixedDungeon:scene()
scene:enumerateWindows()
for i = 0, 7 do
  local w = scene:getWindow(i)
  if w ~= nil then
    local id = "-"
    pcall(function() id = w:getScriptedId() end)
    if id == "wndPetItem" then return w:debugLabels() end
  end
end
return "?"''')
    check("equipped popup: unequip only", labels == "UNEQUIP", labels)
    click_button(1)
    settle()
    check("unequip: weapon back to dummy", weapon() == "DummyItem", weapon())

    # -- take flow: take the torches back (Take 5)
    lua('''local RPD = require "scripts/lib/commonClasses"
local bag = _G.ScriptedWindows.wndPetBag
if bag == nil then return "no bag" end
bag:debugClickCell(7)
return "tapped"''')
    settle()
    labels = lua('''local RPD = require "scripts/lib/commonClasses"
local scene = RPD.RemixedDungeon:scene()
scene:enumerateWindows()
for i = 0, 7 do
  local w = scene:getWindow(i)
  if w ~= nil then
    local id = "-"
    pcall(function() id = w:getScriptedId() end)
    if id == "wndPetQuantity" then return w:debugLabels() end
  end
end
return "?"''')
    check("take picker: take labels", "Take 1" in labels and "Take 5" in labels and "Take all" in labels, labels)
    before_hero, before_pet = hero_count("Torch"), back_count("Torch")
    click_button(2)  # Take 5
    settle()
    check("take 5: hero torch +5", hero_count("Torch") == before_hero + 5, f"{before_hero}->{hero_count('Torch')}")
    check("take 5: pet torch -5", back_count("Torch") == before_pet - 5, f"{before_pet}->{back_count('Torch')}")

    close_all()
    stack = stack_ids()
    check("stack clean at end", "wndPetBag" not in stack and "wndPetItem" not in stack and "wndPetQuantity" not in stack, stack)

    print()
    if FAILURES:
        print(f"FAILED ({len(FAILURES)}):")
        for f in FAILURES:
            print("  -", f)
        sys.exit(1)
    print("ALL PET WINDOW CHECKS PASSED")


if __name__ == "__main__":
    main()
