---
-- User: mike
-- Date: 01.12.2026
-- This file is part of Remixed Pixel Dungeon.
--
-- Modal dialogs from lua. The java ScriptedWindow builds the scene2d
-- widgets from a flat spec table and reports button clicks back by id:
-- lua closures coerce to NULL across the bridge on html, so callbacks
-- never travel as function references.
--
--   window.show{
--       title     = item:name(),          -- heading
--       icon      = item,                 -- optional Item: its sprite in the title bar
--       text      = "resolved text",      -- NOT a string id - resolve with RPD.textById
--       highlight = true,                 -- highlighted text (default false)
--       width     = 160,                  -- optional; default 120 portrait / 160 landscape
--       buttons   = {
--           { label = "Yes", onClick = function() ... end },             -- half width
--           { label = "No",  onClick = function() ... end, full = true } -- own row
--       },
--   }
--
-- onClick gets the 1-based button index. Each button's callback is
-- one-shot. A dismissed window leaks its callbacks until the game exits
-- (a closure per button).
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

function window.show(spec)
    spec = spec or {}

    local buttons = {}
    local callbacks = {}

    for i, b in ipairs(spec.buttons or {}) do
        if type(b) == "string" then
            b = { label = b }
        end
        buttons[i] = { label = b.label or "", full = b.full or false }
        callbacks[i] = b.onClick
    end

    -- one dispatcher per window: java passes the button index
    local callbackId = 0
    if #buttons > 0 then
        callbackId = register(function(index)
            local fn = callbacks[index]
            if fn then
                fn(index)
            end
        end)
    end

    local luaSpec = {
        title     = spec.title or "",
        text      = spec.text or "",
        highlight = spec.highlight or false,
        buttons   = buttons,
        callback  = callbackId,
    }
    if spec.icon then
        luaSpec.icon = spec.icon
    end
    if spec.width then
        luaSpec.width = spec.width
    end

    local wnd = luajava.newInstance("com.nyrds.pixeldungeon.windows.ScriptedWindow", luaSpec)
    RPD.GameScene:show(wnd)
    return wnd
end

return window
