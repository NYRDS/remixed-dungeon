# Migration backlog — remaining migratable & collapsible java

Snapshot 2026-12-03. Detail + evidence: code-dup-report-2026-12-03.md. Entities doc:
entity_lua_migration.md. Rulings: platform-twin sharing PARKED; non-game windows stay java;
AI states gated on benchmark; item status-handler kinds stay java by design.
Progress 2026-12-03: ThiefFleeing + Hunger migrated (see entity_lua_migration.md tail).

## A. Migratable entity kinds

- [ ] **HeroClass + HeroSubClass** → `heroesDesc/` json + script hooks (bd y2b7, P3)
      805L enum; fields already serializable-shaped; SubClass-first viable; powers via hooks
      (Priest precedent). Custom playable classes for mods.
      2026-12-03: Hunger (its smaller sibling) is DONE — scripts/buffs/Hunger.lua +
      CustomBuff satisfy/isHungry/isStarving/getHungerLevel bridges +
      BuffFactory.HUNGER_HUNGRY/HUNGER_STARVING shared thresholds.
- [ ] **Carcass** → corpse kind data. `setCarcassChance` already lua. Necromancy/loot mods.
- [x] **Dart + Arrow** — already data kinds (one framework class each + scripts/items/<Kind>.lua,
      all per-kind subclasses deleted earlier; only MissileWeapon/Arrow/Dart frameworks remain,
      same shape as Food/Scroll). Nothing left to migrate here.
- [x] **ThiefFleeing** → `scripts/ai/ThiefFleeing.lua` (2026-12-03; CustomMobAi case-insensitive
      old-save tag resolution added; seekRevenge @LuaInterface static).
- [ ] **14 java AI states** → `scripts/ai` (bd xc7y, P3) — **GATE: benchmark first**
      (headless harness, N mobs × M turns, java vs lua state, turns/sec + alloc;
      migrate by family only within ~1.2× of java). MobAi 257L + MobItemAi 381L framework
      likely stays regardless.

## B. Collapsible trees

- [ ] **Level tree** (bd 0p9e, P3) — 21 concrete levels + 28 painters →
      CustomLevel/LuaPainter + levelsDesc, blobs pattern (java keeps room layout gen,
      Patch noise, terrain init). Order: kind-tag save restore + old-save alias →
      pilot SewerLevel+SewerBossLevel → batch by family. Kills painter-family dupes +
      QuestBridge + its 6 level call sites.
- [x] **Accessory tree** — DONE 148a94e66 (24 leaves → accessoriesDesc, non-moddable iap).
- [ ] **Hero vs Mob** — endgame `hero-is-just-a-mob` goal doc; campaign, not a round.

## C. Verified stays java (do not migrate)

- Framework bases: Buff ×7, Blob ×5, Plant ×2, mob framework ×4, objects 0 — already minimal.
- Item status-handler kinds (Ring/Wand/Scrolls, ~15 files) — standing ruling.
- Effects 59 + sprites 13 — hot-path visuals.
- Non-game windows: mod installer, store links (WndVkPlayLink), ads UI (WndQuest base,
  WndDontLikeAds, WndMovieTheatre, ServiceManNPC), WndError (crash-path) — Mike ruling 2026-12-03.
- Scenes/ui/windows widget core — not entities.
- QuestBridge — dies automatically inside the level-tree round; quests already lua
  (scripts/lib/quest.lua, all 7 campaign quests).
