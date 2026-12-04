# Migration backlog — remaining migratable & collapsible java

Snapshot 2026-12-03, updated 2026-12-04 (item framework fold + class-armor
specials + verified census rounds). Detail + evidence:
code-dup-report-2026-12-03.md (+ its 2026-12-04 verification addendum).
Entities doc: entity_lua_migration.md — see its "Remaining migration
surface — verified census (2026-12-04)" for the authoritative next-up
table. Rulings: platform-twin sharing PARKED; non-game windows stay java;
AI states gated on benchmark (PASSED, migrated); item status-handler kinds
stay java — SUPERSEDED 2026-12-04 by Mike GO on the item framework fold:
the family classes fold into Item/EquipableItem (bd
z98f/i3pa/iph1/6sds/f58f); the un-ID MACHINERY (ItemStatusHandlerKinds)
stays java, kind-keyed, legacy bundle keys verbatim.

Session 2026-12-03 SHIPPED: ThiefFleeing, Hunger, Carcass, all 12 AI
states (details in entity_lua_migration.md tail). Session 2026-12-04
SHIPPED: HeroClass + HeroSubClass (heroesDesc registries + scripts/heroes,
bd y2b7). **Section A is now COMPLETE — every entity kind is json/lua.**

## A. Migratable entity kinds

- [x] **HeroClass + HeroSubClass** — DONE 2026-12-04 (bd y2b7): both enums
      → name-resolving registries over `heroesDesc/<Kind>.json` (classes +
      subclasses share the dir, `subClassOf` marks subclass defs) +
      `scripts/heroes/<Kind>.lua` CharModifier hooks (14 kinds carry
      scripts). Statics preserved (`== HeroClass.GNOLL` still works), old
      saves restore by name, loadout stays in hero/initHeroes.json (its
      identity sets moved out). Engine == comparison sites stay java keyed
      on the constants. Details in entity_lua_migration.md "Heroes batch".
- [x] **Carcass** — DONE a42e2cc92 (scripts/items/Carcass.lua via
      CustomItem; composite "Carcass of X" kinds via entityKind script
      hook + ItemFactory.makeCarcass; CustomItem gained Doom +
      runScriptVoid/runScriptInt bridges).
- [x] **Dart + Arrow** — already data kinds (one framework class each +
      scripts/items/<Kind>.lua; nothing left to migrate).
- [x] **ThiefFleeing** — DONE acb9f0868 (scripts/ai/ThiefFleeing.lua;
      CustomMobAi case-insensitive old-save tag resolution).
- [x] **12 java AI states** — DONE 849a642b0 (benchmark gate PASSED at
      ~1.0x, harness kept at tests/http_api/benchmark_ai_states.py;
      MobAi stays as the shared-policy framework, states all lua).

## B. Collapsible trees

- [ ] **Level tree** (bd 0p9e, P3) — 24 *Level.java (16 built-in watabou
      + 8 nyrds incl. CustomLevel/PredesignedLevel, verified 2026-12-04)
      + 28 painters →
      CustomLevel/LuaPainter + levelsDesc, blobs pattern (java keeps room
      layout gen, Patch noise, terrain init). Order: kind-tag save restore
      + old-save alias → pilot SewerLevel+SewerBossLevel → batch by
      family. Kills painter-family dupes + QuestBridge + its 6 level call
      sites.
- [ ] **Item framework fold** (Mike GO 2026-12-04; slices bd z98f/a
      SHIPPED 4e904534b, i3pa/b SHIPPED 7e011c769 + shields btr2 SHIPPED
      329621c12, iph1/c SHIPPED, 6sds/d SHIPPED, f58f/e SHIPPED) —
      COMPLETE: the family classes fold into two bases — EquipableItem
      absorbed Artifact/Ring/UsableArtifact (a), the weapon family incl.
      missiles/bows (b, 7 classes), Armor+ClassArmor (c, 2 classes +
      Glyph top-level) and Wand+Zapper (d, 2 classes); Item root absorbs
      Potion/Scroll/Food/Key/Codex (e; potions are NOT equipable — root
      families instantiate plain Item). FAMILY comes from the kind script
      desc ("family" key injected by the scripts/lib builders; Mike
      ruling: no hardcoded kind lists in java) — probeFamily (now on
      Item) routes ItemFactory: root families → Item, equipable families
      → EquipableItem, else CustomItem; mods can add real families by
      declaring the key. instanceof-family chains → static family gates.
      End state reached: Item + EquipableItem + thin CustomItem.
- [x] **Class-armor specials** — DONE 2026-12-04 (bd xlmk, 19fd9ac7e):
      the 7 desc dispatch flags (mageSpecial/…/leaper/teleporter), the 5
      ItemUtils bridges, WarriorLeap and TeleportCellListener are gone;
      all special implementations live in
      scripts/lib/classArmorSpecials.lua, each kind script declares
      doSpecial (+ cellSelected/leapLanded for the selector specials);
      desc key "special" renamed "specialAction"; java keeps only
      EquipableItem.leapTo + CharUtils.volleyAttack (closure choreography)
      and the new EquipableItem.selectCell kind-script cell bridge.
- [x] **Accessory tree** — DONE 148a94e66 (24 leaves → accessoriesDesc, non-moddable iap).
- [ ] **Hero vs Mob** — endgame `hero-is-just-a-mob` goal doc; campaign, not a round.

## C. Verified stays java (do not migrate)

- Framework bases: Buff ×7, Blob ×5, Plant ×2, mob framework ×4, AI
  framework (MobAi + MobItemAi) — already minimal, lua states delegate to them.
- Item un-ID machinery (ItemStatusHandler/ItemStatusHandlerKinds) — java
  static family state; in the framework fold the family classes die but
  this machinery stays (kind-keyed, legacy bundle keys verbatim).
- Effects 59 + sprites 13 — hot-path visuals.
- Non-game windows: mod installer, store links (WndVkPlayLink), ads UI (WndQuest base,
  WndDontLikeAds, WndMovieTheatre, ServiceManNPC), WndError (crash-path) — Mike ruling 2026-12-03.
- Not-for-modding game-flow windows (Mike ruling 2026-12-04): WndSaveSlotSelect
  (484L), WndInGameMenu (143L), WndMenuCommon (113L), WndSettingsInGame (98L),
  WndRanking (353L) — stay java. Remaining layer-3 window candidates:
  WndBag (475L, keystone — item flows + mod UIs), WndItem, WndJournal,
  WndStory.
- Scenes/ui/windows widget core — not entities.
- QuestBridge — dies automatically inside the level-tree round; quests already lua
  (scripts/lib/quest.lua, all 7 campaign quests).
