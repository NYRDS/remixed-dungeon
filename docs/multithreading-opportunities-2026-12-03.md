# Multithreading opportunities — 2026-12-03

> **Status (2026-12-27):** the save epic shipped 2026-12-13 (T1 save side +
> T4a + T2 prework; device save walk 36-82ms). Residual T1 work is tracked in
> bd: 9owy (gzip encode off-thread), 1s14 (T1b load path). Multi-engine was
> REJECTED. Current recommended order: T5 → T6 → T3 → T2. The table below is
> the original 12-03 analysis, kept verbatim.

Investigation, no code changes. Three sweeps: (a) current threading inventory,
(b) CPU/IO hotspot survey, (c) platform constraints. All file:line refs verified
against master `c46744bb4`. Ranked opportunities at the end; non-goals last.

## Current threading model (baseline)

Engine core is `GameLoop` (`RemixedDungeon/src/main/java/com/nyrds/pixeldungeon/game/GameLoop.java`),
shared by all 4 platforms. Three game-critical threads:

| thread | runs | evidence |
|---|---|---|
| render/GL | `onFrame()`: drain `uiTasks`, scene switch, `scene.draw()` — under `stepLock` | GameLoop.java:249-300,394-410 |
| `stepExecutor` (single, MIN_PRIORITY) | whole simulation: `scene.update()` → `Actor.process()`, input dispatch, **UI button handlers**, `InterlevelScene.LevelChanger` | GameLoop.java:283-285,365-392; InterlevelScene.java:185 |
| Android main looper | Activity lifecycle, toasts, audio/billing callbacks | Game.java (android):222,87 |

`stepLock` (GameLoop.java:47) is the single choke point: update (:366), draw (:295),
scene switch (:259), `Dungeon.init/newLevel/save/loadGame/loadLevel`
(Dungeon.java:210,271,741,857,890) all hold it. `loadingOrSaving` counter
(GameLoop.java:46) gates ticks during save/load. HTML degrades everything to
single-threaded via `ConcurrencyProvider` stub (RemixedDungeonHtml/.../ConcurrencyProvider.java);
headless replaces GL thread with a plain pump thread.

Everything else today is I/O-ish: `GameLoop.executor` (mod downloads/unzip,
VKPlay polling), `soundExecutor`, NanoHTTPD worker-per-request debug server
(marshals back via `pushUiTaskAndWait`, GameLoop.java:125), `ParallelDownloadTask`
(N mirror-racing threads). Only pool type is `ReportingExecutor` 1/1.

## Hard rules any MT work must obey

1. **HTML must keep working.** TeaVM 0.15, no threads/workers/SharedArrayBuffer
   configured; `ConcurrencyProvider` is the off-switch — every parallel path needs
   an inline single-thread fallback (the abstraction already exists, use it).
2. **LuaJ `Globals` is one shared static instance** (LuaEngine.java:72,82), `call()`
   unsynchronized — lua runs on game thread only. No parallel script execution
   without isolated `Globals` per thread (chess's FiberLib is the precedent, but
   it's zero-thread by design).
3. **Don't hold `stepLock` across pure CPU/IO.** Snapshot under lock, commit under
   lock, heavy work between.
4. **GL resources upload on the render thread.** Decode/prepare off-thread, upload
   on GL (the orphaned-ids heal path in Texture.java already assumes this split).
5. Gates: `mod_compat_sweep.sh` (7 mods) for engine/scripting changes;
   `memory_leak_check.sh` for texture/bitmap/font work; headless boot + levelsTest
   for LevelChanger changes.

## Verified hotspots (what actually stalls)

### H1. Saves run synchronously under stepLock — pauses/freezes
`Dungeon.save()` (Dungeon.java:729-750) holds `stepLock` + sets `loadingOrSaving`;
`saveAllImpl()` (Dungeon.java:680-719) = full Bundle JSON graph build + GZIP +
`Library.saveLibrary()` + **two** complete `.dat` slot-copy sweeps
(`copySaveToSlot(prevSave)` before AND `copySaveToSlot(autoSave)` after).
Triggers: every level change (InterlevelScene.java:252,281,299,320), app pause
(GameScene.java:564), menu saves. On HTML each write also Base64+localStorage
sync. Payload small per file (~1-4KB gz) but 20+ files copied twice.
Render is blocked during the whole thing (draw waits on stepLock).

### H2. Level generation runs on the tick thread under stepLock
`LevelChanger` is submitted to `stepExecutor` (InterlevelScene.java:185) — the
**same** single-thread executor that receives `this::update` every frame — and
`Dungeon.newLevel()` holds `stepLock` across the whole generation
(Dungeon.java:271). So during a level change: queued update tasks pile up behind
the generator, draw blocks, and the InterlevelScene fade animation cannot advance.
Generation itself is sequential (build→paint→lua painters→decorate→spawn) — the
win is unblocking render/tick, not splitting the pipeline.

### H3. Font rasterization + packing on the GL thread (desktop)
Desktop/HTML `SystemText.ensureFontDataIsReady()` + `generateFont()` run lazily
on the GL thread at startup/resume/resize/first-use-per-size, rasterizing
**every unique char of the active locale** (thousands for CJK → multiple 512²
pages) at oversample 4, twice per size (generateData + generateFont), plus again
in `invalidate()` (SystemText.java:93-121,172-196,310-353 desktop). Pure
CPU/native work — only the final texture upload needs GL. Android is a different
path (platform TextPaint + LRU bitmap cache), HTML is emscripten FreeType.

### H4. Texture decode on GL thread + vanilla double-decode waste
`GameLoop.switchScene()` unconditionally calls `TextureCache.clear()`
(GameLoop.java:396) → `scene.create()` re-decodes every tilemap/sprite/UI sheet
synchronously on GL. Worse, `ModdingMode.getBitmapData()` (desktop :278-311,
android :321-360) decodes **two** bitmaps per asset (mod + base) to compare pixel
areas — in vanilla these are the **same file decoded twice**, one copy disposed.
Verified in code; the comment at the disposal site admits the per-switch cost.

### H5. Per-turn costs are algorithmic, not thread-shaped
- `Actor.nextActor()` re-sorts all actors per actor turn: O(A²logA) per world
  turn (Actor.java:532-562).
- `ShadowCaster` fills the whole W*H `fieldOfView` array per mob per turn with
  static buffers (:43) — non-reentrant.
- `PathFinder` = static W*H buffers, full-map BFS per mob step, `Arrays.fill`
  over the whole map (PathFinder.java:133), `getStepBack` = two full passes.
- Per-mob lua probes (`onAct`/`onGetCloser`/`onSpeed`...) run even for
  default no-op scripts (Mob.java:517,643,662,680).
Parallelizing these needs per-thread buffer instances AND decoupled mob turns
(Actor collections + shared Globals forbid it). Cheaper: priority queue for
actors, stamp-dated distance arrays, bounded/A* search, no-op lua probe skip.

### H6. Startup serial work (desktop mostly)
`strings_en.json` (3188 lines, per-line `new JSONArray`) + locale file parsed
synchronously at boot; `CaseInsensitiveFileCache` walks all 8 asset dirs;
factory resource scans lazy-but-serial. Android parses AAPT resources at build
time — lower value there.

### H7. Chess sunfish — already time-sliced
`sunfish.ai_move()` runs in zero-thread FiberLib, yields every 32 nodes/frame
(Chess.lua:538, sunfish.lua:21). Niche encounter. Deeper search would need an
isolated-Globals worker thread — optional, not needed.

## Ranked opportunities

| # | opportunity | payoff | risk | scope |
|---|---|---|---|---|
| T1 | **Save/load off critical path**: under `stepLock` snapshot Bundles → bytes; then GZIP + write + both slot-copies on an IO worker (reuse `loadingOrSaving` gate; render keeps drawing; commit/rename under lock) | removes pause/descend freezes on all platforms | low — file layer already pluggable (`SaveUtils`); HTML stays sync | Android/desktop/headless |
| T2 | **LevelChanger off stepExecutor**: dedicated executor + release `stepLock` during `createLevel()`, re-acquire only to commit `Dungeon.level` | unblocks fade animation + draw + tick queue during every level change | medium — scripts/ScriptedActors created during generation; needs headless levelsTest + sweep | Android/desktop/headless |
| T3 | **Font pack off GL thread (desktop)**: rasterize+pack on worker, upload on GL | kills startup/resume/resize hitches, esp. CJK | medium — FreeType generator thread-affinity untested | desktop |
| T4a | **Kill vanilla double-decode** in `ModdingMode.getBitmapData` (skip base decode when `activeMod()==default` or cache `BitmapData` by resolved path) | halves decode cost per scene switch, vanilla, zero MT | low | all platforms |
| T4b | **Async texture decode**: decode `BitmapData` on worker pool during InterlevelScene fade; `SmartTexture` upload stays on GL bind | scene-switch smoothness | medium — TextureCache lock discipline + GL-heal path | Android/desktop |
| T5 | **Startup parallelism**: strings parse + file-cache walk + factory scans concurrently during splash | faster cold boot | low | desktop mostly |
| T6 | Per-turn algorithmic fixes (actor PQ, stamped BFS, FOV clear bounds, no-op lua probe skip) | frame spikes on big/crowded maps | low-medium, pure perf refactors | all; no threads involved |
| T7 | Chess worker thread w/ isolated Globals | deeper search only | low value | desktop |

Recommended order: **T4a → T1 → T2 → T3 → T5**, T6 opportunistic. T4a first —
pure win, no concurrency at all.

## Non-goals (ruled out)

- **Parallel mob/actor turns**: shared static `Actor.all`/`chars` + single shared
  Globals + sequential turn semantics. Infeasible without the multi-hero/multi-level
  rewrite ([[multi-hero-multi-level]]-shaped); revisit then.
- **Renderer parallelization**: libGDX SpriteBatch/GL single-threaded by design.
- **TeaVM threads/workers**: not configured (needs COOP/COEP headers + SharedArrayBuffer);
  everything must keep the inline HTML fallback via ConcurrencyProvider.
- **LuaJ parallel script execution**: shared Globals; only isolated-Globals per
  thread, which breaks cross-script shared state (mods rely on it).
