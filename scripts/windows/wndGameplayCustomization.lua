---
-- This file is part of Remixed Pixel Dungeon.
--
-- The challenge/facilitation customization window (was the java
-- WndGameplayCustomization, windows r2 s6): a title over a scrollable list
-- of the java ChallengeItem rows (the toggle/conflict logic stays in that
-- widget). editable = the buttons may flip entries; the optional third arg
-- gets :update() on hide (the java onBackPressed override refreshed the
-- toolbar buttons).
-- Java side: ChallengeButton / FacilitaionButton / WndRanking /
-- wndInGameMenu route here via ScriptedWindow.show.
-- Built-in-only (bd r163): mods cannot shadow it.
--

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"

local Challenges    = luajava.bindClass("com.watabou.pixeldungeon.Challenges")
local Facilitations = luajava.bindClass("com.watabou.pixeldungeon.Facilitations")
local WndHelper     = luajava.bindClass("com.nyrds.pixeldungeon.windows.WndHelper")

local ChallengeItem = "com.nyrds.pixeldungeon.windows.ChallengeItem"

local wndGameplayCustomization = {}

local WIDTH = 120

function wndGameplayCustomization.show(editable, mode, hideTarget)
    local scrollRows = {}
    -- the java items sized to the chrome inner width (window minus margins)
    local itemWidth = WndHelper:getLimitedWidth(WIDTH) - 8

    if mode == "FACILITATIONS" or mode == "BOTH" then
        for i = 0, Facilitations.MASKS.length - 1 do
            scrollRows[#scrollRows + 1] = luajava.newInstance(
                ChallengeItem, i + 16, itemWidth, editable)
        end
    end

    if mode == "CHALLENGES" or mode == "BOTH" then
        for i = 0, Challenges.MASKS.length - 1 do
            scrollRows[#scrollRows + 1] = luajava.newInstance(
                ChallengeItem, i, itemWidth, editable)
        end
    end

    return window.show{
        width = WndHelper:getLimitedWidth(WIDTH),
        id    = "wndGameplayCustomization",
        maxHeight = WndHelper:getAlmostFullscreenHeight(),
        rows  = {
            { text = RPD.textById("WndCustomizations_Title"), size = "title",
              color = 0xCC33FF, align = "center" },
            { scroll = { rows = scrollRows } },
        },
        onHide = function()
            if hideTarget ~= nil then
                hideTarget:update()
            end
        end,
    }
end

return wndGameplayCustomization
