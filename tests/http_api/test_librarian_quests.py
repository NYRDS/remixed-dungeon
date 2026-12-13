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

    def hero_count_item(self, kind: str) -> int:
        """Total quantity across entries (non-stackables sit separately)."""
        return int(self.run_lua(
            'local RPD = require "scripts/lib/commonClasses" '
            "local bp = RPD.Dungeon.hero:getBelongings().backpack "
            "local total = 0 "
            "local it = bp:iterator() "
            "while it:hasNext() do "
            f'  local i = it:next() if i:getEntityKind() == "{kind}" then total = total + i:quantity() end '
            "end "
            "return total"
        ))

    def journal_has(self, journal_id: str) -> bool:
        raw = self.run_lua(
            'local RPD = require "scripts/lib/commonClasses" '
            "local out = {} "
            "local recs = RPD.Journal.records "
            "for i = 0, recs:size() - 1 do out[#out+1] = tostring(recs:get(i):getFeature()) end "
            "return table.concat(out, '|')"
        )
        # the record stores whatever the script passed - the raw id (strings
        # resolve lazily headless) or the resolved text
        return journal_id in raw

    def drop_backpack_item(self, kind: str):
        """Remove a kind from the backpack entirely (test-only loss)."""
        self.run_lua(
            'local RPD = require "scripts/lib/commonClasses" '
            f'local it = RPD.Dungeon.hero:checkItem("{kind}") '
            "if it ~= nil and it:quantity() > 0 then it:removeItem() end "
            'return "ok"'
        )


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
    if not t.journal_has("Journal_Librarian") and not t.journal_has("Old codices"):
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
    if t.journal_has("Journal_Librarian") or t.journal_has("Old codices"):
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


# -- quest 2 (bd rws9): monocle handout, codex fetch -----------------------


def quest2_given(t: LibrarianQuestTester) -> bool:
    return t.run_lua(
        'local quest = require "scripts/lib/quest" '
        'return tostring(quest.state("LibrarianQuest_2_Codices") ~= nil)'
    ) == "true"


def quest2_completed(t: LibrarianQuestTester) -> bool:
    return t.run_lua(
        'local quest = require "scripts/lib/quest" '
        'return tostring(quest.isCompleted("LibrarianQuest_2_Codices"))'
    ) == "true"


def test_quest2_prologue_monocle(t: LibrarianQuestTester) -> bool:
    """After quest 1: the prologue hands out a Monocle and notes the journal."""
    r = t.interact_librarian()
    if not r.get("success"):
        print(f"✗ interact failed: {r}")
        return False
    time.sleep(0.5)
    if not quest2_given(t):
        print("✗ quest 2 not given after quest 1")
        return False
    if t.hero_check_item("Monocle") != "1":
        print(f"✗ Monocle handout missing: {t.hero_check_item('Monocle')}")
        return False
    if not (t.journal_has("Journal_Librarian2") or t.journal_has("Codex hunt")):
        print("✗ quest 2 journal entry missing")
        return False
    print("✓ quest 2 given, Monocle handed out, journal noted")
    return True


def test_quest2_replacement_lens(t: LibrarianQuestTester) -> bool:
    """Losing the monocle is recoverable: the talk hands out a new one."""
    t.drop_backpack_item("Monocle")
    t.interact_librarian()
    time.sleep(0.5)
    if t.hero_check_item("Monocle") != "1":
        print(f"✗ no replacement monocle: {t.hero_check_item('Monocle')}")
        return False
    if quest2_completed(t):
        print("✗ quest completed without codices")
        return False
    print("✓ replacement monocle granted on loss")
    return True


def test_quest2_turn_in(t: LibrarianQuestTester) -> bool:
    """Two codices are not enough; three pay the Polished Monocle."""
    for _ in range(2):
        t.client.give_item("Codex")
    t.interact_librarian()
    time.sleep(0.5)
    if quest2_completed(t):
        print("✗ two codices completed the quest")
        return False
    if t.hero_count_item("Codex") != 2:
        print(f"✗ codices taken early: {t.hero_count_item('Codex')}")
        return False

    t.client.give_item("Codex")
    if t.hero_count_item("Codex") != 3:
        print(f"✗ expected 3 codices, got {t.hero_count_item('Codex')}")
        return False

    t.interact_librarian()
    time.sleep(0.5)
    if not quest2_completed(t):
        print("✗ quest 2 not completed after the offering")
        return False
    if t.hero_count_item("Codex") != 0:
        print(f"✗ codices not consumed: {t.hero_count_item('Codex')}")
        return False
    if t.hero_check_item("PolishedMonocle") != "1":
        print(f"✗ PolishedMonocle reward missing: {t.hero_check_item('PolishedMonocle')}")
        return False
    if t.journal_has("Journal_Librarian2") or t.journal_has("Codex hunt"):
        print("✗ quest 2 journal entry not removed")
        return False
    print("✓ quest 2 complete: codices taken, PolishedMonocle awarded")
    return True


# -- quest 3 (bd klsx): spell book fetch, Tome, upper floor ----------------


def quest3_given(t: LibrarianQuestTester) -> bool:
    return t.run_lua(
        'local quest = require "scripts/lib/quest" '
        'return tostring(quest.state("LibrarianQuest_3_Spellbook") ~= nil)'
    ) == "true"


def quest3_completed(t: LibrarianQuestTester) -> bool:
    return t.run_lua(
        'local quest = require "scripts/lib/quest" '
        'return tostring(quest.isCompleted("LibrarianQuest_3_Spellbook"))'
    ) == "true"


def portal_sealed(t: LibrarianQuestTester) -> bool:
    """The portal's own info probe: the gate refusal leaves it
    unactivated; a passed gate activates it on the hero-bound interact
    (the travel window itself needs the render loop, the state does not)."""
    t.client._get("/debug/object_script?kind=PortalGateSender&method=interact&hero=1")
    # the activation animation completes over several frames headless
    for _ in range(10):
        time.sleep(0.5)
        r = t.client._get("/debug/object_script?kind=PortalGateSender&method=info")
        if "Carvings on the surface" not in r.get("result", ""):
            return False  # flipped to the activated text
    return True


def test_quest3_prologue(t: LibrarianQuestTester) -> bool:
    """After quest 2: the prologue, the journal - and the portal still sealed."""
    if not portal_sealed(t):
        print("✗ the upper-floor portal is NOT sealed before quest 3")
        return False
    r = t.interact_librarian()
    if not r.get("success"):
        print(f"✗ interact failed: {r}")
        return False
    time.sleep(0.5)
    if not quest3_given(t):
        print("✗ quest 3 not given after quest 2")
        return False
    if not (t.journal_has("Journal_Librarian3") or t.journal_has("The stolen spell book")):
        print("✗ quest 3 journal entry missing")
        return False
    print("✓ quest 3 given, portal sealed while the quest is open")
    return True


def test_quest3_turn_in_and_tome(t: LibrarianQuestTester) -> bool:
    """The spell book pays the Tome (+1 sp AND +1 maxSp) and opens the gate."""
    r = t.client.give_item("AncientSpellBook")
    if not r.get("success"):
        print(f"✗ give_item failed: {r}")
        return False

    sp_before = t.run_lua(
        'local RPD = require "scripts/lib/commonClasses" '
        "local h = RPD.Dungeon.hero "
        'return h:getSkillPoints() .. "/" .. h:getSkillPointsMax()')

    t.interact_librarian()
    time.sleep(0.5)
    if not quest3_completed(t):
        print("✗ quest 3 not completed after the offering")
        return False
    if t.hero_count_item("AncientSpellBook") != 0:
        print(f"✗ spell book not consumed: {t.hero_count_item('AncientSpellBook')}")
        return False
    if t.hero_check_item("TomeOfKnowledge") != "1":
        print(f"✗ Tome reward missing: {t.hero_check_item('TomeOfKnowledge')}")
        return False
    if t.journal_has("Journal_Librarian3") or t.journal_has("The stolen spell book"):
        print("✗ quest 3 journal entry not removed")
        return False
    print("✓ turn-in complete: spell book taken, Tome awarded")

    # the Tome: +1 sp AND +1 maxSp (Mike ruling 2026-12-13)
    t.run_lua(
        'local RPD = require "scripts/lib/commonClasses" '
        'local it = RPD.Dungeon.hero:checkItem("TomeOfKnowledge") '
        'it:execute(RPD.Dungeon.hero, "Scroll_ACRead") return "ok"')
    sp_after = t.run_lua(
        'local RPD = require "scripts/lib/commonClasses" '
        "local h = RPD.Dungeon.hero "
        'return h:getSkillPoints() .. "/" .. h:getSkillPointsMax()')
    b = [int(x) for x in sp_before.split("/")]
    a = [int(x) for x in sp_after.split("/")]
    if a[1] != b[1] + 1 or a[0] != min(b[0] + 1, a[1]):
        print(f"✗ Tome grant wrong: {b} -> {a} (want max+1 and sp+1 capped)")
        return False
    print(f"✓ Tome read: sp/max {b} -> {a}")

    if portal_sealed(t):
        print("✗ the upper-floor portal still refuses after quest 3")
        return False
    print("✓ upper-floor portal gate opened by the completion")
    return True




def test_shaman_drops_book(t: LibrarianQuestTester) -> bool:
    """The gnoll shamans carry the stolen spell book (lootChance 0.2) -
    real spawn + real death chain, then scan the floor heaps."""
    t.go_to("1")
    for _ in range(30):
        r = t.client.create_mob("Shaman")
        if "id" not in r:
            continue
        time.sleep(0.3)
        t.client.kill_mob(mob_id=r["id"])
    time.sleep(1)
    found = t.run_lua(
        'local RPD = require "scripts/lib/commonClasses" '
        "local lvl = RPD.Dungeon.level "
        "local heaps = lvl:allHeaps() "
        "local found = false "
        "for i = 0, heaps:size() - 1 do "
        "  local heap = heaps:get(i) "
        "  local item = heap:peek() "
        "  if item ~= nil and item:getEntityKind() == \"AncientSpellBook\" then found = true end "
        "end "
        "return tostring(found)")
    if found != "true":
        print("✗ no AncientSpellBook dropped from 30 shaman kills (p_fail~0.001)")
        return False
    print("✓ gnoll shamans drop the ancient spell book")
    return True



# -- quest 4 (bd ltfr): DM-300 gate, king spare, ritual book, endings ------


def quest4_state(t: LibrarianQuestTester) -> str:
    return t.run_lua(
        'local quest = require "scripts/lib/quest" '
        'local st = quest.state("LibrarianQuest_4_Ritual") '
        'if st == nil then return "none" end '
        'if st.retired then return "retired" end '
        'if st.failed then return "failed" end '
        'if st.completed then return "completed" end '
        'if st.spared then return "spared" end '
        'return "given"')


def test_quest4_gate_waiting(t: LibrarianQuestTester) -> bool:
    """Right after quest 3: the request is not ripe (badge + 100 turns)."""
    t.interact_librarian()
    time.sleep(0.5)
    if quest4_state(t) != "none":
        print(f"\u2717 quest 4 given too early: {quest4_state(t)}")
        return False
    print("\u2713 quest 4 still sealed right after quest 3")
    return True


def test_quest4_ripe_gives_quest(t: LibrarianQuestTester) -> bool:
    """DM-300 slain (real kill chain) + the fuse burned: the prologue lands."""
    t.go_to("1")
    r = t.client.create_mob("DM300")
    if "id" not in r:
        print(f"\u2717 DM300 spawn failed: {r}")
        return False
    time.sleep(0.5)
    t.client.kill_mob(mob_id=r["id"])
    time.sleep(1)

    badge = t.run_lua(
        'local RPD = require "scripts/lib/commonClasses" '
        'return tostring(RPD.checkBadge("BOSS_SLAIN_3"))')
    if badge != "true":
        print("\u2717 BOSS_SLAIN_3 badge missing after the DM300 kill")
        return False

    t.run_lua(
        'local storage = require "scripts/lib/storage" '
        'storage.gamePut("librarian_q4_timer", 100) return "ok"')

    t.go_to("library_2")
    t.place_hero_next_to_librarian()
    t.interact_librarian()
    time.sleep(0.5)
    if quest4_state(t) != "given":
        print(f"\u2717 quest 4 not given: {quest4_state(t)}")
        return False
    if not (t.journal_has("Journal_Librarian4") or t.journal_has("The Book of the Ritual")):
        print("\u2717 quest 4 journal entry missing")
        return False
    print("\u2713 quest 4 ripe and given (badge + fuse)")
    return True


def test_quest4_king_spare(t: LibrarianQuestTester) -> bool:
    """The beaten King yields below 20% hp and offers the choice; the spare
    turns him into a passive NPC and opens his archive beside him."""
    t.go_to("20")
    r = t.client.create_mob("King")
    if "id" not in r:
        print(f"\u2717 King spawn failed: {r}")
        return False
    king_id = r["id"]
    time.sleep(0.5)

    t.run_lua(
        'local RPD = require "scripts/lib/commonClasses" '
        f"local mob = RPD.CharsList:getById({king_id}) "
        'if mob == nil or not mob:valid() then return "no king" end '
        "mob:damage(math.floor(mob:ht() * 0.8), RPD.Dungeon.hero) "
        'return tostring(mob:hp())')

    st = t.run_lua(
        'local quest = require "scripts/lib/quest" '
        'local st = quest.state("LibrarianQuest_4_Ritual") '
        'return tostring(st ~= nil and st.offered)')
    if st != "true":
        print(f"\u2717 the yield offer never triggered: offered={st}")
        return False

    r = t.client._get(f"/debug/mob_script?id={king_id}&method=spare&hero=1")
    if "error" in r:
        print(f"\u2717 spare script method failed: {r}")
        return False
    time.sleep(0.5)

    checks = t.run_lua(
        'local RPD = require "scripts/lib/commonClasses" '
        f"local mob = RPD.CharsList:getById({king_id}) "
        'if mob == nil or not mob:valid() then return "no king" end '
        'local lvl = RPD.Dungeon.level '
        'local archive = 0 '
        'local objs = lvl:getLevelObjects() '
        'for _, o in pairs(objs) do '
        '  if o:getEntityKind() == "KingArchive" then archive = archive + 1 end '
        'end '
        'return mob:hp() .. "/" .. mob:ht() .. " neutral=" .. tostring(mob:isNeutral()) .. " archive=" .. archive')
    print("king after spare:", checks)
    if "neutral=true" not in checks or "archive=1" not in checks:
        print("\u2717 spared king wrong state")
        return False
    if not t.run_lua('local quest = require "scripts/lib/quest" '
                     'local st = quest.state("LibrarianQuest_4_Ritual") '
                     'return tostring(st.spared)') == "true":
        print("\u2717 spared flag missing")
        return False
    print("\u2713 king spared: passive, healed, archive opened")
    return True


def test_quest4_archive_and_turn_in(t: LibrarianQuestTester) -> bool:
    """The archive yields the book once; the Librarian pays the ending."""
    t.go_to("20")
    r = t.client._get("/debug/object_script?kind=KingArchive&method=interact&hero=1")
    if "error" in r:
        print(f"\u2717 archive interact failed: {r}")
        return False
    if t.hero_count_item("BookOfTheRitual") != 1:
        print(f"\u2717 no book from the archive: {t.hero_count_item('BookOfTheRitual')}")
        return False
    t.client._get("/debug/object_script?kind=KingArchive&method=interact&hero=1")
    if t.hero_count_item("BookOfTheRitual") != 1:
        print("\u2717 the archive yielded twice")
        return False
    print("\u2713 archive yields the Book of the Ritual, once")

    t.go_to("library_2")
    t.place_hero_next_to_librarian()
    t.interact_librarian()
    time.sleep(0.5)
    if quest4_state(t) != "completed":
        print(f"\u2717 quest 4 not completed: {quest4_state(t)}")
        return False
    if t.hero_count_item("BookOfTheRitual") != 0:
        print("\u2717 the book was not consumed by the turn-in")
        return False
    if t.hero_check_item("ScrollOfWeaponUpgrade") == "none" or t.hero_check_item("TomeOfKnowledge") == "none":
        print("\u2717 ending rewards missing")
        return False
    if t.journal_has("Journal_Librarian4") or t.journal_has("The Book of the Ritual"):
        print("\u2717 quest 4 journal entry not removed")
        return False
    print("\u2713 quest 4 complete: ScrollOfWeaponUpgrade + Tome awarded")
    return True


def test_quest4_bishop_alt(t: LibrarianQuestTester) -> bool:
    """A second ritual book can go to the Bishop instead: destroyed, the
    Librarian retires, PotionOfStrength + Tome."""
    r = t.client.give_item("BookOfTheRitual")
    if not r.get("success"):
        print(f"\u2717 give_item failed: {r}")
        return False
    t.go_to("church_2")
    mobs = t.client.get_mobs().get("mobs", [])
    bishop = next((m for m in mobs if m.get("type") == "BishopNPC"), None)
    if bishop is None:
        print("\u2717 BishopNPC not found")
        return False
    r = t.client._get(f"/debug/mob_script?id={bishop['id']}&method=acceptRitual&hero=1")
    if "error" in r:
        print(f"\u2717 acceptRitual failed: {r}")
        return False
    time.sleep(0.5)
    if t.hero_count_item("BookOfTheRitual") != 0:
        print("\u2717 the book survived the Bishop")
        return False
    if t.hero_check_item("PotionOfStrength") == "none" or t.hero_check_item("TomeOfKnowledge") == "none":
        print("\u2717 alt-ending rewards missing")
        return False
    if quest4_state(t) != "retired":
        print(f"\u2717 quest 4 state: {quest4_state(t)}")
        return False

    t.go_to("library_2")
    t.place_hero_next_to_librarian()
    t.interact_librarian()
    time.sleep(0.5)
    print("\u2713 Bishop alt ending: book destroyed, Librarian retired, rewards paid")
    return True


def test_quest4_king_kill_fails(t: LibrarianQuestTester) -> bool:
    """Killing the King without sparing him (fetch stage active) fails the
    quest and clears the journal - no eternal InProgress soft-lock."""
    t.run_lua(
        'local quest = require "scripts/lib/quest" '
        'local st = quest.state("LibrarianQuest_4_Ritual") '
        'if st == nil then return "no state" end '
        'st.completed = nil st.spared = nil st.offered = nil '
        'st.retired = nil st.failed = nil '
        'quest.state("LibrarianQuest_4_Ritual", st) '
        'return "reset"')
    if quest4_state(t) != "given":
        print(f"\u2717 quest 4 state reset failed: {quest4_state(t)}")
        return False

    t.go_to("20")
    r = t.client.create_mob("King")
    if "id" not in r:
        print(f"\u2717 King spawn failed: {r}")
        return False
    king_id = r["id"]
    time.sleep(0.5)
    t.run_lua(
        'local RPD = require "scripts/lib/commonClasses" '
        f"local mob = RPD.CharsList:getById({king_id}) "
        'if mob == nil or not mob:valid() then return "no king" end '
        "mob:damage(mob:hp(), RPD.Dungeon.hero) "
        'return "killed"')
    time.sleep(0.5)

    if quest4_state(t) != "failed":
        print(f"\u2717 killing the king did not fail the quest: {quest4_state(t)}")
        return False
    if t.journal_has("Journal_Librarian4"):
        print("\u2717 quest 4 journal entry survived the king's death")
        return False
    print("\u2713 king killed without sparing: quest failed, journal cleared")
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

    # quest 2 continues the same run right after quest 1
    if results.get("persistence"):
        t.place_hero_next_to_librarian()
        results["quest2_prologue_monocle"] = test_quest2_prologue_monocle(t)
        if results.get("quest2_prologue_monocle"):
            results["quest2_replacement_lens"] = test_quest2_replacement_lens(t)
            results["quest2_turn_in"] = test_quest2_turn_in(t)

    # quest 3 continues the same run right after quest 2
    if results.get("quest2_turn_in"):
        results["quest3_prologue"] = test_quest3_prologue(t)
        if results.get("quest3_prologue"):
            results["quest3_turn_in_and_tome"] = test_quest3_turn_in_and_tome(t)

    if results.get("quest3_turn_in_and_tome"):
        results["shaman_drops_book"] = test_shaman_drops_book(t)

    # quest 4 continues the same run right after quest 3
    if results.get("shaman_drops_book"):
        t.go_to("library_2")
        t.place_hero_next_to_librarian()
        results["quest4_gate_waiting"] = test_quest4_gate_waiting(t)
        if results.get("quest4_gate_waiting"):
            results["quest4_ripe_gives_quest"] = test_quest4_ripe_gives_quest(t)
        if results.get("quest4_ripe_gives_quest"):
            results["quest4_king_spare"] = test_quest4_king_spare(t)
            if results.get("quest4_king_spare"):
                results["quest4_archive_and_turn_in"] = test_quest4_archive_and_turn_in(t)
                results["quest4_bishop_alt"] = test_quest4_bishop_alt(t)
                results["quest4_king_kill_fails"] = test_quest4_king_kill_fails(t)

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
