# Entity Java → Lua Migration Procedure

> THE single migration doc (composed 2026-12-04, was four files): status &
> queue up front, the batch history below, code-dup census in Appendix A,
> window-migration ledger in Appendix B. The former migration_backlog.md,
> code-dup-report-2026-12-03.md and wnd_lua_migration.md are deleted.

How to move an entity (mob, item, buff, trap, plant, furniture, seed,
blob, …) from a java class to json data + lua script while keeping old
saves loadable. Long-term goal: every entity is json/lua; only the core
engine stays java. (Was "Mob Java → Lua Migration Procedure" — the
procedure outgrew mobs with the items/spells/traps/plants/furniture/seeds
batches.)

## Status & queue — migration backlog

> Composed 2026-12-04: this is the former docs/migration_backlog.md, merged
> into this doc so the whole migration lives in one file (same for the
> code-dup census, Appendix A, and the window ledger, Appendix B).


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

### A. Migratable entity kinds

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

### B. Collapsible trees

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

### C. Verified stays java (do not migrate)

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


The authoritative next-up table: the "Remaining migration surface —
verified census (2026-12-04)" section near the end of this doc.

Strategy (revised 2026-09-10, replaces the shell-class/alias design):

1. **One-time engine change**: saves resolve mobs by `entityKind` string
   through the existing factories (`MobFactory`), instead of
   `Class.forName` on the stored FQN. The FQN stays in the bundle and
   remains the fallback for old saves.
2. **Per-mob migration** then needs no save code at all: add json + lua,
   delete the java class and its registration — the factory automatically
   serves old and new saves the data-defined mob, because it is keyed by the
   entity kind, which is just the class simple name.

Reference examples of fully data-defined mobs (no java class): `BlackRat`,
`Snail`, `DeepSnail`, `Bee`, `BlackCat` — each is `mobsDesc/<Kind>.json` +
`scripts/mobs/<Kind>.lua`, instantiated as `CustomMob` by the json scan in
`MobFactory`.

Migrated from java 2026-09-11 as the first Step-B test batch: **`Bat`**
(json stats + `resistances:["Leech"]` + lua `attackProc` heal),
**`Worm`** (json stats + `immunities` + lua `attackProc` Roots/Poison procs;
note `Random.Int(a,b)` is `[a,b)` — lua port is `math.random(a,b-1)`),
**`Kobold`** (pure json, no lua needed). `Pickaxe`'s bat-blood quest check
now goes by kind (`MobFactory.BAT`). Verified: legacy pre-migration save (FQN-only) restores
all three via derived-kind with hp/str/fraction identical, fresh spawns and
death-loot drops work, lua attackProc round-trips (`/debug` harness).

Second batch 2026-09-11: **`ColdSpirit`** (json + Frost immunity + lua
`attackProc` — java's `Freezing.affect(pos)` also cleared fire/froze heaps
on the victim's cell; the lua port keeps only the Char-facing Frost proc),
**`PseudoRat`** (pure json + `aiState:"Hunting"`; sprite-kind int is
obsolete — `spriteDesc` frames replace it), **`SpiritOfPain`** (json +
lua `act` self-damage 6/turn; `carcassChance:0` and `exp:0` in json).
Construction sites switched to factory: `SuspiciousRat` (wererat
transform), `TreacherousSpirit` + `HeartOfDarkness$Buff` (summon procs).
Verified live: stats parity (50/320/80 ht), Hunting/SLEEPING default
states, `act` hook self-destruct timing, level-save round-trip keeping
hp/state/pos, level `.dat` stores `entityKind` + `CustomMob`.

Third batch 2026-09-11 (trivial tier): **`Albino`** (json + lua
`attackProc` → Bleeding at 50%; Badges rare check converted from
`instanceof` to kind), **`EnslavedSoul`** (json `undead`/`carcassChance`/
Gold loot + lua attackProc: 1-in-5, hero-only, random one of six 3-turn
debuffs; hero check via `enemy:getEntityKind() == "Hero"` — the shipped
idiom, cf. RemixedPickaxe.lua), **`ExplodingSkull`** (json + lua
attackProc self-`die` — attackProc fires only on a hit, matching the java
`attack()` override that died on `super.attack()==true`; verified live:
log "взрывающийся череп ударил тебя", hero killed, skull removed),
**`Shielded`** (pure json incl. `isHumanoid`, inherited Brute stats
authored explicitly). Live-verified via the `/debug` web API: exact
hp/ht/str parity on spawn, hunting/attack/kamikaze behavior, Bleeding
proc observed on hero. Deferred with reasons: `Acidic` (inherits
Scorpio's keep-distance kite AI), `MimicPie`+`IceElemental`
(`IDepthAdjustable` depth-scaled stats), `IceGuardian`+`IceGuardianCore`
(coupled boss pair with cross-resurrection in `die()`), `Rat`/`Gnoll`/
`Crab` (quest statics in `die()` — see Step C).

Fourth batch 2026-09-11 (depth-scaled family, per Mike's assumption
"author stats at the mob's origin depth"): **`IceElemental`** (authored at
depth 17 — ice1-4 span 15-18; lua attackProc 1/3 Slow on hero),
**`MimicPie`** (fixed depth-10 stats; CharUtils' `adjustStats(Dungeon.depth)`
no-ops on CustomMob — `Mob.adjustStats` is an empty default — so json wins),
**`Mimic`** (fixed depth-10 stats + lua gold-bleed proc:
`RPD.Dungeon.level:drop(RPD.item("Gold",gp), self:getPos())` — Level.drop
and Item ops are callable from engine scripts), **`MimicAmulet`** (fixed
depth-10; note its java defense was literally 1 — `Mob.attackSkill` is a
vestigial `final int 0` its formula multiplied; permanent Levitation via
`RPD.permanentBuff` in `stats`, the Assassin.lua pattern; SkeletonKey rides
the inventory bundle — `Mob.die` drops belongings). Mimic construction:
`Mimic.spawnAt` became `CharUtils.spawnMimicAt(pos, items)` on the factory.
Verified live: all four spawn data-defined with exact authored hp/str and
inventory (RottenPasty / SkeletonKey).
Existing lua idioms to reuse (scripts/mobs/): `RPD.affectBuff(chr,"Kind",dur)`,
`RPD.permanentBuff(chr, RPD.Buffs.X)` in `stats`, `RPD.setAi(me,"Fleeing"|"Hunting")`
— ShamanElder.lua already implements the act-policy kite in production,
`self:loot(item)` theft (ScriptedThief), `self:immunities():add` (NatureAura).
Deferred from this batch: `Wraith` (spawned from cursed heaps at any depth
and by Shadow Lord at depth ~30 — flattening unacceptable),
`AirElemental` (kite band + no-adjacent-melee gate + WindGust zap),
`WaterElemental`/`EarthElemental` (terrain-conditional speed + buff
intercepts), `Crystal` (Shadow-Lord support: random wand arsenal,
pedestal death logic, hp-based damageRoll).

Fifth batch 2026-09-11 (necropolis simple tier): **`Zombie`** (json + lua
attackProc 1/3 Poison × durationFactor), **`DeathKnight`**/`**DreadKnight**`
(json + attackProc double damage + `RPD.Sfx.DeathStroke.hit(enemy)` visual —
already bound in commonClasses; `@LuaInterface` added to `DeathStroke.hit`
so the generated interface map registers it), **`Shadow`** (pure json:
`walkingType:"WALL"`, speed 2, attackDelay 0.5, `aiState:"Wandering"`),
**`Brute`** (pure json; its java `getSubClass()` override was dead code —
only `Dungeon.hero.getSubClass()` is ever read), **`TreacherousSpirit`**
(json `canBePet:false` + HeartOfDarkness as `loot`/`lootChance:1` + lua
attackProc 1/4 summon SpiritOfPain — BeeSpawner idiom). Construction sites
switched: `ShadowLord.spawnShadow` and `AzuterronNPC.Quest.process` to the
factory (new constants `SHADOW`, `DREAD_KNIGHT`, `TREACHEROUS_SPIRIT`);
Badges `instanceof DreadKnight` → kind check. Verified live: legacy-save
fixture restores all six with exact hp/ht/str parity, zombie poison proc in
the log, both knights melee, TS summon observed (3/8 lives), zero lua errors.

Batch 5 lessons:
- **`attackProc` can fire with a null `enemy`** — java knights guarded
  `if (enemy != null)`; dropping the guard in lua produced
  `DeathStroke.hit(null)` NPEs caught live. All attackProc scripts now guard
  `enemy ~= nil` (Zombie/DeathKnight/DreadKnight/TreacherousSpirit).
- DreadKnight's 1/10 Stun proc is a **no-op in java too** (`Buff.affect`
  2-arg = no duration → FlavourBuff decays immediately); ported as-is.
- Shadow's java `speed()` override returned a constant 2, ignoring buff
  multipliers; json `baseSpeed:2` lets Slow actually slow it (minor delta,
  arguably a fix). Free-roaming Shadows don't exist in java either (only
  Shadow Lord blinks them in), so no wander behavior to preserve.
- `Mob.loot(Object,float)` rolls chance AND picks the item at construction
  (`collect`), not at death — json loot + `lootChance` matches ctor loot
  semantics for free; only Treasury *category* loot has no json form.
- Dev-overlay trap: `rundir/mods/Remixed` held per-file symlinks, so new
  `mobsDesc/*.json` were invisible to the game → legacy saves hit the
  Class.forName fallback and mobs silently skipped. `mobsDesc` and
  `scripts/mobs` in the overlay are directory symlinks now.

Deferred from batch 5: `KoboldIcemancer` — its java `zap()` deals **no
damage** (Slow-only controller); the `zapProc` hook can't suppress the base
zap damage (returning 0 still runs `defenseProc`/`damage(0)`), so it needs
the ranged-tier zap story (Warlock/Shaman/Eye batch). `ZombieGnoll` —
`resurrect()` is not `@LuaInterface` (gate blocks `self:resurrect()`); a
one-line annotation unblocks it.

Sixth batch 2026-09-13 (Step C shipped — quest-die hoist + sewer/dwarftown
tier): engine change first — `Mob.die` now opens with
`processQuestKills(cause)`, a kind-gated switch calling the quest processors
at the exact point the old overrides did (before the die body):
Rat → Scarecrow+Ghost+PlagueDoctor, Gnoll → Scarecrow+Ghost, Crab → Ghost,
Golem/Monk → Imp. **The kind gate is load-bearing**: Scarecrow counts every
processed kill (25 → done), so the switch must not fall through to arbitrary
kinds. `Imp.Quest.process` inner checks became
`getEntityKind().equals(MobFactory.MONK/GOLEM)`; `Monk` (stays java) lost its
`die()` override — the hoist covers it. `@LuaInterface` added to
`Mob.resurrect()` (the ZombieGnoll unblocker). New MobFactory constants
GNOLL/CRAB/GOLEM/MONK. Deleted java: Rat, Gnoll, Crab, Golem, ZombieGnoll
(new json defs + `spritesDesc/*.json` already existed); one straggler
converted: `RatKingCrown` `instanceof Rat` → kind check (makePet on rats).

Lua: `scripts/mobs/Rat.lua` (replaced an empty stub) and `Albino.lua` —
`act` policy: enemy has the ratter aura → `RPD.setAi(self,"Fleeing")` +
`RPD.affectBuff(self,"Terror",10)` once (java Terror.DURATION). The aura
buff kind is **`artifactBuffRatterAura`**, not the class simple name —
caught live: with the wrong string the rat kept hunting; `char_status`
(now reports a `buffs` array, and accepts `id=hero`) showed the hero's
actual buff kind. `scripts/mobs/ZombieGnoll.lua` — `die` hook:
35 % (`math.random(100) > 65`) `self:resurrect()` unless
`cause:getEntityKind() == "Burning"`, plus bone-speck emitter,
`snd_death`, Goo_StaInfo1 status, ZombieGnoll_Info log. Resurrect-in-hook
is safe: the hook runs inside `Char.die` before `destroy()`, the new mob's
`occupyCell` overwrites the dying one in the cell map, and the dying mob's
later `freeCell` is a two-arg remove that no-ops against the new occupant.

Seventh batch 2026-09-13 (caves/sewers tier + thieves): **`Scorpio`**/**`Acidic`**
(json + `attackRange:10` + lua `spawn` hook viewDistance=level+1 + `zapProc`
1/2 Cripple + `act` kite: HUNTING+no clean ranged line → FLEEING, inverse
back; the kite calls the newly exposed `CharUtils.canDoOnlyRangedAttack`, the
java `canAttack`/`getCloser→getFurther` inversion expressed as a state pair),
**`Acidic`** adds `defenceProc` acid reflect (`Random.IntRange(0,damage)` is
inclusive → `math.random(0,dmg)`), **`Spinner`** (json + `attackProc` 1/2
Poison 7-8×durationFactor → setAi Fleeing + `act` flips back when the victim
is no longer poisoned + `move` hook seeds a Web blob at the cell being left —
the hook runs before `placeTo`, so `getPos()` is still the old cell;
`RPD.placeBlob(RPD.Blobs.Web, pos, 5-6)`), **`Thief`**/**`Bandit`** (json
`attackDelay:0.5` + newly exposed `CharUtils.steal` → setAi "ThiefFleeing"
(the tag registry covers it) + defenceProc drops Gold when struck mid-flight;
Bandit adds 1/2-prolonged Blindness 5-11 + `enemy:observe()`; the "carries X"
description suffix is NOT portable — accepted cosmetic delta), **`Wraith`**
(json ht 1, flying, no body parts, immunities Death+Terror, carcass 0 +
lua `stats` re-deriving dmgMax/atk/def from `RPD.Dungeon.depth` — spawn depth
is the only depth it lives on, so restore-time re-derivation is faithful;
depth-1 values sit in the json as defaults). Wraith spawn helpers moved to
`CharUtils.spawnWraithAt/spawnWraithsAround` (Heap tomb/skeleton-cursed +
ShadowLord summon; state Hunting, 2f delay, alpha tween + curse particles
preserved). `Scorpio`'s ctor potion/meat roll lives in `stats` persisted via
`mob.restoreData(javaChar)` — the per-mob lua data table (knownMobs roundtrip
in mob.lua; callbacks receive the JAVA char as first arg, not the script
table). `Item.doDrop`, `Char.getState/observe/setViewDistance` (lombok @Setter
replaced by an explicit annotated setter), `MobAi.getTag`,
`Level.getViewDistance` newly `@LuaInterface`; Mob gained annotated
`setDmgMax/getDmgMin/getDmgMax`, Char `set/getBaseAttackSkill/set/getBaseDefenseSkill`.
`/debug/char_status` now also reports `atk`/`def` (raw bases), `dmgMin`/`dmgMax`,
`state` tag. Badges Bandit/Acidic rare-checks and AlchemyRecipes "Scorpio"
contain() switched to the new MobFactory constants. Shipped lua fix: Zombie's
poison was ported as `math.random(2,3)` but java `Random.Int(2,3)` is `[2,3)`
i.e. always 2 — now a constant 2.

Verified live: fixture restores all six with exact hp/ht/str parity
(95/17, 95/17, 50/10, 20/11, 20/11, 1/13) and raw bases
(atk/def/dmg 36/24/20-32 ×2, 20/14/12-16, 12/12/1-7 ×2, 10/50/1-3);
Wraith depth-3 fresh spawn = atk 13 def 65 dmg 1-6 exactly as java's
adjustStats(3); thief steal → THIEFFLEEING observed in logs
("украл предмет золото у тебя"), bandit steal + "** Тебя ослепили!"
(Blindness) + observe; scorpio/acidic `act` kite observed
(HUNTING↔FLEEING flips, FLEEING engaged on no-LOS); acidic zap + reflect
killed a pet golem (85→11 hp in one round); scorpio ctor roll persists
(`luaData {rolled=true}`), re-saved level stores 17 CustomMob kinds with
zero old FQNs and the rolled meat in belongings. CI python suite green:
blood_transfusion, level_navigation 9/9, doctor_spells 7/7, all_spells 38/38,
alchemy 42/42. Accepted deltas: Thief/Bandit lose the "carries X" description
suffix (no hook); Wraith `reset()` (→Wandering) not expressible — a wraith
that loses the hero walks back to its spawn cell instead of resetting in
place; scorpio/acidic old saves with an EMPTY backpack may gain the ctor roll
item once on first data-defined load (item-carrying ones are detected via the
backpack guard).

Deferred from batch 7: `KoboldIcemancer`/`Warlock`/`Shaman`/`Eye` (ranged-tier
zap story: no-damage zaps), `FireElemental`/`WaterElemental`/`EarthElemental`
(buff-add() hook), `Crystal` (wand arsenal), `Piranha` (Statistics/Badges
counters). Swarm/Skeleton/Succubus shipped as the eighth batch below.

Eighth batch 2026-09-13 (split, treasury loot, blink — the "needs a design"
trio): **`Swarm`** (json + lua `defenceProc` split: `self:split(cell,dmg)`
(newly `@LuaInterface`) + `clone:loot(item,chance)` + `setCarcassChance`,
all per-generation scaled; `generation` lives in `self.data` and reaches the
clone for free — `Mob.makeClone` round-trips the mob through a Bundle, and
`LUA_DATA` is part of that bundle, so no wiring was needed; `stats` re-derives
the scaled carcass chance on every restore from the persisted generation),
**`Skeleton`** (treasury category loot rolled in the `stats` hook following
the Scorpio pattern — `RPD.Treasury:getLevelTreasury():worstOf("WEAPON",3)`
via a new string-overload `Treasury.worstOf(String,int)` @LuaInterface;
the roll persists via `data.rolled` with the empty-backpack legacy guard;
the java loot() hero-level gate is re-checked in lua; the NecroBossLevel
exception ports as `RPD.Dungeon.level:levelKind() == "NecroBossLevel"`;
`die` hook does the bone-blast AoE — `RPD.Actor:findChar`, `self:damageRoll()`,
`ch:defenceRoll(self)`, `ch:damage(dmg,self)` — plus `RPD.playSound("snd_bones")`
and `RPD.glogn(RPD.textById("Skeleton_Killed"))`; the java `Dungeon.fail` in
die was redundant — `Char implements Doom`, so the hero-death path already
composes the identical fail message), **`Succubus`** (json + `spawn` hook
viewDistance+1 + `attackProc` 1/3 Charm via `RPD.Buffs.Charm:durationFactor`
+ `RPD.affectBuff`; the OneWayLoveBuff self-charm redirect ports as
`enemy:hasBuff("OneWayLoveBuff")` — the cursed/rose duration factors are
handled inside durationFactor; the blink lives in a NEW script hook
`getCloser` → engine `Mob.getCloser` now calls
`getScript().runOptional("onGetCloser", false, target, ignorePets)` first —
lua returns true when it took the step: `RPD.CharUtils:blinkTo` +
`data.delay = 5` + `self:spend(-1 / self:speed())` refunding `doStepTo`'s
pre-charge (the Tengu refund idiom); luaj arrays are 1-BASED so the FOV check
is `level.fieldOfView[target + 1]`). Construction sites switched:
`Lich.useSkull` blue-skull summon → `MobFactory.mobByName(MOBFactory.SKELETON)`.
Newly `@LuaInterface`: `Mob.split/loot/setCarcassChance/damageRoll/getMaxLvl`,
`Char.defenceRoll/speed/spend`. Verified live: exact stat parity
(80/10/12/5/1-4, 25/11/12/9/3-8 — skeleton correctly loses the Regeneration
buff via json `undead`, 80/13/40/25/15-25); pet-driven melee split produced
3 clones with `generation=1.0` in their `luaData`, surviving
reload → re-save; skeleton rolled a weapon and used it in AI combat
("скелет использует кинжал"); skeleton death AoE dropped an adjacent rat
8→3 hp; succubus blinked across the level (position jumps, `delay=4.0`
persisted) and charmed the hero ("Ты зачарован!"); CI python suite green:
blood_transfusion 6/6, level_navigation, doctor_spells 7/7, all_spells 38/38,
alchemy 42/42. Accepted deltas: legacy (pre-migration) saves holding a SPLIT
swarm restore with carcassChance 0.2 instead of the generation-scaled value
(the java `generation` @Packable field has no json counterpart — the clones'
own future splits still scale correctly from gen 0); skeleton kills recorded
through the generic Doom path only (message identical).

Ninth batch 2026-09-13 (ranged tier + the zap hook): engine change —
`Mob.zap` now opens with a script hook
`getScript().runOptional("onZap", false, enemy)`: lua returning true has
taken the zap entirely (hit roll, effects, death report), false falls through
to the base damage zap. `Mob.zapHit` went protected→public `@LuaInterface`
(it shows the miss status itself, so a full-replacement zap needs no extra
miss handling). `CharUtils.blinkAwayFrom(chr, enemy, dist)` added so lua can
reproduce `blinkAway(chr, new BlinkAwayFromChar(...))` without a java lambda.
Bridge rule re-learned the hard way: engine hooks and script callbacks must
NOT share a name — `invokemethod` prepends the script table, and a desc key
named like the hook (onZap) shadows the mob.lua bridge, shifting every arg by
one (self became the script table). Callbacks stay unprefixed (`zap`,
`getCloser`); the bridge `mob.onZap` lives in mob.lua like `onGetCloser`.
Also: call statics taking a Char arg with COLON syntax
(`RPD.Buffs.Weakness:duration(enemy)` — dot-call feeds ch=null through
luaj's instance slot); probe-verified colon returns the correct 40.
Migrated: **`Warlock`** (json + lua `zap` = base damage chain in lua
(zapHit → defenseProc/damage via public Char.defenseProc) + 1/2 Weakness +
checkDeathReport, `defenceProc` blink-away thresholds via
`RPD.CharUtils:blinkAwayFrom` with damage/2 (`math.floor` — java int div),
treasury POTION 0.83 roll in `stats`),
**`Shaman`** (lua `zap` = `RPD.CharUtils:lightningProc(self, pos,
damageRoll()*2)` + report, 10% zapMiss yell via `self:yell("Shaman_ZapMiss")`,
`defenceProc` two-stage flee (data.fleeState 1 at 2/3, 2 at 1/3, damage/2),
`act` resumes Hunting when >2 cells from the enemy — the java getFurther
override; SCROLL 0.33 roll),
**`KoboldIcemancer`** (lua `zap` = NO damage at all — zapHit → 1/2
`Slow(1)` + report; the whole point of the hook; POTION 0.83 roll).
All three: `attackRange:8` (java canAttack had no distance cap but is FOV
gated at viewDistance 8 — effective parity), `resistances` per java, l10n
keys pre-existed, spritesDesc jsons pre-existed. `RingOfElements` FULL-list
`Warlock.class.getSimpleName()` → `MobFactory.WARLOCK` constant.
The treasury category roll (POTION/SCROLL) uses
`RPD.Treasury:getLevelTreasury():random("POTION")` with the loot() hero-level
gate re-checked in lua and the Scorpio rolled/backpack-guard pattern.
Verified live: exact stat parity (70/15/25/18/12-20, 18/11/11/8/2-6,
70/12/25/18/15-17); icemancer zap → Slow on a pet golem with hp UNCHANGED
(no-damage ✓); warlock zap → 16 damage + Weakness buff; shaman zap → two
lightning bolts totalling 18; zero script errors after the bridge fix; CI
python suite green (6/6, nav, 7/7, 38/38, 42/42). Deferred from this batch:
**Eye** — its canAttack (enemy on an aim-through ballistica trace + pierce
beam over ALL traced chars) needs either a canAttack hook (dropped by design)
or attackRange approximations that break the pierce; stays java with the
bosses. Warlock's vestigial fx() (MagicMissile) was dead code — the zap
visual comes from the sprite anim.

Tenth batch 2026-09-13 (spider tier): **`SpiderServant`** (json + lua
`attackProc` 1/4 Poison 2×durationFactor), **`SpiderGuard`** (json `var:1` +
lua `attackProc` 1/10 Stun 3), **`SpiderMind`** (json + lua `zapProc` ally
buff: iterate `level:getCopyOfMobsArray()` — a JAVA ARRAY, luaj-indexed
1-based with `#mobs`/`mobs[i]`, NOT a List (no `:size()`); FOV check
`level.fieldOfView[pos + 1]`; `RPD.Dungeon:isCellVisible(pos)` COLON (static
taking an int arg — dot-call throws "userdata expected, got number");
buffs by kind string incl. nested `Health`/`Armor` (BuffFactory registers
nested classes under simple names) — returns 0 = no zap damage; `getCloser`
hook flee-while-hunting via the new `@LuaInterface Mob.getFurther` +
`self.enemySeen`), **`SpiderMindAmber`** (same kite + `zapProc` random
Blindness/Slow/Weakness 3 turns on TOP of base damage — returns dmg).
Java deleted: the four spider classes; `Badges` instanceof → new constants
`MobFactory.SPIDER_GUARD/SPIDER_MIND_AMBER`; `SpiderCharm` summon →
`MobFactory.mobByName(SPIDER_SERVANT)` (constant added). CI python suite
green on the batch jar (6/6, nav, 7/7, 38/38, 42/42). Verification caveat:
SpiderMind's ally-buff zap was verified component-wise (array iteration,
FOV indexing, colon statics, friendly check, zero lua errors across many
provoked zaps) but never observed end-to-end — its attack skill 10 vs any
staged ally/enemy defense kept missing (zapProc fires only on hits), and
town staging geometry kept blocking the ray. Next session: provoke one with
a dummy ally in FOV on a clear line (Statue def 4 as the zap TARGET works;
the ALLY just needs to stand in FOV off-axis).

Eleventh batch 2026-09-13 (elementals + piranha, batch 9b): engine surface first —
`Char.add` dispatches `runOptional("onAddBuff", false, buff)` before the generic
Burning tick (true = script handled the buff, base attach skipped; bridge
`mob.onAddBuff`, script key `addBuff`); `CustomMob.speed()` override dispatches
`run("onSpeed", base)` (bridge `mob.onSpeed`, script key `speed` — water ×2/×0.5,
earth ×0.5 on liquid via `RPD.TerrainFlags:is(level.map[pos+1], LIQUID)`);
`Spell.cast(Char,int)` protected→public `@LuaInterface` (all overrides were
already public); new annotations: `setSkillLevel`, `ht(int)`, `hp(int)`,
`STR(int)`, `Level.distance`, `Mob.setDmgMin/setDr/setExpForKill/getExpForKill/
setMaxLvl`. Sandbox lesson: **bindClass access is gated on the CLASS being
`@LuaInterface`-annotated** — TerrainFlags/Statistics/Random needed class-level
annotations (warn-only failures had silently zeroed the piranha counter until
annotated). commonClasses now binds Statistics/Random/TerrainFlags/Burning.
MobFactory: constants FIRE/AIR/WATER/EARTH_ELEMENTAL + PIRANHA; the legacy-mod
kind `Elemental` (was mMobsList→FireElemental.class) became `resolveAlias`
consulted by hasMob+mobByName. PoolPainter piranhas via `MobFactory.mobByName`.
Deleted java: FireElemental, AirElemental, WaterElemental, EarthElemental,
Piranha; l10n keys and spritesDesc jsons pre-existed.

Migrated: **`FireElemental`** (pure fixed-stat json + `attackProc` 1/2
`Buff:affect(enemy,"Burning",Burning:duration(enemy))` (≡ java
affect+reignite) + `addBuff`: Burning→heal(1..ht*4)+skip, Frost→damage(1..ht*2/3)+skip),
**`WaterElemental`** (Wraith-pattern: json depth-1 defaults + `stats` re-derives
from `RPD.Dungeon.depth`; speed hook; `act` heal-on-water; `attackProc` 1/2
Frost with real duration; `addBuff`: Frost→heal(exp)+skip, Burning→damage
1..ht/3+still-attach), **`EarthElemental`** (depth re-derive + liquid-speed +
`attackProc` 1/2 `RPD.placeBlob(RPD.Blobs.Regrowth, cell, max(exp,10)*15)` on
open terrain), **`AirElemental`** (depth re-derive + `setSkillLevel(3+lvl/10)`,
json `attackRange:3`, Scorpio-style distance-band kite in `act` (Hunting→Fleeing
at dist<2, back at ≥2), `zapProc` → `RPD.SpellFactory:getSpellByName("WindGust"):
cast(self, enemyPos)` — WindGust's cast was registered in SpellFactory all
along), **`Piranha`** (depth re-derive, `walkingType:"WATER"`, RawFish carry via
the Scorpio stats-guard + `self:collect`, `act` self-die on dry land,
`die` hook: `Statistics.piranhasKilled++` + `Badges:validatePiranhasKilled()`;
luaj static field write works once the class is annotated).

Discoveries: (1) **the 2-arg `Buff:affect(kindString)` attaches with left=0 →
FlavourBuff expires instantly** — ColdSpirit's batch-2 Frost proc was a latent
no-op; fixed to `RPD.affectBuff(enemy,"Frost",Frost:duration(enemy))`.
DreadKnight Stun and Worm Roots are 2-arg in the ORIGINAL java too (faithful
no-ops, left alone); Albino Bleeding works (DotBuff own timer). (2)
**Water/Fire heal-from-immune-buff is zeroed by `resist()`** (heal src = the
Frost/Burning buff the mob is immune to) — the java add()-heals were always
no-ops; ported as-is. (3) **Frost detaches on ANY damage**
(`Frost.charGotDamage→detach`) — an on-hit Frost proc is shattered by the same
swing's damage in java and lua alike; verified attach-then-shatter via probes.
(4) MultiKindMob kind variants (min(depth/5,4)) were visually inert in java
(selectKind ignores kind) — dropped. (5) New debug endpoints (permanent):
`/debug/make_pet`, `/debug/force_attack` (real `Char.attack` chain; melee path —
ranged zaps need the AI), `/debug/affect_buff` (real `Buff.affect(Char,String,
float)`); `/debug/go_to_level` sets a real Dungeon.depth unlike descend_to by
id. (6) root `scripts/` and `assets/scripts/` are hardlink twins — commit both.

Verified live: stat parity exact at depth 0 and depth 5 for all five
(fire 65/25/20/16-20; air d5 16/23/11/0-4; water d5 26/6/11/13-13; earth d5
51/2/3/10-10; piranha d5 35/30/20/5-14, speed 2); water speed 0.5 on land,
earth 1.0 (only slows in liquid); water Frost-absorb skips attach (full + hurt),
water Burning hurts AND attaches ✓, fire Frost 65→39 no attach ✓, fire
Burning-heal observed via blob-Ignite (+1, regen-capped) with no Burning
attach ✓; piranha land-death instant, counter/badge hook clean ×6; air kite
band demonstrated at both edges (fled when staged inside dist<2, approached
then held at dist 2). CI python suite green on the batch jar: blood 6/6, nav,
doctor 7/7, spells 38/38, alchemy 42/42. Accepted deltas / leftovers: air
gust-push not observed end-to-end (SpellFactory lua cast component-proven);
water in-water heal needs a water tile; piranha `reset()→true` (never returns
to spawn) not expressible — it now swims home; air skillLevel frozen at
authored 3 (java 3+lvl/10); level 1 json defaults equal depth-1 formulas
exactly. Fire Burning proc observed killing golems after the DeathStroke
colon fix (below).

"As intended" pass (same day, Mike's call on the no-ops): DreadKnight 1/10
Stun and Worm 1/7 Roots now carry real durations (`RPD.affectBuff(enemy,
"Stun", Stun:duration(enemy))` — the standard-convention 10×factor; Roots
3 turns per the WandMaker precedent) — both verified live (golem stunned;
RottingFist rooted at hit 4). Water/Fire elemental absorb-heals made real:
the absorbed kind was REMOVED from the json immunities — an immune kind is
pre-blocked at `Buff.attachTo` and never reaches `addBuff`, and `resist()`
would zero a heal sourced by that very buff — the `addBuff` branch now heals
with `src = self` and rejects the attach, so the mob stays frost/burn-proof
in effect AND heals. Water heal-on-Frost observed (11→17 = exactly exp@5),
fire Burning-heal observed (40→65 cap, no attach). Water/ColdSpirit hit
procs restored to the full `RPD.PseudoBlobs.Freezing:affect(enemyPos)`
(Freezing was already @LuaInterface and bound as PseudoBlobs.Freezing):
duration-carrying Frost + fire put out + HEAP FREEZE at the victim cell —
live-verified: MysteryMeat heap → FrozenCarpaccio, potion shattered
(Heap.freeze: potions shatter, mimics wake chilled). The Frost itself still
shatters to the same hit's damage (Frost.charGotDamage) — accepted.
Bonus latent bugs found by the proc hunt: `RPD.Sfx.DeathStroke.hit(enemy)`
(dot-call on a static → ch=null NPE) had been silently aborting BOTH
knights' attackProcs since batch 5 — colon-call fixed, double damage
observed; `Stun` was missing from the commonClasses Buffs table
(RPD.Buffs.Stun was nil). get_items now reports item kinds (the bundle
serialization lacks identity).

Verified live (batch 6): exact stat parity on all five (hp 8/12/15/85/210,
str 10/10/10/16/13, Crab speed 2); 4 resurrect rises in 8 non-burning
kills, 0 in 6 burning kills; resurrected zombie persists through
save/reload; ratter aura flees both Rat and Albino (Terror observed,
batch-3 parity gap — old java Albino inherited canAttack from Rat —
restored); every switch branch exercised by real `die()` calls;
save round-trip stores `entityKind`+`CustomMob` and restores exact
hp/str/state (even HORRIFIED). Full CI python suite green on the new
headless jar: blood_transfusion 6/6, doctor_spells 7/7 (drives the
plague-doctor hide quest through the hoist), level_navigation 9/9,
all_spells 38/38, alchemy 42/42. Debug tooling: `char_status` gained
`buffs` + hero support.

## Step C — engine work that unblocks the rest

(SHIPPED 2026-09-13 — see the sixth batch above. Kept for rationale.)

**Quest statics in `die()` (the only real blocker left).** Rat/Gnoll/Crab
call `Ghost/ScarecrowNPC/PlagueDoctorNPC Quest.process(pos)`, Golem/Monk
call `Imp.Quest.process(mob)`. The lua `quest` library is a separate
storage-based mod-quest system, not wired to these java processors. Fix:
hoist the processors out of per-mob `die()` into the central death path,
kind-gated at the call site (they self-gate on quest state already);
data-defined mobs then get quest behavior for free through
`mob.lua onDie → quest.mobDied`.

**`canAttack`/`attack` hooks are NOT needed** (decided 2026-09-11 after
reading the dispatch): `Char.act()` calls `getScript().runOptional("onAct")`
and discards the result — lua `act` is a pre-AI policy hook, not a turn
replacement. Recipes that make explicit hooks unnecessary:
- plain ranged: `attackRange` json key already drives
  `CustomMob.canAttack` (distance + ballistica) — covers Warlock, Shaman,
  Tengu base attack, Eye; extras go into `zapProc`/`defenceProc`.
- side-effect gates: `act` sets the AI state, java act executes — Rat's
  ratter-aura flee becomes "enemy has RATTER_AURA → set Fleeing + Terror".
- kiting (Scorpio): `act` sets Fleeing/Hunting by distance.
- bosses (Goo pump, King pedestals, Tengu jumps) stay java longest;
  a state-driven `attackRange` write from lua may or may not work
  (untested luaj field write) — revisit if/when they migrate.
Invariant: never spend time inside the lua `act` hook — java act owns the
clock and the debug double-spend check flags violations.

## Save mechanics (why this works)

- Today each mob is stored in the level bundle as a nested `Bundlable` with
  `__className` = fully-qualified java class name; `Bundle.get()` does
  `Class.forName` → `newInstance()` → `restoreFromBundle()`. If the class is
  missing, the mob is **silently skipped** (logged, save loads, mob gone) —
  the data-loss risk this procedure eliminates.
- The entity kind of a java mob is `getClass().getSimpleName()` — never
  persisted. `MobFactory` registers every java mob under its simple name and
  every json def under its file name; `mobByName(kind)` returns the java
  class if registered, else `new CustomMob(kind)` (loads
  `mobsDesc/<Kind>.json` + `scriptFile`). So `kind` alone is sufficient to
  construct any mob, java or data.
- Deriving the kind from a legacy FQN is faithful: strip the package
  (substring after the last `.`), then after any `$` for nested classes
  (`...mobs.King$Undead` → `Undead`). The result is exactly the factory key
  by construction.
- Restore chain (`Char.restoreFromBundle`): `fillMobStats(true)` re-reads
  `mobsDesc/<Kind>.json` and re-attaches `scriptFile`; then hp/ht/lvl/fraction
  and buffs are applied from the bundle; then lua `loadData` and `fillStats`
  run. The lua script binds lazily by kind (`scripts/mobs/<Kind>`, Dummy
  fallback). Lua state round-trips via `LUA_DATA` (`saveData`/`loadData`,
  serpent-serialized `self.data`).
- Mob restore sites in saves: `Level` `MOBS` collection and `Dungeon` `PETS`
  collection. Nothing else deserializes `Mob` instances.

## Step A — kind-based save resolution (one-time engine work)

**Implemented 2026-09-11** (tested with Bat/Worm/Kobold, see Step B examples):

- `Bundlable` gained default `getEntityKind()`/`getEntitySystem()` (null);
  `Char`→"mob", `Item`→"item", `Buff`→"buff", `LevelObject`→"levelObject".
  `Bundle.put(Bundlable)`/`put(key, Collection)` write both tags next to
  `__className` (shared `bundleFor` helper).
- `Bundle.get()` resolution order: tagged kind → system's resolver;
  else derived kind (FQN tail) through the resolvers in fixed priority
  mob→item→buff→levelObject; else the untouched `Class.forName` fallback.
  Resolvers live in `Bundle.registerEntityResolver`, filled by a `Dungeon`
  static block (`MobFactory::tryByName` etc.).
- Strict gates added: `MobFactory.tryByName` (hasMob), `ItemFactory.tryByName`
  + `hasItem` (java registration | `scripts/items/<kind>.lua` | Carcass prefix
  — never the CustomItem/Gold tail), `BuffFactory.tryByName`
  (hasBuffForName), `LevelObjectsFactory.tryByName` (isValidObjectClass).
- A5: `PdAnnotationProcessor` now emits the current field value as the
  implicit unpack default (`bundle.optString("mobClass", typedArg.mobClass)`)
  — factory-pinned identity fields survive legacy bundles.
- Ordering fix found by the test: `Dungeon.loadGame` restored PETS *before*
  `Potion/Wand/Scroll/Ring.restore`, so any pet whose loot def builds a
  potion crashed the restore (java Kobold was unrecoverable this way:
  `new PotionOfFrost()` in its ctor → `Potion.handler` null NPE). Handlers
  now restore before pets. Related: `Pickaxe` identified bats by
  `instanceof Bat` — now `getEntityKind().equals("Bat")` so the quest works
  with the data-defined mob.

A1. Write two fields next to `__className`: `entityKind` (= `getEntityKind()`)
    and `entitySystem` (`"mob"`, `"item"`, `"buff"`, `"levelObject"`, …).
    The system tag keeps categories from colliding — the same kind string
    may exist in several systems. Implementation: default methods
    `getEntityKind()`/`getEntitySystem()` on `Bundlable` (null default),
    overridden by the base classes; `Bundle.put(Bundlable)` and
    `put(key, Collection)` write both. Char covers mobs (its `entityKind`
    already exists via `Actor`); Item, Buff, LevelObject, Blob, Heap
    already have `getEntityKind()` — they only need the system constant.

A2. Resolution with fallback, dispatching on the system tag. Bundle gains a
    registry `Map<String, Function<String,Bundlable>>` filled at game boot
    (`"mob" → MobFactory::tryByName`, `"item" → ItemFactory::tryByName`,
    `"buff" → BuffFactory::tryByName`, `"levelObject" → …`). Element
    resolution order:

    1. `entitySystem`+`entityKind` present → look up the system's factory;
       recognized kind → instance. Direct `bundle.get(key)` sites (Mob
       loot, Bones) resolve the same way — no per-site resolver threading.
    2. else derive kind from legacy `__className` (strip package, strip
       `$`-tail) → same factory — but only accept resolutions backed by a
       java registration or an existing data def (see A3 gate); otherwise
       fall through.
    3. fallback: today's exact `Class.forName(__className)` path — keeps
       heroes, blobs, levels, scripted actors, journal records and any
       unregistered class working unchanged.

    After construction (either path), run the same
    `BundleHelper.UnPack` + `restoreFromBundle` sequence as today.

A3. Non-throwing factory entries with a strict gate. The resolver must
    return null (→ FQN fallback), never guess:

    - `MobFactory.tryByName(kind)`: null unless `hasMob(kind)`
      (`mobByName` throws on unknown; and a no-def `CustomMob(kind)` must
      never be constructed from a bare kind). Mind the challenge filters
      inside `hasMob` — a filtered kind (e.g. `ArmoredStatue` under
      No armor) returning null is fine, the FQN fallback preserves today's
      behavior.
    - `ItemFactory.tryByName(kind)`: same shape. **Do not route the
      resolver through `itemByName` unguarded** — its tail falls back to
      `CustomItem(kind)` and, on failure, to Gold, silently replacing any
      unrecognized item. Gate: java registration, `scripts/items/<kind>.lua`
      existing, or the `Carcass of <Mob>` prefix. Add `ItemFactory.hasItem`.
    - `BuffFactory`: `getBuffByName` exists but its tail yields
      `CustomBuff`/`DummyBuff` — gate with `hasBuffForName`.
    - `LevelObjectsFactory.objectByName` — gate with its registration
      check.

    The gate makes legacy (no `entityKind`) bundles safe: a derived kind
    resolves only into a java class or a real data def — never into a
    def-less CustomMob or the Gold tail. Explicit `entityKind` (new saves)
    may use the full factory including composite kinds like
    `Carcass of Rat`.

A4. Call sites. With the system tag dispatching inside `Bundle`, no site
    changes are required — collections (`Level` MOBS/OBJECTS/BLOBS/HEAPS,
    `Dungeon` PETS, `Char` BUFFS, `Heap`/`Bag` ITEMS) and direct gets
    (Mob LOOT, Bones ITEM) all flow through `Bundle.get`. Mobs: `Level`
    MOBS + `Dungeon` PETS; items: Heap, Bag, Mob LOOT, Bones.

A5. Processor fix — required before any java class is deleted. Generated
    `BundleHelper.UnPack` restores `@Packable` fields with a hardcoded
    default: `mobClass = bundle.optString("mobClass", "Unknown")`. A legacy
    java-mob bundle routed through the factory has no `mobClass` field, so
    the kind pinned by `new CustomMob(kind)` would be clobbered to
    `"Unknown"`. Fix in `PdAnnotationProcessor.generateDirectUnpackCode`:
    when no explicit `defaultValue` is set, generate the **current field
    value** as the default (`bundle.optString($S, typedArg.$L)`). For a
    freshly constructed object that is identical to today's behavior; for
    factory-pinned identity fields it preserves them. Regenerates
    automatically on compile.

Why old saves need no conversion: a pre-`entityKind` save stores `...mobs.Rat`;
derived kind `Rat` → factory. If `Rat` is still registered → same java mob
as before, byte-identical behavior. If `Rat` was already migrated →
`CustomMob("Rat")` → json stats + lua behavior. If the derivation misses
(unregistered kind), the FQN fallback keeps the old behavior. Downgrade
compat: old app versions ignore the extra fields and read the
FQN as before.

## Saved-entity systems inventory

Every Bundlable category that reaches a save, and how it resolves:

| System (tag)     | Factory                      | Restore sites                          | Notes |
|------------------|------------------------------|----------------------------------------|-------|
| `mob`            | MobFactory                   | Level MOBS, Dungeon PETS               | target of this doc |
| `item`           | ItemFactory                  | Heap ITEMS, Bag ITEMS, Mob LOOT, Bones | Gold tail must be gated (A3) |
| `buff`           | BuffFactory (exists)         | Char BUFFS                             | java + `scripts/buffs/*.lua` customs; tail yields CustomBuff/DummyBuff — gate |
| `levelObject`    | LevelObjectsFactory (exists) | Level OBJECTS                          | deco, signs, barrels, plants, trap objects |
| `blob`           | none yet                     | Level BLOBS                            | few classes, engine-ish; FQN fallback until data-fied |
| `heap`           | none needed                  | Level HEAPS                            | single concrete class |
| script actors    | none needed                  | Level SCRIPTS                          | ScriptedActor carries its script id in-data already |
| journal records  | none needed                  | JOURNAL/RECORDS/LOGBOOK                | engine data, not gameplay entities |
| `level` / hero   | none needed                  | direct gets                            | single classes, stay java |

Traps exist twice: terrain triggers (`ITrigger` classes, not bundled) and
`LevelObject` trap objects (bundled, covered by the factory above).

## Coverage audit (2026-09-10; refreshed 2026-09-15, then 2026-11-26 after items/spells/seeds)

Transitive closure over all `Mob`/`Item` descendants in
`RemixedDungeon/src/main/java`, checked against factory registrations and
data-def scans (`mobsDesc/*.json`, `scripts/items/*.lua`):

- Mobs: every concrete descendant is reachable by kind, and since batches
  12-17 + the boss tier ALL of them are data-defined — zero java mob
  classes remain except **ServiceManNPC** (ads machinery, stays per
  ruling, rides a json profile). Framework bases (`Mob`, `CustomMob`
  folded into it) and AI-state classes (`Hunting`, `Fleeing`, …) are
  engine, not entities.
- Items: every per-item kind is data since batches 1-5 + the spells batch
  (f643bf706) + the seeds batch (c23a60ed8, `Seed` framework). What
  remains java is by design: kind FRAMEWORK bases (`Food`, `Potion`,
  `Scroll`, `Ring`, `Wand`, `Key`, `Bag`, `MeleeWeapon`, `KindOfBow`,
  `MissileWeapon`, `Arrow`, `Armor`, `ClassArmor`, `Seed`, …), batch-4/5
  carve-outs (`Codex`, `SpellBook`, `BlackSkull(OfMastery)`, `Pickaxe`,
  `Carcass` composite kind, `ChaosStaff`), `Gold`, `MasteryItem` (static
  helper behind WndChooseWay), `DummyItem`/`UnknownItem`,
  `ItemStatusHandler` kinds, plus accessories (not entities; glyphs and
  weapon enchants have a conversion design — see the Glyphs & weapon
  enchantments batch section below).
- Remaining entity backlog: **blobs** (17 files, deferred by Mike —
  string-key map + ScriptBlob sketch further below) and **10 item-coupled
  buffs** still registered in `BuffFactory` (Viscosity.DeferedDamage —
  moves with the glyphs batch, Hunger — O(1)/tick, re-examinable under the
  cost rule, Necrotism, RageBuff, the mechanics/Moongrace buff, + the 5
  batch-4e quest/ring auras OneWayLove/OneWayCursedLove/RatterAura/
  HeartOfDarkness/RatKingAura). Cheap item carve-outs (Pickaxe, Carcass,
  ChaosStaff) are also portable; the window-coupled ones (Codex, SpellBook,
  BlackSkull(OfMastery)) stay until a window bridge exists. See the
  End-state classification section for the full accounting.
- No duplicate registrations, no simple-name collisions within mobs or
  items, no kind shared between the mob and item factories. No entities in
  other modules.

## Step B — migrate one mob

Java rule (2026-09-11): java code referencing an entity kind uses the named
constant in its factory class (`MobFactory.BAT`, `ItemFactory.GOLD`,
`LevelObjectsFactory.PEDESTAL`, `BuffFactory.POISON`) — never a magic
string. Add the constant if it doesn't exist yet; the literal lives only at
the constant definition.

B0. **Survey**: all java construction sites (`new Rat(`, `Rat.class`, nested
    classes like `King.Undead`, `WandOfFlock.Sheep` constructed by engine
    code — switch them to `MobFactory.mobByName(kind)`). Check for an
    existing partial `mobsDesc/<Kind>.json` (java `fillMobStats` reads it)
    and `scripts/mobs/<Kind>.lua` (binds by kind even for java mobs).

B1. **Author the json def** `mobsDesc/<Kind>.json` — explicit authored
    stats, no derived heuristics:

```json
{
  "name": "Rat_Name", "name_objective": "Rat_Name_Objective",
  "description": "Rat_Desc", "gender": "Rat_Gender",
  "attackSkill": 8, "defenseSkill": 3,
  "dmgMin": 1, "dmgMax": 3, "dr": 0,
  "ht": 8, "exp": 2, "maxLvl": 4, "str": 10,
  "baseSpeed": 1, "attackDelay": 1, "attackRange": 1,
  "viewDistance": 3, "walkingType": "NORMAL",
  "spriteDesc": "spritesDesc/Rat.json",
  "scriptFile": "scripts/mobs/Rat",
  "lootChance": 0.125, "loot": "MeatRation",
  "canBePet": true, "friendly": false, "flying": false,
  "fraction": "DUNGEON"
}
```

    `spriteDesc`/string ids are optional if conventional locations exist.
    `fraction`, `canBePet`, `friendly`, `immortal`, `movable` are re-read
    from json on every load, even for old saves — json is authoritative.

B2. **Move behavior to lua** `scripts/mobs/<Kind>.lua`:

```lua
local RPD = require "scripts/lib/commonClasses"
local mob = require "scripts/lib/mob"

return mob.init{
    stats = function(mob) end,           -- runs on ctor AND every load; keep idempotent
    attackProc = function(mob, enemy, dmg) return dmg end,
    defenceProc = function(mob, enemy, dmg) return dmg end,
    act = function(mob) return true end,
    move = function(mob, cell) return true end,
    die = function(mob, cause) return false end,
    spawn = function(mob, level) end,
    interact = function(mob, chr) end,
    zapProc = function(mob, enemy, dmg) return dmg end,  -- IZapper mobs
    zapMiss = function(mob, enemy) end,
    selectCell = function(mob) end,
    actions = function(mob, hero) return {} end,
    execute = function(mob, hero, action) end,
    priceForSell = function(mob, item) return 0 end,
    priceForBuy = function(mob, item) return 0 end,
}
```

    Each callback replaces the corresponding java override (`attackProc` →
    `Mob.attackProc`, etc.); the engine dispatches into the script from
    `Mob`/`Char` hook points, the `mob` library bridges names.

    **State rules — save compat of this step:**

    - Only `self.data` survives saving (serpent-serialized into
      `LUA_DATA`). Upvalues and non-packed java fields are lost on load.
    - `stats` runs on construction **and on every restore**. It must be
      idempotent and deterministic: never roll random stats there without
      persisting the roll in `self.data` — an elite variant would silently
      re-roll on every load.

B3. **Delete the java class and its `registerMobClass` entry.** No shell,
    no alias, no save-code: Step A routes every save version to
    `CustomMob(kind)`. Keep the kind string and class simple name stable
    forever — they are the save and mod identity. Until the class is
    actually deleted, an incremental variant is fine: keep the class, add
    json+lua, move methods over one by one (script binds by kind and the
    engine calls its hooks).

## Debug harness notes (desktop, 2026-09-11)

- Launch from a scratch rundir (saves stay out of the repo; saves land in
  `./saves` relative to cwd):

  ```
  cd rundir && java --add-opens java.base/java.util=ALL-UNNAMED \
    -cp "<repo>/RemixedDungeon/src/main/assets:$(cat /tmp/rpd-desktop-cp.txt)" \
    com.nyrds.pixeldungeon.desktop.DesktopLauncher --webserver --windowed --nosound
  ```

  (`/tmp/rpd-desktop-cp.txt` = runtime classpath saved from a gradle run;
  the assets dir goes on the cp so gdx internal lookups find fonts.)
- `--webserver` flag is REQUIRED for the :8080 debug API.
- Overlay for mod-file lookups: symlink game assets + desktop `d_assets/`
  + `l10ns/` + repo-root `scripts/` into `<rundir>/mods/Remixed/` — dev
  builds resolve user data relative to the CWD (snap/appimage builds use
  ~/.local/share). The repo's `data/mods/Remixed` and `mods/Remixed`
  symlinks are TRACKED and dangling — never repurpose them.
- `preferences.hjson` `fps_limit` is an INDEX into {30,60,120}, not a value.
- Useful endpoints: `/debug/start_game`, `/debug/create_mob?type=X&x=&y=`,
  `/debug/wait_ticks?ticks=n` (runs real hero turns), `/debug/get_mobs`,
  `/debug/get_hero_info`, `/debug/get_recent_logs`, `/debug/change_level?level=n`,
  `/debug/char_status?id=`. verify batch:
  stats parity via get_mobs (HP/HT/baseStr), attack behavior via
  wait_ticks + hero HP/buffs, kamikaze via get_recent_logs + mob removal.

## Lua-side interface (short)

`scripts/lib/mob.lua` bridges `mob.init{...}` callbacks to `Char` dispatch
points. Only `self.data` survives saving (serpent → `LUA_DATA`);
`stats` runs on construction AND every restore — keep it idempotent,
persist randoms into `self.data`.

| Callback | Dispatch / notes |
|---|---|
| `stats(mob)` | ctor + every restore (after bundle stats) |
| `act(mob) → bool` | pre-AI policy: return value discarded, java AI still runs; never spend time here |
| `desc(mob) → string\|nil` | Char.getDescription script hook; nil/empty = json classDesc answers |
| `destroy(mob)` | from Char.destroy (journal cleanup etc.), no return |
| `attackProc(mob, enemy, dmg) → dmg` | fires only on a hit |
| `defenceProc(mob, enemy, dmg) → dmg` | |
| `damage(mob, dmg, src)` | after taking damage |
| `die(mob, cause) → bool` | then `quest.mobDied` + onDie callbacks run |
| `move(mob, cell) → bool` | |
| `spawn(mob, level)` | on level entry |
| `interact(mob, chr)` | return not false = handled |
| `zapProc(mob, enemy, dmg) → dmg` / `zapMiss(mob, enemy)` | ranged attacks |
| `actions(mob, hero)` / `execute(mob, hero, action)` / `selectCell(mob)` | custom actions |
| `priceForSell/priceForBuy(mob, item)`, `buyMode/sellMode` | shopkeepers |

Engine-script idioms in use (`scripts/mobs/`): `RPD.affectBuff(chr,"Kind",dur)`
· `RPD.permanentBuff(chr, RPD.Buffs.X)` (permanent buffs in `stats`)
· `RPD.removeBuff` · `RPD.setAi(me,"Hunting"/"Fleeing"/"Wandering")` —
the act-policy kite (ShamanElder.lua) · `RPD.item("Gold",n)` +
`RPD.Dungeon.level:drop(item,pos)` (Mimic) · `self:loot(item)` theft
(ScriptedThief) · `self:immunities():add(...)` (NatureAura) ·
`RPD.MobFactory:mobByName(kind)` + `level:spawnMob(mob)` (BeeSpawner) ·
hero check: `enemy:getEntityKind() == "Hero"`. Item/Level methods are
callable from engine scripts (the `@LuaInterface` gate binds mod scripts).

Twelfth batch 2026-09-14 (spawner/summoner tier + guts): engine surface first —
`Actor`-time spawners port as act-hook tick counters (java `postpone(n)`
delays the mob's own turn; the lua `act` hook cannot spend, so
`data.ticks` counting acts reproduces the same wall clock — Sleeping-state
acts come slower than 1/tick, so effective delays stretch ~1.5x). New
json key `"pacified"` on CustomMob (fillMobStats optBoolean; gates
canAttack like the java field — SuspiciousRat/JarOfSouls need it). New
`@LuaInterface`: `Char.playAttack(int)`, `Mob.remove()` (the quiet
self-removal: Char.die without Mob.die drops/carcass), `CharSprite.zap(int)`,
`Plant` class + both `effect` overloads, `MobSpawner` class +
`spawnRandomMob` (bound as `RPD.MobSpawner`; statics via COLON call).
`LevelObjectsFactory` was bound in commonClasses but never EXPORTED in the
RPD table — added (`RPD.LevelObjectsFactory`; a sandboxed script got nil
+ "attempt to index nil with key 'objectByName'"). commonClasses also
exports `MobSpawner` now. Construction sites switched: `Ghost.Quest.process`
FetidRat → factory (new constant FETID_RAT; inner class deleted), 
`SpiderSpawner.spawnEgg/spawnNest` → factory (SPIDER_EGG, SPIDER_NEST),
`MobSpawner.spawnJarOfSouls` → factory (JAR_OF_SOULS). YogsBrain→Nightmare
and SpiderQueen→SpiderEgg already spawned by string kind — no change needed.
Deleted java: Nightmare, SuspiciousRat, SpiderEgg, SpiderNest,
SpiderExploding, JarOfSouls, Ghost$FetidRat.

Migrated: **`Nightmare`** (json + lua attackProc 1/10 Roots 3 / 1/10
`Stun:duration` — real durations per the as-intended pass; `act` forces
Hunting every tick), **`SuspiciousRat`** (pacified json + `act`:
first enemySeen tick shows the twitch status (Goo_StaInfo1) + sprite zap,
4 enemy-seen acts later spawns PSEUDO_RAT at own cell + snd_cursed +
self-die; java spent 4 ticks at once — counter is same wall clock),
**`FetidRat`** (json RatSkull loot 1.0 + Paralysis immunity + Wandering;
defenceProc re-seeds ParalyticGas 20 under itself — the 20-volume gas is
as weak as java's), **`SpiderEgg`** (movable:false + Sleeping; act
counter 20 → `RPD.MobSpawner:spawnRandomMob(level,pos,25)`, self:remove()
on success — remove = quiet vanish, NO loot drop, unlike die; 20%
treasury SEED roll in stats per the Skeleton pattern), **`SpiderNest`**
(same counter 20, limit 20, never removes; PotionOfHealing loot via json),
**`SpiderExploding`** (kamikaze: attackProc rolls its plant INTO data in
stats (java rolled a MultiKindMob kind per instance; kind is visually
inert per batch 11), `LevelObjectsFactory:objectByName(plant):effect(
enemyPos, enemy, self)` + self:die — Earthroot Armor buff observed on a
zapped hero), **`JarOfSouls`** (undead + pacified + hasBodyParts:false +
movable:false; act: while enemySeen, every 15th act playAttack +
limitless `spawnRandomMob` (limit -1) — java postponed 15, same pacing).

Batch 12 lessons:
- **Sleeping mobs wake only probabilistically** — Sleeping.act
  chooseEnemy rolls `Random.Int((dist + stealth)/attention)==0`
  (attention 0.5 base) and needs the shared `level.fieldOfView` to see
  the hero; wake-by-damage (seekRevenge) is the reliable staged path.
- **`level.fieldOfView` is ONE shared array, overwritten by every
  acting char** — a script reading it is only correct during its own
  mob's act (AI-driven zap), never from an out-of-turn call.
- **`test_damage` bypasses defenceProc** (raw `Char.damage`) — defenceProc
  hooks need a real attack (`force_attack`/`force_zap`) to fire.
- Spot a script that never attached vs one whose hook never fired via
  `luaData` writes: no stats-time writes = indistinguishable.

New permanent debug endpoints: `/debug/mob_brain?id=` (state, enemy
id/kind/pos, enemySeen, canAttack, ballistica trace with per-cell
passable/losBlock/char), `/debug/force_zap?attacker=&target=` (drives the
real `Mob.zap` chain — onZap hook, zapHit, zapProc — without AI
scheduling; note the FOV array is stale in that context).

Leftovers closed this session (batches 10-11 tails):
- **SpiderMind ally-buff zap observed end-to-end**: AI-driven zap at a
  pet Statue (MindVision on the SM to force the wake; clean 2-cell line
  on the sewer floor) → zapProc prolonged Blessed/Armor on the friendly
  rat in FOV. The FOV check reads the SM's own array during its act —
  correct as shipped.
- **Air gust push observed**: hero pushed one cell away from an
  AI-zapping AirElemental (no other mover). WindGust by design pushes
  only chars BETWEEN caster and aim cell, never the aim cell itself —
  the original java zapProc cast identically, so the port is faithful.
- **Water heal observed**: damaged pet WaterElemental on a water tile
  healed +1/turn (exp-scaled, regen-capped).

Verification (batch 12): stat parity exact on all seven (80/17/26/24,
140/17/25/25, 15/10/12/5, 2/10/1/1, 10/10/1/2, 5/11/125/1, 70/17/1/5 —
hp/str/atk/def, dmg ranges + states matching the java ctors incl.
Wandering FetidRat + JarOfSouls and Sleeping eggs/nest/rat); egg hatched
a bestiary rat and removed itself, nest spawned and stayed, JarOfSouls
spawned on its 15-tick gate, SuspiciousRat twitched then became a
PseudoRat (320 ht), SpiderExploding burst on its hero hit leaving the
Earthroot Armor buff, Nightmare landed Roots on a pet golem, FetidRat
defenceProc probe fired; save round-trip preserved damaged hp, positions,
states and LUA_DATA (ticks counters, plant roll) with zero `skip:` lines.
CI python suite green on the new headless jar: blood 6/6, navigation,
doctor 7/7, all_spells 38/38, alchemy 42/42.

Thirteenth+fourteenth batch 2026-09-15 (statues complete — the sprite
delta; Mike scoped the first push to the base statue, the two variants
followed same day once the pattern proved out): **`Statue`,
`ArmoredStatue`, `GoldenStatue`** — all three kinds data, all three java
classes DELETED. Kind went data by dropping the `registerMobClass` lines
(kinds "Statue"/"ArmoredStatue"/"GoldenStatue" resolve to CustomMob, old
saves restore via the FQN-tail route like every other batch).

Engine surface (all reusable, statue-motivated):
- json `heroSprite: true` on CustomMob → `newSprite()` builds
  `HeroSpriteDef.createHeroSpriteDef(item)` — the statue look is
  hero-layers (`hero_modern/body|head/statue.png`) carrying the equipped
  weapon (or armor, weapon slot checked first). No `spriteDesc` needed;
  the legacy `spritesDesc/Statue.json` remains as super's fallback.
- json `persistOnReset: true` → CustomMob.reset returns true (java
  Statue.reset survived Level.reset; default mobs are removed).
- script hook `description` (bridge → user `desc(mob)`) consulted at the
  TOP of `Char.getDescription`; nil/empty falls through to the json
  classDesc path — statues describe their rolled weapon, and pre-empt the
  level suffix exactly like the java override did.
- script hook `onDestroy` (bridge → user `destroy(mob)`) from
  `Char.destroy` — journal-record cleanup on removal.
- `ItemUtils.statueWeaponCandidate` / `enchantStatueWeapon` /
  `statueArmorCandidate` / `inscribeStatueArmor` @LuaInterface statics:
  the lua side has NO instanceof (this luaj fork has no
  `luajava.instanceof`), and the java grant filters are pure class logic
  (weapon: EquipableItem + goodForMelee + usableAsWeapon + !MissileWeapon
  + level>=0, enchant only MeleeWeapon; armor: EquipableItem +
  usableAsArmor + level>=0, inscribe only classed Armor). commonClasses
  exports `RPD.Slot` (Belongings$Slot enum for `setItemForSlot`).
- debug: `/debug/journal` (records+depth), `/debug/char_desc?id=`.

Statue.lua: depth-scaled stats re-derived in `stats` each load
(def/atk 4+depth, dmg depth/4+1..depth, ht 15+5*depth — json holds the
depth-1 fallbacks; `data.born` gates the fresh-spawn full heal so a
restore never re-heals: ctor-time fillStats runs BEFORE the bundle
overwrites hp anyway, the guard is refactor insurance); gear grant is
the one-shot `gearGranted` in data (slot already filled → pre-migration
save, mark and skip); `act` journals on visibility (`!isPet()` +
`CharUtils:isVisible`), `destroy` un-journals; `desc` =
`RPD.format("Statue_Desc", item:name())`, naked → plain `name()`.
ArmoredStatue.lua: def 4+2*depth, atk (9+depth)*2 − lvl() (java
overrode attackSkill flat; base attack gains +lvl, the compensation
keeps the effective roll identical), dmg 4-8 static in json, armor roll
into the ARMOR slot (sprite flag takes weapon-else-armor). GoldenStatue
.lua: base-statue formulas, weapon always GoldenSword +4 via
`RPD.ItemFactory:itemByName` (no roll), STR never gear-derived (java
parity). One deliberate delta: golden honors `gearGranted` — java
re-granted a fresh +4 sword whenever the slot emptied, the same
endless-refill farm the one-shot flag killed on the enslaved statue.

Verified live (desktop, town depth 0 + sewer depths 1-2 + save round):
base stats exact per formulas, three rolls granted 3 different weapons
(str 14/16/20), armored: hp/ht 20 def 6 atk-base 19 (=20−lvl) dmg 4-8
str 12 with ClothArmor slot + RU desc, golden: GoldenSword in slot,
stats/str 10 per java; journal add on sight and drop on kill (per-depth
records), sprite rendering weapon layers, damaged hp 15/20 + state +
LUA_DATA across go_to_level/reload_game, zero skip lines, hero/rat descs
untouched. CI: alchemy 42/42, all_spells 38/38, doctor 7/7, blood 6/6.
Not exercised organically: a random STATUE special room (painter calls
the proven `MobFactory.mobByName`; sweep of depths 3-7 rolled none).

Fifteenth batch 2026-09-15 (Yog's flesh + ice guardian; the "NPC design
pass" stays queued behind Mike's call — these five needed no design
decisions): **`Larva`, `YogsHeart`, `YogsTeeth`, `YogsBrain`,
`IceGuardian`** — all five kinds data, all five java classes DELETED.
`IceGuardianCore` deliberately STAYS java: it is a `Boss` subclass and
its die-flow (battleMusic from classDef, `GameScene.bossSlain()`,
`level().unseal()`, `Badges.validateBossSlain`) is not lua-reachable —
that is the boss-flow story for a later batch. Its `instanceof
IceGuardian` switch is now a `getEntityKind().equals(ICE_GUARDIAN)` kind
check, and `IceCavesBossLevel` builds the guard via
`MobFactory.mobByName(MobFactory.ICE_GUARDIAN)` (new constant).

Engine surface (all reusable):
- `Level.getMobs()` @LuaInterface — the level mob list as a LuaTable
  (mirrors `getLevelObjects`); enables beckon-all loops, kind scans and
  "pick a random mob" logic in scripts.
- @LuaInterface on `Char.damage(int,NamedEntityKind)` (IceGuardian feeds
  its core), `Mob.beckon(int)` (Yog damage hooks), and
  `CharUtils.spawnOnNextCell` (Heart/Brain summoners — java YogsEye still
  uses it unchanged).
- `Char.die(cause)` was already @LuaInterface — Larva self-destructs with
  `self:die(self)` inside `act`, which runs at the top of `Char.act`
  (before buffs), exactly where the java override did its work.
- `Mob.resurrect()` spawns a fresh CustomMob of the same kind (FQN-free),
  so the IceGuardian rebuild trick ports with no new plumbing.

Gotcha worth remembering: do NOT eagerly `bindClass` item classes whose
static init CONSTRUCTS an item (e.g. `PotionOfHealing` builds
`pseudoPotion` in clinit) — `commonClasses.lua` is required at boot via
`LuaEngine.<clinit>` (Dungeon.reset → TitleScene), before the item
status handlers exist; the eager bind NPE'd the title screen. The
heal-and-cleanse flow is inlined in YogsHeart.lua instead
(`other:heal(ht*0.2, self)` + four `detachBuff`). Devour (safe clinit)
is bound as `RPD.Devour`.

Script notes: YogsBrain is the Scorpio kite shape verbatim
(canDoOnlyRangedAttack HUNTING↔FLEEING flip + lightningProc in zapProc,
return 0 = no base zap damage; attackRange authored 8 like Shaman/Warlock
— java had no cap); its damage hook spawns "Nightmare" via
spawnOnNextCell (Nightmare already data). YogsTeeth rolls the three
independent procs (drain via `heal(dmg, self)`, `Bleeding` affect+level,
Devour.hit + snd_bite + ×2). Heart's defenceProc spawns "Larva" the same
way. Larva: `stats` floors lvl at 1 (java ctor `lvl(1)`, guard so
earnExp-levelled larvae — fresh or pre-migration — keep their level),
`spawn` sets Hunting (java ctor state; the only batch kind needing an
initial state), `act` bursts into {Scorpio, Worm, Eye, Scorpio} at its
own cell when lvl>=2 (mob leveling makes that live; the java
sprite-emitter curse burst is done as a `CellEmitter:center` burst —
same particles, cell-anchored).

Verified live (desktop, town + sewer depth 1): all five stat parity
exact vs the java ctors (120/17/30/20/25-30, 450/18/26/40/35-45,
350/18/46/44/50-80, 350/18/31/30/15-25, 70/14/31/30/10-15 speed 0.7 +
FrozenCarpaccio loot), Larva HUNTING at spawn; level_up probe → burst
(Larva gone, HUNTING Scorpio imago at its cell); guardian death → core
took exactly 150 → two fresh guardians (and core's own death removes
them); teeth→core hit dealt 90 (> the 80 max single hit = a bleed/devour
proc fired; drain masked by full hp); heart damage → every mob on the
level flipped WANDERING (beckon-all); wounded pet rat healed +1
(= floor(ht*0.2), pets have no natural regen); rat→heart real attack
spawned a Larva next to it; brain zap dealt exactly 18 (in 15-25,
no base damage), brain damage → Nightmare spawned; brain
HUNTING→FLEEING kite with real retreat moves. Save round-trip:
damaged larva (65/120), FLEEING brain, heart, nightmare all restored at
positions, zero skip lines. New permanent debug endpoint
`/debug/level_up?id=` (real `earnExp(1000)` — mob-leveling probe).
Suite harness (this session's find, bd bwi material): the alchemy suite
finishes 37/42 on every headless variant tried; the 5 fails are ALL
"No recipe found" for MOD-data recipes (trio→VileEssence, Zombie,
Brute). Root cause chain, fully diagnosed: (1) the headless launcher
runs UNMODDED unless `--mod=Remixed` is passed (server_command in
tests/http_api/headless_server.py now passes it, and the CI workflow
now builds the assets-bundled `headlessShadowJar` —
`RemixedDungeon-Headless.jar` — instead of the bare `shadowJar`, which
bundles no assets so the mod can't resolve); (2) with the mod active,
mod recipe registration still dies on headless because ANY Potion
instance construction NPEs (`Potion.handler` null) — the item status
handlers are only initialized by the scene/full-game init path the
headless build skips; core-json recipes load, the mod's lua/json recipe
set half-loads (4 recipes) and everything downstream cascades. The
desktop build inits handlers during normal boot, which is why it serves
all 105 recipes. Next bwi step = initialize item status handlers in the
headless boot (or make recipe validation lazy about item construction).
Also fixed en route: ServerManager.start() waits on check_server()
without a port-ownership check — any leftover game on :8080 hijacks the
suite (watch for instant READY). My diff touches no alchemy/recipe/mod
code; all five batch kinds were verified through the live debug API
instead.

Not exercised: organic IceCavesBossLevel pressHero spawn (the boss level
is unreachable from the town debug flow; the guard line compiles and
`mobByName(ICE_GUARDIAN)` is the proven create_mob path), YogsEye
stays java and its "Larva"/Yog-part strings keep resolving.

Next: batch 16 — NPC pass (design settled with Mike 2026-09-15).

Key research finding: the lua NPC toolkit ALREADY exists and is proven
in-game. `scripts/npc/` hosts lua NPC scripts bound via the `scriptFile`
json key (CustomMob loads them as instances): Bishop (2019, gold-for-bless
dialogs on `RPD.chooseOption`), PlagueDoctor (2024, five-stage quest chain
on `mob.restoreData/storeData` per-NPC state + `RPD.showQuestWindow` +
`chr:checkItem`/`collectAnimated`), plus Bard/Barman/Innkeeper/Inquirer/
ItemSelectorExample/QuestGiverDemo. Also present: `itemSelector.selectItem`
+ `RPD.BackpackMode` (backpack picking), `scripts/lib/quest` (kill-tracking
quest state: `quest.give(name,chr,{kills={...}})`; `Char.die` runs `onDie`
on the dying mob and lib/mob.lua routes it into `quest.mobDied`), and the
`RPD.Journal` binding. The NPC json profile mostly exists too —
friendly/movable/immortal/fraction/aiState/baseSpeed:0 — see
mobsDesc/BishopNPC.json.

The in-game town is `town_2` → `levelsDesc/Town_2021_03.json` (Dungeon.json
graph), which places the LUA `PlagueDoctor` kind. Mike confirmed: the lua
doctor IS the in-game doctor. Java `PlagueDoctorNPC` is placed only by the
legacy, graph-unreferenced `Town.json`; its class is dead weight except
`questCompleted()` (called from PlagueDoctor.lua's special reward — badge +
hat unlock) and Quest statics wired into Dungeon bundles and
`Mob.processQuestKills` (dead in game: `given` only ever set by the java
interact, which never runs).

Sixteenth batch, part 16a 2026-09-15 (npc profile + doctor decommission):
- CustomMob gained the `npc` json key: act() preamble from the old
  NPC base class (throw items off the cell, blink off level objects via
  getEmptyNonStairsCellNextTo — never onto stairs, face the hero),
  absolute beckon no-op, `add(Buff)` false, canBePet forced false.
  Verified live: restored doctor blocked Burning (non-npc doctor took
  it — contrast probe), blinked off a ToxicTrap spawned under it,
  makePet left it NEUTRAL/un-owned.
- `PlagueDoctorNPC.java` DELETED. The in-game doctor is the LUA
  `PlagueDoctor` kind (live graph town_2 → Town_2021_03.json); the java
  kind survived only in the graph-unreferenced legacy Town.json, whose
  placement now points at the lua kind too. questCompleted() (badge +
  hat unlock, called from PlagueDoctor.lua's special reward) moved to a
  @LuaInterface static on `PlagueDoctorMask`, bound in commonClasses as
  `RPD.PlagueDoctorMask`. Quest statics removed from Dungeon save/restore
  and the processQuestKills RAT branch (dead code: `given` was only ever
  set by the java interact). Old saves keep the "plaguedoctornpc" quest
  bundle node unread; legacy RatHide quest state is lost (accepted).
- New `mobsDesc/PlagueDoctorNPC.json` (bishop-shaped + npc:true,
  scriptFile → scripts/npc/PlagueDoctor) so old-save FQN-tail restores
  land on a working data NPC. Verified live: fixture save with a java
  PlagueDoctorNPC (spawned pre-deletion) restores as CustomMob, script
  binds, quest state auto-inits, /debug/interact (new permanent endpoint
  driving the real tap-a-mob Interact CharAction) opens the prologue and
  stores questInProgress/questVariant. PlagueDoctor.lua also got a
  questIndex nil-guard for restored NPCs and now calls
  RPD.PlagueDoctorMask:questCompleted().
- Rat-kill regression clean (RAT branch still feeds Scarecrow/Ghost
  quests); boot clean with the new commonClasses bind (two launches).

Sixteenth batch, part 16b 2026-09-15 (town crowd → data+lua, RatKing gates):

- 10 kinds migrated, 13 java classes + 3 windows deleted
  (~1100 lines): TownGuardNPC/TownsfolkNPC/TownsfolkSilentNPC/
  TownsfolkMovieNPC/LibrarianNPC (one random WndQuest phrase each —
  java `WndQuest(int...)` picks ONE phrase, so each lua keeps the id
  list and shows one via showQuestWindow), HealerNPC+WndPriest,
  FortuneTellerNPC+WndFortuneTeller, NecromancerNPC, Hedgehog, RatKing.
  Each kind: bishop-shaped mobsDesc/<Kind>.json (same kind name = level
  jsons needed NO edits; old saves restore by name) + scripts/npc/<Name>.lua.
- New CustomMob plumbing (the only java surface RatKing needed, per
  Mike ruling "damage/buff gate on RatKing.lua"): optional script vetoes
  `onAllowBuff(mob,buff)` (consulted for npc-profile mobs before the
  blanket buff-immunity return) and `onBlockDamage(mob,dmg,src)`
  (consulted before super.damage; true = hit fully consumed, no hp loss,
  no gotDamage — matches the old java RatKing.damage early-return).
  mob.lua got matching wrappers; the gate DECISIONS live in RatKing.lua
  (allowBuff = anger>=2, blockDamage = friendly hit sets anger=2).
- mob.onInteract now FORWARDS the script's return (nil = handled, for
  every legacy script; false declines → Char.interact falls through to
  attack). RatKing interact returns false once anger>=2, java parity.
- RatKing.json: NO friendly key (static friendly:true would pin
  friendly() forever and block the hostile flip) — NEUTRAL fraction
  gives the friendly behavior via super; anger flip does
  setFraction(DUNGEON) + setAi("Hunting") from lua. RPD.Fraction bound
  in commonClasses. carcassChance:0 explicit (data default is 0.5; the
  java NPC base had 0) + persistOnReset (java reset()=true).
- Healer: WndPriest math moved to `CharUtils.goldPrice(buyer,base)`
  (difficulty factor, Haggler x0.9 — exact int-cast parity), heal to
  `CharUtils.healPatient` (PotionOfHealing.heal + Hunger + the
  Brute->Gnoll-badge easter egg; potion classes stay unbound java-side,
  batch-15 clinit lesson). FortuneTeller: `CharUtils.identifyItem`
  (= ScrollOfIdentify.identify) + `countUnidentified`; pick via proven
  itemSelector.selectUnidentifiedItem; identify-all =
  belongings:identify() straight from lua. Dialogs = RPD.chooseOption
  with prices formatted into labels (Bishop pattern).
- Necromancer: PrisonLevel d7 spawn + exit-1 removal swapped to
  mobByName/getEntityKind (painter pattern); `introduced` via
  restoreData; SkeletonKey via collectAnimated. Hedgehog: HallsLevel
  d23 spawn (once-per-run static kept level-side) → mobByName; talk
  ladder + Pasty-on-4th + speed ramp via onSpeed, state in restoreData.
- InquirerNPC/SociologistNPC/BellaNPC DELETED entirely (Mike: "keep
  just sprites") — Pollfish husk, graph-dead 2018 survey downloader,
  unplaced kind. spritesDesc/*.json kept; WndSurvey deleted (sole
  consumer). Deleted kinds resolve to a harmless dummy (verified via
  create_mob — no crash), TownLibrary.json Sociologist entry stripped.
- New permanent /debug/lua_eval?code=<lua> (runs a chunk in engine
  globals on the game thread) — drove the dialog-handler math and the
  heal/identify flows without UI clicks.
- Verified live (desktop rig, --mod assets): town crowd spawns as data
  (HP/HT 1, PASSIVE, NEUTRAL), guard/librarian/necromancer/fortune/
  healer windows screenshot-verified, gold math 75g exact, heal
  8/20→20/20 with gold debit, identify 1→0, king wake/anger ladder →
  HUNTING+DUNGEON, 9-dmg hit blocked at anger ramp (HP stayed 30),
  Blessed blocked while friendly / attached when angry, crown heap on
  death, anger+awake survive save/reload, hedgehog speed 0.5→3.5 +
  Pasty heap, deleted kinds → dummy, 120 town ticks zero lua errors.
- Lessons: (1) mob.lua wrapper arg convention — user hooks receive the
  JAVA mob as first arg: `act(self)`, `speed(self,base)`,
  `blockDamage(self,dmg,src)`, `allowBuff(self,buff)`; a wrong second
  param silently receives nil (Healer act crashed on :getPos until
  fixed). (2) THIS workspace resolves game files from rundir/mods/
  Remixed/ FIRST (FileSystem base-path list) — scripts/ and mobsDesc/
  there are hardlink twins of the repo tree EXCEPT scripts/npc, which
  is a real copy: new npc luas must be cp'd into
  rundir/mods/Remixed/scripts/npc/ or the level dies with
  "Missing file" (mobsDesc resolves anyway, making it look half-broken).
  (3) Desktop town = levelsDesc/Town_2021_03_desktop.json (that's who
  references it) — android/desktop town variants differ (movie folk is
  android/legacy-only). (4) move_hero refuses unexplored targets —
  /debug/reveal_map first.

Then 16c — quest NPCs: Ghost/WandMaker/
Blacksmith/ScarecrowNPC/Imp/CagedKobold/AzuterronNPC + the shopkeeper
family (Shopkeeper/TownShopkeeper/ImpShopkeeper). Mike rulings 2026-09-15:
ALL quest logic moves lua (quest state reset on old saves is acceptable,
no java bundle-node shims); WndBlacksmith gets recreated lua-side (expose
the tools); shop windows no longer stay java — WndShopOptions is already
lua-reachable (commonClasses class table) and WndTradeItem works with any
Char shopkeeper, so data mobs run the real shop UI once their backpack is
stocked.

16c-1 SHIPPED 5535e5dae (2026-09-16): quest layer (quest.lua trySpawn +
QuestBridge) + SadGhost; Ghost/WndSadGhost/WndSadGhostNecro java deleted.
Gotchas for the remaining slices: bound-class static methods take
COLON-calls from lua; lua quest state must stay serpent-safe plain
values (rewards generated lazily at button-press); delete Mob.java
switch lines with each quest (Scarecrow+Imp lines remain until 16c-3).

16c-2 SHIPPED 00a78a4c8 (2026-09-16): Imp + WandMaker; Imp/WandMaker/
WndImp/WndWandmaker java deleted; LastShopLevel gated via QuestBridge.
isCompleted; Rotberry split to plants/ with the first Bundle.addAlias
(pre-tag Seed FQN); ItemUtils.dropAt(kind,pos,heapType) added because
Heap.Type is sandbox-unreachable.java allHeaps() returns a java List —
iterate size()/get(i), never ipairs; heap.type is a field (type:name()).
Headless launches need --add-opens java.base/java.util for palace levels
(pre-existing PalaceServants.lua); headlessShadowJar ignores symlinked
assets/scripts changes — rm the jar before rebuilding.

16c-3 SHIPPED (2026-09-16): Blacksmith/ScarecrowNPC/CagedKobold/AzuterronNPC
+ Shopkeeper/TownShopkeeper/ImpShopkeeper are data; the 7 mob java classes,
WndBlacksmith and the Dungeon QUESTS bundle node + Mob.processQuestKills are
deleted. Lua: scripts/npc/{Blacksmith,ScarecrowNPC,CagedKobold,AzuterronNPC,
Shopkeeper}.lua — Shopkeeper.lua is shared by all three shop kinds via
scriptFile (Imp greeting kind-gated in act, seenBefore in restoreData;
AzuterronNPC.lua requires it and falls through to shop.interact on
completion). Quest state keys: "blacksmith", "scarecrow", "cagedKobold",
"azuterron" in quest.lua storage. Java kept: spawn shims (SewerLevel
halloween+d2, IceCavesLevel d18 exit room, CavesLevel room mutation gated
depth>11 with the fit-room scan BEFORE trySpawn so a failed roll doesn't
consume the quest; rollBase depth+1 short-circuits the trySpawn roll for the
unconditional once-per-run quests), painters/TownShopLevel place via
mobByName and stock through a treasury:check+collect helper (the deleted
Shopkeeper.collect applied check() to everything; plain Char.collect does
not — keeps stock parity), WndDontLikeAds face via mobByName. reforge is
fully lua (Mike): effect bundle inlined in Blacksmith.lua (snd_evoke,
UP-specks via emitter:start, ItemUtils:evoke, doUnequip/upgrade/detach,
spendAndNext, badges), order-by-level + verify gates ported verbatim;
verify/reforge exported on the script table for /debug/lua_eval probing.
Shop _buyMode/_sellMode return RPD.BackpackMode constants — Char.sellMode
already script-dispatches those hook names (mob.lua wrappers were already
there). Shopkeeper vanish-on-hit = blockDamage hook (fires before
super.damage; immortal is json-gated separately so the hook stays reachable
on npc mobs — Shopkeeper.json deliberately has NO immortal key). New java
surface: @LuaInterface on ItemUtils.isBag/isFood/evoke (instanceof-family
gates for lua — no luajava.instanceof), Badges.validateItemLevelAcquired/
getNotBroughtBag. defenceVerb is a json key (Char.getClassDef optString) —
the immortal trio + Azuterron keep Ghost_Defense via
"defenceVerb":"Ghost_Defense". Deltas accepted: scarecrow killed float→int
and the java quirk where the quest-START call counted as kill #1 (the lua
port counts real kills only — 25 kills instead of 24); town
fillInventory bags stock unconditionally (the deleted hero-owns-bag gate in
Shopkeeper.collect is gone at paint time; the interact-time bagSold gate
lives in Shopkeeper.lua); effectiveSTR hero-mirror and useBags=false
overrides die (nothing on the stock path reads them). Lua gotcha: method
call then FIELD access is `x:getBelongings().backpack` — `:backpack` without
parens is a parse error ("function arguments expected"). Headless
verification: all 7 spawn via create_mob, full quest flows driven through
/debug/lua_eval (stock counts, verify gates, reforge +1/consume, kill
ladder, exchanges, spirit spawn, shop fallthrough), shopkeeper save/reload
round-trip with stock intact, quest state persists across change_level.
CharUtils.isVisible is always false headless (FOV never builds) — the
ImpShopkeeper greeting needs a desktop run to see; logic is a 1:1 act-hook
port. Scarecrow's halloween spawn shim and painter shop placement are
code-mirror shims of proven patterns (organic/holiday spawns not
headless-drivable).

Design:
- Quest state = scripts/lib/quest.lua quest.state(name) via
  storage.gamePut (SCRIPTS_DATA bundle node, already round-trips). The 7
  java Quest statics + Dungeon bundle nodes die; old-save quest state
  resets silently (accepted; worst case WandMaker placeItem re-runs and
  duplicates the Rotberry/CorpseDust).
- Spawn hooks stay at the java decorate sites (Necromancer/Hedgehog
  precedent), each shrunk to a shim: QuestBridge.trySpawn(name) (new ~40
  line class, java→lua via the LuaEngine.require pattern) consults+rolls+
  records spawned/alternative lua-side, java places via mobByName. Blacksmith
  room scan/type mutation stays java (level painting, not quest logic);
  BlacksmithPainter places via mobByName. Rewards go lazy lua-side at first
  interact (Ghost.Quest.getWeapon lazy precedent). Kill counting = per-NPC
  lua installOnDieCallback (mob.onDie already dispatches); Mob.
  processQuestKills switch deleted. LastShopLevel's Imp.Quest.isCompleted()
  → QuestBridge.isCompleted("imp").
- Windows: WndSadGhost/WndSadGhostNecro/WndWandmaker/WndImp → RPD.
  chooseOption (Bishop pattern). WndBlacksmith recreated lua: sequential
  itemSelector.selectItem(UPGRADEABLE) picks + lua verify checks + confirm;
  the effect bundle (sound, ScrollOfUpgrade.upgrade, evoke, unequip/upgrade/
  detach, badges, spend) moves to ItemUtils.reforge(item1,item2) static.
- Shopkeeper family: Shopkeeper.lua interact = stock food (Remixed,
  difficulty<2), once-per-mob bagSold via restoreData + Badges:getNotBroughtBag,
  CharUtils.generateNewItem fill loop (add @LuaInterface), then
  GameScene:show(WndShopOptions(mob, hero)). TownShopkeeper/ImpShopkeeper =
  json kinds sharing the lua (ImpShopkeeper adds act-greeting). ShopPainter
  picks kind via mobByName. AzuterronNPC completed phase = same shop
  interact, imported from Shopkeeper.lua.
- Rotberry plant+Seed splits out of WandMaker.java into
  com.watabou.pixeldungeon.plants.Rotberry (mirrors all sibling plants,
  Earthroot/Firebloom/etc — inner Seed classes there too) and stays java
  (plants out of scope). FQN-change handling for old saves (researched
  2026-09-15): restore is kind-keyed first — item kind "Rotberry.Seed"
  (ItemFactory registerItemClassByName, explicit because every plant Seed
  has simple name "Seed") and levelObject kind "Rotberry" (LevelObjects
  Factory getSimpleName) are stable strings, so updating the two
  registration lines keeps every post-entity-tags save restoring. Legacy
  pre-tag entries carry bare CLASS_NAME and resolve via Bundle derived
  kind (last . then last $ segment): the plant derives "Rotberry" → hits
  the registry, no alias needed; the Seed derives "Seed" → MISSES
  "Rotberry.Seed" and falls to Class.forName — so register
  Bundle.addAlias(newSeedClass, "…npcs.WandMaker$Rotberry$Seed") next to
  the ItemFactory registration (first caller of the mechanism, map
  applied at Bundle.java alias lookup). Fixtures: cleartext-save grep for
  the Rotberry entry shape pre/post move, reload, both must restore.
  (2026-11-26: the seed classes are gone — the alias is now a kind target,
  `Bundle.addKindAlias("Rotberry.Seed", "…WandMaker$Rotberry$Seed")`, and
  derived-kind resolution tries the exact kind string BEFORE the
  package/$-tail derivation, which previously split "Rotberry.Seed" at the
  dot and silently nil-restored; see the Seeds batch section.)
  ImmortalNPC stays for ServiceManNPC.

Kind strings stay the java simple names (Ghost, WandMaker, Blacksmith, Imp,
ScarecrowNPC, CagedKobold, AzuterronNPC, Shopkeeper, TownShopkeeper,
ImpShopkeeper) — old saves, town/shop level jsons and mobByName call sites
resolve by string.

Stay java: ServiceManNPC (Mike, for now), MirrorImage/Sheep (engine
mobs), bosses incl. YogsEye and IceGuardianCore (boss-flow story).

## Batch 17 — boss tier groundwork (17a SHIPPED 2026-09-16)

Mike's rulings (2026-09-16): SkeletonKey goes in the boss inventory
(implicit, like the java Boss ctors); isBoss implications are implicit
(no per-mob json re-statement); combat-hook cluster approved; ShadowLord
+ Crystal STAY in lua scope — LevelTools may be exposed or the arena
re-implemented in lua; onNotice hook approved.

17a = java-only groundwork, no migrations. CustomMob now honors the
existing `isBoss` json key with full java-Boss semantics:
die-flow (GameScene.playLevelMusic + bossSlain banner + level().unseal
BEFORE super.die), implicit canBePet=false + Death/ScrollOfPsionicBlast
resistances, SkeletonKey collected at spawn (fresh) and at restore time
only if the bundle lacks one (Boss.restoreFromBundle fixup parity —
verified: reload keeps exactly one key), battleMusic/battleMusicFallback
json keys played from act while Hunting (fallback key used when the
primary path fails ModdingMode.isSoundExists). CustomMob.isBoss() override
added — the flag was a Mob FIELD, the METHOD lived on Char returning
false; without the override lua and the shadowlord-style java checks see
the wrong answer.

New lua surface (mob.lua dispatchers + CustomMob delegations, all
tri-state: nil = fall through to java):
- `notice(self)` — after the base sprite alert (boss intro yells)
- `canAttack(self, enemy)` — replaces the range+LOS check entirely
- `doAttack(self, enemy)` — return true = script took the attack incl.
  its own spend (Goo pump pattern)
- `attackSkill(self, target)` / `damageRoll(self)` — dynamic combat stats
- `CharUtils:beamStrike(attacker, enemy, fromPos, killReportId, burstMax)`
  — Eye/YogsEye gaze: rolls+damages every char on the Ballistica ray
  (attacker spared; recomputes the ray at strike time, no stale trace),
  damage via attacker:damageRoll so the dynamic hook flows through
- `CharUtils:validateBossSlain("<BADGE_ENUM_NAME>")` — per-boss badges
  without inner-enum access; `Char.isBoss()` now @LuaInterface

BossProbe fixture (mobsDesc/BossProbe.json + scripts/mobs/BossProbe.lua,
permanent, isBoss:true + bogus battleMusic key) exercises every new hook
with an observable effect. Headless-verified: implicit pet veto, isBoss,
attackSkill 40 / damageRoll 3 flats, canAttack override, doAttack pump
(no damage) then real attack after ticks, zapProc beamStrike 3+3 per zap
with the Eye_Kill death report when the beam killed the staged hero,
die yell, SkeletonKey heap on the death cell, save/reload round-trip
(one key, isBoss intact). bossSlain banner/level music/unseal are
headless-silent (scene guards) — first real boss migration (17c Goo)
should do one windowed look at the banner + battle track.

Hook convention reminder: user hooks take the JAVA char as arg 1 —
`canAttack = function(self, enemy)`, NOT (self, mob, enemy); a third
param silently reads nil (cost one debug round here).

## Batch 17b — Monk / Senior / King$Undead (SHIPPED 2026-09-16)

Mike's rulings (2026-09-16): Monk's FOOD category loot = roll into the
inventory at CREATION (not the death-roll `loot()` path); Undead = drop
the ToxicGas clearBlob-on-damage outright (no resistance compensation).

Three kinds data-defined: mobsDesc/Monk.json + Senior.json + Undead.json,
scripts/mobs/Monk.lua + Senior.lua + Undead.lua. Kind strings unchanged
(Monk/Senior/Undead) — old saves, CityLevel spawn tables, the Imp quest
token check and King's UNDEAD_CITY_MOBS all resolve by string. java
deleted: Monk.java, Senior.java, King$Undead inner class (~190 lines).
MobFactory: kinds now resolve via the mobsDesc scan → CustomMob; new
`MobFactory.SENIOR` constant (Badges.validateRare was the one
`instanceof Senior` check in a kind-string chain — now SENIOR).

New java surface:
- `CharUtils:disarm(disarmer, victim)` — the Monk-family disarm,
  line-for-line from the old Monk.attackProc body minus the call site:
  1/6 per slot (WEAPON then LEFT_HAND), knuckles and cursed gear stay,
  drop + Monk_Disarm GLog. Static → COLON-call from lua
  (dot-call silently shifts args — victim arrived null, cost one
  debug round; same lesson as 16c-1).
- category loot json form: loot object `{"category": "FOOD"}` (any
  Treasury.Category name) + `lootChance` → rolled once at creation, the
  item is collected into the mob's inventory and drops with the corpse.
  Same net drop rate as the java death-roll for Monk (0.153).

Monk: attackDelay 0.5 json key covers the old `_attackDelay` override;
Amok/Terror immunity via json immunities. The java "kick" actMeleeAttack
override was DEAD CODE (actMeleeAttack is hero-only; mob AI attacks via
doAttack) — the anim never fired in java. Mike wanted the kick playable,
so it is restored ON THE LIVE PATH: lua `doAttack` hook (Monk 50%,
Senior 30%) rolls the kick, then setEnemy + spend + sprite turnTo +
`CharUtils:extraAttack(self, "kick")` — a tiny java bridge that owns the
sprite Callback, because lua closures coerced to java interfaces come
out NULL silently (proven: 20 kicks, 0 damage pre-bridge; 18 kicks,
6 damage events landed post-bridge, rest dodged by the level-11 hero —
codebase convention is lua never passes closures into java, and Mike
vetoed luajava.createProxy: breaks the TeaVM/html build). New
method-level @LuaInterface: Char.setEnemy / attackDelay /
onAttackComplete (natural lua surface for attack scripting; no
createProxy anywhere). Headless drives the hook via
`mob:getScript():run("onDoAttack", hero)` — calling "doAttack" directly
BYPASSES the mob.lua wrapper and shifts args (script table lands in
`self`) — false-positive nil errors, cost one debug round. Senior: own json (dmg 12-20, str 15)
+ attackProc = 1/10 Stun 1.1 then disarm. Undead: `undead: true` json key
(gives setUndead + naturalUndead), exp 0, Wandering aiState, snd_bones on
visible death; 1/5 Stun 1.0 proc. clearBlob dropped per ruling — undead
now just take gas damage like anything else.

King.java stays java (17d): summon spawns by kind string
(`MobFactory.mobByName(MobFactory.UNDEAD)`), tint skip is a kind-string
check. Summoned city mobs keep the runtime-raised profile (undead=true,
naturalUndead=false, exp 0, Hunting) vs the natural Undead kind
(undead+naturalUndead from json) — verified both after save/reload.

Headless-verified: spawn + names/descs for all three; 8/41 Monks carried
creation-rolled Pasty/Ration (expected ~6); disarm live-proven in forced
combat (staff+dagger stripped from hero slots, heap on the floor);
Senior live stun=true after attack batches (probe via direct script
invocation first, then real combat); Undead stun + clean kill; King
zap-summon on CityBossLevel spawns Wandering Undead + HUNTING raised
city mobs; full descend→reload round-trip keeps ids/HP/states/undead
flags; allMobs() smoke clean. android gate compileAndroidFdroidDebug...:
green.

Remaining java-registered after 17b: ~13 bosses + minions (ShadowLord/
Crystal/Deathling/SpiderQueen/Lich/RunicSkull/BurningFist/RottingFist/
YogsEye/IceGuardianCore/Tengu/DM300/King/Eye) + MirrorImage/Sheep +
ServiceManNPC.

## Batch 17c-1 — Goo (SHIPPED 2026-09-16)

First real boss migration. Goo.java (143 lines) deleted; kind resolves
via mobsDesc/Goo.json (battleMusic stub from 17a merged in: primary
`ost_boss_1_fight` = Mike's HiFiDLC pack, vanilla rigs resolve the
`battleMusicFallback` → ost_boss_fight.ogg). isBoss json carries the
whole die-flow (banner/music/unseal/implicit key). Mechanics on hooks:
pumpedUp rides script `data` (mob.restoreData idiom — NOT `self.data`,
the java char has no data field; cost one debug round) and round-trips
the save via serpent (verified: luaData `pumpedUp=true` after
descend→reload); damageRoll 4-11 / 7-21 and attackSkill 11 / 26 via
the 17a dynamic-stat hooks; canAttack returns reach-2 only when pumped
(nil = java check otherwise); water soak heal 1/act in the act hook
(level.water is lua-indexed `pos+1`, WaterElemental precedent);
attackProc = 1/3 Ooze (2-arg Buff:affect is safe for non-Flavour Ooze)
+ black burst + pumped camera shake (RPD.shakeCamera, headless-safe);
doAttack = pump branch (spend 2.2, playExtra "pump", status+GLog:n —
GLog varargs need the trailing `{}` table arg from lua); getCloser and
zap clear pumpedUp — the pumped reach-2 strike at exactly range two is
a BLANK zap that un-pumps (doAttack dist>1 → visual zap → Mob.
onZapComplete → zap() consumed) — faithful java quirk, kept. die hook =
CharUtils:validateBossSlain("BOSS_SLAIN_1") + Goo_Info2 yell; notice
hook = Goo_Info3. Old saves: entityKind Goo → CustomMob; the old
@Packable pumpedUp field is dropped (mid-pump saves un-pump — accepted
delta, Mike's old-save-state-loss precedent).

Verified headless: spawn/name/isBoss/hp68; unpumped + pumped stat
probes via the mob.lua WRAPPER names; zap/getCloser un-pump; ooze
proc; exact +1/act water heal on a staged water cell; SkeletonKey
heap on the death cell; BOSS_SLAIN_1 persisted in badges.dat (debug
saves are gzip — zgrep, plain grep lies); pumpedUp round-trip;
allMobs 126 kinds. WINDOWED (the 17a debt): bossSlain banner renders
(sword art + "Босс повержен!" text), badge log line, death yell in
red, battle music machinery fired with fallback resolution, level
unsealed, 0 exceptions. Debug-harness lessons: Sleeping mobs ignore
test_damage/affect_buff wakes on this level — force `notice()` /
setState via lua; re-spawn the mob after editing its script mid-run
(script cache reload leaves restoreData's knownMobs stale).

17c next: SpiderQueen/DM300/Eye/Deathling; 17d Tengu/Yog organs/
Lich+RunicSkull (pair!)/King/IceGuardianCore; ShadowLord+Crystal
close the series. Existing hooks already cover: kiting (onGetCloser,
Succubus precedent), placeBlob fire/gas trails, Trap:reactivate
(DM300), getNearestLevelObject (King pedestals).

## Batch 17c-2 — light bosses: Eye, SpiderQueen, DM300, Deathling (SHIPPED 2026-09-16)

~400 java lines out (Eye 107, SpiderQueen 93, DM300 134, Deathling 66),
kinds ride mobsDesc/*.json + scripts/mobs/*.lua. New surface, all
method-level: `@LuaInterface Char.collect` (queen carry-gear via spawn
hook), `LevelObject.isTrap()`/Trap override (lua has no instanceof —
DM300 trap-eat filter), `@LuaInterface Char.getId` (self-identity in
the stun check; luajava userdata `==` is unreliable), and two new
tri-state hooks in CustomMob mirroring attackSkill: `defenseSkill`
(Mob.defenseSkill, Am spelling) + `dr` — for Deathling's owner-scaled
stats. mob.lua wrappers onDefenseSkill/onDr (nil = java default).

Eye: canAttack = raw Ballistica ray, NO range cap (script replaces the
range+LOS check; RPD.Ballistica trace/distance statics readable) —
ARRAY GOTCHA BIT AGAIN: luajava arrays are 0-based under 1-based lua
indexing (loop `for i=2,distance`, `trace[i]==enemyPos` — the +1 is on
the INDEX, never on the stored cell VALUE; cost one debug round).
zapProc hook = CharUtils:beamStrike(self, enemy, pos, "Eye_Kill", 2) —
17a groundwork, exact java parity; primary target takes zap + beam
(java double-dip, kept). spawn hook: setViewDistance(level view + 1).
Melee/zap split is positional in Char.doAttack — adjacent = plain
melee, no beam, faithful automatically. CustomMob.canAttack's
friendly() gate short-circuits BEFORE the script — same-fraction
probes of canAttack return false regardless of the script (stage
enemy-fraction targets).

SpiderQueen: 1/21 egg roll in act (math.random(0,20), spawnOnNextCell
w/ 100*difficultyFactor limit — GameLoop bound in commonClasses);
Poison attackProc (7-9)*Poison:durationFactor; below-half canAttack
refusal + getCloser kite (getFurther, HUNTING via
getState():getTag()=="HUNTING" — uppercase); gear = 1/3
ChaosCrystal/SpiderCharm/SpiderArmor collect at spawn, one-shot
gearGranted flag (restore re-runs onSpawn); isBoss json = SkeletonKey
+ die-flow. Her real kill in town registered SPIDER_QUEEN_SLAIN.

DM300: act = seed ToxicGas 30 on own cell (RPD.n); move hook fires
MID-move (before placeTo — self pos still old, `cell` arg = dest, trap
and rock effects key off it like the java post-super code);
object:isTrap() && hp<ht → reactivate("ToxicTrap", difficulty+1) +
heal math.random(1, missing-1) (watabou Random.Int(1,n) is [1,n-1] —
lua uniform differs at both ends) + Elmo burst + repair glog; rock
shower = random NEIGHBOURS8 cell (computed from width — no Level class
binding needed), CellEmitter/Speck.ROCK, shakeCamera(3,0.7),
playSound("snd_rocks"), water ripple or EMPTY→EMPTY_DECO set+updateMap,
findChar → Stun prolong (skip self via getId). Loot 50/50
ChaosCrystal|RingOfThorns:random() at 0.333 via spawn hook
(Mob.loot(item,chance) is @LuaInterface; json loot desc is single-kind,
hence the hook). die = BOSS_SLAIN_3 + yell; notice = yell. Verified
headless: trap-eat (FireTrap→ToxicTrap + heal 140→197 + glog + rat
Stun), gas DoT on a bystander, fresh badge + death yell.

Deathling: owner-scaled (lvl + skillLevel²) via the new hooks +
per-act ht(4+modifier); firstAct full-heal rides script data —
round-trip proven by damage-to-7 → descend → reload → 6 ticks → still
7/14 (no heal replay); owner guard `owner==nil or not owner:valid()`
(java would NPE); setSkillLevel(3) in spawn hook. Accepted delta (Mike
lgtm): ARTIFACT/LEFT_ARTIFACT equipment-slot override dropped — pets
are never equipped by the game. Doctor-owner verified: 1+3² → 14/14.

Windowed smoke: Eye sprite renders (data spriteDesc + DeathRay zap
effect), beam fired on-screen mid-screenshot, rat killed, render loop
healthy, 0 exceptions. Harness notes: get_map passable grid reads
transposed vs level.passable — scan level.passable from lua for
staging runs; findChar takes POS not id; move_hero is one step per
call (loop it).

17d remains: Yog organs (+YogsEye pierce folds in),
Lich+RunicSkull (pair!), King; ShadowLord+Crystal close the series.

## Batch 17d-1 — Tengu, IceGuardianCore (SHIPPED 2026-09-16)

Two more boss kinds data-defined; classes deleted. Zero level-class
edits needed — both spawn via `BossLevel.spawnBoss → Bestiary.mob →
MobFactory.mobByName` kind strings (Bestiary.json entries predate
migration); factory now resolves them through the mobsDesc scan.

New surface (tiny): `@LuaInterface Char.move(int)` (Tengu jump
teleport), explicit `@LuaInterface Level.getWidth()` (lombok `@Getter`
replaced by a hand-written annotated getter) + `@LuaInterface
Level.getLength()` (cell-math in lua: java `Level.adjacent` is a raw
cell-diff check `diff==1||diff==W||diff==W±1` that can wrap rows —
ported verbatim, NOT a chebyshev), class-level `@LuaInterface
ScrollOfMagicMapping` (Tengu re-arm reveals the trap cell; script
binds the class at runtime, not in commonClasses).

Tengu (mobsDesc/Tengu.json + scripts/mobs/Tengu.lua): jump = getCloser
hook (target in FOV → `spend(-1/speed)` refund + jump, Succubus
refund idiom); dodge = doAttack hook decrementing `data.timeToJump`,
every 5th attack adjacent → jump; jump re-arms up to 4 random traps
into PoisonTrap (`getLevelObjects()` + `isTrap()` + `reactivate`,
object list = random-with-replacement like the java getRandomTerrain
rolls) + `ScrollOfMagicMapping:discover(cell)`; no free landing cell →
potion-style fallback `heal(floor(ht*0.1), self)` + detach
Poison/Cripple/Weakness/Bleeding (PotionOfHealing.heal is NOT
lua-bound — clinit trap, batch-15 lesson — so the 4-line body ports
inline); hero-class-gated loot in spawn hook (TomeOfMastery unless
NECROMANCER/GNOLL/DOCTOR, TenguLiver for GNOLL) guarded by
`bag:getItem(kind)` so the restore-time re-run of onSpawn can't
duplicate items; notice yell gender-branched
(`hero:getHeroClass():getGender() == 2` = FEMININE, enum instance
methods work warn-only); die = validateBossSlain("BOSS_SLAIN_2") +
say. SkeletonKey rides isBoss auto-collect.

IceGuardianCore (mobsDesc/IceGuardianCore.json +
scripts/mobs/IceGuardianCore.lua): near-pure json (hp 1000,
baseSpeed 0.5, hasBodyParts false, 7 immunities); spawn hook collects
WandOfIcebolt+1 and IceKey (same getItem guard); die hook sweeps
`level:getMobs()` kind=="IceGuardian" → `m:die(cause)` (same-cause
kill) + validateBossSlain("ICE_GUARDIAN_SLAIN"). Guardian's own die
hook (damage core + respawn pair) behaves identically to the java
loop: core already dead → no-op, fresh guardians outside the loop
snapshot survive, same as before migration.

Verified live headless on the real levels: Tengu via create_mob on
PrisonBossLevel — exact stat parity (120/20/20/8-15/str10),
SkeletonKey+TomeOfMastery (warrior branch) in inventory; jump observed
(666→733, 15+ cells in one AI step, wool-puff path); controlled trap
re-arm: 3 AlarmTrap→PoisonTrap kind flips after a staged jump (the
level's traps are LEVEL OBJECTS — placeTraps makes POISON_TRAP
objects — so the re-arm shows as object kind changes); damaged-hp +
inventory round-trip via go_to_level away/back; kill → badge
"Тенгу побеждён" + both yells in logs (notice yell formatted with the
hero-class title, die say) + TomeOfMastery/SkeletonKey heap at the
death cell + BOSS_SLAIN_2 persisted in gzip badges.dat (ZGREP).
IceGuardianCore via the REAL pressHero→Bestiary arena flow on ice5:
core (Bestiary kind) + guardian spawned, exact parity
(1000/26/10/13-23, SkeletonKey+IceKey+WandOfIcebolt); killing the
core took the guardian with it (die loop). Zero LuaErrors; allMobs
smoke 126 kinds; hasMob ✓ for all nine 17d kinds; android gate green;
blood 6/6, doctor 7/7, all_spells 38/38. Alchemy fails on headless
are the PRE-EXISTING mod-recipe gap (bd bwi): baseline rebuild without
17d-1 changes fails identically ("Potion.handler is null" → lua
recipes half-load, 4 instead of ≥16) — verified by stash-rebuild
A/B, not a regression.

Harness notes added: PrisonBossLevel has NO static arena traps — its
scattered traps are trap LEVEL OBJECTS, and the prison "portal" exit
(room with the portal) is not the spawn room; PrisonBossLevel spawns
Tengu via pressHero when the hero enters the PRISON_BOSS_EXIT room
(getRoomExit is protected — for staging use create_mob instead).
IceCavesBossLevel arena = `outsideEntranceRoom` = hero row above the
arena-door line: walk north through the x15 corridor, one move_hero
step per call WITH position readback between steps (move_to on ice5
queues an action the hero never completes; move_hero to a
non-passable cell reports success but does nothing). reveal_map sets
Dungeon.visible/mapped/visited all-true — avoid before boss-arena
staging that depends on visibility.

## Batch 17d-2 — Yog family: YogsEye, BurningFist, RottingFist (SHIPPED 2026-09-17)

Three guts classes deleted (~330 lines); kind strings unchanged, no
level json edits (HallsBossLevel was the only java construction site:
`new YogsEye()` → `MobFactory.mobByName(MobFactory.YOGS_EYE)` and the
explicit `boss.spawnOrgans()` call DIED — the eye's own lua `spawn`
hook places 2-3 distinct organs of {RottingFist, BurningFist,
YogsBrain, YogsHeart, YogsTeeth}, difficulty>2 → 3).

Engine surface (tiny): `Char.damage` now CONSUMES a numeric script
return from `onDamage` (mob.lua wrapper `onDamage` forwards numbers,
coerces everything else to boolean as before) — the numeric replaces
the incoming damage BEFORE gotDamage/buffs/resist, exactly where a
java damage() override shifted it. All pre-existing `damage` hooks
return nil, so nothing else changes. That was the whole java delta;
organ placement is PURE LUA (a ~10-line nearest-free-cell scan in
YogsEye.lua mirrors Level.getNearestTerrain min-path-distance +
random-pick semantics; java predicate lambdas are not lua-reachable —
lua closures coerce to java interfaces as null).

Mike rulings that shaped the batch: the eye's damage-shift is LIVE
(the java `mob.isBoss()` scan counted nothing — the organs were plain
Mob, never Boss, so `dmg >>= shift` was a no-op since the fork began);
lua counts the 5 organ KINDS present instead, beckons them toward the
eye, halves per organ (verified: 5 organ-kind mobs staged → 32 dmg →
hp -1). BurningFist's ranged attack is LIVE feedback: java flashed the
victim in `attack()`, which only ever runs adjacent (ranged hits go
Char.doAttack → sprite zap → Mob.zap → zapProc), so the flash was dead
code; lua wires it in `zapProc`, which fires exactly on ranged hits.

Key facts: `isBoss:true` json now carries the eye's whole die-flow
(banner/unseal/SkeletonKey/implicit Death+PsionicBlast resists); the
2-key battleMusic stub in mobsDesc/YogsEye.json merged into the full
def. `movable:false` keeps beckon a no-op for the eye (java override
parity for free); fists beckon ALL mobs from their damage hooks
(ported — they were initially missed, caught by the live water-heal
probe). Fists keep displaying Yog_Name/Yog_Desc (no per-fist default
strings exist; only el/uk translations carry fist ids — unused).
`spawnOnNextCell(mob,kind,limit)` third arg is a POPULATION CAP (the
java larva cap 10×difficultyFactor), not a chance. The `spawn` hook
re-runs on restore — `data.organsSpawned` via restoreData/storeData
guards organ duplication across the change_level snapshot round-trip
(verified: exactly eye+2 organs before and after). Accepted deltas:
beam particle count IntRange(1,3) vs java IntRange(2,3) (beamStrike's
fixed shape, one particle of spread); Boss-ctor mobLeveling lvl roll
not replicated (quirk-gated, consistent with Goo/Tengu/Eye).
RingOfElements' fire-immunity whitelist now uses
MobFactory.BURNING_FIST (last java guts reference outside the shim).

Verified live (headless): stat parity ×3 exact (eye 1000/1000 30/30
20-30 SLEEPING SkeletonKey; fists 400/400·26/25·40-62 and 500/500·36/
25·34-46 WANDERING); fire trail blob after 3 ticks; ranged fist hit
at distance 4 with the fist stationary (pet -39 hp through the base
zap flow, canAttack ray cast(flags false,true) == enemyPos); Ooze proc
through real Char.attack chain (1/3 landed on hit 9 of a heal-topped
pet; direct attackProc call also proved attach); water heal +10 via
direct act() on a water tile (Wandering walks the fist off water —
java parity); eye shift math exact twice (32>>5=1, 16>>3=2), larva
spawn + cap, organs beckoned; beam kill at range 4 (base zap + beam
double-dip); organsSpawned guard; YOG_SLAIN badge in gzip badges.dat
after reload; allMobs() smoke — all 126 kinds construct, zero
DummyMob. CI suites all green on the batch jar: alchemy 42/42,
all_spells 38/38, blood 6/6, doctor 7/7, level_navigation 9/9,
pet_transition 5/5 (--start-server), turn_economy 1/1
(--start-server); android gate green. No windowed smoke needed: the
eye sprite json is untouched and beamStrike's visuals were
window-verified in 17c-2.

Harness notes: `pkill -f "[R]emixedDungeon-Headless"` must be a LONE
call even when later arguments of the SAME compound command contain
the jar name — the shell's own cmdline matches and the command dies
before the build (cost one gradle round). change_level takes
`level=` (not `to=`); reload_game restores the last SAVED game (town
after start_game) — for mob round-trips use change_level, which
restores the level snapshot with mobs. test_damage with a srcid that
matches no mob silently no-ops. MobFactory:allMobs() returns
pre-CONSTRUCTED mob instances (java List, `:size()`/`:get(i)`) — its
successful construction of every registered kind is the whole smoke.

## Batch 17d-3 — Lich, RunicSkull (SHIPPED 2026-09-17)

Necropolis boss pair deleted (~400 lines); kind strings unchanged,
Bestiary.json spawns `"Lich"` by kind — zero level edits (NecroBossLevel
keeps building the 4 pedestals in java; level classes stay java).

Architecture: **RunicSkull is pure json, no script** — the Lich drives
everything. Lich.lua scans `level:getMobs()` for kind `"RunicSkull"`
and keys each skull's variant (RED/BLUE/GREEN/PURPLE = spawn order i,
java `makeNewSkull(i)`) in its OWN `data.variantByPos` keyed by the
skull's cell — skulls never move, so position is a free stable id; no
cross-script restoreData sharing. Skull visuals: the lich self-zaps at
useSkull (java parity); the skull's own act-zap loop is dropped (the
zap anim ends on its own; re-trigger per 5-turn switch = same cadence).
Skull json: `aiState Passive` + `pacified` + `movable:false` +
`flying` — movable:false is load-bearing (beckon is the one thing that
both moved a pedestal skull and flipped its state; verified fixed by a
direct `beckon` + ticks probe). The kind int 0-3 was visually inert
(spritesDesc has ONE texture), so variant is data-only.

Engine delta: **CustomMob.canAttack honors `pacified` now** — the
override silently dropped Mob.canAttack's `!pacified` gate (override
predates the batch-12 json key), so pacified data mobs could attack;
RunicSkull hit the hero through it. Fixed for SuspiciousRat and
JarOfSouls too (author intent: `pacified` = never attacks). New
annotations: `WandOfBlink.appear` (skull spawn-in; clinit-safe) and
`CharSprite.idle`. LATENT BUG FIXED in shipped Tengu.lua: its jump
burst called `RPD.CellEmitter`/`RPD.Speck` which don't exist top-level
in commonClasses — they live in `RPD.Sfx` (Tengu jumped fine because
the crash came after `move`); Lich.lua uses `RPD.Sfx.CellEmitter` from
the start.

Lich.lua: act hook cycles `data.timeToSkull` (5); on expiry spawns
once (difficulty 0→2 skulls, >2→4, pedestals from
`getLevelObjects()` kind `"pedestal"`, random sample, variants ride
the random order) then activates a random ALIVE skull — RED heals
floor(ht·0.07·alive) + 4 detachBuffs (PotionOfHealing inline port,
Tengu fallback idiom), BLUE loops `CharUtils:spawnOnNextCell(self,
"Skeleton", 999)` + `setAi Hunting` until DUMMY/invalid (spawnOnNextCell
population-cap arg unused at 999 — java counted set size, level-wide
skeleton count is irrelevant at that bound), GREEN
`RPD.placeBlob(RPD.Blobs.ToxicGas, pos, 30·alive)`, PURPLE = no
use-effect. defenceProc: activated variant PURPLE → return 0 (damage
nullify); else 50% `timeToJump=true`; doAttack hook jumps BEFORE the
base attack when flagged (java order). getCloser = Tengu jump verbatim
(FOV gate, spend refund). spawn hook collects SkeletonKey +
BlackSkull (NECROMANCER → BlackSkullOfMastery) with getItem guards.
die hook: badge + remove() every non-pet mob — **with `m ~= self`**:
the onDie hook runs BEFORE Char.die's destroy(), so the lich is still
in the level list and remove() would quietly eat its own loot (java's
wipe ran after super.die had already dequeued it). Old-save guard:
respawn gated on "no RunicSkull alive", so a half-fight save can't
duplicate skulls while any skull persists.

Accepted deltas: RED heal multiplies ALIVE skull count vs java's stale
set size (java healed less late-fight — arguably a fix); old-save java
`kind` int + `@Packable skullsSpawned`/`timeToJump` bundle fields have
no data twin (old-save skull variants unknown → purple nullify won't
fire until skulls re-spawn); GREEN is not observable headless —
`GameScene.add(Blob)` skips `Actor.add` when no scene (verified the
seed itself lands: manual `Blob:seed` + Actor:add → blobAmountAt 30).

Verified live (headless): stat parity exact (lich 200/200 35/23 12-20
str14 + SkeletonKey/BlackSkull by hero class; skull 70hp PASSIVE);
2 skulls on pedestals at difficulty 0; BLUE summoned 2 Hunting
skeletons; RED heal +14 = floor(200·0.07·1) exactly; PURPLE A/B: hit
155→155 armed vs 155→138 disarmed (WarHammer — note: bare lvl-54 fists
lose to dr 15, first "nullify" observation was dr-eaten 0s); defenceProc
50% jump roll observed (timeToJump true→consumed, jump-before-attack:
lich teleported then base attack proceeded); getCloser jumps
repeatedly; die = badge «Лич побеждён» + full level wipe + BlackSkull
heap; save/reload round-trip kept hp 141, variantByPos, latch, skull
pos; movable:false beckon probe; allMobs() smoke 126 kinds / 0
DummyMob. CI green on batch jar: blood 6/6, level_navigation 9/9,
doctor 7/7, all_spells 38/38, alchemy 42/42.

Harness notes: level_up takes `id=-1` for the hero (the param is
parseInt'd — `id=hero` 500s). A dead hero FREEZES the world (no acts
for anyone) — stage boss fights with a levelled hero (level_up ×4).
`lvl:blobAmountAt(class, cell)` is the direct blob assertion.
setPos-teleporting the hero does not trigger pressHero — real
`move_hero` steps do (NecroBossLevel spawns the boss on arena entry).

## Batch 17d-4 — King (SHIPPED 2026-09-17)

City boss deleted (184 lines); kind string unchanged — Chess.lua's
hard `'King'` kind matches and AlchemyRecipes' `contains("King")` are
unaffected. The "owes getCloser numeric target-replace" debt DISSOLVED
instead of being paid: the retarget-in-getCloser design was rejected
(patching movement mechanics to fake a goal) in favor of a **dedicated
scripted AI state** — machinery that already existed:
`MobAi.getStateByTag` falls back to `CustomMobAi`, which runs
`scripts/ai/<Tag>.lua` (`act(me)` = run("act", parent, me); with
LuaScript's parent binding + invokemethod module-self the state hook
signature is `(self, aiState, me)` — NpcDefault/BlackCat were right,
the `ai.lua` lib defaults are just lenient). `RPD.setAi(mob,"Tag")`
flips states; `Mob.act`'s state loop (5-iteration cap + TICK fallback)
re-dispatches a state switch WITHIN the same turn when the state spends
nothing — so KingPedestal→Hunting handoff costs zero turns and cannot
spin (flip only happens on the canTryToSummon boundary).

Split: `scripts/mobs/King.lua` = spawn hook (SkeletonKey + ArmorKit,
getItem guards), act hook (nearest-pedestal scan + flip into
KingPedestal, gated to HUNTING/WANDERING so a sleeping king stays put —
java only retargeted while moving), die (BOSS_SLAIN_4 + King_Info1),
notice (King_Info3). `scripts/ai/KingPedestal.lua` = the pedestal walk
+ summon: exit-to-Hunting when canTryToSummon false (no spend =
same-turn handoff), melee-first when enemy adjacent (summoning must not
suppress melee), summon when at targetPedestal (Speck.SCREAM +
snd_challenge; 50% Undead else Monk/Warlock/Golem/Senior via Lich's
`WandOfBlink:appear`; raised city mobs get setUndead + exp 0 + Hunting
+ green tint + black Flare), else `doStepTo(targetPedestal)`. Helpers
exported on the state module; King.lua requires it — lua state is one
engine (`LuaEngine.require` cache), so `mob.restoreData` is shared
cross-script; `lastPedestal`/`targetPedestal` live there (@Packable
replaced by serpent data, survives saves). No getCloser/canAttack/zap
hooks at all — chase is stock Hunting, attackRange default 1 = melee.

The ped-summon cap reproduces a JAVA QUIRK verbatim:
`1 + 5*(ht-hp)/ht*difficultyFactor` is integer division —
(ht-hp)/ht is ALWAYS 0 (hp<ht), so maxArmySize==1 at every difficulty;
the King keeps one servant alive and raises a replacement (at a
different pedestal — lastPedestal excluded, random tie-break on the
nearest scan) whenever it dies. The classic watabou fraction formula
was clearly the intent; flagged, not "fixed" (behavior preservation).
Pedestal seek is **`Level.nearestLevelObject(cell, kind, excludeCell)`**
(generic, lua-reachable; Mike's call over a hand-rolled lua scan):
`getNearestTerrain` semantics — min `Level.distance`, random tie-break,
top-object-only on a cell (a buried object never matches), returns
INVALID_CELL when nothing qualifies. KingPedestal's nearestPedestal is
a one-line delegation; YogsEye's organ scan is the next candidate to
convert if a second kind-based query ever appears.

New annotations: `CustomMobAi.getTag` (state-tag guard reads it from
lua), `CustomMob.doAttack` (state-script melee), `Char.isUndead` (new
getter) + `Char.setUndead`, `CharSprite.centerEmitter`, `Visual.tint`
(noosa base — tint is inherited, not on CharSprite),
`Level.getEmptyCellNextTo`. Lombok note: `Char.target`'s setTarget is
@LuaInterface via field annotations — grep for the METHOD finds nothing.

Verified live (headless, `--add-opens java.base/java.util=ALL-UNNAMED`
required for lua `pairs()` over java collections — without it every
pairs(getLevelObjects()) throws InaccessibleObjectException inside
GameLoop.update): allMobs 126 kinds / 0 DummyMob, King kind present;
stat parity vs NeutralKing probes identical (hp300 atk32 def25 20-38
dr14 exp40); sleep→damage→Wandering→KingPedestal walk→summon (Senior,
undead=true, exp=0, walking)→cap-full exit to HUNTING; kill servant→
re-enter→second pedestal (last=496→144, rotation + tie-break);
battleMusic ost_boss_4_fight consumed by Boss.setupCharData;
save/reload round-trip exact (pos 331, last/target, undead servant
flag); die = BOSS_SLAIN_4 badge in badges.dat + ArmorKit heap at death
cell. SkeletonKey does NOT drop — pre-existing java behavior (key
collects into the Keyring bag; Belongings iteration = equipped +
backpack only, so dropAll skips it; unseal() is what opens the exit) —
flagged, parity kept. CityBossLevel live spawn NOT re-tested headless
(entering the hall with an unarmed hero triggers the chess path, and
`enteredArena` latches for the cached level instance — spawnBoss
resolves the kind via MobFactory, covered by allMobs + create_mob).
CI green: alchemy 43/43, blood/level_nav/doctor/all_spells exit 0,
pet_transition 5/5, turn_economy 1/1 (last two need --start-server).

Harness notes: `reload_game` LOADS THE LAST SAVE (no implicit save) —
a debug-spawned mob unsaved by a transition vanishes; force the save
with a level round-trip (go_to_level away+back). `getMobs()` result is
pairs-able but has no `:size()`; `getItems()` lua accessor doesn't
exist — use the /debug/get_items endpoint; hero key check via
`belongings:getItem("SkeletonKey")`.

## Verification checklist

1. Build: `:RemixedDungeonDesktop:compileJava` (after Step A, this also
   regenerates `BundleHelper`).
2. **Old-save fixture**: before starting, create a save containing the mob
   (debug spawn), copy it out of the rundir. After each step,
   `/debug/continue_game` from rundir: mob restores with correct name,
   sprite, hp/ht, fraction/pet state, loot, behavior. Debug saves are
   cleartext — grep them for `entityKind`/`__className` to confirm what is
   stored.
3. New-game spawn of the kind; kill it (loot/carcass), let it path, attack.
4. Logs on load: `load: <kind> <id>` vs `skip:` (a `skip:` or an
   EventCollector exception naming the class = restore broken),
   `No mob def: <kind>` = json missing.
5. `MobFactory.allMobs()` smoke (mob viewer) — catches missing sprite/json
   across all kinds at once.
6. Lua state round-trip: set state at spawn, save, load, verify.
7. After Step A: load a pre-change save and diff behavior; then delete one
   low-risk java mob class and confirm its old-save fixture still restores
   (now via factory→CustomMob).
8. `spotlessApply` (imports only); match the file's dominant indent — repo
   has no unified indent style.

## Kite state (17d-4 follow-up, SHIPPED 2026-09-17)

Mike's rule formalized: **goal-directed mob behavior = dedicated
`scripts/ai/<Name>.lua` AI state, never monkey-patched general hooks**
(`getCloser` retarget/inversion, `canAttack` gating, act-hook state
flipping). First application: the seven hand-rolled kite policies
(Scorpio, Acidic, AirElemental, ShamanElder, SpiderMind,
SpiderMindAmber, SpiderQueen) collapsed into **`scripts/ai/Kite.lua`**
— entered via `"aiState": "Kite"` in the mob json, per-mob tuning in
the mob script `data` (set in `stats`, serpent-persisted):

- `kiteRanged` — retreat while the enemy is unseen or not in a clean
  ranged line (`CharUtils:canDoOnlyRangedAttack` = `!adjacent && LOS`),
  Scorpio/Acidic's exact java gate.
- `kiteMinDist` — retreat while closer than this (Air 2, Elder 2, Queen 5).
- `kiteNeverApproach` — retreat whenever seen and unattackable
  (Mind/Amber buff-bots, needs `me:canAttack` — newly `@LuaInterface`
  on `Mob.canAttack`).
- `kiteBelowHp` — kite only below this hp fraction (Queen 0.5; above it
  she melee-attacks via her `canAttack` hook, which Kite's delegated
  Hunting turn honors).

Mechanics: Kite.act **delegates the turn to the stock state objects**
(`fleeing:act(me)` for the retreat leg — Fleeing.act never flips state;
`hunting:act(me)` for attack/approach/acquisition — full stock Hunting
machinery incl. pet-range guard and item use), then re-asserts
`setAi(me,"Kite")`, so Kite owns policy every turn while buff states
(Terror/amok) still win their duration. Delegated acts spend their own
time; a delegated no-op (enemy-friendly → Wandering flip) is caught by
the re-assert + Mob.act's TICK fallback — no spin. Mob scripts keep
their combat hooks (zapProc/attackProc/defenceProc/damage) and
side-effect act hooks (SpiderQueen eggs); the kite code is deleted.

Accepted deltas: kite mobs spawn alert (json aiState = Kite replaces
the default Sleeping wake — they scan from turn one) and ShamanElder's
2..4 hysteresis band is gone (it now attacks at dist 2..4 instead of
keeping Fleeing — truer kiting, flagged). Verified live: Scorpio
(ranged hits + Cripple at dist 3, holds, retreats adjacency 1→2, flees
without LOS), Acidic (same rhythm), Air (dist 1→2 back-off, approaches
into band), Elder (holds 2, zap + ManaShield cycling), Mind (harmless
hold at 5), Amber (Blindness proc at 5), Queen (full-hp adjacent melee
+ Poison; wounded <50% kites 1→2→3+). allMobs 126/0, zero LuaErrors,
alchemy 43/43 + nav/doctor/all_spells/blood green, android gate green.

Staging lessons: lua-driven `mobByName`+`appear` staging breaks if you
`setPos` before `appear` (mob never registers — appear alone places
it); `setEnemy(hero)` stores only the id — after many level
round-trips `CharsList` loses the hero and getEnemy() silently becomes
DummyChar (fresh `start_game` fixes; also wipes lua_eval globals —
redefine helpers); stage in cells with 2+ free neighbors or the retreat
leg looks broken (boxed mobs stand still, and `Level.distance` can read
1 while the mob is genuinely fleeing along a wall).

## 17d-5: ShadowLord + Crystal + MirrorImage + Sheep (SHIPPED 2026-09-17)

The tail of the series. Bosses: **ShadowLord** (depth 25 arena) + its
**Crystal** pedestal minion; specials: **MirrorImage** (hero clone) +
**Sheep** (flock block). `mobsDesc/{ShadowLord,Crystal,MirrorImage,Sheep}.json`
+ `scripts/mobs/{ShadowLord,Crystal,MirrorImage,Sheep}.lua`. Java deleted:
ShadowLord, Crystal, MirrorImage, the nested WandOfFlock.Sheep **and
`Boss.java` itself** - after ShadowLord moved, Boss had no subclasses left.
Boss die-flow/music/key semantics live on in CustomMob (`isBoss` +
`battleMusic` json). Remaining java mob kinds: ServiceManNPC only.

- ShadowLord: `attackRange: 3` ≡ java `dist < 4` (integer distances), zap
  visual rides the existing `zapEffect: "Shadow"` sprite key - base
  CustomMob range+LOS check needed no hook. Damage reaction (blink
  `blinkAwayFrom`, twist via exposed `LevelTools.makeEmptyLevel` /
  `buildShadowLordMaze`, 5×5 Darkness) rides the `damage` hook; the
  Fleeing state is **re-asserted in act** - the revenge AI re-asserts
  HUNTING over anything a pre-flow damage hook sets (Kite re-assert
  pattern again). Flee window uses `self.time` (Actor.time is the actor's
  own turn clock) not act-tick counts.
- Crystal: depth-scaled stats hook, pure-Ballistica `canAttack` (Eye
  pattern), kind<2 auto-hit (`attackSkill` hook 1000 - pedestal rooms
  spawn kind 0!), kind-2 = 25% shadowbolt. Wand re-found after reload by
  `getItemPartialMatch("WandOf")` - no lua instanceof needed. Death on
  pedestal: remove object, EMBERS, clear Darkness / fill Foliage 5×5.
  Steal reaction via new generic `CustomMob.onActionTarget` script
  dispatch (key `onActionTarget`), `ChaosCommon.doChaosMark` now bound.
- MirrorImage: `Hero.makeClone` is the sole factory (Multiplicity switched
  from `new MirrorImage`): mobByName + script `onClone` (stat snapshot +
  makePet) + java-captured hero look into new `@Packable` CustomMob
  fields `heroLook`/`heroDeathEffect`, consumed by the `heroSprite`
  newSprite branch before the statue item path. `attackProc` hook
  self-destructs after the first attack. RaiseDead's kind-string
  exclusion untouched.
- Sheep: immortal + Passive + NEUTRAL + `movable:false` (movable:false
  doubles as the beckon veto the old NPC base had). Lifespan via script
  `setLifespan` (java WandOfFlock) / module require (ChaosShieldLeft),
  measured against `self.time`, kept in a module-local weak table so the
  java quirk "lifespan not saved, reloaded sheep fade fast" is preserved.
  `addBuff` hook returns true = the old NPC blanket buff immunity.
- SkeletonKey: ShadowLord keeps its no-key exclusion (wiki-documented);
  CustomMob's two key spots exempt `MobFactory.SHADOW_LORD`.

Java surface added: `@LuaInterface` on LevelTools.makeEmptyLevel/
buildShadowLordMaze, Level.set(3-arg)/remove/fillAreaWith×2/
clearAreaFrom×2/getSolidCellNextTo, CharUtils.spawnWraithAt/Around +
new `CharUtils.isChar(Object)` (luaj has no `luajava.instanceof`),
Wand.mobWandUse, SimpleWand.createRandomSimpleWand, ChaosCommon.doChaosMark,
Char.attackSkill/defenseSkill; commonClasses binds RPD.LevelTools/
SimpleWand/ChaosCommon/StringsManager/Char + Tweeners.AlphaTweener.

Latent bug fixed en route: StandardPainter's pedestal rooms spawned the
crystal via bare `level.mobs.add` (actor never registered - the crystal
was inert and, worse, the script spawn hook never ran). Now proper
`MobFactory.mobByName` + `level.spawnMob`. Also hardened
`RPD.spawnMob` against the empty-desc `{}` → `[]` gson foot-gun.

Accepted deltas: blink-away loses the purple missile fx + sprite hide
(Char.fx unreachable from lua); MirrorImage old saves lose the custom
look (re-copy hero look; copied stats were never saved anyway); crystal
kinds 0/1 static alternation dropped - behaviorally identical (both
auto-hit), painter crystals always kind 0 now; sheep lifetime fuzz
approximates java's `Random.Float(2)`; boss battle-music act hook and
ModQuirks.mobLeveling boss-level roll ride the json isBoss path (17d-4
precedent).

**Direct-dispatch hook signature (new lesson):** hooks dispatched
straight by java (`getScript().run/runOptionalNoRet`) - onClone,
onActionTarget, setLifespan - receive `(scriptTable, boundMob, ...args)`:
the bound instance is ALWAYS arg1, the java call args follow. The
mob.lua wrapper hooks (act/damage/spawn/...) hide this. Actor.time is
per-actor turn time - use its delta, never raw act-call counts (Mob.act
re-dispatches the act hook several times per turn).

Verified live: go_to_level 25 → boss via Bestiary 260hp, no SkeletonKey
in belongings, ScrollOfWeaponUpgrade present; damage → blink + Fleeing
re-assert + maze twist + kind-2 crystal on pedestal (WandOfRegrowth +8 =
⌊25/3⌋) + Darkness; crystal death → pedestal removed + EMBERS + Foliage,
wand drops; flee window closes → Wandering + wraith summons; kill →
badge SHADOW_LORD_SLAIN + arena entrance/exit restored; MirrorImage
clone → pet + atk snapshot + attackProc self-destruct; sheep lifespan
fades on schedule, baa interact; steal → chaos mark + death;
allMobs 126/0; save round-trip clean. CI: alchemy 42/42, nav 9/9,
doctor 7/7, blood 6/6, all_spells green. Android + desktop compile green.

Open follow-up (bd write blocked by identity check this session): expert
difficulty bosses carrying readable items — ShadowLord drops/holds a
ScrollOfWeaponUpgrade and MobItemAi may "read" it mid-combat, opening a
modal. Kept verbatim for parity; file a bd bug when bd identity is
available.

17d-5 follow-up: generic `Char.runInScript(method, args...)` (fire-and-forget
`LuaScript.runOptionalNoRet` on the mob's own script) replaces the ad-hoc
`getScript().runOptionalNoRet` chains at the WandOfFlock/Hero call sites.
Deliberately NOT @LuaInterface — luaj silently drops trailing args when lua
calls an annotated varargs method, so it is a java→script dispatch only.

## Tier-3 squash: CustomMob merged into Mob (2026-09-17)

After 17d-5 closed the boss series the Char tree was 9 classes, and every
mob in the game was a `CustomMob` except the ads-driven `ServiceManNPC`.
The duality was pure overhead, so `CustomMob` (429 lines) and its last
shell parent `MultiKindMob` (35 lines) were merged into `Mob` (861);
both classes deleted. `Mob` is now concrete and data-capable: one class
owns the json stat block, the script-hook cluster and the engine
behavior. Hero/DummyChar/DummyHero/NPC(ServiceMan) unchanged.

Shape of the merge (method-by-method parity):

- CustomMob's overrides that called `super.xxx()` had the old Mob body
  inlined under their gates (add/act/die/beckon/damageRoll/defenseSkill/
  dr/canAttack/newSprite/restoreFromBundle/friendly/speed/notice).
- New `dataDriven` flag set when a mobsDesc json actually applied; it
  picks the json-era formula (raw `dr` field, range+LOS `canAttack`,
  beckon gate) vs the engine formula for plain java mobs
  (armor dr, Char.canAttack, unconditional beckon).
- `canBePet` field defaults true (plain-mob parity); `fillMobStats`
  resets it to false before reading the json key, so data mobs keep the
  old CustomMob default.
- `mobClass` defaults to the runtime class simple name in the no-arg
  ctor (ServiceMan keeps its kind); the `(String)` ctor is the factory
  path. `kind` (MultiKindMob, `var` json key, KIND bundle tag) moved in
  verbatim - sprite-frame selection for the spider jsons survives.
- The Char ctor/restore already dispatched `fillMobStats` virtually, so
  the CustomMob ctor's explicit re-call is preserved (the first, pre-
  mobClass call is a no-op on "Unknown") - construction byte-order
  unchanged.
- IZapper now implemented by Mob itself.
- MobFactory json-scan maps kinds to `Mob.class` (was CustomMob.class);
  the `mobClass != Mob.class` guard keeps registered java classes on the
  newInstance path. ItemFactory SNAIL carcass fallback constructs
  `new Mob(SNAIL)`; Hero.makeClone calls `setHeroLook` directly.

Save compatibility: none needed - `getEntitySystem()` was Char's
`"mob"` all along, the kind tags are unchanged, and `@Packable mobClass`
rides under the same key. allMobs 126/0, live probes (Goo/ShadowLord
SkeletonKey parity, Skeleton undead, npc buff veto, Scorpio Kite state,
Icemancer no-damage zap, wounded-mob level round-trip, MirrorImage
clone pet, Statue gear STR), suites alchemy 42/42 all_spells 38/38
blood 6/6 doctor 7/7 nav pet 5/5 turn 1/1, android + desktop green.

The 7 `instanceof NPC` gates (domination/necrotism/chaos-staff/
sacrificial-sword/teleport-armor/CharUtils.actions/Level step-off) are
left as-is: they only ever matched ServiceManNPC since the NPC tier
went data (CustomMob never extended NPC). Retargeting them to a real
isNpc() predicate would change behavior for data NPCs - separate ruling.

## isNpc() retarget of the stale instanceof-NPC gates (2026-09-18)

Mike ruled `isNpc()` right. New predicate: `Char.isNpc()` default false
(@LuaInterface), `Mob.isNpc()` returns the `npc` json flag,
`ServiceManNPC` overrides true (no json desc - java town NPC). The 7
gates that read `instanceof NPC` - a check that matched only ServiceMan
since the NPC tier went data - now mean npc-ness for real:

- ScrollOfDomination: domination pool excludes data NPCs (guards were
  previously candidates, wasted by the canBePet gate downstream).
- ChaosStaff chaos-instakill branch + SacrificialSword life-conversion:
  skip data NPCs.
- Necrotism spread: no longer curses data NPCs.
- TeleportCellListener (rogue armor): no longer blinds/Wandering-izes
  data NPCs.
- Level.drop: heaps redirect off cells occupied by data NPCs (matches
  the npc act preamble stepping OFF objects).
- CharUtils.actions: data NPCs get no context action menu - talk stays
  on bump-interact. Flagged delta: a hostile data NPC (angry RatKing)
  has no MAC_HIT action entry; bump-attack still works.

Verified live: guard isNpc=true actions=[], rat isNpc=false 3 actions,
ServiceManNPC true/0 (java override path), 0 LuaErrors over town ticks;
suites alchemy 42/42 all_spells 38/38 blood 6/6 doctor 7/7 nav pet 5/5
turn 1/1; android gate green. NPC/ImmortalNPC classes untouched - the
ServiceMan json-ization (npc:true profile on a mobsDesc json) remains
available as future cleanup.

## NPC/ImmortalNPC folded; ServiceManNPC rides a json profile (2026-09-18)

Mike: "squash NPC/ImmortalNPC/ServiceMan tree too". NPC.java (103) and
ImmortalNPC.java (47) deleted; ServiceManNPC extends Mob directly and
carries its whole behavior profile in mobsDesc/ServiceManNPC.json:
Passive/NEUTRAL/friendly, immortal (damage no-op), npc:true (beckon
veto, blanket buff block, act preamble, no actions), movable:false,
baseSpeed 0.5, ht 1, exp 0, carcassChance 0, defenseSkill 1000,
defenceVerb Ghost_Defense, persistOnReset (ImmortalNPC.reset parity).
The java class keeps only the ads machinery (interact/reward
video/statics) - stays java on purpose.

Engine enabler: Mob() no-arg ctor now calls fillMobStats(false) after
pinning mobClass to the runtime simple name - java-registered classes
can carry mobsDesc profiles (the Char-ctor call ran on "Unknown" and
was a no-op). Safe for the factory path: new Mob("Goo") -> this()
looks up "Mob" (no desc, no-op) before the explicit "Goo" fill, so
bosses still collect exactly one SkeletonKey. sayRandomPhrase and
exchangeItem died with NPC - zero java callers (CagedKobold.lua carries
the lua port).

Deltas, all invisible: defenseSkill 1000 is now json-backed (Mob's
enemySeen gate applies to unseen attackers - irrelevant, immortal eats
all damage); speed 0.5 is buff-modifiable (ServiceMan never moves,
movable:false). Old saves unaffected - ServiceManNPC FQN and kind never
changed.

Verified live: kind/isNpc/ht1/PASSIVE/Burning-blocked/damage-immune/
actions 0/not petable/isMovable false/speed 0.5, town snapshot
round-trip keeps hp+state+isNpc, allMobs 126/0, 0 LuaErrors; suites
alchemy 42/42 all_spells 38/38 blood 6/6 doctor 7/7 nav pet 5/5 turn
1/1; android + desktop compile green.

## Batch 18 — all 8 vanilla traps to lua (SHIPPED 2026-09-18)

The 8 vanilla trap triggers (Toxic/Fire/Paralytic/Poison/Alarm/Lightning/
Summoning/Gripping) are now lua modules in `scripts/traps/<Kind>.lua`;
the java trigger classes are deleted (~360 lines out, ~130 lua in).
Placement is untouched: `CommonLevel.traps` weight roll + `Trap.makeSimpleTrap`
(LevelTools/StandardPainter/PrisonBossLevel), `TrapHelper`/`WndStepOnTrap`
stay java. Saves unchanged (`kind/uses/secret/script` were already @Packable).

Dispatch (`Trap.activate`): `scriptFile` kinds keep their json script; every
other kind loads `scripts/traps/<kind>` via `ScriptTrap`, guarded by
`ModdingMode.isResourceExists("scripts/traps/<kind>.lua")` — missing module =
old null-trigger no-op, broken module = caught + logged (an unknown trapKind
from a mod now RUNS lua if the mod ships a module with that name; deliberate).
`Lib/trap.lua` debug prints removed. `ScriptTrap.doTrigger` null-guards the
data string (`LuaValue.valueOf(null)` NPE'd for makeSimpleTrap traps — the
old java fallback never touched data, only the lua path exposed it).

Terrain-map traps (Terrain.TOXIC_TRAP etc. in `Level.pressCell`) share the
modules: `Trap.triggerLua(kind, cell, ch)` replaces the old static
`X.trigger(cell, chr)` calls. `Trap.image()` reads `String[] TRAP_KINDS`
(same order as the deleted Class[] — array position is the sprite index;
note `LevelObjectsFactory.allLevelObjects` uses a DIFFERENT order and is not
load-bearing). `Util.indexOf(Class<?>[],String)` died with its last caller;
`Util.indexOf(String[],String)` added.

New java surface (annotations + 2 tiny helpers): `Lightning.spawnBolts(cell)`
(bolt visuals — the luaj sandbox cannot build the int[] ctor arg),
`Electricity` extracted from LightningTrap as the electric death-cause marker
(`Electricity.INSTANCE` consumed by WandOfLightning/Potential/CharUtils;
 RingOfElements immunity string unchanged) + class @LuaInterface on
Lightning/Utils/ResultDescriptions; method @LuaInterface on `Dungeon.fail`,
`Dungeon.bossLevel`, `Belongings.charge`. commonClasses exports `JavaUtils`
(watabou Utils — `RPD.Utils` is taken by LuaUtils), `ResultDescriptions`,
`ResultReason`, `Electricity`, `Lightning`.

Custom Doom wording (Mike ruling — the skeleton-batch shortcut revised):
`LightningTrap.lua` and `Skeleton.lua` call `Dungeon.fail` explicitly through
`JavaUtils:format(getDescription(Reason.X), {args})` (positional `%1$s`
specifiers are java-format only; the `{...}` table coerces to the varargs
Object[] — GLog idiom). The lightning explicit fail is load-bearing:
`Electricity` is not a `Doom` source, so without it the rankings cause would
be missing entirely; the skeleton fail re-sets the same MOB wording the
generic path already composed (java parity, harmless double-set) and both
keep their bespoke GLog lines.

Beckon gate fix (engine, caught live): `Mob.beckon` gated
`dataDriven && !(friendly && movable)` — hostile data mobs (rat: friendly
defaults false) were deaf to AlarmTrap/bait since the early data batches.
Now `npc || !movable`: NPCs still immune, stationary furniture keeps its
authored `movable:false` (SpiderEgg/Nest/JarOfSouls/Crystal/RunicSkull/
Statue all author it), every normal hostile data mob beckons again —
java-era alarm behavior restored.

Accepted deltas (flagged, Mike lgtm): SummoningTrap spawns immediately on
free neighbour cells without `canSpawnAt` re-validation and the 0.1s
`DelayedMobSpawner` delay; hero-facing lightning wording verified in RU.

Verified live (headless, lua dispatch — blob/buff/hp assertions per trap:
toxic 300+20·d, paralytic 80+5·d, fire 2, Poison/Bleeding/Cripple attach,
lightning hp loss within [hp/3, 2hp/3) with the max(1,..) floor at low hp;
alarm wakes a data Rat to WANDERING; summoning rolls 3-5 Wandering from the
level Bestiary; lightning kill logs the custom RU death line; trap fields
survive go_to_level snapshot round-trip; windowed run: damage badge + no
crash, bolt sprite = the shipped Lightning effect, 0.3s lifetime outruns the
screenshot round-trip); suites alchemy 42/42 all_spells 38/38 blood 6/6
doctor 7/7 nav 9/9 pet 5/5 turn 1/1; allMobs 126/0; android + desktop green.

Harness lessons: this rig's live lua source is the file-by-file symlink farm
in `rundir/mods/Remixed/scripts/` — jar-only scripts do NOT resolve (require
fails "Missing file" while `isResourceExists` says true, so the java
fallback masked the first battery run); sync new script dirs into the farm
(`scripts/ai/KingPedestal.lua` was also missing since 17d-4 — allMobs threw
"King" until linked). Launch cwd must be the rundir (parent exposes assets);
a failed `cd` compound silently skipped a relaunch and the curls hit nothing.

## Batch 20 — plants family to json+lua (SHIPPED 2026-09-18)

All 9 vanilla plants are data-defined; plant classes deleted (~750 lines out):
Dreamweed, Sorrowmoss, Firebloom, Icecap, Fadeleaf, Moongrace, Rotberry,
Sungrass, Earthroot. `Plant` is the single factory-served class (kind-keyed
registrations in LevelObjectsFactory, kinds unchanged so save-compat is free).

Mechanics:
- `Plant` gained a `@Packable kind` field (Trap precedent): getEntityKind,
  kind-keyed `getClassParam(kind,"Name"/"Desc")` string ids, lazy LuaScript
  per kind (`scripts/plants/<Kind>.lua`, `isResourceExists` gate, missing
  module = the old empty no-op effect), LUA_DATA save/load, and
  `plantsDesc/<Kind>.json` for imageIndex (Rotberry also overrides name/info
  via script hooks to keep the WandMaker_* string ids).
- Per-plant effects are 10-25-line lua modules on `scripts/lib/plant.lua`
  (`plant.init{}` wrapper, per-instance script tables). No default name/info
  hooks in the lib: a nil-returning hook would shadow the java fallback
  (runOptional honors nil over the default).
- Seeds stay java as top-level classes (`FirebloomSeed` etc.); item kinds
  `"<Plant>.Seed"` unchanged. Old saves carrying the dead inner-class FQNs
  route through 9 new `Bundle.addAlias` lines in ItemFactory (plus the
  pre-existing WandMaker$Rotberry alias retarget).
  **Superseded 2026-11-26**: the seeds went full-data on the `Seed`
  framework — see the Seeds batch section at the bottom (the java classes
  and the addAlias(Class) forms are gone; kind strings unchanged).
- `Seed.plantClass` Class-ref replaced by `plantKind` string; `couch()` =
  `LevelObjectsFactory.objectByName` + `setKind`. `Level.plant(Seed,pos)`
  untouched (already lua-exposed).
- Mods can add plants by shipping `scripts/plants/<Kind>.lua`
  (+ plantsDesc json); LevelObjectsFactory auto-registers the kind at clinit.
- Inner buffs Sungrass.Health / Earthroot.Armor went lua per the batch-19
  pattern (scripts/buffs/Health.lua, Armor.lua; pool = buffLevel; absorb via
  defenceProc; pos-coupled detach via serpent data). Kinds "Health"/"Armor"
  resolve via the customBuffs scan; BuffFactory registrations dropped,
  HEALTH/ARMOR kind constants added (SummoningSpell/SpiderCharm/Carcass
  detaches converted). Entanglement glyph keeps the raise-only semantics
  with an explicit guard (base level(int) is a raw write).

Old-save deltas (accepted, flagged): Health/Armor pos state (java @Packable
fields) resets — an active Health/Armor detaches on the first act after
restore; Earthroot Armor pool resets to default (old field name "level" does
not map onto buffLevel). Both are mid-save edge cases; new saves persist via
serpent data / @Packable buffLevel.

Verification (headless + live): all 9 kinds construct via factory with
correct imageIndex and localized names; seed→plant couch path for all kinds;
effects pressed via hero `placeTo` (atomic) — Fire blob@cell, ConfusionGas
320, ToxicGas 100 + Rotberry.Seed heap re-drop + Roots, Frost on presser
(Freezing 8-neighbour + losBlocking port incl. the row-wrap quirk),
teleport, Poison × durationFactor, Moongrace pet split (2→3 rats, feral
branch gated by `friendly`); Sungrass Health heal +2/act stays-on-cell,
Armor pool absorb under forced rat attack (20→19) + detach-on-move;
seed eat effects stay java (renamed classes, bodies identical); plant
survives d1→d2→d1 through the level save; Treasury/item kinds for all 9
seeds resolve; Warden interact untouched in Plant.interact.

Harness lessons: `change_level` REGENERATES the level (transfers mobs only)
— never a plant/object round-trip fixture; use leave-and-return
(go_to_level away and back) for level-save persistence. `move_hero` queues a
Move action — probes race the walk; press plants atomically via
`hero:placeTo(cell)`. Editing a script mid-run needs a SERVER RESTART (not
just respawn): LuaScript chunk caching served stale modules for buffs (the
17c-1 respawn lesson covers mob instances, not the chunk cache). One more
self-kill: `pkill -f "RemixedDungeon-[H]eadless"` in the same compound as a
launch line that spells the jar path kills the launch itself — pkill stays a
lone call.

## Batch 21 — furniture level objects to CustomObject+lua (SHIPPED 2026-09-19)

Sign, Barrel, ConcreteBlock, LibraryBook, PortalGateSender, PortalGateReceiver
and the PortalGate base deleted (~570 java lines). CustomObject serves every
kind: def `levelObjects/<Kind>.json` (kind "CustomObject", required
`script` key) + `scripts/objects/<Kind>.lua` (object.init contract, hooks
`(self, object, ...)`).

**Migration shape — kind strings never change.** LevelObjectsFactory keeps
all 6 kind strings registered, retargeted to CustomObject.class. Deco gains
two fallbacks: setupFromJson — `object_desc` key wins, else a preset
objectDesc, else the placement's `"kind"` key; restoreFromBundle — null
objectDesc recovers from the bundle `entityKind` tag (`Bundle.entityKind()`
accessor added), and a tag naming a REGISTERED kind overrides a stale stored
def (legacy java gates stored `objectDesc="portalGate"`). Net: zero level-json
edits, zero save-format change, entityKind tags byte-stable.

**Engine additions:** CustomObject forwards pushable / push (GATE-only — a
default of `super.push(chr)` would evaluate the move eagerly; the move logic
always runs in super, script may only veto) / affectLevelObjects /
resetVisualState; `playObjectAnim(animKind, doneHook)` owns the java Callback
(lua closures coerce to NULL — extraAttack pattern; nil doneHook = nullCallback,
used for the non-completing activatedLoop); `runScript(method, args...)`
java-side fire-and-forget (mirror of Char.runInScript, deliberately NOT
@LuaInterface — luaj cannot coerce lua calls into java varargs: lua_eval
`gate:runScript("useUp")` dies "wrong number of arguments", java callers are
fine); setupFromJson passes the raw placement JSONObject to `init(level, data,
json)` so the sender reads its nested `target` block (Portal.json). WndPortal
and WndPortalReturn widened `PortalGate` → `LevelObject`; the confirm button
dispatches `runScript("useUp")` (the use accounting lives in script data).
BossLevel.unseal: `instanceof ConcreteBlock` → kind-equals +
`"50".equals(obj.getData())` (STR rides the @Packable `data` field; a legacy
java-era seal has no data field and survives unseal — accepted delta).
Annotations: Char.effectiveSTR, GameScene.discoverTile, HeroClass.forbidden,
ModdingBase.isHalloweenEvent (class bound in commonClasses); tileName/
tileDesc were already exposed. ItemUtils.isItem(Object) (luajava has no
instanceof; bump filters Item pressers). commonClasses: Objects.Ui +=
WndLibrary/WndPortal/WndPortalReturn, RPD.newPosition helper, RPD.CommonActions.
New permanent endpoint `/debug/object_script?kind=&method=` — drives the same
java→script path as the window button.

**Plant freebie:** Plant.restoreFromBundle seeds `kind` from the entityKind
tag when null — retro-fixes old saves that restored java plant kinds as a
nameless/spriteless Plant since batch 20.

**Old-save deltas (accepted, flagged):** sign text lost (legacy bundles have
no `data` field; text rides `data` now); ConcreteBlock requiredStr → default
10; portal uses/activated reset (gate just re-arms); legacy 50-STR boss seal
survives unseal; pre-entityKind-tag (pre-2026-09-11) saves of gates carry
objectDesc "portalGate" with no tag → restore onto portalGate.json as a
role-auto gate (no crash; sender-vs-receiver distinction lost — only affects
ancient in-flight saves, entityKind tags shipped 2026-09-11).

Verification: entrance Sign live on d1 (kind/name/data/image 16), interact
(true) + Blindness/AC_READ gates in script, burn → EMBERS + removed; barrel:
localized name, LiquidFlame blob 10 at cell, pushable, nonPassable-for-chars;
blocks: STR-10 hero vs data "12" (blocked) / "5" (pushable), desc formatted
«12» силы; LibraryBook interact/stepOn-false; listing (allLevelObjects) 64
entries, every def+script parses, each new kind listed (bare registry
instances get objectDesc seeded from the kind for the sprite generator);
data round-trip d1→d2→d1 (blocks pushable from restored serpent data);
LEGACY SIMULATION: objectDesc stripped from the saved Sign entry → reload →
restores via the entityKind tag with name+data intact; BossLevel unseal
drops the data-"50" block, keeps "10"; windowed: town receiver activation
completes («Древний портал пробудился!» — the playObjectAnim callback
fires), WndPortalReturn and WndPortal render with the CustomObject (ctor
widening), useUp dispatch via /debug/object_script, RETURN travel to
town_2 verified (fixture sender level → town). Suites 5/5 green (blood,
nav, doctor, all_spells, alchemy); mod gate PASS ×7; android + desktop
compile green.

Harness lessons: (1) the headless rig resolves assets from `../assets/`,
`../d_assets/`, `../l10ns/` relative to cwd — the repo-root symlinks
(HF-era) were gone; recreated `assets → RemixedDungeon/src/main/assets`
(+d_assets, +l10ns) at repo root, mirroring the CI /tmp/rpd-ci layout;
missing defs then surface as `Missing file: levelObjects/Sign.json` at
RegularLevel sign placement (every sewer descent places the entrance sign —
fastest smoke for the whole object path). (2) `createCustomObject` does NOT
register the object in the level — construction sites must `putLevelObject`
/ `addLevelObject` themselves; eval-created fixtures therefore need an
explicit `lvl:putLevelObject(obj)` to survive a level save. (3) Mid-session
placed fixtures never get a scene sprite (`lo_sprite` empty) →
`playObjectAnim` done-hooks never fire headless/fixture — activation-type
flows need a windowed rig and a gate placed at level creation (the town
receiver). (4) InterlevelScene.Do(RETURN) from inside a blocking
`pushUiTaskAndWait` eval wedges the game thread (scene switch reentrancy) —
drive travel assertions around it, not through it.

## Spells batch (2026-11-26): the last 7 java spell kinds → lua

SummonDeathling, WindGust, Ignite, RootSpell, FreezeGlobe, MagicTorch, Healing
ported to `scripts/spells/<Kind>.lua` (spell.init pattern); java classes +
SummoningSpell base deleted; SpellFactory now registers nothing — every kind
resolves through the CustomSpell path. CustomSpellsList gains the affinities
the java ctor-time registration used to feed: `Elemental` = WindGust/Ignite/
RootSpell/FreezeGlobe, `Necromancy` += SummonDeathling, `Common` +=
MagicTorch/Healing. Live users preserved: AirElemental.lua zaps through
`SpellFactory:getSpellByName("WindGust")`; Necromancer quickslot
(initHeroes.json) resolves by name; WndHeroSpells affinity lists identical
to the java pool (verified via /debug/get_available_spells).

New engine surface (CustomSpell): `canCast(self, spell, chr, reallyCast)`
script hook — return FALSE to veto (SummonDeathling's summon-limit gate);
anything else falls through to the java base checks (cooldown/SP/possession).
`descText(self, spell)` — a returned STRING replaces the static Info text
(SummonDeathling formats its level-scaled summon limit via
JavaUtils:format at desc time; the ctor-time spellDesc stays static).
Deliberately NOT named `desc` — spell.lua's inherited desc() returns the
desc TABLE and takes the java spell object as arg 2, which would blow up on
every existing spell if the java side called it.

Lua-port gotchas hit live: `RPD.Wound` is NIL — Wound rides the RPD.Sfx
table like CellEmitter/Speck (17d-3 lesson, second strike). Spell effects
that aim by ballistica must seed/read at the RAY'S landing cell
(Ballistica:cast return), not the requested aim. Level.spawnMob(mob, delay,
fromCell) sets the mob's pos to fromCell and animates the push out —
headless fixtures spawn ON the caster cell unless the 2-arg form is used.
WindGust's hit window is `i < min(skillLevel+2, distance-1)` over the java
0-based trace — with skill 1 nothing adjacent-to-caster is ever hit (java
parity kept). Endpoint note: /debug/cast_spell swallows game-thread
exceptions and reports success regardless — drive spell-effect assertions
through direct `spell:cast(...)` lua_eval probes.

Drive-by fixes: the items batches (4c/4e) left the android source set
broken — RemixedDungeon.java's Bundle.addAlias lines still referenced the
deleted guts.weapon.melee.Claymore and items.books.TomeOfKnowledge classes.
New `Bundle.addKindAlias(kind, alias)` aliases an old stored FQN to a
factory kind string; resolveByDerivedKind now derives bare names (no dot)
instead of bailing. The html gate was broken again since the vkplay GC
commit (RemixedDungeonHtml's RemixedDungeonApp twin lacked the new
gcPersId/gcToken/hasGcTicket) — stubbed on html. test_blood_transfusion +
test_level_navigation suites hardcoded server port 8080 — now honor --port.
Mod mirror: Remixed-Additions revampedCommonClasses.lua bound the 8 deleted
spell FQNs → replaced with kind strings (its `resistances():add(RPD.Spells.X)`
call sites gain real string-keyed resistance where class literals were dead
entries). Flagged, NOT fixed (items-round territory): the artifact SpellBook
lost its ItemFactory registration in batch 4e — Treasury logs «unknown item:
SpellBook» and spell books no longer roll as loot.

Verification: all 7 spells effect-verified headless (Light buff, +45 heal =
floor(ht*0.3) with SP cost, gust push 798→830, Fire blob at the ray landing,
Roots, Frost+Slow, Deathling pet + limit veto at count>=limit + formatted
desc). Suites all green: all_spells 38/38, doctor 7/7, blood 6/6, nav PASS,
alchemy 42/42; mod gate PASS ×7; android + html compile green.

## Items batch 5 (2026-11-26): the last 5 java item kinds → lua

SpellBook, BlackSkull, BlackSkullOfMastery, ChaosCrystal, ChaosArmor (the
latter already kind-served since 4d) deleted; ChaosStaff stays a java class
(save restore falls through to Class.forName, and ItemUtils.chaosFuseResult
news it directly). SpellBook.lua AUTO-FIXES the batch-4e flagged regression:
the scripts/items scan re-registers the kind, Treasury.json's UNIQUE entry
resolves again — spell books roll as loot (40-roll probe in the battery).

New CustomItem engine surface: `identify`/`isIdentified` script dispatch
(ChaosCrystal's 3-level counter bypasses the identified flag + Library side
effects; the java quirk of reverting to the unknown name at level 3+ is
preserved), `getText`/`getColor` hooks (ItemSlot status line — Item.getText/
getColor promoted from Artifact to Item base, so the slot's
`instanceof Artifact` became a plain null-check), `itemStringHook` (script
state string query; runOptional DISCARDS the return when the default is
null — pass "" and treat it as absent), and a `cellCanceled` hook fired on
the null-cell selection path (ChaosCrystal spent its time even on cancel —
java parity). ItemUtils bridges: `spellBookSpell` (raw kind, no roll),
`spellBookResolveSpell` (spell() parity: "" rolls a random Common spell and
persists it), `chaosFuseResult` (the fuse type routing — family instanceof
stays java-side like Treasury.bestWeapon). LuaWndBagListener + UseSpell are
bound in commonClasses Objects tables.

BlackSkull's charDied flow needed NO new surface (CustomItem.charDied hook
existed); BlackSkullOfMastery keeps the java WndChooseWay contract —
MasteryItem is now a static-helper holder (choose/tomeGivesMasteryTo), the
"remain necromancer" button resolves by kind ("BlackSkullOfMastery" in
belongings → BlackSkull via ItemFactory). WndResurrect's icon item comes
from the factory too. Kind-check conversions: Spell.identifySourceBook/
castIcon, MobItemAi.spellBookScore, WaterOfTransmutation (SpellBook),
ScrollOfUpgrade/ScrollOfWeaponUpgrade pairs (5 sites — KIND constants added
to both classes), ItemSlot artifact branch. Drive-by: FactorySpriteGenerator
(desktop sprite tool) was still importing the 7 class-armor classes deleted
in 4d — desktop compile had been silently red; now itemByName kinds.

Save-compat: all four kinds resolve from legacy FQN entries via
resolveByDerivedKind + loadLegacy reading the @Packable fields (spell /
activated+charge / charge+identifyLevel). Old saves of ChaosStaff restore
via the untouched class. Verification: tests/http_api/test_items_batch5.py
5/5 (fresh-item parity, read→self-identify→Light, Treasury loot, charge
cycle 9→awaken→resurrect-with-undead-pet→noResurrection opt-out, LICH
choose -2 STR, real CellSelector selection via GameScene:handleCell +
cancel path, fuse routing ×6 + full callback, 4 legacy FQN restores);
alchemy 42/42; mod sweep 7/7 (all mod refs are kind strings); android +
html + desktop + headless compile green.

ChaosCrystal UI traps for future rounds: AC_USE ("SpiderCharm_Use", the
UsableArtifact constant) needs charge>0 AND identifyLevel>0; the status
counter shows only from identifyLevel 1; a cursed crystal marks its OWNER;
headless cell selection answers via `RPD.GameScene:handleCell(cell)` and
cancels via `cancelCellSelector()`.

## Seeds batch (2026-11-26): the 9 plant seeds → data kinds on the Seed framework

The last unmigrated item kinds (after items batches 1-5): Dreamweed/
Earthroot/Fadeleaf/Firebloom/Icecap/Moongrace/Rotberry/Sorrowmoss/Sungrass
seeds. `Seed.java` is now a kind-parameterized framework on the Food pattern
(`registerItemKind("<Plant>.Seed", Seed::new)` + `scripts/items/<Kind>.lua`
per kind built with the new `scripts/lib/seed.lua`); the 9 java *Seed
classes are deleted. Item kinds unchanged ("Sungrass.Seed" — Treasury/
alchemy/quest references and modern saves resolve as before); legacy
"…plants.<Plant>$Seed" and "…npcs.WandMaker$Rotberry$Seed" FQNs route via
`Bundle.addKindAlias` (the batch-20 addAlias(Class) forms are gone with the
classes).

Dotted-kind loading trap: require's searchpath maps EVERY dot to a file
separator, so `require("scripts/items/Sungrass.Seed")` would look for
Sungrass/Seed.lua. The framework therefore loads kind scripts per-instance
(`asInstance()` → dofile, which takes the name verbatim); hooks stay
stateless. A bare-`require` module named like the kind is NOT possible
until luaj's searchpath changes.

Framework surface: `desc` (data table: plantName/descText string ids via
maybeId + image + alchemyKind), `onEat(self,item,chr)` after the eat
plumbing (the old per-seed AC_EAT overrides: buff affects, heals with the
java Random.Int [a,b) → math.random(a,b-1) conversion, Fadeleaf teleport,
Moongrace skill points), `onCollect(self,item,bag)` (Rotberry challenge +
hero-only GLog warn), `inflammable(self,item,cell)` (Rotberry burn identity;
default burns to nothing). Seed.base keeps AC_PLANT → onThrow → level.plant
→ couch via LevelObjectsFactory plantKind; GardenPainter constructs via
ItemFactory.itemByName now.

Engine fix (needed for legacy dotted-kind saves): Bundle.resolveByDerivedKind
treated the dot in an addKindAlias TARGET ("Sungrass.Seed") as a package
separator, derived "Seed", missed every registry, and fell into
Class.forName on the alias string — restore silently returned nil. The
resolver now tries the exact name against all four system resolvers BEFORE
the package/$-tail derivation (no behavior change for dot-free FQNs, whose
exact names never match a registry). Also Item.getEntityKind() during field
init (name/info getClassParam lookups run before the kind ctor arg lands)
reverse-looked-up the class registry — for the Seed framework (no
registerItemClass entry) that logged "Unregistered entry" 3× per instance;
the framework override answers "Seed" until itemKind lands instead.

Verification: tests/http_api/test_items_seeds.py 7/7 — descriptors ×9
(name/desc/alchemyKind/image/bag/price/actions), eat effects ×8 (buffs
observed headless), Rotberry blobs (Toxic+Paralytic via RPD.placeBlob) +
level-wide challenge warn + burn semantics, plant flow ×9 + the AC_PLANT
action path, Treasury SEED rolls, legacy FQN restores ×5 + tagged kind,
save round-trip through the real save path. Alchemy 42/42 (Rotberry.Seed →
PotionOfStrength brew), priest quest suite through the Moongrace.Seed
offering stage, mod sweep 7/7, android/desktop/html/headless compiles.
Known pre-existing (not seeds): the priest suite's ceremony check asserts a
"Blessed" class-name buff, which lua CustomBuffs never report.

## Glyphs & weapon enchantments batch design (2026-11-26, planned — not started)

The natural next slice: both are already buffs wearing item hats, with the
identical shape, so they convert as one batch.

Current state (both mirror each other):

- `Armor.Glyph extends Buff implements Bundlable, NamedEntityKind, Doom`
  (Armor.java) — 10 kinds, 545 lines; `Weapon.Enchantment extends Buff
  implements Bundlable, NamedEntityKind` (Weapon.java) — 11 kinds.
  Per-kind variance is ONE abstract hook: `defenceProc(armor, attacker,
  defender, damage)` / `proc(weapon, attacker, defender, damage)`; plus
  `name(...)` (localized, enchant names already resolve via
  `getClassParams(kind, "Name", 3 gender forms)`) and `glowing()`.
  Registries are `Class<?>[]` tables with `chances[]` weights rolled by
  `Glyph.random()` / `Enchantment.random()`.
- The item holds the instance in a public field (`Armor.glyph`,
  `Weapon.enchantment`, `@Packable`-serialized → nested Bundlable bundle,
  legacy CLASS_NAME FQN). desc-json carries the name string, matched via
  `Util.byNameFromList` against the Class[] table.
- `Viscosity` is the only one with state: an inner `DeferedDamage` buff
  (the same one sitting in the BuffFactory 10-list) — converting the glyph
  moves that buff to `scripts/buffs/DeferedDamage.lua` and shrinks the
  item-coupled-buff backlog to 8.
- Per-glyph mechanics all sit on proven lua surfaces: Charm ×2
  (Affection), Frost+ignite (AntiEntropy), Roots+the batch-20 "Armor"
  CustomBuff (Entanglement), CharUtils appear / MirrorImage data mob
  (Displacement/Multiplicity), heal+hunger (Metabolism),
  `RPD.placeBlob(ToxicGas)` (Stench), pure math (Bounce), damage + a
  Lightning visual (Potential — needs one `Effects.lightning` bridge),
  deferred damage (Viscosity). Est. 2-3 tiny `@LuaInterface`/bridge
  additions total.

Plan (one batch, seeds-shaped):

1. Framework: `Glyph(String kind)` / `Enchantment(String kind)`
   kind-parameterized ctors; the `Class<?>[]`+`chances[]` tables become a
   kind registry with weights from each kind's `desc.chance`;
   `random()` rolls kinds. Java keeps `onHeroDeath` (death-from-glyph
   badge + fail message) and the hook dispatch.
2. Kind scripts `scripts/glyphs/<Kind>.lua` / `scripts/enchants/<Kind>.lua`
   auto-register via the scripts scan (CustomItem/plants precedent);
   vanilla kind names = today's class simple names ("Bounce"…"Viscosity",
   "Fire"…"Luck"), so desc-json references need no regeneration.
3. Armor/Weapon call sites (`inscribe`, upgrade-churn reroll,
   `ItemUtils.inscribeRandomGlyph`, Stylus/ScrollOfEnchantment flows) go
   by kind. Bundle: `addKindAlias` for the 21 legacy FQNs — the
   seeds-batch exact-first `resolveByDerivedKind` fix is load-bearing
   (glyph names carry no dot, but the alias path is the same one).
4. Gates: battery — inscribe each kind by string, take a hit, observe the
   proc (buff/gas/teleport/mirror/roots/heal/deferred), reroll churn on
   upgrade, legacy FQN restore, glowing/name UI parity, mod sweep
   (mirror mods may bind glyph/enchant FQNs).

General mechanism: creating a NEW glyph / weapon enchantment after this
batch (mods included, zero java):

1. Ship `scripts/glyphs/MyGlyph.lua`:
   ```lua
   local glyph = require "scripts/lib/glyph"
   return glyph.init{
       desc = function()
           return {
               name   = "MyGlyph_Name",   -- string id or literal; maybeId'd
               glowing = { color = 0x8888FF, period = 1 },  -- or omit = white
               chance = 5,                -- weight in Glyph.random(); 0/absent
                                          -- = inscribe-by-kind only
           }
       end,
       defenceProc = function(self, armor, attacker, defender, damage)
           -- ... RPD.affectBuff / placeBlob / heal / teleport ...
           return damage                  -- the damage actually taken
       end,
   }
   ```
   Same shape for `scripts/enchants/MyEnchant.lua` with
   `proc(self, weapon, attacker, defender, damage)` returning
   true/false ("fired" — vanilla convention gates the durability/charge
   side effects). The scan auto-registers the kind; state per attached
   item goes through the item script state, per-hero side buffs through
   normal CustomBuffs (`scripts/buffs/*.lua`).
2. Reference it by kind string everywhere: desc-json `"glyph": "MyGlyph"`,
   `ItemUtils` inscribe flows, `RPD.item(...)`-style bridges. The random
   pool only includes kinds whose `chance > 0`, so rare/quest-only glyphs
   are just `chance = 0`.
3. Strings: `<Kind>_Name` ids (enchant: 3 gender forms, existing
   convention) resolve through StringsManager as usual — no java, no
   registry edits, no recompile.

Wave order vs the rest of the backlog: glyphs+enchants can run before or
after blobs wave 1 (Stench's gas works via today's `placeBlob`); running
it first shrinks the buffs backlog to 8 and touches none of the blob
machinery.

## Blobs batch design (Mike's ruling 2026-11-26: unique mechanics stay java, kinds go lua, addressed by string keys)

Today: `Map<Class<? extends Blob>,Blob>` (level.blobs), FQN-bundled (BLOBS
node → `Class.forName`), class-typed helpers (`Level
fillAreaWith/clearAreaFrom/blobAmountAt`, `Blob.seed(Level,cell,amount,Class)`,
painters `GardenPainter/MagicWellPainter/LaboratoryPainter`, PotionOfPurity
3-blob cancel). 15 concrete kinds: gases Toxic/Paralytic/Confusion/Miasma +
Fire/Freezing/LiquidFlame + Web/Darkness/Regrowth/Foliage + wells
WellWater/WaterOfHealth/WellOfAwareness/WellOfTransmutation + Alchemy.
Per-kind variance = `evolve()` override (per-covered-cell affect + custom
spread writes: Web/Regrowth terrain) + `use(BlobEmitter)` particle
factory/pour + tileDesc + onHeroDeath (`Doom`: Toxic) + cross-blob cancel
(Toxic↔Paralytic, purity).

Why not lua-authored `evolve()`: blob processing is the hottest periodic
workload in the game — the diffusion pass walks every level cell per blob
per tick, and per-covered-cell effects resolve chars (O(covered×actors)).
A lua-owned evolve loop would both run the hot loop in lua and let a mod
write an O(n²) walker that wedges the tick. Java stays the executor.

The split (Mike's refined ruling 2026-11-26: the line is COST, not
"uniqueness" — non-O(n²) mechanics are worth moving to lua):

- **Java keeps only the hot machinery**:
  - the full-level 4-neighbor diffusion pass (base `Blob.evolve`, O(area)
    per blob per tick) — the executor for the 4 gases
    Toxic/Paralytic/Confusion/Miasma;
  - the generic covered-cell walker (volume decay sweep + emitter
    plumbing + per-covered-cell dispatch + bundling) — the executor for
    the non-diffusing kinds (Darkness-style: the walk itself is O(area)
    branch-cheap, the real work is per covered cell);
  - cross-blob cancel pairs, hero-death (`Doom`) handling, char-at-cell
    lookup as a bridge.
- **Lua owns every cheap mechanic** — the per-covered-cell effect bodies
  of ALL kinds move to `scripts/blobs/<Kind>.lua` as `affect(cell, chr)`
  (and where relevant a bounded `spread(pos)` hook for the ×4 neighbor
  writes Fire/Regrowth/Web do — O(covered×4), not quadratic):
  gas poison/paralysis/confusion-vertigo effects, fire ignite + heap
  burning (via the existing `Item.burn` bridges), freezing, web
  sticking, darkness dim, regrowth grass growth, foliage garden
  heal/light, well effects, the alchemy pot's heap scan. Vanilla kinds
  become thin lua modules choosing a base executor by kind string +
  params — same overlay/override story as foods and seeds.
- **Blob kinds become string keys** like every other entity:
  registry kind → blob; the bundle stores `entityKind` (legacy FQN
  entries route through the standard `addKindAlias` + exact-first derived
  resolution — the seeds-batch fix is load-bearing here).
- **Perf guardrails**: lua hooks fire only for covered cells (volume > 0),
  never per level cell; no lua mob-list scans inside blob hooks (the
  char-at-cell bridge answers the only question hooks need); the SLOW
  SCRIPT watchdog covers wedges. Worst case for a script blob = the
  vanilla executor's cost.
- Level/painter call sites switch to kind strings (`blobPut`, painters,
  PotionOfPurity cancel by kind pair); `RPD.placeBlob(kind, cell, amount)`
  already speaks strings (ColdSpirit Freezing, Spinner Web, Rotberry.Seed
  use it today).
- Batch order: wave 1 = registry + executors + gases (diffusion in java,
  effects lua) + the easy field kinds (Darkness/Web/Freezing/Fire/
  LiquidFlame/Regrowth/Foliage); wave 2 = wells + Alchemy effect bodies
  (heaviest java coupling — item transmutation swaps, brewing inventory
  interaction — port last, kinds string-keyed from wave 1).

## End-state classification (2026-11-27, Mike's principle: only computation-expensive code stays java)

Everything below is the COMPLETE accounting of java that remains once the
planned batches (glyphs+enchants, 8 buffs, small carve-outs, blobs waves
1-2) have run. Java holds exactly four kinds of code:

1. **Computation-expensive (the rule)**:
   - blob diffusion pass (full-level 4-neighbor, the 4 gases' executor)
     and the covered-cell walker/dispatch;
   - the tick engine and AI state-machine dispatch (every mob step);
   - FOV / level generation;
   - particle emitters and all rendering/effects (BlobEmitter pours,
     sprite layers, Lightning-class visuals);
   - the hero act loop.
2. **FFI / structural — the bridge itself, not a mechanic** (lua cannot
   replace its own binding layer): kind frameworks (`Food`, `Potion`,
   `Scroll`, `Ring`, `Wand`, `Key`, `Bag`, `MeleeWeapon`, `KindOfBow`,
   `MissileWeapon`, `Arrow`, `Armor`, `ClassArmor`, `Seed`, `Glyph`,
   `Enchantment`, the two blob executors), factories/registries/scripts
   scans, bundle machinery (`@Packable`, aliases, derived resolution),
   `ItemStatusHandler` unknown-name machinery, journal/heaps storage
   plumbing, AI-state classes (`Hunting`, `Fleeing`, …).
3. **UI/window-coupled** (`Codex`, `SpellBook`,
   `BlackSkull(OfMastery)` WndChooseWay flows, `WndChasmJump`, inventory
   selection windows behind scroll/upgrade flows). Not cost — blocked on a
   lua window bridge, which now has a design: the `ScriptedWindow` class +
   `window.lua` (see the Lua windows design section). With it these kinds
   move and this layer shrinks to the HUD/scenes (rendering/cost, layer 1).
4. **Platform-coupled / explicit rulings**: `ServiceManNPC` (ads
   machinery), accessories (cosmetic avatar slots — hats/masks, no
   mechanics, not entities), `Gold` (core currency plumbing), `Door.leave`
   heap guard (player tactic — ruled untouchable).

Cheap but still-java at the time of writing, queued to move:
- the 8 portable item-coupled buffs (Necrotism, RageBuff, the
  mechanics/Moongrace buff, the 5 quest/ring auras) — all O(1) event
  hooks;
- `Hunger` — O(1) per tick, hero-scoped; the earlier stays-java ruling
  was coupling-based, re-opened by the cost principle (hero-engine
  flavored: realtime mode, class modifiers — Mike's call);
- `Pickaxe`, `Carcass`, `ChaosStaff` — O(1) mechanics; fuse routing
  already lives in ItemUtils;
- glyph/enchant batch (designed above), then blobs waves 1-2 (designed
  above).

Completion queue: glyphs+enchants ✓ → 8 buffs (+Hunger if ruled - no
ruling, Hunger stays) ✓ → Pickaxe/Carcass/ChaosStaff ✓ (Carcass ruled
stays) → blobs wave 1 ✓ → blobs wave 2 ✓. DONE (2026-11-27): every
entity kind is json/lua and java is exactly layers 1-4 above; the
remaining moves are the optional layer-3 shrink via the ScriptedWindow
bridge (below) and Carcass on a future dynamic-kinds ruling.

## Glyphs & enchantments SHIPPED (2026-11-27)

The design above ran as planned: `Glyph`/`Enchantment` are kind-parameterized
frameworks (`Armor$Glyph(kind)` / `Weapon$Enchantment(kind)`), the 10+11
java classes are deleted, kind scripts live in `scripts/glyphs/` +
`scripts/enchants/` (auto-registered by a ModdingMode scan; random-pool
weights = each script's desc `chance`, absent = inscribe-by-kind only).
Names ride the framework defaults (`<Kind>_Txt` for glyphs via maybeId,
the 3-form `<Kind>_Name` getClassParams for enchants, TXT_NAME computed
lazily since the ctor must not read strings), glowing colors parse from
desc into cached `Glowing` instances (period default 1f = the
Glowing(color) semantics). Bundle: nested glyph/enchantment nodes carry
entityKind + getEntitySystem "glyph"; a new "glyph" resolver (FIRST in
RESOLVER_PRIORITY, the sets are disjoint) serves both frameworks - legacy
FQN nodes derive their simple name into the resolver, no aliases needed.
Vanilla weights verbatim: enchants Fire 10, Poison 10, Death 1, Paralysis
2, Leech 1, Slow 2, Swing 3, Piercing 3, Instability 3, Horror 2, Luck 2;
glyphs all 1.

Hooks: `defenceProc(self, glyph, armor, attacker, defender, damage)` /
`proc(self, enchant, weapon, attacker, defender, damage)` - the parent
glyph/enchant arrives as arg 2 and doubles as the damage/heal src exactly
like the java `this` did. Instability rerolls via the bound
`RPD.Enchantment:random()` kind chain (Boomerang exclusion preserved).
DeferedDamage moved to `scripts/buffs/DeferedDamage.lua` (the pending
amount rides the buff level; the glyph script creates it and postpones the
first tick; hero death goes through the CustomBuff Doom onHeroDeath hook -
the java buff had no Doom path and composed the fail inline, same
messages). New bridges: `Lightning.boltBetween(from, to)` (Potential),
Char death/resist sites took `Weapon.Enchantment.KIND_DEATH` kind
constants, MissileWeapon boomerang reroll went kind-string, Char gas
immunity string. ItemUtils.inscribeRandomGlyph compares kinds.
Verification: tests/http_api/test_glyphs_enchants.py 8/8 (registry
weights, name/glow parity incl. RU locale in-session comparison, every
kind's proc via direct defenceProc/proc probes with roll-gated trials +
ring-3 staging, two real-combat E2Es, legacy FQN nested-bundle restores,
double save round-trip).

## The 8 item/quest-coupled buffs SHIPPED (2026-11-27)

Necrotism, RageBuff, RatterAura, RatKingAuraBuff, HeartOfDarknessBuff,
OneWayLoveBuff, OneWayCursedLoveBuff, Moongrace → `scripts/buffs/<Kind>.lua`
(CustomBuff via the scan; ~10 java classes out incl. the dups). Kind
strings change from `artifactBuff<Name>` to the plain script kind - kind
queries updated where they were load-bearing (Rat.lua/Albino.lua ratter
flee now query "RatterAura"; Charm.lua + CharUtils charmDurationFactor now
actually SEE the DriedRose buffs - the old plain-name queries silently
missed the prefixed artifact kinds, flagged as behavior restored). Buff
factory RAGE/MOONGRACE/RAT_SKULL_RATTER_AURA constants retired.
NecromancerArmor seeds Necrotism through `affectBuff(user,"Necrotism")` +
`level(1)` + `loadScriptData(serpent.dump({left=...}))` - the java
set(duration, i) split into level = iteration (packed) and script-data
left (acts). Mob.makePet/CharUtils statics serve the aura procs from lua.
Verification: tests/http_api/test_item_buffs.py 7/7 (attach by kind x6,
RageBuff double-damage + sourced-sticks + unsourced-permanent-inert
(java permanent() deactivates the actor - the arrow rage never acted),
RatKingAura pet-on-hit, HeartOfDarkness pet-spirit-on-defence, Necrotism
drain + spread, Moongrace skill trickle + move-detach, legacy FQN
restores incl. the CorpseDust.UndeadRageAuraBuff alias).

## Pickaxe + ChaosStaff SHIPPED; Carcass stays java (2026-11-27)

Pickaxe → `scripts/items/Pickaxe.lua` (CustomItem, the RemixedPickaxe
mod script as the template): vanilla mining (WALL_DECO→WALL + DarkGold in
CavesLevel/CavesBossLevel only, TIME_TO_MINE 2), bloodStained in script
data (Blacksmith.lua getBoolean flow unchanged), BLOODY glow, STR 14,
not-upgradable. The live quest already gifted the lua RemixedPickaxe, so
the java class was legacy-save compat; kind "Pickaxe" + addKindAlias from
the quest FQN.

ChaosStaff → `scripts/items/ChaosStaff.lua` on the Wand framework
(registerItemKind("ChaosStaff", Wand::new); the class-served wand with
the Class.forName restore is served by the kind registry now). The chaos
charge counter rides script data; the Wand framework gained
ownerTakesDamage/ownerDoesDamage kind hooks + lua-data persistence
(saveData/loadData node, MeleeWeapon pattern). The zap does
ChaosCommon:doChaosMark(cell, 10+level*10+charge) then the 10% roll
(die/makePet/clone-spawn/teleportAway - the java case 4 Potion.heal was
unreachable: Random.Int(0,4) never returns 4, the branch died with the
class). ItemUtils.chaosFuseResult news the kind via itemByName.

Carcass STAYS JAVA - the doc's O(1) estimate was wrong about it: it is an
Actor item (own act()/ttl decay/heap replace), carries a @Packable live
Char reference, has a dynamic composite entity kind ("Carcass of <Mob>"
that itemByName prefix-matches), and its reanimate flow drives the pet
machinery. Migrating it means new engine surface (dynamic kinds +
item-actor + packed Char ref by id) disproportionate to one quest item.
Re-open only with a ruling that wants mods to author carcass-like items.

## Blobs wave 2 SHIPPED (2026-11-27) — the completion queue is DONE

The last 5 blob kinds (WellWater, WaterOfHealth, WaterOfAwareness,
WaterOfTransmutation, Alchemy) are scripts; every entity kind is
json/lua now. ScriptBlob gained mode `"well"`: the water cell (`pos`) is
derived from the first covered cell on restore and moved by `seed()`,
evolve persists the single cell and dispatches `after` per tick (the
journal rides the script, visibility-gated exactly like the java
original - Journal dedupes by feature+depth, so a drank-but-visible well
re-adding its entry is preserved). The well bump entry is the java
`affect()` (well.lua's `getBlobByName(...):affect()` call shape
unchanged): it dispatches the script's `affect(self, blob)` hook and
consumes the water when the hook answers true. `after` now receives the
covered cells array - Foliage dropped its O(area) per-tick lua scan,
Alchemy (mode "persist", no affect hook) journals from it. The brew flow
is the script's `affectCell(cell)`, called DIRECTLY by pot.lua via
`require "scripts/blobs/Alchemy"` - the flow needs no blob state, and
this fixes the wave-1 pot.lua regression (`"Alchemy":transmute(pos)` was
a string-method call; every pot bump threw since wave 1).

FFI (sandbox-blocked instanceof + java.util iteration, the same line as
the factories): `ItemUtils.heapSeedChances(heap)` returns the per-seed
brew weights (null on a non-seed heap) and
`ItemUtils.transmutationClass(item)` returns the transmutation
instanceof ladder as a string ("MeleeWeapon"/"Scroll"/"Potion"/"Ring"/
"Wand"/"Seed"/null); the reroll/pair mechanics live in the kind script.
wellbase.lua (`scripts/lib/wellbase.lua`) holds the shared affect
plumbing (hero first, then the heap swap shape) - the default hooks are
COPIED into the kind table because LuaScript.hasMethod reads raw keys.

Behavior flag: a melee weapon whose kind has no transmute pair used to
dry the well AND toss the item (java cleared before returning null);
now it keeps the water like every other non-transmutable item - the
documented regression-fix semantics extended to the edge case.

Verification: tests/http_api/test_blobs_wells.py 11/11 (kind registry,
WellWater swallow, health well hero heal+uncurse+consume / DewVial fill /
junk toss with water kept, awareness buff + secret-door reveal,
sword→mace with level + levelKnown carried, ScrollOfUpgrade↔WeaponUpgrade,
PotionOfStrength→Might, junk rejected, alchemy brew via the script AND
via the real pot.lua bump path with Statistics counter, no-brew guards,
legacy FQN restores x5, save roundtrip incl. reload + drink after
reload), mod sweep 7/7, 4 platform compiles.

Luaj traps hit (all documented in-script now): statics need COLON calls
(`Splash.at(...)` = "userdata expected", `Splash:at(...)` works - the
receiver is dropped; single statics can't take the receiver, hence
`Potion:heal` and NOT `Potion.heal`); `weapon:upgrade(n)` resolves to
the boolean overload (+1, not +n) - loop the no-arg upgrade(); java
arrays index 1-BASED from lua (`flags[terr + 1]`) but java Lists are
0-BASED (`heap.items:get(index - 1)`); `Heap.pos` is a public FIELD -
`heap:pos()` tries to call the number.

## Blobs wave 1 SHIPPED (2026-11-27); wave 2 shipped same day

10 of 15 kinds are scripts now (ToxicGas, ParalyticGas, ConfusionGas,
MiasmaGas, Fire, LiquidFlame, Web, Darkness, Regrowth, Foliage) on
`ScriptBlob` - the kind-parameterized executor. The split follows the
ruling: java keeps every O(area) walk (4-neighbor diffusion, decay,
persist, the two fire walkers, the Toxic↔Paralytic cancel pair - all
verbatim from the deleted classes) and dispatches each tick's covered
cells to the script as ONE batched `affect(self, blob, cells)` call
(cells = java int[], 1-based) - a kind hook costs one invocation per tick
regardless of cloud size. `after(self, blob)` runs once per tick when
volume > 0 (Foliage journal/shadows); `onHeroDeath` (Doom) serves the
ToxicGas death report. `BlobEmitters.configure(kind, emitter)` keeps the
pours in java (rendering layer). Blob kinds are string keys: Level.blobs
is kind-keyed, blobPut/blobAt/fillAreaWith/clearAreaFrom/blobAmountAt
take kind strings, BLOBS bundle nodes carry entityKind resolved by a new
"blob" entity resolver (legacy FQN keys derive their simple name - no
aliases), RPD.Blobs.<Kind> are strings and Blob.seed speaks kinds
(ScriptBlob:burn is the shared Fire.burn bridge). Freezing stays a java
static helper (it was never a Blob subclass). Verification: ToxicGas
staged live through the new engine (gas forms, drains hero + golem over
ticks), all 4 platform compiles green, full battery round + mod sweep
green (Remixed-Additions revampedCommon Blobs table switched to kind
strings like the engine one).

## Lua windows design (2026-11-27 — escape path for the UI/window-coupled layer)

Feasibility: mostly built already. `luajava.newInstance` constructs real
scene2d windows from lua in production today (`scripts/lib/itemSelector.lua`
builds WndBag with mode+title; Stylus/ArmorKit/CurseItem consume it
cross-platform), and `RemixedDungeon.luaCallByGlobalId(callbackId, args…)`
is a GENERIC lua-callback dispatcher in the platform layer —
`LuaWndBagListener` is just one consumer of it. Windows run on the game
thread (same thread as every lua hook), so no threading bridge; headless
no-ops windows and the CI harness already consumes callbacks directly
(`_G.ItemSelectionCallbacks`, `GameScene:handleCell`).

What is missing — ONE generic bridge class:

- `ScriptedWindow`: constructed from a lua spec table
  (`{title, text, options = {...}, icon, rows}`), builds the scene2d
  widgets in java, dispatches each button/index through
  `luaCallByGlobalId(index, …)`. One class covers the
  WndOptions / WndStory / WndChooseWay dialog shape — which is exactly
  what makes Codex, SpellBook and BlackSkullOfMastery window-coupled
  (WndChooseWay is icon + text + 2 buttons). Grows optional row types
  (item grids, input fields) incrementally if mods demand.
- `scripts/lib/window.lua`: spec builder + callback-id bookkeeping (the
  `_G.ItemSelectionCallbacks` pattern generalized).

With that bridge the window-coupled kinds become movable: their flows
re-express as kind-script calls (`showWindow{...}` + a callback hook), the
java dialog classes delete, and the end-state layer 3 shrinks to the HUD
and scenes — which stay java as the rendering/cost layer regardless. Scope
is modal dialogs only, not a free-form UI kit; TeaVM registers the bridge
class like the LuaWndBagListener precedent.

## Wnd migration round 1 SHIPPED (2026-12-01) — the ScriptedWindow bridge + WndChooseWay to lua

The Lua windows design is built, scoped to the choose-way dialog:

- `ScriptedWindow` (`com.nyrds.pixeldungeon.windows`, `@LuaInterface`): built
  from a lua spec table (`title`, `icon` = Item, `text`, `highlight`,
  `width`, `buttons = {{label, full}}`, `callback`); java builds the scene2d
  widgets, each button hides the window and dispatches its 1-based index via
  `GameLoop.callWindowCallback` (reads `_G.WindowCallbacks`, one-shot like
  the item selector).
- `scripts/lib/window.lua`: `window.show{...}` — spec builder + callback-id
  bookkeeping (counter ids, not `#table`, so freed slots never collide).
- `scripts/lib/chooseWay.lua`: the WndChooseWay logic (way desc, LICH
  remain-necromancer swap, cancel) as `chooseWay.show(chr, item, way1, way2)`;
  TomeOfMastery, BlackSkullOfMastery and TenguLiver call it. `RPD.MasteryItem`
  binds the completion entry point.
- The java `WndChooseWay` is deleted (no main or mods-mirror lua reference;
  an unreferenced-by-name audit also removed `WndLibraryEntry` and
  `WndPortalWarning`). `WndOptionsLua` stays: Remixed-Additions names it.

Verified live (desktop, `tests/http_api/window_compare.py`) against the java
original before deletion: the lua window was pixel-identical (0 differing
px, 160x109 and 160x139); button presses run the mastery completion, the
BlackSkull swap and cancel; `/debug/window_click` presses buttons,
`/debug/open_window?wnd=chooseway_lua[_lich]` opens the dialog.
Mod sweep 7/7. html and android not run this round.

Trap for the next round: a lua table passed to java arrives as `LuaTable` -
read strings with `tojstring()` (`optstring` wants a `LuaString` default),
userdata with `isuserdata()` before `touserdata()`.

## Wnd migration round 2 SHIPPED (2026-12-01) — row spec on the VBox/HBox pair

`ScriptedWindow` no longer places widgets by hand: the spec is a vertical
box of rows, a row is a widget or `{ h = { widgets... } }` (a horizontal
box, nestable). The full spec is documented in the header of
`scripts/lib/window.lua` (`window.show` / `window.build` = without showing).
Widgets: `text` (size/highlight/color/maxWidth), `icon` + `title` (item
title bar), `image` (+ `title`), `button` (width number | `"half"` |
`"auto"` | full; `enabled`). Window knobs: `width`, `padX`, `gap`,
`valign`, `padBottom`; row knobs: `align`, `gap` (default 0), `dx`.

Migrated and their java classes deleted, each pixel-identical to the java
original before deletion (0 differing px):

| lua | was | exercises |
|---|---|---|
| `scripts/lib/chooseWay.lua` | WndChooseWay | item title bar, highlighted text, two half-width buttons + full cancel |
| `scripts/windows/tilesKind.lua` | WndTilesKind | centered rows, image, auto-size buttons spread with `align="width"` |
| `scripts/windows/weightBalance.lua` | WndBalance | `padX`, conditional buttons, `dx` row |

Bridges for what lua cannot do: `ItemUtils.imbueWeapon` (Weapon.imbue is a
field), `Dungeon.tilesQuestionAsked` / `Dungeon.applyTilesMode` (prefs +
isometric mode). The InterlevelScene hook builds the tiles-kind window with
`tilesKind.make()` because that scene adds windows itself.

Box facts that cost time (keep for the next windows):

- `VBox._measure` always sets its height to sum(row + gap) INCLUDING a
  trailing gap and overrides any height set on it; the window height is
  `(int)(childsHeight + padBottom)` - trim with a negative `padBottom`.
- `IconTitle` measured at construction is 22px (label font metrics not
  normalized); after a later layout it is 18px with the label at y=9. The
  java windows reserved 22 and rendered 18 - `TitleBar` does the same
  (`height()` reports the reserved height).
- An `HBox` reports its children's width plus a trailing gap too: a
  `center` row of one 116px child in a 116px box lands 1px left. Prefer
  left rows with `padX`.
- Java statics are colon-called from lua (`RPD.Dungeon:applyTilesMode(x)`);
  a dot call hands the first argument as self.

## AI states + the last buffs (2026-12-03)

**ThiefFleeing → `scripts/ai/ThiefFleeing.lua`** (first java AI state
migrated; the other 12 core states are benchmark-gated, bd xc7y). The
mob-specific shape: flee with the loot while the enemy is seen, rage into
Hunting when cornered. `MobAi.seekRevenge` became a `public static
@LuaInterface` method so the lua `gotDamage` hook can reuse the shared
revenge policy (it uses no instance state; `chooseEnemy` made static for
the same reason). Old saves store java states' all-caps tags
("THIEFFLEEING"); `CustomMobAi` now resolves `scripts/ai/<tag>.lua`
case-insensitively (exact match first, then a directory scan) so the same
tag keeps serving the migrated script on case-sensitive asset filesystems.
Live-verified: spawn/notice, blocked-flee rage parity, damage → seekRevenge
→ HUNTING, level save/restore round trip, sweep 7/7.

**Hunger → `scripts/buffs/Hunger.lua`** (the last buff in
`BuffFactory.initBuffsMap`; the kind scan now serves it via CustomBuff).
Model facts worth keeping:

- The thresholds live in `BuffFactory.HUNGER_HUNGRY (280)` /
  `HUNGER_STARVING (400)` — java and lua share one source
  (`RPD.BuffFactory.HUNGER_*` from scripts; `RPD.Buffs.Hunger` is the kind
  string now, like every other entry in that table).
- The per-instance state (`hungerLevel`) rides the module instance's
  `self.data` table (serpent-persisted via the buff lib's
  saveData/loadData). The `buff` argument script functions receive is the
  java CustomBuff object and carries no lua fields — writing `buff.data`
  fails with "cannot set data for userdata"; the lib's getProperty/
  setProperty helpers are also not reachable on the per-parent module
  instance, so scripts touch `self.data` directly (Necrotism precedent).
- Java reads the model through four fixed-arity CustomBuff bridges
  (`satisfy(float)`, `isHungry()`, `isStarving()`, `getHungerLevel()`) —
  varargs lua→java calls drop trailing args, so the bridge is fixed-arity
  on purpose. `Char.hunger()` returns the CustomBuff (a shared script-less
  dummy, `BuffFactory.hungerDummy()`, for non-heroes/NO_HUNGER — bridges
  no-op on it).
- `hungerLevel` was never persisted by the java class either
  (BundleHelper packs only base Buff fields), so restore-to-0 is unchanged
  behavior, not a regression.
- Old bundles' "Hunger" buffs resolve through the scripts/buffs kind scan
  with no alias work (same mechanism as every migrated buff).
- Mod-compat notes: `RPD.Buffs.Hunger` as a class object broke with the
  deletion — shipped scripts that read `RPD.Buffs.Hunger.HUNGRY/STARVING`
  (fish items, WaterOfHealth, RemixedPickaxe) were repointed at
  `RPD.BuffFactory.HUNGER_*`, and the Remixed Additions / The epic dungeon
  mirror checkouts got the same treatment (their `immunities():add(RPD.
  Buffs.Hunger)` call sites now pass the kind string, which actually makes
  the CustomBuff immunity check match). Verified with a new permanent
  battery `tests/http_api/test_hunger_buff.py` (model functions, Hero.eat
  bridge, 60-tick accumulation on depth 2, starving damage over 120
  ticks) plus the item_buffs battery 7/7.

## AI states benchmark (bd xc7y gate, 2026-12-03 — PASSED)

`tests/http_api/benchmark_ai_states.py`: N=120 rats staged in a ring on
Prison depth 2, 400 turns via the real turn flow (`wait_ticks` =
`spendAndNext`), identical protocol per configuration:

| config | turns/sec | note |
|---|---|---|
| java Hunting (converges to java Wandering) | 262 | baseline |
| scripts/ai/Kite.lua (sustained lua act, verified 120/120 Kite after 400 turns) | 262 | 1.00x |
| scripts/ai/ThiefFleeing.lua (full-lua act; caged rats rage out to Wandering — faithful java parity, so this measures the dispatch + first acts) | 266 | 0.99x |

Verdict per Mike's decision rule: lua state act cost ≈ 1.0x of java
(gate 1.2x) — **the scripts/ai family migration is unblocked**. Turn
cost is dominated by pathfinding; one luaj act call + a few boundary
crossings per mob-turn are noise. Allocation: no measurable young-GC
delta in any config over the timed window.

Measurement caveats worth keeping: staged rats must get a real
`setTarget` or the lua states fall through on tick 1; fleeing states
corner themselves against level bounds and hand off to
Hunting→Wandering — that is java-faithful behavior, not script churn,
so sustained-lua evidence comes from the Kite config.

## AI states family (2026-12-03, SHIPPED — bd 7olm)

All 12 stock states are `scripts/ai/<Name>.lua` now; the java classes and
the `registerAiState` block are gone — `getStateByTag` serves every state
via CustomMobAi. MobAi stays as the shared-policy framework
(`seekRevenge`, `chooseEnemy`, `chooseNearestChar`, `huntEnemy`,
`returnToOwnerIfTooFar` are public static @LuaInterface so lua states
reuse them; their internals resolve states by tag strings, never
`.class`).

Port notes worth keeping:

- The states are faithful line ports; the per-state quirks (Guard's post
  cell riding getTarget, KillOrder's missing early-return after the
  dead-enemy hand-off, ThiefFleeing's rage-on-block) are preserved as-is.
- `instanceof <StateClass>` checks became tag comparisons
  (`"Sleeping".equalsIgnoreCase(getState().getTag())` — old saves may
  carry the all-caps java tag while CustomMobAi answers the resolved
  script name); the 33 external `getStateByClass(X.class)` call sites
  became `getStateByTag("X")`.
- `RemoteControlled`'s mob-only guard uses `me.getKind` (Mob-only
  method) as the lua-side proxy for the java `instanceof Mob`; guard the
  humanoid item-use branches with `me.isHumanoid and me:isHumanoid()`
  (Hero is a Char, has no isHumanoid).
- `ControlledAi` distinguishes Move/Attack actions via
  `curAction:getClass():getSimpleName()` (no instanceof from lua).
- `Horrified`'s `source instanceof Char` became
  `CharUtils.sourceChar(src)` (valid Char or the dummy).
- `MobItemAi` is bound in commonClasses (`RPD.MobItemAi:tryUseItem(me,
  RPD.MobItemAi.Context.X)`); `MobItemAi.tryUseItem`, `Mob.isHumanoid`,
  `Dungeon.observe`, `Char.curAction` (lombok accessors) gained
  @LuaInterface.
- Verified live on the headless harness: spawn→Sleeping, hurt→Hunting,
  terror→Horrified (+act persistence), Amok→RunningAmok (+act), Guard
  hold+status, MoveOrder step, KillOrder engage/hand-off, thief flow,
  level save/restore round trip across states, zero script errors in
  the logs; benchmark re-run on the all-lua engine: 264-270 turns/sec,
  no GC delta (same as pre-migration); item_buffs 7/7, hunger 4/4;
  sweep 7/7.

## Heroes batch (2026-12-04): HeroClass + HeroSubClass enums → data registries (bd y2b7)

The last gameplay-identity entity family went data, per Mike's ruling
(heroesDesc json + scripts/heroes lua hooks, enums become name-resolving
registries). Both `HeroClass` (NONE..DOCTOR) and `HeroSubClass`
(NONE..GUARDIAN) are now regular classes; the 22 vanilla kinds load from
`heroesDesc/<Kind>.json` (both families share the dir; an entry with
`subClassOf` is a subclass def, everything else is a class def). NONE for
both is a built-in registry member with no json (marks "no game" / "no
subclass"). Mods add playable classes/subclasses by shipping
heroesDesc/<Kind>.json (+ scripts/heroes/<Kind>.lua for powers); mod kinds
append after the vanilla registry order.

Json keys - classes: `title` (string id), `perks` (string-array id),
`armorKind`, `masteryBadge` (Badges.Badge enum name), `gender`
(FEMININE|default MASCULINE), `tag` (save-file key; default lowercase kind,
HUNTRESS carries its forever-"ranger"), `tomeGivesMastery` (default true;
false on NECROMANCER/GNOLL/DOCTOR/PRIEST - the Tome serves only classes
without their own mastery item), plus the four sets
`immunities/resistances/forbiddenActions/friendlyMobs`. Subclasses:
`subClassOf` (parent class kind - also drives `getSubClasses()` on the
class, replacing the four hardcoded class→ways copies), `title`, `desc`,
`armorKind`, sets. `classIndex()` = registry order - 1 (NONE=-1): the
avatar sprite frame + GamePreferences.lastClass indices are stable because
vanilla order is the old enum order. `values()`/`valueOf()`/`random()`
preserve enum semantics (valueOf throws on unknown, exactly like before);
`name()`/`toString()`/`getEntityKind()` = kind; identity comparison
(`== HeroClass.GNOLL`) keeps working via the static vanilla constants.

Behavior = CharModifier script dispatch, mirroring the Buff pattern: each
hook is `script()==null → java default` else `runOptional("hook",
default, ...)`. Hook keys match the method names (`drBonus`, `stealthBonus`,
`speedMultiplier`, `hasteLevel`, `defenceSkillBonus`, `attackSkillBonus`,
`defenceProc(self,cls,defender,enemy,damage)`, `attackProc(self,cls,
attacker,defender,damage)`, `damage` (= charGotDamage, self,cls,dmg,src,
target), `afterDamage`, `regenerationBonus`, `manaRegenerationBonus`,
`charAct`, `spellCasted`, `dewBonus`); scripts/heroes/<Kind>.lua returns
`hero.init{...}` (scripts/lib/hero.lua - the hooks table verbatim; a
missing FILE is the normal no-powers case). 14 vanilla kinds carry
scripts: PRIEST (undead/demon proc + reduction), DOCTOR (BoneSaw accuracy
gate + yell), HUNTRESS/ELF (dew +1, ELF haste 1), and the ten powered
subclasses (GLADIATOR combo, BERSERKER Fury-below-40%, BATTLEMAGE wand
charge regen + charge-count bonus damage, SNIPER mark on ranged hits,
SHAMAN 1/4 wand zap + dew, ASSASSIN unseen backstab, GUARDIAN shield
reflect, WITCHDOCTOR ManaShield-on-cast, WARDEN dew, SCOUT haste). The
engine == comparison sites (sprint, awareness, missile STR, wand charge,
exp-on-kill, level-up perks, LICH resurrection, sprite descriptors, ...)
STAY java keyed on the vanilla constants - they are engine
special-cases, not class powers.

Loadout stays in `hero/initHeroes.json` (gear/quickslots/str/hp/sp/
magicAffinity, `allowed()` gate = an entry exists) - the ruling's
heroesDesc list is identity only; the four identity sets were STRIPPED
from initHeroes.json + initHeroesDebug.json (ELF Roots, GNOLL
forbidden/friendly, the whole LICH entry). Save format unchanged:
`class`/`subClass` name strings + affinity + the four set arrays under the
same keys - old saves restore by name through the registries; unknown
subclass name still falls back NONE, unknown class name still throws
(pre-existing). Badges: the three per-class/subclass switches
(validateMastery/validateBossSlain ×2/validateVictory) became
`Badge.valueOf("<PREFIX>" + kind)` name lookups with the enum-missing
fallbacks (BOSS_1_SLAIN_PRIEST keeps its transposed constant - badges
persist by name). MasteryItem.tomeGivesMasteryTo + TomeOfMastery.lua's
noMastery/waysByClass + classWnd.lua SUB_CLASSES + FactorySpriteGenerator's
validity/armor switches + TenguLiver/BlackSkullOfMastery way lists now all
read the registry data (`tomeGivesMastery()`, `getSubClasses()`,
`classArmor()`); the four copies are one. PlayTest×3 use HeroClass.random();
Utils.randomEnum died. New @LuaInterface: Wand curCharges(int)/maxCharges/
affectTarget/zapCell, CharUtils.comboHit, QuickSlot.refresh,
Char.skillLevel/getActiveWeapon/getSecondaryWeapon, ItemUtils.isMeleeWeapon/
isWand. Drive-by: html ModdingMode gained getInputStreamBuiltIn (the
accessory round forgot the html twin - pre-existing red).

Modding notes: a mod class needs a heroesDesc/<Kind>.json, an
initHeroes.json section (the editor edits it; mod overlay = whole-file
override as before) and an avatars.png column (ClassShield frames by
classIndex); heroesDesc jsons edit through the mod editor's generic json
fallback. Registry scan = ModdingMode.listResources("heroesDesc") so mod
kinds merge automatically.

Verified headless (debug rig): registry enumeration (order/tags/classIndex/
allowed/titles), subclass map via getSubClasses (WARRIOR=GLADIATOR+
BERSERKER ... GNOLL=WITCHDOCTOR+GUARDIAN), LICH 10 immunities + ELF Roots +
GNOLL sets from json, tome flags, mastery badges, PRIEST E2E (real
Char.attack chain on a skeleton: proc + reduction exact: attackProc 20→25,
charGotDamage 20→15, non-undead 20→20), DOCTOR -5, ELF/HUNTRESS/WARDEN/
SHAMAN dew 1 + ELF/SCOUT haste 1 + WARRIOR 0, BERSERKER Fury raised by
afterDamage below 40%, GUARDIAN shield reflect (rat 8→2, damage taken
unchanged), BATTLEMAGE 5→7 with charge 1→2 regen + no-op on non-wand,
SNIPER mark gated on ranged, ASSASSIN unseen 10→14, WITCHDOCTOR
ManaShield-on-cast, SHAMAN wand zap landed through the real wand script
(8→5 after 11 rolls), MasteryItem.choose completion (subclass set + tome
consumed), HUNTRESS fresh-game→descend→reload restore by name (gender 2),
valueOf unknown throws / subclass unknown throws (restore falls back
NONE). Suites: doctor 7/7, all_spells green, blood 6/6; priest_spells
9/10 with a stale pre-existing assertion FIXED (weapon check expected the
java __className; weapons are MeleeWeapon-framework kinds since the items
batches - now checks entityKind); the remaining pre-existing priest
ceremony-class-name check unchanged.

## Item framework fold, slice (a): Artifact/Ring/UsableArtifact -> EquipableItem (2026-12-04, bd z98f)

Mike GO 2026-12-04 on folding the remaining java item frameworks into two
bases (EquipableItem for the equipable families, Item root for the
rest; slices z98f/a, i3pa/b, iph1/c, 6sds/d, f58f/e). Slice (a) shipped:
Artifact (36L), Ring (273L) and the dead UsableArtifact (12L) are gone;
EquipableItem carries the whole ring family behind kind != null guards.

Shape: ring kinds are registered as kind-parameterized factories
(ItemFactory.registerItemKind, kind -> new EquipableItem(kind), 14 kinds
incl. the always-known Frost/StoneWalking). `isRing()` (kind != null)
replaces `instanceof Ring`; every ring method guards on it and takes the
plain base path for weapon/armor instances (their folds land in slices
b-d). The un-ID machinery moved verbatim as EquipableItem statics
(initRingGems/saveRingStatus/restoreRingStatus/isRingKindKnown/
allRingsKnown) - ItemStatusHandlerKinds stays java, kind-keyed, legacy
"class com.watabou...rings.<Kind>" bundle keys untouched, so old saves
and the Dungeon save/restore call sites resolve identically. EquipableItem
slot() went concrete (ARTIFACT default; weapon/armor subclasses still
override). KindRingBuff retargeted to EquipableItem (ring() resolves via
isRing()); Bones dropped its dead `instanceof Artifact && !instanceof
Ring` clause (no Artifact-but-not-Ring instance existed); ItemUtils
transmutationClass ring branch is kind-based; Dungeon/Badges/desktop
AlchemyWindowLauncher/FactorySpriteGenerator retargeted. Lua contract
unchanged: same hooks (desc/random/afterEquip/doPickUp + the KindRingBuff
queries), scripts/lib/ring.lua untouched.

UsableArtifact was fully dead: nothing registered or instantiated it;
SpiderCharm.lua defines its own SpiderCharm_Use.

Verified: desktop/android-fdroid/headless/html compile; battery
test_alchemy (7 fails = the bd x47s pre-existing carcass set, exact
signature match, no causal path - carcass is CustomItem-based and
untouched), test_items_batch5 5/0 (incl. legacy FQN saves), test_item_buffs
7/0, test_all_spells green, test_doctor_spells 7/7, test_blood_transfusion
6/0, test_level_navigation all-pass; mod sweep GATE PASS 7/7 (Remixed Additions 177, RPG 137, epic dungeon 403, Conundrum 126, D.U.N.G.E.O.N 128, Maze 136, Faith 131 kinds - 0 ctor fails, 0 silent class fails).

## Item framework fold, slice (b): the weapon family -> EquipableItem (2026-12-04, bd i3pa)

KindOfWeapon (44L), Weapon (428L incl. the Enchantment nested class),
MeleeWeapon (510L), KindOfBow (127L), MissileWeapon (423L), Arrow (122L),
Dart (46L) are gone - all weapon kinds are kind-parameterized
EquipableItem factories dispatched by a FAMILY field read from the kind
script desc (Mike ruling: no hardcoded kind lists in java - "item data
should contain its kind"). scripts/lib/weapon.lua's init now requires and
injects a `family` key ("melee"|"bow"|"missile"|"arrow"|"dart"; 45 kind
scripts carry one line each), ring.init injects "ring" automatically;
EquipableItem.probeFamily(kind) reads the desc (cached per kind) and the
same probe routes ItemFactory: family -> EquipableItem, no family ->
CustomItem. Mods can add REAL weapon kinds by declaring the key (before:
CustomItem fallback only).

Shape: family-guarded sections on EquipableItem (STR/ACU/DLY/MIN/MAX,
imbue, enchantment, tier melee formulas, reforger/puller/chain, bow
arrow-coupling + scaling factors, missile throw flow incl. boomerang
circle-back + incendiary + arrows' firedFrom scaling, darts). The
Enchantment nested class is now the top-level
items/weapon/Enchantment.java (same @LuaInterface surface, commonClasses
bind retargeted). Wand retargeted straight onto EquipableItem (slice d
will fold its body). External instanceof sites (Char/Belongings-adjacent
ItemButton/QuickSlot/RatKingPainter/MobItemAi/Treasury/ItemUtils/Potion/
Item) retarget to static family gates: isMeleeFamily/isBowKind/
isMissileFamily/isArrowKind/isDartKind/isWeaponFamily. Belongings slots
were already EquipableItem-typed (untouched).

Sweep-driven fixes: (1) commonClasses.lua bound the deleted Weapon
$Enchantment FQN at require time - every mod boot logged a class-load
failure (retargeted to the top-level class); (2) probeFamily ran mod
desc functions with a null item target - mod scripts dereference
item:level() (probe now binds ItemsList.DUMMY); (3) THE BIG ONE:
EquipableItem.upgrade() no-arg redispatched VIRTUALLY into
upgrade(boolean), which Armor overrides - Armor.upgrade() ->
super.upgrade() -> EquipableItem.upgrade() -> Armor.upgrade(boolean) ->
stack overflow on every armor ScrollOfUpgrade (Faith's ArmoredStatue
caught it; battery had no armor-upgrade flow). upgrade() now calls a
private upgradeImpl directly.

Verified: 4-platform compile; mod sweep GATE PASS 7/7 (1238 kinds, 0
ctor fails, 0 silent class fails); battery on the final jar (see bd
note).

## Shield family + named family constants (2026-12-04, Mike feedback round on slice b)

Mike follow-ups on slice (b): (1) no magic strings - the family names are
now public constants on EquipableItem (FAMILY_RING/MELEE/BOW/MISSILE/
ARROW/DART/SHIELD), every java comparison uses them; (2) shields belong
to the fold - the 5 stock shields (Wooden/Tough/Strong/Royal/Chaos) were
CustomItem-served via item.init + scripts/lib/shields.lua helpers, with
the quickslot gate matching kinds by `getEntityKind().contains("Shield")`
magic string. Now: shields.lua gained shields.init (desc wrapper
injecting family="shield" - same pattern as ring.init), the 5 scripts
build with it, and EquipableItem routes family=shield: slot() carries
makeShield's blocked-slot logic verbatim (off-hand, weapon-slot fallback),
activate runs the lua makeShield.activate hook (ShieldLeft buff attach
with the STR recharge - unchanged lua), and the combat hooks the old
CustomItem path partially dropped (attackProc spend-in-weapon-mode,
goodForMelee, damageRoll bash, ownerTakesDamage/DoesDamage for
ChaosShield's charge cycle) dispatch properly. ItemButton FUSEABLE gate
swapped to isShieldFamily. Drive-by: EquipableItem.getEntityKind no
longer falls through to ItemFactory.itemNameByClass during the Item ctor
field init (before the kind ctor assigns the kind) - every ring/weapon
construction was logging "Unregistered entry" noise since slice (a).

Live-verified on headless: WoodenShield routes EquipableItem
(family method present), slot resolves LEFT_HAND (weapon-slot fallback
when the off-hand is blocked, makeShield parity), price/upgradable/
requiredSTR wired through the desc hooks.

Gates: 4-platform compile; mod sweep + battery on the final jar (see bd).

## Armor fold — slice (c), bd iph1 (2026-12-04)

Armor (533L) and ClassArmor (173L) are gone; the armor and class-armor
families are EquipableItem dispatch on the desc "family" key (constants
FAMILY_ARMOR / FAMILY_CLASS_ARMOR), builders in scripts/lib/armor.lua
(armor.init / armor.classInit — all 31 kind scripts swapped off
weapon.init, ChaosArmor keeps the weapon require for the chaos helpers).

Stat restoration: the Armor kind ctor had never read desc "tier" — every
kind armor behaved as tier 1 (LeatherArmor typicalSTR 9 instead of 11,
price 10 instead of 20). initArmor reads tier; the stock armors now match
their beta.8 per-class stats exactly (verified live: Cloth 9/2/10g →
Plate 17/10/160g).

Class-armor specials: batch 4d had built the ItemUtils bridges
(mageSpecial/huntressVolley/elfRegrowth/gnollDomination/priestBlast) and
kept the desc flags (leaper/teleporter/...), but left them unwired —
17 of 21 class armors had no-op specials that still spent skill points.
doSpecial now runs the script hook first (NecromancerArmor), then routes
the flags to the bridges; WarriorLeap and TeleportCellListener
(rogue blink) are the selectCell specials, kept as java listeners
(interactive targeting, same pattern as the Kusarigama impaler).
DoctorArmor got a lua doSpecial (miasma cloud — was a java override,
never bridged) plus its visualName hook restored (the desc carried a
bareword `visualName = PlagueDoctorArmor` that evaluated to nil).
PriestArmor declares priestSpecial (sanctifying blast).

Compat: beta.8 saved glyph bundles resolve through the glyph entity
resolver by derived kind — script kinds equal the old class simple names
verbatim. Bare Armor/ClassArmor base FQNs land via addKindAlias on
ClothArmor/WarriorArmor. Class-armor STR/DR keep their legacy bundle keys
("STR"/"DR" — manually packed; the packable-by-name STR slot belongs to
the weapon family). Glyph moved to top-level items/armor/Glyph.java
(Enchantment pattern); commonClasses retargeted, with RPD.ClassArmor
aliasing EquipableItem so script/mod `RPD.ClassArmor:upgrade(owner,
armor)` (the ArmorKit static) keeps working.

Live-probed: all 31 kinds route EquipableItem; tier stats/price formula;
glyph inscribe (name prefix + glowing + effectiveDr +tier); equip gates
both paths; leaper special E2E (skill 10→7, selector cancel clean);
miasma special E2E (blob seeded); STR/DR/luaData bundle keys.

Gates: 4-platform compile; battery 8 suites (batch5 5/0 incl legacy
saves, item_buffs 7/0, all_spells 38/38, doctor 7/7, blood 6/0,
level_navigation all-pass, glyphs_enchants 8/0, alchemy = bd x47s
pre-existing 7-fail signature); mod sweep 7/7 (1238 kinds).

## Class-armor specials → kind scripts, bd xlmk (2026-12-04)

Follow-up to slice (c): the seven desc special-dispatch flags
(mageSpecial/huntressSpecial/elfSpecial/gnollSpecial/priestSpecial/
leaper/teleporter) are gone, and with them the ItemUtils bridges
(mageSpecial/huntressVolley/elfRegrowth/gnollDomination/priestBlast,
-133L) plus WarriorLeap.java and TeleportCellListener.java. All special
implementations now live in the kind-script layer:
scripts/lib/classArmorSpecials.lua (mage/volley/regrowth/domination/
blast/leap/leapTo/leapShock/blink/blinkTo), each of the 21 kind scripts
declaring a doSpecial(self, item, user) hook that delegates (Necromancer
and Doctor keep their own inline hooks). desc key "special" is renamed
to "specialAction" (button action id — matches the java field name).

Java keeps only the two pieces of sprite choreography lua can't express
(lua closures coerce to null as java Callbacks — extraAttack pattern):
EquipableItem.leapTo (HeroSpriteDef jump, then dispatches the kind
script's leapLanded(self, item, user, dest, origin)) and
CharUtils.volleyAttack (MissileSprite flight + attack-on-arrival +
spend-after-last; lua builds the FoV+range candidate list).
EquipableItem.selectCell(action, prompt) is the kind-script cell-select
bridge (sibling of CustomItem's private listener; contract
cellSelected(self, item, user, action, cell) / optional cellCanceled).
CharUtils.ignite gained @LuaInterface; commonClasses exports
RPD.ShadowCaster (volley/domination range) and RPD.Level (NEIGHBOURS8
for the leap shockwave).

Gates: 4-platform compile; battery suites = pre-fold signature;
mod sweep 7/7; live probes of every special family (see commit).

## Wand fold — slice (d), bd 6sds (2026-12-04)

Wand (684L) and Zapper (46L) are gone; the wand family is EquipableItem
dispatch on the desc "family" key (FAMILY_WAND), injected by the
scripts/lib/wand.lua builder (one builder change covers all 16 kinds —
12 handler + MagicMissile + Icebolt/Shadowbolt + ChaosStaff). The
per-run wood identification handler (ItemStatusHandlerKinds, legacy
com.watabou...wands bundle keys) moves to EquipableItem statics
(initWandWoods/saveWandStatus/restoreWandStatus/allWandsKnown). The zap
flow (Zapper listener, AC_ZAP selectCell) and the WandOfMagicMissile
disenchant picker fold in as EquipableItem listeners. isKnown/setKnown
now dispatch ring-vs-wand behind the UnknownItem contract (HeroClass
loadout knownItems calls setKnown).

Two live bugs found and fixed: (1) wand bash damage returned 0 since the
slice-b retarget — Wand.damageRoll computed MIN/MAX then called
super.damageRoll which gated on isWeaponFamilyInst (false for the then
family-less subclass) — the weapon roll is extracted to
weaponDamageRoll and wands roll again (live: 3-5 per hit); (2)
RPD.Actor:TICK() (calling a static int field as a function) crashed both
the DoctorArmor (new) and NecromancerArmor (pre-existing — the
necromancer special died on use since batch 4d) lua specials — both use
RPD.Actor.TICK now.

Live-probed: all 16 kinds route the wand family (Firebolt/Blink unknown
wood flow, MagicMissile always-known with 3 charges from desc,
Icebolt/Shadowbolt/ChaosStaff non-handler known); zap E2E through the
real selector (charges 2->1); mobWandUseCharged charge spend; bash
rolls; wood-name identification flip; SimpleWand surface unchanged.

Gates: 4-platform compile; battery suites match the pre-fold signature
(batch5 5/0, item_buffs 7/0, doctor 7/7, blood, glyphs_enchants 8/0,
all_spells 38/38, level_navigation, alchemy = bd x47s set); mod sweep
7/7 (1238 kinds).

## Root families fold — slice (e), bd f58f (2026-12-04)

Potion (647L) + UpgradablePotion (dead, nothing served it), Scroll (414L)
+ InventoryScroll + BlankScroll + ScrollOf{Identify,Upgrade,WeaponUpgrade}
+ ScrollUse, Food (208L), Key (78L) and Codex (82L) folded into Item root.
The kind/family/kindScript plumbing and the desc "family" probe moved down
from EquipableItem to Item; root families (potion/scroll/food/key/codex —
constants FAMILY_*) route ItemFactory to `new Item(kind)`, equipable
families to `new EquipableItem(kind)`, everything else stays CustomItem.
End state reached: Item + EquipableItem (+ thin CustomItem).

The identification handlers (potion colors / scroll runes,
ItemStatusHandlerKinds with legacy com.watabou...potions|scrolls bundle
keys) are Item statics now; badges use allPotionsKnown/allScrollsKnown.
The three selection-driven scrolls became kind scripts (desc "mode" +
"inventoryTitle" keys drive the shared InventoryScroll flow, the
onItemSelected hook bridges the three-line effects — the hook contract the
scroll builder docs already promised); BlankScroll and Codex are kind
scripts too. Key/codex @Packable keys ("levelId", "codexId", "text")
kept verbatim; bare base FQNs (items.potions.Potion etc.) alias to the
canonical kinds (healing/identify/ration/iron key — the old no-arg ctor
semantics). Kind constants moved to Item (POTION_*/SCROLL_*/FOOD_*),
RPD.Scroll retargeted to Item so the script statics surface is unchanged.

Two static-init traps found by the battery on the way in: constructing
the heal-shim during Item.<clinit> raced CharsList's static init
(owner null -> NPE in setDefaultAction) — it is lazy now; and the
field-init getEntityKind answered itemNameByClass("Item") noise per
root-family construction — mirrors the EquipableItem placeholder now.

Gates: 4-platform compile; battery suites (batch5 5/0 incl legacy saves,
item_buffs 7/0, doctor 7/7, glyphs_enchants 8/0, all_spells 38/38,
hunger, seeds, level_navigation, blood, alchemy = bd x47s set);
mod_compat_sweep 7/7.

## Remaining migration surface — verified census (2026-12-04)

Re-verified against code after the class-armor specials round (bd xlmk).
Corrections to the 12-03 assumptions are flagged. Entity-kind leftovers:
ZERO concrete java kinds anywhere (buffs = framework bases only: Buff/
FlavourBuff/DummyBuff; mobs = ServiceManNPC (ads ruling) + MobFactory
registry; artifacts = only the IActingItem interface; quests = lua
npc scripts, e.g. WandMaker.lua; blobs/plants/traps/spells/items all
script/data — Freezing.java and Plant.java are executor/base classes).

Candidates, ranked, with verified numbers:

1. **bd kjis — lua dup cleanup** (RE-VERIFIED, scope corrected): only
   three real items remain — ChaosShieldLeft (166L) still duplicates all
   80 ShieldLeft lines but interleaved around the chaos block (extend,
   not copy); LuaCustomPainter/LuaStandardPainter share 46L (extract
   base); the Statue trio share a verbatim `depthScaled` local helper
   (hoist to mob.lua). DROPPED: KoboldIcemancer/Warlock never matched the
   depthScaled shape; artifact attach/detach has no dup left (the
   ItemUtils bridges exist, the 3 items just call the pair twice).
2. **bd itja — levelObjects→lua**: 19 descs in assets/levelObjects/
   (path correction: not "levelObjectsDesc"), zero kind scripts, behavior
   in 7 java files (CustomObject/Deco/Trap/Presser/ITrigger/
   LevelObjectsFactory). Established desc+kind-script pattern applies.
3. **bd x47s** (bug, prerequisite): the 7 alchemy carcass-count failures
   block any confident alchemy→data migration (AlchemyRecipes package,
   672L) — fix first, then move recipes to data.
4. **Layer-3 windows** (approved 12-04), verified sizes: WndBag 475L
   (keystone — every inventory selection flows through it) → WndItem
   166L → WndJournal 209L → WndStory 101L. Total 951L.
5. **bd 0p9e — levels collapse**: verified 24 *Level.java (16 built-in
   watabou + 8 nyrds incl. CustomLevel/PredesignedLevel) + 28 painters
   (27 + 1). Biggest rock; the save-bundle kind-tag blocker stands.
6. **Hero.java 1223L / Belongings 790L** — the hero-is-just-a-mob
   endgame; explicitly not next.

CORRECTED (stale census claim): HeroClass/HeroSubClass are NOT migration
candidates — they were converted to desc-driven registries in the heroes
batch (bd y2b7, 2026-12-04): classes/subclasses scan heroesDesc/*.json
(VANILLA_ORDER pins save-file tags, GamePreferences.lastClass indices and
avatar frames; mod kinds auto-append), titles/perks/armorKind/masteryBadge
come from the desc, loadouts from hero/initHeroes.json (quickslot/
knownItems/allies sections), old saves restore by name.

Stays java by design (unchanged from the end-state classification):
computation-expensive layer (tick engine, AI-state dispatch, blob
diffusion, FOV, rendering/effects/particles), the FFI/structural layer
(kind frameworks Item/EquipableItem/CustomItem, factories, bundle
machinery, AI-state classes), platform-coupled (ServiceManNPC,
accessories, Gold), Door.leave heap guard (ruling), and the five
menu/save windows (12-04 ruling).

---

# Appendices

## Appendix A — code duplication & verbosity report (2026-12-03, verified 2026-12-04)


Tool: **jscpd 3.5.10** (token-based copy-paste detector, exact-match, whitespace-insensitive).

```bash
npm install jscpd@3.5.10   # node 12 compatible
jscpd --min-tokens 50 --reporters json --output /tmp/jscpd_results/java \
  RemixedDungeon/src/main/java RemixedDungeonHeadless/src/headless/java \
  RemixedDungeonDesktop/src/libgdx/java RemixedDungeonDesktop/src/desktop/java \
  json_clone/src/main/java processor/src/main/java
jscpd --min-tokens 25 --format lua --reporters json --output /tmp/jscpd_results/lua scripts
```

Clustering: identical fragments grouped by normalized hash; platform twins verified by md5 + difflib.

### Headline numbers

| scope | files | clones ≥12L | dup lines | % |
|---|---|---|---|---|
| real java sources (5 modules) | 732 | 191 (≥12L) / 52 (≥25L) | 5,072 | 7.6% |
| `scripts/` lua | 595 | 93 (≥8L) | 1,232 | 4.2% |

(First raw run over the whole tree said 45.7% — that was `rundir/`, `l10ns/` copies and webapp build artifacts, not source. Always scope to real source paths.)

### A. Platform twins Desktop↔Headless — RULED OUT for now (Mike 2026-12-03)

Parked — not pursued. Data kept here for reference in case it's revived.

31 clone entries ≥25L. **17 whole files are byte-identical** (md5-verified) between
`RemixedDungeonDesktop/src/libgdx/java/` and `RemixedDungeonHeadless/src/headless/java/`:

ModdingMode (312L), StringsManager (231L), PlatformLuajavaLib (145L), Preferences (131L),
EventCollector (121L), Touchscreen (81L), Keys (74L), UserKey, Crypter, PlayGames,
WebViewScene, ReportingExecutor, ConcurrencyProvider, TrackedRuntimeException, AndroidSAF,
IapAdapter, AdsUtils.

**Action:** move these into one shared source dir added to both modules via gradle
`srcDirs` (they are the platform-neutral `com.nyrds.platform.*` abstractions — no Gdx
imports in the identical set). 17 files, ~1.7k lines, deleted from maintenance. Each
future fix lands once instead of twice (the Gdx2DPixmap fix had to be applied in every
copy — this is the exact hazard).

**Drifted twins (second step, needs decomposition before sharing):**

| class | desktop vs headless | file-level similarity |
|---|---|---|
| MaskedTilemapScript | 95 vs 162L | 0.16 |
| NoosaScript | 93 vs 153L | 0.41 |
| BitmapData | 314 vs 383L | 0.46 |
| Game | 240 vs 338L | 0.53 |
| FileSystem | 306 vs 301L | 0.71 |
| SaveUtils | 229 vs 228L | 0.74 |
| RemixedDungeon | 77 vs 106L | 0.80 |

These already drifted apart — sharing is where past one-sided fixes silently missed a copy.

### B. Same-module java clones ≥25L (main module, 19 entries, 631 dup lines)

- **Level painter family** (watabou heritage): `IceCavesLevel`↔`CavesLevel` ×3,
  `CavesBossLevel`↔`CavesLevel` ×2, `CityBossLevel`↔`CityLevel`, `HallsBossLevel`↔`HallsLevel`,
  `NecroLevel`↔`PrisonLevel`, `FakeLastLevel`↔`LastLevel` ×2 (~300L). Known painter-copy pattern;
  fine to leave unless a level family gets another copy.
- `Blob`↔`ScriptBlob` 40L (tile/evolve plumbing) — candidate to push down into Blob base.
- `DeathStroke`↔`Devour` 34L — two effect classes differing only in params/strings.
- `Armor`↔`Weapon` 30L (kind/upgrade plumbing).
- `ElmoParticle`↔`FlameParticle`, `JSONPropertyIgnore`↔`JSONPropertyName` (vendored),
  `DashboardItem`↔`ModsButton`, `AllowStatisticsCollectionScene`↔`WelcomeScene` — minor.

### C. Lua clones (scripts/, ≥8L)

> **Verified addendum 2026-12-04** (re-measured with a diff SequenceMatcher; bd kjis
> re-texted): the ChaosShieldLeft claim is real but the shape changed — all 80 ShieldLeft
> lines now appear interleaved around the chaos block (head 0-71 + tail 157-166), so
> "verbatim head + appended block" is stale; extend-fix still applies. The
> KoboldIcemancer↔Warlock pairing is WRONG — neither file touches `setBaseDefenseSkill`;
> the exact `depthScaled` helper is duplicated only across the Statue trio
> (Statue/GoldenStatue/ArmoredStatue), and the broader depth-scaled-defense shape spans
> 10 mob scripts with *differing formulas* — not mechanical dedup, skip. The artifact
> attach/detach item is dead — `ItemUtils.attachArtifactBuff/detachArtifactBuff` shipped
> since; the 3 items only call the pair. Still valid: painter base (46L common).

- **`buffs/ChaosShieldLeft.lua` = `buffs/ShieldLeft.lua` verbatim + appended block**
  (72L shared): copy-extend instead of inherit. The buff lib already supports extension —
  ChaosShieldLeft should build on ShieldLeft, not re-embed it.
- `painters/LuaCustomPainter.lua`↔`LuaStandardPainter.lua` 44L.
- `mobs/KoboldIcemancer.lua`↔`mobs/Warlock.lua` 31L (zapping-AI boilerplate; `depthScaled`
  defense-scaling helper is the shared shape).
- `mobs/GoldenStatue.lua`↔`mobs/Statue.lua` 28L (same `depthScaled` family).
- Small n=3 idioms: `npc/Townsfolk*` ×3 (6L identical block), `items/HeartOfDarkness` +
  `RatKingCrown` + `RatSkull` ×3 (6L activate/deactivate artifact-buff attach/detach —
  could become one `ItemUtils` helper pair).

### D. Verbosity hotspots

God files (main java): `DebugEndpoints` **5,804L**, `Char` 2,629L, `Level` 2,373L,
`BaseWebServer` 1,692L, `ModEditorEndpoints` 1,687L, `Dungeon` 1,286L, `Hero` 1,234L,
`Mob` 1,230L, `GameScene` 1,219L. (DebugEndpoints/ModEditorEndpoints are debug surface —
size accepted per current policy, listed only for scale.)

Longest methods: `GameScene.createGameScene` 259L, `ItemFactory.initItemsMap` 249L,
`BaseWebServer.serve` 219L, `TitleScene.create` 214L, `Speck.setEvolutionByType` 191L,
`Icons.get` 183L, `StartScene.create` 183L, `ScriptBlob.evolve` 177L,
`ScriptedWindow.build` 166L.

Lua god files: `sunfish.lua` 2,462L (vendored, fine), `Chess.lua` 897L,
`autoTestAi.lua` 755L, `commonClasses.lua` 718L (lib keeps growing — watch it).
Longest lua fn: `alchemy_recipes.registerCustomRecipes` 96L.

### E. Negative result — previous hunt is complete

No exact-match idiom family with n≥4 occurrences (4–15L) exists anywhere in java or lua.
The 13 raw `scripts/windows` require call sites hunted last session are all gone —
`ScriptedWindow.show/showMethod` is the only remaining reference pattern. Remaining small
repetitions have drifted (variable renames), so exact-match tooling can't find more; the
rest of the dedup value is in sections A–C.

### Suggested order of attack

1. Lua copy-extend fixes (bd remixed-dungeon-kjis): ChaosShieldLeft → extend ShieldLeft; shared painter base; `depthScaled` helper into `lib/mob.lua`; artifact attach/detact helper into `ItemUtils`.
2. `Blob`↔`ScriptBlob` + `DeathStroke`↔`Devour` extractions.
3. Level painter family — only if a level family gets another copy.

(Platform-twin sharing: ruled out for now, see section A.)

### Outcome log

- **Accessory tree collapsed (2026-12-03, done):** 24 leaf classes deleted, kind data in
  `accessoriesDesc/<Kind>.json` (image index, cover flags, `nonIap`, doctor-quest `badge`,
  Rudolph `forbiddenClass`); `Accessory.java` data-backed; kind names stay = IAP SKU list +
  pref keys + string ids. Non-moddable by design (Mike ruling): builtin-only reads
  (`getInputStreamBuiltIn`) + the existing `isModdingAllowed` "accessories" path guard.
- **Class-tree census (2026-12-03, chat):** remaining simplifiable trees = level tree
  (bd 0p9e, blobs-pattern ruling captured), HeroClass/HeroSubClass (bd y2b7), item leaf tail
  (Dart/Arrow only), ThiefFleeing → scripts/ai; AI states pending benchmark gate (bd xc7y).
  WndTitledMessage descendants = 4 thin windows (WndError/WndInstallingMod/WndQuest/WndVkPlayLink);
  WndError must stay java (crash-path UI when lua itself is broken); WndInstallingMod/WndVkPlayLink
  and other non-game windows stay java (Mike ruling 2026-12-03).
- **Quests already lua (2026-12-03):** all 7 campaign quests in `scripts/lib/quest.lua`;
  java surface = QuestBridge (27L, only callers = 6 level painters → dies with level tree)
  + WndQuest as generic ads-shared dialog. Lua already opens it (`RPD.Objects.Ui.WndQuest`).
- **Lua→lua bridges (2026-12-03):** exactly one (QuestBridge, see above). All other
  java→lua sites are direction-correct engine code (save-format storage hooks, combat
  hook dispatch, kind/trap/window framework bases, debug eval).
- **Final census (2026-12-03):** see "Remaining migratable & collapsible" below.

### Remaining migratable & collapsible (final, 2026-12-03)

### A. Migratable entity kinds (java classes that can become data/lua)

| class(es) | LOC | → becomes | moddability win | bd |
|---|---|---|---|---|
| `HeroClass` + `HeroSubClass` (enums) | 805 | `heroesDesc/` json + script hooks; serializable fields already shaped (armorKind, Set<String> immunities/resistances/forbiddenActions/friendlyMobs); powers via hooks (Priest precedent); SubClass-first viable | custom playable classes for mods — last hardcoded identity family | y2b7 P3 |
| `Hunger` (last non-framework buff) | 174 | buff kind data/lua | hunger-model mods | — |
| `Carcass` (corpse item) | ~100 | corpse kind data (setCarcassChance already lua) | corpse/loot/necromancy mods | — |
| `Dart`, `Arrow` (missile leaves) | ~150 | missile weapon kinds | minor | — |
| `ThiefFleeing` (one mob-specific AI leaf) | 44 | `scripts/ai` state | trivial | — |
| 14 java AI states | ~1300 | `scripts/ai` states | custom AI for mods | xc7y P3 — **benchmark gate first** (turns/sec harness, ~1.2x rule) |
| ~~WndInstallingMod / WndVkPlayLink / WndQuest flow~~ | — | **RULED OUT (Mike 2026-12-03): non-game windows stay java**; WndQuest is the ads-shared java base, quest dialogs already lua-driven | none | — |

### B. Collapsible trees

| tree | size | action |
|---|---|---|
| Level tree | 21 concrete levels + 28 painters (~49 files) | collapse onto CustomLevel/LuaPainter + levelsDesc; blobs pattern (java keeps layout gen/Patch noise); kills painter-family dupes + QuestBridge + 6 level call sites; kind-tag save restore + old-save alias first | bd 0p9e P3 |
| `QuestBridge` | 27L | dissolves inside level tree (lua→lua path already live: NPC scripts require quest.lua directly) |
| Accessory tree | was 24 leaves | **DONE** 148a94e66 |
| Item status-handler kinds (Ring/Wand/Scrolls) | ~15 files | stays java BY DESIGN (standing ruling) |
| Hero vs Mob | Hero 1234L | endgame `hero-is-just-a-mob` goal — campaign, not a round |

### C. Stays java (verified minimal or out of scope)

- Framework bases: Buff×7, Blob×5, Plant×2, Mob framework ×4, objects 0 — already minimal.
- Effects 59 + sprites 13 — hot-path visuals (excluded by criteria).
- scenes 18, ui 54, windows framework core — not entities / widget layer.


## Appendix B — Wnd* migration to lua — state ledger


Goal: game UI dialogs (`Wnd*` classes) become lua-built via one java bridge,
`com.nyrds.pixeldungeon.windows.ScriptedWindow`, driven by the spec builder
`scripts/lib/window.lua`. Dialog logic (button handlers) lives in lua; callbacks
travel by id (`GameLoop.callWindowCallback` + `_G.WindowCallbacks`) because lua
closures coerce to NULL across the bridge on html.

### Migration state

| Java class | State | lua replacement |
|---|---|---|
| WndChooseWay | DELETED (r1) | scripts/lib/chooseWay.lua |
| WndLibraryEntry | DELETED (r1, zero refs) | — |
| WndPortalWarning | DELETED (r1, zero refs) | — |
| WndTilesKind | DELETED (r2) | scripts/windows/tilesKind.lua |
| WndBalance | DELETED (r2) | scripts/windows/weightBalance.lua |
| WndStepOnTrap | DELETED (r3) | scripts/windows/stepOnTrap.lua |
| WndChasmJump | DELETED (r3) | scripts/windows/chasmJump.lua |
| WndResurrect | DELETED (r4) | scripts/windows/resurrect.lua + ResurrectHelper (pending-death state, confirm/decline/abort) |
| WndTradeItem | DELETED (r4) | scripts/windows/tradeItem.lua + TradeHelper (prices/transactions/bag refresh) |
| WndPortal + WndPortalReturn | DELETED (r4) | scripts/objects/portal_gate.lua `showTravelWindow` + PortalHelper.travel (the only user was portal_gate.lua itself) |
| WndQuest | STAYS java | public modding API: `RPD.Objects.Ui.WndQuest` is instantiated by mods (RemixedRPG, The-epic-dungeon, Remixed-Additions, main scripts) |
| WndTitledMessage | STAYS java | mod API (RemixedRPG `WndImageMessage` alias) + java callers (GameScene story, WndInstallingMod, WndVkPlayLink) |
| WndError | STAYS java | failure-path dialog: shown on level-load failure (InterlevelScene), mod download failures (WndModSelect) — lua itself may be broken when it appears; InterlevelScene also subclasses it (onBackPressed → TitleScene) |
| WndOptions | STAYS java | 12 java subclasses/call sites with java logic (StartScene, Potion, InventoryScroll, MissileWeapon, WndSaveSlotSelect, WndModSelect, WndShopOptions, WndPetInventoryOptions, WndModsDisclaimer, WndLocalModInstall, WndDifficultyOptions). The lua `window.options{}` helper reproduces its shape for lua-side dialogs |
| WndOptionsLua | STAYS java | Remixed-Additions names it in revampedCommonClasses.lua |
| WndMessage, WndStory, WndBuffInfo, WndJournal | STAYS java (for now) | mod API / stacked popups. Layer-3 candidates per the 2026-12-04 ruling: WndBag (475L, keystone) → WndItem (166L) → WndJournal (209L) → WndStory (101L). DELETED: WndInfoItem (r6b), WndInfoCell (r6c), WndBadge (r6d), WndClass (r7b), WndChar (r7c), WndCatalogus (r7d) |

Delete rule (Mike, 2026-12-01): remove java classes not referenced in main|mods
lua. Audit = grep -w the simple class name over java/xml (repo) + lua/json/hjson
(repo AND ~/StudioProjects/remixed-dungeon-mods), ignoring self + build; a hit in
commonClasses `Objects.Ui` alone is not a reference.

### The spec (scripts/lib/window.lua)

`window.show{...}` shows, `window.build{...}` returns the window unshown,
`window.options{...}` = the WndOptions shape (title in TITLE_COLOR, message,
full-width buttons stacked tight in a nested `v` box; `onSelect(index)` 1-based).

Window: `width` (default 120 portrait / 160 landscape), `padX`, `gap`, `valign`,
`padBottom` (the row box counts a trailing gap - use -gap to end flush).
Rows: one widget or `{ h = {...}, align, gap, dx }` / `{ v = {...}, gap }`
(nestable both ways). Widgets: `text` (size/title, highlight, color, maxWidth),
`icon` = Item → item-sprite title bar, or any `Image` (char sprite via
`chr:newSprite()`, `RPD.Icons.WARNING:get()`) → title bar (or bare image when
untitled), `image` (+title), `button` (label, onClick, width number | "half" |
"auto" | nil=full, enabled). Buttons are numbered in document order; onClick
gets the 1-based index. Pressing hides the window first, then runs onClick.

Bindings added for lua dialogs: `TrapHelper`, `Icons` (commonClasses Objects).
`Hero.resume()` got `@LuaInterface` (sandbox whitelist - see traps).

### Bridges (what lua cannot do)

- r1: `ItemUtils.imbueWeapon(item, forSpeed)` (Weapon.imbue is a field),
  `Dungeon:tilesQuestionAsked()` / `Dungeon:applyTilesMode(bool)`.
- r3: none needed - `TrapHelper.stepConfirmed` / `Chasm.jumpConfirmed` are
  public static fields, set from lua through the bound classes (unregistered
  classes are warn+allow in the LuaSandbox; registered classes enforce the
  @LuaInterface whitelist strictly).
- r4: `ResurrectHelper` (show/isOpen/reset/confirm/decline/abort - java owns
  the pending-death state Dungeon.saveGame reads, plus the InterlevelScene
  enum that lua cannot touch on html), `TradeHelper` (buyPrice/sellPrice with
  the haggling buff, gold, titleColor, buy/sell transactions with logs,
  restock, refreshBag, show = the lua entry the selectors call),
  `PortalHelper.travel` (useUp dispatch + InterlevelScene RETURN). Bindings:
  `Item.quantity/info` and `Char.gold` got @LuaInterface; TradeHelper,
  ResurrectHelper, PortalHelper are exported in commonClasses.

### Spec additions (r4)

- `width = "fullscreen"` - WndHelper.getFullscreenWidth() (no current user:
  r5 narrowed resurrect to 160; the key stays as a generic feature).
  NOTE: the check is `!isnumber() && =="fullscreen"` - luaj `isstring()` is
  true for numbers too.
- `modal = true` - the back key cannot dismiss the window (WndResurrect;
  default windows stay back-closable).
- `onHide = function()` - called once when the window closes whatever closed
  it (back press included), BEFORE the closing button's onClick (a button
  hides first). Trade uses it for the WndBag refresh that the java
  WndTradeItem.hide() override did.
- icon/title-bar `color` (any icon row) - ItemSlot.UPGRADED/DEGRADED tints
  via TradeHelper:titleColor.
- text `size = "medium"` - GuiProperties.mediumTitleFontSize() (portal title).

### Test recipe

Desktop build (`--webserver --windowed --nosound`, `/debug/start_game` first),
then:

    python3 tests/http_api/window_compare.py /tmp/wndcmp [java,lua,pairs]

Checks: recorded sizes of every migrated dialog (160x109, 160x139, 100x165,
120x96, 160x58, 160x58; resurrect 160x74 both variants, portal 100x85 /
100x75 - trade is width-only, its height follows the rolled price label
wrap), optional java-vs-lua pixel diff for windows that still have a java
twin, then presses buttons via `/debug/window_click?index=N` and asserts the
flows (subclass set, BlackSkull swap, imbue=SPEED + stone consumed, tiles
pref, trap/chasm confirm flags, buy partial re-show + repriced BuyAll +
cancel, whole-stack sell, ankhsUsed++ on Yes, difficulty-0 No = the java
Another-Try dialog, portal open/close).

r5 deliberate deviations from the java originals (Mike ruling): tileskind
buttons stacked full-width vertically (the java side-by-side auto buttons
overlapped in RU - "Новый вид" truncated behind "Классический вид"; the java
twin rendered from git shows the same overlap, verified), resurrect narrowed
from fullscreen 252 to 160 (the java window was one long text line, cramped
edges; now the message wraps to 2 lines).

r4 pixel fidelity: resurrect + necro resurrect diff 0 px vs the java twins
(same-session render of the old classes from a prepended classpath dir -
see traps) - superseded by the r5 width change above. Trade/portal java twins
are NOT stable across sessions (measured 97<->90 and 77<->85 px of height,
construction-time text metrics), so they are verified structurally
(labels/order/enables/flows).

### Layout overflow + all-languages audit (r5 tooling)

`ScriptedWindow.overflowDump()` (also GLog.w once per window): widgets that
stick out of the window (2.5px right/bottom allowance for the trailing-gap
convention and the int height truncation) or overlap a sibling (parent-child
pairs and containment are exempt). `/debug/open_window` returns it in the
`overflow` field; empty = clean. The same response carries "screen" (the
visible UI canvas, e.g. 267x161 landscape / 161x267 portrait at zoom 3 on
800x480) and "fits" (inner window rect vs that canvas - the translucent
chrome shadow spilling a couple of px past the canvas is cosmetic, cut
content is the bug).

    python3 tests/http_api/window_all_langs.py /tmp/wnd_langs [--shots] [--langs=ru,en]

All-languages autotest in BOTH orientations: resizes the desktop window
800x480 (landscape) and 480x800 (portrait) via /debug/window_size, and for
each of the 18 enabled UI languages switches the language live
(/debug/set_lang - GamePreferences is not in the lua interface map), opens
all 12 migrated windows (trade included), and fails on any non-empty
`overflow`, a window that does not fit the screen, a language switch that
did not actually localize the probe string, or a window that fails to open.
With `--shots` saves `/debug/screenshot_window` PNGs to
`<out>/<orient>/<lang>/<wnd>.png` for eyeballing. The orientation pass
needs the windowed desktop (window resize + GL screenshots); overflow/fit
checks alone would work headless (no GL needed) with the orientation pass
dropped.

`/debug/screenshot_window?pad=N` (desktop): PNG of the live ScriptedWindow
cropped from a fresh frame via the window's own camera (camera.x/y = pixel
viewport offset, camera.width/height = UI units). Neighboring stacked windows
can bleed into the pad margin - hide the previous window before opening the
next one for clean crops.

Quality gates run per round: this suite + `mod_compat_sweep.sh` (in
~/StudioProjects/remixed-dungeon-mods) against a fresh headless jar.

### Traps that cost time

- **LuaScript is self-first.** `LuaScript.run(method, args)` uses
  `invokemethod` - the module table is passed as the first argument. A module
  written `function M.show(hero)` captures the MODULE TABLE as `hero` and
  dies later with "attempt to call a nil value" on `hero:resume()`. Window
  modules are direct-called instead:
  `LuaEngine.require("scripts/windows/x").get("show").call(CoerceJavaToLua.coerce(hero))`
  (the same style the debug endpoints use).
- **LuaSandbox hides methods.** Game scripts can only call methods present in
  the generated `lua-interface-map.json` (@LuaInterface whitelists); a missing
  entry surfaces as the method being nil. `Hero.resume()` needed the
  annotation (load-bearing on html; on desktop the member checks are dead
  code and only bindClass is gated - unregistered classes are warn+allow).
- **Every class bound in commonClasses must be in the interface map** or html
  dies at bind time (desktop just warns). Nested types need the processor's
  nested-type support AND are keyed DOTTED (`Belongings.Slot`) in the map
  while the sandbox/binds use `$`; the ReflectionSupplier regex now accepts
  `$`. Enum CONSTANTS of bound enums are not yet exposed on html - revisit
  when html boots (mods use `RPD.Slot.ARMOR` etc.).
- **Spec collectors must walk every box kind.** `window.build`'s lua-side
  `collect()` registered onClicks for `h` boxes only - buttons inside the new
  `v` boxes rendered but their callbacks never fired (silent no-op clicks).
  Java renders and lua registers independently; only a click-flow test catches
  this, screenshots do not.
- **lua `show()` must RETURN the window** - the debug endpoints take
  `.arg1().checkuserdata()`; a bare `window.options{...}` without `return`
  crashes the endpoint ("userdata expected, got nil") and kills the desktop
  JVM.
- VBox `_measure` counts a trailing gap and overrides any height set on it →
  window height = childsHeight + padBottom; trim with negative padBottom
  (chooseWay uses -2). WndOptions' height ALSO includes the trailing gap, so
  `window.options` matches with padBottom = 0.
- `IconTitle` is 22px at construction layout and 18px after any later layout;
  ScriptedWindow's `TitleBar` reserves the construction height (`height()`
  reports it). Locking at first layout is WRONG - the first layout runs before
  the item sprite knows its frame.
- HBox reports children width + trailing gap: prefer left rows + `padX`;
  `dx` shifts a single row.
- Java statics are COLON-called from lua (`RPD.TrapHelper:heroTriggerTrap(x)`);
  a dot call passes the first argument as self.
- `pkill -f "Desktop[L]auncher"` and the java launch must be SEPARATE commands.
  curl to :8080 gets tinyproxy pages - use python urllib with `ProxyHandler({})`.
- **r4 traps:**
  - Lua `return` must be the LAST statement in its block - appending an
    exported function AFTER `return object.init{...}` is a compile error
    (`'<eos>' expected`); assign the module table first, return at the end.
  - An edit that removes a require line (here: `scripts/lib/object`) kills
    the module at first use - the error names the line of the FIRST top-level
    statement that touches the missing local, far from the real cause.
  - The java twins deleted from the tree can still be rendered for pixel
    baselines: `git show HEAD:<path>` the 4 sources, javac them against the
    dumped classpath into a dir, PREPEND that dir to the launch `-cp`. The
    new classes dir + old windows coexist in one JVM.
  - The java Wnd* construction metrics are racy (fonts/sprites not warm at
    construction): the SAME java window measured 120x97 vs 120x90 and
    100x77 vs 100x85 across sessions. Only same-session java-vs-lua pairs
    are meaningful; text-wrapped windows differ by design (java positions
    rows from pre-wrap metrics, the ScriptedWindow box uses honest heights).
  - A test that calls the lua dialog module DIRECTLY skips the java helper's
    state (ResurrectHelper.causeOfDeath = null -> decline() NPEs inside the
    callback and the flow silently no-ops). Drive flows through the real
    trigger (ResurrectHelper.show / TradeHelper.show / the debug endpoints).
  - `Hero.reallyDie` on difficulty < 2 shows the java WndSaveSlotSelect
    "Another try" dialog instead of dying - the hero staying alive after the
    resurrect No answer IS the faithful behavior.
  - `Item.quantity(int)` returns the item (chained), quantity() the int -
    but from lua `item:quantity()` is the getter; `collect` may merge stacks,
    so a fresh "goods" item can report a different quantity after collect.

### Spec additions (r6a)

- `id = "infoItem"` - stable script id: `ScriptedWindow.getScriptedId()`
  (java, @LuaInterface) + the live window registered as
  `_G.ScriptedWindows[id]` (cleared on hide, via an onHide wrapper
  window.lua installs). autoTestAi/tests identify migrated windows by it.
- `onHide` NOW ACTUALLY WORKS - r4/r5 bug: window.build never forwarded the
  function (java reads a callback id; `optint(function)` = 0), so the hook
  never fired and the trade window's `TradeHelper:refreshBag` was silently
  dead. build registers the (possibly registry-clearing-wrapped) function and
  passes the id.
- `maxHeight = n` - window height cap; the content clips past it.
- `{ scroll = { rows = {...}, gap, padBottom, h } }` row - a scroll zone
  (ScrollPane, the GenericInfo pattern). Natural height = the rows; explicit
  `h` fixes it; WITHOUT `h` it is the FLEXIBLE zone (one per window): a
  maxHeight cap shrinks the zone instead of the window. Scroll rows nest
  (buttons inside stay clickable). Scroll INNER content is untracked by
  overflowDump (clipped by design - would false-positive). Geometry vs java
  GenericInfo: spec gap=2 padBottom=2 + the box trailing gap reproduces
  `wndH = titlebar.bottom + txtH + 3*GAP` (verified 120x68 == java).
- `tabs = { { title = ..., rows = {...}, gap, padBottom }, ... }` - tab
  pages: only the selected page visible, strip BELOW the window box (same
  placement/margins as WndTabbed.add), window height = common rows +
  tallest page + padBottom. Camera extends by TAB_HEIGHT like
  WndTabbed.resize. The strip reproduces Tab/LabeledTab exactly (Chrome
  TAB_SELECTED/TAB_UNSELECTED + title-font label, unselected raised 2px +
  am 0.6). Spec keys: `tabWidth` (default width/#tabs), `height` (explicit
  window height). `debugSelectTab(i)` (@LuaInterface) switches for tests;
  hidden pages' buttons cannot fire (Button hotArea checks isVisible) and
  are excluded from overflowDump. Buttons number across pages in document
  order (page 1 first); window.lua collect walks tabs.
- open_window response gained `scriptedId`. New cases: `tabs_lua`,
  `scroll_lua` (scripts/windows/specDemo.lua fixtures - tabs + the
  infoItem/GenericInfo shape dress rehearsal; the game never shows them).
- window_compare expected heights rebased (chooseway 109->104, lich
  139->134, tileskind 155->145): the Guillotine packer pad-2 font fix
  (9b2325654) tightened glyph metrics after r5 recorded the baselines -
  the same text wraps one line less; all flows unchanged.

r6a known deviation (headline for r6b): the ScriptedWindow TitleBar still
differs from a same-session java IconTitle (measured 1608-1904 px in the
title region, en + zh_CN, content identical, java self-noise 0) - icon/label
metric state differs; WndInfoItem (r6b) is the consumer that forces this to
be solved. The description-zone diffs are the documented r4 reflow class
(java positions rows from pre-wrap metrics): zh_CN line ink sums match
exactly per line, positions shift by one wrapped line.

### Rounds

- **r7d**: WndCatalogus → scripts/windows/catalogus.lua (java DELETED;
  InventoryTool repointed, the char-window Catalogus button opens the lua
  window). Potions/Scrolls tabs (title "Catalogues" per page, tab labels =
  the category), page = title + a flexible scroll zone of {icontext} rows:
  known = ItemSprite + name (tap -> infoItem), unknown = plain sprite +
  gray trueName, NOT tappable (the java rule), known first. Explicit
  window height (fullscreen - strip - margin); flexible zones now a LIST
  (one per page) absorbing any shortfall (maxHeight cap OR explicit
  height). TRAP: never bindClass Potion/Scroll from lua - their static
  init loads their kind scripts and re-enters the not-ready LuaEngine
  (boot death); the kinds come from ItemFactory.catalogKinds (java side).
  ItemSprite/@LuaInterface (bound for the row icons). Twin: 120x117 ==
  java 120x117, overflow clean; residual = per-row label x offsets
  (~2px) + tab labels. audit 24 windows x 12 combos clean.
- **r7c**: WndChar → scripts/windows/charWnd.lua (java DELETED with
  CharDescTab/StatsTab/BuffsTab). Tab order hero=Stats/Buffs/Info vs
  mob=Info first; Info = CharTitle gizmo (CharUtils.makeTitle) +
  highlighted desc+status (descWithStatus) + the java action buttons
  (makeActionsBlock) for mobs; Stats rows = CharUtils.statsPairs
  ("label|value", the 100-roll sampling stays java; the group breaks =
  new {pad=N} spacer rows; Catalogus/Journal = new sticky buttons - click
  runs WITHOUT hiding, the java ones stacked their windows); Buffs rows =
  the new {icontext=...} row (16px icon + label, tap fires its own
  callback WITHOUT hiding - CharUtils.showBuffInfo stacks WndBuffInfo;
  luajava rejects interface-typed ctor args). hide semantics: the java
  closed only via back/outside (readyAndIdle) and cleared markers - the
  lua onHide does both. Registry: _G.ScriptedWindows.charWnd =
  {window, target} (the bot branch reads .target). ENGINE: overflowDump
  judges boxes by contentRight (BasicBox, recursive) - the alignWidth
  spread gap counted as width made every stat row a phantom overhang.
  Bindings: Char friendly/getDescription, clearMarkers/mark/markTarget
  annotated; HeroClass title/getDescription/masteryBadge (r7b).
  Twin: 180x112 == java 180x112 (hero), 180x97 mob, buffless rat buffs
  tab empty like java; WndBuffInfo stack verified live. audit 23
  windows x 12 combos clean.
- **r7b**: WndClass → scripts/windows/classWnd.lua (java DELETED).
  StartScene repointed (the only caller). Perks tab = the class description;
  Mastery tab (the java unlock gate + Util.isDebug, tests use showEx) = the
  subclass descs joined by a blank line; the mapping is the java switch
  table. Spec: width="wrap" + padX=4 + tabWidth=55 (the java TAB_WIDTH - a
  single tab is 55 wide, two overflow the wrapped window by 3px like java),
  pages padTop/padBottom 4, text maxWidth WIDTH-8. `RemixedDungeon.landscape`
  and HeroClass title/getDescription/masteryBadge annotated. SPEC FIX: wrap
  counts rows with NO visibility filter (tab pages are hidden by default at
  wrap time - selectTab(0) runs later). ENGINE NOTE: Visual.isVisible (all
  Texts) is a camera-bounds check, NOT the parent visibility chain - hidden
  pages' texts pass Gizmo-style visibility; overflowDump/wrap now walk the
  getVisible chain themselves (chainVisible); hidden-page BUTTONS are gated
  by isActive (the chain), which the engine's Button.hotArea checks.
  Twin: 101x63 == java 101x63 (perks), 156x63 mastery (java max(pageW));
  differing px 156 = the tab-label ~1px offset only, all content
  pixel-identical. audit 21 windows x 12 combos clean.
- **r6d**: WndBadge → scripts/windows/badge.lua (java DELETED). The
  window is content-wrapped: new spec `width = "wrap"` (widest visible row
  + padX; the vbox recentres, HBoxes re-maxWidth'd to the wrapped inner
  width - buttons sized pre-wrap keep the placeholder width, wrap windows
  must not rely on it) + new `padTop` (rows start there; symmetric with
  padBottom). The 2x banner icon + the one-shot BadgeBanner shimmer stay
  java (effects/BadgeHelper: icon/highlight); the shimmer was measured a
  fast one-shot (screenshot burst 3x identical - it finishes before any
  screenshot round-trip), qwen confirms the glow ON the lua render. Twin:
  46x49 == java 46x49 EXACT, differing px 1034 = the yellow text row
  rasterization only (icon + chrome pixel-identical). BadgesList repointed;
  endpoint case badge_lua (THIS_IS_SPARTA); audit 19 windows x 12 combos
  clean.
- **r6c**: WndInfoCell → scripts/windows/infoCell.lua (java DELETED).
  Data (title/desc/icon incl. the object-sprite scaling, water texture and
  the debug cell dump) assembles in `levels/CellInfoHelper` (java, level
  data - not dialog logic; TradeHelper precedent); the window is lua with
  the scroll row - the java window had NO height cap (long descs grew past
  the screen); the lua window caps at 120 like every info popup.
  Spec note: padBottom=-2 (the java window ends at the text, no bottom
  slack - unlike GenericInfo which carries 2px). Endpoint case
  infocell_lua; audit 12 combos x 18 windows clean. Twin: window size
  EXACT (120x34 == java same-session), title/ink runs identical; residual
  = the accepted reflow class + a 1px chrome-edge column. The real
  InformerCellListener flow opens the lua window (verified live; the
  "selector is null" NPE under the debug drive predates the migration -
  same line in the old file).
- **r7a**: autoTestAi scripted-window dispatch (see the commit) - the bot
  answers trap/chasm prompts again (18 chasm + 2 trap natural dispatches in
  the proof run, levels advancing, zero lua errors), unknown scripted
  windows take cancel semantics (last button).
- **r6b**: WndInfoItem → scripts/windows/infoItem.lua (java DELETED).
  Callers repointed: InformerCellListener (heap examine),
  CatalogusListItem (catalog tap), Library.infoWindow. ScriptedWindow icon
  gained a Heap branch (ItemSprite(Heap) - unopened chests render the chest
  sprite; bare peek-less heaps have no Item to pass). Item.toString
  @LuaInterface (title source). Titles capitalize via JavaUtils (the game's
  item names are lowercase). descColor = TradeHelper:titleColor with a 0 →
  TITLE_COLOR fallback (the java plain-title purple). Endpoint cases
  infoitem_lua / infoitem_up_lua (green +2 title) / infoitem_heap_lua.
  Verified: same-session twin diff - window 120x58 == java, TITLE BAR
  PIXEL-CLEAN (the r6a title deviation did not reproduce on this build;
  the description zone shows the r4 reflow class: multi-paragraph strings
  shift one line, per-line ink sums identical). Audit 12 combos x 17
  windows clean; qwen read all three shapes (chest 宝箱 + icon, +2 green
  title, plain sword). RemixedRPG's Functions.lua bindClass("WndInfoItem")
  is bind-only, never constructed - not a reference per the delete rule.

- **r6a (this round)**: spec `id` (+ _G.ScriptedWindows registry,
  getScriptedId), scroll rows (flexible-zone maxHeight absorption), native
  tab strip (WndTabbed look, hidden-page overflow/touch exclusion), the
  onHide forwarding fix; specDemo.lua fixtures + tabs_lua/scroll_lua cases;
  audit WINDOWS + scriptedId in the open_window response. Verified: scroll
  120x68 == java WndInfoItem size, cap absorption; tabs measured uniform
  (bg 277==277, selected ink alpha 1.0 vs 0.6), localized strip labels;
  onHide flag proof; CJK audit subset 6 langs x 2 orientations x 14 windows
  clean; qwen passes (labels, glyph completeness control-experimented
  against the java twin).

- **r1 (ec36776a6, 41fb80d09)**: ScriptedWindow + window.lua; WndChooseWay →
  chooseWay.lua (pixel-identical, java deleted; WndLibraryEntry/WndPortalWarning
  unreferenced, deleted).
- **r2 (287a519a1)**: row spec on VBox/HBox (`h` boxes, align/gap/dx);
  WndTilesKind → tilesKind.lua, WndBalance → weightBalance.lua (pixel-identical,
  java deleted).
- **r3 (2faf62cc6, 7cd24ef4a + html fixes a8e3d5bca, 03b7296e0)**: nested
  `v` boxes; `icon` accepts any Image; `window.options{}` helper; Icons +
  TrapHelper bindings; Hero.resume annotated; WndStepOnTrap →
  stepOnTrap.lua, WndChasmJump → chasmJump.lua (java deleted; both 0
  differing px at 160x58 vs the java twins before deletion; full Yes/No
  flag flows verified through the real java triggers).
- **r5 (this round)**: tilesKind buttons stacked full-width vertically - the
  side-by-side auto layout overlapped in RU (java twin rendered from
  `287a519a1^` shows the same overlap, so it was faithful, but broken) - and
  the window widened 100 → 120 (the stack at 100 was 165 tall, past the
  160-UI landscape canvas); resurrect narrowed 252 → 160 (java was one long
  line). Tooling: ScriptedWindow.overflowDump() (sticks-out/overlap detector,
  +1 GLog.w per window) surfaced in /debug/open_window as "overflow" along
  with "screen" (UI canvas) and "fits" (inner window rect vs the canvas);
  desktop /debug/screenshot_window?pad=N crops the live ScriptedWindow via
  its own camera; /debug/set_lang[?lang=] switches the UI language like the
  settings dialog (validated - uiLanguage writes the pref BEFORE
  useLocale resolves the file, a bad code would poison the persisted locale);
  desktop /debug/window_size?w=&h= flips the desktop orientation (the game
  is landscape = window aspect since eb539e12; the resize restarts the
  scene). tests/http_api/window_all_langs.py - 18-language audit, both
  orientations (12 windows each; fails on non-empty overflow, a window that
  does not fit the screen, a language switch that did not take, or a window
  that fails to open; --shots saves per-lang PNGs).
- **r4**: WndResurrect → resurrect.lua, WndTradeItem →
  tradeItem.lua, WndPortal/WndPortalReturn deleted (their only user was
  portal_gate.lua, rewritten to `showTravelWindow` + PortalHelper).
  Spec: width="fullscreen", modal, onHide, icon color, size="medium".
  Bridges: ResurrectHelper, TradeHelper, PortalHelper; Item.quantity/info +
  Char.gold annotated. Debug endpoints: wnd=resurrect_lua[_necro],
  trade_buy_lua, trade_sell_lua, portal_lua[_return] (+ ScriptedWindow
  debugLabels). Tests: window_compare.py r4 section (sizes, trade gold/
  stock/re-show/cancel flows, sell whole-stack, resurrect Yes ankhsUsed +
  No another-try, portal open/close). resurrect pixel diff 0 px vs the java
  twin (same-session render of the old classes).

  Platform check (bd ipqj):
  - **desktop**: full suite green on the final build, mod sweep 7/7 PASS.
  - **android** (fdroid debug apk, API 24 emulator): dialogs open (120x53 /
    120x58 portrait), real-trigger flows pass, screenshot vision-checked
    (TITLE_COLOR title, clean render). `&trap` html-style entry params are
    html-only; android uses the same /debug endpoints as desktop.
  - **html**: the bundle builds with all r3 code, but boot was (and is)
    broken - fixed this round: `commonClasses.lua` died at bind time since
    the items migration (Nov 26): 8 bound classes were absent from the html
    interface map (MasteryItem r1, TrapHelper/Icons r3, plus pre-existing
    ClassArmor and the nested Slot/Glyph/Enchantment/Reason). Fix: the
    annotation processor now keys NESTED annotated types by their own
    (dotted) name instead of crediting the outer class, the ReflectionSupplier
    regex accepts `$`, and all 8 classes carry @LuaInterface. html now boots
    past script loading; the NEXT blocker is pre-existing debt:
    InitHero.json hero init stack-overflows on TeaVM
    ("bad InitHero.json ... Maximum call stack size exceeded", item creation
    chain) - tracked in bd. Notably the desktop "sandbox" never hid members
    (canAccessMethod/canAccessField have no callers; only bindClass is
    gated) - Hero.resume's annotation is only load-bearing on html.

