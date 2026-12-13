#!/usr/bin/env python3
"""
Test the Librarian quest line (Library questline bd ygnu..ltfr; the chain
is per-run state in lib/quest game storage, scripts/npc/Librarian.lua).

Round 1 (ygnu): quest 1 purification fetch - 3 x PotionOfPurity for
2 x BlankScroll + 1 x Stylus.

Usage:
    python3 test_librarian_quests.py [--port PORT] [--host HOST] [--no-server]

WebServer Endpoints used:
    - /debug/go_to_level?id=library - the Librarian lives in the library
    - /debug/interact?id=N - the real tap-a-mob Interact action
    - /debug/give_item?type=PotionOfPurity - the fetch stage
    - /debug/run_lua - quest-state and reward checks
"""

import os
import re
import sys
import time
import argparse
from typing import Dict, Any, Optional

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from game_client import GameClient
from test_server import ServerManager

QUEST_1 = "LibrarianQuest_1_Purification"


class LibrarianQuestTester:
    def __init__(self, host: str = "localhost", port: int = 8080):
        self.client = GameClient(host, port)

    def run_lua(self, code: str) -> str:
        result = self.client.run_lua(code)
        if "error" in result:
            raise RuntimeError(f"run_lua failed: {result['error']}")
        return result.get("result", "")

    def librarian(self) -> Dict[str, Any]:
        mobs = self.client.get_mobs().get("mobs", [])
        for m in mobs:
            if m.get("type") == "LibrarianNPC":
                return m
        raise RuntimeError("LibrarianNPC not found on current level")

    def interact_librarian(self) -> Dict[str, Any]:
        lib = self.librarian()
        return self.client._get(f"/debug/interact?id={lib['id']}")

    def place_hero_next_to_librarian(self):
        pos = self.librarian()["pos"]
        info = self.client.get_level_info()
        width = info.get("width", 32)
        for cell in (pos - 1, pos + 1, pos - width, pos + width):
            x, y = cell % width, cell // width
            cell_info = self.client._get(f"/debug/cell_info?x={x}&y={y}")
            if "error" in cell_info or cell_info.get("char") is not None:
                continue
            got = self.run_lua(
                'local RPD = require "scripts/lib/commonClasses" '
                f"RPD.Dungeon.hero:placeTo({cell}) return RPD.Dungeon.hero:getPos()"
            )
            if got == str(cell):
                return cell
        raise RuntimeError(f"no free cell next to the Librarian at {pos}")

    def go_to(self, level_id: str):
        r = self.client.go_to_level(level_id)
        if "error" in r:
            raise RuntimeError(f"go_to_level({level_id}) failed: {r['error']}")
        time.sleep(3)

    def quest_given(self) -> bool:
        return self.run_lua(
            'local quest = require "scripts/lib/quest" '
            f'return tostring(quest.state("{QUEST_1}") ~= nil)'
        ) == "true"

    def quest_completed(self) -> bool:
        return self.run_lua(
            'local quest = require "scripts/lib/quest" '
            f'return tostring(quest.isCompleted("{QUEST_1}"))'
        ) == "true"

    def hero_check_item(self, kind: str) -> str:
        raw = self.run_lua(
            'local RPD = require "scripts/lib/commonClasses" '
            f'local it = RPD.Dungeon.hero:checkItem("{kind}") '
            'return tostring(it ~= nil and it:quantity() or "none")'
        )
        # checkItem answers DUMMY (quantity 0) for a missing kind
        return "none" if raw in ("none", "0") else raw

    def journal_has(self) -> bool:
        raw = self.run_lua(
            'local RPD = require "scripts/lib/commonClasses" '
            "local out = {} "
            "local recs = RPD.Journal.records "
            "for i = 0, recs:size() - 1 do out[#out+1] = tostring(recs:get(i):getFeature()) end "
            "return table.concat(out, '|')"
        )
        # the record stores whatever the script passed - the raw id (strings
        # resolve lazily headless) or the resolved text
        return "Journal_Librarian" in raw or "Old codices" in raw


# -- tests ---------------------------------------------------------------


def test_prologue_gives_quest(t: LibrarianQuestTester) -> bool:
    """First talk: the prologue, the quest is given, the journal notes it."""
    if not t.client.check_server():
        print("✗ Webserver is not accessible")
        return False
    r = t.client.start_game("WARRIOR")
    if not r.get("success"):
        print(f"✗ failed to start game: {r}")
        return False
    time.sleep(4)
    t.go_to("library_2")
    t.place_hero_next_to_librarian()

    r = t.interact_librarian()
    if not r.get("success"):
        print(f"✗ interact failed: {r}")
        return False
    time.sleep(0.5)
    if not t.quest_given():
        print("✗ quest 1 not given after the prologue")
        return False
    if not t.journal_has():
        print("✗ journal entry missing after the prologue")
        return False
    print("✓ prologue shown, quest 1 given, journal noted")
    return True


def test_in_progress(t: LibrarianQuestTester) -> bool:
    """Talking without the potions: reminder, no rewards, no completion."""
    r = t.interact_librarian()
    if not r.get("success"):
        print(f"✗ interact failed: {r}")
        return False
    time.sleep(0.5)
    if t.quest_completed():
        print("✗ quest completed without the potions")
        return False
    if t.hero_check_item("BlankScroll") != "none" or t.hero_check_item("Stylus") != "none":
        print("✗ rewards granted without the offering")
        return False
    print("✓ in-progress reminder, nothing granted")
    return True


def test_partial_then_full_turn_in(t: LibrarianQuestTester) -> bool:
    """One potion is not enough; three complete the quest and pay the reward."""
    r = t.client.give_item("PotionOfPurity")
    if not r.get("success"):
        print(f"✗ give_item failed: {r}")
        return False
    t.interact_librarian()
    time.sleep(0.5)
    if t.quest_completed():
        print("✗ one potion completed the quest")
        return False
    if t.hero_check_item("PotionOfPurity") == "none":
        print("✗ the single potion was taken early")
        return False
    print("✓ one potion does not complete")

    for _ in range(2):
        t.client.give_item("PotionOfPurity")
    if t.hero_check_item("PotionOfPurity") != "3":
        print(f"✗ expected 3 potions, got {t.hero_check_item('PotionOfPurity')}")
        return False

    t.interact_librarian()
    time.sleep(0.5)
    if not t.quest_completed():
        print("✗ quest 1 not completed after the offering")
        return False
    if t.hero_check_item("PotionOfPurity") != "none":
        print(f"✗ potions not consumed: {t.hero_check_item('PotionOfPurity')}")
        return False
    for kind, qty in (("BlankScroll", "2"), ("Stylus", "1")):
        if t.hero_check_item(kind) != qty:
            print(f"✗ reward {kind}: expected {qty}, got {t.hero_check_item(kind)}")
            return False
    if t.journal_has():
        print("✗ journal entry not removed on completion")
        return False
    print("✓ turn-in complete: purity taken, 2 blank scrolls + stylus awarded")
    return True


def test_aftermath(t: LibrarianQuestTester) -> bool:
    """Post-quest talk stays on the greeting text and grants nothing."""
    before = (t.hero_check_item("BlankScroll"), t.hero_check_item("Stylus"))
    t.interact_librarian()
    time.sleep(0.5)
    after = (t.hero_check_item("BlankScroll"), t.hero_check_item("Stylus"))
    if before != after:
        print(f"✗ post-quest talk granted items: {before} -> {after}")
        return False
    print("✓ post-quest interaction clean")
    return True


def test_persistence(t: LibrarianQuestTester) -> bool:
    """Per-run quest state survives save + reload (level change forces it)."""
    t.go_to("1")
    r = t.client.reload_game()
    if "error" in r:
        print(f"✗ reload_game failed: {r['error']}")
        return False
    time.sleep(3)
    t.go_to("library_2")
    if not t.quest_completed():
        print("✗ quest 1 state lost after reload")
        return False
    print("✓ quest state survives save/reload")
    return True


def run_all_tests(t: LibrarianQuestTester) -> Dict[str, bool]:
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
    t.go_to("library_2")
    t.place_hero_next_to_librarian()

    results["prologue_gives_quest"] = test_prologue_gives_quest(t)
    results["in_progress"] = test_in_progress(t)
    if results.get("in_progress"):
        results["partial_then_full_turn_in"] = test_partial_then_full_turn_in(t)
    if results.get("partial_then_full_turn_in"):
        results["aftermath"] = test_aftermath(t)
        results["persistence"] = test_persistence(t)

    return results


def main():
    parser = argparse.ArgumentParser(
        description="Test the Librarian quest line (Library questline)"
    )
    parser.add_argument("--host", default="localhost")
    parser.add_argument("--port", type=int, default=8080)
    parser.add_argument("--no-server", action="store_true")
    args = parser.parse_args()

    print("=" * 60)
    print("LIBRARIAN QUEST LINE TEST SUITE")
    print(f"Target: http://{args.host}:{args.port}")
    print("=" * 60)

    tester = LibrarianQuestTester(args.host, args.port)
    server = None

    if not args.no_server:
        server = ServerManager(args.host, args.port, "librarian_quests")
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
