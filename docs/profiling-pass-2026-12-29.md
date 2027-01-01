# Profiling pass 2026-12-29 — allocation, algorithms, threading, caching (master + beta.8)

Follow-up to `docs/multithreading-opportunities-2026-12-03.md` (T1-T7) and
`docs/turn-duration-pets-2026-12-28.md` (bd 4gn2: scheduler heap, buff-kind
index, friendly fast path, per-mob FoV cache). This pass extends coverage to
the render path, startup/transition, the lua boundary and the beta.8 release
line, with JFR attribution of the *remaining* costs. Investigation only; the
only code touched is the beta.8 bench harness (see §beta.8 WIP).

## Method

- **Dynamic**: master desktop JVM, pet-bench (bd 4gn2 harness) at
  0/10/40/80 pets × 300 rounds with JFR `settings=profile` (8 s of steady-state
  wandering-horde turns); desktop GL run of the levelsTest bot (~8 min,
  JFR) for boot + frame path; beta.8 headless bench, before/after the 4gn2
  port (same level `SewerLevel` id `2`, seed 42).
- **Static**: four parallel sweeps (render/frame path, per-turn residual,
  startup/transition/save + port-status, caching), all call-chain traced,
  spot-verified by hand. Numbers below are desktop-JVM; Android ART pays
  5-15× (device numbers in the 12-28 doc).

## Baseline confirmed

Master `de0ac0972` fixes are live on `fd447ac0d`: 80 pets/200 actors =
2.3 ms/turn avg (wandering), scheduler share 0.0 ms/turn, `nextActor` heap
works, `hasBuff` no longer sampled. The 12-28 doc's after-table reproduces.

# Master findings

## A. Per-turn simulation residual (JFR-attributed)

The remaining pet-horde turn is now **pathfinding + dispatch + iteration**,
in this order. All sites verified on `fd447ac0d`.

| # | Finding | Evidence | Cost shape |
|---|---------|----------|------------|
| A1 | **`Dungeon.findPath` does ~3 full-map passes before every BFS**: `BArray.and_not/or` over W*H `passable`/`avoid` into static `Dungeon.passable` (Dungeon.java:1518-1541), `markActorsAsUnpassableIgnoreFov` iterates **all** chars (Dungeon.java:1423-1428), `markObjects` all objects (1430-1448); then `PathFinder.getStep` adds `Arrays.fill(distance, MAX)` + BFS (PathFinder.java:67-95,133). `getStepBack` = two BFS + goals pass (97-125). Per moving mob per turn. | JFR CPU: `getStep:82`, `isBlocked`, `and_not`, `buildDistanceMap` = top frames; `getCloser`/`findPath` top of stacks; alloc: LinkedHashMap iter 96 MB/8s from `markActorsAsUnpassable` | O(n·W*H) per hero turn — the true per-act floor multiplier |
| A2 | **`Actor.charsDeterministic` copy+sorts all chars per `chooseEnemy`** (Actor.java:840-849; called per mob per turn via lua `RPD.MobAi:chooseEnemy`, Wandering.lua) | JFR alloc: 133 MB/8s LinkedHashMap iterators (`toArray`/`<init>`), `Object[]` 4.7 MB + TimSort frames | O(n log n) + 2 allocs per mob per turn ⇒ O(n² log n) |
| A3 | **`Char.checkVisibleEnemies` allocs ArrayList + scans hero+all mobs per act** (Char.java:312-334,359-380) | traced; runs for every char's act | O(n) scan + 2 allocs per act ⇒ O(n²) |
| A4 | **Lua hook-name → LuaString per probe**: `LuaScript.hasMethod` = `getScript().get(method)` coerces the String per call; plus `getScript()` fires `EventCollector.setSessionData("script", …)` **every call** (LuaScript.java:63-70,148-150) = `FirebaseCrashlytics.setCustomKey` per call on googlePlay (2× per optional hook) | JFR alloc: `[B` 100 MB + `[C` 54 MB per 8s from `valueOf:3180 <- get:1154 <- hasMethod:149`; `PairVarargs` 101 MB luaj-internal | per hook per mob per turn; **IPC write per call on Play builds** |
| A5 | **`Belongings.ItemIterator` allocated per act per char** (Belongings.java:597-610: `EquipableItem[5]` + bag iterator; `Char.act` iterates belongings every act, Char.java:368-371) | JFR alloc: `Bag$BagIterator` 41 MB/8s | 2 allocs per char per act |
| A6 | **`CharsList.getById` + `Actor.chars` occupancy box Integers per lookup/step** (CharsList.java:33-39; Actor.java:433-442; also `randomRespawnCell` boxing in the bench) | JFR alloc: `Integer` 42 MB/8s | GC churn spread wide |
| A7 | **`Blob.evolve` allocates a fresh `boolean[W*H]` (`BArray.not(solid)`)** per active blob per turn (Blob.java:110-131) | traced | W*H alloc + ~2×W*H ops per blob per turn |
| A8 | **`Mob.speed()` runs lua `onSpeed` unconditionally per step** (Mob.java:647-650, not optional, no gating; re-coerces parent) | JFR: `speed:650 <- doStepTo` | lua round-trip per mob per step |
| A9 | **Realtime `getNextActor` per-frame full sort + 2× array copy + occupancy refill** (Actor.java:453-474,570-639) — realtime mode only; the turn-based path is fixed, realtime still pays the old shape every frame | traced | O(n log n) per frame at 30fps |
| A10 | **`MobItemAi.countVisibleEnemies` copies the whole mob roster per humanoid per turn** (`getCopyOfMobsArray`, Level.java:2340; via Wandering.lua tryUseItem IDLE) | traced | O(n) copy per mob per turn |

Fix directions (no threads involved): turn-scoped recomposition of the
combined `passable` grid (patch only mover-entered/vacated cells) + a
chars-version-keyed `charsDeterministic` snapshot; missing-hook memo +
`static final LuaString` constants for hook names + hoist `setSessionData`
into the LuaScript ctor; scratch-iterate `level.mobs` instead of copying.

**Determinism caveats (lockstep contract, bd vfs4/5mmz):** candidate order in
`chooseEnemy` feeds the RNG draw stream; the combined-passable grid decides
which failed-step rerolls happen (`Level.randomDestination` rejection loop).
Both must stay bit-identical per world state — a snapshot keyed on a
membership/position version counter, and identical block-set composition, are
the safe shapes. A4/A5/A6/A7/A8/A10 have no determinism exposure.

## B. Render/frame path (60 fps)

| # | Finding | Frequency |
|---|---------|-----------|
| B1 | `Toolbar.update` → `PetInventoryManager.hasPets(hero)` scans **all** mobs + allocates an ArrayList **every frame**, only to toggle a button (Toolbar.java:154-163, PetInventoryManager.java:215-231) | 60/s always |
| B2 | `FogOfWar.draw` falls through to a full `Arrays.equals` over W*H ints **every frame** when fog is unchanged — the `dirty` flag it checks is `Image.dirty`, which `Image.draw`'s `updateFrame()` re-sets/clears every frame (FogOfWar.java:154; Image.java:150,170-176,209-210) | 60/s |
| B3 | `Image.draw` unconditionally `updateFrame()`+re-`put`s 16 floats per drawn image per frame (hundreds/frame) — defeats every dirty-gated optimization layered on top | 60/s per sprite |
| B4 | `Scene.update` runs `runOptionalNoRet("onStep", getSimpleName())` — a Java→lua→Java round trip per frame whose default handler is an **empty closure** (Scene.java:74; gameScene.lua:14-25) | 60/s |
| B5 | `GameLoop.runUpdateStep` allocates 2 sentinel `new KeyEvent` per frame (GameLoop.java:508,532) | 120/s |
| B6 | StartScene's Challenge/Facilitation buttons rebuild icons (2 `Image` + 2 direct ByteBuffers + RectFs) every frame (ChallengeButton.java:52-55, FacilitaionButton.java:52-55) | title only |
| B7 | `Group.getFirstAvailable` O(n) scan per effect spawn (GameScene.java:1191-1213); `Gizmo.isActive` recursive ancestor walk per gizmo per frame (Gizmo.java:78-84); `CharSprite.play` allocs `boolean[]{false}` per animation switch (CharSprite.java:681-697) | proportional |

B2/B3 share a root cause: the Image dirty-flag is per-frame, not
per-change. Fixing B3 properly (dirty only when frame/flip change) makes B2's
guard usable; keep the bd 5tq1 fog self-heal via a separate texture
generation counter.

## C. Startup / transition

- **T3 (fonts on GL thread) — still open, both branches.** Desktop boot
  rasterizes every unique locale glyph at oversample 4, twice per size
  (generateData + generateFont), incl. the 18.9 MB `LXGWWenKaiScreen.ttf`
  fallback for CJK (SystemText.java:310-353,93-121).
- **T5 (startup parallelism) — still open.** `strings_en.json` (3045 lines,
  one `new JSONArray` per line) + locale file parsed serially, twice the size
  for non-en (StringsManager.java:116-175,201-213, both branches).
- **T2 (level gen off stepExecutor/stepLock) — still open, both branches**
  (InterlevelScene.java:198/185; Dungeon.java:530/255). Master's
  `Random.enterDeterministicScope` wrapping of `DungeonGenerator.createLevel`
  is the prerequisite for moving it off-thread and exists **only on master**.
- **T4b (async texture decode during InterlevelScene fade)** — new concrete
  candidate: `TextureCache.clear()` per scene switch + full re-decode on GL;
  decode on worker + upload on GL is the shape; HTML falls back inline.
- `Level.initSizeDependentStuff` allocates ~15 W*H arrays + rebuilds
  NEIGHBOURS tables per level (Level.java:581-627) and a failed `build()`
  repaints the whole map in the retry loop (Level.java:696-704) — bounded,
  but the array churn per transition is real.
- `Bestiary` static init self-tests the whole bestiary tree on first use
  (Bestiary.java:23-32).

## D. Caching (both branches unless noted)

| # | Finding | Note |
|---|---------|------|
| D1 | **`StringsManager` runs `replaceAll("(?<!\")…")` — fresh `Pattern` compile + full-string scan — on EVERY string lookup** (master android StringsManager.java:286,291,316,327,375; beta.8 :179,184,209,220,268). The maps are cached; the processed values are not. | Highest frequency × waste; ~597 getVar/maybeId call sites; feeds every per-hit combat message |
| D2 | `Char.spend`/`nextAction` build `getCurAction().toString()` **in release builds** — the arg is evaluated before `GLog.debug` checks the level; `CharAction.toString` does level lookups + 2× `Actor.findChar` (Char.java:1090-1092,1177-1178; CharAction.java:19-45). Same on beta.8 (:1063,:1149). Also `GLog.i/p/n/w/h` run `maybeId` before the enabled check, and callers pass pre-formatted Nlg output into `maybeId` (hashes the whole message against the string map). | Pure waste in release; one-line guards |
| D3 | Nlg template resolution walks up to 8 getVar per message with no memo (master Nlg.java:482-507); gender/`Features` objects rebuilt per call (Char.java:2623-2655) | per combat message; cache keyed (key,gender,secondPerson,language) |
| D4 | Buff descriptor triple (icon/name/desc) resolved per instance via lua (master Buff.java:85-99; beta.8 CustomBuff.java:41-53) — `Buff.affect` fires constantly (REGENERATION per spawn, BLEEDING per hit) | per-kind static cache; keep the script-computed `name()`/`desc()` override path |
| D5 | `CustomItem.name()/desc()` invoke lua per call (both) — every inventory slot render | dynamic-name trap: cache only the `maybeId` regex stage, or key on level() |
| D6 | `SpellFactory.hasSpellForName` rebuilds the whole spell list per query via lua (both; SpellFactory.java:35-88/43-95) | cache + drop on `forbid`/`reset` |
| D7 | `Utils.getClassParam` **throws+catches `NoSuchFieldException` per miss** on beta.8 (Utils.java:105-136); master already caches (`paramFields`, Utils.java:159-176) — **port it** | R-table is static per build |
| D8 | `LuaEngine` compiled-prototype cache exists **only on master** (LuaEngine.java:171-194); beta.8 recompiles the same script **per spawned entity** (LuaEngine.java:155/177 plain `loadfile`; master's own comment: 300-500 ms per compile on TeaVM) | **biggest single spawn-path win on beta.8** |
| D9 | `isResourceExistInMod` = `File.exists()` syscall per mod layer per check, uncached (both; ModdingMode.java:184-190/176-181); callers include per-spawn gates | cache with mod-switch invalidation |
| D10 | `Level.tileName/tileDesc` switch + getVar per query (both) — the table-lookup refactor already proposed to Mike lands here | rebuild on locale switch |

Checked and already adequate: TextureCache get/getFilm, Tilemap dirty-region
updates, BitmapText measure-only-on-dirty, BuffIndicator counter gate,
CaseInsensitiveFileCache (after build), Sample sound cache, Char.getClassDef
static defs, ItemFactory/MobFactory catalogs (UI-only), luaj JavaClass method
maps (per-Class, cached — the annotation-scan fear does not materialize;
`@LuaInterface` exposure is build-time).

## E. Correctness smells found while profiling

1. **Encumbrance buffLevel grows unboundedly** — `Char.act` calls
   `Buff.permanent(this,"Encumbrance")` every act; `Buff.affect` on an
   existing buff does `buffLevel++` (Buff.java:485,511 master; :134,160
   beta.8; Char.java:376/394). The script never reads the level today
   (scripts/buffs/Encumbrance.lua), but the number is serialized into saves
   and anything that ever scales off it compounds. Idempotent
   ensure-present/absent on flip is the fix. **Both branches.**
2. **Image/FogOfWar dirty-flag layering** (see B2/B3) — the fog
   change-detection is structurally unreachable as a fast path today.
3. beta.8 `SaveSlots.java:30-34` claims to run "on the SaveIO worker" —
   no SaveIO exists on beta.8; the comment is stale and will mislead a port.
4. beta.8 bench harness (4gn2 WIP) referenced `ScriptedLevel` (master-only
   class, resolved reflectively → runtime ModError) and lacked the master-side
   hero-class bootstrap — **fixed in this pass** (harness-only code).

# beta.8 findings

## Port status vs master

| Item | master | beta.8 |
|---|---|---|
| T1 save-off-thread (SaveIO worker) | YES (SaveIO.java:39-158; Dungeon.java:947-953,1015,1030) | **NO** — whole save inline under stepLock incl. Library.saveLibrary + two slot sweeps (Dungeon.java:640-697,733) |
| bundle-v2 binary save | YES (Bundle.java:675-759) | **NO** — JSON-only (Bundle.java:381-431) |
| 9owy gzip-off-thread | open (gzip still on game thread, Dungeon.java:947-949) | not tracked |
| 1s14 load-parse-off-lock | open (Dungeon.java:1227-1343) | not tracked (same shape :859-961) |
| T2 LevelChanger off stepExecutor | open (InterlevelScene.java:198) | open (:185) |
| T4a double-decode fix | YES (desktop ModdingMode.java:326-353; android :348-354) | **NO** — 2 decodes per vanilla asset per scene switch (desktop :290-291; android :335-336) |
| LuaEngine prototypeCache | YES (LuaEngine.java:171-194) | **NO** (D8) |
| Utils.paramFields cache | YES (Utils.java:159-176) | **NO** (D7) |
| Determinism scopes around save/gen | YES (Dungeon.java:847,1088; DungeonGenerator.java:342) | **NO** |
| 4gn2 (scheduler heap + buff index + FoV cache + friendly fast path) | SHIPPED de0ac0972 | **WIP uncommitted in worktree — verified by this pass, see below** |

beta.8 is what release players run; the missing rows above are the
highest-leverage perf ports for it (T4a alone halves per-scene-switch decode
cost vanilla; the prototype cache removes per-entity recompiles that are
300-500 ms each on TeaVM).

## The uncommitted 4gn2 port — verified and committed (2026-12-29)

The beta.8 worktree carried a complete port (Actor heap with
`tieSeq` deterministic ties in place of master's seqKey, Char buff-kind index
+ snapshot, Mob.friendly fast path, Level FoV cache + `losVersion`,
HeadlessLauncher bench) with **no commit, no verification record**. This
pass verified it and committed it on the beta.8 branch.

**Not behaviour-identical to the old beta.8 in one respect:** the old
comparator was (time, hero-first) and returned 0 on ties, so equal-time actors
acted in HashSet iteration order. The heap adds `tieSeq` (registration order),
which changes who acts first among tied mobs (mobs created at the same `now`,
pets summoned together) and hence the RNG draw order in those groups. A
deliberate determinism fix, not a preservation; master already had seqKey.

Verified in this pass:

- pet-bench before/after on identical level+seed (SewerLevel id 2, 64×64,
  300 rounds, seed 42):

| pets | actors | before avg ms/turn | after avg ms/turn | before max | after max |
|---|---|---|---|---|---|
| 0 | 15-21 | 0.24 | 0.23 | 4.6 | 3.8 |
| 10 | 36-41 | 0.32 | 0.19 | 5.5 | 2.8 |
| 40 | ~105 | 0.97 | 0.65 | 1.4 | 1.4 |
| 80 | ~195 | **3.41** | **1.11** | **21.6** | **9.0** |

  ≈3× at 80 pets, worst-turn spike cut 2.4×; quadratic growth gone.
- harness repaired (hero bootstrap + SewerLevel/"2") — harness-only changes.
- levelsTest bot soak gate: 21 levels swept in 6 min (town → shop → spider →
  depths incl. boss-level restores `*.dat` loads), **zero lua errors** —
  exercises the heap queue, buff-index rehydration and FoV cache across real
  transitions and restores.

## Desktop gameplay leg (render path, master, ~8 min levelsTest bot)

JFR on the live GL run confirms D1 (regex churn from `getVar`/`maybeId`
through `initItem`, `initFromFile`, item-name rendering and
`extractPlainText`), plus:

- **serpent deserialization compiles a fresh lua chunk per save/load** —
  `loadstring`-based (master's prototypeCache only hooks `loadfile`), bounded
  by save size; candidate for the same cache if it ever shows on device.
- fog-of-war + water texture re-uploads dominate the `[I` budget (~34 MB /
  8 min) — legitimate per-turn `dataDirty` uploads, not a defect.
- `SystemTextBase.wrapText/measure` allocates `ColoredSegment` lists on every
  text (re)layout — moderate; falls out of D1 once lookup churn drops.
- `Gizmo.isActive`/scene `update`/lua `execute`/`onInvoke` dominate the (sparse)
  CPU samples — matches B3/B4/A4.

## Tickets filed (2026-12-29)

| ticket | priority | scope |
|---|---|---|
| `l4yv` | P1 | per-turn sim residual (A1/A2/A3/A10, lockstep caveats) |
| `j12r` | P1 | lua hook dispatch fast paths + Firebase-per-call stop (A4/A8) |
| `dxzr` | P1 | beta.8 perf port umbrella (D8 prototype cache, T4a, T1 SaveIO, D7) |
| `554t` | P2 | render frame path (B1-B7) |
| `8hcd` | P2 | StringsManager regex + processed-value cache (D1, both branches) |
| `cdpq` | P2 | eager arg evaluation in release paths (D2, both branches) |
| `wl0j` | P3 | caching sweep follow-ups (D3-D10, boxing) |
| `cs87` | P3 | Encumbrance unbounded buffLevel (E1, bug, both branches) |

Round tracker: `a8y1` (this pass).

Determinism note: beta.8 has no `determinism_check`/`StateHash` gate (those
are master-only); the port's ordering logic is the old comparator plus the
`tieSeq` tie-break (see above), and the identical logic passed master's
determinism_check at 3 seeds — residual risk is the beta.8-specific
adaptation points. The levelsTest soak below proves the port *runs*
(0 lua errors); it is not a behaviour-equivalence gate. The
`nextActor` rebuild is the safety net for missed time hooks.

**Post-review fixes (2026-12-29, both branches):**
- `losVersion` was bumped only in `Level.set`, but `markObjectFlags`
  (incl. `Trap`'s direct calls) and `Level.remove(LevelObject)` also write
  `losBlocking` at runtime — a stationary mob kept a cached FoV across a
  blocking object being placed/removed. All runtime `losBlocking` writes
  (`Level.set`, `markObjectFlags`, `Level.remove(LevelObject)`) now go
  through `Level.setLosBlocking`, which bumps `losVersion` on a real change.
- Realtime `getNextActor` removed chars from `all` without `freeCell`; with
  the incremental `chars` map they lingered as `findChar` ghosts after a
  switch back to turn-based mode. Now released.

## Threading opportunities

Nothing structural beyond the 12-03 doc — multi-engine and parallel actor
turns remain rejected (shared `Actor.all`, single Globals, lockstep). The
live queue in priority order:

1. **9owy** (gzip encode off game thread) — master, ticket open, scope
   already narrowed to SaveIO worker.
2. **1s14** (load parse off-lock) — master, ticket open.
3. **T2** (LevelChanger off stepExecutor, generation off stepLock) — both
   branches; master's determinism scopes unblock it.
4. **T3** (font pack off GL, desktop) — both branches.
5. **T5** (startup parallelism) — desktop mostly.
6. **T4b** (async texture decode) — new concrete candidate this pass.
7. **beta.8 SaveIO port** — the one big MT win the release line is missing
   entirely (T1-shaped; keep the HTML inline fallback via the
   `BuildConfig.FLAVOR_platform` pattern SaveIO already uses).

Every off-thread path must keep the ConcurrencyProvider single-thread
fallback (HTML).

## Recommended order

**beta.8 (release line, players pay these costs today):**
1. Commit the verified 4gn2 port (measured 3× on the release line).
2. Port LuaEngine prototypeCache (D8) — verbatim, engine-local, `reset()`
   already bumps generation on beta.8.
3. Port T4a (double-decode kill) + T1 SaveIO + paramFields (D7).
4. Port the StringsManager processed-value cache (D1) — both branches.

**master:**
1. Lua-hook fast paths + Firebase-per-call stop (A4) — allocation king,
   zero determinism exposure.
2. Per-turn residual (A1/A2/A3/A10) — with the lockstep caveats noted.
3. Render fixes (B1-B5) — small, local; expected no behavior change, to be
   confirmed per item: B4 must keep the `onStep` dispatch for mods that
   override it, and B2/B3 needs the separate fog generation counter.
4. D2 debug-guards, D3-D6, D9-D10 caches.
5. T2 → T3 → T5 → T4b.
6. Correctness smells (E1-E3).

## Measurement caveats

Desktop JVM numbers understate Android ART costs (12-28 device numbers:
turn batch 5-15× slower). The pet-bench excludes render/sprite costs
(headless). beta.8 bench numbers are not cross-comparable with master's
(SewerLevel vs ScriptedLevel base actor sets); per-branch before/after is
the meaningful comparison. GC churn figures are young-gen sample weights
over an 8 s window, not totals.

## Artifacts

- JFR: `/tmp/prof1229/master80.jfr`, `/tmp/prof1229/desktop2.jfr`,
  `/tmp/prof1229/beta8wip80.jfr` (ephemeral)
- bench outputs: `/tmp/prof1229/{master,beta8wip,beta8base}_bench.out`
- parsers: `/tmp/prof1229/jfr_alloc.py`, `/tmp/prof1229/jfr_stacks.py`

---

# Addendum 2026-01-01 — frame pacing and the GL thread on a real device

Follow-up to §B, prompted by "fixed-size atlases / trim transparent margins".
Measured on CPH2219 (Adreno 610, Android 13, 60 Hz, 1080×2400), debug build,
idle hero at depth 5 (SewerBoss), with `/debug/texture_health` (binds, draws,
bindTime, sceneDrawTime) and `/debug/sample_stacks` (`7d…`→ `0719f6e38`).
Not measurable on this phone: GPU busy (sysfs denied), battery current,
`batterystats` power estimates (computed drain 0). simpleperf is refused.

## What an idle frame costs

| | value |
|---|---|
| Process CPU, continuous mode | **~79% of one core** (title scene ~64%) |
| GL thread | 68% (user 61 / sys 7) |
| — `GLES20.glClear` | 44% of GL-thread samples ≈ 5 ms/frame |
| — draw submission (`glDrawElements`, 2×`glVertexAttribPointer`, uniforms) | ~25% |
| — `eglSwapBuffers` | 8% |
| Update thread (`stepExecutor`) | **< 0.5% of a core** |
| Draw calls / texture runs | 90 / 76 |

- **The `glClear` time is not work.** It is the Adreno user-mode driver
  busy-polling the frame-buffer release fence. Evidence: with the clear skipped
  the wait moves to the first `glDrawElements`; with *all* drawing disabled it
  is still 78% of GL-thread samples; it is unchanged at a quarter of the pixels
  (`setFixedSize` 0.5×) and with a no-depth/no-stencil EGL config. The frame is
  not GPU-fill-bound; it is waiting for the display to hand back a buffer.
- **Draw submission is ~6.5 ms/frame for 90 quads** (≈70 µs per quad: 13 GL
  calls each — bind path 6, uniforms 4, attrib pointers 2, draw 1).
- **§B's B1–B5 do not register on device at idle**: the update thread is under
  0.5% of a core. They were desktop-JFR noise; keep them P3 at most.

## What was tried (experiment build, not committed)

| Variant | Process CPU | Notes |
|---|---|---|
| Baseline (continuous) | 79% | spin 44% |
| Choreographer vsync → `requestRender`, 60 fps | 77% | no gain; +7.5% on the main thread for the callbacks |
| Same + start delay 0…14 ms after vsync | 76–89% | **no effect at any delay**; one run showed 8% spin (buffer-count luck, not reproducible) |
| Render every 2nd vsync (30 fps) | 74% | thread parked 60% of the time, spin gone; **per-frame draw time doubles 6.5 → 13 ms** |
| Render every 3rd vsync (20 fps) | 66% | 13.9 ms per frame |
| Skip frame clear | 92% | wait moves to first draw, no saving |
| No-depth EGL config / half resolution | 96% / 91% | no saving |

The 30/20 fps rows are misleading as CPU-time: with less work the scheduler
moves the thread to a little core at low frequency, so each frame takes twice
the wall/CPU time. Instruction count halves; CPU-% does not. Energy could not
be measured here — treat "fewer frames ⇒ less energy" as expected, not shown.

## Texture atlas verdict

Texture switching is ~1 ms/frame (`bindTime` 0.5–1.1 ms, 85–95 binds; early-out
for already-bound ids → 0.15–0.3 ms, bd rr52). 90 draws form 76 texture runs, so
order-preserving batching would merge ≤15% of draw calls. Transparent margins
are memory only (781 PNGs = 18.95 MPix, 10% opaque). Atlas + trim: **not worth
it** (bd 1fmu).

## Levers, ranked

1. **Render fewer frames.** Everything above is per-frame. The existing FPS
   limit setting is a no-op on Android (`Game.updateFpsLimit()` is empty; only
   desktop calls `setForegroundFPS`). Driving `GLSurfaceView` in
   `RENDERMODE_WHEN_DIRTY` from a Choreographer callback that renders every
   N-th vsync makes it real, with the GL thread parked (not spinning) between
   frames. Needs a product decision on defaults (30 fps when idle vs always).
2. **Static scenes on demand.** Title and most menu scenes have no animation
   after `fadeIn`; render only on invalidation there.
3. **Per-quad GL-call trims** (android bind early-out rr52 ≈ 0.3–0.5 ms/frame,
   uniform uploads only on change). Small; each is a few % of the GL thread.
4. Not worth: atlas, margin trim, same-texture batching, B1–B5.

Energy measurement needs a rooted device or a USB power meter.
