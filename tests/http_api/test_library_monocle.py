#!/usr/bin/env python3
"""
Test the monocle bookshelf reveal (bd xwej, Library questline r2).

scripts/lib/bookshelf.lua: examining a Terrain.BOOKSHELF cell with a monocle
worn may find an item:
    - plain Monocle: 25% codex per examine, one find per shelf
    - Polished Monocle: codex / blank scroll / random scroll (no SoU) on the
      first look at each shelf, then the plain rule on other shelves
The find lands in the backpack and is identified in the knowledge catalogue
(Library.identify). The infoCell window script is the hook.

Usage:
    python3 test_library_monocle.py [--port PORT] [--host HOST] [--no-server]

WebServer Endpoints used:
    - /debug/start_game, /debug/go_to_level - drive a real game
    - /debug/run_lua - terrain conversion, equip, bookshelf.examine calls
"""

import os
import sys
import time
import argparse
from typing import Dict, Any, List

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from game_client import GameClient
from test_server import ServerManager

LUA_PREAMBLE = 'local RPD = require "scripts/lib/commonClasses" '
BOOKSHELF = "RPD.Terrain.BOOKSHELF"


class MonocleTester:
    def __init__(self, host: str = "localhost", port: int = 8080):
        self.client = GameClient(host, port)

    def run_lua(self, code: str) -> str:
        result = self.client.run_lua(code)
        if "error" in result:
            raise RuntimeError(f"run_lua failed: {result['error']}")
        return result.get("result", "")

    def make_shelves(self, count: int) -> List[int]:
        """Convert `count` cells around the hero into bookshelves (fresh
        shelves: per-shelf state cleared) and return their cell ids."""
        cells = self.run_lua(
            LUA_PREAMBLE
            + "local lvl = RPD.Dungeon.level "
            + "local hero = RPD.Dungeon.hero "
            + "local w = lvl:getWidth() "
            + "local out = {} "
            + "local px, py = hero:getPos() % w, math.floor(hero:getPos() / w) "
            + "local n = 0 "
            + "for dy = -2, 2 do for dx = -3, 3 do "
            + "  local x, y = px + dx, py + dy "
            + "  if x >= 0 and y >= 0 and x < w and y < lvl:getHeight() then "
            + "    local c = x + y * w "
            + "    local passable = lvl.passable[c + 1] "  # luajava arrays are 1-based
            + "    local shelf = lvl:getTileType(c) == " + BOOKSHELF + " "
            + "    if c ~= hero:getPos() and (passable or shelf) then "
            + "      n = n + 1 "
            + "      if n <= " + str(count) + " then "
            + f"        lvl:set(c, {BOOKSHELF}) "
            + '        local storage = require "scripts/lib/storage" '
            + '        storage.put("bookshelf_" .. c, nil) '
            + '        storage.put("looked_bookshelf_" .. c, nil) '
            + "        out[#out+1] = c "
            + "      end "
            + "    end "
            + "  end "
            + "end end "
            + "return table.concat(out, ',')"
        )
        return [int(c) for c in cells.split(",") if c]

    def give(self, kind: str):
        """Synchronous collect (collectAnimated defers past the call).
        checkItem answers DUMMY for a missing kind, never nil - so collect
        only when the quantity is 0."""
        self.run_lua(
            LUA_PREAMBLE
            + 'local it = RPD.Dungeon.hero:checkItem("' + kind + '") '
            + 'if it == nil or it:quantity() == 0 then '
            + 'RPD.Dungeon.hero:getBelongings():collect(RPD.item("' + kind + '", 1)) end '
            + 'it = RPD.Dungeon.hero:checkItem("' + kind + '") '
            + 'return tostring(it ~= nil and it:quantity() or "none")'
        )

    def equip(self, kind: str) -> bool:
        self.give(kind)
        got = self.run_lua(
            LUA_PREAMBLE
            + f'local it = RPD.Dungeon.hero:checkItem("{kind}") '
            + "it:execute(RPD.Dungeon.hero, \"EquipableItem_ACEquip\") "
            + "return RPD.Dungeon.hero:getItemFromSlot(\"ARTIFACT\"):getEntityKind()"
        )
        return got == kind

    def unequip_slot(self):
        self.run_lua(
            LUA_PREAMBLE
            + "local worn = RPD.Dungeon.hero:getItemFromSlot(\"ARTIFACT\") "
            + "if worn ~= nil and worn:valid() then "
            + "worn:execute(RPD.Dungeon.hero, \"EquipableItem_ACUnequip\") end"
        )

    def backpack_kinds(self) -> Dict[str, int]:
        raw = self.run_lua(
            LUA_PREAMBLE
            + "local bp = RPD.Dungeon.hero:getBelongings().backpack "
            + "local counts = {} "
            + "local it = bp:iterator() "
            + "while it:hasNext() do "
            + "  local i = it:next() "
            + "  local k = i:getEntityKind() "
            + "  counts[k] = (counts[k] or 0) + i:quantity() "  # stackables merge
            + "end "
            + "local out = {} "
            + "for k, v in pairs(counts) do out[#out+1] = k .. '=' .. v end "
            + "return table.concat(out, ',')"
        )
        counts = {}
        for part in raw.split(","):
            if "=" in part:
                k, v = part.rsplit("=", 1)
                counts[k] = int(v)
        return counts

    def examine(self, cell: int) -> bool:
        """Drive the real infoCell window (the wiring under test); returns
        whether THIS examine found something (per-shelf flag flipped)."""
        was_used = self.run_lua(
            'local storage = require "scripts/lib/storage" '
            f'return tostring(storage.get("bookshelf_{cell}") == true)'
        ) == "true"
        self.run_lua(
            LUA_PREAMBLE
            + "local ScriptedWindow = luajava.bindClass(\"com.nyrds.pixeldungeon.windows.ScriptedWindow\") "
            + f"RPD.GameScene:show(ScriptedWindow:show(\"infoCell\", {cell}))"
        )
        time.sleep(0.6)  # collectAnimated lands the find a few frames later
        now_used = self.run_lua(
            'local storage = require "scripts/lib/storage" '
            f'return tostring(storage.get("bookshelf_{cell}") == true)'
        ) == "true"
        return now_used and not was_used


# -- tests ---------------------------------------------------------------


def test_no_monocle_no_find(t: MonocleTester) -> bool:
    """Without a monocle worn, examining a bookshelf never finds anything."""
    cells = t.make_shelves(5)
    if not cells:
        print("✗ no convertible cells next to hero")
        return False
    t.unequip_slot()
    for cell in cells:
        if t.examine(cell):
            print(f"✗ shelf {cell} yielded without a monocle")
            return False
    print(f"✓ {len(cells)} shelves silent without a monocle")
    return True


def test_monocle_codex(t: MonocleTester) -> bool:
    """Plain Monocle: fresh shelves yield a codex within 40 tries (25%),
    the yielding shelf is then exhausted."""
    if not t.equip("Monocle"):
        print("✗ Monocle did not land in the ARTIFACT slot")
        return False
    print("✓ Monocle equipped (artifact slot)")

    # the library offers only a handful of cells, and one pass over them
    # misses with p~0.1 (25% per examine): re-make the shelves (fresh state)
    # and go again - four rounds miss with p~1e-4
    found_on = None
    tries = 0
    for _ in range(4):
        cells = t.make_shelves(40)
        for cell in cells:
            tries += 1
            if t.examine(cell):
                found_on = cell
                break
        if found_on is not None:
            break
    if found_on is None:
        print(f"✗ no codex in {tries} shelf examines (p~{0.75 ** tries:.4f})")
        return False
    print(f"✓ codex found on shelf {found_on}")

    counts = t.backpack_kinds()
    if counts.get("Codex", 0) < 1:
        print(f"✗ no Codex in backpack: {counts}")
        return False

    after = t.backpack_kinds()
    if t.examine(found_on) or t.backpack_kinds() != after:
        print(f"✗ exhausted shelf {found_on} yielded again ({after} -> {t.backpack_kinds()})")
        return False
    print("✓ yielding shelf is exhausted (no second find)")
    return True


def test_polished_first_look(t: MonocleTester) -> bool:
    """Polished Monocle: first look at a fresh shelf always yields one of
    codex / BlankScroll / a no-SoU scroll."""
    t.unequip_slot()
    if not t.equip("PolishedMonocle"):
        print("✗ PolishedMonocle did not land in the ARTIFACT slot")
        return False
    print("✓ PolishedMonocle equipped (replaces the plain one)")

    cells = t.make_shelves(3)
    kinds = []
    for cell in cells:
        before = t.backpack_kinds()
        if not t.examine(cell):
            print(f"✗ fresh shelf {cell} yielded nothing on the Polished first look")
            return False
        after = t.backpack_kinds()
        delta = {k: after.get(k, 0) - before.get(k, 0) for k in after}
        delta = {k: v for k, v in delta.items() if v > 0}
        if len(delta) != 1:
            print(f"✗ shelf {cell}: expected exactly one new kind, got {delta}; "
                  f"before={before} after={after}")
            return False
        kind = next(iter(delta))
        if kind.startswith("ScrollOf") and kind == "ScrollOfUpgrade":
            print(f"✗ shelf {cell}: ScrollOfUpgrade must not drop (no-SoU rule)")
            return False
        kinds.append(kind)
    print(f"✓ polished first looks: {kinds}")
    return True


def test_knowledge_identified(t: MonocleTester) -> bool:
    """A codex find identifies the kind in the knowledge catalogue."""
    known = t.run_lua(
        LUA_PREAMBLE
        + "local map = RPD.Library:getKnowledgeMap(\"item\") "
        + "return tostring(map:get(\"Codex\") ~= nil)"
    )
    if known != "true":
        print("✗ Codex not identified in the catalogue after the find")
        return False
    print("✓ Codex identified in the knowledge catalogue")
    return True


def test_catalogue_window_still_works(t: MonocleTester) -> bool:
    """The infoCell window renders for the bookshelf tile (desc path)."""
    cells = t.make_shelves(1)
    if not cells:
        print("✗ no shelf cell available")
        return False
    r = t.run_lua(
        LUA_PREAMBLE
        + "local ScriptedWindow = luajava.bindClass(\"com.nyrds.pixeldungeon.windows.ScriptedWindow\") "
        + "local wnd = ScriptedWindow:show(\"infoCell\", " + str(cells[0]) + ") "
        + "return tostring(wnd ~= nil)"
    )
    if r != "true":
        print(f"✗ infoCell window failed: {r}")
        return False
    print("✓ infoCell window builds for a bookshelf cell")
    return True


def run_all_tests(t: MonocleTester) -> Dict[str, bool]:
    results = {}

    if not t.client.check_server():
        print("✗ Webserver is not accessible")
        return {"server_connection": False}

    print("✓ Webserver is running")
    results["server_connection"] = True

    r = t.client.start_game("WARRIOR")
    if not r.get("success"):
        print(f"✗ failed to start game: {r}")
        return results
    time.sleep(4)

    results["no_monocle_no_find"] = test_no_monocle_no_find(t)
    results["monocle_codex"] = test_monocle_codex(t)
    results["polished_first_look"] = test_polished_first_look(t)

    if results.get("monocle_codex"):
        results["knowledge_identified"] = test_knowledge_identified(t)
    results["info_cell_window"] = test_catalogue_window_still_works(t)

    return results


def main():
    parser = argparse.ArgumentParser(
        description="Test the monocle bookshelf reveal (Library questline r2)"
    )
    parser.add_argument("--host", default="localhost")
    parser.add_argument("--port", type=int, default=8080)
    parser.add_argument("--no-server", action="store_true")
    args = parser.parse_args()

    print("=" * 60)
    print("MONOCLE BOOKSHELF TEST SUITE (Library questline r2)")
    print(f"Target: http://{args.host}:{args.port}")
    print("=" * 60)

    tester = MonocleTester(args.host, args.port)
    server = None

    if not args.no_server:
        server = ServerManager(args.host, args.port, "library_monocle")
        try:
            if not server.start():
                return 1
            results = run_all_tests(tester)
        finally:
            server.stop()
    else:
        results = run_all_tests(tester)

    print("\n" + "=" * 60)
    print("TEST SUMMARY")
    print("=" * 60)

    passed = sum(1 for v in results.values() if v)
    total = len(results)
    for name, ok in results.items():
        print(f"  {name}: {'✓ PASS' if ok else '✗ FAIL'}")

    if server:
        server.print_log_summary()

    print(f"\nTotal: {passed}/{total} tests passed")
    return 0 if passed == total else 1


if __name__ == "__main__":
    sys.exit(main())
