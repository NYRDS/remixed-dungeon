---
-- User: mike
-- Date: 01.12.2026
-- This file is part of Remixed Pixel Dungeon.
--
-- Modal dialogs from lua. The java ScriptedWindow builds the widgets and
-- lays them out with the VBox/HBox pair; the logic lives in the button
-- callbacks. Callbacks travel by id: lua closures coerce to NULL across the
-- bridge on html, so they never cross as function references.
--
-- SPEC (window.show{...})
-- -----------------------
-- width      number   window width (default 120 portrait / 160 landscape);
--                     the string "fullscreen" spans the screen (WndHelper)
-- padX       number   horizontal padding around the rows (default 0)
-- gap        number   vertical gap between rows (default 0)
-- valign     string   "top" (default) | "center" | "bottom" - rows inside the box
-- padTop     number   space above the first row (default 0; the rows start
--                     there instead of 0)
-- padBottom  number   height added under the last row (default 0). The box
--                     counts a gap after every row, the last one too - use
--                     -gap to end flush with the last row
-- maxHeight  number   cap on the window height: content taller than this is
--                     CLIPPED and scrolls if the spec has a scroll row (the
--                     flexible scroll zone absorbs the deficit)
-- id         string   stable script id for the window: getScriptedId() on the
--                     java side, and the window is registered in
--                     _G.ScriptedWindows[id] (cleared on hide) so callers
--                     (autoTestAi, tests) can fetch it by id
-- modal      boolean  true = the back key cannot dismiss the window
--                     (default false - a back press hides it)
-- onHide     function called once when the window closes, whatever closed it
--                     (back press included; a button press hides first, so
--                     this runs BEFORE the button's onClick)
-- height     number   explicit window height (default: the content height;
--                     with tabs: the tallest page) - the tab strip hangs
--                     BELOW the window box either way
-- tabs       array    tab pages replacing/next to the rows:
--                     { { title = "...", rows = {...}, gap = 0,
--                         padBottom = 0 }, ... } - only the selected page is
--                     visible, the strip sits below the content (WndTabbed
--                     look). Pages start below the common rows. Buttons
--                     number across pages in document order (page 1 first)
-- tabWidth   number   strip button width (default width / #tabs)
-- rows       array    row specs, top to bottom (common rows shown with tabs)
--
-- A ROW is either a single WIDGET spec or a nested box:
--   dx = number  shifts the row sideways inside the padded box (default 0)
--   { h = { widget, widget, ... },  align = "left", gap = 0 }
--     align  "left" (default) | "center" | "right" | "width"
--            "width" spreads the widgets edge to edge (gaps computed)
--     gap    horizontal gap between the widgets
--   { v = { widget, widget, ... }, gap = 0 }
--     gap    vertical gap between the widgets (default 0 - they touch)
--   { scroll = { rows = {...}, gap = 0, padBottom = 0, h = <px> } }
--     a scroll zone (the GenericInfo pattern): rows scroll inside it. The
--     zone takes its content height, or h. WITHOUT h it is the flexible
--     zone (one per window): a maxHeight cap shrinks the zone, not the
--     window. Touch/drag scrolls the content.
-- Widgets inside a box may themselves be boxes: boxes nest both ways
-- (scroll rows nest too - buttons inside a scroll zone stay clickable).
--
-- WIDGETS (all strings are resolved text, not string ids - use RPD.textById)
--   { text = "...", size = "regular"|"title"|"medium", highlight = false,
--     color = 0xCC33FF, maxWidth = <width>, align = "center" }
--                text block; align = "center" centers the row (the java bag
--                title style)
--   { icon = <Item>, title = "...", color = <tint> }   title bar: item sprite + label
--   { icon = <Image>, title = "...", color = <tint> }  title bar from any ready Image
--                    - a char sprite (chr:newSprite()) or an icon
--                    (RPD.Icons.WARNING:get()); no title = the bare image.
--                    color tints the label (e.g. TradeHelper:titleColor's
--                    UPGRADED/DEGRADED)
--   { image = "ui/xyz_tiles.png", title = "..." }      image, or title bar when titled
--   { button = { label = "...", onClick = function(index) end,
--                width = <number>|"auto"|"half"|nil,
--                nil = full window width, "half" = half of a two-button
--                row (window gap 2 between them), "auto" = label width
--                enabled = true, sticky = true (do NOT hide on click -
--                the onClick opens a window on top) } }  red button
--   { icontext = { icon = <Image>|nil, text = "...", textRight = "...",
--                  iconSide = "right", color = 0xCCCCCC, onClick = fn } }
--                a tappable 16px icon+label row (buff rows, catalog list);
--                iconSide = "right" puts the icon at the row's right edge and
--                textRight renders an extra right-aligned label before it
--                (the journal depth rows); the tap fires its own onClick
--                WITHOUT hiding the window; nil onClick = not tappable
--   { imageButton = { icon = <Image>, cooldown = 0..1, onClick = fn } }
--                a tappable icon button with the SpellButton look (dark bg,
--                optional cooldown shading - `cooldown` is the charged
--                fraction); the tap fires its own onClick WITHOUT hiding
--                the window
--   { sprites = { { item = <Item>|nil, mob = "Kind", count = N,
--                  owned = true|false }, ... }, gap = -2, onClick = fn }
--                a tappable row of item/mob sprites with yellow "xN" count
--                texts (the alchemy recipe rows); owned = false renders the
--                sprite dimmed (0.5 brightness); item takes an Item
--                (ItemFactory:itemByName), mob a mob avatar; the tap fires
--                its own onClick WITHOUT hiding the window, nil = static
--   { grid = { cells = {...}, cols = N, rows = N, alchemy = true,
--              onCell = function(cellIndex) end,
--              onCellLong = function(cellIndex) end } }
--                an item-slot grid (the WndBag bag shape): 28px slots in
--                cols columns (default 4 portrait / 6 landscape), optional
--                rows reserves empty grid height (the java bag reserves all
--                backpack rows). Cells:
--                  { item = <Item>, enabled = true, indicator = "⚔",
--                    indicatorColor = 0x44FF44 }
--                      an item slot; enabled=false dims it and kills the
--                      tap; indicator overrides the top-right stats text
--                      with a colored marker (the equippability badge)
--                  { placeholder = "RIGHT_HAND"|"BODY"|"LEFT_HAND"|"ARTIFACT"|
--                                 "HELMET"|"LOCKED" }   a disabled slot icon
--                  { empty = true }                      a blank disabled slot
--                  { blank = true }      an invisible gap (never-placed grid
--                                        position - the java bag leaves these
--                                        blank when the bag overflows padding)
--                the tap fires onCell with the 1-based cell index WITHOUT
--                hiding the window (bag stays open, the popup stacks on top)
--   { iconButton = { icon = <Image>, onClick = fn } }
--                a bare tappable icon (the java SimpleButton - the slot
--                picker's delete/sync buttons); the tap fires its own
--                onClick WITHOUT hiding the window
--   { pad = 2 }  a fixed-height invisible spacer row
--
-- SETTINGS widgets (the java WndMenuCommon family; handlers fire REPEATEDLY -
-- they stay registered, and a handler RETURNING a string re-labels the
-- selector's middle button, the java s.setText(...) pattern):
--   { checkbox = { label = "...", checked = true, onClick = fn(checked) } }
--                the java MenuCheckBox - CHECKED/UNCHECKED icon at the row's
--                right edge, tap toggles WITHOUT hiding; fn gets the new state
--   { selector = { label = "...", onPlus = fn, onMinus = fn, onDefault = fn } }
--                the java Selector - minus icon button, label button, plus
--                icon button in a row; onDefault fires on the label tap
--   { slider = { label = "...", min = 0, max = 10, value = N,
--                minLabel = "0", maxLabel = "1", onChange = fn(value) } }
--                the java Slider (fps/sfx/music rows); fn gets the new value
--
-- Buttons are numbered in document order (depth first, left to right); the
-- onClick receives that 1-based index. Pressing a button hides the window
-- first, then runs onClick. Each onClick is one-shot; a dismissed window
-- leaks its callbacks until the game exits (one closure per button).
--
--   window.show{
--       gap  = 2,
--       rows = {
--           { icon = item, title = item:name() },
--           { text = "Choose", highlight = true },
--           { h = { { button = { label = "Yes", onClick = yesFn } },
--                   { button = { label = "No",  onClick = noFn  } } } },
--           { button = { label = "Later", onClick = laterFn } },
--       },
--   }
---

local RPD = require "scripts/lib/commonClasses"

local window = {}

if not _G.WindowCallbacks then
    _G.WindowCallbacks = {}
end

if not _G.ScriptedWindows then
    -- id -> the live ScriptedWindow (spec key "id"); cleared on hide
    _G.ScriptedWindows = {}
end

local nextCallbackId = _G.WindowCallbacksNextId or 1

-- track (when called with a list) collects the ids window.lua must free when
-- the window hides - the sticky widgets' callbacks (grids, icontext, sticky
-- buttons, settings) stay registered while the window lives and are freed by
-- the onHide wrapper; the shared button dispatcher and the onHide id are
-- one-shot (GameLoop.callWindowCallback consumes them)
local function register(callback, track)
    if type(callback) ~= "function" then
        return 0
    end
    local id = nextCallbackId
    nextCallbackId = nextCallbackId + 1
    _G.WindowCallbacksNextId = nextCallbackId
    _G.WindowCallbacks[id] = callback
    if track then
        track[#track + 1] = id
    end
    return id
end

-- collect onClick handlers in the same document order java numbers buttons
-- (rows may be raw java widgets - skipped here)
local function collect(node, callbacks, stats)
    if type(node) ~= "table" then
        return
    end
    if node.h then
        for _, child in ipairs(node.h) do
            collect(child, callbacks, stats)
        end
    elseif node.v then
        for _, child in ipairs(node.v) do
            collect(child, callbacks, stats)
        end
    elseif node.scroll and node.scroll.rows then
        for _, child in ipairs(node.scroll.rows) do
            collect(child, callbacks, stats)
        end
    elseif node.button and node.button.onClick then
        callbacks[#callbacks + 1] = node.button.onClick
        if not node.button.sticky and stats then
            stats.oneShot = stats.oneShot + 1
        end
    end
end

-- tappable icon+text rows (icontext) and sprite rows get their OWN
-- callbacks - tapping does NOT hide the window (the tapped info window
-- stacks on top, a selected recipe row just re-shows). Rows may nest in
-- h/v boxes and scroll zones, so the walk recurses like java's collect
local function wireIconText(rows, track)
    for _, row in ipairs(rows or {}) do
        if type(row) == "table" then
            if row.icontext then
                row.icontext.callback = register(row.icontext.onClick, track)
            end
            if row.sprites then
                row.sprites.callback = register(row.sprites.onClick, track)
            end
            if row.grid then
                row.grid.callback = register(row.grid.onCell, track)
                -- the long-press callback travels by its own id (the java
                -- cell treats 0 = none, so an absent onCellLong stays inert)
                row.grid.longCallback = register(row.grid.onCellLong, track)
            end
            if row.imageButton then
                row.imageButton.callback = register(row.imageButton.onClick, track)
            end
            if row.iconButton then
                row.iconButton.callback = register(row.iconButton.onClick, track)
            end
            -- settings widgets (windows r2 s6): these fire REPEATEDLY through
            -- callWindowCallbackRet - the id stays registered, and a returned
            -- string applies as the widget label (selector re-label pattern)
            if row.checkbox then
                row.checkbox.onClick = register(row.checkbox.onClick, track)
            end
            if row.selector then
                row.selector.onPlus    = register(row.selector.onPlus, track)
                row.selector.onMinus   = register(row.selector.onMinus, track)
                row.selector.onDefault = register(row.selector.onDefault, track)
            end
            if row.slider then
                row.slider.onChange = register(row.slider.onChange, track)
            end
            if row.button and row.button.sticky and row.button.onClick then
                -- a sticky button stays on screen and re-taps: it gets its own
                -- repeatable id (java prefers it over the shared one-shot
                -- dispatcher, which the first consuming click would kill for
                -- every later button of the window - bd r2hp)
                row.button.persistentCallback = register(row.button.onClick, track)
            end
            if row.h then
                wireIconText(row.h, track)
            elseif row.v then
                wireIconText(row.v, track)
            elseif row.scroll then
                wireIconText(row.scroll.rows, track)
            end
        end
    end
end

-- build the Window without showing it (scenes that add it themselves)
function window.build(spec)
    spec = spec or {}

    local tracked = {}
    wireIconText(spec.rows, tracked)
    for _, tab in ipairs(spec.tabs or {}) do
        wireIconText(tab.rows, tracked)
    end

    local callbacks = {}
    local stats = { oneShot = 0 }
    for _, row in ipairs(spec.rows or {}) do
        collect(row, callbacks, stats)
    end
    for _, tab in ipairs(spec.tabs or {}) do
        for _, row in ipairs(tab.rows or {}) do
            collect(row, callbacks, stats)
        end
    end

    -- one dispatcher per window: java passes the button index. The dispatcher
    -- is one-shot (the first consuming click kills it), so it only earns its
    -- registry entry when some button actually hides the window - a purely
    -- sticky window (settings/charWnd) re-taps its buttons forever and would
    -- strand the dispatcher + every captured row closure on the first click
    local callbackId = 0
    if #callbacks > 0 and stats.oneShot > 0 then
        callbackId = register(function(index)
            local fn = callbacks[index]
            if fn then
                fn(index)
            end
        end)
    end

    -- java reads onHide as a callback id. r4-r5 bug: the raw function never
    -- crossed (it is not an int, the key stayed 0) and the hook never fired -
    -- the trade window's bag refresh was silently dead. r6a: registered here.
    -- r8: the wrapper also frees the sticky widgets' ids - they stay
    -- registered while the window lives (grids/icontext/sticky buttons must
    -- re-tap), and would leak the captured cells/items if nothing cleared
    -- them when the window went away (bd r2hp)
    local id = spec.id
    local userFn = spec.onHide
    local onHideFn = function()
        if id then
            _G.ScriptedWindows[id] = nil
        end
        for _, freedId in ipairs(tracked) do
            _G.WindowCallbacks[freedId] = nil
        end
        if type(userFn) == "function" then
            userFn()
        end
    end
    local onHideId = register(onHideFn)

    -- onBack: user-dismiss hook (back key + outside tap), NOT fired when a
    -- button hides the window. charWnd needs the split: readying the selector
    -- in onHide nulled the nextAction the mob action button had just queued -
    -- Hit/Taunt closed the window and never ran (bd 416z)
    local onBackId = 0
    if type(spec.onBack) == "function" then
        onBackId = register(spec.onBack)
    end

    local wnd = luajava.newInstance("com.nyrds.pixeldungeon.windows.ScriptedWindow", {
        width     = spec.width,
        padX      = spec.padX,
        gap       = spec.gap,
        valign    = spec.valign,
        padTop    = spec.padTop,
        padBottom = spec.padBottom,
        maxHeight = spec.maxHeight,
        height    = spec.height,
        tabWidth  = spec.tabWidth,
        tabs      = spec.tabs,
        id        = spec.id,
        rows      = spec.rows,
        callback  = callbackId,
        onHide    = onHideId,
        onBack    = onBackId,
    })

    if id then
        _G.ScriptedWindows[id] = wnd
    end
    return wnd
end

function window.show(spec)
    local wnd = window.build(spec)
    -- Attach to the live dungeon scene when there is one; outside the dungeon
    -- (title/start/badges scenes) GameScene.scene is null and GameScene.show
    -- silently drops the window - the difficulty picker, the title settings
    -- gear and the badges windows never appeared anywhere (bd 623h)
    if RPD.GameScene:isSceneReady() then
        RPD.GameScene:show(wnd)
    else
        RPD.GameLoop:addToScene(wnd)
    end
    return wnd
end

--- The java WndOptions shape: title (TITLE_COLOR), message, then the option
-- buttons stacked full-width and tight (that stack is a nested v box, the
-- rows otherwise spaced by Window.GAP = 2, same padding). The onSelect gets
-- the 1-based option index, matching the java onSelect(index). Assumes the
-- standard width fits the screen (the java one clamps to it via WndHelper).
--   window.options{ title = "...", message = "...",
--                   options = { "Yes", "No" },
--                   onSelect = function(index) end }
-- id and modal pass through (scripted-id dispatch in autoTestAi, modal
-- questions like resurrect)
function window.options(spec)
    local onSelect = spec.onSelect or function() end

    local buttons = {}
    for i, label in ipairs(spec.options or {}) do
        buttons[#buttons + 1] = {
            button = { label = label, onClick = function() onSelect(i) end }
        }
    end

    return window.show{
        padX  = 2,
        gap   = 2,
        id    = spec.id,
        modal = spec.modal,
        rows  = {
            { text = spec.title,    size = "title", color = 0xCC33FF },
            { text = spec.message },
            { v = buttons },
        },
    }
end

return window
