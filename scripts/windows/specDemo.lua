---
-- This file is part of Remixed Pixel Dungeon.
--
-- r6a spec demos: synthetic tabbed + scroll windows exercising the spec keys
-- (fixtures for /debug/open_window layout checks and the all-langs audit -
-- the game itself never shows these). Content uses real localized strings so
-- the audit's localization probe applies to them too.
--

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"

local specDemo = {}

-- the java GenericInfo.makeInfo capitalizes titles (Utils.capitalize);
-- item names in this game are lowercase ("sword" -> "Sword")
local function capitalize(s)
    if not s or s == "" then return s end
    return s:sub(1, 1):upper() .. s:sub(2)
end

local function longText()
    return RPD.item("Sword"):info()
end

-- three tab pages, WndChar-ish shape: localized titles, a text row and a
-- button per page (buttons number across pages in document order)
function specDemo.showTabs()
    return window.show{
        width = RPD.WndHelper:getLimitedWidth(160), -- the canvas is narrower in portrait
        id    = "specDemoTabs",
        tabs  = {
            {
                title     = RPD.textById("WndHero_Info"),
                padBottom = 2,
                rows      = {
                    { text = longText() },
                    { button = { label = RPD.textById("Chasm_Yes"), onClick = function() end } },
                },
            },
            {
                title     = RPD.textById("WndHero_Stats"),
                padBottom = 2,
                rows      = {
                    { text = longText() },
                    { button = { label = RPD.textById("Chasm_No"), onClick = function() end } },
                },
            },
            {
                title     = RPD.textById("WndHero_Buffs"),
                padBottom = 2,
                rows      = {
                    { text = longText() },
                    { button = { label = RPD.textById("Chasm_Yes"), onClick = function() end } },
                },
            },
        },
    }
end

-- the WndInfoItem/GenericInfo shape dress rehearsal: titled item icon, long
-- localized description in a flexible scroll zone, window capped at 120.
-- Geometry = the java window: title bar + GAP + zone; the zone's natural
-- height is the bare text (the box trailing gap covers java's bottom slack)
function specDemo.showScroll()
    local item = RPD.item("Sword")
    return window.show{
        width     = 120,
        id        = "specDemoScroll",
        gap       = 2,
        padBottom = 2,
        maxHeight = 120,
        rows      = {
            { icon = item, title = capitalize(item:name()) },
            { scroll = { rows = { { text = item:info(), maxWidth = 120 } } } },
        },
    }
end

return specDemo
