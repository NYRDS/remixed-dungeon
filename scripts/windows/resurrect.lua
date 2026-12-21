---
-- User: mike
-- Date: 01.12.2026
-- This file is part of Remixed Pixel Dungeon.
--
-- The "you died, second chance?" question (was the java WndResurrect):
-- with a valid ankh - its icon and name; otherwise the LICH black skull
-- necromancy question. Yes = resurrect (InterlevelScene RESURRECT, the ankh
-- use is counted), No = drop the save and die for real. Java side:
-- ResurrectHelper.show -> this show(); the pending-death state and both
-- answers live in ResurrectHelper (Dungeon.saveGame reads isOpen/abort).
--
-- Modal on purpose: the java window swallowed the back key, this question
-- must not be dismissible.

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"

local resurrect = {}

function resurrect.show(ankh)
    local icon, title
    if ankh then
        icon  = ankh
        title = ankh:name()
    else
        icon  = RPD.ItemFactory:itemByName("BlackSkull")
        title = RPD.textById("Necromancy_Title")
    end

    return window.show{
        -- clamped to the canvas: a portrait phone canvas is ~134 wide and
        -- the fixed 160 window lost both edges (bd 6i2a)
        width = RPD.WndHelper:getLimitedWidth(160), -- the java original was fullscreen-width: one long text
                     -- line, cramped edges; 160 wraps the message to 2-3 lines
        modal = true,
        padX  = 2,
        gap   = 2,
        -- each box counts a trailing gap: the outer rows AND the nested button
        -- stack; the java window ended exactly at the last button (-2 -2)
        padBottom = -4,
        rows  = {
            { icon = icon, title = title },
            { text = RPD.textById("WndResurrect_Message") },
            { v = {
                { button = { label = RPD.textById("WndResurrect_Yes"),
                             onClick = function() RPD.ResurrectHelper:confirm(ankh ~= nil) end } },
                { button = { label = RPD.textById("WndResurrect_No"),
                             onClick = function() RPD.ResurrectHelper:decline() end } },
            }, gap = 2 }, -- the java buttons had GAP between them, unlike WndOptions
        },
    }
end

return resurrect
