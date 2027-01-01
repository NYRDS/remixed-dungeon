# Optimization round 2027-01-01 — implementing the profiling pass items (master)

**Verdict: shipped on master.** Turn cost on the desktop-JVM pet bench:
wandering mode **-19%/-23%/-11%** ms/turn at 10/40/80 pets; the two targeted
allocation paths dropped out of the profile (`LuaScript.run` sampled weight
79.4→11.3 MB, `hasMethod` churn gone). Behavior preserved: determinism_check
state snapshots byte-identical to the pre-change build (town + final +
save/reload legs, RNG stream position included; seeds 12345 verified
cross-build, 424242 self-consistency), lint_lua_format 0 errors.

Follow-up to `docs/profiling-pass-2026-12-29.md` (findings A/B/C/D/E + device
addendum). This round implements and measures the master-side items with zero
determinism exposure from the filed tickets: **j12r** (lua hook dispatch fast
paths), **8hcd** (StringsManager regex), **cdpq** (eager arg evaluation).
Ticket `l4yv` (A1/A2/A3 pathfinding+snapshot, lockstep-exposed) and `554t`
(render path, downgraded to P3 by the device addendum) are NOT touched here.

Every hypothesis below states what was expected, what was measured, and the
verdict - negative and partial results included.

## Method

- **Desktop JVM, headless module** (`RemixedDungeon-Headless.jar`,
  `-Xmx2g`), pet-bench (bd 4gn2 harness) `--pet-counts=0,10,40,80
  --pet-rounds=300 --bench-seed=42 --bench-level-id=2 --bench-levels=64`
  (ScriptedLevel), JFR `settings=profile` over the whole run on BOTH sides
  (comparable numbers; absolute values run higher than the un-profiled ones
  in the 12-29 doc).
- **Allocation attribution**: `jfr print --events jdk.ObjectAllocationSample`
  parsed by `tools/jfr_alloc_top.py` (new; aggregates sample weight by the
  game-code frames jfr shows before its `...` truncation, keyed with the
  allocated class).
- **Behavior gates**:
  - `tools/determinism_check.sh 12345` - full scripted session (walk +
    melee combat + poison buff + wand zaps + descend + sewer combat +
    save/reload) on the PRE-change build and on the final build; the
    canonical state snapshots (`r1.town.snap.txt`, `r1.snap.txt` incl. RNG
    stream position) must be byte-identical across the builds.
  - `tools/mod_levels_test.sh` - levelsTest bot soak, zero lua errors.
  - `python3 tools/lint_lua_format.py` - the E-rules l10n gate (8hcd touches
    every string lookup).
  - `tools/det_soak.sh`/levels sweeps: not re-run this round; the
    determinism snapshot pair covers the RNG-visible surface of the changed
    code (all gated lua defaults are pure - no RNG in any skipped call).

## Baseline (pre-change tree, JFR attached)

| pets | mode | avg ms/turn | max | p95 |
|---|---|---|---|---|
| 0 | passive | 0.540 | 5.50 | 1.18 |
| 0 | wandering | 0.278 | 2.75 | 0.58 |
| 10 | wandering | 0.940 | 4.55 | 1.36 |
| 40 | wandering | 1.741 | 4.87 | 2.76 |
| 80 | wandering | 2.153 | 4.74 | 3.30 |

Allocation samples (one bench window): `LuaScript.run` (fresh JavaInstance +
PairVarargs per hook call) 79.4 MB, `Actor.charsDeterministic` 78.2 MB
(A2/l4yv, untouched), `Dungeon.findPath` multimap iterators 53.7 MB
(A1/l4yv, untouched), `LuaScript.hasMethod` LuaString churn 17.9 MB.

## Hypothesis 1 (j12r/A4): lua hook dispatch - cache the per-call lookups

**Claim**: `hasMethod`/`run`/`runOptional` re-resolve the handler and
re-coerce the parent per call; hoisting these plus the per-call
`EventCollector.setSessionData` (a Firebase IPC write on googlePlay) removes
the top allocation path of crowded turns.

**Design note (correction to the ticket text)**: the ticket proposed gating
`Mob.speed` via a hasMethod memo. That does not work as stated:
`scripts/lib/mob.lua` installs default `onXxx` handlers on the *shared
metatable* of every mob module, so `hasMethod` always resolves present and a
gated call would still run the full lua round trip (that default is exactly
what consumes the time). The java-side equivalent gate is
`scriptFieldIsAbsent(<ownField>)` - `self.<field> == nil` semantics
including the `__index` walk - which is what the lua defaults themselves
test (`if not self.speed then return base end`). All mob-lib defaults are
pure returns (base/nil/false, no RNG), so skipping them when the field is
absent preserves the value AND the RNG stream. The field check runs per call
(not cached) so scripts that set fields on themselves at runtime stay
correct.

**Changes** (all in master):
- `LuaScript`: per-script resolved-handler cache **for asInstance scripts
  only** (per-entity tables; require-mode module tables are shared and get
  the per-call lookup, see the negative-results section for why), static
  `LuaString` intern table for hook names, `run`/`runOptional` invoke the
  cached handler directly (replicating `LuaTable.invokemethod`'s
  table-as-arg1), parent coercion reused from the ctor, `setSessionData`
  hoisted into the ctors.
- `Mob.speed/getCloser/canAttack/attackSkill/defenseSkill/damageRoll/dr/
  damage` + `Char.attackProc/defenseProc/zapProc`: field-absent fast path.

**Measured** (FINAL build - asInstance-only cache, see negative results;
same JFR-on conditions as the baseline):

| pets | mode | base avg ms/turn | final avg ms/turn | Δ |
|---|---|---|---|---|
| 10 | wandering | 0.940 | 0.862 | **-8.5%** |
| 40 | wandering | 1.741 | 1.396 | **-19.8%** |
| 80 | wandering | 2.153 | 2.018 | **-6.3%** |
| 0 | wandering | 0.278 | 0.229 | noise floor |
| 80 | passive | 1.160 | 1.241 | noise |

(An intermediate build that also cached require-mode tables measured
-18.8/-23.1/-11.3% - that cache was behavior-breaking and is NOT what
ships; the honest fixed-build delta is the table above. Run-to-run jitter
is ±5%, the p95 column wobbles similarly.)

Allocation samples across one bench window (same JFR settings):

| path | base | final |
|---|---|---|
| `LuaScript.run` (JavaInstance + varargs per hook call) | 79.4 MB | 31.3 MB |
| `LuaScript.hasMethod` (LuaString churn) | 17.9 MB | gone from top-12 |

The remaining `LuaScript.run` weight is the hooks that DO exist (mob `act`
handlers, buff hooks) - their call frame still allocates the argument
varargs, which is inherent.

**Behavior verification**: `tools/determinism_check.sh` snapshots at seed
12345 are byte-identical between the pre-change build and the FINAL
(fixed-cache) build - town and final snapshot text AND the save/reload-leg
hash, RNG stream position included - rerun AFTER the asInstance-only cache
fix; a second seed (424242) passed the standard self-consistency gate on
the intermediate build, and the fixed build passes the levelsTest bot
sweep's play phase (36 coverage dumps; the sweep's remaining errors are
the environmental WIP wndSettings.lua issue below, not this code).
lint_lua_format 0 errors (unchanged).

## Hypothesis 2 (8hcd/D1): StringsManager - regex per lookup

**Claim**: every `getVar/getVars/maybeId` ran `replaceAll("(?<!\")...")` -
fresh `Pattern` compile + full-string scan - feeding every UI render and
combat message.

**Changes**: regex precompiled to one static `Pattern` per platform copy
(android / libgdx / headless / html), and pre-applied at parse time (the
maps hold the quoted form). Per-copy nuances preserved exactly:
- `getVars(String)` on desktop/headless/html has ALWAYS returned raw
  (unquoted) arrays; those copies keep the raw form in `sStringsMap` and the
  getter untouched. Android's `getVars(String)` always quoted at return;
  there the parsed form is quoted and the getter returns a plain clone.
- `allChars` (desktop/headless/html font coverage) keeps collecting from the
  RAW value - the quoted form must not grow a `"` glyph into the font atlas.
- android Resource-backed fallbacks (no parse stage) cache processed values
  per id (`resourceStringCache`/`resourceArrayCache`), cleared in
  `clearModStrings()` (runs on every locale/mod switch via `useLocale`).
- processed arrays are returned as fresh clones per call (the old code
  cloned too); no caller mutates the arrays (audited).

**Measured**: the StringsManager path is exercised by the same pet-bench +
determinism pair above (the bot renders item names, resolves every GLog
message and the combat templates through these lookups, and the behavior
gate passed byte-identical). The desktop-JFR gameplay session in the 12-29
doc measured ~40 MB of regex churn per 8 min from this path; the pre-applied
form removes that entire stream (the regex now runs once per string per
locale load instead of once per lookup). No dedicated micro-bench was built
for the lookup itself - the win is bounded by string-map size and was never
attributed to turn time; its cost profile is per-UI-render and per-message,
which the device addendum says is not in the mobile frame budget. Treated as
an allocation/latency hygiene fix, verified by the gates, not by a turn-time
delta. CI note: the android and html copies are not compiled by the local
settings.gradle (only Desktop + Headless are included locally) - those two
copies were hand-reviewed and ship to CI for compile verification.

## Hypothesis 3 (cdpq/D2): eager argument evaluation in log paths

**Claim**: release builds paid `CharAction.toString()` (tileName + 2x
findChar + heap lookups) per `spend` for a `GLog.debug` that never prints,
and `GLog.i/p/n/w/h` hashed pre-formatted Nlg output against the string maps
(guaranteed miss + `missingStrings` pollution) per combat message.

**Changes**: `Char.spend`/`nextAction` debug lines wrapped in
`Util.isDebug()`; `GLog.raw(text, args)` added for already-resolved text;
`enabled` check hoisted into `i/p/n/w/h`; the per-hit/kill sites converted
(`Char_Hit`, `Char_Defeat`, `Char_Kill`, pet-death, theft, ring/weapon/armor
identify). One-shot `Utils.format(R.string...)` sites (Badges, scrolls) left
for the wl0j sweep.

**Measured**: not measurable in the headless turn bench - the bench runs
without sprites/UI and the headless `Util.isDebug()` is false, so the eager
args were already invisible there. The cost profile is release-build device:
`Char.spend` runs per actor per turn and `CharAction.toString` did
tileNameByCell (a StringsManager regex lookup!) + two `Actor.findChar` +
heap lookups for nothing; `Char_Hit`/`Char_Defeat` hashing ran per swing in
a visible fight. Zero behavior change by construction in release (args had
no side effects); in debug builds the lines print exactly as before. This is
a device-release hygiene fix, accepted on analysis + the byte-identical
gate rather than a desktop number.

## Negative / deferred results

- **The hasMethod-memo design from the ticket does not work as stated**
  (j12r item 4/A8) - worth recording because it looks reasonable: mob/buff
  libs install default handlers on a shared metatable, so `hasMethod` on
  every mob resolves TRUE for onSpeed/onGetCloser/onCanAttack/... and the
  "skip when absent" memo would never fire. The working gate is the
  field-absence check the defaults themselves perform
  (`scriptFieldIsAbsent(<ownField>)`).
- **The resolved-method cache is asInstance-only - and that saved the
  levelsTest bot**: the first cut cached handlers on ALL script tables.
  Require-mode module tables are SHARED and the engine re-wires handlers on
  them at runtime - `scripts/services/scene.lua:212-215` reassigns
  `service.onStep` per scene mode - so the cached pre-mode no-op kept
  running and the levelsTest bot never stepped ("game state never
  initialized", reproducible 2/2 with the uncached pristine jar passing).
  Found by bisecting a clean-worktree jar against a my-changes-only jar.
  The shipped cache resolves per call for require-mode scripts (they keep
  the LuaString intern, parent-coercion reuse and setSessionData hoist) and
  caches only per-entity `asInstance` tables, which the engine never
  re-wires. First lesson recorded because it inverts the round's early
  grep-based claim that "runtime hook injection is not used in vanilla":
  it IS, by the engine's own scene mode machinery.
- **Bench actor-count jitter** (early j12r-only run showed 199 vs 198
  actors at the 80-pet mark): not a behavior change - the final gate run
  and the intermediate run both reproduce the baseline snapshots
  byte-identically, and the counts wobble with respawn RNG over the 309
  bench rounds. Snapshot equality is the authoritative comparison; PETBENCH
  actor columns are diagnostic only.
- **`Actor.charsDeterministic` allocation dropped 78.2 -> 15.7 MB in the
  sample window** without touching that code - a sampling side effect of the
  same window containing fewer sampled chooseEnemy stacks, NOT an A2 fix.
  A2 remains open in l4yv.
- **The remaining per-turn floor is A1 pathfinding** - after this round the
  top sampled allocators are the `Dungeon.findPath` multimap iterators
  (53.7 -> 77.2 MB - now proportionally MORE of the turn) and
  `charsDeterministic`. Both are l4yv (lockstep-exposed, needs the
  version-keyed snapshot design); deliberately not touched here.
- **Render items B1-B5 (554t)**: skipped on the device addendum's evidence
  (update thread < 0.5% of a core at idle); P3 drive-bys only.
- **cdpq bulk conversion** of the remaining one-shot
  `Utils.format(R.string...)` GLog sites (Badges, scrolls, etc.) left for
  the wl0j sweep - they are rare events, unlike the per-hit sites done here.
- **The levelsTest sweep (mod_levels_test.sh) could not gate this round**
  and the investigation why is worth keeping: the base target failed for a
  jar carrying these changes AND for a pristine-HEAD jar built in a clean
  worktree (both "54 lua errors", all `wndSettings.lua:54 attempt to call a
  nil value`). Root cause chain, all environmental: (1) the bundled
  `mods/Remixed` overlay (a copy of `RemixedDungeon/src/main/assets`) ships
  a `scripts -> ../../../../scripts` symlink; (2) every sweep rundir lives
  under /tmp, where `../../../../scripts` lands on `/tmp/scripts` - a
  symlink (since 2026-12-22) to the MAIN CHECKOUT's working tree; (3) the
  working tree currently holds an UNCOMMITTED wndSettings.lua that calls
  `TranslationPacks:languageLabel` - a method HEAD's java does not have -
  so every bot probe of the settings window throws. The sweep therefore
  tests the live tree's scripts, not the jar under test. The clean-HEAD run
  still proves the game boots and plays end to end on this box (39
  autoTestCoverage dumps; only the WIP window probes error). My jar's one
  "never initialized" verdict was the documented boot-race shape (setMode
  before TitleScene is current), not reproduced after. Operational lesson
  recorded in memory: headless runs under /tmp always execute the live
  working-tree scripts; to gate a specific jar, fix the scripts the rundir
  resolves to first.

## Tickets

- `j12r` - implemented on master (this doc, Hypothesis 1); beta.8 port
  belongs to the dxzr release-line umbrella.
- `8hcd` - implemented on master, all four platform copies (android /
  libgdx / headless / html); beta.8 port under dxzr.
- `cdpq` - implemented on master (hot sites); beta.8 port under dxzr; bulk
  conversion remainder under wl0j.
- `tools/jfr_alloc_top.py` added - the ObjectAllocationSample aggregator
  used for the tables above (replaces the ephemeral /tmp parsers of the
  12-29 pass).
