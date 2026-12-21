---
-- User: mike
-- Date: 01.12.2026
-- This file is part of Remixed Pixel Dungeon.
--
-- The "new tiles look" question shown once on the first descent (was the
-- java WndTilesKind): title, the sample image, a note and two buttons.
--

local RPD    = require "scripts/lib/commonClasses"
local window = require "scripts/lib/window"

local tilesKind = {}

-- 120, not the java 100: the buttons are stacked full-width now (the java
-- side-by-side autos overlapped in RU), which made the window ~165 tall at
-- 100 - past the 160-UI landscape canvas; 120 keeps every lang under it
local WIDTH = 120
local GAP  = 4

function tilesKind.shownBefore()
    return RPD.Dungeon:tilesQuestionAsked()
end

-- the InterlevelScene hook adds the window itself, so this only builds it
function tilesKind.make()
    local function pick(newTiles)
        return function()
            RPD.Dungeon:applyTilesMode(newTiles)
        end
    end

    return window.build{
        width      = WIDTH,
        maxHeight  = RPD.WndHelper:getAlmostFullscreenHeight(),
        gap        = GAP,
        rows       = {
            { h = { { text = RPD.textById("WndTilesKind_Title"), size = "title" } }, align = "center" },
            { h = { { image = "ui/xyz_tiles.png" } }, align = "center" },
            -- the text in the flexible scroll zone: a long locale ran the window
        -- past the landscape canvas (ru: 169 of 160)
        { scroll = { rows = { { h = { { text = RPD.textById("WndTilesKind_text") } }, align = "center" } } } },
            -- stacked full-width: side-by-side auto buttons overlap in the
            -- narrow window in RU ("Новый вид" cut behind "Классический вид")
            -- - the java original had the same wart, faithful until this fix
            { v = {
                { button = { label = RPD.textById("WndTilesKind_NewLook"),     onClick = pick(true) } },
                { button = { label = RPD.textById("WndTilesKind_ClassicLook"), onClick = pick(false) } },
            }, gap = 2 },
        },
    }
end

return tilesKind
