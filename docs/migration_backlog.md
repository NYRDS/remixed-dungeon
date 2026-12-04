# Migration backlog — remaining migratable & collapsible java

Snapshot 2026-12-03 (updated same day after the entities-migration session).
Detail + evidence: code-dup-report-2026-12-03.md. Entities doc:
entity_lua_migration.md. Rulings: platform-twin sharing PARKED; non-game
windows stay java; AI states gated on benchmark (PASSED, migrated); item
status-handler kinds stay java by design.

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

- [ ] **Level tree** (bd 0p9e, P3) — 21 concrete levels + 28 painters →
      CustomLevel/LuaPainter + levelsDesc, blobs pattern (java keeps room
      layout gen, Patch noise, terrain init). Order: kind-tag save restore
      + old-save alias → pilot SewerLevel+SewerBossLevel → batch by
      family. Kills painter-family dupes + QuestBridge + its 6 level call
      sites.
- [x] **Accessory tree** — DONE 148a94e66 (24 leaves → accessoriesDesc, non-moddable iap).
- [ ] **Hero vs Mob** — endgame `hero-is-just-a-mob` goal doc; campaign, not a round.

## C. Verified stays java (do not migrate)

- Framework bases: Buff ×7, Blob ×5, Plant ×2, mob framework ×4, AI
  framework (MobAi + MobItemAi) — already minimal, lua states delegate to them.
- Item status-handler kinds (Ring/Wand/Scrolls, ~15 files) — standing ruling.
- Effects 59 + sprites 13 — hot-path visuals.
- Non-game windows: mod installer, store links (WndVkPlayLink), ads UI (WndQuest base,
  WndDontLikeAds, WndMovieTheatre, ServiceManNPC), WndError (crash-path) — Mike ruling 2026-12-03.
- Scenes/ui/windows widget core — not entities.
- QuestBridge — dies automatically inside the level-tree round; quests already lua
  (scripts/lib/quest.lua, all 7 campaign quests).
