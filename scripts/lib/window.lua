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
-- padBottom  number   height added under the last row (default 0). The box
--                     counts a gap after every row, the last one too - use
--                     -gap to end flush with the last row
-- modal      boolean  true = the back key cannot dismiss the window
--                     (default false - a back press hides it)
-- onHide     function called once when the window closes, whatever closed it
--                     (back press included; a button press hides first, so
--                     this runs BEFORE the button's onClick)
-- rows       array    row specs, top to bottom
--
-- A ROW is either a single WIDGET spec or a nested box:
--   dx = number  shifts the row sideways inside the padded box (default 0)
--   { h = { widget, widget, ... },  align = "left", gap = 0 }
--     align  "left" (default) | "center" | "right" | "width"
--            "width" spreads the widgets edge to edge (gaps computed)
--     gap    horizontal gap between the widgets
--   { v = { widget, widget, ... }, gap = 0 }
--     gap    vertical gap between the widgets (default 0 - they touch)
-- Widgets inside a box may themselves be boxes: boxes nest both ways.
--
-- WIDGETS (all strings are resolved text, not string ids - use RPD.textById)
--   { text = "...", size = "regular"|"title"|"medium", highlight = false,
--     color = 0xCC33FF, maxWidth = <width> }          text block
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
--                enabled = true } }                     red button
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

local nextCallbackId = _G.WindowCallbacksNextId or 1

local function register(callback)
    if type(callback) ~= "function" then
        return 0
    end
    local id = nextCallbackId
    nextCallbackId = nextCallbackId + 1
    _G.WindowCallbacksNextId = nextCallbackId
    _G.WindowCallbacks[id] = callback
    return id
end

-- collect onClick handlers in the same document order java numbers buttons
local function collect(node, callbacks)
    if node.h then
        for _, child in ipairs(node.h) do
            collect(child, callbacks)
        end
    elseif node.v then
        for _, child in ipairs(node.v) do
            collect(child, callbacks)
        end
    elseif node.button and node.button.onClick then
        callbacks[#callbacks + 1] = node.button.onClick
    end
end

-- build the Window without showing it (scenes that add it themselves)
function window.build(spec)
    spec = spec or {}

    local callbacks = {}
    for _, row in ipairs(spec.rows or {}) do
        collect(row, callbacks)
    end

    -- one dispatcher per window: java passes the button index
    local callbackId = 0
    if #callbacks > 0 then
        callbackId = register(function(index)
            local fn = callbacks[index]
            if fn then
                fn(index)
            end
        end)
    end

    local wnd = luajava.newInstance("com.nyrds.pixeldungeon.windows.ScriptedWindow", {
        width     = spec.width,
        padX      = spec.padX,
        gap       = spec.gap,
        valign    = spec.valign,
        padBottom = spec.padBottom,
        rows      = spec.rows,
        callback  = callbackId,
    })
    return wnd
end

function window.show(spec)
    local wnd = window.build(spec)
    RPD.GameScene:show(wnd)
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
function window.options(spec)
    local onSelect = spec.onSelect or function() end

    local buttons = {}
    for i, label in ipairs(spec.options or {}) do
        buttons[#buttons + 1] = {
            button = { label = label, onClick = function() onSelect(i) end }
        }
    end

    return window.show{
        padX = 2,
        gap  = 2,
        rows = {
            { text = spec.title,    size = "title", color = 0xCC33FF },
            { text = spec.message },
            { v = buttons },
        },
    }
end

return window
