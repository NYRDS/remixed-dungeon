# Prompt: migrate the remaining in-game Wnd* windows (r6–r7) + fix autoTestAi

You are executing the continuation of the Wnd→lua migration in
`~/StudioProjects/remixed-dungeon` (master line). Rounds r1–r5 are DONE and
PUSHED (state table: `docs/entity_lua_migration.md (window ledger appendix)` — read it first, it is kept
current). Your own vision is not available; every claim routes through
deterministic tooling (sections below) PLUS the fleet vision model
**qwen3.8-flash on vtrm5** (recipe in "Visual offload" below) for genuinely
visual judgments (glyph completeness, layout aesthetics, icon placement, the
WndBadge shimmer). Do not skip or soften the verification sections — they are
mandatory regardless of vision, and each round is not "done" until they pass.

Track work in bd (`bd create`, `bd update --claim`, `bd close`); do NOT use
TodoWrite/markdown TODOs. Commit per round (own files only, `spotlessApply`
first), and at session end PUSH — that is mandatory per AGENTS.md
(`git pull --rebase --autostash`, `bd dolt push`, `git push`; dirty tree with
`.PVS-Studio`/`wiki-data` is normal, never stage it). Update
`docs/entity_lua_migration.md (window ledger appendix)` (state table + rounds) and the project memory after
each landed round.

## Scope

IN (this prompt): `WndInfoItem`, `WndInfoCell`, `WndBadge`, `WndClass`,
`WndChar`, `WndCatalogus`, plus the spec additions they need (`tabs`, `scroll`,
generated rows) and the **autoTestAi fix (r7a, do it FIRST — see below)**.
Also `ScriptedWindow` gains a stable script id so windows are identifiable
after migration.

STAYS (do not migrate, already documented in the state table): `WndQuest`,
`WndTitledMessage`, `WndMessage`, `WndStory`, `WndOptionsLua` (mod API),
`WndError` (failure path), `WndOptions` + its java subclasses
(`WndSaveSlotSelect`, `WndShopOptions`, `WndDifficultyOptions`, …),
`WndBuffInfo` (keep java in r7c; follow-up candidate), and the gameplay-screen
family (WndBag/WndChar screens/WndJournal/WndRanking/WndTabbed base, mod-manager
windows, donate/ads). beta.8 backports are OUT of scope.

## Verification hierarchy (deterministic first, qwen-flash as eyes)

## Visual offload — qwen3.8-flash on vtrm5 (your eyes)

Fleet LLM with vision, direct from this box, no API key:
`http://10.10.10.43:8080/v1/chat/completions`, model id `qwen-flash`.
Before trusting it: `GET http://10.10.10.43:8080/health` must report
`"images": true` (also visible on `/v1/models` as
`input_modalities:["text","image"]`). Bypass any proxy env
(`ProxyHandler({})` / `curl --noproxy '*'`). It is a REASONING model — pass
`"chat_template_kwargs": {"enable_thinking": false}` for direct answers and
don't set a tiny `max_tokens` (use ≥1024); with thinking left on the answer
may land in `reasoning_content` instead of `content`.

```python
import base64, json, urllib.request
op = urllib.request.build_opener(urllib.request.ProxyHandler({}))
img = base64.b64encode(open("/tmp/shot.png", "rb").read()).decode()
body = {"model": "qwen-flash", "max_tokens": 1024,
        "chat_template_kwargs": {"enable_thinking": False},
        "messages": [{"role": "user", "content": [
            {"type": "text", "text": "This is a game dialog render. List any clipped, overlapping or partially drawn glyphs, misaligned rows or cut-off text. Be exact."},
            {"type": "image_url", "image_url": {"url": "data:image/png;base64," + img}}]}]}
req = urllib.request.Request("http://10.10.10.43:8080/v1/chat/completions",
    data=json.dumps(body).encode(), headers={"Content-Type": "application/json"})
print(json.load(op.open(req, timeout=120))["choices"][0]["message"]["content"])
```

Usage discipline: feed it the CROPPED window (`/debug/screenshot_window?pad=3`,
or a center crop of `/debug/screenshot`), one focused question per call, and
ask for exact defect lists (it walks screenshots reliably; it is not a layout
oracle — do not let it replace pixel diffs or the overflow/fits checks). Use
it per new window at the end of a round (all 4 CJK langs + en/ru on the
longest strings) and for the WndBadge shimmer; screenshots serialize on the
game thread (~0.5–1.5s each), don't parallel-burst.

## Deterministic verification (always, in order of strength)

1. **Pixel identity vs java twins**: BEFORE deleting a java window, render it
   and the lua window in the SAME session and diff. Recipe (proven r4):
   `git show HEAD:<path>` the java source, `javac -cp "$(cat /tmp/rpd-desktop-cp.txt)"`
   into a dir, PREPEND that dir to the launch `-cp`, then
   `luajava.newInstance("<old class>", ...)` + `GameScene:showNow` via
   `/debug/lua_eval`, screenshot both, diff with PIL `ImageChops`; differing
   px == 0 is the gold standard. Twins are only comparable same-session
   (construction-time font metrics drift across sessions — sizes may drift
   ±8px on wrapped text; position-independent diffs expected then).
2. **Structural**: `/debug/open_window` JSON — `size` vs recorded java
   baseline (width is the stable half for wrapped text), `overflow` == "",
   `fits` == true, `layout` sensible, `debugLabels` exact button sequence.
3. **Behavioral**: `/debug/window_click?index=N` drives real flows; assert
   state via `/debug/lua_eval` probes (gold moved, flags set, tab contents).
4. **The all-langs audit** `tests/http_api/window_all_langs.py` (18 langs ×
   landscape/portrait): extend its `WINDOWS` list + the `open_window` endpoint
   cases per new window; run the CJK subset (`--langs=zh_CN,zh_TW,ja,ko`)
   per round and the full sweep before push. Non-empty `overflow`, `fits=false`
   or a switch that fails to localize = failure.

NEVER write "renders correctly" unless (1) or (2)+(3) pass AND a qwen-flash
inspection of the final render found no defects (keep its exact answer in the
round report — it is your only eyes and the reader will sanity-check it).

## Environment recipes (this checkout)

- Compile: `./gradlew :RemixedDungeonDesktop:compileJava` from repo root.
  Desktop launch (background task, cwd = repo-root `rundir/`):
  `cd rundir && java --add-opens java.base/java.util=ALL-UNNAMED -cp
  "<repo>/RemixedDungeon/src/main/assets:$(cat /tmp/rpd-desktop-cp.txt)"
  com.nyrds.pixeldungeon.desktop.DesktopLauncher --webserver --windowed
  --nosound` — dump the cp via the init-script recipe in
  `docs/entity_lua_migration.md` if `/tmp/rpd-desktop-cp.txt` is stale. Re-dump after
  dependency changes; the cp file carries build/classes so java edits need the
  compile first, lua edits are live from the repo assets dir.
- NEVER combine `pkill -f "Desktop[L]auncher"` and the java launch in one
  compound command — the launch line spells the class name and pkill kills
  your own shell. Separate tool calls, `sleep 3` between.
- Web API on `http://127.0.0.1:8080` (always `curl --noproxy '*'`):
  `/debug/start_game`, `/debug/open_window?wnd=<case>`, `/debug/window_click?index=N`,
  `/debug/lua_eval?code=<urlencoded>` (result = FIRST lua return; statics are
  COLON-called: `RPD.CharUtils:randomAction(a,b)` — dot-call shifts args),
  `/debug/set_lang?lang=xx`, `/debug/window_size?w=&h=`,
  `/debug/screenshot_window?pad=3`, `/debug/get_recent_logs`.
  lua_eval env has no `RPD` global — `local RPD = require "scripts/lib/commonClasses"`
  inline first.
- The audit drives languages via `/debug/set_lang` (GamePreferences is not in
  the lua interface map) and orientation via `/debug/window_size`; both
  restart the scene — the audit polls `get_game_state` itself.
- Ports: 8080 must be free (`ss -ltnp | grep 8080`); tinyproxy or a stale
  game will answer otherwise.

## Round r6a — spec: `tabs` + `scroll` + stable script id

`scripts/lib/window.lua` (+ its header spec doc) and
`RemixedDungeon/src/main/java/com/nyrds/pixeldungeon/windows/ScriptedWindow.java`
are the two halves; every spec key lands in both, and
`docs/entity_lua_migration.md (window ledger appendix)` "Spec additions" section.

1. `scroll = true` row option (or a `{ scroll = { rows... } }` wrapper — pick
   the shape that fits ScriptedWindow cleanly): content taller than the window
   scrolls, window size NOT inflated past the screen (the r5 `fits` check must
   stay true). Reference java implementation: `elements/GenericInfo.java`
   scroll zone.
2. `tabs = { { title = ..., rows = {...} }, ... }` top-level spec: LabeledTab
   equivalent — tabs switch row groups, active tab visible, window height =
   max tab height (WndChar semantics). Reuse/extend the existing VBox; each
   tab is a VBox child shown/hidden on select, like java `LabeledTab`.
3. Script id: `window.build` stamps every ScriptedWindow with the requiring
   script's id (pass `id = "infoItem"` etc. explicitly from each script;
   java stores it, exposes `@LuaInterface getScriptedId()`), and registers
   itself in `_G.ScriptedWindows[id] = wnd` (cleared on hide) so lua callers
   (autoTestAi, tests) can fetch windows + payloads by id.
4. Extend `debugLabels` if needed; keep `overflowDump` semantics (2.5px
   trailing-gap allowance, parent-child exempt) working for tabbed/scroll
   content — scroll offsets must not false-positive it.
Verify: sizes/overflow/fits of a synthetic tabbed+scroll window in
open_window; audit subset still green (spec is backward compatible).

## Round r7a — autoTestAi fix (BEFORE deleting any window it matches)

`scripts/userServices/autoTestAi.lua` `handleWindow()` matches java class
names (`tostring(activeWindow:getClass())`) and calls java methods
(`onSelect(0)`, `getTarget()`). TWO problems:

- **Already broken since r3/r4**: `WndStepOnTrap` and `WndChasmJump` are gone
  (now ScriptedWindow `stepOnTrap`/`chasmJump` with button labels) — the bot
  stopped answering those prompts. `WndItem` (`WndItem` is still java — keep
  matching it), and any r6/r7 deletions (`WndInfoItem` family, `WndClass`,
  `WndChar`, `WndCatalogus`) would break next.
- Java-only methods: lua windows have no `onSelect`; they have numbered
  buttons (`debugClick(index)` exists on ScriptedWindow, java-side) and
  `debugLabels()`.

Fix: in `handleWindow`, branch on `activeWindow.getScriptedId ~= nil` (or
class match `ScriptedWindow`): dispatch by `getScriptedId()` — e.g.
`stepOnTrap`/`chasmJump` press Yes (index 1) mostly, `chasmJump` 5% No, the
same probabilities as today; `charWnd` fetches the target from
`_G.ScriptedWindows.charWnd.target` (r7c registers it) and keeps the
`randomAction`+`execute` flow; unknown scripted windows: press the LAST
button (cancel semantics — verify per window). Java windows keep today's
class-name branches. Then prove the bot end-to-end headless/desktop:
the levelsTest bot run (recipe in memory `lua-autotest-desktop-round` —
RePdLogFile=rundir/mods/, `--turns` spends turns) — assert from its track log
that trap/chasm prompts get answered again and that a run with the
migrated r6 windows still reaches depth. Without vision this is exactly the
kind of check you CAN do: parse the bot's own log lines.

## Round r6b — WndInfoItem → `scripts/windows/infoItem.lua`

- Read the java first: `WndInfoItem` is a thin wrapper over
  `elements/GenericInfo.makeInfo(window, icon, title, titleColor, desc)` with
  3 shapes (item from bag, item from catalogus, buy/sell variant — read all).
- Callers to repoint: `ui/InformerCellListener.java`,
  `ui/CatalogusListItem.java`, `items/common/Library.java`.
- Record the java baseline (sizes + layoutDump + pixel identity where the
  string is deterministic) BEFORE deleting; repoint callers to
  `require "scripts/windows/infoItem"` `show(...)`; delete the java class.
- Add `infoitem_lua` open_window endpoint cases (sample item shapes) +
  audit WINDOWS entry. Verify: sizes vs baseline, overflow "", labels, and
  the 0px diff same-session.
- The scroll row must behave here (long descriptions in en AND the CJK audit
  langs): assert `fits` stays true with a 400+ char desc at zh_CN.

## Round r6c — WndInfoCell → `scripts/windows/infoCell.lua`

- Single caller `InformerCellListener`; content: cell name + desc text (tile
  descriptions). Same recipe: baseline → repoint → delete → endpoint case
  (`infocell_lua`, place a known trap/heap cell to make content
  deterministic) → audit entry.
- WndInfoCell has NO icon/tab content — good first consumer of `scroll`.

## Round r6d — WndBadge → `scripts/windows/badge.lua`

- Single caller `ui/BadgesList.java`. The `BadgeBanner` shimmer is a java-side
  particle effect: BEFORE touching anything, capture the java badge window
  open animation as a screenshot burst (2-3 shots, ~0.4s apart — screenshots
  serialize) and run them through qwen-flash to record what the shimmer
  actually looks like. Default ruling: the banner stays a java widget, window
  content goes lua; after the port, repeat the burst + qwen-flash pass and
  compare answers. If the shimmer is entangled with the window class or the
  after-port pass reports a visibly degraded/lost effect, DEFER WndBadge
  (leave the class, document why in the state table) — do not force it.
- Same verify recipe; flow = open from BadgesList tap (or endpoint case with
  a unlocked badge fixture), assert title/desc labels.

## Round r7b — WndClass → `scripts/windows/classWnd.lua`

- Read it fully first: PerksTab/MasteryTab are label lists + the upgrade
  button flow. Repoint the caller(s) (GameScene tap-flow / CharUtils), record
  java baselines per tab selected, migrate content rows to the spec, delete
  java. Verify: tab switch via window_click, labels, sizes; 0px where
  deterministic.

## Round r7c — WndChar → `scripts/windows/charWnd.lua`

- Shell: 3 tabs (Info=CharDescTab, Stats=StatsTab, Buffs=BuffsTab), hero vs
  mob tab ORDER differs — reproduce exactly. Lifecycle to port: `hide()` runs
  `CharUtils.clearMarkers()` (ScriptedWindow `onHide` covers it),
  `onBackPressed` also calls `selector:readyAndIdle()` (modal+onHide or a
  spec back-handler — check what ScriptedWindow offers; extend spec if
  needed). Register `_G.ScriptedWindows.charWnd.target` for autoTestAi.
- StatsTab/BuffsTab rows are generated: add whatever row-generation helper
  the spec needs (an `HBox` of `text` rows is likely enough; buffs need
  per-buff icon+label rows — the `icon` widget accepts Images already).
  Buff tap → `WndBuffInfo` STAYS java in this round (GameScene.show from the
  lua onClick is fine).
- Bindings for lua: expose the stats enumeration it renders via existing
  CharUtils @LuaInterface methods or add small ones (factory String constants
  per prefer-string-entity-kinds; no raw FQNs in lua — commonClasses.lua only,
  update it for new bindings).
- The old WndChar had `@LuaInterface getTarget()` used by autoTestAi — after
  deletion the bot uses the registry (r7a).
- Verify: sizes per orientation (portrait WIDTH 100 vs landscape 180 — the
  width switch is inside the java ctor, port it), tab order hero-vs-mob,
  buff tap opens WndBuffInfo, markers cleared on hide (probe via
  `/debug/lua_eval`), audit entry + CJK subset.

## Round r7d — WndCatalogus → `scripts/windows/catalogus.lua`

- Item catalog grid, pages filled lazily (CatalogusListItem), item tap →
  WndInfoItem. Design: the spec likely needs a generated-grid row (HBox of
  icon cells) or repeated rows per item; keep java's paging behavior or
  simplify to scroll + full list IF the list fits — check `fits` and scroll
  behavior at zh_CN (longest item names) before committing to a shape.
- Verify: open from Journal/GameScene entry point, page contents deterministic
  (known items unlocked fixture), tap → infoItem opens, audit entry.

## Gates (every round) and final battery

Per round: `./gradlew :RemixedDungeonDesktop:compileJava`, `spotlessApply`
(imports only — do NOT run repo-wide reindent), `python3 tools/lint_lua_format.py`
(0 errors), window_compare + your new cases on a fresh desktop boot, the CJK
audit subset; new/changed user-facing strings go to
`RemixedDungeon/src/main/res/values*/strings_all.xml` with **positional
`%1$s` specs** for multi-arg (raw `:format` on textById is banned — use
`RPD.format`), and run the local LanguageTool
(`http://10.10.10.43:8010/v2/check?language=en-US|ru-RU&level=picky`,
`curl --noproxy '*'`) over new en/ru strings.
Before push: fresh `RemixedDungeonHeadless` jar +
`RPD_HEADLESS_JAR=<jar> bash ~/StudioProjects/remixed-dungeon-mods/mod_compat_sweep.sh`
(7/7 PASS; needs BEADS_SKIP_IDENTITY_CHECK=1 for bd) and the FULL
`window_all_langs.py` run (18 langs × 2 orientations). No font/texture/GL
changes are planned — if you end up touching any, the memory-leak gate
(`memory_leak_check.sh`) becomes mandatory; say so explicitly in the report.

## Traps that cost previous rounds real time (all re-verified)

- pkill self-kill (separate calls from the launch); ports squatted.
- luaj: statics colon-called; `lua return` must be the last statement in its
  block; missing require surfaces far away as "index nil".
- Deleted java twins renderable via `git show` + javac + PREPENDED -cp (same
  JVM as the lua window); twins comparable same-session only.
- VBox counts a trailing gap after EVERY row incl. nested — padBottom=-gap
  trims; don't "fix" layouts by eye, match recorded java sizes.
- `tilesQuestionAsked`/similar prefs persist across "fresh" games
  (preferences.hjson) — don't read before/after flag diffs as bugs.
- Full-bag buys drop items to the floor (java behavior, keep).
- Audit switches language via the endpoint; GamePreferences is NOT
  lua-bindable; a bad lang code would poison the persisted locale
  (endpoint validates; don't reimplement the switch in lua).
- rtk grep misses content — use the Read tool/rg for verification greps.
- WndChar's autotest bot contract (`getTarget`) and the game's
  `getUserWindow`-style flows: after deletion, mods' `Objects.Ui` references
  are NOT references (delete rule) — run the delete-rule audit
  (grep -w class name over java/xml + lua/json/hjson in repo AND
  ~/StudioProjects/remixed-dungeon-mods) before each delete.

## Session completion

bd issues created at start (one per round), updated as you go, closed when
green; final: all gates above, docs + memory updated, everything committed,
`git pull --rebase --autostash && bd dolt push && git push` until
`git status` shows clean sync. Report: per round — what landed, the exact
verification evidence (numbers: sizes, differing-px counts, audit combo
counts), what you deferred and why.
