# HTML (TeaVM) port — resume plan

**GOAL (Mike, 2026-09-12): the html version must be PLAYABLE ON MOBILE
DEVICES, INCLUDING APPLE (iOS/iPadOS Safari).** Desktop-browser playability
is the PRIMARY TEST VEHICLE for that goal — Mike owns no Apple device, so
all development and QA happen in the desktop browser + puppeteer device
emulation; real-device QA is deferred to external testers. The mobile
layout (status top / toolbar bottom) is the TARGET, not a gap. See
session 15 for what this changes.

Port lives on **master** since 2026-09-12 (session 14 merge); this file is
the running state doc.
Serving setup: `python3 RemixedDungeonHtml/make_webapp.py --skip-build` then
`python3 RemixedDungeonHtml/serve.py --port 8081` → http://127.0.0.1:8081

## Session 20 (2026-12-27): full QA round - build fixed, session-19 blocker GONE, six reflection holes closed, auto test green

**Build was RED at compile**: the l10n text-metrics round added
`StringsManager.keys()/keyOf()` to the desktop/android twins only; main-source
`TextMetricsDump`/`UiAudit` call them, so the html source set no longer
compiled. Ported the two methods into the html `StringsManager`. (The first
build attempt also printed 100 bogus `val`-inference errors in Dungeon.java -
javac cascade from the same broken run, not a real defect.)

**Session 19's "newgame dies in InterlevelScene io error" is GONE at HEAD**
(teavm015 battery PASS: boot → newgame → GameScene → 12-strike fight → save →
continue). Fixed somewhere in the ~40 commits since 12-20; no session-19
follow-up was needed.

**Unexposed-java sweep (bd aehq CLOSED, m4xm filed for leftovers).** Method:
a temporary "RDPROBE" patch into the served teavm-app.js logging every
JavaClass.getMethod miss (decode LuaString via $m_bytes/$m_offset/$m_length),
then reading the console during a levelsTest bot run. Found and fixed:
- `ItemFactory.isCarcass` + `CustomItem.runScriptInt` - no @LuaInterface
  (alchemy.lua:295 "attempt to call a nil value"; luaj attributed the
  runScriptInt nil-call inside the if-statement to the if-line 295)
- `Group.add` - the aehq interlevelScene.lua:20 nil symbol
- `ScriptedWindow.hide` - bot could not dismiss scripted windows
- `Journal.Feature`, `MobItemAi.Context` - inner enums: luaj resolves inner
  classes via Class.forName(binaryName+$member) which needs the map; both were
  absent (wells of health/awareness, mob AI item use degraded). Annotation on
  the enum puts it into lua-interface-map.json → findable + fields/methods
  served. NOTE: RDPROBE still logs one miss line for these (the METHOD phase
  logs before the field/inner-class fallback resolves them) - a miss line is
  not proof of breakage; judge by actual lua exceptions.
- lua-side: autoTestAi + Disarm used `tostring(x:getClass())` -
  java.lang.Object.getClass is never in the map; plain `tostring(obj)` carries
  the class name via LuaUserdata.tojstring → String.valueOf without reflection.
- **StackTracePlus source-open cache**: every lua error traceback io.open'd
  each frame's source; on web that ALWAYS fails → one error produced 17+
  FileNotFoundException lines. Now cached per source, silent on failure. This
  flood was also THE perf bug: 7-min levelsTest soak went 10.1 → 33.1 fps avg
  (headless swiftshader; real GL is at vsync cap).
Net: 0 lua exceptions per 60s of bot play (was ~94 + ~190 io-error log lines).
Residual one-off misses (Chess/Librarian iterator, Text text/color, equipBadge)
- bd m4xm.

**Built-in lua auto test on web**: new
`scripts/stuff/htmlport/autotest_web.js` - boots the game, enables LEVELS_TEST
via the AboutScene easter egg (11 taps on the NYRDIE mascot - the icon sits at
canvas (407,54) on the 800x480 landscape title; found by cropping and
vision-measuring the sprite bbox after frame-diff proved ambiguous - the Archs
background animates across the whole frame), Escape back to TitleScene, and
the bot self-starts a run. Soak monitor samples scene transitions/fps/heap.
7-min soak: 1 hop, raf loop alive (err 0), heap settles 261MB (534MB transient
spike at level-gen). jsErr ring noise during play is CATCH-noise
(tilePropertyByCell's JSONArray[-1] is caught → return null; platform-neutral).

**PWA/portrait**: pwa_matrix ALL PASS (A: 11 files mirrored to IDB + SW
registered; B: LS-wipe → merged=4 healed=4; C: portrait→landscape rotate +
scene restart; D: offline boot), device_matrix ALL PASS (iPhone 15/Pixel 5/
iPad Mini portrait+landscape canvas-fill + coarse-pointer + Pixel 7 touch
flow). Portrait visual QA (412x915@2x phone viewport, clean shots - the
?debug=1 overlay itself clips at phone edges, QA-only artifact): status top /
toolbar bottom, no overlaps, no glyph garbling; the two vision-flagged
"clippings" (version text, bag button) were pixel-disproven (819/824 px; bag
fully drawn with edge gap).

Tooling notes: make_webapp.py no longer warns on Long_fromNumber (fork picked
up the NaN/clamp fix upstream). qa_err_probe.js captures console during a bot
run; qa_portrait_shots.js captures clean portrait/rotate shots. QA env unchanged:
/home/mike/.local/bin/node + NODE_PATH=/tmp/rd-html-test/node_modules +
PUPPETEER_EXECUTABLE_PATH=/usr/bin/google-chrome; serve 8081 via serve.py.

## Session 19 (2026-12-20): master cannot start a game - one blocker fixed, one open

`scripts/stuff/htmlport/teavm015_check.js` against a fresh build of master
(phases 1 and 2) never reaches GameScene. Since built-in level generation
moved onto the data/lua path, lua binds three classes that carry no
@LuaInterface - and the html build serves `Class.forName` ONLY for annotated
classes (`LuaReflectionSupplier`). FIXED: `levels.painters.Painter`,
`levels.painters.NecroExitPainter`, `QuestBridge` are annotated now (the
JVM sandbox logged "unregistered class" for the first and third and fell
back to plain reflection; TeaVM has no fallback). Before: fatal
`Class.forName com.watabou.pixeldungeon.levels.painters.Painter` at boot.

STILL OPEN (bd: html newgame stuck in InterlevelScene): with that fixed, the
newgame entrypoint loads `scripts/services/scene.lua` and stops at frame 5 in
InterlevelScene with a LuaError whose message is
`io error: java.io.FileNotFoundException` (an `IoLib` open failure reported
through `error()` from a Java method called out of lua). Every
`require`d module name used by scripts resolves to a file that IS shipped in
`build/webapp/assets/scripts`, no lua script calls `io.*` outside
serpent/StackTracePlus, and the only 404s are favicon.ico. Which file is
missing was not identified - the TeaVM build runs luaj file opens on
resumable fibers, so an entry log on `IoLib.rawopenfile` shows just the
successful `scene.lua` open. Next step: log the failing open inside the
fiber-resumed path, or bisect `scene.lua`'s requires (gameScene,
interlevelScene, autoTestAi, detTestAi). Until then the html port is not
playable on master; the PWA/continue phases cannot be re-verified.

## Session 18 (2026-12-15): PWA quality round - slots FIXED, IDB storage, SW, orientation

Mike's ask: quality mobile PWA (ios/android/desktop), auto portrait/landscape,
bugs + optimizations, debug machinery. Battery + matrix + new PWA matrix ALL
GREEN at the end of the round.

**Save slots FIXED (bd i1l0, was THE 12-15 red).** Three stacked defects:
1. `SaveSlots` is java.io.File-based; the TeaVM File facade is fake. New
   `SaveSlotsHtml` (html source set) runs the same swap protocol
   (slot.swp → slot.old → slot) through FileHandles on the persisted memory
   FS, copy-based (no links on web). The html SaveUtils twin routes
   pushSnapshot/pullFile through it.
2. `TeaFileHandle.delete()` returns false for DIRECTORIES silently - only
   `deleteDirectory()` removes them (marker + direct children). deleteDir
   now falls back. Before the fix every push leaked the .swp dir + orphan
   children into LS/IDB.
3. `TeaFileHandle.copyTo(dst)` copies a dir INTO dst.child(name()) when dst
   exists as a directory (NOT libGDX's documented copy-contents semantics -
   observed slot/swap.swp/file.dat nesting). SaveSlotsHtml.copyContents does
   the recursive content copy itself. `moveTo` also avoided (explicit
   copy+delete chain in pullFile).

**slotUsed battery race fixed (DebugEntryPoints):** the prevSave/autoSave
slot pushes are queued on the SaveIO worker; the save probe now runs
`SaveIO.flush(3000)` before reading slotUsed, else it races the worker and
reads slotUsed=false forever.

**Durable storage SHIPPED (bd 827).** PersistedFileStorage now mirrors every
put/remove to TWO stores: localStorage (sync boot restore, unchanged) AND
IndexedDB via a page-JS helper (`window.__rdIdb` in index.html, JSBody
fire-and-forget writes). Boot: sync LS restore → one async getAll from IDB →
merge (skips session-writes + already-restored paths) → heals missing LS
entries from IDB. Empty IDB → legacy rdg_file_* LS vault imported once.
`navigator.storage.persist()` armed on first pointer/key gesture (page side,
result in `__rdPersist`). Listing (`paths()`) now walks a `knownPaths` set
tracked at every hook point (LS keys alone break after an IDB-only restore -
LS eviction is the exact scenario the merge exists for). Verified: pwa_matrix
phase B wipes LS → merged=4 healed=4 on next boot. NOTE: putFileInternal/
removeInternal route THROUGH the putFile/removeFile hooks - that is why the
merge wraps itself in `loading=true` (else every merged entry re-mirrors).

**Orientation auto-layout FIXED (bd 4pex).** Web `RemixedDungeon.landscape()`
was hardcoded `true` (portrait phones rendered the landscape UI; the desktop
twin already derived it from GameLoop.width>height). Now web == desktop.
Game.resize → setNeedSceneRestart rebuilds the scene on rotate. Verified:
portrait boot = portrait virtual resolution + `orientation: portrait`
telemetry; viewport rotate → landscape + scene restart. Manifest stays
`orientation: any`.

**Service worker (bd 4pex).** make_webapp.py generates sw.js: cache name
`rd-<sha1(js + assets.txt + assets_deferred.txt)[:12]>` - a rebuild OR
asset-only change swaps caches wholesale on activate. Shell (index.html,
teavm-app.js, manifest, icons, freetype.js) precached; navigations + JS
network-first (fresh builds never stale, cache fallback offline); assets
cache-first (the deferred preload populates the cache for full offline
play). Registered only on secure contexts (https/localhost). Verified:
offline reload boots to TitleScene.

**Debug machinery (bd 4pex).** `?debug=1` (or #debug) page overlay:
orientation + inner/dpr, persist state, IDB ok/fail counters, lsFiles/lsKB,
java telemetry (orientation, virtual w×h, scene name, idb merge state), fps,
raf shim split, error/suspend counts. Java publishes via jsPublishTelemetry
every 2s from Game.render (html Game). Extendable for future QA.

**Vision QA via qwen-flash (vtrm5, per standing rule; local vision
disabled).** Screenshots from the device matrix + gameplay in both
orientations probed for overlaps/cut-offs/glitches. Findings resolved:
the "large black void" in game screenshots = FOG OF WAR (boundary sits at a
fixed world position and moves with exploration - verified with before/after
tap shots); the "canvas-edge cut icons" on the desktop shot = my own wrong
premise to the model (coarse-pointer desktop runs the full-viewport autosize
branch, not the centered 800x480 layout). No real rendering/layout defects
found. Conclusion: vision QA works but prompts must encode the actual
layout/canvas geometry or it invents crop bugs.

**Optimization:** canvas buffer stays CSS-pixel sized (the backend's
usePhysicalPixels would cost 4-9x fragments on 3x-dpr phones for pixel art);
`image-rendering: pixelated` added so the browser upscale is nearest-neighbor
(crisp on real handsets, no-op at dpr=1).

**QA tooling:** new `scripts/stuff/htmlport/pwa_matrix.js` (fresh-profile IDB
mirror, LS-wipe heal, orientation flip, SW offline boot). device_matrix.js
gained the battery's benign-exception whitelist (session-17's reflection
failure logging surfaces every caught probe to console.error; the matrix
predates it and had no filter). Node: /usr/bin/node is v12 (puppeteer needs
??) - use /home/mike/.local/bin/node + NODE_PATH=/tmp/rd-html-test/
node_modules + PUPPETEER_EXECUTABLE_PATH=/usr/bin/google-chrome.

**QA traps added:** Python string templating ate `'\n'` in the index.html
template - a literal newline inside a JS string literal is a syntax error
that killed the ENTIRE first script block (and window.__rdIdb with it) while
the game still booted (later blocks fine). Page errors "Invalid or unexpected
token" at boot = look for raw `\n` in the template. `Cannot read properties
of null (reading '$pause')` fires only at page close/reload (TeaVM
teardown-vs-visibilitychange race in the dying context) - benign, not chased.

Status: teavm015_check.js PASS (boot/save/fight/continue/slotUsed), pwa_matrix
ALL PASS, device_matrix ALL PASS 8/8. bd 827 + i1l0 + 4pex closed this round.

## Session 18 (2026-12-15): town trader - chest-sprited bags + buy-tap freeze fixed

User report: buying from the town trader hangs the game; the shop list shows
chests instead of most items plus one empty sprite. Reproduced and fixed as
two independent bugs, both web-diagnosed via the debug endpoints (headless
:11520/:11521 - desktop java + :8081 html + puppeteer).

**Bug 1 - bags rendered as chests (all platforms).** The six data bags
(Keyring/ScrollHolder/PotionBelt/SeedPouch/Quiver/WandHolster) are
`new Bag(kind)`; the ctor loads `scripts/items/<Kind>.lua` and overrides the
image via `kindScript.runOptional("image", -1)`. The scripts carried junk
sequential indices (2..7 - placeholders/sword cells) and buried them inside
desc(); the loader reads the TOP-LEVEL field and additionally
`LuaScript.runOptional` gates on `isfunction()` - a numeric field fails
hasMethod and returns the default. Net: Bag base `image = 11` =
ItemSpriteSheet.CHEST, so every bag rendered the chest. One empty-looking
cell was TomeOfKnowledge (books.png cell 1 - actually its correct art).
Fixed: top-level `image = function() return <idx> end` in all six scripts
(Keyring=126, ScrollHolder=104, PotionBelt=124, SeedPouch=83, Quiver=137,
WandHolster=111), desc() images corrected too. QA trap: the kind script is
loaded per-instance from LIVE files on desktop (`../assets/` symlink chain),
so script edits need no jar rebuild - but a lua syntax slip (missing comma)
breaks PredesignedLevel.createMobs ("bad mob description") and silently
falls back to town.

**Bug 2 - buy tap froze the whole html game.** wndBag.lua:127 calls
`listener:onSelect(item, ...)` on the java listener object passed in as a
window arg (BuyItemSelector). On TeaVM that method lookup goes through the
reflection map: the class had no @LuaInterface, so getMethod returned nil and
the colon-call raised LuaError "attempt to call a nil value". Desktop works
(real reflection), so the battery never saw it. The error escaped the frame
callback (ScriptedWindow has no catch around grid callbacks) and the raf shim
- on exception - returned WITHOUT rescheduling: one swallowed lua error =
permanent freeze (fps=0, sched==fired, err=1 in __rafShimStats). Diagnosed by
patching a probe into the built teavm-app.js JavaClass method-miss path
(RDPROBE) + CPU profile showing 99% idle (loop dead, not looping). Fixed:
@LuaInterface on BuyItemSelector/SellItemSelector/TakeFromPetSelector/
GiveToPetSelector (everything handed to lua as a WndBag.Listener), plus the
shim now rate-limited-kicks `__kickLoop()` after a frame error so a single
bad handler degrades to a 2s error drip instead of a hard freeze.
Verification: html tap-through interact -> buy selector -> armor dialog ->
"Buy for 100g" -> purchased ("You've bought...") with the loop alive; bag
sprites correct in the selector; teavm015 + linter green.

**Follow-up (same day, user retest):** the trader still showed a sprite-less
cell and 0-gold prices. Three more defects: (1) the data bags lost their
legacy 50g price in the migration (Bag never reads desc) - Bag now reads the
kind script's top-level "price" function (same isfunction gate as image,
default 50); (2) wndBag.lua's gold slot check compared getEntityKind()=="Gold"
but Gold's entityKind falls back to "Item" - the shopkeeper's gold pile
rendered as a near-invisible buyable speck mid-grid; the check now also
matches imageFile "items/gold.png" (Gold is not reflection-exposed on TeaVM,
so no instanceof path), and Item.imageFile gained @LuaInterface for it;
(3) ChristmasTurkey/PumpkinPie declared food.png indices without
imageFile="items/food.png" - the food family default atlas is items.png, so a
restocked turkey rendered the chest (items.png[11]) and the pie an iron key.
Headless verified: bags 50g/250g sell, gold to the dedicated last cell.

QA traps added: html-side lua nil-call errors surface ONLY as
"shim cb error" lines in __errors (GLog is not wired to console; TeaVM JS
stacks are shallow and never show the java entry). A freeze with
sched==fired means the loop died, not lag - check __rafShimStats.err.

## Session 17 (2026-12-15): "New Game does nothing" - two stacked root causes fixed

User report: unable to load or start a new game on web. Reproduced in the IAB
browser (click-by-click): Play → StartScene → New Game = silently nothing.

**Cause 1 - reflection map holes (bd 623h, java).** StartScene.selectDifficulty
routes to `ScriptedWindow.show("wndDifficultyOptions")`; line 14 of the lua
binds `com.nyrds.pixeldungeon.game.GamePreferences` → ClassNotFoundException on
web. TeaVM's Class.forName serves a name map of classes that made it into the
compiled program's reflection metadata; per ClassReflectionInfoGenerator a class
gets a runtime name only if it is reflection-exposed (our lua-interface-map.json
via LuaReflectionSupplier) or is an inner class of an exposed class. The 12-11
windows-r2 migration moved the difficulty picker (plus settings/menu/badges
windows) into lua, and 9 script-bound classes had no @LuaInterface:
GamePreferences, BuildConfig, CommonPrefs, Preferences(html shim), Assets,
PixelScene, RankingsScene, TitleScene, Tool. Fixed: class-level @LuaInterface on
the 8 annotatable sources + BuildConfig via REFLECT_EXTRAS (it is generated by
generateBuildConfig, no source to annotate - same category as R classes).
Battery missed this: ?ep=newgame calls GameControl.startNewGame directly and
never opens the difficulty picker. NOTE: nested enums (Belongings$Slot,
ResultDescriptions$Reason) are emitted into the map under DOTTED names but
resolve anyway - inner-class extraction registers binary names; member access
works through the annotation branch of isLuaClass.

**Cause 2 - dead window attach outside the dungeon (window.lua, ALL
platforms).** After cause 1 the script ran, built the ScriptedWindow... and the
window still did not appear: window.show attaches via `RPD.GameScene:show(wnd)`,
whose java side (GameScene.show) silently drops the window when
`isSceneReady()` is false - and GameScene.scene is null on TitleScene/
StartScene (nulled in GameScene exit). The difficulty picker has been broken on
master EVERYWHERE since the 12-11 lua migration, web is just the first place a
human clicked it. Same bug killed the title settings gear, the StartScene
challenge button and the badges windows. Fix in window.show: attach via
GameScene.show when `GameScene:isSceneReady()`, else via
`RPD.GameLoop:addToScene(wnd)` (current-scene attach, the same thing the java
StartScene buttons use).

**Verification** (IAB browser, click-through): difficulty picker renders
("Choose your destiny", 4 mob-avatar buttons); Normal → IntroScene renders;
ep=newgame battery on the rebuilt JS reaches GameScene with save=1 (slotUsed
false = the ticketed slots P1, unchanged). Intro→descend interactively was
twice interrupted by box-level load spikes (compile storm + swap thrash killed
the guest page once - errN reset to the fresh-boot 8 signature), not app code.
"Load" half of the report = the already-ticketed SaveSlots/IDB P1 (i1l0/827),
untouched this round.

QA traps added: ScriptedWindow.show swallows LuaError via GLog.w +
logException - invisible in __jsErrLog (JS-side hook) and GLog is not wired to
console on web; PlatformLuajavaLib's classForName logs every lookup to
console.error ("LUAJAVA: classForName: X" = success, "classForName failed" =
death) - read window.__errors (the page patch mirrors console.error there) to
see bindClass outcomes. __gameState.script is overwritten every tick by the
scene script - useless as a "did the window script run" probe.

## Session 16 (2026-12-15): QA pass revived the html target; lazy loading; mobile shell

The html target had been silently dead since ~Dec 13 - nobody rebuilt it after
the 12-13 save-epic / worker rounds (last green generateJavaScript was Dec 1;
the 12-14 mp3 commit only repackaged the STALE JS). Three stacked problems, all
fixed on master / the teavm fork branch:

1. **Stale-JS trap** (tooling): make_webapp.py silently reused a month-old
   build/generated/teavm/js/teavm-app.js. Now prints a warning when the
   reused JS is >24h old. Lesson: QA boots need MAKE_WEBAPP_BUILD=1.

2. **Classlib-incompatible APIs** (a26138c10, master): the 12-13/14 rounds
   used java.util.concurrent / java.security APIs the TeaVM classlib lacks.
   SaveIO rewritten on a raw daemon Thread + ArrayBlockingQueue + wait/notify
   flush (explicit SaveIO.flush(3000) at platform exit paths replaces the
   shutdown hook; html stays inline); LuaTaskEngine LinkedBlockingQueue →
   ArrayBlockingQueue; newKeySet → Collections.newSetFromMap idiom; StateHash
   got a pure-java SHA-256 (verified against FIPS vectors AND live
   MessageDigest - byte-identical, det twins unaffected). Gates after the
   fix: TeaVM green, desktop green, android-fdroid green, mod sweep 7/7.

3. **TeaVM fork bug, reflective instance methods with args** (teavm branch
   remixed-0.15.0-reflect-fix ee272aef0, published mavenLocal 0.15.0): the
   Sept fix 8c554e54c made $rt_callMethod prepend the receiver to the arg
   list - right for private/ctor raw callables (arrow fns, $this explicit),
   wrong for public instance methods whose virtual-table slots are
   $rt_wrapFunctionN wrappers binding $this from apply's target. Net effect:
   every reflective instance call with >=1 arg shifted its arguments one slot
   right - get(int) received the receiver as the index (bare IOOBE; this was
   the scene.lua buildHopList boot crash), contains(Object) silently tested
   the wrong argument, only 0-arg methods worked by luck. Bisected with pcall
   probes (size() ok=62, get(0) IOOBE, contains ok-but-wrong, statics ok).
   Fix = caller.apply(instance, argsToPass) without the concat. CAUTION for
   future fork rebases: this regression class is invisible to 0-arg call
   patterns; any reflection-touching fork change needs a pcall probe battery
   on instance+static x primitive+Object args.

**Lazy loading (bd nc4c, branch html-lazy-load)**: boot payload 14.16 MB →
**5.17 MB** (-63%). make_webapp.py splits the manifest: assets.txt keeps
boot-critical entries; strings_<lang>.json except en (6.17 MB - 19 locales,
one session needs one) and sound/ (2.89 MB ogg; WebAudio already falls back
to the served file per element - the mp3 twins' mechanism) move to
assets_deferred.txt (9.00 MB, 82 entries), fetched by a second
`AssetInstance.getLoaderInstance().preload("assets_deferred.txt")` kicked in
html Game.create - downloads run while the player sits on the title screen,
nothing gates on them (both deferred groups already had async access paths:
HeavyLoad locale fetch, WebAudio network fallback). Boot-time locale: the
saved pref (localStorage `pref:app:RemixedDungeon*`, key `locale`) is queued
dynamically by RpdPreloadApplicationListener.setupPreloadAssets (TeaApplication
subclass RpdTeaApplication installs it via createDefaultPreloadAppListener).
Assets.exists() now falls back to the shipped index.lst (existence oracle for
deferred paths - isSoundExists music selection depends on it). In-game
language switches to not-yet-loaded files lazy-fetch via HeavyLoad +
install-into-memory-FS + scene restart (the CJK-font pattern). Measurement
and numbers above are from make_webapp's split summary.

**Mobile shell (bd 7j0, same branch)**: index.html viewport gained
maximum-scale=1/user-scalable=no (pinch no longer fights TeaInput),
viewport-fit=cover + safe-area inset padding (notch/home-indicator),
apple-mobile-web-app-* + manifest.webmanifest + icon-192/512/180 (PWA
Add-to-Home-Screen; pairs with bd 827's durable-storage goal), touch-action:
none on the canvas, and a coarse-pointer/narrow media query that makes the
canvas fill the viewport on phones (desktop keeps the centered 800×480
layout). TeaVMLauncher now sets config 0×0 on coarse-pointer devices -
TeaApplication's auto-size mode tracks the window, so portrait phones get a
portrait virtual resolution and the phone UI branch engages. QA harness:
scripts/stuff/htmlport/device_matrix.js (iPhone SE/15, Pixel 7, iPad Mini,
portrait+landscape: boot, canvas-fill, coarse branch, touch-tap flow,
screenshots to /tmp/rd-device-matrix).

Storage durability (bd 827, IndexedDB backend + navigator.storage.persist())
is designed but NOT yet implemented - it is the next session's first item,
together with the NEW slot breakage found by this round's battery (bd ticket,
P1): SaveUtils.copySaveToSlot/SaveSlots are java.io.File-based and the web
File facade is fake (exists()=false, list()=null) -> slot snapshots are
always empty -> slotUsed=false, autosave never materializes, continue-from-
save dead. Save writes themselves work (root files land, "game saved"
marker). Do NOT naively re-implement the swap-dir/prevSave semantics with
FileHandle.copy - route through a FileHandle abstraction or an html twin of
SaveSlots, gated by the 12-13 mixed-version matrix. Battery final status on
the 12-15 merged state: boot -> newgame -> GameScene -> 12-strike fight
finished=true, zero jsErr noise; remaining reds = slotUsed + continue
(that ticket). The design sketch: keep the sync localStorage restore
(immediate functionality), add async IDB restore-merge with a session-writes
race guard, mirror new writes to IDB, import legacy rdg_file_* localStorage
entries once, call navigator.storage.persist() on first gesture. TeaVM has
no IDB JSO - drive it through a small page-JS helper + JSBody bridge (JSON
transport).

Serving/QA recipe unchanged (serve.py --port 8081 + teavm015_check.js with
PUPPETEER_EXECUTABLE_PATH=/usr/bin/google-chrome - the snap chromium breaks
under this shell with a cap_dac_override error; device matrix =
scripts/stuff/htmlport/device_matrix.js, uses puppeteer KnownDevices).

## Session 15 (2026-09-12): desktop vs html parity pass (both on merged master)

Method: same build lineage, same scenes (fresh newgame → town_2 spawn; SewerLevel
depth 1), same 800×480 viewport (desktop `--windowed` debug instance +
`/debug/screenshot`; html puppeteer at 800×480 + `?ep=` entrypoints).
Raw shots + composites in `docs/html_port_parity/` (`cmp_town_800.png`,
`cmp_level1_800.png`). NOTE: scenes are separately generated — compare
elements, not pixels. Desktop ran with RU locale, html EN (config noise,
both render pixel-font text fine).

VERIFIED PARITY (same assets, same behavior):
- World rendering: snow town is the SAME generated map on both — identical
  tilesets (snow, trees, woodpiles, paths), hero sprite, item/prop sprites.
- Sewer tileset family incl. moss floor variants on both.
- StatusPane widgets identical (portrait, lvl badge, HP 20/20 / MP 10/10
  bars), depth counter, journal/menu/search/help icons, 12-slot toolbar.
- Pixel-font FreeType text incl. Cyrillic (desktop ru, html en).
- Level generation, fog-of-war reveal, save/continue roundtrip, luaj mob AI
  (fight harness), zip save pipeline.

GAPS (html side unless noted):
1. **Camera zoom ×2**: html picks zoom 2 (~32px tiles), desktop zoom 1
   (~16px) at the SAME 800×480 — html shows ~¼ of the world per screen.
   Not viewport-dependent (800×480 html still ×2). Check TeaApplication/
   PixelScene zoom defaults vs libGDX.
2. **Void/clear color beyond level bounds**: desktop renders paper-white
   with a soft blurred edge vignette around the level; html solid black
   with crisp fog edges. (Session-6 recorded "black on both" — desktop
   master's 32.4 visual refresh changed it since.) Find the platform
   divergence: background/clear-color + level-edge vignette sprite.
3. **UI anchor layout**: desktop master = quickslot bar TOP, StatusPane
   BOTTOM-left, depth+menu BOTTOM-right. html = StatusPane TOP-left,
   depth/journal/menu TOP-right, toolbar BOTTOM (32.3-alpha-era anchoring,
   survived the beta.7 merge). **REFRAMED by the mobile goal: html's
   anchors are the mobile layout — do NOT "fix" toward desktop. Correct
   reference target = the ANDROID layout; verify parity against an android
   device/emulator instead.**

### Mobile/Apple implications of the goal (2026-09-12, added post-compare)

Concrete blockers/risks for iOS/iPadOS Safari + Android Chrome, found by
inspection right after the parity pass:

A. **iOS audio codec gap (BLOCKER for sound on Apple)**: game assets are
   almost all `.ogg` (Vorbis). iOS Safari cannot decode Vorbis —
   `HTMLAudioElement` and `decodeAudioData` both fail, so sound is dead on
   iPhones regardless of the element-based backend. MP3/AAC play
   everywhere (the mp3 codec problem was headless Chromium only). Options:
   transcode web assets to mp3/m4a in make_webapp.py, or add a
   `.ogg→.mp3` fallback chain in Sample/MusicManager resolution, or serve
   per-UA. (HiFiDLC already ships snd_plant.mp3, so mp3 assets are
   loadable.)
B. **localStorage save eviction on iOS (BLOCKER for persistence)**: Safari
   ITP can purge script-storage after 7 days of no site visits; saves
   currently live in localStorage (`rdg_file_*`). Needed: IndexedDB
   backend (durable, bigger quota) and/or PWA installed-from-Home-Screen
   storage (more durable), plus export/import save UI as a safety net.
C. **Mobile browser shell**: index.html has only
   `width=device-width,initial-scale=1`. Missing: `maximum-scale=1,
   user-scalable=no` + `touch-action: none` on the canvas (pinch/double-
   tap zoom fights TeaInput), `viewport-fit=cover` + safe-area insets
   (notches), `apple-mobile-web-app-capable`/`status-bar-style` tags,
   PWA manifest + icons for Add-to-Home-Screen (fullscreen, own storage
   partition), address-bar resize handling (dvh / resize events — the
   rAF/pause self-heal helps but needs a phone QA pass). Phone vs desktop
   viewport also changes the virtual resolution → UI branch selection
   (portrait dashboard etc.) untested on real phones.
D. **Memory ceiling**: iOS Safari per-tab jetsam caps are tighter than
   desktop V8; current 140–250MB heap + 40MB debug JS + on-demand 18MB
   CJK font is at risk. The owed heap diet (asset retention audit,
   obfuscated build for load) doubles as the iOS viability fix.
E. Touch input itself should be OK (game is touch-first; TeaInput
   getBoundingClientRect patch fixed coordinate mapping) — but needs a
   real-device QA pass: multi-touch, long-press, iOS gesture edge cases.

Plan of attack: B (IndexedDB storage) and A (audio transcoding/fallback)
are the two Apple blockers; C is cheap shell work; D is the known heap
diet; E is a QA pass on a real iPhone + an android phone.

### Resolution approaches (planned 2026-09-12, not yet implemented)

**A → audio (bd 0ok), ONE SESSION. Single-format: mp3 becomes the ONLY
audio payload on web.** Do NOT ship dual ogg+mp3 twins — the boot
manifest preloads every entry, twins double the preloaded audio heap
(D memory ceiling). Steps:
1. make_webapp.py transcodes every shipped `sound/*.ogg` + music to mp3
   at build time (ffmpeg VBR q4; higher for game.ogg/themes). HiFiDLC
   mp3s pass through.
2. KEEP the original `.ogg` filenames — game code, assets manifest and
   `ModdingMode.isSoundExists` never notice.
3. `WebAudio.mediaUrl()` (html-only) switches mime detection from
   extension to magic-byte sniff (`OggS` / `ID3` / mp3 frame sync
   0xFFEx) when building the data URL. That is the whole game-side
   change. Desktop Chrome plays mp3, so fully verifiable in the desktop
   harness; iOS mp3 support is a spec constant (no device needed for the
   codec question).

**C → mobile shell (bd 7j0), ONE SESSION, cheap.** Viewport meta
`maximum-scale=1, user-scalable=no`; `touch-action: none` on the canvas
(pinch/double-tap fights TeaInput); `viewport-fit=cover` + safe-area
inset padding; `apple-mobile-web-app-capable`/`status-bar-style` tags
(pairs with B's PWA manifest); then puppeteer device-emulation QA matrix
(iPhone/Android viewports, DPR 3, touch events, portrait + landscape —
portrait exercises the 2×2 dashboard UI branch, which is how we test
phone UI without a phone).

**B → storage (bd 827), the real engineering.**
1. Swap `PersistedFileStorage`'s mirror backend from localStorage to
   IndexedDB (one store, key = path, value = bytes). The `putFile`/
   `removeFile` hook structure already centralizes every mutation, so
   the swap is contained. Catch: IDB is async, restore-at-construction
   is sync — gate the restore into the existing async pre-boot phase
   (the game already awaits asset fetches before title; TeaVM handles
   the await).
2. `navigator.storage.persist()` after first gesture (Safari honors it
   best for installed web apps).
3. PWA wrapper: manifest + 192/512 icons + apple-touch-icon →
   Add-to-Home-Screen = standalone fullscreen + iOS's more durable
   storage container.
4. Safety net: save export/import (download/upload zip) in settings.
Verify IDB roundtrip on desktop Chromium (av_check-style harness); the
7-day ITP purge is iOS-only — accepted on spec, external iPhone spot-
check later.

**D → memory/jetsam (owed heap diet, ongoing).** Obfuscated build for
shipping (40MB→10.5MB source), asset-retention audit of the 1337
preloaded entries; the mp3-only switch in A trims a little. iOS jetsam
floors need external QA — not testable without hardware.

ORDER: A → C → B → D. Real-device (iPhone) verification is a single
external spot-check at the END of A+C+B, not a per-step gate — desktop
browser + emulation is the primary test vehicle (Mike owns no Apple
device).
4. **No mods on web** (`isResourceExistInMod` = false by design); desktop
   rundir/mods loads them.
5. **Audio backends**: html = HTMLAudioElement data-URLs (ogg everywhere;
   mp3 needs real browser — headless chromium has no mp3 codec), autoplay
   gated until first gesture; desktop = OpenAL. Not exercised in this
   pass (both launched muted).
6. **html-only chrome (by design)**: perf-watchdog fps badge (bottom-left),
   HeavyLoad splash for lazy fetches (18MB CJK font on demand), rAF-dead
   occlusion shim.
7. **Perf**: html heap 140–250MB + ~350ms V8 GC stall on first lua
   instance per file (heap diet owed); desktop native. Headless-swiftshader
   fps numbers are meaningless — real Chrome measured 50.9fps earlier.
8. **Saves**: html localStorage-backed (`rdg_file_*`, gzip bundles,
   `?ep=continue` verified); desktop files under rundir/saves. Same bundle
   format.

Tooling: desktop debug instance recipe = memory
`desktop-only-build-workspace` (rundir + /tmp/rpd-desktop-cp.txt
classpath + `/debug/{start_game,get_game_state,go_to_level,screenshot}`);
html side = `scripts/stuff/htmlport/{shot_town,ep_shot}.js`
(viewport 800×480 needs an override — ep_shot hardcodes 1024×600;
/tmp/rd-html-test/parity_shots.js does both scenes at 800×480).

## Session 14 (2026-09-12): html-port-teavm-0.15.0 merged into master

- Merge ef3f843cb (branch = runnable + TeaVM 0.15.0 upgrade, 33 commits)
  went in with ZERO conflicts; submodule pins took the branch side:
  teavm = 8c554e54c (fork branch `remixed-0.15.0` on NYRDS/teavm: 12 of
  our commits on the 0.15.0 base c436a8a6c + 2 cherry-picked upstream
  wasm-gc fixes), luaj = 45d89907c. `html-port-runnable` is superseded
  (0.15.0 is a strict superset) — delete or fast-forward it at will.
- **teavm fork → mavenLocal recipe (REQUIRED, machine-local)**: the html
  build resolves `org.teavm:teavm-classlib:0.15.0` + `teavm-core:0.15.0`
  (release, no -SNAPSHOT) with plugin/core/jso/interop from Maven Central;
  only classlib+core come from mavenLocal. Publish with:
  `cd teavm && ./gradlew :core:publishToMavenLocal :classlib:publishToMavenLocal -Pteavm.project.version=0.15.0`
  (~3.5 min; the fork's gradle.properties default is 0.15.0-SNAPSHOT, the
  -P override MUST match the release version the build wants). A stale
  June 0.15.0-SNAPSHOT in mavenLocal is NOT used and NOT sufficient.
  Note the reflective-invoke fix (8c554e54c) lives in teavm-CORE
  (ClassReflectionInfoGenerator + reflection.js), so core must be the
  fork build, not Central stock.
- Post-merge master fallout fixed here: `:processor` is now Java 11
  bytecode, so `:RemixedDungeonHeadless` bumped VERSION_1_10 → 11 and its
  PUtil/Game shims grew `gcHint()` / `dumpThreadStacks()` (shared
  GameScene/GameLoop now call them; desktop/android/html already had
  them).
- **Build gates — pick the settings file** (`settings.*.gradle`): default
  settings.gradle = desktop + headless; `-c settings.android.gradle` for
  android (task `:RemixedDungeon:compileAndroidFdroidDebugJavaWithJavac`
  — flavors make plain compileDebugJavaWithJavac ambiguous);
  `-c settings.html.gradle` for html. All four green post-merge
  (desktop 5s, headless, android-fdroid 1m30s, html generateJavaScript
  28s, LUAREFL 176 classes).
- Re-verified on the merged master: `teavm015_check.js` PASS (boot →
  newgame → zip save → 12-strike luaj fight → continue-from-save, zero
  fatal jsErr); screenshots of sewer level 1 + snow town clean (StatusPane,
  pixel font, fog, tilemap). Still only ever verified on 0.14.1, NOT
  re-verified on 0.15: real-browser audio, CJK lazy-font splash, perf on
  real GPU (headless swiftshader can't).
- Harness tooling on this machine: nvm npms crash when invoked by path
  (they exec system node 12). Recipe:
  `PATH=~/.nvm/versions/node/v22.19.0/bin:$PATH NODE_PATH=/tmp/rd-html-test/node_modules PUPPETEER_EXECUTABLE_PATH=/usr/bin/chromium-browser node scripts/stuff/htmlport/teavm015_check.js`
  (puppeteer 24 installed in /tmp/rd-html-test with
  PUPPETEER_SKIP_DOWNLOAD=1; /usr/bin/chromium-browser = snap, headless OK
  with --no-sandbox --enable-unsafe-swiftshader --use-gl=swiftshader).
- Upstream teavm PR candidates from `remixed-0.15.0` (12 commits): clean
  bugfixes = Deflater/Inflater Z_BUF_ERROR tolerance,
  Collections.unmodifiableSortedSet, File disk-space + Field primitive
  accessors, reflective instance-method invoke (arrow arg-shift) +
  void→null normalize; features = ReflectionSupplier findable-by-name
  classes + metadata emission, simple-ctor metadata limits; keep
  fork-local = the classlib stubs (Process/InetAddress/Runtime.exec/
  System.exit, CountDownLatch/Future/atomic arrays, FileChannel.map,
  System.load) — upstream prefers UnsupportedOperationException.
  remixed-patches (old 0.14.1 fork, 24 mixed commits incl. hash-mangled
  upstream cherry-picks) is now dead weight — upstream anything via the
  0.15.0 branch only.
- make_webapp.py notes: Long_fromNumber runtime patch now self-skips
  (fixed in the fork core); TeaInput getBoundingClientRect patch still
  applies (4 fns). First gradle run may fail transiently on fresh
  gdx-teavm resolution — rerun before diagnosing.

## Session 13 (2026-09-10): merged 32.4.beta.7 into the port

- Merge commit 7ef8d8569 = beta.7 (pets/minions round, window sizing,
  Guard AI state, l10n) + port work. Java auto-merged; only submodules
  conflicted.
- **teavm pin KEPT at 80df5d1b** (Mike: master teavm changes ignorable).
  Master's beta.7 teavm bump was smuggled in by an automated l10n commit
  (c2805003e) and points at pure upstream 0.14.1+104 WITHOUT our fork
  fixes (TRandom LCG, web deflate/reflection). Syncing = full fork sync,
  filed for later. The plan's old "consider upstream TeaVM 2f378217c"
  note is this same commit.
- luaj pin = 45d89907c: our teavm-strip-1 fixes merged with master's
  fiber lib + TFORCALL yield fix (clean merge, only fiber files).
- wiki-data fast-forwarded to beta.7 pin ca306a28.
- beta.7 fallout fix 6ff26a029: DebugEndpoints calls
  FileSystem.getUserDataPath(BuildConfig.SAVES_PATH) which existed only
  on desktop — **master beta.7 itself fails the android fdroid compile**;
  fixed on android (filesDir + subPath, BuildConfig SAVES_PATH='./') and
  html shim (storage-relative). Desktop/html gates + android variant
  compile green; headed fight-sim boot ~35fps, zero console exceptions.

## Current state (as of 2026-09-09, session 12)

- **Heavy-load splash** (Mike ask: "preloader splash while cjk font or
  other heavy resource are loading"): reusable `HeavyLoad.java` (html,
  com.nyrd.platform.util) = XHR with progress events + window.__rdLoad
  registry in index.html; overlay = dimmed backdrop over the game,
  game-branded icon (ic_launcher copied to assets/rd-icon.png by
  make_webapp — the backend startup-logo is the stock libGDX logo), label,
  determinate bar (indeterminate animation when no content-length), appears
  only after 400ms in flight so localhost/cache hits never flash it;
  retires itself when the last load ends. SystemText's CJK fetch uses
  HeavyLoad.fetchBytes(url, id, label, cb). GOTCHA: don't build the
  overlay DOM via an innerHTML JS string with attribute quotes — Python
  escaping ate them and the SyntaxError killed the whole inline script
  block; build with createElement. Verified (`cjk_check.js` Phase B,
  CDP-throttled ~1MB/s): splash visible with live %, unthrottle → install
  + scene rebuild + CJK title; Phase A still zero fetches on plain boot.
- **CJK fallback font now loads ON DEMAND** (Mike: RU verified ok, levels
  verified via lua auto-test, "let do cjk on demand"): the 18MB
  LXGWWenKaiScreen.ttf ships as a plain static file `webapp/fonts/`
  (make_webapp.py copies it, NOT in the assets manifest/heap) and
  `SystemText.requestFallbackFont()` fetches it over HTTP the first time a
  text really needs it — the classic-font pref opt-in or glyphs the pixel
  font lacks (CJK text) — then writes the bytes into the INTERNAL memory FS
  via the two-arg `write(append,bufferSize)` overload (one-arg write()
  throws for Internal! NEVER `.local` — PersistedFileStorage would mirror
  18MB into localStorage), `invalidate()`s caches on the game thread
  (Gdx.app.postRunnable) and setNeedSceneRestart()s. serve.py now sends
  `max-age=86400` for /fonts/ (only no-store everything else). Trigger
  subtlety: `classicFont()` DEFAULTS FALSE, so "want fallback" is always
  true — the fetch trigger must be `classicFont() ||
  containsMissingChars(text)`, not merely wantFallback, or every Latin
  boot pulls 18MB. Verified headless (`cjk_check.js`): plain en boot →
  zero font fetches; zh_CN boot (seed
  `pref:app:RemixedDungeon:datas={"locale":"zh_CN"}`) → one fetch +
  cjk_font_ready + title renders 开始游戏/排行榜/成就 via LXGW.
  TeaVM notes: fetch via JSBody + @JSFunctor callback;
  Int8Array.copyToJavaArray() for bytes (org.teavm.jso.typedarrays
  .TypedArrays does NOT exist — the backend's own
  com.github.xpenatan...dom.typedarray.TypedArrays does).
- **"No sound" FIXED — the session-11 element audio 404'd every file**
  (Mike report: silent + ~1fps). `WebAudio.newSound/newMusic` passed
  `fileHandle.path()` raw as the `<audio src>` — but path() is
  storage-relative ("sound/theme.ogg"), so the element resolved it against
  the page URL and every file 404'd (8/8 elements error code=4
  SRC_NOT_SUPPORTED; assets live under /assets/). Fix: `mediaUrl()` embeds
  the bytes as a data URL (they are ALREADY in the in-memory FS — the boot
  manifest preloads every entry; base64 via java.util.Base64 like
  PersistedFileStorage; mime by extension), fallback "assets/"+path only
  for never-preloaded files. Verified headless: 0 audio errors, 0
  media-404s, theme element dur=89s readyState=4 playing.
- **Perf watchdog shipped** (make_webapp.py shim): 5s sampler over the
  render heartbeat → on-page badge (bottom-left, "Nfps raf|timer|worker",
  green/yellow/red) + `[perf] fps=... src=... heapMB=... raf={...}` lines
  in __errors when fps<15 while visible. ALSO wraps
  performance.measureMemory and logs if it costs >200ms.
- **~1fps report RESOLVED as transient** (Mike: "look ok now, both sound &
  fps"): not reproducible on this machine — headed real Chrome
  (/usr/bin/chromium-browser on :1, harness headed_check.js) runs
  GameScene at **50.9fps**, rAF healthy, heap 145MB. Likely an
  rAF-dead episode (occluded/embedded-pane window → shim drives ~1.6fps
  by design until the window is visible again). measureMemory learnings:
  headless Chrome LACKS it entirely (all headless gcHint testing was a
  no-op) AND deb Chrome 148 doesn't expose it without a flag — gcHint is
  currently a no-op on most browsers. The bottom-left fps badge
  (raf/timer/worker split) remains if slowness ever recurs: worker/timer
  = rAF dead (occlusion throttle), raf + low fps = real per-frame cost.

## Current state (as of 2026-09-08, session 11)

- **"First attack of mob on any level feels laggy" — root cause found and
  partially mitigated** (committed cddd42c34). Attribution chain (fight
  repro via `?ep=newgame&level=0&fight=1` + EP2 timing markers + CDP
  profiler + `&nosound=1` control): the stall (~350-520ms at strike 2,
  6-9ms at strike 3+) is INSIDE the game thread but NOT audio (persists
  with sound disabled) and NOT lua handlers - it is a **V8 major GC
  pause**. TeaVM JS objects are plain JS objects, the heap sits at
  140-250MB (40MB teavm-app.js source + 1337 assets + game structures),
  and after each level's allocation burst V8 runs a major GC right when
  the player starts fighting. Heap sawtooth measured via
  performance.memory sampling (fight_lag.js/attack_lag.js harnesses).
  - **Audio switched to HTMLAudioElement** (WebSound/WebMusic/WebAudio
    rewritten): decodeAudioData was measured BLOCKING the game thread
    ~500-1000ms per first-played file (each fresh file), and element
    playback offloads fetch+decode to the browser. Volume/rate/loop
    native; pan folded into volume; blocked autoplay retried on first
    gesture. NOTE: headless Chromium lacks mp3 codecs (NotSupportedError)
    - ogg plays everywhere, mp3 needs a real browser (Mike's is fine).
  - **LuaEngine loadfile prototype cache**: per-entity lua modules
    (LuaScript.asInstance -> dofile) recompiled the same source per new
    object; compiled chunks are now cached per file, repeat instances
    ~1ms. First-instance compile+GC (~350ms) still lands once per file.
  - **PUtil.gcHint()**: GameScene end-of-build hook; html schedules
    performance.measureMemory (nudges V8 to collect during the level
    transition). Desktop/android no-ops. An earlier aggressive variant
    (48MB allocation burst) THRASHED the renderer and hung the tab -
    do not use allocation bursts.
  - Obfuscated build (-Pteavm.obfuscated=true): source 40MB -> 10.5MB but
    heap/stalls unchanged (assets dominate, not code) - obfuscation is
    still right for shipping (load time), just not a GC fix.
  - REMAINING: the first lua-instance hit per file is ~350ms of V8 GC +
    compile; durable fix = heap diet (asset retention audit, lazy big
    assets, TeaVM upstream GC work).

## Current state (as of 2026-09-08, session 10)

- **Isometric tile-variant re-roll FIXED** (Mike report: "after each hero
  action floor & walls tiles re-roll visual variant"): TeaVM classlib's
  `TRandom` had `setSeed()` as a NO-OP and drew every value from
  `Math.random()` — so `SeededRandom.oneOf(cell, tiles)` (which reseeds
  per cell and should be deterministic) returned a fresh pick on every
  call. Every hero action fires `Level.observe()` → `GameScene.updateMap()`
  → `updateAll()` → full tilemap rebuild → all visible isometric
  floor/wall/deco/roof variants re-rolled. Fix: TRandom now implements the
  JVM 48-bit LCG exactly (teavm submodule commit 80df5d1bc, pushed to
  nyrdsteavm/remixed-patches; classlib republished to mavenLocal). Bonus:
  `new Random(seed)` (TransmutationCircle) is now reproducible on web.
  GOTCHA: make_webapp.py does NOT rebuild teavm JS by default even without
  --skip-build — it reuses build/generated/teavm/js/teavm-app.js; after a
  classlib republish, delete the generated file first AND check the served
  JS picked the change (grep a new symbol — long constants are emitted as
  `Long_create(lo, hi)` pairs, decimal grep misses them).
  Verified: `scripts/stuff/htmlport/tile_reroll.js` — per-16px-block frame
  diffs around hero actions: idle 1.3% / walk (fog reveal) ~17% / second
  walk 1.8%; pre-fix was map-wide ~79% re-roll.

## Current state (as of 2026-09-07, session 9)

- **SAVES WORK** (bd snap-01u closed): game files, level files, library,
  badges and autosave-slot copies persist in window.localStorage and survive
  reload; ?ep=continue loads the autosave into a playing GameScene
  (verified headless, screenshot). Stack of fixes:
  1. **PersistedFileStorage** (new, `com/nyrds/platform/storage/`): TeaVM
     backend's `Gdx.files.local` is a plain in-memory `MemoryFileStorage` —
     everything died with the page. Subclass mirrors every mutation into
     localStorage (`rdg_file_<path>` keys, base64, dir markers) by
     overriding the `putFile`/`removeFile` hooks (backend routes ALL
     mutations through them: writeInternal/append/delete/deleteDirectory/
     rename/mkdirs) and restores at construction. `paths()` is overridden:
     the backend's own list() walks `TeaFileHandle.parent()`, which with
     canonical `/dir/name/` paths returns the entry itself → list() was
     always empty → slot machinery silently no-oped.
  2. **SaveUtils (html) path fixes**: TeaFileHandle canonicalizes paths to
     `/name/` (leading AND trailing slash) and `name()` returns "" → all
     `endsWith(".dat")`/name matching never matched (added `plain()/
     fileName()` helpers). And the root mismatch: html FileSystem does NOT
     prefix SAVES_PATH (desktop does) so game files live at storage root
     while SaveUtils looked under `./saves//` — `local()` now maps to root.
  3. **HtmlPreferences** was never flushed (no exit path on web) — puts now
     write through immediately.
  4. **FileSystem.getInputStream** throws FileNotFoundException (desktop
     parity; it returned null → Bundle.read(null) → "Stream is closed" →
     `save_io_exception` ×3 at every boot, now 0).
- **SOUND WORKS** (bd snap-hei closed): backend leaves `Gdx.audio` null and
  has NO Sound/Music implementations. Added `WebAudio` (com.badlogic.gdx.Audio
  over `org.teavm.jso.webaudio` — note gdx 1.13 moved Audio to
  `com.badlogic.gdx.Audio` with a changed method set), `WebSound`
  (BufferSource→Gain→StereoPanner, per-voice ids, pending-play on async
  decode), `WebMusic` (loop, pause/resume via playback offset). Shared
  AudioContext + decode cache + one-time pointerdown/keydown resume hook
  (autoplay policy); `window.__audioCtx` exposes state. Sample/MusicManager
  (html) rewritten to desktop parity: `ModdingMode.getSoundById` resolution
  (isSoundExists no longer blindly true), GamePreferences volume scaling.
  Verified: ctx running @48kHz, 0 decode failures, no "Sound not found".
- **Shared-code load fixes** (desktop+android compile green):
  - Wand/Ring/Potion/Scroll ctors null-guard the static ItemStatusHandler:
    `Dungeon.reset()` doesn't init handlers, and CharsList.restoreFromBundle
    (followers' belongings) runs before `*.restore(bundle)` — the null deref
    is a JS TypeError on web that escapes `catch (Exception)`.
  - Dungeon deserializeGameData/deserializeLevelData/loadModData wrapped:
    web luaj throws on serpent's intentionally-failing first `load("return
    "..data)` attempt instead of returning nil → degrade to default storage
    state like the lua-side `or {}` fallback.
- **Debug entrypoints added**: `?ep=newgame&...&save=1` (runs the real
  Dungeon.save + dumps root list / slotUsed via EP2 slogs — note PUtil.slog
  renders as `slog: <message>`, the tag is NOT in the console line) and
  `?ep=continue` (scans difficulties 0-5 for an autosave slot, sets
  Dungeon.heroClass — deleteGame inside loadGame reads it! — then
  SaveUtils.loadGame). rAF-shim cb errors now log the JS stack.
- Harness: `scripts/stuff/htmlport/av_check.js` (audio + save roundtrip,
  gunzips warrior.dat from localStorage to prove the bundle).
- Headless limits: swiftshader headless doesn't enforce the autoplay gate
  (ctx "running" without gesture) — the gesture hook is installed but its
  engaged path needs a real-browser QA pass; actual audibility untested.

## Current state (as of 2026-09-07, session 8)

- **Roof transparency fixed (the real root cause)**: html
  `BitmapData.makeCircleMask` painted the concentric circles without
  disabling Pixmap blending — TeaVM's gdx2d (wasm, same semantics as
  desktop native) defaults to SourceOver, so the inner alpha-0 circle was a
  NO-OP and the whole CircleMask texture came out fully opaque (verified by
  GL readback: alpha histogram was {255:16384}). Roof layer then multiplied
  by 1.0 everywhere → roofs never fade near the hero, hero invisible inside
  buildings. Session 7's "makeCircleMask implemented" was insufficient (and
  its per-pixel fillCircle was O(n²) — every drawPixel triggered a full
  heap→buffer copy). Fix: `pixmap.setBlending(Blending.None)` + native
  `fillCircle`s; restored SourceOver after. Verified via GL texture readback
  (harness `probe_mask.js`): histogram now {0:3305, 119:4072, 247:5630,
  255:3377} ≈ desktop math (π·r² rings). Visual: web now matches desktop —
  farmyard interior revealed through faded roof next to the hero, red
  shingles beyond ~2 tiles.
- **Halo implemented** (hero/torch light halo, the white ellipse behind the
  hero on desktop): html `BitmapData.makeHalo` was an empty stub →
  all-transparent texture. Same blend-NONE + native fillCircle pattern.
- **Random dungeon levels now work on web** (was the "next big rock"):
  html `ModdingMode.isResourceExist` was `return true` → the variative
  tilemap desc fallback (`tilemapDesc/tiles0_x.json` →
  `tiles_x_default.json`) never fired; the missing file read yielded an
  empty JSONObject and `XTilemapConfiguration` crashed on
  `JSONObject["SECRET_TRAP"] not found` inside GameScene.createTerrain →
  InterlevelScene stuck on "Returning...". Fixed to `Assets.exists(fileName)`
  (the SAME check getInputStream already uses — callers build fallback
  chains on it). `isResourceExistInMod` → false (no mods on web). Verified:
  `?ep=newgame&level=1` generates + renders SewerLevel with fog, items,
  combat. bd snap-u1z closed.
- **Debug entrypoints extended**: `?ep=newgame&level=<levelId>&x=<n>&y=<n>`
  (or `&cell=<n>`; level/x/y independently optional) — after boot the hero
  is placed via `Hero.teleportTo(Position)`: same levelId blinks (fog
  updates), different levelId goes through InterlevelScene(RETURN). Level
  ids are Dungeon.json "Levels" keys (`town_2`, `0`, `1`, `cinema_2`, ... —
  NOT class kinds; a bad id lands in rescue mode and reloads the autosave).
  Harness: `scripts/stuff/htmlport/ep_shot.js "<query>" <out.png>`.
- GL instrumentation note: session 7's roof "verification" ran with temp GL
  probe hooks still injected in build/webapp (wiped by re-running
  make_webapp.py) — the verified state was not the shipped state. This
  session verified on a clean reassembled webapp.
- **Slot background colors fixed (67412177e)**: html `BitmapData.eraseColor`,
  `clear` and `setPixel` passed raw 0xAARRGGBB ints to Pixmap while gdx2d
  expects desktop's `color()`-converted (r<<24|g<<16|b<<8|a) packing. All
  solid-color textures (`TextureCache.createSolid` → `eraseColor`) rendered
  channel-scrambled with corrupted alpha: backpack slot backgrounds maroon
  instead of sage 0xFF4A4D44 / 0xFF63665B, quickslot panel teal instead of
  0x7B8073 (the corrupted alpha blended them over the dark window, masking
  the swap). Fixed to desktop parity. RULE for the port: any html
  BitmapData method taking a color int must apply `color()` first
  (makeCircleMask/makeHalo already do). Verified in browser: slot row now
  measures exactly (99,102,91)/(74,77,68) and the quickslot bar
  (123,128,115) — pixel-exact vs the constants (harness `slot_check.js`:
  boots, opens the backpack, captures).
- **Headless harnesses** (`scripts/stuff/htmlport/`, puppeteer +
  swiftshader, run against serve.py :8081): `shot_town.js` / `walk_town.js`
  / `verify_roof.js` (town boots + roof walk), `ep_shot.js "<query>"
  <out.png>` (boot any entrypoint + capture), `ep_diag.js` (scene/raf/error
  state dump), `ring.js` (filter `__errors` ring), `probe_mask.js` (GL
  texture readback + bufferData stats), `slot_check.js` (open backpack +
  capture slot colors).
- Session 8 commits: 2eb715c6f (roof blend-NONE mask, halo,
  isResourceExist, level/x/y entrypoints) + 67412177e (color conversion).
  bd snap-u1z closed (random levels playable).
- Desktop reference instance: move_hero/screenshot endpoints hang on the
  current one (game alive, get_game_state works); screenshots were taken
  manually by Mike.

## Current state (as of 2026-09-07, session 7)

- **StatusPane defect (bd snap-4o4) CLOSED** — three stacked web-only causes:
  1. **BitmapText glyph rows**: html `BitmapData.isEmptyPixel` was a stub
     returning `false`; `Font.splitByAlpha` collapsed every glyph rect into a
     full-atlas row, so every BitmapText drew whole-atlas quads. Fixed with
     the desktop alpha check `(getPixel(x,y) & 0xff) == 0`.
  2. **Town roof garbage**: html `MaskedTilemapScript.drawQuadSet` uploaded
     the mask VBO after the vertex VBO, so `aXY`/`aUV` pointers captured the
     MASK buffer (WebGL attribute pointers snapshot the bound ARRAY_BUFFER).
     Fixed with explicit rebinds before each vertexPointer. NoosaScript was
     unaffected (single ARRAY buffer).
  3. **Roof fully invisible**: html `BitmapData.makeCircleMask` was an empty
     stub → CircleMask texture all-transparent → masked roof pass multiplied
     by alpha 0. Implemented the desktop concentric-circle fill (outer
     a=0xf7, middle 0x77, inner 0) with per-pixel drawPixel rows (gdx
     Pixmap.drawLine has a different signature on the TeaVM emu).
  Verified headless (swiftshader puppeteer) vs desktop /debug/screenshot:
  status pane text/bars and town roofs now match. "Pink menu button" was
  misattributed (hats button looks like that on desktop too); "missing mana
  bar" was occlusion by the glyph garbage.
- Headless verification harness: `scripts/stuff/htmlport/{shot_town,walk_town,verify_roof}.js`
  (puppeteer + `--use-gl=swiftshader`, boot wait on `window.__gameState`,
  frames via `window.__frameData`). In-app browser pane failed to attach this
  session ("guest not attached") — headless is the fallback.
- Debug-only leftover (NOT in build): temp GL hooks were injected into
  build/webapp/{index.html,teavm-app.js} during the hunt for a 1px dark line
  at a tile-row boundary on the town map — web-only, terrain-group draw,
  occluded by trees; Mike deprioritized it. All probe patches are wiped by
  re-running make_webapp.py (they lived only in build/webapp).

## Current state (as of 2026-09-06, session 6)

- **Debug entrypoints**: `?ep=newgame[&hero=WARRIOR&difficulty=2]` boots
  straight into a fresh dungeon (title still builds first, intro skipped).
  GameScene reached and rendered; verified against desktop via its
  `/debug/screenshot` endpoint.
- **The "stuck story window / frozen loop" family is fixed** (three stacked
  causes): (1) TeaApplication pauses on visibilitychange-hidden and the
  matching resume was missed after occlusion → permanent pause; html
  Game.render now self-heals when the document is visible again. (2) The rAF
  shim armed a 250ms timer per frame unconditionally → Chromium timer-budget
  throttling froze visible pages; fallbacks now arm only while rAF looks
  dead, and a web-worker ticker (worker timers survive occlusion) fires
  frames pending >600ms. (3) DebugEntryPoints originally reposted itself via
  pushUiTask *inside the uiTask drain* → infinite drain spin; reposts go
  through Gdx.app.postRunnable (copied-then-drained per step).
- **Browser telemetry** (read via console/evaluate): `window.__gameState`
  (scene name, frame heartbeat, renderDone), `__rafShimStats`
  (viaRaf/viaFallback/viaWorker/err), `__workerTicks`, `__epPoll`,
  `__kickLoop()` (re-invokes the last frame callback), `__lastSuspendStack`
  ($rt_suspending tracer), `__suspends` (TeaVMThread tracer). The canvas
  capture (`__frameData`) now lives in the shim itself.
- **GameScene defect review vs desktop**: black void right of the town map
  also exists on desktop — NOT a bug. Toolbar-top vs html toolbar-bottom is
  branch age (html branch is 32.3.alpha code, which anchors the toolbar
  bottom; desktop master moved it up) — NOT a bug. REAL defect: StatusPane
  top-bar renders wrong texture regions on web (glyph-atlas rows around the
  portrait, pink menu button, missing mana bar) — bd snap-4o4.
- **Desktop debug server recipe**: `-Pargs` does NOT propagate to
  runDesktopGameWithWebServer (game boots fullscreen, no server). Launch
  java directly from `RemixedDungeonDesktop/src/desktop/rundir` with the
  runtime classpath (see bd snap-fqj notes) plus `--windowed
  --webserver=8090`, then `curl /debug/start_game?class=WARRIOR&difficulty=2`
  and `/debug/screenshot`. System.out.println is INVISIBLE on web — use
  PUtil.slog (gdx Logger → console.error) for web-visible markers.

## Current state (as of 2026-09-06, session 5)

- **THE GAME IS PLAYABLE END TO END**: boot → title → hero select →
  difficulty → intro → dungeon generation → GameScene renders (tilemap, hero,
  mobs, UI) and click-to-move works. Verified live in the browser with canvas
  captures.
- Blocked-to-playable fixes this session (in discovery order):
  1. **TeaInput click coordinates** (gdx-teavm 1.3.0 bug): the
     `getSubPixelAbsoluteLeft/Top` offset walk advances the wrong variable,
     dropping the parent-element offset (our centered #game-container), so
     every click landed shifted by (240,20) and hit the wrong button.
     make_webapp.py rewrites the 4 `getRelativeX/Y` fns to use
     `getBoundingClientRect()` (scroll-correct, keeps CSS-scale ratio).
  2. **`ReportingExecutor.submit()` returned null** (html stub; TeaVM has no
     ThreadPoolExecutor/ExecutorService/FutureTask) → `GameLoop.stepExecute`
     future was null → InterlevelScene crashed on `levelChanger.isDone()`.
     Fixed with `SimpleFuture` (shared, TeaVM-safe: TeaVM's TFuture has no
     TimeoutException) + real submit() in the html executor.
  3. **Room.Type painter `getMethod("paint")` threw NoSuchMethodException**
     (TeaVM exposes reflective methods only for reflection-scope classes;
     painters aren't in it) → level gen died → "GameScene when level is nil".
     Replaced reflection with direct `Painter::paint` method refs (shared
     code, desktop-identical).
  4. **`Char.getHeroClass`/`HeroClass.getEntityKind` lacked @LuaInterface** —
     desktop luajava reflects any public method, TeaVM luajava only exposes
     annotated ones → `PlagueDoctor.lua:211 attempt to call a nil value`
     killed GameScene.create via GameLoop's LuaError→ModError rethrow.
- Diagnostics added (keep, cheap): `__reflFail` wrapper logs failed
  getMethod/getDeclaredConstructor/newInstance lookups with class+member;
  LevelChanger and GameLoop scene-switch now report exceptions via
  EventCollector (Java stack traces are empty on TeaVM — this is the only
  attribution path).
- **Occlusion shim**: rAF never fires in an occluded pane and TeaApplication
  never schedules frames again until visibility returns; index.html (via
  make_webapp.py) drives rAF callbacks from timers when
  `document.visibilityState === 'hidden'` (~0.25x game speed, stats in
  `__rafShimStats`). Visible mode untouched.
- Known cosmetic issues: top-left UI strip draws font-atlas glyph rows
  (wrong texture region in some top-bar element), right side of town level
  renders black beyond the map bounds (level 0 town is small; check whether
  desktop shows void the same way).

## Debug tooling added (session 5)

- In-page capture wrapper (install after boot): wraps rAF, stores
  `window.__frameData` via toDataURL after each frame.
- Click geometry: canvas css offset (fresh `getBoundingClientRect()` per
  session) + css→cua scale (probe with a click + mousedown listener; was
  1.3315 then 4/3 across pane resizes). gameX = clientX - rect.left.
- `window.__reflFail`, `window.__rafShimStats`, `__jsErrLog` (50-entry ring),
  `__errors` (console.error capture; ~350 entries per boot is the baseline).

## Current state (as of 2026-09-06, session 4)

- **TEXT RENDERS** — the session-3 blocker is gone. Title button labels,
  version string, StartScene (hero names, Load/New Game, subtitles), wrapped
  multiline colored hint text and the WndClass info window (bulleted
  paragraphs) all render correctly with the pixel font. Verified in-browser
  via in-page canvas captures.
- **INPUT STILL WORKS**: clicks drive Title ⇄ StartScene switches (verified
  live again this session).
- Boot is healthy: strings parse, lua sandbox initializes, error count stable
  at boot-time-only entries, ~58fps.
- Compile ✅ html/desktop/android. teavm-app.js ~40MB debug (obfuscated=false).

## What was fixed this session (text rendering, in boot order)

0. **gdx version skew** — gradle resolved gdx 1.12.1 → **1.13.5** (gdx-teavm
   1.3.0's transitive wins). The module now declares 1.13.5 explicitly; 1.12.1
   silently linked 1.13.5 classes all along.
1. **FreeType on TeaVM** — html SystemText was a measure-only stub (never
   drew). Rewrote it as a copy of the desktop FreeType implementation
   (FreeTypeFontGenerator + PseudoGlyphLayout/PseudoPixmapPacker +
   SystemTextPseudoBatch → NoosaScript VBO quads, oversample 4, markup, wrap).
   Deps: `com.badlogicgames.gdx:gdx-freetype` + `com.github.xpenatan.gdx-teavm:
   gdx-freetype-teavm` (its emu FreeType replaces the JNI class via the
   mapPackageHierarchy plugin, already active from backend-teavm). The 18MB
   CJK fallback font is deliberately NOT shipped — fallback generator is
   optional, CJK falls back to the pixel font for now.
2. **freetype.js deployment** — the emscripten freetype Module ships as a jar
   resource; make_webapp.py extracts it to `scripts/freetype.js` and
   TeaVMLauncher's `config.preloadListener` loads it before the app starts.
3. **i18n bundles were never loaded** — the html StringsManager was a stub
   whose maps stayed empty (every getVar returned ""!). Ported the desktop
   implementation (line-based JSON parsing, format-regex, allChars). l10ns
   (`RemixedDungeonHtml/l10ns/strings_*.json`, 22 langs) are copied into the
   webapp + manifest by make_webapp.py.
4. **R name→id mapping without reflection** — make_r.py now emits
   `R.names[]` (index == id); StringsManager builds keyToInt from it.
5. **R$string/R$array for TeaVM reflection** — Utils.getR_Field does
   Class.forName("...R$string") in clinit; added both to
   LuaReflectionSupplier's REFLECT_EXTRAS (findable by name + exposed
   fields) so Class.forName/getField/getInt work.
6. **GlyphRun pool crashed TeaVM** — `Pools.get(GlyphRun.class)` uses
   reflective instantiation ("missing no-arg constructor"). TeaVMLauncher now
   registers a direct-alloc pool via `Pools.set` before anything touches
   GlyphLayout (covers stock GlyphLayout too).
7. **delombok REMOVED** (Mike: fix the noise) — lombok already runs as an
   annotationProcessor in compileJava, so TeaVM consumes expanded bytecode;
   the delomboked tree only duplicated sources and spewed unfixable "cannot
   find symbol" noise. Build output is clean now.
8. **EventCollector.setSessionData spam** — LuaScript calls it every tick;
   each print became a console.error and the flood starved browser DevTools
   and screenshot capture. Now silent.

## Debug tooling added

- In-page canvas capture (works around IAB screenshot timeouts): wrap
  window.requestAnimationFrame so that right after the game's frame callback
  returns, `canvas.toDataURL('image/png')` runs in the same task
  (preserveDrawingBuffer=false otherwise yields black). Poll
  `window.__frameData`, decode outside. Screenshot surface prep routinely
  times out on this page otherwise.

## Session 3 fixes (boot + input), for history

0. **Input plumbing (session 3)** — clicks on title buttons did nothing because
   the html `Touchscreen.processEvent` was a stub (`println` only); GameLoop
   polls it via `Touchscreen.processEvent(PointerEvent)`. Replaced with the
   desktop implementation verbatim (Signal dispatch of Touch, pointers map).
   Also wired html `Game.keyDown/keyUp` + render() auto-fire to enqueue
   `KeyEvent`s into `GameLoop.keysEvents` exactly like desktop (they only
   tracked keyDownTimes before). Verified END TO END in the browser:
   Title→Rankings (dashboard click) and Rankings→Title (exit button), correct
   coords with the page scrolled both axes. `System.setOut(System.err)` added
   in TeaVMLauncher — System.out never reaches the browser console; merging
   makes all game logs visible in the `__errors` capture.

1. **@LuaInterfaceProcessor dropped enums** — getEnclosingClass didn't accept
   ElementKind.ENUM → Fraction/Sample/MusicManager missing from the map.
2. **Missing @LuaInterface**: WandOfBlink/Telekinesis/Firebolt (newInstance'd
   from scripts/lib/commonClasses.lua:127-132 — the first newInstance crash),
   LuaWndBagListener, html Sample/MusicManager/ModdingMode (annotation was on
   the LuaError stub by mistake!)/BitmapData. Diff tool: extract
   `luajava.bindClass/newInstance("...")` literals from scripts/**/*.lua vs
   the generated map.
3. **Supplier exposed native methods** → "Native method has no implementation"
   (HtmlPreferences → JSONObject → Method.invoke links every static of every
   map class incl. ModdingMode.jsLog). Filter ElementModifier.NATIVE.
4. **lua-interface-map.json not on runtime classpath** → LuaResourceSupplier
   (ResourceSupplier SPI in :processor) embeds it at build time.
5. **TeaVM Long_fromNumber throws on Infinity/NaN** (BigInt of non-integer) —
   luaj LuaDouble.tojstring cast. Fixed luaj tojstring (NaN/Inf checks first)
   AND make_webapp.py patches the runtime helper to clamp (JVM semantics).
6. **TeaVM TDeflater/TInflater throw on Z_BUF_ERROR** (Badges.saveGlobal gzip)
   — JVM returns 0. Fixed in the local classlib fork (republish:
   `cd teavm && ./gradlew :classlib:publishToMavenLocal
   -Pteavm.project.version=0.13.1`, then rebuild with --refresh-dependencies).
7. **Reflection callables don't box primitives** — `list:size()` returned a
   raw JS number → luaj CoerceJavaToLua crashed ($hashCode of undefined).
   ClassGenerator.renderCallable now boxes (boxIfNecessary).
8. **Constructor.newInstance didn't run <clinit>** — initClass in
   ClassGenerator now emits class-init for <init> too (was needed for Wand
   statics; note Wand.handler null at title time is DESKTOP behavior too —
   ctor catches).
9. **JDK classes returned to lua had no metadata** — supplier now exposes an
   explicit EXTRA_EXPOSED allowlist (collections + java.lang basics +
   org.json). Keep it tight: broad exposure (guava/java.io/java.lang.Class)
   OOMs the build or hits unlinked classlib APIs.
10. **WebGL has no client-side vertex arrays** — black screen, every
    drawElements GL_INVALID_OPERATION. html NoosaScript/MaskedTilemapScript
    now upload quad data to VBOs (GlBuffers helper) and draw with byte
    offsets; Attribute got an int-offset vertexPointer overload.

## Debug tooling added

- make_webapp.py patches teavm-app.js at assembly: Long_fromNumber clamp +
  `$rt_wrapException` ring buffer `window.__jsErrLog` (real JS stacks for
  errors crossing into Java — TeaVM's own getStackTrace is always empty).
- index.html hides the boot overlay once rAF ticks (>5), and reads
  `window.__rafTicks`.
- Browser loop: reload → evaluate `window.__errors` (console.error capture),
  `window.__jsErrLog`. Error count stable = boot OK.

## Remaining / next steps (for session 10)

State: saves persist (localStorage) and continue works; sound/music play
through Web Audio; committed on html-port-runnable (session 9).

1. **Real-browser QA** of sound (audibility, autoplay-gate resume after
   click, music loop) and the continue flow (title → dashboard → Load).
2. **Level 2+ flow**: verify descend/ascend between levels (stairs,
   InterlevelScene), depth-2+ tilesets, boss levels — with saves now
   persisting, the level-file fallback path is worth a pass.
3. **RU/other-locale text**: VERIFIED by Mike (2026-09-09): RU renders.
4. **CJK fallback font**: DONE (session 12) — lazy on-demand fetch, see above.
5. **Title screen layout vs desktop**: camera 800x480 here, 480x320 on
   desktop — re-check proportions (bd snap-5z8).
6. **Sound polish** (low): music position/pan edges, sound on tab-hide
   (Game.pause → Sample.reset disposes voices; resume replays pending?),
   mod sounds (listResources still empty).
7. **Keys flow** enqueues events but is unverified live (Escape/back).
8. **Before shipping**: strip `EP2` slogs + DebugEntryPoints telemetry
   (&save=1 root-list probe, &ep=continue), keep
   `__jsErrLog`/`System.setOut` merge (cheap, useful), build with
   `-Pteavm.obfuscated=true`, re-check the 1px line only if Mike revives
   it.

## Browser-testing notes (in-app pane)

- The IAB pane's real css viewport ≠ setViewportSize; measure
  `getBoundingClientRect()` + `window.innerWidth/devicePixelRatio` per
  session. `tab.cua` clicks are css × dpr (observed 1.331); screenshots are
  in the same cua space. The pane can be smaller than the 800x480 canvas —
  scroll (`document.scrollingElement.scrollLeft/Top`) and TeaInput's
  scroll-compensating math handles it (verified).

## Reference port

**github.com/glassesmonkey/shattered-pixel-dungeon-web** — Shattered Pixel
Dungeon playable in the browser, built exactly like this port (TeaVM + the
libgdx TeaVM backend, JS not WASM, static webapp). Worth mining before
solving anything hard ourselves:

- "WebGL-safe vertex-buffer paths for dynamic text, effects, tilemap updates,
  and partial VBO uploads" in `SPD-classes`
  (`com/watabou/glwrap/Vertexbuffer.java`) and the `noosa` layer — same
  client-arrays→VBO conversion as our GlBuffers/NoosaScript fix, but done
  inside the watabou glwrap plumbing (may be the cleaner place for
  Text/Emitter/Tilemap draw paths we haven't hit yet).
- Browser font and file handling shims for TeaVM — RESOLVED for fonts: they
  use FreeTypeFontGenerator on TeaVM via gdx-freetype-teavm (same module we
  adopted; see session 4). Still worth mining for file-handling patterns.
- Save/reload logic reworked for browser lifecycle (pagehide/visibility) —
  relevant for our HtmlPreferences/localStorage work.

**github.com/ArcaneCircle/pixel-dungeon** ("Arcane Dungeon") — secondary
reference: classic Watabou Pixel Dungeon as a Webxdc app. NOT TeaVM — it's a
GWT (Java→JS) port with vite/pnpm tooling, shipped as a .xdc for Delta Chat
rather than a hosted site. Still worth mining for GWT-era solutions to the
same problems (canvas input mapping, asset packaging, saves in
localStorage). GPL-3.0 like upstream.

## How to debug this port (hard-won notes)

- **Boot hooks**: `make_webapp.py` embeds an inline script BEFORE
  `teavm-app.js` capturing `window.__errors` (console.error + window error
  events) and `window.__logs` (console.log/warn). System.err reaches the
  browser console (console.error); System.out does not.
- **`$jsException`**: TeaVM stores the raw JS error on wrapped Java
  Throwables — the jsErrLog hook records those stacks at the crossing point.
- **CAUSE-JSSTACK positions** map to `teavm-app.js` only in the
  unobfuscated build (`obfuscated = false` is the current default in
  RemixedDungeonHtml/build.gradle via `-Pteavm.obfuscated`).
- **Delombok is stale-prone**: main-source edits land in
  `RemixedDungeonHtml/build/delomboked/` — if output looks old, check there.
  Its "package does not exist" errors are pre-existing noise
  (ignoreExitValue = true).
- **hjson is unusable on TeaVM** (its regexes use `\x{...}` escapes) —
  `Util.sanitizeJson` now tries strict JSON first, hjson as fallback.
- **`BOMInputStream.close()` throws on TeaVM** even after a successful read —
  `JsonHelper.readJsonFromStream` treats a close failure with content in hand
  as non-fatal; keep that structure. The "Stream is closed" boot log line is
  this and is benign.
- **TeaVM reflection** (enableRef=true): `Class.forName` finds only classes
  TeaVM linked. `LuaReflectionSupplier` (in :processor,
  META-INF/services/org.teavm.classlib.ReflectionSupplier) declares all
  `lua-interface-map.json` classes via `getClassesFoundByName` and exposes
  their members. If new lua-bound classes appear, annotate them with
  `@LuaInterface` (method-level annotation puts the class in the map).
- **Classes that reference `java.text.*` / `java.util.logging.*`** must stay
  out of reflection metadata AND out of reachable-from-lua code — TeaVM
  cannot link those packages. App code was moved to
  String.CASE_INSENSITIVE_ORDER / GLog+FileWriter.
- **Mixed versions**: gradle plugin is upstream 0.13.1 (teavm.org), classlib
  is the local fork (mavenLocal, 0.13.1 — republish after fork edits, then
  build with --refresh-dependencies). `js.obfuscated` property from the CLI
  (`-Pjs.obfuscated=false`) does NOT work; use the DSL `obfuscated = ...` in
  build.gradle (done).
- The `teavm` and `luaj` git submodules are pinned and clean; luaj had
  `os.execute` stripped (JseProcess excluded from jar, JseOsLib returns
  EXEC_ERROR). Both submodules now carry local commits (see git log) —
  commit inside the submodule first, then bump the pin here.

## Tooling

- `RemixedDungeonHtml/make_webapp.py` — assembles `build/webapp`: teavm-app.js
  (+ runtime patches), index.html (hooks + main() call), assets/ +
  assets.txt manifest (type:kind:path:length:overwrite), `scripts/gdx.wasm.js`
  + `assets/startup-logo.png` extracted from backend jar, gdx classpath
  resources. `--skip-build` reuses the last generateJavaScript output.
- `RemixedDungeonHtml/serve.py --port 8081` — no-store static server.
- Browser test loop: reload → evaluate `window.__errors` / `window.__jsErrLog`.
- Three-platform compile check:
  - html: `./gradlew -c settings.html.gradle :RemixedDungeonHtml:generateJavaScript`
  - desktop: `./gradlew :RemixedDungeonDesktop:compileJava`
  - android: `./gradlew -c settings.android.gradle :RemixedDungeon:compileAndroidFdroidDebugJavaWithJavac`

## Open questions / later

- Sound: html audio shims are stubs; `isSoundExists` returns true blindly.
  Low priority per goal.
- Mods on web: `listResources` returns empty; mod loading unexplored.
- `index.html` in `RemixedDungeonHtml/src/main/webapp/` is stale GWT-era junk
  (the real one is generated by make_webapp.py).
- Consider upstream TeaVM master (2f378217c) — has Integer.sum etc.; we fixed
  app-side instead. Rebasing the fork's stubs is possible but risky.
