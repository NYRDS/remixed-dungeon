# Code duplication & verbosity report — 2026-12-03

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

## Headline numbers

| scope | files | clones ≥12L | dup lines | % |
|---|---|---|---|---|
| real java sources (5 modules) | 732 | 191 (≥12L) / 52 (≥25L) | 5,072 | 7.6% |
| `scripts/` lua | 595 | 93 (≥8L) | 1,232 | 4.2% |

(First raw run over the whole tree said 45.7% — that was `rundir/`, `l10ns/` copies and webapp build artifacts, not source. Always scope to real source paths.)

## A. Platform twins Desktop↔Headless — RULED OUT for now (Mike 2026-12-03)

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

## B. Same-module java clones ≥25L (main module, 19 entries, 631 dup lines)

- **Level painter family** (watabou heritage): `IceCavesLevel`↔`CavesLevel` ×3,
  `CavesBossLevel`↔`CavesLevel` ×2, `CityBossLevel`↔`CityLevel`, `HallsBossLevel`↔`HallsLevel`,
  `NecroLevel`↔`PrisonLevel`, `FakeLastLevel`↔`LastLevel` ×2 (~300L). Known painter-copy pattern;
  fine to leave unless a level family gets another copy.
- `Blob`↔`ScriptBlob` 40L (tile/evolve plumbing) — candidate to push down into Blob base.
- `DeathStroke`↔`Devour` 34L — two effect classes differing only in params/strings.
- `Armor`↔`Weapon` 30L (kind/upgrade plumbing).
- `ElmoParticle`↔`FlameParticle`, `JSONPropertyIgnore`↔`JSONPropertyName` (vendored),
  `DashboardItem`↔`ModsButton`, `AllowStatisticsCollectionScene`↔`WelcomeScene` — minor.

## C. Lua clones (scripts/, ≥8L)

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

## D. Verbosity hotspots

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

## E. Negative result — previous hunt is complete

No exact-match idiom family with n≥4 occurrences (4–15L) exists anywhere in java or lua.
The 13 raw `scripts/windows` require call sites hunted last session are all gone —
`ScriptedWindow.show/showMethod` is the only remaining reference pattern. Remaining small
repetitions have drifted (variable renames), so exact-match tooling can't find more; the
rest of the dedup value is in sections A–C.

## Suggested order of attack

1. Lua copy-extend fixes (bd remixed-dungeon-kjis): ChaosShieldLeft → extend ShieldLeft; shared painter base; `depthScaled` helper into `lib/mob.lua`; artifact attach/detact helper into `ItemUtils`.
2. `Blob`↔`ScriptBlob` + `DeathStroke`↔`Devour` extractions.
3. Level painter family — only if a level family gets another copy.

(Platform-twin sharing: ruled out for now, see section A.)

## Outcome log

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

## Remaining migratable & collapsible (final, 2026-12-03)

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
