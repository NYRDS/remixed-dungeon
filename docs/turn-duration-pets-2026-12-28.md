# Turn duration with numerous pets — profiling report (bd 4gn2, 2026-12-28)

Investigation of user-visible turn duration when the hero has many pets
(SummonBeast packs, RaiseDead hordes, domination chains). Profiled on master
(0bd2cb691) headless; structures cross-checked on beta.8 (55c6d1966, 32.4.fix.2)
— both branches share every root cause below.

## Harness

- `RemixedDungeonHeadless` `--pet-bench` (new): enters a quiet 64×64
  ScriptedLevel, spawns N pet rats (real Rat lua script, Wandering AI) +
  N/3 hostile skeletons, times full simulation rounds (`hero.spendAndNext(1)`
  + `Actor.processTurnBased`) — the CPU the game thread pays per hero turn.
- Frame-loop test: headless game at 30fps, turns driven via `/debug/lua_eval`
  (`spendAndNext`), pets + foes spawned live; walltime per turn measured
  client-side (includes sprites, tweens, tilemap, GC).
- JFR (`settings=profile`) + GC log for attribution.

## Measured

Sim cost per hero turn (quiet level, wandering pets — the common idle-horde load):

| pets | actors | avg ms/turn | scheduler ms | act bodies ms |
|------|--------|-------------|--------------|----------------|
| 0    | 22     | 0.45        | 0.0          | 0.5            |
| 10   | 34     | 0.89        | 0.1          | 0.8            |
| 20   | 55     | 1.36        | 0.3          | 1.2            |
| 40   | 106    | 3.5         | 0.9          | 3.0            |
| 80   | 199    | 5.7         | 2.5          | 3.8            |

Doubling pet count ≈ triples turn cost — **quadratic scaling**, driven by:

1. **Scheduler**: `Actor.nextActor()` copies + sorts the whole actor set once
   per ACTOR turn (`Actor.java` nextActor) — O(n log n) per act, O(n² log n)
   per hero turn — and refills the `chars` occupancy multimap on every call
   (O(n²) HashMap puts + Integer boxing per turn). The map is already
   maintained incrementally by `Char.setPos` (freeCell/occupyCell), so the
   refill is pure waste; the sort duplicates order that a persistent queue
   would hold for free.
2. **Buff-iteration flood**: `Char.hasBuff/buffLevel` iterate the
   `LinkedHashSet<Buff> buffs` (an iterator allocation per call, not
   scalar-replaced — megamorphic `getEntityKind` in the loop body). They are
   called from `Mob.friendly` (AMOK checks ×2 per chain hop), which itself
   recurses through owners and is invoked per candidate char by
   `chooseEnemy` and per mob by `checkVisibleEnemies` — O(pets × chars ×
   chain) per turn.
   JFR: **`Char.hasBuff` is the #1 CPU frame (~10% of samples)** and
   ~1.5GB/… of sampled allocation weight (38% of the top-15 classes);
   `TimSort` (~15%) + `nextActor` (5%) are the scheduler share.
3. **Combat GC churn**: with pets fighting (120 pets + 40 skeletons, 796
   actors), young GC runs every ~1.7s at ~600MB/cycle (≈350MB/s allocation),
   pausing 2-6ms each (desktop numbers; Android ART pays more).
   Top allocation sites: `hasBuff` iterators, `occupyCell` Integer boxing,
   `CharsList.getById` boxing, `charsDeterministic` array copies, effect
   sprites (PointF/Quad).
4. **Frame-loop impact** (30fps, 796 actors): quiet turns stay 1 frame
   (33ms), but combat turns stretch to p90=69ms, max 177ms — sim batch
   (~40-80ms extrapolated from the scheduler numbers at that actor count)
   plus GC. On phone-class hardware the same batch is 5-15× slower: the
   reported "turns take long with many pets".
5. **Per-pet per-turn floor**: every pet pays a ShadowCaster cast (~300 cells
   + full-level array fill) and, while wandering, a full BFS
   (`PathFinder.getStep`) EVERY turn — even stationary pets with nothing in
   sight. Linear per pet, but it is the per-act floor that keeps idle hordes
   above 30µs/pet/turn.
6. Baseline amplification: busy town levels already carry ~190+ actors before
   any pets; every root cause scales with TOTAL actor count, not pet count.

Beta.8 parity: same per-actor-turn `Collections.sort` in `nextActor`, same
`friendly`/AMOK chain, `buffs` is a plain `HashSet` (iterator allocation per
`hasBuff` still), java `chooseEnemy` iterates `Actor.chars.values()`
(pre-vfs4, no extra sort), same per-act FoV + per-step BFS.

## Fix directions (candidates)

- **A. Incremental scheduler.** Replace copy+sort-per-actor-turn with a
  persistent ordered structure (TreeSet keyed by (time, seqKey), or a
  calendar/heap queue) + incremental occupancy map. O(log n) per
  add/remove/peek. Must reproduce the exact (time, seqKey, hero-first,
  turnOffset) order — MP lockstep contract (bd vfs4/5mmz) depends on it;
  needs a determinism_check pass.
- **B. O(1) buff queries + friendly fast path.** Maintain a
  kind→count/level map alongside `buffs` (updated in Buff add/detach);
  `hasBuff/buffLevel` become lookups. Give `friendly()` a fraction-based
  fast path (fraction decide → no chain, no AMOK scan) with the owner-chain
  kept only for ambiguous cases. Kills the #1 CPU frame and the dominant
  allocation flood. Low risk, no behavior change.
- **C. FoV cache for stationary chars.** Skip ShadowCaster when (pos,
  viewDistance, blindness, losBlocking version) unchanged; copy the cached
  array into the shared `level.fieldOfView` (consumers keep semantics).
  Needs a losBlocking version counter bumped by the few mutators (doors,
  trample, burn).
- **D. Secondary**: avoid `charsDeterministic`'s full sort per chooseEnemy
  (sort once per turn, or reuse scheduler order); reduce Integer boxing in
  `chars`/`CharsList` (primitive-keyed structures); pet-step pathfinding
  reuse. 

Estimated impact if A+B+C land: idle-horde sim cost at 100+ pets drops from
~7ms to ~1ms desktop (≈10×), combat GC churn ~350MB/s → well under 100MB/s;
phone turn batch from hundreds of ms to tens.

## Implementation (2026-12-28, master)

Shipped A+B+C on master:

- **B1** `Char`: kind→count buff index + `buffSnapshot` array; `hasBuff(String)`
  is a HashMap lookup, `buffLevel(String)` and the Class queries iterate the
  allocation-free snapshot; `forEachBuff`/destroy-loop reuse it. The index
  tracks the SET MUTATION result (`Set.add/remove` return value) — attach and
  detach are idempotent-reentry (Buff.detach fires twice: self-detach + the
  destroy loop) and an unconditional index update corrupted counts → twin
  divergence (caught by determinism_check 12345, fixed).
- **B2** `Mob.friendly`: hostile-fraction fast path — when the base fraction
  check says hostile for the mob AND its owner, and chr is not a hero (the
  only chain/kin escape hatches are owner ids and class-kin heroes), the full
  chain provably returns hostile too.
- **A** `Actor`: turn-based queue replaced with a lazy min-heap of
  (time, actor) entries ordered by the exact old comparator (time,
  hero-first, turnOffset, seqKey); entries pushed on add/spend/postpone/
  fixTime, stale entries discarded on peek, winner PEEKED not popped (a
  no-spend act keeps the head, like the old sort); chars occupancy map is
  maintained incrementally (setPos/add/remove already did) — the per-call
  clear+refill and the full sort are gone. `nextActor()` has a rebuild
  safety net for missed time hooks. Realtime `getNextActor` untouched;
  pushes are gated off in realtime mode (no leak).
- **C** `Level.updateFieldOfView`: per-actor FoV cache (pos, view distance,
  blindness, level.losVersion key) for plain mobs; heroes / mind vision /
  awareness chars bypass. `losVersion` bumped in `Level.set` (doors, trample,
  discovery — every runtime terrain flip routes through it).

Result (same bench, final build):

| pets | actors | before ms/turn | after ms/turn |
|------|--------|----------------|----------------|
| 0    | 29     | 0.45           | 0.30           |
| 10   | 44     | 0.89           | 0.61           |
| 20   | 66     | 1.36           | 0.80           |
| 40   | 113    | 3.53           | 1.65           |
| 80   | 208    | 5.73           | 2.57           |

Scheduler share at 80 pets: 2.5ms → 0.1ms. Passive (idle-horde floor):
4.5 → 1.3ms. Quadratic growth is gone; what remains is linear per-pet act
cost (FoV+AI+path), which the FoV cache flattens for stationary pets.

Gates: determinism_check PASS at 12345/777/31337 (baseline verified PASS
first in a clean worktree — the first FAIL was the buff-index idempotency
bug above, fixed); det_soak 777 PASS (twin bot, town→depth 5, byte-identical
state-hash traces); mod_levels_test base PASS (18 levels, 0 errors);
headless unit tests PASS; lint_lua_format 0 errors.

Not done (candidates for follow-up): `charsDeterministic` still sorts per
chooseEnemy call; `CharsList.getById` Integer boxing; per-step BFS for
wandering pets; realtime `getNextActor` per-frame sort; render-side sprite
costs with many visible pets (not measurable headless).

## Repro recipes

- Bench: `java -jar RemixedDungeonHeadless/build/libs/RemixedDungeon-Headless.jar
  --pet-bench --pet-counts=0,5,10,20,40,80 --pet-rounds=300 --bench-levels=64
  --bench-seed=42` (rundir needs `mods/` overlay + `strings_*.json`; see
  tools/mod_levels_test.sh for the base-game rundir shape).
- Frame loop: run headless with `--webserver=18080 --class=WARRIOR --fps=30`,
  spawn pets via `/debug/lua_eval` (`RPD.MobFactory:mobByName("Rat")` +
  `setFraction(RPD.Fraction.HEROES)` + `setOwnerId`), drive turns with
  `RPD.Dungeon.hero:spendAndNext(1)`, time calls from the client.
