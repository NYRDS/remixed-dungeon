# Lua migration — remaining work

> Trimmed 2026-12-04 (Mike: keep only what remains). The shipped batch
> history (~4k lines: mobs/items/spells/traps/plants/seeds/blobs/AI/heroes
> rounds, the item framework fold slices a-e, the class-armor specials
> round, the window rounds r1-r7d) lives in git — see this file at
> df4516f4f and earlier. Entity kinds left in java: ZERO.

## Remaining migration surface — verified census (2026-12-04)

Re-verified against code after the class-armor specials round (bd xlmk).
Corrections to the 12-03 assumptions are flagged. Entity-kind leftovers:
ZERO concrete java kinds anywhere (buffs = framework bases only: Buff/
FlavourBuff/DummyBuff; mobs = ServiceManNPC (ads ruling) + MobFactory
registry; artifacts = only the IActingItem interface; quests = lua
npc scripts, e.g. WandMaker.lua; blobs/plants/traps/spells/items all
script/data — Freezing.java and Plant.java are executor/base classes).

Candidates, ranked, with verified numbers (STATUS 2026-12-18: only the
hero endgame remains — items 1-5 all shipped or resolved, see their
sections):

1. **bd kjis — lua dup cleanup** — DONE 2026-12-04: ShieldLeft gained an
   `onBlock(buff, enemy, lvl, buffLevel)` no-op hook after a successful
   block; ChaosShieldLeft copies ShieldLeft's hooks at load time (java
   raw-gets module fields — metatable inheritance is invisible to it) and
   overrides only onBlock. Statue/GoldenStatue use `mob.depthScaled`;
   ArmoredStatue keeps its own helper (deliberately different def/atk
   formulas — the "trio shares a verbatim helper" census claim was wrong).
   The painter item was DROPPED with Mike's approval: the whole lua-painter
   system was dead (LuaPainter.java zero callers, lua got a discarded map
   snapshot, room.doors never populated, RPD.setCell existed only via
   LuaCustomPainter's monkey-patch) — LuaPainter.java + all four
   scripts/painters/*.lua deleted, docs/map_generation.md trimmed.
   12-18 residual folds (bd rliz): DelayedMobSpawner deleted,
   ItemStatusHandler folded into ItemStatusHandlerKinds, Backpack ->
   Bag("Backpack") data kind, Enchantment+Glyph onto the KindEnchantment
   shared base (random() drift unified to null-on-empty).
2. **bd itja — levelObjects→lua** — ALREADY SHIPPED (batches 20/21,
   4159d7cd8/1379557a3, verified live 2026-12-04): the census was stale —
   kind scripts live in `scripts/objects/` (not `scripts/levelObjects/`)
   and have for a while. 14 descs are script-backed CustomObject kinds
   (13 registered + portalGate; 706L lua), 5 are pure-data Deco (candle,
   chests 1-3, Unknown). Remaining java = framework/executor only
   (CustomObject dispatcher, Deco appearance base, Trap executor +
   scripts/traps/*.lua, LevelObject/LevelObjectsFactory registry,
   Presser/ITrigger interfaces) — stays java per the FFI ruling.
3. **bd x47s** — DONE 2026-12-04 (1ee9c5e11): the two lost stackable
   flags (Carcass desc + rotten_food.init) fixed; test_alchemy 42/42.
4. **Layer-3 windows** — DONE (window rounds r1/r2, 12-11..12-18; the
   window ledger appendix below tracks what shipped where).
5. **bd 0p9e — levels collapse** — DONE 2026-12-18 (slices 1-3):
   the built-in level tree rides kind scripts now. `CustomLevel` carries
   the plumbing (desc table, hooks, kind tag); `ScriptedLevel`/
   `ScriptedBossLevel` are the instantiable anchors; bespoke room-layout
   builds stayed java as thin subclasses (blobs ruling). Deleted:
   Sewer/Prison/Caves/City/Halls/Guts/Necro/IceCaves levels + Last/
   FakeLastLevel (11 files). Re-parented, build kept: SewerBoss,
   PrisonBoss, HallsBoss, IceCavesBoss, NecroBoss, CavesBoss, CityBoss,
   ShadowLord, LastShop (config = `scripts/levels/<Kind>.lua`). Still
   java on purpose: DeadEndLevel (DeadEnd fallback machinery),
   TownShopLevel (Maze mod uses the kind), SpiderLevel (CommonLevel
   parent, chamber machinery), Predesigned/Random/TestLevel (data/test
   tools). Room painters stay java (Room.Type machinery, shared — they
   were never per-level clones). Save compat: level kind tag in the
   bundle + legacy `__className` retag + `Bundle.addAlias` for every
   deleted class name. Old saves restore onto the anchors and reload
   their kind script. Level-kind scripts are moddable: a mod shipping
   `scripts/levels/<Kind>.lua` shadows the built-in level behavior
   (require resolves mod streams first).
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

## Stays java — do not migrate (rulings)

- Computation-expensive (Mike's rule: only computation-expensive code
  stays java): tick engine + AI-state dispatch, blob diffusion, FOV,
  level-gen core (room layout, Patch noise, terrain init), rendering/
  effects/particles, the hero act loop.
- FFI/structural (the bridge itself): kind frameworks Item/EquipableItem/
  thin CustomItem, factories/registries/desc scans, bundle machinery
  (@Packable, aliases, derived resolution), ItemStatusHandler un-ID
  machinery, MobAi + the stock AI-state classes (Hunting/Fleeing/…),
  CharUtils/ItemUtils primitives (lua calls them).
- Platform-coupled rulings: ServiceManNPC (ads), accessories
  (non-moddable iap cosmetics), Gold (currency plumbing), Door.leave
  heap guard (player tactic — untouchable), WndError (crash path).
- Not-for-modding windows (Mike 2026-12-04): WndSaveSlotSelect (484L),
  WndInGameMenu, WndMenuCommon, WndSettingsInGame, WndRanking.
- Scenes/ui widget core — the compose surface lua drives.
- Platform-twin (Desktop↔Headless) code sharing: PARKED (Mike 12-03).
- Dup-hunt negative result: no exact-match idiom family (n≥4, 4-15L)
  remains in java or lua — don't re-run exact-match tooling.

## Migration mechanics the remaining rounds need

### Save resolution (the 0p9e blocker)

#### Save mechanics (why this works)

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

#### Step A — kind-based save resolution (one-time engine work)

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


### Lua windows design basis (the WndBag-round enabler)

#### Lua windows design (2026-11-27 — escape path for the UI/window-coupled layer)

Feasibility: mostly built already. `luajava.newInstance` constructs real
scene2d windows from lua in production today (`scripts/lib/itemSelector.lua`
builds WndBag with mode+title; verified consumers: ArmorKit, Stylus,
Weightstone, Blacksmith, FortuneTeller, spells/CurseItem.lua,
ItemSelectorExample), and `RemixedDungeon.luaCallByGlobalId(callbackId, args…)`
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


### Probe recipe (headless/desktop debug server)

- Start: `RPD_HEADLESS_JAR=$PWD/RemixedDungeonHeadless/build/libs/RemixedDungeon-Headless.jar
  python3 tests/http_api/serverctl.py start --port 8092 --game WARRIOR`.
  Never run other gradle variant builds while the desktop debug server is
  live — it corrupts the running classes dir (NoClassDefFound ghosts);
  restart before judging a suite.
- Probes: `/debug/run_lua?code=…` (needs `local json = require
  "scripts/lib/json"`); call kind-script hooks directly to bypass UI.
- Lua traps: statics on bound classes need COLON calls
  (`RPD.Actor:findChar(c)`); `LuaScript.run` injects (scriptTable, owner)
  — never pass the item again; `RPD.shakeCamera(magnitude, duration)`.
- Gates: 4-platform compile (desktop/headless/android-fdroid/
  `:RemixedDungeonHtml:compileJava -c settings.html.gradle`), battery
  suites (doctor, all_spells, item_buffs, batch5, glyphs_enchants,
  level_navigation, blood; alchemy = x47s known-fail until fixed),
  mod_compat_sweep 7/7 (script in ~/StudioProjects/remixed-dungeon-mods).

## Appendix — window ledger (operational, for the layer-3 rounds)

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
| WndPetBag + WndPetItem + WndPetQuantity + WndPetSelect + WndPetInventoryOptions | DELETED (r2 s2) | scripts/windows/wndPetBag.lua, wndPetItem.lua, wndPetQuantity.lua, wndPetSelect.lua, wndPetInventoryOptions.lua + scripts/lib/petInventory.lua; transfers stay in java PetInventoryManager (qty-aware give/take + useItemAction = the UseItem turn wrapper), the java give/take pickers stay WndBag until the keystone slice (showGiveWnd/showTakeWnd). ScriptedWindow gained the `grid` widget (ItemButton visuals minus the WndBag coupling; ItemButton dies with s4) and text `align = "center"`
| WndJournal | DELETED (r2 s3) | scripts/windows/wndJournal.lua (tabs: levels + logbook; icontext iconSide="right" + textRight; the logbook tab no longer auto-scrolls to the latest entry) |
| WndLibraryCatalogue + LibraryListItem | DELETED (r2 s3) | scripts/windows/wndLibraryCatalogue.lua (icontext rows; the tap still routes through Library:infoWindow -> lua infoItem/charWnd) |
| WndHeroSpells + SpellButton | DELETED (r2 s3) | scripts/windows/wndHeroSpells.lua (imageButton widget = the SpellButton look incl. cooldown shading; the quickslot Listener moved to SpellHelper.SpellListener) |
| WndSpellInfo | DELETED (r2 s3) | scripts/windows/wndSpellInfo.lua (cast via SpellHelper:castSpell = hero.nextAction(new UseSpell)) |
| WndBuffInfo | DELETED (r2 s3) | scripts/windows/wndBuffInfo.lua (CharUtils:showBuffInfo repointed) |
| WndHats + WndHatInfo | STAYS java | accessory PURCHASE UI - the IAP doPurchase callback flow + sku pricing are the store-review-sensitive payment family (2026-12-10 ruling); the window content is trivial but the purchase entanglement is not |
| WndMovieTheatre | STAYS java | ads reward video (AdsRewardVideo) - the ads family stays java (ad-network crash history) |
| WndStory | STAYS java | mod API (Remixed-Additions revampedCommonClasses + The-epic-dungeon RPD.Objects.Ui.WndStory) + the bespoke SCROLL chrome and per-text background tint are java-only widgets |
| WndQuest | STAYS java | public modding API: `RPD.Objects.Ui.WndQuest` is instantiated by mods (RemixedRPG, The-epic-dungeon, Remixed-Additions, main scripts) |
| WndTitledMessage | STAYS java | mod API (RemixedRPG `WndImageMessage` alias) + java callers (GameScene story, WndInstallingMod, WndVkPlayLink) |
| WndError | STAYS java | failure-path dialog: shown on level-load failure (InterlevelScene), mod download failures (WndModSelect) — lua itself may be broken when it appears; InterlevelScene also subclasses it (onBackPressed → TitleScene) |
| WndOptions | STAYS java | 12 java subclasses/call sites with java logic (StartScene, Potion, InventoryScroll, MissileWeapon, WndSaveSlotSelect, WndModSelect, WndShopOptions, WndModsDisclaimer, WndLocalModInstall, WndDifficultyOptions). The lua `window.options{}` helper reproduces its shape for lua-side dialogs |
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


### Spec additions (r2 s2, pet family)

- `{ grid = ... }` row - the item-slot grid (the WndBag bag shape): 28px
  ScriptedItemSlot cells wrapped into `cols` columns (default 4 portrait /
  6 landscape), optional `rows` reserves grid height (the java bag reserves
  all backpack rows), optional `alchemy = true` shows the yellow brewable
  badge (ItemButton's ALL/QUICKSLOT semantics). Cells: `{ item = <Item>,
  enabled, indicator = "glyph", indicatorColor }`, `{ placeholder = ... }`,
  `{ empty = true }`, `{ blank = true }` (invisible gap - the java grid
  leaves never-placed positions blank). The tap fires `onCell` with the
  1-based cell index WITHOUT hiding the window. The java-side `ItemGrid` +
  `GridCell` live in ScriptedWindow; WndBag's ItemButton keeps its own copy
  until the s4 keystone slice deletes both. `ItemSlot.indicate(text, color)`
  is the colored top-right override (the equippability badge).
- text `align = "center"` - the row centers itself in the padded box (the
  java bag-title style; measured at build time like WndBag's ctor).
- `debugClickCell(i)` / `debugCellCount()` on ScriptedWindow - the grid tap
  and size probes for tests/autoTestAi.
- EquipableItem.equipBadge(belongings)/equipBadgeOk - the equippability
  badge API (was WndPetBag's reflection walk over ItemSlot internals).
- PetInventoryManager: qty-aware giveItemToPet/takeItemFromPet (the
  WndPetQuantity transfer engine, detaches qty, refreshes the hero java bag;
  a lua pet bag re-shows itself via wndPetBag.refresh), useItemAction (the
  UseItem wrapper with turn bookkeeping - the pet equip/unequip must cost a
  turn like the java button did), showGiveWnd/showTakeWnd (the java WndBag
  picker wiring until s4).
- Bag.contains(item) is NOT lua-reachable (sandbox coercion error) - use
  backpack.items:contains(item) (java List.contains).
- The pet-select window is wider than the java 120 (getLimitedWidth(180)):
  the java label-sized buttons overflowed the window for long pet names and
  clipped the label both edges; qwen-flash caught it in the round screenshot.

s2 gates: tests/http_api/test_pet_windows.py (29 checks, fresh desktop boot),
window_all_langs 12 combos x 27 windows clean (en/ru + CJK subset), mod
sweep 7/7 PASS (fresh headless jar), qwen-flash panel inspection CLEAN.

### Spec additions (r2 s3, leaf windows)

- `{ imageButton = { icon, cooldown, onClick } }` row - the SpellButton look:
  dark bg block, icon inset 3px, translucent cooldown shading from the top
  (`cooldown` = the charged fraction 0..1), tap fires its own callback
  WITHOUT hiding. `debugClickImageButton(i)` mirrors debugClickCell.
- icontext gained `iconSide = "right"` (icon at the row's right edge) and
  `textRight` (a right-aligned secondary label before the icon) - the journal
  depth rows.
- Bindings: SpellFactory:getSpellsByAffinity/getSpellByName, SpellHelper
  (:iconIdByAffinity/:getMasteryTitleByAffinity/:masteryIcon/:onSpellTap/
  :castSpell + the SpellListener interface), Library (:getKnowledgeMap/
  :infoHeader/:infoWindow), Logbook bound, Spell name/desc/image/spellCost/
  level/getCooldownFactor/itemForSlot. Library/SpellHelper/SpellFactory/
  Logbook bound in commonClasses (WndJournal bind dropped).
- java Map from lua: NOT lua-pairs-able - walk `map:entrySet():iterator()`.
- java arrays (toArray()) are NOT lua-table-sortable - copy into a lua table
  before table.sort.
- one noosa Gizmo = one parent: Icons:get(...) must be called PER ROW for
  repeated icons (sharing one Image across rows silently steals it).
- The stale bindClass trap, sweep edition: a deleted class left bound in
  commonClasses fails EVERY mod boot (1 "Failed to load class" per sweep
  entry) - grep commonClasses for the deleted names before the sweep.

s3 deferrals (documented, not lost): WndHats/WndHatInfo (IAP purchase UI),
WndMovieTheatre (ads reward), WndStory + WndQuest (mod API).

s3 gates: live probes all 5 windows (overflow empty, qwen CLEAN), spell-cast
E2E (BodyShield applied via the real cast button), library tap -> lua
infoItem, journal tab switch, audit 8 combos x 32 windows clean, mod sweep
7/7 PASS after the stale-bind fix.
