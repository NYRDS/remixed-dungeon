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

local WIDTH = 100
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
        gap        = GAP,
        rows       = {
            { h = { { text = RPD.textById("WndTilesKind_Title"), size = "title" } }, align = "center" },
            { h = { { image = "ui/xyz_tiles.png" } }, align = "center" },
            { h = { { text = RPD.textById("WndTilesKind_text") } }, align = "center" },
            { h = {
                { button = { label = RPD.textById("WndTilesKind_NewLook"),    width = "auto", onClick = pick(true) } },
                { button = { label = RPD.textById("WndTilesKind_ClassicLook"), width = "auto", onClick = pick(false) } },
            }, align = "width" },
        },
    }
end

return tilesKind
