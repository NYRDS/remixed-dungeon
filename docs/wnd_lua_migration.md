# Wnd* migration to lua — state

Goal: game UI dialogs (`Wnd*` classes) become lua-built via one java bridge,
`com.nyrds.pixeldungeon.windows.ScriptedWindow`, driven by the spec builder
`scripts/lib/window.lua`. Dialog logic (button handlers) lives in lua; callbacks
travel by id (`GameLoop.callWindowCallback` + `_G.WindowCallbacks`) because lua
closures coerce to NULL across the bridge on html.

## Migration state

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

## The spec (scripts/lib/window.lua)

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

## Bridges (what lua cannot do)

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

## Spec additions (r4)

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

## Test recipe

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

## Traps that cost time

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

## Spec additions (r6a)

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

## Rounds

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
