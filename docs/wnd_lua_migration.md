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
| WndQuest | STAYS java | public modding API: `RPD.Objects.Ui.WndQuest` is instantiated by mods (RemixedRPG, The-epic-dungeon, Remixed-Additions, main scripts) |
| WndTitledMessage | STAYS java | mod API (RemixedRPG `WndImageMessage` alias) + java callers (GameScene story, WndInstallingMod, WndVkPlayLink) |
| WndError | STAYS java | failure-path dialog: shown on level-load failure (InterlevelScene), mod download failures (WndModSelect) — lua itself may be broken when it appears; InterlevelScene also subclasses it (onBackPressed → TitleScene) |
| WndOptions | STAYS java | 12 java subclasses/call sites with java logic (StartScene, Potion, InventoryScroll, MissileWeapon, WndSaveSlotSelect, WndModSelect, WndShopOptions, WndPetInventoryOptions, WndModsDisclaimer, WndLocalModInstall, WndDifficultyOptions, WndChasmJump†). The lua `window.options{}` helper reproduces its shape for lua-side dialogs |
| WndOptionsLua | STAYS java | Remixed-Additions names it in revampedCommonClasses.lua |
| WndMessage, WndStory, WndBadge, WndResurrect, WndTradeItem, WndInfoCell/Item, … | STAYS java (for now) | candidates for later rounds |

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

## Test recipe

Desktop build (`--webserver --windowed --nosound`, `/debug/start_game` first),
then:

    python3 tests/http_api/window_compare.py /tmp/wndcmp [java,lua,pairs]

Checks: recorded sizes of every migrated dialog (160x109, 160x139, 100x138,
120x96, 160x58, 160x58), optional java-vs-lua pixel diff for windows that
still have a java twin, then presses buttons via `/debug/window_click?index=N`
and asserts the flows (subclass set, BlackSkull swap, imbue=SPEED + stone
consumed, tiles pref, trap/chasm confirm flags set/cleared).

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
  annotation. Static field READ/WRITE on unregistered classes is warn+allow.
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

## Rounds

- **r1 (ec36776a6, 41fb80d09)**: ScriptedWindow + window.lua; WndChooseWay →
  chooseWay.lua (pixel-identical, java deleted; WndLibraryEntry/WndPortalWarning
  unreferenced, deleted).
- **r2 (287a519a1)**: row spec on VBox/HBox (`h` boxes, align/gap/dx);
  WndTilesKind → tilesKind.lua, WndBalance → weightBalance.lua (pixel-identical,
  java deleted).
- **r3 (this round)**: nested `v` boxes; `icon` accepts any Image;
  `window.options{}` helper; Icons + TrapHelper bindings; Hero.resume
  whitelisted; WndStepOnTrap → stepOnTrap.lua, WndChasmJump → chasmJump.lua
  (java deleted; both 0 differing px at 160x58 vs the java twins before
  deletion; full Yes/No flag flows verified through the real java triggers).
  html + android live check of ScriptedWindow - see bd ipqj.
